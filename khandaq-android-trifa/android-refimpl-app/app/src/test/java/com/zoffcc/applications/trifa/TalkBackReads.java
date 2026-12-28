package com.zoffcc.applications.trifa;

import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (APP-13 a3b, docs/SPOKEN.md section 4): what TalkBack reads of the events of the views of a test as they go
 * out, by its log on Android 16, as PinWaitReadOnceTest reads them: the element its focus comes to; a change of a live
 * region that tells its text or its description; a change of the text, the description or the state of the element
 * its focus stands on, by what changed (a description taken off says nothing). A change of no kind of an element with
 * no live region says nothing. Where TalkBack's focus stands the events tell: on the element it came to last, till it
 * comes to another. (A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off a window not
 * shown at its next traversal; on a phone it stays.) A test gives it each event of a view of a parent as the event
 * goes on from that parent, the parent's delegate done with it. A window sends the changes of its content 100 ms
 * apart and holds one in them; an event of another kind sends a held change first (ViewRootImpl), so TalkBack has it
 * before that event, while it comes here after it: a test lets a change go out before it moves TalkBack's focus.
 * Test code only.
 */
final class TalkBackReads
{
    /** One reading: from which view, how, and its words. */
    static final class Reading
    {
        final View from;
        final String how;
        final String words;

        Reading(final View from, final String how, final String words)
        {
            this.from = from;
            this.how = how;
            this.words = words;
        }

        @Override
        public String toString()
        {
            return how + " '" + words + "'";
        }
    }

    private final List<Reading> readings = new ArrayList<>();
    /** The view TalkBack's focus came to last, as the events tell it. */
    @Nullable
    private View focus;

    /** TalkBack's focus to {@code view}, as a swipe of TalkBack takes it there. */
    static boolean focus(final View view)
    {
        return view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
    }

    /** The reading {@code event} of {@code from}, a view of the parent that gives it, makes, if any. */
    void read(final View from, final AccessibilityEvent event)
    {
        if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
        {
            focus = from;
            add(from, "focus", shown(from));
            return;
        }
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
        {
            return;
        }
        final int what = event.getContentChangeTypes();
        if ((from.getAccessibilityLiveRegion() != View.ACCESSIBILITY_LIVE_REGION_NONE)
            && ((what & (AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT
                         | AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION)) != 0))
        {
            add(from, "live", shown(from));
            return;
        }
        if (from != focus)
        {
            return;
        }
        if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_CONTENT_DESCRIPTION) != 0)
        {
            add(from, "focused", text(from.getContentDescription()));
        }
        else if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT) != 0)
        {
            add(from, "focused", (from instanceof TextView) ? text(((TextView) from).getText()) : "");
        }
        else if ((what & AccessibilityEvent.CONTENT_CHANGE_TYPE_STATE_DESCRIPTION) != 0)
        {
            add(from, "focused", text(ViewCompat.getStateDescription(from)));
        }
    }

    /** What TalkBack read of {@code view} so far, in order, as "how 'words'". */
    List<String> of(final View view)
    {
        final List<String> found = new ArrayList<>();
        for (final Reading one : readings)
        {
            if (one.from == view)
            {
                found.add(one.toString());
            }
        }
        return found;
    }

    /** Readings are counted from now; where TalkBack's focus stands stays as the events told it. */
    void clear()
    {
        readings.clear();
    }

    private void add(final View from, final String how, final String words)
    {
        if (!words.isEmpty())
        {
            readings.add(new Reading(from, how, words));
        }
    }

    /** What a view says as a screen reader reads it: its description, else its text. */
    private static String shown(final View view)
    {
        final String description = text(view.getContentDescription());
        if (!description.isEmpty() || !(view instanceof TextView))
        {
            return description;
        }
        return text(((TextView) view).getText());
    }

    private static String text(@Nullable final CharSequence words)
    {
        return (words == null) ? "" : words.toString();
    }
}
