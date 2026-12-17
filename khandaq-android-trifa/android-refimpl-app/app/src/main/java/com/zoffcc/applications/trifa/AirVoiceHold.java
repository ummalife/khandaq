package com.zoffcc.applications.trifa;

import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.core.view.ViewCompat;

import org.khandaq.messenger.R;

import java.util.Collections;

/**
 * KHANDAQ (UX-1, 02.12.2026): the microphone of the field, one gesture in a person's and in a group's
 * conversation (design, "Recording"). A recording starts once the finger has held 250 ms, as the long press of iOS
 * begins at 0.25 s. KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 1): lifted before that without moving, the press
 * was a tap, and the tap switches the button between the microphone and the camera (CircleButton); it no longer
 * records hands-free, which the slide up and the screen reader's double tap still do. Held longer and lifted, the
 * recording is sent, or dropped with the hint when it is shorter than 0.7 s. Slid 90 dp toward the
 * start edge, the left one or, in a right-to-left interface, the right one, it is cancelled; slid 80 dp up, it
 * is locked, the axis the finger went further along winning, as on iOS. The thresholds are in dp, never in
 * pixels: the 220 and 180 pixels before asked a finger for 55 dp on one phone and 110 on another, and the
 * cancel was always to the left. A group used to record by a tap only and a person's chat by the hold only.
 *
 * A press that starts no recording of ours goes on to the click of the button: the words of the field to send,
 * or a recording that runs already, which the click sends.
 *
 * The microphone stands at the end edge of the screen, in the strip where a slide toward the middle is the system's
 * Back when the phone navigates by gestures (Android 10 and later). There the slide that cancels a recording closed
 * the chat, and the system took the press (Android 16, emulator, 02.12.2026). The bounds of the button are kept from
 * the system's gestures; Back stays everywhere else along the edge.
 */
final class AirVoiceHold implements View.OnTouchListener
{
    /** A press shorter than this is a tap, and a recording starts once a press is this long: as iOS's long press. */
    static final long TAP_MS = 250L;
    /** A held recording shorter than this is dropped, with the hint, as on iOS. */
    static final long SHORTEST_MS = 700L;
    /** The slide toward the start edge that cancels, as the 90 points of iOS. */
    static final float CANCEL_DP = 90f;
    /** The slide up that locks, as the 80 points of iOS. */
    static final float LOCK_DP = 80f;

    /** What a conversation does with its recording; every call on the main thread. */
    interface Recorder
    {
        /** Whether the button sends the words of the field now. */
        boolean sendsWords();

        /** Whether a recording runs, or is ending: the button starts none then. */
        boolean busy();

        /** Starts a recording: false when none starts, the microphone not allowed yet. */
        boolean start();

        /** The recording goes on hands-free; the buttons of the recording bar end it. */
        void lock();

        /** Ends the recording and sends it, or keeps one the thread has not begun from beginning. */
        void send();

        /** Ends the recording and drops it, or keeps one the thread has not begun from beginning. */
        void drop();

        /** KHANDAQ (task 26): a tap, which switches the button between the microphone and the camera. */
        default void tap(final View v)
        {
        }

        /** Says a hint over the chat: a short toast. */
        default void hint(final View v, final int text)
        {
            HelperGeneric.display_toast_with_context(v.getContext(), v.getContext().getString(text), false, 0);
        }
    }

    /** What the finger did, as far as the recording goes. */
    enum Step
    {
        /** Nothing yet: the finger holds where it went down, or near. */
        HOLD,
        /** Slid toward the start edge: dropped. */
        CANCEL,
        /** Slid up: hands-free. */
        LOCK,
        /** Lifted within 250 ms without moving: no recording; the button switches (task 26). */
        TAP,
        /** Lifted after the hold: sent. */
        SEND,
        /** Lifted before 0.7 s of the hold: dropped, with the hint. */
        TOO_SHORT,
    }

    private final Recorder recorder;
    /** The press went down on a button of ours: its events are not the click's. */
    private boolean ours = false;
    /** This press has asked for its recording (at 250 ms). */
    private boolean started = false;
    /** A recording of this press runs, and no step has ended it yet. */
    private boolean held = false;
    /** The finger has not moved past the slop: lifted before 250 ms, the press is a tap. */
    private boolean still = true;
    private float downX = 0f;
    private float downY = 0f;
    /** The view the press went down on, while the start at 250 ms waits for it. */
    private View pressed;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable startAfterHold = () -> {
        if (ours && pressed != null)
        {
            begin();
        }
    };

    AirVoiceHold(final Recorder recorder)
    {
        this.recorder = recorder;
    }

