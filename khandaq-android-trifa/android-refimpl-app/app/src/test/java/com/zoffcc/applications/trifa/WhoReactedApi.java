package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (MSG-46, docs/MESSAGE-MENU.md section 3.6): the code of the line of reactions and of when each reaction was
 * given, as its tests reach it, by name, so that they build on the code before it and fail there, each with what is
 * missing (red first). Every method calls the function, the constructor or the field of the same name of
 * HelperMessageReaction or AirReactionWho.
 */
final class WhoReactedApi
{
    private static final String LINE = "com.zoffcc.applications.trifa.AirReactionWho$Line";

    private WhoReactedApi()
    {
    }

    private static String names(final Class<?>... params)
    {
        final StringBuilder out = new StringBuilder("(");
        for (final Class<?> param : params)
        {
            out.append(out.length() > 1 ? ", " : "").append(param.getSimpleName());
        }
        return out.append(')').toString();
    }

    private static Class<?> lineType()
    {
        try
        {
            return Class.forName(LINE);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("AirReactionWho has no Line yet", e);
        }
    }

    private static Method method(final Class<?> type, final String name, final Class<?>... params)
    {
        try
        {
            final Method method = type.getDeclaredMethod(name, params);
            method.setAccessible(true);
            return method;
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError(type.getSimpleName() + " has no " + name + names(params) + " yet", e);
        }
    }

    private static <T> Constructor<T> constructor(final Class<T> type, final Class<?>... params)
    {
        try
        {
            final Constructor<T> constructor = type.getDeclaredConstructor(params);
            constructor.setAccessible(true);
            return constructor;
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError(type.getSimpleName() + " has no constructor " + names(params) + " yet", e);
        }
    }

    private static Field field(final Class<?> type, final String name)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }
        catch (NoSuchFieldException e)
        {
            throw new AssertionError(type.getSimpleName() + " has no " + name + " yet", e);
        }
    }

    private static Error unwrapped(final InvocationTargetException e)
    {
        final Throwable cause = e.getCause();
        if (cause instanceof RuntimeException)
        {
            throw (RuntimeException) cause;
        }
        if (cause instanceof Error)
        {
            return (Error) cause;
        }
        return new AssertionError(cause);
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(final Method method, final Object... args)
    {
        try
        {
            return (T) method.invoke(null, args);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        catch (InvocationTargetException e)
        {
            throw unwrapped(e);
        }
    }

    private static <T> T make(final Constructor<T> constructor, final Object... args)
    {
        try
        {
            return constructor.newInstance(args);
        }
        catch (InstantiationException | IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        catch (InvocationTargetException e)
        {
            throw unwrapped(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T valueOf(final Object of, final String name)
    {
        try
        {
            return (T) field(of.getClass(), name).get(of);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    // ---- HelperMessageReaction ----

    static String withGroupReactionTimes(final String json, final String actor, final long sentAt, final long shownAt)
    {
        return call(method(HelperMessageReaction.class, "withGroupReactionTimes", String.class, String.class,
                           long.class, long.class), json, actor, sentAt, shownAt);
    }

    static long groupReactionShownTime(final String json, final String actor)
    {
        return WhoReactedApi.<Long>call(method(HelperMessageReaction.class, "groupReactionShownTime", String.class,
                                               String.class), json, actor);
    }

    static long groupReactionShownAt(final String json, final String actor, final long nowSec)
    {
        return WhoReactedApi.<Long>call(method(HelperMessageReaction.class, "groupReactionShownAt", String.class,
                                               String.class, long.class), json, actor, nowSec);
    }

    static JSONObject timesEntry(final JSONArray entries)
    {
        return call(method(HelperMessageReaction.class, "timesEntry", JSONArray.class), entries);
    }

    static long shownAt(final JSONObject timesEntry, final String actor, final long nowSec)
    {
        return WhoReactedApi.<Long>call(method(HelperMessageReaction.class, "shownAt", JSONObject.class, String.class,
                                               long.class), timesEntry, actor, nowSec);
    }

    static long shownTimeOf(final long sentAt, final long nowSec)
    {
        return WhoReactedApi.<Long>call(method(HelperMessageReaction.class, "shownTimeOf", long.class, long.class),
                                        sentAt, nowSec);
    }

    static long nowSeconds()
    {
        return WhoReactedApi.<Long>call(method(HelperMessageReaction.class, "nowSeconds"));
    }

    /** HelperMessageReaction.clockForTests: the clock of nowSeconds, in seconds; null for the system's. */
    static void clock(final LongSupplier clock)
    {
        try
        {
            field(HelperMessageReaction.class, "clockForTests").set(null, clock);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    // ---- AirReactionWho ----

    static List<AirReactionWho.Person> people(final String json, final long nowSec, final List<String> emoji)
    {
        return call(method(AirReactionWho.class, "people", String.class, long.class, List.class), json, nowSec, emoji);
    }

    /** Person.at: when the reaction was given, in seconds; 0 for none kept. */
    static long at(final AirReactionWho.Person person)
    {
        return WhoReactedApi.<Long>valueOf(person, "at");
    }

    static AirReactionWho.Person person(final String key, final String emoji, final long at)
    {
        return make(constructor(AirReactionWho.Person.class, String.class, String.class, long.class), key, emoji, at);
    }

    /** A row of the sheet without a photo, with when it was given ("" for none). */
    static AirReactionWho.Row row(final AirReactionWho.Person person, final String name, final String tileName,
                                  final String when)
    {
        return make(constructor(AirReactionWho.Row.class, AirReactionWho.Person.class, String.class, String.class,
                                ChatBubbleUiHelper.AvatarMeta.class, String.class), person, name, tileName, null,
                    when);
    }

    static String when(final Context context, final long atSec, final long nowMs, final Locale locale,
                       final AirMessageMenu.Words words)
    {
        return call(method(AirReactionWho.class, "when", Context.class, long.class, long.class, Locale.class,
                           AirMessageMenu.Words.class), context, atSec, nowMs, locale, words);
    }

    /** AirReactionWho.menuLine: the line of the menu, an AirReactionWho.Line, or null for none. */
    static Object menuLine(final boolean group, final boolean privateMessage, final String json)
    {
        return call(method(AirReactionWho.class, "menuLine", boolean.class, boolean.class, String.class), group,
                    privateMessage, json);
    }

    static Object line(final String json)
    {
        return call(method(AirReactionWho.class, "line", String.class), json);
    }

    static int count(final Object line)
    {
        return WhoReactedApi.<Integer>valueOf(line, "count");
    }

    static List<String> emoji(final Object line)
    {
        return valueOf(line, "emoji");
    }

    static List<String> faces(final Object line)
    {
        return valueOf(line, "faces");
    }

    static View menuRow(final Context context, final Object line, final String groupId,
                        final View.OnClickListener tap)
    {
        return call(method(AirReactionWho.class, "menuRow", Context.class, lineType(), String.class,
                           View.OnClickListener.class), context, line, groupId, tap);
    }
}
