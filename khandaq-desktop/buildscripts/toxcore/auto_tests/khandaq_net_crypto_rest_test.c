/* KHANDAQ (PWR-01): what net_crypto sends a friend at rest.
 *
 * Two toxes, friends over UDP on loopback, each on a fake clock.
 *   (a) prompt ack: a text is acknowledged at the pass that reads it, so its sender has the receipt within three
 *       passes. Before, it waited for the next request, up to CRYPTO_SEND_PACKET_INTERVAL.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "check_compat.h"

#define REST_PASS 200
#define BUSY_PASS 50
#define CONNECT_PASSES 3000
#define TEXTS 10
#define RECEIPT_PASSES 3

typedef struct Peer {
    uint32_t index;
    Tox *tox;
    uint64_t clock;
    Tox_System system;

    Tox_Connection status;
    uint32_t status_changes;
    bool receipt;
} Peer;

static uint64_t peer_clock(void *user_data)
{
    return ((const Peer *)user_data)->clock;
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
    peer->system = tox_default_system();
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

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Peer *peers = (Peer *)calloc(2, sizeof(Peer));
    ck_assert(peers != nullptr);
    create_peer(&peers[0], 0);
    create_peer(&peers[1], 1);
    connect_peers(peers);

    test_prompt_ack(peers, BUSY_PASS);
    test_prompt_ack(peers, REST_PASS);

    for (int i = 0; i < 2; ++i) {
        tox_kill(peers[i].tox);
    }

    free(peers);
    return 0;
}
