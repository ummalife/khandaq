package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11 Appearance; DIFFS.md W1, main's decisions 17.12.2026): the six theme cards in the kit's
 * grid, three to a row on the kit's phone (3 x 2), where they scrolled sideways in one row. As many cards to a row as
 * fit 8 apart, two on a narrow phone; the first at the start, the last at the end, the spare width shared between
 * them; the rows 8 apart; mirrored right to left. The cards keep the measures of design/DESIGN.md.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ThemeGridTest
{
    /** A card: the conversation of 104 in its ring of 4 each side, its name under it. */
    private static final int CARD = 112;
    private static final int TALL = 108;
    private static final int GAP = 8;

    /** The tokens' numbers as they are (BubbleTokens.context): the unit tests have no resources of the app. */
    private final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);

    private AirThemeCards.Grid grid(final int width, final boolean rtl)
    {
        final AirThemeCards.Grid grid = new AirThemeCards.Grid(context);
        grid.setLayoutDirection(rtl ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        for (int i = 0; i < 6; i++)
        {
            final View card = new View(context);
            card.setMinimumWidth(CARD);
            card.setMinimumHeight(TALL);
            grid.addView(card, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        grid.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, width, grid.getMeasuredHeight());
        return grid;
    }

    @Test
    public void three_to_a_row_on_the_kits_phone()
    {
        // The kit's phone of 412 and the shots' of 393, each with the page's sides of 16.
        for (final int width : new int[]{380, 361})
        {
            final AirThemeCards.Grid grid = grid(width, false);
            assertEquals(2 * TALL + GAP, grid.getMeasuredHeight());
            final int step = (width - 3 * CARD) / 2 + CARD;
            for (int i = 0; i < 6; i++)
            {
                assertEquals(width + " " + i, (i % 3) * step, grid.getChildAt(i).getLeft());
                assertEquals(width + " " + i, (i / 3) * (TALL + GAP), grid.getChildAt(i).getTop());
            }
            // The last of a row ends at the row's end.
            assertEquals(width, grid.getChildAt(2).getRight() + (width - 3 * CARD) % 2);
        }
    }

    @Test
    public void two_to_a_row_on_a_narrow_phone()
    {
        final AirThemeCards.Grid grid = grid(328, false);
        assertEquals(3 * TALL + 2 * GAP, grid.getMeasuredHeight());
        assertEquals(0, grid.getChildAt(0).getLeft());
        assertEquals(328 - CARD, grid.getChildAt(1).getLeft());
        assertEquals(TALL + GAP, grid.getChildAt(2).getTop());
        assertEquals(1, AirThemeCards.Grid.columns(100, CARD, GAP, 6));
        assertEquals(6, AirThemeCards.Grid.columns(2000, CARD, GAP, 6));
        assertEquals(3, AirThemeCards.Grid.columns(3 * CARD + 2 * GAP, CARD, GAP, 6));
        assertEquals(2, AirThemeCards.Grid.columns(3 * CARD + 2 * GAP - 1, CARD, GAP, 6));
    }

    @Test
    public void right_to_left_the_first_card_stands_at_the_right()
    {
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left. A view
        // takes its direction once it is in a window: the grid stands in one, as on the screen.
        ApplicationProvider.getApplicationContext().getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        final FrameLayout window = new FrameLayout(screen);
        screen.setContentView(window);
        final AirThemeCards.Grid grid = grid(361, true);
        window.addView(grid);
        grid.measure(View.MeasureSpec.makeMeasureSpec(361, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, 361, grid.getMeasuredHeight());
        assertEquals(View.LAYOUT_DIRECTION_RTL, grid.getLayoutDirection());
        assertEquals(361, grid.getChildAt(0).getRight());
        assertEquals(0, grid.getChildAt(2).getLeft() - ((361 - 3 * CARD) % 2));
        assertEquals(361, grid.getChildAt(3).getRight());
        assertTrue(grid.getChildAt(1).getLeft() < grid.getChildAt(0).getLeft());
    }

    @Test
    public void the_cards_stand_on_the_page_under_their_heading()
    {
        final String tab = SettingsParitySource.java("SettingsTabFragment.java");
        assertTrue(tab.contains("return AirThemeCards.grid(context, preview != null ? preview : "
                                + "ProfileAppearance.theme(),"));
        assertFalse(tab.contains("AirThemeCards.row("));
        assertFalse(SettingsParitySource.java("AirThemeCards.java").contains("HorizontalScrollView"));
    }
}
