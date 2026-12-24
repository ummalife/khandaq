/*
 * KHANDAQ (task 48, PWR-01, the DHT key switch): whether a phone asks for nodes a node that came back on its address
 * under a new DHT key more often than before, with the toxcore the native libraries of Android are built from
 * (circle_scripts/deps.sh: its pin and its patches; run_dht_key_switch_test.sh builds it). No socket and no clock of
 * the system: the phone and five nodes, each a DHT of that toxcore on 127.0.0.1, talk through the Network_Funcs below,
 * and the time moves 50 ms a step. The switch itself is checked by auto_tests/khandaq_dht_key_switch_test.c of the
 * desktop's copy of toxcore.
 *
 * Once the lists hold each other, the test counts for 1200 s the phone's get nodes to each node, by the list that
 * asks, and the send nodes each node sent back. Then one node starts again on its port with a new key, as a DHT takes
 * a new key at each start (new_dht). The phone gives the new key to the entry of the key before, found by its address
 * (client_or_ip_port_in_list), so the entry stays where it was, in the bucket of the key before. The test counts again
 * for 1200 s. The expectation: after the switch the phone's close list asks the node back with a new key at most a
 * quarter more often than before it, and 10 times more. Both keys of that node are nearer the phone's key than the key
 * of any other node, so that every node the phone asks for the nodes near it, and that holds the node, names it
 * (get_close_nodes): the test does not hang on whether other nodes happen to name it.
 *
 * Each node is weighed against itself, and in the close list alone, as the phone asks its nodes unevenly: the get nodes
 * every 20 s to a random good node of a list goes to some places of the list more often than to others
 * (do_ping_and_sendnode_requests). The switch leaves the entry in its place in the close list, while the lists of the
 * two fake friends of a DHT are kept sorted by the distance to the friend's key (sort_client_list), which the new key
 * changes. The close list asks for the phone's own key, the list of a friend for the friend's key: the test reads it
 * from each get nodes with the secret key of the node it goes to. Each control has to keep the bound both ways, and
 * another node has to name the node back with a new key to the phone in 40 rounds or more after the switch, or the
 * test says nothing. Two cases: the new key in another bucket of the phone's close list than the key before (apart),
 * and in the same one (together).
 *
 * Read from the code: when a send nodes names a node, ping_node_from_getnodes_ok has the close list ask it in the next
 * round of do_dht, once a second, unless the bucket of its key holds it (is_pk_in_close_list). Apart, the bucket of the
 * new key does not, so the close list asks the node once more in each round right after another node named it; in the
 * measurement of docs/POWER.md those extra requests were about one a second, and the node answered them.
 *
 * Exit status: 0 when both cases hold, 1 when a case does not, 2 when the network of the test did not come about as it
 * should (a node missing from the phone's list, no switch of the key, the node named too seldom, a control out of the
 * bound), which says nothing of the expectation. An argument, a number, seeds the randomness of the first case, and the
 * number after it that of the second (1 and 2 without it).
 */
#include <arpa/inet.h>
#include <errno.h>
#include <netinet/in.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>

#include <sodium.h>

#include "DHT.h"
#include "crypto_core.h"
#include "logger.h"
#include "mono_time.h"
#include "network.h"

/* As toxcore/network.c defines it (testing/fuzzing/fuzz_support.cc of toxcore copies it the same way). */
struct Network_Addr {
    struct sockaddr_storage addr;
    size_t size;
};

#define STEP_MS 50
#define SETTLE_S 120
#define SWITCH_S 20
#define WINDOW_S 1200
#define PEERS 6
#define PHONE 0
#define TARGET 3
#define MAX_SOCKETS 16
#define QUEUE_LENGTH 512
#define FD_BASE 100
/* The most the close list may ask a node in one window against the other: a quarter more, and 10. */
#define BOUND(times) ((times) + (times) / 4 + 10)
/* The fewest rounds right after another node named the node back with a new key that tell anything. */
#define MIN_NAMED 40

typedef struct Datagram {
    uint16_t from_port;
    uint16_t length;
    uint8_t data[MAX_UDP_PACKET_SIZE];
} Datagram;

