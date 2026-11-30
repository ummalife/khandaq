/* KHANDAQ (gc held broadcasts): a private message sent to a member around a new handshake reaches it, once.
 *
 * Inbox #75: a member left a group and came back; a few minutes later it sent another member a private message, which
 * its client showed as sent and the other never showed. Two toxes in one private group: tox 0 (B) founds it and
 * invites tox 1 (A). Every probe is a private message from A to B, sent by B's key as the iOS client does.
 *
 * Scenario "rejoin": A leaves and is invited again. Probe 1 goes the first moment toxcore takes it, before B has
 * confirmed the new A (B refused a broadcast from a peer it had not confirmed, after taking its message id, and so
 * acknowledged the next copy as a duplicate); probe 2 once B has A. Over UDP, probe 6 goes while the network refuses
 * every group datagram: toxcore holds it in the send array and sends it again by itself, so the send is no failure.
 *
 * Scenario "rehandshake": B times A out, as after a minute with nothing of A, and comes back through a new handshake,
 * which A, still holding B, takes on the connection it has. Probe 3 goes after B dropped A (A dropped its send array at
 * the new handshake), probe 4 the first moment A is handshaked again, probe 5 once B has A. With probe 3 A also sets a
 * new status and name, which B does not acknowledge either, and sets both again while its connection to B is not
 * handshaked: B has the last ones from A's peer info on the new connection, and never the old ones again (sent again
 * after the peer info, they set B back until a later peer info set it right).
 *
 * Every probe toxcore queued reaches B exactly once, and toxcore takes probe 6 at the first try.
 *
 * KHANDAQ (gc held broadcasts, custom packets): right after probe 3, A also sends B lossless custom packets with the
 * header of the Khandaq clients, of types that go again after a new handshake: a delivery receipt (private, 40 bytes),
 * a history key announce (to the group, 40 bytes), a file chunk (private, MAX_GC_CUSTOM_PACKET_SIZE bytes, 36
 * fragments) and an edit (to the group, 1151 bytes, the shortest that goes in fragments), then a private message that
 * goes in fragments too. Among them go a reaction (to the group) and a private packet without the magic of the header
 * (with the type of a receipt where the header has it), and after them a private message of
 * TOX_GROUP_MAX_MESSAGE_LENGTH bytes, which do not go again (unsent_packet_goes_again()). B must get each of the five
 * exactly once, byte for byte, from A, after probe 3 and in the order A sent them, and before probe 4, and never the
 * other three. A new handshake dropped all eight with the send array.
 *
 * GROUP_PRIVATE_WINDOW_RELAY=1: A and B meet only through a TCP relay run by a third tox (every group datagram over UDP
 * is dropped). GROUP_PRIVATE_WINDOW_SCENARIO=rejoin|rehandshake runs one scenario; GROUP_PRIVATE_WINDOW_TRACE=1 prints
 * both connections every second.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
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

#define MAX_PROBES 7

/* What A sends B right after probe 3, besides the probe, in this order (item_specs). */
typedef enum Item {
    ITEM_RECEIPT,
    ITEM_KEY_ANNOUNCE,
    ITEM_REACTION,
    ITEM_FILE_CHUNK,
    ITEM_EDIT,
    ITEM_FOREIGN,
    ITEM_LONG_PRIVATE_MESSAGE,
    ITEM_FULL_PRIVATE_MESSAGE,
    ITEMS,
} Item;

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint32_t joins;
    uint32_t exits;
    bool probe_seen[MAX_PROBES];
    uint32_t probe_callbacks[MAX_PROBES];
    uint32_t other_private;
    /* The old status and name of A this tox had once A had set the last ones. */
    uint32_t old_status_seen;
    uint32_t old_name_seen;
    /* What came from A in order: probes and items, each at the place of its first copy (from 1). */
    uint32_t arrivals;
    uint32_t probe_arrival[MAX_PROBES];
    uint32_t item_callbacks[ITEMS];
    uint32_t item_arrival[ITEMS];
    uint32_t item_wrong[ITEMS];  /* copies that came with other bytes, or not from A */
    uint32_t other_custom;
} State;

#include "auto_test_support.h"

#define GROUP_NAME "i75"
#define NICK_B "member-b"
#define NICK_A "member-a"

/* Iterations of 200 ms of tox time. */
#define MAX_WAIT 3000
#define AFTER_WAIT 300

static uint32_t now_iter;

/* The status and name A sets while B does not hold it, and the ones it sets last. */
#define OLD_STATUS TOX_USER_STATUS_AWAY
#define OLD_NAME "member-a-1"
#define LAST_STATUS TOX_USER_STATUS_BUSY
#define LAST_NAME "member-a-2"
static bool a_set_last;

static double tox_seconds(void)
{
    return now_iter * (ITERATION_INTERVAL / 1000.0);
}

typedef enum Item_Way {
    WAY_CUSTOM_PRIVATE,  /* tox_group_send_custom_private_packet() */
    WAY_CUSTOM_GROUP,    /* tox_group_send_custom_packet() */
    WAY_PRIVATE_MESSAGE, /* tox_group_send_private_message() */
} Item_Way;

typedef struct Item_Spec {
    const char *name;
    Item_Way way;
    size_t length;
    /* The version and packet id of the header of the Khandaq clients the item starts with; 0, 0 for none. */
    uint8_t version;
    uint8_t packet_id;
    /* Whether it goes again after a new handshake (unsent_packet_goes_again()). */
    bool goes_again;
} Item_Spec;

