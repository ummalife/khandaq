/* KHANDAQ (wave 2, C2; docs/NETWORK.md rules 15 to 20): relays that stall.
 *
 * A relay that completed its handshake and then froze is pinged every TCP_PING_FREQUENCY and dropped
 * TCP_PING_TIMEOUT after a ping that got no pong; toxcore then reconnects it to the same address, where the handshake
 * passes again, and hands its onion slot back. Such relays can hold the 3 onion slots for good, while
 * kill_nonused_tcp() closes every new relay as soon as it connects. toxcore now counts the stalls of each relay, and
 * khandaq_drop_stalled_tcp_relays() (tox_khandaq_drop_stalled_tcp_relays()) drops a relay that stalled twice within
 * 600 s and carries no friend: its onion slot goes to a relay that never stalled, and its next add is a new attempt.
 *
 * Four TCP relays on loopback, A B C D, and the TCP_Connections of a node with onion status on, run on a fake clock.
 * A relay freezes while the test does not run its server. A friend (a second TCP_Connections) meets the node on D,
 * so kill_nonused_tcp() keeps D connected although A, B and C hold the onion slots.
 *   (d) for 30 minutes of the clock every relay answers: none counts a stall;
 *   (a) A freezes: within 41 s it has 1 stall, and when it answers again it connects again; a stall more than 600 s
 *       after that one starts the count again;
 *   (b) A stalls again within 600 s: the drop returns 1 and A's key, A is gone, its onion slot is free;
 *   (c) D, connected and not onion before the drop, holds that slot after it;
 *   (g) after the drop, add_tcp_relay_global() of A's key on another port returns 0 (before it, -1);
 *   (h) after the call, a frozen relay is disconnected within 11 s, not 40 s, also with a call every 2 s;
 *   (e) after a forget, a stall within 60 s does not count, and one after does;
 *   (f) D, which stalled twice, is not dropped while the friend is online through it, and is once it is not;
 *   and a drop of two relays with room for one key returns 2 and writes one key.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/TCP_client.h"
#include "../toxcore/TCP_connection.h"
#include "../toxcore/TCP_server.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
#include "../toxcore/logger.h"
#include "../toxcore/mono_time.h"
#include "../toxcore/network.h"
#include "check_compat.h"

#ifndef USE_IPV6
#define USE_IPV6 1
#endif

#define NUM_RELAYS 4
#define RELAY_A 0
#define RELAY_B 1
#define RELAY_C 2
#define RELAY_D 3

#define FIRST_PORT 33900
#define PORT_RANGE 200

/* A freeze is found within a ping period and its timeout, plus a second for the iteration. */
#define STALL_WITHIN (TCP_PING_FREQUENCY + TCP_PING_TIMEOUT + 1)
/* A ping sent at the next iteration after the call times out TCP_PING_TIMEOUT after it. */
#define PING_SOON_STALL_WITHIN (TCP_PING_TIMEOUT + 1)

typedef struct Relay {
    const char *name;
    TCP_Server *server;
    uint16_t ports[2];
    bool running;
} Relay;

typedef struct Net {
    Logger *logger;
    const Random *rng;
    const Network *ns;
    uint64_t clock_ms;
    Mono_Time *mono_time;
    Relay relays[NUM_RELAYS];
    TCP_Connections *node;
    TCP_Connections *peer;
    int friend_number;  // the node's connection to the peer
    int node_number;    // the peer's connection to the node
} Net;

static uint64_t fake_clock(void *user_data)
{
    return *(const uint64_t *)user_data;
}

static uint64_t now(const Net *net)
{
    return mono_time_get(net->mono_time);
}

static IP_Port relay_address(const Net *net, int r, int port)
{
    IP_Port ip_port = {{{0}}};
#if USE_IPV6
    ip_port.ip.family = net_family_ipv6();
    ip_port.ip.ip.v6 = get_ip6_loopback();
#else
    ip_port.ip.family = net_family_ipv4();
    ip_port.ip.ip.v4 = get_ip4_loopback();
#endif
    ip_port.port = net_htons(net->relays[r].ports[port]);
    return ip_port;
}

