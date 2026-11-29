package com.zoffcc.applications.trifa;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 29.11): back to the reply, as in Telegram (ReplyReturn). Every jump a tap on a reply's quote makes
 * leaves the reply on a way back; the down button takes the latest first, and goes to the end once none is left. The
 * list here is its messages' keys, oldest first, as the chats' lists hold them (ReplySwipeCallback.messageKey).
 */
public class ReplyReturnTest
{
    private static final int NONE = RecyclerView.NO_POSITION;

    /** The chat: its messages' keys at their rows. */
    private final List<Object> rows = new ArrayList<>(Arrays.asList(11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L));
    private final ReplyReturn.Keys keys = position -> ((position >= 0) && (position < rows.size()))
                                                      ? rows.get(position) : null;
    private final ReplyReturn way = new ReplyReturn();

    @Test
    public void the_button_goes_back_to_the_latest_reply_first_then_to_the_one_before()
    {
        assertFalse(way.hasWayBack());
        // a reply at row 7 quotes the message at row 4, whose quote goes on to row 1
        leave(7);
        leave(4);
        assertTrue(way.hasWayBack());
        assertEquals(4, back());
        assertTrue(way.hasWayBack());
        assertEquals(7, back());
        assertFalse(way.hasWayBack());
        // then to the end of the chat, as before
        assertEquals(NONE, back());
    }

    @Test
    public void two_jumps_from_the_same_reply_are_one_way_back_to_it()
    {
        leave(7);
        leave(7);
        assertEquals(7, back());
        assertEquals(NONE, back());

        // not so a reply left again after another one
        leave(7);
        leave(4);
        leave(7);
        assertEquals(7, back());
        assertEquals(4, back());
        assertEquals(7, back());
        assertEquals(NONE, back());
    }

    @Test
    public void a_jump_from_no_row_leaves_nothing()
    {
        way.leave(keys.keyAt(NONE), NONE);
        way.leave(null, 3);
        assertFalse(way.hasWayBack());
        assertEquals(NONE, back());
    }

    @Test
    public void a_reply_is_found_where_the_list_has_moved_it()
    {
        leave(5);
        // older messages came in above it (a page loaded), and the rows moved down by two
        rows.add(0, 9L);
        rows.add(0, 8L);
        assertEquals(7, back());
    }

    @Test
    public void a_reply_gone_from_the_list_meanwhile_is_passed_over()
    {
        leave(2);
        leave(6);
        rows.remove(Long.valueOf(17L)); // the reply at row 6 was deleted for both
        assertEquals("the one before it", 2, back());
        assertFalse(way.hasWayBack());

        leave(3);
        rows.clear();
        assertEquals("all gone: to the end", NONE, back());
        assertFalse(way.hasWayBack());
    }

    @Test
    public void the_end_of_the_chat_a_send_or_the_chat_left_forget_the_way()
    {
        leave(7);
        leave(4);
        way.clear();
        assertFalse(way.hasWayBack());
        assertEquals(NONE, back());
        // a chat opened again has a way of its own (one per chat fragment)
        assertFalse(new ReplyReturn().hasWayBack());
    }

    @Test
    public void the_way_keeps_its_latest_replies_and_lets_the_oldest_go()
    {
        for (int i = 0; i < ReplyReturn.MAX_STEPS + 5; i++)
        {
            rows.add(100L + i);
        }
        final int first = 8;
        for (int i = 0; i < ReplyReturn.MAX_STEPS + 5; i++)
        {
            leave(first + i);
        }
        int taken = 0;
        int last = NONE;
        for (int position = back(); position != NONE; position = back())
        {
            taken++;
            last = position;
        }
        assertEquals(ReplyReturn.MAX_STEPS, taken);
        assertEquals("the five oldest are gone", first + 5, last);
    }

    private void leave(final int position)
    {
        way.leave(keys.keyAt(position), position);
    }

    private int back()
    {
        return way.back(keys, rows.size());
    }
}