    /**
     * Puts the gesture on the microphone of a conversation, and keeps the system's Back off the button. The gesture is
     * returned for the recording bar's Lock ({@link #lock}).
     */
    static AirVoiceHold attach(final View button, final Recorder recorder)
    {
        final AirVoiceHold hold = new AirVoiceHold(recorder);
        button.setOnTouchListener(hold);
        button.addOnLayoutChangeListener(
                (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> keepFromSystemGestures(v));
        keepFromSystemGestures(button);
        return hold;
    }

    /**
     * KHANDAQ (redesign v2, C04): the recording bar's Lock, tapped while the microphone is held: what the slide up does
     * (Step.LOCK), so that lifting the finger then sends nothing and the recording goes on hands-free. Nothing when no
     * recording of a press is held.
     */
    void lock(final View button)
    {
        if (held)
        {
            take(button, Step.LOCK);
        }
    }

    /** The whole button, in its own coordinates: a press there is the button's, never the system's Back. */
    static void keepFromSystemGestures(final View button)
    {
        ViewCompat.setSystemGestureExclusionRects(
                button, Collections.singletonList(new Rect(0, 0, button.getWidth(), button.getHeight())));
    }

    /** What a slide of dx, dy pixels from where the finger went down does, right and down positive. */
    static Step slide(final float dx, final float dy, final float density, final boolean rightToLeft)
    {
        final float up = -dy;
        if (up > LOCK_DP * density && up > Math.abs(dx))
        {
            return Step.LOCK;
        }
        return cancels(dx, density, rightToLeft) ? Step.CANCEL : Step.HOLD;
    }

    /** Whether dx pixels went past the threshold toward the start edge: the swipe on the recording bar as well. */
    static boolean cancels(final float dx, final float density, final boolean rightToLeft)
    {
        final float towardStart = rightToLeft ? dx : -dx;
        return towardStart > CANCEL_DP * density;
    }

    /** What lifting the finger after pressedMs does, when no slide has ended the gesture. */
    static Step lift(final long pressedMs)
    {
        if (pressedMs < TAP_MS)
        {
            return Step.TAP;
        }
        return pressedMs < SHORTEST_MS ? Step.TOO_SHORT : Step.SEND;
    }

    static boolean rightToLeft(final View v)
    {
        return v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
    }

    @Override
    public boolean onTouch(final View v, final MotionEvent ev)
    {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN)
        {
            held = false;
            started = false;
            still = true;
            ours = !recorder.sendsWords() && !recorder.busy();
            if (!ours)
            {
                return false;
            }
            downX = ev.getRawX();
            downY = ev.getRawY();
            // Nothing records yet: a tap within 250 ms switches the button, a hold records.
            pressed = v;
            main.removeCallbacks(startAfterHold);
            main.postDelayed(startAfterHold, TAP_MS);
            return true;
        }
        if (!ours)
        {
            return false;
        }
        final long pressedMs = ev.getEventTime() - ev.getDownTime();
        switch (action)
        {
            case MotionEvent.ACTION_MOVE:
                if (!started)
                {
                    if (Math.hypot(ev.getRawX() - downX, ev.getRawY() - downY)
                        > ViewConfiguration.get(v.getContext()).getScaledTouchSlop())
                    {
                        still = false;
                    }
                    if (pressedMs >= TAP_MS)
                    {
                        begin();
                    }
                }
                if (held)
                {
                    take(v, slide(ev.getRawX() - downX, ev.getRawY() - downY,
                                  v.getResources().getDisplayMetrics().density, rightToLeft(v)));
                }
                return true;
            case MotionEvent.ACTION_UP:
                main.removeCallbacks(startAfterHold);
                if (!started && pressedMs < TAP_MS)
                {
                    if (still)
                    {
                        take(v, Step.TAP);
                    }
                    release();
                    return true;
                }
                begin();
                if (held)
                {
                    take(v, lift(pressedMs));
                }
                release();
                return true;
            case MotionEvent.ACTION_CANCEL:
                main.removeCallbacks(startAfterHold);
                // The system took the press, a call or a dialog over the chat: dropped, as on iOS.
                if (held)
                {
                    held = false;
                    recorder.drop();
                }
                release();
                return true;
            default:
                return true;
        }
    }

    /** The recording of this press starts, once: at 250 ms, or at the first event after them. */
    private void begin()
    {
        if (started)
        {
            return;
        }
        started = true;
        held = recorder.start();
    }

    private void release()
    {
        ours = false;
        pressed = null;
    }

    private void take(final View v, final Step step)
    {
        switch (step)
        {
            case LOCK:
                recorder.lock();
                recorder.hint(v, R.string.voice_recording_locked);
                break;
            case TAP:
                recorder.tap(v);
                break;
            case CANCEL:
                recorder.drop();
                recorder.hint(v, R.string.voice_recording_cancel);
                break;
            case TOO_SHORT:
                recorder.drop();
                recorder.hint(v, R.string.voice_recording_too_short);
                break;
            case SEND:
                recorder.send();
                break;
            default:
                return;
        }
        held = false;
    }
}
