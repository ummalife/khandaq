#!/usr/bin/env python3
"""The shared test vectors of a person's own bootstrap nodes (docs/NETWORK.md rules 53 to 61, NET-08): the rules of
the contract as a reference implementation, the cases with what each must give, and own_nodes_vectors.json, which the
tests of the phones read.

    python3 -I build_own_nodes_vectors.py [--check] [FILE]     FILE: own_nodes_vectors.json next to this script

"inputs": the four fields of a node as typed (address, port, public key, TCP port) and whether the own proxy is on;
the node as it is kept, or the fields whose words of refusal show, in the order of the fields (rule 53).

"lists": a list as kept and a node to put in it, at the end or in the place of one ("replacing", an index); the list
after, or the refusal of the list (rule 53: the same node twice, more than eight).

"deletes": a list, Only my nodes, the index of the node to delete: the question asked first, and the list and Only my
nodes after (rule 54).

"uses": the kind of a node's address and the switches of the network: what a pass takes of it, or why it takes
nothing (rule 56). "bootstrap": tox_bootstrap, which gives the onion its first nodes whatever the switches and sends
UDP only while "udp", UDP in effect, is true; "relay": tox_add_tcp_relay. "directOnly" is Android's Direct
connections only, "tor" Android's Orbot: iOS has neither, and skips the cases that name them ("android": true).

"states": what a node's row says (rule 58), from its use, the kind of its address, the last lookup of a name
("found", "notFound", "pending"), whether toxcore's relay report shows its relay connected, and how many passes in a
row took its relay without its connecting since it was last connected ("unanswered").

"rows": how many nodes the list holds and Only my nodes: the value of the row Bootstrap nodes (rule 58).

"noneAnswers": Only my nodes, whether our node is online, the states of the nodes: whether Settings and the network
screen say that none of them answers (rule 58).

"saves": a Tox save in hex: the bytes toxcore is given at a start with Only my nodes on, which are the save without
its sections of DHT nodes (2), TCP relays (10) and onion path nodes (11); or the save as it is ("parsed": false) when
it is not as toxcore writes it (rule 55).

"migrations" (Android): the six keys of the debug builds, a list as kept, and the list after (rule 61).

"words": the row of tools/settings/settings_words.json each code says.

Standard library only.
"""

from __future__ import annotations

import ipaddress
import json
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent

MAX_NODES = 8
# The house trims only these: every platform agrees on them (Java's trim() and Swift's whitespace sets go further).
TRIM = " \t\r\n"
OCTET = r"(?:0|[1-9][0-9]{0,2})"
IPV4_RE = re.compile(r"%s(?:\.%s){3}\Z" % (OCTET, OCTET))
DIGITS_AND_DOTS = re.compile(r"[0-9.]+\Z")
IPV6_CHARS = re.compile(r"[0-9A-Fa-f:]+\Z")
LABEL_RE = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\Z")
PORT_RE = re.compile(r"[0-9]{1,5}\Z")
KEY_RE = re.compile(r"[0-9A-Fa-f]{64}\Z")
KEY_SEPARATORS = re.compile(r"[ \t\r\n:-]")
HOST_PORT = re.compile(r"([^:\[\]]+):([0-9]{1,5})\Z")
IPV6_PORT = re.compile(r"\[([^\[\]]+)\]:([0-9]{1,5})\Z")

# toxcore's save (Messenger.c, state.c): 4 zero bytes and the global cookie, then sections of a 4-byte length and a
# 4-byte word whose low half is the type and whose high half is the inner cookie, all little-endian.
SAVE_COOKIE = 0x15ED1B1F
SECTION_COOKIE = 0x01CE
SECTION_END = 255
DROPPED_SECTIONS = (2, 10, 11)

WORDS = {
    "refusals": {
        "address": "network.own_nodes.refusal.address",
        "addressName": "network.own_nodes.refusal.address_name",
        "port": "network.own_nodes.refusal.port",
        "key": "network.own_nodes.refusal.key",
        "tcpPort": "network.own_nodes.refusal.port",
        "same": "network.own_nodes.refusal.same",
        "full": "network.own_nodes.refusal.full",
    },
    "states": {
        "connected": "network.own_nodes.state.connected",
        "trying": "network.own_nodes.state.trying",
        "noAnswer": "network.own_nodes.state.no_answer",
        "nameNotFound": "network.own_nodes.state.name_not_found",
        "usedForUdp": "network.own_nodes.state.udp",
        "ipv6Off": "network.own_nodes.state.ipv6_off",
        "nameThroughProxy": "network.own_nodes.state.name_proxy",
    },
    "rows": {
        "builtIn": "network.own_nodes.value.built_in",
        "yoursFirst": "network.own_nodes.value.yours_first",
        "yoursOnly": "network.own_nodes.value.yours_only",
    },
    "questions": {
        "delete": "network.own_nodes.delete.question",
        "deleteLast": "network.own_nodes.delete_last.question",
    },
    "noneAnswers": "network.own_nodes.none_answers",
}


