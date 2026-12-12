package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.SettingsParitySource.JAVA;
import static com.zoffcc.applications.trifa.SettingsParitySource.LANGUAGES;
import static com.zoffcc.applications.trifa.SettingsParitySource.RES;
import static com.zoffcc.applications.trifa.SettingsParitySource.flat;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 25, batch 0; docs/APP-LANGUAGES.md, rule 8): a preference stores the item of its value array, never
 * the words of its entries, so a value array is the same in every language: kept in English only and marked
 * untranslatable. The values stored while Russian, Arabic and Chinese had their own arrays (High stored what English
 * stores for Low; the sample rate stored the translated word for Auto) are put back once by StoredValueMigration.
 */
public class StoredValuesTest
{
    private static final Pattern ENTRY_VALUES = Pattern.compile("android:entryValues=\"@array/(\\w+)\"");
    private static final Pattern NAMED_VALUES = Pattern.compile("\\w+_(?:values|entry_values|default_value)");

    /** The arrays whose items a preference stores: the entryValues of res/xml and every array named so. */
    private static TreeSet<String> valueArrays()
    {
        final TreeSet<String> names = new TreeSet<>();
        for (final File xml : files(RES + "xml"))
        {
            final Matcher found = ENTRY_VALUES.matcher(read(RES + "xml/" + xml.getName()));
            while (found.find())
            {
                names.add(found.group(1));
            }
        }
        for (final String name : arrays("values").keySet())
        {
            if (NAMED_VALUES.matcher(name).matches())
            {
                names.add(name);
            }
        }
        return names;
    }

    @Test
    public void every_value_array_is_english_only_and_untranslatable()
    {
        final TreeSet<String> names = valueArrays();
        // The 8 of the checker (tools/app-languages/check_app_languages.py android_value_arrays); 4 more went with
        // the strings no code reads. The eighth, air_pref_own_proxy_type_values, is Proxy type's (parity X-2): it
        // stores "socks5".
        assertEquals(8, names.size());
        final Map<String, Element> english = arrays("values");
        for (final String name : names)
        {
            final Element array = english.get(name);
            assertNotNull(name + " is not in values/", array);
            assertEquals(name + " must be translatable=\"false\"", "false", array.getAttribute("translatable"));
        }
        for (final String folder : languageFolders())
        {
            final Map<String, Element> translated = arrays(folder);
            for (final String name : names)
            {
                assertNull(folder + " holds the value array " + name, translated.get(name));
            }
        }
    }

    /** In every language each entry of a list stores what it stores in English: High is "2", Auto is "Auto". */
    @Test
    public void in_every_language_each_entry_stores_the_english_value()
    {
        final String prefs = read(RES + "xml/pref_general.xml");
        final Matcher list = Pattern.compile("<ListPreference[^>]*>", Pattern.DOTALL).matcher(prefs);
        int lists = 0;
        while (list.find())
        {
            final String element = list.group();
            final String entries = attribute(element, "android:entries");
            final String values = attribute(element, "android:entryValues");
            final List<String> englishValues = items("values", values);
            for (final String folder : LANGUAGES)
            {
                final List<String> shown = items(folder, entries);
                final List<String> stored = items(folder, values);
                assertEquals(folder + " " + entries, englishValues.size(), shown.size());
                assertEquals(folder + " " + values, englishValues, stored);
            }
            lists++;
        }
        // Proxy type (parity X-2) is the eighth list: SOCKS5 in every language, stored as "socks5".
        assertEquals(8, lists);
        // The first entry of Audio quality is High, in each language, and stores 2 (64 kbit/s in MainActivity).
        final String[] high = {"High", "Высокое", "عالية", "高"};
        for (int i = 0; i < LANGUAGES.length; i++)
        {
            assertEquals(LANGUAGES[i], high[i], items(LANGUAGES[i], "air_pref_call_quality_entries").get(0));
            assertEquals(LANGUAGES[i], "2", items(LANGUAGES[i], "pref_higher_audio_quality_values").get(0));
            assertEquals(LANGUAGES[i], "Auto", items(LANGUAGES[i], "pref_min_audio_samplingrate_out_values").get(0));
        }
    }

    @Test
    public void the_migration_knows_the_english_values()
    {
        assertEquals(items("values", "pref_min_audio_samplingrate_out_values"), StoredValueMigration.SAMPLE_RATES);
        assertEquals("Auto", StoredValueMigration.AUTO);
        assertEquals(Arrays.asList("2", "1", "0"), items("values", "pref_higher_audio_quality_values"));
        assertEquals("2", StoredValueMigration.HIGH);
        assertEquals("0", StoredValueMigration.HIGH_STORED_WRONG);
        assertEquals("higher_audio_quality", StoredValueMigration.AUDIO_QUALITY_KEY);
        assertEquals("min_audio_samplingrate_out", StoredValueMigration.SAMPLE_RATE_KEY);
    }

    /** "0" was the pick of High in every language from 0.2.46 to 0.2.99, and in ru, ar and zh in 0.2.100. */
    @Test
    public void a_stored_0_becomes_high_and_1_and_2_stay()
    {
        assertEquals("2", migrated(StoredValueMigration.AUDIO_QUALITY_KEY, "0"));
        assertEquals("1", migrated(StoredValueMigration.AUDIO_QUALITY_KEY, "1"));
        assertEquals("2", migrated(StoredValueMigration.AUDIO_QUALITY_KEY, "2"));
    }

