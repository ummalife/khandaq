/* KHANDAQ (gc away texts, NETWORK.md rule 73): what a private group sends while a member is away reaches the member
 * when it comes back within 15 minutes, once and in order, unless it was banned meanwhile.
 *
 * Three toxes in private groups, direct over UDP: tox 0 (F) founds each group and invites tox 1 (A) and tox 2 (M),
 * its friends. M goes away: it is not iterated, as a phone asleep or an app the system suspended, and every datagram
 * to its port is lost on the way, as when its network went or its address changed. F and A go on; they time M out
 * after a minute without a packet of it (GC_CONFIRMED_PEER_TIMEOUT). Then M comes back and they meet again.
 *
 * The scenarios (GROUP_AWAY_TEXTS_SCENARIO names one; all run by default, one after the other, leave last):
 * - jump: F sends text 1 two seconds after M went, while it still holds M; times M out; sends text 2 and the custom
 *   packets 01 41 (an edit), 01 43 (a reaction), 02 6E (a map), 01 13 (a file chunk) and 01 7F (no packet of the
 *   client's).
 *   M comes back with its clock run on by the time it was away, as Android's toxcore clock counts the sleep, so it
 *   times F and A out at once. F sends text 3. M must get text 1, text 2, the edit, the reaction and the map in that
 *   order, before text 3, each once, and neither the chunk nor the unknown packet: those are not kept for a member.
 * - frozen: the same with M's clock as it was, as iOS stops it while the app is suspended: M still holds F and A.
 * - acklost: M gets text 1, but its acknowledgements to F are lost, and then it goes away. F keeps text 1 for M and
 *   sends it again when M comes back: M must hand it on once.
 * - ban: F sends text 1 and A text 2a while they hold M; both time M out; F sends text 2, then bans M with a 02 6F
 *   of the moderation (GROUP-MODERATION.md section 4). M must get none of them, only text 3, sent once it is back.
 * - banearly: the same, but the ban comes before F and A time M out.
 * - fakeban: the same 02 6F, from A, a member: it must drop nothing, and M gets texts 1, 2a, 2 and 3.
 * - malformed: F, the founder, sends 02 6F packets that name M in every broken way, and M gets everything as in
 *   fakeban: a packet toxcore reads is read whole or not at all.
 * - cap: two groups; F's limit of what a Tox instance keeps lowered to three and a half texts; while M is away F
 *   sends g1 a, g2 a, g1 b, g2 b, g1 c, g2 c. M must get g1 a and b, and g2 a: the first text that does not fit ends
 *   what that group keeps for M.
 * - count: F sends 205 texts while M is away. M must get the first 200.
 * - leave: A sends F a text, F times M out and keeps 3 texts for it, and leaves the group: what F's instance keeps
 *   must count 0 bytes then.
 *
 * Without the change M gets only what was sent once it came back: F let go of text 1 when it timed M out
 * (gcc_peer_cleanup() frees the send array of a peer deleted at its timeout) and never sent M what came after.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#else
#include <netinet/in.h>
#include <sys/socket.h>
#endif

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/friend_connection.h"
#include "../toxcore/group_chats.h"
#include "../toxcore/group_common.h"
#include "../toxcore/group_connection.h"
#include "../toxcore/Messenger.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "../toxcore/tox_struct.h"
#include "../toxcore/util.h"
#include "check_compat.h"

#define SLOTS 2
#define MAX_EVENTS 1200
#define NAME_SIZE 24

typedef struct Event {
    uint8_t slot;
    char name[NAME_SIZE];
} Event;

typedef struct State {
    uint32_t group_number[SLOTS];
    bool group_set[SLOTS];
    uint32_t timeouts[SLOTS];  /* peers this tox timed out in each group */
    uint32_t event_count;
    uint32_t events_lost;      /* past MAX_EVENTS */
    Event events[MAX_EVENTS];  /* the texts and the custom packets this tox got, in the order they came */
} State;

#include "auto_test_support.h"

#define NICK_F "founder-f"
#define NICK_A "member-a"
#define NICK_M "member-m"

#define TOX_F 0
#define TOX_A 1
#define TOX_M 2
#define TOXES 3

/* Iterations of 200 ms of tox time. */
#define MAX_WAIT 1500
#define AWAY_BEFORE_TEXT 10
#define AWAY_AFTER_TIMEOUT 50
#define AFTER_WAIT 50

#define COUNT_TEXTS 205
#define COUNT_KEPT 200

static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};

static uint8_t keys[SLOTS][TOXES][ENC_PUBLIC_KEY_SIZE];
static uint32_t now_iter;
static uint64_t away_from;
static uint32_t timeouts_at_away[SLOTS][TOXES];  /* the timeouts of each tox when M went away */

/* The Network's sockaddr, as network.c lays it out. */
struct Network_Addr {
    struct sockaddr_storage addr;
    size_t size;
};

/* While M is away, every datagram to its port is lost on the way; while drop_from_port is set, so is every datagram
 * from that port to drop_to_port. */
static uint16_t away_port;
static bool away;
static uint16_t drop_from_port;
static uint16_t drop_to_port;
static uint32_t lost_on_the_way;
static uint32_t lost_from;
static Network_Funcs away_funcs;
static Network away_network;
static Tox_System away_system;

static uint16_t sockaddr_port(const struct sockaddr_storage *addr)
{
    if (addr->ss_family == AF_INET) {
        return ntohs(((const struct sockaddr_in *)(const void *)addr)->sin_port);
    }

    if (addr->ss_family == AF_INET6) {
        return ntohs(((const struct sockaddr_in6 *)(const void *)addr)->sin6_port);
    }

    return 0;
}

static uint16_t socket_port(int sock)
{
    struct sockaddr_storage addr;
    memset(&addr, 0, sizeof(addr));
#ifdef _WIN32
    int length = sizeof(addr);

    if (getsockname((SOCKET)sock, (struct sockaddr *)(void *)&addr, &length) != 0) {
        return 0;
    }

#else
    socklen_t length = sizeof(addr);

    if (getsockname(sock, (struct sockaddr *)(void *)&addr, &length) != 0) {
        return 0;
    }

#endif
    return sockaddr_port(&addr);
}

