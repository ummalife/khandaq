package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;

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
 * KHANDAQ (task 56, APP-15 level 6; docs/PARITY-settings.md, Appearance, "Where the focus stays"): a keyboard's focus
 * on Your colours, which draws its column in place (ColoursColumnFocusTest for TalkBack's). It stays on the very
 * control it stood on when that reads and looks as before: Theme's or a colour chosen, pressed again; the side chosen,
 * pressed again, draws nothing. A control that changed is drawn anew and the focus comes to its new drawing: a colour
 * chosen now, the side edited; a warning's Fix gives it to the Fix of the warning now in its place once the fixes
 * come (ColoursFocusTest), and Cancel to the control chosen last. Then a chip with a pill drawn again in place on a
 * screen from right to left: the pill's padding is set by its start and its end, which differ. The screen opens as it
 * is made again on the colours of a day with four warnings (ColoursFocusTest).
 */
public class ColoursColumnKeyboardFocusTest extends OnOldAndroid
{
    private static final String FOUR = "{\"bubble-other\":\"#eef1f5\",\"bars\":\"#808080\",\"screens\":\"#1c252f\"}";

    @Test
    public void a_keyboards_focus_stays_on_a_control_that_reads_and_looks_as_before()
    {
        start(null, "en-US");
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final List<String> steps = new ArrayList<>();
        final Screen screen = new Screen(OldAndroidProfile.yourColours(app()), OldAndroidProfile.yourColoursKept(FOUR));
        WarningFocusSteps.settle(screen);
        final Activity activity = screen.activity();
        assertFalse("a keyboard's window", activity.getWindow().getDecorView().isInTouchMode());
        assertEquals("the warnings of the colours", 4, OldAndroidProfile.warningWords(activity).size());
        steps.add(enter(screen, "warning:0:fix", false));
        steps.add(enter(screen, "accent:themes", true));
        steps.add(enter(screen, "accent:0", false));
        steps.add(enter(screen, "accent:0", true));
        steps.add(enter(screen, "side:1", false));
        steps.add(enter(screen, "side:1", true));
        steps.add(cancel(screen));

        steps.add("a chip with a pill, from right to left, drawn again: "
                  + OldAndroidProfile.pillFromRightToLeftDrawnAgain(activity));
        screen.close();

        assertEquals(Arrays.asList("a keyboard's Enter on the Fix of 0: the Fix of 0, another view",
                                   "a keyboard's Enter on Theme's of Accent, chosen: Theme's of Accent, the same view",
                                   "a keyboard's Enter on the swatch 0 of Accent: the swatch 0 of Accent, another view",
                                   "a keyboard's Enter on the swatch 0 of Accent, chosen: the swatch 0 of Accent, the"
                                   + " same view",
                                   "a keyboard's Enter on Dark: Dark, another view",
                                   "a keyboard's Enter on Dark, chosen: Dark, the same view",
                                   "a keyboard's Enter on Cancel: the bar goes; Dark, another view",
                                   "a chip with a pill, from right to left, drawn again: it stays; its pill stays"),
                     steps);
    }

    /**
     * A keyboard's Enter on the control {@code what} (coloursControl), the one chosen for {@code chosen}: where its
     * focus stands once the fixes of the colours now chosen come.
     */
    private static String enter(final Screen screen, final String what, final boolean chosen)
    {
        final Activity activity = screen.activity();
        final View target = OldAndroidProfile.coloursControl(activity, what);
        assertNotNull("no " + what + " on Your colours", target);
        assertEquals(what + " chosen", chosen, target.isSelected());
        final String name = OldAndroidProfile.coloursIs(activity, target);
        assertTrue("a keyboard's focus on " + what, target.requestFocus());
        press(screen);
        return "a keyboard's Enter on " + name + (chosen ? ", chosen" : "") + ": " + where(activity, target);
    }

    /** A keyboard's Enter on Cancel of the bar: whether the bar goes, and where its focus stands then. */
    private static String cancel(final Screen screen)
    {
        final Activity activity = screen.activity();
        final View target = OldAndroidProfile.coloursCancel(activity);
        assertNotNull("no Cancel on Your colours", target);
        assertTrue("the bar shown", OldAndroidProfile.coloursBarShown(activity));
        assertTrue("a keyboard's focus on Cancel", target.requestFocus());
        press(screen);
        return "a keyboard's Enter on Cancel: " + (OldAndroidProfile.coloursBarShown(activity) ? "the bar stays; "
                                                                                                : "the bar goes; ")
               + where(activity, target);
    }

    /**
     * Where a keyboard's focus stands, and whether on {@code was}, the view it stood on: the window's focus, as a
     * device's Activity.getCurrentFocus gives it (WallpaperKeyboardFocusTest.where).
     */
    private static String where(final Activity activity, final View was)
    {
        final View now = activity.getWindow().getDecorView().findFocus();
        return OldAndroidProfile.coloursIs(activity, now)
               + (now == null ? "" : now == was ? ", the same view" : ", another view");
    }

    /** A keyboard's Enter on the view its focus stands on; the screen drawn after it, and the fixes come. */
    private static void press(final Screen screen)
    {
        final Activity activity = screen.activity();
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        OnOldAndroid.idle(200);
        WarningFocusSteps.settle(screen);
    }
}
