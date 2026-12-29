# History for new members: one contract for every Khandaq client (v1)

Version 1, 04.12.2026, written against master `ca243376` for inbox #137 (a new member of Khandaq Community gets
nothing from before they came) and #141 part a (a reply quoting a message the person never got). It covers a setting of
the founder, what a new member gets when the setting allows it, who sends it, the packets, and what old clients do.

| File | What |
|---|---|
| `docs/DESIGN-history-new-members.md` | this document |
| `tools/history/build_new_member_history_vectors.py` | the reference (Python, standard library) and the cases; `python3 -I tools/history/build_new_member_history_vectors.py --check` checks the file below |
| `tools/history/new_member_history_vectors.json` | 94 vectors every client runs in its unit tests: 14 packets, 22 packets read or dropped, 8 settings, 6 orders of candidates, 8 serves, 17 verdicts, 7 rows against a session, 12 next requests |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed.

## 0. What happens today

- Tox NGC keeps no history: a peer gets the messages sent while it is in the group, nothing earlier.
- Khandaq's history sync (`khandaq-desktop/buildscripts/toxcore/docs/ngc_group_history_sync.md`,
  DESIGN-ngc-signed-history-sync.md) fills the gap in **public** groups only. A member asks each member it meets
  (`01 01`), and each one sends the rows of the **last 130 minutes** it got first-hand (audit F-6: live from the
  author, or its own), a text as `01 02` (its own texts also signed, `02 02`), a file of at most 36,701 bytes as
  `01 03`. A receiver takes such rows up to 200 minutes old.
- Android and iOS ask and serve. The desktop asks and serves **nothing** (`core.cpp`, the note above
  `NGC_MAGIC`): it keeps no mark of how a row came, so it cannot tell a first-hand row.
- So a new member gets at most 130 minutes, from every member online who runs a phone, and a group file over
  36,701 bytes (most voice notes) never: a reply can quote a message they never got (#141 a).
- docs/NETWORK.md C6 (rules 35 to 40, not built) plans the catch-up of a member back after a long absence; its rule
  40 keeps older rows from a member who was not in the group before them. This contract is the exception the founder
  chooses (section 1); C6 stays as it is.

## 1. The setting

1. Every group has the setting **History for new members**: **Visible** or **Hidden**.
2. It is changed by the **founder alone**. A client MUST NOT offer the control to anyone else, moderators
   included, and MUST NOT take the setting from anyone but the founder (rule 6).
3. **Hidden** is the value of every group, old and new, until its founder chooses Visible. A member that never heard
   the founder holds no value (it answers "unknown", rule 17) and serves nothing, as for Hidden: nothing changes for
   any group until its founder turns it on.
4. **Khandaq Community** is always **Visible**: chat id
   `CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F`, the constant `KhandaqCommunity` of each client.
   A client holds Visible for it without any packet, takes no `02 66` for it, sends none for it and shows no control
   for it. Its founder (the Community bot on the server, not in this repository) is not needed:
   section 5, rule 33.
5. The setting decides only the serve of section 2. The 130 minutes of section 0 go on as today in every public
   group, whatever the setting.
6. **The packet `02 66`**, 9 bytes: `magic(6) 66 77 88 11 34 35 | 02 | 66 | value`, value `00` Hidden, `01` Visible.
   - The founder sends it to the group (lossless custom packet) when they change the setting, and to each member
     that joins (private, lossless, after 5 + random(0..6) s, as the history request), **only when the founder has
     chosen a value on this device**: a founder who never chose sends nothing, so a reinstall changes nothing.
   - A member takes it only from a peer whose role toxcore gives as **founder** at that moment, only when it is
     exactly 9 bytes with a value of `00` or `01`. Anything else is dropped. The last one taken wins.
   - A member keeps the value for the group until it leaves the group. It is a member's own knowledge: a member
     MUST NOT pass it on.
   - Old clients drop `02 66` by its version (DESIGN-ngc-signed-history-sync.md section 5).
7. **Where.** In the founder's settings of the group (Android `GroupInfoActivity`, iOS `GroupInfoController`,
   desktop `airgroupsetup`), with the other settings of GROUP-SETTINGS.md section 1: the title, the two choices and
   the note under them (section 6). toxcore must be connected for the change, as for the other settings
   (GROUP-SETTINGS.md rule 3); the choice is kept on the founder's device and sent as in rule 6.

