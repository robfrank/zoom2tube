#!/usr/bin/env bash
# Packs a native binary with the README into a release archive and prints the archive's path.
# Usage: package.sh <version> <os> <arch> <binary> <outdir>
#   os: macos|linux|windows   arch: arm64|x86_64
set -euo pipefail

version="${1:?version}" os="${2:?os}" arch="${3:?arch}" binary="${4:?binary}" outdir="${5:?outdir}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
name="zoom2tube-$version-$os-$arch"

mkdir -p "$outdir"
outdir="$(cd "$outdir" && pwd)"
stage="$(mktemp -d)"
trap 'rm -rf "$stage"' EXIT
cp "$binary" "$stage/$(basename "$binary")"
cp "$root/README.md" "$stage/README.md"

if [ "$os" = windows ]; then
  archive="$outdir/$name.zip"
  rm -f "$archive"
  # Windows runners have 7z; Git Bash has no zip. Elsewhere zip is the fallback.
  if command -v 7z >/dev/null 2>&1; then
    (cd "$stage" && 7z a -tzip "$archive" . >&2)
  else
    (cd "$stage" && zip -qr "$archive" . >&2)
  fi
else
  archive="$outdir/$name.tar.gz"
  tar -czf "$archive" -C "$stage" .
fi
echo "$archive"
