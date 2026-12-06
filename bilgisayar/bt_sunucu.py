#!/usr/bin/env python3
"""BT Kumanda sunucusu: Stick'e "Xiaomi RC" kumandası gibi görünen kendi GATT (ATT) sunucumuz.

Neden bluetoothd'nin GATT sunucusu yetmiyor: Stick (Android) tuş raporuna yalnızca İLK eşleşmede abone oluyor.
Sonraki her bağlantıda yalnızca abonelik kutusunu (CCCD, ör. 0x003c) okuyup "01 00" bekliyor. BlueZ bu bilgiyi
yeniden başlayınca unutuyor ("00 00" der) ve abone olmayan cihaza bildirim göndermiyor; ham paketle gönderilen
bildirimi de Android yok sayıyor (6 Aralık denemeleri, docs/notlar/bluetooth-kumanda.md).

Bu sunucu:
  - ATT kanalını (L2CAP CID 4) bluetoothd'den sonra dinlemeye başlar; Linux kanalı en son dinleyene verir.
  - Servis tablosunu, Stick'in ezberlediği numaralarla birebir kurar (bluetoothd'nin kendi servisleri + emülatör
    profilinin servisleri, BlueZ'in numara verme kuralıyla).
  - Bildirim kutularını (CCCD) hep "açık" gösterir, tuşları doğrudan bildirim olarak gönderir.
  - Eşleşme, şifreleme ve anahtarlar bluetoothd'de kalır; bu sunucu D-Bus ile bir eşleşme ajanı (NoInputNoOutput)
    ve yeniden bağlanma yayını kaydeder.

Kullanım: bt_sunucu.py [--hedef <Stick adresi>] [--profil xiaomi-rc-profile.json | --xiaomi-kimlik] [--tablo]
Standart girişten komut: up down left right ok back home power vol+ vol- mute play menu status quit
Standart çıkış (pencere okur): HAZIR, YENI_HEDEF <adres>, BLUEZ_YENIDEN (çıkış kodu 3), BAGLANIYOR, BAGLANDI (Stick konuşuyor), KOPTU, ABONE, GONDERILDI, DURUM, HATA ...

Root gerekmez. GPL-3.0, TV Kumanda projesinin parçası.
"""
import argparse
import os
import socket
import struct
import sys
import time
import uuid as uuidlib
from pathlib import Path

import dbus
import dbus.mainloop.glib
import dbus.service
from gi.repository import GLib

ATT_CID, LE_PUBLIC = 4, 1
SOL_BLUETOOTH, BT_SECURITY, BT_SECURITY_MEDIUM = 274, 4, 2
SUNUCU_MTU = 247
TABAN = '-0000-1000-8000-00805f9b34fb'

# Kendi yazdığımız HID rapor tanımı (USB HID Usage Tables, Consumer Page 0x0C): Report ID 1, 3 × 16 bit tüketici
# kullanım dizisi. Mi kumandasının tuş raporuyla aynı biçim; Stick tuşları bu raporla tanıyor.
RAPOR_TANIMI = bytes([
    0x05, 0x0C,              # Usage Page (Consumer)
    0x09, 0x01,              # Usage (Consumer Control)
    0xA1, 0x01,              # Collection (Application)
    0x85, 0x01,              #   Report ID (1)
    0x15, 0x00,              #   Logical Minimum (0)
    0x26, 0xFF, 0x03,        #   Logical Maximum (0x3FF)
    0x19, 0x00,              #   Usage Minimum (0)
    0x2A, 0xFF, 0x03,        #   Usage Maximum (0x3FF)
    0x75, 0x10,              #   Report Size (16)
    0x95, 0x03,              #   Report Count (3)
    0x81, 0x00,              #   Input (Data, Array, Absolute)
    0xC0,                    # End Collection
])

# PnP kimliği: kaynak 0x02 (USB-IF), Linux Foundation 0x1D6B / BlueZ 0x0246 (BlueZ'in kendi varsayılanı).
# --xiaomi-kimlik ile gerçek Mi kumandasının numarasına (Bluetooth SIG 0x2717 / 0x32B9) geçilir.
PNP_GENEL = bytes([0x02, 0x6B, 0x1D, 0x46, 0x02, 0x00, 0x01])
PNP_XIAOMI = bytes([0x01, 0x17, 0x27, 0xB9, 0x32, 0x09, 0xD7])


