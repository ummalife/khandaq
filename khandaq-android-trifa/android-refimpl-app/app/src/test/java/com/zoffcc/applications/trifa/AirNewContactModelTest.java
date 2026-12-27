package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** "New contact" decides before sending: the ruler, the verdict and whether the request may go. */
public class AirNewContactModelTest
{
    /** A whole ID with a correct check (the one the iOS tests use). */
    private static final String ADDRESS = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
    private static final String OWN = "7F3A91C05D2E8B4416A9C3E07D5F2B8164E0A3C9D7B25F1E8A4C6D0B3F9E2A71000000007F3A";
    private static final String KEY = ADDRESS.substring(0, 64);

    @Test
    public void the_field_takes_an_id_in_any_usual_shape()
    {
        assertEquals(ADDRESS, AirNewContactModel.clean(ADDRESS.toLowerCase(Locale.ROOT)));
        assertEquals(ADDRESS, AirNewContactModel.clean("tox:" + ADDRESS));
        assertEquals(ADDRESS, AirNewContactModel.clean("TOX://" + ADDRESS.substring(0, 40) + "\n  " + ADDRESS.substring(40)));
        assertEquals(ADDRESS, AirNewContactModel.clean("​" + AirNewContactModel.grouped(ADDRESS) + "﻿"));
        // A sentence around a whole ID: the ID, not the hex letters of the words.
        assertEquals(ADDRESS, AirNewContactModel.clean("My ID is " + ADDRESS + ", add me"));
        // Anything longer is cut at 76 characters.
        assertEquals(AirNewContactModel.LENGTH, AirNewContactModel.clean(ADDRESS + "ABCD").length());
        assertEquals("1234AB", AirNewContactModel.clean("12 34 ab"));
        assertEquals("", AirNewContactModel.clean(null));
        assertEquals("1234 5678 90", AirNewContactModel.grouped("1234567890"));
        assertEquals("", AirNewContactModel.grouped(""));
    }

    @Test
    public void the_check_is_really_checked()
    {
        assertTrue(AirNewContactModel.checkMatches(ADDRESS));
        final String lastWrong = ADDRESS.substring(0, 75) + (ADDRESS.endsWith("5") ? "6" : "5");
        assertFalse(AirNewContactModel.checkMatches(lastWrong));
        // A typo in the key is caught too: the old field recomputed the check and hid it.
        final char[] characters = ADDRESS.toCharArray();
        characters[10] = characters[10] == 'A' ? 'B' : 'A';
        assertFalse(AirNewContactModel.checkMatches(new String(characters)));
        assertFalse(AirNewContactModel.checkMatches(KEY));
        assertFalse(AirNewContactModel.checkMatches(null));
        assertTrue(AirNewContactModel.checkMatches(OWN.substring(0, 72) + checkFor(OWN.substring(0, 72))));
    }

    @Test
    public void the_verdicts_come_in_their_order()
    {
        assertEquals(AirNewContactModel.Verdict.Kind.EMPTY, verdict("").kind);
        final AirNewContactModel.Verdict partial = verdict(ADDRESS.substring(0, 70));
        assertEquals(AirNewContactModel.Verdict.Kind.PARTIAL, partial.kind);
        assertEquals(6, partial.left);
        assertEquals(13, verdict(KEY.substring(0, 63)).left);
        assertEquals(AirNewContactModel.Verdict.Kind.BAD_CHECK, verdict(ADDRESS.substring(0, 75) + "0").kind);
        final AirNewContactModel.Verdict ok = verdict(ADDRESS);
        assertEquals(AirNewContactModel.Verdict.Kind.OK, ok.kind);
        assertEquals(ADDRESS, ok.address());
        final AirNewContactModel.Verdict contact = verdict(ADDRESS, set(KEY), set(), set());
        assertEquals(AirNewContactModel.Verdict.Kind.CONTACT, contact.kind);
        assertEquals(KEY, contact.publicKey);
        assertNull(contact.address());
        // Contact wins over a request and a block: the order is the design's.
        assertEquals(AirNewContactModel.Verdict.Kind.CONTACT, verdict(ADDRESS, set(KEY), set(KEY), set(KEY)).kind);
        assertEquals(AirNewContactModel.Verdict.Kind.THEY_ASKED, verdict(ADDRESS, set(), set(KEY), set(KEY)).kind);
        assertNull(verdict(ADDRESS, set(), set(KEY), set()).address());
        final AirNewContactModel.Verdict blocked = verdict(ADDRESS, set(), set(), set(KEY));
        assertEquals(AirNewContactModel.Verdict.Kind.BLOCKED, blocked.kind);
        // A blocked key may be asked again: that lifts the block.
        assertEquals(ADDRESS, blocked.address());
        // Your own ID with another antispam is still yours.
        final String ownOtherAntispam = OWN.substring(0, 64) + "12345678";
        assertEquals(AirNewContactModel.Verdict.Kind.OWN, verdict(ownOtherAntispam + checkFor(ownOtherAntispam)).kind);
    }

