#!/usr/bin/env bash
# Build Sovereign's System UI module (Zygisk) zip:
#   zygisk/<abi>.so   the module (Magisk's Zygisk API, nothing else linked)
#   classes.dex       FoxgateHook, FoxVolume, FoxIsland, Kitsune and their helpers, the Java parts that run in System UI
#   module.prop, sepolicy.rule
#   uninstall.sh, restore.sh   take the Kitsune colours off when the module goes
# Output: out/sovereign_powermenu.zip, also copied into the app's assets so
# Sovereign can install it itself.
set -euo pipefail
cd "$(dirname "$0")"

NDK="${ANDROID_NDK_HOME:-$HOME/Android/Sdk/ndk/magisk}"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
JAVA_HOME="${JAVA_HOME:-$HOME/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
D8="$(ls "$SDK"/build-tools/*/d8 | sort -V | tail -1)"
AJAR="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=29
ABIS=("arm64-v8a:aarch64-linux-android" "armeabi-v7a:armv7a-linux-androideabi"
      "x86_64:x86_64-linux-android" "x86:i686-linux-android")

rm -rf build out
mkdir -p build/zip/zygisk build/classes build/stubs out

for pair in "${ABIS[@]}"; do
    abi="${pair%%:*}"; triple="${pair##*:}"
    "$BIN/clang++" --target="${triple}${API}" -std=c++17 -fPIC -O2 -fno-exceptions -fno-rtti \
        -I jni -shared -o "build/zip/zygisk/$abi.so" jni/zygisk_module.cpp \
        -static-libstdc++ -llog -Wl,--strip-all
    echo "  built $abi"
done

# Hidden Android classes, as stand-ins to compile against; the phone has the real ones.
"$JAVA_HOME/bin/javac" --release 11 -cp "$AJAR" -d build/stubs $(find stubs -name '*.java')
"$JAVA_HOME/bin/javac" --release 11 -cp "$AJAR:build/stubs" -d build/classes \
    java/com/sovereign/powermenu/*.java
"$D8" --release --min-api "$API" --lib "$AJAR" --classpath build/stubs --output build/zip \
    $(find build/classes -name '*.class')
cp module.prop sepolicy.rule restore.sh uninstall.sh build/zip/

(cd build/zip && zip -q -r -X ../../out/sovereign_powermenu.zip .)
mkdir -p ../../app/src/main/assets/powermenu
cp out/sovereign_powermenu.zip ../../app/src/main/assets/powermenu/
ls -l out/sovereign_powermenu.zip