static const uint8_t *relay_key(const Net *net, int r)
{
    return tcp_server_public_key(net->relays[r].server);
}

/* The node's TCP_con of relay `r`, or nullptr when the node holds none. */
static TCP_con *node_con(const Net *net, int r)
{
    for (uint32_t i = 0; i < tcp_connections_count(net->node); ++i) {
        TCP_con *tcp_con = get_tcp_connection(net->node, i);

        if (tcp_con == nullptr) {
            continue;
        }

        const uint8_t *key = tcp_con->status == TCP_CONN_SLEEPING ? tcp_con->relay_pk
                             : tcp_con_public_key(tcp_con->connection);

        if (pk_equal(key, relay_key(net, r))) {
            return tcp_con;
        }
    }

    return nullptr;
}

static bool connected(const Net *net, int r)
{
    const TCP_con *tcp_con = node_con(net, r);
    return tcp_con != nullptr && tcp_con->status == TCP_CONN_CONNECTED;
}

static bool onion(const Net *net, int r)
{
    const TCP_con *tcp_con = node_con(net, r);
    return tcp_con != nullptr && tcp_con->onion;
}

static uint16_t stalls(const Net *net, int r)
{
    const TCP_con *tcp_con = node_con(net, r);
    ck_assert_msg(tcp_con != nullptr, "the node holds no relay %s", net->relays[r].name);
    return tcp_con->khandaq_stalls;
}

static uint32_t onion_relays(const Net *net)
{
    uint32_t count = 0;

    for (int r = 0; r < NUM_RELAYS; ++r) {
        count += onion(net, r) ? 1 : 0;
    }

    return count;
}

static bool friend_online_on_d(const Net *net)
{
    return tcp_connection_to_online_tcp_relays(net->node, net->friend_number) == 1;
}

/* One second of the clock: the relays that are not frozen, then the node and the peer. */
static void step(Net *net)
{
    net->clock_ms += 1000;
    mono_time_update(net->mono_time);

    for (int r = 0; r < NUM_RELAYS; ++r) {
        if (net->relays[r].running) {
            do_TCP_server(net->relays[r].server, net->mono_time);
        }
    }

    do_tcp_connections(net->logger, net->node, nullptr);

    if (net->peer != nullptr) {
        do_tcp_connections(net->logger, net->peer, nullptr);
    }

    c_sleep(1);
}

static void steps(Net *net, uint32_t seconds)
{
    for (uint32_t i = 0; i < seconds; ++i) {
        step(net);
    }
}

/* Seconds until relay `r` is connected on the node, at most `limit`; 0 if it never is. */
static uint32_t until_connected(Net *net, int r, uint32_t limit)
{
    for (uint32_t s = 1; s <= limit; ++s) {
        step(net);

        if (connected(net, r)) {
            return s;
        }
    }

    return 0;
}

/* Seconds until relay `r`, connected now, is not (it stalled and toxcore reconnects it), at most `limit`; 0 if it
 * stays connected. */
static uint32_t until_stalled(Net *net, int r, uint32_t limit)
{
    ck_assert_msg(connected(net, r), "relay %s is not connected before it freezes", net->relays[r].name);

    for (uint32_t s = 1; s <= limit; ++s) {
        step(net);

        if (!connected(net, r)) {
            return s;
        }
    }

    return 0;
}