def gomulu_profil(xiaomi_kimlik=False):
    """Koda gömülü sade kumanda profili (dış dosya gerekmez).

    Numaralar, bu projede ilk eşleşen Mi TV Stick'in ezberiyle uyumlu olsun diye gerçek kumandanın standart HOGP
    sırasını izler: pil 0x0015, cihaz bilgisi 0x0019 (9 özellik), tuş servisi 0x002c; tuş raporu 0x003b, onun
    abonelik kutusu 0x003c. Ses/mikrofon, Xiaomi'ye özel raporlar, yazılım güncelleme ve Google ses servisi yok.
    """
    def oz(uuid, ozel, deger=b'', tanimlar=()):
        return {'uuid': uuid, 'properties': ozel, 'value': deger.hex(),
                'descriptors': [{'uuid': u, 'value': v.hex()} for u, v in tanimlar]}

    def u16(x):
        return '0000%04x%s' % (x, TABAN)

    yazi = lambda t: t.encode() + b'\x00'
    return {'services': [
        {'uuid': u16(0x180F), 'characteristics': [oz(u16(0x2A19), 0x12, b'\x64')]},            # pil %100
        {'uuid': u16(0x180A), 'characteristics': [
            oz(u16(0x2A29), 0x02, yazi('TV Kumanda')),
            oz(u16(0x2A24), 0x02, yazi('BT Kumanda')),
            oz(u16(0x2A25), 0x02, yazi('0001')),
            oz(u16(0x2A27), 0x02, yazi('1.0')),
            oz(u16(0x2A26), 0x02, yazi('1.0')),
            oz(u16(0x2A28), 0x02, yazi('1.0')),
            oz(u16(0x2A23), 0x02, bytes(8)),                                                     # System ID
            oz(u16(0x2A2A), 0x02, bytes([0xFE, 0x00, 0x65, 0x78, 0x70, 0x65, 0x72])),         # IEEE 11073: deneysel
            oz(u16(0x2A50), 0x02, PNP_XIAOMI if xiaomi_kimlik else PNP_GENEL),
        ]},
        {'uuid': u16(0x1812), 'characteristics': [
            oz(u16(0x2A4A), 0x02, bytes([0x11, 0x01, 0x00, 0x02])),   # HID 1.11, ülke yok, normalde bağlanabilir
            oz(u16(0x2A4C), 0x04, b'\x00'),                            # kontrol noktası (askıya al / uyan)
            oz(u16(0x2A4E), 0x06, b'\x01'),                            # protokol modu: rapor
            oz(u16(0x2A4B), 0x02, RAPOR_TANIMI),
            oz(u16(0x2A22), 0x12, bytes(8)),                           # açılış klavyesi girişi (HOGP; kullanılmaz)
            oz(u16(0x2A32), 0x0E, b'\x00'),                            # açılış klavyesi çıkışı (HOGP; kullanılmaz)
            oz(u16(0x2A4D), 0x12, bytes(6), [(u16(0x2908), b'\x01\x01')]),   # tuş raporu: Report ID 1, giriş
        ]},
    ]}

# HID tüketici kullanım kodları (Mi kumandasının raporu: 3 × 16 bit kullanım, Report ID 1)
TUSLAR = {'up': 0x42, 'down': 0x43, 'left': 0x44, 'right': 0x45, 'ok': 0x41, 'back': 0x224, 'home': 0x223,
          'power': 0x30, 'vol+': 0xE9, 'vol-': 0xEA, 'mute': 0xE2, 'play': 0xCD, 'menu': 0x40}

# ATT işlem kodları
ERR, MTU_REQ, MTU_RSP = 0x01, 0x02, 0x03
FIND_INFO_REQ, FIND_INFO_RSP, FIND_TYPE_REQ, FIND_TYPE_RSP = 0x04, 0x05, 0x06, 0x07
READ_TYPE_REQ, READ_TYPE_RSP, READ_REQ, READ_RSP, BLOB_REQ, BLOB_RSP = 0x08, 0x09, 0x0A, 0x0B, 0x0C, 0x0D
MULTI_REQ, MULTI_RSP, GROUP_REQ, GROUP_RSP = 0x0E, 0x0F, 0x10, 0x11
WRITE_REQ, WRITE_RSP, WRITE_CMD, SIGNED_WRITE = 0x12, 0x13, 0x52, 0xD2
NOTIFY, CONFIRM = 0x1B, 0x1E
E_INVALID_HANDLE, E_NOT_SUPPORTED, E_INVALID_OFFSET, E_NOT_FOUND, E_GROUP = 0x01, 0x06, 0x07, 0x0A, 0x10

