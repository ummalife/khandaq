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
 * KHANDAQ (docs/PARITY-settings.md, G-21; 26.12.2026): About on Android as on iOS. What is Tox? is gone with its
 * address, as iOS never had it, and so is the header About of the old settings screen, which nothing showed: About
 * opens from its row of Settings alone, and a section that asks for it goes the same way. The words of what went
 * leave every language and the translation memories.
 */
public class AboutLikeIosTest
{
    /** The strings of what went: What is Tox?, and the title of the header About of the old settings screen. */
    private static final List<String> NAMES = Arrays.asList("Aboutpage_6", "MainActivity_about");

    /** What a translation memory kept of them: the English words, and the keys of Android it named. */
    private static final List<String> REMEMBERED = Arrays.asList("\"What is Tox?\"", "\"android:Aboutpage_6\"",
                                                                 "\"android:MainActivity_about\"");

    @Test
    public void no_language_keeps_the_words_of_what_went() throws IOException
    {
        final List<String> kept = new ArrayList<>();
        int folders = 0;
        // Every source set of the app: main, the overlay of the right-to-left languages (ourwords) and any other.
        for (final File set : list(new File(app(), "src")))
        {
            for (final File folder : list(new File(set, "res")))
            {
                if (!folder.getName().startsWith("values"))
                {
                    continue;
                }
                folders++;
                for (final File file : list(folder))
                {
                    if (!file.getName().endsWith(".xml"))
                    {
                        continue;
                    }
                    final String text = text(file);
                    for (final String name : NAMES)
                    {
                        if (text.contains("name=\"" + name + "\""))
                        {
                            kept.add(set.getName() + "/" + folder.getName() + "/" + file.getName() + ": " + name);
                        }
                    }
                }
            }
        }
        assertTrue("the folders of values are found: " + folders, folders > 40);
        assertEquals("strings of what went", Collections.emptyList(), kept);
    }

    @Test
    public void the_translation_memories_keep_none_of_them() throws IOException
    {
        final File[] memories = new File(app(), "../../../tools/app-languages/tm")
                .listFiles((dir, name) -> name.endsWith(".json"));
        assertTrue("the translation memories are found", memories != null && memories.length > 30);
        final List<String> kept = new ArrayList<>();
        for (final File memory : memories)
        {
            final String text = text(memory);
            for (final String entry : REMEMBERED)
            {
                if (text.contains(entry))
                {
                    kept.add(memory.getName() + ": " + entry);
                }
            }
        }
        assertEquals("what the translation memories keep of what went", Collections.emptyList(), kept);
    }

    @Test
    public void the_address_of_what_tox_is_is_gone() throws IOException
    {
        final List<String> named = new ArrayList<>();
        final Pattern address = Pattern.compile("\\bTOX_INFO_URL\\b|\"https://tox\\.chat\"");
        for (final File file : javaFiles(new File(app(), "src/main/java")))
        {
            final Matcher found = address.matcher(AntispamOnRequestTest.code(text(file)));
            while (found.find())
            {
                named.add(file.getName() + ": " + found.group());
            }
        }
        assertEquals("what names the address of What is Tox?", Collections.emptyList(), named);
    }

    @Test
    public void about_opens_from_its_row_of_settings_alone() throws IOException
    {
        final List<String> starts = new ArrayList<>();
        final Pattern screen = Pattern.compile("\\bAboutpage\\.class\\b");
        for (final File file : javaFiles(new File(app(), "src/main/java")))
        {
            final Matcher found = screen.matcher(AntispamOnRequestTest.code(text(file)));
            while (found.find())
            {
                starts.add(file.getName());
            }
        }
        assertEquals("what starts About", Collections.singletonList("SettingsTabFragment.java"), starts);
        final String tab = java("SettingsTabFragment.java");
        assertTrue(body(tab, "private void openAbout()")
                           .contains("activity.startActivity(new Intent(activity, Aboutpage.class));"));
        assertTrue(body(tab, "private AirSettingRow sectionRow(final Context context, final SettingsSection section)")
                           .contains("if (section == SettingsSection.ABOUT) { return navigationRow(context, "
                                     + "section.title, this::openAbout).icon(section.icon); }"));
        assertTrue(body(tab, "void openSection(final SettingsSection section)")
                           .contains("if (section == SettingsSection.ABOUT) { openAbout(); return; }"));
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

    /** The entries of a folder in the order of their names; none for a folder that is not there. */
    private static List<File> list(final File dir)
    {
        final File[] entries = dir.listFiles();
        if (entries == null)
        {
            return Collections.emptyList();
        }
        final List<File> sorted = new ArrayList<>(Arrays.asList(entries));
        Collections.sort(sorted);
        return sorted;
    }

    /** The Java files under a folder, at any depth. */
    private static List<File> javaFiles(final File dir)
    {
        final List<File> found = new ArrayList<>();
        for (final File entry : list(dir))
        {
            if (entry.isDirectory())
            {
                found.addAll(javaFiles(entry));
            }
            else if (entry.getName().endsWith(".java"))
            {
                found.add(entry);
            }
        }
        return found;
    }

    private static String text(final File file) throws IOException
    {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
