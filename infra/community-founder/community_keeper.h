/*
 * The founder keeps the entries (docs/GROUP-MODERATION.md section 10.3, rule 54). It holds them in
 * moderation.txt, written whole and then renamed into place, and reads the packets 02 6F and 02 70 of
 * its group as a manager's device does (sections 3 to 5):
 *   - it takes the entries of a manager by rule 14, and the entries it holds are only those written;
 *   - it sends its state to a peer that joins (rule 24);
 *   - at a join of its own it asks the managers whose states differ (rule 25);
 *   - it answers asks (rule 27);
 *   - it removes a banned peer that joins (rule 28).
 *
 * The rules are those of community_moderation.h; this is when they run and what they act on. All it
 * asks of toxcore, of the clocks and of the data dir goes through Keeper_Ops, so community_keeper_test.c
 * runs it with no Tox instance and no network, on a world of its own. Single-threaded: the founder
 * calls it from toxcore's callbacks and from its main loop, one at a time. A removal is made only from
 * keeper_tick, in the main loop, never inside toxcore.
 *
 * The log holds counts, reasons and 8-hex key tags only. What is passed over or dropped is logged at
 * most KEEPER_LOG_PER_HOUR times an hour; entries taken and members removed are always logged.
 */

#ifndef KHANDAQ_COMMUNITY_KEEPER_H
#define KHANDAQ_COMMUNITY_KEEPER_H

#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "community_common.h"
#include "community_moderation.h"

#define KEEPER_FILE         "moderation.txt"
#define KEEPER_FILE_MAX     (1024u * 1024u)
#define KEEPER_LINE_LEN     (2 * MOD_ENTRY_SIZE)
#define KEEPER_DUE          2048
#define KEEPER_ROLES        1024
#define KEEPER_LOG_PER_HOUR 20
#define KEEPER_LOG_LINE     512

enum { KEEPER_READ_OK, KEEPER_READ_MISSING, KEEPER_READ_ERROR };

/* What the keeper asks of toxcore (about the founder's group), of the clocks and of the data dir. Roles
 * are toxcore's numbers, as in community_moderation.h. */
typedef struct {
    void *ctx;
    int (*self_role)(void *ctx);
    bool (*self_key)(void *ctx, uint8_t key[KEY_SIZE]);
    /* A peer that toxcore lists now: its key and its role. */
    bool (*peer)(void *ctx, uint32_t peer_id, uint8_t key[KEY_SIZE], int *role);
    /* The peer that toxcore lists now with this key, and its role. */
    bool (*find)(void *ctx, const uint8_t key[KEY_SIZE], uint32_t *peer_id, int *role);
    /* Lossless, to one peer (rule 22). */
    bool (*send_private)(void *ctx, uint32_t peer_id, const uint8_t *data, size_t len);
    bool (*kick)(void *ctx, uint32_t peer_id);
    /* Unix seconds, and a monotonic clock in ms. */
    uint64_t (*unix_now)(void *ctx);
    uint64_t (*mono_ms)(void *ctx);
    /* Uniform, from 0 to bound - 1. */
    uint32_t (*random)(void *ctx, uint32_t bound);
    /* A file of the data dir, whole: KEEPER_READ_*; *data is malloc'd. */
    int (*read)(void *ctx, const char *file, uint8_t **data, size_t *len);
    /* A file of the data dir, written whole and then renamed into place. */
    bool (*write)(void *ctx, const char *file, const uint8_t *data, size_t len);
    void (*log)(void *ctx, const char *line);
} Keeper_Ops;

typedef enum {
    KEEPER_DUE_STATE,   /* rule 24 */
    KEEPER_DUE_REMOVAL, /* rule 28 */
} Keeper_Due_Kind;

typedef struct {
    Keeper_Due_Kind kind;
    uint8_t key[KEY_SIZE];
    uint64_t at_ms;
} Keeper_Due;

/* Rule 1: the role of a key that toxcore does not list now is the one kept for it. The founder keeps the
 * roles it saw, in memory, the oldest going first past KEEPER_ROLES. */
typedef struct {
    uint8_t key[KEY_SIZE];
    int role;
} Keeper_Role;

