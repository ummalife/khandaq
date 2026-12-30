package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Looper;
import android.util.TypedValue;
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

import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 56, APP-15 level 5h; docs/PARITY-settings.md, Appearance, "Where the focus stays"): Chat wallpaper
 * draws its choices in place, as Your colours draws its warnings (ColoursFocusTest), so a control that reads and looks
 * as before stays as it is with TalkBack's focus on it, and TalkBack is told nothing again: the tile chosen, pressed
 * again; a tile or Your photo as a photo's work ends under it, Your photo as its ring comes and goes; the colour of
 * Solid colour chosen, pressed again. A control that changed is drawn anew and given TalkBack's focus once: a tile
 * chosen now, and Your photo with something drawn over it that its new drawing has not. The screen is the one of the
 * chat with the contact, whose tiles hold Solid colour, opened on None. Each step has the frames on the clock, as
 * WarningFocusSteps.onTheClock: a window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off such
 * a window at its next traversal, so where it stands is read before the next frame. Then rows of the settings
 * (AirSettingRow) drawn again in place with something drawn over them (a ripple, a selection), as Your photo is.
 */
public class WallpaperFocusTest extends OnOldAndroid
{
    /** A frame of a phone, 16 ms, as BubbleRows.framesOnTheClock draws them. */
    private static final Duration FRAME = Duration.ofMillis(16);
    private static final int FRAMES = 4;
    /** The selection of a row drawn over it: the ink at an eighth. */
    private static final int SELECTION = 0x20000000;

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
            final Screen screen = new Screen(OldAndroidProfile.chatWallpaper(app()));
            final Activity activity = screen.activity();
            steps.add(doubleTap(activity, accessibility, "tile:" + OldAndroidProfile.wallpaperTile("honeycomb"), ""));
            steps.add(doubleTap(activity, accessibility, "tile:" + OldAndroidProfile.wallpaperTile("honeycomb"),
                                ", chosen"));
            steps.add(doubleTap(activity, accessibility, "tile:" + OldAndroidProfile.wallpaperTile("zellij"), ""));
            steps.add(onTheClock(activity, accessibility, "TalkBack's focus on the tile Zellij as a photo's work ends",
                                 "tile:" + OldAndroidProfile.wallpaperTile("zellij"), false,
                                 () -> OldAndroidProfile.photoWorkEnds(activity)));
            steps.add(onTheClock(activity, accessibility, "TalkBack's focus on Your photo as a photo's work goes on",
                                 "photo", true, () -> OldAndroidProfile.photoWorkGoesOn(activity)));
            steps.add(onTheClock(activity, accessibility, "TalkBack's focus on Your photo as a photo's work ends",
                                 "photo", true, () -> OldAndroidProfile.photoWorkEnds(activity)));
            steps.add(doubleTap(activity, accessibility, "tile:" + OldAndroidProfile.wallpaperTile("solid"), ""));
            steps.add(doubleTap(activity, accessibility, "swatch:2", ", chosen"));
            // A selection drawn over Your photo, which its new drawing has not: the row is another to look at.
            control(activity, "photo").setForeground(new ColorDrawable(SELECTION));
            steps.add(onTheClock(activity, accessibility,
                                 "TalkBack's focus on Your photo with a selection over it as a photo's work ends",
                                 "photo", true, () -> OldAndroidProfile.photoWorkEnds(activity)));

