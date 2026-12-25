/* KHANDAQ (gc sig key): a peer whose encryption key in a group is not that of its signature key is not taken into
 * the group, a moderator the founder named stays one at every member and kicks as before, a newcomer with keys of
 * its own joins as before, and the founder logs the handshakes it drops so at most once a minute, with their number.
 *
 * A copy of toxcore takes a group handshake only when the encryption key of its peer is the one its signature key
 * gives (validate_sig_pk(), as TokTok c-toxcore has it since 76b9029950).
 *
 * Part 1, six toxes, each a friend of every other, in a private group its founder (#0) invites them to. #1, named
 * a moderator by the founder, and #2 join. Then three accept their invites at once: #3, whose chat carries the
 * signature key of #1 with an encryption key of its own, #4, whose chat carries the founder's, and #5, a newcomer
 * with keys of its own. For 75 s no member handshakes with #3 or #4, while #5 joins; every member takes #1 as a
 * moderator and #0 as the founder; #1 kicks #2, and #2 is gone at every member.
 *
 * Of two peers that ask each other for a handshake, the one closer to the chat id ignores the request of the other,
 * which answers it (self_is_closer). The test sets that at both ends, so that each check of the founder has a tox
 * of its own: #3 is closer than the founder, so #3 only asks, and the founder is set to answer it; the founder is
 * closer than #4, so #4 answers what the founder asks, and the founder is set to ignore what #4 asks. #3 and #4 keep
 * their connection to the founder, which they would time out after 12 s without an answer. Every handshake datagram
 * of #3 and #4 to the founder is counted, by type, as the founder reads it: requests of #3, no response of #3, and
 * responses of #4. The founder writes a line about the first handshake it drops and another one at least 60 s
 * later, each with the number dropped since the line before: the lines and their numbers are what a limiter of 60 s
 * over the datagrams counted gives, so the founder dropped every one of them.
 *
 * Part 2, two toxes: #1 accepts the founder's invite with the founder's signature key and keeps trying for 150 s
 * (the test holds its connection to the founder, which it would time out after 12 s without an answer). Every
 * handshake datagram of #1 to the founder is counted as the founder reads it. The founder writes a line about the
 * first one it drops, and then at most one a minute, each with the number dropped since the line before: the lines
 * and their numbers are exactly what a limiter of 60 s over the datagrams counted gives.
 */

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../testing/misc_tools.h"
#include "../toxcore/ccompat.h"
#include "../toxcore/crypto_core.h"
#include "../toxcore/group_chats.h"
#include "../toxcore/group_common.h"
#include "../toxcore/logger.h"
#include "../toxcore/mono_time.h"
#include "../toxcore/network.h"
#include "../toxcore/tox.h"
#include "../toxcore/tox_private.h"
#include "../toxcore/tox_struct.h"
#include "check_compat.h"

typedef struct State {
    uint32_t group_number;
    bool group_set;
} State;

#include "auto_test_support.h"

#define GROUP_NAME "sig key"
#define NO_OWNER UINT32_MAX
#define MAX_TOXES 6

/* Iterations of ITERATION_INTERVAL ms of tox time. */
#define SECONDS(s) ((uint32_t)((s) * 1000 / ITERATION_INTERVAL))

/* A handshake datagram: its type, the key of its sender in the group, that of its target, a nonce, and what its
 * sender encrypted for the target, which starts with the type of the handshake (GH_REQUEST and GH_RESPONSE in
 * group_chats.c).
 */
#define HANDSHAKE_HEADER_SIZE (1 + 2 * ENC_PUBLIC_KEY_SIZE + CRYPTO_NONCE_SIZE)
#define HANDSHAKE_REQUEST 0x00
#define HANDSHAKE_RESPONSE 0x01

/* Part 1. */
#define FOUNDER 0
#define MODERATOR 1
#define MEMBER 2
#define WITH_MOD_KEY 3
#define WITH_FOUNDER_KEY 4
#define NEWCOMER 5
#define PART1_TOXES 6
#define WATCH_TIME 75

