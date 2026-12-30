package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.Locale;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0): a value put into our words in a right-to-left language keeps its own order. The
 * Persian reader found "-30dB" read "30dB-" and "#A1B2C3" "A1B2C3#" inside a right-to-left sentence; translations may
 * hold no direction controls, so the app isolates what it puts in (FSI ... PDI), and the mark of a key in the label of
 * a member or contact without a name ("Member #A1B2C3") between LRI and PDI, on the screen only: what a forward
 * writes stays as before.
 */
public class BidiIsolationTest
{
    private static final String FSI = "⁨";
    private static final String LRI = "⁦";
    private static final String PDI = "⁩";
    private static final String KEY = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789A1B2C3";

    @Test
    public void the_right_to_left_languages_of_the_set()
    {
        for (final String tag : new String[]{"ar", "ar-EG", "fa", "ur", "ps", "pa-PK", "pa-Arab-PK", "sd", "ug-CN"})
        {
            assertTrue(tag, AppLanguages.rightToLeft(Locale.forLanguageTag(tag)));
        }
        // Gurmukhi Punjabi and Sindhi in Devanagari are no languages of the set; Kurmanji and Yoruba are Latin.
        for (final String tag : new String[]{"en", "ru", "zh-CN", "hi", "tr", "he", "xx", "pa", "pa-IN", "sd-Deva-IN",
                                             "ku", "yo"})
        {
            assertFalse(tag, AppLanguages.rightToLeft(Locale.forLanguageTag(tag)));
        }
        assertFalse(AppLanguages.rightToLeft(null));
    }

    @Test
    public void a_value_put_into_our_words_is_isolated_in_a_right_to_left_language()
    {
        final Object[] isolated = AirUi.isolatedArgs(true, "-30dB", "#A1B2C3", 5);
        assertArrayEquals(new Object[]{FSI + "-30dB" + PDI, FSI + "#A1B2C3" + PDI, 5}, isolated);
        final String said = String.format(Locale.forLanguageTag("fa"), "مقدار %1$s، رنگ %2$s", isolated);
        assertTrue(said, said.contains(FSI + "-30dB" + PDI));
        assertTrue(said, said.contains(FSI + "#A1B2C3" + PDI));
        // Already isolated, a name or a key mark keeps its isolates and gets no second pair.
        assertArrayEquals(new Object[]{FSI + "Ample" + PDI, LRI + "#A1B2C3" + PDI},
                          AirUi.isolatedArgs(true, FSI + "Ample" + PDI, LRI + "#A1B2C3" + PDI));
        // Left to right, nothing changes.
        assertArrayEquals(new Object[]{"-30dB", "#A1B2C3", 5}, AirUi.isolatedArgs(false, "-30dB", "#A1B2C3", 5));
        assertEquals(FSI + "+4 %" + PDI, AirUi.isolatedValue(true, "+4 %"));
        assertEquals("+4 %", AirUi.isolatedValue(false, "+4 %"));
    }

    @Test
    public void the_signed_values_of_the_wallpaper_are_isolated()
    {
        assertTrue(body(java("AirWallpapers.java"),
                        "static String movedLine(@NonNull final Context context, @NonNull final KqBackground.Moved moved)")
                           .contains("return AirUi.isolatedString(context,"));
        // KHANDAQ (APP-15 level 5h): a slider's value is set on the one shown (AirFocusKeep.standing).
        assertTrue(java("AirWallpaperActivity.java")
                           .contains("AirFocusKeep.standing(value).setText(AirUi.isolatedValue(this, text));"));
    }

    /** The key of a request read "EB6A BBDC 0142" in Arabic (seen on the emulator): its groups keep their order. */
    @Test
    public void the_key_of_a_request_keeps_its_groups_in_order()
    {
        final String card = java("AirAdapter.java");
        assertTrue(card.contains("final String shownKey = AirUi.isolatedValue(context, grouped);"));
        assertTrue(card.contains("final String line = context.getString(R.string.air_request_key_format, shownKey);"));
        assertEquals(FSI + "0142 EB6A BBDC" + PDI, AirUi.isolatedValue(true, "0142 EB6A BBDC"));
    }

    @Test
    public void the_key_mark_of_a_label_without_a_name_reads_left_to_right_on_the_screen_only()
    {
        final String format = NameRules.isolateKeyTag("عضو #%1$s");
        assertEquals("عضو " + LRI + "#%1$s" + PDI, format);
        final String shown = NameRules.fallbackLabel(KEY, format);
        assertEquals("عضو " + LRI + "#A1B2C3" + PDI, shown);
        assertTrue(NameRules.isKeyLabel(shown, KEY));
        assertEquals("عضو #A1B2C3", NameRules.withoutKeyTagIsolates(shown));
        assertEquals("Member #A1B2C3", NameRules.withoutKeyTagIsolates("Member #A1B2C3"));
        // Only in a right-to-left language; English and the vectors keep the format as it is.
        assertEquals("Member #%1$s", NameRulesText.labelFormatFor(false, "Member #%1$s"));
        assertEquals("عضو " + LRI + "#%1$s" + PDI, NameRulesText.labelFormatFor(true, "عضو #%1$s"));
        assertEquals("Member #%1$s", NameRulesText.memberLabelFormat(null));
        final String text = java("NameRulesText.java");
        assertTrue(text.contains("return labelFormatFor(rightToLeft(context), format(context, R.string.name_fallback_member, "
                                 + "\"Member #%1$s\"));"));
        assertTrue(text.contains("return labelFormatFor(rightToLeft(context), format(context, R.string.name_fallback_contact, "
                                 + "\"Contact #%1$s\"));"));
        // What a forward writes has no isolates of the mark.
        final String forward = java("FavoritesChatHelper.java");
        assertTrue(forward.contains("NameRules.withoutKeyTagIsolates(HelperFriend.contact_fallback_label(m.tox_friendpubkey))"));
        assertTrue(forward.contains("NameRules.withoutKeyTagIsolates(HelperFriend.member_fallback_label(m.tox_group_peer_pubkey))"));
        assertTrue(forward.contains("NameRules.withoutKeyTagIsolates(GroupMessageLayoutHelper.plainTextForMessage(context, m))"));
    }
}
