#!/usr/bin/env bash
# Prints the Homebrew formula for a release, from the release's SHA256SUMS file.
# Usage: formula.sh <version> <sums-file>
set -euo pipefail

version="${1:?version}" sums="${2:?sums file}"
base="https://github.com/robfrank/zoom2tube/releases/download/v$version"

sum_of() {
  local file="zoom2tube-$version-$1.tar.gz" sum
  sum="$(awk -v f="$file" '$2 == f { print $1 }' "$sums")"
  [ -n "$sum" ] || { echo "No checksum for $file in $sums" >&2; exit 1; }
  echo "$sum"
}

macos_arm64="$(sum_of macos-arm64)"
linux_x86_64="$(sum_of linux-x86_64)"
linux_arm64="$(sum_of linux-arm64)"

cat <<RUBY
class Zoom2tube < Formula
  desc "Copies Zoom recordings to YouTube as unlisted videos"
  homepage "https://github.com/robfrank/zoom2tube"
  version "$version"
  license "Apache-2.0"

  on_macos do
    depends_on arch: :arm64

    url "$base/zoom2tube-$version-macos-arm64.tar.gz"
    sha256 "$macos_arm64"
  end

  on_linux do
    on_arm do
      url "$base/zoom2tube-$version-linux-arm64.tar.gz"
      sha256 "$linux_arm64"
    end
    on_intel do
      url "$base/zoom2tube-$version-linux-x86_64.tar.gz"
      sha256 "$linux_x86_64"
    end
  end

  def install
    bin.install "zoom2tube"
  end

  test do
    assert_match version.to_s, shell_output("#{bin}/zoom2tube --version")
  end
end
RUBY
