package com.zoffcc.applications.trifa;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the map of a whole as a serve of the history sends it, the private
 * packet 02 6E, on the two paths that serve rows: the 130 minutes with their long part (HelperGroup
 * .sync_group_message_history, docs/NETWORK.md C6 rule 36) and a new member's session (NewMemberHistoryServer). Each
 * whole once a serve, right before the first of its parts that goes, for a whole whose every part this device holds
 * under its id; to the member served alone, and only where these paths serve at all (a public group, or a session of a
 * group its founder made Visible, docs/DESIGN-history-new-members.md rule 14). The rows are in a real SQLite file with
 * the tables of a profile; the map of a member's whole is that of the vectors (tools/long-texts, relayedWrites u01).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupWholeServeTest.Tox.class})
public class GroupWholeServeTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    private static final long GROUP_NUMBER = 901L;
    private static final long SELF = 0L;
    private static final String SELF_KEY = key("0E");
    /** The member served: C of the vectors. */
    private static final long ASKER = 5L;
    /** The author of the vectors' whole m01: A. */
    private static final long AUTHOR = 6L;
    /** Another member, B. */
    private static final long OTHER = 7L;
    private static final int PUBLIC = 0;
    private static final int PRIVATE = 1;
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
    private static final byte[] SIGNATURE = filled(64, 0x5A);
    private static final int SESSION = 41;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private Context savedContext;
    private boolean wasStarted;
    private String group;
    private String a;
    private String b;
    private String c;
    private byte[] m01Map;
    private byte[] u01Packet;
    private byte[] m02Map;
    private long now;
    private long clock;

    @Before
    public void setUp() throws Exception
    {
        final JsonObject v = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                               StandardCharsets.UTF_8)).getAsJsonObject();
        final JsonObject g = v.getAsJsonObject("group");
        final JsonObject members = g.getAsJsonObject("members");
        a = members.getAsJsonObject("A").get("key").getAsString().toUpperCase(Locale.ROOT);
        b = members.getAsJsonObject("B").get("key").getAsString().toUpperCase(Locale.ROOT);
        c = members.getAsJsonObject("C").get("key").getAsString().toUpperCase(Locale.ROOT);
        final JsonObject u01 = v.getAsJsonObject("cases").getAsJsonArray("relayedWrites").get(0).getAsJsonObject();
        assertEquals("u01", u01.get("name").getAsString());
        m01Map = hexBytes(u01.get("map").getAsString());
        u01Packet = hexBytes(u01.get("packet").getAsString());
        final JsonObject m02 = v.getAsJsonObject("cases").getAsJsonArray("mapWrites").get(1).getAsJsonObject();
        assertEquals("m02", m02.get("name").getAsString());
        m02Map = hexBytes(m02.get("packet").getAsString());

        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        savedContext = MainActivity.context_s;
        MainActivity.context_s = RuntimeEnvironment.getApplication();
        NgcHistorySyncBudget.resetAllForTest();
        NgcHistoryServeLedger.reset();
        NgcHistoryRequestPolicy.resetAllForTest();
        Tox.reset(GROUP_NUMBER, hexBytes(g.get("groupId").getAsString()));
        Tox.privacy = PUBLIC;
        Tox.member(ASKER, c, "C");
        Tox.member(AUTHOR, a, "A");
        Tox.member(OTHER, b, "B");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GROUP_NUMBER);
        now = System.currentTimeMillis();
        clock = now - 3L * MINUTE_MS;
    }

    @After
    public void tearDown()
    {
        ChatBadgeBook.useStoreForTest(null);
        NgcHistoryRequestPolicy.resetAllForTest();
        NgcHistoryServeLedger.reset();
        MainActivity.context_s = savedContext;
        TrifaToxService.is_tox_started = wasStarted;
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        Tox.reset(-1L, new byte[32]);
        if (db != null)
        {
            db.close();
        }
    }

    // ---- the 130 minutes ----

    @Test
    public void the_130_minutes_serve_a_member_s_whole_with_its_map_right_before_its_first_part() throws Exception
    {
        u01();
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003"), served(4));
        // Byte for byte the reference's: the author's map as it came, the author's key, the id of each part.
        assertArrayEquals(u01Packet, Tox.packetsTo(ASKER).get(0));
        // To the member served alone.
        assertEquals(Collections.emptyList(), Tox.packetsTo(AUTHOR));
        assertEquals(Collections.emptyList(), Tox.packetsTo(OTHER));
    }

    @Test
    public void a_whole_whose_parts_were_stored_newest_first_names_them_in_the_order_of_its_parts() throws Exception
    {
        // As a long part brings them: the third part's row first.
        final long r3 = text(a, "all", "00000003", clock + 2L);
        final long r2 = text(a, "upon you ", "00000002", clock + 1L);
        final long r1 = text(a, "Peace be ", "00000001", clock);
        assertTrue(GroupWholeBook.theirs(group, a, new long[]{r1, r2, r3}, "Peace be upon you all", m01Map));
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003"), served(4));
        assertArrayEquals(u01Packet, Tox.packetsTo(ASKER).get(0));
    }

    @Test
    public void a_whole_of_ours_goes_with_its_map_and_our_key() throws Exception
    {
        ours(m02Map, "0a000001", "0a000002");
        serve();
        assertEquals(Arrays.asList("02 6e 0a000001,0a000002", "01 02 0a000001", "01 02 0a000002"), served(3));
        assertArrayEquals(relayed(m02Map, SELF_KEY, "0a000001", "0a000002"), Tox.packetsTo(ASKER).get(0));
    }

    @Test
    public void a_part_the_member_holds_moves_the_map_to_the_next_part_and_a_whole_it_holds_goes_without_one()
            throws Exception
    {
        // The first part alone, served: the member is known to hold it.
        final long r1 = text(a, "Peace be ", "00000001", clock);
        serve();
        assertEquals(Collections.singletonList("01 02 00000001"), served(1));
        // Its other parts come, and the three are one whole: the next serve sends the map before the second.
        final long r2 = text(a, "upon you ", "00000002", clock + 1L);
        final long r3 = text(a, "all", "00000003", clock + 2L);
        assertTrue(GroupWholeBook.theirs(group, a, new long[]{r1, r2, r3}, "Peace be upon you all", m01Map));
        NgcHistoryRequestPolicy.resetAllForTest();
        serve();
        assertEquals(Arrays.asList("01 02 00000001", "02 6e 00000001,00000002,00000003", "01 02 00000002",
                                   "01 02 00000003"), served(4));
        // The member holds every part: a serve that sends none of them sends no map.
        NgcHistoryRequestPolicy.resetAllForTest();
        serve();
        assertEquals(Arrays.asList("01 02 00000001", "02 6e 00000001,00000002,00000003", "01 02 00000002",
                                   "01 02 00000003"), served(4));
    }

    @Test
    public void a_whole_with_a_part_of_ours_that_waits_for_its_id_goes_without_a_map() throws Exception
    {
        u01();
        // Its third part waits as the rest of the whole (docs/LONG-TEXTS.md 7.1): no id yet, and not served.
        ours(m01Map, "0a000001", "0a000002", HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003", "01 02 0a000001", "01 02 0a000002"), served(6));
    }

    @Test
    public void no_map_where_the_book_keeps_none_or_one_it_cannot_read_or_one_of_another_count_of_parts()
            throws Exception
    {
        u01();
        // The book forgot the whole, its rows still bound.
        final long[] forgotten = theirs(b, m02Map, "0b000001", "0b000002");
        assertTrue(OrmaDatabase.run_update_with_args(GroupWholeBook.FORGET_SQL, forgotten[0]) >= 0);
        // A map that is no map.
        theirs(b, new byte[]{0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35, 0x02, 0x6E, 0x00}, "0b000003", "0b000004");
        // A map of three parts over two rows.
        theirs(a, m01Map, "00000011", "00000012");
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003", "01 02 0b000001", "01 02 0b000002", "01 02 0b000003",
                                   "01 02 0b000004", "01 02 00000011", "01 02 00000012"), served(10));
    }

    @Test
    public void no_map_while_a_part_is_gone_private_or_of_another_author() throws Exception
    {
        u01();
        // A part deleted here.
        final long[] gone = theirs(b, m02Map, "0b000001", "0b000002");
        TrifaToxService.orma.deleteFromGroupMessage().idEq(gone[1]).execute();
        // A part a private message: never served, and no map names it.
        final long[] hidden = theirs(b, m02Map, "0b000003", "0b000004");
        TrifaToxService.orma.updateGroupMessage().idEq(hidden[1]).private_message(1).execute();
        // A part of another author.
        final long[] mixed = theirs(b, m02Map, "0b000005", "0b000006");
        TrifaToxService.orma.updateGroupMessage().idEq(mixed[1]).tox_group_peer_pubkey(a).execute();
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003", "01 02 0b000001", "01 02 0b000003", "01 02 0b000005",
                                   "01 02 0b000006"), served(8));
    }

    @Test
    public void the_130_minutes_try_a_map_toxcore_refuses_once_and_serve_its_parts() throws Exception
    {
        u01();
        Tox.refuseMaps = true;
        serve();
        assertEquals(Arrays.asList("01 02 00000001", "01 02 00000002", "01 02 00000003"), served(3));
        assertEquals(1, Tox.mapsRefused.get());
    }

    // ---- the long part ----

    @Test
    public void the_long_part_sends_the_map_before_the_newest_part_it_sends() throws Exception
    {
        seen(now - 2L * DAY_MS);
        clock = now - 3L * HOUR_MS;
        signed(u01());
        askLong();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "02 02 00000003", "01 02 00000003",
                                   "02 02 00000002", "01 02 00000002", "02 02 00000001", "01 02 00000001"), served(7));
    }

    @Test
    public void the_130_minutes_and_their_long_part_are_one_serve_that_sends_a_map_once() throws Exception
    {
        seen(now - 2L * DAY_MS);
        // Its first part 131 minutes old, the long part's; the others 129 minutes, the 130 minutes'.
        final long r1 = text(a, "Peace be ", "00000001", now - 131L * MINUTE_MS);
        final long r2 = text(a, "upon you ", "00000002", now - 129L * MINUTE_MS);
        final long r3 = text(a, "all", "00000003", now - 129L * MINUTE_MS + 1L);
        assertTrue(GroupWholeBook.theirs(group, a, new long[]{r1, r2, r3}, "Peace be upon you all", m01Map));
        signed(new long[]{r1, r2, r3});
        askLong();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "02 02 00000002", "01 02 00000002",
                                   "02 02 00000003", "01 02 00000003", "02 02 00000001", "01 02 00000001"), served(7));
    }

    // ---- a new member's session ----

    @Test
    public void a_session_of_a_private_group_made_visible_sends_the_map_and_counts_it_in_neither_its_rows_nor_its_end()
            throws Exception
    {
        // Rule 14: the founder made the private group Visible.
        Tox.privacy = PRIVATE;
        visible(true);
        u01();
        ask(NewMemberHistory.MOST_ROWS);
        assertEquals(Arrays.asList("02 61 verdict=0 rows=3", "02 6e 00000001,00000002,00000003", "01 02 00000001",
                                   "01 02 00000002", "01 02 00000003", "02 65 status=0 rows=3"), session());
        assertArrayEquals(u01Packet, Tox.packetsTo(ASKER).get(1));
        assertEquals(Collections.emptyList(), Tox.packetsTo(AUTHOR));
        assertEquals(Collections.emptyList(), Tox.packetsTo(OTHER));
    }

    @Test
    public void a_session_that_leaves_the_first_part_out_sends_the_map_before_the_second() throws Exception
    {
        visible(true);
        u01();
        // The newest two rows.
        ask(2);
        assertEquals(Arrays.asList("02 61 verdict=0 rows=2", "02 6e 00000001,00000002,00000003", "01 02 00000002",
                                   "01 02 00000003", "02 65 status=0 rows=2"), session());
    }

    @Test
    public void a_session_whose_map_toxcore_refuses_ten_times_ends_with_status_1() throws Exception
    {
        visible(true);
        u01();
        Tox.refuseMaps = true;
        ask(NewMemberHistory.MOST_ROWS);
        assertEquals(Arrays.asList("02 61 verdict=0 rows=3", "02 65 status=1 rows=0"), session());
        assertEquals(10, Tox.mapsRefused.get());
    }

    @Test
    public void a_session_sends_no_map_of_a_whole_the_book_keeps_none_of_and_serves_it_to_its_end() throws Exception
    {
        visible(true);
        u01();
        // The book forgot this whole, its rows still bound: its parts go without a map, and the session goes on.
        final long[] forgotten = theirs(b, m02Map, "0b000001", "0b000002");
        assertTrue(OrmaDatabase.run_update_with_args(GroupWholeBook.FORGET_SQL, forgotten[0]) >= 0);
        ask(NewMemberHistory.MOST_ROWS);
        assertEquals(Arrays.asList("02 61 verdict=0 rows=5", "02 6e 00000001,00000002,00000003", "01 02 00000001",
                                   "01 02 00000002", "01 02 00000003", "01 02 0b000001", "01 02 0b000002",
                                   "02 65 status=0 rows=5"), session());
    }

    @Test
    public void the_session_of_a_group_kept_hidden_sends_no_map() throws Exception
    {
        visible(false);
        u01();
        ask(NewMemberHistory.MOST_ROWS);
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (Tox.packetsTo(ASKER).isEmpty() && System.currentTimeMillis() < until)
        {
            Thread.sleep(25L);
        }
        Thread.sleep(QUIET_MS);
        assertEquals(Collections.singletonList("02 61 verdict=1 rows=0"), labels(Tox.packetsTo(ASKER)));
    }

    // ---- where the serves go ----

    @Test
    public void the_130_minutes_send_no_map_in_a_private_group_nor_where_its_privacy_or_its_state_is_not_read()
            throws Exception
    {
        u01();
        Tox.privacy = PRIVATE;
        serve();
        Tox.privacy = PUBLIC;
        Tox.throwOnPrivacy = true;
        serve();
        Tox.throwOnPrivacy = false;
        // toxcore holds no shared state of the group yet: its name is empty, its privacy its default.
        Tox.name = "";
        serve();
        Thread.sleep(QUIET_MS);
        assertEquals(Collections.emptyList(), labels(Tox.packetsTo(ASKER)));
        // The rule comes before the cooldown: the same group, public and known, is served at once.
        Tox.name = "Family";
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003"), served(4));
    }

    @Test
    public void the_map_goes_to_the_member_served_alone_never_to_ourselves() throws Exception
    {
        u01();
        HelperGroup.sync_group_message_history(GROUP_NUMBER, SELF);
        Thread.sleep(QUIET_MS);
        assertEquals(Collections.emptyList(), labels(Tox.packetsTo(SELF)));
        serve();
        assertEquals(Arrays.asList("02 6e 00000001,00000002,00000003", "01 02 00000001", "01 02 00000002",
                                   "01 02 00000003"), served(4));
        assertEquals(Collections.emptyList(), Tox.packetsTo(AUTHOR));
        assertEquals(Collections.emptyList(), Tox.packetsTo(OTHER));
        assertEquals(Collections.emptyList(), Tox.packetsTo(SELF));
    }

    // ---- the paths ----

    /** The 130 minutes to the member served, as its 01 01 makes them. */
    private static void serve()
    {
        HelperGroup.sync_group_message_history(GROUP_NUMBER, ASKER);
    }

    /** The long request of a member whose newest row is more than a day old: since is a day back. */
    private void askLong()
    {
        HelperGroup.sync_group_message_history(GROUP_NUMBER, ASKER, now / 1000L - DAY_MS / 1000L);
    }

    /** The member's 02 60 for the last hour, at most {@code most} rows, as toxcore hands it to the app. */
    private void ask(final int most)
    {
        final byte[] request = NewMemberHistory.request(SESSION, now / 1000L - HOUR_MS / 1000L, 0L, most, 0);
        NewMemberHistoryServer.onRequest(GROUP_NUMBER, ASKER, request, request.length);
    }

    /** What this device holds for the group: Visible or Hidden, as its founder said. */
    private void visible(final boolean visible)
    {
        NewMemberHistoryStore.hold(NewMemberHistoryStore.prefs(RuntimeEnvironment.getApplication()), group,
                                   visible ? NewMemberHistory.SETTING_VISIBLE : NewMemberHistory.SETTING_HIDDEN);
    }

    /** When this device first saw the member served in the group. */
    private void seen(final long firstSeenMs)
    {
        final GroupPeerDB p = new GroupPeerDB();
        p.group_identifier = group;
        p.tox_group_peer_pubkey = c;
        p.peer_name = "C";
        p.first_join_timestamp = firstSeenMs;
        TrifaToxService.orma.insertIntoGroupPeerDB(p);
    }

    /**
     * What went to the member served, once there is as much as expected and a while longer for any that should not
     * have gone.
     */
    private static List<String> served(final int expected) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (labels(Tox.packetsTo(ASKER)).size() < expected && System.currentTimeMillis() < until)
        {
            Thread.sleep(25L);
        }
        Thread.sleep(QUIET_MS);
        return labels(Tox.packetsTo(ASKER));
    }

    /** What went to the member served, once its session ended (02 65), toxcore refusing ten times at most. */
    private static List<String> session() throws InterruptedException
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (!ended() && System.currentTimeMillis() < until)
        {
            Thread.sleep(25L);
        }
        Thread.sleep(QUIET_MS);
        return labels(Tox.packetsTo(ASKER));
    }

    private static boolean ended()
    {
        for (final byte[] p : Tox.packetsTo(ASKER))
        {
            if (p.length > 7 && p[6] == NewMemberHistory.VERSION && p[7] == NewMemberHistory.PKT_END)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * A 01 02 and a 02 02 by the message id of their text, a map 02 6E by the ids it names, the answer 02 61 and the
     * end 02 65 of a session by what they say; any other packet by its kind.
     */
    private static List<String> labels(final List<byte[]> packets)
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] p : packets)
        {
            if (p.length >= 12 && (p[6] == 0x01 || p[6] == 0x02) && p[7] == 0x02)
            {
                out.add(String.format(Locale.ROOT, "%02x 02 %02x%02x%02x%02x", p[6], p[8], p[9], p[10], p[11]));
            }
            else if (p.length > 10 && p[6] == 0x02 && p[7] == 0x6E)
            {
                final int count = p[9] & 0xFF;
                final StringBuilder ids = new StringBuilder();
                for (int i = 0; i < count; i++)
                {
                    final int at = GroupWholeMap.length(count) + 32 + 4 * i;
                    ids.append(i == 0 ? "" : ",").append(hex(Arrays.copyOfRange(p, at, at + 4)));
                }
                out.add("02 6e " + ids);
            }
            else if (p.length >= 23 && p[6] == NewMemberHistory.VERSION && p[7] == NewMemberHistory.PKT_ANSWER)
            {
                out.add("02 61 verdict=" + p[12] + " rows=" + ByteBuffer.wrap(p, 21, 2).getShort());
            }
            else if (p.length >= 15 && p[6] == NewMemberHistory.VERSION && p[7] == NewMemberHistory.PKT_END)
            {
                out.add("02 65 status=" + p[12] + " rows=" + ByteBuffer.wrap(p, 13, 2).getShort());
            }
            else
            {
                out.add(String.format(Locale.ROOT, "%02x %02x", p[6], p[7]));
            }
        }
        return out;
    }

    // ---- the rows ----

    /** A's whole m01 as it came, its rows under the ids of u01, 3 minutes old. */
    private long[] u01()
    {
        final long r1 = text(a, "Peace be ", "00000001", clock);
        final long r2 = text(a, "upon you ", "00000002", clock + 1L);
        final long r3 = text(a, "all", "00000003", clock + 2L);
        assertTrue(GroupWholeBook.theirs(group, a, new long[]{r1, r2, r3}, "Peace be upon you all", m01Map));
        clock += 16L;
        return new long[]{r1, r2, r3};
    }

    /** A whole of a member under these ids, its map the one given, its parts the words "x" and "y" and so on. */
    private long[] theirs(final String author, final byte[] map, final String... ids)
    {
        final long[] rows = new long[ids.length];
        final StringBuilder words = new StringBuilder();
        for (int i = 0; i < ids.length; i++)
        {
            final String part = String.valueOf((char) ('x' + i));
            rows[i] = text(author, part, ids[i], clock + i);
            words.append(part);
        }
        assertTrue(GroupWholeBook.theirs(group, author, rows, words.toString(), map));
        clock += 16L;
        return rows;
    }

    /** A whole of ours under these ids, its map the one given: the row of its first part first, as it went. */
    private void ours(final byte[] map, final String... ids)
    {
        GroupMessage first = null;
        final StringBuilder words = new StringBuilder();
        for (int i = 0; i < ids.length; i++)
        {
            final GroupMessage m = row(SELF_KEY, String.valueOf((char) ('x' + i)), ids[i], clock + i);
            m.direction = 1;
            if (first != null)
            {
                GroupWholeBook.partOf(m, first.id, i);
            }
            m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
            words.append(m.text);
            if (first == null)
            {
                first = m;
            }
        }
        GroupWholeBook.ourFirst(first, words.toString(), map);
        clock += 16L;
    }

    /** These rows keep their author's signature (02 51), so the long part may serve them. */
    private static void signed(final long[] rows)
    {
        for (final long row : rows)
        {
            TrifaToxService.orma.updateGroupMessage().idEq(row).author_sig(hex(SIGNATURE))
                                .author_sig_ts(System.currentTimeMillis() / 1000L - 3L * 3600L).execute();
        }
    }

    private long text(final String author, final String words, final String id, final long sentMs)
    {
        return TrifaToxService.orma.insertIntoGroupMessage(row(author, words, id, sentMs));
    }

    /** A text of the group that came first-hand at sentMs. */
    private GroupMessage row(final String author, final String words, final String id, final long sentMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.tox_group_peername = "Member";
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.private_message = 0;
        m.was_synced = false;
        m.text = words;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs;
        m.message_id_tox = id;
        return m;
    }

    /** The map of the history a serve sends: the map, the author's key, each part's id (docs/LONG-TEXTS.md 7.5). */
    private static byte[] relayed(final byte[] map, final String author, final String... ids)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(map, 0, map.length);
        final byte[] key = hexBytes(author);
        out.write(key, 0, key.length);
        for (final String id : ids)
        {
            final byte[] bytes = hexBytes(id);
            out.write(bytes, 0, bytes.length);
        }
        return out.toByteArray();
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

    private static byte[] filled(final int n, final int value)
    {
        final byte[] out = new byte[n];
        Arrays.fill(out, (byte) value);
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

    private static byte[] hexBytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    // ---- toxcore ----

    /**
     * toxcore, as far as the serves ask it: one group, its privacy and its state, its members, ourselves, and what goes
     * out to a member alone; a map (02 6E) refused when the test says so, each refusal counted.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static volatile long group = -1L;
        static volatile int privacy = PRIVATE;
        static volatile boolean throwOnPrivacy = false;
        /** The group's name: empty while toxcore has no shared state of the group (it holds its defaults then). */
        static volatile String name = "Family";
        static volatile boolean refuseMaps = false;
        static final AtomicInteger mapsRefused = new AtomicInteger();
        private static volatile byte[] chatId = new byte[32];
        private static final Map<Long, String> KEYS = new ConcurrentHashMap<>();
        private static final Map<Long, String> NAMES = new ConcurrentHashMap<>();
        /** Every packet that went to a member alone, with that member. */
        private static final List<Object[]> SENT = new CopyOnWriteArrayList<>();

        static void reset(final long groupNumber, final byte[] id)
        {
            group = groupNumber;
            chatId = id.clone();
            privacy = PRIVATE;
            throwOnPrivacy = false;
            name = "Family";
            refuseMaps = false;
            mapsRefused.set(0);
            KEYS.clear();
            NAMES.clear();
            SENT.clear();
        }

        static void member(final long peer, final String publicKey, final String peerName)
        {
            KEYS.put(peer, publicKey);
            NAMES.put(peer, peerName);
        }

        /** The packets that went to {@code peer} alone, in order. */
        static List<byte[]> packetsTo(final long peer)
        {
            final List<byte[]> out = new ArrayList<>();
            for (final Object[] sent : SENT)
            {
                if ((Long) sent[0] == peer)
                {
                    out.add((byte[]) sent[1]);
                }
            }
            return out;
        }

        @Implementation
        protected static int tox_group_get_privacy_state(final long group_number)
        {
            if (throwOnPrivacy)
            {
                throw new IllegalStateException("toxcore is gone");
            }
            return group_number == group ? privacy : -1;
        }

        @Implementation
        protected static String tox_group_get_name(final long group_number)
        {
            return group_number == group ? name : null;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return group_number == group ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_self_get_public_key(final long group_number)
        {
            return group_number == group ? SELF_KEY : "-1";
        }

        /** A member, not an observer: an observer answers no 02 60 (rule 15). */
        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            return group_number == group ? ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value : -1;
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (group_number != group)
            {
                return -1;
            }
            chat_id_buffer.put(chatId);
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[32];
            chat_id_buffer.rewind();
            chat_id_buffer.get(id);
            chat_id_buffer.rewind();
            return Arrays.equals(id, chatId) ? group : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            if (group_number != group)
            {
                return null;
            }
            return peer_id == SELF ? SELF_KEY : KEYS.get(peer_id);
        }

        @Implementation
        protected static long tox_group_peer_by_public_key(final long group_number, final String peer_public_key)
        {
            for (final Map.Entry<Long, String> member : KEYS.entrySet())
            {
                if (group_number == group && member.getValue().equalsIgnoreCase(peer_public_key))
                {
                    return member.getKey();
                }
            }
            return -1L;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return group_number == group ? KEYS.size() : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            if (group_number != group)
            {
                return null;
            }
            final long[] peers = new long[KEYS.size()];
            int i = 0;
            for (final Long peer : KEYS.keySet())
            {
                peers[i++] = peer;
            }
            Arrays.sort(peers);
            return peers;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return (group_number == group && KEYS.containsKey(peer_id))
                   ? ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value : 0;
        }

        @Implementation
        protected static String tox_group_peer_get_name(final long group_number, final long peer_id)
        {
            return group_number == group ? NAMES.get(peer_id) : null;
        }

        @Implementation
        protected static int tox_group_peer_get_role(final long group_number, final long peer_id)
        {
            return (group_number == group && KEYS.containsKey(peer_id))
                   ? ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (group_number != group)
            {
                return -1;
            }
            if (refuseMaps && data_length > 7 && data[6] == 0x02 && data[7] == 0x6E)
            {
                mapsRefused.incrementAndGet();
                return 0;
            }
            SENT.add(new Object[]{peer_id, Arrays.copyOf(data, data_length)});
            return 1;
        }
    }
}