## 2. What a new member gets

8. **A new member** is this device right after it joins a group it did not hold: by its ID, by an invitation, or
   the Community's own join. A device that leaves a group and joins it again is new again. A profile brought back
   with the group already in it is not.
9. When the setting is Visible, a new member gets the rows of the **last 7 days** (604,800 s), at most **500**, the
   newest ones, from **one** member online (section 3), sent oldest first:
   - a text, as today: a member's text as `01 02`, right after its author's `02 02` when the server keeps the
     author's signature of it (DESIGN-ngc-signed-history-sync.md section 11); the server's own text as `02 02` and
     then `01 02`, as its serve today;
   - a file of at most 36,701 bytes, whole, as `01 03`, as today;
   - a **voice note** (its name ends with `.file.m4a`, by the one rule of design/DESIGN.md "Files, voice and calls
     on the phone") of at most 1 MiB (1,048,576 bytes), whole, as `02 63` and `02 64` (section 4);
   - a **picture** (`jpg jpeg png gif heic heif webp`, the photo kind of docs/PUSH_PREVIEWS.md) over 36,701 bytes as
     a **preview**: a JPEG of at most 320 px on its longest side and at most 36,701 bytes, `02 62`;
   - nothing else: no video, no other file over 36,701 bytes, no voice note over 1 MiB, no picture the server cannot
     decode or shrink under 36,701 bytes, no reaction, no edit history (a text goes as it stands now);
   - besides these rows, the **record** `02 53` of each such file that goes as a preview or not at all, without its
     tail, for the newest 64 of them (DESIGN-ngc-signed-history-sync.md section 12, rule 4, 22.12.2026). It goes right
     before the preview, or alone in the file's place. It gives the file its box and its download on a tap, and its
     caption joins it. Records are no rows of rule 11: they take no place among the 500 and count nothing toward the
     8 MiB.
10. **Only first-hand rows** (F-6 stays): rows the server got live from the author's peer, and its own. Never a row
    that came to it by history sync, a private message of either side, a deleted row, its own text still waiting to
    go out, a row without its author, a row of a caption that goes in the fields of its file's BEGIN
    (docs/LARGE-FILES.md section 11.4).
11. **Bytes.** A serve carries at most **8 MiB** (8,388,608 bytes: a text counts its UTF-8 bytes, a file its size, a
    preview its JPEG). The server takes the newest 500 rows of the window and walks them from the newest: a row that
    would pass 8 MiB is left out if it is a file or a preview, and ends the walk if it is a text (the rows older than
    it are left out too). The rest goes oldest first.
12. **The window.** From `max(since, now - 604,800)` (inclusive) to `until` (exclusive; `until = 0` means now + 300 s),
    by the time on the row, then by the order the server stored them.
13. When the setting is Hidden, a new member gets what it gets today (section 0) and nothing more.
14. A private group is served as a public one when its founder made it Visible: the members asking are members.
    The 130 minutes of section 0 stay public groups only.

## 3. Who sends it: one member, the lowest key

15. **The candidates** of a new member are the peers of the group online now, other than itself (its own keys, the
    previous ones too), not observers, not asked already in this attempt. They are ordered by their public key in
    the group, byte by byte, the lowest first. toxcore lets an observer send no custom packet
    (`gc_send_custom_private_packet`), so an observer neither answers nor asks: a new member that is an observer gets
    what today gives.
16. **The attempt.** 5 + random(0..6) s after the first peer of the group comes online, the new member asks the
    first candidate with `02 60` (section 4) for the window of section 2: `since = now - 604,800`, `until = 0`,
    `most = 500`, a random non-zero `session`.
17. The candidate answers `02 61` with a **verdict**:
    - `0` serving: `coverFrom`, `rows` and `bytes` tell what comes; the rows follow, then `02 65`;
    - `1` hidden: the founder chose Hidden. The new member stops: the attempt is over;
    - `2` unknown: this member never heard the founder; `3` busy (rule 22); `4` nothing in the window. The new member
      asks the next candidate.
    No answer within **8 s**, or the candidate leaves: the next candidate.
18. **While a serve goes on**, the new member takes rows from that server for this session (rule 27). No packet of
    the session for **30 s**, or the server leaves: the serve is over, cut.
19. **After a serve.** `got` is the number of rows the new member stored from it, `newest` the time of the newest.
    - Cut (no `02 65`, or `02 65` with status 1): if `got > 0`, ask the next candidate for `since = newest`,
      `until` as before, `most = most - got`; if `got = 0`, the same request to the next candidate.
    - Complete (`02 65` status 0): done when the rows of the answer were `most` or more, or `coverFrom <= since`.
      Otherwise the server had no record before `coverFrom` (it joined later): ask the next candidate for the part
      before it, `until = coverFrom`, `most = most - got`.
20. **Bounds of an attempt:** at most 3 serves and 8 candidates asked. An attempt not over waits for candidates
    to come online, for at most 24 hours after the join; then it is over. An attempt over is never made again for
    that join.
21. **`coverFrom`** is the time from which the server's first-hand record of the group is whole: the time this
    device joined the group, or the oldest first-hand row it holds when it does not know that time. A desktop
    that starts keeping first-hand marks with this contract (rule 37) counts from the first run that kept them.
22. **The server's bounds.** A member answers `3` busy when it serves another session now (one at a time on the
    device, all groups together), when it served 4 sessions in the last hour or 24 in the last day, when it served
    the same member of the same group in the last 24 hours, and on a phone when it is not charging and either its
    battery is under 30 % or a battery saving mode is on (the system's, or Khandaq's own, which only a debug build of
    Android reads).
