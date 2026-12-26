/* KHANDAQ (gc join sync): a member that comes back from its save while a peer still holds it connects at once.
 *
 * Only a sync response, the answer to a sync request that asks for the member list, ends a join
 * (handle_gc_sync_response()). The answer to our invite request asks for it, but a member sends one sync request in
 * GC_SYNC_REQUEST_LIMIT seconds, to any peer. A peer that still holds a member as confirmed when it comes back from
 * its save, within the 58 s after which the peer drops a member it hears nothing from, takes the member's new
 * handshake on the connection it has, sends its own peer info at once, and pings the member on its old schedule. A
 * ping that came before the member's invite request reached the peer made the member ask for the group's state alone
 * (a save keeps no list of sanctions, so the ping showed a newer one); the answer to the invite request came within
 * the limit, so the request for the member list was not sent, and nothing asked again: the member stayed connecting,
 * with no join callback and no ping of its own. And a peer sends no member list to a member that is not on its first
 * sync within GC_SYNC_RESPONSE_PEER_LIST_LIMIT (3) seconds after it sent one to anybody
 * (sync_response_send_peers()): the request of a member that came back was such a request, as the peer counted the
 * syncs of the member's earlier session, so a member list the peer had just sent to another member made it go
 * unanswered.
 *
 * Each scenario: tox 0 (the keeper) founds a private group and invites tox 1 (the member), which joins. Once the
 * keeper's last answer to a sync request of the member is 15 s old, the member saves and stops, every group datagram
 * it would send on the way down lost, as when an app is stopped, and starts again from its save at once, on the UDP
 * port it had. Its invite request to the keeper is lost on the way, as a first copy that went by a relay with no
 * route yet; a copy toxcore sends again goes through once the scenario frees it. What the member sends after its
 * invite request waits at the keeper until that request comes, as toxcore hands lossless packets on in order. If the
 * first copy of the invite request goes out only after the member's first sync request, no copy is lost, and the
 * keeper's answer to it still comes after that sync request.
 *
 * Scenario "two": the invite request is freed once the member has sent its first sync request after the start. The
 * member must be connected (its join callback) within 5 s after the keeper answers its invite request, on a sync
 * response the keeper sends it in that time; then it writes into the group, the keeper writes back, and each text
 * arrives once.
 *
 * Scenario "three": tox 2 (the third) is invited once the member has sent its first sync request after the start,
 * and joins. The invite request is freed once the keeper has sent the third the member list, which names the member,
 * so that the keeper takes what the member sent less than 3 s after that list. The member and the third reach each
 * other only through the keeper here: their handshakes are lost on the way, so the member connects only by a sync
 * response of the keeper's. The member must be connected within 5 s after the keeper answers its invite request, on
 * a sync response the keeper sends it in that time.
 *
 * Guards, without which the scenario tests nothing: the keeper never drops the member, and holds it confirmed when
 * the member's first sync request goes; the keeper answers the member's invite request, after that sync request; in
 * "three", the keeper took what the member sent less than 3 s after it sent the third the member list.
 *
 * GROUP_JOIN_SYNC_SCENARIO=two|three runs one scenario; GROUP_JOIN_SYNC_TRACE=1 prints the group packets of
 * interest.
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

#define KEEPER 0
#define MEMBER 1
#define THIRD 2
#define MAX_TOXES 3

typedef struct State {
    uint32_t group_number;
    bool group_set;
    uint32_t self_join_at;  /* the iteration of the last join callback */
    uint32_t peer_exits;
    uint32_t texts_seen[MAX_TOXES];  /* how many times "text-<k>" of tox k came */
} State;

#include "auto_test_support.h"

#define GROUP_NAME "join sync"
#define NICK "member"

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define ITERATIONS(seconds) ((seconds) * 1000 / ITERATION_INTERVAL)
#define FRIENDS_WAIT ITERATIONS(300)
#define JOIN_WAIT ITERATIONS(60)
#define QUIET_WAIT ITERATIONS(60)
#define REQUEST_WAIT ITERATIONS(40)
#define THIRD_WAIT ITERATIONS(30)
#define JOIN_LIMIT ITERATIONS(5)
#define LIST_LIMIT ITERATIONS(3)
#define WATCH ITERATIONS(30)
#define TEXT_DELAY ITERATIONS(1)
#define TEXT_WAIT ITERATIONS(10)
#define NEVER UINT32_MAX

