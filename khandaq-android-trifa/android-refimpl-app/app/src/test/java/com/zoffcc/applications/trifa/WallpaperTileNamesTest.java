package com.zoffcc.applications.trifa;

import android.graphics.Typeface;
import android.text.TextPaint;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): the name of every tile of Chat wallpaper, in every
 * language of the set, stands whole under it, as iOS and the desktop hold: two lines at most, broken between words, no
 * word wider than the tile, in the weight of the tile chosen, on the narrowest tile there is (a phone 320 dp wide).
 * Somali's "Godadka shinnida" and Albanian's "Ngjyrë e njëtrajtshme" were cut at one line. Measured in Plex, the face
 * of the labels; names in a script Plex lacks (Ethiopic, Devanagari, Bengali, Han, Kana) take the phone's own face and
 * are seen on the emulator.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WallpaperTileNamesTest
{
    private static final String RES = "src/main/res/";
    private static final String[] PATTERNS = {"khatam", "honeycomb", "zellij", "dots", "lines", "arcs", "aurora", "dunes",
                                              "brand"};
    private static final String[] KINDS = {"air_wallpaper_none", "air_wallpaper_gradient", "air_wallpaper_radial",
                                           "air_wallpaper_solid", "air_wallpaper_photo"};

    private static File fonts()
    {
        final File here = new File(RES + "font");
        return here.isDirectory() ? here : new File("app/" + RES + "font");
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** A string of a resource folder, unescaped as Android reads it; null when the folder lacks it. */
    private static String string(final String folder, final String file, final String name) throws IOException
    {
        final Path path = Paths.get(RES + folder + "/" + file);
        if (!Files.isRegularFile(path))
        {
            return null;
        }
        final Matcher found = Pattern.compile("<string name=\"" + name + "\"[^>]*>([^<]*)</string>").matcher(
                read(path.toString()));
        return found.find() ? found.group(1).replace("\\'", "'").replace("\\\"", "\"").replace("&amp;", "&") : null;
    }

    /** The names of the tiles in a language: the patterns' and the kinds', English where the folder lacks one. */
    private static List<String> names(final String qualifier) throws IOException
    {
        final String folder = qualifier == null ? "values" : "values-" + qualifier;
        final List<String> names = new ArrayList<>();
        for (final String pattern : PATTERNS)
        {
            final String held = string(folder, "kq_pattern_names.xml", "kq_pattern_" + pattern);
            names.add(held != null ? held : string("values", "kq_pattern_names.xml", "kq_pattern_" + pattern));
        }
        for (final String kind : KINDS)
        {
            final String held = string(folder, "strings_air.xml", kind);
            names.add(held != null ? held : string("values", "strings_air.xml", kind));
        }
        return names;
    }

    /** The face a label draws a name in, the chosen tile's weight; null for a script Plex lacks. */
    private static Typeface face(final String code, final String name)
    {
        boolean arabic = false;
        for (int i = 0; i < name.length(); )
        {
            final int c = name.codePointAt(i);
            final Character.UnicodeScript script = Character.UnicodeScript.of(c);
            if (script == Character.UnicodeScript.ARABIC)
            {
                arabic = true;
            }
            else if (script == Character.UnicodeScript.ETHIOPIC || script == Character.UnicodeScript.DEVANAGARI
                     || script == Character.UnicodeScript.BENGALI || script == Character.UnicodeScript.HAN
                     || script == Character.UnicodeScript.KATAKANA || script == Character.UnicodeScript.HIRAGANA)
            {
                return null;
            }
            i += Character.charCount(c);
        }
        final String file = !arabic ? "ibm_plex_sans_semibold.ttf"
                                    : "sd".equals(code) ? "noto_naskh_arabic_semibold.ttf"
                                                        : "ibm_plex_sans_arabic_semibold.ttf";
        return Typeface.createFromFile(new File(fonts(), file));
    }

    @Test
    public void every_name_of_a_tile_stands_whole_in_every_language() throws IOException
    {
        final int width = AirWallpaperActivity.Grid.cell(
                320 - 2 * Math.round(BubbleTokens.dimension("kq_space_16")),
                Math.round(BubbleTokens.dimension("kq_size_theme_card")),
                Math.round(BubbleTokens.dimension("kq_space_8")));
        assertTrue(String.valueOf(width), width > 0 && width <= 104);
        final List<String> cut = new ArrayList<>();
        int twoLines = 0;
        int measured = 0;
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String code = AppLanguageList.LANGUAGES[i];
            for (final String name : names("en".equals(code) ? null : AppLanguageList.QUALIFIERS[i]))
            {
                final Typeface face = face(code, name);
                if (face == null)
                {
                    continue;
                }
                final TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
                paint.setTypeface(face);
                paint.setTextSize(BubbleTokens.dimension("kq_text_caption"));
                measured++;
                if (!AirYouScreen.labelFits(name, paint, width, 1))
                {
                    twoLines++;
                }
                if (!AirYouScreen.labelFits(name, paint, width, AirWallpaperActivity.TILE_NAME_LINES))
                {
                    cut.add(code + " " + name);
                }
            }
        }
        // Every name cut is named at once.
        assertEquals(new ArrayList<String>(), cut);
        assertTrue("names in a Plex face: " + measured, measured > 400);
        assertTrue("no name takes two lines: the case is not measured", twoLines > 0);
    }

    @Test
    public void the_label_of_a_tile_takes_two_lines_and_no_hyphen() throws IOException
    {
        assertEquals(2, AirWallpaperActivity.TILE_NAME_LINES);
        final String code = read("src/main/java/com/zoffcc/applications/trifa/AirWallpaperActivity.java");
        final int tile = code.indexOf("private View tile(@NonNull final String name");
        final String body = code.substring(tile, code.indexOf("return tile;", tile));
        assertTrue(body.contains("label.setMaxLines(TILE_NAME_LINES);"));
        assertTrue(body.contains("label.setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE);"));
        assertFalse(body.contains("setSingleLine(true)"));
    }
}
