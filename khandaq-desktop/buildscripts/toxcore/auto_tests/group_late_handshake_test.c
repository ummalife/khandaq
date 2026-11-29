/* KHANDAQ (gc held broadcasts, inbox #78): a member that joins over a network that delivers handshake datagrams twice,
 * the second time late, is confirmed, and what it writes at once reaches the group, once.
 *
 * Inbox #78: right after joining a group of two, a member's messages waited on its phone for minutes, while the other
 * member could not connect to the group. A peer sends its handshake response again until our acknowledgement reaches
 * it, and a handshake may go over UDP and over TCP: on a mobile network a copy of the response can come after the
 * packets that followed it. toxcore took such a copy again. It set the receive id back to 2 after the peer had sent
 * later packets and dropped the ones we acknowledged, so what the peer sent next waited for a packet it no longer held,
 * and neither side confirmed the other until a timeout dropped them both.
 *
 * Tox 0 (B) founds a private group and invites tox 1 (A). Every group handshake datagram either of them sends goes out
 * once more 0.6 s and once more 1.6 s later. A writes three plain group messages: the moment it has a confirmed peer,
 * 3 s after its peer join callback (as the iOS client sends what waits for a group), and once B has A. Both toxes
 * confirm each other within 30 s of the invite being accepted (without the change, never), and each message reaches
 * B exactly once.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef _WIN32
#include <netinet/in.h>
#include <sys/socket.h>
#endif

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

#define TEXTS 3

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint32_t joins;
    uint32_t texts_seen[TEXTS + 1];
} State;

#include "auto_test_support.h"

#define GROUP_NAME "late handshake"
#define NICK_B "member-b"
#define NICK_A "member-a"

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define FRIENDS_WAIT 3000
#define INVITE_WAIT 3000
#define JOIN_WAIT (30 * 1000 / ITERATION_INTERVAL)
#define AFTER_WAIT (20 * 1000 / ITERATION_INTERVAL)
#define IOS_FLUSH_DELAY (3 * 1000 / ITERATION_INTERVAL)
#define NEVER UINT32_MAX

#define MAX_LATE_COPIES 64
#define MAX_DATAGRAM 2048

#if !defined(VANILLA_NACL) && !defined(_WIN32)

/* Each group handshake datagram goes out once more this many iterations later: 0.6 s and 1.6 s. */
static const uint32_t late_delays[] = {3, 8};

/* The Network's sockaddr, as network.c lays it out. */
struct Network_Addr {
    struct sockaddr_storage addr;
    size_t size;
};

typedef struct Late_Copy {
    bool used;
    uint32_t due;
    int sock;
    uint8_t data[MAX_DATAGRAM];
    size_t length;
    Network_Addr addr;
} Late_Copy;

static Late_Copy late_copies[MAX_LATE_COPIES];
static uint32_t now_iter;
static uint32_t late_sent;
static uint8_t b_key[TOX_GROUP_PEER_PUBLIC_KEY_SIZE];  /* B's key in the group, which its handshake datagrams carry */
static bool b_key_set;
/* The late copies of B's handshake datagrams that came to A when A held B handshaked. */
static uint32_t late_from_b_to_handshaked;
static Network_Funcs late_funcs;
static Network late_network;
static Tox_System late_system;

static void keep_late_copy(int sock, const uint8_t *buf, size_t len, const Network_Addr *addr, uint32_t delay)
{
    for (uint32_t i = 0; i < MAX_LATE_COPIES; ++i) {
        Late_Copy *copy = &late_copies[i];

        if (!copy->used) {
            copy->used = true;
            copy->due = now_iter + delay;
            copy->sock = sock;
            memcpy(copy->data, buf, len);
            copy->length = len;
            copy->addr = *addr;
            return;
        }
    }

    ck_abort_msg("more than %d late copies at once", MAX_LATE_COPIES);
}

