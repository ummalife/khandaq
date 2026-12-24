/* KHANDAQ (DHT save): what the DHT keeps in a save.
 *
 * A DHT of its own, without UDP and without a tox around it, filled through dht_load and addto_lists as a running one
 * is, saved into a buffer of dht_size bytes with a canary after it, and read back node by node. Every save must hold
 * the bytes dht_size counted, a nodes section of that length, each node once, and leave the canary whole. And dht_load
 * passes the nodes section to unpack_nodes, which takes its length as a uint16_t, so a section of more than 65535 bytes
 * loads none of its nodes or only some: most, edge and edge+1 load their save into a new DHT, which must save the same
 * bytes again.
 *   once:   nodes in the close list and in the lists of both fake friends, and loaded nodes that repeat them and each
 *           other, are saved once each: the close list first, then the loaded nodes of their own in their order.
 *   starts: 200 starts that reach only the LAN, each loading the save of the start before and finding the same 7
 *           nodes of the LAN, save those 7 nodes and no more. Before, the first start saved 21 nodes (the close list
 *           and the lists of both fake friends) and each start after it 21 more.
 *   most:   as many loaded nodes as dht_load takes (1680 IPv4 nodes, a section of 65520 bytes), the close list full in
 *           both families (2048) and the lists of both fake friends full in both families with nodes the close list
 *           has not (32). The save holds the close list from its bucket 0 as far as a section of 65535 bytes goes: 728
 *           entries in both families, 1456 nodes in 65520 bytes. Without that bound it held all 2080 nodes in 93600
 *           bytes, of which dht_load reads 28064 and loads no node.
 *   loaded: a DHT with only those 1680 loaded nodes saves them all, in their order. Before, pack_nodes was given the
 *           room of all of them at once as a uint16_t, which wraps from 1024 nodes on, and cut the save short.
 *   edge:   loaded nodes that fill a section of exactly 65535 bytes (1666 IPv4 and 11 IPv6 nodes, the last IPv4 one
 *           after the IPv6 ones) are saved back, all of them.
 *   edge+1: the same and an IPv6 node in the close list, which comes first. The last IPv6 loaded node no longer fits
 *           and is left out, the IPv4 one after it still fits, and the section is again of exactly 65535 bytes.
 * Run it with toxcore and the test built with -fsanitize=address. A case named on the command line runs alone.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../toxcore/DHT.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
#include "../toxcore/logger.h"
#include "../toxcore/mono_time.h"
#include "../toxcore/network.h"
#include "../toxcore/state.h"
#include "../toxcore/util.h"
#include "check_compat.h"

/* The save of the DHT as DHT.c writes it: a cookie, then one section of packed nodes. */
#define DHT_STATE_COOKIE_GLOBAL 0x159000d
#define DHT_STATE_COOKIE_TYPE 0x11ce
#define DHT_STATE_TYPE_NODES 4
#define SAVE_HEAD ((uint32_t)(3 * sizeof(uint32_t)))
#define MAX_SAVED_DHT_NODES (((DHT_FAKE_FRIEND_NUMBER * MAX_FRIEND_CLIENTS) + LCLIENT_LIST) * 2)

#define CANARY_SIZE 64
#define CANARY_BYTE 0xa5

#define LAN_NODES 7
#define STARTS 200
/* The most bytes of a nodes section that dht_load takes: unpack_nodes reads its length as a uint16_t. */
#define SECTION_MAX ((uint32_t)UINT16_MAX)
/* The most IPv4 nodes such a section holds, and the most entries of the close list in both families. */
#define MOST_LOADED (SECTION_MAX / (uint32_t)PACKED_NODE_SIZE_IP4)
#define MOST_CLOSE_ENTRIES (SECTION_MAX / (uint32_t)(PACKED_NODE_SIZE_IP4 + PACKED_NODE_SIZE_IP6))
/* Loaded nodes that fill such a section to its last byte, and the one of them that no longer fits after one more. */
#define EDGE_IP4 1666
#define EDGE_IP6 11
#define EDGE_LOADED (EDGE_IP4 + EDGE_IP6)
#define EDGE_LAST_IP6 (EDGE_IP4 - 1 + EDGE_IP6 - 1)

