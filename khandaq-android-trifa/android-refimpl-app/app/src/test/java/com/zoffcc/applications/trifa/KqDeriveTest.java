package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 2b, part 3, design/DESIGN.md "Your colours"): KqDerive, the port of tools/appearance/derive.py,
 * against the vectors every client shares (tools/appearance/theme_vectors.json, read from the repository): OKLCH and
 * back, the gamut, the 18 authored palettes to the last digit, a person's colours (every colour within the tolerance
 * of the vectors, each warning with its code, seed, token, against and fix) and the swatches of Your colours exactly.
 * The contrast and the automatic ink are KqContrast's (KqContrastTest).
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
