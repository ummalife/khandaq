/*
 * The rules of a group's moderation (docs/GROUP-MODERATION.md, GRP-33) that the founder of Khandaq
 * Community keeps: the packets 02 6F and 02 70 and packet 162 why 06 to 08 (sections 4 and 10.4), the
 * entries and which of two is newer (section 3), the state at a join, the asks, the answers and their
 * rates, and a banned peer that joins (section 5), the founder's questions to its admins (rule 47) and
 * its answer to why 07 (rules 53 and 57).
 *
 * Pure: no Tox instance, no clock and no file; the caller gives the time. community_moderation_test.c
 * runs every family of tools/groups/group_moderation_vectors.json that is the founder's. Static inline,
 * as the helpers of community_common.h are, so that a tool that calls none carries no copy of them.
 *
 * Roles are toxcore's numbers, with MOD_ROLE_NONE for a key that toxcore does not list. Every number
 * on the wire is big-endian.
 */

#ifndef KHANDAQ_COMMUNITY_MODERATION_H
#define KHANDAQ_COMMUNITY_MODERATION_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include <sodium.h>

#include "community_common.h"

/* ---------------------------------------------------------------------------------------------- */
/* the contract's numbers                                                                          */
/* ---------------------------------------------------------------------------------------------- */

#define MOD_MAGIC_BYTES        0x66, 0x77, 0x88, 0x11, 0x34, 0x35
#define MOD_MAGIC_SIZE         6
#define MOD_VERSION            0x02
#define MOD_PKT_ENTRIES        0x6F
#define MOD_PKT_STATE          0x70
#define MOD_HEAD_SIZE          10
#define MOD_ENTRY_SIZE         74
#define MOD_ENTRIES_PER_PACKET 18
#define MOD_ENTRIES_PACKET_MAX (MOD_HEAD_SIZE + MOD_ENTRY_SIZE * MOD_ENTRIES_PER_PACKET)
#define MOD_STATE_SIZE         43
#define MOD_FLAG_CHANGE        0x01
#define MOD_FLAG_LAST          0x02
#define MOD_DIGEST_LABEL       "KQ moderation 1"
#define MOD_DIGEST_SIZE        32
#define MOD_ANCHOR_SIZE        32

#define MOD_CLOCK_SLACK_SECONDS        300
#define MOD_LIMIT_REGISTERS            512
#define MOD_LIMIT_DELETIONS            256
#define MOD_HELD_MAX                   (MOD_LIMIT_REGISTERS + MOD_LIMIT_DELETIONS)
#define MOD_JOIN_DELAY_SECONDS         5
#define MOD_JOIN_JITTER_SECONDS        6
#define MOD_ASK_WAIT_SECONDS           10
#define MOD_ASKS_PER_JOIN              3
#define MOD_ANSWER_PEER_SECONDS        60
#define MOD_ANSWERS_PER_MINUTE         10
#define MOD_FOUNDER_ANSWERS_PER_MINUTE 60
#define MOD_FOUNDER_REMOVE_SECONDS     3
#define MOD_REMOVE_DELAY_SECONDS       5
#define MOD_REMOVE_JITTER_SECONDS      4

/* Packet 162 (DESIGN-group-member-proof.md section 2): why 06 to 08 are the founder's (section 10.4). */
#define MOD_PROOF_PREFIX_BYTES   0xA2, 0x4B, 0x51, 0x01
#define MOD_PROOF_PREFIX_SIZE    4
#define MOD_WORD_SIZE            38
#define MOD_ROLE_ASK_SIZE        74
#define MOD_RESULT_SIZE          10
#define MOD_QUESTION_SECONDS     3
#define MOD_WORD_CHECK_SECONDS   10
#define MOD_ROLE_ANSWER_SECONDS  10
#define MOD_ROLE_ASKS_PER_MINUTE 10

enum { MOD_BAN = 1, MOD_UNBAN = 2, MOD_PURGE = 3, MOD_DELETION = 4 };
enum { MOD_ANCHOR_NONE = 0, MOD_ANCHOR_TEXT = 1, MOD_ANCHOR_FILE = 2 };
enum { MOD_STATE_STATE = 1, MOD_STATE_ASK = 2 };
enum { MOD_WHY_WORD = 0x06, MOD_WHY_ROLE = 0x07, MOD_WHY_RESULT = 0x08 };
enum {
    MOD_ROLE_NONE = -1,
    MOD_ROLE_FOUNDER = 0,
    MOD_ROLE_MODERATOR = 1,
    MOD_ROLE_USER = 2,
    MOD_ROLE_OBSERVER = 3,
};

