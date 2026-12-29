#!/usr/bin/env bash
# Adds files to a release and brings its list of checksums up to date.
#   scripts/add-to-release.sh v0.3.1 file...
# Several packages may do this at the same moment. So the list is made from what the release really holds, and read
# again after writing, until it is complete.
set -euo pipefail
tag=${1:?Which tag?}; shift
repo=${GITHUB_REPOSITORY:-Jackpison/AirCast}
list="AirCast-${tag#v}-checksums.txt"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
assets() { gh api "repos/$repo/releases/tags/$tag" --jq '.assets[] | select(.state == "uploaded" and .digest != null) | (.digest | ltrimstr("sha256:")) + "  " + .name' > "$work/assets"; }

gh release upload "$tag" "$@" --clobber --repo "$repo"
for _ in $(seq 20); do
  if assets; then
    grep -v "  $list\$" "$work/assets" | LC_ALL=C sort -k 2 > "$work/$list" || true
    complete=yes
    for file in "$@"; do
      grep -qxF "$(sha256sum < "$file" | cut -d ' ' -f 1)  $(basename "$file")" "$work/$list" || complete=no
    done
    if [ $complete = yes ]; then
      if grep -qxF "$(sha256sum < "$work/$list" | cut -d ' ' -f 1)  $list" "$work/assets"; then cat "$work/$list"; exit; fi
      gh release upload "$tag" "$work/$list" --clobber --repo "$repo" || true # another package may be writing it too
    fi
  fi
  sleep $((RANDOM % 5 + 2))
done
echo "::error::The release does not hold the files as they were built, or its list of checksums stayed incomplete"
exit 1
