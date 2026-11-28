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

       │ wake only (no message body)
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
    toxcore reconnects it to the same address, so "connected" alone proves nothing.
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
frozen relay is between reconnects, the network changes or the app restarts. Wave 2 needs a native
call that drops relays carrying no traffic (or frees their onion slots), on every platform.

Android seeds its tables only when they are empty, so an existing install keeps the list it was
first seeded with. `DEFAULTS_VERSION` rises whenever the generator changes a seed row: an install
that stored a different version re-seeds both default tables, and leaves the custom bootstrap
settings (`PREF_KEY_CUSTOM_BOOTSTRAP_*`) as they are.

**Refreshing**, at least every 90 days (the gate fails after that): run
`python3 scripts/refresh-bootstrap-registry.py` (it reaches nodes.tox.chat, cloudflare-dns.com,
dns.google and whois.cymru.com), review the node set it prints, then run
`python3 scripts/sync-all-bootstrap-nodes.py`, `python3 scripts/check-bootstrap-nodes.py` and the
tests.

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
  check that went through (it looks hourly). Check now in Settings, About asks at once.
- **What:** `GET https://khandaq.org/downloads/khandaq-desktop-update.json` and its `.sig`, at most
  64 KiB and 4 KiB, 30 s each. `User-Agent: Khandaq` without a version, `Accept-Language: *`,
  `Accept-Encoding: identity`; no cookies, no identifiers, no redirect followed. Through the proxy
  set in the profile; a proxy without an address or port means no request at all.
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
