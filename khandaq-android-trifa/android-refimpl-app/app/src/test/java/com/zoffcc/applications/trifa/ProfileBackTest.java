package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, W7): Back and the up arrow of My profile go back to the tab it was opened from (Settings from
 * its card, Chats from the photo at the top of Chats), across a rebuild of the activity too; Back from any other tab
 * still goes to Chats. The shots of W7 had Settings, the card, My profile, Back land on Chats.
 */
public class ProfileBackTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void back_from_my_profile_goes_to_the_tab_it_was_opened_from()
    {
        assertEquals(R.id.bottom_nav_settings, AirTabs.backFromProfile(AirTabs.Tab.SETTINGS));
        assertEquals(R.id.main_screen_air, AirTabs.backFromProfile(AirTabs.Tab.CHATS));
        assertEquals(R.id.air_tab_contacts, AirTabs.backFromProfile(AirTabs.Tab.CONTACTS));
        // Opened from no tab (a state of an older build): Chats, as before.
        assertEquals(R.id.main_screen_air, AirTabs.backFromProfile(null));
    }

    @Test
    public void the_main_screen_keeps_where_my_profile_came_from_and_goes_back_there()
    {
        final String main = ChatPinsTest.read(JAVA + "MainActivity.java");
        final String open = ChatPinsTest.bare(ChatPinsTest.body(main, "void open_profile_activity()"));
        ChatPinsTest.assertInOrder(open, "if(currentMainTab!=R.id.bottom_nav_profile){profileOpenedFrom=AirTabs.Tab.ofId("
                                         + "currentMainTab);}", "switchMainTab(R.id.bottom_nav_profile);");
        // Back (the dispatcher's callback) and the up arrow take the same way.
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(main, "private boolean handleMainBack()"))
                               .contains("switchMainTab(upFrom(currentMainTab));"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(main, "public boolean onOptionsItemSelected("))
                               .contains("switchMainTab(upFrom(currentMainTab));"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(main, "private int upFrom(final int tabId)"))
                               .contains("returntabId==R.id.bottom_nav_profile?AirTabs.backFromProfile(profileOpenedFrom)"
                                         + ":R.id.main_screen_air;"));
        // A rebuild keeps it.
        assertTrue(ChatPinsTest.bare(main).contains("outState.putString(STATE_PROFILE_FROM,profileOpenedFrom.key);"));
        assertTrue(ChatPinsTest.bare(main).contains(
                "profileOpenedFrom=AirTabs.Tab.named(savedInstanceState.getString(STATE_PROFILE_FROM));"));
    }

    @Test
    public void my_qr_codes_copy_buttons_stay_side_by_side_where_their_labels_fit_on_two_lines()
    {
        assertTrue(ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirQrFullScreen.java"))
                               .contains("column.addView(AirScreenKit.buttonRowOfTwoLines(activity,copyId,copyLink),"
                                         + "rowParams);"));
        final String kit = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirScreenKit.java"));
        assertTrue(kit.contains("if(!sideBySide&&twoLines){sideBySide=labelsWholeIn((available-gap*(shown-1))/shown);}"));
        assertTrue(kit.contains("if(lines>2||layout.getLineEnd(lines-1)<words.length()){returnfalse;}"));
    }
}
