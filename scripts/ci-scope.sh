#!/usr/bin/env bash
# Reads the names of changed files and prints which checks they need, for .github/workflows/ci.yml.
#
#   git diff --name-only main... | scripts/ci-scope.sh
#
# A file that no rule knows starts every check. A release (release.yml) always checks everything.
# "computers" is a list of the machines in release.yml. Macs are rare at GitHub, so only changes that can behave
# differently on them ask for one.
set -euo pipefail

app=false airplay=false browser=false linux=false windows=false intel=false all=false
everything() { app=true airplay=true browser=true all=true; }

while IFS= read -r file || [ -n "$file" ]; do
  case "$file" in
    CHANGELOG.md | scripts/release-notes.sh) app=true ;; # the app shows what is new from it
    docs/* | assets/* | *.md | LICENSE | .gitignore) ;; # in none of the apps
    app/src/main/assets/fonts/*) app=true linux=true ;; # the computer app takes its fonts from here
    app/* | .github/actions/android/*) app=true ;;
    core/src/webTest/*) browser=true ;;
    core/build.gradle.kts) everything ;;
    core/*) app=true browser=true linux=true ;;
    desktop/windows/*) windows=true ;; # the installer
    desktop/src/*) linux=true windows=true intel=true ;;
    native/test/*) airplay=true ;;
    native/* | third_party/*) app=true airplay=true all=true ;;
    desktop/* | scripts/build-native.sh | scripts/package-desktop.sh | .github/workflows/desktop.yml) all=true ;;
    .github/workflows/checks.yml) app=true airplay=true browser=true ;;
    .github/workflows/* | .github/*.yml | scripts/ci-scope.sh | scripts/add-to-release.sh | scripts/check-dependencies.py) ;; # they build nothing themselves
    *) everything ;;
  esac
done

computers=()
add() { computers+=("{\"name\":\"$1\",\"os\":\"$2\"}"); }
if $all || $linux; then add "Linux and Steam Deck" ubuntu-22.04; fi # the oldest Ubuntu here, so that it also runs on the Steam Deck and Raspberry Pi OS
if $all || $windows; then add Windows windows-2022; fi
if $all || $intel; then add "macOS on Intel" macos-15-intel; fi
if $all; then add "macOS on Apple chips" macos-15; add "Raspberry Pi" ubuntu-22.04-arm; fi

echo "app=$app"
echo "airplay=$airplay"
echo "browser=$browser"
echo "computers=[$(IFS=,; echo "${computers[*]-}")]"
