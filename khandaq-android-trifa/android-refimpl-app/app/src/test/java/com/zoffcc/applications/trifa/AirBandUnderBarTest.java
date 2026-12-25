package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toolbar;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.robolectric.Shadows.shadowOf;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C12; DIFFS.md W1, main's decision 17.12.2026): the in-app band stands under the screen's top
 * bar, as the kit's banner under the conversation's bar, and the bar stays in sight. On the device it covered the top
 * bar of Chats ("Khandaq", your photo, Compose). Where no bar shows (a search folded it, a screen without one) it
 * stands under the safe area as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h780dp-xxhdpi")
public class AirBandUnderBarTest
{
    private static final int SAFE_TOP = 63;
    private static final int BAR = 176;

    @Rule
    public final Screens screens = new Screens();

    private Activity screen;
    private FrameLayout window;
    private LinearLayout column;

    @Before
    public void setUp()
    {
        screen = screens.build(Activity.class).setup().get();
        window = new FrameLayout(screen);
        column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(0, SAFE_TOP, 0, 0);
        window.addView(column, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.MATCH_PARENT));
        screen.setContentView(window);
    }

    private View add(final View view, final int height)
    {
        column.addView(view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        return view;
    }

    private int bandTop()
    {
        window.requestLayout();
        shadowOf(Looper.getMainLooper()).idle();
        // The screen's root may stand lower in the test's window: the places are counted from it.
        final int[] at = new int[2];
        window.getLocationInWindow(at);
        return AirBand.underTopBar(screen.getWindow().getDecorView(), at[1] + SAFE_TOP) - at[1];
    }

    @Test
    public void under_a_screens_toolbar()
    {
        add(new Toolbar(screen), BAR);
        add(new View(screen), 1200);
        assertEquals(SAFE_TOP + BAR, bandTop());
    }

    @Test
    public void under_the_top_bar_of_chats_and_of_the_tabs()
    {
        for (final int id : new int[]{R.id.air_top_row, R.id.air_contacts_bar, R.id.air_calls_bar})
        {
            column.removeAllViews();
            final LinearLayout bar = new LinearLayout(screen);
            bar.setId(id);
            add(bar, BAR);
            add(new View(screen), 1200);
            assertEquals(SAFE_TOP + BAR, bandTop());
        }
    }

    @Test
    public void under_the_lowest_bar_when_a_band_of_the_network_stands_over_it()
    {
        add(new View(screen), 120);
        add(new Toolbar(screen), BAR);
        assertEquals(SAFE_TOP + 120 + BAR, bandTop());
    }

    @Test
    public void under_the_safe_area_where_no_bar_shows()
    {
        assertEquals(SAFE_TOP, bandTop());
        // A bar gone (a search folded it), and a hidden tab's.
        add(new Toolbar(screen), BAR).setVisibility(View.GONE);
        final FrameLayout hiddenTab = new FrameLayout(screen);
        hiddenTab.setVisibility(View.GONE);
        hiddenTab.addView(new Toolbar(screen), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, BAR));
        add(hiddenTab, BAR);
        assertEquals(SAFE_TOP, bandTop());
    }

    @Test
    public void a_bar_low_on_the_screen_is_no_top_bar()
    {
        add(new View(screen), 1500);
        add(new Toolbar(screen), BAR);
        assertEquals(SAFE_TOP, bandTop());
    }

    @Test
    public void the_band_takes_that_place_with_its_gap()
    {
        final String band = bare(read("src/main/java/com/zoffcc/applications/trifa/AirBand.java"));
        assertTrue(band.contains("params.topMargin=underTopBar(decor,safe.top)"
                                 + "+res.getDimensionPixelSize(R.dimen.air_band_top_gap);decor.addView(view,params);"));
    }
}