    @Test
    public void a_translated_sample_rate_becomes_auto_and_the_english_ones_stay()
    {
        for (final String translated : new String[]{"Авто", "تلقاءي", "自动", "auto", ""})
        {
            assertEquals(translated, "Auto", migrated(StoredValueMigration.SAMPLE_RATE_KEY, translated));
        }
        for (final String english : new String[]{"Auto", "8000", "16000", "48000"})
        {
            assertEquals(english, english, migrated(StoredValueMigration.SAMPLE_RATE_KEY, english));
        }
    }

    @Test
    public void the_migration_runs_once_and_writes_no_default()
    {
        final MemoryPreferences fresh = new MemoryPreferences();
        StoredValueMigration.migrateOnce(fresh);
        // A new install keeps the defaults of pref_general.xml: nothing but the mark is written.
        assertEquals(1, fresh.values.size());
        assertEquals(true, fresh.values.get(StoredValueMigration.DONE_KEY));
        // Low picked after the fix stores "0", and stays Low.
        fresh.values.put(StoredValueMigration.AUDIO_QUALITY_KEY, "0");
        final int commits = fresh.commits;
        StoredValueMigration.migrateOnce(fresh);
        assertEquals("0", fresh.values.get(StoredValueMigration.AUDIO_QUALITY_KEY));
        assertEquals(commits, fresh.commits);
    }

    @Test
    public void a_value_of_another_type_is_left_as_it_is()
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put(StoredValueMigration.AUDIO_QUALITY_KEY, 0);
        prefs.values.put(StoredValueMigration.SAMPLE_RATE_KEY, true);
        StoredValueMigration.migrateOnce(prefs);
        assertEquals(0, prefs.values.get(StoredValueMigration.AUDIO_QUALITY_KEY));
        assertEquals(true, prefs.values.get(StoredValueMigration.SAMPLE_RATE_KEY));
        assertEquals(true, prefs.values.get(StoredValueMigration.DONE_KEY));
    }

    /** Before any screen, in every process: Settings may come back first after the process was killed. */
    @Test
    public void every_process_migrates_before_the_preferences_are_read()
    {
        final String app = flat(AntispamOnRequestTest.code(read(JAVA + "MainApplication.java")));
        final int migrate = app.indexOf("StoredValueMigration.migrateOnce(sp);");
        assertTrue(migrate > 0);
        assertTrue(migrate < app.indexOf("PrivacyPreference.load(sp);"));
        assertFalse(flat(AntispamOnRequestTest.code(read(JAVA + "MainActivity.java")))
                            .contains("StoredValueMigration"));
    }

    private static String migrated(final String key, final String stored)
    {
        final MemoryPreferences prefs = new MemoryPreferences();
        prefs.values.put(key, stored);
        StoredValueMigration.migrateOnce(prefs);
        assertEquals(true, prefs.values.get(StoredValueMigration.DONE_KEY));
        return (String) prefs.values.get(key);
    }

    private static String attribute(final String element, final String name)
    {
        final Matcher value = Pattern.compile(name + "=\"@array/(\\w+)\"").matcher(element);
        assertTrue(name + " in " + element, value.find());
        return value.group(1);
    }

    /** The items of an array as the language reads it: its own, else the English one. */
    private static List<String> items(final String folder, final String name)
    {
        Element array = arrays(folder).get(name);
        if (array == null)
        {
            array = arrays("values").get(name);
        }
        assertNotNull(name, array);
        final List<String> out = new ArrayList<>();
        final NodeList children = array.getElementsByTagName("item");
        for (int i = 0; i < children.getLength(); i++)
        {
            out.add(children.item(i).getTextContent().trim());
        }
        return out;
    }

    /** Every values-<qualifier> folder, the translations inherited from TRIfA too. */
    private static List<String> languageFolders()
    {
        final List<String> folders = new ArrayList<>();
        int translations = 0;
        for (final File dir : files(RES))
        {
            if (dir.isDirectory() && dir.getName().startsWith("values-"))
            {
                folders.add(dir.getName());
                if (new File(dir, "strings.xml").isFile())
                {
                    translations++;
                }
            }
        }
        assertTrue("translations found: " + translations, translations >= 30);
        return folders;
    }

    private static Map<String, Element> arrays(final String folder)
    {
        final Map<String, Element> out = new LinkedHashMap<>();
        for (final File xml : files(RES + folder))
        {
            if (!xml.getName().endsWith(".xml"))
            {
                continue;
            }
            try
            {
                final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
                final NodeList nodes = doc.getDocumentElement().getChildNodes();
                for (int i = 0; i < nodes.getLength(); i++)
                {
                    final Node node = nodes.item(i);
                    if (node instanceof Element && "string-array".equals(node.getNodeName()))
                    {
                        out.put(((Element) node).getAttribute("name"), (Element) node);
                    }
                }
            }
            catch (Exception e)
            {
                throw new AssertionError("cannot read " + xml, e);
            }
        }
        return out;
    }

    private static File[] files(final String dir)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File[] found = new File(root + dir).listFiles();
            if (found != null)
            {
                Arrays.sort(found);
                return found;
            }
        }
        throw new AssertionError(dir + " not found from " + new File("").getAbsolutePath());
    }
}
