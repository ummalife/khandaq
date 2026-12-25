/*
 * The founder linking its admins to their keys in its group (community_links.h, docs/GROUP-MODERATION.md
 * section 10.1, and the answers of docs/DESIGN-group-member-proof.md section 5), its word to them and the
 * roles that they ask from the app (section 10.2, rules 50 and 53): every case runs the links on a world of
 * its own, which plays toxcore, the founder's contacts, the clock and the data dir. No Tox instance and no
 * network.
 *
 * Prints each case that fails, with its first check that fails and what the links logged, then "N cases,
 * F failed"; exits 1 when any fails.
 */

#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "community_links.h"

/* The founder's monotonic clock at second 0 of a case. */
#define START_MS UINT64_C(5000000)

#define WORLD_PEERS  64
#define WORLD_ADMINS 16
#define WORLD_SENT   512
#define WORLD_SETS   64
#define WORLD_LINES  128
#define WORLD_MUTED  16

#define CHAT  0x11
#define SELF  0x99
#define OTHER 0x44 /* a chat id of no group of ours */

/* ---------------------------------------------------------------------------------------------- */
/* the world                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    uint32_t id;
    uint8_t key[KEY_SIZE];
    int role;
    bool here;
} World_Peer;

/* Packet 162 to a contact: member proof (why 03 to 05), the founder's word (why 06) or an answer to a role
 * asked (why 08), told apart by their lengths. */
typedef struct {
    uint8_t to[KEY_SIZE];
    size_t len;
    uint8_t data[MOD_ROLE_ASK_SIZE];
} World_Sent;

typedef struct {
    uint32_t peer_id;
    int role;
} World_Set;

typedef struct {
    uint8_t chat[KEY_SIZE];
    uint8_t self_key[KEY_SIZE];
    bool group_known;
    World_Peer peers[WORLD_PEERS];
    size_t peer_count;
    uint8_t admins[WORLD_ADMINS][KEY_SIZE];
    size_t admin_count;
    uint8_t muted[WORLD_MUTED][KEY_SIZE]; /* the founder's muted keys, muted.txt */
    size_t muted_count;
    uint8_t banned[WORLD_MUTED][KEY_SIZE]; /* the keys banned here, as the keeper holds them */
    size_t banned_count;
    unsigned remutes; /* members the founder's own pass over muted.txt made observers */
    World_Sent sent[WORLD_SENT];
    size_t sent_count;
    bool send_fails;
    World_Set sets[WORLD_SETS];
    size_t set_count;
    bool set_fails;
    uint64_t mono;
    int read_result;
    char *file; /* admin-keys.txt, NUL-terminated; NULL while there is none */
    size_t file_len;
    unsigned writes;
    bool write_fails;
    char lines[WORLD_LINES][LINKS_LOG_LINE];
    size_t line_count;
} World;

static World w;
static Links links;

static World_Peer *world_by_id(uint32_t id)
{
    for (size_t i = 0; i < w.peer_count; i++) {
        if (w.peers[i].here && w.peers[i].id == id) {
            return &w.peers[i];
        }
    }
    return NULL;
}

static World_Peer *world_by_key(const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < w.peer_count; i++) {
        if (w.peers[i].here && memcmp(w.peers[i].key, key, KEY_SIZE) == 0) {
            return &w.peers[i];
        }
    }
    return NULL;
}

static bool world_chat_id(void *ctx, uint8_t chat_id[KEY_SIZE])
{
    (void)ctx;
    if (!w.group_known) {
        return false;
    }
    memcpy(chat_id, w.chat, KEY_SIZE);
    return true;
}

static bool world_self_key(void *ctx, uint8_t key[KEY_SIZE])
{
    (void)ctx;
    if (!w.group_known) {
        return false;
    }
    memcpy(key, w.self_key, KEY_SIZE);
    return true;
}

static bool world_peer(void *ctx, uint32_t peer_id, uint8_t key[KEY_SIZE], int *role)
{
    (void)ctx;
    const World_Peer *p = world_by_id(peer_id);
    if (!p) {
        return false;
    }
    memcpy(key, p->key, KEY_SIZE);
    *role = p->role;
    return true;
}

static bool world_find(void *ctx, const uint8_t key[KEY_SIZE], uint32_t *peer_id, int *role)
{
    (void)ctx;
    const World_Peer *p = world_by_key(key);
    if (!p) {
        return false;
    }
    *peer_id = p->id;
    *role = p->role;
    return true;
}

/* As toxcore lists them: ours among them. */
static size_t world_members(void *ctx, uint8_t (*keys)[KEY_SIZE], size_t cap)
{
    (void)ctx;
    size_t n = 0;
    if (w.group_known && n < cap) {
        memcpy(keys[n++], w.self_key, KEY_SIZE);
    }
    for (size_t i = 0; i < w.peer_count && n < cap; i++) {
        if (w.peers[i].here) {
            memcpy(keys[n++], w.peers[i].key, KEY_SIZE);
        }
    }
    return n;
}

static bool world_set_role(void *ctx, uint32_t peer_id, int role)
{
    (void)ctx;
    World_Peer *p = world_by_id(peer_id);
    if (!p || w.set_fails || w.set_count == WORLD_SETS) {
        return false;
    }
    p->role = role;
    w.sets[w.set_count].peer_id = peer_id;
    w.sets[w.set_count].role = role;
    w.set_count++;
    return true;
}