static void start_relay(Net *net, int r, const char *name, uint16_t num_ports, uint16_t *next_port)
{
    uint8_t public_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t secret_key[CRYPTO_SECRET_KEY_SIZE];
    crypto_new_keypair(net->rng, public_key, secret_key);

    Relay *relay = &net->relays[r];
    relay->name = name;

    for (uint16_t p = *next_port; p + num_ports <= FIRST_PORT + PORT_RANGE && relay->server == nullptr;
            p += num_ports) {
        relay->ports[0] = p;
        relay->ports[1] = p + 1;
        relay->server = new_TCP_server(net->logger, net->rng, net->ns, USE_IPV6, num_ports, relay->ports, secret_key,
                                       nullptr, nullptr);

        if (relay->server != nullptr && tcp_server_listen_count(relay->server) != num_ports) {
            kill_TCP_server(relay->server);
            relay->server = nullptr;
        }

        *next_port = p + num_ports;
    }

    ck_assert_msg(relay->server != nullptr, "no free TCP port for relay %s in %u..%u", name, FIRST_PORT,
                  FIRST_PORT + PORT_RANGE - 1);
    ck_assert(pk_equal(tcp_server_public_key(relay->server), public_key));
    relay->running = true;
    printf("relay %s listens on TCP port %u%s\n", name, relay->ports[0], num_ports > 1 ? " and the next" : "");
}

static TCP_Connections *new_node(const Net *net)
{
    uint8_t public_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t secret_key[CRYPTO_SECRET_KEY_SIZE];
    crypto_new_keypair(net->rng, public_key, secret_key);

    TCP_Proxy_Info proxy_info = {{{{0}}}};
    proxy_info.proxy_type = TCP_PROXY_NONE;

    TCP_Connections *tcp_c = new_tcp_connections(net->logger, net->rng, net->ns, net->mono_time, secret_key,
                                                 &proxy_info);
    ck_assert(tcp_c != nullptr);
    return tcp_c;
}

static void set_up(Net *net)
{
    net->logger = logger_new();
    ck_assert(net->logger != nullptr);
    net->rng = system_random();
    ck_assert(net->rng != nullptr);
    net->ns = system_network();
    ck_assert(net->ns != nullptr);
    net->mono_time = mono_time_new(nullptr, nullptr);
    ck_assert(net->mono_time != nullptr);
    net->clock_ms = current_time_monotonic(net->mono_time);
    mono_time_set_current_time_callback(net->mono_time, fake_clock, &net->clock_ms);
    mono_time_update(net->mono_time);

    uint16_t next_port = FIRST_PORT;
    start_relay(net, RELAY_A, "A", 2, &next_port);
    start_relay(net, RELAY_B, "B", 1, &next_port);
    start_relay(net, RELAY_C, "C", 1, &next_port);
    start_relay(net, RELAY_D, "D", 1, &next_port);

    net->node = new_node(net);
    ck_assert(set_tcp_onion_status(net->node, true) == 0);

    for (int r = RELAY_A; r <= RELAY_C; ++r) {
        const IP_Port ip_port = relay_address(net, r, 0);
        ck_assert(add_tcp_relay_global(net->node, &ip_port, relay_key(net, r)) == 0);
    }

    for (uint32_t s = 0; s < 20 && !(connected(net, RELAY_A) && connected(net, RELAY_B) && connected(net, RELAY_C));
            ++s) {
        step(net);
    }

    for (int r = RELAY_A; r <= RELAY_C; ++r) {
        ck_assert_msg(connected(net, r) && onion(net, r), "relay %s: connected %d, onion %d", net->relays[r].name,
                      connected(net, r), onion(net, r));
    }

    // The peer, a friend of the node, meets it on D.
    net->peer = new_node(net);
    net->friend_number = new_tcp_connection_to(net->node, tcp_connections_public_key(net->peer), 1);
    net->node_number = new_tcp_connection_to(net->peer, tcp_connections_public_key(net->node), 2);
    ck_assert(net->friend_number >= 0 && net->node_number >= 0);
    const IP_Port d = relay_address(net, RELAY_D, 0);
    ck_assert(add_tcp_relay_connection(net->node, net->friend_number, &d, relay_key(net, RELAY_D)) == 0);
    ck_assert(add_tcp_relay_connection(net->peer, net->node_number, &d, relay_key(net, RELAY_D)) == 0);

    for (uint32_t s = 0; s < 20 && !friend_online_on_d(net); ++s) {
        step(net);
    }

    ck_assert_msg(friend_online_on_d(net), "the friend is not online through D");
    ck_assert_msg(connected(net, RELAY_D) && !onion(net, RELAY_D) && onion_relays(net) == 3,
                  "D: connected %d, onion %d; %u onion relays", connected(net, RELAY_D), onion(net, RELAY_D),
                  onion_relays(net));
    printf("A, B and C hold the onion slots; D, not onion, carries the friend\n");
}

