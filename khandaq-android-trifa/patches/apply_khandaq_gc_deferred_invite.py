#!/usr/bin/env python3
# KHANDAQ (gc deferred invite): a member restored from its save connects when the first member it meets has just joined.
#
# The demo contact founds its group once and restores it from its save at every start; any client does the same with
# its groups. A group loaded from a save starts connecting, and connects only through a sync: after a handshake each
# side sends the other an invite request, and the invite response starts the sync request and response that make the
# group connected (handle_gc_sync_response). A member that has just joined has no shared state, and dropped an invite
# request that came before it had one ("we aren't synced yet; ignore request"). So when a restored founder invited a
# friend, the newcomer synced from the founder and dropped the founder's own request: the founder stayed connecting,
# sent no pings, and gave the group's topic to nobody.
# - Before 0.2.60 the newcomer timed the silent founder out (GC_CONFIRMED_PEER_TIMEOUT, 58 s) and came back through a
#   new handshake, whose invite request it then answered: the founder connected 60 to 90 s after the join.
# - Since 0.2.60 (group roaming) the newcomer sends a peer info request to a peer silent for a ping and a half
#   (GC_SILENT_PEER_PROBE_TIMEOUT, 18 s); the founder answers it, the timeout never comes, and the founder stays
#   connecting for good.
#
# Two changes, each enough on its own, so that a fixed client on either side ends the wait:
# - a member without the shared state keeps an invite request instead of dropping it, one per peer (a newer request
#   of the peer takes its place), and answers it once it has the state, as if it came then, unless the peer pings it
#   first (do_deferred_invite_requests(), each iteration). Only a connected member pings
#   (do_gc_ping_and_key_rotation()), and it pings a member it has just added within 13 s (peer_add() puts the first
#   ping 6 to 11 s off, looked at every 2 s): its ping drops the request (handle_gc_ping()), and a request still kept
#   GC_DEFERRED_INVITE_REQUEST_WAIT (15 s) after it came is of a member that is not connected. So a join to a connected
#   member goes as before. Answered at once, the request made the inviter of every join sync from the newcomer too,
#   and a founder that changed the group just then took the newcomer's older topic for an error
#   (auto_tests/group_save_test.c). A kept request is also dropped with the peer, when the peer's connection is no
#   longer handshaked, and after GC_DEFERRED_INVITE_REQUEST_TIMEOUT (58 s) without the state. With a shared state a
#   request is answered as before;
# - a member still connecting, whose invite request of this session the peer has not answered, sends it once more
#   right after the shared state it gives the peer in a sync response (send_gc_invite_request_again()). It comes to
#   the peer after the state, and a peer of any version answers it.
# The restored member connects right after the newcomer's sync when it has the change, and about 15 s after the join
# when only the newcomer has it. Nothing new goes on the wire: an invite request and its response, as after every
# handshake.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-gc-deferred-invite.py holds them together,
# and khandaq-desktop/buildscripts/toxcore/auto_tests/group_restored_founder_test.c runs it on two local toxes.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_tcp_stalls.py:
#   python3 apply_khandaq_gc_deferred_invite.py toxcore
import os
import sys

MARKER = "KHANDAQ (gc deferred invite)"

# --- group_common.h: the invite request kept of each peer, and whether the peer answered ours ---
ORIG_CONNECTION_FIELDS = ("    bool        pending_delete;  /* true if this peer has been marked for deletion */\n"
                          "    GC_Exit_Info exit_info;\n"
                          "} GC_Connection;\n")

REPL_CONNECTION_FIELDS = ("    bool        pending_delete;  /* true if this peer has been marked for deletion */\n"
                          "    GC_Exit_Info exit_info;\n"
                          "\n"
                          "    /* KHANDAQ (gc deferred invite): the invite request the peer sent before we had the group's shared state, kept\n"
                          "     * to be answered once we have it unless the peer pings us first (do_deferred_invite_requests()): its data, its\n"
                          "     * length and when it came. One per peer; dropped with the peer, by a ping of the peer, and after\n"
                          "     * GC_DEFERRED_INVITE_REQUEST_TIMEOUT. */\n"
                          "    bool        deferred_invite_request;\n"
                          "    uint16_t    deferred_invite_request_length;\n"
                          "    uint64_t    deferred_invite_request_time;\n"
                          "    uint8_t     deferred_invite_request_data[sizeof(uint16_t) + MAX_GC_PASSWORD_SIZE];\n"
                          "\n"
                          "    /* KHANDAQ (gc deferred invite): the peer has not answered our invite request of this session, and whether it\n"
                          "     * went again (send_gc_invite_request_again()). */\n"
                          "    bool        invite_request_unanswered;\n"
                          "    bool        invite_request_sent_again;\n"
                          "} GC_Connection;\n")

