/* KHANDAQ (DHT key switch): a node of the DHT's lists whose address comes again under a new key.
 *
 * A DHT of its own, without UDP and without a tox around it, on a model clock, given its nodes through addto_lists as
 * a running one is given them by the packets that come to it. A node of the LAN is in its lists; then a packet with a
 * new key comes from its address, as from a node of the LAN that started again on the same port, since a DHT takes a
 * new key at each start. client_or_ip_port_in_list gives the entry of that address the new key, in each list.
 *   switch4: the node had an IPv4 address of the LAN and an IPv6 address that is not of the LAN, and the new key comes
 *            from the IPv4 one. Each entry of the old key now holds the new key, at that IPv4 address with the time of
 *            its packet, and no IPv6 address; no list holds the old key. A packet of the new key 60 s later gives the
 *            entries that time. Before, each entry of the new key let go the address it was found by and kept the
 *            other one, and no packet from the LAN gave it the address again: update_client puts no address of the
 *            LAN in place of one that is not, and an empty one is not.
 *   switch6: the same with an IPv6 address of the LAN and an IPv4 address that is not, the new key from the IPv6 one.
 *   ping:    after the switch, a request of the new key from that address queues no ping, as for any node the close
 *            list holds at its address; a node no list holds, its key in the bucket of the new key's, is queued from
 *            another address of the LAN. Before, each request of the new key queued a ping, and ping_iterate sent one
 *            every 2 s for as long as the requests came.
 * Run it with toxcore and the test built with -fsanitize=address. A case named on the command line runs alone.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../toxcore/DHT.h"
#include "../toxcore/LAN_discovery.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
#include "../toxcore/logger.h"
#include "../toxcore/mono_time.h"
#include "../toxcore/network.h"
#include "../toxcore/ping.h"
#include "check_compat.h"

/* How long after the switch the next packet of the new key comes: less than BAD_NODE_TIMEOUT, so its entries are
 * still good, and long enough to tell their time from that of the switch. */
#define LATER 60
/* The entries a key has here: one in the close list and one in the list of each fake friend. */
#define ENTRIES (1 + DHT_FAKE_FRIEND_NUMBER)

typedef struct Env {
    Logger *log;
    uint64_t clock_ms;
    Mono_Time *mono_time;
    const Random *rng;
    const Network *ns;
    Networking_Core *net;
} Env;

static uint64_t model_clock(void *user_data)
{
    return *(const uint64_t *)user_data;
}

static void pass_time(Env *env, uint32_t seconds)
{
    env->clock_ms += (uint64_t)seconds * 1000;
    mono_time_update(env->mono_time);
}

static DHT *start_dht(const Env *env)
{
    DHT *dht = new_dht(env->log, env->rng, env->ns, env->mono_time, env->net, true, true);
    ck_assert_msg(dht != nullptr, "could not make a DHT");
    ck_assert_msg(dht_get_num_friends(dht) == DHT_FAKE_FRIEND_NUMBER,
                  "a new DHT has %u friends, expected its %d fake ones", (unsigned)dht_get_num_friends(dht),
                  DHT_FAKE_FRIEND_NUMBER);
    return dht;
}

static IP_Port ipv4_at(uint8_t a, uint8_t b, uint8_t c, uint8_t d)
{
    IP_Port ip_port;
    memset(&ip_port, 0, sizeof(ip_port));
    ip_init(&ip_port.ip, false);
    ip_port.ip.ip.v4.uint8[0] = a;
    ip_port.ip.ip.v4.uint8[1] = b;
    ip_port.ip.ip.v4.uint8[2] = c;
    ip_port.ip.ip.v4.uint8[3] = d;
    ip_port.port = net_htons(33445);
    return ip_port;
}

static IP_Port ipv6_at(uint8_t a, uint8_t b, uint8_t c, uint8_t d, uint8_t last)
{
    IP_Port ip_port;
    memset(&ip_port, 0, sizeof(ip_port));
    ip_init(&ip_port.ip, true);
    ip_port.ip.ip.v6.uint8[0] = a;
    ip_port.ip.ip.v6.uint8[1] = b;
    ip_port.ip.ip.v6.uint8[2] = c;
    ip_port.ip.ip.v6.uint8[3] = d;
    ip_port.ip.ip.v6.uint8[15] = last;
    ip_port.port = net_htons(33445);
    return ip_port;
}

