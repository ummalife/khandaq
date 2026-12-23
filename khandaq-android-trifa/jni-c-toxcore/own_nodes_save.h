/*
 * KHANDAQ (task 45, NET-08, docs/NETWORK.md rule 55): under Only my nodes the client hands toxcore its save without
 * the DHT nodes (section 2), the TCP relays (section 10) and the onion path nodes (section 11) of the last run, which
 * toxcore goes to as its loop starts, before any pass: they may be built-in nodes. Every other section stays as it is
 * and in its order. A save that is not as toxcore writes it (its cookies, a section longer than what is left, bytes
 * after the last section) stays whole: dropping bytes of a save that cannot be read could lose the identity.
 *
 * toxcore's layout (Messenger.c, state.c): 4 zero bytes and the global cookie, then sections of a 4-byte length and
 * a 4-byte word whose low half is the type and whose high half is the inner cookie, all little-endian; the section
 * END closes it. The cases are tools/own-nodes/own_nodes_vectors.json "saves" (test/own_nodes_save_test.c).
 */
#ifndef KHANDAQ_OWN_NODES_SAVE_H
#define KHANDAQ_OWN_NODES_SAVE_H

#include <stddef.h>
#include <stdint.h>
#include <string.h>

#define KHANDAQ_SAVE_COOKIE 0x15ED1B1Fu
#define KHANDAQ_SAVE_SECTION_COOKIE 0x01CEu
#define KHANDAQ_SAVE_SECTION_END 255u

static uint32_t khandaq_save_u32(const uint8_t *p)
{
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}

static int khandaq_save_section_dropped(uint32_t type)
{
    return type == 2u || type == 10u || type == 11u;
}

/*
 * Walks the sections of save[0, length): 1 when it is as toxcore writes it, else 0. With keep_only set, also moves
 * every section to keep, END and what follows it, to the front of save, and puts their length in *kept.
 */
static int khandaq_save_walk(uint8_t *save, size_t length, int keep_only, size_t *kept)
{
    size_t at = 8;
    size_t out = 8;

    while (length - at >= 8)
    {
        const uint32_t section_length = khandaq_save_u32(save + at);
        const uint32_t word = khandaq_save_u32(save + at + 4);

        if ((size_t)(length - at - 8) < (size_t)section_length || (word >> 16) != KHANDAQ_SAVE_SECTION_COOKIE)
        {
            return 0;
        }

        if ((word & 0xFFFFu) == KHANDAQ_SAVE_SECTION_END)
        {
            if (keep_only)
            {
                memmove(save + out, save + at, length - at);
                *kept = out + (length - at);
            }

            return 1;
        }

        const size_t end = at + 8 + (size_t)section_length;

        if (keep_only && !khandaq_save_section_dropped(word & 0xFFFFu))
        {
            memmove(save + out, save + at, end - at);
            out += end - at;
        }

        at = end;
    }

    if (at != length)
    {
        return 0;
    }

    if (keep_only)
    {
        *kept = out;
    }

    return 1;
}

/*
 * The length of the save without its nodes of the last run, the save rewritten in place; or length, the save
 * untouched, when it is not as toxcore writes it. *read: 1 when it was read, else 0.
 */
static size_t khandaq_save_without_nodes(uint8_t *save, size_t length, int *read)
{
    size_t kept = length;

    *read = 0;

    if (save == NULL || length < 8 || khandaq_save_u32(save) != 0u || khandaq_save_u32(save + 4) != KHANDAQ_SAVE_COOKIE)
    {
        return length;
    }

    /* Read it whole first: nothing is moved in a save that turns out not to be one. */
    if (!khandaq_save_walk(save, length, 0, &kept))
    {
        return length;
    }

    khandaq_save_walk(save, length, 1, &kept);
    *read = 1;
    return kept;
}

#endif
