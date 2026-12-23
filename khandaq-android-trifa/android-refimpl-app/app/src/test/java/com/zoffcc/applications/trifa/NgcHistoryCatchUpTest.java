package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md C6): the long catch-up of a public group's history, case by case as the shared vectors write
 * it (ngc_histsync_vectors.py, catchup-*). GroupRelayedHistoryTest and GroupFileRecordClientTest run its rows through
 * the receive paths of the app.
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

    @After
    public void tearDown()
    {
        NgcHistoryRequestPolicy.resetAllForTest();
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

        String run()
        {
            final NgcHistoryCatchUp.LongPart part = NgcHistoryCatchUp.longPart(
                    rows, NOW - sinceAgo, NOW_MS, (firstSeenAgo < 0L) ? 0L : (NOW - firstSeenAgo) * 1000L, ASKER, this);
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
            return NgcHistoryServePolicy.isServable(gm) && !ending.contains(nameOf(gm));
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
