#!/usr/bin/env bash
# Removes the SallyOS GRUB entry. The SALLYOS partition is kept.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run with sudo"; exit 1; }
rm -f /etc/grub.d/41_sallyos /boot/sallyos.bin
MKCFG=$(command -v grub-mkconfig || command -v grub2-mkconfig)
CFG=/boot/grub/grub.cfg; [ -d /boot/grub2 ] && CFG=/boot/grub2/grub.cfg
"$MKCFG" -o "$CFG"
