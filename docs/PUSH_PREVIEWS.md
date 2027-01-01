# Push previews, reaction pushes and group message wakes (v1, Khandaq 0.2.64; group messages 0.2.69)

A wake push can carry a **preview** of the event that caused it: the text of a message, or the fact
that it is a voice message, a video, a photo or a file, or a reaction to one of your messages. The
preview is encrypted on the sender's device for the recipient's device. The relay, Google (FCM) and
Apple (APNs) carry an opaque string and never hold a key that opens it.

Reactions now wake the recipient too: adding a reaction to a contact's message while that contact is
offline sends one wake with a reaction preview. In groups this works when the message's author is
one of your contacts (see "Group presence"); a group member who is not a contact has no push
address you could use.

Group messages wake too (0.2.69): a message to a group wakes the members who are the sender's
contacts and are away, when they asked for it with packet 190/03 (see "Group message wakes"). A
member who is not a contact of the sender is not woken, for the same reason.

Every client also shows a local notification when someone reacts to **your** message, in a direct
chat or in a group, whenever the reaction arrives over Tox.

Nothing here changes the wake request signature (`token \n sender \n ts`), the capability check, or
what a client without previews does. A recipient that never published a preview key gets the same
generic "Khandaq / New message" wake as before.

## Keys

**Master key `M`** — 32 random bytes per installation, created by the recipient's app on first use
and kept where the push-handling code can read it while the device is locked after the first unlock:

| Platform | Store |
|---|---|
| iOS | Keychain generic password, service `org.khandaq.push.preview`, account `master`, access group `<AppIdentifierPrefix>org.khandaq.messenger` (shared with the notification service extension), `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` |
| Android | app-private SharedPreferences `khandaq_push_preview`, key `master` (64 lowercase hex) |

**Per-contact key** for the contact with Tox public key `P` (32 raw bytes):

    K = HMAC-SHA256(key = M, message = "khandaq push preview key v1" || P)

The label is ASCII without a terminator. Deriving `K` instead of storing one per contact means the
receiving side needs only `M` and the sender's public key, which every wake already carries.

**Distribution** — lossless custom packet **190 (0xBE)**, subtype **0x01**, version **0x01**:

    BE 01 01 <K: 32 bytes>            (35 bytes)

* Sent to a friend in the same places as packet 181 (the push URL): when the friend comes online,
  and when the push token changes. Only by a device that has a push token and can decrypt previews
  (Android: API 28 or later, for ChaCha20-Poly1305).
* The receiver keeps one `K` per friend and replaces it on every new packet. Any other length or
  version is ignored. Deleting a friend deletes their `K`.

