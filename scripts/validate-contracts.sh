#!/usr/bin/env bash
# Validate interchange fixtures under scripts/schemas/ against JSON Schema and Kotlin/Swift headers.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCHEMA_DIR="$ROOT/scripts/schemas"
FIXTURE_DIR="$SCHEMA_DIR/fixtures"

cd "$ROOT"

echo "== Contract headers vs sources =="
ANDROID_HEADER=$(python3 - <<'PY'
import re
from pathlib import Path
text = Path("app/src/main/java/ru/tgwatch/TargetCsv.kt").read_text(encoding="utf-8")
m = re.search(
    r'private const val HEADER = "([^"]+)"\s*\+\s*\n\s*"([^"]+)"',
    text,
)
if not m:
    raise SystemExit("Could not parse TargetCsv HEADER")
print(m.group(1) + m.group(2))
PY
)
IOS_HEADER=$(python3 - <<'PY'
import re
from pathlib import Path
text = Path("ios/TgWatchCore/Sources/TgWatchCore/HistoryCSV.swift").read_text(encoding="utf-8")
legacy = re.search(r'public static let legacyHeader = "([^"]+)"', text)
header = re.search(
    r'public static let header = legacyHeader \+ "([^"]+)"',
    text,
)
if not legacy or not header:
    raise SystemExit("Could not parse HistoryCSV headers")
print(legacy.group(1) + header.group(1))
PY
)
if [[ "$ANDROID_HEADER" != "$IOS_HEADER" ]]; then
  echo "Header mismatch between TargetCsv and HistoryCSV" >&2
  echo "Android: $ANDROID_HEADER" >&2
  echo "iOS:     $IOS_HEADER" >&2
  exit 1
fi
echo "v3 header OK: $ANDROID_HEADER"

LEGACY_HEADER=$(python3 - <<'PY'
import re
from pathlib import Path
text = Path("ios/TgWatchCore/Sources/TgWatchCore/HistoryCSV.swift").read_text(encoding="utf-8")
m = re.search(r'public static let legacyHeader = "([^"]+)"', text)
print(m.group(1))
PY
)
echo "legacy header OK: $LEGACY_HEADER"

V3_HEAD="$(head -n1 "$FIXTURE_DIR/csv-v3-valid.csv")"
LEGACY_HEAD="$(head -n1 "$FIXTURE_DIR/csv-v3-legacy-telegram.csv")"
[[ "$V3_HEAD" == "$ANDROID_HEADER" ]] || { echo "csv-v3-valid.csv header mismatch" >&2; exit 1; }
[[ "$LEGACY_HEAD" == "$LEGACY_HEADER" ]] || { echo "csv-v3-legacy-telegram.csv header mismatch" >&2; exit 1; }

echo "== Fixture validation (python) =="
export ROOT SCHEMA_DIR FIXTURE_DIR ANDROID_HEADER LEGACY_HEADER
python3 - <<'PY'
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

root = Path(__import__("os").environ["ROOT"])
schema_dir = Path(__import__("os").environ["SCHEMA_DIR"])
fixture_dir = Path(__import__("os").environ["FIXTURE_DIR"])
v3_header = __import__("os").environ["ANDROID_HEADER"]
legacy_header = __import__("os").environ["LEGACY_HEADER"]

ISO = re.compile(
    r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z$"
)
STATUSES = {"OK", "PARTIAL", "DOWN", "TG_DOWN", "NO_NETWORK", "UNKNOWN"}


def parse_instant(s: str) -> datetime:
    if not ISO.match(s):
        raise ValueError(f"bad timestamp: {s!r}")
    return datetime.strptime(s, "%Y-%m-%dT%H:%M:%S.%fZ").replace(tzinfo=timezone.utc)