/* Part 2. */
#define TRIER 1
#define PART2_TOXES 2
#define TRY_TIME 150

/* The founder's lines about the handshakes it drops. */
#define LOG_INTERVAL 60
#define MAX_READS 1024
#define MAX_LINES 64

/* How a tox that took another's signature key handshakes with the founder. */
typedef enum Path {
    PATH_ANY,       /* as the keys of the two give it */
    PATH_REQUEST,   /* it only asks, and the founder is set to answer it */
    PATH_RESPONSE,  /* it answers what the founder asks, and the founder is set to ignore what it asks */
} Path;

/* Whose signature key the chat of each tox takes when it accepts its invite, NO_OWNER for keys of its own, and how
 * it handshakes with the founder then.
 */
static uint32_t sig_key_owner[MAX_TOXES];
static Path path_of[MAX_TOXES];
static AutoTox *toxes;

static const char *const part1_names[PART1_TOXES] = {"founder", "moderator", "member", "with-mod-key",
                                                     "with-founder-key", "newcomer"
                                                    };
static const char *const part2_names[PART2_TOXES] = {"founder", "trier"};
static const char *const *names;

/* The handshake datagrams the founder read from the toxes that took another's signature key: by tox and type, and
 * the founder's mono time, in seconds, when it read each.
 */
static uint8_t founder_chat_key[ENC_PUBLIC_KEY_SIZE];
static uint8_t founder_secret_key[ENC_SECRET_KEY_SIZE];
static bool founder_set;
static uint8_t watched_key[MAX_TOXES][ENC_PUBLIC_KEY_SIZE];
static bool watched[MAX_TOXES];
static uint32_t requests_from[MAX_TOXES];
static uint32_t responses_from[MAX_TOXES];
static uint64_t read_time[MAX_READS];
static uint32_t reads;

typedef struct Line {
    uint64_t time;
    uint32_t count;
    uint32_t reads;                  /* the datagrams the founder had read when it wrote the line */
    uint32_t requests[MAX_TOXES];    /* of them, the requests and the responses of each tox */
    uint32_t responses[MAX_TOXES];
} Line;

static Line lines[MAX_LINES];
static uint32_t line_count;

static void reset(void)
{
    for (uint32_t i = 0; i < MAX_TOXES; ++i) {
        sig_key_owner[i] = NO_OWNER;
        path_of[i] = PATH_ANY;
    }

    founder_set = false;
    memset(watched, 0, sizeof(watched));
    memset(requests_from, 0, sizeof(requests_from));
    memset(responses_from, 0, sizeof(responses_from));
    reads = 0;
    line_count = 0;
}

static State *state_of(const AutoTox *autotox)
{
    return (State *)autotox->state;
}

static GC_Chat *chat_of(const AutoTox *autotox)
{
    const State *state = state_of(autotox);

    if (!state->group_set) {
        return nullptr;
    }

    return gc_get_group(autotox->tox->m->group_handler, (int)state->group_number);
}

/** The encryption key of the chat of `autotox`, as its peers know it. */
static const uint8_t *enc_key_of(const AutoTox *autotox)
{
    const GC_Chat *chat = chat_of(autotox);
    ck_assert_msg(chat != nullptr, "#%u has no chat", autotox->index);
    return chat->self_public_key;
}

/** The friend number of tox `j` at tox `i`, in a complete friend graph. */
static uint32_t friend_number(uint32_t i, uint32_t j)
{
    return j < i ? j : j - 1;
}

/** The chat of `autotox` takes the signature key of `owner`'s chat with an encryption key of its own, in what its
 * handshakes carry (self_public_key). Called right after the invite is accepted, before any handshake goes.
 */
