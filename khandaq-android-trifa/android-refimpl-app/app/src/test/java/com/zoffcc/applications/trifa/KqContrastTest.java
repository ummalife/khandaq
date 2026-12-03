package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, design/DESIGN.md "Appearance", contrast): KqContrast against the vectors every client shares
 * (tools/appearance/theme_vectors.json, written by build_theme_vectors.py from derive.py), read from the repository,
 * never from a copy: the WCAG ratios, a translucent ground among them, and the automatic ink of a fill.
 */
public class KqContrastTest
{
    private static final String VECTORS = "../../../tools/appearance/theme_vectors.json";
    /** build_theme_vectors.py: a client's ratio passes within 0.01 of the vector's. */
    private static final double RATIO_TOLERANCE = 0.01;

    private static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /** #rrggbb or #rrggbbaa as derive.py parses it, to an ARGB int. */
    private static int argb(final String hex)
    {
        final String digits = hex.substring(1);
        final int rgb = Integer.parseInt(digits.substring(0, 6), 16);
        final int alpha = digits.length() == 8 ? Integer.parseInt(digits.substring(6, 8), 16) : 255;
        return (alpha << 24) | rgb;
    }

    @Test
    public void theRatiosAreThoseOfTheVectors() throws IOException
    {
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("contrast"))
        {
            final JsonObject pair = element.getAsJsonObject();
            final String fg = pair.get("fg").getAsString();
            final String bg = pair.get("bg").getAsString();
            assertEquals(fg + " on " + bg, pair.get("ratio").getAsDouble(),
                         KqContrast.worstContrast(argb(fg), argb(bg)), RATIO_TOLERANCE);
            checked++;
        }
        assertTrue("the vectors hold contrast pairs", checked >= 8);
    }

    @Test
    public void theInkOfAFillIsThatOfTheVectors() throws IOException
    {
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("auto_ink"))
        {
            final JsonObject fill = element.getAsJsonObject();
            final int shown = KqContrast.autoInk(argb(fill.get("fill").getAsString()),
                                                 argb(fill.get("dark").getAsString()),
                                                 argb(fill.get("light").getAsString()));
            assertEquals(fill.get("fill").getAsString(), argb(fill.get("ink").getAsString()), shown);
            checked++;
        }
        assertTrue("the vectors hold fills", checked >= 10);
    }

    @Test
    public void aTranslucentGroundIsJudgedAtItsWorst()
    {
        final int white = argb("#ffffff");
        final int ground = argb("#0a0c1042");
        // Over white the ground is pale, so white words on it are hardly seen: that is the ratio that counts.
        final double overWhite = KqContrast.contrast(white, KqContrast.composite(ground, white));
        assertEquals(overWhite, KqContrast.worstContrast(white, ground), 1e-9);
        assertEquals(1.0, KqContrast.contrast(white, white), 1e-9);
        assertEquals(21.0, KqContrast.contrast(argb("#000000"), white), 1e-9);
    }
}
