#!/usr/bin/env python3
# KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20): relays that stall.
#
# A relay that froze (a filter freezes a connection after its first 15 to 20 KB) is pinged every TCP_PING_FREQUENCY
# and dropped TCP_PING_TIMEOUT after a ping that got no pong; toxcore then reconnects it to the same address, where the
# handshake passes again, and tcp_relay_on_online() hands its onion slot back. Three such relays hold the onion slots
# for good: a new relay that connects beside them has no slot and no friend, so kill_nonused_tcp() closes it at once,
# and add_tcp_relay_global() drops an add for a key toxcore holds, so the next address of such a relay is never tried.
# toxcore now counts the stalls of each relay (one it had connected whose connection went TCP_CLIENT_DISCONNECTED)
# across its own reconnects, and two calls of tox.h let the app act on them:
# - tox_khandaq_drop_stalled_tcp_relays() drops each relay that stalled KHANDAQ_TCP_STALLS_TO_DROP times within
#   KHANDAQ_TCP_STALL_WINDOW seconds and through which no friend is online, gives each free onion slot to a connected
#   relay that never stalled, and returns the keys it dropped, so that their next add is a new attempt;
# - tox_khandaq_forget_tcp_relay_stalls() forgets every count and counts none for the next KHANDAQ_TCP_STALL_QUIET
#   seconds: a new network or a sleep breaks every socket at once, which says nothing of any relay.
# Both have every connected relay pinged at the next tox_iterate() (unless a ping is out), so a relay that froze is
# found within TCP_PING_TIMEOUT. A client that calls neither only counts. Nothing changes on the wire, and the TCP
# instances of groups are not touched.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-tcp-stalls.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/khandaq_tcp_stall_test.c runs it on relays on loopback.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_gc_tcp_relays.py:
#   python3 apply_khandaq_tcp_stalls.py toxcore
import os
import sys

MARKER = "KHANDAQ (wave 2, C2"

# --- TCP_connection.h: what a drop takes, its window and the quiet after a forget ---
ORIG_H_CONSTANTS = ("/** Number of TCP connections used for onion purposes. */\n"
                    "#define NUM_ONION_TCP_CONNECTIONS RECOMMENDED_FRIEND_TCP_CONNECTIONS\n"
                    "\n"
                    "typedef struct TCP_Conn_to {\n")

REPL_H_CONSTANTS = ("/** Number of TCP connections used for onion purposes. */\n"
                    "#define NUM_ONION_TCP_CONNECTIONS RECOMMENDED_FRIEND_TCP_CONNECTIONS\n"
                    "\n"
                    "/* KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20): a relay stalls when it was connected and its connection went\n"
                    " * TCP_CLIENT_DISCONNECTED (a pong missed, or the socket failed). khandaq_drop_stalled_tcp_relays() drops a relay that\n"
                    " * stalled KHANDAQ_TCP_STALLS_TO_DROP times within KHANDAQ_TCP_STALL_WINDOW seconds and through which no friend is\n"
                    " * online; khandaq_forget_tcp_relay_stalls() counts no stall for the next KHANDAQ_TCP_STALL_QUIET seconds. */\n"
                    "#define KHANDAQ_TCP_STALLS_TO_DROP 2\n"
                    "#define KHANDAQ_TCP_STALL_WINDOW 600\n"
                    "#define KHANDAQ_TCP_STALL_QUIET 60\n"
                    "\n"
                    "typedef struct TCP_Conn_to {\n")

# --- TCP_connection.h: the count of a relay, kept over toxcore's reconnects ---
ORIG_H_TCP_CON = ("    bool unsleep; /* set to 1 to unsleep connection. */\n"
                  "} TCP_con;\n")

REPL_H_TCP_CON = ("    bool unsleep; /* set to 1 to unsleep connection. */\n"
                  "\n"
                  "    /* KHANDAQ (wave 2, C2): the stalls of this relay counted since khandaq_first_stall (monotonic seconds). They\n"
                  "     * outlast the reconnects of toxcore; a stall more than KHANDAQ_TCP_STALL_WINDOW seconds after the first one\n"
                  "     * counted starts the count again. */\n"
                  "    uint16_t khandaq_stalls;\n"
                  "    uint64_t khandaq_first_stall;\n"
                  "} TCP_con;\n")

# --- TCP_connection.h: the declarations of the drop and the forget ---
ORIG_H_CALLS = ("int kill_tcp_relay_connection(TCP_Connections *tcp_c, int tcp_connections_number);\n"
                "\n"
                "non_null(1, 2) nullable(3)\n"
                "void do_tcp_connections(const Logger *logger, TCP_Connections *tcp_c, void *userdata);\n")

