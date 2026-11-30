#!/usr/bin/env python3
# KHANDAQ (gc held broadcasts): a private message sent to a group member around a new handshake is not lost.
#
# Inbox #75: a member left a group and came back; a few minutes later it sent another member a private message,
# which its client showed as sent and the other never showed. The other member had it through a TCP relay. Two local
# toxes (khandaq-desktop/buildscripts/toxcore/auto_tests/group_private_window_test.c) lose such a message in every
# run, by three paths of toxcore:
# - the receiver took a broadcast from a peer it had handshaked but not yet confirmed (its peer info comes once the
#   group synced it), refused it after its message id was taken, and acknowledged the copy its sender sent next as a
#   duplicate: gone, with no trace. Such a broadcast is kept now and handed on once the peer is confirmed;
# - the sender, asked for a new handshake by a peer that had timed it out, dropped its send array (the 0.2.59 change
#   of apply_khandaq_gc_recv_gap.py) with what the peer had not acknowledged. The messages in it go again now, right
#   after our peer info on the new connection (a status, a nick, a role, a kick or an exit does not: see
#   keep_unsent_broadcasts());
# - a late copy of a request of the current session reset the connection the same way, and the flag of a response
#   given in an earlier handshake answered a new request with that old response: the two ends made different session
#   keys and read nothing of each other for about 50 s. A late copy changes nothing now, and a new session is
#   answered at once.
# A member that comes back through a new handshake also sends its peer info at once, so it is confirmed again without
# waiting for a sync, and a member already confirmed is not refused as one too many in a full group.
# send_lossless_group_packet() takes a packet that is in the send array but did not go out at once for sent: it goes
# again by itself, and tox_group_send_private_message() no longer reports FAIL_SEND for a message the peer then gets.
# A key rotation response still counts only when it went out at once (see the comment there).
#
# Inbox #78: right after joining a group of two, a member's messages waited on its phone for minutes, while the other
# member could not connect to the group. A late copy of the handshake response of the current session (the peer sends
# its response again until our acknowledgement reaches it, and a handshake may go over UDP and over TCP) set the
# receive id back to 2 after the peer had sent us later packets and dropped the ones we acknowledged: what it sent
# next waited for a packet it no longer held, and neither side confirmed the other until a timeout. Such a copy
# changes nothing now (auto_tests/group_late_handshake_test.c).
#
# KHANDAQ (gc held broadcasts, custom packets): of what a new handshake left unacknowledged, lossless custom packets
# (tox_group_send_custom_private_packet(), tox_group_send_custom_packet()) go again too, each as the type it went as,
# in the order we sent them and the messages, right after our peer info: the client counted them as sent, and a file
# chunk, an edit or a receipt was lost. A packet whose ack did not reach us may reach the peer twice, so a custom
# packet goes again only if it starts with the header of the Khandaq clients and is of a type whose receivers on
# Android, iOS and the desktop take a copy as they took the first: file chunk and chunk request, edit, delete, file
# reply, receipt, history request, contact accept and history key announce (unsent_packet_goes_again()); a packet of
# any other type, of another client or of a type yet to come does not. A packet sent in fragments, a message too, is
# made whole again from them; one with a fragment the peer acknowledged is not kept. What is kept takes up to
# GC_MAX_UNSENT_SLOTS slots of the new send array, and goes while that array has room for all of it, in order.
#
# KHANDAQ (gc held broadcasts, private message length): a private message of TOX_GROUP_MAX_MESSAGE_LENGTH (1372) bytes
# reaches its peer. The receiver held it and its type byte to that limit and refused it, so it never acknowledged it:
# its sender sent it again until it dropped the peer as stuck, 58 s later, with all it had sent the peer meanwhile
# (auto_tests/group_message_length_test.c). The iOS client sends a long private text in parts of up to 1372 bytes.
#
# KHANDAQ (gc held broadcasts, fragment ids): a packet sent in fragments that does not fit in the send array leaves
# the id of the next packet as it was. It was set back to the id of the first fragment kept in 16 bits, so past
# message 65535 of a connection the peer took every later packet for one it had had, acknowledged it and dropped it
# (auto_tests/group_fragment_ids_test.c).
# Nothing changes on the wire: a peer without the change sends and takes the same packets.
#
# Runs after apply_khandaq_gc_recv_gap.py, whose text it leaves as it is (scripts/check-gc-recv-gap.py holds it). The
# desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the same change.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree:
#   python3 apply_khandaq_gc_held_broadcasts.py toxcore
import os
import sys

MARKER = "KHANDAQ (gc held broadcasts)"

# --- group_common.h: what is kept of a broadcast, and how much is kept ---
ORIG_HELD_TYPE = ("    uint64_t last_send_try;\n"
                  "} GC_Message_Array_Entry;\n")

REPL_HELD_TYPE = ("    uint64_t last_send_try;\n"
                  "} GC_Message_Array_Entry;\n"
                  "\n"
                  "/** KHANDAQ (gc held broadcasts): a broadcast kept to be handled or sent later. */\n"
                  "typedef struct GC_Held_Broadcast {\n"
                  "    uint8_t *data;\n"
                  "    uint16_t length;\n"
                  "    /* KHANDAQ (gc held broadcasts, custom packets): the type a packet kept to be sent again goes as: a broadcast, a\n"
                  "     * custom packet or a custom private packet (unsent_broadcasts). */\n"
                  "    uint8_t packet_type;\n"
                  "} GC_Held_Broadcast;\n"
                  "\n"
                  "/* KHANDAQ (gc held broadcasts): the most broadcasts kept from a peer we have not confirmed yet, and the most bytes one\n"
                  " * may hold. The largest broadcast we send is a message: 1 + 1 + MAX_GC_MESSAGE_RAW_SIZE bytes. */\n"
                  "#define GC_MAX_HELD_BROADCASTS 32\n"
                  "#define GC_MAX_HELD_BROADCAST_SIZE 2048\n"
                  "\n"
                  "/* KHANDAQ (gc held broadcasts, custom packets): what a new handshake left unacknowledged is kept for as many slots as\n"
                  " * it takes in the send array of the new connection (a packet takes one, or one for each fragment and one that ends\n"
                  " * them: 36 for a custom packet of MAX_GC_CUSTOM_PACKET_SIZE bytes), up to what that array holds less\n"
                  " * GC_UNSENT_RESERVED_SLOTS. Those are left for what the new connection sends besides: the invite request and our peer\n"
                  " * info, a sync response with an announce for each peer and the group state, and what the client sends meanwhile.\n"
                  " * Kept packets move out of the old send array (one sent in fragments is made whole and its fragments are freed), so\n"
                  " * they take no more memory than they did there. */\n"
                  "#define GC_UNSENT_RESERVED_SLOTS 512\n"
                  "#define GC_MAX_UNSENT_SLOTS (GCC_BUFFER_SIZE - 1 - GC_UNSENT_RESERVED_SLOTS)\n")

# --- group_common.h: the broadcasts a connection keeps each way ---
ORIG_HELD_FIELDS = ("    uint64_t    last_chunk_id;  /* The message ID of the last packet fragment we received */\n")

