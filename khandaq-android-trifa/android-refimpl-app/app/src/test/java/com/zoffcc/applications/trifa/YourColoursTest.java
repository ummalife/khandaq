package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.widget.ImageViewCompat;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): a person's colours on Android. Apply writes
 * `theme` custom and `custom` as the contract says, read back as the vectors "documents" read a document; a swatch
 * writes both sides and Other colour the side edited; Fix, Keep and Apply waiting on an unreadable colour; Cancel and
 * Back write nothing; the palette in force of the person's colours is the vectors' "custom" palette, and reaches the
 * roles drawn in code of a context that holds it, never a theme card. The app's resources are not loaded in the unit
 * tests: the screen's wiring is checked in its source, its words in the string files, and the screen is drawn from its
 * model in the fonts of the app (KHANDAQ_SHOTS, when set, is the folder the pictures go to); the emulator shows it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class YourColoursTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final Screens screens = new Screens();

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

    private static Map<String, String> seeds(final String... pairs)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2)
        {
            out.put(pairs[i], pairs[i + 1]);
        }
        return out;
    }

    private static AppearanceDocument.Theme resolved(final String json, final boolean systemDark)
    {
        final AppearanceDocument document = AppearanceDocument.read(json);
        assertNotNull(json, document);
        return document.theme(systemDark);
    }

    // ---- Apply writes the document of the contract ----

    @Test
    public void apply_writes_theme_custom_and_both_sides_read_back_as_the_vectors_read_a_document() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"dark\",\"theme\":\"rose\",\"black\":true}");
        final AirColours colours = AirColours.open(true);
        assertEquals("the base is the theme in force", "rose", colours.base);
        assertEquals("black edits the dark seeds on the black side", AppearanceDocument.VARIANT_BLACK,
                     colours.darkVariant);
        assertTrue("the side in force is edited first", colours.editingDark());
        assertFalse(colours.changed());
        final int writes = row.writes;
        colours.pickSwatch(KqDerive.SEED_OWN, 3);
        colours.pickOther(KqDerive.SEED_GROUND, KqDerive.parse("#101418"));
        assertTrue(colours.changed());
        assertEquals("nothing is written until Apply", writes, row.writes);
        assertTrue(colours.apply());
        assertEquals(writes + 1, row.writes);
        assertFalse("the bar goes", colours.changed());

        final JSONObject written = new JSONObject(row.json);
        assertEquals("custom", written.getString("theme"));
        final JSONObject custom = written.getJSONObject("custom");
        assertEquals("rose", custom.getString("base"));
        final int[] swatch = KqDerive.swatches(KqDerive.SEED_OWN)[3];
        assertEquals(KqDerive.hex(swatch[0]), custom.getJSONObject("light").getString("bubble-own"));
        assertEquals(1, custom.getJSONObject("light").length());
        assertEquals(KqDerive.hex(swatch[1]), custom.getJSONObject("dark").getString("bubble-own"));
        assertEquals("#101418", custom.getJSONObject("dark").getString("ground"));
        assertEquals(2, custom.getJSONObject("dark").length());
        for (final String seed : AppearanceDocument.CUSTOM_SEEDS)
        {
            assertFalse("no seeds at the top", custom.has(seed));
        }

        // Read back as derive.resolve reads it (the vectors "documents"): the base, the side, the seeds of that side.
        assertEquals(new AppearanceDocument.Theme("custom", "rose", "black",
                                                  seeds("bubble-own", KqDerive.hex(swatch[1]), "ground", "#101418")),
                     resolved(row.json, false));
        final JSONObject light = new JSONObject(row.json).put("mode", "light");
        assertEquals(new AppearanceDocument.Theme("custom", "rose", "light",
                                                  seeds("bubble-own", KqDerive.hex(swatch[0]))),
                     resolved(light.toString(), true));
        assertEquals("custom", ProfileAppearance.theme());
        assertEquals("rose", ProfileAppearance.paletteTheme());

        // Both sides are always written, empty ones too.
        final AirColours again = AirColours.open(true);
        again.reset();
        assertTrue(again.apply());
        final JSONObject reset = new JSONObject(row.json).getJSONObject("custom");
        assertEquals(0, reset.getJSONObject("light").length());
        assertEquals(0, reset.getJSONObject("dark").length());
        assertEquals("rose", reset.getString("base"));
    }

    @Test
    public void apply_keeps_what_a_newer_version_wrote_and_drops_the_seeds_at_the_top() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{\"base\":\"ink\",\"accent\":"
                + "\"#123456\",\"x-newer\":{\"a\":1},\"light\":{\"ground\":\"#FAFAFA\",\"x-side\":2},\"dark\":7}}");
        final AirColours colours = AirColours.open(false);
        assertEquals("ink", colours.base);
        assertEquals("the screen starts with the colours stored", seeds("ground", "#fafafa"), colours.light());
        assertEquals("a side that is no object reads the seeds at the top", seeds("accent", "#123456"),
                     colours.dark());
        colours.pickThemes(KqDerive.SEED_GROUND);
        assertTrue(colours.apply());
        final JSONObject custom = new JSONObject(row.json).getJSONObject("custom");
        assertEquals("ink", custom.getString("base"));
        assertFalse(custom.has("accent"));
        assertEquals(1, custom.getJSONObject("x-newer").getInt("a"));
        assertEquals(2, custom.getJSONObject("light").getInt("x-side"));
        assertFalse(custom.getJSONObject("light").has("ground"));
        assertEquals("#123456", custom.getJSONObject("dark").getString("accent"));
    }

    @Test
    public void the_screen_starts_with_the_colours_stored_only_over_their_base()
    {
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"sand\",\"custom\":{\"base\":\"ink\",\"light\":"
             + "{\"accent\":\"#2a6fdb\"},\"dark\":{}}}");
        final AirColours other = AirColours.open(false);
        assertEquals("sand", other.base);
        assertTrue(other.light().isEmpty());
        assertTrue(other.dark().isEmpty());
        ProfileAppearance.close();
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"ink\",\"custom\":{\"base\":\"ink\",\"light\":"
             + "{\"accent\":\"#2a6fdb\"},\"dark\":{}}}");
        final AirColours same = AirColours.open(false);
        assertEquals(seeds("accent", "#2a6fdb"), same.light());
        assertFalse("not yet the theme: no change until one is made", same.changed());
    }

    // ---- what a choice writes ----

    @Test
    public void a_swatch_writes_both_sides_other_colour_the_side_edited_and_themes_takes_both_out()
    {
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"emerald\"}");
        final AirColours colours = AirColours.open(false);
        assertEquals(AirColours.CHOSEN_THEMES, colours.chosen(KqDerive.SEED_OTHER));
        colours.pickSwatch(KqDerive.SEED_OTHER, 5);
        final int[] swatch = KqDerive.swatches(KqDerive.SEED_OTHER)[5];
        assertEquals(KqDerive.hex(swatch[0]), colours.light().get(KqDerive.SEED_OTHER));
        assertEquals(KqDerive.hex(swatch[1]), colours.dark().get(KqDerive.SEED_OTHER));
        assertEquals(5, colours.chosen(KqDerive.SEED_OTHER));
        colours.editDark(true);
        assertEquals("the ring on the swatch whose colour on that side is the seed", 5,
                     colours.chosen(KqDerive.SEED_OTHER));
        // The accent is one colour on both sides.
        colours.pickSwatch(KqDerive.SEED_ACCENT, 0);
        assertEquals(colours.light().get(KqDerive.SEED_ACCENT), colours.dark().get(KqDerive.SEED_ACCENT));

        colours.pickOther(KqDerive.SEED_OTHER, KqDerive.parse("#2b2b30"));
        assertEquals("#2b2b30", colours.dark().get(KqDerive.SEED_OTHER));
        assertEquals("the light side keeps its swatch", KqDerive.hex(swatch[0]), colours.light().get(KqDerive.SEED_OTHER));
        assertEquals(AirColours.CHOSEN_OTHER, colours.chosen(KqDerive.SEED_OTHER));
        colours.editDark(false);
        assertEquals(5, colours.chosen(KqDerive.SEED_OTHER));

        colours.pickThemes(KqDerive.SEED_OTHER);
        assertNull(colours.light().get(KqDerive.SEED_OTHER));
        assertNull(colours.dark().get(KqDerive.SEED_OTHER));
        assertEquals(AirColours.CHOSEN_THEMES, colours.chosen(KqDerive.SEED_OTHER));
        assertTrue(colours.anyColour());
        colours.reset();
        assertFalse("Reset colours: every group back to Theme's", colours.anyColour());
        assertEquals("Theme's is the base's own", KqDerive.themePalette("emerald", "light").get("chat-ground"),
                     colours.themes(KqDerive.SEED_GROUND));
    }

    // ---- the warnings, Fix, Keep and Apply waiting ----

    @Test
    public void an_unreadable_colour_has_fix_only_and_apply_waits_for_it() throws Exception
    {
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final int writes = row.writes;
        final AirColours colours = AirColours.open(false);
        colours.pickOther(KqDerive.SEED_OWN, KqDerive.parse("#777777"));
        assertTrue(colours.applyWaits());
        List<AirColours.Line> lines = colours.lines();
        assertEquals(1, lines.size());
        final AirColours.Line line = lines.get(0);
        assertEquals(KqDerive.UNREADABLE, line.first().code);
        assertFalse("only the light side has it", line.both());
        assertNull(line.dark);
        assertFalse("unreadable has no Keep", line.canKeep());
        assertFalse("its fix is not known yet", line.canFix());
        colours.keep(line);
        assertEquals("Keep cannot hide it", 1, colours.lines().size());
        assertFalse("Apply waits", colours.apply());
        assertEquals(writes, row.writes);

        // The fixes, worked out apart, come back to the colours they were asked for.
        final AirColours.Job job = colours.job();
        assertNotNull(job);
        job.run();
        assertTrue(colours.take(job));
        assertTrue(colours.fixesKnown());
        assertNull("nothing more to work out", colours.job());
        final AirColours.Line fixable = colours.lines().get(0);
        assertTrue(fixable.canFix());
        assertEquals("#ababab", KqDerive.hex(fixable.light.fix));
        colours.fix(fixable);
        assertEquals("#ababab", colours.light().get(KqDerive.SEED_OWN));
        assertFalse(colours.applyWaits());
        assertTrue(colours.lines().isEmpty());
        assertTrue(colours.apply());
        assertEquals(writes + 1, row.writes);
    }

    @Test
    public void a_warning_on_both_sides_is_one_line_fixed_per_side_and_kept_until_its_colour_changes()
    {
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final AirColours colours = AirColours.open(false);
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        colours.editDark(true);
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        final AirColours.Job job = colours.job();
        assertNotNull(job);
        job.run();
        // A job of colours changed since is not taken.
        colours.pickOther(KqDerive.SEED_GROUND, KqDerive.parse("#0c0f13"));
        assertFalse(colours.take(job));
        colours.pickThemes(KqDerive.SEED_GROUND);
        final AirColours.Job again = colours.job();
        assertNotNull(again);
        again.run();
        assertTrue(colours.take(again));

        final List<AirColours.Line> lines = colours.lines();
        assertEquals(1, lines.size());
        final AirColours.Line line = lines.get(0);
        assertTrue(line.both());
        assertEquals("accent-meaning", line.first().code);
        assertEquals("focus", line.light.against);
        assertTrue(line.canKeep());
        assertEquals(R.string.air_colours_accent_focus, AirColours.words(line.first()));
        assertFalse(colours.applyWaits());

        // Keep holds for both sides until that colour changes.
        colours.keep(line);
        assertTrue(colours.lines().isEmpty());
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a70dc"));
        final List<AirColours.Line> back = colours.lines();
        assertFalse("the dark side's colour changed: its warning is back", back.isEmpty());
        assertNull("the light side's stays kept", back.get(0).light);

        // Fix gives each side its own fix.
        colours.editDark(false);
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        colours.editDark(true);
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        final AirColours.Job third = colours.job();
        assertNotNull(third);
        third.run();
        assertTrue(colours.take(third));
        colours.cancel();
        assertTrue("Cancel puts back what the screen opened with", colours.light().isEmpty());
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        colours.editDark(false);
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        final AirColours.Job fourth = colours.job();
        assertNotNull(fourth);
        fourth.run();
        assertTrue(colours.take(fourth));
        final AirColours.Line both = colours.lines().get(0);
        assertTrue(both.both());
        colours.fix(both);
        assertEquals("#0272d9", colours.light().get(KqDerive.SEED_ACCENT));
        assertEquals("#0078c8", colours.dark().get(KqDerive.SEED_ACCENT));
    }

    @Test
    public void cancel_and_back_write_nothing() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{\"base\":\"sand\","
                + "\"light\":{\"accent\":\"#008474\"},\"dark\":{\"accent\":\"#008474\"}}}");
        final String stored = row.json;
        final int writes = row.writes;
        final AirColours colours = AirColours.open(false);
        colours.pickSwatch(KqDerive.SEED_GROUND, 2);
        colours.reset();
        assertTrue(colours.changed());
        colours.cancel();
        assertFalse(colours.changed());
        assertEquals(seeds("accent", "#008474"), colours.light());
        assertEquals(stored, row.json);
        assertEquals(writes, row.writes);

        // Back finishes the screen with nothing written; the app going to the background is Cancel, the screen stays.
        final String screen = BubbleTokens.read(JAVA + "AirColoursActivity.java");
        assertTrue(screen.contains("if (!isChangingConfigurations() && model.changed())"));
        assertTrue(screen.contains("model.cancel();"));
        assertFalse("Back is the screen's own: nothing overrides it", screen.contains("onBackPressed"));
    }

    // ---- the palette in force ----

    /** The person's colours of a vector as the document of a profile, on the side of the vector. */
    private static String documentOf(final JsonObject vector)
    {
        final String variant = vector.get("variant").getAsString();
        final String side = "light".equals(variant) ? "light" : "dark";
        return "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"mode\":\"" + side + "\",\"black\":"
               + "black".equals(variant) + ",\"custom\":{\"base\":\"" + vector.get("base").getAsString() + "\",\""
               + side + "\":" + vector.getAsJsonObject("custom") + "}}";
    }

    @Test
    public void the_palette_in_force_of_a_persons_colours_is_the_vectors() throws Exception
    {
        final JsonObject vectors = KqContrastTest.vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            ProfileAppearance.close();
            open(documentOf(vector));
            final boolean night = !"light".equals(vector.get("variant").getAsString());
            final int[] palette = ProfileAppearance.customInForce(night);
            assertNotNull(vector.toString(), palette);
            assertSame("derived once per choice and side", palette, ProfileAppearance.customInForce(night));
            for (final Map.Entry<String, JsonElement> role : vector.getAsJsonObject("palette").entrySet())
            {
                final int expected = KqDerive.parse(role.getValue().getAsString());
                final int made = palette[KqDerive.index(role.getKey())];
                final String what = vector.get("base") + " " + vector.get("variant") + " " + role.getKey();
                assertEquals(what, expected >>> 24, made >>> 24);
                for (final int shift : new int[]{16, 8, 0})
                {
                    assertTrue(what, Math.abs(((expected >> shift) & 0xff) - ((made >> shift) & 0xff)) <= tolerance);
                }
            }
            assertEquals("the base's overlay for the screens", vector.get("base").getAsString(),
                         ProfileAppearance.paletteTheme());
            checked++;
        }
        assertEquals(12, checked);

        // A theme previewed, an authored theme, and no profile: no colours of a person.
        ProfileAppearance.close();
        assertNull(ProfileAppearance.customInForce(false));
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{\"base\":\"sand\",\"light\":"
                + "{\"accent\":\"#008474\"},\"dark\":{}}}");
        assertNotNull(ProfileAppearance.customInForce(false));
        assertTrue(ProfileAppearance.previewTheme("sand"));
        assertNull("the base's card previews it without the person's colours", ProfileAppearance.customInForce(false));
        assertTrue(ProfileAppearance.cancelPreview());
        assertTrue(ProfileAppearance.previewTheme("ink"));
        assertTrue(ProfileAppearance.applyPreview());
        assertNull(ProfileAppearance.customInForce(false));
        final AppearanceDocument kept = AppearanceDocument.read(row.json);
        assertNotNull(kept);
        assertEquals("ink", kept.theme());
        assertEquals("custom stays when a theme is applied", "sand", kept.customBase());
    }

    /** A context that holds a person's colours, as a KqActivity does. */
    private static final class Holding extends ContextWrapper implements KqPalette.Holder
    {
        private final int[] palette;

        Holding(final Context base, final int[] palette)
        {
            super(base);
            this.palette = palette;
        }

        @Nullable
        @Override
        public int[] customPalette()
        {
            return palette;
        }
    }

    /**
     * Task 56, level 4: the palette in force takes the person's bars and screens of its side as derive.py lays them
     * (vectors app.custom), the roles of a bar with bars alone; screens that hold Apply it leaves out (the guard), and
     * there it is the palette of the other seeds, bars among them. The fit of a wallpaper derives from the same palette
     * and seeds.
     */
    @Test
    public void the_palette_in_force_takes_bars_and_screens_but_no_screens_that_hold_apply() throws Exception
    {
        assertEquals("the cases whose screens are drawn", 4, inForceOfTheAppVectors(true));
    }

    /**
     * Task 56, level 4: on Android 8 to 10 the palette in force takes no screens, since the inks of the layouts would
     * stay the base's on them; it takes the bars, which are drawn in code on every version.
     */
    @Test
    @Config(sdk = 29)
    public void before_android_11_the_palette_in_force_takes_the_bars_and_no_screens() throws Exception
    {
        assertEquals("the cases whose screens are drawn", 0, inForceOfTheAppVectors(false));
    }

    /**
     * Task 56: a person's bars and screens reach the palette in force from Your colours (level 5) and from a look
     * imported, whose Apply puts them in force, as AppBarsDeviceTest puts them on a device: the profile's look with
     * them as its own colours, the import's own remake taken. Your colours then opens with them, so Apply of what it
     * opened with keeps them, and Apply of none takes them out.
     */
    @Test
    public void a_look_imported_puts_bars_and_screens_in_force_and_your_colours_keeps_them()
    {
        open("{\"format\":\"khandaq-appearance\"}");
        assertTrue(ProfileAppearance.applyColours("air", seeds("bars", "#00675a", "screens", "#fff4e0"), seeds()));
        assertEquals("Your colours puts them in force (level 5)", KqDerive.parse("#00675a"), barInForce());
        assertEquals(KqDerive.parse("#fff4e0"), surfaceInForce());

        applyImported(seeds("bars", "#0a3537", "screens", "#fffcf7"), seeds());
        assertEquals(KqDerive.parse("#0a3537"), barInForce());
        assertEquals(KqDerive.parse("#fffcf7"), surfaceInForce());
        assertNull("the import's own remake taken", ProfileAppearance.takeRemake());

        final AirColours opened = AirColours.open(false);
        assertEquals("the screen opens with them", seeds("bars", "#0a3537", "screens", "#fffcf7"), opened.light());
        assertTrue(ProfileAppearance.applyColours("air", opened.light(), opened.dark()));
        assertEquals("kept by Your colours", KqDerive.parse("#0a3537"), barInForce());
        assertEquals(KqDerive.parse("#fffcf7"), surfaceInForce());

        assertTrue(ProfileAppearance.applyColours("air", seeds(), seeds()));
        assertNull("Apply of none takes them out", ProfileAppearance.barsInForce(false));
    }

    /** Task 56, level 4: on Android 9, as on a device of API 28, the bars of a look imported and not its screens. */
    @Test
    @Config(sdk = 28)
    public void on_android_9_a_look_imported_puts_its_bars_in_force_and_not_its_screens()
    {
        open("{\"format\":\"khandaq-appearance\"}");
        applyImported(seeds("bars", "#00675a", "screens", "#fff4e0"), seeds("bars", "#0a3537"));
        assertEquals(KqDerive.parse("#00675a"), barInForce());
        final KqDerive.Palette bars = KqDerive.derivePalette(KqDerive.Seeds.of("air", "light").with(
                KqDerive.colours(seeds("bars", "#00675a"), AppearanceDocument.ALL_SEEDS)), "light");
        assertTrue("the palette of the bars alone", java.util.Arrays.equals(bars.colors,
                                                                            ProfileAppearance.customInForce(false)));
        assertEquals(KqDerive.parse("#0a3537"),
                     ProfileAppearance.barsInForce(true)[KqDerive.barIndex(AirBars.BAR)]);
    }

    /** As AppBarsDeviceTest writes a person's colours over Air: Apply of the profile's look with them as its own. */
    private static void applyImported(final Map<String, String> light, final Map<String, String> dark)
    {
        final Map<String, Object> look = ProfileAppearance.exportLook(false);
        final Map<String, Object> custom = new LinkedHashMap<>();
        custom.put(KqExchange.KEY_BASE, "air");
        custom.put(KqExchange.KEY_LIGHT, new LinkedHashMap<String, Object>(light));
        custom.put(KqExchange.KEY_DARK, new LinkedHashMap<String, Object>(dark));
        look.put(KqExchange.KEY_THEME, AppearanceDocument.THEME_CUSTOM);
        look.put(KqExchange.KEY_CUSTOM, custom);
        assertNotNull("Apply", ProfileAppearance.applyLook(look, null, null, null));
        ProfileAppearance.takeRemake();
    }

    private static int barInForce()
    {
        final int[] bars = ProfileAppearance.barsInForce(false);
        assertNotNull("the bars in force", bars);
        return bars[KqDerive.barIndex(AirBars.BAR)];
    }

    private static int surfaceInForce()
    {
        final int[] palette = ProfileAppearance.customInForce(false);
        assertNotNull("the palette in force", palette);
        return palette[KqDerive.index("surface")];
    }

    /**
     * Opens every case of app.custom as a profile's document, on the case's side, and checks the palette in force
     * there; returns the number of cases whose screens it takes.
     */
    private static int inForceOfTheAppVectors(final boolean screensDrawn) throws Exception
    {
        final JsonObject vectors = KqContrastTest.vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        final List<String> barRoles = java.util.Arrays.asList(KqDeriveTokens.BAR_ROLES);
        int taken = 0;
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonObject("app").getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String base = vector.get("base").getAsString();
            final String variant = vector.get("variant").getAsString();
            final boolean night = !"light".equals(variant);
            final Map<String, String> person = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> seed : vector.getAsJsonObject("custom").entrySet())
            {
                person.put(seed.getKey(), seed.getValue().getAsString());
            }
            boolean holds = false;
            for (final JsonElement warning : vector.getAsJsonArray("warnings"))
            {
                final JsonObject w = warning.getAsJsonObject();
                holds |= "screens".equals(w.get("seed").getAsString()) && w.has("blocks")
                         && w.get("blocks").getAsBoolean();
            }
            final boolean screens = person.containsKey("screens") && screensDrawn && !holds;
            final String what = base + " " + variant + " " + person;
            ProfileAppearance.close();
            open(documentOf(vector));
            final int[] palette = ProfileAppearance.customInForce(night);
            final int[] bars = ProfileAppearance.barsInForce(night);
            assertNotNull(what, palette);
            assertEquals(what + ": the roles of a bar with bars alone", person.containsKey("bars"), bars != null);
            if (screens || !person.containsKey("screens"))
            {
                for (final Map.Entry<String, JsonElement> role : vector.getAsJsonObject("palette").entrySet())
                {
                    final int expected = KqDerive.parse(role.getValue().getAsString());
                    final int bar = barRoles.indexOf(role.getKey());
                    final int made = bar >= 0 ? bars[bar] : palette[KqDerive.index(role.getKey())];
                    assertEquals(what + " " + role.getKey(), expected >>> 24, made >>> 24);
                    for (final int shift : new int[]{16, 8, 0})
                    {
                        assertTrue(what + " " + role.getKey(),
                                   Math.abs(((expected >> shift) & 0xff) - ((made >> shift) & 0xff)) <= tolerance);
                    }
                }
            }
            else
            {
                final Map<String, String> others = new LinkedHashMap<>(person);
                others.remove("screens");
                final KqDerive.Palette without = KqDerive.derivePalette(KqDerive.Seeds.of(base, variant).with(
                        KqDerive.colours(others, AppearanceDocument.ALL_SEEDS)), variant);
                assertTrue(what + ": the palette of the other seeds", java.util.Arrays.equals(without.colors, palette));
                assertTrue(what + ": their bars", java.util.Arrays.equals(without.bars, bars));
            }
            assertSame(what, palette, ProfileAppearance.palette(variant));
            assertEquals(what, KqDerive.drawnSeeds(base, KqDerive.colours(person, AppearanceDocument.ALL_SEEDS),
                                                   variant, screensDrawn).colors,
                         ProfileAppearance.seeds(variant).colors);
            taken += screens ? 1 : 0;
            checked++;
        }
        assertEquals(14, checked);
        return taken;
    }

    @Test
    public void the_roles_drawn_in_code_take_the_persons_colours_of_the_context_that_holds_them()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final int[] palette = KqDerive.customPalette("air", KqDerive.colours(seeds("accent", "#2a6fdb",
                                                                                   "ground", "#e9eef8")),
                                                     "light", false).palette.colors;
        final Holding holding = new Holding(app, palette);
        assertSame(palette, KqPalette.customOf(holding));
        assertEquals(KqDerive.parse("#e9eef8"), KqPalette.color(holding, R.color.kq_chat_ground));
        assertEquals(palette[KqDerive.index("accent")], KqPalette.color(holding, R.color.kq_accent));
        assertEquals(palette[KqDerive.index("bubble-own")], KqPalette.color(holding, R.color.kq_bubble_own));
        assertEquals(palette[KqDerive.index("mark-seen")], KqPalette.color(holding, R.color.kq_mark_seen));
        // A view's context under it holds them too; a theme card's wrapper does not.
        assertSame(palette, KqPalette.customOf(new ContextWrapper(holding)));
        assertNull(KqPalette.customOf(new ContextThemeWrapper(holding, 0)));
        assertNull(KqPalette.customOf(new android.view.ContextThemeWrapper(holding, 0)));
        assertNull(KqPalette.customOf(app));
        assertEquals(15, KqPalette.CUSTOM_ROLES.length);
        for (final String role : KqPalette.CUSTOM_ROLES)
        {
            KqDerive.index(role);
        }
    }

    // ---- the bubbles of a preview ----

    /**
     * A message drawn outside a log (the preview of the text settings and of Your colours, a theme card) stands as one
     * with no run around it: every corner round. Nothing set them before, and the bubbles stood square on a device.
     */
    @Test
    public void a_message_outside_a_log_stands_with_every_corner_round()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final FrameLayout entry = new FrameLayout(app);
        final AirBubbleRow row = new AirBubbleRow(app);
        row.setId(R.id.layout_message_container);
        final LinearLayout body = new LinearLayout(app);
        final AirBubbleLayout bubble = new AirBubbleLayout(app);
        body.addView(bubble);
        row.addView(body);
        entry.addView(row);
        assertEquals("square until placed", 0f, bubble.corners()[0], 0f);
        AirBubbles.placeAlone(entry, 32);
        for (final float corner : bubble.corners())
        {
            assertEquals(32f, corner, 0f);
        }
        // An entry without a bubble row is left as it is.
        AirBubbles.placeAlone(new FrameLayout(app), 32);

        for (final String source : new String[]{"AirTextPreview.java", "AirThemeCards.java"})
        {
            final String code = BubbleTokens.read(JAVA + source);
            final int bind = code.indexOf("AirTranscript.bindText(entry, m, parsed, false);");
            assertTrue(source, bind > 0);
            assertTrue(source + ": placed after its bind", code.indexOf("AirBubbles.placeAlone(entry);", bind) > bind);
        }
        // The tips of the corners over a picture take the ground the log stands on.
        assertTrue(BubbleTokens.read(JAVA + "AirBubbleLayout.java").contains(
                "AirUi.color(context, R.color.kq_chat_ground), AirUi.color(context, R.color.kq_scrim));"));
    }

    // ---- the screen, in its source ----

    @Test
    public void appearance_has_the_row_and_the_screen_is_wired_as_the_contract_says()
    {
        final String tab = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        assertTrue("under the black switch (Chat wallpaper of stage 3 under it)", tab.contains(
                "themeCards(context),\n"
                + "                                        AirScreenKit.plateOf(context, blackRow(context), "
                + "coloursRow(context),\n"
                + "                                                             wallpaperRow(context)));"));
        assertTrue("On while the colours are the theme", tab.contains(
                "if (AppearanceDocument.THEME_CUSTOM.equals(ProfileAppearance.theme()))"));
        assertTrue(tab.contains("row.setValue(getString(R.string.air_colours_on));"));
        // While the colours are the theme the Appearance row says "Your colours", never the base's name (iOS a1f25aed).
        assertTrue(tab.contains("&& AppearanceDocument.THEME_CUSTOM.equals(ProfileAppearance.theme()))\n"
                                + "        {\n"
                                + "            return context.getString(R.string.air_colours_title);"));
        assertTrue(tab.contains("activity.startActivity(new Intent(activity, AirColoursActivity.class));"));
        // No card has the ring while the colours are the theme: the cards are marked with the theme chosen.
        assertTrue(tab.contains("return AirThemeCards.grid(context, preview != null ? preview : ProfileAppearance.theme(),"));
        assertEquals(-1, AirThemeCards.indexOf(AppearanceDocument.THEME_CUSTOM));
        assertTrue(BubbleTokens.read("src/main/AndroidManifest.xml").contains(
                "android:name=\"com.zoffcc.applications.trifa.AirColoursActivity\""));

        final String screen = BubbleTokens.read(JAVA + "AirColoursActivity.java");
        assertTrue("the preview in the colours chosen, on the side edited", screen.contains(
                "new KqPalette.Themed(this, KqPalette.overlay(model.base, model.editedVariant()),"));
        assertTrue(screen.contains("ground.addView(new AirTextPreview(themed),"));
        // Task 56, level 5: one card, top to bottom the header of a conversation on the bars, the conversation on its
        // ground and its row in the chat list, the list's own, on the screens; one element for TalkBack.
        final int header = screen.indexOf("card.addView(previewHeader(themed), AirScreenKit.matchWidth());");
        final int conversation = screen.indexOf("card.addView(ground, AirScreenKit.matchWidth());");
        final int listRow = screen.indexOf("card.addView(previewRow(themed, card), AirScreenKit.matchWidth());");
        assertTrue(header > 0 && header < conversation && conversation < listRow);
        assertTrue(screen.indexOf("oneElement(card, getString(R.string.air_settings_text_preview));") > listRow);
        assertTrue(screen.contains("paintHeader(themed, header, rule, tile, name, online, call, back, menu);"));
        assertTrue(screen.contains(
                "final View row = LayoutInflater.from(themed).inflate(R.layout.air_row, parent, false);"));
        assertTrue(screen.contains("new AirAdapter(NO_ROW_ACTIONS).new EntryHolder(row).bind(previewEntry(themed));"));
        // Its own ground is clear (air_bg_row), so the row takes the ground of a row of the list, the screens shown,
        // and not the chat-ground of the card under it.
        assertTrue("the row on the screens", screen.contains(
                "        row.setBackgroundColor(AirAdapter.rowGround(themed, false));\n"));
        assertTrue(BubbleTokens.read("src/main/res/layout/air_row.xml").contains(
                "android:background=\"@drawable/air_bg_row\""));
        assertTrue(BubbleTokens.read("src/main/res/drawable/air_bg_row.xml").contains(
                "    <item>\n        <color android:color=\"@android:color/transparent\" />\n    </item>\n"));
        assertTrue("Light and Dark say the Mode's words", screen.contains(
                "{getString(R.string.air_theme_light), getString(R.string.air_theme_dark)}"));
        assertTrue(screen.contains("for (final String seed : AirColours.SEEDS)"));
        assertTrue(screen.contains("getString(R.string.air_colours_themes)"));
        assertTrue(screen.contains("getString(R.string.air_colours_other_colour)"));
        assertTrue("a swatch is said by its #rrggbb", screen.contains("KqDerive.hex(colour), onTap);"));
        assertTrue("the chosen chip is said selected", screen.contains("target.setSelected(ringed);"));
        assertTrue(screen.contains("bar.setVisibility(model.changed() ? View.VISIBLE : View.GONE);"));
        assertTrue(screen.contains("applyButton.setEnabled(!waiting);"));
        // KHANDAQ (redesign v2, C11): the kit's main button, in the accent with its check.
        assertTrue(screen.contains("applyButton = AirScreenKit.accentButton(this, getString(R.string.air_theme_apply), "
                                   + "R.drawable.kq_ic_check);"));
        assertTrue("Fix the warning first stands before Apply, at the end of the bar",
                   screen.contains("waits.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);"));
        assertTrue("its description for a screen reader", screen.contains(
                "ViewCompat.setStateDescription(applyButton, waiting ? getString(R.string.air_colours_fix_first) : null);"));
        // KHANDAQ (accessibility A-20): the focus comes back to the control last chosen (AppearanceFocusWiringTest).
        assertTrue("Apply remakes the screen under the cross-fade", screen.contains(
                "ThemeTransitionHelper.recreateWithCrossfade(this, lastChosen);"));
        assertTrue("Other colour writes the side edited", screen.contains(
                "picked -> changed(chipKey(seed, \"other\"), () -> model.pickOther(seed, picked)));"));
        assertEquals(370, AirColoursActivity.CHROMA_MAX);
        assertTrue("the fixes are worked out apart", screen.contains("fixes.execute("));

        // Every activity holds the colours it was made in, and is made again when they change under it.
        final String activity = BubbleTokens.read(JAVA + "KqActivity.java");
        assertTrue(activity.contains(
                "custom = ProfileAppearance.customInForce(KqPalette.isNight(getResources().getConfiguration()));"));
        assertTrue(activity.contains("|| !Arrays.equals(custom, ProfileAppearance.customInForce(night)))"));
        // The log of a conversation stands on chat-ground, the person's Chat background: with no wallpaper (stage 3)
        // KqWallpaper.under lays the ground of the palette in force of the log's context as its colour.
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            assertTrue(fragment, BubbleTokens.read(JAVA + fragment)
                                             .contains("        KqWallpaper.under(view, wallpaper_key());\n"));
        }
        final String wallpaper = BubbleTokens.read(JAVA + "KqWallpaper.java");
        assertTrue(wallpaper.contains("out[index] = AirUi.color(context, KqPaletteTokens.COLORS[index]);"));
        assertTrue(wallpaper.contains("return palette[KqDerive.index(\"chat-ground\")];"));
        assertTrue(wallpaper.contains("log.setBackgroundColor(colour);"));
        for (final String layout : new String[]{"message_list_layout.xml", "group_message_list_layout.xml"})
        {
            final String xml = BubbleTokens.read("src/main/res/layout/" + layout);
            assertTrue(layout, xml.contains("android:background=\"?attr/kqChatGround\">"));
            assertFalse(layout, xml.contains("android:background=\"?attr/kqBg\">"));
        }
    }

    // ---- bars and screens in Your colours (task 56, level 5; design/DESIGN.md "Colours of the whole app") ----

    /**
     * Task 56, level 5: Menu and headers and Screen background are two groups after Chat background, each with
     * "Theme's" (the base's surface, the ground its headers stand on), the swatches of app-colours (vectors
     * app.swatches: the neutral pair, then a pair at each of eleven hues) and Other colour; a swatch writes both sides,
     * Other colour the side edited, "Theme's" takes both out and Reset colours every group.
     */
    @Test
    public void bars_and_screens_are_two_groups_after_chat_background_with_their_own_swatches() throws Exception
    {
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        assertEquals(java.util.Arrays.asList("accent", "bubble-own", "bubble-other", "ground", "bars", "screens"),
                     java.util.Arrays.asList(AirColours.SEEDS));
        assertEquals(R.string.air_colours_bars, AirColours.groupName(KqDerive.SEED_BARS));
        assertEquals(R.string.air_colours_screens, AirColours.groupName(KqDerive.SEED_SCREENS));
        final JsonObject vectors = KqContrastTest.vectors().getAsJsonObject("app").getAsJsonObject("swatches");
        for (final String seed : KqDeriveTokens.APP_SEEDS)
        {
            final int[][] swatches = AirColours.swatches(seed);
            assertEquals(seed, 12, swatches.length);
            assertEquals(seed, vectors.getAsJsonArray(seed).size(), swatches.length);
            for (int i = 0; i < swatches.length; i++)
            {
                final JsonObject pair = vectors.getAsJsonArray(seed).get(i).getAsJsonObject();
                assertEquals(seed + " " + i, pair.get("light").getAsString(), KqDerive.hex(swatches[i][0]));
                assertEquals(seed + " " + i, pair.get("dark").getAsString(), KqDerive.hex(swatches[i][1]));
            }
        }
        assertTrue("the groups of the conversation keep theirs", java.util.Arrays.deepEquals(
                KqDerive.swatches(KqDerive.SEED_GROUND), AirColours.swatches(KqDerive.SEED_GROUND)));

        final AirColours colours = AirColours.open(false);
        for (final String seed : KqDeriveTokens.APP_SEEDS)
        {
            assertEquals(seed, AirColours.CHOSEN_THEMES, colours.chosen(seed));
            assertEquals("Theme's is the base's surface", KqDerive.themePalette("air", "light").get("surface"),
                         colours.themes(seed));
        }
        colours.editDark(true);
        assertEquals(KqDerive.themePalette("air", "dark").get("surface"), colours.themes(KqDerive.SEED_BARS));
        colours.pickSwatch(KqDerive.SEED_BARS, 7);
        final int[] swatch = AirColours.swatches(KqDerive.SEED_BARS)[7];
        assertEquals(KqDerive.hex(swatch[0]), colours.light().get(KqDerive.SEED_BARS));
        assertEquals(KqDerive.hex(swatch[1]), colours.dark().get(KqDerive.SEED_BARS));
        assertEquals(7, colours.chosen(KqDerive.SEED_BARS));
        colours.pickOther(KqDerive.SEED_SCREENS, KqDerive.parse("#1c252f"));
        assertEquals("#1c252f", colours.dark().get(KqDerive.SEED_SCREENS));
        assertNull("Other colour writes the side edited", colours.light().get(KqDerive.SEED_SCREENS));
        assertEquals(AirColours.CHOSEN_OTHER, colours.chosen(KqDerive.SEED_SCREENS));
        colours.editDark(false);
        assertEquals("the ring on the swatch on both sides", 7, colours.chosen(KqDerive.SEED_BARS));
        assertEquals(AirColours.CHOSEN_THEMES, colours.chosen(KqDerive.SEED_SCREENS));
        colours.pickThemes(KqDerive.SEED_BARS);
        assertNull(colours.light().get(KqDerive.SEED_BARS));
        assertNull(colours.dark().get(KqDerive.SEED_BARS));
        assertTrue(colours.anyColour());
        colours.reset();
        assertFalse("Reset colours: bars and screens back to Theme's too", colours.anyColour());
        assertEquals("no line under a group where the device draws the screens", 0,
                     AirColours.noteOf(KqDerive.SEED_SCREENS));
    }

    /**
     * Task 56, level 5: the screen opens with every seed of each side, those at the top of custom on a side that is no
     * object, and Apply writes bars and screens on each side as it writes the other seeds, the seeds at the top gone;
     * the palette in force takes them, and Reset colours with Apply takes them out.
     */
    @Test
    public void apply_writes_bars_and_screens_on_each_side_and_the_screen_opens_with_every_seed() throws Exception
    {
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{\"base\":\"air\",\"bars\":"
                + "\"#00675A\",\"light\":{\"accent\":\"#2a6fdb\",\"screens\":\"#fffcf7\"}}}");
        final AirColours colours = AirColours.open(false);
        assertEquals(seeds("accent", "#2a6fdb", "screens", "#fffcf7"), colours.light());
        assertEquals("a side that is no object reads the seeds at the top", seeds("bars", "#00675a"),
                     colours.dark());
        colours.pickSwatch(KqDerive.SEED_BARS, 0);
        assertTrue(colours.apply());
        final JSONObject custom = new JSONObject(row.json).getJSONObject("custom");
        assertEquals("air", custom.getString("base"));
        assertFalse("no seeds at the top", custom.has("bars"));
        final JSONObject light = custom.getJSONObject("light");
        assertEquals("#2a6fdb", light.getString("accent"));
        assertEquals("the neutral pair", "#ffffff", light.getString("bars"));
        assertEquals("#fffcf7", light.getString("screens"));
        assertEquals(3, light.length());
        final JSONObject dark = custom.getJSONObject("dark");
        assertEquals("#262626", dark.getString("bars"));
        assertEquals(1, dark.length());
        assertEquals("in force", KqDerive.parse("#ffffff"), barInForce());
        assertEquals(KqDerive.parse("#fffcf7"), surfaceInForce());
        final AirColours again = AirColours.open(false);
        assertEquals(colours.light(), again.light());
        assertEquals(colours.dark(), again.dark());
        assertFalse(again.changed());

        again.reset();
        assertTrue(again.apply());
        assertEquals(0, new JSONObject(row.json).getJSONObject("custom").getJSONObject("light").length());
        assertEquals(0, new JSONObject(row.json).getJSONObject("custom").getJSONObject("dark").length());
        assertNull("Reset colours takes the bars out", ProfileAppearance.barsInForce(false));
    }

    /**
     * Task 56, level 5: the warnings of bars and screens come after those of the conversation, one per group and
     * code, named by their group; one that holds Apply (unreadable, marks) has Fix only, Keep cannot hide it and Apply
     * waits until a Fix clears it; the others have Keep and leave Apply (vectors app.custom).
     */
    @Test
    public void a_warning_of_bars_or_screens_names_its_group_and_one_that_holds_apply_has_fix_only() throws Exception
    {
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final int writes = row.writes;
        final AirColours colours = AirColours.open(false);
        colours.pickOther(KqDerive.SEED_SCREENS, KqDerive.parse("#1c252f"));
        assertTrue(colours.applyWaits());
        List<AirColours.Line> lines = colours.lines();
        assertEquals(lines.toString(), 2, lines.size());
        assertEquals(KqDerive.UNREADABLE, lines.get(0).first().code);
        assertEquals(KqDerive.MARKS, lines.get(1).first().code);
        for (final AirColours.Line line : lines)
        {
            assertEquals(KqDerive.SEED_SCREENS, line.first().seed);
            assertEquals(R.string.air_colours_screens, AirColours.groupName(line.first().seed));
            assertTrue(line.first().blocks);
            assertFalse("only the light side has it", line.both());
            assertNull(line.dark);
            assertFalse("a warning that holds Apply has no Keep", line.canKeep());
        }
        assertEquals(R.string.air_colours_unreadable, AirColours.words(lines.get(0).first()));
        assertEquals(R.string.air_colours_marks, AirColours.words(lines.get(1).first()));
        colours.keep(lines.get(1));
        assertEquals("Keep cannot hide it", 2, colours.lines().size());
        assertFalse("Apply waits", colours.apply());
        assertEquals(writes, row.writes);

        final AirColours.Job job = colours.job();
        assertNotNull(job);
        job.run();
        assertTrue(colours.take(job));
        final AirColours.Line fixable = colours.lines().get(0);
        assertTrue(fixable.canFix());
        assertEquals("#dbe7f5", KqDerive.hex(fixable.light.fix));
        colours.fix(fixable);
        assertEquals("#dbe7f5", colours.light().get(KqDerive.SEED_SCREENS));
        assertFalse(colours.applyWaits());
        assertTrue("the fix clears every warning of the group on its side", colours.lines().isEmpty());

        // Those that hold no Apply have Keep: the titles on a bar hard to read, screens near the ground of a meaning.
        colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
        colours.pickOther(KqDerive.SEED_BARS, KqDerive.parse("#00675a"));
        colours.pickOther(KqDerive.SEED_SCREENS, KqDerive.parse("#fff4e0"));
        assertFalse(colours.applyWaits());
        lines = colours.lines();
        assertEquals(lines.toString(), 3, lines.size());
        assertEquals("those of the conversation first", KqDerive.SEED_ACCENT, lines.get(0).first().seed);
        assertEquals(KqDerive.SEED_BARS, lines.get(1).first().seed);
        assertEquals(KqDerive.HARD_TO_READ, lines.get(1).first().code);
        assertEquals(R.string.air_colours_hard_to_read, AirColours.words(lines.get(1).first()));
        assertEquals(KqDerive.SEED_SCREENS, lines.get(2).first().seed);
        assertEquals("meaning", lines.get(2).first().code);
        assertEquals("transit-soft", lines.get(2).first().against);
        assertEquals(R.string.air_colours_screens_transit, AirColours.words(lines.get(2).first()));
        assertTrue(lines.get(1).canKeep());
        assertTrue(lines.get(2).canKeep());
        colours.keep(lines.get(2));
        assertEquals("kept until its colour changes", 2, colours.lines().size());
        assertTrue(colours.apply());
        assertEquals(writes + 1, row.writes);
    }

    /**
     * Task 56, level 5: on Android 8 to 10, which draw no screens of a person (KqCustomColours.drawsScreens), Screen
     * background says so under its name, before its colours; the group stays, Apply writes its colour for the devices
     * that draw it, and the palette in force here leaves it out.
     */
    @Test
    @Config(sdk = 29)
    public void on_android_10_screen_background_says_that_the_screens_keep_the_themes_background() throws Exception
    {
        assertFalse(KqCustomColours.drawsScreens());
        for (final String seed : AirColours.SEEDS)
        {
            assertEquals(seed, KqDerive.SEED_SCREENS.equals(seed) ? R.string.air_colours_screens_not_drawn : 0,
                         AirColours.noteOf(seed));
        }
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final AirColours colours = AirColours.open(false);
        colours.pickSwatch(KqDerive.SEED_SCREENS, 3);
        assertTrue(colours.apply());
        final int screens = AirColours.swatches(KqDerive.SEED_SCREENS)[3][0];
        assertEquals(KqDerive.hex(screens),
                     new JSONObject(row.json).getJSONObject("custom").getJSONObject("light").getString("screens"));
        assertFalse("not drawn here", screens == surfaceInForce());

        final String screen = BubbleTokens.read(JAVA + "AirColoursActivity.java");
        // KHANDAQ (APP-15 level 6): into the column drawn anew, which is laid in place (AppearanceFocusWiringTest).
        assertTrue("the line under the name of the group, before its colours", screen.contains(
                "AirScreenKit.addSection(drawn, getString(AirColours.groupName(seed)), null, groupNote(seed), "
                + "group(seed));"));
        assertTrue(screen.contains("return note != 0 ? AirScreenKit.note(this, getString(note)) : null;"));
    }

    // ---- the preview of bars and screens (task 56, level 5; design/DESIGN.md "Colours of the whole app") ----

    /**
     * Task 56, level 5: the preview draws the side edited as the device draws it once applied. On Android 11 and
     * later that is the palette its seeds derive, the screens among them, with the bars of its bars seed; no bars
     * without one, on a side of its own.
     */
    @Test
    public void on_android_14_the_preview_draws_the_screens_and_the_bars_chosen_as_apply_draws_them() throws Exception
    {
        assertTrue(KqCustomColours.drawsScreens());
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final AirColours colours = AirColours.open(false);
        assertNull("no bars without their seed", colours.shownBars());
        colours.pickOther(KqDerive.SEED_BARS, KqDerive.parse("#ffffff"));
        colours.pickOther(KqDerive.SEED_SCREENS, KqDerive.parse("#ffe0fb"));
        assertFalse(colours.applyWaits());
        assertEquals(KqDerive.parse("#ffe0fb"), colours.shownPalette()[KqDerive.index("surface")]);
        final int[] bars = colours.shownBars();
        assertNotNull(bars);
        assertEquals(KqDerive.parse("#ffffff"), bars[KqDerive.barIndex(AirBars.BAR)]);
        colours.editDark(true);
        assertNull("Other colour wrote the light side", colours.shownBars());
        assertSame(colours.editedPalette(), colours.shownPalette());
        colours.editDark(false);
        assertTrue(colours.apply());
        assertArrayEquals("the palette in force", ProfileAppearance.customInForce(false), colours.shownPalette());
        assertArrayEquals("the bars in force", ProfileAppearance.barsInForce(false), colours.shownBars());
    }

    /**
     * Task 56, level 5: on Android 8 to 10, which draw no screens of a person, the preview draws the theme's screens
     * and the palette and bars of the other seeds, as the app draws them there once applied, though the colours
     * chosen keep their screens for the devices that draw them; and it follows every change.
     */
    @Test
    @Config(sdk = 29)
    public void on_android_10_the_preview_draws_the_themes_screens_and_the_bars_as_apply_draws_them_there()
            throws Exception
    {
        assertFalse(KqCustomColours.drawsScreens());
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"air\"}");
        final AirColours colours = AirColours.open(false);
        colours.pickOther(KqDerive.SEED_BARS, KqDerive.parse("#ffffff"));
        assertSame("without screens the palette edited", colours.editedPalette(), colours.shownPalette());
        colours.pickOther(KqDerive.SEED_SCREENS, KqDerive.parse("#ffe0fb"));
        assertFalse(colours.applyWaits());
        final int surface = KqDerive.index("surface");
        assertEquals("chosen", KqDerive.parse("#ffe0fb"), colours.editedPalette()[surface]);
        assertEquals("drawn", KqDerive.themePalette("air", "light").get("surface"), colours.shownPalette()[surface]);
        assertFalse("the bars of the device: bar-live is fitted on the theme's screens there",
                    java.util.Arrays.equals(colours.palette(false).bars, colours.shownBars()));
        assertTrue(colours.apply());
        assertArrayEquals("the palette in force", ProfileAppearance.customInForce(false), colours.shownPalette());
        assertArrayEquals("the bars in force", ProfileAppearance.barsInForce(false), colours.shownBars());
        // Each change draws again from the colours chosen then.
        colours.pickOther(KqDerive.SEED_BARS, KqDerive.parse("#1c252f"));
        assertTrue(colours.apply());
        assertArrayEquals(ProfileAppearance.customInForce(false), colours.shownPalette());
        assertArrayEquals(ProfileAppearance.barsInForce(false), colours.shownBars());
        colours.editDark(true);
        assertNull("the dark side has no bars", colours.shownBars());
        assertSame(colours.editedPalette(), colours.shownPalette());
    }

    /**
     * Task 56, level 5: the header of the preview is the header of a conversation (AirChatPanel.barsOnHeader): on
     * the bars its context holds (the preview's, KqPalette.Themed) the ground, the hairline, the name, the way back and
     * the menu, online with the dot cut into the bar, and the call each in its role of the bar; without bars as the
     * theme draws that header.
     */
    @Test
    public void the_header_of_the_preview_stands_on_the_bars_shown_and_without_them_as_a_conversations_header()
    {
        final Context views = AirBarsTest.tokens();
        final int[] bars = AirBarsTest.bars();
        final KqPalette.Themed preview = new KqPalette.Themed(views, 0, false, null).bars(bars);
        assertSame("the preview holds the bars shown", bars, KqPalette.barsOf(new ContextThemeWrapper(preview, 0)));
        final Header shown = new Header(views);
        shown.paint(preview);
        assertEquals(AirBarsTest.role(AirBars.BAR), shown.ground());
        assertEquals("the hairline under it", AirBarsTest.role(AirBars.LINE), shown.hairline());
        assertEquals(AirBarsTest.role(AirBars.INK), shown.name.getCurrentTextColor());
        assertEquals(AirBarsTest.role(AirBars.LIVE), shown.online.getCurrentTextColor());
        assertEquals(AirBarsTest.role(AirBars.INK_2), tint(shown.call));
        assertEquals("the way back", AirBarsTest.role(AirBars.INK), tint(shown.back));
        assertEquals("the menu", AirBarsTest.role(AirBars.INK), tint(shown.menu));
        assertTrue(shown.tile.presenceShown());
        assertEquals(AirBarsTest.role(AirBars.LIVE), shown.tile.presenceDotColour());
        assertEquals("cut into the bar", AirBarsTest.role(AirBars.BAR), shown.tile.presenceGround());

        final Header plain = new Header(views);
        plain.paint(views);
        assertEquals(BubbleTokens.color("kq_surface", false), plain.ground());
        assertEquals(BubbleTokens.color("kq_line", false), plain.hairline());
        assertEquals(BubbleTokens.color("kq_ink", false), plain.name.getCurrentTextColor());
        assertEquals(BubbleTokens.color("kq_live", false), plain.online.getCurrentTextColor());
        assertEquals(BubbleTokens.color("kq_ink_2", false), tint(plain.call));
        assertEquals(BubbleTokens.color("kq_ink", false), tint(plain.back));
        assertEquals(BubbleTokens.color("kq_ink", false), tint(plain.menu));
        assertTrue(plain.tile.presenceShown());
        assertEquals(BubbleTokens.color("kq_live_dot", false), plain.tile.presenceDotColour());
        assertEquals(BubbleTokens.color("kq_surface", false), plain.tile.presenceGround());
    }

    /** The views of the preview's header, painted as AirColoursActivity.previewHeader paints them. */
    private static final class Header
    {
        final LinearLayout header;
        final View rule;
        final AirTileView tile;
        final TextView name;
        final TextView online;
        final ImageView call;
        final ImageView back;
        final ImageView menu;

        Header(final Context context)
        {
            header = new LinearLayout(context);
            rule = new View(context);
            tile = new AirTileView(context);
            tile.bind(AirTileView.Kind.PERSON, AirTextPreview.QUOTED, AirModel.Tone.index(AirTextPreview.PERSON));
            name = new TextView(context);
            online = new TextView(context);
            call = new ImageView(context);
            back = new ImageView(context);
            menu = new ImageView(context);
        }

        void paint(final Context context)
        {
            AirColoursActivity.paintHeader(context, header, rule, tile, name, online, call, back, menu);
        }

        int ground()
        {
            return ((ColorDrawable) header.getBackground()).getColor();
        }

        int hairline()
        {
            return ((ColorDrawable) rule.getBackground()).getColor();
        }
    }

    private static int tint(final ImageView glyph)
    {
        return ImageViewCompat.getImageTintList(glyph).getDefaultColor();
    }

    /**
     * Task 56, level 5: the row of the preview is its conversation as the chat list shows it: the preview's person
     * online, our last line as the last message, seen, at its time of today; nothing unread or on its way.
     */
    @Test
    public void the_row_of_the_preview_is_its_conversation_as_the_chat_list_shows_it()
    {
        final Context context = AirReactionFacesTest.appContext();
        final AirModel.Entry row = AirColoursActivity.previewEntry(context);
        assertEquals(AirModel.EntryKind.DIRECT, row.kind);
        assertEquals(AirTextPreview.QUOTED, row.title);
        assertEquals(AirModel.Tone.index(AirTextPreview.PERSON), row.tone);
        assertTrue("online: the dot on its tile", row.presenceDot());
        final AirTextPreview.Line last = AirTextPreview.LINES[AirTextPreview.LINES.length - 1];
        assertTrue(last.ours);
        assertEquals(context.getString(R.string.air_settings_text_preview_ask), row.preview);
        assertEquals(AirModel.PreviewStyle.MESSAGE, row.previewStyle);
        assertEquals(AirModel.Delivery.SEEN, row.lastDelivery);
        final long at = AirTextPreview.message(AirTextPreview.LINES.length - 1, last, row.preview).sent_timestamp;
        assertEquals(at, row.activity);
        assertEquals(ChatListUiHelper.format_chat_list_time(context, at), row.timeText);
        assertTrue(row.timeText, row.timeText.contains(String.format(Locale.ROOT, "%d:%02d", last.hour, last.minute)));
        assertEquals(0, row.unreadCount);
        assertEquals(0, row.transitCount);
        assertNull("no photo", row.photoKey);
    }

    /**
     * Task 56, level 5: the card of the preview is one element for TalkBack, "Preview", and one stop for a keyboard,
     * as its conversation alone was: nothing in it, the conversation's own element and the row of the list among
     * them, is heard or takes the focus.
     */
    @Test
    public void the_preview_is_one_element_for_talkback_and_one_stop_for_a_keyboard()
    {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        final Activity activity = screens.build(Activity.class).setup().get();
        final LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        final View header = new View(activity);
        final FrameLayout ground = new FrameLayout(activity);
        final View conversation = new View(activity);
        conversation.setContentDescription("Preview");
        conversation.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        conversation.setFocusable(true);
        ground.addView(conversation, new FrameLayout.LayoutParams(100, 100));
        final View row = new View(activity);
        row.setContentDescription("a row");
        row.setFocusable(true);
        card.addView(header, new LinearLayout.LayoutParams(100, 50));
        card.addView(ground, new LinearLayout.LayoutParams(100, 100));
        card.addView(row, new LinearLayout.LayoutParams(100, 50));
        AirColoursActivity.oneElement(card, "Preview");
        activity.setContentView(card);
        assertFalse("a keyboard's window", card.isInTouchMode());
        assertEquals("Preview", card.getContentDescription());
        assertTrue(card.isImportantForAccessibility());
        for (final View inside : new View[]{header, ground, conversation, row})
        {
            assertFalse("hidden from TalkBack", inside.isImportantForAccessibility());
        }
        assertEquals(ViewGroup.FOCUS_BLOCK_DESCENDANTS, card.getDescendantFocusability());
        assertFalse(conversation.requestFocus());
        assertFalse(row.requestFocus());
        assertTrue(card.requestFocus());
        assertTrue(card.isFocused());
    }

    /** Task 56, level 5: the words of bars and screens in the four languages, as the contract writes them. */
    @Test
    public void the_words_of_bars_and_screens_are_in_the_four_languages_as_the_contract_writes_them()
    {
        final String[][] contract = {
                // the string, then en, ru, ar and zh (design/DESIGN.md "Colours of the whole app", the words)
                {"air_colours_bars", "Menu and headers", "Меню и шапки", "القائمة ورؤوس الشاشات", "菜单和标题栏"},
                {"air_colours_screens", "Screen background", "Фон экранов", "خلفية الشاشات", "屏幕背景"},
                {"air_colours_screens_live", "Looks like the background of online", "Похоже на фон «в сети»",
                 "يشبه خلفية «متصل»", "看起来像“在线”的背景"},
                {"air_colours_screens_transit", "Looks like the background of a message on its way",
                 "Похоже на фон сообщения в пути", "يشبه خلفية رسالة في الطريق", "看起来像发送中消息的背景"},
                {"air_colours_screens_danger", "Looks like the background of an error", "Похоже на фон ошибки",
                 "يشبه خلفية الخطأ", "看起来像错误的背景"},
                {"air_colours_screens_private", "Looks like the background of a private message",
                 "Похоже на фон личного сообщения", "يشبه خلفية رسالة خاصة", "看起来像私密消息的背景"},
                {"air_colours_screens_not_drawn", "On this version of Android, screens keep the theme's background.",
                 "На этой версии Android фон экранов остаётся как в теме.",
                 "في هذا الإصدار من Android تبقى خلفية الشاشات كما في السمة.",
                 "在此版本的 Android 上，屏幕保持主题的背景。"},
        };
        final String[] folders = {"values", "values-ru", "values-ar", "values-zh-rCN"};
        for (int f = 0; f < folders.length; f++)
        {
            final Map<String, String> strings = strings(folders[f]);
            for (final String[] words : contract)
            {
                assertEquals(folders[f] + " " + words[0], words[f + 1], strings.get(words[0]));
                assertNotNull(BubbleTokens.name(R.string.class, stringId(words[0])));
            }
        }
        // The words of a meaning of the screens follow the ground of the meaning they stand near.
        final String[][] meanings = {{"live-soft", "air_colours_screens_live"},
                                     {"transit-soft", "air_colours_screens_transit"},
                                     {"danger-soft", "air_colours_screens_danger"},
                                     {"private-soft", "air_colours_screens_private"}};
        for (final String[] meaning : meanings)
        {
            assertEquals(meaning[0], stringId(meaning[1]), AirColours.words(
                    new KqDerive.Warning("meaning", KqDerive.SEED_SCREENS, "surface", meaning[0], 0, 0, null)));
        }
        assertEquals("those of a bubble stay theirs", R.string.air_colours_meaning_danger, AirColours.words(
                new KqDerive.Warning("meaning", "bubble-own", "bubble-own", "danger-soft", 0, 0, null)));
    }

    // ---- the words ----

    private static final Pattern STRING = Pattern.compile("<string name=\"([^\"]+)\">([^<]*)</string>");

    static Map<String, String> strings(final String folder)
    {
        final Map<String, String> found = new HashMap<>();
        final Matcher matcher = STRING.matcher(BubbleTokens.read("src/main/res/" + folder + "/strings_air.xml"));
        while (matcher.find())
        {
            found.put(matcher.group(1), matcher.group(2).replace("\\'", "'"));
        }
        return found;
    }

    /**
     * The words of a line of the text preview in a language (strings_air.xml of its folder), found by the name of its
     * string in R, as the app's resources are not loaded here; PersonA's Arabic is the same in every language.
     */
    private static String previewWords(final AirTextPreview.Line line, final Map<String, String> words)
            throws IllegalAccessException
    {
        if (line.words == 0)
        {
            return AirTextPreview.ARABIC;
        }
        for (final java.lang.reflect.Field field : org.khandaq.messenger.R.string.class.getFields())
        {
            if (field.getType() == int.class && field.getInt(null) == line.words)
            {
                return words.get(field.getName());
            }
        }
        throw new AssertionError("no string " + line.words);
    }

    private static final String[] WORDS = {
            "air_colours_title", "air_colours_on", "air_colours_side_light", "air_colours_side_dark",
            "air_colours_accent", "air_colours_own", "air_colours_other", "air_colours_ground", "air_colours_themes",
            "air_colours_other_colour", "air_colours_reset", "air_colours_warning", "air_colours_warning_side",
            "air_colours_fix", "air_colours_keep", "air_colours_fix_first", "air_colours_unreadable",
            "air_colours_hard_to_read", "air_colours_blends", "air_colours_sides", "air_colours_meaning_private",
            "air_colours_meaning_transit", "air_colours_meaning_danger", "air_colours_accent_live",
            "air_colours_accent_transit", "air_colours_accent_danger", "air_colours_accent_private",
            "air_colours_accent_focus", "air_colours_marks", "air_colours_hue", "air_colours_chroma",
            "air_colours_lightness", "air_colours_hex_hint"};

    @Test
    public void the_words_of_part_3_are_in_the_four_languages_as_the_contract_writes_them()
    {
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final Map<String, String> strings = strings(folder);
            for (final String name : WORDS)
            {
                assertTrue(folder + " " + name, strings.containsKey(name));
                assertNotNull(BubbleTokens.name(R.string.class, stringId(name)));
            }
            assertTrue(folder, strings.get("air_colours_warning").contains("%1$s")
                               && strings.get("air_colours_warning").contains("%2$s"));
            assertTrue(folder, strings.get("air_colours_warning_side").contains("%3$s"));
        }
        final Map<String, String> en = strings("values");
        assertEquals("Your colours", en.get("air_colours_title"));
        assertEquals("Theme's", en.get("air_colours_themes"));
        assertEquals("Text on this colour can't be read", en.get("air_colours_unreadable"));
        assertEquals("Looks like the colour of the keyboard focus", en.get("air_colours_accent_focus"));
        assertEquals("Fix the warning first", en.get("air_colours_fix_first"));
        final Map<String, String> ru = strings("values-ru");
        assertEquals("Ваши сообщения", ru.get("air_colours_own"));
        assertEquals("тёмная", ru.get("air_colours_side_dark"));
        assertEquals("%1$s، %2$s: %3$s", strings("values-ar").get("air_colours_warning_side"));
        assertEquals("%1$s：%2$s", strings("values-zh-rCN").get("air_colours_warning"));
        // The words of a meaning follow the token the warning stands against.
        assertEquals(R.string.air_colours_meaning_transit, AirColours.words(
                new KqDerive.Warning("meaning", "bubble-own", "bubble-own", "transit-tray", 0, 0, null)));
        assertEquals(R.string.air_colours_meaning_danger, AirColours.words(
                new KqDerive.Warning("meaning", "bubble-own", "bubble-own", "danger-soft", 0, 0, null)));
        assertEquals(R.string.air_colours_accent_private, AirColours.words(
                new KqDerive.Warning("accent-meaning", "accent", "mark-seen", "private", 0, 0, null)));
        assertEquals(R.string.air_colours_accent_live, AirColours.words(
                new KqDerive.Warning("accent-meaning", "accent", "accent", "live", 0, 0, null)));
    }

    private static int stringId(final String name)
    {
        try
        {
            return R.string.class.getField(name).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError(name, e);
        }
    }

    // ---- the screen drawn from its model ----

    private static File fonts()
    {
        final File here = new File("src/main/res/font");
        return here.isDirectory() ? here : new File("app/src/main/res/font");
    }

    /** The screen of Your colours as it stands, drawn from its model in its words: a picture of the layout. */
    private static final class Drawing
    {
        static final float DP = 2f;
        static final int WIDTH = (int) (360 * DP);
        final Canvas canvas;
        final Bitmap bitmap;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final boolean rtl;
        final int[] page;
        final Typeface face;
        final Typeface latin;
        float y = 16 * DP;

        Drawing(final boolean rtl, final int[] page, final int height)
        {
            this.rtl = rtl;
            this.page = page;
            bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(bitmap);
            canvas.drawColor(page[KqDerive.index("bg")]);
            latin = Typeface.createFromFile(new File(fonts(), "ibm_plex_sans_regular.ttf"));
            face = rtl ? Typeface.createFromFile(new File(fonts(), "ibm_plex_sans_arabic_regular.ttf")) : latin;
        }

        /** x of a box of width w that starts at start from the side of the reading direction. */
        float x(final float start, final float w)
        {
            return rtl ? WIDTH - start - w : start;
        }

        void text(final String words, final float start, final float baseline, final float size, final int colour,
                  final Typeface typeface)
        {
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(typeface);
            paint.setTextSize(size * DP);
            paint.setColor(colour);
            final float w = paint.measureText(words);
            canvas.drawText(words, x(start, w), baseline, paint);
        }

        float width(final String words, final float size, final Typeface typeface)
        {
            paint.setTypeface(typeface);
            paint.setTextSize(size * DP);
            return paint.measureText(words);
        }

        void box(final float start, final float top, final float w, final float h, final float radius,
                 final int colour)
        {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colour);
            final float left = x(start, w);
            canvas.drawRoundRect(new RectF(left, top, left + w, top + h), radius, radius, paint);
        }

        /** The hairline round a swatch, so a colour near the page still shows its edge. */
        void edge(final float start, final float top, final float w, final float h, final float radius,
                  final int colour)
        {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(DP);
            paint.setColor(colour);
            final float left = x(start, w);
            canvas.drawRoundRect(new RectF(left, top, left + w, top + h), radius, radius, paint);
        }

        void ring(final float start, final float top, final float w, final float h, final float radius)
        {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * DP);
            paint.setColor(page[KqDerive.index("ink")]);
            final float left = x(start, w);
            final float out = 3 * DP;
            canvas.drawRoundRect(new RectF(left - out, top - out, left + w + out, top + h + out), radius + out,
                                 radius + out, paint);
        }
    }

    /** Draws the screen of a model in a language (its strings), on the side of the screen, into KHANDAQ_SHOTS. */
    private static Bitmap drawScreen(final AirColours colours, final String folder, final boolean screenNight,
                                     final String name) throws Exception
    {
        final Map<String, String> words = strings(folder);
        final boolean rtl = folder.equals("values-ar");
        final int[] page = KqDerive.themePalette(colours.base, screenNight ? colours.darkVariant : "light").colors;
        final Drawing d = new Drawing(rtl, page, (int) (1800 * Drawing.DP));
        final float dp = Drawing.DP;
        final int ink = page[KqDerive.index("ink")];
        final int ink2 = page[KqDerive.index("ink-2")];
        final int ink3 = page[KqDerive.index("ink-3")];

        // The header.
        d.text(words.get("air_colours_title"), 56 * dp, d.y + 20 * dp, 20, ink, d.face);
        d.y += 44 * dp;

        // The preview, one card as the device draws the side edited (level 5): the header of a conversation on the
        // bars (on the surface without them), the conversation on its ground and its row in the chat list on the
        // surface; each message wraps in its bubble as the entries of the preview do (at most 260 wide).
        final int[] p = colours.shownPalette();
        final int[] bars = colours.shownBars();
        final float previewTop = d.y;
        final float head = 64 * dp;
        final float rowHeight = 72 * dp;
        final List<StaticLayout> layouts = new ArrayList<>();
        float height = 12 * dp;
        for (final AirTextPreview.Line line : AirTextPreview.LINES)
        {
            final String said = previewWords(line, words);
            final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(said.matches(".*[\\u0600-\\u06FF].*")
                              ? Typeface.createFromFile(new File(fonts(), "ibm_plex_sans_arabic_regular.ttf")) : d.latin);
            paint.setTextSize(13 * dp);
            paint.setColor(p[KqDerive.index((line.ours ? "bubble-own" : "bubble-other") + "-ink")]);
            final int width = (int) Math.min(236 * dp, Math.ceil(paint.measureText(said)));
            final StaticLayout layout = StaticLayout.Builder.obtain(said, 0, said.length(), paint, width).build();
            layouts.add(layout);
            height += layout.getHeight() + 30 * dp + 10 * dp;
        }
        final float cardHeight = head + height + rowHeight;
        d.box(16 * dp, previewTop, 328 * dp, cardHeight, 10 * dp, p[KqDerive.index("chat-ground")]);
        d.canvas.save();
        final Path card = new Path();
        card.addRoundRect(new RectF(16 * dp, previewTop, 344 * dp, previewTop + cardHeight), 10 * dp, 10 * dp,
                          Path.Direction.CW);
        d.canvas.clipPath(card);
        final int barLive = bars != null ? bars[KqDerive.barIndex(AirBars.LIVE)] : p[KqDerive.index("live")];
        d.box(16 * dp, previewTop, 328 * dp, head, 0,
              bars != null ? bars[KqDerive.barIndex(AirBars.BAR)] : p[KqDerive.index("surface")]);
        d.box(16 * dp, previewTop + head - dp, 328 * dp, dp, 0,
              bars != null ? bars[KqDerive.barIndex(AirBars.LINE)] : p[KqDerive.index("line")]);
        d.box(64 * dp, previewTop + 12 * dp, 40 * dp, 40 * dp, 20 * dp, p[KqDerive.index("accent")]);
        d.box(94 * dp, previewTop + 42 * dp, 10 * dp, 10 * dp, 5 * dp, barLive);
        d.text(AirTextPreview.QUOTED, 114 * dp, previewTop + 30 * dp, 16,
               bars != null ? bars[KqDerive.barIndex(AirBars.INK)] : p[KqDerive.index("ink")], d.face);
        d.text(words.get("air_reach_live"), 114 * dp, previewTop + 48 * dp, 12, barLive, d.face);
        float by = previewTop + head + 12 * dp;
        for (int i = 0; i < AirTextPreview.LINES.length; i++)
        {
            final AirTextPreview.Line line = AirTextPreview.LINES[i];
            final StaticLayout layout = layouts.get(i);
            final String fill = line.ours ? "bubble-own" : "bubble-other";
            final float w = layout.getWidth() + 24 * dp;
            final float h = layout.getHeight() + 30 * dp;
            final float start = line.ours ? 344 * dp - 8 * dp - w : 24 * dp;
            d.box(start, by, w, h, 16 * dp, p[KqDerive.index(fill)]);
            d.canvas.save();
            d.canvas.translate(d.x(start + 12 * dp, layout.getWidth()), by + 8 * dp);
            layout.draw(d.canvas);
            d.canvas.restore();
            final float metaLine = by + layout.getHeight() + 24 * dp;
            d.text(String.format(Locale.ROOT, "%02d:%02d", line.hour, line.minute), start + 12 * dp, metaLine, 11,
                   p[KqDerive.index(fill + "-meta")], d.latin);
            if (line.ours)
            {
                d.text("\u2713\u2713", start + w - 30 * dp, metaLine, 11, p[KqDerive.index("mark-seen")], d.latin);
            }
            by += h + 10 * dp;
        }
        final float rowTop = previewTop + head + height;
        final AirTextPreview.Line last = AirTextPreview.LINES[AirTextPreview.LINES.length - 1];
        final String at = String.format(Locale.ROOT, "%02d:%02d", last.hour, last.minute);
        d.box(16 * dp, rowTop, 328 * dp, rowHeight, 0, p[KqDerive.index("surface")]);
        d.box(32 * dp, rowTop + 12 * dp, 48 * dp, 48 * dp, 24 * dp, p[KqDerive.index("accent")]);
        d.box(70 * dp, rowTop + 50 * dp, 10 * dp, 10 * dp, 5 * dp, p[KqDerive.index("live")]);
        d.text(AirTextPreview.QUOTED, 96 * dp, rowTop + 30 * dp, 15, p[KqDerive.index("ink")], d.face);
        d.text(at, 328 * dp - d.width(at, 12, d.latin), rowTop + 30 * dp, 12, p[KqDerive.index("ink-2")], d.latin);
        d.text("\u2713\u2713", 96 * dp, rowTop + 52 * dp, 12, p[KqDerive.index("mark-seen")], d.latin);
        d.text(previewWords(last, words), 116 * dp, rowTop + 52 * dp, 13, p[KqDerive.index("ink-2")], d.face);
        d.canvas.restore();
        d.y = previewTop + cardHeight + 8 * dp;

        // The warnings in words, each with Fix and Keep.
        for (final AirColours.Line line : colours.lines())
        {
            final KqDerive.Warning warning = line.first();
            final String group = words.get(groupKey(warning.seed));
            final String said = words.get(wordKey(warning));
            final String text = line.both() ? words.get("air_colours_warning").replace("%1$s", group).replace("%2$s", said)
                                            : words.get("air_colours_warning_side").replace("%1$s", group)
                                                   .replace("%2$s", words.get(line.light != null
                                                                              ? "air_colours_side_light"
                                                                              : "air_colours_side_dark"))
                                                   .replace("%3$s", said);
            d.text(text, 16 * dp, d.y + 14 * dp, 13, ink, d.face);
            d.y += 22 * dp;
            float start = 16 * dp;
            final List<String> buttons = new ArrayList<>();
            if (line.canFix())
            {
                buttons.add(words.get("air_colours_fix"));
            }
            if (line.canKeep())
            {
                buttons.add(words.get("air_colours_keep"));
            }
            for (final String button : buttons)
            {
                final float w = d.width(button, 13, d.face) + 24 * dp;
                d.box(start, d.y, w, 32 * dp, 7 * dp, page[KqDerive.index("sunken")]);
                d.text(button, start + 12 * dp, d.y + 21 * dp, 13, ink, d.face);
                start += w + 8 * dp;
            }
            d.y += buttons.isEmpty() ? 8 * dp : 40 * dp;
        }

        // Light and Dark: the side edited raised.
        d.y += 16 * dp;
        d.box(16 * dp, d.y, 328 * dp, 36 * dp, 7 * dp, page[KqDerive.index("sunken")]);
        d.box((colours.editingDark() ? 182 : 18) * dp, d.y + 2 * dp, 160 * dp, 32 * dp, 6 * dp,
              page[KqDerive.index("raised")]);
        d.text(words.get("air_theme_light"), 80 * dp, d.y + 23 * dp, 13, ink, d.face);
        d.text(words.get("air_theme_dark"), 244 * dp, d.y + 23 * dp, 13, ink, d.face);
        d.y += 52 * dp;

        // The groups: Theme's, the swatches, Other colour; the ring on the one chosen.
        for (final String seed : AirColours.SEEDS)
        {
            d.text(words.get(groupKey(seed)), 16 * dp, d.y + 12 * dp, 12, ink3, d.face);
            d.y += 20 * dp;
            final int chosen = colours.chosen(seed);
            float start = 16 * dp;
            final float row = 48 * dp;
            start = pill(d, words.get("air_colours_themes"), colours.themes(seed), chosen == AirColours.CHOSEN_THEMES,
                         start, page);
            final int[][] swatches = AirColours.swatches(seed);
            for (int i = 0; i < swatches.length; i++)
            {
                if (start + 48 * dp > 344 * dp)
                {
                    start = 16 * dp;
                    d.y += row;
                }
                final float top = d.y + 8 * dp;
                d.box(start + 8 * dp, top, 32 * dp, 32 * dp, 16 * dp, swatches[i][colours.editingDark() ? 1 : 0]);
                d.edge(start + 8 * dp, top, 32 * dp, 32 * dp, 16 * dp, page[KqDerive.index("line-strong")]);
                if (chosen == i)
                {
                    d.ring(start + 8 * dp, top, 32 * dp, 32 * dp, 16 * dp);
                }
                start += 48 * dp;
            }
            final String other = colours.seedOnEdited(seed);
            final String otherWords = words.get("air_colours_other_colour");
            if (start + d.width(otherWords, 13, d.face) + 52 * dp > 344 * dp)
            {
                start = 16 * dp;
                d.y += row;
            }
            pill(d, otherWords, chosen == AirColours.CHOSEN_OTHER && other != null ? KqDerive.parse(other) : null,
                 chosen == AirColours.CHOSEN_OTHER, start, page);
            d.y += row + 16 * dp;
        }
        d.text(words.get("air_colours_reset"), 28 * dp, d.y + 20 * dp, 14, colours.anyColour() ? ink : ink3, d.face);
        d.y += 48 * dp;

        // The bar from the first change on: why Apply waits, Cancel and Apply.
        if (colours.changed())
        {
            final float top = d.bitmap.getHeight() - 96 * dp;
            d.box(0, top, Drawing.WIDTH, 96 * dp, 0, page[KqDerive.index("raised")]);
            if (colours.applyWaits())
            {
                d.text(words.get("air_colours_fix_first"), 344 * dp - d.width(words.get("air_colours_fix_first"), 12,
                                                                               d.face), top + 20 * dp, 12, ink2,
                       d.face);
            }
            d.box(16 * dp, top + 36 * dp, 156 * dp, 44 * dp, 7 * dp, page[KqDerive.index("sunken")]);
            d.text(cancelWord(folder), 60 * dp, top + 64 * dp, 14, ink, d.face);
            d.box(188 * dp, top + 36 * dp, 156 * dp, 44 * dp, 7 * dp,
                  colours.applyWaits() ? page[KqDerive.index("line-strong")] : ink);
            d.text(words.get("air_theme_apply"), 240 * dp, top + 64 * dp, 14, page[KqDerive.index("on-ink")], d.face);
        }
        final String shots = System.getenv("KHANDAQ_SHOTS");
        if (shots != null && !shots.isEmpty())
        {
            final File file = new File(shots, "your-colours-" + name + ".png");
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(d.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
        return d.bitmap;
    }

    private static String cancelWord(final String folder)
    {
        final Matcher matcher = STRING.matcher(BubbleTokens.read("src/main/res/" + folder + "/strings.xml"));
        while (matcher.find())
        {
            if (matcher.group(1).equals("cancel"))
            {
                return matcher.group(2);
            }
        }
        throw new AssertionError("cancel in " + folder);
    }

    private static float pill(final Drawing d, final String label, @Nullable final Integer colour, final boolean ringed,
                              final float start, final int[] page)
    {
        final float dp = Drawing.DP;
        final float w = d.width(label, 13, d.face) + 42 * dp;
        final float top = d.y + 8 * dp;
        d.box(start + 4 * dp, top, w, 32 * dp, 16 * dp, page[KqDerive.index("sunken")]);
        if (colour != null)
        {
            d.box(start + 12 * dp, top + 8 * dp, 16 * dp, 16 * dp, 8 * dp, colour);
        }
        else
        {
            d.text("+", start + 14 * dp, top + 22 * dp, 16, page[KqDerive.index("ink")], d.latin);
        }
        d.text(label, start + 34 * dp, top + 21 * dp, 13, page[KqDerive.index("ink")], d.face);
        if (ringed)
        {
            d.ring(start + 4 * dp, top, w, 32 * dp, 16 * dp);
        }
        return start + w + 16 * dp;
    }

    private static String groupKey(final String seed)
    {
        switch (seed)
        {
            case KqDerive.SEED_ACCENT:
                return "air_colours_accent";
            case KqDerive.SEED_OWN:
                return "air_colours_own";
            case KqDerive.SEED_OTHER:
                return "air_colours_other";
            case KqDerive.SEED_BARS:
                return "air_colours_bars";
            case KqDerive.SEED_SCREENS:
                return "air_colours_screens";
            default:
                return "air_colours_ground";
        }
    }

    private static String wordKey(final KqDerive.Warning warning)
    {
        final String resource = BubbleTokens.name(R.string.class, AirColours.words(warning));
        assertNotNull(resource);
        return resource;
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void the_screen_in_english_and_arabic_light_and_dark_at_a_warning() throws Exception
    {
        open("{\"format\":\"khandaq-appearance\",\"theme\":\"sand\"}");
        int drawn = 0;
        for (final boolean night : new boolean[]{false, true})
        {
            final AirColours colours = AirColours.open(night);
            // An accent near the focus on both sides (one line), an own bubble unreadable on the light side (a line
            // that names its side); the ground a swatch of both sides.
            colours.editDark(false);
            colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
            colours.pickOther(KqDerive.SEED_OWN, KqDerive.parse("#777777"));
            colours.editDark(true);
            colours.pickOther(KqDerive.SEED_ACCENT, KqDerive.parse("#2a6fdb"));
            colours.editDark(night);
            colours.pickSwatch(KqDerive.SEED_GROUND, 7);
            final AirColours.Job job = colours.job();
            assertNotNull(job);
            job.run();
            assertTrue(colours.take(job));
            assertTrue("Apply waits", colours.applyWaits());
            final List<AirColours.Line> lines = colours.lines();
            assertTrue(lines.toString(), lines.size() >= 2);
            boolean both = false;
            for (final AirColours.Line line : lines)
            {
                both |= line.both();
            }
            assertTrue("the accent's warning is one line for both sides: " + lines, both);
            for (final String folder : new String[]{"values", "values-ar"})
            {
                final Bitmap picture = drawScreen(colours, folder, night,
                                                  (folder.equals("values") ? "en" : "ar") + "-"
                                                  + (night ? "dark" : "light"));
                // The conversation of the preview stands on the ground chosen, the swatch 7 of Chat background on the
                // side edited, under its header, on the surface with no bars chosen.
                final int ground = KqDerive.swatches(KqDerive.SEED_GROUND)[7][night ? 1 : 0];
                assertEquals(folder + night, ground, picture.getPixel((int) (20 * Drawing.DP),
                                                                     (int) (130 * Drawing.DP)));
                assertEquals(folder + night, colours.shownPalette()[KqDerive.index("surface")],
                             picture.getPixel((int) (20 * Drawing.DP), (int) (66 * Drawing.DP)));
                drawn++;
            }
        }
        assertEquals(4, drawn);
    }
}