static bool world_is_admin(void *ctx, const uint8_t key[KEY_SIZE])
{
    (void)ctx;
    for (size_t i = 0; i < w.admin_count; i++) {
        if (memcmp(w.admins[i], key, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

static void world_unmute(void *ctx, const uint8_t key[KEY_SIZE])
{
    (void)ctx;
    for (size_t i = 0; i < w.muted_count; i++) {
        if (memcmp(w.muted[i], key, KEY_SIZE) == 0) {
            memmove(&w.muted[i], &w.muted[i + 1], (w.muted_count - i - 1) * sizeof w.muted[0]);
            w.muted_count--;
            return;
        }
    }
}

static bool world_banned(void *ctx, const uint8_t key[KEY_SIZE])
{
    (void)ctx;
    for (size_t i = 0; i < w.banned_count; i++) {
        if (memcmp(w.banned[i], key, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

static bool world_send_contact(void *ctx, const uint8_t key[KEY_SIZE], const uint8_t *data, size_t len)
{
    (void)ctx;
    if (w.send_fails || len > sizeof w.sent[0].data || w.sent_count == WORLD_SENT) {
        return false;
    }
    World_Sent *s = &w.sent[w.sent_count++];
    memcpy(s->to, key, KEY_SIZE);
    s->len = len;
    memcpy(s->data, data, len);
    return true;
}

static uint64_t world_mono_ms(void *ctx)
{
    (void)ctx;
    return w.mono;
}

static int world_read(void *ctx, const char *file, uint8_t **data, size_t *len)
{
    (void)ctx;
    *data = NULL;
    *len = 0;
    if (strcmp(file, LINKS_FILE) != 0) {
        return LINKS_READ_MISSING;
    }
    if (w.read_result != LINKS_READ_OK) {
        return w.read_result;
    }
    if (!w.file) {
        return LINKS_READ_MISSING;
    }
    uint8_t *copy = malloc(w.file_len + 1);
    if (!copy) {
        return LINKS_READ_ERROR;
    }
    memcpy(copy, w.file, w.file_len + 1);
    *data = copy;
    *len = w.file_len;
    return LINKS_READ_OK;
}

static bool world_write(void *ctx, const char *file, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (w.write_fails || strcmp(file, LINKS_FILE) != 0) {
        return false;
    }
    char *copy = malloc(len + 1);
    if (!copy) {
        return false;
    }
    memcpy(copy, data, len);
    copy[len] = '\0';
    free(w.file);
    w.file = copy;
    w.file_len = len;
    w.writes++;
    return true;
}

static void world_log(void *ctx, const char *line)
{
    (void)ctx;
    if (w.line_count < WORLD_LINES) {
        snprintf(w.lines[w.line_count++], LINKS_LOG_LINE, "%s", line);
    }
}

static const Links_Ops world_ops = {
    .ctx = NULL,
    .chat_id = world_chat_id,
    .self_key = world_self_key,
    .peer = world_peer,
    .find = world_find,
    .members = world_members,
    .set_role = world_set_role,
    .is_admin = world_is_admin,
    .unmute = world_unmute,
    .banned = world_banned,
    .send_contact = world_send_contact,
    .mono_ms = world_mono_ms,
    .read = world_read,
    .write = world_write,
    .log = world_log,
};

static void world_reset(void)
{
    free(w.file);
    memset(&w, 0, sizeof w);
    memset(w.chat, CHAT, KEY_SIZE);
    memset(w.self_key, SELF, KEY_SIZE);
    w.group_known = true;
    w.mono = START_MS;
    w.read_result = LINKS_READ_OK;
}

/* ---------------------------------------------------------------------------------------------- */
/* helpers                                                                                         */
/* ---------------------------------------------------------------------------------------------- */

static const uint8_t *key_of(uint8_t seed)
{
    static uint8_t keys[8][KEY_SIZE];
    static size_t next;
    uint8_t *k = keys[next++ % 8];
    memset(k, seed, KEY_SIZE);
    return k;
}

static void start(void)
{
    links_init(&links, &world_ops);
    links_load(&links);
}

static void admin(uint8_t seed)
{
    memset(w.admins[w.admin_count++], seed, KEY_SIZE);
}

static void online(uint8_t seed)
{
    links_contact_online(&links, key_of(seed), true);
}

static void offline(uint8_t seed)
{
    links_contact_online(&links, key_of(seed), false);
}

/* A key on the founder's muted keys. */
static void mute(uint8_t seed)
{
    memset(w.muted[w.muted_count++], seed, KEY_SIZE);
}

/* A key banned here, and one unbanned. */
static void ban(uint8_t seed)
{
    memset(w.banned[w.banned_count++], seed, KEY_SIZE);
}

static void unban(uint8_t seed)
{
    for (size_t i = 0; i < w.banned_count; i++) {
        if (w.banned[i][0] == seed) {
            memmove(&w.banned[i], &w.banned[i + 1], (w.banned_count - i - 1) * sizeof w.banned[0]);
            w.banned_count--;
            return;
        }
    }
}

static bool is_muted(uint8_t seed)
{
    for (size_t i = 0; i < w.muted_count; i++) {
        if (memcmp(w.muted[i], key_of(seed), KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

/* The founder's own pass over muted.txt, as it makes after a join and every 30 s: a member on it whom toxcore
 * lists is made an observer again. */
static void remute(void)
{
    for (size_t i = 0; i < w.peer_count; i++) {
        World_Peer *p = &w.peers[i];
        if (p->here && p->role == MOD_ROLE_USER && is_muted(p->key[0])) {
            p->role = MOD_ROLE_OBSERVER;
            w.remutes++;
        }
    }
}

/* The clock of the main loop moves to second 0 + ms, and the tick runs. */
static void at_ms(int64_t ms)
{
    w.mono = (uint64_t)((int64_t)START_MS + ms);
    links_tick(&links);
}

/* The clock alone, as for a callback between two ticks. */
static void clock_ms(int64_t ms)
{
    w.mono = (uint64_t)((int64_t)START_MS + ms);
}

/* A peer that toxcore lists from now with a key of 32 bytes of seed, and its join. */
static World_Peer *join(uint8_t seed, int role)
{
    World_Peer *p = &w.peers[w.peer_count];
    p->id = 100 + (uint32_t)w.peer_count;
    w.peer_count++;
    memset(p->key, seed, KEY_SIZE);
    p->role = role;
    p->here = true;
    links_peer_joined(&links, p->id);
    return p;
}

static void leave(uint8_t seed)
{
    World_Peer *p = world_by_key(key_of(seed));
    if (p) {
        p->here = false;
    }
}

static int role_of(uint8_t seed)
{
    const World_Peer *p = world_by_key(key_of(seed));
    return p ? p->role : MOD_ROLE_NONE;
}

static void subject_of(uint8_t chat_seed, uint8_t key_seed, uint8_t out[MOD_SUBJECT_SIZE])
{
    uint8_t chat[KEY_SIZE];
    uint8_t key[KEY_SIZE];
    memset(chat, chat_seed, KEY_SIZE);
    memset(key, key_seed, KEY_SIZE);
    mod_subject(chat, key, out);
}

/* Packet 162 of why about the key of seed in the group of chat_seed, from a contact. */
static bool proof_from(uint8_t contact, uint8_t why, uint8_t chat_seed, uint8_t key_seed)
{
    uint8_t subject[MOD_SUBJECT_SIZE];
    subject_of(chat_seed, key_seed, subject);
    uint8_t packet[MOD_MEMBER_PROOF_SIZE];
    mod_member_proof_packet(packet, why, subject);
    return links_packet(&links, key_of(contact), packet, sizeof packet);
}

static bool yes_from(uint8_t admin_seed, uint8_t member)
{
    return proof_from(admin_seed, MOD_WHY_YES, CHAT, member);
}

static bool no_from(uint8_t admin_seed, uint8_t member)
{
    return proof_from(admin_seed, MOD_WHY_NO, CHAT, member);
}

static bool is_proof(const World_Sent *s, uint8_t why, uint8_t chat_seed, uint8_t key_seed)
{
    uint8_t subject[MOD_SUBJECT_SIZE];
    subject_of(chat_seed, key_seed, subject);
    uint8_t want[MOD_MEMBER_PROOF_SIZE];
    mod_member_proof_packet(want, why, subject);
    return s && s->len == sizeof want && memcmp(s->data, want, sizeof want) == 0;
}

/* The packets of len bytes sent to a contact. */
static size_t sent_of(uint8_t contact, size_t len)
{
    size_t n = 0;
    for (size_t i = 0; i < w.sent_count; i++) {
        n += memcmp(w.sent[i].to, key_of(contact), KEY_SIZE) == 0 && w.sent[i].len == len;
    }
    return n;
}

/* The nth packet of len bytes sent to a contact, from 0, or NULL. */
static const World_Sent *nth_of(uint8_t contact, size_t len, size_t nth)
{
    for (size_t i = 0; i < w.sent_count; i++) {
        if (memcmp(w.sent[i].to, key_of(contact), KEY_SIZE) == 0 && w.sent[i].len == len && nth-- == 0) {
            return &w.sent[i];
        }
    }
    return NULL;
}

/* The packets of member proof sent to a contact: questions and answers. */
static size_t sent_to(uint8_t contact)
{
    return sent_of(contact, MOD_MEMBER_PROOF_SIZE);
}

static const World_Sent *nth_to(uint8_t contact, size_t nth)
{
    return nth_of(contact, MOD_MEMBER_PROOF_SIZE, nth);
}

static size_t words_to(uint8_t contact)
{
    return sent_of(contact, MOD_WORD_SIZE);
}

static size_t results_to(uint8_t contact)
{
    return sent_of(contact, MOD_RESULT_SIZE);
}

/* Whether the nth word to a contact is the founder's word about our group with that admin byte. */
static bool word_is(uint8_t contact, size_t nth, uint8_t admin_byte)
{
    uint8_t want[MOD_WORD_SIZE];
    mod_word_packet(want, w.chat, admin_byte);
    const World_Sent *s = nth_of(contact, MOD_WORD_SIZE, nth);
    return s && memcmp(s->data, want, sizeof want) == 0;
}

/* Whether the nth answer to a contact is why 08 with that nonce and result. */
static bool result_is(uint8_t contact, size_t nth, uint32_t nonce, uint8_t result)
{
    uint8_t want[MOD_RESULT_SIZE];
    mod_result_packet(want, nonce, result);
    const World_Sent *s = nth_of(contact, MOD_RESULT_SIZE, nth);
    return s && memcmp(s->data, want, sizeof want) == 0;
}

/* A role asked by a contact, why 07, for the key of seed in the group of chat_seed. */
static bool ask_from(uint8_t contact, uint8_t chat_seed, uint8_t member, uint8_t role, uint32_t nonce)
{
    uint8_t chat[KEY_SIZE];
    uint8_t key[KEY_SIZE];
    memset(chat, chat_seed, KEY_SIZE);
    memset(key, member, KEY_SIZE);
    uint8_t packet[MOD_ROLE_ASK_SIZE];
    mod_role_ask_packet(packet, chat, key, role, nonce);
    return links_packet(&links, key_of(contact), packet, sizeof packet);
}

/* Whether the nth packet to an admin is the question about the key of seed in our group. */
static bool asked(uint8_t admin_seed, size_t nth, uint8_t member)
{
    return is_proof(nth_to(admin_seed, nth), MOD_WHY_QUESTION, CHAT, member);
}

static size_t sets_of(uint8_t seed, int role)
{
    size_t n = 0;
    for (size_t i = 0; i < w.set_count; i++) {
        const World_Peer *p = NULL;
        for (size_t k = 0; k < w.peer_count; k++) {
            if (w.peers[k].id == w.sets[i].peer_id) {
                p = &w.peers[k];
            }
        }
        n += p && p->key[0] == seed && w.sets[i].role == role;
    }
    return n;
}

/* A line of admin-keys.txt at out, which has room for cap bytes: the two keys and more. */
static void line_of(uint8_t admin_seed, uint8_t member, const char *word, char *out, size_t cap)
{
    const size_t keys = 2 * KEY_HEX_LEN + 1;
    uint8_t key[KEY_SIZE];
    memset(key, admin_seed, KEY_SIZE);
    bin_to_hex(key, KEY_SIZE, out);
    out[KEY_HEX_LEN] = ' ';
    memset(key, member, KEY_SIZE);
    bin_to_hex(key, KEY_SIZE, out + KEY_HEX_LEN + 1);
    snprintf(out + keys, cap - keys, " %s\n", word);
}

static void file_text(const char *text)
{
    free(w.file);
    w.file_len = strlen(text);
    w.file = malloc(w.file_len + 1);
    memcpy(w.file, text, w.file_len + 1);
}

/* admin-keys.txt of one line. */
static void file_line(uint8_t admin_seed, uint8_t member, const char *word)
{
    char line[LINKS_LINE_LEN + 2];
    line_of(admin_seed, member, word, line, sizeof line);
    file_text(line);
}

static bool file_is(const char *text)
{
    return w.file && strcmp(w.file, text) == 0;
}

static bool file_is_line(uint8_t admin_seed, uint8_t member, const char *word)
{
    char line[LINKS_LINE_LEN + 2];
    line_of(admin_seed, member, word, line, sizeof line);
    return file_is(line);
}

static bool logged(const char *part)
{
    for (size_t i = 0; i < w.line_count; i++) {
        if (strstr(w.lines[i], part)) {
            return true;
        }
    }
    return false;
}

static size_t lines_with(const char *part)
{
    size_t n = 0;
    for (size_t i = 0; i < w.line_count; i++) {
        n += strstr(w.lines[i], part) != NULL;
    }
    return n;
}

/* ---------------------------------------------------------------------------------------------- */
/* the cases                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

static const char *g_case;
static unsigned g_case_failures;

static void check(bool ok, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static void check(bool ok, const char *fmt, ...)
{
    if (ok) {
        return;
    }
    if (g_case_failures++ > 0) {
        return;
    }
    printf("FAIL %s: ", g_case);
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
    printf("\n");
}

#define A1 0xA1
#define A2 0xA2
#define A9 0xA9 /* a contact that is no admin */

/* --- the questions (rule 47) --- */

static void case_an_admin_online_is_asked_the_newest_join_first(void)
{
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0C, MOD_ROLE_USER);
    clock_ms(2000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0B), "the first question is not about the newest join");
    at_ms(12999);
    check(sent_to(A1) == 1, "a second question before 3 s");
    at_ms(13000);
    check(sent_to(A1) == 2 && asked(A1, 1, 0x0C), "the second question is not about the next newest, 3 s later");
    at_ms(16000);
    check(sent_to(A1) == 3 && asked(A1, 2, 0x0A), "the third question is not about the oldest join");
    at_ms(30000);
    check(sent_to(A1) == 3, "a question more: about our own key, or a key twice");
}

static void case_not_about_our_own_key_nor_a_linked_one(void)
{
    file_line(A2, 0x0B, LINKS_GAVE);
    admin(A1);
    admin(A2);
    start();
    join(0x0A, MOD_ROLE_USER);
    join(0x0B, MOD_ROLE_MODERATOR);
    online(A1);
    at_ms(0);
    at_ms(3000);
    at_ms(6000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "asked about our own key or the key linked to another admin");
}

static void case_a_no_is_kept_until_the_founder_restarts(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "not asked");
    check(no_from(A1, 0x0A), "the no was not taken as member proof");
    offline(A1);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    at_ms(20000);
    check(sent_to(A1) == 1, "asked again after a no, at the next connection");
    start();
    clock_ms(30000);
    online(A1);
    at_ms(30000);
    check(sent_to(A1) == 2 && asked(A1, 1, 0x0A), "not asked again once the founder restarted");
}

static void case_a_question_without_an_answer_is_asked_again_at_the_next_connection(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    at_ms(3000);
    at_ms(9000);
    check(sent_to(A1) == 1, "asked twice in one connection");
    offline(A1);
    clock_ms(20000);
    online(A1);
    at_ms(20000);
    check(sent_to(A1) == 2 && asked(A1, 1, 0x0A), "not asked again at the next connection");
    at_ms(30000);
    check(sent_to(A1) == 2, "asked twice in the second connection");
}

static void case_a_member_who_joins_goes_to_the_front(void)
{
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    clock_ms(12000);
    join(0x0D, MOD_ROLE_USER);
    at_ms(13000);
    at_ms(16000);
    check(sent_to(A1) == 3 && asked(A1, 0, 0x0B) && asked(A1, 1, 0x0D) && asked(A1, 2, 0x0A),
          "the join did not go to the front of the queue");
}

static void case_a_join_after_the_queue_is_asked_at_its_join(void)
{
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    at_ms(3000);
    at_ms(10000);
    clock_ms(20000);
    join(0x0E, MOD_ROLE_USER);
    at_ms(20000);
    check(sent_to(A1) == 2 && asked(A1, 1, 0x0E), "the key that joined was not asked about at its join");
}

static void case_only_an_admin_online_is_asked(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    at_ms(0);
    at_ms(5000);
    check(w.sent_count == 0, "a question to an admin who is not online");
    online(A9);
    clock_ms(6000);
    online(A1);
    at_ms(6000);
    at_ms(20000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "the admin was not asked at once when online");
    check(sent_to(A9) == 0, "a question to a contact that is no admin");
}

static void case_each_admin_has_its_own_queue_and_pace(void)
{
    admin(A1);
    admin(A2);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    online(A2);
    at_ms(10000);
    check(sent_to(A1) == 1 && sent_to(A2) == 1 && asked(A1, 0, 0x0B) && asked(A2, 0, 0x0B),
          "each admin was not asked about the newest join at once");
    at_ms(13000);
    check(sent_to(A1) == 2 && sent_to(A2) == 2 && asked(A1, 1, 0x0A) && asked(A2, 1, 0x0A),
          "each admin was not asked about the next key 3 s later");
}

static void case_an_answer_counts_only_from_the_contact_asked_while_it_waits(void)
{
    admin(A1);
    admin(A2);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    check(yes_from(A2, 0x0A), "a yes was not taken as member proof");
    check(yes_from(A1, 0x0B), "a yes was not taken as member proof");
    offline(A1);
    check(yes_from(A1, 0x0A), "a yes was not taken as member proof");
    at_ms(1000);
    check(links_held(&links) == 0 && w.writes == 0 && w.set_count == 0,
          "a yes that no question waits for linked a key");
    check(lines_with("no question waits for") == 3, "the answers dropped were not logged");
}

static void case_a_question_toxcore_refuses_is_asked_again_in_3_s(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    w.send_fails = true;
    at_ms(0);
    w.send_fails = false;
    at_ms(2999);
    check(w.sent_count == 0, "asked again before 3 s");
    at_ms(3000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "not asked again 3 s later");
    check(logged("was not sent"), "the question that was not sent was not logged");
}

/* --- a link and the role moderator (rule 48) --- */

static void case_a_contact_online_twice_keeps_its_pace(void)
{
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    clock_ms(11000);
    online(A1);
    at_ms(11000);
    check(sent_to(A1) == 1, "%zu questions within 3 s: a second online started the questions again", sent_to(A1));
    at_ms(13000);
    check(sent_to(A1) == 2, "no second question 3 s after the first");
}

static void case_a_second_answer_to_a_question_is_dropped(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    no_from(A1, 0x0A);
    yes_from(A1, 0x0A);
    at_ms(100);
    check(links_held(&links) == 0 && w.set_count == 0, "a yes after the no to the same question was taken");
    check(logged("no question waits for"), "the second answer was not dropped");
}

/* The room of the questions, past LINKS_ASKED: filled here as LINKS_ASKED questions of another admin would fill
 * it, the questions of 10 keys still waiting and the oldest of them. */
static void fill_asked(bool all_wait)
{
    for (size_t i = 0; i < LINKS_ASKED; i++) {
        Links_Asked *q = &links.asked[i];
        memset(q, 0, sizeof *q);
        memcpy(q->admin, key_of(A2), KEY_SIZE);
        q->key[0] = 0x77;
        q->key[1] = (uint8_t)(i >> 8);
        q->key[2] = (uint8_t)i;
        q->answer = all_wait || i < 10 ? LINKS_WAITS : LINKS_NO;
        q->seq = i + 1;
    }
    links.asked_count = LINKS_ASKED;
    links.asked_seq = LINKS_ASKED;
}

static void case_past_its_room_a_question_takes_the_place_of_the_oldest_answer_kept(void)
{
    admin(A1);
    admin(A2);
    start();
    fill_asked(false);
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "the question was not asked");
    const Links_Asked *q = &links.asked[10];
    check(memcmp(q->admin, key_of(A1), KEY_SIZE) == 0 && memcmp(q->key, key_of(0x0A), KEY_SIZE) == 0 &&
              q->answer == LINKS_WAITS,
          "the question did not take the place of the oldest answer kept");
    bool kept = links.asked_count == LINKS_ASKED;
    for (size_t i = 0; i < LINKS_ASKED; i++) {
        kept = kept && (i == 10 || memcmp(links.asked[i].admin, key_of(A2), KEY_SIZE) == 0);
    }
    check(kept, "a question that waits, or a newer answer, went");
}

static void case_while_every_question_waits_no_more_go(void)
{
    admin(A1);
    admin(A2);
    start();
    fill_asked(true);
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    check(sent_to(A1) == 0, "a question went in place of one that waits");
    check(logged("questions wait for an answer already"), "the question not asked was not logged");
}

static void case_a_yes_links_and_makes_a_member_a_moderator_at_once(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    clock_ms(500);
    check(yes_from(A1, 0x0A), "the yes was not taken as member proof");
    check(w.set_count == 0, "the role changed inside the callback, not from the main loop");
    at_ms(500);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1 && role_of(0x0A) == MOD_ROLE_MODERATOR, "not made a moderator");
    check(links_held(&links) == 1 && file_is_line(A1, 0x0A, LINKS_GAVE), "admin-keys.txt does not hold the link");
}

static void case_an_observer_linked_is_made_a_moderator(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_OBSERVER);
    online(A1);
    at_ms(0);
    yes_from(A1, 0x0A);
    at_ms(100);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "an observer linked was not made a moderator");
    check(file_is_line(A1, 0x0A, LINKS_GAVE), "the line does not say that the link gave the role");
}

static void case_a_moderator_linked_keeps_its_role_and_the_line_says_other(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    online(A1);
    at_ms(0);
    yes_from(A1, 0x0A);
    at_ms(100);
    check(w.set_count == 0, "the role of a moderator was changed");
    check(file_is_line(A1, 0x0A, LINKS_DID_NOT), "the line does not say that the link gave no role");
}

static void case_a_linked_key_is_made_a_moderator_again_at_its_join(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    check(links_held(&links) == 1, "the link was not read");
    join(0x0A, MOD_ROLE_USER);
    check(w.set_count == 0, "the role changed inside the callback, not from the main loop");
    at_ms(0);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "the linked key was not made a moderator at its join");
    leave(0x0A);
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(1000);
    check(w.set_count == 1, "a moderator at its join was set again");
    check(file_is_line(A1, 0x0A, LINKS_GAVE), "the line changed");
}

static void case_a_role_toxcore_refuses_is_tried_again_at_the_next_join(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    w.set_fails = true;
    yes_from(A1, 0x0A);
    at_ms(100);
    check(logged("could not make") && file_is_line(A1, 0x0A, LINKS_DID_NOT),
          "a role toxcore refused was not logged, or the line says the link gave it");
    at_ms(5000);
    check(lines_with("could not make") == 1, "tried again before the next join");
    w.set_fails = false;
    leave(0x0A);
    join(0x0A, MOD_ROLE_USER);
    at_ms(6000);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1 && file_is_line(A1, 0x0A, LINKS_GAVE),
          "not made a moderator at the next join");
}

/* Rule 48: a key banned here is not made a moderator; its line stays, and the log says so at each join. */
static void case_a_linked_key_banned_here_is_not_made_a_moderator_until_it_is_unbanned(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    ban(0x0A);
    start();
    join(0x0A, MOD_ROLE_USER);
    at_ms(0);
    check(w.set_count == 0 && role_of(0x0A) == MOD_ROLE_USER, "a linked key banned here was made a moderator");
    check(logged("0A0A0A0A, the key of admin A1A1A1A1, is banned here: not made a moderator"),
          "no line of the linked key banned here");
    check(file_is_line(A1, 0x0A, LINKS_GAVE) && w.writes == 0, "the line of the key banned here changed");
    leave(0x0A);
    join(0x0A, MOD_ROLE_OBSERVER);
    at_ms(1000);
    check(w.set_count == 0 && lines_with("is banned here: not made a moderator") == 2,
          "a linked key banned here was made a moderator, or not logged, at its next join");
    leave(0x0A);
    unban(0x0A);
    join(0x0A, MOD_ROLE_USER);
    at_ms(2000);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "the linked key was not made a moderator once unbanned");
}

/* Rule 48: a yes about a key banned here links it, and the link makes it no moderator. */
static void case_a_yes_about_a_key_banned_here_links_it_and_gives_no_role(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    ban(0x0A);
    online(A1);
    at_ms(0);
    clock_ms(500);
    check(yes_from(A1, 0x0A), "the yes was not taken as member proof");
    at_ms(500);
    check(w.set_count == 0 && role_of(0x0A) == MOD_ROLE_USER, "a yes made a key banned here a moderator");
    check(links_held(&links) == 1 && file_is_line(A1, 0x0A, LINKS_DID_NOT),
          "the link of a key banned here was not kept, or its line says that the link gave the role");
}

static void case_a_role_set_by_a_command_is_the_commands(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    check(file_is_line(A1, 0x0A, LINKS_DID_NOT), "the line still says that the link gave the role");
}

/* --- a new key, and an admin taken off the list (rule 49) --- */

static void case_a_new_key_of_an_admin_takes_the_link(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_MODERATOR);
    clock_ms(5000);
    join(0x0E, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0E), "the new key was not asked about");
    yes_from(A1, 0x0E);
    at_ms(10100);
    check(file_is_line(A1, 0x0E, LINKS_GAVE) && links_held(&links) == 1, "the link did not move to the new key");
    check(sets_of(0x0E, MOD_ROLE_MODERATOR) == 1 && w.set_count == 1 && role_of(0x0A) == MOD_ROLE_MODERATOR,
          "the new key is no moderator, or the old one lost its role");
    check(logged("moves from"), "the move was not logged");
}