/* The second byte of an IPv4 address, or the 12th byte of an IPv6 one, that tells the list of a node of a test. */
#define CLOSE_NET 18
#define FRIEND_NET 19
#define EDGE_NET 20

typedef struct Env {
    Logger *log;
    Mono_Time *mono_time;
    const Random *rng;
    const Network *ns;
    Networking_Core *net;
} Env;

typedef struct Save {
    uint8_t *data;
    uint32_t size;
    Node_format *nodes;
    uint32_t num_nodes;
} Save;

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

/* 2001:db8::a:b:c, an address for documentation. */
static IP_Port ipv6_at(uint8_t a, uint8_t b, uint8_t c)
{
    IP_Port ip_port;
    memset(&ip_port, 0, sizeof(ip_port));
    ip_init(&ip_port.ip, true);
    ip_port.ip.ip.v6.uint8[0] = 0x20;
    ip_port.ip.ip.v6.uint8[1] = 0x01;
    ip_port.ip.ip.v6.uint8[2] = 0x0d;
    ip_port.ip.ip.v6.uint8[3] = 0xb8;
    ip_port.ip.ip.v6.uint8[11] = a;
    ip_port.ip.ip.v6.uint8[13] = b;
    ip_port.ip.ip.v6.uint8[15] = c;
    ip_port.port = net_htons(33445);
    return ip_port;
}

static Node_format node_of(const uint8_t *public_key, IP_Port ip_port)
{
    Node_format node;
    memset(&node, 0, sizeof(node));
    memcpy(node.public_key, public_key, CRYPTO_PUBLIC_KEY_SIZE);
    node.ip_port = ip_port;
    return node;
}

static bool same_node(const Node_format *a, const Node_format *b)
{
    return pk_equal(a->public_key, b->public_key) && ipport_equal(&a->ip_port, &b->ip_port);
}

static bool node_among(const Node_format *node, const Node_format *list, uint32_t length)
{
    for (uint32_t i = 0; i < length; ++i) {
        if (same_node(node, &list[i])) {
            return true;
        }
    }

    return false;
}

/* A key of its own for node `n` of a list of a test. */
static void key_of(uint8_t *key, uint8_t list, uint32_t n)
{
    memset(key, 0x77, CRYPTO_PUBLIC_KEY_SIZE);
    key[0] = list;
    key[1] = (uint8_t)(n >> 8);
    key[2] = (uint8_t)n;
}

/* A key whose first bit unlike our own is `bit`, so the DHT puts its node in bucket `bit` of the close list (the last
 * bucket takes the keys like ours up to it and further). */
static void key_in_bucket(uint8_t *key, const uint8_t *self, uint32_t bit, uint8_t n)
{
    memcpy(key, self, CRYPTO_PUBLIC_KEY_SIZE);
    key[bit / 8] ^= (uint8_t)(0x80 >> (bit % 8));
    key[CRYPTO_PUBLIC_KEY_SIZE - 1] = n;
}

/* A key closer to the fake friend than any other of a test. */
static void key_by_friend(uint8_t *key, const uint8_t *friend_key, uint8_t n)
{
    memcpy(key, friend_key, CRYPTO_PUBLIC_KEY_SIZE);
    key[CRYPTO_PUBLIC_KEY_SIZE - 1] ^= (uint8_t)(n + 1);
}

