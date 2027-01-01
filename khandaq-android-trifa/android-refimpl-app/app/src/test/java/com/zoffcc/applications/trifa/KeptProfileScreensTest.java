package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): where the profiles set aside stand, and the page of a profile
 * that does not open. The resources of the app are not in the unit tests, so these screens are read from their code,
 * as the other screens' tests read theirs; what the rows do is KeptProfilesTest's and SetAsideFromSignInTest's.
 */
public class KeptProfileScreensTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String file)
    {
        return BubbleTokens.read(JAVA + file);
    }

    /** The body of the method whose head begins with {@code head}, its braces matched. */
    private static String body(final String code, final String head)
    {
        final int at = code.indexOf(head);
        assertTrue(head, at >= 0);
        final int open = code.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < code.length(); i++)
        {
            final char c = code.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}' && --depth == 0)
            {
                return code.substring(open, i + 1);
            }
        }
        throw new AssertionError("no end of " + head);
    }

    private static int count(final String text, final String part)
    {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    public void the_page_of_a_profile_that_does_not_open_begins_with_update_and_offers_it()
    {
        final String page = code("CheckPasswordActivity.java");
        // Its reason, with a password and without one, begins with "Update Khandaq and try again".
        assertEquals(2, count(page, "getString(R.string.air_signin_not_opened_update)"));
        // Update opens the page this copy updates from, then Set aside and create new stands under it.
        assertTrue(page.contains("StorePage.openForUpdate(this)"));
        assertTrue(page.contains("getString(R.string.air_signin_set_aside)"));
        // The sheets say the profile stays, and their verb is no delete, so not in the danger colour.
        assertTrue(page.contains("getString(R.string.air_signin_forgot_set_aside)"));
        assertTrue(page.contains("getString(R.string.air_signin_set_aside_message)"));
        assertEquals(2, count(page, "getString(R.string.air_signin_set_aside), false,"));

        final String open = body(code("StorePage.java"), "static String openForUpdate(");
        assertTrue(open.contains("UpdatePolicy.PLAY.equals(UpdateFlow.channelOf(context))"));
        assertTrue(open.contains("openPlay(context)"));
        assertTrue(open.contains("openWeb(context, DIRECT_PAGE)"));
    }

    @Test
    public void the_first_launch_lists_the_profiles_set_aside_over_move_a_profile()
    {
        final String first = body(code("AirFirstLaunchActivity.java"), "private View buildNamePage()");
        final int rows = first.indexOf("showKept();");
        assertTrue("the rows on the name page", rows > 0);
        assertTrue("over Move a profile",
                   rows < first.indexOf("moveButton = new AirSettingRow(this, getString(R.string.air_first_move_profile)"));
        final String kept = body(code("AirFirstLaunchActivity.java"), "private void showKept()");
        assertTrue(kept.contains("KeptProfileRows.rows(this, KeptProfiles.list(this), this::showKept)"));
    }

    @Test
    public void the_you_screen_lists_them_at_its_foot()
    {
        final String you = body(code("ProfileContentFragment.java"), "private void buildYouScreen(final View root)");
        final int rows = you.indexOf("KeptProfileRows.rows(requireActivity(), KeptProfiles.list(requireContext()),");
        assertTrue(rows > you.indexOf("you.bindProfile("));
        assertTrue("again after a delete", you.contains("() -> buildYouScreen(root)"));
    }

    @Test
    public void a_row_asks_open_or_delete_and_delete_is_asked_once_more()
    {
        final String rows = code("KeptProfileRows.java");
        assertTrue(rows.contains("new AirSettingRow(activity, activity.getString(R.string.kept_profile_row), true)"));
        assertTrue(rows.contains(".icon(R.drawable.kq_ic_box)"));
        final String ask = body(rows, "static void ask(");
        assertTrue(ask.contains("sheet.verbThen(activity.getString(R.string.kept_profile_open), false,"));
        assertTrue(ask.contains("sheet.otherVerb(activity.getString(R.string.air_you_delete_action),"));
        assertTrue(ask.contains("sheet.cancel(null);"));
        final String delete = body(rows, "private static void askDelete(");
        assertTrue(delete.contains("AirQuestion.ask(activity, activity.getString(R.string.air_you_delete_title),"));
        assertTrue("in the danger colour", delete.contains("activity.getString(R.string.air_you_delete_action), true,"));
        assertTrue(delete.contains("KeptProfiles.delete(activity, kept.folder)"));
        assertFalse("nothing is deleted before it is asked", ask.contains("KeptProfiles.delete("));
    }

    @Test
    public void the_toast_says_set_aside_only_when_this_start_set_the_save_aside()
    {
        final String service = code("TrifaToxService.java");
        assertTrue(service.contains("parked_now = current_savedata.renameTo("));
        assertTrue(service.contains("final boolean savedata_parked = parked_now;"));
        assertFalse(service.contains("!new File(MainActivity.app_files_directory, \"savedata.tox\").exists();"));
    }
}
