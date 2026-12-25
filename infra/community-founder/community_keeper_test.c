/*
 * The founder keeping the entries (community_keeper.h, docs/GROUP-MODERATION.md section 10.3), and making
 * those of its admins' commands (rule 55): every case runs the keeper on a world of its own, which plays
 * toxcore, the two clocks and the data dir. No Tox instance and no network.
 *
 * Prints each case that fails, with its first check that fails and what the keeper logged, then
 * "N cases, F failed"; exits 1 when any fails.
 */

#include <errno.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "community_keeper.h"

#define NOW      UINT64_C(1766361600)
#define START_MS UINT64_C(1000000)

#define WORLD_PEERS   96
#define WORLD_SENT    512
#define WORLD_GROUP   64
#define WORLD_LINKS   4
#define WORLD_KICKS   16
#define WORLD_RANDOMS 128
#define WORLD_LINES   128
#define WORLD_SAVED   8

/* ---------------------------------------------------------------------------------------------- */
/* the world                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    uint32_t id;
    uint8_t key[KEY_SIZE];
    int role;
    bool here;
    char nick[MEMBER_NICK_MAX + 1];
} World_Peer;

/* Rule 48: a key that a link gives an admin on the list. */
typedef struct {
    uint8_t key[KEY_SIZE];
    uint8_t admin[KEY_SIZE];
    char name[MEMBER_NICK_MAX + 1];
} World_Link;

typedef struct {
    uint32_t peer_id;
    size_t len;
    uint8_t data[MOD_ENTRIES_PACKET_MAX];
    unsigned event; /* when it went, of every packet to the group and every removal */
} World_Sent;

typedef struct {
    uint8_t self_key[KEY_SIZE];
    bool self_key_fails;
    int self_role;
    World_Peer peers[WORLD_PEERS];
    size_t peer_count;
    World_Sent sent[WORLD_SENT];
    size_t sent_count;
    World_Sent group[WORLD_GROUP]; /* to the whole group */
    size_t group_count;
    bool group_fails;
    bool disconnected;
    World_Link links[WORLD_LINKS];
    size_t link_count;
    unsigned events;
    uint32_t kicks[WORLD_KICKS];
    unsigned kick_events[WORLD_KICKS];
    size_t kick_count;
    bool kick_fails;
    unsigned kicks_not_sent; /* this many removals to come are not sent, after gc_kick_peer made the peer a member */
    uint8_t kept_muted[WORLD_KICKS][KEY_SIZE];
    unsigned kept_muted_events[WORLD_KICKS];
    size_t kept_muted_count;
    uint64_t unix_s;
    uint64_t mono;
    uint32_t randoms[WORLD_RANDOMS]; /* given in turn; 0 once they run out */
    size_t random_count;
    size_t random_next;
    uint32_t bounds[WORLD_RANDOMS];
    size_t bound_count;
    int read_result;
    char *file; /* moderation.txt, NUL-terminated; NULL while there is none */
    size_t file_len;
    unsigned writes;
    bool write_fails;
    int mods_read_result;
    char *mods_file; /* moderators.txt, as file; until it is written, there with no key unless mods_missing */
    size_t mods_file_len;
    bool mods_missing; /* moderators.txt is not there, as before a first start */
    unsigned mods_writes;
    unsigned mods_tries; /* writes of moderators.txt, whether they went or not */
    bool mods_write_fails;
    uint8_t saved[WORLD_SAVED][KEY_SIZE]; /* toxcore's own list of moderators in its save, as keys */
    size_t saved_count;
    size_t saved_left_out; /* the entries of it that give no key */
    unsigned saved_asks;
    char lines[WORLD_LINES][KEEPER_LOG_LINE];
    size_t line_count;
} World;

static World w;
static Keeper keeper;

static World_Peer *world_by_id(uint32_t id)
{
    for (size_t i = 0; i < w.peer_count; i++) {
        if (w.peers[i].here && w.peers[i].id == id) {
            return &w.peers[i];
        }
    }
    return NULL;
}

static int world_self_role(void *ctx)
{
    (void)ctx;
    return w.self_role;
}

static bool world_self_key(void *ctx, uint8_t key[KEY_SIZE])
{
    (void)ctx;
    memcpy(key, w.self_key, KEY_SIZE);
    return !w.self_key_fails;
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
    for (size_t i = 0; i < w.peer_count; i++) {
        if (w.peers[i].here && memcmp(w.peers[i].key, key, KEY_SIZE) == 0) {
            *peer_id = w.peers[i].id;
            *role = w.peers[i].role;
            return true;
        }
    }
    return false;
}

static size_t world_saved_moderators(void *ctx, uint8_t (*keys)[KEY_SIZE], size_t cap, size_t *left_out)
{
    (void)ctx;
    w.saved_asks++;
    const size_t n = w.saved_count < cap ? w.saved_count : cap;
    memcpy(keys, w.saved, n * sizeof w.saved[0]);
    *left_out = w.saved_left_out + (w.saved_count - n);
    return n;
}

static bool world_send_private(void *ctx, uint32_t peer_id, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (!world_by_id(peer_id) || len > MOD_ENTRIES_PACKET_MAX || w.sent_count == WORLD_SENT) {
        return false;
    }
    World_Sent *s = &w.sent[w.sent_count++];
    s->peer_id = peer_id;
    s->len = len;
    memcpy(s->data, data, len);
    return true;
}

/* As tox_group_mod_kick_peer: gc_kick_peer makes a moderator or an observer a member before it sends the removal,
 * and a removal not sent leaves the peer in the group. */
static Keeper_Kick world_kick(void *ctx, uint32_t peer_id)
{
    (void)ctx;
    World_Peer *p = world_by_id(peer_id);
    if (!p || w.kick_fails || w.kick_count == WORLD_KICKS) {
        return KEEPER_KICK_REFUSED;
    }
    if (p->role == MOD_ROLE_MODERATOR || p->role == MOD_ROLE_OBSERVER) {
        p->role = MOD_ROLE_USER;
    }
    if (w.kicks_not_sent > 0) {
        w.kicks_not_sent--;
        return KEEPER_KICK_NOT_SENT;
    }
    p->here = false;
    w.kick_events[w.kick_count] = ++w.events;
    w.kicks[w.kick_count++] = peer_id;
    return KEEPER_KICK_DONE;
}

static void world_keep_muted(void *ctx, const uint8_t key[KEY_SIZE])
{
    (void)ctx;
    if (w.kept_muted_count < WORLD_KICKS) {
        memcpy(w.kept_muted[w.kept_muted_count], key, KEY_SIZE);
        w.kept_muted_events[w.kept_muted_count++] = ++w.events;
    }
}

static bool world_send_group(void *ctx, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (w.group_fails || len > MOD_ENTRIES_PACKET_MAX || w.group_count == WORLD_GROUP) {
        return false;
    }
    World_Sent *s = &w.group[w.group_count++];
    s->peer_id = UINT32_MAX;
    s->len = len;
    memcpy(s->data, data, len);
    s->event = ++w.events;
    return true;
}

static bool world_connected(void *ctx)
{
    (void)ctx;
    return !w.disconnected;
}

static bool world_admin_of(void *ctx, const uint8_t key[KEY_SIZE], uint8_t admin[KEY_SIZE],
                           char name[MEMBER_NICK_MAX + 1])
{
    (void)ctx;
    for (size_t i = 0; i < w.link_count; i++) {
        if (memcmp(w.links[i].key, key, KEY_SIZE) == 0) {
            memcpy(admin, w.links[i].admin, KEY_SIZE);
            snprintf(name, MEMBER_NICK_MAX + 1, "%s", w.links[i].name);
            return true;
        }
    }
    return false;
}

static uint64_t world_unix_now(void *ctx)
{
    (void)ctx;
    return w.unix_s;
}

static uint64_t world_mono_ms(void *ctx)
{
    (void)ctx;
    return w.mono;
}

static uint32_t world_random(void *ctx, uint32_t bound)
{
    (void)ctx;
    if (w.bound_count < WORLD_RANDOMS) {
        w.bounds[w.bound_count++] = bound;
    }
    return w.random_next < w.random_count ? w.randoms[w.random_next++] : 0;
}

/* A file of the world read whole, as Keeper_Ops.read gives it. */
static int world_read_text(int result, const char *text, size_t text_len, uint8_t **data, size_t *len)
{
    if (result != KEEPER_READ_OK) {
        return result;
    }
    if (!text) {
        return KEEPER_READ_MISSING;
    }
    uint8_t *copy = malloc(text_len + 1);
    if (!copy) {
        return KEEPER_READ_ERROR;
    }
    memcpy(copy, text, text_len + 1);
    *data = copy;
    *len = text_len;
    return KEEPER_READ_OK;
}

static int world_read(void *ctx, const char *file, uint8_t **data, size_t *len)
{
    (void)ctx;
    *data = NULL;
    *len = 0;
    if (strcmp(file, KEEPER_FILE) == 0) {
        return world_read_text(w.read_result, w.file, w.file_len, data, len);
    }
    if (strcmp(file, KEEPER_MODERATORS_FILE) == 0) {
        if (!w.mods_file && !w.mods_missing) {
            return world_read_text(w.mods_read_result, "", 0, data, len);
        }
        return world_read_text(w.mods_read_result, w.mods_file, w.mods_file_len, data, len);
    }
    return KEEPER_READ_MISSING;
}

/* A file of the world written whole, as Keeper_Ops.write writes it. */
static bool world_write_text(char **text, size_t *text_len, unsigned *writes, const uint8_t *data, size_t len)
{
    char *copy = malloc(len + 1);
    if (!copy) {
        return false;
    }
    memcpy(copy, data, len);
    copy[len] = '\0';
    free(*text);
    *text = copy;
    *text_len = len;
    (*writes)++;
    return true;
}

/* A write that fails gives ENOSPC, as a disk that is full. */
static bool world_write(void *ctx, const char *file, const uint8_t *data, size_t len, int *error)
{
    (void)ctx;
    *error = ENOSPC;
    if (strcmp(file, KEEPER_FILE) == 0) {
        return !w.write_fails && world_write_text(&w.file, &w.file_len, &w.writes, data, len);
    }
    if (strcmp(file, KEEPER_MODERATORS_FILE) == 0) {
        w.mods_tries++;
        return !w.mods_write_fails && world_write_text(&w.mods_file, &w.mods_file_len, &w.mods_writes, data, len);
    }
    return false;
}

static void world_log(void *ctx, const char *line)
{
    (void)ctx;
    if (w.line_count < WORLD_LINES) {
        snprintf(w.lines[w.line_count++], KEEPER_LOG_LINE, "%s", line);
    }
}

static const Keeper_Ops world_ops = {
    .ctx = NULL,
    .self_role = world_self_role,
    .self_key = world_self_key,
    .peer = world_peer,
    .find = world_find,
    .saved_moderators = world_saved_moderators,
    .send_private = world_send_private,
    .send_group = world_send_group,
    .connected = world_connected,
    .admin_of = world_admin_of,
    .kick = world_kick,
    .keep_muted = world_keep_muted,
    .unix_now = world_unix_now,
    .mono_ms = world_mono_ms,
    .random = world_random,
    .read = world_read,
    .write = world_write,
    .log = world_log,
};

static void world_reset(void)
{
    free(w.file);
    free(w.mods_file);
    memset(&w, 0, sizeof w);
    memset(w.self_key, 0xF0, KEY_SIZE);
    w.self_role = MOD_ROLE_FOUNDER;
    w.unix_s = NOW;
    w.mono = START_MS;
    w.read_result = KEEPER_READ_OK;
    w.mods_read_result = KEEPER_READ_OK;
}

/* A peer that toxcore lists from now, with a key of 32 bytes of seed. */
static World_Peer *add_peer(uint8_t seed, int role)
{
    World_Peer *p = &w.peers[w.peer_count];
    p->id = 100 + (uint32_t)w.peer_count;
    w.peer_count++;
    memset(p->key, seed, KEY_SIZE);
    p->role = role;
    p->here = true;
    return p;
}

/* toxcore's own list of moderators in its save: the keys of these seeds, in this order. */
static void saved_of(const uint8_t *seeds, size_t n)
{
    for (size_t i = 0; i < n && w.saved_count < WORLD_SAVED; i++) {
        memset(w.saved[w.saved_count++], seeds[i], KEY_SIZE);
    }
}

static void randoms(size_t n, const uint32_t *values)
{
    for (size_t i = 0; i < n && w.random_count < WORLD_RANDOMS; i++) {
        w.randoms[w.random_count++] = values[i];
    }
}

/* The clock of the main loop moves to START_MS + ms, and the keeper's tick runs. */
static void at_ms(uint64_t ms)
{
    w.mono = START_MS + ms;
    keeper_tick(&keeper);
}

static void start(void)
{
    keeper_init(&keeper, &world_ops);
    keeper_load(&keeper);
}

/* ---------------------------------------------------------------------------------------------- */
/* entries and packets                                                                             */
/* ---------------------------------------------------------------------------------------------- */

static Mod_Entry entry_of(uint8_t kind, uint8_t seed, uint64_t at)
{
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    Mod_Entry e;
    mod_entry_make(&e, kind, key, at, MOD_ANCHOR_NONE, NULL);
    return e;
}

/* A key of its own for each index: 7E, then zeros, then the index. */
static Mod_Entry entry_indexed(uint8_t kind, uint32_t index, uint64_t at)
{
    uint8_t key[KEY_SIZE];
    memset(key, 0, KEY_SIZE);
    key[0] = 0x7E;
    put_u32_be(key + KEY_SIZE - 4, index);
    Mod_Entry e;
    mod_entry_make(&e, kind, key, at, MOD_ANCHOR_NONE, NULL);
    return e;
}

static Mod_Entry deletion_of_text(uint8_t seed, uint64_t at, uint32_t id)
{
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    uint8_t anchor[MOD_ANCHOR_SIZE];
    memset(anchor, 0, sizeof anchor);
    put_u32_be(anchor, id);
    Mod_Entry e;
    mod_entry_make(&e, MOD_DELETION, key, at, MOD_ANCHOR_TEXT, anchor);
    return e;
}

static Mod_Entry deletion_of_file(uint8_t seed, uint64_t at, uint8_t fill)
{
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    uint8_t anchor[MOD_ANCHOR_SIZE];
    memset(anchor, fill, sizeof anchor);
    Mod_Entry e;
    mod_entry_make(&e, MOD_DELETION, key, at, MOD_ANCHOR_FILE, anchor);
    return e;
}

static void digest_of(const Mod_Entry *entries, size_t n, uint8_t out[MOD_DIGEST_SIZE])
{
    static Mod_Entry sorted[MOD_HELD_MAX];
    memcpy(sorted, entries, n * sizeof *entries);
    qsort(sorted, n, sizeof *sorted, mod_entry_compare);
    mod_digest(sorted, n, out);
}

static bool send_entries(const World_Peer *from, uint8_t flags, const Mod_Entry *entries, size_t n)
{
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const size_t len = mod_entries_packet(packet, flags, entries, n);
    return keeper_packet(&keeper, from->id, packet, len);
}

static bool send_state(const World_Peer *from, uint8_t kind, uint16_t count, const uint8_t digest[MOD_DIGEST_SIZE])
{
    uint8_t packet[MOD_STATE_SIZE];
    mod_state_packet(packet, kind, count, digest);
    return keeper_packet(&keeper, from->id, packet, sizeof packet);
}

/* An ask whose state is nobody's: count 0 and a digest of 32 bytes of 0x5A. */
static bool send_other_ask(const World_Peer *from)
{
    uint8_t digest[MOD_DIGEST_SIZE];
    memset(digest, 0x5A, sizeof digest);
    return send_state(from, MOD_STATE_ASK, 0, digest);
}

/* moderation.txt of these entries, one a line, in the order given. */
static void file_of(const Mod_Entry *entries, size_t n)
{
    char *text = malloc(n * (KEEPER_LINE_LEN + 1) + 1);
    size_t off = 0;
    for (size_t i = 0; i < n; i++) {
        bin_to_hex(entries[i].raw, MOD_ENTRY_SIZE, text + off);
        off += KEEPER_LINE_LEN;
        text[off++] = '\n';
    }
    text[off] = '\0';
    free(w.file);
    w.file = text;
    w.file_len = off;
}

static void file_text(const char *text)
{
    free(w.file);
    w.file_len = strlen(text);
    w.file = malloc(w.file_len + 1);
    memcpy(w.file, text, w.file_len + 1);
}

static void mods_text(const char *text)
{
    free(w.mods_file);
    w.mods_file_len = strlen(text);
    w.mods_file = malloc(w.mods_file_len + 1);
    memcpy(w.mods_file, text, w.mods_file_len + 1);
}

