# The photo of a group: one contract for every Khandaq client (v1)

Version 1, 16.12.2026, written against master `1a564ce22` (#1746) for the owner's task of 16.12.2026: a group gets a
photo, where today it shows its initials. It covers who sets and removes it, the picture, how it reaches the members
online and those who come later, the packets, what older clients do, what a device keeps and shows, and the limits
against abuse. Its open questions were decided the same day (section 13). No client does it yet.

| File | What |
|---|---|
| `docs/GROUP-PHOTO.md` | this document |
| `tools/groups/build_group_photo_vectors.py` | the reference (Python, standard library) and the cases; `python3 -I tools/groups/build_group_photo_vectors.py --check` checks the file below |
| `tools/groups/group_photo_vectors.json` | the vectors every client runs in its unit tests (section 12) |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed.

## 0. What happens today

- A group's tile is its initials on its tone, on every client and every screen; Khandaq Community's is the app's logo
  (the owner's rule of 18.11.2026: Android `AirTileView.showCommunityLogo`, iOS `AirTileView` style `.community`, the
  desktop `AirTile::communityLogo`). No client has a field, a column or a packet for a group's picture.
- A contact's photo travels as a Tox avatar: a file transfer of kind `TOX_FILE_KIND_AVATAR` whose file id is the
  `tox_hash` of the picture, sent when the friend comes online and when the photo changes, a transfer of size 0 saying
  there is none (Android `HelperGeneric.send_avatar_to_friend`, iOS `OCTSubmanagerFilesImpl.sendAvatarToFriend:`, the
  desktop `CoreFile::sendAvatarFile`). Receivers cancel an offer whose hash they hold already, and one over their
  limit (Android 1 MiB, iOS and the desktop 64 KiB).
- NGC has no avatar: file transfers are a person's, and a group's custom packets are all it offers. Its shared state
  (name, privacy, password, limit) and its topic are signed and given to every member who joins, but they have no
  room for a picture (section 11).

## 1. Who sets and removes it

1. A group's photo is set, changed and removed by its **founder** and its **moderators**, as toxcore gives their role
   at that moment (`tox_group_self_get_role`). A client MUST NOT offer the controls to anyone else, and MUST NOT take
   a photo from anyone else (rule 14).
2. The controls are on only while the group is connected on this device, as the other settings of a group
   (GROUP-SETTINGS.md section 1, rule 3), and say why when they are off. A change is never kept to be sent later.
3. **Khandaq Community** keeps the app's logo: chat id
   `CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F`, the constant `KhandaqCommunity` of each client.
   A client shows no control for it, sends no packet of this contract for it and takes none.
4. A group we left with its history (GROUP-SETTINGS.md section 8, rule 2) keeps the photo it had, as it keeps its
   members seen last: nothing comes, nothing changes, no control. Joined again, it is the same chat, with that photo
   until a state comes (section 5).

## 2. The picture

5. A group's photo is a **JPEG**, at most **36,701 bytes** (the room of a group's file of one packet,
   docs/LARGE-FILES.md section 1; the same bound as the preview `02 62` of docs/DESIGN-history-new-members.md),
   square, **512 px** a side at most.
6. **The person chooses** a picture from the gallery, the camera or a file (the desktop, later: section 10), and the
   square of it with the crop of the platform (Android `AvatarCropActivity` over uCrop 1:1, iOS the editing of the
   picker), as for their own photo. A picture whose shorter side is under **64 px** is refused with "This picture is
   too small.".
7. **The sender encodes it anew:** upright (the turn applied to the pixels), sRGB, no alpha (over white), scaled down
   to the side of the step, never up, and written by the steps of `ladder` in the vectors, in order, each a side and a
   JPEG quality: `512/85, 512/75, 512/65, 512/55, 384/65, 320/60, 256/55`. The first step whose JPEG is at most 36,701
   bytes is kept; if none is, the picture is refused with "This picture could not be used.". The qualities are those
   of libjpeg (Android `Bitmap.compress`, Qt); iOS passes `quality / 100` to `jpegData(compressionQuality:)`.
8. **Clean.** The JPEG is made anew, so it is clean by docs/MEDIA-METADATA.md section 4: no place, device, dates,
   orientation, thumbnail or comment; only the colour profile may stay. Its SHA-256 is taken over the bytes sent.
