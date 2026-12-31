#!/usr/bin/env bash
# Sovereign public release — one command.
# Usage: ./release-public.sh <versionName> "<notes>"
# Example: ./release-public.sh 1.0.4 "Card Vault, stock-lane features, tidier nav bar"
#
# Does, in order, stopping at the first failed gate:
#   1. Bumps versionCode (+1) and versionName in app/build.gradle.kts; commits + pushes just that file.
#   2. Builds the signed public release.
#   3. Verifies the signer certificate (must match the 1.0.1+ release key) — STOP if not.
#   4. Publishes the GitHub Release on FoxThroneLabs/sovereign-releases.
#   5. Downloads the published APK back and compares SHA-256 — STOP before the flip if it differs.
#   6. Points update-public.json at the new release; commits + pushes sovereign-releases.
set -euo pipefail

EXPECTED_CERT="acc0c407c9565dc09bbef23dd90211a78ac8953e03474d8642ce88977acd32f6"
RELEASES_REPO="FoxThroneLabs/sovereign-releases"
RELEASES_DIR="$HOME/sovereign-releases-repo"
JAVA_HOME_PATH="${JAVA_HOME_PATH:-$HOME/.local/share/flatpak/app/com.google.AndroidStudio/current/active/files/extra/jbr}"
# Every step needs this JDK, not only gradle: apksigner (step 3) execs `java`.
export JAVA_HOME="$JAVA_HOME_PATH"
export PATH="$JAVA_HOME/bin:$PATH"

VERSION_NAME="${1:-}"
NOTES="${2:-}"
if [ -z "$VERSION_NAME" ] || [ -z "$NOTES" ]; then
  echo "Usage: ./release-public.sh <versionName> \"<notes>\""
  exit 1
fi

cd "$(dirname "$0")"
if [ ! -f app/build.gradle.kts ]; then
  echo "STOP: run this from the Sovereign project root (app/build.gradle.kts not found)."
  exit 1
fi

echo "== Step 0: System UI module note =="
# The What's new card on Home shows these notes. When this release bundles a newer
# System UI module (the old power menu module), the notes must say so (people have to tap Update module
# in Throne and restart to get it), so the release stops if they don't mention it.
PM_FILE=app/src/main/java/com/sovereign/app/PowerMenuIntegration.kt
pm_version() { grep -oP 'BUNDLED_VERSION\s*=\s*\K[0-9]+' | head -1; }
LAST_RELEASE=$(git log -1 --format=%H --grep='^Release [0-9]' -- app/build.gradle.kts || true)
PM_NOW=$(pm_version < "$PM_FILE" || true)
PM_THEN=""
if [ -n "$LAST_RELEASE" ]; then PM_THEN=$(git show "$LAST_RELEASE:$PM_FILE" 2>/dev/null | pm_version || true); fi
if [ -n "$PM_NOW" ] && [ -n "$PM_THEN" ] && [ "$PM_NOW" -gt "$PM_THEN" ]; then
  if ! printf '%s' "$NOTES" | grep -qiE 'System UI module|power menu module|Update module'; then
    echo "STOP: this release updates the System UI module (v$PM_THEN -> v$PM_NOW), but the notes don't say so."
    echo "Add a sentence like: \"The System UI module is updated: tap Update module in Throne and restart once.\""
    exit 1
  fi
  echo "System UI module v$PM_THEN -> v$PM_NOW, and the notes mention it."
else
  echo "System UI module unchanged (v${PM_NOW:-?})."
fi

echo "== Step 1: version bump =="
if ! git diff --quiet -- app/build.gradle.kts; then
  echo "STOP: app/build.gradle.kts has uncommitted changes. Commit or stash them first — the script will not guess."
  exit 1
fi
CURRENT_CODE=$(grep -oP 'versionCode\s*=\s*\K[0-9]+' app/build.gradle.kts | head -1)
NEW_CODE=$((CURRENT_CODE + 1))
sed -i -E "s/versionCode\s*=\s*[0-9]+/versionCode = $NEW_CODE/" app/build.gradle.kts
sed -i -E "s/versionName\s*=\s*\"[^\"]*\"/versionName = \"$VERSION_NAME\"/" app/build.gradle.kts
echo "versionCode $CURRENT_CODE -> $NEW_CODE, versionName -> $VERSION_NAME"
git add app/build.gradle.kts
git commit -m "Release $VERSION_NAME: versionCode $NEW_CODE, versionName $VERSION_NAME"
git push