23. **Pace.** A text or a preview every 100 + random(0..100) ms; the chunks of a voice note at the pace of group
    files (docs/LARGE-FILES.md: 512 KiB/s, 64 KiB/s to a member over a TCP relay). When toxcore refuses a send
    because its queue is full, the server waits 1 s and tries again, at most 10 times, then ends with `02 65`
    status 1.
24. Why the lowest key: every new member picks the same server, which keeps one serve per new member, not one per
    member online; the bounds of rule 22 move the next new members on to the next key.

## 4. The packets

All numbers are big-endian. `magic` is `66 77 88 11 34 35`. All go as **private lossless** custom packets, except
`02 66` to the whole group (rule 6). Ids `0x60` to `0x66` under version `0x02` are new; every shipped client drops
them by their version: each one of its version-2 branches names its packet id (`0x02`, `0x12` to `0x14`, `0x21`,
`0x50`; checked on master `ca243376`). They go into DESIGN-ngc-signed-history-sync.md section 5.1 with this document.

| Packet | Bytes | Layout |
|---|---|---|
| `02 60` request | 32 | `magic | 02 | 60 | session u32 | since u64 | until u64 | most u16 | flags u16` |
| `02 61` answer | 27 | `magic | 02 | 61 | session u32 | verdict u8 | coverFrom u64 | rows u16 | bytes u32` |
| `02 62` preview | 376 + 1..36,701 | `magic | 02 | 62 | session u32 | msgId(32) | author(32) | ts u64 | name(25) | filename(255) | size u64 | width u16 | height u16 | jpeg` |
| `02 63` voice | 402 | `magic | 02 | 63 | session u32 | msgId(32) | author(32) | ts u64 | name(25) | filename(255) | size u32 | chunks u16 | sha256(32)` |
| `02 64` voice part | 46 + 1..36,952 | `magic | 02 | 64 | session u32 | msgId(32) | index u16 | payload` |
| `02 65` end | 23 | `magic | 02 | 65 | session u32 | status u8 | rows u16 | newest u64` |
| `02 66` setting | 9 | `magic | 02 | 66 | value u8` |