/* The result of why 08 (rule 57). */
enum {
    MOD_RESULT_DONE = 0,
    MOD_RESULT_NOT_IN_GROUP = 1,
    MOD_RESULT_NOT_ALLOWED = 2,
    MOD_RESULT_ALREADY = 3,
    MOD_RESULT_REFUSED = 4,
    MOD_RESULT_NOT_ADMIN = 5,
    MOD_RESULT_TOO_MANY = 6,
};

/* Why a packet is dropped or an entry passed over (rules 18, 20 and 58): the first check that fails. */
typedef enum {
    MOD_READ_OK = 0,
    MOD_READ_NOT_THIS_PACKET,
    MOD_READ_LENGTH,
    MOD_READ_COUNT,
    MOD_READ_KIND,
    MOD_READ_KEY,
    MOD_READ_TIME,
    MOD_READ_ANCHOR,
    MOD_READ_ADMIN,
} Mod_Read;

static inline const char *mod_read_name(Mod_Read why)
{
    switch (why) {
        case MOD_READ_OK: return "";
        case MOD_READ_NOT_THIS_PACKET: return "notThisPacket";
        case MOD_READ_LENGTH: return "length";
        case MOD_READ_COUNT: return "count";
        case MOD_READ_KIND: return "kind";
        case MOD_READ_KEY: return "key";
        case MOD_READ_TIME: return "time";
        case MOD_READ_ANCHOR: return "anchor";
        case MOD_READ_ADMIN: return "admin";
    }
    return "?";
}

static inline bool mod_is_manager(int role)
{
    return role == MOD_ROLE_FOUNDER || role == MOD_ROLE_MODERATOR;
}

/* What a rule that is not written yet says, once for each rule. */
static inline void mod_not_here(int rule)
{
    static bool said[100];
    if (rule >= 0 && rule < 100 && !said[rule]) {
        said[rule] = true;
        fprintf(stderr, "rule %d is not here yet\n", rule);
    }
}

/* ---------------------------------------------------------------------------------------------- */
/* an entry: 74 bytes, kind u8, key [32], at u64, anchor kind u8, anchor [32]                      */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    uint8_t raw[MOD_ENTRY_SIZE];
} Mod_Entry;

static inline void put_u64_be(uint8_t *p, uint64_t v)
{
    for (int i = 7; i >= 0; i--) {
        p[i] = (uint8_t)v;
        v >>= 8;
    }
}

static inline uint64_t get_u64_be(const uint8_t *p)
{
    uint64_t v = 0;
    for (int i = 0; i < 8; i++) {
        v = v << 8 | p[i];
    }
    return v;
}

static inline uint8_t mod_entry_kind(const Mod_Entry *e)
{
    return e->raw[0];
}

static inline const uint8_t *mod_entry_key(const Mod_Entry *e)
{
    return e->raw + 1;
}

static inline uint64_t mod_entry_at(const Mod_Entry *e)
{
    return get_u64_be(e->raw + 33);
}

static inline uint8_t mod_entry_anchor_kind(const Mod_Entry *e)
{
    return e->raw[41];
}

static inline const uint8_t *mod_entry_anchor(const Mod_Entry *e)
{
    return e->raw + 42;
}

/* An entry from its fields; a NULL anchor is 32 zero bytes. */
static inline void mod_entry_make(Mod_Entry *e, uint8_t kind, const uint8_t key[KEY_SIZE], uint64_t at,
                                  uint8_t anchor_kind, const uint8_t *anchor)
{
    e->raw[0] = kind;
    memcpy(e->raw + 1, key, KEY_SIZE);
    put_u64_be(e->raw + 33, at);
    e->raw[41] = anchor_kind;
    if (anchor) {
        memcpy(e->raw + 42, anchor, MOD_ANCHOR_SIZE);
    } else {
        memset(e->raw + 42, 0, MOD_ANCHOR_SIZE);
    }
}

static inline int mod_entry_compare(const void *a, const void *b)
{
    return memcmp(((const Mod_Entry *)a)->raw, ((const Mod_Entry *)b)->raw, MOD_ENTRY_SIZE);
}