echo "== Step 2: build signed public release =="
JAVA_HOME="$JAVA_HOME_PATH" ./gradlew :app:assemblePublicRelease --no-configuration-cache
APK_BUILT="app/build/outputs/apk/public/release/app-public-release.apk"
[ -f "$APK_BUILT" ] || { echo "STOP: built APK not found at $APK_BUILT"; exit 1; }

echo "== Step 3: signer certificate gate =="
APKSIGNER=$(find "$HOME/Android/Sdk/build-tools" -name apksigner -type f 2>/dev/null | sort -V | tail -1 || true)
if [ -z "${APKSIGNER:-}" ]; then
  echo "STOP: apksigner not found under ~/Android/Sdk/build-tools — cannot verify the signing key."
  exit 1
fi
CERT=$("$APKSIGNER" verify --print-certs "$APK_BUILT" | grep -oP 'certificate SHA-256 digest:\s*\K[a-f0-9]+' | head -1)
if [ "$CERT" != "$EXPECTED_CERT" ]; then
  echo "STOP: signer certificate mismatch."
  echo "  got:      $CERT"
  echo "  expected: $EXPECTED_CERT"
  echo "An update signed with a different key will NOT install over the current build. Nothing was published."
  exit 1
fi
echo "Signer certificate OK."

ASSET="Sovereign-$VERSION_NAME-public.apk"
cp "$APK_BUILT" "/tmp/$ASSET"
LOCAL_SHA=$(sha256sum "/tmp/$ASSET" | cut -d' ' -f1)
echo "APK SHA-256: $LOCAL_SHA"

echo "== Step 4: publish GitHub Release v$VERSION_NAME =="
gh release create "v$VERSION_NAME" "/tmp/$ASSET" \
  --repo "$RELEASES_REPO" \
  --title "Sovereign $VERSION_NAME" \
  --notes "$VERSION_NAME: $NOTES"

echo "== Step 5: round-trip verification =="
rm -f "/tmp/verify-$ASSET"
curl -sL -o "/tmp/verify-$ASSET" "https://github.com/$RELEASES_REPO/releases/download/v$VERSION_NAME/$ASSET"
REMOTE_SHA=$(sha256sum "/tmp/verify-$ASSET" | cut -d' ' -f1)
if [ "$REMOTE_SHA" != "$LOCAL_SHA" ]; then
  echo "STOP: downloaded APK hash does not match the built APK."
  echo "The release exists on GitHub, but update-public.json was NOT flipped. Fix the release before flipping."
  exit 1
fi
echo "Round-trip hash OK."

echo "== Step 6: flip update-public.json =="
if [ ! -d "$RELEASES_DIR/.git" ]; then
  git clone "https://github.com/$RELEASES_REPO.git" "$RELEASES_DIR"
else
  git -C "$RELEASES_DIR" pull --ff-only
fi
python3 - "$RELEASES_DIR/update-public.json" "$NEW_CODE" "$VERSION_NAME" "$VERSION_NAME: $NOTES" "https://github.com/$RELEASES_REPO/releases/download/v$VERSION_NAME/$ASSET" << 'PYEOF'
import json, sys
path, code, name, notes, url = sys.argv[1], int(sys.argv[2]), sys.argv[3], sys.argv[4], sys.argv[5]
with open(path) as f:
    data = json.load(f)
data["versionCode"] = code
data["versionName"] = name
data["notes"] = notes
data["url"] = url
with open(path, "w") as f:
    json.dump(data, f, indent=2)
    f.write("\n")
print(json.dumps(data, indent=2))
PYEOF
git -C "$RELEASES_DIR" add update-public.json
git -C "$RELEASES_DIR" commit -m "Update public channel to $VERSION_NAME (versionCode $NEW_CODE)"
git -C "$RELEASES_DIR" push

echo ""
echo "DONE — Sovereign $VERSION_NAME (versionCode $NEW_CODE) is live."
echo "Testers will be offered the update on their app's next check."
echo "Release: https://github.com/$RELEASES_REPO/releases/tag/v$VERSION_NAME"