| Platform | Where a received `K` is kept |
|---|---|
| iOS | Keychain generic password, service `org.khandaq.push.preview.peer`, account = friend public key (64 uppercase hex), `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, app's own access group |
| Android | SharedPreferences `khandaq_push_preview_peers`, key = friend public key (64 uppercase hex), value = `K` (64 lowercase hex) |
| Desktop | the friend's entry in the profile's file, beside their alias, note and push address: `pushPreviewKey` (64 lowercase hex), encrypted exactly when the profile is (since 15.12.2026) |

On every client `K` goes with the friend (deleted or blocked), never into a backup, and no log names it or any part
of it. A client takes packet 190 only from a friend; from anyone else it is dropped. Clients that do not know packet
190 ignore it (as every client did before it), so the packet can be sent to everyone.

## Preview plaintext

A compact UTF-8 JSON object, at most **900 bytes**. Receivers ignore fields they do not know. Every field of a
preview is in the table below, those of an album, of a forwarded file and of a topic too.

| Field | Type | Meaning |
|---|---|---|
| `v` | int | `1` |
| `k` | string | `text`, `voice`, `video`, `photo`, `file`, `reaction` or `call` (see "A call") |
| `b` | string, optional | `text`: the message (first 140 characters). `file`: the file name. `reaction`: the reacted message when it is text (first 80 characters). Absent for `voice`, `video`, `photo`, `call`. |
| `rk` | string, `reaction` only | kind of the reacted message: `text`, `voice`, `video`, `photo`, `file` |
| `e` | string, `reaction` only | the emoji |
| `n` | string, optional | the sender's own display name (first 48 characters) |
| `g` | string, group events only | the group's name as the sender sees it (first 48 characters) |
| `gid` | string, group events only | the group's chat id, 64 uppercase hex |
| `gp` | string, a group text without `h` only | the sender's public key in that group, 64 uppercase hex (a text that waits, see "Group message wakes") |
| `m` | int, a group text, a file whose caption goes in the fields of its BEGIN, or the wake of an album in a group | `1` when the text's mention block, or that of the file's or the album's caption (docs/LARGE-FILES.md 11.4, [DESIGN-media-albums.md](../DESIGN-media-albums.md) 5.6), lists the key of the woken contact's member in that group; absent otherwise, and in the wake of an album forwarded. With Only when someone mentions you on, the receiver alerts for a group preview only with it (docs/DESIGN-group-mentions-hidden.md section 4) |
| `ts` | int | sender's clock, unix seconds |
| `h` | string, optional | event key, for de-duplication on the recipient (below) |
| `al` | string, the wake of an album only | the album's id, 16 lowercase hex ([DESIGN-media-albums.md](../DESIGN-media-albums.md) 5.6) |
| `an` | int, with `al` | how many items the album holds, 2 to 20 |
| `av` | int, with `al` | how many of them are videos, 0 to `an` |
| `ac` | string, optional, with `al` | the album's caption, first 140 characters, cut as `b` |
| `fn` | string, optional | the wake of a forwarded file (one whose id is the forward tag of a file, a circle forwarded, item 0 of an album forwarded): whom its line names: the person its outer header names, without the group a header may add ([DESIGN-forward-multi.md](DESIGN-forward-multi.md) 5.1), first 48 characters as `n`; `""` for a line that names nobody |
| `fc` | string, optional, with `fn` | the words of the line after its header, a picture's caption, first 140 characters, cut as `b`; an album's are its `ac` |
| `tid` | string, a group event in a topic only | the topic id where the event stands on the sender's device, 16 lowercase hex ([DESIGN-group-topics.md](DESIGN-group-topics.md) 12.10); absent in General |
| `tt` | string, optional, with `tid` | the topic's title as the sender holds it, first 48 characters as `n`; absent when it holds none. The receiver takes the title it holds for `tid` first |

Truncation never splits a character: cut on whole user-perceived characters (iOS `Character`,
Android `BreakIterator`/code points — never inside a surrogate pair), then add nothing (no "…").

**Over 900 bytes** (15.12.2026): the sender drops `tt` whole first (24.12.2026), then `fc` whole, then `ac` whole,
then cuts `b` shorter, then `g`; `n`, `fn`, `tid` and `k` are never cut. A preview that still does not fit is not
sent (the wake goes without one).

**Kinds from a file** (sender side): `voice`: the file name is a voice note's by the one rule of every
client (`.file.m4a` at the end, design/DESIGN.md "Files, voice and calls on the phone"); `video`: the
extension is one of `mp4 mov m4v webm mkv 3gp avi` or the platform reports a video type: on Android a
`video/*` MIME type the phone's table gives the name (asked by `URLConnection`, then by `MimeTypeMap`), on
iOS (since 28.12.2026) a type of the extension that conforms to `public.movie` and not to `public.audio`;
`photo`: one of `jpg jpeg png gif heic heif webp avif` (avif since 12.12.2026, LARGE-FILES.md 11.1), by its
extension alone; otherwise `file`.

What the two platforms report differs (28.12.2026: iOS 26.5 by a probe of 196 extensions on a simulator,
Android by the MIME tables of its framework, API 34 and API 28). Past the list, a video on both:
`3gpp 3g2 3gp2 mpg mpeg mpe qt ts m2v dv dif flv f4v fli wm wmv wmx wvx`; on iOS alone:
`rm rmvb mxf f4a f4b f4p m15 m75 mpg4 sdv vfw`; on Android (API 34) alone: `asf asx`, audiovisual content
to iOS and no movie, and 25 extensions iOS has no type for (`3gpp2 m2ts mts ogv mng mxu` among them).
API 28 names 20 fewer, `3gp2 f4v flv m2v` among them: a video on iOS, a file on Android 9. On iOS 26.5
none of the 196 is both a movie and audio (an m4a is audio alone); `mkv`, which iOS has no type for, is a
video by the list.

**Event key `h`**, identical on both ends so the recipient can match a push, and the row it put in
its chat ("A text's preview in its chat"), to the message that arrives later over Tox:

* text: `t:` + msgV3 hash (64 uppercase hex); omitted when the message has none
* file: `f:` + the Tox file id (64 uppercase hex)
* reaction: `r:` + the reaction anchor (uppercase hex, as on the wire) + `:` + the emoji
* group text: `gt:` + the message id (8 uppercase hex, big-endian) + `:` + the sender's public key in
  that group (64 uppercase hex); omitted for a text that waits on the sender's device, which has no
  message id yet and carries `gp` instead (see "Group message wakes")
* group file: `gf:` + the file's 32-byte hash (64 uppercase hex), the one a reaction to it anchors on

A file queued for an offline friend takes its Tox file id when it is queued, not at its first offer
(the offer reuses it), so the wake for it can already name the event the recipient later matches.
In a group the reaction anchor is the 32 bytes of the packet: the message id big-endian followed by
28 zero bytes, or the file's 32-byte hash.

## Encryption

ChaCha20-Poly1305, IETF variant (RFC 8439): key `K`, a fresh random 12-byte nonce per preview,
associated data = ASCII `khandaq push preview v1`.

    preview = base64url_without_padding( 0x01 || nonce (12) || ciphertext || tag (16) )

A preview is at most 1400 characters.

**Event id** for the relay (`pid`): 32 lowercase hex characters, the same for every retry of one
event and unpredictable to the relay:

    pid = lowercase_hex( HMAC-SHA256(K, "khandaq push event v1" || h) )[0:32]

When an event has no `h`, the sender uses 32 random hex characters, generated once per event and
reused by that event's retries.

## The wake request

`POST /wake` gains two optional fields, sent together or not at all:

    {"token": "...", "sender": "<64 hex>", "cap": "...", "preview": "<base64url>", "pid": "<32 hex>"}

`sender` is required whenever `preview` is present, because the recipient derives `K` from it. The
HMAC pre-image is unchanged; the new fields are not signed (a preview that was tampered with fails
authentication on the recipient's device).

## Relay

* A `preview` that is not 24–1400 characters of `[A-Za-z0-9_-]`, a `pid` that is not
  `^[0-9a-f]{32}$`, or a missing `sender`: both fields are dropped and the request is an ordinary
  wake. The relay fails toward delivery, never toward refusal.
* A request with a preview is de-duplicated by **(token, pid)** instead of by token:
  * the same pid within `PUSH_COALESCE_SECONDS` (45 s): coalesced, nothing sent;
  * the same pid seen in the last `PUSH_PREVIEW_REPEAT_SECONDS` (6 h): sent as a **silent repeat**
    (no alert, so the retry still wakes the device without a second banner);
  * otherwise a **preview push**, within a per-token budget of `PUSH_PREVIEW_PER_MIN` (20) preview
    pushes per 60 s. Over the budget the request falls back to the ordinary token-coalesced wake.
* Preview push (FCM v1):
  * `data`: `wake=1`, `sender_pubkey`, `khq_pv` (the preview), `khq_pid`
  * `android`: priority HIGH and **no notification block** — a data-only message, so the app's own
    `FirebaseMessagingService` runs even in the background and draws the notification itself
  * `apns`: `apns-push-type: alert`, `apns-priority: 10`, `apns-collapse-id: <pid>`; `aps` = the
    usual fallback alert ("Khandaq" / "New message"), `sound`, `mutable-content: 1`,
    `content-available: 1`. The notification service extension replaces the fallback text.
* Silent repeat: `data` = `wake=1`, `sender_pubkey`, `khq_pid`, `khq_rep=1`; Android data-only HIGH;
  APNs `apns-push-type: background`, `apns-priority: 5`, `aps` = `{"content-available": 1}`.
* The relay never logs `preview` or `pid`.

## Recipient

**iOS notification service extension.** When `userInfo` has `khq_pv` and `sender_pubkey`: read `M`,
derive `K`, decrypt, parse. On success, and when the user allows previews, set the title and body
(below), `threadIdentifier` = `gid` or the sender key, and copy `h` to `userInfo["khq_ev"]`. On any
failure keep the relay's fallback text. A group event also copies `gid` to `userInfo["khq_gid"]`, and
tapping its notification opens the group rather than the chat with the contact who sent the wake.
The extension cannot read the app's settings, so the app mirrors two of them into the Keychain
(service `org.khandaq.push.preview`): account `show`, the "show message preview" setting (`1`/`0`;
missing means `1`), and account `lang`, the app's language (`en`, `ru`, `ar` or `zh`; missing means
the phone's language when the app speaks it, else English). The app's own notification of a message
or a reaction is skipped when a delivered notification already carries its event key in `khq_ev`,
or, for a group text, its mark in `khq_tm` (see "Group message wakes"). A text's preview of a person is
also kept for the app, which puts it in its chat ("A text's preview in its chat").

**Android `FirebaseMessagingService`.**
* `khq_pv` present: decrypt; on success keep a text's preview of a person for its chat ("A text's
  preview in its chat"), then post the notification on the chat's own notification id (so the
  message arriving later over Tox updates it rather than stacking a second one), unless that chat is
  open in the foreground, then nudge Tox as today. On failure: the existing `WakePush` path.
* `khq_rep=1` without `khq_pv`: nudge only, never the generic "A contact is trying to reach you".
* Remember the event keys shown from pushes for 30 minutes; the Tox path skips its own alert for an
  event key already shown (it may still update the notification silently).

**Both.** A wake whose preview no key of the phone opens, or that has none, is shown by WAKE.md 2.1 P9 on a phone with
a second space. A preview older than 48 hours (`ts`) is shown as the fallback text. `notification
_show_content` (Android) / "show message preview" (iOS) off → title = the sender (or group) name,
body = "New message" / "New reaction".

| Event | Title | Body (en) | Body (ru) |
|---|---|---|---|
| text | `n` | `b` | `b` |
| voice | `n` | 🎤 Voice message | 🎤 Голосовое сообщение |
| video | `n` | 🎬 Video | 🎬 Видео |
| photo | `n` | 📷 Photo | 📷 Фото |
| file | `n` | 📎 `b` (or 📎 File); 🎤 Voice message where `b` is a voice note's name, 📎 File where it says nothing | 📎 `b` (или 📎 Файл); 🎤 Голосовое сообщение or 📎 Файл, as in English |
| reaction on text | `n` | Reacted `e` to "`b`" | Реакция `e` на «`b`» |
| reaction on voice/video/photo/file | `n` | Reacted `e` to your voice message / video / photo / file | Реакция `e` на ваше голосовое сообщение / видео / фото / ваш файл |
| reaction, nothing known | `n` | Reacted `e` to your message | Реакция `e` на ваше сообщение |
| a forwarded file (`fn`) | `n` (in a group `g`, body after `n: `) | the file's body, then "Forwarded from `fn`" ("Forwarded" for `""`) on the next line, then `fc` on the next | the file's body, then «Переслано от `fn`» («Переслано» for `""`), then `fc` |
| group reaction | `g` | `n`: + the reaction body | `n`: + текст реакции |
| call | `n` | Incoming call | Входящий звонок |
| call, more than 90 s after its `ts` | `n` | Missed call | Пропущенный звонок |

A `file` whose `b` is a voice note's name (the one rule of every client, "Kinds from a file") says Voice message, and
one whose `b` says nothing to a person says File: none, a size ("1234 bytes"), a voice note's own name or a path to
one, a hash or an id of 32 hex digits or more, a name longer than 48 characters with "_" in it (Android
`NameRules.isInternalFileName`, iOS `PushPreviewText.isInternalFileName`; inbox #141, 19.12.2026: a member's voice
note was told as "📎 cff1995f235303b88c4ef..."). Android since #1870, iOS since 19.12.2026.

A missing `n` falls back to the contact's local name if the platform has it, else "Khandaq". Arabic
and Chinese follow the same table in the app's wording for those languages.

### A text's preview in its chat

Task 57 (NOT-06), 01.01.2027: a person's texts, on Android and iOS. A preview used to draw a notification and nothing
else. The chat showed nothing until the message came over Tox, which needs its sender online at the same time, so a
person who opened the chat from the notification found nothing there once the sender had gone offline or closed the
app. Now a text's preview also puts the text in its chat, as a **row from a push**, and the message takes that row when
it comes over Tox: one row, never two. A group's texts do not yet; the desktop gets no push.

**Which previews.** One this device opens with its main space's key, from a contact on its list of allowed senders (a
contact removed or blocked is not on it), of `k` = `text` to a person (no `gid`, no `gp`), with `h` = `t:` or without
`h`, whose `b` says something, at most 48 hours old by `ts`. Nothing else puts a row, and everything notifies as
before: voice, video, photo, file, an album, a forwarded file, a reaction, a call, anything of a group or of the second
space (WAKE.md 2.1 P9). The level of notifications (Off included), a muted chat and the chat on the screen change what
a notification shows, not what a chat holds.

**Who can put a row.** Only the contact `sender_pubkey` names, and only in their own chat: a preview opens only with
the `K` this device gave that contact over Tox (190/01), and ChaCha20-Poly1305 refuses anything else, so the relay, FCM
and APNs can neither make a row nor change one. The row names its sender as the chat does, never by `n`.

**Where a preview waits for its chat**: as it came, still sealed, with its sender's key and the moment it came, under
its `khq_pid`; at most 128, the one that came first goes first.

| Platform | Where it waits | When it goes into its chat |
|---|---|---|
| Android | app-private preferences `khandaq_push_rows`, written by `FirebaseMessagingService` before it looks at a call, a mute, the level or the chat on the screen; nothing while the second space runs | at once when the main space's profile is open, else as it next opens (`ProfileStore`), before Tox starts and before a chat draws a row |
| iOS | the Keychain of this device, written by the notification service extension whatever it shows: service `org.khandaq.push.rows`, account the `khq_pid`, in the group it shares with the app, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` | as the main space's session starts, each time the app comes to the front, and at once for a push the app is handed itself, in front or woken behind |

A preview leaves where it waited once it went into its chat or was dropped; one of a contact since removed or blocked
does not open and is dropped. All go when the profile is deleted, and on iOS with Erase everything; on Android a deleted
contact's go at once. iOS drops what waited more than 49 hours as a session starts, and at the first start after the app
is installed what waited from before the install, as a Keychain item outlives the app; an update keeps what waited. None
goes to another phone: Android keeps it out of every backup and transfer of the device, and on iOS it is a Keychain item
of this device only, which no other device restores from a backup and no transfer takes. None is logged, and the words
of a text are never written in the clear outside the profile.

**The row.**

1. **Words.** `b`, as the chat shows a text. The sender cuts `b` at 140 characters, or shorter to fit 900 bytes, and
   adds nothing, so the row is **cut** when `b` has 140 characters as the sender counts them or the plaintext has more
   than 836 bytes (within 64 bytes of the limit, where a cut may have happened), else whole. `b` holds no reply's
   header and no mention block, so the row shows no quote; its message does.
2. **Look.** The bubble of a text that came, with the clock of a message on its way beside its time. A cut row ends
   with an ellipsis and, under it, "The rest comes when <name> is online", in each of the app's languages. Its menu
   offers Copy alone, and it takes no reaction and no reply by a swipe until its message takes it.
3. **Time.** `min(ts, came)`: the second its preview says, never later than it came (MESSAGE-TIME-AND-EDITS.md 2.4).
4. **Key.** With `h` = `t:` the row holds that hash as its msgV3 id; without `h`, only its words.
5. **Counts.** An unread message once, from when it goes in, as a text that comes then: in the chat list, the badge and
   the unread line.
6. **Nothing goes back for it.** No receipt, no read receipt (189), no reaction, and it is never the anchor of a read
   receipt: its sender still holds the message, and a receipt would say it arrived.
7. **Its sound.** None where its push showed a notification: the push alerted already. Where the push showed
   nothing, the row sounds once as it goes in, as its message would sound coming then and by the same rules
   (SOUNDS.md rules 1 and 3, a chat muted and the level of notifications included): on Android when its chat is
   open on screen, on iOS when the app is in front. A push reaches the iOS app in front two ways; the first puts the
   row in and sounds, the other finds the row and is silent. iOS keeps the row it put in ready to sound for at most
   60 seconds; if its notifications see the row only later, it stays silent. The message that takes a row sounds
   for nothing. A wake of the app does not count a row as its sender's message coming (iOS `PushWakeWatch`).
8. **Auto-delete.** Its end is that of a message without an end of its own (AUTO-DELETE.md section 6, rule 6), counted
   from its time; a row past its end does not go in.
9. **Backup.** A backup never holds it (PROFILE-BACKUP.md section 5).

**One row, never two.** A preview puts no row when:

1. its chat holds a row with its hash, whatever the direction;
2. its key, `t:` and the hash or, without `h`, its `khq_pid`, was taken in the last 49 hours (48 hours of `ts` and an
   hour for clocks that differ): by a text that came over Tox, by a delete for everyone from its sender (187), or by a
   preview of it that went in or was dropped. So no row comes from a push after its message, also once that message
   was deleted here, nor again from the relay;
3. it has no `h`, and a text of its sender that came over Tox said its words. That uses the mark up, so that the next
   preview that says the same is a row again.

The relay's silent repeat carries no preview. Two texts with the same words and no `h` make two rows, which their
messages take oldest first. Opening a chat again puts nothing in.

**Its message takes it.** A text of that contact that comes over Tox takes the row that holds its hash, else the
oldest row of that sender whose words it says: the row's words on one line are the text's first 140 characters on one
line, as the chat shows them or as they came; a cut row's words are their start. So a text sent again under a new hash
with the same words is still one row. The text stands where a text that came then stands (MESSAGE-TIME-AND-EDITS.md
2.4.3), with its own words, time, hash and end, and keeps what the person had of the row: read or unread, no second
unread, no second notification or sound whatever window the marks keep, no second line in the chat list. Its receipts
go as for any text. Android deletes the row and stores the text; iOS writes the text into the row.

**A row whose message does not come** goes, without a word, 2 minutes after a text of its sender with a later time
came over Tox: its text was deleted or changed while it waited, or had no `h` and its words came otherwise. A
contact's texts go in the order they were written (LONG-TEXTS.md 4.1). Until then it stays as long as the chat's timer
allows, however long the sender is away. A delete for everyone (187) of its hash takes it as it takes any row.

**What the senders do.** iOS: `ts` of a text's preview is the text's own second, as Android and the desktop send it;
until 01.01.2027 it was the moment the wake went. Android: a waiting text goes under one id, the same at every attempt
and in every wake, so each of its wakes carries `h`; a delete for everyone of a text that never left, or Cancel of it
in the In transit tray, names that id and goes as the delete of a text that went goes.

### A call

Task 18, R1 and R2 ([DESIGN-spaces.md](DESIGN-spaces.md) 9.4). A call to a contact whose phone is asleep (or whose
space is locked, and so offline) cannot ring: a Tox call needs both sides online. The caller's app offers Wait and
call (CALL-02) and wakes the phone; with `k` = `call` the wake says "Incoming call" instead of "New message". A phone
can also sleep while its contacts still see it online, for the seconds an app put in the background keeps its link:
a call to it rings nowhere, so a call that starts to someone online wakes their phone once as well (WAKE.md W10).

* Plaintext: `{"v":1,"k":"call","n":"<caller's own name>","ts":...}`, `ts` the time the wake goes. No `b`, no `h`
  (a call has no id a later Tox event could match), so its `pid` is random, once per call and reused by that call's
  retries: every wake of one Wait and call; no group fields (group calls do not wake).
* Who sends it (since 15.12.2026, R2's calls): each wake of the plan whose newest thing is Wait and call (a newer
  text's wake shows the text), and the one wake of a call that starts while the contact is online (WAKE.md W10),
  each when the contact's `K` is known; without `K` such a wake goes as before, with no preview.
* The recipient shows it by the level of its space (DESIGN-spaces.md 9.2, the `call` rows of the "notify"
  vectors of `tools/spaces/spaces_vectors.json`): nothing at Off; at No text and Normal the caller (as the table
  above) and "Incoming call"; at No sender name "Khandaq" and "Incoming call". It is an ordinary notification on
  the chat's place: never a ringing screen, a full-screen intent, CallKit or an Answer button. Opening it opens the
  chat; the call connects only if the caller is still waiting when the app comes online.
* A call's wake asks the relay for an hour (`"ttl":3600`, WAKE.md section 4): a push service drops it once the
  phone has been out of reach that long. One that comes more than 90 s after its `ts`, by the recipient's clock as
  it comes, is a missed call: "Missed call" in place of "Incoming call", the rest as above (nothing at Off). It
  waited in the push service while the phone was out of reach, and says what happened rather than call; the 90 s
  hold the clocks of two devices apart.
* A call's wake from a contact whose call already rings or goes on in the app shows nothing: the call is there.
  Android always; iOS while the app is in front (behind it, the system shows the alert before the app can say).
* A client before R1 does not know the kind, cannot read the preview and shows the relay's generic text, which is
  what a call's wake showed until then; that is why the phones accept it (R1) before any sends it (R2).

## Who sends a preview, and when

| Event | Sender behaviour |
|---|---|
| Direct text or file to an offline friend | the existing wake (same triggers and retries) now carries a preview when the friend's `K` is known. The desktop keeps no queue of files for someone offline: a file of its wakes once, with a preview, when its transfer was cut and waits for them (a moment later, if they are still away) |
| Reaction **added** to a friend's (incoming) message while the friend is offline | **one** wake with a reaction preview; no retry loop. Removing a reaction never wakes |
| Reaction added to a group message whose author maps to an offline contact | one wake to that contact with a group reaction preview |
| Text or file to a group | one wake to each away contact who is a member and listed the group in its 190/03 set (see "Group message wakes"); no retry loop |
| Calls | since 15.12.2026 (R2's calls; the phones read it from R1) the wakes of Wait and call (while it is the newest thing that waits), and one wake of a call that starts while the contact is online (WAKE.md W10), carry `k` = `call` ("A call") when the friend's `K` is known; a group call wakes nobody |
| Self-wake, capability registration | unchanged, no preview |
| The line of a forwarded file ([DESIGN-forward-multi.md](DESIGN-forward-multi.md) 5.1) | **no** wake of its own: the wake of its file carries `fn` and `fc` (15.12.2026, Android and iOS), as an album's caption wakes nobody and its item 0 carries `ac`. A line too long for one message goes without its tag and wakes as any text. The plan of a contact's wakes (docs/WAKE.md W1) counts the line as any text that waits, as it counts an album's caption: a wake of the plan whose newest waiting text is the line shows it as that text. The desktop's wake of a forwarded file carries neither field (phones first, 15.12.2026); its line wakes nobody, as before |

A reaction wakes only a friend whose `K` is known: a friend on a client without previews would see
the generic "New message" for something that is not a message, so it gets no wake for a reaction and
sees it when it next comes online.

## Group presence (packet 190, subtype 0x02)

To wake the author of a group message, the reacting device must know which contact owns that group
peer key. Peer keys are per group, so each phone tells its friends — and only its friends — a hash
per group:

    hash = SHA-256("khandaq group presence v1" || chat_id (32) || own_peer_pk_in_that_group (32))[0:16]
    BE 02 01 <n: 1 byte, 0..64> <n × 16-byte hashes>

* Sent to a friend when the friend comes online (with 181 and 190/01), and to all online friends
  after joining or creating a group. It lists every group with a known own peer key; it replaces
  the set stored for that friend. More than 64 groups: the first 64.
* A friend who is not in a group cannot learn anything from its hash, because it needs that group's
  peer key. A friend who is in the group learns which member you are — which they could ask you.
* The reacting side computes the hash for (group chat id, author peer key) and wakes the friend
  whose set holds it, when that friend is offline. iOS and Android do not, for an author whose key a
  group message leaves out as one that has left or was removed (below).

| Platform | Where a friend's set is kept |
|---|---|
| iOS | `UserDefaults.standard`, key `khandaq.groupPresence.<friend pubkey>` → array of 32-hex strings |
| Android | SharedPreferences `khandaq_group_presence`, key = friend pubkey, value = comma-joined 32-hex |
| Desktop | the friend's entry in the profile's file: `groupPresence`, comma-joined 32-hex (since 15.12.2026) |

The desktop has no push: it sends none of 190/01, 190/02 and 190/03 and is never woken. Since 15.12.2026 it takes
them from its friends' phones and wakes them as a phone does: a text's wake with its preview, a reaction, a group's
message (below).

## Group message wakes (packet 190, subtype 0x03)

A message to a group wakes the members who are the sender's contacts and are away, as a direct
message wakes an away contact. Each device tells each friend which of its groups may wake it:

    BE 03 01 <n: 1 byte, 0..64> <n × 16-byte hashes>

Each hash is the group presence hash of one group (the 190/02 formula, with this device's own peer
key in that group). For friend F the set lists every group with a known own peer key, except:

* a group muted on this device (Android `GroupDB.notification_silent`, iOS
  `OCTChat.groupNotificationsSilent`);
* a group in which this device muted F's member, that is, the hash of the muted member's key in that
  group is in F's stored 190/02 set (Android `group_notification_silent_peer`, iOS
  `OCTGroupPeer.peerNotificationsSilent`);
* a group in which this device hides F's member's messages (GRP-09, docs/DESIGN-group-mentions-hidden.md
  section 3.3), found the same way.

More than 64 groups: the first 64. The set replaces the one stored for that friend.

**When it is sent**

* to a friend with 190/02: when the friend comes online, and to every online friend after a group is
  joined or created;
* to a friend right after a 190/02 from that friend is stored, since the second exception needs it;
* to every online friend a little after a group is muted, unmuted or left, or a member is muted,
  unmuted, hidden or shown again.

| Platform | Where a friend's set is kept |
|---|---|
| iOS | `UserDefaults.standard`, key `khandaq.groupWake.<friend pubkey>` → array of 32-hex strings |
| Android | SharedPreferences `khandaq_group_wake`, key = friend pubkey, value = comma-joined 32-hex |
| Desktop | the friend's entry in the profile's file: `groupWake`, comma-joined 32-hex (since 15.12.2026) |

The set goes with the friend (deleted or blocked), as the presence set does. A friend that never sent
190/03 (a client before 0.2.69) is never woken for a group message: it could not tell a muted group
from another, and it has not said it handles a group message preview.

**Who is woken.** When this device sends a message to group G (a text when `tox_group_send_message`
returns its id, a file when its first offer goes out, either one at once when it has to wait, below), it
takes each member key it knows in G (the members there now and the saved ones, not a key that has
left or was removed), computes the presence hash of G and that key, and wakes contact C when all of
these hold:

1. C's 190/03 set holds the hash, and no other contact's 190/03 set holds the same hash (two claimants:
   one replayed the other's, and neither is woken);
2. that member is not connected in G now (a member who is gets the message over Tox);
3. C is offline;
4. C's `K` and push address are known;
5. for a file of ours in a private group whose first sight decides for it (DESIGN-ngc-signed-history-sync.md
   section 12, rule 7), and for its caption: that member is one the file goes to, first seen in G before
   the file and not banned (Android, 28.12.2026; iOS, 29.12.2026). On iOS this condition goes for the wake
   of the caption as the first sight decided for the send of that file in that run of the app, however the
   privacy of G reads as the caption goes: from the time it was found to decide for the file, or the file
   was offered to its members alone, and not once the file was offered to G after that (29.12.2026).
   On Android so too (30.12.2026): from an attempt of the send of that file that the first sight decided
   for, and not once an attempt of it began after that where it no longer decides; the run keeps this for
   512 files at most, and at the 513th it forgets them all.

Three seconds later conditions 2 and 3 are checked again, then **one** wake goes with the preview:

* `k` and `b` as for a direct message of the same kind;
* `n` the sender's own name;
* `g` the group's name as the sender sees it;
* `gid` the group's chat id;
* `h` the group text or group file event key; for a text that waits, no `h` and `gp` instead.

No retries: C's app brings the message by the group's history sync when it connects. Each toxcore
message is one message here: a long text that goes in several parts wakes once per part, each part
with its own event key.

A member removed from G while this device was offline is not known here as removed, since no exit of
theirs reached it, and their contact may still be woken.

**A caption in the fields of a BEGIN** (a contract of 29.12.2026 that no client writes yet,
docs/LARGE-FILES.md section 11.4). The caption of a file that condition 5 is for, and the line of a
forward of it, go in the fields of the file's BEGIN and wake nobody of their own. The wake of the file
(of an album, the one wake of its item 0), which goes only as condition 5 says, carries `ac` and `fc` as
before, and `m` by the caption's mention block; the wake of a single photo or video carries no word of
its caption: it says only its kind.

**A text that waits.** A text that cannot go yet, because nobody else is connected in G or G is not
connected, waits on the sender's device until a member is there (Android
`send_group_text_message_resilient`, iOS `-sendMessageToChat:text:type:successBlock:failureBlock:`).
That is the usual case of a small group whose members are away, so the wake goes as the text begins to
wait, under the same conditions (with nobody connected in G, condition 2 holds for every member). Its
preview has no `h`, since toxcore gives the text its id only when it goes, and carries `gp`, the
sender's key in G. When the text goes later, nobody is woken for it again. A wake that cannot go at
that moment (the sender's device has no internet) is not tried again: the text reaches the members by
Tox when one is there together with the sender, as before 0.2.69.

**A file that waits.** A file that has nobody to go to (nobody else connected in G, or G not
connected) waits on the sender's device the same way (Android `NgcGroupFileTransfer.waitForMember`,
iOS the pending branch of `-sendFileAtPath:toChat:moveToUploads:successBlock:failureBlock:`), and wakes
as it begins to wait. Its hash is known from the start, so its preview carries `h` = `gf:` as at a
first offer. A file wakes once per run of the app: its first offer, when a member is there, wakes
nobody again. A file that waited across a restart of the app may wake again at its first offer, and
the recipient knows it by its event key.

No wake goes for:

* a private message to one member;
* an edit;
* a row brought by history sync;
* a text that waited, when it finally goes: it woke when it began to wait. A text queued by a client
  before 0.2.69 wakes nobody;
* a file that waited, at its first offer in the same run: it woke when it began to wait.

**The recipient** shows it as any group preview: title `g`, body `n: ` + the body. Android drops it, as
it drops any preview, when the group is muted, notifications are off or the group is on screen. A group
message that arrives over Tox computes the same event key, and the app skips its own alert when a push
already showed that key, as for a direct message. That holds for a row the history sync brings as well,
where a client still alerts for one that is recent enough (Android); the others keep such rows silent
(0.2.65).

A preview without `h`, of a text that waited, is known by what it says, as a direct text without `h`
is: a group text that arrives from the member key `gp`, whose first 140 characters as the chat shows
them or as they came are `b`, both on one line (CR LF, LF and CR as spaces, then trimmed), is that
event, and the app skips its own alert for it once. A match uses the mark up, so that the next text
saying the same alerts. Android keeps the mark as for a direct text: in memory for 30 minutes and on
the notification it posted. iOS puts it in `userInfo["khq_tm"]`: 32 lowercase hex, the first 16
bytes of SHA-256 over the UTF-8 of `gp` in upper case, a line feed and `b` on one line. A text that
waited longer than that window may alert a second time when it comes, as a direct text that waited
may.

**Khandaq Community** follows the same rules: a contact who writes there wakes the contacts who have the
Community's notifications on. A member who is not a contact of the writer is not woken.

## Route wake ability (packet 190, subtype 0x04)

`BE 04 01 <abilities>`: bit 0 says that the sender wakes a route address of the relay. Every client sends it to a
friend that comes online, the desktop included; a phone gives a route address only to a friend that sent it. The
contract, a client that does not know it included, is [WAKE.md](WAKE.md) 2.1 (16 December 2026; no client sends
it yet).

## Test vectors

    M         000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f
    P         7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334
    K         76437c9f9a1e86d7731ab94a0b7329c55129122bd40e4f05c71c22a7b3d88e75
    packet    BE010176437C9F9A1E86D7731AB94A0B7329C55129122BD40E4F05C71C22A7B3D88E75
    nonce     000102030405060708090a0b
    plaintext {"v":1,"k":"text","b":"Привет 👋","n":"Isa","ts":1763571600,"h":"t:ABAB…AB"}   (h = "t:" + "AB" × 32)
    preview   AQABAgMEBQYHCAkKC0cuZhE-761wu62F31CwYSNfERS9di10rfHn1Jnd2SQOJlEMElxEyACoX6lIA3nRn3Sl9GcJwRsv9OPSe7vzhOealnmCAJTD3uSj8rkONYeGSckX8WD6qi-WbLXRv9rUwHr2UexIOPXc-ua7_kVhtnjMbOHSMf4h1pSNZa27AUhSAv9ipJnIDtdsoVdBinsLSmml2n6AJdWU5TGF3hQ
    pid       f7c7d2c8db7e2f187cad5b14889dfd07

    chat_id   0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20
    peer_pk   A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0
    hash      9f033743ff83e9574563245fe61fac74
    packet    BE0201019F033743FF83E9574563245FE61FAC74
    190/03    BE0301019F033743FF83E9574563245FE61FAC74

    group text event key of message id 0x0000ABCD from peer_pk above:
    h         gt:0000ABCD:A1A2A3A4A5A6A7A8A9AAABACADAEAFB0B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0

    a text that waited, gp = peer_pk above, b = "Wake  test\none " (one line: "Wake  test one"):
    khq_tm    dda36f64ff2a17499a893ea2042bacad

The plaintext is serialised exactly as shown (no spaces, `ensure_ascii=false`); a decrypting test
compares the parsed object, an encrypting test compares the bytes with this nonce.

**A forwarded file** (`fn`, `fc`, 15.12.2026). What the phones show, with `ts` = 1763571600 and `h` = `f:` + "AB"
x 32 (`gf:` + "CD" x 32 in a group); the body's lines are joined by a line feed, and every name put into it is
isolated (U+2068 before it, U+2069 after it), as in any notification:

    photo to a person      k photo, n "Sender", fn "Author", fc "The sea at dawn"
                           title "Sender", body "📷 Photo" / "Forwarded from Author" / "The sea at dawn"
                           ru: "📷 Фото" / "Переслано от Author" / "The sea at dawn"
    voice note in a group  k voice, n "Sender", g "Line walk", fn "" (a line that names nobody), no fc
                           title "Line walk", body "Sender: 🎤 Voice message" / "Forwarded"
                           ru: "Sender: 🎤 Голосовое сообщение" / "Переслано"
    album to a person      k photo, al "0102030405060708", an 3, av 0, ac "The sea at dawn", fn "Author"
                           title "Sender", body "📷 Album: 3 photos" / "Forwarded from Author" / "The sea at dawn"

**Over 900 bytes**, every name and text at its longest in `A` = U+1D49C (one character, 4 bytes of UTF-8), `gid` =
`0102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F20`:

    a person's file        k file, b A x 140, n A x 48, fn A x 48, fc A x 140, h f:        1641 bytes
                           fc dropped, b cut to 96 characters: 897 bytes; n and fn whole
    a group's album        k photo, n A x 48, g A x 48, gid, h gf:, al "0102030405060708",
                           an 3, av 0, ac A x 140, fn A x 48                               1386 bytes
                           ac dropped: 818 bytes; n, g and fn whole
    a group's text         k text, b A x 140, n A x 48, g A x 48, gid,
                           h gt:0000ABCD: + "A1" x 32                                      1155 bytes
                           b cut to 76 characters: 899 bytes; n and g whole

Every field here is in the object (`v` = 1 too) and none other; a test builds it with its client's builder and
compares what is left after the cut, the characters of what was cut and the bytes.
