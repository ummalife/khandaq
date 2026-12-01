#!/usr/bin/env python3
"""Property checks of the reference over every code point and random mixes.

  P1 sanitize_incoming_name(x) is idempotent;
  P2 a non-empty cleaned name passes validate_own_name and is its own normalized form;
  P3 a valid own name is unchanged by sanitize_incoming_name;
  P4 nothing in a cleaned name or a display text is a bidi control, Cc, Cf other than the kept
     joiners (display text only), or a line break;
  P5 a cleaned name, told by unicodedata alone: only letters, nonspacing and spacing marks, decimal
     digits of one system, single spaces, and "-" or "'" between a letter (with its marks) and a
     letter; at least one letter; within both limits;
  P6 own names: digits and connectors written with another separator never pass: a name that passes
     has the shape of P5 as well.
Usage: python3 -I name_fuzz.py [SEED] [ROUNDS]
"""
import random
import sys
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import name_vectors_check as ref  # noqa: E402


def shape_error(name):
    """What breaks the shape of P5 in a name, found without the reference; None when nothing does."""
    cats = [unicodedata.category(ch) for ch in name]
    zeros = {ord(ch) - unicodedata.digit(ch) for ch, cat in zip(name, cats) if cat == "Nd"}
    if len(zeros) > 1:
        return "two digit systems"
    if not any(cat[0] == "L" for cat in cats):
        return "no letter"
    if len(name) > 64 or len(name.encode("utf-8")) > 128:
        return "too long"
    for i, (ch, cat) in enumerate(zip(name, cats)):
        before = cats[i - 1] if i else ""
        after = cats[i + 1] if i + 1 < len(cats) else ""
        if cat[0] == "L" or cat == "Nd":
            continue
        if cat in ("Mn", "Mc"):
            if not (before[:1] == "L" or before in ("Mn", "Mc")):
                return "a mark not after a letter"
        elif ch == " ":
            if not before or not after or name[i - 1] == " ":
                return "a space not between words"
        elif ch in "-'":
            if not (before[:1] == "L" or before in ("Mn", "Mc")) or after[:1] != "L":
                return "a connector not between letters"
        else:
            return f"U+{ord(ch):04X}"
    return None


def props(x, failures):
    c = ref.sanitize_incoming_name(x)
    if ref.sanitize_incoming_name(c) != c:
        failures.append(("P1", x, c))
    if c:
        v = ref.validate_own_name(c)
        if not v["valid"] or v["normalized"] != c:
            failures.append(("P2", x, c, v.get("code")))
        if shape_error(c):
            failures.append(("P5", x, c, shape_error(c)))
    if isinstance(x, str):
        v = ref.validate_own_name(x)
        if v["valid"] and c != v["normalized"]:
            failures.append(("P3", x, c))
        if v["valid"] and shape_error(v["normalized"]):
            failures.append(("P6", x, v["normalized"], shape_error(v["normalized"])))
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
        props("a-" + ch + "'b2" + ch + "-c", failures)
    pool = []
    for cp in range(0x110000):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        cls = ref.classify(cp)
        if cls in (ref.LETTER, ref.MARK, ref.COMPAT, ref.DIGIT) or rng.random() < 0.02:
            pool.append(chr(cp))
    seeds = list("AaЯяمحدअिक्ष王さカ김ไี İıẞ  \t\n‍‮َّ́")
    # Short alphabet, so that words, digits and connectors meet often: Latin, Cyrillic, Han, kana and a
    # Common letter, marks, three digit systems and styled digits, every connector, separators.
    short = list("abЯбم王さー\u02bc\u0301\u093e" + "019٣٤३" + "\uff11\u00b2\u2168"
                 + "--''\u2010\u2019\u2011\u02bc " + "  .\u200b\u200d\u1100\u1161\u11a8")
    for _ in range(rounds):
        n = rng.randint(1, 90)
        s = "".join(rng.choice(seeds) if rng.random() < 0.5 else rng.choice(pool) for _ in range(n))
        props(s, failures)
        props(s.encode("utf-8")[: rng.randint(0, 130)], failures)
        n = rng.randint(1, 90)
        s = "".join(rng.choice(short) for _ in range(n))
        props(s, failures)
        props(s.encode("utf-8")[: rng.randint(0, 130)], failures)
        props("".join(rng.choice(short) for _ in range(rng.randint(1, 6))), failures)
    for f in failures[:20]:
        print("FAIL", [repr(p) for p in f])
    print(f"seed {seed}: {len(failures)} property failures")
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
