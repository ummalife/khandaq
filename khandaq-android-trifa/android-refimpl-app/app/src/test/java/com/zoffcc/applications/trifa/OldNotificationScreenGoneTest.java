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

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/PARITY-settings.md, G-32, A-161 to A-165; 26.12.2026): Android's old notification screen is gone.
 * Nothing had opened it since 0.2.10: SettingsActivity, whose headers led to it, is started by nothing (Settings shows
 * its GeneralPreferenceFragment alone), and what the screen held is taken (OldNotificationScreenTest). Its fragment,
 * its ringtone screen, pref_notification.xml, the icon of its header and the 9 strings only they showed go, in every
 * language; the translation memories lose the texts no client uses any more (tools/app-languages/tm.py check).
 */
public class OldNotificationScreenGoneTest
{
    /** What the screen was made of, as the app's own folders hold it. */
    private static final String[] FILES = {
            "src/main/java/com/zoffcc/applications/trifa/NotificationRingtoneSettingsActivity.java",
            "src/main/res/xml/pref_notification.xml",
            "src/main/res/layout/activity_notification_ringtone_settings.xml",
            "src/main/res/drawable/ic_notifications_black_24dp.xml"};

    /** Its classes, its resources and the strings only it showed. */
    private static final List<String> NAMES = Arrays.asList(
            "NotificationRingtoneSettingsActivity", "NotificationPreferenceFragment", "pref_notification",
            "activity_notification_ringtone_settings", "ic_notifications_black_24dp", "pref_header_notifications",
            "pref_title_new_message_notifications", "pref_title_notification_show_content",
            "pref_description_notification_show_content", "pref_title_ringtone", "pref_title_sound",
            "pref_title_send_read_receipts", "pref_description_send_read_receipts", "pref_title_notification_volume");

    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

    @Test
    public void its_files_are_gone()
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
        assertEquals("files of the old notification screen", Collections.emptyList(), there);
    }

    @Test
    public void nothing_names_its_classes_its_resources_or_its_words() throws IOException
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

        final List<Pattern> words = new ArrayList<>();
        for (final String word : NAMES)
        {
            words.add(Pattern.compile("\\b" + word + "\\b"));
        }
        final List<String> named = new ArrayList<>();
        for (final File source : sources)
        {
            final String text = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
            final String name = source.getName();
            final String code = name.endsWith(".java") || name.endsWith(".kt") ? AntispamOnRequestTest.code(text)
                                : name.endsWith(".xml") ? XML_COMMENT.matcher(text).replaceAll("") : text;
            for (int i = 0; i < NAMES.size(); i++)
            {
                if (words.get(i).matcher(code).find())
                {
                    named.add(source.getParentFile().getName() + "/" + name + ": " + NAMES.get(i));
                }
            }
        }
        Collections.sort(named);
        assertEquals("what names a part of the old notification screen", Collections.emptyList(), named);
    }

    @Test
    public void the_old_settings_screen_takes_its_general_fragment_alone()
    {
        final Matcher classes = Pattern.compile("(\\w+)\\.class").matcher(
                body(java("SettingsActivity.java"), "boolean isValidFragment("));
        final List<String> taken = new ArrayList<>();
        while (classes.find())
        {
            taken.add(classes.group(1));
        }
        assertEquals("the fragments SettingsActivity takes", Arrays.asList("PreferenceFragment",
                                                                           "GeneralPreferenceFragment"), taken);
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