# ---- The reference (rules 53 to 61) ----

def trim(text: str) -> str:
    return text.strip(TRIM)


def ipv4_of(text: str):
    if not IPV4_RE.match(text) or any(int(part) > 255 for part in text.split(".")):
        return None
    address = ipaddress.IPv4Address(text)
    if address.is_unspecified or address.is_multicast or text == "255.255.255.255":
        return None
    return "ipv4", str(address)


def ipv6_of(text: str):
    # No IPv4 written inside and no zone; and not ::/96 but ::1, nor ::ffff:0:0/96: the platforms write those
    # differently (inet_ntop as dotted IPv4), so no canonical form would be shared.
    if not text or not IPV6_CHARS.match(text):
        return None
    try:
        address = ipaddress.IPv6Address(text)
    except ValueError:
        return None
    value = int(address)
    if address.is_unspecified or address.is_multicast or address.ipv4_mapped is not None:
        return None
    if value >> 32 == 0 and value != 1:
        return None
    return "ipv6", address.compressed


def name_of(text: str):
    name = (text[:-1] if text.endswith(".") else text).lower()
    if not name or len(name) > 253:
        return None
    labels = name.split(".")
    if not all(LABEL_RE.match(label) for label in labels) or labels[-1].isdigit():
        return None
    return "name", name


def address_of(text: str):
    """(kind, the address as kept) of a node's address, or None (rule 53)."""
    t = trim(text)
    if not t or len(t) > 255 or not t.isascii():
        return None
    if t.startswith("[") and t.endswith("]"):
        return ipv6_of(t[1:-1])
    if ":" in t:
        return ipv6_of(t)
    if DIGITS_AND_DOTS.match(t):
        return ipv4_of(t)
    return name_of(t)


def port_of(text: str):
    t = trim(text)
    if not PORT_RE.match(t):
        return None
    value = int(t)
    return value if 1 <= value <= 65535 else None


def key_of(text: str):
    t = KEY_SEPARATORS.sub("", text)
    return t.upper() if KEY_RE.match(t) else None


def node_of(address: str, port: str, key: str, tcp_port: str, own_proxy: bool) -> dict:
    """{"node": ...} or {"refused": [fields]} for the four fields as typed (rule 53)."""
    if not trim(port):
        split = IPV6_PORT.match(trim(address)) or HOST_PORT.match(trim(address))
        if split:
            address, port = split.group(1), split.group(2)
    refused = []
    kind_and_address = address_of(address)
    if kind_and_address is None:
        refused.append("address")
    elif kind_and_address[0] == "name" and own_proxy:
        refused.append("addressName")
    udp_port = port_of(port)
    if udp_port is None:
        refused.append("port")
    public_key = key_of(key)
    if public_key is None:
        refused.append("key")
    relay_port = 0 if not trim(tcp_port) else port_of(tcp_port)
    if relay_port is None:
        refused.append("tcpPort")
    if refused:
        return {"refused": refused}
    if relay_port == udp_port:
        relay_port = 0
    return {"node": {"address": kind_and_address[1], "kind": kind_and_address[0], "port": udp_port,
                     "key": public_key, "tcpPort": relay_port}}


def same_node(a: dict, b: dict) -> bool:
    return a["address"] == b["address"] and a["port"] == b["port"] and a["key"] == b["key"]


def put(nodes: list, node: dict, replacing=None) -> dict:
    others = [n for index, n in enumerate(nodes) if index != replacing]
    if any(same_node(n, node) for n in others):
        return {"refused": "same"}
    if replacing is None:
        if len(nodes) >= MAX_NODES:
            return {"refused": "full"}
        return {"list": nodes + [node]}
    out = list(nodes)
    out[replacing] = node
    return {"list": out}


def delete(nodes: list, only_mine: bool, index: int) -> dict:
    last = len(nodes) == 1
    out = nodes[:index] + nodes[index + 1:]
    return {"asks": "deleteLast" if only_mine and last else "delete", "list": out, "onlyMine": only_mine and bool(out)}


def use_of(kind: str, udp: bool, ipv6: bool, proxy: str, direct_only: bool) -> dict:
    if kind == "ipv6" and not ipv6:
        return {"notUsed": "ipv6Off"}
    if kind == "name" and proxy == "own":
        return {"notUsed": "nameThroughProxy"}
    udp_in_effect = udp and proxy == "none"
    return {"bootstrap": True, "udp": udp_in_effect, "relay": not (direct_only and udp_in_effect)}


