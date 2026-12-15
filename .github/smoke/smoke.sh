#!/usr/bin/env bash
# Runs a zoom2tube build through the paths that need no network.
# Usage: smoke.sh <binary>, or ZOOM2TUBE_CMD="java -jar target/zoom2tube.jar" smoke.sh
set -euo pipefail

if [ -n "${ZOOM2TUBE_CMD:-}" ]; then
  read -r -a CMD <<<"$ZOOM2TUBE_CMD"
else
  CMD=("${1:?usage: smoke.sh <binary>}")
fi

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
sample="$here/sample"
home="$(mktemp -d)"
trap 'rm -rf "$home"' EXIT
# A Windows binary needs Windows paths in environment variables; Git Bash gives it Unix ones.
if command -v cygpath >/dev/null 2>&1; then
  sample="$(cygpath -w "$sample")"
  home="$(cygpath -w "$home")"
fi
export ZOOM2TUBE_HOME="$home"

fail() { echo "SMOKE FAILED: $1" >&2; exit 1; }

output="$("${CMD[@]}" --version)" || fail "--version exited with $?"
[[ "$output" == "zoom2tube "* && "$output" != *unknown* ]] || fail "--version printed: $output"

output="$("${CMD[@]}" status)" || fail "status exited with $?"
[[ "$output" == *"Start date: not set yet"* ]] || fail "status printed: $output"

output="$(ZOOM2TUBE_FOLDER_PATH="$sample" "${CMD[@]}" sync --dry-run)" || fail "sync --dry-run exited with $?"
expected="Would upload: Smoke's test - 2026-01-02"
[[ "$output" == "$expected" ]] || fail "sync --dry-run printed: $output (expected: $expected)"

echo "smoke test passed"
