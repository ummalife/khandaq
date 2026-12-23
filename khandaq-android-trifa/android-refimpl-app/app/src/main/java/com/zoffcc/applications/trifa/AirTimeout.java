package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Build;
import android.view.accessibility.AccessibilityManager;

/**
 * KHANDAQ (accessibility A-05 and A-15, WCAG 2.2.1 Timing Adjustable): how long what goes by itself stays (the words
 * under a field, a band, the controls of a video) for someone who asked the system for more time: Settings,
 * Accessibility, "Time to take action" (Android 10 and later), one time for reading and one for acting. With nothing
 * asked, each keeps its own time.
 */
final class AirTimeout
{
    /** No time: it stays until the person, or what it stands for, ends it. */
    static final long STAYS = 0L;

    private AirTimeout()
    {
    }

    /**
     * The time the system asks for {@code ms} of words and icons, and of controls with {@code controls}
     * (AccessibilityManager.getRecommendedTimeoutMillis: the longer of {@code ms} and the time asked); {@code ms}
     * before Android 10.
     */
    static long recommendedMs(final Context context, final long ms, final boolean controls)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
        {
            return ms;
        }
        final AccessibilityManager accessibility = (AccessibilityManager) context.getSystemService(
                Context.ACCESSIBILITY_SERVICE);
        if (accessibility == null)
        {
            return ms;
        }
        final int flags = AccessibilityManager.FLAG_CONTENT_ICONS | AccessibilityManager.FLAG_CONTENT_TEXT
                          | (controls ? AccessibilityManager.FLAG_CONTENT_CONTROLS : 0);
        return accessibility.getRecommendedTimeoutMillis((int) ms, flags);
    }

    /**
     * The time of a notice, as Material's Snackbar (1.13.0) has it: the time the system asks; before Android 10 a
     * notice with a control stays while TalkBack is on ({@link #STAYS}), so that the control can be reached.
     */
    static long noticeMs(final Context context, final long ms, final boolean controls)
    {
        if (controls && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) && AirStepKit.exploringByTouch(context))
        {
            return STAYS;
        }
        return recommendedMs(context, ms, controls);
    }

    /**
     * The time of controls that hide by themselves, as a video's do: while TalkBack is on they stay ({@link #STAYS}),
     * since its swipes go through them one at a time; otherwise the time the system asks for controls.
     */
    static long controlsMs(final Context context, final long ms)
    {
        return AirStepKit.exploringByTouch(context) ? STAYS : recommendedMs(context, ms, true);
    }
}