    @Test
    public void the_ruler_counts_each_part()
    {
        assertEquals(Arrays.asList(0, 0, 0), filled(0));
        assertEquals(Arrays.asList(30, 0, 0), filled(30));
        assertEquals(Arrays.asList(64, 6, 0), filled(70));
        assertEquals(Arrays.asList(64, 8, 4), filled(76));
        final AirNewContactModel.RulerPart[] parts = AirNewContactModel.RulerPart.parts(76);
        assertEquals(64, parts[0].size);
        assertEquals(8, parts[1].size);
        assertEquals(4, parts[2].size);
        assertEquals(AirNewContactModel.RulerState.FILLING, verdict(KEY).checkState());
        assertEquals(AirNewContactModel.RulerState.BAD, verdict(ADDRESS.substring(0, 75) + "0").checkState());
        final String ownWhole = OWN.substring(0, 72) + checkFor(OWN.substring(0, 72));
        assertEquals(AirNewContactModel.RulerState.GOOD, verdict(ownWhole).checkState());
    }

    @Test
    public void the_command_line_reads_the_start_of_an_id()
    {
        assertEquals(ADDRESS.substring(0, 12), AirNewContactModel.commandCandidate(ADDRESS.substring(0, 12)));
        assertNull(AirNewContactModel.commandCandidate(ADDRESS.substring(0, 11)));
        assertNull(AirNewContactModel.commandCandidate("Ample Safina"));
        assertEquals(ADDRESS, AirNewContactModel.commandCandidate("tox:" + ADDRESS.toLowerCase(Locale.ROOT)));
        assertEquals(ADDRESS.substring(0, 16), AirNewContactModel.commandCandidate(AirNewContactModel.grouped(ADDRESS.substring(0, 16))));
        assertNull(AirNewContactModel.commandCandidate(ADDRESS + "0"));
        // Hex letters only, a name like "Abbe Cafe Bead", is a name: an ID has digits.
        assertNull(AirNewContactModel.commandCandidate("Abbe Cafe Bead"));
        assertNull(AirNewContactModel.commandCandidate(null));
    }

    /**
     * KHANDAQ (parity GRP-30, docs/LINKS.md section 6): the spacing of an ID is Unicode's White_Space, as iOS
     * (whitespacesAndNewlines) takes it: the next line, U+0085, is spacing in the command line and in the field, where
     * an ID it splits within a sentence is still the ID, not the hex letters of the words.
     */
    @Test
    public void a_next_line_is_spacing_in_the_command_line_and_in_an_id_in_a_sentence()
    {
        assertEquals("the command line", ADDRESS.substring(0, 16),
                     AirNewContactModel.commandCandidate(startSplitBy("\u0085")));
        assertEquals("an ID in a sentence", ADDRESS, AirNewContactModel.clean(inASentenceSplitBy("\u0085")));
    }

    /** The separators of files, groups, records and units, U+001C to U+001F, are no spacing in the command line. */
    @Test
    public void a_separator_of_files_groups_records_or_units_is_no_spacing_in_the_command_line()
    {
        for (char c = '\u001C'; c <= '\u001F'; c++)
        {
            assertNull(Integer.toHexString(c), AirNewContactModel.commandCandidate(startSplitBy(String.valueOf(c))));
        }
    }