typedef struct Fake_Socket {
    bool used;
    uint16_t port; /* host order; 0 while it is not bound */
    Datagram *queue;
    size_t head;
    size_t count;
} Fake_Socket;

typedef struct Peer {
    const char *name;
    uint16_t port;
    Networking_Core *net;
    DHT *dht;
} Peer;

/* What a window counts, for each node: the phone's get nodes to it from its close list, from the lists of its fake
 * friends, and those the node's key does not open; the send nodes the node sent the phone; the phone's rounds right
 * after another node named the node to it. */
typedef struct Counts {
    unsigned int close_list_to[PEERS];
    unsigned int friends_to[PEERS];
    unsigned int unreadable_to[PEERS];
    unsigned int send_nodes_from[PEERS];
    unsigned int rounds_named[PEERS];
} Counts;

static Fake_Socket sockets[MAX_SOCKETS];
static uint64_t now_ms = 1000000;
static Counts *counts = NULL; /* the window being counted, if any */
static unsigned int lost;
static Peer peers[PEERS] = {
    {"the phone", 33445, NULL, NULL},
    {"the first node", 33446, NULL, NULL},
    {"control 1", 33447, NULL, NULL},
    {"the node back with a new key", 33448, NULL, NULL},
    {"control 2", 33449, NULL, NULL},
    {"control 3", 33450, NULL, NULL},
};
static bool named[PEERS]; /* named to the phone since its last round */
static uint64_t phone_second = 0;
static uint64_t rng_state = 0;

/* The randomness of libsodium, of every key and nonce here included, from a seed, so that a case runs the same way
 * each time. */
static uint64_t next_random(void)
{
    uint64_t z = (rng_state += UINT64_C(0x9E3779B97F4A7C15));
    z = (z ^ (z >> 30)) * UINT64_C(0xBF58476D1CE4E5B9);
    z = (z ^ (z >> 27)) * UINT64_C(0x94D049BB133111EB);
    return z ^ (z >> 31);
}

static const char *seeded_name(void)
{
    return "seeded";
}

static uint32_t seeded_random(void)
{
    return (uint32_t)next_random();
}

static void seeded_stir(void)
{
}

static uint32_t seeded_uniform(const uint32_t upper_bound)
{
    if (upper_bound < 2) {
        return 0;
    }

    const uint32_t limit = (uint32_t)(-upper_bound) % upper_bound;
    uint32_t r;

    do {
        r = seeded_random();
    } while (r < limit);

    return r % upper_bound;
}

static void seeded_buf(void *const buf, const size_t size)
{
    uint8_t *out = (uint8_t *)buf;

    for (size_t i = 0; i < size; i += 8) {
        const uint64_t r = next_random();
        const size_t n = size - i < 8 ? size - i : 8;
        memcpy(out + i, &r, n);
    }
}

static int seeded_close(void)
{
    return 0;
}

static randombytes_implementation seeded_randombytes = {
    seeded_name, seeded_random, seeded_stir, seeded_uniform, seeded_buf, seeded_close,
};

static Fake_Socket *socket_of(int sock)
{
    const int i = sock - FD_BASE;

    if (i < 0 || i >= MAX_SOCKETS || !sockets[i].used) {
        return NULL;
    }

    return &sockets[i];
}

static Fake_Socket *socket_on_port(uint16_t port)
{
    for (size_t i = 0; i < MAX_SOCKETS; ++i) {
        if (sockets[i].used && sockets[i].port == port) {
            return &sockets[i];
        }
    }

    return NULL;
}

static int peer_on_port(uint16_t port)
{
    for (int i = 0; i < PEERS; ++i) {
        if (peers[i].port == port) {
            return i;
        }
    }

    return -1;
}

/* A get nodes of the phone to node i, by the list that asks: the close list asks for the phone's own key, the list of
 * a friend for the friend's key (dht_getnodes, do_Close, do_dht_friends). */
