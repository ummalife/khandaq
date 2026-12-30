package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.SeekBar;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 56, APP-15 level 5h; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a keyboard's focus
 * on Chat wallpaper, which draws its choices in place (WallpaperFocusTest for TalkBack's). It stays on the very
 * control it stood on when that reads and looks as before: the tile chosen, pressed again; a tile or Your photo as a
 * photo's work ends under it, Your photo as its ring comes and goes; the colour of Solid colour chosen, pressed again.
 * A control that changed is drawn anew and the focus comes to its new drawing. A step of a slider shows the value it
 * says, also after the screen was drawn in place with that slider's value as before. Then rows of the settings
 * (AirSettingRow) drawn again in place: one whose value moves under its title as the new value is too long beside it,
 * one that opens something on a screen from right to left, its chevron to the trailing side, and one with a switch,
 * which is drawn anew so that its tap turns the switch shown.
 */
public class WallpaperKeyboardFocusTest extends OnOldAndroid
{
    /** A value too long to stand beside the title of its row in a column of NARROW pixels. */
    private static final String LONG = "A value long enough to go under the title of its row, on a line of its own,"
                                       + " in a narrow column";
    private static final int NARROW = 200;

    @Test
    public void a_keyboards_focus_stays_on_a_control_that_reads_and_looks_as_before()
    {
        start(null, "en-US");
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final List<String> steps = new ArrayList<>();
        final Screen screen = new Screen(OldAndroidProfile.chatWallpaper(app()));
        final Activity activity = screen.activity();
        assertFalse("a keyboard's window", activity.getWindow().getDecorView().isInTouchMode());
        final String honeycomb = "tile:" + OldAndroidProfile.wallpaperTile("honeycomb");
        final String zellij = "tile:" + OldAndroidProfile.wallpaperTile("zellij");
        steps.add(enter(activity, honeycomb, false));
        steps.add(enter(activity, honeycomb, true));
        steps.add(enter(activity, zellij, false));
        steps.add(held(activity, "a photo's work ends", zellij, false,
                       () -> OldAndroidProfile.photoWorkEnds(activity)));
        steps.add(held(activity, "a photo's work goes on", "photo", true,
                       () -> OldAndroidProfile.photoWorkGoesOn(activity)));
        steps.add(held(activity, "a photo's work ends", "photo", true,
                       () -> OldAndroidProfile.photoWorkEnds(activity)));
        // The column was drawn in place as Zellij was chosen: the row of Scale reads as before, so the value it
        // shows can be one an earlier drawing drew. No fit moves a pattern's scale (KqBackground.fitBoth), so the
        // step stays as it is made.
        steps.add(step(activity, "scale"));
        steps.add(enter(activity, "tile:" + OldAndroidProfile.wallpaperTile("solid"), false));
        steps.add(enter(activity, "swatch:2", true));

        steps.add("a row with a value, drawn again with a longer value in a narrow column: "
                  + OldAndroidProfile.rowWithAValueDrawnAgain(activity, "On", LONG, NARROW));
        steps.add("a row that opens something, from right to left, drawn again: "
                  + OldAndroidProfile.rowFromRightToLeftDrawnAgain(activity));
        steps.add("a row with a switch, drawn again: " + OldAndroidProfile.rowWithASwitchDrawnAgain(activity));
        screen.close();

        assertEquals(Arrays.asList("a keyboard's Enter on the tile Honeycomb: the tile Honeycomb, another view",
                                   "a keyboard's Enter on the tile Honeycomb, chosen: the tile Honeycomb, the same"
                                   + " view",
                                   "a keyboard's Enter on the tile Zellij: the tile Zellij, another view",
                                   "a keyboard's focus on the tile Zellij as a photo's work ends: the tile Zellij, the"
                                   + " same view",
                                   "a keyboard's focus on Your photo as a photo's work goes on: with its ring, Your"
                                   + " photo, the same view",
                                   "a keyboard's focus on Your photo as a photo's work ends: with no ring, Your photo,"
                                   + " the same view",
                                   "a keyboard's step of the slider scale: its value shown is the one it says",
                                   "a keyboard's Enter on the tile Solid colour: the tile Solid colour, another view",
                                   "a keyboard's Enter on the swatch 2, chosen: the swatch 2, the same view",
                                   "a row with a value, drawn again with a longer value in a narrow column: it stays;"
                                   + " its value under the title, the new value",
                                   "a row that opens something, from right to left, drawn again: it stays; its"
                                   + " chevron to the left",
                                   "a row with a switch, drawn again: drawn anew; a tap turns the switch shown"),
                     steps);
    }

    /** A keyboard's Enter on the control {@code what} (wallpaperControl), the one chosen for {@code chosen}. */
    private static String enter(final Activity activity, final String what, final boolean chosen)
    {
        final View target = control(activity, what);
        assertEquals(what + " chosen", chosen, target.isSelected());
        assertTrue("a keyboard's focus on " + what, target.requestFocus());
        press(activity, KeyEvent.KEYCODE_ENTER);
        return "a keyboard's Enter on " + OldAndroidProfile.wallpaperIs(activity, target) + (chosen ? ", chosen" : "")
               + ": " + where(activity, target, false);
    }

    /** A keyboard's focus on the control {@code what}, then {@code change}: where it stands after it. */
    private static String held(final Activity activity, final String step, final String what, final boolean ring,
                               final Runnable change)
    {
        final View target = control(activity, what);
        assertTrue("a keyboard's focus on " + what, target.requestFocus());
        change.run();
        OnOldAndroid.idle(200);
        return "a keyboard's focus on " + OldAndroidProfile.wallpaperIs(activity, target) + " as " + step + ": "
               + where(activity, target, ring);
    }

    /** A keyboard's step of the slider of {@code setting} by its arrow: whether its row shows the value it says. */
    private static String step(final Activity activity, final String setting)
    {
        final SeekBar slider = (SeekBar) control(activity, "setting:" + setting);
        assertTrue("a keyboard's focus on the slider " + setting, slider.requestFocus());
        final int before = slider.getProgress();
        press(activity, KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals("a step of the slider " + setting, before + 1, slider.getProgress());
        return "a keyboard's step of the slider " + setting + ": " + OldAndroidProfile.sliderShows(activity, setting);
    }

    /**
     * Where a keyboard's focus stands, and whether on {@code was}, the view it stood on; with whether Your photo shows
     * the ring of the work ({@code ring}). The window's focus, as a device's Activity.getCurrentFocus gives it
     * (PhoneWindow.getCurrentFocus): Robolectric's shadow of that method answers null whatever holds the focus.
     */
    private static String where(final Activity activity, final View was, final boolean ring)
    {
        final View now = activity.getWindow().getDecorView().findFocus();
        return (ring ? (OldAndroidProfile.photoRing(activity) ? "with its ring, " : "with no ring, ") : "")
               + OldAndroidProfile.wallpaperIs(activity, now)
               + (now == null ? "" : now == was ? ", the same view" : ", another view");
    }

    /** A keyboard's key {@code code} on the view its focus stands on, and the screen drawn after it. */
    private static void press(final Activity activity, final int code)
    {
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        OnOldAndroid.idle(200);
    }

    private static View control(final Activity activity, final String what)
    {
        final View control = OldAndroidProfile.wallpaperControl(activity, what);
        assertNotNull("no " + what + " on Chat wallpaper", control);
        return control;
    }
}