def state_of(use: dict, kind: str, lookup: str, connected: bool, unanswered: int) -> str:
    if "notUsed" in use:
        return use["notUsed"]
    if kind == "name" and lookup == "notFound":
        return "nameNotFound"
    if use["relay"] and connected:
        return "connected"
    if not use["relay"]:
        return "usedForUdp"
    if unanswered < 2:
        return "trying"
    return "usedForUdp" if use["udp"] else "noAnswer"


def row_of(count: int, only_mine: bool) -> str:
    if count == 0:
        return "builtIn"
    return "yoursOnly" if only_mine else "yoursFirst"


def none_answer(only_mine: bool, online: bool, states: list) -> bool:
    silent = ("noAnswer", "nameNotFound", "ipv6Off", "nameThroughProxy")
    return only_mine and not online and bool(states) and all(state in silent for state in states)


def strip_save(data: bytes):
    """(the bytes toxcore is given, whether the save was read): rule 55."""
    if len(data) < 8 or data[:4] != bytes(4) or int.from_bytes(data[4:8], "little") != SAVE_COOKIE:
        return data, False
    out = bytearray(data[:8])
    at = 8
    while len(data) - at >= 8:
        length = int.from_bytes(data[at:at + 4], "little")
        word = int.from_bytes(data[at + 4:at + 8], "little")
        if len(data) - at - 8 < length or word >> 16 != SECTION_COOKIE:
            return data, False
        end = at + 8 + length
        if word & 0xFFFF == SECTION_END:
            out += data[at:]
            return bytes(out), True
        if word & 0xFFFF not in DROPPED_SECTIONS:
            out += data[at:end]
        at = end
    if at != len(data):
        return data, False
    return bytes(out), True


def migrate(nodes: list, udp: tuple, tcp: tuple) -> list:
    """The list after the six keys of the debug builds (rule 61): udp and tcp are (address, port, key)."""
    def one(fields):
        if not trim(fields[0]):
            return None
        return node_of(fields[0], fields[1], fields[2], "", False).get("node")

    udp_node = one(udp)
    tcp_node = one(tcp)
    found = []
    if udp_node and tcp_node and udp_node["address"] == tcp_node["address"] and udp_node["key"] == tcp_node["key"]:
        found.append(dict(udp_node, tcpPort=0 if tcp_node["port"] == udp_node["port"] else tcp_node["port"]))
    else:
        found += [n for n in (udp_node, tcp_node) if n]
    out = list(nodes)
    for node in found:
        result = put(out, node)
        out = result.get("list", out)
    return out


# ---- The cases, each with what it must give ----

KEY_A = "00112233445566778899AABBCCDDEEFF" * 2
KEY_B = "FFEEDDCCBBAA99887766554433221100" * 2
KEY_LOWER = KEY_A.lower()


def node(address, kind, port, key=KEY_A, tcp_port=0):
    return {"address": address, "kind": kind, "port": port, "key": key, "tcpPort": tcp_port}


def ok(address, kind, port, key=KEY_A, tcp_port=0):
    return {"node": node(address, kind, port, key, tcp_port)}


def refused(*fields):
    return {"refused": list(fields)}