25. **Fields.**
    - `since`, `until`, `ts`, `coverFrom`, `newest`: Unix seconds. `ts` is the time on the row, as `01 02` carries it.
    - `most`: 1 to 500; a server takes more as 500; `0` drops the request. `flags`: `0`; a server ignores bits it
      does not know.
    - `msgId`: the 32-byte id the group file had (the `msgId` of `0x11`/`0x12`, which `01 03` carries at `[8..39]`):
      an album stays an album (DESIGN-media-albums.md).
    - `author`: the author's public key in the group; `name`: their name as the server knows it, as in `01 02` (25
      bytes, cut, zero padded; the receiver cleans it as docs/NAMES.md says).
    - `filename`: the file's own name, as in `01 03`. `size` in `02 62` is the size of the picture, not the preview.
    - `02 63`: `chunks = ceil(size / 36,952)`, at most 29; `sha256` of the whole voice note. Every part but the last
      carries 36,952 bytes; the parts come in order (lossless, one connection), index 0 first.
    - `02 65` status: `0` complete, `1` stopped (rule 23, or a bound of rule 22 reached mid-serve). `rows` the number
      of rows sent, `newest` the time of the last one.
26. A receiver drops, without a word: a packet of a length other than the table's (or out of the ranges given); a
    `02 60` with `session` or `most` 0; a `02 61` with a verdict over 4, of another session or from a member not
    asked; a `02 62` to `02 65` of another session or from another peer than the server of the session; a `02 62`
    whose JPEG does not start with `FF D8 FF`, or with a side of 0 or over 320, or a filename that is not a picture; a
    `02 63` over 1 MiB, with `chunks` that do not match `size`, or a name that is no voice note's (section 2); a `02 64`
    out of order; a `02 65` with a status over 1, a `02 66` with a value over 1; a voice note whose SHA-256 is not
    `sha256`.

## 5. The new member's side

27. **Rows of the session.** From the server of an open session, a row (`01 02`, `02 02`, `01 03`, `02 53`, `02 62`,
    `02 63`) is taken when its time is from `since - 300` to `now + 300`, in place of today's 200 minutes. Any other
    row keeps today's rules. A session is open from the `02 61` with verdict 0 to its `02 65` or its cut (rule 18).
    It opens as that `02 61` is read, before any packet that comes after it is judged: the server sends its first
    rows right behind it, and toxcore may hand them over in the same iteration (the desktop opens it on the thread of
    the node, not later on the thread of the window; Android on the thread of toxcore's callbacks, not later on the
    loop of the attempt; iOS reads every packet in order on its main queue).
28. A row of the session is kept **as a row of history sync is kept today**, with all its rules: the duplicate
    check by group, author and id; the private twin check; who it is named for. **One rule on every client (K-01,
    5 December 2026):** a row another member relays is named for its author only once something proves it, a
    signature by the author's key (the phones verify it), the author's own copy relayed by the author, or the
    author's live copy with the same id and words; until then it shows "Author not confirmed", whoever the author is,
    also an author who never announced a signing key (an older client, or the desktop, which signs nothing). Most
    rows of a new member come from authors it never met, so they show "Author not confirmed" until the author's own
    copy comes (DESIGN-ngc-signed-history-sync.md section 10). Before, the phones named a text of an author without a
    signing key for whatever author the relaying member claimed, and iOS a file too (the live check of 5 December, run
    B); rows stored so before change their label to "Author not confirmed" unless a proof is recorded for them. A
    **file** of the session (`01 03`, `02 62`, `02 63`) has no signed form of its own: it is named for its author when
    the server of the session is that author, or when the author's signed record of it (`02 53`) verifies
    (DESIGN-ngc-signed-history-sync.md section 12, rule 5).
29. A row of the session is **read**: no notification, no sound, no unread count, no mention badge, no delivery
    receipt (`01 04`) to anyone, no input to the sequence-gap detector. The chat opens at its newest row.
30. The rows of a session do not count against the budget of a run (5,000 rows and 8 MiB a group): a session is
    bounded by its own 500 rows and 8 MiB, and a new member drops what passes them.
31. **A preview** is kept as a picture row of its author with its `msgId`, its file the JPEG, marked as a preview.
    The picture shows as any other; its viewer and its accessibility text say the "preview only" words of section 6.
    Save and Forward take the preview. A full picture with the same `msgId` that comes later replaces it.