/* Whether moderators.txt was written as the keys of these seeds, one a line, in this order. */
static bool mods_are(const uint8_t *seeds, size_t n)
{
    char want[8 * (KEY_HEX_LEN + 1) + 1];
    size_t off = 0;
    for (size_t i = 0; i < n && i < 8; i++) {
        uint8_t key[KEY_SIZE];
        memset(key, seeds[i], KEY_SIZE);
        bin_to_hex(key, KEY_SIZE, want + off);
        off += KEY_HEX_LEN;
        want[off++] = '\n';
    }
    want[off] = '\0';
    return w.mods_file && strcmp(w.mods_file, want) == 0;
}

static size_t sent_to(uint32_t peer_id)
{
    size_t n = 0;
    for (size_t i = 0; i < w.sent_count; i++) {
        n += w.sent[i].peer_id == peer_id;
    }
    return n;
}

/* The nth packet sent to a peer, from 0, or NULL. */
static const World_Sent *nth_to(uint32_t peer_id, size_t nth)
{
    for (size_t i = 0; i < w.sent_count; i++) {
        if (w.sent[i].peer_id == peer_id && nth-- == 0) {
            return &w.sent[i];
        }
    }
    return NULL;
}

static bool is_state(const World_Sent *s, uint8_t kind, uint16_t count, const uint8_t digest[MOD_DIGEST_SIZE])
{
    uint8_t want[MOD_STATE_SIZE];
    mod_state_packet(want, kind, count, digest);
    return s && s->len == sizeof want && memcmp(s->data, want, sizeof want) == 0;
}

static bool is_entries(const World_Sent *s, uint8_t flags, const Mod_Entry *entries, size_t n)
{
    uint8_t want[MOD_ENTRIES_PACKET_MAX];
    const size_t len = mod_entries_packet(want, flags, entries, n);
    return s && s->len == len && memcmp(s->data, want, len) == 0;
}

/* A command's ban, unban or purge of the key of seed. */
static Keeper_Act_Result act(uint8_t kind, uint8_t seed)
{
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    Keeper_Act_Result r;
    keeper_act(&keeper, kind, key, &r);
    return r;
}

/* Rule 48 links the key of seed to the admin of admin_seed, whose contact calls itself name. */
static void link_admin(uint8_t seed, uint8_t admin_seed, const char *name)
{
    World_Link *l = &w.links[w.link_count++];
    memset(l->key, seed, KEY_SIZE);
    memset(l->admin, admin_seed, KEY_SIZE);
    snprintf(l->name, sizeof l->name, "%s", name);
}

/* What toxcore lists now, as the founder collects it for a command: the bot itself, then each peer here. */
static size_t members_now(Member *out)
{
    size_t n = 0;
    memset(&out[n], 0, sizeof out[n]);
    memcpy(out[n].key, w.self_key, KEY_SIZE);
    out[n].role = TOX_GROUP_ROLE_FOUNDER;
    out[n].is_self = true;
    n++;
    for (size_t i = 0; i < w.peer_count; i++) {
        const World_Peer *p = &w.peers[i];
        if (!p->here) {
            continue;
        }
        memset(&out[n], 0, sizeof out[n]);
        out[n].peer_id = p->id;
        memcpy(out[n].key, p->key, KEY_SIZE);
        out[n].role = (Tox_Group_Role)p->role;
        snprintf(out[n].nick, sizeof out[n].nick, "%s", p->nick);
        n++;
    }
    return n;
}

static char g_reply[KEEPER_REPLY_MAX];

/* An admin's command of kind with arg, on what toxcore lists now; its reply in g_reply. */
static Keeper_Command command(uint8_t kind, const char *arg)
{
    static Member members[WORLD_PEERS + 1];
    const size_t n = members_now(members);
    Keeper_Command c;
    keeper_command(&keeper, kind, arg, members, n, &c, g_reply, sizeof g_reply);
    return c;
}

/* The reply of /bans, on what toxcore lists now, in g_reply. */
static const char *bans_reply(void)
{
    static Member members[WORLD_PEERS + 1];
    const size_t n = members_now(members);
    keeper_bans_reply(&keeper, members, n, g_reply, sizeof g_reply);
    return g_reply;
}

/* The key of seed, whole: 64 hex digits, in capitals or not. */
static const char *whole_key(uint8_t seed, bool small)
{
    static char hex[KEY_HEX_LEN + 1];
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    bin_to_hex(key, KEY_SIZE, hex);
    for (size_t i = 0; small && i < KEY_HEX_LEN; i++) {
        if (hex[i] >= 'A' && hex[i] <= 'F') {
            hex[i] = (char)(hex[i] - 'A' + 'a');
        }
    }
    return hex;
}

static bool reply_is(const char *want)
{
    return strcmp(g_reply, want) == 0;
}

static size_t reply_lines(void)
{
    size_t n = g_reply[0] != '\0';
    for (const char *c = g_reply; *c != '\0'; c++) {
        n += *c == '\n';
    }
    return n;
}

/* Whether the nth packet to the group is a change (rule 17) of this one entry. */
static bool group_is(size_t nth, const Mod_Entry *entry)
{
    return nth < w.group_count && is_entries(&w.group[nth], MOD_FLAG_CHANGE, entry, 1);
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

static const uint8_t *key_of(uint8_t seed)
{
    static uint8_t keys[8][KEY_SIZE];
    static size_t next;
    uint8_t *k = keys[next++ % 8];
    memset(k, seed, KEY_SIZE);
    return k;
}

/* --- moderation.txt (rule 54) --- */

static void case_first_entry_writes_the_file(void)
{
    start();
    check(keeper_held(&keeper) == 0, "held %zu with no moderation.txt", keeper_held(&keeper));
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW);
    check(send_entries(m1, MOD_FLAG_CHANGE, &ban, 1), "02 6F was not taken as the keeper's");
    check(keeper_held(&keeper) == 1, "held %zu, not 1", keeper_held(&keeper));
    check(w.writes == 1, "%u writes, not 1", w.writes);
    char line[KEEPER_LINE_LEN + 2];
    bin_to_hex(ban.raw, MOD_ENTRY_SIZE, line);
    strcat(line, "\n");
    check(w.file && strcmp(w.file, line) == 0, "moderation.txt is not the one line of the ban");
    check(logged("entries from 11111111: 1 of 1 taken, 1 held"), "no line of the entry taken");
}

static void case_every_line_that_reads(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW - 100);
    const Mod_Entry purge = entry_of(MOD_PURGE, 0x22, NOW - 50);
    const Mod_Entry deletion = deletion_of_text(0x23, NOW - 10, 7);
    const Mod_Entry unban = entry_of(MOD_UNBAN, 0x24, NOW - 5);
    uint8_t zero_key[KEY_SIZE];
    memset(zero_key, 0, sizeof zero_key);
    Mod_Entry no_key;
    mod_entry_make(&no_key, MOD_BAN, zero_key, NOW, MOD_ANCHOR_NONE, NULL);
    char hex[5][KEEPER_LINE_LEN + 1];
    bin_to_hex(ban.raw, MOD_ENTRY_SIZE, hex[0]);
    bin_to_hex(purge.raw, MOD_ENTRY_SIZE, hex[1]);
    for (char *c = hex[1]; *c; c++) {
        if (*c >= 'A' && *c <= 'F') {
            *c = (char)(*c - 'A' + 'a');
        }
    }
    bin_to_hex(deletion.raw, MOD_ENTRY_SIZE, hex[2]);
    bin_to_hex(no_key.raw, MOD_ENTRY_SIZE, hex[3]);
    bin_to_hex(unban.raw, MOD_ENTRY_SIZE, hex[4]);
    char not_hex[KEEPER_LINE_LEN + 1];
    memset(not_hex, 'Z', KEEPER_LINE_LEN);
    not_hex[KEEPER_LINE_LEN] = '\0';
    static char text[8 * (KEEPER_LINE_LEN + 4)];
    snprintf(text, sizeof text, "%s\n%s\r\n\n%s\n%s\n%s\n0123456789\n%s  ", hex[0], hex[1], hex[2], not_hex, hex[3],
             hex[4]);
    file_text(text);
    start();
    check(keeper_held(&keeper) == 4, "held %zu, not the 4 lines that read", keeper_held(&keeper));
    check(mod_store_banned(&keeper.store, key_of(0x21)), "the ban of the first line is not held");
    check(mod_store_purge(&keeper.store, key_of(0x22)) != NULL, "the purge in small letters is not held");
    const Mod_Entry *last = mod_store_register(&keeper.store, key_of(0x24));
    check(last && mod_entry_kind(last) == MOD_UNBAN, "the last line, with no line end, is not held");
    check(logged("moderation.txt: 3 line(s) ignored, not an entry"), "no line of the 3 lines ignored");
    check(w.writes == 0, "%u writes at the load", w.writes);
}

static void case_the_newer_and_the_limits_at_the_load(void)
{
    static Mod_Entry lines[2 + 513];
    lines[0] = entry_of(MOD_BAN, 0x21, 10);
    lines[1] = entry_of(MOD_UNBAN, 0x21, 20);
    for (uint32_t i = 1; i <= 513; i++) {
        lines[1 + i] = entry_indexed(MOD_BAN, i, 99 + i);
    }
    file_of(lines, 2 + 513);
    start();
    check(keeper_held(&keeper) == 512, "held %zu, not 512", keeper_held(&keeper));
    check(mod_store_register(&keeper.store, key_of(0x21)) == NULL, "the unban at 20 is held past the limit");
    const Mod_Entry first = entry_indexed(MOD_BAN, 1, 100);
    const Mod_Entry newest = entry_indexed(MOD_BAN, 513, 612);
    check(!mod_store_banned(&keeper.store, mod_entry_key(&first)), "the ban at 100 is held past the limit");
    check(mod_store_banned(&keeper.store, mod_entry_key(&newest)), "the ban at 612 is not held");
    check(w.writes == 0, "%u writes at the load", w.writes);
}

static void case_unreadable_takes_and_writes_nothing(void)
{
    w.read_result = KEEPER_READ_ERROR;
    start();
    check(logged("moderation.txt could not be read"), "no line of the file that could not be read");
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "held %zu", keeper_held(&keeper));
    check(w.writes == 0, "%u writes over a file that could not be read", w.writes);
    check(logged("entries from 11111111 not taken: moderation.txt could not be read"),
          "no line of the entry not taken");
}

static void case_written_whole_in_order(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry deletion = deletion_of_file(0x23, NOW, 0xAA);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x22, NOW);
    const Mod_Entry purge = entry_of(MOD_PURGE, 0x21, NOW);
    const Mod_Entry three[] = {deletion, ban, purge};
    send_entries(m1, MOD_FLAG_CHANGE, three, 3);
    char want[3 * (KEEPER_LINE_LEN + 1) + 1];
    char *p = want;
    const Mod_Entry *order[] = {&ban, &purge, &deletion};
    for (size_t i = 0; i < 3; i++) {
        bin_to_hex(order[i]->raw, MOD_ENTRY_SIZE, p);
        p += KEEPER_LINE_LEN;
        *p++ = '\n';
    }
    *p = '\0';
    check(w.writes == 1, "%u writes for one packet, not 1", w.writes);
    check(w.file && strcmp(w.file, want) == 0, "moderation.txt is not the ban, the purge and the deletion in order");
    const Mod_Entry unban = entry_of(MOD_UNBAN, 0x22, NOW + 1);
    send_entries(m1, MOD_FLAG_CHANGE, &unban, 1);
    p = want;
    const Mod_Entry *after[] = {&unban, &purge, &deletion};
    for (size_t i = 0; i < 3; i++) {
        bin_to_hex(after[i]->raw, MOD_ENTRY_SIZE, p);
        p += KEEPER_LINE_LEN;
        *p++ = '\n';
    }
    *p = '\0';
    check(w.writes == 2, "%u writes after the unban, not 2", w.writes);
    check(w.file && strcmp(w.file, want) == 0, "moderation.txt after the unban is not the whole of what is held");
    check(keeper_held(&keeper) == 3, "held %zu, not 3", keeper_held(&keeper));
}

static void case_not_written_not_taken(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW);
    w.write_fails = true;
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "held %zu though moderation.txt was not written", keeper_held(&keeper));
    check(logged("entries from 11111111: 1 of 1 not taken, moderation.txt was not written"),
          "no line of the entry not written");
    char why[KEEPER_LOG_LINE];
    snprintf(why, sizeof why, "cannot write moderation.txt: %s", strerror(ENOSPC));
    check(logged(why), "no line of the write that failed, with its reason");
    w.write_fails = false;
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 1, "held %zu once written, not 1", keeper_held(&keeper));
    check(w.writes == 1, "%u writes, not 1", w.writes);
}

static void case_a_restart_reads_what_was_written(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry three[] = {entry_of(MOD_BAN, 0x21, NOW), entry_of(MOD_PURGE, 0x22, NOW),
                               deletion_of_text(0x23, NOW, 9)};
    send_entries(m1, MOD_FLAG_CHANGE, three, 3);
    uint8_t digest[MOD_DIGEST_SIZE];
    memcpy(digest, keeper.digest, sizeof digest);
    start();
    check(keeper_held(&keeper) == 3, "held %zu after the restart, not 3", keeper_held(&keeper));
    check(memcmp(keeper.digest, digest, sizeof digest) == 0, "the digest after the restart is another");
    check(w.writes == 1, "%u writes, not 1", w.writes);
}

/* --- the entries taken (rules 14, 20 and 22) --- */

static void case_taken_whatever_its_flags(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW);
    const Mod_Entry purge = entry_of(MOD_PURGE, 0x22, NOW);
    check(send_entries(m1, 0, &ban, 1), "02 6F with no flag was not the keeper's");
    check(send_entries(m1, MOD_FLAG_LAST, &purge, 1), "02 6F with bit 1 was not the keeper's");
    check(keeper_held(&keeper) == 2, "held %zu, not 2", keeper_held(&keeper));
    check(logged("entries from 11111111: 1 of 1 taken, 1 held"), "no line of the first entry");
    check(logged("entries from 11111111: 1 of 1 taken, 2 held"), "no line of the second entry");
}

static void case_dropped_from_a_member(void)
{
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x22, NOW);
    send_entries(u1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "a member's entry is held");
    check(w.writes == 0, "%u writes for a member's entry", w.writes);
    check(logged("entries from 21212121 dropped: role"), "no line of the member's entries dropped");
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 1, "the moderator's entry is not held");
}

static void case_passed_over_with_the_check_that_failed(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    uint8_t zero_key[KEY_SIZE];
    memset(zero_key, 0, sizeof zero_key);
    uint8_t text_id[MOD_ANCHOR_SIZE];
    memset(text_id, 0, sizeof text_id);
    put_u32_be(text_id, 5);
    Mod_Entry five[5];
    mod_entry_make(&five[0], 0x05, key_of(0x31), NOW, MOD_ANCHOR_NONE, NULL);
    mod_entry_make(&five[1], MOD_BAN, zero_key, 0, MOD_ANCHOR_NONE, NULL);
    mod_entry_make(&five[2], MOD_BAN, key_of(0x32), 0, MOD_ANCHOR_NONE, NULL);
    mod_entry_make(&five[3], MOD_BAN, key_of(0x33), NOW, MOD_ANCHOR_TEXT, text_id);
    five[4] = entry_of(MOD_BAN, 0x21, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, five, 5);
    check(keeper_held(&keeper) == 1, "held %zu, not the one entry that reads", keeper_held(&keeper));
    check(logged("entries from 11111111: 1 of 5 taken, 1 held; not taken: kind, key, time, anchor"),
          "the line does not give each check of rule 20 that failed, in order");
}

static void case_dropped_with_the_reasons_of_rule_14(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    add_peer(0x12, MOD_ROLE_MODERATOR);
    const Mod_Entry five[] = {
        entry_of(MOD_BAN, 0x21, NOW + 301), entry_of(MOD_BAN, 0x11, NOW), entry_of(MOD_BAN, 0xF0, NOW),
        entry_of(MOD_BAN, 0x12, NOW),       entry_of(MOD_BAN, 0x22, NOW + 300),
    };
    send_entries(m1, MOD_FLAG_CHANGE, five, 5);
    check(keeper_held(&keeper) == 1, "held %zu, not the one at now + 300", keeper_held(&keeper));
    check(logged("entries from 11111111: 1 of 5 taken, 1 held; not taken: future, self, founder, moderator"),
          "the line does not give each reason of rule 14, in order");
}

/* Rule 16 lets the entries kept least go for those taken: the log gives each by its kind and tag, and the hour
 * counts them. */
