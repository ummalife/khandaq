#!/usr/bin/env python3
# KHANDAQ (docs/NETWORK.md rule 69, alive count): toxcore counts the alive packets of each friend, and the JNI library
# can read the count.
#
# The toxcore of every client sends each friend it is linked with a PACKET_ID_ALIVE every FRIEND_PING_INTERVAL (8 s),
# whatever else the client sends. Each friend connection now counts those of its friend, over all of the friend's
# links: one counter of friend_connection, raised where toxcore reads an alive packet, and its getter.
# tox_khandaq_friend_get_alive_received() reads the count under the lock of the tox, and gives 0 with
# TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND for a friend number that is no friend; the count wraps around. Nothing else
# changes, on the wire or in what toxcore does with the packet.
#
# The JNI library reads the count of a friend (jni-c-toxcore.c). No Java declares that native until the slices of
# libjni-c-toxcore.so built with this script are pinned: scripts/check-jni-symbols.py holds each native that Java
# declares to the pinned slices.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-alive-count.py holds them together and
# proves that this script turns the desktop's files without the change into them, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/khandaq_alive_received_test.c runs it, here on Android's toxcore too
# (jni-c-toxcore/test/run_quiet_links_test.sh).
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_onion_self.py and before apply_khandaq_quiet_links.py:
#   python3 apply_khandaq_alive_count.py toxcore
import os
import sys

MARKER = "alive_received"

# --- friend_connection.h: the getter of the count, declared after friend_connection_crypt_connection_id() ---
ORIG_CONN_H = ("int friend_connection_crypt_connection_id(const Friend_Connections *fr_c, int friendcon_id);\n"
               "\n")

REPL_CONN_H = ("int friend_connection_crypt_connection_id(const Friend_Connections *fr_c, int friendcon_id);\n"
               "\n"
               "/** KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE of the friend came since the "
               "connection was made. It\n"
               " * wraps around.\n"
               " *\n"
               " * @return 0 when there is no such connection.\n"
               " */\n"
               "non_null()\n"
               "uint32_t friend_con_alive_received(const Friend_Connections *fr_c, int friendcon_id);\n"
               "\n")

# --- friend_connection.c: the counter of each friend connection, after the times of its alive packets ---
ORIG_COUNTER = ("    uint64_t ping_lastsent;\n"
                "    uint64_t share_relays_lastsent;\n")

REPL_COUNTER = ("    uint64_t ping_lastsent;\n"
                "    // KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE of the friend came, over all of "
                "its links.\n"
                "    uint32_t alive_received;\n"
                "    uint64_t share_relays_lastsent;\n")

# --- friend_connection.c: the counter raised where an alive packet of the friend is read ---
ORIG_RAISE = ("    if (data[0] == PACKET_ID_ALIVE) {\n"
              "        friend_con->ping_lastrecv = mono_time_get(fr_c->mono_time);\n"
              "        return 0;\n"
              "    }\n")

REPL_RAISE = ("    if (data[0] == PACKET_ID_ALIVE) {\n"
              "        friend_con->ping_lastrecv = mono_time_get(fr_c->mono_time);\n"
              "        ++friend_con->alive_received;\n"
              "        return 0;\n"
              "    }\n")

# --- friend_connection.c: the getter, after friend_connection_crypt_connection_id() ---
ORIG_GETTER = ("    return friend_con->crypt_connection_id;\n"
               "}\n"
               "\n")

REPL_GETTER = ("    return friend_con->crypt_connection_id;\n"
               "}\n"
               "\n"
               "/** KHANDAQ (docs/NETWORK.md rule 69): how many PACKET_ID_ALIVE of the friend came since the "
               "connection was made. It\n"
               " * wraps around.\n"
               " *\n"
               " * @return 0 when there is no such connection.\n"
               " */\n"
               "uint32_t friend_con_alive_received(const Friend_Connections *fr_c, int friendcon_id)\n"
               "{\n"
               "    const Friend_Conn *const friend_con = get_conn(fr_c, friendcon_id);\n"
               "\n"
               "    if (friend_con == nullptr) {\n"
               "        return 0;\n"
               "    }\n"
               "\n"
               "    return friend_con->alive_received;\n"
               "}\n"
               "\n")

