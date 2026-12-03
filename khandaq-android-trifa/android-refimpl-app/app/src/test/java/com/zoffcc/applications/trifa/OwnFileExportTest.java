package com.zoffcc.applications.trifa;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 14, 03.12.2026, docs/PARITY.md MED-01): Android saves a file of ours to the phone as iOS and the desktop
 * do. It is read by the path its message keeps, of each kind there is (a plain copy, a content URI, the encrypted
 * store), off the main thread, and goes into the gallery the way a file of theirs goes; one no longer here says so,
 * with nothing put into the gallery and nothing thrown past the save.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OwnFileExportTest
{
    private static final String STORE = "org.khandaq.test.ownfiles";
    private static final byte[] PHOTO = "the bytes of a photo of ours".getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private ShadowContentResolver resolver;

    /** A provider of the Storage Access Framework: "gone" was deleted, any other name is {@link #file}. */
    public static final class Store extends ContentProvider
    {
        static File file;

        @Override
        public boolean onCreate()
        {
            return true;
        }

        @Override
        public ParcelFileDescriptor openFile(final Uri uri, final String mode) throws FileNotFoundException
        {
            if ("gone".equals(uri.getLastPathSegment()))
            {
                throw new FileNotFoundException("deleted");
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        }

        @Override
        public Cursor query(final Uri uri, final String[] projection, final String selection,
                            final String[] selectionArgs, final String sortOrder)
        {
            return null;
        }

        @Override
        public String getType(final Uri uri)
        {
            return null;
        }

        @Override
        public Uri insert(final Uri uri, final ContentValues values)
        {
            return null;
        }

        @Override
        public int delete(final Uri uri, final String selection, final String[] selectionArgs)
        {
            return 0;
        }

        @Override
        public int update(final Uri uri, final ContentValues values, final String selection,
                          final String[] selectionArgs)
        {
            return 0;
        }
    }

    @Before
    public void setUp()
    {
        resolver = shadowOf(RuntimeEnvironment.getApplication().getContentResolver());
        resolver.setNextDatabaseIdForInserts(0);
        Robolectric.setupContentProvider(Store.class, STORE);
    }

    @After
    public void tearDown()
    {
        Store.file = null;
    }

    /** Runs {@code work} on a thread of its own, as every save runs it, and gives back what it gave or threw. */
    private static <T> T offMain(final Callable<T> work) throws Exception
    {
        final AtomicReference<T> got = new AtomicReference<>();
        final AtomicReference<Exception> threw = new AtomicReference<>();
        final Thread worker = new Thread(() -> {
            try
            {
                got.set(work.call());
            }
            catch (Exception e)
            {
                threw.set(e);
            }
        });
        worker.start();
        worker.join(10_000L);
        if (threw.get() != null)
        {
            throw threw.get();
        }
        return got.get();
    }

    /** Where the next item put into the gallery's {@code collection} is written. */
    private ByteArrayOutputStream nextIn(final Uri collection)
    {
        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        resolver.registerOutputStream(Uri.parse(collection + "/1"), written);
        return written;
    }

    private File plain(final String name, final byte[] bytes) throws IOException
    {
        final File dir = new File(folder.getRoot(), "outgoing/000001");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final File file = new File(dir, name);
        Files.write(file.toPath(), bytes);
        return file;
    }

    @Test
    public void the_kind_of_a_file_of_ours_is_told_by_the_path_its_message_keeps()
    {
        final String kept = TRIFAGlobals.VFS_PREFIX + TRIFAGlobals.VFS_FILE_DIR + "abc/photo.jpg";
        assertEquals(OwnFileExport.Kind.CONTENT, OwnFileExport.kindOf("content://" + STORE + "/doc/1", false, true));
        // Sent by the Storage Access Framework: its row says so, whatever the path looks like.
        assertEquals(OwnFileExport.Kind.CONTENT, OwnFileExport.kindOf("/sdcard/photo.jpg", true, true));
        assertEquals(OwnFileExport.Kind.ENCRYPTED, OwnFileExport.kindOf(kept, false, true));
        // Without the encrypted store a path is a plain one, as the viewers and Share read it.
        assertEquals(OwnFileExport.Kind.PLAIN, OwnFileExport.kindOf(kept, false, false));
        assertEquals(OwnFileExport.Kind.PLAIN, OwnFileExport.kindOf("/storage/outgoing/1/photo.jpg", false, true));
        assertNull(OwnFileExport.kindOf(null, false, true));
        assertNull(OwnFileExport.kindOf("", true, true));
        assertEquals("photo.jpg", OwnFileExport.nameOf("/storage/outgoing/1/photo.jpg"));
        assertEquals("clip.mp4", OwnFileExport.nameOf("content://" + STORE + "/doc/clip.mp4"));
        assertEquals("", OwnFileExport.nameOf(null));
    }

    @Test
    public void a_plain_copy_of_ours_goes_into_the_gallery_named_by_its_message() throws Exception
    {
        final File copy = plain("IMG_0042.jpg", PHOTO);
        final ByteArrayOutputStream written = nextIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);

        final String where = offMain(() -> OwnFileExport.export(RuntimeEnvironment.getApplication(),
                                                                copy.getAbsolutePath(), false, "Beach.jpg"));

        assertEquals("Pictures/Khandaq/Beach.jpg", where);
        assertArrayEquals(PHOTO, written.toByteArray());
        final List<ShadowContentResolver.InsertStatement> inserts = resolver.getInsertStatements();
        assertEquals(1, inserts.size());
        assertEquals("Beach.jpg", inserts.get(0).getContentValues().getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
        assertEquals("image/jpeg", inserts.get(0).getContentValues().getAsString(MediaStore.MediaColumns.MIME_TYPE));
        // The copy stays where it is: it is what the chat shows and sends.
        assertArrayEquals(PHOTO, Files.readAllBytes(copy.toPath()));
    }

    @Test
    public void a_file_of_ours_without_words_keeps_the_name_of_its_copy() throws Exception
    {
        final File copy = plain("IMG_0042.jpg", PHOTO);
        nextIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);

        assertEquals("Pictures/Khandaq/IMG_0042.jpg",
                     offMain(() -> OwnFileExport.export(RuntimeEnvironment.getApplication(), copy.getAbsolutePath(),
                                                        false, null)));
    }

    @Test
    public void a_file_of_ours_sent_by_the_storage_access_framework_is_read_through_its_uri() throws Exception
    {
        final byte[] video = "the bytes of a video of ours".getBytes(StandardCharsets.UTF_8);
        Store.file = plain("picked", video);
        final ByteArrayOutputStream written = nextIn(MediaStore.Video.Media.EXTERNAL_CONTENT_URI);

        final String where = offMain(() -> OwnFileExport.export(RuntimeEnvironment.getApplication(),
                                                                "content://" + STORE + "/doc/clip.mp4", true,
                                                                "clip.mp4"));

        assertEquals("Movies/Khandaq/clip.mp4", where);
        assertArrayEquals(video, written.toByteArray());
    }

    @Test
    public void a_file_of_ours_no_longer_here_is_missing_and_nothing_goes_into_the_gallery() throws Exception
    {
        final File empty = plain("being_copied.jpg", new byte[0]);
        final String[] gone = {new File(folder.getRoot(), "deleted.jpg").getAbsolutePath(), empty.getAbsolutePath(),
                               "content://" + STORE + "/doc/gone", null};
        for (final String path : gone)
        {
            try
            {
                offMain(() -> OwnFileExport.export(RuntimeEnvironment.getApplication(), path,
                                                   (path != null) && path.startsWith("content:"), "photo.jpg"));
                fail("saved what is not here: " + path);
            }
            catch (OwnFileExport.Missing expected)
            {
                // Said as a file gone, not as a failure to try again.
            }
        }
        assertTrue(resolver.getInsertStatements().isEmpty());
    }

    @Test
    public void a_file_of_ours_is_never_read_on_the_main_thread() throws Exception
    {
        final File copy = plain("photo.jpg", PHOTO);
        try
        {
            OwnFileExport.export(RuntimeEnvironment.getApplication(), copy.getAbsolutePath(), false, "photo.jpg");
            fail("read on the main thread");
        }
        catch (IllegalStateException expected)
        {
            // Refused before the file is opened.
        }
        assertTrue(resolver.getInsertStatements().isEmpty());
    }

    /**
     * Save all, Save of one item, the Save button of a file and a selection all go through savedTo: one of ours by its
     * path, a copy still being made not at all, one gone as gone.
     */
    @Test
    public void save_takes_a_file_of_ours_by_its_path_and_says_one_gone_as_gone() throws Exception
    {
        final File copy = plain("photo.jpg", PHOTO);
        final ByteArrayOutputStream written = nextIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        final MediaAlbumUi.Cell ours = ours(copy.getAbsolutePath(), "photo.jpg");

        assertEquals("Pictures/Khandaq/photo.jpg",
                     offMain(() -> MediaAlbumActions.savedTo(RuntimeEnvironment.getApplication(), ours)));
        assertArrayEquals(PHOTO, written.toByteArray());

        final MediaAlbumUi.Cell preparing = ours(copy.getAbsolutePath(), "photo.jpg");
        preparing.message.ft_outgoing_preparing = true;
        assertNull(offMain(() -> MediaAlbumActions.savedTo(RuntimeEnvironment.getApplication(), preparing)));
        assertEquals(1, resolver.getInsertStatements().size());

        final MediaAlbumUi.Cell gone = ours(new File(folder.getRoot(), "deleted.jpg").getAbsolutePath(), "photo.jpg");
        try
        {
            offMain(() -> MediaAlbumActions.savedTo(RuntimeEnvironment.getApplication(), gone));
            fail("saved what is not here");
        }
        catch (OwnFileExport.Missing expected)
        {
            // Counted as gone by every caller.
        }
    }

    private static MediaAlbumUi.Cell ours(final String path, final String text)
    {
        final Message m = new Message();
        m.direction = 1;
        m.text = text;
        m.filename_fullpath = path;
        final MediaAlbumUi.Cell cell = new MediaAlbumUi.Cell();
        cell.message = m;
        cell.own = true;
        cell.here = true;
        cell.path = path;
        return cell;
    }

    @Test
    public void a_save_says_a_failure_first_then_a_file_gone_then_that_it_saved()
    {
        assertEquals(MediaAlbumActions.Said.SAVED, MediaAlbumActions.said(3, 0, 0));
        assertEquals(MediaAlbumActions.Said.MISSING, MediaAlbumActions.said(2, 0, 1));
        assertEquals(MediaAlbumActions.Said.MISSING, MediaAlbumActions.said(0, 0, 1));
        assertEquals(MediaAlbumActions.Said.FAILED, MediaAlbumActions.said(2, 1, 1));
        assertEquals(MediaAlbumActions.Said.FAILED, MediaAlbumActions.said(0, 1, 0));
        // Nothing to save: not a success.
        assertEquals(MediaAlbumActions.Said.FAILED, MediaAlbumActions.said(0, 0, 0));
    }

    /**
     * The encrypted store cannot be opened without its native library, so its way is pinned in the source: opened as
     * the export of theirs opens it, once it is there and not empty; and theirs goes through the same writer.
     */
    @Test
    public void a_file_of_ours_in_the_encrypted_store_is_read_as_one_of_theirs() throws IOException
    {
        final String own = ChatPinsTest.bare(read("OwnFileExport.java"));
        ChatPinsTest.assertInOrder(own, "caseENCRYPTED:{",
                                   "finalinfo.guardianproject.iocipher.Filekept=newinfo.guardianproject.iocipher.File("
                                   + "path);",
                                   "if(!kept.isFile()||(kept.length()<=0L)){thrownewMissing(",
                                   "returnnewinfo.guardianproject.iocipher.FileInputStream(kept);");
        final String helper = ChatPinsTest.bare(read("HelperGeneric.java"));
        ChatPinsTest.assertInOrder(helper,
                                   "try(InputStreamin=newinfo.guardianproject.iocipher.FileInputStream(vfs_file)){"
                                   + "returnexport_stream_to_public_storage(context,in,src_file_name,"
                                   + "preferred_display_name);}");
        assertTrue(own.contains("returnHelperGeneric.export_stream_to_public_storage(context,in,nameOf(path),text);"));
    }

    private static String read(final String name) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get("src/main/java/com/zoffcc/applications/trifa/" + name)),
                          StandardCharsets.UTF_8);
    }
}