static void case_the_entries_that_go_past_the_limit_for_those_taken_are_logged_and_counted(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    full[0] = entry_of(MOD_BAN, 0x31, NOW - 2000);
    full[1] = entry_of(MOD_UNBAN, 0x32, NOW - 1999);
    for (uint32_t i = 2; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW - 1000 + i);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry two[] = {entry_of(MOD_BAN, 0x21, NOW), entry_of(MOD_PURGE, 0x22, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, two, 2);
    check(keeper_held(&keeper) == MOD_LIMIT_REGISTERS && mod_store_banned(&keeper.store, key_of(0x21)) &&
              !mod_store_banned(&keeper.store, key_of(0x31)) && !mod_store_register(&keeper.store, key_of(0x32)),
          "the two entries kept least did not go for the two taken");
    check(logged("entries from 11111111: 2 of 2 taken, 512 held"), "no line of the entries taken");
    check(logged("entries from 11111111: past the limit, 2 went for them: ban 31313131, unban 32323232"),
          "the entries that went were not logged by their kinds and tags");
    keeper_hour(&keeper);
    check(logged("gone past the limit 2, not taken past the limit 0; held 512"),
          "the hour does not count the entries that went");
}

/* Rule 16 lets a manager's entry go itself, as it came, when every entry held of its kind is kept before it, as
 * 512 entries at the clock's slack ahead are: the log gives each by its kind and tag, and the hour counts them. */
static void case_the_entries_that_rule_16_lets_go_as_they_came_are_logged_and_counted(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    for (uint32_t i = 0; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW + MOD_CLOCK_SLACK_SECONDS);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry two[] = {entry_of(MOD_BAN, 0x44, NOW), entry_of(MOD_PURGE, 0x45, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, two, 2);
    check(keeper_held(&keeper) == MOD_LIMIT_REGISTERS && !mod_store_banned(&keeper.store, key_of(0x44)) &&
              !mod_store_purge(&keeper.store, key_of(0x45)) && w.writes == 0,
          "an entry that rule 16 let go as it came was kept");
    check(logged("entries from 11111111: past the limit, 2 not taken: ban 44444444, purge 45454545"),
          "the entries let go as they came were not logged by their kinds and tags");
    keeper_hour(&keeper);
    check(logged("gone past the limit 0, not taken past the limit 2; held 512"),
          "the hour does not count the entries let go as they came");
}

/* Rule 16's lines of the entries that went for those taken, as the one of a write of moderators.txt that fails:
 * the first, then at most one an hour, which says how many were not written since the last; the hour counts each
 * entry that went. */
static void case_the_lines_of_the_entries_that_go_past_the_limit_are_one_then_one_an_hour(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    for (uint32_t i = 0; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW - 1000 + i);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    for (uint8_t i = 0; i < 3; i++) {
        const Mod_Entry ban = entry_of(MOD_BAN, (uint8_t)(0x21 + i), NOW);
        send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    }
    check(lines_with("past the limit, 1 went for them") == 1 && keeper.hour.gone == 3,
          "%zu lines of 3 packets whose entries went past the limit in a minute, not 1; the hour counts %u, not 3",
          lines_with("past the limit, 1 went for them"), keeper.hour.gone);
    at_ms(3599999);
    const Mod_Entry fourth = entry_of(MOD_BAN, 0x24, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &fourth, 1);
    check(lines_with("past the limit, 1 went for them") == 1, "a line of entries that went, within the hour");
    at_ms(3600000);
    const Mod_Entry fifth = entry_of(MOD_BAN, 0x25, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &fifth, 1);
    check(lines_with("past the limit, 1 went for them") == 2 &&
              lines_with("; 3 line(s) like this not written since the last") == 1,
          "not one line an hour after the first, with the 3 lines not written");
    for (uint8_t i = 0; i < 2; i++) {
        const Mod_Entry ban = entry_of(MOD_BAN, (uint8_t)(0x26 + i), NOW);
        send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    }
    at_ms(7200000);
    const Mod_Entry eighth = entry_of(MOD_BAN, 0x28, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &eighth, 1);
    check(lines_with("past the limit, 1 went for them") == 3 &&
              lines_with("; 2 line(s) like this not written since the last") == 1,
          "not a third line an hour after the second, with the 2 lines not written since the second");
}

/* Rule 16's lines of the entries that it lets go as they came, the same way. */
static void case_the_lines_of_the_entries_that_rule_16_lets_go_as_they_came_are_one_then_one_an_hour(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    for (uint32_t i = 0; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW + MOD_CLOCK_SLACK_SECONDS);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x44, NOW);
    for (int i = 0; i < 10; i++) {
        send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    }
    check(lines_with("past the limit, 1 not taken") == 1 && keeper.hour.not_taken_at_limit == 10,
          "%zu lines of 10 packets whose entry rule 16 let go as it came, not 1; the hour counts %u, not 10",
          lines_with("past the limit, 1 not taken"), keeper.hour.not_taken_at_limit);
    at_ms(3599999);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(lines_with("past the limit, 1 not taken") == 1, "a line of an entry let go as it came, within the hour");
    at_ms(3600000);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(lines_with("past the limit, 1 not taken") == 2 &&
              logged("entries from 11111111: past the limit, 1 not taken: ban 44444444; 10 line(s) like this not "
                     "written since the last"),
          "not one line an hour after the first, with the 10 lines not written");
    for (int i = 0; i < 2; i++) {
        send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    }
    at_ms(7200000);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(lines_with("past the limit, 1 not taken") == 3 &&
              logged("entries from 11111111: past the limit, 1 not taken: ban 44444444; 2 line(s) like this not "
                     "written since the last"),
          "not a third line an hour after the second, with the 2 lines not written since the second");
}

/* Rule 16's two lines are kept apart: an entry let go as it came, a minute after the line of an entry that went for
 * one taken, has the first line of its own kind. */
static void case_the_two_lines_of_rule_16_are_each_the_first_of_their_kind_within_an_hour(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    full[0] = entry_of(MOD_BAN, 0x31, NOW - 2000);
    for (uint32_t i = 1; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW + MOD_CLOCK_SLACK_SECONDS);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry taken = entry_of(MOD_BAN, 0x21, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &taken, 1);
    check(logged("entries from 11111111: past the limit, 1 went for them: ban 31313131"),
          "no line of the entry that went for the one taken");
    at_ms(60000);
    const Mod_Entry let_go = entry_of(MOD_BAN, 0x44, NOW - 1);
    send_entries(m1, MOD_FLAG_CHANGE, &let_go, 1);
    check(mod_store_banned(&keeper.store, key_of(0x21)) && !mod_store_banned(&keeper.store, key_of(0x44)) &&
              logged("entries from 11111111: past the limit, 1 not taken: ban 44444444"),
          "no first line of the entry let go as it came, a minute after the line of the entry that went");
}

static void case_the_role_kept_for_a_moderator_gone(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m2->id);
    m2->here = false;
    const Mod_Entry two[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x29, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, two, 2);
    check(keeper_held(&keeper) == 1, "held %zu, not 1", keeper_held(&keeper));
    check(mod_store_banned(&keeper.store, key_of(0x29)), "the ban of a key never seen, a member, is not held");
    check(logged("entries from 11111111: 1 of 2 taken, 1 held; not taken: moderator"),
          "a moderator gone is not one by the role kept for them");
}

static void case_packets_that_do_not_read(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    static uint8_t big[MOD_HEAD_SIZE + MOD_ENTRY_SIZE * 19];
    memset(big, 0, sizeof big);
    mod_put_head(big, MOD_PKT_ENTRIES);
    big[9] = 19;
    check(keeper_packet(&keeper, m1->id, big, sizeof big), "02 6F of 19 entries was not the keeper's");
    check(logged("entries from 11111111 dropped: count"), "no line of 02 6F over 18 entries");
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW);
    const size_t len = mod_entries_packet(packet, MOD_FLAG_CHANGE, &ban, 1);
    keeper_packet(&keeper, m1->id, packet, 9);
    keeper_packet(&keeper, m1->id, packet, len - 1);
    check(lines_with("entries from 11111111 dropped: length") == 2, "not two lines of 02 6F of another length");
    uint8_t state[MOD_STATE_SIZE];
    mod_state_packet(state, MOD_STATE_STATE, 1, keeper.digest);
    keeper_packet(&keeper, m1->id, state, sizeof state - 1);
    check(logged("state from 11111111 dropped: length"), "no line of 02 70 of 42 bytes");
    state[8] = 3;
    keeper_packet(&keeper, m1->id, state, sizeof state);
    check(logged("state from 11111111 dropped: kind"), "no line of 02 70 of kind 3");
    packet[7] = 0x42;
    check(!keeper_packet(&keeper, m1->id, packet, len), "another packet of the magic is taken as the keeper's");
    check(!keeper_packet(&keeper, m1->id, packet, 6), "the magic alone is taken as the keeper's");
    check(keeper_held(&keeper) == 0 && w.sent_count == 0, "a packet that does not read changed something");
}

/* --- the role of an entry's key, and moderators.txt (rule 54) --- */

static void case_a_moderator_seen_before_a_restart_is_one_after_it(void)
{
    start();
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m2->id);
    m2->here = false;
    start(); /* a restart: what was in memory is gone, the files stay */
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry three[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_PURGE, 0x12, NOW),
                               deletion_of_text(0x12, NOW, 7)};
    send_entries(m1, MOD_FLAG_CHANGE, three, 3);
    check(keeper_held(&keeper) == 0 && w.writes == 0,
          "a moderator's entries about a moderator not online were taken after a restart");
    check(logged("entries from 11111111: none of 3 taken; not taken: moderator, moderator, moderator"),
          "no line of the entries about a moderator not taken");
    check(w.mods_writes == 2 && mods_are((const uint8_t[]){0x12, 0x11}, 2),
          "moderators.txt is not the moderator who joined before the restart, then the one after it");
}

static void case_the_key_of_an_admin_is_a_moderator_whatever_toxcore_gives(void)
{
    link_admin(0x12, 0xA1, "admin-a");
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "a moderator's ban of the key of an admin, never seen, was taken");
    add_peer(0x12, MOD_ROLE_USER); /* toxcore gives it as a member: its join, before the link makes it a moderator */
    const Mod_Entry purge = entry_of(MOD_PURGE, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &purge, 1);
    check(keeper_held(&keeper) == 0 && w.writes == 0,
          "a moderator's purge of the key of an admin that toxcore gives as a member was taken");
    check(lines_with("none of 1 taken; not taken: moderator") == 2, "no line of each entry not taken");
}

static void case_moderators_txt_follows_the_roles_that_toxcore_gives(void)
{
    start();
    World_Peer *m = add_peer(0x12, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m->id);
    keeper_peer_joined(&keeper, m->id);
    check(w.mods_writes == 1 && mods_are((const uint8_t[]){0x12}, 1),
          "moderators.txt is not the one moderator, written once");
    World_Peer *u = add_peer(0x13, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u->id);
    check(w.mods_writes == 1, "moderators.txt was written for a member");
    u->role = MOD_ROLE_MODERATOR;
    keeper_role_changed(&keeper, u->id, MOD_ROLE_MODERATOR);
    check(w.mods_writes == 2 && mods_are((const uint8_t[]){0x12, 0x13}, 2),
          "moderators.txt does not hold a member made a moderator");
    m->role = MOD_ROLE_USER;
    keeper_role_changed(&keeper, m->id, MOD_ROLE_USER);
    check(w.mods_writes == 3 && mods_are((const uint8_t[]){0x13}, 1),
          "moderators.txt still holds a moderator made a member");
    const World_Peer *p = add_peer(0x14, MOD_ROLE_MODERATOR);
    send_other_ask(p);
    check(w.mods_writes == 4 && mods_are((const uint8_t[]){0x13, 0x14}, 2),
          "moderators.txt does not hold the sender of a packet that toxcore gives as a moderator");
    m->here = false;
    u->here = false;
    start();
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x13, NOW)};
    send_entries(p, MOD_FLAG_CHANGE, bans, 2);
    check(keeper_held(&keeper) == 1 && mod_store_banned(&keeper.store, key_of(0x12)),
          "after a restart, the ban of the moderator made a member was not taken, or that of the moderator was");
}

static void case_an_unreadable_moderators_txt_is_never_written_and_a_key_not_online_is_a_moderator(void)
{
    w.mods_read_result = KEEPER_READ_ERROR;
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m1->id);
    add_peer(0x13, MOD_ROLE_USER);
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x13, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, bans, 2);
    check(keeper_held(&keeper) == 1 && mod_store_banned(&keeper.store, key_of(0x13)),
          "the ban of a member online was not taken, or that of a key not online was");
    check(logged("moderators.txt could not be read"), "no line of moderators.txt that could not be read");
    check(w.mods_writes == 0 && !w.mods_file, "moderators.txt was written while it could not be read");
}

static void case_a_moderator_past_the_roles_kept_in_memory_is_still_one(void)
{
    start();
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m2->id);
    m2->here = false;
    World_Peer *u = add_peer(0x20, MOD_ROLE_USER);
    for (uint32_t i = 0; i < KEEPER_ROLES; i++) {
        memset(u->key, 0, KEY_SIZE);
        u->key[0] = 0x7D;
        put_u32_be(u->key + KEY_SIZE - 4, i);
        keeper_peer_joined(&keeper, u->id);
    }
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "a moderator's ban of a moderator was taken once %d other keys were seen",
          KEEPER_ROLES);
    check(w.mods_writes == 2, "%u writes of moderators.txt, not one for each moderator", w.mods_writes);
}

static void case_lines_of_moderators_txt_that_are_not_keys_are_ignored(void)
{
    char small12[KEY_HEX_LEN + 1];
    char big13[KEY_HEX_LEN + 1];
    snprintf(small12, sizeof small12, "%s", whole_key(0x12, true));
    snprintf(big13, sizeof big13, "%s", whole_key(0x13, false));
    char text[4 * (KEY_HEX_LEN + 8)];
    snprintf(text, sizeof text, "%s\r\nnot a key\n\n%s  \n%s0\n", small12, big13, whole_key(0x14, false));
    mods_text(text);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x13, NOW),
                              entry_of(MOD_BAN, 0x14, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, bans, 3);
    check(keeper_held(&keeper) == 1 && mod_store_banned(&keeper.store, key_of(0x14)),
          "a key on a line that reads is not a moderator, or one on a line ignored is");
    check(logged("moderators.txt: 2 line(s) ignored, not a key"), "no line of the 2 lines ignored");
    check(mods_are((const uint8_t[]){0x12, 0x13, 0x11}, 3),
          "moderators.txt is not the keys that read, then the sender of the entries");
}

static void case_a_write_of_moderators_txt_that_fails_keeps_the_moderator_and_goes_again(void)
{
    start();
    w.mods_write_fails = true;
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m2->id);
    m2->here = false;
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "a moderator not written to moderators.txt was not kept as one in memory");
    check(w.mods_tries == 1 && lines_with("cannot write moderators.txt") == 1,
          "%u writes of moderators.txt and %zu lines of them, not 1 and 1, before a minute", w.mods_tries,
          lines_with("cannot write moderators.txt"));
    w.mods_write_fails = false;
    const World_Peer *u = add_peer(0x21, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u->id);
    check(w.mods_tries == 1, "moderators.txt was written again at a role before a minute");
    at_ms(60000);
    check(w.mods_writes == 1 && mods_are((const uint8_t[]){0x12, 0x11}, 2),
          "moderators.txt was not written again a minute after the write that failed");
}

/* A write of moderators.txt that fails goes again at most once a minute, whatever comes meanwhile, and on its own
 * from the tick: a line at the first failure, then at most one an hour, and one when a write goes again. */
static void case_a_write_of_moderators_txt_that_fails_goes_again_once_a_minute_and_is_logged_once_an_hour(void)
{
    start();
    w.mods_write_fails = true;
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m1->id);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW);
    for (int i = 0; i < 30; i++) {
        send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    }
    char first[KEEPER_LOG_LINE];
    snprintf(first, sizeof first,
             "cannot write moderators.txt: %s; it is written again at most once a minute, and this is logged at "
             "most once an hour",
             strerror(ENOSPC));
    check(w.mods_tries == 1, "%u writes of moderators.txt at a join and 30 packets of a moderator, not 1",
          w.mods_tries);
    check(lines_with("cannot write moderators.txt") == 1 && logged(first),
          "not one line of the first write that failed");
    at_ms(59999);
    check(w.mods_tries == 1, "moderators.txt was written again before a minute");
    at_ms(60000);
    check(w.mods_tries == 2, "moderators.txt was not written again a minute after, with no role that toxcore gave");
    for (uint64_t minute = 2; minute <= 60; minute++) {
        at_ms(minute * 60000);
    }
    char hour[KEEPER_LOG_LINE];
    snprintf(hour, sizeof hour, "cannot write moderators.txt: %s; 61 writes in a row failed", strerror(ENOSPC));
    check(w.mods_tries == 61, "%u writes of moderators.txt in an hour that failed, not 61", w.mods_tries);
    check(lines_with("cannot write moderators.txt") == 2 && logged(hour),
          "%zu lines of the writes that failed in an hour, not 2 with the one of the hour",
          lines_with("cannot write moderators.txt"));
    w.mods_write_fails = false;
    at_ms(61 * 60000);
    check(w.mods_tries == 62 && mods_are((const uint8_t[]){0x11}, 1),
          "moderators.txt was not written once it could be");
    check(logged("moderators.txt written again, after 61 write(s) that failed"),
          "no line of the write that went again");
    at_ms(62 * 60000);
    check(w.mods_tries == 62 && lines_with("moderators.txt written again") == 1, "written again with nothing new");
}