# --- tox.h: the call, after tox_get_all_udp_connections() ---
ORIG_TOX_H = ("void tox_get_all_udp_connections(const Tox *tox, char *report);\n"
              "\n")

REPL_TOX_H = ("void tox_get_all_udp_connections(const Tox *tox, char *report);\n"
              "\n"
              "/**\n"
              " * KHANDAQ (docs/NETWORK.md rule 69). How many alive packets of the friend came: the PACKET_ID_ALIVE\n"
              " * that the toxcore of every client sends each friend it is linked with every FRIEND_PING_INTERVAL\n"
              " * (8) seconds, whatever else the client sends. Counted from when the friend was added, over all of\n"
              " * their links; it wraps around.\n"
              " *\n"
              " * @return The count; 0 when there is no such friend (TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND).\n"
              " */\n"
              "uint32_t tox_khandaq_friend_get_alive_received(const Tox *tox, uint32_t friend_number,\n"
              "        Tox_Err_Friend_Query *error);\n"
              "\n")

# --- tox.c: the call, which reads the count under the lock, after tox_get_all_udp_connections() ---
ORIG_TOX_C = ("void tox_get_all_udp_connections(const Tox *tox, char *report)\n"
              "{\n"
              "    tox_lock(tox);\n"
              "    print_all_udp_connections(tox->m, report);\n"
              "    tox_unlock(tox);\n"
              "}\n")

REPL_TOX_C = ("void tox_get_all_udp_connections(const Tox *tox, char *report)\n"
              "{\n"
              "    tox_lock(tox);\n"
              "    print_all_udp_connections(tox->m, report);\n"
              "    tox_unlock(tox);\n"
              "}\n"
              "\n"
              "uint32_t tox_khandaq_friend_get_alive_received(const Tox *tox, uint32_t friend_number,\n"
              "        Tox_Err_Friend_Query *error)\n"
              "{\n"
              "    assert(tox != nullptr);\n"
              "    tox_lock(tox);\n"
              "\n"
              "    if (!m_friend_exists(tox->m, friend_number)) {\n"
              "        tox_unlock(tox);\n"
              "        SET_ERROR_PARAMETER(error, TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND);\n"
              "        return 0;\n"
              "    }\n"
              "\n"
              "    const uint32_t received = friend_con_alive_received(tox->m->fr_c, "
              "tox->m->friendlist[friend_number].friendcon_id);\n"
              "    tox_unlock(tox);\n"
              "    SET_ERROR_PARAMETER(error, TOX_ERR_FRIEND_QUERY_OK);\n"
              "    return received;\n"
              "}\n")

# Each file: its edits, in the order they are made.
PATCHES = (
    ("friend_connection.h", ((ORIG_CONN_H, REPL_CONN_H),)),
    ("friend_connection.c", ((ORIG_COUNTER, REPL_COUNTER), (ORIG_RAISE, REPL_RAISE), (ORIG_GETTER, REPL_GETTER))),
    ("tox.h", ((ORIG_TOX_H, REPL_TOX_H),)),
    ("tox.c", ((ORIG_TOX_C, REPL_TOX_C),)),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        with open(path, "r", encoding="utf-8", errors="surrogateescape") as f:
            src = f.read()

        if MARKER in src:
            print("apply_khandaq_alive_count: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_alive_count: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " a toxcore that counts no alive packets.\n")
                return 1
            src = src.replace(orig, repl, 1)

        # The same bytes on every system: lines end with LF, as in toxcore's tree.
        with open(path, "w", encoding="utf-8", errors="surrogateescape", newline="\n") as f:
            f.write(src)
        print("apply_khandaq_alive_count: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
