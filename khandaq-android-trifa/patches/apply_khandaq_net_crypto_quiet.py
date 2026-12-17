#!/usr/bin/env python3
# KHANDAQ (PWR-01, quiet connection): a friend at rest is sent a request packet every 3 s, not every second.
#
# PWR-01, what a friend costs at rest. net_crypto sent each friend an empty request packet (32 bytes of UDP) every
# CRYPTO_SEND_PACKET_INTERVAL (1 s), most of what a phone at rest sends. That request waits now while it has nothing
# to say: nothing missing on our side, nothing of ours not acknowledged, the acknowledgement sent twice, no lossy
# packet (a call) either way within a second, no sign of loss within 60 s, and the peer had a packet of ours within
# 3 s. A peer, an old one too, takes our direct UDP for gone after UDP_DIRECT_TIMEOUT (8 s) without a packet of ours,
# so it gets one at least every 3 s. The signs of loss: a gap in what we got, nothing from the peer for 4 s, a packet
# of ours the peer asks for again. Nothing changes on the wire: what goes is what went.
#
# It runs after apply_khandaq_net_crypto_ack.py, whose acknowledgement it counts. The desktop copy of toxcore
# (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy (khandaq-ios/local_pod_repo/toxcore)
# carry the change; scripts/check-net-crypto-rest.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/khandaq_net_crypto_rest_test.c runs it on two local toxes.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree:
#   python3 apply_khandaq_net_crypto_quiet.py toxcore
import os
import sys

MARKER = "KHANDAQ (PWR-01, quiet connection)"

# --- what the quiet connection goes by ---
ORIG_STRUCT = ("     * the peer knows we have. A lossless packet that moves the start is acknowledged in the pass that "
               "takes it. */\n"
               "    uint32_t khandaq_acked_start;\n"
               "\n"
               "    uint32_t packet_counter;\n")

REPL_STRUCT = ("     * the peer knows we have. A lossless packet that moves the start is acknowledged in the pass that "
               "takes it. */\n"
               "    uint32_t khandaq_acked_start;\n"
               "\n"
               "    /* KHANDAQ (PWR-01, quiet connection): how many request packets carried khandaq_acked_start; when "
               "a data packet\n"
               "     * last went to the peer and last came from it, when a lossy one last went either way, and when we "
               "last saw a\n"
               "     * sign of loss, all in ms. */\n"
               "    uint8_t khandaq_ack_sends;\n"
               "    uint64_t khandaq_last_sent;\n"
               "    uint64_t khandaq_last_recv;\n"
               "    uint64_t khandaq_last_lossy;\n"
               "    uint64_t khandaq_loss_seen;\n"
               "\n"
               "    uint32_t packet_counter;\n")

# --- when a data packet last went to the peer ---
ORIG_SENT = ("\n"
             "    return send_packet_to(c, crypt_connection_id, packet, SIZEOF_VLA(packet));\n"
             "}\n")

REPL_SENT = ("\n"
             "    const int ret = send_packet_to(c, crypt_connection_id, packet, SIZEOF_VLA(packet));\n"
             "\n"
             "    if (ret == 0) {\n"
             "        // KHANDAQ (PWR-01, quiet connection): the peer has a packet of ours.\n"
             "        conn->khandaq_last_sent = current_time_monotonic(c->mono_time);\n"
             "    }\n"
             "\n"
             "    return ret;\n"
             "}\n")

# --- how many times the peer was sent the acknowledgement ---
ORIG_ACK_SENDS = ("    if (ret == 0) {\n"
                  "        conn->khandaq_acked_start = acked_start;\n"
                  "    }\n")

REPL_ACK_SENDS = ("    if (ret == 0) {\n"
                  "        if (conn->khandaq_acked_start != acked_start) {\n"
                  "            conn->khandaq_acked_start = acked_start;\n"
                  "            conn->khandaq_ack_sends = 0;\n"
                  "        }\n"
                  "\n"
                  "        // KHANDAQ (PWR-01, quiet connection): how many times the peer was sent this "
                  "acknowledgement.\n"
                  "        if (conn->khandaq_ack_sends < UINT8_MAX) {\n"
                  "            ++conn->khandaq_ack_sends;\n"
                  "        }\n"
                  "    }\n")

# --- when the peer was last heard from ---
ORIG_RECV = ("    num = net_ntohl(num);\n"
             "\n"
             "    uint64_t rtt_calc_time = 0;\n"
             "\n")

REPL_RECV = ("    num = net_ntohl(num);\n"
             "\n"
             "    // KHANDAQ (PWR-01, quiet connection): the peer was heard from.\n"
             "    const uint64_t recv_time = current_time_monotonic(c->mono_time);\n"
             "    conn->khandaq_last_recv = recv_time;\n"
             "\n"
             "    uint64_t rtt_calc_time = 0;\n"
             "\n")