static void case_a_yes_about_an_older_key_leaves_the_link(void)
{
    file_line(A1, 0x0E, LINKS_GAVE);
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_MODERATOR);
    clock_ms(5000);
    join(0x0E, MOD_ROLE_MODERATOR);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    check(sent_to(A1) == 1 && asked(A1, 0, 0x0A), "the older key was not asked about");
    yes_from(A1, 0x0A);
    at_ms(10100);
    at_ms(13000);
    at_ms(16000);
    check(file_is_line(A1, 0x0E, LINKS_GAVE) && w.writes == 0 && w.set_count == 0,
          "the link moved to a key that joined before the key linked now");
    check(sent_to(A1) == 1, "the key answered was asked about again");
}

static void case_an_admin_taken_off_has_the_moderator_of_the_link_made_member(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    check(links_held(&links) == 1 && file_is_line(A1, 0x0A, LINKS_GAVE), "the line did not stay for its key");
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    check(sets_of(0x0A, MOD_ROLE_USER) == 1 && w.set_count == 1, "the moderator of the link was not made member");
    check(links_held(&links) == 0 && file_is(""), "the line did not go");
}

static void case_an_admin_taken_off_leaves_a_role_the_link_did_not_give(void)
{
    file_line(A1, 0x0A, LINKS_DID_NOT);
    start();
    check(links_held(&links) == 0 && file_is("") && w.writes == 1, "the line did not go at once");
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    check(w.set_count == 0, "a role the link did not give was changed");
}

