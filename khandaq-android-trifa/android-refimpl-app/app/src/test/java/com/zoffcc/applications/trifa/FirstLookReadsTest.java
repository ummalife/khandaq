package com.zoffcc.applications.trifa;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 17.12.2026, the emulator walk 9): two stops of the main thread at a first look. The first circle
 * shown registered the Battery Saver receiver there (CirclePlayback.watchPower, in a stop of 514 ms opening a chat
 * with a circle); the first file sent to a person read the chat's auto-delete timer in the database there
 * (AutoDeleteBook.DatabaseStore.timer, 337 ms), as the first look of the chat's header does. Both go off it now.
 * The walk 10 caught a third: the first QR code made zxing ready on the main thread (AirQrView.encode, 316 ms).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FirstLookReadsTest
{
    private static final String WITH_TIMER = "A7".repeat(32);
    private static final String WITHOUT = "B8".repeat(32);

    /** Counts the reads of the options table on the main thread. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<String> onMain = new CopyOnWriteArrayList<>();

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            if (Thread.currentThread() == Looper.getMainLooper().getThread())
            {
                onMain.add("g_opts");
            }
            return super.selectFromTRIFADatabaseGlobalsNew();
        }
    }

    /** Where and how a receiver was registered. */
    private static final class Registering extends ContextWrapper
    {
        final List<Thread> threads = new CopyOnWriteArrayList<>();
        final List<String> actions = new CopyOnWriteArrayList<>();

        Registering(final Context base)
        {
            super(base);
        }

        @Override
        public Context getApplicationContext()
        {
            return this;
        }

        private Intent note(final IntentFilter filter)
        {
            threads.add(Thread.currentThread());
            actions.add(filter.getAction(0));
            return null;
        }

        @Override
        public Intent registerReceiver(final BroadcastReceiver receiver, final IntentFilter filter)
        {
            return note(filter);
        }

        @Override
        public Intent registerReceiver(final BroadcastReceiver receiver, final IntentFilter filter, final int flags)
        {
            return note(filter);
        }

        @Override
        public Intent registerReceiver(final BroadcastReceiver receiver, final IntentFilter filter,
                                       final String permission, final Handler scheduler)
        {
            return note(filter);
        }

        @Override
        public Intent registerReceiver(final BroadcastReceiver receiver, final IntentFilter filter,
                                       final String permission, final Handler scheduler, final int flags)
        {
            return note(filter);
        }
    }

    private OrmaDatabase ormaBefore;
    private boolean watchedBefore;

    @Before
    public void open() throws Exception
    {
        ormaBefore = TrifaToxService.orma;
        watchedBefore = powerWatched().getBoolean(null);
    }

    @After
    public void close() throws Exception
    {
        TrifaToxService.orma = ormaBefore;
        powerWatched().setBoolean(null, watchedBefore);
    }

    @Test
    public void the_battery_saver_receiver_is_registered_once_and_off_the_main_thread() throws Exception
    {
        powerWatched().setBoolean(null, false);
        final Registering context = new Registering(RuntimeEnvironment.getApplication());
        final Method watch = CirclePlayback.class.getDeclaredMethod("watchPower", Context.class);
        watch.setAccessible(true);
        // The first circle shown, then another.
        watch.invoke(null, context);
        watch.invoke(null, context);
        final Field open = CirclePlayback.class.getDeclaredField("OPEN");
        open.setAccessible(true);
        ((ExecutorService) open.get(null)).submit(() -> {
        }).get(10, TimeUnit.SECONDS);

        assertEquals("registered once a process", 1, context.threads.size());
        assertNotSame("not on the main thread", Looper.getMainLooper().getThread(), context.threads.get(0));
        assertEquals(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, context.actions.get(0));
    }

    @Test
    public void the_timers_of_chats_with_people_are_read_at_the_start_off_the_main_thread() throws Exception
    {
        final AskedOrma db = new AskedOrma();
        TrifaToxService.orma = db;
        final FriendList one = new FriendList();
        one.tox_public_key_string = WITH_TIMER;
        db.insertIntoFriendList(one);
        final FriendList two = new FriendList();
        two.tox_public_key_string = WITHOUT;
        db.insertIntoFriendList(two);
        final TRIFADatabaseGlobalsNew kept = new TRIFADatabaseGlobalsNew();
        kept.key = AutoDeleteBook.timerKey(AutoDeleteBook.personChat(WITH_TIMER));
        kept.value = "v1 86400";
        db.insertIntoTRIFADatabaseGlobalsNew(kept);

        // Read cold on the main thread, as before: the options table asked there.
        final AutoDeleteBook.DatabaseStore cold = new AutoDeleteBook.DatabaseStore();
        assertEquals("v1 86400", cold.timer(AutoDeleteBook.personChat(WITH_TIMER)));
        assertTrue(db.onMain.size() > 0);
        db.onMain.clear();

        // Warmed at the start, on its own thread: nothing asked on the main thread after.
        final AutoDeleteBook.DatabaseStore warm = new AutoDeleteBook.DatabaseStore();
        final AtomicReference<Throwable> failed = new AtomicReference<>();
        final Thread start = new Thread(() -> {
            try
            {
                warm.warmPersonTimers();
            }
            catch (Throwable e)
            {
                failed.set(e);
            }
        }, "test-auto-delete-start");
        start.start();
        start.join(20_000L);
        assertNull(failed.get());
        assertEquals("v1 86400", warm.timer(AutoDeleteBook.personChat(WITH_TIMER)));
        assertNull(warm.timer(AutoDeleteBook.personChat(WITHOUT)));
        assertNull(warm.timer(AutoDeleteBook.personChat(WITHOUT.toLowerCase(java.util.Locale.ROOT))));
        assertEquals("the options table asked on the main thread", 0, db.onMain.size());

        // A timer changed while a warm reads is kept, not taken back by what the warm read before the change (here the
        // options row as it was before it).
        warm.putTimer(AutoDeleteBook.personChat(WITH_TIMER), "v1 3600");
        db.updateTRIFADatabaseGlobalsNew().keyEq(kept.key).value("v1 86400").execute();
        warm.warmPersonTimers();
        assertEquals("v1 3600", warm.timer(AutoDeleteBook.personChat(WITH_TIMER)));

        // The start reads them on its sweeper, before what is due goes.
        final String friend = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/AutoDeleteFriend.java")),
                                         StandardCharsets.UTF_8);
        final String startCode = friend.substring(friend.indexOf("    static void start()"),
                                                  friend.indexOf("    static void kick("));
        assertTrue(startCode.indexOf("sweeper.execute(() -> {") < startCode.indexOf(".warmPersonTimers();"));
        assertTrue(startCode.indexOf(".warmPersonTimers();") < startCode.indexOf("store.prune();"));
    }

    @Test
    public void zxing_is_readied_once_at_the_start_off_the_main_thread() throws Exception
    {
        final Field warmedField = AirQrView.class.getDeclaredField("WARMED");
        warmedField.setAccessible(true);
        final AtomicBoolean warmed = (AtomicBoolean) warmedField.get(null);
        final boolean warmedBefore = warmed.get();
        final Runnable warmBefore = AirQrView.warm;
        final List<Thread> ran = new CopyOnWriteArrayList<>();
        final CountDownLatch done = new CountDownLatch(1);
        warmed.set(false);
        AirQrView.warm = () -> {
            ran.add(Thread.currentThread());
            done.countDown();
        };
        try
        {
            // The start of the app, then another start in the same process.
            AirQrView.warmUp();
            AirQrView.warmUp();
            assertTrue(done.await(10, TimeUnit.SECONDS));
            Thread.sleep(200L);
            assertEquals("once a process", 1, ran.size());
            assertNotSame("not on the main thread", Looper.getMainLooper().getThread(), ran.get(0));
        }
        finally
        {
            AirQrView.warm = warmBefore;
            warmed.set(warmedBefore);
        }
        // What it runs makes a code, which readies zxing.
        assertTrue(AirQrView.encode("KQ", AirQrView.LEVEL) != null);

        final String app = new String(Files.readAllBytes(
                Paths.get("src/main/java/com/zoffcc/applications/trifa/MainApplication.java")),
                                      StandardCharsets.UTF_8);
        final String start = app.substring(app.indexOf("    public void onCreate()"));
        assertTrue(start.substring(0, start.indexOf("\n    }\n")).contains("AirQrView.warmUp();"));
    }

    private static Field powerWatched() throws Exception
    {
        final Field f = CirclePlayback.class.getDeclaredField("powerWatched");
        f.setAccessible(true);
        return f;
    }
}
