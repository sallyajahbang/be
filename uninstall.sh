#!/usr/bin/env bash
# Menghapus menu GRUB SallyOS. Partisi SALLYOS tidak dihapus.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "jalankan dengan sudo"; exit 1; }
rm -f /etc/grub.d/41_sallyos /boot/sallyos.bin
MKCFG=$(command -v grub-mkconfig || command -v grub2-mkconfig)
CFG=/boot/grub/grub.cfg; [ -d /boot/grub2 ] && CFG=/boot/grub2/grub.cfg
"$MKCFG" -o "$CFG"