static void case_an_admin_taken_off_leaves_an_observer_as_it_is(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    join(0x0A, MOD_ROLE_OBSERVER);
    at_ms(0);
    check(w.set_count == 0, "an observer's role was changed");
    check(links_held(&links) == 0 && file_is(""), "the line did not go once its key was listed");
}

static void case_an_admin_taken_off_keeps_the_line_until_its_key_is_listed(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    at_ms(0);
    at_ms(60000);
    start();
    at_ms(61000);
    check(links_held(&links) == 1 && file_is_line(A1, 0x0A, LINKS_GAVE) && w.writes == 0,
          "the line went before its key was listed");
    clock_ms(62000);
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(62000);
    check(sets_of(0x0A, MOD_ROLE_USER) == 1 && file_is(""), "not made member once listed");
}

static void case_an_admin_taken_off_after_a_mod_by_command_keeps_the_moderator(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    yes_from(A1, 0x0A);
    at_ms(100);
    check(file_is_line(A1, 0x0A, LINKS_GAVE), "the link did not give the role");
    /* /unmod, then /mod, by the founder's commands. */
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    links_role_set(&links, key_of(0x0A), MOD_ROLE_MODERATOR);
    check(file_is_line(A1, 0x0A, LINKS_DID_NOT), "the line still says that the link gave the role");
    w.admin_count = 0;
    leave(0x0A);
    start();
    check(links_held(&links) == 0 && file_is(""), "the line of a role the command gave did not go");
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(1000);
    check(w.set_count == 1, "the moderator that the command made was made member");
}

static void case_an_admin_paired_again_keeps_the_link(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    admin(A1);
    join(0x0A, MOD_ROLE_USER);
    at_ms(0);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1 && w.set_count == 1, "the key of an admin again is no moderator");
    check(file_is_line(A1, 0x0A, LINKS_GAVE), "the line changed");
}

static void case_a_key_another_admin_links_is_not_made_member(void)
{
    char text[2 * (LINKS_LINE_LEN + 2)];
    line_of(A1, 0x0A, LINKS_GAVE, text, sizeof text);
    line_of(A2, 0x0A, LINKS_DID_NOT, text + strlen(text), sizeof text - strlen(text));
    file_text(text);
    admin(A2);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    check(w.set_count == 0, "the key of an admin on the list was made member");
    check(links_held(&links) == 1 && file_is_line(A2, 0x0A, LINKS_DID_NOT), "the line of the admin taken off stayed");
}

static void case_a_key_of_an_admin_made_member_by_the_founder_is_a_moderator_again_at_its_next_join(void)
{
    char text[2 * (LINKS_LINE_LEN + 2)];
    line_of(A1, 0x0A, LINKS_GAVE, text, sizeof text);
    line_of(A2, 0x0B, LINKS_GAVE, text + strlen(text), sizeof text - strlen(text));
    file_text(text);
    admin(A1);
    start();
    World_Peer *a = join(0x0A, MOD_ROLE_MODERATOR);
    World_Peer *b = join(0x0B, MOD_ROLE_MODERATOR);
    World_Peer *c = join(0x0C, MOD_ROLE_USER);
    /* Before the tick, as the commands run before the links in the main loop: /unmod of the key of an admin no
     * longer on the list, and /mute of a key that no line links. */
    b->role = MOD_ROLE_USER;
    links_role_set(&links, key_of(0x0B), MOD_ROLE_USER);
    c->role = MOD_ROLE_OBSERVER;
    links_role_set(&links, key_of(0x0C), MOD_ROLE_OBSERVER);
    uint8_t whose[KEY_SIZE];
    check(!links_admin_of(&links, key_of(0x0B), whose) && !links_admin_of(&links, key_of(0x0C), whose),
          "a key told as the key of an admin on the list");
    check(!logged("again at its next join"), "a role set on a key that no admin on the list links was told as one");
    at_ms(0);
    check(w.set_count == 0 && file_is_line(A1, 0x0A, LINKS_GAVE),
          "a role that a command set was changed, or the line of an admin taken off stayed");
    /* /unmod of the key of admin A1. */
    a->role = MOD_ROLE_USER;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    check(links_admin_of(&links, key_of(0x0A), whose) && memcmp(whose, key_of(A1), KEY_SIZE) == 0,
          "the key is not told as the key of admin A1");
    check(logged("a moderator again at its next join"), "the role set on the key of an admin was not logged");
    check(file_is_line(A1, 0x0A, LINKS_DID_NOT), "the line of A1 still says that the link gave the role");
    at_ms(1000);
    at_ms(60000);
    check(w.set_count == 0, "made a moderator again before its next join");
    leave(0x0A);
    join(0x0A, MOD_ROLE_USER);
    at_ms(61000);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "not made a moderator again at its next join");
}

static void case_a_linked_key_on_the_muted_list_is_made_a_moderator_once_and_comes_off_it(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    mute(0x0A);
    start();
    join(0x0A, MOD_ROLE_USER);
    at_ms(0);
    remute();
    at_ms(5000);
    remute();
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1 && w.set_count == 1 && w.remutes == 0,
          "the key linked was not made a moderator once");
    check(!is_muted(0x0A), "the key linked stayed on the muted list");
    /* Its admin taken off: the moderator of the link is made member, and nothing mutes it again. */
    w.admin_count = 0;
    leave(0x0A);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(6000);
    remute();
    at_ms(36000);
    remute();
    check(w.set_count == 2 && sets_of(0x0A, MOD_ROLE_USER) == 1 && w.remutes == 0 && role_of(0x0A) == MOD_ROLE_USER,
          "the role swung once the link was gone");
}

static void case_a_yes_about_an_older_key_moves_the_link_once_the_key_linked_is_gone(void)
{
    file_line(A1, 0x0E, LINKS_GAVE);
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(5000);
    join(0x0E, MOD_ROLE_MODERATOR);
    leave(0x0E);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    check(asked(A1, 0, 0x0A), "the older key was not asked about");
    yes_from(A1, 0x0A);
    at_ms(10100);
    check(file_is_line(A1, 0x0A, LINKS_GAVE) && sets_of(0x0A, MOD_ROLE_MODERATOR) == 1,
          "the link stayed with a key that toxcore no longer lists");
}

