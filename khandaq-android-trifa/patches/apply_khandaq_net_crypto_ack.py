#!/usr/bin/env python3
# KHANDAQ (PWR-01, prompt ack): a lossless packet that comes at a slow pace is acknowledged in the pass that takes it.
#
# PWR-01, what a friend costs at rest. net_crypto acknowledges with its request packet, which went at the pace of the
# packets it got: below CRYPTO_PACKET_MIN_RATE (4 a second) only every CRYPTO_SEND_PACKET_INTERVAL (1 s). A lone text
# raised the rate only for the pass after it, as the rate is counted after its test; at a pass every 54 ms that pass
# sent a request only when the last one went more than 244 ms before, so about a quarter of texts waited up to 1 s for
# their acknowledgement, and their sender for the receipt. A request now goes in the pass that takes a lossless packet
# moving the start of the receive buffer while the pace is slow: at most one a pass, as a request sent earlier in the
# pass carried the start already, and a faster flow keeps the pace of the rate. Nothing changes on the wire.
#
# The desktop copy of toxcore (khandaq-desktop/buildscripts/toxcore, both amalgamations) and the iOS copy
# (khandaq-ios/local_pod_repo/toxcore) carry the change; scripts/check-net-crypto-rest.py holds them together, and
# khandaq-desktop/buildscripts/toxcore/auto_tests/khandaq_net_crypto_rest_test.c runs it on two local toxes.
# apply_khandaq_net_crypto_quiet.py runs after this script.
#
# Context-independent substring replace (robust to line drift), same convention as the other
# apply_khandaq_*.py scripts. A target that is missing or not unique fails the build, so an .so
# cannot ship without the change. Run during the native build against a freshly-cloned toxcore tree:
#   python3 apply_khandaq_net_crypto_ack.py toxcore
import os
import sys

MARKER = "KHANDAQ (PWR-01, prompt ack)"

# --- the start of the receive buffer the last request carried ---
ORIG_STRUCT = ("    uint64_t last_request_packet_sent;\n"
               "    uint64_t direct_send_attempt_time;\n"
               "\n"
               "    uint32_t packet_counter;\n")

REPL_STRUCT = ("    uint64_t last_request_packet_sent;\n"
               "    uint64_t direct_send_attempt_time;\n"
               "\n"
               "    /* KHANDAQ (PWR-01, prompt ack): the start of the receive buffer our last request packet carried, "
               "which is what\n"
               "     * the peer knows we have. A lossless packet that moves the start is acknowledged in the pass that "
               "takes it. */\n"
               "    uint32_t khandaq_acked_start;\n"
               "\n"
               "    uint32_t packet_counter;\n")

# --- send_request_packet notes what it acknowledged ---
ORIG_REQUEST_CONN = ("static int send_request_packet(Net_Crypto *c, int crypt_connection_id)\n"
                     "{\n"
                     "    const Crypto_Connection *conn = get_crypto_connection(c, crypt_connection_id);\n"
                     "\n"
                     "    if (conn == nullptr) {\n")

REPL_REQUEST_CONN = ("static int send_request_packet(Net_Crypto *c, int crypt_connection_id)\n"
                     "{\n"
                     "    Crypto_Connection *conn = get_crypto_connection(c, crypt_connection_id);\n"
                     "\n"
                     "    if (conn == nullptr) {\n")

# --- the start a request acknowledged ---
ORIG_REQUEST_ACKED = ("\n"
                      "    return send_data_packet_helper(c, crypt_connection_id, conn->recv_array.buffer_start, "
                      "conn->send_array.buffer_end, data,\n"
                      "                                   len);\n"
                      "}\n")

REPL_REQUEST_ACKED = ("\n"
                      "    // KHANDAQ (PWR-01, prompt ack): the start this request acknowledges.\n"
                      "    const uint32_t acked_start = conn->recv_array.buffer_start;\n"
                      "    const int ret = send_data_packet_helper(c, crypt_connection_id, acked_start, "
                      "conn->send_array.buffer_end,\n"
                      "                                            data, len);\n"
                      "\n"
                      "    if (ret == 0) {\n"
                      "        conn->khandaq_acked_start = acked_start;\n"
                      "    }\n"
                      "\n"
                      "    return ret;\n"
                      "}\n")

# --- a lossless packet that moved the start is acknowledged in the pass that takes it ---
ORIG_PROMPT_ACK = ("        }\n"
                   "\n"
                   "        if (conn->status == CRYPTO_CONN_ESTABLISHED) {\n"
                   "            if (conn->packet_recv_rate > CRYPTO_PACKET_MIN_RATE) {\n")

REPL_PROMPT_ACK = ("        }\n"
                   "\n"
                   "        /* KHANDAQ (PWR-01, prompt ack): a lossless packet that moved the start of the receive "
                   "buffer is acknowledged\n"
                   "         * at this pass. Below CRYPTO_PACKET_MIN_RATE nothing else did it: the rate below is "
                   "counted after its test,\n"
                   "         * so a lone packet raises it only for the next pass, which sends a request only when the "
                   "last one went more\n"
                   "         * than 12.5 * (rate + 1) ms before (244 ms at a pass every 54 ms). Otherwise the packet "
                   "waited for the\n"
                   "         * request of every CRYPTO_SEND_PACKET_INTERVAL above, and the receipt of its sender as "
                   "long. It goes at most\n"
                   "         * once a pass, as a request sent earlier in the pass carried the start already; a faster "
                   "flow keeps the\n"
                   "         * pace of the rate below. */\n"
                   "        if (conn->status == CRYPTO_CONN_ESTABLISHED && conn->packet_recv_rate <= "
                   "CRYPTO_PACKET_MIN_RATE\n"
                   "                && conn->recv_array.buffer_start != conn->khandaq_acked_start) {\n"
                   "            if (send_request_packet(c, i) == 0) {\n"
                   "                conn->last_request_packet_sent = temp_time;\n"
                   "            }\n"
                   "        }\n"
                   "\n"
                   "        if (conn->status == CRYPTO_CONN_ESTABLISHED) {\n"
                   "            if (conn->packet_recv_rate > CRYPTO_PACKET_MIN_RATE) {\n")

EDITS = (
    (ORIG_STRUCT, REPL_STRUCT),
    (ORIG_REQUEST_CONN, REPL_REQUEST_CONN),
    (ORIG_REQUEST_ACKED, REPL_REQUEST_ACKED),
    (ORIG_PROMPT_ACK, REPL_PROMPT_ACK),
)


def main(src_dir):
    path = os.path.join(src_dir, "net_crypto.c")
    src = open(path, "r", encoding="utf-8", errors="surrogateescape").read()

    if MARKER in src:
        print("apply_khandaq_net_crypto_ack: " + path + " already patched")
        return 0

    for orig, repl in EDITS:
        count = src.count(orig)
        if count != 1:
            sys.stderr.write("apply_khandaq_net_crypto_ack: expected exactly one target in " + path + ", found "
                             + str(count) + " -- toxcore may have changed; aborting so the build does not"
                             " ship texts acknowledged a second late.\n")
            return 1
        src = src.replace(orig, repl, 1)

    open(path, "w", encoding="utf-8", errors="surrogateescape").write(src)
    print("apply_khandaq_net_crypto_ack: patched " + path + " OK")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "toxcore"))
