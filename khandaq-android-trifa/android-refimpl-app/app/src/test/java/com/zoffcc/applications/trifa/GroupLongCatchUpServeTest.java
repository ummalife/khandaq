package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/NETWORK.md C6 rules 35 and 36): the long part of a serve as HelperGroup.sync_group_message_history
 * sends it, its database included (InMemoryOrma), with toxcore the stand-in GroupHistoryPrivacyTest.Tox. After the 130
 * minutes, the rows the member missed, newest first: a text with its 02 02 right before its 01 02, a file as its signed
 * record alone; nothing unsigned, edited, private, of the member's own, or written before this device first saw it, and
 * nothing to a member it never saw. One long part in 30 minutes, alone within the 20 s of the last serve. Its rows are
 * read only when there can be some, and at most the 2000 newest that it may hold. Which rows a long part holds, case by
 * case, is NgcHistoryCatchUpTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupLongCatchUpServeTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long ASKER = 5L;
    private static final long AUTHOR = 6L;
    private static final String ASKER_KEY = key("A5");
    private static final String AUTHOR_KEY = key("B6");
    private static final byte[] AUTHOR_HSK = filled(32, 0x3C);
    private static final byte[] GOOD_SIGNATURE = filled(64, 0x5A);
    private static final int PUBLIC = 0;
    private static final long MINUTE_MS = 60_000L;
    private static final long HOUR_MS = 60L * MINUTE_MS;
    private static final long DAY_MS = 24L * HOUR_MS;
    /** How long a packet that should not come is waited for: a packet of the history waits 50 to 100 ms. */
    private static final long QUIET_MS = 1_500L;
    /**
     * At most how long the packets that should come are waited for; the wait ends once they are all there. KHANDAQ
     * (28.12.2026): Robolectric runs every SQLite call of the JVM on one thread under one lock, and on a busy machine
     * one read of a serve of the history waited there more than 11 s, longer than its test waited.
     */
    private static final long WAIT_MS = 60_000L;

    private static final int RECENT = 0x0C000001;
    private static final int THREE_HOURS = 0x0C000003;
    private static final int UNSIGNED = 0x0C000004;
    private static final int ASKERS_OWN = 0x0C000005;
    private static final int EDITED = 0x0C000006;
    private static final int PRIVATE = 0x0C000007;
    private static final int PAST_A_DAY = 0x0C00001E;

    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryServeLedger.reset();
        NgcHistoryRequestPolicy.resetAllForTest();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x6C);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(700L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        GroupHistoryPrivacyTest.Tox.member(ASKER, ASKER_KEY, "Asker");
        GroupHistoryPrivacyTest.Tox.member(AUTHOR, AUTHOR_KEY, "Author");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Family";
        db.insertIntoGroupDB(g);
        // The author's history-signing key, learned live: its signature of a file verifies.
        GroupFileSignature.useForTest(null, new GroupFileSignature.Keys()
        {
            @Override
            public String ours(final String groupId)
            {
                return null;
            }

            @Override
            public byte[] sign(final String groupId, final byte[] preimage)
            {
                return null;
            }

            @Override
            public byte[] oursHsk(final String groupId)
            {
                return null;
            }

            @Override
            public byte[] theirs(final String groupId, final String memberKey)
            {
                return AUTHOR_KEY.equalsIgnoreCase(memberKey) ? AUTHOR_HSK : null;
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return Arrays.equals(sig, GOOD_SIGNATURE) && Arrays.equals(hskPub, AUTHOR_HSK);
            }
        }, null, null);
        now = System.currentTimeMillis();

        db.insertIntoGroupMessage(text(RECENT, AUTHOR_KEY, 10L * MINUTE_MS, false));
        db.insertIntoGroupMessage(text(THREE_HOURS, AUTHOR_KEY, 3L * HOUR_MS, true));
        db.insertIntoGroupMessage(file(0x33, 3L * HOUR_MS + 30L * MINUTE_MS, true));
        db.insertIntoGroupMessage(text(UNSIGNED, AUTHOR_KEY, 4L * HOUR_MS, false));
        db.insertIntoGroupMessage(file(0x44, 4L * HOUR_MS + 30L * MINUTE_MS, false));
        db.insertIntoGroupMessage(text(ASKERS_OWN, ASKER_KEY, 5L * HOUR_MS, true));
        final GroupMessage edited = text(EDITED, AUTHOR_KEY, 6L * HOUR_MS, true);
        edited.edited = true;
        db.insertIntoGroupMessage(edited);
        final GroupMessage privately = text(PRIVATE, AUTHOR_KEY, 7L * HOUR_MS, true);
        privately.private_message = 1;
        db.insertIntoGroupMessage(privately);
        db.insertIntoGroupMessage(text(PAST_A_DAY, AUTHOR_KEY, 30L * HOUR_MS, true));
    }

    @After
    public void tearDown()
    {
        GroupFileSignature.useForTest(null, null, null, null);
        NgcHistoryRequestPolicy.resetAllForTest();
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    @Test
    public void a_long_request_gets_the_130_minutes_then_the_signed_rows_it_missed_newest_first() throws Exception
    {
        seen(now - 2L * DAY_MS);
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT),
                                   "02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS),
                                   "02 53 signed 33"),
                     served(4));
    }

    @Test
    public void the_long_part_goes_alone_within_the_20_s_of_the_last_serve_and_once_in_30_minutes() throws Exception
    {
        seen(now - 2L * DAY_MS);
        // The serve a member gets when it comes back, 5 s ago.
        NgcHistoryRequestPolicy.allowRequest(group, ASKER_KEY, now - 5_000L);
        askLong();
        final List<String> alone = Arrays.asList("02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS),
                                                 "02 53 signed 33");
        assertEquals(alone, served(3));
        // Asked again at once: neither part.
        askLong();
        assertEquals(alone, served(3));
        // The last serve 25 s ago, the last long part 10 minutes ago: the 130 minutes alone.
        NgcHistoryRequestPolicy.resetAllForTest();
        NgcHistoryRequestPolicy.allowRequest(group, ASKER_KEY, now - 25_000L);
        NgcHistoryRequestPolicy.allowLongPart(group, ASKER_KEY, now - 10L * MINUTE_MS);
        askLong();
        final List<String> then = new ArrayList<>(alone);
        then.add("01 02 " + id(RECENT));
        assertEquals(then, served(4));
    }

    @Test
    public void a_member_never_seen_gets_the_130_minutes_alone() throws Exception
    {
        // Muted before this device saw it: recorded, never seen.
        seen(0L);
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT)), served(1));
    }

    @Test
    public void a_member_seen_three_hours_and_a_quarter_ago_gets_only_what_was_written_since() throws Exception
    {
        seen(now - 3L * HOUR_MS - 15L * MINUTE_MS);
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT),
                                   "02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS)),
                     served(3));
    }

    @Test
    public void a_long_part_is_not_read_for_a_member_never_seen() throws Exception
    {
        seen(0L);
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT)), served(1));
        assertEquals(Collections.emptyList(), longPartReads());
    }

    @Test
    public void a_long_part_is_not_read_for_a_member_first_seen_within_the_130_minutes() throws Exception
    {
        seen(now - HOUR_MS);
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT)), served(1));
        assertEquals(Collections.emptyList(), longPartReads());
    }

    @Test
    public void a_long_part_is_not_read_for_a_since_within_the_130_minutes() throws Exception
    {
        seen(now - 2L * DAY_MS);
        HelperGroup.sync_group_message_history(GroupHistoryPrivacyTest.Tox.group, ASKER, (now - HOUR_MS) / 1000L);
        assertEquals(Arrays.asList("01 02 " + id(RECENT)), served(1));
        assertEquals(Collections.emptyList(), longPartReads());
    }

    @Test
    public void a_long_part_reads_from_since_the_2000_newest_rows_of_text_and_file_first_hand_not_the_asker_s()
            throws Exception
    {
        seen(now - 2L * DAY_MS);
        askLong();
        served(4);
        final List<String> reads = longPartReads();
        assertEquals(1, reads.size());
        final String read = reads.get(0);
        assertTrue(read, read.contains(" and tox_group_peer_pubkey<>-1 and tox_group_peer_pubkey<>" + ASKER_KEY
                                       + " and was_synced=false and TRIFA_MESSAGE_TYPE>=0 and TRIFA_MESSAGE_TYPE<=1"
                                       + " and sent_timestamp>" + (now / 1000L - DAY_MS / 1000L) * 1000L
                                       + " and sent_timestamp<="));
        assertTrue(read, read.endsWith(" | order by sent_timestamp DESC , id DESC | limit 2000"));
        assertEquals(2000, NgcHistoryCatchUp.LONG_PART_READ);
    }

    @Test
    public void a_long_part_reads_from_the_first_sight_when_it_is_later_than_since() throws Exception
    {
        final long firstSeen = now - 3L * HOUR_MS - 15L * MINUTE_MS;
        seen(firstSeen);
        askLong();
        served(3);
        final List<String> reads = longPartReads();
        assertEquals(1, reads.size());
        assertTrue(reads.get(0), reads.get(0).contains(" and sent_timestamp>" + firstSeen + " and sent_timestamp<="));
    }

    @Test
    public void the_rows_its_read_leaves_out_take_no_place_of_the_2000() throws Exception
    {
        seen(now - 2L * DAY_MS);
        // Newer than the long part's text: as many rows as it reads each of the asker's own, second-hand, and of
        // neither text nor file; older: as many texts nobody signed, which it reads and leaves out.
        for (int i = 0; i < NgcHistoryCatchUp.LONG_PART_READ; i++)
        {
            final long newer = 2L * HOUR_MS + 30L * MINUTE_MS + i;
            db.insertIntoGroupMessage(text(0x0D000000 + i, ASKER_KEY, newer, true));
            final GroupMessage relayed = text(0x0E000000 + i, AUTHOR_KEY, newer, true);
            relayed.was_synced = true;
            db.insertIntoGroupMessage(relayed);
            final GroupMessage other = text(0x0F000000 + i, AUTHOR_KEY, newer, true);
            other.TRIFA_MESSAGE_TYPE = 2;
            db.insertIntoGroupMessage(other);
            db.insertIntoGroupMessage(text(0x0B000000 + i, AUTHOR_KEY, 10L * HOUR_MS + i, false));
        }
        askLong();
        assertEquals(Arrays.asList("01 02 " + id(RECENT),
                                   "02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS),
                                   "02 53 signed 33"),
                     served(4));
    }

    @Test
    public void a_plain_request_gets_the_130_minutes_alone() throws Exception
    {
        seen(now - 2L * DAY_MS);
        HelperGroup.sync_group_message_history(GroupHistoryPrivacyTest.Tox.group, ASKER);
        assertEquals(Arrays.asList("01 02 " + id(RECENT)), served(1));
    }

    @Test
    public void a_text_has_a_signed_copy_when_it_is_ours_or_its_author_s_signature_is_kept()
    {
        assertTrue(NgcSignedHistory.hasSignedCopy(text(THREE_HOURS, AUTHOR_KEY, 3L * HOUR_MS, true)));
        assertFalse(NgcSignedHistory.hasSignedCopy(text(UNSIGNED, AUTHOR_KEY, 4L * HOUR_MS, false)));
        final GroupMessage privately = text(PRIVATE, AUTHOR_KEY, 7L * HOUR_MS, true);
        privately.private_message = 1;
        assertFalse(NgcSignedHistory.hasSignedCopy(privately));
        // Ours: signed as it goes, unless its key or its words cannot be.
        final GroupMessage ours = text(0x0C000008, key("0E"), HOUR_MS, false);
        ours.direction = 1;
        assertTrue(NgcSignedHistory.hasSignedCopy(ours));
        ours.tox_group_peer_pubkey = "-1";
        assertFalse(NgcSignedHistory.hasSignedCopy(ours));
        ours.tox_group_peer_pubkey = key("0E");
        final char[] words = new char[NgcHistSigParser.MAX_TEXT_BYTES + 1];
        Arrays.fill(words, 'a');
        ours.text = new String(words);
        assertFalse(NgcSignedHistory.hasSignedCopy(ours));
    }

    @Test
    public void a_member_s_request_is_read_for_its_long_form()
    {
        final String main = read(JAVA + "MainActivity.java");
        assertInOrder(bare(body(main, "static void android_tox_callback_group_custom_private_packet_cb_method(")),
                      "if((data[6]==(byte)0x1)&&(data[7]==(byte)0x1)){if(NgcHistoryPrivacy.servesRecent(group_number))"
                      + "{NgcHistoryServeLedger.onHistoryRequested(",
                      "sync_group_message_history(group_number,peer_id,NgcHistoryCatchUp.readRequest(data,length,"
                      + "System.currentTimeMillis()/1000L));}");
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 31 and 37): neither part serves a row that an entry of the
     * group's moderation keeps out, nor the record of such a file: with the author purged up to three hours ago, the
     * text of ten minutes ago goes alone.
     */
    @Test
    public void neither_part_serves_what_a_purge_of_its_author_keeps_out() throws Exception
    {
        seen(now - 2L * DAY_MS);
        moderated(GroupModerationRules.Entry.purge(raw(AUTHOR_KEY), (now - 3L * HOUR_MS) / 1000L));
        try
        {
            askLong();
            assertEquals(Collections.singletonList("01 02 " + id(RECENT)), served(1));
        }
        finally
        {
            GroupModeration.use(null);
        }
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 37): a ban hides nothing written before it, and a text
     * this device holds of the author dated after it, kept before the ban came, is shown here and served by no way.
     */
    @Test
    public void a_ban_leaves_what_was_written_before_it_to_serve_and_nothing_dated_after_it() throws Exception
    {
        seen(now - 2L * DAY_MS);
        moderated(GroupModerationRules.Entry.ban(raw(AUTHOR_KEY), (now - HOUR_MS) / 1000L));
        try
        {
            askLong();
            assertEquals(Arrays.asList("02 02 " + id(THREE_HOURS), "01 02 " + id(THREE_HOURS), "02 53 signed 33"),
                         served(3));
        }
        finally
        {
            GroupModeration.use(null);
        }
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 6 and rule 37): an entry takes effect when it is taken, in the
     * middle of a serve too. The long part is chosen before the 130 minutes go, and it asks of each row again as it
     * goes, as they do: a ban of the author taken as the first text of the long part goes, dated before the author's
     * rows that follow, stops those texts and the records of those files. What went stays, and the texts of another
     * member go.
     */
    @Test
    public void a_ban_taken_during_the_long_part_stops_the_rows_and_records_of_its_member_that_follow()
            throws Exception
    {
        final String other = key("C7");
        final int first = 0x0C000010;
        final int others = 0x0C000011;
        final int later = 0x0C000012;
        final int othersOlder = 0x0C000013;
        seen(now - 2L * DAY_MS);
        db.insertIntoGroupMessage(text(first, AUTHOR_KEY, 2L * HOUR_MS + 20L * MINUTE_MS, true));
        db.insertIntoGroupMessage(text(others, other, 2L * HOUR_MS + 40L * MINUTE_MS, true));
        db.insertIntoGroupMessage(text(later, AUTHOR_KEY, 3L * HOUR_MS + 45L * MINUTE_MS, true));
        db.insertIntoGroupMessage(file(0x35, 3L * HOUR_MS + 50L * MINUTE_MS, true));
        db.insertIntoGroupMessage(text(othersOlder, other, 4L * HOUR_MS + 10L * MINUTE_MS, true));
        // Nothing is held as the serve chooses its rows.
        moderated();
        takenAs("01 02 " + id(first), GroupModerationRules.Entry.ban(raw(AUTHOR_KEY), (now - 5L * HOUR_MS) / 1000L));
        try
        {
            askLong();
            // Without a check as each row goes, the author's texts THREE_HOURS and later and the records of the files
            // 33 and 35 go after the ban too.
            assertEquals(Arrays.asList("01 02 " + id(RECENT),
                                       "02 02 " + id(first), "01 02 " + id(first),
                                       "02 02 " + id(others), "01 02 " + id(others),
                                       "02 02 " + id(othersOlder), "01 02 " + id(othersOlder)),
                         served(7));
        }
        finally
        {
            GroupModeration.use(null);
        }
    }

    // ---- the paths ----

    /** The long request of a member whose newest row is more than a day old: since is a day back. */
    private void askLong()
    {
        HelperGroup.sync_group_message_history(GroupHistoryPrivacyTest.Tox.group, ASKER, now / 1000L - DAY_MS / 1000L);
    }

    /** The reads of the database for a long part: the only ones bounded by the 130 minutes from above. */
    private List<String> longPartReads()
    {
        final List<String> out = new ArrayList<>();
        synchronized (db.groupMessageReads)
        {
            for (final String read : db.groupMessageReads)
            {
                if (read.contains(" and sent_timestamp<="))
                {
                    out.add(read);
                }
            }
        }
        return out;
    }

    /** These entries of the group's moderation held here, as GroupModerationAdmitsTest holds them. */
    private void moderated(final GroupModerationRules.Entry... entries)
    {
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.now = now;
        GroupModerationAdmitsTest.hold(world, group, entries);
    }

    /**
     * These entries taken as the packet {@code said} goes to the asker, as {@link #history} names it: on the serve's
     * thread, before it asks of the next row.
     */
    private void takenAs(final String said, final GroupModerationRules.Entry... entries)
    {
        GroupHistoryPrivacyTest.Tox.onNextSent = new Runnable()
        {
            /** How many packets of the history had gone at the last packet. */
            private int named = 0;

            @Override
            public void run()
            {
                final List<String> h = history();
                final boolean it = h.size() > named && said.equals(h.get(h.size() - 1));
                named = h.size();
                if (it)
                {
                    moderated(entries);
                }
                else
                {
                    GroupHistoryPrivacyTest.Tox.onNextSent = this;
                }
            }
        };
    }

    private static byte[] raw(final String keyHex)
    {
        return GroupContactPackets.fromHex(keyHex, GroupModerationRules.KEY_SIZE);
    }

    /** When this device first saw the asker in the group, 0 for never. */
    private void seen(final long firstSeenMs)
    {
        final GroupPeerDB p = new GroupPeerDB();
        p.group_identifier = group;
        p.tox_group_peer_pubkey = ASKER_KEY;
        p.peer_name = "Asker";
        p.first_join_timestamp = firstSeenMs;
        db.insertIntoGroupPeerDB(p);
    }

    /**
     * What went to the asker of the history, once there is as much as expected and a while longer for any that should
     * not have gone: a 01 02 and a 02 02 by the message id of their text, a 02 53 by the first byte of its file's id.
     */
    private static List<String> served(final int expected) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (history().size() < expected && System.currentTimeMillis() < until)
        {
            Thread.sleep(25L);
        }
        Thread.sleep(QUIET_MS);
        return history();
    }

    private static List<String> history()
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] p : GroupHistoryPrivacyTest.Tox.packetsTo(ASKER))
        {
            if (p.length >= 12 && (p[6] == 0x01 || p[6] == 0x02) && p[7] == 0x02)
            {
                out.add(String.format(Locale.ROOT, "%02x 02 %02x%02x%02x%02x", p[6], p[8], p[9], p[10], p[11]));
            }
            else if (p.length > GroupFileRecord.AT_FLAGS && p[6] == 0x02 && p[7] == GroupFileRecord.NGC_PKT_FILE_RECORD)
            {
                final boolean signed = (p[GroupFileRecord.AT_FLAGS] & GroupFileRecord.FLAG_SIGNED) != 0;
                out.add(String.format(Locale.ROOT, "02 53 %s%02x", signed ? "signed " : "",
                                      p[GroupFileRecord.AT_FILE_ID]));
            }
        }
        return out;
    }

    /** A text of a member that came to this device live, {@code agoMs} ago, with its author's signature or not. */
    private GroupMessage text(final int msgId, final String author, final long agoMs, final boolean signed)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.tox_group_peername = "Author";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.was_synced = false;
        m.message_id_tox = id(msgId);
        m.text = "Text " + id(msgId);
        m.sent_timestamp = now - agoMs;
        m.rcvd_timestamp = m.sent_timestamp;
        if (signed)
        {
            m.author_sig = hex(GOOD_SIGNATURE);
            m.author_sig_ts = m.sent_timestamp / 1000L;
        }
        return m;
    }

    /** A file of the author's that came live, {@code agoMs} ago, its signature kept or none; its id all {@code b}. */
    private GroupMessage file(final int b, final long agoMs, final boolean signed)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = AUTHOR_KEY;
        m.tox_group_peername = "Author";
        m.direction = 0;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.was_synced = false;
        m.msg_id_hash = hex(filled(32, b)).toUpperCase(Locale.ROOT);
        m.file_name = String.format(Locale.ROOT, "file-%02x.jpg", b);
        m.file_name_came = m.file_name;
        m.filesize = 400_000L;
        m.sent_timestamp = now - agoMs;
        m.rcvd_timestamp = m.sent_timestamp;
        if (signed)
        {
            m.file_sig = hex(GOOD_SIGNATURE);
            m.file_sig_ts = m.sent_timestamp / 1000L;
            m.file_sha256 = hex(filled(32, 0x11));
            m.file_tail_sha256 = hex(NgcHistSig.sha256Public(new byte[0]));
        }
        return m;
    }

    private static String id(final int msgId)
    {
        return String.format(Locale.ROOT, "%08x", msgId);
    }

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
    }

    private static byte[] filled(final int n, final int b)
    {
        final byte[] out = new byte[n];
        Arrays.fill(out, (byte) b);
        return out;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder sb = new StringBuilder();
        for (final byte x : bytes)
        {
            sb.append(String.format(Locale.ROOT, "%02x", x));
        }
        return sb.toString();
    }
}
