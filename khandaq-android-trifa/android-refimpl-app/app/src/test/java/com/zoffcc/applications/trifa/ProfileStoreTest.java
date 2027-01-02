package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 16, stage 2): the profile's database is opened once per start, with the mode the profile chose, before
 * the main screen is made. The sign-in opens it and MainActivity takes it (the auto-key path and the password path);
 * a running session opens nothing (the "VFS already mounted" path); a start the system makes after the process died
 * opens once and makes the main screen again at most once; an open that fails goes the way it went before. The
 * database itself is not opened here: an opener stands in for SQLCipher and counts. SYS-03: the file store opens with
 * the database, on one thread that lasts, and only a person's start makes a new one; a stand-in for IOCipher counts
 * its steps.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ProfileStoreTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String TESTS = "src/test/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "0123456789abcdef";

    private final List<String> opened = new ArrayList<>();
    /** What an open did, in its order: the database, the profile's mode, the steps of the file store. */
    private final List<String> steps = Collections.synchronizedList(new ArrayList<>());
    private ProfileStore.Opener realOpener;
    private ProfileStore.Files realFiles;
    private StandInFiles store;
    private volatile Thread databaseThread;
    private Context context;
    private ProfileAppearanceTest.Row row;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        realOpener = ProfileStore.opener;
        ProfileStore.opener = (path, key) -> {
            opened.add(key);
            steps.add("database");
            databaseThread = Thread.currentThread();
            TrifaToxService.orma = new InMemoryOrma();
        };
        realFiles = ProfileStore.files;
        store = new StandInFiles(steps);
        ProfileStore.files = store;
        row = new ProfileAppearanceTest.Row(null);
        ProfileStore.appearance = new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                steps.add("mode");
                return row.read();
            }

            @Override
            public void write(@NonNull final String json)
            {
                row.write(json);
            }
        };
        ProfileStore.takeHandedOver();
        TrifaToxService.orma = null;
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    @After
    public void tearDown()
    {
        ProfileStore.opener = realOpener;
        ProfileStore.files = realFiles;
        ProfileStore.appearance = null;
        ProfileStore.takeHandedOver();
        TrifaToxService.orma = null;
        ProfileAppearance.close();
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
        //noinspection ResultOfMethodCallIgnored
        new File(ProfileStore.databasePath(context)).delete();
        //noinspection ResultOfMethodCallIgnored
        save().delete();
    }

    // ---- the sign-in opens, MainActivity takes ----

    /** Both the auto-key path (finishUnlock) and the password path (openProfile) open through openStore. */
    @Test
    public void the_sign_in_opens_once_and_the_main_screen_takes_it() throws Exception
    {
        existingDatabase();
        row.json = "{\"format\":\"khandaq-appearance\",\"version\":1,\"mode\":\"dark\"}";
        final ProfileStore.Opened signIn = ProfileStore.open(context, KEY, true);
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
                     "if(ProfileStore.mustOpen(handedOver,ToxStart.started(),orma!=null))");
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
        final ProfileStore.Opened restored = ProfileStore.open(context, KEY, true);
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
        assertBefore(create, "opened=ProfileStore.open(MainActivity.this,PREF__DB_secrect_key,true);",
                     "if(ProfileStore.applyRecreates(MainActivity.this,opened))");
        assertBefore(create, "if(ProfileStore.applyRecreates(MainActivity.this,opened))", "return;}onCreateContinue(");
    }

    @Test
    public void a_new_profile_is_one_whose_database_was_not_there() throws Exception
    {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                         .putString(ProfileAppearance.LEGACY_KEY, ProfileAppearance.DARK).commit();
        final ProfileStore.Opened made = ProfileStore.open(context, KEY, true);
        assertTrue(made.newProfile);
        assertEquals("nothing of the phone's old mode", ProfileAppearance.SYSTEM, made.choice);
        ProfileAppearance.close();

        existingDatabase();
        row.json = null;
        final ProfileStore.Opened before = ProfileStore.open(context, KEY, true);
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
            ProfileStore.open(context, KEY, true);
            fail("an open that fails throws");
        }
        catch (RuntimeException expected)
        {
            assertEquals("file is not a database", expected.getMessage());
        }
        assertNull(ProfileStore.takeHandedOver());
        assertFalse("no profile's mode", ProfileAppearance.isOpen());
        assertEquals("no file store without its database", Collections.emptyList(), this.steps);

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
        assertEquals(ProfileAppearance.SYSTEM, ProfileStore.open(context, KEY, true).choice);
        assertEquals(1, opened.size());
        assertEquals("the file store opens all the same", Arrays.asList("database", "take", mount()), steps);
    }

    // ---- a profile from a file (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 3) ----

    private static final String SAVED_CONTACT = "A1".repeat(32);
    private static final String SAVED_REQUEST = "C3".repeat(32);
    private static final long SAVED_SECONDS = 1_700_000_000L;

    /**
     * A restore leaves the plain save of the profile it brings, and the mark to re-anchor to its identity; toxcore
     * writes the save again under the profile's key only once it has started. The open before that keeps which contacts
     * the file brought, with the time it last saw each, and not our own request that waits.
     */
    @Test
    public void a_profile_from_a_file_keeps_which_contacts_it_brought_before_toxcore_starts() throws Exception
    {
        existingDatabase();
        reanchorOnce(true);
        writeSave(ToxSaveSummaryTest.save(ToxSaveSummaryTest.friends(
                ToxSaveSummaryTest.friend(3, SAVED_CONTACT, SAVED_SECONDS),
                ToxSaveSummaryTest.friend(1, SAVED_REQUEST, 0L))));
        ProfileStore.open(context, KEY, true);
        assertEquals(SAVED_SECONDS * 1000L, AirRequestStore.restoredSeenMs(SAVED_CONTACT));
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(SAVED_REQUEST));
    }

    @Test
    public void a_save_toxcore_wrote_again_keeps_what_the_open_before_found() throws Exception
    {
        // One database for every open, as on the phone.
        final InMemoryOrma one = new InMemoryOrma();
        ProfileStore.opener = (path, key) -> TrifaToxService.orma = one;
        existingDatabase();
        reanchorOnce(true);
        writeSave(ToxSaveSummaryTest.save(ToxSaveSummaryTest.friends(
                ToxSaveSummaryTest.friend(3, SAVED_CONTACT, SAVED_SECONDS))));
        ProfileStore.open(context, KEY, true);
        assertEquals(SAVED_SECONDS * 1000L, AirRequestStore.restoredSeenMs(SAVED_CONTACT));

        // The process ended after toxcore wrote the save under the profile's key, before the identity loaded.
        ProfileAppearance.close();
        writeSave(("toxEsave" + "0".repeat(120)).getBytes(StandardCharsets.US_ASCII));
        ProfileStore.open(context, KEY, true);
        assertEquals(SAVED_SECONDS * 1000L, AirRequestStore.restoredSeenMs(SAVED_CONTACT));

        // A start that came from no file reads no save, even a plain one.
        ProfileAppearance.close();
        reanchorOnce(false);
        writeSave(ToxSaveSummaryTest.save(ToxSaveSummaryTest.friends()));
        ProfileStore.open(context, KEY, true);
        assertEquals(SAVED_SECONDS * 1000L, AirRequestStore.restoredSeenMs(SAVED_CONTACT));
    }

    // ---- the file store opens with the database (SYS-03) ----

    /**
     * The file store opens after the database and the profile's mode, the order of before, with the database's key,
     * where the rest of the app looks for it. It opens on one thread that lasts as long as the process, as the main
     * thread did, not on the thread of the open (the sign-in's, the main screen's), which ends: IOCipher closes a mount
     * when the thread that made it ends (ProfileStore.FILES_THREAD).
     */
    @Test
    public void the_file_store_opens_with_the_database_on_a_thread_that_lasts() throws Exception
    {
        existingDatabase();
        final Thread open = openOn("kq-open");
        assertEquals(Arrays.asList("database", "mode", "take", mount()), steps);
        assertSame("the database's thread", open, databaseThread);
        final Thread files = store.thread;
        assertNotSame("not the open's", open, files);
        assertEquals("kq-files", files.getName());
        assertFalse(open.isAlive());
        assertTrue("it lasts after the open", files.isAlive());
        assertTrue(store.mounted);

        // An open that finds the store not mounted mounts it on the same thread.
        store.mounted = false;
        steps.clear();
        openOn("kq-open-again");
        assertEquals(Arrays.asList("database", "mode", "take", mount()), steps);
        assertSame(files, store.thread);

        final File folder = new File(context.getDir("vfs", Context.MODE_PRIVATE), MainActivity.MAIN_VFS_NAME);
        assertEquals("where DbRekeyHelper, the export and the photos look", folder.getAbsoluteFile(),
                     new File(ProfileStore.filesPath(context)).getAbsoluteFile());
        assertTrue("its folder is made", folder.getParentFile().isDirectory());
    }

    /**
     * An interrupt does not cut an open short: it waits for its store, as the main thread did, and the open's thread is
     * still interrupted after.
     */
    @Test
    public void an_interrupted_open_waits_for_its_file_store() throws Exception
    {
        existingDatabase();
        store.inMount = new CountDownLatch(1);
        store.holdMount = new CountDownLatch(1);
        final AtomicReference<Object> result = new AtomicReference<>();
        final AtomicBoolean interrupted = new AtomicBoolean();
        final Thread open = new Thread(() -> {
            try
            {
                result.set(ProfileStore.open(context, KEY, true));
            }
            catch (Throwable t)
            {
                result.set(t);
            }
            interrupted.set(Thread.currentThread().isInterrupted());
        }, "kq-open");
        open.start();
        assertTrue(store.inMount.await(30, TimeUnit.SECONDS));
        open.interrupt();
        open.join(300);
        assertTrue("the open waits for the store", open.isAlive());
        store.holdMount.countDown();
        open.join(TimeUnit.SECONDS.toMillis(30));
        assertTrue(String.valueOf(result.get()), result.get() instanceof ProfileStore.Opened);
        assertTrue("the interrupt is kept", interrupted.get());
        assertTrue(store.mounted);
    }

    /** What the store throws reaches the open as it was thrown, an error too, as on the main thread before. */
    @Test
    public void an_error_of_the_file_store_reaches_the_open_as_it_was() throws Exception
    {
        existingDatabase();
        final Error error = new UnsatisfiedLinkError("iocipher2");
        store.takeThrows = error;
        try
        {
            ProfileStore.open(context, KEY, true);
            fail("the error reaches the open");
        }
        catch (UnsatisfiedLinkError expected)
        {
            assertSame(error, expected);
        }
        assertNull(ProfileStore.takeHandedOver());
    }

    /** A running process, after Log out and in again: the store is mounted already, and it is taken as it is. */
    @Test
    public void a_mounted_file_store_is_not_mounted_again() throws Exception
    {
        existingDatabase();
        store.mounted = true;
        ProfileStore.open(context, KEY, true);
        assertEquals(Arrays.asList("database", "mode", "take"), steps);
    }

    @Test
    public void a_mount_that_throws_is_tried_once_more() throws Exception
    {
        existingDatabase();
        store.mountsThatThrow = 1;
        assertFalse(ProfileStore.open(context, KEY, true).newProfile);
        assertEquals(Arrays.asList("database", "mode", "take", mount(), mount()), steps);
        assertTrue(store.mounted);
    }

    /**
     * A new profile has no store yet, and IOCipher does not mount a path that is not there ("does not exist or is not
     * readable", its native library): a person's start makes the store and mounts it, as the main screen did.
     */
    @Test
    public void a_file_store_that_does_not_mount_is_made_by_a_persons_start() throws Exception
    {
        store.mountsThatThrow = 2;
        assertTrue(ProfileStore.open(context, KEY, true).newProfile);
        assertEquals(Arrays.asList("database", "mode", "take", mount(), mount(), "take",
                                   "new " + ProfileStore.filesPath(context) + " " + KEY, "mount " + KEY), steps);
        assertTrue(store.mounted);
    }

    /** A start by itself never makes a file store (docs/DESIGN-start-without-screen.md, section 6): it fails. */
    @Test
    public void a_start_by_itself_makes_no_file_store() throws Exception
    {
        existingDatabase();
        store.mountsThatThrow = 2;
        try
        {
            ProfileStore.open(context, KEY, false);
            fail("a store that does not mount fails a start by itself");
        }
        catch (IllegalArgumentException expected)
        {
            assertEquals("Could not mount " + ProfileStore.filesPath(context), expected.getMessage());
        }
        assertEquals(Arrays.asList("database", "mode", "take", mount(), mount()), steps);
        assertFalse(store.mounted);
        assertNull(ProfileStore.takeHandedOver());
    }

    /** A store that is not made either fails the open, and the caller goes where a store that failed went before. */
    @Test
    public void a_file_store_that_is_not_made_fails_the_open_as_before() throws Exception
    {
        store.mountsThatThrow = 2;
        store.makingThrows = true;
        try
        {
            ProfileStore.open(context, KEY, true);
            fail("a store that is not made fails the open");
        }
        catch (IllegalArgumentException expected)
        {
            assertEquals("not made", expected.getMessage());
        }
        assertNull(ProfileStore.takeHandedOver());

        // The main screen's thread and the sign-in's send it to ProfileStore.notOpened, where the main screen sent a
        // store that did not open (show_profile_not_opened).
        final String create =
            bare(body(code("MainActivity.java"), "protected void onCreate(Bundle savedInstanceState)"));
        assertBefore(create,
                     "opened=ProfileStore.open(MainActivity.this,PREF__DB_secrect_key,true);}catch(Exceptione){",
                     "show_profile_not_opened();");
        assertBefore(bare(body(code("CheckPasswordActivity.java"), "private void openStore(")),
                     "opened=ProfileStore.openForSignIn(app);}catch(Exceptione){", "failed=true;");
    }

    /**
     * Only the thread that opens the database opens the store, and both who open it are a person's start: the main
     * screen opens none of its own any more, nor on the main thread.
     */
    @Test
    public void the_store_opens_only_where_the_database_does_as_a_persons_start() throws Exception
    {
        final String main = bare(code("MainActivity.java"));
        for (final String step : new String[]{"VirtualFileSystem", ".mount(", "createNewContainer(", "initVFS",
                                              "openFiles("})
        {
            assertFalse(step, main.contains(step));
        }
        assertFalse(Pattern.compile("(?<![\\w.])vfs=").matcher(main).find());

        final String create =
            bare(body(code("MainActivity.java"), "protected void onCreate(Bundle savedInstanceState)"));
        assertBefore(create, "newThread(newRunnable(){@Overridepublicvoidrun(){finalProfileStore.Openedopened;try{",
                     "opened=ProfileStore.open(MainActivity.this,PREF__DB_secrect_key,true);");
        assertTrue(bare(body(code("ProfileStore.java"), "static Opened openForSignIn("))
                       .contains("returnopen(context,key==null?\"\":key,true);"));
        final String signIn = bare(body(code("CheckPasswordActivity.java"), "private void openStore("));
        assertBefore(signIn, "newThread(()->{", "ProfileStore.openForSignIn(app);");
        assertTrue(signIn.endsWith("},\"kq-open\").start();"));

        // One open at a time (commit 6, OneStartTest): the open itself is openOnce.
        assertTrue(bare(body(code("ProfileStore.java"), "static Opened open("))
                       .contains("opened=openOnce(context,key,byPerson);returnopened;"));
        final String open = bare(body(code("ProfileStore.java"), "private static Opened openOnce("));
        assertBefore(open, "opener.open(path,key);", "ProfileAppearance.open(");
        assertBefore(open, "ProfileAppearance.open(", "openFiles(context,key,byPerson);");
        assertBefore(open, "openFiles(context,key,byPerson);", "returnnewOpened(key,newProfile,choice);");
        // The tests of the versions of Android open it as the sign-in does.
        assertTrue(bare(read(TESTS + "OldAndroidProfile.java"))
                       .contains("ProfileStore.openFiles(RuntimeEnvironment.getApplication(),\"akey\",true);"));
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

    // ---- where the log of the profile begins (docs/KEEP-HISTORY.md, H1d) ----

    /**
     * The opening marks the time a crash file and a report read the log from (ReportLog), before the database opens
     * and the profile writes a line of the log: none of a profile before it goes into either.
     */
    @Test
    public void the_opening_marks_where_the_log_of_the_profile_begins_before_the_database_opens() throws Exception
    {
        existingDatabase();
        final SharedPreferences device = Spaces.devicePreferences(context);
        device.edit().putLong(ReportLog.SINCE, 1L).commit();
        final long[] atOpen = {-1L};
        final ProfileStore.Opener counting = ProfileStore.opener;
        ProfileStore.opener = (path, key) -> {
            atOpen[0] = device.getLong(ReportLog.SINCE, -1L);
            counting.open(path, key);
        };
        final long before = System.currentTimeMillis();
        ProfileStore.open(context, KEY, true);
        final long after = System.currentTimeMillis();
        assertTrue("written before the database opens: " + atOpen[0],
                   (atOpen[0] >= before) && (atOpen[0] <= after));
        assertEquals("once", atOpen[0], device.getLong(ReportLog.SINCE, -1L));
    }

    // ---- helpers ----

    private void existingDatabase() throws IOException
    {
        final File database = new File(ProfileStore.databasePath(context));
        database.getParentFile().mkdirs();
        Files.write(database.toPath(), new byte[1024]);
    }

    /** The Tox save where the profile's start reads it. */
    private File save()
    {
        return new File(Spaces.savedataDir(context), "savedata.tox");
    }

    private void writeSave(final byte[] bytes) throws IOException
    {
        Files.write(save().toPath(), bytes);
    }

    /** As a restore or the import of a Tox save leaves it (PasswordBackupHelper.markProfileReplaced). */
    private void reanchorOnce(final boolean on)
    {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
                         .putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, on).commit();
    }

    /** The step of the store's mount, with the store's place and the database's key. */
    private String mount()
    {
        return "mount " + ProfileStore.filesPath(context) + " " + KEY;
    }

    private static String code(final String name) throws IOException
    {
        return read(JAVA + name);
    }

    private static String read(final String path) throws IOException
    {
        return AntispamOnRequestTest.code(new String(Files.readAllBytes(new File(path).toPath()),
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

    /** Opens the profile on a thread of that name, as the sign-in does, and waits for it to end. */
    private Thread openOn(final String name) throws InterruptedException
    {
        final AtomicReference<Object> result = new AtomicReference<>();
        final Thread open = new Thread(() -> {
            try
            {
                result.set(ProfileStore.open(context, KEY, true));
            }
            catch (Throwable t)
            {
                result.set(t);
            }
        }, name);
        open.start();
        open.join(TimeUnit.SECONDS.toMillis(30));
        assertTrue(String.valueOf(result.get()), result.get() instanceof ProfileStore.Opened);
        return open;
    }

    private static void assertBefore(final String text, final String first, final String then)
    {
        final int at = text.indexOf(first);
        assertTrue(first + " not found", at >= 0);
        assertTrue(then + " not found after " + first, text.indexOf(then, at + first.length()) >= 0);
    }

    /** Stands in for IOCipher, which a unit test cannot load: its steps in their order, and the thread it ran on. */
    private static final class StandInFiles implements ProfileStore.Files
    {
        private final List<String> steps;
        volatile Thread thread;
        boolean mounted = false;
        int mountsThatThrow = 0;
        boolean makingThrows = false;
        Error takeThrows = null;
        /** When set, the first mount says so and waits to be let go. */
        CountDownLatch inMount = null;
        CountDownLatch holdMount = null;

        StandInFiles(final List<String> steps)
        {
            this.steps = steps;
        }

        @Override
        public void take()
        {
            steps.add("take");
            thread = Thread.currentThread();
            if (takeThrows != null)
            {
                throw takeThrows;
            }
        }

        @Override
        public boolean isMounted()
        {
            return mounted;
        }

        @Override
        public void mount(@NonNull final String path, @NonNull final String key)
        {
            steps.add("mount " + path + " " + key);
            if (inMount != null)
            {
                inMount.countDown();
                try
                {
                    assertTrue(holdMount.await(30, TimeUnit.SECONDS));
                }
                catch (InterruptedException e)
                {
                    throw new IllegalStateException(e);
                }
            }
            if (mountsThatThrow > 0)
            {
                mountsThatThrow--;
                throw new IllegalArgumentException("Could not mount " + path);
            }
            mounted = true;
        }

        @Override
        public void createNewContainer(@NonNull final String path, @NonNull final String key)
        {
            steps.add("new " + path + " " + key);
            if (makingThrows)
            {
                throw new IllegalArgumentException("not made");
            }
        }

        @Override
        public void mount(@NonNull final String key)
        {
            steps.add("mount " + key);
            mounted = true;
        }
    }
}
