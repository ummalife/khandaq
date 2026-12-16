/* KHANDAQ (PWR-01): what net_crypto sends a friend at rest.
 *
 * Two toxes, friends over UDP on loopback, each on a fake clock and with a Network of its own that counts the crypto
 * data datagrams it sends the other (and can lose them on the way). A datagram of SMALL_DATAGRAM bytes is a request
 * packet that asks for nothing, or a lossless packet of one byte such as the ping of friend_connection.
 *   (a) prompt ack: a text is acknowledged at the pass that reads it, so its sender has the receipt within three
 *       passes. Before, it waited for the next request, up to CRYPTO_SEND_PACKET_INTERVAL.
 *   (b) quiet connection: at rest tox 0 sends tox 1 at most 0.65 small datagrams a second (1.1 before: a request
 *       every 1.2 s, the ping and the acknowledgements of the ping of the other), never stays silent longer than 3 s
 *       and two passes, and the link stays UDP.
 *   (c) a call: while lossy packets go either way, both send a request at least every 1.4 s.
 *   (d) a sign of loss (a text of tox 1 lost on the way, so tox 0 has a gap in what it got): tox 0 sends a request at
 *       least every 1.4 s for the next 50 s, and is quiet again 70 s after.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "check_compat.h"

/* An empty request packet, or a lossless packet of one byte, as a crypto data datagram. */
#define SMALL_DATAGRAM 32

#define REST_PASS 200
#define BUSY_PASS 50
#define CONNECT_PASSES 3000
#define SETTLE_MS 70000
#define REST_MS 300000
#define CALL_MS 30000
#define AFTER_LOSS_MS 50000
#define QUIET_AGAIN_MS 70000
#define QUIET_MEASURE_MS 120000
#define TEXTS 10
#define RECEIPT_PASSES 3

/* What a peer may leave at rest between two datagrams: KHANDAQ_QUIET_SEND_INTERVAL, a pass and room. */
#define QUIET_GAP_MAX (3000 + 2 * REST_PASS)
/* What it sends at most at rest, per second: in each 9 s its ping, the acknowledgement of the ping of the other and
 * its repeat, and two requests between, about 0.56 a second; before, about 1.1. */
#define QUIET_SMALL_PER_S 0.65
/* The request of every CRYPTO_SEND_PACKET_INTERVAL, at a pass of 200 ms and with room. */
#define ACTIVE_GAP_MAX 1400

typedef struct Peer {
    uint32_t index;
    Tox *tox;
    uint64_t clock;
    Network network;
    Tox_System system;

    /* What it sent the other, as datagrams of crypto data, since the counts were reset. */
    uint32_t small;
    uint64_t last_small;
    uint64_t last_data;
    uint64_t max_small_gap;
    uint64_t max_data_gap;
    uint64_t first_small;
    /* crypto data datagrams longer than SMALL_DATAGRAM to lose on the way */
    uint32_t lose_next_large;

    Tox_Connection status;
    uint32_t status_changes;
    bool receipt;
} Peer;

static Network_Funcs counting_funcs;

static uint64_t peer_clock(void *user_data)
{
    return ((const Peer *)user_data)->clock;
}