/* The flags of a sync request, as group_chats.c sets them. */
#define FLAG_PEERS 0x01
#define FLAG_TOPIC 0x02
#define FLAG_STATE 0x04

#define MAX_DATAGRAM 65536

#ifndef VANILLA_NACL

/* What the toxes send each other in the group after the member's start from its save, seen in the Network's sendto,
 * each by the iteration it first went out (NEVER: not yet). */
typedef struct Wire {
    AutoTox *autotoxes;
    uint32_t tox_count;
    uint8_t keys[MAX_TOXES][ENC_PUBLIC_KEY_SIZE];  /* the key of each tox in the group, as its datagrams carry it */
    bool key_set[MAX_TOXES];
    bool trace;

    bool member_stopping;  /* every group datagram of the member is lost */
    bool apart;            /* the member and the third reach each other only through the keeper */
    bool watching;         /* after the member's start from its save */
    bool cut;              /* the member's invite requests to the keeper are lost */
    uint32_t invites_cut;
    uint32_t handshakes_apart;

    uint32_t member_sync_request_at;
    uint16_t member_sync_flags;
    uint32_t member_sync_requests;
    uint32_t member_ping_at;
    uint32_t keeper_invite_response_at;
    uint32_t keeper_state_at;  /* the keeper's shared state to the member: it took a sync request of the member */
    uint32_t keeper_sync_response_at;
    uint32_t keeper_sync_responses;
    uint32_t keeper_list_to_third_at;  /* a sync response of the keeper to the third that names a member */
} Wire;

static Wire wire;
static uint32_t now_iter;
static uint8_t plain[MAX_DATAGRAM];
static Network_Funcs join_funcs;
static Network join_network;
static Tox_System join_system;

static const char *tox_name(int index)
{
    switch (index) {
        case KEEPER:
            return "keeper";

        case MEMBER:
            return "member";

        case THIRD:
            return "third";

        default:
            return "?";
    }
}

static int tox_of_key(const Wire *w, const uint8_t *key)
{
    for (uint32_t i = 0; i < w->tox_count; ++i) {
        if (w->key_set[i] && memcmp(w->keys[i], key, ENC_PUBLIC_KEY_SIZE) == 0) {
            return (int)i;
        }
    }

    return -1;
}

typedef struct Datagram {
    int to;
    uint8_t type;
    const uint8_t *payload;
    int32_t payload_length;
} Datagram;

/** Reads a lossless or lossy group datagram of tox `from` with the session keys of its connections: its receiver
 * among the toxes, its group packet type and its payload. Returns false if no key of the sender opens it. */
static bool read_datagram(const Wire *w, int from, const uint8_t *buf, size_t len, Datagram *out)
{
    const AutoTox *sender = &w->autotoxes[from];
    const State *state = (const State *)sender->state;

    if (!sender->alive || !state->group_set) {
        return false;
    }

    const GC_Chat *chat = gc_get_group(sender->tox->m->group_handler, state->group_number);

    if (chat == nullptr) {
        return false;
    }

    const size_t head = 1 + ENC_PUBLIC_KEY_SIZE;

    if (len <= head + CRYPTO_NONCE_SIZE + CRYPTO_MAC_SIZE || len - head - CRYPTO_NONCE_SIZE > MAX_DATAGRAM) {
        return false;
    }

    const uint8_t *nonce = buf + head;
    const uint8_t *encrypted = nonce + CRYPTO_NONCE_SIZE;
    const size_t encrypted_length = len - head - CRYPTO_NONCE_SIZE;

    for (uint32_t i = 1; i < chat->numpeers; ++i) {
        const GC_Connection *gconn = get_gc_connection(chat, i);

        if (gconn == nullptr) {
            continue;
        }

        const int32_t plain_length = decrypt_data_symmetric(gconn->session_shared_key, nonce, encrypted,
                                     encrypted_length, plain);

        if (plain_length <= 0) {
            continue;
        }

        /* The padding, the type, and the message id of a lossless packet (group_packet_wrap()). */
        int32_t at = 0;

        while (at < plain_length && plain[at] == 0) {
            ++at;
        }

        if (at >= plain_length) {
            return false;
        }

        out->type = plain[at];
        at += 1 + (buf[0] == NET_PACKET_GC_LOSSLESS ? (int32_t)sizeof(uint64_t) : 0);
        out->payload = plain + at;
        out->payload_length = plain_length - at;
        out->to = tox_of_key(w, gconn->addr.public_key);
        return out->payload_length >= 0;
    }

    return false;
}

