package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;

/**
 * KHANDAQ (accessibility A-56, level 3, 27.12.2026; docs/SPOKEN.md section 4): a line whose words run, as the clock
 * of a wait of the PIN, which puts the time left on its line each second, read once, with what they say then.
 * <p>
 * Such a line said its words once (AirUi.sayOnLine, SpokenOnce) and then was read again at each change TalkBack let
 * through while its focus stood on the line: TalkBack reads every change of the text of the element its focus stands
 * on, live region or not. On a screen that comes, TalkBack's first focus of it, about half a second after its window,
 * could also go to the line and read the words the line had just said itself.
 * <p>
 * While the line runs ({@link #start} to {@link #stop}), a change of its content goes out as a change of no kind:
 * TalkBack takes the line as it is then, and reads it whenever its focus comes to it, but nothing at the change. The
 * words the line says itself (SpokenOnce, which describes it as them for a moment) go out as they are. Its words at
 * the start are said at once on a screen in front for a while ({@link #settled}); on a screen that comes they are
 * only shown, and owed ({@link #owe}): said once TalkBack's first focus of it is past, unless that focus came to the
 * line and read them.
 * <p>
 * The way, for a line of AirUi.sayOnLine:
 * <ul>
 * <li>made: {@code running = RunningLine.of(parent, line)}, with the line's own parent, which has no accessibility
 * delegate of its own: this one is its delegate from then on;</li>
 * <li>its start: {@code running.start()}; then, if {@code running.settled()}, its words said on the line as before,
 * else shown there with nothing said (AirStepKit.showHint) and {@code running.owe(...)} with what says them;</li>
 * <li>each change: the line's text, as before;</li>
 * <li>its end: {@code running.stop()}, before the line says or shows anything else.</li>
 * </ul>
 * Nothing of it outlives the line in its window: a line taken out of its window owes nothing. All of it runs on the
 * main thread.
 */
final class RunningLine
{
    /**
     * How long a screen is in front before it is no screen that comes: TalkBack gives a screen that comes its first
     * focus about half a second after its window (492 ms in its log on Android 16). The words owed to a screen that
     * comes are said then too, as long after its window as SpokenOnce says words for.
     */
    static final long COMING_MS = SpokenOnce.SAYING_MS;

    private final TextView line;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable due = this::due;
    private final ViewTreeObserver.OnWindowFocusChangeListener windowFocus = this::windowFocus;
    /** Whether the line runs: from {@link #start} to {@link #stop}. */
    private boolean running = false;
    /** Whether TalkBack's focus came to the line since its start. */
    private boolean readByFocus = false;
    /** What says the line's words once the first focus of a screen that comes is past, while they are owed. */
    @Nullable
    private Runnable owed = null;
    /** When the line's window came in front (SystemClock.uptimeMillis), 0 while it is not in front. */
    private long inFrontSince = 0L;

    private RunningLine(@NonNull final TextView line)
    {
        this.line = line;
    }

    /**
     * A running line for {@code line}, whose parent is {@code parent}: the parent's accessibility delegate from now on,
     * which tells it each change of the line as it goes out. {@code parent} has no delegate of its own (the plain one
     * ViewCompat gives a view for its properties on Android 8 is kept in this one, which keeps them).
     */
    @NonNull
    static RunningLine of(@NonNull final ViewGroup parent, @NonNull final TextView line)
    {
        if (line.getParent() != parent)
        {
            throw new IllegalArgumentException("the line is not a child of the parent");
        }
        final RunningLine running = new RunningLine(line);
        ViewCompat.setAccessibilityDelegate(parent, running.new Parent());
        line.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(@NonNull final View view)
            {
                running.attached();
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull final View view)
            {
                running.detached();
            }
        });
        if (line.isAttachedToWindow())
        {
            running.attached();
        }
        return running;
    }

    /** The start of the running words: no change of the line is read from now, but the words it says itself. */
    void start()
    {
        main.removeCallbacks(due);
        owed = null;
        readByFocus = false;
        running = true;
    }

    /** The end of the running words: every change of the line is told as before, and nothing is owed. */
    void stop()
    {
        main.removeCallbacks(due);
        owed = null;
        running = false;
    }

    /**
     * Whether the line's window has been in front for {@link #COMING_MS}: a screen whose first focus is past, where
     * the words of the start are said at once.
     */
    boolean settled()
    {
        return (inFrontSince != 0L) && line.hasWindowFocus()
               && ((SystemClock.uptimeMillis() - inFrontSince) >= COMING_MS);
    }

    /**
     * The words of the start owed to a screen that comes: {@code say} runs once its window has been in front for
     * {@link #COMING_MS}, if the line still runs and TalkBack's focus neither came to it since its start nor stands on
     * it. While the window is not in front, the time waits for it. Once at most; {@link #start} and {@link #stop}
     * drop it.
     */
    void owe(@NonNull final Runnable say)
    {
        owed = say;
        schedule();
    }

    private void schedule()
    {
        main.removeCallbacks(due);
        if ((owed != null) && (inFrontSince != 0L))
        {
            main.postAtTime(due, inFrontSince + COMING_MS);
        }
    }

    private void due()
    {
        final Runnable say = owed;
        if ((say == null) || !line.hasWindowFocus())
        {
            // Its window went: the time waits for it to come back.
            return;
        }
        owed = null;
        if (running && !readByFocus && !AirFocusKeep.spokenOn(line))
        {
            say.run();
        }
    }

    private void windowFocus(final boolean hasFocus)
    {
        inFrontSince = hasFocus ? SystemClock.uptimeMillis() : 0L;
        schedule();
    }

    private void attached()
    {
        line.getViewTreeObserver().addOnWindowFocusChangeListener(windowFocus);
        // A window already in front when the line comes into it is no screen that comes.
        inFrontSince = line.hasWindowFocus() ? (SystemClock.uptimeMillis() - COMING_MS) : 0L;
        schedule();
    }

    private void detached()
    {
        final ViewTreeObserver observer = line.getViewTreeObserver();
        if (observer.isAlive())
        {
            observer.removeOnWindowFocusChangeListener(windowFocus);
        }
        main.removeCallbacks(due);
        owed = null;
        inFrontSince = 0L;
    }

    /**
     * The parent's delegate: while the line runs, a change of its content goes out as a change of no kind, but one
     * that tells the words the line says itself (described as them); TalkBack's focus coming to the line is noted.
     * The event is not sent yet, so it can still be changed.
     */
    private final class Parent extends AccessibilityDelegateCompat
    {
        @Override
        public boolean onRequestSendAccessibilityEvent(@NonNull final ViewGroup host, @NonNull final View child,
                                                       @NonNull final AccessibilityEvent event)
        {
            if (running && (child == line))
            {
                if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                {
                    readByFocus = true;
                }
                else if ((event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                         && (line.getContentDescription() == null))
                {
                    event.setContentChangeTypes(AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);
                }
            }
            return super.onRequestSendAccessibilityEvent(host, child, event);
        }
    }
}