PRIMARY, INCLUDE, CHRC, CCCD = 0x2800, 0x2802, 0x2803, 0x2902


def yaz(*parca):
    print(*parca, flush=True)


def uuid_bayt(u):
    """'2a4d', 0x2a4d ya da tam UUID → ATT'de kullanılan küçük-sonlu bayt (2 ya da 16)."""
    if isinstance(u, int):
        return struct.pack('<H', u)
    u = u.lower()
    if len(u) == 4:
        return struct.pack('<H', int(u, 16))
    if u.startswith('0000') and u.endswith(TABAN):
        return struct.pack('<H', int(u[4:8], 16))
    return uuidlib.UUID(u).bytes[::-1]


class Oznitelik:
    def __init__(self, kol, tur, deger=b'', bitis=None):
        self.kol, self.tur, self.deger, self.bitis = kol, uuid_bayt(tur), bytes(deger), bitis


def tablo_kur(profil):
    """Stick'in 13:53'te ezberlediği tabloyu kurar (bkz. modül açıklaması).

    0x0001–0x0014: bluetoothd'nin kendi servisleri (GAP, GATT, BLE-MIDI); değerleri bizim.
    0x0015–…: emülatör profilinin 1800/1801 dışındaki servisleri, BlueZ kuralıyla: servis bildirimi; her özellik
    için bildirim, değer, (bildirim/gösterge varsa) CCCD, sonra profildeki diğer tanımlayıcılar.
    """
    t = []

    def ekle(tur, deger=b'', bitis=None):
        o = Oznitelik(len(t) + 1, tur, deger, bitis)
        t.append(o)
        return o

    def ozellik(tur, ozel, deger=b''):
        kol = len(t) + 2
        ekle(CHRC, struct.pack('<BH', ozel, kol) + uuid_bayt(tur))
        return ekle(tur, deger)

    # GAP 0x0001–0x0005
    s = ekle(PRIMARY, uuid_bayt(0x1800))
    ozellik(0x2A00, 0x02, b'Xiaomi RC')
    ozellik(0x2A01, 0x02, b'\x80\x01')            # görünüm: genel kumanda
    s.bitis = len(t)
    # GATT 0x0006–0x000f
    s = ekle(PRIMARY, uuid_bayt(0x1801))
    ozellik(0x2A05, 0x20, struct.pack('<HH', 1, 0xFFFF))
    ekle(CCCD, b'\x02\x00')
    ozellik(0x2B29, 0x0A, b'\x00')
    ozellik(0x2B2A, 0x02, bytes(range(16)))        # veritabanı özeti (sabit)
    ozellik(0x2B3A, 0x02, b'\x00')
    s.bitis = len(t)
    # BLE-MIDI 0x0010–0x0014 (bluetoothd'nin eklentisi; yalnızca numaralar kaymasın diye)
    s = ekle(PRIMARY, uuid_bayt('03b80e5a-ede8-4b33-a751-6ce34ec4c700'))
    ozellik('7772e5db-3868-4112-a1a9-f2669d106bf3', 0x1E, b'')
    ekle(CCCD, b'\x00\x00')
    ekle(0x2901, b'MIDI')
    s.bitis = len(t)

    rapor1 = None
    for servis in profil['services']:
        su = servis['uuid']
        if su[4:8] in ('1800', '1801') and su.endswith(TABAN):
            continue
        s = ekle(PRIMARY if servis.get('type', 0) == 0 else 0x2801, uuid_bayt(su))
        for c in servis['characteristics']:
            ozel = c['properties'] & 0x3E               # read, wnr, write, notify, indicate (emülatörle aynı)
            deger = ozellik(c['uuid'], ozel, bytes.fromhex(c.get('value', '')))
            if ozel & 0x30:
                ekle(CCCD, b'\x01\x00' if ozel & 0x10 else b'\x02\x00')
            for d in c['descriptors']:
                if d['uuid'][4:8] == '2902':
                    continue
                dv = bytes.fromhex(d.get('value', ''))
                ekle(d['uuid'], dv)
                if d['uuid'][4:8] == '2908' and dv == b'\x01\x01' and su[4:8] == '1812' and ozel & 0x10:
                    rapor1 = deger
        s.bitis = len(t)
    if rapor1 is None:
        raise SystemExit('HATA profilde tüketici giriş raporu (Report ID 1) yok')
    return t, rapor1


