/* KHANDAQ (gc oob handshake, saved address): a group member keeps the address it knew of a peer that came back
 * without one.
 *
 * A group saves, for each of a few peers, where to find it again: an address and a TCP relay (copy_gc_saved_peer()).
 * A peer that came back out of band, through a TCP relay only, has no address on its new connection, and the address
 * saved of it was overwritten with none. After a restart the member then had only the out-of-band request to reach the
 * peer, which never connected before the fix of the message id after it (group_oob_handshake_test.c). The address it
 * knew stays saved now, and after a restart the member asks the peer there, and through the peer's relay, as before.
 *
 * A node (UDP and a TCP relay) and two members, A and B.
 * 1. Both with UDP: A founds a private group and invites B. A has B's address, and saves it.
 * 2. B stops, and starts again without UDP: it reaches A out of band only, and A has no address on the new
 *    connection. The group connects, and A's saved peer B keeps the address it had.
 * 3. A restarts: it takes B with that address, not out of band, and the group connects.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/group_chats.h"
#include "../toxcore/group_common.h"
#include "../toxcore/Messenger.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_struct.h"
#include "check_compat.h"

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint8_t group_key[ENC_PUBLIC_KEY_SIZE];  // our key in the group, as the other member knows us
} State;

#include "auto_test_support.h"

#define NODE 0
#define A 1
#define B 2
#define TOXES 3

#define GROUP_NAME "saved address"
#define NICK_A "member-a"
#define NICK_B "member-b"

#define FIRST_NODE_PORT 33800
#define NODE_PORTS 200

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define ITERATIONS(seconds) ((seconds) * 1000 / ITERATION_INTERVAL)
#define ONLINE_WAIT ITERATIONS(300)
#define JOIN_WAIT ITERATIONS(60)
#define CONNECT_LIMIT_SECONDS 30
#define LEAVE_WAIT ITERATIONS(20)

#ifndef VANILLA_NACL

static uint16_t node_tcp_port;
static uint32_t now_iter;

static void on_invite(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    Tox_Err_Group_Invite_Accept err;
    state->group_number = tox_group_invite_accept(tox, friend_number, invite_data, length,
                          (const uint8_t *)NICK_B, sizeof(NICK_B) - 1, nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox_group_invite_accept failed: error %d", err);
    state->group_set = true;
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, TOXES, ITERATION_INTERVAL);
    ++now_iter;
}

static void start_node(AutoTox *node)
{
    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);

    for (uint16_t port = FIRST_NODE_PORT; port < FIRST_NODE_PORT + NODE_PORTS && node->tox == nullptr; ++port) {
        tox_options_set_tcp_port(options, port);
        Tox_Err_New err;
        node->tox = tox_new_log(options, &err, &node->index);

        if (node->tox != nullptr) {
            node_tcp_port = port;
        }
    }

    tox_options_free(options);
    ck_assert_msg(node->tox != nullptr, "no free TCP port for the node in %u..%u", FIRST_NODE_PORT,
                  FIRST_NODE_PORT + NODE_PORTS - 1);
    set_mono_time_callback(node);
    node->alive = true;
}

/* A member, with UDP or without it, from its save if it has one; it knows the node and its TCP relay. */
static void start_member(AutoTox *member, const AutoTox *node, bool udp)
{
    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_udp_enabled(options, udp);

    if (member->save_state != nullptr) {
        tox_options_set_savedata_type(options, TOX_SAVEDATA_TYPE_TOX_SAVE);
        tox_options_set_savedata_data(options, member->save_state, member->save_size);
    }

    Tox_Err_New err_new;
    member->tox = tox_new_log(options, &err_new, &member->index);
    tox_options_free(options);
    ck_assert_msg(member->tox != nullptr, "member %u did not start: error %d", member->index, err_new);
    set_mono_time_callback(member);
    member->alive = true;
    tox_callback_group_invite(member->tox, on_invite);

    uint8_t node_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(node->tox, node_key);

    Tox_Err_Bootstrap err;
    tox_add_tcp_relay(member->tox, "127.0.0.1", node_tcp_port, node_key, &err);
    ck_assert_msg(err == TOX_ERR_BOOTSTRAP_OK, "member %u could not add the relay: error %d", member->index, err);
    tox_bootstrap(member->tox, "127.0.0.1", tox_self_get_udp_port(node->tox, nullptr), node_key, &err);
    ck_assert_msg(err == TOX_ERR_BOOTSTRAP_OK, "member %u could not bootstrap: error %d", member->index, err);
}

