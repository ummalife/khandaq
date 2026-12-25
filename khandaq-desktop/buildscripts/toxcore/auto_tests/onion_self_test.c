/* KHANDAQ (onion self): a node does not announce itself to its own DHT node, and is no hop of its own paths; two
 * nodes alone still find each other over the onion, and a relay alone still goes online.
 *
 * A response to an announce request lists the nodes closest to the key that its node knows, up to four. Every
 * datagram a tox reads or sends passes the functions of the network below. The 0x80 that starts a path carries a
 * nonce that its 0x81 and its 0x82 carry too, so the nonce tells whose path a hop is on; the announce request the
 * last hop sends on after reading an 0x82 is a request of that path's tox, told by its own nonce where it is read.
 * An announce of a tox about itself carries its real key, a search for a friend a key of its own.
 *
 * Five toxes, each a friend of every other, on UDP: each node knows the four others, so every response names the
 * node that asked among them. Over the friends' connecting and 60 s after it, no tox reads an announce of its own
 * and no tox is a hop of a path of its own; the announces of each tox reach the other toxes, and every tox is online
 * over UDP at the end. A search of a tox for a friend may reach the tox itself, and is counted only.
 *
 * Two toxes, friends, on UDP without local discovery: each node holds the announce of the other, and nobody else
 * does, so each finds the other only by asking its own node. They come online as friends within 60 s, after one of
 * them read data over the onion, which is how the DHT key of a friend comes; neither reads a packet of local
 * discovery, an announce of its own, or a hop of a path of its own.
 *
 * A relay alone, as toxcore's tox_many_tcp has one: a tox on UDP with a TCP relay, bootstrapped off itself, and its
 * friend, which has no UDP and reaches it over the relay only. The relay's own DHT node is the only node it can ask,
 * so it takes itself as its first path node, without which a node never goes online; the two come online as friends
 * within 60 s, and the relay is online.
 *
 * Without the change each of the five toxes announces itself to its own node as soon as a response names it, and
 * the test fails; a node that skips its own node for its friends' searches too never finds its friend among two;
 * a relay that turns its own node away as a path node with none held never goes online.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "check_compat.h"

#include "auto_test_support.h"

#define TOXES 5
#define PAIR 2
/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define SECONDS(s) ((uint32_t)((s) * 1000 / ITERATION_INTERVAL))
/* Announce requests of each tox about itself that the other toxes read at least, over the run. */
#define MIN_ANNOUNCES_READ 10
/* The tox time in which two toxes alone come online as friends. */
#define PAIR_SECONDS 60
/* The relay of the third part takes the first free TCP port of these. */
#define FIRST_RELAY_PORT 34200
#define RELAY_PORTS 100
/* Slots of each set of nonces, a power of two; a set holds at most half of them. */
#define NONCE_SLOTS 65536

typedef struct Nonce_Slot {
    uint8_t nonce[CRYPTO_NONCE_SIZE];
    int origin; /* the tox whose path or request the nonce is of; -1: a free slot */
} Nonce_Slot;

typedef struct Nonce_Set {
    Nonce_Slot slots[NONCE_SLOTS];
    uint32_t count;
} Nonce_Set;

/* The nonces of the 0x80 each tox sent, and those of the announce requests the last hop of a path sent on. */
static Nonce_Set path_nonces;
static Nonce_Set request_nonces;

/* The toxes of a part are made one after another, and each binds one socket; this is how many there are. */
static uint32_t toxes;
static int tox_socks[TOXES];
static uint32_t socks_bound;
static uint8_t real_keys[TOXES][TOX_PUBLIC_KEY_SIZE];
/* For each tox, the tox whose path the 0x82 it read last was on, or -1. */
static int last_read_path_of[TOXES];

static uint32_t paths_started[TOXES];
static uint32_t announces_read_by_itself[TOXES];
static uint32_t searches_read_by_itself[TOXES];
static uint32_t hops_of_its_own_path[TOXES];
static uint32_t announces_read_by_others[TOXES];
static uint32_t onion_data_read[TOXES];
static uint32_t lan_discovery_read[TOXES];