# --- group_chats.c: the sync request handler calls the function that sends our request again, defined after it ---
ORIG_FORWARD = "non_null() static bool send_peer_topic(const GC_Chat *chat, GC_Connection *gconn);\n"

REPL_FORWARD = ("non_null() static bool send_peer_topic(const GC_Chat *chat, GC_Connection *gconn);\n"
                "non_null() static void send_gc_invite_request_again(const GC_Chat *chat, GC_Connection *gconn);\n")

# --- group_chats.c: our unanswered invite request goes again after the shared state we give the peer ---
ORIG_SYNC_REQUEST_END = ("    if (!sync_response_send_state(chat, gconn, peer_number, sync_flags)) {\n"
                         "        return -3;\n"
                         "    }\n"
                         "\n"
                         "    return 0;\n"
                         "}\n")

REPL_SYNC_REQUEST_END = ("    if (!sync_response_send_state(chat, gconn, peer_number, sync_flags)) {\n"
                         "        return -3;\n"
                         "    }\n"
                         "\n"
                         "    // KHANDAQ (gc deferred invite): see send_gc_invite_request_again().\n"
                         "    if ((sync_flags & GF_STATE) > 0) {\n"
                         "        send_gc_invite_request_again(chat, gconn);\n"
                         "    }\n"
                         "\n"
                         "    return 0;\n"
                         "}\n")

# --- group_chats.c: an invite request we send waits for its answer ---
ORIG_SEND_REQUEST = ("    return send_lossless_group_packet(chat, gconn, data, length, GP_INVITE_REQUEST);\n"
                     "}\n")

REPL_SEND_REQUEST = ("    if (!send_lossless_group_packet(chat, gconn, data, length, GP_INVITE_REQUEST)) {\n"
                     "        return false;\n"
                     "    }\n"
                     "\n"
                     "    // KHANDAQ (gc deferred invite): see send_gc_invite_request_again().\n"
                     "    gconn->invite_request_unanswered = true;\n"
                     "    gconn->invite_request_sent_again = false;\n"
                     "    return true;\n"
                     "}\n")

# --- group_chats.c: the answer came; the request goes again only while it has not ---
ORIG_INVITE_RESPONSE = ("static int handle_gc_invite_response(GC_Chat *chat, GC_Connection *gconn)\n"
                        "{\n"
                        "    const uint16_t flags = GF_PEERS | GF_TOPIC | GF_STATE;\n"
                        "\n"
                        "    if (!send_gc_sync_request(chat, gconn, flags)) {\n"
                        "        return -1;\n"
                        "    }\n"
                        "\n"
                        "    return 0;\n"
                        "}\n")

REPL_INVITE_RESPONSE = ("static int handle_gc_invite_response(GC_Chat *chat, GC_Connection *gconn)\n"
                        "{\n"
                        "    // KHANDAQ (gc deferred invite): see send_gc_invite_request_again().\n"
                        "    gconn->invite_request_unanswered = false;\n"
                        "\n"
                        "    const uint16_t flags = GF_PEERS | GF_TOPIC | GF_STATE;\n"
                        "\n"
                        "    if (!send_gc_sync_request(chat, gconn, flags)) {\n"
                        "        return -1;\n"
                        "    }\n"
                        "\n"
                        "    return 0;\n"
                        "}\n"
                        "\n"
                        "/** @brief KHANDAQ (gc deferred invite): sends our invite request to the peer of `gconn` once more, right after the\n"
                        " * shared state we sent it in a sync response (handle_gc_sync_request()), while we are still connecting and the\n"
                        " * peer has not answered our request of this session.\n"
                        " *\n"
                        " * A member restored from its save (a founder that restarted, say) has the group's state, and connects only through\n"
                        " * the sync an invite response starts. A member that has just joined answers no invite request until it has the\n"
                        " * shared state, and a toxcore without do_deferred_invite_requests() dropped ours: the newcomer synced from us, and\n"
                        " * we stayed connecting. Sent after our state, the request comes to the peer when it has it.\n"
                        " */\n"
                        "non_null()\n"
                        "static void send_gc_invite_request_again(const GC_Chat *chat, GC_Connection *gconn)\n"
                        "{\n"
                        "    if (chat->connection_state == CS_CONNECTED || !gconn->invite_request_unanswered\n"
                        "            || gconn->invite_request_sent_again) {\n"
                        "        return;\n"
                        "    }\n"
                        "\n"
                        "    if (send_gc_invite_request(chat, gconn)) {\n"
                        "        gconn->invite_request_sent_again = true;\n"
                        "        LOGGER_DEBUG(chat->log, \"Sent our unanswered invite request again, after our shared state\");\n"
                        "    }\n"
                        "}\n")

