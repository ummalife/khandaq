package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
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
        // Unblock does what it did; a list that does not read, even read again, says so (SYS-08).
        assertTrue(screen.contains("finalAirBlockList.Unblockeddone=AirBlockList.unblockByThePerson(publicKey);"
                                   + "if(done==AirBlockList.Unblocked.TAKEN_OFF)"
                                   + "{toast(R.string.air_blocked_unblocked);}"
                                   + "elseif(done==AirBlockList.Unblocked.NOT_READ)"
                                   + "{toast(R.string.add_friend_failed_not_ready);}"));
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

    /**
     * KHANDAQ (CNT-04): the screen draws the list kept, when it is of the database open now, as it opens, so its
     * first draw has the cards or the empty state and not an empty column; the read on the writer thread after it
     * changes the screen only when the keys differ from those it shows.
     */
    @Test
    public void the_list_kept_is_on_the_first_draw_and_a_read_of_the_same_keys_changes_nothing()
    {
        final String screen = bare(read(JAVA + "AirBlockedActivity.java"));
        final int listen = screen.indexOf("AirBlockList.addListener(this);");
        final int kept = screen.indexOf("finalList<AirBlockList.Entry>cached=AirBlockList.cached();"
                                        + "if(cached!=null){onAirBlockListSnapshot(cached);}");
        final int read = screen.indexOf("AirBlockList.snapshotAsync(this);");
        assertTrue("the list kept, drawn as the screen opens", kept > 0);
        assertTrue("after the screen listens to changes", listen > 0 && kept > listen);
        assertTrue("before the read on the writer thread", read > kept);
        assertTrue("a read of the same keys changes nothing",
                   screen.contains("if(destroyed||AirBlockList.sameKeys(entries,shown)){return;}shown=entries;"
                                   + "column.removeAllViews();"));
    }

    /**
     * KHANDAQ (CNT-04): the list kept is one reference to a pair of the list and the database it is of, both final,
     * replaced whole under the lock. The screen reads it on the UI thread without the lock, in one read: it never
     * waits for a read of the database, and never sees the list of one database with another.
     */
    @Test
    public void the_list_kept_is_one_pair_read_once_without_the_lock()
    {
        final String list = read(JAVA + "AirBlockList.java");
        final String code = bare(list);
        assertTrue("one reference to the pair", code.contains("privatestaticvolatileCachedListcache=null;"));
        assertTrue("both halves final", code.contains("finalList<Entry>entries;finalObjectsource;"));
        assertFalse("no database kept on its own", code.contains("cacheSource"));
        assertFalse("no list kept on its own", Pattern.compile("privatestatic(volatile)?List<Entry>\\w+=")
                                                      .matcher(code).find());
        final String cached = body(list, "static List<Entry> cached()");
        final Matcher reads = Pattern.compile("\\bcache\\b").matcher(cached);
        int count = 0;
        while (reads.find())
        {
            count++;
        }
        assertEquals("one read of the pair: " + cached, 1, count);
        assertTrue(cached, bare(cached).contains("returncachedOf(cache,TrifaToxService.orma);"));
        assertFalse("without the lock: " + cached, cached.contains("synchronized"));
    }
}
