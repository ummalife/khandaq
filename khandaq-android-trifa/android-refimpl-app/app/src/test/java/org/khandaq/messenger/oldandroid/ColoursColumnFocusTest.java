package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.shadows.ShadowChoreographer;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 56, APP-15 level 6; docs/PARITY-settings.md, Appearance, "Where the focus stays"): Your colours draws
 * its column in place at every choice, as Chat wallpaper draws its own (WallpaperFocusTest), so a control that reads
 * and looks as before stays as it is with TalkBack's focus on it, and TalkBack is told nothing again: Theme's or a
 * colour chosen, pressed again; the names of the groups and Reset colours stay as another colour is chosen. A control
 * that changed is drawn anew and given TalkBack's focus once: a colour chosen now, Reset colours once it is done (and
 * off), the side edited; a warning's Fix gives it to the words of the warning now in its place (ColoursFocusTest), and
 * Cancel to the control chosen last. The side chosen, pressed again, draws nothing. The screen opens as it is made
 * again on the colours of a day with four warnings (ColoursFocusTest). Each step has the frames on the clock, as
 * WarningFocusSteps.onTheClock: where TalkBack's focus stands is read before the next frame.
 */
public class ColoursColumnFocusTest extends OnOldAndroid
{
    private static final String FOUR = "{\"bubble-other\":\"#eef1f5\",\"bars\":\"#808080\",\"screens\":\"#1c252f\"}";
    /** A frame of a phone, 16 ms, as BubbleRows.framesOnTheClock draws them. */
    private static final Duration FRAME = Duration.ofMillis(16);
    private static final int FRAMES = 4;

    @Test
    public void a_control_that_reads_and_looks_as_before_keeps_talkbacks_focus_and_is_not_said_again() throws Exception
    {
        start(null, "en-US");
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final AccessibilityManager accessibility = ShadowAccessibilityManager.getInstance(app());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        final List<String> steps = new ArrayList<>();
        try
        {
            final Screen screen = new Screen(OldAndroidProfile.yourColours(app()),
                                             OldAndroidProfile.yourColoursKept(FOUR));
            WarningFocusSteps.settle(screen);
            final Activity activity = screen.activity();
            assertEquals("the warnings of the colours", 4, OldAndroidProfile.warningWords(activity).size());
            steps.add(doubleTap(screen, accessibility, "warning:0:fix", false));
            steps.add(doubleTap(screen, accessibility, "accent:themes", true));
            final List<View> still = OldAndroidProfile.coloursStill(activity);
            steps.add(doubleTap(screen, accessibility, "accent:0", false));
            steps.add("the names of the groups, the lines under them and Reset colours as a colour is chosen: "
                      + (OldAndroidProfile.coloursStill(activity).equals(still) ? "the same views" : "drawn anew"));
            steps.add(doubleTap(screen, accessibility, "accent:0", true));
            steps.add(doubleTap(screen, accessibility, "reset", false));
            steps.add(doubleTap(screen, accessibility, "accent:1", false));
            steps.add(doubleTap(screen, accessibility, "side:1", false));
            steps.add(doubleTap(screen, accessibility, "side:1", true));
            steps.add(cancel(screen, accessibility));
            screen.close();
        }
        finally
        {
            shadowOf(accessibility).setTouchExplorationEnabled(false);
            shadowOf(accessibility).setEnabled(false);
        }

        assertEquals(Arrays.asList("TalkBack's double tap on the Fix of 0: nowhere; then [the words of 0]",
                                   "TalkBack's double tap on Theme's of Accent, chosen: Theme's of Accent, the same"
                                   + " view; then []",
                                   "TalkBack's double tap on the swatch 0 of Accent: nowhere; then [the swatch 0 of"
                                   + " Accent]",
                                   "the names of the groups, the lines under them and Reset colours as a colour is"
                                   + " chosen: the same views",
                                   "TalkBack's double tap on the swatch 0 of Accent, chosen: the swatch 0 of Accent,"
                                   + " the same view; then []",
                                   "TalkBack's double tap on Reset colours: nowhere; then [Reset colours]",
                                   "TalkBack's double tap on the swatch 1 of Accent: nowhere; then [the swatch 1 of"
                                   + " Accent]",
                                   "TalkBack's double tap on Dark: nowhere; then [Dark]",
                                   "TalkBack's double tap on Dark, chosen: Dark, the same view; then []",
                                   "TalkBack's double tap on Cancel: the bar goes; then [Dark]"), steps);
    }

