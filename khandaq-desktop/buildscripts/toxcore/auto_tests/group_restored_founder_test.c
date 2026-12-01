/* KHANDAQ (gc deferred invite): a founder restored from its save connects to its group when the first member it meets
 * has just joined, and what it writes then reaches that member.
 *
 * Tox 1 (A) founds a private group, saves, and restarts from its save: the group loads connecting, and connects only
 * through a sync that an invite response starts. A invites its friend tox 0 (B), which joins and syncs from A. After
 * the handshake A sends B its own invite request; B, without the shared state yet, dropped it, so A never synced. It
 * sent no pings, and B timed it out after 58 s and came back through a new handshake, whose request it answered: A
 * connected 60 to 90 s after the join. Since 0.2.60 B sends a peer info request to a peer silent for 18 s
 * (GC_SILENT_PEER_PROBE_TIMEOUT), A answers it, and A stays connecting for good.
 *
 * A must be connected within 5 s of B's join, and still be at 20 s (past B's probe) and at 70 s (past the 58 s
 * timeout); a message A sends once connected reaches B within 5 s, once. Both toxes run the fix here, and A's request,
 * sent again after its state, connects A at once. A newcomer with the fix and an old founder: B answers A's kept
 * request once A has not pinged it for 15 s; a lab build of that half alone checks it with -DCONNECT_LIMIT_SECONDS=20.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/tox.h"
#include "check_compat.h"

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint32_t peer_joins;
    uint32_t self_joins;
    uint32_t texts_seen;
} State;

#include "auto_test_support.h"

#define GROUP_NAME "restored founder"
#define NICK_A "founder-a"
#define NICK_B "member-b"
#define TEXT "written once connected"

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define ITERATIONS(seconds) ((seconds) * 1000 / ITERATION_INTERVAL)
#define FRIENDS_WAIT ITERATIONS(300)
#define SETTLE ITERATIONS(5)
#define JOIN_WAIT ITERATIONS(60)
#ifndef CONNECT_LIMIT_SECONDS
#define CONNECT_LIMIT_SECONDS 5
#endif
#define CONNECT_LIMIT ITERATIONS(CONNECT_LIMIT_SECONDS)
#define TEXT_LIMIT ITERATIONS(5)
#define PROBE_CHECK ITERATIONS(20)
/* After B's join, how long A is watched: past the 58 s timeout. A lab build may watch longer (-DWATCH_SECONDS=150). */
#ifndef WATCH_SECONDS
#define WATCH_SECONDS 70
#endif
#define WATCH ITERATIONS(WATCH_SECONDS)
#define NEVER UINT32_MAX

#ifndef VANILLA_NACL

static uint32_t now_iter;

static double seconds_between(uint32_t from, uint32_t to)
{
    return (double)(to - from) * ITERATION_INTERVAL / 1000;
}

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

static void on_peer_join(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->peer_joins;
}

static void on_self_join(Tox *tox, uint32_t group_number, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->self_joins;
}

static void on_group_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                             const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    if (length == sizeof(TEXT) - 1 && memcmp(message, TEXT, length) == 0) {
        ++state->texts_seen;
    }
}

static void set_callbacks(const AutoTox *autotox)
{
    tox_callback_group_invite(autotox->tox, on_invite);
    tox_callback_group_peer_join(autotox->tox, on_peer_join);
    tox_callback_group_self_join(autotox->tox, on_self_join);
    tox_callback_group_message(autotox->tox, on_group_message);
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    ++now_iter;
}

static void bootstrap_off(const AutoTox *autotox, const AutoTox *node)
{
    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(node->tox, dht_key);
    const uint16_t dht_port = tox_self_get_udp_port(node->tox, nullptr);

    Tox_Err_Bootstrap err;
    tox_bootstrap(autotox->tox, "localhost", dht_port, dht_key, &err);
    ck_assert_msg(err == TOX_ERR_BOOTSTRAP_OK, "tox %u could not bootstrap off tox %u: error %d", autotox->index,
                  node->index, err);
}

static bool founder_connected(const AutoTox *a)
{
    const State *state = (const State *)a->state;
    Tox_Err_Group_Is_Connected err;
    const int32_t connected = tox_group_is_connected(a->tox, state->group_number, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_IS_CONNECTED_OK, "A has no group: error %d", err);
    return connected == 1;
}

static uint32_t peer_count(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;
    Tox_Err_Group_Peer_Query err;
    const uint32_t count = tox_group_peer_count(autotox->tox, state->group_number, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK, "tox %u has no group: error %d", autotox->index, err);
    return count;
}

#endif  // VANILLA_NACL

