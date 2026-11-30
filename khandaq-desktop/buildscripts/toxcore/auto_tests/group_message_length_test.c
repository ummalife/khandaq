/* KHANDAQ (gc held broadcasts, private message length): a group message of TOX_GROUP_MAX_MESSAGE_LENGTH bytes reaches
 * its peer, to the group or private, plain or action.
 *
 * tox_group_send_private_message() takes a message of up to TOX_GROUP_MAX_MESSAGE_LENGTH bytes and sends it after a
 * byte with its type, and the receiver held the message and that byte to the same limit (handle_gc_private_message()):
 * a private message of exactly TOX_GROUP_MAX_MESSAGE_LENGTH bytes was refused, and its last fragment never
 * acknowledged. Its sender sent it again until it dropped the peer as stuck, GC_CONFIRMED_PEER_TIMEOUT (58 s) later,
 * and what it had sent the peer meanwhile went too: here the four messages after it, none of which came. A message
 * to the group was taken, as handle_gc_message() holds it with its pseudo id to MAX_GC_MESSAGE_RAW_SIZE.
 *
 * Two toxes in one group, connected over UDP. Tox 1 sends tox 0, one after the other: a private message and a private
 * action of TOX_GROUP_MAX_MESSAGE_LENGTH bytes, a message and an action of that length to the group, then a short
 * private message. Tox 0 gets each once, with the bytes and the type tox 1 sent, in that order, and the last one
 * within MAX_DELIVERY_ITERATIONS.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/tox.h"
#include "check_compat.h"

typedef enum Sent {
    SENT_PRIVATE_MESSAGE,
    SENT_PRIVATE_ACTION,
    SENT_GROUP_MESSAGE,
    SENT_GROUP_ACTION,
    SENT_PRIVATE_END,
    SENTS,
} Sent;

typedef struct Sent_Spec {
    const char *name;
    bool private_message;
    Tox_Message_Type type;
    size_t length;
} Sent_Spec;

static const Sent_Spec sent_specs[SENTS] = {
    {"private message, TOX_GROUP_MAX_MESSAGE_LENGTH bytes", true, TOX_MESSAGE_TYPE_NORMAL,
     TOX_GROUP_MAX_MESSAGE_LENGTH},
    {"private action, TOX_GROUP_MAX_MESSAGE_LENGTH bytes", true, TOX_MESSAGE_TYPE_ACTION, TOX_GROUP_MAX_MESSAGE_LENGTH},
    {"group message, TOX_GROUP_MAX_MESSAGE_LENGTH bytes", false, TOX_MESSAGE_TYPE_NORMAL, TOX_GROUP_MAX_MESSAGE_LENGTH},
    {"group action, TOX_GROUP_MAX_MESSAGE_LENGTH bytes", false, TOX_MESSAGE_TYPE_ACTION, TOX_GROUP_MAX_MESSAGE_LENGTH},
    {"private message, 16 bytes", true, TOX_MESSAGE_TYPE_NORMAL, 16},
};

typedef struct State {
    uint32_t group_number;
    uint32_t peer_id;
    bool peer_joined;

    /* What tox 0 had of each message tox 1 sent: copies, copies not as sent, and when the first came. */
    uint32_t callbacks[SENTS];
    uint32_t wrong[SENTS];
    uint32_t arrival[SENTS];
    uint32_t arrivals;
    uint32_t arrival_iteration[SENTS];
    uint32_t other;
} State;

#include "auto_test_support.h"

#define GROUP_NAME "message length"
#define NICK "peer"

/* Iterations to meet in the group and go direct (an iteration is 200 ms of tox time). */
#define MAX_ITERATIONS 20000
/* Iterations from the sends to the last message: 10 s. */
#define MAX_DELIVERY_ITERATIONS 50
/* How long to watch for the messages: 2 minutes, past the time a peer that stops acknowledging is dropped. */
#define MAX_WATCH_ITERATIONS 600

static uint32_t iteration;

/** Byte `k` of message `sent`: its number, then letters. */
static uint8_t sent_byte(Sent sent, size_t k)
{
    return k == 0 ? (uint8_t)('0' + sent) : (uint8_t)('a' + (k * 7 + sent) % 26);
}

static void take(State *state, bool private_message, Tox_Message_Type type, const uint8_t *message, size_t length)
{
    const int sent = length > 0 ? message[0] - '0' : -1;

    if (sent < 0 || sent >= SENTS || sent_specs[sent].private_message != private_message) {
        ++state->other;
        return;
    }

    bool right = type == sent_specs[sent].type && length == sent_specs[sent].length;

    for (size_t k = 0; right && k < length; ++k) {
        right = message[k] == sent_byte((Sent)sent, k);
    }

    if (!right) {
        ++state->wrong[sent];
    }

    if (state->callbacks[sent]++ == 0) {
        state->arrival[sent] = ++state->arrivals;
        state->arrival_iteration[sent] = iteration;
    }
}

