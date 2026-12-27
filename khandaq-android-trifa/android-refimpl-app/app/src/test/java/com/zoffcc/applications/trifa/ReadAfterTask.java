package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (APP-13 a3a, docs/SPOKEN.md section 4): the changes of the views of a test as a screen reader reads them, as
 * ComposerNoticeSpeechTest reads its row's. Each event that goes out to the window is kept once, with the view of
 * {@link #column} that sent it, or the column itself for a change merged to it, and with that view's live region as
 * the event went out and as a screen reader reads it: a moment after, once the task of the main thread that sent it
 * is done ({@link #done}, and {@link #idle} for a frame of the screen at a time, on the clock of
 * BubbleRows.framesOnTheClock). Test code only.
 */
final class ReadAfterTask
{
    static final int NONE = View.ACCESSIBILITY_LIVE_REGION_NONE;
    /** A frame of the screen on the clock of BubbleRows.framesOnTheClock. */
    static final long FRAME_MS = 16L;
    /**
     * A quiet moment before an action: longer than the 100 ms after which a change of the tree with nothing told
     * before it goes out at once (ViewConfiguration.getSendRecurringAccessibilityEventsInterval).
     */
    static final long QUIET_MS = 300L;

    /** An event as it went out. */
    static final class Sent
    {
        final View from;
        final int type;
        /** What changed, for a change of the view's content. */
        final int what;
        /** The view's live region as the event went out. */
        final int live;
        /** The view's live region as a screen reader reads the event, once the task that sent it is done. */
        int read;
        final String description;

        Sent(final View from, final AccessibilityEvent event)
        {
            this.from = from;
            this.type = event.getEventType();
            this.what = event.getContentChangeTypes();
            this.live = from.getAccessibilityLiveRegion();
            this.read = live;
            this.description = (event.getContentDescription() == null) ? ""
                                                                       : event.getContentDescription().toString();
        }

        /** A change of the view's content. */
        boolean change()
        {
            return type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
        }

        /** A change of a live region that tells its description, as it went out. */
        boolean tells()
        {
            return change() && (live != NONE)
                   && ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0);
        }

        @Override
        public String toString()
        {
            return AccessibilityEvent.eventTypeToString(type) + " from=" + from.getClass().getSimpleName() + " what="
                   + what + " live=" + live + " read=" + read + " '" + description + "'";
        }
    }

    /** The window's content: the column, and every event of its own. */
    final FrameLayout root;
    /** Where a test puts its views: every event of a view in it is kept with that view. */
    final LinearLayout column;
    /** Every event of the column and of what is in it as it went out, in order, each once. */
    private final List<Sent> sent = new ArrayList<>();
    /** The events of what is in the column on their way from it to the window. */
    private final Set<AccessibilityEvent> kept = Collections.newSetFromMap(new IdentityHashMap<>());
    private int seen;

    ReadAfterTask(final Context context)
    {
        root = new FrameLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                // The column's own: what is in it the column kept on its way here.
                if (!kept.remove(event))
                {
                    sent.add(new Sent(child, event));
                }
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        column = new LinearLayout(context)
        {
            @Override
            public boolean requestSendAccessibilityEvent(final View child, final AccessibilityEvent event)
            {
                kept.add(event);
                sent.add(new Sent(child, event));
                return super.requestSendAccessibilityEvent(child, event);
            }
        };
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column);
    }

    /** How many events went out so far: where the events of a task that starts now begin. */
    int size()
    {
        return sent.size();
    }

    /** From now on is what the test looks at. */
    void mark()
    {
        seen = sent.size();
    }

    /** The events since the mark. */
    List<Sent> since()
    {
        return new ArrayList<>(sent.subList(seen, sent.size()));
    }

    /** The task that sent the events from {@code from} on is done: they are read from their views as they are now. */
    void done(final int from)
    {
        for (final Sent one : sent.subList(from, sent.size()))
        {
            one.read = one.from.getAccessibilityLiveRegion();
        }
    }

    /**
     * {@code ms} of the clock, a frame of the screen at a time (BubbleRows.frames), the events of each frame read as a
     * screen reader reads them, once it is done; with none, the tasks the main thread has now.
     */
    void idle(final long ms)
    {
        if (ms <= 0L)
        {
            final int from = sent.size();
            shadowOf(Looper.getMainLooper()).idle();
            done(from);
            return;
        }
        for (long frame = 0L; frame < ms; frame += FRAME_MS)
        {
            final int from = sent.size();
            BubbleRows.frames(1);
            done(from);
        }
    }

    /** How many changes of {@code view} went out since the mark. */
    int changes(final View view)
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += ((one.from == view) && one.change()) ? 1 : 0;
        }
        return n;
    }

    /** How many changes of {@code view} since the mark a screen reader reads as changes of a live region. */
    int readAsLive(final View view)
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += ((one.from == view) && one.change() && (one.read != NONE)) ? 1 : 0;
        }
        return n;
    }

    /** How many changes of {@code view} since the mark went out from a live region that tells {@code words}. */
    int told(final View view, final String words)
    {
        int n = 0;
        for (final Sent one : since())
        {
            n += ((one.from == view) && one.tells() && words.equals(one.description)) ? 1 : 0;
        }
        return n;
    }
}