static int late_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    if (len > 0 && len <= MAX_DATAGRAM && buf[0] == NET_PACKET_GC_HANDSHAKE) {
        for (size_t i = 0; i < sizeof(late_delays) / sizeof(late_delays[0]); ++i) {
            keep_late_copy(sock, buf, len, addr, late_delays[i]);
        }
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

/** Whether the friend connection of `autotox` to its only friend is direct, at an address the group can take. */
static bool friend_is_direct(const AutoTox *autotox)
{
    if (tox_friend_get_connection_status(autotox->tox, 0, nullptr) != TOX_CONNECTION_UDP) {
        return false;
    }

    /* The address an invite gives the group connection (copy_friend_ip_port_to_gconn() in group_chats.c): without
     * it, and with no TCP relay in the test, the two toxes would never handshake at all. */
    const Messenger *m = autotox->tox->m;
    const Friend_Conn *connection = get_conn(m->fr_c, m->friendlist[0].friendcon_id);
    return connection != nullptr && ipport_isset(friend_conn_get_dht_ip_port(connection));
}

/** Whether A holds B, handshaked. */
static bool a_has_b_handshaked(const AutoTox *autotoxes)
{
    const State *a_state = (const State *)autotoxes[1].state;

    if (!a_state->group_set || !b_key_set) {
        return false;
    }

    const GC_Chat *chat = gc_get_group(autotoxes[1].tox->m->group_handler, a_state->group_number);

    if (chat == nullptr) {
        return false;
    }

    const int peer_number = get_peer_number_of_enc_pk(chat, b_key, false);

    if (peer_number <= 0) {
        return false;
    }

    const GC_Connection *gconn = get_gc_connection(chat, peer_number);
    return gconn != nullptr && gconn->handshaked;
}

static void send_late_copies(const AutoTox *autotoxes)
{
    const Network *ns = system_network();
    const bool handshaked = a_has_b_handshaked(autotoxes);

    for (uint32_t i = 0; i < MAX_LATE_COPIES; ++i) {
        Late_Copy *copy = &late_copies[i];

        if (copy->used && copy->due <= now_iter) {
            copy->used = false;
            ns->funcs->sendto(ns->obj, copy->sock, copy->data, copy->length, &copy->addr);
            ++late_sent;

            /* A handshake datagram starts with its sender's key in the group. */
            if (handshaked && copy->length > 1 + ENC_PUBLIC_KEY_SIZE
                    && memcmp(copy->data + 1, b_key, ENC_PUBLIC_KEY_SIZE) == 0) {
                ++late_from_b_to_handshaked;
            }
        }
    }
}

static void iterate(AutoTox *autotoxes)
{
    send_late_copies(autotoxes);
    iterate_all_wait(autotoxes, 2, ITERATION_INTERVAL);
    ++now_iter;
}

static double seconds_since(uint32_t iteration)
{
    return (double)(now_iter - iteration) * ITERATION_INTERVAL / 1000;
}

static void on_invite(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    Tox_Err_Group_Invite_Accept err;
    state->group_number = tox_group_invite_accept(tox, friend_number, invite_data, length,
                          (const uint8_t *)NICK_A, sizeof(NICK_A) - 1, nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox_group_invite_accept failed: error %d", err);
    state->group_set = true;
}

static void on_peer_join(Tox *tox, uint32_t group_number, uint32_t peer_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->joins;
}

static void on_group_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                             const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    if (length == 6 && memcmp(message, "text-", 5) == 0 && message[5] >= '1' && message[5] <= '0' + TEXTS) {
        ++state->texts_seen[message[5] - '0'];
    }
}

/** A sends the plain group message "text-`n`". */
static void send_text(const AutoTox *autotoxes, int n, uint32_t *sent_at)
{
    const State *a_state = (const State *)autotoxes[1].state;
    char text[8];
    snprintf(text, sizeof(text), "text-%d", n);

    Tox_Err_Group_Send_Message err;
    tox_group_send_message(autotoxes[1].tox, a_state->group_number, TOX_MESSAGE_TYPE_NORMAL, (const uint8_t *)text, 6,
                           nullptr, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_SEND_MESSAGE_OK, "A could not send text-%d: error %d", n, err);
    *sent_at = now_iter;
}

#endif  // !VANILLA_NACL && !_WIN32

static void group_late_handshake_test(AutoTox *autotoxes)
{
#if !defined(VANILLA_NACL) && !defined(_WIN32)

    for (uint32_t i = 0; i < 2; ++i) {
        tox_callback_group_peer_join(autotoxes[i].tox, on_peer_join);
        tox_callback_group_message(autotoxes[i].tox, on_group_message);
    }

    tox_callback_group_invite(autotoxes[1].tox, on_invite);

    State *b_state = (State *)autotoxes[0].state;
    State *a_state = (State *)autotoxes[1].state;

    /* An invite gives the group connection the address of the friend connection. */
    for (uint32_t i = 0; !friend_is_direct(&autotoxes[0]) || !friend_is_direct(&autotoxes[1]); ++i) {
        ck_assert_msg(i < FRIENDS_WAIT, "the friend connections never went direct");
        iterate(autotoxes);
    }

    Tox_Err_Group_New err_new;
    b_state->group_number = tox_group_new(autotoxes[0].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                          (const uint8_t *)GROUP_NAME, sizeof(GROUP_NAME) - 1,
                                          (const uint8_t *)NICK_B, sizeof(NICK_B) - 1, &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "tox_group_new failed: error %d", err_new);
    b_state->group_set = true;

    Tox_Err_Group_Self_Query err_key;
    tox_group_self_get_public_key(autotoxes[0].tox, b_state->group_number, b_key, &err_key);
    ck_assert_msg(err_key == TOX_ERR_GROUP_SELF_QUERY_OK, "B has no key in the group: error %d", err_key);
    b_key_set = true;

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(autotoxes[0].tox, b_state->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "tox_group_invite_friend failed: error %d",
                  err_invite);

    for (uint32_t i = 0; !a_state->group_set; ++i) {
        ck_assert_msg(i < INVITE_WAIT, "A never got the invite");
        iterate(autotoxes);
    }

    const uint32_t accepted_at = now_iter;
    printf("A accepted the invite; every group handshake datagram goes out twice more, 0.6 s and 1.6 s later\n");

    uint32_t a_has_b_at = NEVER;
    uint32_t a_join_at = NEVER;
    uint32_t b_has_a_at = NEVER;
    uint32_t sent_at[TEXTS + 1] = {NEVER, NEVER, NEVER, NEVER};

    for (uint32_t i = 0;; ++i) {
        Tox_Err_Group_Peer_Query count_err;
        const uint32_t count = tox_group_peer_count(autotoxes[1].tox, a_state->group_number, &count_err);
        ck_assert_msg(count_err == TOX_ERR_GROUP_PEER_QUERY_OK, "A has no group: error %d", count_err);

        if (a_has_b_at == NEVER && count > 1) {
            a_has_b_at = now_iter;
            printf("   A has a confirmed peer %.1f s after it accepted the invite\n", seconds_since(accepted_at));
        }

        if (a_join_at == NEVER && a_state->joins > 0) {
            a_join_at = now_iter;
        }

        if (b_has_a_at == NEVER && b_state->joins > 0) {
            b_has_a_at = now_iter;
            printf("   B has A %.1f s after A accepted the invite\n", seconds_since(accepted_at));
        }

        /* text-1: the moment A has a confirmed peer. */
        if (sent_at[1] == NEVER && count > 1) {
            send_text(autotoxes, 1, &sent_at[1]);
        }

        /* text-2: as the iOS client sends what waits for a group, 3 s after A's peer join callback. */
        if (sent_at[2] == NEVER && a_join_at != NEVER && now_iter - a_join_at >= IOS_FLUSH_DELAY && count > 1) {
            send_text(autotoxes, 2, &sent_at[2]);
        }

        /* text-3: once B has A as well. */
        if (sent_at[3] == NEVER && b_has_a_at != NEVER && count > 1) {
            send_text(autotoxes, 3, &sent_at[3]);
        }

        if (i == JOIN_WAIT) {
            ck_assert_msg(a_has_b_at != NEVER, "A had no confirmed peer 30 s after it accepted the invite: the join is "
                          "stuck (%u late handshake copies went out, %u of B's came to A when A held B handshaked)",
                          late_sent, late_from_b_to_handshaked);
            ck_assert_msg(b_has_a_at != NEVER, "B did not have A 30 s after A accepted the invite: the join is stuck");
        }

        if (i >= JOIN_WAIT + AFTER_WAIT) {
            break;
        }

        iterate(autotoxes);
    }

    printf("late handshake copies: %u went out, %u of B's came to A when A held B handshaked\n", late_sent,
           late_from_b_to_handshaked);
    ck_assert_msg(late_from_b_to_handshaked > 0, "no late copy of B's handshake datagrams came to A once A held B "
                  "handshaked: the test tests nothing");

    for (int n = 1; n <= TEXTS; ++n) {
        ck_assert_msg(sent_at[n] != NEVER, "A never sent text-%d", n);
        ck_assert_msg(b_state->texts_seen[n] == 1, "B had text-%d %u time(s)", n, b_state->texts_seen[n]);
    }

    printf("each of the %d texts reached B once\n", TEXTS);
#endif  // !VANILLA_NACL && !_WIN32
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);

#if !defined(VANILLA_NACL) && !defined(_WIN32)
    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    late_funcs = *system_ns->funcs;
    late_funcs.sendto = late_sendto;
    late_network.funcs = &late_funcs;
    late_network.obj = nullptr;
    late_system = tox_default_system();
    late_system.ns = &late_network;
    tox_options_set_operating_system(options, &late_system);
#endif

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    run_auto_test(options, 2, group_late_handshake_test, sizeof(State), &autotest_opts);

    tox_options_free(options);

    return 0;
}