static int away_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    const uint16_t to = sockaddr_port(&addr->addr);

    if (away && to == away_port) {
        ++lost_on_the_way;
        return (int)len;  /* as if it went out and was lost on the way */
    }

    if (drop_from_port != 0 && to == drop_to_port && socket_port(sock) == drop_from_port) {
        ++lost_from;
        return (int)len;
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static double tox_seconds(void)
{
    return now_iter * (ITERATION_INTERVAL / 1000.0);
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, TOXES, ITERATION_INTERVAL);
    ++now_iter;
}

static void iterate_for(AutoTox *autotoxes, uint32_t iterations)
{
    for (uint32_t i = 0; i < iterations; ++i) {
        iterate(autotoxes);
    }
}

static int slot_of(const State *state, uint32_t group_number)
{
    for (int slot = 0; slot < SLOTS; ++slot) {
        if (state->group_set[slot] && state->group_number[slot] == group_number) {
            return slot;
        }
    }

    return -1;
}

static void add_event(AutoTox *autotox, int slot, const char *name, size_t length)
{
    State *state = (State *)autotox->state;

    if (state->event_count >= MAX_EVENTS) {
        ++state->events_lost;
        return;
    }

    Event *event = &state->events[state->event_count];
    ++state->event_count;
    event->slot = (uint8_t)slot;
    const size_t kept = length < NAME_SIZE - 1 ? length : NAME_SIZE - 1;
    memcpy(event->name, name, kept);
    event->name[kept] = '\0';
}

static void on_invite(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    const char *nick = autotox->index == TOX_A ? NICK_A : NICK_M;

    /* The groups are named "away-0" and "away-1", by their slot. */
    ck_assert(group_name_length > 0);
    const int slot = group_name[group_name_length - 1] - '0';
    ck_assert_msg(slot >= 0 && slot < SLOTS, "an invite to a group of no slot");

    Tox_Err_Group_Invite_Accept err;
    const uint32_t group_number = tox_group_invite_accept(tox, friend_number, invite_data, length,
                                  (const uint8_t *)nick, strlen(nick), nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox %u: tox_group_invite_accept failed: error %d",
                  autotox->index, err);
    state->group_number[slot] = group_number;
    state->group_set[slot] = true;
}

static void on_peer_exit(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type,
                         const uint8_t *name, size_t name_length, const uint8_t *part_message, size_t length,
                         void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    const int slot = slot_of(state, group_number);

    if (exit_type == TOX_GROUP_EXIT_TYPE_TIMEOUT && slot >= 0) {
        ++state->timeouts[slot];
    }

    printf("   t=%6.1fs tox %u: %.*s left group %d (exit type %d)\n", tox_seconds(), autotox->index,
           (int)name_length, (const char *)name, slot, exit_type);
}

static void on_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                       const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    add_event(autotox, slot_of((const State *)autotox->state, group_number), (const char *)message, length);
}

/* A custom packet of the test is the client's header (the magic, a version, an id) and a tag in ASCII: it is kept as
 * "pkt:" and its tag. A 02 6F of the moderation is kept as "pkt:026f", and any other packet as "pkt:other". */
static void on_custom_packet(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data, size_t length,
                             void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    const int slot = slot_of((const State *)autotox->state, group_number);
    char name[NAME_SIZE];

    if (length < sizeof(khandaq_magic) + 2 || memcmp(data, khandaq_magic, sizeof(khandaq_magic)) != 0) {
        snprintf(name, sizeof(name), "pkt:other");
    } else if (data[6] == 0x02 && data[7] == 0x6F) {
        snprintf(name, sizeof(name), "pkt:026f");
    } else {
        const size_t tag = length - 8 < NAME_SIZE - 5 ? length - 8 : NAME_SIZE - 5;
        snprintf(name, sizeof(name), "pkt:%.*s", (int)tag, (const char *)(data + 8));
    }

    add_event(autotox, slot, name, strlen(name));
}

static GC_Chat *chat_of(const AutoTox *autotox, int slot)
{
    const State *state = (const State *)autotox->state;

    if (!state->group_set[slot]) {
        return nullptr;
    }

    return gc_get_group(autotox->tox->m->group_handler, state->group_number[slot]);
}

/** The connection of `autotox` to the peer with `peer_key` in the group of `slot`; null if it does not hold it. */
static GC_Connection *connection_to(const AutoTox *autotox, int slot, const uint8_t *peer_key)
{
    const GC_Chat *chat = chat_of(autotox, slot);

    if (chat == nullptr) {
        return nullptr;
    }

    const int peer_number = get_peer_number_of_enc_pk(chat, peer_key, false);

    if (peer_number <= 0) {
        return nullptr;
    }

    return get_gc_connection(chat, peer_number);
}

static bool holds(const AutoTox *autotoxes, int slot, int x, int y)
{
    const GC_Connection *gconn = connection_to(&autotoxes[x], slot, keys[slot][y]);
    return gconn != nullptr && gconn->handshaked && gconn->confirmed;
}

static bool all_hold(const AutoTox *autotoxes, int slot)
{
    for (int x = 0; x < TOXES; ++x) {
        for (int y = 0; y < TOXES; ++y) {
            if (x != y && !holds(autotoxes, slot, x, y)) {
                return false;
            }
        }
    }

    return true;
}

static void wait_all_hold(AutoTox *autotoxes, int slot, const char *scenario)
{
    for (uint32_t i = 0; !all_hold(autotoxes, slot); ++i) {
        ck_assert_msg(i < MAX_WAIT, "%s: the three toxes do not all hold each other in group %d", scenario, slot);
        iterate(autotoxes);
    }
}

