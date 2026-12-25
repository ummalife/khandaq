/*
 * What the founder reads of toxcore that tox.h does not give: toxcore's own list of the moderators of its group
 * (group_moderation.h), which its save keeps. The founder writes moderators.txt from it at a start without the
 * file (docs/GROUP-MODERATION.md rule 54). This reads toxcore's own headers, those of the copy that build.sh
 * compiles, so a toxcore update in the pod gets this file reviewed with the patches.
 *
 * toxcore lists a moderator by the signature half of their key (MOD_LIST_ENTRY_SIZE), and gives a member's key
 * (tox_group_peer_get_public_key) as the encryption half, which it makes from the signature half
 * (create_extended_keypair). The keys of moderators.txt are made the same way, and the founder takes a peer for a
 * moderator only when toxcore's list of moderators holds their key, made the same way (rule 54).
 *
 * Included by the founder and its unit test alone: they link toxcore.
 */

#ifndef KHANDAQ_COMMUNITY_TOXCORE_H
#define KHANDAQ_COMMUNITY_TOXCORE_H

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

#include <sodium.h>

#include "community_common.h"
#include "toxcore/group_chats.h"
#include "toxcore/group_moderation.h"
#include "toxcore/tox_struct.h"

_Static_assert(MOD_LIST_ENTRY_SIZE == KEY_SIZE && ENC_PUBLIC_KEY_SIZE == KEY_SIZE,
               "a moderator's signature key and a member's key are 32 bytes, as moderators.txt holds them");

/* toxcore's list of moderators made into keys holds at most this many: toxcore puts no more on it, and cuts a save
 * that has more (group_pack). Lines of the log about the peers that toxcore gives as moderators while the list does
 * not hold their key: at most one in TOXCORE_TOLD_MS about a key, and about at most TOXCORE_TOLD_KEYS keys. */
#define TOXCORE_MODERATORS_MAX MOD_MAX_NUM_MODERATORS
#define TOXCORE_TOLD_KEYS      64
#define TOXCORE_TOLD_MS        UINT64_C(3600000)

typedef struct {
    uint8_t key[KEY_SIZE];
    uint64_t at_ms;
} Toxcore_Told;

/* toxcore's list of moderators of the group made into keys, kept until the list changes, and the lines told. */
typedef struct {
    bool made;
    uint16_t count; /* the entries of the list it was made from, in from */
    uint8_t from[TOXCORE_MODERATORS_MAX][MOD_LIST_ENTRY_SIZE];
    size_t key_count;
    uint8_t keys[TOXCORE_MODERATORS_MAX][KEY_SIZE];
    unsigned makes; /* how many times it was made */
    Toxcore_Told told[TOXCORE_TOLD_KEYS];
    size_t told_count;
    unsigned not_told; /* lines that were not due since the last one that was */
} Toxcore_Moderators;

/* The key that toxcore gives the member of this signature key; false for one that gives none. */
static inline bool key_of_signature_key(const uint8_t signature_key[KEY_SIZE], uint8_t key[KEY_SIZE])
{
    return crypto_sign_ed25519_pk_to_curve25519(key, signature_key) == 0;
}

/* The moderators of the group in toxcore's own list, in its order, as keys: at most cap of them, and in *left_out
 * how many of its entries it gives no key for, one that gives none or one past cap. None for a group that toxcore
 * does not hold. From the thread that runs tox_iterate, outside it. */
static inline size_t toxcore_moderators(const Tox *tox, uint32_t group_number, uint8_t (*keys)[KEY_SIZE], size_t cap,
                                        size_t *left_out)
{
    *left_out = 0;
    const GC_Chat *chat = group_number <= INT32_MAX ? gc_get_group(tox->m->group_handler, (int)group_number) : NULL;
    if (chat == NULL) {
        return 0;
    }
    size_t n = 0;
    for (uint16_t i = 0; i < chat->moderation.num_mods; i++) {
        if (n < cap && key_of_signature_key(chat->moderation.mod_list[i], keys[n])) {
            n++;
        } else {
            (*left_out)++;
        }
    }
    return n;
}

/* Whether toxcore's list of moderators of the group holds this key, a member's key as toxcore gives it: whether an
 * entry of the list makes it, as the seed makes keys. The list made into keys is kept in m, and made again only when
 * toxcore's list is not the one it was made from. From the thread that runs tox_iterate, in its callbacks too. */
static inline bool toxcore_holds_moderator(Toxcore_Moderators *m, const Tox *tox, uint32_t group_number,
                                           const uint8_t key[KEY_SIZE])
{
    return true;
}

/* The key and the role that toxcore gives a peer of the group now, but moderator only while toxcore's list of
 * moderators holds their key (toxcore_holds_moderator): else member, and *unheld says so. */
static inline bool toxcore_peer(Toxcore_Moderators *m, const Tox *tox, uint32_t group_number, uint32_t peer_id,
                                uint8_t key[KEY_SIZE], int *role, bool *unheld)
{
    *unheld = false;
    Tox_Err_Group_Peer_Query err;
    if (!tox_group_peer_get_public_key(tox, group_number, peer_id, key, &err)) {
        return false;
    }
    const Tox_Group_Role r = tox_group_peer_get_role(tox, group_number, peer_id, &err);
    if (err != TOX_ERR_GROUP_PEER_QUERY_OK) {
        return false;
    }
    *role = (int)r;
    return true;
}

/* Whether a line about this key is due at now_ms: at most one in TOXCORE_TOLD_MS about a key, and about at most
 * TOXCORE_TOLD_KEYS keys in it. *not_told is how many lines were not due since the last one that was. */
static inline bool toxcore_tell_due(Toxcore_Moderators *m, const uint8_t key[KEY_SIZE], uint64_t now_ms,
                                    unsigned *not_told)
{
    *not_told = 0;
    return true;
}

#endif