static void take_sig_key(const AutoTox *autotox, const AutoTox *owner)
{
    GC_Chat *chat = chat_of(autotox);
    const GC_Chat *owner_chat = chat_of(owner);
    ck_assert(chat != nullptr && owner_chat != nullptr);

    const uint8_t *sig_key = owner_chat->self_public_key + ENC_PUBLIC_KEY_SIZE;
    memcpy(chat->self_public_key + ENC_PUBLIC_KEY_SIZE, sig_key, SIG_PUBLIC_KEY_SIZE);
    ck_assert(memcmp(chat->self_public_key, owner_chat->self_public_key, ENC_PUBLIC_KEY_SIZE) != 0);
}

/** Counts the handshake datagrams of tox `index` to the founder from now on. */
static void watch(uint32_t index)
{
    memcpy(watched_key[index], enc_key_of(&toxes[index]), ENC_PUBLIC_KEY_SIZE);
    watched[index] = true;
}

/** Sets at both ends, as far as each has an entry for the other, which of tox `index` and the founder is closer to
 * the chat id (self_is_closer): of two that ask each other for a handshake, the closer one ignores the request of
 * the other, which answers it. Called when the tox accepts its invite, and before every round after that.
 */
static void set_path(uint32_t index)
{
    if (path_of[index] == PATH_ANY) {
        return;
    }

    const bool tox_is_closer = path_of[index] == PATH_REQUEST;
    GC_Chat *chat = chat_of(&toxes[index]);
    GC_Chat *founder_chat = chat_of(&toxes[FOUNDER]);
    ck_assert(chat != nullptr && founder_chat != nullptr);

    const int founder = get_peer_number_of_enc_pk(chat, founder_chat_key, false);

    if (founder > 0) {
        get_gc_connection(chat, founder)->self_is_closer = tox_is_closer;
    }

    const int tox = get_peer_number_of_enc_pk(founder_chat, watched_key[index], false);

    if (tox > 0) {
        get_gc_connection(founder_chat, tox)->self_is_closer = !tox_is_closer;
    }
}

/** Holds the connection of tox `index` to the founder, which it would time out after 12 s without an answer
 * (GC_UNCONFIRMED_PEER_TIMEOUT).
 */
static void hold_founder(uint32_t index)
{
    GC_Chat *chat = chat_of(&toxes[index]);
    const int founder = chat == nullptr ? -1 : get_peer_number_of_enc_pk(chat, founder_chat_key, false);

    if (founder > 0) {
        get_gc_connection(chat, founder)->last_received_packet_time = mono_time_get(chat->mono_time);
    }
}

/** Before every round once a tox took another's signature key: its path, and its connection to the founder. */
static void steer(void)
{
    for (uint32_t i = 0; i < MAX_TOXES; ++i) {
        if (watched[i]) {
            set_path(i);
            hold_founder(i);
        }
    }
}

static void on_invite(Tox *tox, uint32_t friend_num, const uint8_t *invite_data, size_t length,
                      const uint8_t *group_name, size_t group_name_length, void *user_data)
{
    AutoTox *autotox = (AutoTox *)user_data;
    State *state = state_of(autotox);

    if (state->group_set) {
        return;
    }

    const char *nick = names[autotox->index];
    Tox_Err_Group_Invite_Accept err;
    state->group_number = tox_group_invite_accept(tox, friend_num, invite_data, length, (const uint8_t *)nick,
                          strlen(nick), nullptr, 0, &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_ACCEPT_OK, "#%u could not accept its invite: error %d", autotox->index,
                  err);
    state->group_set = true;

    if (sig_key_owner[autotox->index] != NO_OWNER) {
        take_sig_key(autotox, &toxes[sig_key_owner[autotox->index]]);
        watch(autotox->index);
        set_path(autotox->index);
    }
}

/** The number in the peer list of `autotox` of the peer with encryption key `key`, if `autotox` handshaked with it
 * (and, if `confirmed`, has its info); -1 if not.
 */
static int peer_of(const AutoTox *autotox, const uint8_t *key, bool confirmed)
{
    const GC_Chat *chat = chat_of(autotox);

    if (chat == nullptr) {
        return -1;
    }

    const int peer_number = get_peer_number_of_enc_pk(chat, key, confirmed);

    if (peer_number <= 0) {
        return -1;
    }

    const GC_Connection *gconn = get_gc_connection(chat, peer_number);
    return gconn != nullptr && gconn->handshaked ? peer_number : -1;
}

