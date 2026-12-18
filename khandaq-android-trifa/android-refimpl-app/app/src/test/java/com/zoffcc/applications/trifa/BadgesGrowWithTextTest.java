package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA on the emulator 18.12.2026, 200 %): a count on its plate grows with the text, as the kit's counter at the
 * large sizes: the unread count of a row, the new messages over the down button and the counts of the badge jumps
 * stood 20 high and cut their figure at 200 %. At least 20, as before at the default sizes.
 */
public class BadgesGrowWithTextTest
{
    private static void growsFrom20(final String layout, final String id)
    {
        final String xml = ChatPinsTest.read("src/main/res/layout/" + layout);
        final int at = xml.indexOf("android:id=\"@+id/" + id + "\"");
        assertTrue(layout + " " + id, at >= 0);
        final String view = xml.substring(at, xml.indexOf("/>", at));
        assertTrue(layout + " " + id, view.contains("android:layout_height=\"wrap_content\""));
        assertTrue(layout + " " + id, view.contains("android:minHeight=\"@dimen/kq_size_badge\""));
        assertTrue(layout + " " + id, view.contains("android:minWidth=\"@dimen/kq_size_badge\""));
        assertEquals(layout + " " + id, -1, view.indexOf("android:layout_height=\"@dimen/kq_size_badge\""));
    }

    @Test
    public void every_count_on_its_plate_grows_with_the_text()
    {
        growsFrom20("air_row.xml", "air_row_unread");
        growsFrom20("air_row.xml", "air_row_reaction");
        growsFrom20("air_row.xml", "air_row_mention");
        growsFrom20("air_badge_jumps.xml", "air_badge_jump_reaction_count");
        growsFrom20("air_badge_jumps.xml", "air_badge_jump_mention_count");
        growsFrom20("message_list_layout.xml", "unread_messages_notice_count");
        growsFrom20("group_message_list_layout.xml", "unread_messages_notice_count");
    }
}
