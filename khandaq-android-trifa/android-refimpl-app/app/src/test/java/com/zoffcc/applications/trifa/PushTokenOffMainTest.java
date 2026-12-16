package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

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
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY_NEED_ACK;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): on an emulator a step back to the chat list while
 * one write held the database's one connection was an ANR, the main thread standing in MainActivity.onResume on
 * get_g_opts of the push token, which a phone with no token stored read at every resume; FCM hands its token over on
 * the main thread at each start, and that read g_opts and wrote there too. HelperRelay keeps a profile's stored token
 * now, read once off the main thread, and applies a token, or removes it, on its TOKEN_THREAD.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PushTokenOffMainTest
{
    private static final String TOKEN = "fcm-token_0123456789:abcdefghij.KLMNOP";

    /** The profile's g_opts in memory, each ask of it kept with the thread that made it. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<Thread> askedOn = new CopyOnWriteArrayList<>();
        final List<String> asks = new CopyOnWriteArrayList<>();

        private void asked(final String what)
        {
            askedOn.add(Thread.currentThread());
            asks.add(what);
        }

        @Override
        public TRIFADatabaseGlobalsNew selectFromTRIFADatabaseGlobalsNew()
        {
            asked("select g_opts");
            return super.selectFromTRIFADatabaseGlobalsNew();
        }

        @Override
        public long insertIntoTRIFADatabaseGlobalsNew(final TRIFADatabaseGlobalsNew obj)
        {
            asked("insert g_opts");
            return super.insertIntoTRIFADatabaseGlobalsNew(obj);
        }

        @Override
        public TRIFADatabaseGlobalsNew updateTRIFADatabaseGlobalsNew()
        {
            asked("update g_opts");
            return super.updateTRIFADatabaseGlobalsNew();
        }

        @Override
        public TRIFADatabaseGlobalsNew deleteFromTRIFADatabaseGlobalsNew()
        {
            asked("delete g_opts");
            return super.deleteFromTRIFADatabaseGlobalsNew();
        }

        /** The asks made on {@code thread}. */
        List<String> on(final Thread thread)
        {
            final List<String> found = new ArrayList<>();
            for (int i = 0; i < asks.size(); i++)
            {
                if (askedOn.get(i) == thread)
                {
                    found.add(asks.get(i));
                }
            }
            return found;
        }

        /** What the table holds for {@code key}, asked of nobody. */
        String stored(final String key)
        {
            final List<TRIFADatabaseGlobalsNew> rows = super.selectFromTRIFADatabaseGlobalsNew().keyEq(key).toList();
            return rows.isEmpty() ? null : rows.get(0).value;
        }

        void store(final String key, final String value)
        {
            final TRIFADatabaseGlobalsNew row = new TRIFADatabaseGlobalsNew();
            row.key = key;
            row.value = value;
            super.insertIntoTRIFADatabaseGlobalsNew(row);
        }
    }

    private OrmaDatabase before;
    private String tokenBefore;
    private AskedOrma orma;
    private Thread main;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        tokenBefore = TRIFAGlobals.global_notification_token;
        orma = new AskedOrma();
        TrifaToxService.orma = orma;
        TRIFAGlobals.global_notification_token = null;
        main = Looper.getMainLooper().getThread();
        assertSame(main, Thread.currentThread());
        assertNull("a token left waiting by another test", HelperRelay.notification_token_waiting_for_db());
    }

    @After
    public void close() throws Exception
    {
        // What a test handed to the token's thread ends before the profile goes back.
        settle();
        TrifaToxService.orma = before;
        TRIFAGlobals.global_notification_token = tokenBefore;
    }

    @Test(timeout = 30_000L)
    public void a_resume_of_the_main_screen_reads_no_token_on_the_main_thread() throws Exception
    {
        orma.store(NOTIFICATION_TOKEN_DB_KEY, TOKEN);

        HelperRelay.own_push_token_load();
        assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));
        // Not read yet: it is read on the token's thread, and is there after.
        settle();
        assertEquals(TOKEN, TRIFAGlobals.global_notification_token);
        assertFalse(orma.asks.isEmpty());
        assertEquals(Collections.emptyList(), orma.on(main));

        // Then nothing is asked again, by the screen nor by the profile's page.
        final int asked = orma.asks.size();
        TRIFAGlobals.global_notification_token = null;
        HelperRelay.own_push_token_load();
        assertEquals(TOKEN, TRIFAGlobals.global_notification_token);
        assertTrue(HelperRelay.have_own_pushurl());
        settle();
        assertEquals(asked, orma.asks.size());
    }

    @Test(timeout = 30_000L)
    public void a_profile_with_no_token_stored_is_read_once_at_its_start() throws Exception
    {
        offMain(HelperRelay::read_own_push_token);
        final int asked = orma.asks.size();
        assertTrue(asked > 0);

        // A phone without FCM: each resume read it again, twice. Known now that there is none.
        for (int i = 0; i < 5; i++)
        {
            HelperRelay.own_push_token_load();
            assertFalse(HelperRelay.have_own_pushurl());
        }
        settle();
        assertNull(TRIFAGlobals.global_notification_token);
        assertEquals(asked, orma.asks.size());
    }

    @Test(timeout = 30_000L)
    public void the_token_fcm_hands_over_on_the_main_thread_is_applied_on_its_own_thread() throws Exception
    {
        orma.store(NOTIFICATION_TOKEN_DB_KEY, TOKEN);
        orma.store(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK, TOKEN);
        offMain(HelperRelay::read_own_push_token);

        // As KhandaqPushHelper does at each start: the same token again.
        HelperRelay.apply_notification_token_auto(TOKEN);
        assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));
        settle();
        assertEquals(TOKEN, orma.stored(NOTIFICATION_TOKEN_DB_KEY));
        assertNull("the ack it waited for", orma.stored(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK));
        assertTrue(orma.asks.contains("delete g_opts"));
        assertEquals(Collections.emptyList(), orma.on(main));
    }

    @Test(timeout = 30_000L)
    public void a_token_that_waits_for_its_ack_is_applied_off_the_main_thread() throws Exception
    {
        orma.store(NOTIFICATION_TOKEN_DB_KEY, TOKEN);
        orma.store(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK, TOKEN);

        // MainActivity.onResume.
        HelperRelay.apply_pending_tokens_later();
        assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));
        settle();
        assertNull(orma.stored(NOTIFICATION_TOKEN_DB_KEY_NEED_ACK));
        assertEquals(TOKEN, orma.stored(NOTIFICATION_TOKEN_DB_KEY));
        assertEquals(Collections.emptyList(), orma.on(main));
    }

    @Test(timeout = 30_000L)
    public void a_removal_on_the_profile_screen_is_written_off_the_main_thread() throws Exception
    {
        orma.store(NOTIFICATION_TOKEN_DB_KEY, TOKEN);
        offMain(HelperRelay::read_own_push_token);
        assertTrue(HelperRelay.have_own_pushurl());

        HelperRelay.remove_own_pushurl_in_db();
        assertFalse("the page shows it gone at once", HelperRelay.have_own_pushurl());
        assertEquals("asked on the main thread", Collections.emptyList(), orma.on(main));
        settle();
        assertNull(orma.stored(NOTIFICATION_TOKEN_DB_KEY));
        assertTrue(orma.asks.contains("delete g_opts"));
        assertFalse(HelperRelay.have_own_pushurl());
    }

    @Test(timeout = 30_000L)
    public void another_profile_has_its_own_token_read() throws Exception
    {
        orma.store(NOTIFICATION_TOKEN_DB_KEY, TOKEN);
        offMain(HelperRelay::read_own_push_token);
        assertTrue(HelperRelay.have_own_pushurl());

        final AskedOrma other = new AskedOrma();
        TrifaToxService.orma = other;
        final String[] stored = {"unread"};
        offMain(() -> stored[0] = HelperRelay.own_push_token_stored());
        assertNull(stored[0]);
        assertFalse(other.asks.isEmpty());
        assertFalse(HelperRelay.have_own_pushurl());
    }

    @Test
    public void the_main_screen_and_the_profile_start_take_the_token_off_the_main_thread() throws IOException
    {
        final String screen = read("MainActivity.java");
        final int at = screen.indexOf("protected void onResume()");
        assertTrue(at > 0);
        final String resume = screen.substring(at, screen.indexOf("\n    }\n", at));
        assertFalse(resume.contains("NOTIFICATION_TOKEN_DB_KEY"));
        assertTrue(resume.contains("HelperRelay.apply_pending_tokens_later();"));
        assertTrue(read("TrifaToxService.java").contains("HelperRelay.read_own_push_token();"));
    }

    /** What was handed to the token's thread so far has run. */
    private static void settle() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        HelperRelay.TOKEN_THREAD.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
    }

    /** {@code work} on a thread of its own, as the service's start runs it. */
    private static void offMain(final Runnable work) throws InterruptedException
    {
        final Throwable[] failed = {null};
        final Thread thread = new Thread(() -> {
            try
            {
                work.run();
            }
            catch (Throwable t)
            {
                failed[0] = t;
            }
        }, "test-service");
        thread.start();
        thread.join(20_000L);
        assertFalse(thread.isAlive());
        assertNull(String.valueOf(failed[0]), failed[0]);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException(name);
    }
}
