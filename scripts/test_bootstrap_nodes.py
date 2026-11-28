#!/usr/bin/env python3
"""Unit tests for the bootstrap registry, its generators and its gate.

Covers scripts/bootstrap_nodes.py (order, fast set, rendering, parsing), the gate
scripts/check-bootstrap-nodes.py (every check must catch the mutant made for it) and the offline parts
of scripts/refresh-bootstrap-registry.py. Offline and standard library only:

    python3 scripts/test_bootstrap_nodes.py        # or: python3 -m unittest discover -s scripts -p 'test_*.py'
"""
from __future__ import annotations

import contextlib
import copy
import importlib.util
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPTS))
import bootstrap_nodes as bn  # noqa: E402


def _load(name: str):
    spec = importlib.util.spec_from_file_location(name.replace("-", "_"), SCRIPTS / f"{name}.py")
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


gate = _load("check-bootstrap-nodes")
refresh_script = _load("refresh-bootstrap-registry")

SCAN = 1_795_878_674
DAY = 86_400
RETIRED_KEY = "AB" * 32


def key(i: int) -> str:
    return format(i, "064X")


def entry(i: int, tier: str | None, asn: int | None, ipv4: str = "-", ipv6: str = "-", port: int = 33445,
          tcp: tuple[int, ...] = (3389, 33445), udp: bool = True, tcp_up: bool = True, state: str = "up") -> dict:
    return {
        "public_key": key(i), "hostname": None, "ipv4": ipv4, "ipv6": ipv6, "port": port,
        "tcp_ports": list(bn.order_tcp_ports(tcp)), "status_udp": udp, "status_tcp": tcp_up, "state": state,
        "asn": asn, "as_name": f"AS{asn}", "prefix_cc": "RU" if tier == "ru" else "NL", "tier": tier,
        "last_scan": SCAN, "last_ping": SCAN, "maintainer": "m", "location": "XX", "version": "1", "motd": "hi",
    }


# The world the tests run in: (name, entry). Expected list order and fast set are spelled out below.
WORLD = [
    ("ru1", entry(1, "ru", 100, "5.0.0.1", "2a00::1")),
    ("ru2", entry(2, "ru", 101, "5.0.0.2", port=38296, tcp=(38296, 3389), udp=False)),
    ("o1", entry(3, "other", 200, "5.0.1.1", tcp=(33445, 443))),
    ("o2", entry(4, "other", 201, "5.0.1.2", "2a00::4")),
    ("o3", entry(5, "other", 202, "5.0.1.3", tcp=(33445,))),
    ("o4", entry(6, "other", 203, "5.0.1.4", tcp=(), tcp_up=False)),          # UDP only
    ("o5", entry(7, "other", 204, ipv6="2a00::7", udp=False)),                # TCP only, IPv6 only
    ("o6", entry(16, "other", 205, "5.0.1.9", tcp=(3389,), tcp_up=False)),    # ports listed, TCP down
    ("h1", entry(8, "hosting", 300, "5.0.2.1", tcp=(443, 3389, 33445))),
    ("h2", entry(9, "hosting", 300, "5.0.2.2", tcp=(443, 3389, 33445))),
    ("h3", entry(10, "hosting", 300, "5.0.2.3")),
    ("h4", entry(11, "hosting", 301, "5.0.2.4", tcp=(443, 33445))),
    ("h5", entry(12, "hosting", 301, "5.0.2.5")),
    ("h6", entry(13, "hosting", 302, "5.0.2.6", tcp=(33445,))),
    ("down", entry(14, "hosting", 300, "5.0.3.1", tcp=(), udp=False, tcp_up=False, state="down")),
    ("noaddr", entry(15, None, None, state="no-address")),
]
NAMES = {e["public_key"]: name for name, e in WORLD}


def world(only: tuple[str, ...] = (), drop: tuple[str, ...] = ()) -> list[dict]:
    """Fresh copies of the WORLD entries, so that no test changes another's fixture."""
    return [copy.deepcopy(e) for name, e in WORLD if (not only or name in only) and name not in drop]


EXPECTED_ORDER = ["ru1", "ru2", "o1", "o2", "o3", "o5", "o4", "o6", "h1", "h4", "h2", "h6", "h5", "h3"]
EXPECTED_FAST = ["ru1", "ru2", "o1", "o2", "o3", "h1", "h4", "h2"]

