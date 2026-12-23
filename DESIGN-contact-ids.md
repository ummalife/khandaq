# Contact IDs: a contact's whole ID, what Copy puts, a key in New contact

The owner's report of 29.11.2026, the same on every client: "when you copy the key id from a group
or from anywhere else, it copies only part of the key, not the whole". The desktop's New contact
had 64 hex characters in its field, the ruler said key 64/64, antispam 0/8, check 0/4, and the
verdict said "12 characters left".

A Tox ID is 76 hex characters: the key (32 bytes), the antispam (nospam, 4 bytes) and the check
(2 bytes). toxcore keeps only the key of a contact (`tox_friend_get_public_key`) and never tells
their antispam, and no client kept the ID it added a contact by: the desktop's settings keep 64
characters (`Settings::updateFriendAddress` is given the key, `personalsettingsupgrader.cpp` cuts
old ones to 64), Android's `FriendList` has no address column, iOS's `OCTFriend` holds only
`publicKey`. The only whole IDs of others any client knows are those of the group exchange
(DESIGN-group-contacts-private-mentions.md §1). So "Copy" on a contact gave 64 characters that
New contact cannot complete, and a member's key in a group is no key of an ID at all (§1 there).

This contract adds:

1. a friend packet in which each Khandaq client sends its own ID to its contacts, so that every
   client knows the whole ID of every contact on a recent Khandaq;
2. what each "Copy" puts;
3. what New contact says about exactly 64 hex characters, and an offer to a member of a group that
   waits until the member is back.

## 1. Our ID to each contact

### Packet

A friend **custom lossless** packet (`tox_friend_send_lossless_packet`), in the shape of the
Khandaq packets 186 to 191 (`[id] 'K' 'Q' [version]`):

| what    | bytes | contents                                                                 |
|---------|-------|--------------------------------------------------------------------------|
| id      | 1     | `A1` (161)                                                               |
| magic   | 2     | `4B 51` ("KQ")                                                           |
| version | 1     | `01`                                                                     |
| address | 38    | the sender's own address (`tox_self_get_address`): key 32, antispam 4, check 2 |

**42 bytes exactly.** The check is toxcore's: `check[0]` is the XOR of the address bytes 0, 2, 4,
... 34 and `check[1]` the XOR of the bytes 1, 3, 5, ... 35 (`ToxId::isValid` on the desktop,
`tox_friend_add` refuses an address whose check fails).

The test vector every client builds and reads: the key of 32 bytes `5A` with the antispam
`DE AD BE EF` has the check `60 42`, and its packet is

```
A1 4B 51 01
5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A 5A
DE AD BE EF 60 42
```

### Sending

- When a contact comes online: their connection goes from `TOX_CONNECTION_NONE` to TCP or UDP.
  Once per connection: a change between TCP and UDP is not a new connection. It is sent from the
  connection callback; toxcore marks the friend online before it calls it, so the packet goes.
- When our antispam changes (New antispam, or anything else that calls `tox_self_set_nospam`): to
  every contact online at that moment.
- A packet toxcore refuses goes at the next connection; nothing else is retried.
- Only to contacts. Members of groups get their IDs through §1 of the group contract only.

### Receiving

Checked in this order; the first check that fails drops the packet, silently:

1. the length is 42;
2. bytes 1 and 2 are `4B 51` and byte 3 is `01` (a later version comes with its own rules: a client
   drops a version it does not know);
3. the check of the 38-byte address holds;
4. its first 32 bytes are the key of the contact it came from (`tox_friend_get_public_key` of the
   friend number of the callback).

Then the client keeps `contact key -> address` on disk, in place of any earlier ID of that contact;
the same ID again changes nothing. It makes no request, no contact and nothing in the
conversation: it changes only what Copy puts (§2). Removing the contact removes it.

### Where a contact's ID comes from

A client knows the whole ID of a contact from any of these; the one learned last replaces an
earlier one:

