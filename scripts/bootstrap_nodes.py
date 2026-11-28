"""The Khandaq bootstrap registry, and the four client lists made from it.

KHANDAQ (network, RU 2026-11). `config/khandaq_bootstrap_nodes.json` holds every public Tox bootstrap
node of the last nodes.tox.chat scan, with its addresses as IP literals, its ASN and its tier. Four lists
reach users and are written from it, never by hand:

- desktop  khandaq-desktop/res/nodes.json
- iOS      khandaq-ios/local_pod_repo/objcTox/Classes/Public/Manager/nodes.json
- aTox     khandaq-android/atox/src/main/res/raw/nodes.json
- TRIfA    the seed rows and the generated constants of BootstrapNodeEntryDB.java

This module is the one place that decides which nodes are listed, in which order, and which of them make
the fast set: scripts/sync-*-bootstrap-nodes.py write what it renders, scripts/check-bootstrap-nodes.py
holds the files to it, scripts/refresh-bootstrap-registry.py fills the registry it reads. What the
platforms do with the lists is docs/NETWORK.md, "Bootstrap list, tiers and the fast set".
"""
from __future__ import annotations

import ipaddress
import json
import re
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REGISTRY_REL = "config/khandaq_bootstrap_nodes.json"

# List order: domestic RU first (no border filtering on the way), then networks that are not large
# hosting, then the large hosters whose ASNs Russian filtering throttles or blocks as a whole.
TIERS = ("ru", "other", "hosting")
DOMESTIC_TIERS = ("ru", "other")
# TCP ports in the order a client tries them; ports a node offers beyond these follow, ascending.
PREFERRED_TCP_PORTS = (443, 3389, 33445)
FAST_SET_SIZE = 8
FAST_SET_MAX_PER_ASN = 2
FAST_SET_MIN_ASNS = 3
MAX_SCAN_AGE_DAYS = 90
NO_ADDRESS = "-"
STATES = ("up", "down", "no-address")

_GLOBAL_UNICAST_V6 = ipaddress.ip_network("2000::/3")
_KEY_RE = re.compile(r"[0-9A-F]{64}")


class RegistryError(ValueError):
    """The registry or a list cannot be used as it is; the message says what to change."""


def ip_literal(value: object) -> str | None:
    """`value` as a normalized, globally routable unicast IP literal; None for anything else."""
    if not isinstance(value, str):
        return None
    try:
        ip = ipaddress.ip_address(value.strip())
    except ValueError:
        return None
    if ip.is_multicast or ip.is_reserved or not ip.is_global:
        return None
    # Python 3.13 calls 200::/7 (Yggdrasil overlay addresses) global, so global unicast is spelled out.
    if ip.version == 6 and (ip.ipv4_mapped is not None or ip not in _GLOBAL_UNICAST_V6):
        return None
    return ip.compressed


def order_tcp_ports(ports: object) -> tuple[int, ...]:
    """The TCP ports a node offers, in the order clients try them: 443, 3389, 33445, then the rest."""
    offered = sorted({p for p in (ports or ()) if is_port(p)})
    preferred = [p for p in PREFERRED_TCP_PORTS if p in offered]
    return tuple(preferred + [p for p in offered if p not in PREFERRED_TCP_PORTS])


def _is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def is_port(value: object) -> bool:
    return _is_int(value) and 1 <= value <= 65535


@dataclass(frozen=True)
class Node:
    """A node the registry marks up at the last scan."""

    public_key: str
    ipv4: str | None
    ipv6: str | None
    port: int
    tcp_ports: tuple[int, ...]
    status_udp: bool
    status_tcp: bool
    tier: str
    asn: int
    maintainer: str
    location: str
    version: str
    motd: str
    last_ping: int

    @property
    def relay_ports(self) -> tuple[int, ...]:
        """Ports a client may use this node as a TCP relay on: none unless TCP answered at the scan."""
        return self.tcp_ports if self.status_tcp else ()

    @property
    def is_relay(self) -> bool:
        return bool(self.relay_ports)

    @property
    def addresses(self) -> tuple[str, ...]:
        return tuple(a for a in (self.ipv4, self.ipv6) if a)