static void count_get_nodes(int i, const uint8_t *packet, size_t length)
{
    const size_t head = 1 + CRYPTO_PUBLIC_KEY_SIZE + CRYPTO_NONCE_SIZE;
    uint8_t plain[CRYPTO_PUBLIC_KEY_SIZE + sizeof(uint64_t)];

    if (peers[i].dht == NULL || length != head + sizeof(plain) + CRYPTO_MAC_SIZE
            || decrypt_data(packet + 1, dht_get_self_secret_key(peers[i].dht), packet + 1 + CRYPTO_PUBLIC_KEY_SIZE,
                            packet + head, length - head, plain) != (int32_t)sizeof(plain)) {
        ++counts->unreadable_to[i];
    } else if (pk_equal(plain, dht_get_self_public_key(peers[PHONE].dht))) {
        ++counts->close_list_to[i];
    } else {
        ++counts->friends_to[i];
    }
}

static int fake_close(void *obj, int sock)
{
    (void)obj;
    Fake_Socket *s = socket_of(sock);

    if (s == NULL) {
        errno = EBADF;
        return -1;
    }

    free(s->queue);
    memset(s, 0, sizeof(*s));
    return 0;
}

static int fake_accept(void *obj, int sock)
{
    (void)obj;
    (void)sock;
    errno = EOPNOTSUPP;
    return -1;
}

static int fake_bind(void *obj, int sock, const Network_Addr *addr)
{
    (void)obj;
    Fake_Socket *s = socket_of(sock);
    const struct sockaddr_in *in = (const struct sockaddr_in *)&addr->addr;

    if (s == NULL || in->sin_family != AF_INET) {
        errno = EINVAL;
        return -1;
    }

    const uint16_t port = ntohs(in->sin_port);

    if (port == 0 || socket_on_port(port) != NULL) {
        errno = EADDRINUSE;
        return -1;
    }

    s->port = port;
    return 0;
}

static int fake_listen(void *obj, int sock, int backlog)
{
    (void)obj;
    (void)sock;
    (void)backlog;
    errno = EOPNOTSUPP;
    return -1;
}

static int fake_recvbuf(void *obj, int sock)
{
    (void)obj;
    (void)sock;
    return 0;
}

static int fake_recv(void *obj, int sock, uint8_t *buf, size_t len)
{
    (void)obj;
    (void)sock;
    (void)buf;
    (void)len;
    errno = ENOTCONN;
    return -1;
}

static int fake_recvfrom(void *obj, int sock, uint8_t *buf, size_t len, Network_Addr *addr)
{
    (void)obj;
    Fake_Socket *s = socket_of(sock);

    if (s == NULL) {
        errno = EBADF;
        return -1;
    }

    if (s->count == 0) {
        errno = EWOULDBLOCK;
        return -1;
    }

    const Datagram *d = &s->queue[s->head];
    const size_t n = d->length < len ? d->length : len;
    memcpy(buf, d->data, n);

    struct sockaddr_in from;
    memset(&from, 0, sizeof(from));
    from.sin_family = AF_INET;
    from.sin_port = htons(d->from_port);
    from.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    memset(&addr->addr, 0, sizeof(addr->addr));
    memcpy(&addr->addr, &from, sizeof(from));
    addr->size = sizeof(from);

    s->head = (s->head + 1) % QUEUE_LENGTH;
    --s->count;
    return (int)n;
}

static int fake_send(void *obj, int sock, const uint8_t *buf, size_t len)
{
    (void)obj;
    (void)sock;
    (void)buf;
    (void)len;
    errno = ENOTCONN;
    return -1;
}

static int fake_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    (void)obj;
    const Fake_Socket *from = socket_of(sock);
    const struct sockaddr_in *to = (const struct sockaddr_in *)&addr->addr;

    if (from == NULL || from->port == 0) {
        errno = EBADF;
        return -1;
    }

    if (to->sin_family != AF_INET || len == 0 || len > MAX_UDP_PACKET_SIZE) {
        errno = EINVAL;
        return -1;
    }

    const uint16_t to_port = ntohs(to->sin_port);

    if (counts != NULL) {
        const int src = peer_on_port(from->port);
        const int dst = peer_on_port(to_port);

        if (src == PHONE && dst > PHONE && buf[0] == NET_PACKET_GET_NODES) {
            count_get_nodes(dst, buf, len);
        }

        if (dst == PHONE && src > PHONE && buf[0] == NET_PACKET_SEND_NODES_IPV6) {
            ++counts->send_nodes_from[src];
        }
    }

    Fake_Socket *dest = socket_on_port(to_port);

    if (ntohl(to->sin_addr.s_addr) != INADDR_LOOPBACK || dest == NULL || dest->count == QUEUE_LENGTH) {
        ++lost;
        return (int)len;
    }

    Datagram *d = &dest->queue[(dest->head + dest->count) % QUEUE_LENGTH];
    d->from_port = from->port;
    d->length = (uint16_t)len;
    memcpy(d->data, buf, len);
    ++dest->count;
    return (int)len;
}

