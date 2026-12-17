package com.zoffcc.applications.trifa;

import com.google.gson.JsonObject;

import org.junit.Test;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, design/DESIGN.md "Media screens"): the viewers of a photo, a video and a PDF, the preview of a
 * send and the drawing on a photo are drawn in the dark side of the theme in force whatever the app's mode, as the kit
 * draws them. Each asks for it (KqActivity.drawnDark); KqActivity then takes the night resources before AppCompat makes
 * its base context, so KqPalette.apply puts on the overlay of the dark side (black with the black background) and the
 * person's dark colours: the kqAccent of these screens is the accent of the dark palette, not that of the day. Unit
 * tests have no app resources, so the wiring is read in the source and the overlays in kq_palettes.xml.
 */
public class MediaScreensDarkTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String[] SCREENS = {"ImageviewerActivity", "ImageviewerActivity_SD", "MediaViewerActivity",
                                             "PdfViewerActivity", "MediaSendPreviewActivity", "PhotoMarkupActivity"};
    private static final String DARK = "protected boolean drawnDark()\n    {\n        return true;\n    }";
    private static final Pattern STYLE = Pattern.compile("<style name=\"([^\"]+)\" parent=\"\">(.*?)</style>",
                                                         Pattern.DOTALL);
    private static final Pattern ACCENT = Pattern.compile("<item name=\"kqAccent\">([^<]+)</item>");

    @Test
    public void every_media_screen_is_drawn_dark()
    {
        for (final String screen : SCREENS)
        {
            final String source = BubbleTokens.read(JAVA + screen + ".java");
            assertTrue(screen, source.contains("public class " + screen + " extends KqActivity"));
            assertTrue(screen + " is drawn dark", source.contains(DARK));
        }
        final String manifest = BubbleTokens.read("src/main/AndroidManifest.xml");
        for (final String screen : SCREENS)
        {
            assertTrue(screen + " is a screen of the app",
                       manifest.contains("android:name=\"com.zoffcc.applications.trifa." + screen + "\""));
        }
    }

    @Test
    public void a_screen_drawn_dark_takes_the_night_before_its_palette()
    {
        final String activity = BubbleTokens.read(JAVA + "KqActivity.java");
        assertTrue(activity.contains("protected boolean drawnDark()\n    {\n        return false;\n    }"));
        final String ask = "getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);";
        final int night = activity.indexOf("if (drawnDark())\n        {\n            " + ask);
        assertTrue("the night is asked for", night >= 0);
        final int attach = activity.indexOf("super.attachBaseContext(");
        assertTrue("before AppCompat makes the base context", attach > night);
        final int palette = activity.indexOf("overlay = KqPalette.apply(this);");
        final int custom = activity.indexOf(
                "custom = ProfileAppearance.customInForce(KqPalette.isNight(getResources().getConfiguration()));");
        assertTrue("the palette of the side the configuration draws, and the person's colours of that side",
                   palette > attach && custom > palette);
        final String kqPalette = BubbleTokens.read(JAVA + "KqPalette.java");
        assertTrue(kqPalette.contains(
                "final int overlay = overlayInForce(isNight(activity.getResources().getConfiguration()));"));
    }

    @Test
    public void the_night_overlay_of_every_theme_holds_the_accent_of_its_dark_side() throws IOException
    {
        final String palettes = BubbleTokens.read("src/main/res/values/kq_palettes.xml");
        final JsonObject authored = KqContrastTest.vectors().getAsJsonObject("authored");
        int checked = 0;
        for (int t = 0; t < KqPaletteTokens.THEMES.length; t++)
        {
            final String theme = KqPaletteTokens.THEMES[t];
            final String day = accentOf(palettes, theme, "light");
            for (final String side : new String[]{"dark", "black"})
            {
                assertEquals(KqPaletteTokens.OVERLAYS[t][side.equals("dark") ? 1 : 2], KqPalette.overlay(theme, side));
                final String accent = accentOf(palettes, theme, side);
                final String expected = authored.getAsJsonObject(theme + "-" + side).get("accent").getAsString();
                assertEquals(theme + "-" + side, expected.toUpperCase(Locale.ROOT), accent.toUpperCase(Locale.ROOT));
                if (theme.equals("air"))
                {
                    assertNotEquals("Air's night accent is not its day accent", day, accent);
                }
                checked++;
            }
        }
        assertEquals(2 * KqPaletteTokens.THEMES.length, checked);
    }

    /** The kqAccent of the overlay ThemeOverlay.KQ.Theme.Side, as #RRGGBB. */
    private static String accentOf(final String palettes, final String theme, final String side)
    {
        final String name = "ThemeOverlay.KQ." + capital(theme) + "." + capital(side);
        final Matcher style = STYLE.matcher(palettes);
        while (style.find())
        {
            if (style.group(1).equals(name))
            {
                final Matcher accent = ACCENT.matcher(style.group(2));
                assertTrue(name + " sets kqAccent", accent.find());
                return accent.group(1).trim();
            }
        }
        throw new AssertionError("no overlay " + name);
    }

    private static String capital(final String word)
    {
        return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
    }
}
