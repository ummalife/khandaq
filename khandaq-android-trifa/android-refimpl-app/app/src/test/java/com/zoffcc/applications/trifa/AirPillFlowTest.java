package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C02; DIFFS.md W3, main's decision 17.12.2026): with the phone's largest text (200 %) the filter
 * tabs of the list take a second row, as the kit's, instead of being squeezed into one and cut ("Запрось"). While they
 * fit they stand across the width as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirPillFlowTest
{
    private static final int GAP = 8;

    // ---- the filter tabs ----

    @Test
    public void the_tabs_spread_across_one_row_while_they_fit()
    {
        final int[][] places = AirPillFlow.places(new int[]{40, 60, 70, 80, 90}, 400, GAP);
        for (final int[] place : places)
        {
            assertEquals(0, place[0]);
        }
        assertEquals(0, places[0][1]);
        // The last ends at the end of the row; the spare width is shared between them.
        assertEquals(400 - 90, places[4][1]);
        assertEquals(40 + (400 - 340) / 4, places[1][1]);
    }

    @Test
    public void with_the_largest_text_they_take_a_second_row_none_cut()
    {
        // The words of 200 %: All, Online, In transit 2 fit in the row of 361; Requests 1 and Favorites go on.
        final int[] widths = {90, 110, 140, 170, 180};
        final int[][] places = AirPillFlow.places(widths, 361, GAP);
        assertArrayEquals(new int[]{0, 0}, places[0]);
        assertEquals(0, places[1][0]);
        assertEquals(0, places[2][0]);
        assertEquals(361 - 140, places[2][1]);
        assertEquals(1, places[3][0]);
        assertEquals(0, places[3][1]);
        assertEquals(1, places[4][0]);
        assertEquals(361 - 180, places[4][1]);
        // A row of one stands at the start.
        final int[][] alone = AirPillFlow.places(new int[]{300, 300}, 361, GAP);
        assertArrayEquals(new int[]{0, 0}, alone[0]);
        assertArrayEquals(new int[]{1, 0}, alone[1]);
    }

    @Test
    public void the_flow_lays_the_tabs_out_in_its_rows()
    {
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final AirPillFlow flow = new AirPillFlow(context);
        for (final int width : new int[]{90, 110, 140, 170, 180})
        {
            flow.addView(new View(context), new ViewGroup.LayoutParams(width, 48));
        }
        flow.setPadding(16, 0, 16, 0);
        flow.measure(View.MeasureSpec.makeMeasureSpec(393, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        flow.layout(0, 0, 393, flow.getMeasuredHeight());
        assertEquals(96, flow.getMeasuredHeight());
        assertEquals(16, flow.getChildAt(0).getLeft());
        assertEquals(393 - 16, flow.getChildAt(2).getRight());
        assertEquals(48, flow.getChildAt(3).getTop());
        assertEquals(16, flow.getChildAt(3).getLeft());
        assertEquals(393 - 16, flow.getChildAt(4).getRight());
    }

    @Test
    public void the_list_lays_its_tabs_in_the_flow()
    {
        final String layout = read("src/main/res/layout/fragment_air.xml");
        assertTrue(layout.contains("<com.zoffcc.applications.trifa.AirPillFlow\n"
                                   + "            android:id=\"@+id/air_pills\""));
        assertFalse(layout.contains("air_pills_scroll"));
        final String fragment = java("AirFragment.java");
        assertFalse(fragment.contains("new Space(context)"));
        assertFalse(fragment.contains("pillsScroll"));
        assertTrue(fragment.contains("private void setUpPills(final LayoutInflater inflater, final ViewGroup container)"));
    }
}
