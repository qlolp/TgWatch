#!/usr/bin/env bash
# Record host-JVM allocation baselines for 65k history preparation (Gate A, Wave 4).
# Compare before/after Room or large schema changes by saving this script's stdout.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

echo "== TgWatch history allocation baseline =="
echo "date: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
echo "commit: $(git rev-parse --short HEAD 2>/dev/null || echo unknown)"
echo

run_host_test() {
  echo "-- Host JVM: HistoryPreparationAllocationTest (prints HOST_65K line) --"
  bash ./gradlew :app:testDebugUnitTest \
    --tests ru.tgwatch.HistoryPreparationAllocationTest \
    --no-daemon --console=plain 2>&1 | tee /dev/stderr | rg 'HOST_65K|^BUILD ' || true
}

run_tight_heap() {
  if ./gradlew :app:tasks --all --no-daemon 2>/dev/null | rg -q 'historyRetentionHeapTest'; then
    echo
    echo "-- Tight heap: historyRetentionHeapTest (64 MiB JVM) --"
    bash ./gradlew :app:historyRetentionHeapTest --no-daemon --console=plain 2>&1 | rg '^BUILD ' || true
  else
    echo
    echo "-- historyRetentionHeapTest task not registered; run manually: --"
    echo "  ./gradlew :app:historyRetentionHeapTest"
  fi
}

echo "Gradle commands (manual):"
echo "  ./gradlew :app:testDebugUnitTest --tests ru.tgwatch.HistoryPreparationAllocationTest"
echo "  ./gradlew :app:historyRetentionHeapTest"
echo

if ! command -v java >/dev/null 2>&1; then
  echo "WARN: java not found; skipping gradle runs."
  exit 0
fi

run_host_test
run_tight_heap

echo
echo "Compare: grep HOST_65K and BUILD SUCCESSFUL from two runs; regress if uncachedPerCall >= 4MiB,"
echo "cachedPerCall or statsHitPerCall >= 1024, or historyRetentionHeapTest fails."