package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C11): Settings > Language as the kit's page: the search field with the app's word for Search,
 * then Match system and every language in its own name as check rows, each name in its own direction at the start of
 * the row; the search finds a language by its name or its code, and says Nothing found when none is left.
 */
public class AirLanguagePageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void a_language_is_found_by_its_own_name_or_its_code()
    {
        assertTrue(AirLanguageActivity.matches("Deutsch", "de", ""));
        assertTrue(AirLanguageActivity.matches("Deutsch", "de", "  "));
        assertTrue(AirLanguageActivity.matches("Deutsch", "de", "deu"));
        assertTrue(AirLanguageActivity.matches("Deutsch", "de", "DEUTSCH"));
        assertTrue(AirLanguageActivity.matches("Deutsch", "de", "de"));
        assertTrue(AirLanguageActivity.matches("العربية", "ar", "العر"));
        assertTrue(AirLanguageActivity.matches("العربية", "ar", "ar"));
        assertFalse(AirLanguageActivity.matches("Deutsch", "de", "fr"));
        // A code is found whole, not by a letter of it.
        assertFalse(AirLanguageActivity.matches("Русский", "ru", "u"));
        assertTrue(AirLanguageActivity.matches("Русский", "ru", "RU"));
    }

    @Test
    public void the_page_is_the_kits_search_and_check_rows()
    {
        final String page = bare(read(JAVA + "AirLanguageActivity.java"));
        assertTrue(page.contains("returnR.string.settings_language_title;"));
        assertTrue(page.contains("finalAirQueryFieldquery=AirQueryField.inflate(this,R.string.chat_list_search_hint);"));
        assertTrue(page.contains("rows[i]=newAirSettingRow(this,names[i],false).asChoice().titleInItsOwnDirection();"));
        assertTrue(page.contains("rows[i].setChosen(i==current);"));
        assertTrue(page.contains("AirScreenKit.note(this,getString(R.string.global_search_no_results));"));
        assertTrue(page.contains("nothing.setVisibility(any?View.GONE:View.VISIBLE);"));
        final String row = bare(read(JAVA + "AirSettingRow.java"));
        assertTrue(row.contains("title.setTextDirection(TEXT_DIRECTION_FIRST_STRONG);"
                                + "title.setTextAlignment(TEXT_ALIGNMENT_VIEW_START);"));
        assertTrue(read("src/main/AndroidManifest.xml").contains(
                "android:name=\"com.zoffcc.applications.trifa.AirLanguageActivity\""));
    }
}
