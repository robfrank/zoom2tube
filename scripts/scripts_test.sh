#!/usr/bin/env bash
# Tests for package.sh and formula.sh. Run: bash scripts/scripts_test.sh
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d "${TMPDIR:-/tmp}/zoom2tube test.XXXXXX")" # a space in the path on purpose
work="$(cd "$work" && pwd)" # TMPDIR may end in a slash
trap 'rm -rf "$work"' EXIT

fail() { echo "FAIL: $1" >&2; exit 1; }
contains() { grep -qF -- "$2" <<<"$1" || fail "expected to find '$2' in: $1"; }

mkdir -p "$work/bin dir" "$work/out"
echo "windows binary" > "$work/bin dir/zoom2tube.exe"
echo "unix binary" > "$work/bin dir/zoom2tube"

# A Windows build is a zip holding the executable and the README.
zip_path="$("$here/package.sh" 1.2.3 windows x86_64 "$work/bin dir/zoom2tube.exe" "$work/out")"
[ "$zip_path" = "$work/out/zoom2tube-1.2.3-windows-x86_64.zip" ] || fail "zip path was $zip_path"
listing="$(unzip -Z1 "$zip_path")"
contains "$listing" "zoom2tube.exe"
contains "$listing" "README.md"

# Everything else is a tar.gz.
tar_path="$("$here/package.sh" 1.2.3 linux arm64 "$work/bin dir/zoom2tube" "$work/out")"
[ "$tar_path" = "$work/out/zoom2tube-1.2.3-linux-arm64.tar.gz" ] || fail "tar path was $tar_path"
listing="$(tar -tzf "$tar_path")"
contains "$listing" "zoom2tube"
contains "$listing" "README.md"

# The formula carries each checksum once, the three URLs and the license.
cat > "$work/SHA256SUMS" <<SUMS
aaaa  zoom2tube-1.2.3-macos-arm64.tar.gz
bbbb  zoom2tube-1.2.3-linux-x86_64.tar.gz
cccc  zoom2tube-1.2.3-linux-arm64.tar.gz
dddd  zoom2tube-1.2.3-windows-x86_64.zip
eeee  zoom2tube.jar
SUMS
formula="$("$here/formula.sh" 1.2.3 "$work/SHA256SUMS")"
for sum in aaaa bbbb cccc; do
  [ "$(grep -c "sha256 \"$sum\"" <<<"$formula")" = 1 ] || fail "checksum $sum not found exactly once"
done
for file in macos-arm64.tar.gz linux-x86_64.tar.gz linux-arm64.tar.gz; do
  contains "$formula" "https://github.com/robfrank/zoom2tube/releases/download/v1.2.3/zoom2tube-1.2.3-$file"
done
contains "$formula" 'license "Apache-2.0"'
contains "$formula" 'class Zoom2tube < Formula'
contains "$formula" 'bin.install "zoom2tube"'
! grep -qE 'dddd|eeee' <<<"$formula" || fail "formula used a checksum for a file it does not install"

# A missing archive stops the run instead of writing a broken formula.
grep -v linux-arm64 "$work/SHA256SUMS" > "$work/short"
if "$here/formula.sh" 1.2.3 "$work/short" >/dev/null 2>&1; then fail "formula.sh accepted a missing archive"; fi

echo PASS
