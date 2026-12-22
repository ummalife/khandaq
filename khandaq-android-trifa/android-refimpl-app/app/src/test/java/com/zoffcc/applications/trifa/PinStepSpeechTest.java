package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (accessibility, 22.12.2026; DESIGN-spaces.md 7.4): a screen reader hears where the PIN page is. Only Repeat
 * said its title: Change PIN went on from the right current PIN to the new one in silence, and so did each step after
 * Forgot PIN and a PIN set again after a mismatch; the end of a wait was silent too, its words just went from the
 * line. Unit tests run without the app's resources, so PinActivity is read in its source.
 */
public class PinStepSpeechTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String SAY_TITLE = "titleView.announceForAccessibility(titleView.getText());";

    private static String pin()
    {
        return ChatPinsTest.bare(BubbleTokens.read(JAVA + "PinActivity.java"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
        {
            n++;
        }
        return n;
    }

    @Test
    public void every_step_says_its_title_once()
    {
        final String pin = pin();
        final String move = ChatPinsTest.body(pin, "privatevoidmoveTo(finalStepnext)");
        assertEquals(1, count(move, SAY_TITLE));
        assertTrue("its words, its note and the line under the input first",
                   move.indexOf(SAY_TITLE) > move.indexOf("restRefusal();"));
        assertTrue(move.indexOf("restRefusal();") > move.indexOf("showTitle(titleFor(next));"));
        final String chosen = ChatPinsTest.body(pin, "privatevoidchosen(finalStringtyped,finalbooleanrefusedNew)");
        assertTrue(chosen.contains("moveTo(Step.REPEAT);"));
        assertFalse("Repeat is said by moveTo, not twice", chosen.contains("announceForAccessibility("));
    }

    @Test
    public void the_end_of_a_wait_is_said_when_the_keys_work_again()
    {
        final String wait = ChatPinsTest.body(pin(), "privatevoidendWait()");
        assertTrue(wait.contains("restRefusal();setInputEnabled(!busy);if(!busy){" + SAY_TITLE + "}"));
    }

    @Test
    public void the_title_is_said_by_the_steps_the_wait_and_the_recovery_key_only()
    {
        // moveTo, endWait and showKey: each place a title is said from, so no step says it twice.
        assertEquals(3, count(pin(), SAY_TITLE));
    }
}
