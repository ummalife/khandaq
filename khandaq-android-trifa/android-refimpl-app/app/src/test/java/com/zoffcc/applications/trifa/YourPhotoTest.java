package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Looper;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo"): a person's photo on Android, on real pixels made by
 * this test (never a photo of a device): a picture with EXIF orientation 6 comes out upright at the kept size, by
 * ImageDecoder (API 28 and up) and by BitmapFactory with ExifInterface (26 and 27); a picture with EXIF (a GPS place, a
 * date, a camera), an ICC profile and a comment is written clean and within 1.5 MB; a large noisy picture walks the
 * ladder; transparency is laid on white; a picture that does not decode says so. Then the folder: out of the encrypted
 * backup (a .kbk made with a photo applied holds no byte of it) and of every system backup; a crash between the rename
 * and the document is cleaned by the next sweep; Restore, Reset for this chat, a chat that goes and a replaced photo
 * leave no file; a document naming a missing file draws none and keeps its entry. The screen: the Your photo tile last,
 * a new photo with a new id starting as photo_entry says, Dim on one side, the samples taken again with the blur, Apply
 * writing the file, the document with the samples, and the sweep; the words; nothing logged with a path or an id.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class YourPhotoTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final int RED = 0xffe02020;
    private static final int BLUE = 0xff2040c0;

    private File temp;
    private KqPhotoFolder folder;

    @Before
    public void setUp() throws IOException
    {
        ProfileAppearance.close();
        ShadowLog.clear();
        temp = Files.createTempDirectory("kq-photo-test").toFile();
        folder = KqPhotoFolder.of(ApplicationProvider.getApplicationContext());
        clear(folder.dir);
    }

    @After
    public void tearDown()
    {
        ProfileAppearance.close();
        clear(folder.dir);
        clear(temp);
    }

    private static void clear(final File file)
    {
        final File[] inside = file.listFiles();
        if (inside != null)
        {
            for (final File each : inside)
            {
                clear(each);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private ProfileAppearanceTest.Row open(final String json)
    {
        final ProfileAppearanceTest.Row row = new ProfileAppearanceTest.Row(json);
        ProfileAppearance.usePhotos(folder);
        ProfileAppearance.open(row, null, false);
        return row;
    }

    // ---- pictures made by the test ----

    /** A picture: red in its top left quarter, blue elsewhere (in the stored, unturned coordinates). */
    private static Bitmap quarters(final int width, final int height)
    {
        final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(BLUE);
        final Paint red = new Paint();
        red.setColor(RED);
        new Canvas(bitmap).drawRect(0, 0, width / 2f, height / 2f, red);
        return bitmap;
    }

    private static byte[] jpeg(final Bitmap bitmap, final int quality)
    {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out));
        return out.toByteArray();
    }

    private static void be16(final ByteArrayOutputStream out, final int value)
    {
        out.write((value >> 8) & 0xff);
        out.write(value & 0xff);
    }

    private static void be32(final ByteArrayOutputStream out, final int value)
    {
        be16(out, (value >>> 16) & 0xffff);
        be16(out, value & 0xffff);
    }

    /** An IFD entry: its tag, type, count and its value or the offset of its value. */
    private static void entry(final ByteArrayOutputStream out, final int tag, final int type, final int count,
                              final int value)
    {
        be16(out, tag);
        be16(out, type);
        be32(out, count);
        be32(out, value);
    }

    /**
     * An EXIF block made by the test (big endian TIFF): IFD0 with a camera (Make, Model), the orientation, a date, and
     * a GPS IFD with a place (latitude, longitude, the date of the fix).
     */
    static byte[] exif(final int orientation)
    {
        final byte[] make = "TestCam\0".getBytes(StandardCharsets.US_ASCII);
        final byte[] model = "Probe 1\0".getBytes(StandardCharsets.US_ASCII);
        final byte[] date = "2026:12:06 08:00:00\0".getBytes(StandardCharsets.US_ASCII);
        final byte[] gpsDate = "2026:12:06\0\0".getBytes(StandardCharsets.US_ASCII);
        final int ifd0 = 8;
        final int ifd0Size = 2 + 5 * 12 + 4;
        final int makeAt = ifd0 + ifd0Size;
        final int modelAt = makeAt + make.length;
        final int dateAt = modelAt + model.length;
        final int gps = dateAt + date.length;
        final int gpsSize = 2 + 5 * 12 + 4;
        final int latAt = gps + gpsSize;
        final int lonAt = latAt + 24;
        final int gpsDateAt = lonAt + 24;
        final ByteArrayOutputStream tiff = new ByteArrayOutputStream();
        tiff.write('M');
        tiff.write('M');
        be16(tiff, 42);
        be32(tiff, ifd0);
        be16(tiff, 5);
        entry(tiff, 0x010F, 2, make.length, makeAt);
        entry(tiff, 0x0110, 2, model.length, modelAt);
        be16(tiff, 0x0112);
        be16(tiff, 3);
        be32(tiff, 1);
        be16(tiff, orientation);
        be16(tiff, 0);
        entry(tiff, 0x0132, 2, date.length, dateAt);
        entry(tiff, 0x8825, 4, 1, gps);
        be32(tiff, 0);
        tiff.write(make, 0, make.length);
        tiff.write(model, 0, model.length);
        tiff.write(date, 0, date.length);
        be16(tiff, 5);
        entry(tiff, 0x0001, 2, 2, 'N' << 24);
        entry(tiff, 0x0002, 5, 3, latAt);
        entry(tiff, 0x0003, 2, 2, 'E' << 24);
        entry(tiff, 0x0004, 5, 3, lonAt);
        entry(tiff, 0x001D, 2, 11, gpsDateAt);
        be32(tiff, 0);
        for (final int[] rational : new int[][]{{12, 1}, {34, 1}, {56, 1}, {65, 1}, {43, 1}, {21, 1}})
        {
            be32(tiff, rational[0]);
            be32(tiff, rational[1]);
        }
        tiff.write(gpsDate, 0, gpsDate.length);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] head = "Exif\0\0".getBytes(StandardCharsets.US_ASCII);
        out.write(head, 0, head.length);
        final byte[] body = tiff.toByteArray();
        out.write(body, 0, body.length);
        return out.toByteArray();
    }

    /** A JPEG segment: its marker, its length and its payload. */
    private static void segment(final ByteArrayOutputStream out, final int marker, final byte[] payload)
    {
        out.write(0xFF);
        out.write(marker);
        be16(out, payload.length + 2);
        out.write(payload, 0, payload.length);
    }

    /**
     * A JPEG of {@code bitmap} with, right after SOI, EXIF (the orientation, a camera, a date, a GPS place), an ICC
     * profile and a comment, as a camera's file carries them.
     */
    static byte[] withMetadata(final Bitmap bitmap, final int orientation)
    {
        final byte[] plain = jpeg(bitmap, 92);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(plain, 0, 2);
        segment(out, 0xE1, exif(orientation));
        final ByteArrayOutputStream icc = new ByteArrayOutputStream();
        final byte[] tag = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);
        icc.write(tag, 0, tag.length);
        icc.write(1);
        icc.write(1);
        final byte[] profile = new byte[132];
        Arrays.fill(profile, (byte) 7);
        icc.write(profile, 0, profile.length);
        segment(out, 0xE2, icc.toByteArray());
        segment(out, 0xFE, "made by a test camera".getBytes(StandardCharsets.US_ASCII));
        out.write(plain, 2, plain.length - 2);
        return out.toByteArray();
    }

    /**
     * A picture decoded as on API 28 and up, by ImageDecoder at the kept size (from its bytes: Robolectric's native
     * ImageDecoder reads no file descriptor, the ContentResolver's way on a phone; the emulator pass uses that one).
     */
    private static Bitmap decoded(final byte[] data, final int screenLongest) throws IOException
    {
        return KqPhotoPictures.opaque(KqPhotoPictures.decodeTargeted(ImageDecoder.createSource(ByteBuffer.wrap(data)),
                                                                     screenLongest));
    }

    private File file(final String name, final byte[] data) throws IOException
    {
        final File out = new File(temp, name);
        try (FileOutputStream stream = new FileOutputStream(out))
        {
            stream.write(data);
        }
        return out;
    }

    private static boolean contains(final byte[] data, final byte[] part)
    {
        outer:
        for (int i = 0; i + part.length <= data.length; i++)
        {
            for (int k = 0; k < part.length; k++)
            {
                if (data[i + k] != part[k])
                {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean contains(final byte[] data, final String text)
    {
        return contains(data, text.getBytes(StandardCharsets.US_ASCII));
    }

    private static boolean near(final int expected, final int actual, final int within)
    {
        return Math.abs(((expected >> 16) & 0xff) - ((actual >> 16) & 0xff)) <= within
               && Math.abs(((expected >> 8) & 0xff) - ((actual >> 8) & 0xff)) <= within
               && Math.abs((expected & 0xff) - (actual & 0xff)) <= within;
    }

    /** Red where the quarter turned by orientation 6 lies (the top right of the upright picture), blue elsewhere. */
    private static void assertUprightQuarter(final String what, final Bitmap upright)
    {
        final int w = upright.getWidth();
        final int h = upright.getHeight();
        assertTrue(what + ": the red quarter at the top right",
                   near(RED, upright.getPixel(w * 3 / 4, h / 4), 40));
        assertTrue(what + ": blue at the top left", near(BLUE, upright.getPixel(w / 4, h / 4), 40));
        assertTrue(what + ": blue at the bottom", near(BLUE, upright.getPixel(w * 3 / 4, h * 3 / 4), 40));
    }

    // ---- orientation and size ----

    @Test
    public void a_picture_with_exif_orientation_6_comes_out_upright_at_the_kept_size_by_image_decoder()
            throws IOException
    {
        // Stored 600 by 400, turned a quarter: upright 400 by 600, kept at 200 by 300 for a screen of 300 pixels.
        final byte[] picture = withMetadata(quarters(600, 400), 6);
        final Bitmap kept = decoded(picture, 300);
        assertEquals(200, kept.getWidth());
        assertEquals(300, kept.getHeight());
        assertUprightQuarter("ImageDecoder", kept);
        // Never enlarged: a screen larger than the picture keeps it at its own size, upright.
        final Bitmap whole = decoded(picture, 4000);
        assertArrayEquals(new int[]{400, 600}, new int[]{whole.getWidth(), whole.getHeight()});
        assertUprightQuarter("whole", whole);
    }

    @Test
    @Config(sdk = 27)
    public void a_picture_with_exif_orientation_6_comes_out_upright_at_the_kept_size_on_api_27() throws IOException
    {
        final File picture = file("turned.jpg", withMetadata(quarters(600, 400), 6));
        final Context context = ApplicationProvider.getApplicationContext();
        final Bitmap kept = KqPhotoPictures.decode(context.getContentResolver(), Uri.fromFile(picture), 300);
        assertEquals(200, kept.getWidth());
        assertEquals(300, kept.getHeight());
        assertUprightQuarter("BitmapFactory and ExifInterface", kept);
        // Sampled down by inSampleSize first, then scaled to the kept size: a large one too.
        final File large = file("large.jpg", withMetadata(quarters(2400, 1600), 6));
        final Bitmap small = KqPhotoPictures.decode(context.getContentResolver(), Uri.fromFile(large), 600);
        assertArrayEquals(new int[]{400, 600}, new int[]{small.getWidth(), small.getHeight()});
        assertUprightQuarter("sampled", small);
    }

    @Test
    public void every_orientation_turns_a_picture_upright()
    {
        // The matrix of each orientation takes the stored corners to the upright ones (the picture 4 by 2).
        final float[][] expected = {
                {0, 0, 4, 2}, {4, 0, 0, 2}, {4, 2, 0, 0}, {0, 2, 4, 0},
                {0, 0, 2, 4}, {2, 0, 0, 4}, {2, 4, 0, 0}, {0, 4, 2, 0}};
        for (int orientation = 1; orientation <= 8; orientation++)
        {
            final float[] corners = {0.5f, 0.5f, 3.5f, 1.5f};
            KqPhotoPictures.orientation(orientation, 4, 2).mapPoints(corners);
            final float[] want = expected[orientation - 1];
            final int[] upright = KqPhoto.orientedSize(4, 2, orientation);
            for (int i = 0; i < 4; i++)
            {
                final float centre = want[i] == 0 ? 0.5f : want[i] - 0.5f;
                assertEquals("orientation " + orientation + " point " + i, centre, corners[i], 1e-4);
            }
            assertTrue(upright[0] > 0 && upright[1] > 0);
        }
    }

    // ---- nothing but the pixels, within the most bytes ----

    @Test
    public void a_picture_with_exif_a_place_and_an_icc_profile_is_written_clean_and_within_the_most_bytes()
            throws Exception
    {
        final byte[] camera = withMetadata(quarters(1200, 800), 6);
        // What the picture carried: the place, the date, the camera, the profile, the comment.
        assertTrue(contains(camera, "Exif"));
        assertTrue(contains(camera, "TestCam"));
        assertTrue(contains(camera, "2026:12:06"));
        assertTrue(contains(camera, "ICC_PROFILE"));
        assertTrue(KqPhoto.jpegMarkers(camera).contains("APP1"));
        final ExifInterface before = new ExifInterface(new java.io.ByteArrayInputStream(camera));
        assertTrue("the test's place is there", before.getLatLong(new float[2]));

        final Bitmap kept = decoded(camera, 1000);
        final Bitmap blurred = Bitmap.createBitmap(kept.getWidth(), kept.getHeight(), Bitmap.Config.ARGB_8888);
        KqPhotoPictures.blurInto(kept, blurred, 6);
        final KqPhoto.Encoded encoded = KqPhotoPictures.encode(blurred);

        // Written by Apply as the profile writes it: the file, the document, the sweep.
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final String id = KqPhoto.newId(new java.security.SecureRandom());
        assertTrue(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry(id, null),
                                                KqPhoto.sampleWords(KqPhotoPictures.samples(blurred)), encoded.data));
        final File written = folder.file(id);
        assertTrue(written.isFile());
        final byte[] data = Files.readAllBytes(written.toPath());
        assertTrue("clean: " + KqPhoto.jpegMarkers(data), KqPhoto.jpegIsClean(data));
        assertTrue("within 1.5 MB: " + data.length, data.length <= KqBackgroundTokens.PHOTO_MOST_BYTES);
        assertEquals("APP0", KqPhoto.jpegMarkers(data).get(1));
        for (final String gone : new String[]{"Exif", "TestCam", "Probe 1", "2026:12:06", "ICC_PROFILE",
                                              "made by a test camera"})
        {
            assertFalse("no " + gone, contains(data, gone));
        }
        final ExifInterface after = new ExifInterface(written.getPath());
        assertFalse("no place", after.getLatLong(new float[2]));
        assertNull("no camera", after.getAttribute(ExifInterface.TAG_MAKE));
        assertNull("no date", after.getAttribute(ExifInterface.TAG_DATETIME));
        assertEquals("nothing to turn", ExifInterface.ORIENTATION_UNDEFINED,
                     after.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED));
        // Upright as kept: it reads back at its size, the red quarter at the top right.
        final Bitmap back = android.graphics.BitmapFactory.decodeFile(written.getPath());
        assertArrayEquals(new int[]{kept.getWidth(), kept.getHeight()}, new int[]{back.getWidth(), back.getHeight()});
        assertUprightQuarter("the written file", back);
        assertEquals("the document names it", KqBackground.PHOTO, new JSONObject(row.json)
                .getJSONObject("background").getString("kind"));
    }

    @Test
    public void the_encoders_own_profile_is_taken_out_too() throws IOException
    {
        // Whatever the platform's encoder adds (Skia writes an ICC profile for an sRGB bitmap), the file is clean.
        final byte[] raw = jpeg(quarters(64, 64), 85);
        final byte[] cleaned = KqPhoto.clean(raw);
        assertTrue(KqPhoto.jpegMarkers(raw) + " -> " + KqPhoto.jpegMarkers(cleaned), KqPhoto.jpegIsClean(cleaned));
        assertNotNull("it still decodes", android.graphics.BitmapFactory.decodeByteArray(cleaned, 0, cleaned.length));
    }

    @Test
    public void a_large_noisy_picture_walks_the_ladder() throws IOException
    {
        final int width = 2560;
        final int height = 1920;
        final Bitmap noise = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final Random random = new Random(16);
        final int[] row = new int[width];
        for (int y = 0; y < height; y++)
        {
            for (int x = 0; x < width; x++)
            {
                row[x] = 0xff000000 | random.nextInt(0x1000000);
            }
            noise.setPixels(row, 0, width, 0, y, width, 1);
        }
        final KqPhoto.Encoded encoded = KqPhotoPictures.encode(noise);
        final List<KqPhoto.Attempt> attempts = KqPhoto.jpegAttempts(width, height);
        assertTrue("more than one attempt: " + encoded.tried, encoded.tried > 1);
        assertEquals(attempts.get(encoded.tried - 1), encoded.attempt);
        assertTrue("within 1.5 MB, or the last attempt: " + encoded.data.length + " at " + encoded.attempt,
                   encoded.data.length <= KqBackgroundTokens.PHOTO_MOST_BYTES || encoded.tried == attempts.size());
        assertTrue(KqPhoto.jpegIsClean(encoded.data));
        final Bitmap back = android.graphics.BitmapFactory.decodeByteArray(encoded.data, 0, encoded.data.length);
        assertArrayEquals(new int[]{encoded.attempt.width, encoded.attempt.height},
                          new int[]{back.getWidth(), back.getHeight()});
    }

    @Test
    public void a_picture_with_transparency_is_laid_on_white() throws IOException
    {
        final Bitmap clear = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888);
        clear.eraseColor(0x00000000);
        final Paint red = new Paint();
        red.setColor(RED);
        new Canvas(clear).drawRect(0, 0, 20, 40, red);
        final ByteArrayOutputStream png = new ByteArrayOutputStream();
        assertTrue(clear.compress(Bitmap.CompressFormat.PNG, 100, png));
        final Bitmap kept = decoded(png.toByteArray(), 100);
        assertFalse(kept.hasAlpha());
        assertEquals(0xffffffff, kept.getPixel(30, 20));
        assertTrue(near(RED, kept.getPixel(10, 20), 4));
    }

    @Test
    @Config(sdk = 27)
    public void a_picture_that_does_not_decode_says_so() throws IOException
    {
        final byte[] junk = new byte[2048];
        new Random(3).nextBytes(junk);
        final ContextHolder holder = new ContextHolder();
        for (final byte[] data : new byte[][]{junk, new byte[0]})
        {
            final File picture = file("junk.jpg", data);
            try
            {
                KqPhotoPictures.decode(holder.context.getContentResolver(), Uri.fromFile(picture), 1000);
                fail("not a picture");
            }
            catch (IOException expected)
            {
                assertEquals("the step only", "decode", expected.getMessage());
            }
        }
    }

    private static final class ContextHolder
    {
        final Context context = ApplicationProvider.getApplicationContext();
    }

    // ---- the folder ----

    @Test
    public void the_folder_is_out_of_the_encrypted_backup_and_of_every_system_backup() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        // Where it lives: wallpapers/main under noBackupFilesDir, outside what a .kbk copies (the database, the store).
        assertEquals(new File(new File(context.getNoBackupFilesDir(), "wallpapers"), "main"), folder.dir);
        // A .kbk of version 2 (PRF-02) holds the photos only when Include my photos was on (off as the sheet opens);
        // a version 1 file, which this test writes below, copied the database and the store whole.
        final String copier = BubbleTokens.read(JAVA + "PasswordBackupHelper.java");
        assertTrue(copier.contains("lastChoices = new BackupExport.Choices(true, false);"));
        assertTrue(copier.contains("withSwitch(false, (button, checked) -> include[1] = checked);"));
        assertTrue(BubbleTokens.read(JAVA + "BackupExport.java").contains("final byte[] look = source.look(choices.photos);"));
        final File[] backedUp = {new File(context.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME),
                                 new File(context.getDir("vfs", Context.MODE_PRIVATE), MainActivity.MAIN_VFS_NAME)};
        for (final File file : backedUp)
        {
            assertFalse(folder.dir.getCanonicalPath().startsWith(file.getParentFile().getCanonicalPath()));
        }
        // A backup made with a photo applied holds no byte of it.
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final Bitmap kept = quarters(800, 600);
        final byte[] photo = KqPhotoPictures.encode(kept).data;
        final String id = "0123456789abcdef";
        assertTrue(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry(id, null),
                                                new String[]{"#101418", "#f4f0e8"}, photo));
        for (final File file : backedUp)
        {
            assertTrue(file.getParentFile().isDirectory() || file.getParentFile().mkdirs());
            final byte[] filler = new byte[4096];
            new Random(file.getName().length()).nextBytes(filler);
            Files.write(file.toPath(), filler);
        }
        final ByteArrayOutputStream backup = new ByteArrayOutputStream();
        BackupHelper.writeBackup(backup, "passphrase".toCharArray(), 0L, 1, "db-key", new byte[64], backedUp[0],
                                 backedUp[1], null);
        final byte[] kbk = backup.toByteArray();
        assertTrue(kbk.length > 8000);
        for (int at = 0; at + 32 <= photo.length; at += 256)
        {
            assertFalse("no part of the photo at " + at, contains(kbk, Arrays.copyOfRange(photo, at, at + 32)));
        }
        // The system's backups: allowBackup stays false, data_extraction_rules as it is.
        final String manifest = BubbleTokens.read("src/main/AndroidManifest.xml");
        assertTrue(manifest.contains("android:allowBackup=\"false\""));
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""));
    }

    @Test
    public void a_crash_between_the_rename_and_the_document_is_cleaned_by_the_next_sweep() throws Exception
    {
        final String kept = "0123456789abcdef";
        final byte[] photo = KqPhotoPictures.encode(quarters(80, 60)).data;
        folder.write(kept, photo);
        open("{\"format\":\"khandaq-appearance\",\"background\":{\"kind\":\"photo\",\"photo\":\"" + kept + "\"}}");
        // A write cut after the rename (a file no entry names) and one cut before it (the .part).
        folder.write("fedcba9876543210", photo);
        Files.write(new File(folder.dir, "00000000000000ff.jpg.part").toPath(), photo);
        Files.write(new File(folder.dir, "notes.txt").toPath(), new byte[]{1});
        assertEquals(4, folder.names().size());
        ProfileAppearance.close();
        open("{\"format\":\"khandaq-appearance\",\"background\":{\"kind\":\"photo\",\"photo\":\"" + kept + "\"}}");
        assertEquals("the next opening swept them", java.util.Collections.singletonList(kept + ".jpg"),
                     folder.names());
    }

    @Test
    public void restore_reset_a_chat_that_goes_and_a_replaced_photo_leave_no_file() throws Exception
    {
        final byte[] photo = KqPhotoPictures.encode(quarters(80, 60)).data;
        final String[] samples = {"#101418", "#f4f0e8"};
        final ProfileAppearanceTest.Row row = open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final String a = "a000000000000001";
        final String b = "b000000000000002";
        final String c = "c000000000000003";
        final String d = "d000000000000004";
        assertTrue(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry(a, null), samples, photo));
        assertEquals(java.util.Collections.singletonList(a + ".jpg"), folder.names());
        // A replaced photo goes.
        assertTrue(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry(b, null), samples, photo));
        assertEquals(java.util.Collections.singletonList(b + ".jpg"), folder.names());
        // Reset for this chat takes its photo.
        assertTrue(ProfileAppearance.applyPhoto(KEY, KqBackground.photoEntry(c, null), samples, photo));
        assertEquals(Arrays.asList(b + ".jpg", c + ".jpg"), folder.names());
        assertTrue(ProfileAppearance.resetChatBackground(KEY));
        assertEquals(java.util.Collections.singletonList(b + ".jpg"), folder.names());
        // A chat that goes takes its photo.
        assertTrue(ProfileAppearance.applyPhoto(KEY, KqBackground.photoEntry(d, null), samples, photo));
        ProfileAppearance.chatGone(KEY.toLowerCase(Locale.ROOT));
        assertEquals(java.util.Collections.singletonList(b + ".jpg"), folder.names());
        // Another wallpaper over a photo takes it; so does Restore default appearance.
        assertTrue(ProfileAppearance.applyChatBackground(KEY, KqBackground.Background.pattern("dots", 0.5, 1, 0)));
        assertTrue(ProfileAppearance.applyPhoto(KEY, KqBackground.photoEntry(c, null), samples, photo));
        assertTrue(ProfileAppearance.applyChatBackground(KEY, KqBackground.Background.gradient("linear", 0)));
        assertEquals(java.util.Collections.singletonList(b + ".jpg"), folder.names());
        ProfileAppearance.restoreDefaults();
        assertTrue("Restore deletes every photo", folder.names().isEmpty());
        assertFalse(new JSONObject(row.json).has("background"));
    }

    @Test
    public void two_entries_may_name_one_file_and_it_stays_while_one_does() throws Exception
    {
        final byte[] photo = KqPhotoPictures.encode(quarters(80, 60)).data;
        final String a = "a000000000000001";
        folder.write(a, photo);
        open("{\"format\":\"khandaq-appearance\",\"background\":{\"kind\":\"photo\",\"photo\":\"" + a + "\"},"
             + "\"chats\":{\"" + KEY + "\":{\"kind\":\"photo\",\"photo\":\"" + a + "\"}}}");
        assertTrue(ProfileAppearance.resetChatBackground(KEY));
        assertEquals(java.util.Collections.singletonList(a + ".jpg"), folder.names());
    }

    @Test
    public void a_document_naming_a_missing_file_draws_none_and_keeps_its_entry() throws Exception
    {
        final String json = "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":{\"kind\":\"photo\","
                            + "\"photo\":\"0123456789abcdef\",\"dim\":0.2},\"chats\":{\"" + KEY
                            + "\":{\"kind\":\"photo\",\"photo\":\"fedcba9876543210\"}}}";
        final ProfileAppearanceTest.Row row = open(json);
        assertEquals(KqBackground.Background.none(), ProfileAppearance.background());
        final KqBackground.Resolved chat = ProfileAppearance.chatBackground(KEY);
        assertEquals("the chat's own scope", KqBackground.SCOPE_CHAT, chat.scope);
        assertEquals(KqBackground.Background.none(), chat.background);
        final Context en = ChatWallpaperTest.words("values", Locale.ENGLISH);
        assertEquals("the row says None", "None", AirWallpapers.value(en, ProfileAppearance.background()));
        assertEquals("the dossier says None", "None", AirWallpapers.dossierValue(en, chat));
        // The conversation draws its plain ground.
        final View log = new View(ApplicationProvider.getApplicationContext());
        final int[] light = KqDerive.themePalette("air", "light").colors;
        KqWallpaper.place(log, ProfileAppearance.chatBackground(KEY).background, light, "light", 2f, 1000);
        assertEquals(light[KqDerive.index("chat-ground")], ((ColorDrawable) log.getBackground()).getColor());
        // The screen opens on None, the Your photo tile empty; the entry stays as written.
        final AirWallpapers screen = AirWallpapers.open(false);
        assertEquals(AirWallpapers.TILE_NONE, screen.chosenTile());
        assertFalse(screen.hasPhoto());
        assertFalse(screen.changed());
        assertEquals(json, row.json);
        assertTrue("its entry stays", new JSONObject(row.json).getJSONObject("background").has("photo"));
        // With the file here, it draws.
        folder.write("0123456789abcdef", KqPhotoPictures.encode(quarters(80, 60)).data);
        assertEquals(KqBackground.PHOTO, ProfileAppearance.background().kind);
        assertEquals("Your photo", AirWallpapers.value(en, ProfileAppearance.background()));
    }

    // ---- the screen ----

    private static final int[] QUIET = {0xff9aa0a6, 0xffa6acb2};

    @Test
    public void the_your_photo_tile_is_last_and_a_new_photo_starts_as_photo_entry_with_a_new_id() throws Exception
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":{\"kind\":\"photo\","
             + "\"photo\":\"0123456789abcdef\",\"dim\":{\"light\":0.1,\"dark\":0.5},\"samples\":[\"#9AA0A6\","
             + "\"#a6acb2\"]}}");
        folder.write("0123456789abcdef", KqPhotoPictures.encode(quarters(80, 60)).data);
        final AirWallpapers every = AirWallpapers.open(false);
        assertEquals(13, every.tileCount());
        assertEquals("Your photo last", 12, every.photoTile());
        assertEquals("the screen opens on the photo", every.photoTile(), every.chosenTile());
        assertTrue(every.hasPhoto());
        assertTrue(every.photoStored());
        assertFalse("its blur is the file's", every.canBlur());
        assertArrayEquals("the samples its entry keeps", QUIET, every.photoSamples());
        final Context en = ChatWallpaperTest.words("values", Locale.ENGLISH);
        assertEquals("Your photo", every.name(en, every.photoTile()));
        assertEquals("Radial", every.name(en, AirWallpapers.TILE_RADIAL));

        // A new photo: a new id, the dim of the photo it replaces, blur 0; nothing written.
        every.pickPhoto("a1b2c3d4e5f60718", QUIET);
        assertEquals("a1b2c3d4e5f60718", every.written().photo);
        assertEquals(0.1, every.written().dimLight, 0);
        assertEquals(0.5, every.written().dimDark, 0);
        assertEquals(0, every.written().blur);
        assertTrue(every.canBlur());
        assertTrue(every.needsFile());
        assertTrue(every.changed());
        every.pickPhoto("0f0f0f0f0f0f0f0f", QUIET);
        assertEquals("another pick, another id", "0f0f0f0f0f0f0f0f", every.written().photo);

        // A chat's screen: Solid colour, then Your photo.
        final AirWallpapers chat = AirWallpapers.openChat(KEY, false);
        assertEquals(14, chat.tileCount());
        assertEquals(AirWallpapers.TILE_SOLID + 1, chat.photoTile());
        assertEquals("Solid colour", chat.name(en, AirWallpapers.TILE_SOLID));
        assertEquals("Your photo", chat.name(en, chat.photoTile()));
        // Cancel drops the new photo: the one the screen opened with again.
        every.cancel();
        assertEquals("0123456789abcdef", every.photo().photo);
        assertTrue(every.photoStored());
    }

    @Test
    public void dim_moves_the_side_in_force_and_the_other_keeps_its_value() throws Exception
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers day = AirWallpapers.open(false);
        day.pickPhoto("a1b2c3d4e5f60718", QUIET);
        final double dark = day.written().dimDark;
        day.pickDim(0.45);
        assertEquals(0.45, day.written().dimLight, 0);
        assertEquals("the night side keeps its value", dark, day.written().dimDark, 0);

        final AirWallpapers night = AirWallpapers.open(true);
        night.pickPhoto("a1b2c3d4e5f60718", QUIET);
        final double light = night.written().dimLight;
        night.pickDim(0.55);
        assertEquals(0.55, night.written().dimDark, 0);
        assertEquals("the light side keeps its value", light, night.written().dimLight, 0);
        assertEquals("Dim", AirWallpapers.movedLine(ChatWallpaperTest.words("values", Locale.ENGLISH),
                                                    new KqBackground.Moved(KqBackground.SETTING_DIM, 0, 0.4,
                                                                           java.util.Collections.singletonList(
                                                                                   "dark"))).split(" ")[0]);
        assertTrue("a photo's settings: Dim and Blur", Arrays.equals(
                new String[]{KqBackground.SETTING_DIM, KqBackground.KEY_BLUR},
                AirWallpapers.settingsOf(KqBackground.Background.photo("a1b2c3d4e5f60718", 0, 0.35, 0))));
    }

    @Test
    public void the_samples_change_with_the_blur_and_the_fit_reads_them() throws Exception
    {
        // A checkerboard of black and white: at blur 0 its samples are black and white, blurred they meet in grey.
        final Bitmap board = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 256; y++)
        {
            for (int x = 0; x < 256; x++)
            {
                board.setPixel(x, y, ((x / 8 + y / 8) % 2 == 0) ? 0xff000000 : 0xffffffff);
            }
        }
        final int[] sharp = KqPhotoPictures.samples(board);
        final Bitmap soft = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        KqPhotoPictures.blurInto(board, soft, 24);
        final int[] blurred = KqPhotoPictures.samples(soft);
        assertTrue(near(0xff000000, sharp[0], 2));
        assertTrue(near(0xffffffff, sharp[1], 2));
        assertTrue("the darkest lighter", KqDerive.oklab(blurred[0])[0] > KqDerive.oklab(sharp[0])[0] + 0.05);
        assertTrue("the lightest darker", KqDerive.oklab(blurred[1])[0] < KqDerive.oklab(sharp[1])[0] - 0.05);

        // The screen takes them for the photo held, and its fit reads them.
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final AirWallpapers screen = AirWallpapers.open(false);
        screen.pickPhoto("a1b2c3d4e5f60718", sharp);
        screen.pickBlur(24);
        assertEquals(24, screen.written().blur);
        screen.photoReady("a1b2c3d4e5f60718", blurred);
        assertArrayEquals(blurred, screen.photoSamples());
        screen.photoReady("ffffffffffffffff", sharp);
        assertArrayEquals("another photo's are passed over", blurred, screen.photoSamples());
        // A white picture blends with the light bubbles until its dim moves: the fit moved the light side.
        screen.pickPhoto("b1b2c3d4e5f60718", new int[]{0xfffefefe, 0xffffffff});
        assertTrue("the dim moved for a white photo", screen.written().dimLight > 0 || !screen.blends().isEmpty());
    }

    @Test
    public void apply_writes_the_file_then_the_document_with_its_samples_then_sweeps() throws Exception
    {
        final byte[] photo = KqPhotoPictures.encode(quarters(80, 60)).data;
        folder.write("0123456789abcdef", photo);
        final ProfileAppearanceTest.Row row = open(
                "{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":{\"kind\":\"photo\","
                + "\"photo\":\"0123456789abcdef\",\"later\":1}}");
        final AirWallpapers screen = AirWallpapers.open(false);
        assertNull("an entry without samples: taken again from the file", screen.photoSamples());
        screen.photoReady("0123456789abcdef", QUIET);
        assertFalse("taken again in memory, written only at Apply", screen.changed());
        screen.pickPhoto("a1b2c3d4e5f60718", QUIET);
        final AirWallpapers.Pending pending = screen.pending();
        assertArrayEquals(new String[]{"#9aa0a6", "#a6acb2"}, pending.samples);
        assertTrue(AirWallpapers.write(pending, photo));
        assertTrue("the bar stands while the work of Apply runs: until the file, the document and the sweep are done",
                   screen.changed());
        assertTrue(screen.applied(pending, true));
        assertTrue(screen.photoStored());
        assertFalse("To change the blur, choose the photo again", screen.canBlur());
        assertFalse(screen.changed());
        final JSONObject entry = new JSONObject(row.json).getJSONObject("background");
        assertEquals("a1b2c3d4e5f60718", entry.getString("photo"));
        assertEquals("#9aa0a6", entry.getJSONArray("samples").getString(0));
        assertEquals("its unknown key stays", 1, entry.getInt("later"));
        assertEquals("the replaced photo went", java.util.Collections.singletonList("a1b2c3d4e5f60718.jpg"),
                     folder.names());
        // Dim after Apply keeps the file and its id: no new file.
        screen.pickDim(0.3);
        assertFalse(screen.needsFile());
        assertTrue(screen.apply());
        assertEquals("a1b2c3d4e5f60718", new JSONObject(row.json).getJSONObject("background").getString("photo"));
        assertEquals(java.util.Collections.singletonList("a1b2c3d4e5f60718.jpg"), folder.names());
    }

    @Test
    @Config(sdk = 27)
    public void the_work_decodes_blurs_and_applies_off_the_main_thread_with_a_new_id_each_pick() throws Exception
    {
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\"}");
        final File picture = file("camera.jpg", withMetadata(quarters(600, 400), 6));
        final KqPhotoWork work = new KqPhotoWork();
        final List<String> heard = new ArrayList<>();
        final AirWallpapers.Pending[] applied = {null};
        final boolean[] wrote = {false};
        work.listen(new KqPhotoWork.Listener()
        {
            @Override
            public void picked(final String id, final int[] samples)
            {
                heard.add("picked " + id);
            }

            @Override
            public void failed()
            {
                heard.add("failed");
            }

            @Override
            public void sampled(final String id, final int[] samples)
            {
                heard.add("sampled " + id);
            }

            @Override
            public void shown()
            {
            }

            @Override
            public void applied(final AirWallpapers.Pending pending, final boolean done)
            {
                applied[0] = pending;
                wrote[0] = done;
            }
        });
        final Context context = ApplicationProvider.getApplicationContext();
        work.pick(context.getContentResolver(), Uri.fromFile(picture), 300);
        idleUntil(() -> !work.busy());
        assertEquals(1, heard.size());
        final String first = heard.get(0).substring("picked ".length());
        assertTrue(KqBackground.isPhotoId(first));
        assertTrue(work.holds(first));
        assertArrayEquals(new int[]{200, 300}, new int[]{work.picture(first).getWidth(),
                                                         work.picture(first).getHeight()});
        work.pick(context.getContentResolver(), Uri.fromFile(picture), 300);
        idleUntil(() -> !work.busy());
        final String second = heard.get(1).substring("picked ".length());
        assertNotEquals("a new id each pick", first, second);
        work.blur(second, 12);
        idleUntil(() -> !work.busy());
        assertEquals("sampled " + second, heard.get(2));
        // A picture that does not open: failed, and the pixels shown stay.
        work.pick(context.getContentResolver(), Uri.fromFile(file("junk.jpg", new byte[]{1, 2, 3})), 300);
        idleUntil(() -> !work.busy());
        assertEquals("failed", heard.get(3));
        assertTrue(work.holds(second));
        // Apply: the JPEG of the blurred picture, the file, the document.
        final AirWallpapers.Pending pending = new AirWallpapers.Pending(
                null, KqBackground.photoEntry(second, null).withBlur(12), new String[]{"#101418", "#f4f0e8"});
        work.apply(pending, true);
        idleUntil(() -> !work.busy());
        assertTrue(wrote[0]);
        assertTrue(folder.has(second));
        assertTrue(KqPhoto.jpegIsClean(Files.readAllBytes(folder.file(second).toPath())));

        // Apply pressed while the work runs, then Cancel (or leaving): the work is dropped and nothing is written.
        work.pick(context.getContentResolver(), Uri.fromFile(picture), 300);
        final AirWallpapers.Pending later = new AirWallpapers.Pending(
                KEY, KqBackground.photoEntry(second, null), new String[]{"#101418", "#f4f0e8"});
        work.apply(later, false);
        work.cancelApply();
        idleUntil(() -> !work.busy());
        assertFalse("nothing written after Cancel", wrote[0]);
        assertEquals(KqBackground.SCOPE_ALL, ProfileAppearance.chatBackground(KEY).scope);
    }

    private interface Condition
    {
        boolean holds();
    }

    private static void idleUntil(final Condition condition) throws InterruptedException
    {
        for (int i = 0; i < 3000; i++)
        {
            shadowOf(Looper.getMainLooper()).idle();
            if (condition.holds())
            {
                return;
            }
            Thread.sleep(10);
        }
        fail("the work did not end");
    }

    // ---- the pictures of the emulator pass ----

    /**
     * Dusk, made by the test: upright 2000 by 3000, indigo at the top through coral to sand at the bottom, a pale sun at
     * the top right and three dunes; stored turned (3000 by 2000, EXIF orientation 6) with a camera, a date and a GPS
     * place, as a phone's camera writes it. Nothing in it shows a person or a living being.
     */
    static byte[] dusk()
    {
        final int width = 2000;
        final int height = 3000;
        final Bitmap upright = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(upright);
        final Paint sky = new Paint();
        sky.setShader(new android.graphics.LinearGradient(0, 0, 0, height, new int[]{0xff2c2450, 0xffc8705a, 0xfff0dcb0},
                                                          new float[]{0f, 0.55f, 1f},
                                                          android.graphics.Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, width, height, sky);
        final Paint sun = new Paint(Paint.ANTI_ALIAS_FLAG);
        sun.setColor(0xfff6e7c8);
        canvas.drawCircle(width * 0.72f, height * 0.22f, width * 0.12f, sun);
        final Paint dune = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] dunes = {0xffd9b98a, 0xffe4c89c, 0xffeed8b0};
        for (int i = 0; i < dunes.length; i++)
        {
            dune.setColor(dunes[i]);
            canvas.drawOval(-width * 0.3f + i * width * 0.25f, height * (0.70f + i * 0.08f),
                            width * (0.9f + i * 0.25f), height * (1.05f + i * 0.08f), dune);
        }
        // Stored turned a quarter back: the camera's sensor lies on its side, EXIF says 6.
        final Bitmap stored = Bitmap.createBitmap(height, width, Bitmap.Config.ARGB_8888);
        final android.graphics.Matrix back = new android.graphics.Matrix();
        back.postRotate(-90);
        back.postTranslate(0, width);
        new Canvas(stored).drawBitmap(upright, back, new Paint(Paint.FILTER_BITMAP_FLAG));
        return withMetadata(stored, 6);
    }

    /** Pale, made by the test: 2400 by 1600, near white with faint pastel bands (a light photo), EXIF with a place. */
    static byte[] pale()
    {
        final Bitmap bitmap = Bitmap.createBitmap(2400, 1600, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xfffbfaf7);
        final Canvas canvas = new Canvas(bitmap);
        final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int[] bands = {0xffeef3f7, 0xfff7efe9, 0xffeef5ee};
        for (int i = 0; i < bands.length; i++)
        {
            band.setColor(bands[i]);
            canvas.drawRect(0, 300 + i * 400, 2400, 500 + i * 400, band);
        }
        return withMetadata(bitmap, 1);
    }

    @Test
    public void the_pictures_of_the_emulator_pass_are_made_by_the_test() throws Exception
    {
        final byte[] dusk = dusk();
        final byte[] pale = pale();
        // Dusk comes out upright: indigo at the top, sand at the bottom, the sun at the top right.
        final Bitmap kept = decoded(dusk, 1200);
        assertArrayEquals(new int[]{800, 1200}, new int[]{kept.getWidth(), kept.getHeight()});
        assertTrue("indigo at the top", KqDerive.oklab(kept.getPixel(100, 10))[0] < 0.4);
        assertTrue("sand at the bottom", KqDerive.oklab(kept.getPixel(100, 1190))[0] > 0.75);
        assertTrue("the sun at the top right", KqDerive.oklab(kept.getPixel(576, 264))[0] > 0.9);
        // On Air nothing moves for dusk; pale blends with the light bubbles: its line names the light theme.
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"dark\"}");
        final AirWallpapers night = AirWallpapers.open(true);
        night.pickPhoto("a1b2c3d4e5f60718", KqPhotoPictures.samples(kept));
        assertTrue("dusk moves nothing", night.moved().isEmpty() && night.blends().isEmpty());
        night.pickPhoto("b1b2c3d4e5f60718", KqPhotoPictures.samples(decoded(pale, 1200)));
        assertEquals(1, night.moved().size());
        assertEquals(java.util.Collections.singletonList("light"), night.moved().get(0).sides);
        assertTrue(night.canSetBack());
        final String folder = System.getenv("KHANDAQ_PICTURES");
        if (folder != null)
        {
            final File out = new File(folder);
            assertTrue(out.isDirectory() || out.mkdirs());
            Files.write(new File(out, "kq-dusk.jpg").toPath(), dusk);
            Files.write(new File(out, "kq-pale.jpg").toPath(), pale);
            final byte[] broken = new byte[4096];
            new Random(5).nextBytes(broken);
            broken[0] = (byte) 0xFF;
            broken[1] = (byte) 0xD8;
            Files.write(new File(out, "kq-broken.jpg").toPath(), broken);
            // A picture whose JPEG walks the ladder: Apply takes long enough to be seen at work (the bar and the ring).
            final Bitmap noise = Bitmap.createBitmap(1600, 2400, Bitmap.Config.ARGB_8888);
            final Random random = new Random(8);
            final int[] row = new int[1600];
            for (int y = 0; y < 2400; y++)
            {
                for (int x = 0; x < 1600; x++)
                {
                    row[x] = KqPhoto.OPAQUE | random.nextInt(0x1000000);
                }
                noise.setPixels(row, 0, 1600, 0, y, 1600, 1);
            }
            Files.write(new File(out, "kq-noise.jpg").toPath(), jpeg(noise, 95));
        }
    }

    // ---- nothing logged ----

    @Test
    public void nothing_is_logged_with_a_path_an_id_or_an_address() throws Exception
    {
        ShadowLog.clear();
        final Context context = ApplicationProvider.getApplicationContext();
        final String id = "0123456789abcdef";
        final File picture = file("camera.jpg", withMetadata(quarters(300, 200), 6));
        final Uri uri = Uri.fromFile(picture);
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":{\"kind\":\"photo\",\"photo\":\""
             + id + "\"}}");
        // A sweep that removes files, a write, a write that fails, a picture that does not open, a stored file that
        // does not decode under a conversation.
        assertTrue(folder.dir.isDirectory() || folder.dir.mkdirs());
        Files.write(new File(folder.dir, "fedcba9876543210.jpg.part").toPath(), new byte[]{1});
        ProfileAppearance.close();
        open("{\"format\":\"khandaq-appearance\",\"mode\":\"light\",\"background\":{\"kind\":\"photo\",\"photo\":\""
             + id + "\"}}");
        final byte[] photo = KqPhotoPictures.encode(decoded(withMetadata(quarters(300, 200), 6), 200)).data;
        assertTrue(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry(id, null), null, photo));
        final KqPhotoWork work = new KqPhotoWork();
        work.pick(context.getContentResolver(), Uri.fromFile(file("junk.jpg", new byte[]{9, 9})), 300);
        idleUntil(() -> !work.busy());
        Files.write(folder.file(id).toPath(), new byte[]{1, 2, 3});
        final View log = new View(context);
        KqWallpaper.place(log, ProfileAppearance.chatBackground(null).background,
                          KqDerive.themePalette("air", "light").colors, "light", 2f, 1000);
        Thread.sleep(300);
        shadowOf(Looper.getMainLooper()).idle();
        // A write that fails: the folder is a file now.
        clear(folder.dir);
        Files.write(folder.dir.toPath(), new byte[]{0});
        assertFalse(ProfileAppearance.applyPhoto(null, KqBackground.photoEntry("a1b2c3d4e5f60718", null), null,
                                                 photo));
        //noinspection ResultOfMethodCallIgnored
        folder.dir.delete();

        final List<String> said = new ArrayList<>();
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            said.add(item.msg);
        }
        assertTrue("the steps were said: " + said, said.toString().contains("photo: write failed"));
        assertTrue(said.toString().contains("photo: decode failed"));
        assertTrue(said.toString().contains("sweep: 1 removed"));
        assertTrue(said.toString().contains("photo: stored file did not decode"));
        final String[] secrets = {folder.dir.getPath(), folder.dir.getParentFile().getPath(), temp.getPath(), id,
                                  "a1b2c3d4e5f60718", "fedcba9876543210", ".jpg", uri.toString(),
                                  picture.getName()};
        for (final String line : said)
        {
            for (final String secret : secrets)
            {
                assertFalse("a log line names " + secret + ": " + line, line != null && line.contains(secret));
            }
        }
    }

    // ---- the words and the wiring ----

    @Test
    public void the_words_of_part_3_are_in_the_four_languages()
    {
        final String[][] expected = {
                {"values", "Your photo", "Choose another photo", "This picture could not be opened", "Dim", "Blur",
                 "To change the blur, choose the photo again"},
                {"values-ru", "Ваше фото", "Выбрать другое фото", "Не удалось открыть это изображение", "Затемнение",
                 "Размытие", "Чтобы изменить размытие, выберите фото снова"},
                {"values-ar", "صورتك", "اختر صورة أخرى", "تعذّر فتح هذه الصورة", "التعتيم", "التمويه",
                 "لتغيير التمويه، اختر الصورة مجددًا"},
                {"values-zh-rCN", "你的照片", "选择其他照片", "无法打开此图片", "调暗", "模糊", "如需更改模糊，请重新选择照片"}};
        final String[] names = {"air_wallpaper_photo", "air_wallpaper_choose_another", "air_wallpaper_photo_failed",
                                "air_wallpaper_dim", "air_wallpaper_blur", "air_wallpaper_blur_again"};
        for (final String[] folder : expected)
        {
            final Map<String, String> strings = ChatWallpaperTest.strings(folder[0]);
            for (int i = 0; i < names.length; i++)
            {
                assertEquals(folder[0] + " " + names[i], folder[i + 1], strings.get(names[i]));
            }
        }
        final Context en = ChatWallpaperTest.words("values", Locale.ENGLISH);
        assertEquals("12", AirWallpapers.number(en, KqBackground.KEY_BLUR, 12));
        assertEquals("35%", AirWallpapers.number(en, KqBackground.SETTING_DIM, 0.35));
        assertTrue(AirWallpapers.number(ChatWallpaperTest.words("values-ar", new Locale("ar")), KqBackground.KEY_BLUR,
                                        12).contains("١٢"));
    }

    @Test
    public void the_picker_is_the_avatars_with_no_permission_and_no_grant_kept()
    {
        final String screen = BubbleTokens.read(JAVA + "AirWallpaperActivity.java");
        assertTrue(screen.contains("picker.launch(ProfileContentFragment.avatar_picker_intent());"));
        assertTrue("the app lock lets the picker pass", screen.contains("AppLockHelper.suppressNextLock();"));
        assertTrue("cancelling the picker changes nothing", screen.contains(
                "if (result.getResultCode() != RESULT_OK || uri == null)"));
        assertTrue("the picker over the screen is not the app going to the background", screen.contains(
                "            if (!picking)\n            {\n                cancelChoice();"));
        assertTrue("Apply during the work keeps the bar and the ring: the screen is drawn again, nothing cancelled",
                   screen.contains("            work.apply(model.pending(), true);\n            build();"));
        // Redesign v2 (C11 Wallpaper, main 17.12.2026): Your photo is the kit's row; the ring of the work at its end.
        assertTrue("the ring at the end of the row", screen.contains("row.addView(ring, row.getChildCount() - 1, params);")
                                                      && screen.contains("if (work.busy())"));
        assertTrue("Cancel drops the work of an Apply", screen.contains(
                "        applyWaits = false;\n        work.cancelApply();\n        model.cancel();"));
        assertTrue(screen.contains("failed.setText(R.string.air_wallpaper_photo_failed);"));
        assertTrue(screen.contains("getString(R.string.air_wallpaper_choose_another)"));
        assertTrue(screen.contains("line.setText(R.string.air_wallpaper_blur_again);"));
        assertTrue("before a photo the row opens the picker", screen.contains(
                "if (held == null)\n        {\n            row.setOnClickListener(v -> openPicker(KEY_PHOTO));"));
        assertTrue("with one it is an answer of the choice", screen.contains(
                "row.asChoice();\n            row.setChosen(marked);\n"
                + "            row.setOnClickListener(v -> changed(KEY_PHOTO, model::pickHeldPhoto));"));
        for (final String file : new String[]{"AirWallpaperActivity.java", "KqPhotoWork.java",
                                              "KqPhotoPictures.java", "KqPhotoFolder.java"})
        {
            final String source = BubbleTokens.read(JAVA + file);
            assertFalse(file, source.contains("takePersistableUriPermission"));
            assertFalse("no permission is asked for the picker: " + file, source.contains("READ_MEDIA_IMAGES")
                                                                         || source.contains("requestPermissions"));
            assertFalse(file, source.contains("ClipboardManager"));
        }
        final String intent = BubbleTokens.read(JAVA + "ProfileContentFragment.java");
        assertTrue(intent.contains("Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);"));
        assertTrue(intent.contains("intent.setType(\"image/*\");"));
        final String pictures = BubbleTokens.read(JAVA + "KqPhotoPictures.java");
        assertTrue("ImageDecoder with a target size", pictures.contains("decoder.setTargetSize(kept[0], kept[1]);"));
        assertTrue("BitmapFactory with inSampleSize", pictures.contains("options.inSampleSize = sample;"));
        assertTrue("ExifInterface's stream constructor", pictures.contains("new ExifInterface(in)"));
        assertTrue("the window's metrics", pictures.contains("getMaximumWindowMetrics().getBounds()"));
        final String store = BubbleTokens.read(JAVA + "ProfileStore.java");
        assertTrue("the folder is set before the profile opens", store.indexOf(
                "ProfileAppearance.usePhotos(KqPhotoFolder.of(context));") < store.indexOf(
                "choice = ProfileAppearance.open("));
    }
}
