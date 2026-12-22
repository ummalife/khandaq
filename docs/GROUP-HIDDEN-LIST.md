# A group's hidden member list: one contract for every Khandaq client (v1)

Version 1, 22.12.2026, written against master `e08fb0922` for the owner's task 46 ("hide the names of the members"):
the founder and the moderators of a group hide its member list from its other members. It covers who changes it, the
packet, how it reaches the members online and those who come later, what an ordinary member's screens show then, what
a device keeps, and what it cannot do. Its questions were decided by the coordinator on 22.12.2026 (section 12). No
client does it yet: the phones come first, the desktop after them in the same task, and they ship together
(section 9).

| File | What |
|---|---|
| `docs/GROUP-HIDDEN-LIST.md` | this document |
| `tools/groups/build_hidden_list_vectors.py` | the reference (Python, standard library) and the cases; `python3 -I tools/groups/build_hidden_list_vectors.py --check` checks the file below |
| `tools/groups/hidden_list_vectors.json` | the vectors every client runs in its unit tests (section 11) |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors win and the
contract gets fixed.

**Not GRP-09.** Hide their messages (DESIGN-group-mentions-hidden.md, Settings > Privacy > Hidden in groups) is a
person's own choice about another member, on their own device. The hidden list is a setting of the group, made by
its founder or a moderator for the other members. The two share no code, no store and no words.

## 0. What happens today

- Every member sees every other member: the list of the group (the Members screen on the phones, the dossier on the
  desktop) with its search, the list of @mentions, the service lines "%1 joined the group", "%1 left the group" and
  "%1 changed their name", and a member's page with Add to contacts.
- toxcore gives every member the name, the key and the role of every peer online, and Khandaq keeps those it saw
  (MEMBERS.md). Nothing in NGC can keep a member's own toxcore from knowing who else is in the group: there is no
  server to ask, and a peer is a peer. Hiding the list is therefore a rule of what our clients show, never of what a
  member's device knows (section 8).
- No client has a setting, a field or a packet for it.

## 1. Who changes it

1. A group's member list is **shown** (the value of every group, old and new) or **hidden**. It is changed by the
   group's **founder** and its **moderators**, as toxcore gives their role at that moment (`tox_group_self_get_role`).
   A client MUST NOT offer the control to anyone else, and MUST NOT take a state from anyone else (rule 8).
2. The control can be used only while the group is connected on this device, as the other settings of a group
   (GROUP-SETTINGS.md section 1, rule 3), and says why otherwise. A change is never kept to be sent later.
3. **Khandaq Community** keeps its list shown: chat id
   `CFF1995F235303B88C4EF1CE903DCEDC77CEAC82DD1323DAB2CACD2EF840646F`, the constant `KhandaqCommunity` of each client.
   A client shows no control for it, sends no packet of this contract for it and takes none.
4. A group we left with its history (GROUP-SETTINGS.md section 8, rule 2) keeps the state it had, as it keeps its
   members seen last: nothing comes, nothing changes, no control, and it shows its list as to an ordinary member
   (rule 17). Joined again, it is the same chat, with that state until a newer one comes.

## 2. The state, and which is newer

5. Each group has one **state**: `setAt` and `hidden`.
   - `setAt`: when the list was hidden or shown, Unix seconds, written by its setter (rule 7).
   - `hidden`: 1 hidden, 0 shown.
   A device that holds no state shows the list, as for `hidden` 0.
6. **Which is newer:** the greater `setAt`; at equal `setAt`, `hidden` 1 over 0, so that of two changes of the same
   second the one that hides wins. Equal both: the same state.
7. **The setter writes** `setAt = max(now, held + 1)`, `held` being the `setAt` of the state it holds (none: `now`),
   so that a change is newer than what its own device holds even on a clock that is behind.
8. **A state is taken** only when all hold:
   - it came from a peer whose role toxcore gives as **founder or moderator** at that moment
     (`tox_group_peer_get_role`); a peer whose role toxcore does not know yet is neither;
   - it reads (rule 11), and its `setAt` is at most `now + 300` s on this device's clock, compared unsigned (a value
     with the top bit set is in the future, not before 1970);
   - the group is not Khandaq Community;
   - it is newer than the state held (rule 6).
   A state taken replaces the one held and the screens follow it at once (section 5). A state equal to the one held,
   or older, changes nothing. A founder or moderator whose messages this device hides (GRP-09) is no exception: the
   setting is the group's.
