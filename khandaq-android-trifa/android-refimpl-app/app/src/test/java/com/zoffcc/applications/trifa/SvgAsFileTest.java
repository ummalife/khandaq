package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Looper;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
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
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG is a file on every client, before and after its bytes, as
 * on the desktop. No picture is drawn from one here: neither the decoders of the system nor Glide read it, and the
 * log, the gallery of the chat and the photo viewer took it for a picture by its type (image/svg+xml), with no
 * picture to show. It is one by its name (.svg, .svgz), and by the type a provider gives it where it is picked or
 * shared. The log, the gallery, a quote, Copy Photo and Save take it for a file; a tap opens it in another app; a
 * pick or a share sends it as a file, byte for byte, without the send preview of photos, where its copy was refused
 * as a picture that does not decode and offered as a file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class SvgAsFileTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String NO_TYPE = "application/octet-stream";
    private static final String SVG_TYPE = "image/svg+xml";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP = "ed95b45fecdca40dd22945e2188ab6c6411fb91279ad3720da7b2b6968f6cea8";
    private static final String SHARED = "org.khandaq.test.svgs";
    private static final byte[] SVG = ("<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\""
                                       + " height=\"30\"><rect width=\"40\" height=\"30\" fill=\"#c00\"/></svg>")
            .getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Rule
    public final Screens screens = new Screens();

    private Context app;
    private ShadowContentResolver resolver;
    private LongConsumer redrawBefore;
    private BiConsumer<String, String> groupRedrawBefore;
    private long nextId = 70L;
    private int nextFolder;

    /** A provider of another app that gives each of its files the type of an SVG, as a file manager does. */
    public static class Svgs extends ContentProvider
    {
        @Override
        public boolean onCreate()
        {
            return true;
        }

        @Override
        public String getType(final Uri uri)
        {
            return SVG_TYPE;
        }

        @Override
        public Cursor query(final Uri uri, final String[] projection, final String selection,
                            final String[] selectionArgs, final String sortOrder)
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
        app = ApplicationProvider.getApplicationContext();
        PictureHead.forget();
        redrawBefore = PictureHead.redrawDirect;
        groupRedrawBefore = PictureHead.redrawGroup;
        PictureHead.redrawDirect = id -> {
        };
        PictureHead.redrawGroup = (group, fileId) -> {
        };
        resolver = shadowOf(RuntimeEnvironment.getApplication().getContentResolver());
        resolver.setNextDatabaseIdForInserts(0);
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        PictureHead.redrawDirect = redrawBefore;
        PictureHead.redrawGroup = groupRedrawBefore;
        PictureHead.forget();
    }

    // ---- its type ----

    @Test
    public void an_svg_has_no_type_of_a_picture_by_its_name()
    {
        for (final String name : new String[]{"logo.svg", "LOGO.SVG", "logo.svgz", "Plan.Svg"})
        {
            assertEquals(name, NO_TYPE, HelperFiletransfer.guess_mime_type_from_filename(name));
        }
        // Every other picture keeps the type of its name.
        assertEquals("image/png", HelperFiletransfer.guess_mime_type_from_filename("logo.png"));
        assertTrue(HelperFiletransfer.guess_mime_type_from_filename("scan.bmp").startsWith("image/"));
        // A file, before its bytes too (vectors: fileKind).
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("logo.svg"));
    }

    // ---- the log and the gallery of the chat ----

    @Test
    public void the_log_and_the_gallery_take_an_svg_of_a_person_for_a_file_once_it_is_here() throws Exception
    {
        final File kept = file("logo.svg", SVG);
        final Message m = theirs(kept, "logo.svg", kept.length());
        assertEquals(NO_TYPE, PictureHead.drawnType(app, m));
        settle();
        // Its first bytes, read as those of any file whose name gives no type, say no picture.
        assertEquals(NO_TYPE, PictureHead.drawnType(app, m));
        assertFalse(HelperFiletransfer.isDirectImageMessage(app, m));
        assertNull(ChatGalleryRead.pictureOf(PictureHead.drawnType(app, m)));
    }

    @Test
    public void the_log_and_the_gallery_take_an_svg_of_a_member_for_a_file_once_it_is_here() throws Exception
    {
        final File kept = file("logo.svgz", SVG);
        final GroupMessage g = member(kept, "logo.svgz", kept.length(), "8796a5b4c3d2e1f0");
        assertFalse(HelperFiletransfer.isGroupImageMessage(app, g));
        assertFalse(PictureHead.isGroupPicture(app, g));
        settle();
        assertFalse(PictureHead.isGroupPicture(app, g));
    }

    // ---- a tap, a quote, Copy Photo and Save ----

    @Test
    public void a_tap_opens_an_svg_in_another_app_and_not_in_the_photo_viewer() throws Exception
    {
        final Activity chat = screens.build(Activity.class).setup().get();
        final File kept = file("logo.svg", SVG);
        final Message m = theirs(kept, "logo.svg", kept.length());
        PictureHead.drawnType(app, m);
        settle();

        ChatMediaHelper.openMessageMedia(chat, m, null);
        final Intent opened = shadowOf(chat).getNextStartedActivity();
        assertNotNull(opened);
        assertEquals(Intent.ACTION_VIEW, opened.getAction());
        assertNull(opened.getComponent());
    }

    @Test
    public void a_quote_and_copy_photo_take_an_svg_for_a_file()
    {
        assertNull(ReplyHeads.Picture.of(null, "logo.svg", 0L));
        assertNull(ReplyHeads.Picture.of(null, "logo.svgz", 0L));
        assertNotNull(ReplyHeads.Picture.of(null, "logo.png", 0L));
        final Message m = theirs(new File(folder.getRoot(), "logo.svg"), "logo.svg", SVG.length);
        assertFalse(AirPhotoCopy.isPhoto(HelperFiletransfer.guess_message_file_mime_type(app, m)));
    }

    @Test
    public void save_puts_an_svg_among_the_downloads_under_its_name_and_its_type() throws Exception
    {
        final File copy = file("logo.svg", SVG);
        final ByteArrayOutputStream written = nextIn(MediaStore.Downloads.EXTERNAL_CONTENT_URI);

        assertEquals("Download/Khandaq/logo.svg",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "logo.svg")));
        assertArrayEquals(SVG, written.toByteArray());
        assertInserted("logo.svg", SVG_TYPE);
    }

    // ---- its send ----

    @Test
    public void a_picked_or_shared_svg_goes_without_the_send_preview_of_photos()
    {
        Robolectric.setupContentProvider(Svgs.class, SHARED);
        final Uri shared = Uri.parse("content://" + SHARED + "/logo.svg");
        assertEquals(SVG_TYPE, app.getContentResolver().getType(shared));

        assertFalse(MediaSendPreviewHelper.isPreviewableMedia(app, shared));
        assertFalse(MediaSendPreviewHelper.allPreviewableMedia(app, Collections.singletonList(shared)));
    }

    @Test
    public void a_picked_or_shared_svg_is_sent_as_it_is_and_never_encoded_anew() throws Exception
    {
        Robolectric.setupContentProvider(Svgs.class, SHARED);
        final String shared = "content://" + SHARED + "/logo.svg";
        final OutgoingMedia.Hint hint = OutgoingMedia.hintOf(app, shared, "logo.svg");
        // Its copy goes byte for byte under its own name; as a picture it was refused, since it does not decode.
        final File part = folder.newFile(".1.part");
        Files.write(part.toPath(), SVG);
        final OutgoingFilePreparation.Finished made = OutgoingMedia.prepare(part, hint, false);
        assertFalse("its hint: " + hint, made.refused);
        assertArrayEquals(SVG, Files.readAllBytes(part.toPath()));
        assertEquals(OutgoingMedia.Hint.NONE, hint);

        // By its name where no provider says its type, with the type the table of a phone gives it.
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("svg", SVG_TYPE);
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("svgz", SVG_TYPE);
        assertEquals(OutgoingMedia.Hint.NONE, OutgoingMedia.hintOf(null, "file:///x/logo.svg", "logo.svg"));
        assertEquals(OutgoingMedia.Hint.NONE, OutgoingMedia.hintOf(null, "file:///x/logo.svgz", "logo.svgz"));
        // A picture of another type is one still.
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("bmp", "image/bmp");
        assertEquals(OutgoingMedia.Hint.PICTURE, OutgoingMedia.hintOf(null, "file:///x/scan.bmp", "scan.bmp"));
    }

    @Test
    public void the_row_of_an_svg_of_ours_while_it_goes_shows_no_picture()
    {
        // The row of a file of ours while it goes reads the type of its name itself.
        final String row = ChatPinsTest.bare(ChatPinsTest.read(JAVA
                                                               + "MessageListHolder_file_outgoing_state_resume.java"));
        assertTrue(row.contains("if((mimeType!=null)&&mimeType.startsWith(\"image/\")"
                                + "&&!LargeFileRules.svgType(mimeType))"));
    }

    // ---- helpers ----

    /** The reads asked so far are done, and what they posted to the main thread ran. */
    private static void settle() throws Exception
    {
        FileRowFacts.READER.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Runs {@code work} on a thread of its own, as a save runs; gives back what it gave. */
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

    private Message theirs(final File kept, final String name, final long offered)
    {
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 0;
        m.tox_friendpubkey = KEY;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        // As the offer of its sender left it: the name it came with, then its size.
        m.text = name + "\n" + offered + " bytes";
        // Its row of the file table, which a file of theirs gets once it is whole.
        m.filedb_id = 3L;
        m.filetransfer_id = -1L;
        m.filename_fullpath = kept.getAbsolutePath();
        return m;
    }

    private GroupMessage member(final File kept, final String name, final long size, final String fileId)
    {
        final GroupMessage g = new GroupMessage();
        g.id = ++nextId;
        g.direction = 0;
        g.group_identifier = GROUP;
        g.msg_id_hash = fileId;
        g.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        g.file_name = name;
        g.file_name_came = name;
        g.text = name;
        g.path_name = kept.getParent() + "/";
        g.filename_fullpath = kept.getAbsolutePath();
        g.filesize = size;
        return g;
    }

    private File file(final String name, final byte[] bytes) throws IOException
    {
        final File dir = new File(folder.getRoot(), "files/" + (++nextFolder));
        assertTrue(dir.isDirectory() || dir.mkdirs());
        final File kept = new File(dir, name);
        Files.write(kept.toPath(), bytes);
        return kept;
    }

    /** Where the next item put into the gallery's {@code collection} is written. */
    private ByteArrayOutputStream nextIn(final Uri collection)
    {
        final ByteArrayOutputStream written = new ByteArrayOutputStream();
        resolver.registerOutputStream(Uri.parse(collection + "/1"), written);
        return written;
    }

    private void assertInserted(final String name, final String type)
    {
        final List<ShadowContentResolver.InsertStatement> inserts = resolver.getInsertStatements();
        assertEquals(1, inserts.size());
        assertEquals(name, inserts.get(0).getContentValues().getAsString(MediaStore.MediaColumns.DISPLAY_NAME));
        assertEquals(type, inserts.get(0).getContentValues().getAsString(MediaStore.MediaColumns.MIME_TYPE));
    }
}
