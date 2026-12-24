/*
 * The founder links its admins to their keys in its group (docs/GROUP-MODERATION.md section 10.1, rules 46
 * to 49) by the question of member proof (docs/DESIGN-group-member-proof.md), and answers that question
 * about its own key (rule 51, and section 5 there):
 *   - each admin who is online as its contact is asked about each key that toxcore lists, the newest join
 *     first, one question every 3 s and each key once in a connection: a question that gets no answer in
 *     its connection is asked again at the next one, and a no is kept until the founder restarts (rule 47);
 *   - a yes links the admin to the key, one line per admin in admin-keys.txt, and the founder makes the key
 *     a moderator while toxcore lists it as a member or an observer: at once, and at each of its joins
 *     (rule 48);
 *   - a yes about a new key of the admin takes the link to it, and the old key stays a moderator (rule 49);
 *   - the line of an admin who is no longer on admins.txt stays until toxcore lists its key: then the role
 *     moderator that the link gave the key is made member, and the line goes. A role that the link did not
 *     give, as a moderator before the link or by /mod, stays as it is, and so does an observer (rule 49);
 *   - a question about its own key in its group gets a yes, any other a no, at most 30 answers to a contact
 *     in any 60 s (section 5).
 *
 * The rules of the packets are those of community_moderation.h; this is when they run and what they act
 * on. All it asks of toxcore, of the clocks and of the data dir goes through Links_Ops, so
 * community_links_test.c runs it with no Tox instance and no network, on a world of its own.
 * Single-threaded, as the keeper is; a role is changed only from links_tick, in the main loop, never
 * inside toxcore.
 *
 * The log holds counts, reasons and 8-hex key tags only. What is passed over or dropped is logged at most
 * LINKS_LOG_PER_HOUR times an hour; links made, moved and forgotten, and roles changed, are always logged.
 */

#ifndef KHANDAQ_COMMUNITY_LINKS_H
#define KHANDAQ_COMMUNITY_LINKS_H

#include <stdarg.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "community_common.h"
#include "community_moderation.h"

#define LINKS_FILE         "admin-keys.txt"
#define LINKS_FILE_MAX     (256u * 1024u)
#define LINKS_ADMINS       64   /* the founder's admins at most: one line and one contact each */
#define LINKS_ASKED        4096 /* the questions of every admin that wait, and the answers kept */
#define LINKS_JOINS        2048 /* the second of the last joins, by key */
#define LINKS_DUE          128
#define LINKS_MEMBERS      2048 /* the keys toxcore lists, at most, that a question looks at */
#define LINKS_LOG_PER_HOUR 20
#define LINKS_LOG_LINE     512

/* The last word of a line: whether the link made the key a moderator. */
#define LINKS_GAVE       "link"
#define LINKS_DID_NOT    "other"
#define LINKS_LINE_LEN   (2 * KEY_HEX_LEN + 2 + 5)

enum { LINKS_READ_OK, LINKS_READ_MISSING, LINKS_READ_ERROR };

/* What the links ask of toxcore (about the founder's group and its contacts), of the clock and of the data
 * dir. Roles are toxcore's numbers, as in community_moderation.h. */
typedef struct {
    void *ctx;
    /* The founder's group: its chat id, and our key in it. */
    bool (*chat_id)(void *ctx, uint8_t chat_id[KEY_SIZE]);
    bool (*self_key)(void *ctx, uint8_t key[KEY_SIZE]);
    /* A peer that toxcore lists now: its key and its role. */
    bool (*peer)(void *ctx, uint32_t peer_id, uint8_t key[KEY_SIZE], int *role);
    /* The peer that toxcore lists now with this key, and its role. */
    bool (*find)(void *ctx, const uint8_t key[KEY_SIZE], uint32_t *peer_id, int *role);
    /* The keys that toxcore lists now, ours among them or not: how many were written, at most cap. */
    size_t (*members)(void *ctx, uint8_t (*keys)[KEY_SIZE], size_t cap);
    bool (*set_role)(void *ctx, uint32_t peer_id, int role);
    /* Whether the key of a Tox ID is on the list of admins now. */
    bool (*is_admin)(void *ctx, const uint8_t key[KEY_SIZE]);
    /* Packet 162 to a contact, lossless, by the key of their Tox ID. */
    bool (*send_contact)(void *ctx, const uint8_t key[KEY_SIZE], const uint8_t *data, size_t len);
    /* A monotonic clock in ms. */
    uint64_t (*mono_ms)(void *ctx);
    /* A file of the data dir, whole: LINKS_READ_*; *data is malloc'd. */
    int (*read)(void *ctx, const char *file, uint8_t **data, size_t *len);
    /* A file of the data dir, written whole and then renamed into place. */
    bool (*write)(void *ctx, const char *file, const uint8_t *data, size_t len);
    void (*log)(void *ctx, const char *line);
} Links_Ops;

/* A link (rule 48): the key of an admin's Tox ID, their key in the group, and whether the link made that
 * key a moderator (rule 49). */
typedef struct {
    uint8_t admin[KEY_SIZE];
    uint8_t member[KEY_SIZE];
    bool gave;
} Links_Line;

