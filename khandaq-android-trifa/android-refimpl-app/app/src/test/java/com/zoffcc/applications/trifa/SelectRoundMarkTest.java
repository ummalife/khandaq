package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.appcompat.view.ActionMode;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static com.zoffcc.applications.trifa.BubbleRows.FILL;
import static com.zoffcc.applications.trifa.BubbleRows.GROUND;
import static com.zoffcc.applications.trifa.BubbleRows.SCRIM;
import static com.zoffcc.applications.trifa.BubbleRows.SELECTED;
import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static com.zoffcc.applications.trifa.BubbleRows.motion;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (20.12.2026, C03 Select, as on iOS): the round mark of a message in a conversation's Select. Every row but a
 * service line shows it while Select lasts, a ring, filled once its message is picked, and keeps its room from the
 * moment Select begins: a pick moves no bubble. Until then a bare check stood on the picked rows alone, and the bubble
 * of theirs jumped aside 28 dp for it at each pick. The row learns of Select where the app tells it, on each bind and
 * each pick (AirBubbles.setChosen), in a conversation's screen whose bar of Select is up. At 1dp to 1px, the tokens
 * read from their file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SelectRoundMarkTest
{
    private static final int LOG = 360;
    private static final int MARGIN = 12;
    /** The mark, a badge, 20, and 12 after it, as the list moves its rows aside for its marks (CNT-07). */
    private static final int MARK = 20;
    private static final int ROOM = MARK + 12;

    @Rule
    public final Screens screens = new Screens();

    /** The context of a row: the tokens, in a conversation's screen (attached, never made). */
    private Context chat;

    /** A row and what is in it. */
    private static final class Row
    {
        AirBubbleRow row;
        AirBubbleLayout bubble;
        Words words;
    }

    /** Words of a size of their own that note where the screen last drew them. */
    private static final class Words extends View
    {
        private final int width;
        private final int height;
        float drawnLeft = Float.NaN;

        Words(final Context context, final int width, final int height)
        {
            super(context);
            this.width = width;
            this.height = height;
            setWillNotDraw(false);
        }

        @Override
        protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
        {
            setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec));
        }

        @Override
        @SuppressWarnings("deprecation")
        protected void onDraw(final Canvas canvas)
        {
            final float[] values = new float[9];
            canvas.getMatrix().getValues(values);
            drawnLeft = values[Matrix.MTRANS_X];
        }
    }

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        framesOnTheClock();
        chat = BubbleTokens.context(screens.build(MessageListActivity.class).get(), 1f,
                                    SelectRoundMarkTest::glyph);
        MessageListActivity.amode = null;
    }

    @After
    public void tearDown()
    {
        MessageListActivity.amode = null;
        motion(true);
    }

    // ---- the room ----

    @Test
    public void while_select_lasts_a_pick_moves_no_bubble_of_theirs()
    {
        final Row r = row(AirBubbleRow.Side.START, 100);
        select(true);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        final int notPicked = r.row.bubbleBox().left;
        AirBubbles.setChosen(r.row, true);
        layOut(r);
        assertEquals("a pick moves no bubble", notPicked, r.row.bubbleBox().left);
        assertEquals("the room of the mark is kept from the moment Select begins", MARGIN + ROOM, notPicked);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        assertEquals("nor does taking it back", notPicked, r.row.bubbleBox().left);

        // Select ends: the room goes.
        select(false);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        assertEquals(MARGIN, r.row.bubbleBox().left);
    }

    @Test
    public void ours_stays_at_the_end_edge_and_never_runs_under_the_mark()
    {
        final Row r = row(AirBubbleRow.Side.END, 100);
        select(true);
        AirBubbles.setChosen(r.row, true);
        layOut(r);
        assertEquals(LOG - MARGIN, r.row.bubbleBox().right);
        // As wide as words can make it, at the start edge it stops past the room of the mark.
        final Row wide = row(AirBubbleRow.Side.END, 2 * LOG);
        AirBubbles.setChosen(wide.row, false);
        layOut(wide);
        assertEquals(LOG - MARGIN, wide.row.bubbleBox().right);
        assertTrue("from " + wide.row.bubbleBox().left, wide.row.bubbleBox().left >= MARGIN + ROOM);
    }

    @Test
    public void a_service_line_keeps_no_room_and_has_no_mark()
    {
        final Row r = row(AirBubbleRow.Side.CENTER, 100);
        r.bubble.setLook(AirBubbleLayout.Kind.LINE, FILL, SELECTED, GROUND, SCRIM);
        layOut(r);
        final int alone = r.row.bubbleBox().left;
        select(true);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        assertEquals(alone, r.row.bubbleBox().left);
        final Bitmap drawn = draw(r);
        for (int x = 0; x < alone; x++)
        {
            for (int y = 0; y < drawn.getHeight(); y++)
            {
                assertEquals("nothing before the line at " + x + "," + y, 0, Color.alpha(drawn.getPixel(x, y)));
            }
        }
        final AccessibilityNodeInfo info = r.row.createAccessibilityNodeInfo();
        assertFalse(info.isCheckable());
    }

    // ---- the mark ----

    @Test
    public void while_select_lasts_a_message_not_picked_has_a_ring_and_a_picked_one_the_filled_mark()
    {
        final Row r = row(AirBubbleRow.Side.START, 100);
        select(true);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        final int top = markTop(r);
        Bitmap drawn = draw(r);
        assertNear("the ring, in line-strong", AirUi.color(chat, R.color.kq_line_strong),
                   drawn.getPixel(MARGIN + 1, top + MARK / 2));
        assertEquals("nothing inside the ring", 0, Color.alpha(drawn.getPixel(MARGIN + MARK / 2, top + MARK / 2)));
        assertEquals("no white check", 0, whites(drawn, MARGIN, top));

        AirBubbles.setChosen(r.row, true);
        layOut(r);
        drawn = draw(r);
        assertNear("filled with switch-on", AirUi.color(chat, R.color.kq_switch_on),
                   drawn.getPixel(MARGIN + MARK / 2, top + 15));
        assertTrue("a white check on it", whites(drawn, MARGIN, top) >= 4);
    }

    @Test
    public void right_to_left_the_mark_and_its_room_are_at_the_right_edge()
    {
        final Row r = row(AirBubbleRow.Side.START, 100);
        r.row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        select(true);
        AirBubbles.setChosen(r.row, false);
        layOut(r);
        assertEquals(LOG - MARGIN - ROOM, r.row.bubbleBox().right);
        final Bitmap drawn = draw(r);
        assertNear(AirUi.color(chat, R.color.kq_line_strong), drawn.getPixel(LOG - MARGIN - 2, markTop(r) + MARK / 2));
        assertEquals("none at the left edge", 0, Color.alpha(drawn.getPixel(MARGIN + 1, markTop(r) + MARK / 2)));
    }

    @Test
    public void talkback_hears_a_message_of_select_as_checkable_and_checked_once_picked()
    {
        final Row r = row(AirBubbleRow.Side.START, 100);
        layOut(r);
        assertFalse("outside Select nothing to check", r.row.createAccessibilityNodeInfo().isCheckable());
        select(true);
        AirBubbles.setChosen(r.row, false);
        AccessibilityNodeInfo info = r.row.createAccessibilityNodeInfo();
        assertTrue(info.isCheckable());
        assertFalse(info.isChecked());
        AirBubbles.setChosen(r.row, true);
        info = r.row.createAccessibilityNodeInfo();
        assertTrue(info.isCheckable());
        assertTrue(info.isChecked());
    }

    // ---- the motion ----

    @Test
    public void the_room_comes_once_in_the_layout_time_and_at_once_with_reduced_motion()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        final Row r = row(AirBubbleRow.Side.START, 100);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(r.row, new FrameLayout.LayoutParams(LOG, ViewGroup.LayoutParams.WRAP_CONTENT));
        screen.setContentView(root);
        frames(5);
        final float before = drawnLeft(r);

        select(true);
        AirBubbles.setChosen(r.row, false);
        frames(1);
        assertTrue("it sets out from where it was: " + drawnLeft(r), drawnLeft(r) < before + ROOM / 4f);
        frames(8);
        final float underWay = drawnLeft(r);
        assertTrue("under way: " + underWay, underWay > before && underWay < before + ROOM);
        frames(20);
        assertEquals("in its place", before + ROOM, drawnLeft(r), 0.01f);
        // A pick in the meantime moves nothing.
        AirBubbles.setChosen(r.row, true);
        frames(20);
        assertEquals(before + ROOM, drawnLeft(r), 0.01f);

        // With reduced motion Select ends at once.
        motion(false);
        select(false);
        AirBubbles.setChosen(r.row, false);
        frames(1);
        assertEquals(before, drawnLeft(r), 0.01f);
    }

    // ---- the row and the screen ----

    /** The check glyph, which the unit tests do not have: its line drawn as kq_ic_check draws it, in black. */
    private static Drawable glyph(final int id)
    {
        if (id != R.drawable.kq_ic_check)
        {
            return null;
        }
        final Path line = new Path();
        line.moveTo(20f, 6f);
        line.lineTo(9f, 17f);
        line.lineTo(4f, 12f);
        final ShapeDrawable check = new ShapeDrawable(new PathShape(line, 24f, 24f));
        check.getPaint().setColor(Color.BLACK);
        check.getPaint().setStyle(Paint.Style.STROKE);
        check.getPaint().setStrokeWidth(1.8f);
        check.getPaint().setStrokeCap(Paint.Cap.ROUND);
        check.getPaint().setStrokeJoin(Paint.Join.ROUND);
        check.getPaint().setAntiAlias(true);
        return check;
    }

    /** The bar of Select up in the conversation, or gone. */
    private static void select(final boolean on)
    {
        MessageListActivity.amode = on ? new SelectTakesTheFieldTest.FakeMode(
                ApplicationProvider.getApplicationContext(), new ActionMode.Callback()
        {
            @Override
            public boolean onCreateActionMode(final ActionMode mode, final Menu menu)
            {
                return true;
            }

            @Override
            public boolean onPrepareActionMode(final ActionMode mode, final Menu menu)
            {
                return false;
            }

            @Override
            public boolean onActionItemClicked(final ActionMode mode, final MenuItem item)
            {
                return false;
            }

            @Override
            public void onDestroyActionMode(final ActionMode mode)
            {
            }
        }) : null;
    }

    private static LinearLayout.LayoutParams wrap()
    {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** A row of a message whose words are {@code width} wide, on its side. */
    private Row row(final AirBubbleRow.Side side, final int width)
    {
        final Row r = new Row();
        r.row = new AirBubbleRow(chat);
        final LinearLayout body = new LinearLayout(chat);
        body.setOrientation(LinearLayout.VERTICAL);
        r.row.addView(body, wrap());
        r.bubble = new AirBubbleLayout(chat);
        r.bubble.setLook(AirBubbleLayout.Kind.BUBBLE, FILL, SELECTED, GROUND, SCRIM);
        r.words = new Words(chat, width, 20);
        r.bubble.addView(r.words, wrap());
        body.addView(r.bubble, wrap());
        r.row.setSide(side);
        return r;
    }

    private static void layOut(final Row r)
    {
        r.row.measure(View.MeasureSpec.makeMeasureSpec(LOG, View.MeasureSpec.EXACTLY),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        r.row.layout(0, 0, LOG, r.row.getMeasuredHeight());
    }

    private static Bitmap draw(final Row r)
    {
        final Bitmap drawn = Bitmap.createBitmap(LOG, r.row.getHeight(), Bitmap.Config.ARGB_8888);
        r.row.draw(new Canvas(drawn));
        return drawn;
    }

    /** Where the screen draws the words of the row now. */
    private static float drawnLeft(final Row r)
    {
        draw(r);
        return r.words.drawnLeft;
    }

    /** The top of the mark: level with the middle of the bubble. */
    private static int markTop(final Row r)
    {
        return r.row.bubbleBox().top + (r.row.bubbleBox().height() - MARK) / 2;
    }

    /** The pixels of the mark at {@code left}, {@code top} that are white or nearly. */
    private static int whites(final Bitmap drawn, final int left, final int top)
    {
        int count = 0;
        for (int x = left; x < left + MARK; x++)
        {
            for (int y = top; y < top + MARK; y++)
            {
                final int pixel = drawn.getPixel(x, y);
                // The check is drawn smooth: most of its pixels are white with a little of the ground under them.
                if (Color.alpha(pixel) == 255 && Color.red(pixel) > 180 && Color.green(pixel) > 180
                    && Color.blue(pixel) > 180)
                {
                    count++;
                }
            }
        }
        return count;
    }

    private static void assertNear(final int expected, final int actual)
    {
        assertNear("", expected, actual);
    }

    private static void assertNear(final String what, final int expected, final int actual)
    {
        final String message = what + ": #" + Integer.toHexString(expected) + " drawn #" + Integer.toHexString(actual);
        assertEquals(message, 255, Color.alpha(actual), 8);
        assertEquals(message, Color.red(expected), Color.red(actual), 10);
        assertEquals(message, Color.green(expected), Color.green(actual), 10);
        assertEquals(message, Color.blue(expected), Color.blue(actual), 10);
    }
}
