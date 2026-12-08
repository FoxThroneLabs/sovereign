#!/usr/bin/env bash
# Sign a Sovereign-native module zip with the dedicated module
# signing key and print the catalog "signature" fields to publish
# in sovereign-modules' repo.json.
#
#   tools/sign-module.sh --cert                  signer fingerprint + public key
#   tools/sign-module.sh sign <module.zip>       print the catalog signature fragment
#   tools/sign-module.sh verify <zip> <sig-b64>  self-check a signature (OK / FAIL)
#   tools/sign-module.sh sign-file <file>        print a detached signature document
#                                                (revocations.json -> revocations.json.sig)
#   tools/sign-module.sh verify-file <file> <sig-b64>
#                                                self-check a file signature (OK / FAIL)
#
# Reads module-signing.properties in the repo root (gitignored —
# storeFile / storePassword / keyAlias / keyPassword), or the file
# named by $MODULE_SIGNING_PROPERTIES. The module keystore lives
# OUTSIDE the repo, next to the release keystore; its password
# never enters git.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA="$JAVA_HOME/bin/java"
else
  JAVA="java"
fi
exec "$JAVA" tools/SignModule.java \
  --props "${MODULE_SIGNING_PROPERTIES:-module-signing.properties}" "$@"