/* A save of the DHT that holds `nodes`, as dht_load takes it. */
static uint8_t *state_of(const Logger *log, const Node_format *nodes, uint32_t num, uint32_t *length)
{
    uint32_t packed = 0;

    for (uint32_t i = 0; i < num; ++i) {
        packed += packed_node_size(nodes[i].ip_port.ip.family);
    }

    uint8_t *data = (uint8_t *)malloc(SAVE_HEAD + packed);
    ck_assert(data != nullptr);
    host_to_lendian_bytes32(data, DHT_STATE_COOKIE_GLOBAL);
    state_write_section_header(data + sizeof(uint32_t), DHT_STATE_COOKIE_TYPE, packed, DHT_STATE_TYPE_NODES);

    uint32_t at = SAVE_HEAD;

    for (uint32_t i = 0; i < num; ++i) {
        const int size = pack_nodes(log, data + at, PACKED_NODE_SIZE_IP6, &nodes[i], 1);
        ck_assert_msg(size > 0, "node %u of a state does not pack", i);
        at += size;
    }

    ck_assert(at == SAVE_HEAD + packed);
    *length = at;
    return data;
}

/* The DHT saved into a buffer of dht_size bytes with a canary after it, its bytes checked and its nodes read back. */
static Save save_of(const DHT *dht)
{
    Save save;
    save.size = dht_size(dht);
    ck_assert_msg(save.size >= SAVE_HEAD, "dht_size counts %u bytes, less than the head of a save", save.size);
    save.data = (uint8_t *)malloc(save.size + CANARY_SIZE);
    ck_assert(save.data != nullptr);
    memset(save.data, CANARY_BYTE, save.size + CANARY_SIZE);

    dht_save(dht, save.data);

    for (uint32_t i = 0; i < CANARY_SIZE; ++i) {
        ck_assert_msg(save.data[save.size + i] == CANARY_BYTE, "dht_save wrote past the %u bytes dht_size counted",
                      save.size);
    }

    uint32_t cookie;
    uint32_t length;
    uint32_t type;
    lendian_bytes_to_host32(&cookie, save.data);
    lendian_bytes_to_host32(&length, save.data + sizeof(uint32_t));
    lendian_bytes_to_host32(&type, save.data + 2 * sizeof(uint32_t));
    ck_assert_msg(cookie == DHT_STATE_COOKIE_GLOBAL, "the save starts with %08x", cookie);
    ck_assert_msg(type == (((uint32_t)DHT_STATE_COOKIE_TYPE << 16) | DHT_STATE_TYPE_NODES), "a section of type %08x",
                  type);
    ck_assert_msg(length == save.size - SAVE_HEAD, "the nodes section says %u bytes, dht_size counted %u", length,
                  save.size - SAVE_HEAD);

    save.nodes = (Node_format *)calloc(MAX_SAVED_DHT_NODES, sizeof(Node_format));
    ck_assert(save.nodes != nullptr);
    save.num_nodes = 0;

    uint32_t at = SAVE_HEAD;

    while (at < save.size) {
        ck_assert_msg(save.num_nodes < MAX_SAVED_DHT_NODES, "the save holds more than %d nodes", MAX_SAVED_DHT_NODES);
        uint16_t processed = 0;
        const uint32_t room = min_u32(save.size - at, PACKED_NODE_SIZE_IP6);
        const int num = unpack_nodes(&save.nodes[save.num_nodes], 1, &processed, save.data + at, room, false);
        ck_assert_msg(num == 1 && processed > 0, "node %u of the save does not read back", save.num_nodes);
        at += processed;
        ++save.num_nodes;
    }

    ck_assert_msg(at == save.size, "the nodes of the save end at byte %u of %u", at, save.size);

    for (uint32_t i = 0; i < save.num_nodes; ++i) {
        for (uint32_t j = i + 1; j < save.num_nodes; ++j) {
            ck_assert_msg(!same_node(&save.nodes[i], &save.nodes[j]), "node %u of the save is node %u again", j, i);
        }
    }

    return save;
}

static void free_save(Save *save)
{
    free(save->data);
    free(save->nodes);
}

