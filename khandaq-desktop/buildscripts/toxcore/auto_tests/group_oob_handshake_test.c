/* KHANDAQ (gc oob handshake): group members that reach each other only through a TCP relay connect.
 *
 * A member with no address of a peer (saved without one, found by an announce without one, or on a client without
 * UDP) sends its handshake request out of band, through a TCP relay (send_gc_oob_handshake_request()). Unlike a request
 * sent any other way, that left its message id at 1. The peer takes the request as message 1, so it dropped the
 * acknowledgement of its response, the next message 1, as a copy: it never took the member as handshaked, and dropped
 * the invite request after it. Each timed the other out every 12 s and started again, for good: a private group whose
 * members reached each other only through a TCP relay never connected again after a restart.
 *
 * A node (UDP and a TCP relay) and two members, A and B, without UDP, friends through the relay.
 * 1. A founds a private group and invites B. Both save and restart at once: each sends the other its request out of
 *    band before either has an answer (crossed requests). The group connects within CONNECT_LIMIT, a text each way.
 * 2. Both stop; B starts again first, and A only once B has sent its request REQUESTS_ALONE times: B's next message
 *    id is 2, however many times the request went. The group connects.
 * 3. As a client up to 0.2.99: both restart at once, and the member that keeps its request in crossed requests (the
 *    closer to the group) has its message id set back to 1 until it is handshaked, as that client left it. The other,
 *    which answers it, takes its acknowledgement numbered 1, and the group connects.
 * 4. B joins a public group of A by its chat ID. Each finds the other by an announce without an address (neither
 *    has UDP), and the one that finds the other first requests out of band. The group connects.
 *
 * On the toxcore before the fix the group of 1 stays connecting. Without the message id set after the request, 2
 * fails (1 and 4 connect through the other side's tolerance of 3); without that tolerance, 3 fails.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/group_chats.h"
#include "../toxcore/group_common.h"
#include "../toxcore/group_connection.h"
#include "../toxcore/Messenger.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_struct.h"
#include "check_compat.h"

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint8_t group_key[ENC_PUBLIC_KEY_SIZE];  // our key in the group, as the other member knows us
    uint32_t texts_seen;
} State;

#include "auto_test_support.h"

#define NODE 0
#define A 1
#define B 2
#define TOXES 3

#define GROUP_NAME "oob handshake"
#define NICK_A "member-a"
#define NICK_B "member-b"
#define TEXT_A "from a"
#define TEXT_B "from b"

#define FIRST_NODE_PORT 33600
#define NODE_PORTS 200

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define ITERATIONS(seconds) ((seconds) * 1000 / ITERATION_INTERVAL)
#define ONLINE_WAIT ITERATIONS(300)
#define JOIN_WAIT ITERATIONS(60)
/* A restarted member is on the relay within a few seconds and sends its request every GC_SEND_HANDSHAKE_INTERVAL
 * (3 s); before the fix the members timed each other out every 12 s and never connected. */
#define CONNECT_LIMIT_SECONDS 30
#define CONNECT_LIMIT ITERATIONS(CONNECT_LIMIT_SECONDS)
/* A public group is found by its announces, which take a while to be stored and looked up. */
#define ANNOUNCE_CONNECT_LIMIT_SECONDS 90
#define TEXT_LIMIT ITERATIONS(10)
#define REQUESTS_ALONE 3
#define REQUESTS_WAIT ITERATIONS(11)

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

static void on_group_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                             const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    const char *expected = autotox->index == A ? TEXT_B : TEXT_A;

    if (group_number == state->group_number && length == strlen(expected) && memcmp(message, expected, length) == 0) {
        ++state->texts_seen;
    }
}

static void set_callbacks(AutoTox *autotox)
{
    tox_callback_group_invite(autotox->tox, on_invite);
    tox_callback_group_message(autotox->tox, on_group_message);
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, TOXES, ITERATION_INTERVAL);
    ++now_iter;
}

static double seconds_since(uint32_t from)
{
    return (double)(now_iter - from) * ITERATION_INTERVAL / 1000;
}

/* The node: on the DHT over UDP, and a TCP relay. */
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