static void case_a_link_moved_to_a_moderator_gave_it_no_role(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_MODERATOR);
    clock_ms(5000);
    join(0x0E, MOD_ROLE_MODERATOR); /* a moderator by a command */
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    check(asked(A1, 0, 0x0E), "the new key was not asked about");
    yes_from(A1, 0x0E);
    at_ms(10100);
    check(file_is_line(A1, 0x0E, LINKS_DID_NOT) && w.set_count == 0,
          "the line of the new key says that the link gave its role");
}

static void case_a_moderator_that_commands_set_before_the_tick_stays_when_its_admin_was_taken_off(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    World_Peer *p = join(0x0A, MOD_ROLE_MODERATOR);
    /* /unmod, then /mod, run before the tick that looks at the join. */
    p->role = MOD_ROLE_USER;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    p->role = MOD_ROLE_MODERATOR;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_MODERATOR);
    at_ms(0);
    check(w.set_count == 0 && role_of(0x0A) == MOD_ROLE_MODERATOR,
          "the moderator that the commands made was made member");
    check(links_held(&links) == 0 && file_is(""), "the line did not go");
}

static void case_an_admin_taken_off_keeps_the_line_while_its_key_cannot_be_made_member(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    start();
    w.set_fails = true;
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    check(links_held(&links) == 1 && file_is_line(A1, 0x0A, LINKS_GAVE) && logged("could not make"),
          "the line went although its key could not be made member");
    w.set_fails = false;
    leave(0x0A);
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(1000);
    check(sets_of(0x0A, MOD_ROLE_USER) == 1 && links_held(&links) == 0 && file_is(""),
          "not made member at the next join");
}

static void case_an_admin_taken_off_keeps_no_key_for_another_taken_off(void)
{
    char text[2 * (LINKS_LINE_LEN + 2)];
    line_of(A1, 0x0A, LINKS_GAVE, text, sizeof text);
    line_of(A2, 0x0A, LINKS_GAVE, text + strlen(text), sizeof text - strlen(text));
    file_text(text);
    start();
    w.set_fails = true;
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    check(links_held(&links) == 2 && file_is(text), "a line went as if another admin taken off kept the key");
    w.set_fails = false;
    leave(0x0A);
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(1000);
    check(sets_of(0x0A, MOD_ROLE_USER) == 1 && w.set_count == 1 && links_held(&links) == 0,
          "not made member once, with both lines gone");
}

static void case_a_key_due_twice_before_a_tick_is_looked_at_once(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    w.set_fails = true;
    join(0x0A, MOD_ROLE_USER);
    leave(0x0A);
    join(0x0A, MOD_ROLE_USER);
    at_ms(0);
    check(lines_with("could not make") == 1, "%zu tries for one tick", lines_with("could not make"));
}

static void case_a_moderator_that_the_founder_makes_of_an_admins_key_says_nothing(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A1);
    start();
    World_Peer *p = join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    p->role = MOD_ROLE_USER;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    p->role = MOD_ROLE_MODERATOR;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_MODERATOR);
    check(lines_with("again at its next join") == 1, "%zu lines for an /unmod and a /mod",
          lines_with("again at its next join"));
}

/* --- our own answer (section 5 of member proof) --- */

static void case_a_question_about_our_own_key_gets_a_yes(void)
{
    admin(A1);
    start();
    online(A1);
    check(proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF), "the question was not taken as member proof");
    check(sent_to(A1) == 1 && is_proof(nth_to(A1, 0), MOD_WHY_YES, CHAT, SELF), "no yes at once");
}

static void case_any_other_question_gets_a_no(void)
{
    admin(A1);
    start();
    online(A1);
    join(0x0A, MOD_ROLE_USER);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, 0x0A);
    proof_from(A1, MOD_WHY_QUESTION, OTHER, SELF);
    proof_from(A1, MOD_WHY_QUESTION, SELF, CHAT);
    check(sent_to(A1) == 3 && is_proof(nth_to(A1, 0), MOD_WHY_NO, CHAT, 0x0A) &&
              is_proof(nth_to(A1, 1), MOD_WHY_NO, OTHER, SELF) && is_proof(nth_to(A1, 2), MOD_WHY_NO, SELF, CHAT),
          "a question about a key not ours, or another group, got no no");
}

static void case_at_most_30_answers_to_a_contact_in_60_s(void)
{
    admin(A1);
    admin(A2);
    start();
    online(A1);
    online(A2);
    for (int i = 0; i < 31; i++) {
        clock_ms(i);
        proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    }
    check(sent_to(A1) == 30, "%zu answers to 31 questions in a second", sent_to(A1));
    clock_ms(31);
    proof_from(A2, MOD_WHY_QUESTION, CHAT, SELF);
    check(sent_to(A2) == 1, "another contact was not answered");
    clock_ms(59999);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    check(sent_to(A1) == 30, "answered a thirty-first within 60 s");
    clock_ms(60000);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    check(sent_to(A1) == 31, "not answered once the first answer was 60 s old");
}

static void case_an_answer_that_does_not_go_out_is_not_counted(void)
{
    admin(A1);
    start();
    online(A1);
    w.send_fails = true;
    for (int i = 0; i < 30; i++) {
        clock_ms(i);
        proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    }
    check(w.sent_count == 0, "an answer went while toxcore sent none");
    w.send_fails = false;
    for (int i = 0; i < 30; i++) {
        clock_ms(100 + i);
        proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    }
    check(sent_to(A1) == 30, "%zu answers after 30 that did not go out: those were counted", sent_to(A1));
    clock_ms(200);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    check(sent_to(A1) == 30, "a thirty-first answer within 60 s");
}

static void case_a_question_before_the_group_is_known_is_not_answered(void)
{
    admin(A1);
    w.group_known = false;
    start();
    online(A1);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    check(w.sent_count == 0, "answered without knowing the group");
    check(logged("not answered"), "the question not answered was not logged");
    w.group_known = true;
    for (int i = 0; i < 30; i++) {
        clock_ms(1000 + i);
        proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    }
    check(sent_to(A1) == 30, "%zu answers once the group was known: the question not answered took one",
          sent_to(A1));
}

static void case_packets_that_are_not_member_proof_are_left(void)
{
    admin(A1);
    start();
    online(A1);
    uint8_t subject[MOD_SUBJECT_SIZE];
    subject_of(CHAT, SELF, subject);
    uint8_t packet[MOD_MEMBER_PROOF_SIZE + 32];
    mod_member_proof_packet(packet, MOD_WHY_QUESTION, subject);
    check(!links_packet(&links, key_of(A1), packet, MOD_MEMBER_PROOF_SIZE - 1), "36 bytes taken");
    check(!links_packet(&links, key_of(A1), packet, MOD_MEMBER_PROOF_SIZE + 1), "38 bytes taken");
    uint8_t word[MOD_WORD_SIZE];
    mod_word_packet(word, w.chat, 1);
    check(!links_packet(&links, key_of(A1), word, sizeof word), "the founder's word taken as member proof");
    check(w.sent_count == 0, "an answer to what is no question");
    check(links_packet(&links, key_of(A1), packet, MOD_MEMBER_PROOF_SIZE), "the question itself was left");
}

/* --- admin-keys.txt --- */

static void case_the_file_has_a_line_per_admin(void)
{
    admin(A1);
    admin(A2);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    yes_from(A1, 0x0B);
    at_ms(10100);
    online(A2);
    at_ms(10200);
    yes_from(A2, 0x0A);
    at_ms(10300);
    char text[3 * (LINKS_LINE_LEN + 2)];
    line_of(A1, 0x0B, LINKS_GAVE, text, sizeof text);
    line_of(A2, 0x0A, LINKS_GAVE, text + strlen(text), sizeof text - strlen(text));
    check(file_is(text), "admin-keys.txt is not a line per admin, in the order of the links");
    clock_ms(11000);
    join(0x0E, MOD_ROLE_USER);
    at_ms(13000);
    check(asked(A1, 1, 0x0E), "the new key was not asked about");
    yes_from(A1, 0x0E);
    at_ms(13100);
    line_of(A1, 0x0E, LINKS_GAVE, text, sizeof text);
    line_of(A2, 0x0A, LINKS_GAVE, text + strlen(text), sizeof text - strlen(text));
    check(file_is(text), "the line of the admin was not replaced in its place");
}

static void case_lines_that_are_not_links_are_ignored(void)
{
    char text[8 * (LINKS_LINE_LEN + 2)];
    size_t off = 0;
    line_of(A1, 0x0A, LINKS_GAVE, text, sizeof text);
    off = strlen(text);
    off += (size_t)snprintf(text + off, sizeof text - off, "# a note\n\nnot a link\n");
    line_of(A2, 0x0B, "LINK", text + off, sizeof text - off);
    off = strlen(text);
    line_of(A2, 0x0C, "linked", text + off, sizeof text - off);
    off = strlen(text);
    line_of(A1, 0x0D, LINKS_DID_NOT, text + off, sizeof text - off);
    off = strlen(text);
    text[off - 1] = '\r';
    text[off++] = '\n';
    text[off] = '\0';
    file_text(text);
    admin(A1);
    admin(A2);
    start();
    check(links_held(&links) == 1, "%zu links, not the one of the last line of A1", links_held(&links));
    check(logged("3 line(s) ignored"), "the lines that are not links were not counted");
    join(0x0D, MOD_ROLE_USER);
    at_ms(0);
    check(sets_of(0x0D, MOD_ROLE_MODERATOR) == 1, "the later line of the admin was not the one kept");
}

static void case_a_file_that_cannot_be_read_is_never_written(void)
{
    w.read_result = LINKS_READ_ERROR;
    admin(A1);
    start();
    check(logged("could not be read"), "the file that could not be read was not logged");
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    yes_from(A1, 0x0A);
    at_ms(100);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "the link was not made in memory");
    check(w.writes == 0, "a file that could not be read was written over");
}