9. Nobody else's state is taken: a member who is neither founder nor moderator never sends one, and a member keeps
   the state as its own knowledge and MUST NOT pass it on. A state dropped because toxcore did not know the sender's
   role yet comes again by the second send of rule 14, or at the next join.

## 3. The packet

All numbers are big-endian. `magic` is `66 77 88 11 34 35`. A lossless group custom packet, under **version `0x02`**,
which every shipped client drops (section 8). Id `0x6D` is free under version 2 in every client
(DESIGN-ngc-signed-history-sync.md section 5.1, which names it with this document); it is below `0x80`, so a Java
`byte` reads it as the same positive number.

| Packet | Bytes | Layout |
|---|---|---|
| `02 6D` state | 18 | `magic | 02 | 6D | flags u8 | setAt u64 | hidden u8` |

10. **Fields.** `flags`: bit 0 (`0x01`), **a change**: set only on the state its setter sends to the group at the
    moment of the change (rule 13); bits 1 to 7 are sent as 0 and ignored when read. `hidden`: `00` shown, `01`
    hidden.
11. **A receiver drops**, without a word, a `02 6D` of any length but 18, with `setAt` 0, or with `hidden` other
    than `00` or `01`.
12. **Where it goes.** With bit 0: to the whole group (`tox_group_send_custom_packet`, lossless), by the setter, at
    the change. Without bit 0: private (`tox_group_send_custom_private_packet`, lossless), to one member who joins.
    A packet that comes by the other way is read as it is: the way it came changes nothing.

## 4. How it travels

13. **At a change.** The setter's device holds the new state at once, its own screens follow it, and it sends the
    state to the group with bit 0 set (rule 15 says when). Each member takes it by rule 8.
14. **To a member who joins.** Each founder and moderator that holds a state, on toxcore's peer join of another
    peer (`tox_callback_group_peer_join`: a member new to the group, one who comes back online, every peer it meets
    when it comes online itself), sends that peer the state, private, **twice**:
    - **at once**, in the moment of the join, as `01 72` goes (DESIGN-online-badge.md section 12.2, rule 2): not
      after the 5 to 11 s of the other packets of a join, which the newcomer would spend looking at the list;
    - **again after 5 + random(0..6) s**, as the founder's `02 66` (DESIGN-history-new-members.md rule 6), if it is
      still founder or moderator then and the peer is still there: the first one may reach the newcomer before its
      toxcore knows the sender's role (DESIGN-online-badge.md section 12.2, rule 5), and it is dropped there by
      rule 8.
    It sends the shown state too, so that a member who holds an older hidden state learns that the list is shown.
    It sends nothing for a group whose state it never held: a group nobody ever hid says nothing.
15. **A setter's device** sends at most one change per group to the group in **30 s**: a change made sooner is held
    at once (rule 13) and sent to the group when the 30 s end, the last one alone. The control says nothing of it.
    The `changes` cases give the moments.
16. toxcore's resend after a new handshake is not changed for this packet: a state lost to a broken connection comes
    again at the join that follows it.

## 5. What an ordinary member sees

17. **An ordinary member** is one whose role toxcore gives as user or observer (`tox_group_self_get_role`), read at
    each look: a member made moderator sees the whole list at once, a moderator made user sees it hidden. A group
    left with its history counts as one (rule 4). An ordinary member sees the list **hidden** while the state held
    says `hidden` 1, the group not being Khandaq Community; otherwise, everything is as today.
18. **The list** (the Members screen on the phones, the dossier on the desktop) shows, of the rows MEMBERS.md gives
    it, in their order, only the founder, the moderators and you, by the role the list knows each by. The part "Not
    seen for a long time" follows the same rule; its heading stays only with somebody under it. Under the rows, one
    line: **"The other members are hidden"**, while a row is left out.
