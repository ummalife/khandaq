package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1b): the mark of an import over the profile (ImportHold). The import writes it with a
 * commit in the profile's preferences before it wipes the first table of the chats, so it outlives the process; a start
 * takes it away once it has loaded the friends, the conferences and the groups of toxcore, when there are none too, and
 * a load that threw leaves it to the next start. A mark that does not read holds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ImportHoldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context context;
    private SharedPreferences prefs;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
    }

    @Test
    public void the_mark_is_written_with_a_commit_and_goes_once_the_chats_are_loaded()
    {
        final MemoryPreferences memory = new MemoryPreferences();
        assertFalse(ImportHold.holds(memory));

        assertTrue(ImportHold.begin(memory));
        assertEquals("one commit", 1, memory.commits);
        assertTrue(ImportHold.holds(memory));

        ImportHold.chatsLoaded(memory);
        assertFalse(ImportHold.holds(memory));
        assertFalse(memory.contains(ImportHold.PREF));

        final int commits = memory.commits;
        ImportHold.chatsLoaded(memory);
        assertEquals("no mark, nothing written", commits, memory.commits);
    }

    @Test
    public void the_mark_is_kept_in_the_preferences_of_the_profile()
    {
        assertTrue(ImportHold.begin(context));
        assertTrue(prefs.getBoolean(ImportHold.PREF, false));
        assertTrue(ImportHold.holds(context));

        ImportHold.chatsLoaded(context);
        assertFalse(prefs.contains(ImportHold.PREF));
        assertFalse(ImportHold.holds(context));

        // No context: nothing is written, and nothing holds.
        assertFalse(ImportHold.begin((Context) null));
        ImportHold.chatsLoaded((Context) null);
        assertFalse(ImportHold.holds((Context) null));
        assertFalse(prefs.contains(ImportHold.PREF));
    }

    @Test
    public void a_mark_that_does_not_read_holds_and_goes_all_the_same()
    {
        prefs.edit().putString(ImportHold.PREF, "yes").commit();
        assertTrue(ImportHold.holds(context));

        ImportHold.chatsLoaded(context);
        assertFalse(prefs.contains(ImportHold.PREF));
        assertFalse(ImportHold.holds(context));
    }

    @Test
    public void the_import_writes_the_mark_before_it_wipes_the_first_table()
    {
        final String importing = method(read(JAVA + "HelperGeneric.java"),
                                        "static void import_toxsave_file_unsecure(");
        final int mark = importing.indexOf("ImportHold.begin(context);");
        assertTrue(mark > 0);
        assertEquals("written in one place", mark, importing.lastIndexOf("ImportHold.begin("));
        final int wipe = importing.indexOf("orma.deleteFrom");
        assertTrue(wipe > 0);
        assertTrue("before the first table goes", mark < wipe);
        assertTrue("once toxcore stopped", importing.indexOf("final boolean tox_is_down = !is_tox_started;") < mark);
    }

    @Test
    public void a_start_takes_the_mark_away_once_the_friends_the_conferences_and_the_groups_are_loaded()
    {
        final String start = method(read(JAVA + "TrifaToxService.java"), "void tox_thread_start_fg()");
        final int friends = start.indexOf("load_and_add_all_friends();");
        final int conferences = start.indexOf("load_and_add_all_conferences();");
        final int groups = start.indexOf("load_and_add_all_groups();");
        final int taken = start.indexOf("ImportHold.chatsLoaded(TrifaToxService.this);");
        assertTrue(friends > 0);
        assertTrue(conferences > friends);
        assertTrue(groups > conferences);
        assertTrue("after the last load", taken > groups);
        assertEquals("taken in one place", taken, start.lastIndexOf("ImportHold.chatsLoaded("));

        // A load that threw keeps it; how many chats there are does not.
        final String loads = start.substring(start.lastIndexOf("boolean chats_loaded = true;", conferences), taken);
        assertEquals(2, count(loads, "chats_loaded = false;"));
        assertTrue(loads.replaceAll("\\s+", " ").endsWith(" if (chats_loaded) { "));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        assertEquals(signature + " is declared once", start, source.lastIndexOf(signature));
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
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
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
