# Waking a contact's phone (NOT-03)

A phone whose app is asleep or closed is not online for Tox, so a message or a call to it waits on the sender's
device. A wake is a request to the push relay ([PUSH_RELAY.md](PUSH_RELAY.md)) that makes the push service wake that
phone, which then comes online and takes what waits. This is the senders' contract: what a client accepts as a
contact's address, when it wakes, what it sends and what an answer means, with the vectors in `tools/wake/`. The
relay is in PUSH_RELAY.md, previews in [PUSH_PREVIEWS.md](PUSH_PREVIEWS.md), the signature in
[PUSH_AUTH_ROLLOUT.md](PUSH_AUTH_ROLLOUT.md). Section 5 is the security review of the desktop's wakes.

Written 14 December 2026 with the desktop's port (decisions D1 to D4 of the lead, section 7). The phones keep their
own rules for now (section 1); bringing them to this contract is a task of its own for each.

## 1. What the phones do (master, 14 December 2026)

The two phones agree on the address and the request, and since 15 December 2026 on when (W1 to W9); the table
says what each did before.

| | Android | iOS |
|---|---|---|
| The address arrives | Lossless packet 181: `B5` then the URL in UTF-8, sent by the phone to every friend when the friend comes online and when its push token changes (`HelperFriend.send_pushurl_to_friend`), first without `cap`, again with it once registered | The same packet; since 14.12.2026 read by the contract when it arrives (A1 to A8, `OCTWakeRules`): a refused one leaves the stored one and the log names the rule (`OCTPushUrlValidator` before, which took `tox.zoff.xyz`) |
| Kept | `FriendList.push_url` in the database; since 15.12.2026 only an address of A1 to A6, read when it arrives (`HelperFriend.read_wake_address_packet`, `WakeAddress`: a refused packet leaves the stored one, A8) and when used; whatever came, before | `OCTFriend.pushToken` in Realm, written when it changes; when it came and whether it is dead in the profile's defaults (`OCTWakeAddressBook`), gone with the friend |
| Replaced, dropped | By every packet 181 that A1 to A6 accept (by every one before 15.12.2026); never cleared by a packet; gone with the friend (removed or blocked) | The same |
| Hosts woken | `push.khandaq.org` (token and route) only, since 15.12.2026: before, `tox.zoff.xyz` and `toxcon2020.zoff.cc` too, and ntfy / UnifiedPush / Mozilla when their switch was on; an address of theirs kept from before is never woken, and the two switches are forgotten at start | `push.khandaq.org` (token and route) only, since 14.12.2026 (`tox.zoff.xyz` too before) |
| A text to someone offline | By the contract since 15.12.2026 (`WakePlan`, `WakeService`): at once, then the slots per contact from the newest text that waits, while our node is online and they are offline, ended by the receipt, their coming online or the text gone; after a start one wake per contact for the last slot reached. Before: one wake as the message was written, again only if it went out unsent before our node was online; a text that left with an id and got no receipt: slots 10 s, 45 s, 2 min to 6 h after it was sent, one wake a pass for all of a friend's messages | By the contract since 14.12.2026 (`OCTWakePlan`, `OCTWakeService`): at once, then the slots per contact from the newest text that waits, while our node is online and they are offline, ended by the receipt, their coming online or the text gone; it woke 9 times 21 s apart, also while our node was offline |
| A file | A queued outgoing file: one wake, outside the plan since 15.12.2026 (W7 and W8 hold it, its row counts it as it goes) | One wake, as Android (since 14.12.2026; 9 wakes 21 s apart, no stop, before) |
| A call | At every call that starts (also to someone online), one wake; Wait and call: by the slots while it waits, ended with the wait (since 15.12.2026; once as it started, before) | Wait and call: by the slots while it waits, ended with the wait (since 14.12.2026; 9 wakes 21 s apart, not stopped, before) |
| Groups, reactions | Only with previews (190/01, 190/03) | The same |
| A preview | When the friend's key K (190/01) is known: texts and files | The same |
| `sender` | Our own public key | Our own public key (since 14.12.2026; a `from=` found in the address before) |
| 429 | W7 since 15.12.2026 (`WakePlan`): 429 holds the address, 401 and 403 every wake of the profile, 400, 404 and 410 make it dead until a new packet 181, no answer holds the address 1 min, doubling to 2 h (before: a backoff per address for 429 only, other refusals used up the slot, no answer asked again every 5 s) | W7 since 14.12.2026: 429 holds the address, 401 and 403 every wake of the profile, 400, 404 and 410 make it dead until a new packet 181, no answer holds the address 1 min, doubling to 2 h (60 s each time until 15.12.2026; not read before) |
| Gate | Its own push switch (`PREF__use_push_service`) | None |
| Proxy | The user's SOCKS5 proxy, else Orbot, else direct | Since 14.12.2026 the profile's own proxy, SOCKS5 or HTTP, the relay's name looked up by the proxy, its registrations too; nothing while the network is held (rule 5.6); it went direct before |
| TLS | CA pins for `push.khandaq.org` (X1, X2, Root YE, YE1) until 2027-08-01 | Anchors X1, X2, Root YE, only them, until 2027-08-01 |

The relay coalesces wakes of one token to one in 45 s, keeps 120 requests a minute per address, and checks the
capability of the address when the token has one. It runs soft: unsigned wakes are served
(`docs/release-evidence/push-0.2.99-4d3703038201.json`, measured 3 December 2026: `auth_mode` `soft`, `enforce_by`
2027-02-19).