REPL_H_CALLS = ("int kill_tcp_relay_connection(TCP_Connections *tcp_c, int tcp_connections_number);\n"
                "\n"
                "/** @brief KHANDAQ (wave 2, C2; docs/NETWORK.md rules 16 to 18): drops each relay that stalled\n"
                " * KHANDAQ_TCP_STALLS_TO_DROP times within KHANDAQ_TCP_STALL_WINDOW seconds and through which no friend is online,\n"
                " * gives each free onion slot to a connected relay that never stalled, and has every connected relay pinged at the\n"
                " * next do_tcp_connections() (unless a ping is out already).\n"
                " *\n"
                " * @param dropped_keys Room for max_keys relay public keys of CRYPTO_PUBLIC_KEY_SIZE bytes each; NULL only with\n"
                " *   max_keys 0.\n"
                " * @return How many relays were dropped, also when that is more than max_keys; the keys of the first max_keys of them\n"
                " *   are written.\n"
                " */\n"
                "non_null(1) nullable(2)\n"
                "uint32_t khandaq_drop_stalled_tcp_relays(TCP_Connections *tcp_c, uint8_t *dropped_keys, uint32_t max_keys);\n"
                "\n"
                "/** @brief KHANDAQ (wave 2, C2; docs/NETWORK.md rule 19): forgets the stalls of every relay, counts none for the next\n"
                " * KHANDAQ_TCP_STALL_QUIET seconds, and has every connected relay pinged at the next do_tcp_connections() (unless a\n"
                " * ping is out already).\n"
                " */\n"
                "non_null()\n"
                "void khandaq_forget_tcp_relay_stalls(TCP_Connections *tcp_c);\n"
                "\n"
                "non_null(1, 2) nullable(3)\n"
                "void do_tcp_connections(const Logger *logger, TCP_Connections *tcp_c, void *userdata);\n")

# --- TCP_connection.c: the quiet after a forget ---
ORIG_QUIET = ("    bool onion_status;\n"
              "    uint16_t onion_num_conns;\n"
              "};\n")

REPL_QUIET = ("    bool onion_status;\n"
              "    uint16_t onion_num_conns;\n"
              "\n"
              "    /* KHANDAQ (wave 2, C2): no stall counts before this time (monotonic seconds), see\n"
              "     * khandaq_forget_tcp_relay_stalls(). */\n"
              "    uint64_t khandaq_quiet_until;\n"
              "};\n")

# --- TCP_connection.c: the count, the drop and the forget ---
ORIG_CALLS = ("    return temp;\n"
              "}\n"
              "\n"
              "non_null(1, 2) nullable(3)\n"
              "static void do_tcp_conns(const Logger *logger, TCP_Connections *tcp_c, void *userdata)\n")

