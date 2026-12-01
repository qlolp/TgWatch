# Built-in TLS pinning (optional trust plane)

TgWatch pins **bundled HTTPS probe hosts only**. Custom user HTTPS targets,
webhooks, regional checks and third-party URLs use the platform trust store and
are never pinned.

## Scope

Pins apply when Telegram primary checks open connections through
`BuiltInTlsPinning.openConnection` for these hosts (see
`app/src/main/assets/builtin_tls_pins.properties`):

- `api.telegram.org`, `web.telegram.org`, `core.telegram.org`
- `matrix.org`, `web.whatsapp.com` (when used as bundled extras)
- Control hosts `ya.ru`, `mail.ru`, `www.gstatic.com`

MTProto TCP probes are not TLS-pinned.

## Failure behaviour

A pin mismatch throws `SSLException`, which the probe layer records as a TLS
transport failure. It does **not** invent `TG_DOWN` without control evidence:
classification stays `UNKNOWN` or `PARTIAL` according to the usual rules.

## Rotation

1. Fetch SHA-256 SPKI pins (base64, no `sha256/` prefix) for each host before a
   release that changes certificates:

   ```bash
   echo | openssl s_client -connect api.telegram.org:443 -servername api.telegram.org 2>/dev/null \
     | openssl x509 -pubkey -noout \
     | openssl pkey -pubin -outform der \
     | openssl dgst -sha256 -binary \
     | openssl base64
   ```

2. Update `app/src/main/assets/builtin_tls_pins.properties`. Multiple pins per
   host are comma-separated (backup pins).
3. Run unit tests: `:app:testDebugUnitTest` — `BuiltInPinStoreTest`,
   `BuiltInTlsPinningTest`.
4. Note the rotation in release notes.

Hosts with **no** property entry skip pinning for that host (platform trust only).