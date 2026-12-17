package com.zoffcc.applications.trifa;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import androidx.appcompat.app.AppCompatDelegate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 2b, part 2, design/DESIGN.md "Themes on the clients"): the six themes and black on Android.
 * The theme and black are the profile's; a card previews its theme on the whole screen and nothing is written until
 * Apply, Cancel puts the theme in force back; Restore writes a new profile's document and keeps the keys this version
 * does not know; the palette in force follows the profile's theme, the mode, the system and black; the theme names are
 * those of tokens.json in the four languages. The app's resources are not loaded in the unit tests: the screen is
 * checked in its source and on a device, and the palettes are drawn here from the overlays as they are written
 * (KHANDAQ_SHOTS, when set, is the folder the pictures go to).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ThemeChoiceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Before
    public void setUp()
    {
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    private static final Pattern STRING = Pattern.compile("<string name=\"([^\"]+)\">([^<]*)</string>");

    /** The strings of a file under res/ by their names, as they are written. */
    private static Map<String, String> strings(final String name)
    {
        final Map<String, String> found = new HashMap<>();
        final Matcher matcher = STRING.matcher(BubbleTokens.read("src/main/res/" + name));
        while (matcher.find())
        {
            found.put(matcher.group(1), matcher.group(2));
        }
        return found;
    }

    private static AppearanceDocument document(final String json)
    {
        final AppearanceDocument read = AppearanceDocument.read(json);
        assertTrue(json, read != null);
        return read;
    }

    @Test
    public void the_theme_and_black_write_only_what_reads_differently() throws Exception
    {
        final AppearanceDocument fresh = new AppearanceDocument();
        assertEquals("air", fresh.theme());
        assertFalse(fresh.black());
        fresh.setTheme("air");
        assertEquals("a missing key is written", "air", new JSONObject(fresh.toJson()).getString("theme"));
        fresh.setBlack(false);
        assertFalse(new JSONObject(fresh.toJson()).getBoolean("black"));

        // A value this version does not know reads as Air and stays until another theme is chosen.
        final AppearanceDocument newer = document(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"dusk\",\"black\":\"yes\"}");
        assertEquals("air", newer.theme());
        newer.setTheme("air");
        newer.setBlack(false);
        assertEquals("dusk", new JSONObject(newer.toJson()).getString("theme"));
        assertEquals("yes", new JSONObject(newer.toJson()).getString("black"));
        newer.setTheme("sand");
        newer.setBlack(true);
        assertEquals("sand", newer.theme());
        assertTrue(newer.black());
        assertEquals("sand", new JSONObject(newer.toJson()).getString("theme"));
        assertTrue(new JSONObject(newer.toJson()).getBoolean("black"));

        // The person's colours stay when an authored theme is chosen, so "Your colours" finds them again.
        final AppearanceDocument custom = document("{\"format\":\"khandaq-appearance\",\"theme\":\"custom\","
                                                   + "\"custom\":{\"base\":\"ink\",\"accent\":\"#123456\"}}");
        assertEquals("custom", custom.theme());
        custom.setTheme("rose");
        final JSONObject kept = new JSONObject(custom.toJson());
        assertEquals("rose", kept.getString("theme"));
        assertEquals("#123456", kept.getJSONObject("custom").getString("accent"));
        assertEquals("ink", kept.getJSONObject("custom").getString("base"));
    }

    @Test
    public void restore_is_a_new_profiles_document_with_the_keys_not_known_kept() throws Exception
    {
        final AppearanceDocument full = document(
                "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\",\"theme\":\"ink\",\"black\":true,"
                + "\"custom\":{\"base\":\"sand\",\"accent\":\"#112233\"},\"background\":{\"kind\":\"pattern\"},"
                + "\"chats\":{\"AB\":{\"kind\":\"solid\"}},\"density\":\"regular\","
                + "\"type\":{\"message\":1.5,\"interface\":1.25,\"weight\":\"heavier\",\"spacing\":\"relaxed\","
                + "\"families\":{\"latin\":\"system\",\"arabic\":\"naskh\",\"hebrew\":\"x\"},\"newer\":2},"
                + "\"x-newer\":{\"a\":[1,2]},\"sync\":\"later\"}");
        final JSONObject restored = new JSONObject(full.restored().toJson());
        final JSONObject expected = new JSONObject(AppearanceDocument.newProfile().toJson());
        expected.put("x-newer", new JSONObject("{\"a\":[1,2]}"));
        expected.put("sync", "later");
        assertEquals(expected.toString(), restored.toString());
        // What it reads as: what a new profile starts with.
        final AppearanceDocument read = document(restored.toString());
        assertEquals("system", read.mode());
        assertEquals("air", read.theme());
        assertFalse(read.black());
        assertEquals(AppearanceDocument.DENSITY_COMPACT, read.density());
        assertEquals(1f, read.messageSize(), 0f);
        assertEquals(1f, read.interfaceSize(), 0f);
        assertFalse(read.heavier());
        assertEquals(KqTypeScale.Spacing.NORMAL, read.spacing());
        assertEquals(AppearanceDocument.FACE_PLEX, read.latin());
        assertEquals(AppearanceDocument.FACE_PLEX, read.arabic());
        for (final String gone : new String[]{"custom", "background", "chats", "black", "theme"})
        {
            assertFalse(gone, restored.has(gone));
        }
        // The source it is made from is left as it was.
        assertEquals("ink", new JSONObject(full.toJson()).getString("theme"));
    }

    @Test
    public void a_new_profile_starts_with_the_document_restore_writes() throws Exception
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, ProfileAppearance.DARK, true);
        assertEquals(AppearanceDocument.newProfile().toJson(), row.json);
        assertEquals(1, row.writes);
    }

    @Test
    public void a_preview_writes_nothing_until_apply_and_cancel_puts_the_theme_back() throws Exception
    {
        assertFalse("nothing to preview before a profile opens", ProfileAppearance.previewTheme("sand"));
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, true);
        final String stored = row.json;
        final int writes = row.writes;
        assertEquals("air", ProfileAppearance.theme());
        assertNull(ProfileAppearance.preview());

        assertTrue(ProfileAppearance.previewTheme("sand"));
        assertEquals("sand", ProfileAppearance.preview());
        assertEquals("sand", ProfileAppearance.paletteTheme());
        assertEquals("the profile's theme stays", "air", ProfileAppearance.theme());
        assertFalse("the same card again changes nothing", ProfileAppearance.previewTheme("sand"));
        assertTrue("a third card previews that one", ProfileAppearance.previewTheme("ink"));
        assertEquals("ink", ProfileAppearance.paletteTheme());
        assertTrue("the card in force is Cancel", ProfileAppearance.previewTheme("air"));
        assertNull(ProfileAppearance.preview());
        assertEquals("air", ProfileAppearance.paletteTheme());
        assertFalse("the card in force without a preview changes nothing", ProfileAppearance.previewTheme("air"));
        assertEquals("nothing was written", stored, row.json);
        assertEquals(writes, row.writes);

        assertTrue(ProfileAppearance.previewTheme("rose"));
        assertTrue(ProfileAppearance.cancelPreview());
        assertFalse(ProfileAppearance.cancelPreview());
        assertEquals("air", ProfileAppearance.paletteTheme());
        assertFalse("Apply without a preview writes nothing", ProfileAppearance.applyPreview());
        assertEquals(stored, row.json);

        // The mode and black keep a preview that is open.
        assertTrue(ProfileAppearance.previewTheme("emerald"));
        ProfileAppearance.choose(ProfileAppearance.DARK);
        assertTrue(ProfileAppearance.chooseBlack(true));
        assertEquals("emerald", ProfileAppearance.preview());
        assertTrue(ProfileAppearance.applyPreview());
        assertNull(ProfileAppearance.preview());
        assertEquals("emerald", ProfileAppearance.theme());
        final JSONObject written = new JSONObject(row.json);
        assertEquals("emerald", written.getString("theme"));
        assertTrue(written.getBoolean("black"));
        assertEquals("dark", written.getString("mode"));

        // A profile closing drops a preview.
        assertTrue(ProfileAppearance.previewTheme("contrast"));
        ProfileAppearance.close();
        assertNull(ProfileAppearance.preview());
        assertEquals("air", ProfileAppearance.paletteTheme());
    }

    @Test
    public void the_palette_in_force_follows_the_profile_the_side_and_black()
    {
        final int[][] overlays = KqPaletteTokens.OVERLAYS;
        assertEquals("Air before a profile opens", overlays[0][0], KqPalette.overlayInForce(false));
        assertEquals(overlays[0][1], KqPalette.overlayInForce(true));

        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"sand\"}");
        ProfileAppearance.open(row, null, false);
        assertEquals(overlays[1][0], KqPalette.overlayInForce(false));
        assertEquals(overlays[1][1], KqPalette.overlayInForce(true));
        assertTrue(ProfileAppearance.chooseBlack(true));
        assertEquals("black changes the dark side alone", overlays[1][0], KqPalette.overlayInForce(false));
        assertEquals(overlays[1][2], KqPalette.overlayInForce(true));
        assertTrue(ProfileAppearance.previewTheme("contrast"));
        assertEquals("a preview is drawn on the side in force", overlays[5][2], KqPalette.overlayInForce(true));
        assertEquals(overlays[5][0], KqPalette.overlayInForce(false));
        assertTrue(ProfileAppearance.cancelPreview());
        assertEquals(overlays[1][2], KqPalette.overlayInForce(true));

        // The person's colours are drawn over their base (part 3 derives the seeds).
        ProfileAppearance.close();
        ProfileAppearance.open(new ProfileAppearanceTest.Row(
                "{\"format\":\"khandaq-appearance\",\"theme\":\"custom\",\"custom\":{\"base\":\"rose\"}}"), null, false);
        assertEquals(overlays[4][1], KqPalette.overlayInForce(true));
        assertEquals("custom", ProfileAppearance.theme());
        ProfileAppearance.close();
        assertEquals("Air after the profile closes", overlays[0][1], KqPalette.overlayInForce(true));
    }

    @Test
    public void each_profile_keeps_a_theme_of_its_own() throws Exception
    {
        final ProfileAppearanceTest.Row first = new ProfileAppearanceTest.Row(null);
        final ProfileAppearanceTest.Row second = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(first, null, true);
        assertTrue(ProfileAppearance.previewTheme("sand"));
        assertTrue(ProfileAppearance.applyPreview());
        ProfileAppearance.close();
        ProfileAppearance.open(second, null, true);
        assertEquals("a new profile starts in Air", "air", ProfileAppearance.theme());
        assertTrue(ProfileAppearance.previewTheme("ink"));
        assertTrue(ProfileAppearance.applyPreview());
        assertTrue(ProfileAppearance.chooseBlack(true));
        ProfileAppearance.close();

        ProfileAppearance.open(first, null, false);
        assertEquals("sand", ProfileAppearance.theme());
        assertFalse(ProfileAppearance.black());
        ProfileAppearance.close();
        ProfileAppearance.open(second, null, false);
        assertEquals("ink", ProfileAppearance.theme());
        assertTrue(ProfileAppearance.black());
        assertEquals("sand", new JSONObject(first.json).getString("theme"));
        assertEquals("ink", new JSONObject(second.json).getString("theme"));
    }

    @Test
    public void restore_writes_the_new_profiles_document_into_the_open_profile() throws Exception
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(
                "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\",\"theme\":\"rose\",\"black\":true,"
                + "\"density\":\"regular\",\"type\":{\"message\":1.25,\"interface\":1.15,\"weight\":\"heavier\"},"
                + "\"x-newer\":7}");
        assertEquals(ProfileAppearance.DARK, ProfileAppearance.open(row, null, false));
        assertTrue(ProfileAppearance.previewTheme("ink"));
        final int writes = row.writes;
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.restoreDefaults());
        assertEquals(writes + 1, row.writes);
        assertNull("Restore cancels a preview", ProfileAppearance.preview());
        final JSONObject expected = new JSONObject(AppearanceDocument.newProfile().toJson());
        expected.put("x-newer", 7);
        assertEquals(expected.toString(), row.json);
        assertEquals("air", ProfileAppearance.theme());
        assertFalse(ProfileAppearance.black());
        assertEquals(ProfileAppearance.SYSTEM, ProfileAppearance.choice());
        assertEquals(AppearanceDocument.DENSITY_COMPACT, ProfileAppearance.density());
        assertTrue(ProfileAppearance.textIsDefault());
        assertEquals("the old layouts size text by the message size in force", KqTypeScale.androidStep(1f),
                     MainActivity.PREF__global_font_size);
    }

    @Test
    public void the_theme_names_are_those_of_the_tokens_in_the_four_languages() throws Exception
    {
        final JsonObject themes = JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../design/system/tokens.json").toPath()), StandardCharsets.UTF_8))
                                            .getAsJsonObject().getAsJsonObject("themes");
        final Map<String, String> folders = new HashMap<>();
        folders.put("en", "values");
        folders.put("ru", "values-ru");
        folders.put("ar", "values-ar");
        folders.put("zh", "values-zh-rCN");
        int checked = 0;
        for (final Map.Entry<String, String> language : folders.entrySet())
        {
            final Map<String, String> names = strings(language.getValue() + "/kq_theme_names.xml");
            for (int i = 0; i < KqPaletteTokens.THEMES.length; i++)
            {
                final String theme = KqPaletteTokens.THEMES[i];
                final String resource = BubbleTokens.name(R.string.class, KqPaletteTokens.NAMES[i]);
                assertEquals("kq_theme_" + theme, resource);
                final String expected = themes.getAsJsonObject(theme).getAsJsonObject("names")
                                              .get(language.getKey()).getAsString();
                assertEquals(language + " " + theme, expected, names.get(resource));
                checked++;
            }
        }
        assertEquals(24, checked);
        assertEquals(KqPaletteTokens.THEMES.length, KqPaletteTokens.NAMES.length);
    }

    @Test
    public void the_words_of_part_2_are_in_the_four_languages()
    {
        final String[] names = {"air_settings_mode", "air_theme_card_said", "air_settings_black", "air_theme_apply",
                                "air_settings_restore_appearance", "air_settings_restore_appearance_question",
                                "air_settings_restore_appearance_note", "air_settings_restore_appearance_verb"};
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final Map<String, String> strings = strings(folder + "/strings_air.xml");
            for (final String name : names)
            {
                assertTrue(folder + " " + name, strings.containsKey(name));
            }
            assertTrue(folder, strings.get("air_theme_card_said").contains("%1$s"));
        }
        final Map<String, String> english = strings("values/strings_air.xml");
        assertEquals("Mode", english.get("air_settings_mode"));
        assertEquals("Black background in the dark theme", english.get("air_settings_black"));
        assertEquals("Restore default appearance", english.get("air_settings_restore_appearance"));
        assertEquals("The theme, your colours, the chat backgrounds and the text settings go back to how Khandaq "
                     + "looks at first.", english.get("air_settings_restore_appearance_note"));
    }

    @Test
    public void appearance_offers_the_cards_black_the_preview_and_restore()
    {
        final String tab = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        assertTrue("the segment is named Mode", tab.contains(
                "return AirScreenKit.segment(context, getString(R.string.air_settings_mode), labels, labels, selected, "
                + "index -> {"));
        // KHANDAQ (redesign v2, C11): under its heading, with no card, as the kit draws it.
        assertTrue(tab.contains("AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_mode), null,\n"
                                + "                                        modeSegment(context));"));
        assertTrue("not during a call", tab.contains("if (activity != null && Callstate.state == 0)\n"
                                                     + "            {\n"
                                                     + "                ThemeTransitionHelper.applyThemeChoice("));
        assertTrue(tab.contains("AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_theme), null,"));
        // KHANDAQ (redesign v2, C11): the cards in the kit's grid under their heading, with no card under them.
        assertTrue(tab.contains("AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_theme), null,\n"
                                + "                                        themeCards(context),"));
        assertFalse(tab.contains("plateOf(context, themeCards(context))"));
        assertTrue(tab.contains("AirScreenKit.plateOf(context, blackRow(context), coloursRow(context),"));
        assertTrue(tab.contains("AirScreenKit.addSection(sectionBottom, null, null, "
                                + "AirScreenKit.plateOf(context, restoreRow(context)));"));
        final int restore = tab.indexOf(
                "new AirSettingRow(context, getString(R.string.air_settings_restore_appearance),");
        assertTrue("Restore is a row in the danger style",
                   restore > 0 && tab.indexOf("false).danger();", restore) - restore < 140);
        assertTrue("Back and leaving Appearance cancel", tab.contains(
                "if (ProfileAppearance.cancelPreview() && activity != null)"));
        assertTrue("the app going to the background cancels", tab.contains(
                "if (activity != null && !activity.isChangingConfigurations())"));
        assertTrue(tab.contains("appearanceRow.setValue(appearanceValue(context));"));
        assertTrue(tab.contains("return AirThemeCards.name(context, ProfileAppearance.paletteTheme());"));

        // An activity that comes back after the palette changed under it is made again in the palette in force.
        final String activity = BubbleTokens.read(JAVA + "KqActivity.java");
        assertTrue(activity.contains("overlay = KqPalette.apply(this);"));
        assertTrue(activity.contains("if (overlay != KqPalette.overlayInForce(night)"));
        // A debug build logs the time from a mode or a theme to the first frame of the activity made again
        // (design/DESIGN.md "Performance": a theme switch against a mode switch on one build).
        final String helper = BubbleTokens.read(JAVA + "ThemeTransitionHelper.java");
        assertTrue(helper.contains("timeRemake(\"mode\");") && helper.contains("timeRemake(\"theme\");"));
        assertTrue(helper.contains("logFirstFrame(activity);"));
        assertTrue(helper.contains("if (!BuildConfig.DEBUG || remakeKind == null)"));
        // The call stage's dark context keeps the palette in force over AppTheme.
        assertTrue(BubbleTokens.read(JAVA + "AirCallStageController.java").contains(
                "dark.getTheme().applyStyle(KqPalette.overlayInForce(true), true);"));
        // The seen mark of the older status drawable is the palette's.
        final String seen = BubbleTokens.read("src/main/res/drawable/msg_status_check_two_read.xml");
        assertFalse(seen.contains("@color/"));
        assertTrue(seen.contains("android:strokeColor=\"?attr/kqMarkSeen\""));

        // A card is the theme's chat-ground and the entries of a conversation made in the theme's overlay.
        final String cards = BubbleTokens.read(JAVA + "AirThemeCards.java");
        assertTrue(cards.contains("new ContextThemeWrapper(context, KqPalette.overlay(theme, side))"));
        assertTrue(cards.contains("inflater.inflate(R.layout.air_entry_text, parent, false)"));
        assertTrue(cards.contains("AirTranscript.bindText(entry, m, parsed, false);"));
        assertTrue(cards.contains("card.setContentDescription(context.getString(R.string.air_theme_card_said, name));"));
        assertTrue(cards.contains("card.setSelected(marked);"));
        assertEquals(0.75f, AirThemeCards.SCALE, 0f);
        assertEquals("104dp", BubbleTokens.values("values/kq_dimens.xml").get("kq_size_theme_card"));
        assertEquals("80dp", BubbleTokens.values("values/kq_dimens.xml").get("kq_size_theme_card_height"));
        assertEquals(AppearanceDocument.VARIANT_LIGHT, AirThemeCards.sideOf(false, true));
        assertEquals(AppearanceDocument.VARIANT_DARK, AirThemeCards.sideOf(true, false));
        assertEquals(AppearanceDocument.VARIANT_BLACK, AirThemeCards.sideOf(true, true));
        assertEquals(5, AirThemeCards.indexOf("contrast"));
        assertEquals(-1, AirThemeCards.indexOf("dusk"));
    }

    // ---- the palettes drawn: a card of each theme on each side, left to right and right to left ----

    private static final Pattern STYLE = Pattern.compile("<style name=\"([^\"]+)\" parent=\"\">(.*?)</style>",
                                                         Pattern.DOTALL);
    private static final Pattern ITEM = Pattern.compile("<item name=\"([^\"]+)\">([^<]+)</item>");

    private static Map<String, Map<String, Integer>> overlays()
    {
        final Map<String, Map<String, Integer>> found = new HashMap<>();
        final Matcher style = STYLE.matcher(BubbleTokens.read("src/main/res/values/kq_palettes.xml"));
        while (style.find())
        {
            final Map<String, Integer> items = new HashMap<>();
            final Matcher item = ITEM.matcher(style.group(2));
            while (item.find())
            {
                final String value = item.group(2).trim();
                if (value.startsWith("#"))
                {
                    final long hex = Long.parseLong(value.substring(1), 16);
                    items.put(item.group(1), (int) (value.length() == 7 ? 0xFF000000L | hex : hex));
                }
            }
            found.put(style.group(1), items);
        }
        return found;
    }

    private static double luminance(final int color)
    {
        final double[] c = {Color.red(color) / 255.0, Color.green(color) / 255.0, Color.blue(color) / 255.0};
        for (int i = 0; i < 3; i++)
        {
            c[i] = c[i] <= 0.04045 ? c[i] / 12.92 : Math.pow((c[i] + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    private static double contrast(final int a, final int b)
    {
        final double la = luminance(a);
        final double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void every_theme_on_every_side_reads_on_its_cards() throws Exception
    {
        final Map<String, Map<String, Integer>> overlays = overlays();
        final String[] sides = {"Light", "Dark", "Black"};
        final int cell = 120;
        final Bitmap sheet = Bitmap.createBitmap(cell * 6, cell * 6, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(sheet);
        canvas.drawColor(Color.WHITE);
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int drawn = 0;
        for (int t = 0; t < KqPaletteTokens.THEMES.length; t++)
        {
            final String theme = KqPaletteTokens.THEMES[t];
            for (int s = 0; s < sides.length; s++)
            {
                final String name = "ThemeOverlay.KQ." + Character.toUpperCase(theme.charAt(0)) + theme.substring(1)
                                    + "." + sides[s];
                final Map<String, Integer> palette = overlays.get(name);
                assertTrue(name, palette != null);
                final int ground = palette.get("kqChatGround");
                final int own = palette.get("kqBubbleOwn");
                final int other = palette.get("kqBubbleOther");
                // What a card shows reads: the inks on their bubbles at 7:1, the seen mark on ours at 3:1.
                assertTrue(name, contrast(palette.get("kqBubbleOwnInk"), own) >= 7.0);
                assertTrue(name, contrast(palette.get("kqBubbleOtherInk"), other) >= 7.0);
                assertTrue(name, contrast(palette.get("kqMarkSeen"), own) >= 3.0);
                for (int direction = 0; direction < 2; direction++)
                {
                    final boolean rtl = direction == 1;
                    final float x0 = (s + 3 * direction) * cell + 8;
                    final float y0 = t * cell + 8;
                    paint.setColor(ground);
                    canvas.drawRoundRect(new RectF(x0, y0, x0 + 104, y0 + 80), 10, 10, paint);
                    // Theirs at the start of the reading direction, ours under it at the end.
                    final float theirsX = rtl ? x0 + 104 - 8 - 48 : x0 + 8;
                    final float oursX = rtl ? x0 + 8 : x0 + 104 - 8 - 64;
                    paint.setColor(other);
                    canvas.drawRoundRect(new RectF(theirsX, y0 + 8, theirsX + 48, y0 + 36), 12, 12, paint);
                    paint.setColor(own);
                    canvas.drawRoundRect(new RectF(oursX, y0 + 40, oursX + 64, y0 + 68), 12, 12, paint);
                    paint.setTextSize(12);
                    paint.setColor(palette.get("kqBubbleOtherInk"));
                    canvas.drawText(AirThemeCards.SAMPLE, theirsX + 9, y0 + 26, paint);
                    paint.setColor(palette.get("kqBubbleOwnInk"));
                    canvas.drawText(AirThemeCards.SAMPLE, oursX + 9, y0 + 58, paint);
                    paint.setColor(palette.get("kqMarkSeen"));
                    paint.setStrokeWidth(1.5f);
                    canvas.drawLine(oursX + 40, y0 + 54, oursX + 44, y0 + 58, paint);
                    canvas.drawLine(oursX + 44, y0 + 58, oursX + 52, y0 + 50, paint);
                    canvas.drawLine(oursX + 46, y0 + 56, oursX + 48, y0 + 58, paint);
                    canvas.drawLine(oursX + 48, y0 + 58, oursX + 56, y0 + 50, paint);
                    assertEquals(name, ground, sheet.getPixel((int) x0 + 52, (int) y0 + 76));
                    assertEquals(name, own, sheet.getPixel((int) oursX + 4, (int) y0 + 64));
                    drawn++;
                }
            }
        }
        assertEquals(36, drawn);
        final String folder = System.getenv("KHANDAQ_SHOTS");
        if (folder != null && !folder.isEmpty())
        {
            final File file = new File(folder, "theme-cards-palettes.png");
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            try (FileOutputStream out = new FileOutputStream(file))
            {
                assertTrue(sheet.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
    }

    /** The palettes of the vectors are the overlays the cards are made in (KqPaletteTest checks every role). */
    @Test
    public void the_cards_are_made_in_the_overlays_of_the_vectors() throws Exception
    {
        final JsonObject authored = JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/appearance/theme_vectors.json").toPath()), StandardCharsets.UTF_8))
                                              .getAsJsonObject().getAsJsonObject("authored");
        final Map<String, Map<String, Integer>> overlays = overlays();
        int checked = 0;
        for (final Map.Entry<String, JsonElement> palette : authored.entrySet())
        {
            final String[] parts = palette.getKey().split("-");
            final String name = "ThemeOverlay.KQ." + Character.toUpperCase(parts[0].charAt(0)) + parts[0].substring(1)
                                + "." + Character.toUpperCase(parts[1].charAt(0)) + parts[1].substring(1);
            final String ground = palette.getValue().getAsJsonObject().get("chat-ground").getAsString();
            assertEquals(name, (int) (0xFF000000L | Long.parseLong(ground.substring(1, 7), 16)),
                         (int) overlays.get(name).get("kqChatGround"));
            checked++;
        }
        assertEquals(18, checked);
    }
}
