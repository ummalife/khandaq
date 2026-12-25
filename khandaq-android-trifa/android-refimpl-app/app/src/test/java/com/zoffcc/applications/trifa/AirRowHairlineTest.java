package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, shared): the kit's rule between two rows (AirRowHairline): a hairline in the line colour over
 * each row but the first, none after the last, its own height between the rows, and its inset at the start edge, on
 * the right in a right-to-left layout.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirRowHairlineTest
{
    private static final int WIDTH = 400;
    private static final int ROW = 50;
    private static final int INSET = 30;
    private static final int HAIR = 2;
    private static final int LINE = 0xFFDCE7E4;

    /** What the decoration drew: each rectangle as {left, top, right, bottom}, and its colour. */
    private static final class Drawn extends Canvas
    {
        final List<int[]> rects = new ArrayList<>();
        final List<Integer> colours = new ArrayList<>();

        @Override
        public void drawRect(final float left, final float top, final float right, final float bottom,
                             @NonNull final Paint paint)
        {
            rects.add(new int[]{Math.round(left), Math.round(top), Math.round(right), Math.round(bottom)});
            colours.add(paint.getColor());
        }
    }

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = new View(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
        }

        @Override
        public int getItemCount()
        {
            return 3;
        }
    }

    @Rule
    public final Screens screens = new Screens();

    private RecyclerView list(final int direction, final int inset)
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        // The app's manifest says supportsRtl; the bare Application of the test says it here.
        screen.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final RecyclerView list = new RecyclerView(screen);
        list.setLayoutDirection(direction);
        list.setLayoutManager(new LinearLayoutManager(screen));
        list.setAdapter(new Rows());
        list.addItemDecoration(new AirRowHairline(LINE, HAIR, inset));
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(10 * ROW, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, 10 * ROW);
        return list;
    }

    @Test
    public void a_hairline_between_each_two_rows_and_none_over_the_first_or_after_the_last()
    {
        final RecyclerView list = list(View.LAYOUT_DIRECTION_LTR, 0);
        final int hair = HAIR;
        assertEquals(3, list.getChildCount());
        final RecyclerView.LayoutManager rows = list.getLayoutManager();
        assertEquals(0, rows.getTopDecorationHeight(list.getChildAt(0)));
        assertEquals(hair, rows.getTopDecorationHeight(list.getChildAt(1)));
        assertEquals(hair, rows.getTopDecorationHeight(list.getChildAt(2)));
        assertEquals(0, rows.getBottomDecorationHeight(list.getChildAt(2)));
        // The rows stand the hairline apart.
        assertEquals(ROW + hair, list.getChildAt(1).getTop());

        final Drawn drawn = new Drawn();
        list.getItemDecorationAt(0).onDraw(drawn, list, new RecyclerView.State());
        assertEquals(2, drawn.rects.size());
        assertEquals(0, drawn.rects.get(0)[0]);
        assertEquals(WIDTH, drawn.rects.get(0)[2]);
        assertEquals(list.getChildAt(1).getTop() - hair, drawn.rects.get(0)[1]);
        assertEquals(list.getChildAt(1).getTop(), drawn.rects.get(0)[3]);
        assertEquals(list.getChildAt(2).getTop(), drawn.rects.get(1)[3]);
        for (final int colour : drawn.colours)
        {
            assertEquals(LINE, colour);
        }
    }

    @Test
    public void on_a_screen_it_is_the_line_colour_and_the_hairline_stroke()
    {
        final String rule = ChatPinsTest.bare(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/AirRowHairline.java"));
        assertTrue(rule.contains("this(AirUi.color(context,R.color.kq_line),context.getResources()"
                                 + ".getDimensionPixelSize(R.dimen.kq_stroke_hairline),insetStart);"));
        assertTrue(rule.contains("AirRowHairline(finalContextcontext){this(context,0);}"));
        assertEquals(1f, BubbleTokens.dimension("kq_stroke_hairline"), 0f);
    }

    @Test
    public void the_inset_stands_at_the_start_on_either_side()
    {
        final Drawn ltr = new Drawn();
        final RecyclerView start = list(View.LAYOUT_DIRECTION_LTR, INSET);
        start.getItemDecorationAt(0).onDraw(ltr, start, new RecyclerView.State());
        assertEquals(INSET, ltr.rects.get(0)[0]);
        assertEquals(WIDTH, ltr.rects.get(0)[2]);

        final Drawn rtl = new Drawn();
        final RecyclerView end = list(View.LAYOUT_DIRECTION_RTL, INSET);
        assertEquals(View.LAYOUT_DIRECTION_RTL, end.getLayoutDirection());
        end.getItemDecorationAt(0).onDraw(rtl, end, new RecyclerView.State());
        assertEquals(0, rtl.rects.get(0)[0]);
        assertEquals(WIDTH - INSET, rtl.rects.get(0)[2]);
    }
}
