package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.robolectric.shadows.ShadowAccessibilityManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 56, APP-15 level 5; docs/PARITY-settings.md, Appearance, "Where the focus stays"): the screen of an
 * import keeps the focus on its warnings through Fix and Keep, as Your colours does. A Fix drew the whole preview again
 * and a Keep its warnings, and the warnings are drawn again as their fixes come: the app gave TalkBack's focus nowhere,
 * and a keyboard's fell to the first control of the screen. Now the focus comes to the warning that stands in the
 * place of the one fixed or kept: its words for TalkBack, its Fix for a keyboard, and the preview when none is left
 * there. While the fixes are worked out a warning has no Fix: a keyboard's focus waits on its Keep or on the preview
 * and comes to its Fix as they come, unless it is moved meanwhile. Each step holds the fixes back until the screen has
 * drawn itself after it, so the wait for them is part of the step. A look by day with four warnings: Their messages
 * blend, the menu and headers are hard to read, and two of the screens hold Apply.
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
        final Screen keyboard = open();
        assertFalse("a keyboard's window", keyboard.activity().getWindow().getDecorView().isInTouchMode());
        steps.add(byKeyboard(keyboard, 0, true));
        steps.add(byKeyboard(keyboard, 0, true));
        steps.add(byKeyboard(keyboard, 1, true));
        keyboard.close();

        // A keyboard's focus moved while the fixes are worked out: Enter on the Fix of the menu and headers, where the
        // warning that comes to its place holds Apply and has nothing yet, so the focus waits on the preview; from
        // there it is moved to the Keep of Their messages blend.
        final Screen moved = open();
        assertFalse("a keyboard's window", moved.activity().getWindow().getDecorView().isInTouchMode());
        steps.add(movedMeanwhile(moved));
        moved.close();

        // TalkBack: a double tap on a Keep, on the Fix of the first warning and on the Fix of the last.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true);
        final AccessibilityManager accessibility = ShadowAccessibilityManager.getInstance(app());
        shadowOf(accessibility).setEnabled(true);
        shadowOf(accessibility).setTouchExplorationEnabled(true);
        try
        {
            final Screen spoken = open();
            steps.add(byTalkBack(spoken, accessibility, 1, false));
            steps.add(byTalkBack(spoken, accessibility, 0, true));
            steps.add(byTalkBack(spoken, accessibility, 1, true));
            spoken.close();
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
                                   "TalkBack's Keep of 1: [the words of 1], of 3 warnings",
                                   "TalkBack's Fix of 0: [the words of 0], of 2 warnings",
                                   "TalkBack's Fix of 1: [the preview], of 0 warnings"), steps);
    }

    /** The screen of an import of the look with four warnings, their fixes known. */
    private static Screen open()
    {
        final Screen screen = new Screen(OldAndroidProfile.importOf(app(), FOUR));
        screen.await("the preview of the look", () -> OldAndroidProfile.previewShown(screen.activity()));
        settle(screen);
        assertEquals("the warnings of the look", 4, OldAndroidProfile.warningWords(screen.activity()).size());
        return screen;
    }

    /** A keyboard's Enter on the Fix ({@code fix}) or the Keep of the warning in {@code place}: where its focus is. */
    private static String byKeyboard(final Screen screen, final int place, final boolean fix)
    {
        final Activity activity = screen.activity();
        final Runnable release = enter(activity, place, fix);
        release.run();
        settle(screen);
        return "a keyboard's " + step(place, fix) + ": " + where(activity);
    }

    /**
     * A keyboard's Enter on the Fix of the warning in place 1, and its focus moved to the Keep of the warning in place
     * 0 before the fixes come: where it waited, and where it is.
     */
    private static String movedMeanwhile(final Screen screen)
    {
        final Activity activity = screen.activity();
        final Runnable release = enter(activity, 1, true);
        final String waited = OldAndroidProfile.keyboardFocus(activity);
        assertTrue("a keyboard's focus moved", button(activity, 0, false).requestFocus());
        release.run();
        settle(screen);
        return "a keyboard's " + step(1, true) + ", moved from " + waited + " to the " + step(0, false) + ": "
               + where(activity);
    }

    /**
     * A keyboard's Enter on the Fix ({@code fix}) or the Keep of the warning in {@code place}, and the screen drawn
     * after it; the fixes it asks for are held until the Runnable given back runs.
     */
    private static Runnable enter(final Activity activity, final int place, final boolean fix)
    {
        assertTrue("a keyboard's focus on it", button(activity, place, fix).requestFocus());
        final Runnable release = OldAndroidProfile.holdFixes(activity);
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        activity.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        idle(200);
        return release;
    }

    /** Where a keyboard's focus stands, and how many warnings the screen shows. */
    private static String where(final Activity activity)
    {
        return OldAndroidProfile.keyboardFocus(activity) + ", of " + OldAndroidProfile.warningWords(activity).size()
               + " warnings";
    }

    /**
     * TalkBack's double tap on the Fix ({@code fix}) or the Keep of the warning in {@code place}: what TalkBack's focus
     * was given to then, in turn, one name for each run of the same.
     */
    private static String byTalkBack(final Screen screen, final AccessibilityManager accessibility, final int place,
                                     final boolean fix)
    {
        final Activity activity = screen.activity();
        final View button = button(activity, place, fix);
        assertTrue("TalkBack's focus on it",
                   button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
        final int before = shadowOf(accessibility).getSentAccessibilityEvents().size();
        final Runnable release = OldAndroidProfile.holdFixes(activity);
        assertTrue("a double tap", button.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        idle(200);
        release.run();
        settle(screen);
        // A window of Robolectric is not shown, and ViewRootImpl takes TalkBack's focus off such a window at its next
        // traversal: the events tell where it went (AppearanceFocusTest).
        final List<AccessibilityEvent> events = shadowOf(accessibility).getSentAccessibilityEvents();
        final List<String> given = new ArrayList<>();
        for (int i = before; i < events.size(); i++)
        {
            final AccessibilityEvent event = events.get(i);
            if (event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
            {
                final String what = OldAndroidProfile.whatSays(
                        activity, event.getText().isEmpty() ? null : event.getText().get(0),
                        event.getContentDescription());
                if (given.isEmpty() || !given.get(given.size() - 1).equals(what))
                {
                    given.add(what);
                }
            }
        }
        return "TalkBack's " + step(place, fix) + ": " + given + ", of "
               + OldAndroidProfile.warningWords(activity).size() + " warnings";
    }

    private static View button(final Activity activity, final int place, final boolean fix)
    {
        final View button = OldAndroidProfile.warningButton(activity, place, fix);
        assertNotNull("no " + step(place, fix) + " in " + OldAndroidProfile.warningWords(activity), button);
        return button;
    }

    /** The fixes of the warnings shown known, and drawn. */
    private static void settle(final Screen screen)
    {
        screen.await("the fixes of the warnings", () -> OldAndroidProfile.fixesKnown(screen.activity()));
        idle(200);
    }

    private static String step(final int place, final boolean fix)
    {
        return (fix ? "Fix" : "Keep") + " of " + place;
    }
}
