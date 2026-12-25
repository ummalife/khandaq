/*
 * The founder keeps the entries (docs/GROUP-MODERATION.md section 10.3, rule 54). It holds them in
 * moderation.txt, written whole and then renamed into place, and reads the packets 02 6F and 02 70 of
 * its group as a manager's device does (sections 3 to 5):
 *   - it takes the entries of a manager by rule 14, and the entries it holds are only those written;
 *   - it sends its state to a peer that joins (rule 24);
 *   - at a join of its own it asks the managers whose states differ (rule 25);
 *   - it answers asks (rule 27);
 *   - it removes a banned peer that joins (rule 28), and, as the founder, a banned moderator that joins and a
 *     banned key that toxcore makes a member or an observer while it is in the group (rule 54);
 *   - it keeps the keys that toxcore gives as moderators in moderators.txt, so that a moderator's entry about one
 *     of them who is not online is not taken, after a restart too, and a start without the file writes it from
 *     toxcore's own list of moderators, which the save keeps (rule 54);
 *   - it makes the entries of its admins' /ban, /unban and /purge (rule 55): held and written at once, sent
 *     to the group (rule 23), and a member banned removed while toxcore lists them (rule 8, step 3).
 *
 * The rules are those of community_moderation.h; this is when they run and what they act on. All it
 * asks of toxcore, of the clocks and of the data dir goes through Keeper_Ops, so community_keeper_test.c
 * runs it with no Tox instance and no network, on a world of its own. Single-threaded: the founder
 * calls it from toxcore's callbacks and from its main loop, one at a time. A removal is made only from
 * the main loop, by keeper_tick or keeper_act, never inside toxcore.
 *
 * The log holds counts, reasons and 8-hex key tags only. What is passed over or dropped is logged at
 * most KEEPER_LOG_PER_HOUR times an hour; entries taken, entries that a limit lets go, held or as they
 * came, and members removed are always logged. The replies of the commands give 16-hex tags, and the nick
 * while toxcore lists the key.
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

/* The keys that toxcore gave as moderators, one a line in 64 hex digits (rule 54), at most KEEPER_MODERATORS of
 * them: toxcore's own list of moderators holds 100. */
#define KEEPER_MODERATORS_FILE "moderators.txt"
#define KEEPER_MODERATORS      256
/* A write of moderators.txt that fails goes again at most once in KEEPER_MODERATORS_AGAIN_MS; its line is logged at
 * the first failure, then at most once in KEEPER_MODERATORS_LINE_MS. */
#define KEEPER_MODERATORS_AGAIN_MS UINT64_C(60000)
#define KEEPER_MODERATORS_LINE_MS  UINT64_C(3600000)
/* Each of the two lines of rule 16, of the entries that went for those taken and of those let go as they came, is
 * logged as that of a write of moderators.txt that fails: the first, then at most one in KEEPER_LIMIT_LINE_MS. */
#define KEEPER_LIMIT_LINE_MS UINT64_C(3600000)

enum { KEEPER_READ_OK, KEEPER_READ_MISSING, KEEPER_READ_ERROR };

/* What toxcore's removal of a peer came to (tox_group_mod_kick_peer). */
typedef enum {
    KEEPER_KICK_DONE,
    /* The removal could not be sent, and the peer is still in the group: gc_kick_peer made a moderator or an
     * observer a member before it sent it. */
    KEEPER_KICK_NOT_SENT,
    /* Not made. When toxcore failed to make a moderator or an observer a member first (FAIL_ACTION), it may still
     * have changed that role in part: its own list of moderators, or the role it gives the peer. */
    KEEPER_KICK_REFUSED,
} Keeper_Kick;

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
    /* Rule 54: the moderators of toxcore's own list, which its save keeps, as keys (community_toxcore.h): at most
     * cap of them, and in *left_out how many of its entries it gives no key for. */
    size_t (*saved_moderators)(void *ctx, uint8_t (*keys)[KEY_SIZE], size_t cap, size_t *left_out);
    /* Lossless, to one peer (rule 22). */
    bool (*send_private)(void *ctx, uint32_t peer_id, const uint8_t *data, size_t len);
    /* Lossless, to the whole group (rule 22). */
    bool (*send_group)(void *ctx, const uint8_t *data, size_t len);
    /* Whether the group is connected on the founder (rule 3). */
    bool (*connected)(void *ctx);
    /* Rule 48: whether key is the group key that a link gives an admin on the list; then admin is that admin's
     * key, and name the name that their contact gives itself, made fit for one line. */
    bool (*admin_of)(void *ctx, const uint8_t key[KEY_SIZE], uint8_t admin[KEY_SIZE], char name[MEMBER_NICK_MAX + 1]);
    Keeper_Kick (*kick)(void *ctx, uint32_t peer_id);
    /* Before the founder removes an observer: toxcore lifts the mute as it removes them (gc_kick_peer), and
     * the key stays muted for when it comes back, as after /kick. */
    void (*keep_muted)(void *ctx, const uint8_t key[KEY_SIZE]);
    /* Unix seconds, and a monotonic clock in ms. */
    uint64_t (*unix_now)(void *ctx);
    uint64_t (*mono_ms)(void *ctx);
    /* Uniform, from 0 to bound - 1. */
    uint32_t (*random)(void *ctx, uint32_t bound);
    /* A file of the data dir, whole: KEEPER_READ_*; *data is malloc'd. */
    int (*read)(void *ctx, const char *file, uint8_t **data, size_t *len);
    /* A file of the data dir, written whole and then renamed into place; for one that fails, *error is errno. */
    bool (*write)(void *ctx, const char *file, const uint8_t *data, size_t len, int *error);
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
    bool at_change; /* a removal set by a change of role, not by a join (rule 54) */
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
    unsigned removed;           /* at a join (rule 28) */
    unsigned removed_at_change; /* after a change of role (rule 54) */
    unsigned gone;              /* entries that rule 16 let go for one taken or made */
    unsigned not_taken_at_limit; /* a manager's entries that rule 16 let go as they came */
    unsigned made;              /* entries of the commands (rule 55) */
    unsigned made_not_sent; /* of those, the ones that toxcore did not send to the group */
    unsigned not_made;      /* commands that made no entry */
    unsigned banned_out;    /* members removed by a ban of a command */
} Keeper_Counts;

/* What a command's ban, unban or purge did (rule 55). */
typedef enum {
    KEEPER_ACT_DONE,
    KEEPER_ACT_ALREADY,       /* a ban of a key banned here, an unban of a key that is not */
    KEEPER_ACT_NOT_CONNECTED, /* rule 3 */
    KEEPER_ACT_OWN_KEY,       /* rule 14: never about the founder's own key */
    KEEPER_ACT_NOT_KEPT,      /* moderation.txt not read or not written, or rule 16 let the entry itself go */
} Keeper_Act;

typedef struct {
    Keeper_Act act;
    bool sent;    /* the entry went to the group (rule 23) */
    bool listed;  /* a ban: toxcore listed the member */
    bool removed; /* a ban: that member was removed (rule 8, step 3) */
    /* A ban: toxcore made them a member and did not send their removal; it is made again 3 s after (rule 54). */
    bool again;
} Keeper_Act_Result;

/* What an admin's /ban, /unban or /purge came to (rule 55). */
typedef enum {
    KEEPER_COMMAND_ACTED,      /* keeper_act ran, and act says what it did */
    KEEPER_COMMAND_USAGE,      /* no argument */
    KEEPER_COMMAND_INVALID,    /* not 1 to 64 hex digits */
    KEEPER_COMMAND_NONE,       /* no member that toxcore lists, and no key banned here, has the prefix */
    KEEPER_COMMAND_AMBIGUOUS,  /* more than one of those keys has it */
    KEEPER_COMMAND_ADMINS_KEY, /* a ban or a purge of a key that rule 48 links to an admin on the list */
    KEEPER_COMMAND_SHORT,      /* a ban by a prefix of fewer than SHOWN_TAG_LEN digits */
    KEEPER_COMMAND_CONFIRM,    /* a purge by a prefix: no entry, the reply gives the whole key */
} Keeper_Command_Outcome;

