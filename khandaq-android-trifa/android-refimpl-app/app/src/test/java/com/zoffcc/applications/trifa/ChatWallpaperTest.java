package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.LocaleList;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds"): Chat wallpaper on Android. The row of
 * Appearance under Your colours and its value; a tile previews and nothing is written before Apply; Apply writes
 * `background` with only the fields of its kind and keeps the keys it does not know; Cancel, Back and the app going to
 * the background write nothing; the fit runs on both sides at a choice only, its lines name the side that forced them,
 * Set back keeps the person's value with the warning; the settings carry between tiles; the sliders step by
 * backgrounds.steps and say whole percents; Restore removes `background` and `chats`; the conversation draws the entry
 * as written. The app's resources are not loaded in the unit tests: the words come from the string files (a context
 * that reads them), the wiring of the views from their source; the emulator shows the screen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ChatWallpaperTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
    }

    private static ProfileAppearanceTest.Row open(final String json)
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(json);
        ProfileAppearance.open(row, null, false);
        return row;
    }

    // ---- the words, from the string files ----

    private static final Pattern STRING = Pattern.compile("<string name=\"([^\"]+)\">([^<]*)</string>");

    static Map<String, String> strings(final String folder)
    {
        final Map<String, String> found = new HashMap<>();
        for (final String file : new String[]{"strings_air.xml", "kq_pattern_names.xml"})
        {
            final Matcher matcher = STRING.matcher(BubbleTokens.read("src/main/res/" + folder + "/" + file));
            while (matcher.find())
            {
                found.put(matcher.group(1), matcher.group(2).replace("\\'", "'"));
            }
        }
        return found;
    }

    /** A context whose strings are those of a folder of the app, in its language. */
    static Context words(final String folder, final Locale locale)
    {
        final Context base = ApplicationProvider.getApplicationContext();
        final Map<String, String> strings = strings(folder);
        final Resources real = base.getResources();
        final Configuration configuration = new Configuration(real.getConfiguration());
        configuration.setLocales(new LocaleList(locale));
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), configuration)
        {
            @Override
            public CharSequence getText(final int id)
            {
                final String name = BubbleTokens.name(R.string.class, id);
                final String text = name == null ? null : strings.get(name);
                if (text == null)
                {
                    throw new NotFoundException("no string " + name + " in " + folder);
                }
                return text;
            }

            @Override
            public Configuration getConfiguration()
            {
                return configuration;
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static Context english()
    {
        return words("values", Locale.ENGLISH);
    }

    // ---- the row ----

    @Test
    public void the_row_stands_under_your_colours_and_says_the_wallpaper_of_every_chat()
    {
        final String tab = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        assertTrue("under Your colours", tab.contains(
                "AirScreenKit.plateOf(context, themeCards(context), blackRow(context),\n"
                + "                                                             coloursRow(context), "
                + "wallpaperRow(context)));"));
        assertTrue(tab.contains("row.setValue(AirWallpapers.value(context, ProfileAppearance.background()));"));
        assertTrue("its value again when Appearance comes back", tab.contains(
                "wallpaperRow.setValue(AirWallpapers.value(context, ProfileAppearance.background()));"));
        assertTrue(tab.contains("activity.startActivity(new Intent(activity, AirWallpaperActivity.class));"));
        assertTrue(BubbleTokens.read("src/main/AndroidManifest.xml").contains(
                "android:name=\"com.zoffcc.applications.trifa.AirWallpaperActivity\""));

        final Context en = english();
        assertEquals("None", AirWallpapers.value(en, KqBackground.Background.none()));
        assertEquals("Honeycomb", AirWallpapers.value(en, KqBackground.Background.pattern("honeycomb", 0.5, 1, 0)));
        assertEquals("Khandaq", AirWallpapers.value(en, KqBackground.Background.pattern("brand", 0.5, 1, 0)));
        assertEquals("Gradient", AirWallpapers.value(en, KqBackground.Background.gradient(KqBackground.LINEAR, 0)));
        assertEquals("Radial", AirWallpapers.value(en, KqBackground.Background.gradient(KqBackground.RADIAL, 0)));
        assertEquals("a solid a newer version wrote", "Solid colour",
                     AirWallpapers.value(en, KqBackground.Background.solid("#2a6fdb", 0)));
        assertEquals("a photo without its file is none here", "None",
                     AirWallpapers.value(en, KqBackground.Background.photo("0123456789abcdef", 0, 0.35, 0)));
        assertEquals("Соты", AirWallpapers.value(words("values-ru", new Locale("ru")),
                                                 KqBackground.Background.pattern("honeycomb", 0.5, 1, 0)));
        // A solid or a photo marks no tile.
        assertEquals(-1, AirWallpapers.tileOf(KqBackground.Background.solid("#2a6fdb", 0)));
        assertEquals(-1, AirWallpapers.tileOf(KqBackground.Background.photo("0123456789abcdef", 0, 0.35, 0)));
    }

    // ---- nothing written before Apply ----

    @Test
    public void a_tile_previews_and_nothing_is_written_before_apply() throws Exception
    {
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final String stored = row.json;
        final int writes = row.writes;
        final AirWallpapers screen = AirWallpapers.open(false);
        assertEquals(KqBackground.Background.none(), screen.written());
        assertEquals(AirWallpapers.TILE_NONE, screen.chosenTile());
        assertFalse(screen.changed());
        assertEquals(12, AirWallpapers.tileCount());

        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("honeycomb"));
        assertEquals("the preview draws it at the defaults",
                     KqBackground.Background.pattern("honeycomb", 0.5, 1.0, 0.0), screen.written());
        assertTrue("the bar from the first change on", screen.changed());
        screen.pickIntensity(0.8);
        screen.pickTile(AirWallpapers.TILE_RADIAL);
        assertEquals(writes, row.writes);
        assertEquals(stored, row.json);
        assertTrue(screen.apply());
        assertEquals(writes + 1, row.writes);
        assertFalse("the bar goes", screen.changed());
        assertEquals(KqBackground.Background.gradient(KqBackground.RADIAL, 0.0), ProfileAppearance.background());
    }

    @Test
    public void apply_writes_only_the_fields_of_its_kind_and_keeps_the_keys_it_does_not_know() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"future\":7,"
                + "\"background\":{\"kind\":\"pattern\",\"pattern\":\"dots\",\"intensity\":0.3,\"scale\":1.25,"
                + "\"brightness\":0.06,\"shimmer\":true,\"colour\":\"#123456\"},"
                + "\"chats\":{\"A1B2\":{\"kind\":\"gradient\"}}}");
        final AirWallpapers screen = AirWallpapers.open(false);
        assertEquals(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("dots"), screen.chosenTile());
        screen.pickTile(AirWallpapers.TILE_GRADIENT);
        assertEquals("the brightness carried from the pattern",
                     KqBackground.Background.gradient(KqBackground.LINEAR, 0.06), screen.chosen());
        // Whatever the fit makes of it, the person's value is written after Set back.
        if (screen.canSetBack())
        {
            screen.setBack();
        }
        assertTrue(screen.apply());
        JSONObject written = new JSONObject(row.json);
        JSONObject background = written.getJSONObject("background");
        assertEquals("gradient", background.getString("kind"));
        assertEquals("linear", background.getString("gradient"));
        assertEquals(0.06, background.getDouble("brightness"), 0);
        assertTrue("a key this version does not know stays", background.getBoolean("shimmer"));
        for (final String gone : new String[]{"pattern", "intensity", "scale", "colour", "photo", "dim", "blur"})
        {
            assertFalse("a field of another kind goes: " + gone, background.has(gone));
        }
        assertEquals("kind, gradient, brightness and the key not known", 4, background.length());
        assertEquals(7, written.getInt("future"));
        assertEquals("{\"A1B2\":{\"kind\":\"gradient\"}}", written.getJSONObject("chats").toString());

        // And back to a pattern: the intensity and scale of the pattern before, the brightness of the gradient.
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("arcs"));
        if (screen.canSetBack())
        {
            screen.setBack();
        }
        assertTrue(screen.apply());
        background = new JSONObject(row.json).getJSONObject("background");
        assertEquals("pattern", background.getString("kind"));
        assertEquals("arcs", background.getString("pattern"));
        assertEquals(0.3, background.getDouble("intensity"), 0);
        assertEquals(1.25, background.getDouble("scale"), 0);
        assertEquals(0.06, background.getDouble("brightness"), 0);
        assertFalse(background.has("gradient"));
        assertTrue(background.getBoolean("shimmer"));
    }

    @Test
    public void the_tiles_carry_and_show_what_the_sliders_show_as_the_vectors() throws Exception
    {
        // derive.carry_settings and derive.tile_entry, vectors backgrounds.carry: exactly.
        final String[][] taps = {{"none", null, null}, {"gradient", "linear", null}, {"gradient", "radial", null},
                                 {"pattern", null, "khatam"}, {"pattern", null, "aurora"}};
        int checked = 0;
        for (final com.google.gson.JsonElement element : KqContrastTest.vectors().getAsJsonObject("backgrounds")
                                                                         .getAsJsonArray("carry"))
        {
            final com.google.gson.JsonObject vector = element.getAsJsonObject();
            final String what = vector.get("case").getAsString();
            final Map<String, Double> before = new java.util.LinkedHashMap<>();
            for (final Map.Entry<String, com.google.gson.JsonElement> entry
                    : vector.getAsJsonObject("carried_before").entrySet())
            {
                before.put(entry.getKey(), entry.getValue().getAsDouble());
            }
            final KqBackground.Background shown = KqBackground.read(
                    new JSONObject(vector.getAsJsonObject("shown").toString()));
            final Map<String, Double> carried = AirWallpapers.carrySettings(before, shown);
            assertEquals(what, KqBackgroundTest.plain(vector.get("carried")), new java.util.LinkedHashMap<>(carried));
            for (int i = 0; i < taps.length; i++)
            {
                assertEquals(what + " tile " + i, KqBackgroundTest.plain(vector.getAsJsonArray("tiles").get(i)),
                             KqBackgroundTest.plain(AirWallpapers.tileEntry(carried, taps[i][0], taps[i][1],
                                                                            taps[i][2])));
            }
            checked++;
        }
        assertEquals(6, checked);
    }

    @Test
    public void the_screen_carries_between_tiles_and_the_defaults_hold_only_while_nothing_was_set()
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers screen = AirWallpapers.open(false);
        assertEquals("nothing set yet: the defaults", KqBackground.Background.pattern("khatam", 0.5, 1.0, 0.0),
                     screen.tile(AirWallpapers.TILE_FIRST_PATTERN));
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN);
        screen.pickIntensity(0.3);
        screen.pickScale(1.25);
        screen.pickBrightness(-0.06);
        // What the sliders show (the preview's entry) is what every tile carries.
        final KqBackground.Background shown = screen.written();
        final KqBackground.Background zellij = screen.tile(AirWallpapers.TILE_FIRST_PATTERN + 2);
        assertEquals(KqBackground.Background.pattern("zellij", shown.intensity, shown.scale, shown.brightness), zellij);
        screen.pickTile(AirWallpapers.TILE_GRADIENT);
        assertEquals(shown.brightness, screen.chosen().brightness, 0);
        screen.pickTile(AirWallpapers.TILE_NONE);
        assertEquals("None keeps what was carried", KqBackground.Background.pattern("dots", shown.intensity,
                                                                                    shown.scale,
                                                                                    screen.tile(1).brightness),
                     screen.tile(AirWallpapers.TILE_FIRST_PATTERN + 3));
        screen.cancel();
        assertEquals("Cancel: the defaults again", KqBackground.Background.pattern("dots", 0.5, 1.0, 0.0),
                     screen.tile(AirWallpapers.TILE_FIRST_PATTERN + 3));
    }

    @Test
    public void cancel_back_and_the_app_going_to_the_background_write_nothing() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"background\":{\"kind\":\"pattern\",\"pattern\":\"lines\"}}");
        final String stored = row.json;
        final int writes = row.writes;
        final AirWallpapers screen = AirWallpapers.open(false);
        final KqBackground.Background opening = screen.written();
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("aurora"));
        screen.pickBrightness(0.2);
        assertTrue(screen.changed());
        screen.cancel();
        assertFalse(screen.changed());
        assertEquals(opening, screen.written());
        assertEquals(opening, screen.chosen());
        assertEquals(stored, row.json);
        assertEquals(writes, row.writes);

        // Back finishes the screen with nothing written; the app going to the background is Cancel, the screen stays.
        final String activity = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue(activity.contains("if (!isChangingConfigurations() && model.changed())"));
        assertTrue(activity.contains("model.cancel();"));
        assertFalse("Back is the screen's own: nothing overrides it", activity.contains("onBackPressed"));
        assertTrue("Cancel at the start, Apply at the end", activity.contains(
                "bar.addView(AirScreenKit.buttonRow(this, cancel, apply), AirScreenKit.matchWidth());"));
        assertTrue("from the first change on; a wallpaper warns, it never holds Apply",
                   activity.contains("bar.setVisibility(model.changed() ? View.VISIBLE : View.GONE);"));
        assertFalse(activity.contains("setEnabled("));
    }

    // ---- the fit ----

    @Test
    public void the_fit_moves_at_a_choice_names_its_side_and_set_back_keeps_the_persons_value() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"theme\":\"contrast\"}");
        final AirWallpapers screen = AirWallpapers.open(false);
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("honeycomb"));
        screen.pickIntensity(1.0);
        screen.pickBrightness(0.2);
        // The vectors "fit_both": Contrast with the dark side, Honeycomb at intensity 1 and +0.2 moves to 0.04.
        assertEquals(KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.2), screen.chosen());
        assertEquals("the preview draws what Apply writes",
                     KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.04), screen.written());
        assertEquals(1, screen.moved().size());
        assertEquals(KqBackground.SETTING_BRIGHTNESS, screen.moved().get(0).setting);
        assertEquals(Collections.singletonList("light"), screen.moved().get(0).sides);
        assertTrue(screen.canSetBack());
        assertTrue("it stands apart now", screen.blends().isEmpty());
        final Context en = english();
        assertEquals("Brightness moved to +4% so messages stand out in the light theme",
                     AirWallpapers.movedLine(en, screen.moved().get(0)));
        // The tiles and the next tile take what the sliders show, the value the fit moved (parity with iOS and the
        // desktop, 06.12.2026): the ground of every tile is Contrast's moved by +4 %, not +20 %.
        final int[] contrast = KqDerive.themePalette("contrast", "light").colors;
        for (final int tile : new int[]{AirWallpapers.TILE_GRADIENT, AirWallpapers.TILE_RADIAL,
                                        AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("zellij")})
        {
            assertEquals(0.04, screen.tile(tile).brightness, 0);
            KqBackgroundTest.assertNear("the ground of tile " + tile, KqDerive.parse("#f3f5f9"),
                                        KqWallpaper.groundOf(screen.tile(tile), contrast), 1);
        }
        assertEquals(1.0, screen.tile(AirWallpapers.TILE_FIRST_PATTERN).intensity, 0);

        screen.setBack();
        assertEquals("Set back: the person's value", KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.2),
                     screen.written());
        assertEquals("and the tiles take it", 0.2, screen.tile(AirWallpapers.TILE_GRADIENT).brightness, 0);
        assertTrue(screen.moved().isEmpty());
        assertFalse(screen.canSetBack());
        assertEquals(Collections.singletonList("light"), screen.blends());
        assertEquals("Messages blend into the background in the light theme", AirWallpapers.blendsLine(en,
                                                                                                    screen.blends()));
        assertTrue(screen.apply());
        assertEquals(0.2, new JSONObject(row.json).getJSONObject("background").getDouble("brightness"), 0);

        // Opening the screen fits nothing: the entry as written, with the warning of its side, and no bar.
        final AirWallpapers again = AirWallpapers.open(false);
        assertEquals(KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.2), again.written());
        assertTrue(again.moved().isEmpty());
        assertEquals(Collections.singletonList("light"), again.blends());
        assertFalse(again.changed());
        // A choice fits again: both settings say their lines in order, the brightness first.
        again.pickIntensity(1.0);
        assertEquals(0.04, again.written().brightness, 0);
        // The black side is said as the dark theme; a warning of both sides is the warning without a side.
        final KqBackground.Moved black = new KqBackground.Moved(KqBackground.SETTING_INTENSITY, 0.5, 0.4,
                                                                Collections.singletonList("black"));
        assertEquals("Intensity moved to 40% so messages stand out in the dark theme",
                     AirWallpapers.movedLine(en, black));
        assertEquals("Messages blend into the background",
                     AirWallpapers.blendsLine(en, Arrays.asList("light", "dark")));
        assertEquals("Яркость: +4 %, чтобы сообщения не сливались с фоном в светлой теме".replace(" %", " %"),
                     AirWallpapers.movedLine(words("values-ru", new Locale("ru")), new KqBackground.Moved(
                             KqBackground.SETTING_BRIGHTNESS, 0.2, 0.04, Collections.singletonList("light"))));
    }

    @Test
    public void the_fit_of_the_screen_is_that_of_both_sides_in_force()
    {
        // Black on: the night side in force is black, and the fit of the screen is fit_both on light and black.
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"dark\",\"black\":true}");
        final AirWallpapers screen = AirWallpapers.open(true);
        assertEquals(AppearanceDocument.VARIANT_BLACK, screen.darkVariant);
        assertEquals(Arrays.asList("light", "black"), new java.util.ArrayList<>(screen.palettes().keySet()));
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("dunes"));
        screen.pickIntensity(1.0);
        screen.pickBrightness(0.2);
        // The vectors: Air with black, Dunes at intensity 1 and +0.2 moves the brightness to 0 on both sides.
        assertEquals(KqBackground.Background.pattern("dunes", 1.0, 1.0, 0.0), screen.written());
        assertEquals(Arrays.asList("light", "black"), screen.moved().get(0).sides);
        assertEquals("Brightness moved to 0% so messages stand out", AirWallpapers.movedLine(english(),
                                                                                           screen.moved().get(0)));
        // The conversation draws the entry as written: nothing fits it there.
        final String wallpaper = BubbleTokens.read(JAVA + "KqWallpaper.java");
        assertFalse(wallpaper.contains("fit("));
        assertFalse(wallpaper.contains("fitBoth("));
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String source = BubbleTokens.read(JAVA + fragment);
            assertTrue(fragment, source.contains("        KqWallpaper.under(view);\n"));
            assertTrue(fragment + " draws a wallpaper applied while it was away",
                       source.contains("            KqWallpaper.under(getView());\n"));
        }
    }

    // ---- the sliders ----

    @Test
    public void the_sliders_step_by_backgrounds_steps_and_say_whole_percents()
    {
        assertTrue(Arrays.equals(new double[]{0.0, 1.0, 0.05},
                                 AirWallpaperActivity.rangeOf(KqBackground.SETTING_INTENSITY)));
        assertTrue(Arrays.equals(new double[]{0.75, 1.5, 0.05}, AirWallpaperActivity.rangeOf(KqBackground.KEY_SCALE)));
        assertTrue(Arrays.equals(new double[]{-0.2, 0.2, 0.02},
                                 AirWallpaperActivity.rangeOf(KqBackground.SETTING_BRIGHTNESS)));
        final Context en = english();
        assertEquals("35%", AirWallpapers.number(en, KqBackground.SETTING_INTENSITY, 0.35));
        assertEquals("100%", AirWallpapers.number(en, KqBackground.KEY_SCALE, 1.0));
        assertEquals("+4%", AirWallpapers.number(en, KqBackground.SETTING_BRIGHTNESS, 0.04));
        assertEquals("0%", AirWallpapers.number(en, KqBackground.SETTING_BRIGHTNESS, 0.0));
        assertEquals("-20%", AirWallpapers.number(en, KqBackground.SETTING_BRIGHTNESS, -0.2));
        final String arabic = AirWallpapers.number(words("values-ar", new Locale("ar")),
                                                   KqBackground.SETTING_INTENSITY, 0.35);
        assertTrue("the digits of the app's language: " + arabic, arabic.contains("٣٥"));
        final String screen = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue(screen.contains("final String text = AirWallpapers.number(this, setting, range[0] + "
                                   + "slider.getProgress() * range[2]);"));
        assertTrue("the sliders show what the preview draws", screen.contains(
                "final KqBackground.Background shown = model.written();"));
        assertTrue("and follow what the fit moved after a choice", screen.contains(
                "final int shown = progressOf(slider.getKey(), model.written());"));
        assertTrue(screen.contains("            if (slider.getValue().getProgress() != shown)\n            {\n"
                                   + "                slider.getValue().setProgress(shown);"));
        assertEquals("+4 % is the 12th step of Brightness", 12, AirWallpaperActivity.progressOf(
                KqBackground.SETTING_BRIGHTNESS, KqBackground.Background.pattern("honeycomb", 1.0, 1.0, 0.04)));
        assertEquals(20, AirWallpaperActivity.progressOf(KqBackground.SETTING_INTENSITY,
                                                         KqBackground.Background.pattern("dots", 1.0, 1.0, 0)));
        assertTrue("a pattern: Intensity, Scale, Brightness", Arrays.equals(
                new String[]{"intensity", "scale", "brightness"},
                AirWallpapers.settingsOf(KqBackground.Background.pattern("dots", 0.5, 1, 0))));
        assertTrue("a gradient: Brightness", Arrays.equals(new String[]{"brightness"},
                AirWallpapers.settingsOf(KqBackground.Background.gradient(KqBackground.LINEAR, 0))));
        assertEquals(0, AirWallpapers.settingsOf(KqBackground.Background.none()).length);
    }

    // ---- the screen, in its source ----

    @Test
    public void the_screen_is_wired_as_the_contract_says()
    {
        final String screen = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue("the preview of the text settings", screen.contains("ground.addView(new AirTextPreview(this),"));
        assertTrue("over what Apply writes", screen.contains("onWallpaper(preview, model.written());"));
        assertTrue("one Set back, on the first line", screen.contains("            if (first)\n            {\n"
                                                                      + "                final TextView setBack"));
        assertTrue(screen.contains("setBack.setOnClickListener(v -> changed(model::setBack));"));
        assertTrue(screen.contains("warning.setText(AirWallpapers.blendsLine(this, model.blends()));"));
        assertTrue("the tiles in order", screen.contains("for (int i = 0; i < AirWallpapers.tileCount(); i++)"));
        assertTrue("the tile chosen is said selected", screen.contains("tile.setSelected(marked);"));
        assertTrue("each tile drawn as a tap makes it", screen.contains("model.tile(i), i == chosen,"));
        assertTrue("the tiles mirror with the screen",
                   screen.contains("final int start = rtl ? width - x - cell : x;"));
    }

    // ---- Restore ----

    @Test
    public void restore_removes_background_and_chats() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"future\":true,"
                + "\"background\":{\"kind\":\"pattern\",\"pattern\":\"zellij\",\"intensity\":0.8},"
                + "\"chats\":{\"A1B2\":{\"kind\":\"none\"}}}");
        assertEquals(KqBackground.PATTERN, ProfileAppearance.background().kind);
        ProfileAppearance.restoreDefaults();
        final JSONObject written = new JSONObject(row.json);
        assertFalse(written.has("background"));
        assertFalse(written.has("chats"));
        assertTrue("a key this version does not know stays", written.getBoolean("future"));
        assertEquals(KqBackground.Background.none(), ProfileAppearance.background());
    }

    // ---- the words ----

    private static final String[] WORDS = {
            "air_wallpaper_title", "air_wallpaper_none", "air_wallpaper_gradient", "air_wallpaper_radial",
            "air_wallpaper_intensity", "air_wallpaper_scale", "air_wallpaper_brightness", "air_wallpaper_moved",
            "air_wallpaper_moved_light", "air_wallpaper_moved_dark", "air_wallpaper_blends_light",
            "air_wallpaper_blends_dark", "air_wallpaper_set_back", "air_wallpaper_solid", "air_colours_blends"};

    @Test
    public void the_words_of_part_1_are_in_the_four_languages_as_the_contract_writes_them()
    {
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final Map<String, String> strings = strings(folder);
            for (final String name : WORDS)
            {
                assertTrue(folder + " " + name, strings.containsKey(name));
            }
            for (final String moved : new String[]{"air_wallpaper_moved", "air_wallpaper_moved_light",
                                                   "air_wallpaper_moved_dark"})
            {
                assertTrue(folder + " " + moved, strings.get(moved).contains("%1$s")
                                                 && strings.get(moved).contains("%2$s"));
            }
        }
        final Map<String, String> en = strings("values");
        assertEquals("Chat wallpaper", en.get("air_wallpaper_title"));
        assertEquals("%1$s moved to %2$s so messages stand out", en.get("air_wallpaper_moved"));
        assertEquals("Set back", en.get("air_wallpaper_set_back"));
        assertEquals("Messages blend into the background in the dark theme", en.get("air_wallpaper_blends_dark"));
        final Map<String, String> ru = strings("values-ru");
        assertEquals("Обои чата", ru.get("air_wallpaper_title"));
        assertEquals("Насыщенность", ru.get("air_wallpaper_intensity"));
        assertEquals("%1$s: %2$s, чтобы сообщения не сливались с фоном в тёмной теме", ru.get("air_wallpaper_moved_dark"));
        assertEquals("خلفية الدردشة", strings("values-ar").get("air_wallpaper_title"));
        assertEquals("%1$s 已调整为 %2$s，使消息更清晰", strings("values-zh-rCN").get("air_wallpaper_moved"));
        final List<String> missing = new java.util.ArrayList<>();
        for (final String name : WORDS)
        {
            try
            {
                assertNotNull(R.string.class.getField(name));
            }
            catch (NoSuchFieldException e)
            {
                missing.add(name);
            }
        }
        assertTrue(missing.toString(), missing.isEmpty());
    }
}