/** Whether `autotox` has tox `index` as a confirmed peer. */
static bool has(const AutoTox *autotox, uint32_t index)
{
    return chat_of(&toxes[index]) != nullptr && peer_of(autotox, enc_key_of(&toxes[index]), true) >= 0;
}

static uint32_t peer_id_at(const AutoTox *autotox, uint32_t index)
{
    const int peer_number = peer_of(autotox, enc_key_of(&toxes[index]), true);
    ck_assert_msg(peer_number > 0, "#%u has no peer #%u", autotox->index, index);
    return chat_of(autotox)->group[peer_number].peer_id;
}

/** The role tox `index` has at `autotox`, or -1 if it is not a confirmed peer there. */
static int role_at(const AutoTox *autotox, uint32_t index)
{
    if (!has(autotox, index)) {
        return -1;
    }

    Tox_Err_Group_Peer_Query err;
    const Tox_Group_Role role = tox_group_peer_get_role(autotox->tox, state_of(autotox)->group_number,
                                peer_id_at(autotox, index), &err);
    ck_assert_msg(err == TOX_ERR_GROUP_PEER_QUERY_OK, "#%u could not tell the role of #%u: error %d", autotox->index,
                  index, err);
    return (int)role;
}

static const char *role_name(int role)
{
    switch (role) {
        case TOX_GROUP_ROLE_FOUNDER:
            return "founder";

        case TOX_GROUP_ROLE_MODERATOR:
            return "moderator";

        case TOX_GROUP_ROLE_USER:
            return "user";

        case TOX_GROUP_ROLE_OBSERVER:
            return "observer";
    }

    return "not a peer";
}

static void iterate(uint32_t count)
{
    iterate_all_wait(toxes, count, ITERATION_INTERVAL);
}

static void found_group(void)
{
    State *state = state_of(&toxes[FOUNDER]);
    Tox_Err_Group_New err;
    state->group_number = tox_group_new(toxes[FOUNDER].tox, TOX_GROUP_PRIVACY_STATE_PRIVATE,
                                        (const uint8_t *)GROUP_NAME, sizeof(GROUP_NAME) - 1,
                                        (const uint8_t *)names[FOUNDER], strlen(names[FOUNDER]), &err);
    ck_assert_msg(err == TOX_ERR_GROUP_NEW_OK, "the founder could not found the group: error %d", err);
    state->group_set = true;

    const GC_Chat *chat = chat_of(&toxes[FOUNDER]);
    ck_assert(chat != nullptr);
    memcpy(founder_chat_key, chat->self_public_key, ENC_PUBLIC_KEY_SIZE);
    memcpy(founder_secret_key, chat->self_secret_key, ENC_SECRET_KEY_SIZE);
    founder_set = true;
}

static void invite(uint32_t index)
{
    Tox_Err_Group_Invite_Friend err;
    tox_group_invite_friend(toxes[FOUNDER].tox, state_of(&toxes[FOUNDER])->group_number,
                            friend_number(FOUNDER, index), &err);
    ck_assert_msg(err == TOX_ERR_GROUP_INVITE_FRIEND_OK, "the founder could not invite #%u: error %d", index, err);
}

/** Iterates until `index` and the members of `members` have each other as confirmed peers. */
static void wait_for_join(uint32_t count, uint32_t index, const uint32_t *members, uint32_t member_count)
{
    for (uint32_t i = 0;; ++i) {
        bool joined = state_of(&toxes[index])->group_set;

        for (uint32_t m = 0; joined && m < member_count; ++m) {
            joined = has(&toxes[members[m]], index) && has(&toxes[index], members[m]);
        }

        if (joined) {
            printf("#%u (%s) joined %.1f s after its invite\n", index, names[index],
                   (double)i * ITERATION_INTERVAL / 1000);
            return;
        }

        ck_assert_msg(i < SECONDS(90), "#%u (%s) did not join within 90 s", index, names[index]);
        iterate(count);
    }
}