def load_registry(path: Path) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise RegistryError("the registry is not a JSON object")
    return data


def scan_times(registry: dict) -> tuple[int, int]:
    """(last_scan, last_refresh) of the nodes.tox.chat scan the registry was refreshed from."""
    scan = registry.get("public_scan")
    if not isinstance(scan, dict):
        raise RegistryError("no public_scan block: run scripts/refresh-bootstrap-registry.py")
    times = []
    for name in ("last_scan", "last_refresh"):
        value = scan.get(name)
        if not _is_int(value) or value <= 0:
            raise RegistryError(f"public_scan.{name} must be a positive Unix time, not {value!r}")
        times.append(value)
    return times[0], times[1]


def retired_keys(registry: dict) -> dict[str, str]:
    """Key -> host of every Khandaq-owned node the registry no longer marks active."""
    return {str(n.get("public_key", "")).upper(): str(n.get("host", "?"))
            for n in registry.get("khandaq_owned_nodes", []) or []
            if isinstance(n, dict) and n.get("status", "active") != "active"}


def _text(entry: dict, name: str, where: str) -> str:
    value = entry.get(name, "")
    if not isinstance(value, str):
        raise RegistryError(f"{where}.{name} must be a string, not {value!r}")
    return value


def _node_of(entry: dict, where: str, last_scan: int) -> Node:
    key = entry.get("public_key")
    if not isinstance(key, str) or not _KEY_RE.fullmatch(key):
        raise RegistryError(f"{where}: public_key must be 64 upper-case hex digits, not {key!r}")
    addresses = {}
    for family in ("ipv4", "ipv6"):
        raw = entry.get(family, NO_ADDRESS)
        literal = ip_literal(raw)
        if raw not in (NO_ADDRESS, None) and literal != raw:
            raise RegistryError(f"{where}.{family} must be a normalized global IP literal or \"-\", not {raw!r}")
        if literal is not None and ipaddress.ip_address(literal).version != int(family[-1]):
            raise RegistryError(f"{where}.{family} holds an address of the other family: {raw!r}")
        addresses[family] = literal
    if not addresses["ipv4"] and not addresses["ipv6"]:
        raise RegistryError(f"{where} is up but has no address: mark it no-address")
    port = entry.get("port")
    if not is_port(port):
        raise RegistryError(f"{where}.port must be a port number, not {port!r}")
    raw_ports = entry.get("tcp_ports")
    if not isinstance(raw_ports, list) or not all(is_port(p) for p in raw_ports):
        raise RegistryError(f"{where}.tcp_ports must be a list of port numbers, not {raw_ports!r}")
    tcp_ports = order_tcp_ports(raw_ports)
    if list(tcp_ports) != raw_ports:
        raise RegistryError(f"{where}.tcp_ports must be {list(tcp_ports)} (443, 3389, 33445, then the rest)")
    status_udp, status_tcp = entry.get("status_udp"), entry.get("status_tcp")
    if not isinstance(status_udp, bool) or not isinstance(status_tcp, bool):
        raise RegistryError(f"{where}: status_udp and status_tcp must be true or false")
    if not (status_udp or status_tcp):
        raise RegistryError(f"{where} is marked up, but neither UDP nor TCP answered: mark it down")
    tier = entry.get("tier")
    if tier not in TIERS:
        raise RegistryError(f"{where}.tier must be one of {', '.join(TIERS)}, not {tier!r}")
    asn = entry.get("asn")
    if not _is_int(asn) or asn <= 0:
        raise RegistryError(f"{where}.asn must be a positive AS number, not {asn!r}")
    last_ping = entry.get("last_ping", 0)
    if not _is_int(last_ping) or last_ping < 0:
        raise RegistryError(f"{where}.last_ping must be a Unix time or 0, not {last_ping!r}")
    return Node(
        public_key=key, ipv4=addresses["ipv4"], ipv6=addresses["ipv6"], port=port, tcp_ports=tcp_ports,
        status_udp=status_udp, status_tcp=status_tcp, tier=tier, asn=asn,
        maintainer=_text(entry, "maintainer", where), location=_text(entry, "location", where),
        version=_text(entry, "version", where), motd=_text(entry, "motd", where),
        # iOS drops a node whose last_ping is 0 (addPredefinedNodes), so a listed node never has one.
        last_ping=last_ping or last_scan,
    )