iOS follows this contract since 14 December 2026 (section 9), Android since 15 December 2026 (section 10): its
addresses (A1 to A8, `WakeAddress`: no relay of others is woken) and its wakes (`WakePlan`, W1 to W9, the port of the
reference as iOS's `OCTWakePlan`, run by `WakeService` in place of the two loops of before).

On Android none of the vectors differs since 15 December 2026 (`WakeVectorsTest`). Its two loops of before differed in
17 of 51 addresses, 5 of 16 answers and 25 of 27 schedules: they kept and woke what the contract refuses (`tox.zoff.xyz`
with the token in the URL among them), woke once per waiting text and by the slots only a text sent without its
receipt, did not tell 400, 401, 403, 404 and 410 apart from other answers, kept no address dead or old, and woke an
online contact's phone at the slots of a text without its receipt (each case is in the history of this file).

## 2. The address

A packet 181 from friend F is read so (in this order; the vectors name each refusal):

- A1. Its URL is 1 to 1372 bytes, the packet's limit (`size`), of UTF-8 (`utf8`). A packet that is only the id
  changes nothing.
- A2. No byte outside `!` to `~`, and no `@`, `\` or `#` (`character`), the A33 rule of the phones.
- A3. It begins with one of two shapes of our relay, byte for byte (`prefix`):
  `https://push.khandaq.org/toxfcm/fcm.php?` (a token address) or `https://push.khandaq.org/wake?` (a route
  address). Any other host, scheme, port or path, and the third-party relays Android woke until 15 December 2026,
  are refused: a wake there would give this computer's address and the moment it writes to a server Khandaq does not
  run, and the old shape carries the token in the URL.
- A4. The query is `name=value` pairs split on `&`, each with a name and an `=` (`query`); a name given twice
  refuses the address (`twice`). A token address has `id` and no `r`, a route address `r` and no `id` (`shape`).
- A5. `r` is 32 characters of `0-9a-f` (`route`). `id`, its `%XX` escapes decoded, is 10 to 4096 characters of
  `A-Za-z0-9_-:.` (`token`).
- A6. `cap`, if present, is 16 to 256 characters of `A-Za-z0-9_-`, base64url as the clients mint it (`cap`).
- A7. Every other pair (`from`, `type`, anything new) is allowed and ignored: a request is built from `id` or `r` and
  `cap` only, never from the URL as it came.
- A8. A refused packet leaves the address kept as it was (as iOS). An accepted one replaces it, with the time it came.

**Kept** per contact with the profile's own settings (the desktop: `wakeAddress`, `wakeAddressMs`,
`wakeAddressDead` in the profile's file, beside the alias and the note), so encrypted exactly when the profile is;
gone with the contact (removed or blocked); never in a backup (PROFILE-BACKUP.md B5) nor in a log. The time is
written when the address changes and at most once a day otherwise, so a contact who sends the same packet again and
again writes nothing. An address not sent again for 180 days (the relay's `PUSH_ROUTE_TTL_DAYS` and
`PUSH_CAP_TTL_DAYS`) is dropped: a phone sends it again each time it comes online. A second space keeps none (5.7).

### 2.1 Which address a phone gives: packet 190/04 (R2)

A contract of 16 December 2026. Android (section 10) and iOS (section 9) send and read 190/04 since 17 December 2026,
in their main space; the desktop does not yet. With it a phone gives a route address (A4, A5) to
each contact that says it wakes one, so R2 waits for no share of the fleet (PUSH_AUTH_ROLLOUT.md): the relay cannot
measure that share, as every client sends the same request, and a contact given an address it cannot wake could no
longer wake us.

- P1. The packet: lossless custom packet 190, subtype 0x04, version 0x01, then one byte of abilities, 4 bytes in all:

      BE 04 01 <abilities>

  Bit 0 (0x01) says that this client wakes a route address of our relay (A3 to A6). The other bits are sent as 0 and
  read as nothing; they are kept for abilities of later. A packet of any other length or version changes nothing. As
  every packet 190 it is taken from a friend only (PUSH_PREVIEWS.md), whatever the device's previews can do (Android
  below API 28 included).

  | Bytes | Read as |
  |---|---|
  | `BE040101`, `BE0401FF` | wakes a route address |
  | `BE040100`, `BE0401FE` | does not |
  | `BE0401`, `BE04010100`, `BE040201` | nothing: what was kept stays |

- P2. Who sends it: every client that wakes a route address and knows this packet (Android, iOS and the desktop), each
  space from its own profile, with bit 0 set, to a friend each time the friend comes online (its Tox link is up),
  first of the packets that go then. It has nothing to do with push: the desktop, which has none, sends it, and so does
  a phone at level Off or without a token.
- P3. What a phone keeps: per friend and per space, whether the friend's last 190/04 read had bit 0 (`wakesRoute`),
  with the space's own settings as the address of section 2 is; gone with the friend (removed or blocked), never in a
  backup nor in a log. A friend that never sent one counts as not. It is confirmed at every connection: when the
  friend comes online and no 190/04 with bit 0 comes within 10 s (P5), `wakesRoute` is cleared and the friend gets
  the token address as one without it. A friend gone back to a build without 190/04 sends none, and a flag kept for
  ever would leave it with an address it cannot wake. A 190/04 with bit 0 clear clears it at once. The 10 s end before
  anything else that happens at that moment: a 190/04 that comes at the tenth second comes after them. The desktop
  keeps nothing, as it gives no address.
- P4. Which address packet 181 carries to friend F:

  | The space | F's `wakesRoute` | The address |
  |---|---|---|
  | either, at level Off | either | none (5.8; DESIGN-spaces.md 10) |
  | main | set, a route id held | the route address `https://push.khandaq.org/wake?r=<route id>`, `cap` as today |
  | main | set, no route id held, a request for one under way | nothing new: F keeps the address it has |
  | main | set, no route id held, the last request for one failed | the token address, until a route id is held |
  | main | not set | the token address, as today |
  | second | set, a route id held | the route address |
  | second | otherwise | none |

  A request for a route id fails in any way: no answer, a 5xx, 400 or 403 (a challenge refused), no nonce within
  30 s, or 404 or 501 (the relay knows no routes: a relay without R1). A route id is lost when a refresh is answered
  404 and the new one asked for at once fails. Then every friend with `wakesRoute` is given the token address, and
  the route address again once a route id is held (P5). The lead's rule of 17 December 2026: such a friend is given
  the token address no more often than a release before R2 gives it (at each connection), no friend holds an empty
  or dead address (the route of a token gone) for longer than one request, and a request merely under way, as after
  a new token, gives the token to nobody.