/* Longer than MAX_GC_PACKET_CHUNK_SIZE, toxcore sends a packet in fragments: a custom packet of 1151 bytes in three,
 * one of MAX_GC_CUSTOM_PACKET_SIZE bytes in 36, and a private message of TOX_GROUP_MAX_MESSAGE_LENGTH - 1 bytes (1373
 * as a broadcast) in three. One of TOX_GROUP_MAX_MESSAGE_LENGTH bytes does not go again: a peer whose
 * handle_gc_private_message() counts the message type in that limit refuses it, and takes nothing more from A for
 * 58 s. */
static const Item_Spec item_specs[ITEMS] = {
    {"delivery receipt 1/0x04, custom private, 40 bytes", WAY_CUSTOM_PRIVATE, 40, 0x01, 0x04, true},
    {"history key announce 2/0x50, custom group, 40 bytes", WAY_CUSTOM_GROUP, 40, 0x02, 0x50, true},
    {"reaction 1/0x43, custom group, 80 bytes", WAY_CUSTOM_GROUP, 80, 0x01, 0x43, false},
    {"file chunk 1/0x13, custom private, MAX_GC_CUSTOM_PACKET_SIZE bytes", WAY_CUSTOM_PRIVATE,
     MAX_GC_CUSTOM_PACKET_SIZE, 0x01, 0x13, true},
    {"edit 1/0x41, custom group, MAX_GC_PACKET_CHUNK_SIZE + 1 bytes", WAY_CUSTOM_GROUP, MAX_GC_PACKET_CHUNK_SIZE + 1,
     0x01, 0x41, true},
    {"custom private packet without the magic, 40 bytes", WAY_CUSTOM_PRIVATE, 40, 0, 0, false},
    {"private message, TOX_GROUP_MAX_MESSAGE_LENGTH - 1 bytes", WAY_PRIVATE_MESSAGE, TOX_GROUP_MAX_MESSAGE_LENGTH - 1,
     0, 0, true},
    {"private message, TOX_GROUP_MAX_MESSAGE_LENGTH bytes", WAY_PRIVATE_MESSAGE, TOX_GROUP_MAX_MESSAGE_LENGTH, 0, 0,
     false},
};

/* The header of the Khandaq clients: 6 bytes of magic, the version and the packet id. */
static const uint8_t khandaq_magic[6] = {0x66, 0x77, 0x88, 0x11, 0x34, 0x35};
#define KHANDAQ_HEADER_SIZE (sizeof(khandaq_magic) + 2)

/* A's group key, which B checks every item against. */
static uint8_t item_sender_key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];

static size_t item_header_size(Item item)
{
    return item_specs[item].version != 0 ? KHANDAQ_HEADER_SIZE : 0;
}

/** Byte `k` of item `item`: the header if it has one, then "KHQ", the item number, then letters. A custom packet
 * without the header has the version and packet id of a delivery receipt where the header has them, so that only the
 * magic tells it from one. */
static uint8_t item_byte(Item item, size_t k)
{
    static const char tag[] = "KHQ";

    if (item_specs[item].version != 0 && k < KHANDAQ_HEADER_SIZE) {
        if (k < sizeof(khandaq_magic)) {
            return khandaq_magic[k];
        }

        return k == sizeof(khandaq_magic) ? item_specs[item].version : item_specs[item].packet_id;
    }

    if (item_specs[item].version == 0 && item_specs[item].way != WAY_PRIVATE_MESSAGE
            && (k == sizeof(khandaq_magic) || k == sizeof(khandaq_magic) + 1)) {
        return k == sizeof(khandaq_magic) ? 0x01 : 0x04;
    }

    k -= item_header_size(item);

    if (k < 3) {
        return (uint8_t)tag[k];
    }

    if (k == 3) {
        return (uint8_t)('0' + item);
    }

    return (uint8_t)('a' + (k + item) % 26);
}

static void make_item(Item item, uint8_t *buf)
{
    for (size_t k = 0; k < item_specs[item].length; ++k) {
        buf[k] = item_byte(item, k);
    }
}

/** The item that `data`, which came the way `way`, names, or ITEMS if it names none that goes that way. */
static Item item_named(const uint8_t *data, size_t length, Item_Way way)
{
    const size_t header = length >= KHANDAQ_HEADER_SIZE && memcmp(data, khandaq_magic, sizeof(khandaq_magic)) == 0
                          ? KHANDAQ_HEADER_SIZE : 0;

    if (length < header + 4 || memcmp(data + header, "KHQ", 3) != 0) {
        return ITEMS;
    }

    const int item = data[header + 3] - '0';
    return item >= 0 && item < ITEMS && item_specs[item].way == way ? (Item)item : ITEMS;
}

/** B takes a copy of `item` from the peer `peer_id`. */
static void take_item(Tox *tox, State *state, uint32_t group_number, uint32_t peer_id, Item item,
                      const uint8_t *data, size_t length)
{
    bool right = length == item_specs[item].length;

    for (size_t k = 0; right && k < length; ++k) {
        right = data[k] == item_byte(item, k);
    }

    uint8_t peer_key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    Tox_Err_Group_Peer_Query err;
    tox_group_peer_get_public_key(tox, group_number, peer_id, peer_key, &err);
    right = right && err == TOX_ERR_GROUP_PEER_QUERY_OK && memcmp(peer_key, item_sender_key, sizeof(peer_key)) == 0;

    if (!right) {
        ++state->item_wrong[item];
    }

    if (state->item_callbacks[item]++ == 0) {
        state->item_arrival[item] = ++state->arrivals;
    }

    printf("   t=%6.1fs B: item %d (%s) from peer %u, %zu bytes%s\n", tox_seconds(), item, item_specs[item].name,
           peer_id, length, right ? "" : ", NOT the bytes A sent or not from A");
}