/* The save loaded into a new DHT, which must save the same bytes: dht_load took every node of the section. */
static void check_loads_back(const Env *env, const Save *save, const char *name)
{
    DHT *dht = start_dht(env);
    ck_assert_msg(dht_load(dht, save->data, save->size) == 0, "%s: a new DHT could not load the save", name);

    Save again = save_of(dht);
    ck_assert_msg(again.num_nodes == save->num_nodes, "%s: a new DHT loaded %u of the %u nodes of the save", name,
                  again.num_nodes, save->num_nodes);
    ck_assert_msg(again.size == save->size && memcmp(again.data, save->data, save->size) == 0,
                  "%s: a new DHT that loaded the save saves other bytes", name);
    ck_assert_msg(save->size - SAVE_HEAD <= SECTION_MAX, "%s: the nodes section is %u bytes, more than %u", name,
                  save->size - SAVE_HEAD, SECTION_MAX);

    free_save(&again);
    kill_dht(dht);
}

static void test_each_once(const Env *env)
{
    DHT *dht = start_dht(env);
    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];

    /* Five nodes of the LAN that the close list and the lists of both fake friends take, the first in both families. */
    Node_format listed[6];

    for (uint32_t i = 0; i < 5; ++i) {
        key_of(key, 'O', i);
        listed[i] = node_of(key, ipv4_at(192, 168, 1, 10 + i));
    }

    listed[5] = node_of(listed[0].public_key, ipv6_at(3, 0, 10));

    /* The loaded nodes: three of their own, the second of them twice, and the five of the lists. */
    Node_format own[3];

    for (uint32_t i = 0; i < 3; ++i) {
        key_of(key, 'L', i);
        own[i] = node_of(key, ipv4_at(100, 64, 0, 1 + i));
    }

    const Node_format loaded[9] = {
        own[0], own[1], own[1], own[2], listed[0], listed[1], listed[2], listed[3], listed[4]
    };
    uint32_t length;
    uint8_t *state = state_of(env->log, loaded, 9, &length);
    ck_assert_msg(dht_load(dht, state, length) == 0, "the DHT could not load its nodes");
    free(state);

    for (uint32_t i = 0; i < 6; ++i) {
        addto_lists(dht, &listed[i].ip_port, listed[i].public_key);
    }

    Save save = save_of(dht);
    ck_assert_msg(save.num_nodes == 9, "the save holds %u nodes, expected the 6 of the lists and 3 loaded",
                  save.num_nodes);

    for (uint32_t i = 0; i < 6; ++i) {
        ck_assert_msg(node_among(&save.nodes[i], listed, 6), "node %u of the save is not one of the close list", i);
    }

    for (uint32_t i = 0; i < 3; ++i) {
        ck_assert_msg(same_node(&save.nodes[6 + i], &own[i]), "node %u of the save is not loaded node %u", 6 + i, i);
    }

    free_save(&save);
    kill_dht(dht);
    printf("once: the close list's 6 nodes and 3 loaded of their own, each once\n");
}

static void test_lan_starts(const Env *env)
{
    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];
    Node_format lan[LAN_NODES];

    for (uint32_t i = 0; i < LAN_NODES; ++i) {
        key_of(key, 'N', i);
        lan[i] = node_of(key, ipv4_at(192, 168, 7, 10 + i));
    }

    uint8_t *last = nullptr;
    uint32_t last_size = 0;
    uint32_t first_size = 0;

    for (uint32_t start = 1; start <= STARTS; ++start) {
        DHT *dht = start_dht(env);

        if (last != nullptr) {
            ck_assert_msg(dht_load(dht, last, last_size) == 0, "start %u could not load the save of the start before",
                          start);
        }

        for (uint32_t i = 0; i < LAN_NODES; ++i) {
            addto_lists(dht, &lan[i].ip_port, lan[i].public_key);
        }

        Save save = save_of(dht);
        ck_assert_msg(save.num_nodes == LAN_NODES, "start %u saved %u nodes, expected the %d of the LAN", start,
                      save.num_nodes, LAN_NODES);

        for (uint32_t i = 0; i < save.num_nodes; ++i) {
            ck_assert_msg(node_among(&save.nodes[i], lan, LAN_NODES), "start %u saved a node not of the LAN", start);
        }

        if (start == 1) {
            first_size = save.size;
        }

        ck_assert_msg(save.size == first_size, "start %u saved %u bytes, the first %u", start, save.size, first_size);

        free(last);
        last = save.data;
        last_size = save.size;
        free(save.nodes);
        kill_dht(dht);
    }

    free(last);
    printf("starts: %d starts on the LAN, each saved its %d nodes in %u bytes\n", STARTS, LAN_NODES, first_size);
}

