package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.TimeZone;
import androidx.test.core.app.ApplicationProvider;

import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): where a bubble stands in its row (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Sides and width): ours at the end edge, theirs at the start edge, at the margin of a column that is the whole
 * log at any width (inbox #138); the tile level with the bottom of the bubble; the gap its run asks for above it; the
 * check mark of Select at the start edge; the press on the bubble alone. At 1dp to 1px, the tokens read from their file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBubbleRowTest
{
    private static final int LOG = 360;
    private static final int MARGIN = 12;

    private Context app;

    /** A row and what is in it. */
    private static final class Row
    {
        AirBubbleRow row;
        LinearLayout body;
        AirBubbleLayout bubble;
        View words;
        View reactions;
        AirTileView tile;
    }

    /** A view of a size of its own, as words are. */
    private static final class Block extends View
    {
        private final int width;
        private final int height;

        Block(final Context context, final int width, final int height)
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

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        // An arrival goes by the clock from the moment it was marked, and only a test moves the clock.
        framesOnTheClock();
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** A row of a message whose words are {@code width} wide, at a font scale, with a tile when asked. */
    private Row row(final int width, final float fontScale, final boolean tile)
    {
        final Context context = BubbleTokens.context(app, fontScale);
        final Row r = new Row();
        r.row = new AirBubbleRow(context);
        if (tile)
        {
            r.tile = new AirTileView(context);
            // The tile of the sender, 32 (tile-sender, since W1).
            r.row.addView(r.tile, new LinearLayout.LayoutParams(32, 32));
        }
        r.body = new LinearLayout(context);
        r.body.setOrientation(LinearLayout.VERTICAL);
        r.row.addView(r.body, wrap());
        r.bubble = new AirBubbleLayout(context);
        r.bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFD9EFEA, 0xFFC3E3DB, 0xFFF4F5F8, 0x420A0C10);
        r.words = new Block(context, width, 20);
        r.bubble.addView(r.words, wrap());
        r.body.addView(r.bubble, wrap());
        r.reactions = new Block(context, 40, 24);
        r.reactions.setVisibility(View.GONE);
        r.body.addView(r.reactions, wrap());
        return r;
    }

    private static void layOut(final Row r, final int log)
    {
        r.row.measure(View.MeasureSpec.makeMeasureSpec(log, View.MeasureSpec.EXACTLY),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        r.row.layout(0, 0, log, r.row.getMeasuredHeight());
    }

    // ---- the sides ----

    @Test
    public void theirs_stand_at_the_start_edge_and_ours_at_the_end_edge()
    {
        final Row r = row(100, 1f, false);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, LOG);
        assertEquals(MARGIN, r.row.bubbleBox().left);
        assertEquals(124, r.row.bubbleBox().width());
        r.row.setSide(AirBubbleRow.Side.END);
        layOut(r, LOG);
        assertEquals(LOG - MARGIN, r.row.bubbleBox().right);
        // A service line has no side.
        r.row.setSide(AirBubbleRow.Side.CENTER);
        layOut(r, LOG);
        assertEquals((LOG - 124) / 2, r.row.bubbleBox().left);
    }

    @Test
    public void in_a_right_to_left_screen_the_sides_change_places()
    {
        final Row r = row(100, 1f, false);
        r.row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, LOG);
        assertEquals(LOG - MARGIN, r.row.bubbleBox().right);
        r.row.setSide(AirBubbleRow.Side.END);
        layOut(r, LOG);
        assertEquals(MARGIN, r.row.bubbleBox().left);
    }

    /**
     * KHANDAQ (inbox #138, owner 04.12.2026): a tablet and a phone on its side too, as in Telegram. The column stopped at
     * the text measure (760) in the middle of the log, and both sides stood in the middle.
     */
    @Test
    public void in_a_wide_log_ours_stand_at_its_end_edge_and_theirs_at_its_start_edge()
    {
        final Row r = row(100, 1f, false);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, 1000);
        assertEquals(MARGIN, r.row.bubbleBox().left);
        r.row.setSide(AirBubbleRow.Side.END);
        layOut(r, 1000);
        assertEquals(1000 - MARGIN, r.row.bubbleBox().right);
        // Right to left, the other way round.
        r.row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        layOut(r, 1000);
        assertEquals(MARGIN, r.row.bubbleBox().left);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, 1000);
        assertEquals(1000 - MARGIN, r.row.bubbleBox().right);
        // A service line stands in the middle of the log.
        r.row.setSide(AirBubbleRow.Side.CENTER);
        layOut(r, 1000);
        assertEquals((1000 - 124) / 2, r.row.bubbleBox().left);
    }

    @Test
    public void the_widest_bubble_is_its_share_of_the_column_and_all_of_it_at_the_accessibility_sizes()
    {
        final Row r = row(1000, 1f, false);
        layOut(r, LOG);
        // Redesign v2: 0.94 (16.12.2026, four fifths before) of the column between its margins (17.12.2026).
        assertEquals((LOG - 2 * MARGIN) * AirBubbleWidth.COLUMN_SHARE_PER_MILLE / 1000, r.row.bubbleBox().width());
        final Row large = row(1000, 1.3f, false);
        layOut(large, LOG);
        assertEquals(LOG - 2 * MARGIN, large.row.bubbleBox().width());
        final Row wide = row(1000, 1f, false);
        layOut(wide, 1200);
        assertEquals(AirBubbleWidth.inProportion(520, 16f * AirTranscript.textFactor(), 16f),
                     wide.row.bubbleBox().width());
    }

    // ---- the gap above, and what stands under the bubble ----

    @Test
    public void the_gap_its_run_asks_for_stands_above_the_bubble()
    {
        final Row r = row(100, 1f, false);
        r.row.setGapAbove(8);
        layOut(r, LOG);
        assertEquals(8, r.row.bubbleBox().top);
        assertEquals(8 + 38, r.row.getHeight());
        r.row.setGapAbove(2);
        layOut(r, LOG);
        assertEquals(2, r.row.bubbleBox().top);
        assertEquals(2 + 38, r.row.getHeight());
    }

    @Test
    public void the_reactions_stand_under_the_bubble_at_its_side_and_are_no_part_of_it()
    {
        final Row r = row(100, 1f, false);
        r.reactions.setVisibility(View.VISIBLE);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, LOG);
        assertEquals(38, r.row.bubbleBox().bottom);
        assertEquals(38, r.body.getTop() + r.reactions.getTop());
        assertEquals(MARGIN, r.body.getLeft() + r.reactions.getLeft());
        r.row.setSide(AirBubbleRow.Side.END);
        layOut(r, LOG);
        assertEquals(LOG - MARGIN, r.body.getLeft() + r.reactions.getRight());
        // Reactions wider than a short bubble leave it at its side too.
        final Row shortOne = row(5, 1f, false);
        shortOne.reactions.setVisibility(View.VISIBLE);
        shortOne.row.setSide(AirBubbleRow.Side.END);
        layOut(shortOne, LOG);
        assertEquals(LOG - MARGIN, shortOne.row.bubbleBox().right);
        assertEquals(5 + 24, shortOne.row.bubbleBox().width());
    }

    /**
     * KHANDAQ (redesign v2, C03): reactions inside the bubble, in its meta, as the phones have them: the bubble keeps the
     * corners of its place in its run, the gap above it is its run's, the row ends with the bubble (nothing stands under
     * it to push the next one away) and the tile stays level with its bottom.
     */
    @Test
    public void reactions_inside_the_bubble_keep_its_corners_its_run_and_its_tile()
    {
        final Context context = BubbleTokens.context(app, 1f);
        final AirBubbleRow row = new AirBubbleRow(context);
        final AirTileView tile = new AirTileView(context);
        row.addView(tile, new LinearLayout.LayoutParams(32, 32));
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        row.addView(body, wrap());
        final AirBubbleLayout bubble = new AirBubbleLayout(context);
        bubble.setLook(AirBubbleLayout.Kind.BUBBLE, 0xFFD9EFEA, 0xFFC3E3DB, 0xFFF4F5F8, 0x420A0C10);
        body.addView(bubble, wrap());
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.addView(new Block(context, 100, 20), wrap());
        final TextView time = new TextView(context);
        time.setId(R.id.date_time);
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12);
        time.setIncludeFontPadding(false);
        time.setText("12:34");
        frame.addView(time, wrap());
        bubble.addView(frame, wrap());
        final AirReactionsLayout reactions = new AirReactionsLayout(context);
        reactions.setId(R.id.reactions_row);
        reactions.addView(new Block(context, 30, 24));
        body.addView(reactions, wrap());
        row.setSide(AirBubbleRow.Side.START);
        assertSame(bubble, row.bubble());
        assertSame(frame, reactions.getParent());

        // The middle of a run of three of theirs, a minute apart, as AirBubbles.place sets it.
        final AirBubbleRun.Sizes sizes = new AirBubbleRun.Sizes(16, 6, 4, 2, 8);
        final TimeZone utc = TimeZone.getTimeZone("UTC");
        final long noon = 1_764_590_400_000L;
        final AirBubbleRun.Answer answer = AirBubbleRun.of(
                new AirConversationModel.RunKey("AMINA", noon, true), false,
                new AirConversationModel.RunKey("AMINA", noon + 60_000L, true), false,
                new AirConversationModel.RunKey("AMINA", noon + 120_000L, true), false, utc, sizes);
        assertTrue(answer.joinsAbove);
        assertTrue(answer.joinsBelow);
        row.setGapAbove(answer.gapAbove);
        bubble.setCorners(answer.topStart, answer.topEnd, answer.bottomEnd, answer.bottomStart);
        row.measure(View.MeasureSpec.makeMeasureSpec(LOG, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, LOG, row.getMeasuredHeight());

        final float[] corners = bubble.corners();
        assertEquals(answer.topStart, corners[0], 0f);
        assertEquals(answer.topEnd, corners[1], 0f);
        assertEquals(answer.bottomEnd, corners[2], 0f);
        assertEquals(answer.bottomStart, corners[3], 0f);
        assertEquals(answer.gapAbove, row.bubbleBox().top);
        // The chips are in the bubble, and nothing of the row stands under it.
        assertTrue(reactions.getWidth() > 0);
        assertTrue(row.bubbleBox().height() >= 24);
        assertEquals(row.bubbleBox().bottom, row.getHeight());
        assertEquals(row.bubbleBox().bottom, tile.getBottom());
    }

    // ---- the tile ----

    @Test
    public void the_tile_stands_in_its_column_level_with_the_bottom_of_the_bubble()
    {
        final Row r = row(100, 1f, true);
        r.row.setSide(AirBubbleRow.Side.START);
        r.row.setGapAbove(8);
        r.reactions.setVisibility(View.VISIBLE);
        layOut(r, LOG);
        assertEquals(MARGIN, r.tile.getLeft());
        assertEquals(MARGIN + 32, r.tile.getRight());
        assertEquals(r.row.bubbleBox().bottom, r.tile.getBottom());
        // 8 after it the bubble, and the same where the tile is another bubble's.
        assertEquals(MARGIN + 32 + 8, r.row.bubbleBox().left);
        r.tile.setVisibility(View.INVISIBLE);
        layOut(r, LOG);
        assertEquals(MARGIN + 32 + 8, r.row.bubbleBox().left);
        // Without a column at the margin.
        r.tile.setVisibility(View.GONE);
        layOut(r, LOG);
        assertEquals(MARGIN, r.row.bubbleBox().left);
        // Mirrored.
        r.tile.setVisibility(View.VISIBLE);
        r.row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        layOut(r, LOG);
        assertEquals(LOG - MARGIN, r.tile.getRight());
        assertEquals(LOG - MARGIN - 32 - 8, r.row.bubbleBox().right);
    }

    @Test
    public void the_tile_does_not_make_the_row_taller()
    {
        final Row r = row(100, 1f, true);
        r.row.setSide(AirBubbleRow.Side.START);
        r.row.setGapAbove(8);
        layOut(r, LOG);
        assertEquals(8 + 38, r.row.getHeight());
        r.tile.setVisibility(View.GONE);
        layOut(r, LOG);
        assertEquals(8 + 38, r.row.getHeight());
    }

    // ---- what arrives ----

    @Test
    public void a_tile_from_the_bubble_above_does_not_come_in_with_the_message()
    {
        final Row r = row(100, 1f, true);
        final long key = -7001L;
        AirTranscript.markArrival(key);
        r.row.arrive(key, false);
        assertEquals(0f, r.body.getAlpha(), 0f);
        assertEquals(8f, r.body.getTranslationY(), 0f);
        assertEquals(1f, r.tile.getAlpha(), 0f);
        assertEquals(0f, r.tile.getTranslationY(), 0f);
        // The first bubble of a run brings its own.
        r.row.arrive(key, true);
        assertEquals(0f, r.tile.getAlpha(), 0f);
        assertEquals(8f, r.tile.getTranslationY(), 0f);
        // Another message in the row stands in its place.
        r.row.arrive(-7002L, true);
        assertEquals(1f, r.body.getAlpha(), 0f);
        assertEquals(0f, r.body.getTranslationY(), 0f);
        assertEquals(1f, r.tile.getAlpha(), 0f);
        assertEquals(0f, r.tile.getTranslationY(), 0f);
    }

    // ---- Select ----

    @Test
    public void while_select_lasts_theirs_stand_past_the_round_mark_picked_or_not_and_ours_stays()
    {
        // KHANDAQ (20.12.2026, C03 Select): the room is Select's, not a pick's (SelectRoundMarkTest): 20 and 12.
        final Row r = row(100, 1f, false);
        r.row.setSide(AirBubbleRow.Side.START);
        r.row.setChecked(true);
        layOut(r, LOG);
        assertEquals("a pick alone moves nothing", MARGIN, r.row.bubbleBox().left);
        r.row.setChoosing(true);
        layOut(r, LOG);
        assertEquals(MARGIN + 20 + 12, r.row.bubbleBox().left);
        r.row.setChecked(false);
        layOut(r, LOG);
        assertEquals(MARGIN + 20 + 12, r.row.bubbleBox().left);
        r.row.setSide(AirBubbleRow.Side.END);
        layOut(r, LOG);
        assertEquals(LOG - MARGIN, r.row.bubbleBox().right);
        r.row.setSide(AirBubbleRow.Side.START);
        r.row.setChoosing(false);
        layOut(r, LOG);
        assertEquals(MARGIN, r.row.bubbleBox().left);
    }

    @Test
    public void the_mark_of_a_choice_is_the_bubbles_and_the_rows_and_a_row_has_no_ground()
    {
        final Row r = row(100, 1f, false);
        layOut(r, LOG);
        // From any view of the row, as the press that chose it gives it.
        AirBubbles.setChosen(r.words, true);
        assertTrue(r.row.isChecked());
        assertTrue(r.bubble.isChosen());
        AirBubbles.setChosen(r.row, false);
        assertFalse(r.row.isChecked());
        assertFalse(r.bubble.isChosen());
        r.row.setBackgroundColor(0xFFFF0000);
        assertEquals(null, r.row.getBackground());
    }

    // ---- the press ----

    @Test
    public void outside_select_a_press_beside_the_bubble_is_no_press_on_the_message()
    {
        final Row r = row(100, 1f, false);
        r.row.setClickable(true);
        r.row.setGapAbove(8);
        r.row.setSide(AirBubbleRow.Side.START);
        layOut(r, LOG);
        assertFalse(press(r, 300f, 20f));
        assertFalse(press(r, 20f, 3f));
        assertTrue(press(r, 20f, 20f));
    }

    private static boolean press(final Row r, final float x, final float y)
    {
        final MotionEvent down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, x, y, 0);
        try
        {
            return r.row.onTouchEvent(down);
        }
        finally
        {
            down.recycle();
        }
    }

    @Test
    public void in_select_a_tap_anywhere_in_the_row_chooses_its_message()
    {
        // No link, quote, reaction or Play in the row takes the tap there: it is the row's own listener that chooses.
        final String path = "src/main/java/com/zoffcc/applications/trifa/";
        final String row = AntispamOnRequestTest.code(BubbleTokens.read(path + "AirBubbleRow.java"));
        assertEquals("{returnAirBubbles.choosing(getContext())||super.onInterceptTouchEvent(event);}",
                     ChatPinsTest.body(row, "public boolean onInterceptTouchEvent(final MotionEvent event)")
                             .replaceAll("\\s+", ""));
        for (final String holder : new String[]{
                "MessageListHolder_text_incoming_not_read", "MessageListHolder_text_outgoing_not_read",
                "MessageListHolder_text_outgoing_read", "MessageListHolder_file_incoming_state_cancel",
                "MessageListHolder_file_outgoing_state_cancel", "GroupMessageListHolder_text_incoming_not_read",
                "GroupMessageListHolder_text_outgoing_read", "GroupMessageListHolder_file_incoming_state_cancel",
                "GroupMessageListHolder_file_outgoing_state_cancel"})
        {
            final String code = AntispamOnRequestTest.code(BubbleTokens.read(path + holder + ".java"));
            assertTrue(holder, code.contains("layout_message_container.setOnClickListener(onclick_listener);"));
        }
        // Outside Select each takes its own.
        final Row r = row(100, 1f, false);
        layOut(r, LOG);
        final MotionEvent down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 20f, 20f, 0);
        assertFalse(r.row.onInterceptTouchEvent(down));
        down.recycle();
    }

    @Test
    public void the_row_of_a_message_is_found_by_its_container()
    {
        final Row r = row(100, 1f, false);
        assertNotNull(r.row.bubble());
        r.row.setId(org.khandaq.messenger.R.id.layout_message_container);
        assertEquals(r.row, AirBubbleRow.of(r.row));
        assertEquals(null, AirBubbleRow.of(null));
        assertEquals(null, AirBubbleRow.of(new View(app)));
    }
}
