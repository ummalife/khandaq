# The moderation of a group: one contract for every Khandaq client (v1)

Version 1, 24.12.2026, written against master `d6972d92b` for the owner's task 51 (parity GRP-33). The founder
and the moderators of a group delete a member's message for everyone, delete all that a member sent, ban a member and
lift the ban. The admins of Khandaq Community, whom its founder knows by their Tox ID, become its moderators by
themselves and name other moderators from the app. Its questions were decided by the coordinator on 24.12.2026
(section 19). No client does it yet: Android comes first, then iOS, then the founder of Khandaq Community, then the
desktop (section 18).

It covers:
- who may do what;
- the sheet that Delete opens for them;
- the entries that say what was done, and their packets;
- how the entries reach the members online and those who come later;
- what a device does with them, history and the members that hold files included;
- what the device of a member removed or banned does;
- the ban list;
- the founder of Khandaq Community;
- what none of it can do.

| File | What |
|---|---|
| `docs/GROUP-MODERATION.md` | this document |
| `tools/groups/build_group_moderation_vectors.py` | the reference (Python, standard library) and the cases |
| `tools/groups/group_moderation_vectors.json` | the vectors that every client and the founder of Khandaq Community run in their tests |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed.

**Not GRP-09, not the hidden list.** Hide their messages (DESIGN-group-mentions-hidden.md section 3) is a person's
own choice on their own device, and the hidden list (GROUP-HIDDEN-LIST.md) is a setting of the group. A ban and Delete
all from are the word of the group's managers for every member. They travel as the hidden list does (section 5), and
share no store and no words with either.

**Words used here.**
- A **manager** is the founder or a moderator of the group, by the role that toxcore gives at that moment
  (`tox_group_self_get_role`, `tox_group_peer_get_role`). A peer whose role toxcore does not know yet is none.
- A member's **key** is their key in the group (`tox_group_peer_get_public_key`), not their Tox ID.
- **Removing** a member is toxcore's kick (`tox_group_mod_kick_peer`): Remove from the group of the member menu
  (GROUP-SETTINGS.md section 7).
- A **message of the group** is one of the group's log, not a message private to the group (a member's private
  message to us, or ours to them).
- A key is **banned here** while the register of that key that this device holds is a ban (rule 12).
- A **removal at a join** is a removal of a banned peer, made when it comes back into the group (rule 28).

## 0. What happens today

- **Delete of a member's message** goes from this device alone (MESSAGE-MENU.md section 2.2, MSG-04).
  - A delete for everyone (`01 42`) is taken only from the author of the message. Every client compares the sender's
    key with the author's key that it stored, and does nothing otherwise:
    - Android: `HelperMessageDelete.takesGroupDelete`;
    - iOS: `OCTSubmanagerGroupsImpl`, `groupTextRowForRetractionInResults` and `groupFileRowForRetractionInResults`;
    - the desktop: `SessionChatLog::applyEffect`.
  - So a manager's `01 42` about another member's message would change nothing anywhere.
- **What a delete leaves.**
  - Each client keeps a mark of what was deleted, so that history does not bring it back:
    - Android `GroupMessageTombstones` and iOS `OCTGroupMessageTombstones`, for 7 days and 512 a group;
    - the desktop the table `deleted_messages`, for 30 days and only while its history is on.
  - The marks are never sent. Only Android sends its own `01 42` again, at most 32 of them, to each member who
    joins.
  - A member who was offline when a `01 42` went keeps the message and shows it. It also serves it to new members:
    through DESIGN-history-new-members.md, docs/NETWORK.md C6 and the members that hold files (GRP-28).
  - On Android and iOS, a `01 42` that comes also leaves the file on the disk and the notification in place.
- **Remove from the group** disconnects the member's group in their toxcore.
  - Every client reconnects a disconnected group by itself (Android's upkeep in `HelperGroup`, iOS
    `OCTSubmanagerGroupsImpl`, the desktop `Core::maintainGroups`).
  - It reconnects with the same key: toxcore's `tox_group_reconnect` keeps it.
  - So a removed member is back within a minute. This is read from the code, not tried.
  - The question before Remove says otherwise: "Coming back takes a new invitation or, in an open group, its key."
  - No client shows anything to the member removed.
- **toxcore has no ban.**
  - Its one sanction is the observer, for at most 30 members. A removal lifts it: `gc_kick_peer` makes the member a
    user first.
  - A leave, then a join by the chat id, gives a new key (`create_new_group`). A reconnect keeps the key.
- **Report** (MSG-10) writes a mail that the person sends to the project's support. Nothing goes to the group.
- **Roles.**
  - Rule 3 of GROUP-SETTINGS.md section 7 holds on Android (`AirGroupModel.canSet`, `AirGroupModel.canKick`) and on
    the desktop (`Air::canSetRole`, `Air::canRemove`): a moderator moves a member or an observer between those two
    roles, and removes them.
  - objcTox on iOS lets only the founder change a role (`+canSetPeerRole:peerRole:selfRole:isSelfPeer:` of
    `OCTSubmanagerGroupsImpl`), so a moderator on iOS has only Remove.
- **Khandaq Community** (the constant `KhandaqCommunity` of each client) has a bot for its founder, which runs on the
  project's server.
  - Its code is `infra/community-founder`.
  - Its admins, a list of Tox IDs that it keeps, are its contacts and give it commands in text: `/peers`, `/mod`,
    `/unmod`, `/mute`, `/unmute`, `/kick`, `/topic` and `/limit`.
  - At each join it makes observer again the keys that it keeps muted.
  - It neither reads nor sends a custom packet, and writes nothing in the group.
  - An admin becomes a moderator only by `/mod`, with a prefix of their own key that they read from `/peers`.

## 1. Who moderates whom

1. **Who may moderate whom.** A manager may moderate a member whom rule 3 of GROUP-SETTINGS.md section 7 lets
    them remove:
    - the founder may moderate anyone but the founder;
    - a moderator may moderate a member or an observer.

    The member's role is the one that toxcore gives now. For a member that toxcore does not list, it is the role
    that this device kept for their key (docs/MEMBERS.md), or member when none was kept. Nobody moderates
    themselves.
2. **What moderating is,** in this contract:
    - deleting a member's message for everyone, and deleting all that a member sent in the group (sections 2 and 6);
    - banning a member and lifting the ban (sections 2 and 9).

    Make observer and Remove from the group stay as GROUP-SETTINGS.md section 7 says. The sheet offers Make
    observer too (rule 7).
3. **Only while the group is connected** on this device (GROUP-SETTINGS.md section 1, rule 3). An action is
    never kept to be sent later. A group that we left offers none of it.
4. **Every group,** Khandaq Community included (section 10). This is unlike the photo of a group and the hidden
    list.
5. **Rule 3 on every client** (Q17). A moderator makes a member an observer, and an observer a member, on
    every client, as Android and the desktop let them today (section 0). From the iOS series of this task on, objcTox's
    `canSetPeerRole` lets a moderator give the role observer or member to a member or an observer, and nothing else,
    as `Air::canSetRole` does.

## 2. The sheet

6. **When.** Delete on another member's message (its menu, MSG-04, or Select) opens the **moderation
    sheet** in place of today's question when all of these hold:
    - we are a manager, and the group is connected;
    - every message chosen is a message of the group, and is either ours with its id or one of a member we may
      moderate (rule 1) that rule 18 can name: a text whose id is not 0, or a file with its 32-byte id;
    - at least one of them is a member's.

    Otherwise Delete asks as today (MESSAGE-MENU.md section 2.2), and a member's message goes from this device alone.
    A member who is not a manager deletes another's message from their own device only, as today (Q1).