/** Whether the friend connection of `self` to `friend_tox` is direct, at an address the group can take. */
static bool friend_is_direct(const AutoTox *autotoxes, int self, int friend_tox)
{
    uint8_t friend_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_public_key(autotoxes[friend_tox].tox, friend_key);
    const uint32_t friend_number = tox_friend_by_public_key(autotoxes[self].tox, friend_key, nullptr);

    if (friend_number == UINT32_MAX
            || tox_friend_get_connection_status(autotoxes[self].tox, friend_number, nullptr) != TOX_CONNECTION_UDP) {
        return false;
    }

    /* The address an invite gives the group connection (copy_friend_ip_port_to_gconn() in group_chats.c). */
    const Messenger *m = autotoxes[self].tox->m;
    const Friend_Conn *connection = get_conn(m->fr_c, m->friendlist[friend_number].friendcon_id);
    return connection != nullptr && ipport_isset(friend_conn_get_dht_ip_port(connection));
}

static uint32_t friend_number_of(const AutoTox *autotoxes, int self, int friend_tox)
{
    uint8_t friend_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_public_key(autotoxes[friend_tox].tox, friend_key);
    Tox_Err_Friend_By_Public_Key err;
    const uint32_t friend_number = tox_friend_by_public_key(autotoxes[self].tox, friend_key, &err);
    ck_assert_msg(err == TOX_ERR_FRIEND_BY_PUBLIC_KEY_OK, "tox %d does not have tox %d as a friend", self,
                  friend_tox);
    return friend_number;
}

static void make_group(AutoTox *autotoxes, int slot)
{
    State *f = (State *)autotoxes[TOX_F].state;

    for (uint32_t i = 0; !friend_is_direct(autotoxes, TOX_F, TOX_A) || !friend_is_direct(autotoxes, TOX_F, TOX_M)
            || !friend_is_direct(autotoxes, TOX_A, TOX_F) || !friend_is_direct(autotoxes, TOX_M, TOX_F); ++i) {
        ck_assert_msg(i < MAX_WAIT, "the friend connections of F never went direct");
        iterate(autotoxes);
    }

    char group_name[8];
    snprintf(group_name, sizeof(group_name), "away-%d", slot);
    Tox_Err_Group_New err_new;
    f->group_number[slot] = tox_group_new(autotoxes[TOX_F].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                          (const uint8_t *)group_name, strlen(group_name),
                                          (const uint8_t *)NICK_F, sizeof(NICK_F) - 1, &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);
    f->group_set[slot] = true;

    const int members[2] = {TOX_A, TOX_M};

    for (int k = 0; k < 2; ++k) {
        const uint32_t friend_number = friend_number_of(autotoxes, TOX_F, members[k]);
        Tox_Err_Group_Invite_Friend err_invite;
        tox_group_invite_friend(autotoxes[TOX_F].tox, f->group_number[slot], friend_number, &err_invite);
        ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d",
                      err_invite);
    }

    const State *a = (const State *)autotoxes[TOX_A].state;
    const State *m = (const State *)autotoxes[TOX_M].state;

    for (uint32_t i = 0; !a->group_set[slot] || !m->group_set[slot]; ++i) {
        ck_assert_msg(i < MAX_WAIT, "A or M never got the invite to group %d", slot);
        iterate(autotoxes);
    }

    for (int x = 0; x < TOXES; ++x) {
        const State *state = (const State *)autotoxes[x].state;
        Tox_Err_Group_Self_Query err;
        tox_group_self_get_public_key(autotoxes[x].tox, state->group_number[slot], keys[slot][x], &err);
        ck_assert_msg(err == TOX_ERR_GROUP_SELF_QUERY_OK, "tox_group_self_get_public_key failed: error %d", err);
    }

    wait_all_hold(autotoxes, slot, "join");
    printf("   t=%6.1fs F, A and M hold each other in group %d, handshaked and confirmed\n", tox_seconds(), slot);
}

static void leave_group(AutoTox *autotoxes, int x, int slot)
{
    State *state = (State *)autotoxes[x].state;
    Tox_Err_Group_Leave err;
    tox_group_leave(autotoxes[x].tox, state->group_number[slot], nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_LEAVE_OK, "tox %d could not leave group %d: error %d", x, slot, err);
    state->group_set[slot] = false;
}

static void send_text(AutoTox *autotoxes, int x, int slot, const char *text)
{
    const State *state = (const State *)autotoxes[x].state;
    Tox_Err_Group_Send_Message err;
    uint32_t message_id = 0;
    const bool taken = tox_group_send_message(autotoxes[x].tox, state->group_number[slot], TOX_MESSAGE_TYPE_NORMAL,
                       (const uint8_t *)text, strlen(text), &message_id, &err);
    ck_assert_msg(taken, "toxcore did not take %s: error %d", text, err);
}

static void send_raw(AutoTox *autotoxes, int x, int slot, const uint8_t *data, size_t length)
{
    const State *state = (const State *)autotoxes[x].state;
    Tox_Err_Group_Send_Custom_Packet err;
    const bool taken = tox_group_send_custom_packet(autotoxes[x].tox, state->group_number[slot], true, data, length,
                       &err);
    ck_assert_msg(taken, "toxcore did not take a custom packet of %u bytes: error %d", (unsigned)length, err);
}

/** Sends a lossless custom packet of the client's header, version `version` and id `id`, with `tag` after it. */
static void send_kq_packet(AutoTox *autotoxes, int x, int slot, uint8_t version, uint8_t id, const char *tag)
{
    uint8_t data[64];
    memcpy(data, khandaq_magic, sizeof(khandaq_magic));
    data[6] = version;
    data[7] = id;
    const size_t tag_length = strlen(tag);
    ck_assert(8 + tag_length <= sizeof(data));
    memcpy(data + 8, tag, tag_length);
    send_raw(autotoxes, x, slot, data, 8 + tag_length);
}

#define MOD_HEADER 10
#define MOD_ENTRY 74

