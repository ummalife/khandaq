package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.Window;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.WindowCompat;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15 level 4, design/DESIGN.md "Colours of the whole app", Android): on a device, a
 * person's screens are drawn from Android 11 and not before, nor on a side whose screens hold Apply, whose other
 * seeds are drawn all the same; their bars are drawn on every version: the header of a page and the status bar over
 * it, and on the main screen the tabs, the header of each tab, the band of no network over the header of Chats while
 * it shows and the system bars beside them, and in a conversation (Saved Messages) its header, the status bar over it
 * and the band under it. Each is read in the code and in a picture of the screen. The colours go into the test
 * profile (MainScreenDevice) as they reach a person until Your colours shows bars and screens (level 5): in a look
 * imported, since Apply of Your colours keeps the bars and screens stored; the pictures stay in the app's
 * files/app-bars.
 */
@RunWith(AndroidJUnit4.class)
public class AppBarsDeviceTest
{
    private static final String FOLDER = "app-bars";

    private Instrumentation instrumentation;
    private MainActivity main;

    @Before
    public void setUp()
    {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        main = MainScreenDevice.open();
        assertNotNull("the main screen of the test profile", main);
    }

    @After
    public void asBefore()
    {
        if (instrumentation != null)
        {
            instrumentation.runOnMainSync(() -> ProfileAppearance.apply(ProfileAppearance.restoreDefaults()));
            MainScreenDevice.settle();
        }
    }

    @Test
    public void the_screens_are_drawn_from_android_11_and_the_bars_of_a_page_on_every_version()
    {
        final MainActivity shown = look(seeds("bars", "#00675a", "screens", "#fff4e0"), seeds(),
                                        ProfileAppearance.LIGHT);
        final int[] bars = ProfileAppearance.barsInForce(false);
        assertNotNull("the bars in force", bars);
        assertEquals("the bar is its seed", hex(0xFF00675A), hex(role(bars, AirBars.BAR)));
        final Activity page = DefaultLookDeviceTest.page(shown);
        try
        {
            instrumentation.runOnMainSync(() -> {
                final int surface = themed(page, R.attr.kqSurface);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                {
                    assertEquals("the person's screens, from Android 11", hex(0xFFFFF4E0), hex(surface));
                }
                else
                {
                    assertEquals("the theme's screens before Android 11", hex(baseSurface()), hex(surface));
                }
            });
            headerAndStatusBarAre(page, bars, "page-light");
        }
        finally
        {
            close(page);
        }
    }

    @Test
    public void a_side_whose_screens_hold_apply_draws_its_other_seeds_and_not_its_screens()
    {
        final MainActivity shown = look(seeds("bubble-other", "#dfe8f5", "bars", "#808080", "screens", "#1c252f"),
                                        seeds(), ProfileAppearance.LIGHT);
        final int[] bars = ProfileAppearance.barsInForce(false);
        assertNotNull("the bars in force", bars);
        assertEquals("the bar is its seed", hex(0xFF808080), hex(role(bars, AirBars.BAR)));
        final Activity page = DefaultLookDeviceTest.page(shown);
        try
        {
            instrumentation.runOnMainSync(() -> {
                assertEquals("no screens that hold Apply", hex(baseSurface()),
                             hex(themed(page, R.attr.kqSurface)));
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                {
                    assertEquals("its other seed drawn", hex(0xFFDFE8F5),
                                 hex(themed(page, attributeOf("bubble-other"))));
                }
            });
            headerAndStatusBarAre(page, bars, "page-held");
        }
        finally
        {
            close(page);
        }
    }