1. this packet;
2. the ID it added them by, once `tox_friend_add` took it (New contact, a QR code, a link);
3. the group exchange (§1 of the group contract): the address in their offer or in their accept,
   once the contact confirmed that member (docs/DESIGN-group-member-proof.md §4), or at once when
   the member is linked to them already.

The packet carries the antispam the contact uses now, so it also mends an ID kept from before
they changed it.

### Older clients

Khandaq 0.2.86 and earlier (iPhone 1.4.34 and earlier) drop it:

- Android registers only its own ids with `tox_callback_friend_lossless_packet_per_pktid`
  (`MainActivity.register_khandaq_lossless_pktids`: 184 to 191; JNI: 170, 176, 181 to 183), and
  toxcore drops a packet whose id has no callback;
- iOS: the lossless callback in `OCTTox.m` returns for an id it has no branch for
  (`if (pktType != 181) return;`);
- the desktop: `Core::onLosslessPacket` hands an id it does not know to toxext, which takes only
  packets that start with its magic `AC 03 DF FE`;
- the demo contact (`infra/demo-contact/khandaq_demo.c`) ignores ids it does not know.

### Why 161

The friend custom lossless ids in use, on Android (A), iOS (i), the desktop (D), in toxcore and its
libraries and in the demo contact (bot). toxcore takes 69 (MSI) and 160 to 191 for custom lossless
packets (`net_crypto.h`), 1 to 1373 bytes.

| id      | hex     | what                                                           | sent by        | read by         |
|---------|---------|----------------------------------------------------------------|----------------|-----------------|
| 69      | 45      | toxav call signalling (MSI)                                    | all            | all             |
| 170     | AA      | toxutil msgV2 capability ping                                  | A              | A               |
| 172     | AC      | toxav keyframe and NTP channel; toxext magic `AC 03 DF FE`     | A, D           | A, D            |
| 175     | AF      | ToxProxy: friend key for the relay                             | A              | none            |
| 176     | B0      | ToxProxy: relay key for a friend                               | A              | A               |
| 177/178 | B1/B2   | ToxProxy: all sent, killswitch                                 | none           | none (reserved) |
| 179     | B3      | ToxProxy: notification token                                   | A              | none            |
| 180     | B4      | ToxProxy: wake-up request                                      | none           | none (proposal) |
| 181     | B5      | push URL                                                       | A, i           | A, i            |
| 182     | B6      | chunked text; ToxProxy group id                                | A              | A               |
| 183     | B7      | chunk acknowledgement                                          | A              | A               |
| 184     | B8      | ask a contact to invite us into a group                        | A, i, D        | A, i, D, bot    |
| 185     | B9      | keepalive                                                      | A              | A               |
| 186     | BA      | edit                                                           | A, i, D, bot   | A, i, D, bot    |
| 187     | BB      | delete for both                                                | A, i, bot      | A, i, D, bot    |
| 188     | BC      | reaction                                                       | A, i, D, bot   | A, i, D, bot    |
| 189     | BD      | read receipt                                                   | A, i, D        | A, i, D         |
| 190     | BE      | push previews                                                  | A, i           | A, i            |
| 191     | BF      | reply carried by a file                                        | A, i, D        | A, i, D         |
| **161** | **A1**  | **our ID to a contact (this contract)**                        | A, i, D        | A, i, D         |
| 162     | A2      | a member of a group, to the contact who invited them (DESIGN-group-invite-members.md) | A, i, D | A, i, D |
| 163     | A3      | whether we show that we are online (docs/DESIGN-online-badge.md)                     | A, i    | A, i    |
| 164     | A4      | ask a person for a file again (docs/LARGE-FILES.md §10)                              | planned | planned |
| 165     | A5      | the auto-delete timer of a chat with a person (docs/AUTO-DELETE.md §4)               | planned | planned |
| 166     | A6      | the end of a message to a person under that timer (docs/AUTO-DELETE.md §4)          | planned | planned |

Free everywhere before this contract: 160 to 169, 171, 173 and 174 (162 is taken since, by
DESIGN-group-invite-members.md). 160 is the filler of toxcore's
own `lossless_packet_test`; 171, 173 and 174 sit inside the 170 to 183 block of TRIfA and ToxProxy,
which upstream may extend. 161 is the first id clear of both.

