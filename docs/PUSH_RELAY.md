# Push Wake Relay

Mobile clients may register an opaque push URL with Tox friends. When a message cannot be delivered immediately (friend offline), the sender can trigger a **wake notification** without exposing message content.

## Public relay

| Field | Value |
|-------|-------|
| Base URL | `https://push.khandaq.org` |
| FCM endpoint | `https://push.khandaq.org/toxfcm/fcm.php?id=<token>&type=1` |
| Route address (task 18, R1) | `https://push.khandaq.org/wake?r=<route id>` (see "Route ids") |
| Config | `config/khandaq_push.json` |

## Privacy model

From `config/khandaq_push.json`:

```json
"privacy": {
  "payload_contains_message_content": false,
  "payload_contains_tox_id": false,
  "payload_contains_sender_public_key": true,
  "sender_public_key_format": "64_hex_chars_optional_query_param_from"
}
```

The relay:

- Receives **FCM device token** (or compatible push token) in the URL
- Sends a generic notification to wake the app
- Does **not** receive Tox message plaintext
- From Android 0.2.64 / iOS 1.4.34 may receive an **encrypted preview** (`preview`) and an opaque
  event id (`pid`) in the `/wake` body. The preview is sealed on the sender's device for the
  recipient's device (ChaCha20-Poly1305, key derived from a secret that never leaves the recipient's
  phone); the relay forwards it as FCM data `khq_pv`/`khq_pid`, de-duplicates by a hash of
  (token, pid) for at most six hours, and never logs either. Format and test vectors:
  [PUSH_PREVIEWS.md](PUSH_PREVIEWS.md)
- May receive a **lifetime** (`ttl`, whole seconds, 1 to 86400) in the `/wake` body: how long the push services keep
  the wake for a device out of reach (FCM v1 `android.ttl`, APNs `apns-expiration`). A call's wake is what it is for
  (WAKE.md W10): an "Incoming call" an hour late calls nobody. Another value, or none, leaves the services' own, as
  before; like the preview it is not signed. It tells the relay no more than that a lifetime was asked for.
- Does **not** receive full Tox IDs (address + checksum/nospam)
- May receive an optional **sender public key** (64 hex chars) via `&from=` — forwarded in FCM `data` as `sender_pubkey` / `from` so the app can open the right chat
- Does **not** receive receiver Tox ID

## Route ids

Task 18 S2, step R1 ([DESIGN-spaces.md](DESIGN-spaces.md) section 10). A push address that carries the device
token lets two spaces of one phone be linked by any contact of both, and gives every contact a credential that
targets the device. A route id takes the token's place: 128 random bits, written as 32 lowercase hex characters,
that the relay maps to the token. Contacts hold the route id; only the relay and the push services hold the token.
The relay can still link the spaces of one device, being the holder of the token; contacts cannot.

**The address.** `https://push.khandaq.org/wake?r=<route id>`, with `&cap=<C>` per contact exactly as a token
address carries it today (the per-contact capability of `/register`, `DESIGN-push-per-install-capabilities.md`).

**The calls**, all JSON bodies:

| Call | Body | Answer |
|---|---|---|
| `POST /register/challenge` | `{"token"}` | `{"cid"}`, and a data push to the token with `khandaq_reg_nonce`, `khandaq_reg_cid` (unchanged) |
| `POST /route` (new route) | `{"token", "cap", "cid", "nonce"}` | `200 {"r", "ttl_days"}`; `403` without a challenge, `400` for a wrong or expired one |
| `POST /route` (refresh) | `{"token", "cap", "r"}` | `200 {"r", "ttl_days", "refreshed": 1}`: the same route, no challenge |
| `POST /route/revoke` | `{"cap"}` | `200 {"revoked": 0 or 1}` |
| `POST /wake` | `{"r", "sender", "cap", "preview", "pid", "ttl"}`, or the route as `?r=` | as a token wake; `404 {"error": "unknown route"}` for a route the relay does not hold |