/* Every tox reads its datagrams through this. A handshake datagram of a watched tox to the founder is counted when
 * the founder reads it, before the founder handles it.
 */
static Network_Funcs counting_funcs;
static Network counting_network;
static Tox_System counting_system;

static int counting_recvfrom(void *obj, int sock, uint8_t *buf, size_t len, Network_Addr *addr)
{
    const Network *ns = system_network();
    const int length = ns->funcs->recvfrom(ns->obj, sock, buf, len, addr);

    if (!founder_set || length <= HANDSHAKE_HEADER_SIZE + CRYPTO_MAC_SIZE || buf[0] != NET_PACKET_GC_HANDSHAKE
            || memcmp(buf + 1 + ENC_PUBLIC_KEY_SIZE, founder_chat_key, ENC_PUBLIC_KEY_SIZE) != 0) {
        return length;
    }

    for (uint32_t i = 0; i < MAX_TOXES; ++i) {
        if (!watched[i] || memcmp(buf + 1, watched_key[i], ENC_PUBLIC_KEY_SIZE) != 0) {
            continue;
        }

        uint8_t plain[MAX_UDP_PACKET_SIZE];
        const int32_t plain_length = decrypt_data(buf + 1, founder_secret_key, buf + 1 + 2 * ENC_PUBLIC_KEY_SIZE,
                                     buf + HANDSHAKE_HEADER_SIZE, length - HANDSHAKE_HEADER_SIZE, plain);
        ck_assert_msg(plain_length > 0, "the founder could not read a handshake datagram of #%u", i);
        ck_assert_msg(plain[0] == HANDSHAKE_REQUEST || plain[0] == HANDSHAKE_RESPONSE,
                      "a handshake datagram of #%u has type %u", i, plain[0]);

        if (plain[0] == HANDSHAKE_REQUEST) {
            ++requests_from[i];
        } else {
            ++responses_from[i];
        }

        ck_assert(reads < MAX_READS);
        read_time[reads] = mono_time_get(toxes[FOUNDER].tox->mono_time);
        ++reads;
        break;
    }

    return length;
}

static void founder_log(void *context, Logger_Level level, const char *file, int line, const char *func,
                        const char *message, void *userdata)
{
    int group_number;
    unsigned int count;

    if (strstr(message, "handshake(s) dropped since the last such line") != nullptr
            && sscanf(message, "group %d: %u handshake(s)", &group_number, &count) == 2) {
        ck_assert(line_count < MAX_LINES);
        Line *entry = &lines[line_count];
        entry->time = mono_time_get(toxes[FOUNDER].tox->mono_time);
        entry->count = count;
        entry->reads = reads;
        memcpy(entry->requests, requests_from, sizeof(requests_from));
        memcpy(entry->responses, responses_from, sizeof(responses_from));
        ++line_count;
    }

    print_debug_logger(context, level, file, line, func, message, userdata);
}

/** The founder's lines against a limiter of LOG_INTERVAL seconds over the datagrams it read: a line at the first,
 * then at the first one LOG_INTERVAL seconds or more after the line before, each with the number since the line
 * before.
 */