/* A contact: whether it is online, when its next question may go and whether there is nothing to ask it
 * until a join, and its answers of the last minute (section 5). */
typedef struct {
    uint8_t key[KEY_SIZE];
    bool online;
    bool idle;
    uint64_t next_question_ms;
    Mod_Proof_Answers answers;
} Links_Contact;

typedef enum { LINKS_WAITS, LINKS_NO, LINKS_YES } Links_Answer;

/* A question to an admin about a key: it waits for its answer while the connection lasts, or its answer is
 * kept until the founder restarts. Past LINKS_ASKED, the oldest answer kept goes first. */
typedef struct {
    uint8_t admin[KEY_SIZE];
    uint8_t key[KEY_SIZE];
    uint8_t subject[MOD_SUBJECT_SIZE];
    Links_Answer answer;
    uint64_t seq;
} Links_Asked;

/* The second of the monotonic clock at which the founder saw a key join. */
typedef struct {
    uint8_t key[KEY_SIZE];
    int64_t second;
} Links_Join;

typedef struct {
    unsigned questions;
    unsigned yes;
    unsigned no;
    unsigned unanswered; /* asked again at the next connection */
    unsigned made_moderator;
    unsigned made_member;
    unsigned answered;
    unsigned not_answered; /* past 30 in 60 s */
    unsigned dropped;      /* an answer that no question waits for */
} Links_Counts;

/* About 700 KB: keep it off the stack. */
typedef struct {
    const Links_Ops *ops;
    bool readable; /* false: admin-keys.txt was there and could not be read, so it is never written */
    Links_Line lines[LINKS_ADMINS];
    size_t line_count;
    Links_Contact contacts[LINKS_ADMINS];
    size_t contact_count;
    Links_Asked asked[LINKS_ASKED];
    size_t asked_count;
    uint64_t asked_seq;
    Links_Join joins[LINKS_JOINS];
    size_t join_count;
    size_t join_next;
    uint8_t due[LINKS_DUE][KEY_SIZE];
    size_t due_count;
    Links_Counts hour;
    unsigned logged; /* lines of what is passed over or dropped, this hour */
    uint8_t keys[LINKS_MEMBERS][KEY_SIZE];
    Mod_Member_Join listed[LINKS_MEMBERS];
} Links;

static inline void links_log(Links *l, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static inline void links_log(Links *l, const char *fmt, ...)
{
    char line[LINKS_LOG_LINE];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    l->ops->log(l->ops->ctx, line);
}

/* A line about what is passed over or dropped: at most LINKS_LOG_PER_HOUR an hour. */
static inline void links_detail(Links *l, const char *fmt, ...) __attribute__((format(printf, 2, 3)));
static inline void links_detail(Links *l, const char *fmt, ...)
{
    if (l->logged >= LINKS_LOG_PER_HOUR) {
        return;
    }
    l->logged++;
    char line[LINKS_LOG_LINE];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(line, sizeof line, fmt, ap);
    va_end(ap);
    if (l->logged == LINKS_LOG_PER_HOUR) {
        size_t off = strlen(line);
        buf_append(line, sizeof line, &off, " (no more of these lines this hour)");
    }
    l->ops->log(l->ops->ctx, line);
}

static inline void links_init(Links *l, const Links_Ops *ops)
{
    memset(l, 0, sizeof *l);
    l->ops = ops;
    l->readable = true;
}

static inline size_t links_held(const Links *l)
{
    return l->line_count;
}

/* ---------------------------------------------------------------------------------------------- */
/* not here yet: each call names its rule                                                          */
/* ---------------------------------------------------------------------------------------------- */

static inline void links_not_here(Links *l, const char *rule)
{
    links_log(l, "not here: %s", rule);
}

/* Rules 48 and 49: admin-keys.txt. */
static inline void links_load(Links *l)
{
    links_not_here(l, "rule 48");
}

/* Rule 49: a role that the founder set by a command or by a mute set again. */
static inline void links_role_set(Links *l, const uint8_t key[KEY_SIZE])
{
    (void)key;
    links_not_here(l, "rule 49");
}

/* Rules 47 and 48: toxcore's peer join. */
static inline void links_peer_joined(Links *l, uint32_t peer_id)
{
    (void)peer_id;
    links_not_here(l, "rule 47");
}

/* Rule 47: a contact's connection. */
static inline void links_contact_online(Links *l, const uint8_t key[KEY_SIZE], bool online)
{
    (void)key;
    (void)online;
    links_not_here(l, "rule 47");
}

/* Rules 47 to 49, and section 5 of member proof: packet 162 from a contact. */
static inline bool links_packet(Links *l, const uint8_t contact[KEY_SIZE], const uint8_t *data, size_t len)
{
    (void)contact;
    (void)data;
    (void)len;
    links_not_here(l, "section 5 of member proof");
    return false;
}

/* Rules 47 to 49: what waits for the main loop. */
static inline void links_tick(Links *l)
{
    links_not_here(l, "rules 47 to 49");
}

/* The hour's counts. */
static inline void links_hour(Links *l)
{
    links_not_here(l, "the counts of the hour");
}

#endif /* KHANDAQ_COMMUNITY_LINKS_H */