/* Rule 54: a start without moderators.txt writes it at once from toxcore's own list of moderators in its save, in
 * its order, with one line: the founder's own key, an entry that gives no key and a key again are left out, and
 * the key of an admin on the list is kept, as a change of role keeps it. The moderators of the save are moderators
 * for the entries before they next join, the key of that admin too once the admin is off the list. */
static void case_a_start_without_moderators_txt_writes_it_from_the_moderators_of_the_save(void)
{
    w.mods_missing = true;
    link_admin(0x14, 0xA1, "admin-a");
    saved_of((const uint8_t[]){0x12, 0xF0, 0x13, 0x14, 0x12}, 5);
    w.saved_left_out = 1;
    start();
    check(w.saved_asks == 1, "the moderators of the save were asked %u times at a start without moderators.txt",
          w.saved_asks);
    check(w.mods_writes == 1 && mods_are((const uint8_t[]){0x12, 0x13, 0x14}, 3),
          "moderators.txt is not the moderators of the save in their order, the key of an admin in it, the "
          "founder's own key and a key again left out");
    check(logged("moderators.txt: seeded 3 from the save, 3 skipped") && lines_with(" seeded ") == 1,
          "not one line of the 3 keys seeded and the 3 entries skipped");
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x13, NOW),
                              entry_of(MOD_BAN, 0x15, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, bans, 3);
    check(keeper_held(&keeper) == 1 && mod_store_banned(&keeper.store, key_of(0x15)),
          "a moderator's ban of a moderator of the save not online was taken, or that of a member was not");
    w.link_count = 0; /* the admin is taken off the list while their key is not online */
    const Mod_Entry ban_of_admin_key = entry_of(MOD_BAN, 0x14, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban_of_admin_key, 1);
    check(keeper_held(&keeper) == 1 && !mod_store_banned(&keeper.store, key_of(0x14)),
          "a moderator's ban of the key of an admin off the list, a moderator of the save not online, was taken");
    start(); /* a restart: moderators.txt is there now */
    check(w.saved_asks == 1 && lines_with(" seeded ") == 1,
          "the moderators of the save were asked again at a start with moderators.txt there");
}

/* Rule 54: a moderators.txt that is there is never filled from the save, one with no key either. */
static void case_a_moderators_txt_that_is_there_is_never_filled_from_the_save(void)
{
    saved_of((const uint8_t[]){0x12}, 1);
    start();
    check(w.saved_asks == 0 && w.mods_tries == 0, "a moderators.txt with no key was filled from the save");
    char text[KEY_HEX_LEN + 2];
    snprintf(text, sizeof text, "%s\n", whole_key(0x13, false));
    mods_text(text);
    start();
    check(w.saved_asks == 0 && w.mods_tries == 0 && !logged(" seeded "),
          "a moderators.txt with a key was filled from the save");
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x12, NOW), entry_of(MOD_BAN, 0x13, NOW)};
    send_entries(m1, MOD_FLAG_CHANGE, bans, 2);
    check(keeper_held(&keeper) == 1 && mod_store_banned(&keeper.store, key_of(0x12)),
          "the ban of a key of the save alone was not taken, or that of the key of moderators.txt was");
}

/* Rule 54: nor is a moderators.txt that cannot be read. */
static void case_a_moderators_txt_that_cannot_be_read_is_never_filled_from_the_save(void)
{
    w.mods_read_result = KEEPER_READ_ERROR;
    saved_of((const uint8_t[]){0x12}, 1);
    start();
    check(w.saved_asks == 0 && w.mods_tries == 0 && !logged(" seeded "),
          "a moderators.txt that cannot be read was filled from the save");
}

/* Rule 54: the keys of a seed that cannot be written are kept in memory, and the write goes again a minute after. */
static void case_a_seed_of_moderators_txt_that_cannot_be_written_is_kept_and_goes_again(void)
{
    w.mods_missing = true;
    w.mods_write_fails = true;
    saved_of((const uint8_t[]){0x12}, 1);
    start();
    check(w.mods_tries == 1 && lines_with("cannot write moderators.txt") == 1 &&
              logged("moderators.txt: seeded 1 from the save, 0 skipped"),
          "%u writes of the seed that failed, and %zu lines of them, not 1 and 1 after the line of the seed",
          w.mods_tries, lines_with("cannot write moderators.txt"));
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    check(keeper_held(&keeper) == 0, "a moderator of the seed that was not written was not kept as one in memory");
    w.mods_write_fails = false;
    at_ms(60000);
    check(w.mods_writes == 1 && mods_are((const uint8_t[]){0x12, 0x11}, 2),
          "moderators.txt was not written a minute after the seed that could not be");
}

/* --- the state at a join (rule 24) --- */

static const Mod_Entry *held_one(void)
{
    static Mod_Entry one;
    one = entry_of(MOD_BAN, 0x29, NOW - 60);
    file_of(&one, 1);
    return &one;
}

static void case_the_state_to_a_peer_that_joins(void)
{
    const Mod_Entry *one = held_one();
    uint8_t digest[MOD_DIGEST_SIZE];
    digest_of(one, 1, digest);
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    randoms(1, (const uint32_t[]){1234});
    keeper_peer_joined(&keeper, u1->id);
    check(w.sent_count == 0, "something went at the join itself");
    check(w.bound_count == 1 && w.bounds[0] == 6001, "the delay is not drawn from 0 to 6000 ms");
    at_ms(6233);
    check(w.sent_count == 0, "the state went before 5 s and the draw");
    at_ms(6234);
    check(sent_to(u1->id) == 1 && is_state(nth_to(u1->id, 0), MOD_STATE_STATE, 1, digest),
          "the state did not go 5 s and the draw after the join");
}

static void case_no_state_to_an_observer(void)
{
    held_one();
    start();
    const World_Peer *o1 = add_peer(0x31, MOD_ROLE_OBSERVER);
    keeper_peer_joined(&keeper, o1->id);
    check(w.bound_count == 0, "a state waits for an observer");
    at_ms(11000);
    check(w.sent_count == 0, "something went to an observer");
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u1->id);
    at_ms(16000);
    check(sent_to(u1->id) == 1, "no state to the member who joined after");
}

static void case_no_state_with_nothing_held(void)
{
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u1->id);
    check(w.bound_count == 0, "a state waits with nothing held");
    at_ms(11000);
    check(w.sent_count == 0, "something went with nothing held");
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x29, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &ban, 1);
    const World_Peer *u2 = add_peer(0x22, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u2->id);
    at_ms(16000);
    uint8_t digest[MOD_DIGEST_SIZE];
    digest_of(&ban, 1, digest);
    check(is_state(nth_to(u2->id, 0), MOD_STATE_STATE, 1, digest), "no state once an entry is held");
}

static void case_no_state_to_a_peer_gone_or_made_observer(void)
{
    held_one();
    start();
    World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    World_Peer *u2 = add_peer(0x22, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u1->id);
    keeper_peer_joined(&keeper, u2->id);
    at_ms(1000);
    u1->here = false;
    at_ms(2000);
    u2->role = MOD_ROLE_OBSERVER;
    keeper_role_changed(&keeper, u2->id, MOD_ROLE_OBSERVER);
    at_ms(5000);
    check(w.sent_count == 0, "a state went to a peer gone or made observer");
    const World_Peer *u3 = add_peer(0x23, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u3->id);
    at_ms(10000);
    check(sent_to(u3->id) == 1 && w.sent_count == 1, "the state of the peer still there did not go");
}

static void case_made_member_counts_as_a_join(void)
{
    const Mod_Entry two[] = {entry_of(MOD_BAN, 0x29, NOW - 60), entry_of(MOD_BAN, 0x41, NOW - 60)};
    file_of(two, 2);
    start();
    World_Peer *o1 = add_peer(0x31, MOD_ROLE_OBSERVER);
    o1->role = MOD_ROLE_USER;
    randoms(1, (const uint32_t[]){3000});
    keeper_role_changed(&keeper, o1->id, MOD_ROLE_USER);
    at_ms(7999);
    check(w.sent_count == 0, "the state went before 5 s and the draw");
    at_ms(8000);
    check(sent_to(o1->id) == 1, "no state to one made member");
    /* On a moderator's device (rule 28); the founder removes a banned key made member (rule 54). */
    w.self_role = MOD_ROLE_MODERATOR;
    World_Peer *b = add_peer(0x41, MOD_ROLE_OBSERVER);
    b->role = MOD_ROLE_USER;
    keeper_role_changed(&keeper, b->id, MOD_ROLE_USER);
    check(sent_to(b->id) == 0, "the ban went to one made member, which is no join");
    at_ms(8000 + 3000);
    check(w.kick_count == 0, "one made member was removed, which is no join");
    at_ms(8000 + 5000);
    check(sent_to(b->id) == 1, "no state to the banned one made member");
}

static void case_the_draw_is_from_0_to_6_s(void)
{
    held_one();
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    randoms(1, (const uint32_t[]){6000});
    keeper_peer_joined(&keeper, u1->id);
    at_ms(10999);
    check(w.sent_count == 0, "the state went before 11 s");
    at_ms(11000);
    check(sent_to(u1->id) == 1, "the state did not go at 11 s");
}

/* --- the asks of a join of our own (rules 21 and 25) --- */

static void some_digest(uint8_t seed, uint8_t out[MOD_DIGEST_SIZE])
{
    memset(out, seed, MOD_DIGEST_SIZE);
}

static void case_a_join_of_our_own_asks_a_state_that_differs(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    send_state(m1, MOD_STATE_STATE, 1, d1);
    uint8_t none[MOD_DIGEST_SIZE];
    digest_of(NULL, 0, none);
    check(sent_to(m1->id) == 1 && is_state(nth_to(m1->id, 0), MOD_STATE_ASK, 0, none),
          "no ask with our count and digest to the manager whose state differs");
    check(logged("asked 11111111 for its entries"), "no line of the ask");
}

static void case_an_equal_state_is_not_asked(void)
{
    const Mod_Entry *one = held_one();
    uint8_t ours[MOD_DIGEST_SIZE];
    digest_of(one, 1, ours);
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    send_state(m1, MOD_STATE_STATE, 1, ours);
    check(sent_to(m1->id) == 0, "a state equal to ours was asked");
    uint8_t d2[MOD_DIGEST_SIZE];
    some_digest(0xD2, d2);
    send_state(m2, MOD_STATE_STATE, 2, d2);
    check(is_state(nth_to(m2->id, 0), MOD_STATE_ASK, 1, ours), "the state that differs was not asked");
}

static void case_the_state_of_a_member_is_dropped(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    send_state(u1, MOD_STATE_STATE, 1, d1);
    check(w.sent_count == 0, "a member's state was asked");
    check(logged("state from 21212121 dropped: role"), "no line of the member's state dropped");
    send_state(m1, MOD_STATE_STATE, 1, d1);
    check(sent_to(m1->id) == 1, "the manager's state was not asked");
}

static void case_one_at_a_time_and_the_next_after_the_last_packet(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    const World_Peer *m3 = add_peer(0x13, MOD_ROLE_MODERATOR);
    const Mod_Entry e = entry_of(MOD_BAN, 0x29, NOW - 60);
    uint8_t d1[MOD_DIGEST_SIZE];
    digest_of(&e, 1, d1);
    send_state(m1, MOD_STATE_STATE, 1, d1);
    send_state(m2, MOD_STATE_STATE, 1, d1);
    check(sent_to(m1->id) == 1, "the first state that differs was not asked");
    check(sent_to(m2->id) == 0, "a second ask went while one waits");
    send_entries(m1, MOD_FLAG_LAST, &e, 1);
    check(keeper_held(&keeper) == 1, "the answer was not taken");
    check(sent_to(m2->id) == 0, "a state equal to what is held now was asked");
    uint8_t d3[MOD_DIGEST_SIZE];
    some_digest(0xD3, d3);
    send_state(m3, MOD_STATE_STATE, 2, d3);
    check(is_state(nth_to(m3->id, 0), MOD_STATE_ASK, 1, d1), "the next state that differs was not asked at once");
}

static void case_the_wait_ends_after_10_s(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    send_state(m1, MOD_STATE_STATE, 1, d1);
    send_state(m2, MOD_STATE_STATE, 1, d1);
    at_ms(9999);
    check(sent_to(m2->id) == 0, "the next one was asked before 10 s");
    at_ms(10000);
    check(sent_to(m1->id) == 1 && sent_to(m2->id) == 1, "the next one was not asked at 10 s");
}

static void case_three_asks_a_join(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m[4];
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    for (int i = 0; i < 4; i++) {
        m[i] = add_peer((uint8_t)(0x11 + i), MOD_ROLE_MODERATOR);
        send_state(m[i], MOD_STATE_STATE, 1, d1);
    }
    at_ms(10000);
    at_ms(20000);
    at_ms(30000);
    at_ms(60000);
    check(sent_to(m[0]->id) == 1 && sent_to(m[1]->id) == 1 && sent_to(m[2]->id) == 1,
          "the first three were not asked one after the other");
    check(sent_to(m[3]->id) == 0, "a fourth ask went for one join");
    keeper_self_joined(&keeper);
    send_state(m[3], MOD_STATE_STATE, 1, d1);
    check(sent_to(m[3]->id) == 1, "a new join of our own does not ask again");
}

static void case_a_later_state_goes_last(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    const World_Peer *m3 = add_peer(0x13, MOD_ROLE_MODERATOR);
    uint8_t d[MOD_DIGEST_SIZE];
    some_digest(0xD1, d);
    send_state(m1, MOD_STATE_STATE, 1, d);
    send_state(m2, MOD_STATE_STATE, 1, d);
    some_digest(0xD3, d);
    send_state(m3, MOD_STATE_STATE, 2, d);
    some_digest(0xD4, d);
    send_state(m2, MOD_STATE_STATE, 3, d);
    send_entries(m1, MOD_FLAG_LAST, NULL, 0);
    check(sent_to(m3->id) == 1 && sent_to(m2->id) == 0, "the later state of a manager did not go last");
    send_entries(m3, MOD_FLAG_LAST, NULL, 0);
    check(sent_to(m2->id) == 1, "the later state was not asked in its turn");
}

static void case_a_manager_gone_is_passed_at_once(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    const World_Peer *m3 = add_peer(0x13, MOD_ROLE_MODERATOR);
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    send_state(m1, MOD_STATE_STATE, 1, d1);
    send_state(m2, MOD_STATE_STATE, 1, d1);
    send_state(m3, MOD_STATE_STATE, 1, d1);
    m2->here = false;
    send_entries(m1, MOD_FLAG_LAST, NULL, 0);
    check(sent_to(m3->id) == 1, "the manager after one gone was not asked at once");
}

/* --- the answers (rule 27) --- */

static void case_answered_in_packets_of_18(void)
{
    static Mod_Entry forty[40];
    for (uint32_t i = 0; i < 40; i++) {
        forty[i] = entry_indexed(MOD_BAN, 40 - i, NOW - i);
    }
    file_of(forty, 40);
    qsort(forty, 40, sizeof forty[0], mod_entry_compare);
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    send_other_ask(u1);
    check(sent_to(u1->id) == 3, "%zu packets, not 3", sent_to(u1->id));
    check(is_entries(nth_to(u1->id, 0), 0, forty, 18), "the first packet is not the first 18 in order");
    check(is_entries(nth_to(u1->id, 1), 0, forty + 18, 18), "the second packet is not the next 18 in order");
    check(is_entries(nth_to(u1->id, 2), MOD_FLAG_LAST, forty + 36, 4), "the last packet is not the last 4 with bit 1");
    check(logged("answered 21212121: 40 entries in 3 packets, 3 sent"), "no line of the answer");
}

static void case_nothing_held_is_one_empty_last_packet(void)
{
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    send_other_ask(u1);
    check(sent_to(u1->id) == 1 && is_entries(nth_to(u1->id, 0), MOD_FLAG_LAST, NULL, 0),
          "the answer of nothing held is not one packet of no entry with bit 1");
}

static void case_the_same_state_is_not_answered(void)
{
    const Mod_Entry *one = held_one();
    uint8_t ours[MOD_DIGEST_SIZE];
    digest_of(one, 1, ours);
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    const World_Peer *u2 = add_peer(0x22, MOD_ROLE_USER);
    send_state(u1, MOD_STATE_ASK, 1, ours);
    check(sent_to(u1->id) == 0, "an ask that holds what we hold was answered");
    send_other_ask(u2);
    check(sent_to(u2->id) == 1 && is_entries(nth_to(u2->id, 0), MOD_FLAG_LAST, one, 1),
          "the other ask was not answered");
}

