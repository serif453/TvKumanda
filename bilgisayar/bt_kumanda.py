#!/usr/bin/env python3
"""BT Kumanda — Linux bilgisayarı Mi TV Stick'e Bluetooth kumanda yapan pencere.

Bluetooth işini kendi sunucumuz (bt_sunucu.py) yapar: Stick'in ezberlediği servis tablosunu sunar, abonelikleri hep
açık gösterir, tuşları bildirim olarak gönderir. Yönetici yetkisi gereken Bluetooth ayarı ve eşleşme yayını
bt_hazirla.py'de (pkexec, tek şifre sorusu). Ayrıntılar: README.md ve docs/notlar/bluetooth-kumanda.md.

GPL-3.0, TV Kumanda projesinin parçası.
"""
import os
import re
import subprocess
import sys
import time
from pathlib import Path

from PyQt6.QtCore import QProcess, QSettings, QStandardPaths, Qt, QTimer
from PyQt6.QtGui import QFont, QKeySequence, QShortcut
from PyQt6.QtWidgets import (QApplication, QFileDialog, QFormLayout, QFrame, QGridLayout, QHBoxLayout, QLabel,
                             QLineEdit, QMainWindow, QMessageBox, QPlainTextEdit, QPushButton, QToolButton,
                             QVBoxLayout, QWidget)

BURASI = Path(__file__).resolve().parent
YARDIMCI = BURASI / 'bt_hazirla.py'
SUNUCU = BURASI / 'bt_sunucu.py'
KAYIT_DOSYASI = Path.home() / '.cache' / 'bt_kumanda.log'  # ham kayıt (sorun bildirmek için)
MAC = re.compile(r'(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}')

TUSLAR = {  # klavye → sunucu komutu
    Qt.Key.Key_Up: 'up', Qt.Key.Key_Down: 'down', Qt.Key.Key_Left: 'left', Qt.Key.Key_Right: 'right',
    Qt.Key.Key_Return: 'ok', Qt.Key.Key_Enter: 'ok', Qt.Key.Key_Backspace: 'back', Qt.Key.Key_Escape: 'back',
    Qt.Key.Key_H: 'home', Qt.Key.Key_Plus: 'vol+', Qt.Key.Key_Equal: 'vol+', Qt.Key.Key_Minus: 'vol-',
    Qt.Key.Key_M: 'mute', Qt.Key.Key_Space: 'play', Qt.Key.Key_P: 'power',
}

STIL = """
QWidget#kok { background: #17131f; color: #ece6f7; }
QLabel { color: #ece6f7; }
QLabel#ipucu { color: #9a90ad; font-size: 11px; }
QFrame#durum { background: #241d31; border-radius: 12px; }
QPushButton { background: #2e2540; color: #ece6f7; border: none; border-radius: 10px; padding: 8px 12px; }
QPushButton:hover { background: #3a2f52; }
QPushButton:pressed { background: #6b4fa8; }
QPushButton:disabled { color: #6c6380; background: #221c2e; }
QPushButton#ana { background: #6b4fa8; font-weight: bold; }
QPushButton#ana:hover { background: #7c5dbd; }
QPushButton#yon { background: #3a2f52; font-size: 20px; }
QPushButton#ok { background: #6b4fa8; border-radius: 34px; font-weight: bold; font-size: 15px; }
QPushButton#guc { background: #4a2330; }
QLineEdit { background: #241d31; color: #ece6f7; border: 1px solid #3a2f52; border-radius: 8px; padding: 5px; }
QPlainTextEdit { background: #110e18; color: #b9b0cc; border: none; border-radius: 8px; font-family: monospace; }
QToolButton { color: #9a90ad; border: none; }
"""

GRI, SARI, YESIL, KIRMIZI = '#6c6380', '#d9a441', '#4caf7a', '#d9534f'


