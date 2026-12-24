/*
 * The rules of a group's moderation (docs/GROUP-MODERATION.md, GRP-33) that the founder of Khandaq
 * Community keeps: the packets 02 6F and 02 70 and packet 162 why 06 to 08 (sections 4 and 10.4), the
 * entries and which of two is newer (section 3), the state at a join, the asks, the answers and their
 * rates, and a banned peer that joins (section 5), the founder's questions to its admins (rule 47) and
 * its answer to why 07 (rules 53 and 57); and packet 162 why 03 to 05, the question of member proof and
 * its answers (DESIGN-group-member-proof.md sections 2 and 5), by which the founder links an admin to
 * their key in the group (rule 46) and answers a question about its own key (rule 51).
 *
 * Pure: no Tox instance, no clock and no file; the caller gives the time. community_moderation_test.c
 * runs every family of tools/groups/group_moderation_vectors.json and of
 * tools/group-contacts/member_proof_vectors.json that is the founder's. Static inline, as the helpers
 * of community_common.h are, so that a tool that calls none carries no copy of them.
 *
 * Roles are toxcore's numbers, with MOD_ROLE_NONE for a key that toxcore does not list. Every number
 * on the wire is big-endian.
 */

#ifndef KHANDAQ_COMMUNITY_MODERATION_H
#define KHANDAQ_COMMUNITY_MODERATION_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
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

/* Packet 162 why 03 to 05 (DESIGN-group-member-proof.md sections 2 and 5). */
#define MOD_SUBJECT_LABEL          "KQ member proof 1"
#define MOD_SUBJECT_SIZE           32
#define MOD_MEMBER_PROOF_SIZE      37
#define MOD_PROOF_ANSWER_WINDOW_MS 60000
#define MOD_PROOF_ANSWER_LIMIT     30

enum { MOD_BAN = 1, MOD_UNBAN = 2, MOD_PURGE = 3, MOD_DELETION = 4 };
enum { MOD_ANCHOR_NONE = 0, MOD_ANCHOR_TEXT = 1, MOD_ANCHOR_FILE = 2 };
enum { MOD_STATE_STATE = 1, MOD_STATE_ASK = 2 };
enum { MOD_WHY_QUESTION = 0x03, MOD_WHY_YES = 0x04, MOD_WHY_NO = 0x05 };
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

