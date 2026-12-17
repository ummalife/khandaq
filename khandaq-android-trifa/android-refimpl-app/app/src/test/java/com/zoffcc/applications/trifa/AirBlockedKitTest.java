package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11): Settings > Privacy > Blocked as the kit's blocked screen. A card per key, the Key title
 * over the key in mono groups of four that read left to right in every language and wrap at the card's width, then
 * Unblock in the middle in the action colour with the open lock; what blocking does as the note under the cards. The
 * empty state, the order of the keys and what Unblock does stay.
 */
public class AirBlockedKitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_key_is_the_kits_card_with_unblock_in_the_middle()
    {
        final String screen = bare(read(JAVA + "AirBlockedActivity.java"));
        assertTrue(screen.contains("finalLinearLayoutcard=AirScreenKit.idCard(this,"
                                   + "getString(R.string.air_dossier_key_title),publicKey);"));
        assertTrue(screen.contains("finalAirGlyphButtonunblock=AirScreenKit.linkButton(this,"
                                   + "getString(R.string.air_blocked_unblock),R.drawable.kq_ic_lock_open);"));
        assertTrue(screen.contains("params.gravity=Gravity.CENTER_HORIZONTAL;"));
        assertTrue(screen.contains("card.addView(unblock,params);"));
        // Unblock does what it did.
        assertTrue(screen.contains("if(AirBlockList.unblock(publicKey)){toast(R.string.air_blocked_unblocked);}"));
    }

    @Test
    public void the_note_stands_under_the_cards_and_the_empty_state_is_the_kits()
    {
        final String screen = bare(read(JAVA + "AirBlockedActivity.java"));
        assertTrue(screen.contains("AirScreenKit.addSection(column,null,getString(R.string.air_blocked_note),cards);"));
        assertFalse("not above them any more",
                    screen.contains("AirScreenKit.body(this,getString(R.string.air_blocked_note))"));
        // Redesign v2 (as iOS): the ban sign on its hero tile over the same words, centred.
        assertTrue(screen.contains("AirScreenKit.heroTile(this,R.drawable.kq_ic_ban,R.color.kq_sunken,"
                                   + "R.color.kq_accent),side,side);"));
        assertTrue(screen.contains("AirScreenKit.addSection(column,null,null,tile,"
                                   + "AirScreenKit.pageBody(this,getString(R.string.air_blocked_empty)));return;}"));
    }
}