# --- group_chats.c: how long a request is kept, and how it is kept ---
ORIG_DEFER = "/** @brief Handles an invite request and verifies that the correct password has been supplied\n"

REPL_DEFER = ("/** KHANDAQ (gc deferred invite): how long an invite request that came before we had the group's shared state is\n"
              " * kept: as long as we wait for a confirmed peer that sends nothing. */\n"
              "#define GC_DEFERRED_INVITE_REQUEST_TIMEOUT GC_CONFIRMED_PEER_TIMEOUT\n"
              "\n"
              "/** KHANDAQ (gc deferred invite): how long a kept invite request waits for a ping of its peer before it is answered.\n"
              " * Only a connected member pings, and it pings a member it has just added within 13 s: peer_add() puts the first ping\n"
              " * 6 to 11 s off, and do_gc_ping_and_key_rotation() looks every GC_DO_PINGS_INTERVAL (2 s). */\n"
              "#define GC_DEFERRED_INVITE_REQUEST_WAIT (GC_PING_TIMEOUT + 3)\n"
              "\n"
              "/** @brief KHANDAQ (gc deferred invite): keeps the invite request of the peer, which came before we had the group's\n"
              " * shared state, to be answered once we have it unless the peer pings us first (do_deferred_invite_requests()). A\n"
              " * newer request of the peer takes the place of an older one.\n"
              " */\n"
              "non_null()\n"
              "static void defer_gc_invite_request(const GC_Chat *chat, uint32_t peer_number, const uint8_t *data, uint16_t length)\n"
              "{\n"
              "    GC_Connection *gconn = get_gc_connection(chat, peer_number);\n"
              "\n"
              "    if (gconn == nullptr) {\n"
              "        return;\n"
              "    }\n"
              "\n"
              "    const uint16_t kept = min_u16(length, (uint16_t)sizeof(gconn->deferred_invite_request_data));\n"
              "\n"
              "    memcpy(gconn->deferred_invite_request_data, data, kept);\n"
              "    gconn->deferred_invite_request_length = kept;\n"
              "    gconn->deferred_invite_request_time = mono_time_get(chat->mono_time);\n"
              "    gconn->deferred_invite_request = true;\n"
              "    LOGGER_DEBUG(chat->log, \"Kept an invite request until we have the shared state\");\n"
              "}\n"
              "\n"
              "/** @brief Handles an invite request and verifies that the correct password has been supplied\n")

# --- group_chats.c: a request that comes before the shared state is kept, not dropped ---
ORIG_INVITE_REQUEST = ("    if (chat->shared_state.version == 0) {  // we aren't synced yet; ignore request\n"
                       "        return 0;\n"
                       "    }\n"
                       "\n"
                       "    GC_Connection *gconn = get_gc_connection(chat, peer_number);\n"
                       "\n"
                       "    if (gconn == nullptr) {\n"
                       "        return -4;\n"
                       "    }\n")

REPL_INVITE_REQUEST = ("    // KHANDAQ (gc deferred invite): we aren't synced yet, so the request is kept, and answered once we are unless\n"
                       "    // the peer pings us first (do_deferred_invite_requests()). It was dropped: a member restored from its save (a\n"
                       "    // founder that restarted, say) sends its invite request to a member that has just joined, and connects only\n"
                       "    // through the sync the answer starts, so it stayed connecting while the newcomer synced from it.\n"
                       "    if (chat->shared_state.version == 0) {\n"
                       "        defer_gc_invite_request(chat, peer_number, data, length);\n"
                       "        return 0;\n"
                       "    }\n"
                       "\n"
                       "    GC_Connection *gconn = get_gc_connection(chat, peer_number);\n"
                       "\n"
                       "    if (gconn == nullptr) {\n"
                       "        return -4;\n"
                       "    }\n"
                       "\n"
                       "    // KHANDAQ (gc deferred invite): a request answered now makes one we kept of the peer moot.\n"
                       "    gconn->deferred_invite_request = false;\n")

# --- group_chats.c: a member that pings is connected, and needs no answer to what we kept of it ---
ORIG_PING = ("    if (!gconn->confirmed) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    do_gc_peer_state_sync(chat, gconn, data, length);\n")

REPL_PING = ("    if (!gconn->confirmed) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    // KHANDAQ (gc deferred invite): only a connected member pings (do_gc_ping_and_key_rotation()), and it needs no\n"
             "    // answer to the invite request we kept of it: see do_deferred_invite_requests().\n"
             "    if (gconn->deferred_invite_request) {\n"
             "        gconn->deferred_invite_request = false;\n"
             "        LOGGER_DEBUG(chat->log, \"Dropped a kept invite request: the peer pings, so it is connected\");\n"
             "    }\n"
             "\n"
             "    do_gc_peer_state_sync(chat, gconn, data, length);\n")

