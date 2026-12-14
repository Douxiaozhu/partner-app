# Partner chat attachment transport · isolated staging prototype

**Client code is wired for opt-in staging; this Worker is not deployed. No real account, physical device or live storage was used.** Existing chat and location routes remain unchanged. This is an authenticated ciphertext transport, not a file-sharing website or push implementation. The server cannot validate that the sender encrypted correctly; production clients must not offer an unencrypted fallback.

## Wire contract

Both requests use exactly the existing chat origin, `Authorization: Bearer <64 lowercase hex session token>` and `X-Partner-Space: <lowercase UUID v4>`. Do not send the bearer token to third-party domains, follow redirects for these requests, or put tokens into URLs. For the media ID use a fresh lowercase UUID v4. No query string, filename, MIME type, coordinates, thumbnail or original file metadata in the route or headers.

| Request | Body / response |
| --- | --- |
| POST `/v6/contact/media/{uuid}` | `Content-Type: application/octet-stream`; bounded opaque ciphertext (29 to 8,388,608 bytes inclusive), optional accurate `Content-Length`, no content encoding. Returns `{id,bytes,sha256,expiresAt}` (lowercase SHA-256 hex; expiry in Unix ms). 201 new; 200 retry of identical bytes by same sender. |
| GET `/v6/contact/media/{uuid}` | Sends raw ciphertext, `Content-Type: application/octet-stream`, byte count and `X-Partner-Cipher-SHA256`. Recipient must verify encrypted pointer's digest/length, then authenticate/decrypt before display. Only the current enrolled pair can request it. |

Typical failures: 401 expired/deleted session; 403 missing/closed/blocked/nonmember pair; 404 unknown/unavailable to that pair or expired object; 409 conflicting existing ID or in-flight upload; 410 expired ID on a retry still awaiting purge; 413 body too large; 415 unsupported content type; 429 per-account request limit (12 combined requests/minute) or pair media quota (32 objects and 128 MiB); 503 staging/config/storage failure. Responses are private, no-store. No provider/public/presigned URLs.

## Client interoperability

- GET `/v6/contact/media/capabilities` takes the same bearer and pair headers. It returns protocol `partner-contact-media-v1`, a maximum of three photos, 60,000 voice milliseconds, and the ciphertext size cap. The server verifies the authenticated current pair before responding. Older or disabled servers fail closed; ordinary text/location chat is not blocked.
- Existing encrypted chat plaintext remains a single `text` field. The media body starts with `[partner:media:v1]\n` then JSON: photos have `type:"photos"` and one to three `items`; voice has `type:"voice"`, one item and `durationMs`. Each item contains a fresh UUIDv4 `id`, clear byte count `bytes`, and ciphertext digest `sha256`; no file name or MIME from intent. Older clients may display literal markers; for readable media both partners update.
- HKDF-SHA256: raw 32-byte pairing key; salt is pair UUID UTF-8; info `partner-contact-v1/media`; output 32-byte AES key. AES-256-GCM AAD is domain, pair, authenticated sender, and object UUID joined with newline, without a final newline. Packet: 12-byte random nonce, ciphertext, 16-byte tag. Fixed nonce in the published vector is testing only, never used for application messages.
- Transfer must finish before the media pointer is sent. Exact retry reuses the original authenticated packet with the same object ID. Reduced-size JPEGs must be re-encoded from pixels to omit original EXIF/GPS. Voice uses native AAC in MPEG-4. Do not grant download access from a quote preview; re-check scope before displaying or finishing a transfer.
- Optional rich link card also stays within one encrypted `text`, beginning `[partner:link:v1]\n` then `{url,title,summary}`. Explicit sender-only metadata retrieval is optional; recipient cards never fetch the source automatically. Link preview handling is separate from attachment storage.

## Staging prerequisites and gates

1. Copy only the **schema** of the existing `shared_sessions`, `shared_spaces`, `shared_blocks` into a new synthetic staging D1, seed only test rows, and apply `schema.sql`. Confirm account sign-out and pair lifecycle match the production code design. The prototype mirrors the [existing contact worker](https://github.com/Douxiaozhu/partner-app/blob/main/server/contact/contact-worker.deployed.js#L15-L20) session/pair/block boundary and bearer domain; it does not read account data itself outside a request.
2. Create a dedicated, **private** R2 bucket bound as `CONTACT_MEDIA`; verify public r2.dev and custom public bucket domains are disabled, and do not issue public/presigned links. Bind `DB` and explicitly enable `CONTACT_MEDIA_ENABLED=1` only after configuration; Worker code cannot detect bucket public access settings. Match the SSL/origin rules; route only this prefix under your staging chat hostname or call `fetchMedia` from the existing router before the legacy POST-only check.
3. Invoke `sweep` on a scoped staging schedule; apply a second bucket lifecycle expiration (e.g. eight days) to random `media-v1/` objects. A row becomes unservable at the seven-day logical TTL whether physical cleanup ran or not. Sweep claims expired/stale reservations before deletion; independent bucket lifecycle covers orphan objects. Actual bucket expiry, database snapshots, backup retention, unbind/data-deletion handling, rate/load abuse across many accounts, and costs need verification before public shipment.
4. Verify both real platforms, actual remotely staged D1/R2 checksum behavior + concurrent worker instances, logout/unbind/block while transfer is in progress, response cancellation, TTL/purge and crash/retry between SQL/R2 operations. Cloudflare service configuration must not export media request URLs, session tokens, payloads or encrypted object metadata to analytics/log collection. Prototype emits no such logs. Do not enable on the live app or promise ongoing compatibility until verified.
5. Physical deletion is not instant; unbinding or revocation blocks future access but cannot retract bytes already retrieved. Do not claim deletion of local partner copies or D1 point-in-time backups. The prototype has no manual delete or administrative tooling, does not extend expiry, and does not send notifications.

## Reproduce tests

Node 24, no dependencies: `node --test media-worker.test.mjs`.

The tests run the actual SQL in memory and check storage behavior in a deterministic R2 mock: feature gate; membership-gated capability status; exact stable bytes and SHA-256; ownership/retry; cross-pair rejection and state revocation; malformed, streamed-oversize and exact-limit payloads; quotas; auth recheck during async writes/reads; checksum mismatch; lease/expiry cleanup. No live network, Cloudflare access, native apps, or production changes.

References: [R2 Workers API](https://developers.cloudflare.com/r2/api/workers/workers-api-reference/), [R2 lifecycle](https://developers.cloudflare.com/r2/buckets/object-lifecycles/), [D1 Workers API](https://developers.cloudflare.com/d1/worker-api/).
