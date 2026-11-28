#!/usr/bin/env python3
"""The four shipped bootstrap lists must be the registry's, and fit for a filtered network.

KHANDAQ (deep review 2026-08-23, RR3-11). The bootstrap lists are trust anchors: they are the first
peers a client talks to, and a client that trusts a name with no infrastructure behind it is the
shape an eclipse attack is built from. `config/khandaq_bootstrap_nodes.json` records which
Khandaq-owned nodes are still active, and nothing checked that the four shipped lists agreed with
it. Three retired anchors (bootstrap1..3.khandaq.org, which no longer resolve) were still in the aTox
client's list, and `sync-android-bootstrap-nodes.py` put them back into the TRIfA client on every run
because it filtered on key validity and never looked at status.

KHANDAQ (network, RU 2026-11). The lists are now written from the registry by
scripts/sync-all-bootstrap-nodes.py, tier by tier, and the platforms build on them
(docs/NETWORK.md, "Bootstrap list, tiers and the fast set"). This holds, for every list:
- no retired anchor;
- the same node set in all four, every node one the registry marks up, and the file exactly what the
  generator writes from the registry;
- hosts as IP literals only, so no client resolves a name on the tox thread;
- a fast set that is in the list itself, the same in all four, TCP-capable, from at least 3 ASNs;
- at least 2 TCP relays in tiers ru/other, and no UDP-only node offered as a relay;
- no node a client silently drops or crashes on (iOS skips last_ping 0; the desktop takes a TCP port
  modulo the port count);
and that the scan the registry was refreshed from is at most 90 days old.

Neither is visible by reading any one file. That is what this is for.

    scripts/check-bootstrap-nodes.py
"""
from __future__ import annotations

import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bootstrap_nodes as bn  # noqa: E402

# The four lists that actually reach users, one per client line.
CLIENTS = ((bn.JAVA_LABEL, bn.JAVA_REL),) + tuple((t.label, t.rel) for t in bn.JSON_LISTS)

KEY_RE = re.compile(r"\b([0-9A-Fa-f]{64})\b")
MIN_DOMESTIC_RELAYS = 2


def _short(keys) -> str:
    return ", ".join(f"{k[:16]}..." for k in sorted(keys))


def check_same_nodes(lists: list[bn.ClientList]) -> list[str]:
    reference, problems = lists[0], []
    for cl in lists[1:]:
        missing, extra = set(reference.keys) - set(cl.keys), set(cl.keys) - set(reference.keys)
        if missing or extra:
            problems.append(f"{cl.label}: its node set differs from {reference.label}'s"
                            + (f"; missing {_short(missing)}" if missing else "")
                            + (f"; extra {_short(extra)}" if extra else ""))
    return problems


def check_known_nodes(cl: bn.ClientList, listed: dict[str, bn.Node]) -> list[str]:
    problems = []
    unknown = [k for k in cl.keys if k not in listed]
    if unknown:
        problems.append(f"{cl.label}: {_short(unknown)} not a node the registry marks up at the last scan")
    udp_only = [k for k in cl.relay_keys if k in listed and not listed[k].is_relay]
    if udp_only:
        problems.append(f"{cl.label}: {_short(udp_only)} offered as a TCP relay, but TCP did not answer at the "
                        f"scan: a UDP-only node is never a relay")
    return problems


def check_literals(cl: bn.ClientList) -> list[str]:
    names = sorted({a for a in cl.addresses if bn.ip_literal(a) != a})
    if not names:
        return []
    return [f"{cl.label}: hosts must be normalized IP literals, so no client resolves a name on the tox "
            f"thread: {', '.join(names)}"]


def check_fast_set(lists: list[bn.ClientList], listed: dict[str, bn.Node]) -> list[str]:
    problems, reference = [], None
    for cl in lists:
        if not cl.fast:
            problems.append(f"{cl.label}: no fast set")
            continue
        outside = set(cl.fast) - set(cl.keys)
        if outside:
            problems.append(f"{cl.label}: fast-set node(s) {_short(outside)} are not in the list itself")
        no_tcp = set(cl.fast) - cl.fast_relay_keys
        if no_tcp:
            problems.append(f"{cl.label}: fast-set node(s) {_short(no_tcp)} come without TCP ports: a UDP-only "
                            f"node is never in the fast set")
        names = sorted({a for a in cl.fast_addresses if bn.ip_literal(a) != a})
        if names:
            problems.append(f"{cl.label}: the fast set holds hostnames: {', '.join(names)}")
        if len(cl.fast) > bn.FAST_SET_SIZE:
            problems.append(f"{cl.label}: the fast set has {len(cl.fast)} nodes, more than {bn.FAST_SET_SIZE}")
        asns = {listed[k].asn for k in cl.fast if k in listed}
        if len(asns) < bn.FAST_SET_MIN_ASNS:
            problems.append(f"{cl.label}: the fast set spans {len(asns)} ASN(s), fewer than {bn.FAST_SET_MIN_ASNS}")
        if reference is None:
            reference = cl
        elif set(cl.fast) != set(reference.fast):
            problems.append(f"{cl.label}: its fast set differs from {reference.label}'s")
    return problems