def validate_csv(path: Path, expected_cols: int, expected_header: str) -> None:
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines:
        raise ValueError(f"{path}: empty")
    if lines[0] != expected_header:
        raise ValueError(f"{path}: header {lines[0]!r} != {expected_header!r}")
    prev_end = None
    for num, line in enumerate(lines[1:], start=2):
        if not line.strip():
            continue
        fields = line.split(",")
        if len(fields) != expected_cols:
            raise ValueError(f"{path}:{num}: expected {expected_cols} columns, got {len(fields)}")
        start = parse_instant(fields[0])
        end = parse_instant(fields[1])
        if fields[2] not in STATUSES:
            raise ValueError(f"{path}:{num}: bad status {fields[2]!r}")
        duration = int(fields[3])
        if duration < 0 or duration > 600_000:
            raise ValueError(f"{path}:{num}: duration out of range")
        ms = int((end - start).total_seconds() * 1000)
        if ms != duration:
            raise ValueError(f"{path}:{num}: duration {duration} != window {ms}")
        if prev_end is not None and start < prev_end:
            raise ValueError(f"{path}:{num}: start before previous end (non-monotonic)")
        prev_end = end
        lat = fields[4]
        if lat != "":
            li = int(lat)
            if li < -1 or li > 600_000:
                raise ValueError(f"{path}:{num}: latency out of range")
        if expected_cols == 9:
            if not fields[5].isdigit():
                raise ValueError(f"{path}:{num}: clock_epoch")
            if fields[6] not in ("true", "false"):
                raise ValueError(f"{path}:{num}: in_current_statistics")
            if not re.match(r"^[a-z0-9_]{1,32}$", fields[7]):
                raise ValueError(f"{path}:{num}: target_id")
            if not fields[8].isdigit():
                raise ValueError(f"{path}:{num}: endpoint_revision")


validate_csv(fixture_dir / "csv-v3-valid.csv", 9, v3_header)
validate_csv(fixture_dir / "csv-v3-legacy-telegram.csv", 5, legacy_header)

csv_schema_path = schema_dir / "csv-v3.schema.json"
csv_schema = json.loads(csv_schema_path.read_text(encoding="utf-8"))
if csv_schema.get("header") != v3_header:
    raise ValueError("csv-v3.schema.json header does not match sources")
if csv_schema["variants"]["v3"]["header"] != v3_header:
    raise ValueError("csv-v3.schema.json v3 variant header mismatch")
if csv_schema["variants"]["legacy_v1"]["header"] != legacy_header:
    raise ValueError("csv-v3.schema.json legacy header mismatch")

webhook_schema = json.loads((schema_dir / "webhook-event.schema.json").read_text(encoding="utf-8"))
payloads = [
    fixture_dir / "webhook-v1.json",
    fixture_dir / "webhook-v2-heartbeat.json",
]

validator = None
try:
    import jsonschema  # type: ignore

    validator = jsonschema.Draft202012Validator(webhook_schema)
except ImportError:
  pass

for path in payloads:
    data = json.loads(path.read_text(encoding="utf-8"))
    if validator is not None:
        validator.validate(data)
    else:
        version = data.get("schema_version")
        keys_v1 = {
            "schema_version",
            "service_id",
            "event",
            "status",
            "previous_status",
            "checked_at_ms",
            "latency_ms",
            "network",
        }
        keys_v2 = keys_v1 | {"sent_at_ms", "monitoring", "is_stale"}
        allowed = keys_v2 if version == 2 else keys_v1
        extra = set(data) - allowed
        if extra:
            raise ValueError(f"{path}: unexpected keys {extra}")
        if version == 1:
            if set(data) != keys_v1:
                raise ValueError(f"{path}: v1 key set mismatch")
        elif version == 2:
            if set(data) != keys_v2:
                raise ValueError(f"{path}: v2 key set mismatch")
            if data["sent_at_ms"] <= 0:
                raise ValueError(f"{path}: sent_at_ms must be positive")
        else:
            raise ValueError(f"{path}: unknown schema_version")

print("All contract fixtures OK")
PY

echo "validate-contracts: success"