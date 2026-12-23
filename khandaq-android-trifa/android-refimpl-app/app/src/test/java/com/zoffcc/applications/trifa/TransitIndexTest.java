package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" behind the database's lock): our messages in transit
 * are read by index_transit_on_Message (MainActivity, schema 10256), on a database made by every step of the app's
 * schema. The queries give the rows they gave before, on rows of every kind (NULLs, theirs and ours, files in every
 * state); they take the new index; and not one other query of Message in the app changes its plan with it.
 *
 * <p>The SQLite of Android (NATIVE), as OpenCutShortTest and NewestIndexTest, on any computer: Robolectric's LEGACY
 * one, its default on Windows, makes no index on an expression, and the first column of this one is direction + 0.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
public class TransitIndexTest
{
    private static final String INDEX = "index_transit_on_Message";
    private static final String KEY_A = "A1".repeat(32);
    private static final String KEY_B = "B2".repeat(32);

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

    // ---- the rows ----

    /** Rows of every kind the three columns of the index and the files' terms take, NULL where the schema lets it. */
    private void everyKindOfRow()
    {
        final Object[] keys = {KEY_A, KEY_B};
        final Object[] directions = values("direction", 0, 1);
        final Object[] types = values("TRIFA_MESSAGE_TYPE", TRIFA_MSG_TYPE_TEXT.value, TRIFA_MSG_FILE.value, 2);
        final Object[] reads = values("read", 0, 1);
        final Object[] states = values("state", TOX_FILE_CONTROL_RESUME.value, TOX_FILE_CONTROL_PAUSE.value,
                                       TOX_FILE_CONTROL_CANCEL.value);
        final Object[] accepted = values("ft_accepted", 0, 1);
        final Object[] queued = values("ft_outgoing_queued", 0, 1);
        final ContentValues required = AppSchemaForTest.required(db, "Message");
        db.beginTransaction();
        try
        {
            long sent = 1_000L;
            for (final Object key : keys)
                for (final Object direction : directions)
                    for (final Object type : types)
                        for (final Object read : reads)
                            for (final Object state : states)
                                for (final Object accept : accepted)
                                    for (final Object queue : queued)
                                    {
                                        final ContentValues row = new ContentValues(required);
                                        row.put("tox_friendpubkey", (String) key);
                                        put(row, "direction", direction);
                                        put(row, "TRIFA_MESSAGE_TYPE", type);
                                        put(row, "read", read);
                                        put(row, "state", state);
                                        put(row, "ft_accepted", accept);
                                        put(row, "ft_outgoing_queued", queue);
                                        row.put("sent_timestamp", sent++);
                                        assertTrue(db.insert("Message", null, row) > 0);
                                    }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        // 2 * 2 * 3 * 2 * 3 * 2 * 2 rows at least, more where a column may hold NULL.
        assertTrue(AppSchemaForTest.number(db, "SELECT count(*) FROM Message") >= 288);
    }

    /** The values, and NULL too when the column may hold it. */
    private Object[] values(final String column, final Object... values)
    {
        final List<Object> all = new ArrayList<>();
        Collections.addAll(all, values);
        try (Cursor c = db.rawQuery("PRAGMA table_info(Message)", null))
        {
            while (c.moveToNext())
            {
                if (column.equals(c.getString(c.getColumnIndexOrThrow("name")))
                    && c.getInt(c.getColumnIndexOrThrow("notnull")) == 0)
                {
                    all.add(null);
                }
            }
        }
        return all.toArray();
    }

    private static void put(final ContentValues row, final String column, final Object value)
    {
        if (value == null)
        {
            row.putNull(column);
        }
        else
        {
            row.put(column, (Integer) value);
        }
    }

    // ---- sorm's query, run as the app's driver runs it ----

    /** The SQL sorm built for {@code query}, as Message.toList or count writes it. */
    private static String sql(final Message query, final boolean count)
    {
        final String start = count ? "SELECT count(*) as count FROM Message" : (String) field(query, "sql_start");
        return start + " " + field(query, "sql_where") + " " + field(query, "sql_orderby") + " " + field(query,
                                                                                                         "sql_limit");
    }

    /** The ids the query gives, its values bound by type as OrmaDatabase.set_bindvars_where binds them. */
    private TreeSet<Long> ids(final Message query)
    {
        final String sql = sql(query, false).replaceFirst("SELECT \\* FROM \"Message\"", "SELECT id FROM \"Message\"");
        final List<?> vars = (List<?>) field(query, "bind_where_vars");
        final TreeSet<Long> ids = new TreeSet<>();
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

    private static Message select()
    {
        return TrifaToxService.orma.selectFromMessage();
    }

    private static Message of(final String key)
    {
        return key == null ? select() : select().tox_friendpubkeyEq(key);
    }

    // ---- the tests ----

    @Test
    public void the_queries_in_transit_give_the_rows_they_gave()
    {
        everyKindOfRow();
        for (final String key : new String[]{null, KEY_A, KEY_B})
        {
            // As AirRepository read them before (master cc9a5fe1c).
            final TreeSet<Long> texts = ids(of(key).directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                                    .readEq(false));
            final TreeSet<Long> notTaken = ids(of(key).directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value)
                                                       .stateEq(TOX_FILE_CONTROL_PAUSE.value).ft_acceptedEq(false));
            final TreeSet<Long> queued = ids(of(key).directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value)
                                                     .ft_outgoing_queuedEq(true)
                                                     .stateNotEq(TOX_FILE_CONTROL_CANCEL.value));
            assertFalse(texts.isEmpty());
            assertFalse(notTaken.isEmpty());
            assertFalse(queued.isEmpty());
            assertEquals(String.valueOf(key), texts, ids(AirRepository.transitTexts(key)));
            assertEquals(String.valueOf(key), notTaken, ids(AirRepository.transitFilesNotTaken(key)));
            assertEquals(String.valueOf(key), queued, ids(AirRepository.transitFilesQueued(key)));
            // The delivery watchdog's: those that went (a message id), a while ago, not given up yet.
            assertEquals(String.valueOf(key),
                         ids(of(key).directionEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value).readEq(false)
                                    .message_idGt(-1L).sent_timestampLt(100_000L).resend_countLt(2)),
                         ids(of(key).directionInTransitEq(1).TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                    .readEq(false).message_idGt(-1L).sent_timestampLt(100_000L).resend_countLt(2)));
            // And so without the index: a profile whose step has not run reads the same.
            db.execSQL("DROP INDEX " + INDEX);
            assertEquals(texts, ids(AirRepository.transitTexts(key)));
            assertEquals(notTaken, ids(AirRepository.transitFilesNotTaken(key)));
            db.execSQL(createIndexStep());
        }
    }

    @Test
    public void the_queries_in_transit_take_the_transit_index()
    {
        for (final String key : new String[]{null, KEY_A})
        {
            final String texts = AppSchemaForTest.plan(db, sql(AirRepository.transitTexts(key)
                                                                   .orderBySent_timestampDesc().limit(5000), false));
            final String notTaken = AppSchemaForTest.plan(db, sql(AirRepository.transitFilesNotTaken(key)
                                                                      .orderBySent_timestampDesc().limit(5000),
                                                                  false));
            assertTrue(texts, texts.contains("USING INDEX " + INDEX));
            // the texts': direction, type and read, and the person's key too when it is one person's
            assertTrue(texts, texts.contains(key == null ? "TRIFA_MESSAGE_TYPE=? AND read=?)"
                                                         : "AND read=? AND tox_friendpubkey=?)"));
            assertTrue(notTaken, notTaken.contains("USING INDEX " + INDEX));
        }
    }

    /** The step 10256 as MainActivity has it, its one statement (10257 adds GroupPhotoBook's table). */
    private static String createIndexStep()
    {
        assertTrue(AppSchemaForTest.version() >= 10256);
        final List<String> step = AppSchemaForTest.steps().get(10256);
        assertEquals(1, step.size());
        assertTrue(step.get(0), step.get(0).contains(INDEX));
        return step.get(0);
    }

    /**
     * Every query of Message the app's sources build (orma.selectFromMessage() and its terms, as sorm writes them)
     * takes the plan it took without the index, but those that write "direction + 0", its first column: our texts
     * without a receipt, of the outbox's check, the delivery watchdog and the wakes, which take it. Only a query that
     * writes it can.
     */
    @Test
    public void no_other_query_of_message_changes_its_plan()
    {
        final Map<String, String> queries = queriesOfMessage();
        assertTrue(queries.size() + " queries", queries.size() >= 60);
        final Map<String, String> with = new LinkedHashMap<>();
        for (final String sql : queries.keySet())
        {
            with.put(sql, AppSchemaForTest.plan(db, sql));
        }
        db.execSQL("DROP INDEX " + INDEX);
        int unchanged = 0;
        final TreeSet<String> inTransit = new TreeSet<>();
        for (final Map.Entry<String, String> query : queries.entrySet())
        {
            if (query.getKey().contains("direction + 0"))
            {
                // KHANDAQ (fix/android-refused-resend): one person's (the watchdog's pass for a return) takes the key.
                final String plan = with.get(query.getKey());
                assertTrue(query.getValue() + ": " + plan,
                           plan.contains("USING INDEX " + INDEX + " (<expr>=? AND TRIFA_MESSAGE_TYPE=? AND read=?)")
                           || plan.contains("USING INDEX " + INDEX + " (<expr>=? AND TRIFA_MESSAGE_TYPE=? AND read=?"
                                            + " AND tox_friendpubkey=?)"));
                for (final String at : query.getValue().split(", "))
                {
                    inTransit.add(at.replaceFirst(":\\d+$", ""));
                }
                continue;
            }
            assertEquals(query.getValue() + ": " + query.getKey(), AppSchemaForTest.plan(db, query.getKey()),
                         with.get(query.getKey()));
            assertFalse(query.getValue(), with.get(query.getKey()).contains(INDEX));
            unchanged++;
        }
        assertEquals(new TreeSet<>(List.of("MessageDeliveryWatchdog.java", "TrifaToxService.java", "WakeService.java")),
                     inTransit);
        assertTrue(unchanged + " unchanged", unchanged >= 60);
    }

    private static final Pattern START = Pattern.compile("selectFromMessage\\(\\)");
    private static final Pattern CALL = Pattern.compile("\\s*\\.\\s*([A-Za-z_0-9]+)\\s*\\(");

    /** The SQL of every chain of sorm calls on Message in the app's sources, with where it is. */
    private static Map<String, String> queriesOfMessage()
    {
        final Map<String, String> queries = new LinkedHashMap<>();
        final File root = new File("src/main/java").isDirectory() ? new File("src/main/java")
                                                                    : new File("app/src/main/java");
        final List<File> files = new ArrayList<>();
        javaFiles(root, files);
        for (final File file : files)
        {
            final String text = BubbleTokens.read(file.getPath());
            final Matcher start = START.matcher(text);
            while (start.find())
            {
                final Message query = select();
                int at = start.end();
                boolean count = false;
                boolean terms = false;
                while (true)
                {
                    final Matcher call = CALL.matcher(text);
                    call.region(at, text.length());
                    if (!call.lookingAt())
                    {
                        break;
                    }
                    final String name = call.group(1);
                    final int end = argsEnd(text, call.end() - 1);
                    final int args = argCount(text.substring(call.end(), end - 1));
                    at = end;
                    if (name.equals("toList") || name.equals("get") || name.equals("count")
                        || name.equals("execute"))
                    {
                        count = name.equals("count");
                        break;
                    }
                    if (!apply(query, name, args))
                    {
                        break;
                    }
                    terms = true;
                }
                if (terms)
                {
                    final String sql = sql(query, count);
                    final int line = text.substring(0, start.start()).split("\n", -1).length;
                    queries.merge(sql, file.getName() + ":" + line, (one, other) -> one + ", " + other);
                }
            }
        }
        return queries;
    }

    /** Calls sorm's term {@code name} with {@code args} values of its types; false when Message has no such term. */
    private static boolean apply(final Message query, final String name, final int args)
    {
        for (final Method method : Message.class.getMethods())
        {
            if (!method.getName().equals(name) || method.getParameterCount() != args
                || method.getReturnType() != Message.class)
            {
                continue;
            }
            final Object[] values = new Object[args];
            final Class<?>[] types = method.getParameterTypes();
            for (int i = 0; i < args; i++)
            {
                values[i] = types[i] == int.class ? (Object) 1 : types[i] == long.class ? (Object) 1L
                        : types[i] == boolean.class ? (Object) false : types[i] == String.class ? "X" : null;
            }
            try
            {
                method.invoke(query, values);
                return true;
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError(name, e);
            }
        }
        return false;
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
        if (files == null)
        {
            return;
        }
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
