package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.TypedValue;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 2b, part 1): the palettes at run time (design/DESIGN.md, "Themes on the clients"). Every
 * overlay of kq_palettes.xml is the vectors "authored" to the last digit, a document reads as the vectors "documents"
 * (tools/appearance/theme_vectors.json, from derive.py), every activity puts the palette in force on its theme before
 * its views, a colour asked for in code is its attribute in a theme of its side, and Air in force is the colours of
 * kq_colors.xml, as before the palettes. The app's resources are not loaded in the unit tests: the generated files are
 * read as they are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KqPaletteTest
{
    private static final String ROOT = "../../../";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final Pattern STYLE = Pattern.compile("<style name=\"([^\"]+)\" parent=\"\">(.*?)</style>",
                                                         Pattern.DOTALL);
    private static final Pattern ITEM = Pattern.compile("<item name=\"([^\"]+)\">([^<]+)</item>");
    private static final Pattern ATTR = Pattern.compile("<attr name=\"([^\"]+)\" format=\"(\\w+)\" />");

    private static JsonObject vectors() throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(
                new File(ROOT + "tools/appearance/theme_vectors.json").toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    /** The overlays of kq_palettes.xml by their names, each its items by attribute. */
    private static Map<String, Map<String, String>> overlays()
    {
        final Map<String, Map<String, String>> found = new HashMap<>();
        final Matcher style = STYLE.matcher(BubbleTokens.read("src/main/res/values/kq_palettes.xml"));
        while (style.find())
        {
            final Map<String, String> items = new LinkedHashMap<>();
            final Matcher item = ITEM.matcher(style.group(2));
            while (item.find())
            {
                items.put(item.group(1), item.group(2).trim());
            }
            found.put(style.group(1), items);
        }
        return found;
    }

    /** #RRGGBB or Android's #AARRGGBB. */
    private static int androidColor(final String value)
    {
        final long hex = Long.parseLong(value.substring(1), 16);
        return (int) (value.length() == 7 ? 0xFF000000L | hex : hex);
    }

    /** #rrggbb or #rrggbbaa, as tokens.json and the vectors write it. */
    private static int vectorColor(final String value)
    {
        final long hex = Long.parseLong(value.substring(1), 16);
        return (int) (value.length() == 7 ? 0xFF000000L | hex : (hex >>> 8) | ((hex & 0xFF) << 24));
    }

    /** src/main/res: Gradle runs unit tests from the module directory, an IDE may use the project root. */
    private static File resRoot()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File folder = new File(root + "src/main/res");
            if (folder.isDirectory())
            {
                return folder;
            }
        }
        throw new AssertionError("src/main/res not found from " + new File("").getAbsolutePath());
    }

    private static String overlayName(final int theme, final int side)
    {
        final String name = BubbleTokens.name(R.style.class, KqPaletteTokens.OVERLAYS[theme][side]);
        assertNotNull(name);
        return name.replace('_', '.');
    }

    private static String attributeName(final int index)
    {
        final String name = BubbleTokens.name(R.attr.class, KqPaletteTokens.ATTRS[index]);
        assertNotNull(KqPaletteTokens.ROLES[index], name);
        return name;
    }

    @Test
    public void every_overlay_is_the_authored_vectors() throws Exception
    {
        final JsonObject authored = vectors().getAsJsonObject("authored");
        final Map<String, Map<String, String>> overlays = overlays();
        assertEquals(KqPaletteTokens.THEMES.length * KqPaletteTokens.SIDES.length, authored.size());
        assertEquals(authored.size(), overlays.size());
        for (int theme = 0; theme < KqPaletteTokens.THEMES.length; theme++)
        {
            for (int side = 0; side < KqPaletteTokens.SIDES.length; side++)
            {
                final String key = KqPaletteTokens.THEMES[theme] + "-" + KqPaletteTokens.SIDES[side];
                final JsonObject palette = authored.getAsJsonObject(key);
                assertNotNull(key, palette);
                final Map<String, String> items = overlays.get(overlayName(theme, side));
                assertNotNull(overlayName(theme, side), items);
                assertEquals(key, new HashSet<>(Arrays.asList(KqPaletteTokens.ROLES)), palette.keySet());
                assertEquals(key, KqPaletteTokens.ROLES.length + 1, items.size());
                assertEquals(key, side == 0 ? "false" : "true", items.get("kqPaletteNight"));
                for (int role = 0; role < KqPaletteTokens.ROLES.length; role++)
                {
                    final String name = KqPaletteTokens.ROLES[role];
                    final String value = items.get(attributeName(role));
                    assertNotNull(key + " " + name, value);
                    assertEquals(key + " " + name, Integer.toHexString(vectorColor(palette.get(name).getAsString())),
                                 Integer.toHexString(androidColor(value)));
                }
            }
        }
    }

    @Test
    public void every_role_has_its_attribute_and_air_is_the_colours_of_today() throws Exception
    {
        final Map<String, String> declared = new HashMap<>();
        final Matcher attr = ATTR.matcher(BubbleTokens.read("src/main/res/values/kq_attrs.xml"));
        while (attr.find())
        {
            declared.put(attr.group(1), attr.group(2));
        }
        assertEquals(KqPaletteTokens.ROLES.length + 1, declared.size());
        assertEquals("boolean", declared.get("kqPaletteNight"));
        assertEquals(KqPaletteTokens.ROLES.length, KqPaletteTokens.COLORS.length);
        assertEquals(KqPaletteTokens.ROLES.length, KqPaletteTokens.ATTRS.length);
        final Map<String, Map<String, String>> overlays = overlays();
        final Map<String, String> light = overlays.get(overlayName(0, 0));
        final Map<String, String> dark = overlays.get(overlayName(0, 1));
        assertEquals("ThemeOverlay.KQ.Air.Light", overlayName(0, 0));
        for (int role = 0; role < KqPaletteTokens.ROLES.length; role++)
        {
            final String name = KqPaletteTokens.ROLES[role];
            assertEquals(name, "color", declared.get(attributeName(role)));
            final String colour = BubbleTokens.colorName(KqPaletteTokens.COLORS[role]);
            assertEquals("kq_" + name.replace('-', '_'), colour);
            // The palette in force at Air draws what the colour resources of the tokens drew.
            assertEquals(name, BubbleTokens.color(colour, false), androidColor(light.get(attributeName(role))));
            assertEquals(name, BubbleTokens.color(colour, true), androidColor(dark.get(attributeName(role))));
        }
        // A derived role is the Air colour it names: the ground of a conversation is bg. The accent is a colour of its own
        // since the redesign v2 (16.12.2026), the action, no longer the ink.
        assertEquals(BubbleTokens.color("kq_bg", true), BubbleTokens.color("kq_chat_ground", true));
        assertNotEquals(BubbleTokens.color("kq_ink", false), BubbleTokens.color("kq_accent", false));
    }

    @Test
    public void the_apps_themes_stand_on_the_tokens_and_the_screens_name_their_attributes() throws Exception
    {
        // Base.Theme.KQ gives every role its colour resource, which follows the context's own configuration; the app's
        // themes stand on it by day and by night, so a context without an overlay reads Air on its own side.
        final Matcher base = Pattern.compile("<style name=\"Base[.]Theme[.]KQ\" parent=\"[^\"]+\">(.*?)</style>",
                                             Pattern.DOTALL)
                                    .matcher(BubbleTokens.read("src/main/res/values/kq_palettes.xml"));
        assertTrue(base.find());
        final Map<String, String> items = new HashMap<>();
        final Matcher item = ITEM.matcher(base.group(1));
        while (item.find())
        {
            items.put(item.group(1), item.group(2).trim());
        }
        assertEquals(KqPaletteTokens.ROLES.length, items.size());
        for (int role = 0; role < KqPaletteTokens.ROLES.length; role++)
        {
            assertEquals("@color/" + BubbleTokens.colorName(KqPaletteTokens.COLORS[role]), items.get(attributeName(role)));
        }
        for (final String values : new String[]{"values", "values-v27", "values-night"})
        {
            assertTrue(values, BubbleTokens.read("src/main/res/" + values + "/styles.xml")
                                          .contains("<style name=\"Base.AppTheme\" parent=\"Base.Theme.KQ\""));
        }
        for (final String values : new String[]{"values", "values-night"})
        {
            assertTrue(values, BubbleTokens.read("src/main/res/" + values + "/styles.xml")
                                          .contains("<style name=\"AppTheme\" parent=\"Base.AppTheme\">"));
        }

        // A layout, a drawable, a colour list or a style names a token by its attribute, which the palette in force
        // sets; only a <color> alias, which Android cannot point at an attribute, keeps the resource.
        final Set<String> declared = new HashSet<>();
        final Matcher attr = ATTR.matcher(BubbleTokens.read("src/main/res/values/kq_attrs.xml"));
        while (attr.find())
        {
            declared.add(attr.group(1));
        }
        final Pattern resource = Pattern.compile("@color/kq_\\w+");
        final Pattern attribute = Pattern.compile("\\?attr/(kq\\w+)");
        final Pattern comment = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
        // KHANDAQ (05.12.2026): what another process draws (drawnByAnotherProcess) cannot take the palette in force,
        // which is set on our own contexts, nor an attribute of our themes: there the token's colour resource is the one
        // to name, which the system resolves under its own day or night (values-night/kq_colors.xml).
        final Set<String> drawnElsewhere = drawnByAnotherProcess();
        final File[] folders = resRoot().listFiles(File::isDirectory);
        assertNotNull(folders);
        int named = 0;
        for (final File folder : folders)
        {
            final File[] files = folder.listFiles((dir, name) -> name.endsWith(".xml"));
            for (final File file : files == null ? new File[0] : files)
            {
                final String where = folder.getName() + "/" + file.getName();
                // The generated colours and overlays: kq_custom.xml names the tokens' resources, which a person's
                // colours replace at run time (KqCustomColours).
                if (where.endsWith("/kq_colors.xml") || where.equals("values/kq_palettes.xml")
                    || where.equals("values/kq_custom.xml"))
                {
                    continue;
                }
                final String kind = folder.getName().split("-", 2)[0];
                final String own = kind + "/" + file.getName().substring(0, file.getName().length() - ".xml".length());
                final String xml = comment.matcher(new String(Files.readAllBytes(file.toPath()),
                                                              StandardCharsets.UTF_8)).replaceAll("");
                final Matcher token = resource.matcher(xml);
                while (token.find())
                {
                    assertTrue(where + " names " + token.group(),
                               where.equals("values/tg_chat_bubbles.xml") || drawnElsewhere.contains(own));
                }
                final Matcher used = attribute.matcher(xml);
                while (used.find())
                {
                    assertTrue(where + " names an attribute not declared: " + used.group(1),
                               declared.contains(used.group(1)));
                    named++;
                }
            }
        }
        assertTrue("named " + named, named >= 400);
    }

    @Test
    public void what_another_process_draws_names_no_attribute() throws Exception
    {
        // A RemoteViews layout (the custom notification of a call or a group's audio) and an icon handed to a
        // notification are inflated by the system in its own process, under its own theme: ?attr/kq* would not
        // resolve there. They, and every resource they name, keep plain resources.
        final Set<String> drawn = drawnByAnotherProcess();
        assertTrue(drawn.contains("layout/gas_status_bar") && drawn.contains("layout/gas_status_bar_expanded"));
        for (final String resource : drawn)
        {
            for (final File file : filesOf(resource))
            {
                final String xml = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                assertFalse(file.getParentFile().getName() + "/" + file.getName() + " is drawn by another process and "
                            + "names an attribute", xml.contains("?attr/"));
            }
        }
    }

    /**
     * What the system draws in its own process: the RemoteViews layouts and the icons handed to a notification, and every
     * layout, drawable and colour they name, as kind/basename (layout/gas_status_bar), whatever the folder's qualifier.
     */
    private static Set<String> drawnByAnotherProcess() throws Exception
    {
        final StringBuilder code = new StringBuilder();
        final File[] sources = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(sources != null && sources.length > 100);
        for (final File file : sources)
        {
            code.append(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).append('\n');
        }
        final java.util.Deque<String> todo = new java.util.ArrayDeque<>();
        final Matcher remote = Pattern.compile("new RemoteViews\\([^;]*?R\\.layout\\.(\\w+)").matcher(code);
        int layouts = 0;
        while (remote.find())
        {
            todo.add("layout/" + remote.group(1));
            layouts++;
        }
        assertTrue("found " + layouts + " RemoteViews", layouts >= 2);
        final Matcher icon = Pattern.compile(
                "(?:setSmallIcon|setLargeIcon|addAction|Action\\.Builder|setImageViewResource|createWithResource)"
                + "\\([^;]*?R\\.drawable\\.(\\w+)").matcher(code);
        while (icon.find())
        {
            todo.add("drawable/" + icon.group(1));
        }
        final Set<String> seen = new HashSet<>();
        final Pattern named = Pattern.compile("@(layout|drawable|color)/(\\w+)");
        while (!todo.isEmpty())
        {
            final String resource = todo.poll();
            if (!seen.add(resource))
            {
                continue;
            }
            for (final File file : filesOf(resource))
            {
                final Matcher next = named.matcher(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                while (next.find())
                {
                    todo.add(next.group(1) + "/" + next.group(2));
                }
            }
        }
        return seen;
    }

    /** The files of a resource (kind/basename) in every folder of its kind, whatever the qualifier. */
    private static java.util.List<File> filesOf(final String resource)
    {
        final String kind = resource.substring(0, resource.indexOf('/'));
        final java.util.List<File> found = new java.util.ArrayList<>();
        final File[] folders = resRoot().listFiles((dir, name) -> name.equals(kind) || name.startsWith(kind + "-"));
        for (final File folder : folders == null ? new File[0] : folders)
        {
            final File file = new File(folder, resource.substring(kind.length() + 1) + ".xml");
            if (file.isFile())
            {
                found.add(file);
            }
        }
        return found;
    }

    @Test
    public void the_palette_in_force_is_air_on_the_side_of_the_screen()
    {
        // Before a profile opens (ThemeChoiceTest: the profile's theme and black).
        ProfileAppearance.close();
        assertEquals(KqPaletteTokens.OVERLAYS[0][0], KqPalette.overlayInForce(false));
        assertEquals(KqPaletteTokens.OVERLAYS[0][1], KqPalette.overlayInForce(true));
        assertEquals(KqPaletteTokens.OVERLAYS[1][2], KqPalette.overlay("sand", "black"));
        assertEquals(KqPaletteTokens.OVERLAYS[5][1], KqPalette.overlay("contrast", "dark"));
        assertEquals("a theme not known draws as Air", KqPaletteTokens.OVERLAYS[0][1], KqPalette.overlay("dusk", "dark"));
        assertEquals(KqPaletteTokens.OVERLAYS[4][0], KqPalette.overlay("rose", null));
        final Configuration night = new Configuration();
        night.uiMode = Configuration.UI_MODE_TYPE_NORMAL | Configuration.UI_MODE_NIGHT_YES;
        assertTrue(KqPalette.isNight(night));
        night.uiMode = Configuration.UI_MODE_TYPE_NORMAL | Configuration.UI_MODE_NIGHT_NO;
        assertFalse(KqPalette.isNight(night));
    }

    @Test
    public void a_colour_in_code_is_its_attribute_in_a_theme_of_its_side()
    {
        // The platform's own theme stands in for the app's: isLightTheme for the side of the overlay, the colour of
        // its background for a role.
        final Context context = ApplicationProvider.getApplicationContext();
        final Resources.Theme theme = context.getResources().newTheme();
        theme.applyStyle(android.R.style.Theme_Material_Light, true);
        final TypedValue expected = new TypedValue();
        assertTrue(theme.resolveAttribute(android.R.attr.colorBackground, expected, true));
        final TypedValue value = new TypedValue();
        assertTrue(KqPalette.themed(theme, android.R.attr.isLightTheme, android.R.attr.colorBackground, true, value));
        assertEquals(expected.data, value.data);
        assertFalse("a context of the other side reads the resource",
                    KqPalette.themed(theme, android.R.attr.isLightTheme, android.R.attr.colorBackground, false, value));
        assertFalse("a theme without the overlay reads the resource",
                    KqPalette.themed(theme, R.attr.kqPaletteNight, android.R.attr.colorBackground, false, value));
        assertFalse("an attribute that is not a colour",
                    KqPalette.themed(theme, android.R.attr.isLightTheme, android.R.attr.textAppearance, true, value));
        assertFalse(KqPalette.themed(null, android.R.attr.isLightTheme, android.R.attr.colorBackground, true, value));

        // A colour asked for in code: the theme's when the theme is of the side of the context (a dark platform theme,
        // isLightTheme false, in a day configuration), the resource otherwise.
        final Context dark = new android.view.ContextThemeWrapper(context, android.R.style.Theme_Material);
        final TypedValue darkGround = new TypedValue();
        assertTrue(dark.getTheme().resolveAttribute(android.R.attr.colorBackground, darkGround, true));
        assertFalse(KqPalette.isNight(dark.getResources().getConfiguration()));
        final int black = androidx.core.content.ContextCompat.getColor(context, android.R.color.black);
        assertTrue(darkGround.data != black);
        assertEquals(darkGround.data, KqPalette.color(dark, android.R.color.black, android.R.attr.colorBackground,
                                                      android.R.attr.isLightTheme));
        final Context light = new android.view.ContextThemeWrapper(context, android.R.style.Theme_Material_Light);
        assertEquals(black, KqPalette.color(light, android.R.color.black, android.R.attr.colorBackground,
                                            android.R.attr.isLightTheme));

        // Without the overlay (here, the app's resources are not loaded) a token is its colour resource.
        final Context tokens = BubbleTokens.context(context, 1f);
        assertEquals(BubbleTokens.color("kq_bubble_own", false), AirUi.color(tokens, R.color.kq_bubble_own));
        assertEquals(BubbleTokens.color("kq_accent", false), AirUi.color(tokens, R.color.kq_accent));
    }

    @Test
    public void every_activity_puts_the_palette_in_force_before_its_views() throws Exception
    {
        final File[] files = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(files != null && files.length > 100);
        int activities = 0;
        for (final File file : files)
        {
            final String source = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            // Every activity made in the interface size; LinkActivity draws nothing (Theme.NoDisplay).
            // On the second space's context too (task 18, A8: Spaces.wrap).
            if (!source.contains("super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));")
                || file.getName().equals("LinkActivity.java"))
            {
                continue;
            }
            activities++;
            final int apply = source.indexOf("KqPalette.apply(this);");
            assertTrue(file.getName() + " puts the palette in force", apply >= 0);
            final int create = source.indexOf("onCreate(savedInstanceState);");
            assertTrue(file.getName(), create >= 0);
            assertTrue(file.getName() + " puts it before super.onCreate", apply < create);
        }
        assertEquals(6, activities);
    }

    /**
     * KHANDAQ (task 18, A3; docs/DESIGN-spaces.md 7.1): the PIN screens show nothing of the open profile: the system's
     * light or dark, the default palette, the system's text size.
     */
    @Test
    public void the_pin_screens_show_nothing_of_the_open_profile() throws Exception
    {
        final String pin = new String(Files.readAllBytes(new File(JAVA + "PinActivity.java").toPath()),
                                      StandardCharsets.UTF_8);
        assertTrue(pin.contains("protected boolean profileLook()\n    {\n        return false;\n    }"));
        assertTrue(pin.contains("protected boolean beforeProfile()\n    {\n        return true;\n    }"));
        final String activity = new String(Files.readAllBytes(new File(JAVA + "KqActivity.java").toPath()),
                                           StandardCharsets.UTF_8);
        assertTrue(activity.contains("if (!profileLook())\n        {\n            super.attachBaseContext(Spaces.wrap(newBase));"));
        assertTrue(activity.contains("overlay = KqPalette.applyDefault(this);\n            custom = null;"));
        assertTrue(activity.contains("if (overlay != KqPalette.overlayDefault(night))"));
        assertEquals(KqPalette.overlay("air", "dark"), KqPalette.overlayDefault(true));
        assertEquals(KqPalette.overlay("air", "light"), KqPalette.overlayDefault(false));
    }

    @Test
    public void documents_read_as_the_vectors() throws Exception
    {
        int read = 0;
        for (final JsonElement element : vectors().getAsJsonArray("documents"))
        {
            final JsonObject item = element.getAsJsonObject();
            final JsonObject stored = item.getAsJsonObject("document").deepCopy();
            stored.addProperty("format", AppearanceDocument.FORMAT);
            final AppearanceDocument document = AppearanceDocument.read(stored.toString());
            assertNotNull(item.toString(), document);
            Map<String, String> custom = null;
            if (item.get("custom").isJsonObject())
            {
                custom = new HashMap<>();
                for (final Map.Entry<String, JsonElement> seed : item.getAsJsonObject("custom").entrySet())
                {
                    custom.put(seed.getKey(), seed.getValue().getAsString());
                }
            }
            final AppearanceDocument.Theme expected = new AppearanceDocument.Theme(
                    item.get("theme").getAsString(), item.get("base").getAsString(), item.get("variant").getAsString(),
                    custom);
            assertEquals(item.toString(), expected, document.theme(item.get("system_dark").getAsBoolean()));
            read++;
        }
        assertTrue("read " + read, read >= 18);
    }

    /**
     * Task 56 (design/DESIGN.md "Colours of the whole app"): a person's bars and screens of the side in force read as
     * derive.resolve_app reads them (vectors "app"): from the side or the top of custom, #rrggbb only, in lower case,
     * none for an authored theme; the seeds of the conversation read as before, without them.
     */
    @Test
    public void bars_and_screens_of_a_document_read_as_the_vectors() throws Exception
    {
        int read = 0;
        for (final JsonElement element : vectors().getAsJsonObject("app").getAsJsonArray("documents"))
        {
            final JsonObject item = element.getAsJsonObject();
            final JsonObject stored = item.getAsJsonObject("document").deepCopy();
            stored.addProperty("format", AppearanceDocument.FORMAT);
            final AppearanceDocument document = AppearanceDocument.read(stored.toString());
            assertNotNull(item.toString(), document);
            final boolean systemDark = item.get("system_dark").getAsBoolean();
            final AppearanceDocument.Theme theme = document.theme(systemDark);
            assertEquals(item.toString(), item.get("theme").getAsString(), theme.theme);
            assertEquals(item.toString(), item.get("base").getAsString(), theme.base);
            assertEquals(item.toString(), item.get("variant").getAsString(), theme.variant);
            assertEquals(item.toString(), seedsOf(item.get("custom")), theme.custom);
            assertEquals(item.toString(), seedsOf(item.get("app")), document.appSeeds(systemDark));
            read++;
        }
        assertEquals(7, read);
    }

    /**
     * Task 56, level 5: Apply of Your colours writes a person's bars and screens as the screen holds them, as it writes
     * the other seeds: each side its own, the seeds at the top of custom and those not chosen gone, and what a newer
     * version wrote beside them kept. The screen opens with every seed of a side (everySeed), those at the top on a
     * side that is no object, so Apply of what it opened with keeps them where they held.
     */
    @Test
    public void apply_of_your_colours_writes_bars_and_screens_as_the_screen_holds_them()
    {
        final Map<String, String> none = new LinkedHashMap<>();
        final AppearanceDocument top = AppearanceDocument.read(
                "{\"format\":\"" + AppearanceDocument.FORMAT + "\",\"theme\":\"custom\",\"custom\":{\"base\":\"sand\","
                + "\"accent\":\"#00ff00\",\"bars\":\"#FFFFFF\",\"screens\":\"#fffcf7\",\"later\":1}}");
        assertNotNull(top);
        final Map<String, String> opened = new LinkedHashMap<>();
        opened.put("accent", "#00ff00");
        opened.put("bars", "#ffffff");
        opened.put("screens", "#fffcf7");
        assertEquals("the seeds at the top on both sides", opened, top.everySeed("light"));
        assertEquals(opened, top.everySeed("dark"));
        top.setCustom("sand", top.everySeed("light"), top.everySeed("dark"));
        final Map<String, String> both = new LinkedHashMap<>();
        both.put("bars", "#ffffff");
        both.put("screens", "#fffcf7");
        assertEquals(both, top.appSeeds(false));
        assertEquals(both, top.appSeeds(true));
        assertEquals(JsonParser.parseString(
                "{\"base\":\"sand\",\"later\":1,\"light\":{\"accent\":\"#00ff00\",\"bars\":\"#ffffff\",\"screens\":"
                + "\"#fffcf7\"},\"dark\":{\"accent\":\"#00ff00\",\"bars\":\"#ffffff\",\"screens\":\"#fffcf7\"}}"),
                     JsonParser.parseString(top.toJson()).getAsJsonObject().get("custom"));

        // A choice writes what the screen holds: the bars of the light side alone, no screens.
        final Map<String, String> light = new LinkedHashMap<>();
        light.put("accent", "#2A6FDB");
        light.put("bars", "#E8E0FF");
        top.setCustom("sand", light, none);
        final Map<String, String> bars = new LinkedHashMap<>();
        bars.put("bars", "#e8e0ff");
        assertEquals(bars, top.appSeeds(false));
        assertEquals(none, top.appSeeds(true));
        assertEquals(JsonParser.parseString(
                "{\"base\":\"sand\",\"later\":1,\"light\":{\"accent\":\"#2a6fdb\",\"bars\":\"#e8e0ff\"},\"dark\":{}}"),
                     JsonParser.parseString(top.toJson()).getAsJsonObject().get("custom"));

        final AppearanceDocument sides = AppearanceDocument.read(
                "{\"format\":\"" + AppearanceDocument.FORMAT + "\",\"theme\":\"custom\",\"custom\":{\"base\":\"air\","
                + "\"bars\":\"#808080\",\"light\":{\"screens\":\"#FFFCF7\",\"accent\":\"#00ff00\"},"
                + "\"dark\":{\"bars\":\"#262626\",\"glow\":\"#ffffff\"}}}");
        assertNotNull(sides);
        final Map<String, String> lightOpened = new LinkedHashMap<>();
        lightOpened.put("accent", "#00ff00");
        lightOpened.put("screens", "#fffcf7");
        final Map<String, String> darkOpened = new LinkedHashMap<>();
        darkOpened.put("bars", "#262626");
        assertEquals("the bars at the top hold on no side", lightOpened, sides.everySeed("light"));
        assertEquals(darkOpened, sides.everySeed("dark"));
        sides.setCustom("air", sides.everySeed("light"), sides.everySeed("dark"));
        assertEquals(JsonParser.parseString(
                "{\"base\":\"air\",\"light\":{\"accent\":\"#00ff00\",\"screens\":\"#fffcf7\"},\"dark\":"
                + "{\"glow\":\"#ffffff\",\"bars\":\"#262626\"}}"),
                     JsonParser.parseString(sides.toJson()).getAsJsonObject().get("custom"));
        assertEquals(darkOpened, sides.appSeeds(true));
    }

    /** The seeds of a vector by name, or null for JSON's null. */
    private static Map<String, String> seedsOf(final JsonElement element)
    {
        if (!element.isJsonObject())
        {
            return null;
        }
        final Map<String, String> out = new LinkedHashMap<>();
        for (final Map.Entry<String, JsonElement> seed : element.getAsJsonObject().entrySet())
        {
            out.put(seed.getKey(), seed.getValue().getAsString());
        }
        return out;
    }

    @Test
    public void black_is_only_true()
    {
        // A value that only looks like true leaves the dark side as it is: JSON's 1 is a number.
        final Map<String, String> cases = new LinkedHashMap<>();
        cases.put("true", "black");
        cases.put("1", "dark");
        cases.put("\"true\"", "dark");
        cases.put("false", "dark");
        for (final Map.Entry<String, String> item : cases.entrySet())
        {
            final AppearanceDocument document = AppearanceDocument.read(
                    "{\"format\":\"" + AppearanceDocument.FORMAT + "\",\"mode\":\"dark\",\"black\":" + item.getKey()
                    + "}");
            assertNotNull(document);
            assertEquals(item.getKey(), item.getValue(), document.theme(false).variant);
        }
        final AppearanceDocument dusk =
                AppearanceDocument.read("{\"format\":\"" + AppearanceDocument.FORMAT + "\",\"theme\":\"dusk\"}");
        assertNotNull(dusk);
        assertEquals("a theme the tokens do not have reads as Air", "air", dusk.theme(false).theme);
    }
}
