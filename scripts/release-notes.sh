#!/usr/bin/env bash
# Prints the GitHub release notes of one version, taken from CHANGELOG.md.
#   scripts/release-notes.sh 0.1.1              the notes
#   scripts/release-notes.sh 0.1.1 AirCast.apk  the notes with the app's checksum
set -euo pipefail
cd "$(dirname "$0")/.."
version=${1:?Which version?}
apk=${2:-}
repo=https://github.com/${GITHUB_REPOSITORY:-Jackpison/AirCast}

changes=$(awk -v heading="## [$version]" '
  index($0, heading) == 1 { on = 1; next }
  on && /^## / { exit }
  on { print }' CHANGELOG.md)
[ -n "${changes//[[:space:]]/}" ] || { echo "CHANGELOG.md has no notes under '## [$version]'" >&2; exit 1; }
previous=$(git tag --list 'v*' --sort=-v:refname | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | awk -v v="v$version" 'found && !done { print; done = 1 } $0 == v { found = 1 }' || true)

# "What's new" on the TV shows everything above "Install or update" (Release.kt).
cat <<NOTES
## What's new in v$version
$changes

## Install or update

- **Already have AirCast:** it offers the update on its home screen, or under Settings › Updates and about.
- **Fire TV Stick:** open this address in the Downloader app. The [README]($repo#install-on-a-fire-tv-stick) has every step.
- **Android TV, Google TV or Android phone:** download \`AirCast.apk\` below and open it.

\`\`\`
$repo/releases/latest/download/AirCast.apk
\`\`\`
NOTES
if [ -n "$apk" ]; then printf '\n## Verify the download\n\n`sha256: %s`\n' "$(sha256sum "$apk" | cut -d' ' -f1)"; fi
if [ -n "$previous" ]; then printf '\n**Full changelog:** %s/compare/%s...v%s\n' "$repo" "$previous" "$version"; fi
