package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds" and "Performance"): the wallpaper drawn by
 * KqWallpaper, in Robolectric's native graphics. One tile mask per pattern, scale and screen density, two kept; where
 * strokes cross (the shared edges of the honeycomb) nothing grows darker than one stroke; the tile repeats from the
 * view's top left corner; none and a gradient on the black side are plain black; the layer is the same in Arabic as
 * in English (never mirrored). Part 2: aurora's shapes at the soft share of the alpha, a solid colour drawn in the
 * colour of its side. These are drawings of the drawable itself; the emulator shows the conversation.
 * KHANDAQ_SHOTS, when set, is the folder a sheet of every wallpaper on each side goes to.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class KqWallpaperTest
{
    private static final float DENSITY = 2f;

    @Before
    public void setUp()
    {
        KqWallpaper.forgetTiles();
    }

    private static int[] palette(final String theme, final String side)
    {
        return KqDerive.themePalette(theme, side).colors;
    }

    private static Bitmap draw(final KqWallpaper wallpaper, final int width, final int height)
    {
        final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        wallpaper.setBounds(0, 0, width, height);
        wallpaper.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static double lightness(final int argb)
    {
        return KqDerive.oklab(argb | 0xff000000)[0];
    }

    // ---- the tile, made once ----

    @Test
    public void one_mask_per_pattern_scale_and_density_and_two_kept_at_most()
    {
        final int before = KqWallpaper.tilesDrawn();
        final Bitmap khatam = KqWallpaper.tile("khatam", 1.0, DENSITY);
        assertSame("the same pattern, scale and density: the mask kept", khatam,
                   KqWallpaper.tile("khatam", 1.0, DENSITY));
        assertEquals(before + 1, KqWallpaper.tilesDrawn());
        assertEquals(Bitmap.Config.ALPHA_8, khatam.getConfig());
        assertEquals("48 dp a tile unit at scale 1", Math.round(KqBackgroundTokens.UNIT * DENSITY), khatam.getWidth());

        // Two wallpapers of one pattern share its mask: the conversation and the screen's preview.
        final int[] air = palette("air", "light");
        new KqWallpaper(KqBackground.Background.pattern("khatam", 0.5, 1.0, 0.0), air, "light", DENSITY);
        new KqWallpaper(KqBackground.Background.pattern("khatam", 1.0, 1.0, 0.2), air, "light", DENSITY);
        assertEquals("the intensity and the brightness are not the mask's", before + 1, KqWallpaper.tilesDrawn());

        final Bitmap larger = KqWallpaper.tile("khatam", 1.5, DENSITY);
        assertNotSame(khatam, larger);
        assertEquals(Math.round(KqBackgroundTokens.UNIT * 1.5 * DENSITY), larger.getWidth());
        KqWallpaper.tile("khatam", 1.0, 3f);
        assertEquals("another density is another mask", before + 3, KqWallpaper.tilesDrawn());
        assertEquals("two kept at most", KqWallpaper.TILES_KEPT, KqWallpaper.tilesKept());
        KqWallpaper.tile("khatam", 1.0, DENSITY);
        assertEquals("the oldest went: made again", before + 4, KqWallpaper.tilesDrawn());

        // The largest tile is well under the budget of 1 MB (arcs, 2 by 2 units, at the largest scale and density).
        final Bitmap largest = KqWallpaper.tile("arcs", KqBackgroundTokens.SCALE_RANGE[1], 4f);
        assertTrue(largest.getByteCount() < 1024 * 1024);
    }

    // ---- crossings ----

    @Test
    public void where_strokes_cross_nothing_is_darker_than_one_stroke()
    {
        final int[] air = palette("air", "light");
        final KqBackground.Background honeycomb = KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.0);
        final Bitmap drawn = draw(new KqWallpaper(honeycomb, air, "light", DENSITY), 300, 300);
        final int ground = air[KqDerive.index("chat-ground")];
        final int stroke = KqContrast.composite(KqBackground.withAlpha(air[KqDerive.index("ink-3")],
                                                                       KqBackground.patternAlpha(1.0)), ground);
        double darkest = 1;
        int full = 0;
        for (int y = 0; y < drawn.getHeight(); y++)
        {
            for (int x = 0; x < drawn.getWidth(); x++)
            {
                final int pixel = drawn.getPixel(x, y);
                darkest = Math.min(darkest, lightness(pixel));
                if (Math.abs(lightness(pixel) - lightness(stroke)) < 0.004)
                {
                    full++;
                }
            }
        }
        assertTrue("strokes drawn at the ink's alpha: " + full, full > 200);
        assertTrue("no crossing darker than one stroke: " + darkest + " against " + lightness(stroke),
                   darkest >= lightness(stroke) - 0.004);

        // Two hexagons share an edge (drawn twice), an inner hexagon's edge is drawn once: the same ink on both.
        final Bitmap mask = KqWallpaper.tile("honeycomb", 1.0, DENSITY);
        final double sx = mask.getWidth() / KqBackgroundTokens.TILE[1][0];
        final double sy = mask.getHeight() / KqBackgroundTokens.TILE[1][1];
        final double shared = darkestNear(drawn, 0.375 * sx, 0.2165 * sy);
        final double once = darkestNear(drawn, 0.95625 * sx, 0.5521 * sy);
        assertEquals("an edge drawn twice is as dark as one drawn once", once, shared, 0.003);
        assertEquals("both at the ink's alpha", lightness(stroke), once, 0.004);
    }

    /** The darkest OKLab lightness within two pixels of a point. */
    private static double darkestNear(final Bitmap bitmap, final double x, final double y)
    {
        double darkest = 1;
        for (int dy = -2; dy <= 2; dy++)
        {
            for (int dx = -2; dx <= 2; dx++)
            {
                darkest = Math.min(darkest, lightness(bitmap.getPixel((int) Math.round(x) + dx,
                                                                      (int) Math.round(y) + dy)));
            }
        }
        return darkest;
    }

    @Test
    public void the_tile_repeats_from_the_top_left_corner_in_the_ink_at_its_alpha()
    {
        final int[] dark = palette("air", "dark");
        final KqBackground.Background zellij = KqBackground.Background.pattern("zellij", 0.5, 1.0, 0.0);
        final Bitmap drawn = draw(new KqWallpaper(zellij, dark, "dark", DENSITY), 400, 300);
        final Bitmap mask = KqWallpaper.tile("zellij", 1.0, DENSITY);
        final int ground = dark[KqDerive.index("chat-ground")];
        final int ink = KqBackground.withAlpha(dark[KqDerive.index("ink-3")], KqBackground.patternAlpha(0.5));
        int compared = 0;
        for (int y = 0; y < drawn.getHeight(); y += 3)
        {
            for (int x = 0; x < drawn.getWidth(); x += 3)
            {
                final int coverage = mask.getPixel(x % mask.getWidth(), y % mask.getHeight()) >>> 24;
                final int expected = KqContrast.composite(
                        KqBackground.withAlpha(ink, KqBackground.patternAlpha(0.5) * coverage / 255.0), ground);
                KqBackgroundTest.assertNear("(" + x + ", " + y + ")", expected, drawn.getPixel(x, y), 2);
                compared++;
            }
        }
        assertTrue(compared > 10000);
    }

    // ---- the black side ----

    @Test
    public void none_and_a_gradient_on_the_black_side_are_plain_black()
    {
        for (final String theme : KqPaletteTokens.THEMES)
        {
            final int[] black = palette(theme, "black");
            for (final KqBackground.Background background : new KqBackground.Background[]{
                    KqBackground.Background.none(), KqBackground.Background.gradient(KqBackground.LINEAR, 0.0),
                    KqBackground.Background.gradient(KqBackground.RADIAL, 0.0)})
            {
                final Bitmap drawn = draw(new KqWallpaper(background, black, "black", DENSITY), 120, 200);
                for (int y = 0; y < drawn.getHeight(); y += 7)
                {
                    for (int x = 0; x < drawn.getWidth(); x += 7)
                    {
                        assertEquals(theme + " " + background, 0xff000000, drawn.getPixel(x, y));
                    }
                }
            }
        }
    }

    @Test
    public void a_gradient_goes_from_the_ground_at_the_top_to_its_stop()
    {
        final int[] air = palette("air", "light");
        final int[] stops = KqBackground.gradientStops(air, 0.0);
        final Bitmap linear = draw(new KqWallpaper(KqBackground.Background.gradient(KqBackground.LINEAR, 0.0), air,
                                                   "light", DENSITY), 200, 400);
        KqBackgroundTest.assertNear("linear, top", stops[0], linear.getPixel(100, 0), 2);
        KqBackgroundTest.assertNear("linear, bottom", stops[1], linear.getPixel(100, 399), 2);
        final Bitmap radial = draw(new KqWallpaper(KqBackground.Background.gradient(KqBackground.RADIAL, 0.0), air,
                                                   "light", DENSITY), 200, 400);
        KqBackgroundTest.assertNear("radial, top middle", stops[0], radial.getPixel(100, 0), 2);
        KqBackgroundTest.assertNear("radial, beyond 0.9 of the height", stops[1], radial.getPixel(0, 399), 2);
        assertFalse("the stops differ in Air", stops[0] == stops[1]);
    }

    // ---- right to left ----

    @Test
    public void the_wallpaper_layer_is_the_same_in_arabic_as_in_english()
    {
        // The app supports right to left (android:supportsRtl): without the flag no view would resolve it.
        ApplicationProvider.getApplicationContext().getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        final int[] air = palette("air", "light");
        final KqBackground.Background[] wallpapers = {
                KqBackground.Background.pattern("brand", 1.0, 1.0, 0.0),
                KqBackground.Background.pattern("arcs", 1.0, 1.25, 0.0),
                KqBackground.Background.pattern("aurora", 1.0, 1.0, 0.0),
                KqBackground.Background.pattern("dunes", 1.0, 1.0, 0.0),
                KqBackground.Background.gradient(KqBackground.RADIAL, 0.1)};
        for (final KqBackground.Background background : wallpapers)
        {
            final Bitmap[] drawn = new Bitmap[2];
            for (int rtl = 0; rtl < 2; rtl++)
            {
                final View log = new View(ApplicationProvider.getApplicationContext());
                log.setLayoutDirection(rtl == 1 ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
                log.setBackground(new KqWallpaper(background, air, "light", DENSITY));
                log.measure(View.MeasureSpec.makeMeasureSpec(333, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY));
                log.layout(0, 0, 333, 500);
                assertEquals(rtl == 1 ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR,
                             log.getBackground().getLayoutDirection());
                drawn[rtl] = Bitmap.createBitmap(333, 500, Bitmap.Config.ARGB_8888);
                log.draw(new Canvas(drawn[rtl]));
            }
            assertTrue(background + " is not mirrored", drawn[0].sameAs(drawn[1]));
        }
    }

    // ---- a sheet to look at ----

    @Test
    public void a_sheet_of_every_wallpaper_on_each_side() throws Exception
    {
        final String shots = System.getenv("KHANDAQ_SHOTS");
        final int cell = 150;
        final int high = 260;
        final String[][] sides = {{"air", "light"}, {"air", "dark"}, {"air", "black"}, {"contrast", "light"}};
        // A chat's screen: the twelve tiles, Solid colour after them, and Your photo (none held: drawn as none).
        final AirWallpapers tiles = new AirWallpapers("A1B2", false, KqBackground.Background.none(),
                                                      palette("air", "light"), palette("air", "dark"), "dark", false,
                                                      null);
        final Bitmap sheet = Bitmap.createBitmap(tiles.tileCount() * (cell + 6), sides.length * (high + 6),
                                                 Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(sheet);
        canvas.drawColor(0xff808080);
        for (int s = 0; s < sides.length; s++)
        {
            final int[] palette = palette(sides[s][0], sides[s][1]);
            for (int t = 0; t < tiles.tileCount(); t++)
            {
                final Bitmap one = draw(new KqWallpaper(tiles.tile(t), palette, sides[s][1], DENSITY), cell, high);
                canvas.drawBitmap(one, t * (cell + 6), s * (high + 6), new Paint());
            }
        }
        if (shots != null)
        {
            final File folder = new File(shots);
            assertTrue(folder.isDirectory() || folder.mkdirs());
            try (FileOutputStream out = new FileOutputStream(new File(folder, "wallpapers-drawable.png")))
            {
                sheet.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        }
        assertEquals("the twelve, Solid colour and Your photo", 14, tiles.tileCount());
    }

    // ---- part 3: a photo ----

    /** A picture made by the test: 100 by 50, red, with a blue stripe 20 wide in its middle. */
    private static Bitmap stripe()
    {
        final Bitmap picture = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888);
        picture.eraseColor(0xffe02020);
        final Paint blue = new Paint();
        blue.setColor(0xff2040c0);
        new Canvas(picture).drawRect(40, 0, 60, 50, blue);
        return picture;
    }

    @Test
    public void a_photo_is_aspect_filled_centred_never_stretched_and_veiled_at_the_dim_of_its_side()
    {
        final KqBackground.Background photo = KqBackground.Background.photo("0123456789abcdef", 0.0, 0.5, 0);
        final int[] light = palette("air", "light");
        // 100 by 50 into 100 by 100: scaled by 2 on both ways, cut to its middle; the stripe 40 wide in the middle.
        final Bitmap day = draw(new KqWallpaper(photo, light, "light", DENSITY, stripe()), 100, 100);
        assertEquals("dim 0 by day: the picture itself", 0xffe02020, day.getPixel(10, 50));
        assertEquals("the stripe scaled by 2, centred", 0xff2040c0, day.getPixel(32, 50));
        assertEquals(0xff2040c0, day.getPixel(67, 50));
        assertEquals(0xffe02020, day.getPixel(27, 50));
        assertEquals("from the top to the bottom", 0xffe02020, day.getPixel(10, 1));
        assertEquals(0xffe02020, day.getPixel(10, 98));
        // By night chat-ground lies over it at the dark side's dim.
        final int[] dark = palette("air", "dark");
        final Bitmap night = draw(new KqWallpaper(photo, dark, "dark", DENSITY, stripe()), 100, 100);
        final int veiled = KqContrast.composite(KqBackground.withAlpha(dark[KqDerive.index("chat-ground")], 0.5),
                                                0xffe02020);
        KqBackgroundTest.assertNear("the veil at 0.5", veiled, night.getPixel(10, 50), 2);
        // Never mirrored: the same pixels from right to left.
        final KqWallpaper rtl = new KqWallpaper(photo, light, "light", DENSITY, stripe());
        rtl.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        assertTrue(day.sameAs(draw(rtl, 100, 100)));
        // Without its picture a photo stands on its plain ground.
        final Bitmap bare = draw(new KqWallpaper(photo, light, "light", DENSITY, null), 20, 20);
        assertEquals(light[KqDerive.index("chat-ground")], bare.getPixel(10, 10));
    }

    @Test
    public void a_conversation_lays_its_photo_with_the_picture_it_holds_and_keeps_one_bitmap()
    {
        final int[] light = palette("air", "light");
        final View log = new View(ApplicationProvider.getApplicationContext());
        final KqBackground.Background photo = KqBackground.Background.photo("0123456789abcdef", 0.0, 0.35, 0);
        assertFalse("no picture yet: the plain ground stands",
                    KqWallpaper.layPhoto(log, photo, light, "light", DENSITY, null));
        assertEquals(light[KqDerive.index("chat-ground")],
                     ((android.graphics.drawable.ColorDrawable) log.getBackground()).getColor());
        final Bitmap picture = stripe();
        assertTrue(KqWallpaper.layPhoto(log, photo, light, "light", DENSITY, picture));
        final KqWallpaper laid = (KqWallpaper) log.getBackground();
        assertSame(picture, laid.picture);
        assertTrue("the same again: nothing made", KqWallpaper.layPhoto(log, photo, light, "light", DENSITY, null));
        assertSame(laid, log.getBackground());
        // Another dim of the same photo keeps its one bitmap.
        assertTrue(KqWallpaper.layPhoto(log, KqBackground.Background.photo("0123456789abcdef", 0.2, 0.35, 0), light,
                                        "light", DENSITY, null));
        assertSame(picture, ((KqWallpaper) log.getBackground()).picture);
        assertNotSame(laid, log.getBackground());
    }

    // ---- part 2: aurora's soft share, a solid colour per side ----

    @Test
    public void aurora_takes_the_soft_share_of_the_alpha_in_the_middle_of_its_shapes()
    {
        // design/DESIGN.md (06.12.2026): aurora's shapes fade from half of the ink's alpha in their middle, as the
        // waves. At each shape's middle the pixel is the ground with every shape laid over it at its linear fade.
        final int[] air = palette("air", "light");
        final int at = KqBackground.indexOf("aurora");
        final int width = 300;
        final int height = 500;
        final Bitmap drawn = draw(new KqWallpaper(KqBackground.Background.pattern("aurora", 1.0, 1.0, 0.0), air,
                                                  "light", DENSITY), width, height);
        final double middle = KqBackground.patternAlpha(1.0) * KqBackgroundTokens.INK_SOFT;
        for (int i = 0; i < KqBackgroundTokens.BLOBS[at].length; i++)
        {
            final double[] blob = KqBackgroundTokens.BLOBS[at][i];
            final int x = (int) Math.round(blob[0] * width);
            final int y = (int) Math.round(blob[1] * height);
            int expected = air[KqDerive.index("chat-ground")];
            for (int j = 0; j < KqBackgroundTokens.BLOBS[at].length; j++)
            {
                final double[] shape = KqBackgroundTokens.BLOBS[at][j];
                final double dx = (x - shape[0] * width) / (shape[2] * width);
                final double dy = (y - shape[1] * height) / (shape[3] * height);
                final double fade = Math.max(0, 1 - Math.sqrt(dx * dx + dy * dy));
                final int colour = air[KqDerive.index("own".equals(KqBackgroundTokens.BLOB_ROLES[at][j])
                                                      ? "bubble-own" : "mark-seen")];
                expected = KqContrast.composite(KqBackground.withAlpha(colour, middle * fade), expected);
            }
            KqBackgroundTest.assertNear("the middle of shape " + i, expected, drawn.getPixel(x, y), 3);
        }
    }

    @Test
    public void a_solid_colour_draws_the_colour_of_the_side_it_is_drawn_on()
    {
        final KqBackground.Background solid = KqBackground.Background.solid("#f4e9dc", "#1e2622", 0.0);
        for (final String[] side : new String[][]{{"light", "#f4e9dc"}, {"dark", "#1e2622"}, {"black", "#1e2622"}})
        {
            final Bitmap drawn = draw(new KqWallpaper(solid, palette("air", side[0]), side[0], DENSITY), 60, 60);
            assertEquals(side[0], KqDerive.parse(side[1]), drawn.getPixel(30, 30));
            assertEquals(side[0], KqDerive.parse(side[1]), KqWallpaper.groundOf(solid, palette("air", side[0]),
                                                                                side[0]));
        }
        assertTrue("a solid colour is a plain ground: a colour under the log", KqWallpaper.plain(solid));
    }
}
