package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (redesign v2, C02): what the key field of Join a group holds, the rules of iOS's AirGroupKeyVerdict (its
 * AirGroupModelTests' cases): empty, the start of a key with its count, a person's ID of 76, not a key (a letter past F,
 * a key too long), a group already here, a key to join with; the spacing of the groups, a group's link and the
 * full-width characters of a Chinese or Japanese keyboard read as the key.
 */
public class AirGroupKeyVerdictTest
{
    private static final String KEY = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";

    private static AirGroupKeyVerdict of(final String raw)
    {
        return AirGroupKeyVerdict.of(raw, key -> false);
    }

    @Test
    public void each_kind_of_what_is_typed()
    {
        assertEquals(AirGroupKeyVerdict.Kind.EMPTY, of("").kind);
        assertEquals(AirGroupKeyVerdict.Kind.EMPTY, of("   \n").kind);
        final AirGroupKeyVerdict partial = of("0123 4567 89ab");
        assertEquals(AirGroupKeyVerdict.Kind.PARTIAL, partial.kind);
        assertEquals(12, partial.typed);
        assertEquals(AirGroupKeyVerdict.Kind.PERSON_ID, of(KEY + "0123456789AB").kind);
        assertEquals(AirGroupKeyVerdict.Kind.NOT_KEY, of("XYZ").kind);
        assertEquals(AirGroupKeyVerdict.Kind.NOT_KEY, of(KEY + "00").kind);
        final AirGroupKeyVerdict ok = of(KEY.toLowerCase(java.util.Locale.ROOT));
        assertEquals(AirGroupKeyVerdict.Kind.OK, ok.kind);
        assertEquals(KEY, ok.key);
        assertEquals(KEY, ok.joinKey());
    }

    @Test
    public void a_group_already_here_opens_and_is_not_joined_again()
    {
        final AirGroupKeyVerdict member = AirGroupKeyVerdict.of(KEY, KEY::equals);
        assertEquals(AirGroupKeyVerdict.Kind.MEMBER, member.kind);
        assertEquals(KEY, member.key);
        assertNull(member.joinKey());
        assertNull(of("0123").joinKey());
    }

    @Test
    public void spacing_links_and_full_width_characters_read_as_the_key()
    {
        final StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < KEY.length(); i += 4)
        {
            grouped.append(KEY, i, i + 4).append(i % 16 == 12 ? '\n' : ' ');
        }
        assertEquals(KEY, of(grouped.toString()).joinKey());
        assertEquals(KEY, of("khandaq:group:" + KEY).joinKey());
        assertEquals(KEY, of("KHANDAQ://GROUP/" + KEY).joinKey());
        final StringBuilder wide = new StringBuilder();
        for (final char c : KEY.toCharArray())
        {
            // Full-width forms: U+FF10 for 0, U+FF21 for A.
            wide.append(c <= '9' ? (char) (0xFF10 + (c - '0')) : (char) (0xFF21 + (c - 'A')));
        }
        assertEquals(KEY, of(wide.toString()).joinKey());
        assertEquals("", AirGroupKeyVerdict.clean(null));
    }
}