#ifndef VANILLA_NACL

typedef struct Probe {
    bool tried;
    bool taken;
    Tox_Err_Group_Send_Private_Message err;
    uint64_t message_id;
    uint32_t queued;
    double sent_at;
    char a_view[160];
    char b_view[160];
} Probe;

static Probe probes[MAX_PROBES];

static void on_invite(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    Tox_Err_Group_Invite_Accept err;
    const uint32_t group_number = tox_group_invite_accept(tox, friend_number, invite_data, length,
                                  (const uint8_t *)NICK_A, sizeof(NICK_A) - 1, nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox_group_invite_accept failed: error %d", err);
    state->group_number = group_number;
    state->group_set = true;
    printf("   t=%6.1fs tox %u accepted the invite: group %u\n", tox_seconds(), autotox->index, group_number);
}

static void on_peer_join(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->joins;
    printf("   t=%6.1fs tox %u: peer %u joined (confirmed)\n", tox_seconds(), autotox->index, peer_id);
}

static void on_peer_exit(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type,
                         const uint8_t *name, size_t name_length, const uint8_t *part_message, size_t length,
                         void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->exits;
    printf("   t=%6.1fs tox %u: peer %u left (exit type %d)\n", tox_seconds(), autotox->index, peer_id, exit_type);
}

static void on_private_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                               const uint8_t *message, size_t length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    int probe = -1;

    if (length == 7 && memcmp(message, "probe-", 6) == 0 && message[6] >= '0' && message[6] < '0' + MAX_PROBES) {
        probe = message[6] - '0';
    }

    const Item item = item_named(message, length, WAY_PRIVATE_MESSAGE);

    if (item != ITEMS) {
        take_item(tox, state, group_number, peer_id, item, message, length);
        return;
    }

    if (probe < 0) {
        ++state->other_private;
        return;
    }

    state->probe_seen[probe] = true;

    if (state->probe_callbacks[probe]++ == 0) {
        state->probe_arrival[probe] = ++state->arrivals;
    }

    printf("   t=%6.1fs tox %u: private message callback: probe %d from peer %u\n", tox_seconds(), autotox->index,
           probe, peer_id);
}

static void on_custom_private_packet(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data,
                                     size_t length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    const Item item = item_named(data, length, WAY_CUSTOM_PRIVATE);

    if (item == ITEMS) {
        ++state->other_custom;
        return;
    }

    take_item(tox, state, group_number, peer_id, item, data, length);
}

static void on_custom_packet(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *data, size_t length,
                             void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    const Item item = item_named(data, length, WAY_CUSTOM_GROUP);

    if (item == ITEMS) {
        ++state->other_custom;
        return;
    }

    take_item(tox, state, group_number, peer_id, item, data, length);
}

static void on_peer_status(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_User_Status status,
                           void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    if (a_set_last && status == OLD_STATUS) {
        ++state->old_status_seen;
        printf("   t=%6.1fs tox %u: peer %u has the old status again\n", tox_seconds(), autotox->index, peer_id);
    }
}

static void on_peer_name(Tox *tox, uint32_t group_number, uint32_t peer_id, const uint8_t *name, size_t length,
                         void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    if (a_set_last && length == sizeof(OLD_NAME) - 1 && memcmp(name, OLD_NAME, length) == 0) {
        ++state->old_name_seen;
        printf("   t=%6.1fs tox %u: peer %u has the old name again\n", tox_seconds(), autotox->index, peer_id);
    }
}

static GC_Chat *chat_of(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;

    if (!state->group_set) {
        return nullptr;
    }

    return gc_get_group(autotox->tox->m->group_handler, state->group_number);
}

/** The connection of `autotox` to the peer with `peer_key`; null if it does not hold the peer. */
static GC_Connection *connection_to(const AutoTox *autotox, const uint8_t *peer_key)
{
    const GC_Chat *chat = chat_of(autotox);

    if (chat == nullptr) {
        return nullptr;
    }

    const int peer_number = get_peer_number_of_enc_pk(chat, peer_key, false);

    if (peer_number <= 0) {
        return nullptr;
    }

    return get_gc_connection(chat, peer_number);
}

static uint32_t held_packets(const GC_Connection *gconn)
{
    uint32_t held = 0;

    for (uint32_t i = 0; i < GCC_BUFFER_SIZE; ++i) {
        if (gconn->send_array[i].time_added != 0) {
            ++held;
        }
    }

    return held;
}

/** Whether `gconn` still holds the lossless message `message_id` of type GP_BROADCAST. */
static bool holds_message(const GC_Connection *gconn, uint64_t message_id)
{
    const GC_Message_Array_Entry *entry = &gconn->send_array[gcc_get_array_index(message_id)];
    return entry->time_added != 0 && entry->message_id == message_id && entry->packet_type == GP_BROADCAST;
}

static void describe(const GC_Connection *gconn, char *buf, size_t size)
{
    if (gconn == nullptr) {
        snprintf(buf, size, "does not hold the peer");
        return;
    }

    snprintf(buf, size, "handshaked=%d confirmed=%d pending_delete=%d next_send_id=%llu received_id=%llu held=%u",
             gconn->handshaked, gconn->confirmed, gconn->pending_delete,
             (unsigned long long)gconn->send_message_id, (unsigned long long)gconn->received_message_id,
             held_packets(gconn));
}