9. **A receiver** takes a JPEG that starts with `FF D8 FF`, whose frame header gives a width and a height from 1 to
   **1,024**, and that its decoder decodes (Android `BitmapFactory` with the bounds read first, iOS `CGImageSource`
   with its properties read first). It draws the picture as it is stored, centre-cropped to the tile: a picture that
   is not square, from a later sender, is not refused. A JPEG it cannot decode is dropped (rule 24).

## 3. The state, and which is newer

10. Each group has one **state** of its photo: `setAt`, `size` and `hash`.
    - `setAt`: when the photo was set or removed, Unix seconds, written by its setter (rule 13).
    - `size`: the bytes of the JPEG, 1 to 36,701; **0 when the group has no photo** (removed).
    - `hash`: the SHA-256 of the JPEG; 32 zero bytes exactly when `size` is 0.
11. A member holds at most one state per group, and the JPEG of that state only. It shows the photo only while it holds
    the JPEG whose SHA-256 is the state's `hash` (initials otherwise); a member never shows a picture of another state.
12. **Which is newer:** the greater `setAt`; at equal `setAt`, the greater `hash`, its bytes compared one by one from
    the first, unsigned (so a photo wins over a removal of the same second). Equal both: the same state.
13. **The setter writes** `setAt = max(now, held + 1)`, `held` being the `setAt` of the state it holds (none: `now`),
    so that a change is newer than what its own device holds even on a clock that is behind.
14. **A state is taken** only when all hold:
    - it came from a peer whose role toxcore gives as **founder or moderator** at that moment
      (`tox_group_peer_get_role`);
    - it reads (rule 17), and its `setAt` is at most `now + 300` s on this device's clock, compared unsigned (a value
      with the top bit set is in the future, not before 1970);
    - the group is not Khandaq Community;
    - it is newer than the state held (rule 12).
    A state taken replaces the one held; the JPEG of the old state is deleted at once and the tile shows initials until
    the JPEG of the new one comes, so that a photo a moderator took away is not shown on. A state equal to the one held
    changes nothing, but names its sender as a peer to ask when the JPEG is missing (rule 21). An older state changes
    nothing. A founder or moderator whose messages this device hides (GRP-09) is no exception: the photo is the
    group's, as its topic is.
15. Nobody else's state is taken: a member who is neither founder nor moderator never sends one, and a member keeps
    the state as its own knowledge and MUST NOT pass it on. A state dropped because toxcore did not know the sender's
    role yet (before the group synced here) comes again at the next join (rule 20).

## 4. The packets

All numbers are big-endian. `magic` is `66 77 88 11 34 35`. Lossless group custom packets, under **version `0x02`**,
which every shipped client drops (section 9). Ids `0x6A`, `0x6B` and `0x6C` are free under version 2 in every client
(DESIGN-ngc-signed-history-sync.md section 5.1, which names them with this document); they are below `0x80`, so a
Java `byte` reads them as the same positive number.

| Packet | Bytes | Layout |
|---|---|---|
| `02 6A` state | 53 | `magic | 02 | 6A | flags u8 | setAt u64 | size u32 | hash(32)` |
| `02 6B` ask | 40 | `magic | 02 | 6B | hash(32)` |
| `02 6C` photo | 40 + 0..36,701 | `magic | 02 | 6C | hash(32) | jpeg` |

16. **Fields.**
    - `flags` of `02 6A`: bit 0 (`0x01`), **a change**: set only on the state its setter sends to the group at the
      moment of the change (rule 19); bits 1 to 7 are sent as 0 and ignored when read.
    - `hash` of `02 6B`: the state's hash whose JPEG is wanted.
    - `02 6C`: `jpeg` is the whole JPEG whose SHA-256 is `hash`, or **nothing**: "I do not hold it", the answer of a
      member asked for a JPEG it does not hold.
17. **A receiver drops**, without a word:
    - a `02 6A` of any length but 53; with `setAt` 0; with `size` over 36,701; with `size` 0 and a hash that is not
      zero, or a zero hash and a `size` that is not 0;
    - a `02 6B` of any length but 40, or with a zero hash;
    - a `02 6C` shorter than 40 or longer than 40 + 36,701 bytes; with a zero hash; whose `jpeg` does not start with
      `FF D8 FF`, or whose SHA-256 is not `hash`, or whose sides are not 1 to 1,024, or that does not decode.
