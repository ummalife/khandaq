package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.os.Looper;
import android.provider.MediaStore;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
 * KHANDAQ (MED-29, 27.12.2026, docs/PARITY.md): a file whose name gives no type is drawn by its first bytes once
 * it is all here, as iOS draws it. Which bytes make a picture: the vectors' kinds, their HEIF, AVIF and videos, a
 * HEIF or an AVIF only where the phone draws one. The file of a row is read once, off the main thread, kept by its
 * path and size, and its row is drawn again; before its bytes, of other bytes and under a name of a type it stays
 * a file. Save puts such a picture into the gallery under its name with the extension and the type of its bytes,
 * before Android 10 too. The viewer is told the type its opener drew it by, and its Share and Open in another app
 * hand the picture over as that type.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class PictureHeadTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/media-metadata/media_metadata_vectors.json";
    private static final String NO_TYPE = "application/octet-stream";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final String GROUP = "ed95b45fecdca40dd22945e2188ab6c6411fb91279ad3720da7b2b6968f6cea8";
    private static final byte[] WORDS = "a list of what to buy, and no picture".getBytes(StandardCharsets.UTF_8);
    private static JsonObject vectors;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    @Rule
    public final Screens screens = new Screens();

    private final List<String> reads = new CopyOnWriteArrayList<>();
    private final List<Boolean> readsOnMain = new CopyOnWriteArrayList<>();
    private final List<Long> drawnAgain = new CopyOnWriteArrayList<>();
    private final List<String> groupDrawnAgain = new CopyOnWriteArrayList<>();
    private final AtomicReference<IOException> failNext = new AtomicReference<>();
    private Context app;
    private ShadowContentResolver resolver;
    private PictureHead.Reader readerBefore;
    private LongConsumer redrawBefore;
    private BiConsumer<String, String> groupRedrawBefore;
    private Boolean avifBefore;
    private long nextId = 40L;
    private int nextFolder;

    @BeforeClass
    public static void load() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        PictureHead.forget();
        readerBefore = PictureHead.reader;
        redrawBefore = PictureHead.redrawDirect;
        groupRedrawBefore = PictureHead.redrawGroup;
        avifBefore = LargeFileRules.avifDrawn;
        final PictureHead.Reader real = readerBefore;
        // Each read is counted with its thread, and may be made to fail once.
        PictureHead.reader = (context, path, storageFramework) -> {
            reads.add(path);
            readsOnMain.add(Looper.myLooper() == Looper.getMainLooper());
            final IOException failure = failNext.getAndSet(null);
            if (failure != null)
            {
                throw failure;
            }
            return real.head(context, path, storageFramework);
        };
        PictureHead.redrawDirect = drawnAgain::add;
        PictureHead.redrawGroup = (group, fileId) -> groupDrawnAgain.add(group + "/" + fileId);
        resolver = shadowOf(RuntimeEnvironment.getApplication().getContentResolver());
        resolver.setNextDatabaseIdForInserts(0);
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        PictureHead.reader = readerBefore;
        PictureHead.redrawDirect = redrawBefore;
        PictureHead.redrawGroup = groupRedrawBefore;
        LargeFileRules.avifDrawn = avifBefore;
        PictureHead.forget();
    }

    // ---- which bytes make a picture ----

    @Test
    public void a_picture_is_told_by_the_first_bytes_of_the_vectors_kinds()
    {
        final Map<String, String> drawn = new HashMap<>();
        drawn.put("JPEG", "image/jpeg");
        drawn.put("PNG", "image/png");
        drawn.put("GIF", "image/gif");
        drawn.put("WebP", "image/webp");
        drawn.put("MP4", null);
        drawn.put("HEIF", "image/heic");
        drawn.put("a QuickTime file that starts with wide", null);
        drawn.put("a BMP", null);
        drawn.put("a TIFF (a camera's raw file)", null);
        // By its bytes, never by a name.
        drawn.put("a JPEG named .png", "image/jpeg");
        drawn.put("text", null);
        int seen = 0;
        for (final JsonElement element : vectors.getAsJsonArray("kinds"))
        {
            final JsonObject one = element.getAsJsonObject();
            final String what = one.get("what").getAsString();
            assertTrue(what, drawn.containsKey(what));
            assertEquals(what, drawn.get(what), PictureHead.typeOf(MediaMetadataVectorsTest.hex(
                    one.get("headHex").getAsString())));
            seen++;
        }
        assertEquals(11, seen);
    }

    @Test
    public void the_heif_and_avif_photos_of_the_vectors_are_pictures_their_videos_and_an_animation_files()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        final Map<String, Integer> found = new HashMap<>();
        for (final String group : new String[]{"heif", "bmff"})
        {
            for (final JsonElement element : vectors.getAsJsonArray(group))
            {
                final JsonObject one = element.getAsJsonObject();
                final String type = PictureHead.typeOf(head(MediaMetadataVectorsTest.hex(
                        one.get("inHex").getAsString())));
                found.merge(group + " " + type, 1, Integer::sum);
            }
        }
        // heif: 16 HEIF photos, 5 AVIF photos and an animated AVIF (avis), which stays a file.
        assertEquals(Integer.valueOf(16), found.get("heif image/heic"));
        assertEquals(Integer.valueOf(5), found.get("heif image/avif"));
        assertEquals(Integer.valueOf(1), found.get("heif null"));
        // bmff: 2 HEIF photos; 9 videos (QuickTime, isom) stay files.
        assertEquals(Integer.valueOf(2), found.get("bmff image/heic"));
        assertEquals(Integer.valueOf(9), found.get("bmff null"));
        assertEquals(5, found.size());
        int videos = 0;
        for (final JsonElement element : vectors.getAsJsonArray("otherVideos"))
        {
            final JsonObject one = element.getAsJsonObject();
            assertNull(one.get("what").getAsString(),
                       PictureHead.typeOf(head(MediaMetadataVectorsTest.hex(one.get("hex").getAsString()))));
            videos++;
        }
        assertEquals(3, videos);
    }

    @Test
    public void an_avif_is_a_picture_only_where_this_phone_draws_one()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        assertEquals("image/avif", PictureHead.typeOf(ftyp("avif", "mif1", "miaf")));
        // The general brands of a HEIF with avif among the compatible ones: an AVIF.
        assertEquals("image/avif", PictureHead.typeOf(ftyp("mif1", "mif1", "avif", "miaf")));
        assertEquals("image/avif", PictureHead.typeOf(ftyp("miaf", "avif")));
        LargeFileRules.avifDrawn = Boolean.FALSE;
        assertNull(PictureHead.typeOf(ftyp("avif", "mif1", "miaf")));
        assertNull(PictureHead.typeOf(ftyp("mif1", "mif1", "avif", "miaf")));
        // A HEIF is not asked of the AV1 decoder.
        assertEquals("image/heic", PictureHead.typeOf(ftyp("mif1", "mif1", "heic")));
        assertEquals("image/heic", PictureHead.typeOf(ftyp("heix", "mif1", "heix")));
    }

    @Test
    public void a_sequence_of_pictures_a_video_and_too_few_bytes_are_no_picture()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        for (final byte[] head : Arrays.asList(ftyp("avis", "avif", "msf1"), ftyp("msf1", "msf1", "hevc"),
                                               ftyp("hevc", "msf1"), ftyp("isom", "isom", "mp41"),
                                               ftyp("qt  ", "qt  "), ftyp("mp42", "mp42", "isom"),
                                               ftyp("3gp4", "3gp4")))
        {
            assertNull(new String(head, 8, 4, StandardCharsets.ISO_8859_1), PictureHead.typeOf(head));
        }
        assertNull(PictureHead.typeOf(Arrays.copyOf(ftyp("heic", "mif1"), 11)));
        assertNull(PictureHead.typeOf(new byte[0]));
        assertNull(PictureHead.typeOf(null));
        assertNull(PictureHead.typeOf(WORDS));
    }

    @Test
    @Config(sdk = 27)
    public void a_heif_or_an_avif_is_a_file_where_this_phone_draws_none()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        assertNull(PictureHead.typeOf(ftyp("heic", "mif1", "heic")));
        assertNull(PictureHead.typeOf(ftyp("mif1", "mif1", "heic")));
        assertNull(PictureHead.typeOf(ftyp("avif", "mif1", "miaf")));
        assertEquals("image/jpeg", PictureHead.typeOf(jpeg()));
    }

    @Test
    public void the_extension_is_that_of_the_bytes()
    {
        assertEquals("jpg", PictureHead.extensionOf("image/jpeg"));
        assertEquals("png", PictureHead.extensionOf("image/png"));
        assertEquals("gif", PictureHead.extensionOf("image/gif"));
        assertEquals("webp", PictureHead.extensionOf("image/webp"));
        assertEquals("heic", PictureHead.extensionOf("image/heic"));
        assertEquals("avif", PictureHead.extensionOf("image/avif"));
        assertNull(PictureHead.extensionOf("video/mp4"));
        assertNull(PictureHead.extensionOf("application/pdf"));
        assertNull(PictureHead.extensionOf(NO_TYPE));
        assertNull(PictureHead.extensionOf(null));
    }

    @Test
    public void its_head_is_read_and_the_stream_goes_on_from_its_first_byte() throws IOException
    {
        final byte[] picture = jpeg();
        final InputStream in = new BufferedInputStream(unmarked(picture));
        assertArrayEquals(Arrays.copyOf(picture, PictureHead.HEAD_BYTES), PictureHead.head(in));
        assertArrayEquals(picture, readAll(in));
        // A file shorter than a head.
        final byte[] cut = Arrays.copyOf(picture, 10);
        final InputStream small = new BufferedInputStream(unmarked(cut));
        assertArrayEquals(cut, PictureHead.head(small));
        assertArrayEquals(cut, readAll(small));
    }

    @Test
    public void a_saved_picture_keeps_its_name_with_the_extension_and_the_type_of_its_bytes()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        assertSaved("photo.kqx.jpg", "image/jpeg", PictureHead.savedAs("photo.kqx", jpeg()));
        assertSaved("Photo_20261204_101112.jpg", "image/jpeg", PictureHead.savedAs("Photo_20261204_101112", jpeg()));
        assertSaved("scan.png", "image/png", PictureHead.savedAs("scan", hexed("89504e470d0a1a0a0000000d49484452")));
        assertSaved("loop.gif", "image/gif", PictureHead.savedAs("loop", hexed("47494638396110000800f10000dc1e1e")));
        assertSaved("sticker.webp", "image/webp",
                    PictureHead.savedAs("sticker", hexed("524946463c000000574542505650384c")));
        assertSaved("IMG_0042.heic", "image/heic", PictureHead.savedAs("IMG_0042", ftyp("heic", "mif1", "heic")));
        assertSaved("shot.avif", "image/avif", PictureHead.savedAs("shot", ftyp("avif", "mif1", "miaf")));
        assertNull(PictureHead.savedAs("notes", WORDS));
        assertNull(PictureHead.savedAs("clip", ftyp("isom", "isom", "mp41")));
    }

    // ---- Save to the phone ----

    @Test
    public void a_picture_named_without_a_type_goes_into_pictures_named_by_its_bytes() throws Exception
    {
        final byte[] picture = jpeg();
        final File copy = file("photo.kqx", picture);
        final ByteArrayOutputStream written = nextIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);

        assertEquals("Pictures/Khandaq/photo.kqx.jpg",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "photo.kqx")));
        assertArrayEquals(picture, written.toByteArray());
        assertInserted("photo.kqx.jpg", "image/jpeg");
    }

    @Test
    public void a_picture_without_words_or_an_extension_takes_the_extension_of_its_bytes() throws Exception
    {
        final byte[] picture = jpeg();
        final File copy = file("Photo_20261204_101112", picture);
        final ByteArrayOutputStream written = nextIn(MediaStore.Images.Media.EXTERNAL_CONTENT_URI);

        assertEquals("Pictures/Khandaq/Photo_20261204_101112.jpg",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, null)));
        assertArrayEquals(picture, written.toByteArray());
        assertInserted("Photo_20261204_101112.jpg", "image/jpeg");
    }

    @Test
    public void bytes_of_no_picture_go_into_downloads_as_before() throws Exception
    {
        final File copy = file("notes", WORDS);
        final ByteArrayOutputStream written = nextIn(MediaStore.Downloads.EXTERNAL_CONTENT_URI);

        assertEquals("Download/Khandaq/notes",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "notes")));
        assertArrayEquals(WORDS, written.toByteArray());
        assertInserted("notes", NO_TYPE);
    }

    @Test
    public void a_video_named_without_a_type_stays_a_file() throws Exception
    {
        final byte[] video = withTail(ftyp("isom", "isom", "mp41"));
        final File copy = file("clip", video);
        final ByteArrayOutputStream written = nextIn(MediaStore.Downloads.EXTERNAL_CONTENT_URI);

        assertEquals("Download/Khandaq/clip",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "clip")));
        assertArrayEquals(video, written.toByteArray());
    }

    @Test
    public void a_name_of_a_type_keeps_its_type_whatever_its_bytes() throws Exception
    {
        final byte[] picture = jpeg();
        final File copy = file("report.pdf", picture);
        final ByteArrayOutputStream written = nextIn(MediaStore.Downloads.EXTERNAL_CONTENT_URI);

        assertEquals("Download/Khandaq/report.pdf",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "report.pdf")));
        assertArrayEquals(picture, written.toByteArray());
        assertInserted("report.pdf", "application/pdf");
    }

    @Test
    @Config(sdk = 28)
    public void before_android_10_it_is_named_the_same() throws Exception
    {
        final byte[] picture = jpeg();
        final File copy = file("photo.kqx", picture);

        assertEquals("Pictures/Khandaq/photo.kqx.jpg",
                     offMain(() -> OwnFileExport.export(app, copy.getAbsolutePath(), false, "photo.kqx")));
        final File saved = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                                    "Khandaq/photo.kqx.jpg");
        assertArrayEquals(picture, Files.readAllBytes(saved.toPath()));
    }

    // ---- the rows ----

    @Test
    public void a_whole_file_named_without_a_type_is_drawn_by_its_head_read_once_off_the_main_thread()
            throws Exception
    {
        final File kept = file("photo.kqx", jpeg());
        final Message m = theirs(kept, "photo.kqx", kept.length());

        // A file until its head is read.
        assertEquals(NO_TYPE, PictureHead.drawnType(app, m));
        // A bind asks it again from its entry and its progress: still one read.
        PictureHead.drawnType(app, m);
        PictureHead.drawnType(app, m);
        settle();
        assertEquals(1, reads.size());
        assertEquals(Arrays.asList(Boolean.FALSE), readsOnMain);
        assertEquals(Arrays.asList(m.id), drawnAgain);
        assertEquals("image/jpeg", PictureHead.drawnType(app, m));
        // Kept: never read again, never drawn again.
        assertEquals("image/jpeg", PictureHead.drawnType(app, m));
        settle();
        assertEquals(1, reads.size());
        assertEquals(1, drawnAgain.size());
    }

    @Test
    public void before_its_bytes_of_other_bytes_and_under_a_name_of_a_type_it_stays_a_file() throws Exception
    {
        // Before its bytes: nothing is read.
        final Message coming = theirs(new File(folder.getRoot(), "not-here-yet"), "photo.kqx", 4096L);
        coming.filedb_id = -1L;
        assertEquals(NO_TYPE, PictureHead.drawnType(app, coming));
        settle();
        assertEquals(NO_TYPE, PictureHead.drawnType(app, coming));
        settle();
        assertEquals(0, reads.size());
        // The bytes of no picture: read once, a file.
        final File words = file("notes", WORDS);
        final Message notes = theirs(words, "notes", words.length());
        assertEquals(NO_TYPE, PictureHead.drawnType(app, notes));
        settle();
        assertEquals(NO_TYPE, PictureHead.drawnType(app, notes));
        settle();
        assertEquals(1, reads.size());
        // A video named without a type stays a file, as on iOS.
        final File video = file("clip", withTail(ftyp("isom", "isom", "mp41")));
        final Message clip = theirs(video, "clip", video.length());
        assertEquals(NO_TYPE, PictureHead.drawnType(app, clip));
        settle();
        assertEquals(NO_TYPE, PictureHead.drawnType(app, clip));
        assertEquals(2, reads.size());
        // A name of a type keeps it, whatever its bytes; nothing is read.
        final File pdf = file("report.pdf", jpeg());
        assertEquals("application/pdf", PictureHead.drawnType(app, theirs(pdf, "report.pdf", pdf.length())));
        settle();
        assertEquals(2, reads.size());
        assertTrue(drawnAgain.isEmpty());
    }

    @Test
    public void the_kind_is_kept_by_the_path_and_the_size_of_the_file() throws Exception
    {
        final File kept = file("photo.kqx", jpeg());
        PictureHead.drawnType(app, theirs(kept, "photo.kqx", kept.length()));
        settle();
        assertEquals(1, reads.size());
        // Another row of the same file: kept.
        assertEquals("image/jpeg", PictureHead.drawnType(app, theirs(kept, "photo.kqx", kept.length())));
        // Another size at the same path: read again.
        final Message other = theirs(kept, "photo.kqx", kept.length() + 1L);
        assertEquals(NO_TYPE, PictureHead.drawnType(app, other));
        settle();
        assertEquals(2, reads.size());
        assertEquals("image/jpeg", PictureHead.drawnType(app, other));
    }

    @Test
    public void ours_is_read_once_its_copy_for_sending_is_made() throws Exception
    {
        final File copy = file("photo.kqx", jpeg());
        final Message ours = new Message();
        ours.id = ++nextId;
        ours.direction = 1;
        ours.tox_friendpubkey = KEY;
        ours.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        ours.text = HelperFiletransfer.buildOutgoingFileMessageText(app, "photo.kqx", copy.length());
        ours.filename_fullpath = copy.getAbsolutePath();
        ours.ft_outgoing_preparing = true;
        assertEquals(NO_TYPE, PictureHead.drawnType(app, ours));
        settle();
        assertEquals(0, reads.size());
        ours.ft_outgoing_preparing = false;
        assertEquals(NO_TYPE, PictureHead.drawnType(app, ours));
        settle();
        assertEquals(1, reads.size());
        assertEquals(Arrays.asList(ours.id), drawnAgain);
        assertEquals("image/jpeg", PictureHead.drawnType(app, ours));
    }

    @Test
    public void a_members_file_is_drawn_so_too_once_all_of_it_is_here() throws Exception
    {
        final File kept = file("photo.kqx", jpeg());
        // Not all of it here: its head is not read.
        final GroupMessage coming = member(kept, "photo.kqx", kept.length() + 1000L, "0f1e2d3c4b5a6978");
        assertFalse(PictureHead.isGroupPicture(app, coming));
        settle();
        assertEquals(0, reads.size());
        final GroupMessage g = member(kept, "photo.kqx", kept.length(), "8796a5b4c3d2e1f0");
        assertFalse(PictureHead.isGroupPicture(app, g));
        settle();
        assertEquals(1, reads.size());
        assertEquals(Arrays.asList(Boolean.FALSE), readsOnMain);
        assertEquals(Arrays.asList(GROUP + "/8796a5b4c3d2e1f0"), groupDrawnAgain);
        assertTrue(PictureHead.isGroupPicture(app, g));
        assertEquals("image/jpeg", PictureHead.drawnType(app, g));
        // The bytes of no picture: a file, read once and not drawn again.
        final File words = file("notes", WORDS);
        assertFalse(PictureHead.isGroupPicture(app, member(words, "notes", words.length(), "a1a2a3a4a5a6a7a8")));
        settle();
        assertFalse(PictureHead.isGroupPicture(app, member(words, "notes", words.length(), "a1a2a3a4a5a6a7a8")));
        assertEquals(1, groupDrawnAgain.size());
    }

    @Test
    public void a_members_file_named_by_a_type_is_a_picture_exactly_as_before() throws Exception
    {
        // The words it came with, then the name it is kept under.
        final String[][] rows = {{"beach.jpg", "beach.jpg", "true"}, {"scan.png", "scan.png", "true"},
                                 {"clip.mp4", "clip.mp4", "false"}, {"song.mp3", "song.mp3", "false"},
                                 {"report.pdf", "report.pdf", "false"},
                                 // a video by the name it is kept under, whatever its words say
                                 {"clip.jpg", "clip.mp4", "false"},
                                 // a voice message by the name it is kept under
                                 {"photo.jpg", "1734000000.file.m4a", "false"}};
        for (final String[] row : rows)
        {
            final GroupMessage g = member(new File(folder.getRoot(), row[1]), row[1], 4096L, "c1c2c3c4c5c6c7c8");
            g.text = row[0];
            assertEquals(row[0] + " kept as " + row[1], HelperFiletransfer.isGroupImageMessage(app, g),
                         PictureHead.isGroupPicture(app, g));
            assertEquals(row[0] + " kept as " + row[1], Boolean.parseBoolean(row[2]),
                         PictureHead.isGroupPicture(app, g));
        }
        settle();
        assertEquals(0, reads.size());
    }

    @Test
    public void off_the_main_thread_it_is_read_there_and_then() throws Exception
    {
        final File kept = file("photo.kqx", jpeg());
        final Message m = theirs(kept, "photo.kqx", kept.length());
        assertEquals("image/jpeg", offMain(() -> PictureHead.drawnType(app, m)));
        assertEquals(Arrays.asList(Boolean.FALSE), readsOnMain);
        assertEquals("image/jpeg", PictureHead.drawnType(app, m));
        final File other = file("Photo_20261204_101112", jpeg());
        final GroupMessage g = member(other, "Photo_20261204_101112", other.length(), "b1b2b3b4b5b6b7b8");
        assertTrue(offMain(() -> PictureHead.isGroupPicture(app, g)));
        assertEquals(2, reads.size());
    }

    @Test
    public void a_read_that_fails_keeps_nothing_and_is_asked_again() throws Exception
    {
        final File kept = file("photo.kqx", jpeg());
        final Message m = theirs(kept, "photo.kqx", kept.length());
        failNext.set(new IOException("the store was busy"));
        assertEquals(NO_TYPE, PictureHead.drawnType(app, m));
        settle();
        assertEquals(1, reads.size());
        assertEquals(NO_TYPE, PictureHead.drawnType(app, m));
        settle();
        assertEquals(2, reads.size());
        assertEquals("image/jpeg", PictureHead.drawnType(app, m));
        assertEquals(Arrays.asList(m.id), drawnAgain);
    }

    // ---- where the app reads it, and where it does not ----

    @Test
    public void the_rows_the_viewer_and_the_menu_draw_a_file_by_it()
    {
        assertTrue(bare("MessageListHolder_file_incoming_state_cancel.java").contains(
                "finalStringmimeType=PictureHead.drawnType(context,message);"));
        assertTrue(bare("MessageListHolder_file_outgoing_state_cancel.java").contains(
                "finalStringmimeType=PictureHead.drawnType(context,message);"));
        assertTrue(ChatPinsTest.body(bare("HelperFiletransfer.java"), "staticbooleanisDirectImageMessage(").contains(
                "finalStringmimeType=PictureHead.drawnType(context,message);"));
        final String progress = bare("ChatTransferProgressHelper.java");
        assertTrue(ChatPinsTest.body(progress, "staticvoidapplyDirect(").contains(
                "finalStringmime=PictureHead.drawnType(context,message);"));
        assertTrue(ChatPinsTest.body(progress, "staticvoidapplyGroup(").contains(
                "finalbooleanisImage=PictureHead.isGroupPicture(context,message);"));
        final String entry = bare("AirFileEntry.java");
        assertTrue(entry.contains("finalStringmime=PictureHead.drawnType(context,m);"));
        assertTrue(entry.contains("e.picture=e.video||PictureHead.isGroupPicture(context,m);"));
        assertTrue(bare("GroupMessageListHolder_file_incoming_state_cancel.java").contains(
                "finalbooleanis_image=PictureHead.isGroupPicture(context,message_);"));
        assertTrue(bare("GroupMessageListHolder_file_outgoing_state_cancel.java").contains(
                "finalbooleanis_image=PictureHead.isGroupPicture(context,message);"));
        final String viewer = bare("ChatMediaHelper.java");
        assertTrue(ChatPinsTest.body(viewer, "publicstaticvoidopenMessageMedia(").contains(
                "finalStringmimeType=PictureHead.drawnType(context,message);"));
        assertTrue(ChatPinsTest.body(viewer, "publicstaticvoidopenGroupMessageMedia(").contains(
                "finalStringmimeType=PictureHead.drawnType(context,fresh);"));
        final String menu = bare("AirMessagePopup.java");
        assertTrue(menu.contains("held.facts.pictureHere=held.facts.fileHere&&isPicture(PictureHead.drawnType("
                                 + "context,m));"));
        assertTrue(menu.contains("held.facts.pictureHere=held.facts.fileHere&&(PictureHead.isGroupPicture(context,m)"
                                 + "||HelperFiletransfer.isGroupVideoMessage(context,m));"));
        // Copy Photo too (28.12.2026), as iOS copies such a picture.
        final String copy = bare("AirPhotoCopy.java");
        assertTrue(copy.contains("finalStringmimeType=PictureHead.drawnType(context,m);"));
        assertTrue(copy.contains("if(!PictureHead.isGroupPicture(context,g)||!MediaAlbumUi.Cell.hereGroup(g))"));
        assertTrue(copy.contains("finalStringmimeType=PictureHead.drawnType(context,g);"));
    }

    @Test
    public void the_words_and_captions_of_a_file_go_by_its_name()
    {
        final String viewer = bare("ChatMediaHelper.java");
        assertTrue(ChatPinsTest.body(viewer, "publicstaticStringmessageMediaDisplayLabel(").contains(
                "finalStringmimeType=guess_message_file_mime_type(context,message);"));
        assertTrue(ChatPinsTest.body(viewer, "publicstaticStringgroupMessageMediaDisplayLabel(").contains(
                "finalStringmimeType=guess_group_message_file_mime_type(context,message);"));
        final String caption = bare("ChatCaptionHelper.java");
        assertTrue(caption.contains("finalStringmime=HelperFiletransfer.guess_message_file_mime_type(c,m);"));
        assertTrue(caption.contains(
                "returnHelperFiletransfer.isGroupImageMessage(c,m)||HelperFiletransfer.isGroupVideoMessage(c,m);"));
        // Only these read a file by its first bytes.
        File sources = new File(JAVA);
        if (!sources.isDirectory())
        {
            sources = new File("app/" + JAVA);
        }
        final Set<String> readers = new TreeSet<>();
        for (final File source : sources.listFiles())
        {
            if (source.getName().endsWith(".java") && !"PictureHead.java".equals(source.getName())
                && ChatPinsTest.read(JAVA + source.getName()).contains("PictureHead."))
            {
                readers.add(source.getName());
            }
        }
        assertEquals(new TreeSet<>(Arrays.asList("AirFileEntry.java", "AirMessagePopup.java", "AirPhotoCopy.java",
                                                 "ChatGalleryRead.java", "ChatMediaHelper.java",
                                                 "ChatTransferProgressHelper.java",
                                                 "GroupMessageListHolder_file_incoming_state_cancel.java",
                                                 "GroupMessageListHolder_file_outgoing_state_cancel.java",
                                                 "HelperFiletransfer.java", "HelperGeneric.java",
                                                 "MessageListHolder_file_incoming_state_cancel.java",
                                                 "MessageListHolder_file_outgoing_state_cancel.java")),
                     readers);
    }

    @Test
    public void save_names_a_file_by_the_head_of_the_stream_it_copies()
    {
        final String save = ChatPinsTest.body(bare("HelperGeneric.java"),
                                              "staticStringexport_stream_to_public_storage(");
        assertTrue(save.contains("finalInputStreamsource=in.markSupported()?in:newBufferedInputStream(in);"));
        assertTrue(save.contains("?PictureHead.savedAs(display_name,PictureHead.head(source)):null;"));
        assertTrue(save.contains("returnexport_stream_via_mediastore_q(context,source,display_name,mime_type,"
                                 + "is_image,is_video);"));
        assertTrue(save.contains("returnexport_stream_via_legacy_public_dir(context,source,display_name,mime_type,"
                                 + "is_image,is_video);"));
        assertFalse(save.contains("(context,in,display_name"));
    }

    // ---- the viewer's Share and Open in another app ----

    @Test
    public void the_viewer_of_a_persons_picture_named_without_a_type_is_told_the_type_of_its_bytes()
            throws Exception
    {
        final Activity chat = screens.build(Activity.class).setup().get();
        final File kept = file("photo.kqx", jpeg());
        final Message m = theirs(kept, "photo.kqx", kept.length());
        // Drawn by its bytes, as its row shows it before the tap.
        PictureHead.drawnType(app, m);
        settle();

        ChatMediaHelper.openMessageMedia(chat, m, null);
        final Intent opened = viewerStarted(chat);
        assertEquals(kept.getAbsolutePath(), opened.getStringExtra("image_filename"));
        assertEquals("image/jpeg", opened.getStringExtra(ChatMediaHelper.EXTRA_MIME_TYPE));
        assertShares(kept.getAbsolutePath(), "image/jpeg", ImageviewerActivity_SD.shareSource(opened));
        // Its copy saved to the phone under the same name opens so too.
        final File saved = file("photo.kqx", jpeg());
        ChatMediaHelper.openMessageMedia(chat, m, saved.getAbsolutePath());
        final Intent export = viewerStarted(chat);
        assertEquals(saved.getAbsolutePath(), export.getStringExtra("image_filename"));
        assertShares(saved.getAbsolutePath(), "image/jpeg", ImageviewerActivity_SD.shareSource(export));
        // A picture named by its type is told the type of its name, whatever its bytes.
        final File scan = file("scan.png", jpeg());
        ChatMediaHelper.openMessageMedia(chat, theirs(scan, "scan.png", scan.length()), null);
        assertShares(scan.getAbsolutePath(), "image/png", ImageviewerActivity_SD.shareSource(viewerStarted(chat)));
        // The tap reads nothing again: the type is the one kept.
        assertEquals(1, reads.size());
    }

    @Test
    public void the_viewer_of_a_members_picture_named_without_a_type_is_told_the_type_of_its_bytes()
            throws Exception
    {
        final Activity chat = screens.build(Activity.class).setup().get();
        final File kept = file("photo.kqx", jpeg());
        final GroupMessage g = member(kept, "photo.kqx", kept.length(), "8796a5b4c3d2e1f0");
        PictureHead.drawnType(app, g);
        settle();

        ChatMediaHelper.openGroupMessageMedia(chat, g, null);
        final Intent opened = viewerStarted(chat);
        assertEquals(kept.getAbsolutePath(), opened.getStringExtra("image_filename"));
        assertEquals("image/jpeg", opened.getStringExtra(ChatMediaHelper.EXTRA_MIME_TYPE));
        assertShares(kept.getAbsolutePath(), "image/jpeg", ImageviewerActivity_SD.shareSource(opened));
        final File scan = file("scan.png", jpeg());
        ChatMediaHelper.openGroupMessageMedia(chat, member(scan, "scan.png", scan.length(), "c1c2c3c4c5c6c7c8"),
                                              null);
        assertShares(scan.getAbsolutePath(), "image/png", ImageviewerActivity_SD.shareSource(viewerStarted(chat)));
    }

    @Test
    public void share_and_open_in_another_app_of_the_viewer_hand_the_picture_over_as_that_type() throws Exception
    {
        final Activity viewer = screens.build(Words.class).setup().get();
        // A picture of ours picked where it lies, as its opener tells the viewer of it.
        final Uri picked = Uri.parse("content://com.example.documents/document/photo.kqx");
        final Intent opened = new Intent();
        opened.putExtra("image_filename", picked.toString());
        opened.putExtra("storage_frame_work", "1");
        opened.putExtra(ChatMediaHelper.EXTRA_MIME_TYPE, "image/jpeg");

        final ChatFileShare.Source shown = ImageviewerActivity_SD.shareSource(opened);
        final Intent send = handedOver(viewer, shown, ChatFileShare.Action.SHARE);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertEquals("image/jpeg", send.getType());
        assertEquals(picked, send.getParcelableExtra(Intent.EXTRA_STREAM));
        final Intent view = handedOver(viewer, shown, ChatFileShare.Action.VIEW);
        assertEquals(Intent.ACTION_VIEW, view.getAction());
        assertEquals("image/jpeg", view.getType());
        assertEquals(picked, view.getData());
        // Told no type, as by the viewer's other openers: the type of its name, as before.
        opened.removeExtra(ChatMediaHelper.EXTRA_MIME_TYPE);
        assertEquals(NO_TYPE, handedOver(viewer, ImageviewerActivity_SD.shareSource(opened),
                                         ChatFileShare.Action.SHARE).getType());
        opened.putExtra("image_filename", "content://com.example.documents/document/photo.jpg");
        assertEquals("image/jpeg", handedOver(viewer, ImageviewerActivity_SD.shareSource(opened),
                                              ChatFileShare.Action.VIEW).getType());
    }

    @Test
    public void every_way_to_the_photo_viewer_tells_it_the_type_and_its_share_goes_by_it()
    {
        final String media = bare("ChatMediaHelper.java");
        // The five ways to the viewer of a person's photo, and the five to a member's.
        final String person = ChatPinsTest.body(media, "publicstaticvoidopenImageViewer(");
        assertEquals(5, person.split("intent\\.putExtra\\(EXTRA_MIME_TYPE,mimeType\\);", -1).length - 1);
        final String member = ChatPinsTest.body(media, "privatestaticvoidopenGroupImageViewer(");
        assertEquals(5, member.split("launchGroupImageViewerSd\\(", -1).length - 1);
        assertEquals(5, member.split("message\\.sent_timestamp,mimeType\\);", -1).length - 1);
        assertTrue(ChatPinsTest.body(media, "privatestaticvoidlaunchGroupImageViewerSd(").contains(
                "intent.putExtra(EXTRA_MIME_TYPE,mimeType);"));
        // Share and Open in another app, of its More button and of its bottom bar, hand over what shareSource gives.
        final String viewer = bare("ImageviewerActivity_SD.java");
        assertTrue(viewer.contains("finalSupplier<ChatFileShare.Source>shared=()->shareSource(getIntent());"));
        assertEquals(1, viewer.split("newChatFileShare\\.Source\\(", -1).length - 1);
    }

    // ---- helpers ----

    private static String bare(final String name)
    {
        return ChatPinsTest.bare(ChatPinsTest.read(JAVA + name));
    }

    /** The reads asked so far are done, and what they posted to the main thread ran. */
    private static void settle() throws Exception
    {
        FileRowFacts.READER.submit(() -> {
        }).get(20, TimeUnit.SECONDS);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A screen with the app's words (GroupRelayedHistoryTest.AppStrings): the chooser is titled by one of them. */
    public static class Words extends Activity
    {
        @Override
        protected void attachBaseContext(final Context base)
        {
            super.attachBaseContext(new GroupRelayedHistoryTest.AppStrings(base));
        }
    }

    /** The intent of the photo viewer that the last tap started from {@code from}. */
    private static Intent viewerStarted(final Activity from)
    {
        final Intent started = shadowOf(from).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(ImageviewerActivity_SD.class.getName(), started.getComponent().getClassName());
        return started;
    }

    /** What Share or Open in another app of {@code source} gave the system's chooser: the intent of its target. */
    private static Intent handedOver(final Activity from, final ChatFileShare.Source source,
                                     final ChatFileShare.Action action) throws InterruptedException
    {
        final AtomicBoolean done = new AtomicBoolean();
        ChatFileShare.start(from, source, action, null, () -> done.set(true));
        // Made ready on a thread of its own, then handed over on the main thread.
        for (int i = 0; (i < 2000) && !done.get(); i++)
        {
            Thread.sleep(5L);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertTrue(done.get());
        final Intent chooser = shadowOf(from).getNextStartedActivity();
        assertNotNull(chooser);
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        return chooser.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    private static void assertShares(final String path, final String type, final ChatFileShare.Source source)
    {
        assertEquals(path, source.path);
        assertFalse(source.storageFramework);
        assertNull(source.name);
        assertEquals(type, source.mimeType);
    }

    /** Runs {@code work} on a thread of its own, as the gallery's read and a save run; gives back what it gave. */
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

    private static void assertSaved(final String name, final String type, final PictureHead.Saved saved)
    {
        assertEquals(name, saved == null ? null : saved.name);
        assertEquals(type, saved == null ? null : saved.type);
    }

    /** The first bytes of a JPEG (the vectors' kinds), then the rest of a file of 216 bytes. */
    private static byte[] jpeg()
    {
        return withTail(hexed("ffd8ffe000104a464946000101000001"));
    }

    private static byte[] hexed(final String hex)
    {
        return MediaMetadataVectorsTest.hex(hex);
    }

    private static byte[] withTail(final byte[] head)
    {
        final byte[] out = Arrays.copyOf(head, head.length + 200);
        for (int i = head.length; i < out.length; i++)
        {
            out[i] = (byte) (i * 7 + 3);
        }
        return out;
    }

    /** The first bytes of a file as a row reads them. */
    private static byte[] head(final byte[] file)
    {
        return Arrays.copyOf(file, Math.min(file.length, PictureHead.HEAD_BYTES));
    }

    /** An ftyp box: its major brand, a minor version of 0 and its compatible brands. */
    private static byte[] ftyp(final String major, final String... compatible)
    {
        final byte[] out = new byte[16 + 4 * compatible.length];
        out[0] = (byte) (out.length >>> 24);
        out[1] = (byte) (out.length >>> 16);
        out[2] = (byte) (out.length >>> 8);
        out[3] = (byte) out.length;
        put(out, 4, "ftyp");
        put(out, 8, major);
        for (int i = 0; i < compatible.length; i++)
        {
            put(out, 16 + 4 * i, compatible[i]);
        }
        return out;
    }

    private static void put(final byte[] into, final int at, final String brand)
    {
        System.arraycopy(brand.getBytes(StandardCharsets.ISO_8859_1), 0, into, at, 4);
    }

    /** A stream that cannot go back, as one of the encrypted store or of a content URI. */
    private static InputStream unmarked(final byte[] bytes)
    {
        return new FilterInputStream(new ByteArrayInputStream(bytes))
        {
            @Override
            public boolean markSupported()
            {
                return false;
            }
        };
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