/** Writes an entry of a 02 6F (GROUP-MODERATION.md rule 18) at `entry`. */
static void write_entry(uint8_t *entry, uint8_t kind, const uint8_t *key, uint64_t at, uint8_t anchor_kind)
{
    memset(entry, 0, MOD_ENTRY);
    entry[0] = kind;

    if (key != nullptr) {
        memcpy(entry + 1, key, ENC_PUBLIC_KEY_SIZE);
    }

    for (int b = 0; b < 8; ++b) {
        entry[33 + b] = (uint8_t)(at >> (56 - 8 * b));
    }

    entry[41] = anchor_kind;

    if (anchor_kind != 0) {
        entry[42] = 0x12;  /* an id of a text, or the first byte of a file id */
    }
}

/** Sends a 02 6F of `length` bytes: the flags `flags`, `count` in its byte of n, and `entries` after its header. */
static void send_moderation(AutoTox *autotoxes, int x, int slot, uint8_t flags, uint8_t count,
                            const uint8_t *entries, size_t length)
{
    uint8_t *data = (uint8_t *)calloc(1, length > MOD_HEADER ? length : MOD_HEADER);
    ck_assert(data != nullptr);
    memcpy(data, khandaq_magic, sizeof(khandaq_magic));
    data[6] = 0x02;
    data[7] = 0x6F;

    if (length > 8) {
        data[8] = flags;
    }

    if (length > 9) {
        data[9] = count;
    }

    if (length > MOD_HEADER && entries != nullptr) {
        memcpy(data + MOD_HEADER, entries, length - MOD_HEADER);
    }

    send_raw(autotoxes, x, slot, data, length);
    free(data);
}

#define BAN_AT 1798243200ULL  /* 2026-12-26, in Unix seconds */

static void send_ban(AutoTox *autotoxes, int x, int slot, const uint8_t *key)
{
    uint8_t entry[MOD_ENTRY];
    write_entry(entry, 0x01, key, BAN_AT, 0);
    send_moderation(autotoxes, x, slot, 0x01, 1, entry, MOD_HEADER + MOD_ENTRY);
}

/** F sends 02 6F packets that name M's key in every broken way, and others that are whole but ban nobody. */
static void send_malformed(AutoTox *autotoxes, int slot)
{
    const uint8_t *key = keys[slot][TOX_M];
    uint8_t entries[19 * MOD_ENTRY];

    for (int k = 0; k < 19; ++k) {
        write_entry(entries + k * MOD_ENTRY, 0x01, key, BAN_AT, 0);
    }

    send_moderation(autotoxes, TOX_F, slot, 0x01, 0, nullptr, 9);                             /* no byte of n */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 19, entries, MOD_HEADER + 19 * MOD_ENTRY);  /* n over 18 */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entries, MOD_HEADER + MOD_ENTRY - 1);    /* a byte short */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 2, entries, MOD_HEADER + MOD_ENTRY);        /* n 2, one entry */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 255, entries, MOD_HEADER + MOD_ENTRY);      /* n 255 */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entries, MOD_HEADER + 2 * MOD_ENTRY);    /* one too many */

    uint8_t entry[MOD_ENTRY];
    const uint8_t kinds[4] = {0x02, 0x03, 0x05, 0x00};  /* an unban, a purge, a later kind, no kind */

    for (int k = 0; k < 4; ++k) {
        write_entry(entry, kinds[k], key, BAN_AT, 0);
        send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entry, sizeof(entry) + MOD_HEADER);
    }

    write_entry(entry, 0x04, key, BAN_AT, 0x01);  /* a deletion of one of M's texts */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entry, sizeof(entry) + MOD_HEADER);
    write_entry(entry, 0x01, key, 0, 0);          /* a ban at 0 */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entry, sizeof(entry) + MOD_HEADER);
    write_entry(entry, 0x01, key, BAN_AT, 0x01);  /* a ban with an anchor */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entry, sizeof(entry) + MOD_HEADER);
    write_entry(entry, 0x01, nullptr, BAN_AT, 0); /* a ban of a key of zeros */
    send_moderation(autotoxes, TOX_F, slot, 0x01, 1, entry, sizeof(entry) + MOD_HEADER);

    /* A whole ban of M, with the version byte 01: packet 01 6F, which is not the moderation. */
    uint8_t other[MOD_HEADER + MOD_ENTRY];
    memcpy(other, khandaq_magic, sizeof(khandaq_magic));
    other[6] = 0x01;
    other[7] = 0x6F;
    other[8] = 0x01;
    other[9] = 1;
    write_entry(other + MOD_HEADER, 0x01, key, BAN_AT, 0);
    send_raw(autotoxes, TOX_F, slot, other, sizeof(other));
}

static void go_away(AutoTox *autotoxes)
{
    Tox_Err_Get_Port err;
    away_port = tox_self_get_udp_port(autotoxes[TOX_M].tox, &err);
    ck_assert(err == TOX_ERR_GET_PORT_OK);
    away_from = autotoxes[TOX_F].clock;
    lost_on_the_way = 0;

    for (int slot = 0; slot < SLOTS; ++slot) {
        for (int x = 0; x < TOXES; ++x) {
            timeouts_at_away[slot][x] = ((const State *)autotoxes[x].state)->timeouts[slot];
        }
    }

    away = true;
    autotoxes[TOX_M].alive = false;
    printf("   t=%6.1fs M goes away\n", tox_seconds());
}

static void come_back(AutoTox *autotoxes, bool jump)
{
    const uint64_t away_ms = autotoxes[TOX_F].clock - away_from;

    if (jump) {
        autotoxes[TOX_M].clock += away_ms;
    }

    away = false;
    drop_from_port = 0;
    autotoxes[TOX_M].alive = true;
    printf("   t=%6.1fs M comes back after %.1f s away, its clock %s; %u datagrams to it were lost\n", tox_seconds(),
           away_ms / 1000.0, jump ? "counting them" : "as it was", lost_on_the_way);
    ck_assert_msg(lost_on_the_way > 0, "no datagram to M was lost: M was not away");
}

