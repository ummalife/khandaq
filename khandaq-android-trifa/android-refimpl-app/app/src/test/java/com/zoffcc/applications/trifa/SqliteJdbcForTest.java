package com.zoffcc.applications.trifa;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashMap;
import java.util.Map;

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
     * rows read back as its getObject gives them (Long, String, null).
     */
    static Connection connection(final SQLiteDatabase target, final Runnable onStatement)
    {
        return (Connection) Proxy.newProxyInstance(SqliteJdbcForTest.class.getClassLoader(),
                                                   new Class<?>[]{Connection.class},
                                                   (proxy, method, args) -> {
            switch (method.getName())
            {
                case "prepareStatement":
                    return statement(target, (String) args[0], onStatement);
                case "close":
                    return null;
                case "isClosed":
                    return false;
                default:
                    throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private static PreparedStatement statement(final SQLiteDatabase target, final String sql,
                                               final Runnable onStatement)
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
                case "setNull":
                    bound.put((Integer) args[0], null);
                    return null;
                case "executeUpdate":
                {
                    onStatement.run();
                    target.execSQL(sql, values(bound));
                    try (Cursor c = target.rawQuery("SELECT changes()", null))
                    {
                        c.moveToFirst();
                        return c.getInt(0);
                    }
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

    private static Object[] values(final Map<Integer, Object> bound)
    {
        final Object[] values = new Object[bound.size()];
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
