#!/usr/bin/env python3
# KHANDAQ (docs/NETWORK.md rule 70, quiet links): toxcore drops the links its friends have dropped by now, when the
# JNI library asks it to, after a pause of its loop.
#
# A friend's toxcore drops our link once no alive packet of ours came for FRIEND_CONNECTION_TIMEOUT (32 s), and its
# drop does not always reach us: the packet that ends the link goes once, on a way that may be gone. Back from a
# pause of the loop that long, an alive packet of the friend that waited in the socket kept the link up on our side
# for 32 s more, while toxcore turned away the friend's new handshakes from the same DHT key: the friend read online
# to us, and we read offline to them. tox_khandaq_drop_quiet_friend_links() first moves toxcore's clock as
# tox_iterate does, under the same lock, then takes down each link that is up and that no alive packet of ours went
# to for 32 s or more, the way toxcore's own timeout does: its crypto connection killed with the packet that ends it,
# then the friend offline through the status callbacks, with the user data given. A link still being made stays.
# Nothing changes on the wire.
#
# The JNI library calls it with no user data, as it calls tox_iterate, right before the first tox_iterate after a
# pause of its loop (LoopPause); toxcore's clock counts the time the device slept (rule 65, boot_clock.h), so that
# the 32 s are the friend's.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-quiet-links.py holds them together and
# proves that this script turns the desktop's files without the change into them, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/khandaq_quiet_links_test.c runs it, here on Android's toxcore too
# (jni-c-toxcore/test/run_quiet_links_test.sh).
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_onion_self.py:
#   python3 apply_khandaq_quiet_links.py toxcore
import os
import sys

MARKER = "drop_quiet"

# --- friend_connection.h: the declaration of the drop, before new_friend_connection() ---
ORIG_CONN_H = ("/** @brief Create a new friend connection.\n"
               " * If one to that real public key already exists, increase lock count and return it.\n"
               " *\n"
               " * @retval -1 on failure.\n"
               " * @return connection id on success.\n"
               " */\n"
               "non_null()\n"
               "int new_friend_connection(Friend_Connections *fr_c, const uint8_t *real_public_key);\n")

REPL_CONN_H = ("/** KHANDAQ (docs/NETWORK.md rule 70): drops the link of each friend that is up while no alive "
               "packet went to the\n"
               " * friend over it for FRIEND_CONNECTION_TIMEOUT seconds or more, as the friend has dropped it by "
               "then; a link that is\n"
               " * being made is left as it is. Call it after mono_time_update(), with the userdata of the "
               "callbacks.\n"
               " *\n"
               " * @return how many links were dropped.\n"
               " */\n"
               "non_null(1) nullable(2)\n"
               "uint32_t friend_connections_drop_quiet(Friend_Connections *fr_c, void *userdata);\n"
               "\n"
               "/** @brief Create a new friend connection.\n"
               " * If one to that real public key already exists, increase lock count and return it.\n"
               " *\n"
               " * @retval -1 on failure.\n"
               " * @return connection id on success.\n"
               " */\n"
               "non_null()\n"
               "int new_friend_connection(Friend_Connections *fr_c, const uint8_t *real_public_key);\n")

# --- friend_connection.c: the drop, as the timeout of do_friend_connections() takes a link ---
ORIG_CONN_C = ("/** @brief Create a new friend connection.\n"
               " * If one to that real public key already exists, increase lock count and return it.\n"
               " *\n"
               " * @retval -1 on failure.\n"
               " * @return connection id on success.\n"
               " */\n"
               "int new_friend_connection(Friend_Connections *fr_c, const uint8_t *real_public_key)\n"
               "{\n")