    /** The guard: spaces, tabs and line breaks were spacing in an ID and in the command line, and still are. */
    @Test
    public void spaces_tabs_and_line_breaks_stay_spacing_in_an_id_and_in_the_command_line()
    {
        for (final String between : new String[]{" ", "\t", "\n", "\r\n", "\u00A0", "\u2028", "\u3000"})
        {
            final String named = Integer.toHexString(between.charAt(0));
            assertEquals(named, ADDRESS.substring(0, 16), AirNewContactModel.commandCandidate(startSplitBy(between)));
            assertEquals(named, ADDRESS, AirNewContactModel.clean(inASentenceSplitBy(between)));
        }
    }

    /** The first 16 characters of the ID in groups of four, {@code between} after the second group. */
    private static String startSplitBy(final String between)
    {
        return ADDRESS.substring(0, 4) + " " + ADDRESS.substring(4, 8) + between + ADDRESS.substring(8, 12) + " "
               + ADDRESS.substring(12, 16);
    }

    /** The ID within a sentence whose words have hex letters, {@code between} at its middle. */
    private static String inASentenceSplitBy(final String between)
    {
        return "Add me: " + ADDRESS.substring(0, 38) + between + ADDRESS.substring(38) + " bye";
    }

    @Test
    public void the_command_row_says_what_is_wrong_so_far()
    {
        assertEquals(AirNewContactModel.CommandNote.LEFT,
                     AirNewContactModel.commandNote(ADDRESS.substring(0, 20), OWN, key -> false));
        assertEquals(AirNewContactModel.CommandNote.BAD,
                     AirNewContactModel.commandNote(ADDRESS.substring(0, 75) + "0", OWN, key -> false));
        assertEquals(AirNewContactModel.CommandNote.CONTACT,
                     AirNewContactModel.commandNote(ADDRESS, OWN, KEY::equals));
        assertEquals(AirNewContactModel.CommandNote.FINE, AirNewContactModel.commandNote(ADDRESS, OWN, key -> false));
        final String ownWhole = OWN.substring(0, 72) + checkFor(OWN.substring(0, 72));
        assertEquals(AirNewContactModel.CommandNote.OWN, AirNewContactModel.commandNote(ownWhole, OWN, key -> false));
    }

    @Test
    public void an_empty_message_sends_the_greeting()
    {
        assertEquals("Hello", AirNewContactModel.requestMessage("", "Hello"));
        assertEquals("Hello", AirNewContactModel.requestMessage("  \n ", "Hello"));
        assertEquals("Hello", AirNewContactModel.requestMessage(null, "Hello"));
        assertEquals("Salam", AirNewContactModel.requestMessage(" Salam ", "Hello"));
        assertEquals(0, AirNewContactModel.messageBytes(null));
        assertEquals(5, AirNewContactModel.messageBytes(" Salam "));
        // Bytes, not characters: toxcore counts UTF-8.
        assertEquals(10, AirNewContactModel.messageBytes("Салам"));
        assertEquals(1016, AirNewContactModel.MAX_MESSAGE_BYTES);
    }

    @Test
    public void a_member_key_from_a_group_is_that_member_not_twelve_characters_missing()
    {
        // KHANDAQ (26.11.2026): the owner copied a member's key in a group and New contact said "12 characters
        // missing". That key is theirs in the group only; the verdict names the member and the group instead.
        final String memberKey = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
        final AirNewContactModel.GroupMember personI =
                new AirNewContactModel.GroupMember("0123abcd", memberKey, "Hatch", "Khandaq QA");
        final AirNewContactModel.Verdict member = AirNewContactModel.Verdict.of(
                memberKey, OWN, key -> false, key -> false, key -> false,
                key -> key.equalsIgnoreCase(memberKey) ? personI : null);
        assertEquals(AirNewContactModel.Verdict.Kind.GROUP_MEMBER, member.kind);
        assertEquals("Hatch", member.member.name);
        assertEquals("Khandaq QA", member.member.groupName);
        // Nothing goes by that key, and the ruler keeps filling: it is no ID.
        assertNull(member.address());
        assertEquals(AirNewContactModel.RulerState.FILLING, member.checkState());

        // KHANDAQ (29.11.2026): any other 64 characters are a key too, never 12 short of an ID
        // (DESIGN-contact-ids.md §3).
        final AirNewContactModel.Verdict other = AirNewContactModel.Verdict.of(
                KEY, OWN, key -> false, key -> false, key -> false,
                key -> key.equalsIgnoreCase(memberKey) ? personI : null);
        assertEquals(AirNewContactModel.Verdict.Kind.KEY_ONLY, other.kind);
        assertNull(other.member);
    }

