package com.zoffcc.applications.trifa;

import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (accessibility, 22.12.2026): a hardware keyboard types the PIN before any view sees its keys. The digits came
 * to PinActivity only through onKeyDown, that is after the views: a lock opened out of touch mode (the PIN typed on a
 * keyboard before) gave its first focus to the page's scroll, and the scroll spent the first digit on moving the focus
 * to key 1 (ScrollView.executeKeyEvent). The PIN came one digit short, a wrong try towards the waits and, with erasing
 * on, towards the erase (run v118-pin-0156: 1111 typed, 111 entered).
 */
final class PinKeys
{
    /** What the keypad does with a key of the keyboard. */
    interface Keypad
    {
        void digit(char digit);

        void delete();
    }

    private PinKeys()
    {
    }

    /**
     * Whether the event is the keypad's: a digit of the row or of the number pad, or Delete, while no text field holds
     * the focus. The first down of the key types; its repeats and its up are taken too, so no view sees half a key.
     */
    static boolean route(final KeyEvent event, @Nullable final View focus, final Keypad keypad)
    {
        if (focus instanceof EditText)
        {
            return false;
        }
        final int code = event.getKeyCode();
        final char digit = digit(code);
        if (digit == 0 && code != KeyEvent.KEYCODE_DEL)
        {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0)
        {
            if (digit != 0)
            {
                keypad.digit(digit);
            }
            else
            {
                keypad.delete();
            }
        }
        return true;
    }

    /** '0' to '9' for a digit key of the row or of the number pad, 0 for any other key. */
    static char digit(final int keyCode)
    {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9)
        {
            return (char) ('0' + keyCode - KeyEvent.KEYCODE_0);
        }
        if (keyCode >= KeyEvent.KEYCODE_NUMPAD_0 && keyCode <= KeyEvent.KEYCODE_NUMPAD_9)
        {
            return (char) ('0' + keyCode - KeyEvent.KEYCODE_NUMPAD_0);
        }
        return 0;
    }
}
