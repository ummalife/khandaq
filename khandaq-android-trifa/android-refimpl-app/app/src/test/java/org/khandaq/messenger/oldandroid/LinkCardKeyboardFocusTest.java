package org.khandaq.messenger.oldandroid;

import android.app.Activity;
import android.view.KeyEvent;
import android.view.View;

import com.zoffcc.applications.trifa.OldAndroidProfile;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import androidx.annotation.Nullable;
import androidx.test.platform.app.InstrumentationRegistry;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (APP-13, APP-15 level 6; docs/SPOKEN.md section 4, "A screen drawn anew"): a keyboard's focus on the card of
 * a link, which draws itself again in place (LinkCardFocusTest for TalkBack's). It stays on the very control it stood
 * on when that reads and looks as before: Add to contacts as the screen is left and comes back, also with the words of
 * a failure under it, as the same link comes again, and as the request it sends fails: Off takes the focus from it
 * until the answer, and it comes back to the same view. A control that changed is drawn anew and the focus comes to
 * its new drawing: Show the whole ID and Hide the ID, Open chat once the request went. The test answers Add
 * (OldAndroidProfile.linkCardAnswers): first that the messenger is still loading, then that the request went.
 */
public class LinkCardKeyboardFocusTest extends OnOldAndroid
{
    @Test
    public void a_keyboards_focus_stays_on_a_control_that_reads_and_looks_as_before()
    {
        start(null, "en-US");
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final List<String> steps = new ArrayList<>();
        final Screen screen = new Screen(OldAndroidProfile.linkCard(app(), false));
        final Activity card = screen.activity();
        assertFalse("a keyboard's window", card.getWindow().getDecorView().isInTouchMode());
        OldAndroidProfile.linkCardAnswers(card, app().getString(R.string.add_friend_failed_not_ready), null);
        steps.add(focus(screen, "the screen left and back", screen::leaveAndComeBack));
        steps.add(focus(screen, "the same link again", () -> {
            screen.newIntent(OldAndroidProfile.linkCard(app(), false));
            idle(500);
        }));
        steps.add(enter(screen, OldAndroidProfile.linkCardToggle(card), ""));
        steps.add(enter(screen, OldAndroidProfile.linkCardToggle(card), ""));
        steps.add(enter(screen, OldAndroidProfile.linkCardButton(card), ", which fails"));
        steps.add(focus(screen, "the screen left and back with the failure", screen::leaveAndComeBack));
        steps.add(enter(screen, OldAndroidProfile.linkCardButton(card), ", which goes"));
        screen.close();

        assertEquals(Arrays.asList("a keyboard's focus on Add to contacts, the screen left and back: Add to contacts,"
                                   + " the same view",
                                   "a keyboard's focus on Add to contacts, the same link again: Add to contacts, the"
                                   + " same view",
                                   "a keyboard's Enter on Show the whole ID: Hide the ID, another view",
                                   "a keyboard's Enter on Hide the ID: Show the whole ID, another view",
                                   "a keyboard's Enter on Add to contacts, which fails: Add to contacts, the same view",
                                   "a keyboard's focus on Add to contacts, the screen left and back with the failure:"
                                   + " Add to contacts, the same view",
                                   "a keyboard's Enter on Add to contacts, which goes: Open chat, another view"),
                     steps);
    }

    /** A keyboard's focus on Add to contacts, then {@code change}, {@code what} it is: where the focus stands then. */
    private static String focus(final Screen screen, final String what, final Runnable change)
    {
        final Activity card = screen.activity();
        final View add = OldAndroidProfile.linkCardButton(card);
        assertNotNull("no Add to contacts on the card", add);
        assertTrue("a keyboard's focus on Add to contacts", add.requestFocus());
        change.run();
        return "a keyboard's focus on " + OldAndroidProfile.linkCardIs(add) + ", " + what + ": " + where(card, add);
    }

    /** A keyboard's Enter on {@code target}: where its focus stands once the card is drawn after it. */
    private static String enter(final Screen screen, @Nullable final View target, final String which)
    {
        assertNotNull("no such control on the card", target);
        final Activity card = screen.activity();
        final String name = OldAndroidProfile.linkCardIs(target);
        assertTrue("a keyboard's focus on " + name, target.requestFocus());
        card.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER));
        card.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER));
        idle(200);
        return "a keyboard's Enter on " + name + which + ": " + where(card, target);
    }

    /**
     * Where a keyboard's focus stands, and whether on {@code was}, the view it stood on: the window's focus, as a
     * device's Activity.getCurrentFocus gives it (ColoursColumnKeyboardFocusTest.where).
     */
    private static String where(final Activity card, final View was)
    {
        final View now = card.getWindow().getDecorView().findFocus();
        return OldAndroidProfile.linkCardIs(now)
               + (now == null ? "" : now == was ? ", the same view" : ", another view");
    }
}
