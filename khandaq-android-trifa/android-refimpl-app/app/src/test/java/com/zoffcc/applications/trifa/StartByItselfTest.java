package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.preference.PreferenceManager;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, sections 2, 6 and 8, commit 8): Khandaq starts by itself, with
 * no screen. The command of the receiver or of the first screen reaches the service (TrifaToxService.onStartCommand),
 * and the start takes the one start, opens the profile off the main thread, makes on the main thread what a running Tox
 * needs from the application's context, and runs the thread of the start with an instance of the main screen that is
 * never shown. Then what comes of it: Tox runs; a screen made meanwhile waits and takes over when it brings none; with
 * no screen and no person in, the process ends and the person is asked; under the PIN page the process stays until the
 * person leaves it; a core the rules of the identity refused goes on when the person opens Khandaq.
 *
 * <p>The core and the service are OneStartTest's stand-ins. The key of the profile is stood in (the Android Keystore
 * and SQLCipher are not here), and so are the two steps that need the app's own resources, which these tests do not
 * have: the channels of the notifications (ToxStart.makeFoldersAudioAndChannels, held in ToxStartTest) and the notice
 * that asks the person (StartNotice.show, held in the tests of the versions of Android).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        instrumentedPackages = {"com.zoffcc.applications.trifa.MainActivity",
                "com.zoffcc.applications.trifa.HelperToxNotification", "com.zoffcc.applications.trifa.ToxStart",
                "com.zoffcc.applications.trifa.StartNotice", "com.zoffcc.applications.trifa.DbSecretKeyStorage",
                "com.zoffcc.applications.nativeaudio"},
        shadows = {OneStartTest.Core.class, OneStartTest.Notice.class, StartByItselfTest.Keys.class,
                StartByItselfTest.Channels.class, StartByItselfTest.Asked.class})
public class StartByItselfTest
{
    private static final String KEY = "the database key of the profile";
    private static final String OURS = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4";
    private static final String THEIRS = "E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5";
    private static final String ANCHOR = "kq_own_tox_pubkey";
    private static final String BLOCKS = "kq_identity_block_count";
    private static final long WAIT_S = 20;

    /**
     * The start by itself empties the folder of temporary files (HelperGeneric.cleanup_temp_dirs): every static folder
     * of the app is one of this test's before any code of the app runs, and a delete anywhere else fails the test.
     */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private Application app;
    private SharedPreferences prefs;
    private ServiceController<OneStartTest.StandInService> service;
    private final AtomicInteger opens = new AtomicInteger();
    private volatile CountDownLatch openHeld = null;
    private final AtomicInteger exits = new AtomicInteger();
    private final List<String> lock = Collections.synchronizedList(new ArrayList<>());
    private ExecutorService person;