static void group_restored_founder_test(AutoTox *autotoxes)
{
#ifndef VANILLA_NACL
    AutoTox *b = &autotoxes[0];
    AutoTox *a = &autotoxes[1];
    State *b_state = (State *)b->state;
    State *a_state = (State *)a->state;

    Tox_Err_Group_New err_new;
    a_state->group_number = tox_group_new(a->tox, TOX_GROUP_PRIVACY_STATE_PRIVATE, (const uint8_t *)GROUP_NAME,
                                          sizeof(GROUP_NAME) - 1, (const uint8_t *)NICK_A, sizeof(NICK_A) - 1,
                                          &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);
    a_state->group_set = true;
    ck_assert_msg(founder_connected(a), "a group A has just made is not connected");

    iterate(autotoxes);

    /* B restarts too, not yet in any group: had it run on, it would keep A's old DHT key and its old connection to A
     * for a while, and the two might take minutes to meet again. Both come back as at the start of a test: A finds
     * the network through B. */
    printf("A restarts from its save, and B with it\n");
    save_autotox(a);
    save_autotox(b);
    reload(a);
    reload(b);
    set_callbacks(a);
    set_callbacks(b);
    ck_assert_msg(tox_group_get_number_groups(a->tox) == 1, "A's group did not come back from its save");
    ck_assert_msg(!founder_connected(a), "A's restored group starts connected: the test tests nothing");
    ck_assert_msg(tox_group_get_number_groups(b->tox) == 0, "B is in a group before A invites it");

    bootstrap_off(a, b);

    /* As run_auto_test() waits: both on the DHT, then the two friends. Then a few seconds more, so that each holds
     * the other's DHT address, which B takes from its friend connection when it gets A's invite confirmation
     * (handle_gc_invite_confirmed_packet()): without it, nor a TCP relay, B gives up on the invite. */
    for (uint32_t i = 0; !all_connected(autotoxes, 2); ++i) {
        ck_assert_msg(i < FRIENDS_WAIT, "A and B were not back on the DHT after their restart");
        iterate(autotoxes);
    }

    for (uint32_t i = 0; !all_friends_connected(autotoxes, 2); ++i) {
        ck_assert_msg(i < FRIENDS_WAIT, "A and B did not meet again after their restart");
        iterate(autotoxes);
    }

    for (uint32_t i = 0; i < SETTLE; ++i) {
        iterate(autotoxes);
    }

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(a->tox, a_state->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d", err_invite);
    const uint32_t invited_at = now_iter;

    /* B has joined once it is in the group and A has it as a member. */
    uint32_t joined_at = NEVER;
    uint32_t connected_at = NEVER;
    uint32_t sent_at = NEVER;
    uint32_t seen_at = NEVER;
    bool connected_at_probe = false;

    for (uint32_t i = 0;; ++i) {
        if (joined_at == NEVER) {
            ck_assert_msg(i < JOIN_WAIT, "B did not join A's group within 60 s of the invite");

            if (b_state->group_set && b_state->self_joins > 0 && a_state->peer_joins > 0) {
                joined_at = now_iter;
                printf("B joined %.1f s after the invite\n", seconds_between(invited_at, joined_at));
            }
        }

        const bool connected = founder_connected(a);

        if (connected && connected_at == NEVER) {
            connected_at = now_iter;

            if (joined_at != NEVER) {
                printf("A's group connected %.1f s after B joined\n", seconds_between(joined_at, connected_at));
            } else {
                printf("A's group connected before B was counted as joined\n");
            }
        }

        if (connected && sent_at == NEVER && joined_at != NEVER) {
            Tox_Err_Group_Send_Message err_send;
            tox_group_send_message(a->tox, a_state->group_number, TOX_MESSAGE_TYPE_NORMAL, (const uint8_t *)TEXT,
                                   sizeof(TEXT) - 1, nullptr, &err_send);
            ck_assert_msg(err_send == TOX_ERR_GROUP_SEND_MESSAGE_OK, "A could not write to the group: error %d",
                          err_send);
            sent_at = now_iter;
        }

        if (seen_at == NEVER && b_state->texts_seen > 0) {
            seen_at = now_iter;
            printf("B got A's message %.1f s after A sent it\n", seconds_between(sent_at, seen_at));
        }

        if (joined_at != NEVER && now_iter - joined_at == PROBE_CHECK) {
            connected_at_probe = connected;
            printf("20 s after B joined, past B's probe of a silent peer, A's group is %s\n",
                   connected ? "connected" : "still connecting");
        }

        if (joined_at != NEVER && now_iter - joined_at >= WATCH) {
            printf("%d s after B joined, A's group is %s\n", WATCH_SECONDS, connected ? "connected" : "still connecting");
            break;
        }

        iterate(autotoxes);
    }

    ck_assert_msg(connected_at != NEVER, "A's restored group was still connecting %d s after B joined: B dropped A's "
                  "invite request, and A never synced", WATCH_SECONDS);
    // A connects once B has the shared state, so it may come in the iteration B is counted as joined, never before.
    ck_assert_msg(connected_at >= joined_at && connected_at - joined_at <= CONNECT_LIMIT, "A's restored group "
                  "connected %.1f s after B joined, not within %d s", seconds_between(joined_at, connected_at),
                  CONNECT_LIMIT_SECONDS);
    ck_assert_msg(connected_at_probe, "A's group was not connected 20 s after B joined");
    ck_assert_msg(founder_connected(a), "A's group did not stay connected for %d s after B joined", WATCH_SECONDS);
    ck_assert_msg(sent_at != NEVER, "A never wrote to the group");
    ck_assert_msg(seen_at != NEVER && seen_at - sent_at <= TEXT_LIMIT, "B did not get A's message within 5 s");
    ck_assert_msg(b_state->texts_seen == 1, "B got A's message %u times", b_state->texts_seen);
    ck_assert_msg(peer_count(a) == 2 && peer_count(b) == 2, "A has %u peer(s) and B %u at the end, not 2 each",
                  peer_count(a), peer_count(b));

    printf("A's restored group connected with the member that had just joined, and stayed connected\n");
#endif  // VANILLA_NACL
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    run_auto_test(nullptr, 2, group_restored_founder_test, sizeof(State), &autotest_opts);

    return 0;
}
