# Groups: which contacts are already in a group (the invite list)

The report of 29.11.2026 (inbox #70, iPhone TestFlight 1.4.34): in "Invite to group" a contact who is
already a member of the group can be chosen, and after Invite the screen says "1 invitation sent".
The same is true on every client: none of them knows which member of a group is which contact.

## 1. Why no client knows

A member's key in a group is theirs in that group only (DESIGN-group-contacts-private-mentions.md §1):
toxcore makes a new key pair for every group it creates or joins (`create_new_chat_ext_keypair` in
`group_chats.c`). A contact's key is never the key of a member, so:

- iOS compares them (`AirInviteCandidates.load`, `isMember`): never equal, nobody is ever "already in
  the group";
- Android compares them too: its invite list (`FriendSelectSingleActivity`, opened with the group from its
  dossier or its chat) leaves out a contact whose key is a member's key, never one (`AirNewGroupActivity`
  is the list of a group not made yet, where nobody is a member);
- the desktop's "Invite to group" menu of a contact lists every group.

toxcore has no call that says which contact a member is, and an invitation tells its sender nothing
back: the invitee's toxcore drops an invitation into a group it is in before its client sees it
(§2, "Sending"), so "1 invitation sent" is all the inviter ever hears. Only the member can say who
they are, and only to a contact.

## 2. The packet: a member tells the contact who invited them

A friend **custom lossless** packet (`tox_friend_send_lossless_packet`), in the shape of 161 and of
186 to 191 (`[id] 'K' 'Q' [version]`):

| what     | bytes | contents                                                                          |
|----------|-------|-----------------------------------------------------------------------------------|
| id       | 1     | `A2` (162)                                                                        |
| magic    | 2     | `4B 51` ("KQ")                                                                    |
| version  | 1     | `01`                                                                              |
| why      | 1     | `01`: I joined by your invitation; `02`: I was already in the group when it came |
| group id | 32    | the group's chat id (`tox_group_get_chat_id`)                                     |
| key      | 32    | the sender's own key in that group (`tox_group_self_get_public_key`)              |

**69 bytes exactly.** The test vector every client builds and reads: why `02`, the group id 32 bytes
`0x11`, the key 32 bytes `0x22` (hex bytes, as in the dump):

```
A2 4B 51 01 02
11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11 11
22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22 22
```

### Sending (the member)

- **After we join by a contact's invitation**: `tox_group_invite_accept` of an invitation from
  contact A succeeded (Join on its card, a contact whose invitations are taken at once, or the
  invitation that answers our own join by ID, 184). To A, why `01`, with our key in the new group:
  toxcore makes it before `tox_group_invite_accept` returns.