static void group_invite_handler(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                                 const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    Tox_Err_Group_Invite_Accept err;
    state->group_number = tox_group_invite_accept(tox, friend_number, invite_data, length, (const uint8_t *)NICK,
                          sizeof(NICK) - 1, nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox_group_invite_accept failed: error %d", err);
}

static void group_peer_join_handler(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    state->peer_id = peer_id;
    state->peer_joined = true;
}

static void group_message_handler(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                                  const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    take((State *)autotox->state, false, type, message, length);
}

static void group_private_message_handler(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
        const uint8_t *message, size_t length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    take((State *)autotox->state, true, type, message, length);
}

/** Tox 1 sends tox 0 every message, in their order. */
static void send_all(const AutoTox *autotoxes)
{
    const State *state = (const State *)autotoxes[1].state;
    uint8_t message[TOX_GROUP_MAX_MESSAGE_LENGTH];

    for (int k = 0; k < SENTS; ++k) {
        const Sent sent = (Sent)k;

        for (size_t i = 0; i < sent_specs[sent].length; ++i) {
            message[i] = sent_byte(sent, i);
        }

        bool taken;
        int err;

        if (sent_specs[sent].private_message) {
            Tox_Err_Group_Send_Private_Message private_err;
            taken = tox_group_send_private_message(autotoxes[1].tox, state->group_number, state->peer_id,
                                                   sent_specs[sent].type, message, sent_specs[sent].length,
                                                   &private_err);
            err = private_err;
        } else {
            Tox_Err_Group_Send_Message group_err;
            taken = tox_group_send_message(autotoxes[1].tox, state->group_number, sent_specs[sent].type, message,
                                           sent_specs[sent].length, nullptr, &group_err);
            err = group_err;
        }

        ck_assert_msg(taken, "tox 1 could not send the %s: error %d", sent_specs[sent].name, err);
    }
}

static void group_message_length_test(AutoTox *autotoxes)
{
    State *state0 = (State *)autotoxes[0].state;
    State *state1 = (State *)autotoxes[1].state;

    for (uint32_t i = 0; i < 2; ++i) {
        tox_callback_group_peer_join(autotoxes[i].tox, group_peer_join_handler);
        tox_callback_group_message(autotoxes[i].tox, group_message_handler);
        tox_callback_group_private_message(autotoxes[i].tox, group_private_message_handler);
    }

    tox_callback_group_invite(autotoxes[1].tox, group_invite_handler);

    Tox_Err_Group_New err_new;
    state0->group_number = tox_group_new(autotoxes[0].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                         (const uint8_t *)GROUP_NAME, sizeof(GROUP_NAME) - 1, (const uint8_t *)NICK,
                                         sizeof(NICK) - 1, &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(autotoxes[0].tox, state0->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d",
                  err_invite);

    for (uint32_t i = 0; !(state0->peer_joined && state1->peer_joined); ++i) {
        ck_assert_msg(i < MAX_ITERATIONS, "the toxes never met in the group");
        iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    }

    for (uint32_t i = 0;; ++i) {
        const Tox_Connection conn0 = tox_group_peer_get_connection_status(autotoxes[0].tox, state0->group_number,
                                     state0->peer_id, nullptr);
        const Tox_Connection conn1 = tox_group_peer_get_connection_status(autotoxes[1].tox, state1->group_number,
                                     state1->peer_id, nullptr);

        if (conn0 == TOX_CONNECTION_UDP && conn1 == TOX_CONNECTION_UDP) {
            break;
        }

        ck_assert_msg(i < MAX_ITERATIONS, "the group connection never went direct over UDP (%d, %d)", conn0, conn1);
        iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    }

    send_all(autotoxes);

    for (iteration = 1; iteration <= MAX_WATCH_ITERATIONS && state0->callbacks[SENT_PRIVATE_END] == 0; ++iteration) {
        iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    }

    // A few more, for copies.
    for (uint32_t i = 0; i < 25; ++i, ++iteration) {
        iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    }

    for (int k = 0; k < SENTS; ++k) {
        printf("%s: %s (callbacks: %u, not as sent: %u, arrival: %u, after %.1f s)\n", sent_specs[k].name,
               state0->callbacks[k] > 0 ? "DELIVERED" : "LOST", state0->callbacks[k], state0->wrong[k],
               state0->arrival[k], state0->arrival_iteration[k] * ITERATION_INTERVAL / 1000.0);
    }

    printf("other messages: %u\n", state0->other);

    for (int k = 0; k < SENTS; ++k) {
        ck_assert_msg(state0->callbacks[k] == 1 && state0->wrong[k] == 0,
                      "tox 0 had the %s %u time(s), %u of them not as tox 1 sent it", sent_specs[k].name,
                      state0->callbacks[k], state0->wrong[k]);
        ck_assert_msg(state0->arrival[k] == (uint32_t)k + 1, "the %s came as message %u of tox 1, not %d",
                      sent_specs[k].name, state0->arrival[k], k + 1);
    }

    ck_assert_msg(state0->arrival_iteration[SENT_PRIVATE_END] <= MAX_DELIVERY_ITERATIONS,
                  "the last message came after %.1f s", state0->arrival_iteration[SENT_PRIVATE_END] * 0.2);
    ck_assert_msg(state0->other == 0, "tox 0 had %u other message(s)", state0->other);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    run_auto_test(nullptr, 2, group_message_length_test, sizeof(State), &autotest_opts);

    return 0;
}