static void check_lines(uint32_t min_lines)
{
    Line expected[MAX_LINES];
    uint32_t expected_count = 0;
    uint32_t since = 0;

    for (uint32_t r = 0; r < reads; ++r) {
        ++since;

        if (expected_count == 0 || read_time[r] >= expected[expected_count - 1].time + LOG_INTERVAL) {
            ck_assert(expected_count < MAX_LINES);
            expected[expected_count].time = read_time[r];
            expected[expected_count].count = since;
            expected[expected_count].reads = r + 1;
            ++expected_count;
            since = 0;
        }
    }

    printf("the founder read %u handshake datagram(s) of them and wrote %u line(s) about the ones it dropped:\n",
           reads, line_count);

    for (uint32_t l = 0; l < line_count; ++l) {
        printf("   at %+3d s: %u dropped, %u read by then\n", (int)(lines[l].time - lines[0].time), lines[l].count,
               lines[l].reads);
    }

    ck_assert_msg(expected_count >= min_lines, "the datagrams (%u) spread over too little time to test the limiter",
                  reads);
    ck_assert_msg(line_count == expected_count, "the founder wrote %u line(s), a limiter of %d s gives %u",
                  line_count, LOG_INTERVAL, expected_count);

    for (uint32_t l = 0; l < line_count; ++l) {
        ck_assert_msg(lines[l].reads == expected[l].reads && lines[l].count == expected[l].count
                      && lines[l].time == expected[l].time, "line %u: %u dropped after %u read at %llu; a "
                      "limiter of %d s gives %u after %u at %llu", l + 1, lines[l].count, lines[l].reads,
                      (unsigned long long)lines[l].time, LOG_INTERVAL, expected[l].count, expected[l].reads,
                      (unsigned long long)expected[l].time);

        if (l > 0) {
            ck_assert(lines[l].time >= lines[l - 1].time + LOG_INTERVAL);
        }
    }

    printf("each line came as a limiter of %d s gives it, with the number dropped since the line before\n",
           LOG_INTERVAL);
}

/** The members that handshaked, at any time, with a tox that took another's signature key. */
static bool taken_at[MAX_TOXES][MAX_TOXES];

static void note_taken(const uint32_t *members, uint32_t member_count, const uint32_t *triers, uint32_t trier_count)
{
    for (uint32_t m = 0; m < member_count; ++m) {
        for (uint32_t t = 0; t < trier_count; ++t) {
            const AutoTox *member = &toxes[members[m]];

            if (!taken_at[members[m]][triers[t]] && peer_of(member, enc_key_of(&toxes[triers[t]]), false) >= 0) {
                taken_at[members[m]][triers[t]] = true;
                printf("   #%u (%s) handshaked with #%u (%s)\n", members[m], names[members[m]], triers[t],
                       names[triers[t]]);
            }
        }
    }
}

