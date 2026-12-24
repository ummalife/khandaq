/*
 * The founder keeping the entries (community_keeper.h, docs/GROUP-MODERATION.md section 10.3), and making
 * those of its admins' commands (rule 55): every case runs the keeper on a world of its own, which plays
 * toxcore, the two clocks and the data dir. No Tox instance and no network.
 *
 * Prints each case that fails, with its first check that fails and what the keeper logged, then
 * "N cases, F failed"; exits 1 when any fails.
 */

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
#define WORLD_KICKS   16
#define WORLD_RANDOMS 128
#define WORLD_LINES   128

/* ---------------------------------------------------------------------------------------------- */
/* the world                                                                                       */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    uint32_t id;
    uint8_t key[KEY_SIZE];
    int role;
    bool here;
} World_Peer;

typedef struct {
    uint32_t peer_id;
    size_t len;
    uint8_t data[MOD_ENTRIES_PACKET_MAX];
    unsigned event; /* when it went, of every packet to the group and every removal */
} World_Sent;

typedef struct {
    uint8_t self_key[KEY_SIZE];
    int self_role;
    World_Peer peers[WORLD_PEERS];
    size_t peer_count;
    World_Sent sent[WORLD_SENT];
    size_t sent_count;
    World_Sent group[WORLD_GROUP]; /* to the whole group */
    size_t group_count;
    bool group_fails;
    bool disconnected;
    unsigned events;
    uint32_t kicks[WORLD_KICKS];
    unsigned kick_events[WORLD_KICKS];
    size_t kick_count;
    bool kick_fails;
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
    for (size_t i = 0; i < w.peer_count; i++) {
        if (w.peers[i].here && memcmp(w.peers[i].key, key, KEY_SIZE) == 0) {
            *peer_id = w.peers[i].id;
            *role = w.peers[i].role;
            return true;
        }
    }
    return false;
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

static bool world_kick(void *ctx, uint32_t peer_id)
{
    (void)ctx;
    World_Peer *p = world_by_id(peer_id);
    if (!p || w.kick_fails || w.kick_count == WORLD_KICKS) {
        return false;
    }
    p->here = false;
    w.kick_events[w.kick_count] = ++w.events;
    w.kicks[w.kick_count++] = peer_id;
    return true;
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

static int world_read(void *ctx, const char *file, uint8_t **data, size_t *len)
{
    (void)ctx;
    *data = NULL;
    *len = 0;
    if (strcmp(file, KEEPER_FILE) != 0) {
        return KEEPER_READ_MISSING;
    }
    if (w.read_result != KEEPER_READ_OK) {
        return w.read_result;
    }
    if (!w.file) {
        return KEEPER_READ_MISSING;
    }
    uint8_t *copy = malloc(w.file_len + 1);
    if (!copy) {
        return KEEPER_READ_ERROR;
    }
    memcpy(copy, w.file, w.file_len + 1);
    *data = copy;
    *len = w.file_len;
    return KEEPER_READ_OK;
}

static bool world_write(void *ctx, const char *file, const uint8_t *data, size_t len)
{
    (void)ctx;
    if (w.write_fails || strcmp(file, KEEPER_FILE) != 0) {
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
        snprintf(w.lines[w.line_count++], KEEPER_LOG_LINE, "%s", line);
    }
}

static const Keeper_Ops world_ops = {
    .ctx = NULL,
    .self_role = world_self_role,
    .self_key = world_self_key,
    .peer = world_peer,
    .find = world_find,
    .send_private = world_send_private,
    .send_group = world_send_group,
    .connected = world_connected,
    .kick = world_kick,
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
    memset(&w, 0, sizeof w);
    memset(w.self_key, 0xF0, KEY_SIZE);
    w.self_role = MOD_ROLE_FOUNDER;
    w.unix_s = NOW;
    w.mono = START_MS;
    w.read_result = KEEPER_READ_OK;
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

static void case_a_banned_moderator_is_not_removed(void)
{
    const Mod_Entry ban = entry_of(MOD_BAN, 0x41, NOW - 10);
    file_of(&ban, 1);
    start();
    const World_Peer *b = add_peer(0x41, MOD_ROLE_MODERATOR);
    keeper_peer_joined(&keeper, b->id);
    check(w.sent_count == 0, "the ban went to a moderator");
    at_ms(3000);
    check(w.kick_count == 0, "a moderator was removed at a join");
    at_ms(5000);
    uint8_t digest[MOD_DIGEST_SIZE];
    digest_of(&ban, 1, digest);
    check(is_state(nth_to(b->id, 0), MOD_STATE_STATE, 1, digest), "no state to the banned moderator");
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
                 "removed at a join 1; held 2"),
          "the line of the hour does not give its counts");
    keeper_hour(&keeper);
    check(logged("moderation, last hour: taken 0, not taken 0, packets dropped 0, states 0, asks 0, answers 0, "
                 "removed at a join 0; held 2"),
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
                 "removed at a join 0; held 0"),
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
    check(logged("went for it: 7E000000"), "the entry that went was not logged");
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
    {"the-role-kept-for-a-moderator-gone", case_the_role_kept_for_a_moderator_gone},
    {"packets-that-do-not-read", case_packets_that_do_not_read},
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
    {"a-banned-moderator-is-not-removed", case_a_banned_moderator_is_not_removed},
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
