#!/usr/bin/env bash
# SallyOS installer
#   sudo ./install.sh --boot                 no partition changes (kernel in /boot)
#   sudo ./install.sh --shrink /dev/sdXN     shrink an ext4 partition (NOT mounted)
set -euo pipefail
die(){ echo "ERROR: $*" >&2; exit 1; }
HERE=$(cd "$(dirname "$0")" && pwd)
KERNEL="$HERE/sallyos.bin"
SIZE_MB=256
ADD=$((SIZE_MB * 2048))

[ "$(id -u)" = 0 ] || die "run with sudo"
[ -f "$KERNEL" ] || die "sallyos.bin is missing"
MKCFG=$(command -v grub-mkconfig || command -v grub2-mkconfig) || die "GRUB not found"
PROBE=$(command -v grub-probe || command -v grub2-probe) || die "grub-probe not found"
RELPATH=$(command -v grub-mkrelpath || command -v grub2-mkrelpath) || die "grub-mkrelpath not found"
CFG=/boot/grub/grub.cfg; [ -d /boot/grub2 ] && CFG=/boot/grub2/grub.cfg
if command -v mokutil >/dev/null && mokutil --sb-state 2>/dev/null | grep -q enabled; then
  die "disable Secure Boot in the BIOS first"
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
    set gfxmode=1366x768,auto
    set gfxpayload=1366x768x32,1366x768,auto
    multiboot2 $2
    boot
}
menuentry "SallyOS (safe video)" {
    insmod part_gpt
    insmod part_msdos
    insmod ext2
    insmod all_video
    search --no-floppy --fs-uuid --set=root $1
    multiboot2 $2 nogpu
    boot
}
MENU
EOF
  chmod +x /etc/grub.d/41_sallyos
  "$MKCFG" -o "$CFG"
  echo "Done. Reboot, hold Shift (BIOS) or press Esc (EFI), then pick SallyOS."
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
    overlay|squashfs|tmpfs|aufs) die "this is a live system: the GRUB entry would not persist. Use --boot from an installed Linux" ;;
  esac
  PART=$(readlink -f "${2:?example: --shrink /dev/sda3}")
  [ -b "$PART" ] || die "$PART is not a partition"
  SYS=/sys/class/block/$(basename "$PART")
  [ -f "$SYS/partition" ] || die "$PART is not a partition"
  NUM=$(cat "$SYS/partition"); START=$(cat "$SYS/start"); OLD=$(cat "$SYS/size")
  DISK=/dev/$(basename "$(dirname "$(readlink -f "$SYS")")")
  [ "$(cat /sys/class/block/$(basename "$DISK")/queue/logical_block_size)" = 512 ] || die "only 512-byte sector disks are supported"
  findmnt -rn -S "$PART" >/dev/null && die "$PART is mounted. A running root partition cannot be shrunk; use --boot"
  grep -q "^$PART " /proc/swaps && die "$PART is used as swap"
  [ "$(blkid -o value -s TYPE "$PART")" = ext4 ] || die "only ext4 is supported"
  if sfdisk -d "$DISK" | grep -q '^label: dos'; then
    [ "$NUM" -le 4 ] || die "MBR logical partitions are not supported"
    [ "$(sfdisk -d "$DISK" | grep -c "^$DISK")" -lt 4 ] || die "MBR already has 4 partitions"
  fi
  NEW=$(( (OLD - ADD) / 2048 * 2048 ))
  [ "$NEW" -gt 0 ] || die "partition too small"

  lsblk -o NAME,SIZE,FSTYPE,LABEL,MOUNTPOINT "$DISK"
  echo "$PART will shrink by ${SIZE_MB} MB. BACK UP important data and plug in the charger."
  read -rp "Type YES to continue: " ok; [ "$ok" = YES ] || die "cancelled"

  BACKUP=/root/sallyos-partitions-$(date +%s).sfdisk
  sfdisk -d "$DISK" > "$BACKUP"; echo "Partition table backup: $BACKUP"
  rc=0; e2fsck -f -p "$PART" || rc=$?
  [ $rc -le 1 ] || die "filesystem has problems (e2fsck $rc)"
  resize2fs "$PART" "${NEW}s"    # stops here if the data does not fit
  echo ",$NEW" | sfdisk --no-reread -N "$NUM" "$DISK"
  echo "start=$((START + NEW)), size=$ADD, type=linux" | sfdisk --no-reread --append "$DISK"
  partx -u "$DISK"; command -v udevadm >/dev/null && udevadm settle; sleep 2

  NEWPART=
  for p in /sys/class/block/$(basename "$DISK")*/start; do
    [ "$(cat "$p")" = $((START + NEW)) ] && NEWPART=/dev/$(basename "$(dirname "$p")")
  done
  [ -b "$NEWPART" ] || die "new partition not detected, reboot and check lsblk"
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
