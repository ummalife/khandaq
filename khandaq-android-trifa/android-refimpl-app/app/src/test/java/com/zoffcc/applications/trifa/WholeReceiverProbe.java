package com.zoffcc.applications.trifa;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): GroupWholeReceiver, the receiver of the maps and the texts of a
 * group, as its tests reach it: by reflection, so that they were written, and ran red, before it was there. Each call
 * gives what the receiver gave back, its notices: when, the rows, and for a whole its words and its map.
 */
final class WholeReceiverProbe
{
    private static final String RECEIVER = "com.zoffcc.applications.trifa.GroupWholeReceiver";

    /** A notice as the receiver gave it: these rows notify at this time, as one message; a whole has its words. */
    static final class Notice
    {
        final long at;
        final long[] rows;
        final String words;
        final byte[] map;

        Notice(final long at, final long[] rows, final String words, final byte[] map)
        {
            this.at = at;
            this.rows = rows;
            this.words = words;
            this.map = map;
        }
    }

    private final Object receiver;

    WholeReceiverProbe(final String groupId)
    {
        try
        {
            final Constructor<?> make = type().getDeclaredConstructor(String.class);
            make.setAccessible(true);
            receiver = make.newInstance(groupId);
        }
        catch (InvocationTargetException e)
        {
            throw rethrown(e);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeReceiver(String groupId): " + e, e);
        }
    }

    /** A map of the group, its first length bytes of data, from member, its author, the sender toxcore names. */
    List<Notice> map(final String member, final byte[] data, final int length, final long at)
    {
        return call("map", new Class<?>[]{String.class, byte[].class, int.class, long.class}, member, data, length, at);
    }

    /** A text of member to the group, stored as row. */
    List<Notice> text(final long row, final String member, final byte[] words, final long at)
    {
        return call("text", new Class<?>[]{long.class, String.class, byte[].class, long.class}, row, member, words, at);
    }

    /** The timer: what ends by now. */
    List<Notice> tick(final long now)
    {
        return call("tick", new Class<?>[]{long.class}, now);
    }

    private static Class<?> type()
    {
        try
        {
            return Class.forName(RECEIVER);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no GroupWholeReceiver (docs/LONG-TEXTS.md 7.4)", e);
        }
    }

    private List<Notice> call(final String name, final Class<?>[] types, final Object... args)
    {
        final Object got;
        try
        {
            final Method method = type().getDeclaredMethod(name, types);
            method.setAccessible(true);
            got = method.invoke(receiver, args);
        }
        catch (InvocationTargetException e)
        {
            throw rethrown(e);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeReceiver." + name + ": " + e, e);
        }
        final List<Notice> out = new ArrayList<>();
        for (final Object notice : (List<?>) got)
        {
            out.add(new Notice((Long) field(notice, "at"), (long[]) field(notice, "rows"),
                               (String) field(notice, "words"), (byte[]) field(notice, "map")));
        }
        return out;
    }

    private static Object field(final Object notice, final String name)
    {
        try
        {
            final Field field = notice.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(notice);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no field " + name + " in a notice of GroupWholeReceiver: " + e, e);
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