# --- group_chats.c: what was kept is answered once we have the shared state, if the peer has not pinged ---
ORIG_DO_GC_HEAD = ("void do_gc(GC_Session *c, void *userdata)\n"
                   "{\n")

REPL_DO_GC_HEAD = ("/** @brief KHANDAQ (gc deferred invite): answers the invite requests we kept (handle_gc_invite_request()), as if\n"
                   " * they came then, once we have the group's shared state and GC_DEFERRED_INVITE_REQUEST_WAIT has passed since each\n"
                   " * came; drops one kept for GC_DEFERRED_INVITE_REQUEST_TIMEOUT without the state. A ping of the peer drops its\n"
                   " * request before that (handle_gc_ping()): a connected member needs no answer, and a join to it goes as before.\n"
                   " * Only a peer still in the group, on a connection still handshaked, is answered.\n"
                   " */\n"
                   "non_null()\n"
                   "static void do_deferred_invite_requests(GC_Chat *chat)\n"
                   "{\n"
                   "    for (uint32_t i = 1; i < chat->numpeers; ++i) {\n"
                   "        GC_Connection *gconn = get_gc_connection(chat, i);\n"
                   "        assert(gconn != nullptr);\n"
                   "\n"
                   "        if (!gconn->deferred_invite_request) {\n"
                   "            continue;\n"
                   "        }\n"
                   "\n"
                   "        if (gconn->pending_delete || !gconn->handshaked) {\n"
                   "            gconn->deferred_invite_request = false;\n"
                   "            continue;\n"
                   "        }\n"
                   "\n"
                   "        if (chat->shared_state.version == 0) {\n"
                   "            if (mono_time_is_timeout(chat->mono_time, gconn->deferred_invite_request_time,\n"
                   "                                     GC_DEFERRED_INVITE_REQUEST_TIMEOUT)) {\n"
                   "                LOGGER_DEBUG(chat->log, \"Dropped an invite request kept %d s without the shared state\",\n"
                   "                             GC_DEFERRED_INVITE_REQUEST_TIMEOUT);\n"
                   "                gconn->deferred_invite_request = false;\n"
                   "            }\n"
                   "\n"
                   "            continue;\n"
                   "        }\n"
                   "\n"
                   "        // A connected peer pings us within the wait, and its ping has dropped the request.\n"
                   "        if (!mono_time_is_timeout(chat->mono_time, gconn->deferred_invite_request_time,\n"
                   "                                  GC_DEFERRED_INVITE_REQUEST_WAIT)) {\n"
                   "            continue;\n"
                   "        }\n"
                   "\n"
                   "        uint8_t data[sizeof(gconn->deferred_invite_request_data)];\n"
                   "        const uint16_t length = gconn->deferred_invite_request_length;\n"
                   "        memcpy(data, gconn->deferred_invite_request_data, length);\n"
                   "        gconn->deferred_invite_request = false;\n"
                   "\n"
                   "        // Handled as it would be had it come now. A full group or a wrong password refuses the peer, which only\n"
                   "        // marks it for deletion: the peer numbers stay as they are.\n"
                   "        const int ret = handle_gc_invite_request(chat, i, data, length);\n"
                   "        LOGGER_DEBUG(chat->log, \"Answered a kept invite request of a peer that does not ping: %d\", ret);\n"
                   "    }\n"
                   "}\n"
                   "\n"
                   "void do_gc(GC_Session *c, void *userdata)\n"
                   "{\n")

ORIG_DO_GC_CALL = "            do_peer_connections(c, chat, userdata);\n"

REPL_DO_GC_CALL = ("            do_peer_connections(c, chat, userdata);\n"
                   "            do_deferred_invite_requests(chat);  // KHANDAQ (gc deferred invite)\n")

PATCHES = (
    ("group_common.h", ((ORIG_CONNECTION_FIELDS, REPL_CONNECTION_FIELDS),)),
    ("group_chats.c", ((ORIG_FORWARD, REPL_FORWARD), (ORIG_SYNC_REQUEST_END, REPL_SYNC_REQUEST_END),
                       (ORIG_SEND_REQUEST, REPL_SEND_REQUEST), (ORIG_INVITE_RESPONSE, REPL_INVITE_RESPONSE),
                       (ORIG_DEFER, REPL_DEFER), (ORIG_INVITE_REQUEST, REPL_INVITE_REQUEST), (ORIG_PING, REPL_PING),
                       (ORIG_DO_GC_HEAD, REPL_DO_GC_HEAD), (ORIG_DO_GC_CALL, REPL_DO_GC_CALL))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_gc_deferred_invite: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_gc_deferred_invite: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " groups whose restored member never connects.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_deferred_invite: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
