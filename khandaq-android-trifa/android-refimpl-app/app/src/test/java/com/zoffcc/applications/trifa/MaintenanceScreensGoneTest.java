package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/PARITY-settings.md, G-32; 26.12.2026): Android's old maintenance screen is gone, and the screens only
 * it opened: the export of chats and files, the browser of the app's folders and the old picker of the language. Its
 * tools (for the database, the save, the files and the list of nodes) had been opened by nothing since 0.2.10:
 * SettingsActivity, whose header led to it, is started by nothing (Settings shows its GeneralPreferenceFragment
 * alone). A profile is exported and imported in Settings and at the first start (G-22). The screens, their layouts,
 * the drawables and the colour only they used and the 41 strings only they showed go, in every language; so do the two
 * instrumentation tests that opened the screen (left out of the build, as they no longer compiled), the workflow that
 * ran one of them and the lines of the scripts and of the other workflow that ran or opened them.
 */
public class MaintenanceScreensGoneTest
{
    /** What the screens were made of, from the folder of the app module. */
    private static final String[] FILES = {
            "src/main/java/com/zoffcc/applications/trifa/MaintenanceActivity.java",
            "src/main/java/com/zoffcc/applications/trifa/ExportActivity.java",
            "src/main/java/com/zoffcc/applications/trifa/IOBrowser.java",
            "src/main/java/com/zoffcc/applications/trifa/SelectLanguageActivity.java",
            "src/main/res/layout/activity_maintenance.xml",
            "src/main/res/layout/activity_export.xml",
            "src/main/res/layout/activity_iobrowser.xml",
            "src/main/res/layout/iobrowser_row.xml",
            "src/main/res/drawable/iobrowser_folder.png",
            "src/main/res/drawable/iobrowser_text.png",
            "src/main/res/drawable/rounded_red_dark_bg.xml",
            "src/androidTest/java/com/zoffcc/applications/trifa/ShowMaintenanceInfo.java",
            "src/androidTest/java/com/zoffcc/applications/trifa/StartExportImportTest.java",
            "../../.github/workflows/tests_export_import_linux.yml"};

    /** Their classes, as a workflow or a script outside the app names them. */
    private static final List<String> CLASSES = Arrays.asList(
            "MaintenanceActivity", "ExportActivity", "IOBrowser", "SelectLanguageActivity", "ShowMaintenanceInfo",
            "StartExportImportTest");

    /** In the app also the members only they used, their resources and the strings only they showed. */
    private static final List<String> NAMES = new ArrayList<>(CLASSES);

    static
    {
        NAMES.addAll(Arrays.asList(
                "MaintenanceActivity_ID", "SelectLanguageActivity_ID", "promptPassphraseForRestore",
                "activity_maintenance", "activity_export", "activity_iobrowser", "iobrowser_row", "iobrowser_folder",
                "iobrowser_text", "rounded_red_dark_bg", "text_on_blue_color",
                "MainActivity_maint", "title_activity_maintenance", "title_activity_export", "backup_failed",
                "backup_password_button", "restore_confirm", "restore_password_button",
                "layout___audio_roundtrip_test_start", "layout___clear_glide_cache", "layout___delete_all_avatar_icons",
                "layout___export_tox_encrypted_chats_unsecure", "layout___export_tox_encrypted_files_unsecure",
                "layout___export_tox_savedata_unsecure", "layout___im_port_tox_savadata_unsecure",
                "layout___iobrowser_start", "layout___report_issue", "layout___reset_bootstrapnodes_to_default",
                "layout___reset_favorite_emoji_list", "layout___reveal_passwords",
                "layout___run_analyze_on_sql_database", "layout___run_vacuum_on_sql_database",
                "layout___set_app_language", "layout___test_notification_sound",
                "layout___test_ringtone_sound", "layout___update_bootstrapnodes_from_internet",
                "maintenance_export_all_files_message", "maintenance_export_all_files_title",
                "maintenance_export_confirm", "maintenance_export_encrypted_chats_message",
                "maintenance_export_encrypted_chats_title", "maintenance_export_encrypted_files_message",
                "maintenance_export_encrypted_files_title", "maintenance_export_failed", "maintenance_export_ready",
                "maintenance_exporting", "maintenance_report_bug_confirm", "maintenance_report_bug_message",
                "maintenance_report_bug_title", "maintenance_reveal_passwords_gate_message",
                "maintenance_show_passwords_confirm", "maintenance_show_passwords_title"));
    }

    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    @Test
    public void their_files_are_gone()
    {
        final File app = app();
        final List<String> there = new ArrayList<>();
        for (final String path : FILES)
        {
            if (new File(app, path).exists())
            {
                there.add(path);
            }
        }
        assertEquals("files of the old maintenance screen", Collections.emptyList(), there);
    }

