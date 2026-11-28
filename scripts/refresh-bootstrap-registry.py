#!/usr/bin/env python3
"""Refresh the public nodes of config/khandaq_bootstrap_nodes.json from a nodes.tox.chat scan.

KHANDAQ (network, RU 2026-11). For every node of the public scan the registry records:
- its addresses as IP literals. A hostname is resolved here, once, over DNS-over-HTTPS (two resolvers;
  where both answer, only what they agree on), and kept only as a label: clients must not resolve names
  on the tox thread, and a name is one more thing a filtering resolver can take away;
- its ASN, AS name and the country its address block is registered in (whois.cymru.com);
- its tier: `ru` when the address block is registered in RU (domestic traffic, no border filtering),
  `hosting` when the ASN is one of selection_policy.hosting_asns (large hosters, filtered as a whole),
  `other` for everything else;
- UDP and TCP status and the TCP ports at the scan, the ports in the order clients try them.

A node that answered neither UDP nor TCP stays in the registry marked `down`; one that answered but has
no usable global address is marked `no-address`. Neither reaches any list.

    scripts/refresh-bootstrap-registry.py                # fetch nodes.tox.chat, resolve, look up ASNs
    scripts/refresh-bootstrap-registry.py --input FILE   # the same from a scan downloaded beforehand
    scripts/refresh-bootstrap-registry.py --dry-run      # print the result, write nothing

Then scripts/sync-all-bootstrap-nodes.py writes the four lists and scripts/check-bootstrap-nodes.py
checks them; the gate fails once the scan is more than 90 days old.
"""
from __future__ import annotations

import argparse
import ipaddress
import json
import re
import socket
import sys
import time
import urllib.parse
import urllib.request
from collections import Counter
from collections.abc import Callable
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bootstrap_nodes as bn  # noqa: E402

DEFAULT_SOURCE = "https://nodes.tox.chat/json"
CYMRU = ("whois.cymru.com", 43)
DOH_RESOLVERS = (
    "https://cloudflare-dns.com/dns-query?name={name}&type={type}",
    "https://dns.google/resolve?name={name}&type={type}",
)
MAX_DOH_BYTES = 64 * 1024
MAX_RESPONSE_BYTES = 2 * 1024 * 1024
NETWORK_TIMEOUT = 30
MAX_TEXT = 256  # toxcore caps a node's MOTD at 256 bytes; nothing longer is legitimate
_EMPTY = ("", "-", "NONE")
_HOSTNAME_RE = re.compile(r"(?=.{1,253}$)([A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+[A-Za-z]{2,63}")


def _iso(ts: int) -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(ts))


def fetch(url: str) -> bytes:
    if not url.startswith("https://"):
        raise SystemExit(f"refusing to fetch the scan over anything but https: {url}")
    request = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0", "Accept": "application/json"})
    with urllib.request.urlopen(request, timeout=NETWORK_TIMEOUT) as response:
        body = response.read(MAX_RESPONSE_BYTES + 1)
    if len(body) > MAX_RESPONSE_BYTES:
        raise SystemExit(f"{url}: the scan is larger than {MAX_RESPONSE_BYTES} bytes")
    return body


def hostname_of(value: str) -> str | None:
    """The hostname in an address field of the scan; None for an IP literal or no address."""
    value = value.strip()
    if value.upper() in _EMPTY:
        return None
    try:
        ipaddress.ip_address(value)
        return None
    except ValueError:
        pass
    value = value.rstrip(".").lower()
    return value if _HOSTNAME_RE.fullmatch(value) else None


def _literal_of_family(value: str, version: int) -> str | None:
    literal = bn.ip_literal(value)
    return literal if literal and ipaddress.ip_address(literal).version == version else None


