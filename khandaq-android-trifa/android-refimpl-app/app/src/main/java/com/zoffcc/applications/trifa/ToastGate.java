package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): what a toast says waits while a lock is up, as on iOS. A system toast
 * lies over every window, the PIN's too, and TalkBack hears its words even where the keyguard hides its window. So a
 * toast shows only while no lock is up or due (AppLockHelper.isLockDue), no lock's screen is started (PinActivity,
 * and CheckPasswordActivity, the page of a lock without a PIN, which isLockDue does not count) and the phone is not
 * locked: {@link #holdsWords}, which the in-app band and the chat's speech ask too (AirBand, AirChatSpeech). Under a
 * lock its words wait, in this process's memory only, and come once, as the next screen of ours comes back with no
 * lock up, if they are still to the point: a toast kept for its own life only if it would still show then (as an iOS
 * toast still on the screen says its words once the lock goes), one kept until the lock goes within
 * {@link #UNTIL_UNLOCK_MS} of when it came, and while its own check says so. The same words wait once; at most
 * {@link #HELD_MAX} wait, the newest. A space of its own runs in a process of its own (SpaceKeeper.restart), so nothing
 * waits across spaces. Main thread.
 *
 * <p>So do the words a screen of ours shows or says by itself ({@link #later}, {@link #say}): a line under a
 * field, a snackbar, a sheet, an announcement. A screen can still say them as a page of a lock comes over it, until it
 * stops: a page of a lock counts from its start.
 */
final class ToastGate
{
    private static final String TAG = "ToastGate";

    /** How long words kept until the lock goes stay to the point, from when they came. */
    static final long UNTIL_UNLOCK_MS = 10L * 60L * 1000L;
    /** At most this many words wait for a lock to go, toasts and what a screen says: the newest. */
    static final int HELD_MAX = 3;
    /** How long the system shows a short and a long toast. */
    static final long SHORT_MS = 2000L;
    static final long LONG_MS = 3500L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The words waiting for a lock to go, toasts and what a screen says, the oldest first. Main thread. */
    static final List<Held> HELD = new ArrayList<>();
    /** How many screens of a lock are started now. Main thread. */
    static int lockScreens = 0;

    private ToastGate()
    {
    }

    /** How long a toast's words stay to the point while a lock holds them. */
    static final class Keep
    {
        /** As long as the toast itself shows: after the lock, only if it would still be on the screen. */
        static final Keep LIFE = new Keep(-1L, null);
        /** Until the lock goes, at most {@link #UNTIL_UNLOCK_MS}. */
        static final Keep UNTIL_UNLOCK = new Keep(UNTIL_UNLOCK_MS, null);

        /** How long after it came the toast stays to the point; below 0, its own life. */
        final long forMs;
        /** Whether it still is, asked as the lock goes; null for always. */
        @Nullable
        final BooleanSupplier still;

        private Keep(final long forMs, @Nullable final BooleanSupplier still)
        {
            this.forMs = forMs;
            this.still = still;
        }

        /** Until the lock goes, at most {@code forMs} from when the toast came, and only while {@code still} says so. */
        static Keep untilUnlock(final long forMs, @Nullable final BooleanSupplier still)
        {
            return new Keep(forMs, still);
        }
    }

    /** A toast, or what a screen of ours says by itself (ToastGate.later), waiting for a lock to go. */
    static final class Held
    {
        final Context context;
        final CharSequence words;
        final int length;
        final int cancelAfterMs;
        /** SystemClock.elapsedRealtime() when it came. */
        final long cameAt;
        final long forMs;
        @Nullable
        final BooleanSupplier still;
        /** What shows or says the words of a screen once the lock goes; null for a toast. */
        @Nullable
        final Runnable said;

        Held(final Context context, final CharSequence words, final int length, final int cancelAfterMs,
             final long cameAt, final long forMs, @Nullable final BooleanSupplier still)
        {
            this(context, words, length, cancelAfterMs, cameAt, forMs, still, null);
        }

        Held(final Context context, final CharSequence words, final int length, final int cancelAfterMs,
             final long cameAt, final long forMs, @Nullable final BooleanSupplier still, @Nullable final Runnable said)
        {
            this.context = context;
            this.words = words;
            this.length = length;
            this.cancelAfterMs = cancelAfterMs;
            this.cameAt = cameAt;
            this.forMs = forMs;
            this.still = still;
            this.said = said;
        }
    }

    /** {@code words} as a toast of {@code length} (Toast.LENGTH_SHORT or LENGTH_LONG): now, or once the lock goes. */
    static void show(@Nullable final Context context, @Nullable final CharSequence words, final int length,
                     @NonNull final Keep keep)
    {
        showFor(context, words, length, 0, keep);
    }

    /**
     * {@link #show}, the toast taken back after {@code cancelAfterMs} when that is above 0. From any thread: it is
     * shown or held on the main thread. With no context (a screen gone) or no words there is nothing to show.
     */
    static void showFor(@Nullable final Context context, @Nullable final CharSequence words, final int length,
                        final int cancelAfterMs, @NonNull final Keep keep)
    {
        if ((context == null) || (words == null))
        {
            return;
        }
        if (Looper.myLooper() != Looper.getMainLooper())
        {
            MAIN.post(() -> showFor(context, words, length, cancelAfterMs, keep));
            return;
        }
        if (holdsWords(context))
        {
            hold(context, words, length, cancelAfterMs, keep, null);
            return;
        }
        put(context, words, length, cancelAfterMs);
    }

    /**
     * What a screen of ours tells TalkBack by itself from {@code source} (View.announceForAccessibility), not as the
     * answer to a touch of the person's: at once while no lock holds words, and on a lock's own page
     * ({@link #onLockPage}); else once a screen of ours is back with none ({@link #release}), within
     * {@link #UNTIL_UNLOCK_MS}, and only if the source is on the screen then. Main thread.
     */
    @SuppressWarnings("deprecation")
    static void say(@Nullable final View source, @Nullable final CharSequence words)
    {
        if ((source == null) || TextUtils.isEmpty(words))
        {
            return;
        }
        final Runnable said = () -> source.announceForAccessibility(words);
        if (onLockPage(source))
        {
            said.run();
            return;
        }
        later(source.getContext(), words, Keep.untilUnlock(UNTIL_UNLOCK_MS, () -> onScreen(source)), said);
    }

    /**
     * What a screen of ours shows or says of {@code words} by itself ({@code said}): a line under a field, a snackbar,
     * a sheet, an announcement. It runs at once while no lock holds words; else it waits with the toasts (the same
     * words once, {@link #HELD_MAX} at most) and runs once a screen of ours is back with no lock up ({@link #release}),
     * right after that screen shows, while {@code keep} says its words are still to the point. From any thread: run or
     * held on the main thread.
     */
    static void later(@NonNull final Context context, @NonNull final CharSequence words, @NonNull final Keep keep,
                      @NonNull final Runnable said)
    {
        if (Looper.myLooper() != Looper.getMainLooper())
        {
            MAIN.post(() -> later(context, words, keep, said));
            return;
        }
        if (holdsWords(context))
        {
            hold(context, words, 0, 0, keep, said);
            return;
        }
        said.run();
    }

    /**
     * {@code view} is on a lock's own page (PinActivity, CheckPasswordActivity): its words are the lock's, said with
     * the lock up (SpokenOnce, AirUi.sayOnLine).
     */
    static boolean onLockPage(@NonNull final View view)
    {
        return isLockScreen(AirSheet.activityOf(view.getContext()));
    }

    /** {@code view} is on the screen: in its window, which shows, and shown itself, as every view around it. */
    static boolean onScreen(@NonNull final View view)
    {
        return view.isAttachedToWindow() && view.isShown();
    }

    /**
     * Whether words wait now: a lock is up or due, a lock's screen is started (from its start, while the screen under
     * it still runs until it stops), or the phone is locked. The in-app band (AirBand.isLocked) and the chat's speech
     * (AirChatSpeech.open) ask it too.
     */
    static boolean holdsWords(@NonNull final Context context)
    {
        if (AppLockHelper.isLockDue(context) || lockScreens > 0)
        {
            return true;
        }
        final KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    /** The screens of a lock: the PIN's, and the profile's password of a lock without a PIN. */
    static boolean isLockScreen(@Nullable final Activity a)
    {
        return (a instanceof PinActivity) || (a instanceof CheckPasswordActivity);
    }

    /** How long a toast shows: the system's short or long time, or less where it is taken back sooner. */
    static long lifeMs(final int length, final int cancelAfterMs)
    {
        final long shown = (length == Toast.LENGTH_LONG) ? LONG_MS : SHORT_MS;
        return (cancelAfterMs > 0) ? Math.min(shown, cancelAfterMs) : shown;
    }

    private static void hold(final Context context, final CharSequence words, final int length,
                             final int cancelAfterMs, final Keep keep, @Nullable final Runnable said)
    {
        final Context app = (context.getApplicationContext() != null) ? context.getApplicationContext() : context;
        final long forMs = (keep.forMs >= 0) ? keep.forMs : lifeMs(length, cancelAfterMs);
        queue(new Held(app, words, length, cancelAfterMs, SystemClock.elapsedRealtime(), forMs, keep.still, said));
    }

    /** {@code held} waits for the lock to go: the same words wait once, the newest; at most HELD_MAX wait. */
    private static void queue(final Held held)
    {
        final String text = held.words.toString();
        for (int i = HELD.size() - 1; i >= 0; i--)
        {
            if (HELD.get(i).words.toString().equals(text))
            {
                HELD.remove(i);
            }
        }
        HELD.add(held);
        while (HELD.size() > HELD_MAX)
        {
            HELD.remove(0);
        }
    }

    /**
     * A screen of ours is back: with no lock up any more, the words held come once each, those still to the point,
     * in the order they came. A toast shows at once; what a screen says comes right after the screen shows (a screen
     * back from under a lock shows only once its resume is over), if no lock came back meanwhile. Main thread.
     */
    static void release(@NonNull final Context context)
    {
        if (HELD.isEmpty() || holdsWords(context))
        {
            return;
        }
        final List<Held> due = new ArrayList<>(HELD);
        HELD.clear();
        final long now = SystemClock.elapsedRealtime();
        for (final Held held : due)
        {
            if (now - held.cameAt > held.forMs)
            {
                continue;
            }
            if (held.said == null)
            {
                if (stillToThePoint(held))
                {
                    put(held.context, held.words, held.length, held.cancelAfterMs);
                }
                continue;
            }
            MAIN.post(() -> {
                if (holdsWords(held.context))
                {
                    // A lock came back before the screen showed: the words wait for it to go, as they came.
                    queue(held);
                    return;
                }
                if (stillToThePoint(held))
                {
                    run(held.said);
                }
            });
        }
    }

    private static void run(final Runnable said)
    {
        try
        {
            said.run();
        }
        catch (Exception e)
        {
            Log.i(TAG, "said:" + e.getClass().getSimpleName());
        }
    }

    private static boolean stillToThePoint(final Held held)
    {
        if (held.still == null)
        {
            return true;
        }
        try
        {
            return held.still.getAsBoolean();
        }
        catch (Exception e)
        {
            Log.i(TAG, "still:" + e.getClass().getSimpleName());
            return false;
        }
    }

    private static void put(final Context context, final CharSequence words, final int length,
                            final int cancelAfterMs)
    {
        try
        {
            final Toast toast = Toast.makeText(context, words, length);
            toast.show();
            if (cancelAfterMs > 0)
            {
                MAIN.postDelayed(toast::cancel, cancelAfterMs);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "put:" + e.getClass().getSimpleName());
        }
    }

    /**
     * The screens of a lock counted as they start and stop, and the words held let go as a screen of ours comes back,
     * or as the last page of a lock stops with a screen of ours open, the one it went from, which came back before it
     * stopped (MainApplication, after AppLockHelper.register: a screen whose start raised the PIN finds the gate up,
     * and a page that stops is no longer counted among the screens of ours open).
     */
    static void register(@NonNull final Application app)
    {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks()
        {
            @Override
            public void onActivityStarted(@NonNull final Activity a)
            {
                if (isLockScreen(a))
                {
                    lockScreens++;
                }
            }

            @Override
            public void onActivityStopped(@NonNull final Activity a)
            {
                if (isLockScreen(a) && (lockScreens > 0))
                {
                    lockScreens--;
                    // The screen a lock's page goes from is back before the page stops (its resume comes first): the
                    // words held come now, while a screen of ours is open, not with the next screen.
                    if ((lockScreens == 0) && AppLockHelper.screenOpen())
                    {
                        release(a);
                    }
                }
            }

            @Override
            public void onActivityResumed(@NonNull final Activity a)
            {
                release(a);
            }

            @Override
            public void onActivityCreated(@NonNull final Activity a, @Nullable final Bundle b)
            {
            }

            @Override
            public void onActivityPaused(@NonNull final Activity a)
            {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull final Activity a, @NonNull final Bundle b)
            {
            }

            @Override
            public void onActivityDestroyed(@NonNull final Activity a)
            {
            }
        });
    }
}
