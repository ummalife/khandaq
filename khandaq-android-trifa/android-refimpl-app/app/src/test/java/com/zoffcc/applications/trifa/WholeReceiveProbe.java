package com.zoffcc.applications.trifa;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.4): GroupWholeReceive, the live path of the wholes of a group, and
 * GroupWholeBook.theirs, as their tests reach them: by reflection, so that they were written, and ran red, before they
 * were there. The wire is the test's: a clock the test sets, the timers asked of it, which the test runs or drops as
 * the tox thread would, and the notifications given, each with what was held of the text it names first.
 */
final class WholeReceiveProbe
{
    private static final String RECEIVE = "com.zoffcc.applications.trifa.GroupWholeReceive";

    /** A notification given: its group, what was held of the text it names first, and its words. */
    static final class Alerted
    {
        final String groupId;
        final boolean notifies;
        final String title;
        final String peerKey;
        final String text;
        final long sentAt;
        final long messageId;
        final String words;
        /** KHANDAQ (GRP-16, 12.15 rule 61): the topic its text stands in, the place of its notification, or null. */
        final String topic;

        Alerted(final String groupId, final Object first, final String words)
        {
            this.groupId = groupId;
            notifies = (Boolean) field(first, "notifies");
            title = (String) field(first, "title");
            topic = (String) fieldOrNull(first, "topic");
            peerKey = (String) field(first, "peerKey");
            text = (String) field(first, "text");
            sentAt = (Long) field(first, "sentAt");
            messageId = (Long) field(first, "messageId");
            this.words = words;
        }

        @Override
        public String toString()
        {
            return words + " (first " + text + " " + Long.toHexString(messageId) + ")";
        }
    }

    /** A timer asked for: its delay, its pass on the tox thread, and what its drop runs. */
    static final class Timer
    {
        final long delayMs;
        final Runnable pass;
        final Runnable dropped;

        Timer(final long delayMs, final Runnable pass, final Runnable dropped)
        {
            this.delayMs = delayMs;
            this.pass = pass;
            this.dropped = dropped;
        }
    }

    /** The time of the wire's clock. */
    long now;
    final List<Alerted> alerted = new ArrayList<>();
    final List<Timer> timers = new ArrayList<>();

    /** The test's wire, from now on: no receiver, no text held and no timer set. */
    WholeReceiveProbe()
    {
        final Class<?> wire = nested("Wire");
        final InvocationHandler test = (self, method, args) -> {
            switch (method.getName())
            {
                case "now":
                    return now;
                case "after":
                    timers.add(new Timer((Long) args[0], (Runnable) args[1], (Runnable) args[2]));
                    return null;
                case "alert":
                    alerted.add(new Alerted((String) args[0], args[1], (String) args[2]));
                    return null;
                case "hashCode":
                    return System.identityHashCode(self);
                case "equals":
                    return self == args[0];
                case "toString":
                    return "the wire of a test";
                default:
                    throw new AssertionError("the wire of a test has no " + method.getName());
            }
        };
        call("useForTest", new Class<?>[]{wire},
             Proxy.newProxyInstance(wire.getClassLoader(), new Class<?>[]{wire}, test));
    }

    /** The app's wire again, with no receiver, no text held and no timer set. */
    void close()
    {
        call("useForTest", new Class<?>[]{nested("Wire")}, (Object) null);
    }

    /** A packet of the group from sender, the member toxcore names, the first length bytes of data; self is us. */
    void map(final String groupId, final String sender, final String self, final byte[] data, final long length)
    {
        call("map", new Class<?>[]{String.class, String.class, String.class, byte[].class, long.class}, groupId, sender,
             self, data, length);
    }

    /**
     * A text of member to the group, stored at row, as the receive path hands it over: whether it would notify as a
     * message of its own, the group's name, its time and toxcore's id of it. True when it notifies now, as before.
     */
    boolean text(final String groupId, final long row, final String member, final String words,
                 final boolean notifies, final String title, final long sentAt, final long messageId)
    {
        return textIn(groupId, row, member, words, notifies, title, null, sentAt, messageId);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 61): as {@link #text}, with the topic its row stands in
     * (null for General), which the receive path hands over as the place of its notification. Where the receive path
     * hands over none yet, the topic goes nowhere.
     */
    boolean textIn(final String groupId, final long row, final String member, final String words,
                   final boolean notifies, final String title, final String topic, final long sentAt,
                   final long messageId)
    {
        final Class<?>[] withTopic = {String.class, long.class, String.class, String.class, boolean.class,
                                      String.class, String.class, long.class, long.class};
        if (has("text", withTopic))
        {
            return (Boolean) call("text", withTopic, groupId, row, member, words, notifies, title, topic, sentAt,
                                  messageId);
        }
        return (Boolean) call("text", new Class<?>[]{String.class, long.class, String.class, String.class,
                                                     boolean.class, String.class, long.class, long.class},
                              groupId, row, member, words, notifies, title, sentAt, messageId);
    }

    /** The session ends. */
    void sessionEnds()
    {
        call("sessionEnds", new Class<?>[0]);
    }

    /** The timer asked for k-th, from 0, runs its pass on the tox thread. */
    void fire(final int k)
    {
        timers.get(k).pass.run();
    }

    /** GroupWholeBook.theirs: the rows of a whole of author, as it came, bound as one. */
    static boolean theirs(final String groupId, final String author, final long[] rows, final String words,
                          final byte[] map)
    {
        try
        {
            final Method method = GroupWholeBook.class.getDeclaredMethod(
                    "theirs", String.class, String.class, long[].class, String.class, byte[].class);
            method.setAccessible(true);
            return (Boolean) method.invoke(null, groupId, author, rows, words, map);
        }
        catch (InvocationTargetException e)
        {
            throw rethrown(e);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("no GroupWholeBook.theirs (docs/LONG-TEXTS.md 7.4): " + e, e);
        }
    }

    private static Class<?> type()
    {
        try
        {
            return Class.forName(RECEIVE);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no GroupWholeReceive (docs/LONG-TEXTS.md 7.4)", e);
        }
    }

    private static Class<?> nested(final String name)
    {
        type();
        try
        {
            return Class.forName(RECEIVE + "$" + name);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("no GroupWholeReceive." + name, e);
        }
    }

    private static boolean has(final String name, final Class<?>[] types)
    {
        try
        {
            type().getDeclaredMethod(name, types);
            return true;
        }
        catch (NoSuchMethodException e)
        {
            return false;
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
            throw new AssertionError("no GroupWholeReceive." + name + ": " + e, e);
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
            throw new AssertionError("no field " + name + " in what GroupWholeReceive held of a text: " + e, e);
        }
    }

    /** The field, or null where what GroupWholeReceive held of a text has none of that name. */
    private static Object fieldOrNull(final Object of, final String name)
    {
        try
        {
            of.getClass().getDeclaredField(name);
        }
        catch (NoSuchFieldException e)
        {
            return null;
        }
        return field(of, name);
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