def listed_nodes(registry: dict) -> list[Node]:
    """Every node the registry marks up, validated, in list order."""
    last_scan, _ = scan_times(registry)
    entries = registry.get("public_bootstrap_nodes")
    if not isinstance(entries, list):
        raise RegistryError("public_bootstrap_nodes must be a list")
    retired = retired_keys(registry)
    nodes: list[Node] = []
    seen: set[str] = set()
    for i, entry in enumerate(entries):
        where = f"public_bootstrap_nodes[{i}]"
        if not isinstance(entry, dict) or entry.get("state") not in STATES:
            raise RegistryError(f"{where}.state must be one of {', '.join(STATES)}")
        if entry["state"] != "up":
            continue
        node = _node_of(entry, where, last_scan)
        if node.public_key in seen:
            raise RegistryError(f"{where}: {node.public_key[:16]}... is in the registry twice")
        if node.public_key in retired:
            raise RegistryError(f"{where}: {node.public_key[:16]}... is a retired Khandaq anchor")
        seen.add(node.public_key)
        nodes.append(node)
    if not nodes:
        raise RegistryError("no node is up: the lists would be empty")
    return list_order(nodes)


def _capability_rank(node: Node) -> int:
    """UDP and TCP first, TCP alone next (a relay), UDP alone last (bootstrap only)."""
    if node.is_relay:
        return 0 if node.status_udp else 1
    return 2


def _address_rank(node: Node) -> tuple[int, int, str]:
    first = node.ipv4 or node.ipv6 or ""
    return (0 if node.ipv4 else 1, int(ipaddress.ip_address(first)), node.public_key)


def list_order(nodes: list[Node]) -> list[Node]:
    """Tier by tier; inside a tier by capability, then 443 first, then one node per ASN in turn.

    The turn-taking keeps the head of each tier spread over ASNs, so the first relays a client adds do
    not share one network. Deterministic: the same registry always gives the same order.
    """
    ordered: list[Node] = []
    for tier in TIERS:
        group = sorted((n for n in nodes if n.tier == tier),
                       key=lambda n: (_capability_rank(n), 443 not in n.relay_ports, _address_rank(n)))
        turn: dict[str, int] = {}
        per_asn: Counter[int] = Counter()
        for node in group:
            turn[node.public_key] = per_asn[node.asn]
            per_asn[node.asn] += 1
        ordered += sorted(group, key=lambda n: (_capability_rank(n), 443 not in n.relay_ports,
                                                turn[n.public_key], _address_rank(n)))
    return ordered


def fast_set(nodes: list[Node]) -> list[Node]:
    """The first FAST_SET_SIZE relays with an IPv4 address in list order, at most 2 per ASN.

    A relay needs TCP ports, so a UDP-only node is never in it; IPv4 because the fast set is what a cold
    start tries first, and an IPv6-only node is unreachable from most mobile networks.
    """
    picked: list[Node] = []
    per_asn: Counter[int] = Counter()
    for node in nodes:
        if not node.is_relay or not node.ipv4 or per_asn[node.asn] >= FAST_SET_MAX_PER_ASN:
            continue
        picked.append(node)
        per_asn[node.asn] += 1
        if len(picked) == FAST_SET_SIZE:
            break
    if len(picked) < FAST_SET_SIZE or len(per_asn) < FAST_SET_MIN_ASNS:
        raise RegistryError(
            f"the fast set needs {FAST_SET_SIZE} TCP relays with IPv4 from at least {FAST_SET_MIN_ASNS} "
            f"ASNs (at most {FAST_SET_MAX_PER_ASN} each); the registry gives {len(picked)} from "
            f"{len(per_asn)} ASNs")
    return picked