static void stop_member(AutoTox *member)
{
    save_autotox(member);
    kill_autotox(member);
}

static void make_friends(AutoTox *autotoxes)
{
    for (uint32_t i = A; i <= B; ++i) {
        uint8_t key[TOX_PUBLIC_KEY_SIZE];
        tox_self_get_public_key(autotoxes[i == A ? B : A].tox, key);
        Tox_Err_Friend_Add err;
        tox_friend_add_norequest(autotoxes[i].tox, key, &err);
        ck_assert_msg(err == TOX_ERR_FRIEND_ADD_OK, "member %u could not add its friend: error %d", i, err);
    }

    for (uint32_t i = 0; !all_connected(&autotoxes[A], 2) || !all_friends_connected(&autotoxes[A], 2); ++i) {
        ck_assert_msg(i < ONLINE_WAIT, "the members did not meet as friends");
        iterate(autotoxes);
    }
}

static GC_Chat *group_of(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;
    GC_Chat *chat = gc_get_group(autotox->tox->m->group_handler, state->group_number);
    ck_assert_msg(chat != nullptr, "member %u has no group %u", autotox->index, state->group_number);
    return chat;
}

static void keep_group_key(const AutoTox *autotox)
{
    State *state = (State *)autotox->state;
    memcpy(state->group_key, group_of(autotox)->self_public_key, ENC_PUBLIC_KEY_SIZE);
}

/* The connection of `autotox` to the other member in their group, or null while it has none. */
static const GC_Connection *connection_to(const AutoTox *autotox, const AutoTox *other)
{
    const GC_Chat *chat = group_of(autotox);
    const State *other_state = (const State *)other->state;

    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        const GC_Connection *gconn = get_gc_connection(chat, i);

        if (gconn != nullptr && !gconn->pending_delete
                && memcmp(gconn->addr.public_key, other_state->group_key, ENC_PUBLIC_KEY_SIZE) == 0) {
            return gconn;
        }
    }

    return nullptr;
}

/* What `autotox` saved of the other member in their group, or null if it saved nothing. */
static const GC_SavedPeerInfo *saved_peer(const AutoTox *autotox, const AutoTox *other)
{
    const GC_Chat *chat = group_of(autotox);
    const State *other_state = (const State *)other->state;

    for (uint32_t i = 0; i < GC_MAX_SAVED_PEERS; ++i) {
        if (memcmp(chat->saved_peers[i].public_key, other_state->group_key, ENC_PUBLIC_KEY_SIZE) == 0) {
            return &chat->saved_peers[i];
        }
    }

    return nullptr;
}

static bool group_ready(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;
    Tox_Err_Group_Is_Connected err;
    const bool connected = tox_group_is_connected(autotox->tox, state->group_number, &err) == 1;
    ck_assert_msg(err == TOX_ERR_GROUP_IS_CONNECTED_OK, "member %u has no group: error %d", autotox->index, err);
    Tox_Err_Group_Peer_Query err_count;
    const uint32_t count = tox_group_peer_count(autotox->tox, state->group_number, &err_count);
    ck_assert(err_count == TOX_ERR_GROUP_PEER_QUERY_OK);
    return connected && count == 2;
}

static void wait_until_connected(AutoTox *autotoxes, const char *what)
{
    const uint32_t from = now_iter;

    while (!(group_ready(&autotoxes[A]) && group_ready(&autotoxes[B]))) {
        ck_assert_msg(now_iter - from < ITERATIONS(CONNECT_LIMIT_SECONDS), "%s: the members were not connected in "
                      "their group %u s after they started", what, CONNECT_LIMIT_SECONDS);
        iterate(autotoxes);
    }

    printf("%s: connected %.1f s after the members started\n", what,
           (double)(now_iter - from) * ITERATION_INTERVAL / 1000);
}