static int counting_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    Peer *peer = (Peer *)obj;

    if (len > 0 && buf[0] == NET_PACKET_CRYPTO_DATA) {
        if (peer->lose_next_large > 0 && len > SMALL_DATAGRAM) {
            --peer->lose_next_large;
            return (int)len;
        }

        const uint64_t t = peer->clock;

        if (peer->last_data != 0 && t - peer->last_data > peer->max_data_gap) {
            peer->max_data_gap = t - peer->last_data;
        }

        peer->last_data = t;

        if (len == SMALL_DATAGRAM) {
            if (peer->last_small != 0 && t - peer->last_small > peer->max_small_gap) {
                peer->max_small_gap = t - peer->last_small;
            }

            if (peer->first_small == 0) {
                peer->first_small = t;
            }

            peer->last_small = t;
            ++peer->small;
        }
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static void reset_counts(Peer *peer)
{
    peer->small = 0;
    peer->last_small = 0;
    peer->last_data = 0;
    peer->max_small_gap = 0;
    peer->max_data_gap = 0;
    peer->first_small = 0;
}

static void on_connection(Tox *tox, uint32_t friend_number, Tox_Connection status, void *user_data)
{
    Peer *peer = (Peer *)user_data;

    if (peer->status != TOX_CONNECTION_NONE) {
        ++peer->status_changes;
        printf("   tox %u: the link went from %d to %d\n", peer->index, peer->status, status);
    }

    peer->status = status;
}

static void on_receipt(Tox *tox, uint32_t friend_number, uint32_t message_id, void *user_data)
{
    ((Peer *)user_data)->receipt = true;
}

static void iterate(Peer *peers, uint64_t pass)
{
    /* A datagram on loopback reaches the other socket a little later, so each tox gets its time. */
    for (int i = 0; i < 2; ++i) {
        tox_iterate(peers[i].tox, &peers[i]);
        peers[i].clock += pass;
        c_sleep(1);
    }
}

static void run_for(Peer *peers, uint64_t ms, uint64_t pass)
{
    for (uint64_t t = 0; t < ms; t += pass) {
        iterate(peers, pass);
    }
}

static void create_peer(Peer *peer, uint32_t index)
{
    peer->index = index;
    peer->clock = 1000000;
    peer->network.funcs = &counting_funcs;
    peer->network.obj = peer;
    peer->system = tox_default_system();
    peer->system.ns = &peer->network;
    peer->system.mono_time_callback = peer_clock;
    peer->system.mono_time_user_data = peer;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_operating_system(options, &peer->system);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, 33545);
    tox_options_set_end_port(options, 33545 + 2000);

    Tox_Err_New err;
    peer->tox = tox_new(options, &err);
    tox_options_free(options);
    ck_assert_msg(peer->tox != nullptr, "tox_new failed: %d", err);

    tox_callback_friend_connection_status(peer->tox, on_connection);
    tox_callback_friend_read_receipt(peer->tox, on_receipt);
}

static void connect_peers(Peer *peers)
{
    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(peers[0].tox, dht_key);
    const uint16_t dht_port = tox_self_get_udp_port(peers[0].tox, nullptr);
    Tox_Err_Bootstrap err;
    tox_bootstrap(peers[1].tox, "localhost", dht_port, dht_key, &err);
    ck_assert(err == TOX_ERR_BOOTSTRAP_OK);

    for (int i = 0; i < 2; ++i) {
        uint8_t key[TOX_PUBLIC_KEY_SIZE];
        tox_self_get_public_key(peers[1 - i].tox, key);
        Tox_Err_Friend_Add add_err;
        tox_friend_add_norequest(peers[i].tox, key, &add_err);
        ck_assert(add_err == TOX_ERR_FRIEND_ADD_OK);
    }

    for (int n = 0; peers[0].status != TOX_CONNECTION_UDP || peers[1].status != TOX_CONNECTION_UDP; ++n) {
        ck_assert_msg(n < CONNECT_PASSES, "the friends did not connect over UDP");
        iterate(peers, REST_PASS);
    }

    peers[0].status_changes = 0;
    peers[1].status_changes = 0;
    printf("friends connected over UDP\n");
}

/* (a) A text is acknowledged at the pass that reads it, wherever it falls between two requests of its receiver. */
static void test_prompt_ack(Peer *peers, uint64_t pass)
{
    for (int text = 0; text < TEXTS; ++text) {
        /* The texts fall at points spread over CRYPTO_SEND_PACKET_INTERVAL: before, most waited for its request. */
        run_for(peers, 2000 + (uint64_t)(text * 337 % 1000), pass);
        peers[1].receipt = false;
        const uint8_t message[] = "text";
        Tox_Err_Friend_Send_Message err;
        tox_friend_send_message(peers[1].tox, 0, TOX_MESSAGE_TYPE_NORMAL, message, sizeof(message) - 1, &err);
        ck_assert(err == TOX_ERR_FRIEND_SEND_MESSAGE_OK);

        int passes = 0;

        while (!peers[1].receipt) {
            ck_assert_msg(passes < 100, "(a) no receipt after 100 passes");
            iterate(peers, pass);
            ++passes;
        }

        ck_assert_msg(passes <= RECEIPT_PASSES, "(a) at a pass of %u ms, text %d had its receipt after %d passes",
                      (unsigned)pass, text, passes);
    }

    printf("(a) %d texts at a pass of %u ms: each receipt within %d passes\n", TEXTS, (unsigned)pass,
           RECEIPT_PASSES);
}

static void expect_quiet(Peer *peers, const char *what, uint64_t ms)
{
    reset_counts(&peers[0]);
    run_for(peers, ms, REST_PASS);
    const double per_s = (double)peers[0].small * 1000.0 / (double)ms;
    printf("%s: tox 0 sent %u small datagrams in %u s (%.2f a second), at most %u ms apart\n", what, peers[0].small,
           (unsigned)(ms / 1000), per_s, (unsigned)peers[0].max_data_gap);
    ck_assert_msg(per_s <= QUIET_SMALL_PER_S, "%s: tox 0 sent %.2f small datagrams a second at rest", what, per_s);
    ck_assert_msg(peers[0].max_data_gap <= QUIET_GAP_MAX, "%s: tox 0 sent nothing for %u ms", what,
                  (unsigned)peers[0].max_data_gap);
}