- P5. When packet 181 goes: as today (F comes online, the token changes, F's capability is registered), and also to F
  at once when F's `wakesRoute` turns set or clear (a 190/04, or its 10 s that pass), and to every online friend with
  `wakesRoute` when the space gets a route id or a new one; the token address goes to them when a request for one
  fails, the first time since a route id was held or asked for (P4). When F comes online with `wakesRoute`, what P4
  gives goes at once; without it, 181 waits up to
  10 s for F's 190/04, so a contact on a build that sends it is never handed the token address first. Either way,
  10 s after F came online with no 190/04 with bit 0, the token address goes (P3). When the token changes, the route
  id held is dropped (the relay's route names the old token) and a new one is asked for; a friend with `wakesRoute`
  keeps the address it has until the new route address comes, or the token address if that request fails (P4).
- P6. The route id of a space (PUSH_RELAY.md "Route ids"): asked for when the space has a token, its level is not Off
  and it holds none or its token changed (a challenge for the token, then `POST /route` with the space's route
  capability); refreshed (`POST /route` with `r`) at a start when it was made or refreshed more than 30 days before,
  so the relay's 180 days never run out, and asked for anew when a refresh is answered 404; a request with no answer
  or a 5xx is asked again 1 min later, doubling to 2 h, as W7 holds an address, and so is any other answer to a new
  route id (a challenge that failed: 400, 403); a relay that knows no routes (P4) is asked again at the next start, and
  a start begins every wait anew; revoked (`POST /route/revoke`) when the level turns Off, as the token is deleted
  (SEC-05), whenever the space ever asked for a route id, held or not (a request whose answer was lost may have made
  one), and asked again so while the level stays Off; leaving Off drops the revoke, as the new route id replaces
  whatever the route capability owned. The route capability is 32 random bytes in base64url, made once per space,
  kept with the space's settings, given to nobody, never in a backup, a log, a screenshot or a snapshot of a test; no
  route id is either. While the main space is at Off the device holds no token (SEC-05), so the second space
  holds no route
  id either and gets no push; from R3, when no contact can wake a token address any more, Off revokes only the main
  space's route and keeps the token.
- P9. What a phone shows of a wake (SEC-05; the lead, 17 December 2026). A preview that opens under the main space's
  `M` shows by the main space's level, one that opens under the second space's `M` by the second space's level, and
  neither shows anything at Off. A wake without a preview, or with one that no key opens, cannot be placed by what it
  carries; a space at Off gives no address (P4), so such a wake is the other space's:

  | Main space | Second space | What shows |
  |---|---|---|
  | not Off | none on the device | the generic text, as a wake without a preview shows it today |
  | not Off | Off | the main space's: as today, by the main space's level |
  | Off | not Off | the second space's: the generic text ("Khandaq", "New message"), no name, as a notification of the second space (its neutral channel, private on the lock screen, no badge) |
  | not Off | not Off | the generic text, no name and no text, by the closer rules of the two: as a notification of the second space |
  | Off | Off, or none | nothing |

  Until R3 a phone whose main space is at Off holds no token (P6), so the third row comes only from R3 on; a phone shows
  it so already, as a stray push may come. Vectors: `placing` (section 6).
  A phone holds only the running space's `M` (the lead, 17 December 2026). The process of the second space knows both
  levels and places a wake by the whole table. The process of the main space knows nothing of a second space and places
  as if there were none: a wake of the second space while that space is closed looks like the main space's generic one
  (as a wake without a preview goes today), and shows nothing while the main space is at Off. No mark of the second
  space is kept where the main space could read it: on iOS the push extension, a process of its own, knows nothing of
  a second space either, so it places every wake as the main space's (I4; the decision of I10 to give it the second
  space's `M` was taken back on 17 December 2026, as below in section 9).
- P7. What an older client does:
  - A contact whose build does not send 190/04 (the builds of R1 included) keeps the main space's token address and
    wakes us as before; it gets no address of the second space, as before R2.
  - A client that does not know 190/04 drops it: Android's `PushPreviewPeers.onPacket` reads subtypes 1 to 3 only,
    iOS's `OCTTox` drops a packet 190 it cannot read, the desktop's `Air::PushPreview::take` refuses any other
    subtype, and a client without packet 190 ignores the packet. So it goes to every friend, as 190/01 does.
  - A phone whose build does not read 190/04 gives every contact the token address, as today.
  - A contact that sent 190/04 and then goes back to a build without it (an older APK or IPA installed by hand; the
    stores do not go back) sends none at its next connection, so 10 s later it gets the token address again (P3)
    and wakes us as before.
- P8. What stays:
  - A contact that held the token address keeps knowing the token until it changes (Off, a new install); a route
    address given later does not take that back. R3 does, at the relay.
  - A contact can leave out 190/04 and be given the main space's token address, as every contact is today; R3 ends
    that too. It is given nothing by the second space, so a contact of both cannot link them by an address.
  - The relay changes nothing (R1 serves routes). The share of wakes by route grows in `emission_paths` of
    `/health/detail` as contacts update; `token_address_pct` stays R3's gate.

## 3. When a client wakes

- W1. Something of ours waits for F: a text that could not go, or went without its receipt and now waits for F, or
  Wait and call (CALL-02) runs for F. The time of the newest of them counts.
- W2. F is offline for Tox, and our own node is online: a wake while our node is offline would wake a phone that
  then finds nobody. A friend whose Tox link is up counts as online even before their status says so: their packet
  181 comes on that link first.
- W3. F has an address that A1 to A6 accept, that is not dead (W7) and came within 180 days.
- W4. Wakes are due at the slots of Android counted from the newest thing that waits: at once, 45 s, 2 min, 5 min,
  12 min, 30 min, 1 h, 2 h, 4 h, 6 h. A wake goes for the last slot reached, never for the ones missed before it
  (Android's `slotToSend`); one schedule per contact, not per message. Something newer that begins to wait starts
  the slots again. After the 6 h slot nothing more until something new waits.
- W5. A slot reached less than 45 s after a wake to F got through is used without a wake: the relay would coalesce
  it.
- W6. F online, nothing waiting any more (delivered, cancelled), Wait and call ended or the contact gone: the
  schedule ends at once.
- W7. The answer:

  | Status | Means | What follows |
  |---|---|---|
  | 2xx | through | the slot is used |
  | 429 | address backoff | this address waits 1 min, doubling at each one in a row, at most 2 h (Android's, `WakePlan.backoffMs`); the slot is kept |
  | 401, 403 | profile backoff | our signature, not the address: every wake of the profile waits 1 min, doubling, at most 2 h, and the log says so once per refusal; the address stays alive |
  | 400, 404, 410 | dead | the relay does not know the address: nothing goes to it until a new packet 181 replaces it |
  | other 3xx, 4xx, 5xx | used | the slot is used |
  | none (network, timeout, TLS refused, an answer over 8 KiB) | none | this address waits 1 min, doubling at each none in a row, at most 2 h, as for 429 (since 15.12.2026; 60 s each time before); any answer ends the doubling, and so do a new packet 181 and a start; the slot is kept |

  A relay out of reach for hours (blocked where the user is, say) would otherwise be asked once a minute for every
  contact that waits, at the cost of battery and traffic. The wait is the address's, as 429's: a new message does not
  end it.

- W8. At most 2 wakes in flight and one started a second for the whole profile; a contact whose wake is in flight
  is not woken again until its answer.
- W9. The schedule lives in memory. After a start, a contact with messages still waiting from before is woken for the
  last slot their newest message has reached, once our node is online: one wake for a queue older than 6 h.
- W10. A call (since 15.12.2026, R2's calls). A phone can sleep while its contacts still see it online: an app put in
  the background keeps its link for some seconds, and a call to it then rings nowhere. So a call that starts to F
  while F is online wakes F's phone once, at once, with the call preview of PUSH_PREVIEWS.md ("A call") and an event
  id of its own: outside the plan, it moves no slot, and it is the one wake that goes to someone online (W2 does not
  hold it); W3, W7 and W8 do, and one that cannot go then is dropped. A wake of the plan whose newest thing (W1) is
  Wait and call carries the call preview too, one event id for the whole wait; a newer text's carries the text's. A
  group call wakes nobody. Every call's wake asks the push services to keep it an hour (`"ttl":3600`, section 4).

Previews, reactions, groups and files follow PUSH_PREVIEWS.md on every client, the desktop's since 15.12.2026: a
text's wake carries its preview when the contact's key of 190/01 is known (Wait and call's, the call's: W10); a
reaction, a group's text or file, and a file whose transfer waits wake once each, outside the plan, held by W2, W3, W7
and W8, and not when the contact is online by the time it would go. The desktop keeps no queue of files for someone
offline, so a file of its wakes only when its transfer was cut. A client that sends a preview keeps the request of
section 4 and adds the fields of PUSH_PREVIEWS.md.

## 4. The request

`POST https://push.khandaq.org/wake`, nothing in the query, as the phones send it:

- Body, in this order, no spaces: `{"r":"<route id>","sender":"<64 hex>","cap":"<cap>"}` for a route address,
  `{"token":"<id>","sender":"<64 hex>","cap":"<cap>"}` for a token address; `cap` only when the address has one.
  `sender` is our own public key in upper-case hex (D2): iOS ends its wake by it and opens the chat it names. Then
  `,"preview":"…","pid":"…"` when the wake carries a preview (PUSH_PREVIEWS.md), and last, for a call's wake (W10),
  `,"ttl":3600`: the push services keep it an hour for a phone out of reach, then drop it, as an "Incoming call"
  later than that calls nobody (the relay hands it on as `android.ttl` and `apns-expiration`, PUSH_RELAY.md; one
  that does not take it yet ignores it). A call's wake asks for its hour with a preview or without one.
- `Content-Type: application/json; charset=utf-8`; `User-Agent` the phones'
  (`Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0`), so that the relay's log does not tell a
  desktop from a phone; `Accept-Language: *`; no cookie, no cache, no redirect followed, at most 8 KiB of the answer
  read, 10 s in all.
- When the build has a secret: `Authorization: Bearer <hex>` and `X-Khandaq-Ts: <unix seconds>`, the lowercase hex
  HMAC-SHA256 of `<id or r> \n <sender> \n <ts>` under the secret. A build without one sends neither.

## 5. Security review of the desktop

### 5.1 What the desktop adds

Until now the desktop never spoke to the relay. Now a desktop that writes to a phone contact who is offline, or waits
to call one, makes HTTPS requests to `push.khandaq.org` by the schedule of section 3. Tox traffic is the same.

### 5.2 What the relay and the network learn

- The relay: the address the request came from (the computer's, or its proxy's), the time, the route id or token
  (and through it the recipient's device), the hash of the capability, and our public key as `sender`. nginx logs
  address, time, path, status and user agent; the relay's own log takes none of the identifiers.
- Google or Apple: what a phone's wake gives them: the token, and `sender_pubkey`, our public key (D2).
- The network between: that this computer talks to `push.khandaq.org` (the name in TLS), at the moments it writes to
  someone offline. Through a proxy, the proxy and its exit see that instead; the local network sees the proxy.
- Who wakes whom: the relay links the waker's address and key to the recipient's device, as a phone's wake does.

### 5.3 What the desktop never sends

The text of a message, a name (ours, the contact's, a group's), a file name, a preview, our Tox ID with its nospam,
the contact's key, the profile's name, the app's version, a language, a cookie, or the address as it came (A7). The
body is built from the parsed fields only (`Air::Wake::body`).

### 5.4 Abuse

- A wake in a loop: W4 bounds it to 10 wakes per new waiting thing per contact, W5 and the relay's 45 s coalescing to
  one a 45 s, W8 to one request a second for the profile, W7 stops a dead address at once and holds every wake while
  the relay refuses our signature. A contact who sends packet 181 in a flood changes one field and writes nothing
  (section 2).
- After being blocked or removed: the address goes with the contact's settings, and their queue with them
  (`Outbox::removeChat`): nothing waits, nothing wakes.
- A stale address: a dead route answers 404 and is marked dead (W7); a token FCM no longer knows answers 410 and is
  marked dead too (the relay since SEC-05; before, it failed at the push service with 502 until the slots ran out);
  an address not sent again for 180 days is dropped. A phone deletes its token at Off (5.8) and, on Android, at
  Delete profile and Erase everything (DESIGN-spaces.md 13.3), so the addresses its contacts held answer 410 from
  then.
- A contact who gives the address of somebody else's phone: the desktop then wakes that phone when it writes to that
  contact. The phones have the same exposure; the capability in the address is the victim's for that contact, so the
  victim can revoke it, and A3 keeps every wake on our relay (no other host, no SSRF).
- The relay as an attacker: it can drop wakes or answer 429, 401 or 404; it learns 5.2 and no more.

### 5.5 TLS

Qt Network, already linked. A wake asks TLS 1.2 or later and verifies the peer; for `push.khandaq.org` the
certification authorities of the request are only the three anchors of iOS (ISRG Root X1, ISRG Root X2, Root YE as
cross-signed by X2; `WakeRelay::tls`, `QSslConfiguration::setCaCertificates`, which also stops the system's roots from
loading on demand), until 2027-08-01, from which day the system's CAs, as the phones. Nothing calls
`ignoreSslErrors`; a redirect is an answer, never followed. `scripts/check-push-ca-anchors.py` reads the desktop's
copy as a third one (the same certificates as iOS, the same date as both). A refused handshake is "none" (W7) in the
log, with nothing of the address. `test_wakerelay` checks against a relay of the test on the computer that a chain of
another authority is refused with the phones' anchors, with an anchor of the test that is not its own and with the
system's CAs, and that its own anchor takes it; against the live relay, only with `KHANDAQ_TEST_LIVE_RELAY=1`, one
`GET /health` that the anchors take the live chain. `WakeRelay` keeps a `QNetworkAccessManager` of its own: Qt reuses
an open connection to a host whatever the TLS configuration of a later request, so no request of the app with other
anchors may share it.

### 5.6 Proxies and Tor

A wake goes through the proxy of the profile, as Tox and the update check do (`UpdateNetwork::route`): SOCKS5 or
HTTP, the relay's name looked up by the proxy. A proxy without an address or port means no wake at all, never a
direct request (an unusable proxy, [NETWORK.md](NETWORK.md#a-proxy-that-cannot-be-used) rules 47 to 52, holds
every request of the app). A person who sends Tox through a proxy or Tor does so to hide the computer's address; a direct wake
would give that address and the moment of writing to our relay and to the local network. Android does the same, and
iOS since 14.12.2026 (section 9), its registrations of a capability too. With this rule there is no switch for the
wakes (D3).

### 5.7 Lock and spaces

- The main space stays online while the window is locked (DESIGN-spaces.md 4), and its queue keeps going: its wakes
  go on while locked, as the phones' do. Nothing of the lock screen changes.
- The second space (behind `-DSPACES`, off in releases) neither keeps addresses nor wakes: its wakes would come from
  the same computer as the main space's and let the relay link the two keys by address and time (DESIGN-spaces.md 4,
  "Who can link the spaces").

### 5.8 Notification levels (SEC-05)

The level is the recipient's: its phone shows a wake by the level of its space, and a space at Off gives no address.
The desktop sends no preview, so the phone shows the relay's generic text ("Khandaq", "New message") at every level
but Off; nothing the desktop sends can show more than the recipient's level allows. The desktop's own level does not
touch its wakes.

### 5.9 Logs and storage

The log says only the outcome ("Wake: went, 200", "Wake: no answer", "Wake: the relay does not know an address,
404", "Wake: the relay refused our signature, 401", "Wake: an address refused, prefix"), never the contact, the
address, the token, the route id, the capability, the signature or the secret (`test_wakeservice` reads every line).
Addresses are kept as section 2 says; the schedule is in memory.

### 5.10 The signing secret

The relay serves unsigned wakes while soft and refuses them once `PUSH_AUTH_ENFORCE=1` (then W7's profile backoff
holds every wake and the log says it once per refusal). The secret is shared and already in every APK and IPA, so a
desktop binary that carries it exposes nothing new. The build reads `KHANDAQ_PUSH_AUTH_SECRET` from the environment
of the configure step (letters and digits only) into `khandaq/wakesecret.h` of the build folder: never in the source
tree, never a CMake cache variable, never on a command line, never printed (configure says only "signed" or
"unsigned"). The lead puts it into the desktop's release kit (D4); builds made by others sign nothing and work only
while the relay is soft. Tests use a secret of their own.

### 5.11 What stays

The relay still learns who wakes whom and when (DESIGN-push-per-install-capabilities.md 7); a contact can still wake
us within the relay's limits; a token address still names the device until R2 and R3; a profile without a password
keeps addresses in a plain file, as it keeps its history.

## 6. Vectors

`tools/wake/build_wake_vectors.py` is the reference (standard library only) and writes `wake_vectors.json`
(`--check` says whether the file is as made):

- `addresses`: the bytes of a packet 181 after its id, and what is kept of them (kind, id, capability) or the code of
  the rule that refuses them;
- `requests`: the body and the signature of a wake under the test secret, byte for byte, a call's with its preview
  and its `ttl` too (W10);
- `answers`: what each status means (W7);
- `schedules`: profiles in time, their events and answers, and the wakes they give; an event `"ring"` is a call that
  starts to the contact (W10);
- `routeAbility`: the bytes of a packet 190/04 and what they say (P1);
- `addressChoice`: every row of P4, and what packet 181 carries;
- `giving`: one space in time, its friends coming online and sending 190/04, its route id, a request for one that
  fails, its token and level, and the packets 181 it sends (P3, P5);
- `routeKeeping`: the route id of one space in time, the calls it makes to the relay with the answers it took (P6),
  and what they tell `giving` (P5);
- `placing`: the levels of the two spaces, the key a wake's preview opens under, and what shows (P9).

The desktop (`test_airwake`) and iOS (`WakeVectorsTests`) run every vector of `addresses`, `requests`, `answers` and
`schedules`; Android runs them against what it does today (`WakeVectorsTest`, section 1), and `routeAbility`,
`addressChoice`, `giving` and `routeKeeping` too (`PushRoutesVectorsTest`, section 10), and so does iOS
(`PushRoutesVectorsTests`, section 9). Android and iOS run `placing` too, each against its `WakePlacing`
(`PushRoutesVectorsTest`, `WakeVectorsTests`).

## 7. Decisions (the lead, 14 December 2026)

- D1. The schedule: Android's slots to 6 h, per contact (W4).
- D2. `sender`: our key, as the phones send it.
- D3. No switch: the proxy rule (5.6) keeps the wakes off a direct path.
- D4. The secret from the environment at configure (5.10); the lead puts it into the desktop's release kit.
- 401 and 403 are our signature, not a dead address: a backoff of the whole profile and one line in the log (W7).

## 8. The desktop

`Air::Wake` (`src/model/air/airwake.*`: the address, the body, the signature, the answers, the plan),
`WakeRelay` (`src/net/wakerelay.*`: one request, its TLS and proxy), `WakeService` (`src/net/wakeservice.*`: the checks
of one profile, W8, the log), the packet in `Core::handleWakeAddressPacket`, the address in `Settings`
(`getFriendWakeAddress`), the facts in `Widget::wakeFacts`. The words of a wait say a signal goes to the phone when one
can (the address alive and the proxy usable), as the phones say it: the tray of waiting messages, the question before
calling someone offline and the call band while it waits. A Debug build may wake a relay of its own on the computer
(`KHANDAQ_QA_WAKE_RELAY`, the URL of its `/wake`, and `KHANDAQ_QA_WAKE_ANCHORS`, a PEM file); a Release build never
reads them. Previews (15.12.2026, PUSH_PREVIEWS.md): `Air::PushPreview` (`src/model/air/airpushpreview.*`: packet 190,
the plaintext, the seal and the event id, by the cases of the contract byte for byte), the packet in
`Core::handlePushPreviewPacket` and `Widget::onFriendPushPreviewPacket` (from a friend only, never logged), the key and
the group hashes of a friend's phone in `Settings` (`getFriendPushPreviewKey`, `getFriendGroupPresence`,
`getFriendGroupWake`); a wake of the plan carries the preview of the newest text that waits
(`Widget::wakePreviewOfText`); a reaction, a group's text or file and a file whose transfer was cut wake once each by
`WakeService::wakeOnce` (`Widget::wakeForReaction`, `wakeForGroupReaction`, `wakeForGroupText`, `wakeForGroupFile`,
`onFileSendCut`; whom a group message wakes: `Air::PushPreview::groupWakeTargets`).

## 9. iOS

The way of every call to the relay (14 December 2026): `KhandaqRelayRoute` (objcTox, `OCTSubmanagerChats.h`) is the
way of the profile's core, made from the configuration its manager started with: through the proxy of the profile
(`connectionProxyDictionary` of the session: SOCKS5 with the relay's name handed to the proxy, or an HTTP proxy's
`CONNECT`), never directly past it; nowhere while the network is held (NETWORK.md rule 49); direct without a proxy.
`KhandaqPushWakeTransport` takes it for every wake (`OCTSubmanagerChatsImpl relayRoute`, its own device's wake too) and
`KhandaqPush.postJSON` for the registrations (challenge, confirm, revoke). A Debug build may send them to a relay of its
own (`KHANDAQ_QA_WAKE_RELAY`, the URL of its `/wake`, each call keeping its path, and `KHANDAQ_QA_WAKE_ANCHORS`, a PEM
file of its CA in place of the relay's anchors), as the desktop does; a Release build never reads them
(`scripts/check-ios-qa-hooks.py`, in the security checks). The update check of iOS goes the same way since #1548
(`UpdateFetch.Route`). A walk on iOS names its relay by its address (`https://127.0.0.1:<port>/wake`): for a name,
`push.khandaq.org` too, ATS refuses a certificate of the walk's CA even after the hook took it (-9802), and the system
sends nothing for 127.0.0.1 through a proxy, so a walk shows the way through the proxy by the relay's name and the
relay's side by its address (PARITY.md, Not tested). No exception of ATS is made for it, a Debug build's included: in
use the relay's own certificate passes, and the tunnel of a proxy carries TLS end to end.

The contract (14 December 2026): `OCTWakeRules` (objcTox, `OCTWakePlan.h`: the address, the body, the signature, the
answers, the slot) and `OCTWakePlan` (W1 to W9, in memory), the port of the reference; `OCTWakeService` (one per
profile, in `OCTSubmanagerChatsImpl`): the facts of each check (the newest text of ours not delivered in each chat with
one friend, read from those chats only, the friend's link, our node, Wait and call), W8, the requests of section 4 with
the preview of the newest text (PUSH_PREVIEWS.md), the answers of W7 and the lines of 5.9; a check when a text waits, a
friend's link changes, our node comes online and the app comes back to the screen (its timers do not run while it is
suspended, so a slot reached meanwhile goes then, the last one reached only). `OCTWakeAddressBook` keeps when each
address came and whether it is dead, in the profile's defaults (OCTProfileDefaults: the second space keeps its own).
Outside the plan, one wake each, with W7: a file that waits (as Android), a reaction and a group's message (their
previews). Wait and call wakes by the slots while it waits (`startWakingForCallInChat:`, `stopWakingForCallInChat:`) and
ends with the wait, with the chat screen and for a contact removed while it waited. The own device's wake (the app in
the background) keeps its loop, by the route. The words of a wait (the tray of waiting texts, the question before
calling someone offline, the waiting screen) say a signal goes when one can (`canWakeFriend:`: an address of the
contract, alive, within 180 days, and a network that is not held); the dossier says the contact's notifications as their
address is (`friendHasWakeAddress:`). `WakeVectorsTests` runs every vector (51 addresses, 4 requests, 16 answers, 31
schedules), `WakeServiceTests` the service and `WakeFactsTests` what a profile reads from its Realm.

R2 (section 2.1, 17 December 2026), the main space: `OCTPushRoutes`, `OCTRouteGiving` and `OCTRouteKeeper` (objcTox,
`OCTPushRoutes.h`) are the port of P1 to P6 of the reference, held to `routeAbility`, `addressChoice`, `giving` and
`routeKeeping` (`PushRoutesVectorsTests`). 190/04 goes first to each friend whose link comes up
(`OCTSubmanagerFriendsImpl`, `OCTFriendCameOnline`), whatever the push switch and the level, and is read before the
other packets 190 (`OCTTox`). Packet 181 carries what P4 gives (`OCTSendPushURLToFriend` and the broadcast of
`OCTSubmanagerChatsImpl`, which skips a friend whose 10 s run): the route address, with the contact's capability, to
a friend that wakes one, and the token address to one that does not once its 10 s passed, and to every friend once a
request for a route id failed. The route id is asked for with a challenge of the token (`KhandaqPush.routeChallenge`),
on a queue of its own and by the way of the profile's core (`KhandaqPushRoutes`), at a start and with each new token;
it is refreshed after 30 days and revoked at Off (`KhandaqPushManager.levelChanged`). Each friend's `wakesRoute` is
kept in the profile's defaults (`OCTProfileDefaults`); the route capability, the route id and when it was made, and a
hash of the token it names, in the Keychain, this device only, which no backup carries; neither the route capability
nor the route id is logged (`PushRoutesTests`).

R2 in the second space (I4, 17 December 2026): while neither its level nor the main space's is Off
(`OCTPushPreview.secondPushRegistered`, set as it opens and as its level changes), the second space registers push by
route ids only. `ownWakeToken` gives it the device's token for its route id and its contacts' capabilities; packet 181
carries its route address to a friend that wakes one and nothing to any other (P4). Its route capability, route id and
its contacts' capabilities are in its own sealed store (`OCTProfileDefaults`, `KhandaqPush.secretRead`), never in the
Keychain: the main space reads the Keychain, and a contact's key is in the name of each capability. Its level set to Off
revokes its route id and leaving Off asks again (`KhandaqPushRoutes.secondLevelChanged`); the main space at Off closes
it too (P6). The push extension is given nothing of the second space (P9): the lead's decision of 17 December 2026 takes
back I10's items ".2" (its `M`, the senders it allows, its level) in the Keychain group shared with the extension, which
would tell anyone who copies the device's data that a second space exists. Their reading in the extension stays, and
finds nothing; so a wake of the second space looks like the main space's generic one, as on Android.

P9 on iOS (SEC-05, 30 December 2026): the app is the second space's process, and what a push shows is its to decide only
while it is in front, in `willPresent`, which shows nothing of a push there (SOUNDS.md: the app rings itself as a
message comes over Tox). With the switch on and the second space open, `SpaceWake.front` places such a push by the whole
table (`WakePlacing`, the port of `place_wake`, held to `placing` in `WakeVectorsTests`): its preview opens under the
second space's `M`, from a sender it allows, or under no key of this process, and the main space counts as Off by its
push (`OCTPushPreview.ownPushOff`). A wake placed as the main space's posts that space's generic notification
(`SpaceWake.mainWake`): "Khandaq", "New message", with no tag, no category and no badge, the next one in its place; it
shows in front, stays when the second space closes and opens nothing in it, and rings by the main space's set and Busy,
which the extension keeps, in silence during a call and within the burst limit (`AlertAudioPlayer`). Any other wake
shows nothing of the push, as before: the second space's core runs in front and the push wakes it, so its message comes
over Tox and rings once, as Android's running core is only woken (`WakePush.decide`). Nothing the extension made of the
push shows, so a preview the main space's `M` opened stays out of the second space (`SpaceWakeTests`). In the
background, and in front while the app is not active, the extension places every wake as the main space's (I4); the main
space in front shows nothing of a push, as before.

## 10. Android

The contract (15 December 2026): `WakeAddress` (`org.khandaq.messenger`, A1 to A6) reads an address when packet 181
arrives (`HelperFriend.read_wake_address_packet`, A8: a refused one leaves the stored one) and whenever one is used;
`WakePlan` (W1 to W9, in memory, and W7's `meaningOf`), the port of the reference; `WakeService` (one for the app, on a
thread of its own): the facts of each check (per contact the newest text of ours without its receipt, read from the
profile's database, the friend's Tox link, our node, Wait and call), W8, the requests of section 4 through
`HelperFriend.send_wake_request` (the profile's proxy, nothing while the network is held) with the preview of the newest
text unless Wait and call began after it (PUSH_PREVIEWS.md, as iOS), and the answers of W7; a check when a text waits,
a friend's link or our node's changes, Tox starts (W9: the schedule starts again) and at the plan's next time.
`WakeAddressBook` keeps when each address came and whether it is dead, in one entry of the profile's database
(`wake_address_book`), which no backup carries, gone with the contact (removed or blocked); an address kept before
15.12.2026 counts from the first check after the update, as on iOS. Outside the plan, one wake each, with W7 and W8: a
file that waits (its row counts the wake as it goes, so the file pass, every 4 s, asks no second one), a call made, a
reaction and a group's message (their previews). Wait and call wakes by the slots while it waits
(`CallingWaitingActivity`: `startCall`, `stopCall`) and ends with the wait. The passes of the outbox wake nobody, and a
text's `sent_push`, the schedule per message of before, is not read: after an update from 0.2.111 a contact whose texts
still wait gets one wake for the last slot the newest reached, a second apart from the next contact's, two in flight
at most. The words of a wait (the tray of waiting texts, the dossier, the list's mark) say a signal goes when one can
(`HelperFriend.can_wake_address`: the push switch on, an address of the contract, alive, within 180 days).
`WakeVectorsTest` runs every vector (51 addresses, 4 requests, 16 answers, 31 schedules), `WakePlanTest` W8 and the wakes
outside the plan, `WakeServiceTest` the service (the update from 0.2.111 included) and `WakeFactsTest` what a profile
reads from its database.

R2 (section 2.1, 17 December 2026), the main space: `PushRoutes` is the port of P1 to P6 of the reference, held to
`routeAbility`, `addressChoice`, `giving` and `routeKeeping` (`PushRoutesVectorsTest`). 190/04 goes first to each
friend whose link comes up (`MainActivity`), whatever the push switch and the level, and is read before what limits
previews (`PushPreviewPeers`), below Android 9 too. Packet 181 carries what P4 gives
(`HelperFriend.send_pushurl_to_friend`): the route address, with the contact's capability, to a friend that wakes
one, and the token address to one that does not once its 10 s passed, and to every friend once a request for a
route id failed (P4). The route id is asked for with a challenge of
the token (`KhandaqPushCapability.challengeFor`), on a thread of its own and through the profile's proxy, at a start
and with each new token; it is refreshed after 30 days and revoked at Off (`PushOff`). What it keeps (each friend's
`wakesRoute`, the route capability, the route id and when it was made, a hash of the token it names) is in the
profile's database, which no backup carries; neither the route capability nor the route id is logged
(`PushRoutesTest`).

Delete profile and Erase everything (2 January 2027): each ends the process right after its first step, and the start
after it deletes the profile with its route capability, so the route id of the profile in use is revoked before the
process ends (`PushRoutes.Leaving`). The route capability and the way to the relay (the hold and the proxy) are read
while the profile's database is open, before Tox stops (`ProfileDetailsActivity.wipeProfile`) or the erase begins
(`AppLockHelper.eraseEverything`), and held in memory only. The revoke is one call, on a thread of its own, not the
keeper's, whose calls may wait for a challenge; the first screen is asked for and the process ends on the main thread
once the relay answered or 3 s passed, whichever is first, and once: a second Delete profile or Erase everything
meanwhile is dropped. Meanwhile the screen says "Delete profile" or "Erase everything". With no route capability, or the
network held, no revoke goes and the process ends at once, as before. A revoke needs no token (PUSH_RELAY.md
"Route ids"): once it went the route id wakes nothing, whether the deletion of the token went or not
(`PushRoutesLeavingTest`). Not handled: a revoke with no answer within 3 s, which may or may not have reached the relay
and is not tried again; an erase from the lock of a cold start, before the profile opened, which reads no route
capability; a route id the relay makes after the revoke for a request of the keeper that was under way; the route ids of
the profiles set aside, whose route capabilities are in databases that do not open, which Delete profile leaves and
Erase everything deletes with their profiles (`KeptProfiles.deleteAll`); and the route id of the second space. Each
route id left so stays on the relay, naming the token that the step deletes (`PushOff`).

R2 in the second space (A6, 17 December 2026): while neither its level nor the main space's is Off
(`PushRoutes.secondRegisters`), the second space registers push by route ids only. Firebase starts for it, and it holds
the device's token in memory (`HelperRelay.route_space_token`): never in its database, never sent to a relay of its own,
never in an address. It asks for a route id of its own with a route capability of its own and its contacts'
capabilities with the same challenge, which the FCM service now hands to the second space's request in place of
dropping it. Packet 181 carries its route address to a friend that wakes one and nothing to any other (P4). Its level
set to Off revokes its route id, and leaving Off asks for a new one (`PushRoutes.secondLevelChanged`); the main space at
Off closes it too (P6). A wake that comes while it runs is placed by P9 (`WakePlacing`): a preview its `M` opens shows
by its level, and any other wake by both levels, the main space's as the generic notification of the main space
(`SpaceNotifications.mainWake`), the second space's as a wake without a preview goes, on its neutral channel
(`WakePush.secondWake`), or nothing. The main space's process places as if there were no second space (P9).