typedef struct {
    Keeper_Command_Outcome outcome;
    uint8_t key[KEY_SIZE]; /* the key named, for ACTED, ADMINS_KEY and CONFIRM */
    size_t matches;        /* for AMBIGUOUS: how many keys have the prefix */
    Keeper_Act_Result act; /* for ACTED */
} Keeper_Command;

/* At most this many bans in the reply of /bans, then how many more (rule 55). */
#define KEEPER_BANS_LINES 40
/* Room for a reply of the commands: that of /bans has a line, KEEPER_BANS_LINES bans and one line more. */
#define KEEPER_REPLY_MAX 4096

/* A line of rule 16 of one kind: when the last was written, and how many were not written since. */
typedef struct {
    bool written;
    uint64_t at_ms;
    unsigned left_out;
} Keeper_Limit_Line;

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
    uint8_t moderators[KEEPER_MODERATORS][KEY_SIZE]; /* moderators.txt, in the order the keys came */
    size_t moderator_count;
    bool moderators_readable;  /* false: moderators.txt was there and could not be read, so it is never written */
    bool moderators_unwritten; /* its last write failed: it goes again from keeper_tick, or at a role toxcore gives */
    unsigned moderators_failed;   /* writes of it in a row that failed */
    uint64_t moderators_again_ms; /* while it is unwritten, no write before this */
    uint64_t moderators_line_ms;  /* the last line of a write of it that failed */
    Keeper_Counts hour;
    unsigned logged; /* lines of what is passed over or dropped, this hour */
    Keeper_Limit_Line went_line;   /* rule 16: of the entries that went for those taken */
    Keeper_Limit_Line let_go_line; /* rule 16: of the entries let go as they came */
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

/* Whether a line of rule 16 of this kind is logged now (KEEPER_LIMIT_LINE_MS). When it is, more says how many were
 * not since the last, or is empty. */
static inline bool keeper_limit_line(Keeper *k, Keeper_Limit_Line *line, char *more, size_t more_size)
{
    const uint64_t now = k->ops->mono_ms(k->ops->ctx);
    more[0] = '\0';
    if (line->written && now - line->at_ms < KEEPER_LIMIT_LINE_MS) {
        line->left_out++;
        return false;
    }
    if (line->left_out > 0) {
        snprintf(more, more_size, "; %u line(s) like this not written since the last", line->left_out);
    }
    line->written = true;
    line->at_ms = now;
    line->left_out = 0;
    return true;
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
    k->moderators_readable = true;
    mod_store_init(&k->store);
    mod_asks_joined(&k->asks);
    mod_pace_init(&k->pace, true);
    keeper_refresh(k);
}

static inline size_t keeper_held(const Keeper *k)
{
    return k->held;
}

