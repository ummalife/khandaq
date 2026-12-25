/*
 * The founder links its admins to their keys in its group (docs/GROUP-MODERATION.md section 10.1, rules 46
 * to 49) by the question of member proof (docs/DESIGN-group-member-proof.md), and answers that question
 * about its own key (rule 51, and section 5 there):
 *   - each admin who is online as its contact is asked about each key that toxcore lists, the newest join
 *     first, one question every 3 s and each key once in a connection: a question that gets no answer in
 *     its connection is asked again at the next one, and a no is kept until the founder restarts (rule 47);
 *   - a yes links the admin to the key, one line per admin in admin-keys.txt, and the founder makes the key
 *     a moderator while toxcore lists it as a member or an observer: at once, and at each of its joins, and
 *     takes it off its muted keys as /mod does (rule 48), unless the key is banned here. A key of an admin
 *     that the founder makes a member or an observer by a command is a moderator again at its next join: the
 *     log says so, and links_admin_of tells whose key it is;
 *   - a yes about a new key of the admin takes the link to it, and the old key stays a moderator (rule 49);
 *   - the line of an admin who is no longer on admins.txt stays until toxcore lists its key: then the role
 *     moderator that the link gave the key is made member, and the line goes. A role that the link did not
 *     give, as a moderator before the link or by /mod, stays as it is, and so does an observer (rule 49);
 *   - a question about its own key in its group gets a yes, any other a no, at most 30 answers to a contact
 *     in any 60 s (section 5);
 *   - each admin online gets the founder's word at each connection, packet 162 why 06 (rule 50);
 *   - a role that an admin asks from the app, by why 07, is checked as rule 53 says, set from the main loop
 *     as a command sets it, and answered by why 08 (rules 53 and 57).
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
#define LINKS_ROLE_ASKS    64 /* the roles asked by why 07 that wait for the main loop */
#define LINKS_WORD_SECONDS 3  /* a word that toxcore did not send goes again this much later */
#define LINKS_ROLE_WINDOW_MS UINT64_C(60000) /* rule 53: the minute of the asks of a contact */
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
    /* The key comes off the founder's muted keys, as /mod takes a key off them. */
    void (*unmute)(void *ctx, const uint8_t key[KEY_SIZE]);
    /* Whether the key is banned here, by the entries that the founder keeps (rule 54). */
    bool (*banned)(void *ctx, const uint8_t key[KEY_SIZE]);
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
 * until a join, and its answers of the last minute (section 5); whether the founder's word of this
 * connection is still to go, and when (rule 50); the times of its last roles asked, the oldest at
 * roles_oldest (rule 53). */
typedef struct {
    uint8_t key[KEY_SIZE];
    bool online;
    bool idle;
    uint64_t next_question_ms;
    Mod_Proof_Answers answers;
    bool word_due;
    uint64_t word_next_ms;
    uint64_t roles_ms[MOD_ROLE_ASKS_PER_MINUTE];
    size_t roles_count;
    size_t roles_oldest;
} Links_Contact;

/* A role asked by why 07, as it came in toxcore's callback, for the main loop (rule 53). */
typedef struct {
    uint8_t contact[KEY_SIZE];
    uint8_t chat_id[KEY_SIZE];
    uint8_t member[KEY_SIZE];
    uint8_t role;
    uint32_t nonce;
    unsigned earlier; /* the roles that contact asked in the minute before this one */
} Links_Role_Ask;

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
    unsigned words;        /* rule 50 */
    unsigned words_not_sent;
    unsigned roles_asked; /* rule 53 */
    unsigned roles_set;
    unsigned roles_not_set;
    unsigned results_not_sent;
    unsigned roles_dropped; /* no room for the ask */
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
    Links_Role_Ask roles[LINKS_ROLE_ASKS];
    size_t role_count;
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
/* admin-keys.txt: a line per admin, the two keys in hex and "link" or "other"                     */
/* ---------------------------------------------------------------------------------------------- */

static inline Links_Line *links_line_of_admin(Links *l, const uint8_t admin[KEY_SIZE])
{
    for (size_t i = 0; i < l->line_count; i++) {
        if (memcmp(l->lines[i].admin, admin, KEY_SIZE) == 0) {
            return &l->lines[i];
        }
    }
    return NULL;
}

