#!/usr/bin/env bash
# BT Kumanda penceresinin yönetici yetkisi isteyen kısmı (pkexec ile çalışır, tek şifre sorusu).
#   bt_hazirla.sh baglan <hazır-dosyası> : yalnızca BLE + gerçek adres; sunucu hazır olunca 3 dk eşleşme yayını
#   bt_hazirla.sh geri                   : Bluetooth'u normale döndür (klasik Bluetooth açık)
# Bir kez: /etc/bluetooth/main.conf'a JustWorksRepairing = confirm yazar (aşağıda neden).
#
# Neden gerçek adres: bluetoothd ve çekirdek ATT kanalını çipin gerçek adresine bağlar; ikinci adresle (static-addr)
# Stick eşleşir ama servis sorusu cevapsız kalır (docs/notlar/bluetooth-kumanda.md).
set -u
ADV_D=03ff000006084d4920524303021218040d040500020a00   # FF 00 00 · "MI RC" · HID 1812 · sınıf 000504 · TX 0
ADV_S=0a095869616f6d69205243                           # tarama yanıtı: "Xiaomi RC"
SURE=180

# Çipin numarası sabit değil: uykudan uyanınca USB çip yeniden tanınıp hci0 → hci1 olabiliyor (6 Aralık 18:25).
IDX=$(btmgmt info 2>/dev/null | sed -n 's/^hci\([0-9]\+\):.*Primary controller.*/\1/p' | head -1)
IDX=${IDX:-0}
mgmt() { btmgmt --index "$IDX" "$@"; }
ayarlar() { mgmt info | sed -n 's/.*current settings: //p' | head -1; }

case "${1:-}" in
  baglan)
    HAZIR=${2:?hazır dosyası}
    # Stick bir aksilikten sonra "baştan eşleşelim" diyebiliyor; bluetoothd eşleşmiş cihazın yeniden eşleşmesini
    # varsayılan olarak reddeder (never). "confirm": ajana sorar; BT Kumanda sunucusu yalnızca hedef Stick'i onaylar.
    if ! grep -qE '^JustWorksRepairing *= *confirm' /etc/bluetooth/main.conf; then
      echo "ADIM: Yeniden eşleşmeye izin veriliyor (JustWorksRepairing = confirm)"
      sed -i -E 's/^#? *JustWorksRepairing *=.*/JustWorksRepairing = confirm/' /etc/bluetooth/main.conf
      grep -qE '^JustWorksRepairing' /etc/bluetooth/main.conf || \
        sed -i '0,/^\[General\]/s//[General]\nJustWorksRepairing = confirm/' /etc/bluetooth/main.conf
      systemctl restart bluetooth
      for _ in $(seq 20); do mgmt info 2>/dev/null | grep -q 'current settings:.*powered' && break; sleep 0.5; done
      sleep 1
    fi
    s=$(ayarlar)
    if [[ " $s " == *" br/edr "* || " $s " == *" static-addr "* || " $s " != *" powered "* ]]; then
      echo "ADIM: Bluetooth yalnızca BLE'ye alınıyor"
      for k in "power off" "bredr off" "static-addr 00:00:00:00:00:00" "power on"; do
        cikti=$(mgmt $k 2>&1) || echo "UYARI: btmgmt $k: $(echo "$cikti" | tail -1)"
        echo "$cikti" | grep -qiE 'fail|error|invalid|busy|rejected|not supported' && \
          echo "UYARI: btmgmt $k: $(echo "$cikti" | grep -iE 'fail|error|invalid|busy|rejected|not supported' | tail -1)"
      done
    fi
    echo "AYAR: $(ayarlar)"
    for _ in $(seq 60); do [ -e "$HAZIR" ] && break; sleep 0.5; done
    [ -e "$HAZIR" ] || { echo "HATA: sunucu hazır olmadı"; exit 1; }
    mgmt rm-adv 1 >/dev/null 2>&1
    cikti=$(mgmt add-adv -c -l -t "$SURE" -d "$ADV_D" -s "$ADV_S" 1 2>&1)
    if [ $? -eq 0 ] && ! echo "$cikti" | grep -qiE 'fail|error|invalid|busy|rejected'; then
      echo "YAYIN: $SURE"
    else
      echo "HATA: eşleşme yayını açılamadı: $(echo "$cikti" | tail -2 | tr '\n' ' ')"; exit 1
    fi
    ;;
  geri)
    mgmt rm-adv 1 >/dev/null 2>&1
    mgmt power off >/dev/null
    mgmt bredr on >/dev/null
    mgmt power on >/dev/null
    echo "AYAR: $(ayarlar)"
    ;;
  *) echo "kullanım: $0 baglan <dosya> | geri"; exit 2 ;;
esac
