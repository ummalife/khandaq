package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SET-03): Hide emoji of living beings takes the faces out of the quick reactions too, as on iOS
 * and the desktop: the heart, the hands and the fire stay. Every place that offers them reads them through it: the
 * pill over the menu of a message (AirReactionBar.pill in AirMessagePopup) and the React dialog. KHANDAQ (redesign
 * v2, C03 Select): Select offers them through React in its menu only, the dialog's.
 */
public class QuickReactionsLivingTest
{
    @Test
    public void the_switch_takes_the_faces_out_and_keeps_the_rest_in_order()
    {
        assertArrayEquals(HelperMessageReaction.QUICK_REACTIONS, HelperMessageReaction.quickReactions(false));
        assertArrayEquals(new String[]{"❤️", "👍", "👎", "🔥"}, HelperMessageReaction.quickReactions(true));
        assertEquals(7, HelperMessageReaction.QUICK_REACTIONS.length);
    }

    @Test
    public void the_menus_pill_and_the_dialog_follow_the_switch()
    {
        assertFalse(java("AirReactionBar.java").contains("QUICK_REACTIONS"));
        assertFalse(java("AirMessagePopup.java").contains("QUICK_REACTIONS"));
        final String helper = java("HelperMessageReaction.java");
        assertEquals(1, helper.split("for \\(final String emoji : quickReactions\\(\\)\\)", -1).length - 1);
        assertTrue(helper.contains("return quickReactions(KhandaqEmojiFilter.hideLivingBeings());"));
    }
}