static void first_at(uint32_t *at)
{
    if (*at == NEVER) {
        *at = now_iter;
    }
}

/** Whether a group datagram between `from` and `to` is lost because the member and the third are kept apart. */
static bool kept_apart(const Wire *w, int from, int to)
{
    return w->apart && ((from == MEMBER && to != KEEPER) || (to == MEMBER && from != KEEPER));
}

/** Notes what a datagram tells, and returns true if it is lost on the way. */
static bool watch_datagram(Wire *w, int from, const Datagram *d)
{
    if (w->trace && d->type != GP_MESSAGE_ACK) {
        printf("   [%5.1f s] %s -> %s: group packet 0x%02x, %d bytes\n",
               (double)now_iter * ITERATION_INTERVAL / 1000, tox_name(from), tox_name(d->to), d->type,
               d->payload_length);
    }

    if (kept_apart(w, from, d->to)) {
        return true;
    }

    if (from == MEMBER && d->to == KEEPER) {
        if (d->type == GP_INVITE_REQUEST && w->cut) {
            ++w->invites_cut;
            return true;
        }

        if (d->type == GP_SYNC_REQUEST && d->payload_length >= 2) {
            ++w->member_sync_requests;

            if (w->member_sync_request_at == NEVER) {
                w->member_sync_request_at = now_iter;
                net_unpack_u16(d->payload, &w->member_sync_flags);
            }
        }

        if (d->type == GP_PING) {
            first_at(&w->member_ping_at);
        }
    }

    if (from == KEEPER && d->to == MEMBER) {
        if (d->type == GP_INVITE_RESPONSE) {
            first_at(&w->keeper_invite_response_at);
        }

        if (d->type == GP_SHARED_STATE) {
            first_at(&w->keeper_state_at);
        }

        if (d->type == GP_SYNC_RESPONSE) {
            ++w->keeper_sync_responses;
            first_at(&w->keeper_sync_response_at);
        }
    }

    if (from == KEEPER && d->to == THIRD && d->type == GP_SYNC_RESPONSE && d->payload_length > 0) {
        first_at(&w->keeper_list_to_third_at);
    }

    return false;
}

static int join_sendto(void *obj, int sock, const uint8_t *buf, size_t len, const Network_Addr *addr)
{
    Wire *w = (Wire *)obj;

    if (len > 1 + ENC_PUBLIC_KEY_SIZE && (buf[0] == NET_PACKET_GC_HANDSHAKE || buf[0] == NET_PACKET_GC_LOSSLESS
                                          || buf[0] == NET_PACKET_GC_LOSSY)) {
        const int from = tox_of_key(w, buf + 1);

        if (from == MEMBER && w->member_stopping) {
            /* As if the app was stopped before it sent them. */
            return (int)len;
        }

        if (buf[0] == NET_PACKET_GC_HANDSHAKE) {
            /* [type][sender's key][receiver's key][nonce][encrypted] */
            if (len > 1 + 2 * ENC_PUBLIC_KEY_SIZE
                    && kept_apart(w, from, tox_of_key(w, buf + 1 + ENC_PUBLIC_KEY_SIZE))) {
                ++w->handshakes_apart;
                return (int)len;
            }
        } else {
            Datagram d;

            if (w->watching && from >= 0 && read_datagram(w, from, buf, len, &d) && watch_datagram(w, from, &d)) {
                /* As if it went out and was lost on the way. */
                return (int)len;
            }
        }
    }

    const Network *ns = system_network();
    return ns->funcs->sendto(ns->obj, sock, buf, len, addr);
}