INPUTS = [
    ("an IPv4 address", "203.0.113.5", "33445", KEY_A, "", False, ok("203.0.113.5", "ipv4", 33445)),
    ("spaces and a line end around the fields", " 203.0.113.5\n", " 33445 ", " " + KEY_A + "\n", " ", False,
     ok("203.0.113.5", "ipv4", 33445)),
    ("the key in lower case is kept in upper case", "203.0.113.5", "33445", KEY_LOWER, "", False,
     ok("203.0.113.5", "ipv4", 33445)),
    ("the key in groups of four, as Khandaq shows an ID", "203.0.113.5", "33445",
     " ".join(KEY_A[i:i + 4] for i in range(0, 64, 4)), "", False, ok("203.0.113.5", "ipv4", 33445)),
    ("the key with colons and hyphens", "203.0.113.5", "33445",
     ":".join(KEY_A[i:i + 2] for i in range(0, 32, 2)) + "-" + KEY_A[32:], "", False,
     ok("203.0.113.5", "ipv4", 33445)),
    ("a TCP port of its own", "203.0.113.5", "33445", KEY_A, "3389", False, ok("203.0.113.5", "ipv4", 33445, KEY_A,
                                                                               3389)),
    ("a TCP port the same as Port is kept as none", "203.0.113.5", "33445", KEY_A, "33445", False,
     ok("203.0.113.5", "ipv4", 33445)),
    ("loopback: a node on this device, or the walk of the tests", "127.0.0.1", "33780", KEY_A, "33781", False,
     ok("127.0.0.1", "ipv4", 33780, KEY_A, 33781)),
    ("a private address: a node on the person's own network", "192.168.1.20", "33445", KEY_A, "", False,
     ok("192.168.1.20", "ipv4", 33445)),
    ("an IPv6 address, kept in its short form", "2001:DB8:0:0:0:0:0:1", "33445", KEY_A, "", False,
     ok("2001:db8::1", "ipv6", 33445)),
    ("an IPv6 address in brackets", "[2001:db8::1]", "33445", KEY_A, "", False, ok("2001:db8::1", "ipv6", 33445)),
    ("one zero group is not shortened", "2001:db8:0:1:1:1:1:1", "33445", KEY_A, "", False,
     ok("2001:db8:0:1:1:1:1:1", "ipv6", 33445)),
    ("the first of two runs of zeros as long as each other is shortened", "2001:db8:0:0:1:0:0:1", "33445", KEY_A,
     "", False, ok("2001:db8::1:0:0:1", "ipv6", 33445)),
    ("IPv6 loopback", "::1", "33445", KEY_A, "", False, ok("::1", "ipv6", 33445)),
    ("a name, kept in lower case", "Node.Example.ORG", "33445", KEY_A, "", False,
     ok("node.example.org", "name", 33445)),
    ("a name with a dot at the end", "node.example.org.", "33445", KEY_A, "", False,
     ok("node.example.org", "name", 33445)),
    ("a name of one label", "mynode", "33445", KEY_A, "", False, ok("mynode", "name", 33445)),
    ("a name with hyphens and digits", "tox-1.node-2.example", "443", KEY_A, "", False,
     ok("tox-1.node-2.example", "name", 443)),
    ("a name in punycode", "xn--80ak6aa92e.com", "33445", KEY_A, "", False, ok("xn--80ak6aa92e.com", "name", 33445)),
    ("address:port typed with Port empty gives both", "203.0.113.5:33445", "", KEY_A, "", False,
     ok("203.0.113.5", "ipv4", 33445)),
    ("name:port typed with Port empty gives both", "node.example.org:443", "", KEY_A, "", False,
     ok("node.example.org", "name", 443)),
    ("[IPv6]:port typed with Port empty gives both", "[2001:db8::1]:33445", "", KEY_A, "", False,
     ok("2001:db8::1", "ipv6", 33445)),
    ("address:port with Port filled in is no address", "203.0.113.5:33445", "33445", KEY_A, "", False,
     refused("address")),
    ("a name through the own proxy", "node.example.org", "33445", KEY_A, "", True, refused("addressName")),
    ("an IP address through the own proxy", "203.0.113.5", "33445", KEY_A, "", True,
     ok("203.0.113.5", "ipv4", 33445)),
    ("empty fields", "", "", "", "", False, refused("address", "port", "key")),
    ("a scheme", "tox://203.0.113.5", "33445", KEY_A, "", False, refused("address")),
    ("a space inside", "node example.org", "33445", KEY_A, "", False, refused("address")),
    ("an underscore", "my_node.example.org", "33445", KEY_A, "", False, refused("address")),
    ("a label that starts with a hyphen", "-node.example.org", "33445", KEY_A, "", False, refused("address")),
    ("a label of 64 characters", "a" * 64 + ".example.org", "33445", KEY_A, "", False, refused("address")),
    ("a name of 254 characters", ".".join(["a" * 63] * 3 + ["b" * 62]), "33445", KEY_A, "", False,
     refused("address")),
    ("two dots in a row", "node..example.org", "33445", KEY_A, "", False, refused("address")),
    ("letters other than Latin", "узел.example.org", "33445", KEY_A, "", False, refused("address")),
    ("digits and dots that are no IPv4 address", "203.0.113", "33445", KEY_A, "", False, refused("address")),
    ("an IPv4 part above 255", "203.0.113.256", "33445", KEY_A, "", False, refused("address")),
    ("an IPv4 part with a leading zero", "203.0.113.05", "33445", KEY_A, "", False, refused("address")),
    ("a last label of digits only", "node.123", "33445", KEY_A, "", False, refused("address")),
    ("the unspecified IPv4 address", "0.0.0.0", "33445", KEY_A, "", False, refused("address")),
    ("the broadcast address", "255.255.255.255", "33445", KEY_A, "", False, refused("address")),
    ("an IPv4 multicast address", "239.1.2.3", "33445", KEY_A, "", False, refused("address")),
    ("the unspecified IPv6 address", "::", "33445", KEY_A, "", False, refused("address")),
    ("an IPv6 multicast address", "ff02::1", "33445", KEY_A, "", False, refused("address")),
    ("an IPv6 address with a zone", "fe80::1%wlan0", "33445", KEY_A, "", False, refused("address")),
    ("an IPv4-mapped IPv6 address", "::ffff:203.0.113.5", "33445", KEY_A, "", False, refused("address")),
    ("an IPv4-mapped IPv6 address in hexadecimal", "::ffff:cb00:7105", "33445", KEY_A, "", False,
     refused("address")),
    ("an IPv4-compatible IPv6 address", "::cb00:7105", "33445", KEY_A, "", False, refused("address")),
    ("brackets around IPv4", "[203.0.113.5]", "33445", KEY_A, "", False, refused("address")),
    ("an IPv6 address that is not one", "2001:db8:::1", "33445", KEY_A, "", False, refused("address")),
    ("port 0", "203.0.113.5", "0", KEY_A, "", False, refused("port")),
    ("port 65536", "203.0.113.5", "65536", KEY_A, "", False, refused("port")),
    ("port 65535", "203.0.113.5", "65535", KEY_A, "", False, ok("203.0.113.5", "ipv4", 65535)),
    ("a port with a sign", "203.0.113.5", "+33445", KEY_A, "", False, refused("port")),
    ("a port of six digits", "203.0.113.5", "033445", KEY_A, "", False, refused("port")),
    ("a port with letters", "203.0.113.5", "33445a", KEY_A, "", False, refused("port")),
    ("a key of 63 characters", "203.0.113.5", "33445", KEY_A[:63], "", False, refused("key")),
    ("a key of 65 characters", "203.0.113.5", "33445", KEY_A + "0", "", False, refused("key")),
    ("a whole Tox ID of 76 characters is no key", "203.0.113.5", "33445", KEY_A + "0" * 12, "", False,
     refused("key")),
    ("a key with a letter past F", "203.0.113.5", "33445", KEY_A[:63] + "G", "", False, refused("key")),
    ("a TCP port of 0", "203.0.113.5", "33445", KEY_A, "0", False, refused("tcpPort")),
    ("a TCP port with letters", "203.0.113.5", "33445", KEY_A, "tcp", False, refused("tcpPort")),
    ("every field wrong, in the order of the fields", "-", "x", "y", "z", False,
     refused("address", "port", "key", "tcpPort")),
    ("a name through the own proxy and a bad port", "node.example.org", "0", KEY_A, "", True,
     refused("addressName", "port")),
]

