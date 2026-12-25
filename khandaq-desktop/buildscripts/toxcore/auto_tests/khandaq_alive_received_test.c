/* KHANDAQ (docs/NETWORK.md rule 69): toxcore counts the alive packets of each friend.
 *
 * Two toxes, friends over UDP on loopback, each on a fake clock and with a Network of its own that can lose on the
 * way what it sends the other. Neither sends anything of its own: what tox 0 counts of tox 1 is the PACKET_ID_ALIVE
 * of tox 1's toxcore alone.
 *   (a) linked and at rest, each count grows by one every FRIEND_PING_INTERVAL: more than 8 s apart, as toxcore's
 *       whole seconds go, and no more than 9 s and a pass.
 *   (b) while what tox 1 sends is lost on the way (20 s, short of FRIEND_CONNECTION_TIMEOUT), tox 0's count of it
 *       stands still; once it goes through again, the count grows within 9 s and two passes.
 *   (c) a friend number that is not a friend reads 0, with TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND.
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

#define PASS 200
#define CONNECT_PASSES 3000
#define SETTLE_MS 10000
#define REST_MS 60000
#define LOST_MS 20000
#define AFTER_LOSS_MS 30000

/* Two alive packets of one friend, at a pass of PASS ms: toxcore sends the next once its whole seconds stand more
 * than FRIEND_PING_INTERVAL (8) past those of the last, which is more than 8 s and no more than 9 s later, and the
 * other reads it at its next pass. */
#define ALIVE_GAP_MIN (8000 - PASS)
#define ALIVE_GAP_MAX (9000 + 2 * PASS)

typedef struct Peer {
    uint32_t index;
    Tox *tox;
    uint64_t clock;
    Network network;
    Tox_System system;
    /* what it sends is lost on the way */
    bool cut;
    Tox_Connection status;
} Peer;

static Network_Funcs cutting_funcs;

static uint64_t peer_clock(void *user_data)
{
    return ((const Peer *)user_data)->clock;
}

static int cutting_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const Peer *peer = (const Peer *)obj;

    if (peer->cut) {
        return (int)len;
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static void on_connection(Tox *tox, uint32_t friend_number, Tox_Connection status, void *user_data)
{
    ((Peer *)user_data)->status = status;
}

static void iterate(Peer *peers)
{
    /* A datagram on loopback reaches the other socket a little later, so each tox gets its time. */
    for (int i = 0; i < 2; ++i) {
        tox_iterate(peers[i].tox, &peers[i]);
        peers[i].clock += PASS;
        c_sleep(1);
    }
}

static uint32_t alive_of_friend(const Peer *peer)
{
    Tox_Err_Friend_Query err;
    const uint32_t count = tox_khandaq_friend_get_alive_received(peer->tox, 0, &err);
    ck_assert_msg(err == TOX_ERR_FRIEND_QUERY_OK, "tox %u: the count of its friend failed: %d", peer->index, err);
    return count;
}

static void create_peer(Peer *peer, uint32_t index)
{
    peer->index = index;
    peer->clock = 1000000;
    peer->network.funcs = &cutting_funcs;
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

    for (uint32_t pass = 0; pass < CONNECT_PASSES; ++pass) {
        if (peers[0].status != TOX_CONNECTION_NONE && peers[1].status != TOX_CONNECTION_NONE) {
            printf("linked after %u passes\n", pass);
            return;
        }

        iterate(peers);
    }

    ck_assert_msg(false, "the two did not link in %d passes", CONNECT_PASSES);
}

/* (a): each count grows by one every FRIEND_PING_INTERVAL. */
static void check_alive_at_rest(Peer *peers)
{
    uint32_t last_count[2];
    uint64_t last_at[2] = {0, 0};
    uint32_t grew[2] = {0, 0};

    for (int i = 0; i < 2; ++i) {
        last_count[i] = alive_of_friend(&peers[i]);
    }

    for (uint64_t t = 0; t < REST_MS; t += PASS) {
        iterate(peers);

        for (int i = 0; i < 2; ++i) {
            const uint32_t count = alive_of_friend(&peers[i]);

            if (count == last_count[i]) {
                continue;
            }

            ck_assert_msg(count == last_count[i] + 1, "tox %u: its count of its friend went from %u to %u in a pass",
                          peers[i].index, last_count[i], count);

            if (last_at[i] != 0) {
                const uint64_t gap = peers[i].clock - last_at[i];
                ck_assert_msg(gap >= ALIVE_GAP_MIN && gap <= ALIVE_GAP_MAX,
                              "tox %u: two alive packets of its friend %u ms apart", peers[i].index, (unsigned)gap);
            }

            last_count[i] = count;
            last_at[i] = peers[i].clock;
            ++grew[i];
        }
    }

    for (int i = 0; i < 2; ++i) {
        /* 60 s at 8 to 9 s apart: 6 to 8 alive packets. */
        ck_assert_msg(grew[i] >= REST_MS / ALIVE_GAP_MAX && grew[i] <= REST_MS / 8000 + 1,
                      "tox %u: %u alive packets of its friend in %d ms", peers[i].index, grew[i], REST_MS);
        printf("tox %u: %u alive packets of its friend in %d ms, the last count %u\n", peers[i].index, grew[i], REST_MS,
               last_count[i]);
    }
}

/* (b): what is lost on the way is not counted. */
static void check_alive_lost_on_the_way(Peer *peers)
{
    const uint32_t before = alive_of_friend(&peers[0]);
    peers[1].cut = true;

    for (uint64_t t = 0; t < LOST_MS; t += PASS) {
        iterate(peers);
        ck_assert_msg(alive_of_friend(&peers[0]) == before, "tox 0 counted an alive packet that was lost on the way");
    }

    ck_assert_msg(peers[0].status != TOX_CONNECTION_NONE, "tox 0 dropped the link within %d ms", LOST_MS);
    peers[1].cut = false;

    for (uint64_t t = 0; t < AFTER_LOSS_MS; t += PASS) {
        iterate(peers);

        if (alive_of_friend(&peers[0]) != before) {
            ck_assert_msg(t <= ALIVE_GAP_MAX, "the first alive packet after the loss came after %u ms", (unsigned)t);
            printf("after the loss: the count of tox 0 grew after %u ms\n", (unsigned)t);
            return;
        }
    }

    ck_assert_msg(false, "no alive packet of tox 1 counted within %d ms after the loss", AFTER_LOSS_MS);
}

/* (c): a friend number that is not a friend. */
static void check_no_such_friend(const Peer *peer)
{
    Tox_Err_Friend_Query err;
    const uint32_t count = tox_khandaq_friend_get_alive_received(peer->tox, 7, &err);
    ck_assert_msg(count == 0 && err == TOX_ERR_FRIEND_QUERY_FRIEND_NOT_FOUND,
                  "a friend number that is not a friend read %u, error %d", count, err);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    cutting_funcs = *system_network()->funcs;
    cutting_funcs.sendto = cutting_sendto;

    Peer peers[2];
    memset(peers, 0, sizeof(peers));
    create_peer(&peers[0], 0);
    create_peer(&peers[1], 1);
    connect_peers(peers);

    for (uint64_t t = 0; t < SETTLE_MS; t += PASS) {
        iterate(peers);
    }

    check_alive_at_rest(peers);
    check_alive_lost_on_the_way(peers);
    check_no_such_friend(&peers[0]);

    for (int i = 0; i < 2; ++i) {
        tox_kill(peers[i].tox);
    }

    printf("alive count: ok\n");
    return 0;
}
