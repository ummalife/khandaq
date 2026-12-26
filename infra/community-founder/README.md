# Khandaq Community founder

A server-side bot that holds the founder key of **Khandaq Community**, the official public NGC
group whose chat id every Khandaq client has compiled in. It founds the group once, keeps the
founder settings in force and lets a few paired admins moderate the group from a 1:1 chat with it.
It never writes a message in the group.

## What it does

- **First start:** creates a public group named *Khandaq Community*, with the nick *Khandaq* in it,
  writes the 64-hex chat id to `group.txt` and prints it on stdout. That chat id goes into the
  clients.
- **Every start, and every 10 minutes:** brings the group back to the founder settings wherever
  they drifted: public, topic lock on, peer limit 250 (or what `/limit` set), the topic from
  `topic.txt`. With the lock on, only the founder and moderators can change the topic; a
  moderator's change is kept in `topic.txt`, so a restart does not undo it.
- **The topic is the group's name, `Khandaq Community`.** The clients show a group's topic as its
  title (an NGC group keeps the name it was created with, so they let the topic rename it), and a
  topic such as rules text would show up as the group's name in builds that do not fix the
  Community's title themselves. Keep `/topic` for that name.
- **Mutes outlast restarts and rejoins.** toxcore keeps mutes in memory only (at most 30 at a
  time), and both a restart of the bot and a kick drop them. The bot keeps the muted members' group
  keys in `muted.txt` and mutes them again when they come back, including mutes that moderators
  set from their own clients.
- **Moderation entries outlast restarts.** A ban, an unban, a purge or a deletion that a manager
  makes in a client goes to the group as entries (`docs/GROUP-MODERATION.md`). The bot takes them
  as a manager's device does and keeps them in `moderation.txt`; it tells a member who joins what
  it holds, answers a member who asks for them, asks the managers at a join of its own, and removes
  a banned member who joins, a moderator too, and a banned key that becomes a member or an observer
  while it is in the group. The keys that toxcore gives as moderators are kept in `moderators.txt`,
  so that a moderator's entry about another moderator who is not online, or about the key of an
  admin, is not taken, after a restart too (`community_keeper.h`, section 10.3 of the contract). A
  start without `moderators.txt` writes it at once from toxcore's own list of moderators, which the
  savedata keeps, so that the moderators made before it are known before they next join. The bot
  takes a peer for a moderator only when that list holds their key: a peer that toxcore gives as a
  moderator otherwise is a member to it (`community_toxcore.h`, rule 54 of the contract).
- **Admins are moderators in the group by themselves.** Over the connection of the 1:1 chat, the
  bot asks each paired admin's client whether a member's key in the group is theirs: a question of
  member proof (`docs/DESIGN-group-member-proof.md`) every 3 s, the newest join first. A yes links
  the admin to that key in `admin-keys.txt`, and the bot makes the key a moderator, at once and
  whenever it joins, unless it is banned here, and takes it off `muted.txt` as `/mod` does; a yes
  about a newer key moves the link to it, and the older key keeps its role. A question still
  waiting when the admin goes offline is asked again at the next connection; a no is kept until the
  bot restarts. An admin taken off `admins.txt` leaves their key the role it has, except a moderator
  that the link gave, which becomes a user when the key is next in the group. The bot answers the
  same question about its own key, at most 30 times a minute to a contact (`community_links.h`,
  section 10.1 of the contract).
- **Admins name moderators from the app.** At each connection of the 1:1 chat the bot gives the
  admin's client its word that it is the founder of the group and they are its admin (packet 162 why
  `06`), again 3 s later while toxcore does not send it; the app checks it by member proof and then
  offers Make moderator and Make member in the group's member menu, while the admin is a moderator
  there. A role that the app asks (why `07`) is set by the bot from its main loop as `/mod` and
  `/unmod` set one, off `muted.txt` too, and answered with why `08`: done, not in the group now, not
  allowed (Make moderator of a key banned here too), the role is theirs already, toxcore refused,
  not an admin, or too many asks, past 10 a minute from a contact. Make member of the key of an
  admin on `admins.txt` is done, as `/unmod` is, and the key is a moderator again at its next join
  (section 10.2 of the contract, rules 50 and 53).
