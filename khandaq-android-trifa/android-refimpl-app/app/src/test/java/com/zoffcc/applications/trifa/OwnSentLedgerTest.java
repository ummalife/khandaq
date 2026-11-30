package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #74): the decisions and the bounds behind our own old group texts, which the members hand back after
 * a leave and a rejoin under the key we had then: the matcher (OwnSentLedger.classify), the keys we had in a group
 * (OwnGroupKeys) and the ledger of what we sent (OwnSentLedger), with rows of their own in place of the profile's
 * g_opts. iOS and the desktop take these as the reference; the receive path itself is GroupOwnOldTextsTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OwnSentLedgerTest
{
    private static final String GROUP = hex("5c");
    private static final String OTHER_GROUP = hex("6d");
    /** Our key in the group before a rejoin, as the history names it. */
    private static final String OLD_KEY = hex("0e").toUpperCase(Locale.ROOT);
    /** Our key in the group now. */
    private static final String NEW_KEY = hex("0f").toUpperCase(Locale.ROOT);
    private static final String MEMBER_KEY = hex("a1").toUpperCase(Locale.ROOT);
    private static final String MSG_ID = "0a000020";
    private static final String OTHER_MSG_ID = "0a000021";
    private static final byte[] WORDS = "\u0422\u0435\u0441\u0442".getBytes(StandardCharsets.UTF_8);

    private GroupMessageTombstones.Rows appRows;
    private Executor appWriter;
    private MemoryRows rows;

    @Before
    public void setUp()
    {
        appRows = OwnSentLedger.ROWS;
        appWriter = OwnSentLedger.writer;
        rows = new MemoryRows();
        OwnSentLedger.ROWS = rows;
        OwnSentLedger.writer = Runnable::run;
        OwnSentLedger.forgetRead();
    }

    @After
    public void tearDown()
    {
        OwnSentLedger.forgetRead();
        OwnSentLedger.ROWS = appRows;
        OwnSentLedger.writer = appWriter;
    }

    // ---- the matcher (spec B2, B3): each of its four conditions on its own ----

    @Test
    public void a_relayed_text_under_one_of_our_previous_keys_that_the_ledger_holds_is_ours()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, OLD_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.OURS,
                     OwnSentLedger.classify(true, true, entry, GROUP, MSG_ID, OLD_KEY, WORDS));
        // Whatever the case of the hex the path carries.
        assertEquals(OwnSentLedger.Verdict.OURS,
                     OwnSentLedger.classify(true, true, entry, GROUP.toUpperCase(Locale.ROOT),
                                            MSG_ID.toUpperCase(Locale.ROOT), OLD_KEY.toLowerCase(Locale.ROOT), WORDS));
    }

    @Test
    public void a_live_message_is_none_of_the_ledgers_business()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, OLD_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.NOT_OURS,
                     OwnSentLedger.classify(false, true, entry, GROUP, MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void a_key_we_never_had_is_none_of_the_ledgers_business()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, OLD_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.NOT_OURS,
                     OwnSentLedger.classify(true, false, entry, GROUP, MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void without_an_entry_a_text_under_our_old_key_is_nobodys()
    {
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, null, GROUP, MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void an_entry_of_another_group_proves_nothing()
    {
        final OwnSentLedger.Entry elsewhere = sent(OTHER_GROUP, MSG_ID, OLD_KEY, WORDS);
        assertNull("the entries are per group", OwnSentLedger.lookup(GROUP, MSG_ID));
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, elsewhere, GROUP, MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void an_entry_of_another_message_proves_nothing()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, OLD_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, entry, GROUP, OTHER_MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void an_entry_under_another_key_of_ours_proves_nothing()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, NEW_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, entry, GROUP, MSG_ID, OLD_KEY, WORDS));
    }

    @Test
    public void other_words_under_one_of_our_ids_prove_nothing()
    {
        final OwnSentLedger.Entry entry = sent(GROUP, MSG_ID, OLD_KEY, WORDS);
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, entry, GROUP, MSG_ID, OLD_KEY,
                                            "\u0422\u0435\u0441\u0442!".getBytes(StandardCharsets.UTF_8)));
        // The bytes as they went: the same words in another normal form are other bytes.
        final OwnSentLedger.Entry composed = sent(GROUP, OTHER_MSG_ID, OLD_KEY,
                                                  "\u00e9".getBytes(StandardCharsets.UTF_8));
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, composed, GROUP, OTHER_MSG_ID, OLD_KEY,
                                            "e\u0301".getBytes(StandardCharsets.UTF_8)));
        assertEquals(OwnSentLedger.Verdict.UNPROVED,
                     OwnSentLedger.classify(true, true, entry, GROUP, MSG_ID, OLD_KEY, null));
    }

    // ---- the keys we had (spec D1) ----

    @Test
    public void the_newest_key_comes_first_once_and_the_newest_32_are_kept()
    {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 40; i++)
        {
            keys = OwnGroupKeys.withNewest(keys, numberedKey(i));
        }
        assertEquals(OwnGroupKeys.MAX_KEYS_PER_GROUP, keys.size());
        assertEquals(numberedKey(39).toLowerCase(Locale.ROOT), keys.get(0));
        assertEquals(numberedKey(8).toLowerCase(Locale.ROOT), keys.get(31));
        assertFalse(keys.contains(numberedKey(7).toLowerCase(Locale.ROOT)));

        // A key we have had again (a group loaded at a start) moves to the front, and is there once.
        keys = OwnGroupKeys.withNewest(keys, numberedKey(20));
        assertEquals(numberedKey(20).toLowerCase(Locale.ROOT), keys.get(0));
        assertEquals(OwnGroupKeys.MAX_KEYS_PER_GROUP, keys.size());
        assertEquals(1, Collections.frequency(keys, numberedKey(20).toLowerCase(Locale.ROOT)));
        // Anything that is not a key changes nothing.
        assertEquals(keys, OwnGroupKeys.withNewest(keys, "-1"));
        assertEquals(keys, OwnGroupKeys.withNewest(keys, null));
    }

    @Test
    public void a_key_our_rows_name_is_the_oldest_and_never_pushes_one_out()
    {
        final List<String> some = OwnGroupKeys.withOldest(OwnGroupKeys.withNewest(new ArrayList<>(), NEW_KEY), OLD_KEY);
        assertEquals(Arrays.asList(NEW_KEY.toLowerCase(Locale.ROOT), OLD_KEY.toLowerCase(Locale.ROOT)), some);
        assertEquals(some, OwnGroupKeys.withOldest(some, NEW_KEY));

        List<String> full = new ArrayList<>();
        for (int i = 0; i < OwnGroupKeys.MAX_KEYS_PER_GROUP; i++)
        {
            full = OwnGroupKeys.withNewest(full, numberedKey(i));
        }
        assertEquals(full, OwnGroupKeys.withOldest(full, OLD_KEY));
    }

    @Test
    public void a_previous_key_is_one_of_ours_and_not_the_one_we_have_now()
    {
        final List<String> ours = OwnGroupKeys.withNewest(OwnGroupKeys.withNewest(new ArrayList<>(), OLD_KEY), NEW_KEY);
        assertTrue(OwnGroupKeys.isPrevious(ours, NEW_KEY, OLD_KEY));
        assertTrue(OwnGroupKeys.isPrevious(ours, NEW_KEY.toLowerCase(Locale.ROOT), OLD_KEY.toLowerCase(Locale.ROOT)));
        assertFalse("our key now (spec B6)", OwnGroupKeys.isPrevious(ours, NEW_KEY, NEW_KEY));
        assertFalse("a member's (spec B5)", OwnGroupKeys.isPrevious(ours, NEW_KEY, MEMBER_KEY));
        assertFalse(OwnGroupKeys.isPrevious(ours, NEW_KEY, "-1"));
        assertFalse(OwnGroupKeys.isPrevious(ours, NEW_KEY, null));
        // The group not in toxcore (we left it): every key we had is one we had before.
        assertTrue(OwnGroupKeys.isPrevious(ours, null, NEW_KEY));
        assertTrue(OwnGroupKeys.isPrevious(ours, "-1", OLD_KEY));
    }

    @Test
    public void the_keys_of_a_group_are_written_once_per_join_and_read_back()
    {
        OwnGroupKeys.noteLater(GROUP, OLD_KEY);
        OwnGroupKeys.noteLater(GROUP, OLD_KEY);
        OwnGroupKeys.noteLater(GROUP, OLD_KEY.toLowerCase(Locale.ROOT));
        assertEquals(1, rows.writes);
        OwnGroupKeys.noteLater(GROUP, NEW_KEY);
        assertEquals(2, rows.writes);

        OwnSentLedger.forgetRead();
        assertEquals(Arrays.asList(NEW_KEY.toLowerCase(Locale.ROOT), OLD_KEY.toLowerCase(Locale.ROOT)),
                     OwnGroupKeys.keysOf(GROUP.toUpperCase(Locale.ROOT)));
        assertTrue(OwnGroupKeys.isPreviousKey(GROUP, NEW_KEY, OLD_KEY));
        assertFalse("the keys are per group", OwnGroupKeys.isPreviousKey(OTHER_GROUP, NEW_KEY, OLD_KEY));
        // What a receive path asks first: any key we had there, the one we have now included; never a member's.
        assertTrue(OwnGroupKeys.isOwnKey(GROUP, OLD_KEY));
        assertTrue(OwnGroupKeys.isOwnKey(GROUP, NEW_KEY.toLowerCase(Locale.ROOT)));
        assertFalse(OwnGroupKeys.isOwnKey(GROUP, MEMBER_KEY));
        assertFalse(OwnGroupKeys.isOwnKey(OTHER_GROUP, OLD_KEY));
        assertFalse(OwnGroupKeys.isOwnKey(GROUP, null));
        assertEquals(Collections.singleton(OLD_KEY.toLowerCase(Locale.ROOT)),
                     OwnGroupKeys.previousKeys(GROUP, NEW_KEY));

        for (int i = 0; i < 40; i++)
        {
            OwnGroupKeys.noteLater(GROUP, numberedKey(i));
        }
        OwnSentLedger.forgetRead();
        assertEquals(OwnGroupKeys.MAX_KEYS_PER_GROUP, OwnGroupKeys.keysOf(GROUP).size());
        assertFalse(OwnGroupKeys.isPreviousKey(GROUP, null, OLD_KEY));
    }

    @Test
    public void nothing_is_read_or_written_with_no_database_open()
    {
        rows.open = false;
        OwnGroupKeys.noteLater(GROUP, OLD_KEY);
        OwnSentLedger.recordLater(GROUP, MSG_ID, OLD_KEY, WORDS, 1000L);
        assertEquals(0, rows.writes);
        assertTrue(OwnGroupKeys.keysOf(GROUP).isEmpty());
        assertNull(OwnSentLedger.lookup(GROUP, MSG_ID));
    }

    // ---- the ledger's rows (spec D2, D4) ----

    @Test
    public void a_group_keeps_the_newest_2000_texts()
    {
        final int extra = 5;
        for (int i = 0; i < OwnSentLedger.MAX_ENTRIES_PER_GROUP + extra; i++)
        {
            OwnSentLedger.recordLater(GROUP, id(i), OLD_KEY, words(i), 1_000L + i);
        }
        for (int i = 0; i < extra; i++)
        {
            assertNull("pushed out: " + i, OwnSentLedger.lookup(GROUP, id(i)));
        }
        for (int i = extra; i < OwnSentLedger.MAX_ENTRIES_PER_GROUP + extra; i++)
        {
            final OwnSentLedger.Entry entry = OwnSentLedger.lookup(GROUP, id(i));
            assertNotNull("kept: " + i, entry);
            assertEquals(1_000L + i, entry.sentSeconds);
            assertEquals(OLD_KEY.toLowerCase(Locale.ROOT), entry.authorKey);
            assertTrue(OwnSentLedger.coversText(entry, words(i)));
        }
        assertEquals(OwnSentLedger.MAX_ENTRIES_PER_GROUP, rows.count(OwnSentLedger.G_OPTS_ENTRY_PREFIX));
        assertEquals(OwnSentLedger.MAX_ENTRIES_PER_GROUP, rows.count(OwnSentLedger.G_OPTS_SLOT_PREFIX));
        assertEquals(1, rows.count(OwnSentLedger.G_OPTS_META_PREFIX));
    }

    @Test
    public void a_text_sent_writes_a_few_small_rows_and_rewrites_no_list()
    {
        OwnSentLedger.recordLater(GROUP, id(0), OLD_KEY, words(0), 1_000L);
        // The first text of a group: the group's list, its meta row, its slot, its entry.
        assertEquals(4, rows.writes);
        int before = rows.writes;
        OwnSentLedger.recordLater(GROUP, id(1), OLD_KEY, words(1), 1_001L);
        assertEquals("meta, slot, entry", 3, rows.writes - before);

        for (int i = 2; i < OwnSentLedger.MAX_ENTRIES_PER_GROUP; i++)
        {
            OwnSentLedger.recordLater(GROUP, id(i), OLD_KEY, words(i), 1_000L + i);
        }
        before = rows.writes;
        final char[] longText = new char[4_000];
        Arrays.fill(longText, 'x');
        OwnSentLedger.recordLater(GROUP, id(9_999), OLD_KEY, new String(longText).getBytes(StandardCharsets.UTF_8),
                                  9_999L);
        assertEquals("a full ring: meta, the entry pushed out, slot, entry", 4, rows.writes - before);
        for (final Map.Entry<String, String> row : rows.rows.entrySet())
        {
            assertTrue(row.getKey(), row.getValue().length() < 160);
        }
    }

    @Test
    public void a_message_id_sent_again_keeps_its_later_entry()
    {
        final byte[] first = "first".getBytes(StandardCharsets.UTF_8);
        final byte[] again = "again".getBytes(StandardCharsets.UTF_8);
        OwnSentLedger.recordLater(GROUP, MSG_ID, OLD_KEY, first, 1_000L);
        OwnSentLedger.recordLater(GROUP, MSG_ID, NEW_KEY, again, 1_001L);
        assertTrue(OwnSentLedger.coversText(OwnSentLedger.lookup(GROUP, MSG_ID), again));
        assertEquals(NEW_KEY.toLowerCase(Locale.ROOT), OwnSentLedger.lookup(GROUP, MSG_ID).authorKey);

        // The slot of the first entry comes round again: the later entry stays, its own slot takes it with it.
        for (int i = 0; i < OwnSentLedger.MAX_ENTRIES_PER_GROUP - 1; i++)
        {
            OwnSentLedger.recordLater(GROUP, id(i), OLD_KEY, words(i), 2_000L + i);
        }
        assertTrue(OwnSentLedger.coversText(OwnSentLedger.lookup(GROUP, MSG_ID), again));
        OwnSentLedger.recordLater(GROUP, id(5_000), OLD_KEY, words(5_000), 9_000L);
        assertNull(OwnSentLedger.lookup(GROUP, MSG_ID));
    }

    @Test
    public void at_most_300_groups_and_the_one_written_to_least_recently_makes_room()
    {
        for (int g = 0; g < OwnSentLedger.MAX_GROUPS; g++)
        {
            OwnSentLedger.recordLater(numberedGroup(g), MSG_ID, OLD_KEY, WORDS, 10_000L + g);
        }
        // The first group is written to again: the second is now the one written to least recently.
        OwnSentLedger.recordLater(numberedGroup(0), OTHER_MSG_ID, OLD_KEY, WORDS, 50_000L);
        final int slotsOfTheSecond = rows.count(OwnSentLedger.G_OPTS_SLOT_PREFIX + numberedGroup(1));
        assertEquals(1, slotsOfTheSecond);

        OwnSentLedger.recordLater(numberedGroup(OwnSentLedger.MAX_GROUPS), MSG_ID, OLD_KEY, WORDS, 60_000L);

        assertNull(OwnSentLedger.lookup(numberedGroup(1), MSG_ID));
        assertEquals(0, rows.count(OwnSentLedger.G_OPTS_SLOT_PREFIX + numberedGroup(1)));
        assertNull(rows.get(OwnSentLedger.G_OPTS_META_PREFIX + numberedGroup(1)));
        assertNotNull(OwnSentLedger.lookup(numberedGroup(0), MSG_ID));
        assertNotNull(OwnSentLedger.lookup(numberedGroup(0), OTHER_MSG_ID));
        assertNotNull(OwnSentLedger.lookup(numberedGroup(2), MSG_ID));
        assertNotNull(OwnSentLedger.lookup(numberedGroup(OwnSentLedger.MAX_GROUPS), MSG_ID));
        final List<String> listed = OwnSentLedger.decodeGroups(rows.get(OwnSentLedger.G_OPTS_GROUPS));
        assertEquals(OwnSentLedger.MAX_GROUPS, listed.size());
        assertFalse(listed.contains(numberedGroup(1)));
        assertEquals(OwnSentLedger.MAX_GROUPS, rows.count(OwnSentLedger.G_OPTS_META_PREFIX));

        // Read again, as at a start: the bound holds by the rows alone.
        OwnSentLedger.forgetRead();
        OwnSentLedger.recordLater(numberedGroup(OwnSentLedger.MAX_GROUPS + 1), MSG_ID, OLD_KEY, WORDS, 70_000L);
        assertNull("now the third", OwnSentLedger.lookup(numberedGroup(2), MSG_ID));
        assertNotNull(OwnSentLedger.lookup(numberedGroup(3), MSG_ID));
    }

    @Test
    public void the_least_recently_written_group_is_picked_by_its_time_then_its_id()
    {
        final Map<String, Long> times = new HashMap<>();
        assertNull(OwnSentLedger.leastRecentlyWritten(times));
        times.put(numberedGroup(1), 30L);
        times.put(numberedGroup(2), 10L);
        times.put(numberedGroup(3), 20L);
        assertEquals(numberedGroup(2), OwnSentLedger.leastRecentlyWritten(times));
        times.put(numberedGroup(0), 10L);
        assertEquals(numberedGroup(0), OwnSentLedger.leastRecentlyWritten(times));
    }

    @Test
    public void the_ledger_keeps_hashes_never_the_text()
    {
        OwnSentLedger.recordLater(GROUP, MSG_ID, OLD_KEY, "secret words of ours".getBytes(StandardCharsets.UTF_8),
                                  1_000L);
        assertNotNull(OwnSentLedger.lookup(GROUP, MSG_ID));
        for (final String value : rows.rows.values())
        {
            assertFalse(value, value.contains("secret"));
        }
    }

    @Test
    public void a_row_that_is_no_entry_proves_nothing()
    {
        final String hash = OwnSentLedger.sha256Hex(WORDS);
        final String key = OLD_KEY.toLowerCase(Locale.ROOT);
        assertNotNull(OwnSentLedger.decodeEntry(GROUP, MSG_ID, "3:1000:" + key + ":" + hash));
        for (final String junk : new String[]{"", "3:1000:" + key, "3:1000:" + key + ":" + hash + ":x",
                                              "x:1000:" + key + ":" + hash, "3:-1:" + key + ":" + hash,
                                              "3:1000:" + OLD_KEY + ":" + hash,
                                              "3:1000:" + key + ":" + hash.toUpperCase(Locale.ROOT),
                                              "3:1000:" + key + ":" + hash.substring(1), "3:1000:-1:" + hash})
        {
            assertNull(junk, OwnSentLedger.decodeEntry(GROUP, MSG_ID, junk));
        }
        assertNull(OwnSentLedger.decodeEntry(GROUP, "nothex!!", "3:1000:" + key + ":" + hash));
        assertNull(OwnSentLedger.decodeEntry("-1", MSG_ID, "3:1000:" + key + ":" + hash));
        // Nothing that is no entry is written either.
        OwnSentLedger.recordLater(GROUP, "00000000x", OLD_KEY, WORDS, 1_000L);
        OwnSentLedger.recordLater(GROUP, MSG_ID, "-1", WORDS, 1_000L);
        OwnSentLedger.recordLater(GROUP, MSG_ID, OLD_KEY, null, 1_000L);
        OwnSentLedger.recordLater("-1", MSG_ID, OLD_KEY, WORDS, 1_000L);
        assertEquals(0, rows.writes);
    }

    // ---- values ----

    /** An entry as the send writes it and the receive path reads it. */
    private static OwnSentLedger.Entry sent(final String group, final String msgId, final String key,
                                            final byte[] words)
    {
        OwnSentLedger.recordLater(group, msgId, key, words, 1_000L);
        final OwnSentLedger.Entry entry = OwnSentLedger.lookup(group, msgId);
        assertNotNull(entry);
        return entry;
    }

    private static String id(final int i)
    {
        return String.format(Locale.ROOT, "%08x", 0x0B000000 + i);
    }

    private static byte[] words(final int i)
    {
        return ("text " + i).getBytes(StandardCharsets.UTF_8);
    }

    private static String numberedKey(final int i)
    {
        return String.format(Locale.ROOT, "%064X", 0x1000L + i);
    }

    private static String numberedGroup(final int i)
    {
        return String.format(Locale.ROOT, "%064x", 0x2000L + i);
    }

    private static String hex(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString();
    }

    /** The profile's g_opts as a map, counting what is written. */
    private static final class MemoryRows implements GroupMessageTombstones.Rows
    {
        final Map<String, String> rows = new HashMap<>();
        boolean open = true;
        int writes = 0;

        @Override
        public boolean ready()
        {
            return open;
        }

        @Override
        public String get(final String key)
        {
            return rows.get(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            writes++;
            rows.put(key, value);
        }

        @Override
        public void remove(final String key)
        {
            writes++;
            rows.remove(key);
        }

        int count(final String prefix)
        {
            int n = 0;
            for (final String key : rows.keySet())
            {
                n += key.startsWith(prefix) ? 1 : 0;
            }
            return n;
        }
    }
}
