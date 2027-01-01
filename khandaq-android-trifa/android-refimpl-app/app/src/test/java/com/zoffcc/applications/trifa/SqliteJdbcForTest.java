package com.zoffcc.applications.trifa;

import android.database.Cursor;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * A JDBC connection over the SQLite of a Robolectric test, for the stores that talk to the database through
 * OrmaDatabase (ChatBadgeBook, AutoDeleteBook): set {@code OrmaDatabase.sqldb} to {@link #connection}. Taken out of
 * ChatBadgeBookTest as it was (task 31). KHANDAQ (task 50): a statement closed closes the result sets it made, as
 * JDBC's Statement.close does, and a result set closed fails when it is read. sorm closes its statement after a read
 * and never its result set (GroupMessage.toList): a cursor left open was closed by the GC on the Finalizer thread,
 * CursorWindow's native dispose with it, while a test ran the native SQLite on its own thread.
 */
final class SqliteJdbcForTest
{
    /**
     * KHANDAQ (task 50): the cursors executeQuery made and nothing closed yet, of every connection here
     * (SqliteJdbcForTestCloseTest); one the GC closes is not counted down.
     */
    private static final AtomicInteger OPEN_CURSORS = new AtomicInteger();

    private SqliteJdbcForTest()
    {
    }

    /** The cursors executeQuery made that are open now. */
    static int openCursors()
    {
        return OPEN_CURSORS.get();
    }

    /**
     * The statements OrmaDatabase prepares, run on {@code target}: the values bound as the app's driver binds them, the
     * rows read back as its getObject gives them (Long, String, null). KHANDAQ (task 48): an update sorm builds too,
     * its parameters cleared first (clearParameters), numbered (?400, ?600), and its booleans bound as 1 and 0. And
     * (PWR-03) a select sorm builds, its numbers bound as numbers and its rows read by the names of their columns.
     */
    static Connection connection(final SQLiteDatabase target, final Runnable onStatement)
    {
        return connection(target, onStatement, sql -> {
        });
    }

    /**
     * KHANDAQ (Q9, 22.12.2026): as {@link #connection}, for the schema steps (OrmaDatabase.run_schema_steps): plain
     * statements too, and the driver's transactions (setAutoCommit(false) begins one, commit and rollback end it and
     * begin the next). {@code beforeWrite} sees each statement that writes before it runs, and may throw to fail it.
     */
    static Connection forSteps(final SQLiteDatabase target, final Consumer<String> beforeWrite)
    {
        return connection(target, () -> {
        }, beforeWrite, null);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): as {@link #forSteps(SQLiteDatabase, Consumer)}, with the reads of a
     * plain statement too, as OrmaDatabase reads the version of the schema at the open of a profile
     * (get_current_db_version, PRAGMA user_version). {@code beforeRead} sees each query before it runs, a prepared one
     * and a plain one, and may throw to fail it. The other connections here take no read of a plain statement, as
     * before.
     */
    static Connection forSteps(final SQLiteDatabase target, final Consumer<String> beforeWrite,
                               final Consumer<String> beforeRead)
    {
        return connection(target, () -> {
        }, beforeWrite, beforeRead);
    }

    private static Connection connection(final SQLiteDatabase target, final Runnable onStatement,
                                         final Consumer<String> beforeWrite)
    {
        return connection(target, onStatement, beforeWrite, null);
    }

    /** {@code beforeRead} null: no read of a plain statement, and nothing sees a read before it runs. */
    private static Connection connection(final SQLiteDatabase target, final Runnable onStatement,
                                         final Consumer<String> beforeWrite, final Consumer<String> beforeRead)
    {
        return (Connection) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                   new Class<?>[]{Connection.class},
                                                   (proxy, method, args) -> {
            switch (method.getName())
            {
                case "prepareStatement":
                    return statement(target, (String) args[0], onStatement, beforeWrite, beforeRead);
                case "createStatement":
                    return plain(target, onStatement, beforeWrite, beforeRead);
                case "getAutoCommit":
                    return !target.inTransaction();
                case "setAutoCommit":
                    if ((Boolean) args[0] && target.inTransaction())
                    {
                        target.setTransactionSuccessful();
                        target.endTransaction();
                    }
                    else if (!(Boolean) args[0] && !target.inTransaction())
                    {
                        target.beginTransaction();
                    }
                    return null;
                case "commit":
                case "rollback":
                    if (!target.inTransaction())
                    {
                        throw new SQLException("database in auto-commit mode");
                    }
                    if (method.getName().equals("commit"))
                    {
                        target.setTransactionSuccessful();
                    }
                    target.endTransaction();
                    target.beginTransaction();
                    return null;
                case "close":
                    return null;
                case "isClosed":
                    return false;
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    /**
     * A plain statement: what it writes runs on {@code target}. KHANDAQ (docs/KEEP-HISTORY.md, 01.01.2027): and what it
     * reads, with a {@code beforeRead}, its result sets closed with it or when it runs again.
     */
    private static Statement plain(final SQLiteDatabase target, final Runnable onStatement,
                                   final Consumer<String> beforeWrite, final Consumer<String> beforeRead)
    {
        final List<Cursor> made = new ArrayList<>();
        return (Statement) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                  new Class<?>[]{Statement.class},
                                                  (proxy, method, args) -> {
            switch (method.getName())
            {
                case "setQueryTimeout":
                    return null;
                case "close":
                    closeAll(made);
                    return null;
                case "executeUpdate":
                {
                    closeAll(made);
                    final String sql = (String) args[0];
                    beforeWrite.accept(sql);
                    onStatement.run();
                    target.execSQL(sql);
                    return changes(target);
                }
                case "executeQuery":
                {
                    if (beforeRead == null)
                    {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    closeAll(made);
                    final String sql = (String) args[0];
                    beforeRead.accept(sql);
                    onStatement.run();
                    final Cursor cursor = counted(target.rawQuery(sql, null));
                    synchronized (made)
                    {
                        made.add(cursor);
                    }
                    return results(cursor);
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static PreparedStatement statement(final SQLiteDatabase target, final String sql,
                                               final Runnable onStatement, final Consumer<String> beforeWrite,
                                               final Consumer<String> beforeRead)
    {
        final Map<Integer, Object> bound = new HashMap<>();
        // The cursors of the result sets this statement made, closed with it or when it runs again.
        final List<Cursor> made = new ArrayList<>();
        return (PreparedStatement) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                          new Class<?>[]{PreparedStatement.class},
                                                          (proxy, method, args) -> {
            switch (method.getName())
            {
                case "setQueryTimeout":
                    return null;
                case "close":
                    closeAll(made);
                    return null;
                case "setLong":
                case "setString":
                    bound.put((Integer) args[0], args[1]);
                    return null;
                case "setInt":
                    // KHANDAQ (task 48, PWR-03): a term of a number sorm binds as an int (TRIFA_MESSAGE_TYPEEq).
                    bound.put((Integer) args[0], ((Integer) args[1]).longValue());
                    return null;
                case "setBoolean":
                    bound.put((Integer) args[0], ((Boolean) args[1]) ? 1L : 0L);
                    return null;
                case "setNull":
                    bound.put((Integer) args[0], null);
                    return null;
                case "clearParameters":
                    bound.clear();
                    return null;
                case "executeUpdate":
                {
                    // As JDBC's: a statement run again closes the result sets it made before.
                    closeAll(made);
                    beforeWrite.accept(sql);
                    onStatement.run();
                    target.execSQL(sql, values(bound));
                    return changes(target);
                }
                case "executeQuery":
                {
                    closeAll(made);
                    if (beforeRead != null)
                    {
                        beforeRead.accept(sql);
                    }
                    onStatement.run();
                    // KHANDAQ (task 48, PWR-03): each value at its number, a number as a number and a text as a text,
                    // as executeUpdate binds them; sorm's numbers start at 400, and the numbers below them, bound to
                    // nothing, stay NULL. rawQuery bound every value as a text and takes no NULL: a number compared
                    // with a column without its affinity ("+direction=?") matched no row.
                    final Map<Integer, Object> values = new HashMap<>(bound);
                    final Cursor cursor = counted(target.rawQueryWithFactory((database, driver, table, query) -> {
                        for (final Map.Entry<Integer, Object> value : values.entrySet())
                        {
                            if (value.getValue() == null)
                            {
                                query.bindNull(value.getKey());
                            }
                            else if (value.getValue() instanceof Long)
                            {
                                query.bindLong(value.getKey(), (Long) value.getValue());
                            }
                            else
                            {
                                query.bindString(value.getKey(), value.getValue().toString());
                            }
                        }
                        return new SQLiteCursor(driver, table, query);
                    }, sql, null, null));
                    synchronized (made)
                    {
                        made.add(cursor);
                    }
                    return results(cursor);
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static Cursor counted(final Cursor cursor)
    {
        OPEN_CURSORS.incrementAndGet();
        return cursor;
    }

    /** As JDBC's Statement.close: the result sets the statement made are closed with it, or when it runs again. */
    private static void closeAll(final List<Cursor> made)
    {
        synchronized (made)
        {
            for (final Cursor cursor : made)
            {
                close(cursor);
            }
            made.clear();
        }
    }

    private static void close(final Cursor cursor)
    {
        synchronized (cursor)
        {
            if (!cursor.isClosed())
            {
                cursor.close();
                OPEN_CURSORS.decrementAndGet();
            }
        }
    }

    /**
     * The rows changed by the statement that just ran. KHANDAQ (task 50): read with no cursor, so with no
     * CursorWindow, after each statement that writes.
     */
    private static int changes(final SQLiteDatabase target)
    {
        try (SQLiteStatement statement = target.compileStatement("SELECT changes()"))
        {
            return (int) statement.simpleQueryForLong();
        }
    }

    /** The values by their parameter's number; a number no value is bound to is null (sorm's start at 400 and 600). */
    private static Object[] values(final Map<Integer, Object> bound)
    {
        int last = 0;
        for (final int number : bound.keySet())
        {
            last = Math.max(last, number);
        }
        final Object[] values = new Object[last];
        for (int i = 0; i < values.length; i++)
        {
            values[i] = bound.get(i + 1);
        }
        return values;
    }

    private static ResultSet results(final Cursor cursor)
    {
        return (ResultSet) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                  new Class<?>[]{ResultSet.class},
                                                  (proxy, method, args) -> {
            final String name = method.getName();
            if (!"close".equals(name) && !"isClosed".equals(name) && cursor.isClosed())
            {
                // As JDBC has it: closed with its statement, or by itself.
                throw new SQLException("a result set read after it was closed: " + name);
            }
            switch (name)
            {
                case "next":
                    return cursor.moveToNext();
                case "getString":
                    return cursor.getString(column(cursor, args[0]));
                case "getInt":
                    return cursor.getInt(column(cursor, args[0]));
                case "getLong":
                    return cursor.getLong(column(cursor, args[0]));
                case "getBoolean":
                    return cursor.getInt(column(cursor, args[0])) != 0;
                case "getObject":
                {
                    final int column = (Integer) args[0] - 1;
                    switch (cursor.getType(column))
                    {
                        case Cursor.FIELD_TYPE_NULL:
                            return null;
                        case Cursor.FIELD_TYPE_INTEGER:
                            return cursor.getLong(column);
                        default:
                            return cursor.getString(column);
                    }
                }
                case "close":
                    close(cursor);
                    return null;
                case "isClosed":
                    return cursor.isClosed();
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    /**
     * The cursor's column of a getter's first argument: JDBC's number, from 1, or the column's name, as sorm reads a
     * row of its tables (GroupMessage.toList, KHANDAQ task 48, PWR-03).
     */
    private static int column(final Cursor cursor, final Object numberOrName)
    {
        return (numberOrName instanceof String) ? cursor.getColumnIndexOrThrow((String) numberOrName)
                                                : (Integer) numberOrName - 1;
    }
}
