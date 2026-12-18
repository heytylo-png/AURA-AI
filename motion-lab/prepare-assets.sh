#!/usr/bin/env bash
# Reconstruct the versioned art pack into Android's standard static assets directory.
set -euo pipefail
export LC_ALL=C
cd -- "$(dirname -- "$0")"
mkdir -p src/main/assets
temp="$(mktemp src/main/assets/motion.zip.XXXXXX)"
trap 'rm -f "$temp"' EXIT
cat asset-parts/motion.part-* > "$temp"
expected="$(cat asset-parts/motion.sha256)"
actual="$(sha256sum "$temp" | cut -d ' ' -f 1)"
test "$actual" = "$expected"
mv "$temp" src/main/assets/motion.zip
echo "Motion archive hash verified: $actual"
