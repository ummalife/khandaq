package com.zoffcc.applications.trifa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.Toolbar;
import androidx.core.widget.ImageViewCompat;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * KHANDAQ (task 56, PARITY APP-15, Android level 4, design/DESIGN.md "Colours of the whole app"): a person's bars on
 * the main menu, the headers and the system bars beside them. On the JVM in behaviour: the bars a context draws
 * (KqPalette.barsOf), each role of a bar and its colour before (AirBars), the parts of a bar, its plate and its ring,
 * the tabs with and without bars, the ground of Chats under its top row (AirBars.TopBand), the dot on your photo and,
 * from level 5, your tile without a photo; in their wiring (the source): the screens that hold the bars and draw
 * them, which the unit tests cannot make (they have no resources of the app), and the windows on the phones show.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirBarsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    static final int[] PRESSED = {android.R.attr.state_enabled, android.R.attr.state_pressed};
    static final int[] FOCUSED = {android.R.attr.state_enabled, android.R.attr.state_focused};
    static final int[] REST = {android.R.attr.state_enabled};

    /** The bars of emerald by night with a bars seed (theme_vectors.json, app.custom): each role its own colour. */
    private static final Map<String, Integer> ROLES = new LinkedHashMap<>();

    static
    {
        ROLES.put(AirBars.BAR, 0xFF0A3537);
        ROLES.put(AirBars.SELECTED, 0xFF4D8184);
        ROLES.put(AirBars.ON_SELECTED, 0xFF000D08);
        ROLES.put(AirBars.LINE, 0xFF2D5557);
        ROLES.put(AirBars.INK, 0xFFF2F7F5);
        ROLES.put(AirBars.INK_2, 0xFFC2CBC7);
        ROLES.put(AirBars.ACCENT, 0xFF33BD9B);
        ROLES.put(AirBars.LIVE, 0xFF71E499);
        ROLES.put(AirBars.DANGER, 0xFFFFADAA);
        ROLES.put(AirBars.FOCUS, 0xFF86A8FF);
    }

    /** A context that holds a person's bars and no colours of the palette, as a KqActivity with bars alone. */
    static final class Holding extends ContextWrapper implements KqPalette.Holder
    {
        @Nullable
        private final int[] bars;

        Holding(final Context base, @Nullable final int[] bars)
        {
            super(base);
            this.bars = bars;
        }

        @Nullable
        @Override
        public int[] customPalette()
        {
            return null;
        }

        @Nullable
        @Override
        public int[] customBars()
        {
            return bars;
        }
    }

    /** The bars by KqDeriveTokens.BAR_ROLES. */
    static int[] bars()
    {
        final int[] bars = new int[KqDeriveTokens.BAR_ROLES.length];
        for (int i = 0; i < bars.length; i++)
        {
            bars[i] = ROLES.get(KqDeriveTokens.BAR_ROLES[i]);
        }
        return bars;
    }

    static int role(final String role)
    {
        return ROLES.get(role);
    }

    /** The tokens' resources at their numbers (BubbleTokens), no bars. */
    static Context tokens()
    {
        return BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
    }

    static Context withBars()
    {
        return new Holding(tokens(), bars());
    }

    // ---- the bars of a context ----

    @Test
    public void the_bars_are_the_screens_through_any_wrapper_and_none_where_it_has_none()
    {
        final int[] bars = bars();
        final Holding screen = new Holding(tokens(), bars);
        assertSame(bars, KqPalette.barsOf(screen));
        // A toolbar stands on a theme of its own (app:theme) over the screen: a view inside it reads the screen's bars,
        // where the palette's roles stop (KqPalette.customOf).
        final Context toolbar = new androidx.appcompat.view.ContextThemeWrapper(screen, 0);
        assertSame(bars, KqPalette.barsOf(toolbar));
        assertNull(KqPalette.customOf(toolbar));
        assertSame(bars, KqPalette.barsOf(new android.view.ContextThemeWrapper(new ContextWrapper(screen), 0)));
        assertNull(KqPalette.barsOf(null));
        assertNull(KqPalette.barsOf(tokens()));
        assertNull(KqPalette.barsOf(ApplicationProvider.getApplicationContext()));
        assertNull("a screen without a person's bars", KqPalette.barsOf(new Holding(tokens(), null)));
        // A context drawn on a side of its own (a dialog over a media screen, the tile of a call) draws no bar, though
        // it stands on a screen that has them.
        assertNull(KqPalette.barsOf(new KqPalette.Themed(screen, 0, true, null)));
    }

    @Test
    public void a_role_of_a_bar_is_the_persons_and_without_bars_the_colour_drawn_before()
    {
        assertEquals("every role of a bar, each once", new HashSet<>(Arrays.asList(KqDeriveTokens.BAR_ROLES)),
                     ROLES.keySet());
        assertEquals(KqDeriveTokens.BAR_ROLES.length, ROLES.size());
        final Context screen = withBars();
        for (final String role : KqDeriveTokens.BAR_ROLES)
        {
            assertEquals(role, Arrays.asList(KqDeriveTokens.BAR_ROLES).indexOf(role), KqDerive.barIndex(role));
            assertEquals(role, role(role), AirBars.colour(screen, role, R.color.kq_ink));
        }
        // Without bars, the colour the element drew before, read through the palette in force.
        assertEquals(BubbleTokens.color("kq_ink_2", false), AirBars.colour(tokens(), AirBars.INK_2, R.color.kq_ink_2));
        assertEquals(BubbleTokens.color("kq_field_fill", false),
                     AirBars.colour(tokens(), AirBars.BAR, R.color.kq_field_fill));
        try
        {
            KqDerive.barIndex("ink");
            fail("a role of the palette is no role of a bar");
        }
        catch (final IllegalArgumentException expected)
        {
            assertTrue(expected.getMessage(), expected.getMessage().endsWith(" ink"));
        }
    }

    @Test
    public void a_bar_is_light_at_the_lightness_the_derivation_takes_a_light_bar_from()
    {
        assertTrue(AirBars.light(Color.WHITE));
        assertFalse(AirBars.light(Color.BLACK));
        // OKLCH lightness 0.5 falls between these two greys (0.4997 and 0.5032): KqDerive.layBars reads a bar so.
        assertFalse(AirBars.light(0xFF636363));
        assertTrue(AirBars.light(0xFF646464));
        assertFalse("emerald by night", AirBars.light(role(AirBars.BAR)));
        assertTrue("contrast by day", AirBars.light(0xFFE8E0FF));
    }

    // ---- the parts of a bar ----

    @Test
    public void the_parts_of_a_bar_take_their_roles_and_without_bars_keep_what_they_had()
    {
        final Context screen = withBars();
        final View ground = new View(screen);
        AirBars.ground(ground, screen, AirBars.BAR);
        assertEquals(role(AirBars.BAR), ((ColorDrawable) ground.getBackground()).getColor());
        final View line = new View(screen);
        AirBars.ground(line, screen, AirBars.LINE);
        assertEquals(role(AirBars.LINE), ((ColorDrawable) line.getBackground()).getColor());
        final TextView title = new TextView(screen);
        AirBars.text(title, screen, AirBars.INK);
        assertEquals(role(AirBars.INK), title.getCurrentTextColor());
        final ImageView mark = new ImageView(screen);
        AirBars.glyph(mark, screen, AirBars.ACCENT);
        assertEquals(role(AirBars.ACCENT), ImageViewCompat.getImageTintList(mark).getDefaultColor());

        // Without bars each stays as its layout or its code drew it.
        final Context plain = tokens();
        final View bare = new View(plain);
        AirBars.ground(bare, plain, AirBars.BAR);
        assertNull(bare.getBackground());
        final TextView words = new TextView(plain);
        final int before = words.getCurrentTextColor();
        AirBars.text(words, plain, AirBars.INK);
        assertEquals(before, words.getCurrentTextColor());
        final ImageView glyph = new ImageView(plain);
        final ColorStateList glyphTint = ImageViewCompat.getImageTintList(glyph);
        AirBars.glyph(glyph, plain, AirBars.ACCENT);
        assertSame(glyphTint, ImageViewCompat.getImageTintList(glyph));
        final ImageButton button = new ImageButton(plain);
        final Drawable kept = button.getBackground();
        final ColorStateList buttonTint = ImageViewCompat.getImageTintList(button);
        AirBars.iconButton(button, plain, AirBars.INK_2);
        assertSame(kept, button.getBackground());
        assertSame(buttonTint, ImageViewCompat.getImageTintList(button));
        final TextView link = new TextView(plain);
        final ColorStateList inks = link.getTextColors();
        final Drawable under = link.getBackground();
        AirBars.textButton(link, plain, AirBars.ACCENT);
        assertSame(under, link.getBackground());
        assertSame(inks, link.getTextColors());
        final View you = new View(plain);
        AirBars.plate(you, plain);
        assertNull(you.getBackground());
        assertNull(AirBars.focusRing(plain, 2));
        // A view a layout does not have is passed over.
        AirBars.ground(null, screen, AirBars.BAR);
        AirBars.text(null, screen, AirBars.INK);
        AirBars.glyph(null, screen, AirBars.INK);
        AirBars.iconButton(null, screen, AirBars.INK_2);
        AirBars.textButton(null, screen, AirBars.INK);
        AirBars.plate(null, screen);
    }

    @Test
    public void a_button_of_a_bar_stands_on_the_plate_while_pressed_and_in_the_ring_under_a_keyboard()
    {
        final Context screen = withBars();
        final ImageButton lock = new ImageButton(screen);
        AirBars.iconButton(lock, screen, AirBars.INK_2);
        final ColorStateList glyph = ImageViewCompat.getImageTintList(lock);
        assertEquals(role(AirBars.INK_2), glyph.getColorForState(REST, 0));
        assertEquals("what stands on the plate", role(AirBars.ON_SELECTED), glyph.getColorForState(PRESSED, 0));
        final TextView delete = new TextView(screen);
        AirBars.textButton(delete, screen, AirBars.DANGER);
        assertEquals(role(AirBars.DANGER), delete.getTextColors().getColorForState(REST, 0));
        assertEquals(role(AirBars.ON_SELECTED), delete.getTextColors().getColorForState(PRESSED, 0));
        final View you = new View(screen);
        AirBars.plate(you, screen);
        for (final Drawable plate : new Drawable[]{lock.getBackground(), delete.getBackground(), you.getBackground()})
        {
            // In the tokens' numbers (BubbleTokens): the ring 2 wide on the edge, the corners 7.
            assertTrue(near(pixel(plate, PRESSED, 24, 24), role(AirBars.SELECTED)));
            assertTrue(near(pixel(plate, FOCUSED, 1, 24), role(AirBars.FOCUS)));
            assertEquals("nothing inside the ring", Color.WHITE, pixel(plate, FOCUSED, 24, 24));
            assertEquals("nothing at rest", Color.WHITE, pixel(plate, REST, 24, 24));
            assertEquals(Color.WHITE, pixel(plate, REST, 1, 24));
        }
    }

    @Test
    public void the_ring_of_a_cell_stands_its_inset_inside_the_edge_only_under_a_keyboard()
    {
        final Drawable ring = AirBars.focusRing(withBars(), 8);
        assertNotNull(ring);
        assertTrue(near(pixel(ring, FOCUSED, 9, 24), role(AirBars.FOCUS)));
        assertEquals("the inset stays clear", Color.WHITE, pixel(ring, FOCUSED, 4, 24));
        assertEquals(Color.WHITE, pixel(ring, FOCUSED, 24, 24));
        assertEquals(Color.WHITE, pixel(ring, REST, 9, 24));
    }

    @Test
    public void the_buttons_a_header_makes_itself_stand_on_the_plate_of_the_bar_in_its_inks()
    {
        final Context screen = new Holding(AirReactionFacesTest.appContext(), bars());
        // The header's own theme over the screen (app:theme), as every toolbar of the app has it.
        final Toolbar header = new Toolbar(new androidx.appcompat.view.ContextThemeWrapper(screen, 0));
        header.setNavigationIcon(new GradientDrawable());
        header.setOverflowIcon(glyph());
        AirScreenKit.barsOnButtons(header);
        barButton(backOf(header), AirBars.INK_2);
        assertTrue("the glyph of the overflow",
                   near(pixel(header.getOverflowIcon(), REST, 24, 24), role(AirBars.INK_2)));
        barButton(AirScreenKit.addBarIcon(header, new AirScreenKit.BarAction(R.drawable.kq_ic_square_pen,
                                                                             R.string.cancel, () -> { }),
                                          R.id.air_bar_action), AirBars.INK_2);

        // Without bars the toolbar's own way back stays as it is.
        final Toolbar plain = new Toolbar(AirReactionFacesTest.appContext());
        plain.setNavigationIcon(new GradientDrawable());
        plain.setOverflowIcon(glyph());
        final ImageButton back = backOf(plain);
        final Drawable ground = back.getBackground();
        final ColorStateList tint = ImageViewCompat.getImageTintList(back);
        AirScreenKit.barsOnButtons(plain);
        assertSame(ground, back.getBackground());
        assertSame(tint, ImageViewCompat.getImageTintList(back));
        assertEquals(Color.BLACK, pixel(plain.getOverflowIcon(), REST, 24, 24));
    }

    /** A black glyph that fills its bounds: what a tint makes of it shows. */
    static Drawable glyph()
    {
        final GradientDrawable black = new GradientDrawable();
        black.setColor(Color.BLACK);
        return black;
    }

    /** The button of a toolbar that shows its way back. */
    static ImageButton backOf(final Toolbar toolbar)
    {
        for (int i = 0; i < toolbar.getChildCount(); i++)
        {
            final View child = toolbar.getChildAt(i);
            if (child instanceof ImageButton && ((ImageButton) child).getDrawable() == toolbar.getNavigationIcon())
            {
                return (ImageButton) child;
            }
        }
        throw new AssertionError("no way back");
    }

    /** A bare icon button of a bar: its glyph in {@code role} at rest, on the plate while pressed, the ring. */
    static void barButton(final ImageView button, final String role)
    {
        final ColorStateList glyph = ImageViewCompat.getImageTintList(button);
        assertEquals(role(role), glyph.getColorForState(REST, 0));
        assertEquals(role(AirBars.ON_SELECTED), glyph.getColorForState(PRESSED, 0));
        assertTrue(near(pixel(button.getBackground(), PRESSED, 24, 24), role(AirBars.SELECTED)));
        assertTrue(near(pixel(button.getBackground(), FOCUSED, 1, 24), role(AirBars.FOCUS)));
        assertEquals(Color.WHITE, pixel(button.getBackground(), REST, 24, 24));
    }

    // ---- the tabs ----

    /** The tabs in a context, laid out {@code width} wide: rows of two without icons when the labels do not fit. */
    private static AirTabBar tabs(final Context context, final int width)
    {
        final AirTabBar bar = new AirTabBar(context);
        bar.setTabs(Arrays.asList(AirTabs.Tab.values()));
        bar.setSelected(AirTabs.Tab.CHATS);
        bar.markOffer(AirTabs.Tab.SETTINGS, "A new version");
        bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        bar.layout(0, 0, width, bar.getMeasuredHeight());
        return bar;
    }

    private static AirTabBar.Item item(final AirTabBar bar, final AirTabs.Tab tab)
    {
        for (int i = 0; i < bar.getChildCount(); i++)
        {
            final AirTabBar.Item item = (AirTabBar.Item) bar.getChildAt(i);
            if (item.tab == tab)
            {
                return item;
            }
        }
        throw new AssertionError("no tab " + tab);
    }

    private static int fill(@Nullable final Object drawable)
    {
        return ((GradientDrawable) drawable).getColor().getDefaultColor();
    }

    @Test
    public void the_tabs_take_the_roles_of_the_bar_the_plate_and_what_stands_on_it()
    {
        final Context screen = new Holding(AirReactionFacesTest.appContext(), bars());
        final AirTabBar bar = tabs(screen, 1000);
        assertFalse(bar.huge());
        assertEquals(role(AirBars.BAR), ((ColorDrawable) bar.getBackground()).getColor());
        final Bitmap drawn = drawn(bar);
        assertTrue("the hairline over the bar", near(drawn.getPixel(500, 0), role(AirBars.LINE)));
        assertTrue(near(drawn.getPixel(2, bar.getHeight() - 2), role(AirBars.BAR)));

        final AirTabBar.Item chats = item(bar, AirTabs.Tab.CHATS);
        assertEquals("the name under the plate", role(AirBars.ACCENT), chats.label.getCurrentTextColor());
        assertEquals("the icon on the plate", role(AirBars.ON_SELECTED),
                     chats.icon.getImageTintList().getDefaultColor());
        assertEquals(role(AirBars.SELECTED), fill(chats.pill.getBackground()));
        final AirTabBar.Item calls = item(bar, AirTabs.Tab.CALLS);
        assertEquals(role(AirBars.INK_2), calls.label.getCurrentTextColor());
        assertEquals(role(AirBars.INK_2), calls.icon.getImageTintList().getDefaultColor());
        assertEquals(Color.TRANSPARENT, fill(calls.pill.getBackground()));
        // The dot of an offer on the bar in its ink, on the plate in what stands on it.
        final AirTabBar.Item settings = item(bar, AirTabs.Tab.SETTINGS);
        assertEquals(role(AirBars.INK), fill(settings.pill.getTag(R.id.air_update_dot)));
        bar.setSelected(AirTabs.Tab.SETTINGS);
        assertEquals(role(AirBars.ON_SELECTED), fill(settings.pill.getTag(R.id.air_update_dot)));
        assertEquals(role(AirBars.INK_2), chats.label.getCurrentTextColor());
        assertEquals(Color.TRANSPARENT, fill(chats.pill.getBackground()));

        // Under a keyboard the ring on the bar, 2 inside the cell's edge (the tokens' numbers), nothing at rest.
        final Drawable over = chats.getForeground();
        assertTrue(over instanceof LayerDrawable);
        assertTrue(near(pixel(over, FOCUSED, 3, 24), role(AirBars.FOCUS)));
        assertEquals(Color.WHITE, pixel(over, FOCUSED, 1, 24));
        assertEquals(Color.WHITE, pixel(over, REST, 3, 24));
    }

    @Test
    public void at_the_largest_text_the_chosen_cell_is_the_plate_inside_the_ring()
    {
        final Context screen = new Holding(AirReactionFacesTest.appContext(), bars());
        final AirTabBar bar = tabs(screen, 100);
        assertTrue(bar.huge());
        final AirTabBar.Item chats = item(bar, AirTabs.Tab.CHATS);
        assertEquals("the name stands on the plate", role(AirBars.ON_SELECTED), chats.label.getCurrentTextColor());
        final Drawable cell = chats.getBackground();
        assertTrue(cell instanceof InsetDrawable);
        // The plate 6 inside the edge (kq_space_6), the ring from 2 to 4 (kq_space_2, kq_stroke_focus): the ring
        // stands on the bar around the plate.
        assertTrue(near(pixel(cell, REST, 7, 24), role(AirBars.SELECTED)));
        assertEquals(Color.WHITE, pixel(cell, REST, 5, 24));
        assertTrue(near(pixel(chats.getForeground(), FOCUSED, 3, 24), role(AirBars.FOCUS)));
        final AirTabBar.Item calls = item(bar, AirTabs.Tab.CALLS);
        assertEquals(role(AirBars.INK_2), calls.label.getCurrentTextColor());
        assertNull(calls.getBackground());
        // The dot of an offer stands after the name, on the bar in its ink.
        final AirTabBar.Item settings = item(bar, AirTabs.Tab.SETTINGS);
        assertEquals(role(AirBars.INK), fill(settings.label.getCompoundDrawablesRelative()[2]));
        bar.setSelected(AirTabs.Tab.SETTINGS);
        assertEquals(role(AirBars.ON_SELECTED), fill(settings.label.getCompoundDrawablesRelative()[2]));
        assertEquals(role(AirBars.ON_SELECTED), settings.label.getCurrentTextColor());
    }

    @Test
    public void without_bars_the_tabs_are_as_they_were()
    {
        final Context plain = AirReactionFacesTest.appContext();
        final AirTabBar bar = tabs(plain, 1000);
        assertEquals(BubbleTokens.color("kq_field_fill", false), ((ColorDrawable) bar.getBackground()).getColor());
        assertTrue(near(drawn(bar).getPixel(500, 0), BubbleTokens.color("kq_line", false)));
        final AirTabBar.Item chats = item(bar, AirTabs.Tab.CHATS);
        final int accent = BubbleTokens.color("kq_accent", false);
        assertEquals(accent, chats.label.getCurrentTextColor());
        assertEquals(accent, chats.icon.getImageTintList().getDefaultColor());
        assertEquals(BubbleTokens.color("kq_selected", false), fill(chats.pill.getBackground()));
        assertFalse("no ring of the bars", chats.getForeground() instanceof LayerDrawable);
        assertEquals(BubbleTokens.color("kq_ink_2", false), item(bar, AirTabs.Tab.CALLS).label.getCurrentTextColor());
        assertEquals(BubbleTokens.color("kq_ink", false),
                     fill(item(bar, AirTabs.Tab.SETTINGS).pill.getTag(R.id.air_update_dot)));
        final AirTabBar huge = tabs(plain, 100);
        assertTrue(huge.huge());
        assertEquals(BubbleTokens.color("kq_selected", false),
                     ((ColorDrawable) item(huge, AirTabs.Tab.CHATS).getBackground()).getColor());
    }

    // ---- the top row of Chats ----

    @Test
    public void the_ground_of_chats_is_the_bar_down_to_its_top_row_and_follows_the_row()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final FrameLayout root = new FrameLayout(context);
        final LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.VERTICAL);
        final View row = new View(context);
        final LinearLayout.LayoutParams above =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 40);
        above.topMargin = 8;
        header.addView(row, above);
        header.addView(new View(context), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 60));
        final FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                                                                            FrameLayout.LayoutParams.WRAP_CONTENT);
        under.topMargin = 10;
        root.addView(header, under);
        final int below = 0xFFFAFAF7;
        final AirBars.TopBand ground = new AirBars.TopBand(row, root, role(AirBars.BAR), below);
        root.setBackground(ground);
        lay(root);
        assertEquals("the row's bottom in the root", 10 + 8 + 40, ground.bandBottom());
        Bitmap picture = drawn(root);
        assertEquals(role(AirBars.BAR), picture.getPixel(50, 0));
        assertEquals("the margins above the row too", role(AirBars.BAR), picture.getPixel(50, 57));
        assertEquals("the search and the filters on the screens", below, picture.getPixel(50, 58));
        assertEquals(below, picture.getPixel(50, 399));

        // A search folds the row away (AirFragment.foldTopRow: its height and its margin to nothing, unseen), and its
        // bar with it; the ground is drawn again as the row is laid out anew.
        final int[] laid = {0};
        final AirBars.TopBand watched = new AirBars.TopBand(row, root, role(AirBars.BAR), below);
        watched.setCallback(new Drawable.Callback()
        {
            @Override
            public void invalidateDrawable(final Drawable who)
            {
                laid[0]++;
            }

            @Override
            public void scheduleDrawable(final Drawable who, final Runnable what, final long when)
            {
            }

            @Override
            public void unscheduleDrawable(final Drawable who, final Runnable what)
            {
            }
        });
        above.height = 0;
        above.topMargin = 0;
        row.setLayoutParams(above);
        row.setVisibility(View.INVISIBLE);
        lay(root);
        assertTrue("drawn again as the row is laid out anew", laid[0] > 0);
        assertEquals("down to the header's top", 10, ground.bandBottom());
        picture = drawn(root);
        assertEquals(role(AirBars.BAR), picture.getPixel(50, 9));
        assertEquals(below, picture.getPixel(50, 10));
        row.setVisibility(View.GONE);
        lay(root);
        assertEquals(0, ground.bandBottom());
        assertEquals(below, drawn(root).getPixel(50, 0));
        // A row outside the root draws no bar.
        assertEquals(0, new AirBars.TopBand(new View(context), root, role(AirBars.BAR), below).bandBottom());
        assertEquals(role(AirBars.BAR), ground.bar());
        assertEquals(below, ground.below());
    }

    // ---- the dot on your photo ----

    @Test
    public void your_dot_takes_the_bars_online_on_the_bar_and_the_palettes_again_without()
    {
        final Context context = BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f);
        final int live = BubbleTokens.color("kq_live_dot", false);
        final int surface = BubbleTokens.color("kq_surface", false);
        final AirTileView tile = new AirTileView(context);
        tile.bind(AirTileView.Kind.PERSON, "Aisle Rahman", 2);
        final int side = Math.round(context.getResources().getDimension(R.dimen.kq_size_tile_phone));
        tile.measure(View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY));
        tile.layout(0, 0, side, side);
        // As AirRowKitTest: the dot of 12 with its ring of 2, its centre 8 from the bottom and the end. The ring is
        // read 7 towards the start: 7 towards the end is the tile's last column, which the ring covers only in part.
        final int x = side - 8;
        final int y = side - 8;
        tile.setPresence(true, role(AirBars.BAR), role(AirBars.LIVE), false);
        assertEquals(role(AirBars.LIVE), tile.presenceDotColour());
        assertEquals(role(AirBars.BAR), tile.presenceGround());
        Bitmap on = drawn(tile);
        assertTrue("the dot " + Integer.toHexString(on.getPixel(x, y)), near(on.getPixel(x, y), role(AirBars.LIVE)));
        assertTrue("the ring " + Integer.toHexString(on.getPixel(x - 7, y)),
                   near(on.getPixel(x - 7, y), role(AirBars.BAR)));

        tile.setPresence(true, surface, false);
        assertEquals(live, tile.presenceDotColour());
        on = drawn(tile);
        assertTrue(near(on.getPixel(x, y), live));
        assertTrue(near(on.getPixel(x - 7, y), surface));
    }

    // ---- your tile (level 5) ----

    @Test
    public void your_tile_on_the_bar_takes_its_accent_with_your_initials_in_the_bar_and_the_palettes_without()
    {
        // Without bars: the accent and on-accent, as before.
        final Context plain = tokens();
        final AirTileView before = tile(plain);
        before.bind(AirTileView.Kind.ME, "Aisle Rahman", 0);
        AirBars.you(before, plain);
        assertTrue(near(groundOf(before), BubbleTokens.color("kq_accent", false)));
        assertEquals(BubbleTokens.color("kq_on_accent", false), initialsOf(before).getCurrentTextColor());

        // On the bar, in the order of Chats (paintBars, then bindYou): the bar's accent under your initials in the bar.
        final Context barred = withBars();
        final AirTileView you = tile(barred);
        AirBars.you(you, barred);
        you.bind(AirTileView.Kind.ME, "Aisle Rahman", 0);
        assertTrue(Integer.toHexString(groundOf(you)), near(groundOf(you), role(AirBars.ACCENT)));
        assertEquals(role(AirBars.BAR), initialsOf(you).getCurrentTextColor());
        assertEquals(AirModel.Initials.from("Aisle Rahman"), initialsOf(you).getText().toString());
        // A new name binds the tile again; it stays on the bar's colours.
        you.bind(AirTileView.Kind.ME, "Cedar Rahman", 0);
        assertTrue(near(groundOf(you), role(AirBars.ACCENT)));
        assertEquals(role(AirBars.BAR), initialsOf(you).getCurrentTextColor());

        // Bound first and laid on the bar after: the initials change at once.
        final AirTileView late = tile(barred);
        late.bind(AirTileView.Kind.ME, "Aisle Rahman", 0);
        AirBars.you(late, barred);
        assertTrue(near(groundOf(late), role(AirBars.ACCENT)));
        assertEquals(role(AirBars.BAR), initialsOf(late).getCurrentTextColor());

        // Only your tile: bound to a person, the tile has the soft ground of the person's tone.
        you.bind(AirTileView.Kind.PERSON, "Aisle Rahman", 2);
        assertTrue(near(groundOf(you), AirTileView.toneGround(barred, 2)));
    }

    // ---- the wiring of the screens ----

    @Test
    public void a_screen_holds_the_bars_in_force_and_is_made_again_when_they_change()
    {
        final String activity = read("KqActivity.java");
        assertTrue(activity.contains("            custom = ProfileAppearance.customInForce(KqPalette.isNight("
                                     + "getResources().getConfiguration()));\n"
                                     + "            bars = ProfileAppearance.barsInForce(KqPalette.isNight("
                                     + "getResources().getConfiguration()));\n"));
        assertTrue("the PIN screens draw none",
                   activity.contains("            custom = null;\n            bars = null;\n"));
        assertTrue(method(activity, "public int[] customBars()").contains("return bars;"));
        assertTrue(activity.contains("        if (overlay != KqPalette.overlayInForce(night)\n"
                                     + "            || !Arrays.equals(bars, ProfileAppearance.barsInForce(night))\n"
                                     + "            || !Arrays.equals(custom, "
                                     + "ProfileAppearance.customInForce(night)))\n"
                                     + "        {\n            recreate();"));
        final String palette = read("KqPalette.java");
        assertTrue(method(palette, "default int[] customBars()").contains("return null;"));
    }

    @Test
    public void a_page_draws_its_closed_header_as_a_bar_and_an_open_one_as_before()
    {
        final String page = read("AirScreenActivity.java");
        final String made = method(page, "protected void onCreate(");
        assertTrue(made.contains("final int ink = AirBars.colour(this, AirBars.INK, R.color.kq_ink);"));
        assertTrue(made.contains("            toolbar.setBackgroundColor(AirUi.color(this, R.color.kq_bg));\n"
                                 + "        }\n        AirBars.ground(toolbar, this, AirBars.BAR);\n"));
        assertTrue("an open header draws no bar", method(page, "public int[] customBars()")
                .contains("return bars != null && headerRule() ? bars : null;"));
        assertTrue(method(page, "protected TextView barLink(")
                           .contains("AirBars.textButton(link, this, AirBars.ACCENT);"));
        final String second = "toolbar.setSubtitleTextColor(AirBars.colour(this, AirBars.INK_2, R.color.kq_ink_2));";
        assertTrue(method(page, "protected void setBarSubtitle(").contains(second));
        final String window = method(page, "private void styleWindow()");
        assertTrue(window.contains("final int[] bars = KqPalette.barsOf(this);"));
        assertTrue(window.contains("window.setStatusBarColor(bar);"));
        assertTrue(window.contains(".setAppearanceLightStatusBars(AirBars.light(bar));"));
        assertTrue(window.contains("frame.setBackground(new AirBarStrips(frame, bar, ground));"));
        assertTrue(read("ChatMediaGalleryActivity.java").contains(second));

        final String kit = read("AirScreenKit.java");
        final String add = method(kit, "static ImageButton addBarIcon(");
        assertTrue(add.indexOf("AirBars.iconButton(button, context, AirBars.INK_2);") > 0);
        assertTrue(add.indexOf("AirBars.iconButton(") < add.indexOf("toolbar.addView(button"));
        final String bar = method(kit, "static void kitBar(");
        assertTrue(bar.contains("DrawableCompat.setTint(back, AirBars.colour(context, AirBars.INK_2, "
                                + "R.color.kq_ink_2));"));
        assertTrue(bar.contains("        barsOnButtons(toolbar);"));
        assertTrue(method(kit, "static void barsOnButtons(final Toolbar toolbar)")
                           .contains("barsOnButtons(toolbar, AirBars.INK_2);"));
        final String buttons = method(kit, "static void barsOnButtons(final Toolbar toolbar, final String role)");
        assertTrue(buttons.contains("if (child instanceof ImageButton && ((ImageButton) child).getDrawable() "
                                    + "== back)"));
        assertTrue(buttons.contains("AirBars.iconButton((ImageButton) child, context, role);"));
        assertTrue(buttons.contains("DrawableCompat.setTint(more.mutate(), AirBars.colour(context, role, "
                                    + "R.color.kq_ink_2));"));
    }

    @Test
    public void the_main_screen_paints_its_tabs_its_headers_and_the_system_bars_in_the_bars()
    {
        final String main = read("MainActivity.java");
        final String tabs = method(main, "private void showTabBar(");
        assertTrue(tabs.contains("AirScreenKit.barsOnButtons(header);"));
        assertTrue(tabs.contains("final int[] bars = KqPalette.barsOf(this);"));
        assertTrue(tabs.contains("final int bar = bars[KqDerive.barIndex(AirBars.BAR)];\n"
                                 + "        paintSystemBars(bar, shown ? bar : surface);"));
        assertTrue(tabs.contains("icons.setAppearanceLightStatusBars(AirBars.light(bar));"));
        assertTrue(tabs.contains("icons.setAppearanceLightNavigationBars(shown ? AirBars.light(bar) : "
                                 + "!is_nightmode_active(this));"));
        assertTrue(read("MainHeaderBrandingHelper.java").contains("AirBars.text(titleView, activity, AirBars.INK);"));

        final String chats = read("AirFragment.java");
        assertTrue(chats.contains("        setUpNameBand(root);\n        paintBars(root, context);\n"
                                  + "        bindYou();"));
        final String paint = method(chats, "private void paintBars(");
        assertTrue(paint.contains("root.setBackground(new AirBars.TopBand(topRow, root, "
                                  + "bars[KqDerive.barIndex(AirBars.BAR)],\n"
                                  + "                                               "
                                  + "AirUi.color(context, R.color.kq_surface)));"));
        assertTrue(paint.contains("headerArea.setBackground(null);"));
        assertTrue(paint.contains("AirBars.glyph(root.findViewById(R.id.air_brand_mark), context, AirBars.ACCENT);"));
        assertTrue(paint.contains("AirBars.text(root.findViewById(R.id.air_brand_word), context, AirBars.INK);"));
        assertTrue(paint.contains("AirBars.iconButton(root.findViewById(R.id.air_lock), context, AirBars.INK_2);"));
        assertTrue(paint.contains("AirBars.plate(you, context);"));
        assertTrue(paint.contains("AirBars.you(youTile, context);"));
        assertTrue(paint.contains("AirBars.iconButton(root.findViewById(R.id.air_create), context, AirBars.ACCENT);"));
        assertTrue(paint.contains("AirBars.ground(choiceBar, context, AirBars.BAR);"));
        assertTrue(paint.contains("AirBars.textButton(root.findViewById(R.id.air_choice_cancel), context, "
                                  + "AirBars.INK);"));
        assertTrue(paint.contains("AirBars.text(choiceCount, context, AirBars.INK);"));
        assertTrue(paint.contains("AirBars.textButton(root.findViewById(R.id.air_choice_delete), context, "
                                  + "AirBars.DANGER);"));
        assertTrue(paint.contains("AirBars.ground(choiceLine, context, AirBars.LINE);"));
        assertTrue(chats.contains("youTile.setPresence(network.isOnline(), bars[KqDerive.barIndex(AirBars.BAR)],\n"
                                  + "                                    bars[KqDerive.barIndex(AirBars.LIVE)], "
                                  + "boundNetwork != null);"));

        for (final String[] page : new String[][]{{"AirContactsPage.java", "contacts", "context"},
                                                  {"AirCallsPage.java", "calls", "view.getContext()"}})
        {
            final String source = read(page[0]);
            final String at = page[2];
            assertTrue(page[0], source.contains("AirBars.ground(view.findViewById(R.id.air_" + page[1] + "_bar), " + at
                                                + ", AirBars.BAR);"));
            assertTrue(page[0], source.contains("AirBars.text(view.findViewById(R.id.air_" + page[1] + "_title), " + at
                                                + ", AirBars.INK);"));
            assertTrue(page[0], source.contains("AirBars.iconButton(view.findViewById(R.id.air_" + page[1] + "_new), "
                                                + at + ", AirBars.INK_2);"));
        }
    }

    // ---- helpers ----

    static String read(final String file)
    {
        return BubbleTokens.read(JAVA + file);
    }

    /** A method of a source from its signature to its closing brace at the class's indent. */
    static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue("the end of " + signature, end > start);
        return source.substring(start, end);
    }

    static void lay(final View root)
    {
        root.measure(View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 100, 400);
    }

    /** A drawable 48 by 48 in a state, drawn on white; the colour of one pixel. */
    static int pixel(final Drawable drawable, final int[] state, final int x, final int y)
    {
        final Bitmap picture = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(picture);
        canvas.drawColor(Color.WHITE);
        drawable.setBounds(0, 0, 48, 48);
        drawable.setState(state);
        drawable.jumpToCurrentState();
        drawable.draw(canvas);
        return picture.getPixel(x, y);
    }

    static Bitmap drawn(final View view)
    {
        final Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        view.draw(canvas);
        return bitmap;
    }

    /** A tile at the side of a row's, laid out. */
    static AirTileView tile(final Context context)
    {
        final AirTileView tile = new AirTileView(context);
        final int side = Math.round(context.getResources().getDimension(R.dimen.kq_size_tile_phone));
        tile.measure(View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY));
        tile.layout(0, 0, side, side);
        return tile;
    }

    /** The ground of a tile as drawn: 4 inside its start edge, halfway down, clear of its corners and initials. */
    static int groundOf(final AirTileView tile)
    {
        return drawn(tile).getPixel(4, tile.getHeight() / 2);
    }

    /** The initials of a tile, its second child (AirTileView: the photo, the initials, the glyph). */
    static TextView initialsOf(final AirTileView tile)
    {
        return (TextView) tile.getChildAt(1);
    }

    static boolean near(final int pixel, final int colour)
    {
        return Math.abs(Color.red(pixel) - Color.red(colour)) <= 8
               && Math.abs(Color.green(pixel) - Color.green(colour)) <= 8
               && Math.abs(Color.blue(pixel) - Color.blue(colour)) <= 8;
    }
}