def scan_nodes(scan: object) -> tuple[int, int, list[dict]]:
    """(last_scan, last_refresh, nodes) of a nodes.tox.chat scan, every field type-checked."""
    if not isinstance(scan, dict):
        raise SystemExit("the scan is not a JSON object")
    times = []
    for name in ("last_scan", "last_refresh"):
        value = scan.get(name)
        if not isinstance(value, int) or isinstance(value, bool) or value <= 0:
            raise SystemExit(f"the scan's {name} is not a Unix time: {value!r}")
        times.append(value)
    raw_nodes = scan.get("nodes")
    if not isinstance(raw_nodes, list) or not raw_nodes:
        raise SystemExit("the scan has no nodes")
    nodes, seen = [], set()
    for i, raw in enumerate(raw_nodes):
        if not isinstance(raw, dict):
            print(f"warning: scan node {i} is not an object, skipped", file=sys.stderr)
            continue
        key = str(raw.get("public_key", "")).upper()
        port = raw.get("port")
        if not re.fullmatch(r"[0-9A-F]{64}", key) or not bn.is_port(port):
            print(f"warning: scan node {i} has no valid public_key or port, skipped", file=sys.stderr)
            continue
        if key in seen:
            print(f"warning: scan node {i} ({key[:16]}...) is in the scan twice, the first kept", file=sys.stderr)
            continue
        seen.add(key)
        text = {name: str(raw.get(name) or "")[:MAX_TEXT]
                for name in ("ipv4", "ipv6", "maintainer", "location", "version", "motd")}
        tcp_ports = raw.get("tcp_ports")
        last_ping = raw.get("last_ping")
        if not isinstance(last_ping, int) or isinstance(last_ping, bool) or last_ping < 0:
            last_ping = 0
        nodes.append({
            **text,
            "public_key": key,
            "port": port,
            "tcp_ports": list(bn.order_tcp_ports(tcp_ports if isinstance(tcp_ports, list) else [])),
            "status_udp": raw.get("status_udp") is True,
            "status_tcp": raw.get("status_tcp") is True,
            "last_ping": last_ping,
        })
    return times[0], times[1], nodes


def doh_answers(template: str, host: str, rtype: str) -> set[str] | None:
    """The A or AAAA literals one DNS-over-HTTPS JSON resolver gives for `host`; None if it did not answer."""
    url = template.format(name=urllib.parse.quote(host, safe=""), type=rtype)
    request = urllib.request.Request(url, headers={"Accept": "application/dns-json", "User-Agent": "Mozilla/5.0"})
    try:
        with urllib.request.urlopen(request, timeout=NETWORK_TIMEOUT) as response:
            data = json.loads(response.read(MAX_DOH_BYTES))
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict) or data.get("Status") not in (0, 3):  # NOERROR, NXDOMAIN
        return None
    version, record_type = (4, 1) if rtype == "A" else (6, 28)
    answers = data.get("Answer") or []
    return {literal for record in answers if isinstance(record, dict) and record.get("type") == record_type
            and (literal := _literal_of_family(str(record.get("data", "")), version))}


def resolve(host: str) -> tuple[str | None, str | None]:
    """The lowest global IPv4 and IPv6 literal `host` has, by DNS over HTTPS.

    When both resolvers answer, only the addresses they agree on are used; when neither does, the refresh
    stops. Not the system resolver: on the network this was written on it answered a dynamic-DNS name the
    ISP blocks with the ISP's own address, and the registry would have shipped that as a TCP relay.
    """
    picked: list[str | None] = []
    for rtype in ("A", "AAAA"):
        answers = [a for a in (doh_answers(t, host, rtype) for t in DOH_RESOLVERS) if a is not None]
        if not answers:
            raise SystemExit(f"no DNS-over-HTTPS resolver answered {rtype} for {host}; retry")
        agreed = set.intersection(*answers)
        if len(answers) > 1 and answers[0] != answers[1]:
            print(f"warning: the resolvers disagree on {rtype} for {host}: {sorted(answers[0])} vs "
                  f"{sorted(answers[1])}; only {sorted(agreed) or 'nothing'} is used", file=sys.stderr)
        picked.append(min(agreed, key=lambda a: int(ipaddress.ip_address(a))) if agreed else None)
    return picked[0], picked[1]