19. **The numbers stay** (Q1): the header, the hint under the field, the heading of the list ("Members this device
    has seen: N"), the dossier's row Members and the note over the list say what MEMBERS.md says, counted over every
    member, those left out of the list included.
20. **The search** of the list finds only the rows the list shows; its threshold counts them.
21. **The list of @mentions** offers, of the members it offers today (MEMBERS.md, "Automated test clients", rule 2),
    the founder, the moderators, and the authors of a message this device keeps in the group's log (Q2): whoever
    the member already sees in the chat can be mentioned and answered. A mention typed by hand stays a mention.
22. **Add to contacts** (and any other way to ask a member to be a contact) is not offered to a member who sees the
    list hidden, on the page or the menu of a member who is neither founder nor moderator (Q3), wherever it is opened
    from: the log, a mention, a reaction, a call. A member who is a contact already stays one.
    - **A member's key typed or pasted** in New contact or in the line over the list finds no such member, so no
      request through the group is offered for them (Q10); the founder and the moderators are found as before. A key
      that finds nobody says what it says of any other key.
    - **On their page,** the note under their key leaves out its last sentence, "Use Add to contacts.".
23. **The service lines that name another member** are not written while the list is hidden to this member: their
    join, their exit and their change of name ("%1 joined the group", "%1 left the group", "%1 changed their name",
    Q4), and a new role of member or observer ("%1 is now a member", "%1 is now an observer", Q9). A new role of
    moderator is written ("%1 is now a moderator"): the list shows them from then on. Lines written before stay.
    The lines about ourselves (our join, our own new role), those of the group's photo (GROUP-PHOTO.md rule 37) and
    those of rule 26 are written whatever the list. So a moderator made member leaves the list without a line, and
    their messages keep their name in the log, as every author's do (rule 24). Of the clients, Android alone writes
    lines of a new role today; on iOS and the desktop the words of a new role are a toast on the device that made the
    change, whose list is whole.
24. **What stays as it is:** the chat itself. Every message, file, reaction, reply, mention and call keeps the name
    of its author, and their name or tile opens their page or menu (but rule 22). A contact's page keeps the line of
    the groups it is online in, those with a hidden list included (Q8): what contacts know of each other is theirs.
    Notifications and the counts of unread messages are not changed.

## 6. What the founder and the moderators see

25. **The switch** **Hide the member list**, in the group's settings (Group settings on the phones, the group dossier
    on the desktop, GROUP-SETTINGS.md section 6), to the founder and the moderators alone (rule 1), never for Khandaq
    Community (rule 3); on while the state held says `hidden` 1. Under it, the note (Q7): **"Members will see only
    the founder and moderators in the list. Members with an older version or another app will still see everyone.
    New members may see the list while no founder or moderator is online."** The switch can be used only while the
    group is connected (rule 2), and says why otherwise, as the other settings do. Their own list is whole, as today.
26. **A change in the log** (Q5): a state with bit 0 that is taken (rule 8) and whose `hidden` is not the one held
    before (no state held: shown) adds a service line to the group's log: **"%1 hid the member list"** for hidden,
    **"%1 made the member list visible"** for shown (no full stop, as the other service lines of each client), `%1`
    the sender's name in the group as the client shows it in its other service lines (isolated as docs/NAMES.md
    section 6.2 says). It is a service line of the group like those of GROUP-PHOTO.md rule 37: stored on this device
    alone, never sent, synced or served to anyone, shown and hidden with the others by the setting of service
    messages (SET-04) and removed with them. A state that catches a member up (no bit 0, or one that does not change
    what is shown) adds nothing; our own change adds the line on the setter's device too, with our own name. Every
    member sees it, an ordinary member included. The two strings are new in every client and every language the
    client offers (docs/APP-LANGUAGES.md section 3), and so are those of rules 18 and 25.

## 7. On the device

27. **What is kept,** per group, with the profile: the state (`setAt`, `hidden`). Nothing else: no sender, no older
    state, no count. It is kept as the setting of History for new members is, under keys of its own and without a
    step of a database: Android in the app's preferences (as `NewMemberHistoryStore`), iOS in the profile's Realm as
    `OCTNgcKeyValue` rows (as `OCTNewMemberHistoryStore`), the desktop in the profile's `LocalStore` (as
    `newMemberHistoryHeld`).