static void case_one_answer_a_minute_to_a_peer(void)
{
    held_one();
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    send_other_ask(u1);
    at_ms(59999);
    send_other_ask(u1);
    check(sent_to(u1->id) == 1, "a second answer within the minute");
    check(logged("ask of 21212121 not answered"), "no line of the ask not answered");
    at_ms(60000);
    send_other_ask(u1);
    check(sent_to(u1->id) == 2, "no answer once the minute is over");
}

static void case_sixty_answers_a_minute(void)
{
    held_one();
    start();
    const World_Peer *p[61];
    for (int i = 0; i < 61; i++) {
        p[i] = add_peer((uint8_t)(0x50 + i), MOD_ROLE_USER);
    }
    for (int i = 0; i < 61; i++) {
        at_ms((uint64_t)(i / 2) * 1000);
        send_other_ask(p[i]);
    }
    size_t answered = 0;
    for (int i = 0; i < 60; i++) {
        answered += sent_to(p[i]->id);
    }
    check(answered == 60, "%zu of the first 60 asks answered", answered);
    check(sent_to(p[60]->id) == 0, "the 61st ask within the minute was answered");
    at_ms(60000);
    send_other_ask(p[60]);
    check(sent_to(p[60]->id) == 1, "the 61st was not answered once the first answers were a minute old");
}

/* --- a banned peer that joins (rule 28) --- */

static void case_a_banned_member_is_removed_after_3_s(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    const uint32_t id = b->id;
    keeper_peer_joined(&keeper, id);
    check(sent_to(id) == 1 && is_entries(nth_to(id, 0), 0, &ban, 1), "the ban did not go at once with no flag");
    check(w.bound_count == 2 && w.bounds[0] == 1 && w.bounds[1] == 6001,
          "the founder's removal is drawn with a jitter, or the state is not drawn after it");
    at_ms(2999);
    check(w.kick_count == 0, "removed before 3 s");
    at_ms(3000);
    check(sent_to(id) == 2 && is_entries(nth_to(id, 1), 0, &ban, 1), "the ban did not go again before the removal");
    check(w.kick_count == 1 && w.kicks[0] == id, "not removed at 3 s");
    check(logged("removed 41414141 at its join: banned"), "no line of the removal");
    at_ms(5000);
    check(sent_to(id) == 2, "a state went to the peer removed");
}

static void case_a_banned_observer_is_removed_too(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_OBSERVER);
    const uint32_t id = b->id;
    keeper_peer_joined(&keeper, id);
    check(sent_to(id) == 1, "the ban did not go at once to an observer");
    check(w.bound_count == 1, "a state waits for an observer");
    at_ms(3000);
    check(w.kick_count == 1 && sent_to(id) == 2, "the banned observer was not removed at 3 s");
}

/* Rule 54: unlike a device, the founder removes a banned moderator at its join, and toxcore makes them a member
 * first. */
static void case_a_banned_moderator_is_removed_by_the_founder_after_3_s(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_MODERATOR);
    const uint32_t id = b->id;
    keeper_peer_joined(&keeper, id);
    check(sent_to(id) == 1 && is_entries(nth_to(id, 0), 0, &ban, 1),
          "the ban did not go at once to the banned moderator");
    at_ms(2999);
    check(w.kick_count == 0, "removed before 3 s");
    at_ms(3000);
    check(sent_to(id) == 2 && is_entries(nth_to(id, 1), 0, &ban, 1), "the ban did not go again before the removal");
    check(w.kick_count == 1 && w.kicks[0] == id, "the banned moderator was not removed at 3 s");
    check(logged("removed 41414141 at its join: banned"), "no line of the removal");
    check(mods_are(NULL, 0), "the banned moderator removed, a member now, is still kept as a moderator");
}

/* Rule 28: a moderator's device does not remove a banned moderator. */
static void case_a_banned_moderator_is_not_removed_by_a_moderator(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    w.self_role = MOD_ROLE_MODERATOR;
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, b->id);
    check(w.sent_count == 0, "the ban went to a moderator");
    at_ms(3000);
    at_ms(9000);
    check(w.kick_count == 0, "a moderator was removed at a join by a moderator");
    uint8_t digest[MOD_DIGEST_SIZE];
    digest_of(&ban, 1, digest);
    check(is_state(nth_to(b->id, 0), MOD_STATE_STATE, 1, digest), "no state to the banned moderator");
}

/* Rule 54: a banned key that toxcore gives as a member or an observer while it is in the group, as after /unmod
 * or /mute, is removed 3 s after that change, and an observer is kept muted first. */
static void case_a_banned_key_made_member_or_observer_while_here_is_removed_by_the_founder(void)
{
    const Mod_Entry bans[] = {entry_of(MOD_BAN, 0x41, NOW - 10), entry_of(MOD_BAN, 0x42, NOW - 10)};
    file_of(bans, 2);
    start();
    World_Peer *m = add_peer(0x41, MOD_ROLE_MODERATOR); /* not removed while a moderator */
    World_Peer *u = add_peer(0x42, MOD_ROLE_USER);      /* still here: its removal was refused */
    at_ms(1000);
    m->role = MOD_ROLE_USER;
    keeper_role_changed(&keeper, m->id, MOD_ROLE_USER);
    u->role = MOD_ROLE_OBSERVER;
    keeper_role_changed(&keeper, u->id, MOD_ROLE_OBSERVER);
    check(sent_to(m->id) == 1 && is_entries(nth_to(m->id, 0), 0, &bans[0], 1) && sent_to(u->id) == 1 &&
              is_entries(nth_to(u->id, 0), 0, &bans[1], 1),
          "the ban did not go at once to a banned key made a member or an observer");
    at_ms(3999);
    check(w.kick_count == 0, "removed before 3 s after the change");
    at_ms(4000);
    check(w.kick_count == 2 && w.kicks[0] == m->id && w.kicks[1] == u->id, "not removed 3 s after the change");
    check(lines_with("after a change of role: banned") == 2, "no line of each removal after a change of role");
    check(w.kept_muted_count == 1 && memcmp(w.kept_muted[0], key_of(0x42), KEY_SIZE) == 0 &&
              w.kept_muted_events[0] < w.kick_events[1],
          "the observer removed was not kept muted before its removal");
    keeper_hour(&keeper);
    check(logged("removed at a join 0, removed after a change of role 2,"),
          "the hour does not count the removals after a change of role");
}

/* Rule 54 with the reply of rule 55: a moderator that toxcore did not remove after a ban is removed at its next
 * join, as the reply says. */
static void case_a_moderator_toxcore_did_not_remove_after_a_ban_is_removed_at_its_next_join(void)
{
    start();
    const World_Peer *m = add_peer(0x31, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m->id);
    w.kick_fails = true;
    command(MOD_BAN, whole_key(0x31, false));
    check(strstr(g_reply, " is banned; toxcore did not remove them, they are removed when they next join") != NULL,
          "the reply of the ban: \"%s\"", g_reply);
    w.kick_fails = false;
    /* toxcore's join of it again, a moderator still: toxcore did not make them a member. */
    keeper_peer_joined(&keeper, m->id);
    at_ms(3000);
    check(w.kick_count == 1 && w.kicks[0] == m->id, "the banned moderator was not removed at its next join");
}

/* Rule 54 with rule 8, step 3: gc_kick_peer makes a moderator or an observer a member before it sends the removal.
 * When a ban's removal is then not sent, the peer is still in the group as a member: the founder keeps that as
 * toxcore's change of role and removes them 3 s after it, as after any other. */
static void case_a_ban_whose_removal_toxcore_does_not_send_removes_the_member_it_made_3_s_after(void)
{
    start();
    const World_Peer *m = add_peer(0x22, MOD_ROLE_MODERATOR);
    const World_Peer *o = add_peer(0x23, MOD_ROLE_OBSERVER);
    keeper_peer_joined(&keeper, m->id);
    keeper_peer_joined(&keeper, o->id);
    w.kicks_not_sent = 2;
    command(MOD_BAN, whole_key(0x22, false));
    check(reply_is("2222222222222222 is banned; toxcore made them a member but did not remove them: tried again in "
                   "3 s, and when they next join"),
          "the reply of a ban whose removal toxcore did not send: \"%s\"", g_reply);
    command(MOD_BAN, whole_key(0x23, false));
    check(mods_are(NULL, 0) && !keeper_is_moderator(&keeper, key_of(0x22)),
          "the moderator that toxcore made a member is still kept as a moderator");
    check(lines_with("after its ban: toxcore made them a member first, again 3 s after that change") == 2,
          "no line of each removal that toxcore did not send");
    at_ms(2999);
    check(w.kick_count == 0, "removed before 3 s after the change that toxcore made");
    at_ms(3000);
    check(w.kick_count == 2 && w.kicks[0] == m->id && w.kicks[1] == o->id,
          "not removed 3 s after the change that toxcore made");
    check(lines_with("after a change of role: banned") == 2, "no line of each removal after that change");
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const Mod_Entry purge = entry_of(MOD_PURGE, 0x22, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &purge, 1);
    check(mod_store_purge(&keeper.store, key_of(0x22)) != NULL,
          "a moderator's purge of the one that toxcore made a member and then removed was not taken");
}

/* The same at a join: a banned moderator whose removal toxcore does not send, after it made them a member, is
 * kept as a member and removed 3 s after that change. */
static void case_a_banned_moderator_whose_removal_at_its_join_is_not_sent_is_removed_3_s_after_the_change(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, b->id);
    w.kicks_not_sent = 1;
    at_ms(3000);
    check(w.kick_count == 0 && b->role == MOD_ROLE_USER, "the world did not make the moderator a member");
    check(logged("could not remove 41414141 at its join: toxcore made them a member first, again 3 s after that "
                 "change"),
          "no line of the removal that toxcore did not send");
    check(mods_are(NULL, 0), "moderators.txt still holds the banned moderator that toxcore made a member");
    at_ms(5999);
    check(w.kick_count == 0, "removed again before 3 s after the change");
    at_ms(6000);
    check(w.kick_count == 1 && w.kicks[0] == b->id, "not removed 3 s after the change that toxcore made");
    check(logged("removed 41414141 after a change of role: banned"), "no line of the removal after the change");
    keeper_hour(&keeper);
    check(logged("removed at a join 0, removed after a change of role 1,"),
          "the hour does not count the removal after the change");
}

/* A member's removal that toxcore does not send changes no role: it waits for their next join, as one refused. */
static void case_a_members_removal_that_toxcore_does_not_send_waits_for_their_next_join(void)
{
    start();
    const World_Peer *u = add_peer(0x31, MOD_ROLE_USER);
    w.kicks_not_sent = 1;
    command(MOD_BAN, whole_key(0x31, false));
    check(reply_is("3131313131313131 is banned; toxcore did not remove them, they are removed when they next join"),
          "the reply of a member's ban whose removal toxcore did not send: \"%s\"", g_reply);
    check(logged("could not remove 31313131 after its ban") &&
              !logged("could not remove 31313131 after its ban: toxcore made them"),
          "the line of a member's removal not sent is not that of one refused");
    at_ms(10000);
    check(w.kick_count == 0, "a member's removal that toxcore did not send was tried again before their next join");
    keeper_peer_joined(&keeper, u->id);
    at_ms(13000);
    check(w.kick_count == 1 && w.kicks[0] == u->id, "the member was not removed at their next join");
}

static void case_unbanned_before_the_removal(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, b->id);
    check(sent_to(b->id) == 1, "the ban did not go at once");
    at_ms(1000);
    const Mod_Entry unban = entry_of(MOD_UNBAN, 0x41, NOW - 5);
    send_entries(m1, MOD_FLAG_CHANGE, &unban, 1);
    at_ms(3000);
    check(w.kick_count == 0, "removed after the unban");
    check(sent_to(b->id) == 1, "the ban went again after the unban");
}

static void case_gone_before_the_removal(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, b->id);
    check(sent_to(b->id) == 1, "the ban did not go at once");
    at_ms(1000);
    b->here = false;
    at_ms(3000);
    check(w.kick_count == 0 && w.sent_count == 1, "something went to a peer gone");
}

static void case_a_removal_that_toxcore_refuses_is_logged(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    w.kick_fails = true;
    keeper_peer_joined(&keeper, b->id);
    at_ms(3000);
    check(logged("could not remove 41414141 at its join"), "no line of the removal refused");
    check(!logged("removed 41414141"), "a removal refused is logged as made");
}

static void case_no_ban_for_a_key_not_banned(void)
{
    const Mod_Entry unban = entry_of(MOD_UNBAN, 0x41, NOW - 10);
    file_of(&unban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, b->id);
    check(w.sent_count == 0, "something went at once to a key not banned");
    check(w.bound_count == 1 && w.bounds[0] == 6001, "the state is not drawn alone");
    at_ms(5000);
    check(sent_to(b->id) == 1 && w.kick_count == 0, "no state, or a removal, for a key not banned");
}

/* --- the hour --- */

static void case_the_line_of_the_hour(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    const World_Peer *u2 = add_peer(0x22, MOD_ROLE_USER);
    const World_Peer *u3 = add_peer(0x23, MOD_ROLE_USER);
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    const Mod_Entry taken = entry_of(MOD_BAN, 0x29, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &taken, 1);
    keeper_peer_joined(&keeper, u1->id);
    send_other_ask(u2);
    keeper_peer_joined(&keeper, b->id);
    send_entries(u3, MOD_FLAG_CHANGE, &taken, 1);
    at_ms(3000);
    at_ms(11000);
    keeper_hour(&keeper);
    check(logged("moderation, last hour: taken 1, not taken 0, packets dropped 1, states 1, asks 0, answers 1, "
                 "removed at a join 1, removed after a change of role 0, gone past the limit 0, not taken past the "
                 "limit 0; held 2"),
          "the line of the hour does not give its counts");
    keeper_hour(&keeper);
    check(logged("moderation, last hour: taken 0, not taken 0, packets dropped 0, states 0, asks 0, answers 0, "
                 "removed at a join 0, removed after a change of role 0, gone past the limit 0, not taken past the "
                 "limit 0; held 2"),
          "the counts were not new after the line of the hour");
}

static void case_lines_of_what_is_dropped_are_counted(void)
{
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x22, NOW);
    for (int i = 0; i < 21; i++) {
        send_entries(u1, MOD_FLAG_CHANGE, &ban, 1);
    }
    check(lines_with("entries from 21212121 dropped: role") == 20, "%zu lines in the hour, not 20",
          lines_with("entries from 21212121 dropped: role"));
    check(lines_with("(no more of these lines this hour)") == 1, "the 20th line does not say that no more come");
    keeper_hour(&keeper);
    send_entries(u1, MOD_FLAG_CHANGE, &ban, 1);
    check(lines_with("entries from 21212121 dropped: role") == 21, "no line again in the next hour");
}

/* --- places that the cases above leave unheld --- */

static void case_a_line_longer_than_an_entry_is_ignored(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x21, NOW - 100);
    const Mod_Entry longer = entry_of(MOD_BAN, 0x22, NOW - 50);
    char hex[2][KEEPER_LINE_LEN + 1];
    bin_to_hex(ban.raw, MOD_ENTRY_SIZE, hex[0]);
    bin_to_hex(longer.raw, MOD_ENTRY_SIZE, hex[1]);
    static char text[2 * (KEEPER_LINE_LEN + 4)];
    snprintf(text, sizeof text, "%s\n%s00\n", hex[0], hex[1]);
    file_text(text);
    start();
    check(keeper_held(&keeper) == 1, "held %zu, not the one line of an entry's length", keeper_held(&keeper));
    check(!mod_store_banned(&keeper.store, key_of(0x22)), "an entry with two more digits after it is held");
    check(logged("moderation.txt: 1 line(s) ignored, not an entry"), "no line of the longer line ignored");
}

static void case_the_role_kept_from_a_packet(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    World_Peer *m2 = add_peer(0x12, MOD_ROLE_MODERATOR);
    /* No join of m2 was seen: what the keeper keeps of its role comes from its packet (rule 1). */
    const Mod_Entry ban = entry_of(MOD_BAN, 0x29, NOW);
    send_entries(m2, MOD_FLAG_CHANGE, &ban, 1);
    m2->here = false;
    const Mod_Entry of_m2 = entry_of(MOD_BAN, 0x12, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &of_m2, 1);
    check(keeper_held(&keeper) == 1, "held %zu, not the one of the moderator gone", keeper_held(&keeper));
    check(!mod_store_banned(&keeper.store, key_of(0x12)), "a moderator gone, seen by its packet, is banned");
    check(logged("entries from 11111111: none of 1 taken; not taken: moderator"),
          "a moderator gone is not one by the role kept from its packet");
}

static void case_the_role_kept_from_a_change(void)
{
    start();
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u1->id);
    /* Made moderator after its join, then gone: the role kept is the one it was given (rule 1). */
    u1->role = MOD_ROLE_MODERATOR;
    keeper_role_changed(&keeper, u1->id, MOD_ROLE_MODERATOR);
    u1->here = false;
    const Mod_Entry of_u1 = entry_of(MOD_BAN, 0x21, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &of_u1, 1);
    check(keeper_held(&keeper) == 0, "held %zu, not 0", keeper_held(&keeper));
    check(logged("entries from 11111111: none of 1 taken; not taken: moderator"),
          "one made moderator and gone is not one by the role kept from the change");
}