static uint32_t slot_of(const uint8_t *nonce)
{
    uint32_t value;
    memcpy(&value, nonce, sizeof(value));
    return value & (NONCE_SLOTS - 1);
}

static void nonce_set_init(Nonce_Set *set)
{
    for (uint32_t i = 0; i < NONCE_SLOTS; ++i) {
        set->slots[i].origin = -1;
    }

    set->count = 0;
}

static void nonce_set_put(Nonce_Set *set, const uint8_t *nonce, int origin)
{
    for (uint32_t i = slot_of(nonce);; i = (i + 1) & (NONCE_SLOTS - 1)) {
        Nonce_Slot *slot = &set->slots[i];

        if (slot->origin < 0) {
            ck_assert_msg(set->count < NONCE_SLOTS / 2, "more than %u nonces in a set", NONCE_SLOTS / 2);
            memcpy(slot->nonce, nonce, CRYPTO_NONCE_SIZE);
            slot->origin = origin;
            ++set->count;
            return;
        }

        if (memcmp(slot->nonce, nonce, CRYPTO_NONCE_SIZE) == 0) {
            ck_assert_msg(slot->origin == origin, "a nonce of tox %d came again from tox %d", slot->origin, origin);
            return;
        }
    }
}

static int nonce_set_origin(const Nonce_Set *set, const uint8_t *nonce)
{
    for (uint32_t i = slot_of(nonce); set->slots[i].origin >= 0; i = (i + 1) & (NONCE_SLOTS - 1)) {
        if (memcmp(set->slots[i].nonce, nonce, CRYPTO_NONCE_SIZE) == 0) {
            return set->slots[i].origin;
        }
    }

    return -1;
}

/* A part starts with no socket, no key and nothing counted. */
static void start_part(uint32_t count)
{
    toxes = count;
    socks_bound = 0;
    nonce_set_init(&path_nonces);
    nonce_set_init(&request_nonces);
    memset(real_keys, 0, sizeof(real_keys));

    for (uint32_t i = 0; i < TOXES; ++i) {
        last_read_path_of[i] = -1;
        paths_started[i] = 0;
        announces_read_by_itself[i] = 0;
        searches_read_by_itself[i] = 0;
        hops_of_its_own_path[i] = 0;
        announces_read_by_others[i] = 0;
        onion_data_read[i] = 0;
        lan_discovery_read[i] = 0;
    }
}

static int tox_of_sock(int sock)
{
    for (uint32_t i = 0; i < socks_bound; ++i) {
        if (tox_socks[i] == sock) {
            return (int)i;
        }
    }

    return -1;
}

static bool is_path_hop(uint8_t kind)
{
    return kind == NET_PACKET_ONION_SEND_INITIAL || kind == NET_PACKET_ONION_SEND_1
           || kind == NET_PACKET_ONION_SEND_2;
}

static bool is_announce_request(uint8_t kind)
{
    return kind == NET_PACKET_ANNOUNCE_REQUEST_OLD || kind == NET_PACKET_ANNOUNCE_REQUEST;
}

static Network_Funcs counting_funcs;
static Network counting_network;
static Tox_System counting_system;

static int counting_bind(void *obj, int sock, const Network_Addr *addr)
{
    const Network *ns = system_network();
    const int result = ns->funcs->bind(ns->obj, sock, addr);

    if (result == 0) {
        ck_assert_msg(socks_bound < toxes, "a socket bound after the %u of the toxes", toxes);
        tox_socks[socks_bound] = sock;
        ++socks_bound;
    }

    return result;
}