class Pencere(QMainWindow):
    def __init__(self):
        super().__init__()
        self.setWindowTitle('BT Kumanda — Mi TV Stick')
        self.ayar = QSettings('TvKumanda', 'bt_kumanda')
        self.sunucu = None        # bt_sunucu.py süreci
        self.yardimci = None      # pkexec bt_hazirla.py süreci
        self.eslesme = False      # bu Bağlan'da 3 dk eşleşme yayını açılıyor mu
        self.mod_degisti = False  # bu oturumda Bluetooth yalnızca BLE'ye alındı mı
        self.bagli = False
        self.hazir_dosya = Path(QStandardPaths.writableLocation(
            QStandardPaths.StandardLocation.RuntimeLocation) or '/tmp') / 'bt_kumanda.hazir'
        self.kur()
        self.durum('Kapalı', GRI, 'Bağlan\'a bas. Eşleşmiş Stick kendisi bağlanır; ilk seferde Stick\'te '
                                  'Ayarlar → Uzaktan kumandalar ve aksesuarlar → Aksesuar ekle → Xiaomi RC.')

    # ---------- arayüz ----------
    def kur(self):
        kok = QWidget(objectName='kok')
        dikey = QVBoxLayout(kok)
        dikey.setContentsMargins(16, 16, 16, 12)
        dikey.setSpacing(12)

        kutu = QFrame(objectName='durum')
        kl = QHBoxLayout(kutu)
        self.nokta = QLabel('●')
        self.nokta.setFont(QFont(self.font().family(), 18))
        metin = QVBoxLayout()
        self.baslik = QLabel()
        self.baslik.setFont(QFont(self.font().family(), 12, QFont.Weight.Bold))
        self.alt = QLabel(objectName='ipucu')
        self.alt.setWordWrap(True)
        metin.addWidget(self.baslik)
        metin.addWidget(self.alt)
        kl.addWidget(self.nokta)
        kl.addLayout(metin, 1)
        dikey.addWidget(kutu)

        satir = QHBoxLayout()
        self.b_baglan = self.dugme('Bağlan', lambda: self.baglan(), 'ana')
        self.b_durdur = self.dugme('Durdur', lambda: self.durdur())
        satir.addWidget(self.b_baglan)
        satir.addWidget(self.b_durdur)
        dikey.addLayout(satir)

        pad = QGridLayout()
        pad.setSpacing(8)
        for (s, k), (yazi, cmd) in {(0, 1): ('▲', 'up'), (1, 0): ('◀', 'left'), (1, 2): ('▶', 'right'),
                                     (2, 1): ('▼', 'down')}.items():
            b = self.dugme(yazi, lambda _=False, c=cmd: self.komut(c), 'yon')
            b.setFixedSize(68, 68)
            pad.addWidget(b, s, k)
        ok = self.dugme('OK', lambda: self.komut('ok'), 'ok')
        ok.setFixedSize(68, 68)
        pad.addWidget(ok, 1, 1)
        sar = QHBoxLayout()
        sar.addStretch()
        sar.addLayout(pad)
        sar.addStretch()
        dikey.addLayout(sar)

        for sira in ([('↩ Geri', 'back'), ('⌂ Ana ekran', 'home'), ('⏻ Güç', 'power')],
                     [('🔉 Ses −', 'vol-'), ('🔇 Sessiz', 'mute'), ('🔊 Ses +', 'vol+')],
                     [('⏯ Oynat', 'play'), ('☰ Menü', 'menu')]):
            h = QHBoxLayout()
            for yazi, cmd in sira:
                h.addWidget(self.dugme(yazi, lambda _=False, c=cmd: self.komut(c), 'guc' if cmd == 'power' else None))
            dikey.addLayout(h)

        dikey.addWidget(QLabel('Klavye: oklar · Enter = OK · Backspace/Esc = Geri · H = Ana ekran · '
                               '+/− = Ses · M = Sessiz · Boşluk = Oynat', objectName='ipucu', wordWrap=True))

        self.ayar_ac = QToolButton(text='▸ Ayarlar ve kayıt', checkable=True)
        self.ayar_ac.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        self.ayar_ac.toggled.connect(self.ayarlari_goster)
        dikey.addWidget(self.ayar_ac)

        self.ayar_kutu = QWidget()
        al = QVBoxLayout(self.ayar_kutu)
        al.setContentsMargins(0, 0, 0, 0)
        form = QFormLayout()
        self.e_stick = QLineEdit(self.ayar.value('stick', ''))
        self.e_stick.setPlaceholderText('boş: ilk eşleşen cihaz')
        self.e_profil = QLineEdit(self.ayar.value('profil', ''))
        self.e_profil.setPlaceholderText('boş: gömülü profil')
        sec = QPushButton('…', clicked=self.profil_sec)
        sec.setFixedWidth(36)
        ph = QHBoxLayout()
        ph.addWidget(self.e_profil)
        ph.addWidget(sec)
        form.addRow('Stick adresi', self.e_stick)
        form.addRow('Kumanda profili', ph)
        al.addLayout(form)
        b_geri = QPushButton('Bluetooth\'u normale döndür', clicked=self.normale_don)
        b_geri.setToolTip('Klasik Bluetooth\'u (kulaklık, hoparlör) yeniden açar; Stick kumandası durur')
        al.addWidget(b_geri)
        b_yeni = QPushButton('Başka cihaz eşleştir', clicked=self.baska_cihaz)
        b_yeni.setToolTip('Kayıtlı Stick adresini unutur; Bağlan\'dan sonraki 3 dakikada ilk eşleşen cihaz kabul edilir')
        al.addWidget(b_yeni)
        self.kayit = QPlainTextEdit(readOnly=True)
        self.kayit.setFocusPolicy(Qt.FocusPolicy.NoFocus)
        self.kayit.setMinimumHeight(150)
        al.addWidget(self.kayit)
        self.ayar_kutu.hide()
        dikey.addWidget(self.ayar_kutu)
        dikey.addStretch()

        self.setCentralWidget(kok)
        kok.setStyleSheet(STIL)  # yalnızca ana pencere; uyarı kutuları sistem temasında kalsın
        QShortcut(QKeySequence('Ctrl+Q'), self, self.close)
        self.b_durdur.setEnabled(False)

    def dugme(self, yazi, isle, ad=None):
        b = QPushButton(yazi)
        if ad:
            b.setObjectName(ad)
        b.setFocusPolicy(Qt.FocusPolicy.NoFocus)  # oklar pencereye gelsin
        b.clicked.connect(isle)
        return b

    def ayarlari_goster(self, acik):
        self.ayar_kutu.setVisible(acik)
        self.ayar_ac.setText(('▾' if acik else '▸') + ' Ayarlar ve kayıt')
        self.adjustSize()

    def profil_sec(self):
        d, _ = QFileDialog.getOpenFileName(self, 'Kumanda profili (xiaomi-rc-profile.json)',
                                           self.e_profil.text(), 'JSON (*.json)')
        if d:
            self.e_profil.setText(d)

    def durum(self, baslik, renk, alt=''):
        self.baslik.setText(baslik)
        self.nokta.setStyleSheet(f'color: {renk};')
        self.alt.setText(alt)

    def yaz(self, satir):
        self.kayit.appendPlainText(satir)
        try:
            KAYIT_DOSYASI.parent.mkdir(parents=True, exist_ok=True)
            with KAYIT_DOSYASI.open('a') as f:
                f.write(time.strftime('%H:%M:%S ') + satir + '\n')
        except OSError:
            pass

    def hata(self, metin):
        QMessageBox.warning(self, 'BT Kumanda', metin)

    # ---------- klavye ----------
    def keyPressEvent(self, olay):
        cmd = TUSLAR.get(Qt.Key(olay.key()))
        if cmd and not isinstance(QApplication.focusWidget(), QLineEdit):
            self.komut(cmd)
        else:
            super().keyPressEvent(olay)

    # ---------- bağlanma ----------
    def baglan(self):
        stick = self.e_stick.text().strip().upper()
        profil_yazi = self.e_profil.text().strip()
        profil = Path(os.path.expanduser(profil_yazi)) if profil_yazi else None
        if stick and not MAC.fullmatch(stick):
            return self.hata('Stick adresi geçersiz (örnek: B8:C6:AA:71:86:F1).')
        if profil is not None and not profil.is_file():
            return self.hata(f'Kumanda profili bulunamadı:\n{profil}\n\nAyarlar\'dan xiaomi-rc-profile.json dosyasını seç.')
        if self.yardimci and self.yardimci.state() != QProcess.ProcessState.NotRunning:
            return
        benim = self.sunucu.processId() if self.calisiyor() else -1
        baska = [int(p) for p in subprocess.run(['pgrep', '-f', r'xiaomi_rc\.py --target|bt_sunucu\.py --hedef'],
                                                  capture_output=True, text=True).stdout.split() if int(p) != benim]
        if baska:
            cevap = QMessageBox.question(self, 'BT Kumanda', 'Başka bir kumanda programı açık (ör. terminalden). '
                                         'İkisi çakışır. Onu kapatayım mı?')
            if cevap != QMessageBox.StandardButton.Yes:
                return
            subprocess.run(['kill', '-INT', *map(str, baska)])
            time.sleep(2)
        self.ayar.setValue('stick', stick)
        self.ayar.setValue('profil', str(profil) if profil else '')

        # Eşleşme yayını (3 dk) yalnızca gerektiğinde: kayıtlı cihaz yok, Stick yeniden eşleşmeye takıldı ya da sunucu
        # zaten açıkken tekrar Bağlan'a basıldı. Normalde açmıyoruz: sunucu kapanınca açık kalan yayın Stick'i
        # sunucusuz bilgisayara bağlıyor, Stick de "kumandam bozuldu" deyip eşleştirme animasyonuna düşüyor.
        self.eslesme = not stick or getattr(self, 'yarim', 0) >= 1 or self.calisiyor()
        self.hazir_dosya.unlink(missing_ok=True)
        if self.calisiyor():
            self.hazir_dosya.touch()  # sunucu zaten açık; yalnızca eşleşme yayını aç
        self.durum('Hazırlanıyor…', SARI, 'Yönetici şifresi sorulursa gir (Bluetooth ayarı ve eşleşme yayını için).')
        self.yardimci = QProcess(self)
        self.yardimci.setProcessChannelMode(QProcess.ProcessChannelMode.MergedChannels)
        self.yardimci.readyReadStandardOutput.connect(self.yardimci_okundu)
        self.yardimci.finished.connect(self.yardimci_bitti)
        self.yardimci.start('pkexec', [str(YARDIMCI), 'baglan', str(self.hazir_dosya)]
                            + (['eslesme'] if self.eslesme else []))

    def yardimci_okundu(self):
        for satir in bytes(self.yardimci.readAllStandardOutput()).decode(errors='replace').splitlines():
            self.yaz('[ayar] ' + satir)
            if satir.startswith('ADIM:'):
                self.mod_degisti = True
                if 'JustWorksRepairing' in satir:
                    self.yeniden = True  # bluetoothd yeniden başladı: ATT kanalı yine ona geçti, sunucu da yenilenmeli
            elif satir.startswith('AYAR:'):
                if self.calisiyor() and getattr(self, 'yeniden', False):
                    self.durdur()
                self.yeniden = False
                if not self.calisiyor():
                    self.hazir_dosya.unlink(missing_ok=True)
                    self.sunucu_baslat()
                if not self.eslesme and not self.bagli:
                    self.durum('Stick bekleniyor', SARI, 'Eşleşmiş Stick açılınca birkaç saniye içinde kendisi '
                               'bağlanır. Uzun sürerse Bağlan\'a yeniden bas (eşleşme yayını da açılır).')
            elif satir.startswith('YAYIN:') and not self.bagli:
                self.durum('Stick bekleniyor', SARI, 'Eşleşmiş Stick birkaç saniye içinde bağlanır. İlk eşleşme '
                           'için Stick\'te Aksesuar ekle → Xiaomi RC (3 dk açık).')

    def yardimci_bitti(self, kod, _):
        if kod in (126, 127):
            if not self.calisiyor():
                self.durum('İptal edildi', GRI, 'Yönetici şifresi girilmedi.')
        elif kod != 0:
            if self.bagli:  # Stick zaten bağlı: yalnızca yeni eşleşme yayını açılamadı
                self.durum('Bağlı — tuşlar gidiyor', YESIL, 'Uyarı: eşleşme yayını açılamadı (yeni Stick eşleştirmek '
                           'için gerekir). Ayrıntı "Ayarlar ve kayıt"ta.')
            else:
                self.durum('Hata', KIRMIZI, 'Ayrıntı için "Ayarlar ve kayıt"a bak.')

    # ---------- sunucu ----------
    def calisiyor(self):
        return self.sunucu is not None and self.sunucu.state() != QProcess.ProcessState.NotRunning

    def sunucu_baslat(self):
        self.sunucu = QProcess(self)
        self.sunucu.setProcessChannelMode(QProcess.ProcessChannelMode.MergedChannels)
        self.sunucu.readyReadStandardOutput.connect(self.sunucu_okundu)
        self.sunucu.finished.connect(self.sunucu_bitti)
        self.sunucu.start(sys.executable, ['-u', str(SUNUCU), '--hedef', self.ayar.value('stick') or '',
                                           '--profil', self.ayar.value('profil') or ''])
        self.b_durdur.setEnabled(True)

    def sunucu_okundu(self):
        for satir in bytes(self.sunucu.readAllStandardOutput()).decode(errors='replace').splitlines():
            if satir.startswith(('GONDERILDI', 'IZ ')):
                continue
            if satir.startswith('DURUM'):
                self.baglanti_durumu('bagli' == satir.split()[-1])
                continue
            self.yaz(satir)
            if satir.startswith('HAZIR'):
                # Stick bluetoothd'ye (sunucumuz açılmadan) bağlı kalmışsa koparalım: yeniden bağlanınca bize gelir.
                stick = self.ayar.value('stick')
                bilgi = subprocess.run(['bluetoothctl', 'info', stick], capture_output=True,
                                       text=True).stdout if stick else ''
                if re.search(r'^\s*Connected: yes', bilgi, re.M):
                    subprocess.run(['bluetoothctl', 'disconnect', stick], capture_output=True, timeout=10)
                    self.yaz('Eski bağlantı koparıldı; Stick yeniden bağlanacak.')
                self.hazir_dosya.touch()
            elif satir.startswith('BAGLANIYOR') and not self.bagli and getattr(self, 'yarim', 0) >= 2:
                pass  # uyarı ekranda kalsın
            elif satir.startswith('BAGLANIYOR') and not self.bagli:
                self.durum('Bağlanıyor…', SARI, 'Stick bağlandı, şifreli bağlantı kuruluyor.')
            elif satir.startswith('BAGLANDI'):
                self.yarim = 0
                self.baglanti_durumu(True)
            elif satir.startswith('KOPTU'):
                # Bağlanıp hiç konuşmadan kopma: Stick büyük ihtimalle "baştan eşleşme" isteyip ilk paketi kaybetti
                # (6 Aralık'ta birkaç kez; Realtek çip bağlantıyla aynı anda gelen SMP paketini kaçırıyor).
                if not self.bagli:
                    self.yarim = getattr(self, 'yarim', 0) + 1
                self.baglanti_durumu(False)
                if self.yarim >= 2:
                    self.durum('Stick yeniden eşleşmek istiyor', SARI, 'Bağlan\'a bas (eşleşme yayını açılır). Stick\'te açık bir ayar ekranı varsa Geri ile çık. '
                               'Olmazsa Ayarlar → Uzaktan kumandalar ve aksesuarlar → Xiaomi RC → Unut, sonra '
                               'Aksesuar ekle → Xiaomi RC. '
                               '(Kurulum ekranındaysa kumanda eşleştirme ekranında bekle.)')
            elif satir.startswith('ESLESME_MODU'):
                self.durum('Eşleşme modu', SARI, 'Kayıtlı cihaz yok. Stick\'te kurulum ekranındaki kumanda '
                           'eşleştirme ya da Ayarlar → Uzaktan kumandalar ve aksesuarlar → Aksesuar ekle → Xiaomi RC. '
                           'İlk eşleşen cihaz kaydedilir.')
            elif satir.startswith('YENI_HEDEF'):
                adres = satir.split()[1]
                self.ayar.setValue('stick', adres)
                self.e_stick.setText(adres)
                ad = re.search(r'^\s*Alias: (.+)$', subprocess.run(['bluetoothctl', 'info', adres],
                               capture_output=True, text=True).stdout, re.M)
                self.yaz(f'Yeni cihaz kaydedildi: {adres}' + (f' ({ad.group(1)})' if ad else ''))
            elif satir.startswith('BLUEZ_YENIDEN'):
                self.yenile_bekliyor = True
            elif satir.startswith('ESLESME onaylandı'):
                self.durum('Eşleşiyor…', SARI, 'Stick kumandayı tanıyor.')
            elif satir.startswith('HATA') and not self.bagli:
                self.durum('Hata', KIRMIZI, satir[5:])

    def baglanti_durumu(self, bagli):
        if bagli and self.bagli:
            return
        self.bagli = bagli
        if bagli:
            self.durum('Bağlı — tuşlar gidiyor', YESIL, 'Pencere açıkken klavyedeki oklar da çalışır.')
        else:
            self.durum('Stick bağlı değil', SARI, 'Stick kapalı ya da uykuda olabilir; açılınca kendisi bağlanır. '
                       'Uzun sürerse Bağlan\'a yeniden bas.')

    def sunucu_bitti(self, *_):
        self.bagli = False
        self.b_durdur.setEnabled(False)
        self.yaz('Sunucu kapandı.')
        if getattr(self, 'yenile_bekliyor', False):
            # Uykudan uyanma: bugün elle yapılan Durdur → Bağlan'ı kendimiz yapıyoruz (şifre bir kez daha sorulur).
            self.yenile_bekliyor = False
            self.durum('Bluetooth yeniden başladı', SARI, 'Toparlanıyor… Yönetici şifresi sorulursa gir.')
            QTimer.singleShot(3000, self.baglan)
            return
        self.durum('Kapalı', GRI, 'Bağlan\'a basınca yeniden başlar.')

    def komut(self, cmd):
        if not self.calisiyor():
            self.durum('Kapalı', GRI, 'Önce Bağlan\'a bas.')
            return
        self.sunucu.write((cmd + '\n').encode())

    def durdur(self):
        if self.calisiyor():
            self.sunucu.write(b'quit\n')
            if not self.sunucu.waitForFinished(3000):
                self.sunucu.terminate()
                if not self.sunucu.waitForFinished(2000):
                    self.sunucu.kill()

    def baska_cihaz(self):
        cevap = QMessageBox.question(self, 'BT Kumanda', 'Kayıtlı cihaz unutulsun mu?\nSonra Bağlan\'a bas; 3 dakika '
                                     'içinde ilk eşleşen cihaz yeni Stick olarak kaydedilir.')
        if cevap != QMessageBox.StandardButton.Yes:
            return
        self.durdur()
        eski = self.ayar.value('stick')
        if eski:  # açık kalan bağlantı yeni sunucuya geçmez; koparalım (eşleşme kaydı Stick'te ve bilgisayarda kalır)
            subprocess.run(['bluetoothctl', 'disconnect', eski], capture_output=True, timeout=10)
        self.ayar.setValue('stick', '')
        self.e_stick.setText('')
        self.yaz('Kayıtlı cihaz unutuldu; eşleşme modu.')
        self.durum('Eşleşme modu', SARI, 'Bağlan\'a bas, sonra Stick\'te kumanda eşleştirmeyi başlat.')

    def normale_don(self):
        # Önce sunucu kapanır (kendi D-Bus yayını da onunla kalkar), sonra yardımcı eşleşme yayınını kaldırıp çipi
        # kapatıp açar. Ters sıra (6 Aralık 19:42) kötüydü: çip açılınca bluetoothd sunucunun yayınını yeniden açtı,
        # Stick bağlandı, sonra sunucu kapandı → Stick sunucusuz kaldı ve eşleştirme animasyonuna düştü.
        self.durdur()
        sonuc = subprocess.run(['pkexec', str(YARDIMCI), 'geri'], capture_output=True, text=True)
        self.yaz('[ayar] ' + (sonuc.stdout or sonuc.stderr).strip())
        if sonuc.returncode == 0:
            self.mod_degisti = False
            self.durum('Bluetooth normal', GRI, 'Kulaklık vb. yeniden çalışır. Stick için tekrar Bağlan.')

    def closeEvent(self, olay):
        if self.mod_degisti:
            cevap = QMessageBox.question(
                self, 'BT Kumanda', 'Bluetooth yalnızca BLE\'de kaldı (kulaklık, hoparlör çalışmaz).\n'
                'Normale döndüreyim mi?')
            if cevap == QMessageBox.StandardButton.Yes:
                self.normale_don()
        self.durdur()
        self.hazir_dosya.unlink(missing_ok=True)
        olay.accept()


def main():
    app = QApplication(sys.argv)
    app.setApplicationName('BT Kumanda')
    app.setDesktopFileName('bt-kumanda')
    p = Pencere()
    p.setMinimumWidth(360)
    p.resize(380, 600)
    p.show()
    sys.exit(app.exec())


if __name__ == '__main__':
    main()
