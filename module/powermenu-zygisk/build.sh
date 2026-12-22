#!/usr/bin/env bash
# Build the Sovereign Power-Menu Zygisk module artifacts:
#   zygisk/<abi>.so            the Zygisk module (self-contained, Magisk NDK)
#   powermenu_injector.dex     helper dex from PowerMenuInjector.java
#   lib/<abi>/liblsplant.so    hook libs the module dlopen()s at runtime
#   lib/<abi>/libshadowhook.so
#
# The module .so links NEITHER lsplant NOR shadowhook (Zygisk loads one .so from
# memory, so their DT_NEEDED would never resolve). It dlopen()s them from its own
# install dir at runtime instead; this script stages them next to the module.
# Only their HEADERS are needed to compile, taken from the fetched prefab AARs
# under .prefab/ (see fetch note below). xDL is vendored in jni/xdl.
#
# Proven to build on this dev box 2026-12-22. Adjust the paths up top for CI.
set -euo pipefail
cd "$(dirname "$0")"

NDK="${ANDROID_NDK_HOME:-/home/nathanaelmyers/Android/Sdk/ndk/magisk}"
JAVA_HOME="${JAVA_HOME:-/home/nathanaelmyers/jdk-17}"
SDK="${ANDROID_HOME:-/home/nathanaelmyers/Android/Sdk}"
D8="$(ls "$SDK"/build-tools/*/d8 | sort -V | tail -1)"
AJAR="$(ls "$SDK"/platforms/android-3*/android.jar | sort -V | tail -1)"
CLANGXX="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang++"
CLANG="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/clang"
READELF="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
export PATH="$JAVA_HOME/bin:$PATH"

# Prefab staging holds the hook-lib headers (to compile) and prebuilt .so (to
# bundle). Expected layout, as extracted from the Maven AARs:
#   .prefab/lsplant/include/lsplant.hpp
#   .prefab/lsplant/libs/android.<abi>/liblsplant.so   (AAR path)
# We accept either the AAR's prefab/modules/<n>/libs/android.<abi> layout or a
# flattened .prefab/<n>/{include,libs/android.<abi>} one.
PREFAB=".prefab"
LSP_INC="$PREFAB/lsplant/include"
SH_INC="$PREFAB/shadowhook/include"
if [ ! -f "$LSP_INC/lsplant.hpp" ] || [ ! -f "$SH_INC/shadowhook.h" ]; then
    echo "ERROR: hook headers missing under $PREFAB/ — fetch the prefab AARs first:" >&2
    echo "  lsplant-standalone:6.1  and  shadowhook:1.1.1 (extract prefab include/ + libs/)" >&2
    exit 1
fi

find_prefab_so() {  # $1=name (lsplant|shadowhook)  $2=abi  -> echoes path or empty
    local n="$1" abi="$2"
    for c in \
        "$PREFAB/$n/libs/android.$abi/lib$n.so" \
        "$PREFAB/$n/prefab/modules/$n/libs/android.$abi/lib$n.so"; do
        [ -f "$c" ] && { echo "$c"; return; }
    done
}

API=29
ABIS=("arm64-v8a:aarch64-linux-android" "armeabi-v7a:armv7a-linux-androideabi")

echo "== native .so (self-contained, dlopen's hook libs at runtime) =="
mkdir -p zygisk
rm -rf lib
for pair in "${ABIS[@]}"; do
    abi="${pair%%:*}"; triple="${pair##*:}"
    echo "  -> $abi"
    obj="$(mktemp -d)"
    # xDL is C: compile with the C driver (C++ rejects its void*/goto patterns).
    for c in jni/xdl/*.c; do
        "$CLANG" --target="${triple}${API}" -std=c11 -fPIC -O2 -I jni -I jni/xdl \
            -c "$c" -o "$obj/$(basename "$c").o"
    done
    # The Zygisk module is C++; link everything with the C++ driver (libc++).
    "$CLANGXX" --target="${triple}${API}" -std=c++20 -fPIC -O2 \
        -I jni -I jni/xdl -I "$LSP_INC" -I "$SH_INC" \
        -c jni/zygisk_module.cpp -o "$obj/zygisk_module.o"
    "$CLANGXX" --target="${triple}${API}" -shared \
        -o "zygisk/$abi.so" "$obj"/*.o \
        -static-libstdc++ -llog -landroid -ldl -Wl,--strip-all
    rm -rf "$obj"

    # Stage the hook libs the module will dlopen() at runtime.
    mkdir -p "lib/$abi"
    lsp="$(find_prefab_so lsplant "$abi")"; sh="$(find_prefab_so shadowhook "$abi")"
    [ -n "$lsp" ] || { echo "ERROR: no prefab liblsplant.so for $abi" >&2; exit 1; }
    [ -n "$sh" ]  || { echo "ERROR: no prefab libshadowhook.so for $abi" >&2; exit 1; }
    cp "$lsp" "lib/$abi/liblsplant.so"
    cp "$sh"  "lib/$abi/libshadowhook.so"
done

echo "== helper dex =="
rm -rf build && mkdir -p build/classes
"$JAVA_HOME/bin/javac" -source 17 -target 17 -cp "$AJAR" \
    -d build/classes java/com/sovereign/powermenu/PowerMenuInjector.java
"$D8" --min-api "$API" --output build/ \
    build/classes/com/sovereign/powermenu/*.class --lib "$AJAR"
cp build/classes.dex powermenu_injector.dex

echo "== verify: module .so carries NO lsplant/shadowhook DT_NEEDED =="
for pair in "${ABIS[@]}"; do
    abi="${pair%%:*}"
    bad="$("$READELF" -d "zygisk/$abi.so" | grep -iE 'liblsplant|libshadowhook' || true)"
    if [ -n "$bad" ]; then echo "FAIL $abi still links hook libs:"; echo "$bad"; exit 1; fi
    echo "  $abi OK (self-contained)"
done

echo "== done =="
file zygisk/*.so powermenu_injector.dex lib/*/*.so
