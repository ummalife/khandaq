package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): ShareTold, AirSheet.closesThen and what follows what a
 * forward came to, as their tests reach them, by name, so that they build on the code before them and fail there, each
 * with what is missing (red first).
 */
final class ShareToldApi
{
    private static final String PACKAGE = "com.zoffcc.applications.trifa.";

    /** What a share screen does for ShareTold (ShareTold.Screen). */
    interface Does
    {
        void list();

        void tell(String words, Runnable closed);

        void close();
    }

    /** A send read, as it goes from {@code where} (ShareTold.Send): the words of the sheet that stands, or null. */
    interface Sends
    {
        String send(Context where, Runnable done);
    }

    private ShareToldApi()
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
            throw new AssertionError(type.getSimpleName() + " has no " + name + " of these yet", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T call(final Method method, final Object target, final Object... args)
    {
        try
        {
            return (T) method.invoke(target, args);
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

    @SuppressWarnings("unchecked")
    private static <T> T field(final Class<?> type, final String name)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(null);
        }
        catch (NoSuchFieldException e)
        {
            throw new AssertionError(type.getSimpleName() + " has no " + name + " yet", e);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    /** Object's own methods of a proxy: itself, as any object is. */
    private static Object own(final Object self, final Method method, final Object[] args)
    {
        switch (method.getName())
        {
            case "equals":
                return self == args[0];
            case "hashCode":
                return System.identityHashCode(self);
            case "toString":
                return "ShareToldApi." + method.getDeclaringClass().getSimpleName();
            default:
                throw new UnsupportedOperationException(method.getName());
        }
    }

    private static Class<?> shareTold()
    {
        return type("ShareTold");
    }

    /** A new ShareTold of {@code screen}, which does what {@code does} does, as ShareActivity makes its own. */
    static Object made(final Activity screen, final Does does)
    {
        final Class<?> face = type("ShareTold$Screen");
        final InvocationHandler doing = (self, method, args) -> {
            switch (method.getName())
            {
                case "list":
                    does.list();
                    return null;
                case "tell":
                    does.tell((String) args[0], (Runnable) args[1]);
                    return null;
                case "close":
                    does.close();
                    return null;
                default:
                    return own(self, method, args);
            }
        };
        final Object proxy = Proxy.newProxyInstance(face.getClassLoader(), new Class<?>[]{face}, doing);
        try
        {
            final Constructor<?> make = shareTold().getDeclaredConstructor(Activity.class, face);
            make.setAccessible(true);
            return make.newInstance(screen, proxy);
        }
        catch (NoSuchMethodException | InstantiationException | IllegalAccessException e)
        {
            throw new AssertionError("ShareTold has no (Activity, Screen) yet", e);
        }
        catch (InvocationTargetException e)
        {
            throw new AssertionError(e.getCause());
        }
    }

    static void takeUp(final Object told, final Bundle saved)
    {
        call(method(shareTold(), "takeUp", Bundle.class), told, saved);
    }

    static void save(final Object told, final Bundle out)
    {
        call(method(shareTold(), "save", Bundle.class), told, out);
    }

    static void gone(final Object told)
    {
        call(method(shareTold(), "gone"), told);
    }

    static String reads(final Object told)
    {
        return call(method(shareTold(), "reads"), told);
    }

    /** ShareTold.landed of the send {@code mark}, which goes as {@code sends} sends; null for nothing to send. */
    static void landed(final String mark, final Context app, final Sends sends)
    {
        final Class<?> face = type("ShareTold$Send");
        final InvocationHandler sending = (self, method, args) -> "send".equals(method.getName())
                                                                  ? sends.send((Context) args[0], (Runnable) args[1])
                                                                  : own(self, method, args);
        final Object send = (sends == null) ? null
                                            : Proxy.newProxyInstance(face.getClassLoader(), new Class<?>[]{face}, sending);
        call(method(shareTold(), "landed", String.class, Context.class, face), null, mark, app, send);
    }

    /** The sends still read, gone as they go with a process that ends. */
    static void readingLost()
    {
        ShareToldApi.<Set<?>>field(shareTold(), "reading").clear();
    }

    static void closesThen(final Dialog dialog, final Runnable closed)
    {
        call(method(AirSheet.class, "closesThen", Dialog.class, Runnable.class), null, dialog, closed);
    }

    /** AirForwardPicker.told with what follows it: the words of the sheet that stands, or null. */
    static String told(final Context context, final AirForwardTargets.Result result,
                       final Map<String, AirForwardTargets.Chat> chats, final Runnable done)
    {
        return call(method(AirForwardPicker.class, "told", Context.class, AirForwardTargets.Result.class, Map.class,
                           Runnable.class), null, context, result, chats, done);
    }
}