V4 = node("203.0.113.5", "ipv4", 33445)
V4_OTHER_PORT = node("203.0.113.5", "ipv4", 443)
V4_OTHER_KEY = node("203.0.113.5", "ipv4", 33445, KEY_B)
V4_OTHER_TCP = node("203.0.113.5", "ipv4", 33445, KEY_A, 3389)
NAME = node("node.example.org", "name", 33445)
V6 = node("2001:db8::1", "ipv6", 33445)
SEVEN = [node("198.51.100.%d" % (i + 1), "ipv4", 33445) for i in range(7)]

LISTS = [
    ("the first node", [], V4, None, {"list": [V4]}),
    ("a second node", [V4], NAME, None, {"list": [V4, NAME]}),
    ("the same node again", [V4, NAME], V4, None, {"refused": "same"}),
    ("the same address and key on another TCP port is the same node", [V4], V4_OTHER_TCP, None, {"refused": "same"}),
    ("the same address on another port is another node", [V4], V4_OTHER_PORT, None, {"list": [V4, V4_OTHER_PORT]}),
    ("the same address with another key is another node", [V4], V4_OTHER_KEY, None, {"list": [V4, V4_OTHER_KEY]}),
    ("the eighth node", SEVEN, V4, None, {"list": SEVEN + [V4]}),
    ("a ninth node", SEVEN + [V4], NAME, None, {"refused": "full"}),
    ("a node changed in its place", [V4, NAME, V6], V4_OTHER_PORT, 1, {"list": [V4, V4_OTHER_PORT, V6]}),
    ("a node changed into itself on another TCP port", [V4, NAME], V4_OTHER_TCP, 0, {"list": [V4_OTHER_TCP, NAME]}),
    ("a node changed into another of the list", [V4, NAME], V4, 1, {"refused": "same"}),
    ("a node of a full list changed", SEVEN + [V4], NAME, 7, {"list": SEVEN + [NAME]}),
]

