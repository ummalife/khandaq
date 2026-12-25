package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.TimePickerDialog;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

import androidx.activity.ComponentDialog;
import androidx.activity.OnBackPressedCallback;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A-58, design/DESIGN.md "Esc closes a dialog as Back does"): Esc of a hardware keyboard closes
 * a dialog as Back does, on Android 11 and 12 as on 13 and 14, one Back for one Esc wherever the focus is in it; a
 * dialog held open stays. The app takes the system's Back itself (android:enableOnBackInvokedCallback="true"; the unit
 * tests read no manifest of the app, so the flag is set here as the manifest sets it), and from Android 13 on a dialog
 * then left Esc alone. A key goes in where ViewRootImpl hands it to a window, its decor's dispatchKeyEvent: the
 * dialog's key listener, its views, then the dialog's own onKeyDown and onKeyUp with the window's dispatcher state.
 * AppCompat cannot draw its AlertDialog in the unit tests (the resources of the libraries are not loaded here); the
 * AlertDialog of AirUi.showDialog is a ComponentDialog, as the dialog asked below, and AirDialogEscapeWiringTest pins
 * that showDialog gives it AirUi.escapeIsBack.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 32, 33, 34})
public class AirDialogEscapeTest
{
    @Rule
    public final Screens screens = new Screens();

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
        screen = screens.build(Activity.class).setup().get();
    }

    /** What every dialog of AirUi.showDialog is: AndroidX's AlertDialog, a ComponentDialog with its own Back. */
    @Test
    public void the_alert_dialog_of_air_ui_is_a_component_dialog()
    {
        assertTrue(ComponentDialog.class.isAssignableFrom(androidx.appcompat.app.AlertDialog.class));
    }

    @Test
    public void esc_closes_the_dialog_as_back_does_with_the_focus_on_a_button()
    {
        final Asked asked = new Asked(screen);
        // A keyboard's focus, as after its first key.
        asked.verb.setFocusableInTouchMode(true);
        show(asked.dialog);
        assertTrue(asked.verb.requestFocus());
        press(asked.dialog, KeyEvent.KEYCODE_ESCAPE);
        assertFalse(asked.dialog.isShowing());
        assertEquals("cancelled, as by Back", 1, asked.cancelled[0]);
        assertEquals("Esc does not choose the button it is on", 0, asked.chosen[0]);
    }

    @Test
    public void esc_closes_the_dialog_with_the_focus_in_its_field()
    {
        final Asked asked = new Asked(screen);
        show(asked.dialog);
        assertTrue(asked.field.requestFocus());
        press(asked.dialog, KeyEvent.KEYCODE_ESCAPE);
        assertFalse(asked.dialog.isShowing());
        assertEquals(1, asked.cancelled[0]);
    }

    /** A key held down repeats its press; it is one Back all the same, as its release comes. */
    @Test
    public void esc_held_down_is_one_back()
    {
        final Asked asked = new Asked(screen);
        final int[] backs = counted(asked.dialog);
        show(asked.dialog);
        final long down = SystemClock.uptimeMillis();
        for (int repeat = 0; repeat < 3; repeat++)
        {
            send(asked.dialog, new KeyEvent(down, down + 50L * repeat, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE,
                                            repeat));
            assertEquals("no Back while the key is down", 0, backs[0]);
        }
        send(asked.dialog, new KeyEvent(down, down + 500, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0));
        assertEquals(1, backs[0]);
        assertTrue("the callback took the Back", asked.dialog.isShowing());
    }

    /**
     * Below 13 Dialog.onKeyUp takes Esc for Back itself: Esc must not reach it as well, or the dialog goes back twice,
     * a ComponentDialog by its dispatcher as a dialog of the platform by its own Back.
     */
    @Test
    public void one_esc_is_one_back_on_each_android()
    {
        final Asked asked = new Asked(screen);
        final int[] backs = counted(asked.dialog);
        show(asked.dialog);
        press(asked.dialog, KeyEvent.KEYCODE_ESCAPE);
        assertEquals(1, backs[0]);

        final int[] platformBacks = {0};
        final Dialog platform = new Dialog(screen, android.R.style.Theme_DeviceDefault_Dialog)
        {
            @Override
            @SuppressWarnings("deprecation")
            public void onBackPressed()
            {
                platformBacks[0]++;
            }
        };
        platform.setContentView(new View(screen));
        AirUi.escapeIsBack(platform);
        show(platform);
        press(platform, KeyEvent.KEYCODE_ESCAPE);
        assertEquals(1, platformBacks[0]);
    }

    @Test
    public void a_dialog_held_open_stays_as_with_back()
    {
        final Asked asked = new Asked(screen);
        asked.dialog.setCancelable(false);
        show(asked.dialog);
        press(asked.dialog, KeyEvent.KEYCODE_ESCAPE);
        assertTrue(asked.dialog.isShowing());
        assertEquals(0, asked.cancelled[0]);
    }

    /**
     * The dialogs of the platform are no ComponentDialog: Esc goes back on them by the platform's own Back of a dialog,
     * which leaves one held open up. The full screen of a QR code is such a Dialog, and the date and the time of Mute
     * are the platform's pickers.
     */
    @Test
    public void a_dialog_of_the_platform_closes_on_esc_unless_it_is_held_open()
    {
        for (final boolean held : new boolean[]{false, true})
        {
            for (final Map.Entry<String, Dialog> made : platformDialogs().entrySet())
            {
                final Dialog dialog = made.getValue();
                final int[] cancelled = {0};
                dialog.setOnCancelListener(d -> cancelled[0]++);
                dialog.setCancelable(!held);
                AirUi.escapeIsBack(dialog);
                show(dialog);
                press(dialog, KeyEvent.KEYCODE_ESCAPE);
                assertEquals(made.getKey() + (held ? ", held open" : ""), held, dialog.isShowing());
                assertEquals(made.getKey(), held ? 0 : 1, cancelled[0]);
                dialog.dismiss();
            }
        }
    }

    /** A release whose press the dialog did not see, or one the system cancelled, is no Back. */
    @Test
    public void only_a_whole_press_is_a_back()
    {
        final Asked asked = new Asked(screen);
        final int[] backs = counted(asked.dialog);
        show(asked.dialog);
        final long at = SystemClock.uptimeMillis();
        send(asked.dialog, new KeyEvent(at, at, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0));
        assertEquals("a release alone", 0, backs[0]);
        send(asked.dialog, new KeyEvent(at, at, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0));
        send(asked.dialog, new KeyEvent(at, at + 100, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0, 0,
                                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_CANCELED));
        assertEquals("a press the system cancelled", 0, backs[0]);
        press(asked.dialog, KeyEvent.KEYCODE_ESCAPE);
        assertEquals("a whole press after them", 1, backs[0]);
    }

    /** Enter on a button still chooses it: the dialog takes Esc and leaves every other key to its views. */
    @Test
    public void other_keys_go_on_as_before()
    {
        final Asked asked = new Asked(screen);
        asked.verb.setFocusableInTouchMode(true);
        show(asked.dialog);
        assertTrue(asked.verb.requestFocus());
        press(asked.dialog, KeyEvent.KEYCODE_ENTER);
        assertEquals(1, asked.chosen[0]);
        assertTrue(asked.dialog.isShowing());
        assertEquals(0, asked.cancelled[0]);
    }

    /** What the app had: a dialog left to itself keeps Esc from Android 13 on, and below 13 the platform closes it. */
    @Test
    public void a_dialog_left_to_itself_keeps_esc_from_android_13_on()
    {
        final ComponentDialog plain = new ComponentDialog(screen, android.R.style.Theme_DeviceDefault_Dialog);
        plain.setContentView(new View(screen));
        show(plain);
        press(plain, KeyEvent.KEYCODE_ESCAPE);
        assertEquals(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU, plain.isShowing());
    }

    /** A question as a dialog of the app asks one: a field, its verb and Cancel, with Esc taken as AirUi gives it. */
    private static final class Asked
    {
        final ComponentDialog dialog;
        final EditText field;
        final Button verb;
        final int[] chosen = {0};
        final int[] cancelled = {0};

        Asked(final Activity screen)
        {
            dialog = new ComponentDialog(screen, android.R.style.Theme_DeviceDefault_Dialog);
            final LinearLayout column = new LinearLayout(screen);
            column.setOrientation(LinearLayout.VERTICAL);
            field = new EditText(screen);
            column.addView(field);
            verb = new Button(screen);
            verb.setText("Rename");
            verb.setOnClickListener(v -> chosen[0]++);
            column.addView(verb);
            final Button cancel = new Button(screen);
            cancel.setText("Cancel");
            column.addView(cancel);
            dialog.setContentView(column);
            dialog.setOnCancelListener(d -> cancelled[0]++);
            AirUi.escapeIsBack(dialog);
        }
    }

    /** The kinds of dialog of the platform the app shows, each new. */
    private Map<String, Dialog> platformDialogs()
    {
        final Map<String, Dialog> made = new LinkedHashMap<>();
        made.put("an AlertDialog of the platform", new android.app.AlertDialog.Builder(screen)
                .setMessage("Open the file?").setPositiveButton("Open", null).setNegativeButton("Cancel", null)
                .create());
        final Dialog page = new Dialog(screen, android.R.style.Theme_DeviceDefault_NoActionBar);
        page.setContentView(new View(screen));
        made.put("a page as the QR code's", page);
        made.put("the date of Mute", new DatePickerDialog(screen, (view, year, month, day) -> {
        }, 2026, 11, 22));
        made.put("the time of Mute", new TimePickerDialog(screen, (view, hour, minute) -> {
        }, 12, 0, true));
        return made;
    }

    /** Every Back the dialog takes, its callback taking it: the dialog stays up to be counted again. */
    private static int[] counted(final ComponentDialog dialog)
    {
        final int[] backs = {0};
        dialog.getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true)
        {
            @Override
            public void handleOnBackPressed()
            {
                backs[0]++;
            }
        });
        return backs;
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
        final long at = SystemClock.uptimeMillis();
        send(dialog, new KeyEvent(at, at, KeyEvent.ACTION_DOWN, keyCode, 0));
        send(dialog, new KeyEvent(at, at + 100, KeyEvent.ACTION_UP, keyCode, 0));
    }

    /** One key event into the dialog's window, where the system hands it in: the window's root, its decor. */
    private static void send(final Dialog dialog, final KeyEvent event)
    {
        dialog.getWindow().getDecorView().dispatchKeyEvent(event);
        shadowOf(Looper.getMainLooper()).idle();
    }
}
