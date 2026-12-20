package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import java.util.Arrays;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the colours of a bubble by its side and its state, by the names of the tokens, which both
 * themes have (design/DESIGN.md, "Bubbles: the conversation on every client", Colours).
 */
public class AirBubbleFillTest
{
    private static void colors(final AirBubbleFill fill, final String plain, final String selected, final String ink,
                               final String meta, final String link, final String plate)
    {
        assertEquals(plain, BubbleTokens.colorName(fill.fill));
        assertEquals(selected, BubbleTokens.colorName(fill.selected));
        assertEquals(ink, BubbleTokens.colorName(fill.ink));
        assertEquals(meta, BubbleTokens.colorName(fill.meta));
        assertEquals(link, BubbleTokens.colorName(fill.link));
        assertEquals(plate, BubbleTokens.colorName(fill.plate));
    }

    @Test
    public void ours_and_theirs_have_their_own_fill_inks_link_plate_and_selected_fill()
    {
        colors(AirBubbleFill.OWN, "kq_bubble_own", "kq_bubble_own_selected", "kq_bubble_own_ink", "kq_bubble_own_meta",
               "kq_bubble_own_link", "kq_bubble_own_plate");
        colors(AirBubbleFill.OTHER, "kq_bubble_other", "kq_bubble_other_selected", "kq_bubble_other_ink",
               "kq_bubble_other_meta", "kq_bubble_other_link", "kq_bubble_other_plate");
    }

    @Test
    public void a_message_that_mentions_you_keeps_selected_as_its_fill_with_the_inks_of_theirs()
    {
        colors(AirBubbleFill.MENTION, "kq_selected", "kq_bubble_other_selected", "kq_bubble_other_ink",
               "kq_bubble_other_meta", "kq_bubble_other_link", "kq_bubble_other");
    }

    @Test
    public void a_private_message_has_private_soft_on_either_side_with_the_inks_of_theirs()
    {
        colors(AirBubbleFill.PRIVATE, "kq_private_soft", "kq_bubble_other_selected", "kq_bubble_other_ink",
               "kq_bubble_other_meta", "kq_bubble_other_link", "kq_bubble_other");
    }

    @Test
    public void a_service_line_is_the_service_plate_with_the_second_ink()
    {
        assertEquals("kq_service_plate", BubbleTokens.colorName(AirBubbleFill.SERVICE.fill));
        assertEquals("kq_ink_2", BubbleTokens.colorName(AirBubbleFill.SERVICE.ink));
        assertEquals("kq_ink_2", BubbleTokens.colorName(AirBubbleFill.SERVICE.meta));
    }

    @Test
    public void the_fill_is_of_a_private_message_first_then_of_the_side_then_of_a_mention()
    {
        assertSame(AirBubbleFill.OWN, AirBubbleFill.of(true, false, false));
        assertSame(AirBubbleFill.OTHER, AirBubbleFill.of(false, false, false));
        assertSame(AirBubbleFill.MENTION, AirBubbleFill.of(false, false, true));
        // Our own words that name us are ours.
        assertSame(AirBubbleFill.OWN, AirBubbleFill.of(true, false, true));
        // A mention in a private message changes nothing, whoever wrote it.
        assertSame(AirBubbleFill.PRIVATE, AirBubbleFill.of(false, true, true));
        assertSame(AirBubbleFill.PRIVATE, AirBubbleFill.of(false, true, false));
        assertSame(AirBubbleFill.PRIVATE, AirBubbleFill.of(true, true, false));
        assertSame(AirBubbleFill.PRIVATE, AirBubbleFill.of(true, true, true));
    }

    @Test
    public void a_message_is_asked_by_its_direction_and_a_group_message_by_its_privacy_too()
    {
        final Message theirs = new Message();
        theirs.direction = 0;
        theirs.tox_friendpubkey = "AB";
        assertSame(AirBubbleFill.OTHER, AirTranscript.fillOf(theirs));
        final Message ours = new Message();
        ours.direction = 1;
        ours.tox_friendpubkey = "AB";
        assertSame(AirBubbleFill.OWN, AirTranscript.fillOf(ours));
        // In Saved Messages every bubble is ours, whichever way the row was stored.
        final Message saved = new Message();
        saved.direction = 0;
        saved.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
        assertTrue(AirTranscript.ours(saved));
        assertSame(AirBubbleFill.OWN, AirTranscript.fillOf(saved));

        final GroupMessage member = new GroupMessage();
        member.direction = 0;
        assertSame(AirBubbleFill.OTHER, AirTranscript.fillOf(member, false));
        assertSame(AirBubbleFill.MENTION, AirTranscript.fillOf(member, true));
        member.private_message = 1;
        assertSame(AirBubbleFill.PRIVATE, AirTranscript.fillOf(member, true));
        final GroupMessage own = new GroupMessage();
        own.direction = 1;
        assertSame(AirBubbleFill.OWN, AirTranscript.fillOf(own, false));
        own.private_message = 1;
        assertSame(AirBubbleFill.PRIVATE, AirTranscript.fillOf(own, false));
    }

    @Test
    public void every_colour_is_a_token_of_both_themes_and_the_fills_tell_the_sides_apart()
    {
        final Map<String, String> light = BubbleTokens.values("values/kq_colors.xml");
        final Map<String, String> dark = BubbleTokens.values("values-night/kq_colors.xml");
        for (final AirBubbleFill fill : AirBubbleFill.values())
        {
            for (final int id : Arrays.asList(fill.fill, fill.selected, fill.ink, fill.meta, fill.link, fill.plate))
            {
                final String name = BubbleTokens.colorName(id);
                assertTrue(fill + " " + name, light.containsKey(name));
                assertTrue(fill + " " + name, dark.containsKey(name));
            }
        }
        for (final boolean night : new boolean[]{false, true})
        {
            assertNotEquals(BubbleTokens.color("kq_bubble_own", night), BubbleTokens.color("kq_bubble_other", night));
            assertNotEquals(BubbleTokens.color("kq_bubble_own", night), BubbleTokens.color("kq_bubble_own_selected", night));
            assertNotEquals(BubbleTokens.color("kq_bubble_other", night),
                            BubbleTokens.color("kq_bubble_other_selected", night));
        }
    }

    @Test
    public void the_second_and_the_third_ink_are_not_used_inside_a_bubble()
    {
        for (final AirBubbleFill fill : AirBubbleFill.values())
        {
            if (fill == AirBubbleFill.SERVICE)
            {
                continue;
            }
            for (final int id : Arrays.asList(fill.fill, fill.selected, fill.ink, fill.meta, fill.link, fill.plate))
            {
                // The one exception: the time of a refused text, as iOS and the kit draw it (RefusedBubbleTest).
                if (fill == AirBubbleFill.REFUSED && id == fill.meta)
                {
                    assertEquals("kq_ink_2", BubbleTokens.colorName(id));
                    continue;
                }
                assertNotEquals("kq_ink_2", BubbleTokens.colorName(id));
                assertNotEquals("kq_ink_3", BubbleTokens.colorName(id));
            }
        }
    }
}
