#!/usr/bin/env python3
"""Backups the clients' own writers made, and what the reference reads from them (docs/PROFILE-BACKUP.md 11): every
client's restore reads them as the reference does, so that a backup made on one client opens on every other. Unlike
profile_backup_vectors.json, these files were not made here: each came out of a client (its export by hand in a walk,
or its writer in a test), from the made-up identities of the walks and the vectors; nothing in them belongs to a person.

    python3 -I made_by_clients.py [--check]                       the reference reads every file as the JSON says
    python3 -I made_by_clients.py --add CLIENT CASE PASSWORD FILE  adds a backup (or replaces the one of that case)

Argon2id runs on libsodium when one is found; without it the pure-Python reference takes about two minutes for a file
a client wrote with its own parameters (t = 3, 64 MiB).
"""
import json
import struct
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
sys.path.insert(0, str(HERE))
import build_profile_backup_vectors as vectors  # noqa: E402
import profile_backup as ref  # noqa: E402

TARGET = HERE / "made_by_clients.json"
HOW_TO_READ = [
    "Backups made by the clients' own writers, not by the reference (made_by_clients.py); docs/PROFILE-BACKUP.md 11.",
    "backups: client (who wrote it), case, password, file (hex), public (the key of the ID its identity holds) and "
    "reads: what a restore reads from it, written as in profile_backup_vectors.json; a client's restore reads the same.",
]


def public_key(save: bytes) -> str:
    """The public key a plain Tox save holds: its section of type 1 (nospam, public key, secret key)."""
    at = 8
    while at + 8 <= len(save):
        length, kind = struct.unpack("<IH", save[at:at + 6])
        if kind == 1:
            return save[at + 8 + 4:at + 8 + 36].hex().upper()
        at += 8 + length
    raise ValueError("no keys in the save")


def read(data: bytes, password: str) -> dict:
    t, m = struct.unpack(">II", data[8:16])
    lib = ref.spaces.sodium()
    x = ref.spaces.sodium_argon2id(lib, ref.spaces.normalize_password(password), data[16:32], t, m) if lib else None
    return ref.restore(data, password, x)


def entry(client: str, case: str, password: str, data: bytes) -> dict:
    got = read(data, password)
    assert got["ok"], "the reference refuses %s: %s" % (case, got.get("code"))
    assert got["meta"]["client"] == client, "meta says %s" % got["meta"]["client"]
    return {"client": client, "case": case, "password": password, "file": data.hex(),
            "public": public_key(got["identity"]), "reads": vectors.reading(got)}


def text_of(backups: list) -> str:
    return json.dumps({"how_to_read": HOW_TO_READ, "backups": backups}, indent=1, ensure_ascii=False) + "\n"


def main(argv: list) -> int:
    known = json.loads(TARGET.read_text(encoding="utf-8"))["backups"] if TARGET.exists() else []
    if argv[1:2] == ["--add"]:
        client, case, password, path = argv[2:6]
        made = entry(client, case, password, Path(path).read_bytes())
        known = [b for b in known if b["case"] != case] + [made]
        TARGET.write_text(text_of(known), encoding="utf-8")
        print("wrote %s (%d backups)" % (TARGET.name, len(known)))
        return 0
    again = [entry(b["client"], b["case"], b["password"], bytes.fromhex(b["file"])) for b in known]
    if TARGET.read_text(encoding="utf-8") != text_of(again):
        print("%s is not what the reference reads: a reading changed or the file was edited" % TARGET.name)
        return 1
    print("%s: ok (%d backups: %s)" % (TARGET.name, len(again), ", ".join(sorted({b["client"] for b in again}))))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
