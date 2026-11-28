#!/usr/bin/env python3
"""Write the TRIfA seed rows of BootstrapNodeEntryDB.java from config/khandaq_bootstrap_nodes.json.

KHANDAQ (network, RU 2026-11). Rewrites, and nothing else in the file:
- the rows of insert_default_udp_nodes_into_db() and insert_default_tcprelay_nodes_into_db(), in list
  order: a UDP row per address of every node UDP answered on, a TCP row per address and port of every
  node TCP answered on. A UDP-only node is never a TCP relay;
- the generated block before them: DEFAULTS_VERSION, raised whenever those rows change, so an install
  can tell that the tables it seeded are stale; DEFAULT_NODE_INFO (tier and ASN by key); FAST_NODES.
PREF_KEY_CUSTOM_BOOTSTRAP_* and the code that reads them live elsewhere and are not touched.

KHANDAQ (deep review 2026-08-23, RR3-11): the old script put the three retired bootstrap*.khandaq.org
anchors back into this list on every run. Only public nodes marked up are written now, and a retired
anchor in the public list stops the run (scripts/bootstrap_nodes.py, listed_nodes()).

    scripts/sync-android-bootstrap-nodes.py
"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bootstrap_nodes as bn  # noqa: E402


def main() -> int:
    path = bn.ROOT / bn.JAVA_REL
    try:
        registry = bn.load_registry(bn.ROOT / bn.REGISTRY_REL)
        nodes = bn.listed_nodes(registry)
        src = path.read_text(encoding="utf-8")
        new = bn.render_java(src, nodes, bn.fast_set(nodes))
    except (OSError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    if new != src:
        path.write_text(new, encoding="utf-8")
    udp, tcp = (len(bn.java_seed_rows(nodes, flag)) for flag in (True, False))
    print(f"{'updated' if new != src else 'unchanged'} {bn.JAVA_REL}: {udp} UDP + {tcp} TCP relay rows, "
          f"DEFAULTS_VERSION {bn.java_defaults_version(new)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
