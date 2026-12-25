package com.zoffcc.applications.trifa;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.List;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): GroupWholeRelayed, the maps of the wholes a member serves with
 * the history, and GroupWholeReceive.holds, as their tests reach them: by reflection, so that they were written, and
 * ran red, before they were there. The rows are the app's, or a test's (Rows): the first text of an author under a
 * message id, and the binding of a whole.
 */
final class WholeRelayedProbe
{
    private static final String RELAYED = "com.zoffcc.applications.trifa.GroupWholeRelayed";

    /** What a member reads of a map of the history: the bytes of each part, the author's key, the ids, the map. */
    static final class Read
    {
        final int[] lengths;
        final String author;
        final List<String> ids;
        final byte[] map;

        Read(final int[] lengths, final String author, final List<String> ids, final byte[] map)
        {
            this.lengths = lengths;
            this.author = author;
            this.ids = ids;
            this.map = map;
        }
    }

    /** A text of a test as its rows say it: its row, its words, and whether it may be a part. */
    static final class Row
    {
        final long id;
        final String words;
        final boolean free;

        Row(final long id, final String words, final boolean free)
        {
            this.id = id;
            this.words = words;
            this.free = free;
        }
    }

    /** The rows of a test. */
    interface Rows
    {
        /** The first text of author to the group under the message id, or null. */
        Row under(String groupId, String author, String id);

        /** The rows of a whole of author, in the order of its parts, bound as one. */
        boolean bind(String groupId, String author, long[] rows, String words, byte[] map);
    }

    private WholeRelayedProbe()
    {
    }

    /** The map of the history of a whole: its author's map as it came, the author's key and the id of each part. */
    static byte[] packet(final byte[] map, final String author, final List<String> ids)
    {
        return (byte[]) call("packet", new Class<?>[]{byte[].class, String.class, List.class}, map, author, ids);
    }

    /** What a member reads of the first length bytes of data, a private 02 6E, or null when it drops it. */
    static Read read(final byte[] data, final int length)
    {
        final Object got = call("read", new Class<?>[]{byte[].class, int.class}, data, length);
        if (got == null)
        {
            return null;
        }
        return new Read(((GroupWholeMap.Read) field(got, "says")).lengths, (String) field(got, "author"),
                        Arrays.asList((String[]) field(got, "ids")), (byte[]) field(got, "map"));
    }

    /** A map of the history of the group, the first length bytes of data, that came at now. */
    static void relayed(final String groupId, final byte[] data, final long length, final long now)
    {
        call("relayed", new Class<?>[]{String.class, byte[].class, long.class, long.class}, groupId, data, length,
             now);
    }

    /** A row of the history of the group came at now: a text of author under the message id, stored or not. */
    static void history(final String groupId, final String author, final String id, final long now)
    {
        call("history", new Class<?>[]{String.class, String.class, String.class, long.class}, groupId, author, id,
             now);
    }

    /** A row of the history of the group came at now as its packet (01 02), the first length bytes of data. */
    static void historyRow(final String groupId, final byte[] data, final long length, final long now)
    {
        call("historyRow", new Class<?>[]{String.class, byte[].class, long.class, long.class}, groupId, data,
             length, now);
    }

    /** The rows of a test from now on, and no map kept. */
    static void use(final Rows rows)
    {
        final Class<?> type = nested("Rows");
        final Constructor<?> row;
        try
        {
            row = nested("Row").getDeclaredConstructor(long.class, String.class, boolean.class);
            row.setAccessible(true);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeRelayed.Row(long, String, boolean): " + e, e);
        }
        final InvocationHandler test = (self, method, args) -> {
            switch (method.getName())
            {
                case "under":
                    final Row r = rows.under((String) args[0], (String) args[1], (String) args[2]);
                    return (r == null) ? null : row.newInstance(r.id, r.words, r.free);
                case "bind":
                    return rows.bind((String) args[0], (String) args[1], (long[]) args[2], (String) args[3],
                                     (byte[]) args[4]);
                case "hashCode":
                    return System.identityHashCode(self);
                case "equals":
                    return self == args[0];
                case "toString":
                    return "the rows of a test";
                default:
                    throw new AssertionError("the rows of a test have no " + method.getName());
            }
        };
        call("useForTest", new Class<?>[]{type},
             Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, test));
    }

    /** The app's rows again, and no map kept. */
    static void reset()
    {
        call("useForTest", new Class<?>[]{nested("Rows")}, (Object) null);
    }

    /** GroupWholeReceive.holds: whether a map of the group that waits took the text stored at row. */
    static boolean holds(final long row)
    {
        try
        {
            final Method method = GroupWholeReceive.class.getDeclaredMethod("holds", long.class);
            method.setAccessible(true);
            return (Boolean) method.invoke(null, row);
        }
        catch (InvocationTargetException e)
        {
            throw rethrown(e);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeReceive.holds (docs/LONG-TEXTS.md 7.5): " + e, e);
        }
    }

    private static Class<?> type()
    {
        try
        {
            return Class.forName(RELAYED);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no GroupWholeRelayed (docs/LONG-TEXTS.md 7.5)", e);
        }
    }

    private static Class<?> nested(final String name)
    {
        type();
        try
        {
            return Class.forName(RELAYED + "$" + name);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no GroupWholeRelayed." + name, e);
        }
    }

    private static Object call(final String name, final Class<?>[] types, final Object... args)
    {
        try
        {
            final Method method = type().getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(null, args);
        }
        catch (InvocationTargetException e)
        {
            throw rethrown(e);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeRelayed." + name + ": " + e, e);
        }
    }

    private static Object field(final Object of, final String name)
    {
        try
        {
            final Field field = of.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(of);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no field " + name + " in what GroupWholeRelayed reads: " + e, e);
        }
    }

    private static RuntimeException rethrown(final InvocationTargetException e)
    {
        final Throwable cause = e.getCause();
        if (cause instanceof RuntimeException)
        {
            return (RuntimeException) cause;
        }
        if (cause instanceof Error)
        {
            throw (Error) cause;
        }
        return new IllegalStateException(cause);
    }
}