JAVA_FIXTURE = f"""package com.example;

public class BootstrapNodeEntryDB
{{
    static String PREF_KEY_CUSTOM_BOOTSTRAP_UDP_IP = "custom_bootstrap_udp_ip";

    static void insert_node_into_db_real(Object n)
    {{
    }}

    public static void insert_default_udp_nodes_into_db()
    {{
        Object n;
        int num_ = 0;
        // @formatter:off
        // Self-hosted bootstrap*.khandaq.org nodes removed: rely on the proven public Tox DHT below.
        n = BootstrapNodeEntryDB_(true, num_, "tox.example.org",33445,"{key(99)}");insert_node_into_db_real(n);num_++;
        // @formatter:on
    }}

    public static void insert_default_tcprelay_nodes_into_db()
    {{
        Object n;
        int num_ = 0;
        // @formatter:off
        n = BootstrapNodeEntryDB_(false, num_, "tox.example.org",3389,"{key(99)}");insert_node_into_db_real(n);num_++;
        // @formatter:on
    }}
}}
"""


def registry(entries: list[dict] | None = None) -> dict:
    return {
        "schema_version": 2,
        "sources": {"public_registry": "https://nodes.tox.chat/json"},
        "public_scan": {"source": "https://nodes.tox.chat/json", "last_scan": SCAN, "last_refresh": SCAN - 240},
        "khandaq_owned_nodes": [{"id": "old", "host": "old.example.org", "public_key": RETIRED_KEY,
                                 "status": "retired"}],
        "public_bootstrap_nodes": copy.deepcopy(entries if entries is not None else world()),
        "selection_policy": {"hosting_asns": {"300": "Big", "301": "Bigger", "302": "Biggest"}},
    }


def names(nodes) -> list[str]:
    return [NAMES[n.public_key] for n in nodes]


class Tree:
    """A repository tree in a temporary directory with the registry and four generated lists."""

    def __init__(self, reg: dict | None = None):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self.registry = reg if reg is not None else registry()
        self.write(bn.REGISTRY_REL, json.dumps(self.registry, indent=2))
        self.write(bn.JAVA_REL, JAVA_FIXTURE)
        for rel, text in bn.expected_lists(self.root, self.registry).items():
            self.write(rel, text)

    def write(self, rel: str, text: str) -> None:
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def read(self, rel: str) -> str:
        return (self.root / rel).read_text(encoding="utf-8")

    def edit_json(self, rel: str, change) -> None:
        data = json.loads(self.read(rel))
        change(data["nodes"])
        self.write(rel, json.dumps(data, indent=2) + "\n")

    def problems(self, now: float = SCAN + DAY) -> list[str]:
        problems, _report = gate.problems_of(self.root, now)
        return problems

    def close(self) -> None:
        self._tmp.cleanup()


def node_by(nodes: list[dict], name: str) -> dict:
    return next(n for n in nodes if NAMES.get(n["public_key"]) == name)


LIST_REL = {t.label: t.rel for t in bn.JSON_LISTS}
DESKTOP, IOS, ATOX = LIST_REL["desktop"], LIST_REL["iOS"], LIST_REL["aTox (Android)"]


class AddressesAndPorts(unittest.TestCase):
    def test_ip_literal(self):
        self.assertEqual(bn.ip_literal("95.181.230.108"), "95.181.230.108")
        self.assertEqual(bn.ip_literal("2A03:C980:00DB:005D::"), "2a03:c980:db:5d::")
        for bad in ("tox1.mf-net.eu", "-", "NONE", "", "10.0.0.1", "127.0.0.1", "fe80::1", "::ffff:1.2.3.4",
                    "200:832f:2e56:91a6:678e:aaaf:80bf:4a8a", "224.0.0.1", "2001:db8::1", None, 7):
            self.assertIsNone(bn.ip_literal(bad), bad)

    def test_tcp_port_order(self):
        self.assertEqual(bn.order_tcp_ports([33445, 38296, 3389, 443, 53, 443]), (443, 3389, 33445, 53, 38296))
        self.assertEqual(bn.order_tcp_ports([0, 70000, True, "443"]), ())