            // Rows of the settings drawn again in place, as Your photo is, with a ripple over the one shown.
            steps.add("a row with a ripple over it, drawn again with the same: "
                      + OldAndroidProfile.rowDrawnAgainWith(activity, ripple(activity), ripple(activity)));
            steps.add("a row with a ripple over it, drawn again with nothing over it: "
                      + OldAndroidProfile.rowDrawnAgainWith(activity, ripple(activity), null));
            steps.add("a row with a ripple over it, drawn again with a selection over it: "
                      + OldAndroidProfile.rowDrawnAgainWith(activity, ripple(activity), new ColorDrawable(SELECTION)));
            screen.close();
        }
        finally
        {
            shadowOf(accessibility).setTouchExplorationEnabled(false);
            shadowOf(accessibility).setEnabled(false);
        }

        assertEquals(Arrays.asList("TalkBack's double tap on the tile Honeycomb: nowhere; then [the tile Honeycomb]",
                                   "TalkBack's double tap on the tile Honeycomb, chosen: the tile Honeycomb, the same"
                                   + " view; then []",
                                   "TalkBack's double tap on the tile Zellij: nowhere; then [the tile Zellij]",
                                   "TalkBack's focus on the tile Zellij as a photo's work ends: the tile Zellij, the"
                                   + " same view; then []",
                                   "TalkBack's focus on Your photo as a photo's work goes on: with its ring, Your"
                                   + " photo, the same view; then []",
                                   "TalkBack's focus on Your photo as a photo's work ends: with no ring, Your photo,"
                                   + " the same view; then []",
                                   "TalkBack's double tap on the tile Solid colour: nowhere; then [the tile Solid"
                                   + " colour]",
                                   "TalkBack's double tap on the swatch 2, chosen: the swatch 2, the same view; then"
                                   + " []",
                                   "TalkBack's focus on Your photo with a selection over it as a photo's work ends:"
                                   + " with no ring, nowhere; then [Your photo]",
                                   "a row with a ripple over it, drawn again with the same: it stays",
                                   "a row with a ripple over it, drawn again with nothing over it: drawn anew",
                                   "a row with a ripple over it, drawn again with a selection over it: drawn anew"),
                     steps);
    }

    /** TalkBack's double tap on the control {@code what} (wallpaperControl), the one chosen for {@code chosen}. */
    private static String doubleTap(final Activity activity, final AccessibilityManager accessibility,
                                    final String what, final String chosen)
    {
        final View target = control(activity, what);
        assertEquals(what + " chosen", !chosen.isEmpty(), target.isSelected());
        return onTheClock(activity, accessibility,
                          "TalkBack's double tap on " + OldAndroidProfile.wallpaperIs(activity, target) + chosen, what,
                          false, () -> assertTrue("a double tap", target.performAccessibilityAction(
                        AccessibilityNodeInfo.ACTION_CLICK, null)));
    }

    /**
     * TalkBack's focus on the control {@code what}, then {@code change}, with the frames of the screen on the clock (as
     * WarningFocusSteps.onTheClock): whether Your photo shows the ring of the work after it ({@code ring}); where
     * TalkBack's focus stands right after it, before a frame, and whether on the same view; then, the frames drawn,
     * every view TalkBack's focus was given since the change, in turn.
     */
    private static String onTheClock(final Activity activity, final AccessibilityManager accessibility,
                                     final String step, final String what, final boolean ring,
                                     final Runnable change)
    {
        final Duration delayBefore = ShadowChoreographer.getFrameDelay();
        ShadowChoreographer.setPaused(true);
        ShadowChoreographer.setFrameDelay(FRAME);
        try
        {
            final View target = control(activity, what);
            // TalkBack's focus put on the control, unless it stands there already: as a step before gave it there
            // (restore), a focus action on the view it stands on does nothing and returns false.
            assertTrue("TalkBack's focus on " + what,
                       target.createAccessibilityNodeInfo().isAccessibilityFocused()
                       || target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
            final int since = shadowOf(accessibility).getSentAccessibilityEvents().size();
            change.run();
            final View now = OldAndroidProfile.spokenFocus(activity);
            final StringBuilder said = new StringBuilder(step).append(": ");
            if (ring)
            {
                said.append(OldAndroidProfile.photoRing(activity) ? "with its ring, " : "with no ring, ");
            }
            said.append(OldAndroidProfile.wallpaperIs(activity, now))
                .append(now == null ? "" : now == target ? ", the same view" : ", another view");
            for (int frame = 0; frame < FRAMES; frame++)
            {
                shadowOf(Looper.getMainLooper()).idleFor(FRAME);
            }
            OnOldAndroid.idle(200);
            return said.append("; then ").append(given(activity, accessibility, since)).toString();
        }
        finally
        {
            ShadowChoreographer.setPaused(false);
            ShadowChoreographer.setFrameDelay(delayBefore);
        }
    }

    /** Every view TalkBack's focus was given to by the events sent from the one in place {@code from} on, in turn. */
    private static List<String> given(final Activity activity, final AccessibilityManager accessibility,
                                      final int from)
    {
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> given = new ArrayList<>();
        for (int i = from; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                given.add(OldAndroidProfile.wallpaperSays(activity, event.getText().isEmpty() ? null
                                                                                               : event.getText().get(0),
                                                          event.getContentDescription()));
            }
        }
        return given;
    }

    private static View control(final Activity activity, final String what)
    {
        final View control = OldAndroidProfile.wallpaperControl(activity, what);
        assertNotNull("no " + what + " on Chat wallpaper", control);
        return control;
    }

    /** The press of the screen's theme, a ripple, as each row of a list draws it (selectableItemBackground). */
    private static Drawable ripple(final Activity activity)
    {
        final TypedValue press = new TypedValue();
        assertTrue("the theme's press", activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                                                                            press, true));
        return activity.getDrawable(press.resourceId);
    }
}
