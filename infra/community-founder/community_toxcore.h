/*
 * What the founder reads of toxcore that tox.h does not give: toxcore's own list of the moderators of its group
 * (group_moderation.h), which its save keeps. The founder writes moderators.txt from it at a start without the
 * file (docs/GROUP-MODERATION.md rule 54). This reads toxcore's own headers, those of the copy that build.sh
 * compiles, so a toxcore update in the pod gets this file reviewed with the patches.
 *
 * toxcore lists a moderator by the signature half of their key (MOD_LIST_ENTRY_SIZE), and gives a member's key
 * (tox_group_peer_get_public_key) as the encryption half, which it makes from the signature half
 * (create_extended_keypair). The keys of moderators.txt are made the same way.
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

#endif