- **Admins ban, unban and purge by command.** `/ban`, `/unban` and `/purge` make an entry of the
  bot's own, held and written to `moderation.txt` at once and sent to the whole group, so that the
  members' apps act on it; `/ban` then removes the member while they are online, a moderator too,
  and the bot removes the key at each join after (rule 55 of the contract). toxcore makes a
  moderator or a muted member a member before it sends the removal: when it cannot send it, the
  bot keeps them as a member and removes them 3 s after, and the reply says so. A muted member stays
  muted after `/unban`, as after `/kick`: the bot keeps their key in `muted.txt` before it removes
  them. Nothing is made while the group is not connected, nor about the bot's own key; `/ban` and
  `/purge` of the key of an admin on `admins.txt` are refused, as the link would make it a moderator
  again. `/ban` takes 16 hex digits or more, or a whole key. `/purge` with a prefix deletes nothing:
  the reply names the key and gives it whole, and only `/purge` with that whole key makes the purge.
  The replies name the key by its 16-hex tag, and by its nick while it is online.
- **Admin channel:** a 1:1 chat. The bot accepts a contact request only when its message is the
  pairing code from `admin-code.txt` (10 characters, Crockford base32: case, surrounding spaces and
  the look-alikes `O`, `I` and `L` do not matter), or when the sender's key is already in
  `admins.txt`. A successful
  pairing adds the key to `admins.txt`. Every other request is dropped without an answer.

| Command | Effect |
| --- | --- |
| `/help` | the list below |
| `/stats` | members online, peer limit, uptime |
| `/peers` | who is online: 16-hex key tag, role as the bot takes it, nick (at most 40 lines) |
| `/mod <prefix>`, `/unmod <prefix>` | make a moderator (not a key banned here), make a moderator a user again |
| `/mute <prefix>`, `/unmute <prefix>` | observer (reads, cannot write), user again |
| `/kick <prefix>` | removes from the group; they can rejoin, and a muted member stays muted |
| `/ban <prefix or key>` | bans: removes them, and every join after; a key banned already says so |
| `/unban <prefix or key>` | lifts a ban; they can join again |
| `/purge <key>` | deletes all that the key wrote in the group, on the apps; a prefix gets the whole key to send |
| `/bans` | the keys banned, newest first: 16-hex key tag, day in UTC, nick while online (at most 40) |
| `/topic <text>` | sets the topic (at most 512 bytes) |
| `/limit <n>` | peer limit, 10 to 1000; nobody online is removed by a lower limit |

`<prefix>` is the start of a member's group key as `/peers` shows it, in either case, of 16 digits
or more for `/mod` and `/ban`; a prefix that matches several members gets "give more digits". For
`/ban`, `/unban` and `/purge` it may also be the start of a key banned here, as `/bans` shows it,
and a whole key of 64 hex digits names one who is not online. Commands are case-insensitive, a
swipe-reply that carries a command works, and anything else gets a one-line error. Every message is acknowledged
(msgV3), and a resent message is acknowledged again but answered once.

## The two changes to toxcore in the founder build

`build.sh` compiles the toxcore the iOS client ships, as `infra/demo-contact` does, so that NGC
moderation, the topic lock and msgV3 behave exactly as between the clients. It applies two patches
to its copy, and stops if one no longer applies exactly, so a toxcore update in the pod gets them
reviewed.

`toxcore-founder-connected.patch`: a founder's group is connected as soon as it is restored from
savedata, the way a group is when it has just been created. Without it a restarted founder waits in
"connecting" for a sync response that only comes back to a peer that invited someone itself; members
who join a founder that came back alone never trigger one. While it waits it sends no pings, so every
member drops it after 58 s, and it gives joiners no topic. Both were seen with the probe before the
patch, and are gone with it.

`toxcore-founder-announce.patch`: the founder renews its group's announce on the DHT every 16 s per
node. A node keeps an announce for 30 s, and toxcore spaces a group's requests by the backoff it uses
for an offline friend, up to once an hour per node, so a founder that had been up for a few hours
could not be found by a join by chat id at all. Only the founder gets it: `build.sh` compiles
`onion_client.c` once more with `-DKHANDAQ_GROUP_ANNOUNCE_INTERVAL=8` for `khandaq-community`
alone, and the probe and the test client keep the clients' timing.

