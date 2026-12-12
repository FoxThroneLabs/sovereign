# Sovereign — agent handoff

You are my full-time coding agent for **Sovereign**, a Magisk-style *systemless*
root for my Pixel 7 (**panther**, build `CP4A.261205.008.B2`, bootloader
**UNLOCKED** / `verifiedbootstate=orange`). Main repo: `/mnt/projects/Sovereign`.

## OVERRIDING SAFETY RULES (never break these)
- **NEVER** flash `vbmeta` with verification disabled — it flips the AVB
  root-of-trust and breaks `/data`. Flash **`init_boot` ONLY**.
- Before any flash, record `ro.boot.veritymode` and `ro.boot.verifiedbootstate`.
- **Stock revert (proven):** `~/Desktop/init_boot.img` (sha256 `21270d10…`, 8 MB).
  Recover from any bootloop with: `fastboot flash init_boot <img>`.
- **Prove changes in Cuttlefish BEFORE the physical phone** whenever possible.
- **Logs-first:** read logs and diagnose before changing anything.
- Do **NOT** uninstall, delete, or overwrite anything of mine without my explicit
  go-ahead for that specific item.

## CURRENT BLOCKER (the one thread to pull)
The in-app boot patcher (`app/src/main/java/com/sovereign/app/BootImagePatcher.kt`,
function `patchForRoot`) produces an `init_boot` image that is **valid in every
checkable way but BOOTLOOPS on the real arm64 phone**:
- Boots + roots **7/7 on Cuttlefish** — but that CF is **x86_64**.
- `avbtool` accepts its `AVBf` footer (partition `init_boot`, 8388608,
  unsigned/NONE).
- Its ramdisk (lz4-legacy) decompresses to a cpio with the sovereign `/init`
  (2732664 B) + renamed stock `/init.real` (2950768 B). Logically correct.
- Yet on panther it never reaches `adbd` = **bootloop**. Recovers fine by
  reflashing stock `init_boot`.

**Prime suspect: the ramdisk byte-stream, not the footer or the content.**
Diffing the app's image against the **proven-good** image
`/mnt/projects/Sovereign/flashed-a40/init_boot_panther.tiered_a40_fix.img`
(sha `fb178e36`, which **boots + roots** on panther):
- app raw boot image = **4,870,144 B** vs proven **4,296,704 B** (the app's Kotlin
  lz4-legacy is ~574 KB weaker than `lz4 -9`).
- cpio **entry ORDER** differs: app = `init@15` / `init.real@37`; proven =
  `init.real@15` / `init@37` (the order `build_init_boot.py` produces).

## TASK — make the app's output match `fb178e36`'s byte-stream, then re-test
1. Change `patchForRoot` to emit the **same ramdisk** as `build_init_boot.py`:
   real **`lz4 -9`** level compression **and** the same cpio entry order (rename
   stock `/init` -> `/init.real` in place, append new `/init` at **END**).
2. Rebuild, regenerate a patched image from stock `init_boot` + the bundled asset
   `app/src/main/assets/sovereign_init.arm64` (= `1745647a`).
3. Compare its decompressed cpio and sizes to `fb178e36` — aim for a byte-match of
   the ramdisk content/order.
4. **CF-prove first** (`HOME=~/cuttlefish-test`, file-swap `init_boot.img`,
   `cvd create`, run `~/cuttlefish-test/cf-root-smoketest.sh`).
5. **Only then** flash to the phone (`init_boot` only), watch boot; if it loops,
   pull `pstore`/`last_kmsg` (`/sys/fs/pstore/console-ramoops*`) to read the
   kernel's actual failure before changing anything.

## REFERENCE — `build_init_boot.py` recipe (the proven path)
Path: `/mnt/projects/Sovereign/sovereign-init/build_init_boot.py`
(its helper `cpio_surgery.py` is alongside it). Steps:
`unpack_bootimg` → `lz4 -d` → `cpio_surgery.py` (rename `/init`->`/init.real` in
place, append new `/init` at end) → `lz4 -l -9` → `mkbootimg` (header v4) →
`avbtool add_hash_footer --partition_name init_boot --partition_size 8388608
--salt 50564f5645524549474e2d696e69742d626f6f742d76312d73616c74000000ff`

## TOOLCHAIN
- `adb` / `fastboot` / `avbtool` / `lz4` / `mkbootimg` / `unpack_bootimg` are in
  `~/bin`.
- Build the app:
  ```bash
  export JAVA_HOME=/home/USERNAME/.local/share/flatpak/app/com.google.AndroidStudio/current/active/files/extra/jbr
  export ANDROID_HOME=/home/USERNAME/Android/Sdk
  ./gradlew :app:assembleBetaDebug
  ```
- On-device debug app id = `com.sovereign.app.beta` (launcher name **"Debug"**);
  public = `com.sovereign.app` (**"Sovereign"**).
- App entry point is `app/src/main/java/com/sovereign/app/Sovereign.kt` (renamed
  from MainActivity.kt); it's a large monolith (~17.5k lines).

## HOW TO START
Read `BootImagePatcher.kt` (`patchForRoot` + the lz4 and cpio code) and
`build_init_boot.py`, then tell me your plan to align the two **before** you
change anything.