/* The most loaded nodes dht_load takes, as a save. */
static uint8_t *most_loaded_state(const Env *env, Node_format *loaded, uint32_t *length)
{
    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];

    for (uint32_t i = 0; i < MOST_LOADED; ++i) {
        key_of(key, 'M', i);
        loaded[i] = node_of(key, ipv4_at(100, 64, (uint8_t)(i >> 8), (uint8_t)i));
    }

    uint8_t *state = state_of(env->log, loaded, MOST_LOADED, length);
    ck_assert(*length - SAVE_HEAD <= UINT16_MAX);
    return state;
}

static void test_most(const Env *env)
{
    Node_format *loaded = (Node_format *)calloc(MOST_LOADED, sizeof(Node_format));
    ck_assert(loaded != nullptr);
    uint32_t length;
    uint8_t *state = most_loaded_state(env, loaded, &length);

    DHT *dht = start_dht(env);
    ck_assert_msg(dht_load(dht, state, length) == 0, "the DHT could not load %u nodes", MOST_LOADED);

    const uint8_t *self = dht_get_self_public_key(dht);
    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];

    /* The close list, full in both families: 8 nodes in each of its 128 buckets. */
    for (uint32_t bucket = 0; bucket < LCLIENT_LENGTH; ++bucket) {
        for (uint8_t n = 0; n < LCLIENT_NODES; ++n) {
            key_in_bucket(key, self, bucket, n);
            const IP_Port ip4 = ipv4_at(198, CLOSE_NET, (uint8_t)bucket, n);
            const IP_Port ip6 = ipv6_at(CLOSE_NET, (uint8_t)bucket, n);
            addto_lists(dht, &ip4, key);
            addto_lists(dht, &ip6, key);
        }
    }

    /* The lists of both fake friends, full in both families with nodes closer to the friend than any above. Their
     * buckets of the close list are full, so the close list does not take them. */
    for (uint32_t f = 0; f < DHT_FAKE_FRIEND_NUMBER; ++f) {
        const uint8_t *friend_key = dht_get_friend_public_key(dht, f);

        for (uint8_t n = 0; n < MAX_FRIEND_CLIENTS; ++n) {
            key_by_friend(key, friend_key, n);
            const IP_Port ip4 = ipv4_at(198, FRIEND_NET, (uint8_t)f, n);
            const IP_Port ip6 = ipv6_at(FRIEND_NET, (uint8_t)f, n);
            addto_lists(dht, &ip4, key);
            addto_lists(dht, &ip6, key);
        }
    }

    /* The close list comes first, from its bucket 0, each entry in both families: the save holds its first
     * MOST_CLOSE_ENTRIES entries, and the next node would make the section longer than SECTION_MAX bytes. */
    Save save = save_of(dht);
    check_loads_back(env, &save, "most");
    ck_assert_msg(save.num_nodes == 2 * MOST_CLOSE_ENTRIES, "the save holds %u nodes, expected %u", save.num_nodes,
                  2 * MOST_CLOSE_ENTRIES);

    for (uint32_t i = 0; i < save.num_nodes; ++i) {
        const Node_format *node = &save.nodes[i];
        uint8_t net;
        uint8_t a;
        uint8_t b;

        if (net_family_is_ipv4(node->ip_port.ip.family)) {
            const uint8_t *ip = node->ip_port.ip.ip.v4.uint8;
            ck_assert_msg(ip[0] == 198, "node %u of the save is a loaded one", i);
            net = ip[1];
            a = ip[2];
            b = ip[3];
        } else {
            const uint8_t *ip = node->ip_port.ip.ip.v6.uint8;
            net = ip[11];
            a = ip[13];
            b = ip[15];
        }

        ck_assert_msg(net == CLOSE_NET, "node %u of the save is not of the close list", i);
        ck_assert_msg((uint32_t)a < MOST_CLOSE_ENTRIES / LCLIENT_NODES, "node %u of the save is of bucket %u", i,
                      (unsigned)a);
        key_in_bucket(key, self, a, b);
        ck_assert_msg(pk_equal(node->public_key, key), "node %u of the save has another key", i);
    }

    ck_assert_msg(save.size == SAVE_HEAD + MOST_CLOSE_ENTRIES * (PACKED_NODE_SIZE_IP4 + PACKED_NODE_SIZE_IP6),
                  "the save is %u bytes", save.size);

    printf("most: %u loaded, the close list and both fake friends full: %u nodes saved in %u bytes, loaded back\n",
           MOST_LOADED, save.num_nodes, save.size);
    free_save(&save);
    kill_dht(dht);
    free(state);
    free(loaded);
}