32. **A voice note** is kept as one that came live, under its `msgId`, once its SHA-256 matches; a cut serve drops
    its parts.
33. **The Community bot.** The design does not need it. Community's setting is in the clients (rule 4); the rows
    come from members. The bot is a peer like any other: if its key is the lowest and it does not answer (its code
    is not ours, and every Tox client we know drops a packet id it does not know), the new member waits 8 s and asks
    the next candidate.

## 6. Words

The note under the choices is the one of the value shown. In the visible note the numbers are placeholders, written in
the digits of the language as the other numbers of each client.

| Key | English | Русский | العربية | 简体中文 |
|---|---|---|---|---|
| title | History for new members | История для новых участников | السجل للأعضاء الجدد | 新成员的历史消息 |
| visible | Visible | Видна | مرئي | 可见 |
| hidden | Hidden | Скрыта | مخفي | 隐藏 |
| visible note | New members get up to %1$d messages of the last %2$d days from a member who is online. | Новые участники получат до %1$d сообщений за последние %2$d дней от участника в сети. | يحصل الأعضاء الجدد على ما يصل إلى %1$d رسالة من آخر %2$d أيام من عضو متصل. | 新成员可从在线成员处获取最近 %2$d 天内最多 %1$d 条消息。 |
| hidden note, public group | New members get only the messages of about the last 2 hours. | Новые участники получат только сообщения примерно за последние 2 часа. | يحصل الأعضاء الجدد على رسائل آخر ساعتين تقريبًا فقط. | 新成员只能获取大约最近 2 小时的消息。 |
| hidden note, private group | New members get no earlier messages. | Новые участники не получат более ранних сообщений. | لا يحصل الأعضاء الجدد على الرسائل السابقة. | 新成员无法获取之前的消息。 |
| preview only | Preview only: the picture was sent before you joined. | Только превью: фото отправлено до того, как вы вступили. | معاينة فقط: أُرسلت الصورة قبل انضمامك. | 仅预览：此图片在您加入前发送。 |

The values are 500 and 7; the words around them are written for those values (Russian "сообщений", "дней"; Arabic
"رسالة", "أيام"). The hidden note of a public group has no placeholder: Arabic says two hours with the dual
"ساعتين", without a digit.

## 7. Old clients and the network

34. **Old to new.** An old member asked `02 60` drops it without a word; the new member waits 8 s and asks the
    next. An old member keeps sending its 130 minutes to everyone who asks `01 01`, the new member too.
35. **New to old.** An old member that joins asks `01 01` as today and gets the 130 minutes as today, from new
    members too (the desktop among them now, rule 37). It never asks `02 60`, so it never gets the 7 days.
36. **Traffic.** A new member in a Visible group adds one serve: at most 500 rows and 8 MiB, from one member. The
    `01 01` serves of every member online are unchanged in this version.
37. **The desktop serves.** It answers `01 01` as the phones: the first-hand rows of the last 130 minutes of a public
    group, oldest first, 300 + random(0..300) ms apart, a text as `01 02`, a file of at most 36,701 bytes as `01 03`,
    a repeat of the same member within 20 s ignored (iOS `kOCTNgcHistRequestCooldown`). It answers `02 60` as
    section 3 says. For both it keeps, with each group row it stores from now on, whether it came live from its
    author's peer or was its own, the group message id and the author's key; a row stored before keeps no mark and is
    never served (F-6). It does not sign: its own texts go as `01 02` only, as the phones' unsigned copy.
