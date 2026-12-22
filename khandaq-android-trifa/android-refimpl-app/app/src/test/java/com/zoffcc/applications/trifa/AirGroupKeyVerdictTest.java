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

    /**
     * KHANDAQ (task 46): a group's link of today, pasted whole into the field, reads as its key (docs/LINKS.md section
     * 6): its web form with or without the name, its app form, the sentence it was shared in; a person's link says it
     * is a person's; a damaged one is not a key. The links are build-g and build-g-name of tools/links.
     */
    @Test
    public void links_of_today_read_as_the_group_s_key_or_say_a_person_s()
    {
        final String group = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604";
        final String web = "https://khandaq.org/g#1." + group + ".0KHQtdC80YzRjw.D9A2F0";
        assertEquals(group, of(web).joinKey());
        assertEquals(group, of("https://khandaq.org/g#1." + group + ".6ABFC3").joinKey());
        assertEquals(group, of("khandaq://g/1." + group + ".0KHQtdC80YzRjw.D9A2F0").joinKey());
        assertEquals(group, of("Join «Семья» on Khandaq: " + web + "\n").joinKey());
        final AirGroupKeyVerdict member = AirGroupKeyVerdict.of(web, group::equals);
        assertEquals(AirGroupKeyVerdict.Kind.MEMBER, member.kind);
        assertEquals(group, member.key);
        assertNull(member.joinKey());
        assertEquals(AirGroupKeyVerdict.Kind.PERSON_ID,
                     of("https://khandaq.org/u#1.112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00"
                        + "DB16A.AE7226").kind);
        assertEquals(AirGroupKeyVerdict.Kind.NOT_KEY, of("https://khandaq.org/g#1." + group + ".6ABFC4").kind);
        assertEquals(AirGroupKeyVerdict.Kind.NOT_KEY, of("https://example.org/g#1." + group + ".6ABFC3").kind);
    }
}
