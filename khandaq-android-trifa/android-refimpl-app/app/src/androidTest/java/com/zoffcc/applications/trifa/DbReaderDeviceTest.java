package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out"): the real driver (SQLCipher in WAL) on a phone. A read
 * of the main thread takes the reader, a second connection, read only, and so does not wait for a long write of
 * another thread on sqldb, which a read of any other thread still waits for. ReaderConnectionTest covers the rest
 * with JDBC objects of its own.
 */
@RunWith(AndroidJUnit4.class)
public class DbReaderDeviceTest
{
    private static final String KEY = "kq-reader-device-test-0123456789abcdef";
    private static final String PROBE = "kq_reader_probe";
    /** A main-thread read on the reader, with the write running: well under an input event's 5 s. */
    private static final long MAIN_READ_MS = 200L;
    /** Rows the long write counts through, writing one: about 4 s on an emulator of 2026 (46M took 10 s). */
    private static final long WRITE_ROWS = 20_000_000L;

    private File folder;

    @Before
    public void open() throws Exception
    {
        assertNull("a profile is open in this process", TrifaToxService.orma);
        final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        folder = new File(app.getCacheDir(), "reader-test-" + SystemClock.elapsedRealtimeNanos());
        assertTrue(folder.mkdirs());
        openProfile();
    }

    @After
    public void close()
    {
        OrmaDatabase.shutdown();
        TrifaToxService.orma = null;
        delete(folder);
    }

    @Test(timeout = 120_000L)
    public void a_read_of_the_main_thread_does_not_wait_for_a_long_write() throws Exception
    {
        HelperGeneric.set_g_opts(PROBE, "here");
        OrmaDatabase.run_multi_sql("CREATE TABLE kq_hold (n INTEGER)");

        final CountDownLatch began = new CountDownLatch(1);
        final AtomicLong wrote = new AtomicLong(-1);
        final Thread write = new Thread(() -> {
            began.countDown();
            final long start = SystemClock.elapsedRealtime();
            // One statement on sqldb: it holds the connection, and the write lock of the file, till it ends.
            OrmaDatabase.run_multi_sql("INSERT INTO kq_hold SELECT count(*) FROM (WITH RECURSIVE c(x) AS (SELECT 1 "
                                       + "UNION ALL SELECT x + 1 FROM c LIMIT " + WRITE_ROWS + ") SELECT x FROM c)");
            wrote.set(SystemClock.elapsedRealtime() - start);
        }, "test-long-write");
        write.start();
        assertTrue(began.await(10, TimeUnit.SECONDS));
        SystemClock.sleep(500);
        assertTrue("the write ended before the reads began", write.isAlive());

        final long[] took = {-1};
        final String[] read = {null};
        final int[] counted = {-1};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            final long start = SystemClock.elapsedRealtime();
            final List<TRIFADatabaseGlobalsNew> rows = TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew().
                    keyEq(PROBE).toList();
            counted[0] = TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew().keyEq(PROBE).count();
            took[0] = SystemClock.elapsedRealtime() - start;
            read[0] = ((rows == null) || rows.isEmpty()) ? null : rows.get(0).value;
        });
        assertTrue("the write ended during the main thread's read", write.isAlive());
        assertTrue("the main thread waited " + took[0] + " ms", took[0] < MAIN_READ_MS);
        assertEquals("here", read[0]);
        assertEquals(1, counted[0]);

        // This thread is not the main thread: its read is on sqldb, and waits for the write.
        final long start = SystemClock.elapsedRealtime();
        assertEquals("here", HelperGeneric.get_g_opts(PROBE));
        final long waited = SystemClock.elapsedRealtime() - start;
        write.join(90_000L);
        assertFalse(write.isAlive());
        assertTrue("the write took " + wrote.get() + " ms, the read beside it " + waited + " ms",
                   waited > 2 * MAIN_READ_MS);

        // What the write committed, the main thread's reader reads once it is done.
        final String[] after = {null};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(
                () -> after[0] = OrmaDatabase.run_query_for_single_result("SELECT count(*) FROM kq_hold"));
        assertEquals("1", after[0]);
    }

    @Test(timeout = 60_000L)
    public void the_reader_closes_with_its_database_and_opens_with_the_next() throws Exception
    {
        assertTrue(OrmaDatabase.reader_open());
        OrmaDatabase.shutdown();
        TrifaToxService.orma = null;
        assertFalse(OrmaDatabase.reader_open());

        openProfile();
        HelperGeneric.set_g_opts(PROBE, "again");
        final String[] read = {null};
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> read[0] = HelperGeneric.get_g_opts(PROBE));
        assertEquals("again", read[0]);
    }

    private void openProfile() throws InterruptedException
    {
        MainActivity.open_profile_database(new File(folder, "main.db").getAbsolutePath(), KEY);
        final long until = SystemClock.elapsedRealtime() + 20_000L;
        while (!OrmaDatabase.reader_open() && (SystemClock.elapsedRealtime() < until))
        {
            Thread.sleep(50);
        }
        assertTrue("no reader 20 s after the open", OrmaDatabase.reader_open());
    }

    private static void delete(final File file)
    {
        if (file == null)
        {
            return;
        }
        final File[] inside = file.listFiles();
        if (inside != null)
        {
            for (final File f : inside)
            {
                delete(f);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
