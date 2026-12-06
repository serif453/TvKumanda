#!/usr/bin/env bash
# Klavyeden Mi TV Stick kumandası: temiz_deneme.sh ile açılan emülatöre (/tmp/xrc.in) tuş gönderir.
# Oklar = yön, Enter = OK, Backspace = Geri, h = Ana ekran, p = Güç, + / - = ses, m = sessiz, s = durum, q = çıkış.
FIFO=${1:-/tmp/xrc.in}   # sunucu için: kumanda.sh <sunucunun giriş borusu>
[ -p "$FIFO" ] || { echo "Emülatör açık değil (önce temiz_deneme.sh)."; exit 1; }
gonder() { echo "$1" > "$FIFO"; printf '\r%-12s' "$1"; }
echo "Oklar · Enter=OK · Backspace=Geri · h=Ana ekran · p=Güç · +/-=Ses · m=Sessiz · s=Durum · q=Çıkış"
while IFS= read -rsn1 k; do
  case "$k" in
    $'\e') read -rsn2 -t 0.05 r
           case "$r" in '[A') gonder up;; '[B') gonder down;; '[C') gonder right;; '[D') gonder left;; esac ;;
    '') gonder ok ;;
    $'\x7f'|$'\b') gonder back ;;
    h) gonder home ;; p) gonder power ;; +) gonder vol+ ;; -) gonder vol- ;; m) gonder mute ;;
    s) gonder status ;; q) echo; break ;;
  esac
done
