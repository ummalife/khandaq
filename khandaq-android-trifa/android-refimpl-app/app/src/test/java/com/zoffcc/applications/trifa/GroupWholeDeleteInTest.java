package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.ProgressDialog;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPausedAsyncTask;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.zoffcc.applications.trifa.GroupWholeEditInTest.assertWhole;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.hexBytes;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.id;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.idOf;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.idsOf;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.packet;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.read;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.rowsOfGroup;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.strings;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.text;
import static com.zoffcc.applications.trifa.GroupWholeEditInTest.texts;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 3): a delete of any part of a whole is the delete of the whole.
 * A delete for everyone 0x42 of its author as toxcore hands it over (HelperMessageDelete.handleIncomingGroupDelete), a
 * deletion or a purge of the moderation as the app applies it (GroupModeration.AppPlatform) and the end of the timer
 * of a part (AutoDeleteGroup.goes) take each of its parts, each with its tombstone: the book forgets the whole, the
 * history serves no map of it, and the log shows nothing of it. A part that went with its whole goes no second time.
 * Delete for me and Delete for everyone (MainActivity.delete_selected_group_messages_asynchtask) take each part of a
 * whole chosen, the latter with a 0x42 for each part of ours. On a real SQLite file with the tables of a profile,
 * through the live path of the wholes (GroupWholeReceive), toxcore being GroupPrivateMessageEditTest.Tox; the runs of
 * the reference with a delete (tools/long-texts/long_text_vectors.json, wholeRuns: j15, j25, j26) play through them.
 * The keys of the members of the reference are known, so their maps are checked; no key of the members B and C here
 * is, so theirs are taken unchecked (7.3). The helpers of the rows and of the reference are GroupWholeEditInTest's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, application = Application.class, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class GroupWholeDeleteInTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final long GROUP_NUMBER = 50L;
    /** Two members, toxcore's peers and their keys in capitals as toxcore gives them, and our own key in the group. */
    private static final long B = 3L;
    private static final long C = 4L;
    private static final String B_KEY = "BB".repeat(32);
    private static final String C_KEY = "CC".repeat(32);
    private static final String SELF = "5E".repeat(32);
    /** The chat id of another group, whose notification is shown. */
    private static final String OTHER_CHAT = "dd".repeat(32);
    private static final String NAME = "Halaqa";
    /** The map of a whole of ours as the book keeps it; nothing here reads its bytes. */
    private static final byte[] OUR_MAP = {0x02, 0x6E, 0x01, 0x00, (byte) 0xFF, 0x7F};
    /** When the deletes here were written, in seconds. */
    private static final long WRITTEN = 1_795_870_000L;
    /** The time of the runs of the reference, their moments counted from it in milliseconds. */
    private static final long T0 = 1_795_870_000_000L;

    private static JsonObject vectors;
    /** The members of the reference: each label to its key in capitals, and each key to its history-signing key. */
    private static final Map<String, String> KEYS = new TreeMap<>();
    private static final Map<String, byte[]> KNOWN = new HashMap<>();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    @Rule
    public final Screens screens = new Screens();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupMessageListFragment savedLog;
    private GroupMessageListActivity savedScreen;
    private String savedScreenGroup;
    private Handler savedHandler;
    private boolean savedAtBottom;
    private GroupMessageTombstones.Store savedTombstones;
    private List<Long> savedChosen;
    /** The rows the tombstones of the test are kept in. */
    private final Map<String, String> tombstoneRows = new HashMap<>();
    /** How many times the store wrote a row of tombstones. */
    private int tombstoneWrites;
    private GroupModerationTest.World world;
    private WholeReceiveProbe probe;
    /** The group as its rows say it, in small letters, as toxcore's chat id gives it. */
    private String group;

    @BeforeClass
    public static void readVectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
        final JsonObject members = vectors.getAsJsonObject("group").getAsJsonObject("members");
        for (final String label : members.keySet())
        {
            final String key = members.getAsJsonObject(label).get("key").getAsString().toUpperCase(Locale.ROOT);
            KEYS.put(label, key);
            KNOWN.put(key, hexBytes(members.getAsJsonObject(label).get("hsk").getAsString()));
        }
    }

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        savedLog = MainActivity.group_message_list_fragment;
        savedScreen = MainActivity.group_message_list_activity;
        savedScreenGroup = GroupMessageListActivity.group_id;
        savedHandler = MainActivity.main_handler_s;
        savedAtBottom = GroupMessageListFragment.is_at_bottom;
        savedTombstones = HelperMessageDelete.GROUP_TOMBSTONES;
        savedChosen = new ArrayList<>(MainActivity.selected_group_messages);
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        freshTombstones();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        GroupWholeMap.useForTest(new GroupWholeStoredNewestFirstTest.KnownKeys(KNOWN), null);
        AutoDeleteGroup.useForTest(null, null, null, null);
        world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        MainActivity.group_message_list_fragment = null;
        MainActivity.group_message_list_activity = null;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        GroupMessageListFragment.is_at_bottom = false;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x6e);
        GroupPrivateMessageEditTest.Tox.reset(GROUP_NUMBER, chatId);
        GroupPrivateMessageEditTest.Tox.member(B, B_KEY);
        GroupPrivateMessageEditTest.Tox.member(C, C_KEY);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP_NUMBER);
        assertEquals("6e".repeat(32), group);
        probe = new WholeReceiveProbe();
    }

    @After
    public void tearDown()
    {
        if (probe != null)
        {
            probe.close();
        }
        GroupPrivateMessageEditTest.Tox.reset(-1L, new byte[32]);
        MainActivity.selected_group_messages.clear();
        MainActivity.selected_group_messages.addAll(savedChosen);
        MainActivity.group_message_list_fragment = savedLog;
        MainActivity.group_message_list_activity = savedScreen;
        GroupMessageListActivity.group_id = savedScreenGroup;
        MainActivity.main_handler_s = savedHandler;
        GroupMessageListFragment.is_at_bottom = savedAtBottom;
        HelperMessageDelete.GROUP_TOMBSTONES = savedTombstones;
        AutoDeleteGroup.useForTest(null, null, null, null);
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        GroupWholeMap.useForTest(null, null);
        if (group != null)
        {
            ChatListUiHelper.invalidate_group_last_message(group);
        }
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /**
     * A delete for everyone of its author that names any part of a whole, its first, one after it or its last, takes
     * every part, each with its tombstone of a delete of its author: no row of it stays, the book keeps nothing of it,
     * and the history serves no map of it.
     */
    @Test
    public void a_delete_of_its_author_naming_any_part_takes_the_whole()
    {
        for (int k = 0; k < 3; k++)
        {
            final long[] rows = whole(B_KEY, "ab", "cd", "ef");
            assertNotNull("the history serves the map of the whole", GroupWholeRelayed.served(group, rows[0]));
            final List<String> stones = stones(GroupMessageTombstones.Origin.REMOTE, rows);
            freshTombstones();

            deletes(B, idOf(rows[k]));

            assertGone("a delete of part " + (k + 1), rows);
            assertNull("the book keeps nothing of it", GroupWholeBook.of(rows[0]));
            assertNull("the history serves no map of it", GroupWholeRelayed.served(group, rows[0]));
            assertEquals("a delete of part " + (k + 1) + ": each part with its tombstone", stones,
                         sorted(tombstones()));
        }
    }

    /**
     * A delete that takes nothing of a whole leaves it as it is: one of another member under the id of a part, and one
     * of its author that names a text of its own that is no part of it, which takes that text alone.
     */
    @Test
    public void a_delete_that_names_no_part_of_a_whole_leaves_it()
    {
        final long alone = came(B_KEY, "a text of its own");
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");

        deletes(C, idOf(rows[1]));
        deletes(B, idOf(alone));

        assertGone("the text of its own", alone);
        for (int i = 0; i < rows.length; i++)
        {
            assertWhole(rows[i], rows[0], i + 1);
        }
        assertNotNull("the book keeps the whole", GroupWholeBook.of(rows[0]));
        assertEquals(Collections.singletonList("abcdef"), texts(GroupWholeShown.shown(rowsOfGroup(group))));
    }

    /**
     * A whole whose later parts were stored before its first, as the history puts one together from a long part
     * (GroupWholeRelayed binds it by GroupWholeBook.theirs), goes by a delete of its first all the same.
     */
    @Test
    public void a_whole_stored_newest_first_goes_by_a_delete_of_its_first()
    {
        final long third = stored(B_KEY, "ef", 0x0E000003L);
        final long second = stored(B_KEY, "cd", 0x0E000002L);
        final long first = stored(B_KEY, "ab", 0x0E000001L);
        assertTrue(WholeReceiveProbe.theirs(group, B_KEY, new long[]{first, second, third}, "abcdef",
                                            packet("ab", "cd", "ef")));
        assertWhole(third, first, 3);

        deletes(B, "0e000001");

        assertGone("the whole stored newest first", first, second, third);
        assertNull("the book keeps nothing of it", GroupWholeBook.of(first));
    }

    /**
     * A deletion of the moderation that names a part of a whole of a member, as the app applies it, takes every part
     * of it, each with its tombstone of a delete here.
     */
    @Test
    public void a_deletion_of_the_moderation_naming_a_part_takes_the_whole()
    {
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        final List<String> stones = stones(GroupMessageTombstones.Origin.LOCAL, rows);

        new GroupModeration.AppPlatform().apply(group, Entry.deletionOfText(keyOf(B_KEY), WRITTEN, id(rows[1])), true);

        assertGone("a deletion of its second part", rows);
        assertNull("the book keeps nothing of it", GroupWholeBook.of(rows[0]));
        assertEquals(stones, sorted(tombstones()));
    }

    /** The end of the timer of a part of a whole takes every part of it, each with its tombstone of a delete here. */
    @Test
    public void the_end_of_the_timer_of_a_part_takes_the_whole()
    {
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        final List<String> stones = stones(GroupMessageTombstones.Origin.LOCAL, rows);

        AutoDeleteGroup.goes(rows[2]);

        assertGone("the end of the timer of its last part", rows);
        assertNull("the book keeps nothing of it", GroupWholeBook.of(rows[0]));
        assertEquals(stones, sorted(tombstones()));
    }

    /**
     * A part that went with its whole goes no second time. A purge of the moderation reads the messages of the member
     * first, then takes each of them: each part goes once, the open log read as each goes and as the whole comes
     * apart, and a part read before its whole went and deleted here then takes nothing. A delete of its author that
     * names a part afterwards, as a client before this version sends one for each part, and the end of the timer of a
     * part take nothing more: no read of the log, no other tombstone.
     */
    @Test
    public void a_part_that_went_with_its_whole_goes_no_second_time()
    {
        final OpenLog log = openLog();
        final long[] rows = whole(B_KEY, "ab", "cd", "ef");
        final GroupMessage readBefore = read(rows[1]);
        final List<String> purged = stones(GroupMessageTombstones.Origin.LOCAL, rows);
        log.reads.clear();

        new GroupModeration.AppPlatform().apply(group, Entry.purge(keyOf(B_KEY), WRITTEN), true);

        assertGone("the purge", rows);
        assertEquals("the log read as each part went and as the whole came apart: " + log.reads, 4, log.reads.size());
        assertEquals("the last read shows nothing", Collections.emptyList(), log.reads.get(3));
        assertEquals(purged, sorted(tombstones()));
        HelperMessageDelete.deleteGroupMessageHere(readBefore);
        assertEquals("a part read before its whole went: " + log.reads, 4, log.reads.size());

        final long[] next = whole(B_KEY, "gh", "ij");
        final List<String> deleted = stones(GroupMessageTombstones.Origin.REMOTE, next);
        freshTombstones();
        log.reads.clear();
        deletes(B, idOf(next[0]));
        assertGone("the delete of its first", next);
        assertEquals("the log read as each part went and as the whole came apart: " + log.reads, 3, log.reads.size());
        final List<String> stones = tombstones();
        assertEquals(deleted, sorted(stones));

        deletes(B, idOf(next[1]));
        AutoDeleteGroup.goes(next[1]);

        assertEquals("nothing more read: " + log.reads, 3, log.reads.size());
        assertEquals("no other tombstone", stones, tombstones());
    }

    /**
     * A part that went with its whole and is deleted here again, as the moderation deletes the messages of a member
     * it read before the first of them went, lets its files and its notification go before the check, and nothing
     * else happens: no row, no read of the log, no tombstone written again, nothing sent. A later part, counted as read
     * with its first, has no notification to withdraw. The first part of a whole stored newest first, which the purge
     * comes to after the others, withdraws the notification of its chat once more, that of another chat kept and none
     * more. The purge withdrew it already as that part went with the part it took first, not when it came to the
     * first: a deletion or the timer that takes a later part alone never comes to the first.
     */
    @Test
    public void a_part_gone_with_its_whole_deleted_here_again_only_withdraws_the_notification_of_its_chat_again()
    {
        final OpenLog log = openLog();
        final Set<String> shown = new HashSet<>(HelperMsgNotification.global_active_notifications);
        try
        {
            final long[] rows = whole(B_KEY, "ab", "cd", "ef");
            final GroupMessage later = read(rows[1]);
            new GroupModeration.AppPlatform().apply(group, Entry.purge(keyOf(B_KEY), WRITTEN), true);
            assertGone("the purge", rows);
            againHere(log, later, new HashSet<>(Arrays.asList(ForumTopicPlace.chatIdOfRow(later), OTHER_CHAT)),
                      "a later part");

            final long third = stored(B_KEY, "kl", 0x0E000003L);
            final long second = stored(B_KEY, "ij", 0x0E000002L);
            final long first = stored(B_KEY, "gh", 0x0E000001L);
            assertTrue(WholeReceiveProbe.theirs(group, B_KEY, new long[]{first, second, third}, "ghijkl",
                                                packet("gh", "ij", "kl")));
            final GroupMessage firstBefore = read(first);
            HelperMsgNotification.global_active_notifications.clear();
            HelperMsgNotification.global_active_notifications.add(ForumTopicPlace.chatIdOfRow(firstBefore));
            HelperMsgNotification.global_active_notifications.add(OTHER_CHAT);
            log.reads.clear();
            log.notified.clear();
            new GroupModeration.AppPlatform().apply(group, Entry.purge(keyOf(B_KEY), WRITTEN), true);
            assertGone("the purge of a whole stored newest first", first, second, third);
            assertEquals("the notification of its chat at each read of the log: as its last part went, as the whole"
                         + " came apart, as its first part went, as its second part went",
                         Arrays.asList(true, true, false, false), log.notified);
            assertEquals("the notification of its chat withdrawn by the purge, that of another kept",
                         Collections.singleton(OTHER_CHAT), HelperMsgNotification.global_active_notifications);
            againHere(log, firstBefore, Collections.singleton(OTHER_CHAT), "its first part");
        }
        finally
        {
            HelperMsgNotification.global_active_notifications.clear();
            HelperMsgNotification.global_active_notifications.addAll(shown);
        }
    }

    /**
     * Delete for me takes each part of a whole chosen by its first, as the log shows it, a member's and ours: each
     * with its tombstone of a delete here, and nothing goes to the group.
     */
    @Test
    public void delete_for_me_takes_each_part_of_a_whole_chosen()
    {
        final long[] theirs = whole(B_KEY, "ab", "cd", "ef");
        final long[] ours = ourWhole(group, probe.now, 0x0A000001L, "gh", "ij");
        final List<String> stones = new ArrayList<>(stones(GroupMessageTombstones.Origin.LOCAL, theirs));
        stones.addAll(stones(GroupMessageTombstones.Origin.LOCAL, ours));

        deleteChosen(false, theirs[0], ours[0]);

        assertGone("a member's whole", theirs);
        assertGone("our whole", ours);
        assertEquals(sorted(stones), sorted(tombstones()));
        assertEquals("nothing went to the group", 0, GroupPrivateMessageEditTest.Tox.sent().size());
    }

    /**
     * Delete for everyone of a whole of ours chosen by its first sends a delete 0x42 for each part, in the order of
     * the parts, which a client before this version takes part by part; each part goes here with the tombstone of a
     * delete of ours, kept to go again to a member that joins without it.
     */
    @Test
    public void delete_for_everyone_of_a_whole_of_ours_sends_a_delete_for_each_part()
    {
        final long[] ours = ourWhole(group, probe.now, 0x0A000001L, "gh", "ij", "kl");
        final List<String> stones = stones(GroupMessageTombstones.Origin.OWN, ours);

        deleteChosen(true, ours[0]);

        assertGone("our whole", ours);
        assertEquals(Arrays.asList("0a000001", "0a000002", "0a000003"), deletesSent());
        assertEquals(stones, sorted(tombstones()));
    }

    /**
     * The runs of the reference with a delete (wholeRuns: j15, j25, j26), through these paths: their texts stored as
     * the receive path stores them and handed to the live path, the delete as toxcore hands it over. The log shows what
     * each run shows, and each notification given is one the run gives, at its moment, naming its texts.
     */
    @Test
    public void the_runs_of_the_reference_with_a_delete_show_and_notify_as_it_does()
    {
        final String runGroup = vectors.getAsJsonObject("group").get("groupId").getAsString().toLowerCase(Locale.ROOT);
        GroupPrivateMessageEditTest.Tox.reset(GROUP_NUMBER, hexBytes(runGroup));
        group = runGroup;
        final Map<String, Long> peers = new HashMap<>();
        final Map<String, String> labels = new HashMap<>();
        long peer = 1L;
        for (final Map.Entry<String, String> member : KEYS.entrySet())
        {
            GroupPrivateMessageEditTest.Tox.member(peer, member.getValue());
            peers.put(member.getKey(), peer++);
            labels.put(member.getValue(), member.getKey());
        }
        assertEquals(runGroup, HelperGroup.tox_group_by_groupnum__wrapper(GROUP_NUMBER));
        final List<String> played = new ArrayList<>();
        for (final JsonElement element : vectors.getAsJsonObject("cases").getAsJsonArray("wholeRuns"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            boolean delete = false;
            for (final JsonElement e : c.getAsJsonArray("events"))
            {
                delete |= "delete".equals(e.getAsJsonObject().get("kind").getAsString());
            }
            if (!delete)
            {
                continue;
            }
            played.add(name);
            db.execSQL("DELETE FROM GroupMessage");
            freshTombstones();
            final Map<String, byte[]> known = new HashMap<>();
            for (final JsonElement label : c.getAsJsonArray("known"))
            {
                final String key = KEYS.get(label.getAsString());
                known.put(key, KNOWN.get(key));
            }
            GroupWholeMap.useForTest(new GroupWholeStoredNewestFirstTest.KnownKeys(known), null);
            probe.close();
            probe = new WholeReceiveProbe();
            final List<String> notified = new ArrayList<>();
            for (final JsonElement e : c.getAsJsonArray("events"))
            {
                final JsonObject event = e.getAsJsonObject();
                final long at = event.get("at").getAsLong();
                final String label = event.get("from").getAsString();
                final String key = KEYS.get(label);
                final String kind = event.get("kind").getAsString();
                probe.now = T0 + at;
                final int before = probe.alerted.size();
                boolean itself = false;
                String id = null;
                if (kind.equals("map"))
                {
                    final byte[] packet = hexBytes(event.get("packet").getAsString());
                    probe.map(runGroup, key, SELF, packet, packet.length);
                }
                else if (kind.equals("text"))
                {
                    id = event.get("id").getAsString();
                    final String words = event.get("words").getAsString();
                    final long row = text(runGroup, key, words, T0 + at, id);
                    itself = probe.text(runGroup, row, key, words, true, NAME, T0 + at, Long.parseLong(id, 16));
                }
                else if (kind.equals("delete"))
                {
                    deletes(peers.get(label), event.get("id").getAsString());
                }
                else
                {
                    throw new AssertionError(name + ": a run with a " + kind + " is for a later level");
                }
                for (final WholeReceiveProbe.Alerted alerted : probe.alerted.subList(before, probe.alerted.size()))
                {
                    notified.add(at + " " + idsOf(runGroup, alerted.messageId));
                }
                if (itself)
                {
                    notified.add(at + " " + Collections.singletonList(id));
                }
            }
            final List<String> wantShown = new ArrayList<>();
            for (final JsonElement s : c.getAsJsonArray("shown"))
            {
                final JsonObject shown = s.getAsJsonObject();
                wantShown.add(shown.get("from").getAsString() + " " + strings(shown.getAsJsonArray("ids")) + " "
                              + shown.get("words").getAsString());
            }
            final List<String> gotShown = new ArrayList<>();
            for (final GroupMessage m : GroupWholeShown.shown(rowsOfGroup(runGroup)))
            {
                gotShown.add(labels.get(m.tox_group_peer_pubkey) + " " + idsOf(runGroup, Long.parseLong(
                        m.message_id_tox, 16)) + " " + m.text);
            }
            assertEquals(name + " shows", wantShown, gotShown);
            final List<String> wantNotified = new ArrayList<>();
            for (final JsonElement n : c.getAsJsonArray("notified"))
            {
                final JsonObject note = n.getAsJsonObject();
                wantNotified.add(note.get("at").getAsLong() + " " + strings(note.getAsJsonArray("ids")));
            }
            assertEquals(name + " notifies", wantNotified, notified);
        }
        assertEquals("the runs of a delete", Arrays.asList("j15", "j25", "j26"), played);
    }

    // ---- helpers ----

    /**
     * The open log of the group, its screen on: each read of the whole log it is asked for, as a read then would show
     * it, and whether the notification of its chat was shown then. It draws nothing, its pinned bar neither.
     */
    private static final class OpenLog extends GroupMessageListFragment
    {
        final String groupId;
        final List<List<String>> reads = new ArrayList<>();
        final List<Boolean> notified = new ArrayList<>();

        OpenLog(final String groupId)
        {
            this.groupId = groupId;
        }

        @Override
        void update_all_messages_async()
        {
            reads.add(texts(GroupWholeShown.shown(rowsOfGroup(groupId))));
            notified.add(HelperMsgNotification.global_active_notifications.contains(groupId));
        }

        /** A whole bound here is not drawn again in a list of its own. */
        @Override
        void whole_shown_again(final long firstId)
        {
        }

        @Override
        void refresh_pinned_bar()
        {
        }
    }

    /** The log of the group open on its screen. */
    private OpenLog openLog()
    {
        final OpenLog log = new OpenLog(group);
        log.current_group_id = group;
        MainActivity.group_message_list_fragment = log;
        MainActivity.group_message_list_activity = screens.build(GroupMessageListActivity.class).get();
        GroupMessageListActivity.group_id = group;
        return log;
    }

    /** A whole of member as it comes: its map, then each of its texts. The rows of its parts, in their order. */
    private long[] whole(final String member, final String... parts)
    {
        final byte[] packet = packet(parts);
        probe.map(group, member, SELF, packet, packet.length);
        final long[] rows = new long[parts.length];
        for (int i = 0; i < parts.length; i++)
        {
            rows[i] = came(member, parts[i]);
        }
        for (int i = 0; i < rows.length; i++)
        {
            assertWhole(rows[i], rows[0], i + 1);
        }
        return rows;
    }

    /**
     * A text of member to the group that comes at the wire's time: stored as the receive path stores it, then handed
     * over as one that would notify as a message of its own. Its row.
     */
    private long came(final String member, final String words)
    {
        final long row = stored(member, words, 0L);
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(idOf(row)).execute();
        probe.text(group, row, member, words, true, NAME, probe.now, id(row));
        return row;
    }

    /** A text of member in the group stored as the receive path stores it, under toxcore's id messageId. Its row. */
    private long stored(final String member, final String words, final long messageId)
    {
        return text(group, member, words, probe.now, String.format(Locale.ROOT, "%08x", messageId));
    }

    /**
     * A whole of ours in group as it went at now, its parts sent with toxcore's ids from firstId on: the row of its
     * first part bound as the first of the whole (GroupWholeBook.ourFirst), each part after it bound before it is
     * stored (partOf). The rows of its parts, in their order.
     */
    static long[] ourWhole(final String group, final long now, final long firstId, final String... parts)
    {
        final long[] rows = new long[parts.length];
        final GroupMessage first = ours(group, now, parts[0], firstId);
        first.id = TrifaToxService.orma.insertIntoGroupMessage(first);
        GroupWholeBook.ourFirst(first, String.join("", parts), OUR_MAP);
        rows[0] = first.id;
        for (int k = 1; k < parts.length; k++)
        {
            final GroupMessage part = ours(group, now, parts[k], firstId + k);
            GroupWholeBook.partOf(part, first.id, k);
            rows[k] = TrifaToxService.orma.insertIntoGroupMessage(part);
        }
        for (int i = 0; i < rows.length; i++)
        {
            assertWhole(rows[i], rows[0], i + 1);
        }
        return rows;
    }

    /** A text of ours to group that went at now, under toxcore's id messageId, not stored yet. */
    private static GroupMessage ours(final String group, final long now, final String words, final long messageId)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = SELF;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = now;
        m.rcvd_timestamp = now;
        m.message_id_tox = String.format(Locale.ROOT, "%08x", messageId);
        m.is_new = false;
        return m;
    }

    /** A delete for everyone (0x42) from peer of the text toxcore gave messageId, as toxcore gives it. */
    private static void deletes(final long peer, final String messageId)
    {
        final byte[] packet = HelperMessageDelete.buildGroupDeletePacket(messageId, WRITTEN);
        assertNotNull(packet);
        HelperMessageDelete.handleIncomingGroupDelete(GROUP_NUMBER, peer, packet, packet.length);
    }

    /**
     * The Delete of these rows chosen in the log, for everyone or for me, as the app runs it: its work at once on this
     * thread, then what follows it on the main thread, which says nothing as something goes on after it. Its screen is
     * created and not shown: under the runner of this class a screen shown keeps a barrier of its layout on the main
     * looper, and what the task posts there would wait behind it.
     */
    private void deleteChosen(final boolean forEveryone, final long... chosen)
    {
        MainActivity.selected_group_messages.clear();
        for (final long row : chosen)
        {
            MainActivity.selected_group_messages.add(row);
        }
        final List<String> after = new ArrayList<>();
        ShadowPausedAsyncTask.overrideExecutor(Runnable::run);
        try
        {
            final Context screen = screens.build(Activity.class).create().get();
            new MainActivity.delete_selected_group_messages_asynchtask(screen, new ProgressDialog(screen), false, "",
                                                                       forEveryone, () -> after.add("went on"))
                    .execute();
            ShadowLooper.idleMainLooper();
        }
        finally
        {
            ShadowPausedAsyncTask.reset();
        }
        assertEquals("the Delete ended", Collections.singletonList("went on"), after);
    }

    /** The ids the deletes for everyone (0x42) that went to the group name, in the order they went. */
    private static List<String> deletesSent()
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] p : GroupPrivateMessageEditTest.Tox.sent())
        {
            if (p.length == 16 && p[6] == 0x01 && p[7] == HelperMessageDelete.NGC_PKT_MSG_DELETE)
            {
                out.add(String.format(Locale.ROOT, "%02x%02x%02x%02x", p[8], p[9], p[10], p[11]));
            }
        }
        return out;
    }

    /**
     * Tombstones from nothing: an empty map behind a new store. The store keeps each book it read or wrote, so the
     * map emptied alone would get the earlier tombstones back with the next one kept.
     */
    private void freshTombstones()
    {
        tombstoneRows.clear();
        HelperMessageDelete.GROUP_TOMBSTONES = new GroupMessageTombstones.Store(new GroupMessageTombstones.Rows()
        {
            @Override
            public boolean ready()
            {
                return true;
            }

            @Override
            public String get(final String key)
            {
                return tombstoneRows.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                tombstoneRows.put(key, value);
                tombstoneWrites++;
            }

            @Override
            public void remove(final String key)
            {
                tombstoneRows.remove(key);
            }
        });
    }

    /**
     * The row of a part that went with its whole, deleted here again with the notifications of its chat and of
     * another chat shown: no row, no read of the log, no tombstone written again, the notifications of kept shown
     * after it, nothing sent.
     */
    private void againHere(final OpenLog log, final GroupMessage row, final Set<String> kept, final String what)
    {
        HelperMsgNotification.global_active_notifications.clear();
        HelperMsgNotification.global_active_notifications.add(ForumTopicPlace.chatIdOfRow(row));
        HelperMsgNotification.global_active_notifications.add(OTHER_CHAT);
        final int stored = count("SELECT COUNT(*) FROM GroupMessage");
        final List<String> stones = tombstones();
        final int writes = tombstoneWrites;
        final int sent = GroupPrivateMessageEditTest.Tox.sent().size();
        log.reads.clear();

        HelperMessageDelete.deleteGroupMessageHere(row);

        assertEquals(what + ": no row", stored, count("SELECT COUNT(*) FROM GroupMessage"));
        assertEquals(what + ": no read of the log", Collections.emptyList(), log.reads);
        assertEquals(what + ": no tombstone written again", writes, tombstoneWrites);
        assertEquals(what + ": the same tombstones", stones, tombstones());
        assertEquals(what + ": the notifications shown", kept, HelperMsgNotification.global_active_notifications);
        assertEquals(what + ": nothing sent", sent, GroupPrivateMessageEditTest.Tox.sent().size());
    }

    /** The tombstones of the group, each its origin and the id it names, in the order they were kept. */
    private List<String> tombstones()
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessageTombstones.Entry entry : GroupMessageTombstones.decode(
                tombstoneRows.get(GroupMessageTombstones.rowKey(group))))
        {
            out.add(entry.origin + " " + entry.anchor);
        }
        return out;
    }

    /** A tombstone of origin for the text stored at each of these rows, as tombstones() says them, sorted. */
    private static List<String> stones(final GroupMessageTombstones.Origin origin, final long... rows)
    {
        final List<String> out = new ArrayList<>();
        for (final long row : rows)
        {
            out.add(origin + " " + read(row).message_id_tox);
        }
        return sorted(out);
    }

    private static List<String> sorted(final List<String> list)
    {
        final List<String> out = new ArrayList<>(list);
        Collections.sort(out);
        return out;
    }

    /** The key of a member as an entry of the moderation names it. */
    private static byte[] keyOf(final String key)
    {
        return GroupContactPackets.fromHex(key, GroupModerationRules.KEY_SIZE);
    }

    private void assertGone(final String what, final long... rows)
    {
        for (final long row : rows)
        {
            assertEquals(what + ": row " + row, 0, count("SELECT COUNT(*) FROM GroupMessage WHERE id = " + row));
        }
    }

    private int count(final String sql)
    {
        try (Cursor c = db.rawQuery(sql, null))
        {
            assertTrue(c.moveToFirst());
            return c.getInt(0);
        }
    }
}
