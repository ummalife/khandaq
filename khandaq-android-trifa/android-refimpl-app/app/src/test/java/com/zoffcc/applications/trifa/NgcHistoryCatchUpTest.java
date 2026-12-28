package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md C6): the long catch-up of a public group's history, case by case as the shared vectors write
 * it (ngc_histsync_vectors.py, catchup-*). GroupRelayedHistoryTest and GroupFileRecordClientTest run its rows through
 * the receive paths of the app; GroupLongCatchUpRequestTest runs the catchup-since cases, whose rows are those of a
 * database, and the request as the app sends it. The long catch-up of a private group (rule 74) too, case by case as
 * the vectors write it (private-*); GroupPrivateCatchUpTest runs its private-since and private-sight cases through the
 * app's paths.
 */
public class NgcHistoryCatchUpTest
{
    private static final long MINUTE = 60L;
    private static final long HOUR = 60L * MINUTE;
    private static final long DAY = 24L * HOUR;
    private static final long NOW_MS = 1_798_027_200_000L;
    private static final long NOW = NOW_MS / 1000L;
    private static final String GROUP = "4e".repeat(32);
    private static final String MEMBER = "A1".repeat(32);
    private static final String ASKER = "C9".repeat(32);
    private static final byte[] PLAIN_REQUEST = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x01, 0x01};

    /**
     * catchup-parts: whether the request is the long form, the seconds since the last serve and since the last long
     * part to that member (null: none, below 0 ahead of the clock), and what the serve sends.
     */
    private static final Object[][] PARTS = {
            {"catchup-parts-plain", false, null, null, "recent"},
            {"catchup-parts-plain-within-20-s", false, 19L, null, "none"},
            {"catchup-parts-plain-after-20-s", false, 20L, null, "recent"},
            {"catchup-parts-long", true, null, null, "recent, long"},
            {"catchup-parts-long-within-20-s", true, 5L, null, "long"},
            {"catchup-parts-long-again", true, null, 30L * MINUTE - 1L, "recent"},
            {"catchup-parts-long-after-30-min", true, null, 30L * MINUTE, "recent, long"},
            {"catchup-parts-long-within-both", true, 3L, 10L * MINUTE, "none"},
            {"catchup-parts-clock-back", true, -30L, -30L, "recent, long"},
    };

    /** catchup-take: whether its author's signature proves the row, its age in seconds, and what comes of it. */
    private static final Object[][] TAKE = {
            {"catchup-take-fresh", false, 130L * MINUTE, "take"},
            {"catchup-take-200-minutes", false, 200L * MINUTE, "take, silent"},
            {"catchup-take-201-minutes", false, 200L * MINUTE + 1L, "drop"},
            {"catchup-take-proved", true, 200L * MINUTE + 1L, "take, silent"},
            {"catchup-take-proved-day", true, DAY + 5L * MINUTE, "take, silent"},
            {"catchup-take-proved-past", true, DAY + 5L * MINUTE + 1L, "drop"},
            {"catchup-take-record-proved", true, 23L * HOUR, "take, silent"},
            {"catchup-take-record-unproved", false, 200L * MINUTE + 1L, "drop"},
            {"catchup-take-ahead", true, -5L * MINUTE, "take"},
            {"catchup-take-further-ahead", true, -5L * MINUTE - 1L, "drop"},
    };

    /**
     * private-take and private-record-take: the kind of the row, whether its 02 02 verified (a record: whether it is
     * signed and verifies), whether its member was asked, the seconds since the request to that member or the last row
     * taken from it, the row's age and that of since, and what comes of it.
     */
    private static final Object[][] PRIVATE_TAKE = {
            {"private-take-asked", "text", true, true, 10L, 3L * HOUR, DAY, "take, silent"},
            {"private-take-fresh", "text", true, true, 10L, 10L * MINUTE, DAY, "take"},
            {"private-take-at-60-s", "text", true, true, 60L, 3L * HOUR, DAY, "take, silent"},
            {"private-take-after-60-s", "text", true, true, 61L, 3L * HOUR, DAY, "drop"},
            {"private-take-unproved", "text", false, true, 10L, 3L * HOUR, DAY, "drop"},
            {"private-take-not-asked", "text", true, false, 10L, 3L * HOUR, DAY, "drop"},
            {"private-take-file", "file", true, true, 10L, 3L * HOUR, DAY, "drop"},
            {"private-take-record", "record", true, true, 10L, 3L * HOUR, DAY, "take, silent"},
            {"private-record-take-fresh", "record", true, true, 10L, 10L * MINUTE, DAY, "take"},
            {"private-record-take-unproved", "record", false, true, 10L, 3L * HOUR, DAY, "drop"},
            {"private-record-take-not-asked", "record", true, false, 10L, 3L * HOUR, DAY, "drop"},
            {"private-record-take-after-60-s", "record", true, true, 61L, 3L * HOUR, DAY, "drop"},
            {"private-record-take-before-since", "record", true, true, 10L, DAY + 1L, DAY, "drop"},
            {"private-take-at-since", "text", true, true, 10L, DAY, DAY, "take, silent"},
            {"private-take-before-since", "text", true, true, 10L, DAY + 1L, DAY, "drop"},
            {"private-take-ahead", "text", true, true, 10L, -5L * MINUTE, DAY, "take"},
            {"private-take-further-ahead", "text", true, true, 10L, -5L * MINUTE - 1L, DAY, "drop"},
    };

    /** catchup-ask: the members in the order listed, each "online" or not and with its key "known" or not. */
    private static final String[] SIX = {"m1", "m2", "m3", "m4", "m5", "m6"};

    @After
    public void tearDown()
    {
        NgcHistoryRequestPolicy.resetAllForTest();
        NgcHistoryCatchUpClient.useForTest(null);
    }

    @Test
    public void a_server_reads_a_request_as_the_read_cases_say()
    {
        assertRead("catchup-read-plain", PLAIN_REQUEST, "plain");
        assertRead("catchup-read-long", longRequest(NOW - 3L * HOUR), "long since now - 10800");
        assertRead("catchup-read-15", Arrays.copyOf(longRequest(NOW - 3L * HOUR), 15), "plain");
        assertRead("catchup-read-17", Arrays.copyOf(longRequest(NOW - 3L * HOUR), 17), "plain");
        assertRead("catchup-read-short", Arrays.copyOf(PLAIN_REQUEST, 7), "none");
        assertRead("catchup-read-future", longRequest(NOW + 1L), "plain");
        assertRead("catchup-read-now", longRequest(NOW), "long since now - 0");
        assertRead("catchup-read-a-day", longRequest(NOW - DAY), "long since now - 86400");
        assertRead("catchup-read-past-a-day", longRequest(NOW - 30L * HOUR), "long since now - 86400");
        // 2^63 + 5: since is unsigned.
        assertRead("catchup-read-top-bit", longRequest(Long.MIN_VALUE + 5L), "plain");
        // The frozen long request of the vectors (long-request-basic), and a packet of another kind.
        assertEquals(NOW - 3L * HOUR, NgcHistoryCatchUp.readRequest(hex("6677881134350101000000006b2b8d90"), 16L, NOW));
        assertEquals(NgcHistoryCatchUp.NO_REQUEST,
                     NgcHistoryCatchUp.readRequest(hex("6677881134350102000000006b2b8d90"), 16L, NOW));
        assertEquals(NgcHistoryCatchUp.NO_REQUEST,
                     NgcHistoryCatchUp.readRequest(hex("6677881134360101000000006b2b8d90"), 16L, NOW));
    }

    @Test
    public void a_serve_sends_its_parts_as_the_parts_cases_say()
    {
        for (final Object[] c : PARTS)
        {
            NgcHistoryRequestPolicy.resetAllForTest();
            if (c[2] != null)
            {
                assertTrue(NgcHistoryRequestPolicy.allowRequest(GROUP, MEMBER, NOW_MS - (Long) c[2] * 1000L));
            }
            if (c[3] != null)
            {
                assertTrue(NgcHistoryRequestPolicy.allowLongPart(GROUP, MEMBER, NOW_MS - (Long) c[3] * 1000L));
            }
            assertEquals((String) c[0], c[4], parts((Boolean) c[1], GROUP, MEMBER));
        }
        // Each member of each group apart.
        NgcHistoryRequestPolicy.resetAllForTest();
        assertEquals("recent, long", parts(true, GROUP, MEMBER));
        assertEquals("none", parts(true, GROUP, MEMBER));
        assertEquals("recent, long", parts(true, GROUP, ASKER));
        assertEquals("recent, long", parts(true, "5f".repeat(32), MEMBER));
    }

    @Test
    public void a_long_part_holds_the_rows_the_serve_cases_say()
    {
        final List<ServeCase> cases = Arrays.asList(
                new ServeCase("catchup-serve-newest-first", "t1, t3, t2")
                        .text("t1", 3L * HOUR).text("t2", 5L * HOUR).text("t3", 4L * HOUR),
                new ServeCase("catchup-serve-130-minutes", "t1")
                        .text("t1", 130L * MINUTE).text("t2", 130L * MINUTE - 1L),
                new ServeCase("catchup-serve-since", "t2").since(10L * HOUR)
                        .text("t1", 10L * HOUR).text("t2", 10L * HOUR - 1L),
                new ServeCase("catchup-serve-unsigned", "t1").text("t1", 3L * HOUR).text("t2", 4L * HOUR).unsigned(),
                new ServeCase("catchup-serve-private", "t1").text("t1", 3L * HOUR).text("t2", 4L * HOUR).privately(),
                new ServeCase("catchup-serve-edited", "t1").text("t1", 3L * HOUR).text("t2", 4L * HOUR).edited(),
                new ServeCase("catchup-serve-second-hand", "t1")
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).secondHand(),
                new ServeCase("catchup-serve-ending", "t1").text("t1", 3L * HOUR).text("t2", 4L * HOUR).ending(),
                new ServeCase("catchup-serve-askers-own", "t1").text("t1", 3L * HOUR).text("t2", 4L * HOUR).askers(),
                new ServeCase("catchup-serve-before-seen", "t1").firstSeen(6L * HOUR)
                        .text("t1", 5L * HOUR).text("t2", 6L * HOUR).text("t3", 7L * HOUR),
                new ServeCase("catchup-serve-never-seen", "none").firstSeen(-1L).text("t1", 3L * HOUR),
                new ServeCase("catchup-serve-files", "t1 | f1")
                        .file("f1", 3L * HOUR).file("f2", 4L * HOUR).unsigned().text("t1", 5L * HOUR),
                texts(new ServeCase("catchup-serve-500-rows", "500 texts, r001 to r500 | f1"), 501, 200L)
                        .file("f1", 4L * HOUR),
                texts(new ServeCase("catchup-serve-512-kib", "374 texts, r001 to r374"), 374, 1_400L)
                        .text("r375", 3L * HOUR + 375L).bytes(1_000L).text("r376", 3L * HOUR + 376L).bytes(100L),
                texts(new ServeCase("catchup-serve-512-kib-exactly", "374 texts, r001 to r374"), 373, 1_400L)
                        .text("r374", 3L * HOUR + 374L).bytes(NgcHistoryCatchUp.LONG_BYTES - 373L * 1_400L)
                        .text("r375", 3L * HOUR + 375L).bytes(1L));
        for (final ServeCase c : cases)
        {
            assertEquals(c.name, c.want, c.run());
        }
    }

    @Test
    public void a_text_of_the_long_part_counts_the_bytes_of_its_01_02_and_its_02_02()
    {
        final GroupMessage gm = new GroupMessage();
        gm.text = "\u0645\u0631\u062d\u0628\u0627, hello";
        final byte[] words = gm.text.getBytes(StandardCharsets.UTF_8);
        final byte[] signedCopy = NgcHistSigParser.buildSignedText(new byte[4], new byte[32], NOW, new byte[25], words,
                                                                    new byte[64]);
        assertNotNull(signedCopy);
        // A 01 02 is magic(6) | 01 | 02 | msg_id(4) | author(32) | ts(4) | name(25) | text
        // (HelperGroup.send_ngch_syncmsg).
        assertEquals(73L + words.length + signedCopy.length, NgcHistoryCatchUp.APP.bytes(gm));
    }

    @Test
    public void a_client_takes_a_row_by_its_age_and_its_proof_as_the_take_cases_say()
    {
        for (final Object[] c : TAKE)
        {
            assertEquals((String) c[0], c[3], taken((Boolean) c[1], (Long) c[2]));
        }
    }

    @Test
    public void no_row_of_the_history_older_than_130_minutes_notifies()
    {
        // A row of the history notifies within 45 s of its time only, far inside the 130 minutes.
        assertTrue(AirBandRule.LATE_DELIVERY_MS < TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK * 1000L);
        assertFalse(NgcHistoryDowngradePolicy.isRecentEnoughToNotify(NOW_MS - (130L * MINUTE + 1L) * 1000L, NOW_MS));
        assertFalse(NgcHistoryDowngradePolicy.isRecentEnoughToNotify(NOW_MS - 23L * HOUR * 1000L, NOW_MS));
    }

    @Test
    public void the_long_request_is_the_frozen_packet()
    {
        assertArrayEquals(hex("6677881134350101000000006b2b8d90"), NgcHistoryCatchUp.longRequest(NOW - 3L * HOUR));
        assertArrayEquals(hex("66778811343501010000000100000001"),
                          NgcHistoryCatchUp.longRequest(0x0000_0001_0000_0001L));
        assertEquals(NOW - 3L * HOUR, NgcHistoryCatchUp.readRequest(NgcHistoryCatchUp.longRequest(NOW - 3L * HOUR),
                                                                     NgcHistoryCatchUp.LONG_REQUEST_LENGTH, NOW));
    }

    @Test
    public void a_client_starts_a_catch_up_as_the_start_cases_say()
    {
        assertTrue("catchup-start-first", NgcHistoryCatchUp.mayStart(null, 100L, Collections.emptySet()));
        assertFalse("catchup-start-within-30-min",
                    NgcHistoryCatchUp.mayStart((30L * MINUTE - 1L) * 1000L, 200L, Collections.singleton(100L)));
        assertTrue("catchup-start-after-30-min",
                   NgcHistoryCatchUp.mayStart(30L * MINUTE * 1000L, 200L, Collections.singleton(100L)));
        assertFalse("catchup-start-same-since",
                    NgcHistoryCatchUp.mayStart(2L * HOUR * 1000L, 100L, Collections.singleton(100L)));
        // A clock set back since the last: as none.
        assertTrue(NgcHistoryCatchUp.mayStart(-1_000L, 200L, Collections.singleton(100L)));
    }

    @Test
    public void a_catch_up_asks_as_the_ask_cases_say()
    {
        assertAsks("catchup-ask-first-pair", "m1 m2, answered", members(SIX, 4), answer("m2", 30L));
        assertAsks("catchup-ask-next-pair", "m1 m2 | m3 m4, answered", members(SIX, 4), answer("m3", 10L));
        assertAsks("catchup-ask-at-60-s", "m1 m2, answered", members(SIX, 4), answer("m1", 60L));
        assertAsks("catchup-ask-late-row", "m1 m2 | m3 m4, answered", members(SIX, 4), answer("m1", 70L));
        assertAsks("catchup-ask-three-pairs", "m1 m2 | m3 m4 | m5 m6, three pairs",
                   members(new String[]{"m1", "m2", "m3", "m4", "m5", "m6", "m7", "m8"}, 8), answer(null, 0L));
        assertAsks("catchup-ask-known-online", "m3 m4 | m5, no one left",
                   new String[][]{{"m1", "online"}, {"m2", "known"}, {"m3", "online", "known"},
                                  {"m4", "online", "known"}, {"m5", "online", "known"}}, answer(null, 0L));
        assertAsks("catchup-ask-nobody", "no one left", new String[][]{{"m1", "online"}, {"m2", "online"}},
                   answer(null, 0L));
    }

    @Test
    public void a_catch_up_starts_in_a_public_group_after_130_minutes_once_in_30_minutes_and_once_for_a_since()
    {
        final Phone phone = phone(members(SIX, 4));
        // The newest row 130 minutes old as the client looks, a group that is not public: no long request.
        phone.newestMs = phone.nowMs + NgcHistoryCatchUpClient.START_DELAY_MS - 130L * MINUTE * 1000L;
        requestAndRun(phone);
        phone.newestMs = NOW_MS - 3L * HOUR * 1000L;
        phone.isPublic = false;
        requestAndRun(phone);
        assertEquals("", phone.pairs());
        assertTrue(phone.ended.isEmpty());

        // A second older: since is the newest row less 5 minutes.
        phone.isPublic = true;
        phone.newestMs = phone.nowMs + NgcHistoryCatchUpClient.START_DELAY_MS - 130L * MINUTE * 1000L - 1000L;
        final long started = requestAndRun(phone);
        phone.runUntil(started + 5L * MINUTE * 1000L);
        assertEquals("m1 m2 | m3 m4", phone.pairs());
        assertEquals(Collections.singletonList("no one left"), phone.ended);
        final long first = phone.newestMs / 1000L - 5L * MINUTE;
        assertEquals(first, (long) phone.asked.get(0)[2]);
        // Not again within 30 minutes, though the newest row moved on.
        phone.newestMs += 1000L;
        phone.runUntil(started + 30L * MINUTE * 1000L - 1L - NgcHistoryCatchUpClient.START_DELAY_MS);
        requestAndRun(phone);
        assertEquals(4, phone.asked.size());
        // Past them, for that since.
        final long second = requestAndRun(phone);
        assertEquals(6, phone.asked.size());
        assertEquals(first + 1L, (long) phone.asked.get(4)[2]);
        // Not for the since of the first again, in this run.
        phone.newestMs -= 1000L;
        phone.runUntil(second + 31L * MINUTE * 1000L);
        requestAndRun(phone);
        assertEquals(8, phone.asked.size());
        assertEquals(2, phone.ended.size());
    }

    @Test
    public void a_catch_up_that_finds_nobody_to_ask_has_not_started_and_the_requests_meanwhile_look_once()
    {
        final Phone phone = phone(new String[][]{{"m1", "online"}, {"m2", "known"}});
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        // It reads the newest row as the first request goes and looks 10 s on, once for those that came meanwhile.
        NgcHistoryCatchUpClient.requested(GROUP);
        assertEquals(1, phone.newestReads);
        NgcHistoryCatchUpClient.requested(GROUP);
        phone.runUntil(NOW_MS + 9_999L);
        NgcHistoryCatchUpClient.requested(GROUP);
        assertEquals(1, phone.newestReads);
        assertTrue(phone.ended.isEmpty());
        phone.runUntil(NOW_MS + 10_000L);
        assertEquals(1, phone.newestReads);
        assertEquals(Collections.singletonList("no one left"), phone.ended);
        // A member whose key is known comes online a minute on: the same since starts it.
        phone.online.add("m2");
        phone.runUntil(phone.nowMs + 60_000L);
        requestAndRun(phone);
        assertEquals("m2", phone.pairs());
    }

    @Test
    public void the_newest_row_is_the_one_as_the_request_goes_not_one_that_came_before_the_client_looks()
    {
        final Phone phone = phone(members(SIX, 4));
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        NgcHistoryCatchUpClient.requested(GROUP);
        // The serves of the 130 minutes brought a row 10 minutes old before it looks.
        phone.newestMs = NOW_MS - 10L * MINUTE * 1000L;
        phone.runUntil(NOW_MS + NgcHistoryCatchUpClient.START_DELAY_MS);
        assertEquals("m1 m2", phone.pairs());
        assertEquals((NOW_MS - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE, (long) phone.asked.get(0)[2]);
    }

    @Test
    public void a_look_after_ones_that_found_nobody_to_ask_starts_from_the_oldest_row_they_read()
    {
        final Phone phone = phone(new String[][]{{"m1", "online"}, {"m2", "known"}});
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        requestAndRun(phone);
        assertEquals(Collections.singletonList("no one left"), phone.ended);
        // The serves of the 130 minutes bring a row 10 minutes old; a minute on, a look finds nobody to ask again.
        phone.newestMs = phone.nowMs - 10L * MINUTE * 1000L;
        phone.runUntil(phone.nowMs + 60_000L);
        requestAndRun(phone);
        assertEquals(Arrays.asList("no one left", "no one left"), phone.ended);
        // A member whose key is known comes online: the look starts from the row the first look read.
        phone.online.add("m2");
        phone.runUntil(phone.nowMs + 60_000L);
        requestAndRun(phone);
        assertEquals("m2", phone.pairs());
        assertEquals((NOW_MS - 5L * HOUR * 1000L) / 1000L - 5L * MINUTE, (long) phone.asked.get(0)[2]);
    }

    @Test
    public void a_look_that_asked_nothing_as_its_row_was_of_the_130_minutes_keeps_nothing()
    {
        final Phone phone = phone(new String[][]{{"m1", "online"}, {"m2", "known"}});
        phone.newestMs = NOW_MS - 100L * MINUTE * 1000L;
        requestAndRun(phone);
        assertTrue(phone.ended.isEmpty());
        // 40 minutes on, the row of then is more than 130 minutes old, and the newest row 10 minutes old.
        phone.online.add("m2");
        phone.runUntil(phone.nowMs + 40L * MINUTE * 1000L);
        phone.newestMs = phone.nowMs - 10L * MINUTE * 1000L;
        requestAndRun(phone);
        assertEquals("", phone.pairs());
        assertTrue(phone.ended.isEmpty());
    }

    @Test
    public void the_row_kept_is_forgotten_once_a_catch_up_starts_from_it()
    {
        final Phone phone = phone(new String[][]{{"m1", "online"}, {"m2", "known"}});
        phone.newestMs = NOW_MS - 30L * HOUR * 1000L;
        requestAndRun(phone);
        assertEquals(Collections.singletonList("no one left"), phone.ended);
        // A member whose key is known comes online, and the serves brought a row 10 minutes old: asked from a day back.
        phone.online.add("m2");
        phone.newestMs = phone.nowMs - 10L * MINUTE * 1000L;
        phone.runUntil(phone.nowMs + 60_000L);
        final long started = requestAndRun(phone);
        assertEquals("m2", phone.pairs());
        assertEquals(started / 1000L - NgcHistoryCatchUp.DAY_SECONDS, (long) phone.asked.get(0)[2]);
        // Past its 30 minutes, a look from a newest row 10 minutes old asks nothing: the row kept went with it.
        phone.runUntil(started + 31L * MINUTE * 1000L);
        phone.newestMs = phone.nowMs - 10L * MINUTE * 1000L;
        requestAndRun(phone);
        assertEquals("m2", phone.pairs());
    }

    @Test
    public void the_answer_is_a_proved_row_older_than_130_minutes_from_a_member_it_asked()
    {
        final Phone phone = phone(members(SIX, 4));
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        requestAndRun(phone);
        assertEquals("m1 m2", phone.pairs());
        NgcHistoryCatchUpClient.rowCame(GROUP, "m2", 130L * MINUTE);
        NgcHistoryCatchUpClient.rowCame(GROUP, "m3", 3L * HOUR);
        NgcHistoryCatchUpClient.rowCame("5f".repeat(32), "m1", 3L * HOUR);
        phone.runUntil(phone.nowMs + 1L);
        assertTrue(phone.ended.isEmpty());
        NgcHistoryCatchUpClient.rowCame(GROUP.toUpperCase(Locale.ROOT), "M2", 130L * MINUTE + 1L);
        phone.runUntil(phone.nowMs + 1L);
        assertEquals(Collections.singletonList("answered"), phone.ended);
        // Ended: its look asks nobody.
        phone.runUntil(phone.nowMs + 10L * MINUTE * 1000L);
        assertEquals("m1 m2", phone.pairs());
        assertEquals(1, phone.ended.size());
    }

    /** What a server makes of a request, as the read cases write it. */
    private static void assertRead(final String name, final byte[] packet, final String want)
    {
        final long got = NgcHistoryCatchUp.readRequest(packet, packet.length, NOW);
        final String said = (got == NgcHistoryCatchUp.NO_REQUEST) ? "none"
                            : (got == NgcHistoryCatchUp.PLAIN) ? "plain" : "long since now - " + (NOW - got);
        assertEquals(name, want, said);
    }

    private static byte[] longRequest(final long since)
    {
        final byte[] out = Arrays.copyOf(PLAIN_REQUEST, NgcHistoryCatchUp.LONG_REQUEST_LENGTH);
        for (int i = 0; i < 8; i++)
        {
            out[15 - i] = (byte) (since >>> (8 * i));
        }
        return out;
    }

    /** The parts a serve sends now, as HelperGroup.sync_group_message_history asks the two gates. */
    private static String parts(final boolean longForm, final String group, final String member)
    {
        final boolean recent = NgcHistoryRequestPolicy.allowRequest(group, member, NOW_MS);
        final boolean longPart = longForm && NgcHistoryRequestPolicy.allowLongPart(group, member, NOW_MS);
        return recent ? (longPart ? "recent, long" : "recent") : (longPart ? "long" : "none");
    }

    /** Texts r001 to r{count}, r001 the newest at 3 hours and 1 second, of {@code bytes} each. */
    private static ServeCase texts(final ServeCase c, final int count, final long bytes)
    {
        for (int i = 1; i <= count; i++)
        {
            c.text(String.format(Locale.ROOT, "r%03d", i), 3L * HOUR + i).bytes(bytes);
        }
        return c;
    }

    private static byte[] hex(final String s)
    {
        final byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /**
     * A case of catchup-serve as long_case builds it: a member's first-hand texts, signed, of 200 bytes each with
     * their 02 02, unless it says; since a day back and the asker first seen two days back, unless it says. Its
     * outcome is the texts of the long part and its files whose record is signed: a file's record goes signed or not
     * at all, by GroupFileRecordServer.ofServe (GroupFileRecordServerTest), so the long part leaves that to it.
     */
    private static final class ServeCase implements NgcHistoryCatchUp.Rows
    {
        final String name;
        final String want;
        private final List<GroupMessage> rows = new ArrayList<>();
        private final Set<String> unsigned = new HashSet<>();
        private final Set<String> ending = new HashSet<>();
        private final Map<String, Long> bytes = new HashMap<>();
        private long sinceAgo = DAY;
        private long firstSeenAgo = 2L * DAY;
        /** A serve in a private group (rule 74), its request (null: the long form from since), and what it checks. */
        private boolean privateGroup;
        private byte[] packet;
        private boolean privacyPrivate = true;
        private boolean banned;
        private Long lastServe;
        /** Rows a deletion or another entry of the moderation keeps out (GroupModeration.serves). */
        private final Set<String> keptOut = new HashSet<>();

        ServeCase(final String name, final String want)
        {
            this.name = name;
            this.want = want;
        }

        ServeCase since(final long ago)
        {
            sinceAgo = ago;
            return this;
        }

        /** -1: never seen. */
        ServeCase firstSeen(final long ago)
        {
            firstSeenAgo = ago;
            return this;
        }

        ServeCase text(final String rowName, final long ago)
        {
            return add(rowName, ago, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value);
        }

        ServeCase file(final String rowName, final long ago)
        {
            return add(rowName, ago, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        }

        ServeCase unsigned()
        {
            unsigned.add(nameOf(last()));
            return this;
        }

        ServeCase privately()
        {
            last().private_message = 1;
            return this;
        }

        ServeCase edited()
        {
            last().edited = true;
            return this;
        }

        ServeCase secondHand()
        {
            last().was_synced = true;
            return this;
        }

        ServeCase ending()
        {
            ending.add(nameOf(last()));
            return this;
        }

        ServeCase askers()
        {
            last().tox_group_peer_pubkey = ASKER;
            return this;
        }

        ServeCase bytes(final long b)
        {
            bytes.put(nameOf(last()), b);
            return this;
        }

        ServeCase inPrivate()
        {
            privateGroup = true;
            return this;
        }

        ServeCase packet(final byte[] p)
        {
            packet = p;
            return this;
        }

        ServeCase privacyUnknown()
        {
            privacyPrivate = false;
            return this;
        }

        ServeCase banned()
        {
            banned = true;
            return this;
        }

        /** Seconds since the last serve to the asker, below 0 ahead of the clock. */
        ServeCase lastServe(final long ago)
        {
            lastServe = ago;
            return this;
        }

        /** A purge or a ban held keeps it out of the history (GROUP-MODERATION.md rule 36). */
        ServeCase keptOut()
        {
            keptOut.add(nameOf(last()));
            return this;
        }

        /** A deletion held names it: the same rule, the same check (GroupModeration.serves). */
        ServeCase deleted()
        {
            return keptOut();
        }

        /**
         * A serve in a private group as HelperGroup.serve_private_catch_up makes it: the long form alone
         * (NgcHistoryCatchUp.readRequest), in a group whose privacy reads as private, to a member first seen and not
         * banned, once in 30 minutes (NgcHistoryRequestPolicy.allowLongPart); then NgcHistoryCatchUp.privatePart, whose
         * files get their signed records as those of a long part do.
         */
        private String runPrivate()
        {
            final byte[] request = (packet == null) ? longRequest(NOW - sinceAgo) : packet;
            final long since = NgcHistoryCatchUp.readRequest(request, request.length, NOW);
            NgcHistoryRequestPolicy.resetAllForTest();
            if (lastServe != null)
            {
                assertTrue(NgcHistoryRequestPolicy.allowLongPart(GROUP, ASKER, NOW_MS - lastServe * 1000L));
            }
            if (since < 0L || !privacyPrivate || firstSeenAgo < 0L || banned
                || !NgcHistoryRequestPolicy.allowLongPart(GROUP, ASKER, NOW_MS))
            {
                return "none";
            }
            return outcome(NgcHistoryCatchUp.privatePart(rows, since, NOW_MS, (NOW - firstSeenAgo) * 1000L, ASKER,
                                                         this));
        }

        String run()
        {
            if (privateGroup)
            {
                return runPrivate();
            }
            return outcome(NgcHistoryCatchUp.longPart(rows, NOW - sinceAgo, NOW_MS,
                                                      (firstSeenAgo < 0L) ? 0L : (NOW - firstSeenAgo) * 1000L, ASKER,
                                                      this));
        }

        /** The texts of a part, then its files whose record goes signed, as the cases write them. */
        private String outcome(final NgcHistoryCatchUp.LongPart part)
        {
            final List<String> texts = new ArrayList<>();
            final List<String> files = new ArrayList<>();
            for (final GroupMessage gm : part.rows)
            {
                final boolean file = part.files.contains(gm);
                assertEquals(gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value, file);
                if (!file)
                {
                    texts.add(nameOf(gm));
                }
                else if (!unsigned.contains(nameOf(gm)))
                {
                    files.add(nameOf(gm));
                }
            }
            final String t = (texts.size() <= 6) ? String.join(", ", texts)
                             : texts.size() + " texts, " + texts.get(0) + " to " + texts.get(texts.size() - 1);
            final String out = t.isEmpty() ? String.join(", ", files)
                               : (files.isEmpty() ? t : t + " | " + String.join(", ", files));
            return out.isEmpty() ? "none" : out;
        }

        @Override
        public boolean serves(final GroupMessage gm)
        {
            return NgcHistoryServePolicy.isServable(gm) && !ending.contains(nameOf(gm))
                   && !keptOut.contains(nameOf(gm));
        }

        @Override
        public boolean signed(final GroupMessage gm)
        {
            return !unsigned.contains(nameOf(gm));
        }

        @Override
        public long bytes(final GroupMessage gm)
        {
            final Long b = bytes.get(nameOf(gm));
            return (b == null) ? 200L : b;
        }

        private ServeCase add(final String rowName, final long ago, final int type)
        {
            final GroupMessage gm = new GroupMessage();
            gm.id = rows.size() + 1;
            gm.group_identifier = GROUP;
            gm.tox_group_peer_pubkey = MEMBER;
            gm.direction = 0;
            gm.TRIFA_MESSAGE_TYPE = type;
            gm.message_id_tox = String.format(Locale.ROOT, "%08x", 0x0B000000 + rows.size() + 1);
            gm.sent_timestamp = (NOW - ago) * 1000L;
            gm.rcvd_timestamp = gm.sent_timestamp;
            if (type == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
            {
                gm.file_name = rowName;
            }
            else
            {
                gm.text = rowName;
            }
            rows.add(gm);
            return this;
        }

        private GroupMessage last()
        {
            return rows.get(rows.size() - 1);
        }

        private static String nameOf(final GroupMessage gm)
        {
            return (gm.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value) ? gm.file_name : gm.text;
        }
    }

    /** Runs a case of catchup-ask: a catch-up of a group whose newest row is 5 hours old, as the client asks. */
    // ---- a private group (docs/NETWORK.md rule 74) ----

    @Test
    public void a_client_starts_a_catch_up_of_a_private_group_as_the_private_start_cases_say()
    {
        assertTrue("private-start-first", NgcHistoryCatchUp.mayStartPrivate(null));
        assertFalse("private-start-within-30-min", NgcHistoryCatchUp.mayStartPrivate((30L * MINUTE - 1L) * 1000L));
        assertTrue("private-start-after-30-min", NgcHistoryCatchUp.mayStartPrivate(30L * MINUTE * 1000L));
        // The same since as a run before: no bound in a private group (the client's own, below).
        assertTrue("private-start-same-since", NgcHistoryCatchUp.mayStartPrivate(2L * HOUR * 1000L));
        assertTrue("private-start-clock-back", NgcHistoryCatchUp.mayStartPrivate(-30L * 1000L));
    }

    @Test
    public void a_private_serve_holds_the_rows_the_private_serve_cases_say()
    {
        final List<ServeCase> cases = Arrays.asList(
                new ServeCase("private-serve-newest-first", "t1, t3, t2").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 5L * HOUR).text("t3", 4L * HOUR),
                new ServeCase("private-serve-up-to-now", "t1, t2, t3").inPrivate()
                        .text("t1", 10L).text("t2", 130L * MINUTE - 1L).text("t3", 3L * HOUR),
                new ServeCase("private-serve-since", "t2").inPrivate().since(10L * HOUR)
                        .text("t1", 10L * HOUR).text("t2", 10L * HOUR - 1L),
                new ServeCase("private-serve-plain", "none").inPrivate().packet(PLAIN_REQUEST).text("t1", 3L * HOUR),
                new ServeCase("private-serve-15", "none").inPrivate()
                        .packet(Arrays.copyOf(longRequest(NOW - DAY), 15)).text("t1", 3L * HOUR),
                new ServeCase("private-serve-future", "none").inPrivate().packet(longRequest(NOW + 1L))
                        .text("t1", 3L * HOUR),
                new ServeCase("private-serve-past-a-day", "t1").inPrivate().packet(longRequest(NOW - 30L * HOUR))
                        .text("t1", 23L * HOUR).text("t2", DAY),
                new ServeCase("private-serve-unknown-privacy", "none").inPrivate().privacyUnknown()
                        .text("t1", 3L * HOUR),
                new ServeCase("private-serve-unsigned", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).unsigned(),
                new ServeCase("private-serve-private", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).privately(),
                new ServeCase("private-serve-deleted", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).deleted(),
                new ServeCase("private-serve-edited", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).edited(),
                new ServeCase("private-serve-second-hand", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).secondHand(),
                new ServeCase("private-serve-ending", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).ending(),
                new ServeCase("private-serve-askers-own", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).askers(),
                new ServeCase("private-serve-kept-out", "t1").inPrivate()
                        .text("t1", 3L * HOUR).text("t2", 4L * HOUR).keptOut(),
                new ServeCase("private-serve-files", "t1 | f1").inPrivate().file("f1", 3L * HOUR).text("t1", 5L * HOUR),
                new ServeCase("private-record-serve-recent", "t1 | f1").inPrivate()
                        .file("f1", 10L * MINUTE).text("t1", 3L * HOUR),
                new ServeCase("private-record-serve-unsigned", "t1 | f2").inPrivate()
                        .file("f1", 3L * HOUR).unsigned().file("f2", 4L * HOUR).text("t1", 5L * HOUR),
                new ServeCase("private-record-serve-before-seen", "t1 | f1").inPrivate().firstSeen(6L * HOUR)
                        .text("t1", 4L * HOUR).file("f1", 5L * HOUR).file("f2", 7L * HOUR),
                new ServeCase("private-record-serve-kept-out", "t1 | f2").inPrivate()
                        .file("f1", 3L * HOUR).keptOut().file("f2", 4L * HOUR).text("t1", 5L * HOUR),
                new ServeCase("private-record-serve-askers-own", "t1").inPrivate()
                        .file("f1", 3L * HOUR).askers().text("t1", 5L * HOUR),
                new ServeCase("private-record-serve-ending", "t1").inPrivate()
                        .file("f1", 3L * HOUR).ending().text("t1", 5L * HOUR),
                texts(new ServeCase("private-record-serve-after-texts", "500 texts, r001 to r500 | f1").inPrivate(),
                      501, 200L).file("f1", 4L * HOUR),
                new ServeCase("private-serve-before-seen", "t1").inPrivate().firstSeen(6L * HOUR)
                        .text("t1", 5L * HOUR).text("t2", 6L * HOUR).text("t3", 7L * HOUR),
                new ServeCase("private-serve-never-seen", "none").inPrivate().firstSeen(-1L).text("t1", 3L * HOUR),
                new ServeCase("private-serve-banned", "none").inPrivate().banned().text("t1", 3L * HOUR),
                new ServeCase("private-serve-again", "none").inPrivate().lastServe(30L * MINUTE - 1L)
                        .text("t1", 3L * HOUR),
                new ServeCase("private-serve-after-30-min", "t1").inPrivate().lastServe(30L * MINUTE)
                        .text("t1", 3L * HOUR),
                new ServeCase("private-serve-clock-back", "t1").inPrivate().lastServe(-30L).text("t1", 3L * HOUR),
                texts(new ServeCase("private-serve-500-rows", "500 texts, r001 to r500").inPrivate(), 501, 200L),
                texts(new ServeCase("private-serve-512-kib", "374 texts, r001 to r374").inPrivate(), 374, 1_400L)
                        .text("r375", 3L * HOUR + 375L).bytes(1_000L).text("r376", 3L * HOUR + 376L).bytes(100L));
        for (final ServeCase c : cases)
        {
            assertEquals(c.name, c.want, c.run());
        }
    }

    @Test
    public void a_client_takes_a_row_of_a_private_group_as_the_private_take_cases_say()
    {
        for (final Object[] c : PRIVATE_TAKE)
        {
            assertEquals((String) c[0], c[7], privateTaken((String) c[1], (Boolean) c[2], (Boolean) c[3], (Long) c[4],
                                                            (Long) c[5], (Long) c[6]));
        }
    }

    @Test
    public void the_first_row_taken_ends_a_catch_up_of_a_private_group_as_the_private_answer_cases_say()
    {
        assertEquals("private-answer-fresh", "answered", answerOf(true, 10L * MINUTE));
        assertEquals("private-answer-old", "answered", answerOf(true, 3L * HOUR));
        assertEquals("private-answer-public-fresh", "going on", answerOf(false, 10L * MINUTE));
    }

    @Test
    public void a_private_group_is_asked_after_60_s_away_and_serves_its_catch_up_only_from_the_members_asked()
    {
        final Phone phone = phone(members(SIX, 6));
        phone.isPublic = false;
        phone.isPrivate = true;
        // 60 s old as it was read: no long request, though 10 s pass before the client looks.
        phone.newestMs = NOW_MS - 60_000L;
        requestAndRun(phone);
        assertEquals("", phone.pairs());
        // A second older: the first pair, from that row less 5 minutes; the 130 minutes are no bound here.
        phone.newestMs = phone.nowMs - 61_000L;
        final long since = phone.newestMs / 1000L - 5L * MINUTE;
        final long started = requestAndRun(phone);
        assertEquals("m1 m2", phone.pairs());
        assertEquals(since, (long) phone.asked.get(0)[2]);
        // From the members asked only, from since on, while 60 s did not pass since the request or the last row.
        assertTrue(NgcHistoryCatchUpClient.takesPrivate(GROUP, "m1", since));
        assertFalse(NgcHistoryCatchUpClient.takesPrivate(GROUP, "m1", since - 1L));
        assertFalse(NgcHistoryCatchUpClient.takesPrivate(GROUP, "m3", since));
        // A proved row older than 130 minutes answers a public group's catch-up (C6 rule 35), not this one.
        NgcHistoryCatchUpClient.rowCame(GROUP, "m1", 3L * HOUR);
        phone.runUntil(started + 1L);
        assertTrue(phone.ended.isEmpty());
        phone.runUntil(started + 50_000L);
        phone.answer(GROUP, "m1", since + 10L);
        phone.runUntil(started + 50_000L);
        assertEquals("the first row taken ends it", Collections.singletonList("answered"), phone.ended);
        phone.runUntil(started + 60_000L);
        assertTrue("the 60th second still counts", NgcHistoryCatchUpClient.takesPrivate(GROUP, "m2", since));
        phone.runUntil(started + 60_001L);
        assertTrue("its row kept the member's catch-up open", NgcHistoryCatchUpClient.takesPrivate(GROUP, "m1", since));
        assertFalse("not the other's", NgcHistoryCatchUpClient.takesPrivate(GROUP, "m2", since));
        phone.runUntil(started + 110_001L);
        assertFalse(NgcHistoryCatchUpClient.takesPrivate(GROUP, "m1", since));
        assertEquals("no next pair after the answer", "m1 m2", phone.pairs());
        // Once in 30 minutes, whatever its since; then the same since again.
        phone.newestMs -= 1000L;
        phone.runUntil(started + 30L * MINUTE * 1000L - 1L - NgcHistoryCatchUpClient.START_DELAY_MS);
        requestAndRun(phone);
        assertEquals("m1 m2", phone.pairs());
        phone.newestMs += 1000L;
        phone.runUntil(started + 30L * MINUTE * 1000L - NgcHistoryCatchUpClient.START_DELAY_MS);
        requestAndRun(phone);
        assertEquals("m1 m2 | m1 m2", phone.pairs());
        assertEquals(since, (long) phone.asked.get(2)[2]);
    }

    @Test
    public void a_look_of_a_private_group_that_found_nobody_to_ask_keeps_the_row_it_read()
    {
        final Phone phone = phone(new String[][]{{"m1", "online"}, {"m2", "known"}});
        phone.isPublic = false;
        phone.isPrivate = true;
        phone.newestMs = NOW_MS - 5L * MINUTE * 1000L;
        requestAndRun(phone);
        assertEquals(Collections.singletonList("no one left"), phone.ended);
        // A member whose key is known comes online a minute on, and rule 73 brought a row 10 s old meanwhile: the look
        // starts from the row the first look read.
        phone.online.add("m2");
        phone.runUntil(phone.nowMs + 60_000L);
        phone.newestMs = phone.nowMs - 10_000L;
        requestAndRun(phone);
        assertEquals("m2", phone.pairs());
        assertEquals((NOW_MS - 5L * MINUTE * 1000L) / 1000L - 5L * MINUTE, (long) phone.asked.get(0)[2]);
    }

    /**
     * As the receive paths take a row in a private group: no file there (NgcHistoryPrivacy.takesRecent), a 01 02 only
     * with its 02 02 verified (HelperGroup) and a 02 53 only signed and verified (GroupFileRecordClient.take, whose
     * cases GroupFileRecordClientTest runs), each only from a member asked, within the 60 s and from since on
     * (NgcHistoryCatchUp.privateTakes); none older than 130 minutes notifies.
     */
    private static String privateTaken(final String kind, final boolean proved, final boolean asked,
                                       final long waited, final long ago, final long sinceAgo)
    {
        if ("file".equals(kind) || !proved || !asked
            || !NgcHistoryCatchUp.privateTakes(NOW - sinceAgo, waited * 1000L, NOW - ago, NOW))
        {
            return "drop";
        }
        return (ago > TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK) ? "take, silent" : "take";
    }

    /**
     * A catch-up of a private group or of a public one asks m1 and m2; 10 s on, a row of m1's this old comes, its
     * author's signature proving it: how the catch-up stands just before its look a minute on.
     */
    private static String answerOf(final boolean privateGroup, final long ageSeconds)
    {
        final Phone phone = phone(members(SIX, 2));
        phone.isPublic = !privateGroup;
        phone.isPrivate = privateGroup;
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        final long started = requestAndRun(phone);
        assertEquals("m1 m2", phone.pairs());
        phone.runUntil(started + 10_000L);
        phone.answer(GROUP, "m1", phone.nowMs / 1000L - ageSeconds);
        phone.runUntil(started + NgcHistoryCatchUp.ASK_WAIT_MS - 1L);
        return phone.ended.isEmpty() ? "going on" : phone.ended.get(0);
    }

    private static void assertAsks(final String name, final String want, final String[][] members,
                                   final Map<String, Long> answers)
    {
        final Phone phone = phone(members);
        phone.newestMs = NOW_MS - 5L * HOUR * 1000L;
        phone.answers.putAll(answers);
        requestAndRun(phone);
        phone.runUntil(phone.nowMs + 10L * MINUTE * 1000L);
        assertEquals(name, 1, phone.ended.size());
        final String pairs = phone.pairs();
        assertEquals(name, want, pairs.isEmpty() ? phone.ended.get(0) : pairs + ", " + phone.ended.get(0));
    }

    /** The first {@code count} members, online and known; the others not in the group. */
    private static String[][] members(final String[] names, final int count)
    {
        final String[][] out = new String[count][];
        for (int i = 0; i < count; i++)
        {
            out[i] = new String[]{names[i], "online", "known"};
        }
        return out;
    }

    private static Map<String, Long> answer(final String member, final long afterSeconds)
    {
        final Map<String, Long> out = new HashMap<>();
        if (member != null)
        {
            out.put(member, afterSeconds);
        }
        return out;
    }

    /** A phone of the group GROUP with these members, the client's device for the test. */
    private static Phone phone(final String[][] members)
    {
        final Phone phone = new Phone();
        for (final String[] m : members)
        {
            final List<String> flags = Arrays.asList(m).subList(1, m.length);
            if (flags.contains("online"))
            {
                phone.online.add(m[0]);
            }
            if (flags.contains("known"))
            {
                phone.known.add(m[0]);
            }
        }
        NgcHistoryCatchUpClient.useForTest(phone);
        return phone;
    }

    /** A request for the history of GROUP, and the client's thread run until its look to start is done: its time. */
    private static long requestAndRun(final Phone phone)
    {
        NgcHistoryCatchUpClient.requested(GROUP);
        phone.runUntil(phone.nowMs + NgcHistoryCatchUpClient.START_DELAY_MS);
        return phone.nowMs;
    }

    /**
     * A phone for NgcHistoryCatchUpClient, kept in memory: its clock, the newest row of its group, the members online
     * and whose keys it knows, the long requests it sent and the catch-ups that ended, and the client's one thread,
     * which a test runs by hand ({@link #runUntil}). The answer a test sets for a member comes that many seconds after
     * it was asked, before what the thread has due then. GroupLongCatchUpRequestTest and GroupRelayedHistoryTest ask
     * with one too.
     */
    static class Phone implements NgcHistoryCatchUpClient.Device
    {
        long nowMs = NOW_MS;
        boolean isPublic = true;
        /** A private group (docs/NETWORK.md rule 74): set with isPublic false. */
        boolean isPrivate;
        long newestMs;
        int newestReads;
        final List<String> online = new ArrayList<>();
        final Set<String> known = new HashSet<>();
        /** The seconds after it was asked that the answer of a member comes. */
        final Map<String, Long> answers = new HashMap<>();
        /** Each long request: when, to whom, from when. */
        final List<Object[]> asked = new ArrayList<>();
        /** How each catch-up ended. */
        final List<String> ended = new ArrayList<>();
        /** What is due on the client's thread: when, before others then (0) or not (1), the order it came in. */
        private final List<Object[]> due = new ArrayList<>();
        private long order;

        @Override
        public long nowMs()
        {
            return nowMs;
        }

        @Override
        public boolean isPublic(final String groupId)
        {
            return isPublic;
        }

        @Override
        public boolean isPrivate(final String groupId)
        {
            return isPrivate;
        }

        @Override
        public long newestMs(final String groupId)
        {
            newestReads++;
            return newestMs;
        }

        @Override
        public List<String> online(final String groupId)
        {
            return new ArrayList<>(online);
        }

        @Override
        public boolean knows(final String groupId, final String member)
        {
            return known.contains(member);
        }

        @Override
        public void ask(final String groupId, final String member, final long since)
        {
            asked.add(new Object[]{nowMs, member.toLowerCase(Locale.ROOT), since});
            final Long after = answers.get(member.toLowerCase(Locale.ROOT));
            if (after != null)
            {
                add(nowMs + after * 1000L, 0, () -> answer(groupId, member, nowMs / 1000L - 3L * HOUR));
            }
        }

        @Override
        public void ended(final String groupId, final int end, final int pairs)
        {
            ended.add(end == NgcHistoryCatchUp.Asking.ANSWERED ? "answered"
                      : end == NgcHistoryCatchUp.Asking.THREE_PAIRS ? "three pairs"
                      : end == NgcHistoryCatchUp.Asking.NO_ONE_LEFT ? "no one left" : "going on");
        }

        @Override
        public void schedule(final Runnable r, final long delayMs)
        {
            add(nowMs + delayMs, 1, r);
        }

        /**
         * A row of the member's, of time {@code tsSeconds}, its author's signature proving it, as the app's receive path
         * hands it on: in a private group only when the catch-up takes it there (HelperGroup).
         */
        void answer(final String groupId, final String member, final long tsSeconds)
        {
            if (!isPrivate)
            {
                NgcHistoryCatchUpClient.rowCame(groupId, member, nowMs / 1000L - tsSeconds);
            }
            else if (NgcHistoryCatchUpClient.takesPrivate(groupId, member, tsSeconds))
            {
                NgcHistoryCatchUpClient.privateRowCame(groupId, member);
            }
        }

        /** Runs what is due on the client's thread until {@code untilMs}, in its order, the clock with it. */
        void runUntil(final long untilMs)
        {
            while (true)
            {
                Object[] next = null;
                for (final Object[] d : due)
                {
                    if ((Long) d[0] <= untilMs && (next == null || before(d, next)))
                    {
                        next = d;
                    }
                }
                if (next == null)
                {
                    break;
                }
                due.remove(next);
                nowMs = Math.max(nowMs, (Long) next[0]);
                ((Runnable) next[3]).run();
            }
            nowMs = Math.max(nowMs, untilMs);
        }

        /** The members asked, as the vectors write them: a pair asked at once, the pairs apart by "|". */
        String pairs()
        {
            final StringBuilder out = new StringBuilder();
            for (int i = 0; i < asked.size(); i++)
            {
                if (i > 0)
                {
                    out.append(asked.get(i)[0].equals(asked.get(i - 1)[0]) ? " " : " | ");
                }
                out.append(asked.get(i)[1]);
            }
            return out.toString();
        }

        private void add(final long atMs, final int first, final Runnable r)
        {
            due.add(new Object[]{atMs, first, order++, r});
        }

        private static boolean before(final Object[] a, final Object[] b)
        {
            if (!a[0].equals(b[0]))
            {
                return (Long) a[0] < (Long) b[0];
            }
            if (!a[1].equals(b[1]))
            {
                return (Integer) a[1] < (Integer) b[1];
            }
            return (Long) a[2] < (Long) b[2];
        }
    }

    /** What the receive paths make of a row: by its age (NgcHistoryCatchUp.byAge), then by its proof. */
    private static String taken(final boolean proved, final long ageSeconds)
    {
        final int byAge = NgcHistoryCatchUp.byAge(ageSeconds);
        if (byAge == NgcHistoryCatchUp.AGE_DROPPED || (byAge == NgcHistoryCatchUp.AGE_PROVED && !proved))
        {
            return "drop";
        }
        return (ageSeconds > TRIFAGlobals.TOX_NGC_HISTORY_SYNC_MAX_SECONDS_BACK) ? "take, silent" : "take";
    }
}