typedef struct {
    unsigned taken;
    unsigned not_taken; /* dropped or passed over */
    unsigned packets_dropped;
    unsigned states;
    unsigned asks;
    unsigned answers;
    unsigned removed;
} Keeper_Counts;

/* About 400 KB: keep it off the stack. */
typedef struct {
    const Keeper_Ops *ops;
    bool readable; /* false: moderation.txt was there and could not be read, so nothing is taken or written */
    Mod_Store store;
    Mod_Store working;
    Mod_Entry sorted[MOD_HELD_MAX]; /* what store holds, in ascending order of its bytes */
    size_t held;
    uint8_t digest[MOD_DIGEST_SIZE];
    Mod_Entry spare[MOD_HELD_MAX];
    Mod_Asks asks;
    uint64_t ask_until_ms; /* while an ask waits */
    Mod_Answer_Pace pace;
    Keeper_Due due[KEEPER_DUE];
    size_t due_count;
    Keeper_Role roles[KEEPER_ROLES];
    size_t role_count;
    size_t role_next;
    Keeper_Counts hour;
    unsigned logged; /* lines of what is passed over or dropped, this hour */
} Keeper;

static inline void keeper_log(Keeper *k, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static inline void keeper_log(Keeper *k, const char *fmt, ...)
{
    char line[KEEPER_LOG_LINE];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    k->ops->log(k->ops->ctx, line);
}

/* A line about what is passed over or dropped: at most KEEPER_LOG_PER_HOUR an hour. */
static inline void keeper_detail(Keeper *k, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static inline void keeper_detail(Keeper *k, const char *fmt, ...)
{
    if (k->logged >= KEEPER_LOG_PER_HOUR) {
        return;
    }
    k->logged++;
    char line[KEEPER_LOG_LINE];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    if (k->logged == KEEPER_LOG_PER_HOUR) {
        size_t off = strlen(line);
        buf_append(line, sizeof line, &off, " (no more of these lines this hour)");
    }
    k->ops->log(k->ops->ctx, line);
}

/* What is held, sorted, and its digest (rule 19), once the store changed. */
static inline void keeper_refresh(Keeper *k)
{
    k->held = mod_store_entries(&k->store, k->sorted);
    mod_digest(k->sorted, k->held, k->digest);
}

static inline void keeper_init(Keeper *k, const Keeper_Ops *ops)
{
    memset(k, 0, sizeof *k);
    k->ops = ops;
    k->readable = true;
    mod_store_init(&k->store);
    mod_asks_joined(&k->asks);
    mod_pace_init(&k->pace, true);
    keeper_refresh(k);
}

static inline size_t keeper_held(const Keeper *k)
{
    return k->held;
}

/* ---------------------------------------------------------------------------------------------- */
/* not here yet: each call names its rule                                                          */
/* ---------------------------------------------------------------------------------------------- */

static inline void keeper_not_here(Keeper *k, const char *rule)
{
    keeper_log(k, "not here: %s", rule);
}

/* Rule 54: moderation.txt. */
static inline void keeper_load(Keeper *k)
{
    keeper_not_here(k, "rule 54");
}

/* Rules 14, 20, 21, 22, 25 and 27: a custom packet of the group. */
static inline bool keeper_packet(Keeper *k, uint32_t peer_id, const uint8_t *data, size_t len)
{
    keeper_not_here(k, "rule 14");
    return false;
}

/* Rule 25: a join of our own. */
static inline void keeper_self_joined(Keeper *k)
{
    keeper_not_here(k, "rule 25");
}

/* Rules 24 and 28: toxcore's peer join. */
static inline void keeper_peer_joined(Keeper *k, uint32_t peer_id)
{
    keeper_not_here(k, "rule 28");
}

/* Rules 1 and 24: a peer's new role. */
static inline void keeper_role_changed(Keeper *k, uint32_t peer_id, int role)
{
    keeper_not_here(k, "rule 24");
}

/* Rules 24, 25 and 28: what waits for its time. */
static inline void keeper_tick(Keeper *k)
{
    keeper_not_here(k, "rules 24, 25 and 28");
}

/* The hour's counts. */
static inline void keeper_hour(Keeper *k)
{
    keeper_not_here(k, "the counts of the hour");
}

#endif /* KHANDAQ_COMMUNITY_KEEPER_H */
