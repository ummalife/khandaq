package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): a person's own colours
 * through the resources on Android 11 and later. The table of their palettes gives each colour kq_custom_* its value
 * by day and by night once a loader lays it over resources (KqColourTable); one loader is made per choice, none before
 * Android 11, and a table that cannot be laid, or whose colours the resources do not give back, leaves the resources
 * as they were with a code in the log (KqCustomColours); the overlay points every role at its colour, and the palette
 * in force puts it on only over a table laid (kq_custom.xml, KqPalette.apply). The app's resources are not loaded in
 * the unit tests: the table's package is the only one of the app's ids, so what a loader gives is read alone; the
 * overlay and its wiring are read as written, and a device puts them together (CustomColoursDeviceTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CustomColoursResourcesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final String CUSTOM = "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{"
                                         + "\"base\":\"sand\",\"light\":{\"accent\":\"%1$s\"},"
                                         + "\"dark\":{\"accent\":\"%2$s\"}}}";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** The tables put into files by the tests' stand-in for the file in memory. */
    private int opened;

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
        KqCustomColours.forget();
        ShadowLog.clear();
        opened = 0;
        KqCustomColours.tableFile = table -> {
            opened++;
            return file(table);
        };
    }

    @After
    public void tearDown()
    {
        KqCustomColours.tableFile = null;
        KqCustomColours.forget();
        ProfileAppearance.close();
    }

    private ParcelFileDescriptor file(final byte[] table) throws IOException
    {
        final File file = folder.newFile();
        Files.write(file.toPath(), table);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** A palette of every role, each colour its own, some of them see-through. */
    private static int[] palette(final int seed)
    {
        final int[] colours = new int[KqPaletteTokens.ROLES.length];
        for (int index = 0; index < colours.length; index++)
        {
            final int alpha = index % 5 == 0 ? 0x80 : 0xff;
            colours[index] = (alpha << 24) | (seed << 16) | (index * 0x0301);
        }
        return colours;
    }

    /** A context of the application drawn by day or by night, with resources of its own. */
    private static Context side(final boolean night)
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final Configuration configuration = new Configuration(app.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                               | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return app.createConfigurationContext(configuration);
    }

    private static void open(final String dayAccent, final String nightAccent)
    {
        ProfileAppearance.open(new ProfileAppearanceTest.Row(String.format(CUSTOM, dayAccent, nightAccent)), null,
                               false);
        assertNotNull(ProfileAppearance.customInForce(false));
        assertNotNull(ProfileAppearance.customInForce(true));
    }

    private static void assertColours(final String side, final Resources resources, final int[] expected)
    {
        for (int index = 0; index < KqPaletteTokens.CUSTOM_COLORS.length; index++)
        {
            assertEquals(side + " " + KqPaletteTokens.ROLES[index], Integer.toHexString(expected[index]),
                         Integer.toHexString(resources.getColor(KqPaletteTokens.CUSTOM_COLORS[index], null)));
        }
    }

    private static boolean found(final Resources resources, final int id)
    {
        try
        {
            resources.getColor(id, null);
            return true;
        }
        catch (Resources.NotFoundException e)
        {
            return false;
        }
    }

    private static String read(final String name)
    {
        return BubbleTokens.read(name);
    }

    @Test
    @Config(sdk = {30, 34})
    public void the_table_gives_every_custom_colour_its_side() throws Exception
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final int[] day = palette(0x11);
        final int[] night = palette(0x77);
        final byte[] table = KqColourTable.write(app.getPackageName(), KqPaletteTokens.CUSTOM_COLORS,
                                                 KqPaletteTokens.CUSTOM_KEYS, day, night);
        final ResourcesLoader loader = new ResourcesLoader();
        try (ParcelFileDescriptor file = file(table))
        {
            loader.addProvider(ResourcesProvider.loadFromTable(file, null));
        }
        final Context byDay = side(false);
        final Context byNight = side(true);
        byDay.getResources().addLoaders(loader);
        byNight.getResources().addLoaders(loader);
        assertColours("by day", byDay.getResources(), day);
        assertColours("by night", byNight.getResources(), night);
    }

    @Test
    public void the_table_refuses_what_it_cannot_write()
    {
        final int[] ids = KqPaletteTokens.CUSTOM_COLORS;
        final String[] keys = KqPaletteTokens.CUSTOM_KEYS;
        final int[] colours = palette(0x22);
        final int type = ids[0] & 0xffff0000;
        final Map<String, Runnable> wrong = new HashMap<>();
        wrong.put("no colours", () -> KqColourTable.write("a.b", new int[0], new String[0], new int[0], new int[0]));
        wrong.put("lengths", () -> KqColourTable.write("a.b", ids, keys, colours, new int[1]));
        wrong.put("another type", () -> KqColourTable.write("a.b", new int[]{ids[0], (type + 0x10000) | 1},
                                                            new String[]{"a", "b"}, new int[2], new int[2]));
        wrong.put("the framework", () -> KqColourTable.write("a.b", new int[]{0x01060000}, new String[]{"a"},
                                                             new int[1], new int[1]));
        wrong.put("an id twice", () -> KqColourTable.write("a.b", new int[]{ids[0], ids[0]},
                                                           new String[]{"a", "b"}, new int[2], new int[2]));
        wrong.put("an empty name", () -> KqColourTable.write("a.b", new int[]{ids[0]}, new String[]{""}, new int[1],
                                                             new int[1]));
        wrong.put("a space", () -> KqColourTable.write("a.b", new int[]{ids[0]}, new String[]{"a b"}, new int[1],
                                                       new int[1]));
        final StringBuilder longName = new StringBuilder();
        while (longName.length() <= KqColourTable.LONGEST_NAME)
        {
            longName.append('a');
        }
        wrong.put("a long name", () -> KqColourTable.write("a.b", new int[]{ids[0]},
                                                           new String[]{longName.toString()}, new int[1], new int[1]));
        wrong.put("a long package", () -> KqColourTable.write(longName.toString(), new int[]{ids[0]},
                                                              new String[]{"a"}, new int[1], new int[1]));
        for (final Map.Entry<String, Runnable> one : wrong.entrySet())
        {
            try
            {
                one.getValue().run();
                fail(one.getKey());
            }
            catch (IllegalArgumentException expected)
            {
                // refused, as it should be
            }
        }
        assertTrue(KqColourTable.write("a.b", ids, keys, colours, colours).length > 0);
    }

    @Test
    public void a_loader_is_made_once_per_choice()
    {
        open("#2e6b5e", "#7fc4b2");
        final Context byDay = side(false);
        assertTrue(KqCustomColours.lay(byDay));
        assertTrue(KqCustomColours.lay(side(true)));
        assertTrue(KqCustomColours.lay(byDay));
        assertEquals("one table for one choice", 1, opened);
        assertTrue("laid", found(byDay.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));

        open("#7a3b5c", "#e0a3c0");
        final Context another = side(true);
        assertTrue(KqCustomColours.lay(another));
        assertEquals("a new choice, a new table", 2, opened);
        assertTrue("laid", found(another.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));

        ProfileAppearance.close();
        assertFalse("no colours of a person in force", KqCustomColours.lay(side(false)));
        assertEquals(2, opened);
    }

    @Test
    @Config(sdk = 27)
    public void older_android_keeps_the_roles_drawn_in_code()
    {
        open("#2e6b5e", "#7fc4b2");
        final Context byDay = side(false);
        assertFalse(KqCustomColours.lay(byDay));
        assertEquals("no table before Android 11", 0, opened);
        assertFalse(found(byDay.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        assertNotNull("the roles drawn in code keep the person's colours", ProfileAppearance.customInForce(false));
    }

    @Test
    public void a_failure_leaves_the_screen_as_before()
    {
        open("#2e6b5e", "#7fc4b2");
        final Context byDay = side(false);
        final Resources resources = byDay.getResources();

        // The file of the table could not be made.
        KqCustomColours.tableFile = table -> {
            throw new IOException("no room");
        };
        assertFalse(KqCustomColours.lay(byDay));
        assertFalse(found(resources, KqPaletteTokens.CUSTOM_COLORS[0]));

        // A table whose colours the resources do not give back as the person's (here those of another choice): the
        // loader is taken off again.
        final byte[] another = KqColourTable.write(byDay.getPackageName(), KqPaletteTokens.CUSTOM_COLORS,
                                                   KqPaletteTokens.CUSTOM_KEYS, palette(0x33), palette(0x44));
        KqCustomColours.tableFile = table -> file(another);
        assertFalse(KqCustomColours.lay(byDay));
        assertFalse(found(resources, KqPaletteTokens.CUSTOM_COLORS[0]));

        // Bytes that are no table: a device refuses them as it reads them (ERROR_LOAD); the sandbox of the tests
        // takes them without a word, and the resources give nothing of them.
        KqCustomColours.tableFile = table -> file(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        assertFalse(KqCustomColours.lay(byDay));
        assertFalse(found(resources, KqPaletteTokens.CUSTOM_COLORS[0]));

        final List<String> said = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("trifa.KqCustomColour"))
        {
            assertEquals(Log.ERROR, item.type);
            assertFalse("no colour in the log", item.msg.contains("#") || item.msg.contains("0x"));
            assertTrue("no cause, which may name a file", item.throwable == null);
            said.add(item.msg);
        }
        assertEquals("each failure said once, by its code",
                     Arrays.asList(KqCustomColours.NOT_LAID + KqCustomColours.ERROR_FILE,
                                   KqCustomColours.NOT_LAID + KqCustomColours.ERROR_READ,
                                   KqCustomColours.NOT_LAID + KqCustomColours.ERROR_READ), said);
    }

    @Test
    public void the_overlay_gives_every_role_its_custom_colour()
    {
        final String custom = XML_COMMENT.matcher(read(RES + "values/kq_custom.xml")).replaceAll(" ");
        final String palettes = read(RES + "values/kq_palettes.xml");
        final int base = palettes.indexOf("<style name=\"Base.Theme.KQ\"");
        final String theme = palettes.substring(base, palettes.indexOf("</style>", base));
        final int start = custom.indexOf("<style name=\"ThemeOverlay.KQ.Custom\" parent=\"\">");
        assertTrue(start >= 0);
        final String overlay = custom.substring(start, custom.indexOf("</style>", start));
        assertFalse("the side stays the palette's", overlay.contains("kqPaletteNight"));
        final Matcher item = Pattern.compile("<item name=\"(kq\\w+)\">@color/kq_(\\w+)</item>").matcher(theme);
        int roles = 0;
        while (item.find())
        {
            final String colour = "kq_custom_" + item.group(2);
            assertTrue(colour, custom.contains("<color name=\"" + colour + "\">@color/kq_" + item.group(2)
                                               + "</color>"));
            assertTrue(item.group(1), overlay.contains("<item name=\"" + item.group(1) + "\">@color/" + colour
                                                       + "</item>"));
            roles++;
        }
        assertEquals(KqPaletteTokens.ROLES.length, roles);
        assertEquals(roles, overlay.split("<item ", -1).length - 1);
        assertEquals(KqPaletteTokens.ROLES.length, KqPaletteTokens.CUSTOM_COLORS.length);
        for (int index = 0; index < KqPaletteTokens.ROLES.length; index++)
        {
            assertEquals("kq_custom_" + KqPaletteTokens.ROLES[index].replace('-', '_'),
                         KqPaletteTokens.CUSTOM_KEYS[index]);
        }
        // A colour of no side in the app: the table's colours of a side are then the closer match.
        final File[] folders = new File(new File(RES).isDirectory() ? RES : "app/" + RES).listFiles(File::isDirectory);
        assertNotNull(folders);
        for (final File values : folders)
        {
            if (values.getName().startsWith("values") && !values.getName().equals("values"))
            {
                assertFalse(values.getName(), new File(values, "kq_custom.xml").exists());
            }
        }
    }

    @Test
    public void the_palette_in_force_puts_the_loader_then_the_overlay()
    {
        final String palette = read(JAVA + "KqPalette.java");
        final int apply = palette.indexOf("static int apply(@NonNull final Activity activity)");
        final int applyDefault = palette.indexOf("static int applyDefault(@NonNull final Activity activity)");
        assertTrue(apply > 0 && applyDefault > apply);
        final String put = palette.substring(apply, palette.indexOf("\n    }\n", apply)).replaceAll("\\s+", " ");
        assertTrue(put, put.contains("activity.getTheme().applyStyle(overlay, true); "
                                     + "if (KqCustomColours.lay(activity)) "
                                     + "{ activity.getTheme().applyStyle(KqPaletteTokens.CUSTOM_OVERLAY, true); }"));
        final String lock = palette.substring(applyDefault, palette.indexOf("\n    }\n", applyDefault));
        assertFalse("the lock shows no colours of a space", lock.contains("KqCustomColours")
                                                             || lock.contains("CUSTOM_OVERLAY"));
        // The colours in force are laid in two places: over an activity's resources (above), and over those of a
        // context drawn on a side of its own (Themed.everyRoleInForce, CustomColoursThemedTest).
        assertEquals("two places lay the colours in force", 2,
                     palette.split("KqCustomColours\\.lay\\(", -1).length - 1);
    }
}