static void iterate(AutoTox *autotoxes)
{
    iterate_all_wait(autotoxes, wire.tox_count, ITERATION_INTERVAL);
    ++now_iter;
}

static double seconds(uint32_t from, uint32_t to)
{
    return ((double)to - (double)from) * ITERATION_INTERVAL / 1000;
}

static double seconds_or_never(uint32_t from, uint32_t to)
{
    return to == NEVER || from == NEVER ? -1.0 : seconds(from, to);
}

/** Whether the friend connection of `autotox` to its friend `friend_number` is direct, at an address the group
 * can take: an invite gives the group connection the address of the friend connection, and there is no TCP relay. */
static bool friend_is_direct(const AutoTox *autotox, uint32_t friend_number)
{
    if (tox_friend_get_connection_status(autotox->tox, friend_number, nullptr) != TOX_CONNECTION_UDP) {
        return false;
    }

    const Messenger *m = autotox->tox->m;
    const Friend_Conn *connection = get_conn(m->fr_c, m->friendlist[friend_number].friendcon_id);
    return connection != nullptr && ipport_isset(friend_conn_get_dht_ip_port(connection));
}

static const GC_Connection *connection_of(const AutoTox *autotox, int peer)
{
    const State *state = (const State *)autotox->state;

    if (!autotox->alive || !state->group_set || !wire.key_set[peer]) {
        return nullptr;
    }

    const GC_Chat *chat = gc_get_group(autotox->tox->m->group_handler, state->group_number);

    if (chat == nullptr) {
        return nullptr;
    }

    const int peer_number = get_peer_number_of_enc_pk(chat, wire.keys[peer], false);
    return peer_number > 0 ? get_gc_connection(chat, peer_number) : nullptr;
}

static void set_key(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;
    Tox_Err_Group_Self_Query err;
    tox_group_self_get_public_key(autotox->tox, state->group_number, wire.keys[autotox->index], &err);
    ck_assert_msg(err == TOX_ERR_GROUP_SELF_QUERY_OK, "tox %u has no key in the group: error %d", autotox->index,
                  err);
    wire.key_set[autotox->index] = true;
}

static void on_invite(Tox *tox, uint32_t friend_number, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    Tox_Err_Group_Invite_Accept err;
    state->group_number = tox_group_invite_accept(tox, friend_number, invite_data, length, (const uint8_t *)NICK,
                          sizeof(NICK) - 1, nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "tox %u: tox_group_invite_accept failed: error %d",
                  autotox->index, err);
    state->group_set = true;
    set_key(autotox);
}

static void on_self_join(Tox *tox, uint32_t group_number, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    state->self_join_at = now_iter;
}

static void on_peer_exit(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Group_Exit_Type exit_type,
                         const uint8_t *name, size_t name_length, const uint8_t *part_message, size_t length,
                         void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;
    ++state->peer_exits;
}

static void on_group_message(Tox *tox, uint32_t group_number, uint32_t peer_id, Tox_Message_Type type,
                             const uint8_t *message, size_t length, uint32_t message_id, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = (State *)autotox->state;

    if (length == 6 && memcmp(message, "text-", 5) == 0 && message[5] >= '0' && message[5] < '0' + MAX_TOXES) {
        ++state->texts_seen[message[5] - '0'];
    }
}

static void set_callbacks(const AutoTox *autotox)
{
    tox_callback_group_invite(autotox->tox, on_invite);
    tox_callback_group_self_join(autotox->tox, on_self_join);
    tox_callback_group_peer_exit(autotox->tox, on_peer_exit);
    tox_callback_group_message(autotox->tox, on_group_message);
}

static void write_text(const AutoTox *autotox)
{
    const State *state = (const State *)autotox->state;
    char text[8];
    snprintf(text, sizeof(text), "text-%u", autotox->index);

    Tox_Err_Group_Send_Message err;
    tox_group_send_message(autotox->tox, state->group_number, TOX_MESSAGE_TYPE_NORMAL, (const uint8_t *)text, 6,
                           nullptr, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_SEND_MESSAGE_OK, "the %s could not write: error %d", tox_name(autotox->index),
                  err);
}

