package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.robolectric.shadows.ShadowChoreographer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import androidx.annotation.Nullable;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 56, APP-15 level 5 and 5g; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the steps of
 * a keyboard and of TalkBack through Fix and Keep of the warnings under a preview, alike on the screen of an import
 * (ImportFocusTest) and on Your colours (ColoursFocusTest). Each says where the focus is after it and how many warnings
 * the screen shows. Each holds back the fixes it asks for until the screen has drawn itself after it, so the wait for
 * them is part of the step; the warnings are drawn again as they come.
 */
final class WarningFocusSteps
{
    /** A frame of a phone, 16 ms, as BubbleRows.framesOnTheClock draws them. */
    private static final Duration FRAME = Duration.ofMillis(16);
    /** The frames a step on the clock waits at most for the focus its Fix gives. */
    private static final int FRAMES = 4;
    private static final long PATIENCE_MS = 60_000L;

    private WarningFocusSteps()
    {
    }

    /** The fixes of the warnings shown known, and drawn. */
    static void settle(final OnOldAndroid.Screen screen)
    {
        screen.await("the fixes of the warnings", () -> OldAndroidProfile.fixesKnown(screen.activity()));
        OnOldAndroid.idle(200);
    }

    /** A keyboard's Enter on the Fix ({@code fix}) or the Keep of the warning in {@code place}: where its focus is. */
    static String byKeyboard(final OnOldAndroid.Screen screen, final int place, final boolean fix)
    {
        final Activity activity = screen.activity();
        enter(activity, place, fix).run();
        settle(screen);
        return "a keyboard's " + step(place, fix) + ": " + where(activity);
    }

    /**
     * A keyboard's Enter on the Fix of the warning in {@code place}, and its focus moved to the view {@code to} finds
     * before the fixes come: where it waited, and where it is.
     */
    static String movedMeanwhile(final OnOldAndroid.Screen screen, final int place,
                                 final Function<Activity, View> to)
    {
        final Activity activity = screen.activity();
        final Runnable release = enter(activity, place, true);
        final String waited = OldAndroidProfile.keyboardFocus(activity);
        final View target = to.apply(activity);
        assertNotNull("where the focus is moved, after the " + step(place, true), target);
        final String moved = OldAndroidProfile.whatIs(activity, target);
        assertTrue("a keyboard's focus moved", target.requestFocus());
        release.run();
        settle(screen);
        return "a keyboard's " + step(place, true) + ", moved from " + waited + " to " + moved + ": " + where(activity);
    }

    /**
     * A keyboard's Enter on the Fix of the warning in {@code fixed}, then on the Keep of the warning in {@code kept}
     * before the fixes that Fix asks for come: where its focus is once they came.
     */
    static String keptMeanwhile(final OnOldAndroid.Screen screen, final int fixed, final int kept)
    {
        final Activity activity = screen.activity();
        final Runnable release = enter(activity, fixed, true);
        assertTrue("a keyboard's focus on it", button(activity, kept, false).requestFocus());
        press(activity);
        release.run();
        settle(screen);
        return "a keyboard's " + step(kept, false) + " while the fixes of a " + step(fixed, true) + " are worked out: "
               + where(activity);
    }

    /**
     * A keyboard's Enter on the Keep of the warning in place 0, and again on the Keep then in that place: the second
     * keeps the warning that came there, not the one kept before, whichever view the Keep is.
     */
    static String keptTwice(final OnOldAndroid.Screen screen)
    {
        final Activity activity = screen.activity();
        enter(activity, 0, false).run();
        settle(screen);
        enter(activity, 0, false).run();
        settle(screen);
        return "a keyboard's " + step(0, false) + ", twice: " + where(activity);
    }

