package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): a context drawn on a
 * side of its own (KqPalette.Themed) gets a person's colours on every role on Android 11 and later, not only on the
 * roles drawn in code. The system makes its resources anew for its configuration, without the table laid over the
 * activity's, so it lays one over them itself: a dialog, a sheet or a menu over a media screen (AirUi.appThemed) and
 * the tile of a call (AirCallStageController.darkContext) the table in force, read on their side; the preview of Your
 * colours and of an imported look the table of the palette shown. The app's resources are not loaded in the unit
 * tests, so what is read here is the table over a context's own resources and the palette it holds; that its theme
 * points every role at the table after its overlays is read in the code as written, and a device draws them
 * (CustomColoursDeviceTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CustomColoursThemedTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String CUSTOM = "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{"
                                         + "\"base\":\"sand\",\"light\":{\"accent\":\"%1$s\"},"
                                         + "\"dark\":{\"accent\":\"%2$s\"}}}";
    private static final String AUTHORED = "{\"format\":\"khandaq-appearance\",\"theme\":\"sand\"}";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** The tables put into files by the tests' stand-in for the file in memory. */
    private int opened;

    /** A screen that holds a person's colours of its side, as every KqActivity does. */
    private static final class Screen extends ContextWrapper implements KqPalette.Holder
    {
        @Nullable
        private final int[] palette;

        Screen(@NonNull final Context base, @Nullable final int[] palette)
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

    /** A context of the application drawn by day or by night, with resources of its own. */
    private static Context side(final boolean night)
    {
        final Context app = ApplicationProvider.getApplicationContext();
        final Configuration configuration = new Configuration(app.getResources().getConfiguration());
        configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                               | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        return app.createConfigurationContext(configuration);
    }

    private static void open(final String json)
    {
        ProfileAppearance.open(new ProfileAppearanceTest.Row(json), null, false);
    }

    private static void openCustom()
    {
        open(String.format(CUSTOM, "#2e6b5e", "#7fc4b2"));
        assertNotNull(ProfileAppearance.customInForce(false));
        assertNotNull(ProfileAppearance.customInForce(true));
    }

    private static void assertColours(final String what, final Resources resources, final int[] expected)
    {
        for (int index = 0; index < KqPaletteTokens.CUSTOM_COLORS.length; index++)
        {
            assertEquals(what + " " + KqPaletteTokens.ROLES[index], Integer.toHexString(expected[index]),
                         Integer.toHexString(resources.getColor(KqPaletteTokens.CUSTOM_COLORS[index], null)));
        }
    }

    /** A palette of test colours, some of them see-through, none of them a person's. */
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

    /** The code of a member from its signature to the end of its body, at the indent of its closing brace. */
    private static String body(final String file, final String signature, final String indent)
    {
        final String source = BubbleTokens.read(JAVA + file);
        final int start = source.indexOf(signature);
        assertTrue(file + ": " + signature, start >= 0);
        final int end = source.indexOf("\n" + indent + "}\n", start);
        assertTrue(file + ": the end of " + signature, end > start);
        return bare(source.substring(start, end));
    }

    private static String bare(final String code)
    {
        return code.replaceAll("//[^\n]*", "").replaceAll("\\s+", "");
    }

    // ---- the table in force over a context of its own side ----

    /**
     * A dialog, a sheet or a menu over a media screen is built on AirUi.appThemed, a context of the app's theme on the
     * side the screen draws (dark since the redesign v2, and AppCompat keeps a dialog's delegate in its activity's
     * night mode). It holds the screen's colours for the roles drawn in code; the table in force goes over its own
     * resources too, read by night, and the context of the dialog made over it reads the same. Before, its resources
     * had no table, and every role drawn from its theme was the base's.
     */
    @Test
    public void a_dialog_over_a_media_screen_reads_the_persons_colours_of_its_side()
    {
        openCustom();
        final int[] night = ProfileAppearance.customInForce(true);
        final Context themed = AirUi.appThemed(new Screen(side(true), night));
        assertSame("the dialog holds the screen's colours", night, KqPalette.customOf(themed));
        assertTrue("the table over the dialog's own resources",
                   found(themed.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        assertColours("a dialog over a media screen", themed.getResources(), night);
        assertColours("the context of the dialog made over it",
                      new android.view.ContextThemeWrapper(themed, 0).getResources(), night);
        final Context next = AirUi.appThemed(new Screen(side(true), night));
        assertColours("the next dialog", next.getResources(), night);
        assertEquals("the table in force, written once", 1, opened);

        final String made = body("AirUi.java", "static Context appThemed(final Context base)", "    ");
        assertTrue(made, made.contains("themed.layInForce();"
                                       + "themed.getTheme().applyStyle(KqPalette.overlayInForce(night),true);"
                                       + "returnthemed.everyRole();"));

        // An authored theme: no colours of a person, no table, as before.
        ProfileAppearance.close();
        open(AUTHORED);
        final Context authored = AirUi.appThemed(new Screen(side(true), null));
        assertNull(KqPalette.customOf(authored));
        assertFalse(found(authored.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
    }

    /**
     * The tile of a call is drawn by night whatever the side of the call's screen (AirCallStageController.darkContext).
     * Made in the app's theme and the palette in force on its dark side, it holds the person's dark colours and reads
     * them on every role. Before, it was a context made dark on purpose that held none: the tile drew the base's
     * dark side, its accent among them, in code and in its theme alike.
     */
    @Test
    public void the_tile_of_a_call_holds_and_reads_the_persons_dark_colours()
    {
        openCustom();
        final int[] night = ProfileAppearance.customInForce(true);
        final Context tile = AirCallStageController.darkContext(side(false));
        assertTrue("the tile by night", KqPalette.isNight(tile.getResources().getConfiguration()));
        assertSame("the tile holds the person's dark colours", night, KqPalette.customOf(tile));
        assertTrue("the table over the tile's own resources",
                   found(tile.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        assertColours("the tile of a call", tile.getResources(), night);
        assertEquals("the table in force, written once", 1, opened);

        final String made = body("AirCallStageController.java", "static Context darkContext(final Context base)",
                                 "    ");
        assertTrue(made, made.contains(
                "finalKqPalette.Themeddark=newKqPalette.Themed(base,R.style.AppTheme,true,"
                + "ProfileAppearance.customInForce(true));"));
        assertTrue(made, made.contains("dark.layInForce();"
                                       + "dark.getTheme().applyStyle(KqPalette.overlayInForce(true),true);"
                                       + "returndark.everyRole();"));

        ProfileAppearance.close();
        open(AUTHORED);
        final Context authored = AirCallStageController.darkContext(side(false));
        assertNull(KqPalette.customOf(authored));
        assertFalse(found(authored.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
    }

    // ---- the table of a preview ----

    /**
     * The preview of a screen has one table (KqCustomColours.Preview): the palette shown, the same by day and by
     * night, written once per palette. Another palette is written into the same loader and the old table is closed, so
     * a preview made again at every choice piles up neither loaders nor tables. The table in force stays as it was.
     */
    @Test
    public void a_preview_keeps_one_table_a_new_palette_replaces_it()
    {
        openCustom();
        assertTrue(KqCustomColours.lay(side(false)));
        assertEquals("the table in force", 1, opened);

        final KqCustomColours.Preview preview = new KqCustomColours.Preview();
        final int[] first = palette(0x33);
        final Context byDay = side(false);
        assertTrue(preview.lay(byDay, first));
        assertColours("the preview by day", byDay.getResources(), first);
        final Context byNight = side(true);
        assertTrue(preview.lay(byNight, first));
        assertColours("the preview by night", byNight.getResources(), first);
        assertEquals("one table for one palette", 2, opened);
        final ResourcesLoader loader = (ResourcesLoader) preview.loader;
        assertNotNull(loader);
        final ResourcesProvider old = loader.getProviders().get(0);

        final int[] second = palette(0x44);
        final Context next = side(true);
        assertTrue(preview.lay(next, second));
        assertColours("another palette", next.getResources(), second);
        assertEquals("a new palette, a new table", 3, opened);
        assertSame("one loader for the screen", loader, preview.loader);
        assertEquals("one table in it", 1, loader.getProviders().size());
        assertThrows("the old table closed", IllegalStateException.class,
                     () -> new ResourcesLoader().addProvider(old));

        final Context screen = side(false);
        assertTrue(KqCustomColours.lay(screen));
        assertEquals("the table in force, not written again", 3, opened);
        assertColours("the table in force", screen.getResources(), ProfileAppearance.customInForce(false));
    }

    /**
     * A preview's table that the resources do not give back as written is taken off again and forgotten, so the next
     * try writes it anew; the log says the failure by its code alone, as for the table in force.
     */
    @Test
    public void a_preview_whose_table_cannot_be_read_stays_as_before()
    {
        final KqCustomColours.Preview preview = new KqCustomColours.Preview();
        final Context byDay = side(false);
        final byte[] another = KqColourTable.write(byDay.getPackageName(), KqPaletteTokens.CUSTOM_COLORS,
                                                   KqPaletteTokens.CUSTOM_KEYS, palette(0x55), palette(0x55));
        KqCustomColours.tableFile = table -> {
            opened++;
            return file(another);
        };
        assertFalse(preview.lay(byDay, palette(0x33)));
        assertFalse("no table left", found(byDay.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        assertNull("its loader forgotten", preview.loader);

        KqCustomColours.tableFile = table -> {
            opened++;
            return file(table);
        };
        final Context again = side(false);
        assertTrue(preview.lay(again, palette(0x33)));
        assertEquals("written anew", 2, opened);
        assertColours("the preview", again.getResources(), palette(0x33));

        final List<String> said = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("trifa.KqCustomColour"))
        {
            assertEquals(Log.ERROR, item.type);
            assertTrue("no cause, which may name a file", item.throwable == null);
            said.add(item.msg);
        }
        assertEquals("the failure said once, by its code",
                     Collections.singletonList(KqCustomColours.NOT_LAID + KqCustomColours.ERROR_READ), said);
    }

    /**
     * Android 10 has no loaders: a context of its own side keeps the person's colours on the roles drawn in code, no
     * table is written and no class of the loaders is touched.
     */
    @Test
    @Config(sdk = 29)
    public void before_android_11_a_context_of_its_own_side_keeps_the_roles_drawn_in_code()
    {
        openCustom();
        final int[] night = ProfileAppearance.customInForce(true);
        final Context themed = AirUi.appThemed(new Screen(side(true), night));
        assertSame("a dialog over a media screen", night, KqPalette.customOf(themed));
        assertFalse(found(themed.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        final Context tile = AirCallStageController.darkContext(side(false));
        assertSame("the tile of a call", night, KqPalette.customOf(tile));
        assertFalse(found(tile.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        final KqCustomColours.Preview preview = new KqCustomColours.Preview();
        final Context shown = new KqPalette.Themed(side(false), 0, false, night).lay(preview).everyRole();
        assertSame("a preview", night, KqPalette.customOf(shown));
        assertFalse(found(shown.getResources(), KqPaletteTokens.CUSTOM_COLORS[0]));
        assertNull(preview.loader);
        assertEquals("no table before Android 11", 0, opened);
    }

    // ---- the wiring, read as written ----

    /**
     * The preview of Your colours is made again at every choice: its context lays the palette edited from the screen's
     * own table (KqCustomColours.Preview), one loader for the screen.
     */
    @Test
    public void the_preview_of_your_colours_lays_its_palette_from_the_screens_table()
    {
        final String screen = bare(BubbleTokens.read(JAVA + "AirColoursActivity.java"));
        assertTrue("one table for the screen",
                   screen.contains("privatefinalKqCustomColours.PreviewpreviewTable=newKqCustomColours.Preview();"));
        assertTrue("the preview in the palette shown on every role, with the bars shown", screen.contains(
                "finalContextthemed=newKqPalette.Themed(this,KqPalette.overlay(model.base,model.editedVariant()),"
                + "model.editingDark(),palette).bars(model.shownBars()).lay(previewTable).everyRole();"));
        assertTrue("the palette as the device draws it", screen.contains("finalint[]palette=model.shownPalette();"));
    }

    /**
     * The preview of an imported look does the same with the look's palette, when it has a person's colours, and with
     * its bars, both as the device will draw them once the look is applied (task 56, level 5).
     */
    @Test
    public void the_preview_of_an_imported_look_lays_its_palette_from_the_screens_table()
    {
        final String screen = bare(BubbleTokens.read(JAVA + "AirAppearanceImportActivity.java"));
        assertTrue("one table for the screen",
                   screen.contains("privatefinalKqCustomColours.PreviewpreviewTable=newKqCustomColours.Preview();"));
        assertTrue("the preview in the look's palette on every role, with its bars", screen.contains(
                "finalContextthemed=newKqPalette.Themed(this,KqPalette.overlay(theme.base,theme.variant),night,"
                + "drawn!=null?palette:null).bars(drawn!=null?drawn.bars:null).lay(previewTable).everyRole();"));
        assertTrue("as the device will draw it", screen.contains(
                "finalKqDerive.Palettedrawn=ProfileAppearance.drawnOf(document,theme.variant);finalint[]palette="
                + "drawn!=null?drawn.colors:KqDerive.themePalette(theme.base,theme.variant).colors;"));
    }

    /**
     * A context of its own side points every role at the person's colours only over a table laid, and only when it
     * holds a palette: a context of an authored theme stays on its overlay. The table goes over its resources before
     * its theme is made, and the roles point at it after its overlays.
     */
    @Test
    public void a_context_of_its_own_side_points_its_roles_only_over_its_table()
    {
        final String inForce = body("KqPalette.java", "Themed layInForce()", "        ");
        assertTrue(inForce, inForce.contains("laid=palette!=null&&KqCustomColours.lay(this);returnthis;"));
        final String shown = body("KqPalette.java", "Themed lay(@NonNull final KqCustomColours.Preview table)",
                                  "        ");
        assertTrue(shown, shown.contains("laid=palette!=null&&table.lay(this,palette);returnthis;"));
        final String every = body("KqPalette.java", "Themed everyRole()", "        ");
        assertTrue(every, every.contains("if(laid){getTheme().applyStyle(KqPaletteTokens.CUSTOM_OVERLAY,true);}"
                                         + "returnthis;"));
    }
}