- `cap` in `/route` is the space's **route capability**: 22 to 128 base64url characters (the clients mint 32 random
  bytes), kept by the space and never given to a contact. It owns the route. It is not one of the per-contact
  capabilities a contact presents on a wake.
- **Only the device makes a route for its token.** A new route needs a `/register/challenge` answered for that
  token, as a capability does: everyone who ever held a token address knows the token, and if knowing it made a
  route, the token would remain a way to reach the device after R3 turns token addresses off.
- **One route per space.** A new route replaces the one the same `cap` owned, whatever its token; so when the
  device token changes, the space gets a new route id and the old one stops (as a token address stops with its
  token). A refresh keeps the route id. Revoking needs only `cap`, so a space at notification level off, or a
  space being deleted, gives its route up even when its push token no longer works.
- **Waking by route.** The sender signs `r \n sender \n ts` (the route id where the token stood; the pre-image is
  otherwise unchanged) and sends the route id in the body, as the token moved into the body; the relay also takes
  it from the query, since that is the address as published. A request names a token or a route, never both. Once
  the relay has the token, everything is a token wake's: the per-contact capability check, previews, de-duplication
  by (token, pid), coalescing per token and the rate limit, so a device's wakes by route and by token address are
  one stream. The FCM message is the same; it does not say which route it came by.
- **A token that is gone.** When FCM answers a send with 404 `UNREGISTERED` (the device deleted its token, as a
  phone whose main space is at notification level off does, or the app is gone from it), a wake by token or by
  route answers `410 {"error": "gone"}`: the sender marks the address dead until a new packet 181
  ([WAKE.md](WAKE.md) W7). Any other failure of the send stays `502 {"error": "upstream send failed"}` (`503`
  while FCM is not configured), a 404 without `UNREGISTERED` included: that is a wrong project id, not a dead
  token. Since SEC-05 (16 December 2026); 502 before, which a sender spent its slots on.
- **Storage.** Table `pushroute` in `/data/stats.db`: a hash of the route id, a hash of the route capability, the
  token hash `th` that every other table uses, and the token sealed under a key only the route id gives (SHAKE-256
  key stream, HMAC-SHA256 tag, standard library only). A copy of the database yields no token, no route id and no
  route capability. One device token holds at most `PUSH_ROUTE_MAX_PER_TOKEN` routes (4; the least recently used
  goes), and a route nobody woke or refreshed for `PUSH_ROUTE_TTL_DAYS` (180) is dropped, as an unused capability is.
- **Logs.** No route id, route hash, token or token hash is logged on any route path; `/health/detail` has
  `routes` (counts of routes, devices and outcomes) and `emission_paths.token_address_pct`, the share of wakes
  still addressed by a token, which R3 waits on ([PUSH_AUTH_ROLLOUT.md](PUSH_AUTH_ROLLOUT.md)).

**Clients (R1).** Android and iOS accept a route address from a contact and wake it (`POST /wake` with `r` in the
body). Nothing publishes a route id before R2, and R2 gives one only to a contact that sends packet 190/04
([WAKE.md](WAKE.md) 2.1). The desktop wakes a contact's route or token address of this relay by [WAKE.md](WAKE.md)
(since 14 December 2026, PARITY NOT-03); having no push of its own, it receives none.

## Allowed push URL prefixes (client-side validation)

Configured in `config/khandaq_push.json`:

- `https://push.khandaq.org/toxfcm/fcm.php?id=`
- `https://push.khandaq.org/wake?r=` (a route id of 32 lowercase hex, task 18 R1)

No other: since 15 December 2026 the relays of others (`tox.zoff.xyz`, `toxcon2020.zoff.cc`, ntfy, UnifiedPush,
Mozilla) are no address on any client, Android included ([WAKE.md](WAKE.md), A3).

## Server deployment (maintainers)

Templates: `infra/push/` — Docker Compose + nginx. Firebase service account JSON is **never** committed; use `secrets/push-relay.env.example`.

## CA anchors and rotation (maintainers)