DELETES = [
    ("one of two", [V4, NAME], False, 0, {"asks": "delete", "list": [NAME], "onlyMine": False}),
    ("one of two, Only my nodes on", [V4, NAME], True, 1, {"asks": "delete", "list": [V4], "onlyMine": True}),
    ("the last one", [V4], False, 0, {"asks": "delete", "list": [], "onlyMine": False}),
    ("the last one, Only my nodes on: it goes off", [V4], True, 0,
     {"asks": "deleteLast", "list": [], "onlyMine": False}),
]

BOTH = {"bootstrap": True, "udp": True, "relay": True}
NO_UDP = {"bootstrap": True, "udp": False, "relay": True}
NO_RELAY = {"bootstrap": True, "udp": True, "relay": False}

USES = [
    # kind, udp, ipv6, proxy, directOnly, what a pass takes
    ("IPv4, the defaults", "ipv4", True, True, "none", False, BOTH),
    ("a name, the defaults", "name", True, True, "none", False, BOTH),
    ("IPv6, the defaults", "ipv6", True, True, "none", False, BOTH),
    ("Use UDP off: the onion and a relay, no UDP", "ipv4", False, True, "none", False, NO_UDP),
    ("the own proxy: the onion and a relay, no UDP", "ipv4", True, True, "own", False, NO_UDP),
    ("the own proxy and an IPv6 address: used", "ipv6", True, True, "own", False, NO_UDP),
    ("the own proxy and a name: not used", "name", True, True, "own", False, {"notUsed": "nameThroughProxy"}),
    ("Use IPv6 off and an IPv6 address: not used", "ipv6", True, False, "none", False, {"notUsed": "ipv6Off"}),
    ("Use IPv6 off and a name: its IPv4 addresses", "name", True, False, "none", False, BOTH),
    ("Use IPv6 off, an IPv6 address and the own proxy: IPv6 decides", "ipv6", True, False, "own", False,
     {"notUsed": "ipv6Off"}),
    ("Tor: no UDP, a name looked up by Tor", "name", True, True, "tor", False, NO_UDP, True),
    ("Direct connections only: no relay", "ipv4", True, True, "none", True, NO_RELAY, True),
    ("Direct connections only without UDP holds nothing back", "ipv4", False, True, "none", True, NO_UDP, True),
]


STATES = [
    # use, kind, lookup, connected, unanswered, the state
    ("its relay connected", BOTH, "ipv4", "found", True, 0, "connected"),
    ("its relay connected, a relay only", NO_UDP, "ipv4", "found", True, 3, "connected"),
    ("the first pass", BOTH, "ipv4", "found", False, 0, "trying"),
    ("one pass without an answer", NO_UDP, "ipv4", "found", False, 1, "trying"),
    ("two passes without an answer, a relay only", NO_UDP, "ipv4", "found", False, 2, "noAnswer"),
    ("two passes without an answer, UDP too: toxcore says nothing of UDP", BOTH, "ipv4", "found", False, 2,
     "usedForUdp"),
    ("no relay at all (Direct connections only)", NO_RELAY, "ipv4", "found", False, 0, "usedForUdp"),
    ("a name still being looked up", NO_UDP, "name", "pending", False, 0, "trying"),
    ("a name found", NO_UDP, "name", "found", True, 0, "connected"),
    ("a name not found", NO_UDP, "name", "notFound", False, 0, "nameNotFound"),
    ("a name not found, though UDP is on", BOTH, "name", "notFound", False, 5, "nameNotFound"),
    ("not used: IPv6 off", {"notUsed": "ipv6Off"}, "ipv6", "found", False, 0, "ipv6Off"),
    ("not used: a name through the own proxy", {"notUsed": "nameThroughProxy"}, "name", "pending", False, 0,
     "nameThroughProxy"),
]

ROWS = [
    ("no node of the person's", 0, False, "builtIn"),
    ("Only my nodes cannot stand without a node", 0, True, "builtIn"),
    ("one node", 1, False, "yoursFirst"),
    ("eight nodes", 8, False, "yoursFirst"),
    ("Only my nodes", 2, True, "yoursOnly"),
]

NONE_ANSWER = [
    ("none answers, Only my nodes, offline", True, False, ["noAnswer", "nameNotFound"], True),
    ("none answers, but the built-in nodes are used too", False, False, ["noAnswer"], False),
    ("online: something answers", True, True, ["noAnswer"], False),
    ("one is still being tried", True, False, ["noAnswer", "trying"], False),
    ("one is used for UDP, of which toxcore says nothing", True, False, ["usedForUdp"], False),
    ("every one not used", True, False, ["ipv6Off", "nameThroughProxy"], True),
    ("one connected", True, False, ["connected", "noAnswer"], False),
]


def section(kind: int, payload: bytes) -> bytes:
    return len(payload).to_bytes(4, "little") + (kind | SECTION_COOKIE << 16).to_bytes(4, "little") + payload


