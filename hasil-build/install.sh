#!/usr/bin/env bash
# Installer Kontol OS. Pakai GRUB Linux yang sudah ada (BIOS maupun UEFI).
set -euo pipefail
die(){ echo "ERROR: $*" >&2; exit 1; }
usage(){ cat <<U
sudo ./install.sh shrink /dev/sda3 2   # kecilkan sda3 2 GB (harus TIDAK ter-mount)
sudo ./install.sh free   /dev/sda  2   # pakai 2 GB ruang kosong di disk
sudo ./install.sh use    /dev/sda4     # format partisi cadangan (ISINYA HILANG)
U
exit 1; }
[[ $EUID -eq 0 ]] || die "jalankan dengan sudo"
[[ $# -ge 2 ]] || usage
MODE=$1; DEV=$2; GB=${3:-}
KERNEL="$(dirname "$(readlink -f "$0")")/kernel.elf"
[[ -f $KERNEL ]] || die "kernel.elf tidak ada di folder installer"
for c in sfdisk partx lsblk mkfs.ext4 blkid grub-file; do command -v $c >/dev/null || command -v ${c/grub-/grub2-} >/dev/null || die "butuh $c"; done
GF=$(command -v grub-file || command -v grub2-file)
"$GF" --is-x86-multiboot2 "$KERNEL" || die "kernel.elf rusak"
[[ -b $DEV ]] || die "$DEV bukan block device"
UPD=$(command -v update-grub || true)
MK=$(command -v grub-mkconfig || command -v grub2-mkconfig || true)
[[ -n $UPD$MK ]] || die "GRUB tidak ditemukan"
confirm(){ lsblk -o NAME,SIZE,FSTYPE,LABEL,MOUNTPOINTS; read -rp "$1 Ketik YA: " a; [[ $a == YA ]] || die "dibatalkan"; }
backup(){ local f="/root/partisi-$(basename "$1")-$(date +%s).bak"; sfdisk -d "$1" > "$f"; echo "Backup tabel partisi: $f"; }
parts(){ lsblk -lnpo NAME,TYPE "$1" | awk '$2=="part"{print $1}' | sort; }
add_part(){ # disk, baris sfdisk
  local before; before=$(parts "$1")
  echo "$2" | sfdisk --append --force --no-reread "$1"
  partx -u "$1"; udevadm settle
  NEW=$(comm -13 <(echo "$before") <(parts "$1"))
  [[ -b $NEW ]] || die "partisi baru tidak terdeteksi, reboot lalu pakai mode 'use'"
}
case $MODE in
shrink)
  [[ $GB =~ ^[1-9][0-9]*$ ]] || usage
  findmnt -S "$DEV" >/dev/null && die "$DEV sedang ter-mount. Partisi root yang aktif tidak bisa dikecilkan; pakai mode 'free'/'use'"
  [[ $(blkid -o value -s TYPE "$DEV") == ext4 ]] || die "shrink hanya untuk ext4"
  N=$(basename "$DEV"); NUM=$(cat /sys/class/block/$N/partition)
  DISK=/dev/$(lsblk -no PKNAME "$DEV")
  [[ $(blockdev --getss "$DISK") == 512 ]] || die "sektor bukan 512 byte"
  if [[ $(blkid -o value -s PTTYPE "$DISK") == dos ]]; then
    (( NUM <= 4 && $(parts "$DISK" | wc -l) < 4 )) || die "tabel MBR tidak muat / partisi logical tidak didukung"
  fi
  OLD=$(cat /sys/class/block/$N/size); START=$(cat /sys/class/block/$N/start)
  KEEP=$(( (OLD - GB*2097152) / 2048 * 2048 ))
  (( KEEP > 0 )) || die "ukuran terlalu besar"
  confirm "Kecilkan $DEV sebesar $GB GB? Backup data penting dulu."
  backup "$DISK"
  e2fsck -f "$DEV" || [[ $? -eq 1 ]] || die "filesystem bermasalah"
  resize2fs "$DEV" "${KEEP}s"   # gagal di sini = tabel partisi belum diubah
  echo ",${KEEP}" | sfdisk --force --no-reread -N "$NUM" "$DISK"
  partx -u "$DISK"; udevadm settle
  add_part "$DISK" "$((START+KEEP)),$((OLD-KEEP)),L" ;;
free)
  [[ $GB =~ ^[1-9][0-9]*$ ]] || usage
  confirm "Buat partisi $GB GB di ruang kosong $DEV?"
  backup "$DEV"
  add_part "$DEV" ",${GB}GiB,L" ;;
use)
  findmnt -S "$DEV" >/dev/null && die "$DEV sedang ter-mount"
  [[ -n $(lsblk -no PKNAME "$DEV") ]] || die "harus partisi, bukan disk"
  T=$(blkid -o value -s TYPE "$DEV" || true)
  [[ -z $T || $T == ext4 ]] || die "$DEV berisi $T; hanya partisi kosong atau ext4 yang boleh"
  PT=$(lsblk -no PARTTYPE "$DEV" | tr A-Z a-z)
  case $PT in c12a7328-*|0xef|e3c9e316-*|de94bba4-*) die "$DEV partisi sistem (EFI/Windows)";; esac
  confirm "SEMUA ISI $DEV AKAN DIHAPUS."
  NEW=$DEV ;;
*) usage ;;
esac
mkfs.ext4 -F -L KONTOLOS "$NEW"
M=$(mktemp -d); mount "$NEW" "$M"
mkdir -p "$M/boot"; cp "$KERNEL" "$M/boot/"; umount "$M"; rmdir "$M"
UUID=$(blkid -o value -s UUID "$NEW")
rm -f /etc/grub.d/41_x200os
cat > /etc/grub.d/41_kontolos <<G
#!/bin/sh
cat <<'E'
menuentry "Kontol OS" {
  insmod part_gpt
  insmod part_msdos
  insmod ext2
  insmod all_video
  search --no-floppy --fs-uuid --set=root $UUID
  multiboot2 /boot/kernel.elf
  boot
}
E
G
chmod +x /etc/grub.d/41_kontolos
if [[ -n $UPD ]]; then "$UPD"; else
  CFG=/boot/grub/grub.cfg; [[ -d /boot/grub2 ]] && CFG=/boot/grub2/grub.cfg
  "$MK" -o "$CFG"; fi
echo "Selesai. Kontol OS ada di $NEW. Reboot, tahan Shift/Esc untuk menu GRUB."