/* Rules 18 and 20: an entry that reads, or the first of its checks that fails. */
static inline Mod_Read mod_read_entry(const uint8_t raw[MOD_ENTRY_SIZE])
{
    (void)raw;
    mod_not_here(20);
    return MOD_READ_KIND;
}

/* ---------------------------------------------------------------------------------------------- */
/* the packets (section 4 and section 10.4)                                                        */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    bool change;
    bool last;
    size_t count;
    /* Each entry as it reads, or passed over with why (passed[i] other than MOD_READ_OK). */
    Mod_Entry entries[MOD_ENTRIES_PER_PACKET];
    Mod_Read passed[MOD_ENTRIES_PER_PACKET];
} Mod_Entries_Read;

/* Rule 17: 02 6F with these flags and at most 18 entries: its size, or 0 for more entries. */
static inline size_t mod_entries_packet(uint8_t out[MOD_ENTRIES_PACKET_MAX], uint8_t flags, const Mod_Entry *entries,
                                        size_t count)
{
    (void)out;
    (void)flags;
    (void)entries;
    (void)count;
    mod_not_here(17);
    return 0;
}

/* Rules 17 and 20: a 02 6F as its bits and its entries, or why it is dropped. */
static inline Mod_Read mod_read_entries(const uint8_t *data, size_t len, Mod_Entries_Read *out)
{
    (void)data;
    (void)len;
    memset(out, 0, sizeof *out);
    mod_not_here(20);
    return MOD_READ_NOT_THIS_PACKET;
}

typedef struct {
    uint8_t kind;
    uint16_t count;
    uint8_t digest[MOD_DIGEST_SIZE];
} Mod_State;

/* Rule 21: 02 70 of this kind, count and digest. */
static inline void mod_state_packet(uint8_t out[MOD_STATE_SIZE], uint8_t kind, uint16_t count,
                                    const uint8_t digest[MOD_DIGEST_SIZE])
{
    (void)kind;
    (void)count;
    (void)digest;
    memset(out, 0, MOD_STATE_SIZE);
    mod_not_here(21);
}

/* Rules 21 and 20: a 02 70 as its kind, its count and its digest, or why it is dropped. */
static inline Mod_Read mod_read_state(const uint8_t *data, size_t len, Mod_State *out)
{
    (void)data;
    (void)len;
    memset(out, 0, sizeof *out);
    mod_not_here(20);
    return MOD_READ_NOT_THIS_PACKET;
}

typedef struct {
    uint8_t why;
    uint8_t chat_id[KEY_SIZE];
    uint8_t admin;              /* why 06 */
    uint8_t member[KEY_SIZE];   /* why 07 */
    uint8_t role;               /* why 07 */
    uint32_t nonce;             /* why 07 and 08 */
    uint8_t value;              /* why 08, as it came */
    uint8_t result;             /* why 08, as it is read: any value past 06 is 04 */
} Mod_Proof;

/* Rule 57: why 06, why 07 and why 08 of these fields. */
static inline void mod_word_packet(uint8_t out[MOD_WORD_SIZE], const uint8_t chat_id[KEY_SIZE], uint8_t admin)
{
    (void)chat_id;
    (void)admin;
    memset(out, 0, MOD_WORD_SIZE);
    mod_not_here(57);
}

static inline void mod_role_ask_packet(uint8_t out[MOD_ROLE_ASK_SIZE], const uint8_t chat_id[KEY_SIZE],
                                       const uint8_t member[KEY_SIZE], uint8_t role, uint32_t nonce)
{
    (void)chat_id;
    (void)member;
    (void)role;
    (void)nonce;
    memset(out, 0, MOD_ROLE_ASK_SIZE);
    mod_not_here(57);
}

static inline void mod_result_packet(uint8_t out[MOD_RESULT_SIZE], uint32_t nonce, uint8_t result)
{
    (void)nonce;
    (void)result;
    memset(out, 0, MOD_RESULT_SIZE);
    mod_not_here(57);
}

/* Rules 57 and 58: packet 162 why 06, 07 or 08 as its fields, or why it is dropped. */
static inline Mod_Read mod_read_proof(const uint8_t *data, size_t len, Mod_Proof *out)
{
    (void)data;
    (void)len;
    memset(out, 0, sizeof *out);
    mod_not_here(58);
    return MOD_READ_NOT_THIS_PACKET;
}