/** A sets its status and name in the group. */
static void set_a_status_and_name(const AutoTox *autotoxes, Tox_User_Status status, const char *name)
{
    const State *a_state = (const State *)autotoxes[1].state;

    Tox_Err_Group_Self_Status_Set status_err;
    tox_group_self_set_status(autotoxes[1].tox, a_state->group_number, status, &status_err);
    ck_assert_msg(status_err == TOX_ERR_GROUP_SELF_STATUS_SET_OK, "A could not set its status: error %d", status_err);

    Tox_Err_Group_Self_Name_Set name_err;
    tox_group_self_set_name(autotoxes[1].tox, a_state->group_number, (const uint8_t *)name, strlen(name), &name_err);
    ck_assert_msg(name_err == TOX_ERR_GROUP_SELF_NAME_SET_OK, "A could not set its name: error %d", name_err);
    printf("   t=%6.1fs A sets status %d and name %s\n", tox_seconds(), status, name);
}

/** B's view of A: A's status and name as B has them. */
static void b_view_of_a(const AutoTox *autotoxes, const uint8_t *a_key, Tox_User_Status *status, char *name,
                        size_t size)
{
    const State *b_state = (const State *)autotoxes[0].state;
    Tox_Err_Group_Peer_Query err;
    const uint32_t a_peer = tox_group_peer_by_public_key(autotoxes[0].tox, b_state->group_number, a_key, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK, "B does not hold A: error %d", err);

    *status = tox_group_peer_get_status(autotoxes[0].tox, b_state->group_number, a_peer, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK, "B has no status of A: error %d", err);

    const size_t length = tox_group_peer_get_name_size(autotoxes[0].tox, b_state->group_number, a_peer, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK && length < size, "B has no name of A: error %d", err);
    tox_group_peer_get_name(autotoxes[0].tox, b_state->group_number, a_peer, (uint8_t *)name, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK, "B has no name of A: error %d", err);
    name[length] = '\0';
}

static void self_key(const AutoTox *autotox, uint8_t *key)
{
    const State *state = (const State *)autotox->state;
    Tox_Err_Group_Self_Query err;
    tox_group_self_get_public_key(autotox->tox, state->group_number, key, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_SELF_QUERY_OK, "tox_group_self_get_public_key failed: error %d", err);
}


static void trace_states(const AutoTox *autotoxes, const uint8_t *b_key, const uint8_t *a_key)
{
    static uint32_t last;
    const char *trace = getenv("GROUP_PRIVATE_WINDOW_TRACE");

    if (trace == nullptr || now_iter - last < 5) {
        return;
    }

    last = now_iter;
    const GC_Connection *conns[2] = {connection_to(&autotoxes[1], b_key), connection_to(&autotoxes[0], a_key)};
    const char *names[2] = {"A->B", "B->A"};

    for (int i = 0; i < 2; ++i) {
        const GC_Connection *g = conns[i];

        if (g == nullptr) {
            printf("      t=%6.1fs %s: absent\n", tox_seconds(), names[i]);
            continue;
        }

        printf("      t=%6.1fs %s: hs=%d conf=%d pend_resp=%d closer=%d type=%u shared=%02x%02x sess_pk=%02x%02x "
               "send=%llu recv=%llu\n", tox_seconds(), names[i], g->handshaked, g->confirmed,
               g->is_pending_handshake_response, g->self_is_closer, g->pending_handshake_type,
               g->session_shared_key[0], g->session_shared_key[1], g->session_public_key[0], g->session_public_key[1],
               (unsigned long long)g->send_message_id, (unsigned long long)g->received_message_id);
    }
}

static const uint8_t *trace_b_key;
static const uint8_t *trace_a_key;

/* GROUP_PRIVATE_WINDOW_RELAY=1: a third tox runs a TCP relay, and every group datagram A or B sends over UDP is
 * dropped, so the two meet only through the relay. */
static bool relay_mode;
static AutoTox relay;

/* While set, the network refuses every group lossless datagram, as a socket that cannot send does. */
static bool refuse_lossless;
static uint32_t refused_lossless;

static int group_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    if (refuse_lossless && len > 0 && buf[0] == NET_PACKET_GC_LOSSLESS) {
        ++refused_lossless;
        return -1;
    }

    if (relay_mode && len > 0
            && (buf[0] == NET_PACKET_GC_HANDSHAKE || buf[0] == NET_PACKET_GC_LOSSLESS || buf[0] == NET_PACKET_GC_LOSSY)) {
        return (int)len;  /* as if it went out and was lost on the way */
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static Network_Funcs group_funcs;
static Network group_network;
static Tox_System group_system;

static void start_relay(AutoTox *autotoxes)
{
    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    Tox_Err_New err = TOX_ERR_NEW_OK;

    for (uint16_t port = 33300; port < 33400 && relay.tox == nullptr; ++port) {
        tox_options_set_tcp_port(options, port);
        relay.tox = tox_new_log(options, &err, &relay.index);
    }

    ck_assert_msg(relay.tox != nullptr, "no TCP relay: error %d", err);
    tox_options_free(options);
    relay.index = 2;
    relay.alive = true;
    set_mono_time_callback(&relay);

    Tox_Err_Get_Port port_err;
    const uint16_t tcp_port = tox_self_get_tcp_port(relay.tox, &port_err);
    ck_assert(port_err == TOX_ERR_GET_PORT_OK);
    uint8_t relay_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(relay.tox, relay_key);

    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(autotoxes[0].tox, dht_key);
    const uint16_t dht_port = tox_self_get_udp_port(autotoxes[0].tox, nullptr);
    Tox_Err_Bootstrap boot_err;
    tox_bootstrap(relay.tox, "localhost", dht_port, dht_key, &boot_err);
    ck_assert(boot_err == TOX_ERR_BOOTSTRAP_OK);

    for (uint32_t i = 0; i < 2; ++i) {
        tox_add_tcp_relay(autotoxes[i].tox, "localhost", tcp_port, relay_key, &boot_err);
        ck_assert(boot_err == TOX_ERR_BOOTSTRAP_OK);
    }

    printf("TCP relay on port %u; group datagrams over UDP are dropped\n", tcp_port);
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);

    if (relay.alive) {
        tox_iterate(relay.tox, &relay);
        relay.clock += ITERATION_INTERVAL;
    }

    ++now_iter;

    if (trace_b_key != nullptr && trace_a_key != nullptr) {
        trace_states(autotoxes, trace_b_key, trace_a_key);
    }
}

