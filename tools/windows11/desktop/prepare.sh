#!/usr/bin/env bash
# Build a fresh test disk on a disposable runner. Never edit a user's existing disk.
set -euo pipefail
root=$1
iso=$2
tools=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
mkdir "$work/media" "$work/os"
disk="$root/windows.raw"
helper="$root/image-tools-v3.img"
test -d "$root" && test ! -e "$disk" && test ! -e "$helper"
loop=""
cleanup() {
    mountpoint -q "$work/os" && umount "$work/os"
    mountpoint -q "$work/media" && umount "$work/media"
    if [[ -n "$loop" ]]; then losetup -d "$loop"; fi
}
trap cleanup EXIT
mount -o loop,ro "$iso" "$work/media"
wim="$work/media/sources/install.wim"
wiminfo "$wim" 1
truncate -s 80G "$disk"
sgdisk -n 1:2048:+260M -t 1:ef00 -n 2:0:+16M -t 2:0c01 -n 3:0:0 -t 3:0700 "$disk"
loop=$(losetup --find --show --partscan "$disk")
udevadm settle
mkfs.fat -F 32 -n NTH_EFI "${loop}p1"
mkntfs -F -Q -L NTH_WIN "${loop}p3"
wimapply "$wim" 1 "${loop}p3" --check >"$work/wimapply.log" 2>&1 || { tail -c 2500 "$work/wimapply.log"; exit 1; }
mount -t ntfs-3g "${loop}p3" "$work/os"
test -f "$work/os/Windows/System32/winload.efi"
mkdir -p "$work/os/Windows/Panther" "$work/os/GameDeskLab"
python3 "$tools/answer.py" "$work/os/Windows/Panther/unattend.xml"
touch "$work/os/GameDeskLab/TEST-ONLY"
# This USB only installs the Microsoft EFI loader onto the disposable virtual disk.
truncate -s 16M "$helper"
mkfs.fat -n NTHLAB "$helper"
sed 's/$/\r/' "$tools/EFI.CMD" >"$work/NTHIMAGE.CMD"
mcopy -i "$helper" "$work/NTHIMAGE.CMD" ::NTHIMAGE.CMD
sync
chown --reference="$root" "$disk" "$helper"
chmod 600 "$disk" "$helper"
du -h "$disk"
