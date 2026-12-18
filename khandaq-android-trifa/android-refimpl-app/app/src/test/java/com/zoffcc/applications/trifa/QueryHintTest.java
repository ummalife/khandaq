package com.zoffcc.applications.trifa;

import android.widget.EditText;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02; DIFFS.md W3, main's decision 17.12.2026): the hint of a search field stands whole while it
 * is empty, on two lines with the phone's largest text, instead of being cut inside a word ("Найти чат или вста..."); the
 * words typed keep the one line that scrolls sideways.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class QueryHintTest
{
    // ---- the hint of a search field ----

    @Test
    public void the_hint_stands_whole_while_the_field_is_empty()
    {
        final EditText input = new EditText(ApplicationProvider.getApplicationContext());
        input.setSingleLine(true);
        AirQueryField.wholeHint(input);
        assertEquals(Integer.MAX_VALUE, input.getMaxLines());
        assertFalse(input.isHorizontallyScrollable());
        input.setText("Am");
        assertEquals(1, input.getMaxLines());
        assertTrue("the words typed keep one line", input.isHorizontallyScrollable());
        input.setText("");
        assertEquals(Integer.MAX_VALUE, input.getMaxLines());
        assertFalse(input.isHorizontallyScrollable());
        // KHANDAQ (redesign v2, C02): the chat list's line is the shared field now, whose bind keeps the hint whole.
        assertTrue(java("AirFragment.java").contains("final AirQueryField field = AirQueryField.bind(box);"));
        assertTrue(body(java("AirQueryField.java"), "static AirQueryField bind(").contains("wholeHint(field.input);"));
        // QA on the emulator 18.12.2026: the list fitted the hint to one line with an ellipsis after the bind, which cut
        // it at 200 % ("... or p..."); nothing fits it so any more.
        assertFalse(java("AirFragment.java").contains("AirUi.fitHint("));
        assertFalse(java("AirUi.java").contains("static void fitHint("));
    }
}
