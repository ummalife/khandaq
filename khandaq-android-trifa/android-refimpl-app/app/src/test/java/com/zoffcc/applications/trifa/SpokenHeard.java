package com.zoffcc.applications.trifa;

import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.TextView;

import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowAccessibilityRecord;

import java.util.ArrayList;
import java.util.List;

/**
 * KHANDAQ (docs/SPOKEN.md section 4): what TalkBack says of the events the app sends a screen reader, read from the
 * events Robolectric's accessibility manager got ({@link #heard}). The reader of MentionListSpokenTest (GRP-38), moved
 * here as it was for the tests of the places that say words: MentionListSpokenTest, AirBandSpokenTest and
 * NoNetworkBandSpokenTest. Main thread.
 */
final class SpokenHeard
{
    private final ShadowAccessibilityManager accessibility;
    /** How many of the events sent to a screen reader {@link #heard} has read. */
    private int looked;

    SpokenHeard(final ShadowAccessibilityManager accessibility)
    {
        this.accessibility = accessibility;
    }

    /** The view an event came from. */
    static View source(final AccessibilityEvent event)
    {
        return ((ShadowAccessibilityRecord) Shadow.extract(event)).getSourceRoot();
    }

    /**
     * What TalkBack says of the events sent to a screen reader since the last look (docs/SPOKEN.md section 4): a pane
     * that comes, "appeared: " and its title, or a new title, "title: ", only from the screen's own window or from a
     * window in front with the focus (titled); a change of a window with no pane, or of a pane that goes, nothing; a
     * change of a live region, "live: " and what the region says as TalkBack reads it, a moment after the change
     * (live); an announcement, "announced: "; a move of its focus, "focus: ".
     */
    List<String> heard()
    {
        final List<AccessibilityEvent> sent = accessibility.getSentAccessibilityEvents();
        final List<String> heard = new ArrayList<>();
        for (int i = looked; i < sent.size(); i++)
        {
            final AccessibilityEvent event = sent.get(i);
            final String words = TextUtils.join(" ", event.getText());
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            {
                final int change = event.getContentChangeTypes();
                if (!titled(source(event)))
                {
                    continue;
                }
                if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED) != 0)
                {
                    heard.add("appeared: " + words);
                }
                else if ((change & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE) != 0)
                {
                    heard.add("title: " + words);
                }
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            {
                final String says = live(source(event));
                if (says != null)
                {
                    heard.add("live: " + says);
                }
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_ANNOUNCEMENT)
            {
                heard.add("announced: " + words);
            }
            else if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                heard.add("focus: " + words);
            }
        }
        looked = sent.size();
        return heard;
    }

    /**
     * Whether TalkBack says the titles of the panes of {@code view}'s window: the screen's own window, or a window in
     * front with the focus. A window over the screen without the focus, as the list's, it names by them and no more.
     */
    private static boolean titled(final View view)
    {
        if ((view == null) || !(view.getRootView().getLayoutParams() instanceof WindowManager.LayoutParams))
        {
            return false;
        }
        final WindowManager.LayoutParams window = (WindowManager.LayoutParams) view.getRootView().getLayoutParams();
        final boolean screens = (window.type >= WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW)
                                && (window.type <= WindowManager.LayoutParams.LAST_APPLICATION_WINDOW);
        final boolean inFront = view.hasWindowFocus()
                                && ((window.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0);
        return screens || inFront;
    }

    /**
     * What a live region says as TalkBack reads it, a moment after its change, from the view as it is then: its
     * description, else its text; null when the view is no live region by then, its window is out of sight or it has
     * nothing to say.
     */
    private static String live(final View view)
    {
        if ((view == null) || (view.getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_NONE)
            || !view.isAttachedToWindow() || (view.getWindowVisibility() != View.VISIBLE) || !view.isShown())
        {
            return null;
        }
        final CharSequence words = !TextUtils.isEmpty(view.getContentDescription()) ? view.getContentDescription()
                                   : (view instanceof TextView) ? ((TextView) view).getText() : null;
        return TextUtils.isEmpty(words) ? null : words.toString();
    }
}