38. **The 130 minutes are public groups only, both ways** (rules 5 and 14; found 11.12.2026: Android served them in
    private groups on its own paths). Outside a new member's session, a member sends `01 02`, `02 02` and `01 03` only
    in a group whose privacy toxcore reports as public: as the answer to `01 01`, and on every path that serves by
    itself (a member who joins or comes back, the group connecting or opened, a reconnect, the network coming back, a
    resync after a message or a file that did not get through). In a private group it sends only `02 02` with its
    `01 02`, and (28.12.2026, a contract both phones have) the signed records `02 53` of files, never a `01 03`, and
    only as the answer to a `01 01` of exactly 16 bytes: the long catch-up of docs/NETWORK.md rule 74 (26.12.2026),
    which serves only rows written after it first saw the member that asks. A privacy it cannot read counts as neither
    public nor private. The privacy is read only from a group whose shared state this device has (its name is known);
    before that it is unreadable, so neither served nor taken (found 12.12.2026: toxcore holds its defaults, public
    among them, until the state comes in the answer to our sync request, and hands on a member's `01 01` as soon as it
    shook hands with us; the three clients took that default for the group's privacy, so a group left with its history
    and let in again, joined again by its ID or with a password, or restored, would answer with its last 130 minutes,
    a private group's too). A member that gets `01 02`, `02 02` or `01 03` in a group that is not public drops it
    without a word, unless it comes from the server of its open session (rule 27), which serves a private group whose
    founder made it Visible (rule 14), or is a `02 02` with its `01 02`, or (28.12.2026) a signed `02 53`, from a
    member it asked with a `01 01` of 16 bytes in a private group, while that catch-up is open (docs/NETWORK.md
    rule 74). A `01 01` in a group that is not public is answered by nothing, as before (Android sends that packet to
    a member it cannot reach in any group, to wake the connection; it asks nothing there), but one of exactly 16 bytes
    in a private group (docs/NETWORK.md rule 74).

## 8. Tests and vectors

`tools/history/new_member_history_vectors.json` holds:
- `packets`: every packet of section 4 from its fields, byte by byte, and what a receiver reads from it;
- `drops`: packets a receiver drops (rule 26), and one it takes with `most` cut to 500;
- `setting`: what a member holds after a `02 66` from a peer of a role, Community included;
- `candidates`: the order of rule 15;
- `select`: rows a server holds, a request and the time, and what it sends, in order, with the 8 MiB walk;
- `verdict`: rule 22 and rule 17;
- `accept`: rule 27, a row's time against an open session;
- `next`: rule 19, what the new member asks after a serve.

Each client reads the file where the repository keeps it (as `tools/members`) and runs every case in its unit tests:
Android JUnit, iOS XCTest, desktop ctest. A serve between two clients of two kinds is used by hand before a client's
commit is done (docs/PARITY.md, Definition of done).

Used by hand by 5 December 2026 (#713): two desktops, Visible and Hidden; an iOS build on the simulator serving a
desktop new member on the real network, texts, a file whole, the preview of a picture and a voice note, with the desktop
taking nothing but the serve. Checked live on 5 December too (twoclient/evidence-runA, -runB, -runC):
- a serve relayed by a member who is not the author of a row (K-01, run A): every row "Author not confirmed";
- iOS as the new member (run B): served whole, preview and voice note included; it showed rows nobody proved under a
  name, fixed with rule 28;
- the pace over a TCP relay alone (run C): a voice note of 593,496 bytes at the 64 KiB/s of a relay.

Not yet: an iPhone serving in the background or locked, a real iPhone, busy on a low battery. Every iOS build serves
since then; TestFlight testers are its first real devices.

docs/PARITY.md tracks it in GRP-17 (this contract) and GRP-18 (serving the history; the desktop serves nothing
today). GRP-14 and GRP-15 are left to the task 19 branches, GRP-16 to topics.

## 9. Where it goes

| | The serve and the request | The setting |
|---|---|---|
| Android | `MainActivity` (the private packet callback), `HelperGroup` (`sync_group_message_history` and the request), `NgcHistoryServePolicy`, new `NewMemberHistory*` | `GroupInfoActivity`, `AirGroupSettingsModel` |
| iOS | `OCTNgcGroupHistSync.m`, `OCTRealmManager.m`, `OCTSubmanagerGroupsImpl.m` | `GroupInfoController.swift` |
| Desktop | `src/core/core.cpp`, `src/model/air/airhistorysync.*`, `src/persistence/history.*` (the first-hand marks) | `src/model/air/airgroupsettings.*`, `src/widget/air/airgroupsetup.*` |
