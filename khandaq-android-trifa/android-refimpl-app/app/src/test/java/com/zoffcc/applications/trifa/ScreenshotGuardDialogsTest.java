package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 18, A12b; DESIGN-spaces.md 9.7): a dialog, a sheet and a popup are windows of their own. With Block
 * screenshots on, each is kept out of screenshots as the screen it opens over; with it off, none is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ScreenshotGuardDialogsTest
{
    private Application app;
    private SharedPreferences prefs;
    private Activity screen;
    private Context themed;
    private PopupWindow popup;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        ScreenshotGuard.register(app);
        screen = Robolectric.buildActivity(Activity.class).setup().get();
        // The dialogs of the app are made in the app's theme, around the screen they open over.
        themed = new ContextThemeWrapper(screen, R.style.AppTheme);
        takeAppCompatsFirstCheck();
    }

    /**
     * AppCompat checks once per process, on the first drawable it loads, that vector drawables load, with a drawable
     * that the resources Robolectric loads here lack; it does not check again, whether the check passed or not. A
     * first dialog made here takes that check, so each test reads the window it is about.
     */
    private void takeAppCompatsFirstCheck()
    {
        try
        {
            new ScreenshotGuard.DialogBuilder(themed).create();
        }
        catch (Resources.NotFoundException firstCheck)
        {
            // The one check, as described above.
        }
    }

    @After
    public void tearDown()
    {
        if (popup != null && popup.isShowing())
        {
            popup.dismiss();
        }
    }

    private void blockScreenshots(final boolean on)
    {
        prefs.edit().putBoolean(ScreenshotGuard.PREF_KEY, on).commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static boolean secure(final Dialog dialog)
    {
        final Window window = dialog.getWindow();
        assertNotNull(window);
        return (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    private static boolean secure(final PopupWindow popup)
    {
        final ViewGroup.LayoutParams params = popup.getContentView().getRootView().getLayoutParams();
        assertTrue(params instanceof WindowManager.LayoutParams);
        return (((WindowManager.LayoutParams) params).flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    private PopupWindow showPopup()
    {
        final TextView words = new TextView(screen);
        words.setText("@Amina");
        popup = new PopupWindow(words, 200, 100, true);
        popup.showAtLocation(screen.getWindow().getDecorView(), Gravity.NO_GRAVITY, 0, 0);
        shadowOf(Looper.getMainLooper()).idle();
        return popup;
    }

    @Test
    public void an_alert_dialog_of_the_builder_is_marked_when_it_is_made()
    {
        blockScreenshots(true);
        // show() makes the dialog by create() as well (AlertDialog.Builder of AndroidX and of the platform); AppCompat
        // cannot draw a dialog here, so the one shown is the platform's, below.
        assertTrue(secure(new ScreenshotGuard.DialogBuilder(themed).setMessage("Delete this chat?").create()));
    }

    @Test
    public void a_dialog_of_the_platform_builder_is_marked_made_and_shown()
    {
        blockScreenshots(true);
        assertTrue(secure(new ScreenshotGuard.PlatformDialogBuilder(screen).setMessage("Open the file?").create()));
        final Dialog shown = new ScreenshotGuard.PlatformDialogBuilder(screen).setMessage("Open the file?").show();
        assertTrue(secure(shown));
        shown.dismiss();
    }

    @Test
    public void with_the_setting_off_no_dialog_is_marked()
    {
        assertFalse(secure(new ScreenshotGuard.DialogBuilder(themed).setMessage("Delete this chat?").create()));
        assertFalse(secure(new ScreenshotGuard.PlatformDialogBuilder(screen).setMessage("Open the file?").create()));
        final Dialog plain = new Dialog(screen);
        ScreenshotGuard.mark(plain);
        assertFalse(secure(plain));
    }

    @Test
    public void a_sheet_and_a_plain_dialog_are_marked_where_they_are_made()
    {
        blockScreenshots(true);
        final BottomSheetDialog sheet = AttachSheet.create(themed);
        assertTrue(secure(sheet));
        final Dialog plain = new Dialog(screen, android.R.style.Theme_DeviceDefault_NoActionBar);
        ScreenshotGuard.mark(plain);
        assertTrue(secure(plain));
    }

    @Test
    public void a_popup_does_not_take_the_mark_of_the_screen_under_it_so_it_is_marked_itself()
    {
        blockScreenshots(true);
        final View decor = screen.getWindow().getDecorView();
        assertTrue((screen.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
        assertNotNull(decor);
        showPopup();
        assertFalse("a popup's own window does not carry the screen's mark", secure(popup));
        ScreenshotGuard.mark(popup);
        assertTrue(secure(popup));
    }

    @Test
    public void with_the_setting_off_a_popup_is_left_as_it_is()
    {
        showPopup();
        ScreenshotGuard.mark(popup);
        assertFalse(secure(popup));
    }
}
