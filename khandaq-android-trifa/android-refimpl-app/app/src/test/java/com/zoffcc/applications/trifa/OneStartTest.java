package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;
import androidx.work.Data;
import androidx.work.ForegroundUpdater;
import androidx.work.ListenableWorker;
import androidx.work.ProgressUpdater;
import androidx.work.WorkerFactory;
import androidx.work.WorkerParameters;
import androidx.work.impl.utils.taskexecutor.SerialExecutor;
import androidx.work.impl.utils.taskexecutor.TaskExecutor;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowActivity;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, sections 6, 8 and 11, commit 6): two starts that meet, the main screen
 * and the service or the 15-minute worker, a second start while the first is in init or before its service is up, and
 * a start after an init that failed. The worst a fault here could do is two cores at once, or the rules that guard the
 * identity run twice in one process, which counts a start without the profile twice; or a phone that stays offline
 * because something else counted as the start. So these say how many times the core is asked, and what the start
 * counted. And the open of the profile: two at once are one, and the main thread waits for no open of another thread.
 *
 * <p>The core is a stand-in for the native library ({@link Core}), as in IdentityRulesTest; it can hold an init until
 * the test lets it go. The service is the app's own, made by Robolectric as the system makes it, on the main thread,
 * with two steps stood in: the thread of Tox it would start ({@link StandInService}) and the words of its notification,
 * which are not among this test's resources ({@link Notice}). The start is the main screen's
 * (MainActivity.onCreateContinue): it asks whether it may start, then asks for the service, which comes when the main
 * thread gets to it, and runs the thread of the start, as it stands. What the screen asks is read as it stands too:
 * since commit 6 ToxStart.claim; before it, the flag the service set (TrifaToxService.TOX_SERVICE_STARTED). Log out, an
 * import and a crash give the start back the same way: ToxStart.stopped, before it the flag set to false. So the very
 * same tests run on both sides of commit 6, and five of them say what it changed: a service the system made no longer
 * keeps the screen from starting Tox; a second start before the service is up, or many at once, start one core; two
 * opens at once are one, and one with another key opens after the one under way.
 *
 * <p>Commit 8 (section 6): the start by itself opens the profile too, before any screen; the person's open with the
 * same key takes what it opened, under way or done, and a log out ends that.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class,
        instrumentedPackages = {"com.zoffcc.applications.trifa.MainActivity",
                "com.zoffcc.applications.trifa.HelperToxNotification"},
        shadows = {OneStartTest.Core.class, OneStartTest.Notice.class})
