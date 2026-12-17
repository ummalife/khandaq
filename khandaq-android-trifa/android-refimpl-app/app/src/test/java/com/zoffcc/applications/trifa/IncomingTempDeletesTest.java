package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_INCOMING;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (ANR, 17.12.2026): the bytes a cancelled file of theirs leaves are removed off the main thread
 * (IncomingTempDeletes; the emulator walk: 323 ms in the store on the main thread at Cancel), and what would write that
 * file again runs after their removal.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class IncomingTempDeletesTest
{
    private static final String MAIN_SRC = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private OrmaDatabase before;
    private Consumer<String> removeBefore;
    private InMemoryOrma db;
    private final List<String> removedOn = new CopyOnWriteArrayList<>();

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        removeBefore = IncomingTempDeletes.removeAt;
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        // The store of a JVM: a plain file where the device's store has its encrypted one.
        IncomingTempDeletes.removeAt = path -> {
            removedOn.add(Thread.currentThread().getName());
            new File(path).delete();
        };
    }

    @After
    public void close() throws Exception
    {
        settle();
        IncomingTempDeletes.removeAt = removeBefore;
        TrifaToxService.orma = before;
    }

    @Test
    public void a_cancel_on_the_main_thread_leaves_the_removal_to_its_own_thread() throws Exception
    {
        final File part = part("a.bin", "old bytes");
        final CountDownLatch hold = holdRemover();
        IncomingTempDeletes.remove(transferOf(part));
        assertTrue("removed on the main thread", removedOn.isEmpty());
        assertTrue(part.exists());
        hold.countDown();
        settle();
        assertEquals(Arrays.asList("kq-ft-temp-delete"), removedOn);
        assertFalse(part.exists());
    }

    @Test
    public void off_the_main_thread_the_removal_is_done_at_once_before_the_rows_go() throws Exception
    {
        final File part = part("b.bin", "old bytes");
        final long ft = transferOf(part);
        final Thread worker = new Thread(() -> IncomingTempDeletes.remove(ft), "test-auto-delete");
        worker.start();
        worker.join(10_000L);
        assertEquals(Arrays.asList("test-auto-delete"), removedOn);
        assertFalse(part.exists());
        assertFalse("nothing waits for it", IncomingTempDeletes.after(ft, () -> {
        }));
    }

    @Test
    public void the_path_is_read_at_the_cancel_so_a_row_deleted_right_after_leaves_nothing() throws Exception
    {
        final File part = part("c.bin", "old bytes");
        final long ft = transferOf(part);
        final CountDownLatch hold = holdRemover();
        IncomingTempDeletes.remove(ft);
        db.deleteFromFiletransfer().idEq(ft).execute();
        hold.countDown();
        settle();
        assertFalse(part.exists());
    }

    @Test
    public void cancel_and_at_once_download_again_write_the_new_file_after_the_old_part_is_gone() throws Exception
    {
        final File part = part("d.bin", "OLD PART OF THE FILE, LONGER THAN THE NEW START");
        final long ft = transferOf(part);
        final CountDownLatch hold = holdRemover();
        final byte[] fresh = "new start".getBytes(StandardCharsets.UTF_8);
        final List<String> order = new CopyOnWriteArrayList<>();

        IncomingTempDeletes.remove(ft);
        // Download again, at once: the file that comes again is written where the old part is, from its start.
        final Runnable downloadAgain = () -> {
            order.add("download again on " + Thread.currentThread().getName());
            write(part, fresh);
        };
        final boolean waits = IncomingTempDeletes.after(ft, downloadAgain);
        if (!waits)
        {
            downloadAgain.run();
        }
        assertTrue("Download again waits for the removal", waits);
        assertTrue(order.isEmpty());

        hold.countDown();
        settle();
        assertEquals(Arrays.asList("download again on " + Looper.getMainLooper().getThread().getName()), order);
        assertArrayEquals("not a byte of the old part", fresh, Files.readAllBytes(part.toPath()));
        assertFalse("once removed, nothing waits", IncomingTempDeletes.after(ft, () -> {
        }));
    }

    @Test
    public void download_again_and_accept_wait_for_the_removal_and_cancel_leaves_it_off_the_main_thread()
            throws IOException
    {
        final String helper = bare(read("HelperFiletransfer.java"));
        final String cancel = method(helper, "staticvoidcancel_incoming_filetransfer(");
        assertTrue(cancel.contains("IncomingTempDeletes.remove(message.filetransfer_id);"));
        assertFalse(cancel.contains("delete_filetransfer_tmpfile("));
        assertTrue(method(helper, "staticsynchronizedvoidretry_incoming_filetransfer(").contains(
                "if(message==null){return;}if(IncomingTempDeletes.after(message.filetransfer_id,()->"
                + "retry_incoming_filetransfer(message))){return;}"));
        assertTrue(method(helper, "staticsynchronizedvoidaccept_incoming_filetransfer_by_person(").contains(
                "if(IncomingTempDeletes.after(message.filetransfer_id,()->"
                + "accept_incoming_filetransfer_by_person(message))){return;}finalFiletransferf=transfer_row("));
    }

    private File part(final String name, final String bytes) throws IOException
    {
        final File part = new File(folder.getRoot(), name);
        Files.write(part.toPath(), bytes.getBytes(StandardCharsets.UTF_8));
        return part;
    }

    /** The row of a file of theirs whose bytes wait in part. */
    private long transferOf(final File part)
    {
        final Filetransfer f = new Filetransfer();
        f.direction = TRIFA_FT_DIRECTION_INCOMING.value;
        f.path_name = part.getParent();
        f.file_name = part.getName();
        f.tox_public_key_string = "AA";
        f.id = db.insertIntoFiletransfer(f);
        return f.id;
    }

    /** Holds REMOVER until the latch is released. */
    private static CountDownLatch holdRemover()
    {
        final CountDownLatch hold = new CountDownLatch(1);
        IncomingTempDeletes.REMOVER.execute(() -> {
            try
            {
                hold.await(10, TimeUnit.SECONDS);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
            }
        });
        return hold;
    }

    /** What REMOVER holds done, then what it posted to the main thread. */
    private static void settle() throws Exception
    {
        IncomingTempDeletes.REMOVER.submit(() -> {
        }).get(10, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Writes bytes from the start of a file, over what is there, as chunks of a transfer are written. */
    private static void write(final File file, final byte[] bytes)
    {
        try (RandomAccessFile out = new RandomAccessFile(file, "rw"))
        {
            out.seek(0L);
            out.write(bytes);
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static String method(final String bareSource, final String bareSignature)
    {
        final int start = bareSource.indexOf(bareSignature);
        assertTrue(bareSignature, start >= 0);
        final int next = bareSource.indexOf("static", start + bareSignature.length());
        return bareSource.substring(start, (next < 0) ? bareSource.length() : next);
    }

    private static String bare(final String code)
    {
        final StringBuilder b = new StringBuilder();
        for (final String line : code.split("\n"))
        {
            if (!line.trim().startsWith("//"))
            {
                b.append(line.replaceAll("\\s+", ""));
            }
        }
        return b.toString();
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + MAIN_SRC + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException(name);
    }
}
