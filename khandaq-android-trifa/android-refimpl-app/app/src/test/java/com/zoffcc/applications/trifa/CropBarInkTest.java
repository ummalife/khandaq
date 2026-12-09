package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (09.12.2026): the bar of the photo crop (uCrop) draws its title, its X and its check in the widget colour
 * of the crop's Options, and black where none is given: on our dark green ground (colorPrimaryDark) they could hardly
 * be read. Every Options the app builds gives the ink of its bar with its ground, the ink of media screens from the
 * design tokens (fixed-white), which stands on that ground at 4.5:1 or more in the light and the dark theme.
 */
public class CropBarInkTest
{
    private static final String JAVA = "src/main/java/";
    private static final String RES = "src/main/res/";
    private static final Pattern OPTIONS = Pattern.compile("UCrop\\.Options (\\w+) = new com\\.yalantis\\.ucrop\\.UCrop\\.Options\\(\\);");

    @Test
    public void every_crop_gives_the_ink_of_its_bar_with_its_ground() throws IOException
    {
        final List<String> found = new ArrayList<>();
        final List<String> wrong = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Paths.get(JAVA)))
        {
            for (final Path file : files.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList()))
            {
                final String source = AppCompatWordsTest.read(file.toString());
                final Matcher made = OPTIONS.matcher(source);
                while (made.find())
                {
                    final String name = made.group(1);
                    final int end = source.indexOf("com.yalantis.ucrop.UCrop.of(", made.end());
                    assertTrue(file + ": the Options are not used", end > made.end());
                    final String block = source.substring(made.end(), end);
                    final String place = file.getFileName() + " " + name;
                    found.add(place);
                    if (!block.contains(name + ".setToolbarColor(getResources().getColor(R.color.colorPrimaryDark))")
                        && !block.contains(name + ".setToolbarColor(context.getResources().getColor(R.color.colorPrimaryDark))"))
                    {
                        wrong.add(place + ": the ground is not colorPrimaryDark");
                    }
                    if (!Pattern.compile(Pattern.quote(name) + "\\.setToolbarWidgetColor\\(AirUi\\.color\\(\\w+, R\\.color\\.kq_fixed_white\\)\\);")
                                .matcher(block).find())
                    {
                        wrong.add(place + ": no ink of fixed-white on the bar");
                    }
                }
            }
        }
        assertEquals("the avatar's crop and the crop of a photo to send", 2, found.size());
        assertEquals(new ArrayList<String>(), wrong);
    }

    /** fixed-white on colorPrimaryDark, as each theme resolves them (values and values-night). */
    @Test
    public void the_ink_stands_on_the_ground_in_both_themes() throws IOException
    {
        for (final String folder : new String[]{"values", "values-night"})
        {
            final int ground = colour(folder, "khandaq_primary_deep");
            final int ink = colour(folder, "kq_fixed_white");
            final double ratio = contrast(ink, ground);
            assertTrue(folder + ": " + ratio, ratio >= 4.5);
        }
        assertTrue(AppCompatWordsTest.read(RES + "values/colors.xml")
                                     .contains("<color name=\"colorPrimaryDark\">@color/khandaq_primary_deep</color>"));
        assertTrue(AppCompatWordsTest.read(RES + "values-night/colors.xml")
                                     .contains("<color name=\"colorPrimaryDark\">@color/khandaq_primary_deep</color>"));
    }

    /** A colour of a folder's colors.xml or kq_colors.xml, #RRGGBB. */
    private static int colour(final String folder, final String name) throws IOException
    {
        for (final String file : new String[]{"colors.xml", "kq_colors.xml"})
        {
            final Matcher m = Pattern.compile("<color name=\"" + name + "\">#([0-9A-Fa-f]{6})</color>")
                                     .matcher(AppCompatWordsTest.read(RES + folder + "/" + file));
            if (m.find())
            {
                return Integer.parseInt(m.group(1), 16);
            }
        }
        throw new AssertionError(folder + ": no " + name);
    }

    /** WCAG 2 contrast of two opaque colours. */
    static double contrast(final int a, final int b)
    {
        final double la = luminance(a);
        final double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(final int rgb)
    {
        return 0.2126 * channel(rgb >> 16) + 0.7152 * channel(rgb >> 8) + 0.0722 * channel(rgb);
    }

    private static double channel(final int value)
    {
        final double c = (value & 0xFF) / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
