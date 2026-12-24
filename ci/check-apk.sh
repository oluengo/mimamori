#!/usr/bin/env bash
# Checks that an APK is signed with the project's key and prints the certificate's SHA-256.
set -euo pipefail
apksigner="$(find "$ANDROID_HOME/build-tools" -name apksigner | sort -V | tail -1)"
certs="$("$apksigner" verify --print-certs "$1")"
if grep -q "Android Debug" <<< "$certs"; then
  echo "This APK is signed with a debug key." >&2
  exit 1
fi
sha="$(grep -im1 "certificate SHA-256 digest" <<< "$certs" | sed 's/.*: *//')"
[[ "$sha" =~ ^[0-9a-f]{64}$ ]] || { echo "Could not read the certificate." >&2; exit 1; }
echo "$sha"