static void case_the_hour_counts_asks_drops_and_what_is_not_taken(void)
{
    start();
    keeper_self_joined(&keeper);
    const World_Peer *m1 = add_peer(0x11, MOD_ROLE_MODERATOR);
    uint8_t d1[MOD_DIGEST_SIZE];
    some_digest(0xD1, d1);
    send_state(m1, MOD_STATE_STATE, 1, d1);
    const Mod_Entry of_founder = entry_of(MOD_BAN, 0xF0, NOW);
    send_entries(m1, MOD_FLAG_CHANGE, &of_founder, 1);
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const size_t len = mod_entries_packet(packet, MOD_FLAG_CHANGE, &of_founder, 1);
    keeper_packet(&keeper, m1->id, packet, len - 1);
    keeper_hour(&keeper);
    check(logged("moderation, last hour: taken 0, not taken 1, packets dropped 1, states 0, asks 1, answers 0, "
                 "removed at a join 0, removed after a change of role 0, gone past the limit 0, not taken past the "
                 "limit 0; held 0"),
          "the line of the hour does not count the ask, the packet dropped and the entry not taken");
}

/* --- a join again while what the join before set still waits (rules 24 and 28) --- */

static void case_a_join_again_moves_the_state_to_its_own_time(void)
{
    held_one();
    start();
    const World_Peer *u1 = add_peer(0x21, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, u1->id);
    at_ms(1000);
    keeper_peer_joined(&keeper, u1->id);
    at_ms(5999);
    check(sent_to(u1->id) == 0, "the state went before 5 s after the join again");
    at_ms(6000);
    check(sent_to(u1->id) == 1, "no state 5 s after the join again");
    at_ms(20000);
    check(sent_to(u1->id) == 1, "%zu states to a peer that joined again while its state waited, not 1",
          sent_to(u1->id));
}

static void case_a_banned_peer_that_joins_again_is_removed_3_s_after_the_first_join(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    const uint32_t id = b->id;
    keeper_peer_joined(&keeper, id);
    at_ms(1000);
    keeper_peer_joined(&keeper, id);
    check(sent_to(id) == 2 && is_entries(nth_to(id, 1), 0, &ban, 1), "the ban did not go at once at the join again");
    at_ms(2999);
    check(w.kick_count == 0, "removed before 3 s");
    /* Not moved by the join again: a peer that joins again and again would never be removed. */
    at_ms(3000);
    check(w.kick_count == 1 && w.kicks[0] == id, "not removed 3 s after the first join");
    check(sent_to(id) == 3 && is_entries(nth_to(id, 2), 0, &ban, 1), "the ban did not go again before the removal");
    at_ms(20000);
    check(w.kick_count == 1 && sent_to(id) == 3, "a removal or a packet more for the join again");
}

/* --- the entries of the commands (rule 55) --- */

static void case_a_ban_by_a_command_is_held_written_and_sent_to_the_group(void)
{
    start();
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    const Mod_Entry ban = entry_of(MOD_BAN, 0x31, NOW);
    check(r.act == KEEPER_ACT_DONE, "the ban was not done");
    check(keeper_held(&keeper) == 1 && w.writes == 1 && w.file_len == KEEPER_LINE_LEN + 1, "the ban was not written");
    char line[KEEPER_LINE_LEN + 1];
    bin_to_hex(ban.raw, MOD_ENTRY_SIZE, line);
    check(w.file && memcmp(w.file, line, KEEPER_LINE_LEN) == 0, "moderation.txt does not hold the ban at now");
    check(r.sent && w.group_count == 1 && group_is(0, &ban), "the ban did not go to the group as a change");
    check(!r.listed && w.kick_count == 0 && w.sent_count == 0, "a removal or a private packet for a key not listed");
    check(logged("the ban of 31313131 by a command: 1 held"), "the ban was not logged");
}

static void case_a_ban_removes_a_member_that_toxcore_lists_after_the_entry_went(void)
{
    start();
    const World_Peer *u = add_peer(0x31, MOD_ROLE_USER);
    const World_Peer *o = add_peer(0x32, MOD_ROLE_OBSERVER);
    const World_Peer *m = add_peer(0x33, MOD_ROLE_MODERATOR);
    const Keeper_Act_Result ru = act(MOD_BAN, 0x31);
    const Keeper_Act_Result ro = act(MOD_BAN, 0x32);
    const Keeper_Act_Result rm = act(MOD_BAN, 0x33);
    check(ru.listed && ru.removed && ro.removed && rm.removed, "a member listed was not removed");
    check(w.kick_count == 3 && w.kicks[0] == u->id && w.kicks[1] == o->id && w.kicks[2] == m->id,
          "not the members banned that were removed");
    check(w.group_count == 3 && w.group[0].event < w.kick_events[0] && w.group[1].event < w.kick_events[1] &&
              w.group[2].event < w.kick_events[2],
          "a member was removed before its ban went to the group");
    check(logged("removed 31313131: banned by a command") && logged("removed 33333333: banned by a command"),
          "the removals were not logged");
}

/* Rule 8, step 3: toxcore made the moderator a member before it removed them, and rule 1 goes by the role kept. */
static void case_a_moderator_banned_by_a_command_is_kept_as_a_member(void)
{
    start();
    const World_Peer *m = add_peer(0x31, MOD_ROLE_MODERATOR);
    const World_Peer *other = add_peer(0x41, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, m->id);
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.removed, "the moderator banned was not removed");
    const Mod_Entry deletion = deletion_of_text(0x31, NOW, 7);
    send_entries(other, MOD_FLAG_CHANGE, &deletion, 1);
    check(keeper_held(&keeper) == 2,
          "a moderator's deletion of a message of the moderator banned and removed was not taken: a member now");
}

static void case_a_ban_of_a_key_banned_here_already_makes_no_entry(void)
{
    start();
    const Keeper_Act_Result first = act(MOD_BAN, 0x31);
    w.unix_s = NOW + 60;
    const Keeper_Act_Result again = act(MOD_BAN, 0x31);
    check(first.act == KEEPER_ACT_DONE, "the first ban was not done");
    check(again.act == KEEPER_ACT_ALREADY && !again.sent, "a ban of a key banned here already was made again");
    check(w.group_count == 1 && w.writes == 1, "a second entry went or was written");
}

static void case_an_unban_is_newer_than_the_ban_and_one_of_a_key_not_banned_makes_no_entry(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x31, NOW + 100);
    file_of(&ban, 1);
    start();
    const Keeper_Act_Result unban = act(MOD_UNBAN, 0x31);
    const Keeper_Act_Result again = act(MOD_UNBAN, 0x31);
    const Keeper_Act_Result never = act(MOD_UNBAN, 0x35);
    const Mod_Entry want = entry_of(MOD_UNBAN, 0x31, NOW + 101);
    check(unban.act == KEEPER_ACT_DONE && group_is(0, &want), "the unban was not done at the ban's at and 1");
    check(!mod_store_banned(&keeper.store, key_of(0x31)), "the key is still banned here");
    check(again.act == KEEPER_ACT_ALREADY && never.act == KEEPER_ACT_ALREADY && w.group_count == 1,
          "an unban of a key not banned made an entry");
    check(logged("the unban of 31313131 by a command"), "the unban was not logged");
}

static void case_a_purge_is_made_each_time_newer_than_the_one_held(void)
{
    start();
    const Keeper_Act_Result first = act(MOD_PURGE, 0x31);
    const Keeper_Act_Result second = act(MOD_PURGE, 0x31);
    const Mod_Entry p1 = entry_of(MOD_PURGE, 0x31, NOW);
    const Mod_Entry p2 = entry_of(MOD_PURGE, 0x31, NOW + 1);
    check(first.act == KEEPER_ACT_DONE && second.act == KEEPER_ACT_DONE, "the purges were not done");
    check(w.group_count == 2 && group_is(0, &p1) && group_is(1, &p2), "the second purge was not newer by 1 s");
    check(keeper_held(&keeper) == 1, "the second purge did not take the first one's place");
    check(w.kick_count == 0, "a purge removed a member");
}

static void case_nothing_while_the_group_is_not_connected(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    w.disconnected = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_NOT_CONNECTED, "not refused as not connected");
    check(keeper_held(&keeper) == 0 && w.writes == 0 && w.group_count == 0 && w.kick_count == 0,
          "an entry or a removal while the group is not connected");
}

static void case_nothing_about_the_founders_own_key(void)
{
    start();
    const Keeper_Act_Result r = act(MOD_BAN, 0xF0);
    check(r.act == KEEPER_ACT_OWN_KEY, "not refused as the founder's own key");
    check(keeper_held(&keeper) == 0 && w.group_count == 0, "an entry about the founder's own key");
}

static void case_nothing_kept_when_moderation_txt_is_not_written_or_not_read(void)
{
    start();
    const Keeper_Act_Result first = act(MOD_BAN, 0x31);
    check(first.act == KEEPER_ACT_DONE, "the first ban was not done");
    w.write_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x32);
    check(r.act == KEEPER_ACT_NOT_KEPT && keeper_held(&keeper) == 1 && w.group_count == 1,
          "a ban that was not written was held or sent");
    check(logged("the ban of 32323232 by a command was not kept: moderation.txt was not written"),
          "the ban not written was not logged");
    w.write_fails = false;
    w.read_result = KEEPER_READ_ERROR;
    start();
    const Keeper_Act_Result unread = act(MOD_BAN, 0x33);
    check(unread.act == KEEPER_ACT_NOT_KEPT && w.group_count == 1 && w.writes == 1,
          "a ban was made while moderation.txt could not be read");
}

static void case_an_entry_that_rule_16_lets_go_itself_is_not_kept(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    for (uint32_t i = 0; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW + 200);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_NOT_KEPT && keeper_held(&keeper) == MOD_LIMIT_REGISTERS && w.writes == 0 &&
              w.group_count == 0,
          "a ban that rule 16 let go itself was kept");
    check(logged("the ban of 31313131 by a command was not kept: 512 bans, unbans and purges held"),
          "the ban let go was not logged");
}

static void case_past_the_limit_a_ban_takes_the_place_of_the_entry_kept_least(void)
{
    static Mod_Entry full[MOD_LIMIT_REGISTERS];
    for (uint32_t i = 0; i < MOD_LIMIT_REGISTERS; i++) {
        full[i] = entry_indexed(MOD_BAN, i, NOW - 1000 + i);
    }
    file_of(full, MOD_LIMIT_REGISTERS);
    start();
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_DONE && keeper_held(&keeper) == MOD_LIMIT_REGISTERS, "the ban did not take a place");
    check(!mod_store_banned(&keeper.store, mod_entry_key(&full[0])), "the entry kept least is still held");
    check(logged("went for it: ban 7E000000"), "the entry that went was not logged by its kind and tag");
    keeper_hour(&keeper);
    check(logged("gone past the limit 1, not taken past the limit 0; held 512"),
          "the hour does not count the entry that went");
}

static void case_an_entry_that_toxcore_does_not_send_to_the_group_stays_held(void)
{
    start();
    w.group_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_DONE && !r.sent && keeper_held(&keeper) == 1 && w.writes == 1,
          "a ban that toxcore did not send was not held");
    check(logged("the ban of 31313131 did not go to the group: it goes with the state at each join"),
          "the ban not sent was not logged");
}

static void case_a_removal_that_toxcore_refuses_after_a_ban_is_logged(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    w.kick_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_DONE && r.listed && !r.removed, "the ban or what toxcore refused is not as it was");
    check(logged("could not remove 31313131 after its ban"), "the removal refused was not logged");
    check(mod_store_banned(&keeper.store, key_of(0x31)), "the ban did not hold");
}

static void case_the_bans_newest_first(void)
{
    start();
    act(MOD_BAN, 0x31);
    w.unix_s = NOW + 5;
    act(MOD_BAN, 0x33);
    act(MOD_BAN, 0x32);
    act(MOD_PURGE, 0x34);
    static Mod_Entry bans[MOD_LIMIT_REGISTERS];
    const size_t n = keeper_bans(&keeper, bans);
    check(n == 3, "%zu bans listed of 3", n);
    check(n == 3 && memcmp(mod_entry_key(&bans[0]), key_of(0x32), KEY_SIZE) == 0 &&
              memcmp(mod_entry_key(&bans[1]), key_of(0x33), KEY_SIZE) == 0 &&
              memcmp(mod_entry_key(&bans[2]), key_of(0x31), KEY_SIZE) == 0,
          "the bans are not the newest first, the smaller key first at the same second");
}

static void case_the_line_of_the_hour_counts_the_entries_of_the_commands(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    act(MOD_BAN, 0x31);
    w.group_fails = true;
    act(MOD_PURGE, 0x32);
    w.group_fails = false;
    act(MOD_BAN, 0xF0);
    keeper_hour(&keeper);
    check(logged("moderation by commands, last hour: entries made 2, not sent to the group 1, commands that made "
                 "none 1, removed after a ban 1"),
          "the line of the hour does not count the entries of the commands");
}

/* --- the commands (rule 55) --- */

static void case_an_unban_by_the_tag_that_bans_shows(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    const Keeper_Command ban = command(MOD_BAN, "3131313131313131");
    check(ban.outcome == KEEPER_COMMAND_ACTED && ban.act.act == KEEPER_ACT_DONE && ban.act.removed,
          "the ban of a member online by a prefix of 16 digits was not done");
    check(strcmp(bans_reply(), "1 key banned here, the newest first:\n3131313131313131 2025-12-22") == 0,
          "/bans does not give the ban by its tag and its day: \"%s\"", g_reply);
    const Keeper_Command unban = command(MOD_UNBAN, "3131313131313131");
    const Mod_Entry want = entry_of(MOD_UNBAN, 0x31, NOW + 1);
    check(unban.outcome == KEEPER_COMMAND_ACTED && unban.act.act == KEEPER_ACT_DONE && group_is(1, &want),
          "the unban by the tag that /bans shows was not done");
    check(reply_is("3131313131313131 is unbanned: they can join again"), "the reply of the unban: \"%s\"", g_reply);
}

/* Rule 55: /purge with a prefix deletes nothing, and gives the whole key to send /purge with. */
static void case_a_purge_by_a_prefix_gives_the_whole_key_and_a_purge_by_it_is_made(void)
{
    start();
    World_Peer *p = add_peer(0x31, MOD_ROLE_USER);
    snprintf(p->nick, sizeof p->nick, "%s", "night owl");
    const Keeper_Command ask = command(MOD_PURGE, "31");
    char want[KEEPER_REPLY_MAX];
    snprintf(want, sizeof want,
             "nothing deleted yet: /purge deletes all messages of 3131313131313131 (night owl) in the group, and "
             "that cannot be undone. To do it, send\n/purge %s",
             whole_key(0x31, false));
    check(ask.outcome == KEEPER_COMMAND_CONFIRM && memcmp(ask.key, key_of(0x31), KEY_SIZE) == 0,
          "a purge by a prefix did not ask for the whole key");
    check(w.group_count == 0 && w.writes == 0 && keeper_held(&keeper) == 0, "a purge by a prefix made an entry");
    check(reply_is(want), "the reply of a purge by a prefix: \"%s\"", g_reply);
    const Keeper_Command purge = command(MOD_PURGE, whole_key(0x31, false));
    const Mod_Entry made = entry_of(MOD_PURGE, 0x31, NOW);
    check(purge.outcome == KEEPER_COMMAND_ACTED && purge.act.act == KEEPER_ACT_DONE && group_is(0, &made),
          "the purge by the whole key was not made");
    check(reply_is("3131313131313131 (night owl): their messages up to now are deleted"),
          "the reply of the purge: \"%s\"", g_reply);
    keeper_hour(&keeper);
    check(logged("entries made 1, not sent to the group 0, commands that made none 1,"),
          "the purge by a prefix was not counted as a command that made none");
}