7. **What it shows,** in this order (from below on the phones, a dialog on the desktop):
    - today's title, "Delete this message?", or "Delete N messages?" for several;
    - while the members' messages chosen have one author (rule 10), the title **More actions**, then
      these boxes, all off:
      - **Report**, when one message is chosen: MSG-10's mail with the message as it was, opened once the sheet has
        closed;
      - **Delete all from %1**, %1 being the author's name as docs/NAMES.md says;
      - **Ban %1**;
      - **Make observer**, when one message is chosen, while toxcore lists its author and their role is member. It
        is off and greyed while Ban %1 is on, as a ban removes them;
    - **Continue** in the danger colour (Q2), then **Cancel** on the phones.

    There is no box Delete for everyone (Q1): what the sheet deletes, it deletes for everyone.
8. **What Continue does,** in this order:
    1. It makes the entries (section 3):
       - a **deletion** of each message of a member chosen, with what MSG-04 deletes with it (the caption that a
         photo or a video carries, every item of an album);
       - with Delete all from on, a **purge** of the author;
       - with Ban on, a **ban** of the author.

       The device holds them at once, does what sections 6 and 7 say, and sends them to the group
       (rule 23).
    2. Our own messages chosen go by `01 42` (rule 9).
    3. With Ban on, the author is removed right after the entries went, if toxcore lists them. A moderator that
       the founder bans is made a member first: `gc_kick_peer` does it. Step 3 waits for the end of step 2, whether
       ours went or not. When toxcore refuses the removal, that is written to the log, and the toast of the ban
       still shows.
    4. With Make observer on, the author becomes an observer (`tox_group_mod_set_role`).
    5. With Report on, the mail opens.

    After a ban a toast says **"%1 is banned"**. Nothing else is said.

    When the entries cannot be made, nothing of this rule is done: no `01 42`, no Make observer and no mail. A toast
    says why, and the screen is read again at once, so that what no longer holds is not offered:
    - the group is not connected now: the words that the phone says today of a group not connected yet (Android
      "Group is not connected yet. Reconnecting: try again in a moment.", iOS "Group is not connected yet. Wait a
      moment and try again."). The desktop has no such words and says the next ones;
    - our role or the author's changed meanwhile, or the device could not keep the entries: **"Not done. Try
      again."**
9. **Our own messages** go by `01 42`, as Delete for Everyone sends them today, also from the sheet when
    they are among the messages chosen.
10. **Messages of several members** (Select) (Q13). The sheet then shows neither More actions nor its
    boxes: Continue makes the deletion of each message chosen, and sends ours by `01 42`. Delete all from and Ban
    of several authors at once, with how many of them are chosen, are for a later version; the packets do not change
    for it.

## 3. The entries, and which is newer

11. **The entries.** Each group has its entries on each device that reads this contract: what its managers
    did. Each entry is about a member's key K, and is of one of four kinds:
    - a **ban** of K, made at `at`;
    - an **unban** of K, made at `at`;
    - a **purge** of K up to `at`: every message of the group that K sent up to that moment;
    - a **deletion** of one message of the group of K, named by its anchor (rule 18), made at `at`.

    `at` is in Unix seconds, written by the manager who made the entry (rule 13).
12. **Which is newer.**
    - Ban and unban are one register for each key. The entry with the greater `at` holds; at an equal `at`, the ban
      holds.
    - There is one purge for each key: the one with the greater `at`.
    - There is one deletion for each key and anchor: it is held or not. Of two with the same key and anchor, the one
      with the greater `at` is kept.

    Two devices that hold the same entries hold the same state, in whatever order the entries came.
13. **The writer sets `at`.**
    - For a ban, an unban or a purge: `at = max(now, held + 1)`, `held` being the `at` that this device holds for
      the same key: its register for a ban or an unban, its purge for a purge (with none, `now`). So an unban made on
      a clock that is behind is still newer than the ban that this device holds.
    - For a deletion: `at = now`.
14. **An entry is taken** only when all of these hold, checked in this order:
    - it came from a peer whose role toxcore gives as founder or moderator at that moment;
    - it reads (rule 20), and its `at` is at most `now + 300` s on this device's clock, compared unsigned;
    - its key is neither the sender's key nor a key whose role is founder. The role is toxcore's now, else the one
      that was kept (rule 1);
    - when the sender is a moderator, its key is not one whose role is moderator, by the same rule;
    - it is newer than what is held (rule 12), and it is kept within the limits (rule 16).

    The entries of a packet are taken one by one: one that fails is passed over, and the others are taken. An entry
    about our own key is taken as any other (rules 34 and 40). A manager whose messages this device
    hides (GRP-09) is no exception.
15. **Only a manager passes entries on.** A member keeps them for what sections 6 and 7 do, and never sends
    one. A manager sends what it holds, as section 5 says.
16. **Limits** (Q7). For each group, a device holds at most **512** entries of ban, unban and purge together,
    and at most **256** deletions. The founder of Khandaq Community holds the same.
    - When an entry taken makes its store hold one more than its limit, one entry goes from that store: the one with
      the smallest `at`, and of two with the same `at`, the one whose 74 bytes (rule 18) are greater. That can
      be the new entry itself: then it is not taken.
    - An entry that replaces an older one of its key (rule 12) leaves the count as it was, and nothing goes.
    - An entry that went is as one that never came. What it did stops from then on: a key banned only by it is
      banned here no more, and a message that it named or purged can come back with history. What it took away does
      not come back by itself.
    - The count and the digest (rule 19) are those of the entries held.

    This order agrees with rule 12: of a ban and an unban of one key at the same `at`, the ban, which rule 12 keeps,
    is also the one that the limits keep. So two devices that met hold the same entries, whatever the order in which
    they came.

## 4. The packets

All numbers are big-endian. `magic` is `66 77 88 11 34 35`. These are lossless group custom packets under **version
`0x02`**, which every shipped client drops (section 12).
- Their ids are below `0x80`, so a Java `byte` reads them as positive.
- `0x6E` is the map that joins the parts of a long text (docs/LONG-TEXTS.md, section 7.3), and `0x71` for the topics of
  a group (DESIGN-group-topics.md). So this contract takes `0x6F` and `0x70`, which are free in every client.
- DESIGN-ngc-signed-history-sync.md section 5.1 names the four.

| Packet | Bytes | Layout |
|---|---|---|
| `02 6F` entries | 10 + 74 * n, n from 0 to 18 | `magic | 02 | 6F | flags u8 | n u8 | n entries` |
| `02 70` state or ask | 43 | `magic | 02 | 70 | kind u8 | count u16 | digest (32)` |

17. **`02 6F`, the entries.** `n` is how many entries follow, from 0 to 18. `flags`:
    - bit 0 (`0x01`), **a change**: set only on what a manager sends to the group when it acts (rule 23);
    - bit 1 (`0x02`), **the last** packet of an answer (rule 27);
    - bits 2 to 7 are sent as 0 and ignored when read.
18. **An entry** is 74 bytes: `kind u8 | key (32) | at u64 | anchor kind u8 | anchor (32)`.
    - `kind`: `01` ban, `02` unban, `03` purge, `04` deletion. Any other kind belongs to a later version.
    - `key` is not 32 zero bytes, and `at` is not 0.
    - A ban, an unban or a purge has the anchor kind `00` and an anchor of 32 zero bytes.
    - A deletion has one of two anchor kinds:
      - `01` for a text: its id (the u32 of its `01 42` and of the history, not 0) in the anchor's first 4 bytes,
        and 28 zero bytes after it;
      - `02` for a file: its 32-byte file id (the anchor of a file's `01 42`), not all zero.

    The anchor of a reaction (`01 43`) is written the same way.
19. **The digest** of a device's entries for a group is SHA-256 over the 15 ASCII bytes `KQ moderation 1`,
    then every entry that it holds, each as its 74 bytes, in ascending order of those bytes.
    - The register of a key is written as a ban or an unban with its `at`.
    - A purge is written with its `at`, a deletion with its anchor and its `at`.
    - The `count` is how many entries there are, from 0 to 768.
    - With none, the digest is SHA-256 over the 15 bytes alone, and the count is 0.
20. **A receiver drops**, without a word:
    - a `02 6F` shorter than 10 bytes, one whose `n` (its byte 9) is over 18, and one whose length is not
      `10 + 74 * n`;
    - a `02 70` of any length but 43, or whose kind is not `01` or `02`.

    Inside a `02 6F`, it passes over an entry that is not as rule 18 says, checked in this order: its kind is
    not `01` to `04`; its key is 32 zero bytes; its `at` is 0; its anchor kind and anchor are not those of its kind.
21. **`02 70`.**
    - Kind `01`, **the state**, is a manager's: its count and its digest for the group. A state from a peer that is
      not a manager is dropped.
    - Kind `02`, **the ask**, is a joiner's: its own count and its own digest.
22. **Where they go.**
    - A `02 6F` with bit 0 goes to the whole group (`tox_group_send_custom_packet`, lossless).
    - Every other `02 6F`, and every `02 70`, goes to one peer (`tox_group_send_custom_private_packet`, lossless).
    - A packet that comes by the other way is read as it is.

## 5. How they travel

23. **At an action** (rules 8 and 43; a command of the founder, rule 55):
    - the manager's device holds the new entries at once, and does what sections 6 and 7 say;
    - it sends them to the group with bit 0, 18 to a packet, at once: each action names its own messages and keys,
      and none of them waits for another;
    - each member takes them by rule 14.
24. **To a peer that joins.** Each manager that holds at least one entry for the group sends the
    **state** to a peer that joins.
    - "Joins" is toxcore's peer join of another peer (`tox_callback_group_peer_join`): a member new to the group, one
      who comes back online, and every peer that the manager meets when it comes online itself.
    - The peer's role is not observer.
    - The state goes private, **5 + random(0..6) s** after the join, if the sender is still a manager then and the
      peer is still there and still not an observer.
    - A member that a manager makes member from observer counts as a peer that joins.
25. **The joiner** compares a state with its own count and digest.
    - Equal: nothing.
    - Different: it sends that manager the **ask**, private, unless an ask of its own is waiting. It takes the answer
      by rule 14, part by part as it comes.
    - An ask waits at most **10 s** for the packet with bit 1.
    - A device asks at most **3 times** for each join of its own, one at a time. It asks the managers whose states
      differ, in the order the states came, each compared with what it holds when its turn comes. If a state still
      differs after an answer, the next such manager is asked. A later state of a manager replaces its earlier one
      that waits, and goes last.
26. **An observer gets no state.** toxcore drops what an observer sends, so it could not ask. It takes
    what goes to the group (rule 23), and gets the state once it is made a member (rule 24).
27. **The answer.** A manager that is asked sends every entry that it holds for the group, in ascending order
    of their 74 bytes, private, in `02 6F` packets of 18 each, the last one with bit 1. With none held, it sends one
    packet with no entry and bit 1.
    - It answers at most one ask of a peer in any **60 s**, and at most **10** asks of a group in any 60 s. The
      founder of Khandaq Community answers at most 60. An ask past these is dropped, and only an ask answered counts.
    - It does not answer an ask whose count and digest are the same as its own.
    - A member never answers an ask.
28. **A banned peer that joins.** A manager online acts on toxcore's peer join of a key that is banned here,
    when toxcore gives that key's role as member or observer:
    - it sends that peer, private, a `02 6F` with the ban of its key and no flag. It sends it at once, and again
      right before the removal: the first can come before that peer's toxcore knows our role
      (GROUP-HIDDEN-LIST.md rule 14);
    - it removes the peer (`tox_group_mod_kick_peer`) if the peer is still there: **3 s** after the join if it is the
      founder, otherwise **5 + random(0..4) s** after it. The founder of Khandaq Community, always online, comes
      first, and two moderators seldom both do it.

    This is how an older client, which comes back by itself, is kept out (Q5). A banned key whose role is moderator
    is not removed at a join: only the founder removes a moderator, and the founder's ban of a moderator made them a
    member when it removed them (rule 8).
29. toxcore's resend after a new handshake is not changed for these packets. What a broken connection lost
    comes again at the next join. In a private group toxcore reads the bans among them, to keep nothing more for
    a member banned while it is away (NETWORK.md rule 73).

## 6. What a device does with an entry

Each entry takes effect when it is taken, and holds while the device holds it (rule 16).

30. **A deletion** of a message of K. The message of the group whose author is K and whose anchor is the
    entry's goes from this device as its author's `01 42` makes it go (MSG-04):
    - its row goes, with its reactions and its earlier versions;
    - a reply that quotes it then says that the message was deleted;
    - a text matches a row that holds K as its author's key;
    - a file matches by its id, and by K too where the row holds its author's key.

    It also does more than a `01 42` does today on the phones (Q16): the copy of its file that the app keeps goes
    from the disk (a copy that the person saved out of the app stays), its transfer stops, and a notification of it
    is withdrawn. From this contract on, the author's own `01 42` does the same on every client. A message that is
    not here yet is not stored when it comes (rule 36).
31. **A purge** of K up to T. The messages of the group whose author is K go as rule 30 says (K's
    reactions to other messages stay). Which ones go depends on how the purge came:
    - taken with bit 0, at the moment of the action: every one that this device holds then;
    - taken any other way (in an answer, rule 27): every one whose time on this device, as the chat shows
      it, is at most T.

    From then on, a message of K with a time at most T is not stored (rule 36). What K sends later is
    taken as any member's, unless K is banned here (rule 32).
32. **A ban** of K (Q3) keeps K out of the group. It hides nothing that K wrote:
    - what K sent before the ban stays as it is, shown, counted and served as any member's. Delete all from is what
      takes it away (rule 31);
    - while K is banned here, what K sends to the group live is not taken: a message, a file, an edit or a reaction.
      Their `01 42` of a message of their own is taken as today;
    - a message of K with a time after the ban's `at` is neither stored nor served
      (rules 36 and 37);
    - a manager's device removes K at their joins (rule 28), and K's own device leaves (rule 40).
33. **An unban** of K, newer than the ban, lifts only the ban (Q3): managers stop removing K at their joins,
    and what K sends from then on is taken. Nothing comes back: what was not taken while K was banned stays away,
    and a purge or a deletion of K holds.
34. **Our own key.** A deletion or a purge takes our messages from this device too. A ban of our key is
    rule 40.
35. **Nothing is said** to a member when an entry is taken: no line, no toast, no notification (Q14).

## 7. History and the holders

36. **Not stored.** A message of the group that comes, live or by any way of history, is not stored when:
    - a deletion that is held names it (its author and its anchor);
    - a purge of its author that is held has an `at` at or after the message's time;
    - or a ban of its author that is held has an `at` before the message's time.

    The time of a message that comes live is now on this device; and while its author is banned here, it is not
    taken live whatever its time (rule 32). The ways of history are:
    - the sync of the last 130 minutes (`01 01` to `01 03`);
    - the long catch-up (docs/NETWORK.md C6);
    - the history for new members (`02 60` to `02 65`);
    - signed history (`02 02`, `02 03`);
    - the record of a file (`02 53`), and a file from a member that holds it (`02 54`, GRP-28);
    - our own text relayed back;
    - a live file (`01 11` to `01 14`, `02 12` to `02 14`) whose id a deletion names.

    A row of a file that this device stored before the entry came, as a ban leaves it (rule 32), takes none of the
    file's bytes when this rule holds for it, by its author and its time on this device as the chat shows it: none
    of the file's sources is asked for them, and a BEGIN of them from a member that holds the file (`02 54`) is not
    taken.

    This holds from the moment the entry is taken, for a file under way too: its transfer stops and the bytes that
    came of it go, as rule 30 says of a deletion. So does a file that a member sent live and that is under way when
    their ban is taken, whenever it began (rule 32). A row of the history that a member wrote before their ban
    still takes its bytes from the members that hold it.
37. **Never served.** A device serves no message for which rule 36 holds, by any of those ways,
    even one that it stored before the entry came. Each client checks its entries where it reads the rows that it
    serves (section 17), on top of what it checks today.
38. **The marks of today** (section 0) stay as they are. A client MAY also write a deletion there, under the
    author's key, so that its checks of today hold it. The entries decide.

## 8. A member removed or banned: their own device

39. **Removed** (Q4). toxcore says that we were removed by its moderation event of a kick whose target is our
    own peer. Then the device:
    - does not join the group again by itself, now or after a restart;
    - leaves it in toxcore (`tox_group_leave`). The notice that this sends reaches nobody now;
    - keeps it in the chat list as a group that we left with its history (GROUP-SETTINGS.md section 8, rule 2);
    - shows **"You were removed from this group."** in place of the field.

    To come back, the person joins again as rule 4 there says: by an invitation, or for an open group by its ID or
    link, as a new member with a new key. This is what the question before Remove promises, and nothing stops it
    while they are not banned.
40. **Banned** (Q5). A ban of our own key, taken by rule 14, does the same at once, whether the
    removal has come or not. The line is **"You were banned from this group."**.
    - While the group stays in the list with that line, joining it again (rule 4 there: an invitation, its ID or its
      link) is refused, and a toast says the same line.
    - Delete of the group (GROUP-SETTINGS.md section 8, rule 5) takes the line with it, and the refusal.
41. **Khandaq Community,** once removed or banned, is not joined again by itself, as after a leave
    (GROUP-SETTINGS.md section 8, rule 7).
42. **Any manager's removal.** Rule 39 holds whoever removed us, a manager on an older client
    included, because the removal is toxcore's.

## 9. The ban list and the member menu

43. **The member menu** (GROUP-SETTINGS.md section 7, rule 2) gets **Ban**, in the danger colour, after Remove
    from the group. It is offered when all of these hold:
    - we are a manager, and we may moderate the member (rule 1);
    - their key is known, listed or not: a ban needs no peer number;
    - they are not banned here;
    - the group is connected.

    **Unban** takes its place when they are banned here. Ban asks once:
    - **"Ban %1?"**;
    - **"They are removed from the group, and removed again whenever they come back with this key. Their messages
      stay. Joining again with a new key is not stopped."**;
    - **Ban** in the danger colour, then **Cancel**.

    It makes the ban (rule 23), removes them while toxcore lists them (rule 8, step 3), and
    the toast of rule 8 follows. A ban that cannot be made is told as rule 8 says.

    Ban, or Unban in its place, stands right after Remove from the group, and last when Remove is not offered.
44. **The ban list.** For a manager, the group's dossier shows a row **Banned** among the settings of the
    group (GROUP-SETTINGS.md section 5), with how many keys are banned here, while at least one is.
    - The row opens the list, newest ban first (of two at the same second, the smaller key first, as in rule 47).
      Each key shows the name that this device saw last for it (docs/MEMBERS.md; with none, the first 8 characters
      of the key) and the day of the ban, with **Unban**.
    - Unban, here and in the menu, asks once: **"Unban %1?"** with **Unban** and **Cancel**. It makes the unban
      (rule 23), and a toast says **"%1 is no longer banned"**. An unban that cannot be made is told as rule 8 says.
    - Once the last ban is lifted, the list says **"No one is banned"**.
45. **Not for the others.** A member who is not a manager sees neither the row nor the items (Q8).

## 10. Khandaq Community and its founder

The founder of Khandaq Community is a bot (section 0). With this contract it does three new things:
- it makes its admins moderators by itself;
- it changes roles for them when they ask from the app;
- it keeps the entries and enforces them.

### 10.1 An admin becomes a moderator by itself

46. **The link** between an admin and their key in the group is made by **member proof**
    (DESIGN-group-member-proof.md section 2), which every shipped client answers (Q9).
    - The founder asks the admin's device the question of packet 162 why `03` about a member's key.
    - The device says yes only when it holds the group with that key, now or before (section 5 there).
    - A yes is the link. A yes or a no counts only from the admin asked, while its question waits; any other
      answer is dropped.
47. **Whom it asks.** For each admin who is online as its contact, the founder asks about each key of a member
    that toxcore lists:
    - the newest join first (of two at the same second, the smaller key first), and each key once. A no is kept in
      memory until the founder restarts: a key never changes hands. Of the 4096 questions and answers that it keeps
      at most, the oldest answer makes room first, and while all of them wait for their answer, no question goes;
    - a question with no answer goes with the admin's connection and is asked again at their next one; a question
      that toxcore does not send goes again 3 s later;
    - a member who joins goes to the front of every admin's queue;
    - at most one question per admin every **3 s**, under the 30 answers a minute that a client gives a contact;
    - neither its own key nor a key that is linked already is asked about.
48. **A link made** is kept in the founder's state, in `admin-keys.txt`: one line per admin, with the key of
    their Tox ID, their key in the group, and whether the link made that key a moderator (`link`) or not (`other`).
    The founder gives that key the role moderator (`tox_group_mod_set_role`) whenever toxcore lists it as a member
    or an observer: at once, and at each join of it. It takes the key off `muted.txt` as `/mod` does, so that its
    own pass over `muted.txt` never makes it an observer again. A key that is a moderator already keeps its role,
    and its line says `other`; a role that the founder sets by a command, or by its pass over `muted.txt`, makes the
    line say `other` too.
    - A key banned here is not made a moderator. Its line stays, and the log says so at each join, with tags only.
    - `/unmod`, `/mute` and `/unmute` of the key of an admin on the list hold until its next join, when this rule
      makes it a moderator again: only taking that admin off the list ends that. The reply goes in text to the admin
      who gave the command alone, as every reply to a command does, and says whose key it is by the admin's tag and
      the name that their contact gives itself; the log says the same with tags only.
    - `admin-keys.txt` is read at the start, and written whole and then renamed into place at each change. A file
      that is there and cannot be read is never written, and its links are kept in memory. A line each hour counts
      the questions, the answers and the roles that the links set.
49. **A new key of an admin.**
    - An admin who joins again as a new member has a new key. Rule 47 links it, and the link moves to it.
    - A yes about a key that joined before the key linked now, while toxcore lists that one, leaves the link where
      it is: it is an older key of the same admin.
    - The old key stays in toxcore's list of moderators, as toxcore removes a moderator only while they are in the
      group.
    - When an admin is taken off the list of admins, their line stays until the next join of their key. Then the
      founder makes the key a member only when the line says `link`, toxcore gives it as a moderator, and no line
      of an admin on the list links it, and the line goes; when toxcore refuses, the line stays for the next join. A
      line that says `other` goes with no change of role, at the start or at that join.

### 10.2 An admin names moderators from the app

50. **The founder's word** (packet 162 why `06`, section 10.4) goes to each admin at each of their connections,
    and when one is added or taken off. It says that this is the founder of the group, and that they are, or are no
    longer, its admin. A word that toxcore does not send goes again 3 s later, while the admin is online. The
    founder of Khandaq Community takes an admin off only at its start, when it removes their contact too, so it
    never says `00`: the app drops the items when that contact goes offline (rule 51).
51. **The app checks the word** by member proof (Q10).
    - On the word of a contact F about a group G that the app is a member of, it asks F the question of why `03`
      about the key of G's founder: the peer that toxcore gives as founder, while it is online.
    - A word from a number that is no contact, or about a group that the app does not hold, is dropped at once.
    - A word that comes while toxcore gives no founder of G (G not connected yet, or its founder not online) waits
      in memory, one for G at most: a newer word takes its place. It goes when F goes offline or takes it back,
      when G is left or deleted, at a new session, and 10 minutes after it came. Once toxcore gives a founder, at
      our join of G or at a peer's, it is checked again from the start: F still a contact, G still held, and the
      question of member proof, as for a word that has just come.
    - The founder answers that question about its own key as any client does (DESIGN-group-member-proof.md
      section 5).
    - A yes from F makes F the founder's contact for G. That is held in memory while F is online and its word
      stands, one for G, and goes when G is left or deleted and at a new session.
    - A no, or no answer in **10 s**, and the word is dropped.

    The yes is F's own: it keeps the items from a contact that does not hold G as its founder, not from one whose
    app answers falsely (rule 68).
52. **The items.** G's member menu offers these while the word stands and toxcore gives us the role
    moderator:
    - **Make moderator** for a member or an observer;
    - **Make member** for a moderator.

    They are offered for a member that toxcore lists, never for ourselves or the founder, and each is asked once, as
    a change of role is (GROUP-SETTINGS.md section 7, rule 2). They come first among the changes of role, before the
    ones that toxcore lets us make ourselves. The choice goes to F as packet 162 why `07`, and F answers with why
    `08`:
    - done: today's toast of a change of role, without its Undo, which would be another ask;
    - not in the group now: "%1 is not in the group now";
    - any other refusal: the failure of a change of role of today ("Could not change member role." on the phones);
    - no answer in **10 s**: **"The founder did not answer"**.
53. **The founder answers a why `07`** as rule 57 says, checked in this order: at most 10 a
    minute from each contact, every why `07` counted; only from a contact on its list of admins; only for its own
    group and a role of `01` or `02`; only for a member that toxcore lists; only as rule 3 of GROUP-SETTINGS.md
    section 7 lets the founder: never on itself, and never giving the role founder; never making a key banned here
    a moderator. Then a role that is theirs already is `03`, and a change that toxcore refuses `04`.
    - The founder sets the role from its main loop, never inside toxcore, as one that it sets by a command: a key
      made a moderator or a member comes off `muted.txt`, as `/mod` and `/unmute` take it off, and a line of rule
      48 of that key says `other`.
    - Make member of a key that rule 48 links to an admin on the list is done (`00`), as `/unmod` is: rule 48
      makes it a moderator again at its next join, which the answer cannot say. The log says who asked, then whose
      key it is and that it is a moderator again at its next join, with tags only.

### 10.3 The founder keeps the entries

54. **The founder keeps the entries.** It reads `02 6F` and `02 70` as a manager's device does
    (sections 3 to 5). It keeps its entries in `moderation.txt` in its state, written whole and then renamed into
    place. It:
    - sends the state at joins (rule 24);
    - answers asks (rule 27);
    - removes a banned peer that joins (rule 28), and a banned moderator too, unlike a device: the ban goes at once
      and again right before the removal, 3 s after the join, and `gc_kick_peer` makes them a member first. A key
      banned here that toxcore gives as a member or an observer while it is in the group, as after `/unmod`,
      `/mute`, a link or a why `07`, is removed in the same way, 3 s after that change.

    The role of an entry's key (rules 1 and 14) is, for the founder, in this order: its own for its own key;
    moderator for a key that rule 48 links to an admin on the list, whatever toxcore gives; toxcore's while it
    lists the key; moderator for a key in `moderators.txt`; the role it kept in memory; else member.
    - The founder takes a peer for a moderator only when toxcore's list of moderators holds their key, made from an
      entry of the list as the start below makes the keys of `moderators.txt`. A peer that toxcore gives as a
      moderator while the list does not hold their key is a member to the founder, as the sender of an entry or a
      state, as the key of an entry, for `moderators.txt`, which does not keep their key, in `/peers` and the
      commands, which take the role that `/peers` gives, and in its pass over `muted.txt`, which makes their key
      an observer again while it keeps them muted, as a member's. One line of the log says so, at most one an hour
      about a key.
    - `moderators.txt` in its state holds the keys that the founder knows as moderators, one a line in 64 hex
      digits, written whole and then renamed into place at each change. A key goes in when toxcore gives it as a
      moderator, at its join, at a change of role or with a packet, and goes out when toxcore gives it another
      role. So a moderator's entry about a moderator who is not online is not taken, after a restart too.
    - When `moderators.txt` is not there at its start, the founder writes it at once with the moderators of
      toxcore's own list, which its save keeps: a moderator made before the founder kept the file is one from its
      first start with it, before their next join. That list holds each moderator's signature key, and toxcore
      makes a member's key from it (`create_extended_keypair`): the founder makes each key the same way. Its own
      key and an entry that gives no key are left out, and one line of the log says how many keys it took and how
      many it left out; a key that rule 48 links to an admin on the list is kept, as at a change of role. A file
      that is there, read or not, is never filled from the list.
    - A file that is there and cannot be read is never written. While it cannot be read, a key that toxcore does
      not list counts as a moderator, and no moderator's entry about it is taken.
55. **Four new commands** for its admins, in text as the others:
    - `/ban <prefix or key>`;
    - `/unban <prefix or key>`;
    - `/purge <prefix or key>` (Delete all from);
    - `/bans`, the list.

    A prefix names a member that toxcore lists, as `/kick` does, or a key banned here, by the tag that `/bans`
    shows; one that more than one of these keys has, a key online and a key banned as well, names none, and the
    reply asks for more digits. A whole key, 64 hex characters, names one who is not online. The entries go to the
    group by rule 23, and `/ban` removes the member while toxcore lists them.
    - A tag, in `/peers`, in `/bans` and in every reply, is the first 16 hex digits of a key; the log keeps 8. The
      replies of `/ban`, `/unban` and `/purge` name the key by its tag, and by its nick while toxcore lists it.
    - `/ban` and `/mod` take a prefix of at least 16 digits, or a whole key: a shorter one is refused, and the reply
      asks for 16. `/unban`, `/unmod`, `/kick`, `/mute` and `/unmute` take any prefix.
    - `/purge` with a prefix deletes nothing: the reply names the key and gives it whole, to send `/purge` with.
      Only `/purge` with a whole key makes the purge.
    - `/mod` of a key banned here is refused: the reply says to `/unban` it first.
    - `/ban` of a key that is banned here already, and `/unban` of one that is not, say so and make no entry.
      `/purge` makes a new purge each time, at the `at` of rule 13.
    - `/ban` and `/purge` of a key that rule 48 links to an admin on the list are refused, with a prefix as with a
      whole key, as rule 48 would make the key a moderator again at its next join: the reply says that it is the
      group key of that admin, by their tag and name, and that they come off `admins.txt` first. `/unban` is never
      refused for that.
    - `/bans` lists the keys banned here, newest first as in rule 44: each by its tag, the day of the ban in UTC,
      and its nick while toxcore lists the key; at most 40 lines, then how many more.
    - None of them makes an entry about the founder's own key (rule 14), nor names it for a purge, and while the
      group is not connected on the founder, `/ban`, `/unban` and `/purge` are refused, with a prefix too (rule 3).
56. **Its code** (Q11): `infra/community-founder/` in master, merged on its own before the founder's series, whose
    changes follow it there. Its README and its code name no server, no path on one and no address, as the
    repository is public. Running the founder on the server is not part of the clients' work.

### 10.4 Packet 162 of the founder

| Why | Bytes | From | Layout |
|---|---|---|---|
| `06` the founder's word | 38 | the founder to an admin | `A2 4B 51 01 06 | chat id (32) | admin u8` |
| `07` a role asked | 74 | an admin to the founder | `A2 4B 51 01 07 | chat id (32) | member key (32) | role u8 | nonce u32` |
| `08` the answer | 10 | the founder to an admin | `A2 4B 51 01 08 | nonce u32 | result u8` |

57. **Fields.**
    - `admin`: `01` you are my admin, `00` you are not.
    - `role`: toxcore's numbers, `01` moderator and `02` member. Any other is refused with `02`.
    - `nonce`: the asker's, given back as it came.
    - `result`:

      | Value | Meaning |
      |---|---|
      | `00` | done |
      | `01` | not in the group now |
      | `02` | not allowed (rule 53) |
      | `03` | the role is theirs already |
      | `04` | toxcore refused |
      | `05` | you are not my admin |
      | `06` | too many asks |

      Any other value is read as `04`.
58. **Drops.** A receiver drops, without a word:
    - a why `06`, `07` or `08` of another length;
    - a why `06` whose `admin` is neither `00` nor `01`;
    - in an app, a why `08` whose nonce it is not waiting for.

    Why `03` to `05` stay as DESIGN-group-member-proof.md says.

## 11. What it cannot do

59. **A new key comes in.** A ban is of a key, as toxcore's roles are.
    - A banned member who joins again as a new member comes with a key that no ban names: after Delete of the group,
      by the group's ID, its link or an invitation, or from another profile or another device. Our own client
      refuses it only while it keeps the group with its line (rule 40).
    - A group by invitation only keeps them out while nobody invites them.
    - The question before Ban says it (rule 43).
60. **Older clients and other Tox apps** drop the packets (section 12).
    - A deletion, a purge or a ban changes nothing there. They show what was deleted, and serve it to new members.
    - A manager's older client neither removes a banned member at a join nor sends the state.
    - An older client that was removed or banned joins again by itself. It is removed again at each join, by the
      founder of Khandaq Community and by the managers online (rule 28).
61. **Devices that were away** keep what was deleted, show it and serve it until they meet a manager online
    (rule 24). In Khandaq Community the founder is always online, so that happens at their next join.
62. **A new member** who joins while no manager is online gets the history that its holders give. A
    holder that reads this contract gives nothing that rule 36 keeps out (rule 37). An older
    holder gives what it has.
63. **The limits** (rule 16). An entry that went from the store no longer stops a message from
    coming back from a holder that missed it, nor a banned key from coming back.
64. **Clocks.** A purge taken late (rule 31), and a ban against what history brings
    (rule 36), compare the time that a device shows with the manager's clock. A few minutes either way may
    keep or take a message written then. That time is the one that the author's app wrote, taken as it comes: a
    message that a changed app dated before the ban can still come from an older holder when the ban was made
    without Delete all from, while one that Delete all from covers (a time at most its `at`) is not taken.
65. **The time before a removal.** A banned peer is in the group, and reads what comes:
    - between its join and its removal at a join, 3 to 9 s;
    - while no manager is online.

    What it sends then is not taken by our clients (rule 32). A device that has not got the ban yet, as one
    just back online, takes it, and it stays: a ban hides nothing (Q3).
66. **An observer** who joins takes no state (rule 26). What was done while it was away
    waits until it is made a member.
67. **A device takes the sender's word, not the maker's.**
    - An entry stands after its maker stops being a manager, until a manager undoes it.
    - A moderator can ban a moderator, or the founder, whose role a device does not know (rule 14), until the
      founder lifts the ban.
    - After an unban, history can bring what the member sent while banned, from a holder that kept it.
68. **The word of an app is taken as it comes.**
    - A contact whose app answers member proof falsely gets the items of rule 52 for a group of which it is not
      the founder. They change nothing in the group: only its founder sets roles. That contact learns the member
      chosen, and its answer can show the toast of a change that did not happen.
    - The founder of Khandaq Community takes the yes of an admin's device as it comes (rule 46). A changed app
      could name another member's key, as `/mod` can.
69. **Khandaq Community.**
    - The old keys of its admins stay in toxcore's list of moderators (at most 100).
    - An admin whose app does not answer member proof is made moderator only by `/mod`.

## 12. Older clients and other apps

70. **`02 6F` and `02 70` are dropped,** silently, by version and id, as read on master `d6972d92b`:
    - Android: both group callbacks of `MainActivity` test each id of version 2 by its value, one by one or through a
      reader that names its own ids. `0x6F` and `0x70` fall through every branch.
    - iOS: `OCTSubmanagerGroupsImpl` hands a packet to each reader in turn, and each reader names its ids. None takes
      `0x6F` or `0x70`.
    - The desktop: `Core::onGroupCustomPacket` and `Core::onGroupCustomPrivatePacket` name `02 60` to `02 66`,
      `02 68`, `02 69` and `02 6D`. They hand the rest to `Core::handleNgcFileTransferPacket`, whose gate lets
      through only version 1 and `02 12` to `02 14`.
71. **Packet 162 of why `06` to `08` is dropped.** The readers take only:
    - why `01` and `02`: Android `GroupInviteMembers`, iOS `OCTGroupContactExchange`, the desktop's invite reader;
    - why `03` to `05`: Android `GroupMemberProof`, iOS `OCTGroupContactExchange`, the desktop's
      `Air::MemberProof::read`.

    See DESIGN-group-member-proof.md section 2, Receiving, rule 2.
72. **toxcore's moderation** works between every client as today. On an older client a ban is a removal
    that it comes back from, and a manager's deletion is nothing.

## 13. Words

New words, in English, with Russian, Arabic and Chinese as the table gives them, word for word. In the commit
that first shows them, they reach every language that each client offers
(`tools/app-languages/offered.json`), where the words of its group screens are:
- iOS: the 37 `Localizable.strings` of those languages, English included;
- Android: the 37 `values` folders that hold `strings_air_groups.xml`, the default and 36 languages;
- the desktop: its 36 built translations and English.

The words that exist are taken as they are:
- Delete and Cancel;
- Report, Make observer, Make moderator and Make member;
- "Delete this message?" and its plural;
- "%1 is not in the group now", and the failure of a change of role;
- the words of a group not connected yet, on the phones (rule 8);
- the toasts of a change of role.

Continue is a word of the sheet's own. The phones have it for other screens (Android `air_rekey_continue`, iOS
`air_space_create_verb`), and its translations may be taken from there; the desktop has none.

| Words | Where | ru | ar | zh |
|---|---|---|---|---|
| More actions | the sheet (rule 7) | Ещё действия | إجراءات أخرى | 更多操作 |
| Delete all from %1 | the sheet | Удалить всё от %1 | حذف كل رسائل %1 | 删除 %1 的全部消息 |
| Ban %1 | the sheet | Заблокировать %1 | حظر %1 | 封禁 %1 |
| Continue | the sheet's button | Продолжить | متابعة | 继续 |
| %1 is banned | a toast (rule 8) | Пользователь %1 заблокирован | تم حظر %1 | 已封禁 %1 |
| Ban | the member menu (rule 43) | Заблокировать | حظر | 封禁 |
| Ban %1? | its question | Заблокировать %1? | حظر %1؟ | 要封禁 %1 吗？ |
| They are removed from the group, and removed again whenever they come back with this key. Their messages stay. Joining again with a new key is not stopped. | its question | Участника исключат из группы и будут исключать снова каждый раз, когда он вернётся с этим ключом. Его сообщения останутся. Повторному входу с новым ключом это не помешает. | ستتم إزالته من المجموعة، ثم إزالته مجددًا كلما عاد بهذا المفتاح. تبقى رسائله. لا يُمنع من الانضمام مجددًا بمفتاح جديد. | 对方会被移出群组，并且每次用这个密钥回来时都会再次被移出。对方的消息会保留。用新密钥重新加入不会被阻止。 |
| Unban | the member menu, the ban list (rule 44) | Разблокировать | إلغاء الحظر | 解除封禁 |
| Unban %1? | its question | Разблокировать %1? | إلغاء حظر %1؟ | 要解除封禁 %1 吗？ |
| %1 is no longer banned | a toast | Пользователь %1 разблокирован | لم يعد %1 محظورًا | 已解除对 %1 的封禁 |
| Banned | the dossier's row, the list's title | Заблокированные | المحظورون | 已封禁 |
| No one is banned | the list with none | Никто не заблокирован | لا أحد محظور | 没有人被封禁 |
| You were removed from this group. | in place of the field (rule 39) | Вас исключили из этой группы. | تمت إزالتك من هذه المجموعة. | 你已被移出该群组。 |
| You were banned from this group. | in place of the field, and the toast of a join refused (rule 40) | Вас заблокировали в этой группе. | تم حظرك من هذه المجموعة. | 你已被禁止加入该群组。 |
| The founder did not answer | a toast (rule 52) | Основатель не ответил | لم يرد المؤسس | 创建者没有回复 |
| Not done. Try again. | a toast of what cannot be made (rule 8) | Не выполнено. Попробуйте снова. | لم يتم ذلك. حاول مرة أخرى. | 未完成。请重试。 |

The founder's answers to its commands are in English, as its other answers are.

## 14. On the device

73. **What is kept,** for each group, with the profile: its entries (rule 11), and nothing more (not who
    sent them). They are kept under keys of their own, without a step of a database:
    - Android in the app's preferences, as `GroupHiddenList` keeps its state;
    - iOS in `OCTNgcKeyValue` rows, as `OCTGroupHiddenLists` does;
    - the desktop in `LocalStore`.

    The line of rule 39 or 40 is kept with the group, as its mark of a group that we left is.
74. **Gone with the group.** Delete of a group, and Leave and delete the history, delete its entries and its
    line. Leave and keep the history keeps them unchanged.
75. **Not in a backup** (docs/PROFILE-BACKUP.md). After a restore, the entries come again from a manager at the
    next join.
76. **Spaces.** Each space keeps its own (DESIGN-spaces.md).
77. **Logs** may say how many entries came or went for a group, by its local number. Never a key or a name.

## 15. Why this way

- **A packet of its own for a manager's deletion, not `01 42`.** Every shipped client takes `01 42` from the author
  alone, and goes on doing so. A new packet that names the author keeps the old rule whole for authors, and older
  clients drop it cleanly.
- **Entries that are kept, not events that pass.** A delete that goes once reaches the members online, and history
  and the holders bring it back to everyone else: section 0 shows that gap. An entry that is kept and given at each
  join reaches each member the next time they meet a manager, and the founder of Khandaq Community is always there.
- **A state and an ask, rather than every entry to every joiner** (Q6). A join, which on a phone comes with each new
  network, costs 43 bytes per manager while nothing changed. The entries go only to a device that lacks them.
- **No box, and Continue** (Q1, Q2). A manager who deletes a member's message deletes it for the group; one who wants
  it gone only from their own device is not the case the owner asked for. The sheet does several things at once, and
  Continue says so.
- **A ban keeps out, it hides nothing** (Q3). What a member wrote stays until Delete all from takes it, and an unban
  gives back only the way in. What a banned key sends is not taken, so its returns on an older client, each a few
  seconds long, show nothing on ours.
- **A removed device stops,** as the question before Remove promises (Q4). Without that, a removal lasts the seconds
  that a reconnect takes, and a ban could never stop a device that reads this contract.
- **One order for which is newer and for the limits** (Q7), so that two devices that met hold the same entries
  whatever came first, and a state that differs is asked for once.
- **Member proof for the founder's admins** (Q9). Shipped clients already answer it, so an admin's app becomes a
  moderator as soon as the founder is updated, before any release of the apps. The yes comes from the device that
  holds the key, not from a claim. It costs one question per member online the first time, at most 20 a minute.
- **The founder's word, checked by member proof** (Q10), rather than the founder's Tox ID built into the apps.
  Nothing in the apps changes if the founder ever has a new ID. What a false word can do is bounded by
  rule 68.

## 16. Tests and vectors

`tools/groups/group_moderation_vectors.json` holds, each case with what it comes to:
- `constants`;
- `packets`: `02 6F`, `02 70` and packet 162 why `06` to `08`, built from their fields byte by byte, and what a
  receiver reads from them;
- `reads`: packets and entries dropped or passed over by their bytes alone
  (rules 18, 20 and 58);
- `take`: an entry from a sender of a given role, about a key of a given role (rule 14);
- `merge`: entries in different orders and what is held after them (rule 12);
- `writeAt`: the `at` that a writer sets (rule 13);
- `digest`: entries, with their count and their digest (rule 19);
- `limits`: what goes past 512 and past 256, with the entries made from a rule written in the case (rule 16);
- `purge`: which messages a purge takes, at the moment and late (rule 31);
- `history`: whether a message is stored, live or by history, and whether a row held is served
  (rules 32, 36 and 37);
- `join`: what a manager sends to a peer that joins (rule 24);
- `ask`: whom a joiner asks (rule 25);
- `answer` and `rate`: the packets of an answer, and which asks are answered (rule 27);
- `banJoin`: what a manager does at the join of a banned key (rule 28);
- `self`: what our device does when it is removed or banned (rules 39 to 41);
- `sheet`: what the sheet offers, by our role, the authors' roles and the messages chosen
  (rules 6 to 10);
- `menu` and `banList`: Ban and Unban in the member menu, and the row of the ban list
  (rules 43 to 45);
- `bans`: the keys of the ban list, in its order (rule 44);
- `questions`: the order and the times of the founder's questions (rule 47);
- `roleAsk`: the founder's answer to why `07` (rules 53 and 57);
- `word`: whether the app offers Make moderator and Make member (rules 51 and 52).

The word that waits (rule 51) holds a state and a clock and is not in the file. Each client's unit tests show that a
word that came before toxcore gave G's founder gives the items once it does and F says yes; that one past its 10
minutes, or whose G was left or deleted meanwhile, gives nothing; and that it asks member proof again when it is
checked.

CI runs `python3 -I tools/groups/build_group_moderation_vectors.py --check`, which fails when the file is not what
the reference writes, when a case does not come to what is written by hand, or when, in 3000 random cases made from
a fixed seed, two devices that met hold different entries (rule 16). Each client reads the file where the
repository keeps it, and runs every case in its unit tests: Android JUnit, iOS XCTest, desktop ctest, and the
founder's C unit test. Before a client's commit is done (docs/PARITY.md, Definition of done), it is seen by hand on a
phone of the other kind:
- a message deleted for the members online;
- a member who was offline coming back;
- a new member's history;
- a banned member's return.

docs/PARITY.md has the row GRP-33. The rows MSG-04 and GRP-02 get a line each when a client ships this.

## 17. Where it goes

| | Packets, joins, removal | History and serving | Screens |
|---|---|---|---|
| Android | both packet callbacks of `MainActivity`, a new reader of the rules and the vectors (as `GroupHiddenListRules`), the join hook next to `GroupHiddenList.peerJoined`, the moderation callback (a removal of ourselves: today it maps no kick), the upkeep that reconnects (`HelperGroup`), `KhandaqCommunity`, packet 162 (`GroupMemberProof`, `GroupInviteMembers`) | the paths that ask `GroupMessageTombstones` today (`HelperGroup.insert_into_group_message_db`, the sync, file and record paths); `sync_group_message_history`, `serve_private_catch_up` (the catch-up of a private group, docs/NETWORK.md rule 74), `NewMemberHistoryServer`, `NgcHistoryCatchUp`, `GroupFileRecordServer`, `GroupFileHolderServe`; `GroupFileSources` and the tail of a BEGIN (`GroupFileSignature`) for a row that a late ban leaves (rule 36); a file under way when a ban is taken (`NgcGroupFileTransfer.stopKeptOut`, its chunks and its end); a deletion as `HelperMessageDelete.deleteGroupMessageHere` does it, with the file, the transfer and the notification, for `01 42` too | `ToolbarActionMode` (`showDeleteScopeForGroup`, `askDelete`), `HelperMessageReport`, `AirGroupMemberChoices`, `GroupPeerInfoActivity.fillActions`, `GroupInfoActivity`, `AirGroupModel`, the join of a group we left |
| iOS | `OCTSubmanagerGroupsImpl` (both packet paths, `groupPeerJoinWithGroupNumber`, the moderation callback, the reconnect of a disconnected group), a new reader and state in objcTox (as `OCTGroupHiddenList` and `OCTGroupHiddenLists`), `OCTGroupContactExchange`, `KhandaqCommunity.swift`; `+canSetPeerRole:peerRole:selfRole:isSelfPeer:` by rule 5 | `messageExistsBlock`, `fileExistsBlock` and the record and live file checks that ask `OCTGroupMessageTombstones` today; the rows that `OCTRealmManager` serves for `01 01` and the long catch-up; the server of `OCTNewMemberHistory`; `OCTGroupFileHolderServe` (`02 54`); `OCTGroupFileSources` for a row that a late ban leaves (rule 36); a file under way when a ban is taken (`moderationStopGroupFilesKeptOutInChat:`, its BEGIN, its end and a tap); a deletion as `removeMessages`, with the file and the notification, for `01 42` too | `ChatGroupController+MessageTools.swift` (`confirmDelete`, the delete of Select), `GroupReport`, `AirGroupMemberSheet`, `AirGroupMemberMenu`, `GroupInfoController`, `AirGroupModel`, the join of a group we left |
| Founder | the group's custom packet callbacks (public and private), the friend lossless callback (packet 162, member proof included), the peer join (state, removal, questions), `moderation.txt`, `admin-keys.txt`, the commands | none: it keeps no message | none |
| Desktop | `Core::onGroupCustomPacket`, `Core::onGroupCustomPrivatePacket`, `Core::onGroupModeration` (a removal of ourselves), `Core::maintainGroups` (no reconnect after it), the peer join (as `GroupHiddenListService`), packet 162 (`Air::MemberProof`, the invite reader) | `ChatHistory` (`isDeleted`, `applyEffect`, `keepDeletion`), `History::addDeletion` and `History::firstHandRows`, `Widget::deletedInGroup`; the file that a deletion takes, for `01 42` too | `GenericChatForm::askToDeleteEntries`, `Air::deleteReach`, `airmessagemenu`, `AirGroupDossier::showMemberMenu`, `Air::memberItems`, `airgroupsettings`, `AirStrings`, the join of a group we left |

## 18. The work, in order

78. **The work, in order** (Q15). This version comes with its vectors and their check in CI. Then each series
    comes with its tests first (red, with what fails written down), then its code:
    1. Android: the rules and the vectors, the store, the packets and the joins, what a device does
       (sections 6 and 7), its own removal and ban (section 8), the sheet, the member menu and the ban list.
    2. iOS: the same, in objcTox and in the app, with rule 5; on a master that holds the end of GRP-28 in
       `OCTSubmanagerGroupsImpl.m`.
    3. The founder of Khandaq Community: its branch cleaned and merged (rule 56), the entries, member proof,
       the link of its admins, packet 162 why `06` to `08`, and the commands.
    4. The desktop: the same as the phones (Q12).

    The founder's series needs no release of the apps for rules 46 to 48 and 55. Without
    clients that read this contract, it adds little to what `/mute` does today, but Khandaq Community needs it.

## 19. Decisions (24.12.2026)

Decided by the coordinator on 24.12.2026. The packets are the protocol: a change of them after the clients ship is a
new version of the wire.

| | Question | Decided | Other way |
|---|---|---|---|
| Q1 | The box Delete for everyone in the sheet | none: a manager's Delete of a member's message is always for everyone, and a member who is not a manager deletes another's from their own device only (rules 6 and 7) | a box, on, that can be turned off |
| Q2 | The sheet's button | Continue, as in the owner's picture: the sheet does several things at once (rule 7) | Delete |
| Q3 | What a ban does to what the member wrote | nothing: a ban removes the member and keeps them out, Delete all from takes away what they wrote, and an unban lifts only the ban (rules 32 and 33) | hidden for everyone, and shown again by Unban |
| Q4 | A removed device | leaves and stays out, as the question before Remove promises; it comes back by a link or an invitation while it is not banned (rule 39) | reconnects by itself, as today |
| Q5 | A banned device | leaves at once on its ban (rule 40); an older client is removed by the founder and the managers at each join (rule 28) | waits for its removal |
| Q6 | How entries reach a device that was away | the state and the ask (rules 24 to 27) | each manager sends every entry to each joiner: up to 57 KB per manager and join |
| Q7 | The limits | 512 and 256, and what goes past them by rule 16, in the vectors too | larger: a longer memory, larger answers |
| Q8 | Who sees the ban list | the managers (rule 45) | every member |
| Q9 | How the founder of Khandaq Community learns an admin's key | member proof, which shipped apps answer (rule 46) | a packet of our own, which needs a release of the apps first |
| Q10 | How an admin's app knows its founder | the founder's word, checked by member proof (rule 51) | the founder's Tox ID built into the apps, with a release for any change of it |
| Q11 | The founder's branch | its README and code cleaned of the server's name, paths and address, then merged on its own (rule 56) | merged unchanged |
| Q12 | The desktop | in this task, after the phones and the founder (rule 78) | later |
| Q13 | Several authors in one sheet | one author in version 1; several, with how many are chosen, in a later version without a change of the packets (rule 10) | in version 1 |
| Q14 | A line for a ban | none (rule 35) | "%1 was banned", for the managers or for everyone |
| Q15 | The order | the contract and its vectors, Android, iOS, the founder, the desktop (rule 78) | the phones, then the desktop, then the founder |
| Q16 | The file of a deleted message | it goes from the disk, for a manager's deletion and for the author's own `01 42` (rule 30) | only for a manager's deletion |
| Q17 | Make observer by a moderator on iOS | objcTox follows rule 3 of GROUP-SETTINGS.md section 7 in this task, as Android and the desktop do (rule 5) | the sheet offers it on iOS to the founder alone |
| Q18 | A sheet, a Ban or an Unban that cannot be made | nothing of it is done, and a toast says why: the words of a group not connected yet while it is not, else "Not done. Try again."; the screen is read again (rule 8) | the words of a group not connected yet whatever the cause |
| Q19 | Where the founder's items and Ban stand in the member menu | the founder's items first among the changes of role, Ban or Unban right after Remove from the group (rules 43 and 52) | after the changes of role that toxcore lets us make |
