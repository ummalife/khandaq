package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowSystemClock;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Counted;
import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Tox;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-03): what a member's text costs on Android as toxcore's callback hands it to the app
 * (android_tox_callback_group_message_cb_method_wrapper), and a row of the history a member serves
 * (handle_incoming_sync_group_message), counted with 10, 100 and 500 members online, as GroupJoinExitCostTest counts
 * a join: toxcore is its stand-in {@link Tox}, which counts every call the app makes into it, by name, and the
 * database its in-memory {@link Counted}, which counts every query, by name. The counts are the measure; the times
 * are of the JVM and of an in-memory database, and only rank the sizes.
 *
 * <p>A text read toxcore's whole list of peers for the mesh of the group (on_group_message_received_from_peer), walked
 * it up to its sender for the name of the sender and again for the name its notification gives, and read it twice
 * more for the log of the mesh when no chat of the group was open; and it read again every file of its sender
 * (retry_pending_incoming_group_files_for_peer): about 2 500 calls into toxcore with 500 online, 1 500 with its chat
 * open. A row of the history walked the list up to three times, for the number, the name and the role of its author.
 * Each costs what it needs, whatever the number online: the mesh is read once a second
 * (HelperGroup.GROUP_MAINTENANCE_INTERVAL_MS), the sender is the peer the callback names, the author and the member a
 * notification names are asked of toxcore by key, and a member's files are asked for again once in 15 s of their
 * texts, at once when they join or come back.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupTextCostTest
{
    /** Calls into toxcore one text or one row of the history may make, with any number online: as a join. */
    static final long JNI_PER_TEXT = GroupJoinExitCostTest.JNI_PER_EVENT;
    /** Database queries one text or one row of the history may make, with any number online. */
    static final long DB_PER_TEXT = 32L;
    /** How long a member's texts do not ask for their files again (HelperGroup), on the clock of the phone. */
    private static final Duration FILES_WINDOW = Duration.ofSeconds(15);

    private static final int FILE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
    /** The tag of HelperGroup's log. */
    private static final String LOG = "trifa.Hlp.Group";

    private final boolean started = TrifaToxService.is_tox_started;
    private GroupMessageListActivity openBefore;
    private String openIdBefore;
    /** The id of the next text, for each group of a test: toxcore's ids follow one another. */
    private long nextId;

    @Before
    public void setUp()
    {
        openBefore = MainActivity.group_message_list_activity;
        openIdBefore = GroupMessageListActivity.group_id;
        MainActivity.group_message_list_activity = null;
    }

    @After
    public void tearDown()
    {
        MainActivity.group_message_list_activity = openBefore;
        GroupMessageListActivity.group_id = openIdBefore;
        TrifaToxService.is_tox_started = started;
        TrifaToxService.orma = null;
        Tox.COUNTED = null;
        Tox.reset(-1L, new byte[32]);
        HelperGroup.forget_all_group_peer_files_asked();
    }

    @Test
    public void a_text_costs_the_same_with_10_100_and_500_online()
    {
        final int[] sizes = {10, 100, 500};
        final List<long[]> rows = new ArrayList<>();
        for (final int online : sizes)
        {
            rows.add(texts(online));
        }
        for (int i = 0; i < sizes.length; i++)
        {
            final long[] cost = rows.get(i);
            assertTrue(sizes[i] + " online: text jni " + cost[0], cost[0] <= JNI_PER_TEXT);
            assertTrue(sizes[i] + " online: text db " + cost[1], cost[1] <= DB_PER_TEXT);
            assertTrue(sizes[i] + " online: open text jni " + cost[2], cost[2] <= JNI_PER_TEXT);
            assertTrue(sizes[i] + " online: open text db " + cost[3], cost[3] <= DB_PER_TEXT);
            // Its sender is the peer the callback names: toxcore is asked for a peer by key once at most, for the
            // name its notification gives.
            assertTrue(sizes[i] + " online: lookups by key " + cost[4], cost[4] <= 1L);
            // The mesh is read again a second on, for every member listed.
            assertTrue(sizes[i] + " online: the mesh a second on " + cost[5], cost[5] >= sizes[i]);
        }
        // Not a step per member online: what a text costs with 500 online is what it costs with 10.
        assertTrue("text jni grows", rows.get(2)[0] <= rows.get(0)[0] + 4);
        assertTrue("text db grows", rows.get(2)[1] <= rows.get(0)[1] + 4);
        assertTrue("open text jni grows", rows.get(2)[2] <= rows.get(0)[2] + 4);
        assertTrue("open text db grows", rows.get(2)[3] <= rows.get(0)[3] + 4);
    }

    @Test
    public void a_row_of_the_history_costs_the_same_with_10_100_and_500_online()
    {
        final int[] sizes = {10, 100, 500};
        final List<long[]> rows = new ArrayList<>();
        for (final int online : sizes)
        {
            rows.add(history(online));
        }
        for (int i = 0; i < sizes.length; i++)
        {
            final long[] cost = rows.get(i);
            assertTrue(sizes[i] + " online: listed author jni " + cost[0], cost[0] <= JNI_PER_TEXT);
            assertTrue(sizes[i] + " online: listed author db " + cost[1], cost[1] <= DB_PER_TEXT);
            assertTrue(sizes[i] + " online: author not listed jni " + cost[2], cost[2] <= JNI_PER_TEXT);
            assertTrue(sizes[i] + " online: author not listed db " + cost[3], cost[3] <= DB_PER_TEXT);
            assertEquals(sizes[i] + " online: rows kept", 6L, cost[4]);
        }
        assertTrue("listed author jni grows", rows.get(2)[0] <= rows.get(0)[0] + 4);
        assertTrue("author not listed jni grows", rows.get(2)[2] <= rows.get(0)[2] + 4);
        assertTrue("listed author db grows", rows.get(2)[1] <= rows.get(0)[1] + 4);
        assertTrue("author not listed db grows", rows.get(2)[3] <= rows.get(0)[3] + 4);
    }

    /**
     * A member's files are asked for again (retry_pending_incoming_group_files_for_peer) once in 15 s of their texts,
     * and of reads of the list of members (the maintenance's, the screen of the members); at once when they join, and
     * when they come back after they went, within the 15 s.
     */
    @Test
    public void a_members_files_are_asked_for_once_in_15_s_of_their_texts_and_at_once_when_they_join_or_come_back()
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final long sender = 10L;
        final String key = GroupPresenceCostTest.key(10);
        theirFile(db, group, key);

        final int before = asks(db, key);
        for (int i = 0; i < 20; i++)
        {
            text(sender);
        }
        assertTrue("20 texts asked " + (asks(db, key) - before) + " times", asks(db, key) - before <= 1);
        HelperGroup.sync_group_peers_from_tox_to_db(Tox.group);
        HelperGroup.collect_group_members_for_display(group);
        assertTrue("and the reads of the list " + (asks(db, key) - before), asks(db, key) - before <= 1);

        // 15 s on, their next text asks again, once.
        ShadowSystemClock.advanceBy(FILES_WINDOW);
        int at = asks(db, key);
        text(sender);
        text(sender);
        assertEquals("15 s on", at + 1, asks(db, key));

        // They join again, within the 15 s: asked at once.
        at = asks(db, key);
        MainActivity.android_tox_callback_group_peer_join_cb_method(Tox.group, sender);
        assertEquals("a join", at + 1, asks(db, key));

        // Their app closes and they come back, within the 15 s: their first text asks at once, the next does not.
        Tox.exit(sender);
        MainActivity.android_tox_callback_group_peer_exit_cb_method(
                Tox.group, sender, ToxVars.Tox_Group_Exit_Type.TOX_GROUP_EXIT_TYPE_QUIT.value);
        Tox.member(sender, key, "Member 10");
        at = asks(db, key);
        text(sender);
        assertEquals("back", at + 1, asks(db, key));
        text(sender);
        assertEquals("back, the next text", at + 1, asks(db, key));
    }

    /**
     * A text in the background logs the mesh of the group in its summary line, as before, and in no line per member;
     * and the lines of a text that the QA scripts read (group_msg_recv, group_message_cb:recv) are as they were.
     */
    @Test
    public void a_text_in_the_background_logs_the_mesh_in_its_summary_line_and_the_lines_the_scripts_read()
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final String shortId = HelperGroup.group_identifier_short(group, false);
        text(10L);
        ShadowLog.clear();
        final long id = text(10L);

        final List<String> mesh = new ArrayList<>();
        String received = null;
        String stored = null;
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag(LOG))
        {
            if (item.msg.startsWith("group_peer_mesh:"))
            {
                mesh.add(item.msg);
            }
            else if (item.msg.startsWith("group_msg_recv:"))
            {
                received = item.msg;
            }
            else if (item.msg.startsWith("group_message_cb:recv"))
            {
                stored = item.msg;
            }
        }
        assertEquals(String.valueOf(mesh), List.of(
                "group_peer_mesh:summary gn=" + Tox.group + " id=" + shortId + " reason=msg_recv group_conn=1"
                + " tox_peers=10 listed=10 fanout=10 direct=10 relay=0 none=0"), mesh);
        final String words = "Text " + id;
        assertTrue(received, received != null && received.matches(
                "group_msg_recv:ts=\\d+ gn=" + Tox.group + " peer=10 gid=" + shortId + " tox_msg_id=" + id
                + " text_len=" + words.length() + " text=" + words));
        assertTrue(stored, stored != null && stored.matches(
                "group_message_cb:recv gn=" + Tox.group + " peer=10 gid=" + shortId + " new_msg_id=\\d+ text_len="
                + words.length()));
    }

    /** A text keeps the name toxcore has now for the peer that sent it, not the one of another member. */
    @Test
    public void a_text_keeps_the_name_toxcore_has_for_its_sender()
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        // Renamed since the list was read: the name toxcore has now, not the one of the table of members.
        Tox.member(3L, GroupPresenceCostTest.key(3), "Member 3, renamed");
        final long id = text(3L);
        GroupMessage row = null;
        for (final GroupMessage m : db.selectFromGroupMessage().message_id_toxEq(
                HelperGeneric.fourbytes_of_long_to_hex(id)).toList())
        {
            row = m;
        }
        assertTrue(row != null);
        assertEquals(GroupPresenceCostTest.key(3), row.tox_group_peer_pubkey);
        assertEquals("Member 3, renamed", row.tox_group_peername);
    }

    // ---- the measures ----

    /**
     * {text jni, text db, open text jni, open text db, lookups by key of a text, mesh reads of a text a second on} of
     * the last member's third text in a row, in a private group with {@code online} members listed: its chat in the
     * background, then open; then a text a second later.
     */
    private long[] texts(final int online)
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, online, 0);
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final long sender = online;
        final long[] cost = new long[6];
        Map<String, Long> background = null;
        for (int i = 0; i < 3; i++)
        {
            GroupJoinExitCostTest.start(db);
            text(sender);
            cost[0] = Tox.CALLS.get();
            cost[1] = db.queries.get();
            background = GroupJoinExitCostTest.calls(db);
        }
        Map<String, Long> open = null;
        MainActivity.group_message_list_activity = Robolectric.buildActivity(GroupMessageListActivity.class).get();
        GroupMessageListActivity.group_id = group;
        try
        {
            for (int i = 0; i < 3; i++)
            {
                GroupJoinExitCostTest.start(db);
                text(sender);
                cost[2] = Tox.CALLS.get();
                cost[3] = db.queries.get();
                open = GroupJoinExitCostTest.calls(db);
            }
        }
        finally
        {
            MainActivity.group_message_list_activity = null;
        }
        cost[4] = Math.max(byKey(background), byKey(open));

        ShadowSystemClock.advanceBy(Duration.ofMillis(HelperGroup.GROUP_MAINTENANCE_INTERVAL_MS));
        GroupJoinExitCostTest.start(db);
        text(sender);
        final Long mesh = GroupJoinExitCostTest.calls(db).get("tox_group_peer_get_connection_status");
        cost[5] = mesh == null ? 0L : mesh;
        TrifaToxService.is_tox_started = false;
        Tox.COUNTED = null;

        System.out.println(String.format(Locale.ROOT, "PWR03 android online=%d text jni=%d db=%d | open jni=%d db=%d"
                                                      + " | by key %d | a second on: mesh %d", online, cost[0],
                                         cost[1], cost[2], cost[3], cost[4], cost[5]));
        System.out.println("PWR03 android online=" + online + " text calls " + background);
        System.out.println("PWR03 android online=" + online + " open text calls " + open);
        return cost;
    }

    /** How many times toxcore was asked for a peer by its key. */
    private static long byKey(final Map<String, Long> calls)
    {
        final Long byKey = calls.get("tox_group_peer_by_public_key");
        return byKey == null ? 0L : byKey;
    }

    /**
     * {listed author jni, listed author db, author not listed jni, author not listed db, rows kept} of the third row
     * in a row of the history member 1 serves, of the last member listed and of one toxcore does not list, in the
     * group made public (where the history comes).
     */
    private long[] history(final int online)
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, online, 0);
        Tox.PRIVACY = 0;
        TrifaToxService.is_tox_started = true;
        final long ts = System.currentTimeMillis() / 1000L - 1800L;
        final long[] cost = new long[5];
        Map<String, Long> listed = null;
        Map<String, Long> notListed = null;
        for (int i = 0; i < 3; i++)
        {
            final byte[] packet = historyRow(GroupPresenceCostTest.key(online), 0x0B000001 + i, ts + i,
                                             "Member " + online, "From the history " + i);
            GroupJoinExitCostTest.start(db);
            HelperGroup.handle_incoming_sync_group_message(Tox.group, 1L, packet, packet.length);
            cost[0] = Tox.CALLS.get();
            cost[1] = db.queries.get();
            listed = GroupJoinExitCostTest.calls(db);
        }
        for (int i = 0; i < 3; i++)
        {
            final byte[] packet = historyRow(GroupPresenceCostTest.key(online + 50), 0x0C000001 + i, ts + i,
                                             "Gone", "Before they left " + i);
            GroupJoinExitCostTest.start(db);
            HelperGroup.handle_incoming_sync_group_message(Tox.group, 1L, packet, packet.length);
            cost[2] = Tox.CALLS.get();
            cost[3] = db.queries.get();
            notListed = GroupJoinExitCostTest.calls(db);
        }
        TrifaToxService.is_tox_started = false;
        Tox.COUNTED = null;
        long kept = 0;
        for (final GroupMessage m : db.selectFromGroupMessage().was_syncedEq(true).toList())
        {
            if (m.text != null && (m.text.startsWith("From the history ") || m.text.startsWith("Before they left ")))
            {
                kept++;
            }
        }
        cost[4] = kept;

        System.out.println(String.format(Locale.ROOT, "PWR03 android online=%d history listed jni=%d db=%d | not"
                                                      + " listed jni=%d db=%d | kept %d", online, cost[0], cost[1],
                                         cost[2], cost[3], cost[4]));
        System.out.println("PWR03 android online=" + online + " history listed calls " + listed);
        System.out.println("PWR03 android online=" + online + " history not listed calls " + notListed);
        return cost;
    }

    // ---- the members ----

    /** A text of the member {@code peer}, as toxcore's group message callback hands it over; its id. */
    private long text(final long peer)
    {
        final long id = ++nextId;
        final String words = "Text " + id;
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(Tox.group, peer, 0, words, words.length(), id,
                                                                         false);
        return id;
    }

    /** A text of the history (0x01 0x02, unsigned), as HelperGroup.send_ngch_syncmsg puts it together. */
    private static byte[] historyRow(final String authorKey, final int msgId, final long tsSeconds, final String name,
                                     final String text)
    {
        final byte[] body = text.getBytes(StandardCharsets.UTF_8);
        final byte[] packet = new byte[73 + body.length];
        System.arraycopy(new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35}, 0, packet, 0, 6);
        packet[6] = 0x01;
        packet[7] = 0x02;
        ByteBuffer.wrap(packet, 8, 4).putInt(msgId);
        System.arraycopy(HelperGeneric.hex_to_bytes(authorKey), 0, packet, 12, 32);
        ByteBuffer.wrap(packet, 44, 4).putInt((int) tsSeconds);
        final byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(nameBytes, 0, packet, 48, Math.min(25, nameBytes.length));
        System.arraycopy(body, 0, packet, 73, body.length);
        return packet;
    }

    /** A file of the member of {@code key} that came to the group ten minutes ago: its bytes are not here. */
    private static void theirFile(final Counted db, final String group, final String key)
    {
        final GroupMessage file = new GroupMessage();
        file.group_identifier = group;
        file.tox_group_peer_pubkey = key;
        file.direction = 0;
        file.TRIFA_MESSAGE_TYPE = FILE;
        file.msg_id_hash = "C0FFEE01".repeat(8);
        file.file_name = "survey.zip";
        file.text = "survey.zip";
        file.filesize = 40_000_000L;
        file.sent_timestamp = System.currentTimeMillis() - 10L * 60_000L;
        file.rcvd_timestamp = file.sent_timestamp + 500L;
        db.insertIntoGroupMessage(file);
        assertNull(file.filename_fullpath);
    }

    /** How many times the files of the member of {@code key} were read for asking again. */
    private static int asks(final Counted db, final String key)
    {
        int asks = 0;
        synchronized (db.groupMessageReads)
        {
            for (final String read : db.groupMessageReads)
            {
                if (read.contains("tox_group_peer_pubkey=" + key) && read.contains("TRIFA_MESSAGE_TYPE=" + FILE)
                    && read.contains("direction=0"))
                {
                    asks++;
                }
            }
        }
        return asks;
    }
}