class Baglanti:
    def __init__(self, sunucu, sock, adres):
        self.s, self.sock, self.adres, self.mtu = sunucu, sock, adres, 23
        self.hazir = False   # Stick ilk isteğini gönderdi mi (bağlantı şifreli ve konuşuyor)
        self.izle = GLib.io_add_watch(sock.fileno(), GLib.IO_IN | GLib.IO_HUP | GLib.IO_ERR, self.okundu)

    def kapat(self):
        GLib.source_remove(self.izle)
        try:
            self.sock.close()
        except OSError:
            pass

    def gonder(self, veri):
        try:
            self.sock.send(veri[:self.mtu])
            return True
        except OSError as e:
            yaz('HATA gönderim', e)
            return False

    def hata(self, istek, kol, kod):
        self.gonder(struct.pack('<BBHB', ERR, istek, kol, kod))

    def okundu(self, kaynak, kosul):
        try:
            pdu = self.sock.recv(1024)
        except OSError as e:
            yaz('IZ okuma hatası', e, 'koşul', int(kosul))
            pdu = b''
        if not pdu:
            self.s.koptu(self)
            return False
        try:
            self.isle(pdu)
        except (struct.error, IndexError) as e:
            yaz('HATA bozuk istek', pdu.hex(), e)
            self.hata(pdu[0], 0, E_NOT_SUPPORTED)
        return True

    def aralik(self, bas, son):
        return [o for o in self.s.tablo if bas <= o.kol <= son]

    def isle(self, pdu):
        op, t = pdu[0], self.s.tablo
        if not self.hazir:
            self.hazir = True
            if self.s.hedef is None and self.s.eslesmis_mi(self.adres):
                self.s.hedef = self.adres      # eşleşme modunda zaten eşleşmiş bir cihaz bağlandı
                yaz('YENI_HEDEF', self.adres)
            yaz('BAGLANDI', self.adres)
        if os.environ.get('BT_IZ'):
            yaz('IZ <', pdu.hex())
        if op == MTU_REQ:
            istemci, = struct.unpack_from('<H', pdu, 1)
            self.gonder(struct.pack('<BH', MTU_RSP, SUNUCU_MTU))
            self.mtu = max(23, min(istemci, SUNUCU_MTU))
        elif op == GROUP_REQ:
            bas, son = struct.unpack_from('<HH', pdu, 1)
            if pdu[5:] != uuid_bayt(PRIMARY):
                return self.hata(op, bas, E_GROUP)
            bulunan = [o for o in self.aralik(bas, son) if o.tur == uuid_bayt(PRIMARY)]
            if not bulunan:
                return self.hata(op, bas, E_NOT_FOUND)
            uz = len(bulunan[0].deger)
            out = b''
            for o in bulunan:
                if len(o.deger) != uz or 2 + len(out) + 4 + uz > self.mtu:
                    break
                out += struct.pack('<HH', o.kol, o.bitis) + o.deger
            self.gonder(struct.pack('<BB', GROUP_RSP, 4 + uz) + out)
        elif op == FIND_TYPE_REQ:
            bas, son, tur = struct.unpack_from('<HHH', pdu, 1)
            aranan = pdu[7:]
            out = b''
            for o in self.aralik(bas, son):
                if o.tur == uuid_bayt(tur) and o.deger == aranan and len(out) + 4 < self.mtu - 1:
                    out += struct.pack('<HH', o.kol, o.bitis or o.kol)
            self.gonder(bytes([FIND_TYPE_RSP]) + out) if out else self.hata(op, bas, E_NOT_FOUND)
        elif op == READ_TYPE_REQ:
            bas, son = struct.unpack_from('<HH', pdu, 1)
            tur = pdu[5:]
            bulunan = [o for o in self.aralik(bas, son) if o.tur == tur]
            if not bulunan:
                return self.hata(op, bas, E_NOT_FOUND)
            uz = min(len(bulunan[0].deger), self.mtu - 4, 253)
            out = b''
            for o in bulunan:
                if min(len(o.deger), self.mtu - 4, 253) != uz or 2 + len(out) + 2 + uz > self.mtu:
                    break
                out += struct.pack('<H', o.kol) + o.deger[:uz]
            self.gonder(struct.pack('<BB', READ_TYPE_RSP, 2 + uz) + out)
        elif op == FIND_INFO_REQ:
            bas, son = struct.unpack_from('<HH', pdu, 1)
            bulunan = self.aralik(bas, son)
            if not bulunan:
                return self.hata(op, bas, E_NOT_FOUND)
            bicim = 1 if len(bulunan[0].tur) == 2 else 2
            out = b''
            for o in bulunan:
                if len(o.tur) != len(bulunan[0].tur) or 2 + len(out) + 2 + len(o.tur) > self.mtu:
                    break
                out += struct.pack('<H', o.kol) + o.tur
            self.gonder(struct.pack('<BB', FIND_INFO_RSP, bicim) + out)
        elif op in (READ_REQ, BLOB_REQ):
            kol, = struct.unpack_from('<H', pdu, 1)
            ofs = struct.unpack_from('<H', pdu, 3)[0] if op == BLOB_REQ else 0
            if not 1 <= kol <= len(t):
                return self.hata(op, kol, E_INVALID_HANDLE)
            deger = t[kol - 1].deger
            if ofs > len(deger):
                return self.hata(op, kol, E_INVALID_OFFSET)
            self.gonder(bytes([READ_RSP if op == READ_REQ else BLOB_RSP]) + deger[ofs:ofs + self.mtu - 1])
        elif op == MULTI_REQ:
            out = b''
            for i in range(1, len(pdu), 2):
                kol, = struct.unpack_from('<H', pdu, i)
                if not 1 <= kol <= len(t):
                    return self.hata(op, kol, E_INVALID_HANDLE)
                out += t[kol - 1].deger
            self.gonder(bytes([MULTI_RSP]) + out[:self.mtu - 1])
        elif op in (WRITE_REQ, WRITE_CMD, SIGNED_WRITE):
            kol, = struct.unpack_from('<H', pdu, 1)
            if not 1 <= kol <= len(t):
                return self.hata(op, kol, E_INVALID_HANDLE) if op == WRITE_REQ else None
            o = t[kol - 1]
            o.deger = pdu[3:] if op != SIGNED_WRITE else pdu[3:-12]
            if o.tur == uuid_bayt(CCCD):
                yaz('ABONE 0x%04x %s' % (kol, o.deger.hex()))
            if op == WRITE_REQ:
                self.gonder(bytes([WRITE_RSP]))
        elif op == CONFIRM:
            pass
        elif op & 0x40:          # komut (cevap beklenmez)
            pass
        else:
            self.hata(op, 0, E_NOT_SUPPORTED)


