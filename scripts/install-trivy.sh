#!/usr/bin/env bash
# Install a pinned Trivy release from GitHub assets (not get.trivy.dev).
# Usage: install-trivy.sh [version] [install-dir]
# Default version matches CI; install-dir defaults to ${RUNNER_TEMP:-/tmp}/trivy-bin.
set -euo pipefail

version=${1:-v0.75.0}
version=${version#v}
install_dir=${2:-${RUNNER_TEMP:-/tmp}/trivy-bin}
mkdir -p "$install_dir"

os=$(uname -s)
arch=$(uname -m)
case "$os/$arch" in
  Linux/x86_64|Linux/amd64) asset="trivy_${version}_Linux-64bit.tar.gz" ;;
  Linux/aarch64|Linux/arm64) asset="trivy_${version}_Linux-ARM64.tar.gz" ;;
  Darwin/x86_64|Darwin/amd64) asset="trivy_${version}_macOS-64bit.tar.gz" ;;
  Darwin/arm64) asset="trivy_${version}_macOS-ARM64.tar.gz" ;;
  *)
    echo "Unsupported platform for Trivy install: $os/$arch" >&2
    exit 1
    ;;
esac

base="https://github.com/aquasecurity/trivy/releases/download/v${version}"
workdir=$(mktemp -d)
trap 'rm -rf "$workdir"' EXIT

curl -fsSL -o "$workdir/checksums.txt" "${base}/trivy_${version}_checksums.txt"
curl -fsSL -o "$workdir/$asset" "${base}/${asset}"

expected=$(awk -v name="$asset" '$2 == name { print $1; exit }' "$workdir/checksums.txt")
if [ -z "$expected" ]; then
  echo "Checksum entry missing for ${asset}" >&2
  exit 1
fi
actual=$(sha256sum "$workdir/$asset" | awk '{ print $1 }')
if [ "$actual" != "$expected" ]; then
  echo "Trivy archive checksum mismatch for ${asset}" >&2
  echo "expected=${expected}" >&2
  echo "actual=${actual}" >&2
  exit 1
fi

tar -xzf "$workdir/$asset" -C "$workdir" trivy
install -m 0755 "$workdir/trivy" "$install_dir/trivy"

if [ -n "${GITHUB_PATH:-}" ]; then
  echo "$install_dir" >> "$GITHUB_PATH"
fi
echo "Installed Trivy v${version} to ${install_dir}/trivy"
"$install_dir/trivy" version