/* ---------------------------------------------------------------------------------------------- */
/* what the founder holds (section 3)                                                              */
/* ---------------------------------------------------------------------------------------------- */

/* The entries of one group: 512 of ban, unban and purge, 256 deletions (rule 16), each in its slot
 * (rule 12): a key's register (ban or unban), a key's purge, a key's deletion of one anchor. About
 * 57 KB: keep it off the stack. */
typedef struct {
    Mod_Entry registers[MOD_LIMIT_REGISTERS + 1];
    size_t register_count;
    Mod_Entry deletions[MOD_LIMIT_DELETIONS + 1];
    size_t deletion_count;
} Mod_Store;

typedef enum {
    MOD_OFFER_TAKEN,
    MOD_OFFER_SAME,
    MOD_OFFER_OLDER,
    MOD_OFFER_LIMIT,
} Mod_Offer;

static inline void mod_store_init(Mod_Store *store)
{
    store->register_count = 0;
    store->deletion_count = 0;
}

static inline size_t mod_store_count(const Mod_Store *store)
{
    return store->register_count + store->deletion_count;
}

/* Rules 12 and 16: an entry that passed every other check of rule 14 goes into its slot when it is
 * newer than what the slot holds; past a limit the entry that rule 16 keeps least goes, and is given
 * in *gone (with *has_gone) unless it is the one that came, which is MOD_OFFER_LIMIT. */
static inline Mod_Offer mod_store_offer(Mod_Store *store, const Mod_Entry *entry, Mod_Entry *gone, bool *has_gone)
{
    (void)store;
    (void)entry;
    (void)gone;
    *has_gone = false;
    mod_not_here(12);
    return MOD_OFFER_OLDER;
}

/* Every entry held, in ascending order of its bytes; out holds MOD_HELD_MAX. */
static inline size_t mod_store_entries(const Mod_Store *store, Mod_Entry *out)
{
    size_t n = 0;
    for (size_t i = 0; i < store->register_count; i++) {
        out[n++] = store->registers[i];
    }
    for (size_t i = 0; i < store->deletion_count; i++) {
        out[n++] = store->deletions[i];
    }
    qsort(out, n, sizeof *out, mod_entry_compare);
    return n;
}

/* The ban or unban that a key's register holds, or NULL. */
static inline const Mod_Entry *mod_store_register(const Mod_Store *store, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < store->register_count; i++) {
        const Mod_Entry *e = &store->registers[i];
        const uint8_t kind = mod_entry_kind(e);
        if ((kind == MOD_BAN || kind == MOD_UNBAN) && memcmp(mod_entry_key(e), key, KEY_SIZE) == 0) {
            return e;
        }
    }
    return NULL;
}

/* The purge that a key holds, or NULL. */
static inline const Mod_Entry *mod_store_purge(const Mod_Store *store, const uint8_t key[KEY_SIZE])
{
    for (size_t i = 0; i < store->register_count; i++) {
        const Mod_Entry *e = &store->registers[i];
        if (mod_entry_kind(e) == MOD_PURGE && memcmp(mod_entry_key(e), key, KEY_SIZE) == 0) {
            return e;
        }
    }
    return NULL;
}

static inline bool mod_store_banned(const Mod_Store *store, const uint8_t key[KEY_SIZE])
{
    const Mod_Entry *e = mod_store_register(store, key);
    return e != NULL && mod_entry_kind(e) == MOD_BAN;
}

/* Rule 44: the bans held, the newest first, and of two at the same second the smaller key first; out
 * holds MOD_LIMIT_REGISTERS. */
static inline size_t mod_store_bans(const Mod_Store *store, Mod_Entry *out)
{
    (void)store;
    (void)out;
    mod_not_here(44);
    return 0;
}

/* Rule 19: SHA-256 over the label and the entries, given in ascending order of their bytes. */
static inline void mod_digest(const Mod_Entry *sorted, size_t count, uint8_t out[MOD_DIGEST_SIZE])
{
    (void)sorted;
    (void)count;
    memset(out, 0, MOD_DIGEST_SIZE);
    mod_not_here(19);
}

typedef enum {
    MOD_TAKE_TAKEN,
    MOD_TAKE_SAME,
    MOD_TAKE_OLDER,
    MOD_TAKE_LIMIT,
    MOD_TAKE_DROPPED,
    MOD_TAKE_PASSED_OVER,
} Mod_Take_Outcome;