REPL_CALLS = ("    return temp;\n"
              "}\n"
              "\n"
              "/** @brief KHANDAQ (wave 2, C2; docs/NETWORK.md rule 15): counts a stall of a relay that was connected.\n"
              " *\n"
              " * A stall more than KHANDAQ_TCP_STALL_WINDOW seconds after the first one counted starts the count again, and none\n"
              " * counts before khandaq_quiet_until. The count is kept in the TCP_con, which toxcore's reconnect keeps.\n"
              " */\n"
              "non_null()\n"
              "static void khandaq_count_tcp_stall(const TCP_Connections *tcp_c, TCP_con *tcp_con)\n"
              "{\n"
              "    const uint64_t now = mono_time_get(tcp_c->mono_time);\n"
              "\n"
              "    if (now < tcp_c->khandaq_quiet_until) {\n"
              "        return;\n"
              "    }\n"
              "\n"
              "    if (tcp_con->khandaq_stalls == 0 || now - tcp_con->khandaq_first_stall > KHANDAQ_TCP_STALL_WINDOW) {\n"
              "        tcp_con->khandaq_stalls = 0;\n"
              "        tcp_con->khandaq_first_stall = now;\n"
              "    }\n"
              "\n"
              "    if (tcp_con->khandaq_stalls < UINT16_MAX) {\n"
              "        ++tcp_con->khandaq_stalls;\n"
              "    }\n"
              "\n"
              "    LOGGER_DEBUG(tcp_c->logger, \"KHANDAQ C2: relay stalled, %u time(s) in %u s\",\n"
              "                 (unsigned int)tcp_con->khandaq_stalls, (unsigned int)(now - tcp_con->khandaq_first_stall));\n"
              "}\n"
              "\n"
              "/** KHANDAQ (wave 2, C2): whether a friend is online through relay `tcp_connections_number`. */\n"
              "non_null()\n"
              "static bool khandaq_tcp_relay_has_online_friend(const TCP_Connections *tcp_c, uint32_t tcp_connections_number)\n"
              "{\n"
              "    for (uint32_t i = 0; i < tcp_c->connections_length; ++i) {\n"
              "        const TCP_Connection_to *con_to = get_connection(tcp_c, i);\n"
              "\n"
              "        if (con_to == nullptr) {\n"
              "            continue;\n"
              "        }\n"
              "\n"
              "        for (uint32_t j = 0; j < MAX_FRIEND_TCP_CONNECTIONS; ++j) {\n"
              "            if (con_to->connections[j].tcp_connection == tcp_connections_number + 1\n"
              "                    && con_to->connections[j].status == TCP_CONNECTIONS_STATUS_ONLINE) {\n"
              "                return true;\n"
              "            }\n"
              "        }\n"
              "    }\n"
              "\n"
              "    return false;\n"
              "}\n"
              "\n"
              "/** KHANDAQ (wave 2, C2; docs/NETWORK.md rule 18): has every connected relay pinged at the next do_tcp_conns(), so\n"
              " * that one that froze since its last pong is found within TCP_PING_TIMEOUT. */\n"
              "non_null()\n"
              "static void khandaq_ping_connected_tcp_relays(const TCP_Connections *tcp_c)\n"
              "{\n"
              "    for (uint32_t i = 0; i < tcp_c->tcp_connections_length; ++i) {\n"
              "        const TCP_con *tcp_con = get_tcp_connection(tcp_c, i);\n"
              "\n"
              "        if (tcp_con != nullptr && tcp_con->status == TCP_CONN_CONNECTED) {\n"
              "            tcp_con_ping_soon(tcp_con->connection, tcp_c->mono_time);\n"
              "        }\n"
              "    }\n"
              "}\n"
              "\n"
              "uint32_t khandaq_drop_stalled_tcp_relays(TCP_Connections *tcp_c, uint8_t *dropped_keys, uint32_t max_keys)\n"
              "{\n"
              "    uint32_t num_dropped = 0;\n"
              "\n"
              "    for (uint32_t i = 0; i < tcp_c->tcp_connections_length; ++i) {\n"
              "        const TCP_con *tcp_con = get_tcp_connection(tcp_c, i);\n"
              "\n"
              "        if (tcp_con == nullptr || tcp_con->khandaq_stalls < KHANDAQ_TCP_STALLS_TO_DROP\n"
              "                || khandaq_tcp_relay_has_online_friend(tcp_c, i)) {\n"
              "            continue;\n"
              "        }\n"
              "\n"
              "        if (dropped_keys != nullptr && num_dropped < max_keys) {\n"
              "            const uint8_t *relay_pk = tcp_con->status == TCP_CONN_SLEEPING\n"
              "                                      ? tcp_con->relay_pk : tcp_con_public_key(tcp_con->connection);\n"
              "            memcpy(dropped_keys + (size_t)num_dropped * CRYPTO_PUBLIC_KEY_SIZE, relay_pk, CRYPTO_PUBLIC_KEY_SIZE);\n"
              "        }\n"
              "\n"
              "        LOGGER_INFO(tcp_c->logger, \"KHANDAQ C2: dropping relay %u: it stalled %u time(s) in %u s, no friend online \"\n"
              "                    \"through it\", i, (unsigned int)tcp_con->khandaq_stalls,\n"
              "                    (unsigned int)(mono_time_get(tcp_c->mono_time) - tcp_con->khandaq_first_stall));\n"
              "\n"
              "        // Frees its onion slot and its friend links; the array keeps the index of every other relay.\n"
              "        kill_tcp_relay_connection(tcp_c, i);\n"
              "        ++num_dropped;\n"
              "    }\n"
              "\n"
              "    for (uint32_t i = 0; i < tcp_c->tcp_connections_length && tcp_c->onion_status\n"
              "            && tcp_c->onion_num_conns < NUM_ONION_TCP_CONNECTIONS; ++i) {\n"
              "        TCP_con *tcp_con = get_tcp_connection(tcp_c, i);\n"
              "\n"
              "        if (tcp_con != nullptr && tcp_con->status == TCP_CONN_CONNECTED && !tcp_con->onion\n"
              "                && tcp_con->khandaq_stalls == 0) {\n"
              "            tcp_con->onion = 1;\n"
              "            ++tcp_c->onion_num_conns;\n"
              "        }\n"
              "    }\n"
              "\n"
              "    khandaq_ping_connected_tcp_relays(tcp_c);\n"
              "\n"
              "    return num_dropped;\n"
              "}\n"
              "\n"
              "void khandaq_forget_tcp_relay_stalls(TCP_Connections *tcp_c)\n"
              "{\n"
              "    for (uint32_t i = 0; i < tcp_c->tcp_connections_length; ++i) {\n"
              "        TCP_con *tcp_con = get_tcp_connection(tcp_c, i);\n"
              "\n"
              "        if (tcp_con != nullptr) {\n"
              "            tcp_con->khandaq_stalls = 0;\n"
              "            tcp_con->khandaq_first_stall = 0;\n"
              "        }\n"
              "    }\n"
              "\n"
              "    tcp_c->khandaq_quiet_until = mono_time_get(tcp_c->mono_time) + KHANDAQ_TCP_STALL_QUIET;\n"
              "    khandaq_ping_connected_tcp_relays(tcp_c);\n"
              "}\n"
              "\n"
              "non_null(1, 2) nullable(3)\n"
              "static void do_tcp_conns(const Logger *logger, TCP_Connections *tcp_c, void *userdata)\n")

