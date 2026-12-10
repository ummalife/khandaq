# Group settings: one contract for every Khandaq client (v2)

Version 2, 10.12.2026, written against master `ed6dea667` (#1195). It adds an invitation to a group with a password
(section 4, rule 9: GRP-10 of docs/PARITY.md), what a member and the founder see of the password and the member limit
(section 6, which makes rule 2 of section 1 a MUST), and the member menu, with the members toxcore does not list now
(section 7). Version 1, 01.12.2026, was written against master `007466de` after reading what Android, iOS and the
desktop do with the settings of a group, and what toxcore (NGC) does with them. It covers the password, the member
limit, who can write, the topic lock, and what a client does when the members of a group do not let it in. The
privacy of a group (who can join) has its own rules in design/DESIGN.md.

| File | What |
|---|---|
| `docs/GROUP-SETTINGS.md` | this document |
| `tools/groups/group_settings_vectors.json` | the 73 vectors of version 1: 41 member limits as typed, 7 full groups, 17 passwords, 8 runs of refusals |
| `tools/groups/group_settings_vectors_check.py` | their reference (Python, standard library); `python3 -I tools/groups/group_settings_vectors_check.py` checks every vector |
| `tools/groups/group_settings_v2_vectors.json` | the 44 vectors of version 2: 16 invitations step by step (section 4, rules 8 and 9), 11 views of the password and the limit (section 6), 17 member menus (section 7) |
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
   another password on another client.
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

## 3. The member limit

1. A whole number **from 1 to 65535**, in decimal digits of any script, at most 6 of them, with white
   space around. A sign, a separator, a letter or anything else is refused. toxcore takes 0 as well,
   and nobody could join that group then.
2. A group is full when as many peers are in it as the limit says, or more (`peers >= limit`); peers are
   counted as toxcore counts them, this device included. A limit toxcore does not know yet (0) is never
   full, and no number is shown for it.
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
| Desktop | `src/model/air/airgroupsettings.*`, `src/core/core.cpp` (`joinGroupchat`, `rejoinWithPassword`, `onGroupJoinFail`, the request for an invitation), `src/widget/air/airgroupsetup.*`, `src/widget/air/airgroupdossier.cpp` (`showMemberMenu`), `src/model/air/airgroup.cpp` (`memberActions`) | `test/model/airgroupsettings_test.cpp` (version 1) |
| Android | `AirGroupSettingsModel`, `GroupInfoActivity`, `MainActivity.join_group_invite`, `HelperGroup` (refusals, the request for an invitation), `AirGroupMemberChoices`, `GroupMemberActions`, `AirGroupModel` (roles) | none yet |
| iOS | `GroupInfoController`, `AirListDataSource.joinGroup`, `ActiveSessionCoordinator` (the invitation alert, refusals), objcTox `OCTSubmanagerGroupsImpl` (accept, refusals, the request for an invitation), `AirGroupMemberSheet` in `AirGroupDossier.swift`, `AirGroupModel` (roles) | none yet |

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

The rows and the notes under them are the `view` cases: `notes` lists `passwordNote` (1) and `full`
(2), in that order.

## 7. The member menu

The sheet or menu of a member, from their row in the group's dossier and from their name in the group's
chat where the client has it. toxcore lists a member, with a peer number, only while they are in the
group now; the clients also show the members they have seen (docs/MEMBERS.md), who have no peer number
then. What needs one (a private message, a change of role, a removal) is not offered for them; what
their key allows is.

1. Our own row, and a key this device had in the group before (a join again), open nothing.
2. The items, in this order, each only while its condition holds:

   | Item | Words | Offered when |
   |---|---|---|
   | `write` | Write privately | toxcore lists the member, and our role is not observer (toxcore refuses an observer's private message, `gc_send_private_message`) |
   | `open` | Open the conversation | the member is a contact (DESIGN-contact-ids.md) |
   | `add` | Add to contacts | the member is not a contact and their key is known, listed or not: an offer to one who is not online waits (DESIGN-contact-ids.md §3) |
   | `copyId` | Copy ID | the member is a contact and an ID of theirs is known (DESIGN-contact-ids.md §2) |
   | `mute` / `unmute` | Mute in this group / Unmute in this group | their key is known; kept by their key, listed or not |
   | `hide` / `show` | Hide their messages / Show their messages | their key is known (docs/DESIGN-group-mentions-hidden.md §3.2) |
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

The items are the `menu` cases.

## 8. What each client changes, and what is open

| Client | §4 rule 9 (GRP-10) | §6 | §7 |
|---|---|---|---|
| Desktop | Join with a password on the invitation card; Enter password for a group begun by an invitation (`canRejoinByChatId` refuses it now: it never synced, and was no join by its ID); the line of 9.4; an invitation taken by itself while that join waits, past the 10 minutes of the request | the password and the limit before Who can write; Set or None for the founder too | Write privately not for an observer; the toast of rule 4 for a member gone when the item runs (it says that the group did not take the change) |
| Android | all of it: `join_group_invite` takes every invitation with no password, and a refusal is told nowhere (GRP-05) | both rows for a member; for the founder Set or None and the password, which needs `tox_group_get_password_size` and `tox_group_get_password` in `jni-c-toxcore.c` (a build of the native library); no number for a limit toxcore does not know (it shows `DEFAULT_GROUP_PEER_LIMIT`) | for a member not listed no private message, role or Remove; Remove after the roles; the words Write privately and Open the conversation; Copy ID for a contact only; Write privately not for an observer; the toast of rule 4 for a member gone when the item runs (it says that the change failed) |
| iOS | all of it: `AirListDataSource.joinGroup` and the invitation alert take every invitation with no password, and a refusal for the password is an alert without Enter password; and as 9.4 says, no answer to the request for an invitation of a group by invitation only (objcTox `handleFriendGroupInviteRequestFromFriendNumber` answers it for any group) | both rows for a member; no number for a limit toxcore does not know (it shows `kOCTDefaultGroupPeerLimit`) | the row of a member not listed opens the menu of what their key allows; Mute kept by the key (objcTox keeps it by the peer number); Write privately not for an observer |

Every client runs the vectors of both versions in its tests; Hide and Show come with GRP-09
(docs/DESIGN-group-mentions-hidden.md).

Open, for the coordinator:

- Android's member sheet has two more items, **Key and link** (the member's own screen) and **What is
  this bot?** (an automated test client in a public group). They stay last on Android until it is
  decided whether the other clients get them or Android drops them; the `menu` cases leave them out.
- Rule 9.4 asks the person to ask the inviter. A client could instead answer the request for an
  invitation (packet 184) of a group by invitation only from a contact it invited into that group
  itself, lately, who is not in it; that widens the rule of the audit of 20.08.2026, and is not in this
  version.
