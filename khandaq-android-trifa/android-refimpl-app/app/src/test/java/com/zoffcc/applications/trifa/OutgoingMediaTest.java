package com.zoffcc.applications.trifa;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Color;

import androidx.exifinterface.media.ExifInterface;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static com.zoffcc.applications.trifa.MediaMetadataVectorsTest.hex;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-25, docs/MEDIA-METADATA.md): what the copy for sending of a photo or a video holds, made as the send
 * makes it (OutgoingFilePreparation.copy with OutgoingMedia.finish, as MessageListActivity.copy_prepared_outgoing_file
 * and GroupOutgoingCopy.copy call it): a camera photo picked, a crop by uCrop, a video and a HEIF photo leave without
 * their place, their device and their dates, under a media item's name; a file chosen with File goes byte for byte;
 * a document or a voice note is no media; what cannot be walked is encoded anew or refused; and the ways a send says
 * that it goes as a file reach the copy.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class OutgoingMediaTest
{
    private static final String VECTORS = "../../../tools/media-metadata/media_metadata_vectors.json";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PICKED = "content://media/picker/0/com.android.providers.media.photopicker/media/42";
    private static JsonObject vectors;

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @BeforeClass
    public static void load() throws Exception
    {
        vectors = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                    StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static JsonObject vector(final String section, final int index)
    {
        final JsonArray cases = vectors.getAsJsonArray(section);
        return cases.get(index).getAsJsonObject();
    }

    /** The photo of a phone's camera: GPS, make, model, dates, owner, serials, a thumbnail, XMP, ICC, MPF, a trailer. */
    private static byte[] cameraPhoto()
    {
        return hex(vector("jpeg", 0).get("inHex").getAsString());
    }

    /** The copy for sending of {@code data}, picked as {@code name}, made as the send makes it. */
    private OutgoingFilePreparation.Result send(final byte[] data, final String name, final boolean asFile,
                                                final boolean circle) throws Exception
    {
        final File dir = folder.newFolder();
        final File copy = new File(dir, name);
        assertTrue(copy.createNewFile());
        final OutgoingFilePreparation.Finish finish = OutgoingMedia.finish(null, PICKED, name, asFile, circle);
        final OutgoingFilePreparation.Result result = OutgoingFilePreparation.copy(
                new ByteArrayInputStream(data), OutgoingFilePreparation.partFileFor(copy, 7L), copy,
                200L * 1024L * 1024L, new OutgoingFilePreparation.Job(7L, data.length, null), bytes -> {}, finish);
        // Nothing but the copy is left in its folder: no part file, no scratch, no reserved place it left.
        final String[] left = dir.list();
        assertNotNull(left);
        if (result.outcome == OutgoingFilePreparation.Outcome.DONE)
        {
            assertEquals(Arrays.toString(left), 1, left.length);
            assertEquals(result.file.getName(), left[0]);
            assertEquals(result.bytes, result.file.length());
        }
        else
        {
            assertEquals(Arrays.toString(left), Collections.singletonList(name), Arrays.asList(left));
        }
        return result;
    }

    private static void assertNoPlaceDeviceOrDates(final File file) throws Exception
    {
        final ExifInterface sent = new ExifInterface(file.getAbsolutePath());
        for (final String tag : new String[]{ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE,
                                             ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_DATESTAMP,
                                             ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
                                             ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_DATETIME,
                                             ExifInterface.TAG_DATETIME_ORIGINAL,
                                             ExifInterface.TAG_DATETIME_DIGITIZED,
                                             ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_ARTIST,
                                             ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_CAMERA_OWNER_NAME,
                                             ExifInterface.TAG_BODY_SERIAL_NUMBER, ExifInterface.TAG_LENS_SPECIFICATION,
                                             ExifInterface.TAG_LENS_MODEL, ExifInterface.TAG_MAKER_NOTE,
                                             ExifInterface.TAG_USER_COMMENT, ExifInterface.TAG_IMAGE_UNIQUE_ID})
        {
            assertNull(tag, sent.getAttribute(tag));
        }
        assertFalse(sent.hasThumbnail());
        assertNull(sent.getLatLong());
        final String bytes = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
        for (final String word : new String[]{"Khandaq Phone Co", "KQ-7", "2026:12:01", "2026-12-01", "Amina",
                                              "SN-2026", "harbour", "GPSLatitude", "xmpmeta", "Istanbul", "ftypmp42"})
        {
            assertFalse(word, bytes.contains(word));
        }
    }

    @Test
    public void a_camera_photo_picked_leaves_without_its_place_its_device_or_its_dates() throws Exception
    {
        final byte[] photo = cameraPhoto();
        // As the audit found it on master: the camera's place and device in the picked file.
        final File picked = folder.newFile("IMG_20261201_091530.jpg");
        Files.write(picked.toPath(), photo);
        final ExifInterface before = new ExifInterface(picked.getAbsolutePath());
        assertNotNull(before.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
        assertNotNull(before.getAttribute(ExifInterface.TAG_MAKE));

        final OutgoingFilePreparation.Result result = send(photo, "IMG_20261201_091530.jpg", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertTrue(result.changed);
        assertTrue(result.file.getName(), result.file.getName().matches("photo_[0-9a-f]{8}\\.jpg"));
        final byte[] sent = Files.readAllBytes(result.file.toPath());
        assertArrayEquals(hex(vector("jpeg", 0).get("expectHex").getAsString()), sent);
        assertTrue(MediaMetadata.isClean(sent));
        assertNoPlaceDeviceOrDates(result.file);
        // Which way up it is stays, and its colours.
        assertEquals(6, new ExifInterface(result.file.getAbsolutePath()).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, 0));
        assertTrue(new String(sent, StandardCharsets.ISO_8859_1).contains("ICC_PROFILE"));
    }

    @Test
    public void a_file_chosen_with_file_goes_byte_for_byte_under_its_name() throws Exception
    {
        final byte[] photo = cameraPhoto();
        assertNull(OutgoingMedia.finish(null, PICKED, "IMG_1.jpg", true, false));
        final OutgoingFilePreparation.Result result = send(photo, "IMG_1.jpg", true, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertFalse(result.changed);
        assertEquals("IMG_1.jpg", result.file.getName());
        assertArrayEquals(photo, Files.readAllBytes(result.file.toPath()));
    }

    /**
     * MediaSendPreviewActivity.launchCropEditor: uCrop 2.2.8 compresses the crop as a JPEG and then copies the
     * original's place, device and dates into it (ImageHeaderParser.copyExif); the crop is sent as media.
     */
    @Test
    public void a_crop_by_ucrop_leaves_without_what_ucrop_copied_into_it() throws Exception
    {
        final File original = folder.newFile("camera.jpg");
        Files.write(original.toPath(), cameraPhoto());
        final File cropped = folder.newFile("edit_crop_0_1.jpg");
        final Bitmap pixels = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888);
        pixels.eraseColor(Color.rgb(200, 30, 30));
        final ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        assertTrue(pixels.compress(Bitmap.CompressFormat.JPEG, 90, jpeg));
        Files.write(cropped.toPath(), jpeg.toByteArray());
        com.yalantis.ucrop.util.ImageHeaderParser.copyExif(new ExifInterface(original.getAbsolutePath()), 16, 8,
                                                           cropped.getAbsolutePath());
        final ExifInterface leaked = new ExifInterface(cropped.getAbsolutePath());
        assertNotNull(leaked.getAttribute(ExifInterface.TAG_GPS_LATITUDE));
        assertNotNull(leaked.getAttribute(ExifInterface.TAG_MODEL));

        final OutgoingFilePreparation.Result result = send(Files.readAllBytes(cropped.toPath()),
                                                           "edit_crop_0_1.jpg", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertTrue(result.file.getName().matches("photo_[0-9a-f]{8}\\.jpg"));
        assertNoPlaceDeviceOrDates(result.file);
        assertTrue(MediaMetadata.isClean(Files.readAllBytes(result.file.toPath())));
    }

    @Test
    public void a_video_leaves_without_its_place_its_device_or_its_dates_in_place() throws Exception
    {
        final JsonObject phone = vector("bmff", 0);
        final byte[] video = hex(phone.get("inHex").getAsString());
        final OutgoingFilePreparation.Result result = send(video, "VID_20261201_091530.mov", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertTrue(result.changed);
        // A QuickTime file by its brand.
        assertTrue(result.file.getName(), result.file.getName().matches("video_[0-9a-f]{8}\\.mov"));
        final byte[] sent = Files.readAllBytes(result.file.toPath());
        assertEquals(video.length, sent.length);
        assertArrayEquals(hex(phone.get("expectHex").getAsString()), sent);
        final String text = new String(sent, StandardCharsets.ISO_8859_1);
        for (final String word : new String[]{"+41.0082", "Khandaq Phone Co", "KQ-7", "2026-12-01", "quicktime.make"})
        {
            assertFalse(word, text.contains(word));
        }
    }

    @Test
    public void a_heif_photo_leaves_clean_as_a_heic() throws Exception
    {
        final JsonObject heic = vector("bmff", 5);
        final OutgoingFilePreparation.Result result = send(hex(heic.get("inHex").getAsString()), "IMG_0001.HEIC",
                                                           false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertTrue(result.file.getName(), result.file.getName().matches("photo_[0-9a-f]{8}\\.heic"));
        assertArrayEquals(hex(heic.get("expectHex").getAsString()), Files.readAllBytes(result.file.toPath()));
    }

    /**
     * Version 2 (MED-26, section 3.5.1): a HEIF photo from a phone leaves with its picture alone: its thumbnail, its
     * depth map and its HDR gain map become zeros and hidden, as the vector says.
     */
    @Test
    public void a_heif_photo_leaves_without_its_thumbnail_depth_map_or_gain_map() throws Exception
    {
        final JsonObject heic = vector("heif", 0);
        final byte[] photo = hex(heic.get("inHex").getAsString());
        final OutgoingFilePreparation.Result result = send(photo, "IMG_0002.HEIC", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertTrue(result.changed);
        assertTrue(result.file.getName(), result.file.getName().matches("photo_[0-9a-f]{8}\\.heic"));
        final byte[] sent = Files.readAllBytes(result.file.toPath());
        assertEquals(photo.length, sent.length);
        assertArrayEquals(hex(heic.get("expectHex").getAsString()), sent);
        final String text = new String(sent, StandardCharsets.ISO_8859_1);
        for (final String word : new String[]{"thumbnail with the cropped-out face", "depth map of the scene",
                                              "HDR gain map", "HDRGainMapVersion"})
        {
            assertFalse(word, text.contains(word));
        }
        assertTrue(text.contains("hevc primary picture"));
    }

    @Test
    public void a_circle_keeps_its_name_and_is_cleaned() throws Exception
    {
        final byte[] video = hex(vector("bmff", 3).get("inHex").getAsString());
        final OutgoingFilePreparation.Result result = send(video, "circle_3a0c0003.mp4", false, true);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, result.outcome);
        assertEquals("circle_3a0c0003.mp4", result.file.getName());
        assertArrayEquals(hex(vector("bmff", 3).get("expectHex").getAsString()),
                          Files.readAllBytes(result.file.toPath()));
        // The circle the desktop's encoder wrote is clean already: cleaning it changes nothing.
        final File sample = new File("../../../tools/video-messages/samples/circle_3a0c0003.mp4");
        final File kept = folder.newFile("circle.mp4");
        Files.copy(sample.toPath(), kept.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        assertEquals(MediaMetadata.Cleaned.AS_IT_WAS, MediaMetadata.cleanFile(kept, new File(folder.getRoot(), "x")));
        assertArrayEquals(Files.readAllBytes(sample.toPath()), Files.readAllBytes(kept.toPath()));
    }

    /** A box of an ISO base media file. */
    private static byte[] box(final String type, final byte[]... children)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        int size = 8;
        for (final byte[] child : children)
        {
            size += child.length;
        }
        out.write(size >>> 24);
        out.write(size >>> 16);
        out.write(size >>> 8);
        out.write(size);
        out.write(type.getBytes(StandardCharsets.ISO_8859_1), 0, 4);
        for (final byte[] child : children)
        {
            out.write(child, 0, child.length);
        }
        return out.toByteArray();
    }

    @Test
    public void a_voice_note_a_document_and_a_song_are_no_media() throws Exception
    {
        final byte[] hdlr = box("hdlr", new byte[8], "soun".getBytes(StandardCharsets.ISO_8859_1), new byte[13]);
        // With the times of its movie and a date in its udta, which a cleaning would take: a voice note goes as it is.
        final byte[] times = new byte[100];
        times[4] = (byte) 0xE5;
        times[8] = (byte) 0xE5;
        final byte[] day = "\u00a9day2026-12-01T09:15:30+0300".getBytes(StandardCharsets.ISO_8859_1);
        final byte[] voice = concat(box("ftyp", "M4A \0\0\0\0isom".getBytes(StandardCharsets.ISO_8859_1)),
                                    box("moov", box("mvhd", times), box("trak", box("mdia", hdlr)),
                                        box("udta", day)),
                                    box("mdat", new byte[]{1, 2, 3}));
        assertFalse(MediaMetadata.isClean(voice));
        final OutgoingFilePreparation.Result note = send(voice, "kq_note_1.file.m4a", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, note.outcome);
        assertEquals("kq_note_1.file.m4a", note.file.getName());
        assertArrayEquals(voice, Files.readAllBytes(note.file.toPath()));

        final byte[] pdf = "%PDF-1.7\n1 0 obj << /Author (Amina) >> endobj\n%%EOF\n".getBytes(StandardCharsets.ISO_8859_1);
        final OutgoingFilePreparation.Result document = send(pdf, "report.pdf", false, false);
        assertEquals(OutgoingFilePreparation.Outcome.DONE, document.outcome);
        assertEquals("report.pdf", document.file.getName());
        assertArrayEquals(pdf, Files.readAllBytes(document.file.toPath()));
    }

    private static byte[] concat(final byte[]... parts)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (final byte[] part : parts)
        {
            out.write(part, 0, part.length);
        }
        return out.toByteArray();
    }

    /** A BMP of 4 x 2 pixels, 24 bits, bottom-up. */
    private static byte[] bmp()
    {
        final int rowBytes = 12;
        final int data = rowBytes * 2;
        final java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(54 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 'B').put((byte) 'M').putInt(54 + data).putInt(0).putInt(54);
        b.putInt(40).putInt(4).putInt(2).putShort((short) 1).putShort((short) 24).putInt(0).putInt(data)
         .putInt(2835).putInt(2835).putInt(0).putInt(0);
        for (int k = 0; k < 8; k++)
        {
            b.put((byte) 30).put((byte) 30).put((byte) 200);
        }
        return b.array();
    }

    @Test
    public void a_picture_of_another_kind_is_encoded_anew_and_what_does_not_decode_is_refused() throws Exception
    {
        final File part = folder.newFile(".1.part");
        Files.write(part.toPath(), bmp());
        final Bitmap decoded = OutgoingMedia.decodeUpright(part);
        assertEquals(4, decoded.getWidth());
        final OutgoingFilePreparation.Finished made = OutgoingMedia.prepare(part, OutgoingMedia.Hint.PICTURE, false);
        assertFalse(made.refused);
        assertEquals("photo", made.stem);
        assertEquals("jpg", made.extension);
        final byte[] jpeg = Files.readAllBytes(part.toPath());
        assertEquals(MediaMetadata.Kind.JPEG, MediaMetadata.kindOf(jpeg));
        assertTrue(MediaMetadata.isClean(jpeg));

        final byte[] noise = "not a picture at all, though its name says bmp".getBytes(StandardCharsets.US_ASCII);
        Files.write(part.toPath(), noise);
        assertTrue(OutgoingMedia.prepare(part, OutgoingMedia.Hint.PICTURE, false).refused);

        // In a send: refused, and nothing of it is left but the reserved place, which its end removes with the row.
        final byte[] cut = Arrays.copyOf(noise, noise.length);
        final OutgoingFilePreparation.Result result = send(cut, "IMG_1.jpg", false, false);
        // A name that says a picture: the bytes say no kind the cleaner knows, and they do not decode.
        assertEquals(OutgoingFilePreparation.Outcome.REFUSED, result.outcome);
    }

    /**
     * Section 6 of version 2 (MED-26): a WebM, a Matroska or an AVI video is no media. Each of the vectors otherVideos is
     * refused as it is, so the send offers it as a file; sent as a file, it goes byte for byte under its own name.
     */
    @Test
    public void a_webm_matroska_or_avi_video_is_refused_as_media_and_goes_as_a_file() throws Exception
    {
        final String[] names = {"clip.webm", "clip.mkv", "clip.avi"};
        final JsonArray others = vectors.getAsJsonArray("otherVideos");
        assertEquals(names.length, others.size());
        for (int k = 0; k < names.length; k++)
        {
            final JsonObject one = others.get(k).getAsJsonObject();
            final String what = one.get("what").getAsString();
            final byte[] video = hex(one.get("hex").getAsString());
            final File part = folder.newFile(".other" + k + ".part");
            Files.write(part.toPath(), video);
            final OutgoingFilePreparation.Finished made = OutgoingMedia.prepare(part, OutgoingMedia.Hint.VIDEO, false);
            assertTrue(what, made.refused);
            assertArrayEquals(what, video, Files.readAllBytes(part.toPath()));

            final OutgoingFilePreparation.Result asMedia = send(video, names[k], false, false);
            assertEquals(what, OutgoingFilePreparation.Outcome.REFUSED, asMedia.outcome);
            final OutgoingFilePreparation.Result asFile = send(video, names[k], true, false);
            assertEquals(what, OutgoingFilePreparation.Outcome.DONE, asFile.outcome);
            assertFalse(what, asFile.changed);
            assertEquals(what, names[k], asFile.file.getName());
            assertArrayEquals(what, video, Files.readAllBytes(asFile.file.toPath()));
        }
    }

    @Test
    public void a_video_that_cannot_be_written_again_is_refused() throws Exception
    {
        final File part = folder.newFile(".2.part");
        Files.write(part.toPath(), "FLV\u0001 a flash video".getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(OutgoingMedia.prepare(part, OutgoingMedia.Hint.VIDEO, false).refused);
        // A file with no hint and no kind is no media at all: as it is.
        final OutgoingFilePreparation.Finished plain = OutgoingMedia.prepare(part, OutgoingMedia.Hint.NONE, false);
        assertFalse(plain.refused);
        assertNull(plain.stem);
    }

    @Test
    public void a_picture_is_sampled_down_to_the_pixels_of_one_encoded_anew()
    {
        assertEquals(1, OutgoingMedia.sampleFor(4096, 4096));
        assertEquals(2, OutgoingMedia.sampleFor(8000, 6000));
        assertEquals(4, OutgoingMedia.sampleFor(16000, 9000));
    }

    @Test
    public void a_media_item_is_named_photo_or_video_and_8_hex_digits()
    {
        final String one = OutgoingMedia.mediaName("photo", "jpg");
        final String two = OutgoingMedia.mediaName("photo", "jpg");
        assertTrue(one, one.matches("photo_[0-9a-f]{8}\\.jpg"));
        assertFalse(one.equals(two));
        assertTrue(OutgoingMedia.isMediaName("video_0a1b2c3d.mp4"));
        assertFalse(OutgoingMedia.isMediaName("IMG_20261201_091530.jpg"));
        // The stem and the extension by the bytes: MediaMetadataVectorsTest, vectors "names".
        // The source's hint, by its name when no provider says its type.
        assertEquals(OutgoingMedia.Hint.PICTURE, OutgoingMedia.hintOf(null, "file:///x/IMG_1.JPG", "IMG_1.JPG"));
        assertEquals(OutgoingMedia.Hint.VIDEO, OutgoingMedia.hintOf(null, "file:///x/v.mp4", "v.mp4"));
        assertEquals(OutgoingMedia.Hint.NONE, OutgoingMedia.hintOf(null, "file:///x/notes.pdf", "notes.pdf"));
    }

    @Test
    public void a_send_says_what_goes_as_a_file_on_its_thread_and_hands_it_on()
    {
        assertFalse(OutgoingMedia.goesAsFile(PICKED));
        final Set<String> inner = OutgoingMedia.sendingAsFiles(Collections.singleton(PICKED), () -> {
            assertTrue(OutgoingMedia.goesAsFile(PICKED));
            assertFalse(OutgoingMedia.goesAsFile("content://other"));
            return OutgoingMedia.sendingAsFiles(Collections.singleton("content://other"), () -> {
                assertTrue(OutgoingMedia.goesAsFile(PICKED));
                return OutgoingMedia.asFilesNow();
            });
        });
        assertEquals(2, inner.size());
        assertFalse(OutgoingMedia.goesAsFile(PICKED));
        assertTrue(OutgoingMedia.asFilesNow().isEmpty());
        // Nothing to hand on is no scope at all.
        OutgoingMedia.sendingAsFiles(null, () -> assertTrue(OutgoingMedia.asFilesNow().isEmpty()));
    }

    @Test
    public void the_preview_hands_back_as_files_only_what_was_picked_with_file_and_not_edited()
    {
        final android.net.Uri picked = android.net.Uri.parse(PICKED);
        final android.net.Uri cropped = android.net.Uri.parse("file:///cache/edit_crop_0_1.jpg");
        final android.net.Uri gallery = android.net.Uri.parse("content://media/external/images/media/7");
        final List<android.net.Uri> now = new ArrayList<>(Arrays.asList(picked, cropped, gallery));
        assertEquals(Collections.singletonList(picked),
                     MediaSendPreviewActivity.asFilesOf(now, Collections.singletonList(picked)));
        assertTrue(MediaSendPreviewActivity.asFilesOf(now, null).isEmpty());
        assertTrue(MediaSendPreviewActivity.asFilesOf(Collections.singletonList(cropped),
                                                      Collections.singletonList(picked)).isEmpty());
    }

    @Test
    public void a_forward_of_a_file_goes_as_a_file_and_of_a_photo_or_a_share_as_media()
    {
        final AirForwardSend.Ready pdf = AirForwardSend.Ready.file(new File("notes.pdf"), "notes.pdf");
        final AirForwardSend.Ready photo = AirForwardSend.Ready.file(new File("IMG_1.jpg"), "IMG_1.jpg");
        final AirForwardSend.Ready shared = AirForwardSend.Ready.file(new File("IMG_1"), "IMG_1");
        shared.sharedMedia = true;
        final AirForwardTargets.ChatPlan chat = new AirForwardTargets.ChatPlan(
                "f:AMINA", Arrays.asList(new AirForwardTargets.Send(AirForwardTargets.Send.Kind.FILE, 0, false, ""),
                                         new AirForwardTargets.Send(AirForwardTargets.Send.Kind.FILE, 1, false, ""),
                                         new AirForwardTargets.Send(AirForwardTargets.Send.Kind.FILE, 2, false, "")));
        final List<AirForwardSend.Piece> pieces = AirForwardSend.pieces(chat, Arrays.asList(pdf, photo, shared));
        assertEquals(3, pieces.size());
        assertTrue(pieces.get(0).asFile);
        assertFalse(pieces.get(1).asFile);
        assertFalse(pieces.get(2).asFile);
    }

    /**
     * Found by hand on an emulator: an album to a person drew its photo empty until the chat was opened again. The album
     * drew the rows it had assembled, which still named the copy's reserved place, gone once the copy took a media
     * item's name. Where a file lies now counts in what the album assembles from, and in what makes its grid drawn again.
     */
    @Test
    public void an_album_draws_its_items_where_their_files_lie_now() throws Exception
    {
        final MediaAlbum.Plan plan = MediaAlbum.plan(Arrays.asList("a.jpg", "b.mp4"), Arrays.asList(false, true), null,
                                                     new java.util.Random(7));
        assertNotNull(plan);
        final com.zoffcc.applications.sorm.Message photo = new com.zoffcc.applications.sorm.Message();
        photo.id = 1;
        photo.direction = 1;
        photo.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        photo.ft_id_anchor_hex = plan.itemIds.get(0);
        photo.filename_fullpath = "/outgoing/65d2/IMG_1.jpg";
        final long before = MediaAlbumUi.Index.signatureOf(Collections.singletonList(photo));
        photo.filename_fullpath = "/outgoing/65d2/photo_03a01942.jpg";
        assertFalse(before == MediaAlbumUi.Index.signatureOf(Collections.singletonList(photo)));
        assertTrue(read("MediaAlbumUi.java").contains(
                "return cell.here + \"|\" + cell.stateText() + \"|\" + cell.path + \"|\" + reactionsOf(row);"));
    }

    /** Every way a copy for sending is made takes what makes it media, decided on the thread of its send. */
    @Test
    public void the_copies_for_sending_are_made_media_and_the_choices_of_file_reach_them() throws Exception
    {
        final String chat = read("MessageListActivity.java");
        final String prepare = body(chat, "private static long prepare_outgoing_file(");
        final int decided = prepare.indexOf("OutgoingMedia.finish(");
        assertTrue(prepare, decided > 0 && decided < prepare.indexOf("OUTGOING_COPY_EXEC.execute("));
        assertTrue(prepare, prepare.contains("OutgoingMedia.goesAsFile(filepath)"));
        assertTrue(body(chat, "private static void copy_prepared_outgoing_file(").contains("}, finish);"));
        final String end = body(chat, "private static void end_prepared_outgoing_file(");
        assertTrue(end, end.contains("OutgoingMedia.offerAsFile(app, filepath, m.tox_friendpubkey, null);"));
        assertTrue(body(chat, "private static boolean queue_prepared_outgoing_file(").contains(
                ".file_name(file.getName())"));

        final String group = read("GroupMessageListActivity.java");
        final int groupDecided = group.indexOf("final OutgoingFilePreparation.Finish finish = OutgoingMedia.finish(");
        final int groupCopy = group.indexOf("GroupOutgoingCopy.copy(m, filepath, filename, copy, size_at_send,");
        assertTrue(groupDecided > 0 && groupCopy > groupDecided);
        assertTrue(group.contains("GroupOutgoingCopy.renamed(m, copied.file,"));
        assertTrue(flat(read("GroupOutgoingCopy.java")).contains(
                "job, bytes -> HelperGroup.notify_group_file_prepare_progress(m.group_identifier, m.msg_id_hash),"
                + " finish);"));

        // File picks a file, through the preview too; the forward of a file is one.
        final String both = flat(chat + group);
        assertEquals(1, count(both, "launchPreviewIfNeeded(this, data, MediaSendPreviewHelper.TARGET_FRIEND, friendnum,"
                                    + " null, true, true))"));
        assertEquals(1, count(both, "launchPreviewIfNeeded(this, data, MediaSendPreviewHelper.TARGET_GROUP, -1,"
                                    + " group_id, true, true))"));
        assertEquals(2, count(chat + group, "OutgoingMedia.sendingAsFiles(java.util.Collections.singleton("
                                            + "data.getData()),"));
        assertEquals(2, count(read("AirForwardSend.java"), "OutgoingMedia.sendingAsFiles(piece.asFile ? uris : null,"));
        assertEquals(3, count(read("MediaSendPreviewHelper.java"), "OutgoingMedia.sendingAsFiles(asFiles,"));
        // And the choice crosses each thread a send goes on: taken before the hop, handed on after it.
        final String queue = flat(read("OutgoingAttachmentQueue.java"));
        assertEquals(2, count(queue, "final java.util.Set<String> asFiles = OutgoingMedia.asFilesNow();"));
        assertTrue(queue.contains("OutgoingMedia.sendingAsFiles(asFiles, () -> stageFriendBatch(appContext, uris,"));
        assertTrue(queue.contains("OutgoingMedia.sendingAsFiles(asFiles, () -> stageGroupBatch(appContext, uris,"));
        assertEquals(1, count(chat, "final java.util.Set<String> as_files = OutgoingMedia.asFilesNow();"));
        assertTrue(flat(chat).contains("OutgoingMedia.sendingAsFiles(as_files, () -> MediaAlbumSend.writing(album_item,"));
        assertEquals(1, count(group, "final java.util.Set<String> as_files = OutgoingMedia.asFilesNow();"));
        assertEquals(2, count(flat(group), "OutgoingMedia.sendingAsFiles(as_files, () -> { return add_outgoing_file("));
        assertTrue(read("CircleRecorder.java").contains("MediaMetadata.cleanFile(file,"));
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ").replace("( ", "(").replace(" )", ")");
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String body(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name) throws Exception
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File file = new File(root + JAVA + name);
            if (file.exists())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name);
    }
}