static inline bool links_member_linked(const Links *l, const uint8_t member[KEY_SIZE])
{
    for (size_t i = 0; i < l->line_count; i++) {
        if (memcmp(l->lines[i].member, member, KEY_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

static inline void links_forget(Links *l, size_t i)
{
    memmove(&l->lines[i], &l->lines[i + 1], (l->line_count - i - 1) * sizeof l->lines[0]);
    l->line_count--;
}

/* Written whole, in the order of the lines; never over a file that could not be read. */
static inline bool links_write(Links *l)
{
    if (!l->readable) {
        return false;
    }
    char text[LINKS_ADMINS * (LINKS_LINE_LEN + 1) + 1];
    size_t off = 0;
    for (size_t i = 0; i < l->line_count; i++) {
        const Links_Line *line = &l->lines[i];
        bin_to_hex(line->admin, KEY_SIZE, text + off);
        off += KEY_HEX_LEN;
        text[off++] = ' ';
        bin_to_hex(line->member, KEY_SIZE, text + off);
        off += KEY_HEX_LEN;
        text[off++] = ' ';
        const char *word = line->gave ? LINKS_GAVE : LINKS_DID_NOT;
        memcpy(text + off, word, strlen(word));
        off += strlen(word);
        text[off++] = '\n';
    }
    text[off] = '\0';
    if (!l->ops->write(l->ops->ctx, LINKS_FILE, (const uint8_t *)text, off)) {
        links_log(l, "%s was not written: its links are kept in memory, and written at the next change", LINKS_FILE);
        return false;
    }
    return true;
}

/* A line of the file as a link, or false. */
static inline bool links_parse(const char *s, size_t n, Links_Line *out)
{
    const size_t keys = 2 * KEY_HEX_LEN + 2;
    if (n <= keys || s[KEY_HEX_LEN] != ' ' || s[2 * KEY_HEX_LEN + 1] != ' ') {
        return false;
    }
    if (!hex_to_bin(s, out->admin, KEY_SIZE) || !hex_to_bin(s + KEY_HEX_LEN + 1, out->member, KEY_SIZE)) {
        return false;
    }
    const char *word = s + keys;
    const size_t len = n - keys;
    if (len == strlen(LINKS_GAVE) && memcmp(word, LINKS_GAVE, len) == 0) {
        out->gave = true;
        return true;
    }
    if (len == strlen(LINKS_DID_NOT) && memcmp(word, LINKS_DID_NOT, len) == 0) {
        out->gave = false;
        return true;
    }
    return false;
}

/* Every line that reads as a link is kept, a later line of an admin in place of an earlier one; any other
 * line is ignored. The line of an admin who is no longer on admins.txt stays only when the link made the
 * key a moderator: nothing else is undone (rule 49). A file that is there and cannot be read is never
 * written over: the links made are kept in memory. */
static inline void links_load(Links *l)
{
    uint8_t *data = NULL;
    size_t len = 0;
    const int r = l->ops->read(l->ops->ctx, LINKS_FILE, &data, &len);
    if (r == LINKS_READ_MISSING) {
        free(data);
        return;
    }
    if (r != LINKS_READ_OK) {
        free(data);
        l->readable = false;
        links_log(l, "%s could not be read: links are kept in memory and it is not written until it can be",
                  LINKS_FILE);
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
        const char *s = (const char *)data + at;
        if (n > 0 && s[0] != '#') {
            Links_Line line;
            if (!links_parse(s, n, &line)) {
                ignored++;
            } else {
                Links_Line *same = links_line_of_admin(l, line.admin);
                if (same) {
                    *same = line;
                } else if (l->line_count < LINKS_ADMINS) {
                    l->lines[l->line_count++] = line;
                } else {
                    ignored++;
                }
            }
        }
        at = end + 1;
    }
    free(data);
    size_t waiting = 0;
    bool changed = false;
    size_t i = 0;
    while (i < l->line_count) {
        if (l->ops->is_admin(l->ops->ctx, l->lines[i].admin)) {
            i++;
        } else if (l->lines[i].gave) {
            waiting++;
            i++;
        } else {
            char tag[KEY_TAG_LEN + 1];
            key_tag(l->lines[i].admin, tag);
            links_log(l, "forgot the link of %s, no longer an admin: the link gave its key no role", tag);
            links_forget(l, i);
            changed = true;
        }
    }
    if (changed) {
        links_write(l);
    }
    links_log(l, "%s: %zu link(s), %zu of them of an admin no longer on the list, waiting for its key; %u line(s) "
              "ignored",
              LINKS_FILE, l->line_count, waiting, ignored);
}

/* ---------------------------------------------------------------------------------------------- */
/* roles (rules 48 and 49)                                                                         */
/* ---------------------------------------------------------------------------------------------- */

/* A key whose role is looked at in links_tick, from the main loop; one at a time for a key. */
static inline void links_due(Links *l, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < l->due_count; i++) {
        if (memcmp(l->due[i], key, KEY_SIZE) == 0) {
            return;
        }
    }
    if (l->due_count == LINKS_DUE) {
        links_detail(l, "%d keys wait for their role already: one more is passed over", LINKS_DUE);
        return;
    }
    memcpy(l->due[l->due_count++], key, KEY_SIZE);
}

/* Whether a line of another admin on the list links this key too. */
static inline bool links_kept_by_another(Links *l, const Links_Line *line)
{
    for (size_t i = 0; i < l->line_count; i++) {
        const Links_Line *other = &l->lines[i];
        if (other != line && memcmp(other->member, line->member, KEY_SIZE) == 0 &&
            l->ops->is_admin(l->ops->ctx, other->admin)) {
            return true;
        }
    }
    return false;
}

/* The key as toxcore lists it now: an admin's key a member or an observer is made a moderator, unless it is
 * banned here (rule 48); the key of an admin taken off the list is made member when the link made it a
 * moderator, and the line goes (rule 49). Not listed: nothing, until its next join. */
static inline void links_run_due(Links *l, const uint8_t key[KEY_SIZE])
{
    uint32_t peer_id;
    int role;
    if (!l->ops->find(l->ops->ctx, key, &peer_id, &role)) {
        return;
    }
    char tag[KEY_TAG_LEN + 1];
    key_tag(key, tag);
    size_t i = 0;
    while (i < l->line_count) {
        Links_Line *line = &l->lines[i];
        if (memcmp(line->member, key, KEY_SIZE) != 0) {
            i++;
            continue;
        }
        char admin[KEY_TAG_LEN + 1];
        key_tag(line->admin, admin);
        if (l->ops->is_admin(l->ops->ctx, line->admin)) {
            if ((role == MOD_ROLE_USER || role == MOD_ROLE_OBSERVER) && l->ops->banned(l->ops->ctx, key)) {
                /* Rule 48: the line stays, and gives the role once the key is unbanned. */
                links_log(l, "%s, the key of admin %s, is banned here: not made a moderator", tag, admin);
            } else if (role == MOD_ROLE_USER || role == MOD_ROLE_OBSERVER) {
                if (l->ops->set_role(l->ops->ctx, peer_id, MOD_ROLE_MODERATOR)) {
                    role = MOD_ROLE_MODERATOR;
                    line->gave = true;
                    l->hour.made_moderator++;
                    /* Off the muted keys, as /mod takes a key off them: else the founder's own pass over
                     * muted.txt would make an observer of it whenever it is a member again. */
                    l->ops->unmute(l->ops->ctx, key);
                    links_log(l, "made %s a moderator: the key of admin %s", tag, admin);
                    links_write(l);
                } else {
                    links_log(l, "could not make %s a moderator, the key of admin %s: again at its next join", tag,
                              admin);
                }
            }
            i++;
            continue;
        }
        if (line->gave && role == MOD_ROLE_MODERATOR && !links_kept_by_another(l, line)) {
            if (!l->ops->set_role(l->ops->ctx, peer_id, MOD_ROLE_USER)) {
                links_log(l, "could not make %s a member, the key of %s, no longer an admin: again at its next join",
                          tag, admin);
                i++;
                continue;
            }
            role = MOD_ROLE_USER;
            l->hour.made_member++;
            links_log(l, "made %s a member: %s is no longer an admin, and the link had made it a moderator", tag,
                      admin);
        } else {
            links_log(l, "forgot the link of %s, no longer an admin: the role of %s stays as it is", admin, tag);
        }
        links_forget(l, i);
        links_write(l);
    }
}

/* Whether a line of an admin on the list links this key, and that admin's key in admin. */
static inline bool links_admin_of(Links *l, const uint8_t key[KEY_SIZE], uint8_t admin[KEY_SIZE])
{
    for (size_t i = 0; i < l->line_count; i++) {
        if (memcmp(l->lines[i].member, key, KEY_SIZE) == 0 && l->ops->is_admin(l->ops->ctx, l->lines[i].admin)) {
            memcpy(admin, l->lines[i].admin, KEY_SIZE);
            return true;
        }
    }
    return false;
}

/* A role that the founder set by a command or by a mute set again: whatever the link gave is the command's
 * now, and stays when the admin is taken off the list (rule 49). The key of an admin on the list made a member
 * or an observer is a moderator again at its next join (rule 48): the log says so. */
static inline void links_role_set(Links *l, const uint8_t key[KEY_SIZE], int role)
{
    bool changed = false;
    for (size_t i = 0; i < l->line_count; i++) {
        if (l->lines[i].gave && memcmp(l->lines[i].member, key, KEY_SIZE) == 0) {
            l->lines[i].gave = false;
            changed = true;
        }
    }
    if (changed) {
        links_write(l);
    }
    uint8_t admin[KEY_SIZE];
    if ((role == MOD_ROLE_USER || role == MOD_ROLE_OBSERVER) && links_admin_of(l, key, admin)) {
        char tag[KEY_TAG_LEN + 1];
        char who[KEY_TAG_LEN + 1];
        key_tag(key, tag);
        key_tag(admin, who);
        links_log(l,
                  "%s, the key of admin %s, made %s by the founder: a moderator again at its next join while %s is on "
                  "admins.txt",
                  tag, who, role == MOD_ROLE_USER ? "a member" : "an observer", who);
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* joins and contacts                                                                              */
/* ---------------------------------------------------------------------------------------------- */

static inline int64_t links_now_second(Links *l)
{
    return (int64_t)(l->ops->mono_ms(l->ops->ctx) / 1000u);
}

/* The second the founder saw the key join, or 0 for a key whose join it did not see. */
static inline int64_t links_joined(const Links *l, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < l->join_count; i++) {
        if (memcmp(l->joins[i].key, key, KEY_SIZE) == 0) {
            return l->joins[i].second;
        }
    }
    return 0;
}

static inline void links_keep_join(Links *l, const uint8_t key[KEY_SIZE], int64_t second)
{
    for (size_t i = 0; i < l->join_count; i++) {
        if (memcmp(l->joins[i].key, key, KEY_SIZE) == 0) {
            l->joins[i].second = second;
            return;
        }
    }
    Links_Join *slot;
    if (l->join_count < LINKS_JOINS) {
        slot = &l->joins[l->join_count++];
    } else {
        slot = &l->joins[l->join_next];
        l->join_next = (l->join_next + 1) % LINKS_JOINS;
    }
    memcpy(slot->key, key, KEY_SIZE);
    slot->second = second;
}

/* toxcore's peer join: the key goes to the front of every admin's queue (rule 47), and a linked key is
 * looked at in links_tick (rules 48 and 49). */
static inline void links_peer_joined(Links *l, uint32_t peer_id)
{
    uint8_t key[KEY_SIZE];
    int role;
    if (!l->ops->peer(l->ops->ctx, peer_id, key, &role)) {
        return;
    }
    links_keep_join(l, key, links_now_second(l));
    for (size_t i = 0; i < l->contact_count; i++) {
        l->contacts[i].idle = false;
    }
    if (links_member_linked(l, key)) {
        links_due(l, key);
    }
}

static inline Links_Contact *links_contact_of(Links *l, const uint8_t key[KEY_SIZE], bool add)
{
    for (size_t i = 0; i < l->contact_count; i++) {
        if (memcmp(l->contacts[i].key, key, KEY_SIZE) == 0) {
            return &l->contacts[i];
        }
    }
    if (!add || l->contact_count == LINKS_ADMINS) {
        return NULL;
    }
    Links_Contact *c = &l->contacts[l->contact_count++];
    memset(c, 0, sizeof *c);
    memcpy(c->key, key, KEY_SIZE);
    return c;
}

/* A contact's connection: an admin is asked from now; the questions to it that wait go with the connection,
 * to be asked again at the next one (rule 47). */
static inline void links_contact_online(Links *l, const uint8_t key[KEY_SIZE], bool online)
{
    Links_Contact *c = links_contact_of(l, key, online);
    if (!c || c->online == online) {
        return;
    }
    c->online = online;
    if (online) {
        c->idle = false;
        c->next_question_ms = l->ops->mono_ms(l->ops->ctx);
        c->word_due = true; /* rule 50: once a connection, from the main loop */
        c->word_next_ms = c->next_question_ms;
        return;
    }
    c->word_due = false;
    unsigned gone = 0;
    size_t i = 0;
    while (i < l->asked_count) {
        if (l->asked[i].answer == LINKS_WAITS && memcmp(l->asked[i].admin, key, KEY_SIZE) == 0) {
            l->asked[i] = l->asked[--l->asked_count];
            gone++;
        } else {
            i++;
        }
    }
    if (gone > 0) {
        l->hour.unanswered += gone;
        char tag[KEY_TAG_LEN + 1];
        key_tag(key, tag);
        links_detail(l, "%u question(s) to admin %s had no answer: asked again at the next connection", gone, tag);
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* the questions (rule 47)                                                                         */
/* ---------------------------------------------------------------------------------------------- */

static inline Links_Asked *links_asked_of(Links *l, const uint8_t admin[KEY_SIZE], const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < l->asked_count; i++) {
        if (memcmp(l->asked[i].key, key, KEY_SIZE) == 0 && memcmp(l->asked[i].admin, admin, KEY_SIZE) == 0) {
            return &l->asked[i];
        }
    }
    return NULL;
}

typedef struct {
    Links *links;
    const uint8_t *admin;
    const uint8_t *self; /* NULL when toxcore does not give it */
} Links_Skip;

/* Not asked: our own key, a key linked already, and a key asked of this admin: its question waits, or its
 * answer is kept. */
static inline bool links_skip(const uint8_t *key, void *ctx)
{
    const Links_Skip *s = ctx;
    return (s->self && memcmp(key, s->self, KEY_SIZE) == 0) || links_member_linked(s->links, key) ||
           links_asked_of(s->links, s->admin, key) != NULL;
}

/* Where one more question goes: past LINKS_ASKED, in place of the oldest answer kept; while every one waits,
 * nowhere (LINKS_ASKED). */
static inline size_t links_asked_room(const Links *l)
{
    if (l->asked_count < LINKS_ASKED) {
        return l->asked_count;
    }
    size_t oldest = LINKS_ASKED;
    for (size_t i = 0; i < l->asked_count; i++) {
        if (l->asked[i].answer != LINKS_WAITS && (oldest == LINKS_ASKED || l->asked[i].seq < l->asked[oldest].seq)) {
            oldest = i;
        }
    }
    return oldest;
}

static inline void links_ask(Links *l, Links_Contact *c, uint64_t now)
{
    if (!l->ops->is_admin(l->ops->ctx, c->key)) {
        c->idle = true;
        return;
    }
    uint8_t chat[KEY_SIZE];
    uint8_t self[KEY_SIZE];
    if (!l->ops->chat_id(l->ops->ctx, chat)) {
        return;
    }
    const bool have_self = l->ops->self_key(l->ops->ctx, self);
    const size_t n = l->ops->members(l->ops->ctx, l->keys, LINKS_MEMBERS);
    for (size_t i = 0; i < n; i++) {
        memcpy(l->listed[i].key, l->keys[i], KEY_SIZE);
        l->listed[i].joined_at = links_joined(l, l->keys[i]);
    }
    Links_Skip skip = {l, c->key, have_self ? self : NULL};
    const long next = mod_question_next(l->listed, n, links_skip, &skip);
    if (next < 0) {
        c->idle = true;
        return;
    }
    char tag[KEY_TAG_LEN + 1];
    key_tag(c->key, tag);
    c->next_question_ms = now + MOD_QUESTION_SECONDS * UINT64_C(1000);
    const size_t at = links_asked_room(l);
    if (at == LINKS_ASKED) {
        links_detail(l, "%d questions wait for an answer already: admin %s is asked later", LINKS_ASKED, tag);
        return;
    }
    uint8_t subject[MOD_SUBJECT_SIZE];
    mod_subject(chat, l->listed[next].key, subject);
    uint8_t packet[MOD_MEMBER_PROOF_SIZE];
    mod_member_proof_packet(packet, MOD_WHY_QUESTION, subject);
    if (!l->ops->send_contact(l->ops->ctx, c->key, packet, sizeof packet)) {
        links_detail(l, "a question to admin %s was not sent: asked again in %d s", tag, MOD_QUESTION_SECONDS);
        return;
    }
    if (at == l->asked_count) {
        l->asked_count++;
    }
    Links_Asked *room = &l->asked[at];
    memcpy(room->admin, c->key, KEY_SIZE);
    memcpy(room->key, l->listed[next].key, KEY_SIZE);
    memcpy(room->subject, subject, MOD_SUBJECT_SIZE);
    room->answer = LINKS_WAITS;
    room->seq = ++l->asked_seq;
    l->hour.questions++;
}

/* ---------------------------------------------------------------------------------------------- */
/* answers, and our own answer (rules 47 to 49, and section 5 of member proof)                     */
/* ---------------------------------------------------------------------------------------------- */

/* A yes: the admin's link is this key (rule 48). A key that joined before the key linked now, while toxcore
 * lists that one, is an older key of the admin: the link stays (rule 49). */
static inline void links_yes(Links *l, const uint8_t admin[KEY_SIZE], const uint8_t member[KEY_SIZE])
{
    char tag[KEY_TAG_LEN + 1];
    char key[KEY_TAG_LEN + 1];
    key_tag(admin, tag);
    key_tag(member, key);
    Links_Line *line = links_line_of_admin(l, admin);
    if (line && memcmp(line->member, member, KEY_SIZE) == 0) {
        links_due(l, member);
        return;
    }
    if (line) {
        uint32_t peer_id;
        int role;
        if (l->ops->find(l->ops->ctx, line->member, &peer_id, &role) &&
            links_joined(l, member) < links_joined(l, line->member)) {
            links_detail(l, "admin %s said yes about %s, which joined before the key linked now: the link stays", tag,
                         key);
            return;
        }
        char old[KEY_TAG_LEN + 1];
        key_tag(line->member, old);
        links_log(l, "the link of admin %s moves from %s to %s; %s keeps its role", tag, old, key, old);
    } else if (l->line_count == LINKS_ADMINS) {
        links_log(l, "no room for the link of admin %s: %d links already", tag, LINKS_ADMINS);
        return;
    } else {
        line = &l->lines[l->line_count++];
        memcpy(line->admin, admin, KEY_SIZE);
        links_log(l, "linked admin %s to %s", tag, key);
    }
    memcpy(line->member, member, KEY_SIZE);
    line->gave = false;
    links_write(l);
    links_due(l, member);
}

/* Section 5: yes for our own key in our group, no for any other, at once over the same connection; at most
 * 30 answers to a contact in any 60 s, and a question past that dropped. */
static inline void links_answer(Links *l, const uint8_t contact[KEY_SIZE], const uint8_t subject[MOD_SUBJECT_SIZE])
{
    char tag[KEY_TAG_LEN + 1];
    key_tag(contact, tag);
    Links_Contact *c = links_contact_of(l, contact, true);
    if (!c) {
        l->hour.not_answered++;
        links_detail(l, "a question of %s not answered: %d contacts are kept already", tag, LINKS_ADMINS);
        return;
    }
    uint8_t chat[KEY_SIZE];
    uint8_t self[KEY_SIZE];
    if (!l->ops->chat_id(l->ops->ctx, chat) || !l->ops->self_key(l->ops->ctx, self)) {
        l->hour.not_answered++;
        links_detail(l, "a question of %s not answered: the group is not known yet", tag);
        return;
    }
    const uint64_t now = l->ops->mono_ms(l->ops->ctx);
    if (!mod_proof_answer_may(&c->answers, now)) {
        l->hour.not_answered++;
        links_detail(l, "a question of %s not answered: 30 answers in the last minute", tag);
        return;
    }
    const bool yes =
        mod_member_proof_yes(subject, (const uint8_t (*)[KEY_SIZE])&chat, (const uint8_t (*)[KEY_SIZE])&self, 1);
    uint8_t packet[MOD_MEMBER_PROOF_SIZE];
    mod_member_proof_packet(packet, yes ? MOD_WHY_YES : MOD_WHY_NO, subject);
    if (!l->ops->send_contact(l->ops->ctx, contact, packet, sizeof packet)) {
        l->hour.not_answered++;
        links_detail(l, "an answer to %s was not sent", tag);
        return;
    }
    /* Each answer that goes is counted, and only those. */
    mod_proof_answer_take(&c->answers, now);
    l->hour.answered++;
}

/* ---------------------------------------------------------------------------------------------- */
/* the founder's word and the roles asked (rules 50, 53 and 57)                                    */
/* ---------------------------------------------------------------------------------------------- */

/* Rule 50: the founder's word to each admin online whose word of this connection is still to go, from the
 * main loop: 01, as a contact that is no admin gets none (the founder takes an admin off only at its start,
 * with their contact). A word that toxcore does not send, or one while the group is not known, goes again
 * LINKS_WORD_SECONDS later. */
static inline void links_words(Links *l, uint64_t now)
{
    for (size_t i = 0; i < l->contact_count; i++) {
        Links_Contact *c = &l->contacts[i];
        if (!c->online || !c->word_due || now < c->word_next_ms) {
            continue;
        }
        if (!l->ops->is_admin(l->ops->ctx, c->key)) {
            c->word_due = false;
            continue;
        }
        uint8_t chat[KEY_SIZE];
        if (!l->ops->chat_id(l->ops->ctx, chat)) {
            c->word_next_ms = now + LINKS_WORD_SECONDS * UINT64_C(1000);
            continue;
        }
        uint8_t word[MOD_WORD_SIZE];
        mod_word_packet(word, chat, 1);
        if (!l->ops->send_contact(l->ops->ctx, c->key, word, sizeof word)) {
            char tag[KEY_TAG_LEN + 1];
            key_tag(c->key, tag);
            c->word_next_ms = now + LINKS_WORD_SECONDS * UINT64_C(1000);
            l->hour.words_not_sent++;
            links_detail(l, "the founder's word to admin %s was not sent: again in %d s", tag, LINKS_WORD_SECONDS);
            continue;
        }
        c->word_due = false;
        l->hour.words++;
    }
}

/* Rule 53: a role asked by why 07, from toxcore's callback. Every why 07 of a contact is counted, and the
 * roles that it asked in the minute before go with the ask to the main loop, where the role is set. A
 * contact past the contacts kept, or an ask past LINKS_ROLE_ASKS that wait, is dropped with no answer. */
static inline bool links_role_asked(Links *l, const uint8_t contact[KEY_SIZE], const Mod_Proof *ask)
{
    char tag[KEY_TAG_LEN + 1];
    key_tag(contact, tag);
    Links_Contact *c = links_contact_of(l, contact, true);
    if (!c) {
        l->hour.roles_dropped++;
        links_detail(l, "a role asked by %s dropped: %d contacts are kept already", tag, LINKS_ADMINS);
        return true;
    }
    const uint64_t now = l->ops->mono_ms(l->ops->ctx);
    unsigned earlier = 0;
    for (size_t k = 0; k < c->roles_count; k++) {
        earlier += now - c->roles_ms[(c->roles_oldest + k) % MOD_ROLE_ASKS_PER_MINUTE] < LINKS_ROLE_WINDOW_MS;
    }
    if (c->roles_count < MOD_ROLE_ASKS_PER_MINUTE) {
        c->roles_ms[(c->roles_oldest + c->roles_count++) % MOD_ROLE_ASKS_PER_MINUTE] = now;
    } else {
        c->roles_ms[c->roles_oldest] = now;
        c->roles_oldest = (c->roles_oldest + 1) % MOD_ROLE_ASKS_PER_MINUTE;
    }
    if (l->role_count == LINKS_ROLE_ASKS) {
        l->hour.roles_dropped++;
        links_detail(l, "a role asked by %s dropped: %d roles asked wait already", tag, LINKS_ROLE_ASKS);
        return true;
    }
    Links_Role_Ask *r = &l->roles[l->role_count++];
    memcpy(r->contact, contact, KEY_SIZE);
    memcpy(r->chat_id, ask->chat_id, KEY_SIZE);
    memcpy(r->member, ask->member, KEY_SIZE);
    r->role = ask->role;
    r->nonce = ask->nonce;
    r->earlier = earlier;
    l->hour.roles_asked++;
    return true;
}

static inline const char *links_result_name(uint8_t result)
{
    switch (result) {
        case MOD_RESULT_DONE: return "done";
        case MOD_RESULT_NOT_IN_GROUP: return "not in the group now";
        case MOD_RESULT_NOT_ALLOWED: return "not allowed";
        case MOD_RESULT_ALREADY: return "the role is theirs already";
        case MOD_RESULT_REFUSED: return "toxcore refused";
        case MOD_RESULT_NOT_ADMIN: return "not an admin";
        default: return "too many asks";
    }
}

/* Rules 53 and 57: one role asked, checked in the order of rule 53, set as a command sets it, and answered
 * by why 08 with its nonce. */
static inline void links_run_role(Links *l, const Links_Role_Ask *r)
{
    char tag[KEY_TAG_LEN + 1];
    char key[KEY_TAG_LEN + 1];
    char what[24];
    key_tag(r->contact, tag);
    key_tag(r->member, key);
    if (r->role == MOD_ROLE_MODERATOR || r->role == MOD_ROLE_USER) {
        snprintf(what, sizeof what, "%s", r->role == MOD_ROLE_MODERATOR ? "a moderator" : "a member");
    } else {
        snprintf(what, sizeof what, "of role %u", (unsigned)r->role);
    }
    uint8_t chat[KEY_SIZE];
    uint8_t self[KEY_SIZE];
    const bool from_admin = l->ops->is_admin(l->ops->ctx, r->contact);
    const bool our_group = l->ops->chat_id(l->ops->ctx, chat) && memcmp(chat, r->chat_id, KEY_SIZE) == 0;
    uint32_t peer_id = 0;
    int target = MOD_ROLE_NONE;
    if (l->ops->self_key(l->ops->ctx, self) && memcmp(self, r->member, KEY_SIZE) == 0) {
        target = MOD_ROLE_FOUNDER;
    } else if (!l->ops->find(l->ops->ctx, r->member, &peer_id, &target)) {
        target = MOD_ROLE_NONE;
    }
    uint8_t result = mod_role_ask(r->earlier, from_admin, our_group, r->role, target, false);
    /* Rule 53: never making a key banned here a moderator, after the checks before it and before 03. */
    const bool banned = (result == MOD_RESULT_DONE || result == MOD_RESULT_ALREADY) &&
                        r->role == MOD_ROLE_MODERATOR && l->ops->banned(l->ops->ctx, r->member);
    if (banned) {
        result = MOD_RESULT_NOT_ALLOWED;
    }
    if (result == MOD_RESULT_DONE) {
        if (l->ops->set_role(l->ops->ctx, peer_id, r->role)) {
            /* As a command sets a role: off the muted keys, as /mod and /unmute take a key off them, and the
             * founder's own, not the link's (rules 48 and 49). */
            l->ops->unmute(l->ops->ctx, r->member);
            links_log(l, "admin %s asked: %s made %s", tag, key, what);
            links_role_set(l, r->member, r->role);
            l->hour.roles_set++;
        } else {
            result = mod_role_ask(r->earlier, from_admin, our_group, r->role, target, true);
        }
    }
    if (result != MOD_RESULT_DONE) {
        l->hour.roles_not_set++;
        links_detail(l, "admin %s asked to make %s %s: %s%s", tag, key, what, links_result_name(result),
                     banned ? ", banned here" : "");
    }
    uint8_t packet[MOD_RESULT_SIZE];
    mod_result_packet(packet, r->nonce, result);
    if (!l->ops->send_contact(l->ops->ctx, r->contact, packet, sizeof packet)) {
        l->hour.results_not_sent++;
        links_detail(l, "the answer to admin %s was not sent: it said %s", tag, links_result_name(result));
    }
}

/* Rules 53 and 57: the roles asked, in the order they came, from the main loop. */
static inline void links_run_roles(Links *l)
{
    for (size_t i = 0; i < l->role_count; i++) {
        links_run_role(l, &l->roles[i]);
    }
    l->role_count = 0;
}

/* Packet 162 from a contact: whether it is a question or an answer of member proof (why 03 to 05), or a role
 * asked (why 07). A yes or a no counts only as the answer to a question that waits for that very contact. */
static inline bool links_packet(Links *l, const uint8_t contact[KEY_SIZE], const uint8_t *data, size_t len)
{
    uint8_t why;
    uint8_t subject[MOD_SUBJECT_SIZE];
    if (!mod_read_member_proof(data, len, &why, subject)) {
        Mod_Proof ask;
        if (mod_read_proof(data, len, &ask) == MOD_READ_OK && ask.why == MOD_WHY_ROLE) {
            return links_role_asked(l, contact, &ask);
        }
        return false;
    }
    if (why == MOD_WHY_QUESTION) {
        links_answer(l, contact, subject);
        return true;
    }
    Links_Asked *q = NULL;
    for (size_t i = 0; i < l->asked_count && !q; i++) {
        if (l->asked[i].answer == LINKS_WAITS && memcmp(l->asked[i].admin, contact, KEY_SIZE) == 0 &&
            memcmp(l->asked[i].subject, subject, MOD_SUBJECT_SIZE) == 0) {
            q = &l->asked[i];
        }
    }
    if (!q) {
        char tag[KEY_TAG_LEN + 1];
        key_tag(contact, tag);
        l->hour.dropped++;
        links_detail(l, "an answer of %s that no question waits for: dropped", tag);
        return true;
    }
    if (why == MOD_WHY_NO) {
        q->answer = LINKS_NO;
        l->hour.no++;
        return true;
    }
    q->answer = LINKS_YES;
    l->hour.yes++;
    uint8_t member[KEY_SIZE];
    memcpy(member, q->key, KEY_SIZE);
    links_yes(l, contact, member);
    return true;
}

/* ---------------------------------------------------------------------------------------------- */
/* the main loop                                                                                   */
/* ---------------------------------------------------------------------------------------------- */

/* From the main loop: the roles that wait, in the order they came (rules 48 and 49), the roles asked (rule 53),
 * the founder's word to each admin whose word is still to go (rule 50), then a question to each admin whose
 * turn it is (rule 47). */
static inline void links_tick(Links *l)
{
    while (l->due_count > 0) {
        uint8_t key[KEY_SIZE];
        memcpy(key, l->due[0], KEY_SIZE);
        memmove(&l->due[0], &l->due[1], (l->due_count - 1) * sizeof l->due[0]);
        l->due_count--;
        links_run_due(l, key);
    }
    links_run_roles(l);
    const uint64_t now = l->ops->mono_ms(l->ops->ctx);
    links_words(l, now);
    for (size_t i = 0; i < l->contact_count; i++) {
        Links_Contact *c = &l->contacts[i];
        if (c->online && !c->idle && now >= c->next_question_ms) {
            links_ask(l, c, now);
        }
    }
}

/* The hour's counts in one line, then new counts and lines again. */
static inline void links_hour(Links *l)
{
    const Links_Counts *c = &l->hour;
    links_log(l,
              "links, last hour: questions %u, yes %u, no %u, without an answer %u (asked again at the next "
              "connection), made moderator %u, made member %u, answers %u, not answered %u, answers dropped %u; "
              "links %zu",
              c->questions, c->yes, c->no, c->unanswered, c->made_moderator, c->made_member, c->answered,
              c->not_answered, c->dropped, l->line_count);
    links_log(l,
              "the founder's word and the roles asked, last hour: words %u, not sent %u; roles asked %u, set %u, "
              "not set %u, answers not sent %u, dropped %u",
              c->words, c->words_not_sent, c->roles_asked, c->roles_set, c->roles_not_set, c->results_not_sent,
              c->roles_dropped);
    memset(&l->hour, 0, sizeof l->hour);
    l->logged = 0;
}

#endif /* KHANDAQ_COMMUNITY_LINKS_H */
