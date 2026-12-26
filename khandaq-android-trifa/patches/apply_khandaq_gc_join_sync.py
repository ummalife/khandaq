#!/usr/bin/env python3
# KHANDAQ (gc join sync, docs/NETWORK.md rule 71): a member of a group that starts again from its save while a peer
# still holds it connects at once.
#
# Such a member comes back through that peer, and only a sync response, the answer to a sync request that asks for
# the member list, ends its join; a member sends one sync request in GC_SYNC_REQUEST_LIMIT (13 s), to any peer. Two
# ways left the member connecting, with no join callback and no ping of its own:
# - a ping of the peer that came before the answer to the member's invite request made it ask for the group's state
#   alone, as a save keeps no list of sanctions; the request for everything that the answer starts then fell within
#   the 13 s, and nothing asked again;
# - a peer that had just sent a member list to another member sent none to the member, whose request it did not
#   take for one of a first sync, by the syncs of the member's earlier session.
# Now, in group_chats.c:
# - do_gc_peer_state_sync(): while the group connects, a ping of a confirmed peer makes the member ask that peer for
#   the member list, the topic and the state, as the answer to an invite request does;
# - handle_gc_handshake_request(): a request it takes starts a new session of the member that sent it, and makes the
#   member's next sync request a first one, answered with the member list whatever went to anybody in the last
#   GC_SYNC_RESPONSE_PEER_LIST_LIMIT seconds, and however soon after the last answer to the member's earlier session.
#   A late copy of a request of the current session and a request refused on the way do not get there.
# A connected group asks as before, and the packets are as they were. A static text with no effect at run time
# (kq_gc_join_sync_marker, read where a group that connects asks for everything, so that no linker drops it) lets
# scripts/check-gc-join-sync.py --binary tell each slice of libjni-c-toxcore.so built with the change.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same text; scripts/check-gc-join-sync.py holds them together and
# proves that this script turns the desktop's group_chats.c without the change into it, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/group_join_sync_test.c runs it.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree,
# after apply_khandaq_quiet_links.py:
#   python3 apply_khandaq_gc_join_sync.py toxcore
import os
import sys

MARKER = "KHANDAQ (gc join sync)"

# --- group_chats.c, do_gc_peer_state_sync(): while the group connects, a ping asks for everything ---
ORIG_PING = ("                                roles_checksum, topic_version, topic_checksum);\n"
             "\n"
             "    if (sync_flags > 0) {\n")

REPL_PING = ("                                roles_checksum, topic_version, topic_checksum);\n"
             "\n"
             "    // KHANDAQ (gc join sync): while we connect, a ping of a confirmed peer asks for everything the "
             "answer to our\n"
             "    // invite request asks for. Only a sync response ends our join (handle_gc_sync_response()), and "
             "only a\n"
             "    // request with the member list among its flags gets one. A ping that came before that answer "
             "asked for\n"
             "    // the state alone (after a start from our save, which keeps no list of sanctions, a ping shows a "
             "newer\n"
             "    // one); the answer's request then fell within GC_SYNC_REQUEST_LIMIT and was not sent, nothing "
             "asked\n"
             "    // again, and we stayed connecting. The text in the block does nothing at run time:\n"
             "    // scripts/check-gc-join-sync.py --binary tells a library built with the change by it, and it is "
             "read so\n"
             "    // that no linker drops it.\n"
             "    if (chat->connection_state == CS_CONNECTING) {\n"
             "        __attribute__((used)) static const char kq_gc_join_sync_marker[] = "
             "\"khandaq-gc-join-sync-1\";\n"
             "        (void)*(const volatile char *)kq_gc_join_sync_marker;\n"
             "        return send_gc_sync_request(chat, gconn, GF_PEERS | GF_TOPIC | GF_STATE);\n"
             "    }\n"
             "\n"
             "    if (sync_flags > 0) {\n")

# --- group_chats.c, handle_gc_handshake_request(): a request taken makes the peer's next sync request a first one ---
ORIG_FIRST_SYNC = ("    gconn->pending_handshake_type = request_type;\n"
                   "\n"
                   "    return peer_number;\n")

REPL_FIRST_SYNC = ("    gconn->pending_handshake_type = request_type;\n"
                   "\n"
                   "    // KHANDAQ (gc join sync): a request taken here starts a new session of the peer, and the "
                   "first sync request of\n"
                   "    // a session is answered as a first sync: with the member list, which ends the peer's join, "
                   "whatever we sent\n"
                   "    // anybody in the last GC_SYNC_RESPONSE_PEER_LIST_LIMIT seconds (sync_response_send_peers()), "
                   "and however soon\n"
                   "    // after our last answer to its earlier session (handle_gc_sync_request()). Neither a late "
                   "copy of a request of\n"
                   "    // the session the peer has (handshake_request_is_current()) nor a request refused above gets "
                   "here.\n"
                   "    gconn->last_sync_response = 0;\n"
                   "\n"
                   "    return peer_number;\n")

PATCHES = (
    ("group_chats.c", ((ORIG_PING, REPL_PING), (ORIG_FIRST_SYNC, REPL_FIRST_SYNC))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_gc_join_sync: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_gc_join_sync: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " a toxcore that leaves a member back from its save connecting.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_join_sync: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