def describe(nodes: list[Node], fast: list[Node]) -> list[str]:
    """One line per listed node, in list order, for the scripts' output."""
    fast_keys = {n.public_key for n in fast}
    lines = []
    for node in nodes:
        ports = ",".join(str(p) for p in node.relay_ports) or "-"
        lines.append(f"{node.tier:<7} {'fast' if node.public_key in fast_keys else '    '} "
                     f"{'UDP' if node.status_udp else '   '} {'TCP' if node.is_relay else '   '} "
                     f"AS{node.asn:<7} udp {node.port:<5} tcp {ports:<16} {' '.join(node.addresses)}")
    return lines


# ---- nodes.json lists ---------------------------------------------------------------------------------
#
# Each list keeps its own schema and adds "tier", "asn" and "fast" to every node. All three readers look
# fields up by name and never walk a node's keys, so a key they do not know is never read:
# - desktop  bootstrapnodeupdater.cpp jsonNodeToDhtServer(): checks and reads NodeFields::neededFields by
#            name; createExampleBootstrapNodesFile() re-serializes those fields alone;
# - iOS      OCTSubmanagerBootstrapImpl.m addPredefinedNodes: six subscripts by name;
# - aTox     domain/.../BootstrapNodeJsonParser.kt parse(): org.json getters by name.

NODES_JSON_FIELDS = ("ipv4", "ipv6", "port", "tcp_ports", "public_key", "maintainer", "location",
                     "status_udp", "status_tcp", "version", "motd", "last_ping")
IOS_FIELDS = ("ipv4", "ipv6", "port", "tcp_ports", "public_key", "maintainer", "location",
              "status_udp", "status_tcp", "last_ping")
ADDED_FIELDS = ("tier", "asn", "fast")


@dataclass(frozen=True)
class JsonList:
    label: str
    rel: str
    fields: tuple[str, ...]
    top_level: tuple[tuple[str, str], ...]  # constants between last_refresh and nodes
    indent: int


JSON_LISTS = (
    JsonList("aTox (Android)", "khandaq-android/atox/src/main/res/raw/nodes.json", NODES_JSON_FIELDS, (), 2),
    JsonList("desktop", "khandaq-desktop/res/nodes.json", NODES_JSON_FIELDS, (), 2),
    JsonList("iOS", "khandaq-ios/local_pod_repo/objcTox/Classes/Public/Manager/nodes.json", IOS_FIELDS,
             (("version", "2"),), 4),
)


def json_entry(node: Node, fields: tuple[str, ...], fast: bool) -> dict:
    values = {
        "ipv4": node.ipv4 or NO_ADDRESS,
        "ipv6": node.ipv6 or NO_ADDRESS,
        "port": node.port,
        "tcp_ports": list(node.relay_ports),
        "public_key": node.public_key,
        "maintainer": node.maintainer,
        "location": node.location,
        "status_udp": node.status_udp,
        # Never true without ports: the desktop picks a port with `rand() % ports.size()`.
        "status_tcp": node.is_relay,
        "version": node.version,
        "motd": node.motd,
        "last_ping": node.last_ping,
    }
    entry = {name: values[name] for name in fields}
    entry.update(tier=node.tier, asn=node.asn, fast=fast)
    return entry


def render_json_list(target: JsonList, times: tuple[int, int], nodes: list[Node], fast: list[Node]) -> str:
    fast_keys = {n.public_key for n in fast}
    data: dict = {"last_scan": times[0], "last_refresh": times[1]}
    data.update(target.top_level)
    data["nodes"] = [json_entry(n, target.fields, n.public_key in fast_keys) for n in nodes]
    return json.dumps(data, indent=target.indent) + "\n"


# ---- TRIfA BootstrapNodeEntryDB.java ------------------------------------------------------------------