static void case_a_write_that_fails_keeps_the_link_in_memory(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    at_ms(0);
    w.write_fails = true;
    yes_from(A1, 0x0A);
    at_ms(100);
    check(logged("was not written") && sets_of(0x0A, MOD_ROLE_MODERATOR) == 1, "the link was not kept in memory");
    w.write_fails = false;
    links_role_set(&links, key_of(0x0A), MOD_ROLE_USER);
    check(file_is_line(A1, 0x0A, LINKS_DID_NOT), "the next change did not write the file whole");
}

/* --- the hour --- */

static void case_the_line_of_the_hour(void)
{
    admin(A1);
    admin(A2);
    start();
    clock_ms(0);
    join(0x0A, MOD_ROLE_USER);
    clock_ms(1000);
    join(0x0B, MOD_ROLE_USER);
    clock_ms(10000);
    online(A1);
    at_ms(10000);
    yes_from(A1, 0x0B);
    at_ms(13000);
    no_from(A1, 0x0A);
    online(A2);
    at_ms(13100);
    offline(A2);
    proof_from(A1, MOD_WHY_QUESTION, CHAT, SELF);
    yes_from(A1, 0x0C);
    links_hour(&links);
    check(logged("links, last hour: questions 3, yes 1, no 1, without an answer 1 (asked again at the next "
                 "connection), made moderator 1, made member 0, answers 1, not answered 0, answers dropped 1; "
                 "links 1"),
          "the line of the hour does not give its counts");
    links_hour(&links);
    check(logged("links, last hour: questions 0, yes 0, no 0, without an answer 0 (asked again at the next "
                 "connection), made moderator 0, made member 0, answers 0, not answered 0, answers dropped 0; "
                 "links 1"),
          "the counts did not start again");
}

static void case_the_line_of_the_hour_counts_members_made_and_questions_not_answered(void)
{
    file_line(A1, 0x0A, LINKS_GAVE);
    admin(A2);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    at_ms(0);
    online(A2);
    for (int i = 0; i < 31; i++) {
        clock_ms(i);
        proof_from(A2, MOD_WHY_QUESTION, CHAT, SELF);
    }
    w.send_fails = true;
    clock_ms(60000);
    proof_from(A2, MOD_WHY_QUESTION, CHAT, SELF);
    links_hour(&links);
    check(logged("links, last hour: questions 0, yes 0, no 0, without an answer 0 (asked again at the next "
                 "connection), made moderator 0, made member 1, answers 30, not answered 2, answers dropped 0; "
                 "links 0"),
          "the line of the hour does not count the member made, or both questions not answered");
}

static void case_lines_of_what_is_dropped_are_at_most_20_an_hour(void)
{
    admin(A1);
    start();
    for (int i = 0; i < 25; i++) {
        yes_from(A1, (uint8_t)(0x30 + i));
    }
    const size_t dropped = lines_with("no question waits for");
    check(dropped == 20, "%zu lines of answers dropped", dropped);
    check(lines_with("no more of these lines this hour") == 1, "the twentieth line does not say so");
    links_hour(&links);
    yes_from(A1, 0x60);
    check(lines_with("no question waits for") == 21, "no line again after the hour");
}

/* --- the founder's word (rule 50) --- */

static void case_an_admin_gets_the_founders_word_at_each_connection(void)
{
    admin(A1);
    start();
    online(A1);
    check(words_to(A1) == 0, "the word went inside toxcore's callback");
    at_ms(0);
    check(words_to(A1) == 1 && word_is(A1, 0, 1), "no word of 01 about our group at the connection");
    at_ms(5000);
    check(words_to(A1) == 1, "a second word in one connection");
    offline(A1);
    online(A1);
    at_ms(6000);
    check(words_to(A1) == 2 && word_is(A1, 1, 1), "no word at the next connection");
}

static void case_a_word_toxcore_does_not_send_goes_again_3_s_later(void)
{
    admin(A1);
    start();
    online(A1);
    w.send_fails = true;
    at_ms(0);
    w.send_fails = false;
    at_ms(2999);
    check(words_to(A1) == 0, "the word went again before 3 s");
    at_ms(3000);
    check(words_to(A1) == 1 && word_is(A1, 0, 1), "the word did not go again 3 s later");
    check(logged("word to admin A1A1A1A1 was not sent"), "the word not sent was not logged");
}

static void case_no_word_while_the_group_is_not_known_nor_to_a_contact_that_is_no_admin(void)
{
    admin(A1);
    w.group_known = false;
    start();
    online(A1);
    online(A9);
    at_ms(0);
    check(words_to(A1) == 0, "a word while the group is not known");
    w.group_known = true;
    at_ms(3000);
    check(words_to(A1) == 1 && word_is(A1, 0, 1), "no word once the group is known");
    check(words_to(A9) == 0, "a word to a contact that is no admin");
}

/* --- the roles asked (rules 53 and 57) --- */

static void case_a_role_asked_is_set_from_the_main_loop_and_answered_with_its_nonce(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    check(ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 0x01020304), "the role asked was not taken");
    check(w.set_count == 0 && results_to(A1) == 0, "set or answered inside toxcore's callback");
    at_ms(0);
    check(sets_of(0x0A, MOD_ROLE_MODERATOR) == 1 && role_of(0x0A) == MOD_ROLE_MODERATOR,
          "the role asked was not set");
    check(results_to(A1) == 1 && result_is(A1, 0, 0x01020304, MOD_RESULT_DONE), "not answered done with its nonce");
    check(logged("admin A1A1A1A1 asked: 0A0A0A0A made a moderator"), "the role set was not logged");
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 7);
    at_ms(100);
    check(role_of(0x0A) == MOD_ROLE_USER && result_is(A1, 1, 7, MOD_RESULT_DONE),
          "Make member of a moderator was not done");
}

static void case_the_eleventh_role_asked_in_a_minute_is_too_many_and_every_one_counts(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    for (uint32_t i = 0; i < 11; i++) {
        clock_ms(i);
        ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, i);
    }
    at_ms(20);
    check(results_to(A1) == 11, "%zu answers to 11 roles asked", results_to(A1));
    check(result_is(A1, 9, 9, MOD_RESULT_ALREADY) && result_is(A1, 10, 10, MOD_RESULT_TOO_MANY),
          "the eleventh in a minute was not too many");
    clock_ms(60000);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 11);
    at_ms(60000);
    check(result_is(A1, 11, 11, MOD_RESULT_TOO_MANY), "a role asked past the ten was not counted");
    clock_ms(120011);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 12);
    at_ms(120011);
    check(result_is(A1, 12, 12, MOD_RESULT_ALREADY), "not answered once the minute was over");
}

static void case_a_role_asked_by_a_contact_not_on_the_list_is_not_its_admin(void)
{
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A9);
    ask_from(A9, CHAT, 0x0A, MOD_ROLE_MODERATOR, 5);
    at_ms(0);
    check(results_to(A9) == 1 && result_is(A9, 0, 5, MOD_RESULT_NOT_ADMIN) && w.set_count == 0,
          "a role asked by a contact that is no admin was not answered 05");
}

static void case_a_role_asked_of_another_group_or_of_another_role_is_not_allowed(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    ask_from(A1, OTHER, 0x0A, MOD_ROLE_MODERATOR, 1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_OBSERVER, 2);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_FOUNDER, 3);
    ask_from(A1, CHAT, 0x0A, 9, 4);
    at_ms(0);
    check(results_to(A1) == 4 && result_is(A1, 0, 1, MOD_RESULT_NOT_ALLOWED) &&
              result_is(A1, 1, 2, MOD_RESULT_NOT_ALLOWED) && result_is(A1, 2, 3, MOD_RESULT_NOT_ALLOWED) &&
              result_is(A1, 3, 4, MOD_RESULT_NOT_ALLOWED),
          "the roles asked of another group or of another role were not answered 02");
    check(w.set_count == 0, "a role set that was not allowed");
}

static void case_a_role_asked_of_a_key_not_listed_or_of_the_founder_itself(void)
{
    admin(A1);
    start();
    online(A1);
    ask_from(A1, CHAT, 0x0B, MOD_ROLE_MODERATOR, 1);
    ask_from(A1, CHAT, SELF, MOD_ROLE_USER, 2);
    at_ms(0);
    check(result_is(A1, 0, 1, MOD_RESULT_NOT_IN_GROUP), "a key not listed was not answered 01");
    check(result_is(A1, 1, 2, MOD_RESULT_NOT_ALLOWED), "a role asked of the founder itself was not answered 02");
    check(w.set_count == 0, "a role set");
}

static void case_a_role_that_is_theirs_already_and_one_that_toxcore_refuses(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    join(0x0B, MOD_ROLE_USER);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1);
    at_ms(0);
    check(result_is(A1, 0, 1, MOD_RESULT_ALREADY) && w.set_count == 0, "a role theirs already was not answered 03");
    w.set_fails = true;
    ask_from(A1, CHAT, 0x0B, MOD_ROLE_MODERATOR, 2);
    at_ms(100);
    check(result_is(A1, 1, 2, MOD_RESULT_REFUSED) && role_of(0x0B) == MOD_ROLE_USER,
          "a change that toxcore refused was not answered 04");
    check(logged("admin A1A1A1A1 asked to make 0B0B0B0B a moderator: toxcore refused"), "the refusal was not logged");
}

/* Rule 53: never making a key banned here a moderator, checked before a role that is theirs already. */
static void case_a_role_asked_never_makes_a_key_banned_here_a_moderator(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    join(0x0B, MOD_ROLE_MODERATOR);
    join(0x0C, MOD_ROLE_MODERATOR);
    ban(0x0A);
    ban(0x0B);
    ban(0x0C);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1);
    ask_from(A1, CHAT, 0x0B, MOD_ROLE_MODERATOR, 2);
    ask_from(A1, CHAT, 0x0C, MOD_ROLE_USER, 3);
    at_ms(0);
    check(result_is(A1, 0, 1, MOD_RESULT_NOT_ALLOWED) && role_of(0x0A) == MOD_ROLE_USER,
          "a role asked made a key banned here a moderator, or was not answered 02");
    check(result_is(A1, 1, 2, MOD_RESULT_NOT_ALLOWED),
          "a moderator banned here asked a moderator was not answered 02, before 03");
    check(result_is(A1, 2, 3, MOD_RESULT_DONE) && role_of(0x0C) == MOD_ROLE_USER,
          "Make member of a moderator banned here was not done");
    check(w.set_count == 1, "%zu roles set, not the one member made", w.set_count);
    check(logged("admin A1A1A1A1 asked to make 0A0A0A0A a moderator: not allowed, banned here"),
          "the role asked of a key banned here was not logged");
}