static void count_announce_request(int reader, const uint8_t *buf, int length)
{
    if (length < 1 + CRYPTO_NONCE_SIZE + TOX_PUBLIC_KEY_SIZE) {
        return;
    }

    const int origin = nonce_set_origin(&request_nonces, buf + 1);
    const uint8_t *key = buf + 1 + CRYPTO_NONCE_SIZE;

    for (uint32_t i = 0; i < toxes; ++i) {
        if (memcmp(key, real_keys[i], TOX_PUBLIC_KEY_SIZE) == 0) {
            ck_assert_msg(origin < 0 || origin == (int)i, "an announce of tox %u came over a path of tox %d", i,
                          origin);

            if ((int)i == reader) {
                ++announces_read_by_itself[reader];
            } else {
                ++announces_read_by_others[i];
            }

            return;
        }
    }

    if (origin == reader) {
        ++searches_read_by_itself[reader];
    }
}

static int counting_recvfrom(void *obj, int sock, uint8_t *buf, size_t len, Network_Addr *addr)
{
    const Network *ns = system_network();
    const int length = ns->funcs->recvfrom(ns->obj, sock, buf, len, addr);
    const int reader = tox_of_sock(sock);

    if (reader < 0 || length <= 0) {
        return length;
    }

    last_read_path_of[reader] = -1;

    if (buf[0] == NET_PACKET_ONION_DATA_RESPONSE) {
        ++onion_data_read[reader];
    } else if (buf[0] == NET_PACKET_LAN_DISCOVERY) {
        ++lan_discovery_read[reader];
    }

    if (length <= 1 + CRYPTO_NONCE_SIZE) {
        return length;
    }

    if (is_path_hop(buf[0])) {
        const int origin = nonce_set_origin(&path_nonces, buf + 1);

        if (origin == reader) {
            ++hops_of_its_own_path[reader];
        }

        if (buf[0] == NET_PACKET_ONION_SEND_2) {
            last_read_path_of[reader] = origin;
        }
    } else if (is_announce_request(buf[0])) {
        count_announce_request(reader, buf, length);
    }

    return length;
}

