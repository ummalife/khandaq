#!/usr/bin/env python3
"""Seeds the made-up world of the site's desktop captures into desktop test profiles (no toxcore needed).

A profile is made by the app itself (KHANDAQ_LOGIN_ACTION=create:<name>); this tool then rewrites, in place:
- <name>.tox: the NAME section (your own name) and the FRIENDS section (every contact, confirmed, with a name,
  a status line and when it was last seen), the way toxcore's friends_list_save writes them;
- <name>.db: the conversations (chats, authors, aliases, history, text_messages, file_transfers,
  faux_offline_pending for a message in transit), the way History writes them.

The people and their words come from tools/site-shots/world/<code>.json (the texts of the demo worlds of iOS and
Android, in the language of the page); SCENE below says who is who and what each chat holds.

usage: desk_seed.py <world/code.json> <main profile dir> <main name> [<peer dir> <peer name> <person>]...
       desk_seed.py --names <world/code.json>     (the names the capture script opens, one a line: amina, yusuf)
"""
import hashlib
import json
import sqlite3
import struct
import sys
import time
from pathlib import Path

COOKIE_INNER = 0x01CE
TYPE_NOSPAMKEYS, TYPE_FRIENDS, TYPE_NAME, TYPE_STATUSMESSAGE = 1, 3, 4, 5
FRIEND_SIZE = 2216
FINISHED, DIR_SEND, DIR_RECV = 5, 0, 1


def read_sections(blob: bytes):
    assert blob[:4] == b"\0\0\0\0", "not a plain tox save"
    head = blob[:8]
    pos, sections = 8, []
    while pos < len(blob):
        length, kind, cookie = struct.unpack_from("<IHH", blob, pos)
        assert cookie == COOKIE_INNER, f"bad section cookie at {pos}"
        sections.append([kind, blob[pos + 8:pos + 8 + length]])
        pos += 8 + length
        if kind == 255:
            break
    # What follows the END section (toxcore stops reading there) is kept as it is.
    return head + blob[pos:], sections


def write_sections(head: bytes, sections) -> bytes:
    out = bytearray(head[:8])
    for kind, data in sections:
        out += struct.pack("<IHH", len(data), kind, COOKIE_INNER) + data
    return bytes(out) + head[8:]


def own_key(blob: bytes) -> bytes:
    _, sections = read_sections(blob)
    for kind, data in sections:
        if kind == TYPE_NOSPAMKEYS:
            return data[4:36]
    raise SystemExit("no keys in the save")


def friend_record(pk: bytes, name: str, status: str, last_seen: int) -> bytes:
    name_b, status_b = name.encode(), status.encode()
    rec = bytearray(FRIEND_SIZE)
    rec[0] = 3
    rec[1:33] = pk
    rec[1060:1060 + len(name_b)] = name_b
    struct.pack_into(">H", rec, 1188, len(name_b))
    rec[1190:1190 + len(status_b)] = status_b
    struct.pack_into(">H", rec, 2198, len(status_b))
    struct.pack_into(">Q", rec, 2208, last_seen)
    return bytes(rec)


def rewrite_save(path: Path, self_name: str, friends) -> None:
    head, sections = read_sections(path.read_bytes())
    by_kind = {kind: i for i, (kind, _) in enumerate(sections)}
    payload = b"".join(friend_record(*f) for f in friends)
    for kind, data in ((TYPE_NAME, self_name.encode()), (TYPE_FRIENDS, payload)):
        if kind in by_kind:
            sections[by_kind[kind]][1] = data
        else:
            # Before the END section (type 255), as toxcore orders them.
            sections.insert(len(sections) - 1, [kind, data])
            by_kind = {k: i for i, (k, _) in enumerate(sections)}
    path.write_bytes(write_sections(head, sections))


def made_up_key(seed: str) -> bytes:
    # toxcore's public_key_valid refuses a key whose last byte has its top bit set.
    key = bytearray(hashlib.sha256(("khandaq-site-shots/" + seed).encode()).digest())
    key[31] &= 0x7F
    return bytes(key)