static void tear_down(Net *net)
{
    kill_tcp_connections(net->peer);
    kill_tcp_connections(net->node);

    for (int r = 0; r < NUM_RELAYS; ++r) {
        kill_TCP_server(net->relays[r].server);
    }

    mono_time_free(net->mono_time);
    logger_kill(net->logger);
}

/* (d) */
static void test_answering_relays(Net *net)
{
    steps(net, 30 * 60);

    for (int r = 0; r < NUM_RELAYS; ++r) {
        ck_assert_msg(connected(net, r), "(d) relay %s is not connected after 30 minutes", net->relays[r].name);
        ck_assert_msg(stalls(net, r) == 0, "(d) relay %s counted %u stall(s) in 30 minutes of answering",
                      net->relays[r].name, stalls(net, r));
    }

    ck_assert(friend_online_on_d(net));
    printf("(d) 30 minutes: every relay answered every ping and counted no stall\n");
}

/* (a), then the window. */
static void test_frozen_relay(Net *net)
{
    net->relays[RELAY_A].running = false;
    const uint32_t found = until_stalled(net, RELAY_A, STALL_WITHIN + 10);
    ck_assert_msg(found != 0 && found <= STALL_WITHIN, "(a) frozen A was found after %u s (0: never), not within "
                  "%u s", found, STALL_WITHIN);
    ck_assert_msg(stalls(net, RELAY_A) == 1, "(a) A counted %u stall(s), not 1", stalls(net, RELAY_A));
    const uint64_t first_stall = node_con(net, RELAY_A)->khandaq_first_stall;
    ck_assert(first_stall == now(net));

    net->relays[RELAY_A].running = true;
    const uint32_t back = until_connected(net, RELAY_A, TCP_CONNECTION_TIMEOUT);
    ck_assert_msg(back != 0, "(a) A did not connect again within %u s of answering", TCP_CONNECTION_TIMEOUT);
    ck_assert_msg(stalls(net, RELAY_A) == 1, "(a) A lost its stall in toxcore's reconnect");
    ck_assert_msg(onion(net, RELAY_A) && !onion(net, RELAY_D), "(a) A did not take its onion slot back");
    printf("(a) A frozen: found after %u s, 1 stall; it answers again and connects again after %u s\n", found, back);

    // A stall more than KHANDAQ_TCP_STALL_WINDOW s after the first one starts the count again.
    while (now(net) <= first_stall + KHANDAQ_TCP_STALL_WINDOW) {
        step(net);
    }

    net->relays[RELAY_A].running = false;
    ck_assert(until_stalled(net, RELAY_A, STALL_WITHIN) != 0);
    const TCP_con *a = node_con(net, RELAY_A);
    ck_assert_msg(a->khandaq_stalls == 1 && a->khandaq_first_stall == now(net),
                  "(a) a stall %u s after the first counted %u stall(s), not 1 from a new start",
                  (unsigned int)(now(net) - first_stall), a->khandaq_stalls);
    printf("(a) A stalled again %u s after its first stall: the count starts again at 1\n",
           (unsigned int)(now(net) - first_stall));
    net->relays[RELAY_A].running = true;
    ck_assert(until_connected(net, RELAY_A, TCP_CONNECTION_TIMEOUT) != 0);
}