/** A sends probe `n` to the member with `b_key`, by its key as the iOS client does. */
static bool send_probe(AutoTox *autotoxes, const uint8_t *b_key, const uint8_t *a_key, int n)
{
    const AutoTox *a = &autotoxes[1];
    const State *state = (const State *)a->state;
    Probe *probe = &probes[n];

    probe->tried = true;

    Tox_Err_Group_Peer_Query query_err;
    const uint32_t peer_id = tox_group_peer_by_public_key(a->tox, state->group_number, b_key, &query_err);

    if (query_err != TOX_ERR_GROUP_PEER_QUERY_OK) {
        probe->err = TOX_ERR_GROUP_SEND_PRIVATE_MESSAGE_PEER_NOT_FOUND;
        return false;
    }

    const GC_Connection *a_to_b = connection_to(a, b_key);
    const uint64_t message_id = a_to_b != nullptr ? a_to_b->send_message_id : 0;
    describe(a_to_b, probe->a_view, sizeof(probe->a_view));
    describe(connection_to(&autotoxes[0], a_key), probe->b_view, sizeof(probe->b_view));

    char text[8];
    snprintf(text, sizeof(text), "probe-%d", n);

    probe->taken = tox_group_send_private_message(a->tox, state->group_number, peer_id, TOX_MESSAGE_TYPE_NORMAL,
                   (const uint8_t *)text, 7, &probe->err);

    /* toxcore may refuse a message it queued already: its first send failed, and it goes again later. */
    const GC_Connection *after = connection_to(a, b_key);

    if (after != nullptr && after->send_message_id > message_id) {
        ++probe->queued;

        if (!probe->taken) {
            printf("   t=%6.1fs tox 1: toxcore refused probe %d (error %d) but queued it as message %llu\n",
                   tox_seconds(), n, probe->err, (unsigned long long)message_id);
        }
    }

    if (probe->taken) {
        probe->message_id = message_id;
        probe->sent_at = tox_seconds();
        printf("   t=%6.1fs tox 1 sent probe %d as message %llu\n      A->B: %s\n      B->A: %s\n", probe->sent_at,
               n, (unsigned long long)message_id, probe->a_view, probe->b_view);
    }

    return probe->taken;
}

static bool items_sent;

/** A sends B every item, in their order: B has not acknowledged them when its new handshake comes. */
static void send_items(const AutoTox *autotoxes, const uint8_t *b_key)
{
    const AutoTox *a = &autotoxes[1];
    const State *state = (const State *)a->state;

    Tox_Err_Group_Peer_Query query_err;
    const uint32_t peer_id = tox_group_peer_by_public_key(a->tox, state->group_number, b_key, &query_err);
    ck_assert_msg(query_err == TOX_ERR_GROUP_PEER_QUERY_OK, "A does not hold B: error %d", query_err);

    uint8_t *buf = (uint8_t *)malloc(MAX_GC_CUSTOM_PACKET_SIZE);
    ck_assert(buf != nullptr);

    for (int k = 0; k < ITEMS; ++k) {
        const Item item = (Item)k;
        make_item(item, buf);
        const size_t length = item_specs[item].length;
        bool taken = false;
        int err = 0;

        if (item_specs[item].way == WAY_CUSTOM_PRIVATE) {
            Tox_Err_Group_Send_Custom_Private_Packet private_err;
            taken = tox_group_send_custom_private_packet(a->tox, state->group_number, peer_id, true, buf, length,
                    &private_err);
            err = private_err;
        } else if (item_specs[item].way == WAY_CUSTOM_GROUP) {
            Tox_Err_Group_Send_Custom_Packet group_err;
            taken = tox_group_send_custom_packet(a->tox, state->group_number, true, buf, length, &group_err);
            err = group_err;
        } else {
            Tox_Err_Group_Send_Private_Message message_err;
            taken = tox_group_send_private_message(a->tox, state->group_number, peer_id, TOX_MESSAGE_TYPE_NORMAL, buf,
                                                   length, &message_err);
            err = message_err;
        }

        ck_assert_msg(taken, "toxcore did not take item %d (%s): error %d", item, item_specs[item].name, err);
    }

    free(buf);
    items_sent = true;
    printf("   t=%6.1fs tox 1 sent B the %d items after probe 3\n", tox_seconds(), ITEMS);
}

static void report_probe(const AutoTox *autotoxes, const uint8_t *b_key, int n)
{
    const State *b_state = (const State *)autotoxes[0].state;
    const Probe *probe = &probes[n];
    const GC_Connection *a_to_b = connection_to(&autotoxes[1], b_key);

    if (!probe->taken) {
        printf("probe %d: not taken by toxcore (error %d)\n", n, probe->err);
        return;
    }

    const bool still_held = a_to_b != nullptr && holds_message(a_to_b, probe->message_id);
    printf("probe %d: %s (callbacks: %u, queued: %u); A %s it (sent at %.1fs as message %llu)\n", n,
           b_state->probe_seen[n] ? "DELIVERED" : "LOST", b_state->probe_callbacks[n], probe->queued,
           still_held ? "still holds" : "holds nothing of", probe->sent_at, (unsigned long long)probe->message_id);
}

