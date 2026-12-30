package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * KHANDAQ (SYS-01, docs/DESIGN-forward-multi.md section 7.1): SharedSources as its tests reach it, by name, so that
 * they build on the code before it and fail there, each with what is missing (red first).
 */
final class SharedSourcesApi
{
    private static final String PACKAGE = "com.zoffcc.applications.trifa.";

    private SharedSourcesApi()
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
    private static <T> T field(final Class<?> type, final Object target, final String name)
    {
        try
        {
            final Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(target);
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

    private static Class<?> sources()
    {
        return type("SharedSources");
    }

    static int maxHeld()
    {
        return SharedSourcesApi.<Integer>field(sources(), null, "MAX_HELD");
    }

    static long openTimeoutMs()
    {
        return SharedSourcesApi.<Long>field(sources(), null, "OPEN_TIMEOUT_MS");
    }

    static long keepMs()
    {
        return SharedSourcesApi.<Long>field(sources(), null, "KEEP_MS");
    }

    /** A new SharedSources.Preparation, as ShareActivity gets one from prepare. */
    static Object preparation()
    {
        try
        {
            final java.lang.reflect.Constructor<?> make = type("SharedSources$Preparation").getDeclaredConstructor();
            make.setAccessible(true);
            return make.newInstance();
        }
        catch (NoSuchMethodException | InstantiationException | IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
        catch (InvocationTargetException e)
        {
            throw new AssertionError(e.getCause());
        }
    }

    static void cancel(final Object preparation)
    {
        call(method(type("SharedSources$Preparation"), "cancel"), preparation);
    }

    static boolean awaitHanded(final Object preparation, final long timeoutMs)
    {
        return call(method(type("SharedSources$Preparation"), "awaitHanded", long.class), preparation, timeoutMs);
    }

    /** SharedSources.hold: returns its SharedSources.Prepared. */
    static Object hold(final Context context, final List<Uri> uris, final long timeoutMs, final Object preparation)
    {
        return call(method(sources(), "hold", Context.class, List.class, long.class,
                           type("SharedSources$Preparation")), null, context, uris, timeoutMs, preparation);
    }

    /**
     * SharedSources.prepare, its Sending a {@code sent} that gets the SharedSources.Prepared: returns the
     * SharedSources.Preparation.
     */
    static Object prepare(final Activity screen, final List<Uri> uris, final long timeoutMs,
                          final CharSequence notSent, final Consumer<Object> sent)
    {
        final Class<?> sending = type("SharedSources$Sending");
        return call(method(sources(), "prepare", Activity.class, List.class, long.class, CharSequence.class,
                           sending), null, screen, uris, timeoutMs, notSent, sending(sending, sent));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 60): SharedSources.prepare with {@code placeClosed}, the read
     * of whether the place its files go to is closed to us, asked off the main thread; as above otherwise.
     */
    static Object prepare(final Activity screen, final List<Uri> uris, final long timeoutMs,
                          final CharSequence notSent, final BooleanSupplier placeClosed, final Consumer<Object> sent)
    {
        final Class<?> sending = type("SharedSources$Sending");
        return call(method(sources(), "prepare", Activity.class, List.class, long.class, CharSequence.class,
                           BooleanSupplier.class, sending), null, screen, uris, timeoutMs, notSent, placeClosed,
                    sending(sending, sent));
    }

    /** A SharedSources.Sending that hands what it gets to {@code sent}. */
    private static Object sending(final Class<?> sending, final Consumer<Object> sent)
    {
        return Proxy.newProxyInstance(sending.getClassLoader(), new Class<?>[]{sending},
                                      (proxy, method, args) -> {
                                          if ("send".equals(method.getName()))
                                          {
                                              sent.accept(args[0]);
                                              return null;
                                          }
                                          if ("toString".equals(method.getName()))
                                          {
                                              return "sent";
                                          }
                                          return null;
                                      });
    }

    static List<Uri> uris(final Object prepared)
    {
        return field(type("SharedSources$Prepared"), prepared, "uris");
    }

    /** Whether the place of the files was read closed to us as they were opened (SharedSources.Prepared). */
    static boolean placeClosed(final Object prepared)
    {
        return SharedSourcesApi.<Boolean>field(type("SharedSources$Prepared"), prepared, "placeClosed");
    }

    static int failed(final Object prepared)
    {
        return SharedSourcesApi.<Integer>field(type("SharedSources$Prepared"), prepared, "failed");
    }

    static void release(final Object prepared)
    {
        call(method(type("SharedSources$Prepared"), "release"), prepared);
    }

    static int heldCount()
    {
        return call(method(sources(), "heldCount"), null);
    }

    /** Closes what a test left held; nothing on the code before SharedSources. */
    static void closeAllIfThere()
    {
        try
        {
            Class.forName(PACKAGE + "SharedSources");
        }
        catch (ClassNotFoundException e)
        {
            return;
        }
        call(method(sources(), "closeAll"), null);
    }
}
