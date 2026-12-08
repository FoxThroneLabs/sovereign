#!/usr/bin/env bash
# CF-ONLY stand-in for the Sovereign app's root door. Builds a code-only APK with
# package com.sovereign.app (targetSdk 37 -> untrusted_app) that mirrors
# SovereignSu.kt's handshake + exec byte-for-byte, reading the token from
# /dev/sovereign/token. Signed with a THROWAWAY key generated into $OUT.
# Never install on the phone (it would collide with the real app's package).
set -e
OUT=${1:?usage: build.sh <out-dir>}
SDK=/home/nathanaelmyers/Android/Sdk; BT=$SDK/build-tools/36.0.0; AJ=$SDK/platforms/android-37.0/android.jar
JB=/home/nathanaelmyers/.local/share/flatpak/app/com.google.AndroidStudio/current/active/files/extra/jbr/bin
export PATH=$JB:$PATH; HERE=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$OUT/cls" "$OUT/dex"
javac -source 11 -target 11 -classpath $AJ -d "$OUT/cls" "$HERE/src/com/sovereign/app/T.java"
$BT/d8 --min-api 26 --lib $AJ --output "$OUT/dex" "$OUT"/cls/com/sovereign/app/*.class
$BT/aapt2 link -o "$OUT/base.apk" --manifest "$HERE/AndroidManifest.xml" -I $AJ
python3 -I -c "import zipfile,sys;z=zipfile.ZipFile(sys.argv[1],'a');z.write(sys.argv[2],'classes.dex');z.close()" "$OUT/base.apk" "$OUT/dex/classes.dex"
$BT/zipalign -f -p 4 "$OUT/base.apk" "$OUT/aligned.apk"
keytool -genkeypair -keystore "$OUT/throwaway.jks" -storepass android -keypass android -alias t -keyalg RSA -keysize 2048 -validity 30 -dname CN=cftest >/dev/null 2>&1
$BT/apksigner sign --ks "$OUT/throwaway.jks" --ks-pass pass:android --key-pass pass:android --out "$OUT/sovtest.apk" "$OUT/aligned.apk"
echo "built $OUT/sovtest.apk  — CF: adb install -r; am start -n com.sovereign.app/.T; logcat -s SOVTEST"