class OrderAndFastSet(unittest.TestCase):
    def test_list_order(self):
        self.assertEqual(names(bn.listed_nodes(registry())), EXPECTED_ORDER)

    def test_down_and_unaddressed_nodes_are_not_listed(self):
        listed = names(bn.listed_nodes(registry()))
        self.assertNotIn("down", listed)
        self.assertNotIn("noaddr", listed)

    def test_fast_set(self):
        fast = bn.fast_set(bn.listed_nodes(registry()))
        self.assertEqual(names(fast), EXPECTED_FAST)
        self.assertTrue(all(n.is_relay and n.ipv4 for n in fast))

    def test_fast_set_takes_at_most_two_per_asn(self):
        entries = world() + [entry(20, "hosting", 400, "5.0.4.1"), entry(21, "hosting", 401, "5.0.4.2")]
        for e in entries:
            if e["tier"] == "other":
                e["asn"] = 300
        fast = bn.fast_set(bn.listed_nodes(registry(entries)))
        per_asn = {}
        for node in fast:
            per_asn[node.asn] = per_asn.get(node.asn, 0) + 1
        self.assertEqual(len(fast), bn.FAST_SET_SIZE)
        self.assertEqual(per_asn[300], bn.FAST_SET_MAX_PER_ASN)
        self.assertNotIn(key(5), [n.public_key for n in fast])  # o3: its ASN is full after o1 and o2
        self.assertLessEqual(max(per_asn.values()), bn.FAST_SET_MAX_PER_ASN)

    def test_fast_set_refuses_too_few_relays(self):
        entries = world(only=("ru1", "o1", "o4", "h1"))
        with self.assertRaisesRegex(bn.RegistryError, "fast set needs"):
            bn.fast_set(bn.listed_nodes(registry(entries)))


class RegistryValidation(unittest.TestCase):
    def assert_refused(self, change, message: str):
        reg = registry()
        change(reg["public_bootstrap_nodes"])
        with self.assertRaisesRegex(bn.RegistryError, message):
            bn.listed_nodes(reg)

    def test_hostname_in_registry(self):
        self.assert_refused(lambda e: e[0].update(ipv4="tox.example.org"), "IP literal")

    def test_up_without_address(self):
        self.assert_refused(lambda e: e[0].update(ipv4="-", ipv6="-"), "no address")

    def test_up_with_nothing_answering(self):
        self.assert_refused(lambda e: e[0].update(status_udp=False, status_tcp=False), "mark it down")

    def test_unknown_tier(self):
        self.assert_refused(lambda e: e[0].update(tier="cloud"), "tier")

    def test_unordered_ports(self):
        self.assert_refused(lambda e: e[0].update(tcp_ports=[33445, 3389]), "tcp_ports must be")

    def test_duplicate_key(self):
        self.assert_refused(lambda e: e.append(copy.deepcopy(e[0])), "twice")

    def test_retired_anchor_as_public_node(self):
        self.assert_refused(lambda e: e[0].update(public_key=RETIRED_KEY), "retired")

    def test_missing_scan(self):
        reg = registry()
        del reg["public_scan"]
        with self.assertRaisesRegex(bn.RegistryError, "public_scan"):
            bn.listed_nodes(reg)


class JsonLists(unittest.TestCase):
    def setUp(self):
        self.reg = registry()
        self.nodes = bn.listed_nodes(self.reg)
        self.fast = bn.fast_set(self.nodes)
        self.times = bn.scan_times(self.reg)

    def render(self, label: str) -> dict:
        target = next(t for t in bn.JSON_LISTS if t.label == label)
        return json.loads(bn.render_json_list(target, self.times, self.nodes, self.fast))

    def test_each_list_keeps_its_schema(self):
        desktop, ios = self.render("desktop"), self.render("iOS")
        self.assertEqual(list(desktop), ["last_scan", "last_refresh", "nodes"])
        self.assertEqual(list(ios), ["last_scan", "last_refresh", "version", "nodes"])
        self.assertEqual(ios["version"], "2")
        self.assertEqual(list(desktop["nodes"][0]), list(bn.NODES_JSON_FIELDS) + list(bn.ADDED_FIELDS))
        self.assertEqual(list(ios["nodes"][0]), list(bn.IOS_FIELDS) + list(bn.ADDED_FIELDS))
        self.assertEqual(desktop["last_scan"], SCAN)

    def test_nodes_in_list_order_with_tier_asn_and_fast(self):
        nodes = self.render("aTox (Android)")["nodes"]
        self.assertEqual([NAMES[n["public_key"]] for n in nodes], EXPECTED_ORDER)
        self.assertEqual([NAMES[n["public_key"]] for n in nodes if n["fast"]], EXPECTED_FAST)
        self.assertEqual(node_by(nodes, "h1")["tier"], "hosting")
        self.assertEqual(node_by(nodes, "h1")["asn"], 300)

    def test_relays_and_udp_only_nodes(self):
        nodes = self.render("desktop")["nodes"]
        for name in ("o4", "o6"):  # never a relay, even with ports listed
            self.assertEqual(node_by(nodes, name)["tcp_ports"], [])
            self.assertFalse(node_by(nodes, name)["status_tcp"])
        self.assertEqual(node_by(nodes, "ru2")["tcp_ports"], [3389, 38296])
        self.assertEqual(node_by(nodes, "o1")["tcp_ports"], [443, 33445])
        for node in nodes:
            self.assertEqual(node["status_tcp"], bool(node["tcp_ports"]))
            self.assertGreater(node["last_ping"], 0)
            for family in ("ipv4", "ipv6"):
                self.assertTrue(node[family] == "-" or bn.ip_literal(node[family]) == node[family])


