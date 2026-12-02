#!/usr/bin/env python3
"""Khandaq QR codes v1: what an app does with the codes it reads from a picture (docs/LINKS.md §7).

The scanner hands over the raw text of every code of the picture, in the order it found them. The
first one that says something wins:

  link      find_link(text) of the link contract: a person or a group, whatever form the link has.
  id        nothing but a Tox ID: 76 hex digits with the right checksum, white space aside (the codes
            iOS showed before the links).
  key       nothing but a key: 64 hex digits. Of a person or of a group, the text does not say: the
            form that is open takes it as if it were typed.

Without any of them: the first of our links that was refused ("damaged", "update"), else
"not_khandaq" when the picture has codes, else "no_code". An ID or a key is never dug out of other
text: not out of a foreign address, and not out of a link of ours that does not check out.

Reading a code sends nothing, joins nothing and adds nobody: what it gives is shown, and the person
presses.

Standard library only; the link contract is imported from this folder.

Usage:
  python3 -I qr_vectors_check.py [--vectors PATH]   check every vector; exit 1 on any mismatch
  python3 -I qr_vectors_check.py --show TEXT...     print what the texts of one picture give
"""
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import link_vectors_check as links  # noqa: E402

CONTRACT_VERSION = 1
# A picture of more pixels is refused before it is decoded; a longer side is scaled down to this.
MAX_PIXELS = 40_000_000
MAX_SIDE = 2560

HEX_RE = re.compile(r"[0-9A-Fa-f]+")
OUTCOMES = ("link", "id", "key", "refused", "not_khandaq", "no_code")


def _bare_hex(text: str) -> str:
    """The hex digits of a text that holds nothing else but ASCII white space; "" otherwise."""
    compact = "".join(ch for ch in text if ch not in links.ASCII_WHITESPACE)
    return compact.upper() if HEX_RE.fullmatch(compact) else ""


def read_codes(texts) -> dict:
    refused = None
    for text in texts:
        found = links.find_link(text)
        if found["ok"]:
            return {"outcome": "link", "kind": found["kind"], "canonical": found["canonical"]}
        if found["code"] != "no_link":
            if refused is None:
                refused = links.ERROR_MESSAGES[found["code"]]
            continue
        bare = _bare_hex(text)
        if len(bare) == links.TOX_ID_HEX and links.tox_checksum_ok(bare):
            return {"outcome": "id", "tox_id": bare}
        if len(bare) == links.KEY_HEX:
            return {"outcome": "key", "key": bare}
    if refused is not None:
        return {"outcome": "refused", "message": refused}
    return {"outcome": "not_khandaq" if texts else "no_code"}


def check(path: Path) -> int:
    doc = json.loads(path.read_text(encoding="utf-8"))
    failures = []
    want = {"contract_version": CONTRACT_VERSION, "max_pixels": MAX_PIXELS, "max_side": MAX_SIDE}
    for key, value in want.items():
        if doc.get(key) != value:
            failures.append(f"{key} = {doc.get(key)!r}, want {value!r}")
    seen = set()
    for case in doc["cases"]:
        if case["id"] in seen:
            failures.append(f"{case['id']}: twice")
        seen.add(case["id"])
        if case["expect"].get("outcome") not in OUTCOMES:
            failures.append(f"{case['id']}: unknown outcome")
        got = read_codes(case["texts"])
        if got != case["expect"]:
            failures.append(f"{case['id']}: {got!r}, want {case['expect']!r}")
    missing = [name for name in OUTCOMES
               if name not in {case["expect"].get("outcome") for case in doc["cases"]}]
    if missing:
        failures.append(f"no vector gives {missing}")
    for line in failures:
        print("FAIL", line)
    print(f"{len(doc['cases'])} vectors, {len(failures)} failures (QR codes v{CONTRACT_VERSION})")
    return 1 if failures else 0


def main(argv) -> int:
    if argv and argv[0] == "--show":
        print(json.dumps(read_codes(argv[1:]), ensure_ascii=False, indent=2))
        return 0
    here = Path(__file__).resolve().parent
    return check(Path(argv[1]) if len(argv) >= 2 and argv[0] == "--vectors"
                 else here / "qr_vectors.json")


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
