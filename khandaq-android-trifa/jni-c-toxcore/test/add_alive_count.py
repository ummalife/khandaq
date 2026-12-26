#!/usr/bin/env python3
"""KHANDAQ (docs/NETWORK.md rules 69 and 70): adds the desktop's count of alive packets to a copy of Android's toxcore,
for run_quiet_links_test.sh alone.

The desktop's khandaq_quiet_links reads the count (tox_khandaq_friend_get_alive_received) to know the second a
friend's alive packet came. Android's toxcore does not carry it, as nothing of Android reads it. The count changes
nothing else: one counter of friend_connection, raised where an alive packet is read, and its two getters. Each part is
taken from the desktop's files, where it is found once, and goes where the desktop has it, so that it cannot drift
from them; a copy without the place for a part, or with the count already, stops this with an error.

    add_alive_count.py DESKTOP_TOXCORE_DIR TREE_TOXCORE_DIR
"""
from __future__ import annotations

import sys
from pathlib import Path


def once(text: str, part: str, where: str) -> int:
    """Where `part` is in `text`, which must hold it once."""
    if text.count(part) != 1:
        sys.exit(f"add_alive_count.py: {where} holds {text.count(part)} copies of {part.splitlines()[0]!r}, expected 1")
    return text.index(part)


def between(text: str, first: str, last: str, where: str) -> str:
    """The text from `first`, found once, through the next `last`."""
    start = once(text, first, where)
    end = text.find(last, start)
    if end < 0:
        sys.exit(f"add_alive_count.py: {where} has no {last.splitlines()[0]!r} after {first.splitlines()[0]!r}")
    return text[start:end + len(last)]


def after(text: str, anchor: str, part: str, where: str) -> str:
    at = once(text, anchor, where) + len(anchor)
    return text[:at] + part + text[at:]


def before(text: str, anchor: str, part: str, where: str) -> str:
    at = once(text, anchor, where)
    return text[:at] + part + text[at:]


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: add_alive_count.py DESKTOP_TOXCORE_DIR TREE_TOXCORE_DIR", file=sys.stderr)
        return 2
    desktop, tree = Path(sys.argv[1]), Path(sys.argv[2])
    names = ("friend_connection.c", "friend_connection.h", "tox.c", "tox.h")
    have = {name: (desktop / name).read_text(encoding="utf-8") for name in names}
    copy = {name: (tree / name).read_text(encoding="utf-8") for name in names}
    for name, text in copy.items():
        if "alive_received" in text:
            sys.exit(f"add_alive_count.py: the copy's {name} has the count already")

    # friend_connection.c: the counter, its raise where an alive packet is read, its getter.
    name = "friend_connection.c"
    field_after = "    uint64_t ping_lastsent;\n"
    field = between(have[name], "    // KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE",
                    "    uint32_t alive_received;\n", f"the desktop's {name}")
    once(have[name], field_after + field, f"the desktop's {name}")
    read = ("    if (data[0] == PACKET_ID_ALIVE) {\n"
            "        friend_con->ping_lastrecv = mono_time_get(fr_c->mono_time);\n")
    raise_ = "        ++friend_con->alive_received;\n"
    once(have[name], read + raise_, f"the desktop's {name}")
    getter_after = "    return friend_con->crypt_connection_id;\n}\n\n"
    getter = between(have[name], "/** KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE",
                     "    return friend_con->alive_received;\n}\n\n", f"the desktop's {name}")
    once(have[name], getter_after + getter, f"the desktop's {name}")
    text = after(copy[name], field_after, field, f"the copy's {name}")
    text = after(text, read, raise_, f"the copy's {name}")
    copy[name] = after(text, getter_after, getter, f"the copy's {name}")

    # friend_connection.h: the getter's declaration.
    name = "friend_connection.h"
    declared_after = "int friend_connection_crypt_connection_id(const Friend_Connections *fr_c, int friendcon_id);\n\n"
    declared = between(have[name], "/** KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE",
                       "uint32_t friend_con_alive_received(const Friend_Connections *fr_c, int friendcon_id);\n\n",
                       f"the desktop's {name}")
    once(have[name], declared_after + declared, f"the desktop's {name}")
    copy[name] = after(copy[name], declared_after, declared, f"the copy's {name}")

    # tox.h: the call, before the end of toxcore's API; tox.c: the call, at the end of the file.
    name = "tox.h"
    api_end = "#ifdef __cplusplus\n}\n#endif\n\n//!TOKSTYLE-\n"
    call = between(have[name], "/**\n * KHANDAQ (docs/NETWORK.md rule 69). How many alive packets of the friend came",
                   "        Tox_Err_Friend_Query *error);\n\n", f"the desktop's {name}")
    copy[name] = before(copy[name], api_end, call, f"the copy's {name}")
    name = "tox.c"
    body = between(have[name], "uint32_t tox_khandaq_friend_get_alive_received(const Tox *tox, uint32_t friend_number,",
                   "    return received;\n}\n", f"the desktop's {name}")
    if not copy[name].endswith("}\n"):
        sys.exit(f"add_alive_count.py: the copy's {name} does not end with a function")
    copy[name] += "\n" + body

    for name, text in copy.items():
        (tree / name).write_bytes(text.encode("utf-8"))
    print("toxcore: the desktop's count of alive packets added to the copy, for the test")
    return 0


if __name__ == "__main__":
    sys.exit(main())