static void case_a_role_asked_takes_the_key_off_the_muted_keys(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_OBSERVER);
    join(0x0B, MOD_ROLE_OBSERVER);
    mute(0x0A);
    mute(0x0B);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 1);
    ask_from(A1, CHAT, 0x0B, MOD_ROLE_MODERATOR, 2);
    at_ms(0);
    check(role_of(0x0A) == MOD_ROLE_USER && role_of(0x0B) == MOD_ROLE_MODERATOR, "the roles asked were not set");
    check(!is_muted(0x0A) && !is_muted(0x0B), "a key made a member or a moderator stayed on the muted keys");
    remute();
    check(w.remutes == 0 && role_of(0x0A) == MOD_ROLE_USER, "the founder's pass over muted.txt made an observer");
}

static void case_make_member_of_the_key_of_another_admin_is_done_and_it_is_a_moderator_at_its_next_join(void)
{
    file_line(A2, 0x0A, LINKS_GAVE);
    admin(A1);
    admin(A2);
    start();
    join(0x0A, MOD_ROLE_MODERATOR);
    online(A1);
    at_ms(0);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 9);
    at_ms(100);
    check(role_of(0x0A) == MOD_ROLE_USER && result_is(A1, 0, 9, MOD_RESULT_DONE),
          "Make member of the key of admin A2 was not done");
    check(file_is_line(A2, 0x0A, LINKS_DID_NOT), "the line of admin A2 still says that the link gave the role");
    check(logged("admin A1A1A1A1 asked: 0A0A0A0A made a member") &&
              logged("0A0A0A0A, the key of admin A2A2A2A2, made a member by the founder: a moderator again at its "
                     "next join while A2A2A2A2 is on admins.txt"),
          "the two lines with tags were not logged");
    leave(0x0A);
    join(0x0A, MOD_ROLE_USER);
    at_ms(1000);
    check(role_of(0x0A) == MOD_ROLE_MODERATOR, "the key of admin A2 was not a moderator again at its next join");
}

static void case_packets_06_and_08_and_a_role_asked_of_another_length_are_left(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    uint8_t key[KEY_SIZE];
    memset(key, 0x0A, KEY_SIZE);
    uint8_t ask[MOD_ROLE_ASK_SIZE + 1];
    mod_role_ask_packet(ask, w.chat, key, MOD_ROLE_MODERATOR, 1);
    ask[MOD_ROLE_ASK_SIZE] = 0;
    check(!links_packet(&links, key_of(A1), ask, MOD_ROLE_ASK_SIZE - 1), "73 bytes taken");
    check(!links_packet(&links, key_of(A1), ask, MOD_ROLE_ASK_SIZE + 1), "75 bytes taken");
    uint8_t result[MOD_RESULT_SIZE];
    mod_result_packet(result, 1, MOD_RESULT_DONE);
    check(!links_packet(&links, key_of(A1), result, sizeof result), "an answer of why 08 taken by the founder");
    at_ms(0);
    check(w.set_count == 0 && results_to(A1) == 0, "a packet left changed a role or was answered");
    check(links_packet(&links, key_of(A1), ask, MOD_ROLE_ASK_SIZE), "the role asked itself was left");
}

static void case_an_answer_that_toxcore_does_not_send_leaves_the_role_set(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 3);
    w.send_fails = true;
    at_ms(0);
    w.send_fails = false;
    check(role_of(0x0A) == MOD_ROLE_MODERATOR, "the role was not set");
    check(results_to(A1) == 0 && logged("the answer to admin A1A1A1A1 was not sent"),
          "the answer not sent was not logged");
}

static void case_roles_asked_past_their_room_are_dropped(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    for (uint32_t i = 0; i < LINKS_ROLE_ASKS + 1; i++) {
        ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, i);
    }
    at_ms(0);
    check(results_to(A1) == LINKS_ROLE_ASKS, "%zu answers to %d roles asked that had room", results_to(A1),
          LINKS_ROLE_ASKS);
    check(logged("roles asked wait already"), "the role asked past the room was not logged as dropped");
}

static void case_a_role_asked_by_a_contact_past_the_contacts_kept_is_dropped(void)
{
    admin(A1);
    start();
    for (int i = 0; i < LINKS_ADMINS; i++) {
        online((uint8_t)(0x20 + i));
    }
    join(0x0A, MOD_ROLE_USER);
    check(ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1), "the role asked was not taken");
    at_ms(0);
    check(results_to(A1) == 0 && w.set_count == 0, "a role asked by a contact past the contacts kept was answered");
    check(logged("contacts are kept already"), "the role asked dropped was not logged");
}

static void case_the_line_of_the_hour_counts_the_words_and_the_roles_asked(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    join(0x0B, MOD_ROLE_MODERATOR);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1);
    ask_from(A1, CHAT, 0x0B, MOD_ROLE_MODERATOR, 2);
    at_ms(0);
    links_hour(&links);
    check(logged("the founder's word and the roles asked, last hour: words 1, not sent 0; roles asked 2, set 1, "
                 "not set 1, answers not sent 0, dropped 0"),
          "the line of the hour does not count the word and the roles asked");
}

/* --- the links' own cases of the word and the roles asked: places that the cases above leave unheld --- */

static void case_a_word_that_waited_for_its_3_s_goes_at_once_at_the_next_connection(void)
{
    admin(A1);
    start();
    online(A1);
    w.send_fails = true;
    at_ms(0);
    w.send_fails = false;
    clock_ms(1000);
    offline(A1);
    clock_ms(1500);
    online(A1);
    at_ms(1500);
    check(words_to(A1) == 1 && word_is(A1, 0, 1),
          "the word at the next connection waited for the 3 s of the one before");
}

static void case_the_minute_of_the_roles_asked_ends_60_s_after_the_oldest(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    for (uint32_t i = 0; i < 10; i++) {
        ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, i);
    }
    at_ms(0);
    clock_ms(59999);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 10);
    at_ms(59999);
    check(result_is(A1, 10, 10, MOD_RESULT_TOO_MANY), "an ask within the minute of ten was not too many");
    clock_ms(60000);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_USER, 11);
    at_ms(60000);
    check(result_is(A1, 11, 11, MOD_RESULT_ALREADY), "an ask 60 s after the oldest of the ten was too many");
}

static void case_the_line_of_the_hour_counts_a_word_and_an_answer_that_toxcore_did_not_send(void)
{
    admin(A1);
    start();
    join(0x0A, MOD_ROLE_USER);
    online(A1);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1);
    w.send_fails = true;
    at_ms(0);
    w.send_fails = false;
    at_ms(3000);
    links_hour(&links);
    check(logged("the founder's word and the roles asked, last hour: words 1, not sent 1; roles asked 1, set 1, "
                 "not set 0, answers not sent 1, dropped 0"),
          "the line of the hour does not count the word and the answer not sent");
}

static void case_the_line_of_the_hour_counts_both_kinds_of_roles_asked_that_were_dropped(void)
{
    start();
    for (int i = 0; i < LINKS_ADMINS; i++) {
        online((uint8_t)(0x20 + i));
    }
    join(0x0A, MOD_ROLE_USER);
    ask_from(A1, CHAT, 0x0A, MOD_ROLE_MODERATOR, 1);
    for (uint32_t i = 0; i < LINKS_ROLE_ASKS + 1; i++) {
        ask_from(0x20, CHAT, 0x0A, MOD_ROLE_MODERATOR, i);
    }
    at_ms(0);
    links_hour(&links);
    check(logged("answers not sent 0, dropped 2"), "the line of the hour does not count the two roles asked dropped");
}

typedef struct {
    const char *name;
    void (*run)(void);
} Case;

