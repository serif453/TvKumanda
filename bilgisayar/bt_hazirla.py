#!/usr/bin/env python3
"""BT Kumanda penceresinin yönetici yetkisi isteyen kısmı (pkexec ile çalışır, tek şifre sorusu).

  bt_hazirla.py baglan <hazır-dosyası> [eslesme] : yalnızca BLE + gerçek adres; 'eslesme' ile sunucu hazır olunca
                                         3 dk eşleşme yayını (eşleşmiş Stick'in yeniden bağlanması için gerekmez)
  bt_hazirla.py geri                   : Bluetooth'u normale döndür (klasik Bluetooth açık)
  bt_hazirla.py bilgi                  : çip numarası ve ayarları (root gerekmez)

btmgmt yerine çekirdeğin Bluetooth yönetim kanalına (mgmt, HCI_CHANNEL_CONTROL) doğrudan konuşur; ek paket gerekmez.

Neden gerçek adres: bluetoothd ve çekirdek ATT kanalını çipin gerçek adresine bağlar; ikinci adresle (static-addr)
Stick eşleşir ama servis sorusu cevapsız kalır. Neden yalnızca BLE + "sınırlı keşfedilebilir" yayın: gerçek Mi
kumandasının eşleşme yayını böyle; kumandasız Stick yalnızca buna tepki veriyor (docs/notlar/bluetooth-kumanda.md).

Pencere satırları okur: ADIM:, AYAR:, YAYIN:, UYARI:, HATA:.
GPL-3.0, TV Kumanda projesinin parçası.
"""
import os
import re
import socket
import struct
import subprocess
import sys
import time
from pathlib import Path

AF_BLUETOOTH, BTPROTO_HCI, HCI_CHANNEL_CONTROL, HCI_DEV_NONE = 31, 1, 3, 0xFFFF
CMD_COMPLETE, CMD_STATUS = 0x0001, 0x0002
READ_INDEX_LIST, READ_INFO, SET_POWERED, SET_SSP, SET_BREDR, SET_STATIC_ADDR = 0x0003, 0x0004, 0x0005, 0x000B, 0x002A, 0x002B
ADD_ADV, REMOVE_ADV = 0x003E, 0x003F

# Yayın: üretici alanı FF 00 00 · kısa ad "MI RC" · HID 1812 · sınıf 000504 · TX gücü 0; tarama yanıtı "Xiaomi RC"
YAYIN_VERISI = bytes.fromhex('03ff000006084d4920524303021218040d040500020a00')
TARAMA_YANITI = bytes.fromhex('0a095869616f6d69205243')
YAYIN_BAGLANABILIR, YAYIN_SINIRLI = 0x01, 0x04
SURE = 180
MAIN_CONF = Path('/etc/bluetooth/main.conf')

AYAR_ADLARI = ['powered', 'connectable', 'fast-connectable', 'discoverable', 'bondable', 'link-security', 'ssp',
               'br/edr', 'hs', 'le', 'advertising', 'secure-conn', 'debug-keys', 'privacy', 'configuration',
               'static-addr', 'phy-configuration', 'wide-band-speech']
POWERED, BREDR, STATIC = 1 << 0, 1 << 7, 1 << 15

DURUMLAR = {0x01: 'bilinmeyen komut', 0x03: 'başarısız', 0x05: 'kimlik doğrulama başarısız',
            0x0A: 'meşgul', 0x0B: 'reddedildi', 0x0C: 'desteklenmiyor', 0x0D: 'geçersiz değer',
            0x0F: 'çip kapalı', 0x11: 'çip bulunamadı (uykudan sonra yeniden tanınıyor olabilir)',
            0x14: 'izin yok (yönetici yetkisi gerekir)'}


class MgmtHatasi(Exception):
    pass


class Mgmt:
    def __init__(self):
        self.s = socket.socket(AF_BLUETOOTH, socket.SOCK_RAW, BTPROTO_HCI)
        self.s.bind((HCI_DEV_NONE, HCI_CHANNEL_CONTROL))
        self.s.settimeout(5)

    def komut(self, op, indeks=HCI_DEV_NONE, veri=b''):
        self.s.send(struct.pack('<HHH', op, indeks, len(veri)) + veri)
        bitis = time.monotonic() + 5
        while time.monotonic() < bitis:
            pdu = self.s.recv(1024)
            olay, ind, uz = struct.unpack_from('<HHH', pdu)
            if olay not in (CMD_COMPLETE, CMD_STATUS) or ind != indeks:
                continue                     # başka olaylar (yeni ayarlar, yayın eklendi…) da bu kanaldan gelir
            kod, durum = struct.unpack_from('<HB', pdu, 6)
            if kod != op:
                continue
            if durum:
                raise MgmtHatasi(DURUMLAR.get(durum, 'hata 0x%02x' % durum))
            return pdu[9:6 + uz]
        raise MgmtHatasi('cevap gelmedi')

    def cip(self):
        """Birincil çipin numarası (hci0, hci1…; uykudan sonra değişebilir)."""
        veri = self.komut(READ_INDEX_LIST)
        sayi, = struct.unpack_from('<H', veri)
        if not sayi:
            raise MgmtHatasi('Bluetooth çipi bulunamadı')
        return struct.unpack_from('<H', veri, 2)[0]

    def ayarlar(self, indeks):
        veri = self.komut(READ_INFO, indeks)
        return struct.unpack_from('<I', veri, 13)[0]      # adres 6, sürüm 1, üretici 2, desteklenen 4, geçerli 4


