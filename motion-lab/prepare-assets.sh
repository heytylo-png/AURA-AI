#!/usr/bin/env bash
# Reconstruct both pinned art packs into Android's standard static assets directory.
set -euo pipefail
export LC_ALL=C
cd -- "$(dirname -- "$0")"
mkdir -p src/main/assets
for name in motion arm_repair; do
  temp="$(mktemp "src/main/assets/$name.zip.XXXXXX")"
  trap 'rm -f "$temp"' EXIT
  cat asset-parts/"$name".part-* > "$temp"
  expected="$(cat "asset-parts/$name.sha256")"
  actual="$(sha256sum "$temp" | cut -d ' ' -f 1)"
  test "$actual" = "$expected"
  mv "$temp" "src/main/assets/$name.zip"
  echo "$name archive hash verified: $actual"
done
