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

## Which file do I need?

The TV and Android apps come first. Files for computers follow, each as soon as it has passed its own tests. If a link does not work yet, try again later.

### On the big screen, to receive

| Your device | Download |
|---|---|
| **Fire TV** Stick, Cube or TV with Fire OS 6 or newer | $(get TV.apk "**TV.apk**") |
| **Android TV or Google TV**, Android 7.1 or newer: TVs such as Sony, TCL, Xiaomi or OnePlus, and boxes such as Chromecast with Google TV or Nvidia Shield | $(get TV.apk "**TV.apk**") |
| **Windows** 10 or 11, 64-bit | $(get Windows-setup.exe "**Windows-setup.exe**"), or $(get Windows-portable.zip "Windows-portable.zip") to run without installing |
| **Mac** with an Apple chip (M1 or newer) | $(get macOS-AppleSilicon.dmg "**macOS-AppleSilicon.dmg**") |
| **Mac** with an Intel chip, macOS 11 or newer | $(get macOS-Intel.dmg "**macOS-Intel.dmg**") |
| **Steam Deck**, and most Linux computers | $(get Linux.AppImage "**Linux.AppImage**") |
| **Ubuntu, Debian, Linux Mint** | $(get Linux.deb "**Linux.deb**") |
| **Raspberry Pi** 4 or 5, 64-bit system | $(get RaspberryPi.deb "**RaspberryPi.deb**") |

### On the device that shares

| Your device | Download |
|---|---|
| **Android** phone or tablet, Android 7.1 or newer | $(get Android.apk "**Android.apk**") |
| **iPhone, iPad, Mac** | Nothing. Choose AirCast under *Screen Mirroring* |
| **Windows, Chromebook, Linux** | Nothing. Open the address shown on the big screen in Chrome or Edge |

### Smaller TV files

\`TV.apk\` is universal: it runs on every TV above. These hold the same app for one kind of processor, and are about a third of the size. If one says "App not installed", take \`TV.apk\`.

| File | For |
|---|---|
| $(get TV-arm32.apk "TV-arm32.apk") | ARM, 32-bit: most Fire TV Sticks and many Android TVs |
| $(get TV-arm64.apk "TV-arm64.apk") | ARM, 64-bit: stronger boxes, such as Nvidia Shield TV Pro |
| $(get TV-x86.apk "TV-x86.apk") | Intel or AMD, 32-bit: a few older boxes, and emulators |
| $(get TV-x86_64.apk "TV-x86_64.apk") | Intel or AMD, 64-bit: mini PCs with Android TV, and emulators |

### What works where

- **Tried on real devices:** a Fire TV Stick with Fire OS 8 and an Android TV, with an iPhone and a Galaxy S23 FE.
- **Should work, not tried yet:** everything else in the tables above. If something fails, please [tell us]($repo/issues) the device and what you saw.
- **Does not run on:** Fire TV Sticks with Vega OS ([which ones?](https://jackpison.github.io/AirCast/#sticks)), Samsung, LG and Roku TVs, and Apple TV. Connect a computer or an Android TV box to those.

On a TV, open \`jackpison.github.io/AirCast\` in the Downloader app. If AirCast is there already, it offers new versions by itself. The [README]($repo#install) has every step. The \`.zsync\` file is only for apps that update AppImages. Checksums: $(get checksums.txt "checksums.txt").
NOTES
if [ -n "$previous" ]; then printf '\n**Full changelog:** %s/compare/%s...v%s\n' "$repo" "$previous" "$version"; fi