REPL_CONN_C = ("/** KHANDAQ (docs/NETWORK.md rule 70): drops the link of each friend that is up while no alive "
               "packet went to the\n"
               " * friend over it for FRIEND_CONNECTION_TIMEOUT seconds or more, at the time of the last "
               "mono_time_update(), as the\n"
               " * friend's own timeout has dropped it by then. After a time without a pass, an alive packet of the "
               "friend that\n"
               " * waited in the socket would keep such a link up here for FRIEND_CONNECTION_TIMEOUT seconds more, "
               "and the friend's\n"
               " * new handshake is turned away while it is up. A link that is being made is left as it is.\n"
               " *\n"
               " * @return how many links were dropped.\n"
               " */\n"
               "uint32_t friend_connections_drop_quiet(Friend_Connections *fr_c, void *userdata)\n"
               "{\n"
               "    const uint64_t temp_time = mono_time_get(fr_c->mono_time);\n"
               "    uint32_t dropped = 0;\n"
               "\n"
               "    for (uint32_t i = 0; i < fr_c->num_cons; ++i) {\n"
               "        Friend_Conn *const friend_con = get_conn(fr_c, i);\n"
               "\n"
               "        if (friend_con == nullptr || friend_con->status != FRIENDCONN_STATUS_CONNECTED\n"
               "                || friend_con->crypt_connection_id == -1) {\n"
               "            continue;\n"
               "        }\n"
               "\n"
               "        if (friend_con->ping_lastsent + FRIEND_CONNECTION_TIMEOUT <= temp_time) {\n"
               "            crypto_kill(fr_c->net_crypto, friend_con->crypt_connection_id);\n"
               "            friend_con->crypt_connection_id = -1;\n"
               "            handle_status(fr_c, i, false, userdata); /* Going offline. */\n"
               "            ++dropped;\n"
               "        }\n"
               "    }\n"
               "\n"
               "    return dropped;\n"
               "}\n"
               "\n"
               "/** @brief Create a new friend connection.\n"
               " * If one to that real public key already exists, increase lock count and return it.\n"
               " *\n"
               " * @retval -1 on failure.\n"
               " * @return connection id on success.\n"
               " */\n"
               "int new_friend_connection(Friend_Connections *fr_c, const uint8_t *real_public_key)\n"
               "{\n")

# --- tox.h: the call, at the end of toxcore's API ---
ORIG_TOX_H = ("#ifdef __cplusplus\n"
              "}\n"
              "#endif\n"
              "\n"
              "//!TOKSTYLE-\n")

REPL_TOX_H = ("/**\n"
              " * KHANDAQ (docs/NETWORK.md rule 70). Drops the link of each friend that is up while no alive "
              "packet\n"
              " * went to the friend for FRIEND_CONNECTION_TIMEOUT (32) seconds or more, by the clock of the tox "
              "as\n"
              " * it reads now, as the friend has dropped the link on its side by then; a link that is being made "
              "is\n"
              " * left as it is. Call it on the thread that calls tox_iterate, before the first tox_iterate after "
              "a\n"
              " * time without one: an alive packet of the friend that waited in the socket would keep such a link\n"
              " * up for 32 seconds more, and the friend's new handshake is turned away while it is up. For each "
              "link\n"
              " * so dropped the friend connection status callback is called with TOX_CONNECTION_NONE and "
              "user_data,\n"
              " * as from tox_iterate.\n"
              " *\n"
              " * @return How many links were dropped.\n"
              " */\n"
              "uint32_t tox_khandaq_drop_quiet_friend_links(Tox *tox, void *user_data);\n"
              "\n"
              "#ifdef __cplusplus\n"
              "}\n"
              "#endif\n"
              "\n"
              "//!TOKSTYLE-\n")

# --- tox.c: the call, at the end of the file: the clock moved and the links dropped under the lock ---
APPEND_TOX_C = ("\n"
                "uint32_t tox_khandaq_drop_quiet_friend_links(Tox *tox, void *user_data)\n"
                "{\n"
                "    assert(tox != nullptr);\n"
                "    tox_lock(tox);\n"
                "\n"
                "    mono_time_update(tox->mono_time);\n"
                "\n"
                "    struct Tox_Userdata tox_data = { tox, user_data };\n"
                "    const uint32_t dropped = friend_connections_drop_quiet(tox->m->fr_c, &tox_data);\n"
                "\n"
                "    tox_unlock(tox);\n"
                "    return dropped;\n"
                "}\n")

# Each file: its edits, then the text it ends with now.
PATCHES = (
    ("friend_connection.h", ((ORIG_CONN_H, REPL_CONN_H),), ""),
    ("friend_connection.c", ((ORIG_CONN_C, REPL_CONN_C),), ""),
    ("tox.h", ((ORIG_TOX_H, REPL_TOX_H),), ""),
    ("tox.c", (), APPEND_TOX_C),
)


def main(src_dir):
    for name, edits, append in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_quiet_links: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_quiet_links: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " a toxcore that keeps the links its friends dropped.\n")
                return 1
            src = src.replace(orig, repl, 1)

        if append:
            if not src.endswith("}\n"):
                sys.stderr.write("apply_khandaq_quiet_links: " + path + " does not end with a function -- toxcore"
                                 " may have changed; aborting so the build does not ship a toxcore that keeps the"
                                 " links its friends dropped.\n")
                return 1
            src += append

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_quiet_links: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
