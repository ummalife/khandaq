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
 * <p>
 * Part 2 (design/DESIGN.md "A wallpaper for one chat, in detail"): a chat's conversation draws its own entry, another
 * chat the wallpaper of every chat; Apply on a chat's screen writes only that chat's entry; Reset for this chat takes
 * it away at once; a removed contact and a deleted or left group take theirs, clearing a history keeps it; the
 * dossier's row; a swatch writes both sides, Other colour one; a solid colour that blends warns by side with its Fix;
 * aurora starts at 0.4; the menu's Wallpaper, not in Saved messages.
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
                "themeCards(context),\n"
                + "                                        AirScreenKit.plateOf(context, blackRow(context), "
                + "coloursRow(context),\n"
                + "                                                             wallpaperRow(context)));"));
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
        // Part 3: a photo says Your photo; one without its file comes here as none (ProfileAppearance), so None.
        assertEquals("Your photo",
                     AirWallpapers.value(en, KqBackground.Background.photo("0123456789abcdef", 0, 0.35, 0)));
        assertEquals("Соты", AirWallpapers.value(words("values-ru", new Locale("ru")),
                                                 KqBackground.Background.pattern("honeycomb", 0.5, 1, 0)));
        // A solid or a photo marks no tile of the twelve (each has its own on the screens that offer it).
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
        assertEquals("the twelve and Your photo last", 13, screen.tileCount());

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
        // The taps of the vectors: the solid tile with no colour of its own, and with the one the screen shows.
        final String[][] taps = {{"none", null, null}, {"gradient", "linear", null}, {"gradient", "radial", null},
                                 {"pattern", null, "khatam"}, {"pattern", null, "aurora"}, {"solid", null, null},
                                 {"solid", null, null}};
        final String[][] colours = {null, null, null, null, null, null, {"#f4e9dc", "#1e2622"}};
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
                                                                            taps[i][2], colours[i])));
            }
            checked++;
        }
        assertEquals(7, checked);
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
                                        KqWallpaper.groundOf(screen.tile(tile), contrast, "light"), 1);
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
            assertTrue(fragment, source.contains("        KqWallpaper.under(view, wallpaper_key());\n"));
            assertTrue(fragment + " draws a wallpaper applied while it was away",
                       source.contains("            KqWallpaper.under(getView(), wallpaper_key());\n"));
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
                "final int shown = progressOf(slider.getKey(), model.written(), model.sideInForce());"));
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
        assertTrue(screen.contains("setBack.setOnClickListener(v -> changed(KEY_SET_BACK, model::setBack, "
                                   + "this::chosenKey));"));
        assertTrue(screen.contains("warning.setText(AirWallpapers.blendsLine(this, model.blends()));"));
        assertTrue("the tiles in order", screen.contains("for (int i = 0; i < model.tileCount(); i++)"));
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

    // ---- part 2: a wallpaper for one chat ----

    private static final String KEY = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String OTHER = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB";
    private static final String GROUP = "5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C5C01";
    private static final String DOTS = "{\"kind\":\"pattern\",\"pattern\":\"dots\"}";

    private static JSONObject chats(final ProfileAppearanceTest.Row row) throws Exception
    {
        return new JSONObject(row.json).optJSONObject("chats");
    }

    @Test
    public void a_chats_conversation_draws_its_own_entry_and_another_chat_the_wallpaper_of_every_chat()
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":" + DOTS + ",\"chats\":{\""
             + KEY.toLowerCase(Locale.ROOT) + "\":{\"kind\":\"pattern\",\"pattern\":\"zellij\",\"intensity\":0.3},\""
             + GROUP.toLowerCase(Locale.ROOT) + "\":{\"kind\":\"solid\",\"colour\":{\"light\":\"#f4e9dc\","
             + "\"dark\":\"#1e2622\"}}}}");
        final KqBackground.Background zellij = KqBackground.Background.pattern("zellij", 0.3, 1.0, 0.0);
        final KqBackground.Background dots = KqBackground.Background.pattern("dots", 0.5, 1.0, 0.0);
        assertEquals("its own entry, the key matched in any case", zellij,
                     ProfileAppearance.chatBackground(KEY).background);
        assertEquals(KqBackground.SCOPE_CHAT, ProfileAppearance.chatBackground(KEY).scope);
        assertEquals("another chat: the wallpaper of every chat", dots,
                     ProfileAppearance.chatBackground(OTHER).background);
        assertEquals(KqBackground.SCOPE_ALL, ProfileAppearance.chatBackground(OTHER).scope);
        assertEquals("no key (Saved messages): every chat's", dots, ProfileAppearance.chatBackground(null).background);

        // What each log lays under it: the chat's own pattern, the other's every chat's; a group's solid colour in the
        // colour of the side drawn, a plain ground.
        final int[] light = KqDerive.themePalette("air", "light").colors;
        final android.view.View mine = new android.view.View(ApplicationProvider.getApplicationContext());
        KqWallpaper.lay(mine, ProfileAppearance.chatBackground(KEY).background, light, "light", 2f);
        assertEquals(zellij, ((KqWallpaper) mine.getBackground()).background);
        final android.view.View theirs = new android.view.View(ApplicationProvider.getApplicationContext());
        KqWallpaper.lay(theirs, ProfileAppearance.chatBackground(OTHER).background, light, "light", 2f);
        assertEquals(dots, ((KqWallpaper) theirs.getBackground()).background);
        final android.view.View group = new android.view.View(ApplicationProvider.getApplicationContext());
        KqWallpaper.lay(group, ProfileAppearance.chatBackground(GROUP).background, light, "light", 2f);
        assertEquals(KqDerive.parse("#f4e9dc"),
                     ((android.graphics.drawable.ColorDrawable) group.getBackground()).getColor());
        KqWallpaper.lay(group, ProfileAppearance.chatBackground(GROUP).background,
                        KqDerive.themePalette("air", "dark").colors, "dark", 2f);
        assertEquals(KqDerive.parse("#1e2622"),
                     ((android.graphics.drawable.ColorDrawable) group.getBackground()).getColor());

        // The conversations ask with their chat's key: a person's public key, a group's chat id; Saved messages none.
        final String wallpaper = BubbleTokens.read(JAVA + "KqWallpaper.java");
        assertTrue(wallpaper.contains("final KqBackground.Background background = "
                                      + "ProfileAppearance.chatBackground(chatKey).background;"));
        assertTrue(wallpaper.contains("lay(log, background, palette, side, density);"));
        assertTrue(BubbleTokens.read(JAVA + "MessageListFragment.java").contains(
                "return AirWallpapers.personChat(host instanceof MessageListActivity"));
        assertTrue(BubbleTokens.read(JAVA + "GroupMessageListFragment.java").contains(
                "return AirWallpapers.groupChat(host instanceof GroupMessageListActivity"));
        assertEquals(KEY, AirWallpapers.personChat(KEY.toLowerCase(Locale.ROOT)));
        assertEquals(null, AirWallpapers.personChat(FavoritesChatHelper.CHAT_ID));
        assertEquals(null, AirWallpapers.personChat(""));
        assertEquals(GROUP, AirWallpapers.groupChat(GROUP.toLowerCase(Locale.ROOT)));
        assertEquals(null, AirWallpapers.groupChat("-1"));
    }

    @Test
    public void apply_on_a_chats_screen_writes_only_that_chats_entry_under_the_upper_case_key() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":" + DOTS + ",\"chats\":{\""
                + KEY.toLowerCase(Locale.ROOT) + "\":{\"kind\":\"pattern\",\"pattern\":\"dots\",\"later\":1},\""
                + OTHER + "\":{\"kind\":\"none\"}}}");
        final int writes = row.writes;
        final AirWallpapers screen = AirWallpapers.openChat(KEY, false);
        assertEquals(KEY, screen.chatKey);
        assertTrue("the chat has its own entry", screen.canReset());
        assertEquals("a chat's screen has Solid colour after the patterns, then Your photo", 14, screen.tileCount());
        assertEquals(AirWallpapers.TILE_SOLID, AirWallpapers.TILE_FIRST_PATTERN + 9);
        assertEquals("Solid colour", AirWallpapers.tileName(english(), AirWallpapers.TILE_SOLID));
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("zellij"));
        assertEquals("nothing written before Apply", writes, row.writes);
        assertTrue(screen.apply());
        assertEquals(writes + 1, row.writes);
        final JSONObject written = new JSONObject(row.json);
        assertEquals("the wallpaper of every chat stays", "dots", written.getJSONObject("background")
                                                                       .getString("pattern"));
        final JSONObject chats = written.getJSONObject("chats");
        assertFalse("the other spelling is gone", chats.has(KEY.toLowerCase(Locale.ROOT)));
        final JSONObject entry = chats.getJSONObject(KEY);
        assertEquals("zellij", entry.getString("pattern"));
        assertEquals("the entry's key this version does not know stays", 1, entry.getInt("later"));
        assertEquals("another chat's entry stays", "none", chats.getJSONObject(OTHER).getString("kind"));
        assertEquals(2, chats.length());

        // The screen of every chat writes background and never touches chats.
        final String before = chats.toString();
        final AirWallpapers every = AirWallpapers.open(false);
        assertFalse(every.canReset());
        assertEquals(13, every.tileCount());
        every.pickTile(AirWallpapers.TILE_RADIAL);
        assertTrue(every.apply());
        assertEquals(before, chats(row).toString());
        assertEquals("radial", new JSONObject(row.json).getJSONObject("background").getString("gradient"));
    }

    @Test
    public void reset_for_this_chat_removes_it_at_once_and_the_screen_shows_the_wallpaper_of_every_chat()
            throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":" + DOTS + ",\"chats\":{\""
                + KEY.toLowerCase(Locale.ROOT) + "\":{\"kind\":\"none\"},\"" + KEY
                + "\":{\"kind\":\"gradient\"},\"" + OTHER + "\":{\"kind\":\"none\"}}}");
        final AirWallpapers screen = AirWallpapers.openChat(KEY, false);
        assertEquals("the chat's screen opens on what it draws",
                     KqBackground.Background.none(), screen.written());
        assertTrue(screen.canReset());
        screen.pickTile(AirWallpapers.TILE_FIRST_PATTERN);
        final int writes = row.writes;
        assertTrue(screen.reset());
        assertEquals("at once, without a question or Apply", writes + 1, row.writes);
        final JSONObject chats = chats(row);
        assertFalse("every spelling goes", chats.has(KEY) || chats.has(KEY.toLowerCase(Locale.ROOT)));
        assertTrue("another chat's stays", chats.has(OTHER));
        assertEquals("the screen stays, on the wallpaper of every chat",
                     KqBackground.Background.pattern("dots", 0.5, 1.0, 0.0), screen.written());
        assertFalse("the bar goes", screen.changed());
        assertFalse("Reset for this chat goes", screen.canReset());
        assertEquals(KqBackground.SCOPE_ALL, ProfileAppearance.chatBackground(KEY).scope);
        assertFalse("nothing more to reset", screen.reset());

        // A chat without an entry opens on the wallpaper of every chat, without Reset for this chat.
        final AirWallpapers again = AirWallpapers.openChat(KEY, false);
        assertFalse(again.canReset());
        assertEquals(KqBackground.Background.pattern("dots", 0.5, 1.0, 0.0), again.written());

        final String screenSource = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue("plain, at the bottom while the chat has its own",
                   screenSource.contains("if (model.canReset())"));
        assertTrue(screenSource.contains(
                "AirScreenKit.button(this, getString(R.string.air_wallpaper_reset_chat), false);"));
        assertTrue(screenSource.contains("reset.setOnClickListener(v -> changed(KEY_RESET, model::reset, "
                                         + "this::chosenKey));"));
        assertTrue("titled with the chat's name", screenSource.contains("actionBar.setTitle(name);"));
    }

    @Test
    public void a_removed_contact_or_a_deleted_group_takes_its_entry_and_clearing_a_history_keeps_it()
            throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"chats\":{\"" + KEY.toLowerCase(Locale.ROOT)
                + "\":{\"kind\":\"none\"},\"" + OTHER + "\":{\"kind\":\"gradient\"},\""
                + GROUP.toLowerCase(Locale.ROOT) + "\":{\"kind\":\"pattern\",\"pattern\":\"arcs\"}}}");
        final com.zoffcc.applications.sorm.InMemoryOrma db = new com.zoffcc.applications.sorm.InMemoryOrma();
        TrifaToxService.orma = db;
        try
        {
            // Clearing a history keeps the chat's wallpaper.
            FriendHistory.clearHere(OTHER);
            assertTrue(chats(row).has(OTHER));
            // The contact goes the way every removal takes it (FriendListHolder.delete_friend_now, the dossier's).
            HelperFriend.delete_friend(KEY);
            assertFalse("a removed contact takes its entry, in any spelling",
                        chats(row).has(KEY.toLowerCase(Locale.ROOT)));
            assertTrue(chats(row).has(OTHER));
            // The group goes the way its menu deletes it (GroupListHolder.delete_group_now).
            HelperGroup.delete_group(GROUP.toLowerCase(Locale.ROOT));
            assertFalse("a deleted group takes its entry", chats(row).has(GROUP.toLowerCase(Locale.ROOT)));
            assertTrue(chats(row).has(OTHER));
        }
        finally
        {
            TrifaToxService.orma = null;
        }
        // Leaving a group takes it too, before toxcore is asked anything.
        final String leave = ChatPinsTest.body(BubbleTokens.read(JAVA + "GroupListHolder.java"),
                                               "static void leave_group(final String group_identifier)");
        final int gone = leave.indexOf("ProfileAppearance.chatGone(group_identifier);");
        assertTrue(gone > 0 && gone < leave.indexOf("tox_group_by_groupid__wrapper"));
        // Clearing a history (a person's, a group's) never reaches the wallpaper.
        for (final String clear : new String[]{"FriendHistory.java", "AirGroupDossierActivity.java"})
        {
            assertFalse(clear + " keeps the wallpaper",
                        BubbleTokens.read(JAVA + clear).contains("ProfileAppearance.chatGone"));
        }
    }

    @Test
    public void the_dossiers_row_says_the_chats_wallpaper_or_same_as_all_chats()
    {
        final Context en = english();
        assertEquals("Same as all chats", AirWallpapers.dossierValue(en, new KqBackground.Resolved(
                KqBackground.SCOPE_ALL, KqBackground.Background.pattern("dots", 0.5, 1, 0))));
        assertEquals("Honeycomb", AirWallpapers.dossierValue(en, new KqBackground.Resolved(
                KqBackground.SCOPE_CHAT, KqBackground.Background.pattern("honeycomb", 0.5, 1, 0))));
        assertEquals("None", AirWallpapers.dossierValue(en, new KqBackground.Resolved(
                KqBackground.SCOPE_CHAT, KqBackground.Background.none())));
        assertEquals("Solid colour", AirWallpapers.dossierValue(en, new KqBackground.Resolved(
                KqBackground.SCOPE_CHAT, KqBackground.Background.solid("#f4e9dc", "#1e2622", 0))));
        assertEquals("Как у всех чатов", AirWallpapers.dossierValue(words("values-ru", new Locale("ru")),
                new KqBackground.Resolved(KqBackground.SCOPE_ALL, KqBackground.Background.none())));

        // A person's dossier: the row under Notifications, before the key (the profile page of the redesign v2, C08);
        // a group's: a plate of its own under Notifications.
        final String layout = BubbleTokens.read("src/main/res/layout/air_dossier.xml");
        final int mute = layout.indexOf("android:id=\"@+id/air_dossier_mute_row\"");
        final int row = layout.indexOf("android:id=\"@+id/air_dossier_wallpaper_row\"");
        assertTrue(mute > 0 && row > mute && row < layout.indexOf("@string/air_dossier_key_title"));
        assertTrue(layout.contains("android:text=\"@string/air_wallpaper_chat\""));
        final String dossier = BubbleTokens.read(JAVA + "AirDossier.java");
        assertTrue(dossier.contains("wallpaper.setText(content.wallpaper);"));
        assertTrue(dossier.contains("wallpaperRow.setOnClickListener(v -> listener.onDossierWallpaper());"));
        final String panel = BubbleTokens.read(JAVA + "AirChatPanel.java");
        assertTrue(panel.contains(
                "AirWallpapers.dossierValue(activity, ProfileAppearance.chatBackground(publicKey)));"));
        assertTrue(panel.contains("activity.startActivity(AirWallpaperActivity.forChat(activity, key,"));
        final String group = BubbleTokens.read(JAVA + "AirGroupDossierActivity.java");
        final int notifications = group.indexOf("AirScreenKit.plateOf(this, mute), muteNote);");
        final int plate = group.indexOf("wallpaperSection = AirScreenKit.addSection(column, null, null, "
                                        + "AirScreenKit.plateOf(this, wallpaper));");
        assertTrue(notifications > 0 && plate > notifications
                   && plate < group.indexOf("historyPlate = AirScreenKit.plate(this);"));
        assertTrue(group.contains(
                "wallpaperRow.setValue(AirWallpapers.dossierValue(this, ProfileAppearance.chatBackground("));
    }

    @Test
    public void the_chats_menu_has_wallpaper_after_the_filters_and_saved_messages_has_none()
    {
        for (final String[] menu : new String[][]{{"menu_chat_header.xml", "action_chat_filter_voice",
                                                   "action_chat_wallpaper"},
                                                  {"menu_group_chat_header.xml", "action_group_filter_voice",
                                                   "action_group_wallpaper"}})
        {
            final String xml = BubbleTokens.read("src/main/res/menu/" + menu[0]);
            final int filter = xml.indexOf("@+id/" + menu[1]);
            final int item = xml.indexOf("@+id/" + menu[2]);
            assertTrue(menu[0], filter > 0 && item > filter);
            assertTrue(menu[0], xml.indexOf("@string/air_wallpaper_chat") > item);
        }
        final String person = BubbleTokens.read(JAVA + "MessageListActivity.java");
        assertTrue(person.contains("wallpaperItem.setVisible(AirWallpapers.personChat(get_friend_pubkey()) != null);"));
        assertTrue(person.contains("airPanel.openWallpaper();"));
        assertEquals("Saved messages has no wallpaper of its own", null,
                     AirWallpapers.personChat(FavoritesChatHelper.CHAT_ID));
    }

    @Test
    public void a_swatch_writes_both_sides_and_other_colour_the_side_in_force() throws Exception
    {
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers day = AirWallpapers.openChat(KEY, false);
        final int[][] swatches = AirWallpapers.groundSwatches();
        assertEquals("the tile shows the ground swatch at solid-hue, a sand",
                     KqBackground.Background.solid("#fdf1e8", "#110904", 0.0), day.tile(AirWallpapers.TILE_SOLID));
        day.pickTile(AirWallpapers.TILE_SOLID);
        assertEquals(AirWallpapers.TILE_SOLID, day.chosenTile());
        assertEquals("the sand is the swatch at hue 60", 2, day.chosenSwatch());
        assertTrue(Arrays.equals(new String[]{"brightness"}, AirWallpapers.settingsOf(day.written())));
        day.pickSwatch(7);
        assertEquals("a swatch: both sides", KqDerive.hex(swatches[7][0]), day.written().colour("light"));
        assertEquals(KqDerive.hex(swatches[7][1]), day.written().colour("dark"));
        assertEquals(7, day.chosenSwatch());
        day.pickBrightness(-0.04);
        // What the slider shows: -4 %, or what the fit moved it to.
        final double shown = day.written().brightness;
        day.pickOther(KqDerive.parse("#123456"));
        assertEquals("Other colour: the side in force", "#123456", day.written().colour("light"));
        assertEquals("the other side stays", KqDerive.hex(swatches[7][1]), day.written().colour("dark"));
        assertEquals("the brightness as the slider shows it", shown, day.chosen().brightness, 0);
        assertEquals("no swatch has both: Other colour is ringed", -1, day.chosenSwatch());
        assertEquals("Other colour opens on the side in force", KqDerive.parse("#123456"), day.otherStart());
        // The tile keeps the colour chosen on the screen; another tile and back finds it again.
        day.pickTile(AirWallpapers.TILE_NONE);
        assertEquals("#123456", day.tile(AirWallpapers.TILE_SOLID).colour("light"));
        day.pickTile(AirWallpapers.TILE_SOLID);
        assertTrue(day.apply());
        final JSONObject colour = chats(row).getJSONObject(KEY).getJSONObject("colour");
        assertEquals("a colour per side, always", "#123456", colour.getString("light"));
        assertEquals(KqDerive.hex(swatches[7][1]), colour.getString("dark"));

        // By night Other colour writes the night side.
        final AirWallpapers night = AirWallpapers.openChat(KEY, true);
        assertEquals("the chat's own solid colour on its tile", "#123456",
                     night.tile(AirWallpapers.TILE_SOLID).colour("light"));
        night.pickOther(KqDerive.parse("#204060"));
        assertEquals("#123456", night.written().colour("light"));
        assertEquals("#204060", night.written().colour("dark"));
        assertEquals(KqDerive.parse("#204060"), night.otherStart());

        final String screen = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue(screen.contains("flow.addView(AirFocusKeep.mark(AirColoursActivity.swatch(this, swatches[i][side], "
                                   + "chosen == i,"));
        assertTrue(screen.contains("AirColoursActivity.colourSheet("));
        assertTrue(screen.contains("picked -> changed(KEY_OTHER, () -> model.pickOther(picked)))),"));
    }

    @Test
    public void a_solid_colour_that_blends_warns_by_side_and_its_fix_sets_that_side()
    {
        // The vectors fit_both: Air, white on the light side blends there, its fix #f4f4f4 (warnings[].fix by side).
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers screen = AirWallpapers.openChat(KEY, false);
        screen.pickTile(AirWallpapers.TILE_SOLID);
        screen.pickOther(KqDerive.parse("#ffffff"));
        assertEquals(Collections.singletonList("light"), screen.blends());
        KqBackgroundTest.assertNear("the fix of the light side", KqDerive.parse("#f4f4f4"), screen.fixOf("light"), 1);
        assertEquals("nothing blends by night", null, screen.fixOf("dark"));
        final String dark = screen.written().colour("dark");
        screen.pickFix("light");
        assertTrue("fixed", screen.blends().isEmpty());
        assertEquals("the night side stays", dark, screen.written().colour("dark"));
        final String activity = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue("a line for each side that blends", activity.contains("for (final String side : model.blends())"));
        assertTrue(activity.contains("AirWallpapers.blendsLine(this, java.util.Collections.singletonList(side)),"));
        assertTrue(activity.contains("() -> changed(KEY_FIX + side, () -> model.pickFix(side), this::swatchKey),"));
    }

    @Test
    public void aurora_starts_at_its_own_default_and_the_brightness_carries_across_a_solid_colour()
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers screen = AirWallpapers.openChat(KEY, false);
        assertEquals(0.4, screen.tile(AirWallpapers.TILE_FIRST_PATTERN + KqBackground.indexOf("aurora")).intensity, 0);
        assertEquals(0.5, screen.tile(AirWallpapers.TILE_FIRST_PATTERN).intensity, 0);
        screen.pickTile(AirWallpapers.TILE_SOLID);
        screen.pickBrightness(-0.06);
        assertEquals(-0.06, screen.tile(AirWallpapers.TILE_GRADIENT).brightness, 0);
        assertEquals(-0.06, screen.tile(AirWallpapers.TILE_FIRST_PATTERN + 1).brightness, 0);
    }

    @Test
    public void the_words_of_part_2_are_in_the_four_languages()
    {
        final String[][] expected = {
                {"values", "Wallpaper", "Reset for this chat", "Same as all chats"},
                {"values-ru", "Обои", "Сбросить для этого чата", "Как у всех чатов"},
                {"values-ar", "الخلفية", "إعادة تعيين لهذه الدردشة", "مثل كل الدردشات"},
                {"values-zh-rCN", "壁纸", "重置此聊天", "与所有聊天相同"}};
        for (final String[] folder : expected)
        {
            final Map<String, String> strings = strings(folder[0]);
            assertEquals(folder[0], folder[1], strings.get("air_wallpaper_chat"));
            assertEquals(folder[0], folder[2], strings.get("air_wallpaper_reset_chat"));
            assertEquals(folder[0], folder[3], strings.get("air_wallpaper_same_as_all"));
        }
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

    /** KHANDAQ (redesign v2, C11): one card per slider, as the kit draws them; Apply in the accent with its check. */
    @Test
    public void each_slider_has_its_card_and_apply_is_the_kits_main_button()
    {
        final String screen = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirWallpaperActivity.java"));
        assertTrue(screen.contains("cards.addView(AirScreenKit.plateOf(this,row),params);"));
        assertTrue(screen.contains("finalAirGlyphButtonapply=AirScreenKit.accentButton(this,"
                                   + "getString(R.string.air_theme_apply),R.drawable.kq_ic_check);"));
        assertTrue(screen.contains("apply.setOnClickListener(v->apply());"));
        assertTrue("Cancel stays", screen.contains("cancel.setOnClickListener(v->barGoes(this::cancelChoice));"));
    }

    /**
     * KHANDAQ (redesign v2, C11 Wallpaper; DIFFS.md W1, main's decisions 17.12.2026): Your photo is the kit's row with
     * its glyph on a card of its own under the tiles, where it was the last tile; each slider has the kit's minus and
     * plus at its ends, pictures only.
     */
    @Test
    public void your_photo_is_a_row_and_the_sliders_have_minus_and_plus()
    {
        final String screen = ChatPinsTest.bare(BubbleTokens.read(JAVA + "AirWallpaperActivity.java"));
        final String tiles = ChatPinsTest.bare(ChatPinsTest.body(BubbleTokens.read(JAVA + "AirWallpaperActivity.java"),
                                                                 "private View tiles()"));
        assertTrue("no tile for the photo", tiles.contains("if(index==model.photoTile()){continue;}"));
        assertTrue(tiles.contains("both.addView(photoRow(model.name(this,model.photoTile()),"
                                  + "model.photoTile()==chosen),params);"));
        assertTrue(screen.contains("finalAirSettingRowrow=newAirSettingRow(this,name,held==null)"
                                   + ".icon(R.drawable.kq_ic_image);"));
        assertTrue(screen.contains("returnAirScreenKit.plateOf(this,row);"));
        assertTrue("minus, the slider, plus", screen.contains("track.addView(sliderEnd(R.drawable.kq_ic_minus));")
                   && screen.indexOf("track.addView(slider,sliderParams);")
                      > screen.indexOf("track.addView(sliderEnd(R.drawable.kq_ic_minus));")
                   && screen.indexOf("track.addView(sliderEnd(R.drawable.kq_ic_plus));")
                      > screen.indexOf("track.addView(slider,sliderParams);"));
        assertTrue("pictures only", screen.contains("end.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);"));
        assertTrue(screen.contains("getDimensionPixelSize(R.dimen.kq_size_icon_small);"));
    }
}
