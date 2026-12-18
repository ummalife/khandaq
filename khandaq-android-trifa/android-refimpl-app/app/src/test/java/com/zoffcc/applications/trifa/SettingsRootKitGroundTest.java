package com.zoffcc.applications.trifa;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (QA on the emulator 18.12.2026, the kit's Settings): the list of sections lies on the surface, its rows flat
 * on it, and the profile card at its top stands on the page's ground, as the kit draws them; it was the other way round.
 * The state of your node on the card is in the colour of its dot while you are online, at the medium weight, as the
 * kit's .id-online.
 */
public class SettingsRootKitGroundTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_list_on_the_surface_and_the_card_on_the_ground()
    {
        final String tab = ChatPinsTest.read("src/main/res/layout/fragment_settings_tab.xml");
        final int content = tab.indexOf("android:id=\"@+id/settings_tab_content\"");
        assertTrue(tab.substring(content, tab.indexOf("<", content)).contains("android:background=\"?attr/kqSurface\""));
        final int section = tab.indexOf("android:id=\"@+id/settings_tab_section\"");
        assertTrue("a section keeps the ground", tab.substring(section, tab.indexOf("<", section))
                                                  .contains("android:background=\"?attr/kqBg\""));
        // Read as it is: the file has "image/*" in a string, which a bare read would take for a comment.
        assertTrue(ChatPinsTest.read(JAVA + "SettingsTabFragment.java")
                               .contains("cardPlate.setBackgroundResource(R.drawable.air_bg_plate_ground);"));
        assertTrue(ChatPinsTest.read("src/main/res/drawable/air_bg_plate_ground.xml")
                               .contains("<solid android:color=\"?attr/kqBg\" />"));
    }

    @Test
    public void online_is_said_in_the_colour_of_its_dot()
    {
        final String card = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirProfileCard.java"));
        assertTrue(card.contains("caseDIRECT:caseRELAY:dotColor=R.color.kq_live;textColor=R.color.kq_live;break;"));
        assertTrue(ChatPinsTest.read("src/main/res/layout/air_profile_card.xml")
                               .contains("android:textAppearance=\"@style/TextAppearance.KQ.Air.CaptionMedium\""));
    }
}