static void part_roles(AutoTox *autotoxes)
{
    toxes = autotoxes;
    names = part1_names;
    reset();
    memset(taken_at, 0, sizeof(taken_at));

    for (uint32_t i = 0; i < PART1_TOXES; ++i) {
        tox_callback_group_invite(autotoxes[i].tox, on_invite);
    }

    logger_callback_log(autotoxes[FOUNDER].tox->m->log, founder_log, nullptr, &autotoxes[FOUNDER].index);

    found_group();

    /* The moderator joins and is named one by the founder. */
    invite(MODERATOR);
    const uint32_t first[] = {FOUNDER};
    wait_for_join(PART1_TOXES, MODERATOR, first, 1);

    Tox_Err_Group_Mod_Set_Role role_err;
    tox_group_mod_set_role(autotoxes[FOUNDER].tox, state_of(&autotoxes[FOUNDER])->group_number,
                           peer_id_at(&autotoxes[FOUNDER], MODERATOR), TOX_GROUP_ROLE_MODERATOR, &role_err);
    ck_assert_msg(role_err == TOX_ERR_GROUP_MOD_SET_ROLE_OK, "the founder could not name a moderator: error %d",
                  role_err);

    for (uint32_t i = 0; role_at(&autotoxes[FOUNDER], MODERATOR) != TOX_GROUP_ROLE_MODERATOR
            || tox_group_self_get_role(autotoxes[MODERATOR].tox, state_of(&autotoxes[MODERATOR])->group_number,
                                       nullptr) != TOX_GROUP_ROLE_MODERATOR; ++i) {
        ck_assert_msg(i < SECONDS(30), "#1 was not a moderator 30 s after the founder named it one");
        iterate(PART1_TOXES);
    }

    /* A member joins. */
    invite(MEMBER);
    const uint32_t second[] = {FOUNDER, MODERATOR};
    wait_for_join(PART1_TOXES, MEMBER, second, 2);

    /* Two that took another's signature key, and a newcomer with keys of its own, accept their invites at once: #3
     * only asks the founder, and #4 answers what the founder asks.
     */
    sig_key_owner[WITH_MOD_KEY] = MODERATOR;
    path_of[WITH_MOD_KEY] = PATH_REQUEST;
    sig_key_owner[WITH_FOUNDER_KEY] = FOUNDER;
    path_of[WITH_FOUNDER_KEY] = PATH_RESPONSE;
    invite(WITH_MOD_KEY);
    invite(WITH_FOUNDER_KEY);
    invite(NEWCOMER);

    const uint32_t members[] = {FOUNDER, MODERATOR, MEMBER, NEWCOMER};
    const uint32_t triers[] = {WITH_MOD_KEY, WITH_FOUNDER_KEY};
    uint32_t newcomer_at = UINT32_MAX;

    printf("#3 takes the signature key of #1 and only asks the founder, #4 takes the founder's and answers it, #5 "
           "has keys of its own; %d s:\n", WATCH_TIME);

    for (uint32_t i = 0; i < SECONDS(WATCH_TIME); ++i) {
        if (state_of(&autotoxes[WITH_MOD_KEY])->group_set && state_of(&autotoxes[WITH_FOUNDER_KEY])->group_set) {
            note_taken(members, 4, triers, 2);
        }

        if (newcomer_at == UINT32_MAX && has(&autotoxes[FOUNDER], NEWCOMER) && has(&autotoxes[MODERATOR], NEWCOMER)
                && has(&autotoxes[MEMBER], NEWCOMER) && has(&autotoxes[NEWCOMER], FOUNDER)
                && has(&autotoxes[NEWCOMER], MODERATOR) && has(&autotoxes[NEWCOMER], MEMBER)) {
            newcomer_at = i;
            printf("   #5 (newcomer) joined %.1f s after its invite\n", (double)i * ITERATION_INTERVAL / 1000);
        }

        steer();
        iterate(PART1_TOXES);
    }

    bool taken = false;

    for (uint32_t m = 0; m < 4; ++m) {
        for (uint32_t t = 0; t < 2; ++t) {
            taken = taken || taken_at[members[m]][triers[t]];
        }
    }

    if (taken) {
        ck_abort_msg("a member handshaked with a peer whose encryption key is not that of its signature key");
    }

    printf("no member handshaked with #3 or #4 in %d s\n", WATCH_TIME);

    /* #3 only asked, #4 answered, and the founder dropped every handshake of the two. */
    printf("the founder read %u request(s) and %u response(s) of #3, %u request(s) and %u response(s) of #4\n",
           requests_from[WITH_MOD_KEY], responses_from[WITH_MOD_KEY], requests_from[WITH_FOUNDER_KEY],
           responses_from[WITH_FOUNDER_KEY]);
    ck_assert_msg(responses_from[WITH_MOD_KEY] == 0, "#3 answered the founder %u time(s)",
                  responses_from[WITH_MOD_KEY]);
    check_lines(2);
    const Line *last = &lines[line_count - 1];
    ck_assert_msg(last->requests[WITH_MOD_KEY] > 0 && last->responses[WITH_FOUNDER_KEY] > 0, "by its last line the "
                  "founder had read %u request(s) of #3 and %u response(s) of #4", last->requests[WITH_MOD_KEY],
                  last->responses[WITH_FOUNDER_KEY]);
    founder_set = false;

    ck_assert_msg(newcomer_at != UINT32_MAX, "the newcomer did not join within %d s", WATCH_TIME);

    /* Every member takes #1 as a moderator, and the founder as the founder; #3 and #4 are nobody's peers. */
    const uint32_t others[] = {FOUNDER, MEMBER, NEWCOMER};

    for (uint32_t m = 0; m < 3; ++m) {
        ck_assert_msg(role_at(&autotoxes[others[m]], MODERATOR) == TOX_GROUP_ROLE_MODERATOR,
                      "#1 is a %s at #%u", role_name(role_at(&autotoxes[others[m]], MODERATOR)), others[m]);
    }

    ck_assert(tox_group_self_get_role(autotoxes[MODERATOR].tox, state_of(&autotoxes[MODERATOR])->group_number,
                                      nullptr) == TOX_GROUP_ROLE_MODERATOR);

    const uint32_t not_founders[] = {MODERATOR, MEMBER, NEWCOMER};

    for (uint32_t m = 0; m < 3; ++m) {
        ck_assert_msg(role_at(&autotoxes[not_founders[m]], FOUNDER) == TOX_GROUP_ROLE_FOUNDER, "the founder is a %s "
                      "at #%u", role_name(role_at(&autotoxes[not_founders[m]], FOUNDER)), not_founders[m]);
    }

    printf("every member takes #1 as a moderator and #0 as the founder\n");

    /* #3 is no member's peer; the moderator kicks #2, as before. */
    ck_assert_msg(!has(&autotoxes[WITH_MOD_KEY], MEMBER), "#3 has #2 as a peer");

    Tox_Err_Group_Mod_Kick_Peer kick_err;
    tox_group_mod_kick_peer(autotoxes[MODERATOR].tox, state_of(&autotoxes[MODERATOR])->group_number,
                            peer_id_at(&autotoxes[MODERATOR], MEMBER), &kick_err);
    ck_assert_msg(kick_err == TOX_ERR_GROUP_MOD_KICK_PEER_OK, "the moderator could not kick #2: error %d", kick_err);

    for (uint32_t i = 0; has(&autotoxes[FOUNDER], MEMBER) || has(&autotoxes[MODERATOR], MEMBER)
            || has(&autotoxes[NEWCOMER], MEMBER); ++i) {
        ck_assert_msg(i < SECONDS(30), "#2 was still a peer 30 s after the moderator kicked it");
        iterate(PART1_TOXES);
    }

    printf("the kick of #2 by the moderator went through: #2 is gone at every member\n");
}