static int fake_socket(void *obj, int domain, int type, int proto)
{
    (void)obj;
    (void)proto;

    if (domain != AF_INET || type != SOCK_DGRAM) {
        errno = EAFNOSUPPORT;
        return -1;
    }

    for (int i = 0; i < MAX_SOCKETS; ++i) {
        if (!sockets[i].used) {
            sockets[i].queue = (Datagram *)calloc(QUEUE_LENGTH, sizeof(Datagram));

            if (sockets[i].queue == NULL) {
                errno = ENOMEM;
                return -1;
            }

            sockets[i].used = true;
            sockets[i].port = 0;
            sockets[i].head = 0;
            sockets[i].count = 0;
            return FD_BASE + i;
        }
    }

    errno = EMFILE;
    return -1;
}

static int fake_socket_nonblock(void *obj, int sock, bool nonblock)
{
    (void)obj;
    (void)nonblock;
    return socket_of(sock) == NULL ? -1 : 0;
}

static int fake_getsockopt(void *obj, int sock, int level, int optname, void *optval, size_t *optlen)
{
    (void)obj;
    (void)level;
    (void)optname;
    memset(optval, 0, *optlen);
    return socket_of(sock) == NULL ? -1 : 0;
}

static int fake_setsockopt(void *obj, int sock, int level, int optname, const void *optval, size_t optlen)
{
    (void)obj;
    (void)level;
    (void)optname;
    (void)optval;
    (void)optlen;
    return socket_of(sock) == NULL ? -1 : 0;
}

static int fake_getaddrinfo(void *obj, int family, Network_Addr **addrs)
{
    (void)obj;
    (void)family;
    *addrs = NULL;
    return 0;
}

static int fake_freeaddrinfo(void *obj, Network_Addr *addrs)
{
    (void)obj;
    (void)addrs;
    return 0;
}

static const Network_Funcs fake_funcs = {
    .close = fake_close,
    .accept = fake_accept,
    .bind = fake_bind,
    .listen = fake_listen,
    .recvbuf = fake_recvbuf,
    .recv = fake_recv,
    .recvfrom = fake_recvfrom,
    .send = fake_send,
    .sendto = fake_sendto,
    .socket = fake_socket,
    .socket_nonblock = fake_socket_nonblock,
    .getsockopt = fake_getsockopt,
    .setsockopt = fake_setsockopt,
    .getaddrinfo = fake_getaddrinfo,
    .freeaddrinfo = fake_freeaddrinfo,
};

static const Network fake_network = {&fake_funcs, NULL};
static Logger *logger = NULL;
static Mono_Time *mono_time = NULL;

static uint64_t clock_ms(void *user_data)
{
    (void)user_data;
    return now_ms;
}

static IP_Port loopback(uint16_t port)
{
    IP_Port ip_port;
    memset(&ip_port, 0, sizeof(ip_port));
    ip_port.ip.family = net_family_ipv4();
    ip_port.ip.ip.v4.uint8[0] = 127;
    ip_port.ip.ip.v4.uint8[3] = 1;
    ip_port.port = net_htons(port);
    return ip_port;
}

static unsigned int bucket_of(const uint8_t *key)
{
    const unsigned int b = bit_by_bit_cmp(key, dht_get_self_public_key(peers[PHONE].dht));
    return b < LCLIENT_LENGTH ? b : LCLIENT_LENGTH - 1;
}

typedef enum Key_Wanted {
    KEY_NEAREST,  /* the first key */
    KEY_APART,    /* a new key in another bucket than the key before */
    KEY_TOGETHER, /* a new key in the same bucket */
} Key_Wanted;