/* 192.168.1.n, of the LAN. */
static IP_Port lan4(uint8_t n)
{
    return ipv4_at(192, 168, 1, n);
}

/* 203.0.113.n, an address for documentation, not of the LAN. */
static IP_Port wan4(uint8_t n)
{
    return ipv4_at(203, 0, 113, n);
}

/* fe80::n, of the LAN. */
static IP_Port lan6(uint8_t n)
{
    return ipv6_at(0xfe, 0x80, 0, 0, n);
}

/* 2001:db8::n, an address for documentation, not of the LAN. */
static IP_Port wan6(uint8_t n)
{
    return ipv6_at(0x20, 0x01, 0x0d, 0xb8, n);
}

/* The key of node `n` of the test. */
static void key_of(uint8_t *key, uint8_t n)
{
    memset(key, 0x77, CRYPTO_PUBLIC_KEY_SIZE);
    key[0] = n;
}

/* The entries of the close list and of the lists of the fake friends that hold `key`. */
static uint32_t entries_of(DHT *dht, const uint8_t *key, const Client_data **entries)
{
    uint32_t num = 0;

    for (uint32_t i = 0; i < LCLIENT_LIST; ++i) {
        const Client_data *client = dht_get_close_client(dht, i);

        if (pk_equal(client->public_key, key)) {
            ck_assert_msg(num < ENTRIES, "more than %d entries hold a key", ENTRIES);
            entries[num] = client;
            ++num;
        }
    }

    for (uint32_t f = 0; f < dht_get_num_friends(dht); ++f) {
        const DHT_Friend *dht_friend = dht_get_friend(dht, f);

        for (uint32_t j = 0; j < MAX_FRIEND_CLIENTS; ++j) {
            const Client_data *client = dht_friend_client(dht_friend, j);

            if (pk_equal(client->public_key, key)) {
                ck_assert_msg(num < ENTRIES, "more than %d entries hold a key", ENTRIES);
                entries[num] = client;
                ++num;
            }
        }
    }

    return num;
}

static bool no_address(const IPPTsPng *assoc)
{
    return !ip_isset(&assoc->ip_port.ip) && assoc->timestamp == 0;
}

/* A node of the LAN at `same`, whose entries hold `other` of the other family too, comes from `same` with a new key. */
static void test_switch(Env *env, const char *name, IP_Port same, IP_Port other)
{
    const bool v4 = net_family_is_ipv4(same.ip.family);
    const char *kept_name = v4 ? "assoc4" : "assoc6";
    const char *gone_name = v4 ? "assoc6" : "assoc4";
    DHT *dht = start_dht(env);
    uint8_t old_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t new_key[CRYPTO_PUBLIC_KEY_SIZE];
    key_of(old_key, 1);
    key_of(new_key, 2);
    const Client_data *entries[ENTRIES];

    addto_lists(dht, &same, old_key);
    addto_lists(dht, &other, old_key);
    const uint64_t before = mono_time_get(env->mono_time);
    ck_assert_msg(entries_of(dht, old_key, entries) == ENTRIES,
                  "%s: the old key is not in the close list and in the list of each fake friend", name);

    for (uint32_t i = 0; i < ENTRIES; ++i) {
        const IPPTsPng *at_same = v4 ? &entries[i]->assoc4 : &entries[i]->assoc6;
        const IPPTsPng *at_other = v4 ? &entries[i]->assoc6 : &entries[i]->assoc4;
        ck_assert_msg(ipport_equal(&at_same->ip_port, &same) && at_same->timestamp == before
                      && ipport_equal(&at_other->ip_port, &other) && at_other->timestamp == before,
                      "%s: entry %u of the old key does not hold both of its addresses", name, i);
    }

    pass_time(env, 1);
    const uint64_t switched = mono_time_get(env->mono_time);
    addto_lists(dht, &same, new_key);

    ck_assert_msg(entries_of(dht, old_key, entries) == 0, "%s: a list still holds the old key", name);
    ck_assert_msg(entries_of(dht, new_key, entries) == ENTRIES,
                  "%s: the new key did not take each of the entries of the old key", name);

    for (uint32_t i = 0; i < ENTRIES; ++i) {
        const IPPTsPng *kept = v4 ? &entries[i]->assoc4 : &entries[i]->assoc6;
        const IPPTsPng *gone = v4 ? &entries[i]->assoc6 : &entries[i]->assoc4;
        ck_assert_msg(ipport_equal(&kept->ip_port, &same) && kept->timestamp == switched,
                      "%s: entry %u of the new key lost the address it was found by (%s: set %d, time %llu, "
                      "expected %llu)", name, i, kept_name, ip_isset(&kept->ip_port.ip) ? 1 : 0,
                      (unsigned long long)kept->timestamp, (unsigned long long)switched);
        ck_assert_msg(no_address(gone), "%s: entry %u of the new key kept the address of the old key's other family"
                      " (%s)", name, i, gone_name);
    }

    pass_time(env, LATER);
    const uint64_t later = mono_time_get(env->mono_time);
    addto_lists(dht, &same, new_key);
    ck_assert_msg(entries_of(dht, new_key, entries) == ENTRIES, "%s: an entry of the new key went", name);

    for (uint32_t i = 0; i < ENTRIES; ++i) {
        const IPPTsPng *kept = v4 ? &entries[i]->assoc4 : &entries[i]->assoc6;
        ck_assert_msg(ipport_equal(&kept->ip_port, &same) && kept->timestamp == later,
                      "%s: the packet of the new key %d s later did not give entry %u its time (%s: time %llu, "
                      "expected %llu)", name, LATER, i, kept_name, (unsigned long long)kept->timestamp,
                      (unsigned long long)later);
    }

    printf("%s: the new key holds the address of the old one in %d entries, the other family let go, and a packet"
           " %d s later refreshes them\n", name, ENTRIES, LATER);
    kill_dht(dht);
}