/* A member without UDP: it reaches the others only through the node's TCP relay. From its save, if it has one. */
static void start_member(AutoTox *member, const AutoTox *node)
{
    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_udp_enabled(options, false);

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
    set_callbacks(member);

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

    for (uint32_t i = 0; !all_connected(&autotoxes[A], 2); ++i) {
        ck_assert_msg(i < ONLINE_WAIT, "the members did not get on the relay");
        iterate(autotoxes);
    }

    for (uint32_t i = 0; !all_friends_connected(&autotoxes[A], 2); ++i) {
        ck_assert_msg(i < ONLINE_WAIT, "the members did not meet as friends through the relay");
        iterate(autotoxes);
    }

    for (uint32_t i = A; i <= B; ++i) {
        ck_assert_msg(tox_self_get_connection_status(autotoxes[i].tox) == TOX_CONNECTION_TCP,
                      "member %u is on the network other than through the TCP relay", i);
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
static GC_Connection *connection_to(const AutoTox *autotox, const AutoTox *other)
{
    const GC_Chat *chat = group_of(autotox);
    const State *other_state = (const State *)other->state;

    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        GC_Connection *gconn = get_gc_connection(chat, i);

        if (gconn != nullptr && !gconn->pending_delete
                && memcmp(gconn->addr.public_key, other_state->group_key, ENC_PUBLIC_KEY_SIZE) == 0) {
            return gconn;
        }
    }

    return nullptr;
}

/* The group of `autotox` is connected and has both members. */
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

/* How the members went about it while they connected. */
typedef struct Watch {
    bool crossed;          // each had sent the other its request out of band before either was handshaked
    bool out_of_band[TOXES];  // the member requested out of band
    bool act_old;          // the requester acts as a client up to 0.2.99 did
    uint32_t old_requester;  // which member that was, if one did
} Watch;

/* A member's request out of band that waits for its answer. */
static bool requests_out_of_band(const GC_Connection *gconn)
{
    return gconn != nullptr && !gconn->handshaked && gconn->is_oob_handshake && !gconn->is_pending_handshake_response
           && gconn->last_handshake_request != 0;
}

static void watch(AutoTox *autotoxes, Watch *w)
{
    GC_Connection *to_b = connection_to(&autotoxes[A], &autotoxes[B]);
    GC_Connection *to_a = connection_to(&autotoxes[B], &autotoxes[A]);

    w->out_of_band[A] |= requests_out_of_band(to_b);
    w->out_of_band[B] |= requests_out_of_band(to_a);
    w->crossed |= requests_out_of_band(to_b) && requests_out_of_band(to_a);

    if (!w->act_old) {
        return;
    }

    // In crossed requests the closer member keeps its own and drops the other's (handle_gc_handshake_request()).
    for (uint32_t i = A; i <= B; ++i) {
        GC_Connection *gconn = i == A ? to_b : to_a;

        if (gconn != nullptr && gconn->self_is_closer && requests_out_of_band(gconn)) {
            gcc_set_send_message_id(gconn, 1);
            w->old_requester = i;
        }
    }
}

/* Iterates until both members have the group connected with each other; the iterations it took. */
static uint32_t wait_until_connected(AutoTox *autotoxes, Watch *w, uint32_t limit_seconds, const char *what)
{
    const uint32_t from = now_iter;

    while (!(group_ready(&autotoxes[A]) && group_ready(&autotoxes[B]))) {
        ck_assert_msg(now_iter - from < ITERATIONS(limit_seconds), "%s: the members were not connected in their group "
                      "%u s after they started (A %s, B %s)", what, limit_seconds,
                      group_ready(&autotoxes[A]) ? "ready" : "not ready",
                      group_ready(&autotoxes[B]) ? "ready" : "not ready");
        iterate(autotoxes);
        watch(autotoxes, w);
    }

    printf("%s: connected %.1f s after the members started\n", what, seconds_since(from));
    return now_iter - from;
}

/* A text from each member reaches the other, once. */
static void exchange_texts(AutoTox *autotoxes, const char *what)
{
    for (uint32_t i = A; i <= B; ++i) {
        State *state = (State *)autotoxes[i].state;
        state->texts_seen = 0;
    }

    for (uint32_t i = A; i <= B; ++i) {
        const State *state = (const State *)autotoxes[i].state;
        const char *text = i == A ? TEXT_A : TEXT_B;
        Tox_Err_Group_Send_Message err;
        tox_group_send_message(autotoxes[i].tox, state->group_number, TOX_MESSAGE_TYPE_NORMAL, (const uint8_t *)text,
                               strlen(text), nullptr, &err);
        ck_assert_msg(err == TOX_ERR_GROUP_SEND_MESSAGE_OK, "%s: member %u could not write: error %d", what, i, err);
    }

    const State *a_state = (const State *)autotoxes[A].state;
    const State *b_state = (const State *)autotoxes[B].state;

    for (uint32_t i = 0; a_state->texts_seen == 0 || b_state->texts_seen == 0; ++i) {
        ck_assert_msg(i < TEXT_LIMIT, "%s: a text did not reach the other member within 10 s (A got %u, B got %u)",
                      what, a_state->texts_seen, b_state->texts_seen);
        iterate(autotoxes);
    }

    for (uint32_t i = 0; i < ITERATIONS(2); ++i) {
        iterate(autotoxes);
    }

    ck_assert_msg(a_state->texts_seen == 1 && b_state->texts_seen == 1,
                  "%s: A got B's text %u times and B A's %u times", what, a_state->texts_seen, b_state->texts_seen);
}

static void restart_both(AutoTox *autotoxes)
{
    stop_member(&autotoxes[A]);
    stop_member(&autotoxes[B]);
    start_member(&autotoxes[A], &autotoxes[NODE]);
    start_member(&autotoxes[B], &autotoxes[NODE]);
}

static void private_group_restored(AutoTox *autotoxes)
{
    AutoTox *a = &autotoxes[A];
    AutoTox *b = &autotoxes[B];
    State *a_state = (State *)a->state;
    State *b_state = (State *)b->state;

    printf("1. A founds a private group and invites B; both restart at once\n");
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
    Watch first = {false};
    wait_until_connected(autotoxes, &first, CONNECT_LIMIT_SECONDS, "1, the join");

    restart_both(autotoxes);
    ck_assert_msg(!group_ready(a) && !group_ready(b), "a group came back from its save connected: nothing to test");

    Watch w = {false};
    wait_until_connected(autotoxes, &w, CONNECT_LIMIT_SECONDS, "1, restored");
    ck_assert_msg(w.out_of_band[A] && w.out_of_band[B], "1: a member did not request out of band (A %d, B %d): the "
                  "test tests nothing", w.out_of_band[A], w.out_of_band[B]);
    ck_assert_msg(w.crossed, "1: the members' requests did not cross");
    exchange_texts(autotoxes, "1, restored");
}

static void request_sent_again(AutoTox *autotoxes)
{
    AutoTox *a = &autotoxes[A];
    AutoTox *b = &autotoxes[B];

    printf("2. Both stop; B starts again first, A once B has sent its request %u times\n", REQUESTS_ALONE);
    stop_member(a);
    stop_member(b);
    start_member(b, &autotoxes[NODE]);

    uint64_t last_request = 0;
    uint32_t requests = 0;

    for (uint32_t i = 0; requests < REQUESTS_ALONE; ++i) {
        ck_assert_msg(i < REQUESTS_WAIT, "2: B sent its request %u times in 11 s, not %u", requests, REQUESTS_ALONE);
        iterate_all_wait(autotoxes, TOXES, ITERATION_INTERVAL);
        ++now_iter;

        const GC_Connection *to_a = connection_to(b, a);

        if (to_a != nullptr && requests_out_of_band(to_a) && to_a->last_handshake_request != last_request) {
            last_request = to_a->last_handshake_request;
            ++requests;
        }
    }

    const GC_Connection *to_a = connection_to(b, a);
    ck_assert(to_a != nullptr);
    ck_assert_msg(to_a->send_message_id == 2, "2: after its request out of band went %u times, B numbers its next "
                  "message %llu, not 2: A takes the request as message 1", requests,
                  (unsigned long long)to_a->send_message_id);

    start_member(a, &autotoxes[NODE]);
    Watch w = {false};
    wait_until_connected(autotoxes, &w, CONNECT_LIMIT_SECONDS, "2, B first");
    exchange_texts(autotoxes, "2, B first");
}

static void old_requester(AutoTox *autotoxes)
{
    printf("3. Both restart at once, and the member that keeps its request acts as a client up to 0.2.99\n");
    restart_both(autotoxes);

    Watch w = {false};
    w.act_old = true;
    wait_until_connected(autotoxes, &w, CONNECT_LIMIT_SECONDS, "3, an old requester");
    ck_assert_msg(w.old_requester != 0, "3: no member requested out of band as the closer one: the test tests nothing");

    const uint32_t old = w.old_requester;
    const uint32_t other = old == A ? B : A;
    const GC_Connection *old_side = connection_to(&autotoxes[old], &autotoxes[other]);
    const GC_Connection *new_side = connection_to(&autotoxes[other], &autotoxes[old]);
    ck_assert(old_side != nullptr && new_side != nullptr);
    ck_assert_msg(!old_side->is_pending_handshake_response && new_side->is_pending_handshake_response,
                  "3: the old member did not request and the other answer: the test tests nothing");
    printf("   member %u acted as a client up to 0.2.99 and requested; member %u answered\n", old, other);
    exchange_texts(autotoxes, "3, an old requester");
}

static void public_group_by_announce(AutoTox *autotoxes)
{
    AutoTox *a = &autotoxes[A];
    AutoTox *b = &autotoxes[B];
    State *a_state = (State *)a->state;
    State *b_state = (State *)b->state;

    printf("4. B joins a public group of A by its chat ID; they find each other by announces without an address\n");
    Tox_Err_Group_New err_new;
    a_state->group_number = tox_group_new(a->tox, TOX_GROUP_PRIVACY_STATE_PUBLIC, (const uint8_t *)GROUP_NAME,
                                          sizeof(GROUP_NAME) - 1, (const uint8_t *)NICK_A, sizeof(NICK_A) - 1,
                                          &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);

    uint8_t chat_id[TOX_GROUP_CHAT_ID_SIZE];
    Tox_Err_Group_State_Queries err_id;
    tox_group_get_chat_id(a->tox, a_state->group_number, chat_id, &err_id);
    ck_assert(err_id == TOX_ERR_GROUP_STATE_QUERIES_OK);

    Tox_Err_Group_Join err_join;
    b_state->group_number = tox_group_join(b->tox, chat_id, (const uint8_t *)NICK_B, sizeof(NICK_B) - 1, nullptr, 0,
                                           &err_join);
    ck_assert_msg(err_join == TOX_ERR_GROUP_JOIN_OK, "tox_group_join failed: error %d", err_join);
    keep_group_key(a);
    keep_group_key(b);

    Watch w = {false};
    wait_until_connected(autotoxes, &w, ANNOUNCE_CONNECT_LIMIT_SECONDS, "4, by an announce");
    // Each looks for the group's announces, so either may find the other first; a new group has no saved peers.
    ck_assert_msg(w.out_of_band[A] || w.out_of_band[B], "4: neither member requested out of band: the test tests "
                  "nothing");
    printf("   %s requested out of band\n",
           w.out_of_band[A] && w.out_of_band[B] ? "both" : w.out_of_band[A] ? "A" : "B");
    exchange_texts(autotoxes, "4, by an announce");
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
    printf("the node's TCP relay is on port %u\n", node_tcp_port);
    start_member(&autotoxes[A], &autotoxes[NODE]);
    start_member(&autotoxes[B], &autotoxes[NODE]);
    make_friends(autotoxes);

    private_group_restored(autotoxes);
    request_sent_again(autotoxes);
    old_requester(autotoxes);
    public_group_by_announce(autotoxes);

    for (uint32_t i = 0; i < TOXES; ++i) {
        tox_kill(autotoxes[i].tox);
        free(autotoxes[i].state);
        free(autotoxes[i].save_state);
    }

    printf("Test passed!\n");
#endif  // VANILLA_NACL

    return 0;
}