class Ajan(dbus.service.Object):
    """Just Works eşleşmesini sormadan onaylar.

    Hedef adres varsa yalnızca onu; yoksa (eşleşme modu) ilk eşleşen cihazı kabul eder ve hedef yapar. Eşleşme modu
    yalnızca kullanıcı Bağlan'a basıp 3 dakikalık eşleşme yayınını açtığında anlamlı; o sırada başka birinin kendi
    isteğiyle "Xiaomi RC"ye eşleşmeye çalışması pek olası değil.
    """
    def __init__(self, bus, yol, sunucu):
        super().__init__(bus, yol)
        self.s = sunucu

    def kontrol(self, cihaz):
        adres = str(cihaz).rsplit('/dev_', 1)[-1].replace('_', ':').upper()
        if self.s.hedef is None:
            self.s.hedef = adres
            yaz('YENI_HEDEF', adres)
            return
        if adres != self.s.hedef:
            yaz('HATA başka cihaz eşleşmek istedi, reddedildi', adres)
            raise dbus.exceptions.DBusException('Yalnızca Stick', name='org.bluez.Error.Rejected')

    @dbus.service.method('org.bluez.Agent1', in_signature='o')
    def RequestAuthorization(self, cihaz):
        self.kontrol(cihaz)
        yaz('ESLESME onaylandı')

    @dbus.service.method('org.bluez.Agent1', in_signature='ou')
    def RequestConfirmation(self, cihaz, _kod):
        self.kontrol(cihaz)
        yaz('ESLESME onaylandı')

    @dbus.service.method('org.bluez.Agent1', in_signature='os')
    def AuthorizeService(self, cihaz, _uuid):
        self.kontrol(cihaz)

    @dbus.service.method('org.bluez.Agent1')
    def Cancel(self):
        yaz('ESLESME iptal')

    @dbus.service.method('org.bluez.Agent1')
    def Release(self):
        pass


