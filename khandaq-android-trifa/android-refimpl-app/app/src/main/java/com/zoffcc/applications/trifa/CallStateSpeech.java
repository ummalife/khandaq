package com.zoffcc.applications.trifa;

import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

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
 * the line's text does. The saying is {@link SpokenOnce}'s, the way every line of the app says a change once
 * (docs/SPOKEN.md section 4); this class knows when. It speaks with a lock up too, as the call screen comes over the
 * lock (docs/DESIGN-spaces.md 9.4), where every other line keeps quiet (7.1).
 * <p>
 * KHANDAQ (accessibility, APP-13 a3b; docs/SPOKEN.md section 4): while the call is up the timer runs on the line, read
 * once ({@link RunningLine}): TalkBack's focus on the line read each tick, as TalkBack reads every change of the text
 * of the element its focus stands on; it reads the time as its focus comes to the line, as VoiceOver does on iOS.
 * "Connected" goes out as before, and the words of the line when the call is not up, and "Call ended", are told as
 * changes of its text again.
 */
final class CallStateSpeech
{
    /** How long the line is described as "Connected": past the first tick of the timer, which it holds back. */
    static final long SAYING_MS = SpokenOnce.SAYING_MS;

    private final SpokenOnce spoken;
    /** The timer's run on the line (APP-13 a3b); null for a line with no parent of its own. */
    @Nullable
    private final RunningLine running;
    private final CharSequence connected;
    private boolean notUpShown = false;
    private boolean upShown = false;

    /**
     * @param line      the state line of the call screen
     * @param connected what it says the moment the call is up
     */
    CallStateSpeech(@NonNull final TextView line, @NonNull final CharSequence connected)
    {
        this.spoken = new SpokenOnce(line, true);
        final ViewParent parent = line.getParent();
        this.running = (parent instanceof ViewGroup) ? RunningLine.of((ViewGroup) parent, line) : null;
        this.connected = connected;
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
            stopTimer();
            return;
        }
        if (upShown)
        {
            return;
        }
        upShown = true;
        if (running != null)
        {
            running.start();
        }
        if (notUpShown)
        {
            spoken.say(connected);
        }
    }

    /** Whether the line is described as "Connected" now. */
    boolean saying()
    {
        return spoken.saying();
    }

    /** Whether the end of "Connected" waits on the main thread. */
    boolean waiting()
    {
        return spoken.waiting();
    }

    /**
     * The end of "Connected", and of the timer's run, as the call ends or as the line goes: every change of the line
     * told again.
     */
    void end()
    {
        spoken.end();
        stopTimer();
    }

    /** The timer's run ends: every change of the line is told again. */
    private void stopTimer()
    {
        if (running != null)
        {
            running.stop();
        }
    }
}