REPL_HELD_FIELDS = ("    uint64_t    last_chunk_id;  /* The message ID of the last packet fragment we received */\n"
                    "\n"
                    "    /* KHANDAQ (gc held broadcasts): broadcasts the peer sent before we confirmed it, in the order they came; handed\n"
                    "     * on once its peer info confirms it. */\n"
                    "    GC_Held_Broadcast *held_broadcasts;\n"
                    "    uint16_t    held_broadcasts_count;\n"
                    "\n"
                    "    /* KHANDAQ (gc held broadcasts): messages we sent the peer that a new handshake left unacknowledged, oldest\n"
                    "     * first; sent again after our peer info on the new connection. KHANDAQ (gc held broadcasts, custom packets): and\n"
                    "     * the custom packets that go again (unsent_packet_goes_again()), in the order we sent them all. */\n"
                    "    GC_Held_Broadcast *unsent_broadcasts;\n"
                    "    uint16_t    unsent_broadcasts_count;\n")

# --- group_common.h: a packet sent in fragments is known by its first fragment (custom packets) ---
ORIG_FIRST_FLAG = ("    uint8_t  packet_type;\n"
                   "    uint64_t message_id;\n")

REPL_FIRST_FLAG = ("    uint8_t  packet_type;\n"
                   "    /* KHANDAQ (gc held broadcasts, custom packets): the first fragment of a packet we send in fragments, which starts\n"
                   "     * with the type of the packet (gcc_send_lossless_packet_fragments()). */\n"
                   "    bool     first_fragment;\n"
                   "    uint64_t message_id;\n")

# --- group_connection.c: a peer that goes frees what was kept for it ---
ORIG_CLEANUP = ("void gcc_peer_cleanup(GC_Connection *gconn)\n"
                "{\n"
                "    for (size_t i = 0; i < GCC_BUFFER_SIZE; ++i) {\n"
                "        free(gconn->send_array[i].data);\n"
                "        free(gconn->recv_array[i].data);\n"
                "    }\n")

REPL_CLEANUP = ("void gcc_peer_cleanup(GC_Connection *gconn)\n"
                "{\n"
                "    for (size_t i = 0; i < GCC_BUFFER_SIZE; ++i) {\n"
                "        free(gconn->send_array[i].data);\n"
                "        free(gconn->recv_array[i].data);\n"
                "    }\n"
                "\n"
                "    // KHANDAQ (gc held broadcasts): what was kept of the broadcasts of the peer, and of ours to it.\n"
                "    for (uint16_t i = 0; i < gconn->held_broadcasts_count; ++i) {\n"
                "        free(gconn->held_broadcasts[i].data);\n"
                "    }\n"
                "\n"
                "    for (uint16_t i = 0; i < gconn->unsent_broadcasts_count; ++i) {\n"
                "        free(gconn->unsent_broadcasts[i].data);\n"
                "    }\n"
                "\n"
                "    free(gconn->held_broadcasts);\n"
                "    free(gconn->unsent_broadcasts);\n")

# --- group_connection.c: the id a packet in fragments that does not fit sets back is whole (fragment ids) ---
ORIG_START_ID = ("    const uint16_t start_id = gconn->send_message_id;\n")

REPL_START_ID = ("    // KHANDAQ (gc held broadcasts, fragment ids): all 64 bits of it, as clear_send_queue_id_range() sets the next id\n"
                 "    // back to it when a fragment does not fit. Kept in 16, past message 65535 the next id went back by a multiple of\n"
                 "    // 65536: the peer took every later packet for one it had, acknowledged it and dropped it.\n"
                 "    const uint64_t start_id = gconn->send_message_id;\n")

# --- group_connection.c: where a packet sent in fragments starts (custom packets) ---
ORIG_FIRST_FRAGMENT = ("    if (!add_to_send_array(chat->log, chat->mono_time, gconn, chunk, MAX_GC_PACKET_CHUNK_SIZE, GP_FRAGMENT)) {\n"
                       "        return false;\n"
                       "    }\n"
                       "\n"
                       "    uint16_t processed = MAX_GC_PACKET_CHUNK_SIZE - 1;\n")

REPL_FIRST_FRAGMENT = ("    if (!add_to_send_array(chat->log, chat->mono_time, gconn, chunk, MAX_GC_PACKET_CHUNK_SIZE, GP_FRAGMENT)) {\n"
                       "        return false;\n"
                       "    }\n"
                       "\n"
                       "    // KHANDAQ (gc held broadcasts, custom packets): where the packet starts, for keep_unsent_broadcasts().\n"
                       "    gconn->send_array[gcc_get_array_index(start_id)].first_fragment = true;\n"
                       "\n"
                       "    uint16_t processed = MAX_GC_PACKET_CHUNK_SIZE - 1;\n")

# --- group_chats.c: a packet in the send array that did not go out at once is sent ---
ORIG_QUEUED_SEND = ("    if (length > MAX_GC_PACKET_CHUNK_SIZE) {\n"
                    "        return gcc_send_lossless_packet_fragments(chat, gconn, data, length, packet_type);\n"
                    "    }\n"
                    "\n"
                    "    return gcc_send_lossless_packet(chat, gconn, data, length, packet_type) == 0;\n"
                    "}\n")

REPL_QUEUED_SEND = ("    if (length > MAX_GC_PACKET_CHUNK_SIZE) {\n"
                    "        return gcc_send_lossless_packet_fragments(chat, gconn, data, length, packet_type);\n"
                    "    }\n"
                    "\n"
                    "    // KHANDAQ (gc held broadcasts): -2 is a packet in the send array that did not go out at once. It goes again by\n"
                    "    // itself (gcc_resend_packets()), as the fragments of a long packet do, whose first sends are not checked.\n"
                    "    // Taken for a failure, it had tox_group_send_private_message() report FAIL_SEND for a message the peer got a\n"
                    "    // second later. -1 is a packet that is not in the send array, and goes nowhere.\n"
                    "    const int ret = gcc_send_lossless_packet(chat, gconn, data, length, packet_type);\n"
                    "    return ret == 0 || ret == -2;\n"
                    "}\n")

# --- group_chats.c: a member confirmed already is not one too many in a full group ---
ORIG_INVITE_FULL = ("    if (get_gc_confirmed_numpeers(chat) >= chat->shared_state.maxpeers && !peer_is_founder(chat, peer_number)) {\n"
                    "        invite_error = GJ_GROUP_FULL;\n"
                    "        goto FAILED_INVITE;\n"
                    "    }")

REPL_INVITE_FULL = ("    // KHANDAQ (gc held broadcasts): a member we confirmed already is counted among the confirmed peers, so in a\n"
                    "    // full group its new handshake (it timed us out, or came back) ended here: it was refused as one too many and\n"
                    "    // dropped. As in handle_gc_peer_info_request() and handle_gc_peer_info_response(), only a new peer is refused.\n"
                    "    if (!gconn->confirmed && get_gc_confirmed_numpeers(chat) >= chat->shared_state.maxpeers\n"
                    "            && !peer_is_founder(chat, peer_number)) {\n"
                    "        invite_error = GJ_GROUP_FULL;\n"
                    "        goto FAILED_INVITE;\n"
                    "    }")

