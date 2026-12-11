package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CNT-07, 12.12.2026): the chats chosen in the list (AirChatChoice), as the desktop's Air::ChatChoice and
 * docs/MESSAGE-MENU.md 5.1 have it: Select starts it, a tap takes a chat in or out, the last one taken away ends it, a
 * row that leaves the list leaves it, and the rows that can be chosen are the rows whose menu has Select.
 */
public class AirChatChoiceTest
{
    @Test
    public void select_starts_the_choice_with_its_row()
    {
        final AirChatChoice choice = new AirChatChoice();
        assertFalse(choice.isActive());
        choice.start("g:a");
        assertTrue(choice.isActive());
        assertEquals(1, choice.count());
        assertTrue(choice.contains("g:a"));
        // A second Select takes it in.
        choice.start("f:b");
        assertEquals(2, choice.count());
    }

    @Test
    public void a_tap_takes_a_chat_in_or_out_and_the_last_one_taken_away_ends_the_choice()
    {
        final AirChatChoice choice = new AirChatChoice();
        choice.start("g:a");
        choice.toggle("f:b");
        assertEquals(2, choice.count());
        choice.toggle("g:a");
        assertTrue(choice.isActive());
        assertEquals(1, choice.count());
        choice.toggle("f:b");
        assertFalse(choice.isActive());
        assertEquals(0, choice.count());
    }

    @Test
    public void a_tap_with_no_choice_going_on_starts_one()
    {
        final AirChatChoice choice = new AirChatChoice();
        choice.toggle("saved");
        assertTrue(choice.isActive());
        assertTrue(choice.contains("saved"));
    }

    @Test
    public void a_row_that_leaves_the_list_leaves_the_choice_and_none_left_ends_it()
    {
        final AirChatChoice choice = new AirChatChoice();
        choice.start("g:a");
        choice.toggle("f:b");
        assertFalse(choice.keep(Arrays.asList("g:a", "f:b", "saved")));
        assertTrue(choice.keep(Collections.singletonList("g:a")));
        assertEquals(1, choice.count());
        assertTrue(choice.isActive());
        assertTrue(choice.keep(Collections.singletonList("saved")));
        assertFalse(choice.isActive());
        // With no choice going on there is nothing to keep.
        assertFalse(choice.keep(Collections.<String>emptyList()));
    }

    @Test
    public void the_chats_chosen_come_in_the_lists_order()
    {
        final AirChatChoice choice = new AirChatChoice();
        choice.start("saved");
        choice.toggle("g:a");
        choice.toggle("f:b");
        assertEquals(Arrays.asList("f:b", "g:a", "saved"),
                     choice.inOrder(Arrays.asList("f:b", "f:c", "g:a", "g:a", "saved")));
        assertEquals(Collections.singletonList("g:a"), choice.inOrder(Collections.singletonList("g:a")));
    }

    @Test
    public void cancel_ends_the_choice()
    {
        final AirChatChoice choice = new AirChatChoice();
        choice.start("g:a");
        choice.end();
        assertFalse(choice.isActive());
        assertFalse(choice.contains("g:a"));
        choice.start("");
        choice.toggle(null);
        assertFalse(choice.isActive());
    }

    @Test
    public void the_rows_that_can_be_chosen_are_the_rows_whose_menu_has_select()
    {
        // A conversation, a group (Khandaq Community too) and Saved Messages; not a contact with no conversation.
        assertTrue(AirChatChoice.isChoosable(AirModel.EntryKind.DIRECT));
        assertTrue(AirChatChoice.isChoosable(AirModel.EntryKind.GROUP));
        assertTrue(AirChatChoice.isChoosable(AirModel.EntryKind.SAVED));
        assertFalse(AirChatChoice.isChoosable(AirModel.EntryKind.CONTACT));
        int cases = 0;
        for (final JsonElement e : AirRowMenuTest.rowCases())
        {
            final JsonObject c = e.getAsJsonObject();
            final String kind = c.getAsJsonObject("facts").get("kind").getAsString();
            final AirModel.EntryKind entryKind = "person".equals(kind) ? AirModel.EntryKind.DIRECT
                                                 : "contact".equals(kind) ? AirModel.EntryKind.CONTACT
                                                 : "saved".equals(kind) ? AirModel.EntryKind.SAVED
                                                 : AirModel.EntryKind.GROUP;
            assertEquals(c.get("name").getAsString(),
                         AirRowMenuTest.names(c.getAsJsonArray("expect")).contains("select"),
                         AirChatChoice.isChoosable(entryKind));
            cases++;
        }
        assertEquals(11, cases);
    }
}