static void test_ping(Env *env)
{
    DHT *dht = start_dht(env);
    uint8_t old_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t new_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t stranger[CRYPTO_PUBLIC_KEY_SIZE];
    key_of(old_key, 1);
    key_of(new_key, 2);
    memcpy(stranger, new_key, CRYPTO_PUBLIC_KEY_SIZE);
    stranger[CRYPTO_PUBLIC_KEY_SIZE - 1] ^= 1;
    const IP_Port same = lan4(20);
    const IP_Port elsewhere = lan4(21);

    addto_lists(dht, &same, old_key);
    pass_time(env, 1);
    addto_lists(dht, &same, new_key);
    ck_assert(bit_by_bit_cmp(stranger, dht_get_self_public_key(dht))
              == bit_by_bit_cmp(new_key, dht_get_self_public_key(dht)));

    Ping *ping = dht_get_ping(dht);
    ck_assert_msg(ping_add(ping, new_key, &same) != 0,
                  "ping: a request of the new key from its address queued a ping to it (to_ping)");
    ck_assert_msg(ping_add(ping, stranger, &elsewhere) == 0,
                  "ping: a node of no list was not queued either, so the case shows nothing");

    printf("ping: a request of the new key queues no ping, one of a node of no list does\n");
    kill_dht(dht);
}

int main(int argc, char **argv)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Env env;
    memset(&env, 0, sizeof(env));
    env.log = logger_new();
    ck_assert(env.log != nullptr);
    env.clock_ms = 1000 * 1000;
    env.mono_time = mono_time_new(model_clock, &env.clock_ms);
    ck_assert(env.mono_time != nullptr);
    env.rng = system_random();
    ck_assert(env.rng != nullptr);
    env.ns = system_network();
    ck_assert(env.ns != nullptr);
    env.net = new_networking_no_udp(env.log, env.ns);
    ck_assert(env.net != nullptr);

    const IP_Port lan[] = {lan4(20), lan6(20)};
    const IP_Port wan[] = {wan4(20), wan6(20)};

    for (uint32_t i = 0; i < 2; ++i) {
        ck_assert(ip_is_lan(&lan[i].ip));
        ck_assert(!ip_is_lan(&wan[i].ip));
    }

    const char *only = argc > 1 ? argv[1] : nullptr;
    bool ran = false;

    if (only == nullptr || strcmp(only, "switch4") == 0) {
        test_switch(&env, "switch4", lan4(20), wan6(20));
        ran = true;
    }

    if (only == nullptr || strcmp(only, "switch6") == 0) {
        test_switch(&env, "switch6", lan6(20), wan4(20));
        ran = true;
    }

    if (only == nullptr || strcmp(only, "ping") == 0) {
        test_ping(&env);
        ran = true;
    }

    ck_assert_msg(ran, "no case named %s: switch4, switch6 or ping", only);

    kill_networking(env.net);
    mono_time_free(env.mono_time);
    logger_kill(env.log);
    return 0;
}