/** Waits until each tox of `who` (bits by tox) has timed a peer out in the group of `slot` since M went away. */
static void wait_timeouts(AutoTox *autotoxes, int slot, unsigned who, const char *scenario)
{
    for (uint32_t i = 0;; ++i) {
        bool all = true;

        for (int x = 0; x < TOXES; ++x) {
            if ((who & (1u << x)) != 0
                    && ((const State *)autotoxes[x].state)->timeouts[slot] == timeouts_at_away[slot][x]) {
                all = false;
            }
        }

        if (all) {
            break;
        }

        ck_assert_msg(i < MAX_WAIT, "%s: M was never timed out in group %d", scenario, slot);
        iterate(autotoxes);
    }

    printf("   t=%6.1fs M is timed out in group %d\n", tox_seconds(), slot);
}

static void wait_met_again(AutoTox *autotoxes, int slot, const char *scenario)
{
    for (uint32_t i = 0; !holds(autotoxes, slot, TOX_F, TOX_M) || !holds(autotoxes, slot, TOX_M, TOX_F)
            || !holds(autotoxes, slot, TOX_A, TOX_M) || !holds(autotoxes, slot, TOX_M, TOX_A); ++i) {
        ck_assert_msg(i < MAX_WAIT, "%s: M never met F and A again in group %d", scenario, slot);
        iterate(autotoxes);
    }

    printf("   t=%6.1fs M holds F and A again in group %d, and they hold it\n", tox_seconds(), slot);
}

static uint32_t copies(const State *state, int slot, const char *name)
{
    uint32_t count = 0;

    for (uint32_t e = 0; e < state->event_count; ++e) {
        if (state->events[e].slot == slot && strcmp(state->events[e].name, name) == 0) {
            ++count;
        }
    }

    return count;
}

static void wait_got(AutoTox *autotoxes, int x, int slot, const char *name, const char *scenario)
{
    for (uint32_t i = 0; copies((const State *)autotoxes[x].state, slot, name) == 0; ++i) {
        ck_assert_msg(i < MAX_WAIT, "%s: tox %d never got %s", scenario, x, name);
        iterate(autotoxes);
    }
}

static bool starts_with(const char *name, const char *prefix)
{
    return strncmp(name, prefix, strlen(prefix)) == 0;
}

/** Whether what `x` got in the group of `slot` among the names that start with `prefix` and are not in `skip` is
 * `expected`, in that order. */
static bool got_exactly(const AutoTox *autotoxes, int x, int slot, const char *prefix, const char *const *expected,
                        uint32_t count, const char *const *skip, uint32_t skip_count)
{
    const State *state = (const State *)autotoxes[x].state;
    uint32_t next = 0;
    bool ok = state->events_lost == 0;

    printf("   tox %d got, in group %d:", x, slot);

    for (uint32_t e = 0; e < state->event_count; ++e) {
        const Event *event = &state->events[e];

        if (event->slot != slot || !starts_with(event->name, prefix)) {
            continue;
        }

        bool skipped = false;

        for (uint32_t s = 0; s < skip_count; ++s) {
            skipped = skipped || strcmp(event->name, skip[s]) == 0;
        }

        if (skipped) {
            continue;
        }

        if (count <= 40) {
            printf(" %s", event->name);
        }

        if (next < count && strcmp(event->name, expected[next]) == 0) {
            ++next;
        } else {
            ok = false;
        }
    }

    if (count > 40) {
        printf(" %u of the %u expected, in order", next, count);
    }

    printf("\n");
    return ok && next == count;
}

static bool got_each_once(const AutoTox *autotoxes, int x, int slot, const char *const *expected, uint32_t count)
{
    const State *state = (const State *)autotoxes[x].state;
    bool ok = true;

    for (uint32_t k = 0; k < count; ++k) {
        const uint32_t n = copies(state, slot, expected[k]);

        if (n != 1) {
            printf("   tox %d got %s %u times in group %d\n", x, expected[k], n, slot);
            ok = false;
        }
    }

    return ok;
}

typedef bool scenario_cb(AutoTox *autotoxes, const char *name);