/* A key for the node that changes its key, in a bucket of the phone's close list above those of the other nodes: as
 * the bucket says how many first bits of a key are the phone's (bit_by_bit_cmp), that key is nearer the phone's than
 * theirs. */
static bool pick_key(Key_Wanted wanted, const uint8_t *key_before, uint8_t *public_key, uint8_t *secret_key)
{
    unsigned int highest = 0;

    for (int i = 1; i < PEERS; ++i) {
        if (i != TARGET && peers[i].dht != NULL) {
            const unsigned int b = bucket_of(dht_get_self_public_key(peers[i].dht));
            highest = b > highest ? b : highest;
        }
    }

    for (int tries = 0; tries < 1000000; ++tries) {
        if (crypto_new_keypair(system_random(), public_key, secret_key) != 0) {
            return false;
        }

        const unsigned int b = bucket_of(public_key);

        if (b > highest && (wanted == KEY_NEAREST || (wanted == KEY_APART) == (b != bucket_of(key_before)))) {
            return true;
        }
    }

    return false;
}

/* Called for each node of each send nodes the phone takes (handle_sendnodes_ipv6). */
static void phone_heard_of(const DHT *dht, const Node_format *node, void *user_data)
{
    (void)dht;
    (void)user_data;

    for (int i = 1; i < PEERS; ++i) {
        if (peers[i].dht != NULL && pk_equal(node->public_key, dht_get_self_public_key(peers[i].dht))) {
            named[i] = true;
        }
    }
}

static bool start_peer(int i, const uint8_t *public_key, const uint8_t *secret_key)
{
    IP ip;
    ip_init(&ip, false);
    unsigned int error = 0;
    peers[i].net = new_networking_ex(logger, &fake_network, &ip, peers[i].port, peers[i].port, &error);

    if (peers[i].net == NULL) {
        fprintf(stderr, "%s: no network on port %u (%u)\n", peers[i].name, (unsigned int)peers[i].port, error);
        return false;
    }

    /* Hole punching and LAN discovery on, as in the phone's Tox options with UDP and local discovery on. */
    peers[i].dht = new_dht(logger, system_random(), &fake_network, mono_time, peers[i].net, true, true);

    if (peers[i].dht == NULL) {
        fprintf(stderr, "%s: no DHT\n", peers[i].name);
        return false;
    }

    if (public_key != NULL) {
        /* As tox-bootstrapd sets its own key, before any packet. */
        dht_set_self_public_key(peers[i].dht, public_key);
        dht_set_self_secret_key(peers[i].dht, secret_key);
    }

    if (i == PHONE) {
        dht_callback_get_nodes_response(peers[i].dht, phone_heard_of);
    }

    if (i != 1) {
        const IP_Port first = loopback(peers[1].port);
        dht_bootstrap(peers[i].dht, &first, dht_get_self_public_key(peers[1].dht));
    }

    return true;
}

static void stop_peer(int i)
{
    if (peers[i].dht != NULL) {
        kill_dht(peers[i].dht);
    }

    if (peers[i].net != NULL) {
        kill_networking(peers[i].net);
    }

    peers[i].dht = NULL;
    peers[i].net = NULL;
}

static void step(void)
{
    now_ms += STEP_MS;
    mono_time_update(mono_time);

    for (int i = 0; i < PEERS; ++i) {
        networking_poll(peers[i].net, NULL);
    }

    /* do_dht does its work once a second, a round, the close list's asking of the nodes a send nodes named included
     * (do_Close): count, for each node, the phone's rounds right after another node named it to the phone. */
    if (mono_time_get(mono_time) != phone_second) {
        phone_second = mono_time_get(mono_time);

        for (int i = 1; i < PEERS && counts != NULL; ++i) {
            counts->rounds_named[i] += named[i] ? 1 : 0;
        }

        memset(named, 0, sizeof(named));
    }

    for (int i = 0; i < PEERS; ++i) {
        do_dht(peers[i].dht);
    }
}

static void run_for(unsigned int seconds)
{
    for (unsigned int s = 0; s < seconds * (1000 / STEP_MS); ++s) {
        step();
    }
}

