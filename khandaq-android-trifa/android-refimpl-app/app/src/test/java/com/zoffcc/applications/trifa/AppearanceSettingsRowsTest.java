package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 16, stage 4): the choices of Appearance on Android. A pick goes into the open profile's document,
 * and the segment shows what the profile holds. The segment itself is AirScreenKit's, as the theme's; unit tests run
 * without the app's resources, so its strings and its drawing are checked in the source and on a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AppearanceSettingsRowsTest
{
    @Before
    public void setUp()
    {
        ProfileAppearance.close();
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
    }

    @Test
    public void the_chat_list_is_picked_into_the_profile()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, true);
        assertEquals("a new profile shows Compact", 1, SettingsTabFragment.chatListIndex());
        SettingsTabFragment.pickChatList(0);
        assertEquals(AppearanceDocument.DENSITY_REGULAR, ProfileAppearance.density());
        assertEquals(0, SettingsTabFragment.chatListIndex());
        assertTrue(row.json, row.json.contains("\"density\":\"regular\""));
        SettingsTabFragment.pickChatList(1);
        assertTrue(row.json, row.json.contains("\"density\":\"compact\""));
    }

    @Test
    public void the_faces_per_script_are_picked_into_the_profile()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, true);
        assertEquals(0, SettingsTabFragment.latinIndex());
        assertEquals(0, SettingsTabFragment.arabicIndex());
        SettingsTabFragment.pickArabic(1);
        assertEquals(AppearanceDocument.FACE_NASKH, ProfileAppearance.arabic());
        assertEquals("the other script keeps its face", AppearanceDocument.FACE_PLEX, ProfileAppearance.latin());
        assertEquals(1, SettingsTabFragment.arabicIndex());
        SettingsTabFragment.pickLatin(1);
        assertEquals(AppearanceDocument.FACE_SYSTEM, ProfileAppearance.latin());
        assertEquals(AppearanceDocument.FACE_NASKH, ProfileAppearance.arabic());
        assertEquals(1, SettingsTabFragment.latinIndex());
        SettingsTabFragment.pickArabic(2);
        assertEquals(AppearanceDocument.FACE_SYSTEM, ProfileAppearance.arabic());
        assertEquals(2, SettingsTabFragment.arabicIndex());
        assertTrue(row.json, row.json.contains("\"families\":{\"latin\":\"system\",\"arabic\":\"system\"}"));
    }

    @Test
    public void the_faces_per_script_are_a_section_of_appearance_said_in_full()
    {
        final String tab = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        assertTrue(tab.contains(
                "AirScreenKit.addSection(sectionTop, getString(R.string.air_settings_font_per_script), null,"));
        assertTrue(tab.contains("AirScreenKit.plateOf(context, latinFaceRow(context), arabicFaceRow(context))"));
        final String kit = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirScreenKit.java");
        assertTrue("TalkBack says the spoken names",
                   kit.contains("option.setContentDescription(name + \": \" + spoken[i]);")
                   && kit.contains("radio.setContentDescription(name + \": \" + spoken[i]);"));
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String strings = BubbleTokens.read("src/main/res/" + folder + "/strings_air.xml");
            for (final String name : new String[]{"air_settings_font_per_script", "air_font_latin", "air_font_arabic",
                                                  "air_font_plex", "air_font_naskh", "air_font_system",
                                                  "air_font_plex_spoken", "air_font_naskh_spoken",
                                                  "air_font_system_spoken"})
            {
                assertTrue(folder + " " + name, strings.contains("<string name=\"" + name + "\">"));
            }
        }
    }

    @Test
    public void the_chat_list_is_a_row_of_appearance_in_the_four_languages()
    {
        final String tab = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        assertTrue(tab.contains("AirScreenKit.plateOf(context, themeRow(context, prefs),"));
        assertTrue(tab.contains("chatListRow(context)));"));
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String strings = BubbleTokens.read("src/main/res/" + folder + "/strings_air.xml");
            for (final String name : new String[]{"air_settings_chat_list", "air_chat_list_regular",
                                                  "air_chat_list_compact"})
            {
                assertTrue(folder + " " + name, strings.contains("<string name=\"" + name + "\">"));
            }
        }
    }
}