18. **Where they go.**
    - `02 6A` with bit 0: to the whole group (`tox_group_send_custom_packet`, lossless), by the setter, at the change.
      Without bit 0: private (`tox_group_send_custom_private_packet`, lossless), to one member who joins.
    - `02 6B`: private, to one member.
    - `02 6C`: to the whole group by the setter right after its change; otherwise private.
    A packet of this contract that comes by the other way is read as it is: the way it came changes nothing.

## 5. How it travels

19. **At a change.** The setter's device holds the new state and its JPEG at once, then sends to the group the state
    with bit 0 set and, when it has a photo, `02 6C`. Each member takes the state by rule 14 and the JPEG by rule 23:
    no ask is needed by those online then. A change costs the setter the photo's bytes once per member online, as a
    picture of that size sent to the group does.
20. **To a member who joins.** Each founder and moderator that holds a state, on toxcore's peer join of another peer
    (`tox_callback_group_peer_join`: a member new to the group, one who comes back online, every peer it meets when
    it comes online itself), sends that peer the state, private, after **5 + random(0..6) s** as the founder's `02 66`
    (DESIGN-history-new-members.md rule 6), if it is still founder or moderator then and the peer is still there. It
    sends the removal state too. It sends nothing for a group whose state it never held.
    - **An observer** cannot ask: toxcore lets an observer send no custom packet and drops one that comes from it
      (`gc_send_custom_private_packet`, `handle_gc_custom_private_packet`). So when the peer that joins is an observer
      and the state has a photo whose JPEG this device holds, the founder or moderator whose key in the group is the
      lowest, byte by byte, among the founders and moderators online by this device's list sends `02 6C` too, right
      after the state.
21. **A member that holds a state without its JPEG asks** the peers that sent it that state, in the order they sent
    it, one at a time: `02 6B` with the hash, and **10 s** for the answer. Each peer is asked once per state; at most
    **3** are asked per state. "I do not hold it", no answer within 10 s, or the peer gone, and the next is asked. When
    none is left, the member waits: the next founder or moderator that sends the same state is asked then. A new state
    taken ends the asks of the old one. Only one ask per group is out at a time. Nothing is asked while the group's 20
    of rule 23 are spent. An observer never asks (rule 20).
22. **A member asked** (whoever it is, founder, moderator or user) answers `02 6C` with the JPEG when it holds the
    state of that hash and its JPEG; with nothing otherwise, as rule 25 allows. Its answer goes private to the asker.
    The JPEG of a state equal to the one held, from a peer it did not ask, is taken too (rule 23): its hash proves it.

## 6. Limits against abuse

23. **The JPEG is taken** only when its hash is the hash of the state held and that state's JPEG is missing, its size
    is the state's `size`, it reads (rule 17), and the group took fewer than **20** JPEGs on this device in the last
    24 hours. Every other `02 6C` is dropped, unasked or not. A JPEG dropped by the 20 waits: once the 24 hours allow,
    the member asks for it anew by rule 21, the asks of that state counted from none. So a founder or a moderator who
    changes the photo again and again costs each member at most 20 pictures a day per group.
24. A taken JPEG that the device cannot decode is deleted, counted in the 20, and the state stays without a picture.
25. **A member answers** at most one ask of the same member of a group in **60 s**, and at most **30** asks a minute
    over all its groups; an ask past either gets no answer (the asker moves on after its 10 s). An observer, and a
    device in Khandaq Community, send nothing.
26. **A setter's device** sends at most one change per group to the group in **30 s**: a change made sooner is held at
    once (rule 19) and sent to the group when the 30 s end, the last one alone. The controls say nothing of it.
27. The counts of rules 23 and 25 are kept in memory: a start of the app begins them afresh.
28. toxcore's resend after a new handshake (`unsent_packet_goes_again` in the toxcore of the three clients) is not
    changed for these packets: a state lost to a broken connection comes again at the join that follows it.

## 7. On the device