/* jump and frozen */
static bool run_away(AutoTox *autotoxes, const char *name, bool jump)
{
    char t1[NAME_SIZE], t2[NAME_SIZE], t3[NAME_SIZE], edit[NAME_SIZE], react[NAME_SIZE], map[NAME_SIZE];
    char chunk[NAME_SIZE], odd[NAME_SIZE];
    char p_edit[NAME_SIZE], p_react[NAME_SIZE], p_map[NAME_SIZE], p_chunk[NAME_SIZE], p_odd[NAME_SIZE];
    snprintf(t1, sizeof(t1), "%s-1", name);
    snprintf(t2, sizeof(t2), "%s-2", name);
    snprintf(t3, sizeof(t3), "%s-3", name);
    snprintf(edit, sizeof(edit), "%s-edit", name);
    snprintf(react, sizeof(react), "%s-react", name);
    snprintf(map, sizeof(map), "%s-map", name);
    snprintf(chunk, sizeof(chunk), "%s-chunk", name);
    snprintf(odd, sizeof(odd), "%s-odd", name);
    snprintf(p_edit, sizeof(p_edit), "pkt:%s", edit);
    snprintf(p_react, sizeof(p_react), "pkt:%s", react);
    snprintf(p_map, sizeof(p_map), "pkt:%s", map);
    snprintf(p_chunk, sizeof(p_chunk), "pkt:%s", chunk);
    snprintf(p_odd, sizeof(p_odd), "pkt:%s", odd);

    go_away(autotoxes);
    iterate_for(autotoxes, AWAY_BEFORE_TEXT);
    ck_assert_msg(connection_to(&autotoxes[TOX_F], 0, keys[0][TOX_M]) != nullptr, "%s: F dropped M before text 1",
                  name);
    send_text(autotoxes, TOX_F, 0, t1);
    wait_timeouts(autotoxes, 0, 1u << TOX_F, name);
    send_text(autotoxes, TOX_F, 0, t2);
    send_kq_packet(autotoxes, TOX_F, 0, 0x01, 0x41, edit);
    send_kq_packet(autotoxes, TOX_F, 0, 0x01, 0x43, react);
    send_kq_packet(autotoxes, TOX_F, 0, 0x02, 0x6E, map);
    send_kq_packet(autotoxes, TOX_F, 0, 0x01, 0x13, chunk);
    send_kq_packet(autotoxes, TOX_F, 0, 0x01, 0x7F, odd);
    iterate_for(autotoxes, AWAY_AFTER_TIMEOUT);
    come_back(autotoxes, jump);
    wait_met_again(autotoxes, 0, name);
    send_text(autotoxes, TOX_F, 0, t3);
    wait_got(autotoxes, TOX_M, 0, t3, name);
    iterate_for(autotoxes, AFTER_WAIT);

    const char *const m_expected[6] = {t1, t2, p_edit, p_react, p_map, t3};
    const char *const a_expected[8] = {t1, t2, p_edit, p_react, p_map, p_chunk, p_odd, t3};
    char prefix[NAME_SIZE];
    snprintf(prefix, sizeof(prefix), "%s-", name);
    char pkt_prefix[NAME_SIZE];
    snprintf(pkt_prefix, sizeof(pkt_prefix), "pkt:%s-", name);
    /* Texts and packets of the scenario, in one order: the names that start with either prefix. */
    const State *m = (const State *)autotoxes[TOX_M].state;
    uint32_t next = 0;
    bool ok = m->events_lost == 0;
    printf("   M got:");

    for (uint32_t e = 0; e < m->event_count; ++e) {
        const Event *event = &m->events[e];

        if (event->slot != 0 || (!starts_with(event->name, prefix) && !starts_with(event->name, pkt_prefix))) {
            continue;
        }

        printf(" %s", event->name);

        if (next < 6 && strcmp(event->name, m_expected[next]) == 0) {
            ++next;
        } else {
            ok = false;
        }
    }

    printf("\n");
    ok = ok && next == 6;
    return got_each_once(autotoxes, TOX_A, 0, a_expected, 8) && ok;
}

static bool run_jump(AutoTox *autotoxes, const char *name)
{
    return run_away(autotoxes, name, true);
}

static bool run_frozen(AutoTox *autotoxes, const char *name)
{
    return run_away(autotoxes, name, false);
}

static bool run_acklost(AutoTox *autotoxes, const char *name)
{
    char t1[NAME_SIZE], t2[NAME_SIZE], t3[NAME_SIZE];
    snprintf(t1, sizeof(t1), "%s-1", name);
    snprintf(t2, sizeof(t2), "%s-2", name);
    snprintf(t3, sizeof(t3), "%s-3", name);

    Tox_Err_Get_Port err;
    drop_from_port = tox_self_get_udp_port(autotoxes[TOX_M].tox, &err);
    ck_assert(err == TOX_ERR_GET_PORT_OK);
    drop_to_port = tox_self_get_udp_port(autotoxes[TOX_F].tox, &err);
    ck_assert(err == TOX_ERR_GET_PORT_OK);
    lost_from = 0;
    send_text(autotoxes, TOX_F, 0, t1);
    wait_got(autotoxes, TOX_M, 0, t1, name);
    iterate_for(autotoxes, 5);  /* M acknowledges text 1, and the acknowledgement is lost */
    ck_assert_msg(lost_from > 0, "%s: nothing of M to F was lost", name);
    go_away(autotoxes);
    wait_timeouts(autotoxes, 0, 1u << TOX_F, name);
    send_text(autotoxes, TOX_F, 0, t2);
    iterate_for(autotoxes, AWAY_AFTER_TIMEOUT);
    come_back(autotoxes, true);
    wait_met_again(autotoxes, 0, name);
    send_text(autotoxes, TOX_F, 0, t3);
    wait_got(autotoxes, TOX_M, 0, t3, name);
    iterate_for(autotoxes, AFTER_WAIT);

    char prefix[NAME_SIZE];
    snprintf(prefix, sizeof(prefix), "%s-", name);
    const char *const expected[3] = {t1, t2, t3};
    const bool m_ok = got_exactly(autotoxes, TOX_M, 0, prefix, expected, 3, nullptr, 0);
    return got_each_once(autotoxes, TOX_A, 0, expected, 3) && m_ok;
}

typedef enum Ban_Kind {
    BAN_LATE,       /* by F, once F and A timed M out */
    BAN_EARLY,      /* by F, while F and A still hold M */
    BAN_BY_MEMBER,  /* by A, once F and A timed M out */
    BAN_MALFORMED,  /* broken ones by F, once F and A timed M out */
} Ban_Kind;

