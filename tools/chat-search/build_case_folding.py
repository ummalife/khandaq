#!/usr/bin/env python3
"""The simple case folding of docs/CHAT-SEARCH.md section 2, which every client folds by, from the Unicode Character
Database: CaseFolding.txt of Unicode 15.1.0, its mappings of status C and S (one code point for one), written to
case_folding.json next to this script. The file of the database is not kept here; its SHA-256 is.

    python3 -I build_case_folding.py CaseFolding-15.1.0.txt     writes case_folding.json from the file
    python3 -I build_case_folding.py --check                    checks case_folding.json against itself and the rule

https://www.unicode.org/Public/15.1.0/ucd/CaseFolding.txt
"""
import hashlib
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE / "case_folding.json"
VERSION = "15.1.0"
SHA256 = "4e55acfdc32825a22e87670e9056a3bf94ad7c5400065778e9e10f8314372bcf"


def utf16_length(point):
    return 2 if point > 0xFFFF else 1


def read(path):
    data = Path(path).read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    if digest != SHA256:
        sys.exit("%s: SHA-256 %s, not the one of CaseFolding.txt %s" % (path, digest, VERSION))
    pairs = []
    for line in data.decode("utf-8").splitlines():
        line = line.split("#", 1)[0].strip()
        if not line:
            continue
        code, status, mapping = [part.strip() for part in line.split(";")[:3]]
        if status not in ("C", "S"):
            continue
        source = int(code, 16)
        target = [int(part, 16) for part in mapping.split()]
        assert len(target) == 1, line
        pairs.append([source, target[0]])
    return sorted(pairs)


def checked(pairs):
    """The rule's own promises: one code point for one, each folded once, and never another length in UTF-16, so that
    a place in the folded words is the same place in the words (section 2)."""
    sources = [source for source, _ in pairs]
    assert sources == sorted(set(sources)), "a code point folds twice"
    for source, target in pairs:
        assert utf16_length(source) == utf16_length(target), "U+%04X changes its length in UTF-16" % source
    return pairs


def document(pairs):
    return {
        "contract": "docs/CHAT-SEARCH.md",
        "unicode": VERSION,
        "source": "CaseFolding.txt, status C and S",
        "sha256": SHA256,
        "pairs": pairs,
    }


def text(pairs):
    lines = ['{', ' "contract": "docs/CHAT-SEARCH.md",', ' "unicode": "%s",' % VERSION,
             ' "source": "CaseFolding.txt, status C and S",', ' "sha256": "%s",' % SHA256, ' "pairs": [']
    lines += ["  [%d, %d]%s" % (s, t, "," if i + 1 < len(pairs) else "") for i, (s, t) in enumerate(pairs)]
    lines += [" ]", "}"]
    return "\n".join(lines) + "\n"


def main(argv):
    if len(argv) == 2 and argv[1] == "--check":
        kept = json.loads(OUT.read_text(encoding="utf-8"))
        pairs = checked([list(p) for p in kept["pairs"]])
        if OUT.read_text(encoding="utf-8") != text(pairs) or kept != document(pairs):
            sys.exit("%s: not as made; run build_case_folding.py with CaseFolding.txt %s" % (OUT, VERSION))
        print("%s: as made, %d mappings of Unicode %s" % (OUT, len(pairs), VERSION))
        return
    if len(argv) != 2:
        sys.exit(__doc__)
    pairs = checked(read(argv[1]))
    OUT.write_text(text(pairs), encoding="utf-8")
    print("%s: %d mappings" % (OUT, len(pairs)))


if __name__ == "__main__":
    main(sys.argv)