    @Test
    public void the_main_screen_draws_the_bars_on_its_tabs_its_headers_and_the_system_bars_beside_them()
    {
        for (final String choice : new String[]{ProfileAppearance.LIGHT, ProfileAppearance.DARK})
        {
            final boolean night = ProfileAppearance.DARK.equals(choice);
            final String side = night ? "dark" : "light";
            final MainActivity shown = look(seeds("bars", "#00675a"), seeds("bars", "#0a3537"), choice);
            final int[] bars = ProfileAppearance.barsInForce(night);
            assertNotNull(side + ": the bars in force", bars);
            final int bar = role(bars, AirBars.BAR);
            assertEquals(side + ": the bar is its seed", hex(night ? 0xFF0A3537 : 0xFF00675A), hex(bar));
            final int header = shown.getResources().getDimensionPixelSize(R.dimen.kq_size_target_android);
            final List<AirTabBar.Item> tabs = DefaultLookDeviceTest.tabsOf(shown);
            assertTrue(side + ": the tabs", tabs.size() >= 2);
            for (final AirTabBar.Item tab : tabs)
            {
                final String where = side + " " + tab.tab.key + ": ";
                instrumentation.runOnMainSync(tab::performClick);
                MainScreenDevice.settle();
                final AtomicReference<Rect> tabBar = new AtomicReference<>();
                final AtomicReference<Rect> bandShown = new AtomicReference<>();
                instrumentation.runOnMainSync(() -> {
                    final AirTabBar tabsShown = MainScreenDevice.firstOf(shown.getWindow().getDecorView(),
                                                                         AirTabBar.class);
                    assertNotNull(where + "the tabs", tabsShown);
                    assertEquals(where + "the tabs' ground", hex(bar), hex(colourOf(tabsShown.getBackground())));
                    assertEquals(where + "the plate of the chosen tab", hex(role(bars, AirBars.SELECTED)),
                                 hex(colourOf(tab.pill.getBackground())));
                    final Window window = shown.getWindow();
                    assertEquals(where + "the status bar", hex(bar), hex(window.getStatusBarColor()));
                    assertEquals(where + "the navigation bar under the tabs", hex(bar),
                                 hex(window.getNavigationBarColor()));
                    tabBar.set(MainScreenDevice.onScreen(tabsShown));
                    // The band of no network stands between the status bar and the header of Chats while the phone
                    // has no network, as on these runs: a bar too, and the header starts under it.
                    final View band = shown.findViewById(R.id.air_no_network_band);
                    if (band != null && band.isShown() && band.getHeight() > 0)
                    {
                        assertEquals(where + "the band of no network", hex(bar), hex(colourOf(band.getBackground())));
                        bandShown.set(MainScreenDevice.onScreen(band));
                    }
                });
                final Bitmap picture = MainScreenDevice.shot(shown, FOLDER, side + "-" + tab.tab.key);
                assertNotNull(where + "a picture", picture);
                final Insets system = MainScreenDevice.systemBars(shown);
                final int width = picture.getWidth();
                final int height = picture.getHeight();
                assertEquals(where + "the status bar in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, new Rect(0, 0, width, system.top))));
                final Rect bandRect = bandShown.get();
                if (bandRect != null)
                {
                    assertEquals(where + "the band of no network in the picture", hex(bar),
                                 hex(MainScreenDevice.mostOf(picture, bandRect)));
                }
                final int top = bandRect != null ? bandRect.bottom : system.top;
                assertEquals(where + "the header under it in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, new Rect(0, top, width, top + header))));
                assertEquals(where + "the tabs in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, tabBar.get())));
                assertEquals(where + "the navigation bar in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, new Rect(0, height - system.bottom, width,
                                                                           height))));
            }
            instrumentation.runOnMainSync(tabs.get(0)::performClick);
            MainScreenDevice.settle();
        }
    }

