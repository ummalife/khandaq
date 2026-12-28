# Group settings: one contract for every Khandaq client (v2)

Version 2.2, 15.12.2026, against master `119bb08f2` (#1605), says in rule 5 of section 7 that the member's own page shows
their key in this group only while they are not a contact, a contact being a confirmed link, and the `menu` cases say
it (`page`). Version 2.1, 14.12.2026, against master `ba8e22cf3` (#1531), adds rule 7 of section 2: a group joined by its ID
that had not synced is joined again at every start, and what becomes of one an invitation began. Version 2,
10.12.2026, written against master `ed6dea667` (#1195). It adds an invitation to a group with a password
(section 4, rule 9: GRP-10 of docs/PARITY.md), what a member and the founder see of the password and the member limit
(section 6, which makes rule 2 of section 1 a MUST), the member menu, with the members toxcore does not list now
(section 7), and leaving a group, with its history kept or deleted as the person chooses (section 8). Version 1, 01.12.2026, was written against master `007466de` after reading what Android, iOS and the
desktop do with the settings of a group, and what toxcore (NGC) does with them. It covers the password, the member
limit, who can write, the topic lock, and what a client does when the members of a group do not let it in. The
privacy of a group (who can join) has its own rules in design/DESIGN.md.

| File | What |
|---|---|
| `docs/GROUP-SETTINGS.md` | this document |
| `tools/groups/group_settings_vectors.json` | the 73 vectors of version 1: 41 member limits as typed, 7 full groups, 17 passwords (with the UTF-8 bytes toxcore gets, `utf8`), 8 runs of refusals |
| `tools/groups/group_settings_vectors_check.py` | their reference (Python, standard library); `python3 -I tools/groups/group_settings_vectors_check.py` checks every vector |
| `tools/groups/group_settings_v2_vectors.json` | the 87 vectors of version 2: 16 invitations step by step (section 4, rules 8 and 9), 11 views of the password and the limit (section 6), 21 member menus with what the member's own page shows of their key, 19 names of test clients and 11 counts with test clients among the members (section 7 and docs/MEMBERS.md), 9 runs of leaving (section 8); and `words`, the English words of the keys they use |
| `tools/groups/build_group_settings_v2.py` | their reference, which takes the password and the waits from the one of version 1, and their cases; `python3 -I tools/groups/build_group_settings_v2.py --check` checks the file against it |

The words MUST / SHOULD are used as usual. Where this contract and the vectors disagree, the vectors
win and the contract gets fixed.

## 1. Who changes what

1. The password, the member limit, who can write, the topic lock and the privacy are changed by the
   **founder alone**. A client MUST NOT offer their controls to anyone else: toxcore refuses them.
2. Everyone in the group MUST see in words who can write, whether there is a password, and the member
   limit. The password itself MUST be shown to the founder only, hidden until they ask for it
   (section 6).
3. toxcore takes no change while the group is disconnected on this device. The controls MUST be off
   then, and say why.
4. A control shows **what toxcore holds**, never the choice of the person alone: after a change the
   client asks toxcore again.
5. After a setter returned an error the client MUST ask toxcore before it says that the change failed.
   NGC changes the shared state first and sends it second: with `FAIL_SEND` the change is made, and the
   members take it by the version of the shared state. (`tox_group_set_topic_lock` also answers so
   when the topic itself could not be sent.)
6. After a change that was made the client MUST save the profile: a founder who loses the new version of
   the shared state cannot make the members take an older one.

## 2. The password

1. At most **32 bytes** of UTF-8. A longer one MUST be refused as it is typed, never cut: cut, it is
   another password on another client. The bytes toxcore gets are the password's standard UTF-8, the
   same on every client (`utf8` of each password case): never the modified UTF-8 that Java's
   `GetStringUTFChars` promises, where an emoji is 6 bytes of CESU (Android used it before 0.2.111).
2. White space around it is taken off, when it is set and when a group is joined with it (Unicode
   `Zs`, `Zl`, `Zp`, and U+0009 to U+000D). Inside it, the spaces, the case and the composition of the
   characters stay as typed.
3. Empty means none: saving an empty field takes the password off.
4. The founder is told that new members will need the password and that those in the group stay in it.
   toxcore does ask for it again of a member who was away when it changed and joins again: that
   member is refused until somebody gives it to them (§4).
5. The password MUST NOT be written to a log, a crash report, a notification or a link.
6. A password a group was joined with MUST be kept until the group synced, beside the chat id of that
   join: toxcore saves neither before. After the sync, after leaving, or once the group is joined with
   another, it MUST be gone from there; so is one the members refused, in the join of rule 9 of §4.
7. A group joined by its ID that has not synced MUST be kept with the profile, by its chat id, and joined by
   its ID again at every start, with the password of rule 6, until it synced or was left. toxcore does not
   save it before: its chat would stay with no group in toxcore under it, and no message, member or
   presence of ours until the person opened it. Once a start: the desktop before toxcore starts
   (`Core::rejoinStoredGroups`), iOS once its node is online (`syncGroupsWithTox`), Android when its node
   first connects (`GroupRejoinAtStart`, since 14.12.2026). Never a group being left; Khandaq Community
   comes back by its own rules (SPEC-community, part B).
   - An invitation is taken once (§4, rule 9) and toxcore keeps nothing of it across a start, so a group an
     invitation began that had not synced cannot be taken again as it came. iOS and Android join it by its
     ID at the next start, as every group chat they keep: a public group comes in so, a group by invitation
     only stays connecting until a new invitation. The desktop keeps nothing of it: the next start lists no
     such group, and its history comes back with an invitation or a join by its ID.

## 3. The member limit

1. A whole number **from 1 to 65535**, in decimal digits of any script, at most 6 of them, with white
   space around. A sign, a separator, a letter or anything else is refused. toxcore takes 0 as well,
   and nobody could join that group then.
2. A group is full when as many peers are in it as the limit says, or more (`peers >= limit`); peers are
   counted as toxcore counts them, this device included. A limit toxcore does not know yet (0) is never
   full, and no number is shown for it. Before the group synced on this device toxcore holds a default
   of its own, not the group's limit: it is not known either (§6, rule 6).
3. Lowering the limit below the number of members is allowed: nobody goes, nobody new comes.

## 4. When the members do not let us in

NGC answers a join with `PEER_LIMIT` or `INVALID_PASSWORD` (`tox_group_join_fail_cb`), and the group is
disconnected then. It never says which member refused, the packet may get lost, and the founder is
refused by nobody.

1. A refusal MUST NOT be answered with a reconnect at once. (The desktop and Android reconnected at
   every one: a wrong password was sent without end.)
2. **A wrong password of a group this device was never in** is not tried again by itself. It is tried
   again when the person gives another password, asks to join again, or starts the app again.
3. **Any other refusal** is tried again: 20 s after the first one for that reason, 1 min after the
   second, 3 min after the third, and 10 min after each later one. One member who was away refuses by what they know, and the next try may meet
   another; the founder may raise the limit or take the password back.
4. The person is told once for each reason: the first refusal, and the first one for another reason.
   Never again at each try.
5. A group joined by itself (Khandaq Community) is tried as in 3 and the person is told nothing.
6. A wrong password SHOULD be told with a way to give another. toxcore takes a password only as a join
   begins, so the client leaves the instance it has and joins the group by its ID again:
   - a group that never synced loses nothing;
   - a group this device is in is joined as a **new member**: the person is told so before. The history
     stays, the role does not;
   - a group by invitation only that synced cannot be joined by its ID: nothing is offered there.
7. The state of §4 is forgotten when the group connects, is left, is joined again by the person, or an
   invitation to it is taken.
8. An invitation is taken with the password this device holds for its group: the one typed on it
   (rule 9), else one kept for a join of the group that waits for its first sync (§2, rule 6), else
   none. An invitation the client asked for itself, to a group it is joining, is taken by itself and
   only once: a refusal of it ends the request.
9. **An invitation to a group with a password** (GRP-10). An invitation carries the group's chat id,
   the inviter's key in the group and the group's name, nothing of a password: the person cannot tell
   before it is taken whether the group has one. toxcore sends the password the invitation is taken
   with in its request to join (`tox_group_invite_accept`, `send_gc_invite_request`), and a member
   refuses a wrong one, or none, with `INVALID_PASSWORD`. The inviter's toxcore keeps a place for each
   friend it invited (`saved_invites`, ten of them, not saved with the profile) and frees it at the
   friend's first answer (`friend_was_invited`): **an invitation is taken once**. Taken again, with
   another password, it reaches nobody, and the group stays connecting.
   1. An invitation offers, beside **Join** and **Decline**, **Join with a password**: the field
      **Group password** (its placeholder **If the founder set one**), refused as it is typed past 32
      bytes (§2, rule 1), and Join. Its white space is taken off (§2, rule 2); an empty field is Join.
   2. When the members refuse the group an invitation began for its password, the person is told once
      (rule 4) with **Enter password**, and the invitation is not taken again by itself (rule 2). The
      password it was taken with is dropped (§2, rule 6).
   3. **Enter password** opens the field of 1, and its Join stays off while the field is empty: the
      group has a password, as it refused ours. With one, the client leaves the instance the invitation
      began (it never synced, so nothing is lost), keeps the password beside the chat id (§2, rule 6)
      and joins the group by its ID with it, which asks the online friends for an invitation as every
      join by its ID does (rule 8). A public group comes in so: by the DHT, or by the invitation of a
      friend who is in it.
   4. A group by invitation only answers neither: a client answers the request for an invitation
      (packet 184) for a public group only (the audit of 20.08.2026: a chat id alone must not let
      anyone into a private group). So while that join waits, the group's chat says under the field,
      in place of the words of `offline` (docs/MEMBERS.md), and its settings say under Group password:
      **"If the group does not open, ask %1 to invite you again."**, %1 the name of the contact whose
      invitation was taken, isolated as docs/NAMES.md says; when that contact is no longer one:
      **"If the group does not open, ask a member to invite you again."**
   5. While that join waits, an invitation into the group is taken by itself with the password kept,
      once, as the answer the join waits for (rule 8), however long after it comes; the line of 4 goes
      then. One refused for its password again is told and asks again as in 2 and 3 (rule 7 forgot the
      earlier refusal).
   6. The join waits until the group synced, is left, or is refused for its password. Its password and
      the name of the contact are kept as §2, rule 6 says, and a start of the app joins it by its ID
      again with them.

   The steps a client takes and what it says after each are the `invitation` cases.

## 5. Where it is

| | Rules | Vectors run by |
|---|---|---|
| Desktop | `src/model/air/airgroupsettings.*` (`Air::GroupInvitation`, the steps of rule 9; `Air::groupSettingsView`, section 6), `src/core/core.cpp` (`joinGroupchat`, `rejoinWithPassword`, `onGroupJoinFail`, `onGroupInvite`, the request for an invitation), `src/widget/air/airgroupsetup.*` (the rows of section 6, `AirGroupPasswordPrompt`), `src/widget/air/airlistview.cpp` (Join with a password on the card), `src/widget/air/airgroupdossier.cpp` (`showMemberMenu`, Leave the group), `src/model/air/airgroup.cpp` (`memberActions`), `src/widget/widget.cpp` (`askInvitePassword`, `askGroupPassword`, `leaveGroup`, `removeGroup`) | `test/model/airgroupsettings_test.cpp` (version 1), `test/model/airgroupinvitation_test.cpp` (version 2 `invitation` and `view`), `test/widget/airgroupviews_test.cpp` (version 2 `view` through the dossier) |
| Android | `AirGroupSettingsModel`, `GroupInfoActivity`, `MainActivity.join_group_invite`, `HelperGroup` (refusals, the request for an invitation), `AirGroupMemberChoices`, `GroupMemberActions`, `GroupPeerInfoActivity`, `AirGroupModel` (roles), `GroupListHolder` (leave, delete), `GroupLeaveSteps` (section 8), `GroupPasswordJoin` and `GroupRefusals` (section 4) | `GroupSettingsVectorsTest` (version 1; version 2 `invitation`), `GroupSettingsMenuVectorsTest` (version 2 `view`, `menu` and `bot`; the `menu` cases through the member's page too), `GroupLeaveVectorsTest` (version 2 `leave`) |
| iOS | `GroupInfoController` (the rows of section 6, `AirGroupSettingsView`), `AirListDataSource.joinGroup`, `ActiveSessionCoordinator` (the invitation alert, refusals), objcTox `OCTSubmanagerGroupsImpl` (accept, refusals, the request for an invitation, `isGroupSyncedForChat:`, `knownGroupPeerLimitForChat:`, `leaveGroupKeepingHistoryInChat:`, a member's mute by the key) and `OCTRealmManager` (the keys muted, the mark of a group left), `OCTGroupJoinRefusals` (section 4) and `OCTGroupPasswordJoin` (rule 9), `AirGroupPasswordPrompt` in `AirNewGroup.swift`, `AirGroupMemberMenu.swift` (`AirGroupSettingsView`, `AirGroupMemberMenu`, `AirAutomatedClient`, `AirGroupLeave`), `AirGroupMemberSheet` and the dossier of a group left in `AirGroupDossier.swift`, `AirGroupMemberPageController` (Key and link), `AirGroupModel` (roles), `ChatListContent` (the row's Delete), `ChatRowMenu` in `AirListDataSource.swift` (the row's Leave the group, `joined`) | `AntidoteTests/GroupJoinRefusalTests.swift` (version 1, the runs of refusals), `AntidoteTests/GroupInvitationPasswordTests.swift` (version 1 `password_cases`, version 2 `invitation`), `AntidoteTests/GroupSettingsContractTests.swift` (version 2 `view`, `menu`, `bot` and `leave`, the words, the screens), `AntidoteTests/GroupLeaveSyncMuteTests.swift` (objcTox: section 8, section 6 rule 6, a mute by the key) |

## 6. What a member and the founder see

The group's settings (Group settings on the phones, the group dossier on the desktop) show the
password and the member limit right after **Who can join** and before **Who can write**, in this order,
to everyone in the group:

| Row | Its value | A member | The founder |
|---|---|---|---|
| **Group password** | **Set** or **None**, as toxcore holds it (`tox_group_get_password_size`) | the value | the value; the row opens the password (1) |
| **Member limit** | the limit in the app's digits (docs/APP-LANGUAGES.md, section 2.5); no number while toxcore does not know it (0, §3 rule 2) | the value; no row while there is no number | the value; the row opens its field |

1. The password itself is the founder's alone, and hidden until they ask for it. Its place holds the
   field with the password in it, its characters hidden, and the eye that shows them; Save; **Remove
   the password** while there is one; and under it **"New members will need the password. Those
   already in the group stay in it."** Leaving the place hides the password again. On the phones the
   row opens the place as a page; where the client edits the settings in place (the desktop's
   dossier), the place stands under the value. Nothing of the password is shown to a member.
2. Under the member limit, to everyone while the group is full (§3, rule 2): **"The group is full: new
   members cannot join until the limit is raised."**
3. The founder's controls are off while the group is disconnected (§1, rule 3); the rows still say what
   toxcore holds.
4. A group that refused our password and takes another (§4, rules 6 and 9) says **"Invalid group
   password."** as the value of Group password, with **Enter password**. The founder is refused by
   nobody.
5. A client reads the password from toxcore (`tox_group_get_password`) to say Set or None and to fill
   the founder's field, and keeps it nowhere for that (§2, rule 5).
6. Before the group synced on this device (it has no shared state: a join by its ID, or an invitation
   taken, that no member answered yet), toxcore holds defaults, not the group's settings: its privacy
   public, its member limit 100. The privacy is not known then and, as rule 38 of
   docs/DESIGN-history-new-members.md takes a privacy that cannot be read for not public, the group's
   key is neither shown nor copied nor shared as a QR code, Who can join says **Connecting** in place of
   its value and its note, and the member limit has no number (§3, rule 2). Once the group synced, as
   above.

The rows and the notes under them are the `view` cases: `notes` lists `passwordNote` (1) and `full`
(2), in that order.

## 7. The member menu

The sheet or menu of a member, from their row in the group's dossier and from their name in the group's
chat where the client has it. toxcore lists a member, with a peer number, only while they are in the
group now; the clients also show the members they have seen (docs/MEMBERS.md), who have no peer number
then. What needs one (a private message, a change of role, a removal) is not offered for them; what
their key allows is. A member whose presence is approximate (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8) is
offered what a member toxcore lists has, listed or not, with no Link on their page; rule 4 says the truth once an item
is chosen.

1. Our own row, a key this device had in the group before (a join again), and every row of a group we
   left (section 8) open nothing.
2. The items, in this order, each only while its condition holds:

   | Item | Words | Offered when |
   |---|---|---|
   | `write` | Write privately | toxcore lists the member, and our role is not observer (toxcore refuses an observer's private message, `gc_send_private_message`) |
   | `open` | Open the conversation | the member is a contact (DESIGN-contact-ids.md) |
   | `add` | Add to contacts | the member is not a contact and their key is known, listed or not: an offer to one who is not online waits (DESIGN-contact-ids.md §3) |
   | `copyId` | Copy ID | the member is a contact and an ID of theirs is known (DESIGN-contact-ids.md §2) |
   | `mute` / `unmute` | Mute in this group / Unmute in this group | their key is known; kept by their key, listed or not |
   | `hide` / `show` | Hide their messages / Show their messages | their key is known (docs/DESIGN-group-mentions-hidden.md §3.2) |
   | `details` | Key and link | their key is known, listed or not: the member's own page (5) |
   | `botInfo` | What is this bot? | their name is one of an automated test client (6), and they are not a contact |
   | `makeModerator`, `makeMember`, `makeObserver` | Make moderator, Make member, Make observer | toxcore lists the member, and rule 3 allows it |
   | `remove` | Remove from the group, in the danger colour | toxcore lists the member, and rule 3 allows it |

   The sheets of the phones end with Cancel. A change of role and a removal are asked once, in one
   sentence, as now. A menu with no item does not open.
3. A role R is given to a member whose role is T by us, whose role is A, when R is not T, neither R nor T
   is the founder, and A is the founder, or A is a moderator and neither R nor T is moderator. The
   founder removes anyone but the founder; a moderator removes a member or an observer. Nobody else
   changes a role or removes anyone. (The three clients have these rules today.)
4. An item acts on the member the row names when it is chosen: it finds their peer number again by their
   key, as toxcore gives a freed number to the next member who joins. When toxcore does not list them
   then, nothing is done, and a toast says **"%1 is not in the group now"**.
5. **Key and link** opens the member's own page (Android's `GroupPeerInfoActivity`, which iOS and the
   desktop take as it is, the coordinator's decision of 10.12.2026), titled **Group member**: their
   name; their role, presence and "muted" in one line, as their row in the dossier says them; **Link**,
   while toxcore lists them online, in the words of a contact's dossier (**"Direct, with no relay."**
   or **"Via a relay. It passes on encrypted messages and cannot see what they say."**); while they
   are not a contact, **Key in this group** in groups of four with its sentence and **Copy key**
   (DESIGN-contact-ids.md §2): a contact is a member whose link their contact confirmed
   (docs/DESIGN-group-member-proof.md §6; a claim alone makes no contact), and their page has Open the
   conversation and Copy ID of rule 2 in its place, the key box left out (the `page` of the `menu`
   cases), and the line of docs/DESIGN-group-member-proof.md §8 for a member whose link was kept before
   that contract; and the items of rule 2 but Key and link, in their order and on their conditions
   (Write privately may be a field with Send on the page, as Android has it). It follows the member
   while it is open.
6. A name is one of an **automated test client** (Android's `HelperGroup.is_automated_test_name`, the
   `bot` cases) when, with the characters up to U+0020 taken off both ends, it is `tt2` or `uh2` (any
   case), white space and ASCII digits; or holds `TrifaMaterial` or `envsh`; or starts with
   `zzzzzoffline`; or starts with `0seid0` (any case) and a hyphen or an underscore; or starts with
   `venom-ngc` (any case). **What is this bot?** opens, from below on the phones, **Automated client**
   with **"Not a human tester: a headless TRIfA/CI client in the public group. Names like Cameron
   Willis come from RandomNameGenerator in TRIfA. Its key in this group: %1"** (%1 their key; Android
   said "ID: %1", which a key is not) and **Copy key**. A test client who is not a contact has no row in the
   dossier's member list and is in none of its numbers (docs/MEMBERS.md, "Automated test clients", the coordinator's
   decision of 10.12.2026): their menu opens from their name in the group's chat (an author, a mention), and their own
   page (5) offers What is this bot? as its menu does.

The items are the `menu` cases; the names, the `bot` cases; the counts with test clients among the members, the
`members` cases.

## 8. Leaving a group, and its history

Android kept the history of a group it left, the group staying in the list marked as left; the desktop
asked in the menu of its row (Also remove chat history, off) and then took the group off the list either
way, and removed the history from its dossier; iOS removed it. One rule: the person chooses, in the
question of leaving, and a history kept stays in sight.

1. **Leave the group** (the group's dossier, the menu of its row), while we are a member, asks once,
   from below on the phones:
   - **"Leave %1?"**, %1 the group's name isolated as docs/NAMES.md says;
   - **"The members see that you left. To come back you need an invitation or the group key."**, or
     for a group by invitation only **"The members see that you left. To come back you need a new
     invitation."**;
   - **Leave and keep the history** and **Leave and delete the history**, in the danger colour, then
     **Cancel**, which Enter, Esc and a tap outside choose.
2. **Leave and keep the history.** Its files stop first, while its members still hear us
   (docs/LARGE-FILES.md section 5): each member's file of it that still comes stops as at Delete (5),
   its row staying, and the members that send it are told; a send of ours ends and is said not sent,
   with Send again, as its Cancel says it; a serve of a file here to a member ends. Then the client
   leaves as now (the leave notice, then `tox_group_leave`) and the group stays in the chat list as one
   we left: its history, files included, stays as it was and can be read, searched and forwarded;
   nothing comes and nothing goes; the field gives way to **"You left this group."**; its row offers
   what a group we are not a member of offers (docs/MESSAGE-MENU.md, the menu of a chat's row), and its
   dossier shows its name, its key and the members this device saw last, whose rows open nothing
   (section 7, rule 1), with **Delete** in place of Leave the group.
3. **Leave and delete the history.** As 2, then the group goes from this device as Delete (5) takes it;
   its files, stopped by 2, are not looked at again.
4. A group we left with its history that we join again (an invitation taken, a join by its ID) is the
   same chat: its history stays, what comes is added to it, and we are a member again: a file here is
   served again to a member that asks for it, and a file of ours said not sent at the leave goes by its
   Send again. A group whose history went comes back as a new chat.
5. **Delete** of a group (the menu of its row, the dossier of a group we left) asks once **"Delete
   %1?"** with **"The group, its messages and its files are deleted from this device. If you are still
   in the group, you leave it."** and **Delete** in the danger colour, then Cancel. While we are a
   member its files stop first, while its members still hear us (docs/LARGE-FILES.md section 5): each
   member's file of it that still comes stops and the members that send it are told; a send of ours,
   or a serve of a file here to a member, ends. Then the group is left, as 2 does, and its chat,
   its history and its files go from this device once those sends ended (3 s at most). Several chats
   deleted at once (CNT-07) go so under their one question.
6. Under Leave the group in the dossier: **"Its messages stop coming. You choose whether its history
   stays on this device."**
7. What else a group takes with it when it is left (its mute, its wallpaper, our invitations to it
   that wait, the place it was read at) goes as the other contracts say, whichever history was chosen;
   Khandaq Community left is never joined by itself again, either way.

The questions and what stays after each step are the `leave` cases: `ask` is the question (`title`,
`message` and `actions` are keys of `words`), `leaves` whether the client leaves the group in toxcore
then, and `row`, `history` (how many messages stay), `field` (`write`, `leftBar` or none) and
`dossier` (its last action: `leave`, `delete` or none) what stays.

## 9. What each client changes, and what was decided

| Client | §4 rule 9 (GRP-10) | §6 | §7 | §8 |
|---|---|---|---|---|
| Desktop | done (12.12.2026): `Air::GroupInvitation` takes the steps of the `invitation` cases in the core, kept by the chat id (the password with the joins by ID, the join that waits and its contact in the profile, `waitingJoins`); Join with a password on the card and Enter password ask in the field of 9.1 (`AirGroupPasswordPrompt`), Enter password for a group begun by an invitation too (it never synced: `canRejoinByChatId`), and for a group this device synced it says first that it is joined again as a new member; the line of 9.4 under the field and under Group password; an invitation taken by itself while that join waits, however long after | done (12.12.2026): the password and the limit right after Who can join, before Who can write; Set or None for the founder too, the field under it; the password itself is handed to the founder's dossier alone | Write privately not for an observer; the toast of rule 4 for a member gone when the item runs (it says that the group did not take the change); Key and link and its page; What is this bot?; test clients out of the member list, its search, the @mention list and the numbers (MEMBERS.md) | the question of rule 1 in the dossier and the row (the row asks with a check box, `RemoveChatDialog`, and the dossier removes the history, `Widget::leaveGroup`); a group left with its history stays in the list (`Widget::discardGroup` takes every group off it); Delete of a group (MESSAGE-MENU.md) |
| Android | done (12.12.2026): `GroupPasswordJoin` takes the steps of the `invitation` cases and keeps them by the chat id; `GroupRefusals` and `GroupJoinRefusals` the runs of section 4; Join with a password on the card in Requests, Enter password in the refusal and in a member's settings, the line of 9.4 in the chat and the settings | done (12.12.2026): the limit for everyone, with no number while toxcore does not know it; Set or None to everyone as toxcore holds it and the founder's password in its field since 13.12.2026, through `tox_group_get_password_size` and `tox_group_get_password` in `jni-c-toxcore.c` and the callback of the password's length (the native library rebuilt for them alone, without NET-03 and NET-04); while toxcore cannot say, the founder's row as this device set it (a fact kept with the profile) and no row for a member; a member the group refused sees "Invalid group password." (rule 4); rule 6 done (12.12.2026): before the group synced, no key, Copy or QR code (the dossier, the menu of the row), Who can join says Connecting and the limit no number, and the group's row keeps no privacy of toxcore's defaults; the dossier and the menu of the row read no privacy either while toxcore does not hold a group this device is in (the first seconds after a start) | done (12.12.2026) in the menu (`AirGroupMemberChoices`): what a member not listed may be offered, the order, the words, Copy ID, the observer, the toast of rule 4; "Its key in this group" in the bot's words and What is this bot? on the member's own page (`GroupPeerInfoActivity`) done (12.12.2026); a test client by the contact the group exchange links (`GroupContactExchange.contactOfMember`, `GroupMemberCounts.isTestClient`), not by the friend list, done (13.12.2026); the member's own page offers the items of rule 2 but Key and link as the sheet reads them (`AirGroupMemberChoices.screen` over `sheet`: Copy ID, Hide and Show, the field of Write privately only while toxcore lists the member) and a name in the chat of a group we left opens nothing (rule 1), done (14.12.2026) | the question of rule 1, the line of rule 6 and Delete in the dossier of a group left done (12.12.2026, `GroupListHolder.ask_leave`); the field of a group left says "You left this group." (12.12.2026); done (14.12.2026): the `leave` cases (`GroupLeaveSteps`, by which the question asks and acts and the dossier and the field show), nothing goes from the chat of a group left (no Reply, Edit, reaction or Delete for everyone: `HelperGroup.group_takes_our_messages`), its dossier without Notifications and words of who gets a message, its chat without Live video and Mute notifications, "You left this group." under its name |
| iOS | done (11.12.2026): objcTox `OCTGroupPasswordJoin` takes the steps of the `invitation` cases and keeps them by the chat id; Join with a password on the card (`AirRequestCell`) and in the invitation alert; Enter password in the refusal's alert and in a member's settings; the line of 9.4 in the chat and the settings. Since 10.12.2026 the request for an invitation is answered for a public group only | done (12.12.2026): both rows for a member right after Who can join, Set or None as toxcore holds it and the limit with no number while toxcore does not know it (it showed `kOCTDefaultGroupPeerLimit`), that the group is full, the founder's rows off while the group is disconnected; rule 6: before the group synced here objcTox says its privacy is not public, its limit is not known, and a read of its settings writes toxcore's defaults over neither; the dossier shows no key, no Copy, no QR code and no switch to open it, Who can join says Connecting; the request for an invitation (184) and the history sync refuse such a group; an invitation taken is stored as not public until the group says | done (12.12.2026) in the sheet (`AirGroupMemberSheet` over `AirGroupMemberMenu`): the order and the words, what a member not listed may be offered, Mute kept by the key (`OCTRealmManager`: a peer number another member takes takes nothing of it), Write privately not for an observer, Key and link and its page (`AirGroupMemberPageController`), What is this bot? with "Its key in this group"; left: test clients out of the member list, its search, the @mention list and the numbers (MEMBERS.md, GRP-11) | done (12.12.2026) in the dossier: the question of rule 1, the line of rule 6, a group left with its history stays in the list (objcTox `leaveGroupKeepingHistoryInChat:`: no group number, marked left, never joined again by itself; an invitation or a join by its ID makes it ours again, the same chat), "You left this group." in place of the field, its dossier with the members it saw last, whose rows open nothing, and Delete; the row's Leave the group in the list asks it too (`ChatRowMenu.confirmLeaveGroup`), and the row of a group left offers what a group we are not in offers (docs/MESSAGE-MENU.md section 5) |

Every client runs the vectors of both versions in its tests; Hide and Show come with GRP-09
(docs/DESIGN-group-mentions-hidden.md).

Decided by the coordinator (10.12.2026):

- Android's **Key and link** and **What is this bot?** go to iOS and the desktop (section 7, rules 5
  and 6); nothing is taken off Android.
- No client answers the request for an invitation (packet 184) of a group by invitation only, not even
  from a contact it invited into it itself: the rule of the audit of 20.08.2026 stays as it is, and
  section 4, rule 9.4 asks the person to ask the inviter.

- Automated test clients are left out of the member lists and the numbers on every client, as Android
  left them out alone (`HelperGroup.should_hide_peer_from_member_lists`); What is this bot? is reached
  from their name in the chat and from their own page. The rule is docs/MEMBERS.md's (version 2).

Decided by the coordinator (14.12.2026):

- Android takes section 2, rule 7 (`GroupRejoinAtStart`). Before, it joined such a group again only when
  its chat or its info was opened, a message was sent to it, its members were listed or a contact was
  invited into it (`HelperGroup.ensure_group_in_tox`); the desktop and iOS joined it at every start
  already.
- A group an invitation began that had not synced stays as each client has it (the item under rule 7):
  nothing changes on iOS or the desktop.

Android asks no friend for an invitation (184) at the join of rule 7: its row keeps no privacy before the
group synced, and the chat id of a group by invitation only would go to every friend online. The desktop
asks its friends at that join (`requestGroupInviteFromFriends`), as it keeps the joins by ID alone.