JAVA_LABEL = "TRIfA (Android)"
JAVA_REL = ("khandaq-android-trifa/android-refimpl-app/app/src/main/java/com/zoffcc/applications/trifa/"
            "BootstrapNodeEntryDB.java")
JAVA_METHODS = {True: "insert_default_udp_nodes_into_db", False: "insert_default_tcprelay_nodes_into_db"}
JAVA_NOTES = {
    True: "// Self-hosted bootstrap*.khandaq.org nodes removed: rely on the proven public Tox DHT below.",
    False: "// Self-hosted bootstrap*.khandaq.org TCP relays removed: rely on the proven public Tox relays below.",
}
JAVA_GENERATED_NOTE = (
    "// Written by scripts/sync-android-bootstrap-nodes.py from config/khandaq_bootstrap_nodes.json, in list",
    "// order (docs/NETWORK.md). Change the registry and run the script: a row edited here fails the gate.",
)
JAVA_BLOCK_BEGIN = "    // @generated-bootstrap-defaults:begin"
JAVA_BLOCK_END = "    // @generated-bootstrap-defaults:end"
JAVA_BLOCK_ANCHOR = f"    public static void {JAVA_METHODS[True]}()"
JAVA_VERSION_RE = re.compile(r"public static final int DEFAULTS_VERSION = (\d+);")
JAVA_ROW_RE = re.compile(r'n = BootstrapNodeEntryDB_\((true|false), num_, "([^"]*)",(\d+),"([0-9A-Fa-f]{64})"\);'
                         r"insert_node_into_db_real\(n\);num_\+\+;")


def _java_row(udp: bool, address: str, port: int, key: str) -> str:
    return (f'        n = BootstrapNodeEntryDB_({"true" if udp else "false"}, num_, "{address}",{port},"{key}");'
            f"insert_node_into_db_real(n);num_++;")


def java_seed_rows(nodes: list[Node], udp: bool) -> list[str]:
    """The seed rows of one table: UDP bootstrap nodes, or TCP relays one row per address and port."""
    rows = []
    for node in nodes:
        if udp:
            if node.status_udp:
                rows += [_java_row(True, address, node.port, node.public_key) for address in node.addresses]
        else:
            rows += [_java_row(False, address, port, node.public_key)
                     for address in node.addresses for port in node.relay_ports]
    return rows


def _java_method_pattern(method: str) -> re.Pattern[str]:
    return re.compile(rf"(public static void {method}\(\)\s*\{{.*?// @formatter:off\n)(.*?)(\n\s*// @formatter:on)",
                      re.DOTALL)


def java_method_rows(src: str, udp: bool) -> list[str]:
    match = _java_method_pattern(JAVA_METHODS[udp]).search(src)
    if match is None:
        raise RegistryError(f"{JAVA_METHODS[udp]}() with its @formatter:off/on block is not in the file")
    return [line.strip() for line in match.group(2).splitlines() if JAVA_ROW_RE.search(line)]


def java_defaults_version(src: str) -> int | None:
    found = JAVA_VERSION_RE.findall(src)
    if len(found) > 1:
        raise RegistryError("DEFAULTS_VERSION is defined more than once")
    return int(found[0]) if found else None


def _java_block(version: int, nodes: list[Node], fast: list[Node]) -> str:
    fast_rows = [
        f'            {{"{address}", "{node.port if node.status_udp else 0}", "{node.public_key}", '
        f'"{",".join(str(p) for p in node.relay_ports)}", "{node.tier}", "{node.asn}"}},'
        for node in fast for address in node.addresses
    ]
    return "\n".join([
        JAVA_BLOCK_BEGIN,
        "    // Written by scripts/sync-android-bootstrap-nodes.py from config/khandaq_bootstrap_nodes.json with the",
        "    // seed rows below. How the platforms use them: docs/NETWORK.md, "
        "\"Bootstrap list, tiers and the fast set\".",
        "",
        "    // Raised by the generator whenever the default seed rows change, so an install can tell that the",
        "    // tables it seeded are stale.",
        f"    public static final int DEFAULTS_VERSION = {version};",
        "",
        "    // Every default node, in list order: {public_key, tier, asn}.",
        "    public static final String[][] DEFAULT_NODE_INFO = {",
        *[f'            {{"{n.public_key}", "{n.tier}", "{n.asn}"}},' for n in nodes],
        "    };",
        "",
        "    // The fast set, one row per address, in list order: {ip, udp_port, public_key, tcp_ports, tier, asn}.",
        "    // udp_port is \"0\" when the node did not answer UDP at the scan; tcp_ports are comma-separated, in",
        "    // the order to rotate through.",
        "    public static final String[][] FAST_NODES = {",
        *fast_rows,
        "    };",
        JAVA_BLOCK_END,
    ])


