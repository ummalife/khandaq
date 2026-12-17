package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the reactions under a bubble (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Replies, forwards, reactions): chips 4 below it and 4 apart, from its start edge for theirs, to its end edge
 * for ours, wrapping within the widest bubble; a pill on the colour of their bubbles, one that holds ours on that of
 * ours. At 1dp to 1px, the tokens read from their file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirReactionsLayoutTest
{
    private static final int GAP = 4;
    private static final int LOG = 360;

    private Context context;

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        context = BubbleTokens.context(app, 1f);
    }

    /** A chip of a size of its own. */
    private static final class Chip extends View
    {
        private final int width;
        private final int height;

        Chip(final Context context, final int width, final int height)
        {
            super(context);
            this.width = width;
            this.height = height;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
        }
    }

    private AirReactionsLayout chips(final int... widths)
    {
        final AirReactionsLayout chips = new AirReactionsLayout(context);
        for (final int width : widths)
        {
            chips.addView(new Chip(context, width, 24));
        }
        return chips;
    }

    private static void layOut(final AirReactionsLayout chips, final int room)
    {
        chips.measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        chips.layout(0, 0, chips.getMeasuredWidth(), chips.getMeasuredHeight());
    }

    private static void assertAt(final AirReactionsLayout chips, final int index, final int left, final int top)
    {
        assertEquals("left of " + index, left, chips.getChildAt(index).getLeft());
        assertEquals("top of " + index, top, chips.getChildAt(index).getTop());
    }

    // ---- the lines ----

    @Test
    public void chips_stand_4_apart_on_a_line_as_wide_as_they_are()
    {
        final AirReactionsLayout chips = chips(40, 30, 50);
        layOut(chips, 300);
        assertEquals(40 + GAP + 30 + GAP + 50, chips.getMeasuredWidth());
        assertEquals(24, chips.getMeasuredHeight());
        assertAt(chips, 0, 0, 0);
        assertAt(chips, 1, 44, 0);
        assertAt(chips, 2, 78, 0);
    }

    @Test
    public void chips_wrap_within_their_room_4_below()
    {
        final AirReactionsLayout chips = chips(40, 30, 50, 60);
        // The first two fill it to the pixel.
        layOut(chips, 74);
        assertEquals(74, chips.getMeasuredWidth());
        assertEquals(24 * 3 + GAP * 2, chips.getMeasuredHeight());
        assertAt(chips, 1, 44, 0);
        assertAt(chips, 2, 0, 28);
        assertAt(chips, 3, 0, 56);
        // One less and the second goes to the next line.
        layOut(chips, 73);
        assertAt(chips, 1, 0, 28);
        // A chip is never wider than the room.
        layOut(chips, 20);
        assertEquals(20, chips.getChildAt(3).getWidth());
        assertEquals(20, chips.getMeasuredWidth());
    }

    @Test
    public void a_chip_that_is_gone_takes_nothing_and_no_chips_no_room()
    {
        final AirReactionsLayout chips = chips(40, 30, 50);
        chips.getChildAt(1).setVisibility(View.GONE);
        layOut(chips, 300);
        assertEquals(40 + GAP + 50, chips.getMeasuredWidth());
        assertAt(chips, 2, 44, 0);
        final AirReactionsLayout none = chips();
        layOut(none, 300);
        assertEquals(0, none.getMeasuredWidth());
        assertEquals(0, none.getMeasuredHeight());
    }

    @Test
    public void each_line_of_ours_ends_at_the_end_edge()
    {
        final AirReactionsLayout chips = chips(40, 30, 20);
        chips.setAtEnd(true);
        layOut(chips, 80);
        assertEquals(74, chips.getMeasuredWidth());
        assertAt(chips, 0, 0, 0);
        assertAt(chips, 1, 44, 0);
        assertAt(chips, 2, 54, 28);
        chips.setAtEnd(false);
        layOut(chips, 80);
        assertAt(chips, 2, 0, 28);
    }

    @Test
    public void in_a_right_to_left_screen_the_edges_change_places()
    {
        final AirReactionsLayout chips = chips(40, 30, 20);
        chips.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        layOut(chips, 80);
        assertAt(chips, 0, 34, 0);
        assertAt(chips, 1, 0, 0);
        assertAt(chips, 2, 54, 28);
        chips.setAtEnd(true);
        layOut(chips, 80);
        assertAt(chips, 0, 34, 0);
        assertAt(chips, 2, 0, 28);
    }

    // ---- under the bubble ----

    /** A row of a message 200 wide with the chips under it. */
    private AirBubbleRow row(final AirReactionsLayout chips, final int words)
    {
        final AirBubbleRow row = new AirBubbleRow(context);
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        row.addView(body, wrap());
        final AirBubbleLayout bubble = new AirBubbleLayout(context);
        bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFD9EFEA, 0xFFC3E3DB, 0xFFF4F5F8, 0x420A0C10);
        bubble.addView(new Chip(context, words, 20), wrap());
        body.addView(bubble, wrap());
        chips.setId(R.id.reactions_row);
        final LinearLayout.LayoutParams under = wrap();
        under.topMargin = GAP;
        body.addView(chips, under);
        // As after inflating: the row knows its parts.
        assertNotNull(row.bubble());
        return row;
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static void layOut(final AirBubbleRow row)
    {
        row.measure(View.MeasureSpec.makeMeasureSpec(LOG, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, LOG, row.getMeasuredHeight());
    }

    /** Where a chip stands in its row. */
    private static Rect boxIn(final AirBubbleRow row, final View chip)
    {
        final Rect box = new Rect(0, 0, chip.getWidth(), chip.getHeight());
        row.offsetDescendantRectToMyCoords(chip, box);
        return box;
    }

    @Test
    public void theirs_start_at_the_start_edge_of_the_bubble_and_ours_end_at_its_end_edge()
    {
        final AirReactionsLayout theirs = chips(40, 30);
        final AirBubbleRow their = row(theirs, 200);
        their.setSide(AirBubbleRow.Side.START);
        layOut(their);
        assertEquals(their.bubbleBox().left, boxIn(their, theirs.getChildAt(0)).left);
        assertEquals(their.bubbleBox().bottom + GAP, boxIn(their, theirs.getChildAt(0)).top);
        assertEquals(their.bubbleBox().height() + GAP + 24, their.getMeasuredHeight());

        final AirReactionsLayout ours = chips(40, 30);
        final AirBubbleRow our = row(ours, 200);
        our.setSide(AirBubbleRow.Side.END);
        layOut(our);
        assertEquals(our.bubbleBox().right, boxIn(our, ours.getChildAt(1)).right);
    }

    @Test
    public void chips_of_a_short_message_may_be_wider_than_its_bubble_and_never_than_the_widest()
    {
        final AirReactionsLayout chips = chips(60, 60, 60, 60, 60, 60);
        final AirBubbleRow row = row(chips, 20);
        row.setSide(AirBubbleRow.Side.START);
        layOut(row);
        final int widest = AirBubbleRow.widestIn(context.getResources(), LOG, 8, 0);
        assertTrue(chips.getMeasuredWidth() > row.bubbleBox().width());
        assertTrue(chips.getMeasuredWidth() <= widest);
        assertTrue(chips.getMeasuredHeight() > 24);
        // The bubble keeps its own width.
        assertEquals(44, row.bubbleBox().width());
    }

    // ---- the look ----

    @Test
    public void the_row_takes_the_width_of_its_chips_4_below_the_bubble()
    {
        final String xml = BubbleTokens.read("src/main/res/layout/chat_reactions_row.xml");
        assertTrue(xml.contains("<com.zoffcc.applications.trifa.AirReactionsLayout"));
        assertTrue(xml.contains("android:id=\"@+id/reactions_row\""));
        assertTrue(xml.contains("android:layout_width=\"wrap_content\""));
        assertTrue(xml.contains("android:layout_marginTop=\"@dimen/kq_space_4\""));
        assertFalse(xml.contains("match_parent"));
        assertEquals(4f, BubbleTokens.dimension("kq_space_4"), 0f);
    }

    @Test
    public void a_chip_is_a_pill_on_the_colour_of_a_bubble_without_a_line()
    {
        final String theirs = BubbleTokens.read("src/main/res/drawable/air_bg_reaction.xml");
        assertTrue(theirs.contains("<solid android:color=\"?attr/kqBubbleOther\" />"));
        final String ours = BubbleTokens.read("src/main/res/drawable/air_bg_reaction_own.xml");
        // Redesign v2 (the kit's pressed .km-heart): ours on the tint.
        assertTrue(ours.contains("<solid android:color=\"?attr/kqSelected\" />"));
        for (final String chip : new String[]{theirs, ours})
        {
            assertTrue(chip.contains("<corners android:radius=\"@dimen/kq_radius_round\" />"));
            assertFalse(chip.contains("<stroke"));
        }
        final String style = bare(ChatPinsTest.body(code("AirTranscript.java"), "static void styleReactionChip("));
        assertTrue(style.contains(bare(
                "TextViewCompat.setTextAppearance(chip, R.style.TextAppearance_KQ_Air_CaptionStrong);")));
        assertTrue(style.contains(bare("chip.setFontFeatureSettings(\"tnum\");")));
        assertTrue(style.contains(bare("own ? R.color.kq_accent : AirBubbleFill.OTHER.meta")));
        assertTrue(style.contains(bare("own ? R.drawable.air_bg_reaction_own : R.drawable.air_bg_reaction")));
        assertTrue(style.contains(bare("final int h = res.getDimensionPixelSize(R.dimen.kq_space_10);"
                                       + " final int v = res.getDimensionPixelSize(R.dimen.kq_space_4);"
                                       + " chip.setPaddingRelative(h, v, h, v);")));
        assertEquals(R.color.kq_bubble_own_ink, AirBubbleFill.OWN.ink);
        assertEquals(R.color.kq_bubble_other_ink, AirBubbleFill.OTHER.ink);
        assertEquals(R.color.kq_bubble_other_meta, AirBubbleFill.OTHER.meta);
    }

    @Test
    public void every_kind_of_message_has_the_same_chips_and_the_bar_of_the_menu_keeps_its_look()
    {
        final String chips = bare(ChatPinsTest.body(code("ChatReactionsUiHelper.java"),
                                                    "static void bind_reactions_row("));
        assertTrue(chips.contains("AirTranscript.styleReactionChip(chip,own);"));
        assertFalse(chips.contains("isEntry"));
        assertTrue(code("AirReactionBar.java").contains("R.drawable.air_bg_reaction_bar_own"));
        final String bar = BubbleTokens.read("src/main/res/drawable/air_bg_reaction_bar_own.xml");
        assertTrue(bar.contains("<solid android:color=\"?attr/kqSelected\" />"));
        assertTrue(bar.contains("android:color=\"?attr/kqLineStrong\""));
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
