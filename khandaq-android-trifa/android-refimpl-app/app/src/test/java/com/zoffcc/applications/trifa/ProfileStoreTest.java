package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.preference.PreferenceManager;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;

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
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 16, stage 2): the profile's database is opened once per start, with the mode the profile chose, before
 * the main screen is made. The sign-in opens it and MainActivity takes it (the auto-key path and the password path);
 * a running session opens nothing (the "VFS already mounted" path); a start the system makes after the process died
 * opens once and makes the main screen again at most once; an open that fails goes the way it went before. The
 * database itself is not opened here: an opener stands in for SQLCipher and counts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ProfileStoreTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "0123456789abcdef";

    private final List<String> opened = new ArrayList<>();
    private ProfileStore.Opener realOpener;
    private Context context;
    private ProfileAppearanceTest.Row row;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        realOpener = ProfileStore.opener;
        ProfileStore.opener = (path, key) -> {
            opened.add(key);
            TrifaToxService.orma = new InMemoryOrma();
        };
        row = new ProfileAppearanceTest.Row(null);
        ProfileStore.appearance = row;
        ProfileStore.takeHandedOver();
        TrifaToxService.orma = null;
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown()
    {
        ProfileStore.opener = realOpener;
        ProfileStore.appearance = null;
        ProfileStore.takeHandedOver();
        TrifaToxService.orma = null;
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
        //noinspection ResultOfMethodCallIgnored
        new File(ProfileStore.databasePath(context)).delete();
    }

    // ---- the sign-in opens, MainActivity takes ----

    /** Both the auto-key path (finishUnlock) and the password path (openProfile) open through openStore. */
    @Test
    public void the_sign_in_opens_once_and_the_main_screen_takes_it() throws Exception
    {
        existingDatabase();
        row.json = "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\"}";
        final ProfileStore.Opened signIn = ProfileStore.open(context, KEY);
        assertEquals(ProfileAppearance.DARK, signIn.choice);
        assertFalse(signIn.newProfile);
        ProfileStore.handOver(signIn.key);

        // MainActivity.onCreate: the key comes with the database, nothing is resolved or opened again.
        final String handed = ProfileStore.takeHandedOver();
        assertEquals(KEY, handed);
        assertFalse(ProfileStore.mustOpen(handed, false, true));
        assertEquals("one open", 1, opened.size());
        assertNull("taken once", ProfileStore.takeHandedOver());

        final String create = bare(body(code("MainActivity.java"), "protected void onCreate(Bundle savedInstanceState)"));
        assertBefore(create, "finalStringhandedOver=ProfileStore.takeHandedOver();",
                     "PREF__DB_secrect_key=handedOver!=null?handedOver:DbSecretKeyStorage.resolveDbSecretKey(this);");
        assertBefore(create, "PREF__DB_secrect_key=handedOver!=null",
                     "if(ProfileStore.mustOpen(handedOver,TOX_SERVICE_STARTED,orma!=null))");
        final String signInPage = code("CheckPasswordActivity.java");
        assertTrue(bare(body(signInPage, "private void finishUnlock(")).contains("openStore("));
        assertTrue(bare(body(signInPage, "private void openProfile(")).contains("openStore(this::liftIntoAir);"));
        final String store = bare(body(signInPage, "private void openStore("));
        assertBefore(store, "ProfileStore.openForSignIn(app);", "ProfileStore.handOver(done.key);");
        assertBefore(store, "ProfileStore.handOver(done.key);", "ProfileAppearance.apply(done.choice);");
        assertBefore(store, "ProfileAppearance.apply(done.choice);", "enter.run();");
    }

    @Test
    public void a_database_handed_over_without_an_open_one_is_not_taken()
    {
        ProfileStore.handOver(KEY);
        assertNull(ProfileStore.takeHandedOver());
    }

    /** StartMainActivityWrapper goes straight to MainActivity while the session runs: nothing opens. */
    @Test
    public void a_running_session_opens_nothing()
    {
        assertFalse(ProfileStore.mustOpen(null, true, true));
        assertTrue("as before: Tox not running", ProfileStore.mustOpen(null, false, true));
        assertTrue("as before: no database", ProfileStore.mustOpen(null, true, false));
        assertTrue(opened.isEmpty());
    }

    // ---- MainActivity opens: after the process died, a new profile ----

    @Test
    public void a_start_after_the_process_died_opens_once_and_makes_the_main_screen_again_at_most_once()
        throws Exception
    {
        existingDatabase();
        row.json = "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\"}";
        assertTrue(ProfileStore.mustOpen(ProfileStore.takeHandedOver(), false, false));
        final ProfileStore.Opened restored = ProfileStore.open(context, KEY);
        // The phone is light: the window made before the open is light, the profile's is dark.
        assertTrue(ProfileStore.recreates(restored.choice, false, false));
        ProfileStore.handOver(restored.key);
        // The main screen made again takes the database and is in the profile's mode: nothing more.
        final String handed = ProfileStore.takeHandedOver();
        assertFalse(ProfileStore.mustOpen(handed, false, true));
        assertFalse(ProfileStore.recreates(restored.choice, false, true));
        assertEquals(1, opened.size());

        // A choice that draws the window as it is makes nothing again.
        assertFalse(ProfileStore.recreates(ProfileAppearance.SYSTEM, false, false));
        assertFalse(ProfileStore.recreates(ProfileAppearance.LIGHT, false, false));
        assertFalse(ProfileStore.recreates(ProfileAppearance.SYSTEM, true, true));
        assertTrue(ProfileStore.recreates(ProfileAppearance.LIGHT, true, true));

        final String create = bare(body(code("MainActivity.java"), "protected void onCreate(Bundle savedInstanceState)"));
        assertBefore(create, "opened=ProfileStore.open(MainActivity.this,PREF__DB_secrect_key);",
                     "if(ProfileStore.applyRecreates(MainActivity.this,opened))");
        assertBefore(create, "if(ProfileStore.applyRecreates(MainActivity.this,opened))", "return;}onCreateContinue(");
    }

    @Test
    public void a_new_profile_is_one_whose_database_was_not_there() throws Exception
    {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                         .putString(ProfileAppearance.LEGACY_KEY, ProfileAppearance.DARK).commit();
        final ProfileStore.Opened made = ProfileStore.open(context, KEY);
        assertTrue(made.newProfile);
        assertEquals("nothing of the phone's old mode", ProfileAppearance.SYSTEM, made.choice);
        ProfileAppearance.close();

        existingDatabase();
        row.json = null;
        final ProfileStore.Opened before = ProfileStore.open(context, KEY);
        assertFalse(before.newProfile);
        assertEquals("what the phone showed", ProfileAppearance.DARK, before.choice);
    }

    // ---- an open that fails ----

    @Test
    public void an_open_that_fails_hands_nothing_over_and_goes_the_way_it_went_before() throws Exception
    {
        ProfileStore.opener = (path, key) -> {
            throw new RuntimeException("file is not a database");
        };
        try
        {
            ProfileStore.open(context, KEY);
            fail("an open that fails throws");
        }
        catch (RuntimeException expected)
        {
            assertEquals("file is not a database", expected.getMessage());
        }
        assertNull(ProfileStore.takeHandedOver());
        assertFalse("no profile's mode", ProfileAppearance.isOpen());

        // The same steps as before, from the sign-in as from MainActivity.
        final String steps = bare(body(code("ProfileStore.java"), "static void notOpened("));
        assertBefore(steps, "CheckPasswordActivity.noteProfileNotOpened(activity);",
                     "restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK);");
        assertBefore(steps, "activity.startActivity(restart);", "System.exit(0);");
        assertTrue(steps.contains("activity.startActivity(newIntent(activity,WrongCredentials.class));activity.finish();"));
        assertEquals("ProfileStore.notOpened(this);",
                     bare(body(code("MainActivity.java"), "void show_profile_not_opened()")).replaceAll("^\\{|\\}$", ""));
        assertTrue(bare(body(code("CheckPasswordActivity.java"), "private void openStore("))
                       .contains("if(notOpened){ProfileStore.notOpened(this);return;}"));
    }

    @Test
    public void a_mode_that_does_not_read_opens_the_profile_as_in_the_system() throws Exception
    {
        existingDatabase();
        ProfileStore.appearance = new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                throw new IllegalStateException("no row");
            }

            @Override
            public void write(final String json)
            {
                throw new IllegalStateException("no row");
            }
        };
        assertEquals(ProfileAppearance.SYSTEM, ProfileStore.open(context, KEY).choice);
        assertEquals(1, opened.size());
    }

    // ---- the screens before a profile ----

    /**
     * A page before a profile keeps the system's mode whatever the default of the app is: AppCompat takes a local night
     * mode over the default (AppCompatDelegateImpl.calculateNightMode in 1.7.0, which the app resolves) and makes an
     * activity again only when its light or dark changes. The unit tests load no resources, so no AppCompat page is
     * made here; that the pin is set before the page is made is read from the code below.
     */
    @Test
    public void a_page_before_a_profile_keeps_the_mode_of_the_system()
    {
        final AppCompatActivity page = new AppCompatActivity();
        ProfileAppearance.beforeProfile(page);
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, page.getDelegate().getLocalNightMode());
        ProfileAppearance.apply(ProfileAppearance.DARK);
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode());
        assertEquals("the pin holds", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, page.getDelegate().getLocalNightMode());
    }

    @Test
    public void the_screens_before_a_profile_follow_the_system() throws Exception
    {
        assertBefore(bare(body(code("StartMainActivityWrapper.java"), "protected void onCreate(")),
                     "ProfileAppearance.beforeProfile(this);", "super.onCreate(savedInstanceState);");
        assertBefore(bare(body(code("AirScreenActivity.java"), "protected void onCreate(")),
                     "if(beforeProfile()){ProfileAppearance.beforeProfile(this);}", "super.onCreate(savedInstanceState);");
        for (final String page : new String[]{"CheckPasswordActivity.java", "AirFirstLaunchActivity.java"})
        {
            assertEquals(page, "returntrue;", bare(body(code(page), "protected boolean beforeProfile()")));
        }
        assertTrue(bare(code("MainApplication.java")).contains("applyDarkModeFromPref(ProfileAppearance.SYSTEM);"));
        assertBefore(bare(body(code("AirFirstLaunchActivity.java"), "private void openApp()")),
                     "ProfileAppearance.startNewProfile();", "startActivity(newIntent(this,MainActivity.class));");
    }

    @Test
    public void nothing_writes_the_old_key_any_more() throws Exception
    {
        final File[] sources = new File(JAVA).listFiles((dir, name) -> name.endsWith(".java"));
        assertTrue(sources != null && sources.length > 100);
        for (final File source : sources)
        {
            final String text = bare(code(source.getName()));
            assertFalse(source.getName(), text.contains("putString(\"dark_mode_pref\""));
        }
    }

    // ---- helpers ----

    private void existingDatabase() throws IOException
    {
        final File database = new File(ProfileStore.databasePath(context));
        database.getParentFile().mkdirs();
        Files.write(database.toPath(), new byte[1024]);
    }

    private static String code(final String name) throws IOException
    {
        return AntispamOnRequestTest.code(new String(Files.readAllBytes(new File(JAVA + name).toPath()),
                                                     StandardCharsets.UTF_8));
    }

    private static String bare(final String text)
    {
        return PowerWiringTest.bare(text);
    }

    private static String body(final String text, final String head)
    {
        return PowerWiringTest.body(text, head);
    }

    private static void assertBefore(final String text, final String first, final String then)
    {
        final int at = text.indexOf(first);
        assertTrue(first + " not found", at >= 0);
        assertTrue(then + " not found after " + first, text.indexOf(then, at + first.length()) >= 0);
    }
}
