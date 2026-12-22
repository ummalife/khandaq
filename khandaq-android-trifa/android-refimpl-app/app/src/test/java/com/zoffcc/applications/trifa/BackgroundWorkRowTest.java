package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.provider.Settings;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.flat;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, SYS-04): the first start asks once whether Khandaq may work in the background, and an answer
 * of No could not be taken back in the app. Advanced, System has Work in the background: it says what Android
 * allows now and asks the same question again whenever it is tapped. The row Messages per page goes from Advanced
 * (task 19C): MainActivity sets the paging to 0 right after reading it, so it changed nothing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BackgroundWorkRowTest
{
    @Test
    public void the_button_opens_the_list_of_battery_exemptions_where_the_phone_has_one()
    {
        final Context context = RuntimeEnvironment.getApplication();
        final Intent list = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        final ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = "com.android.settings";
        info.activityInfo.name = "BatteryList";
        Shadows.shadowOf(context.getPackageManager()).addResolveInfoForIntent(list, info);
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                     AirBatteryQuestion.settingsFor(context).getAction());
    }

    @Test
    public void without_that_list_it_opens_the_app_page_of_the_system_settings()
    {
        final Context context = RuntimeEnvironment.getApplication();
        final Intent intent = AirBatteryQuestion.settingsFor(context);
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.getAction());
        assertEquals("package:" + context.getPackageName(), String.valueOf(intent.getData()));
    }

    @Test
    public void asking_again_does_not_read_or_write_the_once_flag()
    {
        final String question = java("AirBatteryQuestion.java");
        final String again = body(question, "static void askAgain(final Activity activity)");
        assertFalse(again.contains("PREF_ASKED"));
        assertTrue(again.contains("final Intent intent = settingsFor(activity);"));
        assertTrue(again.contains("final Dialog question = card(activity, () -> open(activity, intent));"));
        // QA 18.12.2026: the kit's question card, the action filled with its glyph, Cancel a link.
        final String card = body(question, "private static Dialog card(final Activity activity, final Runnable open)");
        assertTrue(card.contains("activity.getString(R.string.air_battery_question)"));
        assertTrue(card.contains("AirQuestion.confirm(activity, AirScreenKit.heroDisc(activity, "
                                 + "R.drawable.kq_ic_battery_full),"));
        // The first start still asks once.
        assertTrue(body(question, "static void askOnceIfDue(").contains("if (prefs.getBoolean(PREF_ASKED, false))"));
    }

    @Test
    public void advanced_system_holds_the_row_after_start_after_a_restart()
    {
        final String prefs = flat(read(SettingsParitySource.RES + "xml/pref_general.xml"));
        final int boot = prefs.indexOf("android:key=\"start_after_restart\"");
        final int row = prefs.indexOf("<Preference android:key=\"background_work\" android:persistent=\"false\" "
                                      + "android:summary=\"@string/air_pref_background_work_off\" "
                                      + "android:title=\"@string/air_pref_background_work\" />");
        assertTrue(boot > 0 && row > boot);

        final String settings = java("SettingsActivity.java");
        assertTrue(settings.contains("{StartGate.PREF_SWITCH, BACKGROUND_WORK_KEY}};"));
        assertTrue(settings.contains("private static final String BACKGROUND_WORK_KEY = \"background_work\";"));
        assertTrue(settings.contains("backgroundWork.setOnPreferenceClickListener(preference -> { "
                                     + "final Activity activity = getActivity(); if (activity != null) "
                                     + "{ AirBatteryQuestion.askAgain(activity); } return true; });"));
        // Back from the battery settings, the row says what Android allows now.
        final String resume = body(settings, "public void onResume()");
        assertTrue(resume.contains("backgroundWork.setSummary(AirBatteryQuestion.allowed(activity) ? "
                                   + "R.string.air_pref_background_work_on : R.string.air_pref_background_work_off);"));
    }

    /**
     * KHANDAQ (redesign v2, C11 Startup): the kit draws the rows of Startup on one line each, so what Android allows now
     * stands under the card as its footnote, and follows the row back from the battery settings.
     */
    @Test
    public void what_android_allows_stands_under_the_card_of_startup()
    {
        assertTrue(SettingsActivity.GeneralPreferenceFragment.lineUnderCard("background_work"));
        assertFalse(SettingsActivity.GeneralPreferenceFragment.lineUnderCard(StartGate.PREF_SWITCH));
        final String settings = java("SettingsActivity.java");
        assertTrue(body(settings, "private void buildAirRows()").contains(
                "else if (lineUnderCard(key)) { addPlateWithLine(column, title, rows, preference); rows.clear(); "
                + "title = null; }"));
        assertTrue(body(settings, "private View actionRow(").contains(
                "row.detail(preference.getKey() != null && lineUnderCard(preference.getKey()) ? null "
                + ": preference.getSummary());"));
        final String line = body(settings, "private void addPlateWithLine(");
        assertTrue(line.contains("final TextView line = AirScreenKit.note(context, preference.getSummary());"));
        assertTrue(line.contains("AirScreenKit.addSection(column, title, null, "
                                 + "AirScreenKit.plateOf(context, rows.toArray(new View[0])), line);"));
        assertTrue(line.contains("airRows.add(() -> { final CharSequence summary = preference.getSummary(); "
                                 + "line.setText(summary);"));
    }

    @Test
    public void the_row_speaks_in_all_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"air_pref_background_work", "air_pref_background_work_on",
                                                  "air_pref_background_work_off"})
            {
                assertNotNull(folder + " " + name, string(folder, name));
            }
        }
        assertEquals("Работа в фоне", string("values-ru", "air_pref_background_work"));
        assertEquals("العمل في الخلفية", string("values-ar", "air_pref_background_work"));
        assertEquals("后台运行", string("values-zh-rCN", "air_pref_background_work"));
    }

    @Test
    public void messages_per_page_has_no_row_as_the_app_turns_paging_off()
    {
        // KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): read where onResume reads it, in AppSettings.
        final String main = body(java("AppSettings.java"),
                                 "static void loadOnResume(final SharedPreferences settings)");
        final int read = main.indexOf("settings.getString(\"message_paging_num_msgs_per_page\", \"50\")");
        final int off = main.indexOf("PREF__message_paging_num_msgs_per_page = 0; PREF__messageview_paging = false;");
        assertTrue(read > 0 && off > read);
        assertTrue(body(java("MainActivity.java"), "protected void onResume()").contains(
                "AppSettings.loadOnResume(settings);"));
        final String settings = java("SettingsActivity.java");
        final String hidden = settings.substring(settings.indexOf("private static final String[] NOT_DRAWN_KEYS"));
        assertTrue(hidden.substring(0, hidden.indexOf("};")).contains("\"message_paging_num_msgs_per_page\""));
    }
}
