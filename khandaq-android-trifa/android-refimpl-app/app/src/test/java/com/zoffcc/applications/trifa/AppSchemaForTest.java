package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026): the tables and indexes of a new profile, made by every step of
 * MainActivity.upgrade_db_schema_do in the order OrmaDatabase.init runs them (version by version, a step's statements
 * in the order of the source), for tests that need the app's own indexes: what a query walks depends on them. A step's
 * text is split at ';' and a statement that fails is passed over, as run_multi_sql does. Only statements written out
 * in the step are taken (a table of its own class, ChatBadgeBook's or AutoDeleteBook's, is not made here). Since Q9
 * (22.12.2026) the app runs a step in a transaction that a failed statement rolls back (OpenCutShortTest).
 */
final class AppSchemaForTest
{
    static final String MAIN = "src/main/java/com/zoffcc/applications/trifa/MainActivity.java";

    private AppSchemaForTest()
    {
    }

    /** ORMA_CURRENT_DB_SCHEMA_VERSION as the source has it. */
    static int version()
    {
        final Matcher version = Pattern.compile("ORMA_CURRENT_DB_SCHEMA_VERSION = (\\d+);").matcher(
                BubbleTokens.read(MAIN));
        assertTrue(version.find());
        return Integer.parseInt(version.group(1));
    }

    /** Every statement of every step, by the version the step makes, in the order of the source. */
    static TreeMap<Integer, List<String>> steps()
    {
        final String body = ChatPinsTest.body(BubbleTokens.read(MAIN),
                                              "static void upgrade_db_schema_do(int old_version, int new_version)");
        final TreeMap<Integer, List<String>> steps = new TreeMap<>();
        final Matcher step = Pattern.compile("if \\(new_version == (\\d+)\\)").matcher(body);
        final List<int[]> starts = new ArrayList<>();
        while (step.find())
        {
            starts.add(new int[]{step.start(), Integer.parseInt(step.group(1))});
        }
        final Pattern sql = Pattern.compile("run_multi_sql\\(\"((?:[^\"\\\\]|\\\\.)*)\"\\);");
        for (int i = 0; i < starts.size(); i++)
        {
            final int end = i + 1 < starts.size() ? starts.get(i + 1)[0] : body.length();
            final Matcher statement = sql.matcher(body.substring(starts.get(i)[0], end));
            while (statement.find())
            {
                final String one = statement.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
                steps.computeIfAbsent(starts.get(i)[1], k -> new ArrayList<>()).add(one);
            }
        }
        return steps;
    }

    /** Makes the tables of a new profile in {@code db}, every step up to {@code upTo}. */
    static void create(final SQLiteDatabase db, final int upTo)
    {
        for (final Map.Entry<Integer, List<String>> step : steps().headMap(upTo, true).entrySet())
        {
            for (final String multi : step.getValue())
            {
                for (final String one : multi.split(";"))
                {
                    if (one.trim().isEmpty())
                    {
                        continue;
                    }
                    try
                    {
                        db.execSQL(one);
                    }
                    catch (RuntimeException passedOver)
                    {
                        // As run_multi_sql: the step goes on.
                    }
                }
            }
        }
    }

    /** A value for every column of {@code table} that asks one and has no default: the rest of a row is the test's. */
    static ContentValues required(final SQLiteDatabase db, final String table)
    {
        final ContentValues values = new ContentValues();
        try (Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null))
        {
            while (c.moveToNext())
            {
                final boolean notNull = c.getInt(c.getColumnIndexOrThrow("notnull")) == 1;
                final boolean noDefault = c.isNull(c.getColumnIndexOrThrow("dflt_value"));
                final boolean key = c.getInt(c.getColumnIndexOrThrow("pk")) > 0;
                if (notNull && noDefault && !key)
                {
                    final String name = c.getString(c.getColumnIndexOrThrow("name"));
                    final String type = c.getString(c.getColumnIndexOrThrow("type")).toUpperCase(Locale.ROOT);
                    if (type.contains("TEXT"))
                    {
                        values.put(name, "AB".repeat(32));
                    }
                    else
                    {
                        values.put(name, 0);
                    }
                }
            }
        }
        return values;
    }

    /** The plan SQLite takes for {@code sql} with these values, its lines joined by " / ". */
    static String plan(final SQLiteDatabase db, final String sql, final String... args)
    {
        final StringBuilder plan = new StringBuilder();
        try (Cursor c = db.rawQuery("EXPLAIN QUERY PLAN " + sql, args))
        {
            while (c.moveToNext())
            {
                if (plan.length() > 0)
                {
                    plan.append(" / ");
                }
                plan.append(c.getString(c.getColumnIndexOrThrow("detail")));
            }
        }
        return plan.toString();
    }

    /** A number the query gives back, as SELECT count(*) does. */
    static long number(final SQLiteDatabase db, final String sql, final String... args)
    {
        try (Cursor c = db.rawQuery(sql, args))
        {
            assertTrue(c.moveToFirst());
            return c.getLong(0);
        }
    }
}
