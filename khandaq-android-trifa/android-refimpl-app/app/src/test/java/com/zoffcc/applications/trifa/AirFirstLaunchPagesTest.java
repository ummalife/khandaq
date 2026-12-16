package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C01 start): the first launch as the kit's pages. The steps of making a profile (the name, the
 * password) are counted over the pages in words and bars; the bar names what is done; every page has its main action
 * under its fields, with the reason it waits; moving a profile in waits at the foot of the first page. Unit tests run
 * without the app's resources, so the wiring is checked in the source.
 */
public class AirFirstLaunchPagesTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void two_steps_are_counted_over_the_pages_in_words()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains("private static final int STEPS = 2;"));
        assertTrue(first.contains("column.addView(progress, AirScreenKit.matchWidth());"));
        assertFalse("the steps left the bar", first.contains("air_screen_toolbar"));
        assertFalse("the ID page counts no step",
                    BubbleTokens.read(JAVA + "AirIdReadyActivity.java").contains("AirStepKit.Progress"));
        final String kit = BubbleTokens.read(JAVA + "AirStepKit.java");
        assertTrue(kit.contains("words.setText(said);\n            setContentDescription(said);"));
        assertTrue("the words are said once, for the whole",
                   kit.contains("words.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);"));
    }

    @Test
    public void every_page_has_its_main_action_under_its_fields()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains(
                "bars[PAGE_NAME] = new AirStepKit.MainBar(page, getString(R.string.air_first_next),"));
        assertTrue(first.contains(
                "bars[PAGE_PASSWORD] = new AirStepKit.MainBar(page, getString(R.string.air_first_create),"));
        assertTrue(first.contains(
                "bars[PAGE_IMPORT] = new AirStepKit.MainBar(page, getString(R.string.air_import_confirm),"));
        assertFalse("the bar above the keyboard is not used here", first.contains("new AirStepKit.MainBar(this,"));
        assertTrue(first.contains("final AirStepKit.MainBar bar = bars[page];"));
        assertTrue(first.contains("bars[page].setBusy(words);"));
        final String kit = BubbleTokens.read(JAVA + "AirStepKit.java");
        assertTrue("the page's action is the accent button",
                   kit.contains("this(AirScreenKit.accentButton(page.getContext(), label, 0),"));
        assertTrue("the other pages keep the bar above the keyboard",
                   kit.contains("final LinearLayout bottom = activity.findViewById(R.id.air_screen_bottom);"));
    }

    @Test
    public void the_bar_names_what_is_done_in_every_language()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        assertTrue(first.contains("actionBar.setTitle(target == PAGE_NAME ? R.string.air_first_new_profile"));
        assertTrue(first.contains(": target == PAGE_PASSWORD ? R.string.air_first_password_set"));
        int locales = 0;
        final File[] folders = new File(root()).listFiles();
        assertTrue(folders != null);
        for (File folder : folders)
        {
            final File strings = new File(folder, "strings_air_start.xml");
            if (!strings.isFile())
            {
                continue;
            }
            final String xml = BubbleTokens.read(RES + folder.getName() + "/strings_air_start.xml");
            assertTrue(folder.getName(), xml.contains("<string name=\"air_first_new_profile\">"));
            locales++;
        }
        assertEquals(37, locales);
    }

    @Test
    public void moving_a_profile_in_waits_at_the_foot_of_the_first_page()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        final int start = first.indexOf("private View buildNamePage()");
        final String page = first.substring(start, first.indexOf("\n    }\n", start));
        final int next = page.indexOf("bars[PAGE_NAME] = new AirStepKit.MainBar(");
        final int rest = page.indexOf("page.addView(rest,");
        final int row = page.indexOf(
                "moveButton = new AirSettingRow(this, getString(R.string.air_first_move_profile), true);");
        assertTrue(next > 0 && rest > next && row > rest);
        assertTrue(page.contains("moveButton.icon(R.drawable.kq_ic_arrow_left_right);"));
        assertTrue(page.contains("moveButton.setOnClickListener(v -> pickFile());"));
        assertTrue("the name field is the kit's", page.contains("nameField.pageLook(R.drawable.kq_ic_pencil);"));
    }

    @Test
    public void the_password_page_offers_the_way_without_one_and_says_what_it_means()
    {
        final String first = BubbleTokens.read(JAVA + "AirFirstLaunchActivity.java");
        final int start = first.indexOf("private View buildPasswordPage()");
        final String page = first.substring(start, first.indexOf("\n    }\n", start));
        assertTrue(page.contains("AirScreenKit.heroTile(this, R.drawable.kq_ic_lock_keyhole, R.color.kq_sunken,"));
        final int fields = page.indexOf("page.addView(passwordFields,");
        final int note = page.indexOf("page.addView(modeNote,");
        final int create = page.indexOf("bars[PAGE_PASSWORD] = new AirStepKit.MainBar(");
        final int link = page.indexOf("page.addView(modeLink,");
        assertTrue("the meaning stands over Create profile, the other way under it",
                   fields > 0 && note > fields && create > note && link > create);
        assertTrue(page.contains("modeLink.setOnClickListener(v -> choose(!withPassword));"));
        final int update = first.indexOf("private void updateChoice(final boolean animate)");
        final String choice = first.substring(update, first.indexOf("\n    }\n", update));
        assertTrue(choice.contains("modeLink.setText(withPassword ? R.string.air_first_password_skip"
                                   + " : R.string.air_first_password_set);"));
        assertTrue(choice.contains("modeNote.setText(withPassword ? R.string.air_first_password_set_detail"));
        assertTrue(choice.contains(": R.string.air_first_password_skip_detail);"));
        assertTrue("busy, the way cannot change", first.contains("modeLink.setEnabled(!busy);"));
        assertTrue("the meaning is said when it changes", page.contains(
                "ViewCompat.setAccessibilityLiveRegion(modeNote, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE);"));
    }

    private static String root()
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        return new File(RES).isDirectory() ? RES : "app/" + RES;
    }
}
