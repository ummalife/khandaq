package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import androidx.annotation.NonNull;

/**
 * KHANDAQ (accessibility A-16, docs/CALL-SPEECH.md): what a screen reader hears from the state line of the call
 * screen (right_left_text_1). Its words, "Incoming call" or "Calling", gave way to the timer in silence, and only the
 * end was said, so a person who cannot see the screen did not learn that the call was answered (WCAG 4.1.3).
 * <p>
 * The moment the call is up on this screen (Callstate: answered and started, the state that puts the timer on the
 * line), the line says "Connected" once, through its own live region: for {@link #SAYING_MS} it is a polite live
 * region described as "Connected", the first change of it that tells its description goes out, and its other changes
 * in that time (the timer's ticks) are held back; then it is no live region and has no description again, and the
 * timer reads on it as before. The timer never speaks by itself, and a screen opened with the call already up says
 * nothing. Not View.announceForAccessibility, deprecated in API 36: services may ignore its events. Held back, as they
 * are, because TalkBack lets frequent changes of a live region through by default and drops a phrase said again only
 * within a second: the next tick would have been "Connected" once more. Nothing of it outlives the line in its window:
 * its end comes with the line's leaving the window, and with the screen's end. All of it runs on the main thread, as
 * the line's text does.
 */
final class CallStateSpeech
{
    /** How long the line is described as "Connected": past the first tick of the timer, which it holds back. */
    static final long SAYING_MS = 2000L;
    private static final int SAID = 1;

    private final TextView line;
    private final CharSequence connected;
    private final Gate gate = new Gate();
    private final Handler main = new Handler(Looper.getMainLooper(), this::handle);
    private boolean notUpShown = false;
    private boolean upShown = false;

    /**
     * @param line      the state line of the call screen
     * @param connected what it says the moment the call is up
     */
    CallStateSpeech(@NonNull final TextView line, @NonNull final CharSequence connected)
    {
        this.line = line;
        this.connected = connected;
        line.setAccessibilityDelegate(gate);
        line.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(@NonNull final View view)
            {
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull final View view)
            {
                end();
            }
        });
    }

    /**
     * Called each time the line shows the state of the call, before it shows it: up (the timer) or not yet (the
     * words). "Connected" is said as up follows not yet.
     */
    void state(final boolean up)
    {
        if (!up)
        {
            notUpShown = true;
            upShown = false;
            return;
        }
        if (upShown)
        {
            return;
        }
        upShown = true;
        if (notUpShown)
        {
            say();
        }
    }

    /** Whether the line is described as "Connected" now. */
    boolean saying()
    {
        return gate.holding;
    }

    /** Whether the end of "Connected" waits on the main thread. */
    boolean waiting()
    {
        return main.hasMessages(SAID);
    }

    /**
     * The end of "Connected", at its time, as the call ends or as the line goes: every change of the line told again.
     */
    void end()
    {
        main.removeMessages(SAID);
        if (!gate.holding)
        {
            return;
        }
        gate.holding = false;
        // No live region first: the description taken off after it is no change a screen reader speaks.
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        line.setContentDescription(null);
    }

    private void say()
    {
        end();
        gate.holding = true;
        gate.told = false;
        line.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        // The one change that goes out, whenever it is sent: the line described as "Connected".
        line.setContentDescription(connected);
        main.sendEmptyMessageDelayed(SAID, SAYING_MS);
    }

    private boolean handle(@NonNull final Message message)
    {
        if (message.what != SAID)
        {
            return false;
        }
        end();
        return true;
    }

    /**
     * The line's delegate: while it says "Connected", the changes of its content are held back, but the first that
     * tells its description. Known by what changed, not by when it comes: a framework that sends the change of a live
     * region later than the change itself (posted, or throttled with the next tick) still has "Connected" go out.
     */
    private static final class Gate extends View.AccessibilityDelegate
    {
        boolean holding = false;
        /** Whether the change that tells "Connected" went out in this time of holding. */
        boolean told = false;

        @Override
        public void sendAccessibilityEventUnchecked(@NonNull final View host, @NonNull final AccessibilityEvent event)
        {
            if (holding && (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED))
            {
                if (told || ((event.getContentChangeTypes()
                              & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) == 0))
                {
                    return;
                }
                told = true;
            }
            super.sendAccessibilityEventUnchecked(host, event);
        }
    }
}