static bool run_ban(AutoTox *autotoxes, const char *name, Ban_Kind kind)
{
    char t1[NAME_SIZE], t2a[NAME_SIZE], t2[NAME_SIZE], t3[NAME_SIZE];
    snprintf(t1, sizeof(t1), "%s-1", name);
    snprintf(t2a, sizeof(t2a), "%s-2a", name);
    snprintf(t2, sizeof(t2), "%s-2", name);
    snprintf(t3, sizeof(t3), "%s-3", name);

    go_away(autotoxes);
    iterate_for(autotoxes, AWAY_BEFORE_TEXT);
    ck_assert_msg(connection_to(&autotoxes[TOX_F], 0, keys[0][TOX_M]) != nullptr
                  && connection_to(&autotoxes[TOX_A], 0, keys[0][TOX_M]) != nullptr,
                  "%s: M was dropped before text 1", name);
    send_text(autotoxes, TOX_F, 0, t1);
    send_text(autotoxes, TOX_A, 0, t2a);

    if (kind == BAN_EARLY) {
        iterate_for(autotoxes, 10);
        ck_assert_msg(connection_to(&autotoxes[TOX_F], 0, keys[0][TOX_M]) != nullptr
                      && connection_to(&autotoxes[TOX_A], 0, keys[0][TOX_M]) != nullptr,
                      "%s: M was dropped before the ban", name);
        send_ban(autotoxes, TOX_F, 0, keys[0][TOX_M]);
        printf("   t=%6.1fs F bans M, which F and A still hold\n", tox_seconds());
    }

    wait_timeouts(autotoxes, 0, (1u << TOX_F) | (1u << TOX_A), name);
    send_text(autotoxes, TOX_F, 0, t2);

    if (kind == BAN_LATE) {
        send_ban(autotoxes, TOX_F, 0, keys[0][TOX_M]);
        printf("   t=%6.1fs F bans M, which F and A timed out\n", tox_seconds());
    } else if (kind == BAN_BY_MEMBER) {
        send_ban(autotoxes, TOX_A, 0, keys[0][TOX_M]);
        printf("   t=%6.1fs A, a member, bans M\n", tox_seconds());
    } else if (kind == BAN_MALFORMED) {
        send_malformed(autotoxes, 0);
        printf("   t=%6.1fs F sent broken 02 6F packets that name M\n", tox_seconds());
    }

    iterate_for(autotoxes, AWAY_AFTER_TIMEOUT);
    come_back(autotoxes, true);
    wait_met_again(autotoxes, 0, name);
    send_text(autotoxes, TOX_F, 0, t3);
    wait_got(autotoxes, TOX_M, 0, t3, name);

    /* A's text 2a may come after text 3: A and M meet again by a handshake of their own. */
    for (uint32_t i = 0; i < AFTER_WAIT || ((kind == BAN_BY_MEMBER || kind == BAN_MALFORMED)
                                            && copies((const State *)autotoxes[TOX_M].state, 0, t2a) == 0
                                            && i < 2 * AFTER_WAIT); ++i) {
        iterate(autotoxes);
    }

    char prefix[NAME_SIZE];
    snprintf(prefix, sizeof(prefix), "%s-", name);
    const char *const f_texts[3] = {t1, t2, t3};
    bool ok = got_each_once(autotoxes, TOX_A, 0, f_texts, 3);

    if (kind == BAN_LATE || kind == BAN_EARLY) {
        const char *const expected[1] = {t3};
        ok = got_exactly(autotoxes, TOX_M, 0, prefix, expected, 1, nullptr, 0) && ok;
    } else {
        const char *const skip[1] = {t2a};
        const char *const a_text[1] = {t2a};
        ok = got_exactly(autotoxes, TOX_M, 0, prefix, f_texts, 3, skip, 1) && ok;
        ok = got_each_once(autotoxes, TOX_M, 0, a_text, 1) && ok;
    }

    return ok;
}

static bool run_ban_late(AutoTox *autotoxes, const char *name)
{
    return run_ban(autotoxes, name, BAN_LATE);
}

static bool run_ban_early(AutoTox *autotoxes, const char *name)
{
    return run_ban(autotoxes, name, BAN_EARLY);
}

static bool run_fakeban(AutoTox *autotoxes, const char *name)
{
    return run_ban(autotoxes, name, BAN_BY_MEMBER);
}

static bool run_malformed(AutoTox *autotoxes, const char *name)
{
    return run_ban(autotoxes, name, BAN_MALFORMED);
}

/** The length of a text of the test as toxcore keeps its packet: the type of the broadcast, the message id, the text
 * (make_gc_broadcast_header(), gc_send_message()). */
#define KEPT_TEXT_LENGTH(text_length) (1 + GC_MESSAGE_PSEUDO_ID_SIZE + (text_length))

static bool run_cap(AutoTox *autotoxes, const char *name)
{
    make_group(autotoxes, 1);
    /* Equal lengths, so that the limit falls between the third and the fourth. */
    const char *const sent[6] = {"cap-g1a", "cap-g2a", "cap-g1b", "cap-g2b", "cap-g1c", "cap-g2c"};
    const int slots[6] = {0, 1, 0, 1, 0, 1};

#ifdef GC_AWAY_TEXTS_INSTANCE_BYTES
    GC_Session *session = autotoxes[TOX_F].tox->m->group_handler;
    session->away_texts.most = 3 * KEPT_TEXT_LENGTH(7) + KEPT_TEXT_LENGTH(7) / 2;
    printf("   F keeps at most %u bytes for members away\n", session->away_texts.most);
#else
    printf("   toxcore keeps nothing for members away: no limit to lower\n");
#endif

    go_away(autotoxes);
    wait_timeouts(autotoxes, 0, 1u << TOX_F, name);
    wait_timeouts(autotoxes, 1, 1u << TOX_F, name);

    for (int k = 0; k < 6; ++k) {
        send_text(autotoxes, TOX_F, slots[k], sent[k]);
    }

    iterate_for(autotoxes, AWAY_AFTER_TIMEOUT);
    come_back(autotoxes, true);
    wait_met_again(autotoxes, 0, name);
    wait_met_again(autotoxes, 1, name);
    send_text(autotoxes, TOX_F, 0, "cap-g1-end");
    send_text(autotoxes, TOX_F, 1, "cap-g2-end");
    wait_got(autotoxes, TOX_M, 0, "cap-g1-end", name);
    wait_got(autotoxes, TOX_M, 1, "cap-g2-end", name);
    iterate_for(autotoxes, AFTER_WAIT);

#ifdef GC_AWAY_TEXTS_INSTANCE_BYTES
    session->away_texts.most = GC_AWAY_TEXTS_INSTANCE_BYTES;
#endif

    const char *const g1[3] = {"cap-g1a", "cap-g1b", "cap-g1-end"};
    const char *const g2[2] = {"cap-g2a", "cap-g2-end"};
    bool ok = got_exactly(autotoxes, TOX_M, 0, "cap-", g1, 3, nullptr, 0);
    ok = got_exactly(autotoxes, TOX_M, 1, "cap-", g2, 2, nullptr, 0) && ok;

    for (int x = 0; x < TOXES; ++x) {
        leave_group(autotoxes, x, 1);
    }

    return ok;
}