class JavaSeeds(unittest.TestCase):
    def setUp(self):
        self.nodes = bn.listed_nodes(registry())
        self.fast = bn.fast_set(self.nodes)
        self.src = bn.render_java(JAVA_FIXTURE, self.nodes, self.fast)

    def test_first_run_inserts_version_one_and_keeps_the_rest(self):
        self.assertEqual(bn.java_defaults_version(self.src), 1)
        self.assertIn('static String PREF_KEY_CUSTOM_BOOTSTRAP_UDP_IP = "custom_bootstrap_udp_ip";', self.src)
        self.assertLess(self.src.index(bn.JAVA_BLOCK_END), self.src.index(bn.JAVA_BLOCK_ANCHOR))
        self.assertIn(bn.JAVA_NOTES[True], self.src)
        self.assertNotIn("tox.example.org", self.src)
        outside = self.src.split(bn.JAVA_BLOCK_BEGIN)[0]
        self.assertEqual(outside, JAVA_FIXTURE.split(bn.JAVA_BLOCK_ANCHOR)[0])

    def test_rerun_changes_nothing(self):
        self.assertEqual(bn.render_java(self.src, self.nodes, self.fast), self.src)

    def test_version_rises_only_when_rows_change(self):
        entries = world(drop=("h6",))
        fewer = bn.listed_nodes(registry(entries))
        second = bn.render_java(self.src, fewer, bn.fast_set(fewer))
        self.assertEqual(bn.java_defaults_version(second), 2)
        self.assertEqual(bn.render_java(second, fewer, bn.fast_set(fewer)), second)
        entries = world()
        entries[0]["motd"] = "a new motd is not a row"
        same_rows = bn.listed_nodes(registry(entries))
        self.assertEqual(bn.java_defaults_version(bn.render_java(self.src, same_rows, self.fast)), 1)

    def test_rows(self):
        udp = bn.java_method_rows(self.src, True)
        tcp = bn.java_method_rows(self.src, False)
        self.assertEqual(udp[0], f'n = BootstrapNodeEntryDB_(true, num_, "5.0.0.1",33445,"{key(1)}");'
                                 f"insert_node_into_db_real(n);num_++;")
        self.assertEqual(udp[1], f'n = BootstrapNodeEntryDB_(true, num_, "2a00::1",33445,"{key(1)}");'
                                 f"insert_node_into_db_real(n);num_++;")
        udp_keys = {bn.JAVA_ROW_RE.search(r).group(4) for r in udp}
        tcp_keys = {bn.JAVA_ROW_RE.search(r).group(4) for r in tcp}
        self.assertNotIn(key(2), udp_keys)   # ru2: UDP did not answer
        self.assertIn(key(2), tcp_keys)
        self.assertNotIn(key(6), tcp_keys)   # o4: UDP only
        self.assertNotIn(key(16), tcp_keys)  # o6: ports listed, TCP down
        self.assertIn(f'"2a00::7",3389,"{key(7)}"', "\n".join(tcp))  # o5: IPv6-only relay
        o1_ports = [int(bn.JAVA_ROW_RE.search(r).group(3)) for r in tcp if key(3) in r]
        self.assertEqual(o1_ports, [443, 33445])

    def test_fast_rows(self):
        parsed = bn.parse_java_list("TRIfA", bn.JAVA_REL, self.src)
        self.assertEqual(parsed.problems, [])
        self.assertEqual([NAMES[k] for k in parsed.fast], EXPECTED_FAST)
        self.assertIn(f'{{"5.0.0.2", "0", "{key(2)}", "3389,38296", "ru", "101"}},', self.src)

    def test_broken_markers_are_refused(self):
        broken = self.src.replace(bn.JAVA_BLOCK_END, "")
        with self.assertRaisesRegex(bn.RegistryError, "markers"):
            bn.render_java(broken, self.nodes, self.fast)

    def test_the_repository_file_is_what_the_generator_writes(self):
        reg = bn.load_registry(bn.ROOT / bn.REGISTRY_REL)
        nodes = bn.listed_nodes(reg)
        src = (bn.ROOT / bn.JAVA_REL).read_text(encoding="utf-8")
        self.assertEqual(bn.render_java(src, nodes, bn.fast_set(nodes)), src)


