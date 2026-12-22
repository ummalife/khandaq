package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.os.Build;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;

import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 38): Esc of a hardware keyboard closes a sheet as Back does, one Back for one Esc, on Android 12 as on
 * 13 and 14. The app takes the system's Back itself (android:enableOnBackInvokedCallback="true"), and from Android 13
 * on a dialog then leaves Esc alone; on the emulator (Android 13) Esc left the update window up and Back closed it. The
 * dialogs here take Esc as AirSheet's and AttachSheet's do (AirSheet.escapeIsBack, pinned on their sources in
 * AirSheetWiringTest); the unit tests read no manifest of the app, so the flag is set here as the manifest sets it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {32, 33, 34})
public class AirSheetEscapeTest
{
    private Activity screen;

    @Before
    public void setUp()
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        {
            ReflectionHelpers.callInstanceMethod(RuntimeEnvironment.getApplication().getApplicationInfo(),
                                                 "setEnableOnBackInvokedCallback",
                                                 ReflectionHelpers.ClassParameter.from(boolean.class, true));
        }
        screen = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @Test
    public void esc_closes_the_sheet_as_back_does()
    {
        final ComponentDialog sheet = sheet();
        final int[] cancelled = {0};
        sheet.setOnCancelListener(d -> cancelled[0]++);
        show(sheet);
        press(sheet, KeyEvent.KEYCODE_ESCAPE);
        assertFalse(sheet.isShowing());
        assertEquals("cancelled, as by Back: the update window takes that for Later", 1, cancelled[0]);
    }

    /** Below 13 Dialog.onKeyUp takes Esc for Back itself: Esc must not reach it as well, or it goes back twice. */
    @Test
    public void one_esc_is_one_back_on_each_android()
    {
        final ComponentDialog sheet = sheet();
        show(sheet);
        final int[] backs = {0};
        sheet.getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                backs[0]++;
            }
        });
        press(sheet, KeyEvent.KEYCODE_ESCAPE);
        assertEquals(1, backs[0]);
        assertTrue("the callback took the Back", sheet.isShowing());
    }

    @Test
    public void a_sheet_held_open_stays_as_with_back()
    {
        final ComponentDialog sheet = sheet();
        sheet.setCancelable(false);
        show(sheet);
        press(sheet, KeyEvent.KEYCODE_ESCAPE);
        assertTrue(sheet.isShowing());
    }

    @Test
    public void other_keys_go_on_as_before()
    {
        final ComponentDialog sheet = sheet();
        show(sheet);
        press(sheet, KeyEvent.KEYCODE_ENTER);
        press(sheet, KeyEvent.KEYCODE_TAB);
        assertTrue(sheet.isShowing());
        assertFalse(AirSheet.escapeIsBack(sheet, KeyEvent.KEYCODE_ENTER, new KeyEvent(KeyEvent.ACTION_UP,
                                                                                      KeyEvent.KEYCODE_ENTER)));
        // An Esc whose press the dialog did not see is no Back.
        assertFalse(AirSheet.escapeIsBack(sheet, KeyEvent.KEYCODE_ESCAPE, new KeyEvent(KeyEvent.ACTION_UP,
                                                                                       KeyEvent.KEYCODE_ESCAPE)));
        assertTrue(sheet.isShowing());
    }

    /** What the sheets had: a plain dialog keeps Esc from Android 13 on; below 13 the platform closes it. */
    @Test
    public void a_plain_dialog_keeps_esc_from_android_13_on()
    {
        final ComponentDialog plain = new ComponentDialog(screen, android.R.style.Theme_DeviceDefault_Dialog);
        plain.setContentView(new View(screen));
        show(plain);
        press(plain, KeyEvent.KEYCODE_ESCAPE);
        assertEquals(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU, plain.isShowing());
    }

    /** A dialog that takes Esc as AirSheet's and AttachSheet's. */
    private ComponentDialog sheet()
    {
        final ComponentDialog sheet = new ComponentDialog(screen, android.R.style.Theme_DeviceDefault_Dialog)
        {
            @Override
            public boolean onKeyUp(final int keyCode, @NonNull final KeyEvent event)
            {
                return AirSheet.escapeIsBack(this, keyCode, event) || super.onKeyUp(keyCode, event);
            }
        };
        sheet.setContentView(new View(screen));
        return sheet;
    }

    /** The dialog up, its window on the screen: a key is tracked from its press to its release only there. */
    private static void show(final Dialog dialog)
    {
        dialog.show();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(dialog.getWindow().getDecorView().isAttachedToWindow());
    }

    /** A key pressed and let go on the dialog's window, as a hardware keyboard's. */
    private static void press(final Dialog dialog, final int keyCode)
    {
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        dialog.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        shadowOf(Looper.getMainLooper()).idle();
    }
}
