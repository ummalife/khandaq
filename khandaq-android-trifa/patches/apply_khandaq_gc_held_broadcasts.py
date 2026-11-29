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
                  "} GC_Held_Broadcast;\n"
                  "\n"
                  "/* KHANDAQ (gc held broadcasts): the most broadcasts kept for a peer each way, and the most bytes one may hold. The\n"
                  " * largest broadcast we send is a message: 1 + 1 + MAX_GC_MESSAGE_RAW_SIZE bytes. */\n"
                  "#define GC_MAX_HELD_BROADCASTS 32\n"
                  "#define GC_MAX_HELD_BROADCAST_SIZE 2048\n")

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
                    "     * first; sent again after our peer info on the new connection. */\n"
                    "    GC_Held_Broadcast *unsent_broadcasts;\n"
                    "    uint16_t    unsent_broadcasts_count;\n")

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

REPL_UNSENT_SEND = ("/** @brief KHANDAQ (gc held broadcasts): sends the peer of `gconn` again the messages a new handshake left\n"
                    " * unacknowledged (keep_unsent_broadcasts()), right after our peer info. The peer takes packets in order, so it has\n"
                    " * confirmed us when it comes to them, as a peer without hold_gc_broadcast() needs.\n"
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
                    "    for (uint16_t i = 0; i < count; ++i) {\n"
                    "        if (!send_lossless_group_packet(chat, gconn, unsent[i].data, unsent[i].length, GP_BROADCAST)) {\n"
                    "            LOGGER_WARNING(chat->log, \"Failed to send a broadcast again after a new handshake\");\n"
                    "        }\n"
                    "\n"
                    "        free(unsent[i].data);\n"
                    "    }\n"
                    "\n"
                    "    LOGGER_DEBUG(chat->log, \"Sent %u broadcasts again after a new handshake\", count);\n"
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
                "/** @brief KHANDAQ (gc held broadcasts): keeps the messages the peer of `gconn` has not acknowledged, oldest first,\n"
                " * before a new handshake drops the send array (clear_message_arrays()).\n"
                " *\n"
                " * A private message sent to a peer that had timed us out, or just before its new handshake request came, went with\n"
                " * the array: the client had it as sent, and the peer never got it. Kept, it goes again after our peer info on the new\n"
                " * connection (send_unsent_broadcasts()). Only messages are kept (plain, action and private), which nothing else\n"
                " * carries. A status or a nick is in our peer info and a role in the lists the peers sync, so an old one sent again\n"
                " * after our peer info would set the peer back; a kick or an exit was meant for the group as it was then. A broadcast\n"
                " * sent in fragments is not kept: its first fragments may be gone from the array already.\n"
                " */\n"
                "non_null()\n"
                "static void keep_unsent_broadcasts(const Logger *log, GC_Connection *gconn)\n"
                "{\n"
                "    const uint16_t end = gcc_get_array_index(gconn->send_message_id);\n"
                "\n"
                "    for (uint16_t i = gconn->send_array_start; i != end; i = (i + 1) % GCC_BUFFER_SIZE) {\n"
                "        GC_Message_Array_Entry *entry = &gconn->send_array[i];\n"
                "\n"
                "        if (entry->time_added == 0 || entry->packet_type != GP_BROADCAST || entry->data == nullptr) {\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        // A broadcast starts with its type (make_gc_broadcast_header()).\n"
                "        if (entry->data_length < 1\n"
                "                || (entry->data[0] != GM_PLAIN_MESSAGE && entry->data[0] != GM_ACTION_MESSAGE\n"
                "                    && entry->data[0] != GM_PRIVATE_MESSAGE)) {\n"
                "            continue;\n"
                "        }\n"
                "\n"
                "        if (gconn->unsent_broadcasts_count >= GC_MAX_HELD_BROADCASTS) {\n"
                "            LOGGER_WARNING(log, \"Too many unacknowledged broadcasts to keep over a new handshake\");\n"
                "            return;\n"
                "        }\n"
                "\n"
                "        if (gconn->unsent_broadcasts == nullptr) {\n"
                "            gconn->unsent_broadcasts = (GC_Held_Broadcast *)calloc(GC_MAX_HELD_BROADCASTS, sizeof(GC_Held_Broadcast));\n"
                "\n"
                "            if (gconn->unsent_broadcasts == nullptr) {\n"
                "                return;\n"
                "            }\n"
                "        }\n"
                "\n"
                "        // The data moves over; clear_message_arrays() frees what stays.\n"
                "        GC_Held_Broadcast *kept = &gconn->unsent_broadcasts[gconn->unsent_broadcasts_count];\n"
                "        kept->data = entry->data;\n"
                "        kept->length = entry->data_length;\n"
                "        entry->data = nullptr;\n"
                "        ++gconn->unsent_broadcasts_count;\n"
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
    ("group_common.h", ((ORIG_HELD_TYPE, REPL_HELD_TYPE), (ORIG_HELD_FIELDS, REPL_HELD_FIELDS))),
    ("group_connection.c", ((ORIG_CLEANUP, REPL_CLEANUP),)),
    ("group_chats.c", ((ORIG_QUEUED_SEND, REPL_QUEUED_SEND), (ORIG_INVITE_FULL, REPL_INVITE_FULL),
                       (ORIG_UNSENT_SEND, REPL_UNSENT_SEND), (ORIG_SELF_UNSENT, REPL_SELF_UNSENT),
                       (ORIG_SELF_AT_ONCE, REPL_SELF_AT_ONCE), (ORIG_HAND_ON, REPL_HAND_ON),
                       (ORIG_PEER_INFO, REPL_PEER_INFO), (ORIG_KEY_RESPONSE, REPL_KEY_RESPONSE),
                       (ORIG_ACK_SELF, REPL_ACK_SELF), (ORIG_RESPONSE_DECLARE, REPL_RESPONSE_DECLARE),
                       (ORIG_LATE_RESPONSE, REPL_LATE_RESPONSE), (ORIG_RESPONSE_SELF, REPL_RESPONSE_SELF),
                       (ORIG_HELPERS, REPL_HELPERS), (ORIG_LATE_REQUEST, REPL_LATE_REQUEST),
                       (ORIG_NEW_SESSION, REPL_NEW_SESSION), (ORIG_HOLD, REPL_HOLD),
                       (ORIG_BROADCAST, REPL_BROADCAST))),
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
                                 " group private messages that a member coming back loses.\n")
                return 1
            src = src.replace(orig, repl, 1)

        open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
        print("apply_khandaq_gc_held_broadcasts: patched " + path + " OK")

    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