/* (b), (c), (g) */
static void test_drop(Net *net)
{
    // Well inside the window, and long after the quiet of a forget would have ended.
    steps(net, KHANDAQ_TCP_STALL_WINDOW / 2);

    net->relays[RELAY_A].running = false;
    ck_assert(until_stalled(net, RELAY_A, STALL_WITHIN) != 0);
    const uint32_t span = (uint32_t)(now(net) - node_con(net, RELAY_A)->khandaq_first_stall);
    ck_assert_msg(stalls(net, RELAY_A) == KHANDAQ_TCP_STALLS_TO_DROP, "(b) A counted %u stall(s) in %u s, not %u",
                  stalls(net, RELAY_A), span, KHANDAQ_TCP_STALLS_TO_DROP);

    // toxcore reconnects A (to a relay that does not answer now) and does not let another add of its key through.
    const IP_Port other_port = relay_address(net, RELAY_A, 1);
    ck_assert_msg(add_tcp_relay_global(net->node, &other_port, relay_key(net, RELAY_A)) == -1,
                  "toxcore let an add of a relay key it holds through");
    ck_assert_msg(!onion(net, RELAY_A) && onion_relays(net) == 2, "(b) A kept its onion slot over the reconnect");
    ck_assert_msg(connected(net, RELAY_D) && !onion(net, RELAY_D), "(c) D is not connected and not onion before "
                  "the drop");

    uint8_t keys[2 * CRYPTO_PUBLIC_KEY_SIZE];
    memset(keys, 0x5a, sizeof(keys));
    const uint32_t dropped = khandaq_drop_stalled_tcp_relays(net->node, keys, 2);
    ck_assert_msg(dropped == 1, "(b) the drop dropped %u relay(s), not 1", dropped);
    ck_assert_msg(pk_equal(keys, relay_key(net, RELAY_A)), "(b) the drop did not return A's key");

    for (size_t i = CRYPTO_PUBLIC_KEY_SIZE; i < sizeof(keys); ++i) {
        ck_assert_msg(keys[i] == 0x5a, "(b) the drop wrote past the keys of the relays it dropped");
    }

    ck_assert_msg(node_con(net, RELAY_A) == nullptr && !tcp_relay_is_valid(net->node, relay_key(net, RELAY_A)),
                  "(b) A is still there after the drop");
    ck_assert_msg(onion(net, RELAY_D) && onion(net, RELAY_B) && onion(net, RELAY_C) && onion_relays(net) == 3,
                  "(c) D does not hold the onion slot A had (D onion %d, %u onion relays)", onion(net, RELAY_D),
                  onion_relays(net));
    printf("(b) A stalled twice in %u s: the drop returned 1 and A's key, A is gone and its slot was free\n", span);
    printf("(c) D, connected and not onion before the drop, holds A's onion slot after it\n");

    ck_assert_msg(add_tcp_relay_global(net->node, &other_port, relay_key(net, RELAY_A)) == 0,
                  "(g) after the drop, an add of A on its other port was dropped");
    const TCP_con *a = node_con(net, RELAY_A);
    ck_assert(a != nullptr && a->khandaq_stalls == 0);
    ck_assert(net_ntohs(tcp_con_ip_port(a->connection).port) == net->relays[RELAY_A].ports[1]);
    printf("(g) after the drop, add_tcp_relay_global() of A's key on its other port returned 0\n");

    // A answers again: it connects without an onion slot or a friend, beside 3 relays, and kill_nonused_tcp() closes
    // it, as toxcore does with every such relay.
    net->relays[RELAY_A].running = true;

    for (uint32_t s = 0; s < 2 * TCP_CONNECTION_TIMEOUT && node_con(net, RELAY_A) != nullptr; ++s) {
        step(net);
    }

    ck_assert(node_con(net, RELAY_A) == nullptr);
    ck_assert(connected(net, RELAY_B) && connected(net, RELAY_C) && connected(net, RELAY_D) && friend_online_on_d(net));
}