# --- TCP_connection.c: the stall counted in the reconnect branch of do_tcp_conns ---
ORIG_COUNT = ("            if (tcp_con_status(tcp_con->connection) == TCP_CLIENT_DISCONNECTED) {\n"
              "                if (tcp_con->status == TCP_CONN_CONNECTED) {\n"
              "                    reconnect_tcp_relay_connection(tcp_c, i);\n")

REPL_COUNT = ("            if (tcp_con_status(tcp_con->connection) == TCP_CLIENT_DISCONNECTED) {\n"
              "                if (tcp_con->status == TCP_CONN_CONNECTED) {\n"
              "                    // KHANDAQ (wave 2, C2; docs/NETWORK.md rule 15): a relay that was connected stalled.\n"
              "                    khandaq_count_tcp_stall(tcp_c, tcp_con);\n"
              "                    reconnect_tcp_relay_connection(tcp_c, i);\n")

# --- TCP_client.h: the declaration of the ping at the next iteration ---
ORIG_PING_SOON_DECL = ("non_null()\n"
                       "void tcp_con_set_custom_uint(TCP_Client_Connection *con, uint32_t value);\n"
                       "\n"
                       "/** Create new TCP connection to ip_port/public_key */\n")

REPL_PING_SOON_DECL = ("non_null()\n"
                       "void tcp_con_set_custom_uint(TCP_Client_Connection *con, uint32_t value);\n"
                       "\n"
                       "/** @brief KHANDAQ (wave 2, C2; docs/NETWORK.md rule 18): has the next do_TCP_connection() of a confirmed connection\n"
                       " * ping the relay, unless a ping is out already: its timeout then stands.\n"
                       " */\n"
                       "non_null()\n"
                       "void tcp_con_ping_soon(TCP_Client_Connection *con, const Mono_Time *mono_time);\n"
                       "\n"
                       "/** Create new TCP connection to ip_port/public_key */\n")

# --- TCP_client.c: the ping at the next iteration, unless one is out ---
ORIG_PING_SOON = ("void tcp_con_set_custom_uint(TCP_Client_Connection *con, uint32_t value)\n"
                  "{\n"
                  "    con->custom_uint = value;\n"
                  "}\n")

REPL_PING_SOON = ("void tcp_con_set_custom_uint(TCP_Client_Connection *con, uint32_t value)\n"
                  "{\n"
                  "    con->custom_uint = value;\n"
                  "}\n"
                  "\n"
                  "void tcp_con_ping_soon(TCP_Client_Connection *con, const Mono_Time *mono_time)\n"
                  "{\n"
                  "    /* KHANDAQ (wave 2, C2): while a ping is out, moving last_pinged back would have a new ping replace it, and its\n"
                  "     * TCP_PING_TIMEOUT start over, at every call: a relay that froze would never be found. */\n"
                  "    if (con->ping_id != 0) {\n"
                  "        return;\n"
                  "    }\n"
                  "\n"
                  "    const uint64_t now = mono_time_get(mono_time);\n"
                  "    con->last_pinged = now > TCP_PING_FREQUENCY ? now - TCP_PING_FREQUENCY : 0;\n"
                  "}\n")