# --- group_chats.c: what a new handshake left unacknowledged goes again after our peer info ---
ORIG_UNSENT_SEND = ("/** @brief Sends self peer info to `gconn`.\n"
                    " *\n"
                    " * If the group is password protected the request will contain the group\n"
                    " * password, which the recipient will validate in the respective\n"
                    " * group message handler.\n"
                    " *\n"
                    " * Returns true on success.\n"
                    " */\n"
                    "non_null()\n"
                    "static bool send_self_to_peer(const GC_Chat *chat, GC_Connection *gconn)\n"
                    "{")

REPL_UNSENT_SEND = ("/** @brief KHANDAQ (gc held broadcasts, custom packets): the slots of a send array that a lossless packet of `length`\n"
                    " * bytes takes: one, or as gcc_send_lossless_packet_fragments() splits a longer one, a first fragment with the packet\n"
                    " * type and MAX_GC_PACKET_CHUNK_SIZE - 1 bytes, fragments of up to MAX_GC_PACKET_CHUNK_SIZE bytes with the rest, and\n"
                    " * an empty one that ends them.\n"
                    " */\n"
                    "static uint16_t lossless_packet_slots(uint16_t length)\n"
                    "{\n"
                    "    if (length <= MAX_GC_PACKET_CHUNK_SIZE) {\n"
                    "        return 1;\n"
                    "    }\n"
                    "\n"
                    "    const uint32_t rest = length - (MAX_GC_PACKET_CHUNK_SIZE - 1);\n"
                    "    return (uint16_t)(2 + (rest + MAX_GC_PACKET_CHUNK_SIZE - 1) / MAX_GC_PACKET_CHUNK_SIZE);\n"
                    "}\n"
                    "\n"
                    "/** @brief KHANDAQ (gc held broadcasts, custom packets): the slots of the send array of `gconn` that take a packet\n"
                    " * now. It holds from the oldest packet the peer has not acknowledged to the next one we send, GCC_BUFFER_SIZE - 1 at\n"
                    " * most (add_to_send_array()).\n"
                    " */\n"
                    "non_null()\n"
                    "static uint16_t free_send_array_slots(const GC_Connection *gconn)\n"
                    "{\n"
                    "    const GC_Message_Array_Entry *oldest = &gconn->send_array[gconn->send_array_start];\n"
                    "    const uint64_t used = oldest->time_added == 0 ? 0 : gconn->send_message_id - oldest->message_id;\n"
                    "\n"
                    "    return used >= GCC_BUFFER_SIZE - 1 ? 0 : (uint16_t)(GCC_BUFFER_SIZE - 1 - used);\n"
                    "}\n"
                    "\n"
                    "/** @brief KHANDAQ (gc held broadcasts): sends the peer of `gconn` again the messages a new handshake left\n"
                    " * unacknowledged (keep_unsent_broadcasts()), right after our peer info. The peer takes packets in order, so it has\n"
                    " * confirmed us when it comes to them, as a peer without hold_gc_broadcast() needs.\n"
                    " *\n"
                    " * KHANDAQ (gc held broadcasts, custom packets): and the custom packets, each as the type it went as, all in the order\n"
                    " * we sent them. A packet goes only while the send array has room for all of it, so that one sent in fragments does\n"
                    " * not stop halfway; once one does not go, the rest do not either, so that the peer never gets a packet without the\n"
                    " * ones we sent before it (an edit without its message, a file chunk without the one before).\n"
                    " */\n"
                    "non_null()\n"
                    "static void send_unsent_broadcasts(const GC_Chat *chat, GC_Connection *gconn)\n"
                    "{\n"
                    "    if (gconn->unsent_broadcasts == nullptr) {\n"
                    "        return;\n"
                    "    }\n"
                    "\n"
                    "    GC_Held_Broadcast *unsent = gconn->unsent_broadcasts;\n"
                    "    const uint16_t count = gconn->unsent_broadcasts_count;\n"
                    "    gconn->unsent_broadcasts = nullptr;\n"
                    "    gconn->unsent_broadcasts_count = 0;\n"
                    "\n"
                    "    uint16_t sent = 0;\n"
                    "\n"
                    "    for (uint16_t i = 0; i < count; ++i) {\n"
                    "        if (sent == i && lossless_packet_slots(unsent[i].length) <= free_send_array_slots(gconn)\n"
                    "                && send_lossless_group_packet(chat, gconn, unsent[i].data, unsent[i].length, unsent[i].packet_type)) {\n"
                    "            ++sent;\n"
                    "        }\n"
                    "\n"
                    "        free(unsent[i].data);\n"
                    "    }\n"
                    "\n"
                    "    if (sent < count) {\n"
                    "        LOGGER_WARNING(chat->log, \"Sent %u of %u packets again after a new handshake\", sent, count);\n"
                    "    } else {\n"
                    "        LOGGER_DEBUG(chat->log, \"Sent %u packets again after a new handshake\", count);\n"
                    "    }\n"
                    "\n"
                    "    free(unsent);\n"
                    "}\n"
                    "\n"
                    "/** @brief Sends self peer info to `gconn`.\n"
                    " *\n"
                    " * If the group is password protected the request will contain the group\n"
                    " * password, which the recipient will validate in the respective\n"
                    " * group message handler.\n"
                    " *\n"
                    " * Returns true on success.\n"
                    " */\n"
                    "non_null()\n"
                    "static bool send_self_to_peer(const GC_Chat *chat, GC_Connection *gconn)\n"
                    "{")

ORIG_SELF_UNSENT = ("    const bool ret = send_lossless_group_packet(chat, gconn, data, length, GP_PEER_INFO_RESPONSE);\n"
                    "\n"
                    "    free(data);\n")

REPL_SELF_UNSENT = ("    const bool ret = send_lossless_group_packet(chat, gconn, data, length, GP_PEER_INFO_RESPONSE);\n"
                    "\n"
                    "    free(data);\n"
                    "\n"
                    "    // KHANDAQ (gc held broadcasts): see send_unsent_broadcasts().\n"
                    "    if (ret) {\n"
                    "        send_unsent_broadcasts(chat, gconn);\n"
                    "    }\n")

# --- group_chats.c: a member that comes back through a new handshake sends its peer info at once ---
ORIG_SELF_AT_ONCE = ("static bool send_gc_peer_exchange(const GC_Chat *chat, GC_Connection *gconn)\n"
                     "{\n"
                     "    return send_self_to_peer(chat, gconn) && send_gc_peer_info_request(chat, gconn);\n"
                     "}\n")

REPL_SELF_AT_ONCE = ("static bool send_gc_peer_exchange(const GC_Chat *chat, GC_Connection *gconn)\n"
                     "{\n"
                     "    return send_self_to_peer(chat, gconn) && send_gc_peer_info_request(chat, gconn);\n"
                     "}\n"
                     "\n"
                     "/** @brief KHANDAQ (gc held broadcasts): sends our peer info at once on a connection that a new handshake made again.\n"
                     " *\n"
                     " * The peer may have dropped us (it timed us out, or came back) while we kept it, confirmed. It confirms us again only\n"
                     " * with our peer info, which the invite flow sends once the group synced us: a sync request goes once per\n"
                     " * GC_SYNC_REQUEST_LIMIT, and a full group refuses the sync response (handle_gc_sync_response()). Until then the peer\n"
                     " * refused what we broadcast, and after GC_UNCONFIRMED_PEER_TIMEOUT it timed us out again and started yet another\n"
                     " * handshake. A peer we have not confirmed yet is new to us and goes through the invite flow as before. What the new\n"
                     " * handshake left unacknowledged goes right after our peer info (send_unsent_broadcasts()).\n"
                     " */\n"
                     "non_null()\n"
                     "static void send_self_on_new_handshake(const GC_Chat *chat, GC_Connection *gconn)\n"
                     "{\n"
                     "    if (gconn->confirmed || gconn->unsent_broadcasts != nullptr) {\n"
                     "        send_self_to_peer(chat, gconn);\n"
                     "    }\n"
                     "}\n")

