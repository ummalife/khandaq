package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.KhandaqSupport;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.string;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 19C, G-20): Settings > Help holds the questions of the site and the support rows, as the desktop's
 * Help does; About keeps the version, the updates and the licences. The unit tests run without the app's resources,
 * so the rows are checked in their code and their words in the string files.
 */
public class SettingsHelpTest
{
    @Test
    public void the_faq_opens_the_questions_of_the_site()
    {
        assertEquals("https://khandaq.org/#questions", KhandaqSupport.FAQ_URL);
        assertTrue(body(java("SettingsTabFragment.java"), "private void openFaq()").contains(
                "startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(KhandaqSupport.FAQ_URL)));"));
    }

    @Test
    public void help_holds_the_faq_and_the_support_rows()
    {
        final String tab = java("SettingsTabFragment.java");
        final String open = body(tab, "void openSection(final SettingsSection section)");
        assertTrue(open.contains("case HELP: addHelpRows(context); break;"));
        final String help = body(tab, "private void addHelpRows(final Context context)");
        assertTrue(help.contains("navigationRow(context, R.string.settings_faq, this::openFaq);"));
        assertTrue(help.contains("SupportActions.sendCrashReport(activity, crash);"));
        assertTrue(help.contains("SupportActions.copyDiagnostics(v.getContext())"));
        assertTrue(help.contains("SupportActions.sendFeedback(activity);"));
        assertTrue(help.contains("AirScreenKit.addSection(sectionTop, null, null, "
                                 + "AirScreenKit.plateOf(context, faq, crash, diagnostics, feedback));"));
        // The crash report and the mail hand over to another app; copying stays here.
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.Aboutpage_2), true)"));
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.about_copy_diagnostics), false)"));
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.about_send_feedback), true)"));
    }

    @Test
    public void about_has_no_support_rows_any_more()
    {
        final String about = java("Aboutpage.java");
        for (final String gone : new String[]{"addSupportSection", "R.string.Aboutpage_2", "about_section_support",
                                              "about_send_feedback", "about_copy_diagnostics", "Logging.AsyncResponse"})
        {
            assertFalse(gone, about.contains(gone));
        }
        // A debug build still shows the diagnostics with the commits there.
        assertTrue(about.contains("details.setText(SupportActions.diagnosticsText(this, true));"));
    }

    @Test
    public void the_crash_report_goes_to_the_feedback_address_with_the_newest_crash()
    {
        final String support = java("SupportActions.java");
        assertTrue(support.contains("Logging.delegate = new CrashReport(activity, row, progress);"));
        assertTrue(support.contains("final File crash = CrashReportFiles.newestCrash(CrashReportFiles.dirs(activity));"));
        assertTrue(support.contains("send.putExtra(Intent.EXTRA_EMAIL, new String[]{KhandaqSupport.FEEDBACK_EMAIL});"));
        assertTrue(support.contains("FileProvider.getUriForFile(activity, KhandaqProviders.STD_FILE_PROVIDER, file)"));
        // A refusal stands under the row that was tapped, a toast only without it.
        assertTrue(support.contains("if (!AirUi.sayUnder(row, words, false))"));
        // An activity that went away meanwhile gets no chooser.
        assertTrue(support.contains("if (activity.isFinishing() || activity.isDestroyed()) { return; }"));
    }

    @Test
    public void the_rows_of_help_speak_all_four_languages()
    {
        for (final String folder : LANGUAGES)
        {
            for (final String name : new String[]{"settings_faq", "Aboutpage_2", "about_crash_report_subtitle",
                                                  "about_copy_diagnostics", "about_copy_diagnostics_subtitle",
                                                  "about_send_feedback", "about_copy_diagnostics_done",
                                                  "about_crash_report_unavailable", "about_feedback_subject"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
        }
    }
}