typedef struct {
    Mod_Take_Outcome outcome;
    /* For dropped: "role", "future", "self", "founder" or "moderator"; for passed over, the check of
     * rule 20 that failed; else "". */
    const char *reason;
    bool has_gone;
    Mod_Entry gone;
} Mod_Taken;

/* Rule 14, in its order, for one entry from a sender of a role about a key of a role, at now (s). */
static inline Mod_Taken mod_take(int sender_role, const uint8_t sender_key[KEY_SIZE], int target_role,
                                 const uint8_t raw[MOD_ENTRY_SIZE], uint64_t now, Mod_Store *store)
{
    Mod_Taken taken;
    (void)sender_role;
    (void)sender_key;
    (void)target_role;
    (void)raw;
    (void)now;
    (void)store;
    memset(&taken, 0, sizeof taken);
    taken.outcome = MOD_TAKE_DROPPED;
    taken.reason = "rule 14 is not here yet";
    mod_not_here(14);
    return taken;
}

/* Rule 13: the `at` a writer sets; held_at is the `at` of what the key's slot holds, 0 for nothing. */
static inline uint64_t mod_write_at(uint8_t kind, uint64_t held_at, uint64_t now)
{
    (void)kind;
    (void)held_at;
    (void)now;
    mod_not_here(13);
    return 0;
}

/* ---------------------------------------------------------------------------------------------- */
/* how the entries travel (section 5)                                                              */
/* ---------------------------------------------------------------------------------------------- */

/* Rule 24: a manager that holds an entry sends the state to a peer that joins and is no observer. */
static inline bool mod_sends_state(int our_role, size_t held, int peer_role)
{
    (void)our_role;
    (void)held;
    (void)peer_role;
    mod_not_here(24);
    return false;
}

/* A state as a joiner compares it: its count, then its digest. */
#define MOD_STATE_NAME_SIZE (2 + MOD_DIGEST_SIZE)

static inline void mod_state_name(uint16_t count, const uint8_t digest[MOD_DIGEST_SIZE],
                                  uint8_t out[MOD_STATE_NAME_SIZE])
{
    out[0] = (uint8_t)(count >> 8);
    out[1] = (uint8_t)count;
    memcpy(out + 2, digest, MOD_DIGEST_SIZE);
}

/* Rule 25, the asks of a joiner for one join of its own: at most three, one at a time, to the managers
 * whose states differ, in the order the states came, each compared with what is held when its turn
 * comes. A later state of a manager replaces its earlier one and goes last. A queue past its room drops
 * its oldest state. */
#define MOD_ASK_QUEUE 256

typedef struct {
    uint8_t peer[KEY_SIZE];
    uint8_t state[MOD_STATE_NAME_SIZE];
} Mod_Ask_State;

typedef struct {
    Mod_Ask_State queue[MOD_ASK_QUEUE];
    size_t count;
    int left;
    bool waiting;
    uint8_t waiting_peer[KEY_SIZE];
} Mod_Asks;

/* Our own join: three asks again, nothing waits. */
static inline void mod_asks_joined(Mod_Asks *asks)
{
    asks->count = 0;
    asks->left = MOD_ASKS_PER_JOIN;
    asks->waiting = false;
}

/* A state from a peer of a role; a manager's is kept to be asked in its turn. */
static inline void mod_asks_state_came(Mod_Asks *asks, const uint8_t peer[KEY_SIZE], int role,
                                       const uint8_t state[MOD_STATE_NAME_SIZE])
{
    (void)asks;
    (void)peer;
    (void)role;
    (void)state;
    mod_not_here(25);
}

/* The manager to ask now, given what is held now, in *peer; false while an ask waits, once three went,
 * or when no state left differs. The one given waits for its answer. */
static inline bool mod_asks_next(Mod_Asks *asks, const uint8_t current[MOD_STATE_NAME_SIZE], uint8_t peer[KEY_SIZE])
{
    (void)asks;
    (void)current;
    (void)peer;
    mod_not_here(25);
    return false;
}

/* The answer of the peer asked ended with its last packet, or its 10 s ran out. */
static inline void mod_asks_ended(Mod_Asks *asks, const uint8_t peer[KEY_SIZE])
{
    (void)asks;
    (void)peer;
    mod_not_here(25);
}

