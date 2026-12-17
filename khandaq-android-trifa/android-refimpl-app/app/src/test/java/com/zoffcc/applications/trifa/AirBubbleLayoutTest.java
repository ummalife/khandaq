package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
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
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the bubble of a message (design/DESIGN.md, "Bubbles: the conversation on every client"):
 * its padding and the gaps in it, its width, a picture from edge to edge cut by its corners, a large emoji without a
 * ground of its own and a service line, and the one fill every mark of a message takes. The views are the framework's
 * at 1dp to 1px; the colours are given to it, as the app's own resources are not loaded in the unit tests.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBubbleLayoutTest
{
    private static final int WIDEST = 288;
    private static final int FILL = 0xFFD9EFEA;
    private static final int SELECTED = 0xFFC3E3DB;
    private static final int GROUND = 0xFFF4F5F8;
    private static final int SCRIM = 0x420A0C10;

    private Context context;

    /** A view of a size of its own, as words are. */
    private static final class Block extends View
    {
        private final int width;
        private final int height;
        private int measures;

        Block(final Context context, final int width, final int height)
        {
            super(context);
            this.width = width;
            this.height = height;
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            measures++;
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
        }
    }

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
    }

    @After
    public void tearDown()
    {
        BubbleRows.motion(true);
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private AirBubbleLayout bubble()
    {
        final AirBubbleLayout bubble = new AirBubbleLayout(context);
        bubble.setLook(AirBubbleLayout.Kind.BUBBLE, FILL, SELECTED, GROUND, SCRIM);
        bubble.bindMessage(1L);
        return bubble;
    }

    private Block add(final AirBubbleLayout bubble, final int id, final int width, final int height)
    {
        final Block block = new Block(context, width, height);
        block.setId(id);
        bubble.addView(block, wrap());
        return block;
    }

    /** The frame of a text with its time, as air_entry_text has it. */
    private AirEntryMetaLayout frame(final AirBubbleLayout bubble, final String words)
    {
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.addView(text(words, 16), wrap());
        final TextView time = text("12:34", 12);
        time.setId(R.id.date_time);
        frame.addView(time, wrap());
        bubble.addView(frame, wrap());
        return frame;
    }

    /** The frame of a picture alone, or with something under it. */
    private AirEntryMetaLayout pictured(final AirBubbleLayout bubble, final View picture, final int width,
                                        final int height, final boolean over)
    {
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(picture, new LinearLayout.LayoutParams(width, height));
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.addView(body, wrap());
        final TextView time = text("12:34", 12);
        time.setId(R.id.date_time);
        frame.addView(time, wrap());
        frame.setPicture(picture, width, height);
        frame.setPlace(over ? AirEntryMetaLayout.Place.OVER : AirEntryMetaLayout.Place.BY_BODY, false);
        bubble.addView(frame, wrap());
        return frame;
    }

    private TextView text(final String words, final int px)
    {
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, px);
        view.setIncludeFontPadding(false);
        view.setPadding(0, 0, 0, 0);
        view.setText(words);
        return view;
    }

    private static void layOut(final AirBubbleLayout bubble)
    {
        bubble.measure(View.MeasureSpec.makeMeasureSpec(WIDEST, View.MeasureSpec.AT_MOST),
                       View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        bubble.layout(0, 0, bubble.getMeasuredWidth(), bubble.getMeasuredHeight());
    }

    // ---- padding, gaps and width ----

    @Test
    public void a_bubble_is_as_wide_as_its_content_with_12_at_its_sides_and_9_over_and_under_it()
    {
        final AirBubbleLayout bubble = bubble();
        final Block words = add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        assertEquals(124, bubble.getWidth());
        assertEquals(38, bubble.getHeight());
        assertEquals(12, words.getLeft());
        assertEquals(9, words.getTop());
        // What its ground fills is all of it.
        assertEquals(new Rect(0, 0, 124, 38), bubble.groundBox());
    }

    @Test
    public void it_is_never_wider_than_the_widest()
    {
        final AirBubbleLayout bubble = bubble();
        final Block words = add(bubble, View.NO_ID, 400, 20);
        layOut(bubble);
        assertEquals(WIDEST, bubble.getWidth());
        assertEquals(WIDEST - 24, words.getWidth());
    }

    @Test
    public void the_name_is_followed_by_4_and_a_note_a_forwarded_line_and_a_quote_by_4()
    {
        final AirBubbleLayout bubble = bubble();
        final Block name = add(bubble, R.id.air_entry_author, 80, 14);
        final Block note = add(bubble, R.id.air_entry_note, 70, 10);
        final Block forward = add(bubble, R.id.air_entry_forward, 60, 12);
        final Block quote = add(bubble, R.id.chat_reply_quote_block, 90, 30);
        final Block words = add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        assertEquals(9, name.getTop());
        // Redesign v2 (W1): the kit's .km-author, 4 under the name (2 before).
        assertEquals(name.getBottom() + 4, note.getTop());
        assertEquals(note.getBottom() + 4, forward.getTop());
        assertEquals(forward.getBottom() + 4, quote.getTop());
        assertEquals(quote.getBottom() + 4, words.getTop());
        assertEquals(words.getBottom() + 9, bubble.getHeight());
        // A name is as wide as its words; the plate of a quote has the width of the bubble.
        assertEquals(80, name.getWidth());
        assertEquals(100, quote.getWidth());
        assertEquals(124, bubble.getWidth());

        // What is gone takes neither room nor a gap.
        note.setVisibility(View.GONE);
        forward.setVisibility(View.GONE);
        quote.setVisibility(View.GONE);
        layOut(bubble);
        assertEquals(name.getBottom() + 4, words.getTop());
    }

    @Test
    public void the_name_of_a_file_is_a_name_too()
    {
        final AirBubbleLayout bubble = bubble();
        final Block name = add(bubble, R.id.air_file_author, 80, 14);
        final Block file = add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        assertEquals(name.getBottom() + 4, file.getTop());
    }

    @Test
    public void a_short_text_under_a_long_quote_has_its_meta_at_the_end_edge_of_the_bubble()
    {
        final AirBubbleLayout bubble = bubble();
        add(bubble, R.id.chat_reply_quote_block, 200, 30);
        final AirEntryMetaLayout frame = frame(bubble, "Yes");
        layOut(bubble);
        assertEquals(224, bubble.getWidth());
        assertEquals(200, frame.getWidth());
        assertTrue(frame.isMetaOnLastLine());
        assertEquals(200, frame.findViewById(R.id.date_time).getRight());
    }

    @Test
    public void the_words_of_a_message_are_laid_out_once()
    {
        final AirBubbleLayout bubble = bubble();
        final AirEntryMetaLayout frame = frame(bubble, "The words of a message that takes more than one line of it");
        layOut(bubble);
        final TextView words = (TextView) frame.getChildAt(0);
        final Object once = words.getLayout();
        assertTrue(words.getLayout().getLineCount() > 1);
        // Bound again without a change (a payload), in the same width.
        bubble.requestLayout();
        layOut(bubble);
        assertTrue(once == words.getLayout());
    }

    @Test
    public void in_a_right_to_left_screen_everything_starts_at_the_right()
    {
        final AirBubbleLayout bubble = bubble();
        bubble.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        final Block name = add(bubble, R.id.air_entry_author, 40, 14);
        final Block words = add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        assertEquals(124 - 12, name.getRight());
        assertEquals(124 - 12, words.getRight());
    }

    // ---- a picture ----

    /**
     * KHANDAQ (redesign v2, 16.12.2026, for dsg-media): a picture stands 4 in from every edge of its bubble with
     * nothing over or under it, the bubble's fill around it; it filled the bubble from edge to edge before.
     */
    @Test
    public void a_picture_stands_4_in_from_the_edges_of_its_bubble_and_says_its_width()
    {
        final AirBubbleLayout bubble = bubble();
        final View picture = new View(context);
        final AirEntryMetaLayout frame = pictured(bubble, picture, 200, 150, true);
        layOut(bubble);
        assertEquals(200 + 2 * 4, bubble.getWidth());
        assertEquals(150 + 2 * 4, bubble.getHeight());
        assertEquals(200, picture.getWidth());
        assertEquals(150, picture.getHeight());
        assertEquals(4, frame.getLeft());
        assertEquals(4, frame.getTop());
        assertEquals(new Rect(4, 4, 204, 154), bubble.pictureBox());
        // In a right-to-left screen the same.
        bubble.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        layOut(bubble);
        assertEquals(4, frame.getLeft());
        assertEquals(new Rect(0, 0, 208, 158), bubble.groundBox());
        // The tokens: the inset is space 4, the corners the bubble's radius less it.
        assertEquals(4, AirBubbleLayout.PICTURE_INSET_DP);
        assertEquals(16 - 4, AirBubbleLayout.PICTURE_RADIUS_DP);
    }

    @Test
    public void a_picture_wider_than_the_widest_bubble_is_taken_down_and_a_narrow_one_has_the_least_bubble()
    {
        final AirBubbleLayout wide = bubble();
        final View picture = new View(context);
        pictured(wide, picture, 300, 150, true);
        layOut(wide);
        assertEquals(WIDEST, wide.getWidth());
        // 280 of 300 wide, between the insets.
        assertEquals(WIDEST - 8, picture.getWidth());
        assertEquals(140, picture.getHeight());

        final AirBubbleLayout narrow = bubble();
        pictured(narrow, new View(context), 60, 200, true);
        layOut(narrow);
        assertEquals(120, narrow.getWidth());
    }

    @Test
    public void what_stands_over_a_picture_keeps_the_padding()
    {
        final AirBubbleLayout bubble = bubble();
        final Block name = add(bubble, R.id.air_file_author, 80, 14);
        final Block quote = add(bubble, R.id.chat_reply_quote_block, 90, 30);
        final AirEntryMetaLayout frame = pictured(bubble, new View(context), 200, 150, true);
        layOut(bubble);
        assertEquals(12, name.getLeft());
        assertEquals(9, name.getTop());
        assertEquals(12, quote.getLeft());
        assertEquals(208 - 24, quote.getWidth());
        assertEquals(4, frame.getLeft());
        assertEquals(200, frame.getWidth());
        assertEquals(quote.getBottom() + 4, frame.getTop());
        // Nothing under it: the inset is its bottom.
        assertEquals(frame.getBottom() + 4, bubble.getHeight());
    }

    /** The kit: the picture 4 in, what stands under it 6 more, 10 from the bubble's edge on either side. */
    @Test
    public void what_stands_under_a_picture_stands_10_from_the_edge_of_the_bubble()
    {
        for (final boolean rtl : new boolean[]{false, true})
        {
            final AirBubbleLayout bubble = bubble();
            bubble.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            final LinearLayout body = new LinearLayout(context);
            body.setOrientation(LinearLayout.VERTICAL);
            final View picture = new View(context);
            body.addView(picture, new LinearLayout.LayoutParams(200, 150));
            final Block state = new Block(context, 60, 20);
            body.addView(state, wrap());
            final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
            frame.addView(body, wrap());
            final TextView time = text("12:34", 12);
            time.setId(R.id.date_time);
            frame.addView(time, wrap());
            frame.setPicture(picture, 200, 150);
            frame.setRow(state);
            frame.setPlace(AirEntryMetaLayout.Place.BY_BODY, false);
            bubble.addView(frame, wrap());
            layOut(bubble);
            assertEquals(4, frame.getLeft());
            assertEquals(4, frame.getTop());
            final int stateLeft = frame.getLeft() + body.getLeft() + state.getLeft();
            if (rtl)
            {
                assertEquals(bubble.getWidth() - 10, stateLeft + state.getWidth());
            }
            else
            {
                assertEquals(10, stateLeft);
            }
            // Something stands under the picture: its own padding is the bottom, no inset under it.
            assertEquals(frame.getBottom(), bubble.getHeight());
        }
    }

    @Test
    public void a_map_is_as_wide_as_the_widest_bubble_less_the_inset_and_its_words_keep_the_padding_under_it()
    {
        final AirBubbleLayout bubble = bubble();
        final android.widget.ImageView map = new android.widget.ImageView(context);
        // As HelperLocationMessage makes it.
        map.setTag("khandaq_location_map");
        assertTrue(HelperLocationMessage.isMap(map));
        bubble.addView(map, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 140));
        final AirEntryMetaLayout frame = frame(bubble, "41.00824, 28.97836");
        layOut(bubble);
        assertEquals(WIDEST, bubble.getWidth());
        assertEquals(WIDEST - 8, map.getWidth());
        assertEquals(4, map.getLeft());
        assertEquals(4, map.getTop());
        assertEquals(140, map.getHeight());
        assertEquals(new Rect(4, 4, WIDEST - 4, 144), bubble.pictureBox());
        assertEquals(map.getBottom() + 9, frame.getTop());
        assertEquals(12, frame.getLeft());
        assertEquals(frame.getBottom() + 9, bubble.getHeight());
        // A map that is gone leaves a text.
        map.setVisibility(View.GONE);
        layOut(bubble);
        assertEquals(9, frame.getTop());
        assertTrue(bubble.getWidth() < WIDEST);
    }

    @Test
    public void the_corners_of_a_picture_are_cut_round_and_the_bubble_shows_around_it()
    {
        for (final boolean rtl : new boolean[]{false, true})
        {
            final AirBubbleLayout bubble = bubble();
            bubble.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            final View picture = new View(context);
            picture.setBackgroundColor(Color.RED);
            final AirEntryMetaLayout frame = pictured(bubble, picture, 200, 150, true);
            frame.findViewById(R.id.date_time).setVisibility(View.GONE);
            // Round at the top start and the bottom end, the tail at the other two.
            bubble.setCorners(16f, 4f, 16f, 4f);
            layOut(bubble);
            // Task 16, stage 3: the log may stand on a wallpaper (a pattern, a gradient, a photo). What lies outside
            // the bubble's shape shows it, never the conversation's ground.
            final Bitmap drawn = drawOver(bubble, WALLPAPER);
            final int right = bubble.getWidth() - 1;
            final int bottom = bubble.getHeight() - 1;
            for (final int[] tip : new int[][]{{0, 0}, {right, 0}, {right, bottom}, {0, bottom}})
            {
                assertEquals(WALLPAPER, drawn.getPixel(tip[0], tip[1]));
            }
            // The 4 around the picture is the bubble's fill.
            assertEquals(FILL, drawn.getPixel(104, 1));
            assertEquals(FILL, drawn.getPixel(1, 79));
            assertEquals(FILL, drawn.getPixel(right - 1, 79));
            assertEquals(FILL, drawn.getPixel(104, bottom - 1));
            // The picture's own corners are round (12) whatever the bubble's: their tips show the fill, not red.
            for (final int[] tip : new int[][]{{5, 5}, {right - 5, 5}, {right - 5, bottom - 5}, {5, bottom - 5}})
            {
                assertEquals(FILL, drawn.getPixel(tip[0], tip[1]));
            }
            // The bubble of a picture draws in a hardware layer of its own, where the cut is made once per content.
            assertEquals(View.LAYER_TYPE_HARDWARE, bubble.getLayerType());
            // All the rest of the picture is the picture.
            assertEquals(Color.RED, drawn.getPixel(104, 4));
            assertEquals(Color.RED, drawn.getPixel(104, 153));
            assertEquals(Color.RED, drawn.getPixel(4, 79));
            assertEquals(Color.RED, drawn.getPixel(203, 79));
            assertEquals(Color.RED, drawn.getPixel(24, 24));
        }
    }

    @Test
    public void a_bubble_of_words_is_its_fill_in_its_shape_and_nothing_else()
    {
        final AirBubbleLayout bubble = bubble();
        add(bubble, View.NO_ID, 100, 44);
        bubble.setCorners(16f, 16f, 16f, 6f);
        layOut(bubble);
        final Bitmap drawn = draw(bubble);
        assertEquals(FILL, drawn.getPixel(62, 30));
        assertEquals(FILL, drawn.getPixel(0, 30));
        assertEquals(FILL, drawn.getPixel(62, 0));
        assertEquals(0, Color.alpha(drawn.getPixel(0, 0)));
        assertEquals(0, Color.alpha(drawn.getPixel(123, 0)));
        // No border and no shadow: the edge is the fill, what is outside is nothing.
        assertEquals(FILL, drawn.getPixel(3, bubble.getHeight() - 4));
        assertEquals(0, Color.alpha(drawn.getPixel(120, bubble.getHeight() - 4)));
    }

    private static Bitmap draw(final View view)
    {
        final Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    /** A wallpaper of the test's: a colour no ground of a theme has. */
    private static final int WALLPAPER = 0xFF2E7D5B;

    /** A view drawn over a wallpaper of one colour, as a log on a wallpaper draws it. */
    private static Bitmap drawOver(final View view, final int wallpaper)
    {
        final Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(wallpaper);
        view.draw(new Canvas(bitmap));
        return bitmap;
    }

    // ---- a large emoji, a service line ----

    @Test
    public void a_large_emoji_has_no_padding_and_its_ground_is_the_emoji_alone()
    {
        final AirBubbleLayout bubble = bubble();
        bubble.setLook(AirBubbleLayout.Kind.EMOJI, FILL, SELECTED, GROUND, SCRIM);
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.addView(new Block(context, 150, 60), wrap());
        final TextView time = text("12:34", 12);
        time.setId(R.id.date_time);
        frame.addView(time, wrap());
        frame.setPlace(AirEntryMetaLayout.Place.UNDER, false);
        bubble.addView(frame, wrap());
        layOut(bubble);
        assertEquals(150, bubble.getWidth());
        assertEquals(new Rect(0, 0, 150, 60), bubble.groundBox());
        assertTrue(bubble.getHeight() > 60);
        // Nothing lies under it at rest; chosen, the selected fill of its side.
        assertEquals(0, Color.alpha(bubble.ground().color()));
        bubble.setChosen(true);
        assertEquals(SELECTED, bubble.ground().color());
        final Bitmap drawn = draw(bubble);
        assertEquals(SELECTED, drawn.getPixel(75, 30));
        assertEquals(0, Color.alpha(drawn.getPixel(75, 61)));
    }

    @Test
    public void the_name_over_a_large_emoji_in_a_group_stands_at_its_side_without_padding()
    {
        final AirBubbleLayout bubble = bubble();
        bubble.setLook(AirBubbleLayout.Kind.EMOJI, FILL, SELECTED, GROUND, SCRIM);
        final Block name = add(bubble, R.id.air_entry_author, 80, 14);
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.addView(new Block(context, 50, 60), wrap());
        frame.setPlace(AirEntryMetaLayout.Place.UNDER, false);
        bubble.addView(frame, wrap());
        layOut(bubble);
        assertEquals(0, name.getLeft());
        assertEquals(0, name.getTop());
        assertEquals(name.getBottom() + 4, frame.getTop());
        assertEquals(new Rect(0, 18, 50, 78), bubble.groundBox());
    }

    @Test
    public void a_service_line_is_a_plate_with_10_at_its_sides_and_4_over_and_under_it()
    {
        final AirBubbleLayout bubble = bubble();
        bubble.setLook(AirBubbleLayout.Kind.LINE, FILL, SELECTED, GROUND, SCRIM);
        final Block words = add(bubble, View.NO_ID, 100, 16);
        layOut(bubble);
        assertEquals(120, bubble.getWidth());
        assertEquals(24, bubble.getHeight());
        assertEquals(10, words.getLeft());
        assertEquals(4, words.getTop());
    }

    // ---- the marks ----

    @Test
    public void the_choice_the_open_menu_and_the_light_are_the_one_selected_fill()
    {
        final AirBubbleLayout bubble = bubble();
        add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        assertEquals(FILL, bubble.ground().color());
        bubble.setChosen(true);
        assertTrue(bubble.isChosen());
        assertEquals(SELECTED, bubble.ground().color());
        // A menu that opens and closes over a chosen one leaves it chosen.
        bubble.setMenuOpen(true);
        assertEquals(SELECTED, bubble.ground().color());
        bubble.setMenuOpen(false);
        assertEquals(SELECTED, bubble.ground().color());
        bubble.setChosen(false);
        assertEquals(FILL, bubble.ground().color());
        // Off the window there is nothing to fade.
        bubble.setMenuOpen(true);
        assertEquals(SELECTED, bubble.ground().color());
        bubble.setMenuOpen(false);
        assertEquals(FILL, bubble.ground().color());
    }

    @Test
    public void another_message_in_the_row_begins_unmarked_and_the_same_one_keeps_its_mark()
    {
        final AirBubbleLayout bubble = bubble();
        add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        bubble.setChosen(true);
        bubble.setMenuOpen(true);
        bubble.bindMessage(1L);
        assertEquals(SELECTED, bubble.ground().color());
        bubble.bindMessage(2L);
        assertEquals(FILL, bubble.ground().color());
        assertFalse(bubble.isChosen());
    }

    @Test
    public void a_mark_takes_no_layout()
    {
        final AirBubbleLayout bubble = bubble();
        final Block words = add(bubble, View.NO_ID, 100, 20);
        layOut(bubble);
        final int measures = words.measures;
        bubble.setChosen(true);
        bubble.setMenuOpen(true);
        bubble.setCorners(16f, 6f, 16f, 16f);
        assertFalse(bubble.isLayoutRequested());
        assertEquals(measures, words.measures);
    }

    /** A white picture that is all there is in {@code bubble}, without a time over it. */
    private AirEntryMetaLayout whitePicture(final AirBubbleLayout bubble)
    {
        final View picture = new View(context);
        picture.setBackgroundColor(Color.WHITE);
        final AirEntryMetaLayout frame = pictured(bubble, picture, 200, 150, true);
        frame.findViewById(R.id.date_time).setVisibility(View.GONE);
        layOut(bubble);
        return frame;
    }

    private static void assertDimmed(final boolean dimmed, final AirBubbleLayout bubble)
    {
        assertEquals(dimmed, draw(bubble).getPixel(100, 75) != Color.WHITE);
    }

    @Test
    public void over_a_picture_alone_the_scrim_shows_the_choice_and_the_light()
    {
        final AirBubbleLayout bubble = bubble();
        final AirEntryMetaLayout frame = whitePicture(bubble);
        assertDimmed(false, bubble);
        bubble.setChosen(true);
        assertDimmed(true, bubble);
        bubble.setChosen(false);
        assertDimmed(false, bubble);
        // With reduced motion the light stands still.
        BubbleRows.motion(false);
        bubble.light(ReplyTargetJump.FLASH_MS);
        assertDimmed(true, bubble);
        bubble.bindMessage(2L);
        assertDimmed(false, bubble);

        // With a name over it, or a caption under it, the fill shows it and the picture stays as it is.
        add(bubble, R.id.air_file_author, 80, 14);
        bubble.removeView(frame);
        bubble.addView(frame, wrap());
        layOut(bubble);
        bubble.setChosen(true);
        assertEquals(Color.WHITE, draw(bubble).getPixel(100, frame.getTop() + 75));
        assertEquals(SELECTED, draw(bubble).getPixel(150, 4));
    }

    @Test
    public void a_picture_alone_is_not_dimmed_while_its_menu_is_open()
    {
        final AirBubbleLayout bubble = bubble();
        whitePicture(bubble);
        bubble.setMenuOpen(true);
        assertDimmed(false, bubble);
        // Its fill is the selected one all the same, and the scrim of the menu leaves out all of it.
        assertEquals(SELECTED, bubble.ground().color());
        assertEquals(new Rect(0, 0, bubble.getWidth(), bubble.getHeight()), bubble.groundBox());
        bubble.setMenuOpen(false);
        assertDimmed(false, bubble);

        // Nor by the light of the jump that brought it here, which is back as the menu goes,
        BubbleRows.motion(false);
        bubble.light(ReplyTargetJump.FLASH_MS);
        bubble.setMenuOpen(true);
        assertDimmed(false, bubble);
        bubble.setMenuOpen(false);
        assertDimmed(true, bubble);
        // nor by the choice, when Select is picked under the menu, before the menu goes.
        bubble.bindMessage(2L);
        bubble.setMenuOpen(true);
        bubble.setChosen(true);
        assertDimmed(false, bubble);
        bubble.setMenuOpen(false);
        assertDimmed(true, bubble);
    }

    // ---- what the old bubbles gave their views ----

    @Test
    public void a_padding_or_a_background_of_the_old_bubbles_has_no_effect()
    {
        final AirBubbleLayout bubble = bubble();
        add(bubble, View.NO_ID, 100, 20);
        bubble.setPadding(40, 40, 40, 40);
        bubble.setPaddingRelative(40, 40, 40, 40);
        bubble.setBackgroundColor(Color.RED);
        bubble.setBackgroundResource(0);
        layOut(bubble);
        assertEquals(124, bubble.getWidth());
        assertEquals(38, bubble.getHeight());
        assertEquals(FILL, draw(bubble).getPixel(62, 4));
    }
}