# --- the peer asked for a packet of ours again ---
ORIG_RESEND_ASKED = ("        }\n"
                     "\n"
                     "        set_buffer_end(&conn->recv_array, num);\n"
                     "    } else if (real_data[0] >= PACKET_ID_RANGE_LOSSLESS_START && real_data[0] <= "
                     "PACKET_ID_RANGE_LOSSLESS_END) {\n")

REPL_RESEND_ASKED = ("        }\n"
                     "\n"
                     "        // KHANDAQ (PWR-01, quiet connection): the peer missed a packet of ours.\n"
                     "        if (requested > 0) {\n"
                     "            conn->khandaq_loss_seen = recv_time;\n"
                     "        }\n"
                     "\n"
                     "        set_buffer_end(&conn->recv_array, num);\n"
                     "    } else if (real_data[0] >= PACKET_ID_RANGE_LOSSLESS_START && real_data[0] <= "
                     "PACKET_ID_RANGE_LOSSLESS_END) {\n")

# --- a lossy packet came ---
ORIG_LOSSY_RECV = ("\n"
                   "        set_buffer_end(&conn->recv_array, num);\n"
                   "\n"
                   "        if (conn->connection_lossy_data_callback != nullptr) {\n")

REPL_LOSSY_RECV = ("\n"
                   "        set_buffer_end(&conn->recv_array, num);\n"
                   "        // KHANDAQ (PWR-01, quiet connection): a call, say.\n"
                   "        conn->khandaq_last_lossy = recv_time;\n"
                   "\n"
                   "        if (conn->connection_lossy_data_callback != nullptr) {\n")

# --- when the request of every second can wait ---
ORIG_CAN_WAIT = ("#define SEND_QUEUE_RATIO 2.0\n"
                 "\n"
                 "non_null()\n"
                 "static void send_crypto_packets(Net_Crypto *c)\n")

REPL_CAN_WAIT = ("#define SEND_QUEUE_RATIO 2.0\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): the longest a quiet connection goes without sending its peer "
                 "a packet, in ms.\n"
                 " * A peer, an old one too, takes our direct UDP for gone after UDP_DIRECT_TIMEOUT (8 s) without a "
                 "packet of ours, and\n"
                 " * 3 s leaves room for one of them lost. */\n"
                 "#define KHANDAQ_QUIET_SEND_INTERVAL 3000\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): how many request packets carry an acknowledgement before it "
                 "is left to stand,\n"
                 " * so that one of them lost keeps the peer waiting no longer than before. */\n"
                 "#define KHANDAQ_ACK_SENDS 2\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): a peer at rest sends at least every "
                 "KHANDAQ_QUIET_SEND_INTERVAL (an old one\n"
                 " * every CRYPTO_SEND_PACKET_INTERVAL), so nothing from it for longer than this, in ms, means a "
                 "packet was lost. */\n"
                 "#define KHANDAQ_QUIET_GAP (KHANDAQ_QUIET_SEND_INTERVAL + CRYPTO_SEND_PACKET_INTERVAL)\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): how long after a sign of loss a connection keeps its request "
                 "every\n"
                 " * CRYPTO_SEND_PACKET_INTERVAL, in ms. On a lossy path two of our packets lost in a row would leave "
                 "the peer more than\n"
                 " * UDP_DIRECT_TIMEOUT without one at the quiet pace. */\n"
                 "#define KHANDAQ_QUIET_AFTER_LOSS 60000\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): a gap in what we got, or nothing from the peer for "
                 "KHANDAQ_QUIET_GAP. A\n"
                 " * request the peer asks of us again is the third sign, seen where its request comes in. */\n"
                 "non_null()\n"
                 "static void khandaq_note_loss(Crypto_Connection *conn, uint64_t temp_time)\n"
                 "{\n"
                 "    if (conn->recv_array.buffer_start != conn->recv_array.buffer_end\n"
                 "            || conn->khandaq_last_recv + KHANDAQ_QUIET_GAP < temp_time) {\n"
                 "        conn->khandaq_loss_seen = temp_time;\n"
                 "    }\n"
                 "}\n"
                 "\n"
                 "/** KHANDAQ (PWR-01, quiet connection): whether the request of every CRYPTO_SEND_PACKET_INTERVAL can "
                 "wait. At rest it\n"
                 " * asks for nothing and repeats an acknowledgement the peer has, so it waits while the peer had a "
                 "packet of ours\n"
                 " * within KHANDAQ_QUIET_SEND_INTERVAL: nothing missing on our side, nothing of ours not "
                 "acknowledged, the\n"
                 " * acknowledgement sent KHANDAQ_ACK_SENDS times, no lossy packet (a call) either way within\n"
                 " * CRYPTO_SEND_PACKET_INTERVAL and no sign of loss within KHANDAQ_QUIET_AFTER_LOSS. Any of them "
                 "sends the request\n"
                 " * every CRYPTO_SEND_PACKET_INTERVAL again. Nothing changes on the wire: what goes is what went. */\n"
                 "non_null()\n"
                 "static bool khandaq_request_can_wait(const Crypto_Connection *conn, uint64_t temp_time)\n"
                 "{\n"
                 "    return conn->status == CRYPTO_CONN_ESTABLISHED\n"
                 "           && conn->recv_array.buffer_start == conn->recv_array.buffer_end\n"
                 "           && num_packets_array(&conn->send_array) == 0\n"
                 "           && conn->khandaq_acked_start == conn->recv_array.buffer_start\n"
                 "           && conn->khandaq_ack_sends >= KHANDAQ_ACK_SENDS\n"
                 "           && conn->khandaq_last_lossy + CRYPTO_SEND_PACKET_INTERVAL < temp_time\n"
                 "           && conn->khandaq_loss_seen + KHANDAQ_QUIET_AFTER_LOSS < temp_time\n"
                 "           && conn->khandaq_last_sent + KHANDAQ_QUIET_SEND_INTERVAL > temp_time;\n"
                 "}\n"
                 "\n"
                 "non_null()\n"
                 "static void send_crypto_packets(Net_Crypto *c)\n")