28. **Gone with the group.** Delete of a group and Leave and delete the history (GROUP-SETTINGS.md section 8, rules 3
    and 5) delete its state. Leave and keep the history keeps it (rule 4).
29. **Not in a backup.** The profile backup (docs/PROFILE-BACKUP.md) does not carry it: after a restore the state comes
    again from a founder or moderator at the join of rule 14, and the list shows whole until then.
30. **Spaces.** Each space keeps the states of its own groups with its own profile (DESIGN-spaces.md); nothing
    crosses.
31. **Logs** may say that a group's list was hidden or shown, by the group's local number; never the key or the name
    of a member.

## 8. What it cannot do, and older clients

32. **It hides from our clients' screens, not from a member's device.** Each of these sees the whole list: a member
    with a Khandaq that does not read this contract, another Tox app, or a changed client; and a member who joins
    while no founder or moderator is online, until one comes online (rule 14, Q4 of GROUP-PHOTO.md for the same
    reason). The note of rule 25 says the first and the last; the numbers say how many there are (rule 19). Members
    are not told anything that the setting does not do.
33. **Older clients drop the packet**, by its version and its id, silently, as read on master `e08fb0922`:
    - Android: both group callbacks of `MainActivity` (`android_tox_callback_group_custom_packet_cb_method` and
      `android_tox_callback_group_custom_private_packet_cb_method`) test each id of version 2 they read by its value,
      one by one or through a reader that names its own (`GroupPhotos.isOurs`: `0x6A` to `0x6C`;
      `NewMemberHistory.isOurs`: `0x60` to `0x66`). No test takes a range open at its top, and `0x6D` falls through
      every branch.
    - iOS: `OCTSubmanagerGroupsImpl` hands a packet to each reader in turn, and each reader names its ids
      (`OCTGroupPhoto` `0x6A` to `0x6C`, `OCTNewMemberHistory` `0x60` to `0x66`, and the others one by one): none
      takes `0x6D`.
    - The desktop: `Core::onGroupCustomPacket` and `Core::onGroupCustomPrivatePacket` name `02 60` to `02 66`, `02 68`
      and `02 69`, and hand the rest to `Core::handleNgcFileTransferPacket`, whose version gate lets through version 1
      and `02 12` to `02 14` alone.
34. So a group whose founder hides its list shows it hidden on the clients that read this contract, and whole
    everywhere else, as today. Nothing else changes for anyone.

## 9. The desktop

35. The owner's rule is "phones first": Android and iOS read and send this contract first. The desktop follows in the
    same task (Q7): it reads `02 6D` (rules 8 to 11 and 14), keeps the state (rule 27), shows the list of section 5
    and offers the switch of rule 25 in its dossier. The phones and the desktop ship it together: our own clients
    never show a hidden list, and the note of rule 25 has to name no computer.

## 10. Why this way

- **A packet of its own,** not a field of another: a value over 1 in `02 66` is dropped by the clients that read it,
  which would lose the setting of History for new members with it; a new `setAt` in `02 6A` makes every member
  fetch the group's photo again and adds a line about the photo (GROUP-PHOTO.md rules 14 and 37); toxcore's shared
  state and the topic have no room, and what is put there every older client and other app shows
  (GROUP-PHOTO.md section 11).
- **The founder and the moderators,** as for the photo: they manage the members, and toxcore tells every member who
  they are.
- **Not relayed by members:** a member's word about the state cannot be checked while no founder or moderator is
  online (GROUP-PHOTO.md section 11). The cost is rule 32's newcomer.
- **Sent at once at a join, and again later:** the list is what the setting hides, and 5 to 11 s of it is what a
  newcomer would otherwise see; the second send covers a role toxcore did not know yet at the first.
- **Numbers kept:** how many people a group has is no secret in a public group, and the counts are what tells a
  member that the group is alive (Q1).

## 11. Tests and vectors

