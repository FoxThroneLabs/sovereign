#!/usr/bin/env bash
# Reproduce the panther (Pixel 7, arm64) Sovereign init_boot image carrying the
# A.39 sepolicy + the systemless bootloop-rescue daemon (v0.9.0) + the init gate
# that disarms the daemon after RESCUE_TRIP un-confirmed boots AND resets the
# counter so the next boot re-arms (self-recovery). Output is flashed DATA-SAFE:
#   fastboot flash init_boot <out>   # init_boot ONLY, NEVER vbmeta.
# Revert = flash the stock init_boot back.
#
# Inputs that are NOT in the repo (device-derived / toolchain), override via env:
#   NDK          NDK r27c root (has aarch64 clang android34)
#   PANTHER_A38  panther A.38 sepolicy (stock on-device policy + A.37/A.38 rungs)
#   STOCK        stock panther init_boot.img (pinned sha in build_init_boot.py)
#   OUT          output image path
# A.39 = A.38 + the 5 rungs below (the daemon needs metadata_file to persist its
# boot counter, boot_status_prop to read sys.boot_completed, input_device for the
# volume-key rescue trigger). The init monitor already has metadata access.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"; ROOT="$(cd "$HERE/.." && pwd)"
NDK="${NDK:-$HOME/android-ndk-dl/android-ndk-r27c}"
PANTHER_A38="${PANTHER_A38:-$HOME/cuttlefish-test/panther_a38.sepolicy}"
STOCK="${STOCK:-$HOME/Desktop/Pixel 7 Stock Rom/images/init_boot.img}"
OUT="${OUT:-$HOME/cuttlefish-test/init_boot_panther.a39.img}"
B="$(mktemp -d)"; TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
CLANG="$TC/aarch64-linux-android34-clang"
PP="$ROOT/policypatch/target/release/policypatch"
GEN="$ROOT/sovereign-init/tools/gen_cheader.py"

echo "[1/5] arm64 daemon + su (production, no debug env)"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG" \
       CC_aarch64_linux_android="$CLANG" AR_aarch64_linux_android="$TC/llvm-ar"
( cd "$ROOT/daemon"  && cargo build --release --target aarch64-linux-android )
( cd "$ROOT/sushim"  && cargo build --release --target aarch64-linux-android )

echo "[2/5] panther A.39 = A.38 + 5 rungs"
"$PP" add-allow "$PANTHER_A38" "$B/p1" sovereignd boot_status_prop file read open getattr map
"$PP" add-allow "$B/p1" "$B/p2" sovereignd metadata_file dir search write add_name remove_name create setattr getattr open read
"$PP" add-allow "$B/p2" "$B/p3" sovereignd metadata_file file create read write open getattr setattr unlink rename
"$PP" add-allow "$B/p3" "$B/p4" sovereignd input_device dir search read open getattr
"$PP" add-allow "$B/p4" "$B/panther_a39.sepolicy" sovereignd input_device chr_file open read ioctl getattr

echo "[3/5] C headers (embed policy + binaries into the init)"
python3 "$GEN" "$B/panther_a39.sepolicy" sov_sepolicy "$B/sepolicy_data.h"
python3 "$GEN" "$ROOT/daemon/target/aarch64-linux-android/release/sovereignd" sov_daemon "$B/sovereignd_data.h"
python3 "$GEN" "$ROOT/sushim/target/aarch64-linux-android/release/su" sov_su "$B/su_data.h"

echo "[4/5] compile arm64 init (static; default POLICY_TGT = panther /vendor)"
cp "$ROOT/sovereign-init/sovereign_init.c" "$B/"
"$CLANG" -O2 -static -o "$B/sovereign_init.arm64" "$B/sovereign_init.c" -I"$B"
"$TC/llvm-strip" "$B/sovereign_init.arm64"

echo "[5/5] repack init_boot (hash-gated; unsigned AVB footer)"
python3 "$ROOT/sovereign-init/build_init_boot.py" \
  --stock "$STOCK" --init "$B/sovereign_init.arm64" --out "$OUT"
echo "DONE -> $OUT"