def render_java(src: str, nodes: list[Node], fast: list[Node]) -> str:
    """`src` with its generated block and both seed tables written from `nodes`; nothing else changes.

    DEFAULTS_VERSION starts at 1 and goes up by one whenever the seed rows differ from those in `src`,
    so running the generator again on an unchanged registry leaves the file as it is.
    """
    rows = {udp: java_seed_rows(nodes, udp) for udp in (True, False)}
    old_version = java_defaults_version(src)
    unchanged = all(java_method_rows(src, udp) == [r.strip() for r in rows[udp]] for udp in (True, False))
    version = 1 if old_version is None else old_version + (0 if unchanged else 1)
    block = _java_block(version, nodes, fast)
    begins, ends = src.count(JAVA_BLOCK_BEGIN), src.count(JAVA_BLOCK_END)
    if begins == ends == 0:
        if src.count(JAVA_BLOCK_ANCHOR) != 1:
            raise RegistryError(f"cannot place the generated block: `{JAVA_BLOCK_ANCHOR.strip()}` is not in the "
                                f"file exactly once")
        at = src.index(JAVA_BLOCK_ANCHOR)
        src = src[:at] + block + "\n\n" + src[at:]
    elif begins == ends == 1 and src.index(JAVA_BLOCK_BEGIN) < src.index(JAVA_BLOCK_END):
        start, end = src.index(JAVA_BLOCK_BEGIN), src.index(JAVA_BLOCK_END) + len(JAVA_BLOCK_END)
        src = src[:start] + block + src[end:]
    else:
        raise RegistryError("the @generated-bootstrap-defaults begin/end markers are broken")
    for udp in (True, False):
        body = [f"        {line}" for line in (*JAVA_GENERATED_NOTE, JAVA_NOTES[udp])] + rows[udp]
        src, count = _java_method_pattern(JAVA_METHODS[udp]).subn(
            lambda m, text="\n".join(body): m.group(1) + text + m.group(3), src, count=1)
        if count != 1:
            raise RegistryError(f"{JAVA_METHODS[udp]}() with its @formatter:off/on block is not in the file")
    return src


def expected_lists(root: Path, registry: dict) -> dict[str, str]:
    """Path (relative to root) -> the text each of the four lists must have, from `registry`."""
    nodes = listed_nodes(registry)
    fast = fast_set(nodes)
    times = scan_times(registry)
    out = {target.rel: render_json_list(target, times, nodes, fast) for target in JSON_LISTS}
    out[JAVA_REL] = render_java((root / JAVA_REL).read_text(encoding="utf-8"), nodes, fast)
    return out


# ---- reading a list back (the gate) -------------------------------------------------------------------


@dataclass
class ClientList:
    """What one shipped list holds, as the gate sees it."""

    label: str
    rel: str
    keys: list[str]
    relay_keys: set[str]
    addresses: list[str]
    fast: list[str]
    fast_addresses: list[str]
    fast_relay_keys: set[str]
    problems: list[str]


def _unique(items: list[str]) -> list[str]:
    return list(dict.fromkeys(items))