def ayar_yazisi(bitler):
    return ' '.join(ad for i, ad in enumerate(AYAR_ADLARI) if bitler & (1 << i))


def yaz(satir):
    print(satir, flush=True)


def yeniden_eslesmeye_izin():
    """Stick bir aksilikten sonra "baştan eşleşelim" diyebiliyor; bluetoothd eşleşmiş cihazın yeniden eşleşmesini
    varsayılan olarak reddeder (never). "confirm": ajana sorar; BT Kumanda sunucusu yalnızca hedef Stick'i onaylar.
    Değişirse True (bluetoothd yeniden başlatıldı)."""
    metin = MAIN_CONF.read_text()
    if re.search(r'^JustWorksRepairing *= *confirm\s*$', metin, re.M):
        return False
    yaz("ADIM: Yeniden eşleşmeye izin veriliyor (JustWorksRepairing = confirm)")
    yeni, n = re.subn(r'^#? *JustWorksRepairing *=.*$', 'JustWorksRepairing = confirm', metin, count=1, flags=re.M)
    if not n:
        yeni = re.sub(r'^\[General\]\s*$', '[General]\nJustWorksRepairing = confirm', metin, count=1, flags=re.M)
    MAIN_CONF.write_text(yeni)
    subprocess.run(['systemctl', 'restart', 'bluetooth'], check=False)
    return True


def cip_bekle(m):
    for _ in range(40):
        try:
            i = m.cip()
            if m.ayarlar(i) & POWERED:
                return i
        except MgmtHatasi:
            pass
        time.sleep(0.5)
    return m.cip()


def baglan(hazir, eslesme=True):
    m = Mgmt()
    if yeniden_eslesmeye_izin():
        time.sleep(1)
    i = cip_bekle(m)
    bitler = m.ayarlar(i)
    if bitler & BREDR or bitler & STATIC or not bitler & POWERED:
        yaz("ADIM: Bluetooth yalnızca BLE'ye alınıyor")
        for ad, op, veri in (('güç kapat', SET_POWERED, b'\x00'), ('klasik Bluetooth kapat', SET_BREDR, b'\x00'),
                             ('ikinci adresi sıfırla', SET_STATIC_ADDR, bytes(6)), ('güç aç', SET_POWERED, b'\x01')):
            try:
                m.komut(op, i, veri)
            except MgmtHatasi as e:
                yaz(f'UYARI: {ad}: {e}')
    yaz('AYAR: ' + ayar_yazisi(m.ayarlar(i)))

    if not eslesme:
        return 0     # eşleşmiş Stick sunucunun kendi (D-Bus) yayınıyla bağlanır; o yayın sunucuyla birlikte kalkar
    for _ in range(60):
        if Path(hazir).exists():
            break
        time.sleep(0.5)
    else:
        yaz('HATA: sunucu hazır olmadı')
        return 1
    try:
        m.komut(REMOVE_ADV, i, b'\x01')
    except MgmtHatasi:
        pass                                     # yoksa sorun değil
    try:
        m.komut(ADD_ADV, i, struct.pack('<BIHHBB', 1, YAYIN_BAGLANABILIR | YAYIN_SINIRLI, 0, SURE,
                                        len(YAYIN_VERISI), len(TARAMA_YANITI)) + YAYIN_VERISI + TARAMA_YANITI)
    except MgmtHatasi as e:
        yaz(f'HATA: eşleşme yayını açılamadı: {e}')
        return 1
    yaz(f'YAYIN: {SURE}')
    return 0


def geri():
    m = Mgmt()
    i = m.cip()
    try:
        m.komut(REMOVE_ADV, i, b'\x01')
    except MgmtHatasi:
        pass
    # Klasik Bluetooth kapatılınca çekirdek SSP'yi (güvenli eşleşme) de kapatıyor, açınca geri açmıyor: elle açılır.
    for ad, op, veri in (('güç kapat', SET_POWERED, b'\x00'), ('klasik Bluetooth aç', SET_BREDR, b'\x01'),
                         ('güvenli eşleşme (SSP) aç', SET_SSP, b'\x01'), ('güç aç', SET_POWERED, b'\x01')):
        try:
            m.komut(op, i, veri)
        except MgmtHatasi as e:
            yaz(f'UYARI: {ad}: {e}')
    yaz('AYAR: ' + ayar_yazisi(m.ayarlar(i)))
    return 0


def bilgi():
    m = Mgmt()
    i = m.cip()
    yaz(f'ÇİP: hci{i}')
    yaz('AYAR: ' + ayar_yazisi(m.ayarlar(i)))
    return 0


def main():
    try:
        if len(sys.argv) >= 3 and sys.argv[1] == 'baglan':
            return baglan(sys.argv[2], len(sys.argv) > 3 and sys.argv[3] == 'eslesme')
        if len(sys.argv) >= 2 and sys.argv[1] == 'geri':
            return geri()
        if len(sys.argv) >= 2 and sys.argv[1] == 'bilgi':
            return bilgi()
    except (MgmtHatasi, OSError) as e:
        yaz(f'HATA: {e}')
        return 1
    yaz('kullanım: bt_hazirla.py baglan <dosya> [eslesme] | geri | bilgi')
    return 2


if __name__ == '__main__':
    sys.exit(main())