    @Test
    public void a_conversation_draws_its_header_the_status_bar_and_the_band_under_it_on_the_bars()
    {
        for (final String choice : new String[]{ProfileAppearance.LIGHT, ProfileAppearance.DARK})
        {
            final boolean night = ProfileAppearance.DARK.equals(choice);
            final String side = night ? "dark: " : "light: ";
            final MainActivity shown = look(seeds("bars", "#00675a"), seeds("bars", "#0a3537"), choice);
            final int[] bars = ProfileAppearance.barsInForce(night);
            assertNotNull(side + "the bars in force", bars);
            final int bar = role(bars, AirBars.BAR);
            final MessageListActivity chat = savedMessages(shown);
            try
            {
                final AtomicReference<Rect> header = new AtomicReference<>();
                final AtomicReference<Rect> bandShown = new AtomicReference<>();
                instrumentation.runOnMainSync(() -> {
                    final Toolbar toolbar = chat.findViewById(R.id.toolbar);
                    assertNotNull(side + "the header", toolbar);
                    assertEquals(side + "the header is the bar", hex(bar), hex(colourOf(toolbar.getBackground())));
                    final TextView name = chat.findViewById(R.id.ml_maintext);
                    assertNotNull(side + "the name", name);
                    assertEquals(side + "the name in the bar's ink", hex(role(bars, AirBars.INK)),
                                 hex(name.getCurrentTextColor()));
                    assertEquals(side + "the status bar is the bar", hex(bar),
                                 hex(chat.getWindow().getStatusBarColor()));
                    header.set(MainScreenDevice.onScreen(toolbar));
                    // Without a network, as on these runs, the band stands under the header, a bar too.
                    final View band = chat.findViewById(R.id.air_no_network_band);
                    if (band != null && band.isShown() && band.getHeight() > 0)
                    {
                        assertEquals(side + "the band of no network", hex(bar), hex(colourOf(band.getBackground())));
                        bandShown.set(MainScreenDevice.onScreen(band));
                    }
                });
                final Bitmap picture = MainScreenDevice.shot(chat, FOLDER, (night ? "dark" : "light") + "-saved");
                assertNotNull(side + "a picture", picture);
                final Insets system = MainScreenDevice.systemBars(chat);
                assertEquals(side + "the status bar in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, new Rect(0, 0, picture.getWidth(), system.top))));
                assertEquals(side + "the header in the picture", hex(bar),
                             hex(MainScreenDevice.mostOf(picture, header.get())));
                final Rect band = bandShown.get();
                if (band != null)
                {
                    assertTrue(side + "the band under the header", band.top >= header.get().bottom);
                    assertEquals(side + "the band of no network in the picture", hex(bar),
                                 hex(MainScreenDevice.mostOf(picture, band)));
                }
            }
            finally
            {
                close(chat);
            }
        }
    }

    /**
     * Saved Messages, the conversation every profile has, opened over the main screen as its row opens it
     * (FavoritesChatHelper.openChat), once it stands in front.
     */
    @NonNull
    private static MessageListActivity savedMessages(@NonNull final MainActivity main)
    {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> FavoritesChatHelper.openChat(main));
        final AtomicReference<MessageListActivity> shown = new AtomicReference<>();
        for (int i = 0; i < 40 && shown.get() == null; i++)
        {
            MainScreenDevice.settle();
            final Activity now = MainScreenDevice.resumed();
            if (now instanceof MessageListActivity)
            {
                shown.set((MessageListActivity) now);
            }
        }
        assertNotNull("Saved Messages in front", shown.get());
        return shown.get();
    }

    /**
     * A person's colours over Air written into the profile as Apply of a look imported writes them (the profile's look
     * with them as its own colours), and the main screen made again in a mode. Apply of Your colours would keep the
     * bars and screens stored (AppearanceDocument.setCustom). The import's own way to make a screen again is taken
     * here, so that only the main screen made below shows the look.
     */
    @NonNull
    private MainActivity look(@NonNull final Map<String, String> light, @NonNull final Map<String, String> dark,
                              @NonNull final String choice)
    {
        instrumentation.runOnMainSync(() -> {
            final Map<String, Object> look = ProfileAppearance.exportLook(false);
            final Map<String, Object> custom = new LinkedHashMap<>();
            custom.put(KqExchange.KEY_BASE, "air");
            custom.put(KqExchange.KEY_LIGHT, new LinkedHashMap<String, Object>(light));
            custom.put(KqExchange.KEY_DARK, new LinkedHashMap<String, Object>(dark));
            look.put(KqExchange.KEY_THEME, AppearanceDocument.THEME_CUSTOM);
            look.put(KqExchange.KEY_CUSTOM, custom);
            assertNotNull("Apply", ProfileAppearance.applyLook(look, null, null, null));
            ProfileAppearance.takeRemake();
        });
        return DefaultLookDeviceTest.madeIn(choice);
    }

