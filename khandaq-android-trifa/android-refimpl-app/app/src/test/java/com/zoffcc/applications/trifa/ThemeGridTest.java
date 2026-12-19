package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.text.Bidi;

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

    /**
     * KHANDAQ (W9, 18.12.2026, medium): at the large text sizes the grid is the kit's of a page narrower than 16 em,
     * two to a row, and a card's name takes its column's room: whole, where three to a row cut it short.
     */
    @Test
    public void at_the_large_text_sizes_two_to_a_row_with_the_names_whole()
    {
        assertEquals(3, AirThemeCards.Grid.columns(361, CARD, GAP, 6, 16f));
        assertEquals(2, AirThemeCards.Grid.columns(361, CARD, GAP, 6, 32f));
        assertEquals(2, AirThemeCards.Grid.columns(328, CARD, GAP, 6, 16f));
        assertEquals(1, AirThemeCards.Grid.columns(100, CARD, GAP, 6, 32f));
        final Context large = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 2f);
        final AirThemeCards.Grid grid = new AirThemeCards.Grid(large);
        final TextView[] names = new TextView[6];
        for (int i = 0; i < 6; i++)
        {
            // As AirThemeCards.card: the picture's width the least, the name as wide as its words, on one line.
            final LinearLayout card = new LinearLayout(large);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setMinimumWidth(CARD);
            card.addView(new View(large), new LinearLayout.LayoutParams(CARD, TALL));
            names[i] = new TextView(large);
            names[i].setTextSize(TypedValue.COMPLEX_UNIT_PX, 30);
            names[i].setSingleLine(true);
            names[i].setEllipsize(TextUtils.TruncateAt.END);
            names[i].setText(i % 2 == 0 ? "Изумруд" : "Контраст");
            card.addView(names[i], new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                                 ViewGroup.LayoutParams.WRAP_CONTENT));
            grid.addView(card, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        grid.measure(View.MeasureSpec.makeMeasureSpec(361, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        grid.layout(0, 0, 361, grid.getMeasuredHeight());
        // Two to a row, three rows; the second of a row ends at its end.
        assertEquals(0, grid.getChildAt(0).getLeft());
        assertEquals(361, grid.getChildAt(1).getRight());
        assertEquals(grid.getChildAt(0).getBottom() + GAP, grid.getChildAt(2).getTop());
        assertTrue(grid.getChildAt(4).getTop() > grid.getChildAt(2).getTop());
        // The cards one width, at most a column's share, each name whole on its line.
        final int share = (361 - GAP) / 2;
        for (int i = 0; i < 6; i++)
        {
            assertEquals(grid.getChildAt(0).getWidth(), grid.getChildAt(i).getWidth());
            assertTrue(grid.getChildAt(i).getWidth() <= share);
            assertEquals(names[i].getText().toString(), 0, names[i].getLayout().getEllipsisCount(0));
        }
        // The card itself: its least width the picture's, its name as wide as its words.
        final String cards = SettingsParitySource.java("AirThemeCards.java");
        assertTrue(cards.contains("card.setMinimumWidth(width + 2 * ring);"));
        assertTrue(cards.contains("card.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, "
                                  + "ViewGroup.LayoutParams.WRAP_CONTENT));"));
    }

    /**
     * KHANDAQ (W9): the mode of the theme, and any segment, keeps the kit's segment at the large text sizes: its options
     * one under another in the same well where they do not fit side by side; radio rows only where one label alone
     * is wider than the well.
     */
    @Test
    public void a_segment_stacks_its_options_in_its_well_before_it_becomes_radio_rows()
    {
        // Three labels with their sides: 180, 110 and 100 side by side, the well's sides 4.
        assertEquals(AirScreenKit.SEGMENT_SIDE_BY_SIDE, AirScreenKit.segmentForm(390, 180, 4, 394, false));
        assertEquals(AirScreenKit.SEGMENT_STACKED, AirScreenKit.segmentForm(390, 180, 4, 393, false));
        assertEquals(AirScreenKit.SEGMENT_STACKED, AirScreenKit.segmentForm(390, 180, 4, 184, false));
        assertEquals(AirScreenKit.SEGMENT_RADIOS, AirScreenKit.segmentForm(390, 180, 4, 183, false));
        assertEquals(AirScreenKit.SEGMENT_SIDE_BY_SIDE, AirScreenKit.segmentForm(390, 180, 4, 0, true));
        // The segment measures by that rule: stacked, its options fill the well one under another.
        final String kit = SettingsParitySource.java("AirScreenKit.java");
        assertTrue(kit.contains("final int form = segmentForm(natural, widest, pads, available, "
                                + "MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED);"));
        assertTrue(kit.contains("applyStacked(form == SEGMENT_STACKED, labelWidths);"));
        assertTrue(kit.contains("params.width = stack ? ViewGroup.LayoutParams.MATCH_PARENT : labelWidths[i];"));
        assertTrue(kit.contains("well.setOrientation(stack ? VERTICAL : HORIZONTAL);"));
        // The mode of the theme is such a segment.
        assertTrue(SettingsParitySource.java("SettingsTabFragment.java").contains(
                "return AirScreenKit.segment(context, getString(R.string.air_settings_mode), labels, labels, selected,"));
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

    /**
     * KHANDAQ (19.12.2026, the RTL audit; iOS AppearanceThemeTests): right to left the sample of a card runs as the
     * interface does, a right-to-left mark before it, so the seen mark of our bubble ends its line as left to right
     * (AirEntryMetaLayout.fitsOnLastLine). A Latin "Aa" alone ran against the interface: the mark took a line of its
     * own under the words and the card cut it.
     */
    @Test
    public void the_sample_of_a_card_runs_as_the_interface_does()
    {
        assertEquals("Aa", AirThemeCards.sample(false));
        assertEquals("\u200FAa", AirThemeCards.sample(true));
        assertTrue(new Bidi(AirThemeCards.sample(false), Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight());
        assertFalse(new Bidi(AirThemeCards.sample(true), Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight());
        // The card gives its entries the sample of the interface's direction.
        final String cards = SettingsParitySource.java("AirThemeCards.java");
        assertTrue(cards.contains("final String words = sample(rightToLeft);"));
        assertTrue(cards.contains("AirTextPreview.message(ours ? 1 : 0, line, words);"));
        assertTrue(cards.contains("AirTextPreview.parsed(line, words);"));
    }
}
