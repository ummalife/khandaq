# Khandaq Network Architecture

Khandaq clients connect to the **public Tox DHT**. The apps talk to two Khandaq-operated servers,
both documented and auditable in this repository: a wake-only push relay, and, from the desktop app
only, the website khandaq.org, which tells it of a new release and serves the download when the
person asks for it (see [Desktop update check](#desktop-update-check)).

## Components

```
┌─────────────┐     Tox P2P (E2E)      ┌─────────────┐
│  Client A   │◄──────────────────────►│  Client B   │
└──────┬──────┘                        └──────┬──────┘
       │                                        │
       │ bootstrap / DHT                        │
       ▼                                        ▼
┌──────────────────────────────────────────────────────┐
│  Public Tox DHT bootstrap nodes (nodes.tox.chat)      │
└──────────────────────────────────────────────────────┘

       │ wake, with a preview sealed for the recipient
       ▼
┌──────────────────────┐
│ push.khandaq.org     │  ──► FCM / APNs ──► offline device
└──────────────────────┘
```

## Bootstrap

Both clients bootstrap from the **proven public Tox DHT** — the same nodes the wider Tox
network uses, sourced from `nodes.tox.chat` (see
[Bootstrap list, tiers and the fast set](#bootstrap-list-tiers-and-the-fast-set)). The self-hosted
`bootstrap{1,2,3}.khandaq.org` nodes that earlier builds added have been **retired**: relying on the
public DHT means joining no longer depends on Khandaq's own infrastructure being reachable.

## Bootstrap list, tiers and the fast set

**Where the lists come from.** `config/khandaq_bootstrap_nodes.json` (the registry) holds every node
of the last `nodes.tox.chat` scan with its addresses as IP literals, its ASN and its tier.
`scripts/refresh-bootstrap-registry.py` refreshes it: the scan, hostnames resolved once over
DNS-over-HTTPS (two resolvers; where both answer, only what they agree on), ASNs from whois.cymru.com.
`scripts/sync-all-bootstrap-nodes.py` writes the four lists below from it, and
`scripts/check-bootstrap-nodes.py` (CI) fails when a list is not exactly what the generator writes,
or when the scan is more than 90 days old. Nobody edits a list by hand. Tests:
`python3 scripts/test_bootstrap_nodes.py`.

| Client | List | Generated per node |
|--------|------|--------------------|
| desktop | `khandaq-desktop/res/nodes.json` | its nodes.tox.chat fields, plus `tier`, `asn`, `fast` |
| iOS | `khandaq-ios/local_pod_repo/objcTox/Classes/Public/Manager/nodes.json` | its objcTox fields, plus `tier`, `asn`, `fast` |
| aTox | `khandaq-android/atox/src/main/res/raw/nodes.json` | as the desktop |
| TRIfA | `BootstrapNodeEntryDB.java`: seed rows, `DEFAULTS_VERSION`, `DEFAULT_NODE_INFO`, `FAST_NODES` | a row per address (UDP) or per address and port (TCP) |

**Tiers**, which are also the list order:

1. `ru`: the address block is registered in RU. Domestic traffic, no border filtering on the way.
2. `other`: an ASN that is not large hosting.
3. `hosting`: an ASN in `selection_policy.hosting_asns` of the registry (Hetzner, OVH,
   Akamai/Linode, M247, ...). Russian filtering is reported to stall TCP to these networks after the
   first 15–20 KB, and to block whole hosting ASNs since August 2026.

**What a list holds.**

- Only nodes that answered UDP or TCP at the scan. A node that answered neither stays in the
  registry marked `down` and is in no list.
- Hosts are IP literals, IPv4 and IPv6 of a node in one entry. There are no hostnames.
- `port` is the UDP port. `tcp_ports` are the ports TCP answered on, in the order 443, 3389, 33445,
  then any other; it is empty, and `status_tcp` false, when TCP did not answer. A node with empty
  `tcp_ports` is never a TCP relay.
- Inside a tier: nodes with UDP and TCP first, then TCP only, then UDP only; nodes offering 443
  first; ASNs take turns, so the head of a tier does not sit in one network.
- `tier` and `asn` on every node; `fast` true on the nodes of the fast set.

**The fast set** is the first 8 TCP relays with an IPv4 address, in list order, at most 2 per ASN
(so at least 4 ASNs; the gate requires 3). In nodes.json it is `"fast": true`; in TRIfA it is
`FAST_NODES`, one row per address: `{ip, udp_port, public_key, tcp_ports, tier, asn}`, with
`udp_port` `"0"` when the node did not answer UDP. `DEFAULT_NODE_INFO` gives `{public_key, tier,
asn}` for every seed node, so Android can apply the rules below to the database rows.

**Every platform** builds its bootstrap on the list as follows:

1. Add TCP relays in list order.
2. For a relay that is not connected, pass *n* uses `tcp_ports[n % len(tcp_ports)]`; a node with
   empty `tcp_ports` is skipped as a relay. toxcore keeps one connection per relay key and the first
   address added wins, so a pass adds each relay key once.
3. Add at most 6 new relays per pass, and at most 2 per ASN (`asn`; a node without one, such as a
   user-supplied node, counts as an ASN of its own).
4. Put ±30 % jitter on the timing of every pass.
5. Rest a relay that failed 2 passes for 5 minutes.
6. Send UDP bootstrap to `ru` and `other` nodes first, and to at most 2 `hosting` nodes per pass.
7. Use both IP families for `ru` and `other` nodes: UDP bootstrap to both addresses, and for TCP
   relays alternate the families from pass to pass (rule 2). On a network with IPv6 and no IPv4
   route (IPv6-only with NAT64, as App Review uses), use the IPv6 address of every node, `hosting`
   included: toxcore takes address literals and synthesizes no NAT64 address. This matters most on
   iOS; Android's 464XLAT usually carries IPv4 literals there. Through a proxy (SOCKS5 or HTTP),
   use IPv4 for every node that has it and IPv6 only for a node without IPv4, whatever the network:
   toxcore writes an IPv6 target into an HTTP CONNECT without brackets, and a SOCKS5 proxy reaches
   IPv6 only when it has IPv6 itself.
8. Do no DNS on the tox thread. The shipped lists carry no names; a user-supplied hostname is
   resolved off the tox thread before it reaches toxcore. A lookup that failed is not kept (it is
   tried again at the next pass), and a network change forgets every result.
9. Replace the hard-coded bootstrap bursts (iOS `OCTSubmanagerBootstrapImpl`, Android
   `KHANDAQ_BURST_UDP`/`KHANDAQ_BURST_TCP`, desktop `performKhandaqBootstrapBurst`) with the fast
   set. The fast set gives the first candidates; rules 3 to 6 still apply to it. A list without a
   fast set (an older or user-supplied file) falls back to its first 8 TCP nodes, 2 per ASN.

**Liveness** (added after the review of the first implementation, 28.11.2026). The rules above
must never leave a client that stops trying:

10. "Enough relays" counts only while the node itself is connected. While its own connection status is
    none, connected relays do not stop new ones: every pass still adds 1 or 2 relays, from ASNs that
    none of the connected relays belongs to. A relay can complete its handshake and then freeze, and
    toxcore reconnects it to the same address, so "connected" alone proves nothing. On iOS the node
    counts as not connected here and in rule 11 for 15 s after a return to the screen after more
    than 30 s away (rule 67).
11. A pass never ends with no TCP candidate while nothing is connected. When every relay is resting,
    take the 1 or 2 whose rest ends first (the ASN cap still holds).
12. Judge a relay failed no sooner than 15 s after it was added. toxcore gives a relay that never
    connected 10 s (`TCP_CONNECTION_TIMEOUT`, in whole seconds, checked on a later iteration) and
    silently drops an add for a relay key it still holds, so a relay re-added inside that window is
    neither a new attempt nor a failure.
13. A network change and the user's "Reconnect" start over at full speed whenever the node is not
    connected: clear the rests and the failure counts, reset the pass count and the backoff. The app
    coming to the foreground and a push wake, while the node is not connected, reset the backoff and
    run a pass at once, but clear the rests, the failure counts and the pass count at most once per
    5 minutes: wakes come every 15 to 25 s while a message waits, and clearing on each one would keep
    every pass on the head of the list, since rests are what moves a pass past it.
14. The restricted-network clock (3 minutes with a network but no relay and no DHT) restarts only
    when the node itself connects, not when a relay does. The restricted-network mode (its hint and
    its slower passes) stays off while a proxy is set: a dead proxy is not a restricted network, and
    the hint would send the person looking for the wrong cause.

Relays added under rule 10 while 3 or more relays are connected count no failures: toxcore keeps at
most 3 onion relays and closes a connected relay that carries no friend (`kill_nonused_tcp`), so such
a relay can be closed although it works. Since such relays never rest, these passes take them in
turn: each starts after the last relay the previous such pass took this way, wrapping around the
list, so one blocked pair cannot hold every pass while the slots stay frozen. A relay taken under
rule 11 that ends without connecting rests again from that moment, whatever the connected count:
a new rest is what hands the fallback to the next pair. After a network
change, handshakes begun on the old network no longer count against the per-pass budget (they
still are not re-added, rule 12).

**Known limit of wave 1.** When the 3 onion slots are held by relays that completed their handshake
and then froze, toxcore closes every new relay as soon as it connects; the node gets out only when a
frozen relay is between reconnects, the network changes or the app restarts. Wave 2 adds the native
call that drops such relays and frees their onion slots, on every platform: rules 15 to 20 (C2).

Android seeds its tables only when they are empty, so an existing install keeps the list it was
first seeded with. `DEFAULTS_VERSION` rises whenever the generator changes a seed row: an install
that stored a different version re-seeds both default tables, and leaves the custom bootstrap
settings (`PREF_KEY_CUSTOM_BOOTSTRAP_*`) as they are.

**Refreshing**, at least every 90 days (the gate fails after that): run
`python3 scripts/refresh-bootstrap-registry.py` (it reaches nodes.tox.chat, cloudflare-dns.com,
dns.google and whois.cymru.com), review the node set it prints, then run
`python3 scripts/sync-all-bootstrap-nodes.py`, `python3 scripts/check-bootstrap-nodes.py` and the
tests.

## Offline pass backoff

Added 01.12.2026 (task 10, power P8). **Only iOS does this today**: `BootstrapPassBackoff` in
`khandaq-ios/Antidote/ReconnectBackoffCoordinator.swift`, which `OCTSubmanagerBootstrapImpl` asks through
`passPace` before every pass. Android and the desktop still run their passes on their own timers; bringing
the rule to them is a separate task, decided on the iOS power measurements.

41. While the node's own connection status is none, every bootstrap pass, whatever asks for it (the core
    loop, an offline timer, a watchdog, a reconnect retry), first asks one backoff of the profile. Online
    the passes go as before.
42. The first pass of an outage runs at once. The gaps after it are 3, 6 and 12 s (doubling), then 30 s,
    then 60 s, the cap, for as long as the outage lasts.
43. Every gap gets its own ±30 % jitter (rule 4).
44. With no usable network, as the system reports it, there is no pass at all.
45. The backoff starts over, so that the next pass runs at once and the gaps count from 3 s again, when the
    network comes back or changes, on the user's "Reconnect", when the app comes to the foreground, on a
    push wake or a background fetch, and when the node connects or drops. Starting over resets the backoff
    only; the rests and failure counts are cleared as rule 13 says.
46. A pass the backoff holds back is no pass: it adds, rests and judges no relay (rules 5 and 12) and drops
    none (rule 16). The restricted-network mode (rule 14) paces only the passes the backoff lets through,
    and a pass it holds back does not count as a gap of the backoff.

## A proxy that cannot be used

Added 14.12.2026 (NET-02; the lead's decision D8 of the wake task). One rule for the three clients. A person
who switches their own proxy on does so to hide the device's address: a proxy whose settings cannot carry a
connection must never turn into a direct connection, for Tox or for anything else the app sends.

47. The own proxy is **unusable** when its switch is on (the desktop: a Proxy type other than none; Android
    and iOS: Connect through your own proxy) and its settings, as stored when the core starts, give no proxy:
    - the address is empty, longer than toxcore takes (255 bytes), the unspecified address (`0.0.0.0`, `::`)
      or a multicast address; on the phones also anything but an IP literal, the only form they take
      (a name would be looked up on the device, past the proxy; the desktop passes a name to toxcore);
    - the port is not a whole number from 1 to 65535 (empty, 0, letters).

    A proxy that is usable but does not answer is no part of this rule: toxcore then talks to the proxy
    and nothing else, and the node stays offline by itself (rule 14 keeps the restricted-network hint off).
48. With an unusable proxy the network is **held**: the core is made, so contacts, history and settings
    stay readable and what is written waits as for someone offline, but not a packet leaves for Tox. UDP,
    LAN discovery and hole punching are off, no TCP connection is opened, no bootstrap pass runs (neither
    the passes of rules 1 to 14 and 41 to 46 nor the offline re-bootstrap), and toxcore's loop does not
    run. Never a direct connection, and never another proxy in its place (Android: not Orbot).
49. Nothing else goes out either while it holds: no wake and no push registration ([WAKE.md](WAKE.md) 5.6),
    no update check, no node list from mirrors (rule 32), nothing of the app over HTTP.
50. The refusal is visible where the proxy is set: under its fields in Settings > Network, the words the
    fields give when such a value is typed (the address, or the port, that cannot work), shown as soon as
    the screen opens; the node's state says offline, with no new words of its own.
51. The log says it once per start of the core, with the type and the field at fault, never the address or
    the port: `network held: the SOCKS5 proxy cannot be used (address)`.
52. It ends as any change of the proxy does: the person corrects the field or switches the proxy off, and
    the network starts again with what is then stored (the restart of the network the client asks for
    after a change of the proxy).

A group left while the network holds stays with toxcore, which lets go of a group only in its loop: the
client keeps the leave (the chat id of the group) and finishes it at the first start whose network runs, so
that the save does not bring the group back.

Where the clients stand (14 December 2026): **iOS** holds the network since 14.12.2026 (`OwnProxy.unusable`, which
also refuses the unspecified and multicast addresses as Android does; `OCTManagerConfiguration.networkHeld`, under
which `OCTTox` runs no loop and `iterateOnce` nothing, and `OCTSubmanagerBootstrapImpl` makes no pass; the refusal
under the fields of Settings > Network; `network_held` in the connection log); it went direct before.
A group left while it holds keeps its chat id among the leaves that wait (`OCTSubmanagerGroupsImpl`,
`kqpendingleaves` of the profile), through a flush and a start that is held too, and the first start whose network
runs leaves it (`GroupPendingLeaveTests`); before, iOS saved the leave with the group still in it and forgot it,
so that start brought the group back. The update check goes through the proxy, the name looked up by the
proxy (`UpdateFetch.Route`, `URLSessionConfiguration.connectionProxyDictionary`), and not at all while the
network holds; it went direct before. **The desktop** holds since 14 December 2026: `ToxOptions::proxyFault`
is rule 47 for toxcore, for every request of the app (`UpdateNetwork::route`: the wakes, the map, the update
check and its download) and for `-P` on the command line, which refuses to start with such a proxy (a port
out of range was said and taken). Held, `ToxOptions::makeToxOptions` gives toxcore no proxy, no UDP, no LAN
discovery and no hole punching, and the core (`Core::networkHeldFor`) runs neither its loop nor a pass nor
a look at the routes of the system, which opens a socket toward the nodes (`process`, `iterateTox`,
`bootstrapDht`, `lookAtSystemNetwork`), whoever asks: Reconnect, a wake, a change of network. Settings >
Network says the refusal under the proxy's fields as it is typed and as the page opens, in the phones' words
("Enter the address of the proxy first: an IP address, such as 127.0.0.1.", "Enter a port from 1 to
65535."); the state of the node is Connecting without Reconnect, and the line under it says the same
words, or "Network settings take effect the next time you log in." once the fields are right (main,
14.12.2026: no new words). "Copy diagnostics" says `proxy=socks5 held=address`. Before, the switch stored the
type at once, and a restart before the address was typed went direct, UDP as set. **Android** holds since 14 December
2026: `SocksProxy.fault` is rule 47 on the phone (an IP literal a proxy can be at, a port from 1 to 65535); with
it, Orbot is neither waited for nor used (`SocksProxy.load`, at the start of every process, before anything can
ask, and again as Tox starts); both places that start Tox go through
`NetworkHold.begin`, which gives create_tox no proxy, no UDP and no local network (hole punching follows UDP
there); every tox_iterate goes through `TrifaToxService.tox_iterate_unless_held` and no `bootstrap_pass` runs;
the push registration, the wakes and the node list of Maintenance send nothing (`KhandaqPushCapability.relayHeld`).
Settings > Network says under the address or the port the words they give when such a value is typed, from the
moment the screen opens; the network screen shows the row Proxy, "Your own SOCKS5 proxy", "Not usable", the same
words under the state in place of its meaning, and no Connect again, as the desktop; "Copy diagnostics" says
`proxy=own held=address`. Before, `SocksProxy.own()` gave no proxy for such settings, which the settings refuse
to take but an older build or a restore could leave, and Tox started through Orbot when its switch was on, else
direct, as the wakes and the registration went.

## Bootstrap nodes of one's own

Added 22.12.2026 (task 45, NET-08). The phones take the bootstrap nodes a person gives in Settings > Network, as the
desktop takes its file. `tools/own-nodes/build_own_nodes_vectors.py` is the reference of rules 53 to 58 and 61 and
writes `tools/own-nodes/own_nodes_vectors.json`, which the tests of the phones read (`--check` in design/check.sh).
Android: `OwnBootstrapNodes` (the rules the vectors hold), `OwnBootstrapNodesStore` (the list and Only my nodes),
`OwnBootstrapPass` (what a pass takes, the states, what the log says), `AirOwnNodesActivity` and `AirOwnNodeActivity`
(the screen and a node's page), `jni-c-toxcore/own_nodes_save.h` (the save, rule 55).

53. **A node** is four fields, and the list holds 8 nodes at most:
    - The address: an IPv4 address, an IPv6 address (in square brackets or not), or a name; spaces, tabs and line
      ends around it are dropped. An IPv4 address is four numbers from 0 to 255 without a leading zero. An IPv6
      address is kept in its short form (RFC 5952), with no IPv4 address written inside it and no zone. A name is
      labels of 1 to 63 Latin letters, digits and hyphens, none starting or ending with a hyphen and the last not
      all digits, 253 characters at most; a dot at the end is dropped, and it is kept in lower case. Not taken: the
      unspecified addresses (`0.0.0.0`, `::`), multicast, `255.255.255.255`, `::/96` but `::1`, `::ffff:0:0/96`
      (the platforms write those two differently), a scheme, a path, a space inside. Loopback and private addresses
      are taken: a node on the person's own network or device, or the walk of the tests. While the own proxy is on
      a name is refused, for rule 47's reason: it would be looked up past the proxy.
    - The port, for UDP: a whole number from 1 to 65535, in 5 digits at most.
    - The public key: 64 hexadecimal digits; spaces, line ends, colons and hyphens typed or pasted among them are
      dropped (Khandaq shows an ID in groups of four), and it is kept in upper case.
    - The TCP port: empty or a port as above. Empty, or the same as the port, means the port: tox-bootstrapd's
      default configuration has its relay on 33445 too.

    `address:port` or `[IPv6]:port` typed as the address while the port is empty fills both. The words of a
    refusal stand under each field at fault. Two nodes with the same address, port and key are one: the second is
    refused, whatever its TCP port, and so is a ninth node.
54. **Before the built-in nodes, or instead of them.** The person's nodes come first in every pass, before the fast
    set and the tiers (the tier `custom` of Android's `BootstrapPlanner`, `own` of iOS's `OCTBootstrapPlanner`),
    and the built-in list follows as before. **Only my nodes**, off by default and shown only while the list holds a
    node, leaves the built-in list out: no node of it reaches toxcore, for UDP or as a relay, in any pass (a full
    one, the restricted mode's, a group join's, a wake's, the fallback of rule 9), and the save's nodes of the last
    run are not loaded (rule 55). Turned on, it leaves the built-in list out of the next pass; toxcore keeps what it
    was given until the next start, from which it holds whole: Android's line says so, and iOS asks the question of
    Use UDP and starts the network again at once, its line saying no time. A node added or changed is used from the
    next pass. Deleting the last node asks first and turns Only my nodes off. Restore default network settings turns
    Only my nodes off and keeps the list.
55. **The save.** toxcore keeps in the save the DHT nodes (section 2), the TCP relays (section 10, 8 at most) and the
    onion path nodes (section 11) of the last run, and goes to them as its loop starts, before any pass: under Only
    my nodes those may be built-in nodes. While Only my nodes is on, the client hands toxcore the save without
    these three sections (Android in `create_tox`, once the save is decrypted; iOS before `tox_new`); every other
    section stays as it is, a group's with the peers it saved too. A save that is not as toxcore writes it (its
    cookies, a section longer than what is left, bytes after the last section) goes to toxcore as it is: dropping
    bytes of a save that cannot be read could lose the identity. The next save holds what this run learned through
    the person's nodes.
56. **What a pass takes of a node.** `tox_bootstrap` always, as the built-in nodes get it: it gives the onion its
    first nodes, which a client without UDP reaches through a relay, and toxcore sends UDP itself only while UDP is
    in effect (Use UDP on, and neither a proxy nor Tor, NET-03). A relay (`tox_add_tcp_relay`) on its TCP port,
    unless Direct connections only (Android) holds relays back, which it does only while UDP is in effect. Not used
    at all: an IPv6 address while Use IPv6 is off, and a name through the own proxy (one stored before the proxy
    went on). With Use IPv6 off a name gives its IPv4 addresses alone, and through a proxy every address goes by
    rule 7.
57. **A name** is looked up when a pass needs it, never when it is typed and never on toxcore's thread: what was
    found is used for 30 minutes and forgotten on a change of network, a pass never waits, and a later pass takes
    what was found (rule 8; Android `BootstrapHostResolver`, iOS `OCTBootstrapResolveHost` on its queue). Without a
    proxy the system's resolver looks it up; through Tor, Tor does (Android, `TorHelper.TorResolve`); through the
    own proxy nothing does.
58. **What the person sees.** The row Bootstrap nodes of Settings > Network says Built-in, "Yours, then built-in"
    or "Yours only". Under each node its state:
    - Connected: its relay is connected in toxcore's relay report.
    - Connecting: not judged yet, as fewer than 2 passes in a row took its relay without its connecting, or its
      name is being looked up.
    - Does not answer: 2 passes in a row took its relay and it did not connect, UDP not in effect.
    - Used for UDP: UDP is in effect and its relay did not connect, or it takes no relay; toxcore says nothing
      of whether a UDP node answers.
    - Name not found: the last lookup of its name found nothing.
    - "Not used: IPv6 is off." and "Not used: a name does not go through your own proxy." (rule 56).

    With Only my nodes on, while our node is offline and every node says Does not answer, Name not found or Not used,
    the row and the network screen say under them "None of your nodes answers, and Khandaq uses only them. Check
    the nodes or turn off Only my nodes.". That is no hold (rule 48): the passes go on by rules 41 to 46.
59. **Kept on the device alone.** The log never names a node of the person's: a pass says `custom:<port>`, and Copy
    diagnostics `own_nodes=<count> only_mine=<on|off>`. The list is a setting of the device: in no profile backup
    ([PROFILE-BACKUP.md](PROFILE-BACKUP.md) section 5) and in no backup of the system (Android
    `allowBackup="false"`; iOS a file in Application Support excluded from backup, as the memory of rule 27).
    Erase everything removes it: the address of one's own server can tell who one is.
60. **The desktop** keeps its own way: `bootstrapNodes.json` in its settings folder, in the format of
    nodes.tox.chat, replaces the built-in list whenever it exists. It is Only my nodes by its nature, without rule
    55: the save's nodes are loaded as before. `bootstrapNodes.example.json` beside it holds the built-in list.
    Settings has no row for it (docs/PARITY-settings.md NET-08).
61. **Android's old keys.** Debug builds kept one UDP node and one relay in `custom_bootstrap_udp_ip`,
    `custom_bootstrap_udp_port`, `custom_bootstrap_udp_keyhex` and `custom_bootstrap_tcp_ip`,
    `custom_bootstrap_tcp_port`, `custom_bootstrap_tcp_keyhex`. Every start that finds them moves them into the
    list and removes them: one node when both have the same address and key (the UDP port its port, the relay's its
    TCP port), else a node for each; a part that is no node by rule 53 is dropped, and a full list takes nothing
    more. Every start and not once, as the kits of the walks write them before a start.

## What the Android library reads of toxcore

Added 24.12.2026 (task 48). toxcore gives a text, a list and the save in two calls, its size and then its copy into a
buffer of that size, each under its lock but not under one (rule 20): between the two, `tox_iterate` on the tox
thread or a call of another thread may make it longer, and the copy then writes past the buffer. `jni-c-toxcore.c`
read 17 such pairs: 11 texts into arrays on the stack sized at run time by the first call, 4 lists and the save in
two places into buffers on the heap. `jni-c-toxcore/tox_reads.h` reads them now. `jni-c-toxcore/test/tox_reads_test.c`
runs each of the 17 places as the library has it on a stand-in toxcore whose state changes between two calls, under
AddressSanitizer (`design/check.sh`); `ToxReadsSourceTest` holds where they are read, and that no array of the library
is sized at run time by what toxcore said.

62. **A text** (the name and the status of ourselves and of a friend; the name of a conference peer, online or
    offline, and a conference's title; our name in a group, a group peer's name, a group's name and its topic) is read
    into room for the most toxcore keeps of it: `TOX_MAX_NAME_LENGTH` (128) for a name, a title and a name in a group,
    `TOX_MAX_STATUS_MESSAGE_LENGTH` (1007), `TOX_GROUP_MAX_GROUP_NAME_LENGTH` (48) and `TOX_GROUP_MAX_TOPIC_LENGTH`
    (512), which toxcore holds every text to as it sets one, takes one from a peer and loads one. It is taken at its
    size when the size was the same before and after the copy; else it is read again, 3 reads at most, and then not
    read, with a line in the log. A size past the room, which toxcore never gives, is not copied, with a line in the
    log. Java gets what it got before when toxcore fails a size or a copy (`null`, or `"-1"` where a failed copy gave
    it), and `null` when the size fails after the copy or the text is not read. A text that changes and changes back
    to its size between the two sizes can come back cut, or with bytes of the other, never past its room.
63. **A list** (the friends, the conferences, the groups, the peers a group confirmed) **and the save** (of the
    profile, `update_savedata_file`, and its export, `export_savedata_file_unsecure`) are read by five calls that the
    Android build adds to toxcore (`patches/apply_khandaq_bounded_reads.py`, in each ABI after the patch of the DHT
    save): each counts the list, or sizes the save, and writes it under one lock, only into room for all of it, and
    returns how much there is. The library asks with no room first, then with room for that much; when it grew in
    between, nothing was written, and it asks again with room for what there is now, 3 reads with room at most, and
    then fails, with a line in the log, as toxcore's own failure fails it. A save is never written empty (the export
    emptied its file), and its plaintext is wiped whole, all that was allocated for it, also when it got shorter. The
    conferences are asked for only on the tox thread, and are read so all the same: no array of the library is sized
    at run time by what toxcore said. Every copy of toxcore carries the five calls as the Android script writes them:
    the desktop's `tox.c` and `tox.h`, both of its amalgamations, and the iOS `tox.m` and `tox.h`, the same bytes as
    the desktop's (`scripts/check-bounded-reads.py`). Only the Android library calls them so far: the desktop reads
    each pair under `coreLoopLock`, which its `tox_iterate` runs under, so nothing changes between the two calls.

```c
size_t tox_khandaq_get_savedata_bounded(const Tox *tox, uint8_t *savedata, size_t capacity);
size_t tox_khandaq_self_get_friend_list_bounded(const Tox *tox, uint32_t *friend_list, size_t capacity);
size_t tox_khandaq_conference_get_chatlist_bounded(const Tox *tox, uint32_t *chatlist, size_t capacity);
uint32_t tox_khandaq_group_get_peerlist_bounded(const Tox *tox, uint32_t group_number, uint32_t *peerlist,
        uint32_t capacity, Tox_Err_Group_Peer_Query *error);
uint32_t tox_khandaq_group_get_grouplist_bounded(const Tox *tox, uint32_t *grouplist, uint32_t capacity);
```

## When the Android library lets toxcore go

Added 24.12.2026 (task 48). `tox_kill` freed the tox instance, its ToxAV and the coders of the audio and video of
groups while a call of another thread could still be in one of them, or had read the pointer to it before the kill and
used it after: a use after free. And 37 calls of the library used the instance without checking that there was one.
`jni-c-toxcore/tox_use.h` holds them now. `jni-c-toxcore/test/tox_use_test.c` builds the whole library on a stand-in
toxcore whose instances are only marked freed, runs `tox_kill` against calls of other threads, and each of the 144
functions that take an instance once it has gone, each case in a process of its own (`design/check.sh`);
`ToxUseSourceTest` holds that they take it through `tox_use.h` alone.

64. **A call takes the instance once**: it reads the pointer, and with nothing there it returns at once, counting
    nothing; else it counts itself among the calls under way and reads the pointer again, and uses it only when it is
    still the same, checked before it uses it. With no instance it returns what it returns when toxcore fails it (each
    value in `test/tox_use_wrappers.txt`), and toxcore is not called. `tox_kill`, once the threads of ToxAV and of the
    audio of groups have ended, takes the four pointers away, so that no call takes them from then on, and waits 2 s at
    most for the calls that took them to end, which calls that keep coming do not hold up, as they count nothing; only
    then does it free the coders, the ToxAV, the instance and the lock of the audio of groups. Every atomic of it is
    sequentially consistent: the count and the second read, as the exchange and the wait, are each a write followed by
    a read of another variable, which a weaker order lets pass each other. The flag that `tox_kill` clears first and
    the calls of ToxAV check (`global_toxav_valid`) is read and written by such atomics too: a plain bool, it was a
    data race. When a call is still under way after 2 s nothing is freed, and the log says how many were
    (`tox_kill:ERROR:`): toxcore's memory is lost rather than used once freed. One count serves every session, so while
    such a call goes on each later stop keeps its instance too. The key of the save is forgotten either way. A start
    gives the calls its instance only once toxcore made it, its ToxAV once that was made, and the coders together.
    A pass of the tox thread (`ToxThreadTasks`, rule 20) never runs in the session after its own: asked for once its
    session has ended, until the next one starts, it is dropped with a line in the log, and so is one that the tox
    thread left queued when a Throwable ended its loop, at the next start. A drop leaves nothing behind. A bootstrap
    pass is made again by the start of the next session (`bootstrap_me(true)`), the look at our own nodes by the screen
    that asked for it, the forget of the stalls by the first drop of the next session (`TcpRelayStalls`). The end of
    the check of a whole group file, dropped, still ends that check, by its number and never one begun after it, so
    that the file can be checked again. The texts held back as the notice of a large file (docs/LARGE-FILES.md section
    3) are given back by the tox thread itself right before its close, once each, while toxcore still has their group
    and their sender; their 10 s then do nothing.

## Return to the network after the background (iOS, Android)

Added 25.12.2026. iOS suspends the app soon after it leaves the screen (once its background task ends, rule 68),
and the device sleeps: no Tox runs, and contacts see us offline once toxcore's 32 s go by without a word
(`FRIEND_CONNECTION_TIMEOUT`). Android keeps toxcore running in its service, and the desktop while the computer is
awake. What iOS does is come back to the network fast once the app is in front again.

Android, added 26.12.2026. Its service holds a wake lock only for a start by itself, a file transfer and a wake by a
push or an alarm, so while the device sleeps otherwise, the loop of toxcore stands, and it goes on when the device
wakes. That is an assumption from the code, not measured on a phone; rule 66 records how often and how long. In the
battery saving of its debug builds (a release reads it off) the loop also sleeps 5 to 120 minutes on purpose, with no
`tox_iterate`, and after each sleep it stays online at least 3 minutes before the next. Its Java does the Android
part of rules 66, 67, 69 and 70, and its native library gives its toxcore a clock that counts the sleep (rule 65)
and the drop of quiet links (rule 70).

65. **toxcore's clock counts the sleep.** objcTox gives toxcore its time (`Tox_System`'s `mono_time_callback`, set by
    `OCTTox` from `OCTToxCoreTimeMs`): `CLOCK_MONOTONIC`, which goes on while the device sleeps. By itself toxcore
    reads the Mach `SYSTEM_CLOCK` on Apple, which stops while the device sleeps: after a sleep it took its friends,
    relays, DHT nodes and onion paths for as fresh as before it, so it showed a contact online for up to 33 s after
    the wake although the contact had dropped us long before, and turned away the contact's new handshakes until then;
    a relay whose socket had died waited up to 40 s for its next ping. Now the first `tox_iterate` after a wake drops
    each link that went quiet for longer than toxcore gives it, so a contact's new handshake is taken from the first
    moment, and pings each relay whose ping came due in the sleep (every relay after 30 s), so a dead one goes about
    10 s later. A sleep shorter than toxcore's timeouts drops nothing, and what waited in the socket through the sleep
    counts as heard at the wake: an alive packet of a contact that waited there held a link the contact had dropped up
    for 32 s more, until rule 70. The bootstrap planner's handshakes and rests (rule 12) run on the same clock. ToxAV
    keeps a clock of its own, toxcore's default. **Android**'s toxcore read `CLOCK_MONOTONIC` by itself, which stops
    while a Linux device sleeps, with the same effect. Now its JNI gives it `CLOCK_BOOTTIME`, the clock of
    `SystemClock.elapsedRealtime`, which goes on while the device sleeps (`Tox_System`'s `mono_time_callback`, set by
    `create_tox` before each of its `tox_new`, `jni-c-toxcore/boot_clock.h`). A kernel without it gives
    `CLOCK_MONOTONIC`, as toxcore read by itself; a kernel has it or not for as long as it runs, so a running toxcore
    never changes its clock, and in a debug build `create_tox` logs which (`toxcore clock counts the sleep=1`). Its
    bootstrap planner ran on `elapsedRealtime` already, and its ToxAV keeps toxcore's default clock. The grace of the
    rows of history queued to a member just before it went (`NgcHistoryServeLedger`, 90 s) stays on the time the
    device was awake (`SystemClock.uptimeMillis`): a row queued right before a sleep had no time to go, and toxcore
    now times the member out at the wake. The desktop is unchanged (C11 for the desktop's wake).
    **Tests:** `OCTToxSleepClockTests` (a phone and its friend on 127.0.0.1, on clocks of the test); Android:
    `boot_clock_test.c` (`run_boot_clock_test.sh`), `ToxClockWiringTest`.
66. **A return to the screen is recorded.** How fast the app comes back is seen only on the phones it runs on, so the
    app records each return to the screen on the device, and Copy diagnostics ends with the last of them, for a user to
    send if support asks. Each time the app comes to the screen, the first time of a run too, `ReturnMeter` notes
    whether the process is new (`start=cold`: iOS ended the app in the background, or started it there), how long the
    app was away and how much of that the device slept (from a clock that counts the sleep and one that does not, both
    kept as the app left; after the device started again, the wall clock's time away, and the sleep is not known), and
    toxcore's status of our node as the app came. objcTox's `OCTToxReturnWatch`, which `OCTTox` tells from its
    callbacks, adds the milliseconds after the return at which toxcore first said our node was offline; said it was
    online, once it was offline at the return or went offline since; first dropped and first brought up the link of a
    friend; had the first packet of a friend (a message, a receipt or a lossless packet, keepalives among them); and how
    often it failed to read its UDP socket (the error `receivepacket` logs), with the error of the first. A return is
    watched for 3 minutes, or until the app leaves the screen again. The last 20 are kept in the app's settings on the
    device. Copy diagnostics ends with `--- returns, the last N ---` and a line each: `return ago= start=warm|cold away=
    slept= status=udp|tcp|none offline_ms= online_ms= friend_drop_ms= friend_up_ms= friend_packet_ms= udp_read_errors=`
    and, after an error, `udp_read_errno=`, then `watched=`; `-` where there is nothing. Durations, flags and counts
    only: no key, name or address, and how long ago, not when. The desktop keeps its link in the background and records
    no returns. **Android** records the pauses of its loop instead. Each time the loop comes back from more than 30 s
    between the end of a `tox_iterate` and the start of the next (on `SystemClock.elapsedRealtime`, which goes on while
    the device sleeps; the first `tox_iterate` of a session ends none), `LoopPause` notes how long the pause was, how
    much of it the device slept (`SystemClock.uptimeMillis` stops then), whether it was the sleep of battery saving,
    toxcore's status of our node as the loop came back, and how many links rule 70 dropped. `PauseMeter` adds, from
    toxcore's callbacks, the milliseconds after it at which toxcore first said our node was offline; said it was online,
    once it was offline then or went offline since; first said the link of a friend was down; and first said one was
    up. A pause is watched for 3 minutes, or until the next. The last 20 are kept in memory for the run of the app,
    and the network log has a line `loop_pause` for each. Copy diagnostics ends with `--- pauses, the last N ---` and a
    line each: `pause ago= kind=loop|battery away= slept= status=udp|tcp|none dropped= offline_ms= online_ms=
    friend_drop_ms= friend_up_ms= watched=`; `-` where there is nothing, and `dropped=-` while its library has no drop
    (rule 70).
    **Tests:** `OCTToxReturnWatchTests`, `ReturnMeterTests`, `NetworkDiagnosticsReportTests`; Android: `LoopPauseTest`,
    `PauseMeterTest`, `NetworkDiagnosticsReportTest`.
67. **The relays are checked at a return to the screen.** Back on the screen after more than 30 s, our node online or
    not, the relays toxcore lists connected may have died with their connections while the app was suspended or the
    device slept, and toxcore's word that our node is online is as old as the time away: 3 such relays let no pass add
    one (rule 10), and the app waited on them until toxcore found them dead. Now, before the pass of the return,
    toxcore forgets the stalls of the relays and pings each connected one at its next `tox_iterate` (rule 19; the
    stalls the pause brought count no more, whether the device was awake or asleep), and for 15 s on toxcore's clock a
    pass plans as offline whatever our node's status (rules 10 and 11): 3 connected relays let it add up to 2, of ASNs
    none of them is in, in turn, while toxcore takes a connected one that does not answer within 10 s for dead. Then
    online counts again. No pass drops by it: online, friends ride on those relays. Offline the passes start over as
    before (rule 13); online the pass of the return runs at once, as before. A shorter time away, or one not known,
    checks nothing. The desktop keeps its link in the background and is unchanged. **Android**, back from a pause of
    its loop of more than 30 s (rule 66), has toxcore forget the stalls of the relays and ping each connected one right
    before the first `tox_iterate` after it, and again right after that `tox_iterate` (rule 19). A return to the
    screen also has the passes plan as offline for 15 s, from before the pass of the return
    (`BootstrapPlanner.doubtConnectedRelays`): the return of battery saving with the screen on (debug builds), and, in
    every build, a pause of the loop of more than 30 s that ends with the screen on, or whose end the screen follows
    within 10 s, as Android may run the loop before it tells the app that the screen came on (`ScreenReturn`, a line
    `screen_return` in the network log; added 27.12.2026). Such a pause has the pass of the return go at once while
    toxcore says our node is online; offline, the passes go as before (rules 13 and 41). A pause the device slept
    through with the screen off adds no relay, as each would cost a TCP handshake at every wake while nobody looks.
    **Tests:** `BootstrapPlannerTests`, `BootstrapStalledRelaysTests`, `AirNetworkTests`; Android: `LoopPauseTest`,
    `BootstrapPlannerTest`, `ScreenReturnTest`, `LoopPauseWiringTest`.
68. **Each departure keeps a background task of its own.** Leaving the screen, the app begins a background task, and
    iOS lets it run until the task ends, then suspends it. The app kept one task: each departure began it and ended it
    25 s later, whichever task ran then. Away, back and away again within 25 s, the first departure's 25 s ended the
    task of the second seconds after the app left, and iOS suspended it then; and the end came at 25 s whatever time
    iOS gave. Now each departure begins a task of its own before the task of an earlier one ends, and only that
    task ends: on the return, when iOS says its time is up, or 3 s before the time iOS gives runs out, as
    `backgroundTimeRemaining` stands 25 s after the departure. When iOS then names no time a task gets (more than
    180 s, as in front), the task ends at 25 s, as before. Android and the desktop keep their link in the background
    and are unchanged.
    **Tests:** `BackgroundStayTests`.
69. **The status after a return says connecting until somebody is heard from.** Back on the screen after more than
    30 s, toxcore's word that our node and a friend are online is as old as the time away: a link that died while the
    app was suspended or the device slept counts until toxcore finds it dead, after its 32 s for a quiet link, and what
    waited in the sockets through the time away counts as heard at the wake (rule 65). Now, right after the friends'
    links are read again from toxcore, `OCTTox` watches the friends: a packet of a friend counts once the first
    `tox_iterate` to begin after the watch has ended (a message, a read receipt or a lossless packet, keepalives among
    them, or for 32 s on toxcore's clock the alive packet that the toxcore of every client sends each friend it is
    linked with every 8 to 9 s; what that `tox_iterate` takes waited in the sockets and does not count), and toxcore
    dropping a friend's link counts from the watch on. The first of each, for each friend, is told on the main queue
    with the number of the watch, and the app takes only those of the watch of the last return (`ReturnCheck`). Our
    node reads connecting until a packet of any friend counts, until the relays' check of the return is over (15 s,
    rule 67) with toxcore still saying it is online, or until toxcore says it went offline; online after that is new.
    A friend toxcore lists online at the return reads connecting ("Connecting...", no dot) until a packet of theirs
    counts or toxcore drops their link (a link it brings up after that is new), 32 s at most; a friend not online then
    reads as toxcore says. A friend whose link lived through the time away is heard within 9 s, by the alive packet if
    nothing else. A friend who dropped the link on their side while the app was away, after 32 s with nothing of ours,
    has it dropped on our side too before the first `tox_iterate` of the return (rule 70), and reads as toxcore says.
    It changes what shows, the marks of messages and the tray with it; sending, files, calls and the passes go by the
    links as toxcore has them. A shorter time away, or one not known, checks nothing. The iPad's status view, the
    connection pill and the band of no network read toxcore's status as before. The desktop keeps its link in the
    background and is unchanged. **Android**, at a return to the screen after more than 30 s (rule 67: from battery
    saving with the screen on, debug builds, or from a pause of its loop, every build), has our node read connecting
    until toxcore brings up the link of a friend (from none to TCP or UDP), until the relays' check of the return is
    over (15 s, rule 67) with toxcore still saying it is online, or until toxcore says anything of our node again
    (`ReturnCheck`). What the first `tox_iterate` of the return takes waited in the sockets through the sleep: of what
    it brings, only toxcore saying our node is offline counts. At a return the screen made after the end of the pause,
    the turns of the loop since have read the sockets already, so what toxcore says from the check on counts. Our
    node reads so wherever the app reads it (`AirNetworkActivity.stateNow`), and on Android that is also what lets
    texts and the groups' queues go (NET-01): unlike on iOS, they wait for the check as they wait while our node
    connects, since after a sleep of 5 minutes or more the friends have dropped our links on their side. The bootstrap
    of the return counts as done (`check_if_still_bootstrapping`: the reconnect attempts end, the delivery is restored)
    only once the check is over and toxcore says online. Its friends read as toxcore says: its toxcore counts their
    alive packets (below), but the app reads no count yet, and a friend who dropped the link while the loop stood
    has it dropped on our side before the first `tox_iterate` after the pause (rule 70). Of what shows our node
    besides, the notification of the service says no status, and the header over Settings and You has no mark (E4);
    the band of no network reads toxcore's status, as on iOS.
    **The count of alive packets** (`tox_khandaq_friend_get_alive_received`, toxcore's `PACKET_ID_ALIVE` of each
    friend over all of their links, counted in `friend_connection`; nothing changes on the wire) is in every copy of
    toxcore, the same bytes, which `scripts/check-alive-count.py` holds together and, with `--binary`, tells in a
    library built with them:

    | Where | Files |
    |-------|-------|
    | toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/`: `friend_connection.{c,h}`, `tox.{c,h}`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/khandaq_alive_received_test.c` and `auto_test(khandaq_alive_received)` in `auto_tests/CMakeLists.txt` |
    | toxcore, iOS copy | the same files in `khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/` (`.m` for `.c`), byte for byte the desktop's |
    | toxcore, Android | `khandaq-android-trifa/patches/apply_khandaq_alive_count.py`, run by `circle_scripts/deps.sh` for each of the 4 ABIs after the onion self patch and before the quiet links patch, counted and looked for in each patched tree by `.github/workflows/android-native-so.yml`; the JNI library reads the count of a friend (`jni-c-toxcore/jni-c-toxcore.c`, `test/tox_use_wrappers.txt`), and no Java declares that native until the slices built with it are pinned, as `scripts/check-jni-symbols.py` holds each native Java declares to the pinned slices |
    | macOS | the toxcore version in `scripts/build-macos-deps.sh` names `alive-count` |
    | iOS | `objcTox/Classes/Public/Wrapper/OCTTox.h` and `Private/Wrapper/OCTTox.m` (the watch) |

    **Tests:** `khandaq_alive_received` (toxcore, on Android's too: `jni-c-toxcore/test/run_quiet_links_test.sh`),
    `OCTToxFriendsAfterReturnTests`, `ReturnCheckTests`,
    `AirNetworkTests`, `FriendListDataSourceTest`, `PresenceInTheTitleTests`, `SpaceSingletonsTests`; Android:
    `ReturnCheckTest`, `ScreenReturnTest`, `LoopPauseWiringTest`.
70. **A link the friend dropped goes before the first pass after a pause.** A friend's toxcore drops our link once no
    alive packet of ours came for 32 s (`FRIEND_CONNECTION_TIMEOUT`), and its drop does not always reach us: the
    packet that ends the link goes once, on a way that may be gone. Back from a pause of the loop that long, the app
    still held the link on its side: an alive packet of the friend that waited in the socket through the pause counted
    at the first `tox_iterate` (rule 65) and held the link up for 32 s more, while toxcore turned away the friend's
    new handshakes from the same DHT key; the friend read online to us, and we read offline to them, for 32 to 34 s.
    Now, after a pause of 1 s or more on toxcore's clock, which counts the sleep (rule 65), `OCTTox` has toxcore drop,
    right before that `tox_iterate`, each link that is up and that no alive packet of ours went to for 32 s or more on
    toxcore's clock (`tox_khandaq_drop_quiet_friend_links`): the friend has dropped it by then, as our alive packet
    goes every 8 to 9 s while the loop runs. The drop is toxcore's own timeout: the packet that ends the link, then
    the friend offline through the callbacks, as in `tox_iterate`, whose clock it moves first. A link still being made
    stays, and so does one an alive packet of ours went to less than 32 s before: the friend may still hold it. The
    two then link again as fast as the way allows, within 1 s on loopback in the tests; a friend whose own timeout
    comes a moment after ours (each side counts whole seconds) turns our handshake away until then, if the packet that
    ends the link does not reach it. The links of the friends in conferences are the same links and go the same way.
    The log says how many links went, with no key or number of a friend. **Android** calls it from its Java right
    before the first `tox_iterate` after a pause of its loop of 1 s or more (`LoopPause`, in the one gate of
    `tox_iterate`, rule 48), and at the return of battery saving before the friends and our node are read from toxcore
    again. Its toxcore has the same text (`patches/apply_khandaq_quiet_links.py`), and its JNI calls it with no user
    data, as `tox_iterate` is called, so that a friend goes offline through the same callback; the 32 s count on
    toxcore's clock, which counts the sleep since rule 65. A native library built before it has the first call turn
    the drop off, with one line in the network log, and a link a friend dropped meanwhile holds up as before. The
    desktop's `khandaq_quiet_links` runs on Android's toxcore too, as `deps.sh` patches it, with the count of alive
    packets it reads from that toxcore (rule 69; `jni-c-toxcore/test/run_quiet_links_test.sh`), and
    `scripts/check-quiet-links.py` holds the Android script and every copy to the same text and, with `--binary`,
    tells a library built with it. The desktop's copy of toxcore has it and nothing calls it (the desktop's wake:
    C11).

    | Where | Files |
    |-------|-------|
    | toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/`: `friend_connection.{c,h}`, `tox.{c,h}`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/khandaq_quiet_links_test.c` and `auto_test(khandaq_quiet_links)` in `auto_tests/CMakeLists.txt` |
    | toxcore, iOS copy | the same files in `khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/` (`.m` for `.c`), byte for byte the desktop's |
    | toxcore, Android | `khandaq-android-trifa/patches/apply_khandaq_quiet_links.py`, run by `circle_scripts/deps.sh` for each of the 4 ABIs after the onion self patch, counted and looked for in each patched tree by `.github/workflows/android-native-so.yml` |
    | macOS | the toxcore version in `scripts/build-macos-deps.sh` names `quiet-links` |
    | iOS | `objcTox/Classes/Private/Wrapper/OCTTox.m` (the drop after a pause of the loop) |
    | Android | `LoopPause` and `TrifaToxService` (`tox_iterate_unless_held`, the return of battery saving); the native in `MainActivity` and its wrapper in `jni-c-toxcore/jni-c-toxcore.c` (`test/tox_use_wrappers.txt`) |

    **Tests:** `khandaq_quiet_links` (toxcore), `OCTToxSleepClockTests`; Android: `LoopPauseTest`,
    `LoopPauseWiringTest`.

## A group member back from its save (toxcore)

Added 26.12.2026. A member of a group that starts again from its save, while a peer still holds it as confirmed,
comes back through that peer: a handshake, its invite request and the peer's answer, then a sync. Only a sync
response ends the join (`handle_gc_sync_response`), and only a sync request that asks for the member list gets one.

71. **A member that comes back from its save connects at once.** A peer holds a member it hears nothing from for 58 s
    (`GC_CONFIRMED_PEER_TIMEOUT`). Within that time it takes the member's new handshake on the connection it has,
    sends its own peer info at once and pings the member on its old schedule. A ping that came before the member's
    invite request reached the peer made the member ask for the group's state alone: a save keeps no list of
    sanctions, so the ping showed a newer one. The answer to the invite request then came within the 13 s in which a
    member sends one sync request (`GC_SYNC_REQUEST_LIMIT`), so its request for everything was not sent, and nothing
    asked again: the member stayed connecting, with no join callback and no ping of its own. And a peer sends no
    member list to a member that is not on its first sync within 3 s after it sent one to anybody
    (`GC_SYNC_RESPONSE_PEER_LIST_LIMIT`). The request of a member that came back was not a first sync, as the peer
    counted the syncs of the member's earlier session, so a list the peer had just sent another member left it
    unanswered. Now, in the desktop's copy of toxcore, with both of its amalgamations, and in the iOS pod: while a
    group connects, a ping of a confirmed peer makes it ask for everything the answer to an invite request asks for
    (the member list, the topic and the state), within the same 13 s, so a member still connecting asks again at the
    first ping after them; and the handshake request by which a handshaked peer starts a new session makes the peer's
    next sync request a first one, answered with the member list whatever was sent to anybody in the 3 s before, and
    taken however soon after the last answer to the peer's earlier session. A connected group asks as before, and the
    packets are as they were. Android's toxcore has the same change, from a patch that `circle_scripts/deps.sh`
    runs on it for each ABI, in the slices of `libjni-c-toxcore.so` built with it.

    | Where | Files |
    |-------|-------|
    | toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/group_chats.c`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/group_join_sync_test.c` and `auto_test(group_join_sync)` in `auto_tests/CMakeLists.txt` |
    | toxcore, iOS copy | `khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/group_chats.m`, the same text as the desktop's |
    | toxcore, Android | `khandaq-android-trifa/patches/apply_khandaq_gc_join_sync.py`, the same text as the desktop's, run by `circle_scripts/deps.sh` for each of the 4 ABIs after the quiet links patch; the slices of `libjni-c-toxcore.so` built with it, pinned in `SHA256SUMS.txt`; `.github/workflows/android-native-so.yml` counts the runs and looks for the change in every patched tree |
    | macOS | the toxcore version in `scripts/build-macos-deps.sh` names `gc-join-sync` |
    | Checks | `scripts/check-gc-join-sync.py`: the same text in the desktop's copy, both amalgamations, the iOS pod and the Android script, which it runs on the desktop's file without the change; the script's run in `deps.sh` for each ABI and the native workflow's lines; with `--self-test`, and `--binary` for a built library or slice |

    **Tests:** `group_join_sync` (toxcore): a member and the peer that holds it, and the two with a third member that
    joins as the member comes back.

## Reading the UDP socket on Windows (toxcore)

Added 26.12.2026. toxcore reads its UDP socket in turns: each `tox_iterate` reads the datagrams that have come until
the socket has none left (`networking_poll`), then goes on with the rest of the iteration.

72. **On Windows, the report of a datagram that went nowhere no longer ends a turn of reading.** Windows reports an
    ICMP message that came back for a datagram the socket sent, port unreachable or time to live exceeded, as an
    error of the socket's next read: WSAECONNRESET or WSAENETRESET. toxcore took either for the end of what had come
    (`receivepacket` returned -1 and `networking_poll` stopped there), so each datagram sent to a port nobody holds,
    such as that of a node gone or the old port of a member, held up every datagram behind it until the next turn: in
    a probe of that loop on Windows, 20 of them spread 200 datagrams that had come over 21 turns. WSAENETRESET was
    also logged as an unexpected error. Now, in the desktop's copy of toxcore and both of its amalgamations, only
    where it is built for Windows (`OS_WIN32`): the UDP socket is set not to report either (`WSAIoctl` with
    `SIO_UDP_CONNRESET` and `SIO_UDP_NETRESET` off); a system that refuses logs one warning for the socket, which
    works as before; and a read that still ends in either error is made again, at most 64 times in a row in one read,
    so what is queued behind it is read in the same turn, and neither error is logged as an unexpected one. A socket
    with nothing left still ends the turn (would block), and every other error is as it was. Elsewhere nothing
    changes: the iOS pod and Android's toxcore are never built for Windows and keep their text.

    | Where | Files |
    |-------|-------|
    | toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/network.c` (`new_networking_ex`, `receivepacket`, `should_ignore_recv_error`), within `OS_WIN32`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/udp_connreset_test.c` and `auto_test(udp_connreset)` in `auto_tests/CMakeLists.txt` |
    | Checks | `scripts/check-udp-connreset.py`: the same text in the desktop's copy and both amalgamations, each line of it within `OS_WIN32`, the test in the build list, with `--self-test`, and `--binary` for `libtoxcore.dll` |

    **Tests:** `udp_connreset` (toxcore; it has nothing to test where it is not built for Windows): the datagrams
    queued behind the reports of ports nobody holds, behind a WSAECONNRESET and behind a WSAENETRESET put into a
    read, a read that only ever fails, and a socket that refuses the setting.

## A member away from a private group (toxcore)

Added 26.12.2026. A member of a group sends a text, an edit or a reaction only to the members it holds at that
moment, and keeps each of these packets for each of them until they acknowledge it. It deletes a confirmed member it
hears nothing from for 58 s (`GC_CONFIRMED_PEER_TIMEOUT`); in a private group it then keeps that member in its list
of members timed out, at most 12 (`MAX_GC_SAVED_TIMEOUTS`), each for 15 minutes (`GC_TIMED_OUT_STALE_TIMEOUT`), and
tries to connect to it again every 36 s.

73. **A member back in a private group within 15 minutes gets what it missed there.** What a member had not
    acknowledged went with it when it was deleted (`gcc_peer_cleanup`), and what was sent while it was away never
    went to it. The clients make up for both only in a public group, from its history (rule 38 of
    DESIGN-history-new-members.md, and C6 below); so in a private group a text sent to a member whose network went or
    whose phone slept for a minute was lost for that member, on every client. Now, in the desktop's copy of toxcore,
    with both of its amalgamations, and in the iOS pod, in a private group only:
    - **At the timeout** the member's place in the list keeps what the member had not acknowledged, chosen as a new
      handshake chooses it (`keep_unsent_broadcasts`, `unsent_packet_goes_again`): texts, actions, private messages
      to it, and the custom packets of which a copy does no harm. The member may hold some of these already, so a
      reaction (`01 43`) or the map of a long text (`02 6E`) on its way then is not kept, as at a new handshake.
    - **While it is away** each packet of ours to the whole group that the member would have taken is added there: a
      text or an action, and the custom packets `01 41` (an edit), `01 42` (a delete), `01 43` (a reaction), `02 50`,
      `02 51`, `02 68`, `02 69`, `02 6E` (the map of a long text, LONG-TEXTS.md 7.3) and `02 6F` (moderation,
      GROUP-MODERATION.md section 4). The member never had any of these. The packets of a file and every other packet
      are not added.
    - **Limits.** A place takes at most 200 packets and 128 KiB, and the places of a Tox instance, over all its
      groups, 2 MiB. The first packet that does not fit ends what that place takes, so the member never gets a packet
      without the ones sent before it.
    - **The return.** When the member with that key connects again, what its place holds goes to it right after our
      peer info and in the order it was sent, as what a new handshake kept goes (`send_unsent_broadcasts`): the
      member has confirmed us when it comes to it, so it hands the texts on at once and in their order. What is added
      before we confirm the member goes when we do; if we confirm it before our peer info went to it, our peer info
      goes at once, with all of it after it, before anything else we send it. The place lets go of it only once we
      confirmed the member and our peer info went, so a connection that ends or starts again before that sends all of
      it again on the next one.
    - **Copies.** In a private group a member keeps the first 8 bytes of the author's key and the message id of the
      last 256 texts it handed on, and a text that comes again with both, a copy whose acknowledgement was lost, is
      acknowledged and not handed on. The clients dropped such a copy by its id and its words, so on Android and
      iOS one whose words were edited in between came back as a new message with the old words.
    - **A ban.** A `02 6F` (group-wide or private) from a member whose role is founder or moderator, or one we send
      as one, is read as rule 20 there reads it: one whose length is not that of its count of entries is dropped,
      and an entry that is not a whole ban by rule 18 is passed over. A ban drops what the place of that key holds
      and ends what it takes, so a member banned while away gets none of it; a member banned while we hold it, or
      while we try to reach it again, keeps nothing at its next timeout. An unban brings nothing back, and does not
      undo that.
    - What a place holds is freed when it is handed on, when it goes stale, when its place in the list is taken, when
      the group is no longer private, and with the group; so is the table of the 256 texts. All of it is kept in
      memory alone: a restart of the sender loses it.

    A public group is as it was, and so are the packets. toxcore still loses what a member missed when it was away
    for more than 15 minutes, when it was a 13th member timed out within them, and when the sender is gone as it comes
    back; rule 74 brings that from the history the clients keep. Android's toxcore has the same change, from a patch
    that `circle_scripts/deps.sh` runs on it for each ABI, in the slices of `libjni-c-toxcore.so` built with it.

    | Where | Files |
    |-------|-------|
    | toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/group_chats.c` and `group_common.h`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/group_away_texts_test.c` and `auto_test(group_away_texts)` in `auto_tests/CMakeLists.txt` |
    | toxcore, iOS copy | `khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/group_chats.m` and `group_common.h`, the same text as the desktop's |
    | toxcore, Android | `khandaq-android-trifa/patches/apply_khandaq_gc_away_texts.py`, the same text as the desktop's, run by `circle_scripts/deps.sh` for each of the 4 ABIs after the gc join sync patch; the slices of `libjni-c-toxcore.so` built with it, pinned in `SHA256SUMS.txt`; `.github/workflows/android-native-so.yml` counts the runs and looks for the change in `group_common.h` and `group_chats.c` of every patched tree |
    | macOS | the toxcore version in `scripts/build-macos-deps.sh` names `gc-away-texts` |
    | Checks | `scripts/check-gc-away-texts.py`: the same text in the desktop's copy, both amalgamations, the iOS pod and the Android script, which it runs on the desktop's `group_common.h` and `group_chats.c` without the change; the script's run in `deps.sh` for each ABI and the native workflow's lines; the test in the build list, with `--self-test`, and `--binary` for a built library or slice |

    **Tests:** `group_away_texts` (toxcore): a member away across its timeout and back with its clock run on or stood
    still, with the packets sent meanwhile; a copy whose acknowledgement was lost; a ban by the founder, one by a
    member, and broken `02 6F` packets; the limit of an instance over two groups; 205 texts while away; and a leave
    with texts kept.

## A private group's history after an absence (Android, iOS, desktop)

Added 26.12.2026, a contract: Android has it first, then iOS, and the desktop once it takes `02 02` (C6, GRP-32); a
client that does not have it yet does as before. In a private group the clients serve no history: rule 38 of
DESIGN-history-new-members.md keeps the 130 minutes, and C6 with them, to public groups, so that nobody reads there
what was written before they came. What a member misses there comes only from toxcore, from its memory and within 15
minutes (rule 73); after a longer absence, past the limits of rule 73, or from a sender that started again, it is lost.

The files of a private group are a contract of 28.12.2026 (GRP-28) that both phones have: the long
catch-up below carries their signed records `02 53`, and their bytes come from the members that hold them and from
their author, each sending them only to a member it saw there before the file (DESIGN-ngc-signed-history-sync.md
section 12, rules 4 to 7, which say where that holds). A client without it sends no record and no bytes of a file in
its long catch-up there, drops every `02 53` there, and answers a `02 54` or a `01 14` there as before.

74. **A member back in a private group gets what it missed there, up to 24 hours back, from members that saw it in
    the group before each row was written.** It is the long catch-up of C6 (its rules 35, 36 and 38) in a private
    group, with these changes.
    - **Who asks, and when.** At each moment a client would ask a public group for its history, the moments the
      catch-up of C6 follows (a member who joins or comes back, the group connecting or opened, a reconnect, the
      network coming back), in a private group it reads its newest row there, as C6 rule 35 names it (a text or a
      file, its own or another's, neither private nor a system line; with none it does not ask), and looks again 10 s
      on, as the catch-up of C6 does (Android `NgcHistoryCatchUpClient.START_DELAY_MS`, iOS
      `kOCTNgcHistoryCatchUpStartDelay`). It starts a catch-up when that row was more than 60 s old at the moment it
      read it: a member that hears nothing from another for 58 s stops sending to it (rule 73). What comes within the
      10 s, by rule 73 or live, does not hold it back, as it may be only a part of what was missed. A look that finds
      no member to ask keeps the row it read, as C6 rule 35 says, and a later look starts from the older of that row
      and its own.
    - **What it asks.** The long form of C6 rule 35, `since` being the time of that row less 5 minutes, at most 24
      hours back, to 2 members online at a time whose history-signing key it knows; when 60 s bring no answer, to the
      next 2; 3 pairs at most. It starts one at most once in 30 minutes for a group, whatever its `since`: once a run
      for one `since` (C6 rule 35) does not hold here, as a member away again from a group nobody wrote in has the
      same `since`. It asks only while the group's privacy reads as private (DESIGN-history-new-members.md rule 38),
      and never there with the `01 01` of 8 bytes: Android sends that one to a member it cannot reach, to wake the
      connection, and nobody answers it.
    - **Who serves, and what.** Android and iOS, to a `01 01` of exactly 16 bytes in a group whose privacy reads as
      private, from a member they saw there (its first sight, below) and do not hold banned. They send the rows of the
      group from `since` to now, newest first, by the rules of the long part of C6 rule 36 without its bound of 130
      minutes, as no serve of 130 minutes comes before it:
      - only rows they can send signed, `02 02` before each `01 02`, and only rows written after their first sight
        of the asker;
      - never a private row, one deleted, one edited, one of the asker's own, a second-hand one, one that ends by
        auto-delete in 60 s or less, one that GROUP-MODERATION.md rules 36 and 37 keep out of the history, or a
        row of a caption that goes in the fields of its file's BEGIN (docs/LARGE-FILES.md section 11.4);
      - at most 500 rows and 512 KiB of their `01 02` and `02 02`, the texts stopping at the first that would pass
        either, from the 2000 newest such rows at most (Android `NgcHistoryCatchUp.LONG_PART_READ`, iOS
        `kOCTNgcHistoryCatchUpLongPartRead`); one serve to a member in 30 minutes;
      - the map of a whole (`02 6E`) once, right before the newest of its parts that goes (LONG-TEXTS.md 7.5);
      - each file as its signed record `02 53` alone, never a `01 03` or other bytes of a file (28.12.2026, a
        contract both phones have): a file of v1 that DESIGN-ngc-signed-history-sync.md section 12 rule 4 gives a
        signed record, written after their first sight of the asker, and none that the second bullet above leaves
        out; in its place among the rows, newest first, right after the end of its row, and on after the texts stop;
        at most 64 records and 512 KiB of their tails, the cap of that rule, besides the 500 rows and 512 KiB of the
        texts.

      The desktop serves nothing in a private group.
    - **The first sight** of a member is the time a device first saw its key online in the group: Android
      `GroupPeerDB.first_join_timestamp`, iOS `OCTGroupMember.firstSeenDateInterval` (C6 rule 36). A member's key in
      a group is new at each join: `gc_group_join` and `gc_accept_invite` make a group with a new pair of keys
      (`create_new_group`, `create_new_chat_ext_keypair`), and `tox_group_leave` deletes the group with its keys. So a
      member that left and came back has a new key, first seen after its return. A device forgets the first sight of
      a key, so that its next sight is its first, when:
      - toxcore says that the key was removed: its moderation event of a kick (`TOX_GROUP_MOD_EVENT_KICK`) whose
        target is that key; or the device removed it itself (`tox_group_mod_kick_peer`), which toxcore reports by no
        event;
      - a ban of the key comes to hold there (GROUP-MODERATION.md rules 11 and 12), whatever way it came: at the
        action, or from a manager at a join (its rules 24 to 27), so a device that was offline at the ban learns it
        too. An unban gives nothing back.

      Not when a member quits: toxcore sends the same exit (`GM_PEER_EXIT`, read as a quit) when a member leaves,
      when a client stops in order (`tox_kill`), and at `tox_group_disconnect` and `tox_group_reconnect`, which
      Android runs to start a group's connection again; such a member comes back with its key.
    - **Not closed** (accepted, 26.12.2026): no record of a removal travels, so a device that was offline when a
      member was removed does not learn it. A removed member's device leaves the group in toxcore and never joins it
      again by itself (GROUP-MODERATION.md rule 39), so its key does not come back. A client that does not do that
      (one from before GRP-33, or a changed one) keeps the key: toxcore leaves the group disconnected with it
      (`handle_gc_kick_peer`), and `tox_group_reconnect` connects it again with the same keys (`gc_rejoin_group`). A
      device that did not see the removal then serves that member what was written after its first sight, the time
      it was out included. An entry of a removal in `02 6F` is a later question of moderation.
    - **Who takes, and what.** In a private group a client takes `02 02` and `01 02`, and (28.12.2026, a contract
      both phones have) records `02 53`, only from a member it asked with the long form, while that catch-up is open
      there: from the request to that member until 60 s pass with no such row from it, each row taken keeping it open
      60 s more. It takes a `01 02` only when its `02 02` verified (DESIGN-ngc-signed-history-sync.md section 4.4),
      and a `02 53` only when it is signed and verifies with the author's key this device knows (section 12, rule 5
      there); either only when its time, a record's signed `ts`, is from `since` to 5 minutes ahead. It drops the
      rest without a word, as before: every `01 03` there, every other `02 53`, and every row from a member it did not
      ask, but the server of its open session (DESIGN-history-new-members.md rule 27). The first row taken ends the
      catch-up as an answer of C6 rule 35 does: no next pair is asked, and the members asked go on. A row taken is
      kept as a row of the history is kept (DESIGN-history-new-members.md rule 28: its check by group, author and id
      drops a copy of what rule 73 handed on), notifies as one does (never one older than 130 minutes, C6 rule 38),
      and counts against the budget of a run (5000 rows and 8 MB a group). A record that verifies, stored or naming a
      row already here, is a row taken: it makes or names the row of its file as section 12 rule 5 there says, and
      the file's bytes come by rules 6 and 7 there, from the member that sent the record when it says that it holds
      the file, then from the author, then from another member whose record says so. A holder and the author send
      them there only to a member they saw there before the file, for a file written after they first ran with the
      condition of that rule 7 for a private group, and as in a public group where they hold the group's history for
      new members Visible (DESIGN-history-new-members.md rules 3, 4 and 14). The author answers a `02 14` there, for
      a file of v2, by the same condition, by the time its row shows in place of the signed `ts`, as no one signs a
      file of v2.
    - **Old clients.** A client from before this rule answers nothing in a private group and takes nothing there
      (DESIGN-history-new-members.md rule 38): asked, it is a member that does not answer, and 60 s on the next pair
      is asked. A client that served its 130 minutes in a private group (Android before 11.12.2026) may send them to
      a member that asked it; of them the member takes the rows that verify, which can only be that client's own
      texts, from `since` on, also those written before the member came, as a member that joined again keeps its rows
      of before. A client from before the files of this rule (28.12.2026) sends no record there and drops each one
      there: asked, it serves the texts alone. A holder or an author from before them answers a `02 54` or a `01 14`
      there without the first sight (DESIGN-ngc-signed-history-sync.md section 12, rule 7), to a member that holds
      the file's id.
    - **The desktop** asks and takes once it keeps the directory of `02 50` and verifies `02 02` (C6, GRP-32). Until
      then it has rule 73 alone in a private group.
    - **What it costs**, as C6 rule 36: from each member asked, one serve of at most 500 rows and 512 KiB in 30
      minutes, and a member asks 2 to 6 members at most once in 30 minutes for a group. In a group nobody wrote in, a
      serve holds the rows of the 5 minutes up to the asker's newest one, which it has. The records of the files add
      at most 64 of 499 bytes and 512 KiB of their tails to a serve, as in a public group
      (DESIGN-ngc-signed-history-sync.md section 12, rule 9), and a file's bytes come from one member at a time.
    - **Cases.** `ngc_histsync_vectors.py` gets them with Android's code, and both phones run them as they run those of
      C6: who asks, and its `since`; a serve in a private group (the first sight, forgotten at a removal and at a ban;
      a key banned here; a member never seen); what a member takes (from a member asked, within the 60 s, from `since`
      on, a `01 02` with its `02 02` only) and what it drops. The cases of the files (28.12.2026) came before any
      client's code, and both phones run them from 28.12.2026 (Android `NgcHistoryCatchUpTest`,
      `GroupFileRecordClientTest` and `GroupFileHolderTest`; iOS `GroupLongCatchUpTests` and `GroupFileHolderTests`):
      the records of a serve there (`private-serve-files`, `private-record-serve-*`), the records a member takes
      there (`private-take-record`, `private-record-take-*`) and the answer of a holder and of the author there
      (`holder-serve-private-group*`, `holder-serve-own-private-*`).

    | Where | Files |
    |-------|-------|
    | Android | `NgcHistoryCatchUp.java` and `NgcHistoryCatchUpClient.java` (the catch-up of a private group), `NgcHistoryPrivacy.java` (`isPrivate`), `HelperGroup.java` (`serve_private_catch_up`, `handle_incoming_sync_group_message`; the first sight forgotten, `forget_group_peer_first_sight`, and gone with its row where it removes a member itself, `forget_group_member_we_removed`), `NgcSignedHistory.java` (the `02 02` of a member asked), `MainActivity.java` (the long form in the private packet callback; a member who joins; the kick, `android_tox_callback_group_moderation_cb_method`), `GroupModeration.java` (at a ban); the files (28.12.2026): `HelperGroup.java` (`serve_private_catch_up`, their records through `GroupFileRecordServer.ofServe`), `GroupFileRecordClient.java` (`take`, a record of a member asked), `GroupFileHolderServe.java` (rule 7 there: a `02 54`, `authorServes` for a `01 14` or a `02 14`, and the time it first ran with it, `privateRuleSince`, kept in the profile under `kqgroupfile_private_rule_since`), `NgcGroupFileTransfer.java` (`handleIncomingFileRequest`), `TrifaToxService.java` (that time, as a profile's Tox starts); tests `NgcHistoryCatchUpTest`, `GroupPrivateCatchUpTest`, `GroupModerationTest`, `GroupFileRecordClientTest`, `GroupFileHolderTest` |
    | iOS | `OCTNgcHistoryCatchUp.{h,m}` (with `OCTNgcHistoryCatchUpClient`), `OCTNgcGroupHistSync.m` (the long form in a private group, `handlePrivateHistoryRequestWithGroupNumber:`; a member who joins; the rows of a member asked), `OCTRealmManager.m` (the rows, texts alone; the first sight forgotten, `forgetGroupMemberFirstSeenWithPublicKeyHex:forChat:`, and gone with its row where it removes a member itself), `OCTSubmanagerGroupsImpl.m` (the serve, `historyPrivatePartPacketsForGroupBlock`; the kick, `tox:groupModerationWithGroupNumber:`), `OCTGroupModerations.m` (at a ban, `moderationBanHeldKey:chatId:`); tests `GroupLongCatchUpTests`, `GroupLiveSignatureTests`, `GroupModerationStoreTests`, `GroupModerationRuntimeTests` |
    | Desktop | once GRP-32 has it: `src/model/air/airhistorysync.{h,cpp}`, `src/core/core.cpp` |
    | Vectors | `ngc_histsync_vectors.py`: the cases of this rule |

## Wave 2

Designed 29.11.2026; nothing of it is built yet. Rules 15 to 40 continue the rules above and bind
every platform their item names. The items, in the order to build them: C2 (relays that stall), C11
(a desktop wake is a network change), C3 (what each network remembers), C8 (a signed node list from
mirrors), C6 (group history after a long absence). The owner's open infrastructure decisions are D1
(relays in Russia), D2 (relays in small networks abroad), D4 (a second push relay) and D5
(mirrors). No rule here waits for one of them; C8 makes no request until D5 names a mirror.

### C2. Relays that stall (all platforms, toxcore)

**Today** (toxcore `2e7a0675` with our patches). A connected relay is pinged every 30 s
(`TCP_PING_FREQUENCY`) and dropped 10 s after a ping that got no pong (`TCP_PING_TIMEOUT`), so a
relay that froze is found within 40 s. `do_tcp_conns` then reconnects it to the same address
(`reconnect_tcp_relay_connection`), which frees its onion slot; the new handshake passes, since the
filter freezes a connection only after its first 15–20 KB, and `tcp_relay_on_online` hands the slot
back. A new relay that confirms beside 3 connected ones while the 3 onion slots are taken has no
slot and no friend, and `kill_nonused_tcp` closes it at once. `add_tcp_relay_global` drops an add
for a key toxcore holds, so the next address of rule 2 never reaches a relay that keeps reconnecting.

15. A relay **stalls** when toxcore had it connected (`TCP_CONN_CONNECTED`) and its connection went
    `TCP_CLIENT_DISCONNECTED`: a pong missed, or the socket failed. toxcore counts the stalls of each
    relay across its own reconnects; a stall more than 600 s after the first one counted starts the
    count again. An idle relay that works answers every ping and never stalls. A relay whose
    handshake never completed does not stall: toxcore kills it after `TCP_CONNECTION_TIMEOUT`.
16. While the node's own connection is none (rule 10), every pass, slow passes of the
    restricted-network mode included, first calls `tox_khandaq_drop_stalled_tcp_relays` (below),
    and only then reads the relays report and plans. The call drops each relay that stalled 2 times
    within 600 s and through which no friend is online, and gives each free onion slot to a connected
    relay that never stalled. A dropped relay's key is forgotten, so the next add of it is a new
    attempt on its next address (rule 2). No pass makes the call while the node is online: friends
    ride on those relays, and toxcore's own reconnect is right then.
17. A relay the call dropped rests 5 minutes from that moment, as one that failed 2 passes (rule 5),
    and is not waited for under rule 12, since toxcore no longer holds it. Its next add uses its
    next address.
18. The same call has every connected relay pinged at the next `tox_iterate` (unless a ping is out
    already), so a relay that froze after the last pass is found within 10 s of this one, not 40 s.
19. Whenever the passes start over (rule 13: a network change and Reconnect always, the foreground
    and a push wake at most once per 5 minutes) and on a desktop wake (rule 21), the app calls
    `tox_khandaq_forget_tcp_relay_stalls`: every count goes to 0, no stall counts for the next 60 s,
    and every connected relay is pinged at the next `tox_iterate`. A new network or a sleep breaks
    every socket at once, which says nothing of any relay. toxcore counts the 60 s from its own time,
    which moves only in `tox_iterate`. On iOS the loop stands still while the app is suspended, the
    device awake or asleep, and a forget made at the return before the loop's first `tox_iterate`
    counted them from before the pause: the stalls the pause brought counted all the same. `OCTTox`
    makes the forget once more right after the next `tox_iterate`, so the 60 s count from toxcore's
    time after the pause, whether the device was awake (as before rule 65) or asleep (since rule 65,
    toxcore's clock counts the sleep). Android makes the forget of a pause of its loop (rule 67) once
    more in the same way, right after the first `tox_iterate` after it. **Tests:**
    `OCTToxStallForgetTests`; Android: `LoopPauseTest`.
20. Every tox call of a pass runs on the thread that calls `tox_iterate`: the desktop core thread
    (under `coreLoopLock`), the iOS tox queue (`performBlockOnToxQueue`), the Android tox thread.
    toxcore locks itself in every client: in zoff99's fork that Android pins and in the copies of it
    that the desktop and iOS build, `tox_options_default` turns on `experimental_thread_safety`, the
    options of every client start from it, and none turns it off. Each `tox_*` call of a pass
    (`tox_get_all_tcp_relays`, `tox_bootstrap`, `tox_add_tcp_relay`, the two calls below) takes
    toxcore's one lock, which `tox_iterate` holds for its pass but lets go around each callback it
    makes: a callback may call `tox_*`, and a call of another thread may come in while a callback
    runs. After the callbacks of each relay `do_tcp_conns` reads the relay again, since a relay
    added meanwhile may have moved the array (`create_tcp_connection`), but takes it that the relay
    was not dropped (`kill_tcp_relay_connection`, which the drop of rule 16 makes).
    On Android a pass asked for on another thread (the reconnect backoff, a network change, the
    group-foreground nudge) waits in a queue that the tox thread drains between two of its
    `tox_iterate` calls (`ToxThreadTasks`, woken by `wakeup_tox_thread`), and its caller goes on;
    one asked for on the main thread gets there through `bootstrap_executor`, so the main thread
    never waits for toxcore's lock. The queue keeps a pass in order with what the tox thread does
    itself, and a pass asked for on another thread out of the callbacks of its `tox_iterate`. On the
    tox thread a pass runs at once; before the first session starts, on the caller's thread (on
    `bootstrap_executor` for the main thread); once a session has ended it is dropped (rule 64).
    Every address of a pass is an IP literal (rule 8), so nothing of it waits for DNS there.
    A save of the profile asks toxcore for the size of its state and then for the state, each under
    the lock but not under one: `tox_get_savedata` clears and writes as much as the state has by
    then, so a state that grew in between is written past the buffer of the size asked for. On
    Android every save of the profile is written on the tox thread, or as the profile opens before
    a first `tox_iterate` (task 48; each site, with why, in `ToxProfileSaveSitesTest`): those the
    group callbacks ask for within 3 s (`ToxSaveWindow`), and those of our own actions off it at its
    next pass (`update_savedata_file_wrapper_async`), so no `tox_iterate` comes between the two
    calls of a save. Android asks for the two no more: every save, and an export of it
    (`export_savedata_file_unsecure`: a backup, the export of the profile, the copy that an import
    or a new key of the database makes) on its own thread beside `tox_iterate`, is sized and written
    under one lock (rule 63), so a call of another thread that grows the state cannot write it past
    its buffer either.

**Native API**, in `tox.h` beside `tox_get_all_tcp_relays`:

```c
/**
 * KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20). Drops each TCP relay of the messenger that
 * stalled KHANDAQ_TCP_STALLS_TO_DROP (2) times within KHANDAQ_TCP_STALL_WINDOW (600) seconds and
 * through which no friend is online, gives each free onion slot to a connected relay that never
 * stalled, and has every connected relay pinged at the next tox_iterate. The TCP instances of
 * groups are not touched.
 *
 * @param dropped_keys Room for max_keys relay public keys of TOX_PUBLIC_KEY_SIZE bytes each; NULL
 *   only with max_keys 0.
 * @return How many relays were dropped, also when that is more than max_keys; the keys of the first
 *   max_keys of them are written.
 *
 * Call it on the thread that calls tox_iterate.
 */
uint32_t tox_khandaq_drop_stalled_tcp_relays(Tox *tox, uint8_t *dropped_keys, uint32_t max_keys);

/**
 * KHANDAQ (wave 2, C2). Forgets the stalls of every relay of the messenger, counts none for the
 * next KHANDAQ_TCP_STALL_QUIET (60) seconds, and has every connected relay pinged at the next
 * tox_iterate. Call it on the thread that calls tox_iterate.
 */
void tox_khandaq_forget_tcp_relay_stalls(Tox *tox);
```

Inside toxcore: `TCP_con` gains `uint16_t khandaq_stalls` and `uint64_t khandaq_first_stall`, and
`TCP_Connections` gains `uint64_t khandaq_quiet_until` (monotonic seconds, `mono_time_get`);
`do_tcp_conns` counts a stall in its reconnect branch, before `reconnect_tcp_relay_connection`. A
drop is `kill_tcp_relay_connection`, which already frees the onion slot and the friend links.
"No friend online through it": no `TCP_Connection_to` has the relay at
`TCP_CONNECTIONS_STATUS_ONLINE`. Free slots go to connected relays in toxcore's order, only while
`onion_status` is on. `TCP_client.c` gains `tcp_con_ping_soon(TCP_Client_Connection *con, const
Mono_Time *mono_time)`, which moves `last_pinged` back so that the next `do_confirmed_TCP` pings,
unless `ping_id` is set. `tox.c` wraps both calls in `tox_lock` like its neighbours and reaches the
relays through `nc_get_tcp_c`.

**Platforms and files.**

| Where | Files |
|-------|-------|
| toxcore, desktop copy | `khandaq-desktop/buildscripts/toxcore/toxcore/`: `TCP_connection.{c,h}`, `TCP_client.{c,h}`, `tox.{c,h}`; both files of `buildscripts/toxcore/amalgamation/`; a new `auto_tests/khandaq_tcp_stall_test.c` and `auto_test(khandaq_tcp_stall)` in `auto_tests/CMakeLists.txt` |
| toxcore, iOS copy | the same files in `khandaq-ios/local_pod_repo/toxcore/toxcore/toxcore/` (`.m` for `.c`), byte for byte the desktop's |
| toxcore, Android | a new `khandaq-android-trifa/patches/apply_khandaq_tcp_stalls.py`, run by `circle_scripts/deps.sh` in both of its patch blocks after `apply_khandaq_gc_tcp_relays.py`; its markers in `.github/workflows/android-native-so.yml`; a native build and a new `app/nativelibs/SHA256SUMS.txt` |
| Android JNI | `jni-c-toxcore/jni-c-toxcore.c`: `tox_khandaq_drop_stalled_tcp_relays(ByteBuffer)` writes the 32-byte keys of the relays it dropped from the start of a direct buffer, as many as the buffer holds, and returns how many it dropped (more than it wrote when the buffer is short; -1 without a Tox); `tox_khandaq_forget_tcp_relay_stalls()` |
| desktop | `src/core/core.cpp` (`bootstrapDht`, `changeNetwork`, `reconnect`, `resumeAfterSleep`), `src/core/bootstrapplanner.{h,cpp}` (`dropped(keys, nowMs)`), `src/core/networkdiagnostics.{h,cpp}` (drops a pass) |
| iOS | `objcTox/Classes/Public/Wrapper/OCTTox.h` and `Private/Wrapper/OCTTox.m` (`dropStalledTCPRelays` returning the keys, `forgetTCPRelayStalls`), `OCTSubmanagerBootstrapImpl.m` (`performPassOnTox:...`, `startRelaysOverOnNewNetwork:`), `OCTBootstrapPlanner.{h,m}` |
| Android | `TrifaToxService.java` (rule 20's queue; the drop before the report in `bootstrap_pass`; the forget where the planner starts over), `MainActivity.java` (the natives, called only after a load check that turns a missing symbol into "C2 off" instead of `UnsatisfiedLinkError`), `BootstrapPlanner.java` (`dropped`), `NetworkDiagnosticsReport.java` |
| all | a new `scripts/check-tcp-stalls.py` in the form of `check-gc-tcp-relays.py`, with `--self-test`; the toxcore version in `scripts/build-macos-deps.sh` names `tcp-stalls` |

**Tests.**

- `auto_tests/khandaq_tcp_stall_test.c`, on loopback with a fake clock
  (`mono_time_set_current_time_callback`): 4 TCP servers and one `TCP_Connections` with onion status
  on. (a) Relays A, B, C connected and onion; A's server stops being run: within 41 s of the clock A
  has 1 stall, and run again, A connects again. (b) A stalls again: the drop returns 1 and A's key,
  A is gone, and its slot is free. (c) D, connected and not onion before the drop, holds that slot
  after it. (d) A relay whose
  server answers for 30 minutes of the clock counts 0 stalls. (e) After a forget, a stall within
  60 s does not count and one after does. (f) A relay with a friend online through it is never
  dropped. (g) After the drop, `add_tcp_relay_global` of A's key on another port returns 0.
  (h) After the call, a frozen relay is disconnected within 11 s, not 40 s.
- `scripts/check-tcp-stalls.py --self-test` (CI): every copy carries the change, the Android script
  turns the unpatched desktop files into exactly the patched ones, the test is in the desktop build,
  the macOS version names the change; each check catches the mutant made for it.
- Planners (`test/core/bootstrapplanner_test.cpp`, `AntidoteTests/BootstrapPlannerTests.swift` and
  `AntidoteTests/BootstrapStalledRelaysTests.swift`, `BootstrapPlannerTest.java`): a dropped relay
  rests 5 minutes, is not waited for, and comes back on its next address; online, no pass makes the
  call; starting over calls the forget.
- Android: no tox call of `bootstrap_pass` runs off the tox thread (a test with the tox thread's
  identity recorded and checked at every native call of the pass).

**Release.** iOS builds toxcore from `local_pod_repo` with the app. The desktop links the new
symbols, so a build against a toxcore kept in a build environment fails to link instead of shipping
without them. Android needs the native build before the tag (`scripts/build-android-native-so.sh`
while Actions are blocked) and the new `SHA256SUMS.txt` in the same pull request.

### C11. A desktop wake is a network change (desktop)

**Why.** toxcore's clock does not count a sleep on Linux (`CLOCK_MONOTONIC`) or macOS (Mach
`SYSTEM_CLOCK`): after a wake it takes its relays and DHT nodes for seconds old, and a relay with a
dead socket waits up to 40 s for its next ping. On Windows (`GetTickCount`) it counts the sleep and
drops everything at once. And a laptop often wakes on another network. Today a wake counts only
once the window is in front (`WakeWatch`) and while the node is offline (`Core::resumeAfterSleep`);
it runs a pass at once, but starts the passes over at most once per 5 minutes
(`BootstrapPlanner::wake`).

21. When the computer wakes, the desktop does what a network change does: it starts the passes over
    as on a new network (`BootstrapPlanner::startOver(now, true)`), forgets resolved names (rule 8),
    looks at the network again (`NetworkLook`), restarts the restricted-network clock
    (`RestrictedNetworkMode::resume(Resume::NetworkChange)`), forgets the stalls of the relays
    (rule 19), and runs a pass at once, whether the window is in front or not, and whatever the
    node's connection status says: on Linux and macOS that status is the one from before the sleep.
    Started over while the node is in fact online, a pass adds nothing (rule 10). The 5-minute limit
    of rule 13 is for phone wakes and does not apply. A wake keeps the network memory (C3), the
    episode count and the update check as they are.
22. The wake comes from the system where it says so, and from `WakeWatch` everywhere:
    - Windows: `WM_POWERBROADCAST` with `PBT_APMRESUMEAUTOMATIC`, seen by a
      `QAbstractNativeEventFilter`, the main window registered with
      `RegisterSuspendResumeNotification(hwnd, DEVICE_NOTIFY_WINDOW_HANDLE)` so that Modern Standby
      machines send it too;
    - macOS: `NSWorkspaceDidWakeNotification` on `[[NSWorkspace sharedWorkspace] notificationCenter]`
      (not the default center), in a new `.mm` file beside `appnap_osx.mm`;
    - Linux: logind's `PrepareForSleep(false)` (`org.freedesktop.login1.Manager`, system bus),
      through Qt5DBus; a build without Qt5DBus, a Flatpak without
      `--system-talk-name=org.freedesktop.login1` and a system without logind have `WakeWatch` only;
    - `WakeWatch`: 60 s or more of wall clock between two turns of the tox loop, the window in front
      or not.
23. The first signal of either source starts the wake 2 s later (the debounce of `changeNetwork`), on
    the core thread; signals within 60 s after a wake are that same wake. A wake while the core is
    not running does nothing.

**Files.** New `src/platform/sleepwatch.h` (one Qt signal, `woke()`), `sleepwatch_win.cpp`,
`sleepwatch_osx.mm`, `sleepwatch_linux.cpp`; `CMakeLists.txt` and `cmake/Dependencies.cmake`
(`find_package(Qt5DBus)` on Linux, the build going on without it); `src/core/core.{h,cpp}`
(`resumeAfterSleep` becomes the wake of rule 21; `watchRestrictedNetwork` feeds `WakeWatch` into the
same path); `src/core/restrictednetworkmode.{h,cpp}` (`WakeWatch` reports a gap with the window in
front or not); `flatpak/io.github.qtox.qTox.json` (the logind talk name). **Tests:**
`test/core/restrictednetworkmode_test.cpp` (a gap without the window; a signal and a gap within 60 s
are one wake), `test/core/corenetwork_test.cpp` (a wake starts over as a new network and calls the
forget; a second signal within 60 s does nothing), `test/core/bootstrapplanner_test.cpp`. By hand on
each OS: sleep for 2 minutes on one Wi-Fi network and wake on another; the diagnostics show one wake,
and the node is online within one pass of the network coming up.

### C3. What each network remembers (all platforms)

24. Each device remembers, for each network it was online on, the relays that worked there. The
    network is named by a local hash: the first 16 bytes of HMAC-SHA256, under a 32-byte random salt
    made on first use and kept beside the memory, over what the system gives without a permission:
    - Wi-Fi and Ethernet: the transport and the default gateways (IPv4, and IPv6, a link-local
      address on most networks); on Android also the DNS servers and search domains of the link
      (`LinkProperties`); on the desktop also the gateway's link-layer address where a user may read
      it (Linux `/proc/net/arp`, macOS the routing table, Windows `GetIpNetEntry2`). Never an SSID or
      BSSID: Android and iOS give them only with location permission, and recent macOS does the same.
    - Cellular: the transport and, on Android, the MCC and MNC of the data subscription
      (`TelephonyManager.getNetworkOperator()` for
      `SubscriptionManager.getDefaultDataSubscriptionId()`, no permission). iOS gives no carrier
      since 16.4, so all cellular networks are one there.
    - IPv6-only networks the same way. A global IPv6 prefix is never an input: many networks change
      it by themselves, and it is the most identifying part.
    - Through a VPN, the VPN's link is the network.

    The hash and the salt never leave the device and are never logged. Two networks that hash alike
    share a memory, which only reorders a pass (rule 25).
25. On a network it remembers, a pass first takes the relays remembered good there, the most recently
    good first, each on the address and port that worked, at most 4 a pass; then the order of rules 1
    to 9. The caps of rule 3, the rests of rule 5 and rules 10 to 12 apply to them unchanged, and UDP
    (rule 6) does not change. Relays remembered bad there go to the end of the order, after the
    hosting tier; rule 11 still takes them.
26. A relay is remembered good on a network when two relay reports at least 60 s apart, with the node
    online throughout, both show it connected; bad when C2 dropped it there (rule 16). Either record
    replaces the other.
27. Limits: 16 networks, the one seen least recently dropped first; 8 good and 8 bad relays a
    network; a good record expires 30 days after it was last confirmed, a bad one after 7 days. The
    memory stays on the device: the desktop keeps it in the profile directory, iOS in Application
    Support excluded from backup, Android under `noBackupFilesDir`. Deleting the profile, or Reset in
    the network diagnostics, deletes the memory and its salt. Copy diagnostics says how many networks
    are remembered and whether this one is, nothing more.
28. A network change (rule 13) names the network again; a network with none of the inputs uses no
    memory.

**Files.** Desktop: new `src/core/networkmemory.{h,cpp}`; new `src/platform/defaultgateway.h` with
`defaultgateway_win.cpp`, `defaultgateway_osx.mm` (`nw_path_enumerate_gateways`, macOS 10.15, the
minimum of the build) and `defaultgateway_linux.cpp`; `src/core/bootstrapplanner.{h,cpp}`
(`Options::remembered`); `src/core/core.cpp`; `src/core/networkdiagnostics.cpp`. iOS: new
`objcTox/Classes/Private/Manager/Submanagers/OCTNetworkMemory.{h,m}`, fed by the path monitor of
`OCTSubmanagerBootstrapImpl.m` (`nw_path_enumerate_gateways`, iOS 13; the app targets 15.0);
`OCTBootstrapPlanner.{h,m}`. Android: new `NetworkMemory.java`, fed by
`NetworkConnectivityMonitor.onLinkPropertiesChanged`; `BootstrapPlanner.java`; `TrifaToxService.java`;
`NetworkDiagnosticsReport.java`. **Tests:** `test/core/networkmemory_test.cpp`,
`objcTox/Tests/OCTNetworkMemoryTests.m`, `NetworkMemoryTest.java`, and the planner tests of each
platform: the name stays across a DHCP renewal and a new IPv6 prefix and changes with the gateway;
the salt and the inputs appear in no output; the order and the caps of rule 25; expiry and the
16-network limit; a network without inputs.

### C8. A signed node list from mirrors (all platforms; inert until D5)

29. The list is `khandaq-bootstrap-list.json`, UTF-8 JSON: `{"schema": 1, "serial": <integer>,
    "generated_at": "<UTC>", "expires_at": "<UTC>", "mirrors": [<URL>, ...], "nodes": [...]}`.
    `nodes` are the entries of the desktop's `res/nodes.json` (the nodes.tox.chat fields plus `tier`,
    `asn`, `fast`), in list order. `serial` is the registry's `updated_at` in Unix seconds;
    `expires_at` comes 120 days after `generated_at`. Its signature,
    `khandaq-bootstrap-list.json.sig`, is made by `ssh-keygen -Y sign` with an Ed25519 key in the
    namespace `khandaq-bootstrap-list` (OpenSSH PROTOCOL.sshsig, SHA-512), as the desktop update
    manifest is, with a key of its own.
30. A client takes a fetched list only when the signature verifies with a key compiled into the app;
    the list is at most 256 KiB and the signature at most 4 KiB; `schema` is 1; `serial` is above
    every serial it has verified, the shipped list's counting as verified; `expires_at` is still to
    come by the device clock; the list passes what a client can check alone of
    `scripts/check-bootstrap-nodes.py` (IP literals only, valid keys and ports, at most 512 nodes
    and 8 TCP ports a node, a fast set of at least 8 TCP relays from at least 3 ASNs, no UDP-only node
    offered as a relay); and `mirrors` holds at most 8 `https://` URLs without user info. Otherwise
    the list is dropped whole and the list before it stays.
31. The newest verified list that has not expired replaces the shipped list as the source of the
    passes; the user's own nodes stay as they are. With none, the shipped list. Android writes the
    rows of a fetched list into its tables as a `DEFAULTS_VERSION` change does, and the shipped rows
    come back when it expires. A kept list is verified again at every start.
32. Lists come only from mirrors: those compiled into the app, then those of the newest verified
    list. The compiled set ships empty, and with no mirror the client makes no request at all. The
    first fetch comes 1 to 3 minutes after start, at random; then one a day after a fetch that
    verified, and one 6 hours ± 30 % after one that did not; the mirrors are asked in random order,
    each once a round at most, 30 s each. Requests go through the proxy set in the profile, and an
    unusable proxy (rule 47) means no request. The phones fetch only while the app runs
    anyway: no new background work.
33. A request carries no identifier: a `GET` of the list and of its `.sig` with no query string,
    `User-Agent: Khandaq` without a version, `Accept-Language: *`, `Accept-Encoding: identity`, no
    cookies, no cache validators (`If-None-Match`, `If-Modified-Since`), no redirect followed, in an
    ephemeral session (iOS `NSURLSessionConfiguration.ephemeralSessionConfiguration`, Android an
    `OkHttpClient` without cookie jar or cache). TLS carries the files; the signature is what the
    client trusts. DNS and TLS show a mirror's host name to the network, so D5 should pick names that
    do not say Khandaq.
34. Making and signing. `scripts/generate-bootstrap-list.py` writes the list from the registry into
    `config/bootstrap-list/khandaq-bootstrap-list.json`, the same bytes from the same registry;
    `scripts/sync-all-bootstrap-nodes.py` runs it, so the shipped and the published lists come from
    one registry, and `scripts/check-bootstrap-nodes.py` fails when the committed list is not what
    the generator writes or names other nodes than the shipped lists. The private key is the owner's
    alone: made by him, kept on an encrypted removable volume or a machine that builds nothing, and
    never in the repository, on a build machine or in CI. `scripts/sign-bootstrap-list.sh` is what he
    runs: it prints the nodes added and removed since the list signed before, the serial, the expiry
    and the SHA-256 CI printed for the file, asks for a yes, calls `ssh-keygen -Y sign -f <his key>`
    (refusing a key path inside the repository; ssh-keygen reads the key in place), and checks the
    result with the committed `config/khandaq-bootstrap-list.allowed_signers`. The signature is
    committed beside the list. `scripts/check-bootstrap-list.py` (CI, with `--self-test`) verifies
    it and checks that the key compiled into the three apps is the committed one. The key rotates as
    the update key does (DESKTOP-SIGNING.md, section 5): first a release that trusts the old and the
    new key. The owner puts the two files on the mirrors; a mirror that ships goes into
    [Public endpoints](#public-endpoints).

**Files.** Scripts: new `scripts/generate-bootstrap-list.py`, `scripts/sign-bootstrap-list.sh`,
`scripts/check-bootstrap-list.py`; `scripts/bootstrap_nodes.py` (the renderer and the per-list checks
a client repeats, shared); `scripts/sync-all-bootstrap-nodes.py`; `scripts/check-bootstrap-nodes.py`;
`scripts/test_bootstrap_nodes.py`. Desktop: new `src/net/bootstraplist.{h,cpp}` (fetch, checks,
storage, built like `updatecheck.cpp`, verified with `SshSig::verify` from `src/net/sshsig.cpp`);
`src/net/bootstrapnodeupdater.cpp` (the newest verified list before the shipped one). iOS: new
`objcTox/.../Submanagers/OCTBootstrapList.{h,m}` and `OCTSshSig.{h,m}` (SHA-512 from CommonCrypto,
`crypto_sign_verify_detached` from the libsodium toxcore links); `OCTSubmanagerBootstrapImpl.m`.
Android: new `BootstrapList.java` and `SshSig.java` (`MessageDigest` SHA-512 and the
`khandaq_ed25519_verify` JNI that is already shipped); `BootstrapNodeEntryDB.java`;
`TrifaToxService.java`. **Tests:** one set of vectors made by `ssh-keygen` with a throwaway key
(deleted once they are written) in `scripts/bootstrap_list_vectors.json`, run by
`test/net/sshsig_test.cpp`, `objcTox/Tests/OCTSshSigTests.m` and `SshSigTest.java`: a good list
passes; a flipped bit, another namespace, another key, a lower or equal serial, an expired list, a
list over 256 KiB, a name instead of an IP literal and a fast set from 2 ASNs are each refused; with
no mirror no request is made (a test HTTP stub sees none).

### C6. Group history after a long absence (Android, iOS, desktop)

**Not a 24-hour window.** Today a record is taken up to 200 minutes old and served up to 130
minutes old, in public groups only. Widening both to 24 hours is a bad idea:

- every member online serves every row it holds first-hand to every member that joins, or comes back
  after 10 minutes away (the full serves of `NgcHistoryServeLedger`), so a day is 11 times each full
  serve, times the members online; 130 minutes already made 200 to 370 packets a minute in QA before
  the ledger;
- history goes over the same TCP relays as everything else, and a filtered relay freezes after its
  first 15–20 KB (C2): a day of a busy group freezes the relays it crosses;
- anyone with the ID can join a public group, and would read the day before it came;
- K-01 shows an unsigned row of an author whose key is known as "Author not confirmed" (iOS #342,
  Android 0.2.91; it was refused before), and a member can sign only its own rows, so most rows of a
  day from authors offline now would show "Author not confirmed".

Instead, members who come back catch up on what they missed, and only with rows their authors
signed:

35. A client whose newest row in a public group is more than 130 minutes old sends the request with
    8 more bytes: `magic(6) | 01 | 01 | since(8, big-endian Unix seconds)`, `since` being the time of
    that row less 5 minutes, at most 24 hours back. Its newest row is the newest text or file of the
    group it holds, its own or another's, neither private nor a system line; a client with none
    sends no long form. Old servers read the first 8 bytes only and serve as today: iOS and Android
    check `length >= 8`; the desktop serves the 130 minutes to exactly 8 bytes only, does not answer
    16, and never gets the long form, since it announces no key. A server takes exactly 16 bytes as
    the long form and any other length from 8 on as the plain one; a `since` after its own time as
    the plain one too, and one more than 24 hours back as 24 hours back (`since` is unsigned). The
    long form goes to at most 2 members online at a time whose history-signing key it knows, the
    plain one to the others; when 60 s bring no answer, to the next 2. An answer is a row older than
    130 minutes from a member it asked: a `01 02` whose `02 02` verified, or a `02 53` that verifies,
    stored or already here. A catch-up ends at the first answer, after 3 pairs, or when no such
    member is left; a client starts one in a group at most once in 30 minutes, and once a run for
    one `since`: in a group nobody wrote in, the newest row stays, and `since` with it. It reads that
    row as it sends the plain request, before a member can answer, and looks 10 s on, once for the
    requests that come meanwhile, whether the row is more than 130 minutes old by then: the rows the
    serves of 130 minutes bring within the 10 s do not count (Android from 26.12.2026, iOS from
    27.12.2026, GRP-32). A look that finds no such member to ask keeps the row it read, and a later
    look starts from the older of that row and its own, so the rows that came in between do not
    count either; the row kept goes once a catch-up starts (Android from 26.12.2026, iOS from
    27.12.2026).
36. To the long form a server sends what it serves today and then, of its rows between `since` and
    130 minutes ago, newest first: only rows it can send signed (rule 37); only to a member it saw in
    the group before the row's time (Android `GroupPeerDB.first_join_timestamp`, iOS a first-seen
    time on `OCTGroupMember`); never a private row, one deleted (tombstoned), one edited, or the bytes
    of a file; at most 500 rows and 512 KiB a serve, and one such serve per member per 30 minutes. A
    member it never saw before gets the 130 minutes, as today. A file goes as its signed record
    `02 53` alone, with its tail or without it: at most 64 records and 512 KiB of tails for the 130
    minutes and the long part together, besides the 500 rows and 512 KiB
    (DESIGN-ngc-signed-history-sync.md section 12, rule 4, 22.12.2026).
    The long part holds the rows after `since` that are 130 minutes old or older, the 130 minutes
    holding those younger, each newer than the time the server first saw the asker; as in every
    serve, never a row of the asker's own, a second-hand one, a row of a caption that goes in the
    fields of its file's BEGIN (docs/LARGE-FILES.md section 11.4), or one that ends by auto-delete in
    60 s or less (docs/AUTO-DELETE.md section 8, rule 1). Its 500 rows and 512 KiB are texts and the
    bytes of their `01 02` and `02 02`; the texts stop at the first that would pass either, and its
    files go on after them, under the cap of the records. A long
    form within 20 s of the last serve to that member (Android `NgcHistoryRequestPolicy`, iOS
    `kOCTNgcHistRequestCooldown`), as right after the serve a member gets when it comes back, gets
    the long part alone, under its own 30 minutes; its records take the one cap with those of the
    130 minutes, which do not go again. The cases of rules 35, 36 and 38 are frozen with the long
    request in `ngc_histsync_vectors.py` (DESIGN-ngc-signed-history-sync.md section 9, 23.12.2026).
    Known: Android set `first_join_timestamp` also when a member was muted, or taken from toxcore's
    saved peers, before this device ever saw it; from 23.12.2026 such a member keeps 0 until it is
    seen. A time set that way cannot be told from a seen one and is kept. Known too: for a long part
    Android reads nothing of a member never seen or seen first within the 130 minutes, and else at
    most the 2000 newest rows of text and file after the later of `since` and the member's first
    sight, first-hand and not the asker's own (`NgcHistoryCatchUp.LONG_PART_READ`, 4 times its 500
    texts); of a day with more such rows, those before them do not go, even when the rows these 2000
    leave fill neither the 500 texts nor the 512 KiB. Android keeps the time of the last long part
    for at most 2000 members, once per group each; while all 2000 are within their 30 minutes, any
    other member gets no long part. iOS (23.12.2026) does the same
    (`kOCTNgcHistoryCatchUpLongPartRead`, `kOCTNgcHistoryCatchUpTrackedMembers`) and keeps the first
    sight of a member from Realm schema 57 on: a member it kept before has none until it sees the
    member online, and gets the 130 minutes alone until then. The files of its long part go as their
    signed records, planned with those of the 130 minutes under the one cap (GRP-28,
    `OCTGroupFileRecordPlan`), as Android's go (`GroupFileRecordServer.ofServe`). Its client keeps a
    group's catch-ups by the group's number, as its history sync keeps the rest of a group's state.
37. Live signature, new packet `version 0x02, pktid 0x51`, defined in full in
    DESIGN-ngc-signed-history-sync.md section 11 (22.12.2026), which adds it to its section 5.1: right
    after a text it sends to a group, a signing client sends `magic(6) | 02 | 51 | msg_id(4) |
    ts(8, big-endian) | sig(64)`, 84 bytes, as a lossless custom packet to the group; `sig` is its
    history-signing key's signature over the frozen pre-image of section 4.3, `ts` the time its own
    row of the text holds. A receiver that knows the sender's key and verifies the signature keeps
    `ts` and `sig` on the row it got live from that sender with that `msg_id`; otherwise it keeps
    nothing. A server sends such a row as `02 02` with the author's `ts` and `sig` right before its
    `01 02`, whatever its age: in the serve of 130 minutes too, not only past it (section 11, rule 3),
    and its own rows signed with its own key, as today. Old clients drop `02 51` by its version
    (DESIGN section 5).
38. Records `02 02`, and records `02 53` that are signed and verify, are taken back to 24 hours and 5
    minutes; version 1 records and records `02 53` that are not stay at 200 minutes.
    A record older than 130 minutes never notifies; K-01 and the budget of 5000 rows and 8 MB a group
    a run are unchanged, and a catch-up past the budget keeps the newest rows, since servers send
    newest first.
39. Storage: servers keep their rows as today; the signature adds 72 bytes to a row (Android two new
    columns on `GroupMessage`; iOS two new properties on `OCTMessageText`, in the next Realm schema,
    with the key of the member who relayed a row, DESIGN section 11 rule 5) and 84 bytes to a text on
    the wire.
40. Privacy: the last 130 minutes go to anyone in a public group, as today; older rows only to a
    member who was in the group before them, the member they were written for. The one exception is a
    group whose founder made its history visible to new members (docs/DESIGN-history-new-members.md):
    a new member there gets up to 500 rows of the last 7 days from one member online. A private group
    has a long catch-up of its own (rule 74, 26.12.2026): no 130 minutes, and its rows go only to a
    member seen in the group before them.

**Files.** Android (23.12.2026): `NgcHistoryCatchUp.java` (the rules: the long request read and
written, the long part, the age of a row taken, whom a catch-up asks), `NgcHistoryCatchUpClient.java`
(a client's catch-ups), `HelperGroup.java` (`sync_group_message_history` with its long part, the
request, the rows taken, `first_join_timestamp`), `MainActivity.java` (the long request read, `02 51`
in the public packet callback), `NgcHistoryRequestPolicy.java` (one long part in 30 minutes),
`NgcSignedHistory.java`, `GroupFileRecordClient.java` and `GroupFileRecordServer.java` (the records of
files), sorm `GroupMessage.java`; tests `NgcHistoryCatchUpTest`, `GroupLongCatchUpServeTest`,
`GroupLongCatchUpRequestTest`, `GroupRelayedHistoryTest`, `GroupFileRecordClientTest` and
`GroupMemberDateTest`. iOS (23.12.2026): `OCTNgcHistoryCatchUp.{h,m}` (the same rules, and
`OCTNgcHistoryCatchUpClient`, a client's catch-ups), `OCTNgcGroupHistSync.m` (the long request read
and sent, the long part served, the rows taken, the answer of a catch-up), `OCTRealmManager.m` (the
rows of a long part, the newest row of a group, the first sight of a member; schema 57),
`OCTSubmanagerGroupsImpl.m` (`02 51` after a group text, the long part with the records of its
files, the members online), `OCTGroupFileRecordServer.{h,m}` (the plan of the records of a serve),
`OCTNgcSignedHistory.m`, `OCTNgcHistSig.{h,m}`, the models `OCTMessageText` and `OCTGroupMember`
(`firstSeenDateInterval`); tests `GroupLongCatchUpTests`, `GroupLiveSignatureTests`,
`GroupFileRecordClientTests`, `GroupFileRecordServeTests`, `GroupFileLiveSignatureTests`,
`GroupKnownMembersTests` and `OldProfileMigrationTests`. Desktop, which
only takes history:
`src/model/air/airhistorysync.{h,cpp}` (the long request, 24 hours for `02 02`), `src/core/core.cpp`
(`requestGroupHistory` picks the 2 members; announcements `02 50` into a key directory; `02 02`
verified with `NgcHistSig`; K-01), a new
`src/core/ngchskdirectory.{h,cpp}`; tests `test/model/airhistorysync_test.cpp`,
`test/core/ngchistsig_test.cpp`, `test/core/coregrouptext_test.cpp`. The desktop parses no `02 50` or
`02 02` today; until it does, it keeps 200 minutes of version 1 rows. All three: the frozen vectors
`ngc_histsync_vectors.py` gain `02 51` and the long request.

## Public endpoints

| Endpoint | Config file | Client usage |
|----------|-------------|--------------|
| `https://push.khandaq.org/toxfcm/fcm.php` | `config/khandaq_push.json` | Push wake relay (FCM/APNs) |
| `https://khandaq.org` | `web/` | Website & download links |
| `https://khandaq.org/downloads/khandaq-desktop-update.json` (and `.sig`) | `khandaq-desktop/src/net/updatemanifest.cpp` | Desktop update check: the signed manifest of the latest release, and the downloads it names |

## What Khandaq servers see

The push relay and khandaq.org are the Khandaq-operated servers the apps talk to; the desktop app
talks to khandaq.org only for its update check. Bootstrap is the public Tox DHT, operated by
the community — Khandaq runs none of those nodes.

| Data | Push relay | khandaq.org (desktop update check) |
|------|------------|------------------------------------|
| Tox public keys | Optional sender key only (`&from=`, 64 hex) | No |
| IP addresses | Yes (HTTP access logs) | Yes, as for any visit to the site (the proxy's, if one is set in the app) |
| Message content | **No** | **No** |
| FCM/APNs device token | Yes (query parameter `id=`) | No |

## Desktop update check

From the first desktop release built with `UPDATE_CHECK=ON` (the release after 0.2.65). Android
and iOS are updated by their stores. A release build on Windows, macOS or Linux (deb or portable
folder) asks khandaq.org whether a newer release is out:

- **When:** 1 to 3 minutes after it starts, at random, then whenever a day has passed since the last
  check that went through (it looks hourly). Check for updates in Settings, About asks at once.
- **What:** `GET https://khandaq.org/downloads/khandaq-desktop-update.json` and its `.sig`, at most
  64 KiB and 4 KiB, 30 s each. `User-Agent: Khandaq` without a version, `Accept-Language: *`,
  `Accept-Encoding: identity`; no cookies, no identifiers, no redirect followed. Through the proxy
  set in the profile; an unusable proxy ([rule 47](#a-proxy-that-cannot-be-used)) means no request at all.
- **Trust:** the manifest counts only once the release key's signature (SSHSIG, namespace
  `khandaq-desktop-update`) verifies with the key compiled into the app; see
  [DESKTOP-SIGNING.md](DESKTOP-SIGNING.md#5-the-desktop-update-manifest).
- **Download:** only when the person presses Update: the one file the manifest names for that
  platform, from the same folder, refused unless its size and SHA-256 are the signed ones.
- **Off:** the Check for updates switch in Settings, About. Development and nightly builds never
  check; Flatpak, Snap and AppImage copies are left to what installed them.

## Auditing

1. Inspect `config/khandaq_push.json`.
2. Search client code for the hardcoded push URL (`push.khandaq.org`) — there is no Khandaq
   bootstrap URL anymore; the bootstrap node lists are the public Tox DHT.
3. Build from source and verify the same endpoint is used.
4. Search the desktop code for `khandaq-desktop-update.json` (`src/net/updatemanifest.cpp`): the
   update check's one address. Downloads are resolved beside it.

Raw VPS IPs and internal ops logs are **not** published in this repository.