static inline const char *keeper_kind_name(uint8_t kind)
{
    switch (kind) {
        case MOD_BAN: return "ban";
        case MOD_UNBAN: return "unban";
        case MOD_PURGE: return "purge";
        default: return "deletion";
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* moderation.txt: one entry a line, its 74 bytes in hex, in ascending order of the bytes          */
/* ---------------------------------------------------------------------------------------------- */

/* Every line that reads as an entry (rules 18 and 20) is offered to the store as it would be taken
 * (rules 12 and 16); any other line is ignored. A file that is there and cannot be read leaves the
 * keeper taking and writing nothing, so that the entries in it are never written over. */
static inline void keeper_load_entries(Keeper *k)
{
    uint8_t *data = NULL;
    size_t len = 0;
    const int r = k->ops->read(k->ops->ctx, KEEPER_FILE, &data, &len);
    if (r == KEEPER_READ_MISSING) {
        free(data);
        return;
    }
    if (r != KEEPER_READ_OK) {
        free(data);
        k->readable = false;
        keeper_log(k, "%s could not be read: no entry is taken or written until it can be", KEEPER_FILE);
        return;
    }
    unsigned ignored = 0;
    size_t at = 0;
    while (at < len) {
        size_t end = at;
        while (end < len && data[end] != '\n') {
            end++;
        }
        size_t n = end - at;
        while (n > 0 && is_ascii_space(data[at + n - 1])) {
            n--;
        }
        if (n > 0) {
            Mod_Entry e;
            if (n == KEEPER_LINE_LEN && hex_to_bin((const char *)data + at, e.raw, MOD_ENTRY_SIZE) &&
                mod_read_entry(e.raw) == MOD_READ_OK) {
                Mod_Entry gone;
                bool has_gone;
                mod_store_offer(&k->store, &e, &gone, &has_gone);
            } else {
                ignored++;
            }
        }
        at = end + 1;
    }
    free(data);
    keeper_refresh(k);
    if (ignored > 0) {
        keeper_log(k, "%s: %u line(s) ignored, not an entry", KEEPER_FILE, ignored);
    }
}

/* The reason of a write that failed, from its errno. */
static inline const char *keeper_write_error(int error)
{
    return error != 0 ? strerror(error) : "no reason given";
}

static inline bool keeper_write(Keeper *k, const Mod_Store *store)
{
    const size_t n = mod_store_entries(store, k->spare);
    char *text = malloc(n * (KEEPER_LINE_LEN + 1) + 1);
    if (!text) {
        keeper_log(k, "cannot write %s: out of memory", KEEPER_FILE);
        return false;
    }
    size_t off = 0;
    for (size_t i = 0; i < n; i++) {
        bin_to_hex(k->spare[i].raw, MOD_ENTRY_SIZE, text + off);
        off += KEEPER_LINE_LEN;
        text[off++] = '\n';
    }
    text[off] = '\0';
    int error = 0;
    const bool ok = k->ops->write(k->ops->ctx, KEEPER_FILE, (const uint8_t *)text, off, &error);
    free(text);
    if (!ok) {
        keeper_log(k, "cannot write %s: %s", KEEPER_FILE, keeper_write_error(error));
    }
    return ok;
}

/* ---------------------------------------------------------------------------------------------- */
/* moderators.txt: the keys that toxcore gives as moderators (rule 54)                             */
/* ---------------------------------------------------------------------------------------------- */

static inline bool keeper_is_moderator(const Keeper *k, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < k->moderator_count; i++) {
        if (memcmp(k->moderators[i], key, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

/* Whole, one key a line in the order they came. A write that fails goes again at most once in
 * KEEPER_MODERATORS_AGAIN_MS, from keeper_tick or at a role that toxcore gives, with what is kept in memory then:
 * a line at the first failure, then at most one in KEEPER_MODERATORS_LINE_MS, and one when a write goes again. */
static inline void keeper_write_moderators(Keeper *k)
{
    const uint64_t now = k->ops->mono_ms(k->ops->ctx);
    if (k->moderators_unwritten && now < k->moderators_again_ms) {
        return;
    }
    char *text = malloc(k->moderator_count * (KEY_HEX_LEN + 1) + 1);
    const char *why = "out of memory";
    bool ok = false;
    if (text) {
        size_t off = 0;
        for (size_t i = 0; i < k->moderator_count; i++) {
            bin_to_hex(k->moderators[i], KEY_SIZE, text + off);
            off += KEY_HEX_LEN;
            text[off++] = '\n';
        }
        text[off] = '\0';
        int error = 0;
        ok = k->ops->write(k->ops->ctx, KEEPER_MODERATORS_FILE, (const uint8_t *)text, off, &error);
        free(text);
        why = keeper_write_error(error);
    }
    if (ok) {
        if (k->moderators_failed > 0) {
            keeper_log(k, "%s written again, after %u write(s) that failed", KEEPER_MODERATORS_FILE,
                       k->moderators_failed);
        }
        k->moderators_unwritten = false;
        k->moderators_failed = 0;
        return;
    }
    k->moderators_unwritten = true;
    k->moderators_again_ms = now + KEEPER_MODERATORS_AGAIN_MS;
    k->moderators_failed++;
    if (k->moderators_failed == 1) {
        k->moderators_line_ms = now;
        keeper_log(k,
                   "cannot write %s: %s; it is written again at most once a minute, and this is logged at most "
                   "once an hour",
                   KEEPER_MODERATORS_FILE, why);
    } else if (now - k->moderators_line_ms >= KEEPER_MODERATORS_LINE_MS) {
        k->moderators_line_ms = now;
        keeper_log(k, "cannot write %s: %s; %u writes in a row failed", KEEPER_MODERATORS_FILE, why,
                   k->moderators_failed);
    }
}

/* Rule 54: a moderators.txt that is not there is written at once with the moderators of toxcore's own list, which
 * its save keeps, in its order. The founder's own key, an entry that gives no key and a key again are left out, and
 * one line says how many were taken and left out. A key that rule 48 links to an admin on the list is kept, as a
 * change of role keeps it (keeper_keep_moderator). */
static inline void keeper_seed_moderators(Keeper *k)
{
    size_t skipped = 0;
    const size_t n = k->ops->saved_moderators(k->ops->ctx, k->moderators, KEEPER_MODERATORS, &skipped);
    uint8_t self[KEY_SIZE];
    const bool have_self = k->ops->self_key(k->ops->ctx, self);
    k->moderator_count = 0;
    for (size_t i = 0; i < n; i++) {
        if ((have_self && memcmp(k->moderators[i], self, KEY_SIZE) == 0) || keeper_is_moderator(k, k->moderators[i])) {
            skipped++;
        } else {
            memmove(k->moderators[k->moderator_count++], k->moderators[i], KEY_SIZE);
        }
    }
    keeper_log(k, "%s: seeded %zu from the save, %zu skipped", KEEPER_MODERATORS_FILE, k->moderator_count, skipped);
    keeper_write_moderators(k);
}

/* Each line of 64 hex digits is a key, in the order of the lines; any other line is ignored, and so is a key past
 * KEEPER_MODERATORS. A file that is there and cannot be read is never written, and while it cannot be read a key
 * that toxcore does not list counts as a moderator. A file that is not there is seeded from the save. */
static inline void keeper_load_moderators(Keeper *k)
{
    uint8_t *data = NULL;
    size_t len = 0;
    const int r = k->ops->read(k->ops->ctx, KEEPER_MODERATORS_FILE, &data, &len);
    if (r == KEEPER_READ_MISSING) {
        free(data);
        keeper_seed_moderators(k);
        return;
    }
    if (r != KEEPER_READ_OK) {
        free(data);
        k->moderators_readable = false;
        keeper_log(k, "%s could not be read: it is not written, and a key that toxcore does not list counts as a "
                      "moderator, until it can be",
                   KEEPER_MODERATORS_FILE);
        return;
    }
    unsigned ignored = 0;
    unsigned past = 0;
    size_t at = 0;
    while (at < len) {
        size_t end = at;
        while (end < len && data[end] != '\n') {
            end++;
        }
        size_t n = end - at;
        while (n > 0 && is_ascii_space(data[at + n - 1])) {
            n--;
        }
        uint8_t key[KEY_SIZE];
        if (n == 0) {
            /* an empty line */
        } else if (n != KEY_HEX_LEN || !hex_to_bin((const char *)data + at, key, KEY_SIZE)) {
            ignored++;
        } else if (keeper_is_moderator(k, key)) {
            /* the key again */
        } else if (k->moderator_count == KEEPER_MODERATORS) {
            past++;
        } else {
            memcpy(k->moderators[k->moderator_count++], key, KEY_SIZE);
        }
        at = end + 1;
    }
    free(data);
    if (ignored > 0) {
        keeper_log(k, "%s: %u line(s) ignored, not a key", KEEPER_MODERATORS_FILE, ignored);
    }
    if (past > 0) {
        keeper_log(k, "%s: %u key(s) past the %d it holds, not read", KEEPER_MODERATORS_FILE, past,
                   KEEPER_MODERATORS);
    }
}

/* moderation.txt and moderators.txt, at the start. */
static inline void keeper_load(Keeper *k)
{
    keeper_load_entries(k);
    keeper_load_moderators(k);
}

/* The role that toxcore gives a key: moderators.txt holds it as a moderator and not as any other role, written
 * at each change, and at any role while the write before failed, at most once a minute then. */
static inline void keeper_keep_moderator(Keeper *k, const uint8_t key[KEY_SIZE], bool moderator)
{
    if (!k->moderators_readable) {
        return;
    }
    size_t i = 0;
    while (i < k->moderator_count && memcmp(k->moderators[i], key, KEY_SIZE) != 0) {
        i++;
    }
    bool changed = false;
    if (moderator && i == k->moderator_count) {
        if (k->moderator_count < KEEPER_MODERATORS) {
            memcpy(k->moderators[k->moderator_count++], key, KEY_SIZE);
            changed = true;
        } else {
            char tag[KEY_TAG_LEN + 1];
            key_tag(key, tag);
            keeper_detail(k, "%s holds %d keys already: %s is a moderator in memory only", KEEPER_MODERATORS_FILE,
                          KEEPER_MODERATORS, tag);
        }
    } else if (!moderator && i < k->moderator_count) {
        memmove(&k->moderators[i], &k->moderators[i + 1], (k->moderator_count - i - 1) * sizeof k->moderators[0]);
        k->moderator_count--;
        changed = true;
    }
    if (changed || k->moderators_unwritten) {
        keeper_write_moderators(k);
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* roles (rules 1 and 14)                                                                          */
/* ---------------------------------------------------------------------------------------------- */

static inline void keeper_keep_role(Keeper *k, const uint8_t key[KEY_SIZE], int role)
{
    keeper_keep_moderator(k, key, role == MOD_ROLE_MODERATOR);
    for (size_t i = 0; i < k->role_count; i++) {
        if (memcmp(k->roles[i].key, key, KEY_SIZE) == 0) {
            k->roles[i].role = role;
            return;
        }
    }
    Keeper_Role *slot;
    if (k->role_count < KEEPER_ROLES) {
        slot = &k->roles[k->role_count++];
    } else {
        slot = &k->roles[k->role_next];
        k->role_next = (k->role_next + 1) % KEEPER_ROLES;
    }
    memcpy(slot->key, key, KEY_SIZE);
    slot->role = role;
}

/* The role of an entry's key (rule 54), in this order: ours for our own key; moderator for a key that rule 48
 * links to an admin on the list, whatever toxcore gives; toxcore's while it lists the key; moderator for a key in
 * moderators.txt, and for any key while moderators.txt cannot be read; the role kept in memory; else member. */
static inline int keeper_role_of(Keeper *k, const uint8_t key[KEY_SIZE], const uint8_t *self)
{
    if (self && memcmp(key, self, KEY_SIZE) == 0) {
        return k->ops->self_role(k->ops->ctx);
    }
    uint8_t admin[KEY_SIZE];
    char name[MEMBER_NICK_MAX + 1];
    if (k->ops->admin_of(k->ops->ctx, key, admin, name)) {
        return MOD_ROLE_MODERATOR;
    }
    uint32_t peer_id;
    int role;
    if (k->ops->find(k->ops->ctx, key, &peer_id, &role)) {
        return role;
    }
    if (!k->moderators_readable || keeper_is_moderator(k, key)) {
        return MOD_ROLE_MODERATOR;
    }
    for (size_t i = 0; i < k->role_count; i++) {
        if (memcmp(k->roles[i].key, key, KEY_SIZE) == 0) {
            return k->roles[i].role;
        }
    }
    return MOD_ROLE_USER;
}

/* ---------------------------------------------------------------------------------------------- */
/* the asks (rule 25)                                                                              */
/* ---------------------------------------------------------------------------------------------- */

/* The next manager whose state differs from what is held now, asked once the ask before it ended. One
 * that is not there now, or that the ask does not reach, is passed for the next one at once. */
static inline void keeper_ask_next(Keeper *k)
{
    if (k->ops->self_role(k->ops->ctx) == MOD_ROLE_OBSERVER) {
        return;
    }
    uint8_t current[MOD_STATE_NAME_SIZE];
    mod_state_name((uint16_t)k->held, k->digest, current);
    uint8_t peer[KEY_SIZE];
    while (mod_asks_next(&k->asks, current, peer)) {
        uint8_t packet[MOD_STATE_SIZE];
        mod_state_packet(packet, MOD_STATE_ASK, (uint16_t)k->held, k->digest);
        uint32_t peer_id;
        int role;
        char tag[KEY_TAG_LEN + 1];
        key_tag(peer, tag);
        if (k->ops->find(k->ops->ctx, peer, &peer_id, &role) &&
            k->ops->send_private(k->ops->ctx, peer_id, packet, sizeof packet)) {
            k->ask_until_ms = k->ops->mono_ms(k->ops->ctx) + MOD_ASK_WAIT_SECONDS * UINT64_C(1000);
            k->hour.asks++;
            keeper_detail(k, "asked %s for its entries", tag);
            return;
        }
        mod_asks_ended(&k->asks, peer);
    }
}

static inline void keeper_answer_ended(Keeper *k, const uint8_t peer[KEY_SIZE])
{
    if (!mod_asks_waiting(&k->asks, peer)) {
        return;
    }
    mod_asks_ended(&k->asks, peer);
    k->ask_until_ms = 0;
    keeper_ask_next(k);
}

/* A join of our own: three asks again, and nothing waits (rule 25). */
static inline void keeper_self_joined(Keeper *k)
{
    mod_asks_joined(&k->asks);
    k->ask_until_ms = 0;
}

/* ---------------------------------------------------------------------------------------------- */
/* the packets (rules 14, 20, 21, 22, 25 and 27)                                                   */
/* ---------------------------------------------------------------------------------------------- */

static inline void keeper_take_entries(Keeper *k, const uint8_t sender[KEY_SIZE], int sender_role,
                                       const uint8_t *data, size_t len)
{
    char tag[KEY_TAG_LEN + 1];
    key_tag(sender, tag);
    Mod_Entries_Read read;
    const Mod_Read why = mod_read_entries(data, len, &read);
    if (why != MOD_READ_OK) {
        k->hour.packets_dropped++;
        keeper_detail(k, "entries from %s dropped: %s", tag, mod_read_name(why));
        return;
    }
    if (!mod_is_manager(sender_role)) {
        k->hour.packets_dropped++;
        keeper_detail(k, "entries from %s dropped: role", tag);
    } else if (!k->readable) {
        k->hour.not_taken += (unsigned)read.count;
        keeper_detail(k, "entries from %s not taken: %s could not be read", tag, KEEPER_FILE);
    } else {
        uint8_t self[KEY_SIZE];
        const bool have_self = k->ops->self_key(k->ops->ctx, self);
        const uint64_t now = k->ops->unix_now(k->ops->ctx);
        char reasons[KEEPER_LOG_LINE / 2];
        size_t off = 0;
        reasons[0] = '\0';
        /* Room in a line for its start and for what keeper_limit_line adds. */
        char went[KEEPER_LOG_LINE - 160]; /* rule 16: the entries that went for those taken, by kind and tag */
        size_t went_off = 0;
        went[0] = '\0';
        size_t went_count = 0;
        char let_go[KEEPER_LOG_LINE - 160]; /* rule 16: the entries that went themselves, as they came */
        size_t let_go_off = 0;
        let_go[0] = '\0';
        size_t let_go_count = 0;
        size_t taken = 0;
        size_t not_taken = 0;
        k->working = k->store;
        for (size_t i = 0; i < read.count; i++) {
            const int target = read.passed[i] == MOD_READ_OK
                                   ? keeper_role_of(k, mod_entry_key(&read.entries[i]), have_self ? self : NULL)
                                   : MOD_ROLE_NONE;
            const Mod_Taken t = mod_take(sender_role, sender, target, read.entries[i].raw, now, &k->working);
            if (t.outcome == MOD_TAKE_TAKEN) {
                taken++;
                if (t.has_gone) {
                    char gone_tag[KEY_TAG_LEN + 1];
                    key_tag(mod_entry_key(&t.gone), gone_tag);
                    buf_append(went, sizeof went, &went_off, "%s%s %s", went_count > 0 ? ", " : "",
                               keeper_kind_name(mod_entry_kind(&t.gone)), gone_tag);
                    went_count++;
                }
            } else if (t.outcome == MOD_TAKE_DROPPED || t.outcome == MOD_TAKE_PASSED_OVER) {
                not_taken++;
                buf_append(reasons, sizeof reasons, &off, "%s%s", off > 0 ? ", " : "", t.reason);
            } else if (t.outcome == MOD_TAKE_LIMIT) {
                char let_go_tag[KEY_TAG_LEN + 1];
                key_tag(mod_entry_key(&read.entries[i]), let_go_tag);
                buf_append(let_go, sizeof let_go, &let_go_off, "%s%s %s", let_go_count > 0 ? ", " : "",
                           keeper_kind_name(mod_entry_kind(&read.entries[i])), let_go_tag);
                let_go_count++;
            }
        }
        k->hour.not_taken += (unsigned)not_taken;
        if (taken > 0 && !keeper_write(k, &k->working)) {
            k->hour.not_taken += (unsigned)taken;
            keeper_log(k, "entries from %s: %zu of %zu not taken, %s was not written", tag, taken, read.count,
                       KEEPER_FILE);
        } else if (taken > 0) {
            k->store = k->working;
            keeper_refresh(k);
            k->hour.taken += (unsigned)taken;
            keeper_log(k, "entries from %s: %zu of %zu taken, %zu held%s%s", tag, taken, read.count, k->held,
                       not_taken > 0 ? "; not taken: " : "", reasons);
            if (went_count > 0) {
                k->hour.gone += (unsigned)went_count;
                char went_more[64];
                if (keeper_limit_line(k, &k->went_line, went_more, sizeof went_more)) {
                    keeper_log(k, "entries from %s: past the limit, %zu went for them: %s%s", tag, went_count, went,
                               went_more);
                }
            }
        } else if (not_taken > 0) {
            keeper_detail(k, "entries from %s: none of %zu taken; not taken: %s", tag, read.count, reasons);
        }
        if (let_go_count > 0) {
            k->hour.not_taken_at_limit += (unsigned)let_go_count;
            char let_go_more[64];
            if (keeper_limit_line(k, &k->let_go_line, let_go_more, sizeof let_go_more)) {
                keeper_log(k, "entries from %s: past the limit, %zu not taken: %s%s", tag, let_go_count, let_go,
                           let_go_more);
            }
        }
    }
    /* Rule 25: the last packet of the answer that our ask waits for. */
    if (read.last) {
        keeper_answer_ended(k, sender);
    }
}

static inline void keeper_take_state(Keeper *k, uint32_t peer_id, const uint8_t sender[KEY_SIZE], int sender_role,
                                     const uint8_t *data, size_t len)
{
    char tag[KEY_TAG_LEN + 1];
    key_tag(sender, tag);
    Mod_State st;
    const Mod_Read why = mod_read_state(data, len, &st);
    if (why != MOD_READ_OK) {
        k->hour.packets_dropped++;
        keeper_detail(k, "state from %s dropped: %s", tag, mod_read_name(why));
        return;
    }
    if (st.kind == MOD_STATE_STATE) {
        /* Rule 21: a state is a manager's. Rule 25: compared when its turn comes. */
        if (!mod_is_manager(sender_role)) {
            k->hour.packets_dropped++;
            keeper_detail(k, "state from %s dropped: role", tag);
            return;
        }
        uint8_t name[MOD_STATE_NAME_SIZE];
        mod_state_name(st.count, st.digest, name);
        mod_asks_state_came(&k->asks, sender, sender_role, name);
        keeper_ask_next(k);
        return;
    }
    /* Rule 27: an ask, answered within the pace, unless it holds what we hold. */
    const bool same = st.count == k->held && memcmp(st.digest, k->digest, MOD_DIGEST_SIZE) == 0;
    if (!mod_pace_answer(&k->pace, k->ops->self_role(k->ops->ctx), sender, k->ops->mono_ms(k->ops->ctx), same)) {
        if (!same) {
            keeper_detail(k, "ask of %s not answered: an answer within the minute", tag);
        }
        return;
    }
    const size_t parts = mod_answer_packet_count(k->held);
    size_t sent = 0;
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    for (size_t part = 0; part < parts; part++) {
        const size_t n = mod_answer_packet(k->sorted, k->held, part, packet);
        if (k->ops->send_private(k->ops->ctx, peer_id, packet, n)) {
            sent++;
        }
    }
    k->hour.answers++;
    keeper_detail(k, "answered %s: %zu entries in %zu packets, %zu sent", tag, k->held, parts, sent);
}

/* A custom packet of the founder's group, by either path (rule 22): whether it is one of this contract's.
 * The sender's role and key are toxcore's at this moment (rules 14 and 21). */
static inline bool keeper_packet(Keeper *k, uint32_t peer_id, const uint8_t *data, size_t len)
{
    const bool entries = mod_is_head(data, len, MOD_PKT_ENTRIES);
    if (!entries && !mod_is_head(data, len, MOD_PKT_STATE)) {
        return false;
    }
    uint8_t key[KEY_SIZE];
    int role;
    if (!k->ops->peer(k->ops->ctx, peer_id, key, &role)) {
        return true;
    }
    keeper_keep_role(k, key, role);
    if (entries) {
        keeper_take_entries(k, key, role, data, len);
    } else {
        keeper_take_state(k, peer_id, key, role, data, len);
    }
    return true;
}

/* ---------------------------------------------------------------------------------------------- */
/* a peer that joins (rules 24 and 28)                                                             */
/* ---------------------------------------------------------------------------------------------- */

/* Something to do for a key at a time; one of a kind for a key waits at once. A join again moves the state to
 * its own time (rule 24 counts from a join), and leaves a removal at the time of the join before: a peer that
 * joins again and again is still removed (rule 28). at_change: a removal set by a change of role (rule 54). */
static inline void keeper_due(Keeper *k, Keeper_Due_Kind kind, const uint8_t key[KEY_SIZE], uint64_t at_ms,
                              bool at_change)
{
    for (size_t i = 0; i < k->due_count; i++) {
        if (k->due[i].kind == kind && memcmp(k->due[i].key, key, KEY_SIZE) == 0) {
            if (kind == KEEPER_DUE_STATE) {
                k->due[i].at_ms = at_ms;
            }
            return;
        }
    }
    if (k->due_count == KEEPER_DUE) {
        keeper_detail(k, "%d joins wait already: one more is passed over", KEEPER_DUE);
        return;
    }
    Keeper_Due *d = &k->due[k->due_count++];
    d->kind = kind;
    memcpy(d->key, key, KEY_SIZE);
    d->at_ms = at_ms;
    d->at_change = at_change;
}

/* Rule 28: the ban of this key, private, with no flag. */
static inline void keeper_send_ban(Keeper *k, uint32_t peer_id, const uint8_t key[KEY_SIZE])
{
    const Mod_Entry *ban = mod_store_register(&k->store, key);
    if (!ban || mod_entry_kind(ban) != MOD_BAN) {
        return;
    }
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const size_t n = mod_entries_packet(packet, 0, ban, 1);
    k->ops->send_private(k->ops->ctx, peer_id, packet, n);
}

/* Rule 28, and rule 54 for the founder, which removes a banned moderator too as a member, 3 s after: gc_kick_peer
 * makes them a member first. Whether a peer of this role is removed, and when. */
static inline bool keeper_removes(int ours, bool banned, int role, Mod_Ban_Join *ban)
{
    if (mod_ban_join(ours, banned, role, ban)) {
        return true;
    }
    return ours == MOD_ROLE_FOUNDER && banned && role == MOD_ROLE_MODERATOR &&
           mod_ban_join(ours, banned, MOD_ROLE_USER, ban);
}

/* Our role and theirs as toxcore gives them at the join, or at a change of role (join false). One made member is
 * a member by that itself (rule 24), and for a device no join for rule 28; the founder removes a banned key made a
 * member or an observer while it is in the group as at a join (rule 54). */
static inline void keeper_joined(Keeper *k, uint32_t peer_id, const uint8_t key[KEY_SIZE], int role, bool join)
{
    if (k->held == 0) {
        return;
    }
    const int ours = k->ops->self_role(k->ops->ctx);
    const uint64_t now = k->ops->mono_ms(k->ops->ctx);
    Mod_Ban_Join ban;
    if ((join || ours == MOD_ROLE_FOUNDER) && keeper_removes(ours, mod_store_banned(&k->store, key), role, &ban)) {
        /* At once, and again right before the removal: the first can come before its toxcore knows our role. */
        keeper_send_ban(k, peer_id, key);
        const uint32_t jitter = k->ops->random(k->ops->ctx, ban.jitter_seconds * 1000u + 1u);
        keeper_due(k, KEEPER_DUE_REMOVAL, key, now + ban.after_seconds * UINT64_C(1000) + jitter, !join);
    }
    if (mod_sends_state(ours, k->held, role)) {
        const uint32_t jitter = k->ops->random(k->ops->ctx, MOD_JOIN_JITTER_SECONDS * 1000u + 1u);
        keeper_due(k, KEEPER_DUE_STATE, key, now + MOD_JOIN_DELAY_SECONDS * UINT64_C(1000) + jitter, false);
    }
}

/* toxcore's peer join (rules 24 and 28). */
static inline void keeper_peer_joined(Keeper *k, uint32_t peer_id)
{
    uint8_t key[KEY_SIZE];
    int role;
    if (!k->ops->peer(k->ops->ctx, peer_id, key, &role)) {
        return;
    }
    keeper_keep_role(k, key, role);
    keeper_joined(k, peer_id, key, role, true);
}

/* A peer's new role, by a manager's event or by our own change: kept (rules 1 and 54); one made member counts
 * as a peer that joins (rule 24), and the founder removes a banned key made a member or an observer (rule 54). */
static inline void keeper_role_changed(Keeper *k, uint32_t peer_id, int role)
{
    uint8_t key[KEY_SIZE];
    int now_role;
    if (!k->ops->peer(k->ops->ctx, peer_id, key, &now_role)) {
        return;
    }
    keeper_keep_role(k, key, role);
    if (role == MOD_ROLE_USER || role == MOD_ROLE_OBSERVER) {
        keeper_joined(k, peer_id, key, role, false);
    }
}

/* A removal of key, of a peer of role, that toxcore did not make, with its line; what says when it was due.
 * gc_kick_peer makes a moderator or an observer a member before it sends the removal, and tells no one: one that
 * it could not send leaves them in the group as a member, which is kept as toxcore's change of role, and the
 * founder removes them 3 s after it (rules 1 and 54). Whether that removal waits now. */
static inline bool keeper_not_removed(Keeper *k, Keeper_Kick kick, uint32_t peer_id, const uint8_t key[KEY_SIZE],
                                      int role, const char *what)
{
    char tag[KEY_TAG_LEN + 1];
    key_tag(key, tag);
    if (kick != KEEPER_KICK_NOT_SENT || (role != MOD_ROLE_MODERATOR && role != MOD_ROLE_OBSERVER)) {
        keeper_log(k, "could not remove %s %s", tag, what);
        return false;
    }
    const bool again = k->ops->self_role(k->ops->ctx) == MOD_ROLE_FOUNDER;
    keeper_log(k, "could not remove %s %s: toxcore made them a member first%s", tag, what,
               again ? ", again 3 s after that change" : "");
    keeper_keep_role(k, key, MOD_ROLE_USER);
    keeper_joined(k, peer_id, key, MOD_ROLE_USER, false);
    return again;
}

static inline void keeper_run_due(Keeper *k, const Keeper_Due *d)
{
    uint32_t peer_id;
    int role;
    if (!k->ops->find(k->ops->ctx, d->key, &peer_id, &role)) {
        return;
    }
    const int ours = k->ops->self_role(k->ops->ctx);
    if (d->kind == KEEPER_DUE_STATE) {
        /* Still a manager, still holding an entry, the peer still there and still no observer. */
        if (!mod_sends_state(ours, k->held, role)) {
            return;
        }
        uint8_t packet[MOD_STATE_SIZE];
        mod_state_packet(packet, MOD_STATE_STATE, (uint16_t)k->held, k->digest);
        if (k->ops->send_private(k->ops->ctx, peer_id, packet, sizeof packet)) {
            k->hour.states++;
        }
        return;
    }
    /* Still a manager, still banned here, still a member or an observer, or a moderator on the founder. */
    Mod_Ban_Join ban;
    if (!keeper_removes(ours, mod_store_banned(&k->store, d->key), role, &ban)) {
        return;
    }
    keeper_send_ban(k, peer_id, d->key);
    char tag[KEY_TAG_LEN + 1];
    key_tag(d->key, tag);
    const char *when = d->at_change ? "after a change of role" : "at its join";
    if (role == MOD_ROLE_OBSERVER) {
        k->ops->keep_muted(k->ops->ctx, d->key); /* toxcore lifts the mute as it removes them */
    }
    const Keeper_Kick kick = k->ops->kick(k->ops->ctx, peer_id);
    if (kick != KEEPER_KICK_DONE) {
        keeper_not_removed(k, kick, peer_id, d->key, role, when);
        return;
    }
    if (d->at_change) {
        k->hour.removed_at_change++;
    } else {
        k->hour.removed++;
    }
    /* toxcore made a moderator a member before it removed them (gc_kick_peer): kept so (rules 1 and 54). */
    if (role == MOD_ROLE_MODERATOR) {
        keeper_keep_role(k, d->key, MOD_ROLE_USER);
    }
    keeper_log(k, "removed %s %s: banned", tag, when);
}

/* From the main loop: what waits for its time, in the order it came, an ask whose 10 s ran out, and a write of
 * moderators.txt that failed, at most once a minute. */
static inline void keeper_tick(Keeper *k)
{
    const uint64_t now = k->ops->mono_ms(k->ops->ctx);
    if (k->moderators_unwritten) {
        keeper_write_moderators(k); /* at most once a minute */
    }
    if (k->asks.waiting && now >= k->ask_until_ms) {
        uint8_t peer[KEY_SIZE];
        memcpy(peer, k->asks.waiting_peer, KEY_SIZE);
        keeper_answer_ended(k, peer);
    }
    size_t i = 0;
    while (i < k->due_count) {
        if (k->due[i].at_ms > now) {
            i++;
            continue;
        }
        const Keeper_Due d = k->due[i];
        memmove(&k->due[i], &k->due[i + 1], (k->due_count - i - 1) * sizeof k->due[0]);
        k->due_count--;
        keeper_run_due(k, &d);
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* the entries of the commands (rule 55)                                                           */
/* ---------------------------------------------------------------------------------------------- */

/* What keeper_act did not do, counted and kept in out. */
static inline void keeper_act_not(Keeper *k, Keeper_Act_Result *out, Keeper_Act act)
{
    out->act = act;
    k->hour.not_made++;
}

/* What keeper_act refuses before it looks at what is held, counted and kept in out: an entry while the group is
 * not connected (rule 3), one about the founder's own key (rule 14), and any while moderation.txt cannot be read.
 * Without its own key the founder could not tell rule 14's case: as not connected. */
static inline bool keeper_act_refused(Keeper *k, uint8_t kind, const uint8_t key[KEY_SIZE], Keeper_Act_Result *out)
{
    memset(out, 0, sizeof *out);
    uint8_t self[KEY_SIZE];
    if (!k->ops->connected(k->ops->ctx) || !k->ops->self_key(k->ops->ctx, self)) {
        keeper_act_not(k, out, KEEPER_ACT_NOT_CONNECTED);
        return true;
    }
    if (memcmp(self, key, KEY_SIZE) == 0) {
        keeper_act_not(k, out, KEEPER_ACT_OWN_KEY);
        return true;
    }
    if (!k->readable) {
        char tag[KEY_TAG_LEN + 1];
        key_tag(key, tag);
        keeper_act_not(k, out, KEEPER_ACT_NOT_KEPT);
        keeper_log(k, "the %s of %s by a command was not kept: %s could not be read", keeper_kind_name(kind), tag,
                   KEEPER_FILE);
        return true;
    }
    return false;
}

/* A ban, an unban or a purge of key that an admin's command makes, from the main loop (rule 55): not while
 * the group is not connected (rule 3), nor about the founder's own key (rule 14). A ban of a key banned here,
 * and an unban of one that is not, make no entry. The entry has the at of rule 13, is held and written at once
 * within the limits of rule 16, and goes to the whole group as a change (rule 23); one that toxcore does not
 * send goes with the state at each join. A ban then removes the member while toxcore lists them (rule 8, step
 * 3), a moderator too, whom toxcore makes a member first; a removal that toxcore then does not send is made again
 * 3 s after that change (rule 54). */
static inline void keeper_act(Keeper *k, uint8_t kind, const uint8_t key[KEY_SIZE], Keeper_Act_Result *out)
{
    if (keeper_act_refused(k, kind, key, out)) {
        return;
    }
    char tag[KEY_TAG_LEN + 1];
    key_tag(key, tag);
    const char *what = keeper_kind_name(kind);
    const bool banned = mod_store_banned(&k->store, key);
    if ((kind == MOD_BAN && banned) || (kind == MOD_UNBAN && !banned)) {
        keeper_act_not(k, out, KEEPER_ACT_ALREADY);
        return;
    }
    const Mod_Entry *held = kind == MOD_PURGE ? mod_store_purge(&k->store, key) : mod_store_register(&k->store, key);
    Mod_Entry entry;
    mod_entry_make(&entry, kind, key, mod_write_at(kind, held ? mod_entry_at(held) : 0, k->ops->unix_now(k->ops->ctx)),
                   MOD_ANCHOR_NONE, NULL);
    k->working = k->store;
    Mod_Entry gone;
    bool has_gone = false;
    if (mod_store_offer(&k->working, &entry, &gone, &has_gone) != MOD_OFFER_TAKEN) {
        keeper_act_not(k, out, KEEPER_ACT_NOT_KEPT);
        keeper_log(k, "the %s of %s by a command was not kept: %d bans, unbans and purges held", what, tag,
                   MOD_LIMIT_REGISTERS);
        return;
    }
    if (!keeper_write(k, &k->working)) {
        keeper_act_not(k, out, KEEPER_ACT_NOT_KEPT);
        keeper_log(k, "the %s of %s by a command was not kept: %s was not written", what, tag, KEEPER_FILE);
        return;
    }
    k->store = k->working;
    keeper_refresh(k);
    k->hour.made++;
    if (has_gone) {
        char gone_tag[KEY_TAG_LEN + 1];
        key_tag(mod_entry_key(&gone), gone_tag);
        k->hour.gone++;
        keeper_log(k, "the %s of %s by a command: %zu held; an entry went for it: %s %s", what, tag, k->held,
                   keeper_kind_name(mod_entry_kind(&gone)), gone_tag);
    } else {
        keeper_log(k, "the %s of %s by a command: %zu held", what, tag, k->held);
    }
    uint8_t packet[MOD_ENTRIES_PACKET_MAX];
    const size_t n = mod_entries_packet(packet, MOD_FLAG_CHANGE, &entry, 1);
    out->sent = k->ops->send_group(k->ops->ctx, packet, n);
    if (!out->sent) {
        k->hour.made_not_sent++;
        keeper_log(k, "the %s of %s did not go to the group: it goes with the state at each join", what, tag);
    }
    out->act = KEEPER_ACT_DONE;
    uint32_t peer_id;
    int role;
    if (kind != MOD_BAN || !k->ops->find(k->ops->ctx, key, &peer_id, &role)) {
        return;
    }
    out->listed = true;
    if (role == MOD_ROLE_OBSERVER) {
        k->ops->keep_muted(k->ops->ctx, key); /* toxcore lifts the mute as it removes them */
    }
    const Keeper_Kick kick = k->ops->kick(k->ops->ctx, peer_id);
    if (kick == KEEPER_KICK_DONE) {
        out->removed = true;
        k->hour.banned_out++;
        /* toxcore made a moderator a member before it removed them (rule 8, step 3): kept so (rule 1). */
        if (role == MOD_ROLE_MODERATOR) {
            keeper_keep_role(k, key, MOD_ROLE_USER);
        }
        keeper_log(k, "removed %s: banned by a command", tag);
    } else {
        out->again = keeper_not_removed(k, kick, peer_id, key, role, "after its ban");
    }
}

/* The bans held, newest first as in rule 44; out holds MOD_LIMIT_REGISTERS. */
static inline size_t keeper_bans(const Keeper *k, Mod_Entry *out)
{
    return mod_store_bans(&k->store, out);
}

/* Whether the key is banned here: neither a link (rule 48) nor a role asked (rule 53) nor /mod makes it a
 * moderator. */
static inline bool keeper_banned(const Keeper *k, const uint8_t key[KEY_SIZE])
{
    return mod_store_banned(&k->store, key);
}

static inline bool keeper_listed(const Member *members, size_t count, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < count; i++) {
        if (memcmp(members[i].key, key, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

/* Rule 55: the key that the argument of a command names. A whole key is that key; a prefix names the one key that
 * a member toxcore lists, or a key banned here, has, a key both online and banned being one key. */
static inline Prefix_Match keeper_named(const Keeper *k, const char *arg, const Member *members, size_t count,
                                        uint8_t key[KEY_SIZE], size_t *matches)
{
    *matches = 0;
    if (!key_prefix_valid(arg)) {
        return PREFIX_INVALID;
    }
    if (strlen(arg) == KEY_HEX_LEN) {
        hex_to_bin(arg, key, KEY_SIZE);
        *matches = 1;
        return PREFIX_ONE;
    }
    size_t n = 0;
    for (size_t i = 0; i < count; i++) {
        if (key_has_prefix(members[i].key, arg) && n++ == 0) {
            memcpy(key, members[i].key, KEY_SIZE);
        }
    }
    for (size_t i = 0; i < k->store.register_count; i++) {
        const Mod_Entry *e = &k->store.registers[i];
        if (mod_entry_kind(e) != MOD_BAN || !key_has_prefix(mod_entry_key(e), arg) ||
            keeper_listed(members, count, mod_entry_key(e))) {
            continue;
        }
        if (n++ == 0) {
            memcpy(key, mod_entry_key(e), KEY_SIZE);
        }
    }
    *matches = n;
    return n == 0 ? PREFIX_NONE : n == 1 ? PREFIX_ONE : PREFIX_AMBIGUOUS;
}

/* How a reply names a key (rule 55): its tag of 16 digits, and its nick while toxcore lists it with one. */
#define KEEPER_NAMED_MAX (SHOWN_TAG_LEN + 3 + MEMBER_NICK_MAX)

static inline void keeper_named_as(const uint8_t key[KEY_SIZE], const Member *members, size_t count,
                                   char out[KEEPER_NAMED_MAX + 1])
{
    key_shown_tag(key, out);
    for (size_t i = 0; i < count; i++) {
        if (memcmp(members[i].key, key, KEY_SIZE) == 0) {
            if (members[i].nick[0] != '\0') {
                size_t off = SHOWN_TAG_LEN;
                buf_append(out, KEEPER_NAMED_MAX + 1, &off, " (%s)", members[i].nick);
            }
            return;
        }
    }
}

/* The reply of what keeper_act did with the key that named names, as keeper_named_as gives it. */
static inline void keeper_act_reply(uint8_t kind, const char *named, const Keeper_Act_Result *r, char *reply,
                                    size_t cap, size_t *off)
{
    switch (r->act) {
        case KEEPER_ACT_NOT_CONNECTED:
            buf_append(reply, cap, off, "the group is not connected now: try again in a moment");
            return;
        case KEEPER_ACT_OWN_KEY:
            buf_append(reply, cap, off, "%s is the bot itself", named);
            return;
        case KEEPER_ACT_NOT_KEPT:
            buf_append(reply, cap, off, "not done: the bot could not keep the entry");
            return;
        case KEEPER_ACT_ALREADY:
            if (kind == MOD_BAN) {
                buf_append(reply, cap, off, "%s is already banned", named);
            } else {
                buf_append(reply, cap, off, "%s is not banned", named);
            }
            return;
        case KEEPER_ACT_DONE:
            break;
    }
    if (kind == MOD_BAN) {
        buf_append(reply, cap, off, "%s is banned", named);
        if (r->removed) {
            buf_append(reply, cap, off, " and removed from the group");
        } else if (r->again) {
            buf_append(reply, cap, off,
                       "; toxcore made them a member but did not remove them: tried again in 3 s, and when they "
                       "next join");
        } else if (r->listed) {
            buf_append(reply, cap, off, "; toxcore did not remove them, they are removed when they next join");
        }
    } else if (kind == MOD_UNBAN) {
        buf_append(reply, cap, off, "%s is unbanned: they can join again", named);
    } else {
        buf_append(reply, cap, off, "%s: their messages up to now are deleted", named);
    }
    if (!r->sent) {
        buf_append(reply, cap, off, "; toxcore did not send it to the group now, members get it when they next join");
    }
}

/* An admin's /ban, /unban or /purge with its argument, from the main loop (rule 55); members are those that
 * toxcore lists now, the bot among them. A ban takes a prefix of SHOWN_TAG_LEN digits at least, or a whole key. A
 * ban or a purge of a key that rule 48 links to an admin on the list is refused, as the link would make that key a
 * moderator again at its next join; an unban never is. A purge by a prefix makes nothing: after the refusals of a
 * purge by the whole key, the reply names the key and gives it whole, to send /purge with. The reply for the admin
 * goes into reply, of cap bytes. */
static inline void keeper_command(Keeper *k, uint8_t kind, const char *arg, const Member *members, size_t count,
                                  Keeper_Command *out, char *reply, size_t cap)
{
    memset(out, 0, sizeof *out);
    size_t off = 0;
    if (cap > 0) {
        reply[0] = '\0';
    }
    if (arg[0] == '\0') {
        out->outcome = KEEPER_COMMAND_USAGE;
        k->hour.not_made++;
        if (kind == MOD_BAN) {
            buf_append(reply, cap, &off, "usage: /ban <%d or more hex digits from /peers or /bans, or a whole key>",
                       SHOWN_TAG_LEN);
        } else {
            buf_append(reply, cap, &off, "usage: /%s <key prefix from /peers or /bans, or a whole key>",
                       keeper_kind_name(kind));
        }
        return;
    }
    if (kind == MOD_BAN && key_prefix_valid(arg) && strlen(arg) < SHOWN_TAG_LEN) {
        out->outcome = KEEPER_COMMAND_SHORT;
        k->hour.not_made++;
        buf_append(reply, cap, &off,
                   "not done: /ban takes %d or more hex digits, as /peers and /bans show them, or a whole key",
                   SHOWN_TAG_LEN);
        return;
    }
    switch (keeper_named(k, arg, members, count, out->key, &out->matches)) {
        case PREFIX_INVALID:
            out->outcome = KEEPER_COMMAND_INVALID;
            k->hour.not_made++;
            buf_append(reply, cap, &off, "not a key prefix: use the hex digits /peers or /bans shows, or a whole key");
            return;
        case PREFIX_NONE:
            out->outcome = KEEPER_COMMAND_NONE;
            k->hour.not_made++;
            buf_append(reply, cap, &off, "no member online and no key banned here starts with %s", arg);
            return;
        case PREFIX_AMBIGUOUS:
            out->outcome = KEEPER_COMMAND_AMBIGUOUS;
            k->hour.not_made++;
            buf_append(reply, cap, &off, "%s matches %zu keys; give more digits", arg, out->matches);
            return;
        case PREFIX_ONE:
            break;
    }
    char named[KEEPER_NAMED_MAX + 1];
    keeper_named_as(out->key, members, count, named);
    uint8_t admin[KEY_SIZE];
    char name[MEMBER_NICK_MAX + 1];
    if (kind != MOD_UNBAN && k->ops->admin_of(k->ops->ctx, out->key, admin, name)) {
        out->outcome = KEEPER_COMMAND_ADMINS_KEY;
        k->hour.not_made++;
        char admin_tag[SHOWN_TAG_LEN + 1];
        key_shown_tag(admin, admin_tag);
        buf_append(reply, cap, &off, "not done: %s is the group key of admin %s (%s); take them off admins.txt first",
                   named, admin_tag, name);
        return;
    }
    out->outcome = KEEPER_COMMAND_ACTED;
    if (kind == MOD_PURGE && strlen(arg) != KEY_HEX_LEN) {
        if (keeper_act_refused(k, kind, out->key, &out->act)) {
            keeper_act_reply(kind, named, &out->act, reply, cap, &off);
            return;
        }
        out->outcome = KEEPER_COMMAND_CONFIRM;
        k->hour.not_made++;
        char whole[KEY_HEX_LEN + 1];
        bin_to_hex(out->key, KEY_SIZE, whole);
        buf_append(reply, cap, &off,
                   "nothing deleted yet: /purge deletes all messages of %s in the group, and that cannot be undone. "
                   "To do it, send\n/purge %s",
                   named, whole);
        return;
    }
    keeper_act(k, kind, out->key, &out->act);
    keeper_act_reply(kind, named, &out->act, reply, cap, &off);
}

/* The day in UTC of a unix time, as 2025-12-22: the civil calendar counted from 1970-01-01. */
static inline void keeper_utc_day(uint64_t unix_s, char *out, size_t cap)
{
    const uint64_t z = unix_s / 86400 + 719468;
    const uint64_t era = z / 146097;
    const uint64_t doe = z - era * 146097;
    const uint64_t yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    const uint64_t doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    const uint64_t mp = (5 * doy + 2) / 153;
    const uint64_t day = doy - (153 * mp + 2) / 5 + 1;
    const uint64_t month = mp < 10 ? mp + 3 : mp - 9;
    const uint64_t year = yoe + era * 400 + (month <= 2);
    snprintf(out, cap, "%04" PRIu64 "-%02" PRIu64 "-%02" PRIu64, year, month, day);
}

/* The reply of /bans (rule 55); members are those that toxcore lists now. Each ban by its tag and its day in UTC,
 * the newest first as in rule 44, with the nick while toxcore lists the key; at most KEEPER_BANS_LINES of them,
 * then how many more. */
static inline void keeper_bans_reply(Keeper *k, const Member *members, size_t count, char *out, size_t cap)
{
    size_t off = 0;
    if (cap > 0) {
        out[0] = '\0';
    }
    const size_t n = keeper_bans(k, k->spare);
    if (n == 0) {
        buf_append(out, cap, &off, "nobody is banned here");
        return;
    }
    buf_append(out, cap, &off, "%zu key%s banned here, the newest first:", n, n == 1 ? "" : "s");
    const size_t shown = n < KEEPER_BANS_LINES ? n : KEEPER_BANS_LINES;
    for (size_t i = 0; i < shown; i++) {
        const Mod_Entry *b = &k->spare[i];
        char tag[SHOWN_TAG_LEN + 1];
        char day[64]; /* room for any u64: a year of 20 digits, a month and a day of as many to the compiler */
        key_shown_tag(mod_entry_key(b), tag);
        keeper_utc_day(mod_entry_at(b), day, sizeof day);
        buf_append(out, cap, &off, "\n%s %s", tag, day);
        for (size_t j = 0; j < count; j++) {
            if (memcmp(members[j].key, mod_entry_key(b), KEY_SIZE) == 0) {
                buf_append(out, cap, &off, " %s", members[j].nick[0] != '\0' ? members[j].nick : "-");
                break;
            }
        }
    }
    if (shown < n) {
        buf_append(out, cap, &off, "\nand %zu more", n - shown);
    }
}

/* The hour's counts in one line, then new counts and lines again. */
static inline void keeper_hour(Keeper *k)
{
    const Keeper_Counts *c = &k->hour;
    keeper_log(k,
               "moderation, last hour: taken %u, not taken %u, packets dropped %u, states %u, asks %u, answers %u, "
               "removed at a join %u, removed after a change of role %u, gone past the limit %u, not taken past the "
               "limit %u; held %zu",
               c->taken, c->not_taken, c->packets_dropped, c->states, c->asks, c->answers, c->removed,
               c->removed_at_change, c->gone, c->not_taken_at_limit, k->held);
    keeper_log(k,
               "moderation by commands, last hour: entries made %u, not sent to the group %u, commands that made "
               "none %u, removed after a ban %u",
               c->made, c->made_not_sent, c->not_made, c->banned_out);
    memset(&k->hour, 0, sizeof k->hour);
    k->logged = 0;
}

#endif /* KHANDAQ_COMMUNITY_KEEPER_H */
