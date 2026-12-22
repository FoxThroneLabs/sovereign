#!/usr/bin/env bash
# Build the Sovereign Power-Menu Zygisk module artifacts:
#   zygisk/<abi>.so        (the Zygisk module, Magisk NDK)
#   powermenu_injector.dex (the helper dex from PowerMenuInjector.java)
#
# Proven working 2026-12-22 on this dev box. Adjust the paths at the top for
# another machine / CI. Produces the no-op-hook skeleton until the LSPlant
# integration ([NATIVE-TODO] in jni/zygisk_module.cpp) is wired.
set -euo pipefail
cd "$(dirname "$0")"

NDK="${ANDROID_NDK_HOME:-/home/nathanaelmyers/Android/Sdk/ndk/magisk}"
JAVA_HOME="${JAVA_HOME:-/home/nathanaelmyers/jdk-17}"
SDK="${ANDROID_HOME:-/home/nathanaelmyers/Android/Sdk}"
D8="$(ls "$SDK"/build-tools/*/d8 | sort -V | tail -1)"
AJAR="$(ls "$SDK"/platforms/android-3*/android.jar | sort -V | tail -1)"
CLANGXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang++"
export PATH="$JAVA_HOME/bin:$PATH"

API=29
ABIS=("arm64-v8a:aarch64-linux-android" "armeabi-v7a:armv7a-linux-androideabi")

echo "== native .so =="
mkdir -p zygisk
for pair in "${ABIS[@]}"; do
    abi="${pair%%:*}"; triple="${pair##*:}"
    echo "  -> $abi"
    "$CLANGXX" --target="${triple}${API}" -std=c++20 -fPIC -shared -O2 \
        -I jni -o "zygisk/$abi.so" jni/zygisk_module.cpp -llog -Wl,--strip-all
done

echo "== helper dex =="
rm -rf build && mkdir -p build/classes
"$JAVA_HOME/bin/javac" -source 17 -target 17 -cp "$AJAR" \
    -d build/classes java/com/sovereign/powermenu/PowerMenuInjector.java
"$D8" --min-api "$API" --output build/ \
    build/classes/com/sovereign/powermenu/*.class --lib "$AJAR"
cp build/classes.dex powermenu_injector.dex

echo "== done =="
file zygisk/*.so powermenu_injector.dex