    @Test
    public void sixty_four_characters_are_a_key_and_the_first_case_that_holds_says_whose()
    {
        // KHANDAQ (29.11.2026): the owner copied a contact and got 64 characters; New contact said "12 characters
        // left". No antispam and check complete a key: the line says what it is (DESIGN-contact-ids.md §3).
        final String ownKey = OWN.substring(0, 64);
        final String ownInGroup = "AB01CD23EF45AB01CD23EF45AB01CD23EF45AB01CD23EF45AB01CD23EF45AB01";
        final String memberKey = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
        final String contactBehind = "FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210FEDCBA9876543210";
        final AirNewContactModel.GroupMember memberB =
                new AirNewContactModel.GroupMember("0123abcd", memberKey, "B", "G");
        final AirNewContactModel.KeyChecks everybody = new AirNewContactModel.KeyChecks(
                ownInGroup::equals,
                key -> key.equals(memberKey) ? contactBehind : null,
                key -> memberB);

        // 1. Your own key: of your ID, or yours in one of your groups. It comes first.
        assertEquals(AirNewContactModel.Verdict.Kind.OWN_KEY, keyVerdict(ownKey, set(ownKey), everybody).kind);
        assertEquals(AirNewContactModel.Verdict.Kind.OWN_KEY, keyVerdict(ownInGroup, set(), everybody).kind);
        // 2. A contact's key, or the key in a group of a member who is a contact: that contact.
        final AirNewContactModel.Verdict contact = keyVerdict(KEY, set(KEY), everybody);
        assertEquals(AirNewContactModel.Verdict.Kind.KEY_CONTACT, contact.kind);
        assertEquals(KEY, contact.publicKey);
        final AirNewContactModel.Verdict behind = keyVerdict(memberKey, set(), everybody);
        assertEquals(AirNewContactModel.Verdict.Kind.KEY_CONTACT, behind.kind);
        assertEquals(contactBehind, behind.publicKey);
        // 3. A member of one of your groups, also one an offer of ours waits for.
        final AirNewContactModel.KeyChecks members = new AirNewContactModel.KeyChecks(key -> false, key -> null,
                                                                                      key -> memberB);
        final AirNewContactModel.Verdict member = keyVerdict(memberKey, set(), members);
        assertEquals(AirNewContactModel.Verdict.Kind.GROUP_MEMBER, member.kind);
        assertFalse(member.member.waiting);
        final AirNewContactModel.GroupMember waiting =
                new AirNewContactModel.GroupMember("0123abcd", memberKey, "B", "G", true);
        final AirNewContactModel.Verdict waits = keyVerdict(
                memberKey, set(), new AirNewContactModel.KeyChecks(key -> false, key -> null, key -> waiting));
        assertEquals(AirNewContactModel.Verdict.Kind.GROUP_MEMBER, waits.kind);
        assertTrue(waits.member.waiting);
        // 4. Anything else: a key, not an ID.
        assertEquals(AirNewContactModel.Verdict.Kind.KEY_ONLY,
                     keyVerdict(KEY, set(), AirNewContactModel.KeyChecks.NONE).kind);
        // A request or a block are no case for a key: only a whole ID goes as a request.
        assertEquals(AirNewContactModel.Verdict.Kind.KEY_ONLY,
                     AirNewContactModel.Verdict.of(KEY, OWN, key -> false, key -> true, key -> true).kind);

        // Whichever it is, nothing goes by 64 characters and the ruler keeps filling.
        for (final AirNewContactModel.Verdict verdict : new AirNewContactModel.Verdict[]{
                keyVerdict(ownKey, set(), everybody), contact, behind, member, waits,
                keyVerdict(KEY, set(), AirNewContactModel.KeyChecks.NONE)})
        {
            assertNull(verdict.address());
            assertEquals(AirNewContactModel.RulerState.FILLING, verdict.checkState());
        }
        // The command line keeps its "characters missing" row for them, which leads to New contact.
        assertEquals(AirNewContactModel.CommandNote.LEFT, AirNewContactModel.commandNote(KEY, OWN, key -> false));
        assertEquals(AirNewContactModel.CommandNote.LEFT, AirNewContactModel.commandNote(KEY, OWN, KEY::equals));
        assertEquals(AirNewContactModel.CommandNote.LEFT, AirNewContactModel.commandNote(ownKey, OWN, key -> false));
    }

