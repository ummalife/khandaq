package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): KqDerive, the port of tools/appearance/derive.py,
 * against the vectors every client shares (tools/appearance/theme_vectors.json, read from the repository): OKLCH and
 * back, the gamut, the 18 authored palettes to the last digit, a person's colours (every colour within the tolerance
 * of the vectors, each warning with its code, seed, token, against and fix) and the swatches of Your colours exactly;
 * and a person's bars and screens (task 56, vectors "app"): their palettes with the roles of a bar, their warnings,
 * whether each holds Apply, and their swatches. The contrast and the automatic ink are KqContrast's (KqContrastTest).
 */
public class KqDeriveTest
{
    private static JsonObject vectors() throws IOException
    {
        return KqContrastTest.vectors();
    }

    /** Each channel of two colours within the tolerance of the vectors, the alpha exactly. */
    private static void assertNear(final String what, final int expected, final int actual, final int tolerance)
    {
        final boolean near = ((expected >>> 24) == (actual >>> 24))
                             && Math.abs(((expected >> 16) & 0xff) - ((actual >> 16) & 0xff)) <= tolerance
                             && Math.abs(((expected >> 8) & 0xff) - ((actual >> 8) & 0xff)) <= tolerance
                             && Math.abs((expected & 0xff) - (actual & 0xff)) <= tolerance;
        assertTrue(what + ": " + KqDerive.hex(expected) + " against " + KqDerive.hex(actual), near);
    }