/* (h) */
static void test_ping_soon(Net *net)
{
    // B answers the ping of this call, so its next one would be TCP_PING_FREQUENCY away.
    ck_assert(khandaq_drop_stalled_tcp_relays(net->node, nullptr, 0) == 0);
    steps(net, 3);
    ck_assert(connected(net, RELAY_B) && stalls(net, RELAY_B) == 0);

    net->relays[RELAY_B].running = false;
    ck_assert(khandaq_drop_stalled_tcp_relays(net->node, nullptr, 0) == 0);
    uint32_t found = 0;

    for (uint32_t s = 1; s <= STALL_WITHIN && found == 0; ++s) {
        step(net);

        if (!connected(net, RELAY_B)) {
            found = s;
        } else if (s % 2 == 0) {
            // A pass every 2 s: the ping that is out keeps its timeout.
            ck_assert(khandaq_drop_stalled_tcp_relays(net->node, nullptr, 0) == 0);
        }
    }

    ck_assert_msg(found != 0 && found <= PING_SOON_STALL_WITHIN, "(h) B, frozen at the call, was found after %u s "
                  "(0: not within %u s), not within %u s", found, STALL_WITHIN, PING_SOON_STALL_WITHIN);
    ck_assert(stalls(net, RELAY_B) == 1);
    printf("(h) B froze after its last pong: after the call it was found within %u s, with a call every 2 s\n",
           found);

    net->relays[RELAY_B].running = true;
    ck_assert(until_connected(net, RELAY_B, TCP_CONNECTION_TIMEOUT) != 0);
}

/* (e) */
static void test_forget(Net *net)
{
    ck_assert(stalls(net, RELAY_B) == 1);
    khandaq_forget_tcp_relay_stalls(net->node);
    const uint64_t forgot = now(net);

    for (int r = RELAY_B; r <= RELAY_D; ++r) {
        ck_assert_msg(stalls(net, r) == 0, "(e) relay %s kept %u stall(s) over the forget", net->relays[r].name,
                      stalls(net, r));
    }

    net->relays[RELAY_B].running = false;
    const uint32_t found = until_stalled(net, RELAY_B, STALL_WITHIN);
    ck_assert_msg(found != 0 && found < KHANDAQ_TCP_STALL_QUIET, "(e) B was found after %u s", found);
    ck_assert_msg(stalls(net, RELAY_B) == 0, "(e) a stall %u s after the forget counted", found);
    net->relays[RELAY_B].running = true;
    ck_assert(until_connected(net, RELAY_B, TCP_CONNECTION_TIMEOUT) != 0);

    while (now(net) < forgot + KHANDAQ_TCP_STALL_QUIET) {
        step(net);
    }

    net->relays[RELAY_B].running = false;
    ck_assert(until_stalled(net, RELAY_B, STALL_WITHIN) != 0);
    ck_assert_msg(stalls(net, RELAY_B) == 1, "(e) a stall %u s after the forget did not count",
                  (unsigned int)(now(net) - forgot));
    printf("(e) after a forget, B's stall after %u s did not count, and the one after %u s did\n", found,
           (unsigned int)(now(net) - forgot));
    net->relays[RELAY_B].running = true;
    ck_assert(until_connected(net, RELAY_B, TCP_CONNECTION_TIMEOUT) != 0);
}

/* D freezes until it stalls; then it answers, and the node and the peer meet on it again. */
static void stall_d_with_friend(Net *net)
{
    net->relays[RELAY_D].running = false;
    ck_assert(until_stalled(net, RELAY_D, STALL_WITHIN) != 0);
    net->relays[RELAY_D].running = true;

    for (uint32_t s = 0; s < 3 * TCP_CONNECTION_TIMEOUT && !(connected(net, RELAY_D) && friend_online_on_d(net));
            ++s) {
        step(net);
    }

    ck_assert_msg(connected(net, RELAY_D) && friend_online_on_d(net), "(f) the friend did not come back on D");
}