### What each client adds

- **Android**: 161 in `register_khandaq_lossless_pktids` and a branch in the friend lossless
  dispatcher; the send in the friend connection callback and after a new antispam.
- **iOS**: a branch in the lossless callback of `OCTTox.m` before `if (pktType != 181) return;`;
  the send on a friend's connection and after a new antispam.
- **Desktop**: a branch in `Core::onLosslessPacket` before CoreExt; the send in
  `Core::onConnectionStatusChanged` and `Core::setNospam`.

Each with a test that builds the 42 bytes, reads them back, and drops each of: a length of 41 and
43, another magic, version `02`, a wrong check, and an ID whose key is not the sender's.

## 2. What each Copy puts

| where                                       | when                    | the button                  | puts               | after                       |
|---------------------------------------------|-------------------------|-----------------------------|--------------------|-----------------------------|
| a contact (their screen, dossier, menu)     | their ID is known (§1)  | "Copy ID"                   | the 76 characters  | "ID copied"                 |
| a contact                                   | only the key is known   | "Copy key", with the line below | the 64 characters of the key | "Key copied"        |
| a member of a group who is a contact        | as for that contact     | "Copy ID" (§1 there)        | the contact's ID as in the first row, else the address of the exchange | "ID copied" |
| a member who is not a contact               | always                  | as §1 there: "Key in this group" with its sentence | their key in the group | "Key copied" |
| yourself (profile, New contact, sharing)    | always                  | "Copy ID"                   | the 76 characters of `tox_self_get_address` | "ID copied" |

The line beside "Copy key": **"Their full ID comes when they are online with an up-to-date
Khandaq."** It names no version: the desktop and Android count 0.2.x, the iPhone 1.4.x, and the
contact's platform is not known.

The QR code of a contact and the key check stay on the key: they compare keys, not IDs.

## 3. New contact with exactly 64 hex characters

The ID field of New contact on every client, and the command line of the desktop, holding exactly
64 hex characters after the cleaning an ID gets. The ruler stays as it is (key 64/64, antispam 0/8,
check 0/4), and "Send request" stays off: 64 characters never go as a request. Instead of
"12 characters left", the first of these that holds:

1. **Your own key**: the key of your ID, or your own key in one of your groups:
   "This is your own key."
2. **A contact**: the key of a contact, or the key in a group of a member linked to a contact (§1
   there, `{group id, group key} -> contact key`, confirmed: docs/DESIGN-group-member-proof.md §6):
   "«X» is in your contacts." with the link
   "Open the conversation", which opens it. X is the contact's name as the list shows it.