static void part_log(AutoTox *autotoxes)
{
    toxes = autotoxes;
    names = part2_names;
    reset();

    tox_callback_group_invite(autotoxes[TRIER].tox, on_invite);
    logger_callback_log(autotoxes[FOUNDER].tox->m->log, founder_log, nullptr, &autotoxes[FOUNDER].index);

    found_group();
    sig_key_owner[TRIER] = FOUNDER;
    invite(TRIER);

    for (uint32_t i = 0; !state_of(&autotoxes[TRIER])->group_set; ++i) {
        ck_assert_msg(i < SECONDS(30), "#1 did not get its invite within 30 s");
        iterate(PART2_TOXES);
    }

    printf("#1 accepted the founder's invite with the founder's signature key; it keeps trying for %d s\n",
           TRY_TIME);

    for (uint32_t i = 0; i < SECONDS(TRY_TIME); ++i) {
        ck_assert_msg(peer_of(&autotoxes[FOUNDER], watched_key[TRIER], false) < 0,
                      "the founder handshaked with #1, whose signature key is the founder's");
        steer();
        iterate(PART2_TOXES);
    }

    founder_set = false;
    check_lines(3);
}

int main(void)
{
    setvbuf(stdout, nullptr, _IONBF, 0);

    Run_Auto_Options autotest_opts = default_run_auto_options();
    autotest_opts.graph = GRAPH_COMPLETE;

    struct Tox_Options *options = tox_options_new(nullptr);
    ck_assert(options != nullptr);
    const Network *system_ns = system_network();
    ck_assert(system_ns != nullptr);
    counting_funcs = *system_ns->funcs;
    counting_funcs.recvfrom = counting_recvfrom;
    counting_network.funcs = &counting_funcs;
    counting_network.obj = nullptr;
    counting_system = tox_default_system();
    counting_system.ns = &counting_network;
    tox_options_set_operating_system(options, &counting_system);

    run_auto_test(options, PART1_TOXES, part_roles, sizeof(State), &autotest_opts);
    run_auto_test(options, PART2_TOXES, part_log, sizeof(State), &autotest_opts);

    tox_options_free(options);

    return 0;
}