/* The index in the phone's close list of the entry that holds key at the address of the node, or -1. */
static int phone_entry(const uint8_t *key, uint16_t port)
{
    const Client_data *list = dht_get_close_clientlist(peers[PHONE].dht);
    const IP_Port at = loopback(port);
    const uint64_t now = mono_time_get(mono_time);

    for (int i = 0; i < LCLIENT_LIST; ++i) {
        const IPPTsPng *assoc = &list[i].assoc4;

        if (pk_equal(list[i].public_key, key) && assoc->timestamp != 0 && now - assoc->timestamp < BAD_NODE_TIMEOUT
                && ipport_equal(&assoc->ip_port, &at)) {
            return i;
        }
    }

    return -1;
}

static void key_hex(const uint8_t *key, char *out)
{
    for (int i = 0; i < 4; ++i) {
        snprintf(out + 2 * i, 3, "%02x", key[i]);
    }
}

static unsigned int get_nodes_to(const Counts *c, int i)
{
    return c->close_list_to[i] + c->friends_to[i] + c->unreadable_to[i];
}

static void count_for(Counts *window, unsigned int seconds)
{
    memset(window, 0, sizeof(*window));
    counts = window;
    run_for(seconds);
    counts = NULL;
}

/* One case: 0 when it holds, 1 when it does not, 2 when the network of the test did not come about. */
static int run_case_on(const char *name, bool apart)
{
    /* The first node before the others, which start from it, and the node that changes its key last, its key chosen
     * against theirs. */
    static const int order[PEERS - 1] = {1, PHONE, 2, 4, 5};

    for (int i = 0; i < PEERS - 1; ++i) {
        if (!start_peer(order[i], NULL, NULL)) {
            return 2;
        }
    }

    uint8_t public_key[CRYPTO_PUBLIC_KEY_SIZE];
    uint8_t secret_key[CRYPTO_SECRET_KEY_SIZE];

    if (!pick_key(KEY_NEAREST, NULL, public_key, secret_key) || !start_peer(TARGET, public_key, secret_key)) {
        fprintf(stderr, "%s: no first key for %s\n", name, peers[TARGET].name);
        return 2;
    }

    run_for(SETTLE_S);

    for (int i = 1; i < PEERS; ++i) {
        if (phone_entry(dht_get_self_public_key(peers[i].dht), peers[i].port) < 0) {
            fprintf(stderr, "%s: after %d s the phone's close list does not hold %s\n", name, SETTLE_S, peers[i].name);
            return 2;
        }
    }

    uint8_t key_before[CRYPTO_PUBLIC_KEY_SIZE];
    memcpy(key_before, dht_get_self_public_key(peers[TARGET].dht), sizeof(key_before));
    Counts before;
    count_for(&before, WINDOW_S);
    const int place_before = phone_entry(key_before, peers[TARGET].port);

    if (!pick_key(apart ? KEY_APART : KEY_TOGETHER, key_before, public_key, secret_key)) {
        fprintf(stderr, "%s: no new key for %s\n", name, peers[TARGET].name);
        return 2;
    }

    stop_peer(TARGET);

    if (!start_peer(TARGET, public_key, secret_key)) {
        return 2;
    }

    run_for(SWITCH_S);
    const int place = phone_entry(public_key, peers[TARGET].port);

    if (place_before < 0 || place < 0 || phone_entry(key_before, peers[TARGET].port) >= 0) {
        fprintf(stderr, "%s: %d s after the restart the phone's close list %s\n", name, SWITCH_S,
                place_before < 0 ? "had lost the key before already"
                : place < 0 ? "does not hold the new key at the node's address" : "still holds the key before");
        return 2;
    }

    Counts after;
    count_for(&after, WINDOW_S);

    char phone_hex[9];
    char before_hex[9];
    char after_hex[9];
    key_hex(dht_get_self_public_key(peers[PHONE].dht), phone_hex);
    key_hex(key_before, before_hex);
    key_hex(public_key, after_hex);
    printf("%s: the phone's key %s.., the node's key before %s.. (bucket %u), after %s.. (bucket %u); in the phone's"
           " close list the new key is in place %d (bucket %d), the key before was in place %d\n", name, phone_hex,
           before_hex, bucket_of(key_before), after_hex, bucket_of(public_key), place, place / LCLIENT_NODES,
           place_before);
    printf("  the phone's get nodes to each node in the %d s before the switch and the %d s after it: from its close"
           " list, from the lists of its fake friends, that the node's key did not open; the send nodes back; the"
           " rounds right after another node named the node to the phone\n", WINDOW_S, WINDOW_S);

    for (int i = 1; i < PEERS; ++i) {
        printf("    %-28s %3u and %3u, %3u and %3u, %u and %u; %3u and %3u; %3u and %3u\n", peers[i].name,
               before.close_list_to[i], after.close_list_to[i], before.friends_to[i], after.friends_to[i],
               before.unreadable_to[i], after.unreadable_to[i], before.send_nodes_from[i], after.send_nodes_from[i],
               before.rounds_named[i], after.rounds_named[i]);
    }

    printf("  %u packets went nowhere\n", lost);

    for (int i = 1; i < PEERS; ++i) {
        if (before.close_list_to[i] == 0 || after.send_nodes_from[i] == 0) {
            fprintf(stderr, "%s: the close list did not ask %s before the switch, or it did not answer after it\n",
                    name, peers[i].name);
            return 2;
        }

        if (i != TARGET && (after.close_list_to[i] > BOUND(before.close_list_to[i])
                            || before.close_list_to[i] > BOUND(after.close_list_to[i]))) {
            fprintf(stderr, "%s: the close list asked %s, a control, %u and %u times, out of the bound\n", name,
                    peers[i].name, before.close_list_to[i], after.close_list_to[i]);
            return 2;
        }
    }

    if (after.rounds_named[TARGET] < MIN_NAMED) {
        fprintf(stderr, "%s: another node named %s to the phone in %u rounds after the switch, under %d\n", name,
                peers[TARGET].name, after.rounds_named[TARGET], MIN_NAMED);
        return 2;
    }

    const unsigned int bound = BOUND(before.close_list_to[TARGET]);
    const unsigned int times = after.close_list_to[TARGET];
    printf("  expected: the close list asks %s no more than %u times after the switch, a quarter more than before and"
           " 10: ", peers[TARGET].name, bound);

    if (times > bound) {
        printf("NOT SO, %u times, %u more than before; all the get nodes to it %u and %u, %.2f times as many\n",
               times, times - before.close_list_to[TARGET], get_nodes_to(&before, TARGET),
               get_nodes_to(&after, TARGET), get_nodes_to(&after, TARGET) / (double)get_nodes_to(&before, TARGET));
        return 1;
    }

    printf("so, %u times\n", times);
    return 0;
}