def when(entry: dict, now_ms: int) -> int:
    """ago_min: minutes before now; or day (0 today, -1 yesterday, ...) and at ("HH:MM", local time)."""
    if "ago_min" in entry:
        return now_ms - int(entry["ago_min"] * 60000)
    day = time.localtime(now_ms / 1000 + 86400 * entry["day"])
    hour, minute = (int(x) for x in entry["at"].split(":"))
    return int(time.mktime((day.tm_year, day.tm_mon, day.tm_mday, hour, minute, 0, 0, 0, -1)) * 1000)


def seed_db(db: Path, me_pk: bytes, me_name: str, people: dict, chats: list, now_ms: int) -> None:
    con = sqlite3.connect(db)
    cur = con.cursor()
    for table in ("faux_offline_pending", "broken_messages", "text_messages", "file_transfers", "system_messages",
                  "history", "aliases", "authors", "chats"):
        cur.execute(f"DELETE FROM {table}")

    def author(pk: bytes, name: str) -> int:
        cur.execute("INSERT OR IGNORE INTO authors (public_key) VALUES (?)", (pk,))
        aid = cur.execute("SELECT id FROM authors WHERE public_key=?", (pk,)).fetchone()[0]
        cur.execute("INSERT OR IGNORE INTO aliases (owner, display_name) VALUES (?, ?)", (aid, name.encode()))
        return cur.execute("SELECT id FROM aliases WHERE owner=? AND display_name=?", (aid, name.encode())).fetchone()[0]

    for chat in chats:
        person = people[chat["with"]]
        cur.execute("INSERT OR IGNORE INTO chats (uuid) VALUES (?)", (person["pk"],))
        chat_id = cur.execute("SELECT id FROM chats WHERE uuid=?", (person["pk"],)).fetchone()[0]
        for entry in chat["entries"]:
            mine = entry.get("from", "me") == "me"
            alias = author(me_pk, me_name) if mine else author(person["pk"], person["name"])
            stamp = when(entry, now_ms)
            kind = "F" if "file" in entry else "T"
            cur.execute("INSERT INTO history (message_type, timestamp, chat_id) VALUES (?, ?, ?)", (kind, stamp, chat_id))
            row = cur.lastrowid
            if kind == "T":
                cur.execute("INSERT INTO text_messages (id, message_type, sender_alias, message, msgv3_id) "
                            "VALUES (?, 'T', ?, ?, NULL)", (row, alias, entry["text"].encode()))
                if entry.get("transit"):
                    cur.execute("INSERT INTO faux_offline_pending (id, required_extensions) VALUES (?, 0)", (row,))
            else:
                f = entry["file"]
                cur.execute("INSERT INTO file_transfers (id, message_type, sender_alias, file_restart_id, file_name, "
                            "file_path, file_hash, file_size, direction, file_state) VALUES (?, 'F', ?, ?, ?, ?, ?, ?, ?, ?)",
                            (row, alias, hashlib.sha256(f["name"].encode()).digest(), f["name"].encode(),
                             f.get("path", "").encode(), b"", int(f["size"]), DIR_SEND if mine else DIR_RECV, FINISHED))
    con.commit()
    con.close()


