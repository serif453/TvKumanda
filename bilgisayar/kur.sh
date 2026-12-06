#!/usr/bin/env bash
# BT Kumanda ayrı depoya taşındı: https://github.com/serif453/mi-box-mi-tv-stick-linux-remote
# Bu betik eski kurulum satırı çalışmaya devam etsin diye yeni kurulum betiğine yönlendirir.
set -euo pipefail
YENI=https://raw.githubusercontent.com/serif453/mi-box-mi-tv-stick-linux-remote/main/kur.sh
if command -v wget >/dev/null; then wget -qO- "$YENI" | bash -s -- "$@"; else curl -fsSL "$YENI" | bash -s -- "$@"; fi
