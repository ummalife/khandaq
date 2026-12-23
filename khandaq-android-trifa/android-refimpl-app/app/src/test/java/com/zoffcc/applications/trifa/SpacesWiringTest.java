package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): every context the app's code reaches a profile through is the
 * space's while the second space runs: each activity and service is made on Spaces.wrap, the application gives the
 * space's preferences and folders, the Tox save goes to the space's folder, and the lock reads the device's settings.
 */
public class SpacesWiringTest
{
    private static final String[] JAVA = {"src/main/java/com/zoffcc/applications/trifa/",
                                          "src/main/java/org/khandaq/messenger/"};

    private static List<File> sources()
    {
        final List<File> out = new ArrayList<>();
        for (final String dir : JAVA)
        {
            File found = null;
            for (final String root : new String[]{"", "app/"})
            {
                if (new File(root + dir).isDirectory())
                {
                    found = new File(root + dir);
                }
            }
            assertNotNull(dir, found);
            final File[] files = found.listFiles((d, name) -> name.endsWith(".java"));
            assertNotNull(files);
            for (final File f : files)
            {
                out.add(f);
            }
        }
        return out;
    }

    private static String source(final File f)
    {
        return bare(read(f.getPath()));
    }

    @Test
    public void every_activity_is_made_on_the_space_s_context()
    {
        final List<String> unwrapped = new ArrayList<>();
        for (final File f : sources())
        {
            final String code = source(f);
            if (code.contains("KqInterfaceSize.attach(newBase)") && !code.contains("Spaces.wrap(KqInterfaceSize.attach(newBase))"))
            {
                unwrapped.add(f.getName());
            }
        }
        assertTrue("activities made without the space's context: " + unwrapped, unwrapped.isEmpty());
        final String kq = body(source(new File(JAVA[0] + "KqActivity.java")), "protectedvoidattachBaseContext(");
        assertTrue(kq.contains("super.attachBaseContext(Spaces.wrap(newBase));"));
        assertTrue(kq.contains("super.attachBaseContext(Spaces.wrap(KqInterfaceSize.attach(newBase)));"));
    }

    @Test
    public void every_service_is_made_on_the_space_s_context()
    {
        final Pattern service = Pattern.compile("publicclass(\\w+)extendsService\\{");
        final List<String> unwrapped = new ArrayList<>();
        int services = 0;
        for (final File f : sources())
        {
            final String code = source(f);
            final Matcher m = service.matcher(code);
            if (!m.find())
            {
                continue;
            }
            services++;
            if (!code.contains("super.attachBaseContext(Spaces.wrap(base));"))
            {
                unwrapped.add(m.group(1));
            }
        }
        // Four since WatchdogService went (23.12.2026; NoWatchdogServiceTest): nothing ever started it.
        assertEquals("the services of the app", 4, services);
        assertTrue("services made without the space's context: " + unwrapped, unwrapped.isEmpty());
    }

    @Test
    public void the_application_gives_the_space_s_preferences_and_folders()
    {
        final String app = source(new File(JAVA[0] + "MainApplication.java"));
        assertTrue(body(app, "publicSharedPreferencesgetSharedPreferences(").contains("Spaces.preferences(name)"));
        assertTrue(body(app, "publicFilegetDir(").contains("Spaces.dir(getBaseContext(),name)"));
        assertTrue(body(app, "publicFilegetCacheDir(").contains("Spaces.cacheDir(getBaseContext())"));
        assertTrue(body(app, "publicFilegetExternalFilesDir(").contains("Spaces.externalFilesDir(getBaseContext(),type)"));
        // Its own base is left as the system made it: a receiver's context is cast from it.
        assertTrue(body(app, "protectedvoidattachBaseContext(").contains("super.attachBaseContext(base);"));
    }

    @Test
    public void the_tox_save_goes_to_the_folder_of_the_space()
    {
        final Pattern assigned = Pattern.compile("app_files_directory=(?!=)([^;]+);");
        int assignments = 0;
        for (final File f : sources())
        {
            // Without bare(): a string "*/*" (a MIME type) would read as the end of a comment there.
            final String code = read(f.getPath()).replaceAll("(?m)^\\s*//[^\\n]*", "").replaceAll("\\s+", "");
            final Matcher m = assigned.matcher(code);
            while (m.find())
            {
                if (m.group(1).equals("\"\""))
                {
                    // The declaration, empty until a start sets it.
                    continue;
                }
                assignments++;
                // ToxStart, which the main screen gives itself (docs/DESIGN-start-without-screen.md, commit 3), and the
                // import of a profile.
                assertEquals(f.getName(), "Spaces.savedataDir(context).getAbsolutePath()", m.group(1));
            }
        }
        assertEquals(2, assignments);
        assertTrue(source(new File(JAVA[0] + "MainActivity.java")).contains("ToxStart.takeSaveFolder(this);"));
    }

    @Test
    public void the_lock_keeps_its_settings_on_the_device()
    {
        final String helper = source(new File(JAVA[0] + "AppLockHelper.java"));
        // Only the interval, which is each space's own (13.1), is read from the space's preferences.
        final int at = helper.indexOf("PreferenceManager.getDefaultSharedPreferences(");
        assertTrue(at > 0);
        assertEquals("one read of the space's preferences", at,
                     helper.lastIndexOf("PreferenceManager.getDefaultSharedPreferences("));
        assertTrue(body(helper, "staticinttimeoutSec(").contains("PreferenceManager.getDefaultSharedPreferences(c)"));
        final String binding = source(new File(JAVA[0] + "LockKeystoreBinding.java"));
        assertTrue(!binding.contains("PreferenceManager.getDefaultSharedPreferences("));
    }
}