29. **What is kept,** per group, with the profile: the state (`setAt`, `size`, `hash`), and the JPEG of that state.
    Nothing else: no older photo, no sender, no count.
    - Android: the state in the profile's database, in a table of its own, `GroupPhoto` (`GroupPhotoBook`, step 10257
      of the database), not in `GroupDB`: the profile backup reads `GroupDB`, and never carries the table (rule 31).
      The JPEG in the profile's encrypted file store (the VFS, as the photos of contacts), one folder a group under its
      chat id, the file named by the state's hash (`/datadir/groupphoto/<chat id>/<hash>.jpg`).
    - iOS: the state and the JPEG on the group's chat in the profile's Realm (`OCTChat`), as a contact's photo is kept
      on `OCTFriend.avatarData`.
    - The desktop, when it shows photos (section 10): in the profile's folder as the photos of contacts, encrypted when
      the profile is.
    A JPEG is written whole and then put in its place, never half; a JPEG and its state are written together.
30. **Gone with the group.** Delete of a group and Leave and delete the history (GROUP-SETTINGS.md section 8, rules 3
    and 5) delete its state and its JPEG. Leave and keep the history keeps them (rule 4).
31. **Not in a backup.** The profile backup (docs/PROFILE-BACKUP.md) carries neither: after a restore a group's photo
    comes again from a founder or moderator at the join of rule 20.
32. **Spaces.** Each space keeps the photos of its own groups with its own profile (DESIGN-spaces.md); nothing crosses.
33. **Logs** never hold a JPEG, a hash or a state; a line may say that a group's photo changed or was dropped, and why,
    by the group's local number.

## 8. What is shown

34. **The tile of a group** shows its photo, centre-cropped to the tile's shape, wherever the client draws that tile:
    the chat list row, the header of the chat, the dossier of the group (its head), the in-app banner, the forward
    picker, the rows of search and of the command line, the preview of a long press (iOS), the old iPad list
    (iOS `ChatListTableManager`), and the group's face in its call (on the sender's tile while nobody sends, and at
    the call's end where the client shows one). Without a photo, or for a group this device holds no JPEG for, the
    initials as today. Khandaq Community: its logo, always.
    A photo set, changed or removed while a tile of the group is on the screen shows on it at once: the header of the
    open chat, and the group's face while its call goes on, wait for no new opening and no new start (Q7).
35. **The dossier:** a founder or moderator sees **Set photo** (no photo) or **Change photo** and **Remove photo**
    (rule 1); everyone may open the photo whole in the app's viewer by a tap on it. The screens are those of the
    redesign (design/v2); this contract gives them what to show and when.
36. **Notifications** show the photo where they show the group's name, by the levels of DESIGN-spaces.md 9.2: Normal and
    No text, never No sender name or Off.
    - Android: the large icon of a group's notification is its photo (today a generic person on a tone,
      `HelperGeneric.get_friend_notification_large_icon`).
    - iOS: the in-app banner draws the tile; the system notification carries no picture for any chat today and gets
      none here.
37. **A change in the log** (Q3, section 13): a state with bit 0 that is taken (rule 14) adds a service line to the
    group's log: **"%1 changed the group photo"** for a photo, **"%1 removed the group photo"** for a removal (no
    full stop, as the other service lines of each client), `%1`
    the sender's name in the group as the client shows it in its other service lines (isolated as docs/NAMES.md
    section 6.2 says). It is a service line of the group like "joined", "left" and "changed their name": stored on
    this device alone, never sent, synced or served to anyone (DESIGN-history-new-members.md rule 10), shown and hidden
    with the others by the setting of service messages (SET-04) and removed with them. A state that catches a member
    up (no bit 0, or bit 0 on a state older than one held) adds nothing; a state of our own change adds the line on
    the setter's device too, with our own name. The two strings are new in every client and every language the client
    offers (docs/APP-LANGUAGES.md section 3).
38. **Accessibility:** the tile keeps the group's name as its description; the photo at the head of the dossier, which
    opens the viewer, says "Group photo" (Q6).
39. **Not shown:** an invitation, a request to join, a link or a QR code of a group shows no photo (whoever holds them
    is no member yet); a member's own tile is theirs, not the group's.

## 9. Privacy, and older clients

