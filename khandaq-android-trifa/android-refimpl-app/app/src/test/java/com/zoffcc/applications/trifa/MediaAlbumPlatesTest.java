package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.TextPaint;
import android.util.TypedValue;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 14, DESIGN-media-albums.md 1.2): the plates over the grid of an album on Android. For every count of 2
 * to 20, from the left and from the right, with a caption and without, an album that came whole and albums that go,
 * come or were not sent: the line of the album and the time with its marks, placed by the meta's own layout over a
 * picture the size of the grid, are plates. Nothing of a cell is drawn under a plate; the mark in the middle of a cell
 * a plate stands over goes above it, in the middle of the part of the cell above the plates, or is hidden where it does
 * not fit, and the cell still says its state; the play glyph is one size in a row; a cell no plate stands over keeps its
 * marks, the mark in its middle. The views are the framework's at 1dp to 1px (the app's resources are not loaded in the
 * unit tests): the sizes are the design's tokens, 36, 28 and 20 for the glyph, 8 and 2 around it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MediaAlbumPlatesTest
{
    private static final int WIDTH = 240;
    private static final MediaAlbumPlates.Sizes SIZES = new MediaAlbumPlates.Sizes(36, 28, 20, 8, 2);
    /** The sign of a state over a cell, as CellView pads it: "↓", "↻", "…" and a percent. */
    private static final float SIGN_WIDTH = 36;
    private static final float PERCENT_WIDTH = 52;
    private static final float SIGN_HEIGHT = 30;

    private Context context;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
    }

    /** What an item of an album is: its state over the cell, and whether it is a video. */
    private enum Item
    {
        HERE_PHOTO(null, false), HERE_VIDEO(null, true), MOVING("40%", false), MOVING_VIDEO("40%", true),
        OFFERED("↓", false), WAITING("…", false), FAILED("↻", false), FAILED_VIDEO("↻", true);

        @Nullable
        final String sign;
        final boolean video;

        Item(@Nullable final String sign, final boolean video)
        {
            this.sign = sign;
            this.video = video;
        }
    }

    /** A picture the size of the grid, told where the plate of the meta stands over it, as the grid is. */
    private static final class Picture extends View implements AirEntryMetaLayout.PlateOverPicture
    {
        @Nullable
        Rect plate;
        int told;

        Picture(final Context context)
        {
            super(context);
        }

        @Override
        public void plateOver(@Nullable final Rect plate)
        {
            this.plate = plate;
            told++;
        }
    }

    private TextView words(final String text)
    {
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, 12);
        view.setIncludeFontPadding(false);
        view.setPadding(0, 0, 0, 0);
        view.setText(text);
        return view;
    }

    /**
     * The time over a picture {@code height} tall, by the meta's own layout, in the picture's space: its plate where no
     * caption holds it, null under a caption.
     */
    @Nullable
    private Rect time(final int height, final boolean rtl, final boolean caption)
    {
        final AirEntryMetaLayout frame = new AirEntryMetaLayout(context);
        frame.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        final Picture picture = new Picture(context);
        body.addView(picture, new LinearLayout.LayoutParams(WIDTH, height));
        TextView words = null;
        if (caption)
        {
            words = words("Trip to Alanya");
            body.addView(words, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        frame.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView time = words("12:34");
        time.setId(R.id.date_time);
        frame.addView(time, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        final View mark = new View(context);
        mark.setId(R.id.m_icon);
        frame.addView(mark, new LinearLayout.LayoutParams(18, 18));
        frame.setPicture(picture, WIDTH, height);
        if (caption)
        {
            frame.setTailText(words);
        }
        frame.setPlace(caption ? AirEntryMetaLayout.Place.BY_BODY : AirEntryMetaLayout.Place.OVER, false);
        frame.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                      View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        frame.layout(0, 0, WIDTH, frame.getMeasuredHeight());
        assertTrue("the picture was not told where the meta stands", picture.told > 0);
        if (!caption)
        {
            // The plate the meta's layout drew, in the picture's space.
            final RectF drawn = frame.plate();
            assertNotNull("no plate under the time", picture.plate);
            assertEquals(Math.round(drawn.right) - picture.getLeft(), picture.plate.right);
            assertEquals(Math.round(drawn.bottom) - picture.getTop(), picture.plate.bottom);
        }
        return picture.plate;
    }

    /** The line of an album whose progress says {@code said}, by the grid's own rule, over a grid {@code height} tall. */
    private static RectF line(final String said, final boolean bar, final int height, final boolean rtl)
    {
        final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(12);
        final float room = MediaAlbumPlates.lineRoom(WIDTH, 1f);
        final Paint.FontMetrics metrics = paint.getFontMetrics();
        final float across = Math.min(room, paint.measureText(said));
        return MediaAlbumPlates.line(WIDTH, height, across, metrics.descent - metrics.ascent, bar, rtl, 1f);
    }

    private static MediaAlbumPlates.Marks marks(final Item item, final int[] cell, final boolean rtl)
    {
        final MediaAlbumPlates.Marks marks = new MediaAlbumPlates.Marks();
        if (item.sign != null)
        {
            marks.stateWidth = item.sign.endsWith("%") ? PERCENT_WIDTH : SIGN_WIDTH;
            marks.stateHeight = SIGN_HEIGHT;
        }
        marks.play = item.video && (item.sign == null);
        if (item.video && (item == Item.HERE_VIDEO || item == Item.FAILED_VIDEO || item == Item.MOVING_VIDEO))
        {
            // "0:12" at the top start corner, 6 in, as CellView has it.
            final float width = 34;
            final float left = rtl ? cell[2] - 6 - width : 6;
            marks.length = new RectF(left, 6, left + width, 6 + 18);
        }
        return marks;
    }

    @Test
    public void the_plates_cover_nothing_of_a_cell_for_2_to_20_items()
    {
        final Object[][] kinds = {
                {"came whole", null, false, new Item[]{Item.HERE_VIDEO, Item.HERE_PHOTO, Item.HERE_VIDEO}},
                {"sending", "Sending: 3 of 20, 40%", true,
                        new Item[]{Item.MOVING_VIDEO, Item.HERE_VIDEO, Item.MOVING, Item.FAILED}},
                {"coming", "Received: 7 of 20", false,
                        new Item[]{Item.MOVING_VIDEO, Item.HERE_VIDEO, Item.MOVING, Item.OFFERED, Item.WAITING,
                                   Item.FAILED}},
                {"not sent", "Not sent: 3", false,
                        new Item[]{Item.FAILED_VIDEO, Item.HERE_VIDEO, Item.FAILED, Item.HERE_PHOTO}},
        };
        int marksUnderTheTime = 0;
        int marksMoved = 0;
        for (int count = 2; count <= 20; count++)
        {
            for (final boolean caption : new boolean[]{false, true})
            {
                for (final boolean rtl : new boolean[]{false, true})
                {
                    final MediaAlbum.Drawn drawn = MediaAlbum.drawnFor(count, null, WIDTH, rtl);
                    final Rect timePlate = time(drawn.height, rtl, caption);
                    if (caption)
                    {
                        assertNull("the time over the grid under a caption", timePlate);
                    }
                    for (final Object[] kind : kinds)
                    {
                        final String what = kind[0] + ", " + count + " items" + (caption ? ", a caption" : "")
                                            + (rtl ? ", from the right" : "");
                        final Item[] pattern = (Item[]) kind[3];
                        final RectF linePlate = (kind[1] == null) ? null
                                                                  : line((String) kind[1], (Boolean) kind[2],
                                                                         drawn.height, rtl);
                        final RectF time = (timePlate == null) ? null : new RectF(timePlate);
                        if (linePlate != null && time != null)
                        {
                            assertFalse("the line covers the time: " + what, RectF.intersects(linePlate, time));
                        }
                        final Item[] items = new Item[count];
                        final MediaAlbumPlates.Marks[] marks = new MediaAlbumPlates.Marks[count];
                        for (int i = 0; i < count; i++)
                        {
                            // Turned by the count, so that from one count to the next other items come under the plates.
                            items[i] = pattern[(i + count) % pattern.length];
                            marks[i] = marks(items[i], drawn.cells[i], rtl);
                        }
                        final MediaAlbumPlates.Placed[] placed = MediaAlbumPlates.place(drawn.cells, linePlate, time,
                                                                                        marks, SIZES);
                        final Map<String, Set<Integer>> sides = new HashMap<>();
                        for (int i = 0; i < count; i++)
                        {
                            final int[] cell = drawn.cells[i];
                            final String cellName = "cell " + i + ": " + what;
                            final List<RectF> over = MediaAlbumPlates.platesOver(cell, linePlate, time);
                            final MediaAlbumPlates.Placed p = placed[i];
                            final boolean hasMark = marks[i].play || marks[i].stateWidth > 0;
                            if (p.mark != null)
                            {
                                assertTrue("a mark of " + cellName + " that has none", hasMark);
                                for (final RectF plate : over)
                                {
                                    if (RectF.intersects(plate, p.mark))
                                    {
                                        fail("a plate covers the mark of " + cellName);
                                    }
                                }
                            }
                            if (p.lengthShown)
                            {
                                assertFalse("a plate covers the length of " + cellName,
                                            MediaAlbumPlates.under(over, marks[i].length));
                                assertFalse("the length and the mark overlap in " + cellName,
                                            p.mark != null && RectF.intersects(p.mark, marks[i].length));
                            }
                            else if (marks[i].length != null)
                            {
                                assertTrue("the length hidden for nothing: " + cellName,
                                           MediaAlbumPlates.under(over, marks[i].length)
                                           || (p.mark != null && RectF.intersects(p.mark, marks[i].length)));
                            }
                            if (!hasMark)
                            {
                                continue;
                            }
                            if (marks[i].play)
                            {
                                sides.computeIfAbsent(cell[1] + ":" + cell[3], k -> new HashSet<>()).add(p.playSide);
                            }
                            if (over.isEmpty())
                            {
                                // Only the cells a plate stands over change.
                                assertNotNull("the mark of " + cellName + ", no plate over it, hidden", p.mark);
                                assertEquals("the mark off the middle: " + cellName, cell[3] / 2f, p.mark.centerY(),
                                             0.5f);
                                continue;
                            }
                            if (time != null && MediaAlbumPlates.platesOver(cell, null, time).size() > 0)
                            {
                                marksUnderTheTime++;
                            }
                            if (p.mark != null && p.mark.centerY() < cell[3] / 2f - 0.5f)
                            {
                                marksMoved++;
                                float top = cell[3];
                                for (final RectF plate : over)
                                {
                                    if (plate.left < p.mark.right && plate.right > p.mark.left)
                                    {
                                        top = Math.min(top, plate.top);
                                    }
                                }
                                assertEquals("the mark not in the middle above the plates: " + cellName, top / 2f,
                                             p.mark.centerY(), 0.5f);
                            }
                            assertEquals("hidden and placed at once: " + cellName, p.mark == null, p.markHidden);
                        }
                        for (final Map.Entry<String, Set<Integer>> row : sides.entrySet())
                        {
                            assertEquals("glyphs of " + row.getValue() + " in the row at " + row.getKey() + ": " + what,
                                         1, row.getValue().size());
                        }
                    }
                }
            }
        }
        assertTrue("the time stood over no mark, so that was not checked", marksUnderTheTime > 0);
        assertTrue("no mark went above a plate, so that was not checked", marksMoved > 0);
    }

    @Test
    public void a_mark_that_does_not_fit_above_a_plate_is_hidden_and_the_cell_still_says_its_state()
    {
        // A cell 80 square under a plate as tall as at the largest text: no glyph fits above it.
        final int[][] cells = {{0, 0, 80, 80}, {84, 0, 80, 80}};
        final RectF time = new RectF(0, 10, 164, 74);
        final MediaAlbumPlates.Marks failed = new MediaAlbumPlates.Marks();
        failed.stateWidth = SIGN_WIDTH;
        failed.stateHeight = SIGN_HEIGHT;
        final MediaAlbumPlates.Marks video = new MediaAlbumPlates.Marks();
        video.play = true;
        final MediaAlbumPlates.Placed[] placed = MediaAlbumPlates.place(cells, null, time,
                                                                        new MediaAlbumPlates.Marks[]{failed, video},
                                                                        SIZES);
        for (final MediaAlbumPlates.Placed p : placed)
        {
            assertTrue(p.markHidden);
            assertNull(p.mark);
        }
        assertEquals("Photo, Not sent", MediaAlbumPlates.spoken("Photo", "Not sent", SpokenJoin.ENGLISH));
        assertEquals("Video", MediaAlbumPlates.spoken("Video", null, SpokenJoin.ENGLISH));
        // A plate that leaves room: the same marks above it, in the middle of the part over it.
        final MediaAlbumPlates.Placed[] above = MediaAlbumPlates.place(cells, null, new RectF(0, 50, 164, 74),
                                                                       new MediaAlbumPlates.Marks[]{failed, video},
                                                                       SIZES);
        assertEquals(25f, above[0].mark.centerY(), 0.5f);
        assertEquals(25f, above[1].mark.centerY(), 0.5f);
        assertEquals(36, above[1].playSide);
        assertFalse(above[0].markHidden || above[1].markHidden);
        // A length a plate stands over gives way, as a mark under it does; clear of plates it shows.
        final MediaAlbumPlates.Marks clip = new MediaAlbumPlates.Marks();
        clip.play = true;
        clip.length = new RectF(6, 6, 40, 24);
        final int[][] one = {{0, 0, 80, 80}};
        assertFalse(MediaAlbumPlates.place(one, new RectF(0, 4, 80, 30), null, new MediaAlbumPlates.Marks[]{clip},
                                           SIZES)[0].lengthShown);
        assertTrue(MediaAlbumPlates.place(one, null, null, new MediaAlbumPlates.Marks[]{clip}, SIZES)[0].lengthShown);
    }

    /** Where the app draws by the rule, and says the state of a cell whose mark a plate hides. */
    @Test
    public void the_grid_and_its_cells_draw_by_the_plates_and_a_hidden_mark_is_still_said_and_tapped() throws IOException
    {
        final String ui = source("MediaAlbumUi.java");
        assertTrue(ui.contains("static final class AlbumGridView extends FrameLayout implements "
                               + "AirEntryMetaLayout.PlateOverPicture"));
        assertTrue(ui.contains("MediaAlbumPlates.place(cells, lined ? new RectF(line) : null,"));
        assertTrue(ui.contains("sizes = MediaAlbumPlates.Sizes.of(getResources());"));
        assertTrue(ui.contains("out.set(MediaAlbumPlates.line(getWidth(), getHeight(), lineAcross,"));
        // The cell says its state in words, a hidden mark keeps the cell's size and tap, and the signs are not read.
        assertTrue(ui.contains(
                "setContentDescription(MediaAlbumPlates.spoken(kind, spoken, SpokenJoin.of(getContext())));"));
        assertTrue(ui.contains("middle.setVisibility(placed.markHidden ? View.INVISIBLE : View.VISIBLE);"));
        assertTrue(ui.contains("state.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        assertTrue(ui.contains("cell.spokenState(context), cell.video && cell.here);"));
        assertTrue(ui.contains("setOnClickListener(v -> cell.tap(v.getContext(), album, container));"));
        // The frame of a video alone in a cell: the cell draws its own play glyph.
        assertTrue(ui.contains("takeShape(key, MediaAlbumShapes.known(cell.path));\n"
                               + "                                                               }, false);"));
        final String plates = source("MediaAlbumPlates.java");
        assertTrue(plates.contains("return new Sizes(res.getDimensionPixelSize(R.dimen.kq_size_control),\n"
                                   + "                             res.getDimensionPixelSize(R.dimen.kq_size_control_small),\n"
                                   + "                             res.getDimensionPixelSize(R.dimen.kq_size_badge),\n"
                                   + "                             res.getDimensionPixelSize(R.dimen.kq_space_8),\n"
                                   + "                             res.getDimensionPixelSize(R.dimen.kq_space_2));"));
    }

    private static String source(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/zoffcc/applications/trifa", name)),
                          StandardCharsets.UTF_8);
    }
}
