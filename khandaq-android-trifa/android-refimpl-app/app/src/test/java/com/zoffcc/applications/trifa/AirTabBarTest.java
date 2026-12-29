package com.zoffcc.applications.trifa;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;


import androidx.fragment.app.Fragment;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * KHANDAQ (redesign v2, the owner's decision of 16.12.2026, COORDINATION.md 13a): the bottom tabs of the main screen.
 * The registry of the tabs and their pages (AirTabs, AirTabPage), the bar as the kit's Android bar draws it at every
 * text size (AirTabBar), what TalkBack hears of it, and how the main screen hosts the pages (MainActivity).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h740dp-xhdpi")
public class AirTabBarTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    // ---- the registry ----

    @Test
    public void the_tabs_are_chats_contacts_calls_and_settings_kept_by_names_that_do_not_change()
    {
        assertEquals(Arrays.asList(AirTabs.Tab.CHATS, AirTabs.Tab.CONTACTS, AirTabs.Tab.CALLS, AirTabs.Tab.SETTINGS),
                     Arrays.asList(AirTabs.Tab.values()));
        final Set<Integer> ids = new HashSet<>();
        for (final AirTabs.Tab tab : AirTabs.Tab.values())
        {
            assertEquals(tab, AirTabs.Tab.named(tab.key));
            assertEquals(tab, AirTabs.Tab.ofId(tab.id));
            assertTrue("one id a tab", ids.add(tab.id));
        }
        assertEquals("chats", AirTabs.Tab.CHATS.key);
        assertEquals("contacts", AirTabs.Tab.CONTACTS.key);
        assertEquals("calls", AirTabs.Tab.CALLS.key);
        assertEquals("settings", AirTabs.Tab.SETTINGS.key);
        // Chats and Settings keep the tags and ids of the screens they were before, so a state saved earlier finds them.
        assertEquals("tab_air", AirTabs.Tab.CHATS.tag);
        assertEquals(R.id.main_screen_air, AirTabs.Tab.CHATS.id);
        assertEquals("tab_settings", AirTabs.Tab.SETTINGS.tag);
        assertEquals(R.id.bottom_nav_settings, AirTabs.Tab.SETTINGS.id);
        assertEquals("air_tab_contacts", AirTabs.Tab.CONTACTS.tag);
        assertEquals("air_tab_calls", AirTabs.Tab.CALLS.tag);
        // A name or a screen of no tab: My profile and the old tabs are none.
        assertNull(AirTabs.Tab.named("profile"));
        assertNull(AirTabs.Tab.named(null));
        assertNull(AirTabs.Tab.ofId(R.id.bottom_nav_profile));
        assertNull(AirTabs.Tab.ofId(R.id.bottom_nav_chats));
    }

    @Test
    public void every_page_is_a_tab_page_and_chats_and_settings_are_the_screens_they_were()
    {
        assertTrue(AirTabs.create(AirTabs.Tab.CHATS) instanceof AirFragment);
        assertTrue(AirTabs.create(AirTabs.Tab.SETTINGS) instanceof SettingsTabFragment);
        for (final AirTabs.Tab tab : AirTabs.Tab.values())
        {
            final Fragment page = AirTabs.create(tab);
            // A tab whose page has not landed has none, and the bar does not show it.
            assertTrue(tab.name(), page == null || page instanceof AirTabPage);
        }
        // Back on a section of Settings goes to its list first; on the list the host goes to Chats.
        final String settings = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        assertTrue(method(settings, "public boolean onTabBack()").contains("return handleBackPress();"));
        assertTrue(method(BubbleTokens.read(JAVA + "AirFragment.java"), "public void onTabReselected()")
                           .contains("list.smoothScrollToPosition(0);"));
    }

    // ---- the bar ----

    @Test
    public void the_tabs_share_the_width_in_one_row_and_mirror_right_to_left()
    {
        assertFalse(AirTabBar.huge(1f, 50f, 720, 4, 8));
        assertEquals(4, AirTabBar.columns(4, false));
        assertEquals(1, AirTabBar.rows(4, 4));
        int left = 0;
        int sum = 0;
        for (int column = 0; column < 4; column++)
        {
            assertEquals("in their order from the start", left, AirTabBar.cellLeft(721, column, 4, false));
            final int cell = AirTabBar.cellWidth(721, column, 4);
            assertEquals(180, cell, 1);
            left += cell;
            sum += cell;
            // Right to left, the first tab takes the right edge.
            assertEquals(721 - left, AirTabBar.cellLeft(721, column, 4, true));
        }
        assertEquals("the cells fill the width to the pixel", 721, sum);
    }

    @Test
    public void at_175_percent_or_with_a_label_too_wide_the_tabs_stand_in_rows_of_two()
    {
        assertTrue("twice the text, as the kit's 200 %", AirTabBar.huge(2f, 50f, 720, 4, 8));
        assertTrue(AirTabBar.huge(AirTabBar.HUGE_FROM, 50f, 720, 4, 8));
        assertFalse("150 % keeps one row", AirTabBar.huge(1.5f, 50f, 720, 4, 8));
        // 720 in 4 columns of 180, less 8 a side: a label of 164 fits, one of 165 does not; in a bar of 240 neither.
        assertFalse(AirTabBar.huge(1f, 164f, 720, 4, 8));
        assertTrue(AirTabBar.huge(1f, 165f, 720, 4, 8));
        assertTrue(AirTabBar.huge(1f, 60f, 240, 4, 8));
        assertEquals(2, AirTabBar.columns(4, true));
        assertEquals(2, AirTabBar.rows(4, 2));
        assertEquals("three tabs: two and one", 2, AirTabBar.rows(3, 2));
        assertEquals("two tabs stay side by side", 2, AirTabBar.columns(2, true));
        assertEquals(1, AirTabBar.rows(2, 2));
        assertEquals(0, AirTabBar.rows(0, 0));
    }

    @Test
    public void the_bar_is_the_kits_android_bar_in_its_sizes_and_roles()
    {
        final java.util.Map<String, String> dimens = BubbleTokens.values("values/air_dimens.xml");
        assertEquals("22dp", dimens.get("air_tabs_icon"));
        assertEquals("60dp", dimens.get("air_tabs_pill_width"));
        assertEquals("32dp", dimens.get("air_tabs_pill_height"));
        assertEquals("8dp", dimens.get("air_tabs_top"));
        assertEquals("6dp", dimens.get("air_tabs_bottom"));
        assertEquals("3dp", dimens.get("air_tabs_gap"));
        assertEquals("68dp", BubbleTokens.values("values/kq_dimens.xml").get("kq_size_tabs_android"));
        final String code = BubbleTokens.read(JAVA + "AirTabBar.java");
        // One row 68 high, rows of two at least 48; the field fill with the line over it, on a person's bars the bar
        // and its line (task 56, AirBarsTest).
        assertTrue(code.contains("height = res.getDimensionPixelSize(R.dimen.kq_size_tabs_android);"));
        assertTrue(code.contains("target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);"));
        assertTrue(code.contains("final int least = huge ? target : height;"));
        assertTrue(code.contains("setBackgroundColor(AirBars.colour(context, AirBars.BAR, R.color.kq_field_fill));"));
        assertTrue(code.contains("rule.setColor(AirBars.colour(context, AirBars.LINE, R.color.kq_line));"));
        assertTrue(code.contains("canvas.drawRect(0f, 0f, getWidth(), ruleWidth, rule);"));
        // The tab on screen: its pill in the tint, icon and label in the accent, the label semibold.
        final String show = method(code, "void show(final boolean current, final boolean huge)");
        assertTrue(show.contains("AirUi.color(context, current ? R.color.kq_accent : R.color.kq_ink_2);"));
        assertTrue(show.contains("final int tint = AirUi.color(context, R.color.kq_selected);"));
        assertTrue(show.contains("current ? R.style.TextAppearance_KQ_Air_NavigationStrong"));
        assertTrue(show.contains(": R.style.TextAppearance_KQ_Navigation);"));
        assertTrue(show.contains("pillGround.setColor(current ? tint : android.graphics.Color.TRANSPARENT);"));
        // In rows of two: no icons, a label may take a second line, the tab on screen on the tint.
        assertTrue(show.contains("pill.setVisibility(huge ? GONE : VISIBLE);"));
        assertTrue(show.contains("label.setMaxLines(Integer.MAX_VALUE);"));
        assertTrue(show.contains("setBackgroundColor(tint);"));
        // The label style in semibold, Arabic in its own face.
        assertTrue(BubbleTokens.read("src/main/res/values/air_type.xml").contains(
                "<style name=\"TextAppearance.KQ.Air.NavigationStrong\" parent=\"TextAppearance.KQ.Navigation\">"));
        assertTrue(BubbleTokens.read("src/main/res/values-ar/air_type.xml").contains(
                "<item name=\"fontFamily\">@font/ibm_plex_sans_arabic_semibold</item>"));
        assertTrue(BubbleTokens.read("src/main/res/values-ar/air_type.xml").contains(
                "<style name=\"TextAppearance.KQ.Air.NavigationStrong\" parent=\"TextAppearance.KQ.Navigation\">"));
    }

    @Test
    public void talkback_hears_each_as_a_tab_with_its_place_and_state()
    {
        final String code = BubbleTokens.read(JAVA + "AirTabBar.java");
        assertTrue(code.contains("info.setCollectionInfo(AccessibilityNodeInfoCompat.CollectionInfoCompat.obtain("));
        assertTrue(code.contains("AccessibilityNodeInfoCompat.CollectionInfoCompat.SELECTION_MODE_SINGLE"));
        assertTrue(code.contains("info.setCollectionItemInfo(AccessibilityNodeInfoCompat.CollectionItemInfoCompat.obtain("));
        assertTrue(code.contains("index / columns, 1, index % columns, 1, false, current));"));
        assertTrue(code.contains("info.setSelected(current);"));
        // Material's word for a tab, which the app says in every language of the set (MaterialWordsTest).
        assertTrue(code.contains("info.setRoleDescription(getResources().getString(R.string.item_view_role_description));"));
        // The label speaks; the pill and its icon are decoration.
        assertTrue(code.contains("pill.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);"));
        assertTrue(code.contains("label.setText(tab.label);"));
        assertTrue(code.contains("setClickable(true);"));
        // A tap tells the host the tab: it switches, or takes the tab on screen back to its start.
        assertTrue(code.contains("listener.onTabChosen(tab);"));
        // Each cell as high as its row, so the whole cell takes the tap.
        assertTrue(code.contains("MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY)"));
    }

    // ---- the host ----

    @Test
    public void the_main_screen_shows_the_tabs_that_have_a_page_and_keeps_the_one_on_screen_by_its_name()
    {
        final String main = BubbleTokens.read(JAVA + "MainActivity.java");
        final String setup = method(main, "private void setupBottomNavigation(final Bundle savedInstanceState)");
        assertTrue(setup.contains("addTabPages(screens, false);"));
        assertTrue(setup.contains("addTabPages(screens, true);"));
        assertTrue(setup.indexOf("setUpTabBar();") > setup.indexOf("bottomNavigationView.setVisibility(View.GONE);"));
        assertTrue(setup.contains("final AirTabs.Tab kept = AirTabs.Tab.named(savedInstanceState.getString(STATE_MAIN_TAB));"));
        assertTrue(method(main, "protected void onSaveInstanceState(@NonNull Bundle outState)")
                           .contains("outState.putString(STATE_MAIN_TAB, tab.key);"));
        final String pages = method(main, "private void addTabPages(");
        assertTrue(pages.contains("page = AirTabs.create(tab);"));
        assertTrue(pages.contains("transaction.add(R.id.main_fragment_container, page, tab.tag).hide(page);"));
        assertTrue(method(main, "private void setUpTabBar()").contains("new ArrayList<>(tabPages.keySet())"));
        // A tab whose page this build has not lands on Chats, as a state of an older build does.
        assertTrue(method(main, "private void switchMainTab(").contains(
                "|| (asked != null && tabPages.get(asked) != null) ? requestedTabId : R.id.main_screen_air;"));
    }

    @Test
    public void the_pages_hear_when_they_show_and_back_steps_through_the_page_to_chats()
    {
        final String main = BubbleTokens.read(JAVA + "MainActivity.java");
        assertTrue(method(main, "private void switchMainTab(").contains("transaction.runOnCommit(this::tellTabPages);"));
        assertTrue(method(main, "protected void onResume()").contains("tellTabPages();"));
        assertTrue(method(main, "protected void onPause()").contains("tellTabPages();"));
        final String tell = method(main, "private void tellTabPages()");
        assertTrue(tell.contains("before.onTabHidden();"));
        assertTrue(tell.indexOf("before.onTabHidden();") < tell.indexOf("now.onTabShown();"));
        assertTrue(tell.contains("if (!page.isAdded() || page.isHidden() || page.getView() == null)"));
        final String chosen = method(main, "private void onTabChosen(");
        assertTrue(chosen.contains("page.onTabReselected();"));
        final String back = method(main, "private boolean handleMainBack()");
        assertTrue(back.contains("if (page != null && page.onTabBack())"));
        // To Chats from a tab; from My profile to the tab it was opened from (W7, ProfileBackTest).
        assertTrue(back.indexOf("page.onTabBack()") < back.indexOf("switchMainTab(upFrom(currentMainTab));"));
    }

    @Test
    public void the_bar_leaves_my_profile_a_section_of_settings_and_the_keyboard_alone()
    {
        final String main = BubbleTokens.read(JAVA + "MainActivity.java");
        final String show = method(main, "private void showTabBar(final int tabId)");
        assertTrue(show.contains("final boolean shown = airTabBar != null && tab != null && tabPages.get(tab) != null && !section"));
        assertTrue(show.contains("&& !keyboardShown;"));
        assertTrue(show.contains("setDisplayHomeAsUpEnabled(tabId == R.id.bottom_nav_profile || section);"));
        // KHANDAQ (redesign v2, C02): under the tabs their field fill, under a page the surface, edge to edge too.
        assertTrue(show.contains("paintSystemBars(surface, shown ? AirUi.color(this, R.color.kq_field_fill) : surface);"));
        assertTrue(method(main, "private void updateMainToolbarForTab(").contains("showTabBar(tabId);"));
        assertTrue(method(main, "private void setUpTabBar()").contains("WindowInsetsCompat.Type.ime()"));
        // A section opened or closed tells the host.
        assertTrue(method(BubbleTokens.read(JAVA + "SettingsTabFragment.java"), "private void showTitle()")
                           .contains("((MainActivity) getActivity()).onSettingsSectionChanged();"));
        // Gone from the start, as the old tabs: no frame drawn while the database opens shows it.
        final String layout = BubbleTokens.read("src/main/res/layout/activity_main.xml");
        final int at = layout.indexOf("android:id=\"@+id/air_tab_bar\"");
        assertTrue(at > 0);
        final String tag = layout.substring(layout.lastIndexOf('<', at), layout.indexOf('>', at));
        assertTrue(tag.contains("<com.zoffcc.applications.trifa.AirTabBar"));
        assertTrue(tag.contains("android:visibility=\"gone\""));
        assertTrue(tag.contains("android:layout_alignParentBottom=\"true\""));
        assertTrue(layout.contains("android:layout_above=\"@id/air_tab_bar\""));
    }

    // ---- helpers ----

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue("the end of " + signature, end > start);
        return source.substring(start, end);
    }
}
