#!/usr/bin/env bash
# Builds the official TDLib (Java interface) for arm64-v8a using TDLib's own example scripts.
set -euxo pipefail
TD_COMMIT=ba53e6aefe05047ca11c476bfad519c5d580e7d5
NDK=23.2.8568313
OUT="$GITHUB_WORKSPACE/telesched/tdlib"

rm -rf /tmp/td && mkdir /tmp/td && cd /tmp/td
git init -q
git remote add origin https://github.com/tdlib/td.git
git fetch -q --depth 1 origin "$TD_COMMIT"
git checkout -q FETCH_HEAD

cd example/android
# only build for 64-bit ARM (Galaxy S23 Ultra) to save time
sed -i 's/for ABI in arm64-v8a armeabi-v7a x86_64 x86 ; do/for ABI in arm64-v8a ; do/' build-openssl.sh
./fetch-sdk.sh SDK "$NDK"
./build-openssl.sh SDK "$NDK" third-party/openssl
./build-tdlib.sh SDK "$NDK" third-party/openssl c++_static Java 24 arm64-v8a

rm -rf "$OUT" && mkdir -p "$OUT"
cp -r tdlib/java tdlib/libs "$OUT/"
ls -R "$OUT" | head -30