# --- group_chats.c: what an unconfirmed peer broadcast is handed on once its peer info confirms it ---
ORIG_HAND_ON = ("/** @brief Updates peer's info, validates their group role, and sets them as a confirmed peer.\n"
                " * If the group is password protected the password must first be validated.\n")

REPL_HAND_ON = ("/** @brief KHANDAQ (gc held broadcasts): hands on the broadcasts kept from the peer with the encryption public key\n"
                " * `peer_pk` before it was confirmed (hold_gc_broadcast()), in the order they came.\n"
                " */\n"
                "non_null(1, 2, 3) nullable(4)\n"
                "static void hand_on_held_broadcasts(const GC_Session *c, GC_Chat *chat, const uint8_t *peer_pk, void *userdata)\n"
                "{\n"
                "    int peer_number = get_peer_number_of_enc_pk(chat, peer_pk, false);\n"
                "    GC_Connection *gconn = get_gc_connection(chat, peer_number);\n"
                "\n"
                "    if (gconn == nullptr || gconn->held_broadcasts == nullptr) {\n"
                "        return;\n"
                "    }\n"
                "\n"
                "    // Taken off the connection first: handling a broadcast may end with the peer deleted, which frees what it holds.\n"
                "    GC_Held_Broadcast *held = gconn->held_broadcasts;\n"
                "    const uint16_t count = gconn->held_broadcasts_count;\n"
                "    gconn->held_broadcasts = nullptr;\n"
                "    gconn->held_broadcasts_count = 0;\n"
                "\n"
                "    for (uint16_t i = 0; i < count; ++i) {\n"
                "        peer_number = get_peer_number_of_enc_pk(chat, peer_pk, false);\n"
                "        gconn = get_gc_connection(chat, peer_number);\n"
                "\n"
                "        if (gconn != nullptr && gconn->confirmed && !gconn->pending_delete\n"
                "                && !handle_gc_lossless_helper(c, chat, (uint32_t)peer_number, held[i].data, held[i].length,\n"
                "                                              GP_BROADCAST, userdata)) {\n"
                "            LOGGER_DEBUG(chat->log, \"Failed to hand on a broadcast held for peer %d\", peer_number);\n"
                "        }\n"
                "\n"
                "        free(held[i].data);\n"
                "    }\n"
                "\n"
                "    free(held);\n"
                "}\n"
                "\n"
                "/** @brief Updates peer's info, validates their group role, and sets them as a confirmed peer.\n"
                " * If the group is password protected the password must first be validated.\n")

ORIG_PEER_INFO = ("    const bool was_confirmed = gconn->confirmed;\n"
                  "    gconn->confirmed = true;\n"
                  "\n"
                  "    update_gc_peer_roles(chat);\n"
                  "\n"
                  "    add_gc_saved_peers(chat, gconn);\n"
                  "\n"
                  "    set_gc_peerlist_checksum(chat);\n"
                  "\n"
                  "    if (c->peer_join != nullptr && !was_confirmed) {\n"
                  "        c->peer_join(c->messenger, chat->group_number, peer->peer_id, userdata);\n"
                  "    }\n"
                  "\n"
                  "    return 0;\n"
                  "}")

REPL_PEER_INFO = ("    const bool was_confirmed = gconn->confirmed;\n"
                  "    gconn->confirmed = true;\n"
                  "\n"
                  "    // KHANDAQ (gc held broadcasts): a copy, since the callback below may move the peer list.\n"
                  "    uint8_t peer_pk[ENC_PUBLIC_KEY_SIZE];\n"
                  "    memcpy(peer_pk, get_enc_key(gconn->addr.public_key), ENC_PUBLIC_KEY_SIZE);\n"
                  "\n"
                  "    update_gc_peer_roles(chat);\n"
                  "\n"
                  "    add_gc_saved_peers(chat, gconn);\n"
                  "\n"
                  "    set_gc_peerlist_checksum(chat);\n"
                  "\n"
                  "    if (c->peer_join != nullptr && !was_confirmed) {\n"
                  "        c->peer_join(c->messenger, chat->group_number, peer->peer_id, userdata);\n"
                  "    }\n"
                  "\n"
                  "    // KHANDAQ (gc held broadcasts): what the peer broadcast before it was confirmed comes now, after its join.\n"
                  "    if (!was_confirmed) {\n"
                  "        hand_on_held_broadcasts(c, chat, peer_pk, userdata);\n"
                  "    }\n"
                  "\n"
                  "    return 0;\n"
                  "}")

# --- group_chats.c: a key rotation response counts only when it went out at once, as before ---
ORIG_KEY_RESPONSE = ("    memcpy(response + 1, new_session_pk, ENC_PUBLIC_KEY_SIZE);\n"
                     "\n"
                     "    if (!send_lossless_group_packet(chat, gconn, response, sizeof(response), GP_KEY_ROTATION)) {\n")

REPL_KEY_RESPONSE = ("    memcpy(response + 1, new_session_pk, ENC_PUBLIC_KEY_SIZE);\n"
                     "\n"
                     "    // KHANDAQ (gc held broadcasts): only a response that went out at once counts here, as it did before\n"
                     "    // send_lossless_group_packet() took one held in the send array for sent. A held packet goes again under the key\n"
                     "    // the connection has by then, and we take the new key right below: the peer could not read it. Kept as it was,\n"
                     "    // the old key stays, and the peer takes a new one from the response. Either way the two ends then differ until\n"
                     "    // a timeout, as they did.\n"
                     "    if (!gconn->handshaked || gconn->pending_delete\n"
                     "            || gcc_send_lossless_packet(chat, gconn, response, sizeof(response), GP_KEY_ROTATION) != 0) {\n")

# --- group_chats.c: both ends of a new handshake send their peer info ---
ORIG_ACK_SELF = ("    gconn->handshaked = true;  // has to be true before we can send a lossless packet\n"
                 "\n"
                 "    if (!send_gc_invite_request(chat, gconn)) {\n"
                 "        gconn->handshaked = false;\n"
                 "        return -1;\n"
                 "    }\n"
                 "\n"
                 "    return 0;\n"
                 "}")

REPL_ACK_SELF = ("    gconn->handshaked = true;  // has to be true before we can send a lossless packet\n"
                 "\n"
                 "    if (!send_gc_invite_request(chat, gconn)) {\n"
                 "        gconn->handshaked = false;\n"
                 "        return -1;\n"
                 "    }\n"
                 "\n"
                 "    // KHANDAQ (gc held broadcasts): see send_self_on_new_handshake().\n"
                 "    send_self_on_new_handshake(chat, gconn);\n"
                 "\n"
                 "    return 0;\n"
                 "}")

