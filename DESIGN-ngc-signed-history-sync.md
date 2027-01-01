# Design — authenticated authorship for NGC history sync

**Status:** частично реализовано; точное состояние в §0 ниже и в разделах «Revised» ниже. Таблица §0 дана на 13 авг.: с тех пор оба телефона объявляют ключ (`02 50`) и шлют подписанную копию `02 02` своих строк, когда отдают историю (перед `0x01`); чужие строки уходят без подписи, десктоп `0x02` не шлёт и не разбирает. (Изначально документ был чистым предложением; строка «nothing here is implemented» устарела и вводила в заблуждение.) Sections 11 to 13 (22 Dec 2026) are a contract: another member's row with its author's signature, a group's file in the history, and what a row nobody confirmed says. Android builds section 11 (PARITY.md GRP-27), rules 1 to 7 and 11 of section 12 (GRP-28; rules 4 and 5 in the long catch-up of NETWORK.md C6 too, from 23 Dec 2026, and rules 4, 5 and 7 in the long catch-up of a private group, NETWORK.md rule 74, from 28 Dec 2026) and section 13 (GRP-29). iOS builds section 11, rules 1 to 7 and 11 of section 12 (rules 6 and 7 from 24 Dec 2026, and rules 4, 5 and 7 in the long catch-up of a private group from 28 Dec 2026), and section 13 in part. The desktop builds none of them. PARITY.md says how far each goes.
**Closes:** external audit #2, finding 1 (the half that needs a protocol version).
**Author:** written 11 Aug 2026 as the follow-up promised in `SECURITY-REVIEW2-RESPONSE.md`. Lives at the repo root, not under `docs/`, because `docs/**` is gitignored here.

---

## 0. Состояние на 13 авг 2026 — что готово и что каждому оставшемуся шагу нужно

| Компонент | десктоп | Android | iOS | чем проверено |
|---|---|---|---|---|
| pre-image (§4.3) | ✅ | ✅ | ✅ | 8 замороженных векторов, одинаковые байты у всех трёх + Python-эталон |
| проверка подписи | ✅ | ✅ **проверено на устройстве** | ✅ | libsodium; на Android JNI прогнан на эмуляторе arm64 — 8 инструментальных тестов |
| разбор `0x02` (§4.2–4.3) | ✅ | ✅ | ✅ | одни и те же 14 граничных случаев на каждой платформе |
| сборка `0x02` | не нужна | ✅ | ✅ | round-trip + **побайтовая сверка Android↔iOS** |
| пометка «не подтверждён» (§4.5) | — | ✅ в продукте | — | тесты + device QA (ложных меток нет) |
| version-gate (§5) | ✅ | ✅ | ✅ | подтверждён чтением всех трёх парсеров |
| генерация и хранение HSK | — не нужно | ✅ **проверено на устройстве** | ❌ | `NgcHskStore`: g_opts, без миграции схемы; 9 юнит + **4 инструментальных против живого профиля** |
| объявление ключа (эмиссия) | — | ❌ | ❌ | — |
| эмиссия подписанной истории | — | ✅ | ✅ | round-trip + побайтовая сверка Android↔iOS |
| **анти-даунгрейд (K-01)** | n/a — только файлы | ✅ | ✅ | 12 JUnit + та же таблица против ObjC-исходника |

Тестов: **102 JVM + 12 инструментальных (Android)**, **25 QtTest (десктоп)**, harness'ы на iOS. Ни одна из новых веток не вызывается: версию `0x02` не шлёт ни один отгруженный клиент, и все три отгруженных парсера её отбрасывают, поэтому радиус поражения всего сделанного — нулевой.

**Что нужно каждому оставшемуся шагу — и это не «время», а конкретные внешние вещи:**

1. ~~**Прогон `android-native-so.yml`**~~ — **СДЕЛАНО 15 авг** (run `31890361557`, зелёный). Все три символа (`khandaq_ed25519_verify`, `khandaq_ed25519_keypair`, `khandaq_ed25519_sign`) присутствуют во всех 4 ABI. Первый прогон в тот день отменён намеренно: он собрал бы только `verify` и оставил бы п.2 заблокированным, а это часы, а не перекомпиляция.

   Проверено **на устройстве**, а не по наличию символа: `NgcHistSigNativeTest`, 8 инструментальных тестов на эмуляторе arm64 — символы резолвятся из Java, sign↔verify сходятся, подпись детерминирована, преимидж хешируется в замороженный вектор `ascii-basic` (то есть Android подписывает те же байты, что десктоп и iOS), все некорректные входы падают закрыто.

   **`.so` в git не лежит** (gitignored): артефакт из этого прогона надо положить в `app/nativelibs`, раскладывая `armeabi` → `armeabi-v7a`. Переименование корректно, а не деградация — `deps.sh:388` собирает этот ABI с `--arch=arm --cpu=armv7-a`, каталог просто назван неудачно.
