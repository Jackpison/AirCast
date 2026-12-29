#!/usr/bin/env bash
# Prints the GitHub release notes of one version, taken from CHANGELOG.md.
#   scripts/release-notes.sh 0.2.0
set -euo pipefail
cd "$(dirname "$0")/.."
version=${1:?Which version?}
repo=https://github.com/${GITHUB_REPOSITORY:-Jackpison/AirCast}
get() { printf '[%s](%s/releases/download/v%s/AirCast-%s-%s)' "$2" "$repo" "$version" "$version" "$1"; }

changes=$(awk -v heading="## [$version]" '
  index($0, heading) == 1 { on = 1; next }
  on && /^## / { exit }
  on { print }' CHANGELOG.md)
[ -n "${changes//[[:space:]]/}" ] || { echo "CHANGELOG.md has no notes under '## [$version]'" >&2; exit 1; }
previous=$(git tag --list 'v*' --sort=-v:refname | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | awk -v v="v$version" 'found && !done { print; done = 1 } $0 == v { found = 1 }' || true)

# "What's new" on the TV shows everything above the line (Release.kt).
cat <<NOTES
## What's new in v$version
$changes

---

### Downloads

**To receive: put one of these on the big screen**

| Device | Download |
|---|---|
| Fire TV Stick, Android TV, Google TV | $(get TV.apk "TV app") |
| Windows 10 or 11 | $(get Windows-setup.exe "Installer"), or $(get Windows-portable.zip "portable zip") |
| Mac | $(get macOS-AppleSilicon.dmg "Apple chip"), or $(get macOS-Intel.dmg "Intel") |
| Linux, Steam Deck | $(get Linux.AppImage "AppImage"), or $(get Linux.deb ".deb") |
| Raspberry Pi 4 and 5, 64-bit | $(get RaspberryPi.deb ".deb") |

**To send**

| Device | Download |
|---|---|
| Android phone or tablet | $(get Phone.apk "Phone app") |
| iPhone, iPad, Mac | Nothing. Choose AirCast under *Screen Mirroring* |
| Windows, Chromebook, Linux | Nothing. Open the address shown on the big screen in Chrome or Edge |

On a TV, open \`jackpison.github.io/AirCast\` in the Downloader app. If you already have AirCast there, it offers this update by itself. The [README]($repo#install) has every step.

<details><summary>Smaller TV files, for one processor each</summary>

$(get TV-arm.apk "ARM"), $(get TV-arm64.apk "ARM64"), $(get TV-x86.apk "x86"), $(get TV-x86_64.apk "x86_64"). The TV app above contains all four. Checksums are in $(get checksums.txt "checksums.txt").

</details>
NOTES
if [ -n "$previous" ]; then printf '\n**Full changelog:** %s/compare/%s...v%s\n' "$repo" "$previous" "$version"; fi
