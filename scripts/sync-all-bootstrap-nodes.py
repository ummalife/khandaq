#!/usr/bin/env python3
"""Write all four client bootstrap lists from config/khandaq_bootstrap_nodes.json.

KHANDAQ (network, RU 2026-11). One node set, in one order, goes to every client: the desktop, iOS and
aTox nodes.json, and the TRIfA seed rows (sync-android-bootstrap-nodes.py writes that one alone). Only
the nodes the registry marks up at the last scan are written, tier by tier (ru, other, hosting), hosts
as IP literals only. Each nodes.json keeps its own schema and gains "tier", "asn" and "fast" per node;
the order, the fast set and the rendering live in scripts/bootstrap_nodes.py.

Before this the script prepended the "active" Khandaq-owned nodes and kept every other node as it was;
with all three owned nodes retired it refused to run at all, and the lists drifted apart by hand.

    scripts/sync-all-bootstrap-nodes.py
"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bootstrap_nodes as bn  # noqa: E402


def main() -> int:
    try:
        registry = bn.load_registry(bn.ROOT / bn.REGISTRY_REL)
        expected = bn.expected_lists(bn.ROOT, registry)
        nodes = bn.listed_nodes(registry)
    except (OSError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    missing = [rel for rel in expected if not (bn.ROOT / rel).is_file()]
    if missing:
        print(f"error: missing client list(s): {', '.join(missing)}; was a client moved?", file=sys.stderr)
        return 1
    for rel, text in expected.items():
        path = bn.ROOT / rel
        changed = path.read_text(encoding="utf-8") != text
        if changed:
            path.write_text(text, encoding="utf-8")
        print(f"{'updated  ' if changed else 'unchanged'} {rel}")
    print(f"{len(nodes)} nodes:")
    for line in bn.describe(nodes, bn.fast_set(nodes)):
        print("  " + line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
