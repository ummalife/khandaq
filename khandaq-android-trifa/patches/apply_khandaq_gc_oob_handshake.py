#!/usr/bin/env python3
# KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay connect.
#
# A member with no address of a peer sends its handshake request out of band, through a TCP relay
# (send_gc_oob_handshake_request()): a peer it saved without an address and loads after a restart (load_gc_peers), a
# peer of a public group found by an announce without an address (gc_add_peers_from_announces), and every peer of a
# client without UDP. The peer takes a handshake request as message 1 of the session (handle_gc_handshake_request), and
# a request sent any other way sets the sender's next message id to 2 (send_gc_handshake_packet). The out-of-band
# request left it at 1: the sender's acknowledgement of the response came as message 1, the peer dropped it as a copy
# of the request, never took the sender as handshaked, and dropped the invite request that came after it. Each timed
# the other out 12 s later (GC_UNCONFIRMED_PEER_TIMEOUT) and started again, for good: a private group whose members
# reached each other only through a TCP relay never connected again after a restart. Since 0.2.92 (gc held broadcasts,
# inbox #78) a copy of the response of the same session is ignored, as it should be; before, by the code, the copy was
# taken again, and the second acknowledgement it sent, numbered 3, connected the pair a few seconds late.
#
# Two changes:
# - a member sets its next message id to 2 after a request out of band, as after any other request. Set, not counted:
#   a request sent again leaves it at 2;
# - a member that answered a request takes an acknowledgement numbered 1 of its response, before it took the peer as
#   handshaked, as the acknowledgement of a client up to 0.2.99 that requested out of band (is_ack_of_old_oob_request):
#   it is handled and acknowledged without moving the message id, so that client's invite request, numbered 2, comes in
#   order after it. No other peer sends a message 1 after a handshake.
# A pair connects when either member has the change, whichever requests; two members both up to 0.2.99 do not, until
# one of them is updated. Nothing new goes on the wire. A static text with no effect at run time
# (kq_gc_oob_send_id_marker, read where the message id is set, so that no linker drops it) lets
# scripts/check-gc-oob-handshake.py --binary tell each slice of libjni-c-toxcore.so built with the change.
#
# A guard, so that a member restored from its save does not depend on the request out of band alone
# (copy_gc_saved_peer): a peer that came back out of band has no address on its new connection, and the address saved
# of it was overwritten with none. The address we had of it stays now; another peer's entry takes the new peer's
# address, set or not, as before. After a restart the member asks the peer there, and through the peer's relay, as
# before; khandaq-desktop/buildscripts/toxcore/auto_tests/group_saved_peer_address_test.c runs it.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-gc-oob-handshake.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/group_oob_handshake_test.c runs it on a node and two members without
# UDP.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_gc_deferred_invite.py:
#   python3 apply_khandaq_gc_oob_handshake.py toxcore
import os
import sys

MARKER = "KHANDAQ (gc oob handshake)"

# --- group_chats.c: the request out of band may set the message id of its connection ---
ORIG_FORWARD = "non_null() static bool send_gc_oob_handshake_request(const GC_Chat *chat, const GC_Connection *gconn);\n"

REPL_FORWARD = "non_null() static bool send_gc_oob_handshake_request(const GC_Chat *chat, GC_Connection *gconn);\n"

# --- group_chats.c: ... and so its definition ---
ORIG_OOB_REQUEST_HEAD = ("static bool send_gc_oob_handshake_request(const GC_Chat *chat, const GC_Connection *gconn)\n"
                         "{\n")

REPL_OOB_REQUEST_HEAD = ("static bool send_gc_oob_handshake_request(const GC_Chat *chat, GC_Connection *gconn)\n"
                         "{\n")

# --- group_chats.c: what goes after a request out of band starts at 2; the acknowledgement of an old requester ---
ORIG_OOB_REQUEST_SENT = ("    return tcp_send_oob_packet_using_relay(chat->tcp_conn, gconn->oob_relay_pk, gconn->addr.public_key,\n"
                         "                                           packet, (uint16_t)length) == 0;\n"
                         "}\n")