static void test_most_loaded_back(const Env *env)
{
    Node_format *loaded = (Node_format *)calloc(MOST_LOADED, sizeof(Node_format));
    ck_assert(loaded != nullptr);
    uint32_t length;
    uint8_t *state = most_loaded_state(env, loaded, &length);

    DHT *dht = start_dht(env);
    ck_assert_msg(dht_load(dht, state, length) == 0, "the DHT could not load %u nodes", MOST_LOADED);
    ck_assert_msg(dht_size(dht) == length, "a DHT that loaded %u nodes and has no other counts %u bytes, expected %u",
                  MOST_LOADED, dht_size(dht), length);

    Save save = save_of(dht);
    ck_assert_msg(save.num_nodes == MOST_LOADED, "the save holds %u nodes, expected %u", save.num_nodes, MOST_LOADED);

    for (uint32_t i = 0; i < MOST_LOADED; ++i) {
        ck_assert_msg(same_node(&save.nodes[i], &loaded[i]), "node %u of the save is not loaded node %u", i, i);
    }

    ck_assert_msg(memcmp(save.data, state, length) == 0, "the save is not the state it loaded");

    free_save(&save);
    kill_dht(dht);
    free(state);
    free(loaded);
    printf("loaded: %u loaded nodes saved back as they came, %u bytes\n", MOST_LOADED, length);
}

/* Loaded nodes that fill a section of exactly SECTION_MAX bytes: EDGE_IP4 - 1 IPv4 nodes, the EDGE_IP6 IPv6 ones,
 * then the last IPv4 one. */
static void edge_nodes(Node_format *nodes)
{
    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];

    for (uint32_t i = 0; i < EDGE_LOADED; ++i) {
        key_of(key, 'E', i);
        const bool ipv6 = i >= EDGE_IP4 - 1 && i < EDGE_IP4 - 1 + EDGE_IP6;
        nodes[i] = node_of(key, ipv6 ? ipv6_at(EDGE_NET, (uint8_t)(i >> 8), (uint8_t)i)
                           : ipv4_at(100, 65, (uint8_t)(i >> 8), (uint8_t)i));
    }
}

static void test_edge(const Env *env)
{
    Node_format *loaded = (Node_format *)calloc(EDGE_LOADED, sizeof(Node_format));
    ck_assert(loaded != nullptr);
    edge_nodes(loaded);
    uint32_t length;
    uint8_t *state = state_of(env->log, loaded, EDGE_LOADED, &length);
    ck_assert(length == SAVE_HEAD + SECTION_MAX);

    DHT *dht = start_dht(env);
    ck_assert_msg(dht_load(dht, state, length) == 0, "the DHT could not load %d nodes", EDGE_LOADED);

    Save save = save_of(dht);
    check_loads_back(env, &save, "edge");
    ck_assert_msg(save.num_nodes == EDGE_LOADED, "the save holds %u nodes, expected %d", save.num_nodes, EDGE_LOADED);
    ck_assert_msg(save.size == length && memcmp(save.data, state, length) == 0, "the save is not the state it loaded");

    printf("edge: %d loaded nodes saved back as they came, a section of %u bytes, loaded back\n", EDGE_LOADED,
           save.size - SAVE_HEAD);
    free_save(&save);
    kill_dht(dht);
    free(state);
    free(loaded);
}

