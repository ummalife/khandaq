package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SET-10, docs/LARGE-FILES.md section 2, 13.12.2026): one choice for a person's file and a group file, with
 * nothing beside it. The three older switches of Advanced (pictures up to 12 MiB, videos and all files up to 200 MiB),
 * which narrowed a person's file alone, go into the choice once: all files on keeps the choice, all files off makes
 * it Never (vectors: olderSwitches, tools/large-files/large_file_vectors.json).
 */
public class AutoDownloadPreferenceTest
{
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final String[] MODES = {"never", "wifiOnly", "always"};

    @Test
    public void every_case_of_the_older_switches_merges_as_the_vectors_say() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonArray("olderSwitches");
        assertEquals(18, cases.size());
        for (final JsonElement element : cases)
        {
            final JsonObject c = element.getAsJsonObject();
            final int mode = mode(c.get("choice").getAsString());
            final boolean pictures = c.get("pictures").getAsBoolean();
            final boolean videos = c.get("videos").getAsBoolean();
            final boolean allFiles = c.get("allFiles").getAsBoolean();
            final int expect = mode(c.get("expect").getAsString());
            assertEquals(c.toString(), expect, AutoDownloadPreference.mergedMode(mode, pictures, videos, allFiles));

            // The same through the stored settings of an install that ran 0.2.57.
            final MemoryPreferences settings = new MemoryPreferences();
            settings.values.put(AutoDownloadPreference.APPLIED_KEY, Boolean.TRUE);
            settings.values.put(AutoDownloadPreference.MODE_KEY, mode);
            settings.values.put(AutoDownloadPreference.KEY_PICTURES, pictures);
            settings.values.put(AutoDownloadPreference.KEY_VIDEOS, videos);
            settings.values.put(AutoDownloadPreference.KEY_ALL_FILES, allFiles);
            assertTrue(AutoDownloadPreference.mergeOlderSwitchesOnce(settings));
            assertEquals(c.toString(), (Integer) expect, settings.values.get(AutoDownloadPreference.MODE_KEY));
            // The switches are gone, and the merge is not made again.
            assertFalse(settings.values.containsKey(AutoDownloadPreference.KEY_PICTURES));
            assertFalse(settings.values.containsKey(AutoDownloadPreference.KEY_VIDEOS));
            assertFalse(settings.values.containsKey(AutoDownloadPreference.KEY_ALL_FILES));
            assertFalse(settings.values.containsKey(AutoDownloadPreference.APPLIED_KEY));
            assertEquals(Boolean.TRUE, settings.values.get(AutoDownloadPreference.MERGED_KEY));
        }
    }

    @Test
    public void a_new_profile_keeps_the_default_choice()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        assertTrue(AutoDownloadPreference.mergeOlderSwitchesOnce(settings));
        assertEquals((Integer) AutoDownloadPreference.MODE_DEFAULT, settings.values.get(AutoDownloadPreference.MODE_KEY));
        assertEquals(2, AutoDownloadPreference.MODE_DEFAULT);
        assertEquals("attachment_download_mode", AutoDownloadPreference.MODE_KEY);
    }

    @Test
    public void an_install_that_never_ran_0_2_57_had_its_switches_turned_on_there()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        settings.values.put(AutoDownloadPreference.MODE_KEY, 1);
        settings.values.put(AutoDownloadPreference.KEY_ALL_FILES, Boolean.FALSE);
        assertTrue(AutoDownloadPreference.mergeOlderSwitchesOnce(settings));
        assertEquals((Integer) 1, settings.values.get(AutoDownloadPreference.MODE_KEY));
    }

    @Test
    public void a_choice_made_after_the_merge_stays()
    {
        final MemoryPreferences settings = new MemoryPreferences();
        assertTrue(AutoDownloadPreference.mergeOlderSwitchesOnce(settings));
        settings.values.put(AutoDownloadPreference.MODE_KEY, 0);
        assertFalse(AutoDownloadPreference.mergeOlderSwitchesOnce(settings));
        assertEquals((Integer) 0, settings.values.get(AutoDownloadPreference.MODE_KEY));
    }

    @Test
    public void the_choice_is_the_one_of_a_phone_in_its_order_and_default() throws Exception
    {
        final JsonObject phone = vectors().getAsJsonObject("downloadChoice").getAsJsonObject("phone");
        final JsonArray choices = phone.getAsJsonArray("choices");
        assertEquals(MODES.length, choices.size());
        for (int i = 0; i < MODES.length; i++)
        {
            assertEquals(MODES[i], choices.get(i).getAsString());
        }
        assertEquals(phone.get("default").getAsString(), MODES[AutoDownloadPreference.MODE_DEFAULT]);
        assertEquals(phone.get("limitBytes").getAsLong(), AutoDownloadPreference.PHONE_AUTO_BYTES);
        // The rows of Settings in that order, and the default read where the app reads it.
        final String settings = read("src/main/java/com/zoffcc/applications/trifa/SettingsTabFragment.java");
        assertTrue(settings.contains("final int[] modeLabels = {R.string.settings_dl_never, R.string.settings_dl_wifi, "
                                     + "R.string.settings_dl_always};"));
        final String main = read("src/main/java/com/zoffcc/applications/trifa/AppSettings.java");
        assertTrue(main.contains("settings.getInt(\"attachment_download_mode\", 2)"));
    }

    @Test
    public void the_merge_comes_before_the_choice_is_read_and_nothing_reads_the_switches()
    {
        // KHANDAQ (docs/DESIGN-start-without-screen.md, commit 2): both starts of the main screen read it in
        // AppSettings.
        final String main = read("src/main/java/com/zoffcc/applications/trifa/AppSettings.java");
        final int merge = main.indexOf("AutoDownloadPreference.mergeOlderSwitchesOnce(settings);");
        assertTrue("the merge comes before the choice is read",
                   merge > 0 && main.indexOf("settings.getInt(\"attachment_download_mode\", 2)") > merge);
        assertEquals(1, main.split("mergeOlderSwitchesOnce\\(", -1).length - 1);
        assertEquals(1, main.split("\"attachment_download_mode\"", -1).length - 1);
        final String activity = read("src/main/java/com/zoffcc/applications/trifa/MainActivity.java");
        assertEquals("both starts of the main screen merge first", 2,
                     activity.split("AppSettings\\.load\\(this, settings\\);", -1).length - 1);
        assertFalse(activity.contains("\"attachment_download_mode\""));
        for (final String file : new String[]{"MainActivity.java", "MainApplication.java", "HelperFiletransfer.java",
                                              "AppSettings.java"})
        {
            final String code = read("src/main/java/com/zoffcc/applications/trifa/" + file);
            assertFalse(file, code.contains("PREF__auto_accept_image"));
            assertFalse(file, code.contains("PREF__auto_accept_video"));
            assertFalse(file, code.contains("PREF__auto_accept_all_upto"));
        }
        final String screen = read("src/main/res/xml/pref_general.xml");
        assertFalse(screen.contains("auto_accept_image"));
        assertFalse(screen.contains("auto_accept_video"));
        assertFalse(screen.contains("auto_accept_all_upto"));
        // A person's file follows the one rule a group file follows.
        final String transfer = read("src/main/java/com/zoffcc/applications/trifa/HelperFiletransfer.java");
        assertTrue(transfer.replaceAll("\\s+", "").contains(
                "returnAutoDownloadPreference.comesByItself(mode,(mode==1)&&is_on_wifi(),"
                + "get_filetransfer_filesize_from_id(message.filetransfer_id),voice,false);"));
    }

    private static int mode(final String word)
    {
        for (int i = 0; i < MODES.length; i++)
        {
            if (MODES[i].equals(word))
            {
                return i;
            }
        }
        throw new AssertionError("no choice " + word);
    }

    private static JsonObject vectors() throws IOException
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static String read(final String name)
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