/* Whether the answer of this peer is the one an ask waits for. */
static inline bool mod_asks_waiting(const Mod_Asks *asks, const uint8_t peer[KEY_SIZE])
{
    return asks->waiting && memcmp(asks->waiting_peer, peer, KEY_SIZE) == 0;
}

/* Rule 27: the answers within their rates, 10 a minute, 60 for the founder of Khandaq Community, and
 * one a minute to each peer; an ask that holds what we hold is not answered. Only an ask answered
 * counts. */
typedef struct {
    uint8_t peer[KEY_SIZE];
    uint64_t at_ms;
} Mod_Answered;

typedef struct {
    size_t limit;
    size_t count;
    Mod_Answered answered[MOD_FOUNDER_ANSWERS_PER_MINUTE];
} Mod_Answer_Pace;

static inline void mod_pace_init(Mod_Answer_Pace *pace, bool community_founder)
{
    pace->limit = community_founder ? MOD_FOUNDER_ANSWERS_PER_MINUTE : MOD_ANSWERS_PER_MINUTE;
    pace->count = 0;
}

static inline bool mod_pace_answer(Mod_Answer_Pace *pace, int our_role, const uint8_t peer[KEY_SIZE], uint64_t now_ms,
                                   bool same)
{
    (void)pace;
    (void)our_role;
    (void)peer;
    (void)now_ms;
    (void)same;
    mod_not_here(27);
    return false;
}

/* Rule 27: an answer is every entry held, in ascending order of its bytes, 18 to a packet, the last with
 * bit 1; nothing held is one packet of no entry. */
static inline size_t mod_answer_packet_count(size_t held)
{
    (void)held;
    mod_not_here(27);
    return 0;
}

/* Packet `part` of the answer of these entries, in ascending order of their bytes: its size. */
static inline size_t mod_answer_packet(const Mod_Entry *sorted, size_t held, size_t part,
                                       uint8_t out[MOD_ENTRIES_PACKET_MAX])
{
    (void)sorted;
    (void)held;
    (void)part;
    (void)out;
    mod_not_here(27);
    return 0;
}

/* Rule 28: at the join of a banned member or observer, a manager sends the ban at the join and again
 * right before the removal, which comes after so many seconds and a draw of up to the jitter. */
typedef struct {
    unsigned after_seconds;
    unsigned jitter_seconds;
} Mod_Ban_Join;

static inline bool mod_ban_join(int our_role, bool banned, int peer_role, Mod_Ban_Join *out)
{
    (void)our_role;
    (void)banned;
    (void)peer_role;
    memset(out, 0, sizeof *out);
    mod_not_here(28);
    return false;
}

/* ---------------------------------------------------------------------------------------------- */
/* the founder of Khandaq Community (section 10)                                                   */
/* ---------------------------------------------------------------------------------------------- */

typedef struct {
    uint8_t key[KEY_SIZE];
    int64_t joined_at;
} Mod_Member_Join;

/* Rule 47: the member to ask an admin's device about now: the newest join first, of two at the same
 * second the smaller key, none that `skip` names (our own key, a key linked, a no, a key asked). The
 * index, or -1 for none. One question goes every MOD_QUESTION_SECONDS. */
static inline long mod_question_next(const Mod_Member_Join *members, size_t count,
                                     bool (*skip)(const uint8_t *, void *), void *ctx)
{
    (void)members;
    (void)count;
    (void)skip;
    (void)ctx;
    mod_not_here(47);
    return -1;
}

/* Rules 53 and 57, in their order: the founder's answer to why 07 for a role of `role` asked about a
 * member whose role is target_role (MOD_ROLE_NONE when toxcore does not list them), after
 * earlier_in_minute why 07 from that contact in the last minute. Called with toxcore_refuses false
 * before toxcore is asked, it says whether to ask it. */
static inline uint8_t mod_role_ask(unsigned earlier_in_minute, bool from_admin, bool our_group, uint8_t role,
                                   int target_role, bool toxcore_refuses)
{
    (void)earlier_in_minute;
    (void)from_admin;
    (void)our_group;
    (void)role;
    (void)target_role;
    (void)toxcore_refuses;
    mod_not_here(53);
    return MOD_RESULT_REFUSED;
}

#endif /* KHANDAQ_COMMUNITY_MODERATION_H */