    @Test
    public void oklch_there_and_back_is_that_of_the_vectors() throws IOException
    {
        final JsonObject vectors = vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("oklch"))
        {
            final JsonObject colour = element.getAsJsonObject();
            final String hex = colour.get("hex").getAsString();
            final double[] lch = KqDerive.oklch(KqDerive.parse(hex));
            assertEquals(hex + " L", colour.get("l").getAsDouble(), lch[0], 1e-5);
            assertEquals(hex + " C", colour.get("c").getAsDouble(), lch[1], 1e-5);
            if (!colour.get("h").isJsonNull())
            {
                assertEquals(hex + " H", colour.get("h").getAsDouble(), lch[2], 1e-3);
            }
            assertNear(hex + " back", KqDerive.parse(colour.get("back").getAsString()),
                       KqDerive.fromOklch(lch[0], lch[1], lch[2]), tolerance);
            checked++;
        }
        assertTrue(checked >= 7);
        assertEquals("a hue is Python's modulo", 359.5, KqDerive.floorMod(-0.5, 360), 0);
        assertEquals(0.5, KqDerive.floorMod(360.5, 360), 0);
    }

    @Test
    public void a_colour_out_of_the_gamut_keeps_its_hue_and_lightness() throws IOException
    {
        final JsonObject vectors = vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        int checked = 0;
        for (final JsonElement element : vectors.getAsJsonArray("gamut"))
        {
            final JsonObject colour = element.getAsJsonObject();
            final int made = KqDerive.fromOklch(colour.get("l").getAsDouble(), colour.get("c").getAsDouble(),
                                                colour.get("h").getAsDouble());
            assertNear(colour.toString(), KqDerive.parse(colour.get("hex").getAsString()), made, tolerance);
            checked++;
        }
        assertEquals(3, checked);
    }

    @Test
    public void every_authored_palette_is_its_vector_to_the_last_digit() throws IOException
    {
        final JsonObject authored = vectors().getAsJsonObject("authored");
        int checked = 0;
        for (final String theme : KqPaletteTokens.THEMES)
        {
            for (final String side : KqPaletteTokens.SIDES)
            {
                final JsonObject expected = authored.getAsJsonObject(theme + "-" + side);
                assertNotNull(theme + "-" + side, expected);
                final Map<String, String> made = KqDerive.themePalette(theme, side).hexes();
                assertEquals(expected.size(), made.size());
                for (final Map.Entry<String, JsonElement> role : expected.entrySet())
                {
                    assertEquals(theme + "-" + side + " " + role.getKey(), role.getValue().getAsString(),
                                 made.get(role.getKey()));
                    checked++;
                }
            }
        }
        assertEquals(18 * KqPaletteTokens.ROLES.length, checked);
    }

    @Test
    public void a_persons_colours_derive_as_the_vectors_with_their_warnings_and_fixes() throws IOException
    {
        final JsonObject vectors = vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        int cases = 0;
        int warnings = 0;
        for (final JsonElement element : vectors.getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String base = vector.get("base").getAsString();
            final String variant = vector.get("variant").getAsString();
            final Map<String, String> person = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> seed : vector.getAsJsonObject("custom").entrySet())
            {
                person.put(seed.getKey(), seed.getValue().getAsString());
            }
            final String name = base + "-" + variant + " " + person;
            final KqDerive.Custom made = KqDerive.customPalette(base, KqDerive.colours(person), variant, true);
            for (final Map.Entry<String, JsonElement> role : vector.getAsJsonObject("palette").entrySet())
            {
                assertNear(name + " " + role.getKey(), KqDerive.parse(role.getValue().getAsString()),
                           made.palette.get(role.getKey()), tolerance);
            }
            final List<KqDerive.Warning> said = made.warnings;
            assertEquals(name + " " + said, vector.getAsJsonArray("warnings").size(), said.size());
            int w = 0;
            for (final JsonElement expectedElement : vector.getAsJsonArray("warnings"))
            {
                final JsonObject expected = expectedElement.getAsJsonObject();
                final KqDerive.Warning warning = said.get(w++);
                final String what = name + " " + warning;
                assertEquals(what, expected.get("code").getAsString(), warning.code);
                assertEquals(what, expected.get("seed").getAsString(), warning.seed);
                assertEquals(what, expected.get("token").getAsString(), warning.token);
                assertEquals(what, expected.get("against").isJsonNull() ? null : expected.get("against").getAsString(),
                             warning.against);
                assertEquals(what, expected.get("value").getAsDouble(), warning.value, 0.002);
                assertEquals(what, expected.get("min").getAsDouble(), warning.minimum, 0);
                if (expected.get("fix").isJsonNull())
                {
                    assertNull(what, warning.fix);
                }
                else
                {
                    assertNotNull(what, warning.fix);
                    assertNear(what + " fix", KqDerive.parse(expected.get("fix").getAsString()), warning.fix,
                               tolerance);
                }
                warnings++;
            }
            // Without the fixes the same warnings stand, with none.
            final KqDerive.Custom quick = KqDerive.customPalette(base, KqDerive.colours(person), variant, false);
            assertEquals(name, said.size(), quick.warnings.size());
            for (int i = 0; i < said.size(); i++)
            {
                assertEquals(said.get(i).code, quick.warnings.get(i).code);
                assertNull(quick.warnings.get(i).fix);
            }
            cases++;
        }
        assertEquals(12, cases);
        assertTrue("the vectors hold warnings of every kind", warnings >= 10);
    }

    /**
     * KHANDAQ (redesign v2, design/DESIGN.md "Mute switch"): the phones draw the kit's switch, a knob in surface on an
     * ink-2 track, accent when on. In every authored palette and every person's palette of the vectors the knob holds
     * 4.5:1 on both tracks and both tracks hold 3:1 on the grounds of a row, which the rules ink-2 on surface and
     * accent on surface keep.
     */
    @Test
    public void the_phones_switch_holds_its_knob_and_tracks_in_every_palette() throws IOException
    {
        final Map<String, KqDerive.Palette> palettes = new LinkedHashMap<>();
        for (final String theme : KqPaletteTokens.THEMES)
        {
            for (final String side : KqPaletteTokens.SIDES)
            {
                palettes.put(theme + "-" + side, KqDerive.themePalette(theme, side));
            }
        }
        for (final JsonElement element : vectors().getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final Map<String, String> person = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> seed : vector.getAsJsonObject("custom").entrySet())
            {
                person.put(seed.getKey(), seed.getValue().getAsString());
            }
            final String base = vector.get("base").getAsString();
            final String variant = vector.get("variant").getAsString();
            palettes.put(base + "-" + variant + " " + person,
                         KqDerive.customPalette(base, KqDerive.colours(person), variant, false).palette);
        }
        for (final Map.Entry<String, KqDerive.Palette> entry : palettes.entrySet())
        {
            final KqDerive.Palette palette = entry.getValue();
            final int knob = palette.get("surface");
            for (final String track : new String[]{"ink-2", "accent"})
            {
                final String what = entry.getKey() + " " + track;
                assertTrue(what + " under the knob",
                           KqContrast.worstContrast(knob, palette.get(track)) >= 4.5);
                for (final String ground : new String[]{"bg", "surface", "raised", "sunken"})
                {
                    assertTrue(what + " on " + ground,
                               KqContrast.worstContrast(palette.get(track), palette.get(ground)) >= 3.0);
                }
            }
        }
        assertEquals(18 + 12, palettes.size());
    }

    /**
     * KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): the media screens are drawn in the dark side of the
     * theme in force. In every dark and black palette, authored or a person's of the vectors, the accent holds 4.5:1 on
     * fixed-black and media-shade, and on-accent 4.5:1 on the accent.
     */
    @Test
    public void the_accent_of_every_dark_side_reads_on_the_media_grounds() throws IOException
    {
        final Map<String, KqDerive.Palette> palettes = new LinkedHashMap<>();
        for (final String theme : KqPaletteTokens.THEMES)
        {
            for (final String side : KqPaletteTokens.SIDES)
            {
                if (!side.equals("light"))
                {
                    palettes.put(theme + "-" + side, KqDerive.themePalette(theme, side));
                }
            }
        }
        for (final JsonElement element : vectors().getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String variant = vector.get("variant").getAsString();
            if (variant.equals("light"))
            {
                continue;
            }
            final Map<String, String> person = new LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> seed : vector.getAsJsonObject("custom").entrySet())
            {
                person.put(seed.getKey(), seed.getValue().getAsString());
            }
            final String base = vector.get("base").getAsString();
            palettes.put(base + "-" + variant + " " + person,
                         KqDerive.customPalette(base, KqDerive.colours(person), variant, false).palette);
        }
        for (final Map.Entry<String, KqDerive.Palette> entry : palettes.entrySet())
        {
            final KqDerive.Palette palette = entry.getValue();
            final int accent = palette.get("accent");
            for (final String ground : new String[]{"fixed-black", "media-shade"})
            {
                assertTrue(entry.getKey() + " accent on " + ground,
                           KqContrast.worstContrast(accent, palette.get(ground)) >= 4.5);
            }
            assertTrue(entry.getKey() + " on-accent",
                       KqContrast.worstContrast(palette.get("on-accent"), accent) >= 4.5);
        }
        assertTrue("the dark and black sides of six themes and of a person's colours", palettes.size() > 12);
    }

    @Test
    public void the_swatches_are_those_of_the_vectors_exactly() throws IOException
    {
        final JsonObject swatches = vectors().getAsJsonObject("swatches");
        int checked = 0;
        for (final String seed : KqDeriveTokens.SEEDS)
        {
            final int[][] made = KqDerive.swatches(seed);
            assertEquals(seed, swatches.getAsJsonArray(seed).size(), made.length);
            for (int i = 0; i < made.length; i++)
            {
                final JsonObject expected = swatches.getAsJsonArray(seed).get(i).getAsJsonObject();
                assertEquals(seed + " " + expected, expected.get("light").getAsString(), KqDerive.hex(made[i][0]));
                assertEquals(seed + " " + expected, expected.get("dark").getAsString(), KqDerive.hex(made[i][1]));
                assertEquals(expected.get("hue").getAsDouble(), KqDeriveTokens.SWATCH_HUES[KqDeriveTest.seedIndex(seed)][i],
                             0);
                checked++;
            }
        }
        assertEquals(8 + 12 * 3, checked);
    }

    static int seedIndex(final String seed)
    {
        for (int i = 0; i < KqDeriveTokens.SEEDS.length; i++)
        {
            if (KqDeriveTokens.SEEDS[i].equals(seed))
            {
                return i;
            }
        }
        throw new AssertionError(seed);
    }

    // ---- the colours of the whole app (task 56, vectors "app") ----

    /** The seeds of a vector's person, #rrggbb by name. */
    private static Map<String, String> person(final JsonObject vector)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        for (final Map.Entry<String, JsonElement> seed : vector.getAsJsonObject("custom").entrySet())
        {
            out.put(seed.getKey(), seed.getValue().getAsString());
        }
        return out;
    }

    /** Every seed a person's colours may hold: those of the conversation, then bars and screens. */
    private static final String[] ALL_SEEDS = AppearanceDocument.ALL_SEEDS;

    @Test
    public void bars_and_screens_derive_as_the_vectors_with_their_warnings_and_fixes() throws IOException
    {
        final JsonObject vectors = vectors();
        final int tolerance = vectors.get("tolerance").getAsInt();
        int cases = 0;
        final Set<String> codes = new HashSet<>();
        final Set<Boolean> blocks = new HashSet<>();
        for (final JsonElement element : vectors.getAsJsonObject("app").getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String base = vector.get("base").getAsString();
            final String variant = vector.get("variant").getAsString();
            final Map<String, String> person = person(vector);
            final String name = base + "-" + variant + " " + person;
            final KqDerive.Custom made = KqDerive.customPalette(base, KqDerive.colours(person, ALL_SEEDS), variant,
                                                                true);
            final JsonObject palette = vector.getAsJsonObject("palette");
            // The roles of a bar are there with a person's bars only.
            assertEquals(name, palette.size(), made.palette.hexes().size());
            assertEquals(name, person.containsKey("bars"), made.palette.bars != null);
            for (final Map.Entry<String, JsonElement> role : palette.entrySet())
            {
                assertNear(name + " " + role.getKey(), KqDerive.parse(role.getValue().getAsString()),
                           made.palette.get(role.getKey()), tolerance);
            }
            final List<KqDerive.Warning> said = made.warnings;
            assertEquals(name + " " + said, vector.getAsJsonArray("warnings").size(), said.size());
            int w = 0;
            for (final JsonElement expectedElement : vector.getAsJsonArray("warnings"))
            {
                final JsonObject expected = expectedElement.getAsJsonObject();
                final KqDerive.Warning warning = said.get(w++);
                final String what = name + " " + warning;
                assertEquals(what, expected.get("code").getAsString(), warning.code);
                assertEquals(what, expected.get("seed").getAsString(), warning.seed);
                assertEquals(what, expected.get("token").getAsString(), warning.token);
                assertEquals(what, expected.get("against").isJsonNull() ? null : expected.get("against").getAsString(),
                             warning.against);
                assertEquals(what, expected.get("value").getAsDouble(), warning.value, 0.002);
                assertEquals(what, expected.get("min").getAsDouble(), warning.minimum, 0);
                if (expected.get("fix").isJsonNull())
                {
                    assertNull(what, warning.fix);
                }
                else
                {
                    assertNotNull(what, warning.fix);
                    assertNear(what + " fix", KqDerive.parse(expected.get("fix").getAsString()), warning.fix,
                               tolerance);
                }
                // A warning of bars or screens says whether it holds Apply; one of the conversation holds it when
                // it cannot be read, as Your colours does.
                assertEquals(what + " blocks", expected.has("blocks") ? expected.get("blocks").getAsBoolean()
                                                                      : KqDerive.UNREADABLE.equals(warning.code),
                             warning.blocks);
                assertEquals(what, expected.has("blocks"), KqDerive.isApp(warning.seed));
                if (expected.has("blocks"))
                {
                    codes.add(warning.code);
                    blocks.add(warning.blocks);
                }
            }
            // Without the fixes the same warnings stand, with none.
            final KqDerive.Custom quick = KqDerive.customPalette(base, KqDerive.colours(person, ALL_SEEDS), variant,
                                                                 false);
            assertEquals(name, said.size(), quick.warnings.size());
            for (int i = 0; i < said.size(); i++)
            {
                assertEquals(said.get(i).code, quick.warnings.get(i).code);
                assertEquals(said.get(i).blocks, quick.warnings.get(i).blocks);
                assertNull(quick.warnings.get(i).fix);
            }
            cases++;
        }
        assertEquals(14, cases);
        assertEquals("the vectors hold every warning of bars and screens",
                     new HashSet<>(Arrays.asList(KqDerive.UNREADABLE, KqDerive.HARD_TO_READ, "meaning", KqDerive.MARKS)),
                     codes);
        assertEquals("some hold Apply and some do not", 2, blocks.size());
    }

    @Test
    public void the_swatches_of_bars_and_screens_are_those_of_the_vectors_exactly() throws IOException
    {
        final JsonObject swatches = vectors().getAsJsonObject("app").getAsJsonObject("swatches");
        int checked = 0;
        for (int s = 0; s < KqDeriveTokens.APP_SEEDS.length; s++)
        {
            final String seed = KqDeriveTokens.APP_SEEDS[s];
            final int[][] made = KqDerive.appSwatches(seed);
            assertEquals(seed, swatches.getAsJsonArray(seed).size(), made.length);
            for (int i = 0; i < made.length; i++)
            {
                final JsonObject expected = swatches.getAsJsonArray(seed).get(i).getAsJsonObject();
                assertEquals(seed + " " + expected, expected.get("light").getAsString(), KqDerive.hex(made[i][0]));
                assertEquals(seed + " " + expected, expected.get("dark").getAsString(), KqDerive.hex(made[i][1]));
                if (i == 0)
                {
                    assertTrue("the neutral pair first", expected.get("hue").isJsonNull());
                }
                else
                {
                    assertEquals(expected.get("hue").getAsDouble(), KqDeriveTokens.APP_SWATCH_HUES[s][i - 1], 0);
                }
                checked++;
            }
        }
        assertEquals(2 * 12, checked);
    }

    /**
     * The colours of the conversation (colours(person): Your colours and the preview of an import, which show no bars
     * and screens before level 5) pass them over, so a palette of them has no role of a bar and is the one it was
     * without them; every seed is taken by colours(person, ALL_SEEDS), as the palettes in force take them (level 4).
     */
    @Test
    public void the_colours_of_the_conversation_pass_bars_and_screens_over()
    {
        final Map<String, String> person = new LinkedHashMap<>();
        person.put("accent", "#2a6fdb");
        person.put("bars", "#e8e0ff");
        person.put("screens", "#fbfcff");
        final Map<String, Integer> inForce = KqDerive.colours(person);
        assertEquals(Arrays.asList("accent"), Arrays.asList(inForce.keySet().toArray()));
        assertEquals(Arrays.asList("accent", "bars", "screens"),
                     Arrays.asList(KqDerive.colours(person, ALL_SEEDS).keySet().toArray()));
        final KqDerive.Custom made = KqDerive.customPalette("air", inForce, "light", false);
        assertNull(made.palette.bars);
        assertFalse(made.palette.hexes().containsKey("bar"));
        final Map<String, String> accentOnly = new LinkedHashMap<>();
        accentOnly.put("accent", "#2a6fdb");
        assertEquals(KqDerive.customPalette("air", KqDerive.colours(accentOnly), "light", false).palette.hexes(),
                     made.palette.hexes());
        try
        {
            made.palette.get("bar");
            fail("a palette without bars has no role of a bar");
        }
        catch (final IllegalArgumentException expected)
        {
            assertTrue(expected.getMessage(), expected.getMessage().contains("bar"));
        }
    }

    /**
     * Task 56, level 4: the palette in force takes a person's screens only while no warning of theirs holds Apply (the
     * guard), on either side, and nowhere the device does not draw them (Android 8 to 10); every other seed, their
     * bars among them, it takes as it is. Against every case of app.custom: whether the screens of a case hold Apply
     * is what its warnings say.
     */
    @Test
    public void the_palette_in_force_leaves_out_screens_that_hold_apply_and_those_not_drawn() throws IOException
    {
        final Set<String> held = new HashSet<>();
        final Set<String> drawn = new HashSet<>();
        for (final JsonElement element : vectors().getAsJsonObject("app").getAsJsonArray("custom"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final String base = vector.get("base").getAsString();
            final String variant = vector.get("variant").getAsString();
            final Map<String, Integer> custom = KqDerive.colours(person(vector), ALL_SEEDS);
            final String name = base + "-" + variant + " " + person(vector);
            boolean holds = false;
            for (final JsonElement warning : vector.getAsJsonArray("warnings"))
            {
                final JsonObject w = warning.getAsJsonObject();
                holds |= "screens".equals(w.get("seed").getAsString()) && w.has("blocks")
                         && w.get("blocks").getAsBoolean();
            }
            final Map<String, Integer> withoutScreens = new LinkedHashMap<>(custom);
            withoutScreens.remove("screens");
            assertEquals(name, holds, KqDerive.screensHoldApply(base, custom, variant));
            assertEquals(name, KqDerive.Seeds.of(base, variant).with(holds ? withoutScreens : custom).colors,
                         KqDerive.drawnSeeds(base, custom, variant, true).colors);
            assertEquals(name + ", screens not drawn", KqDerive.Seeds.of(base, variant).with(withoutScreens).colors,
                         KqDerive.drawnSeeds(base, custom, variant, false).colors);
            if (custom.containsKey("screens"))
            {
                (holds ? held : drawn).add(variant);
            }
        }
        assertEquals("screens held on both sides", new HashSet<>(Arrays.asList("light", "dark")), held);
        assertEquals("screens drawn on every side", new HashSet<>(Arrays.asList("light", "black")), drawn);
        // A warning of the conversation that holds Apply leaves the screens drawn: the guard is theirs alone.
        for (final String[] side : new String[][]{{"light", "#fffcf7"}, {"dark", "#262a30"}})
        {
            final Map<String, String> person = new LinkedHashMap<>();
            person.put("bubble-own", "#777777");
            person.put("screens", side[1]);
            final Map<String, Integer> custom = KqDerive.colours(person, ALL_SEEDS);
            boolean bubbleHolds = false;
            for (final KqDerive.Warning warning : KqDerive.customPalette("air", custom, side[0], false).warnings)
            {
                bubbleHolds |= warning.blocks && "bubble-own".equals(warning.seed);
            }
            assertTrue(side[0] + ": the bubble holds Apply", bubbleHolds);
            assertFalse(side[0], KqDerive.screensHoldApply("air", custom, side[0]));
            assertEquals(side[0], KqDerive.Seeds.of("air", side[0]).with(custom).colors,
                         KqDerive.drawnSeeds("air", custom, side[0], true).colors);
        }
    }

    /** A person's colours over a theme with none of them are the theme's palette. */
    @Test
    public void no_colours_of_a_person_are_the_themes_palette()
    {
        for (final String theme : KqPaletteTokens.THEMES)
        {
            for (final String side : KqPaletteTokens.SIDES)
            {
                final KqDerive.Custom made = KqDerive.customPalette(theme, new LinkedHashMap<>(), side, true);
                assertEquals(theme + side, KqDerive.themePalette(theme, side).hexes(), made.palette.hexes());
                assertTrue(made.warnings.isEmpty());
            }
        }
    }
}
