package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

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
    /** The key and the person's ID of the desktop's rows: airgroup_test's key, airmodel_test's ID with its check. */
    private static final String DESKTOP_KEY = "8F2A41C07D3B9E6152A4F0C8B7D3E9A1C2F4B6D8E0A1C3E5F7B9D1F3A5C7E9B1";
    private static final String PERSON_ID = "56A1ADE4B65B86BCD51CC73E2CD4E542179F4795"
                                            + "9FE3E0E21B4B0ACDADE51855D34D34D37CB5";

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

    /** {@code hex} as a Chinese or Japanese keyboard types it: U+FF10 for 0, U+FF21 (U+FF41 in lower case) for A. */
    private static String fullWidth(final String hex, final boolean lower)
    {
        final StringBuilder wide = new StringBuilder(hex.length());
        for (final char c : hex.toCharArray())
        {
            wide.append(c <= '9' ? (char) (0xFF10 + (c - '0')) : (char) ((lower ? 0xFF41 : 0xFF21) + (c - 'A')));
        }
        return wide.toString();
    }

    /** {@code text} in groups of four characters with {@code between} between them. */
    private static String groups(final String text, final String between)
    {
        final StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < text.length(); i += 4)
        {
            grouped.append(i == 0 ? "" : between).append(text, i, Math.min(i + 4, text.length()));
        }
        return grouped.toString();
    }

    /** {@code text} in lines of four groups, a space between the groups and {@code lineBreak} between the lines. */
    private static String lines(final String text, final String lineBreak)
    {
        final StringBuilder lined = new StringBuilder();
        for (int i = 0; i < text.length(); i += 16)
        {
            final String line = text.substring(i, Math.min(i + 16, text.length()));
            lined.append(i == 0 ? "" : lineBreak).append(groups(line, " "));
        }
        return lined.toString();
    }

    private static String inserted(final String text, final int at, final char character)
    {
        return text.substring(0, at) + character + text.substring(at);
    }

    /** A row read otherwise, said with what it gave; null when it gave what it must. */
    private static String readOtherwise(final String tag, final String text, final AirGroupKeyVerdict.Kind kind,
                                        final String key, final int typed)
    {
        final AirGroupKeyVerdict verdict = of(text);
        if (verdict.kind == kind && (key == null ? verdict.key == null : key.equals(verdict.key))
            && verdict.typed == typed)
        {
            return null;
        }
        return tag + ": " + verdict.kind + " " + verdict.key + " " + verdict.typed;
    }

    /**
     * KHANDAQ (GRP-30): the texts the desktop read otherwise until it read the key field by the branches of
     * {@link AirGroupKeyVerdict#of} (its 34 rows "desktop: ..." of airgroup_test theKeyFieldReadsATextAsBothPhonesDo,
     * the same texts here and in iOS's AirGroupModelTests), each with its verdict here: a text with more than hex in
     * it and no link of a group of today or of a person is not a key, nor is a key with an invisible character in it
     * or before it, and only the two prefixes of a group's legacy link come off; a person's link is a person's
     * wherever it stands, and one with a wrong check is not a key; full-width letters and digits are the ordinary ones
     * and spaces of every kind come off. Every row is read before the test says which gave what they must not.
     */
    @Test
    public void the_texts_the_desktop_read_otherwise_have_the_verdicts_of_the_phones()
    {
        final AirGroupKeyVerdict.Kind notKey = AirGroupKeyVerdict.Kind.NOT_KEY;
        final AirGroupKeyVerdict.Kind person = AirGroupKeyVerdict.Kind.PERSON_ID;
        final AirGroupKeyVerdict.Kind ok = AirGroupKeyVerdict.Kind.OK;
        final String key = DESKTOP_KEY;
        final String wrongCheck = PERSON_ID.substring(0, 75) + "6";
        final List<String> wrong = new ArrayList<>();
        final List<String> tags = new ArrayList<>();
        final Object[][] rows = {
            {"a key in a sentence", "the key: " + key + ", join us", notKey, null, 0},
            {"a key in groups in a sentence", "the key: " + groups(key, " ") + ", join us", notKey, null, 0},
            {"a key and a full stop", key + ".", notKey, null, 0},
            {"an ID in a sentence", "my ID: " + PERSON_ID, notKey, null, 0},
            {"an ID in groups in a sentence", "my ID: " + groups(PERSON_ID, " "), notKey, null, 0},
            {"a zero-width non-joiner in a key", inserted(key, 32, '\u200C'), notKey, null, 0},
            {"a zero-width joiner in a key", inserted(key, 32, '\u200D'), notKey, null, 0},
            {"a word joiner in a key", inserted(key, 32, '\u2060'), notKey, null, 0},
            {"a byte order mark in a key", inserted(key, 32, '\uFEFF'), notKey, null, 0},
            {"a soft hyphen in a key", inserted(key, 32, '\u00AD'), notKey, null, 0},
            {"a byte order mark before a key", inserted(key, 0, '\uFEFF'), notKey, null, 0},
            {"tox: and a key", "tox:" + key, notKey, null, 0},
            {"TOX:// and a key", "TOX://" + key, notKey, null, 0},
            {"khandaq: and a key", "khandaq:" + key, notKey, null, 0},
            {"KHANDAQ:// and a key", "KHANDAQ://" + key, notKey, null, 0},
            {"tox-id: and a key", "tox-id:" + key, notKey, null, 0},
            {"toxid: and a key", "toxid:" + key, notKey, null, 0},
            {"tox-id: and an ID", "tox-id:" + PERSON_ID, notKey, null, 0},
            {"toxid: and an ID", "toxid:" + PERSON_ID, notKey, null, 0},
            {"khandaq: and an ID", "khandaq:" + PERSON_ID, notKey, null, 0},
            {"tox: and an ID in a sentence", "my id tox:" + PERSON_ID + " thanks", person, null, 0},
            {"TOX:// and an ID", "TOX://" + PERSON_ID, person, null, 0},
            {"tox: and an ID of a wrong check", "tox:" + wrongCheck, notKey, null, 0},
            {"full width in lower case", fullWidth(key, true), ok, key, 0},
            {"full width in groups of ideographic spaces", groups(fullWidth(key, false), "\u3000"), ok, key, 0},
            {"the start of a key in full width", fullWidth(key.substring(0, 9), false), AirGroupKeyVerdict.Kind.PARTIAL,
             null, 9},
            {"groups of no-break spaces", groups(key, "\u00A0"), ok, key, 0},
            {"groups of narrow no-break spaces", groups(key, "\u202F"), ok, key, 0},
            {"groups of tabs", groups(key, "\t"), ok, key, 0},
            {"lines of CR LF", lines(key, "\r\n"), ok, key, 0},
            {"groups of line separators", groups(key, "\u2028"), ok, key, 0},
            {"groups of paragraph separators", groups(key, "\u2029"), ok, key, 0},
            {"xyz", "xyz", notKey, null, 0},
            {"x after the start of a key", groups(key.substring(0, 8), " ") + "x", notKey, null, 0},
        };
        for (final Object[] row : rows)
        {
            tags.add((String) row[0]);
            final String said = readOtherwise((String) row[0], (String) row[1], (AirGroupKeyVerdict.Kind) row[2],
                                              (String) row[3], (Integer) row[4]);
            if (said != null)
            {
                wrong.add(said);
            }
        }
        assertEquals(34, tags.size());
        assertEquals(34, new HashSet<>(tags).size());
        assertEquals(Collections.emptyList(), wrong);
    }

    /**
     * KHANDAQ (parity GRP-30, docs/LINKS.md section 6): the spacing of a key is Unicode's White_Space, as iOS
     * (whitespacesAndNewlines) and the desktop take it: the next line, U+0085, is spacing.
     */
    @Test
    public void a_next_line_between_the_groups_is_spacing_as_on_ios_and_the_desktop()
    {
        assertEquals("the key in groups of four", KEY, of(groups(KEY, "\u0085")).joinKey());
        assertEquals("the key and a next line after it", KEY, of(KEY + "\u0085").joinKey());
    }

    /** The separators of files, groups, records and units, U+001C to U+001F, are no spacing there. */
    @Test
    public void a_separator_of_files_groups_records_or_units_is_no_spacing()
    {
        for (char c = '\u001C'; c <= '\u001F'; c++)
        {
            assertEquals(Integer.toHexString(c), AirGroupKeyVerdict.Kind.NOT_KEY, of(inserted(KEY, 32, c)).kind);
        }
    }

    /**
     * The guard: every other White_Space of docs/LINKS.md section 6 was spacing already; a circled digit stays the
     * digit it stands for (NFKC), as on the desktop, where iOS reads none.
     */
    @Test
    public void the_other_spaces_of_unicode_were_spacing_already_and_a_circled_digit_stays_a_digit()
    {
        final String others = "\t\n\u000B\f\r \u00A0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008"
                              + "\u2009\u200A\u2028\u2029\u202F\u205F\u3000";
        for (final char c : others.toCharArray())
        {
            assertEquals(Integer.toHexString(c), KEY, of(groups(KEY, String.valueOf(c))).joinKey());
        }
        final AirGroupKeyVerdict circled = of("\u2460\u2461\u2462");
        assertEquals(AirGroupKeyVerdict.Kind.PARTIAL, circled.kind);
        assertEquals(3, circled.typed);
    }
}
