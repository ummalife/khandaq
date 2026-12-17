package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (ANR, 17.12.2026): what a bind or a long press of a person's file asked of FileDB and the store on the main
 * thread (measured: a JVM count of the queries there, and the store's call, which a JVM cannot make), and asks no more.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileReadsOnMainTest
{
    /** Counts the queries of the file tables asked on the main thread. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final List<String> onMain = new CopyOnWriteArrayList<>();

        private void note(final String table)
        {
            if (Thread.currentThread() == Looper.getMainLooper().getThread())
            {
                onMain.add(table);
            }
        }

        @Override
        public FileDB selectFromFileDB()
        {
            note("FileDB");
            return super.selectFromFileDB();
        }

        @Override
        public Filetransfer selectFromFiletransfer()
        {
            note("Filetransfer");
            return super.selectFromFiletransfer();
        }
    }

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private OrmaDatabase before;
    private AskedOrma db;
    private long nextId = 7_700L;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        db = new AskedOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void close() throws Exception
    {
        // The reads asked of FileRowFacts' READER end before the next test's database.
        FileRowFacts.READER.submit(() -> {
        }).get(10, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
        TrifaToxService.orma = before;
    }

    @Test
    public void the_quote_of_a_circle_of_theirs_asks_nothing_of_the_file_tables_on_the_main_thread() throws Exception
    {
        final Context context = RuntimeEnvironment.getApplication();
        final Message circle = theirsStored("circle_0a0b0c0d.mp4", 0L);
        // Its size from a plain file, so that only whether it is here is asked (CircleRows.directSize apart).
        Files.write(new File(circle.filename_fullpath).toPath(), new byte[300]);
        circle.ft_id_anchor_hex = VideoMessages.writeTagHex(4_000L, 480, new byte[20]);

        final Method here = CircleQuote.class.getDeclaredMethod("here", Context.class, Object.class);
        here.setAccessible(true);
        assertEquals("whole by its guess, its FileDB row", Boolean.TRUE, here.invoke(null, context, circle));
        assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.onMain.size());
    }

    @Test
    public void an_album_cell_of_theirs_is_drawn_with_nothing_asked_and_its_saved_copy_read_off_the_main_thread()
            throws Exception
    {
        final Context context = RuntimeEnvironment.getApplication();
        final Message photo = theirsStored("p.jpg", 0L);
        Files.write(new File(photo.filename_fullpath).toPath(), new byte[5]);
        final String exportBefore = MainActivity.SD_CARD_FILES_EXPORT_DIR;
        try
        {
            MainActivity.SD_CARD_FILES_EXPORT_DIR = folder.getRoot().getAbsolutePath() + "/export";
            final File saved = new File(MainActivity.SD_CARD_FILES_EXPORT_DIR + "/" + photo.tox_friendpubkey, "p.jpg");
            assertTrue(saved.getParentFile().mkdirs());
            Files.write(saved.toPath(), new byte[5]);

            final MediaAlbumUi.Cell cell = MediaAlbumUi.Cell.drawnDirect(context, photo);
            assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.onMain.size());
            assertTrue("whole by its guess, its FileDB row", cell.here);
            assertEquals(null, cell.exportPath);

            // The preview's thread reads where it was saved.
            final String[] read = {null};
            final Thread preview = new Thread(() -> read[0] = cell.exportPathLater().get(), "test-preview");
            preview.start();
            preview.join(10_000L);
            assertEquals(saved.getPath(), new File(read[0]).getPath());
            assertEquals(0, db.onMain.size());
        }
        finally
        {
            MainActivity.SD_CARD_FILES_EXPORT_DIR = exportBefore;
        }
    }

    @Test
    public void a_circle_of_theirs_is_sized_by_its_words_on_the_main_thread_and_by_its_file_row_elsewhere()
            throws Exception
    {
        final Message circle = theirsStored("circle_0a0b0c0d.mp4");
        circle.ft_id_anchor_hex = VideoMessages.writeTagHex(4_000L, 480, new byte[20]);
        assertEquals(300L, CircleRows.directSize(circle));
        assertTrue("a circle at its first bind", CircleRows.direct(circle) != null);
        assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.onMain.size());

        circle.text = "circle_0a0b0c0d.mp4";
        final long[] read = {-1L};
        final Thread worker = new Thread(() -> read[0] = CircleRows.directSize(circle), "test-worker");
        worker.start();
        worker.join(10_000L);
        assertEquals("off the main thread, its FileDB row", 300L, read[0]);
        assertEquals(0L, CircleRows.offeredSize("p.jpg\nmany bytes"));
        assertEquals(0L, CircleRows.offeredSize(null));
        assertEquals(12L, CircleRows.offeredSize("a.bin\n12 bytes"));
    }

    @Test
    public void the_mark_of_our_file_in_its_menu_asks_nothing_of_the_file_tables_and_is_as_before()
    {
        final Message ours = theirsStored("o.bin");
        ours.direction = 1;
        ours.tox_friendpubkey = "B0B0";
        ours.state = TOX_FILE_CONTROL_CANCEL.value;
        assertEquals(AirConversationModel.EntryStatus.DELIVERED, AirFileEntry.outgoingDirectStatus(ours, true));
        assertEquals("FileDB or Filetransfer asked on the main thread", 0, db.onMain.size());

        ours.filedb_id = -1L;
        assertEquals(AirConversationModel.EntryStatus.FAILED, AirFileEntry.outgoingDirectStatus(ours, true));
        ours.state = TOX_FILE_CONTROL_PAUSE.value;
        ours.ft_accepted = false;
        assertEquals(AirConversationModel.EntryStatus.SENDING, AirFileEntry.outgoingDirectStatus(ours, true));
        assertEquals(AirConversationModel.EntryStatus.TRANSIT, AirFileEntry.outgoingDirectStatus(ours, false));
        ours.ft_accepted = true;
        assertEquals(AirConversationModel.EntryStatus.SENDING, AirFileEntry.outgoingDirectStatus(ours, false));
        ours.state = TOX_FILE_CONTROL_RESUME.value;
        assertEquals(AirConversationModel.EntryStatus.SENDING, AirFileEntry.outgoingDirectStatus(ours, true));
        assertEquals(0, db.onMain.size());
    }

    /** A file of theirs that is whole here by its FileDB row, no transfer left; 300 bytes. */
    private Message theirsStored(final String name)
    {
        return theirsStored(name, 300L);
    }

    /**
     * The same with the size its FileDB row records. With none recorded, and its bytes in a plain file, a read of it
     * off the main thread (FileRowFacts' READER) asks no store of a JVM.
     */
    private Message theirsStored(final String name, final long recorded)
    {
        final FileDB file = new FileDB();
        file.path_name = folder.getRoot().getAbsolutePath() + "/";
        file.file_name = name;
        file.filesize = recorded;
        file.id = db.insertIntoFileDB(file);
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.filedb_id = file.id;
        m.filetransfer_id = -1L;
        m.state = TOX_FILE_CONTROL_CANCEL.value;
        m.filename_fullpath = file.path_name + name;
        m.text = name + "\n300 bytes";
        m.tox_friendpubkey = "A0A0";
        return m;
    }
}