/* (f) */
static void test_friend_online(Net *net)
{
    ck_assert(stalls(net, RELAY_D) == 0 && friend_online_on_d(net));
    stall_d_with_friend(net);
    stall_d_with_friend(net);
    ck_assert(stalls(net, RELAY_D) == KHANDAQ_TCP_STALLS_TO_DROP);

    for (uint32_t s = 0; s < 5; ++s) {
        ck_assert_msg(khandaq_drop_stalled_tcp_relays(net->node, nullptr, 0) == 0,
                      "(f) D was dropped while the friend is online through it");
        step(net);
    }

    ck_assert(node_con(net, RELAY_D) != nullptr && friend_online_on_d(net));

    // The friend goes: D carries no friend now.
    ck_assert(kill_tcp_connection_to(net->peer, net->node_number) == 0);

    for (uint32_t s = 0; s < 5 && friend_online_on_d(net); ++s) {
        step(net);
    }

    ck_assert_msg(!friend_online_on_d(net), "(f) the friend is still online through D");
    ck_assert(node_con(net, RELAY_D) != nullptr);
    ck_assert_msg(khandaq_drop_stalled_tcp_relays(net->node, nullptr, 0) == 1,
                  "(f) D, which stalled twice, was not dropped once no friend is online through it");
    ck_assert(node_con(net, RELAY_D) == nullptr);
    printf("(f) D stalled twice: not dropped while the friend was online through it, dropped once it was not\n");
}

/* More relays to drop than room for their keys. */
static void test_max_keys(Net *net)
{
    for (uint32_t round = 0; round < 2; ++round) {
        net->relays[RELAY_B].running = false;
        net->relays[RELAY_C].running = false;

        for (uint32_t s = 0; s < STALL_WITHIN && (connected(net, RELAY_B) || connected(net, RELAY_C)); ++s) {
            step(net);
        }

        ck_assert(!connected(net, RELAY_B) && !connected(net, RELAY_C));

        if (round == 0) {
            net->relays[RELAY_B].running = true;
            net->relays[RELAY_C].running = true;

            for (uint32_t s = 0; s < TCP_CONNECTION_TIMEOUT && !(connected(net, RELAY_B) && connected(net, RELAY_C));
                    ++s) {
                step(net);
            }

            ck_assert(connected(net, RELAY_B) && connected(net, RELAY_C));
        }
    }

    ck_assert(stalls(net, RELAY_B) >= KHANDAQ_TCP_STALLS_TO_DROP && stalls(net, RELAY_C) >= KHANDAQ_TCP_STALLS_TO_DROP);

    uint8_t keys[2 * CRYPTO_PUBLIC_KEY_SIZE];
    memset(keys, 0x5a, sizeof(keys));
    const uint32_t dropped = khandaq_drop_stalled_tcp_relays(net->node, keys, 1);
    ck_assert_msg(dropped == 2, "the drop of B and C returned %u", dropped);
    ck_assert(pk_equal(keys, relay_key(net, RELAY_B)) || pk_equal(keys, relay_key(net, RELAY_C)));

    for (size_t i = CRYPTO_PUBLIC_KEY_SIZE; i < sizeof(keys); ++i) {
        ck_assert_msg(keys[i] == 0x5a, "the drop wrote more keys than it had room for");
    }

    ck_assert(node_con(net, RELAY_B) == nullptr && node_con(net, RELAY_C) == nullptr);
    printf("B and C stalled twice: the drop with room for one key returned 2 and wrote one\n");
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Net net = {nullptr};
    set_up(&net);
    test_answering_relays(&net);
    test_frozen_relay(&net);
    test_drop(&net);
    test_ping_soon(&net);
    test_forget(&net);
    test_friend_online(&net);
    test_max_keys(&net);
    tear_down(&net);

    printf("Test passed!\n");
    return 0;
}