`push.khandaq.org` is the only host the clients pin, and the pinning is expressed **three times**, by
hand, in three languages (the desktop since NOT-03, 14 December 2026, [WAKE.md](WAKE.md) 5.5):

| where | form | file |
|---|---|---|
| Android | four SHA-256 SPKI pins + `<pin-set expiration="…">` | `khandaq-android-trifa/…/res/xml/network_security_config.xml` |
| iOS | three base64 DER certificates passed to `SecTrustSetAnchorCertificates`, plus the same expiry as `c.year/c.month/c.day` | `khandaq-ios/…/OCTSubmanagerChatsImpl.m` |
| desktop | the same three certificates as iOS (`anchorsInForce`), given to `QSslConfiguration::setCaCertificates`, plus the same expiry as `anchorsYear/anchorsMonth/anchorsDay` | `khandaq-desktop/src/net/wakerelay.cpp` |

The certificate is issued by Let's Encrypt through certbot (`scripts/deploy-push-relay.sh`), so every
anchor is an ISRG root or an LE intermediate and the calendar is theirs, not ours. Verified 21 Aug 2026
against the live chain: `leaf → YE1 → Root YE → ISRG Root X2` (X2 itself cross-signed by X1).

| anchor | notAfter | Android | iOS |
|---|---|---|---|
| ISRG Root X1 (RSA 4096) | 2035-06-04 | ✅ | ✅ |
| ISRG Root X2 (ECDSA P-384) | 2040-09-17 self-signed / 2032-09-02 as X1 cross-sign | ✅ | ✅ |
| ISRG Root YE (ECDSA P-384) | **2032-09-02** | ✅ | ✅ |
| LE YE1 intermediate | 2028-09-02 | ✅ | — *(deliberate)* |

YE1 is Android-only on purpose: an Android `<pin-set>` matches **any** certificate in the validated
chain, so pinning the issuing intermediate is a free extra check, while iOS uses
`SecTrustSetAnchorCertificatesOnly(true)`, where anchoring an intermediate adds nothing once Root YE is
anchored. Do not "fix" that asymmetry.

**The expiry is an anti-brick valve, not an oversight.** After `2027-08-01` both clients silently fall
back to ordinary system-CA validation, so a botched CA migration cannot permanently kill push. The
risk is that the refresh never happens and the control just disappears on a known date, so
`scripts/check-push-ca-anchors.py` (wired into `.github/workflows/security-checks.yml`, on every push
and weekly) fails the build when the expiry is within 120 days, when the two platforms' anchor sets
diverge, or when the two copies of the date disagree.

### Rotation procedure

1. Re-fetch the live chain and read it, rather than trusting any document including this one:
   `openssl s_client -connect push.khandaq.org:443 -servername push.khandaq.org -showcerts </dev/null`
2. For each new anchor, confirm it chains to a key that is **already** trusted here before you rely on
   it: `openssl verify -partial_chain -trusted <already-pinned.pem> <new.pem>`.
3. Compute the pin for the Android side:
   `openssl x509 -in c.pem -pubkey -noout | openssl pkey -pubin -outform der | openssl dgst -sha256 -binary | openssl base64`
4. Edit **every** client in the same commit: the Android pin list *and* `expiration`, the iOS
   `kKhandaq*B64` constants *and* the `embedded` array *and* the `c.year/c.month/c.day` expiry, the desktop's
   `isrgRoot*B64` constants *and* `anchorsInForce` *and* `anchorsYear/anchorsMonth/anchorsDay`.
5. Push the expiry out roughly 12 months and run `python3 scripts/check-push-ca-anchors.py` locally —
   it fails on exactly the mistakes this step invites.
6. Ship a client release on **both** stores and of the desktop, and only then let the old expiry approach.

**Add before you remove.** A release that adds a new anchor and drops an old one in the same step
strands every user who has not updated yet. Overlap for at least one release.

## iOS note

Production push requires real `GoogleService-Info.plist` and APNs entitlements (maintainer setup). Placeholder plist in tree is for local development only.
