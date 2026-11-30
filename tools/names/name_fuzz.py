#!/usr/bin/env python3
"""Property checks of the reference over every code point and random mixes.

  P1 sanitize_incoming_name(x) is idempotent;
  P2 a non-empty cleaned name passes validate_own_name and is its own normalized form;
  P3 a valid own name is unchanged by sanitize_incoming_name;
  P4 nothing in a cleaned name or a display text is a bidi control, Cc, Cf other than the kept
     joiners (display text only), or a line break.
Usage: python3 -I name_fuzz.py [SEED] [ROUNDS]
"""
import random
import sys
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import name_vectors_check as ref  # noqa: E402


def props(x, failures):
    c = ref.sanitize_incoming_name(x)
    if ref.sanitize_incoming_name(c) != c:
        failures.append(("P1", x, c))
    if c:
        v = ref.validate_own_name(c)
        if not v["valid"] or v["normalized"] != c:
            failures.append(("P2", x, c, v.get("code")))
    if isinstance(x, str):
        v = ref.validate_own_name(x)
        if v["valid"] and c != v["normalized"]:
            failures.append(("P3", x, c))
    for ch in c:
        cat = unicodedata.category(ch)
        if cat[0] in "CZ" and ch != " ":
            failures.append(("P4-name", x, c))
            break
    d = ref.sanitize_display_text(x)
    for ch in d:
        cp = ord(ch)
        if cp in ref.BIDI_CONTROLS or unicodedata.category(ch) == "Cc" or cp in (0x2028, 0x2029):
            failures.append(("P4-display", x, d))
            break


def main():
    seed = int(sys.argv[1]) if len(sys.argv) > 1 else 1
    rounds = int(sys.argv[2]) if len(sys.argv) > 2 else 20000
    rng = random.Random(seed)
    failures = []
    for cp in range(0x110000):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        ch = chr(cp)
        props("a" + ch + "b", failures)
        props(ch, failures)
    pool = []
    for cp in range(0x110000):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        cls = ref.classify(cp)
        if cls in (ref.LETTER, ref.MARK, ref.COMPAT) or rng.random() < 0.02:
            pool.append(chr(cp))
    seeds = list("AaЯяمحدअिक्ष王さカ김ไี İıẞ  \t\n‍‮َّ́")
    for _ in range(rounds):
        n = rng.randint(1, 90)
        s = "".join(rng.choice(seeds) if rng.random() < 0.5 else rng.choice(pool) for _ in range(n))
        props(s, failures)
        props(s.encode("utf-8")[: rng.randint(0, 130)], failures)
    for f in failures[:20]:
        print("FAIL", [repr(p) for p in f])
    print(f"seed {seed}: {len(failures)} property failures")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
