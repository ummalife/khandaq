package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MED-29, 28.12.2026, docs/PARITY.md): Copy Photo of a picture whose name gives no type ("photo.kqx",
 * "Photo_20261204_101112") goes by its first bytes once all of it is here, as its entry draws it (PictureHead)
 * and as iOS copies it: in a chat with a person and in a group, its head read once and never on the main thread,
 * which has no photo until it is read. The clip takes the type of its bytes and the copy their extension
 * (photo.jpg). Other bytes, a video's, an SVG's, a file not all here and a name of a type (song.mp3, report.pdf)
 * give no photo, and a name of a type is never read. A photo named by its type is copied as before. Each copy lies
 * in a folder of its own, so the next one never writes over the one the clip before points at.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirPhotoCopyByItsBytesTest
{
    private static final String KEY = "B7C8D9E0F1A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C";
    private static final String GROUP = "5e7d9c3b1a2f4e6d8c0b2a4f6e8d0c2b4a6f8e0d2c4b6a8f0e2d4c6b8a0f2e4d";
    private static final byte[] WORDS = "a list of what to buy, and no picture".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SVG = "<?xml version=\"1.0\"?><svg xmlns=\"http://www.w3.org/2000/svg\"/>"
            .getBytes(StandardCharsets.UTF_8);

    @Rule
    public final OwnFolders folder = new OwnFolders();

    /** The path of each read of a file's first bytes, and whether it ran on the main thread. */
    private final List<String> reads = new CopyOnWriteArrayList<>();
    private final List<Boolean> readsOnMain = new CopyOnWriteArrayList<>();
    private Context app;
    private PictureHead.Reader readerBefore;
    private LongConsumer redrawBefore;
    private BiConsumer<String, String> groupRedrawBefore;
    private long nextId = 77_000L;
    private int nextFolder;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        PictureHead.forget();
        readerBefore = PictureHead.reader;
        redrawBefore = PictureHead.redrawDirect;
        groupRedrawBefore = PictureHead.redrawGroup;
        final PictureHead.Reader real = readerBefore;
        PictureHead.reader = (context, path, storageFramework) -> {
            reads.add(path);
            readsOnMain.add(Looper.myLooper() == Looper.getMainLooper());
            return real.head(context, path, storageFramework);
        };
        // No log is open: no row is drawn again.
        PictureHead.redrawDirect = id -> {
        };
        PictureHead.redrawGroup = (group, fileId) -> {
        };
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        PictureHead.reader = readerBefore;
        PictureHead.redrawDirect = redrawBefore;
        PictureHead.redrawGroup = groupRedrawBefore;
        PictureHead.forget();
    }

    @Test
    public void a_persons_picture_named_without_a_type_is_copied_by_its_first_bytes_read_off_the_main_thread()
            throws Exception
    {
        final File kept = file("photo.kqx", jpeg('a'));
        final Message m = theirs(kept, "photo.kqx");
        // Its head not read yet: no photo, and the main thread reads nothing.
        assertNull(AirPhotoCopy.of(app, m));
        settle();
        assertEquals(Collections.singletonList(Boolean.FALSE), readsOnMain);
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, m);
        assertNotNull(source);
        assertEquals(kept.getAbsolutePath(), source.path);
        assertFalse(source.storageFramework);
        // The clip takes the type of its bytes, the copy their extension.
        assertEquals("image/jpeg", source.mimeType);
        assertEquals("photo.jpg", AirPhotoCopy.nameOf(source));
        // Kept: never read again.
        assertNotNull(AirPhotoCopy.of(app, m));
        settle();
        assertEquals(1, reads.size());
    }

    @Test
    public void ours_named_without_an_extension_is_copied_by_its_bytes_once_its_copy_for_sending_is_made()
            throws Exception
    {
        final File copy = file("Photo_20261204_101112", png());
        final Message ours = new Message();
        ours.id = ++nextId;
        ours.direction = 1;
        ours.tox_friendpubkey = KEY;
        ours.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        ours.text = HelperFiletransfer.buildOutgoingFileMessageText(app, "Photo_20261204_101112", copy.length());
        ours.filename_fullpath = copy.getAbsolutePath();
        ours.ft_outgoing_preparing = true;
        // While its copy for sending is made: no photo, nothing read.
        assertNull(AirPhotoCopy.of(app, ours));
        settle();
        assertTrue(reads.isEmpty());
        ours.ft_outgoing_preparing = false;
        assertNull(AirPhotoCopy.of(app, ours));
        settle();
        assertEquals(Collections.singletonList(Boolean.FALSE), readsOnMain);
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, ours);
        assertNotNull(source);
        assertEquals(copy.getAbsolutePath(), source.path);
        assertEquals("image/png", source.mimeType);
        assertEquals("photo.png", AirPhotoCopy.nameOf(source));
    }

    @Test
    public void a_members_picture_named_without_a_type_is_copied_by_its_bytes_once_all_of_it_is_here()
            throws Exception
    {
        final File kept = file("photo.kqx", jpeg('c'));
        // Not all of it here: no photo, nothing read.
        final GroupMessage coming = member(kept, "photo.kqx", kept.length() + 1000L, "0f1e2d3c4b5a6978");
        assertNull(AirPhotoCopy.of(app, coming));
        settle();
        assertNull(AirPhotoCopy.of(app, coming));
        settle();
        assertTrue(reads.isEmpty());
        final GroupMessage g = member(kept, "photo.kqx", kept.length(), "8796a5b4c3d2e1f0");
        assertNull(AirPhotoCopy.of(app, g));
        settle();
        assertEquals(Collections.singletonList(Boolean.FALSE), readsOnMain);
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, g);
        assertNotNull(source);
        assertEquals(kept.getAbsolutePath(), source.path);
        assertFalse(source.storageFramework);
        assertEquals("image/jpeg", source.mimeType);
        assertEquals("photo.jpg", AirPhotoCopy.nameOf(source));
    }

    @Test
    public void other_bytes_a_video_an_svg_and_a_name_of_a_type_give_no_photo() throws Exception
    {
        final File words = file("notes", WORDS);
        final File svg = file("logo.svg", SVG);
        final File video = file("clip", video());
        final List<Message> none = Arrays.asList(theirs(words, "notes"), theirs(svg, "logo.svg"),
                                                 theirs(video, "clip"));
        final GroupMessage membersWords = member(words, "notes", words.length(), "a1a2a3a4a5a6a7a8");
        for (int round = 0; round < 2; round++)
        {
            for (final Message m : none)
            {
                assertNull(m.text, AirPhotoCopy.of(app, m));
            }
            assertNull(AirPhotoCopy.of(app, membersWords));
            settle();
        }
        // A name of a type keeps it, whatever its bytes, and is never read: a song, a document, a member's song.
        final File song = file("song.mp3", jpeg('d'));
        final File pdf = file("report.pdf", jpeg('e'));
        final GroupMessage membersSong = member(song, "song.mp3", song.length(), "b1b2b3b4b5b6b7b8");
        for (int round = 0; round < 2; round++)
        {
            assertNull(AirPhotoCopy.of(app, theirs(song, "song.mp3")));
            assertNull(AirPhotoCopy.of(app, theirs(pdf, "report.pdf")));
            assertNull(AirPhotoCopy.of(app, membersSong));
            settle();
        }
        assertFalse(reads.contains(song.getAbsolutePath()));
        assertFalse(reads.contains(pdf.getAbsolutePath()));
        assertFalse(readsOnMain.contains(Boolean.TRUE));
    }

    @Test
    public void before_its_bytes_there_is_no_photo_and_nothing_is_read() throws Exception
    {
        final Message coming = theirs(new File(folder.getRoot(), "not-here-yet"), "photo.kqx");
        coming.filedb_id = -1L;
        assertNull(AirPhotoCopy.of(app, coming));
        settle();
        assertNull(AirPhotoCopy.of(app, coming));
        settle();
        assertTrue(reads.isEmpty());
    }

    @Test
    public void a_photo_named_by_its_type_is_copied_as_before_and_never_read() throws Exception
    {
        final File kept = file("IMG_0001.jpg", png());
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, theirs(kept, "IMG_0001.jpg"));
        assertNotNull(source);
        // The type and the extension of its name, whatever its bytes.
        assertEquals("image/jpeg", source.mimeType);
        assertEquals("photo.jpg", AirPhotoCopy.nameOf(source));
        final File png = file("group-photo.PNG", jpeg('f'));
        final AirPhotoCopy.Source members = AirPhotoCopy.of(app, member(png, "group-photo.PNG", png.length(),
                                                                        "c1c2c3c4c5c6c7c8"));
        assertNotNull(members);
        assertEquals("image/png", members.mimeType);
        assertEquals("photo.png", AirPhotoCopy.nameOf(members));
        settle();
        assertTrue(reads.isEmpty());
    }

    @Test
    public void a_copy_never_writes_over_the_one_the_clip_before_points_at() throws Exception
    {
        final byte[] firstBytes = jpeg('g');
        final byte[] secondBytes = jpeg('h');
        final Message first = theirs(file("photo.kqx", firstBytes), "photo.kqx");
        final Message second = theirs(file("other.kqx", secondBytes), "other.kqx");
        AirPhotoCopy.of(app, first);
        AirPhotoCopy.of(app, second);
        settle();
        final AirPhotoCopy.Source firstSource = AirPhotoCopy.of(app, first);
        final AirPhotoCopy.Source secondSource = AirPhotoCopy.of(app, second);
        assertNotNull(firstSource);
        assertNotNull(secondSource);
        final File dir = new File(folder.getRoot(), "tmpdir/clipboard");
        final File firstCopy = AirPhotoCopy.write(app, firstSource, dir);
        // An app that pastes the clip before still reads its copy when the next Copy Photo comes.
        try (InputStream pasting = Files.newInputStream(firstCopy.toPath()))
        {
            final File secondCopy = AirPhotoCopy.write(app, secondSource, dir);
            assertEquals("photo.jpg", firstCopy.getName());
            assertEquals("photo.jpg", secondCopy.getName());
            assertNotEquals(firstCopy.getParentFile(), secondCopy.getParentFile());
            assertEquals(dir, secondCopy.getParentFile().getParentFile());
            assertArrayEquals(secondBytes, Files.readAllBytes(secondCopy.toPath()));
            assertArrayEquals(firstBytes, readAll(pasting));
        }
    }

    // ---- helpers ----

    /** The reads asked so far are done, and what they posted to the main thread ran. */
    private static void settle() throws Exception
    {
        FileRowFacts.READER.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A file of theirs, whole: the offer of its sender, its name and size, and its row of the file table. */
    private Message theirs(final File kept, final String name)
    {
        final Message m = new Message();
        m.id = ++nextId;
        m.direction = 0;
        m.tox_friendpubkey = KEY;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.text = name + "\n" + kept.length() + " bytes";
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
        g.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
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

    /** The first bytes of a JPEG (the vectors' kinds), then {@code fill} to 216 bytes. */
    private static byte[] jpeg(final char fill)
    {
        return withTail(MediaMetadataVectorsTest.hex("ffd8ffe000104a464946000101000001"), fill);
    }

    /** The signature of a PNG and the start of its header. */
    private static byte[] png()
    {
        return withTail(MediaMetadataVectorsTest.hex("89504e470d0a1a0a0000000d49484452"), 'p');
    }

    /** The first box of a video (ftyp isom, compatible isom and mp41). */
    private static byte[] video()
    {
        return withTail(MediaMetadataVectorsTest.hex("000000186674797069736f6d0000000069736f6d6d703431"), 'v');
    }

    private static byte[] withTail(final byte[] head, final char fill)
    {
        final byte[] out = Arrays.copyOf(head, head.length + 200);
        Arrays.fill(out, head.length, out.length, (byte) fill);
        return out;
    }

    private static byte[] readAll(final InputStream in) throws IOException
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[37];
        int read;
        while ((read = in.read(buffer)) > 0)
        {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }
}
