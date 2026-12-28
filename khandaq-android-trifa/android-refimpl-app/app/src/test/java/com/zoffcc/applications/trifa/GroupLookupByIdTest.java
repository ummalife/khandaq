package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 48): a lookup of a group's text by its id reads the rows of that id through
 * index_message_id_tox_on_GroupMessage, not the whole group, every row of its author or every row we sent through
 * another index: the terms beside the id are written with "+" (GroupMessage.group_identifierWithIdEq and the others),
 * which keeps their columns' indexes out of the plan. On a database made by every step of the app's schema
 * (AppSchemaForTest): every lookup by id of the app's sources takes the index of the id, but the one of the empty id;
 * a term with "+" gives the rows of the plain term on stored values of every kind; and every lookup with such terms
 * gives the rows that the same lookup with the plain terms gave, on rows of every kind (NULL, either case, the app's
 * own lines, ours and theirs) for values of every kind.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupLookupByIdTest
{
    private static final String INDEX = "index_message_id_tox_on_GroupMessage";
    /** A group's id and a message's id as the app stores them, in lower case; a member's key, in upper case. */
    private static final String G = "0a1b2c3d".repeat(8);
    private static final String H = "f0e1d2c3".repeat(8);
    private static final String K = "A1B2C3D4".repeat(8);
    private static final String M = "0a0b0c0d";
    private static final String SYSTEM = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final int UNATTRIBUTED = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;

    /** Each term with "+", and the plain term whose rows it gives. */
    private static final Map<String, String> PLAIN = new LinkedHashMap<>();

    static
    {
        PLAIN.put("group_identifierWithIdEq", "group_identifierEq");
        PLAIN.put("tox_group_peer_pubkeyWithIdEq", "tox_group_peer_pubkeyEq");
        PLAIN.put("directionWithIdEq", "directionEq");
        PLAIN.put("private_messageWithIdEq", "private_messageEq");
        PLAIN.put("TRIFA_SYNC_TYPEWithIdEq", "TRIFA_SYNC_TYPEEq");
    }

    /** The lookups by id with terms beside the id, by file. */
    private static final Map<String, Integer> LOOKUPS_WITH_ID = new TreeMap<>(Map.of(
            "AirRepository.java", 1, "AutoDeleteGroup.java", 1, "GroupLiveSignature.java", 1,
            "GroupMessageListFragment.java", 1, "GroupWrittenTime.java", 1, "HelperGroup.java", 16,
            "HelperMessageDelete.java", 1, "HelperMessageEdit.java", 1, "HelperMessageReaction.java", 1,
            "MessageDeliveryWatchdog.java", 1));

    static
    {
        // KHANDAQ (GRP-33): the rows of a text that a deletion of a group's moderation names.
        LOOKUPS_WITH_ID.put("GroupModerationRows.java", 1);
        // KHANDAQ (task 50): the rows of ours that wait for a group, read before a text of ours goes to it
        // (GroupWholeSend.restWaits); its plan takes the index of the id.
        LOOKUPS_WITH_ID.put("GroupWholeSend.java", 1);
        // KHANDAQ (task 50): the first text of an author under an id that a map of the history names
        // (GroupWholeRelayed); its plan takes the index of the id.
        LOOKUPS_WITH_ID.put("GroupWholeRelayed.java", 1);
        // KHANDAQ (GRP-28, rule 7): one more in HelperGroup.java, the rows of ours that wait for a group, read to
        // learn whether each is the caption of a file of ours that waits for its offer
        // (HelperGroup.group_waits_for_files); its plan takes the index of the id.
        LOOKUPS_WITH_ID.merge("HelperGroup.java", 1, Integer::sum);
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private OrmaDatabase before;

    @Before
    public void open()
    {
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        before = TrifaToxService.orma;
        // Only the query objects are wanted: sorm's database with no connection behind it builds them.
        TrifaToxService.orma = new OrmaDatabase("", "", false);
    }

    @After
    public void close()
    {
        TrifaToxService.orma = before;
        db.close();
    }

    // ---- the tests ----

    @Test
    public void the_lookups_by_id_with_terms_beside_the_id_take_the_index_of_the_id()
    {
        final Map<String, Integer> withId = new TreeMap<>();
        for (final Chain chain : chainsOfTheApp())
        {
            if (!chain.besideTheId())
            {
                continue;
            }
            final String sql = sql(chain.query(null, false));
            assertTrue(chain.where + ": " + sql, sql.contains(" and message_id_tox=?"));
            final String plan = AppSchemaForTest.plan(db, sql);
            assertTrue(chain.where + ": " + plan, plan.contains("USING INDEX " + INDEX + " (message_id_tox=?)"));
            withId.merge(chain.file, 1, Integer::sum);
        }
        assertEquals(LOOKUPS_WITH_ID, withId);
    }

    @Test
    public void every_lookup_by_id_takes_the_index_of_the_id_but_the_one_of_the_empty_id()
    {
        // The empty id is that of the app's own lines, of files and of the rows the history brought: a lookup of it
        // reads them all whatever index it takes, and it stays as it was (AirRepository.groupTransitCounts).
        final List<String> emptyId = new ArrayList<>();
        int lookups = 0;
        for (final Chain chain : chainsOfTheApp())
        {
            final int id = chain.names.indexOf("message_id_toxEq");
            if (id < 0)
            {
                continue;
            }
            if (chain.args.get(id).equals("\"\""))
            {
                emptyId.add(chain.file);
                continue;
            }
            final String plan = AppSchemaForTest.plan(db, sql(chain.query(null, false)));
            assertTrue(chain.where + ": " + plan, plan.contains("USING INDEX " + INDEX + " (message_id_tox=?)"));
            lookups++;
        }
        assertEquals(List.of("AirRepository.java"), emptyId);
        assertTrue(lookups + " lookups", lookups >= LOOKUPS_WITH_ID.values().stream().mapToInt(n -> n).sum());
    }

    @Test
    public void a_term_with_plus_gives_the_rows_of_the_plain_term_on_stored_values_of_every_kind()
    {
        // As the app stores them, and as it never does: either case, the empty text, a number in a text column, a
        // text and a real in an integer column, NULL where the column takes it.
        final Object[] texts = {G, G.toUpperCase(Locale.ROOT), "0A1b2C3d".repeat(8), "", "-1", 7, K};
        final Object[] integers = {0, 1, 2, 3, -1, "1", "x", 1.5};
        final Map<String, Object[]> stored = new LinkedHashMap<>();
        stored.put("group_identifier", texts);
        stored.put("tox_group_peer_pubkey", texts);
        stored.put("direction", integers);
        stored.put("private_message", with(integers, null));
        stored.put("TRIFA_SYNC_TYPE", with(integers, null));
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        for (final Map.Entry<String, Object[]> column : stored.entrySet())
        {
            for (final Object value : column.getValue())
            {
                final ContentValues row = new ContentValues(required);
                put(row, column.getKey(), value);
                assertTrue(db.insert("GroupMessage", null, row) > 0);
            }
        }
        // As the app binds them: a text for a text column, an int for an integer column.
        final Object[] boundTexts = {G, G.toUpperCase(Locale.ROOT), "", "-1", "7", K.toLowerCase(Locale.ROOT)};
        final Object[] boundIntegers = {0, 1, 2, 3, -1};
        for (final Map.Entry<String, String> term : PLAIN.entrySet())
        {
            int found = 0;
            final boolean text = term.getKey().startsWith("group_identifier")
                                 || term.getKey().startsWith("tox_group_peer_pubkey");
            for (final Object value : text ? boundTexts : boundIntegers)
            {
                final List<Long> plain = ids(where(term.getValue(), value));
                assertEquals(term.getKey() + " " + value, plain, ids(where(term.getKey(), value)));
                found += plain.size();
            }
            assertTrue(term.getKey(), found > 0);
        }
    }

    @Test
    public void the_lookups_by_id_with_terms_beside_the_id_give_the_rows_they_gave()
    {
        rowsOfEveryKind();
        // Lookups with the same terms in the same order take the same values: each is run once.
        final Set<String> seen = new HashSet<>();
        for (final Chain chain : chainsOfTheApp())
        {
            if (!chain.besideTheId() || !seen.add((String) field(chain.query(null, false), "sql_where")))
            {
                continue;
            }
            final List<Integer> terms = chain.terms();
            final int[] at = new int[terms.size()];
            int combinations = 0;
            int rows = 0;
            do
            {
                final Map<Integer, Object> values = new TreeMap<>();
                for (int i = 0; i < terms.size(); i++)
                {
                    values.put(terms.get(i), VALUES.get(chain.plain(terms.get(i)))[at[i]]);
                }
                final List<Long> plain = ids(chain.query(values, true));
                assertEquals(chain.where + " " + values, plain, ids(chain.query(values, false)));
                rows += plain.size();
                combinations++;
            }
            while (next(at, terms, chain));
            assertTrue(chain.where, combinations > 1);
            assertTrue(chain.where + ": no row found for any value", rows > 0);
        }
        assertTrue(seen + "", seen.size() >= 7);
    }

    // ---- the rows ----

    /** The values each term of a lookup takes, by the plain term: those of the rows, and others. */
    private static final Map<String, Object[]> VALUES = new LinkedHashMap<>();

    static
    {
        VALUES.put("group_identifierEq", new Object[]{G, G.toUpperCase(Locale.ROOT), H});
        VALUES.put("tox_group_peer_pubkeyEq", new Object[]{K, K.toLowerCase(Locale.ROOT), SYSTEM});
        VALUES.put("message_id_toxEq", new Object[]{M, M.toUpperCase(Locale.ROOT), PENDING, "",
                                                    AutoDeleteGroup.LINE_MARK});
        VALUES.put("directionEq", new Object[]{0, 1, 2});
        VALUES.put("private_messageEq", new Object[]{0, 1});
        VALUES.put("TRIFA_SYNC_TYPEEq", new Object[]{UNATTRIBUTED, 0});
        VALUES.put("textEq", new Object[]{"a", "A"});
        VALUES.put("sent_timestampGt", new Object[]{500L, 3000L});
    }

    /** Rows of every kind the terms of the lookups by id take, NULL where the schema lets a column hold it. */
    private void rowsOfEveryKind()
    {
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        final String[] groups = {G, G.toUpperCase(Locale.ROOT), H};
        final String[] keys = {K, K.toLowerCase(Locale.ROOT), SYSTEM};
        final String[] ids = {M, M.toUpperCase(Locale.ROOT), PENDING, "", null, AutoDeleteGroup.LINE_MARK};
        final Integer[] privates = {0, 1, null};
        final Integer[] syncs = {UNATTRIBUTED, 0, null};
        final String[] words = {"a", null};
        final Long[] times = {1000L, null};
        db.beginTransaction();
        try
        {
            for (final String group : groups)
                for (final String key : keys)
                    for (final String id : ids)
                        for (int direction = 0; direction <= 2; direction++)
                            for (final Integer privately : privates)
                                for (final Integer sync : syncs)
                                    for (final String text : words)
                                        for (final Long sent : times)
                                        {
                                            final ContentValues row = new ContentValues(required);
                                            row.put("group_identifier", group);
                                            row.put("tox_group_peer_pubkey", key);
                                            put(row, "message_id_tox", id);
                                            row.put("direction", direction);
                                            put(row, "private_message", privately);
                                            put(row, "TRIFA_SYNC_TYPE", sync);
                                            put(row, "text", text);
                                            put(row, "sent_timestamp", sent);
                                            assertTrue(db.insert("GroupMessage", null, row) > 0);
                                        }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        assertEquals(3L * 3 * 6 * 3 * 3 * 3 * 2 * 2, AppSchemaForTest.number(db, "SELECT count(*) FROM GroupMessage"));
    }

    private static Object[] with(final Object[] values, final Object more)
    {
        final Object[] all = java.util.Arrays.copyOf(values, values.length + 1);
        all[values.length] = more;
        return all;
    }

    private static void put(final ContentValues row, final String column, final Object value)
    {
        if (value == null)
        {
            row.putNull(column);
        }
        else if (value instanceof Integer)
        {
            row.put(column, (Integer) value);
        }
        else if (value instanceof Long)
        {
            row.put(column, (Long) value);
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

    // ---- sorm's query, run as the app's driver runs it ----

    /** A query of the group's messages with one term. */
    private static GroupMessage where(final String term, final Object value)
    {
        final GroupMessage query = TrifaToxService.orma.selectFromGroupMessage();
        try
        {
            final Method method = GroupMessage.class.getMethod(term, value instanceof String ? String.class
                                                                                             : int.class);
            return (GroupMessage) method.invoke(query, value);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(term, e);
        }
    }

    /** The SQL sorm built for {@code query}, as GroupMessage.toList and execute write it. */
    private static String sql(final GroupMessage query)
    {
        final String start = (String) field(query, "sql_start");
        if (start.startsWith("UPDATE"))
        {
            return start + " " + field(query, "sql_set") + " " + field(query, "sql_where");
        }
        return start + " " + field(query, "sql_where") + " " + field(query, "sql_orderby") + " "
               + field(query, "sql_limit");
    }

    /**
     * The ids of the rows the query's terms take, in their order: for an update, the rows it writes. Its values are
     * bound by type as OrmaDatabase.set_bindvars_where binds them.
     */
    private List<Long> ids(final GroupMessage query)
    {
        final String sql = "SELECT id FROM \"GroupMessage\" " + field(query, "sql_where") + " ORDER BY id";
        final List<?> vars = (List<?>) field(query, "bind_where_vars");
        final List<Long> ids = new ArrayList<>();
        try (Cursor c = db.rawQueryWithFactory((database, driver, table, program) -> {
            for (int i = 0; i < vars.size(); i++)
            {
                final Object value = field(vars.get(i), "value");
                final int at = 400 + i; // OrmaDatabase.BINDVAR_OFFSET_WHERE
                if (value instanceof Boolean)
                {
                    program.bindLong(at, (Boolean) value ? 1 : 0); // the driver's setBoolean
                }
                else if (value instanceof Number)
                {
                    program.bindLong(at, ((Number) value).longValue());
                }
                else
                {
                    program.bindString(at, (String) value);
                }
            }
            return new SQLiteCursor(driver, table, program);
        }, sql, null, null))
        {
            while (c.moveToNext())
            {
                ids.add(c.getLong(0));
            }
        }
        return ids;
    }

    private static Object field(final Object of, final String name)
    {
        for (Class<?> type = of.getClass(); type != null; type = type.getSuperclass())
        {
            try
            {
                final Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(of);
            }
            catch (NoSuchFieldException e)
            {
                // the superclass's
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("no field " + name);
    }

    // ---- the lookups of the app's sources ----

    private static final Pattern START = Pattern.compile("\\b(selectFromGroupMessage|updateGroupMessage)\\(\\)");
    private static final Pattern CALL = Pattern.compile("\\s*\\.\\s*([A-Za-z_0-9]+)\\s*\\(");
    private static final Set<String> RUN = Set.of("toList", "get", "count", "execute");

    /** A chain of sorm's calls on the group's messages in the app's sources, as written there. */
    private static final class Chain
    {
        final String file;
        final String where;
        final boolean update;
        final List<String> names = new ArrayList<>();
        final List<Integer> counts = new ArrayList<>();
        final List<String> args = new ArrayList<>();

        Chain(final String file, final int line, final boolean update)
        {
            this.file = file;
            this.where = file + ":" + line;
            this.update = update;
        }

        boolean besideTheId()
        {
            for (final String name : names)
            {
                if (PLAIN.containsKey(name))
                {
                    return true;
                }
            }
            return false;
        }

        String plain(final int call)
        {
            final String name = names.get(call);
            return PLAIN.getOrDefault(name, name);
        }

        /** The calls that are terms of the query's rows, each with the values it takes. */
        List<Integer> terms()
        {
            final List<Integer> terms = new ArrayList<>();
            for (int i = 0; i < names.size(); i++)
            {
                final String name = plain(i);
                if (VALUES.containsKey(name))
                {
                    terms.add(i);
                }
                else if (!name.startsWith("orderBy") && !name.equals("limit") && !isColumn(name))
                {
                    fail(where + ": the test has no values for the term " + name);
                }
            }
            return terms;
        }

        /** The query, the terms with these values (dummies when null), plain or as the app writes it. */
        GroupMessage query(final Map<Integer, Object> values, final boolean plain)
        {
            GroupMessage query = update ? TrifaToxService.orma.updateGroupMessage()
                                        : TrifaToxService.orma.selectFromGroupMessage();
            for (int i = 0; i < names.size(); i++)
            {
                final String name = plain ? plain(i) : names.get(i);
                final Method method = method(name, counts.get(i));
                final Object[] args = new Object[counts.get(i)];
                final Class<?>[] types = method.getParameterTypes();
                for (int a = 0; a < args.length; a++)
                {
                    args[a] = (values != null && values.containsKey(i)) ? values.get(i) : dummy(types[a]);
                }
                if ((values != null) && values.containsKey(i) && (types[0] == long.class)
                    && (args[0] instanceof Integer))
                {
                    args[0] = ((Integer) args[0]).longValue();
                }
                try
                {
                    query = (GroupMessage) method.invoke(query, args);
                }
                catch (ReflectiveOperationException e)
                {
                    throw new AssertionError(where + " " + name, e);
                }
            }
            return query;
        }
    }

    /** Moves to the next combination of the terms' values; false after the last. */
    private static boolean next(final int[] at, final List<Integer> terms, final Chain chain)
    {
        for (int i = at.length - 1; i >= 0; i--)
        {
            at[i]++;
            if (at[i] < VALUES.get(chain.plain(terms.get(i))).length)
            {
                return true;
            }
            at[i] = 0;
        }
        return false;
    }

    private static boolean isColumn(final String name)
    {
        try
        {
            GroupMessage.class.getDeclaredField(name);
            return true;
        }
        catch (NoSuchFieldException e)
        {
            return false;
        }
    }

    private static Object dummy(final Class<?> type)
    {
        return type == int.class ? (Object) 1 : type == long.class ? (Object) 1L : type == boolean.class
                ? (Object) false : type == String.class ? "X" : null;
    }

    private static Method method(final String name, final int args)
    {
        for (final Method method : GroupMessage.class.getMethods())
        {
            if (method.getName().equals(name) && method.getParameterCount() == args
                && method.getReturnType() == GroupMessage.class)
            {
                return method;
            }
        }
        throw new AssertionError("GroupMessage has no " + name + " of " + args);
    }

    /** Every chain of sorm's calls that selects or updates the group's messages, in the app's sources. */
    private static List<Chain> chainsOfTheApp()
    {
        final List<Chain> chains = new ArrayList<>();
        final File root = new File("src/main/java").isDirectory() ? new File("src/main/java")
                                                                    : new File("app/src/main/java");
        final List<File> files = new ArrayList<>();
        javaFiles(root, files);
        assertFalse(files.isEmpty());
        for (final File file : files)
        {
            final String text = withoutComments(BubbleTokens.read(file.getPath()));
            final Matcher start = START.matcher(text);
            while (start.find())
            {
                final Chain chain = new Chain(file.getName(), lineOf(text, start.start()),
                                              start.group(1).startsWith("update"));
                int at = start.end();
                while (true)
                {
                    final Matcher call = CALL.matcher(text);
                    call.region(at, text.length());
                    if (!call.lookingAt())
                    {
                        break;
                    }
                    final int end = argsEnd(text, call.end() - 1);
                    if (RUN.contains(call.group(1)))
                    {
                        break;
                    }
                    chain.names.add(call.group(1));
                    chain.counts.add(argCount(text.substring(call.end(), end - 1)));
                    chain.args.add(text.substring(call.end(), end - 1).trim());
                    at = end;
                }
                if (!chain.names.isEmpty())
                {
                    chains.add(chain);
                }
            }
        }
        return chains;
    }

    /**
     * The text with its comments blanked and its line breaks kept, so that a place in it is the same place in the
     * file. Quotes are followed, so "//" inside a string stays; not a Java lexer.
     */
    private static String withoutComments(final String text)
    {
        final StringBuilder out = new StringBuilder(text);
        int i = 0;
        while (i < text.length())
        {
            final char c = text.charAt(i);
            if (c == '"' || c == '\'')
            {
                for (i++; i < text.length() && text.charAt(i) != c; i++)
                {
                    if (text.charAt(i) == '\\')
                    {
                        i++;
                    }
                }
                i++;
            }
            else if (text.startsWith("//", i) || text.startsWith("/*", i))
            {
                final int end = text.startsWith("//", i) ? text.indexOf('\n', i) : text.indexOf("*/", i + 2);
                final int stop = end < 0 ? text.length() : text.startsWith("//", i) ? end : end + 2;
                for (; i < stop; i++)
                {
                    if (out.charAt(i) != '\n')
                    {
                        out.setCharAt(i, ' ');
                    }
                }
            }
            else
            {
                i++;
            }
        }
        return out.toString();
    }

    private static int lineOf(final String text, final int at)
    {
        int line = 1;
        for (int i = text.indexOf('\n'); i >= 0 && i < at; i = text.indexOf('\n', i + 1))
        {
            line++;
        }
        return line;
    }

    private static int argsEnd(final String text, final int open)
    {
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '"' || c == '\'')
            {
                for (i++; text.charAt(i) != c; i++)
                {
                    if (text.charAt(i) == '\\')
                    {
                        i++;
                    }
                }
            }
            else if (c == '(')
            {
                depth++;
            }
            else if (c == ')' && --depth == 0)
            {
                return i + 1;
            }
        }
        return text.length();
    }

    private static int argCount(final String args)
    {
        if (args.trim().isEmpty())
        {
            return 0;
        }
        int depth = 0;
        int count = 1;
        for (int i = 0; i < args.length(); i++)
        {
            final char c = args.charAt(i);
            if (c == '"' || c == '\'')
            {
                for (i++; args.charAt(i) != c; i++)
                {
                    if (args.charAt(i) == '\\')
                    {
                        i++;
                    }
                }
            }
            else if (c == '(' || c == '[' || c == '{')
            {
                depth++;
            }
            else if (c == ')' || c == ']' || c == '}')
            {
                depth--;
            }
            else if (c == ',' && depth == 0)
            {
                count++;
            }
        }
        return count;
    }

    private static void javaFiles(final File dir, final List<File> into)
    {
        final File[] files = dir.listFiles();
        assertNotNull(dir.getPath(), files);
        for (final File file : files)
        {
            if (file.isDirectory())
            {
                javaFiles(file, into);
            }
            else if (file.getName().endsWith(".java"))
            {
                into.add(file);
            }
        }
    }
}
