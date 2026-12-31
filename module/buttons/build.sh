#!/usr/bin/env bash
# Builds Sovereign's button listener (Buttons.java) into the app: assets/buttons/buttons.dex.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Android/Sdk}"
JAVA_HOME="${JAVA_HOME:-$HOME/jdk-17}"
export PATH="$JAVA_HOME/bin:$PATH"
D8="$(ls "$SDK"/build-tools/*/d8 | sort -V | tail -1)"
AJAR="$(ls "$SDK"/platforms/android-*/android.jar | sort -V | tail -1)"
rm -rf build && mkdir -p build/classes build/dex ../../app/src/main/assets/buttons
"$JAVA_HOME/bin/javac" --release 11 -cp "$AJAR" -d build/classes java/com/sovereign/buttons/*.java
"$D8" --release --min-api 26 --lib "$AJAR" --output build/dex $(find build/classes -name '*.class')
cp build/dex/classes.dex ../../app/src/main/assets/buttons/buttons.dex
ls -l ../../app/src/main/assets/buttons/buttons.dex
