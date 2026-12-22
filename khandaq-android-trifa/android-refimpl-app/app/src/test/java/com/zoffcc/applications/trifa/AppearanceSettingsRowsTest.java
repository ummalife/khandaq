package com.zoffcc.applications.trifa;

import android.app.Application;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
                   kit.contains("option.setContentDescription(name + join.label + spoken[i]);")
                   && kit.contains("radio.setContentDescription(name + join.label + spoken[i]);"));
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
    public void the_text_settings_are_picked_into_the_profile()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, true);
        assertEquals("M", 2, AirTextSettings.presetIndex());
        assertEquals(1, AirTextSettings.spacingIndex());
        assertEquals(24, AirTextSettings.sliderSteps());
        assertEquals("100 % on the slider", 4, AirTextSettings.sliderProgress(1f));

        AirTextSettings.pickPreset(4);
        assertEquals(1.25f, ProfileAppearance.messageSize(), 0f);
        assertEquals(4, AirTextSettings.presetIndex());
        assertEquals(9, AirTextSettings.sliderProgress(1.25f));
        AirTextSettings.pickPreset(0);
        assertEquals("XS stands between two steps of the slider", 2, AirTextSettings.sliderProgress(0.875f));

        AirTextSettings.pickExact(10);
        assertEquals(1.3f, ProfileAppearance.messageSize(), 0f);
        assertEquals("a size of the slider only", -1, AirTextSettings.presetIndex());
        AirTextSettings.pickExact(AirTextSettings.sliderSteps());
        assertEquals(2f, ProfileAppearance.messageSize(), 0f);
        AirTextSettings.pickExact(0);
        assertEquals(0.8f, ProfileAppearance.messageSize(), 0f);
        assertTrue(row.json, row.json.contains("\"message\":0.8"));

        AirTextSettings.pickHeavier(true);
        assertTrue(ProfileAppearance.heavier());
        AirTextSettings.pickSpacing(2);
        assertEquals(KqTypeScale.Spacing.RELAXED, ProfileAppearance.spacing());
        assertEquals(2, AirTextSettings.spacingIndex());
        AirTextSettings.pickSpacing(0);
        assertEquals(KqTypeScale.Spacing.COMPACT, ProfileAppearance.spacing());
        assertTrue(row.json, row.json.contains("\"weight\":\"heavier\"") && row.json.contains("\"spacing\":\"compact\""));

        SettingsTabFragment.pickArabic(1);
        AirTextSettings.pickDefault();
        assertTrue(ProfileAppearance.textIsDefault());
        assertEquals(2, AirTextSettings.presetIndex());
        assertEquals(0, SettingsTabFragment.arabicIndex());
        assertEquals("the chat list stays", 1, SettingsTabFragment.chatListIndex());
    }

    @Test
    public void the_interface_size_is_picked_into_the_profile()
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(null);
        ProfileAppearance.open(row, null, true);
        final KqTypeScale.Kind face = KqTypeScale.Kind.INTERFACE;
        assertEquals(2, AirTextSettings.presetIndex(face));
        assertEquals("85 to 150 % in 5 % steps", 13, AirTextSettings.sliderSteps(face));
        assertEquals(3, AirTextSettings.sliderProgress(face, 1f));
        assertTrue(AirTextSettings.pickSize(face, KqTypeScale.preset(4)));
        assertEquals(1.25f, ProfileAppearance.interfaceSize(), 0f);
        assertEquals("the message size stays", 1f, ProfileAppearance.messageSize(), 0f);
        assertEquals(4, AirTextSettings.presetIndex(face));
        assertTrue("the slider's last step", AirTextSettings.pickSize(face, AirTextSettings.sliderFactor(face, 13)));
        assertEquals(1.5f, ProfileAppearance.interfaceSize(), 0f);
        assertTrue(row.json, row.json.contains("\"interface\":1.5"));
        assertFalse("the same size: nothing to make again", AirTextSettings.pickSize(face, 1.5f));
        assertEquals("its first step", 0.85f, AirTextSettings.sliderFactor(face, 0), 0f);
        assertTrue("Default puts it back, and the activity is made again", AirTextSettings.pickDefault());
        assertEquals(1f, ProfileAppearance.interfaceSize(), 0f);
    }

    @Test
    public void a_size_is_written_as_the_language_of_the_app_writes_a_percentage()
    {
        org.robolectric.RuntimeEnvironment.setQualifiers("en");
        final android.content.Context context = androidx.test.core.app.ApplicationProvider.getApplicationContext();
        assertEquals("125%", AirTextSettings.percent(context, 1.25f));
        assertEquals("87.5%", AirTextSettings.percent(context, 0.875f));
        assertEquals("155%", AirTextSettings.percent(context, 1.55f));
        org.robolectric.RuntimeEnvironment.setQualifiers("ru");
        final String russian = AirTextSettings.percent(
                androidx.test.core.app.ApplicationProvider.getApplicationContext(), 1.25f);
        assertTrue(russian, russian.startsWith("125") && russian.endsWith("%") && russian.length() == 5);
    }

    @Test
    public void the_text_settings_are_sections_of_appearance_in_the_four_languages()
    {
        final String tab = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        final int size = tab.indexOf("getString(R.string.air_settings_message_size), null,");
        final int face = tab.indexOf("getString(R.string.air_settings_interface_size), null,");
        final int faces = tab.indexOf("getString(R.string.air_settings_font_per_script), null,");
        final int spacing = tab.indexOf("getString(R.string.air_settings_line_spacing), null,");
        assertTrue("the order of iOS", size > 0 && size < face && face < faces && faces < spacing);
        assertTrue(tab.contains("text.messagePlate());") && tab.contains("text.interfacePlate());")
                   && tab.contains("text.spacingPlate());"));
        final String text = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/AirTextSettings.java");
        assertTrue("TalkBack says the presets in full", text.contains(
                "AirScreenKit.segment(context, name, PRESET_LABELS, spoken, presetIndex(kind),"));
        assertTrue("and the slider's value as the percentage",
                   text.contains("ViewCompat.setStateDescription(sliders[at], text);"));
        // The heading of the section names the size and the spacing; their segments stand without a title of their own.
        // KHANDAQ (redesign v2, C11): and with no card, under the heading, as the kit draws them.
        assertTrue(text.contains("return segments[at];"));
        assertTrue(text.contains("return AirScreenKit.segment(context, name, labels, spacingIndex(), index -> {"));
        assertTrue(tab.contains("text.messagePresets(), text.preview(), text.messagePlate());"));
        assertTrue(tab.contains("text.interfacePresets(), text.interfacePlate());"));
        assertTrue(tab.contains("text.spacingSegment(), text.spacingPlate());"));
        assertTrue(!text.contains("SettingsTabFragment.titledRow("));
        assertTrue("a new interface size makes the activity again, never during a call",
                   text.contains("if (Callstate.state == 0 && pickSize(kind, factor))")
                   && tab.contains("ThemeTransitionHelper.recreateWithCrossfade(activity);"));
        // The old row of seven sizes is gone from Settings; its key is read once into the profile, never written.
        assertTrue(BubbleTokens.read("src/main/res/xml/pref_general.xml").indexOf("global_font_size") < 0);
        for (final String folder : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            final String strings = BubbleTokens.read("src/main/res/" + folder + "/strings_air.xml");
            for (final String name : new String[]{"air_settings_message_size", "air_settings_message_size_exact",
                                                  "air_size_xs_spoken", "air_size_s_spoken", "air_size_m_spoken",
                                                  "air_size_l_spoken", "air_size_xl_spoken", "air_settings_heavier",
                                                  "air_settings_heavier_detail", "air_settings_line_spacing",
                                                  "air_line_compact", "air_line_normal", "air_line_relaxed",
                                                  "air_settings_text_default", "air_settings_interface_size",
                                                  "air_settings_interface_size_exact"})
            {
                assertTrue(folder + " " + name, strings.contains("<string name=\"" + name + "\">"));
            }
        }
    }

    @Test
    public void the_chat_list_is_a_row_of_appearance_in_the_four_languages()
    {
        final String tab = BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        // KHANDAQ (task 16, stage 2b, part 2): after the text settings, as on iOS; Mode and the themes come first.
        assertTrue(tab.contains(
                "AirScreenKit.addSection(sectionTop, null, null, AirScreenKit.plateOf(context, chatListRow(context)));"));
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