# --- the request of every second waits while the connection is quiet ---
ORIG_PERIODIC = ("\n"
                 "        if ((conn->status == CRYPTO_CONN_NOT_CONFIRMED || conn->status == CRYPTO_CONN_ESTABLISHED)\n"
                 "                && (CRYPTO_SEND_PACKET_INTERVAL + conn->last_request_packet_sent) < temp_time) {\n"
                 "            if (send_request_packet(c, i) == 0) {\n")

REPL_PERIODIC = ("\n"
                 "        if (conn->status == CRYPTO_CONN_ESTABLISHED) {\n"
                 "            khandaq_note_loss(conn, temp_time);\n"
                 "        }\n"
                 "\n"
                 "        if ((conn->status == CRYPTO_CONN_NOT_CONFIRMED || conn->status == CRYPTO_CONN_ESTABLISHED)\n"
                 "                && (CRYPTO_SEND_PACKET_INTERVAL + conn->last_request_packet_sent) < temp_time\n"
                 "                && !khandaq_request_can_wait(conn, temp_time)) {\n"
                 "            if (send_request_packet(c, i) == 0) {\n")

# --- a lossy packet went ---
ORIG_LOSSY_SENT = ("        ret = send_data_packet_helper(c, crypt_connection_id, buffer_start, buffer_end, data, "
                   "length);\n"
                   "    }\n")

REPL_LOSSY_SENT = ("        ret = send_data_packet_helper(c, crypt_connection_id, buffer_start, buffer_end, data, "
                   "length);\n"
                   "\n"
                   "        if (ret == 0) {\n"
                   "            // KHANDAQ (PWR-01, quiet connection): a call, say.\n"
                   "            conn->khandaq_last_lossy = current_time_monotonic(c->mono_time);\n"
                   "        }\n"
                   "    }\n")

EDITS = (
    (ORIG_STRUCT, REPL_STRUCT),
    (ORIG_SENT, REPL_SENT),
    (ORIG_ACK_SENDS, REPL_ACK_SENDS),
    (ORIG_RECV, REPL_RECV),
    (ORIG_RESEND_ASKED, REPL_RESEND_ASKED),
    (ORIG_LOSSY_RECV, REPL_LOSSY_RECV),
    (ORIG_CAN_WAIT, REPL_CAN_WAIT),
    (ORIG_PERIODIC, REPL_PERIODIC),
    (ORIG_LOSSY_SENT, REPL_LOSSY_SENT),
)


def main(src_dir):
    path = os.path.join(src_dir, "net_crypto.c")
    src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

    if MARKER in src:
        print("apply_khandaq_net_crypto_quiet: " + path + " already patched")
        return 0

    for orig, repl in EDITS:
        count = src.count(orig)
        if count != 1:
            sys.stderr.write("apply_khandaq_net_crypto_quiet: expected exactly one target in " + path + ", found "
                             + str(count) + " -- toxcore may have changed; aborting so the build does not"
                             " ship a request every second to each friend at rest.\n")
            return 1
        src = src.replace(orig, repl, 1)

    open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
    print("apply_khandaq_net_crypto_quiet: patched " + path + " OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
