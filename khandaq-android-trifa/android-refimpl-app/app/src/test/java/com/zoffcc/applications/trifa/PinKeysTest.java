package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility, 22.12.2026): the PIN typed on a hardware keyboard (PinKeys). A lock opened out of touch mode
 * gave its first focus to the page's scroll, which spent the first digit on moving the focus to key 1 (run
 * v118-pin-0156: 1111 typed, 111 entered). Unit tests run without the app's resources, so the page here is the
 * framework's own views in PinActivity's order (a scroll, a column that fits, the keys), and PinActivity's wiring is
 * checked in its source.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PinKeysTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    /** The PIN page in the framework's views; the digits reach the PIN as PinActivity's do. */
    public static class Page extends Activity
    {
        final StringBuilder typed = new StringBuilder();
        /** Through PinKeys before the views (PinActivity now), or only through onKeyDown after them (before). */
        boolean routed = true;
        ScrollView scroll;

        private final PinKeys.Keypad keypad = new PinKeys.Keypad()
        {
            @Override
            public void digit(final char digit)
            {
                typed.append(digit);
            }

            @Override
            public void delete()
            {
                if (typed.length() > 0)
                {
                    typed.setLength(typed.length() - 1);
                }
            }
        };

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            scroll = new ScrollView(this);
            final LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            for (int digit = 1; digit <= 3; digit++)
            {
                final TextView key = new TextView(this);
                key.setText(String.valueOf(digit));
                key.setClickable(true);
                key.setFocusable(true);
                column.addView(key, new LinearLayout.LayoutParams(100, 50));
            }
            scroll.addView(column);
            setContentView(scroll);
        }

        @Override
        public boolean dispatchKeyEvent(final KeyEvent event)
        {
            if (routed && PinKeys.route(event, getCurrentFocus(), keypad))
            {
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        /** The path before PinKeys, kept as it was: a digit or Delete that no view took. */
        @Override
        public boolean onKeyDown(final int keyCode, final KeyEvent event)
        {
            final char digit = PinKeys.digit(keyCode);
            if (digit != 0 && event.getRepeatCount() == 0)
            {
                keypad.digit(digit);
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        /** The state the device showed: the scroll itself holds the focus, its keys laid out under it. */
        void focusTheScroll()
        {
            scroll.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            scroll.setFocusableInTouchMode(true);
            assertTrue(scroll.requestFocus());
            scroll.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
            assertTrue(scroll.isFocused());
            assertFalse("the column fits: the scroll cannot scroll", scroll.canScrollVertically(1));
        }

        void type(final int keyCode)
        {
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        }
    }

    private static Page page(final boolean routed)
    {
        final Page page = Robolectric.buildActivity(Page.class).setup().get();
        page.routed = routed;
        page.focusTheScroll();
        return page;
    }

    @Test
    public void the_page_loses_the_first_digit_when_the_keys_come_only_after_the_views()
    {
        // The page shows the fault of the device, so the test below means something: the scroll takes the first key.
        final Page page = page(false);
        page.type(KeyEvent.KEYCODE_1);
        page.type(KeyEvent.KEYCODE_1);
        page.type(KeyEvent.KEYCODE_1);
        assertEquals("11", page.typed.toString());
    }

    @Test
    public void every_digit_reaches_the_pin_while_the_scroll_holds_the_focus()
    {
        final Page page = page(true);
        page.type(KeyEvent.KEYCODE_1);
        page.type(KeyEvent.KEYCODE_1);
        page.type(KeyEvent.KEYCODE_1);
        assertEquals("111", page.typed.toString());
        assertTrue("no view saw the keys", page.scroll.isFocused());
        page.type(KeyEvent.KEYCODE_DEL);
        page.type(KeyEvent.KEYCODE_NUMPAD_7);
        assertEquals("117", page.typed.toString());
    }

    @Test
    public void the_keypad_takes_digits_and_delete_whole_and_leaves_a_text_field_its_keys()
    {
        final StringBuilder seen = new StringBuilder();
        final PinKeys.Keypad keypad = new PinKeys.Keypad()
        {
            @Override
            public void digit(final char digit)
            {
                seen.append(digit);
            }

            @Override
            public void delete()
            {
                seen.append('<');
            }
        };
        final View key = new View(Robolectric.buildActivity(Activity.class).setup().get());
        assertTrue(PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_5), key, keypad));
        assertTrue("its up too", PinKeys.route(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_5), key, keypad));
        assertTrue("a held key types once", PinKeys.route(
                new KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_5, 1), key, keypad));
        assertTrue(PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_NUMPAD_0), null, keypad));
        assertTrue(PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL), null, keypad));
        assertEquals("50<", seen.toString());

        assertFalse("Tab, arrows and Enter move and press as before",
                    PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB), key, keypad));
        assertFalse(PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER), key, keypad));
        assertFalse(PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN), key, keypad));
        final EditText field = new EditText(key.getContext());
        assertFalse("a recovery key or a password is typed in its field",
                    PinKeys.route(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_5), field, keypad));
        assertEquals("50<", seen.toString());
    }

    @Test
    public void the_pin_screen_takes_the_keyboard_before_its_views_and_its_scroll_takes_no_focus()
    {
        final String pin = ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
        final String dispatch = ChatPinsTest.body(pin, "publicbooleandispatchKeyEvent(finalKeyEventevent)");
        assertTrue(dispatch.contains("if(keypad!=null&&PinKeys.route(event,getCurrentFocus(),keyboard)){returntrue;}"));
        assertTrue(dispatch.contains("returnsuper.dispatchKeyEvent(event);"));
        assertFalse("one way in for the keys", pin.contains("publicbooleanonKeyDown("));
        final String keyboard = ChatPinsTest.body(pin, "privatefinalPinKeys.Keypadkeyboard=newPinKeys.Keypad()");
        assertTrue(keyboard.contains("onDigit(digit);"));
        assertTrue(keyboard.contains("onDelete();"));
        final String create = ChatPinsTest.body(pin, "protectedvoidonCreate(@NullablefinalBundlesavedInstanceState)");
        assertTrue(create.contains("findViewById(R.id.air_screen_scroll).setFocusable(false);"));
    }
}
