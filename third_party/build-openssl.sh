#!/usr/bin/env bash
# Builds a static, minimal libcrypto for each Android ABI into third_party/openssl/<abi>/, and for this computer into
# third_party/openssl/host/. Needs curl, perl and make; for Android also ANDROID_NDK_HOME (or ANDROID_HOME with an NDK).
# Usage: third_party/build-openssl.sh [abi | host ...]
set -euo pipefail

VERSION=3.5.10
SHA256=809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03
API=25
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="${OPENSSL_WORK_DIR:-$HERE/openssl/.build}"
ABIS=("$@"); [ ${#ABIS[@]} -gt 0 ] || ABIS=(armeabi-v7a arm64-v8a x86 x86_64)

if [ "${ABIS[*]}" != host ]; then
  if [ -z "${ANDROID_NDK_HOME:-}" ]; then
    : "${ANDROID_HOME:?Set ANDROID_NDK_HOME or ANDROID_HOME}"
    ANDROID_NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)"
  fi
  export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
  HOST_TAG="$(ls "$ANDROID_NDK_HOME/toolchains/llvm/prebuilt" | head -1)"
  export PATH="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$HOST_TAG/bin:$PATH"
fi

host_target() {
  case "$(uname -s)-$(uname -m)" in
    Linux-x86_64)  echo linux-x86_64 ;;
    Linux-aarch64) echo linux-aarch64 ;;
    Darwin-arm64)  echo darwin64-arm64-cc ;;
    Darwin-x86_64) echo darwin64-x86_64-cc ;;
    MINGW*|MSYS*)  echo mingw64 ;;
    *) echo "Unknown system $(uname -s) $(uname -m)" >&2; exit 1 ;;
  esac
}

mkdir -p "$WORK"
TARBALL="$WORK/openssl-$VERSION.tar.gz"
[ -f "$TARBALL" ] || curl -fsSL -o "$TARBALL" "https://www.openssl.org/source/openssl-$VERSION.tar.gz"
if command -v sha256sum >/dev/null; then echo "$SHA256  $TARBALL" | sha256sum -c -
else echo "$SHA256  $TARBALL" | shasum -a 256 -c -; fi

for ABI in "${ABIS[@]}"; do
  OUT="$HERE/openssl/$ABI"
  [ -f "$OUT/lib/libcrypto.a" ] && [ "$(cat "$OUT/version" 2>/dev/null)" = "$VERSION" ] && { echo "$ABI: already built"; continue; }
  case "$ABI" in
    armeabi-v7a) TARGET=android-arm ;;
    arm64-v8a)   TARGET=android-arm64 ;;
    x86_64)      TARGET=android-x86_64 ;;
    x86)         TARGET=android-x86 ;;
    host)        TARGET="$(host_target)" ;;
    *) echo "Unknown ABI $ABI" >&2; exit 1 ;;
  esac
  DEFINES=(); case "$TARGET" in android-*) DEFINES=(-D__ANDROID_API__=$API) ;; darwin*) DEFINES=(-mmacosx-version-min=11.0) ;; esac
  rm -rf "$WORK/$ABI"; mkdir -p "$WORK/$ABI"
  tar xzf "$TARBALL" -C "$WORK/$ABI" --strip-components=1
  (
    cd "$WORK/$ABI"
    ./Configure "$TARGET" ${DEFINES[@]+"${DEFINES[@]}"} no-shared no-tests no-apps no-docs no-engine \
      no-module no-legacy no-quic no-dtls no-ssl3 no-comp no-cms no-ts no-ocsp no-srp no-psk \
      no-idea no-seed no-camellia no-aria no-sm2 no-sm3 no-sm4 no-ml-kem no-ml-dsa no-slh-dsa \
      -fPIC -Os -ffunction-sections -fdata-sections >/dev/null
    make -j"$(getconf _NPROCESSORS_ONLN)" build_generated libcrypto.a >/dev/null
  )
  rm -rf "${OUT:?}"; mkdir -p "$OUT/lib"
  cp "$WORK/$ABI/libcrypto.a" "$OUT/lib/"
  cp -r "$WORK/$ABI/include" "$OUT/"
  echo "$VERSION" > "$OUT/version"
  rm -rf "$WORK/$ABI"
  echo "$ABI: built"
done