static void wait_until_connected(AutoTox *autotoxes, const uint8_t *b_key, const uint8_t *a_key, const char *what)
{
    for (uint32_t i = 0;; ++i) {
        ck_assert_msg(i < MAX_WAIT, "%s: the toxes never met", what);
        const GC_Connection *a_to_b = connection_to(&autotoxes[1], b_key);
        const GC_Connection *b_to_a = connection_to(&autotoxes[0], a_key);

        if (a_to_b != nullptr && b_to_a != nullptr && a_to_b->handshaked && a_to_b->confirmed && b_to_a->handshaked
                && b_to_a->confirmed) {
            return;
        }

        iterate(autotoxes);
    }
}

/** Whether the friend connection of `autotox` to its only friend is direct, at an address the group can take. */
static bool friend_is_direct(const AutoTox *autotox)
{
    if (tox_friend_get_connection_status(autotox->tox, 0, nullptr) != TOX_CONNECTION_UDP) {
        return false;
    }

    /* The address an invite gives the group connection (copy_friend_ip_port_to_gconn() in group_chats.c): without
     * it, and with no TCP relay, the two toxes never handshake at all. */
    const Messenger *m = autotox->tox->m;
    const Friend_Conn *connection = get_conn(m->fr_c, m->friendlist[0].friendcon_id);
    return connection != nullptr && ipport_isset(friend_conn_get_dht_ip_port(connection));
}

static void join_first_time(AutoTox *autotoxes, uint8_t *b_key, uint8_t *a_key)
{
    State *b_state = (State *)autotoxes[0].state;
    State *a_state = (State *)autotoxes[1].state;

    /* An invite gives the group connection the address of the friend connection. */
    for (uint32_t i = 0; !friend_is_direct(&autotoxes[0]) || !friend_is_direct(&autotoxes[1]); ++i) {
        ck_assert_msg(i < MAX_WAIT, "the friend connections never went direct");
        iterate(autotoxes);
    }

    Tox_Err_Group_New err_new;
    b_state->group_number = tox_group_new(autotoxes[0].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                          (const uint8_t *)GROUP_NAME, sizeof(GROUP_NAME) - 1,
                                          (const uint8_t *)NICK_B, sizeof(NICK_B) - 1, &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);
    b_state->group_set = true;
    self_key(&autotoxes[0], b_key);

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(autotoxes[0].tox, b_state->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d",
                  err_invite);

    for (uint32_t i = 0; !a_state->group_set; ++i) {
        ck_assert_msg(i < MAX_WAIT, "A never got the invite");
        iterate(autotoxes);
    }

    self_key(&autotoxes[1], a_key);
    wait_until_connected(autotoxes, b_key, a_key, "first join");
    printf("   t=%6.1fs A and B hold each other, handshaked and confirmed\n", tox_seconds());
}

static void scenario_rejoin(AutoTox *autotoxes, uint8_t *b_key, uint8_t *a_key)
{
    State *b_state = (State *)autotoxes[0].state;
    State *a_state = (State *)autotoxes[1].state;

    printf("== rejoin: A leaves and is invited again\n");

    Tox_Err_Group_Leave err_leave;
    tox_group_leave(autotoxes[1].tox, a_state->group_number, nullptr, 0, &err_leave);
    ck_assert_msg(err_leave == TOX_ERR_GROUP_LEAVE_OK, "tox_group_leave failed: error %d", err_leave);
    a_state->group_set = false;

    for (uint32_t i = 0; connection_to(&autotoxes[0], a_key) != nullptr; ++i) {
        ck_assert_msg(i < MAX_WAIT, "B never dropped the A that left");
        iterate(autotoxes);
    }

    printf("   t=%6.1fs B dropped the A that left\n", tox_seconds());

    const uint32_t b_joins_before = b_state->joins;

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(autotoxes[0].tox, b_state->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d",
                  err_invite);

    for (uint32_t i = 0; !a_state->group_set; ++i) {
        ck_assert_msg(i < MAX_WAIT, "A never got the second invite");
        iterate(autotoxes);
    }

    self_key(&autotoxes[1], a_key);

    /* Probe 1: the first moment toxcore takes it. */
    for (uint32_t i = 0; !send_probe(autotoxes, b_key, a_key, 1); ++i) {
        ck_assert_msg(i < MAX_WAIT, "toxcore never took probe 1 (error %d)", probes[1].err);
        iterate(autotoxes);
    }

    /* Probe 2: once B has the new A (its peer join callback). */
    for (uint32_t i = 0; b_state->joins == b_joins_before; ++i) {
        ck_assert_msg(i < MAX_WAIT, "B never had the new A");
        iterate(autotoxes);
    }

    ck_assert_msg(send_probe(autotoxes, b_key, a_key, 2), "toxcore did not take probe 2 (error %d)", probes[2].err);

    for (uint32_t i = 0; i < AFTER_WAIT; ++i) {
        iterate(autotoxes);
    }

    /* Probe 6: the network refuses the datagram of its first send. Over UDP only: with a relay up, its TCP copy goes
     * out at once anyway. */
    if (!relay_mode) {
        const uint32_t refused_before = refused_lossless;
        refuse_lossless = true;
        send_probe(autotoxes, b_key, a_key, 6);
        refuse_lossless = false;
        ck_assert_msg(refused_lossless > refused_before, "the network refused nothing of probe 6");

        for (uint32_t i = 0; i < AFTER_WAIT; ++i) {
            iterate(autotoxes);
        }
    }
}

