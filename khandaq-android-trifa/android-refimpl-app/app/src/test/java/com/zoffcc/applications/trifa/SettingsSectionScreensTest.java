package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, G-28): Settings lists the twelve sections of every client, in their order, and each opens a
 * screen of its own: the rows Settings builds for it, then the preferences of that section, then the rows that close
 * it. Back and the up arrow come to the list again; Advanced is gone and its rows stand in their sections. The unit
 * tests run without the app's resources, so the screens are checked in their code and the names in their files.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SettingsSectionScreensTest
{
    private static final SettingsSection[] TWELVE = {SettingsSection.APPEARANCE, SettingsSection.NOTIFICATIONS,
                                                     SettingsSection.SOUNDS, SettingsSection.PRIVACY,
                                                     SettingsSection.CHATS, SettingsSection.DATA_AND_STORAGE,
                                                     SettingsSection.CALLS, SettingsSection.PROFILE_TRANSFER,
                                                     SettingsSection.NETWORK, SettingsSection.STARTUP,
                                                     SettingsSection.HELP, SettingsSection.ABOUT};

    /** The string name of each section's title, read from SettingsSection.java, in the enum's order. */
    private static List<String> titleNames()
    {
        final List<String> names = new ArrayList<>();
        final Matcher entry = Pattern.compile("\\b([A-Z_]+)\\(R\\.string\\.(\\w+)[,)]")
                                     .matcher(java("SettingsSection.java"));
        while (entry.find())
        {
            names.add(entry.group(2));
        }
        return names;
    }

    /** The settings code without comments, its white space one space. */
    private static String tab()
    {
        return java("SettingsTabFragment.java");
    }

    /** The part of openSection that builds one section, from its case to the next break. */
    private static String caseOf(final String section)
    {
        final String open = body(tab(), "void openSection(final SettingsSection section)");
        final int at = open.indexOf("case " + section + ":");
        assertTrue(section, at >= 0);
        return open.substring(at, open.indexOf("break;", at));
    }

    @Test
    public void the_sections_follow_the_order_of_every_client()
    {
        assertEquals(Arrays.asList(TWELVE), SettingsSection.listed(false));
        final List<SettingsSection> debug = SettingsSection.listed(true);
        assertEquals(13, debug.size());
        assertEquals(SettingsSection.DEBUGGING, debug.get(12));

        final String doc = read("../../../design/DESIGN.md");
        final int from = doc.indexOf("Settings lists ") + "Settings lists ".length();
        final String list = doc.substring(from, doc.indexOf(", in this order", from)).replaceAll("\\s+", " ")
                               .replace(" and About", ", About");
        final List<String> english = new ArrayList<>();
        for (final String name : titleNames().subList(0, 12))
        {
            english.add(string("values", name));
        }
        assertEquals(Arrays.asList(list.split(", ")), english);
        assertEquals("Debugging", string("values", titleNames().get(12)));
    }

    /** KHANDAQ (redesign v2, C11): the kit's groups, set apart by gaps, and the kit's glyph on every row. */
    @Test
    public void the_list_stands_in_the_kits_groups_each_row_with_its_glyph()
    {
        assertEquals(Arrays.asList(Collections.singletonList(SettingsSection.APPEARANCE),
                                   Arrays.asList(SettingsSection.NOTIFICATIONS, SettingsSection.SOUNDS),
                                   Arrays.asList(SettingsSection.PRIVACY, SettingsSection.CHATS,
                                                 SettingsSection.DATA_AND_STORAGE, SettingsSection.CALLS),
                                   Arrays.asList(SettingsSection.PROFILE_TRANSFER, SettingsSection.NETWORK,
                                                 SettingsSection.STARTUP),
                                   Arrays.asList(SettingsSection.HELP, SettingsSection.ABOUT)),
                     SettingsSection.groups(false));
        final List<List<SettingsSection>> debug = SettingsSection.groups(true);
        assertEquals(6, debug.size());
        assertEquals(Collections.singletonList(SettingsSection.DEBUGGING), debug.get(5));

        final int[] glyphs = {R.drawable.kq_ic_palette, R.drawable.kq_ic_bell, R.drawable.kq_ic_volume_2,
                              R.drawable.kq_ic_lock_keyhole, R.drawable.kq_ic_message_circle,
                              R.drawable.kq_ic_hard_drive, R.drawable.kq_ic_phone, R.drawable.kq_ic_arrow_left_right,
                              R.drawable.kq_ic_network, R.drawable.kq_ic_power, R.drawable.kq_ic_circle_help,
                              R.drawable.kq_ic_info, R.drawable.kq_ic_code_xml};
        for (int i = 0; i < glyphs.length; i++)
        {
            assertEquals(SettingsSection.values()[i].name(), glyphs[i], SettingsSection.values()[i].icon);
        }
        final String row = body(tab(), "private AirSettingRow sectionRow(final Context context, "
                                       + "final SettingsSection section)");
        assertTrue(row.contains("this::openAbout).icon(section.icon);"));
        assertTrue(row.contains("new AirSettingRow(context, getString(section.title), true).icon(section.icon);"));
        assertTrue(body(tab(), "private AirSettingRow languageRow(final Context context)").contains(
                "new AirSettingRow(context, getString(R.string.settings_language), true)"
                + " .icon(R.drawable.kq_ic_languages);"));
        // A plate per group, a gap between them.
        final String view = body(tab(), "public void onViewCreated(View view, @Nullable Bundle savedInstanceState)");
        assertTrue(view.contains("final int groupGap = getResources().getDimensionPixelSize(R.dimen.kq_space_12);"));
        assertTrue(view.contains("AirScreenKit.addSection(column, null, null, flatRows(context, rows));"
                                 + " ((ViewGroup.MarginLayoutParams) plate.getLayoutParams()).topMargin = groupGap;"));
        // KHANDAQ (W1): flat on the page, as the kit's, no card under the rows.
        assertFalse(body(tab(), "private static View flatRows(").contains("plate"));
    }

    /** KHANDAQ (redesign v2, C11): the rows of Appearance that open a page carry the kit's glyphs. */
    @Test
    public void appearance_rows_that_open_a_page_carry_the_kits_glyphs()
    {
        assertTrue(body(tab(), "private View coloursRow(final Context context)").contains(
                "new AirSettingRow(context, getString(R.string.air_colours_title), true) .icon(R.drawable.kq_ic_palette);"));
        assertTrue(body(tab(), "private View wallpaperRow(final Context context)").contains(
                "new AirSettingRow(context, getString(R.string.air_wallpaper_title), true) .icon(R.drawable.kq_ic_image);"));
        assertTrue(body(tab(), "private View exportAppearanceRow(final Context context)").contains(
                ".icon(R.drawable.kq_ic_upload);"));
        assertTrue(body(tab(), "private View importAppearanceRow(final Context context)").contains(
                ".icon(R.drawable.kq_ic_download);"));
    }

    @Test
    public void every_section_has_its_name_in_the_four_languages()
    {
        assertEquals(SettingsSection.values().length, titleNames().size());
        for (final String name : titleNames())
        {
            for (final String folder : LANGUAGES)
            {
                assertNotNull(folder + " " + name, string(folder, name));
            }
        }
        assertEquals("Данные и память", string("values-ru", "air_settings_data_storage"));
        assertEquals("Запуск", string("values-ru", "air_settings_startup"));
        assertEquals("التشغيل", string("values-ar", "air_settings_startup"));
        assertEquals("المكالمات", string("values-ar", "air_settings_calls"));
        assertEquals("帮助", string("values-zh-rCN", "air_settings_help"));
        assertEquals("调试", string("values-zh-rCN", "air_settings_debug"));
    }

    @Test
    public void a_kept_name_finds_its_section_and_an_unknown_one_none()
    {
        assertEquals(SettingsSection.DATA_AND_STORAGE, SettingsSection.named("DATA_AND_STORAGE"));
        assertNull(SettingsSection.named("ADVANCED"));
        assertNull(SettingsSection.named(null));
    }

    @Test
    public void the_second_space_lists_no_profile_transfer()
    {
        // KHANDAQ (S2; docs/DESIGN-spaces.md 3.3): the file of its profile would carry the space's contacts out of it,
        // as on iOS and the desktop; Profile transfer kept as the open section before opens the list there.
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live("0f1e2d3c4b5a69788796a5b4c3d2e1f0", "secret",
                                   new SpacePreferencesTest.MemoryStore()));
        try
        {
            final List<SettingsSection> eleven = new ArrayList<>(Arrays.asList(TWELVE));
            eleven.remove(SettingsSection.PROFILE_TRANSFER);
            assertEquals(eleven, SettingsSection.listed(false));
            assertFalse(SettingsSection.listed(true).contains(SettingsSection.PROFILE_TRANSFER));
            assertEquals(Arrays.asList(SettingsSection.NETWORK, SettingsSection.STARTUP),
                         SettingsSection.groups(false).get(3));
            assertNull(SettingsSection.named("PROFILE_TRANSFER"));
            assertEquals(SettingsSection.NETWORK, SettingsSection.named("NETWORK"));
        }
        finally
        {
            Spaces.runMain();
            Spaces.spacesOn = Spaces.SPACES;
        }
        assertEquals(Arrays.asList(TWELVE), SettingsSection.listed(false));
        assertEquals(SettingsSection.PROFILE_TRANSFER, SettingsSection.named("PROFILE_TRANSFER"));
    }

    @Test
    public void settings_list_the_sections_and_appearance_shows_the_theme()
    {
        final String view = body(tab(), "public void onViewCreated(View view, @Nullable Bundle savedInstanceState)");
        assertTrue(view.contains("for (final List<SettingsSection> group : SettingsSection.groups(BuildConfig.DEBUG))"));
        assertTrue(view.contains("for (final SettingsSection section : group)"));
        assertTrue(view.contains("final AirSettingRow row = sectionRow(context, section); rows.add(row);"));
        assertTrue(view.contains("showAppearanceValue();"));
        assertFalse(tab().contains("showAdvanced"));
        assertFalse(tab().contains("R.string.settings_advanced"));
        assertEquals(R.string.air_theme_system, SettingsTabFragment.themeWord("0"));
        assertEquals(R.string.air_theme_dark, SettingsTabFragment.themeWord("1"));
        assertEquals(R.string.air_theme_light, SettingsTabFragment.themeWord("2"));
        assertEquals(R.string.air_theme_system, SettingsTabFragment.themeWord("9"));
        // About is a screen of its own: its row opens it, the one way there (AboutLikeIosTest, G-21).
        assertTrue(body(tab(), "private AirSettingRow sectionRow(final Context context, final SettingsSection section)")
                           .contains("navigationRow(context, section.title, this::openAbout)"));
    }

    @Test
    public void each_section_builds_its_own_rows()
    {
        final String appearance = caseOf("APPEARANCE");
        assertTrue(appearance, appearance.contains(
                "AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_mode), null, "
                + "modeSegment(context));"));
        assertTrue(appearance, appearance.contains(
                "AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, chatListRow(context)));"));
        assertTrue(caseOf("NOTIFICATIONS").contains("addNotificationRows(context, prefs);"));
        assertTrue(body(tab(), "private void addNotificationRows(").contains(
                "notificationsPlate = AirScreenKit.plateOf(context, allow, notify); "
                + "AirScreenKit.addSection(sectionTop, null, null, notificationsPlate);"));
        assertTrue(caseOf("SOUNDS").contains("addSoundRows(context, prefs);"));
        final String privacy = body(tab(), "private void addPrivacyRows(");
        // KHANDAQ (task 31): the default timer of auto-delete after Show that I'm typing, Apply to chats under it.
        // KHANDAQ (redesign v2, C11): the kit's card of the two switches, the note of the receipts under it, then the
        // timer's card; the kit's glyphs on Password and PIN and on Blocked.
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 6): Who sees that I'm online between them, on a card
        // of its own for its note.
        assertTrue(privacy.contains("AirScreenKit.addSection(sectionTop, null, "
                                    + "getString(R.string.air_privacy_read_receipts_note), "
                                    + "AirScreenKit.plateOf(context, readReceipts, typing)); "
                                    + "AirScreenKit.addSection(sectionTop, null, "
                                    + "getString(R.string.air_privacy_online_seen_note), "
                                    + "AirScreenKit.plateOf(context, onlineSeenByRow(context))); "
                                    + "AirScreenKit.addSection(sectionTop, null, null, "
                                    + "AirScreenKit.plateOf(context, autoDelete, applyToChats));"));
        assertFalse(privacy.contains("readReceipts.detail("));
        assertTrue(privacy.contains("() -> startActivity(lockScreen)) .icon(R.drawable.kq_ic_key_round);"));
        assertTrue(privacy.contains("getString(R.string.air_blocked_title), true).icon(R.drawable.kq_ic_ban);"));
        // The client rows take iOS's glyphs (main, 17.12.2026): the timer on auto-delete, the eye on Hidden in groups.
        assertTrue(privacy.contains("getString(R.string.air_hidden_title), true) .icon(R.drawable.kq_ic_eye);"));
        assertTrue(privacy.contains("getString(R.string.air_autodelete_title), true) .icon(R.drawable.kq_ic_timer);"));
        // The keys blocked on this device close the section, under the keyboard and the screenshots.
        assertTrue(privacy.contains("AirScreenKit.addSection(sectionBottom, null, "
                                    + "getString(R.string.air_blocked_section_note), "
                                    + "AirScreenKit.plateOf(context, blockedRow));"));
        assertTrue(caseOf("CHATS").contains("AirScreenKit.addSection(sectionBottom, null, "
                                            + "getString(R.string.settings_hide_living_emoji_hint), "
                                            + "AirScreenKit.plateOf(context, livingBeingEmojiRow(context, prefs),"));
        assertTrue(caseOf("DATA_AND_STORAGE").contains("attachmentDownloadChoices(context, prefs)"));
        assertTrue(caseOf("PROFILE_TRANSFER").contains("addTransferRows(context);"));
        final String transfer = body(tab(), "private void addTransferRows(");
        assertTrue(transfer.contains("this::startProfileExport).icon(R.drawable.kq_ic_upload),"));
        assertTrue(transfer.contains("this::startProfileImport).icon(R.drawable.kq_ic_download));"));
        assertTrue(caseOf("NETWORK").contains("addNetworkRows(context);"));
        assertTrue(caseOf("HELP").contains("addHelpRows(context);"));

        final String open = body(tab(), "void openSection(final SettingsSection section)");
        assertTrue(open.contains("final boolean preferences = SettingsActivity.GeneralPreferenceFragment.platesIn(section)"
                                 + " > 0 || section == SettingsSection.DEBUGGING;"));
        assertTrue(open.contains("showSectionPreferences(preferences ? "
                                 + "SettingsActivity.GeneralPreferenceFragment.forSection(section) : null);"));
        // The rows of the section before go first, with the fields that pointed at them.
        assertTrue(open.indexOf("dropSectionRows();") < open.indexOf("switch (section)"));
        final String drop = body(tab(), "private void dropSectionRows()");
        for (final String field : new String[]{"blockedRow = null;", "connectionRow = null;", "transferPlate = null;",
                                               "notificationsPlate = null;", "soundSetRow = null;"})
        {
            assertTrue(field, drop.contains(field));
        }
    }

    @Test
    public void the_language_is_a_row_of_the_list_after_appearance_and_of_no_section()
    {
        final String view = body(tab(), "public void onViewCreated(View view, @Nullable Bundle savedInstanceState)");
        assertTrue(view.contains("if (section == SettingsSection.APPEARANCE) { appearanceRow = row; "
                                 + "rows.add(languageRow(context)); }"));
        // Appearance goes into the list before its language row.
        assertTrue(view.indexOf("rows.add(row);") < view.indexOf("rows.add(languageRow(context));"));
        // The list builds the only language row: no section has one.
        final String code = tab();
        assertEquals(code.indexOf("languageRow(context)"), code.lastIndexOf("languageRow(context)"));
        assertFalse(body(code, "void openSection(final SettingsSection section)").contains("languageRow"));
    }

    @Test
    public void a_section_draws_only_its_own_preferences()
    {
        final String settings = java("SettingsActivity.java");
        final String build = body(settings, "private void buildAirRows()");
        assertTrue(build.contains("if (only != null && SECTION_OF[section] != only) { continue; }"));
        assertTrue(build.contains("if (only != null && only != SettingsSection.DEBUGGING) { break; }"));
        assertTrue(build.contains("CharSequence title = only == null || platesIn(only) > 1 ? "
                                  + "getString(SECTION_TITLES[section]) : null;"));
        assertTrue(build.contains("addPlate(column, title, rows);"));
        assertTrue(body(settings, "public View onCreateView(final LayoutInflater inflater,").contains(
                "inflater.inflate(section() != null ? R.layout.air_pref_section : R.layout.air_pref_screen, "
                + "container, false);"));
        // The section's preferences scroll with its screen: no scroll of their own, the bound list hidden.
        final String layout = read(RES + "layout/air_pref_section.xml");
        assertFalse(layout.contains("ScrollView"));
        assertTrue(layout.contains("android:id=\"@+id/air_pref_column\""));
        assertTrue(layout.contains("android:id=\"@android:id/list\""));
    }

    @Test
    public void every_preference_of_a_release_build_stands_in_a_section()
    {
        final String prefs = read(RES + "xml/pref_general.xml").replaceAll("(?s)<!--.*?-->", "");
        final String settings = java("SettingsActivity.java");
        final String hidden = settings.substring(settings.indexOf("private static final String[] NOT_DRAWN_KEYS"));
        final String notDrawn = hidden.substring(0, hidden.indexOf("};"));
        final Matcher key = Pattern.compile("android:key=\"([^\"]+)\"").matcher(prefs);
        int keys = 0;
        while (key.find())
        {
            final String name = key.group(1);
            if (name.startsWith("cat_dev_") || inDebugCategory(prefs, key.start()))
            {
                continue;
            }
            keys++;
            assertTrue(name, SettingsActivity.GeneralPreferenceFragment.sectionOf(name) != null
                             || notDrawn.contains("\"" + name + "\""));
        }
        assertTrue(String.valueOf(keys), keys > 30);
        assertEquals(SettingsSection.STARTUP, SettingsActivity.GeneralPreferenceFragment.sectionOf("background_work"));
        assertEquals(SettingsSection.STARTUP, SettingsActivity.GeneralPreferenceFragment.sectionOf(StartGate.PREF_SWITCH));
        assertEquals(SettingsSection.CHATS,
                     SettingsActivity.GeneralPreferenceFragment.sectionOf("conference_show_system_messages"));
        assertEquals(SettingsSection.DATA_AND_STORAGE,
                     SettingsActivity.GeneralPreferenceFragment.sectionOf("allow_file_sharing_to_trifa_via_intent"));
        assertEquals(SettingsSection.PRIVACY, SettingsActivity.GeneralPreferenceFragment.sectionOf("window_security"));
        assertEquals(SettingsSection.PRIVACY,
                     SettingsActivity.GeneralPreferenceFragment.sectionOf("use_incognito_keyboard"));
        assertEquals(SettingsSection.CALLS, SettingsActivity.GeneralPreferenceFragment.sectionOf("rnnoise_active"));
        assertEquals(SettingsSection.CALLS, SettingsActivity.GeneralPreferenceFragment.sectionOf("set_fps"));
        assertEquals(SettingsSection.NETWORK, SettingsActivity.GeneralPreferenceFragment.sectionOf("own_proxy_host"));
        assertEquals(SettingsSection.NETWORK,
                     SettingsActivity.GeneralPreferenceFragment.sectionOf("network_diagnostics"));
        // KHANDAQ (task 16, stage 4): the text size is the profile's (AirTextSettings); Appearance draws no preference.
        assertNull(SettingsActivity.GeneralPreferenceFragment.sectionOf("global_font_size"));
        assertEquals(0, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.APPEARANCE));
        assertNull(SettingsActivity.GeneralPreferenceFragment.sectionOf("custom_bootstrap_nodes"));
        assertEquals(2, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.CALLS));
        assertEquals(1, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.NETWORK));
        assertEquals(0, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.HELP));
        assertEquals(0, SettingsActivity.GeneralPreferenceFragment.platesIn(SettingsSection.DEBUGGING));
    }

    /** Whether the key at {@code at} stands in a category of debug builds (cat_dev_*). */
    private static boolean inDebugCategory(final String prefs, final int at)
    {
        final String before = prefs.substring(0, at);
        final int category = before.lastIndexOf("<PreferenceCategory");
        return category >= 0 && before.substring(category).contains("android:key=\"cat_dev_");
    }

    @Test
    public void back_and_the_up_arrow_come_to_the_list_and_the_header_names_the_section()
    {
        assertTrue(body(tab(), "public boolean handleBackPress()").contains(
                "if (shownSection == null) { return false; } closeSection(); return true;"));
        assertTrue(body(tab(), "int titleRes()").contains(
                "return shownSection != null ? shownSection.title : R.string.tab_settings;"));
        final String main = java("MainActivity.java");
        assertTrue(main.contains("case android.R.id.home: if (currentMainTab == R.id.bottom_nav_settings && "
                                 + "settingsFragment != null && settingsFragment.handleBackPress()) { break; } "
                                 + "switchMainTab(upFrom(currentMainTab));"));
        assertTrue(main.contains("tabTitleRes = settingsFragment != null ? settingsFragment.titleRes() : "
                                 + "R.string.tab_settings;"));
        // Left for another screen, Settings opens on its list again; not while the tabs are set up.
        assertTrue(body(tab(), "public void onHiddenChanged(final boolean hidden)").contains(
                "if (hidden && shownSection != null && isResumed()) { closeSection(); }"));
    }

    @Test
    public void a_rebuilt_activity_comes_back_on_its_section_and_a_new_language_on_the_list()
    {
        assertTrue(body(tab(), "public void onSaveInstanceState(@NonNull final Bundle outState)").contains(
                "if (shownSection != null) { outState.putString(STATE_SECTION, shownSection.name()); }"));
        final String view = body(tab(), "public void onViewCreated(View view, @Nullable Bundle savedInstanceState)");
        final int saved = view.indexOf("reopen = SettingsSection.named(savedInstanceState.getString(STATE_SECTION));");
        assertTrue(saved > 0);
        // A new language opens Settings (MainActivity) on the list, where its row is: no section is asked for.
        assertFalse(view.contains("EXTRA_OPEN_SETTINGS"));
        assertFalse(view.contains("reopen = SettingsSection.APPEARANCE;"));
        assertTrue(java("MainActivity.java").contains("if (savedInstanceState == null && getIntent() != null && "
                                                      + "getIntent().getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) "
                                                      + "{ currentMainTab = R.id.bottom_nav_settings; }"));
        // The preferences an activity brings back from before it was rebuilt stand in no screen: they go first.
        assertTrue(view.indexOf("showSectionPreferences(null);") < saved);
        final String place = body(tab(), "private void showSectionPreferences(");
        assertTrue(place.contains(".replace(R.id.settings_tab_section_prefs, fragment)"));
        assertTrue(place.contains("fragments.findFragmentById(R.id.settings_tab_section_prefs);"));
        assertTrue(place.contains("fragments.beginTransaction().remove(shown).commitAllowingStateLoss();"));
        // A new language starts the app with Settings asked for; only the language row asks for it.
        assertTrue(java("AirLanguageActivity.java").contains(
                "AppLocaleHelper.applyLocaleAndRestart(this, AppLocaleHelper.CHOICE_CODES[which], true);"));
        assertFalse(tab().contains("applyLocaleAndRestart("));
    }
}