class Yayin(dbus.service.Object):
    """bluetoothd üzerinden yeniden bağlanma yayını (Stick eşleşmiş kumandasını bu yayınla bulur)."""
    IFACE = 'org.bluez.LEAdvertisement1'

    def __init__(self, bus, yol):
        super().__init__(bus, yol)
        self.yol = yol

    @dbus.service.method('org.freedesktop.DBus.Properties', in_signature='s', out_signature='a{sv}')
    def GetAll(self, arayuz):
        return {'Type': 'peripheral', 'ServiceUUIDs': dbus.Array(['1812'], signature='s'),
                'LocalName': 'Xiaomi RC', 'Appearance': dbus.UInt16(0x0180), 'Discoverable': dbus.Boolean(True)}

    @dbus.service.method(IFACE)
    def Release(self):
        yaz('YAYIN bitti')


class Sunucu:
    def __init__(self, hedef, profil_yolu, xiaomi_kimlik=False):
        import json
        self.hedef = hedef.upper() if hedef else None   # None: eşleşme modu
        profil = json.loads(Path(profil_yolu).read_text()) if profil_yolu else gomulu_profil(xiaomi_kimlik)
        self.profil_adi = Path(profil_yolu).name if profil_yolu else 'gömülü'
        self.tablo, self.rapor1 = tablo_kur(profil)
        self.baglanti = None
        self.dinle = None
        self.cikis_kodu = 0

    def basla(self):
        dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
        bus = dbus.SystemBus()
        # bluetoothd yeni başlıyorsa (uykudan uyanma) adaptör birkaç saniye geç görünebilir
        for _ in range(40):
            try:
                nesneler = dbus.Interface(bus.get_object('org.bluez', '/'),
                                          'org.freedesktop.DBus.ObjectManager').GetManagedObjects()
                adaptor_yol = next(p for p, v in nesneler.items() if 'org.bluez.Adapter1' in v)
                break
            except (dbus.exceptions.DBusException, StopIteration):
                time.sleep(0.5)
        else:
            raise SystemExit('HATA Bluetooth adaptörü bulunamadı (bluetoothd çalışıyor mu?)')
        adres = str(nesneler[adaptor_yol]['org.bluez.Adapter1']['Address'])
        self.bus, self.adaptor_yol = bus, adaptor_yol

        # ATT kanalı: bluetoothd'den sonra dinlemeye başlayan kazanır
        self.dinle = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_SEQPACKET, socket.BTPROTO_L2CAP)
        self.dinle.bind((adres, 0, ATT_CID, LE_PUBLIC))
        self.dinle.listen(1)
        GLib.io_add_watch(self.dinle.fileno(), GLib.IO_IN, self.kabul)

        self.ajan = Ajan(bus, '/tvkumanda/ajan', self)
        yonetici = dbus.Interface(bus.get_object('org.bluez', '/org/bluez'), 'org.bluez.AgentManager1')
        yonetici.RegisterAgent('/tvkumanda/ajan', 'NoInputNoOutput')
        yonetici.RequestDefaultAgent('/tvkumanda/ajan')

        self.ozellik = dbus.Interface(bus.get_object('org.bluez', adaptor_yol), 'org.freedesktop.DBus.Properties')
        self.eski_ad = self.ozellik.Get('org.bluez.Adapter1', 'Alias')
        self.ozellik.Set('org.bluez.Adapter1', 'Alias', dbus.String('Xiaomi RC'))
        self.yayin = Yayin(bus, '/tvkumanda/yayin')
        yy = dbus.Interface(bus.get_object('org.bluez', adaptor_yol), 'org.bluez.LEAdvertisingManager1')
        yy.RegisterAdvertisement('/tvkumanda/yayin', {},
                                 reply_handler=lambda: yaz('YAYIN açık'),
                                 error_handler=lambda e: yaz('HATA yayın', e))

        GLib.io_add_watch(sys.stdin.fileno(), GLib.IO_IN | GLib.IO_HUP, self.komut_oku)
        yaz('HAZIR adaptör %s, profil %s, tablo 0x0001-0x%04x, tuş raporu 0x%04x'
            % (adres, self.profil_adi, len(self.tablo), self.rapor1.kol))
        if self.hedef is None:
            yaz('ESLESME_MODU ilk eşleşen cihaz kabul edilecek')
        # bluetoothd yeniden başlarsa (ör. uykudan uyanınca) ATT kanalı, yayın ve ajan ona geçer/kaybolur.
        # Kendimizi yamamak yerine çıkıyoruz; pencere Bağlan'ı (ayar + yayın + yeni sunucu) yeniden çalıştırır.
        bus.add_signal_receiver(self.bluez_degisti, signal_name='NameOwnerChanged',
                                dbus_interface='org.freedesktop.DBus', arg0='org.bluez')
        self.dongu = GLib.MainLoop()
        try:
            self.dongu.run()
        finally:
            try:
                self.ozellik.Set('org.bluez.Adapter1', 'Alias', self.eski_ad)
            except dbus.exceptions.DBusException:
                pass

    def eslesmis_mi(self, adres):
        try:
            yol = self.adaptor_yol + '/dev_' + adres.replace(':', '_')
            ozel = dbus.Interface(self.bus.get_object('org.bluez', yol), 'org.freedesktop.DBus.Properties')
            return bool(ozel.Get('org.bluez.Device1', 'Paired'))
        except dbus.exceptions.DBusException:
            return False

    def bluez_degisti(self, _ad, eski, yeni):
        if eski and not yeni:
            yaz('BLUEZ_YENIDEN bluetoothd kapandı (uyku ya da yeniden başlatma)')
            self.cikis_kodu = 3
            self.dongu.quit()

    def kabul(self, *_):
        sock, (adres, *_) = self.dinle.accept()
        adres = adres.upper()
        if self.hedef is not None and adres != self.hedef:
            yaz('HATA beklenmeyen cihaz bağlandı', adres)
            sock.close()
            return True
        # Şifreleme iste: Stick (Android) bağlanınca şifrelemeyi kendisi başlatmıyor, çevre birimden "güvenlik
        # isteği" bekliyor; gelmezse anahtarı bozuk sayıp yeniden eşleşmeye kalkıyor. Çekirdek bu ayarla SMP
        # Security Request gönderir, Stick kayıtlı anahtarla şifreler.
        try:
            sock.setsockopt(SOL_BLUETOOTH, BT_SECURITY, struct.pack('BB', BT_SECURITY_MEDIUM, 0))
        except OSError as e:
            yaz('HATA şifreleme isteği', e)
        if self.baglanti:
            self.baglanti.kapat()
        self.baglanti = Baglanti(self, sock, adres)
        yaz('BAGLANIYOR', adres)
        return True

    def koptu(self, b):
        if b is self.baglanti:
            self.baglanti.kapat()
            self.baglanti = None
            yaz('KOPTU')

    def bildir(self, deger):
        return self.baglanti.gonder(struct.pack('<BH', NOTIFY, self.rapor1.kol) + deger)

    def komut_oku(self, kaynak, kosul):
        satir = sys.stdin.readline()
        if not satir:
            self.dongu.quit()
            return False
        tus = satir.strip().lower()
        if tus == 'quit':
            self.dongu.quit()
        elif tus == 'status':
            yaz('DURUM', 'bagli' if self.baglanti and self.baglanti.hazir else 'bagli_degil')
        elif tus in TUSLAR:
            if not self.baglanti or not self.baglanti.hazir:
                yaz('BAGLI_DEGIL', tus)
            elif self.bildir(struct.pack('<H', TUSLAR[tus]) + bytes(4)):
                GLib.timeout_add(80, lambda: (self.baglanti and self.bildir(bytes(6)), False)[1])
                yaz('GONDERILDI', tus)
        elif tus:
            yaz('BILINMEYEN', tus)
        return True


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument('--hedef', default='', help='Stick Bluetooth adresi (boş: eşleşme modu, ilk eşleşen cihaz)')
    a.add_argument('--profil', default='', help='gerçek kumanda profili (JSON); boş: gömülü sade profil')
    a.add_argument('--xiaomi-kimlik', action='store_true', help='gömülü profilde Xiaomi PnP kimliği kullan')
    a.add_argument('--tablo', action='store_true', help='yalnızca tabloyu yazdır ve çık')
    g = a.parse_args()
    s = Sunucu(g.hedef, g.profil, g.xiaomi_kimlik)
    if g.tablo:
        for o in s.tablo:
            print('0x%04x %s %s' % (o.kol, o.tur[::-1].hex(), o.deger.hex()))
        return
    s.basla()
    sys.exit(s.cikis_kodu)


if __name__ == '__main__':
    main()