    @Test
    public void nothing_names_their_classes_their_resources_or_their_words() throws IOException
    {
        final File app = app();
        final List<File> sources = new ArrayList<>();
        // Every source set but the unit tests (main, debug, ourwords, androidTest): code, resources, manifests.
        final File[] sets = new File(app, "src").listFiles();
        if (sets != null)
        {
            for (final File set : sets)
            {
                if (set.isDirectory() && !set.getName().equals("test"))
                {
                    collect(set, sources);
                }
            }
        }
        assertTrue("the sources of the app are found", sources.size() > 100);
        // The rules of the shrinker and the build files, of the module and of the project.
        final File module = app.getCanonicalFile();
        final File project = module.getParentFile();
        final int rules = others(module, sources, ".pro");
        final int moduleBuilds = others(module, sources, ".gradle") + others(module, sources, ".kts");
        final int projectBuilds = others(project, sources, ".gradle") + others(project, sources, ".kts");
        assertTrue("the rules of the shrinker are found", rules > 0);
        assertTrue("the build files of the module are found", moduleBuilds > 0);
        assertTrue("the build files of the project are found", projectBuilds > 0);
        // Outside the app: the workflows of the client's folder and of the repository, and the repository's scripts.
        final List<File> outside = new ArrayList<>();
        final File client = project.getParentFile();
        final File repository = client.getParentFile();
        final int clientFlows = others(new File(client, ".github/workflows"), outside, ".yml")
                                + others(new File(client, ".github/workflows"), outside, ".yaml");
        final int flows = others(new File(repository, ".github/workflows"), outside, ".yml")
                          + others(new File(repository, ".github/workflows"), outside, ".yaml");
        final int scripts = others(new File(repository, "scripts"), outside, ".sh")
                            + others(new File(repository, "scripts"), outside, ".py");
        assertTrue("the workflows of the client are found", clientFlows > 0);
        assertTrue("the workflows of the repository are found", flows > 0);
        assertTrue("the scripts of the repository are found", scripts > 0);

        final List<String> named = new ArrayList<>();
        names(sources, NAMES, named);
        names(outside, CLASSES, named);
        Collections.sort(named);
        assertEquals("what names a part of the old maintenance screen", Collections.emptyList(), named);
    }

    /** KHANDAQ (G-21): the header About went too, which nothing showed; About opens from its row of Settings. */
    @Test
    public void the_headers_of_the_old_settings_screen_lead_to_general_alone() throws IOException
    {
        final String headers = XML_COMMENT.matcher(new String(Files.readAllBytes(
                new File(app(), "src/main/res/xml/pref_headers.xml").toPath()), StandardCharsets.UTF_8)).replaceAll("");
        final Matcher lead = Pattern.compile("android:(?:fragment|targetClass)=\"[\\w.]+[.$](\\w+)\"").matcher(headers);
        final List<String> to = new ArrayList<>();
        while (lead.find())
        {
            to.add(lead.group(1));
        }
        assertEquals("what the headers of SettingsActivity lead to",
                     Collections.singletonList("GeneralPreferenceFragment"), to);
    }

    /** Adds "folder/file: name" to named for each of the names a file names, its comments left out in code and XML. */
    private static void names(final List<File> files, final List<String> names, final List<String> named)
            throws IOException
    {
        final List<Pattern> words = new ArrayList<>();
        for (final String word : names)
        {
            words.add(Pattern.compile("\\b" + word + "\\b"));
        }
        for (final File file : files)
        {
            final String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            final String name = file.getName();
            final String code = name.endsWith(".java") || name.endsWith(".kt") ? AntispamOnRequestTest.code(text)
                                : name.endsWith(".xml") ? XML_COMMENT.matcher(text).replaceAll("") : text;
            for (int i = 0; i < names.size(); i++)
            {
                if (words.get(i).matcher(code).find())
                {
                    named.add(file.getParentFile().getName() + "/" + name + ": " + names.get(i));
                }
            }
        }
    }

    /** The folder of the app module, from the module or from the project. */
    private static File app()
    {
        for (final String path : new String[]{".", "app"})
        {
            if (new File(path, "src/main/AndroidManifest.xml").isFile())
            {
                return new File(path);
            }
        }
        throw new AssertionError("the app module is not found from " + new File("").getAbsolutePath());
    }

    /** Adds the files of dir (not of its folders) that end in suffix to sources; how many there are. */
    private static int others(final File dir, final List<File> sources, final String suffix)
    {
        int found = 0;
        final File[] files = dir.listFiles();
        if (files != null)
        {
            for (final File file : files)
            {
                if (file.isFile() && file.getName().endsWith(suffix))
                {
                    sources.add(file);
                    found++;
                }
            }
        }
        return found;
    }

    private static void collect(final File dir, final List<File> sources)
    {
        final File[] entries = dir.listFiles();
        if (entries == null)
        {
            return;
        }
        for (final File entry : entries)
        {
            if (entry.isDirectory())
            {
                collect(entry, sources);
            }
            else if (entry.getName().endsWith(".java") || entry.getName().endsWith(".kt")
                     || entry.getName().endsWith(".xml"))
            {
                sources.add(entry);
            }
        }
    }
}