def parse_cymru(text: str) -> dict[str, tuple[int | None, str, str]]:
    """Address -> (ASN or None, country of the address block, AS name), from whois.cymru.com bulk verbose."""
    out: dict[str, tuple[int | None, str, str]] = {}
    for line in text.splitlines():
        fields = [f.strip() for f in line.split("|")]
        if len(fields) < 7:
            continue
        literal = bn.ip_literal(fields[1])
        if literal is None:
            continue
        cc = fields[3].upper()
        out[literal] = (int(fields[0]) if fields[0].isdigit() else None,
                        cc if re.fullmatch(r"[A-Z]{2}", cc) else "",
                        "|".join(fields[6:]).strip()[:MAX_TEXT])
    return out


def lookup_asns(addresses: list[str]) -> dict[str, tuple[int | None, str, str]]:
    if not addresses:
        return {}
    query = "begin\nverbose\n" + "\n".join(addresses) + "\nend\n"
    chunks: list[bytes] = []
    with socket.create_connection(CYMRU, timeout=NETWORK_TIMEOUT) as conn:
        conn.sendall(query.encode("ascii"))
        while chunk := conn.recv(65536):
            chunks.append(chunk)
            if sum(map(len, chunks)) > MAX_RESPONSE_BYTES:
                raise SystemExit("whois.cymru.com answered more than expected; giving up")
    return parse_cymru(b"".join(chunks).decode("utf-8", "replace"))


def tier_of(asn: int | None, cc: str, hosting_asns: dict[str, str]) -> str | None:
    if asn is None:
        return None
    if cc == "RU":
        return "ru"
    return "hosting" if str(asn) in hosting_asns else "other"


def _hosting_asns(registry: dict) -> dict[str, str]:
    policy = registry.get("selection_policy")
    hosting = policy.get("hosting_asns") if isinstance(policy, dict) else None
    if not isinstance(hosting, dict) or not hosting or not all(
            isinstance(k, str) and k.isdigit() and isinstance(v, str) for k, v in hosting.items()):
        raise SystemExit("selection_policy.hosting_asns must map AS numbers (strings) to names")
    return hosting