40. **Only members.** A photo goes only as custom packets of its group, which toxcore sends encrypted to the members
    online, one by one. It is never put in an invitation (toxcore's or packet 184), a link, a QR code, a push wake or
    preview (packets 181 and 190, PUSH_PREVIEWS.md), anything for the relay, the history sync or the serve for new
    members (DESIGN-history-new-members.md), or a backup.
41. **Older clients drop the three packets,** each by its version and its id, silently, as read on master
    `1a564ce22`:
    - Android: the public path (`MainActivity.android_tox_callback_group_custom_packet_cb_method`) names its version-2
      ids one by one (`02 50`, `02 66`, `02 68`, `02 69`, `02 12` to `02 14`, `02 21`), the private path
      (`android_tox_callback_group_custom_private_packet_cb_method`) `02 02`, `02 12` to `02 14`, `02 68` and `0x60` to
      `0x66` (`NewMemberHistory.isOurs`); `0x6A` to `0x6C` fall through every branch.
    - iOS: `OCTSubmanagerGroupsImpl` hands a packet to each reader in turn; the readers of version 2 name their ids
      (`OCTNewMemberHistory` `0x60` to `0x66`, `OCTAutoDelete` `0x68`, `OCTGroupWrittenTime` `0x69`,
      `OCTNgcHskAnnounce` `0x50`, `OCTNgcGroupLiveVideo` `0x21`, `OCTNgcGroupFileTransfer` `0x12` to `0x14`), and the
      history sync, last, takes version 1 alone.
    - The desktop: `Core::onGroupCustomPacket` and `Core::onGroupCustomPrivatePacket` name `02 60` to `02 66`, `02 68`
      and `02 69`, and hand the rest to `Core::handleNgcFileTransferPacket`, whose version gate lets through version 1
      and `02 12` to `02 14` alone.
    - The demo contact registers no callback for a group's custom packets (`infra/demo-contact/khandaq_demo.c`).
      Upstream TRIfA, whose header this is, gates every branch on version 1, as Android did before version 2
      (DESIGN-ngc-signed-history-sync.md section 5); other Tox clients were not read.
42. So a group whose founder sets a photo shows it on the phones that read this contract, and its initials everywhere
    else, as today. Nothing else changes for anyone.

## 10. The desktop: it drops the packets now, and shows photos later

43. The owner's rule of 15.12.2026 is "phones first": Android and iOS get this contract first. The desktop gets, in this
    wave, **only** what rule 41 says it does already: it drops the three packets without a word, a log line or a
    crash. A desktop test (`test_coregroupphoto`) feeds each packet of the vectors to both of its paths and checks that
    nothing changes (section 12).
44. **Why not show the photo on the desktop now:** it is not cheap. Showing alone needs the reading of rules 14, 17 and
    23, the asks and their waits (rule 21), the answers (rule 22, as any member asked must answer), the store of
    rule 29 with the encryption of the photos of contacts, and drawing: `AirTile::paintFace` draws no photo for a
    group, `AirSource::groupEntry` gives a group no `photoKey`, and the banners set none. That is the larger half of a
    phone's work, while the Qt screens wait for their own redesign. It comes after the phones, as its own step:
    showing first, setting next.
45. Until then a desktop founder or moderator sends no state: a group's photo is set and served by its founder and
    moderators on phones. A desktop member shows initials.

## 11. Why this way

- **Not a Tox avatar:** NGC has no avatar transfer, and a person's file transfer goes to a friend, not to a member.
- **Not the topic:** the topic is signed by its setter and given by toxcore to every member who joins, which is what a
  photo's state needs, but every client shows it as words (the group's settings), and a hash in it would be seen there
  by every older client and by other Tox clients. Its 512 bytes could never hold the picture itself.