    /** The header of a page and the status bar over it in the bar, in the code and in a picture. */
    private void headerAndStatusBarAre(@NonNull final Activity page, @NonNull final int[] bars,
                                       @NonNull final String name)
    {
        final int bar = role(bars, AirBars.BAR);
        final AtomicReference<Rect> header = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            final Toolbar toolbar = page.findViewById(R.id.air_screen_toolbar);
            assertNotNull("the header", toolbar);
            assertEquals("the header is the bar", hex(bar), hex(colourOf(toolbar.getBackground())));
            final TextView title = titleOf(toolbar);
            assertNotNull("the title", title);
            assertEquals("the title in the bar's ink", hex(role(bars, AirBars.INK)), hex(title.getCurrentTextColor()));
            final Window window = page.getWindow();
            assertEquals("the status bar is the bar", hex(bar), hex(window.getStatusBarColor()));
            assertEquals("its icons by the bar's side", AirBars.light(bar),
                         WindowCompat.getInsetsController(window, window.getDecorView())
                                     .isAppearanceLightStatusBars());
            header.set(MainScreenDevice.onScreen(toolbar));
        });
        final Bitmap picture = MainScreenDevice.shot(page, FOLDER, name);
        assertNotNull("a picture", picture);
        final Insets system = MainScreenDevice.systemBars(page);
        assertEquals("the header in the picture", hex(bar), hex(MainScreenDevice.mostOf(picture, header.get())));
        assertEquals("the status bar in the picture", hex(bar),
                     hex(MainScreenDevice.mostOf(picture, new Rect(0, 0, picture.getWidth(), system.top))));
    }

    private void close(@NonNull final Activity page)
    {
        instrumentation.runOnMainSync(page::finish);
        MainScreenDevice.settle();
    }

    @NonNull
    private static Map<String, String> seeds(@NonNull final String... pairs)
    {
        final Map<String, String> seeds = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2)
        {
            seeds.put(pairs[i], pairs[i + 1]);
        }
        return seeds;
    }

    private static int role(@NonNull final int[] bars, @NonNull final String role)
    {
        return bars[KqDerive.barIndex(role)];
    }

    private static int attributeOf(@NonNull final String role)
    {
        for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
        {
            if (KqPaletteTokens.ROLES[index].equals(role))
            {
                return KqPaletteTokens.ATTRS[index];
            }
        }
        throw new AssertionError(role);
    }

    /** The colour a theme gives an attribute. */
    private static int themed(@NonNull final Context in, final int attribute)
    {
        final TypedValue value = new TypedValue();
        assertTrue(in.getTheme().resolveAttribute(attribute, value, true));
        return value.data;
    }

    /** The screens of the theme the person's colours are laid over: Air by day. */
    private static int baseSurface()
    {
        final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
        return themed(new ContextThemeWrapper(app, KqPalette.overlay("air", AppearanceDocument.VARIANT_LIGHT)),
                      R.attr.kqSurface);
    }

    private static int colourOf(final Drawable ground)
    {
        if (ground instanceof ColorDrawable)
        {
            return ((ColorDrawable) ground).getColor();
        }
        if (ground instanceof GradientDrawable && ((GradientDrawable) ground).getColor() != null)
        {
            return ((GradientDrawable) ground).getColor().getDefaultColor();
        }
        throw new AssertionError("no colour of its own: " + ground);
    }

    private static TextView titleOf(@NonNull final Toolbar toolbar)
    {
        for (int i = 0; i < toolbar.getChildCount(); i++)
        {
            final View child = toolbar.getChildAt(i);
            if (child instanceof TextView && toolbar.getTitle() != null
                && toolbar.getTitle().toString().contentEquals(((TextView) child).getText()))
            {
                return (TextView) child;
            }
        }
        return null;
    }

    private static String hex(final int colour)
    {
        return String.format("#%08X", colour);
    }
}
