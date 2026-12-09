package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (follow-ups 09.12; docs/APP-LANGUAGES.md, section 3, AppCompat's words): what AppCompat says on our
 * screens, a screen reader's "Navigate up" on the back arrow of a toolbar, "More options" on the overflow, "Done" on
 * the close of a selection, the buttons of a search field, reads in the language of the app in every language of the
 * set. AppCompat carries its words in some languages; for the others the app holds them in
 * values-&lt;language&gt;/strings_appcompat.xml, which override the library's and fork nothing. A language counts as
 * carried only by its own folder: AppCompat's values-pa is Punjabi in Gurmukhi, no words for a reader of Shahmukhi
 * (values-pa-rPK). MaterialWordsTest holds the same of Material Components.
 */
public class AppCompatWordsTest
{
    private static final String RES = "src/main/res/";
    private static final String FILE = "strings_appcompat.xml";
    /** The AppCompat whose folders LIBRARY_FOLDERS lists; another version needs its folders read again. */
    private static final String VERSION = "androidx.appcompat:appcompat:1.6.1";
    /** The values-* folders of languages in AppCompat 1.6.1's AAR (its res/, read on 09.12.2026). */
    private static final List<String> LIBRARY_FOLDERS = Arrays.asList(
            "af", "am", "ar", "as", "az", "b+sr+Latn", "be", "bg", "bn", "bs", "ca", "cs", "da", "de", "el", "en-rAU",
            "en-rCA", "en-rGB", "en-rIN", "en-rXC", "es", "es-rUS", "et", "eu", "fa", "fi", "fr", "fr-rCA", "gl", "gu",
            "hi", "hr", "hu", "hy", "in", "is", "it", "iw", "ja", "ka", "kk", "km", "kn", "ko", "ky", "lo", "lt", "lv",
            "mk", "ml", "mn", "mr", "ms", "my", "nb", "ne", "nl", "or", "pa", "pl", "pt", "pt-rBR", "pt-rPT", "ro", "ru",
            "si", "sk", "sl", "sq", "sr", "sv", "sw", "ta", "te", "th", "tl", "tr", "uk", "ur", "uz", "vi", "zh-rCN",
            "zh-rHK", "zh-rTW", "zu");
    /** AppCompat 1.6.1's words, by name in the order of its English, with that English. */
    private static final Map<String, String> ENGLISH = new LinkedHashMap<>();

    static
    {
        final String[][] words = {
                {"abc_action_bar_home_description", "Navigate home"},
                {"abc_action_bar_up_description", "Navigate up"},
                {"abc_action_menu_overflow_description", "More options"},
                {"abc_action_mode_done", "Done"},
                {"abc_activity_chooser_view_see_all", "See all"},
                {"abc_activitychooserview_choose_application", "Choose an app"},
                {"abc_capital_off", "OFF"},
                {"abc_capital_on", "ON"},
                {"abc_menu_alt_shortcut_label", "Alt+"},
                {"abc_menu_ctrl_shortcut_label", "Ctrl+"},
                {"abc_menu_delete_shortcut_label", "delete"},
                {"abc_menu_enter_shortcut_label", "enter"},
                {"abc_menu_function_shortcut_label", "Function+"},
                {"abc_menu_meta_shortcut_label", "Meta+"},
                {"abc_menu_shift_shortcut_label", "Shift+"},
                {"abc_menu_space_shortcut_label", "space"},
                {"abc_menu_sym_shortcut_label", "Sym+"},
                {"abc_prepend_shortcut_label", "Menu+"},
                {"abc_search_hint", "Search…"},
                {"abc_searchview_description_clear", "Clear query"},
                {"abc_searchview_description_query", "Search query"},
                {"abc_searchview_description_search", "Search"},
                {"abc_searchview_description_submit", "Submit query"},
                {"abc_searchview_description_voice", "Voice search"},
                {"abc_shareactionprovider_share_with", "Share with"},
                {"abc_shareactionprovider_share_with_application", "Share with %s"},
                {"abc_toolbar_collapse_description", "Collapse"},
                {"search_menu_title", "Search"},
        };
        for (final String[] word : words)
        {
            ENGLISH.put(word[0], word[1]);
        }
    }

    /** The words a person hears or sees on the app's screens: they must not stay English. */
    private static final List<String> SHOWN = Arrays.asList(
            "abc_action_bar_up_description", "abc_action_bar_home_description", "abc_action_menu_overflow_description",
            "abc_action_mode_done", "abc_searchview_description_clear", "abc_searchview_description_query",
            "abc_searchview_description_search", "abc_searchview_description_submit",
            "abc_searchview_description_voice", "abc_toolbar_collapse_description");

    static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /**
     * A library's words the app holds in a resource folder, by name in the file's order (a plural by the text of its
     * last item); null without the file.
     */
    static Map<String, String> held(final String qualifier, final String file) throws IOException
    {
        final Path path = Paths.get(RES + "values-" + qualifier + "/" + file);
        if (!Files.isRegularFile(path))
        {
            return null;
        }
        final Map<String, String> words = new LinkedHashMap<>();
        final Matcher found = Pattern.compile("<string name=\"([a-z_]+)\">([^<]*)</string>|<plurals name=\"([a-z_]+)\">"
                                              + "(?:\\s*<item quantity=\"[a-z]+\">([^<]*)</item>)+")
                                     .matcher(read(path.toString()));
        while (found.find())
        {
            if (found.group(1) != null)
            {
                words.put(found.group(1), found.group(2));
            }
            else
            {
                words.put(found.group(3), found.group(4));
            }
        }
        return words;
    }

    private static Map<String, String> held(final String qualifier) throws IOException
    {
        return held(qualifier, FILE);
    }

    static boolean gurmukhi(final String text)
    {
        return text.codePoints().anyMatch(c -> c >= 0x0A00 && c <= 0x0A7F);
    }

    @Test
    public void the_folders_are_those_of_the_appcompat_the_app_builds_with() throws IOException
    {
        assertTrue("AppCompat changed: read the values-* folders of its AAR again into LIBRARY_FOLDERS",
                   read("build.gradle").contains("implementation '" + VERSION + "'"));
    }

    @Test
    public void every_language_of_the_set_says_appcompats_words_in_its_own() throws IOException
    {
        final List<String> wrong = new ArrayList<>();
        for (int i = 0; i < AppLanguageList.LANGUAGES.length; i++)
        {
            final String code = AppLanguageList.LANGUAGES[i];
            final String qualifier = AppLanguageList.QUALIFIERS[i];
            final Map<String, String> words = held(qualifier);
            if ("en".equals(code) || (words == null && LIBRARY_FOLDERS.contains(qualifier)))
            {
                continue;
            }
            if (words == null)
            {
                wrong.add(code + ": AppCompat has no values-" + qualifier + " and the app holds none of its words");
                continue;
            }
            for (final String name : SHOWN)
            {
                final String said = words.get(name);
                if (said == null || said.isEmpty() || said.equals(ENGLISH.get(name)) || gurmukhi(said))
                {
                    wrong.add(code + ": " + ENGLISH.get(name) + " = " + said);
                }
            }
        }
        // Every language left with English, or with Gurmukhi for Shahmukhi, is named at once.
        assertEquals(new ArrayList<String>(), wrong);
    }

    /** Where the app holds AppCompat's words, it holds all of them, in the library's order, with their arguments. */
    @Test
    public void a_language_that_holds_appcompats_words_holds_all_of_them() throws IOException
    {
        int files = 0;
        for (final String qualifier : AppLanguageList.QUALIFIERS)
        {
            final Map<String, String> words = held(qualifier);
            if (words == null)
            {
                continue;
            }
            files++;
            assertEquals(qualifier, new ArrayList<>(ENGLISH.keySet()), new ArrayList<>(words.keySet()));
            assertTrue(qualifier, words.get("abc_shareactionprovider_share_with_application").contains("%s"));
            for (final String said : words.values())
            {
                assertTrue(qualifier + ": " + said, said.indexOf('…') < 0 && said.indexOf('—') < 0);
            }
        }
        assertTrue("the languages AppCompat lacks, Shahmukhi among them", files >= 10);
        assertTrue(held("pa-rPK") != null);
    }
}
