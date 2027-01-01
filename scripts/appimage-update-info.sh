#!/usr/bin/env bash
# Writes into the starter program of an AppImage where new versions are: the latest release on GitHub.
#   scripts/appimage-update-info.sh runtime
# The starter has an empty section for it. See https://docs.appimage.org/packaging-guide/optional/updates.html
set -euo pipefail
file=${1:?Which file?}
info='gh-releases-zsync|Jackpison|AirCast|latest|AirCast-*-Linux.AppImage.zsync'
read -r offset size < <(LC_ALL=C readelf -SW "$file" | sed -n 's/.* \.upd_info  *[A-Z]*  *[0-9a-f]*  *\([0-9a-f]*\)  *\([0-9a-f]*\) .*/\1 \2/p')
[ $((16#$size)) -gt ${#info} ] || { echo "No room for the update information in $file" >&2; exit 1; }
printf %s "$info" | dd of="$file" bs=1 seek=$((16#$offset)) conv=notrunc status=none
chmod +x "$file"
[ "$("$file" --appimage-updateinformation)" = "$info" ] || { echo "$file does not report its update information" >&2; exit 1; }
