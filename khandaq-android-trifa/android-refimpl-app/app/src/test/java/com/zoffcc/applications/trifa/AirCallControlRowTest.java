package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (redesign v2, C07): the call screen's control row: its shown controls in columns of the same width, in one
 * row or two to a row, in their order, from the right in a right-to-left language, a gone control taking no column.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirCallControlRowTest
{
    private static final int WIDTH = 400;
    private static final int PAD = 10;
    private static final int HIGH = 50;
    private static final int GAP = 12;

    private static AirCallControlRow row(final int controls, final boolean rtl)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        // As the app's manifest says (supportsRtl), so a view takes the direction it is given.
        context.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final AirCallControlRow row = new AirCallControlRow(context);
        row.setPadding(PAD, PAD, PAD, PAD);
        row.setRowGap(GAP);
        row.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        for (int i = 0; i < controls; i++)
        {
            final View control = new View(context);
            control.setMinimumHeight(HIGH);
            row.addView(control, new ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                  ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return row;
    }

    private static void lay(final AirCallControlRow row)
    {
        row.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, row.getMeasuredWidth(), row.getMeasuredHeight());
    }

    @Test
    public void every_shown_control_takes_a_column_of_one_row()
    {
        final AirCallControlRow row = row(4, false);
        lay(row);
        assertEquals(HIGH + 2 * PAD, row.getMeasuredHeight());
        for (int i = 0; i < 4; i++)
        {
            assertEquals(PAD + i * 95, row.getChildAt(i).getLeft());
            assertEquals(95, row.getChildAt(i).getWidth());
            assertEquals(PAD, row.getChildAt(i).getTop());
        }
    }

    @Test
    public void a_gone_control_takes_no_column()
    {
        final AirCallControlRow row = row(4, false);
        row.getChildAt(1).setVisibility(View.GONE);
        lay(row);
        assertEquals(PAD, row.getChildAt(0).getLeft());
        assertEquals(PAD + 126, row.getChildAt(2).getLeft());
        assertEquals(PAD + 2 * 126, row.getChildAt(3).getLeft());
    }

    @Test
    public void two_to_a_row_in_their_order()
    {
        final AirCallControlRow row = row(4, false);
        row.setColumns(2);
        lay(row);
        assertEquals(2 * HIGH + GAP + 2 * PAD, row.getMeasuredHeight());
        assertEquals(PAD, row.getChildAt(0).getLeft());
        assertEquals(PAD + 190, row.getChildAt(1).getLeft());
        assertEquals(PAD, row.getChildAt(2).getLeft());
        assertEquals(PAD + HIGH + GAP, row.getChildAt(2).getTop());
        assertEquals(190, row.getChildAt(3).getWidth());
        row.setColumns(0);
        lay(row);
        assertEquals(HIGH + 2 * PAD, row.getMeasuredHeight());
    }

    @Test
    public void right_to_left_starts_at_the_right()
    {
        final AirCallControlRow row = row(4, true);
        row.setColumns(2);
        lay(row);
        assertEquals(WIDTH - PAD - 190, row.getChildAt(0).getLeft());
        assertEquals(PAD, row.getChildAt(1).getLeft());
        assertEquals(WIDTH - PAD - 190, row.getChildAt(2).getLeft());
    }
}