ORIG_RESPONSE_SELF = ("        case HS_INVITE_REQUEST: {\n"
                      "            if (!send_gc_invite_request(chat, gconn)) {\n"
                      "                return -1;\n"
                      "            }\n"
                      "\n"
                      "            break;\n"
                      "        }\n"
                      "\n"
                      "        case HS_PEER_INFO_EXCHANGE: {")

REPL_RESPONSE_SELF = ("        case HS_INVITE_REQUEST: {\n"
                      "            if (!send_gc_invite_request(chat, gconn)) {\n"
                      "                return -1;\n"
                      "            }\n"
                      "\n"
                      "            // KHANDAQ (gc held broadcasts): see send_self_on_new_handshake(). A peer info exchange sends it anyway.\n"
                      "            send_self_on_new_handshake(chat, gconn);\n"
                      "            break;\n"
                      "        }\n"
                      "\n"
                      "        case HS_PEER_INFO_EXCHANGE: {")

# --- group_chats.c: a late copy of the response of this session changes nothing (inbox #78) ---
ORIG_RESPONSE_DECLARE = ("/** @brief Handles a handshake response packet and takes appropriate action depending on the value of request_type.\n")

REPL_RESPONSE_DECLARE = ("// KHANDAQ (gc held broadcasts, inbox #78): defined below, next to keep_unsent_broadcasts().\n"
                         "non_null() static bool handshake_request_is_current(const GC_Connection *gconn, const uint8_t *sender_session_pk);\n"
                         "\n"
                         "/** @brief Handles a handshake response packet and takes appropriate action depending on the value of request_type.\n")

ORIG_LATE_RESPONSE = ("    const uint8_t *sender_session_pk = data;\n"
                      "\n"
                      "    gcc_make_session_shared_key(gconn, sender_session_pk);\n"
                      "\n"
                      "    set_sig_pk(gconn->addr.public_key, data + ENC_PUBLIC_KEY_SIZE);\n"
                      "\n"
                      "    gcc_set_recv_message_id(gconn, 2);  // handshake response is always second packet\n")

REPL_LATE_RESPONSE = ("    const uint8_t *sender_session_pk = data;\n"
                      "\n"
                      "    // KHANDAQ (gc held broadcasts, inbox #78): a late copy of the response of this session changes nothing. The\n"
                      "    // peer sends its response again until our acknowledgement reaches it, and a handshake may go over UDP and over\n"
                      "    // TCP. Taken again, a copy set the receive id back to 2 after the peer had sent us later packets and dropped the\n"
                      "    // ones we acknowledged, and sent a second invite request: what the peer sent next waited for a packet it no\n"
                      "    // longer held, and a member that had just joined confirmed nobody until a timeout. A response of another session\n"
                      "    // makes another shared key, and is taken as before.\n"
                      "    if (gconn->handshaked && handshake_request_is_current(gconn, sender_session_pk)) {\n"
                      "        LOGGER_DEBUG(chat->log, \"Handshaked peer sent the handshake response of this session again\");\n"
                      "        return -1;\n"
                      "    }\n"
                      "\n"
                      "    gcc_make_session_shared_key(gconn, sender_session_pk);\n"
                      "\n"
                      "    set_sig_pk(gconn->addr.public_key, data + ENC_PUBLIC_KEY_SIZE);\n"
                      "\n"
                      "    gcc_set_recv_message_id(gconn, 2);  // handshake response is always second packet\n")

# --- group_chats.c: a late copy of a request is told from a new session, and what was not acknowledged is kept ---
ORIG_HELPERS = ("/** @brief Sends a handshake response packet of type `request_type` to `gconn`.\n")

