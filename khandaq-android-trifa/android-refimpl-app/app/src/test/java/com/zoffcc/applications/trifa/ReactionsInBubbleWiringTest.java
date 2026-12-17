package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C03; design/DESIGN.md, Replies, forwards, reactions): who puts the reactions inside the bubble
 * and who keeps them under it. The row hands the reactions under its bubble to the bubble's meta; a photo, a video, an
 * album without a caption and a round video keep them under; a chip that holds no reaction of ours is on field-fill
 * inside, the kit's subtle. How they stand is AirEntryMetaLayoutTest's and AirBubbleRowTest's.
 */
public class ReactionsInBubbleWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_row_hands_its_reactions_to_the_meta_of_its_bubble()
    {
        final String parts = ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirBubbleRow.java"), "private void findParts()");
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(parts), "body.findViewById(R.id.reactions_row)",
                                   "finalAirEntryMetaLayoutmeta=metaIn(bubble);", "meta.adoptReactions(reactions);",
                                   "placeUnder();");
    }

    @Test
    public void a_picture_without_a_caption_and_a_round_video_keep_them_under_the_bubble()
    {
        final String stand = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirFileEntry.java"),
                                                                 "private static void stand("));
        assertTrue(stand.contains("v.frame.setReactionsUnder(pictured&&!visible(v.caption));"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "CircleEntry.java"))
                               .contains("frame.setReactionsUnder(true);"));
        // The meta keeps them only by the body, never on a plate.
        final String inside = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirEntryMetaLayout.java"),
                                                                  "boolean reactionsInside()"));
        assertTrue(inside.contains("returnplace==Place.BY_BODY&&!reactionsUnder;"));
    }

    @Test
    public void a_chip_of_theirs_inside_is_on_field_fill_and_ours_keep_the_tint()
    {
        final String chip = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirTranscript.java"),
                                                                "static void styleReactionChip("));
        ChatPinsTest.assertInOrder(chip, "chip.setBackgroundResource(own?R.drawable.air_bg_reaction_own"
                                         + ":R.drawable.air_bg_reaction);",
                                   "chip.setTag(R.id.air_reaction_own,own);");
        final String ground = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirReactionsLayout.java"),
                                                                  "private void ground("));
        assertTrue(ground.contains("chip.setBackgroundResource(inside?R.drawable.air_bg_reaction_inside"
                                   + ":R.drawable.air_bg_reaction);"));
        final String inside = ChatPinsTest.read("src/main/res/drawable/air_bg_reaction_inside.xml");
        assertTrue(inside.contains("<solid android:color=\"?attr/kqFieldFill\" />"));
        assertTrue(inside.contains("<corners android:radius=\"@dimen/kq_radius_round\" />"));
    }
}