HEAD = bytes(4) + SAVE_COOKIE.to_bytes(4, "little")
KEYS = section(1, bytes(range(1, 69)))
DHT = section(2, b"dht nodes of the last run")
FRIENDS = section(3, b"friends")
NAME_SECTION = section(4, "Alpha".encode())
GROUPS = section(7, b"groups with their saved peers")
RELAYS = section(10, b"tcp relays")
PATHS = section(11, b"onion path nodes")
CONFERENCES = section(20, b"")
END = section(SECTION_END, b"")

SAVES = [
    ("a whole save: the three sections go, the rest stays in its order",
     HEAD + KEYS + DHT + FRIENDS + NAME_SECTION + GROUPS + RELAYS + PATHS + CONFERENCES + END,
     HEAD + KEYS + FRIENDS + NAME_SECTION + GROUPS + CONFERENCES + END, True),
    ("a save without them stays as it is", HEAD + KEYS + FRIENDS + END, HEAD + KEYS + FRIENDS + END, True),
    ("a section that comes twice goes twice", HEAD + RELAYS + KEYS + RELAYS + END, HEAD + KEYS + END, True),
    ("what follows the end is kept as it is", HEAD + KEYS + DHT + END + b"\x01\x02\x03",
     HEAD + KEYS + END + b"\x01\x02\x03", True),
    ("a save that ends without its end section", HEAD + KEYS + PATHS, HEAD + KEYS, True),
    ("a section longer than what is left: as it is", HEAD + KEYS + DHT[:-3], HEAD + KEYS + DHT[:-3], False),
    ("another inner cookie: as it is", HEAD + KEYS + DHT[:6] + b"\x00\x00" + DHT[8:] + END,
     HEAD + KEYS + DHT[:6] + b"\x00\x00" + DHT[8:] + END, False),
    ("bytes left that are no section: as it is", HEAD + KEYS + DHT + b"\x01\x02\x03",
     HEAD + KEYS + DHT + b"\x01\x02\x03", False),
    ("another global cookie: as it is", bytes(4) + b"\x00\x00\x00\x00" + KEYS + DHT + END,
     bytes(4) + b"\x00\x00\x00\x00" + KEYS + DHT + END, False),
    ("shorter than the head: as it is", HEAD[:7], HEAD[:7], False),
]

MIGRATIONS = [
    ("nothing set", [], ("", "", ""), ("", "", ""), []),
    ("one UDP node and one relay of the same node, as the walk sets them", [],
     ("127.0.0.1", "33780", KEY_A), ("127.0.0.1", "33781", KEY_A), [node("127.0.0.1", "ipv4", 33780, KEY_A, 33781)]),
    ("the relay on the same port", [], ("203.0.113.5", "33445", KEY_A), ("203.0.113.5", "33445", KEY_A), [V4]),
    ("two nodes", [], ("203.0.113.5", "33445", KEY_A), ("node.example.org", "443", KEY_B),
     [V4, node("node.example.org", "name", 443, KEY_B)]),
    ("a relay alone", [], ("", "", ""), ("203.0.113.5", "443", KEY_A), [V4_OTHER_PORT]),
    ("a part that is no node is dropped", [], ("203.0.113.5", "33445", KEY_A[:10]), ("203.0.113.5", "443", KEY_A),
     [V4_OTHER_PORT]),
    ("a node the list holds already", [V4], ("203.0.113.5", "33445", KEY_A), ("", "", ""), [V4]),
    ("a full list takes nothing more", SEVEN + [NAME], ("203.0.113.5", "33445", KEY_A), ("", "", ""), SEVEN + [NAME]),
]