/* Set while the member binds the UDP port it had again: another process may have taken it in the meantime. */
static bool member_binding;

/** print_debug_log(), but a failure to bind while the member binds the port it had is no reason to stop. */
static void member_log(Tox *tox, Tox_Log_Level level, const char *file, uint32_t line, const char *func,
                       const char *message, void *user_data)
{
    if (member_binding && level == TOX_LOG_LEVEL_ERROR && strcmp(func, "new_networking_ex") == 0) {
        printf("the member could not bind the port it had: %s\n", message);
        return;
    }

    print_debug_log(tox, level, file, line, func, message, user_data);
}

/** The member from its save, as reload() but on the Network of the test, so that its datagrams are seen, and on the
 * UDP port it had, as an app that starts again takes its port again. On another port, the keeper and the third send
 * to the old one until they learn the new one; on Windows each datagram to a port that nobody holds comes back as an
 * error that ends that turn of reading the socket (networking_poll()), which, with other processes on the ports
 * beside the test, delayed what the third read by up to seconds, its join included. Should another process have
 * taken the port in the meantime, the member starts on another: that process holds the old port, and nothing comes
 * back as an error. */
static void restart_member(AutoTox *autotoxes)
{
    AutoTox *member = &autotoxes[MEMBER];
    const uint16_t port = tox_self_get_udp_port(member->tox, nullptr);

    save_autotox(member);
    wire.member_stopping = true;
    kill_autotox(member);
    wire.member_stopping = false;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_savedata_type(options, TOX_SAVEDATA_TYPE_TOX_SAVE);
    tox_options_set_savedata_data(options, member->save_state, member->save_size);
    tox_options_set_operating_system(options, &join_system);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_start_port(options, port);
    tox_options_set_end_port(options, port);
    tox_options_set_log_callback(options, &member_log);
    tox_options_set_log_user_data(options, &member->index);
    Tox_Err_New err_new;
    member_binding = true;
    member->tox = tox_new(options, &err_new);
    member_binding = false;

    if (member->tox == nullptr && err_new == TOX_ERR_NEW_PORT_ALLOC) {
        printf("the member's port %u was taken in the meantime: it starts on another\n", port);
        member->tox = tox_new_log(options, nullptr, &member->index);
    }

    ck_assert_msg(member->tox != nullptr, "the member did not start from its save: error %d", err_new);
    tox_options_free(options);
    set_mono_time_callback(member);
    member->alive = true;
    set_callbacks(member);

    /* Back on the DHT through the keeper, as group_restored_founder_test does. */
    uint8_t dht_key[TOX_PUBLIC_KEY_SIZE];
    tox_self_get_dht_id(autotoxes[KEEPER].tox, dht_key);
    const uint16_t dht_port = tox_self_get_udp_port(autotoxes[KEEPER].tox, nullptr);
    Tox_Err_Bootstrap err;
    tox_bootstrap(member->tox, "localhost", dht_port, dht_key, &err);
    ck_assert_msg(err == TOX_ERR_BOOTSTRAP_OK, "the member could not bootstrap off the keeper: error %d", err);

    Tox_Err_Group_Is_Connected connected_err;
    const int32_t connected = tox_group_is_connected(member->tox, ((State *)member->state)->group_number,
                              &connected_err);
    ck_assert_msg(connected_err == TOX_ERR_GROUP_IS_CONNECTED_OK && connected == 0,
                  "the member's group did not load from its save, connecting (error %d, connected %d)",
                  connected_err, connected);
}

static uint32_t failures;

static void check(bool ok, const char *scenario, const char *what, const char *detail)
{
    printf("%s: %s: %s: %s\n", scenario, ok ? "PASS" : "FAIL", what, detail);

    if (!ok) {
        ++failures;
    }
}