## Clients need toxcore that looks a group up by its chat id

Upstream toxcore walks the DHT toward a random key for every group (`m_create_group_connection`),
so the founder and a joiner announced to, and searched, different nodes: a join by chat id never
found the lone founder (300 s, no connection, on the public DHT). Since `e24bb519` every Khandaq copy
of toxcore searches by the chat id instead (`onion_friend_search_key()` in `onion_client.c`; the
desktop tree, the iOS pod and the Android `patches/apply_khandaq_group_search_key.py`, held by
`scripts/check-group-search-key.py`). The founder builds from the pod copy, so it carries the change
with no patch of its own; a fresh joiner then connects in 5 to 30 s.

A client built without it (0.2.56 and older) cannot find the group by its chat id. The probe is
built from the same tree, so a passing probe says nothing about such clients.

## Files

| File | Purpose |
| --- | --- |
| `khandaq_community.c` | the founder (single-threaded: one loop around `tox_iterate`) |
| `community_common.h` | helpers shared by the bot and its tools |
| `probe.c` | joins as a new member would and checks the group; exit 0 only when every check passes |
| `community_admin_test.c` | local end-to-end test of pairing and every command; also `--mesh`, a private local DHT |
| `community_unit_test.c` | unit tests of the shared helpers, and of `community_toxcore.h` on Tox instances with no network and with the keeper on a mesh of its own on 127.0.0.1 (UDP ports 35100 to 35199, no LAN discovery); `build.sh` runs it |
| `community_toxcore.h` | what the founder reads of toxcore that `tox.h` does not give: toxcore's own list of the moderators of its group, which the savedata keeps, for a start without `moderators.txt` and for the role of a peer, a moderator only while that list holds their key (`docs/GROUP-MODERATION.md` rule 54); review it with the patches when the pod's toxcore changes |
| `community_moderation.h` | the rules of a group's moderation (`docs/GROUP-MODERATION.md`) that the founder keeps, and the question of member proof and its answers (`docs/DESIGN-group-member-proof.md`), with no Tox instance, clock or file |
| `community_moderation_test.c` | every founder family of `tools/groups/group_moderation_vectors.json` and `tools/group-contacts/member_proof_vectors.json` against those rules; `build.sh` runs it |
| `community_keeper.h` | the founder keeping the entries (`docs/GROUP-MODERATION.md` section 10.3): `moderation.txt` and `moderators.txt`, the packets of its group, the state at a join, the asks and answers, a banned peer at its join or at a change of role; all it asks of toxcore, the clocks and the data dir goes through `Keeper_Ops` |
| `community_keeper_test.c` | the keeper on a world of its own that plays toxcore, the clocks and the data dir; `build.sh` runs it |
| `community_links.h` | the founder linking its admins to their keys in its group (`docs/GROUP-MODERATION.md` section 10.1): the questions of member proof to its admins, `admin-keys.txt`, the role moderator a link gives and takes back, and its own answers; all it asks of toxcore, the clock and the data dir goes through `Links_Ops` |
| `community_links_test.c` | the links on a world of its own that plays toxcore, the founder's contacts, the clock and the data dir; `build.sh` runs it |
| `community_live.h` | the file of the members online for the site (`--online-file`): its text, its write whole or not at all, readable by all, and when the founder writes it |
| `community_live_test.c` | that file on folders of its own, with the founder's umask; `build.sh` runs it |
| `toxcore-founder-connected.patch`, `toxcore-founder-announce.patch` | the two changes above |
| `build.sh` | builds the bot, the probe, the test client and the five tests against the pod toxcore (Linux and macOS) |
| `assets/nodes.txt` | bootstrap nodes and TCP relays: a copy of `infra/demo-contact/assets/nodes.txt` |

## State: the `--data` directory

**Never recreate it.** The chat id is derived from the founder key in `khandaq-community.tox`, and
every client has the chat id compiled in: a new state founds a different group that no client knows.