REPL_HELPERS = ("/** @brief KHANDAQ (gc held broadcasts): returns true if a handshake request with the session public key\n"
                " * `sender_session_pk` belongs to the session we have with the peer of `gconn`: the shared key it makes is ours.\n"
                " */\n"
                "non_null()\n"
                "static bool handshake_request_is_current(const GC_Connection *gconn, const uint8_t *sender_session_pk)\n"
                "{\n"
                "    uint8_t shared_key[CRYPTO_SHARED_KEY_SIZE];\n"
                "    encrypt_precompute(sender_session_pk, gconn->session_secret_key, shared_key);\n"
                "\n"
                "    // both are CRYPTO_SHARED_KEY_SIZE (32) bytes, compared in constant time\n"
                "    const bool current = pk_equal(shared_key, gconn->session_shared_key);\n"
                "    crypto_memzero(shared_key, sizeof(shared_key));\n"
                "\n"
                "    return current;\n"
                "}\n"
                "\n"
                "/** @brief KHANDAQ (gc held broadcasts, custom packets): returns true if a lossless packet of type `packet_type` whose\n"
                " * data of `length` bytes starts with `data` goes again after a new handshake (keep_unsent_broadcasts()).\n"
                " *\n"
                " * The peer may have had a packet whose ack did not reach us, and then gets it twice: toxcore gives a custom packet no\n"
                " * id the peer could tell a copy by. So a custom packet goes again only if it is one of the Khandaq clients (it starts\n"
                " * with their header: 6 bytes of magic, a version and a packet id) of a type listed here, whose receivers on Android,\n"
                " * iOS and the desktop take a copy as they took the first. A copy of another type harms: a reaction set back, a\n"
                " * declined contact offer that comes back, an old text of the group history shown again after an edit, a file shown\n"
                " * twice, an old frame of live video. A packet of another client or without the header does not go again, nor does a\n"
                " * new type: it is listed only once its receivers on all three clients take a copy so.\n"
                " */\n"
                "nullable(2)\n"
                "static bool unsent_packet_goes_again(uint8_t packet_type, const uint8_t *data, uint32_t length)\n"
                "{\n"
                "    if (data == nullptr || length == 0) {\n"
                "        return false;\n"
                "    }\n"
                "\n"
                "    switch (packet_type) {\n"
                "        case GP_BROADCAST: {\n"
                "            // KHANDAQ (gc held broadcasts, custom packets): a private message of MAX_GC_MESSAGE_SIZE bytes does not go\n"
                "            // again. A peer whose handle_gc_private_message() counts the message type in that limit refuses it, and\n"
                "            // takes nothing more from us until we drop it as stuck, 58 s later: sent again, it would cost the peer all\n"
                "            // we send it in that time. It is lost around a new handshake, as before.\n"
                "            if (length == 2 + MAX_GC_MESSAGE_SIZE && data[0] == GM_PRIVATE_MESSAGE) {\n"
                "                return false;\n"
                "            }\n"
                "\n"
                "            // A broadcast starts with its type (make_gc_broadcast_header()).\n"
                "            return data[0] == GM_PLAIN_MESSAGE || data[0] == GM_ACTION_MESSAGE || data[0] == GM_PRIVATE_MESSAGE;\n"
                "        }\n"
                "\n"
                "        case GP_CUSTOM_PACKET:\n"
                "        case GP_CUSTOM_PRIVATE_PACKET: {\n"
                "            break;\n"
                "        }\n"
                "\n"
                "        default: {\n"
                "            return false;\n"
                "        }\n"
                "    }\n"
                "\n"
                "    static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};\n"
                "\n"
                "    if (length < sizeof(khandaq_magic) + 2 || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) != 0) {\n"
                "        return false;\n"
                "    }\n"
                "\n"
                "    // The version, then the packet id: 0x0113 is packet 0x13 of version 1.\n"
                "    switch ((data[sizeof(khandaq_magic)] << 8) | data[sizeof(khandaq_magic) + 1]) {\n"
                "        case 0x0101:  // history request: a requester is served at most once in 20 s, and not what it holds\n"
                "        case 0x0104:  // delivery receipt: a copy changes nothing that shows\n"
                "        case 0x0113:  // file chunk: a copy writes the same bytes at the same place\n"
                "        case 0x0114:  // chunk request: the chunks go again, at most once in 4 s\n"
                "        case 0x0141:  // edit: the newest edit stays, by the time it was made\n"
                "        case 0x0142:  // delete: a deleted message stays deleted\n"
                "        case 0x0145:  // file reply: the first reply header stays\n"
                "        case 0x0162:  // contact accept: the offer it answers is taken once\n"
                "        case 0x0250: {  // history key announce: the newest key stays\n"
                "            return true;\n"
                "        }\n"
                "\n"
                "        default: {\n"
                "            return false;\n"
                "        }\n"
                "    }\n"
                "}\n"
                "\n"
                "/** @brief KHANDAQ (gc held broadcasts, custom packets): the index in the send array of `gconn` of the empty fragment\n"
                " * that ends the packet whose first fragment is at `first`, when every fragment of the packet is still there; the\n"
                " * packet without its type takes `*length` bytes. Returns `first` when one is gone (the peer acknowledged it).\n"
                " */\n"
                "non_null()\n"
                "static uint16_t unsent_fragments_end(const GC_Connection *gconn, uint16_t first, uint16_t end, uint32_t *length)\n"
                "{\n"
                "    *length = gconn->send_array[first].data_length - 1;\n"
                "\n"
                "    for (uint16_t i = (first + 1) % GCC_BUFFER_SIZE; i != end; i = (i + 1) % GCC_BUFFER_SIZE) {\n"
                "        const GC_Message_Array_Entry *entry = &gconn->send_array[i];\n"
                "\n"
                "        if (entry->time_added == 0 || entry->packet_type != GP_FRAGMENT || entry->first_fragment) {\n"
                "            return first;\n"
                "        }\n"
                "\n"
                "        if (entry->data_length == 0) {\n"
                "            return *length <= MAX_GC_PACKET_SIZE ? i : first;\n"
                "        }\n"
                "\n"
                "        *length += entry->data_length;\n"
                "    }\n"
                "\n"
                "    return first;\n"
                "}\n"
                "\n"
                "/** @brief KHANDAQ (gc held broadcasts, custom packets): the packet of `length` bytes, without its type, that the\n"
                " * fragments from `first` up to the empty one at `last` in the send array of `gconn` carry, made whole in new memory.\n"
                " * Their data is freed. Returns null if memory ran out.\n"
                " */\n"
                "non_null()\n"
                "static uint8_t *join_unsent_fragments(GC_Connection *gconn, uint16_t first, uint16_t last, uint32_t length)\n"
                "{\n"
                "    uint8_t *packet = (uint8_t *)malloc(length);\n"
                "\n"
                "    if (packet == nullptr) {\n"
                "        return nullptr;\n"
                "    }\n"
                "\n"
                "    uint32_t joined = 0;\n"
                "\n"
                "    for (uint16_t i = first; i != last; i = (i + 1) % GCC_BUFFER_SIZE) {\n"
                "        GC_Message_Array_Entry *entry = &gconn->send_array[i];\n"
                "        const uint16_t type_size = i == first ? 1 : 0;\n"
                "\n"
                "        memcpy(packet + joined, entry->data + type_size, entry->data_length - type_size);\n"
                "        joined += entry->data_length - type_size;\n"
                "\n"
                "        free(entry->data);\n"
                "        entry->data = nullptr;\n"
                "    }\n"
                "\n"
                "    return packet;\n"
                "}\n"
                "\n"
                "/** @brief KHANDAQ (gc held broadcasts): keeps the messages the peer of `gconn` has not acknowledged, oldest first,\n"
                " * before a new handshake drops the send array (clear_message_arrays()).\n"
                " *\n"
                " * A private message sent to a peer that had timed us out, or just before its new handshake request came, went with\n"
                " * the array: the client had it as sent, and the peer never got it. Kept, it goes again after our peer info on the new\n"
                " * connection (send_unsent_broadcasts()). Only messages are kept (plain, action and private), which nothing else\n"
                " * carries. A status or a nick is in our peer info and a role in the lists the peers sync, so an old one sent again\n"
                " * after our peer info would set the peer back; a kick or an exit was meant for the group as it was then.\n"
                " *\n"
                " * KHANDAQ (gc held broadcasts, custom packets): the lossless custom packets of a type unsent_packet_goes_again()\n"
                " * lists are kept too (file chunks and chunk requests, edits, deletes, receipts), which the client counts as sent, in\n"
                " * one list with the messages in the order we sent them all: an edit or a delete may refer to the message just before\n"
                " * it. A packet sent in fragments is made whole again from them, and its fragments are freed. One whose first\n"
                " * fragment, or any other, the peer acknowledged is gone from the array and cannot be: it is not kept, and counted.\n"
                " * What is kept may take up to GC_MAX_UNSENT_SLOTS slots of the new send array; once one packet does not fit, none\n"
                " * after it is kept, so that the peer gets them in order.\n"
                " */\n"
                "non_null()\n"
                "static void keep_unsent_broadcasts(const Logger *log, GC_Connection *gconn)\n"
                "{\n"
                "    const uint16_t end = gcc_get_array_index(gconn->send_message_id);\n"
                "\n"
                "    // At most one for each packet the array holds, whole or by its first fragment.\n"
                "    uint32_t most = gconn->unsent_broadcasts_count;\n"
                "\n"
                "    for (uint16_t i = gconn->send_array_start; i != end; i = (i + 1) % GCC_BUFFER_SIZE) {\n"
                "        const GC_Message_Array_Entry *entry = &gconn->send_array[i];\n"
                "\n"
                "        if (entry->time_added != 0 && (entry->packet_type != GP_FRAGMENT || entry->first_fragment)) {\n"
                "            ++most;\n"
                "        }\n"
                "    }\n"
                "\n"
                "    if (most == gconn->unsent_broadcasts_count) {\n"
                "        return;\n"
                "    }\n"
                "\n"
                "    const size_t size = most * sizeof(GC_Held_Broadcast);\n"
                "    GC_Held_Broadcast *unsent = (GC_Held_Broadcast *)realloc(gconn->unsent_broadcasts, size);\n"
                "\n"
                "    if (unsent == nullptr) {\n"
                "        LOGGER_WARNING(log, \"Failed to keep unacknowledged packets over a new handshake\");\n"
                "        return;\n"
                "    }\n"
                "\n"
                "    gconn->unsent_broadcasts = unsent;\n"
                "\n"
                "    uint32_t slots = 0;\n"
                "\n"
                "    for (uint16_t k = 0; k < gconn->unsent_broadcasts_count; ++k) {\n"
                "        slots += lossless_packet_slots(unsent[k].length);\n"
                "    }\n"
                "\n"
                "    uint16_t not_whole = 0;  // sent in fragments, some of which the peer acknowledged\n"
                "    uint16_t no_room = 0;    // past GC_MAX_UNSENT_SLOTS, or memory ran out\n"
                "    bool full = false;       // a packet was not kept for want of room: none after it is\n"
                "    bool skipping = false;   // in the fragments of a packet that is not kept\n"
                "\n"
                "    for (uint16_t i = gconn->send_array_start; i != end; i = (i + 1) % GCC_BUFFER_SIZE) {\n"
                "        GC_Message_Array_Entry *entry = &gconn->send_array[i];\n"
                "\n"
                "        if (entry->time_added == 0) {\n"
                "            continue;  // acknowledged\n"
                "        }\n"
                "\n"
                "        if (entry->packet_type == GP_FRAGMENT && !entry->first_fragment) {\n"
                "            // A fragment of a packet whose first fragment the peer acknowledged, so it cannot be made whole.\n"
                "            if (!skipping) {\n"
                "                ++not_whole;\n"
                "                skipping = true;\n"
                "            }\n"
                "\n"
                "            if (entry->data_length == 0) {\n"
                "                skipping = false;  // the end of that packet\n"
                "            }\n"
                "\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        skipping = false;\n"
                "\n"
                "        uint16_t last = i;\n"
                "        uint8_t packet_type = entry->packet_type;\n"
                "        const uint8_t *data = entry->data;\n"
                "        uint32_t length = entry->data_length;\n"
                "\n"
                "        if (entry->packet_type == GP_FRAGMENT) {\n"
                "            // A first fragment starts with the type of the packet (gcc_send_lossless_packet_fragments()).\n"
                "            if (entry->data == nullptr || entry->data_length < 2) {\n"
                "                skipping = true;\n"
                "                continue;\n"
                "            }\n"
                "\n"
                "            packet_type = entry->data[0];\n"
                "            data = entry->data + 1;\n"
                "            last = unsent_fragments_end(gconn, i, end, &length);\n"
                "        }\n"
                "\n"
                "        if (!unsent_packet_goes_again(packet_type, data, length)) {\n"
                "            skipping = entry->packet_type == GP_FRAGMENT && last == i;\n"
                "            i = last;\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        if (entry->packet_type == GP_FRAGMENT && last == i) {\n"
                "            ++not_whole;\n"
                "            skipping = true;\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        const uint16_t packet_slots = lossless_packet_slots((uint16_t)length);\n"
                "        uint8_t *packet = nullptr;\n"
                "\n"
                "        if (!full && slots + packet_slots <= GC_MAX_UNSENT_SLOTS) {\n"
                "            if (entry->packet_type == GP_FRAGMENT) {\n"
                "                packet = join_unsent_fragments(gconn, i, last, length);\n"
                "            } else {\n"
                "                // The data moves over; clear_message_arrays() frees what stays.\n"
                "                packet = entry->data;\n"
                "                entry->data = nullptr;\n"
                "            }\n"
                "        }\n"
                "\n"
                "        if (packet == nullptr) {\n"
                "            full = true;\n"
                "            ++no_room;\n"
                "            i = last;\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        GC_Held_Broadcast *kept = &unsent[gconn->unsent_broadcasts_count];\n"
                "        kept->data = packet;\n"
                "        kept->length = (uint16_t)length;\n"
                "        kept->packet_type = packet_type;\n"
                "        ++gconn->unsent_broadcasts_count;\n"
                "        slots += packet_slots;\n"
                "        i = last;\n"
                "    }\n"
                "\n"
                "    if (gconn->unsent_broadcasts_count == 0) {\n"
                "        free(gconn->unsent_broadcasts);\n"
                "        gconn->unsent_broadcasts = nullptr;\n"
                "    }\n"
                "\n"
                "    if (not_whole > 0) {\n"
                "        LOGGER_DEBUG(log, \"%u packets sent in fragments not kept over a new handshake: the peer acknowledged some of \"\n"
                "                     \"their fragments\", not_whole);\n"
                "    }\n"
                "\n"
                "    if (no_room > 0) {\n"
                "        LOGGER_WARNING(log, \"%u unacknowledged packets not kept over a new handshake: no room\", no_room);\n"
                "    }\n"
                "}\n"
                "\n"
                "/** @brief Sends a handshake response packet of type `request_type` to `gconn`.\n")