static void saved_peer_address_test(AutoTox *autotoxes)
{
    AutoTox *a = &autotoxes[A];
    AutoTox *b = &autotoxes[B];
    State *a_state = (State *)a->state;
    State *b_state = (State *)b->state;

    printf("1. Both with UDP: A founds a private group and invites B\n");
    Tox_Err_Group_New err_new;
    a_state->group_number = tox_group_new(a->tox, TOX_GROUP_PRIVACY_STATE_PRIVATE, (const uint8_t *)GROUP_NAME,
                                          sizeof(GROUP_NAME) - 1, (const uint8_t *)NICK_A, sizeof(NICK_A) - 1,
                                          &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);
    a_state->group_set = true;

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(a->tox, a_state->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d", err_invite);

    for (uint32_t i = 0; !b_state->group_set; ++i) {
        ck_assert_msg(i < JOIN_WAIT, "B did not get A's invite");
        iterate(autotoxes);
    }

    keep_group_key(a);
    keep_group_key(b);
    wait_until_connected(autotoxes, "1, the join");

    const GC_Connection *to_b = connection_to(a, b);
    ck_assert(to_b != nullptr);
    ck_assert_msg(ipport_isset(&to_b->addr.ip_port), "1: A has no address of B: the test tests nothing");
    const GC_SavedPeerInfo *saved = saved_peer(a, b);
    ck_assert_msg(saved != nullptr && ipport_isset(&saved->ip_port), "1: A did not save B's address");
    const IP_Port known = saved->ip_port;

    printf("2. B stops, and starts again without UDP\n");
    stop_member(b);

    for (uint32_t i = 0; connection_to(a, b) != nullptr; ++i) {
        ck_assert_msg(i < LEAVE_WAIT, "2: A kept B as a member after B stopped");
        iterate(autotoxes);
    }

    start_member(b, &autotoxes[NODE], false);
    wait_until_connected(autotoxes, "2, B without UDP");

    to_b = connection_to(a, b);
    ck_assert(to_b != nullptr);
    ck_assert_msg(!ipport_isset(&to_b->addr.ip_port), "2: A has an address of B on the new connection: the test "
                  "tests nothing");
    saved = saved_peer(a, b);
    ck_assert_msg(saved != nullptr, "2: A saved nothing of B");
    ck_assert_msg(ipport_isset(&saved->ip_port), "2: A's saved peer B lost the address it had, when B came back "
                  "without one");
    ck_assert_msg(ipport_equal(&saved->ip_port, &known), "2: A's saved peer B has another address than it had");

    printf("3. A restarts, and takes B with that address\n");
    stop_member(a);
    start_member(a, &autotoxes[NODE], true);

    const GC_Connection *loaded = nullptr;

    for (uint32_t i = 0; (loaded = connection_to(a, b)) == nullptr; ++i) {
        ck_assert_msg(i < JOIN_WAIT, "3: A did not take B from its saved peers");
        iterate(autotoxes);
    }

    ck_assert_msg(!loaded->is_oob_handshake, "3: A took B from its save without an address: out of band only");
    wait_until_connected(autotoxes, "3, A restored");

    printf("A kept B's address and reached B with it after a restart\n");
}

#endif  // VANILLA_NACL

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

#ifndef VANILLA_NACL
    AutoTox autotoxes[TOXES];
    memset(autotoxes, 0, sizeof(autotoxes));

    for (uint32_t i = 0; i < TOXES; ++i) {
        autotoxes[i].index = i;
        autotoxes[i].state = calloc(1, sizeof(State));
        ck_assert(autotoxes[i].state != nullptr);
    }

    start_node(&autotoxes[NODE]);
    start_member(&autotoxes[A], &autotoxes[NODE], true);
    start_member(&autotoxes[B], &autotoxes[NODE], true);
    make_friends(autotoxes);

    saved_peer_address_test(autotoxes);

    for (uint32_t i = 0; i < TOXES; ++i) {
        tox_kill(autotoxes[i].tox);
        free(autotoxes[i].state);
        free(autotoxes[i].save_state);
    }

    printf("Test passed!\n");
#endif  // VANILLA_NACL

    return 0;
}
