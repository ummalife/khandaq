package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48, PWR-03): three lookups of a group's rows by a key read the rows of that key, not the whole group or
 * every row of a kind in every group, on a database made by every step of the app's schema (AppSchemaForTest), without
 * statistics and after ANALYZE (MaintenanceActivity makes them). A member's file by its id
 * (HelperGroup.find_group_message_by_msg_id_hash, which every event of a group file and group_incoming_file_exists
 * ask) read every row of its group; it reads the rows of the id through index_msg_id_hash_on_GroupMessage, in each
 * case its letters may have, and finds the row the whole group gave, on rows of every kind for ids of every kind. The
 * files a member sends (retry_pending_incoming_group_files_for_peer, at a sighting of the member) were read through
 * the index of the rows' type, every file of every group; they are read through the index of the member's key. A
 * private message served back as history (has_private_group_message_by_author_and_text, at each row of the history)
 * read every row of its group once SQLite had statistics; it reads the private messages. The app's own code runs
 * here, on the SQLite of Android (NATIVE, as NewestIndexTest), through sorm (SqliteJdbcForTest), and the plans are of
 * the statements it ran.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class GroupLookupByKeyTest
{
    private static final String FILE_ID_INDEX = "index_msg_id_hash_on_GroupMessage";
    private static final String MEMBER_INDEX = "index_tox_group_peer_pubkey_on_GroupMessage";
    private static final String PRIVATE_INDEX = "index_private_message_on_GroupMessage";
    /** Of one lookup of a file by its id: a range of the index for each case of the first four letters of the id. */
    private static final int RANGES_AT_MOST = 16;

    /** The groups of {@link #history}, each with so many rows, from so many members. */
    private static final int GROUPS = 6;
    private static final int ROWS_OF_A_GROUP = 600;
    private static final int MEMBERS_OF_A_GROUP = 12;

    private static final int FILE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;

    /** A group's id as the app stores it, lower case, and another group. */
    private static final String G = "0a1b2c3d".repeat(8);
    private static final String H = "f0e1d2c3".repeat(8);
    /** A file's id, as the app writes it, upper case: letters and digits mixed. */
    private static final String ID = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    /** One that begins with digits: its first four letters come late. */
    private static final String DIGITS_FIRST = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
    /** One with no letter at all. */
    private static final String NO_LETTER = "1234567890".repeat(6) + "1234";
    /** One with fewer than four letters. */
    private static final String FEW_LETTERS = "0000000000000000000000000000000000000000000000000000000000AB0C01";
    /** One that sorts after every hex id of its prefix: F at the fourth letter. */
    private static final String LAST_OF_ITS_PREFIX = "FFFF" + "0".repeat(60);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase ormaBefore;
    private Connection sqldbBefore;
    /** The statements sorm prepared on {@link #db}, in their order. */
    private final List<String> prepared = new ArrayList<>();

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        ormaBefore = TrifaToxService.orma;
        sqldbBefore = OrmaDatabase.sqldb;
        // sorm's database, its statements run on this one, each recorded.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        final Connection on = SqliteJdbcForTest.connection(db, () -> {
        });
        OrmaDatabase.sqldb = (Connection) Proxy.newProxyInstance(
                GroupLookupByKeyTest.class.getClassLoader(), new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("prepareStatement"))
                    {
                        prepared.add((String) args[0]);
                    }
                    return method.invoke(on, args);
                });
    }

    @After
    public void close()
    {
        OrmaDatabase.sqldb = sqldbBefore;
        TrifaToxService.orma = ormaBefore;
        if (db != null)
        {
            db.close();
        }
    }

    // ---- a file by its id ----

    /**
     * Each statement of a lookup of a file by its id reads a range of index_msg_id_hash_on_GroupMessage, 16 at most,
     * for an id of letters and digits, one that begins with digits, one with few letters and one with none, without
     * statistics and after ANALYZE; and it finds the file.
     */
    @Test
    public void a_file_is_looked_up_by_its_id_through_the_index_of_the_ids()
    {
        history();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            for (final String id : new String[]{ID, DIGITS_FIRST, NO_LETTER, FEW_LETTERS, LAST_OF_ITS_PREFIX})
            {
                prepared.clear();
                final GroupMessage found = HelperGroup.find_group_message_by_msg_id_hash(G, id);
                assertTrue(analyzed + " " + id, found != null && id.equals(found.msg_id_hash));
                assertFalse(prepared.isEmpty());
                assertTrue(analyzed + " " + id + ": " + prepared.size(), prepared.size() <= RANGES_AT_MOST);
                for (final String sql : prepared)
                {
                    final String plan = AppSchemaForTest.plan(db, sql);
                    assertTrue(analyzed + " " + id + ": " + sql + ": " + plan, plan.matches(
                            "SEARCH (TABLE )?GroupMessage USING INDEX " + FILE_ID_INDEX
                            + " \\(msg_id_hash>\\? AND msg_id_hash<\\?\\)"));
                }
            }
        }
    }

    /**
     * The row a lookup of a file by its id finds is the one the whole group gave (the lookup as it was: every row of
     * the group, in SQLite's order, the first whose id is the one asked, its letters in either case), on rows of every
     * kind (ids in upper, lower and mixed case, as a backup brings them, NULL, empty, not of hex digits, short, long,
     * the same id twice in a group in either case, rows of another group and of a group's id in upper case) for ids
     * of every kind (each id stored, in each case, a part of it, longer, absent, not of hex digits, empty and null), in
     * a group's id of either case, without statistics and after ANALYZE.
     */
    @Test
    public void a_file_found_by_its_id_is_the_row_the_whole_group_gave()
    {
        final List<String> stored = everyKindOfFileRow();
        final List<String> asked = new ArrayList<>(Arrays.asList(null, "", "not hex", "0x" + ID.substring(2), "A1-B2",
                                                                "\uff21\uff11B2C3D4", ID + "0", ID.substring(0, 63),
                                                                "B" + ID.substring(1), "7" + ID.substring(1)));
        for (final String id : stored)
        {
            if (id != null)
            {
                asked.add(id);
                asked.add(id.toUpperCase(Locale.ROOT));
                asked.add(id.toLowerCase(Locale.ROOT));
                asked.add(mixed(id));
            }
        }
        int found = 0;
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            for (final String group : new String[]{G, G.toUpperCase(Locale.ROOT), H, "0f".repeat(32)})
            {
                for (final String id : asked)
                {
                    final long was = wholeGroup(group, id);
                    final GroupMessage now = HelperGroup.find_group_message_by_msg_id_hash(group, id);
                    assertEquals(analyzed + " " + group + " " + id, was, now == null ? -1L : now.id);
                    if (was >= 0)
                    {
                        found++;
                    }
                }
            }
        }
        // Not a test of nothing: the ids stored in either case are found, in both groups.
        assertTrue(String.valueOf(found), found > 100);
    }

    /**
     * What lets a lookup of an id read only the rows that begin with a case of its first letters: no character but a
     * hex digit is one, ignoring case, as String.equalsIgnoreCase compares them, the halves of a surrogate pair
     * included.
     */
    @Test
    public void no_character_but_a_hex_digit_equals_a_hex_digit_ignoring_case()
    {
        final String hex = "0123456789abcdefABCDEF";
        for (int c = 0; c <= 0xFFFF; c++)
        {
            if (hex.indexOf(c) >= 0)
            {
                continue;
            }
            final String one = String.valueOf((char) c);
            for (int i = 0; i < hex.length(); i++)
            {
                assertFalse(Integer.toHexString(c) + " " + hex.charAt(i),
                            one.equalsIgnoreCase(String.valueOf(hex.charAt(i))));
            }
        }
    }

    // ---- the files of a member ----

    /**
     * The read of a member's files at a sighting of the member reads the rows of the member's key, through
     * index_tox_group_peer_pubkey_on_GroupMessage, without statistics and after ANALYZE.
     */
    @Test
    public void a_members_files_are_read_through_the_index_of_their_key()
    {
        history();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            prepared.clear();
            HelperGroup.retry_pending_incoming_group_files_for_peer(G, member(0, 3));
            final List<String> reads = readsOfGroupMessage();
            assertEquals(String.valueOf(prepared), 1, reads.size());
            final String plan = AppSchemaForTest.plan(db, reads.get(0));
            assertTrue(analyzed + ": " + reads.get(0) + ": " + plan, plan.matches(
                    "SEARCH (TABLE )?GroupMessage USING INDEX " + MEMBER_INDEX + " \\(tox_group_peer_pubkey=\\?\\)"));
        }
    }

    /**
     * The terms beside a member's key with "+" (GroupMessage.group_identifierWithKeyEq, TRIFA_MESSAGE_TYPEWithKeyEq,
     * directionWithKeyEq) give the rows of the plain terms, on stored values of every kind (either case, the empty
     * text, a number in a text column, a text and a real in an integer column) for the values the app binds (a text
     * for a text column, an int for an integer column).
     */
    @Test
    public void the_terms_beside_a_members_key_give_the_rows_of_the_plain_terms()
    {
        final String key = member(0, 3);
        final Object[] groups = {G, G.toUpperCase(Locale.ROOT), "", 7};
        final Object[] numbers = {0, 1, 2, -1, "1", "x", 1.5};
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        for (final Object group : groups)
        {
            for (final Object type : numbers)
            {
                for (final Object direction : numbers)
                {
                    for (final String stored : new String[]{key, key.toLowerCase(Locale.ROOT)})
                    {
                        final ContentValues row = new ContentValues(required);
                        put(row, "group_identifier", group);
                        put(row, "TRIFA_MESSAGE_TYPE", type);
                        put(row, "direction", direction);
                        row.put("tox_group_peer_pubkey", stored);
                        db.insertOrThrow("GroupMessage", null, row);
                    }
                }
            }
        }
        int found = 0;
        for (final String group : new String[]{G, G.toUpperCase(Locale.ROOT), "", "7"})
        {
            for (final String asked : new String[]{key, key.toLowerCase(Locale.ROOT)})
            {
                for (final int type : new int[]{0, 1, 2, -1})
                {
                    for (final int direction : new int[]{0, 1, 2, -1})
                    {
                        final List<Long> plain = ids(TrifaToxService.orma.selectFromGroupMessage().
                                group_identifierEq(group).tox_group_peer_pubkeyEq(asked).TRIFA_MESSAGE_TYPEEq(type).
                                directionEq(direction).toList());
                        final List<Long> plus = ids(TrifaToxService.orma.selectFromGroupMessage().
                                group_identifierWithKeyEq(group).tox_group_peer_pubkeyEq(asked).
                                TRIFA_MESSAGE_TYPEWithKeyEq(type).directionWithKeyEq(direction).toList());
                        assertEquals(group + " " + asked + " " + type + " " + direction, plain, plus);
                        found += plain.size();
                    }
                }
            }
        }
        // Not a test of nothing: rows of each group are found.
        assertTrue(String.valueOf(found), found >= 4 * 2 * 4 * 2);
    }

    /**
     * The group with "+" beside the private messages (GroupMessage.group_identifierWithPrivateEq) gives the rows of the
     * plain term, on stored groups and texts of every kind (either case, the empty text, a number in a text column)
     * for the values the app binds.
     */
    @Test
    public void the_group_beside_the_private_messages_gives_the_rows_of_the_plain_term()
    {
        final Object[] groups = {G, G.toUpperCase(Locale.ROOT), "", 7};
        final Object[] privates = {0, 1, 2, "1", 1.5};
        final Object[] texts = {"Only between us", "only between us", "", 7};
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        for (final Object group : groups)
        {
            for (final Object secret : privates)
            {
                for (final Object text : texts)
                {
                    final ContentValues row = new ContentValues(required);
                    put(row, "group_identifier", group);
                    put(row, "private_message", secret);
                    put(row, "text", text);
                    row.put("tox_group_peer_pubkey", member(0, 2));
                    db.insertOrThrow("GroupMessage", null, row);
                }
            }
        }
        int found = 0;
        for (final String group : new String[]{G, G.toUpperCase(Locale.ROOT), "", "7"})
        {
            for (final String text : new String[]{"Only between us", "only between us", "", "7"})
            {
                for (final int secret : new int[]{0, 1, 2})
                {
                    final List<Long> plain = ids(TrifaToxService.orma.selectFromGroupMessage().
                            group_identifierEq(group).private_messageEq(secret).textEq(text).toList());
                    final List<Long> plus = ids(TrifaToxService.orma.selectFromGroupMessage().
                            group_identifierWithPrivateEq(group).private_messageEq(secret).textEq(text).toList());
                    assertEquals(group + " " + text + " " + secret, plain, plus);
                    found += plain.size();
                }
            }
        }
        // Not a test of nothing: rows of each group are found.
        assertTrue(String.valueOf(found), found >= 4 * 4 * 3);
    }

    // ---- a private message served as history ----

    /**
     * The read of a group's private messages of these words, at each row of the history, reads the private messages,
     * through index_private_message_on_GroupMessage, without statistics and after ANALYZE; it finds the one a member
     * served back.
     */
    @Test
    public void a_private_message_served_back_as_history_is_looked_up_through_the_index_of_private_messages()
    {
        history();
        for (final boolean analyzed : new boolean[]{false, true})
        {
            if (analyzed)
            {
                db.execSQL("ANALYZE");
            }
            prepared.clear();
            assertTrue(HelperGroup.has_private_group_message_by_author_and_text(G, member(0, 2), privateWords(0, 0)));
            assertFalse(HelperGroup.has_private_group_message_by_author_and_text(G, member(0, 2), "Not said"));
            final List<String> reads = readsOfGroupMessage();
            assertEquals(String.valueOf(prepared), 2, reads.size());
            for (final String sql : reads)
            {
                final String plan = AppSchemaForTest.plan(db, sql);
                assertTrue(analyzed + ": " + sql + ": " + plan, plan.matches(
                        "SEARCH (TABLE )?GroupMessage USING INDEX " + PRIVATE_INDEX + " \\(private_message=\\?\\)"));
            }
        }
    }

    // ---- the rows ----

    /**
     * {@link #GROUPS} groups as the app keeps them: each with {@link #ROWS_OF_A_GROUP} rows of {@link
     * #MEMBERS_OF_A_GROUP} members and ours, one in five ours, one in seven a file with its id (every case of the ids
     * of the lookup above among them, in group 0), one in fifty a private message.
     */
    private void history()
    {
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        final String[] ids = {ID, DIGITS_FIRST, NO_LETTER, FEW_LETTERS, LAST_OF_ITS_PREFIX};
        db.beginTransaction();
        try
        {
            long time = 1_000_000L;
            for (int g = 0; g < GROUPS; g++)
            {
                int files = 0;
                for (int i = 0; i < ROWS_OF_A_GROUP; i++)
                {
                    final ContentValues row = new ContentValues(required);
                    row.put("group_identifier", group(g));
                    final boolean ours = i % 5 == 4;
                    row.put("direction", ours ? 1 : 0);
                    row.put("tox_group_peer_pubkey", ours ? "5E1F".repeat(16) : member(g, i % MEMBERS_OF_A_GROUP));
                    row.put("sent_timestamp", time);
                    row.put("rcvd_timestamp", time++);
                    if (i % 7 == 3)
                    {
                        row.put("TRIFA_MESSAGE_TYPE", FILE);
                        row.put("msg_id_hash", (g == 0 && files < ids.length) ? ids[files]
                                                                              : fileId(g * ROWS_OF_A_GROUP + i));
                        row.put("text", "photo-" + i + ".jpg");
                        row.put("file_name", "photo-" + i + ".jpg");
                        row.put("filesize", 250_000L);
                        files++;
                    }
                    else
                    {
                        row.put("TRIFA_MESSAGE_TYPE", TEXT);
                        row.putNull("msg_id_hash");
                        final boolean secret = i % 50 == 11;
                        row.put("private_message", secret ? 1 : 0);
                        row.put("text", secret ? privateWords(g, i) : "Text " + i + " of group " + g);
                    }
                    db.insertOrThrow("GroupMessage", null, row);
                }
            }
            // The private message of member 2 of group 0 that a member serves back: its first one, row 11.
            final ContentValues twin = new ContentValues(required);
            twin.put("group_identifier", group(0));
            twin.put("direction", 0);
            twin.put("tox_group_peer_pubkey", member(0, 2));
            twin.put("TRIFA_MESSAGE_TYPE", TEXT);
            twin.put("private_message", 1);
            twin.put("text", privateWords(0, 0));
            twin.put("sent_timestamp", time);
            twin.put("rcvd_timestamp", time);
            db.insertOrThrow("GroupMessage", null, twin);
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
    }

    /**
     * Files of every kind in two groups and a group's id stored in upper case: each stored id once per group in the
     * case listed, with the same id twice in group G in either order of case; the ids stored, NULL included.
     */
    private List<String> everyKindOfFileRow()
    {
        final List<String> ids = Arrays.asList(ID, ID.toLowerCase(Locale.ROOT), mixed(DIGITS_FIRST), NO_LETTER,
                                               FEW_LETTERS.toLowerCase(Locale.ROOT), LAST_OF_ITS_PREFIX, null, "",
                                               "not a file id", "A1B2", "a1b2c3d4e5", ID + "00", "\u00e9" + ID,
                                               ID.substring(0, 10) + "\u00e9" + ID.substring(11),
                                               "AB12" + "\ud83d\ude00" + "CD", fileId(7), fileId(8).toLowerCase(Locale.ROOT));
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        long time = 5_000_000L;
        for (final String group : new String[]{G, H, G.toUpperCase(Locale.ROOT)})
        {
            for (final String id : ids)
            {
                fileRow(required, group, id, time++);
            }
        }
        // The same id twice in a group, in either case and either order: the lower one first, then the upper first.
        fileRow(required, G, fileId(20).toLowerCase(Locale.ROOT), time++);
        fileRow(required, G, fileId(20), time++);
        fileRow(required, G, fileId(21), time++);
        fileRow(required, G, fileId(21).toLowerCase(Locale.ROOT), time++);
        fileRow(required, G, mixed(fileId(22)), time++);
        fileRow(required, G, fileId(22), time++);
        final List<String> all = new ArrayList<>(ids);
        all.addAll(Arrays.asList(fileId(20), fileId(21), fileId(22)));
        // And texts of the group, which keep no id.
        for (int i = 0; i < 40; i++)
        {
            final ContentValues row = new ContentValues(required);
            row.put("group_identifier", G);
            row.put("TRIFA_MESSAGE_TYPE", TEXT);
            row.put("direction", i % 2);
            row.put("tox_group_peer_pubkey", member(0, i % MEMBERS_OF_A_GROUP));
            row.put("text", "Text " + i);
            row.put("sent_timestamp", time);
            row.put("rcvd_timestamp", time++);
            db.insertOrThrow("GroupMessage", null, row);
        }
        return all;
    }

    private void fileRow(final ContentValues required, final String group, final String id, final long time)
    {
        final ContentValues row = new ContentValues(required);
        row.put("group_identifier", group);
        row.put("TRIFA_MESSAGE_TYPE", FILE);
        row.put("direction", 0);
        row.put("tox_group_peer_pubkey", member(0, 1));
        if (id == null)
        {
            row.putNull("msg_id_hash");
        }
        else
        {
            row.put("msg_id_hash", id);
        }
        row.put("text", "file.bin");
        row.put("file_name", "file.bin");
        row.put("filesize", 1_000L);
        row.put("sent_timestamp", time);
        row.put("rcvd_timestamp", time);
        db.insertOrThrow("GroupMessage", null, row);
    }

    /**
     * The lookup as it was (find_group_message_by_msg_id_hash before PWR-03): every row of the group, through sorm, in
     * SQLite's order; the first whose id is the one asked, ignoring case. Its id, or -1.
     */
    private static long wholeGroup(final String group, final String id)
    {
        if (group == null || id == null || id.isEmpty())
        {
            return -1L;
        }
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().
                group_identifierEq(group.toLowerCase(Locale.ROOT)).
                toList();
        for (final GroupMessage row : rows)
        {
            if (row.msg_id_hash != null && id.equalsIgnoreCase(row.msg_id_hash))
            {
                return row.id;
            }
        }
        return -1L;
    }

    /** The ids of {@code rows}, in their order. */
    private static List<Long> ids(final List<GroupMessage> rows)
    {
        final List<Long> ids = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            ids.add(row.id);
        }
        java.util.Collections.sort(ids);
        return ids;
    }

    /** {@code value} into {@code column} as its own type: a text, an integer or a real. */
    private static void put(final ContentValues row, final String column, final Object value)
    {
        if (value instanceof Integer)
        {
            row.put(column, (Integer) value);
        }
        else if (value instanceof Double)
        {
            row.put(column, (Double) value);
        }
        else
        {
            row.put(column, (String) value);
        }
    }

    /** The statements of sorm that read GroupMessage, of those prepared. */
    private List<String> readsOfGroupMessage()
    {
        final List<String> reads = new ArrayList<>();
        for (final String sql : prepared)
        {
            if (sql.startsWith("SELECT") && sql.contains("FROM \"GroupMessage\""))
            {
                reads.add(sql);
            }
        }
        return reads;
    }

    private static String group(final int g)
    {
        return g == 0 ? G : String.format(Locale.ROOT, "%064x", 0x6100L + g);
    }

    /** A member's key in a group, upper case, as toxcore gives it. */
    private static String member(final int g, final int m)
    {
        return String.format(Locale.ROOT, "%064X", 0xA000L + g * 100L + m);
    }

    private static String fileId(final int n)
    {
        return String.format(Locale.ROOT, "%064X", 0xFACE0000L + n * 7919L);
    }

    private static String privateWords(final int g, final int i)
    {
        return "Only between us, " + g + "." + i;
    }

    /** The letters of an id in either case, one after the other. */
    private static String mixed(final String id)
    {
        final StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (final char c : id.toCharArray())
        {
            if (Character.isLetter(c))
            {
                out.append(upper ? Character.toUpperCase(c) : Character.toLowerCase(c));
                upper = !upper;
            }
            else
            {
                out.append(c);
            }
        }
        return out.toString();
    }
}