ORIG_LATE_REQUEST = ("        if (gconn->handshaked) {\n"
                     "            gconn->handshaked = false;\n"
                     "            // KHANDAQ (0.2.59, group files): the peer starts the connection again")

REPL_LATE_REQUEST = ("        // KHANDAQ (gc held broadcasts): a block of its own, so the 0.2.59 one below stays as it is.\n"
                     "        if (gconn->handshaked) {\n"
                     "            // A late copy of a request of this session (a request goes again every\n"
                     "            // GC_SEND_HANDSHAKE_INTERVAL until it is answered, over UDP and over TCP) changes nothing. It\n"
                     "            // reset the connection, and what the send array held went with it.\n"
                     "            if (handshake_request_is_current(gconn, data)) {\n"
                     "                LOGGER_DEBUG(chat->log, \"Handshaked peer sent a handshake request of this session again\");\n"
                     "                return -1;\n"
                     "            }\n"
                     "\n"
                     "            // The messages the peer did not acknowledge go again on the new connection.\n"
                     "            // KHANDAQ (gc held broadcasts, custom packets): and the custom packets of the types that go again.\n"
                     "            keep_unsent_broadcasts(chat->log, gconn);\n"
                     "        }\n"
                     "\n"
                     "        if (gconn->handshaked) {\n"
                     "            gconn->handshaked = false;\n"
                     "            // KHANDAQ (0.2.59, group files): the peer starts the connection again")

# --- group_chats.c: a new session is answered at once, and an old response flag does not answer it ---
ORIG_NEW_SESSION = ("            LOGGER_DEBUG(chat->log, \"Handshaked peer sent a handshake request\");\n"
                    "            return -1;\n"
                    "        }\n"
                    "\n"
                    "        // peers sent handshake request at same time so the closer peer becomes the requestor\n"
                    "        // and ignores the request packet while further peer continues on with the response\n"
                    "        if (gconn->self_is_closer) {\n")

REPL_NEW_SESSION = ("            LOGGER_DEBUG(chat->log, \"Handshaked peer sent a handshake request\");\n"
                    "\n"
                    "            // KHANDAQ (gc held broadcasts): the peer started a new session (it timed us out, or came back), and is\n"
                    "            // answered below as a new peer is. The request was dropped here, and the flag of a response we gave\n"
                    "            // in an earlier handshake stayed set: do_handshakes() sent the peer that old response, the peer took it\n"
                    "            // for the answer to its new request and made a session key we did not have, and neither could read\n"
                    "            // the other until a timeout dropped the peer, about 50 s later. Cleared, in case the request is not\n"
                    "            // taken below.\n"
                    "            gconn->is_pending_handshake_response = false;\n"
                    "        } else if (gconn->self_is_closer) {\n"
                    "            // peers sent handshake request at same time so the closer peer becomes the requestor\n"
                    "            // and ignores the request packet while further peer continues on with the response\n")

# --- group_chats.c: a private message of MAX_GC_MESSAGE_SIZE bytes is taken (private message length) ---
ORIG_PRIVATE_LENGTH = ("    if (data == nullptr || length > MAX_GC_MESSAGE_SIZE || length <= 1) {\n")