`tools/groups/hidden_list_vectors.json` holds:
- `constants`;
- `packets`: each packet from its fields, byte by byte, and what a receiver reads from it;
- `reads`: packets read or dropped by their bytes alone (rule 11), with the reason;
- `state`: what a member holds after a `02 6D` from a peer of a role (rules 6, 8 and 9), and the line of rule 26;
- `setAt`: rule 7;
- `join`: what a device sends to a peer that joins (rule 14);
- `changes`: when a setter's changes go to the group (rules 13 and 15);
- `view`: by our role and the state held, the rows the list shows, the line under it, the @mentions, the members
  whose page may offer Add to contacts, whether another member's join, exit and change of name are written, which
  lines of another member's new role are, that the lines about ourselves always are, the authors whose messages keep
  their name, and the switch (rules 17 to 25).

Each client reads the file where the repository keeps it and runs every case in its unit tests: Android JUnit, iOS
XCTest, desktop ctest. A list hidden on one phone is seen on the other phone kind by hand before a client's commit is
done (docs/PARITY.md, Definition of done): online, as a member who joins later, and as a moderator made user.

docs/PARITY.md has the row GRP-31.

## 12. Decisions (22.12.2026)

Decided by the coordinator on 22.12.2026; the packet and rules 1 to 7 of the proposal (here rules 1 to 16, 27 to 29
and 32) as proposed. Q1 to Q4, Q9 and Q10 decide what the screens show; the packet is the protocol: a change of it
after the clients ship is a new version of the wire.

| | Question | Decided | Other way |
|---|---|---|---|
| Q1 | The numbers of members | they stay (rule 19) | no numbers while the list is hidden |
| Q2 | The list of @mentions | the founder, the moderators and the authors the member already sees in the chat (rule 21) | the founder and the moderators alone: replies and mentions of the others would be lost |
| Q3 | Add to contacts on an author's page | not for an ordinary member (rule 22) | offered: an ordinary member makes contacts of the members the list hides from them |
| Q4 | The lines of another member's join, exit and name | not written for an ordinary member (rule 23) | written: they name the members |
| Q5 | A line in the log at a change | yes, local (rule 26) | none |
| Q6 | Khandaq Community | its list always shown (rule 3) | as any group |
| Q7 | The desktop, and the note | the desktop reads it in the same task and ships with the phones; the note names older versions, other apps and newcomers alone (rules 25 and 35) | the phones alone, and a note that names the computers |
| Q8 | "Online in «G»" on a contact's page | it stays (rule 24) | not shown for a group with a hidden list |
| Q9 | The lines of another member's new role | only "is now a moderator" while the list is hidden (rule 23): a moderator made member just leaves the list, as the switch's note says | all of them: "is now an observer" names a member the list hides |
| Q10 | A member's key typed or pasted in New contact | finds no member the list hides (rule 22): the request through the group would add the contact the page no longer offers | found as today: the key on the member's page is enough to ask |

## 13. Where it goes

| | Packets and rules | The store | What the screens use |
|---|---|---|---|
| Android | both packet callbacks of `MainActivity` (before the mute check, as `02 66` and `02 6A`), a new reader of the rules and the vectors, the sends of rule 14 on the peer join | the preferences, as `NewMemberHistoryStore` | the Members screen and its search, `GroupMentionInputController`, the member's page (`GroupPeerInfoActivity`) and a pasted member key (`GroupContactExchange.findMember`), the service lines `group_sys_peer_joined`, `group_sys_peer_left`, `group_sys_peer_renamed`, `group_sys_peer_now_member` and `group_sys_peer_now_observer`, `GroupInfoActivity` |
| iOS | `OCTSubmanagerGroupsImpl` (both packet paths, `groupPeerJoinWithGroupNumber`), a new reader of the rules and the vectors in objcTox | `OCTNgcKeyValue`, as `OCTNewMemberHistoryStore` | `AirGroupModel` (the list and its search), `AirMentionPicker`, `AirGroupMemberPageController` and `AirGroupMemberMenu`, a pasted member key (`AirGroupMemberMatch.find`), the service lines `group_system_peer_joined`, `group_system_peer_left` and `group_system_peer_renamed`, `GroupInfoController` |
| Desktop | `Core::onGroupCustomPacket`, `Core::onGroupCustomPrivatePacket`, the peer join | `LocalStore`, as `newMemberHistoryHeld` | `AirGroupDossier` (the list, its search, `showMemberMenu`), the list of @mentions, a pasted member key (`Widget::groupMemberWithKey`), the service lines, `airgroupsetup` |