    private String keyBefore;
    private String userHashBefore;
    private ProfileStore.Opener openerBefore;
    private ProfileStore.Files filesStoreBefore;
    private StartWakeLock.Lock lockBefore;
    private Runnable exitBefore;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        keyBefore = MainActivity.PREF__DB_secrect_key;
        userHashBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
        openerBefore = ProfileStore.opener;
        filesStoreBefore = ProfileStore.files;
        lockBefore = StartWakeLock.lock;
        exitBefore = ToxStart.exit;
        clean();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        ProfileStore.opener = (path, key) -> {
            opens.incrementAndGet();
            final CountDownLatch held = openHeld;
            if (held != null)
            {
                assertTrue(held.await(WAIT_S, TimeUnit.SECONDS));
            }
            TrifaToxService.orma = new InMemoryOrma();
        };
        OneStartTest.standInStore();
        Keys.key = KEY;
        Keys.auto = null;
        StartWakeLock.lock = new StartWakeLock.Lock()
        {
            @Override
            public void hold(final Context context, final long ms)
            {
                lock.add("hold " + ms);
            }

            @Override
            public void release()
            {
                lock.add("release");
            }
        };
        ToxStart.exit = exits::incrementAndGet;
        person = Executors.newSingleThreadExecutor();
    }

    @After
    public void tearDown() throws Exception
    {
        final CountDownLatch held = openHeld;
        if (held != null)
        {
            held.countDown();
        }
        person.shutdownNow();
        Core.release();
        OneStartTest.StandInService.awaitAll();
        mainThreadRuns();
        if (service != null)
        {
            service.destroy();
        }
        clean();
        prefs.edit().clear().commit();
        MainActivity.PREF__DB_secrect_key = keyBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = userHashBefore;
        ProfileStore.opener = openerBefore;
        ProfileStore.files = filesStoreBefore;
        ProfileStore.appearance = null;
        ProfileStore.takeHandedOver();
        ProfileAppearance.close();
        StartWakeLock.lock = lockBefore;
        ToxStart.exit = exitBefore;
    }

    private static void clean() throws Exception
    {
        Core.reset();
        OneStartTest.StandInService.reset();
        OneStartTest.Notice.made.set(0);
        Channels.made.set(0);
        Asked.rows.clear();
        ToxStart.stopped();
        set(ToxStart.class, "aloneUnderWay", false);
        set(ToxStart.class, "aloneWhy", null);
        set(ToxStart.class, "aloneApp", null);
        set(ToxStart.class, "waiting", null);
        set(ToxStart.class, "natives", null);
        set(AppLockHelper.class, "started_count", 0);
        set(AppLockHelper.class, "process_unlocked", false);
        set(AppLockHelper.class, "was_backgrounded", false);
        StartWakeLock.release();
        MainActivity.tox_service_fg = null;
        MainActivity.identity_load_blocked = false;
        MainActivity.savedata_not_opened = false;
        MainActivity.context_s = null;
        MainActivity.main_handler_s = null;
        MainActivity.main_activity_s = null;
        TrifaToxService.is_tox_started = false;
        TrifaToxService.orma = null;
    }

    // ---- Tox runs ----

    /**
     * After a restart: one open of the profile, one core, the start taken, the phone kept awake, and no screen: the
     * instance of the native methods was made and never shown, the helpers have the application's context.
     */
    @Test
    public void a_restart_starts_tox_with_no_screen() throws Exception
    {
        profileInUse();
        ourSave(OURS);

        theSystemStartsTheService(ToxStart.Why.RESTART);
        assertNotNull("the service in the foreground",
                      shadowOf(service.get()).getLastForegroundNotification());
        awaitStarts(1);

        assertEquals("[running]", OneStartTest.StandInService.starts.toString());
        assertEquals("the database opened", 1, opens.get());
        assertEquals("the core asked", 1, Core.inits.get());
        assertTrue(ToxStart.started());
        assertEquals(KEY, MainActivity.PREF__DB_secrect_key);
        assertEquals("as the sign-in leaves it", KEY, TRIFAGlobals.PREF__DB_secrect_key__user_hash);
        assertEquals(app.getFilesDir().getAbsolutePath(), MainActivity.app_files_directory);
        assertEquals(1, Channels.made.get());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertFalse(MainActivity.identity_load_blocked);
        assertEquals(Collections.singletonList("hold " + StartWakeLock.HOLD_MS), lock);
        assertTrue("held until Tox is online", StartWakeLock.held());

        // No screen: the instance of the native methods is never attached, never main_activity_s, never started.
        final MainActivity natives = (MainActivity) get(ToxStart.class, "natives");
        assertNotNull(natives);
        assertNull("attached", natives.getBaseContext());
        assertNull(MainActivity.main_activity_s);
        assertSame(app, MainActivity.context_s);
        assertNotNull(MainActivity.main_handler_s);
        assertNull("a screen", shadowOf(app).getNextStartedActivity());
        assertTrue(Asked.rows.isEmpty());
        assertEquals(0, exits.get());
        // The open by itself is kept for the person's open, the sign-in page's: it takes it and opens nothing.
        final ProfileStore.Opened kept = (ProfileStore.Opened) get(ProfileStore.class, "openedAlone");
        assertNotNull("the open by itself is kept", kept);
        assertSame(kept, person.submit(() -> ProfileStore.open(app, KEY, true)).get(WAIT_S, TimeUnit.SECONDS));
        assertEquals("the database opened once", 1, opens.get());
        until("the start by itself is over", () -> Boolean.FALSE.equals(get(ToxStart.class, "aloneUnderWay")));
    }

    /**
     * A screen made while the start by itself opens the profile waits for it: it opens nothing, starts no service and
     * no core, and the sign-in's open takes what the start by itself opened.
     */
    @Test
    public void a_screen_made_meanwhile_waits_and_the_sign_in_takes_the_open() throws Exception
    {
        profileInUse();
        ourSave(OURS);
        openHeld = new CountDownLatch(1);

        theSystemStartsTheService(ToxStart.Why.UPDATE);
        until("the open under way", () -> opens.get() == 1);
        final MainActivity screen = Robolectric.buildActivity(MainActivity.class).get();
        screen.startTox(new Intent(screen, TrifaToxService.class));
        final Future<ProfileStore.Opened> signIn = person.submit(() -> ProfileStore.open(app, KEY, true));
        mainThreadRuns();
        assertSame("waits", screen, ((java.lang.ref.WeakReference<?>) get(ToxStart.class, "waiting")).get());
        openHeld.countDown();
        awaitStarts(1);

        assertEquals("[running]", OneStartTest.StandInService.starts.toString());
        assertEquals("the sign-in", KEY, signIn.get(WAIT_S, TimeUnit.SECONDS).key);
        assertEquals("the database opened", 1, opens.get());
        assertEquals(1, Core.inits.get());
        assertNull("the screen started the service", shadowOf(screen).getNextStartedService());
        until("the screen no longer waits", () -> get(ToxStart.class, "waiting") == null);
        // The screen made later, once Tox runs, starts nothing either.
        screen.startTox(new Intent(screen, TrifaToxService.class));
        mainThreadRuns();
        assertNull(shadowOf(screen).getNextStartedService());
        assertEquals(1, Core.inits.get());
    }

    /** The start is taken already, by a person's start or a command before: nothing opens, nothing starts. */
    @Test
    public void a_start_taken_already_is_not_taken_again() throws Exception
    {
        profileInUse();
        ourSave(OURS);
        assertTrue(ToxStart.claim());

        theSystemStartsTheService(ToxStart.Why.RESTART);
        settle();
        assertEquals(0, opens.get());
        assertEquals(0, Core.inits.get());
        assertTrue(lock.isEmpty());
        assertTrue(ToxStart.started());
        assertEquals(0, exits.get());
    }

    // ---- no Tox ----

    /**
     * No save that holds the profile: the start by itself counts nothing and leaves the rules to the person's start.
     * With no screen and no person in, the service goes, the person is asked, and the process ends.
     */
    @Test
    public void with_no_screen_a_start_that_brings_no_tox_ends_the_process_and_asks_the_person() throws Exception
    {
        profileInUse();

        theSystemStartsTheService(ToxStart.Why.RESTART);
        until("the process ends", () -> exits.get() == 1);

        assertEquals("the core asked", 0, Core.inits.get());
        assertEquals("counted", 0, prefs.getInt(BLOCKS, 0));
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertTrue(OneStartTest.StandInService.starts.isEmpty());
        assertEquals("asked to open Khandaq", Collections.singletonList(StartGate.Row.IDENTITY), Asked.rows);
        assertTrue(shadowOf(service.get()).isForegroundStopped());
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
        assertFalse("given back", ToxStart.started());
        assertEquals(Arrays.asList("hold " + StartWakeLock.HOLD_MS, "release"), lock);
        assertNull("a screen", shadowOf(app).getNextStartedActivity());
    }

    /** The screen that waits takes over: the person's start runs the rules of the identity, once. */
    @Test
    public void a_screen_that_waits_takes_over_when_no_tox_came() throws Exception
    {
        profileInUse();
        openHeld = new CountDownLatch(1);

        theSystemStartsTheService(ToxStart.Why.RESTART);
        until("the open under way", () -> opens.get() == 1);
        final MainActivity screen = Robolectric.buildActivity(MainActivity.class).get();
        screen.startTox(new Intent(screen, TrifaToxService.class));
        mainThreadRuns();
        openHeld.countDown();
        awaitStarts(1);

        assertEquals("[no Tox]", OneStartTest.StandInService.starts.toString());
        assertEquals("one start without the profile, the person's", 1, prefs.getInt(BLOCKS, 0));
        final Intent started = shadowOf(screen).getNextStartedService();
        assertNotNull("the screen's service", started);
        assertEquals(new ComponentName(screen, TrifaToxService.class), started.getComponent());
        assertTrue(ToxStart.started());
        assertEquals(0, exits.get());
        assertTrue(Asked.rows.isEmpty());
    }

    /**
     * Under the PIN page the process stays while the page is up; when the person leaves it without the PIN, the
     * process ends in the background. Once the person is in, leaving ends nothing.
     */
    @Test
    public void the_pin_page_keeps_the_process_until_the_person_leaves_it() throws Exception
    {
        profileInUse();
        set(AppLockHelper.class, "started_count", 1);

        theSystemStartsTheService(ToxStart.Why.UNDER_LOCK);
        until("no Tox came", () -> !ToxStart.started() && lock.contains("release"));
        settle();
        mainThreadRuns();
        assertEquals("the page went from under the fingers", 0, exits.get());
        assertTrue(shadowOf(service.get()).getLastForegroundNotification() != null
                   && !shadowOf(service.get()).isStoppedBySelf());

        set(AppLockHelper.class, "process_unlocked", true);
        ToxStart.screensGone(app);
        assertEquals("the person is in", 0, exits.get());

        // The person leaves the page without the PIN: Android stops it, and the lock's own callbacks count it out.
        set(AppLockHelper.class, "process_unlocked", false);
        AppLockHelper.register(app);
        final Activity page = Robolectric.buildActivity(Activity.class).get();
        ReflectionHelpers.callInstanceMethod(Application.class, app, "dispatchActivityStopped",
                                             ReflectionHelpers.ClassParameter.from(Activity.class, page));
        assertFalse("a screen of ours", AppLockHelper.screenOpen());
        assertEquals(1, exits.get());
        assertEquals(Collections.singletonList(StartGate.Row.IDENTITY), Asked.rows);
        assertTrue(shadowOf(service.get()).isStoppedBySelf());
    }

    /**
     * The person is in, the PIN typed, and no screen of ours is open when the start by itself brings no Tox: the
     * process stays and the person is not asked. The start is given back for the person's next screen.
     */
    @Test
    public void a_start_that_brings_no_tox_ends_nothing_once_the_person_is_in() throws Exception
    {
        profileInUse();
        set(AppLockHelper.class, "process_unlocked", true);

        theSystemStartsTheService(ToxStart.Why.UNDER_LOCK);
        until("no Tox came", () -> !ToxStart.started() && lock.contains("release"));
        settle();

        assertEquals("the person is in", 0, exits.get());
        assertTrue("asked", Asked.rows.isEmpty());
    }

    /** Leaving the app ends nothing when no start by itself came, or when it brought Tox. */
    @Test
    public void leaving_ends_nothing_without_a_start_by_itself_that_failed() throws Exception
    {
        ToxStart.screensGone(app);
        assertEquals(0, exits.get());

        profileInUse();
        ourSave(OURS);
        theSystemStartsTheService(ToxStart.Why.RESTART);
        awaitStarts(1);
        mainThreadRuns();
        ToxStart.screensGone(app);
        assertEquals(0, exits.get());
    }

    /**
     * A save of another identity: the rules refuse it and the core holds it. The person's start then goes on with that
     * core, as it did when it ran the rules itself, and the core is not asked again.
     */
    @Test
    public void a_core_the_rules_refused_goes_on_when_the_person_opens_khandaq() throws Exception
    {
        profileInUse();
        ourSave(THEIRS);
        openHeld = new CountDownLatch(1);

        theSystemStartsTheService(ToxStart.Why.RESTART);
        until("the open under way", () -> opens.get() == 1);
        final MainActivity screen = Robolectric.buildActivity(MainActivity.class).get();
        screen.startTox(new Intent(screen, TrifaToxService.class));
        mainThreadRuns();
        openHeld.countDown();
        awaitStarts(1);

        assertEquals("[running]", OneStartTest.StandInService.starts.toString());
        assertEquals("the core asked again", 1, Core.inits.get());
        assertTrue(MainActivity.identity_load_blocked);
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
        assertEquals(0, prefs.getInt(BLOCKS, 0));
        assertNull("a second service", shadowOf(screen).getNextStartedService());
        assertEquals(0, exits.get());
    }

    /** With no screen, a refused core ends the process as no Tox does. */
    @Test
    public void with_no_screen_a_refused_core_ends_the_process() throws Exception
    {
        profileInUse();
        ourSave(THEIRS);

        theSystemStartsTheService(ToxStart.Why.UPDATE);
        until("the process ends", () -> exits.get() == 1);
        assertEquals(1, Core.inits.get());
        assertEquals(Collections.singletonList(StartGate.Row.START), Asked.rows);
        assertTrue(OneStartTest.StandInService.starts.isEmpty());
    }

    /** The system refused the foreground (TrifaToxService.start_me): nothing opens and the start is given back. */
    @Test
    public void a_service_out_of_the_foreground_gives_the_start_back() throws Exception
    {
        profileInUse();
        ourSave(OURS);
        service = Robolectric.buildService(OneStartTest.StandInService.class, command(ToxStart.Why.RESTART)).create();

        ToxStart.alone(service.get(), command(ToxStart.Why.RESTART), false);
        mainThreadRuns();
        assertFalse(ToxStart.started());
        assertEquals(0, opens.get());
        assertEquals(1, exits.get());
        assertEquals(Collections.singletonList(StartGate.Row.START), Asked.rows);
        assertTrue("the wake lock was never held", lock.isEmpty());

        final String startMe = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/TrifaToxService.java"), "void start_me()"));
        assertTrue(startMe.contains("in_foreground=true;}catch(RuntimeExceptione){"));
        final String onStart = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(
                "src/main/java/com/zoffcc/applications/trifa/TrifaToxService.java"), "public int onStartCommand("));
        assertTrue("the start is told whether the service is in the foreground",
                   onStart.contains("ToxStart.alone(this,intent,in_foreground);"));
    }

    // ---- under the lock ----

    /** The first screen asks once until Tox runs, whatever the switch; a level 2 profile is never started by itself. */
    @Test
    public void under_the_lock_khandaq_starts_once_until_tox_runs() throws Exception
    {
        profileInUse();
        ourSave(OURS);
        prefs.edit().putBoolean(StartGate.PREF_SWITCH, false).commit();

        StartMainActivityWrapper.startUnderLock(app);
        final Intent asked = shadowOf(app).getNextStartedService();
        assertNotNull("not asked", asked);
        assertEquals(new ComponentName(app, TrifaToxService.class), asked.getComponent());
        assertEquals(ToxStart.ACTION_ALONE, asked.getAction());
        assertEquals(ToxStart.Why.UNDER_LOCK, ToxStart.why(asked));
        StartMainActivityWrapper.startUnderLock(app);
        assertNull("asked twice", shadowOf(app).getNextStartedService());

        StartGate.toxRuns(app);
        final File levelTwo = new File(AppLockHelper.vaultFile(app).getParentFile(), "key.bin");
        assertTrue(levelTwo.getParentFile().isDirectory() || levelTwo.getParentFile().mkdirs());
        Files.write(levelTwo.toPath(), new byte[1]);
        StartMainActivityWrapper.startUnderLock(app);
        assertNull("asked at level 2", shadowOf(app).getNextStartedService());
        assertTrue(levelTwo.delete());
        StartMainActivityWrapper.startUnderLock(app);
        assertNotNull("not asked after Tox ran", shadowOf(app).getNextStartedService());
        assertNull("a screen", shadowOf(app).getNextStartedActivity());
    }

    // ---- what the tests set up ----

    /** A profile in use, as a start leaves it: its database, the anchor of its identity, logged in. */
    private void profileInUse() throws Exception
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        prefs.edit().putString(ANCHOR, OURS).commit();
    }

    /** The save of the main space, as the stand-in core reads it: under the key of the profile, of {@code key}. */
    private void ourSave(final String key) throws Exception
    {
        Files.write(new File(app.getFilesDir(), "savedata.tox").toPath(),
                    (OneStartTest.Core.MAGIC + "\n" + MainActivity.savedata_passphrase_for(KEY) + "\n" + key
                     + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private Intent command(final ToxStart.Why why)
    {
        return new Intent(app, TrifaToxService.class).setAction(ToxStart.ACTION_ALONE)
                                                     .putExtra(ToxStart.EXTRA_WHY, why.name());
    }

    /** The system makes the service for the command of ask, and gives it the command, on the main thread. */
    private void theSystemStartsTheService(final ToxStart.Why why)
    {
        service = Robolectric.buildService(OneStartTest.StandInService.class, command(why)).create();
        service.startCommand(0, 1);
    }

    private void awaitStarts(final int n) throws InterruptedException
    {
        until("the start reached the service " + n + " times",
              () -> OneStartTest.StandInService.starts.size() >= n);
    }

    /** Runs the main thread, as the system does, until {@code held}. */
    private static void until(final String what, final BooleanSupplier held) throws InterruptedException
    {
        final long end = System.currentTimeMillis() + WAIT_S * 1000L;
        while (true)
        {
            mainThreadRuns();
            if (held.getAsBoolean())
            {
                return;
            }
            if (System.currentTimeMillis() > end)
            {
                fail("never: " + what);
            }
            Thread.sleep(20);
        }
    }

    private static void mainThreadRuns()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Long enough for a start that should not come to have come. */
    private static void settle() throws InterruptedException
    {
        for (int i = 0; i < 35; i++)
        {
            mainThreadRuns();
            Thread.sleep(20);
        }
    }

    private static Object get(final Class<?> type, final String name)
    {
        try
        {
            final Field f = type.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private static void set(final Class<?> type, final String name, final Object value) throws Exception
    {
        final Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }

    /** The core of OneStartTest, by a short name. */
    private static final class Core
    {
        static void reset()
        {
            OneStartTest.Core.reset();
        }

        static void release()
        {
            OneStartTest.Core.release();
        }

        static final AtomicInteger inits = OneStartTest.Core.inits;
    }

    /** The key of the profile, as the sign-in page reads it (CheckPasswordActivity.KeyRead). */
    @Implements(value = DbSecretKeyStorage.class, isInAndroidSdk = false)
    public static class Keys
    {
        static volatile String key;
        static volatile String auto;

        @Implementation
        protected static String resolveDbSecretKey(final Context context)
        {
            return key;
        }

        @Implementation
        protected static String loadAutoGeneratedKey(final Context context)
        {
            return auto;
        }
    }

    /**
     * The audio and the channels, whose names are among the app's resources. The folders it makes on a phone are the
     * test's already (OwnFolders), and stay so.
     */
    @Implements(value = ToxStart.class, isInAndroidSdk = false)
    public static class Channels
    {
        static final AtomicInteger made = new AtomicInteger();

        @Implementation
        protected static void makeFoldersAudioAndChannels(final Context context)
        {
            made.incrementAndGet();
        }
    }

    /** The notice that asks the person to open Khandaq, whose words are among the app's resources. */
    @Implements(value = StartNotice.class, isInAndroidSdk = false)
    public static class Asked
    {
        static final List<StartGate.Row> rows = Collections.synchronizedList(new ArrayList<>());

        @Implementation
        protected static void show(final Context context, final StartGate.Row row)
        {
            rows.add(row);
        }
    }
}
