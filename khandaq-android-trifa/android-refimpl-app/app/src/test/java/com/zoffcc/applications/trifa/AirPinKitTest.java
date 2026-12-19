package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C01 pin): the PIN as the kit's, dots in place of the cells and keys of 100 by 54dp, Delete a
 * glyph; the lock stays dark in both themes and draws nothing of the profile (the owner's choice). Unit tests run
 * without the app's resources, so the wiring is checked in the source.
 */
public class AirPinKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_digits_are_dots_that_fill_white_on_the_lock_and_in_the_action_colour_on_a_page()
    {
        final String pin = BubbleTokens.read(JAVA + "PinActivity.java");
        final String cells = body(pin, "private LinearLayout buildCells()");
        assertTrue(cells.contains("final int side = res.getDimensionPixelSize(R.dimen.kq_size_pin_dot);"));
        assertTrue(cells.contains("final int gap = res.getDimensionPixelSize(R.dimen.kq_space_16);"));
        assertTrue(cells.contains("circle.setShape(GradientDrawable.OVAL);"));
        assertTrue(cells.contains("circle.setStroke(ring, empty);"));
        assertTrue(cells.contains(
                "final int empty = AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_ink_2);"));
        assertTrue(cells.contains("AirUi.color(this, unlockMode() ? R.color.kq_fixed_white : R.color.kq_accent));"));
        assertTrue("left to right in every language",
                   cells.contains("row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);"));
        assertTrue("read as one", cells.contains("ViewCompat.setScreenReaderFocusable(row, true);"));
        assertFalse(cells.contains("air_bg_pin_cell"));
    }

    @Test
    public void the_keys_are_the_kits_pills_and_grow_lower_not_narrower_on_a_short_screen()
    {
        final String pin = BubbleTokens.read(JAVA + "PinActivity.java");
        final String row = body(pin, "private void addKeyRow(");
        assertTrue(row.contains("final int width = keyWidth();"));
        assertTrue(row.contains("final int height = res.getDimensionPixelSize(R.dimen.kq_size_pin_key);"));
        assertTrue(row.contains("final int across = res.getDimensionPixelSize(R.dimen.kq_space_10);"));
        assertTrue(row.contains("new LinearLayout.LayoutParams(width, height);"));
        final String width = body(pin, "private int keyWidth()");
        assertTrue("never under the touch target",
                   width.contains("Math.max(res.getDimensionPixelSize(R.dimen.kq_size_target_android),"));
        final String fit = body(pin, "private void fitKeypad(final LinearLayout keypad)");
        assertTrue(fit.contains("params.height = next;"));
        assertFalse(fit.contains("params.width = next;"));
        final String keypad = body(pin, "private LinearLayout buildKeypad()");
        assertTrue(keypad.contains("keypad.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);"));
        assertTrue("the fingerprint at the start, 0, Delete at the end", keypad.contains(
                "addKeyRow(keypad, down, biometrics ? biometricKey() : new Space(this), digitKey(numerals, 0),"
                + " deleteKey());"));
        for (final String name : new String[]{"air_bg_pin_key", "air_bg_pin_key_lock", "air_bg_pin_delete",
                                              "air_bg_pin_delete_lock"})
        {
            final String drawable = BubbleTokens.read(RES + "drawable/" + name + ".xml");
            assertFalse(name, drawable.contains("android:shape=\"oval\""));
            assertTrue(name, drawable.contains("<corners android:radius=\"@dimen/kq_radius_round\" />"));
        }
        final String dimens = BubbleTokens.read(RES + "values/air_dimens.xml");
        assertTrue(dimens.contains("<dimen name=\"air_pin_key_width\">100dp</dimen>"));
        // The kit's sizes come from the tokens; only the key's width and the dot's ring stay by hand.
        final String tokens = BubbleTokens.read(RES + "values/kq_dimens.xml");
        assertTrue(tokens.contains("<dimen name=\"kq_size_pin_key\">54dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"kq_size_pin_dot\">14dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"kq_space_10\">10dp</dimen>"));
        for (final String gone : new String[]{"air_pin_key_height", "air_pin_key_gap", "air_pin_dot\"",
                                              "air_pin_dot_gap"})
        {
            assertFalse(gone, dimens.contains(gone));
        }
    }

    @Test
    public void a_pin_set_or_changed_on_a_page_is_the_kit_s_page()
    {
        // Registry C01 (19.12.2026): the tile of a secret over a Display title, the dots at the top, the room between
        // them and the keypad, the keys surface pills on the page's ground; the lock keeps its own order.
        final String pin = ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
        ChatPinsTest.assertInOrder(pin, "room=newSpace(this);",
                                   "if(unlockMode()){column.addView(room,roomParams);}",
                                   "pageHero=AirScreenKit.centred(AirScreenKit.heroTile(this,"
                                   + "R.drawable.kq_ic_lock_keyhole,R.color.kq_sunken,R.color.kq_accent),heroSide,"
                                   + "heroSide);",
                                   "unlockMode()?R.style.TextAppearance_KQ_Heading:R.style.TextAppearance_KQ_Display,",
                                   "column.addView(refusal,spaced(R.dimen.kq_space_8));",
                                   "if(!unlockMode()){column.addView(room,roomParams);}",
                                   "keypad=buildKeypad();");
        assertTrue("a format changed puts the keypad back under the room",
                   pin.contains("column.addView(keypad,column.indexOfChild(unlockMode()?refusal:room)+1,"));
        final String key = BubbleTokens.read(RES + "drawable/air_bg_pin_key.xml");
        assertTrue(key.contains("<solid android:color=\"?attr/kqSurface\" />"));
        assertFalse(key.contains("kqSunken"));
        // The recovery key's tile takes the page's place, and I wrote it down is the page's accent action.
        final String shown = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(JAVA + "PinActivity.java"),
                                                                 "private void showKey("));
        ChatPinsTest.assertInOrder(shown, "if(pageHero!=null){column.removeView(pageHero);pageHero=null;}",
                                   "R.drawable.kq_ic_key_round",
                                   "kept=AirScreenKit.button(this,getString(R.string.air_lock_recovery_kept),true);",
                                   "kept=AirScreenKit.accentButton(this,"
                                   + "getString(R.string.air_lock_recovery_kept),0);");
    }

    @Test
    public void the_result_of_a_password_change_or_a_restore_is_the_kit_s_page()
    {
        // Registry C01 (19.12.2026): no mockup, so the page's title, its words and Continue as the accent pill.
        final String page = ChatPinsTest.bare(BubbleTokens.read(RES + "layout/activity_rekey_progress.xml"));
        ChatPinsTest.assertInOrder(page, "android:id=\"@+id/rekey_title\"",
                                   "android:textAppearance=\"@style/TextAppearance.KQ.Display\"",
                                   "android:id=\"@+id/rekey_note\"",
                                   "android:textAppearance=\"@style/TextAppearance.KQ.Air.LabelRegular\"",
                                   "android:id=\"@+id/rekey_continue\"style=\"@style/Widget.KQ.Air.Button.Accent\"",
                                   "android:minHeight=\"@dimen/kq_size_page_button\"",
                                   "android:textColor=\"?attr/kqOnAccent\"");
        assertFalse(page.contains("Widget.KQ.Air.Button.Ink"));
        assertFalse(page.contains("TextAppearance.KQ.Heading"));
    }

    @Test
    public void delete_is_a_glyph_named_for_talkback()
    {
        final String delete = body(BubbleTokens.read(JAVA + "PinActivity.java"), "private View deleteKey()");
        assertTrue(delete.contains("key.setImageResource(R.drawable.kq_ic_delete);"));
        assertTrue(delete.contains("key.setContentDescription(getString(R.string.air_pin_delete_digit));"));
        assertTrue(delete.contains("key.setOnClickListener(v -> onDelete());"));
        assertTrue(delete.contains("AirUi.markAsButton(key);"));
    }

    @Test
    public void the_lock_stays_dark_and_shows_nothing_of_the_profile()
    {
        final String pin = BubbleTokens.read(JAVA + "PinActivity.java");
        assertTrue(body(pin, "private void styleLockGround()").contains(
                "final int ground = AirUi.color(this, R.color.kq_lock_top);"));
        assertFalse(pin.contains("loadProfileName"));
        assertFalse(pin.contains("AirTileView"));
        assertFalse(pin.contains("global_my_name"));
    }

    private static String body(final String source, final String start)
    {
        final int at = source.indexOf(start);
        assertTrue(start, at >= 0);
        final int end = source.indexOf("\n    }\n", at);
        assertTrue(start, end > at);
        assertEquals(-1, source.indexOf(start, at + 1));
        return source.substring(at, end);
    }
}