    /**
     * TalkBack's double tap on the control {@code what} (coloursControl), the one chosen for {@code chosen}: where
     * TalkBack's focus stands right after it, before a frame, and whether on the same view; then every view it was
     * given since (onTheClock).
     */
    private static String doubleTap(final Screen screen, final AccessibilityManager accessibility, final String what,
                                    final boolean chosen)
    {
        final Activity activity = screen.activity();
        final View target = control(activity, what);
        assertEquals(what + " chosen", chosen, target.isSelected());
        final String name = OldAndroidProfile.coloursIs(activity, target);
        return onTheClock(screen, accessibility, target, what, () -> {
            final View now = OldAndroidProfile.spokenFocus(activity);
            return "TalkBack's double tap on " + name + (chosen ? ", chosen" : "") + ": "
                   + OldAndroidProfile.coloursIs(activity, now)
                   + (now == null ? "" : now == target ? ", the same view" : ", another view");
        });
    }

    /** TalkBack's double tap on Cancel of the bar: whether the bar goes; then every view TalkBack's focus was given. */
    private static String cancel(final Screen screen, final AccessibilityManager accessibility)
    {
        final Activity activity = screen.activity();
        final View target = OldAndroidProfile.coloursCancel(activity);
        assertNotNull("no Cancel on Your colours", target);
        assertTrue("the bar shown", OldAndroidProfile.coloursBarShown(activity));
        return onTheClock(screen, accessibility, target, "", () -> "TalkBack's double tap on Cancel: "
                                                                    + (OldAndroidProfile.coloursBarShown(activity)
                                                                       ? "the bar stays" : "the bar goes"));
    }

    /**
     * TalkBack's focus on {@code target}, then its double tap, with the frames of the screen on the clock (as
     * WarningFocusSteps.onTheClock): what {@code after} says right after it, before a frame; then, the frames drawn
     * and the fixes of the colours now chosen come (WarningFocusSteps.settle), every view TalkBack's focus was given
     * since the tap, in turn, each named with the control {@code what} first (coloursSays).
     */
    private static String onTheClock(final Screen screen, final AccessibilityManager accessibility, final View target,
                                     final String what, final Supplier<String> after)
    {
        final Activity activity = screen.activity();
        final Duration delayBefore = ShadowChoreographer.getFrameDelay();
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(FRAME);
        try
        {
            // TalkBack's focus put on the control, unless it stands there already (a step before gave it there): a
            // focus action on the view it stands on does nothing and returns false.
            assertTrue("TalkBack's focus on " + what,
                       target.createAccessibilityNodeInfo().isAccessibilityFocused()
                       || target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            final int since = shadowOf(accessibility).getSentAccessibilityEvents().size();
            assertTrue("a double tap", target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
            final String said = after.get();
            for (int frame = 0; frame < FRAMES; frame++)
            {
                shadowOf(Looper.getMainLooper()).idleFor(FRAME);
            }
            WarningFocusSteps.settle(screen);
            return said + "; then " + given(activity, accessibility, since, what);
        }
        finally
        {
            ShadowChoreographer.setPaused(false);
            ShadowChoreographer.setFrameDelay(delayBefore);
        }
    }

    /** Every view TalkBack's focus was given to by the events sent from the one in place {@code from} on, in turn. */
    private static List<String> given(final Activity activity, final AccessibilityManager accessibility,
                                      final int from, final String what)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> given = new ArrayList<>();
        for (int i = from; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                given.add(OldAndroidProfile.coloursSays(activity, event.getText().isEmpty() ? null
                                                                                           : event.getText().get(0),
                                                        event.getContentDescription(), what));
            }
        }
        return given;
    }

    private static View control(final Activity activity, final String what)
    {
        final View control = OldAndroidProfile.coloursControl(activity, what);
        assertNotNull("no " + what + " on Your colours", control);
        return control;
    }
}
