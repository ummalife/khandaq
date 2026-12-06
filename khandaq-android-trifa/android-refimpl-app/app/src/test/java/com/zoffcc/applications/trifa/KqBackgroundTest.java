package com.zoffcc.applications.trifa;

import android.app.Application;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 3, part 1, design/DESIGN.md "Chat backgrounds"): KqBackground, the port of the chat
 * wallpapers of tools/appearance/derive.py, against the vectors every client shares (theme_vectors.json
 * "backgrounds", read from the repository): what a conversation draws for a stored document and a chat key (exactly),
 * the gradients and the inks with their samples (each colour within the tolerance), the fit of one side and of both
 * sides (what is drawn and moved exactly, the warnings with their sides and fixes); and KqBackgroundTokens, written by
 * build.py, against
 * tools/appearance/patterns.json (each number within 0.0001) and design/system/tokens.json (the names in the four
 * languages, the constants). Part 2: what Apply and Reset for this chat write (vectors writes and resets, exactly),
 * aurora's own default, a solid colour per side. org.json is Android's, so the class runs under Robolectric.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KqBackgroundTest
{
    private static JsonObject vectors() throws IOException
    {
        return KqContrastTest.vectors().getAsJsonObject("backgrounds");
    }

    private static int tolerance() throws IOException
    {
        return KqContrastTest.vectors().get("tolerance").getAsInt();
    }

    static JsonObject json(final String path) throws IOException
    {
        final File file = new File(path);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /** Each channel within the tolerance of the vectors, the alpha exactly. */
    static void assertNear(final String what, final int expected, final int actual, final int tolerance)
    {
        final boolean near = ((expected >>> 24) == (actual >>> 24))
                             && Math.abs(((expected >> 16) & 0xff) - ((actual >> 16) & 0xff)) <= tolerance
                             && Math.abs(((expected >> 8) & 0xff) - ((actual >> 8) & 0xff)) <= tolerance
                             && Math.abs((expected & 0xff) - (actual & 0xff)) <= tolerance;
        assertTrue(what + ": " + KqDerive.hex(expected) + " against " + KqDerive.hex(actual), near);
    }

    /** A JSON value of the vectors as plain Java: numbers as doubles, objects as ordered maps. */
    static Object plain(final JsonElement element)
    {
        if (element == null || element.isJsonNull())
        {
            return null;
        }
        if (element.isJsonObject())
        {
            final Map<String, Object> out = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet())
            {
                out.put(entry.getKey(), plain(entry.getValue()));
            }
            return out;
        }
        if (element.isJsonArray())
        {
            final List<Object> out = new ArrayList<>();
            for (final JsonElement item : element.getAsJsonArray())
            {
                out.add(plain(item));
            }
            return out;
        }
        if (element.getAsJsonPrimitive().isNumber())
        {
            return element.getAsDouble();
        }
        if (element.getAsJsonPrimitive().isBoolean())
        {
            return element.getAsBoolean();
        }
        return element.getAsString();
    }

    /** The fields of a wallpaper as plain Java, numbers as doubles. */
    static Map<String, Object> plain(final KqBackground.Background background)
    {
        final Map<String, Object> out = new LinkedHashMap<>();
        for (final Map.Entry<String, Object> field : background.fields().entrySet())
        {
            out.put(field.getKey(), number(field.getValue()));
        }
        return out;
    }

    private static Object number(final Object value)
    {
        if (value instanceof Number)
        {
            return ((Number) value).doubleValue();
        }
        if (value instanceof Map)
        {
            final Map<String, Object> out = new LinkedHashMap<>();
            for (final Map.Entry<?, ?> entry : ((Map<?, ?>) value).entrySet())
            {
                out.put((String) entry.getKey(), number(entry.getValue()));
            }
            return out;
        }
        return value;
    }

    /** The palette of an authored theme on a side (the vectors "authored", KqDeriveTest). */
    static int[] palette(final String theme, final String side)
    {
        return KqDerive.themePalette(theme, side).colors;
    }

    @Nullable
    private static int[] photoSamples(final JsonObject vector)
    {
        final JsonElement samples = vector.get("photo_samples");
        if (samples == null || samples.isJsonNull())
        {
            return null;
        }
        final JsonArray array = samples.getAsJsonArray();
        final int[] out = new int[array.size()];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = KqDerive.parse(array.get(i).getAsString());
        }
        return out;
    }

    // ---- the documents ----

    @Test
    public void a_stored_document_reads_as_the_vectors_read_it() throws Exception
    {
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("documents"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JSONObject document = new JSONObject(vector.getAsJsonObject("document").toString());
            final KqBackground.Resolved resolved = KqBackground.resolve(document, vector.get("chat").getAsString());
            final Map<String, Object> made = new LinkedHashMap<>();
            made.put("scope", resolved.scope);
            made.putAll(plain(resolved.background));
            assertEquals(vector.getAsJsonObject("document").toString(), plain(vector.get("background")), made);
            checked++;
        }
        // Part 2 added aurora's own default and the solid colour per side (a bad side takes the other's).
        assertTrue(checked >= 22);
    }

    // ---- what Apply and Reset for this chat write (part 2) ----

    /** A document of org.json as plain Java, numbers as doubles. */
    private static Object plain(final JSONObject document)
    {
        return plain(JsonParser.parseString(document.toString()));
    }

    @Test
    public void apply_writes_the_document_as_the_vectors_write_it_exactly() throws Exception
    {
        // derive.write_background and write_chat_background, vectors backgrounds.writes: the entry under the key in
        // upper case, any other spelling gone, the fields of its kind and the entry's unknown keys kept.
        int checked = 0;
        int chats = 0;
        for (final JsonElement element : vectors().getAsJsonArray("writes"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JSONObject document = new JSONObject(vector.getAsJsonObject("document").toString());
            final KqBackground.Background chosen = KqBackground.read(
                    new JSONObject(vector.getAsJsonObject("chosen").toString()));
            assertEquals("the chosen entry reads as itself", plain(vector.get("chosen")), plain(chosen));
            final String before = document.toString();
            final JSONObject written = vector.get("chat").isJsonNull()
                                       ? KqBackground.writeBackground(document, chosen)
                                       : KqBackground.writeChatBackground(document, vector.get("chat").getAsString(),
                                                                          chosen);
            assertEquals(vector.toString(), plain(vector.get("written")), plain(written));
            assertEquals("the document given stays as it was", before, document.toString());
            chats += vector.get("chat").isJsonNull() ? 0 : 1;
            checked++;
        }
        assertEquals(6, checked);
        assertEquals(3, chats);
    }

    @Test
    public void reset_for_this_chat_leaves_the_document_as_the_vectors_exactly() throws Exception
    {
        // derive.reset_chat_background, vectors backgrounds.resets: every spelling of the key leaves chats; an empty
        // chats stays an empty object; a document without chats gets none.
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("resets"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JSONObject document = new JSONObject(vector.getAsJsonObject("document").toString());
            final JSONObject written = KqBackground.resetChatBackground(document, vector.get("chat").getAsString());
            assertEquals(vector.toString(), plain(vector.get("written")), plain(written));
            checked++;
        }
        assertEquals(4, checked);
    }

    @Test
    public void the_profiles_document_writes_and_resets_a_chat_as_the_vectors() throws Exception
    {
        // AppearanceDocument, as Apply and Reset for this chat use it: the same as the vectors, and a reset of a chat
        // without an entry changes nothing.
        for (final JsonElement element : vectors().getAsJsonArray("writes"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JsonObject stored = vector.getAsJsonObject("document").deepCopy();
            stored.addProperty("format", "khandaq-appearance");
            final AppearanceDocument document = AppearanceDocument.read(stored.toString());
            assertNotNull(document);
            final KqBackground.Background chosen = KqBackground.read(
                    new JSONObject(vector.getAsJsonObject("chosen").toString()));
            if (vector.get("chat").isJsonNull())
            {
                document.setBackground(chosen);
            }
            else
            {
                document.setChatBackground(vector.get("chat").getAsString(), chosen);
            }
            final JsonObject expected = vector.getAsJsonObject("written").deepCopy();
            expected.addProperty("format", "khandaq-appearance");
            assertEquals(vector.toString(), plain(expected), plain(new JSONObject(document.toJson())));
        }
        for (final JsonElement element : vectors().getAsJsonArray("resets"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JsonObject stored = vector.getAsJsonObject("document").deepCopy();
            stored.addProperty("format", "khandaq-appearance");
            final AppearanceDocument document = AppearanceDocument.read(stored.toString());
            assertNotNull(document);
            final boolean had = KqBackground.SCOPE_CHAT.equals(
                    document.chatBackground(vector.get("chat").getAsString()).scope);
            assertEquals(vector.toString(), had, document.resetChatBackground(vector.get("chat").getAsString()));
            final JsonObject expected = vector.getAsJsonObject("written").deepCopy();
            expected.addProperty("format", "khandaq-appearance");
            assertEquals(vector.toString(), plain(expected), plain(new JSONObject(document.toJson())));
        }
    }

    @Test
    public void aurora_starts_at_its_own_default_and_a_solid_colour_has_a_colour_per_side() throws Exception
    {
        // tokens.json backgrounds.defaults.pattern-intensity: aurora 0.4, every other pattern 0.5.
        final JsonObject defaults = json("../../../design/system/tokens.json").getAsJsonObject("backgrounds")
                                                                            .getAsJsonObject("defaults");
        final JsonObject own = defaults.getAsJsonObject("pattern-intensity");
        for (final String pattern : KqBackgroundTokens.ORDER)
        {
            final double expected = own.has(pattern) ? own.get(pattern).getAsDouble()
                                                     : defaults.get("intensity").getAsDouble();
            assertEquals(pattern, expected, KqBackground.defaultIntensity(pattern), 0);
            assertEquals(pattern, expected, KqBackground.read(new JSONObject(
                    "{\"kind\":\"pattern\",\"pattern\":\"" + pattern + "\"}")).intensity, 0);
        }
        assertEquals(0.4, KqBackground.defaultIntensity("aurora"), 0);
        assertEquals(0.5, KqBackground.defaultIntensity("khatam"), 0);
        assertEquals(defaults.get("solid-hue").getAsDouble(), KqBackgroundTokens.SOLID_HUE, 0);

        // A solid colour shows the colour of the side drawn: the light side's by day, the night side's on dark and
        // black (background_samples, fit and fit_both by side).
        final KqBackground.Background solid = KqBackground.Background.solid("#F4E9DC", "#1e2622", -0.04);
        assertEquals("#f4e9dc", solid.colour("light"));
        assertEquals("#1e2622", solid.colour("dark"));
        assertEquals("#1e2622", solid.colour("black"));
        for (final String side : new String[]{"light", "dark", "black"})
        {
            final int[] samples = KqBackground.samples(palette("air", side), solid, side, null);
            assertEquals(1, samples.length);
            assertEquals(side, KqBackground.groundOf(KqDerive.parse(solid.colour(side)), -0.04), samples[0]);
        }
        final KqBackground.Background other = solid.withColour("dark", "#ABCDEF");
        assertEquals("Other colour writes one side", "#f4e9dc", other.colour("light"));
        assertEquals("#abcdef", other.colour("dark"));
        assertEquals("{light=#f4e9dc, dark=#abcdef}", other.fields().get("colour").toString());
    }

    @Test
    public void the_document_of_a_profile_reads_every_chat_as_the_vectors_and_keeps_the_stored_value() throws Exception
    {
        for (final JsonElement element : vectors().getAsJsonArray("documents"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final JsonObject stored = vector.getAsJsonObject("document").deepCopy();
            stored.addProperty("format", "khandaq-appearance");
            final AppearanceDocument document = AppearanceDocument.read(stored.toString());
            assertNotNull(document);
            final Map<String, Object> expected = new LinkedHashMap<>(plain(KqBackground.resolve(
                    new JSONObject(stored.toString()), null).background));
            assertEquals(stored.toString(), expected, plain(document.background()));
            assertEquals("reading writes nothing", JsonParser.parseString(stored.toString()),
                         JsonParser.parseString(document.toJson()));
        }
    }

    // ---- the colours ----

    @Test
    public void the_gradient_stops_of_every_authored_palette_are_the_vectors() throws IOException
    {
        final int tolerance = tolerance();
        int checked = 0;
        for (final Map.Entry<String, JsonElement> entry : vectors().getAsJsonObject("gradients").entrySet())
        {
            final String[] key = entry.getKey().split("-");
            final int[] stops = KqBackground.gradientStops(palette(key[0], key[1]), 0.0);
            final JsonArray expected = entry.getValue().getAsJsonArray();
            assertEquals(2, stops.length);
            for (int i = 0; i < 2; i++)
            {
                assertNear(entry.getKey() + " stop " + i, KqDerive.parse(expected.get(i).getAsString()), stops[i],
                           tolerance);
            }
            if (key[1].equals("black"))
            {
                assertEquals("a ground of lightness 0 has no gradient", stops[0], stops[1]);
            }
            checked++;
        }
        assertEquals(18, checked);
    }

    @Test
    public void the_ink_of_a_pattern_and_its_samples_are_the_vectors() throws IOException
    {
        final int tolerance = tolerance();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("inks"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String[] key = vector.get("palette").getAsString().split("-");
            final int[] palette = palette(key[0], key[1]);
            final double intensity = vector.get("intensity").getAsDouble();
            final String what = vector.toString();
            assertNear(what, KqDerive.parse(vector.get("ink").getAsString()),
                       KqBackground.withAlpha(palette[KqDerive.index("ink-3")], KqBackground.patternAlpha(intensity)),
                       tolerance);
            final KqBackground.Background background = KqBackground.Background.pattern(
                    vector.get("pattern").getAsString(), intensity, 1.0, 0.0);
            final int[] samples = KqBackground.samples(palette, background, key[1], null);
            final JsonArray expected = vector.getAsJsonArray("samples");
            assertEquals(what, expected.size(), samples.length);
            for (int i = 0; i < samples.length; i++)
            {
                assertNear(what + " sample " + i, KqDerive.parse(expected.get(i).getAsString()), samples[i], tolerance);
            }
            checked++;
        }
        assertEquals(45, checked);
    }

    @Test
    public void the_gradient_stops_at_every_brightness_are_the_vectors() throws IOException
    {
        // At brightness 0 the stop's chroma is often the first or a round one; the vectors gradients_by_brightness
        // land it on every step of gradient-chroma-step.
        final int tolerance = tolerance();
        int checked = 0;
        for (final Map.Entry<String, JsonElement> palette
                : vectors().getAsJsonObject("gradients_by_brightness").entrySet())
        {
            final String[] key = palette.getKey().split("-");
            final int[] colours = palette(key[0], key[1]);
            for (final Map.Entry<String, JsonElement> at : palette.getValue().getAsJsonObject().entrySet())
            {
                final int[] stops = KqBackground.gradientStops(colours, Double.parseDouble(at.getKey()));
                final JsonArray expected = at.getValue().getAsJsonArray();
                for (int i = 0; i < 2; i++)
                {
                    assertNear(palette.getKey() + " at " + at.getKey() + " stop " + i,
                               KqDerive.parse(expected.get(i).getAsString()), stops[i], tolerance);
                }
                checked++;
            }
        }
        assertEquals(18 * 8, checked);
    }

    @Test
    public void the_gradient_stop_steps_its_chroma_down_by_the_step_of_the_tokens() throws IOException
    {
        // A bubble of ours near the stop of the first chroma: the stop is the first chroma of gradient-chroma,
        // gradient-chroma less one step, less two... (tokens.json) that stands apart from both bubbles.
        final JsonObject fit = json("../../../design/system/tokens.json").getAsJsonObject("backgrounds")
                                                                       .getAsJsonObject("fit");
        final double first = fit.get("gradient-chroma").getAsDouble();
        final double step = fit.get("gradient-chroma-step").getAsDouble();
        final int[] air = palette("air", "light");
        final int ground = air[KqDerive.index("chat-ground")];
        final double lightness = KqDerive.oklch(ground)[0];
        int found = 0;
        for (int step10 = 0; step10 < 36 * 10 && found < 3; step10++)
        {
            // Hues of a wide gamut at the light ground, our bubble's chroma between 0.035 and 0.09.
            final double hue = (step10 / 10) * 10.0;
            final double chroma = 0.035 + (step10 % 10) * 0.006;
            final int[] palette = air.clone();
            palette[KqDerive.index("bubble-own")] = KqDerive.fromOklch(lightness, chroma, hue);
            final double ownHue = KqDerive.oklch(palette[KqDerive.index("bubble-own")])[2];
            final int atFirst = KqDerive.fromOklch(lightness, first, ownHue);
            final int atSecond = KqDerive.fromOklch(lightness, KqBackground.round4(first - step), ownHue);
            if (KqBackground.apart(palette, new int[]{atFirst}) || !KqBackground.apart(palette, new int[]{atSecond}))
            {
                continue;
            }
            final int[] stops = KqBackground.gradientStops(palette, 0.0);
            assertEquals("hue " + hue + ", bubble chroma " + chroma, ground, stops[0]);
            assertEquals("the first chroma blends, one step down stands apart: hue " + hue + ", bubble chroma "
                         + chroma,
                         KqDerive.hex(atSecond), KqDerive.hex(stops[1]));
            found++;
        }
        assertTrue("palettes where one step matters: " + found, found > 0);
    }

    // ---- the fit ----

    private static void assertMoved(final String what, final JsonArray expected, final List<KqBackground.Moved> made,
                                    final boolean sides)
    {
        assertEquals(what, expected.size(), made.size());
        for (int i = 0; i < made.size(); i++)
        {
            final JsonObject move = expected.get(i).getAsJsonObject();
            assertEquals(what, move.get("setting").getAsString(), made.get(i).setting);
            assertEquals(what, move.get("from").getAsDouble(), made.get(i).from, 0);
            assertEquals(what, move.get("to").getAsDouble(), made.get(i).to, 0);
            if (sides)
            {
                assertEquals(what, plain(move.get("sides")), made.get(i).sides);
            }
        }
    }

    @Test
    public void the_fit_of_one_side_draws_moves_and_warns_as_the_vectors() throws Exception
    {
        final int tolerance = tolerance();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("fit"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String theme = vector.get("theme").getAsString();
            final String side = vector.get("side").getAsString();
            final String what = vector.toString();
            // "stored" is the entry as written, read as a client reads it; "background" is what the fit draws.
            final KqBackground.Background stored = KqBackground.read(
                    new JSONObject(vector.getAsJsonObject("stored").toString()));
            final KqBackground.Fit fit = KqBackground.fit(palette(theme, side), stored, side, photoSamples(vector),
                                                          KqDerive.Seeds.of(theme, side));
            assertEquals(what, plain(vector.get("background")), plain(fit.background));
            assertMoved(what, vector.getAsJsonArray("moved"), fit.moved, false);
            final JsonArray warnings = vector.getAsJsonArray("warnings");
            assertEquals(what, warnings.size(), fit.warnings.size());
            for (int i = 0; i < warnings.size(); i++)
            {
                final JsonObject warning = warnings.get(i).getAsJsonObject();
                assertEquals(what, warning.get("code").getAsString(), fit.warnings.get(i).code);
                if (warning.has("fix"))
                {
                    assertNotNull(what, fit.warnings.get(i).fix);
                    assertNear(what, KqDerive.parse(warning.get("fix").getAsString()), fit.warnings.get(i).fix,
                               tolerance);
                }
                else
                {
                    assertNull(what, fit.warnings.get(i).fix);
                }
            }
            checked++;
        }
        assertEquals(9, checked);
    }

    @Test
    public void the_fit_of_both_sides_writes_moves_and_warns_by_side_as_the_vectors() throws Exception
    {
        final int tolerance = tolerance();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("fit_both"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String theme = vector.get("theme").getAsString();
            final String night = vector.get("night").getAsString();
            final String what = vector.toString();
            final Map<String, int[]> palettes = new LinkedHashMap<>();
            palettes.put("light", palette(theme, "light"));
            palettes.put(night, palette(theme, night));
            final Map<String, KqDerive.Seeds> seeds = new LinkedHashMap<>();
            seeds.put("light", KqDerive.Seeds.of(theme, "light"));
            seeds.put(night, KqDerive.Seeds.of(theme, night));
            final KqBackground.Background stored = KqBackground.read(
                    new JSONObject(vector.getAsJsonObject("stored").toString()));
            final KqBackground.Fit fit = KqBackground.fitBoth(palettes, stored, photoSamples(vector), seeds);
            assertEquals(what, plain(vector.get("background")), plain(fit.background));
            assertMoved(what, vector.getAsJsonArray("moved"), fit.moved, true);
            final JsonArray warnings = vector.getAsJsonArray("warnings");
            assertEquals(what, warnings.size(), fit.warnings.size());
            for (int i = 0; i < warnings.size(); i++)
            {
                final JsonObject warning = warnings.get(i).getAsJsonObject();
                final KqBackground.Warning made = fit.warnings.get(i);
                assertEquals(what, warning.get("code").getAsString(), made.code);
                assertEquals(what, plain(warning.get("sides")), made.sides);
                if (warning.has("fix"))
                {
                    assertNotNull(what, made.fixes);
                    final JsonObject fixes = warning.getAsJsonObject("fix");
                    assertEquals(what, fixes.keySet(), made.fixes.keySet());
                    for (final String side : fixes.keySet())
                    {
                        assertNear(what, KqDerive.parse(fixes.get(side).getAsString()), made.fixes.get(side),
                                   tolerance);
                    }
                }
                else
                {
                    assertNull(what, made.fixes);
                }
            }
            checked++;
        }
        // Part 2 (#897): two solid colours with a colour per side, each side warned and fixed from its own colour.
        assertEquals(11, checked);
    }

    // ---- the generated tables ----

    private static void assertNumbers(final String what, final JsonArray expected, final double[] made)
    {
        assertEquals(what, expected.size(), made.length);
        for (int i = 0; i < made.length; i++)
        {
            assertEquals(what + " [" + i + "]", expected.get(i).getAsDouble(), made[i], 0.0001);
        }
    }

    @Test
    public void the_geometry_is_patterns_json_to_a_ten_thousandth() throws IOException
    {
        final JsonObject patterns = json("../../../tools/appearance/patterns.json");
        assertEquals(patterns.keySet().size(), KqBackgroundTokens.ORDER.length);
        int numbers = 0;
        int at = 0;
        for (final Map.Entry<String, JsonElement> entry : patterns.entrySet())
        {
            final String id = entry.getKey();
            final JsonObject pattern = entry.getValue().getAsJsonObject();
            assertEquals("in the order of the picker", id, KqBackgroundTokens.ORDER[at]);
            final String kind = pattern.get("kind").getAsString();
            assertEquals(id, kind, KqBackgroundTokens.KIND[at]);
            if (kind.equals(KqBackground.TILE))
            {
                assertNumbers(id + " tile", pattern.getAsJsonArray("tile"), KqBackgroundTokens.TILE[at]);
                assertEquals(id, pattern.get("closed").getAsBoolean(), KqBackgroundTokens.CLOSED[at]);
                assertNumbers(id + " coverage", pattern.getAsJsonArray("coverage"), KqBackgroundTokens.COVERAGE[at]);
                final JsonArray lines = pattern.getAsJsonArray("lines");
                assertEquals(id, lines.size(), KqBackgroundTokens.LINES[at].length);
                for (int i = 0; i < lines.size(); i++)
                {
                    assertNumbers(id + " line " + i, lines.get(i).getAsJsonArray(), KqBackgroundTokens.LINES[at][i]);
                    numbers += KqBackgroundTokens.LINES[at][i].length;
                }
                final JsonArray dots = pattern.getAsJsonArray("dots");
                assertEquals(id, dots.size(), KqBackgroundTokens.DOTS[at].length);
                for (int i = 0; i < dots.size(); i++)
                {
                    assertNumbers(id + " dot " + i, dots.get(i).getAsJsonArray(), KqBackgroundTokens.DOTS[at][i]);
                    numbers += 3;
                }
            }
            else if (kind.equals(KqBackground.BLOBS))
            {
                final JsonArray blobs = pattern.getAsJsonArray("blobs");
                assertEquals(id, blobs.size(), KqBackgroundTokens.BLOBS[at].length);
                for (int i = 0; i < blobs.size(); i++)
                {
                    final JsonArray blob = blobs.get(i).getAsJsonArray();
                    final JsonArray numbersOnly = new JsonArray();
                    for (int k = 0; k < 4; k++)
                    {
                        numbersOnly.add(blob.get(k));
                    }
                    assertNumbers(id + " blob " + i, numbersOnly, KqBackgroundTokens.BLOBS[at][i]);
                    assertEquals(id, blob.get(4).getAsString(), KqBackgroundTokens.BLOB_ROLES[at][i]);
                    numbers += 4;
                }
            }
            else
            {
                final JsonArray bands = pattern.getAsJsonArray("bands");
                assertEquals(id, bands.size(), KqBackgroundTokens.BANDS[at].length);
                for (int i = 0; i < bands.size(); i++)
                {
                    assertNumbers(id + " band " + i, bands.get(i).getAsJsonArray(), KqBackgroundTokens.BANDS[at][i]);
                    numbers += 4;
                }
            }
            at++;
        }
        assertEquals(9, at);
        assertTrue("every number of the set: " + numbers, numbers > 400);
    }

    private static final Pattern STRING = Pattern.compile("<string name=\"([^\"]+)\">([^<]*)</string>");

    @Test
    public void the_names_and_the_constants_are_those_of_the_tokens() throws IOException
    {
        final JsonObject spec = json("../../../design/system/tokens.json").getAsJsonObject("backgrounds");
        final JsonArray order = spec.getAsJsonArray("order");
        assertEquals(order.size(), KqBackgroundTokens.ORDER.length);
        final String[][] folders = {{"en", "values"}, {"ru", "values-ru"}, {"ar", "values-ar"},
                                    {"zh", "values-zh-rCN"}};
        for (final String[] folder : folders)
        {
            final Map<String, String> names = new LinkedHashMap<>();
            final Matcher matcher = STRING.matcher(BubbleTokens.read("src/main/res/" + folder[1]
                                                                     + "/kq_pattern_names.xml"));
            while (matcher.find())
            {
                names.put(matcher.group(1), matcher.group(2));
            }
            for (int i = 0; i < order.size(); i++)
            {
                final String id = order.get(i).getAsString();
                assertEquals(id, KqBackgroundTokens.ORDER[i]);
                assertEquals(folder[0] + " " + id,
                             spec.getAsJsonObject("names").getAsJsonObject(id).get(folder[0]).getAsString(),
                             names.get("kq_pattern_" + id));
                assertEquals("kq_pattern_" + id, BubbleTokens.name(org.khandaq.messenger.R.string.class,
                                                                    KqBackgroundTokens.NAMES[i]));
            }
        }
        assertEquals(spec.get("unit").getAsDouble(), KqBackgroundTokens.UNIT, 0);
        assertEquals(spec.get("stroke").getAsDouble(), KqBackgroundTokens.STROKE, 0);
        final JsonObject ink = spec.getAsJsonObject("ink-alpha");
        assertEquals(ink.get("base").getAsDouble(), KqBackgroundTokens.INK_BASE, 0);
        assertEquals(ink.get("per-intensity").getAsDouble(), KqBackgroundTokens.INK_PER_INTENSITY, 0);
        assertEquals(ink.get("soft").getAsDouble(), KqBackgroundTokens.INK_SOFT, 0);
        final JsonObject defaults = spec.getAsJsonObject("defaults");
        assertEquals(defaults.get("intensity").getAsDouble(), KqBackgroundTokens.DEFAULT_INTENSITY, 0);
        assertEquals(defaults.get("scale").getAsDouble(), KqBackgroundTokens.DEFAULT_SCALE, 0);
        assertEquals(defaults.get("brightness").getAsDouble(), KqBackgroundTokens.DEFAULT_BRIGHTNESS, 0);
        assertEquals(defaults.getAsJsonObject("dim").get("light").getAsDouble(), KqBackgroundTokens.DEFAULT_DIM_LIGHT,
                     0);
        assertEquals(defaults.getAsJsonObject("dim").get("dark").getAsDouble(), KqBackgroundTokens.DEFAULT_DIM_DARK, 0);
        assertEquals(defaults.get("blur").getAsDouble(), KqBackgroundTokens.DEFAULT_BLUR, 0);
        for (int i = 0; i < KqBackgroundTokens.ORDER.length; i++)
        {
            final JsonObject own = defaults.getAsJsonObject("pattern-intensity");
            final String id = KqBackgroundTokens.ORDER[i];
            assertEquals(id, own.has(id) ? own.get(id).getAsDouble() : defaults.get("intensity").getAsDouble(),
                         KqBackgroundTokens.DEFAULT_PATTERN_INTENSITY[i], 0);
        }
        assertEquals(defaults.get("solid-hue").getAsDouble(), KqBackgroundTokens.SOLID_HUE, 0);
        final JsonObject ranges = spec.getAsJsonObject("ranges");
        assertNumbers("intensity", ranges.getAsJsonArray("intensity"), KqBackgroundTokens.INTENSITY_RANGE);
        assertNumbers("scale", ranges.getAsJsonArray("scale"), KqBackgroundTokens.SCALE_RANGE);
        assertNumbers("brightness", ranges.getAsJsonArray("brightness"), KqBackgroundTokens.BRIGHTNESS_RANGE);
        assertNumbers("dim", ranges.getAsJsonArray("dim"), KqBackgroundTokens.DIM_RANGE);
        assertNumbers("blur", ranges.getAsJsonArray("blur"), KqBackgroundTokens.BLUR_RANGE);
        final JsonObject fit = spec.getAsJsonObject("fit");
        assertEquals(fit.get("intensity-step").getAsDouble(), KqBackgroundTokens.INTENSITY_STEP, 0);
        assertEquals(fit.get("dim-step").getAsDouble(), KqBackgroundTokens.DIM_STEP, 0);
        assertEquals(fit.get("brightness-step").getAsDouble(), KqBackgroundTokens.BRIGHTNESS_STEP, 0);
        assertEquals(fit.get("gradient-chroma").getAsDouble(), KqBackgroundTokens.GRADIENT_CHROMA, 0);
        assertEquals(fit.get("gradient-chroma-step").getAsDouble(), KqBackgroundTokens.GRADIENT_CHROMA_STEP, 0);
        final JsonObject steps = spec.getAsJsonObject("steps");
        assertEquals(steps.get("intensity").getAsDouble(), KqBackgroundTokens.STEP_INTENSITY, 0);
        assertEquals(steps.get("scale").getAsDouble(), KqBackgroundTokens.STEP_SCALE, 0);
        assertEquals(steps.get("brightness").getAsDouble(), KqBackgroundTokens.STEP_BRIGHTNESS, 0);
        assertEquals(steps.get("dim").getAsDouble(), KqBackgroundTokens.STEP_DIM, 0);
        assertEquals(steps.get("blur").getAsDouble(), KqBackgroundTokens.STEP_BLUR, 0);
        final JsonObject draw = spec.getAsJsonObject("draw");
        assertNumbers("radial-centre", draw.getAsJsonArray("radial-centre"), KqBackgroundTokens.RADIAL_CENTRE);
        assertEquals(draw.get("radial-radius").getAsDouble(), KqBackgroundTokens.RADIAL_RADIUS, 0);
        assertEquals(draw.get("wave-step").getAsDouble(), KqBackgroundTokens.WAVE_STEP, 0);
        assertEquals(draw.get("blob-mean").getAsDouble(), KqBackgroundTokens.BLOB_MEAN, 0);
        // The generator writes the file, and the check of design/check.sh keeps it so: no hand-written copy.
        assertTrue(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/KqBackgroundTokens.java")
                               .startsWith("// Generated by design/system/build.py"));
    }
}