# --- tox.h: the two calls of tox.h, beside tox_get_all_tcp_relays ---
ORIG_TOX_H = ("void tox_get_all_tcp_relays(const Tox *tox, char *report);\n"
              "\n"
              "/**\n"
              " * Get a report as utf-8 encoded string of all udp connections (friend connections and NGC group chats).\n")

REPL_TOX_H = ("void tox_get_all_tcp_relays(const Tox *tox, char *report);\n"
              "\n"
              "/**\n"
              " * KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20). Drops each TCP relay of the messenger that\n"
              " * stalled KHANDAQ_TCP_STALLS_TO_DROP (2) times within KHANDAQ_TCP_STALL_WINDOW (600) seconds and\n"
              " * through which no friend is online, gives each free onion slot to a connected relay that never\n"
              " * stalled, and has every connected relay pinged at the next tox_iterate. The TCP instances of\n"
              " * groups are not touched.\n"
              " *\n"
              " * @param dropped_keys Room for max_keys relay public keys of TOX_PUBLIC_KEY_SIZE bytes each; NULL\n"
              " *   only with max_keys 0.\n"
              " * @return How many relays were dropped, also when that is more than max_keys; the keys of the first\n"
              " *   max_keys of them are written.\n"
              " *\n"
              " * Call it on the thread that calls tox_iterate.\n"
              " */\n"
              "uint32_t tox_khandaq_drop_stalled_tcp_relays(Tox *tox, uint8_t *dropped_keys, uint32_t max_keys);\n"
              "\n"
              "/**\n"
              " * KHANDAQ (wave 2, C2). Forgets the stalls of every relay of the messenger, counts none for the\n"
              " * next KHANDAQ_TCP_STALL_QUIET (60) seconds, and has every connected relay pinged at the next\n"
              " * tox_iterate. Call it on the thread that calls tox_iterate.\n"
              " */\n"
              "void tox_khandaq_forget_tcp_relay_stalls(Tox *tox);\n"
              "\n"
              "/**\n"
              " * Get a report as utf-8 encoded string of all udp connections (friend connections and NGC group chats).\n")

# --- tox.c: the two calls, on the messenger's relays ---
ORIG_TOX_C = ("    print_all_tcp_relays(tox->m, report);\n"
              "    tox_unlock(tox);\n"
              "}\n"
              "\n"
              "void tox_get_all_udp_connections(const Tox *tox, char *report)\n")

REPL_TOX_C = ("    print_all_tcp_relays(tox->m, report);\n"
              "    tox_unlock(tox);\n"
              "}\n"
              "\n"
              "uint32_t tox_khandaq_drop_stalled_tcp_relays(Tox *tox, uint8_t *dropped_keys, uint32_t max_keys)\n"
              "{\n"
              "    assert(tox != nullptr);\n"
              "    // KHANDAQ (wave 2, C2): the messenger's relays only; a group's TCP instance is chat->tcp_conn.\n"
              "    tox_lock(tox);\n"
              "    const uint32_t num_dropped = khandaq_drop_stalled_tcp_relays(nc_get_tcp_c(tox->m->net_crypto), dropped_keys,\n"
              "                                 max_keys);\n"
              "    tox_unlock(tox);\n"
              "    return num_dropped;\n"
              "}\n"
              "\n"
              "void tox_khandaq_forget_tcp_relay_stalls(Tox *tox)\n"
              "{\n"
              "    assert(tox != nullptr);\n"
              "    tox_lock(tox);\n"
              "    khandaq_forget_tcp_relay_stalls(nc_get_tcp_c(tox->m->net_crypto));\n"
              "    tox_unlock(tox);\n"
              "}\n"
              "\n"
              "void tox_get_all_udp_connections(const Tox *tox, char *report)\n")

PATCHES = (
    ("TCP_connection.h", ((ORIG_H_CONSTANTS, REPL_H_CONSTANTS), (ORIG_H_TCP_CON, REPL_H_TCP_CON), (ORIG_H_CALLS, REPL_H_CALLS),)),
    ("TCP_connection.c", ((ORIG_QUIET, REPL_QUIET), (ORIG_CALLS, REPL_CALLS), (ORIG_COUNT, REPL_COUNT),)),
    ("TCP_client.h", ((ORIG_PING_SOON_DECL, REPL_PING_SOON_DECL),)),
    ("TCP_client.c", ((ORIG_PING_SOON, REPL_PING_SOON),)),
    ("tox.h", ((ORIG_TOX_H, REPL_TOX_H),)),
    ("tox.c", ((ORIG_TOX_C, REPL_TOX_C),)),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_tcp_stalls: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_tcp_stalls: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " relays that stall and keep the onion slots for good.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_tcp_stalls: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