static void scenario_rehandshake(AutoTox *autotoxes, const uint8_t *b_key, const uint8_t *a_key)
{
    const State *b_state = (const State *)autotoxes[0].state;
    const State *a_state = (const State *)autotoxes[1].state;

    printf("== rehandshake: B times A out and comes back through a new handshake\n");
    trace_b_key = b_key;
    trace_a_key = a_key;

    wait_until_connected(autotoxes, b_key, a_key, "before the time out");

    const uint32_t b_exits_before = b_state->exits;
    const uint32_t b_joins_before = b_state->joins;
    const uint32_t a_exits_before = a_state->exits;

    {
        const GC_Chat *chat_b = chat_of(&autotoxes[0]);
        GC_Connection *b_to_a = connection_to(&autotoxes[0], a_key);
        ck_assert(chat_b != nullptr && b_to_a != nullptr);
        /* What do_peer_connections() does once it heard nothing of a peer for GC_CONFIRMED_PEER_TIMEOUT seconds. */
        gcc_mark_for_deletion(b_to_a, chat_b->tcp_conn, GC_EXIT_TYPE_TIMEOUT, nullptr, 0);
    }

    for (uint32_t i = 0; b_state->exits == b_exits_before; ++i) {
        ck_assert_msg(i < MAX_WAIT, "B never timed A out");
        iterate(autotoxes);
    }

    /* Probe 3: A still holds B, handshaked and confirmed, and knows nothing of the time out. */
    ck_assert_msg(send_probe(autotoxes, b_key, a_key, 3), "toxcore did not take probe 3 (error %d)", probes[3].err);
    /* The custom packets and the long private message, which stay in A's send array with probe 3. */
    memcpy(item_sender_key, a_key, sizeof(item_sender_key));
    send_items(autotoxes, b_key);
    /* A status and a name B does not acknowledge either: they stay in A's send array with probe 3. */
    set_a_status_and_name(autotoxes, OLD_STATUS, OLD_NAME);

    bool reset_seen = false;

    for (uint32_t i = 0;; ++i) {
        ck_assert_msg(i < MAX_WAIT, "A was never handshaked with B again (reset seen: %d)", reset_seen);
        iterate(autotoxes);

        const GC_Connection *a_to_b = connection_to(&autotoxes[1], b_key);

        if (a_to_b == nullptr) {
            continue;
        }

        if (!reset_seen && !a_to_b->handshaked) {
            reset_seen = true;
            char view[160];
            describe(a_to_b, view, sizeof(view));
            printf("   t=%6.1fs B's new handshake request reset A's connection to B: %s; probe 3 held: %d\n",
                   tox_seconds(), view, holds_message(a_to_b, probes[3].message_id));
            /* Not handshaked, A sends B nothing of these: B gets them in A's peer info on the new connection. */
            set_a_status_and_name(autotoxes, LAST_STATUS, LAST_NAME);
            a_set_last = true;
        }

        if (reset_seen && a_to_b->handshaked) {
            break;
        }
    }

    /* Probe 4: the first moment A is handshaked with B again; A held B, confirmed, throughout. */
    ck_assert_msg(send_probe(autotoxes, b_key, a_key, 4), "toxcore did not take probe 4 (error %d)", probes[4].err);

    /* Probe 5: once B has A again. */
    for (uint32_t i = 0; b_state->joins == b_joins_before; ++i) {
        ck_assert_msg(i < MAX_WAIT, "B never had A again");
        iterate(autotoxes);
    }

    ck_assert_msg(send_probe(autotoxes, b_key, a_key, 5), "toxcore did not take probe 5 (error %d)", probes[5].err);
    trace_b_key = nullptr;

    for (uint32_t i = 0; i < AFTER_WAIT; ++i) {
        iterate(autotoxes);
    }

    printf("   A saw %u exit(s) of B during the scenario\n", a_state->exits - a_exits_before);

    Tox_User_Status status;
    char name[TOX_MAX_NAME_LENGTH + 1];
    b_view_of_a(autotoxes, a_key, &status, name, sizeof(name));
    printf("   B has A with status %d and name %s; B had the old status %u time(s) and the old name %u time(s) since\n",
           status, name, b_state->old_status_seen, b_state->old_name_seen);
    /* A peer info B asked for may set B right again, but B's client showed the old status and name meanwhile. */
    ck_assert_msg(b_state->old_status_seen == 0 && b_state->old_name_seen == 0,
                  "B had A's old status %u time(s) and its old name %u time(s) after A had set the last ones: they "
                  "went again after A's peer info on the new connection", b_state->old_status_seen,
                  b_state->old_name_seen);
    ck_assert_msg(status == LAST_STATUS && strcmp(name, LAST_NAME) == 0,
                  "B has A with status %d and name %s, not with the ones A set last (%d, %s)", status, name,
                  LAST_STATUS, LAST_NAME);
}

#endif  // VANILLA_NACL