static inline bool mod_all_zero(const uint8_t *p, size_t len)
{
    uint8_t any = 0;
    for (size_t i = 0; i < len; i++) {
        any |= p[i];
    }
    return any == 0;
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
    const uint8_t kind = raw[0];
    if (kind < MOD_BAN || kind > MOD_DELETION) {
        return MOD_READ_KIND;
    }
    if (mod_all_zero(raw + 1, KEY_SIZE)) {
        return MOD_READ_KEY;
    }
    if (get_u64_be(raw + 33) == 0) {
        return MOD_READ_TIME;
    }
    const uint8_t anchor_kind = raw[41];
    const uint8_t *anchor = raw + 42;
    bool good;
    if (kind != MOD_DELETION) {
        good = anchor_kind == MOD_ANCHOR_NONE && mod_all_zero(anchor, MOD_ANCHOR_SIZE);
    } else if (anchor_kind == MOD_ANCHOR_TEXT) {
        /* A text's id is four bytes, then 28 zero bytes. */
        good = !mod_all_zero(anchor, 4) && mod_all_zero(anchor + 4, MOD_ANCHOR_SIZE - 4);
    } else if (anchor_kind == MOD_ANCHOR_FILE) {
        good = !mod_all_zero(anchor, MOD_ANCHOR_SIZE);
    } else {
        good = false;
    }
    return good ? MOD_READ_OK : MOD_READ_ANCHOR;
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

static inline void mod_put_head(uint8_t *out, uint8_t packet_id)
{
    static const uint8_t magic[] = {MOD_MAGIC_BYTES};
    memcpy(out, magic, MOD_MAGIC_SIZE);
    out[6] = MOD_VERSION;
    out[7] = packet_id;
}

/* Whether the packet starts with the magic, the version and this id. */
static inline bool mod_is_head(const uint8_t *data, size_t len, uint8_t packet_id)
{
    static const uint8_t magic[] = {MOD_MAGIC_BYTES};
    return len >= 8 && memcmp(data, magic, MOD_MAGIC_SIZE) == 0 && data[6] == MOD_VERSION && data[7] == packet_id;
}

/* Rule 17: 02 6F with these flags and at most 18 entries: its size, or 0 for more entries. */
static inline size_t mod_entries_packet(uint8_t out[MOD_ENTRIES_PACKET_MAX], uint8_t flags, const Mod_Entry *entries,
                                        size_t count)
{
    if (count > MOD_ENTRIES_PER_PACKET) {
        return 0;
    }
    mod_put_head(out, MOD_PKT_ENTRIES);
    out[8] = flags;
    out[9] = (uint8_t)count;
    for (size_t i = 0; i < count; i++) {
        memcpy(out + MOD_HEAD_SIZE + MOD_ENTRY_SIZE * i, entries[i].raw, MOD_ENTRY_SIZE);
    }
    return MOD_HEAD_SIZE + MOD_ENTRY_SIZE * count;
}

/* Rules 17 and 20: a 02 6F as its bits and its entries, or why it is dropped. */
static inline Mod_Read mod_read_entries(const uint8_t *data, size_t len, Mod_Entries_Read *out)
{
    memset(out, 0, sizeof *out);
    if (!mod_is_head(data, len, MOD_PKT_ENTRIES)) {
        return MOD_READ_NOT_THIS_PACKET;
    }
    if (len < MOD_HEAD_SIZE) {
        return MOD_READ_LENGTH;
    }
    const uint8_t flags = data[8];
    const size_t count = data[9];
    if (count > MOD_ENTRIES_PER_PACKET) {
        return MOD_READ_COUNT;
    }
    if (len != MOD_HEAD_SIZE + MOD_ENTRY_SIZE * count) {
        return MOD_READ_LENGTH;
    }
    out->change = (flags & MOD_FLAG_CHANGE) != 0;
    out->last = (flags & MOD_FLAG_LAST) != 0;
    out->count = count;
    for (size_t i = 0; i < count; i++) {
        memcpy(out->entries[i].raw, data + MOD_HEAD_SIZE + MOD_ENTRY_SIZE * i, MOD_ENTRY_SIZE);
        out->passed[i] = mod_read_entry(out->entries[i].raw);
    }
    return MOD_READ_OK;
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
    mod_put_head(out, MOD_PKT_STATE);
    out[8] = kind;
    out[9] = (uint8_t)(count >> 8);
    out[10] = (uint8_t)count;
    memcpy(out + 11, digest, MOD_DIGEST_SIZE);
}

/* Rules 21 and 20: a 02 70 as its kind, its count and its digest, or why it is dropped. */
static inline Mod_Read mod_read_state(const uint8_t *data, size_t len, Mod_State *out)
{
    memset(out, 0, sizeof *out);
    if (!mod_is_head(data, len, MOD_PKT_STATE)) {
        return MOD_READ_NOT_THIS_PACKET;
    }
    if (len != MOD_STATE_SIZE) {
        return MOD_READ_LENGTH;
    }
    const uint8_t kind = data[8];
    if (kind != MOD_STATE_STATE && kind != MOD_STATE_ASK) {
        return MOD_READ_KIND;
    }
    out->kind = kind;
    out->count = (uint16_t)(data[9] << 8 | data[10]);
    memcpy(out->digest, data + 11, MOD_DIGEST_SIZE);
    return MOD_READ_OK;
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

static inline void mod_put_proof_head(uint8_t *out, uint8_t why_byte)
{
    static const uint8_t prefix[] = {MOD_PROOF_PREFIX_BYTES};
    memcpy(out, prefix, MOD_PROOF_PREFIX_SIZE);
    out[MOD_PROOF_PREFIX_SIZE] = why_byte;
}

/* Rule 57: why 06, why 07 and why 08 of these fields. */
static inline void mod_word_packet(uint8_t out[MOD_WORD_SIZE], const uint8_t chat_id[KEY_SIZE], uint8_t admin)
{
    mod_put_proof_head(out, MOD_WHY_WORD);
    memcpy(out + 5, chat_id, KEY_SIZE);
    out[37] = admin;
}

static inline void mod_role_ask_packet(uint8_t out[MOD_ROLE_ASK_SIZE], const uint8_t chat_id[KEY_SIZE],
                                       const uint8_t member[KEY_SIZE], uint8_t role, uint32_t nonce)
{
    mod_put_proof_head(out, MOD_WHY_ROLE);
    memcpy(out + 5, chat_id, KEY_SIZE);
    memcpy(out + 37, member, KEY_SIZE);
    out[69] = role;
    put_u32_be(out + 70, nonce);
}

static inline void mod_result_packet(uint8_t out[MOD_RESULT_SIZE], uint32_t nonce, uint8_t result)
{
    mod_put_proof_head(out, MOD_WHY_RESULT);
    put_u32_be(out + 5, nonce);
    out[9] = result;
}

/* Rules 57 and 58: packet 162 why 06, 07 or 08 as its fields, or why it is dropped. */
static inline Mod_Read mod_read_proof(const uint8_t *data, size_t len, Mod_Proof *out)
{
    static const uint8_t prefix[] = {MOD_PROOF_PREFIX_BYTES};
    memset(out, 0, sizeof *out);
    if (len < MOD_PROOF_PREFIX_SIZE + 1 || memcmp(data, prefix, MOD_PROOF_PREFIX_SIZE) != 0) {
        return MOD_READ_NOT_THIS_PACKET;
    }
    const uint8_t why_byte = data[MOD_PROOF_PREFIX_SIZE];
    size_t size;
    switch (why_byte) {
        case MOD_WHY_WORD: size = MOD_WORD_SIZE; break;
        case MOD_WHY_ROLE: size = MOD_ROLE_ASK_SIZE; break;
        case MOD_WHY_RESULT: size = MOD_RESULT_SIZE; break;
        default: return MOD_READ_NOT_THIS_PACKET;
    }
    if (len != size) {
        return MOD_READ_LENGTH;
    }
    if (why_byte == MOD_WHY_WORD) {
        if (data[37] > 1) {
            return MOD_READ_ADMIN;
        }
        memcpy(out->chat_id, data + 5, KEY_SIZE);
        out->admin = data[37];
    } else if (why_byte == MOD_WHY_ROLE) {
        memcpy(out->chat_id, data + 5, KEY_SIZE);
        memcpy(out->member, data + 37, KEY_SIZE);
        out->role = data[69];
        out->nonce = get_u32_be(data + 70);
    } else {
        out->nonce = get_u32_be(data + 5);
        out->value = data[9];
        out->result = data[9] <= MOD_RESULT_TOO_MANY ? data[9] : MOD_RESULT_REFUSED;
    }
    out->why = why_byte;
    return MOD_READ_OK;
}

/* ---------------------------------------------------------------------------------------------- */
/* member proof: packet 162 why 03 to 05 (DESIGN-group-member-proof.md sections 2 and 5)           */
/* ---------------------------------------------------------------------------------------------- */

/* The subject of a question: SHA-256 over the label, the chat id of the group and the member's key in
 * it, so that a contact who is not that member learns nothing of the group. */
static inline void mod_subject(const uint8_t chat_id[KEY_SIZE], const uint8_t key[KEY_SIZE],
                               uint8_t out[MOD_SUBJECT_SIZE])
{
    crypto_hash_sha256_state hash;
    crypto_hash_sha256_init(&hash);
    crypto_hash_sha256_update(&hash, (const unsigned char *)MOD_SUBJECT_LABEL, sizeof MOD_SUBJECT_LABEL - 1);
    crypto_hash_sha256_update(&hash, chat_id, KEY_SIZE);
    crypto_hash_sha256_update(&hash, key, KEY_SIZE);
    crypto_hash_sha256_final(&hash, out);
}

/* The question (why 03), a yes (04) or a no (05) about a subject. */
static inline void mod_member_proof_packet(uint8_t out[MOD_MEMBER_PROOF_SIZE], uint8_t why_byte,
                                           const uint8_t subject[MOD_SUBJECT_SIZE])
{
    mod_put_proof_head(out, why_byte);
    memcpy(out + 5, subject, MOD_SUBJECT_SIZE);
}

/* Section 2, "Receiving": the why and the subject of a packet 162 of why 03, 04 or 05 and 37 bytes;
 * false for any other bytes, which a reader of member proof drops. */
static inline bool mod_read_member_proof(const uint8_t *data, size_t len, uint8_t *why_byte,
                                         uint8_t subject[MOD_SUBJECT_SIZE])
{
    static const uint8_t prefix[] = {MOD_PROOF_PREFIX_BYTES};
    if (len != MOD_MEMBER_PROOF_SIZE || memcmp(data, prefix, MOD_PROOF_PREFIX_SIZE) != 0) {
        return false;
    }
    const uint8_t why = data[MOD_PROOF_PREFIX_SIZE];
    if (why != MOD_WHY_QUESTION && why != MOD_WHY_YES && why != MOD_WHY_NO) {
        return false;
    }
    *why_byte = why;
    memcpy(subject, data + 5, MOD_SUBJECT_SIZE);
    return true;
}

/* Section 5: yes when the subject is that of a group we hold and a key of ours in it, now or before.
 * The groups and the keys come as count pairs; the founder holds one group, with its one key there. */
static inline bool mod_member_proof_yes(const uint8_t subject[MOD_SUBJECT_SIZE], const uint8_t (*chat_ids)[KEY_SIZE],
                                        const uint8_t (*keys)[KEY_SIZE], size_t count)
{
    for (size_t i = 0; i < count; i++) {
        uint8_t ours[MOD_SUBJECT_SIZE];
        mod_subject(chat_ids[i], keys[i], ours);
        if (memcmp(ours, subject, MOD_SUBJECT_SIZE) == 0) {
            return true;
        }
    }
    return false;
}

/* Section 5: at most MOD_PROOF_ANSWER_LIMIT answers to one contact in any MOD_PROOF_ANSWER_WINDOW_MS.
 * The times of its last answers, the oldest at `oldest`. */
typedef struct {
    uint64_t at_ms[MOD_PROOF_ANSWER_LIMIT];
    size_t count;
    size_t oldest;
} Mod_Proof_Answers;

/* Whether a question of the contact at now_ms may be answered: fewer than MOD_PROOF_ANSWER_LIMIT answers in
 * the last MOD_PROOF_ANSWER_WINDOW_MS. */
static inline bool mod_proof_answer_may(const Mod_Proof_Answers *a, uint64_t now_ms)
{
    return a->count < MOD_PROOF_ANSWER_LIMIT || now_ms - a->at_ms[a->oldest] >= MOD_PROOF_ANSWER_WINDOW_MS;
}

/* Whether a question of the contact at now_ms is answered; an answer given is counted. */
static inline bool mod_proof_answer_take(Mod_Proof_Answers *a, uint64_t now_ms)
{
    if (!mod_proof_answer_may(a, now_ms)) {
        return false;
    }
    if (a->count < MOD_PROOF_ANSWER_LIMIT) {
        a->at_ms[(a->oldest + a->count) % MOD_PROOF_ANSWER_LIMIT] = now_ms;
        a->count++;
        return true;
    }
    a->at_ms[a->oldest] = now_ms;
    a->oldest = (a->oldest + 1) % MOD_PROOF_ANSWER_LIMIT;
    return true;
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

/* Rule 12: whether two entries hold one slot: a key's register (ban or unban), a key's purge, or a key's
 * deletion of one anchor. Anything else is a slot of its key and anchor, as a deletion's; no entry that
 * rule 20 passes over comes here. */
static inline int mod_slot_class(uint8_t kind)
{
    if (kind == MOD_BAN || kind == MOD_UNBAN) {
        return 0;
    }
    return kind == MOD_PURGE ? 1 : 2;
}

static inline bool mod_same_slot(const Mod_Entry *a, const Mod_Entry *b)
{
    const int slot_class = mod_slot_class(mod_entry_kind(a));
    if (slot_class != mod_slot_class(mod_entry_kind(b)) || memcmp(mod_entry_key(a), mod_entry_key(b), KEY_SIZE) != 0) {
        return false;
    }
    return slot_class != 2 || memcmp(a->raw + 41, b->raw + 41, 1 + MOD_ANCHOR_SIZE) == 0;
}

/* Rule 12: whether a is newer than b, which holds its slot: the greater at, and at an equal at the ban. */
static inline bool mod_newer(const Mod_Entry *a, const Mod_Entry *b)
{
    const uint64_t at_a = mod_entry_at(a);
    const uint64_t at_b = mod_entry_at(b);
    if (at_a != at_b) {
        return at_a > at_b;
    }
    return mod_entry_kind(a) == MOD_BAN && mod_entry_kind(b) != MOD_BAN;
}

/* Rule 16: whether a goes before b past a limit: the smaller at, and at an equal at the greater bytes. */
static inline bool mod_goes_before(const Mod_Entry *a, const Mod_Entry *b)
{
    const uint64_t at_a = mod_entry_at(a);
    const uint64_t at_b = mod_entry_at(b);
    if (at_a != at_b) {
        return at_a < at_b;
    }
    return memcmp(a->raw, b->raw, MOD_ENTRY_SIZE) > 0;
}

/* Rules 12 and 16: an entry that passed every other check of rule 14 goes into its slot when it is
 * newer than what the slot holds; past a limit the entry that rule 16 keeps least goes, and is given
 * in *gone (with *has_gone) unless it is the one that came, which is MOD_OFFER_LIMIT. */
static inline Mod_Offer mod_store_offer(Mod_Store *store, const Mod_Entry *entry, Mod_Entry *gone, bool *has_gone)
{
    const bool deletion = mod_entry_kind(entry) == MOD_DELETION;
    Mod_Entry *pool = deletion ? store->deletions : store->registers;
    size_t *count = deletion ? &store->deletion_count : &store->register_count;
    const size_t limit = deletion ? MOD_LIMIT_DELETIONS : MOD_LIMIT_REGISTERS;
    *has_gone = false;
    for (size_t i = 0; i < *count; i++) {
        if (mod_same_slot(&pool[i], entry)) {
            if (mod_newer(entry, &pool[i])) {
                pool[i] = *entry;
                return MOD_OFFER_TAKEN;
            }
            return memcmp(pool[i].raw, entry->raw, MOD_ENTRY_SIZE) == 0 ? MOD_OFFER_SAME : MOD_OFFER_OLDER;
        }
    }
    /* The pool has room for one past its limit. */
    pool[(*count)++] = *entry;
    if (*count <= limit) {
        return MOD_OFFER_TAKEN;
    }
    size_t first = 0;
    for (size_t i = 1; i < *count; i++) {
        if (mod_goes_before(&pool[i], &pool[first])) {
            first = i;
        }
    }
    const Mod_Entry went = pool[first];
    pool[first] = pool[--*count];
    if (memcmp(went.raw, entry->raw, MOD_ENTRY_SIZE) == 0) {
        return MOD_OFFER_LIMIT;
    }
    *gone = went;
    *has_gone = true;
    return MOD_OFFER_TAKEN;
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
static inline int mod_ban_order(const void *a, const void *b)
{
    const Mod_Entry *x = a;
    const Mod_Entry *y = b;
    const uint64_t at_x = mod_entry_at(x);
    const uint64_t at_y = mod_entry_at(y);
    if (at_x != at_y) {
        return at_x > at_y ? -1 : 1;
    }
    return memcmp(mod_entry_key(x), mod_entry_key(y), KEY_SIZE);
}

static inline size_t mod_store_bans(const Mod_Store *store, Mod_Entry *out)
{
    size_t n = 0;
    for (size_t i = 0; i < store->register_count; i++) {
        if (mod_entry_kind(&store->registers[i]) == MOD_BAN) {
            out[n++] = store->registers[i];
        }
    }
    qsort(out, n, sizeof *out, mod_ban_order);
    return n;
}

/* Rule 19: SHA-256 over the label and the entries, given in ascending order of their bytes. */
static inline void mod_digest(const Mod_Entry *sorted, size_t count, uint8_t out[MOD_DIGEST_SIZE])
{
    crypto_hash_sha256_state hash;
    crypto_hash_sha256_init(&hash);
    crypto_hash_sha256_update(&hash, (const unsigned char *)MOD_DIGEST_LABEL, sizeof MOD_DIGEST_LABEL - 1);
    for (size_t i = 0; i < count; i++) {
        crypto_hash_sha256_update(&hash, sorted[i].raw, MOD_ENTRY_SIZE);
    }
    crypto_hash_sha256_final(&hash, out);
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
    memset(&taken, 0, sizeof taken);
    taken.reason = "";
    if (!mod_is_manager(sender_role)) {
        taken.outcome = MOD_TAKE_DROPPED;
        taken.reason = "role";
        return taken;
    }
    const Mod_Read checked = mod_read_entry(raw);
    if (checked != MOD_READ_OK) {
        taken.outcome = MOD_TAKE_PASSED_OVER;
        taken.reason = mod_read_name(checked);
        return taken;
    }
    Mod_Entry entry;
    memcpy(entry.raw, raw, MOD_ENTRY_SIZE);
    const uint64_t at = mod_entry_at(&entry);
    const char *dropped = NULL;
    if (at > now && at - now > MOD_CLOCK_SLACK_SECONDS) {
        dropped = "future";
    } else if (memcmp(mod_entry_key(&entry), sender_key, KEY_SIZE) == 0) {
        dropped = "self";
    } else if (target_role == MOD_ROLE_FOUNDER) {
        dropped = "founder";
    } else if (sender_role == MOD_ROLE_MODERATOR && target_role == MOD_ROLE_MODERATOR) {
        dropped = "moderator";
    }
    if (dropped) {
        taken.outcome = MOD_TAKE_DROPPED;
        taken.reason = dropped;
        return taken;
    }
    switch (mod_store_offer(store, &entry, &taken.gone, &taken.has_gone)) {
        case MOD_OFFER_TAKEN: taken.outcome = MOD_TAKE_TAKEN; break;
        case MOD_OFFER_SAME: taken.outcome = MOD_TAKE_SAME; break;
        case MOD_OFFER_OLDER: taken.outcome = MOD_TAKE_OLDER; break;
        case MOD_OFFER_LIMIT: taken.outcome = MOD_TAKE_LIMIT; break;
    }
    return taken;
}

/* Rule 13: the `at` a writer sets; held_at is the `at` of what the key's slot holds, 0 for nothing. */
static inline uint64_t mod_write_at(uint8_t kind, uint64_t held_at, uint64_t now)
{
    if (kind == MOD_DELETION || held_at == 0) {
        return now;
    }
    return held_at + 1 > now ? held_at + 1 : now;
}

/* ---------------------------------------------------------------------------------------------- */
/* how the entries travel (section 5)                                                              */
/* ---------------------------------------------------------------------------------------------- */

/* Rule 24: a manager that holds an entry sends the state to a peer that joins and is no observer. */
static inline bool mod_sends_state(int our_role, size_t held, int peer_role)
{
    return mod_is_manager(our_role) && held > 0 && peer_role != MOD_ROLE_OBSERVER;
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
    if (!mod_is_manager(role)) {
        return;
    }
    size_t kept = 0;
    for (size_t i = 0; i < asks->count; i++) {
        if (memcmp(asks->queue[i].peer, peer, KEY_SIZE) != 0) {
            asks->queue[kept++] = asks->queue[i];
        }
    }
    if (kept == MOD_ASK_QUEUE) {
        memmove(asks->queue, asks->queue + 1, (MOD_ASK_QUEUE - 1) * sizeof asks->queue[0]);
        kept--;
    }
    memcpy(asks->queue[kept].peer, peer, KEY_SIZE);
    memcpy(asks->queue[kept].state, state, MOD_STATE_NAME_SIZE);
    asks->count = kept + 1;
}

/* Whether the answer of this peer is the one an ask waits for. */
static inline bool mod_asks_waiting(const Mod_Asks *asks, const uint8_t peer[KEY_SIZE])
{
    return asks->waiting && memcmp(asks->waiting_peer, peer, KEY_SIZE) == 0;
}

/* The manager to ask now, given what is held now, in *peer; false while an ask waits, once three went,
 * or when no state left differs. The one given waits for its answer. */
static inline bool mod_asks_next(Mod_Asks *asks, const uint8_t current[MOD_STATE_NAME_SIZE], uint8_t peer[KEY_SIZE])
{
    if (asks->waiting || asks->left <= 0) {
        return false;
    }
    /* A state that is what we hold is not asked, now or later. */
    size_t first = 0;
    while (first < asks->count && memcmp(asks->queue[first].state, current, MOD_STATE_NAME_SIZE) == 0) {
        first++;
    }
    if (first == asks->count) {
        asks->count = 0;
        return false;
    }
    memcpy(peer, asks->queue[first].peer, KEY_SIZE);
    memcpy(asks->waiting_peer, peer, KEY_SIZE);
    asks->waiting = true;
    asks->left--;
    first++;
    memmove(asks->queue, asks->queue + first, (asks->count - first) * sizeof asks->queue[0]);
    asks->count -= first;
    return true;
}

/* The answer of the peer asked ended with its last packet, or its 10 s ran out. */
static inline void mod_asks_ended(Mod_Asks *asks, const uint8_t peer[KEY_SIZE])
{
    if (mod_asks_waiting(asks, peer)) {
        asks->waiting = false;
    }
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
    if (!mod_is_manager(our_role)) {
        return false;
    }
    /* What was answered in the last minute; the clock is monotonic. */
    size_t kept = 0;
    for (size_t i = 0; i < pace->count; i++) {
        if (pace->answered[i].at_ms + MOD_ANSWER_PEER_SECONDS * UINT64_C(1000) > now_ms) {
            pace->answered[kept++] = pace->answered[i];
        }
    }
    pace->count = kept;
    if (same || pace->count >= pace->limit || pace->count >= MOD_FOUNDER_ANSWERS_PER_MINUTE) {
        return false;
    }
    for (size_t i = 0; i < pace->count; i++) {
        if (memcmp(pace->answered[i].peer, peer, KEY_SIZE) == 0) {
            return false;
        }
    }
    memcpy(pace->answered[pace->count].peer, peer, KEY_SIZE);
    pace->answered[pace->count].at_ms = now_ms;
    pace->count++;
    return true;
}

/* Rule 27: an answer is every entry held, in ascending order of its bytes, 18 to a packet, the last with
 * bit 1; nothing held is one packet of no entry. */
static inline size_t mod_answer_packet_count(size_t held)
{
    return held == 0 ? 1 : (held + MOD_ENTRIES_PER_PACKET - 1) / MOD_ENTRIES_PER_PACKET;
}

/* Packet `part` of the answer of these entries, in ascending order of their bytes: its size. */
static inline size_t mod_answer_packet(const Mod_Entry *sorted, size_t held, size_t part,
                                       uint8_t out[MOD_ENTRIES_PACKET_MAX])
{
    const size_t parts = mod_answer_packet_count(held);
    if (part >= parts) {
        return 0;
    }
    const size_t start = part * MOD_ENTRIES_PER_PACKET;
    const size_t n = held - start < MOD_ENTRIES_PER_PACKET ? held - start : MOD_ENTRIES_PER_PACKET;
    return mod_entries_packet(out, part + 1 == parts ? MOD_FLAG_LAST : 0, n > 0 ? sorted + start : sorted, n);
}

/* Rule 28: at the join of a banned member or observer, a manager sends the ban at the join and again
 * right before the removal, which comes after so many seconds and a draw of up to the jitter. */
typedef struct {
    unsigned after_seconds;
    unsigned jitter_seconds;
} Mod_Ban_Join;

static inline bool mod_ban_join(int our_role, bool banned, int peer_role, Mod_Ban_Join *out)
{
    memset(out, 0, sizeof *out);
    if (!mod_is_manager(our_role) || !banned || (peer_role != MOD_ROLE_USER && peer_role != MOD_ROLE_OBSERVER)) {
        return false;
    }
    if (our_role == MOD_ROLE_FOUNDER) {
        out->after_seconds = MOD_FOUNDER_REMOVE_SECONDS;
        out->jitter_seconds = 0;
    } else {
        out->after_seconds = MOD_REMOVE_DELAY_SECONDS;
        out->jitter_seconds = MOD_REMOVE_JITTER_SECONDS;
    }
    return true;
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
    long best = -1;
    for (size_t i = 0; i < count; i++) {
        if (skip(members[i].key, ctx)) {
            continue;
        }
        if (best < 0 || members[i].joined_at > members[best].joined_at ||
            (members[i].joined_at == members[best].joined_at &&
             memcmp(members[i].key, members[best].key, KEY_SIZE) < 0)) {
            best = (long)i;
        }
    }
    return best;
}

/* Rules 53 and 57, in their order: the founder's answer to why 07 for a role of `role` asked about a
 * member whose role is target_role (MOD_ROLE_NONE when toxcore does not list them), after
 * earlier_in_minute why 07 from that contact in the last minute. Called with toxcore_refuses false
 * before toxcore is asked, it says whether to ask it. */
static inline uint8_t mod_role_ask(unsigned earlier_in_minute, bool from_admin, bool our_group, uint8_t role,
                                   int target_role, bool toxcore_refuses)
{
    if (earlier_in_minute >= MOD_ROLE_ASKS_PER_MINUTE) {
        return MOD_RESULT_TOO_MANY;
    }
    if (!from_admin) {
        return MOD_RESULT_NOT_ADMIN;
    }
    if (!our_group || (role != MOD_ROLE_MODERATOR && role != MOD_ROLE_USER)) {
        return MOD_RESULT_NOT_ALLOWED;
    }
    if (target_role == MOD_ROLE_NONE) {
        return MOD_RESULT_NOT_IN_GROUP;
    }
    if (target_role == MOD_ROLE_FOUNDER) {
        return MOD_RESULT_NOT_ALLOWED;
    }
    if (target_role == (int)role) {
        return MOD_RESULT_ALREADY;
    }
    if (toxcore_refuses) {
        return MOD_RESULT_REFUSED;
    }
    return MOD_RESULT_DONE;
}

#endif /* KHANDAQ_COMMUNITY_MODERATION_H */
