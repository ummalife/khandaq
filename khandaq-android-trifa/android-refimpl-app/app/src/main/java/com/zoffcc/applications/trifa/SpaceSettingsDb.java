package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): the database the second space's settings are kept in
 * (SpacePreferences): dbs/settings.db in the space's folder, SQLCipher through the same driver as its main.db and
 * under the same profile secret, so they are as unreadable without the space's PIN as its messages. One table, a row
 * per file name and key; the value as text with its type. A file of its own rather than a table of main.db, so main.db
 * keeps the schema the profile's code makes, and the settings open before it does (the application reads them first).
 */
final class SpaceSettingsDb implements SpacePreferences.Store
{
    static final int TYPE_STRING = 1;
    static final int TYPE_INT = 2;
    static final int TYPE_LONG = 3;
    static final int TYPE_FLOAT = 4;
    static final int TYPE_BOOLEAN = 5;
    static final int TYPE_STRING_SET = 6;

    private static final String CREATE = "CREATE TABLE IF NOT EXISTS settings (file TEXT NOT NULL, key TEXT NOT NULL, "
                                         + "type INTEGER NOT NULL, value TEXT NOT NULL, PRIMARY KEY (file, key))";

    @NonNull
    private final File file;
    @NonNull
    private final String secret;
    @Nullable
    private Connection connection;

    SpaceSettingsDb(@NonNull final File file, @NonNull final String secret)
    {
        this.file = file;
        this.secret = secret;
    }

    /** The connection, made with the table on first use. */
    @NonNull
    private synchronized Connection connection() throws Exception
    {
        if (connection == null)
        {
            final File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs())
            {
                throw new IllegalStateException("no folder for the settings");
            }
            Class.forName("org.sqlite.JDBC");
            final Connection made = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath(), null, secret);
            try (Statement statement = made.createStatement())
            {
                statement.execute(CREATE);
            }
            connection = made;
        }
        return connection;
    }

    @NonNull
    @Override
    public synchronized Map<String, Object> load(@NonNull final String name) throws Exception
    {
        final Map<String, Object> out = new HashMap<>();
        try (PreparedStatement select = connection().prepareStatement(
                "SELECT key, type, value FROM settings WHERE file = ?"))
        {
            select.setString(1, name);
            try (ResultSet rows = select.executeQuery())
            {
                while (rows.next())
                {
                    final Object value = decode(rows.getInt(2), rows.getString(3));
                    if (value != null)
                    {
                        out.put(rows.getString(1), value);
                    }
                }
            }
        }
        return out;
    }

    @Override
    public synchronized void write(@NonNull final String name, final boolean clear,
                                   @NonNull final Map<String, Object> changes) throws Exception
    {
        final Connection db = connection();
        final boolean auto = db.getAutoCommit();
        db.setAutoCommit(false);
        try
        {
            if (clear)
            {
                try (PreparedStatement delete = db.prepareStatement("DELETE FROM settings WHERE file = ?"))
                {
                    delete.setString(1, name);
                    delete.executeUpdate();
                }
            }
            for (final Map.Entry<String, Object> change : changes.entrySet())
            {
                if (change.getValue() == null)
                {
                    try (PreparedStatement delete = db.prepareStatement(
                            "DELETE FROM settings WHERE file = ? AND key = ?"))
                    {
                        delete.setString(1, name);
                        delete.setString(2, change.getKey());
                        delete.executeUpdate();
                    }
                    continue;
                }
                try (PreparedStatement put = db.prepareStatement(
                        "INSERT OR REPLACE INTO settings (file, key, type, value) VALUES (?, ?, ?, ?)"))
                {
                    put.setString(1, name);
                    put.setString(2, change.getKey());
                    put.setInt(3, type(change.getValue()));
                    put.setString(4, encode(change.getValue()));
                    put.executeUpdate();
                }
            }
            db.commit();
        }
        catch (Exception e)
        {
            db.rollback();
            throw e;
        }
        finally
        {
            db.setAutoCommit(auto);
        }
    }

    /** The connection closed (the space closing). */
    synchronized void close()
    {
        try
        {
            if (connection != null)
            {
                connection.close();
            }
        }
        catch (Exception ignored)
        {
        }
        connection = null;
    }

    // ---- values as text (JVM) ----

    static int type(@NonNull final Object value)
    {
        if (value instanceof String)
        {
            return TYPE_STRING;
        }
        if (value instanceof Integer)
        {
            return TYPE_INT;
        }
        if (value instanceof Long)
        {
            return TYPE_LONG;
        }
        if (value instanceof Float)
        {
            return TYPE_FLOAT;
        }
        if (value instanceof Boolean)
        {
            return TYPE_BOOLEAN;
        }
        if (value instanceof Set)
        {
            return TYPE_STRING_SET;
        }
        throw new IllegalArgumentException("not a value of preferences");
    }

    /** A value as text: a set as each element's length, a colon and the element, in sorted order. */
    @NonNull
    static String encode(@NonNull final Object value)
    {
        if (value instanceof Float)
        {
            return Integer.toString(Float.floatToIntBits((Float) value));
        }
        if (value instanceof Set)
        {
            final List<String> sorted = new ArrayList<>();
            for (final Object each : (Set<?>) value)
            {
                sorted.add((String) each);
            }
            Collections.sort(sorted);
            final StringBuilder out = new StringBuilder();
            for (final String each : sorted)
            {
                out.append(each.length()).append(':').append(each);
            }
            return out.toString();
        }
        type(value);
        return String.valueOf(value);
    }

    /** The value a row holds; null for one this version does not read. */
    @Nullable
    static Object decode(final int type, @Nullable final String text)
    {
        if (text == null)
        {
            return null;
        }
        try
        {
            switch (type)
            {
                case TYPE_STRING:
                    return text;
                case TYPE_INT:
                    return Integer.parseInt(text);
                case TYPE_LONG:
                    return Long.parseLong(text);
                case TYPE_FLOAT:
                    return Float.intBitsToFloat(Integer.parseInt(text));
                case TYPE_BOOLEAN:
                    return Boolean.parseBoolean(text.toLowerCase(Locale.ROOT));
                case TYPE_STRING_SET:
                    return decodeSet(text);
                default:
                    return null;
            }
        }
        catch (RuntimeException e)
        {
            return null;
        }
    }

    @NonNull
    private static Set<String> decodeSet(@NonNull final String text)
    {
        final Set<String> out = new HashSet<>();
        int at = 0;
        while (at < text.length())
        {
            final int colon = text.indexOf(':', at);
            if (colon < 0)
            {
                throw new IllegalArgumentException("a set");
            }
            final int length = Integer.parseInt(text.substring(at, colon));
            final int end = colon + 1 + length;
            if (length < 0 || end > text.length())
            {
                throw new IllegalArgumentException("a set");
            }
            out.add(text.substring(colon + 1, end));
            at = end;
        }
        return out;
    }
}
