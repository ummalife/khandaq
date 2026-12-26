package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.JsonArray;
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
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4 and 7.6 rule 5): an edit 0x41 of a part of a whole of a member, as
 * toxcore hands it over (HelperMessageEdit.handleIncomingGroupEdit). Whichever part it names, the parts are messages of
 * their own again, each with its words, and the part takes the edit: the book forgets the whole, the history serves no
 * map of it, and the open log is read again once the row holds the new words. A whole is made of its texts as they are
 * when its last part comes: a text a map took that an edit gave new words before then makes none, and its texts notify
 * as messages of their own; one an edit left as it was makes it. An edit the path drops leaves the whole as it is. On a
 * real SQLite file with the tables of a profile, through the live path of the wholes (GroupWholeReceive) and the path
 * of an edit, toxcore being GroupPrivateMessageEditTest.Tox; the runs of the reference with an edit
 * (tools/long-texts/long_text_vectors.json, wholeRuns: j16) play through them. The keys of the members of the
 * reference are known, so their maps are checked; no key of the members B and C here is, so theirs are taken
 * unchecked (7.3).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, application = Application.class, shadows = {GroupPrivateMessageEditTest.Tox.class})
public class GroupWholeEditInTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final long GROUP_NUMBER = 50L;
    /** Two members, toxcore's peers and their keys in capitals as toxcore gives them, and our own key in the group. */
    private static final long B = 3L;
    private static final long C = 4L;
    private static final String B_KEY = "BB".repeat(32);
    private static final String C_KEY = "CC".repeat(32);
    private static final String SELF = "5E".repeat(32);
    private static final String NAME = "Halaqa";
    /** The block of a topic (docs/DESIGN-group-topics.md 12.2) and its line feed, and the topic it names. */
    private static final String BLOCK = "[KQ|t|91afa260d5159acd]\n";
    private static final String TOPIC = "91afa260d5159acd";
    /** When the edits here were written, in seconds. */
    private static final long WRITTEN = 1_795_870_000L;
    /** The time of the runs of the reference, their moments counted from it in milliseconds. */
    private static final long T0 = 1_795_870_000_000L;

    private static JsonObject vectors;
    /** The members of the reference: each label to its key in capitals, and each key to its history-signing key. */
    private static final Map<String, String> KEYS = new TreeMap<>();
    private static final Map<String, byte[]> KNOWN = new HashMap<>();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupMessageListFragment savedLog;
    private Handler savedHandler;
    private boolean savedAtBottom;
    private GroupModerationTest.World world;
    private WholeReceiveProbe probe;
    /** The group as its rows say it, in small letters, as toxcore's chat id gives it. */
    private String group;
    /** Whether the text came() handed over last notifies now, as the receive path then does. */
    private boolean now;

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
        savedHandler = MainActivity.main_handler_s;
        savedAtBottom = GroupMessageListFragment.is_at_bottom;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        for (final String one : EditHistoryBook.SCHEMA_SQL.split(";"))
        {
            db.execSQL(one);
        }
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        GroupWholeMap.useForTest(new GroupWholeStoredNewestFirstTest.KnownKeys(KNOWN), null);
        world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        MainActivity.group_message_list_fragment = null;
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
        MainActivity.group_message_list_fragment = savedLog;
        MainActivity.main_handler_s = savedHandler;
        GroupMessageListFragment.is_at_bottom = savedAtBottom;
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
     * An edit of any part of a whole, its first, one after it or its last, makes the parts messages of their own
     * again, each with its words, and the part takes the edit: no row says a whole, the book keeps nothing of it, and
     * the history serves no map of it.
     */
    @Test
    public void an_edit_of_any_part_makes_the_parts_messages_of_their_own_and_then_changes_it()
    {
        for (int k = 0; k < 3; k++)
        {
            map(B_KEY, "ab", "cd", "ef");
            final long[] rows = {came(B_KEY, "ab"), came(B_KEY, "cd"), came(B_KEY, "ef")};
            assertWhole(rows[2], rows[0], 3);
            assertNotNull("the history serves the map of the whole", GroupWholeRelayed.served(group, rows[0]));

            edits(B, idOf(rows[k]), WRITTEN + k, "XY");

            final String[] words = {"ab", "cd", "ef"};
            words[k] = "XY";
            for (int i = 0; i < rows.length; i++)
            {
                assertWhole(rows[i], 0L, 0);
                final GroupMessage m = read(rows[i]);
                assertEquals("the words of row " + rows[i], words[i], m.text);
                assertEquals("whether row " + rows[i] + " took an edit", i == k, m.edited);
            }
            assertNull("the book keeps nothing of it", GroupWholeBook.of(rows[0]));
            assertNull("the history serves no map of it", GroupWholeRelayed.served(group, rows[0]));
            assertEquals(Arrays.asList(words), texts(GroupWholeShown.shown(rowsOf(rows))));
        }
    }

    /**
     * A whole whose later parts were stored before its first, as the history puts one together from a long part
     * (GroupWholeRelayed binds it by GroupWholeBook.theirs), comes apart by an edit of its first all the same.
     */
    @Test
    public void a_whole_stored_newest_first_comes_apart_by_an_edit_of_its_first()
    {
        final long third = stored(B_KEY, "ef", 0x0E000003L);
        final long second = stored(B_KEY, "cd", 0x0E000002L);
        final long first = stored(B_KEY, "ab", 0x0E000001L);
        assertTrue(WholeReceiveProbe.theirs(group, B_KEY, new long[]{first, second, third}, "abcdef",
                                            packet("ab", "cd", "ef")));
        assertWhole(third, first, 3);

        edits(B, "0e000001", WRITTEN, "Ab");

        assertWhole(first, 0L, 0);
        assertWhole(second, 0L, 0);
        assertWhole(third, 0L, 0);
        assertEquals("Ab", read(first).text);
        assertNull("the book keeps nothing of it", GroupWholeBook.of(first));
    }

    /**
     * A whole is made of its texts as they are when its last part comes (7.4): a text a map took that an edit gave new
     * words before then makes no whole, and each text notifies as a message of its own; one an edit left as it was
     * makes it, notified once with its words.
     */
    @Test
    public void a_text_an_edit_changed_before_the_last_part_came_makes_no_whole()
    {
        map(B_KEY, "ab", "cd");
        final long first = came(B_KEY, "ab");
        assertFalse("the map took it", now);
        edits(B, idOf(first), WRITTEN, "AB");
        final long second = came(B_KEY, "cd");

        assertWhole(first, 0L, 0);
        assertWhole(second, 0L, 0);
        assertEquals("the book keeps no whole", 0, bookCount());
        assertTrue("the last text notifies now, as a message of its own", now);
        assertEquals("the first notifies on its own", Collections.singletonList(id(first)), alertedIds());
        assertEquals(Arrays.asList("AB", "cd"), texts(GroupWholeShown.shown(rowsOf(first, second))));

        map(B_KEY, "ef", "gh");
        final long third = came(B_KEY, "ef");
        edits(B, idOf(third), WRITTEN, "ef");
        assertTrue("the edit took", read(third).edited);
        final long fourth = came(B_KEY, "gh");

        assertWhole(third, third, 1);
        assertWhole(fourth, third, 2);
        assertFalse(now);
        assertEquals(Arrays.asList(id(first), id(third)), alertedIds());
        assertEquals("the whole notifies once, with its words", "efgh", probe.alerted.get(1).words);
    }

    /**
     * An edit the path drops leaves the whole as it is: one older than the last edit of its part, the same edit again,
     * one of another member under the same id, and one of a member banned here. The next edit of its author takes the
     * whole apart.
     */
    @Test
    public void an_edit_the_path_drops_leaves_the_whole_and_the_next_takes_it_apart()
    {
        map(B_KEY, "ab", "cd");
        final long first = came(B_KEY, "ab");
        // The same words, before the whole was made: it is made all the same, its first part edited once.
        edits(B, idOf(first), WRITTEN, "ab");
        final long second = came(B_KEY, "cd");
        assertWhole(second, first, 2);

        edits(B, idOf(first), WRITTEN - 1L, "Ab");
        assertStill("an older edit", first, second);
        edits(B, idOf(first), WRITTEN, "ab");
        assertStill("the same edit again", first, second);
        edits(C, idOf(first), WRITTEN + 1L, "Ab");
        assertStill("an edit of another member", first, second);
        GroupModerationAdmitsTest.hold(world, group,
                                       Entry.ban(GroupContactPackets.fromHex(B_KEY, GroupModerationRules.KEY_SIZE),
                                                 world.now / 1000L - 600L));
        edits(B, idOf(first), WRITTEN + 1L, "Ab");
        assertStill("an edit of a member banned here", first, second);

        world.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(world));
        edits(B, idOf(first), WRITTEN + 1L, "Ab");

        assertWhole(first, 0L, 0);
        assertWhole(second, 0L, 0);
        assertEquals("Ab", read(first).text);
        assertEquals("cd", read(second).text);
    }

    /** A whole in a topic is made of its texts as they are, each without its block, after the block of its first. */
    @Test
    public void a_whole_in_a_topic_is_made_of_its_texts_each_without_its_block()
    {
        map(B_KEY, "ab", "cd");
        final long first = cameIn(TOPIC, B_KEY, BLOCK + "ab");
        final long second = cameIn(TOPIC, B_KEY, BLOCK + "cd");

        assertWhole(first, first, 1);
        assertWhole(second, first, 2);
        final GroupWholeBook.Entry entry = GroupWholeBook.of(first);
        assertNotNull(entry);
        assertEquals(BLOCK + "abcd", entry.words);
    }

    /**
     * With the log of the group open, the first part of a whole shown there once takes an edit: the row is drawn as a
     * message of its own with its new words, and the log is read again once the row holds them, a read then showing
     * each part as a message of its own.
     */
    @Test
    public void the_open_log_reads_the_parts_again_once_the_row_holds_the_edit()
    {
        final OpenLog log = new OpenLog(group);
        log.current_group_id = group;
        log.adapter = new GroupMessagelistAdapter(RuntimeEnvironment.getApplication(), new ArrayList<>());
        MainActivity.group_message_list_fragment = log;
        map(B_KEY, "Peace be ", "upon you ", "all");
        final long first = came(B_KEY, "Peace be ");
        came(B_KEY, "upon you ");
        came(B_KEY, "all");
        settle();
        assertEquals("the whole once, at its first", Collections.singletonList(first + " Peace be upon you all"),
                     shown(log));

        edits(B, idOf(first), WRITTEN, "Peace to ");
        settle();

        assertEquals("the first drawn with the edit", Collections.singletonList(first + " Peace to "), shown(log));
        assertEquals("one read of the log, the row holding the edit",
                     Collections.singletonList(Arrays.asList("Peace to ", "upon you ", "all")), log.reads);
    }

    /**
     * The runs of the reference with an edit (wholeRuns: j16), through these paths: their texts stored as the receive
     * path stores them and handed to the live path, the edit as toxcore hands it over. The log shows what each run
     * shows, and each notification given is one the run gives, at its moment, naming its texts.
     */
    @Test
    public void the_runs_of_the_reference_with_an_edit_show_and_notify_as_it_does()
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
            boolean edit = false;
            for (final JsonElement e : c.getAsJsonArray("events"))
            {
                edit |= "edit".equals(e.getAsJsonObject().get("kind").getAsString());
            }
            if (!edit)
            {
                continue;
            }
            played.add(name);
            db.execSQL("DELETE FROM GroupMessage");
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
                else if (kind.equals("edit"))
                {
                    edits(peers.get(label), event.get("id").getAsString(), (T0 + at) / 1000L,
                          event.get("words").getAsString());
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
        assertEquals("the runs of an edit", Collections.singletonList("j16"), played);
    }

    // ---- helpers ----

    /** The open log of the group: each read of the whole log it is asked for, as a read then would show it. */
    private static final class OpenLog extends GroupMessageListFragment
    {
        final String groupId;
        final List<List<String>> reads = new ArrayList<>();

        OpenLog(final String groupId)
        {
            this.groupId = groupId;
        }

        @Override
        void update_all_messages_async()
        {
            reads.add(texts(GroupWholeShown.shown(rowsOfGroup(groupId))));
        }
    }

    /** The id toxcore gave the text stored at row, in the tests: one for each row. */
    private static long id(final long row)
    {
        return 0x100L + row;
    }

    /** That id as the rows and an edit name it. */
    private static String idOf(final long row)
    {
        return String.format(Locale.ROOT, "%08x", id(row));
    }

    /** The map of these parts from member at the wire's time, as toxcore hands it over. */
    private void map(final String member, final String... parts)
    {
        final byte[] packet = packet(parts);
        probe.map(group, member, SELF, packet, packet.length);
    }

    /** The map of these parts, its signature none: taken unchecked, since no key of its author is known. */
    private static byte[] packet(final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(part.getBytes(StandardCharsets.UTF_8));
        }
        return GroupWholeMap.packet(GroupWholeMap.signed(bytes), new byte[NgcHistSigParser.SIGNATURE_SIZE]);
    }

    /**
     * A text of member to the group that comes at the wire's time: stored as the receive path stores it, then handed
     * over as one that would notify as a message of its own; now says whether it notifies now. Its row.
     */
    private long came(final String member, final String words)
    {
        return cameIn(null, member, words);
    }

    /** As {@link #came}, for a text whose row stands in topic (null for General), as the receive path placed it. */
    private long cameIn(final String topic, final String member, final String words)
    {
        final long row = stored(member, words, 0L);
        TrifaToxService.orma.updateGroupMessage().idEq(row).message_id_tox(idOf(row)).execute();
        now = probe.textIn(group, row, member, words, true, NAME, topic, probe.now, id(row));
        return row;
    }

    /** A text of member in the group stored as the receive path stores it, under toxcore's id messageId. Its row. */
    private long stored(final String member, final String words, final long messageId)
    {
        return text(group, member, words, probe.now, String.format(Locale.ROOT, "%08x", messageId));
    }

    /** A text of member in groupId stored as the receive path stores it: theirs, new, its time sentAt. Its row. */
    private static long text(final String groupId, final String member, final String words, final long sentAt,
                             final String messageId)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.tox_group_peer_pubkey = member;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = sentAt;
        m.rcvd_timestamp = sentAt;
        m.message_id_tox = messageId;
        m.is_new = true;
        final long row = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(row > 0);
        return row;
    }

    /** An edit (0x41) from peer of the text toxcore gave messageId, written at editSeconds, as toxcore gives it. */
    private static void edits(final long peer, final String messageId, final long editSeconds, final String words)
    {
        final byte[] packet = HelperMessageEdit.buildGroupEditPacket(messageId, editSeconds, words);
        assertNotNull(packet);
        HelperMessageEdit.handleIncomingGroupEdit(GROUP_NUMBER, peer, packet, packet.length);
    }

    private static GroupMessage read(final long id)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private static List<GroupMessage> rowsOf(final long... ids)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        for (final long id : ids)
        {
            rows.add(read(id));
        }
        return rows;
    }

    /** The rows of a group in the order they were stored. */
    private static List<GroupMessage> rowsOfGroup(final String groupId)
    {
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId).orderByIdAsc().toList();
    }

    /**
     * The ids of the texts a message names by toxcore's id of its first: those of its whole in their order, or its
     * own alone.
     */
    private static List<String> idsOf(final String groupId, final long messageId)
    {
        final String id = String.format(Locale.ROOT, "%08x", messageId);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId)
                                                            .message_id_toxEq(id).toList();
        assertEquals("one row of " + id, 1, rows.size());
        final List<String> ids = new ArrayList<>();
        if (rows.get(0).whole_first <= 0L)
        {
            ids.add(id);
            return ids;
        }
        final List<GroupMessage> parts = new ArrayList<>(TrifaToxService.orma.selectFromGroupMessage()
                                                                             .whole_firstEq(rows.get(0).whole_first)
                                                                             .toList());
        parts.sort((x, y) -> Integer.compare(x.whole_index, y.whole_index));
        for (final GroupMessage part : parts)
        {
            ids.add(part.message_id_tox);
        }
        return ids;
    }

    private static List<String> texts(final List<GroupMessage> rows)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessage m : rows)
        {
            out.add(m.text);
        }
        return out;
    }

    private static List<String> strings(final JsonArray array)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : array)
        {
            out.add(e.getAsString());
        }
        return out;
    }

    /** The ids toxcore gave the texts each notification given names first. */
    private List<Long> alertedIds()
    {
        final List<Long> out = new ArrayList<>();
        for (final WholeReceiveProbe.Alerted alerted : probe.alerted)
        {
            out.add(alerted.messageId);
        }
        return out;
    }

    private static void assertWhole(final long id, final long wholeFirst, final int wholeIndex)
    {
        assertWhole("", id, wholeFirst, wholeIndex);
    }

    private static void assertWhole(final String what, final long id, final long wholeFirst, final int wholeIndex)
    {
        final GroupMessage m = read(id);
        assertEquals(what + "the whole of row " + id, wholeFirst, m.whole_first);
        assertEquals(what + "the place of row " + id, wholeIndex, m.whole_index);
    }

    /** After an edit the path dropped: the whole of first and second as it was, its words and its book. */
    private static void assertStill(final String what, final long first, final long second)
    {
        assertEquals(what + ": the words of row " + first, "ab", read(first).text);
        assertWhole(what + ": ", first, first, 1);
        assertWhole(what + ": ", second, first, 2);
        assertNotNull(what + ": the book keeps the whole", GroupWholeBook.of(first));
    }

    private int bookCount()
    {
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM " + GroupWholeBook.TABLE, null))
        {
            assertTrue(c.moveToFirst());
            return c.getInt(0);
        }
    }

    /**
     * What the log's adds and the main thread were given until now is done, and what each gave the other then: the
     * main thread may hand the adds a read (GroupMessageListFragment.modify_message), and the adds the main thread
     * what they read.
     */
    private static void settle()
    {
        for (int round = 0; round < 2; round++)
        {
            final CountDownLatch done = new CountDownLatch(1);
            try
            {
                final Method after = HelperGroup.class.getDeclaredMethod("after_group_row_adds", Runnable.class);
                after.setAccessible(true);
                after.invoke(null, (Runnable) done::countDown);
                assertTrue("the adds of the log ran", done.await(10, TimeUnit.SECONDS));
            }
            catch (ReflectiveOperationException | InterruptedException e)
            {
                throw new AssertionError(e);
            }
            ShadowLooper.idleMainLooper();
        }
    }

    /** The rows of the open log, each its id and its words. */
    private static List<String> shown(final GroupMessageListFragment log)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < log.adapter.getItemCount(); i++)
        {
            final GroupMessage m = log.adapter.getMessageAtPosition(i);
            out.add(m.id + " " + m.text);
        }
        return out;
    }

    private static byte[] hexBytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
