package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (04.12.2026): the work of a start screen that calls the Android Keystore or reads the profile's files, on a
 * thread of its own: on a busy device the main thread was still in it when the start of the app ran out ("failed to
 * complete startup"). Its answer comes back on the main thread to a screen that still stands; one that is finishing
 * or was destroyed meanwhile (Back, a rotation) does not get it, and the thread holds it by a weak reference only.
 */
final class OffMainStart
{
    private static final String TAG = "trifa.OffMainStart";

    /** The work, on its thread. It must not touch the screen: it is given the application only. */
    interface Work<T>
    {
        @Nullable
        T run() throws Exception;
    }

    /** What the screen does with the answer, on the main thread. */
    interface Answer<S extends Activity, T>
    {
        void take(S screen, @Nullable T result);
    }

    private OffMainStart()
    {
    }

    /** Runs work on a thread named name, then answer on the main thread if screen still stands; null if work threw. */
    static <S extends Activity, T> void run(final S screen, final String name, final Work<T> work,
                                            final Answer<S, T> answer)
    {
        final WeakReference<S> held = new WeakReference<>(screen);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            T result = null;
            try
            {
                result = work.run();
            }
            catch (Exception e)
            {
                Log.i(TAG, name + ":EE:" + e.getMessage());
            }
            final T done = result;
            main.post(() -> {
                final S still = held.get();
                if (stands(still))
                {
                    answer.take(still, done);
                }
                else
                {
                    Log.i(TAG, name + ": the screen went before the answer came");
                }
            });
        }, name).start();
    }

    /** Whether a screen can still take an answer: there, not finishing, not destroyed. */
    static boolean stands(@Nullable final Activity screen)
    {
        return (screen != null) && !screen.isFinishing() && !screen.isDestroyed();
    }
}