static const Case CASES[] = {
    {"an-admin-online-is-asked-the-newest-join-first", case_an_admin_online_is_asked_the_newest_join_first},
    {"not-about-our-own-key-nor-a-linked-one", case_not_about_our_own_key_nor_a_linked_one},
    {"a-no-is-kept-until-the-founder-restarts", case_a_no_is_kept_until_the_founder_restarts},
    {"a-question-without-an-answer-is-asked-again-at-the-next-connection",
     case_a_question_without_an_answer_is_asked_again_at_the_next_connection},
    {"a-member-who-joins-goes-to-the-front", case_a_member_who_joins_goes_to_the_front},
    {"a-join-after-the-queue-is-asked-at-its-join", case_a_join_after_the_queue_is_asked_at_its_join},
    {"only-an-admin-online-is-asked", case_only_an_admin_online_is_asked},
    {"each-admin-has-its-own-queue-and-pace", case_each_admin_has_its_own_queue_and_pace},
    {"a-contact-online-twice-keeps-its-pace", case_a_contact_online_twice_keeps_its_pace},
    {"an-answer-counts-only-from-the-contact-asked-while-it-waits",
     case_an_answer_counts_only_from_the_contact_asked_while_it_waits},
    {"a-question-toxcore-refuses-is-asked-again-in-3-s", case_a_question_toxcore_refuses_is_asked_again_in_3_s},
    {"a-second-answer-to-a-question-is-dropped", case_a_second_answer_to_a_question_is_dropped},
    {"past-its-room-a-question-takes-the-place-of-the-oldest-answer-kept",
     case_past_its_room_a_question_takes_the_place_of_the_oldest_answer_kept},
    {"while-every-question-waits-no-more-go", case_while_every_question_waits_no_more_go},
    {"a-yes-links-and-makes-a-member-a-moderator-at-once", case_a_yes_links_and_makes_a_member_a_moderator_at_once},
    {"an-observer-linked-is-made-a-moderator", case_an_observer_linked_is_made_a_moderator},
    {"a-moderator-linked-keeps-its-role-and-the-line-says-other",
     case_a_moderator_linked_keeps_its_role_and_the_line_says_other},
    {"a-linked-key-is-made-a-moderator-again-at-its-join", case_a_linked_key_is_made_a_moderator_again_at_its_join},
    {"a-role-toxcore-refuses-is-tried-again-at-the-next-join",
     case_a_role_toxcore_refuses_is_tried_again_at_the_next_join},
    {"a-linked-key-banned-here-is-not-made-a-moderator-until-it-is-unbanned",
     case_a_linked_key_banned_here_is_not_made_a_moderator_until_it_is_unbanned},
    {"a-yes-about-a-key-banned-here-links-it-and-gives-no-role",
     case_a_yes_about_a_key_banned_here_links_it_and_gives_no_role},
    {"a-role-set-by-a-command-is-the-commands", case_a_role_set_by_a_command_is_the_commands},
    {"a-new-key-of-an-admin-takes-the-link", case_a_new_key_of_an_admin_takes_the_link},
    {"a-yes-about-an-older-key-leaves-the-link", case_a_yes_about_an_older_key_leaves_the_link},
    {"an-admin-taken-off-has-the-moderator-of-the-link-made-member",
     case_an_admin_taken_off_has_the_moderator_of_the_link_made_member},
    {"an-admin-taken-off-leaves-a-role-the-link-did-not-give",
     case_an_admin_taken_off_leaves_a_role_the_link_did_not_give},
    {"an-admin-taken-off-leaves-an-observer-as-it-is", case_an_admin_taken_off_leaves_an_observer_as_it_is},
    {"an-admin-taken-off-keeps-the-line-until-its-key-is-listed",
     case_an_admin_taken_off_keeps_the_line_until_its_key_is_listed},
    {"an-admin-taken-off-after-a-mod-by-command-keeps-the-moderator",
     case_an_admin_taken_off_after_a_mod_by_command_keeps_the_moderator},
    {"an-admin-paired-again-keeps-the-link", case_an_admin_paired_again_keeps_the_link},
    {"a-key-another-admin-links-is-not-made-member", case_a_key_another_admin_links_is_not_made_member},
    {"a-key-of-an-admin-made-member-by-the-founder-is-a-moderator-again-at-its-next-join",
     case_a_key_of_an_admin_made_member_by_the_founder_is_a_moderator_again_at_its_next_join},
    {"a-linked-key-on-the-muted-list-is-made-a-moderator-once-and-comes-off-it",
     case_a_linked_key_on_the_muted_list_is_made_a_moderator_once_and_comes_off_it},
    {"a-yes-about-an-older-key-moves-the-link-once-the-key-linked-is-gone",
     case_a_yes_about_an_older_key_moves_the_link_once_the_key_linked_is_gone},
    {"a-link-moved-to-a-moderator-gave-it-no-role", case_a_link_moved_to_a_moderator_gave_it_no_role},
    {"a-moderator-that-commands-set-before-the-tick-stays-when-its-admin-was-taken-off",
     case_a_moderator_that_commands_set_before_the_tick_stays_when_its_admin_was_taken_off},
    {"an-admin-taken-off-keeps-the-line-while-its-key-cannot-be-made-member",
     case_an_admin_taken_off_keeps_the_line_while_its_key_cannot_be_made_member},
    {"an-admin-taken-off-keeps-no-key-for-another-taken-off",
     case_an_admin_taken_off_keeps_no_key_for_another_taken_off},
    {"a-key-due-twice-before-a-tick-is-looked-at-once", case_a_key_due_twice_before_a_tick_is_looked_at_once},
    {"a-moderator-that-the-founder-makes-of-an-admins-key-says-nothing",
     case_a_moderator_that_the_founder_makes_of_an_admins_key_says_nothing},
    {"a-question-about-our-own-key-gets-a-yes", case_a_question_about_our_own_key_gets_a_yes},
    {"any-other-question-gets-a-no", case_any_other_question_gets_a_no},
    {"at-most-30-answers-to-a-contact-in-60-s", case_at_most_30_answers_to_a_contact_in_60_s},
    {"an-answer-that-does-not-go-out-is-not-counted", case_an_answer_that_does_not_go_out_is_not_counted},
    {"a-question-before-the-group-is-known-is-not-answered",
     case_a_question_before_the_group_is_known_is_not_answered},
    {"packets-that-are-not-member-proof-are-left", case_packets_that_are_not_member_proof_are_left},
    {"the-file-has-a-line-per-admin", case_the_file_has_a_line_per_admin},
    {"lines-that-are-not-links-are-ignored", case_lines_that_are_not_links_are_ignored},
    {"a-file-that-cannot-be-read-is-never-written", case_a_file_that_cannot_be_read_is_never_written},
    {"a-write-that-fails-keeps-the-link-in-memory", case_a_write_that_fails_keeps_the_link_in_memory},
    {"the-line-of-the-hour", case_the_line_of_the_hour},
    {"the-line-of-the-hour-counts-members-made-and-questions-not-answered",
     case_the_line_of_the_hour_counts_members_made_and_questions_not_answered},
    {"lines-of-what-is-dropped-are-at-most-20-an-hour", case_lines_of_what_is_dropped_are_at_most_20_an_hour},
    {"an-admin-gets-the-founders-word-at-each-connection", case_an_admin_gets_the_founders_word_at_each_connection},
    {"a-word-toxcore-does-not-send-goes-again-3-s-later", case_a_word_toxcore_does_not_send_goes_again_3_s_later},
    {"no-word-while-the-group-is-not-known-nor-to-a-contact-that-is-no-admin",
     case_no_word_while_the_group_is_not_known_nor_to_a_contact_that_is_no_admin},
    {"a-role-asked-is-set-from-the-main-loop-and-answered-with-its-nonce",
     case_a_role_asked_is_set_from_the_main_loop_and_answered_with_its_nonce},
    {"the-eleventh-role-asked-in-a-minute-is-too-many-and-every-one-counts",
     case_the_eleventh_role_asked_in_a_minute_is_too_many_and_every_one_counts},
    {"a-role-asked-by-a-contact-not-on-the-list-is-not-its-admin",
     case_a_role_asked_by_a_contact_not_on_the_list_is_not_its_admin},
    {"a-role-asked-of-another-group-or-of-another-role-is-not-allowed",
     case_a_role_asked_of_another_group_or_of_another_role_is_not_allowed},
    {"a-role-asked-of-a-key-not-listed-or-of-the-founder-itself",
     case_a_role_asked_of_a_key_not_listed_or_of_the_founder_itself},
    {"a-role-that-is-theirs-already-and-one-that-toxcore-refuses",
     case_a_role_that_is_theirs_already_and_one_that_toxcore_refuses},
    {"a-role-asked-never-makes-a-key-banned-here-a-moderator",
     case_a_role_asked_never_makes_a_key_banned_here_a_moderator},
    {"a-role-asked-takes-the-key-off-the-muted-keys", case_a_role_asked_takes_the_key_off_the_muted_keys},
    {"make-member-of-the-key-of-another-admin-is-done-and-it-is-a-moderator-at-its-next-join",
     case_make_member_of_the_key_of_another_admin_is_done_and_it_is_a_moderator_at_its_next_join},
    {"packets-06-and-08-and-a-role-asked-of-another-length-are-left",
     case_packets_06_and_08_and_a_role_asked_of_another_length_are_left},
    {"an-answer-that-toxcore-does-not-send-leaves-the-role-set",
     case_an_answer_that_toxcore_does_not_send_leaves_the_role_set},
    {"roles-asked-past-their-room-are-dropped", case_roles_asked_past_their_room_are_dropped},
    {"a-role-asked-by-a-contact-past-the-contacts-kept-is-dropped",
     case_a_role_asked_by_a_contact_past_the_contacts_kept_is_dropped},
    {"the-line-of-the-hour-counts-the-words-and-the-roles-asked",
     case_the_line_of_the_hour_counts_the_words_and_the_roles_asked},
    {"a-word-that-waited-for-its-3-s-goes-at-once-at-the-next-connection",
     case_a_word_that_waited_for_its_3_s_goes_at_once_at_the_next_connection},
    {"the-minute-of-the-roles-asked-ends-60-s-after-the-oldest",
     case_the_minute_of_the_roles_asked_ends_60_s_after_the_oldest},
    {"the-line-of-the-hour-counts-a-word-and-an-answer-that-toxcore-did-not-send",
     case_the_line_of_the_hour_counts_a_word_and_an_answer_that_toxcore_did_not_send},
    {"the-line-of-the-hour-counts-both-kinds-of-roles-asked-that-were-dropped",
     case_the_line_of_the_hour_counts_both_kinds_of_roles_asked_that_were_dropped},
};

int main(void)
{
    /* A line at a time, so that a case that stops the test leaves the lines before it. */
    setvbuf(stdout, NULL, _IOLBF, 0);
    if (sodium_init() < 0) {
        fprintf(stderr, "libsodium did not start\n");
        return 2;
    }
    const size_t total = sizeof CASES / sizeof CASES[0];
    size_t failed = 0;
    for (size_t i = 0; i < total; i++) {
        world_reset();
        g_case = CASES[i].name;
        g_case_failures = 0;
        CASES[i].run();
        if (g_case_failures > 0) {
            failed++;
            for (size_t l = 0; l < w.line_count && l < 4; l++) {
                printf("    logged: %s\n", w.lines[l]);
            }
        }
    }
    world_reset();
    printf("community-links-test: %zu cases, %zu failed\n", total, failed);
    return failed > 0 ? 1 : 0;
}
