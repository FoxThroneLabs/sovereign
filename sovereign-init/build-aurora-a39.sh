#!/usr/bin/env bash
# Sovereign's own root method (daemon lane) for a Pixel 7 running a custom ROM
# (built and checked against AuroraOSP 1.1, 2026-12-08). Same image as
# build-panther-a39.sh, but every device input comes from the ROM itself:
#   - the ROM's own vendor precompiled_sepolicy (custom ROMs differ from stock:
#     Aurora's is 1239295 B vs stock's 1190632 B, so a stock-built policy would
#     replace Aurora's rules at boot), and
#   - the ROM's own STOCK (un-rooted) init_boot.
# Output is flashed DATA-SAFE, after the user's explicit go:
#   fastboot flash init_boot_<slot> <out>    # init_boot ONLY, never vbmeta
# Revert = flash the ROM's stock init_boot back (or the Magisk-patched one).
#
# Env overrides:
#   ROM_VENDOR   the ROM's vendor.img (ext4)        -> policy is read from it
#   ROM_INIT     the ROM's stock init_boot.img
#   ROM_INIT_SHA its sha256 (asserted; never patch an unexpected image)
#   NDK          NDK r27c root
#   OUT          output image
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$(cd "$HERE/.." && pwd)"
ROMDIR="$HOME/Desktop/Organized/Stock Roms/auroraOS-1.1-20261208-OFFICIAL-GMS-panther/auroraOS-1.1-20261208-OFFICIAL-GMS-panther"
ROM_VENDOR="${ROM_VENDOR:-$ROMDIR/vendor.img}"
ROM_INIT="${ROM_INIT:-$ROMDIR/init_boot.img}"
ROM_INIT_SHA="${ROM_INIT_SHA:-}"
NDK="${NDK:-$HOME/android-ndk-dl/android-ndk-r27c}"
OUT="${OUT:-$HOME/cuttlefish-test/init_boot_aurora.a39.img}"
B="${WORK:-$(mktemp -d)}"; mkdir -p "$B"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CLANG="$TC/aarch64-linux-android34-clang"
TGT="${CARGO_TARGET_DIR:-$ROOT/target-aurora}"
PP="$TGT/release/policypatch"
GEN="$ROOT/sovereign-init/tools/gen_cheader.py"

echo "[0/6] host policypatch"
( cd "$ROOT/policypatch" && CARGO_TARGET_DIR="$TGT" cargo build --release -q )

echo "[1/6] arm64 daemon + su (production, no debug env)"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG" \
       CC_aarch64_linux_android="$CLANG" AR_aarch64_linux_android="$TC/llvm-ar"
( cd "$ROOT/daemon" && CARGO_TARGET_DIR="$TGT" cargo build --release -q --target aarch64-linux-android )
( cd "$ROOT/sushim" && CARGO_TARGET_DIR="$TGT" cargo build --release -q --target aarch64-linux-android )

echo "[2/6] the ROM's own policy (read-only from its vendor.img)"
debugfs -R "dump /etc/selinux/precompiled_sepolicy $B/rom_stock.sepolicy" "$ROM_VENDOR" 2>/dev/null
[ -s "$B/rom_stock.sepolicy" ] || { echo "STOP: no precompiled_sepolicy in $ROM_VENDOR"; exit 1; }
sha256sum "$B/rom_stock.sepolicy"

echo "[3/6] A.38 (= A.37 + associate) then A.39 (+5 daemon rungs) on the ROM policy"
"$PP" patch-a37 "$B/rom_stock.sepolicy" "$B/rom_a37.sepolicy"
"$PP" add-allow "$B/rom_a37.sepolicy" "$B/rom_a38.sepolicy" vold_data_file vold_data_file filesystem associate
"$PP" add-allow "$B/rom_a38.sepolicy" "$B/p1" sovereignd boot_status_prop file read open getattr map
"$PP" add-allow "$B/p1" "$B/p2" sovereignd metadata_file dir search write add_name remove_name create setattr getattr open read
"$PP" add-allow "$B/p2" "$B/p3" sovereignd metadata_file file create read write open getattr setattr unlink rename
"$PP" add-allow "$B/p3" "$B/p4" sovereignd input_device dir search read open getattr
"$PP" add-allow "$B/p4" "$B/rom_a39.sepolicy" sovereignd input_device chr_file open read ioctl getattr
sha256sum "$B/rom_a39.sepolicy"

echo "[4/6] C headers (embed policy + binaries into the init)"
python3 -I "$GEN" "$B/rom_a39.sepolicy" sov_sepolicy "$B/sepolicy_data.h"
python3 -I "$GEN" "$TGT/aarch64-linux-android/release/sovereignd" sov_daemon "$B/sovereignd_data.h"
python3 -I "$GEN" "$TGT/aarch64-linux-android/release/su" sov_su "$B/su_data.h"

echo "[5/6] compile arm64 init (static; default POLICY_TGT = /vendor precompiled_sepolicy)"
cp "$ROOT/sovereign-init/sovereign_init.c" "$B/"
"$CLANG" -O2 -static -o "$B/sovereign_init.arm64" "$B/sovereign_init.c" -I"$B"
"$TC/llvm-strip" "$B/sovereign_init.arm64"

echo "[6/6] repack init_boot (hash-gated; unsigned AVB footer)"
SHA_NOW=$(sha256sum "$ROM_INIT" | cut -d' ' -f1)
EXPECT="${ROM_INIT_SHA:-$SHA_NOW}"
python3 -I "$ROOT/sovereign-init/build_init_boot.py" \
  --stock "$ROM_INIT" --expect-stock "$EXPECT" --init "$B/sovereign_init.arm64" --out "$OUT"
echo "DONE -> $OUT"