static bool run_count(AutoTox *autotoxes, const char *name)
{
    static char names[COUNT_TEXTS + 1][NAME_SIZE];
    const char *expected[COUNT_KEPT + 1];

    for (int k = 0; k < COUNT_TEXTS; ++k) {
        snprintf(names[k], sizeof(names[k]), "%s-%03d", name, k + 1);
    }

    snprintf(names[COUNT_TEXTS], sizeof(names[COUNT_TEXTS]), "%s-end", name);

    go_away(autotoxes);
    wait_timeouts(autotoxes, 0, 1u << TOX_F, name);

    for (int k = 0; k < COUNT_TEXTS; ++k) {
        send_text(autotoxes, TOX_F, 0, names[k]);
    }

    iterate_for(autotoxes, AWAY_AFTER_TIMEOUT);
    come_back(autotoxes, true);
    wait_met_again(autotoxes, 0, name);
    send_text(autotoxes, TOX_F, 0, names[COUNT_TEXTS]);
    wait_got(autotoxes, TOX_M, 0, names[COUNT_TEXTS], name);
    iterate_for(autotoxes, AFTER_WAIT);

    for (int k = 0; k < COUNT_KEPT; ++k) {
        expected[k] = names[k];
    }

    expected[COUNT_KEPT] = names[COUNT_TEXTS];
    char prefix[NAME_SIZE];
    snprintf(prefix, sizeof(prefix), "%s-", name);
    const char *a_expected[COUNT_TEXTS + 1];

    for (int k = 0; k <= COUNT_TEXTS; ++k) {
        a_expected[k] = names[k];
    }

    const bool m_ok = got_exactly(autotoxes, TOX_M, 0, prefix, expected, COUNT_KEPT + 1, nullptr, 0);
    return got_each_once(autotoxes, TOX_A, 0, a_expected, COUNT_TEXTS + 1) && m_ok;
}

static bool run_leave(AutoTox *autotoxes, const char *name)
{
    char t0[NAME_SIZE];
    snprintf(t0, sizeof(t0), "%s-0", name);
    send_text(autotoxes, TOX_A, 0, t0);
    wait_got(autotoxes, TOX_F, 0, t0, name);
    go_away(autotoxes);
    wait_timeouts(autotoxes, 0, 1u << TOX_F, name);

    for (int k = 1; k <= 3; ++k) {
        char text[NAME_SIZE];
        snprintf(text, sizeof(text), "%s-%d", name, k);
        send_text(autotoxes, TOX_F, 0, text);
    }

    iterate(autotoxes);

#ifdef GC_AWAY_TEXTS_INSTANCE_BYTES
    const GC_Session *session = autotoxes[TOX_F].tox->m->group_handler;
    const uint32_t kept = session->away_texts.used;
    leave_group(autotoxes, TOX_F, 0);
    iterate(autotoxes);
    const uint32_t after = session->away_texts.used;
    printf("   F kept %u bytes for M, and %u once it left the group\n", kept, after);
    return kept == 3 * KEPT_TEXT_LENGTH(strlen(t0)) && after == 0;
#else
    leave_group(autotoxes, TOX_F, 0);
    printf("   toxcore keeps nothing for members away: nothing to count\n");
    return false;
#endif
}

typedef struct Scenario {
    const char *name;
    scenario_cb *run;
} Scenario;

static const Scenario scenarios[] = {
    {"jump", run_jump},
    {"frozen", run_frozen},
    {"acklost", run_acklost},
    {"ban", run_ban_late},
    {"banearly", run_ban_early},
    {"fakeban", run_fakeban},
    {"malformed", run_malformed},
    {"cap", run_cap},
    {"count", run_count},
    {"leave", run_leave},  /* last: F leaves the group */
};

static void group_away_texts_test(AutoTox *autotoxes)
{
    for (int x = 0; x < TOXES; ++x) {
        tox_callback_group_peer_exit(autotoxes[x].tox, on_peer_exit);
        tox_callback_group_message(autotoxes[x].tox, on_message);
        tox_callback_group_custom_packet(autotoxes[x].tox, on_custom_packet);
    }

    tox_callback_group_invite(autotoxes[TOX_A].tox, on_invite);
    tox_callback_group_invite(autotoxes[TOX_M].tox, on_invite);

    make_group(autotoxes, 0);

    const char *only = getenv("GROUP_AWAY_TEXTS_SCENARIO");
    int failed = 0;
    int ran = 0;

    for (size_t sc = 0; sc < sizeof(scenarios) / sizeof(scenarios[0]); ++sc) {
        if (only != nullptr && strcmp(only, scenarios[sc].name) != 0) {
            continue;
        }

        ++ran;
        printf("== %s\n", scenarios[sc].name);
        wait_all_hold(autotoxes, 0, scenarios[sc].name);
        const bool ok = scenarios[sc].run(autotoxes, scenarios[sc].name);
        printf("%s: %s\n", scenarios[sc].name, ok ? "PASS" : "FAIL");

        if (!ok) {
            ++failed;
        }
    }

    ck_assert_msg(ran > 0, "no scenario is named %s", only);
    ck_assert_msg(failed == 0, "%d of %d scenarios failed", failed, ran);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);

    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    away_funcs = *system_ns->funcs;
    away_funcs.sendto = away_sendto;
    away_network.funcs = &away_funcs;
    away_network.obj = nullptr;
    away_system = tox_default_system();
    away_system.ns = &away_network;
    tox_options_set_operating_system(options, &away_system);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    run_auto_test(options, TOXES, group_away_texts_test, sizeof(State), &autotest_opts);

    tox_options_free(options);

    return 0;
}