- **Not relayed by members:** a member's word about the state cannot be checked when the founder or moderator who
  set it is offline (toxcore gives the role of a peer online only, and offers no signature by a member's group key), so
  a member who relayed a state could put any picture before every new member. The cost: a member who joins while no
  founder or moderator is online sees initials until one comes online.
- **One packet, not chunks:** a JPEG of 512 px fits 36,701 bytes at the qualities of the ladder, a tile is at most
  96 dp (`dimensions.avatar.profile` of the redesign's tokens: 384 px at 4x), and a picture in one lossless packet
  arrives whole or not at all: no parts to keep, ask again or time out. A later version may add a larger picture in
  chunks under new ids.
- **Time, not a counter, for which is newer:** a counter set to its highest by a moderator removed later would fix
  the photo for ever; a time can only run 300 s ahead of a member's clock.

## 12. Tests and vectors

`tools/groups/group_photo_vectors.json` holds:
- `constants`, and `pictures`: small JPEGs (square, wide, progressive, too wide) and a PNG, made once with ImageMagick;
- `packets`: each packet from its fields, byte by byte, and what a receiver reads from it;
- `reads`: packets read or dropped by their bytes alone (rule 17), with the reason;
- `state`: what a member holds after a `02 6A` from a peer of a role (rules 12 to 15), whether it wants the JPEG and
  whether the old picture goes;
- `setAt`: rule 13;
- `photo`: whether a `02 6C` is taken (rules 9, 23), with the budget of 20;
- `answer`: what a member asked answers (rules 22, 25);
- `join`: what a founder or moderator sends to a peer that joins (rule 20);
- `asks`: whom a member asks next (rule 21);
- `ladder`: which step a sender keeps, from the sizes of each step (rule 7).

Each client reads the file where the repository keeps it (as `tools/history`) and runs every case in its unit tests:
Android JUnit, iOS XCTest, desktop ctest (the desktop: `reads` and `packets` fed to both of its receive paths, nothing
taken, rule 43). A change set on one phone is seen on the other phone kind by hand before a client's commit is done
(docs/PARITY.md, Definition of done): online, as a member who joins later, and as an observer.

docs/PARITY.md gets the row with the first client commit:

| Id | Feature | Android | iOS | macOS | Windows | Linux |
|---|---|---|---|---|---|---|
| GRP-25 | The photo of a group: set, changed and removed by its founder and moderators, shown in place of its initials to every member, those who join later included (GROUP-PHOTO.md) | no | no | no | no | no |

## 13. Decisions (16.12.2026)

Decided by the coordinator on 16.12.2026, each as proposed; on 17.12.2026, that Android keeps the state in a table of
its own (rule 29); on 22.12.2026, Q6 and Q7. Q1, Q2 and Q4 are the protocol: a change of them after the clients ship
is a new version of the wire.

| | Question | Decided | Other way |
|---|---|---|---|
| Q1 | Who sets the photo | founder and moderators, always (rule 1) | whoever may change the topic: every user too while the topic lock is off, as another messenger's "change group info" |
| Q2 | The size | 512 px and 36,701 bytes in one packet (section 11) | 1,024 px up to about 150 KB in chunks: sharper in the viewer, with the chunk machinery of group files |
| Q3 | A line in the log at a change | yes, local (rule 37), with its two strings in every language of the app | none: the photo changes without a word, as the founder's other settings |
| Q4 | A member who joins while no founder or moderator is online | initials until one comes online (section 11) | members relay the state: anyone could show any picture to newcomers |
| Q5 | The backup | not in it (rule 31) | a section of the backup (PROFILE-BACKUP.md), so a lone founder restored keeps serving it |
| Q6 | What the photo at the head of the dossier says | "Group photo", as both phones said it (rule 38) | "Photo of «G»", the words this contract had first |
| Q7 | A photo changed during the group's call | its face shows the new one at once, as the header does (rule 34) | the photo of the call's start until the call starts again |

## 14. Where it goes

| | Packets and rules | The store | What the screens use |
|---|---|---|---|
| Android | both packet callbacks of `MainActivity` (before the mute check, as `02 66`), new `GroupPhotoRules` (the vectors) and `GroupPhotos` (state, asks, answers, joins; its waits on a scheduled executor as `NewMemberHistorySetting`) | the table `GroupPhoto` (`GroupPhotoBook`, step 10257 of `MainActivity.upgrade_db_schema_do`), the VFS | `GroupPhotos.photo` and `photoKey` for the tiles (`AirRepository`, as a contact's `key@updateTs`), `canEdit`, `set` and `remove`, `addListener` for a change; `GroupPhotos.largeIcon` in `HelperGeneric.get_friend_notification_large_icon` |
| iOS | `OCTSubmanagerGroupsImpl` (both packet paths, `groupPeerJoinWithGroupNumber`), new `OCTGroupPhoto` (the rules, the vectors) | `OCTChat` (a Realm schema step), as `OCTFriend.avatarData` | the photo of a chat, set and remove in `OCTSubmanagerGroups`, observed through Realm; `AirTileView` takes a photo for `.group` |
| Desktop | now: none (rule 43), a test of both paths; later: `Core::onGroupCustomPacket`, `Core::onGroupCustomPrivatePacket` | later: the profile's folder, as `Profile::saveAvatar` | later: `AirTile::paintFace`, `AirSource::groupEntry` |
