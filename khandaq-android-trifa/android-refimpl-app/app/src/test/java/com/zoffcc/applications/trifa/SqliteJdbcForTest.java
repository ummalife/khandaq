package com.zoffcc.applications.trifa;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A JDBC connection over the SQLite of a Robolectric test, for the stores that talk to the database through
 * OrmaDatabase (ChatBadgeBook, AutoDeleteBook): set {@code OrmaDatabase.sqldb} to {@link #connection}. Taken out of
 * ChatBadgeBookTest as it was (task 31).
 */
final class SqliteJdbcForTest
{
    private SqliteJdbcForTest()
    {
    }

    /**
     * The statements OrmaDatabase prepares, run on {@code target}: the values bound as the app's driver binds them, the
     * rows read back as its getObject gives them (Long, String, null). KHANDAQ (task 48): an update sorm builds too,
     * its parameters cleared first (clearParameters), numbered (?400, ?600), and its booleans bound as 1 and 0.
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
        }, beforeWrite);
    }

    private static Connection connection(final SQLiteDatabase target, final Runnable onStatement,
                                         final Consumer<String> beforeWrite)
    {
        return (Connection) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                   new Class<?>[]{Connection.class},
                                                   (proxy, method, args) -> {
            switch (method.getName())
            {
                case "prepareStatement":
                    return statement(target, (String) args[0], onStatement, beforeWrite);
                case "createStatement":
                    return plain(target, onStatement, beforeWrite);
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

    /** A plain statement: what it writes runs on {@code target}. */
    private static Statement plain(final SQLiteDatabase target, final Runnable onStatement,
                                   final Consumer<String> beforeWrite)
    {
        return (Statement) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                  new Class<?>[]{Statement.class},
                                                  (proxy, method, args) -> {
            switch (method.getName())
            {
                case "setQueryTimeout":
                case "close":
                    return null;
                case "executeUpdate":
                {
                    final String sql = (String) args[0];
                    beforeWrite.accept(sql);
                    onStatement.run();
                    target.execSQL(sql);
                    return changes(target);
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static PreparedStatement statement(final SQLiteDatabase target, final String sql,
                                               final Runnable onStatement, final Consumer<String> beforeWrite)
    {
        final Map<Integer, Object> bound = new HashMap<>();
        return (PreparedStatement) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                          new Class<?>[]{PreparedStatement.class},
                                                          (proxy, method, args) -> {
            switch (method.getName())
            {
                case "setQueryTimeout":
                case "close":
                    return null;
                case "setLong":
                case "setString":
                    bound.put((Integer) args[0], args[1]);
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
                    beforeWrite.accept(sql);
                    onStatement.run();
                    target.execSQL(sql, values(bound));
                    return changes(target);
                }
                case "executeQuery":
                {
                    onStatement.run();
                    final Object[] values = values(bound);
                    final String[] words = new String[values.length];
                    for (int i = 0; i < values.length; i++)
                    {
                        words[i] = values[i] == null ? null : values[i].toString();
                    }
                    return results(target.rawQuery(sql, words));
                }
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static int changes(final SQLiteDatabase target)
    {
        try (Cursor c = target.rawQuery("SELECT changes()", null))
        {
            c.moveToFirst();
            return c.getInt(0);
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
            switch (method.getName())
            {
                case "next":
                    return cursor.moveToNext();
                case "getString":
                    return cursor.getString((Integer) args[0] - 1);
                case "getInt":
                    return cursor.getInt((Integer) args[0] - 1);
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
                    cursor.close();
                    return null;
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }
}