/* (b) At rest a quiet connection sends little, never goes silent for long, and the link stays UDP. */
static void test_quiet(Peer *peers)
{
    run_for(peers, SETTLE_MS, REST_PASS);
    expect_quiet(peers, "(b)", REST_MS);
    ck_assert_msg(peers[0].status_changes == 0 && peers[1].status_changes == 0,
                  "(b) the link changed at rest (%u and %u times)", peers[0].status_changes, peers[1].status_changes);
}

/* (c) While lossy packets go, both keep the request of every second. */
static void test_call(Peer *peers)
{
    const uint8_t lossy[100] = {200};
    reset_counts(&peers[0]);
    reset_counts(&peers[1]);
    const uint64_t start = peers[0].clock;

    for (uint64_t t = 0; t < CALL_MS; t += REST_PASS) {
        tox_friend_send_lossy_packet(peers[0].tox, 0, lossy, sizeof(lossy), nullptr);
        tox_friend_send_lossy_packet(peers[1].tox, 0, lossy, sizeof(lossy), nullptr);
        iterate(peers, REST_PASS);
    }

    printf("(c) a call of %u s: small datagrams at most %u and %u ms apart, the first of tox 0 after %u ms\n",
           CALL_MS / 1000, (unsigned)peers[0].max_small_gap, (unsigned)peers[1].max_small_gap,
           (unsigned)(peers[0].first_small - start));

    for (int i = 0; i < 2; ++i) {
        ck_assert_msg(peers[i].max_small_gap <= ACTIVE_GAP_MAX, "(c) in a call tox %d left %u ms between requests", i,
                      (unsigned)peers[i].max_small_gap);
    }

    ck_assert_msg(peers[0].first_small != 0 && peers[0].first_small - start <= ACTIVE_GAP_MAX,
                  "(c) the first request of the call went late");
}

/* (d) A sign of loss brings the request of every second back, for a while. */
static void test_loss(Peer *peers)
{
    run_for(peers, SETTLE_MS, REST_PASS);
    peers[1].lose_next_large = 1;
    const uint8_t message[] = "a text lost on the way";
    Tox_Err_Friend_Send_Message err;
    tox_friend_send_message(peers[1].tox, 0, TOX_MESSAGE_TYPE_NORMAL, message, sizeof(message) - 1, &err);
    ck_assert(err == TOX_ERR_FRIEND_SEND_MESSAGE_OK);
    ck_assert_msg(peers[1].lose_next_large == 0, "(d) the text did not go out at once");

    /* tox 1 sends its request with the number after the text within a second: tox 0 has a gap, and asks again. */
    run_for(peers, 2000, REST_PASS);
    reset_counts(&peers[0]);
    run_for(peers, AFTER_LOSS_MS, REST_PASS);
    printf("(d) after a datagram lost, tox 0 sent small datagrams at most %u ms apart for %u s\n",
           (unsigned)peers[0].max_small_gap, AFTER_LOSS_MS / 1000);
    ck_assert_msg(peers[0].max_small_gap <= ACTIVE_GAP_MAX, "(d) after a loss tox 0 left %u ms between requests",
                  (unsigned)peers[0].max_small_gap);

    run_for(peers, QUIET_AGAIN_MS - AFTER_LOSS_MS, REST_PASS);
    expect_quiet(peers, "(d) quiet again", QUIET_MEASURE_MS);
    ck_assert_msg(peers[0].status_changes == 0 && peers[1].status_changes == 0,
                  "(d) the link changed (%u and %u times)", peers[0].status_changes, peers[1].status_changes);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    counting_funcs = *system_network()->funcs;
    counting_funcs.sendto = counting_sendto;

    Peer *peers = (Peer *)calloc(2, sizeof(Peer));
    ck_assert(peers != nullptr);
    create_peer(&peers[0], 0);
    create_peer(&peers[1], 1);
    connect_peers(peers);

    test_prompt_ack(peers, BUSY_PASS);
    test_prompt_ack(peers, REST_PASS);
    test_quiet(peers);
    test_call(peers);
    test_loss(peers);

    for (int i = 0; i < 2; ++i) {
        tox_kill(peers[i].tox);
    }

    free(peers);
    return 0;
}
