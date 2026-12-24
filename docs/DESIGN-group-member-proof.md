# Groups: a member is shown as a contact only once that contact confirms it

The audit of 14.12.2026 (SEC-08, and GRP-21 for inbox #161). The group exchange
(DESIGN-group-contacts-private-mentions.md §1) took a member of a group for one of our contacts on
the ID the member's own packet carried. That ID is only what its sender says it is: nothing tied it
to the member, and every client showed such a member as the contact (their photo, Open the
conversation, Copy ID, "online in «G»" in the contact's conversation, "already in the group" in the
invite list). This contract keeps the exchange and adds the proof it lacked: the contact confirms,
over their own friend connection, that the member's key in the group is theirs. It replaces every
step of §1 of the group contract that made a link or a contact from the ID of a packet alone.

## 1. What toxcore proves, and what it does not

- **The member a packet of a group came from.** NGC opens every connection between two members with
  a handshake sealed by both of their permanent keys in the group (`unwrap_group_handshake_packet`,
  a `crypto_box` of the sender's key and ours); the key a client reads for the sender
  (`tox_group_peer_get_public_key`) is that key.
- **The contact a friend packet came from.** net_crypto opens a friend connection with both
  long-term keys; the key of the friend number of a callback is the contact's.
- **Not** the ID inside an offer (`61`) or an accept (`62`), nor a key a contact names in packet 162:
  each is what its sender writes.

So it takes both sides. The member's own packet ties the member to an ID: a **claim**. The contact's
answer over their own connection that the member's key is theirs: the **proof**. A claim with its
proof is a **link** `{group, member key} -> contact`. Nothing is signed: the long-term key of a Tox
ID is a Curve25519 key for `crypto_box`, and this contract adds no cryptography to any client.

Every client answers only about itself (§5): it confirms a key it holds, never one it knows of
someone else. Two people who agree that one of them stands for the other can always do so; nobody
can be made to stand for someone who does not say so.

## 2. The packets

The friend custom lossless packet 162 (DESIGN-group-invite-members.md §2) gets three more kinds:

| what    | bytes | contents                                                         |
|---------|-------|------------------------------------------------------------------|
| id      | 1     | `A2` (162)                                                       |
| magic   | 2     | `4B 51` ("KQ")                                                   |
| version | 1     | `01`                                                             |
| why     | 1     | `03` the question, `04` yes, `05` no                             |
| subject | 32    | SHA-256 over `KQ member proof 1` (17 ASCII bytes), the chat id of the group (32 bytes) and the key of the member in it (32 bytes) |

**37 bytes exactly.** The question carries the hash, not the group: a contact who is not in that
group with that key learns nothing from it, and one who is learns only what their own key is.

The test vector: the chat id 32 bytes `11` and the key 32 bytes `22` have the subject
`84186D334C65258539424C2FD3ABF5C36039407FD11FE5646A8A2D42352D3818`, and the question is

```
A2 4B 51 01 03
84 18 6D 33 4C 65 25 85 39 42 4C 2F D3 AB F5 C3 60 39 40 7F D1 1F E5 64 6A 8A 2D 42 35 2D 38 18
```

More of them, and every packet a client drops, are in `tools/group-contacts/member_proof_vectors.json`.

### Receiving

Checked in this order; the first check that fails drops the packet, silently:

1. bytes 1 and 2 are `4B 51` and byte 3 is `01`;
2. why `01` or `02` with a length of 69 (DESIGN-group-invite-members.md §2, its checks from there),
   or why `03`, `04` or `05` with a length of 37;
3. a question is answered as §5 says; a yes or a no counts only as the answer to a question we asked
   that very contact and still wait for (§4); any other answer changes nothing.

Why `06` to `08` (a group's founder telling its admins that it is, a role asked of it, and its answer) are
docs/GROUP-MODERATION.md section 10.4. A client that does not read that contract drops them by rule 2.

## 3. Claims

What the exchange does now, event by event. "C" is the key in the first 32 bytes of the ID of the
packet (or the key of the request), "K" the member, "G" the group; the drops of §1 of the group
contract come first, as before (length and check, ourselves, a muted, hidden or blocked sender, a
second offer within 60 seconds).

| event | what the client knows | what it does |
|---|---|---|
| an offer from K | C is no contact | the request card "From the group «G»", as before; no claim yet |
| an offer from K | C is a contact and `{G, K}` is linked to C | the accept goes at once, as before; C's ID from the offer is kept |
| an offer from K | C is a contact otherwise | a **claim**, whose accept **waits**; nothing goes to K; the question goes to C (§4) |
| Accept on that card | C is no contact | the request to C's ID with the nonce, the accept to K while K is in the group, as before; a claim, **made by the exchange** |
| Accept on that card | C became a contact meanwhile | the accept to K; a claim |
| Accept on that card | `{G, K}` was linked to C meanwhile | the accept to K; C's ID kept |
| an accept from K, with the nonce of our offer to K | C is no contact | **nothing**: the offer waits for C's own request with that nonce; the accept no longer adds C |
| an accept from K, with the nonce of our offer to K | C is a contact and `{G, K}` is linked to C | the offer is done; C's ID from the accept is kept |
| an accept from K, with the nonce of our offer to K | C is a contact otherwise | the offer is done; a claim; the question goes to C |
| an accept from K, with no offer of ours | a claim or a link of K and C without C's ID (their request came first) | the ID of the accept fills it, and is kept as C's ID once it is a link; nothing else |
| a request from C with the nonce of our offer to K | (C is no contact: toxcore hands no request from a contact) | accepted without asking, named with K's name in G, as before; the offer is done; a claim, **made by the exchange** |
| a request with a nonce of no offer of ours | | an ordinary request without the marker, as before |

- A claim is never shown (§6) and makes no link, whatever it holds.
- One claim per `{G, K}`: a newer one replaces an older one. A claim is kept on disk with the
  contact's key, their ID when the packet had one, the nonce of the offer, whether its accept waits,
  whether the exchange made its contact, and its time; it goes 30 days after it was made, with an
  accept that still waits, and at once when its contact or its group is removed.
- "Made by the exchange": the contact exists because of this claim, without the person typing,
  scanning or opening their ID: a request with our nonce, or Accept on a request card from a group.
- A contact the exchange made is named with the member's name in the group until their own name
  comes, as before: from the claim, which is all there is at that moment.

## 4. The question and its answer

- A client asks C about every claim of C (the question of §2, with the subject of `{G, K}`) while C
  is online, that is while C's friend connection is not `TOX_CONNECTION_NONE`: when the claim is
  made, and each time C comes online, once per claim and connection. A question toxcore refuses
  waits for the next connection.
- A claim of `{G, K}` and C that C denied less than 24 hours ago is dropped as it comes, and asks
  nothing.
- **Yes** (`04` with the subject of the claim, from C): the claim is a link. C's ID from it is kept
  (DESIGN-contact-ids.md §1); an accept that waits goes to K now when K is online in G, else the
  first time K is online there (until the claim would have gone); our own key in G now is kept with
  the link (§7). The screens that show the member or C read it again.
- **No** (`05`): the claim goes, silently: nothing is shown or sent. When the exchange made its
  contact and no link stands on that contact, the contact is removed as Remove contact removes one.
  A contact the person added stays. The quiet day above starts.
- **No answer** (a client older than this): the claim waits and is asked again at C's next
  connection, until it goes after 30 days. Its contact stays.

## 5. Answering a question

- To a question of a contact: **yes** when its subject is that of a group toxcore holds and a key of
  ours in it, the one we have now or one we had in that group before (the keys each client keeps for
  inbox #74: Android `OwnGroupKeys`, iOS `OCTGroupOwnKeys`, the desktop `Air::OwnGroupKeys`); **no**
  otherwise. Nothing the client knows of other members or contacts is ever answered for.
- The answer goes at once over the same connection, with the subject of the question; one toxcore
  refuses is not tried again (the asker asks at the next connection).
- At most 30 answers to one contact in any 60 seconds; a question past that is dropped.
- The founder of Khandaq Community (GROUP-MODERATION.md section 10) answers so for its one group,
  with two differences: of the 30 it counts only the answers that went out, and while toxcore does
  not give it its group yet it answers nothing, as a no then could deny its own key. A client counts
  each question it answers, whether its answer went or not.

## 6. What a link shows, and what a claim does not

Only links are read where a client shows a member as a contact, or a contact as a member:

- the contact's photo on the member's tiles (the feed, the members, the `@` list, the header of the
  member's private conversation);
- Open the conversation and Copy ID on the member, and the member's key box ("Key in this group")
  left out (DESIGN-contact-ids.md §2, the row of a member who is a contact);
- "online in «G»" in the contact's conversation (inbox #81);
- "already in the group" in the invite list (DESIGN-group-invite-members.md §3), beside the keys of
  packet 162;
- the New contact line that holds a member's key (DESIGN-contact-ids.md §3, case 2);
- the member who is never an automated test client (docs/MEMBERS.md v2).

A member with a claim and no link is shown as any member who is not a contact: initials, Add to
contacts, their key in the group with its sentence; one kept before this contract has the line of §8
on their own page. Add to contacts there sends a new offer, as for anyone.

## 7. A member whose key in the group changed (GRP-21, inbox #161)

toxcore makes a new key pair for every join (`create_new_chat_ext_keypair`), so a member who leaves
and joins again, or joins again by an invitation, is a new key to everyone, and the link of the old
key leads to nobody listed. The member's own client restores it:

- Each link keeps our own key in the group from the moment of its proof.
- A group left with its history (GROUP-SETTINGS.md section 8) keeps its links, each with the key of
  ours it kept: they are what a join again offers our new key from.
- When our key in G now is not the one a link kept (we joined again), and the link's contact is still
  a contact, the client sends a **silent offer** from the key it has now to the link's member: no
  toast, no "Request sent", and a member who is not online in G gets it the first time they are
  there, as a waiting offer (DESIGN-contact-ids.md §3). The link then keeps our key now.
- On the other side the offer is an offer of a contact (§3): a claim, the question to us, our yes,
  their link of our new key, and their accept, which here finds its member linked already and only
  ends the offer. Their link of our old key stays, for the photos of what we wrote before.
- A link kept with no key of ours yet takes our key now and sends nothing.

Nothing in this lets anyone but the member themselves restore a link: the new key is proven exactly
as any other.

## 8. Links kept before this contract

Every link a client kept before this contract was made without the proof. From this version on each
is a claim of its member and contact (its accept does not wait, the exchange did not make its contact)
and is shown as nothing until its contact answers: yes, and it is a link again; no, and it goes; no
answer, and it waits hidden, asked again at each connection of the contact (decision of
14.12.2026).

So that a contact's photo and Open the conversation do not just go (inbox #161), the member's own page
(GROUP-SETTINGS.md section 7, rule 5) of a member whose claim was kept before this contract, while its
contact is a contact, says so in one line, without the contact's name or photo: **"This member was
linked to one of your contacts. The link comes back when that contact confirms it in an updated
Khandaq."**, their key in the group with its sentence beside it as for any member who is not a
contact. A claim made from this version on has no such line: an impostor's claim gets not even a
nameless hint, and such a claim lives a short while, as its contact online answers soon and a no
takes it away without a word (decision of 15.12.2026). The `shown` cases say what each record shows.

## 9. Older clients

- A client older than this drops the question and the answers (§2): its contacts' claims about it
  stay claims, and are shown as nothing. With such a contact the exchange still makes the contact,
  as before, but no link.
- Such a client still answers an offer of a contact at once, and links as it did; that is its own
  behaviour, which this contract cannot change.
- A client older than this that offers to a new one hears no accept from a contact until the proof:
  its offer waits, as for a member who never answers.

## 10. What changes in the earlier contracts

- DESIGN-group-contacts-private-mentions.md §1: "B receives an offer", step 2 (no accept at once for
  a contact), "A receives either of them" (no contact from the accept alone, no link before the
  proof), "Both sides remember" (only a link, §3 and §4 here).
- DESIGN-group-invite-members.md §2: why `03` to `05` (§2 here); §3: "from the group exchange" means a
  link.
- DESIGN-contact-ids.md §1, "Where a contact's ID comes from", source 3: the group exchange, once its
  claim is a link or when its member is linked already; §3, case 2: a member who is linked.
- Since GRP-23 (§13): DESIGN-group-contacts-private-mentions.md §1, the packet `63`;
  DESIGN-group-invite-members.md §2, the record of an invitation and what a why `01` starts.

## 11. What each client adds

- **Android**: the three kinds in `GroupInviteMembers` (the reader and the dispatcher of 162);
  `GroupMemberProof` for the subject, the answer, and the rules of §3, §4 and §7; the claims in the
  rows of `GroupContactExchange`; the questions on a friend's connection; the readers of §6.
- **iOS**: the three kinds where `OCTTox.m` reads 162; the rules in objcTox
  (`OCTGroupMemberProof`); the claims in `OCTGroupContactStore`; the questions on a friend's
  connection (`OCTSubmanagerFriendsImpl`); the readers of §6 through `OCTSubmanagerGroups`.
- **Desktop**: the three kinds in `Air::readGroupKeyPacket`'s neighbour (`airmemberproof`); the claims
  in `Air::LocalStore`; `Core::onLosslessPacket` and `Core::onConnectionStatusChanged`; `Widget`'s
  exchange; the readers of §6 through `AirLocal`.

## 12. Tests

Each client reads `tools/group-contacts/member_proof_vectors.json`: every subject, every packet built
and read back and every one dropped, every answer of §5, every row of the table of §3, every answer
of §4 with what follows, the asking and the quiet day, the silent offers of §7, the limit of
answers and what a member's record shows (§6 and §8). Each also drives its own exchange with packets
of a member whose ID names a contact who says no, says yes, or says nothing, and shows nothing of the
contact before a yes. The packets of such a member come from `tools/group-contacts/` in the hand
passes, never from an app.

## 13. A contact who joins by our invitation (GRP-23, 16.12.2026)

A contact B whom we invite to a group G, and who joins it, is a new key K there (§1, §7): until one of
the two taps Add to contacts, each shows the other as a member who is no contact. Here the inviter's
client starts the exchange by itself. The proof is that of §3 and §4, unchanged.

**The record.** When toxcore takes our invitation of B to G (one sent at once, or one that waited for B
to come online, DESIGN-group-invite-members.md §2), the client keeps `{G, B's key} -> when` on disk, in
place of an earlier one of that pair. It is the client's own: it never goes on the wire, no packet
carries it and no screen shows it.

**The start.** B's packet 162 of why `01` that passes the checks of DESIGN-group-invite-members.md §2
(a group we are in, a key K that is not ours there) takes the record of `{G, B}`: the first such packet
uses it up, whatever follows. When the record was made less than 30 days before, the client makes a
**silent offer to a contact**, the packet `63` below, to K, unless

- `{G, K}` is a link already, to B or to anyone else;
- an offer of ours to K in G waits or went and is not answered yet (one offer per member, as in §1 of
  the group contract);
- B is blocked on this device, or K is a member hidden in G (DESIGN-group-mentions-hidden.md 3.3).

The offer is kept and goes as the silent offer of §7 does: no toast, no "Request sent"; it goes the
first time K is online in G, and goes away after 30 days unanswered.

**The packet.** `63` has the layout of the offer `61` (DESIGN-group-contacts-private-mentions.md §1:
54 bytes, our address and a new nonce) and says: an offer to a member whose ID is one of your
contacts. Its test vector is in the `grp23` part of `tools/group-contacts/member_proof_vectors.json`.

**Receiving `63`.** First the drops of §1 of the group contract, as for `61`: the length and the
checksum, ourselves, a muted, hidden or blocked sender, a second offer of that member within 60
seconds. Then, with C the key of the ID in it:

- C is a contact: the rows of §3 for an offer (the accept at once when the member is linked to C
  already; otherwise a claim whose accept waits, and the question to C);
- C is no contact: it is dropped, silently: no request card, no claim, no notification, nothing sent.

**What follows.** B's client holds a claim of A's key in G naming A, the inviter; A answers B's
question about its own key (§5), B links it, and B's accept goes to A's key in G. That accept, with the
nonce of A's offer and naming B, a contact of A, is the row of §3 "an accept from K, with the nonce of
our offer to K, C is a contact otherwise": A holds a claim of K naming B and asks B, and B's yes links
it. Both are linked, and neither tapped anything.

**Why `63` and not `61`.** Packet 162 is only what B says (§1): B may name the key of someone else. A
`61` would show whoever holds that key a request card with A's ID. A `63` reaches only a member who has
A as a contact, and every link still comes from its own contact's yes: a member X named falsely makes
at most a claim of A, which A confirms truly, and A a claim of X, which X confirms truly. Nobody is
shown as someone else.

**Edges.**

| what happens | what the client does |
|---|---|
| why `02` from B | nothing; the record waits for a why `01` until its 30 days |
| why `01` and no record of `{G, B}`, or one 30 days old or more | nothing; such a record goes |
| a second why `01` of B for G (toxcore hands it over again, or B joins again with a new key) | nothing: the first took the record; a new key of B gets a `63` only after a new invitation of ours |
| `{G, K}` a link already, an offer of ours to K that waits or went, B blocked, or K hidden | nothing; the record goes |
| we leave G, or delete it | the records of G go, and our offers of this section in G, waiting or gone; the claims of G go (§3) |
| B removed or blocked | the records of B go, and our offers of this section made for B, waiting or gone; B's claims go with B as a contact (§3) |
| A's offer crosses one of B to A's key (Add to contacts, or B's own silent offer of §7) | each packet is a row of §3; both claims are proven, and a second accept finds its member linked already |
| B's client is older | it drops `63` (DESIGN-group-contacts-private-mentions.md §1: a dispatcher takes only its own ids); A's offer waits its 30 days, silently |
| A's client is older | it sends nothing: as before, each shows the other as a member who is no contact |
| a contact request marked with the nonce of A's `63` | an ordinary request, as one with a nonce of no offer of A's (§3): a `63` asked nobody to become a contact, so nobody is added without asking |

**Each client.** Android: the record in the rows of `GroupInviteMembers` (`invited` keeps it, the
reader of why `01` takes it); the start and the offer in `GroupContactExchange` (`offerToContact`);
the rules in `GroupMemberProof`; `63` in `GroupContactPackets`. iOS and the desktop: where each keeps
the rest of this contract (§11) and the keys of 162 (DESIGN-group-invite-members.md §6).

**Tests.** The `grp23` vectors: the packet `63` built and read back, and bytes dropped as one; what a
`63` does at its member (§3 for a contact, nothing for anyone else); whether a why `01` starts the offer
and takes the record; what each event of the edges removes. Each client also drives its own exchange:
a `63` from a member whose ID is no contact shows no card and sends nothing.