static int counting_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const int sender = tox_of_sock(sock);

    if (sender >= 0 && len > 1 + CRYPTO_NONCE_SIZE) {
        if (buf[0] == NET_PACKET_ONION_SEND_INITIAL) {
            nonce_set_put(&path_nonces, buf + 1, sender);
            ++paths_started[sender];
        } else if (is_announce_request(buf[0]) && last_read_path_of[sender] >= 0) {
            nonce_set_put(&request_nonces, buf + 1, last_read_path_of[sender]);
            last_read_path_of[sender] = -1;
        }
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static void print_counts(const char *part)
{
    for (uint32_t i = 0; i < toxes; ++i) {
        printf("%s, tox %u: %u paths started, %u announces read by other toxes, %u announces read by itself, %u "
               "searches for a friend read by itself, %u hops of its own paths, %u onion data packets read\n", part,
               i, paths_started[i], announces_read_by_others[i], announces_read_by_itself[i],
               searches_read_by_itself[i], hops_of_its_own_path[i], onion_data_read[i]);
    }
}

static void assert_no_own_announce_or_hop(const char *part)
{
    for (uint32_t i = 0; i < toxes; ++i) {
        ck_assert_msg(announces_read_by_itself[i] == 0, "%s: tox %u read %u announces of its own", part, i,
                      announces_read_by_itself[i]);
        ck_assert_msg(hops_of_its_own_path[i] == 0, "%s: tox %u was a hop of a path of its own %u times", part, i,
                      hops_of_its_own_path[i]);
    }
}

static void init_autotox(AutoTox *autotox, uint32_t n)
{
    ck_assert_msg(n < TOXES && socks_bound == n + 1, "tox %u bound %u sockets with those before it", n, socks_bound);
    tox_self_get_public_key(autotox->tox, real_keys[n]);
}

static void five_toxes(AutoTox *autotoxes)
{
    for (uint32_t i = 0; i < SECONDS(60); ++i) {
        iterate_all_wait(autotoxes, TOXES, ITERATION_INTERVAL);
    }

    print_counts("five toxes");
    assert_no_own_announce_or_hop("five toxes");

    for (uint32_t i = 0; i < TOXES; ++i) {
        ck_assert_msg(announces_read_by_others[i] >= MIN_ANNOUNCES_READ,
                      "five toxes: other toxes read %u announces of tox %u, fewer than %u",
                      announces_read_by_others[i], i, MIN_ANNOUNCES_READ);
        ck_assert_msg(tox_self_get_connection_status(autotoxes[i].tox) == TOX_CONNECTION_UDP,
                      "five toxes: tox %u is not online over UDP", i);
    }
}

static bool friend_online(const AutoTox *autotox)
{
    Tox_Err_Friend_Query err;
    const Tox_Connection status = tox_friend_get_connection_status(autotox->tox, 0, &err);
    ck_assert(err == TOX_ERR_FRIEND_QUERY_OK);
    return status != TOX_CONNECTION_NONE;
}

static void two_toxes(struct Tox_Options *options)
{
    start_part(PAIR);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_tcp_port(options, 0);

    AutoTox pair[PAIR];
    memset(pair, 0, sizeof(pair));

    for (uint32_t i = 0; i < PAIR; ++i) {
        pair[i].index = i;
        Tox_Err_New err;
        pair[i].tox = tox_new_log(options, &err, &pair[i].index);
        ck_assert_msg(pair[i].tox != nullptr, "two toxes: failed to make tox %u (error %d)", i, err);
        ck_assert_msg(socks_bound == i + 1, "two toxes: tox %u bound %u sockets with those before it", i,
                      socks_bound);
        ck_assert(!tox_options_get_local_discovery_enabled(options));
        tox_self_get_public_key(pair[i].tox, real_keys[i]);
        set_mono_time_callback(&pair[i]);
        pair[i].alive = true;
    }

    for (uint32_t i = 0; i < PAIR; ++i) {
        Tox_Err_Friend_Add err;
        tox_friend_add_norequest(pair[i].tox, real_keys[PAIR - 1 - i], &err);
        ck_assert(err == TOX_ERR_FRIEND_ADD_OK);
    }

    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(pair[0].tox, dht_key);
    Tox_Err_Bootstrap err;
    tox_bootstrap(pair[1].tox, "localhost", tox_self_get_udp_port(pair[0].tox, nullptr), dht_key, &err);
    ck_assert(err == TOX_ERR_BOOTSTRAP_OK);

    /* The onion data both had read when the first of them saw its friend online, or -1 while none has. */
    int64_t onion_data_before = -1;
    uint32_t iterations = 0;

    while (iterations < SECONDS(PAIR_SECONDS) && !(friend_online(&pair[0]) && friend_online(&pair[1]))) {
        iterate_all_wait(pair, PAIR, ITERATION_INTERVAL);
        ++iterations;

        if (onion_data_before < 0 && (friend_online(&pair[0]) || friend_online(&pair[1]))) {
            onion_data_before = (int64_t)onion_data_read[0] + onion_data_read[1];
        }
    }

    print_counts("two toxes");
    printf("two toxes: online as friends after %u ms of tox time; local discovery packets read: %u, %u\n",
           iterations * ITERATION_INTERVAL, lan_discovery_read[0], lan_discovery_read[1]);

    ck_assert_msg(friend_online(&pair[0]) && friend_online(&pair[1]),
                  "two toxes alone, without local discovery, did not come online as friends in %u s", PAIR_SECONDS);
    ck_assert_msg(onion_data_before > 0, "two toxes came online as friends before either read data over the onion");
    ck_assert_msg(lan_discovery_read[0] == 0 && lan_discovery_read[1] == 0,
                  "two toxes read a packet of local discovery");
    assert_no_own_announce_or_hop("two toxes");

    for (uint32_t i = 0; i < PAIR; ++i) {
        tox_kill(pair[i].tox);
    }
}

static void relay_alone(void)
{
    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);

    AutoTox pair[PAIR];
    memset(pair, 0, sizeof(pair));
    uint16_t relay_port = 0;

    for (uint16_t port = FIRST_RELAY_PORT; port < FIRST_RELAY_PORT + RELAY_PORTS && pair[0].tox == nullptr; ++port) {
        tox_options_set_tcp_port(options, port);
        Tox_Err_New err;
        pair[0].tox = tox_new_log(options, &err, &pair[0].index);
        ck_assert_msg(pair[0].tox != nullptr || err == TOX_ERR_NEW_PORT_ALLOC,
                      "relay alone: failed to make the relay (error %d)", err);
        relay_port = port;
    }

    ck_assert_msg(pair[0].tox != nullptr, "relay alone: no free TCP port in %u..%u", FIRST_RELAY_PORT,
                  FIRST_RELAY_PORT + RELAY_PORTS - 1);
    tox_options_set_tcp_port(options, 0);
    tox_options_set_udp_enabled(options, false);
    pair[1].index = 1;
    Tox_Err_New err_new;
    pair[1].tox = tox_new_log(options, &err_new, &pair[1].index);
    ck_assert_msg(pair[1].tox != nullptr, "relay alone: failed to make the friend over TCP (error %d)", err_new);
    tox_options_free(options);

    uint8_t keys[PAIR][TOX_PUBLIC_KEY_SIZE];

    for (uint32_t i = 0; i < PAIR; ++i) {
        set_mono_time_callback(&pair[i]);
        pair[i].alive = true;
        tox_self_get_public_key(pair[i].tox, keys[i]);
    }

    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(pair[0].tox, dht_key);
    const uint16_t udp_port = tox_self_get_udp_port(pair[0].tox, nullptr);

    /* As tox_many_tcp: each adds the other as a friend, takes the relay as its TCP relay and bootstraps off it. */
    for (uint32_t i = 0; i < PAIR; ++i) {
        Tox_Err_Friend_Add err_add;
        tox_friend_add_norequest(pair[i].tox, keys[PAIR - 1 - i], &err_add);
        ck_assert(err_add == TOX_ERR_FRIEND_ADD_OK);
        Tox_Err_Bootstrap err_relay;
        tox_add_tcp_relay(pair[i].tox, "127.0.0.1", relay_port, dht_key, &err_relay);
        ck_assert(err_relay == TOX_ERR_BOOTSTRAP_OK);
        Tox_Err_Bootstrap err_bootstrap;
        tox_bootstrap(pair[i].tox, "127.0.0.1", udp_port, dht_key, &err_bootstrap);
        ck_assert(err_bootstrap == TOX_ERR_BOOTSTRAP_OK);
    }

    uint32_t iterations = 0;

    while (iterations < SECONDS(PAIR_SECONDS) && !(friend_online(&pair[0]) && friend_online(&pair[1])
            && tox_self_get_connection_status(pair[0].tox) != TOX_CONNECTION_NONE)) {
        iterate_all_wait(pair, PAIR, ITERATION_INTERVAL);
        ++iterations;
    }

    printf("relay alone: the relay (TCP port %u) and its friend over TCP online as friends after %u ms of tox "
           "time\n", relay_port, iterations * ITERATION_INTERVAL);
    ck_assert_msg(tox_self_get_connection_status(pair[0].tox) != TOX_CONNECTION_NONE,
                  "relay alone: the relay, whose only node is itself, did not go online in %u s", PAIR_SECONDS);
    ck_assert_msg(friend_online(&pair[0]) && friend_online(&pair[1]),
                  "relay alone: the relay and its friend over TCP did not come online as friends in %u s",
                  PAIR_SECONDS);

    for (uint32_t i = 0; i < PAIR; ++i) {
        tox_kill(pair[i].tox);
    }
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;
    autotest_opts.init_autotox = init_autotox;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    counting_funcs = *system_ns->funcs;
    counting_funcs.bind = counting_bind;
    counting_funcs.recvfrom = counting_recvfrom;
    counting_funcs.sendto = counting_sendto;
    counting_network.funcs = &counting_funcs;
    counting_network.obj = nullptr;
    counting_system = tox_default_system();
    counting_system.ns = &counting_network;
    tox_options_set_operating_system(options, &counting_system);

    start_part(TOXES);
    run_auto_test(options, TOXES, five_toxes, 0, &autotest_opts);

    two_toxes(options);

    tox_options_free(options);

    relay_alone();

    return 0;
}
