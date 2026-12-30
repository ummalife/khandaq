package org.khandaq.messenger.oldandroid;

import android.view.accessibility.AccessibilityManager;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 56, APP-15 level 5; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the screen of an
 * import keeps the focus on its warnings through Fix and Keep, as Your colours does (ColoursFocusTest). A Fix drew the
 * whole preview again and a Keep its warnings, and the warnings are drawn again as their fixes come: the app gave
 * TalkBack's focus nowhere, and a keyboard's fell to the first control of the screen. Now the focus comes to the
 * warning that stands in the place of the one fixed or kept: its words for TalkBack, its Fix for a keyboard, and the
 * preview when none is left there. While the fixes are worked out a warning has no Fix: a keyboard's focus waits on its
 * Keep or on the preview and comes to its Fix as they come, unless it is moved meanwhile. Level 5g: a focus moved
 * meanwhile stays where it was moved, also from the Keep to the preview; the warnings are drawn again in place as the
 * fixes come, so a focus that stands on a warning's words stays on them, and TalkBack is told nothing again; a Keep
 * that stays as they are drawn keeps the warning now in its place. The steps: WarningFocusSteps. A look by day with
 * four warnings: Their messages blend, the menu and headers are hard to read, and two of the screens hold Apply.
 */
public class ImportFocusTest extends OnOldAndroid
{
    private static final String FOUR = "{\"base\":\"air\",\"light\":{\"bubble-other\":\"#eef1f5\",\"bars\":\"#808080\","
                                       + "\"screens\":\"#1c252f\"}}";

    @Test
    public void fix_and_keep_leave_the_focus_on_the_warning_in_their_place() throws Exception
    {
        start(null, "en-US");
        final List<String> steps = new ArrayList<>();

        // A keyboard: Enter on a Fix whose next warning has only Keep while the fixes are worked out, on a Fix whose
        // next one holds Apply and has nothing, and on the Fix of the last.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final Screen keyboard = byKeyboard();
        steps.add(WarningFocusSteps.byKeyboard(keyboard, 0, true));
        steps.add(WarningFocusSteps.byKeyboard(keyboard, 0, true));
        steps.add(WarningFocusSteps.byKeyboard(keyboard, 1, true));
        keyboard.close();

        // A keyboard's focus moved while the fixes are worked out: Enter on the Fix of the menu and headers, where the
        // warning that comes to its place holds Apply and has nothing yet, so the focus waits on the preview; from
        // there it is moved to the Keep of Their messages blend.
        final Screen moved = byKeyboard();
        steps.add(WarningFocusSteps.movedMeanwhile(moved, 1,
                                                   activity -> OldAndroidProfile.warningButton(activity, 0, false)));
        moved.close();

        // The other way: Enter on the Fix of Their messages blend, the focus waits on the Keep of the menu and headers,
        // which comes to its place, and is moved from there to the preview.
        final Screen toPreview = byKeyboard();
        steps.add(WarningFocusSteps.movedMeanwhile(toPreview, 0, OldAndroidProfile::preview));
        toPreview.close();

        // Enter on the Keep of the first warning, and again on the Keep of the one that came to its place.
        final Screen twice = byKeyboard();
        steps.add(WarningFocusSteps.keptTwice(twice));
        twice.close();

        // TalkBack: a double tap on a Keep, on the Fix of the first warning and on the Fix of the last; then, with
        // the frames on the clock, on the Fix of the first warning with the focus moved to the preview before the
        // fixes come, and on the Fix of the next with the focus left on the words of the warning in its place.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final AccessibilityManager accessibility = ShadowAccessibilityManager.getInstance(app());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        try
        {
            final Screen spoken = open();
            steps.add(WarningFocusSteps.byTalkBack(spoken, accessibility, 1, false));
            steps.add(WarningFocusSteps.byTalkBack(spoken, accessibility, 0, true));
            steps.add(WarningFocusSteps.byTalkBack(spoken, accessibility, 1, true));
            spoken.close();
            final Screen clock = open();
            steps.add(WarningFocusSteps.onTheClock(clock, accessibility, 0, OldAndroidProfile::preview));
            steps.add(WarningFocusSteps.onTheClock(clock, accessibility, 0, null));
            clock.close();
        }
        finally
        {
            shadowOf(accessibility).setTouchExplorationEnabled(false);
            shadowOf(accessibility).setEnabled(false);
        }

        assertEquals(Arrays.asList("a keyboard's Fix of 0: the Fix of 0, of 3 warnings",
                                   "a keyboard's Fix of 0: the Fix of 0, of 2 warnings",
                                   "a keyboard's Fix of 1: the preview, of 0 warnings",
                                   "a keyboard's Fix of 1, moved from the preview to the Keep of 0: the Keep of 0, of 3"
                                   + " warnings",
                                   "a keyboard's Fix of 0, moved from the Keep of 0 to the preview: the preview, of 3"
                                   + " warnings",
                                   "a keyboard's Keep of 0, twice: the Fix of 0, of 2 warnings",
                                   "TalkBack's Keep of 1: [the words of 1], of 3 warnings",
                                   "TalkBack's Fix of 0: [the words of 0], of 2 warnings",
                                   "TalkBack's Fix of 1: [the preview], of 0 warnings",
                                   "TalkBack's Fix of 0: the words of 0 in 1 frame, moved to the preview; the preview"
                                   + " as the fixes come, the same view; then [], of 3 warnings",
                                   "TalkBack's Fix of 0: the words of 0 in 1 frame; the words of 0 as the fixes come,"
                                   + " the same view; then [], of 2 warnings"), steps);
    }

    /** The screen of an import of the look with four warnings, their fixes known. */
    private static Screen open()
    {
        final Screen screen = new Screen(OldAndroidProfile.importOf(app(), FOUR));
        screen.await("the preview of the look", () -> OldAndroidProfile.previewShown(screen.activity()));
        WarningFocusSteps.settle(screen);
        assertEquals("the warnings of the look", 4, OldAndroidProfile.warningWords(screen.activity()).size());
        return screen;
    }

    /** The same, in a keyboard's window. */
    private static Screen byKeyboard()
    {
        final Screen screen = open();
        assertFalse("a keyboard's window", screen.activity().getWindow().getDecorView().isInTouchMode());
        return screen;
    }
}