REPL_OOB_REQUEST_SENT = ("    if (tcp_send_oob_packet_using_relay(chat->tcp_conn, gconn->oob_relay_pk, gconn->addr.public_key,\n"
                         "                                        packet, (uint16_t)length) != 0) {\n"
                         "        return false;\n"
                         "    }\n"
                         "\n"
                         "    // KHANDAQ (gc oob handshake): the request is message 1 of the session, as in send_gc_handshake_packet(): the peer\n"
                         "    // takes it so (handle_gc_handshake_request()), and what we send next starts at 2. Left at 1, our acknowledgement of\n"
                         "    // the peer's response came as message 1, the peer dropped it as a copy of the request and never took us as\n"
                         "    // handshaked, and the invite request after it went unanswered: a member that reached a peer only out of band (saved\n"
                         "    // without an address, found by an announce without one, or on a client without UDP) never connected, and timed the\n"
                         "    // peer out every 12 s. Set, not counted: a request sent again leaves it at 2.\n"
                         "    gcc_set_send_message_id(gconn, 2);\n"
                         "\n"
                         "    // KHANDAQ (gc oob handshake): the text by which scripts/check-gc-oob-handshake.py --binary tells a library\n"
                         "    // built with this change. It does nothing at run time; the read keeps every linker from dropping it.\n"
                         "    __attribute__((used)) static const char kq_gc_oob_send_id_marker[] = \"khandaq-gc-oob-send-id-2\";\n"
                         "    (void)*(const volatile char *)kq_gc_oob_send_id_marker;\n"
                         "\n"
                         "    return true;\n"
                         "}\n"
                         "\n"
                         "/** @brief KHANDAQ (gc oob handshake): returns true if a lossless packet of type `packet_type` and id `message_id`\n"
                         " * from the peer of `gconn` is the acknowledgement of our handshake response from a client up to 0.2.99 that sent its\n"
                         " * request out of band.\n"
                         " *\n"
                         " * Such a client numbered what it sent after that request from 1 (see send_gc_oob_handshake_request()): its\n"
                         " * acknowledgement comes as message 1, which we would drop as a copy of the request, and its invite request as\n"
                         " * message 2. No other peer sends a message 1 after a handshake, and only before we take it as handshaked: the\n"
                         " * acknowledgement is taken without moving the message id, so the invite request comes in order after it.\n"
                         " */\n"
                         "non_null()\n"
                         "static bool is_ack_of_old_oob_request(const GC_Connection *gconn, uint8_t packet_type, uint64_t message_id)\n"
                         "{\n"
                         "    return packet_type == GP_HS_RESPONSE_ACK && message_id == 1 && !gconn->handshaked\n"
                         "           && gconn->is_pending_handshake_response && gconn->received_message_id == 1;\n"
                         "}\n")

# --- group_chats.c: an acknowledgement numbered 1 of an old requester is taken, and message 2 stays the next one ---
# Before the block of the roaming patch (apply_khandaq_gc_roaming.py), which scripts/check-gc-roaming.py holds whole.
ORIG_LOSSLESS = ("    // KHANDAQ (0.2.60, group roaming): a peer that sends from another address now gets what we send it there.\n"
                 "    if (direct_conn) {\n")

REPL_LOSSLESS = ("    // KHANDAQ (gc oob handshake): handled as in order, and acknowledged, while message 2 stays the next one.\n"
                 "    if (is_ack_of_old_oob_request(gconn, packet_type, message_id)) {\n"
                 "        LOGGER_DEBUG(chat->log, \"Took a handshake response ack numbered 1 after an out-of-band request\");\n"
                 "        const bool handled = handle_gc_lossless_helper(c, chat, peer_number, data, (uint16_t)len, packet_type,\n"
                 "                             userdata);\n"
                 "        free(data);\n"
                 "\n"
                 "        if (!handled) {\n"
                 "            return false;\n"
                 "        }\n"
                 "\n"
                 "        gconn = get_gc_connection(chat, get_peer_number_of_enc_pk(chat, sender_pk, false));\n"
                 "        return gconn == nullptr || gc_send_message_ack(chat, gconn, message_id, GR_ACK_RECV);\n"
                 "    }\n"
                 "\n"
                 "    // KHANDAQ (0.2.60, group roaming): a peer that sends from another address now gets what we send it there.\n"
                 "    if (direct_conn) {\n")

# --- group_chats.c: a saved peer keeps the address we had of it when it comes back without one ---
ORIG_SAVED_ADDRESS = ("    addr->ip_port = gconn->addr.ip_port;\n"
                      "    memcpy(addr->public_key, gconn->addr.public_key, ENC_PUBLIC_KEY_SIZE);\n"
                      "}\n")

REPL_SAVED_ADDRESS = ("    // KHANDAQ (gc oob handshake, saved address): a peer that came back out of band, through a TCP relay only, has\n"
                      "    // no address on its new connection. The address we had of it stays: overwritten with none, after a restart we\n"
                      "    // reached the peer only by a request out of band, which never connected before its message id was fixed\n"
                      "    // (send_gc_oob_handshake_request()). Another peer's entry takes the new peer's address, set or not, as before.\n"
                      "    if (ipport_isset(&gconn->addr.ip_port) || !pk_equal(addr->public_key, gconn->addr.public_key)) {\n"
                      "        addr->ip_port = gconn->addr.ip_port;\n"
                      "    }\n"
                      "\n"
                      "    memcpy(addr->public_key, gconn->addr.public_key, ENC_PUBLIC_KEY_SIZE);\n"
                      "}\n")

PATCHES = (
    ("group_chats.c", ((ORIG_FORWARD, REPL_FORWARD), (ORIG_OOB_REQUEST_HEAD, REPL_OOB_REQUEST_HEAD),
                       (ORIG_OOB_REQUEST_SENT, REPL_OOB_REQUEST_SENT), (ORIG_LOSSLESS, REPL_LOSSLESS),
                       (ORIG_SAVED_ADDRESS, REPL_SAVED_ADDRESS))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_gc_oob_handshake: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_gc_oob_handshake: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " groups whose members reached only through a TCP relay never connect.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_oob_handshake: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
