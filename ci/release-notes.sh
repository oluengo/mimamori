#!/usr/bin/env bash
# Prints the CHANGELOG section of a version. Fails if there is none.
set -euo pipefail
notes="$(awk -v v="$1" '/^## /{on = ($2 == v); next} on' CHANGELOG.md | sed -e '/./,$!d')"
[ -n "$notes" ] || { echo "CHANGELOG.md has no notes for $1." >&2; exit 1; }
echo "$notes"