REPL_PRIVATE_LENGTH = ("    // KHANDAQ (gc held broadcasts, private message length): the message type, then up to MAX_GC_MESSAGE_SIZE bytes of\n"
                       "    // message, as gc_send_private_message() sends it. A message of MAX_GC_MESSAGE_SIZE bytes was refused here, and so\n"
                       "    // never acknowledged: its sender sent it again until it dropped us as stuck (GC_CONFIRMED_PEER_TIMEOUT), with all\n"
                       "    // it had sent us since.\n"
                       "    if (data == nullptr || length > 1 + MAX_GC_MESSAGE_SIZE || length <= 1) {\n")

# --- group_chats.c: a broadcast from a peer we have not confirmed is kept, not refused ---
ORIG_HOLD = ("bool handle_gc_lossless_helper(const GC_Session *c, GC_Chat *chat, uint32_t peer_number, const uint8_t *data,\n"
             "                               uint16_t length, uint8_t packet_type, void *userdata)\n"
             "{")

REPL_HOLD = ("/** @brief KHANDAQ (gc held broadcasts): keeps a broadcast from a peer we have not confirmed yet.\n"
             " *\n"
             " * A peer is confirmed once its peer info comes, which may be well after the handshake: a member that joins sends it\n"
             " * after the group synced it. handle_gc_broadcast() refused a broadcast that came before, after its message id was\n"
             " * taken (gcc_handle_received_message()), so the copy its sender sent next was acknowledged as a duplicate and dropped:\n"
             " * a private message sent to us on a new connection never reached the client. Kept here in the order it came, it is\n"
             " * acknowledged as handled and goes to handle_gc_broadcast() once the peer is confirmed (hand_on_held_broadcasts()).\n"
             " *\n"
             " * Return 0 if the broadcast is kept.\n"
             " * Return -1 if it is not: it is too short or too long, too many are kept already, or memory ran out.\n"
             " */\n"
             "non_null()\n"
             "static int hold_gc_broadcast(const GC_Chat *chat, GC_Connection *gconn, const uint8_t *data, uint16_t length)\n"
             "{\n"
             "    if (length < GC_BROADCAST_ENC_HEADER_SIZE || length > GC_MAX_HELD_BROADCAST_SIZE) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    if (gconn->held_broadcasts_count >= GC_MAX_HELD_BROADCASTS) {\n"
             "        LOGGER_WARNING(chat->log, \"Too many broadcasts from an unconfirmed peer\");\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    if (gconn->held_broadcasts == nullptr) {\n"
             "        gconn->held_broadcasts = (GC_Held_Broadcast *)calloc(GC_MAX_HELD_BROADCASTS, sizeof(GC_Held_Broadcast));\n"
             "\n"
             "        if (gconn->held_broadcasts == nullptr) {\n"
             "            return -1;\n"
             "        }\n"
             "    }\n"
             "\n"
             "    uint8_t *copy = (uint8_t *)malloc(length);\n"
             "\n"
             "    if (copy == nullptr) {\n"
             "        return -1;\n"
             "    }\n"
             "\n"
             "    memcpy(copy, data, length);\n"
             "\n"
             "    GC_Held_Broadcast *held = &gconn->held_broadcasts[gconn->held_broadcasts_count];\n"
             "    held->data = copy;\n"
             "    held->length = length;\n"
             "    ++gconn->held_broadcasts_count;\n"
             "\n"
             "    LOGGER_DEBUG(chat->log, \"Holding a broadcast from an unconfirmed peer (%u held)\", gconn->held_broadcasts_count);\n"
             "\n"
             "    return 0;\n"
             "}\n"
             "\n"
             "bool handle_gc_lossless_helper(const GC_Session *c, GC_Chat *chat, uint32_t peer_number, const uint8_t *data,\n"
             "                               uint16_t length, uint8_t packet_type, void *userdata)\n"
             "{")

ORIG_BROADCAST = ("        case GP_BROADCAST: {\n"
                  "            ret = handle_gc_broadcast(c, chat, peer_number, data, length, userdata);\n"
                  "            break;\n"
                  "        }\n"
                  "\n"
                  "        case GP_PEER_INFO_REQUEST: {")

REPL_BROADCAST = ("        case GP_BROADCAST: {\n"
                  "            // KHANDAQ (gc held broadcasts): see hold_gc_broadcast().\n"
                  "            if (!gconn->confirmed) {\n"
                  "                ret = hold_gc_broadcast(chat, gconn, data, length);\n"
                  "                break;\n"
                  "            }\n"
                  "\n"
                  "            ret = handle_gc_broadcast(c, chat, peer_number, data, length, userdata);\n"
                  "            break;\n"
                  "        }\n"
                  "\n"
                  "        case GP_PEER_INFO_REQUEST: {")

PATCHES = (
    ("group_common.h", ((ORIG_HELD_TYPE, REPL_HELD_TYPE), (ORIG_HELD_FIELDS, REPL_HELD_FIELDS),
                        (ORIG_FIRST_FLAG, REPL_FIRST_FLAG))),
    ("group_connection.c", ((ORIG_CLEANUP, REPL_CLEANUP), (ORIG_START_ID, REPL_START_ID),
                            (ORIG_FIRST_FRAGMENT, REPL_FIRST_FRAGMENT))),
    ("group_chats.c", ((ORIG_QUEUED_SEND, REPL_QUEUED_SEND), (ORIG_INVITE_FULL, REPL_INVITE_FULL),
                       (ORIG_UNSENT_SEND, REPL_UNSENT_SEND), (ORIG_SELF_UNSENT, REPL_SELF_UNSENT),
                       (ORIG_SELF_AT_ONCE, REPL_SELF_AT_ONCE), (ORIG_HAND_ON, REPL_HAND_ON),
                       (ORIG_PEER_INFO, REPL_PEER_INFO), (ORIG_KEY_RESPONSE, REPL_KEY_RESPONSE),
                       (ORIG_ACK_SELF, REPL_ACK_SELF), (ORIG_RESPONSE_DECLARE, REPL_RESPONSE_DECLARE),
                       (ORIG_LATE_RESPONSE, REPL_LATE_RESPONSE), (ORIG_RESPONSE_SELF, REPL_RESPONSE_SELF),
                       (ORIG_HELPERS, REPL_HELPERS), (ORIG_LATE_REQUEST, REPL_LATE_REQUEST),
                       (ORIG_NEW_SESSION, REPL_NEW_SESSION), (ORIG_HOLD, REPL_HOLD),
                       (ORIG_BROADCAST, REPL_BROADCAST), (ORIG_PRIVATE_LENGTH, REPL_PRIVATE_LENGTH))),
)


def main(src_dir):
    for name, edits in PATCHES:
        path = os.path.join(src_dir, name)
        src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

        if MARKER in src:
            print("apply_khandaq_gc_held_broadcasts: " + path + " already patched")
            continue

        for orig, repl in edits:
            count = src.count(orig)
            if count != 1:
                sys.stderr.write("apply_khandaq_gc_held_broadcasts: expected exactly one target in " + path + ", found "
                                 + str(count) + " -- toxcore may have changed; aborting so the build does not ship"
                                 " group messages and packets that a member coming back loses.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_held_broadcasts: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
