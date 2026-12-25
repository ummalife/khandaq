package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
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

import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Counted;
import static com.zoffcc.applications.trifa.GroupJoinExitCostTest.Tox;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
 * (HelperGroup.GROUP_MAINTENANCE_INTERVAL_MS), the sender is the peer the callback names, the member a notification
 * names is asked of toxcore by key, the author of a row of the history is looked for among the peers toxcore lists by
 * key and one read of the list (HelperGroup.group_peer_number_listed), and a member's files are asked for again once
 * in 15 s of their texts, at once when they join or come back.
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

    /**
     * A member toxcore has but does not list yet, not confirmed (its handshake done, its info not come), is found by
     * key (tox_group_peer_by_public_key) where the walk over the list did not find it. toxcore has no name for it yet:
     * the name its notification, its band, its row in the chat list and in the chat, and the row it is kept with, give
     * is that of the records, as when the walk did not find it; never none.
     */
    @Test
    public void a_member_toxcore_does_not_list_yet_is_named_by_the_records_as_before_and_never_without_a_name()
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final Context context = strings();

        // No records of it: the label of its key; kept as the end of its key (the mark of no name).
        final String key = GroupPresenceCostTest.key(70);
        Tox.unconfirmed(70L, key);
        final String label = HelperFriend.member_fallback_label(key);
        assertFalse(label.isEmpty());
        assertEquals(label, HelperGroup.tox_group_peer_get_name__wrapper(group, key));
        assertEquals("\u2068" + label + "\u2069: hello",
                     HelperMsgNotification.with_group_member(context, HelperGroup.tox_group_peer_get_name__wrapper(
                             group, key), "hello"));
        assertEquals("\u2068" + label + "\u2069: hello", AirBand.forMessage(context, group, "Synthetic", "hello",
                                                                          key, null).body);
        assertEquals(label, ChatListUiHelper.group_message_author(context, theirs(group, key)));
        // The row in the chat shows the label of the key itself (docs/NAMES.md §5.2) for no name.
        assertNull(HelperGroup.group_entry_author_name(group, key, null));
        assertEquals(HelperFriend.peer_pubkey_short_id(key), HelperGroup.group_peer_name_to_keep(group, key, -1L));
        assertNull(HelperGroup.tox_group_peer_get_raw_name(group, key, -1L));

        // Recorded when it was in the group: the name of its row.
        final String kept = GroupPresenceCostTest.key(71);
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = kept;
        row.peer_name = "Member 71 kept";
        row.last_update_timestamp = System.currentTimeMillis() - 3_600_000L;
        row.first_join_timestamp = System.currentTimeMillis() - 86_400_000L;
        db.insertIntoGroupPeerDB(row);
        GroupPeerSnapshot.changed();
        Tox.unconfirmed(71L, kept);
        assertEquals("Member 71 kept", HelperGroup.tox_group_peer_get_name__wrapper(group, kept));
        assertEquals("\u2068Member 71 kept\u2069: hello",
                     HelperMsgNotification.with_group_member(context, HelperGroup.tox_group_peer_get_name__wrapper(
                             group, kept), "hello"));
        assertEquals("\u2068Member 71 kept\u2069: hello", AirBand.forMessage(context, group, "Synthetic", "hello",
                                                                            kept, null).body);
        assertEquals("Member 71 kept", ChatListUiHelper.group_message_author(context, theirs(group, kept)));
        assertEquals("Member 71 kept", HelperGroup.group_entry_author_name(group, kept, null));
        assertEquals("Member 71 kept", HelperGroup.group_peer_name_to_keep(group, kept, -1L));

        // A member toxcore lists keeps the name toxcore has, by one lookup by key.
        GroupJoinExitCostTest.start(db);
        assertEquals("Member 7", HelperGroup.tox_group_peer_get_name__wrapper(group, GroupPresenceCostTest.key(7)));
        assertEquals(1L, byKey(GroupJoinExitCostTest.calls(db)));
        assertNull(GroupJoinExitCostTest.calls(db).get("tox_group_peer_get_public_key"));
        Tox.COUNTED = null;
    }

    /**
     * The role the group's screens, its hidden list and its moderation give a member toxcore has but does not list yet
     * (AirGroupPanel.roleOf) is the one stored with its row, not the plain member's toxcore reports for such a peer:
     * whether toxcore's role is the member's own (HelperGroup.group_peer_role_is_known) is read from toxcore's own name
     * of the peer, which such a peer does not have yet, not from the name of the records its display name falls back
     * to. A member toxcore lists has toxcore's role, whatever its row keeps.
     */
    @Test
    public void a_member_toxcore_does_not_list_yet_has_the_role_stored_with_its_row_not_a_plain_members()
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final int moderator = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value;
        final int user = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value;

        final String key = GroupPresenceCostTest.key(72);
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = key;
        row.peer_name = "Member 72 kept";
        row.Tox_Group_Role = moderator;
        row.last_update_timestamp = System.currentTimeMillis() - 3_600_000L;
        row.first_join_timestamp = System.currentTimeMillis() - 86_400_000L;
        db.insertIntoGroupPeerDB(row);
        GroupPeerSnapshot.changed();
        Tox.unconfirmed(72L, key);
        // toxcore finds it by key, with no name of its own and the role of a plain member.
        assertEquals(72L, MainActivity.tox_group_peer_by_public_key(Tox.group, key));
        assertEquals("", MainActivity.tox_group_peer_get_name(Tox.group, 72L));
        assertEquals(user, MainActivity.tox_group_peer_get_role(Tox.group, 72L));
        // Its display name is its row's; its role is its row's too.
        assertEquals("Member 72 kept", HelperGroup.tox_group_peer_get_name__wrapper(group, key));
        assertFalse(HelperGroup.group_peer_role_is_known(Tox.group, key));
        assertEquals(moderator, AirGroupPanel.roleOf(group, Tox.group, key, true));
        assertEquals(moderator, AirGroupPanel.roleOf(group, Tox.group, key));

        // A member toxcore lists, its row keeping another role: toxcore's.
        final String listed = GroupPresenceCostTest.key(7);
        db.updateGroupPeerDB().group_identifierEq(group).tox_group_peer_pubkeyEq(listed).Tox_Group_Role(moderator)
          .execute();
        GroupPeerSnapshot.changed();
        assertEquals(moderator, HelperGroup.lookup_group_peer_by_pubkey(group, listed).Tox_Group_Role);
        assertTrue(HelperGroup.group_peer_role_is_known(Tox.group, listed));
        assertEquals(user, AirGroupPanel.roleOf(group, Tox.group, listed, true));
    }

    /**
     * A row of the history of an author toxcore has but does not list yet is kept as one of an author it does not
     * have: by the same name, with no role, and the author is not recorded as a member of the group nor sent the
     * receipt, as when the walk over the list did not find it; an author it lists is. The rows are proved, as the
     * author's signed copy proves one (a verdict, NgcSignedHistory), so that each names its author and has a receipt.
     */
    @Test
    public void a_row_of_the_history_of_an_author_toxcore_does_not_list_yet_is_kept_as_of_one_it_does_not_have()
            throws InterruptedException
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        Tox.PRIVACY = 0;
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final long ts = System.currentTimeMillis() / 1000L - 1800L;
        final String unconfirmed = GroupPresenceCostTest.key(70);
        final String absent = GroupPresenceCostTest.key(80);
        final String listed = GroupPresenceCostTest.key(9);
        Tox.unconfirmed(70L, unconfirmed);
        final GroupMessage ofUnconfirmed = served(db, group, unconfirmed, 0x0D000001, ts, "Not confirmed");
        final GroupMessage ofAbsent = served(db, group, absent, 0x0D000002, ts + 1, "Not in toxcore");
        final GroupMessage ofListed = served(db, group, listed, 0x0D000003, ts + 2, "Listed");
        final int named = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        assertEquals(named, ofListed.TRIFA_SYNC_TYPE);
        assertEquals("Member 9", ofListed.tox_group_peername);

        assertEquals("Claimed name", ofAbsent.tox_group_peername);
        assertEquals(ofAbsent.tox_group_peername, ofUnconfirmed.tox_group_peername);
        assertEquals(ofAbsent.TRIFA_SYNC_TYPE, ofUnconfirmed.TRIFA_SYNC_TYPE);
        assertEquals(-1, ofAbsent.tox_group_peer_role);
        assertEquals(-1, ofUnconfirmed.tox_group_peer_role);
        assertEquals(2, ofListed.tox_group_peer_role);
        assertNull(HelperGroup.lookup_group_peer_by_pubkey(group, absent));
        assertNull(HelperGroup.lookup_group_peer_by_pubkey(group, unconfirmed));
        assertTrue(HelperGroup.lookup_group_peer_by_pubkey(group, listed) != null);
        receiptOnlyTo(9L, 70L);
    }

    /**
     * A row of the history of an author toxcore drops now (deleted at its next iteration: its list still has it, its
     * lookup by key no longer finds it) is kept as one of an author it does not have: by the same name, with no role,
     * not recorded as a member nor sent the receipt. The walk over the list found it and took it for an author in the
     * group; it is not one listed now (HelperGroup.group_peer_number_listed).
     */
    @Test
    public void a_row_of_the_history_of_an_author_toxcore_drops_now_is_kept_as_of_one_it_does_not_have()
            throws InterruptedException
    {
        final Counted db = new Counted();
        GroupJoinExitCostTest.syntheticGroup(db, 10, 0);
        Tox.PRIVACY = 0;
        TrifaToxService.is_tox_started = true;
        final String group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        final long ts = System.currentTimeMillis() / 1000L - 1800L;
        // Listed after the list was read, so with no row of the members, and dropped now.
        final String dropped = GroupPresenceCostTest.key(20);
        Tox.member(20L, dropped, "Member 20");
        Tox.dropping(20L);
        final String absent = GroupPresenceCostTest.key(80);
        final GroupMessage ofDropped = served(db, group, dropped, 0x0E000001, ts, "Dropped now");
        final GroupMessage ofAbsent = served(db, group, absent, 0x0E000002, ts + 1, "Not in toxcore");
        final GroupMessage ofListed = served(db, group, GroupPresenceCostTest.key(9), 0x0E000003, ts + 2, "Listed");
        assertEquals(TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value, ofListed.TRIFA_SYNC_TYPE);
        assertEquals(2, ofListed.tox_group_peer_role);

        assertEquals("Claimed name", ofAbsent.tox_group_peername);
        assertEquals(ofAbsent.tox_group_peername, ofDropped.tox_group_peername);
        assertEquals(ofAbsent.TRIFA_SYNC_TYPE, ofDropped.TRIFA_SYNC_TYPE);
        assertEquals(-1, ofAbsent.tox_group_peer_role);
        assertEquals(-1, ofDropped.tox_group_peer_role);
        assertNull(HelperGroup.lookup_group_peer_by_pubkey(group, absent));
        assertNull(HelperGroup.lookup_group_peer_by_pubkey(group, dropped));
        receiptOnlyTo(9L, 20L);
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

    /**
     * A row of the history member 1 serves of the author of {@code authorKey}, proved by the verdict the author's
     * signed copy leaves (NgcSignedHistory.verifiedRowKey); as stored.
     */
    private static GroupMessage served(final Counted db, final String group, final String authorKey, final int msgId,
                                       final long ts, final String words)
    {
        HelperGeneric.set_g_opts(NgcSignedHistory.verifiedRowKey(group, ByteBuffer.allocate(4).putInt(msgId).array(),
                                                                 HelperGeneric.hex_to_bytes(authorKey)),
                                 NgcSignedHistory.verdictValue(ts, words.getBytes(StandardCharsets.UTF_8)));
        final byte[] packet = historyRow(authorKey, msgId, ts, "Claimed name", words);
        HelperGroup.handle_incoming_sync_group_message(Tox.group, 1L, packet, packet.length);
        GroupMessage stored = null;
        for (final GroupMessage m : db.selectFromGroupMessage().was_syncedEq(true).toList())
        {
            if (words.equals(m.text))
            {
                stored = m;
            }
        }
        assertTrue(words, stored != null);
        assertEquals(group, stored.group_identifier);
        return stored;
    }

    /**
     * The receipts of the rows of the history of this test's group go on threads of their own, after 200 ms: the one to
     * {@code to} comes, and after it none to {@code never}. They are read from the line the app logs for each receipt
     * it sent (HelperGroup.send_ngch_delivery_receipt), not from the stand-in: with receipt threads of an earlier
     * class still sending as this class started, a receipt of this class was seen sent and not recorded by its
     * stand-in.
     */
    private static void receiptOnlyTo(final long to, final long never) throws InterruptedException
    {
        final String ofGroup = "send_ngch_delivery_receipt:gn=" + Tox.group + " peer=";
        final long until = System.currentTimeMillis() + 5_000L;
        while (receipts(ofGroup + to + " ").isEmpty() && System.currentTimeMillis() < until)
        {
            Thread.sleep(50L);
        }
        assertFalse(String.valueOf(receipts(ofGroup)), receipts(ofGroup + to + " ").isEmpty());
        Thread.sleep(300L);
        assertTrue(String.valueOf(receipts(ofGroup)), receipts(ofGroup + never + " ").isEmpty());
    }

    /** The receipts logged so far whose line begins with {@code beginning}. */
    private static List<String> receipts(final String beginning)
    {
        final List<String> lines = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag(LOG))
        {
            if ((item.msg != null) && item.msg.startsWith(beginning))
            {
                lines.add(item.msg);
            }
        }
        return lines;
    }

    /** A text of the member of {@code key} that came with no name kept. */
    private static GroupMessage theirs(final String group, final String key)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = key;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = "hello";
        return m;
    }

    /**
     * The app's own strings are not in Robolectric's resources here (GroupNotificationMemberTest): those a band and a
     * notification of a group's text say, as values/strings_air_band.xml has them.
     */
    private static Context strings()
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Resources real = base.getResources();
        final Resources strings = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id, final Object... args)
            {
                if (id == R.string.air_band_sender_text_format)
                {
                    return String.format("%1$s: %2$s", args);
                }
                return super.getString(id, args);
            }

            @Override
            public String getString(final int id)
            {
                if (id == R.string.air_band_new_message)
                {
                    return "New message";
                }
                return super.getString(id);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return strings;
            }
        };
    }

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