- **An invitation to a group we are already in** (its chat id is that of a group we are in): nothing
  is taken, with no card, no notification and nothing joined, and A gets why `02` with our key in
  that group. Taking such an invitation would replace our membership (and a founder's key) with a
  new one: `gc_accept_invite` does not refuse it, it makes a new chat with the same id.
  toxcore hands no such invitation to a client: `m_handle_packet_invite_groupchat` (`Messenger.c`)
  passes on only one into a group it has not added (`group_not_added`) or knows by its ID alone
  (our join by ID, `gc_group_known_only_by_id`, in the Android, iOS and desktop copies), which is no
  membership yet: the invitation completes that join. So `02` goes when Join is pressed on an
  earlier card of a group we are in now: iOS and the desktop open the group then and do not accept
  it again. The branch for such an invitation in each client's invite callback stays for a toxcore
  that would hand one over.
- At most one packet per contact and group in 60 seconds. One that toxcore refuses is not retried:
  the next invitation asks again.
- Only to the contact the invitation came from, only for the group of that invitation, never on its
  own and never to anyone else.

### Receiving (the inviter)

Checked in this order; the first check that fails drops the packet, silently:

1. the length is 69;
2. bytes 1 and 2 are `4B 51` and byte 3 is `01` (a later version comes with its own rules: a client
   drops a version it does not know);
3. byte 4 is `01` or `02` (why `03`, `04` and `05`, of 37 bytes, are the question and the answers of
   docs/DESIGN-group-member-proof.md §2, read by its own rules);
4. the group id is that of a group we are in;
5. the key is not our own key in that group.

Then the client keeps `{group id, contact key} -> key in the group` on disk, in place of an earlier
one of that pair; the same key again changes nothing. Leaving or deleting the group removes the
group's entries, removing the contact removes theirs. An invitation of that contact to that group
that waits for them to come online (Android's pending group invitations, iOS `AirOutgoingInvites`,
the desktop's waiting invitations) is dropped: they are in.

Why `02` while we invited that contact to that group less than 2 minutes ago: the client says
**"«name» is already in the group"** (the toast, the band or the notice the invite list uses), where
the name is the contact's as the list shows it. Why `01` says nothing: the member's join shows in the
group as any join does. Such a `02` is rare (§2, "Sending"): the invite list marks a contact who is
in the group before an invitation goes (§3), from an earlier `01` and from the group exchange.

Since GRP-23 (16.12.2026) the inviter also keeps, on disk and for itself alone, when toxcore took its
invitation of a contact to a group; the first why `01` of that contact for that group takes it, and
may start the group exchange with a silent offer to the key (docs/DESIGN-group-member-proof.md §13).
Leaving or deleting the group, and removing or blocking the contact, remove those records too.

The packet makes no contact, no message and no change in the group; it changes only the invite list
(§3), besides the offer of GRP-23, which proves the member as any other. It does not tie the member's
sheet or screen to the contact: any contact could name any key, and only the group exchange (§1 of the
group contract) proves that a member is a contact.

## 3. What the invite list shows

A contact is **already in the group** when the key kept for `{group, contact}` is the key of a
member the client lists in that group now: online or offline, including the members it knew that
toxcore does not list yet (iOS, inbox #50). The same holds for a contact the client knows to be a
member from a link of the group exchange (`{group id, group key} -> contact key`, confirmed by the
contact: docs/DESIGN-group-member-proof.md §6), when that member is listed.

- Such a row stays in the list and is read, but cannot be chosen; its note is "already in the group"
  (`air_invite_already_member` on Android and iOS, the same words on the desktop).
- If that member is not listed any more (they left or were kicked), the contact can be invited again.
- The rows that can be chosen come first, as now.
- A list that is open when a packet comes shows it at once.
- The desktop's "Invite to group" menu of a contact shows a group that contact is already in as a
  disabled item with "(already in the group)".

A contact whose client is older than this is never marked: their row stays as it is now.

## 4. Privacy

The packet tells one contact which member we are in one group. That contact is in the group
(toxcore makes an invitation only for a group its sender is in) and has just invited us there. It is
what the group exchange already gives a contact who asks (§1 of the group contract: an offer from a
contact is accepted at once) and no more than a reply to 184 gives. Nobody else learns anything: the
packet goes over the friend connection only.

## 5. Older clients

A client older than this drops 162 (DESIGN-contact-ids.md §1, "Older clients"):

- Android registers only its own ids with `tox_callback_friend_lossless_packet_per_pktid`, and
  toxcore drops a packet whose id has no callback;
- iOS: the lossless callback in `OCTTox.m` returns for an id it has no branch for;
- the desktop: `Core::onLosslessPacket` hands an id it does not know to toxext, which takes only
  packets that start with its magic `AC 03 DF FE`;
- the demo contact (`infra/demo-contact/khandaq_demo.c`) ignores ids it does not know.

An older member sends nothing, so their row stays as now; an older inviter drops the packet.

## 6. What each client adds

- **Android**: 162 in `register_khandaq_lossless_pktids` and a branch in the friend lossless
  dispatcher; the sends in `group_invite_cb` (already a member) and after `tox_group_invite_accept`;
  the store; the invite list of a group (`FriendSelectSingleActivity` with the group's id) marks the
  members.
- **iOS**: a branch in the lossless callback of `OCTTox.m` before `if (pktType != 181) return;`; the
  sends where an invitation comes for a group we are in (it is dropped there) and after the accept;
  the store; `AirInviteCandidates.load` uses it in place of comparing a contact's key with members'
  keys.
- **Desktop**: a branch in `Core::onLosslessPacket` before CoreExt; `Core::onGroupInvite` drops an
  invitation into a group we are in, ahead of the automatic accept and of the answer to 184, which
  never reach the window, and sends why `02`, as Join on an earlier card of such a group does
  (`Core::joinGroupchat`); the send after the accept; the store; the "Invite to group" menu of a
  contact and any other place that offers contacts to invite.

Each with a test that builds the test vector, reads it back, and drops each of: a length of 68 and
70, another magic, version `02`, why `00` and `03`, a group we are not in and our own key; and a test
of the list: a contact whose kept key is listed in the group is already in it and cannot be chosen,
and the same contact once that key is not listed can be chosen.
