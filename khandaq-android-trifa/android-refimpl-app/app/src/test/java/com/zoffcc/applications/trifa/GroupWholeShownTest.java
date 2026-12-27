package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): a whole of a group is one message, where its first part stands,
 * with the whole's words: in the log, in the list of chats and of a topic, in what a search finds and in the reader of
 * a long text. Its other parts stand nowhere. A whole of ours whose rest waits shows as its parts, those that wait with
 * their clock, until its rest went (7.1). On a real SQLite file with the tables of a profile (AppSchemaForTest): the
 * runs of the reference, each bound as its receiver binds it (GroupWholeBook.theirs); our own wholes (ourFirst, partOf,
 * unbind); the open log as the rows come and change. GroupWholeShown and the new methods are reached by reflection,
 * so that the test is read before them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupWholeShownTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final String GROUP = "6e".repeat(32);
    private static final String OTHER_GROUP = "7a".repeat(32);
    /** A member, in capitals as toxcore gives the keys, and our own key in the group. */
    private static final String B = "BB".repeat(32);
    private static final String SELF = "5E".repeat(32);
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final long T0 = 1_795_870_000_000L;
    /** A map of the test: the book keeps its bytes as they are. */
    private static final byte[] MAP = {0x02, 0x6E, 0x01, 0x00, (byte) 0xFF, 0x7F};
    private static final List<String> LATER = Arrays.asList("j15", "j16", "j25", "j26");

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** The statements the database ran, as OrmaDatabase prepares them. */
    private final AtomicInteger statements = new AtomicInteger();
    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupMessageListFragment savedLog;
    private Handler savedHandler;
    private boolean savedAtBottom;
    private long sent = T0;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        savedLog = MainActivity.group_message_list_fragment;
        savedHandler = MainActivity.main_handler_s;
        savedAtBottom = GroupMessageListFragment.is_at_bottom;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, statements::incrementAndGet);
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        MainActivity.group_message_list_fragment = null;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        GroupMessageListFragment.is_at_bottom = false;
    }

    @After
    public void tearDown()
    {
        MainActivity.group_message_list_fragment = savedLog;
        MainActivity.main_handler_s = savedHandler;
        GroupMessageListFragment.is_at_bottom = savedAtBottom;
        ChatBadgeBook.useStoreForTest(null);
        GroupWholeMap.useForTest(null, null);
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /**
     * Each run of the reference (wholeRuns) as the log shows it: its texts stored as the receive path stores them (a
     * copy of a text, its id and its words, dropped by the dedup of the live path), each whole the receiver gives bound
     * then (GroupWholeBook.theirs), and the rows of the group read in their order through GroupWholeShown. Each message
     * says its author, the ids of its rows and its words. A map of the history goes to GroupWholeRelayed, which looks
     * for its texts in the rows of the group and binds them; a row of the history is stored as the receive path stores
     * it, a copy of one here not, and goes to GroupWholeRelayed then (docs/LONG-TEXTS.md 7.5); its signed copy (02 02)
     * stores nothing and makes no map look, so it is nothing here (GroupWholeRelayedInTest plays it through the receive
     * path). The runs of a delete (j15, j25, j26) play through the path of a delete (GroupWholeDeleteInTest), that of
     * an edit (j16) through the path of an edit (GroupWholeEditInTest).
     */
    @Test
    public void the_log_shows_each_run_of_the_reference_one_message_where_its_first_part_stands() throws Exception
    {
        final JsonObject vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                                      StandardCharsets.UTF_8)).getAsJsonObject();
        final JsonObject group = vectors.getAsJsonObject("group");
        final String groupId = group.get("groupId").getAsString().toLowerCase(Locale.ROOT);
        final JsonObject members = group.getAsJsonObject("members");
        final Map<String, String> labels = new HashMap<>();
        for (final String label : members.keySet())
        {
            labels.put(members.getAsJsonObject(label).get("key").getAsString().toUpperCase(Locale.ROOT), label);
        }
        final List<String> notPlayed = new ArrayList<>();
        final List<String> differ = new ArrayList<>();
        final StringBuilder how = new StringBuilder();
        boolean relayed = false;
        for (final JsonElement element : vectors.getAsJsonObject("cases").getAsJsonArray("wholeRuns"))
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("name").getAsString();
            if (LATER.contains(name))
            {
                notPlayed.add(name);
                continue;
            }
            db.execSQL("DELETE FROM GroupMessage");
            final Map<String, byte[]> known = new HashMap<>();
            for (final JsonElement label : c.getAsJsonArray("known"))
            {
                final JsonObject member = members.getAsJsonObject(label.getAsString());
                known.put(member.get("key").getAsString().toUpperCase(Locale.ROOT), bytes(member.get("hsk")
                                                                                                .getAsString()));
            }
            GroupWholeMap.useForTest(new KnownKeys(known), null);
            final WholeReceiverProbe receiver = new WholeReceiverProbe(groupId);
            final List<String[]> texts = new ArrayList<>();
            boolean ours = false;
            for (final JsonElement e : c.getAsJsonArray("events"))
            {
                final JsonObject event = e.getAsJsonObject();
                final long at = event.get("at").getAsLong();
                final String key = members.getAsJsonObject(event.get("from").getAsString()).get("key").getAsString()
                                          .toUpperCase(Locale.ROOT);
                final String kind = event.get("kind").getAsString();
                if (kind.equals("map"))
                {
                    final byte[] packet = bytes(event.get("packet").getAsString());
                    bind(groupId, receiver.map(key, packet, packet.length, at));
                    continue;
                }
                if (kind.equals("relayed") || kind.equals("history"))
                {
                    if (!ours)
                    {
                        // GroupWholeRelayed looks in the rows of this run, and keeps no map of another.
                        WholeRelayedProbe.reset();
                        ours = true;
                        relayed = true;
                    }
                    bind(groupId, receiver.tick(at));
                }
                if (kind.equals("relayed"))
                {
                    final byte[] packet = bytes(event.get("packet").getAsString());
                    WholeRelayedProbe.relayed(groupId, packet, packet.length, at);
                    continue;
                }
                if (kind.equals("signed"))
                {
                    continue;
                }
                assertTrue(name + " " + kind, kind.equals("text") || kind.equals("history"));
                final String id = event.get("id").getAsString();
                final String words = event.get("words").getAsString();
                boolean copy = false;
                for (final String[] text : texts)
                {
                    copy |= text[0].equals(key) && text[1].equals(id) && text[2].equals(words);
                }
                if (kind.equals("history"))
                {
                    if (!copy)
                    {
                        texts.add(new String[]{key, id, words});
                        theirText(groupId, key, words, T0 + at, id);
                    }
                    WholeRelayedProbe.history(groupId, key, id, at);
                    continue;
                }
                if (copy)
                {
                    continue;
                }
                texts.add(new String[]{key, id, words});
                final long row = theirText(groupId, key, words, T0 + at, id).id;
                bind(groupId, receiver.text(row, key, words.getBytes(StandardCharsets.UTF_8), at));
            }
            final List<String> want = new ArrayList<>();
            for (final JsonElement s : c.getAsJsonArray("shown"))
            {
                final JsonObject shown = s.getAsJsonObject();
                want.add(shown.get("from").getAsString() + " " + strings(shown.getAsJsonArray("ids")) + " "
                         + shown.get("words").getAsString());
            }
            final List<String> got = new ArrayList<>();
            for (final GroupMessage m : Shown.shown(rows(groupId)))
            {
                final List<String> ids = new ArrayList<>();
                if (m.whole_first == m.id)
                {
                    for (final GroupMessage part : TrifaToxService.orma.selectFromGroupMessage().whole_firstEq(m.id)
                                                                       .orderByIdAsc().toList())
                    {
                        ids.add(part.message_id_tox);
                    }
                }
                else
                {
                    ids.add(m.message_id_tox);
                }
                got.add(labels.get(m.tox_group_peer_pubkey) + " " + ids + " " + m.text);
            }
            if (!want.equals(got))
            {
                differ.add(name);
                how.append('\n').append(name).append(": ").append(c.get("why").getAsString())
                   .append("\n  expected ").append(want).append("\n  but was  ").append(got);
            }
        }
        if (relayed)
        {
            WholeRelayedProbe.reset();
        }
        assertTrue(differ.size() + " runs differ: " + String.join(" ", differ) + how, differ.isEmpty());
        assertEquals("the runs of a delete play in GroupWholeDeleteInTest, that of an edit in GroupWholeEditInTest",
                     LATER, notPlayed);
    }

    /**
     * A whole of ours: one message while all its parts went, its parts while its rest waits (for the group, or
     * refused: a row that waits either way), one again once its rest went, its parts once it is no whole. Another
     * whole of ours and a text of ours that waits on its own do not make it wait. A whole whose first row is gone is
     * its other parts, each a message of its own.
     */
    @Test
    public void our_whole_is_one_message_and_its_parts_while_its_rest_waits()
    {
        final GroupMessage first = ourText("Peace be ", "0a000001");
        GroupWholeBook.ourFirst(first, "Peace be upon you all", MAP);
        final GroupMessage second = ourPart(first, 1, "upon you ", "0a000002");
        final GroupMessage third = ourPart(first, 2, "all", PENDING);
        final GroupMessage other = ourText("Salam ", "0a000004");
        GroupWholeBook.ourFirst(other, "Salam alaikum", MAP);
        ourPart(other, 1, "alaikum", "0a000005");
        final GroupMessage alone = ourText("Ya akhi", PENDING);

        assertEquals(Arrays.asList("Peace be ", "upon you ", "all", "Salam alaikum", "Ya akhi"),
                     texts(Shown.shown(rows(GROUP))));
        assertEquals("Peace be ", Shown.one(read(first.id)).text);
        assertEquals("upon you ", Shown.one(read(second.id)).text);
        assertTrue(Shown.waits(read(third.id)));
        assertFalse(Shown.waits(read(second.id)));
        assertFalse("a text that waits on its own is of no whole", Shown.waits(read(alone.id)));
        assertFalse("a part of theirs", Shown.waits(theirPartPending()));

        set(third.id, "0a000003");
        assertEquals(Arrays.asList("Peace be upon you all", "Salam alaikum", "Ya akhi"),
                     texts(Shown.shown(rows(GROUP))));
        final GroupMessage one = Shown.one(read(first.id));
        assertEquals(first.id, one.id);
        assertEquals("Peace be upon you all", one.text);
        assertNull(Shown.one(read(second.id)));
        assertNull(Shown.one(read(third.id)));
        assertFalse(Shown.waits(read(third.id)));

        GroupWholeBook.unbind(GROUP, first.id);
        assertEquals(Arrays.asList("Peace be ", "upon you ", "all", "Salam alaikum", "Ya akhi"),
                     texts(Shown.shown(rows(GROUP))));

        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{other.id});
        assertNull(GroupWholeBook.of(other.id));
        assertEquals(Arrays.asList("Peace be ", "upon you ", "all", "alaikum", "Ya akhi"),
                     texts(Shown.shown(rows(GROUP))));
    }

    /**
     * Where no row is of a whole, the rows are given back as they are and nothing is read; the wholes of a log are read
     * in one statement, not one for each.
     */
    @Test
    public void nothing_is_read_where_no_row_is_of_a_whole_and_the_wholes_of_a_log_in_one_read()
    {
        theirText(GROUP, B, "Peace", T0 + 1, "00000001");
        ourText("Salam", "0a000002");
        final List<GroupMessage> plain = rows(GROUP);
        final int before = statements.get();
        assertSame(plain, Shown.shown(plain));
        assertSame(plain.get(0), Shown.one(plain.get(0)));
        assertNull(Shown.shown(null));
        assertNull(Shown.one(null));
        assertEquals(before, statements.get());

        for (int w = 0; w < 30; w++)
        {
            theirWhole(GROUP, "Word " + w + " ", "and more " + w);
        }
        final List<GroupMessage> log = rows(GROUP);
        final int read = statements.get();
        final List<GroupMessage> shown = Shown.shown(log);
        assertEquals("one read for 30 wholes", read + 1, statements.get());
        assertEquals(32, shown.size());
        assertEquals("Word 29 and more 29", shown.get(31).text);
    }

    /**
     * A search finds a whole once, as the message at its first with the whole's words: by a part of it, by two, and by
     * its words across the cut between two parts, which no row holds. Its rows' order is kept, and the wholes found by
     * their words alone come after. A whole of ours whose rest waits is found by its parts, as it shows. What a search
     * looks for is matched as the search writes it, its % and _ as themselves.
     */
    @Test
    public void a_search_finds_a_whole_once_at_its_first_by_its_words_across_its_cuts_too()
    {
        final GroupMessage plain = theirText(GROUP, B, "upon the road", T0 + 1, "00000001");
        final long[] whole = theirWhole(GROUP, "Peace be ", "upon you ", "all");
        final GroupMessage ours = ourText("Salam ", "0a000002");
        GroupWholeBook.ourFirst(ours, "Salam upon you", MAP);
        ourPart(ours, 1, "upon you", PENDING);
        final long[] marks = theirWhole(GROUP, "x a", "_b y");
        final long[] none = theirWhole(GROUP, "q a", "xb q");
        final long[] all = {plain.id, whole[0], ours.id, marks[0], none[0]};

        final List<GroupMessage> upon = Shown.found(search("upon"), like("upon"));
        assertEquals(Arrays.asList("upon the road", "Peace be upon you all", "upon you"), texts(upon));
        assertEquals(plain.id, upon.get(0).id);
        assertEquals(whole[0], upon.get(1).id);

        final List<GroupMessage> cut = Shown.found(search("be upon"), like("be upon"));
        assertEquals(Collections.singletonList("Peace be upon you all"), texts(cut));
        assertEquals(whole[0], cut.get(0).id);

        // Two parts of a whole hold it: found once, where its first stands among the rows.
        final List<GroupMessage> twice = Shown.found(search("a"), like("a"));
        assertEquals(Arrays.asList("upon the road", "Peace be upon you all", "Salam ", "x a_b y", "q axb q"),
                     texts(twice));
        final List<Long> ids = new ArrayList<>();
        for (final GroupMessage m : twice)
        {
            ids.add(m.id);
        }
        assertEquals(Arrays.asList(all[0], all[1], all[2], all[3], all[4]), ids);

        final List<GroupMessage> underscore = Shown.found(search("a_b"), like("a_b"));
        assertEquals(Collections.singletonList("x a_b y"), texts(underscore));
        assertEquals(marks[0], underscore.get(0).id);
        assertTrue(Shown.found(search("a%b"), like("a%b")).isEmpty());

        final List<GroupMessage> nothing = new ArrayList<>();
        assertTrue(Shown.found(nothing, like("Salam upon")).isEmpty());
        assertNull(Shown.found(null, like("upon")));
    }

    /**
     * The list of chats shows a group's whole by its first, with the whole's words, its time that of its first; and its
     * parts while its rest waits, the newest one that waits. General's and a topic's newest message alike.
     */
    @Test
    public void the_list_of_chats_and_a_topic_show_a_whole_at_its_first_with_its_words()
    {
        theirText(GROUP, B, "Before", T0 + 1, "00000001");
        final long[] whole = theirWhole(GROUP, "Peace be ", "upon you ", "all");
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        final GroupMessage last = ChatListUiHelper.group_last_message(GROUP);
        assertNotNull(last);
        assertEquals(whole[0], last.id);
        assertEquals("Peace be upon you all", last.text);
        final GroupMessage newest = ForumTopicScreens.newestShown(rows(GROUP), Collections.emptySet());
        assertNotNull(newest);
        assertEquals(whole[0], newest.id);
        assertEquals("Peace be upon you all", newest.text);

        final GroupMessage first = ourText("Salam ", "0a000002");
        GroupWholeBook.ourFirst(first, "Salam alaikum", MAP);
        final GroupMessage rest = ourPart(first, 1, "alaikum", PENDING);
        ChatListUiHelper.invalidate_group_last_message(GROUP);
        assertEquals(rest.id, ChatListUiHelper.group_last_message(GROUP).id);
        assertEquals("alaikum", ChatListUiHelper.group_last_message(GROUP).text);
        assertEquals(rest.id, ForumTopicScreens.newestShown(rows(GROUP), Collections.emptySet()).id);
    }

    /** The reader of a long text opened at a whole reads the whole's words, and a part of its own its own. */
    @Test
    public void the_reader_of_a_long_text_reads_the_words_of_the_whole() throws Exception
    {
        final long[] whole = theirWhole(GROUP, "Peace be ", "upon you ", "all");
        final GroupMessage plain = theirText(GROUP, B, "Before", T0 + 50, "00000009");
        final Method read = AirLongTextActivity.class.getDeclaredMethod("readText", Context.class, int.class,
                                                                         long.class);
        read.setAccessible(true);
        final Context context = RuntimeEnvironment.getApplication();
        assertEquals("Peace be upon you all", read.invoke(null, context, AirLongTextActivity.KIND_GROUP, whole[0]));
        assertEquals("Before", read.invoke(null, context, AirLongTextActivity.KIND_GROUP, plain.id));
    }

    /**
     * The open log: a whole of theirs bound shows at once as one message at its first, its other rows gone from it;
     * a part of a whole of ours that went after its first joins it no more; a part that waits shows the whole as its
     * parts again, and once it went, one message again; a whole no more reads the log again. All after the rows handed
     * to the log before (HelperGroup's adds), on the main thread.
     */
    @Test
    public void the_open_log_shows_a_whole_once_made_and_its_parts_while_its_rest_waits()
    {
        final GroupMessage b1 = theirText(GROUP, B, "Peace be ", T0 + 1, "00000001");
        final GroupMessage b2 = theirText(GROUP, B, "upon you ", T0 + 2, "00000002");
        final GroupMessage b3 = theirText(GROUP, B, "all", T0 + 3, "00000003");
        final GroupMessage x = ourText("Salam ", "0a000004");
        final OpenLog log = new OpenLog();
        log.current_group_id = GROUP;
        log.adapter = new GroupMessagelistAdapter(RuntimeEnvironment.getApplication(),
                                                  new ArrayList<>(Arrays.asList(read(b1.id), read(b2.id),
                                                                                read(b3.id), read(x.id))));
        MainActivity.group_message_list_fragment = log;

        assertTrue(GroupWholeBook.theirs(GROUP, B, new long[]{b1.id, b2.id, b3.id}, "Peace be upon you all", MAP));
        settle();
        assertEquals(Arrays.asList(b1.id + " Peace be upon you all", x.id + " Salam "), shown(log));

        GroupWholeBook.ourFirst(read(x.id), "Salam alaikum wa rahmatullah", MAP);
        final GroupMessage x2 = ourPart(x, 1, "alaikum ", "0a000005");
        HelperGroup.add_single_group_message_from_messge_id(x2.id, true);
        settle();
        assertEquals(Arrays.asList(b1.id + " Peace be upon you all", x.id + " Salam alaikum wa rahmatullah"),
                     shown(log));

        final GroupMessage x3 = ourPart(x, 2, "wa rahmatullah", PENDING);
        HelperGroup.add_single_group_message_from_messge_id(x3.id, true);
        settle();
        assertEquals(Arrays.asList(b1.id + " Peace be upon you all", x.id + " Salam ", x2.id + " alaikum ",
                                   x3.id + " wa rahmatullah"), shown(log));

        set(x3.id, "0a000006");
        log.modify_message(read(x3.id));
        settle();
        assertEquals(Arrays.asList(b1.id + " Peace be upon you all", x.id + " Salam alaikum wa rahmatullah"),
                     shown(log));

        assertEquals(0, log.reloads.get());
        GroupWholeBook.unbind(GROUP, x.id);
        assertEquals(1, log.reloads.get());
    }

    /**
     * Each whole made or undone asks a group's log read meanwhile to be read again: the generation of its group, by
     * the group whatever the case of its id, grows; another group's does not.
     */
    @Test
    public void each_whole_made_or_undone_asks_its_group_to_be_read_again()
    {
        final long before = Shown.generation(GROUP);
        final long other = Shown.generation(OTHER_GROUP);
        final long[] whole = theirWhole(GROUP, "Peace be ", "upon you");
        final long made = Shown.generation(GROUP);
        assertTrue(made > before);
        final GroupMessage first = ourText("Salam ", "0a000002");
        GroupWholeBook.ourFirst(first, "Salam alaikum", MAP);
        final long ours = Shown.generation(GROUP.toUpperCase(Locale.ROOT));
        assertTrue(ours > made);
        GroupWholeBook.unbind(GROUP, first.id);
        assertTrue(Shown.generation(GROUP) > ours);
        assertEquals(other, Shown.generation(OTHER_GROUP));
        assertTrue(whole[0] > 0);
    }

    // ---- helpers ----

    /** The open log of the group: its reads of the whole log counted, not made. */
    private static final class OpenLog extends GroupMessageListFragment
    {
        final AtomicInteger reloads = new AtomicInteger();

        @Override
        void update_all_messages_async()
        {
            reloads.incrementAndGet();
        }
    }

    /** What the log's adds and the main thread were given until now is done. */
    private static void settle()
    {
        final CountDownLatch done = new CountDownLatch(1);
        try
        {
            final Method after = HelperGroup.class.getDeclaredMethod("after_group_row_adds", Runnable.class);
            after.setAccessible(true);
            after.invoke(null, (Runnable) done::countDown);
            assertTrue("the adds of the log ran", done.await(10, TimeUnit.SECONDS));
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no HelperGroup.after_group_row_adds (docs/LONG-TEXTS.md 7.4)", e);
        }
        catch (ReflectiveOperationException | InterruptedException e)
        {
            throw new AssertionError(e);
        }
        ShadowLooper.idleMainLooper();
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

    /**
     * Binds each whole the receiver gives, as the receive path does (GroupWholeReceive): the rows of its parts, its
     * author the one of its first row.
     */
    private static void bind(final String groupId, final List<WholeReceiverProbe.Notice> notices)
    {
        for (final WholeReceiverProbe.Notice notice : notices)
        {
            if (notice.words != null)
            {
                final String author = read(notice.rows[0]).tox_group_peer_pubkey;
                assertTrue(GroupWholeBook.theirs(groupId, author, notice.rows, notice.words, notice.map));
            }
        }
    }

    /** A whole of B in groupId, its parts stored and bound as they came; the ids of its rows. */
    private long[] theirWhole(final String groupId, final String... parts)
    {
        final long[] rows = new long[parts.length];
        for (int i = 0; i < parts.length; i++)
        {
            rows[i] = theirText(groupId, B, parts[i], next(), String.format(Locale.ROOT, "%08x", next())).id;
        }
        assertTrue(GroupWholeBook.theirs(groupId, B, rows, String.join("", parts), MAP));
        return rows;
    }

    private GroupMessage theirText(final String groupId, final String key, final String words, final long at,
                                   final String id)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = groupId;
        m.tox_group_peer_pubkey = key;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at;
        m.message_id_tox = id;
        m.is_new = true;
        return stored(m);
    }

    /** A row of B, not stored, bound to a whole and with no id of toxcore: no part of ours that waits. */
    private static GroupMessage theirPartPending()
    {
        final GroupMessage m = new GroupMessage();
        m.id = 900L;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = B;
        m.direction = 0;
        m.text = "later";
        m.message_id_tox = PENDING;
        m.whole_first = 899L;
        m.whole_index = 2;
        return m;
    }

    /** A text of ours in GROUP, with toxcore's id or PENDING while it waits. */
    private GroupMessage ourText(final String words, final String id)
    {
        return stored(own(words, id));
    }

    /** The part k, from 0, of the whole of ours whose first is first: bound before it is stored, as sendText does. */
    private GroupMessage ourPart(final GroupMessage first, final int k, final String words, final String id)
    {
        final GroupMessage m = own(words, id);
        GroupWholeBook.partOf(m, first.id, k);
        return stored(m);
    }

    private GroupMessage own(final String words, final String id)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = SELF;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = next();
        m.rcvd_timestamp = m.sent_timestamp;
        m.message_id_tox = id;
        m.read = true;
        return m;
    }

    private long next()
    {
        sent += 1_000L;
        return sent;
    }

    private static GroupMessage stored(final GroupMessage m)
    {
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0);
        return m;
    }

    private static GroupMessage read(final long id)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    /** toxcore's id written on a row of ours that waited, as it went. */
    private static void set(final long id, final String messageIdTox)
    {
        TrifaToxService.orma.updateGroupMessage().idEq(id).message_id_tox(messageIdTox).execute();
    }

    /** The rows of a group in the order they were stored. */
    private static List<GroupMessage> rows(final String groupId)
    {
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(groupId).orderByIdAsc().toList();
    }

    /** The rows a search for needle finds by their words, as the searches read them. */
    private static List<GroupMessage> search(final String needle)
    {
        return TrifaToxService.orma.selectFromGroupMessage().textLike(like(needle)).orderByIdAsc().toList();
    }

    private static String like(final String needle)
    {
        return HelperGeneric.get_sqlite_search_string(needle);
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
        final List<String> list = new ArrayList<>();
        for (final JsonElement element : array)
        {
            list.add(element.getAsString());
        }
        return list;
    }

    private static byte[] bytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** The members a case knows in the group, each key to its history-signing key; no other key is known. */
    private static final class KnownKeys implements GroupLiveSignature.Keys
    {
        private final Map<String, byte[]> hsk;

        KnownKeys(final Map<String, byte[]> hsk)
        {
            this.hsk = hsk;
        }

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
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return hsk.get(memberKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return GroupFileSignatureTest.jdkVerify(hskPub, preimage, sig);
        }
    }

    /** GroupWholeShown, by reflection. */
    private static final class Shown
    {
        @SuppressWarnings("unchecked")
        static List<GroupMessage> shown(final List<GroupMessage> rows)
        {
            return (List<GroupMessage>) call("shown", new Class<?>[]{List.class}, rows);
        }

        static GroupMessage one(final GroupMessage row)
        {
            return (GroupMessage) call("one", new Class<?>[]{GroupMessage.class}, row);
        }

        static boolean waits(final GroupMessage row)
        {
            return (Boolean) call("waits", new Class<?>[]{GroupMessage.class}, row);
        }

        @SuppressWarnings("unchecked")
        static List<GroupMessage> found(final List<GroupMessage> rows, final String likePattern)
        {
            return (List<GroupMessage>) call("found", new Class<?>[]{List.class, String.class}, rows, likePattern);
        }

        static long generation(final String groupId)
        {
            return (Long) call("generation", new Class<?>[]{String.class}, groupId);
        }

        private static Object call(final String name, final Class<?>[] types, final Object... args)
        {
            final Class<?> type;
            try
            {
                type = Class.forName("com.zoffcc.applications.trifa.GroupWholeShown");
            }
            catch (ClassNotFoundException e)
            {
                throw new AssertionError("no GroupWholeShown (docs/LONG-TEXTS.md 7.4)", e);
            }
            try
            {
                final Method method = type.getDeclaredMethod(name, types);
                method.setAccessible(true);
                return method.invoke(null, args);
            }
            catch (InvocationTargetException e)
            {
                if (e.getCause() instanceof RuntimeException)
                {
                    throw (RuntimeException) e.getCause();
                }
                if (e.getCause() instanceof Error)
                {
                    throw (Error) e.getCause();
                }
                throw new AssertionError(e.getCause());
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError("no GroupWholeShown." + name + ": " + e, e);
            }
        }
    }
}
