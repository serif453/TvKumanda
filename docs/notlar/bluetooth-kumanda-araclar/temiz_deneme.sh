#!/usr/bin/env bash
# Mi TV Stick: temiz Bluetooth kumanda emülasyonu (docs/notlar/bluetooth-kumanda.md → Devam planı).
# Çalıştırma (fish'te de olur):  bash temiz_deneme.sh
# Ön koşul: ~/xiaomi-mibox-bt-remote, fix_bluez_pnp.py --apply yapılmış, profil sadeleştirilmiş.
#
# 6 Aralık 13:45 dersi: bluetoothd'nin GATT sunucusu (BlueZ 5.88) çipin GERÇEK adresinde dinler; ikinci adres
# (static-addr) yalnızca gerçek adresi olmayan çiplerde kullanılır. static-addr ile Stick eşleşir ama "servislerin
# ne?" sorusu cevapsız kalır, çekirdek bağlantıyı 2-4 sn'de keser. Bu yüzden gerçek adres + bredr off.
#
# Emülatör arka planda kalır; tuş göndermek için:  echo down > /tmp/xrc.in   (up left right ok back home status ...)
set -u
STICK=B8:C6:AA:71:86:F1
DIR=~/xiaomi-mibox-bt-remote
ADV_D=03ff000006084d4920524303021218040d040500020a00
ADV_S=0a095869616f6d69205243
FIFO=/tmp/xrc.in
KAYIT=~/bt-deneme-$(date +%H%M)
mkdir -p "$KAYIT"

adim() { printf '\n\e[1;35m== %s\e[0m\n' "$*"; }

sudo -v || exit 1
( while true; do sudo -n -v; sleep 50; done ) 2>/dev/null & SUDO_TUT=$!
trap 'kill $SUDO_TUT 2>/dev/null; sudo pkill -INT -f "btmon -w" 2>/dev/null' EXIT

adim "1) Eski emülatörü kapat"
pkill -INT -f 'xiaomi_rc.py --target' 2>/dev/null && sleep 2
pkill -f "tail -f $FIFO" 2>/dev/null
true

adim "2) Gerçek adres, yalnızca BLE (bluetoothd yalnızca gerçek adreste dinliyor)"
sudo btmgmt power off >/dev/null
sudo btmgmt bredr off >/dev/null
sudo btmgmt static-addr 00:00:00:00:00:00 >/dev/null   # eski C0:4B:... kalmasın
sudo btmgmt power on >/dev/null
btmgmt info | grep -E 'addr|current'
if btmgmt info | grep -q 'current settings:.*static-addr'; then
  echo "Çip hâlâ ikinci adreste; dur."; exit 1
fi
bluetoothctl remove "$STICK" >/dev/null 2>&1; echo "Stick kaydı silindi (bilgisayar tarafı)."

adim "3) Emülatör (bir daha yeniden başlatılmayacak)"
rm -f "$FIFO"; mkfifo "$FIFO"
# <> : boru okuma-yazma açılır; yazan kapanınca emülatör EOF görmez, echo da hiç takılmaz.
(cd "$DIR" && exec python3 -u xiaomi_rc.py --target "$STICK" <>"$FIFO" >"$KAYIT/emulator.log" 2>&1) &
for _ in $(seq 30); do grep -q GOTOWE "$KAYIT/emulator.log" 2>/dev/null && break; sleep 1; done
grep -q GOTOWE "$KAYIT/emulator.log" && echo "Emülatör hazır." || { echo "Emülatör açılmadı:"; cat "$KAYIT/emulator.log"; exit 1; }

adim "4) Eşleşme yayını + btmon kaydı"
sudo btmon -w "$KAYIT/eslesme.snoop" >/dev/null 2>&1 &
sleep 1
sudo btmgmt add-adv -c -l -d "$ADV_D" -s "$ADV_S" 1 >/dev/null
echo "Yayın açık; Stick'in eşleşmesi bekleniyor (en çok 3 dk)..."
for i in $(seq 90); do
  bluetoothctl info "$STICK" 2>/dev/null | grep -q 'Bonded: yes' && { echo "EŞLEŞTİ ($((i*2)) sn)"; break; }
  sleep 2
done
sudo btmgmt rm-adv 1 >/dev/null
bluetoothctl info "$STICK" 2>/dev/null | grep -E 'Name|Bonded|Connected'
echo "20 sn bekleniyor (Stick servisleri tarasın)..."; sleep 20
bluetoothctl info "$STICK" 2>/dev/null | grep -E '^\s+Connected'
echo status > "$FIFO"; sleep 2
for t in down down up; do echo "$t" > "$FIFO"; sleep 2; done

adim "5) Kayıt"
sudo pkill -INT -f "btmon -w" ; sleep 1
sudo btmon -r "$KAYIT/eslesme.snoop" > "$KAYIT/eslesme.txt" 2>&1
sudo chown -R "$USER" "$KAYIT"
echo "--- Emülatör son satırlar:"; tail -12 "$KAYIT/emulator.log"
echo "--- btmon özeti:"
for k in 'Read By Group Type Request' 'Read By Group Type Response' 'Write Request' 'Handle Value Notification' \
         'Error Response' 'Disconnect Complete'; do
  printf '%-28s %s\n' "$k" "$(grep -c "$k" "$KAYIT/eslesme.txt")"
done
echo
echo "Kayıtlar: $KAYIT   (emülatör açık kalıyor; Stick ekranında seçim aşağı/yukarı oynadı mı?)"
echo "Tuş göndermek için:  echo down > $FIFO   /   echo ok > $FIFO"