3. **A member of one of your groups**, not you, found among every member the client knows of:
   - those in the group now (toxcore's peer list);
   - those it keeps on disk: its list of the group's members, our offers (pending or waiting) and
     the private messages of the group;
   - the authors of the messages and files in the group's history. A row nobody confirmed
     (DESIGN-ngc-signed-history-sync.md §13, rule 5) is nobody's here: the key it names is what the
     member who relayed it put there. A key that only such rows name is case 4.

   As §1 there: "«B» in the group «G»" with "Send a contact request", which makes the offer (below).
   While an offer to B waits, the line says instead "The request goes when «B» is back in «G»." with
   no link. B is their name in the group, or the name kept with their newest message that names its
   author, else the label of their key.
4. **Anything else**: "This is a key, not an ID: a Khandaq ID has 76 characters. Ask them for their
   ID, or use Add to contacts on them in a group." with no link.

The key of a group keeps its own row on the desktop's command line ("Join the group" or "Open"),
as §1 there says; in New contact it is case 4.

### An offer to a member who is not online in the group

This replaces step 1 of "A taps Add to contacts" in §1 of the group contract, wherever the offer is
made (the member's sheet or screen, the New contact line):

- B is online in G now: as §1 there. The offer goes and waits as a pending offer, and the place
  says "Request sent: B will be in your contacts once they accept".
- B is not online in G, or toxcore says B is not in G: the offer is kept on disk as a pending offer
  marked **waiting**, `{group id, B's group key, B's group name, nonce, time made, waiting}`, and
  the place says **"The request goes when «B» is back in «G»."** Nothing is sent.
- It goes by itself the first time B is online in G: the client tries the waiting offers of a group
  whenever the group's member list changes and when it joins the group. Once it went it is an
  ordinary pending offer with the time it went, and B's accept or request ends it as §1 there.
- A waiting offer is kept 30 days from when it was made (a pending offer: 30 days from when it
  went), then dropped silently. A new offer to the same member replaces it, as §1 there, and
  leaving G drops it.
- An accept or a request that names the nonce of a waiting offer ends nothing: the offer has not
  gone.
- "Add to contacts" stands on every member who is not a contact, whether they are in the group now
  or are only a name in its history: an offer to one who is not online waits as above.

## 4. Strings

New strings, with the language of each client that has it (the desktop: ru, ar, zh_CN).

| what                                    | en                                                                                                                         | ru                                                                                                                                      | ar                                                                                                                       | zh-CN                                                        |
|-----------------------------------------|----------------------------------------------------------------------------------------------------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------|
| the line beside "Copy key"              | Their full ID comes when they are online with an up-to-date Khandaq.                                                       | Полный ID придёт, когда собеседник будет в сети с обновлённым Khandaq.                                                                   | سيصل المعرّف الكامل عندما يكون متصلًا بإصدار حديث من Khandaq.                                                              | 对方使用最新版 Khandaq 上线后，会发来完整 ID。                   |
| 64 characters: your own key             | This is your own key.                                                                                                      | Это ваш собственный ключ.                                                                                                               | هذا مفتاحك أنت.                                                                                                           | 这是你自己的密钥。                                             |
| 64 characters: a contact (%1 the name)  | «%1» is in your contacts.                                                                                                  | «%1» есть в ваших контактах.                                                                                                            | «%1» ضمن جهات اتصالك.                                                                                                     | 「%1」已在你的联系人中。                                         |
| an offer waits (%1 member, %2 group)    | The request goes when «%1» is back in «%2».                                                                                | Запрос уйдёт, когда «%1» снова появится в группе «%2».                                                                                   | سيُرسل الطلب عندما يعود «%1» إلى المجموعة «%2».                                                                            | 「%1」回到群组「%2」时，请求会自动发出。                            |
| 64 characters: nobody you know          | This is a key, not an ID: a Khandaq ID has 76 characters. Ask them for their ID, or use Add to contacts on them in a group. | Это ключ, а не ID: в ID Khandaq 76 символов. Попросите у собеседника его ID или нажмите на нём в группе «Добавить в контакты».           | هذا مفتاح وليس معرّفًا: معرّف Khandaq من 76 حرفًا. اطلب منه معرّفه، أو استخدم «إضافة إلى جهات الاتصال» عليه في مجموعة.        | 这是密钥，不是 ID：Khandaq ID 有 76 个字符。请向对方要 ID，或在群组中对其使用“添加到联系人”。 |

Strings each client has already and uses as they are: "Copy ID", "ID copied", "Copy key",
"Key copied", "Open the conversation", "«%1» in the group «%2»", "Send a contact request",
"Request sent: %1 will be in your contacts once they accept", "Add to contacts", "Key in this
group" and its sentence. The toast "%1 is offline in this group: ask again when they are back"
goes: the offer waits instead.

## 5. Tests on every client

- the packet: built byte for byte (the vector of §1), read back, each drop of §1 "Receiving";
- sending: once per connection (a TCP to UDP change sends nothing), and to the contacts online
  after a new antispam;
- keeping: the ID kept for the contact who sent it, replaced by a newer one, gone with the contact;
  Copy on the contact puts 76 characters with it and 64 with the line without it;
- New contact with 64 characters: each of the four cases of §3, and the waiting variant of 3;
- the waiting offer: kept when B is offline, sent when B is online in G, kept as pending with the
  time it went, dropped after 30 days and with the group.