public class OneStartTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "the database key of the profile";
    private static final String OTHER_KEY = "the key of another start";
    private static final String OURS = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3";
    private static final String ANCHOR = "kq_own_tox_pubkey";
    private static final String BLOCKS = "kq_identity_block_count";
    private static final long WAIT_S = 20;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private Application app;
    private MainActivity natives;
    private SharedPreferences prefs;
    private ServiceController<StandInService> service;
    private String filesBefore;
    private String keyBefore;
    private String userHashBefore;
    private ProfileStore.Opener openerBefore;
    private ProfileStore.Files filesStoreBefore;

    @Before
    public void setUp() throws Exception
    {
        app = ApplicationProvider.getApplicationContext();
        filesBefore = MainActivity.app_files_directory;
        keyBefore = MainActivity.PREF__DB_secrect_key;
        userHashBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
        openerBefore = ProfileStore.opener;
        filesStoreBefore = ProfileStore.files;
        MainActivity.app_files_directory = folder.getRoot().getAbsolutePath();
        MainActivity.PREF__DB_secrect_key = KEY;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        clean();
        natives = Robolectric.buildActivity(MainActivity.class).get();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
    }

    @After
    public void tearDown() throws Exception
    {
        Core.release();
        StandInService.awaitAll();
        if (service != null)
        {
            service.destroy();
        }
        clean();
        prefs.edit().clear().commit();
        MainActivity.app_files_directory = filesBefore;
        MainActivity.PREF__DB_secrect_key = keyBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = userHashBefore;
        ProfileStore.opener = openerBefore;
        ProfileStore.files = filesStoreBefore;
        ProfileStore.appearance = null;
        ProfileStore.takeHandedOver();
        ProfileAppearance.close();
    }

    private static void clean() throws Exception
    {
        Core.reset();
        StandInService.reset();
        Notice.made.set(0);
        giveBack();
        MainActivity.tox_service_fg = null;
        MainActivity.identity_load_blocked = false;
        MainActivity.savedata_not_opened = false;
        TrifaToxService.is_tox_started = false;
        TrifaToxService.orma = null;
    }

    // ---- the main screen and the service ----

    @Test
    public void the_service_alone_starts_no_core() throws Exception
    {
        ourSave();
        theSystemMakesTheService();

        settle();
        assertEquals("the core was asked", 0, Core.inits.get());
        assertEquals("the thread of Tox began", 0, StandInService.starts.size());
    }

    /**
     * A command to a service that runs (the main screen's to the one the system made, the QA receiver's) does nothing
     * twice: one notification, no receiver, no thread of Tox, and the worker is the application's.
     */
    @Test
    public void a_second_command_to_the_running_service_doubles_nothing() throws Exception
    {
        theSystemMakesTheService();
        final TrifaToxService made = MainActivity.tox_service_fg;
        assertNotNull(made);
        final int receivers = receivers();
        command();
        command();
        settle();
        assertSame("the service made again", made, MainActivity.tox_service_fg);
        assertEquals("notifications", 1, Notice.made.get());
        assertEquals("receivers", receivers, receivers());
        assertEquals("the thread of Tox", 0, StandInService.starts.size());
        assertEquals(0, Core.inits.get());

        final String command = bare(body(read(JAVA + "TrifaToxService.java"),
                                         "public int onStartCommand(Intent intent, int flags, int startId)"));
        for (final String twice : new String[]{"start_me(", "startForeground(", "tox_notification_setup(",
                "registerReceiver(", "WorkManager", "NetworkKeepAliveWorker", "tox_thread_start", "newThread("})
        {
            assertFalse("onStartCommand: " + twice, command.contains(twice));
        }
        assertEquals("the worker", "[MainApplication.java]", callers("NetworkKeepAliveWorker.schedule(").toString());
    }

    /**
     * A service that the system made by itself, in a new process with no screen (after a kill, seen on 08.12 and in
     * the window of commit 4), counted as the start of Tox before commit 6, and the screen never started it. Now the
     * screen starts it, and its command to that service makes nothing twice.
     */
    @Test
    public void a_service_the_system_made_does_not_keep_the_screen_from_starting() throws Exception
    {
        ourSave();
        theSystemMakesTheService();
        final TrifaToxService made = MainActivity.tox_service_fg;
        final int receivers = receivers();

        assertTrue("the screen may not start Tox", screenStarts());
        mainThreadRuns();
        StandInService.await(1);
        settle();
        assertEquals(1, Core.inits.get());
        assertEquals("[running]", StandInService.starts.toString());
        assertTrue(TrifaToxService.is_tox_started);
        assertEquals("commands", 2, StandInService.commands.get());
        assertSame(made, MainActivity.tox_service_fg);
        assertEquals("notifications", 1, Notice.made.get());
        assertEquals("receivers", receivers, receivers());
    }

    @Test
    public void a_second_start_while_the_first_is_in_init_asks_the_core_nothing() throws Exception
    {
        ourSave();
        Core.hold();

        assertTrue(screenStarts());
        mainThreadRuns();
        Core.awaitEntered();
        // The person opens the app again, or the screen is made again, while the core is still in init.
        assertFalse("a second start", screenStarts());
        assertFalse("a third start", screenStarts());
        mainThreadRuns();
        Core.release();

        StandInService.await(1);
        settle();
        assertEquals("the core asked twice", 1, Core.inits.get());
        assertEquals("[running]", StandInService.starts.toString());
    }

    /**
     * The service the first start asked for comes when the main thread gets to it; before commit 6 the start counted
     * only then, so a second start before it began a second thread of the start, and both asked the core.
     */
    @Test
    public void a_second_start_before_the_service_is_up_asks_the_core_nothing() throws Exception
    {
        ourSave();
        Core.hold();

        assertTrue(screenStarts());
        screenStarts();
        mainThreadRuns();
        Core.awaitEntered();
        settle();
        Core.release();

        StandInService.await(1);
        settle();
        assertEquals("the core asked twice", 1, Core.inits.get());
        assertEquals("[running]", StandInService.starts.toString());
    }

    @Test
    public void many_starts_at_once_give_one_core() throws Exception
    {
        final ExecutorService callers = Executors.newFixedThreadPool(8);
        try
        {
            final CountDownLatch go = new CountDownLatch(1);
            final AtomicInteger may = new AtomicInteger();
            final List<Future<?>> asked = new ArrayList<>();
            for (int i = 0; i < 8; i++)
            {
                asked.add(callers.submit(() -> {
                    assertTrue(go.await(WAIT_S, TimeUnit.SECONDS));
                    if (mayStart())
                    {
                        may.incrementAndGet();
                    }
                    return null;
                }));
            }
            go.countDown();
            for (final Future<?> f : asked)
            {
                f.get(WAIT_S, TimeUnit.SECONDS);
            }
            assertEquals("callers that may start", 1, may.get());
        }
        finally
        {
            callers.shutdownNow();
        }
    }

    /**
     * The init that brings no Tox ends the process (TrifaToxService.tox_thread_start_fg, with its rules for the save),
     * so the person's next start is a fresh one. A start that comes meanwhile must not run the rules a second time: it
     * would count one more start without the profile, and from the tenth on the next start stops on the page of a
     * profile that does not open.
     */
    @Test
    public void a_start_after_an_init_that_failed_asks_the_core_nothing_and_counts_nothing() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();

        assertTrue(screenStarts());
        mainThreadRuns();
        StandInService.await(1);
        assertEquals("[no Tox]", StandInService.starts.toString());
        assertEquals("one start without the profile", 1, prefs.getInt(BLOCKS, 0));
        assertTrue(MainActivity.identity_load_blocked);

        assertFalse("a start after the failure", screenStarts());
        mainThreadRuns();
        settle();
        assertEquals("[no Tox]", StandInService.starts.toString());
        assertEquals("counted again", 1, prefs.getInt(BLOCKS, 0));
        assertEquals("the core asked", 0, Core.inits.get());
        assertEquals(OURS, prefs.getString(ANCHOR, ""));
    }

    @Test
    public void a_save_no_key_opens_is_tried_once_in_a_process() throws Exception
    {
        prefs.edit().putString(ANCHOR, OURS).commit();
        Files.write(new File(folder.getRoot(), "savedata.tox").toPath(),
                    (Core.MAGIC + "\nnot a passphrase of this phone\n" + OURS + "\n").getBytes(StandardCharsets.UTF_8));

        assertTrue(screenStarts());
        mainThreadRuns();
        StandInService.await(1);
        final int tries = Core.inits.get();
        assertTrue("the core was asked", tries >= 1);
        assertTrue(MainActivity.savedata_not_opened);

        assertFalse(screenStarts());
        mainThreadRuns();
        settle();
        assertEquals("the keys tried again", tries, Core.inits.get());
        assertEquals("[no Tox]", StandInService.starts.toString());
    }

    @Test
    public void after_log_out_an_import_or_a_crash_the_next_start_starts_again() throws Exception
    {
        ourSave();
        assertTrue(screenStarts());
        mainThreadRuns();
        StandInService.await(1);

        // Each of them waits for Tox to be down, and then gives the start back.
        TrifaToxService.is_tox_started = false;
        giveBack();

        assertTrue("no start after it", screenStarts());
        mainThreadRuns();
        StandInService.await(2);
        assertEquals(2, Core.inits.get());
        assertEquals("[running, running]", StandInService.starts.toString());
    }

    // ---- the main screen and the worker ----

    @Test
    public void the_worker_starts_no_core_with_tox_off_nor_beside_a_start() throws Exception
    {
        ourSave();
        assertEquals(ListenableWorker.Result.success(), worker().doWork());
        mainThreadRuns();
        settle();
        assertEquals(0, Core.inits.get());
        assertEquals(0, StandInService.starts.size());
        assertNull("the worker made the service", MainActivity.tox_service_fg);

        Core.hold();
        assertTrue(screenStarts());
        mainThreadRuns();
        Core.awaitEntered();
        worker().doWork();
        mainThreadRuns();
        Core.release();
        StandInService.await(1);
        settle();
        mainThreadRuns();
        assertEquals("the core asked twice", 1, Core.inits.get());
        assertEquals("[running]", StandInService.starts.toString());
    }

    // ---- the open of the profile ----

    /** Before commit 6 the second open opened the database again and took the connection from the first. */
    @Test
    public void two_opens_at_once_are_one() throws Exception
    {
        final CountDownLatch inOpen = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            opens.incrementAndGet();
            inOpen.countDown();
            assertTrue(letGo.await(WAIT_S, TimeUnit.SECONDS));
        };
        standInStore();
        final ExecutorService two = Executors.newFixedThreadPool(2);
        try
        {
            final Future<ProfileStore.Opened> first = two.submit(() -> ProfileStore.open(app, KEY, true));
            assertTrue(inOpen.await(WAIT_S, TimeUnit.SECONDS));
            final Future<ProfileStore.Opened> second = two.submit(() -> ProfileStore.open(app, KEY, true));
            Thread.sleep(300);
            letGo.countDown();
            final ProfileStore.Opened a = first.get(WAIT_S, TimeUnit.SECONDS);
            final ProfileStore.Opened b = second.get(WAIT_S, TimeUnit.SECONDS);
            assertEquals("the database opened", 1, opens.get());
            assertSame(a, b);
        }
        finally
        {
            letGo.countDown();
            stop(two);
        }
    }

    /**
     * An open with another key does not take what the one under way found: it opens after it, never beside it. One with
     * the same key takes it, whichever kind of start each is: before commit 8 one for the other kind opened after it.
     */
    @Test
    public void an_open_with_another_key_opens_after_the_one_under_way() throws Exception
    {
        final CountDownLatch inOpen = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final List<String> keys = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger inside = new AtomicInteger();
        final AtomicInteger most = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            most.accumulateAndGet(inside.incrementAndGet(), Math::max);
            keys.add(key);
            if (keys.size() == 1)
            {
                inOpen.countDown();
                assertTrue(letGo.await(WAIT_S, TimeUnit.SECONDS));
            }
            inside.decrementAndGet();
        };
        standInStore();
        final ExecutorService three = Executors.newFixedThreadPool(3);
        try
        {
            final Future<ProfileStore.Opened> first = three.submit(() -> ProfileStore.open(app, KEY, true));
            assertTrue(inOpen.await(WAIT_S, TimeUnit.SECONDS));
            final Future<ProfileStore.Opened> other = three.submit(() -> ProfileStore.open(app, OTHER_KEY, true));
            final Future<ProfileStore.Opened> byItself = three.submit(() -> ProfileStore.open(app, KEY, false));
            Thread.sleep(300);
            letGo.countDown();
            assertEquals(KEY, first.get(WAIT_S, TimeUnit.SECONDS).key);
            assertEquals(OTHER_KEY, other.get(WAIT_S, TimeUnit.SECONDS).key);
            assertSame("the same key by itself", first.get(), byItself.get(WAIT_S, TimeUnit.SECONDS));
            assertEquals("opens", Arrays.asList(KEY, OTHER_KEY), keys);
            assertEquals("opens at once", 1, most.get());
        }
        finally
        {
            letGo.countDown();
            stop(three);
        }
    }

    /**
     * The start by itself opened the profile before the person signed in: their open with its key takes it while the
     * database is open. Their own open of the database after it, another key, the database closed or a log out
     * (ToxStart.stopped) open again.
     */
    @Test
    public void the_open_by_itself_is_taken_by_the_person_while_it_stands() throws Exception
    {
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            opens.incrementAndGet();
            TrifaToxService.orma = new com.zoffcc.applications.sorm.InMemoryOrma();
        };
        standInStore();
        final ExecutorService other = Executors.newSingleThreadExecutor();
        try
        {
            final ProfileStore.Opened alone = open(other, KEY, false);
            assertSame(alone, open(other, KEY, true));
            assertEquals("the database opened", 1, opens.get());
            assertNotSame(alone, open(other, OTHER_KEY, true));
            assertEquals(2, opens.get());
            open(other, KEY, true);
            assertEquals("after the person's own open", 3, opens.get());

            final ProfileStore.Opened again = open(other, KEY, false);
            TrifaToxService.orma = null;
            assertNotSame("the database closed", again, open(other, KEY, true));
            assertEquals(5, opens.get());

            final ProfileStore.Opened before = open(other, KEY, false);
            giveBack();
            assertNotSame("after a log out", before, open(other, KEY, true));
            assertEquals(7, opens.get());
        }
        finally
        {
            stop(other);
        }
    }

    private ProfileStore.Opened open(final ExecutorService thread, final String key, final boolean byPerson)
        throws Exception
    {
        return thread.submit(() -> ProfileStore.open(app, key, byPerson)).get(WAIT_S, TimeUnit.SECONDS);
    }

    @Test
    public void an_open_that_failed_is_not_kept() throws Exception
    {
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            if (opens.incrementAndGet() == 1)
            {
                throw new IllegalStateException("file is not a database");
            }
        };
        standInStore();
        try
        {
            ProfileStore.open(app, KEY, true);
            fail("the first open");
        }
        catch (IllegalStateException expected)
        {
            assertEquals("file is not a database", expected.getMessage());
        }
        assertNotNull(ProfileStore.open(app, KEY, true));
        assertEquals("the second open opened", 2, opens.get());
    }

    /** One that came while an open failed does not take its failure for its own: it opens itself. */
    @Test
    public void an_open_waiting_for_one_that_failed_opens_itself() throws Exception
    {
        final CountDownLatch inOpen = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            if (opens.incrementAndGet() == 1)
            {
                inOpen.countDown();
                assertTrue(letGo.await(WAIT_S, TimeUnit.SECONDS));
                throw new IllegalStateException("file is not a database");
            }
        };
        standInStore();
        final ExecutorService two = Executors.newFixedThreadPool(2);
        try
        {
            final Future<ProfileStore.Opened> first = two.submit(() -> ProfileStore.open(app, KEY, true));
            assertTrue(inOpen.await(WAIT_S, TimeUnit.SECONDS));
            final Future<ProfileStore.Opened> second = two.submit(() -> ProfileStore.open(app, KEY, true));
            Thread.sleep(300);
            letGo.countDown();
            try
            {
                first.get(WAIT_S, TimeUnit.SECONDS);
                fail("the first open");
            }
            catch (java.util.concurrent.ExecutionException expected)
            {
                assertEquals("file is not a database", expected.getCause().getMessage());
            }
            assertNotNull(second.get(WAIT_S, TimeUnit.SECONDS));
            assertEquals("opens", 2, opens.get());
        }
        finally
        {
            letGo.countDown();
            stop(two);
        }
    }

    @Test
    public void an_open_after_the_one_before_ended_opens_again() throws Exception
    {
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> opens.incrementAndGet();
        standInStore();
        final ProfileStore.Opened a = ProfileStore.open(app, KEY, true);
        final ProfileStore.Opened b = ProfileStore.open(app, KEY, true);
        assertEquals(2, opens.get());
        assertNotSame(a, b);
    }

    /**
     * The main thread waits for no open of another thread: an ANR comes after 5 s, and an open with its migrations can
     * take that long. Neither caller is the main thread (MainActivity.onCreate's thread, the sign-in page's kq-open);
     * before commit 6 one there would have opened by itself, for as long as its own open; now it is refused at once.
     */
    @Test
    public void the_main_thread_does_not_wait_for_an_open_of_another_thread() throws Exception
    {
        assertSame("this test runs on the main thread", Looper.getMainLooper().getThread(), Thread.currentThread());
        final CountDownLatch inOpen = new CountDownLatch(1);
        final CountDownLatch letGo = new CountDownLatch(1);
        final AtomicInteger opens = new AtomicInteger();
        ProfileStore.opener = (path, key) -> {
            if (opens.incrementAndGet() == 1)
            {
                inOpen.countDown();
                assertTrue(letGo.await(WAIT_S, TimeUnit.SECONDS));
            }
        };
        standInStore();
        final ExecutorService other = Executors.newSingleThreadExecutor();
        try
        {
            final Future<ProfileStore.Opened> first = other.submit(() -> ProfileStore.open(app, KEY, true));
            assertTrue(inOpen.await(WAIT_S, TimeUnit.SECONDS));
            final long began = System.nanoTime();
            try
            {
                ProfileStore.open(app, KEY, true);
            }
            catch (IllegalStateException refused)
            {
                assertEquals("the profile is opening on another thread", refused.getMessage());
            }
            final long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);
            assertTrue("the main thread waited " + waited + " ms", waited < 2000);
            letGo.countDown();
            assertNotNull(first.get(WAIT_S, TimeUnit.SECONDS));
        }
        finally
        {
            letGo.countDown();
            stop(other);
        }
    }

    // ---- what the screen does, as it stands ----

    /**
     * The main screen's start (MainActivity.onCreateContinue): whether it may, then the service, which comes when the
     * main thread gets to it, and the thread of the start (MainActivity.tox_thread_start), with itself as the context
     * and as natives, as the screen passes them.
     */
    private boolean screenStarts()
    {
        if (!mayStart())
        {
            return false;
        }
        new Handler(Looper.getMainLooper()).post(this::command);
        MainActivity.tox_thread_start(app, natives);
        return true;
    }

    /** What the screen asks first: ToxStart.claim since commit 6; before it, whether the service had set its flag. */
    private static boolean mayStart()
    {
        final Method claim = method("claim");
        if (claim != null)
        {
            return (Boolean) invoke(claim);
        }
        return !oldFlag();
    }

    /** What Log out, an import and a crash do once Tox is down: ToxStart.stopped; before commit 6 the flag to false. */
    private static void giveBack() throws Exception
    {
        final Method stopped = method("stopped");
        if (stopped != null)
        {
            invoke(stopped);
            return;
        }
        flagField().setBoolean(null, false);
    }

    @Nullable
    private static Method method(final String name)
    {
        try
        {
            final Method m = ToxStart.class.getDeclaredMethod(name);
            m.setAccessible(true);
            return m;
        }
        catch (NoSuchMethodException e)
        {
            return null;
        }
    }

    private static Object invoke(final Method m)
    {
        try
        {
            return m.invoke(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private static boolean oldFlag()
    {
        try
        {
            return flagField().getBoolean(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new IllegalStateException(e);
        }
    }

    private static Field flagField() throws NoSuchFieldException
    {
        final Field f = TrifaToxService.class.getDeclaredField("TOX_SERVICE_STARTED");
        f.setAccessible(true);
        return f;
    }

    /** The system on the main thread: the service made once, and a command to it each time it is asked. */
    private void command()
    {
        if (service == null)
        {
            service = Robolectric.buildService(StandInService.class).create();
        }
        service.startCommand(0, StandInService.commands.incrementAndGet());
    }

    /** A start of the service with no screen: what the system does after the process it ran in was killed. */
    private void theSystemMakesTheService()
    {
        command();
    }

    /** The main thread gets to what waits for it: the service a start asked for. */
    private static void mainThreadRuns()
    {
        shadowOf(Looper.getMainLooper()).idle();
    }

    private int receivers()
    {
        return shadowOf(app).getRegisteredReceivers().size();
    }

    /** The files of the app's code that call {@code call}. */
    private static TreeSet<String> callers(final String call)
    {
        final File dir = new File(new File(JAVA).isDirectory() ? JAVA : "app/" + JAVA);
        final File[] files = dir.listFiles((d, name) -> name.endsWith(".java"));
        assertNotNull(dir.getAbsolutePath(), files);
        final TreeSet<String> found = new TreeSet<>();
        for (final File f : files)
        {
            if (bare(read(JAVA + f.getName())).contains(call))
            {
                found.add(f.getName());
            }
        }
        return found;
    }

    private NetworkKeepAliveWorker worker()
    {
        final Executor now = Runnable::run;
        final TaskExecutor tasks = new TaskExecutor()
        {
            @NonNull
            @Override
            public Executor getMainThreadExecutor()
            {
                return now;
            }

            @NonNull
            @Override
            public SerialExecutor getSerialTaskExecutor()
            {
                throw new UnsupportedOperationException("not for this worker");
            }
        };
        final ProgressUpdater progress = (context, id, data) -> {
            throw new UnsupportedOperationException("not for this worker");
        };
        final ForegroundUpdater foreground = (context, id, info) -> {
            throw new UnsupportedOperationException("not for this worker");
        };
        return new NetworkKeepAliveWorker(app, new WorkerParameters(UUID.randomUUID(), Data.EMPTY,
                                                                     Collections.emptyList(),
                                                                     new WorkerParameters.RuntimeExtras(), 0, 0, now,
                                                                     tasks, WorkerFactory.getDefaultWorkerFactory(),
                                                                     progress, foreground));
    }

    private void ourSave() throws IOException
    {
        Files.write(new File(folder.getRoot(), "savedata.tox").toPath(),
                    (Core.MAGIC + "\n" + MainActivity.savedata_passphrase_for(KEY) + "\n" + OURS + "\n").getBytes(
                            StandardCharsets.UTF_8));
    }

    static void standInStore()
    {
        ProfileStore.appearance = new ProfileAppearance.Store()
        {
            @Nullable
            @Override
            public String read()
            {
                return null;
            }

            @Override
            public void write(@NonNull final String json)
            {
            }
        };
        ProfileStore.files = new ProfileStore.Files()
        {
            private volatile boolean mounted = false;

            @Override
            public void take()
            {
            }

            @Override
            public boolean isMounted()
            {
                return mounted;
            }

            @Override
            public void mount(@NonNull final String path, @NonNull final String key)
            {
                mounted = true;
            }

            @Override
            public void createNewContainer(@NonNull final String path, @NonNull final String key)
            {
            }

            @Override
            public void mount(@NonNull final String key)
            {
                mounted = true;
            }
        };
    }

    /** The threads of a test end with it: an open still under way would meet the next test's. */
    private static void stop(final ExecutorService threads) throws InterruptedException
    {
        threads.shutdown();
        assertTrue("an open did not end", threads.awaitTermination(WAIT_S, TimeUnit.SECONDS));
    }

    /** Long enough for a start that should not come to have come, on a thread of its own. */
    private static void settle() throws InterruptedException
    {
        Thread.sleep(700);
    }

    /** The app's service with the thread of Tox stood in: it notes whether the start brought up a Tox. */
    public static class StandInService extends TrifaToxService
    {
        static final List<String> starts = Collections.synchronizedList(new ArrayList<>());
        static final AtomicInteger commands = new AtomicInteger();
        private static final Object LOCK = new Object();

        static void reset()
        {
            starts.clear();
            commands.set(0);
        }

        @Override
        void tox_thread_start_fg()
        {
            if (MainActivity.get_my_toxid() != null)
            {
                TrifaToxService.is_tox_started = true;
                starts.add("running");
            }
            else
            {
                // The real one sets the save aside or keeps it, says so, and ends the process.
                starts.add("no Tox");
            }
            synchronized (LOCK)
            {
                LOCK.notifyAll();
            }
        }

        /** Waits until the thread of the start reached the service {@code n} times. */
        static void await(final int n) throws InterruptedException
        {
            final long end = System.currentTimeMillis() + WAIT_S * 1000;
            synchronized (LOCK)
            {
                while (starts.size() < n)
                {
                    final long left = end - System.currentTimeMillis();
                    if (left <= 0)
                    {
                        fail("the start reached the service " + starts.size() + " times, not " + n);
                    }
                    LOCK.wait(left);
                }
            }
        }

        /** Gives a start under way the time to reach the service, so that it ends before the next test. */
        static void awaitAll() throws InterruptedException
        {
            Thread.sleep(200);
        }
    }

    /** The notification of the service (TrifaToxService.start_me), counted; its words are not among these resources. */
    @Implements(value = HelperToxNotification.class, isInAndroidSdk = false)
    public static class Notice
    {
        static final AtomicInteger made = new AtomicInteger();

        @Implementation
        protected static Notification tox_notification_setup(final Context c, final NotificationManager nmn2)
        {
            made.incrementAndGet();
            return new Notification.Builder(c, "kq-one-start").setSmallIcon(android.R.drawable.stat_notify_sync)
                                                             .build();
        }
    }

    /**
     * The native methods the start calls, on the main screen's class, as IdentityRulesTest's stand-in does them: a save
     * opens with the passphrase it was written under and gives its key; no save gives a new key pair; a save the
     * passphrase does not open gives no Tox. An init can be held until the test lets it go.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Core extends ShadowActivity
    {
        static final String MAGIC = "a save of the stand-in core";
        static final AtomicInteger inits = new AtomicInteger();
        private static volatile String loaded;
        private static volatile CountDownLatch entered = new CountDownLatch(1);
        private static volatile CountDownLatch held = null;

        static void reset()
        {
            inits.set(0);
            loaded = null;
            entered = new CountDownLatch(1);
            held = null;
        }

        static void hold()
        {
            held = new CountDownLatch(1);
        }

        static void release()
        {
            final CountDownLatch h = held;
            if (h != null)
            {
                h.countDown();
            }
        }

        static void awaitEntered() throws InterruptedException
        {
            assertTrue("the core was not asked", entered.await(WAIT_S, TimeUnit.SECONDS));
        }

        @Implementation
        protected void init(String data_dir, int udp_enabled, int local_discovery_enabled, int orbot_enabled,
                            String orbot_host, long orbot_port, String tox_encrypt_passphrase_hash, int enable_ipv6,
                            int force_udp_only_mode, int ngc_video_bitrate, int max_quantizer, int ngc_audio_bitrate,
                            int ngc_audio_sampling_rate, int ngc_audio_channel_count)
        {
            inits.incrementAndGet();
            entered.countDown();
            final CountDownLatch h = held;
            if (h != null)
            {
                try
                {
                    h.await(WAIT_S, TimeUnit.SECONDS);
                }
                catch (InterruptedException e)
                {
                    Thread.currentThread().interrupt();
                }
            }
            final File save = new File(data_dir, "savedata.tox");
            if (!save.isFile() || save.length() == 0)
            {
                loaded = String.format(Locale.ROOT, "%064X", inits.get());
                return;
            }
            final String[] lines;
            try
            {
                lines = new String(Files.readAllBytes(save.toPath()), StandardCharsets.UTF_8).split("\n");
            }
            catch (IOException e)
            {
                throw new IllegalStateException(e);
            }
            loaded = (lines.length >= 3 && lines[0].equals(MAGIC) && lines[1].equals(tox_encrypt_passphrase_hash))
                     ? lines[2] : null;
        }

        @Implementation
        protected static String get_my_toxid()
        {
            final String key = loaded;
            return (key == null) ? null : (key + "0102030405AB");
        }

        @Implementation
        protected static void update_savedata_file(String tox_encrypt_passphrase_hash)
        {
        }

        @Implementation
        protected int tox_callback_friend_lossless_packet_per_pktid(int pktid)
        {
            return 0;
        }
    }
}