| File | Holds |
| --- | --- |
| `khandaq-community.tox` | the bot's identity and the group, with the founder key |
| `group.txt` | the chat id, 64 hex |
| `toxid.txt` | the bot's Tox ID, which admins add |
| `admin-code.txt` | the pairing code (mode 0600, never logged) |
| `admins.txt` | paired admins, one public key (or Tox ID) per line; `#` starts a comment |
| `limit.txt`, `topic.txt` | the peer limit and the topic the bot keeps in force |
| `muted.txt` | group keys of muted members |
| `moderation.txt` | the group's entries of moderation, one entry of 74 bytes in hex a line, in ascending order |
| `moderators.txt` | the keys that toxcore gave as moderators, one 64-hex key a line, until another role; a start without it writes it from the moderators of the savedata |
| `admin-keys.txt` | an admin's key in the group, a line per admin: the admin's public key, their key in the group, and `link` when the link made that key a moderator (`other` when it did not) |

The bot refuses to start (exit 3) rather than guess when the state does not add up: `group.txt`
names a group the savedata does not hold, the savedata cannot be read, the identity is not that
group's founder, or the chat id differs from `--expect-group`. Whatever runs it should not start it
again after exit 3: starting again could only make things worse. Editing
`limit.txt` or `topic.txt` while the bot is stopped changes the setting at the next start. To pair a
new admin without the code, add their public key to `admins.txt` and restart. Deleting
`admin-code.txt` makes a new code at the next start. A `moderation.txt` that is there and cannot be
read leaves the bot taking and writing no entry until a start that reads it; a line that is not an
entry is ignored. An `admin-keys.txt` that is there and cannot be read is not written until a start
that reads it: the links made meanwhile are kept in memory only, and a line that is not a link is
ignored. A `moderators.txt` that is there and cannot be read is not written either, and until a
start that reads it every key that is not online counts as a moderator for the entries of the
moderators; a line that is not a key is ignored. A `moderators.txt` that is not there is written at
the start from toxcore's own list of moderators in the savedata: the bot's own key and an entry
that gives no key are left out, the key of an admin on the list is kept, and the log says how many
keys it took and how many it left out. Deleting it while the bot is stopped, one that cannot be
read too, writes it again from that list at the next start.

## Running it

```sh
OUT=/tmp/kc infra/community-founder/build.sh
/tmp/kc/khandaq-community --data <dir> --nodes infra/community-founder/assets/nodes.txt
```

The first start in an empty `<dir>` founds the group: it writes `group.txt` and prints the chat id.
From then on `--expect-group <chat id>` makes a state directory that lost its group stop the bot
instead of founding another. The admins add the Tox ID in `toxid.txt` (`--print-id` prints it and
changes nothing); the pairing code is in `admin-code.txt` and nowhere else. The bot binds UDP port
33470 (`--port` for another, and the ten after it are tried too); no inbound rule is needed. It logs
to stderr.

`--online-file <file>` makes the bot write, each minute, how many members are online and when it
counted them, for khandaq.org to show: `{"online":98,"at":1767225600}` and a newline, the count as
`/stats` gives it (the bot left out) and the unix time, nothing else of the group. It writes the
file only once its group has been connected for five minutes, as members come back to it over the
first minutes after a start, and not while the group is not connected, so the file grows old then.
Each write is whole: a new file beside it, mode 0644 whatever the umask, synced, then renamed over
it. A write that fails is logged at most every 10 minutes. Without the flag nothing is written.

## Check it

```sh
/tmp/kc/community-probe --chat-id <chat id> --nodes infra/community-founder/assets/nodes.txt
```

The probe joins with a fresh identity and checks: the group connects; its name; the founder online
with the role founder and the nick Khandaq; public, topic lock on, the peer limit (`--expect-limit`,
default 250); a topic (`--expect-topic` for the exact one); ourselves a plain user; nothing from the
founder; and the founder still there 75 s after joining (`--stay`), which catches a founder that has
stopped pinging. Then it leaves. About 90 s.

On one machine behind NAT, a founder on the public DHT announces its public address, which a probe
on the same machine reaches only if the router loops packets back. For local tests, run everything
on a private DHT:

