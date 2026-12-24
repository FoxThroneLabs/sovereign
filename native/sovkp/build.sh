#!/bin/sh
# Builds sovkp for arm64 and drops it into the app as a native lib (so Android
# extracts it executable). Needs an Android NDK; set NDK= to override.
set -e
NDK=${NDK:-$HOME/Android/Sdk/ndk/magisk}
CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang
HERE=$(cd "$(dirname "$0")" && pwd)
$CC -O2 -Wall -fPIE -pie -s -o "$HERE/../../app/src/main/jniLibs/arm64-v8a/libsovkp.so" "$HERE/sovkp.c"
echo "built app/src/main/jniLibs/arm64-v8a/libsovkp.so"
