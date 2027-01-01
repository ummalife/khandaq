package com.zoffcc.applications.trifa;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 59, docs/CHATLIST-LINE.md rule 14): the mark of our last message stands before the words of a message
 * only. A row whose line shows a draft or typing has none, as on the desktop: nothing of a draft went anywhere, and
 * typing is theirs; a hint has no message. The entry keeps the delivery of its last message; the row draws and
 * TalkBack says the mark it shows (AirModel.Entry.shownDelivery), and no other. The row itself is read in its code,
 * which a unit test does not build; the words come from values/ (AirNamesIsolatedTest.language).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatListLineMarkTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_line_of_a_message_keeps_the_mark_of_our_last_message()
    {
        final Context context = AirNamesIsolatedTest.language("values");
        for (final AirModel.Delivery delivery : AirModel.Delivery.values())
        {
            final AirModel.Entry row = row(AirModel.PreviewStyle.MESSAGE, "See you at six", delivery);
            assertEquals(delivery, row.shownDelivery());
            final String spoken = AirUi.rowDescription(context, row);
            assertTrue(delivery + ": " + spoken, spoken.contains(AirUi.deliveryWord(context, delivery)));
            assertFalse(delivery + ": " + spoken,
                        spoken.equals(AirUi.rowDescription(context, row(AirModel.PreviewStyle.MESSAGE,
                                                                        "See you at six", null))));
        }
    }

    @Test
    public void a_draft_typing_or_a_hint_shows_no_mark_of_ours()
    {
        final Context context = AirNamesIsolatedTest.language("values");
        final Object[][] lines = {
                {AirModel.PreviewStyle.DRAFT, "Draft: and the water"},
                {AirModel.PreviewStyle.TYPING, "typing"},
                {AirModel.PreviewStyle.HINT, "No messages yet"},
        };
        for (final Object[] line : lines)
        {
            final AirModel.PreviewStyle style = (AirModel.PreviewStyle) line[0];
            final String words = (String) line[1];
            final String none = AirUi.rowDescription(context, row(style, words, null));
            for (final AirModel.Delivery delivery : AirModel.Delivery.values())
            {
                final AirModel.Entry row = row(style, words, delivery);
                assertEquals(delivery, row.lastDelivery);
                assertNull(style + " shows " + delivery, row.shownDelivery());
                assertEquals(style + " says " + delivery, none, AirUi.rowDescription(context, row));
            }
        }
    }

    @Test
    public void the_row_draws_and_says_the_mark_the_entry_shows()
    {
        final String adapter = bare(read(JAVA + "AirAdapter.java"));
        assertTrue(adapter.contains("finalAirModel.Deliverymark=next.shownDelivery();"
                                    + "finalbooleanhasDelivery=mark!=null;"));
        assertTrue(adapter.contains("switch(mark){caseTRANSIT:"));
        assertFalse("the row draws the delivery of its last message", adapter.contains("next.lastDelivery"));
        final String spoken = bare(body(read(JAVA + "AirUi.java"), "static String rowDescription("));
        assertTrue(spoken.contains("append(text,deliveryWord(context,entry.shownDelivery()),join);"));
        assertFalse("TalkBack says the delivery of the last message", spoken.contains("entry.lastDelivery"));
    }

    private static AirModel.Entry row(final AirModel.PreviewStyle style, final String words,
                                      final AirModel.Delivery delivery)
    {
        return new AirModel.Entry("g1", AirModel.EntryKind.GROUP, "Book club", AirModel.Reach.group(4), words, style,
                                  delivery, "18:05", 0L, 0, 0, false, null, 0);
    }
}
