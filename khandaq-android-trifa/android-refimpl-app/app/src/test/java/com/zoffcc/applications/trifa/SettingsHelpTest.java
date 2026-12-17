package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.KhandaqSupport;

import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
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
        assertTrue(help.contains("navigationRow(context, R.string.settings_faq, this::openFaq)"));
        assertTrue(help.contains("SupportActions.sendCrashReport(activity, crash);"));
        assertTrue(help.contains("SupportActions.copyDiagnostics(v.getContext())"));
        // Redesign v2 (C11 Help): the kit's two cards, the questions and the report, then what support reads.
        assertTrue(help.contains("AirScreenKit.addSection(sectionTop, null, sent, AirScreenKit.plateOf(context, faq, "
                                 + "report), AirScreenKit.plateOf(context, crash, diagnostics));"));
        assertTrue(help.contains("SupportActions.reportProblem(activity);"));
        // Report a problem is the mail Send feedback was, with the versions: one row. Redesign v2: by its title alone,
        // as the kit's rows; the address is in the mail, and in what is copied without a mail app.
        assertFalse(help.contains("about_send_feedback"));
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.air_settings_report_problem), true) "
                                 + ".icon(R.drawable.kq_ic_message_square);"));
        assertFalse(help.contains(".detail("));
        // The report and the logs hand over to another app; copying stays here.
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.Aboutpage_2), true)"));
        assertTrue(help.contains("new AirSettingRow(context, getString(R.string.about_copy_diagnostics), false)"));
    }

    /**
     * KHANDAQ (redesign v2, C11 Help; DIFFS.md W1): the kit's glyph rows, the questions (circle-help) and the report
     * (message-square) on one card, the logs (notebook-text, the kit's support log) and the diagnostics (copy) on the
     * next; no line under a title, as the kit's rows have none. What the logs and the diagnostics hold is not lost
     * (main, 17.12.2026): the kit's footnote under their card says it, a line for each in the order of the rows.
     */
    @Test
    public void help_is_the_kits_two_cards_of_glyph_rows()
    {
        final String help = body(java("SettingsTabFragment.java"), "private void addHelpRows(final Context context)");
        final String[] glyphs = {"kq_ic_circle_help", "kq_ic_message_square", "kq_ic_notebook_text", "kq_ic_copy"};
        int at = 0;
        for (final String glyph : glyphs)
        {
            final int next = help.indexOf(".icon(R.drawable." + glyph + ");", at);
            assertTrue(glyph, next > at);
            at = next;
        }
        assertFalse(help.contains(".detail("));
        assertTrue(help.contains("final String sent = getString(R.string.about_crash_report_subtitle) + \"\\n\" "
                                 + "+ getString(R.string.about_copy_diagnostics_subtitle);"));
        // The note of a section stands under its last card (AirScreenKit.addSection), in the kit's footnote style.
        final String section = body(java("AirScreenKit.java"), "static LinearLayout addSection(");
        assertTrue(section.indexOf("for (View part : parts)") < section.indexOf("section.addView(note(context, note),"));
        assertTrue(body(java("AirScreenKit.java"), "static TextView note(").contains(
                "text(context, R.style.TextAppearance_KQ_Caption, R.color.kq_ink_3);"));
        assertFalse(help.contains("SUPPORT_EMAIL"));
    }

    /**
     * Each row is named by what it does, the same on every client: Report a problem writes to support; Send logs by
     * mail is the report with the logs, which only Android can attach.
     */
    @Test
    public void the_rows_are_named_by_what_they_do()
    {
        final String[][] words = {{"Report a problem", "Send logs by mail"},
                                  {"Сообщить о проблеме", "Отправить журнал на почту"},
                                  {"الإبلاغ عن مشكلة", "إرسال السجل بالبريد"},
                                  {"报告问题", "通过邮件发送日志"}};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(LANGUAGES[i], words[i][0], string(LANGUAGES[i], "air_settings_report_problem"));
            assertEquals(LANGUAGES[i], words[i][1], string(LANGUAGES[i], "Aboutpage_2"));
        }
    }

    /**
     * Report a problem is a mail to support, the same from every client: the subject "Khandaq <version> (<system>)",
     * the system, the version and toxcore's version in the body, nothing of the person. Without a mail app the
     * address and those lines are copied, and a toast says so. One address, support's, everywhere.
     */
    @Test
    public void report_a_problem_is_a_mail_to_support_with_the_versions()
    {
        assertEquals("support@khandaq.org", KhandaqSupport.SUPPORT_EMAIL);
        final String subject = SupportActions.reportSubject("0.2.99", "Android 14, API 34");
        assertEquals("Khandaq 0.2.99 (Android 14, API 34)", subject);
        final String body = SupportActions.reportBody("Android 14, API 34", "0.2.99 (1a2b)", "0.2.21");
        assertEquals("OS: Android 14, API 34\r\nKhandaq version: 0.2.99 (1a2b)\r\ntoxcore: 0.2.21\r\n\r\n", body);
        assertEquals("mailto:support@khandaq.org?subject=Khandaq%200.2.99%20%28Android%2014%2C%20API%2034%29"
                     + "&body=OS%3A%20Android%2014%2C%20API%2034%0D%0AKhandaq%20version%3A%200.2.99%20%281a2b%29"
                     + "%0D%0Atoxcore%3A%200.2.21%0D%0A%0D%0A", SupportActions.reportMailto(subject, body));
        assertEquals("support@khandaq.org\n\nOS: Android 14, API 34\nKhandaq version: 0.2.99 (1a2b)\n"
                     + "toxcore: 0.2.21\n\n", SupportActions.reportCopy(body));

        final String report = body(java("SupportActions.java"), "static void reportProblem(final Activity activity)");
        assertTrue(report, report.contains("new Intent(Intent.ACTION_SENDTO, Uri.parse(reportMailto(subject, body)))"));
        assertTrue(report, report.contains("catch (ActivityNotFoundException e) { Log.i(TAG, "
                                           + "\"reportProblem: no mail app\"); copyReport(activity, body); }"));
        assertTrue(java("SupportActions.java").contains("activity.getString(R.string.air_report_no_mail_app)"));
        assertFalse(java("SupportActions.java").contains("sendFeedback"));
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
    public void the_crash_report_goes_to_support_with_the_newest_crash()
    {
        final String support = java("SupportActions.java");
        assertTrue(support.contains("Logging.delegate = new CrashReport(activity, row, progress);"));
        assertTrue(support.contains("final File crash = CrashReportFiles.newestCrash(CrashReportFiles.dirs(activity));"));
        assertTrue(support.contains("send.putExtra(Intent.EXTRA_EMAIL, new String[]{KhandaqSupport.SUPPORT_EMAIL});"));
        assertFalse(read("src/main/java/org/khandaq/messenger/KhandaqSupport.java").contains("feedback@"));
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
                                                  "air_settings_report_problem", "about_copy_diagnostics_done",
                                                  "about_crash_report_unavailable", "air_report_no_mail_app"})
            {
                final String words = string(folder, name);
                assertNotNull(folder + " " + name, words);
                assertFalse(folder + " " + name, words.trim().isEmpty());
            }
        }
    }
}