class Gate(unittest.TestCase):
    def setUp(self):
        self.tree = Tree()

    def tearDown(self):
        self.tree.close()

    def assert_caught(self, fragment: str, now: float = SCAN + DAY):
        problems = self.tree.problems(now)
        self.assertTrue(any(fragment in p for p in problems), f"{fragment!r} not in {problems}")

    def test_generated_tree_passes(self):
        self.assertEqual(self.tree.problems(), [])

    def test_stale_scan(self):
        self.assertEqual(self.tree.problems(SCAN + 89 * DAY), [])
        self.assert_caught("days old", now=SCAN + 91 * DAY)

    def test_node_missing_from_one_list(self):
        self.tree.edit_json(DESKTOP, lambda nodes: nodes.pop())
        self.assert_caught("node set differs")
        self.assert_caught("is not what scripts/sync-all-bootstrap-nodes.py writes")

    def test_retired_anchor(self):
        def add(nodes):
            nodes.append(dict(nodes[0], public_key=RETIRED_KEY, fast=False))
        self.tree.edit_json(ATOX, add)
        self.assert_caught("retired anchor")

    def test_hostname_in_fast_set(self):
        self.tree.edit_json(IOS, lambda nodes: node_by(nodes, "ru1").update(ipv4="tox.example.org"))
        self.assert_caught("the fast set holds hostnames")
        self.assert_caught("must be normalized IP literals")

    def test_status_tcp_without_ports(self):
        self.tree.edit_json(DESKTOP, lambda nodes: node_by(nodes, "h3").update(tcp_ports=[]))
        self.assert_caught("status_tcp with no tcp_ports")

    def test_last_ping_zero(self):
        self.tree.edit_json(IOS, lambda nodes: node_by(nodes, "h3").update(last_ping=0))
        self.assert_caught("iOS skips")

    def test_udp_only_node_in_fast_set(self):
        self.tree.edit_json(DESKTOP, lambda nodes: node_by(nodes, "o4").update(fast=True))
        self.assert_caught("a UDP-only node is never in the fast set")
        self.assert_caught("its fast set differs")

    def test_udp_only_node_as_relay(self):
        self.tree.edit_json(ATOX, lambda nodes: node_by(nodes, "o4").update(tcp_ports=[33445]))
        self.assert_caught("a UDP-only node is never a relay")

    def test_fast_set_from_too_few_asns(self):
        def narrow(nodes):
            for node in nodes:
                node["fast"] = NAMES[node["public_key"]] in ("h1", "h2", "h4")
        self.tree.edit_json(DESKTOP, narrow)
        self.assert_caught("fewer than 3")

    def test_fast_node_outside_the_list(self):
        src = self.tree.read(bn.JAVA_REL)
        row = f'            {{"5.0.9.9", "33445", "{key(98)}", "443", "other", "999"}},\n'
        self.tree.write(bn.JAVA_REL, src.replace("    public static final String[][] FAST_NODES = {\n",
                                                 "    public static final String[][] FAST_NODES = {\n" + row))
        self.assert_caught("are not in the list itself")

    def test_java_row_edited_by_hand(self):
        src = self.tree.read(bn.JAVA_REL)
        self.tree.write(bn.JAVA_REL, src.replace('"5.0.2.6",33445,', '"5.0.2.6",3389,', 1))
        self.assert_caught(f"{bn.JAVA_LABEL}: {bn.JAVA_REL} is not what")

    def test_java_without_defaults_version(self):
        src = self.tree.read(bn.JAVA_REL)
        self.tree.write(bn.JAVA_REL, src.replace("    public static final int DEFAULTS_VERSION = 1;\n", ""))
        self.assert_caught("DEFAULTS_VERSION")

    def test_node_down_since_the_lists_were_written(self):
        reg = copy.deepcopy(self.tree.registry)
        node_by(reg["public_bootstrap_nodes"], "o1").update(state="down", status_udp=False, status_tcp=False)
        self.tree.write(bn.REGISTRY_REL, json.dumps(reg))
        self.assert_caught("not a node the registry marks up")

    def test_too_few_domestic_relays(self):
        entries = world()
        for e in entries:
            if NAMES[e["public_key"]] in ("ru2", "o1", "o2", "o3", "o5"):
                e["tier"] = "hosting"
        self.tree.close()
        self.tree = Tree(registry(entries))
        self.assert_caught("fewer than 2")

    def test_missing_list(self):
        (self.tree.root / IOS).unlink()
        self.assert_caught("is missing")

    def test_the_repository_passes(self):
        reg = bn.load_registry(bn.ROOT / bn.REGISTRY_REL)
        problems, _report = gate.problems_of(bn.ROOT, bn.scan_times(reg)[0] + DAY)
        self.assertEqual(problems, [])