static void join_sync_test(AutoTox *autotoxes, uint32_t tox_count, const char *scenario)
{
    const bool three = tox_count > THIRD;

    memset(&wire, 0, sizeof(wire));
    wire.autotoxes = autotoxes;
    wire.tox_count = tox_count;
    wire.trace = getenv("GROUP_JOIN_SYNC_TRACE") != nullptr && strcmp(getenv("GROUP_JOIN_SYNC_TRACE"), "1") == 0;
    wire.apart = three;
    wire.member_sync_request_at = NEVER;
    wire.member_ping_at = NEVER;
    wire.keeper_invite_response_at = NEVER;
    wire.keeper_state_at = NEVER;
    wire.keeper_sync_response_at = NEVER;
    wire.keeper_list_to_third_at = NEVER;
    now_iter = 0;
    failures = 0;

    for (uint32_t i = 0; i < tox_count; ++i) {
        set_callbacks(&autotoxes[i]);
        ((State *)autotoxes[i].state)->self_join_at = NEVER;
    }

    State *keeper = (State *)autotoxes[KEEPER].state;
    State *member = (State *)autotoxes[MEMBER].state;

    /* By the complete graph of the test, friend 0 of the keeper is the member and friend 1 the third; friend 0 of
     * either of them is the keeper. */
    for (uint32_t i = 0; !friend_is_direct(&autotoxes[KEEPER], 0) || !friend_is_direct(&autotoxes[MEMBER], 0)
            || (three && (!friend_is_direct(&autotoxes[KEEPER], 1) || !friend_is_direct(&autotoxes[THIRD], 0)));
            ++i) {
        ck_assert_msg(i < FRIENDS_WAIT, "%s: the friend connections never went direct", scenario);
        iterate(autotoxes);
    }

    Tox_Err_Group_New err_new;
    keeper->group_number = tox_group_new(autotoxes[KEEPER].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                         (const uint8_t *)GROUP_NAME, sizeof(GROUP_NAME) - 1,
                                         (const uint8_t *)"keeper", 6, &err_new);
    ck_assert_msg(err_new == TOX_ERR_GROUP_NEW_OK, "%s: tox_group_new failed: error %d", scenario, err_new);
    keeper->group_set = true;
    set_key(&autotoxes[KEEPER]);

    Tox_Err_Group_Invite_Friend err_invite;
    tox_group_invite_friend(autotoxes[KEEPER].tox, keeper->group_number, 0, &err_invite);
    ck_assert_msg(err_invite == TOX_ERR_GROUP_INVITE_FRIEND_OK, "%s: inviting the member failed: error %d", scenario,
                  err_invite);

    for (uint32_t i = 0; member->self_join_at == NEVER || connection_of(&autotoxes[KEEPER], MEMBER) == nullptr
            || !connection_of(&autotoxes[KEEPER], MEMBER)->confirmed; ++i) {
        ck_assert_msg(i < JOIN_WAIT, "%s: the member did not join in %d s", scenario,
                      JOIN_WAIT * ITERATION_INTERVAL / 1000);
        iterate(autotoxes);
    }

    /* The keeper turns away a sync request of a peer within GC_PING_TIMEOUT of its last answer to it: the member
     * starts again once that is past, so that the keeper takes the member's next request. */
    for (uint32_t i = 0;; ++i) {
        const GC_Connection *gconn = connection_of(&autotoxes[KEEPER], MEMBER);
        ck_assert_msg(gconn != nullptr && gconn->confirmed, "%s: the keeper lost the member before it stopped",
                      scenario);

        if (mono_time_is_timeout(autotoxes[KEEPER].tox->mono_time, gconn->last_sync_response, GC_PING_TIMEOUT + 3)) {
            break;
        }

        ck_assert_msg(i < QUIET_WAIT, "%s: the keeper kept answering sync requests of the member", scenario);
        iterate(autotoxes);
    }

    const uint32_t exits_before = keeper->peer_exits;
    restart_member(autotoxes);
    wire.watching = true;
    wire.cut = true;
    const uint32_t restart_at = now_iter;
    printf("%s: the member started from its save; its invite request to the keeper is lost until it is freed\n",
           scenario);

    uint32_t released_at = NEVER;
    uint32_t third_invited_at = NEVER;
    uint32_t texts_at = NEVER;
    bool request_seen = false;
    bool keeper_held_member_at_request = false;

    while (true) {
        if (wire.member_sync_request_at != NEVER && !request_seen) {
            request_seen = true;
            const GC_Connection *gconn = connection_of(&autotoxes[KEEPER], MEMBER);
            keeper_held_member_at_request = gconn != nullptr && gconn->confirmed;

            if (three) {
                Tox_Err_Group_Invite_Friend err;
                tox_group_invite_friend(autotoxes[KEEPER].tox, keeper->group_number, 1, &err);
                ck_assert_msg(err == TOX_ERR_GROUP_INVITE_FRIEND_OK, "%s: inviting the third failed: error %d",
                              scenario, err);
                third_invited_at = now_iter;
            } else {
                wire.cut = false;
                released_at = now_iter;
            }
        }

        if (three && wire.cut && wire.keeper_list_to_third_at != NEVER) {
            wire.cut = false;
            released_at = now_iter;
        }

        if (released_at == NEVER && (third_invited_at == NEVER ? now_iter - restart_at > REQUEST_WAIT
                                     : now_iter - third_invited_at > THIRD_WAIT)) {
            break;
        }

        const bool member_joined = member->self_join_at != NEVER && member->self_join_at > restart_at;

        if (!three && member_joined && texts_at == NEVER && now_iter - member->self_join_at >= TEXT_DELAY) {
            write_text(&autotoxes[MEMBER]);
            write_text(&autotoxes[KEEPER]);
            texts_at = now_iter;
        }

        if (released_at != NEVER && now_iter - released_at >= WATCH
                && (texts_at == NEVER || now_iter - texts_at >= TEXT_WAIT)) {
            break;
        }

        iterate(autotoxes);
    }

    const uint32_t joined_at = member->self_join_at != NEVER && member->self_join_at > restart_at
                               ? member->self_join_at : NEVER;

    printf("%s: after the start, in s (-1.0: never): the member's first sync request %.1f (flags 0x%02x; %u in "
           "all), its invite request freed %.1f (%u copies lost before), the keeper's invite response %.1f, its "
           "shared state %.1f, its first sync response %.1f (%u in all), the member's join %.1f, its first ping "
           "%.1f",
           scenario, seconds_or_never(restart_at, wire.member_sync_request_at), wire.member_sync_flags,
           wire.member_sync_requests, seconds_or_never(restart_at, released_at), wire.invites_cut,
           seconds_or_never(restart_at, wire.keeper_invite_response_at),
           seconds_or_never(restart_at, wire.keeper_state_at),
           seconds_or_never(restart_at, wire.keeper_sync_response_at), wire.keeper_sync_responses,
           seconds_or_never(restart_at, joined_at), seconds_or_never(restart_at, wire.member_ping_at));

    if (three) {
        printf(", the third invited %.1f, the keeper's member list to the third %.1f; handshakes between the member "
               "and the third lost: %u", seconds_or_never(restart_at, third_invited_at),
               seconds_or_never(restart_at, wire.keeper_list_to_third_at), wire.handshakes_apart);
    }

    printf("\n");

    /* The guards. */
    ck_assert_msg(keeper->peer_exits == exits_before,
                  "%s: the keeper dropped the member: the scenario tests nothing", scenario);
    ck_assert_msg(wire.member_sync_request_at != NEVER,
                  "%s: the member sent no sync request in %d s after its start: the scenario tests nothing",
                  scenario, REQUEST_WAIT * ITERATION_INTERVAL / 1000);
    ck_assert_msg(keeper_held_member_at_request, "%s: the keeper did not hold the member as confirmed when the "
                  "member's first sync request went: the scenario tests nothing", scenario);
    ck_assert_msg(released_at != NEVER, "%s: the keeper never sent the third the member list: the scenario tests "
                  "nothing", scenario);
    ck_assert_msg(wire.keeper_invite_response_at != NEVER,
                  "%s: the keeper never answered the member's invite request: the scenario tests nothing", scenario);
    ck_assert_msg(wire.keeper_invite_response_at > wire.member_sync_request_at,
                  "%s: the keeper answered the member's invite request before the member's first sync request: the "
                  "scenario tests nothing", scenario);

    if (three) {
        ck_assert_msg(wire.keeper_state_at != NEVER && wire.keeper_state_at >= wire.keeper_list_to_third_at
                      && wire.keeper_state_at - wire.keeper_list_to_third_at < LIST_LIMIT,
                      "%s: the keeper did not take what the member sent within %d s after it sent the third the "
                      "member list: the scenario tests nothing", scenario, LIST_LIMIT * ITERATION_INTERVAL / 1000);
    }

    printf("%s: guards held: the keeper held the member; the member's first sync request (flags 0x%02x: %s) went "
           "before the keeper answered its invite request%s\n", scenario, wire.member_sync_flags,
           wire.member_sync_flags == FLAG_STATE ? "the state alone"
           : wire.member_sync_flags == (FLAG_PEERS | FLAG_TOPIC | FLAG_STATE) ? "everything" : "other",
           three ? "; the keeper took what the member sent less than 3 s after the member list to the third" : "");

    /* The checks: from the keeper's answer to the invite request, as the keeper takes nothing the member sent after
     * that request before it, however late the request comes. */
    const uint32_t answered_at = wire.keeper_invite_response_at;
    char detail[200];

    if (joined_at == NEVER) {
        snprintf(detail, sizeof(detail), "no join callback after the start");
    } else {
        snprintf(detail, sizeof(detail), "the join callback came %.1f s after the keeper answered its invite "
                 "request", seconds(answered_at, joined_at));
    }

    check(joined_at != NEVER && joined_at <= answered_at + JOIN_LIMIT, scenario,
          "the member is connected within 5 s after the keeper answers its invite request", detail);

    if (wire.keeper_sync_response_at == NEVER) {
        snprintf(detail, sizeof(detail), "the keeper sent the member no sync response after the start");
    } else {
        snprintf(detail, sizeof(detail), "the keeper's first sync response %.1f s after its answer to the invite "
                 "request", seconds(answered_at, wire.keeper_sync_response_at));
    }

    check(wire.keeper_sync_response_at != NEVER && wire.keeper_sync_response_at <= answered_at + JOIN_LIMIT,
          scenario, "the keeper sends the member a sync response in those 5 s", detail);

    if (!three) {
        snprintf(detail, sizeof(detail), "%s; the keeper had the member's text %u time(s), the member the keeper's "
                 "%u", texts_at == NEVER ? "not written, as the member did not join"
                 : "written 1 s after the member's join", keeper->texts_seen[MEMBER], member->texts_seen[KEEPER]);
        check(texts_at != NEVER && keeper->texts_seen[MEMBER] == 1 && member->texts_seen[KEEPER] == 1, scenario,
              "once connected, the member's text reaches the keeper once, and the keeper's the member once",
              detail);
    }

    ck_assert_msg(failures == 0, "%s: %u check(s) failed", scenario, failures);
    printf("%s: every check passed\n", scenario);
}

