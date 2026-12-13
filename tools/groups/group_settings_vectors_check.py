#!/usr/bin/env python3
"""The reference of docs/GROUP-SETTINGS.md, and the check of its vectors against it.

The expectations of group_settings_vectors.json are written by hand from the contract; this file
computes them with code of its own, and every client runs the same vectors in its tests.

Usage: python3 -I group_settings_vectors_check.py [VECTORS_JSON]
"""
import json
import sys
import unicodedata
from pathlib import Path

PASSWORD_LIMIT_BYTES = 32
PEER_LIMIT_MAX = 65535
PEER_LIMIT_MAX_CHARS = 6
RETRY_SECONDS = (20, 60, 180, 600)
REASONS = ("unknown", "peer_limit", "invalid_password")


def is_space(char: str) -> bool:
    return unicodedata.category(char) in ("Zs", "Zl", "Zp") or "\t" <= char <= "\r"


def trim(text: str) -> str:
    start, end = 0, len(text)
    while start < end and is_space(text[start]):
        start += 1
    while end > start and is_space(text[end - 1]):
        end -= 1
    return text[start:end]


def peer_limit(text: str) -> int:
    digits = trim(text)
    if not 1 <= len(digits) <= PEER_LIMIT_MAX_CHARS:
        return 0
    value = 0
    for char in digits:
        if unicodedata.category(char) != "Nd":
            return 0
        value = value * 10 + unicodedata.digit(char)
    return value if 1 <= value <= PEER_LIMIT_MAX else 0


def is_full(peers: int, limit: int) -> bool:
    return limit > 0 and peers >= limit


def password(typed: str) -> dict:
    clean = trim(typed)
    size = len(clean.encode("utf-8"))
    # utf8: the bytes every client gives toxcore, standard UTF-8 (Android read them with GetStringUTFChars before 0.2.111).
    return {"clean": clean, "bytes": size, "utf8": clean.encode("utf-8").hex(), "fits": size <= PASSWORD_LIMIT_BYTES}


def refusals(reasons: list, member: bool) -> dict:
    """What a run of refusals of one group comes to: whether each is told, and the wait after it."""
    told, waits = [], []
    last, times = None, 0
    for reason in reasons:
        first = reason != last
        times = 1 if first else min(times + 1, len(RETRY_SECONDS))
        last = reason
        told.append(first)
        held = reason == "invalid_password" and not member
        waits.append(None if held else RETRY_SECONDS[times - 1])
    return {"told": told, "wait_seconds": waits}


def main() -> int:
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).with_name("group_settings_vectors.json")
    doc = json.loads(path.read_text(encoding="utf-8"))
    failed = []

    def same(case: str, got, expected) -> None:
        if got != expected:
            failed.append(f"{case}: {got!r}, {expected!r} expected")

    same("constants", doc["constants"], {
        "password_limit_bytes": PASSWORD_LIMIT_BYTES,
        "peer_limit_max": PEER_LIMIT_MAX,
        "peer_limit_max_chars": PEER_LIMIT_MAX_CHARS,
        "retry_seconds": list(RETRY_SECONDS),
        "refusal_reasons": list(REASONS),
    })
    for case in doc["peer_limit_cases"]:
        same(case["id"], peer_limit(case["text"]), case["expect"])
    for case in doc["full_cases"]:
        same(case["id"], is_full(case["peers"], case["limit"]), case["expect"])
    for case in doc["password_cases"]:
        same(case["id"], password(case["typed"]), case["expect"])
    for case in doc["refusal_cases"]:
        if any(reason not in REASONS for reason in case["reasons"]):
            failed.append(f"{case['id']}: an unknown reason")
        same(case["id"], refusals(case["reasons"], case["member"]), case["expect"])
    groups = ("peer_limit_cases", "full_cases", "password_cases", "refusal_cases")
    ids = [case["id"] for group in groups for case in doc[group]]
    same("ids", len(set(ids)), len(ids))

    for line in failed:
        print(line, file=sys.stderr)
    print(f"{len(ids)} vectors, {len(failed)} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