static void test_edge_and_one(const Env *env)
{
    Node_format *loaded = (Node_format *)calloc(EDGE_LOADED, sizeof(Node_format));
    ck_assert(loaded != nullptr);
    edge_nodes(loaded);
    uint32_t length;
    uint8_t *state = state_of(env->log, loaded, EDGE_LOADED, &length);

    DHT *dht = start_dht(env);
    ck_assert_msg(dht_load(dht, state, length) == 0, "the DHT could not load %d nodes", EDGE_LOADED);

    uint8_t key[CRYPTO_PUBLIC_KEY_SIZE];
    key_of(key, 'C', 0);
    const Node_format close_node = node_of(key, ipv6_at(CLOSE_NET, 0, 1));
    addto_lists(dht, &close_node.ip_port, close_node.public_key);

    Save save = save_of(dht);
    check_loads_back(env, &save, "edge+1");
    ck_assert_msg(save.num_nodes == EDGE_LOADED, "the save holds %u nodes, expected %d", save.num_nodes, EDGE_LOADED);
    ck_assert_msg(save.size == SAVE_HEAD + SECTION_MAX, "the save is %u bytes, expected %u", save.size,
                  SAVE_HEAD + SECTION_MAX);
    ck_assert_msg(same_node(&save.nodes[0], &close_node), "the save does not start with the node of the close list");

    uint32_t at = 1;

    for (uint32_t i = 0; i < EDGE_LOADED; ++i) {
        if (i == EDGE_LAST_IP6) {
            continue;
        }

        ck_assert_msg(same_node(&save.nodes[at], &loaded[i]), "node %u of the save is not loaded node %u", at, i);
        ++at;
    }

    printf("edge+1: the close list's node, then every loaded node but the last IPv6 one: %u nodes, a section of %u "
           "bytes, loaded back\n", save.num_nodes, save.size - SAVE_HEAD);
    free_save(&save);
    kill_dht(dht);
    free(state);
    free(loaded);
}

int main(int argc, char **argv)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    ck_assert(MAX_SAVED_DHT_NODES == 2080);
    ck_assert(MOST_LOADED == 1680);
    ck_assert(MOST_CLOSE_ENTRIES == 728);
    ck_assert(EDGE_IP4 * PACKED_NODE_SIZE_IP4 + EDGE_IP6 * PACKED_NODE_SIZE_IP6 == SECTION_MAX);

    Env env;
    env.log = logger_new();
    ck_assert(env.log != nullptr);
    env.mono_time = mono_time_new(nullptr, nullptr);
    ck_assert(env.mono_time != nullptr);
    env.rng = system_random();
    ck_assert(env.rng != nullptr);
    env.ns = system_network();
    ck_assert(env.ns != nullptr);
    env.net = new_networking_no_udp(env.log, env.ns);
    ck_assert(env.net != nullptr);

    const char *only = argc > 1 ? argv[1] : nullptr;
    bool ran = false;

    if (only == nullptr || strcmp(only, "once") == 0) {
        test_each_once(&env);
        ran = true;
    }

    if (only == nullptr || strcmp(only, "starts") == 0) {
        test_lan_starts(&env);
        ran = true;
    }

    if (only == nullptr || strcmp(only, "most") == 0) {
        test_most(&env);
        ran = true;
    }

    if (only == nullptr || strcmp(only, "loaded") == 0) {
        test_most_loaded_back(&env);
        ran = true;
    }

    if (only == nullptr || strcmp(only, "edge") == 0) {
        test_edge(&env);
        ran = true;
    }

    if (only == nullptr || strcmp(only, "edge+1") == 0) {
        test_edge_and_one(&env);
        ran = true;
    }

    ck_assert_msg(ran, "no case named %s: once, starts, most, loaded, edge or edge+1", only);

    kill_networking(env.net);
    mono_time_free(env.mono_time);
    logger_kill(env.log);
    return 0;
}