static void group_private_window_test(AutoTox *autotoxes)
{
#ifndef VANILLA_NACL

    for (uint32_t i = 0; i < 2; ++i) {
        tox_callback_group_peer_join(autotoxes[i].tox, on_peer_join);
        tox_callback_group_peer_exit(autotoxes[i].tox, on_peer_exit);
        tox_callback_group_private_message(autotoxes[i].tox, on_private_message);
        tox_callback_group_peer_status(autotoxes[i].tox, on_peer_status);
        tox_callback_group_peer_name(autotoxes[i].tox, on_peer_name);
        tox_callback_group_custom_private_packet(autotoxes[i].tox, on_custom_private_packet);
        tox_callback_group_custom_packet(autotoxes[i].tox, on_custom_packet);
    }

    tox_callback_group_invite(autotoxes[1].tox, on_invite);

    uint8_t b_key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];
    uint8_t a_key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];

    if (relay_mode) {
        start_relay(autotoxes);

        /* Both toxes hold a connected relay before the group is made, as a client long online does. */
        for (uint32_t i = 0; i < 300; ++i) {
            iterate(autotoxes);
        }
    }

    join_first_time(autotoxes, b_key, a_key);

    if (relay_mode) {
        Tox_Err_Group_Peer_Query err;
        const State *a_state = (const State *)autotoxes[1].state;
        const uint32_t b_peer = tox_group_peer_by_public_key(autotoxes[1].tox, a_state->group_number, b_key, &err);
        printf("   A's connection to B: %d (1 = TCP, 2 = UDP)\n",
               tox_group_peer_get_connection_status(autotoxes[1].tox, a_state->group_number, b_peer, nullptr));
    }

    const char *only = getenv("GROUP_PRIVATE_WINDOW_SCENARIO");

    if (only == nullptr || strcmp(only, "rejoin") == 0) {
        scenario_rejoin(autotoxes, b_key, a_key);
    }

    if (only == nullptr || strcmp(only, "rehandshake") == 0) {
        scenario_rehandshake(autotoxes, b_key, a_key);
    }

    printf("== results\n");

    for (int n = 1; n < MAX_PROBES; ++n) {
        if (probes[n].tried) {
            report_probe(autotoxes, b_key, n);
        }
    }

    const State *b_state = (const State *)autotoxes[0].state;

    for (int k = 0; items_sent && k < ITEMS; ++k) {
        printf("item %d (%s, %s): %s (callbacks: %u, wrong: %u, arrival: %u; probe 3 at %u, probe 4 at %u)\n", k,
               item_specs[k].name, item_specs[k].goes_again ? "goes again" : "does not go again",
               b_state->item_callbacks[k] > 0 ? "DELIVERED" : "LOST", b_state->item_callbacks[k],
               b_state->item_wrong[k], b_state->item_arrival[k], b_state->probe_arrival[3], b_state->probe_arrival[4]);
    }

    printf("other private messages B got: %u, other custom packets: %u\n", b_state->other_private,
           b_state->other_custom);

    /* Every copy toxcore queued reaches B once: a send refused after its first try failed still goes out. */
    for (int n = 1; n < MAX_PROBES; ++n) {
        if (probes[n].tried) {
            ck_assert_msg(probes[n].queued > 0 && b_state->probe_callbacks[n] == probes[n].queued,
                          "probe %d: queued %u time(s), B had it %u time(s)", n, probes[n].queued,
                          b_state->probe_callbacks[n]);
        }
    }

    ck_assert_msg(b_state->other_private == 0, "B had %u other private message(s)", b_state->other_private);
    ck_assert_msg(b_state->other_custom == 0, "B had %u other custom packet(s)", b_state->other_custom);

    /* What A sent after probe 3 and goes again reaches B once, as A sent it, after probe 3 and before probe 4, in the
     * order A sent it: a new handshake dropped it with A's send array. What does not go again never reaches B. */
    uint32_t before = b_state->probe_arrival[3];
    const char *before_name = "probe 3";

    for (int k = 0; items_sent && k < ITEMS; ++k) {
        if (!item_specs[k].goes_again) {
            ck_assert_msg(b_state->item_callbacks[k] == 0, "item %d (%s) does not go again, and B had it %u time(s)", k,
                          item_specs[k].name, b_state->item_callbacks[k]);
            continue;
        }

        ck_assert_msg(b_state->item_callbacks[k] == 1 && b_state->item_wrong[k] == 0,
                      "item %d (%s): B had it %u time(s), %u of them not as A sent it", k, item_specs[k].name,
                      b_state->item_callbacks[k], b_state->item_wrong[k]);
        ck_assert_msg(before > 0 && b_state->item_arrival[k] > before, "item %d (%s) came at %u, not after %s (at %u)",
                      k, item_specs[k].name, b_state->item_arrival[k], before_name, before);
        before = b_state->item_arrival[k];
        before_name = item_specs[k].name;
    }

    if (items_sent && probes[4].tried) {
        ck_assert_msg(b_state->probe_arrival[4] > before, "probe 4 came at %u, before %s (at %u)",
                      b_state->probe_arrival[4], before_name, before);
    }

    /* A send that went into the send array but not out at once is no failure: toxcore sends it again by itself. */
    if (probes[6].tried) {
        ck_assert_msg(probes[6].taken, "toxcore reported error %d for probe 6, which it held and sent", probes[6].err);
    }

    if (relay.alive) {
        tox_kill(relay.tox);
        relay.alive = false;
    }
#endif  // VANILLA_NACL
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);

    const char *relay_env = getenv("GROUP_PRIVATE_WINDOW_RELAY");
    relay_mode = relay_env != nullptr && strcmp(relay_env, "1") == 0;

    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    group_funcs = *system_ns->funcs;
    group_funcs.sendto = group_sendto;
    group_network.funcs = &group_funcs;
    group_network.obj = nullptr;
    group_system = tox_default_system();
    group_system.ns = &group_network;
    tox_options_set_operating_system(options, &group_system);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    run_auto_test(options, 2, group_private_window_test, sizeof(State), &autotest_opts);

    tox_options_free(options);

    return 0;
}