static int run_case(const char *name, uint64_t seed, bool apart)
{
    rng_state = seed;
    memset(named, 0, sizeof(named));
    counts = NULL;
    lost = 0;
    const int result = run_case_on(name, apart);

    for (int i = 0; i < PEERS; ++i) {
        stop_peer(i);
    }

    return result;
}

int main(int argc, char **argv)
{
    /* Each line of a case out before what stderr says of it. */
    setvbuf(stdout, NULL, _IOLBF, 0);
    uint64_t seed = 1;

    if (argc > 1) {
        char *end = NULL;
        errno = 0;
        const unsigned long long n = strtoull(argv[1], &end, 10);

        if (errno != 0 || end == argv[1] || *end != '\0') {
            fprintf(stderr, "the seed is a number, not %s\n", argv[1]);
            return 2;
        }

        seed = n;
    }

    if (randombytes_set_implementation(&seeded_randombytes) != 0 || sodium_init() < 0) {
        fprintf(stderr, "libsodium did not start\n");
        return 2;
    }

    logger = logger_new();
    mono_time = mono_time_new(clock_ms, NULL);

    if (logger == NULL || mono_time == NULL) {
        fprintf(stderr, "no logger or clock\n");
        return 2;
    }

    const int apart = run_case("apart", seed, true);
    const int together = run_case("together", seed + 1, false);
    mono_time_free(mono_time);
    logger_kill(logger);

    if (apart == 2 || together == 2) {
        return 2;
    }

    return apart == 0 && together == 0 ? 0 : 1;
}
