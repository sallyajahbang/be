#!/usr/bin/env bash
# Installer SallyOS
#   sudo ./install.sh --boot                 tanpa ubah partisi (kernel di /boot)
#   sudo ./install.sh --shrink /dev/sdXN     perkecil partisi ext4 (TIDAK ter-mount)
set -euo pipefail
die(){ echo "ERROR: $*" >&2; exit 1; }
HERE=$(cd "$(dirname "$0")" && pwd)
KERNEL="$HERE/sallyos.bin"
SIZE_MB=256
ADD=$((SIZE_MB * 2048))

[ "$(id -u)" = 0 ] || die "jalankan dengan sudo"
[ -f "$KERNEL" ] || die "sallyos.bin tidak ada"
MKCFG=$(command -v grub-mkconfig || command -v grub2-mkconfig) || die "GRUB tidak ditemukan"
PROBE=$(command -v grub-probe || command -v grub2-probe) || die "grub-probe tidak ditemukan"
RELPATH=$(command -v grub-mkrelpath || command -v grub2-mkrelpath) || die "grub-mkrelpath tidak ditemukan"
CFG=/boot/grub/grub.cfg; [ -d /boot/grub2 ] && CFG=/boot/grub2/grub.cfg
if command -v mokutil >/dev/null && mokutil --sb-state 2>/dev/null | grep -q enabled; then
  die "matikan Secure Boot di BIOS dulu"
fi

add_entry(){ # $1=uuid $2=path kernel
  cat > /etc/grub.d/41_sallyos <<EOF
#!/bin/sh
cat <<'MENU'
menuentry "SallyOS" {
    insmod part_gpt
    insmod part_msdos
    insmod ext2
    insmod all_video
    search --no-floppy --fs-uuid --set=root $1
    set gfxpayload=keep
    multiboot2 $2
    boot
}
MENU
EOF
  chmod +x /etc/grub.d/41_sallyos
  "$MKCFG" -o "$CFG"
  echo "Selesai. Reboot, tahan Shift (BIOS) atau tekan Esc (EFI), lalu pilih SallyOS."
}

case "${1:-}" in
--boot)
  cp "$KERNEL" /boot/sallyos.bin
  UUID=$("$PROBE" --target=fs_uuid /boot/sallyos.bin)
  REL=$("$RELPATH" /boot/sallyos.bin)
  add_entry "$UUID" "$REL"
  ;;
--shrink)
  case "$(findmnt -no FSTYPE /)" in
    overlay|squashfs|tmpfs|aufs) die "ini sistem live: menu GRUB tidak akan tersimpan. Pakai --boot dari Linux yang terpasang" ;;
  esac
  PART=$(readlink -f "${2:?contoh: --shrink /dev/sda3}")
  [ -b "$PART" ] || die "$PART bukan partisi"
  SYS=/sys/class/block/$(basename "$PART")
  [ -f "$SYS/partition" ] || die "$PART bukan partisi"
  NUM=$(cat "$SYS/partition"); START=$(cat "$SYS/start"); OLD=$(cat "$SYS/size")
  DISK=/dev/$(basename "$(dirname "$(readlink -f "$SYS")")")
  [ "$(cat /sys/class/block/$(basename "$DISK")/queue/logical_block_size)" = 512 ] || die "hanya disk sektor 512 byte"
  findmnt -rn -S "$PART" >/dev/null && die "$PART sedang ter-mount. Partisi root tidak bisa diperkecil dari sistem yang sedang jalan; pakai --boot"
  grep -q "^$PART " /proc/swaps && die "$PART dipakai swap"
  [ "$(blkid -o value -s TYPE "$PART")" = ext4 ] || die "hanya mendukung ext4"
  if sfdisk -d "$DISK" | grep -q '^label: dos'; then
    [ "$NUM" -le 4 ] || die "partisi logical MBR belum didukung"
    [ "$(sfdisk -d "$DISK" | grep -c "^$DISK")" -lt 4 ] || die "MBR sudah punya 4 partisi"
  fi
  NEW=$(( (OLD - ADD) / 2048 * 2048 ))
  [ "$NEW" -gt 0 ] || die "partisi terlalu kecil"

  lsblk -o NAME,SIZE,FSTYPE,LABEL,MOUNTPOINT "$DISK"
  echo "$PART akan dikurangi ${SIZE_MB} MB. BACKUP data penting dan colok charger."
  read -rp "Ketik YA untuk lanjut: " ok; [ "$ok" = YA ] || die "dibatalkan"

  BACKUP=/root/sallyos-partisi-$(date +%s).sfdisk
  sfdisk -d "$DISK" > "$BACKUP"; echo "Backup tabel partisi: $BACKUP"
  rc=0; e2fsck -f -p "$PART" || rc=$?
  [ $rc -le 1 ] || die "filesystem bermasalah (e2fsck $rc)"
  resize2fs "$PART" "${NEW}s"    # berhenti di sini kalau data tidak muat
  echo ",$NEW" | sfdisk --no-reread -N "$NUM" "$DISK"
  echo "start=$((START + NEW)), size=$ADD, type=linux" | sfdisk --no-reread --append "$DISK"
  partx -u "$DISK"; command -v udevadm >/dev/null && udevadm settle; sleep 2

  NEWPART=
  for p in /sys/class/block/$(basename "$DISK")*/start; do
    [ "$(cat "$p")" = $((START + NEW)) ] && NEWPART=/dev/$(basename "$(dirname "$p")")
  done
  [ -b "$NEWPART" ] || die "partisi baru tidak terdeteksi, reboot lalu cek lsblk"
  mkfs.ext4 -q -F -L SALLYOS "$NEWPART"
  MNT=$(mktemp -d); mount "$NEWPART" "$MNT"
  mkdir -p "$MNT/boot"; cp "$KERNEL" "$MNT/boot/sallyos.bin"
  umount "$MNT"; rmdir "$MNT"
  add_entry "$(blkid -o value -s UUID "$NEWPART")" /boot/sallyos.bin
  ;;
*)
  lsblk -o NAME,SIZE,FSTYPE,MOUNTPOINT
  sed -n '2,4p' "$0"
  ;;
esac
