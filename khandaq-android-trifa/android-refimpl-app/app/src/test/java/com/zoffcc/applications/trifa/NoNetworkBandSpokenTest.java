package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Resources;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAccessibilityManager;
import org.robolectric.util.ReflectionHelpers;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (accessibility A, docs/SPOKEN.md section 4, WCAG 2.2 4.1.3): the band of no network (AirNoNetworkBand) says
 * its title, "No network", once it came and stands open, by the title, a live region described as it for a moment
 * (SpokenOnce): once, in sight, not before the notice shows it (NoNetworkNotice.SHOW_AFTER_MS) and the band opened,
 * with animations on and off; not what follows the title on its line, and not its next words, "Connecting", as the
 * network comes back. A band that comes while the notice is up, on a screen put over the first, shows it at once and
 * says nothing: its title is no live region and has no description.
 * <p>
 * Read as AirBandSpokenTest reads the band of a message (AirBandSpokenTest.Steps), on its screen, frames on the clock
 * and the duration scale set by each test, as there. The band is built in code as its layout
 * air_no_network_band builds it (a unit test has no layouts), over a row "Chats"; the notice of the app is quiet before
 * and after (its fields, as SpokenPlacesDeviceTest keeps them), and our node is offline.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class NoNetworkBandSpokenTest
{
    @Rule
    public final Screens screens = new Screens();

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private AirBandSpokenTest.BandScreen screen;
    private ShadowAccessibilityManager accessibility;
    private AirBandSpokenTest.Steps steps;
    private AirNoNetworkBand band;
    /** The band whose state is read: the screen's, or the one that comes over it. */
    private AirNoNetworkBand current;

    @Before
    public void setUp()
    {
        // Animations on: this test's own setting, not the one a test before it left.
        AirBandSpokenTest.motion(true);
        quietNotice();
        TrifaToxService.is_tox_started = false;
        screen = screens.build(AirBandSpokenTest.BandScreen.class).setup().get();
        band = band(screen);
        current = band;
        final LinearLayout column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(band, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView chats = new TextView(screen);
        chats.setText("Chats");
        column.addView(chats);
        screen.setContentView(column);
        AirBandSpokenTest.inSight(column);
        assertTrue("the screen's row in sight", chats.createAccessibilityNodeInfo().isVisibleToUser());
        assertEquals("the test's band the only one up", 1, bandsUp());
        assertEquals("gone until the network goes", View.GONE, band.getVisibility());
        accessibility = shadowOf((AccessibilityManager) screen.getSystemService(Context.ACCESSIBILITY_SERVICE));
        accessibility.setEnabled(true);
        accessibility.setTouchExplorationEnabled(true);
        final SpokenHeard reader = new SpokenHeard(accessibility);
        reader.heard();
        steps = new AirBandSpokenTest.Steps(reader, screen.getWindow().getDecorView(), this::state,
                                            NoNetworkBandSpokenTest::name);
        AirBandSpokenTest.framesOnTheClock();
    }

    @After
    public void tearDown()
    {
        quietNotice();
        AirBandSpokenTest.motion(true);
        TrifaToxService.is_tox_started = startedBefore;
        if (accessibility != null)
        {
            accessibility.setTouchExplorationEnabled(false);
            accessibility.setEnabled(false);
        }
    }

    @Test
    public void says_its_title_once_it_stands_open_and_not_connecting_after_it()
    {
        saysItsTitleOnceOpen(NoNetworkNotice.SHOW_AFTER_MS + AirUi.duration(screen, R.integer.kq_dur_layout));
    }

    @Test
    public void says_its_title_once_it_stands_open_with_animations_off()
    {
        AirBandSpokenTest.motion(false);
        saysItsTitleOnceOpen(NoNetworkNotice.SHOW_AFTER_MS);
    }

    @Test
    public void a_band_that_comes_while_the_notice_is_up_shows_it_at_once_and_says_nothing()
    {
        final long open = NoNetworkNotice.SHOW_AFTER_MS + AirUi.duration(screen, R.integer.kq_dur_layout);
        steps.during(() -> AirNoNetworkBand.networkChanged(false), open + SpokenOnce.SAYING_MS + 500L);
        assertEquals("the screen's band stands open", "open", state());
        // A screen put over the first, with a band of its own.
        final AirNoNetworkBand over = band(screen);
        current = over;
        final LinearLayout column = new LinearLayout(screen);
        column.setOrientation(LinearLayout.VERTICAL);
        column.addView(over, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        final List<AirBandSpokenTest.Said> came = steps.during(
                () -> screen.addContentView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                               ViewGroup.LayoutParams.MATCH_PARENT)),
                1000L);
        assertEquals("both bands up", 2, bandsUp());
        assertEquals("the band that came shows it at once", "open", state());
        assertTrue("its title", title(over).getText().toString()
                                           .startsWith(screen.getString(R.string.air_network_title_offline)));
        assertEquals("and says nothing", Collections.emptyList(), AirBandSpokenTest.Steps.texts(came));
        // Nor does anything wait to be said: a band is attached before its title, so words told to the title as
        // the band is attached would send no change and stay on the title, a live region described as them.
        assertEquals("its title no live region", View.ACCESSIBILITY_LIVE_REGION_NONE,
                     title(over).getAccessibilityLiveRegion());
        assertNull("and with no description", title(over).getContentDescription());
    }

    /**
     * The network goes: the title alone is said once, as the band stands open, not before {@code open} ms; its line
     * shows what the messages do after it. The network comes back: "Connecting" shows and is not said.
     */
    private void saysItsTitleOnceOpen(final long open)
    {
        final String offline = screen.getString(R.string.air_network_title_offline);
        final List<AirBandSpokenTest.Said> came = steps.during(() -> AirNoNetworkBand.networkChanged(false),
                                                               open + 1000L);
        assertEquals("said once, by its title alone, once it stands open, in sight",
                     Collections.singletonList("live: " + offline + " (open, seen, by the title)"),
                     AirBandSpokenTest.Steps.texts(came));
        assertTrue("not before the notice shows it and the band opened, " + open + " ms: " + came.get(0).at,
                   came.get(0).at >= open);
        assertEquals("its line shows what the messages do after it",
                     offline + " " + screen.getString(R.string.air_no_network_note),
                     title(band).getText().toString());
        final List<AirBandSpokenTest.Said> next = steps.during(() -> AirNoNetworkBand.networkChanged(true), 1000L);
        assertEquals("its next words show", screen.getString(R.string.air_network_title_connecting),
                     title(band).getText().toString());
        assertEquals("and are not said", Collections.emptyList(), AirBandSpokenTest.Steps.texts(next));
    }

    /** The band's state as it is read: gone, opening (a motion of its own under way) or open. */
    private String state()
    {
        if (current.getVisibility() != View.VISIBLE)
        {
            return "gone";
        }
        return (current.motion == null) ? "open" : "opening";
    }

    /** A live region by its place in a band: the title, the row, the band, else its kind. */
    private static String name(final View view)
    {
        if (view.getId() == R.id.air_no_network_title)
        {
            return "the title";
        }
        if (view.getId() == R.id.air_no_network_content)
        {
            return "the row";
        }
        if (view.getId() == R.id.air_no_network_band)
        {
            return "the band";
        }
        return view.getClass().getSimpleName();
    }

    private static TextView title(final AirNoNetworkBand band)
    {
        return band.findViewById(R.id.air_no_network_title);
    }

    /**
     * A band as its layout air_no_network_band builds it, gone, its inflation finished (onFinishInflate): the row with
     * the icon, out of a screen reader's reading, and the column of the title and the note, gone.
     */
    private static AirNoNetworkBand band(final Context context)
    {
        final Resources res = context.getResources();
        final AirNoNetworkBand band = new AirNoNetworkBand(context);
        band.setId(R.id.air_no_network_band);
        band.setVisibility(View.GONE);
        final LinearLayout content = new LinearLayout(context);
        content.setId(R.id.air_no_network_content);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.setOrientation(LinearLayout.HORIZONTAL);
        final int side = res.getDimensionPixelSize(R.dimen.kq_space_16);
        final int over = res.getDimensionPixelSize(R.dimen.kq_space_10);
        content.setPaddingRelative(side, over, side, over);
        final ImageView icon = new ImageView(context);
        icon.setId(R.id.air_no_network_icon);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        icon.setImageResource(R.drawable.kq_ic_wifi_off);
        final int iconSize = res.getDimensionPixelSize(R.dimen.kq_size_icon);
        content.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));
        final LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wordsParams.setMarginStart(res.getDimensionPixelSize(R.dimen.kq_space_10));
        content.addView(words, wordsParams);
        words.addView(line(context, R.id.air_no_network_title, R.string.air_network_title_offline),
                      new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                    ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView note = line(context, R.id.air_no_network_note, R.string.air_no_network_note);
        note.setVisibility(View.GONE);
        words.addView(note, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                          ViewGroup.LayoutParams.WRAP_CONTENT));
        band.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                         ViewGroup.LayoutParams.WRAP_CONTENT));
        band.onFinishInflate();
        return band;
    }

    /** A line of the band, at 13 as TextAppearance.KQ.Caption has it. */
    private static TextView line(final Context context, final int id, final int text)
    {
        final TextView line = new TextView(context);
        line.setId(id);
        line.setText(text);
        line.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        return line;
    }

    /** How many bands of no network stand in a window now. */
    private static int bandsUp()
    {
        final List<?> bands = ReflectionHelpers.getStaticField(AirNoNetworkBand.class, "BANDS");
        return bands.size();
    }

    /**
     * The notice of the app quiet: a network, no outage, nothing waiting and no phase, as SpokenPlacesDeviceTest has
     * it before and after each test.
     */
    private static void quietNotice()
    {
        final Handler main = ReflectionHelpers.getStaticField(AirNoNetworkBand.class, "MAIN");
        final Runnable step = ReflectionHelpers.getStaticField(AirNoNetworkBand.class, "STEP");
        main.removeCallbacks(step);
        final Object notice = ReflectionHelpers.getStaticField(AirNoNetworkBand.class, "NOTICE");
        ReflectionHelpers.setField(notice, "network", true);
        ReflectionHelpers.setField(notice, "node", false);
        ReflectionHelpers.setField(notice, "lostAt", -1L);
        ReflectionHelpers.setField(notice, "backAt", -1L);
        ReflectionHelpers.setField(notice, "backOnlineAt", -1L);
        ReflectionHelpers.setField(notice, "phase", NoNetworkNotice.Phase.HIDDEN);
        ReflectionHelpers.setStaticField(AirNoNetworkBand.class, "phase", NoNetworkNotice.Phase.HIDDEN);
    }
}
