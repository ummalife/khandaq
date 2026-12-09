package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (follow-ups 09.12; docs/APP-LANGUAGES.md, section 3, the words of the libraries): what Material Components
 * says through the app's widgets, "Error" on the icon of a field with an error, the actions of a bottom sheet, "Tab"
 * on an item of the bottom bar and the count of its badge, reads in the language of the app in every language of the
 * set, as AppCompatWordsTest holds for AppCompat. Material carries its words in some languages; for the others the app
 * holds these in values-&lt;language&gt;/strings_material.xml. Only the words of the widgets the app uses: Material's
 * pickers of dates and times, its slider, chips, search view and split buttons are not on our screens. Its "Show
 * password" is the app's own word everywhere (password_toggle_content_description).
 */
public class MaterialWordsTest
{
    private static final String FILE = "strings_material.xml";
    /** The Material whose folders LIBRARY_FOLDERS lists; another version needs its folders read again. */
    private static final String VERSION = "com.google.android.material:material:1.13.0";
    /** The values-* folders of languages in Material 1.13.0's AAR (its res/, read on 09.12.2026). */
    private static final List<String> LIBRARY_FOLDERS = Arrays.asList(
            "af", "am", "ar", "as", "az", "b+es+419", "b+sr+Latn", "be", "bg", "bn", "bs", "ca", "cs", "da", "de", "el",
            "en-rGB", "es", "es-rUS", "et", "eu", "fa", "fi", "fr", "fr-rCA", "gl", "gu", "hi", "hr", "hu", "hy", "in",
            "is", "it", "iw", "ja", "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv", "mk", "ml", "mn", "mr", "ms",
            "my", "nb", "ne", "nl", "or", "pa", "pl", "pt-rBR", "pt-rPT", "ro", "ru", "si", "sk", "sl", "sq", "sr", "sv",
            "sw", "ta", "te", "th", "tl", "tr", "uk", "ur", "uz", "vi", "zh-rCN", "zh-rHK", "zh-rTW", "zu");
    /** Material's words on our screens, by name in this order, with their English (a plural by its "other"). */
    private static final Map<String, String> ENGLISH = new LinkedHashMap<>();

    static
    {
        final String[][] words = {
                {"error_icon_content_description", "Error"},
                {"bottomsheet_action_collapse", "Collapse the bottom sheet"},
                {"bottomsheet_action_expand", "Expand the bottom sheet"},
                {"bottomsheet_action_expand_halfway", "Expand halfway"},
                {"item_view_role_description", "Tab"},
                {"mtrl_badge_content_description", "%d new notifications"},
                {"mtrl_badge_numberless_content_description", "New notification"},
                {"mtrl_exceed_max_badge_number_content_description", "More than %1$d new notifications"},
        };
        for (final String[] word : words)
        {
            ENGLISH.put(word[0], word[1]);
        }
    }

    /**
     * A language is carried by Material only through a folder of its own code: resConfigs keeps exactly the codes of the
     * set (Material's pt-rBR and pt-rPT are not in the APK), and the app's "pt" would not match a folder with a region.
     */
    private static boolean carried(final String qualifier)
    {
        return LIBRARY_FOLDERS.contains(qualifier);
    }

    @Test
    public void the_folders_are_those_of_the_material_the_app_builds_with() throws IOException
    {
        assertTrue("Material changed: read the values-* folders of its AAR again into LIBRARY_FOLDERS",
                   AppCompatWordsTest.read("build.gradle").contains("implementation '" + VERSION + "'"));
    }

    @Test
    public void every_language_of_the_set_says_materials_words_in_its_own() throws IOException
    {
        final List<String> wrong = new ArrayList<>();
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String code = AppLanguageList.LANGUAGES[i];
            final String qualifier = AppLanguageList.QUALIFIERS[i];
            final Map<String, String> words = AppCompatWordsTest.held(qualifier, FILE);
            if ("en".equals(code) || (words == null && carried(qualifier)))
            {
                continue;
            }
            if (words == null)
            {
                wrong.add(code + ": Material has no values-" + qualifier + " and the app holds none of its words");
                continue;
            }
            for (final Map.Entry<String, String> english : ENGLISH.entrySet())
            {
                final String said = words.get(english.getKey());
                if (said == null || said.isEmpty() || said.equals(english.getValue())
                    || AppCompatWordsTest.gurmukhi(said))
                {
                    wrong.add(code + ": " + english.getValue() + " = " + said);
                }
            }
        }
        // Every language left with English, or with Gurmukhi for Shahmukhi, is named at once.
        assertEquals(new ArrayList<String>(), wrong);
    }

    /** Where the app holds Material's words, it holds all of these, in this order, with their arguments. */
    @Test
    public void a_language_that_holds_materials_words_holds_all_of_them() throws IOException
    {
        int files = 0;
        for (final String qualifier : AppLanguageList.QUALIFIERS)
        {
            final Map<String, String> words = AppCompatWordsTest.held(qualifier, FILE);
            if (words == null)
            {
                continue;
            }
            files++;
            assertEquals(qualifier, new ArrayList<>(ENGLISH.keySet()), new ArrayList<>(words.keySet()));
            assertTrue(qualifier, words.get("mtrl_badge_content_description").contains("%d"));
            assertTrue(qualifier, words.get("mtrl_exceed_max_badge_number_content_description").contains("%1$d"));
        }
        assertTrue("the languages Material lacks, Shahmukhi among them", files >= 10);
        assertTrue(AppCompatWordsTest.held("pa-rPK", FILE) != null);
    }
}