static void join_sync_two(AutoTox *autotoxes)
{
    join_sync_test(autotoxes, 2, "two");
}

static void join_sync_three(AutoTox *autotoxes)
{
    join_sync_test(autotoxes, 3, "three");
}

#endif  // VANILLA_NACL

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

#ifndef VANILLA_NACL
    const char *only = getenv("GROUP_JOIN_SYNC_SCENARIO");
    const bool two = only == nullptr || strcmp(only, "two") == 0;
    const bool three = only == nullptr || strcmp(only, "three") == 0;
    ck_assert_msg(two || three, "GROUP_JOIN_SYNC_SCENARIO is two or three");

    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    join_funcs = *system_ns->funcs;
    join_funcs.sendto = join_sendto;
    join_network.funcs = &join_funcs;
    join_network.obj = &wire;
    join_system = tox_default_system();
    join_system.ns = &join_network;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    tox_options_set_operating_system(options, &join_system);

    if (two) {
        Run_Auto_Options autotest_opts = default_run_auto_options();
        autotest_opts.graph = GRAPH_COMPLETE;
        run_auto_test(options, 2, join_sync_two, sizeof(State), &autotest_opts);
    }

    if (three) {
        Run_Auto_Options autotest_opts = default_run_auto_options();
        autotest_opts.graph = GRAPH_COMPLETE;
        run_auto_test(options, 3, join_sync_three, sizeof(State), &autotest_opts);
    }

    tox_options_free(options);
#endif  // VANILLA_NACL

    return 0;
}