2. **Генерация и хранение HSK.** **Android сделан** (`NgcHskStore`, `8540299b`): ключ лежит в существующих строках `g_opts` — новая таблица потребовала бы миграции схемы orma/SQLCipher, а миграции здесь уже уничтожали профили (#244). Привязан к публичному ключу Tox (не к Tox ID: nospam меняется без смены личности), строка-владелец пишется последней и служит отметкой фиксации, рассогласование пары ловится сверкой публичного ключа с хвостом секретного, результат перечитывается — `set_g_opts` глушит свои ошибки. **Проверено на устройстве** (`NgcHskStoreDeviceTest`, 4 теста против живого профиля на эмуляторе): ключ генерируется один раз и перечитывается побайтово, перечитанный ключ по-прежнему подписывает и проверяется (то есть hex-круг через SQLCipher байты не портит), смена личности заменяет ключ, без личности ничего не выпускается. На iOS libsodium доступен, но хранение — это схема Realm, то есть миграция; в этом проекте миграции уже ломали профили, так что делать её надо отдельным заходом с device QA.
3. **Эмиссия** (объявление + подписанная история). Первый шаг, меняющий исходящий трафик. Раньше проверить было нечем: NGC-пир между двумя телефонами поднимался ненадёжно и лечился только перезапуском приложения (QA 11 авг). **Причина найдена и устранена 15 авг** (#246, `f0bbd9c5`): группа доходила до CONNECTED и теряла пиров в одну сторону, а `kickstart_group_connection` переподключался только при `conn == ERROR`, поэтому эскалация каждые 180 с уходила в холостую ветку. Добавлен второй, узкий проход (`NgcStuckGroupPolicy`), куда CONNECTING попасть не может. **Осталось подтвердить на двух телефонах** — состояние надо выдержать ≥5 мин, поэтому QA небыстрое; до этого подтверждения считать блокер снятым нельзя. Писать эмиссию, которую нельзя ни включить, ни проверить, — значит отгружать непроверенный код в мессенджер.
4. **Переходный период** (§8 шаги 5–6) — по релизу каждый, после того как выкатятся подписывающие клиенты.

---

## 1. The defect, stated precisely

A history-sync packet carries the *alleged original author* as 32 raw bytes that nobody signed.

Wire layout today (`0x02` = text history, `0x03` = file history), from
`HelperGroup.handle_incoming_sync_group_message`:

| offset | size | field |
|---|---|---|
| 0 | 6 | magic `66 77 88 11 34 35` |
| 6 | 1 | version, always `0x01` |
| 7 | 1 | pkt id (`0x02`) |
| 8 | 4 | message id |
| 12 | 32 | **alleged original author pubkey** |
| 44 | 4 | timestamp (low 4 bytes of an 8-byte BE value) |
| 48 | 25 | alleged author display name |
| 73 | … | UTF-8 text |

The transport authenticates the **syncing** peer — `tox_group_peer_get_public_key__wrapper(group_number, peer_id)`, which we already read — but offsets 12 and 48 are attacker-chosen. Any group member can therefore manufacture a message that displays as another member's, with a chosen timestamp inside the sync window.

**What is already mitigated** (shipped): unauthenticated sync packets cannot write the persistent peer table; synced rows are never re-served, so a forgery cannot launder through an honest client; packets claiming to originate from us are rejected; private member-to-member messages are not served through history sync at all; and per-group row/byte/notification budgets bound the flooding half of the finding.

**What is not**: the attribution itself.

---

## 2. Why the obvious fix does not exist

The instinct is "sign it with the Tox identity key". That key is **Curve25519**, an encryption key. `crypto_sign` needs **Ed25519**. libsodium converts Ed25519 → Curve25519 and deliberately not the reverse, so there is no way to produce a signature that verifies against a peer's Tox public key.

Deriving a fresh Ed25519 key from the Tox secret is easy; **publishing it credibly is the hard part**. Announcing "my signing key is X" inside an unsigned packet is circular — that announcement is exactly as forgeable as the field we are trying to protect.

## 3. The idea that breaks the circle

**toxcore already authenticates the sender of a live group packet.** Only *relayed* history is unauthenticated. So the live channel is a trustworthy carrier for a key announcement, and history verified against a key learned that way inherits that trust.

---

## 4. Design

### 4.1 History-signing key (HSK)

Each profile holds an Ed25519 keypair, generated once and stored in the encrypted profile database beside the other secrets. It is *not* derived from the Tox secret key — deriving it buys nothing (the binding comes from the announcement, not the derivation) and would couple two key lifetimes for no reason. It is regenerated when the Tox identity changes.

### 4.2 Announcement — new packet `version=0x02, pktid=0x50`

```
magic(6) | 0x02 | 0x50 | hsk_pub(32) | valid_from_ts(8, BE) | sig(64)
```

`sig` is over `"KQ-HSK-ANNOUNCE-1" || tox_pubkey(32) || hsk_pub(32) || valid_from_ts(8)`, made with the announced key itself. The self-signature proves possession; the **binding to the Tox identity comes from the authenticated transport**, not from the signature.

Sent on joining a group, on key change, and periodically (a peer that joins later must be able to learn it — see §6, open question 1).

Receivers store `(group_id, tox_pubkey, hsk_pub, first_seen_ts, last_seen_ts)`. **First announcement wins**: a later announcement with a different `hsk_pub` for the same `tox_pubkey` is recorded but does not replace the first one automatically, because silently accepting a replacement re-opens the impersonation door for anyone who can get a packet in first after a peer goes offline. Replacement requires the peer to be currently connected *and* the old key to be absent for longer than a grace period.

### 4.3 Signed history — new packets `version=0x02, pktid=0x02 / 0x03`

Identical layout to today's, plus a 64-byte signature appended after the text, with the text length made explicit so the signature cannot be confused with content:

```
magic(6) | 0x02 | 0x02 | msg_id(4) | author_pub(32) | ts(8, BE) | name(25) | text_len(4, BE) | text | sig(64)
```

Two changes beyond the signature, both worth making while the version is being bumped: the timestamp becomes the **full 8 bytes** (today only the low 4 are transmitted — a latent 2038-class truncation), and the text is explicitly length-prefixed.

`sig` is over:

```
"KQ-HISTSYNC-1" || group_id(32) || author_pub(32) || msg_id(4) || ts(8) || sha256(text)(32)
```

All fields fixed-width, domain-separated by the prefix, so no two distinct messages share a signed pre-image.

### 4.4 Verification on receive

1. Unknown version → ignored by every shipped client (see §5). Unknown `hsk_pub` for the claimed author → store the row **unverified**, never notify.
2. Signature fails → drop the packet. Not "store unverified" — a *present but wrong* signature is an attack, not an old client.
3. Signature verifies → store as **verified**, normal handling.

### 4.5 Transition and display

A new `GroupMessage.author_verified` column: `VERIFIED`, `UNVERIFIED_LEGACY` (no signature, sender predates the rollout), `UNVERIFIED_NO_KEY` (signed variant but we never learned the author's key).

Anything not `VERIFIED` renders with a marker on the bubble and is excluded from notification. Old Tox conference bubbles already carry an orange/green synced-vs-direct dot (`ConferenceMessageListHolder_text_incoming_not_read`), so there is precedent for the affordance; the NGC group holder has no such indicator today and needs one.

**Note:** adding this marker to NGC bubbles is useful on its own and does not need the protocol change. It is the one piece of this document that could ship first — and it has: see §8 step 2. What is shipped is the `UNVERIFIED_LEGACY` case only, since without signatures every synced row is that. `VERIFIED` / `UNVERIFIED_NO_KEY` arrive with the protocol.

---

## 5. Backward compatibility — verified on all three platforms

This was step 1 of §8 and it is **done**. Every shipped parser gates on the version byte and drops anything it does not recognise:

| platform | check | file |
|---|---|---|
| Android | every branch requires `data[6] == 0x1`; unknown version falls to the `else` and is ignored | `MainActivity.android_tox_callback_group_custom_packet_cb_method` |
| iOS — history sync | `if (bytes[6] != kOCTNgcHistLayer) return;`, `kOCTNgcHistLayer = 0x01` | `OCTNgcGroupHistSync.m:143` |
| iOS — edit/delete/reaction | `b[6] != 0x01 → return NO` | `OCTSubmanagerGroupsImpl.m:2534, 2708` |
| desktop | `data[6] != NGC_VERSION → return`, `NGC_VERSION = 0x01`; since 0.2.63 the text `0x02` is taken only with `data[6] == 0x01` (`Air::isSyncTextPacket`), so `02 02` still meets the first check and is dropped | `core/core.cpp:3228`, `model/air/airhistorysync.cpp:69` |

So a shipped client receiving `version=0x02` does nothing at all — no mis-parse, no crash, no half-message. The version byte is a usable upgrade lever, and the design can rely on it.

### 5.1 Packet-id registry (so the next feature does not collide)

Ids observed in use today, under `version=0x01`:

| id | meaning |
|---|---|
| `0x01` | history-sync request |
| `0x02` | history-sync text |
| `0x03` | history-sync file |
| `0x11` | group file, single-packet; the u32 at offset 40 is `created`, the time it was sent (docs/LARGE-FILES.md section 12) |
| `0x12` | chunked file BEGIN; `created` at offset 40, the same |
| `0x13` | chunked file CHUNK |
| `0x14` | chunked file REQUEST |
| `0x15` | chunked file STOP: a member that gets a group file says to a member that sends it, to it alone, that it stopped the file; nothing after the msg_id, 40 bytes; in the version of the file, so `02 15` for a file over 200 MiB (docs/LARGE-FILES.md sections 3 and 5) |
| `0x21` | live audio |
| `0x31` | live video |
| `0x41` / `0x42` / `0x43` | message edit / delete / reaction |
| `0x44` | a member's notice that it leaves the group for good, to the whole group right before it leaves or deletes it and never when the app closes; nothing after the id (docs/MEMBERS.md; GroupPeerKeys on Android, `kOCTGroupLeaveNotice` on iOS, airgroupleave.h on the desktop) |
| `0x45` | the reply a file was sent as: anchor `02`, the file's id (the msg_id of its `0x11` or `0x12`), its time and the header of the reply, after the file to the group or privately to the member its BEGIN went to (HelperFileReply on Android, OCTFileReplyPacket on iOS, core.cpp on the desktop) |
| `0x61` / `0x62` / `0x63` | private: a member's offer to become a contact, its accept, and the silent offer to a contact who joined by our invitation, which the desktop does not send and drops (DESIGN-group-contacts-private-mentions.md section 1, docs/DESIGN-group-member-proof.md section 13) |
| `0x72` | whether a member shows that they are online, one byte of flags (docs/DESIGN-online-badge.md, sections 6 and 12.2) |

`0x50` is free, which is why §4.2 uses it. **Anything new must be added to this table in the same commit that introduces it** — the ids are spread across three codebases and there is no other place they are written down.

Under `version=0x02`: `0x02` and `0x03` signed history (§4.3), `0x21` live video v2, `0x50` the announcement (§4.2),
`0x51` the author's live signature of a text (§11), `0x52` the author's live signature of a file, `0x53` the
record of a file in the history and `0x54` the request for a file to a member that holds it (§12),
and `0x12`, `0x13`, `0x14` reserved for the v2 offer of a group file over 200 MiB and `0x15` for its STOP
(docs/LARGE-FILES.md, section 3).
`0x60` to `0x66` are the history for new members (docs/DESIGN-history-new-members.md, section 4): request,
answer, preview, voice note, voice part, end, and the founder's setting. `0x68` is the end of a message under its author's
auto-delete timer (docs/AUTO-DELETE.md, section 4). `0x69` is the time a text of the group that waited on its author's
device was written (docs/MESSAGE-TIME-AND-EDITS.md, section 2.5). `0x6A`, `0x6B` and `0x6C` are the photo of a group
(docs/GROUP-PHOTO.md, section 4): its state, the ask for its JPEG, and the JPEG. `0x6D` is whether a group's member
list is hidden from its ordinary members (docs/GROUP-HIDDEN-LIST.md, section 3). `0x6E` is the map of a long text of
a group (docs/LONG-TEXTS.md, section 7.3): on the group its author's, right before its parts, and on the private
path of the history the same with its author's key and the ids of its parts (section 7.5). `0x6F` and `0x70`
are the moderation of a group (docs/GROUP-MODERATION.md, section 4): its entries, and a manager's state and a
member's ask. `0x71` is the topics of a group (docs/DESIGN-group-topics.md, section 12.6): a manager's state, a
member's ask, and a topic. Under version 1 it stays unused and nothing else takes it, while `0x72` is taken there.

That makes the rollout safe in both directions:

- **New → old:** the old client ignores the signed packet. It loses that history item, exactly as if the syncing peer had not sent it. Nothing is corrupted.
- **Old → new:** the new client receives `version=0x01`, marks the row `UNVERIFIED_LEGACY`, and displays it with the marker.

Dual-emitting `0x01` and `0x02` for the same message would keep old clients fed, but it also lets an attacker drop the signed copy and keep the unsigned one — the classic downgrade. **Recommendation: do not dual-emit.** Signed clients emit only `0x02`; old clients simply receive less history during the transition, and the transition ends when the fleet has turned over.

---

## 6. Decisions (answered by the owner, 11 Aug 2026)

1. **Late joiners — DECIDED: periodic re-announce, plus on join.** No new packet type; the announcement (§4.2) is simply re-sent on a long timer and whenever we join a group. Cost is a little bandwidth in large groups, which is the cheapest of the three options and the only one that needs no new attack surface. Implementation note: the timer must be jittered per client, or every member of a large group re-announces in lockstep.
2. **Key rotation / reinstall — DECIDED: immediate replacement, but only while the peer is connected in the group.** The binding argument is the same one that makes the whole scheme work: a live packet is authenticated by the transport, so a currently-connected peer announcing a new key has already proved it is that Tox identity. An announcement from a peer NOT currently in the group's peer list does not replace anything. Every replacement is logged. This keeps reinstall from degrading the UX while giving an attacker no window in which the real owner is absent.
3. **Quarantine display before the protocol — DONE.** Shipped ahead of the protocol; see §8 step 2.
4. **Platform order — DECIDED: desktop first.** It is a history-sync **consumer only** — it never serves history: no `0x02`/`0x03` out and no answer to a `0x01` (`core/core.cpp`, the NGC comment above `NGC_VERSION`). Since 0.2.63 it does send the request: `0x01` to a member of a public group a moment after they join or after we do, at most once in 20 s per member (`Core::requestGroupHistory`, `Air::HistoryRequestPace`), and it shows the version-1 texts that come (`Air::readSyncText`). Serving nothing, it still needs verification but not signing: the smallest change, and it proves the verification path before either mobile client starts emitting signatures. Then Android, then iOS. The version gate is settled for all three (§5).

---

## 7. What this does not fix

A group member can still forge history **as themselves** with a false timestamp, and can still withhold history. Neither is impersonation, and neither is in scope for this finding.

## 8. Rough sequencing

1. ~~Confirm the version gate on iOS and desktop parsers (§5).~~ **Done — all three gate on the version byte and ignore unknown values.**
2. ~~Unverified-display marker on NGC bubbles (§4.5).~~ **Shipped for incoming text rows** (`GroupMessageListHolder_text_incoming_not_read.mark_unverified_sender`): a `was_synced` row now gets the orange marker in the status slot plus a localised content description. Regression-checked on device (no crash, no marker on non-synced rows); the positive case is not yet seen on screen because it needs a synced row, which needs a second peer.
3. HSK generation + storage + announcement, all three platforms, with verification disabled.
4. Emit signed history, still accepting `0x01`. **Половина шага 4 сделана (13 авг 2026): сборщики пакетов есть и покрыты round-trip тестами против парсеров** (`NgcHistSigParser.buildAnnouncement` / `buildSignedText`). Сборка — это не отправка: проводка в реальный emit меняет исходящий трафик и намеренно не сделана. Сборщик отвергает ровно то, что отверг бы парсер (включая тело выше потолка 37000), чтобы клиент не мог выпустить пакет, который его же пиры обязаны отбросить. **Мутация «писать длину little-endian» красит 3 round-trip теста** — это и есть защита от расхождения сборщика и разборщика, которое иначе всплыло бы только в поле, между двумя клиентами.

**Прогресс по шагу 3 (десктоп, 13 авг 2026):** проверочная сторона реализована и сверена с эталоном — `src/core/ngchistsig.{h,cpp}` (построение обоих pre-image + `verifySignature` поверх libsodium `crypto_sign_verify_detached`), тест `test/core/ngchistsig_test.cpp`, зарегистрирован как `auto_test(core ngchistsig)`. **16/16 зелёные, включая все 8 замороженных векторов** — то есть C++ строит те же байты, что и `ngc_histsync_vectors.py`. Подписывания здесь нет намеренно: десктоп — только потребитель истории. Проверено мутацией: замена big-endian на little-endian в `appendBigEndian64` красит 5 векторов.

**Прогресс по шагу 3 (Android, 13 авг 2026):** тот же pre-image построен на Java — `NgcHistSig.java` + `NgcHistSigTest` (12 тестов), **все 8 векторов совпали**, то есть Android, десктоп и эталон дают одинаковые байты. Подписи/проверки здесь пока нет намеренно: `java.security.Signature` даёт Ed25519 только с API 33, а minSdk 21 — значит проверка пойдёт через нативный JNI (libsodium) отдельным шагом. Класс пока никем не вызывается. **Java-специфика, вынесенная в тесты:** метод принимает уже закодированный UTF-8 `byte[]`, а не `String` — строки в Java UTF-16, и это самое вероятное место расхождения; максимальный u64 приходит как `-1L`, поэтому сдвиг логический (`>>>`), а не арифметический.

**Прогресс по шагу 3 (iOS, 13 авг 2026):** `OCTNgcHistSig.{h,m}` в objcTox рядом с `OCTNgcGroupHistSync.m`, SHA-256 через CommonCrypto (тот же `CC_SHA256`, что уже используется для HMAC пуша), без зависимостей от остального пода. Функция принимает `NSData` с уже закодированным UTF-8, а не `NSString` — `NSString` внутри UTF-16, и это самое вероятное расхождение iOS. **Все 8 векторов совпали**, проверено отдельным clang-harness'ом; мутация big-endian → little-endian красит 5 из 8. Подписи/проверки пока нет: `crypto_sign` приходит через под toxcore, это следующий шаг. Класс пока никем не вызывается, podspec подхватывает его автоматически (`Classes/**/*.{m,h}`).

**Разбор пакетов версии `0x02`: Android и десктоп готовы** — `NgcHistSigParser` (Java, 20 тестов, включая round-trip против сборщиков) и `NgcHistSig::parseAnnouncement`/`parseSignedText` (C++, те же границы, 25 тестов в `test_ngchistsig`). Границы одинаковые в обоих: точная длина у объявления, беззнаковое чтение длины текста, потолок 37000 (тот же, что у неподписанного пути), и требование, чтобы подпись шла ровно за телом без запаса. **iOS тоже готов** — `OCTNgcHistSigParseAnnouncement`/`ParseSignedText` с теми же границами, проверены отдельным harness'ом на тех же 14 случаях. **Разбор пакетов версии `0x02` реализован и покрыт тестами на всех трёх платформах.**

**Сборка пакетов: Android и iOS, и они дают БАЙТ-В-БАЙТ одинаковый результат.** Hex, который выдаёт iOS-сборщик на фиксированных входах, закреплён тестами в Android-наборе (`announcementBytesMatchTheIosBuilder`, `signedTextBytesMatchTheIosBuilder`). Это то, что не даёт двум сборщикам разъехаться: изменение раскладки на одной платформе и не на другой даёт пакеты, которые вторая сторона отвергает, и всплывает это только в поле, между двумя пользователями. Десктопу сборщик не нужен — он только потребитель истории.

**Итог шага 3 по pre-image: Android, iOS, десктоп и Python-эталон дают одинаковые байты на всех восьми векторах.** **Проверка подписи: десктоп и iOS готовы, Android — нет, и причина конкретная.**

- Десктоп: `crypto_sign_verify_detached` через уже линкуемый libsodium.
- iOS: то же самое — `objcTox → toxcore → libsodium`, `#import <sodium.h>` резолвится в реальной сборке пода (проверено `xcodebuild`), логика проверена harness'ом: настоящая подпись проходит, подделанное сообщение и чужой подписант — нет, всё некорректное падает закрыто.
- **Android — блокер, требующий решения:** Ed25519 там нет ни в одной форме. `java.security.Signature` даёт его только с **API 33**, а приложение шипится с **minSdk 21**; в зависимостях нет ни BouncyCastle, ни Tink, ни lazysodium; нативный JNI `crypto_sign` не экспортирует. Варианты: (а) добавить JNI-обёртку над libsodium, который toxcore и так линкует, — но `.so` собирается CI из свежего клона upstream, значит нужен патч-скрипт в `deps.sh` и прогон `android-native-so.yml`; (б) добавить Java-зависимость с Ed25519 — но это новый supply-chain вход, который придётся пинить в `witness.gradle` (то самое, что чинилось по находке #2). **Вариант (а) предпочтительнее: libsodium уже в бинарнике, новых зависимостей нет.**

**СДЕЛАНО (13 авг 2026), и оказалось проще ожидаемого.** Патч-скрипт не понадобился: JNI-исходник лежит **в нашем же репозитории** — `khandaq-android-trifa/jni-c-toxcore/jni-c-toxcore.c`, `deps.sh:554` просто копирует его в сборку (`cp -av /root/work/jni-c-toxcore`). И `sodium.h` там уже подключён (строка 65), то есть `crypto_sign_verify_detached` был доступен всё это время — не хватало только моста в Java.

Добавлено: `Java_..._MainActivity_khandaq_1ed25519_1verify` в JNI + `public static native int khandaq_ed25519_verify(...)` в `MainActivity`. Ничего больше: ни работы с ключами, ни разбора пакетов, ни подписывания. Длины проверяются через `GetArrayLength` **до** обращения к буферам — `messageLength` приходит из Java и не может описывать чужой массив; освобождение через `JNI_ABORT`, потому что ничего не менялось.

**R8 проверен:** в `proguard-rules.pro:21` уже стоит `-keepclasseswithmembernames … native <methods>`, значит имя нативного метода не переименуется и `UnsatisfiedLinkError` только-в-релизе не будет.

**Осталось по Android ровно одно и оно требует CI:** новая функция появится в `libjni-c-toxcore.so` только после прогона `android-native-so.yml` (4 ABI). До этого вызов дал бы `UnsatisfiedLinkError` — поэтому её пока никто не вызывает.
5. Flip display: unsigned → `UNVERIFIED_LEGACY` marker.
6. When the fleet has turned over, stop accepting `0x01` history entirely.

Steps 3–6 are a release each. This is not a one-batch change, which is why it was not attempted as one.

---

## 10. Шаг 6, но по авторам, а не флаг-дэем (внешний аудит 21 авг 2026, K-01)

**Сделано.** Аудит нашёл ровно то, что §8 шаг 6 откладывал: пока неподписанная форма принимается
безусловно, атакующему достаточно **не отправлять** подписанную. Приём `0x02` рядом с `0x01` — это не
защита, а выбор атакующего.

Правило вместо флаг-дэя: **как только ключ автора выучен из живого, аутентифицированного транспортом
объявления в этой группе, неподписанная запись, заявляющая этого автора, отвергается.** Не «метится
как непроверенная» — отвергается. Это строго лучше флаг-дэя из шага 6: включается по каждому автору
отдельно, по мере того как он обновляется, а не одномоментно для всего парка.

`NgcHistoryDowngradePolicy` (Java) и `OCTNgcHistoryDowngradePolicy` (ObjC) — одна и та же чистая
функция дважды; `scripts/check-ios-downgrade-policy.py` компилирует тело ObjC как C и прогоняет ту же
таблицу истинности, что и JUnit, потому что «выглядит одинаково» — не доказательство, особенно когда
у одной стороны знаковый `long`, а у другой `uint64_t`.

**§5 пришлось развернуть, и это надо сказать прямо.** Документ рекомендовал не слать обе версии;
реализация всё равно шлёт обе — осознанно, чтобы не ломать историю у отгруженных клиентов. Новое
правило возвращает часть того, от чего дуал-эмит защищал: **порядок отправки перевёрнут — подписанная
копия идёт ПЕРВОЙ.** Иначе вердикт приходит на несколько миллисекунд позже неподписанного двойника
(померено на устройстве), и получатель отверг бы каждое честно подписанное сообщение в группе.

**Цена, которую нужно знать до релиза.** Ретранслятор не может изготовить чужую подпись. Значит, как
только ключ автора A известен в группе, история A доходит только напрямую от A: новичок, зашедший
пока A офлайн, историю A не получит. Это неизбежно следует из формулировки «отвергать неподписанную
историю, заявляющую этого автора», и §5 уже принимал потерю такой же формы, рекомендуя против
дуал-эмита. Единственная настройка — `KEY_STALE_MS`.

**Revised 29 Nov 2026 (inbox #65): texts no longer pay that price.** It was the common case, not an edge
case: only an author signs its own rows, so every copy another member relays is unsigned, and the gate
dropped it for every author whose key the device had seen in the last day. A member who had been away
saw replies quoting messages that never reached them. Since iOS #342 (`5783ce97`) and its Android port
for 0.2.91 (`NgcHistoryDowngradePolicy.isUnproved`, `HelperGroup.handle_incoming_sync_group_message`),
the phones keep such a relayed text the way a relayed `0x03` file row has been kept since the internal
audit of 22 Aug 2026: stored once and named by nobody (KQ-03: the chat shows "Author not confirmed", and
a reply to it or a forward of it names nobody too). What the drop protected is still withheld: no
delivery receipt, no sync confirmation, no notification, and on Android no input to the sequence-gap
detector. The dedup, the private-twin check and the per-group sync budget apply to it as to any row. The
author's own copy later proves the row, which takes the name without a second row: the signed copy on
both phones, and on Android also the author's unsigned copy handed over by the author's own peer (the
transport authenticated it). Android matches that proof by author, message id and exact text, not by
time, since a relayed row carries the time the relaying member received it. Android knows which peer
relayed a record, so an author relaying their own unsigned row keeps their name there; iOS does not
store the relaying peer and withholds the name in that case as well. Unchanged: the toxproxy relay
channel on Android (`friend_sync_message_v2_cb`) still refuses such rows.

**Revised 30 Nov 2026 (inbox #72): the receipt of a text on Android.** A delivery receipt tells the
author that a text landed, so Android sends one only for a row that names its author. The history's
copy gets it when it is stored now under the author's name (`GroupTextReceipts.forHistoryCopy`):
relayed by the author, covered by a signature, or of an author who never announced a key. Before, a
row named by nobody because the author's key went stale (`ACCEPT_KEY_STALE` relayed by another member,
KQ-03) got one too, and so did a copy that stored nothing (kept already under another key, deleted
here, a private twin, past the budget), each sent to whatever member the packet named. The author's
live copy gets it as any live text does, also when the history brought the row first
(`HelperGroup.confirm_live_copy_of_kept_text`): the live dedup returned before the receipt, so a member
who relayed a text before it came live took away the receipt of that live text. It goes once in a run
for each group, sender and message id (`GroupTextReceipts.forLiveCopy`, a bounded ledger), not each
time NGC hands the live copy over again, and nothing is stored or notified again. A proof that
does not come live, the author's signed copy or the author's own copy of a row already kept, names the
row and sends nothing, as on iOS (a signed copy records a verdict, the dedup a sync confirmation); the
live copy brings the receipt, and since task #53 it names such a row too (below, "Android too").
Unchanged: iOS sends a receipt for every live copy it gets. Since 30 Nov
2026 iOS sends none for an `ACCEPT_KEY_STALE` row another member relays either, neither to the author
nor as the dedup's sync confirmation (`OCTNgcGroupHistSync`); the author's own relayed copy keeps both.

**Revised 29 Nov 2026 (inbox #72): the desktop follows.** It verifies no signature and keeps no key
directory, so it cannot tell a legacy author from one who signs: every text another member relays
(`0x02` v1, `Core::handleSyncedGroupText`) is unproved until the author's own copy comes. That copy is
the author relaying the text themselves (toxcore names the peer a packet came from:
`Air::relayProvesAuthor`, as Android's `syncerIsAuthor`), or the author's live message with the same
message id and exact text (`Core::handleGroupText`), never matched by time. This is stricter than the
phones for an author who never announced a key: the phones name those rows (`ACCEPT_LEGACY`), the
desktop waits for the author's copy. An unproved row shows "Author not confirmed" in ink-2 in place of
the name, with no tone and no member menu, in a run of its own (`unattributed:` + key, as iOS
`runAuthor`); the chat list reads "Author not confirmed: …"; a reply to it carries "Unknown" in its head,
and the author's key only to find the quoted message. The desktop has no forward. The author's copy
names the row in place, with no second row, no unread count and no sound: in the run it comes,
`Air::SyncedTextLedger` (group, author, id, SHA-256 of the text) turns what Core used to drop as seen
into `Core::groupSyncedTextProved`; after a restart the history's dedup does it
(`ChatHistory::onMessageSynced`, `authorProved`). The state survives a restart with no schema change:
an unproved row keeps `"K01U"` and its 4-byte group message id in `text_messages.msgv3_id`, which is NULL
for every other group text and holds only 32-byte ids of texts between two people; the proof sets it
back to NULL (`History::confirmGroupTextAuthor`). Since 30 Nov 2026 no delivery receipt
goes for such a row, as on the phones (`GroupMessageDispatcher::onSyncedMessageReceived`),
and a notification never does. The author's live copy that proves it gets the receipt of
any live text, as iOS confirms every live text; their relayed copy gets none, as neither
phone confirms a copy of a row it keeps (`GroupMessageDispatcher::onSyncedTextProved`).
Relayed files (`0x03`) are unchanged. Since 30 Nov 2026 (rule f) a relayed row stands at its time in
the transcript of a group, as on the phones, though its row id and its `ChatLogIdx` come after the
live rows that arrived since: `DisplayOrder` orders the entries by (time, index), found from the end
back only as far as the transcript draws, the newest time of the rows not loaded read in the history
(`History::getNewestTimeAmongFirst`, which loads none); `ChatLineStorage` stands the lines by the same
key, and day marks, runs of authors, "Unread messages", selection, search and quote jumps follow that
order; the view keeps what it shows when such a row comes above it, and the foot stays at the foot.
A row older than the rows not read yet waits until the transcript reaches back to its time. A chat
with one person keeps the order of arrival, and so does the export of a chat. Not done: the author's
copy does not give the row another time, so a proved row does not move.

**Revised 30 Nov 2026 (inbox #72, #65): the author's live copy proves a relayed text on iOS.** A text
another member relays for an author with a fresh key (`REJECT`) or a stale one (`ACCEPT_KEY_STALE`) is
kept named by nobody, and until now only the author's signed copy named it. The author's live text
does too now, as on the desktop: toxcore names the peer a live text came from, so its key is the
author's own and no claim of anybody's. A live text that the dedup takes for a copy of a row it has
(`#114` finds a row with its message id and words whoever relayed it) is checked against the history's
rows: one under the key of the peer that sent it, with its message id (never 0) and its exact words,
not its time, takes the author's name where it stands (`-[OCTSubmanagerGroupsImpl
proveRelayedGroupTextInChat:...]`). No second row, no unread count, no notification or sound; the chat
draws the group again as after a verdict (`kOCTNgcSignedHistoryVerdictStoredNotification`), and the
receipt stays the one every live text gets. A row under a key that was ours (`isOwnGroupKeyHex`)
still names nobody. The proof survives a restart in rows of its own in the profile's key-value table,
`kqhistlive_<group>|<message id>|<author>` holding the SHA-256 of the words (no time and no colon), not
in the verdict rows (`kqhistver_`). A verdict says that a signature by the author's announced key
covers the row, and two readers act on that beyond the name: the K-01 gate
(`downgradeDecisionForGroupNumber`), which lets a later unsigned copy of a verified row through with
both its receipts, and `isGroupMessageAuthorVerified` ("a signature proves it"), by which the report
of a message names the author of a relayed row. A live copy is a proof of transport, to this device
only: nobody can check it later, and iOS neither serves a relayed text on (F-6, round 4) nor signs
another member's row, so nothing it holds carries the proof further. Stored as a verdict, it would
have changed the receipts (every copy another member relays after it would record its sync
confirmation, which the gate withholds for a row no signature covers), and it would have answered
"signed" for such a row. So it has one reader,
`isGroupMessageAttributable`, asked after our keys, the signature and the policy; the report still
names the author of a relayed row on a signature alone. Relayed files (`0x03`) carry no signature: the
revision of 5 Dec 2026 below says how every client names them.

**Revised 30 Nov 2026 (inbox #88): the author's own relayed copy names the row on iOS too.** The row
keeps no record of the member who relayed it, so the sync stores the proof when the copy comes
(`OCTNgcGroupHistSync`, `syncerIsAuthor`: the member toxcore names as the sender of the packet is the
peer with the key the record claims, never 0). A text goes into the same `kqhistlive_` rows as the live
copy, through the same lookup (`proveRelayedGroupTextInChat`): the row under that key with this message
id (never 0) and these exact words, the one stored now or one another member relayed before. So it names
the row whatever the gate decided for it, a fresh key (`REJECT`, no signed copy beside it) or a stale
one, and it keeps the name when the gate asks again on a later draw with a key learned after the copy
came. A file has no words to bind the proof to, so only the copy that makes the row counts, as on
Android: `kqhistownfile_<group>|<file id hash>|<author>` holds the row's unique identifier, and a row
made again from another member's copy is another row. A copy another member relays names nobody, as
before; the receipts are unchanged.

**Revised 5 Dec 2026 (inbox #137): a relayed file names its author only when the author relayed it, on
every client.** A file record (`0x03`, and the preview `02 62` and the voice note `02 63`/`02 64` of a
serve to a new member, docs/DESIGN-history-new-members.md) has no signed form, so nothing but the
member toxcore names as the sender of the packet can stand for its author: when that member is the
author the record claims, the file is shown as theirs; when another member relayed it, it is shown under
"Author not confirmed", as a relayed text nothing proved, whatever key it carries. A relaying member
could otherwise put any file under the founder's name. Android stores such a row as
`TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED` (`handle_incoming_sync_group_file`, `store_new_member_file`:
`file_syncer_is_author`, `server_is_author`), iOS names it only through `kqhistownfile_` above
(`isGroupMessageAttributable`), and the desktop, which followed neither until now, decides it in Core
(`Air::relayProvesAuthor` against the member who sent the packet, or the server of the open serve) and
keeps it in the row: `K01U` in `file_hash` (`History::unconfirmedFileRecord`), as a relayed text keeps it
in `msgv3_id`. No later copy proves such a file on the desktop: a copy of a file id seen once is dropped.

**Android too (task #53, 30 Nov 2026).** The author's live copy names the row there on the same terms
(`GroupTextReceipts.liveCopyNamesRow`, `HelperGroup.name_kept_text_by_live_copy`). The row is the one
the live dedup found: by author within the minute, or by message id and words whoever relayed it
(#89, where the row first takes the live sender's key). It must be under the key toxcore names, with
its message id (never 0) and its exact words; the time is not compared. A key that was ours, now or
before (`OwnGroupKeys.isOwnKey`), is asked first and names nobody: the history keeps a text under one of
our earlier keys as nobody's when the ledger of what we sent does not cover it (inbox #74). No second
row, no unread count, no notification; the row is redrawn, and the receipt stays the one of the live
copy (`GroupTextReceipts.forLiveCopy`).

Android keeps the name in the row (`TRIFA_SYNC_TYPE_NGC_PEERS`, `attribute_synced_text_row`), as it has
since #65 for the author relaying the text and for a signature over it. Unlike iOS it needs no store of
its own, because only the display reads that field:
- **Receipts.** The receipt of a history copy goes only for a copy stored now as a named row
  (`GroupTextReceipts.forHistoryCopy`), and a later copy of a kept row is never stored
  (`find_group_message_by_msgid_and_text`). So the gate cannot change.
- **The report.** It names the author of a relayed row on a signature alone (`GroupReportMail.reportedAuthorKey`,
  `NgcSignedHistory.isAuthorVerified`).
- **Serving.** Android serves no row that came through the history (`NgcHistoryServePolicy`, F-6 round 5),
  so the name goes no further than this phone.

The author's own relayed copy names the row on Android as well, and on iOS since inbox #88.

**Что не задето.** Живые сообщения не идут через этот путь. Автор, никогда не объявлявший ключ,
не задет вообще (`ACCEPT_LEGACY`) — сегодня это подавляющее большинство. Переустановка обычно даёт
новый публичный ключ в группе, то есть другую строку каталога, то есть тоже `ACCEPT_LEGACY`; худший
случай для того же ключа ограничен `REPLACE_GRACE_MS` (24 ч), после чего каталог и так готов принять
замену.

**Закрыт и второй канал.** На Android история приходит ещё и через toxproxy-реле
(`MainActivity.friend_sync_message_v2_cb`), где автор — 64 символа из тела сообщения ДРУГА, без магии,
без версии и без какой-либо подписанной формы. Он обходил `handle_incoming_sync_group_message`
целиком, и калитка только на `0x01` оставила бы более дешёвый канал подделки открытым.

**§4.5, вторая половина.** «Всё, что не VERIFIED, исключается из уведомлений» не было реализовано:
синхронизированная строка поднимала heads-up с именем заявленного автора. Теперь уведомление
разрешено, только если подпись доказала авторство ИЛИ приславший пир и есть заявленный автор (тогда
атрибуцию аутентифицировал транспорт). Строка по-прежнему сохраняется и отображается с оранжевой
меткой. iOS уже не уведомлял по синхронизированным строкам вовсе; десктоп уведомлял — по файлам
(`0x03`), единственной синхронизированной форме, которую он разбирает, — и теперь тоже не уведомляет.

---

## 11. Another member's row with its author's signature (22 Dec 2026)

**Why.** An author signs only its own rows, and only when it serves them itself (section 10). Every copy that another
member relays is unsigned. A phone that knows the author's key therefore shows it as "Author not confirmed" until the
author's own copy comes. In a group whose members are mostly away when its rows are written, that is most of the
history, whoever relays it. The signature does not need its author to be online: any member can carry it, and no member
can make it. So the author sends its signature with the text, every member that gets the text keeps it, and a member that
serves the row sends it along. A phone checks it exactly as it checks the author's own signed copy.

1. **The live signature, `02 51`**, 84 bytes:

   ```
   magic(6) 66 77 88 11 34 35 | 02 | 51 | msg_id(4) | ts(8, big-endian) | sig(64)
   ```

   A client that signs its history sends `02 51` to the group as a lossless custom packet right after each text it
   sends there (each NGC message of the text). A private message to one member gets none. The fields:
   - `msg_id` is the id toxcore gave that message.
   - `ts` is the time its own row of the text holds, in whole seconds: the time its own `02 02` of that row carries
     (section 4.3; Android `sent_timestamp / 1000`, iOS `dateInterval`).
   - `sig` is its history-signing key's signature over the pre-image of section 4.3, made from its key, that `msg_id`,
     that `ts` and the words it sent.

   After it edits a text (docs/MESSAGE-TIME-AND-EDITS.md section 6), it sends `02 51` again with the same `msg_id` and
   `ts` and the new words.
2. **Keeping it.** A member that gets `02 51` looks up the sender's key in its directory (section 4.2). The sender is the
   peer that toxcore names. The member keeps `ts` and `sig` with the row (72 bytes) only when all of these hold:
   - it knows that key;
   - it holds the row it got live from that peer with that `msg_id`;
   - the signature verifies over that row's words, as their UTF-8 bytes.

   Otherwise it keeps nothing and says nothing.
   - A `02 51` that comes before its row is stored waits for the row in memory for at most 60 s.
   - A row keeps one signature. Another one that verifies over the row's current words takes its place.
   - An edit that changes the words drops the signature.
3. **Serving it.** A member may send another member's text as `01 02`: in the serve of 130 minutes, in the long
   catch-up that follows it (NETWORK.md C6 rule 36, which sends only rows it can send signed), in the long catch-up
   of a private group (NETWORK.md rule 74, 26.12.2026, the same), or in the serve to a new member
   (docs/DESIGN-history-new-members.md rule 9). When it keeps the author's signature of that row, it sends
   `02 02` right before the `01 02`. The `02 02` carries the author's key, the `msg_id`, the kept `ts` and `sig`, and the
   name and words that the `01 02` carries.
   - Its own rows go as before, signed with its own key.
   - What a member serves does not change: only rows it got first-hand (F-6). Never a private message, a deleted row, or
     a row that a backup restored.
4. **Taking it.** Nothing changes on the phones. Each phone verifies a `02 02` from any member against the author's key
   in its directory and records the verdict, which names the row (sections 4.4 and 10; Android
   `NgcSignedHistory.handleIncomingSignedText`, iOS `OCTNgcSignedHistory`). The verdict covers the row that the `01 02`
   after it stores, or one stored before.
   - The phones already shipped name a row relayed this way, as they name the author's own signed copy.
   - A verdict counts against the verdicts that a group may record in a run, as before (Android
     `NgcHistorySyncBudget`, 5,000).
5. **Who relayed a row.** A row that came through the history keeps the key of the member whose packet stored it.
   - Android has kept it since TRIfA, in `GroupMessage.tox_group_peer_pubkey_syncer_01`.
   - iOS keeps it from this rule on, in a new property of the row in the next Realm schema. Until now nothing kept it on
     the row: the auto-delete book holds it in memory, for a minute and for 256 rows at most (`noteServedRowInChat`).
   - A row stored before this rule names nobody as its relayer.

   Two readers need it: how a row nobody confirmed is shown (section 13), and the caption of a picture nobody confirmed
   (tools/replies, `fits`).
6. **Old clients.** Every shipped client drops `02 51` by its version and id, as read on master `0aa66ab08`:
   - Android: `MainActivity` takes version `02` only with the ids it knows, in both callbacks.
   - iOS: `OCTSubmanagerGroupsImpl` and `OCTNgcGroupHistSync` do the same.
   - The desktop: `Core::onGroupCustomPacket` reads version `02` only for `0x60` to `0x66`, `0x68`, `0x69` and the
     files of v2. It drops the rest in `Core::handleNgcFileTransferPacket` (`version != NGC_VERSION && !v2`).

   A relayed `02 02` reaches the desktop as a private packet. The desktop takes `0x02` only with version `01`
   (`Air::isSyncTextPacket`), so it drops the `02 02` in the same check, as it drops the author's own (section 5). It
   still shows such a row by its `01 02` (`K01U`, section 10) until it verifies signatures. That is a task of its own.
7. **What it costs.**
   - Sending: 84 bytes per text, to each member online.
   - Serving: a `02 02` (145 bytes plus the words) before each `01 02` whose signature the server keeps. A serve of texts
     carries about twice the bytes it does now.
   - Storage: 72 bytes per row.
8. **What stays unconfirmed.** These rows are still shown as section 13 says:
   - a row whose author's client sends no `02 51` (a client from before this rule), relayed by another member;
   - a row relayed by a member that kept no signature of it: the desktop, a client from before this rule, or a member
     that did not know the author's key when the text came or got no `02 51`;
   - a row edited after its signature, with no new signature;
   - a row whose author's key this device never learned: a device learns keys only live (section 4.2). Most rows of a
     new member come from authors it has not met online yet;
   - a file its author did not sign (section 12);
   - a row of an author who never announced a key (a client that does not sign, as the desktop): nothing proves it
     (K-01 of 5 Dec 2026, docs/DESIGN-history-new-members.md rule 28).
9. **Storage.** NETWORK.md C6 rule 39 applies: Android keeps the `ts` and `sig` in two columns on `GroupMessage`. iOS
   keeps them in two properties on `OCTMessageText`, plus the relayer of rule 5, all in the next Realm schema.
10. **Tests.**
    - The vectors of section 9: `live-signature-basic` and `live-signature-ts-32-bit` give every byte of a `02 51`. The
      signature is over the pre-image whose vectors are already there.
    - On each phone:
      - a text that goes out is followed by its `02 51`;
      - a `02 51` is kept only over the row of that peer and that id, and only when it verifies. With a key it does not
        know, other words, another peer or no row, nothing is kept;
      - a kept signature goes out as `02 02` before the `01 02` of the row, and it verifies at the receiver;
      - an edit drops it;
      - a row relayed this way is named on a phone that knows the author's key.

## 12. A group's file in the history: its author's signature, its record, its bytes from a member who holds it (22 Dec 2026)

**Why.** A file of up to 36,701 bytes goes through the history whole (`01 03`). A larger one does not go at all: Android
`HelperGroup.send_ngch_syncfile` and iOS `OCTNgcGroupHistSync.buildSyncFilePacketForMessage` skip it. Its BEGIN goes once, to the members online at that moment. So a
member who was away gets the caption that another member relays, and not the picture. On 22 Dec 2026 an iPhone showed
the words of a photo while the desktop showed the photo with them.

A record of the file in the history brings the picture's box, and it must also say who sent the file and where its
bytes come from. Two ways were weighed:
- **A record alone, with the bytes only from the author.** It names nobody, because any member can make one up
  (section 10, 5 Dec 2026). The picture would stand under "Author not confirmed", apart from its caption, which
  section 11 now proves. Its bytes would wait until the author is back.
- **A record signed by its author.** It names the author, and the picture joins its caption. Its bytes come from any
  member that holds them, checked against the hash that the author signed. A relaying member can withhold the bytes, as
  it can withhold a text. Under the author's name it cannot change the bytes, the name, the size or the poster.

This section takes the second way.

1. **The signature of a file.** The author's history-signing key signs this pre-image (220 bytes, numbers big-endian):

   ```
   "KQ-FILESIG-1" || group_id(32) || author_pub(32) || file_id(32) || ts(8) || size(8)
   || sha256(file)(32) || sha256(name)(32) || sha256(tail)(32)
   ```

   - `file_id`: the 32 bytes of the file's `01 11` or `01 12`.
   - `ts`: its `created` (docs/LARGE-FILES.md section 12), as 8 bytes.
   - `size`: the size its BEGIN says, or the length of the file's bytes in a `01 11`.
   - `sha256(file)`: the hash of the whole file.
   - `name`: the UTF-8 bytes of its name field up to the first zero byte, or all 255 when there is none.
   - `tail`: every byte of its BEGIN after the first 315 (docs/LARGE-FILES.md section 11.3), at most 12,303. A `01 11`
     has no tail, so `tail` is empty.

   A file of v2 (`02 12`) gets no signature. Its BEGIN holds a hash of its own, and the history does not serve it.
2. **The live signature of a file, `02 52`**, 144 bytes:

   ```
   magic(6) 66 77 88 11 34 35 | 02 | 52 | file_id(32) | ts(8, big-endian) | sha256(32) | sig(64)
   ```

   A client that signs its history hashes a file before its BEGIN or its `01 11` goes. It sends `02 52` right after each
   BEGIN or `01 11` of that file, to the same recipients:
   - to the group, after one sent to the group;
   - to one member alone, after one sent to that member alone. These are a BEGIN to a member who came (Android
     `sendBeginToNewMembers`) and the answer to a REQUEST (both phones).
3. **Keeping it.** A member that gets `02 52` keeps `ts`, `sha256` and `sig` with the file's row, together with the tail
   of the BEGIN as it came, only when all of these hold:
   - toxcore names the same peer for this `02 52` as for the BEGIN or `01 11` with that `file_id` that the member holds;
   - the member knows that peer's key (section 4.2);
   - the signature verifies over the pre-image of rule 1. The pre-image is made from that BEGIN or `01 11` and from the
     `ts` and `sha256` of the `02 52`;
   - the BEGIN held at most 12,303 bytes after its first 315.

   Otherwise it keeps nothing. Once all the bytes are here (at once for a `01 11`), it hashes them. If the hash differs,
   it drops the signature. The file stays as it is, the author's, because it came from the author.
   On iOS a file is hashed off the main thread, 64 KiB at a time, one read of a file at a time, and the read stops once
   its row or its file is deleted, which drops nothing. A `02 52` that comes before the row of its file waits for it
   with its BEGIN or `01 11`, two minutes and 256 offers at most. A row that keeps the `02 52` of a BEGIN that came
   live is any other row of rule 6: on iOS it asks for its bytes as before, with `01 14` to the whole group, and takes
   them from its author's key alone. On iOS (24 Dec 2026) a row of the history that keeps its author's signature asks
   its sources as rule 6 says, one at a time and each alone: a member that holds the file with `02 54`, its author
   with `01 14`.
4. **The record of a file, `02 53`**, 499 bytes and the tail, numbers big-endian:

   | Offset | Size | Field |
   |---|---|---|
   | 0 | 6 | magic `66 77 88 11 34 35` |
   | 6 | 1 | version `02` |
   | 7 | 1 | id `53` |
   | 8 | 32 | `file_id` |
   | 40 | 32 | the author's key in the group |
   | 72 | 8 | `ts`: the signed one. Unsigned: the moment the member dates the file by, in seconds (docs/LARGE-FILES.md section 12) |
   | 80 | 25 | the author's name, zero padded, as `01 02` carries it |
   | 105 | 1 | flags. Bit 0: signed (`sha256` and `sig` hold). Bit 1: the member that sends the record holds the whole file and serves it (rule 7). Bit 2: the tail is withheld. The other bits are 0 when sent and ignored when read |
   | 106 | 8 | `size` |
   | 114 | 32 | `sha256` of the file, zeros when not signed |
   | 146 | 64 | `sig`, zeros when not signed |
   | 210 | 255 | the file's name, zero padded, as its BEGIN carries it |
   | 465 | 32 | `tail_sha256`: the SHA-256 of the tail of its BEGIN, of no bytes when it has none |
   | 497 | 2 | `n`, the length of the tail that follows: 0 when it is withheld or there is none, else up to 12,303 |
   | 499 | n | the tail of its BEGIN, as it came |

   A record **withholds** its tail when bit 2 is set: `n` is 0, nothing follows, and `tail_sha256` is the hash of the
   tail it does not send, never the hash of no bytes. The signature holds either way, as it covers the hash.

   **Which files get a record.** A file of v1 of the member's own, or of another member that it got first-hand: its
   BEGIN or `01 11` came from the author's peer (F-6). Never a file of v2, a private one, a deleted one, or one that a
   backup restored. The record is signed when the member keeps the signature (rule 3), or signs the file itself, for
   its own. Otherwise it is unsigned.
   It is unsigned too when the member cannot give back the signed bytes of the name (Android keeps a member's name as
   text, which loses bytes that are not UTF-8, blanks at its ends and a character cut at 255 bytes), and a file of one
   packet then gets no record in the 130 minutes.
   On iOS a row of a file that came first hand keeps the name its BEGIN or `01 11` gave it, the UTF-8 of the name
   field, also when the file is kept on disk under another name (one in use, `OCTFileTools`). A name that is not UTF-8,
   or none, is kept as "file", and the record of such a file is unsigned.

   **Which serves carry them.**
   - **The serve of 130 minutes**: a record for each such file of the window, in its place among the rows. A file of
     one packet that the member also serves whole as `01 03` gets its record right before the `01 03`, and only a
     signed one: an unsigned record adds nothing to the `01 03`.
   - **The long catch-up** of NETWORK.md C6 (rule 36), which follows the 130 minutes when a member asks for it: a signed
     record for each such file between `since` and 130 minutes ago, in its place among the rows, newest first, and
     only to a member it saw in the group before the file's time. No bytes of a file go there, not even a `01 03`.
     Its files go on after its texts stop at 500 or 512 KiB. Both phones (23 Dec 2026) plan them with the files of the
     130 minutes, in one plan under the one cap, also when the long part goes alone: then the records of the 130
     minutes keep their places in the cap and do not go again. Android in `HelperGroup.sync_group_message_history`,
     whose `GroupFileRecordServer.ofServe` takes the files of the 130 minutes and `long_part.files`
     (`NgcHistoryCatchUp.longPart`); iOS in the long part's block of `OCTSubmanagerGroupsImpl`, whose
     `OCTGroupFileRecordPlan` takes the files of `OCTNgcHistoryLongPart` (`takesFileAt:`) marked `longCatchUp`.
   - **The long catch-up of a private group** (NETWORK.md rule 74; its files a contract of 28.12.2026 that iOS
     and Android have, and a client without it sends no record and no bytes of a file there): a signed record
     for each such file between `since` and now, in its place among the rows, newest first, only to a member it saw
     in the group before the file's time (the first sight of that rule), and none for a file that
     GROUP-MODERATION.md rules 36 and 37 keep out of the history. No bytes of a file go there, not even a `01 03`.
     Its files go on after its texts stop at 500 or 512 KiB. The cap below is that serve's alone: no serve of 130
     minutes comes before it. Cases: `private-serve-files` and `private-record-serve-*` (section 9). Android in
     `HelperGroup.serve_private_catch_up`, whose `GroupFileRecordServer.ofServe` takes the files of
     `NgcHistoryCatchUp.privatePart`, signed ones only, each alone in its file's place.
   - **A new member's session** (docs/DESIGN-history-new-members.md rule 9): a record that withholds its tail, signed
     or not, for each such file of the session's window that the session does not send whole: a picture it sends as a
     preview `02 62`, a video, a file over 36,701 bytes, a voice note over 1 MiB. It goes right before the preview, or
     alone in the file's place when nothing else of it goes. Records are no rows of its rule 11: they take no place
     among its 500 rows and count nothing toward its 8 MiB.

   On iOS (23 Dec 2026) the records go in the serve of 130 minutes, in the long part of the long catch-up after it and
   in a new member's session, through one point under the one cap (`OCTGroupFileRecordPlan`, as Android's
   `GroupFileRecordServer.ofServe`). Each record goes right after the end of its row (docs/AUTO-DELETE.md section 8),
   as a row does, and a row with 60 s or less left gets none. Bit 1 is set
   on a file of the member's own that is on the device whole, as its `01 14` sends it, and (24 Dec 2026) on another
   member's file that it would serve under rule 7 at that moment; a file whose hash this run has not read yet counts,
   and is read before it goes. A record that is not signed carries the hash of the tail its row keeps,
   and that tail, as Android's does. In a new member's session a record that toxcore refuses 10 times stops the serve
   (docs/DESIGN-history-new-members.md rule 23), as a row does.

   **The cap.** One serve carries at most **64 records**: the 130 minutes and the long catch-up that follows them are
   one serve, a new member's session is one, and so is the long catch-up of a private group (28.12.2026). The records
   go for the newest 64 such files by `ts`, then by the order the member stored them; older files get none and keep
   what the history sends of them today. Tails go with the newest records while all the tails of the serve stay within
   **512 KiB** (524,288 bytes). From the first record whose tail would pass that, every older record withholds its
   tail. A record of a file without a tail sends none and spends nothing. A new member's session withholds every tail.
   Cases: `serve-cap-*` (section 9).

   Why these numbers:
   - A record without a tail is 499 bytes, so 64 of them are 31 KiB: 6% of the 512 KiB of rows a long catch-up may
     carry (NETWORK.md C6 rule 36). The catch-up and a new member's session carry at most 500 rows each, so 64
     records give one file in every 8 rows its box and its download. An older file keeps its caption, as today.
   - A poster is a JPEG of at most 160 px within 12,288 bytes (docs/LARGE-FILES.md section 11.3). A photo's is
     usually a few KB (an estimate, not measured), so the tails of 64 records mostly fit 512 KiB whole. With the
     largest tails (12,303 bytes) the newest 42 keep theirs.
   - 512 KiB is the budget of rows of a catch-up, so the tails at most double it. That is 8 s at the 64 KiB/s of a
     member behind a TCP relay (the pace of group files, docs/LARGE-FILES.md section 3). A cap of 1 MiB would never
     bind: 64 tails of 12,303 bytes make 787,392.
5. **Taking a record.** A record is a row of the history, notified as a row of the history with the same proof is
   (section 10).
   - **When.** In a public group: at most 200 minutes old, or within the 24 hours and 5 minutes of a long catch-up when
     it is signed and verifies (as a `02 02`, NETWORK.md C6 rule 38). It counts against the budget of a run. From the
     server of a new member's session: within its window and by its rules (docs/DESIGN-history-new-members.md rules 14,
     27 and 30). In a private group, from its long catch-up (NETWORK.md rule 74; a contract of 28.12.2026 that iOS
     and Android have, and a client without it drops every record there): only one that is signed and verifies
     with the author's key this device knows, from a member it asked with the long form while that catch-up is open
     there, its `ts` from `since` to 5 minutes ahead, as a `02 02` there. It counts against the budget of a run, and
     a record that verifies, stored or naming a row already here, keeps that catch-up open and ends it as a row
     taken there does. Cases: `private-take-record` and `private-record-take-*` (section 9). Android in
     `GroupFileRecordClient.take`, which asks `NgcHistoryCatchUpClient.takesPrivate` and `privateRowCame`.
   - **Dropped** is a record whose length is not 499 + n or whose n is over 12,303; one with bit 2 set and an n other
     than 0 or a `tail_sha256` of no bytes; and one with bit 2 clear whose n bytes do not hash to `tail_sha256`.
     Taking it, a record whose `size` is 0 or over 200 MiB (209,715,200 bytes) is dropped too: no file of v1 has it.
   - **Who sent the file.**
     - The record is signed and this device knows the author's key: the signature must verify, or the record is dropped
       (section 4.4, rule 2). When it verifies, the row is the author's.
     - In every other case the row is nobody's (section 10, 5 Dec 2026), unless the member that sent the record is its
       author. Section 13 says how such a row is shown.
   - **The row.** It is a file of theirs before its bytes (docs/LARGE-FILES.md section 11.1). It is drawn from its name,
     its size and its tail, with the reading rules of section 11.3 there. A record that withholds its tail is drawn as
     a file without one, until a BEGIN of the file brings a tail with that hash. A row that a record which proves
     nothing made keeps that hash on Android and iOS (26 Dec 2026): it is the record's word and no proof, so it only
     says which tail the row is drawn with, after the app starts again too; such a row is no source (rule 6), no holder
     serves it (rule 7) and no record of it goes (rule 4). A row that keeps its author's
     signature is drawn with the tail it keeps (rule 11) for as long as it lives, after the app starts again too, never
     from a store that ends before it (24 Dec 2026), and only with it: a BEGIN of the file with another tail, from any
     member, changes neither its shape, its length nor its poster. On Android it is the tail of the row in the table
     `GroupFileTail`, read with the chat's log for its newest 256 such rows at most and kept for the run by the file's
     id and the signed hash; on iOS it is `OCTMessageFile.fileTail`, read as its record's each time the row is drawn.
     On both, a BEGIN with the signed hash gives it to a row whose record withheld it, whoever sends the BEGIN and
     whether or not the file comes, and on Android the row is drawn again with it. It is dated by `ts`, never later
     than it came.
   - **A file with that `file_id` already here** gets no second row. A record that proves it (signed and verified, for
     the same author, and with the same hash when the bytes are here) names it.
   - **Its bytes** come by the rule of docs/LARGE-FILES.md section 2, Automatic download: by themselves or on a tap.
     Rule 6 says from whom.
     On Android and iOS (Android since 27 Dec 2026) a row of a file in chunks asks for its bytes by itself, as a tap
     does, only while fewer than 4 rows of the history of its chat are coming; past them, in a new member's session,
     and, for a row that does not keep its author's signature, with its author not in the group as its record comes,
     a row that never asked here waits for a tap, after the app starts again too, as every row does in Khandaq
     Community (docs/LARGE-FILES.md section 2). A row is coming from its first ask, by itself or on a tap. On
     Android it is coming until its bytes are whole, it stops, it is given up or it goes; each path that asks for
     bytes asks through that count (`GroupFileRecordClient.asks`), and a row that waits, and one that asked, are kept
     so in g_opts. On iOS it is coming while its file is loading. A row that asked here waits for a tap no more, and
     stays so when the count refuses it later, given up or after a restart. A BEGIN takes such a row only when it
     asked here, whatever the count: one that comes, one tapped, one given up, one that asked before a restart, and
     one tapped before a restart, by the downloads setting; one that never asked, or that waits for a tap, it takes
     not, even under the count. On Android so after a restart too (`GroupFileRecordClient.beginTakes`); on iOS by the
     state of the row (`takesIncomingGroupFileWithGroupNumber:`).
     A row that keeps its author's signature asks its sources as rule 6 says (24 Dec 2026, `OCTGroupFileSources`, as
     Android's `GroupFileSources`). With none of them in the group it waits and asks nobody, until a source joins or a
     record says that its sender holds the file, after the app starts again too (iOS since 27 Dec 2026, as Android).
     Its transfer is bound to the source it asked, whose BEGIN is taken on the main thread
     before the transfer takes any chunk. Bytes that come whole from the author name a row that is
     nobody's, as the author's own BEGIN does; a holder's bytes name nothing. Bytes with another hash than the signed
     one are dropped, their sender is not asked for them again, and the row keeps the signature.
   - **A row that only the downloads setting or a hidden member keep back**, as its record comes or as a source of
     it comes, does not wait for a tap: it comes by itself once the setting takes it or the member is shown again,
     under the count, when it is drawn or its author or a source comes online, after the app starts again too. With
     Wi-Fi only, say, the person waits for such files to come on Wi-Fi. Android since 27 Dec 2026, iOS since then too:
     the row waits with a mark of its own (`OCTMessageFilePausedByKeptBack`, a bit of its `pausedBy` that nothing of
     its entry shows), which asking for it, a stop, the count refusing it and its bytes here whole take away.
   - **A row that asked here, is not whole and did not stop** asks again by itself after the app starts again, by the
     downloads setting and under the count, when it is drawn or its author or a source comes online: the person
     wanted that file. Android since 27 Dec 2026, iOS since then too, rows an earlier version left cut off by a close
     among them. One the person stopped never does, nor, in the run it was given up in, one whose transfer was given
     up, unless a source of a row that keeps its author's signature comes.
   - **A `01 03` after its record** fills the record's row, and its bytes are checked against the signed hash. Bytes with
     another hash are dropped, and the row waits for them as rule 6 says.
   - **A preview `02 62` after its record**, in a new member's session, gives the record's row its picture as a preview
     (docs/DESIGN-history-new-members.md rule 31) until the bytes come.
   - **The author's own BEGIN** of that `file_id`, from the author's peer, names a row that is nobody's, as the author's
     live copy names a text (section 10). It may be the answer to our REQUEST or a BEGIN to a member who came. On
     Android and iOS (26 Dec 2026) the row then says the name, the size and the tail that BEGIN says, and keeps the
     hash of that tail, still no proof.
6. **Where the bytes come from.**
   - **A row of the history that keeps its author's signature**: a signed record that verified made it or named it
     (rule 5). Its sources, in this order:
     1. the member whose record made the row or named it, when that record said that it holds the file (bit 1);
     2. the author;
     3. each other member whose record of the file said that it holds it, in the order the records came.

     A member is a source once, at its first place, and the author only as the author. A device keeps at most 8 holders
     of a file besides its author, the first that said so, in memory for 24 hours from the first. Cases: `source-*`
     (section 9).
   - **One source at a time**: the first of the order that is in the group now, that sent no bytes of the file with
     another hash, and that was not silent since the file was last asked from its first source. The member asked stays
     the source while it is one: a source before it in the order that comes back does not take the file over.
     - In the group is a member toxcore has confirmed, one of the list of its members, as the count of the members has
       them; Android takes of them only the ones online or seen in the last 25 s. toxcore drops a member silent for
       58 s and lists them again at once, unconfirmed, while it tries to reach them (the saved members of a group a
       device is left alone in, the announces of a public one): such a member is no source, and toxcore's confirming
       them is a source that comes (24 Dec 2026).
     - The author is asked with REQUEST `01 14`, which every client answers for a file of its own. Any other member is
       asked with the request to a holder, `02 54` (below), which old clients drop. The first request to a source asks
       for the whole file (a count of 0), to that member alone. The requests for the chunks still missing go to that
       member alone too, in the same packet.
     - All the bytes of a file come from one source. When another source is asked, what came from the one before is
       dropped, so a wrong hash names the member that sent the bytes.
     - A source that sends nothing for a minute (docs/LARGE-FILES.md section 11.2) gives way to the next.
     - When all the bytes are here, their hash must be the signed one. If it is not, the bytes are dropped, that member
       is not asked for that file again, and the next one is asked. The author's bytes too: such a row is the author's
       only by the hash it signed.
     - When no source is left, the file stops, and what it says follows docs/LARGE-FILES.md section 11.2, by the
       author's presence. A tap, or a source that comes into the group, asks again from the first source.
   - **Any other row** (a record unsigned or not proved, a file whose author's BEGIN came live): its bytes come from its
     author only, with `01 14`, as today.
   - A row of the history that keeps its author's signature asks only its source. It never asks the whole group, or
     each member one by one, as Android did for any file whose author was away (#126).
   - **The request to a holder, `02 54`**, 44 bytes and 4 more for each chunk it lists, numbers big-endian:

     ```
     magic(6) 66 77 88 11 34 35 | 02 | 54 | file_id(32) | count(4) | count chunk indices (4 each)
     ```

     These are the bytes of a `01 14` in its list form, which every client reads (docs/LARGE-FILES.md section 5), with
     the version `02` and the id `54`. A count of 0 and nothing after it asks for the whole file: its BEGIN, then its
     chunks. A count of 1 to 256 asks for those chunks, and a chunk past the end of the file is left out. Any other
     length or count drops it, and so does a list with no chunk of the file: `02 54` has no bitmap form. A `02 54` that
     came to the whole group is dropped by every member. Cases: `holder-request-*` (its bytes) and `holder-read-*`
     (what it asks for), section 9.

     Why a packet of its own: no field of `01 14` is skipped by the old clients and still answered by an old author.
     iOS answers a request for the whole file only when it is 44 bytes long, and the desktop likewise; both drop one
     with a byte more. The desktop drops a list followed by more bytes than its chunks. Android takes any request it
     cannot read for one of the whole file. A high bit of the count makes iOS and the desktop drop the request, and
     Android send the whole file.
7. **Serving another member's file.** A member answers only `02 54` for a file that is not its own; `01 14` for such a
   file it drops, whoever sent it and however it came. It answers a `02 54` only when all of these hold:
   - the `02 54` came to it alone;
   - it keeps the author's signature of the file (rule 3) over the name it would send (rule 4), and the whole file is
     here with the signed hash. Whether the hash was checked is kept in memory: after a restart the file is hashed
     again before it goes;
   - the file was sent less than 24 hours ago by its signed `ts`, which is the window in which its author serves it
     (docs/LARGE-FILES.md section 5);
   - the file is not private, not deleted here, and not restored from a backup;
   - in a group whose privacy reads as private and whose history for new members it does not hold Visible
     (NETWORK.md rule 74; docs/DESIGN-history-new-members.md rules 3, 4 and 14; a contract of 28.12.2026 that iOS
     and Android have): it first saw the member that asks in that group before the file's signed `ts`, by the first
     sight of that rule, which a removal and a ban forget, and it does not hold that member banned. The first sight
     decides only for a file whose signed `ts` is after the time this device first ran with this condition, a time
     it keeps once; for an earlier file it answers as before, and a group it holds Visible it serves as a public one;
   - its row has no auto-delete end, or more than 60 s left of it (docs/AUTO-DELETE.md section 8, rule 1), as for
     every row of the history a member serves. It sends no end with the file: the row of the member that asks came
     with its end, which goes right before the record that made the row (Android `AutoDeleteGroup.beforeServe` before
     `file_records.send`), and a member takes a relayed end only from the member whose serve stored that row
     (`AutoDelete.takesGroupEnd`);
   - its own downloads setting would take that file by itself now (docs/LARGE-FILES.md section 2). A phone on a network
     where its person takes no file by itself sends no other member's file;
   - it is not sending another member's file at that moment. The chunks asked by the member it is sending this file to
     join that send;
   - for the whole file: it has not sent this file whole to this member twice in the last 24 hours. For chunks: it sent
     this file whole to this member in the last 24 hours. It counts in memory, by the member's key.

   It answers as an author does (docs/LARGE-FILES.md section 5), to that member alone and at the pace of a group's
   files: first a BEGIN with the author's `file_id`, `created`, name, size, chunk payload, chunks and tail, then the
   chunks. It never sends `02 52`: that packet is the author's alone. The author of the file answers a `02 54` that came
   to it alone as its `01 14`, for a file of v1. In a group whose privacy reads as private (28.12.2026) the author
   answers that `02 54`, and a `01 14`, only when the bullet of such a group above holds; the other bullets are not
   the author's. It answers a `02 14` there, for a file of v2, only when that bullet holds too, by the time its row
   shows in place of the signed `ts`, as no one signs a file of v2. Cases: `holder-serve-*` (section 9).

   Android (28.12.2026) sends its own file in such a group by that bullet too, at its first send, a send again and
   its resume: its BEGIN and what follows it, its `02 52` and its chunks among them, go only to a member for whom
   that bullet holds, asked before each packet, and the send waits while none of them is online. A file of one
   packet (36,701 bytes at most) goes so too while the first sight decides for it, a file written after the time
   this device first ran with that condition: as its BEGIN and its one chunk, in place of its `01 11` to the group;
   elsewhere it goes as before.

   A member removed there, kicked or banned while such a send goes (our removal, toxcore's kick naming its key, a ban
   that came to hold here) gets nothing more of it, to its end, also once back in the group; each packet asks again,
   right before it goes to toxcore, whether it goes to each member (Android, 29.12.2026). While that bullet decides
   for a file of v2 of ours as an attempt of its send begins, the notice for old members
   (docs/LARGE-FILES.md section 3) goes to each member alone, right after each BEGIN that goes to it, and nothing
   goes to the group (Android, 29.12.2026).

   A send of a file to the one member that asked for it, ours or one held here, asks that bullet before each packet
   too, and ends once it no longer holds for that member: a member removed there, kicked or banned while it goes gets
   nothing more of it (Android, 29.12.2026).

   Android (28.12.2026) wakes for such a file only the contacts of the members for whom that bullet holds, online or
   not (docs/PUSH_PREVIEWS.md, "Who is woken"). While the first sight decides for the file, the caption written with
   it, and the line of a forward of it, goes to the group only once the file was offered in that run of the app,
   after a restart too, as long as the file is still to go: ours to send, or taken back by its Cancel. It goes then
   as a text of the group, to the members online, and its wake goes only to the contacts of the members for whom
   that bullet holds. While it waits so, it is no work for the outbox passes.

   Android (30.12.2026) holds to what that bullet decided for the send of its own file in that run of the app,
   however the privacy of the group and Visible read as the caption of the file goes: once an attempt of its send,
   its first send, a send again, its resume or the check of a file that waits for a member, began where the bullet
   decides for the file, its caption waits for the file's offer, a caption whose rows were not written with the file
   going only as those rows, and the wake of its caption is only for the contacts of the members for whom that bullet
   holds; once an attempt began after that where the bullet no longer decides, a file of one packet that goes to the
   group among them, the wake of its caption is for them all. Where the run kept nothing for the file, the privacy is
   read as the caption goes. The run keeps this for 512 files at most: at the 513th it forgets them all, and the
   captions of those files read the privacy as they go.

   iOS (29.12.2026) sends its own file in such a group by that bullet too, at its first send, a send again
   and its resume: from the first packet that bullet decides for, a file written after the time this device first ran
   with that condition, its BEGIN and what follows it, its `02 52` and its chunks among them, go only to a member for
   whom that bullet holds, to each alone, and nothing more of it to the group. Whether the bullet decides, with the
   privacy of the group read then, and for whom it holds are asked before each packet and again as the pace lets it
   go: a ban or a removal of a member there, and a change of the group's history for new members, count from the next
   packet, and once the bullet no longer decides the file goes on alone to each member online to the end of the send.
   While none of them is online the file waits in the group's queue. A file of one packet goes so too, as its BEGIN,
   its `02 52` and its one chunk, in place of its `01 11` to the group, when the bullet decides for it as its send
   starts or as the pace lets its `01 11` go.

   iOS (29.12.2026) wakes for such a file, and for its caption, only the contacts of the members for whom that bullet
   holds, online or not (docs/PUSH_PREVIEWS.md, "Who is woken"). While the bullet decides for the file, its caption,
   and the line of a forward of it, goes to the group only once the file was offered in that run of the app, after a
   restart too, as long as the file is still to go: not sent, or called off or failed, which Send again sends. It goes
   then as a text of the group, to the members online. While such a file waits in the group's queue for a member for
   whom that bullet holds, as the last check of that queue found it, and while its caption waits for its offer, neither
   holds a push wake, and the file does not hold the pace of the loop (docs/POWER.md, iOS step 5, 29.12.2026).

   iOS (29.12.2026) holds to what that bullet decided for the send of its own file in that run of the app, however
   the privacy of the group reads as the caption of the file goes: once the check of the group's queue found that the
   bullet decides for the file, its caption waits for the file's offer, and from then on, or once the file was offered
   to members alone, the wake of its caption is only for the contacts of the members for whom that bullet holds; once
   the file was offered to the group after that, the wake of its caption is for them all. Where the run decided nothing
   for the file, the privacy is read as the caption goes. A caption whose rows its send did not write with the file
   goes, while that bullet decides for the file, only as those rows: written then under the file the app names by its
   id, 1 + j ms after its row, the first flagged as the caption, and they go once the file was offered. Rows that
   cannot be written there, or whose place a row of ours holds, are not, and that caption does not go. A text of ours
   right under such a file is a row of its caption only when it is flagged as one.

   iOS (29.12.2026) asks that bullet too before each packet of a send of a file to the one member that asked for it:
   our file, the whole of it or the chunks it asked for, or a member's file held here. The first sight of that member
   and a ban of it are read as its request is answered, after a restart too, and the file goes on to it only while
   the bullet holds for it; a ban or a removal of that member while it goes counts from the next packet, and nothing
   more of the send goes to it.

   A member takes such a BEGIN only when all of these hold:
   - it comes from a member it asked for that file;
   - it is for a signed record that the member holds;
   - its name, size and tail are the ones that the signature covers.

   The file's assembly is then bound to that member (audit F-5), as one opened by its author is.

   By a contract of 29.12.2026 that no client writes yet (GRP-37, docs/LARGE-FILES.md section 11.4): while that
   bullet decides for a file as its first BEGIN goes, the caption written with it, and the line of a forward of
   it, go in the fields of every BEGIN of the file, and never as a text of the group. They are bytes of its
   tail, so the author's signature covers them (rule 1) and its record carries them (rule 4). A member writes
   them, from a BEGIN or a record it takes, as the author's texts right after the file's row, with a mark: no
   serve sends such a row as a text, and it has no Edit. Until the switches of Android and of iOS for them are
   on, each sends a caption there as its paragraph of wakes above says.
8. **Old clients.**
   - Each drops `02 52`, `02 53` and `02 54` by version and id, as it drops `02 51` (section 11, rule 6). Android
     passes a packet of version `02` to its transfer of files only for the ids `12` to `14`, and to its signed history
     only for `02`; iOS's transfer of files takes the ids `11` to `14` and its history the signed `02 02` alone; the
     desktop's transfer takes version `02` only for `12` to `14`.
   - None of them sends `02 54`, so no member sends one of them another member's file, and none gets a BEGIN that it
     would drop. Their `01 14` goes to the author (Android, and to each member online when the author is away), or to
     the whole group (iOS): only the author answers it.
   - An old author answers the `01 14` of a new member, as before. It drops `02 54`, which goes only to a member that is
     not the author.
   - The desktop sends and takes none of the three packets. Its own files and their records stay unsigned until it signs
     (section 11, rule 6). iOS and the desktop, when they take a file's bytes from members, ask a holder with `02 54`
     and the author with `01 14`, as Android does.
   - In a private group (NETWORK.md rule 74, 28.12.2026) a client without its files sends no record there and drops
     each one there: a member it serves gets the texts alone, and a member that asks it gets no file. A holder or an
     author without them answers a `02 54` or a `01 14` there without the first sight of rule 7, to a member that
     holds the file's id.
9. **What it costs.**
   - Sending: one SHA-256 pass over the file before it goes (the sender reads every byte to send it anyway), and 144
     bytes per file to each member online.
   - Serving: a record of 499 bytes plus its tail per file, at most 64 records and 512 KiB of tails a serve (rule 4).
     The tail holds a poster of up to 12,288 bytes, often a few KB. A file of one packet adds 499 bytes before its
     `01 03`.
   - Bytes: as many as when the member was online, from whichever member holds them. Sources are asked one at a time,
     so the bytes come once, unless a source falls silent or sends other bytes; one holder sends a file whole to one
     member at most twice a day. The author no longer has to be back.
   - Storage: 136 bytes per file row (`ts`, `sha256`, `sig`, `tail_sha256`) and the tail as it came (up to 12,303
     bytes), on every member that keeps the signature.
10. **What a relaying member can and cannot do.**
    - It cannot put a file under the name of an author who signs: the record names the author only when the signature
      verifies.
    - It cannot change the file, its name, its size or its poster under that name: the signature covers each. Bytes with
      another hash are dropped, whoever sent them.
    - It can withhold a record or the bytes, as it can withhold a text. Another member, or the author, serves them.
    - It can waste one download, at most the file's size, by sending other bytes. After that it is not asked for that
      file again. By sending nothing it costs a minute, until the file is next asked from its first source.
    - It can make up a record of a file with no signature, or of an author who does not sign. Such a row is nobody's
      (section 13), and its bytes come only from the author it names.
    - It learns nothing new. A record goes where the rows go: in the serves of a public group (NETWORK.md C6 rule 40),
      in a new member's session of a group whose founder made its history visible, and in the long catch-up of a
      private group to a member seen there before the file (NETWORK.md rule 74, 28.12.2026). The bytes go only to a
      member who holds the file's id, and in a private group a holder and the author send them only to a member they
      saw there before the file, for a file written after they first ran with that condition of rule 7, unless they
      hold the group's history for new members Visible (rule 7).
11. **Storage.** Each file row that keeps a signature keeps its `ts`, `sha256`, `sig`, `tail_sha256` and the tail as it
    came, none while a record withheld it and no BEGIN brought the tail with that hash (rule 5): on Android in
    `GroupMessage`, the tail in the table `GroupFileTail` by its row, which goes with the row (schema step 10263;
    `GroupFileTails` also keeps it for 25 hours, for the records this device serves), on iOS in properties of
    `OCTMessageFile` in the next Realm schema. Each row keeps the relayer of section 11, rule 5.
12. **Tests.**
    - The vectors of section 9.
      - The `file-*` vectors freeze the pre-image: a UTF-8 name, a name of 255 bytes, a size and a time over 32 bits, and
        a file of one packet with no tail.
      - `file-signature-basic`, `file-record-signed`, `file-record-unsigned` and `file-record-withheld` give every
        byte of `02 52` and `02 53`, with its tail and without it.
      - The `serve-cap-*` cases give which files of a serve get a record, with their tails, withheld or none.
      - The `holder-request-*` vectors give every byte of `02 54`; the `holder-read-*` cases what one asks for, the
        `source-*` cases whom a file's bytes are asked of and with which packet, and the `holder-serve-*` cases what a
        member that holds another member's file answers.
      - The `private-serve-files`, `private-record-serve-*`, `private-take-record` and `private-record-take-*` cases
        and the `holder-serve-private-group*`, `holder-serve-public-group-unseen` and `holder-serve-own-private-*`
        cases (28.12.2026) give the records that a private group's long catch-up sends, the records a member takes
        there, and whom a holder and the author serve there.
    - On each phone:
      - a file that goes out is followed by its `02 52`, after each BEGIN and to the recipients of that BEGIN;
      - a `02 52` is kept only with a BEGIN from the same peer, and only when it verifies;
      - bytes with another hash drop the signature;
      - a record that verifies names its row, and one that does not verify is dropped;
      - a serve sends the records of the cap: the 130 minutes, the long catch-up (signed ones only) and a new
        member's session (every tail withheld);
      - the bytes come from the member that sent the record, then from the author, then from another member, one at a
        time; when the bytes are wrong, the next source is asked;
      - a holder is asked with `02 54` and the author with `01 14`, to that member alone, never the whole group;
      - a member answers a `02 54` for another member's file only under rule 7, and a `01 14` for one never;
      - in a private group (28.12.2026): the long catch-up sends the signed records of its files under the cap, only
        of files written after its first sight of the asker; a member takes a record there only from a member it
        asked while that catch-up is open, signed and verified, from `since` on; a holder there answers a `02 54`,
        and the author a `02 54` or a `01 14`, only from a member it saw there before the file and does not hold
        banned, for a file written after it first ran with that condition of rule 7, and as in a public group where
        it holds the group's history for new members Visible.

## 13. A row nobody confirmed: what its line says, and its caption (22 Dec 2026)

**Why.** After sections 11 and 12 most rows of the history are named by their author's signature. The rest name nobody
(section 10, KQ-03). Each of those says "Author not confirmed" and nothing more, though the device knows whom the row
claims and which member relayed it. The owner decided on 22 Dec 2026 (D3) that such a row says both, marked as
unconfirmed. It still names nobody wherever a name would vouch for it.

1. **Which rows.** A row of a group that names nobody: it came through the history, and its author is not proved.
   - A row whose relayer is the author it claims is the author's. The transport authenticated that member (section 10).
     Android names such a row already. iOS does the same once it keeps the relayer (section 11, rule 5).
   - The relayer is the member of section 11, rule 5.
2. **The line.** Over the bubble of such a row, where the author's name would stand, it says in the app's language:
   - `claimedVia`, "Amina? (via Yusuf)", when this device knows a name for the key the row claims;
   - `notConfirmedVia`, "Author not confirmed (via Yusuf)", when it knows none;
   - `notConfirmed`, "Author not confirmed", as today, when the row keeps no relayer (a row stored before section 11,
     rule 5).
3. **The names.**
   - The claimed name is the one this device knows for that key: the alias it gave the member, else the name the
     member gave themselves as this device knows it (docs/NAMES.md 5). It is never the name the row came with.
   - These are no name:
     - a word for nobody ("Unknown" and its translations, tools/replies `unknownWords`);
     - a word for whoever uses the device ("You" and its translations, `selfWords`).
   - A row that claims this device's own key in the group has no claimed name.
   - The relayer is named the same way, or by the label of its key when this device knows no name for it ("Member
     #A1B2C3", docs/NAMES.md 5.2).
   - Each name is cleaned and isolated on its own (docs/NAMES.md 5.1 and 6.2). The question mark, "(via" and ")"
     stand outside the isolation.
   - The parts are joined by a question mark and brackets, not by a dot: the redesign bans the middle dot from the
     interface (scripts/check-forbidden-glyphs.py).
4. **What it looks like and does.**
   - The line takes the bubble's meta colour, never a member's tone. The tile is the plain one of "Author not
     confirmed".
   - A tap on the line or on the tile opens nothing: neither the member it claims nor the one that relayed it.
   - The row stands as a run of one, as today.
   - TalkBack and VoiceOver say `claimedViaSpoken` ("Amina, author not confirmed, via Yusuf") or
     `notConfirmedViaSpoken` ("Author not confirmed, via Yusuf"). The question mark is not left to the reader.
5. **Where the claimed name never goes.** Outside its bubble such a row names nobody, as today:
   - the list of chats puts "Author not confirmed" before its words, and so does a search where it says who wrote what
     it found;
   - it never notifies (section 10);
   - whatever tells of a mention of you in it names nobody;
   - the head of a reply to it carries no key and no name, and the quote of it says "Author not confirmed"
     (docs/NAMES.md 9; tools/replies, `heads`);
   - a forward of it names nobody (design/DESIGN.md, Forwards);
   - the gallery of the chat says "Author not confirmed" for the item of its file, and TalkBack and VoiceOver say the
     same (23 Dec 2026);
   - the notes of its file name nobody but "its sender" (23 Dec 2026): "Its sender is offline. Download it again when
     they are back.", "Nothing came from its sender for a minute." and "Its sender did not send it again. It may no
     longer be on their device." stand for the notes by name (docs/LARGE-FILES.md sections 10 and 11.2), on its entry
     and on a tap in the gallery. "Author not confirmed" is not put in their place: the sentences would not hold in
     many languages.
   - a key typed or pasted in New contact is not found by such a row, and is not named by it (23 Dec 2026): a member
     who is not in the group now is found among the authors of the rows that name their author, and named by the
     newest of those (DESIGN-contact-ids.md section 3, case 3). A key that only such rows name is nobody's (case 4),
     and the group names it by the label of the key.
   - the end of the download of its file puts the key it claims in the group's list of members only while toxcore
     lists that key in the group, as the history sync does for any row (audit F-6) (23 Dec 2026). The name comes from
     toxcore, never from the row.
   - while the group's member list is hidden from us, "@" does not count the key it claims among the authors of
     the group's log (docs/GROUP-HIDDEN-LIST.md rule 21) (23 Dec 2026): a member whom only such rows name is
     offered there only if they are the founder or a moderator.

   Known edge (23 Dec 2026): until then the end of such a download on Android put the key the row claimed in the
   group's list of members, whether toxcore listed it or not. Those entries stay, and nothing migrates them: nothing
   tells them from the members toxcore keeps from earlier sessions, which have no time of their last sighting either.
   They carry no name: the end of a download never took the one the row came with. So such a key shows in the list
   of members as a member who is offline, and New contact finds it, both by the label of the key ("Member #A1B2C3"),
   never by the name a row came with.

   Known edge (23 Dec 2026): an offer of ours made before then to a key that only such rows name, sent or waiting
   (DESIGN-contact-ids.md, "An offer to a member who is not online in the group"), keeps the name such a row came
   with until it ends or its 30 days pass. iOS names the key by it in New contact, and on Android the contact takes
   that name once they accept.
6. **Its caption.** A picture and the text right after it that both name nobody are a picture with its caption when:
   - they claim the same author key;
   - one member relayed both, and the client kept it for both;
   - the rest of the rule holds: words to all, not forwarded, 0 to 5 s after the picture (design/DESIGN.md, "Replies,
     forwards, reactions").

   The items of an album that name nobody are one album only when they claim one key through one member. A picture and
   a text of which one names its author and the other names nobody never join. Two rows that both name their author
   join whoever relayed them. Cases: tools/replies/reply_vectors.json, "relayed".

   The line of a forwarded file ("Forwarded from", docs/DESIGN-forward-multi.md 5.1; in a group the first text of
   its author within 5 s that opens with header lines) goes by its author as an album does (23 Dec 2026): a file and
   a text that name nobody are one only when they claim one key through one member, or were both kept without that
   member, as before. Else a member could put a header of its own over a file another member relayed. Cases:
   tools/forwards/forward_vectors.json, "relayed".
7. **Words.** The English and Russian, and the names of the strings in both phones, are in
   `tools/relayed-rows/relayed_row_vectors.json`. The other languages come through the translation memory
   (docs/APP-LANGUAGES.md section 6) with the clients' strings. A language writes its own question mark, Arabic `؟`.
8. **Tests.**
   - `tools/relayed-rows/relayed_row_vectors.json` gives, for each case, what the line says and how it is spoken, in
     English and in Russian. A case holds what this device knows of the member it claims and of the relayer.
   - `tools/replies/reply_vectors.json`, "relayed", gives the caption rule.
   - `tools/forwards/forward_vectors.json`, "relayed", gives the line of a forwarded file.
   - On each phone:
     - every case of each;
     - the tap opens nothing;
     - the list of chats keeps "Author not confirmed";
     - the gallery, the notes of a file and a search name nobody (rule 5);
     - a key only such rows name is nobody's in New contact, a member who left is found and named by the rows that
       name their author, and the end of a file's download puts a key among the members only as rule 5 says;
     - a key only such rows name is no author for "@" while the member list is hidden.

   Each port names its tests in each of these files.

---

## 9. Замороженные тестовые векторы (сделано 11 авг 2026)

Подпись — это Ed25519 из libsodium, она между платформами не разойдётся. Разойдётся **байтовая
строка, которую каждая платформа решит подписать**: порядок полей, ширина целых, порядок байт,
хэшируется текст или вставляется сырым. Это ровно тот класс ошибки, при котором схема подписи
проваливается в проде, а все локальные тесты зелёные.

Поэтому pre-image заморожен: **`ngc_histsync_vectors.py`** в корне репозитория. Каждая реализация
обязана воспроизвести эти SHA-256 **до** того, как ей позволено что-либо подписывать или проверять.
Тот же приём уже применялся к HMAC push-релея, где все четыре реализации оказались совпадающими.

```
vector                  len  sha256(pre-image)
ascii-basic             121  33599061b75b2c487120a845450367ee880c931d6c00095960f8c3828f3457ed
empty-text              121  d008aea0521ebdc8ac4488263746b0c63c7819b37aa966edcdf89ff7121b711f
utf8-multibyte          121  752e856237a501d9bb3c278d97b445b2d428375f54edf0692ffbb80818dafd49
ts-above-32-bit         121  b16b06ed10ce4bec25661e486350f2b8b4018014b9ddcb8cbcc35ca51779507d
ts-max-u64              121  e867afdab7e3f201da8b48259530733400dce9caf5d1306e22af0989e69db055
zero-author-key         121  0c0a9029409cf4a617254a0f5bc2fa78119ca3f4766ce77f377ade1f38defa99
announce-basic           89  70b75055b020a79fbc70fe27fb7d48adebf585dcf6fd79f9a1f58d195d11a88b
announce-zero-ts         89  b25c730609d8e16646630ff6f8dff11046dfaa4d8f617bda18c948fa843de278
```

Since 22 Dec 2026 the same file also freezes the pre-image of a file's signature (section 12, domain
`KQ-FILESIG-1`, 220 bytes):

```
vector                          len  sha256(pre-image)
file-photo-with-tail            220  2ccf2f74d149e32fe479d5491ae5d5fe71e8d64e8e8d6b4cd1536e5f077b1275
file-one-packet-no-tail         220  889f115a48fd5f7e6f8c6dd8313d2b8f1ba96a628c73e1e86fa732167b52f489
file-utf8-name                  220  55f548b8fe3804a58dc7500d6148488340a5c489969cea90ced40118713995da
file-name-255-bytes             220  39d69817e2fbb942c298fafa2ade8ee9c384ce6149047d58b64b53622b70f9ad
file-size-above-32-bit          220  067e6ea66cbbf895a3d349091ba0f81fe8d63585543f1603156f347daac6aaa7
file-ts-above-32-bit            220  435d24448f7473961344e8239b8f36d3122b76353a63bcf42024461721af0655
file-zero-everything            220  05cf0aa17e1c539f04945531728c0366bbfeeedc64d72aa6b9b811d56fb5da15
```

and whole packets of sections 11 and 12: their bytes, with a fixed pattern (`0x40` to `0x7F`) in place of a
signature. The table gives the SHA-256 of the packet:

```
vector                          len  sha256(packet)
live-signature-basic             84  1e914b038a3e3ab389dc9b02d582b7b78519a70d59ce0b91d55bfdc52bcf5bf2
live-signature-ts-32-bit         84  577243e4e7081b14dc423a6f6922ab1dea368a94e3f4eec2be519adb03c6e9ae
file-signature-basic            144  b48099cd78ce2d0cc0abeee3c02ea2f5cfa643ce98f1b2555be491b3ec580594
file-record-signed              524  3d6b5e18c6d2ef01ea825babc5a8139827baa74745d077c574afedffd91cdff8
file-record-unsigned            524  9b5497664388cc3961b8a62d5cadf770bd9cea4a46714a80b4124260ed7d6b57
file-record-withheld            499  0829d97cce80df41e5410da5f21e135b7471eeb261232ab6d16e1e70702a4b41
holder-request-whole             44  24e90545ebde9cc803d240fa56a60b737f551ce93721ecfd57f5172d2df279c7
holder-request-chunks            60  da30b83a99907c0b34baa95bfdbc68f3139eb9e08117f0f05acb68090d408310
holder-request-256             1068  559eedaacd861cc0c5d60fc7b55489a0cee1ff5b1913493a331cd09081147722
```

The cap of the records of one serve (section 12, rule 4) is checked case by case against what the file writes by
hand: how many files of a case get a record with their tail, without one (`bare`), with it withheld, or
none:

```
case of the cap                files  records
serve-cap-few                      3  tail 2 bare 1 withheld 0 none 0
serve-cap-64-records              70  tail 64 bare 0 withheld 0 none 6
serve-cap-512-kib                 64  tail 42 bare 0 withheld 22 none 0
serve-cap-withheld-after          44  tail 42 bare 0 withheld 2 none 0
serve-cap-long-signed-only         5  tail 4 bare 0 withheld 0 none 1
serve-cap-by-time                 65  tail 64 bare 0 withheld 0 none 1
serve-cap-session                  3  tail 0 bare 1 withheld 2 none 0
serve-cap-session-64              66  tail 0 bare 0 withheld 64 none 2
```

Where a file's bytes come from (section 12, rules 6 and 7) is checked the same way, case by case against what the file
writes by hand: what a `02 54` asks of a file of so many chunks, whom the bytes are asked of now and with which packet
(the first is asked; none: the file stops), and what a member that holds another member's file answers. Unless a case
says otherwise, a source case is a row the relayer's record made, with the author and one more holder in the group,
and a serve case asks for the whole file of another member, an hour old, that nothing keeps from going, in a public
group; one in a private group (since 28 Dec 2026, NETWORK.md rule 74), one whose history for new members the holder
does not hold Visible, is asked by a member first seen there an hour before the file and not banned, for a file
written a week after the holder first ran with the condition of section 12 rule 7 for such a group;
`holder-serve-own-private-*` ask the author:

```
case                                outcome
holder-read-whole                   whole
holder-read-chunks                  0, 7, 5675
holder-read-past-the-file           3
holder-read-none-of-the-file        none
holder-read-byte-after              none
holder-read-257                     none
holder-read-short                   none
holder-read-bitmap                  none
source-relayer-first                relayer 02 54, author 01 14, holder-1 02 54
source-relayer-away                 author 01 14, holder-1 02 54
source-relayer-holds-not            author 01 14, holder-1 02 54
source-author-away                  relayer 02 54, holder-1 02 54
source-wrong-bytes                  author 01 14, holder-1 02 54
source-author-wrong-bytes           relayer 02 54, holder-1 02 54
source-silence                      author 01 14, holder-1 02 54
source-all-silent                   none
source-unsigned                     author 01 14
source-unsigned-author-away         none
source-eight-holders                relayer 02 54, author 01 14, holder-1 02 54, holder-2 02 54, holder-3 02 54,
                                    holder-4 02 54, holder-5 02 54, holder-6 02 54, holder-7 02 54
source-author-relays                author 01 14, holder-1 02 54
source-named-twice                  relayer 02 54, author 01 14, holder-1 02 54, holder-2 02 54
source-asked-stays                  author 01 14, relayer 02 54, holder-1 02 54
source-asked-silent                 author 01 14, holder-1 02 54
holder-serve-whole                  whole
holder-serve-to-the-group           none
holder-serve-own-file               author
holder-serve-own-file-to-the-group  none
holder-serve-no-signature           none
holder-serve-other-hash             none
holder-serve-a-day-old              none
holder-serve-almost-a-day           whole
holder-serve-private                none
holder-serve-deleted                none
holder-serve-restored               none
holder-serve-ending                 none
holder-serve-ended                  none
holder-serve-ends-later             whole
holder-serve-setting                none
holder-serve-busy                   none
holder-serve-second-whole           whole
holder-serve-third-whole            none
holder-serve-chunks                 chunks
holder-serve-chunks-first           none
holder-serve-chunks-join            joins
holder-serve-private-group          whole
holder-serve-private-group-seen-at  none
holder-serve-private-group-late     none
holder-serve-private-group-unseen   none
holder-serve-private-group-banned   none
holder-serve-private-group-pre-rule whole
holder-serve-private-group-rule-at  whole
holder-serve-private-group-visible  whole
holder-serve-public-group-unseen    whole
holder-serve-own-private-seen       author
holder-serve-own-private-unseen     none
holder-serve-own-private-seen-at    none
holder-serve-own-private-banned     none
holder-serve-own-private-pre-rule   author
holder-serve-own-private-visible    author
```

Since 23 Dec 2026 it also freezes the long request of docs/NETWORK.md C6 (rule 35), the request of 8 bytes with
`since` after it:

```
vector                          len  sha256(packet)
long-request-basic               16  31e1517cf39353b6997eb7d11b41f8a0ac2001ccbc938ac9e34758e7f5a0cbf4
long-request-since-above-32-bit  16  c08cbc5e7ff66dd6f5670120ef6cafb8a6c8620b878555e60194fd77ff203f41
```

and the cases of the long catch-up (rules 35, 36 and 38), checked the same way against what the file writes by hand:
how a server reads a request (`catchup-read`), what a serve sends (`catchup-parts`: the 130 minutes, `recent`, and
the long part, `long`), what its long part holds (`catchup-serve`: its texts, newest first, then the files whose
signed records it offers to the cap of section 12 rule 4), when and from when a client asks with the long form
(`catchup-since`, `catchup-start`), whom it asks and why it stops (`catchup-ask`), and which rows a client takes by
their age (`catchup-take`; `silent`: it never notifies). Their now is 23 Dec 2026 12:00 UTC. Unless a case says
otherwise, a row of a long part is a first-hand text the server can send signed, 200 bytes with its `02 02`, the
asker was first seen two days before, and `since` is a day back:

```
case                                outcome
catchup-read-plain                  plain
catchup-read-long                   long since now - 10800
catchup-read-15                     plain
catchup-read-17                     plain
catchup-read-short                  none
catchup-read-future                 plain
catchup-read-now                    long since now - 0
catchup-read-a-day                  long since now - 86400
catchup-read-past-a-day             long since now - 86400
catchup-read-top-bit                plain
catchup-parts-plain                 recent
catchup-parts-plain-within-20-s     none
catchup-parts-plain-after-20-s      recent
catchup-parts-long                  recent, long
catchup-parts-long-within-20-s      long
catchup-parts-long-again            recent
catchup-parts-long-after-30-min     recent, long
catchup-parts-long-within-both      none
catchup-parts-clock-back            recent, long
catchup-serve-newest-first          t1, t3, t2
catchup-serve-130-minutes           t1
catchup-serve-since                 t2
catchup-serve-unsigned              t1
catchup-serve-private               t1
catchup-serve-edited                t1
catchup-serve-second-hand           t1
catchup-serve-ending                t1
catchup-serve-askers-own            t1
catchup-serve-before-seen           t1
catchup-serve-never-seen            none
catchup-serve-files                 t1 | f1
catchup-serve-500-rows              500 texts, r001 to r500 | f1
catchup-serve-512-kib               374 texts, r001 to r374
catchup-serve-512-kib-exactly       374 texts, r001 to r374
catchup-since-no-rows               none
catchup-since-130-minutes           none
catchup-since-away                  since now - 8101
catchup-since-a-day                 since now - 86400
catchup-since-system                since now - 18300
catchup-since-private               since now - 18300
catchup-start-first                 yes
catchup-start-within-30-min         no
catchup-start-after-30-min          yes
catchup-start-same-since            no
catchup-ask-first-pair              m1 m2, answered
catchup-ask-next-pair               m1 m2 | m3 m4, answered
catchup-ask-at-60-s                 m1 m2, answered
catchup-ask-late-row                m1 m2 | m3 m4, answered
catchup-ask-three-pairs             m1 m2 | m3 m4 | m5 m6, three pairs
catchup-ask-known-online            m3 m4 | m5, no one left
catchup-ask-nobody                  no one left
catchup-take-fresh                  take
catchup-take-200-minutes            take, silent
catchup-take-201-minutes            drop
catchup-take-proved                 take, silent
catchup-take-proved-day             take, silent
catchup-take-proved-past            drop
catchup-take-record-proved          take, silent
catchup-take-record-unproved        drop
catchup-take-ahead                  take
catchup-take-further-ahead          drop
```

Since 26 Dec 2026 it also freezes the cases of the long catch-up of a private group (docs/NETWORK.md rule 74),
checked the same way: when and from when a client asks there (`private-since`, `private-start`), what a member serves
there (`private-serve`: its texts, newest first, and since 28 Dec 2026 the files whose signed records it offers to
the cap of section 12 rule 4, after a `|`), its first sight of the asker after what it saw of that key
(`private-sight`), which rows and records a client takes there (`private-take`) and which row taken ends a catch-up
(`private-answer`); the cases added for the records of files on 28 Dec 2026 have names of their own,
`private-record-serve` and `private-record-take`. Their now is that of the catch-up's cases. Unless a case says
otherwise, a serve answers the long form from a day back, from a member first seen two days before and not banned,
with first-hand texts it can send signed, 200 bytes each with their `02 02`, and first-hand files whose records go
signed; a row taken is a `01 02` 3 hours old whose `02 02` verified, from a member asked from a day back, 10 s after
the request:

```
case                                outcome
private-since-no-rows               none
private-since-60-s                  none
private-since-61-s                  since now - 361
private-since-130-minutes           since now - 8100
private-since-a-day                 since now - 86400
private-since-system                since now - 18300
private-since-private               since now - 18300
private-start-first                 yes
private-start-within-30-min         no
private-start-after-30-min          yes
private-start-same-since            yes
private-start-clock-back            yes
private-serve-newest-first          t1, t3, t2
private-serve-up-to-now             t1, t2, t3
private-serve-since                 t2
private-serve-plain                 none
private-serve-15                    none
private-serve-future                none
private-serve-past-a-day            t1
private-serve-unknown-privacy       none
private-serve-unsigned              t1
private-serve-private               t1
private-serve-deleted               t1
private-serve-edited                t1
private-serve-second-hand           t1
private-serve-ending                t1
private-serve-askers-own            t1
private-serve-kept-out              t1
private-serve-files                 t1 | f1
private-record-serve-recent         t1 | f1
private-record-serve-unsigned       t1 | f2
private-record-serve-before-seen    t1 | f1
private-record-serve-kept-out       t1 | f2
private-record-serve-askers-own     t1
private-record-serve-ending         t1
private-record-serve-after-texts    500 texts, r001 to r500 | f1
private-serve-before-seen           t1
private-serve-never-seen            none
private-serve-banned                none
private-serve-again                 none
private-serve-after-30-min          t1
private-serve-clock-back            t1
private-serve-500-rows              500 texts, r001 to r500
private-serve-512-kib               374 texts, r001 to r374
private-sight-first                 seen now - 172800
private-sight-quit                  seen now - 172800
private-sight-kick                  seen now - 86340
private-sight-removed               seen now - 86340
private-sight-ban                   seen now - 86280
private-sight-banned-since          none
private-sight-never                 none
private-take-asked                  take, silent
private-take-fresh                  take
private-take-at-60-s                take, silent
private-take-after-60-s             drop
private-take-unproved               drop
private-take-not-asked              drop
private-take-file                   drop
private-take-record                 take, silent
private-record-take-fresh           take
private-record-take-unproved        drop
private-record-take-not-asked       drop
private-record-take-after-60-s      drop
private-record-take-before-since    drop
private-take-at-since               take, silent
private-take-before-since           drop
private-take-ahead                  take
private-take-further-ahead          drop
private-answer-fresh                yes
private-answer-old                  yes
private-answer-public-fresh         no
```

Векторы **не случайные** — каждый изолирует конкретную ошибку:

| вектор | что ловит |
|---|---|
| `empty-text` | реализацию, которая не хэширует пустое тело или подставляет null |
| `utf8-multibyte` | платформу, которая хэширует UTF-16 (нативные строки Java/Swift) вместо UTF-8 |
| `ts-above-32-bit` | **усечение до 32 бит** — текущий формат передаёт только младшие 4 байта таймстампа, а подписывается все 8; ошибка проявится только здесь |
| `ts-max-u64` | реализацию со **знаковым** 64-битным таймстампом — она завернётся в отрицательное |
| `zero-author-key` | обработку all-zero ключа как «поле отсутствует» |

Длина pre-image фиксирована (121 байт для истории, 89 для объявления) независимо от длины
сообщения — **текст хэшируется, а не встраивается**. Проверка: `python3 ngc_histsync_vectors.py --check`.

**Если формат когда-нибудь меняется — эти дайджесты перегенерируются тем же коммитом, что меняет
формат, и вместе с ними поднимается версия протокола.** Молча разошедшийся вектор означает, что
одна из трёх платформ уже подписывает не то.
