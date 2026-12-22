package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.os.Looper;

import androidx.activity.ComponentActivity;
import androidx.activity.ComponentDialog;
import androidx.lifecycle.LifecycleRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 38): a sheet goes with the screen it stands over (AirSheet.ClosesWithScreen): AirSheet's dialog and
 * AttachSheet's, which follow their screen as the dialog here does (pinned on their sources in AirSheetWiringTest). On
 * the emulator the sheet of Attach stayed up over About as it went, and Android logged WindowLeaked, added by
 * AttachSheet.showWhole; AirSheet's sheet beside it went with About.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ClosesWithScreenTest
{
    /** A dialog over its screen as the sheets are: it follows the screen from its onStart to its onStop. */
    static final class Sheet extends ComponentDialog
    {
        final AirSheet.ClosesWithScreen withScreen;
        int dismissed;

        Sheet(final Activity screen)
        {
            super(screen);
            withScreen = new AirSheet.ClosesWithScreen(this, screen);
            setOnDismissListener(d -> dismissed++);
        }

        @Override
        protected void onStart()
        {
            super.onStart();
            withScreen.follow(true);
        }

        @Override
        protected void onStop()
        {
            withScreen.follow(false);
            super.onStop();
        }
    }

    private ActivityController<ComponentActivity> controller;
    private ComponentActivity screen;
    /** What the screen's lifecycle held before any sheet. */
    private int observersBefore;

    @Before
    public void setUp()
    {
        controller = Robolectric.buildActivity(ComponentActivity.class).setup();
        screen = controller.get();
        observersBefore = observers();
    }

    @Test
    public void a_sheet_up_goes_as_its_screen_goes_and_not_before()
    {
        final Sheet sheet = new Sheet(screen);
        sheet.show();
        idle();
        assertTrue(sheet.isShowing());

        controller.pause().stop();
        idle();
        assertTrue("a screen stopped (another over it, the phone's screen off) keeps its sheet", sheet.isShowing());

        controller.destroy();
        idle();
        assertFalse("the screen went, and so did its sheet", sheet.isShowing());
        assertEquals("closed once", 1, sheet.dismissed);
    }

    @Test
    public void a_sheet_follows_its_screen_only_while_it_is_up()
    {
        final Sheet sheet = new Sheet(screen);
        assertEquals("not from its making", observersBefore, observers());
        sheet.show();
        idle();
        assertEquals(observersBefore + 1, observers());
        sheet.dismiss();
        idle();
        assertEquals("closed, it lets go of its screen", observersBefore, observers());

        controller.pause().stop().destroy();
        idle();
        assertEquals("closed by the person, it is not closed again", 1, sheet.dismissed);
    }

    @Test
    public void a_sheet_shown_again_follows_its_screen_again()
    {
        final Sheet sheet = new Sheet(screen);
        sheet.show();
        sheet.dismiss();
        sheet.show();
        idle();
        assertEquals("one follower, not one for each showing", observersBefore + 1, observers());

        controller.pause().stop().destroy();
        idle();
        assertFalse(sheet.isShowing());
        assertEquals(2, sheet.dismissed);
    }

    /** A screen with no lifecycle to follow: the sheet is left as it was, as before. */
    @Test
    public void over_a_screen_with_no_lifecycle_nothing_is_followed()
    {
        final Activity plain = Robolectric.buildActivity(Activity.class).setup().get();
        final Dialog dialog = new Dialog(plain);
        final AirSheet.ClosesWithScreen withScreen = new AirSheet.ClosesWithScreen(dialog, plain);
        dialog.show();
        withScreen.follow(true);
        withScreen.follow(false);
        assertTrue(dialog.isShowing());
        dialog.dismiss();
    }

    private int observers()
    {
        return ((LifecycleRegistry) screen.getLifecycle()).getObserverCount();
    }

    private static void idle()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }
}