def check_domestic_relays(cl: bn.ClientList, listed: dict[str, bn.Node]) -> list[str]:
    relays = {k for k in cl.relay_keys if k in listed and listed[k].tier in bn.DOMESTIC_TIERS}
    if len(relays) >= MIN_DOMESTIC_RELAYS:
        return []
    return [f"{cl.label}: {len(relays)} TCP relay(s) in tiers {'/'.join(bn.DOMESTIC_TIERS)}, fewer than "
            f"{MIN_DOMESTIC_RELAYS}: where foreign hosting is filtered, nothing would be left to relay through"]


def check_scan_age(times: tuple[int, int], now: float) -> list[str]:
    last_scan = times[0]
    age_days = (now - last_scan) / 86400
    if age_days > bn.MAX_SCAN_AGE_DAYS:
        return [f"{bn.REGISTRY_REL}: the scan is {age_days:.0f} days old (limit {bn.MAX_SCAN_AGE_DAYS}): run "
                f"scripts/refresh-bootstrap-registry.py, then scripts/sync-all-bootstrap-nodes.py"]
    if age_days < -1:
        return [f"{bn.REGISTRY_REL}: public_scan.last_scan is {-age_days:.0f} days in the future"]
    return []


def problems_of(root: Path, now: float) -> tuple[list[str], list[str]]:
    """(problems, report lines) for the tree at `root`, with the scan age measured at `now`."""
    problems: list[str] = []
    report: list[str] = []
    registry_path = root / bn.REGISTRY_REL
    if not registry_path.is_file():
        return [f"{bn.REGISTRY_REL} is missing: there is nothing to check the anchors against"], report
    try:
        registry = bn.load_registry(registry_path)
    except (OSError, ValueError) as e:
        return [f"{bn.REGISTRY_REL}: {e}"], report
    owned = registry.get("khandaq_owned_nodes") or []
    if not owned:
        return [f"{bn.REGISTRY_REL} lists no Khandaq node at all: the retired-anchor check would be empty"], report
    retired = bn.retired_keys(registry)
    report.append(f"registry: {len(owned) - len(retired)} active Khandaq nodes, {len(retired)} retired")

    lists: list[bn.ClientList] = []
    texts: dict[str, str] = {}
    for label, rel in CLIENTS:
        path = root / rel
        if not path.is_file():
            problems.append(f"{label}: {rel} is missing: did the anchor list fall out of the build?")
            continue
        text = texts[rel] = path.read_text(encoding="utf-8", errors="replace")
        keys = {k.upper() for k in KEY_RE.findall(text)}
        for key in sorted(keys & set(retired)):
            problems.append(f"{label}: retired anchor {retired[key]} ({key[:16]}...) is still in {rel}; the name "
                            f"does not resolve, and the client tries it first")
        cl = (bn.parse_java_list if rel == bn.JAVA_REL else bn.parse_json_list)(label, rel, text)
        problems += [f"{label}: {p}" for p in cl.problems]
        lists.append(cl)
        report.append(f"{label}: {len(cl.keys)} nodes, {len(cl.relay_keys)} TCP relays, fast set {len(cl.fast)}")

    try:
        nodes = bn.listed_nodes(registry)
        times = bn.scan_times(registry)
    except bn.RegistryError as e:
        return problems + [f"{bn.REGISTRY_REL}: {e}"], report
    listed = {n.public_key: n for n in nodes}
    problems += check_scan_age(times, now)
    if lists:
        problems += check_same_nodes(lists)
        problems += check_fast_set(lists, listed)
    for cl in lists:
        problems += check_known_nodes(cl, listed)
        problems += check_literals(cl)
        problems += check_domestic_relays(cl, listed)

    if len(texts) == len(CLIENTS):
        try:
            expected = bn.expected_lists(root, registry)
        except (OSError, ValueError) as e:
            problems.append(f"the registry does not generate: {e}")
        else:
            for label, rel in CLIENTS:
                if texts[rel] != expected[rel]:
                    problems.append(f"{label}: {rel} is not what scripts/sync-all-bootstrap-nodes.py writes from "
                                    f"the registry; run it (edits by hand are overwritten)")
    return problems, report


def main() -> int:
    problems, report = problems_of(bn.ROOT, time.time())
    for line in report:
        print(f"    {line}")
    print()
    if problems:
        print(f"FAILED: {len(problems)}", file=sys.stderr)
        for problem in problems:
            print(f"::error::  {problem}", file=sys.stderr)
        print("::error::Change config/khandaq_bootstrap_nodes.json (scripts/refresh-bootstrap-registry.py) and run "
              "scripts/sync-all-bootstrap-nodes.py; never edit the lists by hand.", file=sys.stderr)
        return 1
    print("OK: the four bootstrap lists are the registry's, with no retired anchor and a usable fast set")
    return 0


if __name__ == "__main__":
    sys.exit(main())