def parse_json_list(label: str, rel: str, text: str) -> ClientList:
    out = ClientList(label, rel, [], set(), [], [], [], set(), [])
    try:
        data = json.loads(text)
    except ValueError as e:
        out.problems.append(f"not valid JSON: {e}")
        return out
    nodes = data.get("nodes") if isinstance(data, dict) else None
    if not isinstance(nodes, list) or not nodes:
        out.problems.append("no \"nodes\" array, or an empty one")
        return out
    keys: list[str] = []
    no_fast_flag = 0
    for i, node in enumerate(nodes):
        if not isinstance(node, dict):
            out.problems.append(f"nodes[{i}] is not an object")
            continue
        key = str(node.get("public_key", "")).upper()
        if not _KEY_RE.fullmatch(key):
            out.problems.append(f"nodes[{i}] has no valid public_key")
            continue
        keys.append(key)
        addresses = [a for a in (node.get("ipv4"), node.get("ipv6")) if a not in (None, "", NO_ADDRESS)]
        out.addresses += [str(a) for a in addresses]
        ports = node.get("tcp_ports")
        if not isinstance(ports, list):
            out.problems.append(f"nodes[{i}] ({key[:16]}...) has no tcp_ports list")
            ports = []
        if node.get("status_tcp") is True and not ports:
            out.problems.append(f"nodes[{i}] ({key[:16]}...) says status_tcp with no tcp_ports: the desktop takes "
                                f"a port modulo their count")
        if ports:
            out.relay_keys.add(key)
        last_ping = node.get("last_ping")
        if not _is_int(last_ping) or last_ping <= 0:
            out.problems.append(f"nodes[{i}] ({key[:16]}...) has last_ping {last_ping!r}: iOS skips such a node")
        fast = node.get("fast")
        if not isinstance(fast, bool):
            no_fast_flag += 1
        elif fast:
            out.fast.append(key)
            out.fast_addresses += [str(a) for a in addresses]
            if ports and node.get("status_tcp") is True:
                out.fast_relay_keys.add(key)
    if no_fast_flag:
        out.problems.append(f"{no_fast_flag} of {len(nodes)} nodes have no boolean \"fast\"")
    out.keys = _unique(keys)
    if len(out.keys) != len(keys):
        out.problems.append("a public_key is in the list twice")
    out.fast = _unique(out.fast)
    return out


def _java_array_rows(src: str, name: str) -> list[list[str]] | None:
    match = re.search(rf"public static final String\[\]\[\] {name} = \{{\n(.*?)\n    \}};", src, re.DOTALL)
    if match is None:
        return None
    return [re.findall(r'"([^"]*)"', line) for line in match.group(1).splitlines() if line.strip()]


def parse_java_list(label: str, rel: str, text: str) -> ClientList:
    out = ClientList(label, rel, [], set(), [], [], [], set(), [])
    rows = JAVA_ROW_RE.findall(text)
    if not rows:
        out.problems.append("no seed rows found: the format changed and the gate no longer reads the list")
        return out
    out.keys = _unique([key.upper() for _udp, _ip, _port, key in rows])
    out.relay_keys = {key.upper() for udp, _ip, _port, key in rows if udp == "false"}
    out.addresses = [ip for _udp, ip, _port, _key in rows]
    try:
        version = java_defaults_version(text)
    except RegistryError as e:
        out.problems.append(str(e))
        version = None
    if version is None or version < 1:
        out.problems.append("no positive DEFAULTS_VERSION: the Android re-seed has nothing to compare against")
    fast_rows = _java_array_rows(text, "FAST_NODES")
    if not fast_rows:
        out.problems.append("no FAST_NODES rows")
        return out
    for row in fast_rows:
        if len(row) != 6 or not _KEY_RE.fullmatch(row[2].upper()):
            out.problems.append(f"FAST_NODES row {row} is not {{ip, udp_port, public_key, tcp_ports, tier, asn}}")
            continue
        key = row[2].upper()
        out.fast.append(key)
        out.fast_addresses.append(row[0])
        if row[3]:
            out.fast_relay_keys.add(key)
    out.fast = _unique(out.fast)
    return out