class Refresh(unittest.TestCase):
    CYMRU = "\n".join([
        "Bulk mode; whois.cymru.com [2026-11-28 15:13:42 +0000]",
        "210079  | 95.181.230.108   | 95.181.230.0/24     | RU | ripencc  | 2009-02-02 | EUROBYTE - EuroByte LLC, RU",
        "24940   | 2a01:4f8:c2c:89f7::1 | 2a01:4f8::/32    | DE | ripencc  | 2007-10-10 | HETZNER-AS - Hetzner, DE",
        "NA      | 5.0.0.9          | NA                  |    | other    |            | NA",
    ])

    def test_parse_cymru(self):
        parsed = refresh_script.parse_cymru(self.CYMRU)
        self.assertEqual(parsed["95.181.230.108"], (210079, "RU", "EUROBYTE - EuroByte LLC, RU"))
        self.assertEqual(parsed["2a01:4f8:c2c:89f7::1"][0], 24940)
        self.assertEqual(parsed["5.0.0.9"][0], None)

    def test_hostname_of(self):
        self.assertEqual(refresh_script.hostname_of("Tox1.MF-net.eu."), "tox1.mf-net.eu")
        for value in ("95.181.230.108", "2a03:c980:db:5d::", "NONE", "-", "", "not a host!"):
            self.assertIsNone(refresh_script.hostname_of(value), value)

    def test_tier_of(self):
        hosting = {"24940": "Hetzner"}
        self.assertEqual(refresh_script.tier_of(210079, "RU", hosting), "ru")
        self.assertEqual(refresh_script.tier_of(24940, "DE", hosting), "hosting")
        self.assertEqual(refresh_script.tier_of(3462, "TW", hosting), "other")
        self.assertIsNone(refresh_script.tier_of(None, "", hosting))

    @staticmethod
    def scan_node(i: int, ipv4: str, ipv6: str = "-", udp: bool = True, tcp: bool = True,
                  ports: list | None = None) -> dict:
        return {"ipv4": ipv4, "ipv6": ipv6, "port": 33445, "tcp_ports": [33445, 3389] if ports is None else ports,
                "public_key": key(i).lower(), "maintainer": "m", "location": "XX", "status_udp": udp,
                "status_tcp": tcp, "version": "1", "motd": "x" * 300, "last_ping": SCAN}

    def test_refresh(self):
        scan = {"last_scan": SCAN, "last_refresh": SCAN - 240, "nodes": [
            self.scan_node(1, "5.0.0.1", ports=[33445, 443]),
            self.scan_node(2, "tox.example.org", "tox.example.org"),
            self.scan_node(3, "NONE", "v6.example.org", udp=False),
            self.scan_node(4, "5.0.0.4", udp=False, tcp=False, ports=[]),
            self.scan_node(5, "gone.example.org"),
            self.scan_node(6, "NONE", "200:832f:2e56:91a6:678e:aaaf:80bf:4a8a"),
            *[self.scan_node(10 + i, f"5.0.1.{i}") for i in range(8)],
            {"public_key": "zz", "port": 1},
            dict(self.scan_node(7, "5.0.0.7"), port=True),
        ]}
        resolved = {"tox.example.org": ("5.0.0.2", "2a00::2"), "v6.example.org": (None, "2a00::3"),
                    "gone.example.org": (None, None)}
        asns = {"5.0.0.1": (210079, "RU", "RU ISP"), "5.0.0.2": (24940, "DE", "Hetzner"),
                "2a00::3": (3462, "TW", "HiNet"), "5.0.0.4": (16276, "FR", "OVH")}
        asns.update({f"5.0.1.{i}": (500 + i, "NL", f"AS{500 + i}") for i in range(8)})
        old = registry()
        old["selection_policy"] = {"hosting_asns": {"24940": "Hetzner", "16276": "OVH"}}
        with contextlib.redirect_stderr(io.StringIO()) as warnings:
            out = refresh_script.refresh(old, scan, "https://nodes.tox.chat/json", SCAN + 60,
                                         resolve_host=lambda host: resolved[host],
                                         lookup=lambda addresses: {a: asns[a] for a in addresses if a in asns})
        self.assertEqual(warnings.getvalue().count("no valid public_key or port, skipped"), 2)
        by_key = {e["public_key"]: e for e in out["public_bootstrap_nodes"]}
        self.assertEqual(len(by_key), 14)  # the malformed key and the boolean port are dropped
        self.assertEqual(by_key[key(1)]["tier"], "ru")
        self.assertEqual(by_key[key(1)]["tcp_ports"], [443, 33445])
        self.assertEqual((by_key[key(2)]["hostname"], by_key[key(2)]["ipv4"], by_key[key(2)]["ipv6"]),
                         ("tox.example.org", "5.0.0.2", "2a00::2"))
        self.assertEqual(by_key[key(2)]["tier"], "hosting")
        self.assertEqual((by_key[key(3)]["ipv4"], by_key[key(3)]["ipv6"], by_key[key(3)]["tier"]),
                         ("-", "2a00::3", "other"))
        self.assertEqual((by_key[key(4)]["state"], by_key[key(4)]["tier"]), ("down", "hosting"))
        self.assertEqual(by_key[key(5)]["state"], "no-address")
        self.assertEqual(by_key[key(6)]["state"], "no-address")  # an overlay address is not routable
        self.assertEqual(len(by_key[key(1)]["motd"]), refresh_script.MAX_TEXT)
        self.assertEqual(out["khandaq_owned_nodes"], old["khandaq_owned_nodes"])
        self.assertEqual(out["selection_policy"], old["selection_policy"])
        self.assertEqual(out["public_scan"]["last_scan"], SCAN)
        states = [e["state"] for e in out["public_bootstrap_nodes"]]
        self.assertEqual(states, sorted(states, key=["up", "no-address", "down"].index))
        listed = [n.public_key for n in bn.listed_nodes(out)]
        self.assertEqual([e["public_key"] for e in out["public_bootstrap_nodes"][:len(listed)]], listed)

    def test_refresh_refuses_an_up_node_without_asn(self):
        scan = {"last_scan": SCAN, "last_refresh": SCAN, "nodes": [self.scan_node(1, "5.0.0.1")]}
        with self.assertRaises(SystemExit):
            refresh_script.refresh(registry(), scan, "x", SCAN, resolve_host=lambda h: (None, None),
                                   lookup=lambda addresses: {})

    def test_resolvers_must_agree(self):
        original = refresh_script.doh_answers
        try:
            answers = iter([{"5.0.0.1", "5.0.0.2"}, {"5.0.0.2"}, set(), None])
            refresh_script.doh_answers = lambda template, host, rtype: next(answers)
            with contextlib.redirect_stderr(io.StringIO()) as warnings:
                self.assertEqual(refresh_script.resolve("tox.example.org"), ("5.0.0.2", None))
            self.assertIn("the resolvers disagree on A", warnings.getvalue())
            refresh_script.doh_answers = lambda template, host, rtype: None
            with self.assertRaises(SystemExit):
                refresh_script.resolve("tox.example.org")
        finally:
            refresh_script.doh_answers = original


if __name__ == "__main__":
    unittest.main()
