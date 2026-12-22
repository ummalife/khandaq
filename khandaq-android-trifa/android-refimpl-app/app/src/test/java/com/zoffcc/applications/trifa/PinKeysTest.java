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

    /**
     * An activity whose current focus is the window's, as on a device (PhoneWindow.getCurrentFocus): Robolectric's
     * shadow of Activity.getCurrentFocus answers null whatever holds the focus.
     */
    public static class Framed extends Activity
    {
        @Override
        public View getCurrentFocus()
        {
            return getWindow().getDecorView().findFocus();
        }
    }

    /** The PIN page in the framework's views; the digits reach the PIN as PinActivity's do. */
    public static class Page extends Framed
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
            assertTrue("what PinKeys is given", getCurrentFocus() == scroll);
            assertFalse("the column fits: the scroll cannot scroll", scroll.canScrollVertically(1));
        }

        void type(final int keyCode)
        {
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        }
    }

    /**
     * The lock with its keys turned off and on as PinActivity.setInputEnabled does (a try, a wait), Forgot PIN? under
     * them and one more control under that.
     */
    public static class Keys extends Framed
    {
        /** With PinKeys.KeysFocus (PinActivity now), or the keys alone (before). */
        boolean kept = true;
        LinearLayout column;
        LinearLayout keypad;
        TextView forgot;
        TextView other;
        private final PinKeys.KeysFocus keysFocus = new PinKeys.KeysFocus();

        @Override
        protected void onCreate(final Bundle saved)
        {
            super.onCreate(saved);
            final ScrollView scroll = new ScrollView(this);
            scroll.setFocusable(false);
            column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            keypad = buildKeypad();
            column.addView(keypad);
            forgot = control("Forgot PIN?");
            column.addView(forgot, new LinearLayout.LayoutParams(300, 50));
            other = control("Other");
            column.addView(other, new LinearLayout.LayoutParams(300, 50));
            scroll.addView(column);
            setContentView(scroll);
        }

        private LinearLayout buildKeypad()
        {
            final LinearLayout made = new LinearLayout(this);
            made.setOrientation(LinearLayout.VERTICAL);
            for (int row = 0; row < 2; row++)
            {
                final LinearLayout keys = new LinearLayout(this);
                for (int digit = 1; digit <= 3; digit++)
                {
                    keys.addView(control(String.valueOf(row * 3 + digit)), new LinearLayout.LayoutParams(100, 50));
                }
                made.addView(keys);
            }
            return made;
        }

        /** PinActivity.useFormat: the keypad made again where the old one stood. */
        void remakeKeypad()
        {
            final int at = column.indexOfChild(keypad);
            column.removeView(keypad);
            keypad = buildKeypad();
            column.addView(keypad, at);
        }

        private TextView control(final String text)
        {
            final TextView view = new TextView(this);
            view.setText(text);
            view.setClickable(true);
            view.setFocusable(true);
            return view;
        }

        View key(final int digit)
        {
            return ((ViewGroup) keypad.getChildAt((digit - 1) / 3)).getChildAt((digit - 1) % 3);
        }

        /** PinActivity.setInputEnabled with its keypad. */
        void setInputEnabled(final boolean enabled)
        {
            final View before = getCurrentFocus();
            keypad.setAlpha(enabled ? 1f : 0.4f);
            for (int r = 0; r < keypad.getChildCount(); r++)
            {
                final ViewGroup row = (ViewGroup) keypad.getChildAt(r);
                for (int k = 0; k < row.getChildCount(); k++)
                {
                    row.getChildAt(k).setEnabled(enabled);
                }
            }
            if (!kept)
            {
                return;
            }
            if (enabled)
            {
                keysFocus.on(getCurrentFocus());
            }
            else
            {
                keysFocus.off(keypad, before, getCurrentFocus());
            }
        }
    }

    /** A keyboard's focus on key 5 of the lock, then a try: the keys go off, and the framework moves the focus. */
    private static Keys tried(final boolean kept)
    {
        final Keys keys = Robolectric.buildActivity(Keys.class).setup().get();
        keys.kept = kept;
        assertTrue(keys.key(5).requestFocus());
        assertTrue(keys.getCurrentFocus() == keys.key(5));
        keys.setInputEnabled(false);
        assertTrue("as on the device, a key turned off gives the focus to Forgot PIN?", keys.forgot.isFocused());
        return keys;
    }

    @Test
    public void the_focus_stays_on_forgot_pin_when_the_keys_come_back_by_themselves()
    {
        // The fault of the device (run v118-pin-0156), so the test below means something.
        final Keys keys = tried(false);
        keys.setInputEnabled(true);
        assertTrue(keys.key(5).isEnabled());
        assertTrue(keys.forgot.isFocused());
    }

    @Test
    public void the_key_gets_the_focus_back_when_the_keys_come_on()
    {
        final Keys keys = tried(true);
        // A wait after the try: off once more, and the key it was taken from is still the one.
        keys.setInputEnabled(false);
        keys.setInputEnabled(true);
        assertTrue(keys.key(5).isFocused());
        // And so after each try.
        keys.setInputEnabled(false);
        assertTrue(keys.forgot.isFocused());
        keys.setInputEnabled(true);
        assertTrue(keys.key(5).isFocused());
    }

    @Test
    public void a_focus_moved_on_meanwhile_or_a_key_gone_is_left_where_it_is()
    {
        final Keys moved = tried(true);
        assertTrue(moved.other.requestFocus());
        moved.setInputEnabled(true);
        assertTrue("the person moved it", moved.other.isFocused());

        final Keys gone = tried(true);
        // The keypad made again (the format of the PIN changed): its old key is no longer on the page.
        final View five = gone.key(5);
        gone.remakeKeypad();
        gone.setInputEnabled(true);
        assertTrue(gone.forgot.isFocused());
        assertFalse(five.isFocused());
        assertFalse(gone.key(5).isFocused());

        // Keys turned off and on with no keyboard's focus on them take no focus.
        final Keys none = Robolectric.buildActivity(Keys.class).setup().get();
        assertTrue(none.other.requestFocus());
        none.setInputEnabled(false);
        none.setInputEnabled(true);
        assertTrue(none.other.isFocused());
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

    @Test
    public void the_pin_screen_gives_the_focus_back_to_its_key_as_the_page_above_does()
    {
        final String pin = ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
        assertTrue(pin.contains("privatefinalPinKeys.KeysFocuskeysFocus=newPinKeys.KeysFocus();"));
        final String inputs = ChatPinsTest.body(pin, "privatevoidsetInputEnabled(finalbooleanenabled)");
        final String keys = ChatPinsTest.body(inputs, "if(keypad!=null)");
        assertTrue("the focus before the keys change", keys.startsWith("{finalViewbefore=getCurrentFocus();"));
        assertTrue("and after", keys.endsWith("if(enabled){keysFocus.on(getCurrentFocus());}"
                                              + "else{keysFocus.off(keypad,before,getCurrentFocus());}}"));
    }
}