def build() -> dict:
    cases = {
        "inputs": [{"says": s, "address": a, "port": p, "key": k, "tcpPort": t, "ownProxy": proxy, "gives": want}
                   for s, a, p, k, t, proxy, want in INPUTS],
        "lists": [{"says": s, "list": nodes, "put": new, "replacing": replacing, "gives": want}
                  for s, nodes, new, replacing, want in LISTS],
        "deletes": [{"says": s, "list": nodes, "onlyMine": only, "index": index, "gives": want}
                    for s, nodes, only, index, want in DELETES],
        "uses": [dict({"says": c[0], "kind": c[1], "udp": c[2], "ipv6": c[3], "proxy": c[4], "directOnly": c[5],
                       "gives": c[6]}, **({"android": True} if len(c) > 7 and c[7] else {})) for c in USES],
        "states": [{"says": s, "use": use, "kind": kind, "lookup": lookup, "connected": connected,
                    "unanswered": unanswered, "gives": want}
                   for s, use, kind, lookup, connected, unanswered, want in STATES],
        "rows": [{"says": s, "count": count, "onlyMine": only, "gives": want} for s, count, only, want in ROWS],
        "noneAnswers": [{"says": s, "onlyMine": only, "online": online, "states": states, "gives": want}
                        for s, only, online, states, want in NONE_ANSWER],
        "saves": [{"says": s, "save": save.hex(), "gives": {"bytes": out.hex(), "parsed": parsed}}
                  for s, save, out, parsed in SAVES],
        "migrations": [{"says": s, "list": nodes,
                        "udp": {"address": u[0], "port": u[1], "key": u[2]},
                        "tcp": {"address": t[0], "port": t[1], "key": t[2]}, "gives": want}
                       for s, nodes, u, t, want in MIGRATIONS],
    }
    return {
        "contract": "docs/NETWORK.md, rules 53 to 61 (NET-08)",
        "maxNodes": MAX_NODES,
        "tests": {
            "android": "khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                       "OwnNodesVectorsTest.java",
            "ios": "khandaq-ios/AntidoteTests/OwnNodesVectorsTests.swift",
            "native": "khandaq-android-trifa/jni-c-toxcore/test/own_nodes_save_test.c",
        },
        "words": WORDS,
        "cases": cases,
    }


def wrong_cases(cases: dict):
    """Every case the reference does not give as written: the cases were written by hand, the reference must agree."""
    for c in cases["inputs"]:
        got = node_of(c["address"], c["port"], c["key"], c["tcpPort"], c["ownProxy"])
        if got != c["gives"]:
            yield "inputs, %s: %s" % (c["says"], got)
    for c in cases["lists"]:
        got = put(c["list"], c["put"], c["replacing"])
        if got != c["gives"]:
            yield "lists, %s: %s" % (c["says"], got)
    for c in cases["deletes"]:
        got = delete(c["list"], c["onlyMine"], c["index"])
        if got != c["gives"]:
            yield "deletes, %s: %s" % (c["says"], got)
    for c in cases["uses"]:
        got = use_of(c["kind"], c["udp"], c["ipv6"], c["proxy"], c["directOnly"])
        if got != c["gives"]:
            yield "uses, %s: %s" % (c["says"], got)
    for c in cases["states"]:
        got = state_of(c["use"], c["kind"], c["lookup"], c["connected"], c["unanswered"])
        if got != c["gives"]:
            yield "states, %s: %s" % (c["says"], got)
    for c in cases["rows"]:
        got = row_of(c["count"], c["onlyMine"])
        if got != c["gives"]:
            yield "rows, %s: %s" % (c["says"], got)
    for c in cases["noneAnswers"]:
        got = none_answer(c["onlyMine"], c["online"], c["states"])
        if got != c["gives"]:
            yield "noneAnswers, %s: %s" % (c["says"], got)
    for c in cases["saves"]:
        out, parsed = strip_save(bytes.fromhex(c["save"]))
        if {"bytes": out.hex(), "parsed": parsed} != c["gives"]:
            yield "saves, %s: %s %s" % (c["says"], out.hex(), parsed)
    for c in cases["migrations"]:
        got = migrate(c["list"], (c["udp"]["address"], c["udp"]["port"], c["udp"]["key"]),
                      (c["tcp"]["address"], c["tcp"]["port"], c["tcp"]["key"]))
        if got != c["gives"]:
            yield "migrations, %s: %s" % (c["says"], got)
    # Every code a case gives has its words.
    for c in cases["inputs"]:
        for field in c["gives"].get("refused", []):
            if field not in WORDS["refusals"]:
                yield "inputs, %s: no words for %s" % (c["says"], field)
    for c in cases["states"]:
        if c["gives"] not in WORDS["states"]:
            yield "states, %s: no words for %s" % (c["says"], c["gives"])


def main(argv):
    check = "--check" in argv
    rest = [a for a in argv[1:] if a != "--check"]
    path = Path(rest[0]) if rest else HERE / "own_nodes_vectors.json"
    vectors = build()
    wrong = list(wrong_cases(vectors["cases"]))
    if wrong:
        sys.exit("\n".join(wrong))
    count = sum(len(section_cases) for section_cases in vectors["cases"].values())
    text = json.dumps(vectors, ensure_ascii=False, indent=1) + "\n"
    if check:
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            sys.exit("%s: not as made; run build_own_nodes_vectors.py" % path)
        print("%s: as made, %d cases" % (path, count))
        return
    path.write_text(text, encoding="utf-8", newline="\n")
    print("%s: %d cases" % (path, count))


if __name__ == "__main__":
    main(sys.argv)