/* Rule 55: a purge by a prefix is refused as a purge by the whole key would be, before it gives the key. */
static void case_a_purge_by_a_prefix_is_refused_before_it_gives_the_key(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    add_peer(0x32, MOD_ROLE_USER);
    link_admin(0x32, 0xA1, "admin-a");
    const Keeper_Command bot = command(MOD_PURGE, "F0");
    check(bot.outcome == KEEPER_COMMAND_ACTED && bot.act.act == KEEPER_ACT_OWN_KEY &&
              reply_is("F0F0F0F0F0F0F0F0 is the bot itself"),
          "a purge of the bot by a prefix: \"%s\"", g_reply);
    const Keeper_Command admins = command(MOD_PURGE, "32");
    check(admins.outcome == KEEPER_COMMAND_ADMINS_KEY &&
              reply_is("not done: 3232323232323232 is the group key of admin A1A1A1A1A1A1A1A1 (admin-a); take them "
                       "off admins.txt first"),
          "a purge of an admin's key by a prefix: \"%s\"", g_reply);
    w.disconnected = true;
    const Keeper_Command offline = command(MOD_PURGE, "31");
    check(offline.outcome == KEEPER_COMMAND_ACTED && offline.act.act == KEEPER_ACT_NOT_CONNECTED &&
              reply_is("the group is not connected now: try again in a moment"),
          "a purge by a prefix while the group is not connected: \"%s\"", g_reply);
    w.disconnected = false;
    w.read_result = KEEPER_READ_ERROR;
    start();
    const Keeper_Command unread = command(MOD_PURGE, "31");
    check(unread.outcome == KEEPER_COMMAND_ACTED && unread.act.act == KEEPER_ACT_NOT_KEPT &&
              reply_is("not done: the bot could not keep the entry"),
          "a purge by a prefix while moderation.txt could not be read: \"%s\"", g_reply);
    check(w.group_count == 0 && w.writes == 0, "an entry of a purge by a prefix that was refused");
}

/* Rule 55: /ban takes 16 digits or more, or a whole key. */
static void case_a_ban_by_fewer_than_16_digits_is_refused(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    const Keeper_Command fifteen = command(MOD_BAN, "313131313131313");
    check(fifteen.outcome == KEEPER_COMMAND_SHORT && w.group_count == 0 && w.kick_count == 0 && w.writes == 0,
          "a ban by 15 digits was not refused");
    check(reply_is("not done: /ban takes 16 or more hex digits, as /peers and /bans show them, or a whole key"),
          "the reply of a ban by 15 digits: \"%s\"", g_reply);
    const Keeper_Command one = command(MOD_BAN, "3");
    check(one.outcome == KEEPER_COMMAND_SHORT, "a ban by one digit was not refused");
    const Keeper_Command not_hex = command(MOD_BAN, "31g");
    check(not_hex.outcome == KEEPER_COMMAND_INVALID, "a ban by what is not a prefix was not refused as one");
    const Keeper_Command sixteen = command(MOD_BAN, "3131313131313131");
    check(sixteen.outcome == KEEPER_COMMAND_ACTED && sixteen.act.act == KEEPER_ACT_DONE && sixteen.act.removed,
          "a ban by 16 digits was not done");
    const Keeper_Command unban = command(MOD_UNBAN, "31");
    check(unban.outcome == KEEPER_COMMAND_ACTED && unban.act.act == KEEPER_ACT_DONE,
          "an unban by a prefix of 2 digits was not done");
    keeper_hour(&keeper);
    check(logged("entries made 2, not sent to the group 0, commands that made none 3,"),
          "the bans refused were not counted");
}

/* Rule 55: the replies of /ban, /unban and /purge give the nick while toxcore lists the key. */
static void case_the_replies_give_the_nick_while_toxcore_lists_the_key(void)
{
    start();
    World_Peer *p = add_peer(0x31, MOD_ROLE_USER);
    snprintf(p->nick, sizeof p->nick, "%s", "night owl");
    command(MOD_BAN, "3131313131313131");
    check(reply_is("3131313131313131 (night owl) is banned and removed from the group"),
          "the reply of the ban: \"%s\"", g_reply);
    command(MOD_BAN, "3131313131313131");
    check(reply_is("3131313131313131 is already banned"), "the reply of a ban of a key gone: \"%s\"", g_reply);
    World_Peer *again = add_peer(0x31, MOD_ROLE_USER); /* joins again: listed until its removal */
    snprintf(again->nick, sizeof again->nick, "%s", "night owl");
    command(MOD_BAN, "3131313131313131");
    check(reply_is("3131313131313131 (night owl) is already banned"), "the reply of a ban again: \"%s\"", g_reply);
    command(MOD_UNBAN, "31");
    check(reply_is("3131313131313131 (night owl) is unbanned: they can join again"), "the reply of the unban: \"%s\"",
          g_reply);
    add_peer(0x32, MOD_ROLE_USER); /* listed, with no nick */
    command(MOD_PURGE, whole_key(0x32, false));
    check(reply_is("3232323232323232: their messages up to now are deleted"),
          "the reply of a purge of a key with no nick: \"%s\"", g_reply);
}

static void case_a_prefix_of_a_key_online_and_of_a_key_banned_names_none(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x32, NOW - 10);
    file_of(&ban, 1);
    start();
    add_peer(0x31, MOD_ROLE_USER);
    const Keeper_Command c = command(MOD_PURGE, "3");
    check(c.outcome == KEEPER_COMMAND_AMBIGUOUS && c.matches == 2,
          "a prefix of a key online and of a key banned is not ambiguous");
    check(reply_is("3 matches 2 keys; give more digits"), "the reply: \"%s\"", g_reply);
    check(w.group_count == 0 && w.writes == 0, "an entry for a prefix that names none");
    const Keeper_Command online = command(MOD_PURGE, "31");
    const Keeper_Command banned = command(MOD_PURGE, "32");
    check(online.outcome == KEEPER_COMMAND_CONFIRM && memcmp(online.key, key_of(0x31), KEY_SIZE) == 0 &&
              banned.outcome == KEEPER_COMMAND_CONFIRM && memcmp(banned.key, key_of(0x32), KEY_SIZE) == 0,
          "more digits did not name the key online and the key banned");
}

static void case_a_ban_by_the_tag_of_a_key_banned_is_already_banned(void)
{
    start();
    const Keeper_Command first = command(MOD_BAN, whole_key(0x33, false));
    const Keeper_Command again = command(MOD_BAN, "3333333333333333");
    check(first.outcome == KEEPER_COMMAND_ACTED && first.act.act == KEEPER_ACT_DONE,
          "the ban by a whole key was not done");
    check(again.outcome == KEEPER_COMMAND_ACTED && again.act.act == KEEPER_ACT_ALREADY,
          "the ban by the tag of a key banned was made again");
    check(reply_is("3333333333333333 is already banned"), "the reply: \"%s\"", g_reply);
    check(w.group_count == 1 && w.writes == 1 && keeper_held(&keeper) == 1, "a new entry for a key banned already");
}

static void case_a_purge_of_a_key_banned_then_linked_to_an_admin_is_refused(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    command(MOD_BAN, "3131313131313131");
    link_admin(0x31, 0xA1, "admin-a");
    const Keeper_Command purge = command(MOD_PURGE, "31313131");
    check(purge.outcome == KEEPER_COMMAND_ADMINS_KEY && memcmp(purge.key, key_of(0x31), KEY_SIZE) == 0,
          "the purge of a key banned that is an admin's was not refused");
    check(reply_is("not done: 3131313131313131 is the group key of admin A1A1A1A1A1A1A1A1 (admin-a); take them off "
                   "admins.txt first"),
          "the reply: \"%s\"", g_reply);
    const Keeper_Command ban = command(MOD_BAN, "3131313131313131");
    check(ban.outcome == KEEPER_COMMAND_ADMINS_KEY && w.group_count == 1,
          "the ban of a key that is an admin's was made");
    const Keeper_Command unban = command(MOD_UNBAN, "31313131");
    check(unban.outcome == KEEPER_COMMAND_ACTED && unban.act.act == KEEPER_ACT_DONE && w.group_count == 2,
          "the unban of a key that is an admin's was refused");
}

static void case_a_ban_of_an_admins_key_online_is_refused(void)
{
    start();
    add_peer(0x31, MOD_ROLE_MODERATOR);
    link_admin(0x31, 0xA1, "admin-a");
    const Keeper_Command c = command(MOD_BAN, "3131313131313131");
    check(c.outcome == KEEPER_COMMAND_ADMINS_KEY && w.kick_count == 0 && w.group_count == 0 && w.writes == 0,
          "a ban of an admin's key online was not refused");
    check(reply_is("not done: 3131313131313131 is the group key of admin A1A1A1A1A1A1A1A1 (admin-a); take them off "
                   "admins.txt first"),
          "the reply: \"%s\"", g_reply);
    keeper_hour(&keeper);
    check(logged("commands that made none 1"), "the refusal was not counted");
}

static void case_the_replies_of_a_command_that_names_no_key(void)
{
    start();
    const Keeper_Command usage = command(MOD_BAN, "");
    check(usage.outcome == KEEPER_COMMAND_USAGE &&
              reply_is("usage: /ban <16 or more hex digits from /peers or /bans, or a whole key>"),
          "the reply of /ban with no argument: \"%s\"", g_reply);
    command(MOD_PURGE, "");
    check(reply_is("usage: /purge <key prefix from /peers or /bans, or a whole key>"),
          "the reply of /purge with no argument: \"%s\"", g_reply);
    const Keeper_Command invalid = command(MOD_UNBAN, "31g");
    check(invalid.outcome == KEEPER_COMMAND_INVALID &&
              reply_is("not a key prefix: use the hex digits /peers or /bans shows, or a whole key"),
          "the reply of a prefix that is not one: \"%s\"", g_reply);
    char longer[KEY_HEX_LEN + 2];
    snprintf(longer, sizeof longer, "%s0", whole_key(0x31, false));
    check(command(MOD_PURGE, longer).outcome == KEEPER_COMMAND_INVALID, "65 hex digits named a key");
    const Keeper_Command none = command(MOD_PURGE, "ab");
    check(none.outcome == KEEPER_COMMAND_NONE && reply_is("no member online and no key banned here starts with ab"),
          "the reply of a prefix of no key: \"%s\"", g_reply);
    const Keeper_Command small = command(MOD_BAN, whole_key(0xAB, true));
    check(small.outcome == KEEPER_COMMAND_ACTED && reply_is("ABABABABABABABAB is banned"),
          "a whole key in small letters: \"%s\"", g_reply);
    keeper_hour(&keeper);
    check(logged("entries made 1, not sent to the group 0, commands that made none 5,"),
          "the commands that named no key were not counted");
}

static void case_the_replies_of_a_ban(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    command(MOD_BAN, "3131313131313131");
    check(reply_is("3131313131313131 is banned and removed from the group"),
          "the reply of a ban that removed: \"%s\"", g_reply);
    command(MOD_BAN, whole_key(0x35, false));
    check(reply_is("3535353535353535 is banned"), "the reply of a ban of a key not online: \"%s\"", g_reply);
    add_peer(0x36, MOD_ROLE_USER);
    w.kick_fails = true;
    command(MOD_BAN, "3636363636363636");
    check(reply_is("3636363636363636 is banned; toxcore did not remove them, they are removed when they next join"),
          "the reply of a ban that toxcore did not remove: \"%s\"", g_reply);
    w.kick_fails = false;
    w.group_fails = true;
    command(MOD_BAN, whole_key(0x37, false));
    check(reply_is("3737373737373737 is banned; toxcore did not send it to the group now, members get it when they "
                   "next join"),
          "the reply of a ban that toxcore did not send: \"%s\"", g_reply);
}

static void case_the_replies_when_no_entry_is_made(void)
{
    start();
    command(MOD_UNBAN, whole_key(0x35, false));
    check(reply_is("3535353535353535 is not banned"), "the reply of an unban of a key not banned: \"%s\"",
          g_reply);
    command(MOD_BAN, "F0F0F0F0F0F0F0F0");
    check(reply_is("F0F0F0F0F0F0F0F0 is the bot itself"), "the reply of a ban of the bot: \"%s\"", g_reply);
    w.write_fails = true;
    command(MOD_BAN, whole_key(0x35, false));
    check(reply_is("not done: the bot could not keep the entry"), "the reply of a ban not kept: \"%s\"", g_reply);
    w.write_fails = false;
    w.disconnected = true;
    command(MOD_BAN, whole_key(0x35, false));
    check(reply_is("the group is not connected now: try again in a moment"),
          "the reply while the group is not connected: \"%s\"", g_reply);
}

static void case_the_reply_of_bans(void)
{
    start();
    check(strcmp(bans_reply(), "nobody is banned here") == 0, "the reply of /bans with none: \"%s\"", g_reply);
    w.unix_s = NOW - 1;
    command(MOD_BAN, whole_key(0x31, false));
    w.unix_s = NOW + 86400;
    command(MOD_BAN, whole_key(0x33, false));
    command(MOD_BAN, whole_key(0x32, false));
    World_Peer *again = add_peer(0x32, MOD_ROLE_USER); /* joins again: listed until its removal */
    snprintf(again->nick, sizeof again->nick, "%s", "night owl");
    check(strcmp(bans_reply(), "3 keys banned here, the newest first:\n3232323232323232 2025-12-23 night owl\n"
                               "3333333333333333 2025-12-23\n3131313131313131 2025-12-21") == 0,
          "the reply of /bans: \"%s\"", g_reply);
    const Keeper_Command purge = command(MOD_PURGE, "32");
    check(purge.outcome == KEEPER_COMMAND_CONFIRM, "a key online and banned as well named more than one key");
}

static void case_the_reply_of_bans_past_40(void)
{
    static Mod_Entry bans[45];
    for (uint32_t i = 0; i < 45; i++) {
        bans[i] = entry_indexed(MOD_BAN, i, NOW + i);
    }
    file_of(bans, 45);
    start();
    bans_reply();
    check(strncmp(g_reply, "45 keys banned here, the newest first:\n7E00000000000000 2025-12-22\n", 67) == 0,
          "the reply of /bans past 40: \"%s\"", g_reply);
    check(reply_lines() == 42, "%zu lines of /bans past 40, not 42", reply_lines());
    const char *last = strrchr(g_reply, '\n');
    check(last && strcmp(last, "\nand 5 more") == 0, "the last line of /bans past 40: \"%s\"", last ? last : "");
}

/* --- the commands' own cases --- */

static void case_nothing_while_the_founders_own_key_is_not_known(void)
{
    start();
    w.self_key_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_NOT_CONNECTED && keeper_held(&keeper) == 0 && w.group_count == 0,
          "an entry while toxcore did not give the founder's own key");
}

static void case_a_ban_that_toxcore_does_not_send_still_removes_the_member(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    w.group_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.act == KEEPER_ACT_DONE && !r.sent && r.removed && w.kick_count == 1,
          "a ban that toxcore did not send to the group did not remove the member listed");
}

static void case_a_purge_and_an_unban_remove_nobody(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x31, NOW - 10);
    file_of(&ban, 1);
    start();
    add_peer(0x31, MOD_ROLE_USER); /* joins again: listed until its removal */
    const Keeper_Act_Result purge = act(MOD_PURGE, 0x31);
    const Keeper_Act_Result unban = act(MOD_UNBAN, 0x31);
    check(purge.act == KEEPER_ACT_DONE && unban.act == KEEPER_ACT_DONE && w.kick_count == 0 && !purge.listed &&
              !unban.listed,
          "a purge or an unban removed the member listed");
}

static void case_a_prefix_names_no_key_that_is_only_unbanned_or_purged_here(void)
{
    const Mod_Entry held[] = {entry_of(MOD_UNBAN, 0x31, NOW - 5), entry_of(MOD_PURGE, 0x32, NOW - 5)};
    file_of(held, 2);
    start();
    const Keeper_Command unbanned = command(MOD_PURGE, "31");
    const Keeper_Command purged = command(MOD_BAN, "3232323232323232");
    check(unbanned.outcome == KEEPER_COMMAND_NONE && purged.outcome == KEEPER_COMMAND_NONE && w.group_count == 0,
          "a prefix named a key that is not banned here");
}

static void case_the_hour_counts_a_prefix_of_more_than_one_key(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    add_peer(0x32, MOD_ROLE_USER);
    check(command(MOD_PURGE, "3").outcome == KEEPER_COMMAND_AMBIGUOUS, "a prefix of two members is not ambiguous");
    keeper_hour(&keeper);
    check(logged("entries made 0, not sent to the group 0, commands that made none 1,"),
          "a prefix of more than one key was not counted");
}

static void case_the_days_of_bans_by_the_civil_calendar_and_a_nick_left_empty(void)
{
    const Mod_Entry bans[] = {
        entry_of(MOD_BAN, 0x31, UINT64_C(1767225600)),  /* 2026-01-01 00:00:00 */
        entry_of(MOD_BAN, 0x32, UINT64_C(1835438400)),  /* 2028-02-29 12:00:00 */
        entry_of(MOD_BAN, 0x33, UINT64_C(4107542399)),  /* 2100-02-28 23:59:59 */
        entry_of(MOD_BAN, 0x34, UINT64_C(4107542400)),  /* 2100-03-01 00:00:00 */
        entry_of(MOD_BAN, 0x35, UINT64_C(13574563200)), /* 2400-02-29 00:00:00 */
    };
    file_of(bans, 5);
    start();
    add_peer(0x31, MOD_ROLE_USER); /* listed, with no nick */
    check(strcmp(bans_reply(), "5 keys banned here, the newest first:\n3535353535353535 2400-02-29\n"
                               "3434343434343434 2100-03-01\n3333333333333333 2100-02-28\n"
                               "3232323232323232 2028-02-29\n3131313131313131 2026-01-01 -") == 0,
          "the days of /bans: \"%s\"", g_reply);
}

