package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * KHANDAQ (MSG-45, docs/QUICK-REACTION.md section 8): the code of the double-tap reaction as its tests reach it, by
 * name, so that they build on the code before it and fail there, each with what is missing (red first). Every method
 * calls the function of the same name of QuickReaction, AirQuickReaction or HelperMessageReaction.
 */
final class QuickReactionApi
{
    private static final String PACKAGE = "com.zoffcc.applications.trifa.";

    private QuickReactionApi()
    {
    }

    static Class<?> type(final String name)
    {
        try
        {
            return Class.forName(PACKAGE + name);
        }
        catch (ClassNotFoundException e)
        {
            throw new AssertionError("there is no " + name + " yet", e);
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
            throw new AssertionError(type.getSimpleName() + " has no " + name + " yet", e);
        }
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
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
    }

    private static Object constant(final Class<?> type, final String name)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(type.getSimpleName() + " has no " + name + " yet", e);
        }
    }

    // ---- QuickReaction ----

    static String constantOf(final String name)
    {
        return (String) constant(type("QuickReaction"), name);
    }

    static String value(final String kept, final boolean hideLiving)
    {
        return call(method(type("QuickReaction"), "value", String.class, boolean.class), kept, hideLiving);
    }

    static List<String> choices(final boolean hideLiving)
    {
        return call(method(type("QuickReaction"), "choices", boolean.class), hideLiving);
    }

    static boolean changes(final String reactions, final String emoji)
    {
        return call(method(type("QuickReaction"), "changes", String.class, String.class), reactions, emoji);
    }

    static boolean carried(final String emoji)
    {
        return call(method(type("QuickReaction"), "carried", String.class), emoji);
    }

    static boolean takes(final Message m, final boolean saved, final boolean choosing)
    {
        return call(method(type("QuickReaction"), "takes", Message.class, boolean.class, boolean.class), m, saved,
                    choosing);
    }

    static boolean takes(final GroupMessage gm, final boolean mayReact, final boolean choosing)
    {
        return call(method(type("QuickReaction"), "takes", GroupMessage.class, boolean.class, boolean.class), gm,
                    mayReact, choosing);
    }

    /** The part of a message the vectors name {@code word}. */
    static Object part(final String word)
    {
        final Class<?> parts = type("QuickReaction$Part");
        for (final Object part : parts.getEnumConstants())
        {
            try
            {
                final Field field = parts.getDeclaredField("word");
                field.setAccessible(true);
                if (word.equals(field.get(part)))
                {
                    return part;
                }
            }
            catch (ReflectiveOperationException e)
            {
                throw new AssertionError(e);
            }
        }
        throw new AssertionError("no part " + word);
    }

    static String wordOf(final Object part)
    {
        if (part == null)
        {
            return null;
        }
        try
        {
            final Field field = part.getClass().getDeclaredField("word");
            field.setAccessible(true);
            return (String) field.get(part);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    static boolean reacts(final String word, final boolean active)
    {
        return call(method(type("QuickReaction"), "reacts", type("QuickReaction$Part"), boolean.class), part(word),
                    active);
    }

    static boolean waits(final String word, final boolean active)
    {
        return call(method(type("QuickReaction"), "waits", type("QuickReaction$Part"), boolean.class), part(word),
                    active);
    }

    // ---- HelperMessageReaction ----

    static String toggledOwn(final String reactions, final String emoji)
    {
        return call(method(HelperMessageReaction.class, "toggledOwn", String.class, String.class), reactions, emoji);
    }

    // ---- AirQuickReaction ----

    /** The word of the part at the point of the row, null for none. */
    static String partAt(final ViewGroup row, final float x, final float y)
    {
        final Object hit = call(method(type("AirQuickReaction"), "partAt", ViewGroup.class, float.class, float.class),
                                row, x, y);
        if (hit == null)
        {
            return null;
        }
        try
        {
            final Field field = hit.getClass().getDeclaredField("part");
            field.setAccessible(true);
            return wordOf(field.get(hit));
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(e);
        }
    }

    static void attach(final View itemView, final String key, final Supplier<String> armed,
                       final Supplier<String> reactions, final Consumer<String> toggle)
    {
        call(method(type("AirQuickReaction"), "attach", View.class, String.class, Supplier.class, Supplier.class,
                    Consumer.class), itemView, key, armed, reactions, toggle);
    }

    static void attachDirect(final View itemView, final Message m)
    {
        call(method(type("AirQuickReaction"), "attachDirect", View.class, Message.class), itemView, m);
    }

    static void mark(final View view, final String word)
    {
        call(method(type("AirQuickReaction"), "mark", View.class, type("QuickReaction$Part")), view,
             (word == null) ? null : part(word));
    }

    static String actionLabel(final Context context, final String emoji, final String reactions)
    {
        return call(method(type("AirQuickReaction"), "actionLabel", Context.class, String.class, String.class),
                    context, emoji, reactions);
    }

    static void leaveOutLongOf(final View page)
    {
        call(method(AirReactionList.class, "leaveOutLongOf", View.class), page);
    }

    // ---- the ids of the app ----

    /** An id of the app by its name: R.id.{@code name}. */
    static int id(final String name)
    {
        try
        {
            return R.id.class.getField(name).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("there is no id " + name + " yet", e);
        }
    }

    static int string(final String name)
    {
        try
        {
            return R.string.class.getField(name).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("there is no string " + name + " yet", e);
        }
    }
}
