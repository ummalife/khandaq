package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;

import androidx.annotation.NonNull;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4): words a screen reader hears once, from the element that shows
 * them, in place of View.announceForAccessibility, deprecated in API 36: services may ignore its events.
 * <p>
 * {@link #say} makes the view, for {@link #SAYING_MS}, a polite live region described as the words: the first change of
 * it that tells this description goes out, and its other changes in that time are held back; then it is no live region
 * and has no description again, and reads as it shows. A screen reader reads a change of a live region a moment after
 * it comes, from the view as it is then, so the time covers that moment, and the words are said once the view shows
 * them in its place. Held back, as they are, because TalkBack lets frequent changes of a live region through by
 * default and drops a phrase said again only within a second. Nothing of it outlives the view in its window: its end
 * comes with the view's leaving the window. The view has no description and no accessibility delegate of its own: the
 * delegate is this one's. All of it runs on the main thread, as the view's own changes do.
 * <p>
 * A view that is a live region of its own when it says the words (a field note, AirStepKit.fieldNote) keeps its live
 * region as it is, at the words and after them, whoever changes it meanwhile: only its description tells the words.
 * {@link #hold} holds the changes back before the words too, while the view comes into sight with them
 * (AirUi.sayOnLine): nothing of its way there is told, and the same words shown again are said again.
 */
final class SpokenOnce
{
    /** How long the view is described as the words: past the moment a screen reader reads the change. */
    static final long SAYING_MS = 2000L;
    private static final int SAID = 1;

    private final View view;
    private final Gate gate = new Gate();
    private final Handler main = new Handler(Looper.getMainLooper(), this::handle);
    /** Whether the view is described as the words now. */
    private boolean described = false;
    /** Whether the view was a live region of its own at the words, which it stays: its live region is not ours. */
    private boolean ownLiveRegion = false;

    SpokenOnce(@NonNull final View view)
    {
        this.view = view;
        view.setAccessibilityDelegate(gate);
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener()
        {
            @Override
            public void onViewAttachedToWindow(@NonNull final View attached)
            {
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull final View detached)
            {
                end();
            }
        });
    }

    /**
     * Holds back every change of the view's content from now until the words ({@link #say}), and at most
     * {@link #SAYING_MS}: a view that comes into sight before it says them tells nothing on its way, also when it is a
     * live region of its own. The words said before end first.
     */
    void hold()
    {
        end();
        gate.holding = true;
        gate.told = true;
        main.sendEmptyMessageDelayed(SAID, SAYING_MS);
    }

    /**
     * Says {@code words} once, from the view, which shows them in its place by now: a change of a view not in sight
     * goes nowhere. The same words said again are said again.
     */
    void say(@NonNull final CharSequence words)
    {
        end();
        ownLiveRegion = view.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE;
        gate.holding = true;
        gate.told = false;
        described = true;
        if (!ownLiveRegion)
        {
            view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        }
        // The one change that goes out, whenever it is sent: the view described as the words.
        view.setContentDescription(words);
        main.sendEmptyMessageDelayed(SAID, SAYING_MS);
    }

    /** Whether the view is described as the words now. */
    boolean saying()
    {
        return described;
    }

    /** Whether the end of the words waits on the main thread. */
    boolean waiting()
    {
        return main.hasMessages(SAID);
    }

    /** The end of the words, or of a hold, at its time or before it: every change of the view told again. */
    void end()
    {
        main.removeMessages(SAID);
        if (!gate.holding)
        {
            return;
        }
        if (!described)
        {
            // A hold with no words leaves nothing to take back.
            gate.holding = false;
            return;
        }
        described = false;
        if (ownLiveRegion)
        {
            // Its live region stays as it is: its description goes while its changes are still held back.
            view.setContentDescription(null);
            gate.holding = false;
            return;
        }
        gate.holding = false;
        // No live region first: the description taken off after it is no change a screen reader speaks.
        view.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        view.setContentDescription(null);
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
     * The view's delegate: while it says the words, the changes of its content are held back, but the first that tells
     * its description; while it holds the view before the words, all of them. Known by what changed, not by when it
     * comes: a framework that sends the change of a live region later than the change itself (posted, or throttled
     * with the next one) still has the words go out.
     */
    private static final class Gate extends View.AccessibilityDelegate
    {
        boolean holding = false;
        /** Whether the change that tells the words went out in this time of holding. */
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