/* --- the mute of an observer removed --- */

/* Whether the n-th key kept muted is the key of seed, kept before the n-th removal. */
static bool kept_muted_before_removal(size_t n, uint8_t seed)
{
    uint8_t key[KEY_SIZE];
    memset(key, seed, KEY_SIZE);
    return w.kept_muted_count > n && memcmp(w.kept_muted[n], key, KEY_SIZE) == 0 &&
           (w.kick_count <= n || w.kept_muted_events[n] < w.kick_events[n]);
}

static void case_a_ban_of_an_observer_keeps_their_mute_before_the_removal(void)
{
    start();
    add_peer(0x31, MOD_ROLE_OBSERVER);
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.removed && w.kept_muted_count == 1 && kept_muted_before_removal(0, 0x31),
          "an observer banned and removed was not kept muted before the removal");
}

static void case_a_ban_of_an_observer_toxcore_does_not_remove_keeps_their_mute_too(void)
{
    start();
    add_peer(0x31, MOD_ROLE_OBSERVER);
    w.kick_fails = true;
    const Keeper_Act_Result r = act(MOD_BAN, 0x31);
    check(r.listed && !r.removed && w.kept_muted_count == 1 && kept_muted_before_removal(0, 0x31),
          "an observer banned that toxcore did not remove was not kept muted");
}

static void case_a_ban_of_a_member_or_a_moderator_and_a_purge_keep_no_mute(void)
{
    start();
    add_peer(0x31, MOD_ROLE_USER);
    add_peer(0x32, MOD_ROLE_MODERATOR);
    add_peer(0x33, MOD_ROLE_OBSERVER);
    act(MOD_BAN, 0x31);
    act(MOD_BAN, 0x32);
    act(MOD_PURGE, 0x33);
    check(w.kick_count == 2 && w.kept_muted_count == 0,
          "a member or a moderator banned, or an observer purged, was kept muted");
}

static void case_the_removal_of_a_banned_observer_at_its_join_keeps_their_mute(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_OBSERVER);
    keeper_peer_joined(&keeper, b->id);
    at_ms(3000);
    check(w.kick_count == 1 && w.kept_muted_count == 1 && kept_muted_before_removal(0, 0x41),
          "an observer banned and removed at its join was not kept muted before the removal");
}

static void case_the_removal_of_a_banned_member_at_its_join_keeps_no_mute(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_USER);
    keeper_peer_joined(&keeper, b->id);
    at_ms(3000);
    check(w.kick_count == 1 && w.kept_muted_count == 0, "a member banned and removed at its join was kept muted");
}

typedef struct {
    const char *name;
    void (*run)(void);
} Case;

static const Case CASES[] = {
    {"first-entry-writes-the-file", case_first_entry_writes_the_file},
    {"every-line-that-reads", case_every_line_that_reads},
    {"the-newer-and-the-limits-at-the-load", case_the_newer_and_the_limits_at_the_load},
    {"unreadable-takes-and-writes-nothing", case_unreadable_takes_and_writes_nothing},
    {"written-whole-in-order", case_written_whole_in_order},
    {"not-written-not-taken", case_not_written_not_taken},
    {"a-restart-reads-what-was-written", case_a_restart_reads_what_was_written},
    {"taken-whatever-its-flags", case_taken_whatever_its_flags},
    {"dropped-from-a-member", case_dropped_from_a_member},
    {"passed-over-with-the-check-that-failed", case_passed_over_with_the_check_that_failed},
    {"dropped-with-the-reasons-of-rule-14", case_dropped_with_the_reasons_of_rule_14},
    {"the-entries-that-go-past-the-limit-for-those-taken-are-logged-and-counted",
     case_the_entries_that_go_past_the_limit_for_those_taken_are_logged_and_counted},
    {"the-entries-that-rule-16-lets-go-as-they-came-are-logged-and-counted",
     case_the_entries_that_rule_16_lets_go_as_they_came_are_logged_and_counted},
    {"the-lines-of-the-entries-that-go-past-the-limit-are-one-then-one-an-hour",
     case_the_lines_of_the_entries_that_go_past_the_limit_are_one_then_one_an_hour},
    {"the-lines-of-the-entries-that-rule-16-lets-go-as-they-came-are-one-then-one-an-hour",
     case_the_lines_of_the_entries_that_rule_16_lets_go_as_they_came_are_one_then_one_an_hour},
    {"the-two-lines-of-rule-16-are-each-the-first-of-their-kind-within-an-hour",
     case_the_two_lines_of_rule_16_are_each_the_first_of_their_kind_within_an_hour},
    {"the-role-kept-for-a-moderator-gone", case_the_role_kept_for_a_moderator_gone},
    {"packets-that-do-not-read", case_packets_that_do_not_read},
    {"a-moderator-seen-before-a-restart-is-one-after-it", case_a_moderator_seen_before_a_restart_is_one_after_it},
    {"the-key-of-an-admin-is-a-moderator-whatever-toxcore-gives",
     case_the_key_of_an_admin_is_a_moderator_whatever_toxcore_gives},
    {"moderators-txt-follows-the-roles-that-toxcore-gives", case_moderators_txt_follows_the_roles_that_toxcore_gives},
    {"an-unreadable-moderators-txt-is-never-written-and-a-key-not-online-is-a-moderator",
     case_an_unreadable_moderators_txt_is_never_written_and_a_key_not_online_is_a_moderator},
    {"a-moderator-past-the-roles-kept-in-memory-is-still-one",
     case_a_moderator_past_the_roles_kept_in_memory_is_still_one},
    {"lines-of-moderators-txt-that-are-not-keys-are-ignored",
     case_lines_of_moderators_txt_that_are_not_keys_are_ignored},
    {"a-write-of-moderators-txt-that-fails-keeps-the-moderator-and-goes-again",
     case_a_write_of_moderators_txt_that_fails_keeps_the_moderator_and_goes_again},
    {"a-write-of-moderators-txt-that-fails-goes-again-once-a-minute-and-is-logged-once-an-hour",
     case_a_write_of_moderators_txt_that_fails_goes_again_once_a_minute_and_is_logged_once_an_hour},
    {"a-start-without-moderators-txt-writes-it-from-the-moderators-of-the-save",
     case_a_start_without_moderators_txt_writes_it_from_the_moderators_of_the_save},
    {"a-moderators-txt-that-is-there-is-never-filled-from-the-save",
     case_a_moderators_txt_that_is_there_is_never_filled_from_the_save},
    {"a-moderators-txt-that-cannot-be-read-is-never-filled-from-the-save",
     case_a_moderators_txt_that_cannot_be_read_is_never_filled_from_the_save},
    {"a-seed-of-moderators-txt-that-cannot-be-written-is-kept-and-goes-again",
     case_a_seed_of_moderators_txt_that_cannot_be_written_is_kept_and_goes_again},
    {"the-state-to-a-peer-that-joins", case_the_state_to_a_peer_that_joins},
    {"no-state-to-an-observer", case_no_state_to_an_observer},
    {"no-state-with-nothing-held", case_no_state_with_nothing_held},
    {"no-state-to-a-peer-gone-or-made-observer", case_no_state_to_a_peer_gone_or_made_observer},
    {"made-member-counts-as-a-join", case_made_member_counts_as_a_join},
    {"the-draw-is-from-0-to-6-s", case_the_draw_is_from_0_to_6_s},
    {"a-join-of-our-own-asks-a-state-that-differs", case_a_join_of_our_own_asks_a_state_that_differs},
    {"an-equal-state-is-not-asked", case_an_equal_state_is_not_asked},
    {"the-state-of-a-member-is-dropped", case_the_state_of_a_member_is_dropped},
    {"one-at-a-time-and-the-next-after-the-last-packet", case_one_at_a_time_and_the_next_after_the_last_packet},
    {"the-wait-ends-after-10-s", case_the_wait_ends_after_10_s},
    {"three-asks-a-join", case_three_asks_a_join},
    {"a-later-state-goes-last", case_a_later_state_goes_last},
    {"a-manager-gone-is-passed-at-once", case_a_manager_gone_is_passed_at_once},
    {"answered-in-packets-of-18", case_answered_in_packets_of_18},
    {"nothing-held-is-one-empty-last-packet", case_nothing_held_is_one_empty_last_packet},
    {"the-same-state-is-not-answered", case_the_same_state_is_not_answered},
    {"one-answer-a-minute-to-a-peer", case_one_answer_a_minute_to_a_peer},
    {"sixty-answers-a-minute", case_sixty_answers_a_minute},
    {"a-banned-member-is-removed-after-3-s", case_a_banned_member_is_removed_after_3_s},
    {"a-banned-observer-is-removed-too", case_a_banned_observer_is_removed_too},
    {"a-banned-moderator-is-removed-by-the-founder-after-3-s",
     case_a_banned_moderator_is_removed_by_the_founder_after_3_s},
    {"a-banned-moderator-is-not-removed-by-a-moderator", case_a_banned_moderator_is_not_removed_by_a_moderator},
    {"a-banned-key-made-member-or-observer-while-here-is-removed-by-the-founder",
     case_a_banned_key_made_member_or_observer_while_here_is_removed_by_the_founder},
    {"a-moderator-toxcore-did-not-remove-after-a-ban-is-removed-at-its-next-join",
     case_a_moderator_toxcore_did_not_remove_after_a_ban_is_removed_at_its_next_join},
    {"a-ban-whose-removal-toxcore-does-not-send-removes-the-member-it-made-3-s-after",
     case_a_ban_whose_removal_toxcore_does_not_send_removes_the_member_it_made_3_s_after},
    {"a-banned-moderator-whose-removal-at-its-join-is-not-sent-is-removed-3-s-after-the-change",
     case_a_banned_moderator_whose_removal_at_its_join_is_not_sent_is_removed_3_s_after_the_change},
    {"a-members-removal-that-toxcore-does-not-send-waits-for-their-next-join",
     case_a_members_removal_that_toxcore_does_not_send_waits_for_their_next_join},
    {"unbanned-before-the-removal", case_unbanned_before_the_removal},
    {"gone-before-the-removal", case_gone_before_the_removal},
    {"a-removal-that-toxcore-refuses-is-logged", case_a_removal_that_toxcore_refuses_is_logged},
    {"no-ban-for-a-key-not-banned", case_no_ban_for_a_key_not_banned},
    {"the-line-of-the-hour", case_the_line_of_the_hour},
    {"lines-of-what-is-dropped-are-counted", case_lines_of_what_is_dropped_are_counted},
    {"a-line-longer-than-an-entry-is-ignored", case_a_line_longer_than_an_entry_is_ignored},
    {"the-role-kept-from-a-packet", case_the_role_kept_from_a_packet},
    {"the-role-kept-from-a-change", case_the_role_kept_from_a_change},
    {"the-hour-counts-asks-drops-and-what-is-not-taken", case_the_hour_counts_asks_drops_and_what_is_not_taken},
    {"a-join-again-moves-the-state-to-its-own-time", case_a_join_again_moves_the_state_to_its_own_time},
    {"a-banned-peer-that-joins-again-is-removed-3-s-after-the-first-join",
     case_a_banned_peer_that_joins_again_is_removed_3_s_after_the_first_join},
    {"a-ban-by-a-command-is-held-written-and-sent-to-the-group",
     case_a_ban_by_a_command_is_held_written_and_sent_to_the_group},
    {"a-ban-removes-a-member-that-toxcore-lists-after-the-entry-went",
     case_a_ban_removes_a_member_that_toxcore_lists_after_the_entry_went},
    {"a-ban-of-a-key-banned-here-already-makes-no-entry", case_a_ban_of_a_key_banned_here_already_makes_no_entry},
    {"a-moderator-banned-by-a-command-is-kept-as-a-member", case_a_moderator_banned_by_a_command_is_kept_as_a_member},
    {"an-unban-is-newer-than-the-ban-and-one-of-a-key-not-banned-makes-no-entry",
     case_an_unban_is_newer_than_the_ban_and_one_of_a_key_not_banned_makes_no_entry},
    {"a-purge-is-made-each-time-newer-than-the-one-held", case_a_purge_is_made_each_time_newer_than_the_one_held},
    {"nothing-while-the-group-is-not-connected", case_nothing_while_the_group_is_not_connected},
    {"nothing-about-the-founders-own-key", case_nothing_about_the_founders_own_key},
    {"nothing-kept-when-moderation-txt-is-not-written-or-not-read",
     case_nothing_kept_when_moderation_txt_is_not_written_or_not_read},
    {"an-entry-that-rule-16-lets-go-itself-is-not-kept", case_an_entry_that_rule_16_lets_go_itself_is_not_kept},
    {"past-the-limit-a-ban-takes-the-place-of-the-entry-kept-least",
     case_past_the_limit_a_ban_takes_the_place_of_the_entry_kept_least},
    {"an-entry-that-toxcore-does-not-send-to-the-group-stays-held",
     case_an_entry_that_toxcore_does_not_send_to_the_group_stays_held},
    {"a-removal-that-toxcore-refuses-after-a-ban-is-logged",
     case_a_removal_that_toxcore_refuses_after_a_ban_is_logged},
    {"the-bans-newest-first", case_the_bans_newest_first},
    {"the-line-of-the-hour-counts-the-entries-of-the-commands",
     case_the_line_of_the_hour_counts_the_entries_of_the_commands},
    {"an-unban-by-the-tag-that-bans-shows", case_an_unban_by_the_tag_that_bans_shows},
    {"a-purge-by-a-prefix-gives-the-whole-key-and-a-purge-by-it-is-made",
     case_a_purge_by_a_prefix_gives_the_whole_key_and_a_purge_by_it_is_made},
    {"a-purge-by-a-prefix-is-refused-before-it-gives-the-key",
     case_a_purge_by_a_prefix_is_refused_before_it_gives_the_key},
    {"a-ban-by-fewer-than-16-digits-is-refused", case_a_ban_by_fewer_than_16_digits_is_refused},
    {"the-replies-give-the-nick-while-toxcore-lists-the-key",
     case_the_replies_give_the_nick_while_toxcore_lists_the_key},
    {"a-prefix-of-a-key-online-and-of-a-key-banned-names-none",
     case_a_prefix_of_a_key_online_and_of_a_key_banned_names_none},
    {"a-ban-by-the-tag-of-a-key-banned-is-already-banned", case_a_ban_by_the_tag_of_a_key_banned_is_already_banned},
    {"a-purge-of-a-key-banned-then-linked-to-an-admin-is-refused",
     case_a_purge_of_a_key_banned_then_linked_to_an_admin_is_refused},
    {"a-ban-of-an-admins-key-online-is-refused", case_a_ban_of_an_admins_key_online_is_refused},
    {"the-replies-of-a-command-that-names-no-key", case_the_replies_of_a_command_that_names_no_key},
    {"the-replies-of-a-ban", case_the_replies_of_a_ban},
    {"the-replies-when-no-entry-is-made", case_the_replies_when_no_entry_is_made},
    {"the-reply-of-bans", case_the_reply_of_bans},
    {"the-reply-of-bans-past-40", case_the_reply_of_bans_past_40},
    {"nothing-while-the-founders-own-key-is-not-known", case_nothing_while_the_founders_own_key_is_not_known},
    {"a-ban-that-toxcore-does-not-send-still-removes-the-member",
     case_a_ban_that_toxcore_does_not_send_still_removes_the_member},
    {"a-purge-and-an-unban-remove-nobody", case_a_purge_and_an_unban_remove_nobody},
    {"a-prefix-names-no-key-that-is-only-unbanned-or-purged-here",
     case_a_prefix_names_no_key_that_is_only_unbanned_or_purged_here},
    {"the-hour-counts-a-prefix-of-more-than-one-key", case_the_hour_counts_a_prefix_of_more_than_one_key},
    {"the-days-of-bans-by-the-civil-calendar-and-a-nick-left-empty",
     case_the_days_of_bans_by_the_civil_calendar_and_a_nick_left_empty},
    {"a-ban-of-an-observer-keeps-their-mute-before-the-removal",
     case_a_ban_of_an_observer_keeps_their_mute_before_the_removal},
    {"a-ban-of-an-observer-toxcore-does-not-remove-keeps-their-mute-too",
     case_a_ban_of_an_observer_toxcore_does_not_remove_keeps_their_mute_too},
    {"a-ban-of-a-member-or-a-moderator-and-a-purge-keep-no-mute",
     case_a_ban_of_a_member_or_a_moderator_and_a_purge_keep_no_mute},
    {"the-removal-of-a-banned-observer-at-its-join-keeps-their-mute",
     case_the_removal_of_a_banned_observer_at_its_join_keeps_their_mute},
    {"the-removal-of-a-banned-member-at-its-join-keeps-no-mute",
     case_the_removal_of_a_banned_member_at_its_join_keeps_no_mute},
};

int main(void)
{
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
    printf("community-keeper-test: %zu cases, %zu failed\n", total, failed);
    return failed > 0 ? 1 : 0;
}
