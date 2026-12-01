CycloneDX 1.6 JSON schemas, published under Apache-2.0, are vendored for
validation without network access. Source:
https://github.com/CycloneDX/specification/tree/1.6/schema

SHA-256 of the unmodified source files:

```
3e92dddbc30cf7f6a02b80f0942b1a4cfd4fb1c26f1dfc4310afa9d613cafb93  bom-1.6.schema.json
8bae002c25e723db7ee1f26afde680ae1a2b1a8f6b4b4b0fd65dc3becb090aae  jsf-0.82.schema.json
baa9d3bd1ed57b6751b0887edead6b5063ff53ff7429cf85d476c6c94af0166e  spdx.schema.json
```

## Interchange contracts (Wave 0)

Normative semantics: `docs/superpowers/specs/2026-12-01-observation-semantics.md`.

| Artifact | Role |
|----------|------|
| `csv-v3.schema.json` | v3 and legacy CSV column order and row rules |
| `webhook-event.schema.json` | Webhook JSON v1 and v2 allowlists (`oneOf`) |
| `fixtures/csv-v3-valid.csv` | Nine-column sample (empty `latency_ms` on DOWN, UNKNOWN row) |
| `fixtures/csv-v3-legacy-telegram.csv` | Five-column Telegram legacy (`TG_DOWN`) |
| `fixtures/webhook-v1.json` | `schema_version` 1 delivery shape |
| `fixtures/webhook-v2-heartbeat.json` | `schema_version` 2 heartbeat freshness fields |

Validation (local or CI):

```sh
bash scripts/validate-contracts.sh
```

The script:

- Parses `TargetCsv.kt` and `HistoryCSV.swift` headers and checks fixture first lines.
- Validates CSV rows (timestamps, duration, allowed statuses, v3 columns).
- Validates webhook fixtures with `jsonschema` when installed; otherwise uses a
  pure-Python allowlist check matching Android `WebhookPayload` tests.

No secrets or live webhook URLs belong in fixtures.