# Who is who (a key of the world's strings for the name, the status line, minutes since last seen) and what each chat
# holds: from "me" or the person, a text key or a file, when (ago_min, or day and at), whether it waits in transit.
PEOPLE = {
    "amina": ("demo_s2_amina", "demo_s2_amina_status", 0),
    "omar": ("demo_s3_peer_omar", None, 0),
    "yusuf": ("demo_s2_yusuf", None, 25),
    "bilal": ("demo_s2_bilal", None, 70),
    "khadija": ("demo_s3_peer_khadija", None, 3 * 24 * 60),
}
SCENE = [
    ("khadija", [{"from": "khadija", "ago_min": 4400, "text": "demo_s2_long_1"}]),
    ("bilal", [{"from": "bilal", "ago_min": 190, "text": "demo_s2_bilal_1"},
               {"ago_min": 185, "text": "demo_s2_bilal_2"}]),
    ("omar", [{"from": "omar", "ago_min": 130, "text": "demo_s3_group_omar"}]),
    ("yusuf", [{"from": "yusuf", "day": -1, "at": "21:10", "text": "demo_s2_yusuf_1"},
               {"day": -1, "at": "21:12", "text": "demo_s2_yusuf_2"},
               {"ago_min": 14, "text": "demo_s2_yusuf_3", "transit": True},
               {"ago_min": 12, "text": "demo_s2_yusuf_5", "transit": True}]),
    ("amina", [{"from": "amina", "day": -1, "at": "19:40", "text": "demo_s2_amina_1"},
               {"day": -1, "at": "19:42", "text": "demo_s2_amina_2"},
               {"from": "amina", "ago_min": 95, "text": "demo_s2_amina_3"},
               {"ago_min": 92, "text": "demo_s2_amina_4"},
               {"from": "amina", "ago_min": 91, "text": "demo_s2_amina_5"},
               {"from": "amina", "ago_min": 60, "file": {"name": "site_doc_file", "size": 48_640}},
               {"from": "amina", "ago_min": 60, "text": "site_doc_caption"},
               {"ago_min": 40, "file": {"name": "site_video_file", "size": 1_825_361_100}},
               {"from": "amina", "ago_min": 31, "text": "site_video_reply"},
               {"ago_min": 30, "text": "demo_s2_amina_8"}]),
]


def world_of(path: Path) -> dict:
    """The world desk_seed seeds, in the language of the strings file."""
    words = json.loads(path.read_text(encoding="utf-8"))["strings"]
    people = {key: {"name": words[name], "status": words[status] if status else "", "seen_min": seen}
              for key, (name, status, seen) in PEOPLE.items()}
    chats = []
    for person, entries in SCENE:
        filled = []
        for entry in entries:
            entry = dict(entry)
            if "text" in entry:
                entry["text"] = words[entry["text"]]
            if "file" in entry:
                entry["file"] = {"name": words[entry["file"]["name"]], "size": entry["file"]["size"]}
            filled.append(entry)
        chats.append({"with": person, "entries": filled})
    return {"me": {"name": words["demo_s3_self"], "status": words["demo_s3_self_status"]}, "people": people,
            "chats": chats}


def main() -> int:
    if sys.argv[1] == "--names":
        world = world_of(Path(sys.argv[2]))
        print(world["people"]["amina"]["name"])
        print(world["people"]["yusuf"]["name"])
        return 0
    world = world_of(Path(sys.argv[1]))
    main_dir, main_name = Path(sys.argv[2]), sys.argv[3]
    peers = [(Path(sys.argv[i]), sys.argv[i + 1], sys.argv[i + 2]) for i in range(4, len(sys.argv), 3)]
    now = int(time.time())
    me_pk = own_key((main_dir / f"{main_name}.tox").read_bytes())
    people = {}
    for key, person in world["people"].items():
        pk = None
        for pdir, pname, pkey in peers:
            if pkey == key:
                pk = own_key((pdir / f"{pname}.tox").read_bytes())
        people[key] = {"name": person["name"], "status": person.get("status", ""), "pk": pk or made_up_key(key),
                       "seen": now - int(person.get("seen_min", 0) * 60)}
    friends = [(p["pk"], p["name"], p["status"], p["seen"]) for p in people.values()]
    rewrite_save(main_dir / f"{main_name}.tox", world["me"]["name"], friends)
    for pdir, pname, pkey in peers:
        rewrite_save(pdir / f"{pname}.tox", people[pkey]["name"],
                     [(me_pk, world["me"]["name"], world["me"].get("status", ""), now)])
    seed_db(main_dir / f"{main_name}.db", me_pk, world["me"]["name"], people, world["chats"], now * 1000)
    print(f"seeded {len(people)} contacts, {sum(len(c['entries']) for c in world['chats'])} entries")
    return 0


if __name__ == "__main__":
    sys.exit(main())