def refresh(registry: dict, scan: object, source: str, now: int,
            resolve_host: Callable[[str], tuple[str | None, str | None]] = resolve,
            lookup: Callable[[list[str]], dict[str, tuple[int | None, str, str]]] = lookup_asns) -> dict:
    """`registry` with its public nodes and public_scan replaced from `scan`; everything else kept."""
    hosting = _hosting_asns(registry)
    last_scan, last_refresh, nodes = scan_nodes(scan)
    hostnames = sorted({h for n in nodes for h in (hostname_of(n["ipv4"]), hostname_of(n["ipv6"])) if h})
    resolved = {host: resolve_host(host) for host in hostnames}

    addressed = []
    for node in nodes:
        ipv4, ipv6 = _literal_of_family(node["ipv4"], 4), _literal_of_family(node["ipv6"], 6)
        name4, name6 = hostname_of(node["ipv4"]), hostname_of(node["ipv6"])
        if name4:
            ipv4 = resolved[name4][0]
        if name6:
            ipv6 = resolved[name6][1]
        addressed.append((node, name4 or name6, ipv4, ipv6))
    asns = lookup(sorted({a for _n, _h, v4, v6 in addressed for a in (v4, v6) if a},
                         key=lambda a: (ipaddress.ip_address(a).version, int(ipaddress.ip_address(a)))))

    entries = []
    for node, hostname, ipv4, ipv6 in addressed:
        primary = ipv4 or ipv6
        asn, cc, as_name = asns.get(primary, (None, "", "")) if primary else (None, "", "")
        answered = node["status_udp"] or node["status_tcp"]
        if answered and primary and asn is None:
            raise SystemExit(f"whois.cymru.com gave no ASN for {primary} ({node['public_key'][:16]}...); "
                             f"retry, or the node cannot be tiered")
        entries.append({
            "public_key": node["public_key"],
            "hostname": hostname,
            "ipv4": ipv4 or bn.NO_ADDRESS,
            "ipv6": ipv6 or bn.NO_ADDRESS,
            "port": node["port"],
            "tcp_ports": node["tcp_ports"],
            "status_udp": node["status_udp"],
            "status_tcp": node["status_tcp"],
            "state": "down" if not answered else ("up" if primary else "no-address"),
            "asn": asn,
            "as_name": as_name or None,
            "prefix_cc": cc or None,
            "tier": tier_of(asn, cc, hosting),
            "last_scan": last_scan,
            "last_ping": node["last_ping"],
            "maintainer": node["maintainer"],
            "location": node["location"],
            "version": node["version"],
            "motd": node["motd"],
        })

    out: dict = {}
    for name in ("schema_version", "updated_at", "description", "sources"):
        if name in registry:
            out[name] = registry[name]
    out["schema_version"] = 2
    out["updated_at"] = _iso(now)
    out["public_scan"] = {
        "source": source,
        "last_scan": last_scan,
        "last_scan_utc": _iso(last_scan),
        "last_refresh": last_refresh,
        "refreshed_at": _iso(now),
        "addresses": "hostnames resolved once at refresh over DNS-over-HTTPS (cloudflare-dns.com and dns.google; "
                     "where both answer, only what they agree on); the name is kept in hostname",
        "asn_source": "whois.cymru.com bulk verbose: AS, country of the address block, AS name",
    }
    out["khandaq_owned_nodes"] = registry.get("khandaq_owned_nodes", [])
    out["public_bootstrap_nodes"] = entries
    for name, value in registry.items():
        out.setdefault(name, value)

    # The registry is read back exactly as the generators read it: a refresh that would not generate
    # fails here, not in the next sync. The listed nodes are then stored in list order, the rest after.
    order = {n.public_key: i for i, n in enumerate(bn.listed_nodes(out))}
    bn.fast_set(bn.listed_nodes(out))
    rank = {"up": 0, "no-address": 1, "down": 2}
    entries.sort(key=lambda e: (rank[e["state"]], order.get(e["public_key"], 0), e["public_key"]))
    return out


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--input", type=Path, help="a nodes.tox.chat scan downloaded beforehand")
    parser.add_argument("--dry-run", action="store_true", help="print the result, write nothing")
    args = parser.parse_args(argv)

    path = bn.ROOT / bn.REGISTRY_REL
    registry = bn.load_registry(path)
    source = (registry.get("sources") or {}).get("public_registry") or DEFAULT_SOURCE
    raw = args.input.read_bytes() if args.input else fetch(source)
    try:
        scan = json.loads(raw)
        refreshed = refresh(registry, scan, source, int(time.time()))
    except bn.RegistryError as e:
        print(f"error: the refreshed registry would not generate: {e}", file=sys.stderr)
        return 1
    except ValueError as e:
        print(f"error: the scan is not JSON: {e}", file=sys.stderr)
        return 1

    nodes = bn.listed_nodes(refreshed)
    states = Counter(e["state"] for e in refreshed["public_bootstrap_nodes"])
    print(f"scan {refreshed['public_scan']['last_scan_utc']}: " +
          ", ".join(f"{states[s]} {s}" for s in bn.STATES))
    for line in bn.describe(nodes, bn.fast_set(nodes)):
        print("  " + line)
    if args.dry_run:
        print("dry run: registry not written")
        return 0
    path.write_text(json.dumps(refreshed, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {bn.REGISTRY_REL}; now run scripts/sync-all-bootstrap-nodes.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