    /**
     * TalkBack's double tap on the Fix ({@code fix}) or the Keep of the warning in {@code place}, with the frames of
     * Robolectric's own choreographer: what TalkBack's focus was given to then, in turn, one name for each run of the
     * same.
     */
    static String byTalkBack(final OnOldAndroid.Screen screen, final AccessibilityManager accessibility,
                             final int place, final boolean fix)
    {
        final Activity activity = screen.activity();
        final View button = button(activity, place, fix);
        assertTrue("TalkBack's focus on it",
                   button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final int before = shadowOf(accessibility).getSentAccessibilityEvents().size();
        final Runnable release = OldAndroidProfile.holdFixes(activity);
        assertTrue("a double tap", button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        OnOldAndroid.idle(200);
        release.run();
        settle(screen);
        // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off such a window at its next
        // traversal: the events tell where it went (AppearanceFocusTest).
        return "TalkBack's " + step(place, fix) + ": " + given(activity, accessibility, before, true) + ", of "
               + OldAndroidProfile.warningWords(activity).size() + " warnings";
    }

    /**
     * KHANDAQ (APP-15 level 5g): TalkBack's double tap on the Fix of the warning in {@code place} with the frames of
     * the screen on the clock, one every 16 ms as a phone draws them (BubbleRows.framesOnTheClock): what the Fix gave
     * TalkBack's focus to, and in how many frames; the focus then moved to the view {@code to} finds, or left there for
     * null; where it stands as the fixes come, before the next frame, and whether on the same view; and, the frames
     * drawn after, every time TalkBack's focus was given anything since they came. The frames are on the clock in this
     * step alone: Robolectric's own choreographer draws a frame as soon as it is asked for, so the traversals that
     * take TalkBack's focus off a window of Robolectric, which is not shown, would take it before the fixes come, and
     * a focus that stands on a warning as they come could not be seen. The fixes come by the main loop with no step of
     * the clock, as on a phone that works them out within a frame. The frames in their own time are the test on a
     * device (AppearancePreviewDeviceTest).
     */
    static String onTheClock(final OnOldAndroid.Screen screen, final AccessibilityManager accessibility,
                             final int place, @Nullable final Function<Activity, View> to)
    {
        final Activity activity = screen.activity();
        final Duration delayBefore = ShadowChoreographer.getFrameDelay();
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(FRAME);
        try
        {
            final View button = button(activity, place, true);
            assertTrue("TalkBack's focus on it",
                       button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            final Runnable release = OldAndroidProfile.holdFixes(activity);
            assertTrue("a double tap", button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
            int frames = 0;
            while (frames < FRAMES && (frames == 0 || OldAndroidProfile.spokenFocus(activity) == null))
            {
                shadowOf(Looper.getMainLooper()).idleFor(FRAME);
                frames++;
            }
            final StringBuilder said = new StringBuilder("TalkBack's ").append(step(place, true)).append(": ")
                    .append(OldAndroidProfile.whatIs(activity, OldAndroidProfile.spokenFocus(activity))).append(" in ")
                    .append(frames).append(frames == 1 ? " frame" : " frames");
            if (to != null)
            {
                final View target = to.apply(activity);
                assertNotNull("where TalkBack's focus is moved, after the " + step(place, true), target);
                assertTrue("TalkBack's focus moved",
                           target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
                said.append(", moved to ").append(OldAndroidProfile.whatIs(activity, target));
            }
            final View before = OldAndroidProfile.spokenFocus(activity);
            final int since = shadowOf(accessibility).getSentAccessibilityEvents().size();
            release.run();
            final long start = System.currentTimeMillis();
            while (!OldAndroidProfile.fixesKnown(activity))
            {
                if (System.currentTimeMillis() - start > PATIENCE_MS)
                {
                    fail("the fixes of the warnings never came, after the " + step(place, true));
                }
                // The main loop with no step of the clock: no frame is drawn.
                shadowOf(Looper.getMainLooper()).idle();
                sleep(20);
            }
            final View now = OldAndroidProfile.spokenFocus(activity);
            said.append("; ").append(OldAndroidProfile.whatIs(activity, now)).append(" as the fixes come")
                .append(now == null ? "" : now == before ? ", the same view" : ", another view");
            OnOldAndroid.idle(200);
            return said.append("; then ").append(given(activity, accessibility, since, false)).append(", of ")
                       .append(OldAndroidProfile.warningWords(activity).size()).append(" warnings").toString();
        }
        finally
        {
            ShadowChoreographer.setPaused(false);
            ShadowChoreographer.setFrameDelay(delayBefore);
        }
    }

    static View button(final Activity activity, final int place, final boolean fix)
    {
        final View button = OldAndroidProfile.warningButton(activity, place, fix);
        assertNotNull("no " + step(place, fix) + " in " + OldAndroidProfile.warningWords(activity), button);
        return button;
    }

    /**
     * A keyboard's Enter on the Fix ({@code fix}) or the Keep of the warning in {@code place}, and the screen drawn
     * after it; the fixes it asks for are held until the Runnable given back runs.
     */
    private static Runnable enter(final Activity activity, final int place, final boolean fix)
    {
        assertTrue("a keyboard's focus on it", button(activity, place, fix).requestFocus());
        final Runnable release = OldAndroidProfile.holdFixes(activity);
        press(activity);
        return release;
    }

    /** A keyboard's Enter on the view its focus stands on, and the screen drawn after it. */
    private static void press(final Activity activity)
    {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        OnOldAndroid.idle(200);
    }

    /** Where a keyboard's focus stands, and how many warnings the screen shows. */
    private static String where(final Activity activity)
    {
        return OldAndroidProfile.keyboardFocus(activity) + ", of " + OldAndroidProfile.warningWords(activity).size()
               + " warnings";
    }

    /**
     * What TalkBack's focus was given to by the events sent from the one in place {@code from} on, in turn: every
     * time, or one name for each run of the same ({@code runs}).
     */
    private static List<String> given(final Activity activity, final AccessibilityManager accessibility,
                                      final int from, final boolean runs)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> given = new ArrayList<>();
        for (int i = from; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                final String what = OldAndroidProfile.whatSays(
                        activity, event.getText().isEmpty() ? null : event.getText().get(0),
                        event.getContentDescription());
                if (!runs || given.isEmpty() || !given.get(given.size() - 1).equals(what))
                {
                    given.add(what);
                }
            }
        }
        return given;
    }

    private static void sleep(final long ms)
    {
        try
        {
            Thread.sleep(ms);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    private static String step(final int place, final boolean fix)
    {
        return (fix ? "Fix" : "Keep") + " of " + place;
    }
}