    private static AirNewContactModel.Verdict keyVerdict(final String hex, final Set<String> contacts,
                                                         final AirNewContactModel.KeyChecks keys)
    {
        return AirNewContactModel.Verdict.of(hex, OWN, contacts::contains, key -> false, key -> false, keys);
    }

    private static AirNewContactModel.Verdict verdict(final String hex)
    {
        return verdict(hex, set(), set(), set());
    }

    private static AirNewContactModel.Verdict verdict(final String hex, final Set<String> contacts,
                                                      final Set<String> requests, final Set<String> blocked)
    {
        return AirNewContactModel.Verdict.of(hex, OWN, contacts::contains, requests::contains, blocked::contains);
    }

    private static Set<String> set(final String... keys)
    {
        return keys.length == 0 ? Collections.<String>emptySet() : new HashSet<>(Arrays.asList(keys));
    }

    private static java.util.List<Integer> filled(final int count)
    {
        final AirNewContactModel.RulerPart[] parts = AirNewContactModel.RulerPart.parts(count);
        return Arrays.asList(parts[0].filled, parts[1].filled, parts[2].filled);
    }

    /**
     * A key toxcore refuses, its last byte 0x80 or more (crypto_core.c, public_key_valid), with a check that holds:
     * toxcore answers a request to it as a failed checksum, and the field said "The ID is fine". It says the ID is not
     * valid now, before Send, and Send stays off; the check part itself holds.
     */
    @Test
    public void a_key_toxcore_refuses_is_named_before_the_request_goes()
    {
        final String refused = KEY.substring(0, 62) + "D3" + "914537A3";
        final String id = refused + checkFor(refused);
        assertTrue(AirNewContactModel.checkMatches(id));
        assertFalse(AirNewContactModel.keyUsable(id));
        final AirNewContactModel.Verdict verdict = verdict(id);
        assertEquals(AirNewContactModel.Verdict.Kind.BAD_KEY, verdict.kind);
        assertNull(verdict.address());
        assertEquals(AirNewContactModel.RulerState.GOOD, verdict.checkState());
        // The command line says the ID is not valid, not that the check fails: the check holds.
        assertEquals(AirNewContactModel.CommandNote.NOT_VALID, AirNewContactModel.commandNote(id, OWN, key -> false));
        assertEquals(AirNewContactModel.CommandNote.BAD, AirNewContactModel.commandNote(refused + "0000", OWN, key -> false));
        // The bit, at its edge: 0x80 is refused, 0x7F is a key.
        final String edge = KEY.substring(0, 62) + "80" + "914537A3";
        assertEquals(AirNewContactModel.Verdict.Kind.BAD_KEY, verdict(edge + checkFor(edge)).kind);
        final String under = KEY.substring(0, 62) + "7F" + "914537A3";
        assertEquals(AirNewContactModel.Verdict.Kind.OK, verdict(under + checkFor(under)).kind);
        // A failed check still says so first.
        assertEquals(AirNewContactModel.Verdict.Kind.BAD_CHECK, verdict(refused + "0000").kind);
    }

    /** The check toxcore puts at the end of an ID, for building one in a test. */
    private static String checkFor(final String keyAndAntispam)
    {
        final int[] check = {0, 0};
        for (int i = 0; i < keyAndAntispam.length() / 2; i++)
        {
            check[i % 2] ^= Integer.parseInt(keyAndAntispam.substring(2 * i, 2 * i + 2), 16);
        }
        return String.format(Locale.ROOT, "%02X%02X", check[0], check[1]);
    }
}