```sh
T=/tmp/kc-test; mkdir -p $T
/tmp/kc/community-admin-test --mesh $T/mesh.txt --port 34700 &            # six local DHT nodes
/tmp/kc/khandaq-community --data $T/state --nodes $T/mesh.txt --port 34520 2>$T/founder.log &
/tmp/kc/community-probe --group-file $T/state/group.txt --nodes $T/mesh.txt
/tmp/kc/community-admin-test --data $T/state --nodes $T/mesh.txt --founder-log $T/founder.log
```

The mesh has no TCP relays, so members there can take a minute and a half to find each other
(each finds the founder within seconds); the tests wait for that.

The admin test pairs (a near-miss code is dropped, the right one accepted, a request without a code
never), joins with a member and fillers, drives every command with good and bad arguments, checks
the replies, the effects as members see them and the state files, and leaves the group at peer
limit 260 with a test topic, for a restart check. A second admin pairs with the same code and
answers the bot's questions of member proof about its own key, which the bot makes a moderator; the
first admin's `/unmod`, `/mute` and `/unmute` of that key are answered to the first admin alone,
with the second admin's tag and name, never in the group nor in the founder's log, and back in the
group the key is a moderator again and off `muted.txt`. `/mod` by 8 digits is refused, by 16 it
makes the member a moderator, and `moderators.txt` holds the key until `/unmod`.
Each admin gets the founder's word once a connection. The first admin then asks roles as the app
does (packet 162 why `07`): Make moderator and Make member of the member are done, as the admin then
sees; a role theirs already, another group, the role observer, the founder's own key and a key not
in the group get their answers; past 10 in a minute the eleventh is too many; and Make member of the
second admin's key is done, logged with tags only, and the key is a moderator again when it next
joins.
Then the first admin bans the member online by its tag, after a ban by 15 digits is refused: the
entry reaches the group, the member is removed, and `/bans` lists it by its tag and day. A ban
again by the tag is banned already, and a purge by the same tag deletes nothing and gives the whole
key, by which the purge is then made; a prefix of a key online and of the key banned asks for more
digits; `/ban` and `/purge` of the second admin's key are refused, by its tag and name. The member
that comes back gets its ban alone and is removed at its join; after `/unban` by the tag it comes
back and stays. Made a moderator, it leaves the group and is banned by its whole key; back, it gets
its ban alone and is removed at its join, `moderators.txt` no longer holds it, and after `/unban`
it comes back a member and stays.
`--make-identity FILE` and `--preauth FILE` check
a key added to `admins.txt` by hand. `--restart-mute` mutes a member, prints "restart the founder
now" and checks that the member is still muted after the restart, for the founder, for the members
who stayed and for one who joins afterwards; restart the founder with its log appended to the same
`--founder-log`.

## Operating it

- Logs: counts and 8-hex key tags only: never a nick, a message, the topic text or the pairing
  code. Every 10 minutes the members online; every hour the traffic. The replies to the admins give
  16-hex tags.
- Limits: 64 admins, 1 000 muted keys (the oldest is dropped when full), 20 logged dropped contact
  requests an hour. 768 MB of memory covers a full group at the highest limit.
- A mute follows the member's group key, and so does a ban. A member who leaves the group for good
  and joins again gets a new key, and with it no mute and no ban; mute or ban them again.
- The key of an admin on `admins.txt` is a moderator again at its next join, whatever `/unmod`,
  `/mute` or `/unmute` made it meanwhile: the reply to such a command says whose key it is, and only
  taking that admin off `admins.txt` ends it.
- Replies to an admin who went offline before the answer arrived are lost; send the command again.
- A peer that toxcore gives as a moderator while its list of moderators does not hold their key
  is a member to the bot: their entries are not taken, `moderators.txt` does not keep their key,
  `/peers` and the commands give them as a user, and the pass over `muted.txt` mutes them again
  as a user while their key is in it. The log says so by their tag, at most once an hour a key.
- A write of `moderators.txt` that fails goes again at most once a minute, with the keys kept in
  memory meanwhile: the log says so at the first failure, then at most once an hour, and again when
  a write goes.
- The entries that go past the limit of rule 16, for those taken or as they came, are logged in
  the same way: the first line of each, then at most one an hour, which says how many were not
  written since the last; the traffic of the hour still counts each entry.
