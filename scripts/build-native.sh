#!/usr/bin/env bash
# Builds the AirPlay library for this computer into build/native, where the desktop app picks it up.
# Needs cmake, a C++ compiler (MinGW on Windows) and JAVA_HOME. OpenSSL comes from third_party/build-openssl.sh host,
# or from the system when that has not been run.
set -euo pipefail
cd "$(dirname "$0")/.."
generator=()
command -v ninja > /dev/null && generator=(-G Ninja)
cmake -S native -B build/native-cmake "${generator[@]}" -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DAIRCAST_JNI=ON
cmake --build build/native-cmake --target aircast --parallel
mkdir -p build/native
find build/native-cmake -maxdepth 2 \( -name 'libaircast.so' -o -name 'libaircast.dylib' -o -name 'aircast.dll' \) -exec cp {} build/native/ \;
ls -l build/native
