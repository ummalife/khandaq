package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.net.Uri;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (MSG-06, 10.12.2026): Copy Photo on Android (AirPhotoCopy), iOS's rule: which messages stand for a photo
 * here, the plain copy the clipboard points at (one at a time, of every kind of path a photo has), the clip of the
 * photo's type, and what the toast says.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirPhotoCopyTest
{
    private static final String STORE = "org.khandaq.test.photocopy";
    private static final byte[] PHOTO = "the bytes of a photo".getBytes(StandardCharsets.UTF_8);

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Context app;
    private ClipboardManager clipboardBefore;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        clipboardBefore = MainActivity.clipboard;
        MainActivity.clipboard = null;
        ShadowToast.reset();
        Robolectric.setupContentProvider(OwnFileExportTest.Store.class, STORE);
    }

    @After
    public void tearDown()
    {
        MainActivity.clipboard = clipboardBefore;
        OwnFileExportTest.Store.file = null;
    }

    @Test
    public void only_a_picture_is_a_photo()
    {
        for (final String type : Arrays.asList("image/jpeg", "image/png", "image/gif", "image/heic", "IMAGE/WEBP"))
        {
            assertTrue(type, AirPhotoCopy.isPhoto(type));
        }
        for (final String type : Arrays.asList("video/mp4", "audio/mp4", "application/pdf", "application/octet-stream",
                                               "", null))
        {
            assertFalse(String.valueOf(type), AirPhotoCopy.isPhoto(type));
        }
    }

    @Test
    public void a_photo_here_of_a_person_chat_stands_for_its_photo_ours_and_theirs()
    throws IOException
    {
        final File photo = file("IMG_0001.jpg");
        final Message ours = direct(1, photo.getAbsolutePath(), "IMG_0001.jpg");
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, ours);
        assertNotNull(source);
        assertEquals(photo.getAbsolutePath(), source.path);
        assertFalse(source.storageFramework);
        assertEquals("image/jpeg", source.mimeType);

        // Theirs, whole (no row of the file table: its path is read as it is).
        final AirPhotoCopy.Source theirs = AirPhotoCopy.of(app, direct(0, photo.getAbsolutePath(), "IMG_0001.jpg"));
        assertNotNull(theirs);
        assertEquals(photo.getAbsolutePath(), theirs.path);
    }

    /**
     * A picture not here (gone, or a copy of ours still being made) is asked of the encrypted store as well, whose
     * native part a JVM test has not (HelperFiletransfer.isMediaFileReadyForPlayback): write() says it, below.
     */
    @Test
    public void no_photo_for_a_video_a_voice_note_or_a_document_here()
    throws IOException
    {
        assertNull(AirPhotoCopy.of(app, direct(1, file("clip.mp4").getAbsolutePath(), "clip.mp4")));
        assertNull(AirPhotoCopy.of(app, direct(1, file("note.file.m4a").getAbsolutePath(), "note.file.m4a")));
        assertNull(AirPhotoCopy.of(app, direct(1, file("paper.pdf").getAbsolutePath(), "paper.pdf")));
    }

    @Test
    public void a_photo_here_in_a_group_stands_for_its_photo()
    throws IOException
    {
        final File photo = file("group-photo.png");
        final GroupMessage g = new GroupMessage();
        g.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        g.direction = 0;
        g.text = "group-photo.png";
        g.file_name = "group-photo.png";
        g.path_name = folder.getRoot().getAbsolutePath() + "/";
        g.filename_fullpath = photo.getAbsolutePath();
        final AirPhotoCopy.Source source = AirPhotoCopy.of(app, g);
        assertNotNull(source);
        assertEquals(photo.getAbsolutePath(), source.path);
        assertEquals("image/png", source.mimeType);

        g.text = "group-clip.mp4";
        g.file_name = "group-clip.mp4";
        g.filename_fullpath = file("group-clip.mp4").getAbsolutePath();
        assertNull(AirPhotoCopy.of(app, g));
    }

    @Test
    public void the_copy_holds_the_photos_bytes_and_the_next_copy_takes_the_last_one_away()
    throws IOException
    {
        final File dir = new File(folder.getRoot(), "tmpdir/clipboard");
        final File first = AirPhotoCopy.write(app, new AirPhotoCopy.Source(file("a.JPG").getAbsolutePath(), false,
                                                                          "image/jpeg"), dir);
        assertEquals("photo.jpg", first.getName());
        assertEquals(dir, first.getParentFile().getParentFile());
        assertArrayEquals(PHOTO, Files.readAllBytes(first.toPath()));

        final File second = AirPhotoCopy.write(app, new AirPhotoCopy.Source(file("b.png").getAbsolutePath(), false,
                                                                           "image/png"), dir);
        assertEquals("photo.png", second.getName());
        assertTrue(second.isFile());
        assertFalse(first.exists());
        assertEquals(1, dir.listFiles().length);
    }

    @Test
    public void a_photo_of_ours_chosen_through_the_storage_framework_is_copied_too()
    throws IOException
    {
        OwnFileExportTest.Store.file = file("picked.jpg");
        final File dir = new File(folder.getRoot(), "clipboard");
        final File copy = AirPhotoCopy.write(app, new AirPhotoCopy.Source("content://" + STORE + "/doc/picked.jpg", true,
                                                                         "image/jpeg"), dir);
        assertEquals("photo.jpg", copy.getName());
        assertArrayEquals(PHOTO, Files.readAllBytes(copy.toPath()));
    }

    @Test
    public void a_photo_gone_is_said_by_an_exception_and_leaves_no_copy()
    throws IOException
    {
        final File dir = new File(folder.getRoot(), "clipboard");
        AirPhotoCopy.write(app, new AirPhotoCopy.Source(file("old.jpg").getAbsolutePath(), false, "image/jpeg"), dir);
        try
        {
            AirPhotoCopy.write(app, new AirPhotoCopy.Source(new File(folder.getRoot(), "gone.jpg").getAbsolutePath(),
                                                            false, "image/jpeg"), dir);
            fail("a photo gone is copied");
        }
        catch (IOException expected)
        {
            // OwnFileExport.Missing.
        }
        assertEquals(0, dir.listFiles().length);
        try
        {
            AirPhotoCopy.write(app, new AirPhotoCopy.Source("content://" + STORE + "/doc/gone", true, "image/jpeg"), dir);
            fail("a document gone is copied");
        }
        catch (IOException expected)
        {
            // OwnFileExport.Missing.
        }
        assertEquals(0, dir.listFiles().length);
    }

    @Test
    public void the_copy_is_named_photo_with_the_extension_of_its_file_or_none()
    {
        assertEquals("photo.jpg", AirPhotoCopy.nameOf(new AirPhotoCopy.Source("/x/IMG_1.JPG", false, "image/jpeg")));
        assertEquals("photo.webp", AirPhotoCopy.nameOf(new AirPhotoCopy.Source("content://a/b/c.webp", true, "image/webp")));
        // A name without a usable extension: the type's, when the device knows it, else none.
        assertEquals("photo", AirPhotoCopy.nameOf(new AirPhotoCopy.Source("/x/0A1B2C3D", false, "image/unknown")));
        assertEquals("photo", AirPhotoCopy.nameOf(new AirPhotoCopy.Source("/x/name.not an extension", false, "")));
    }

    @Test
    public void the_clip_is_one_uri_of_the_photos_type()
    {
        final Uri uri = Uri.parse("content://com.khandaq.messenger.std_fileprovider/tmpdir/clipboard/1-1/photo.jpg");
        final ClipData clip = AirPhotoCopy.clipOf(uri, "image/jpeg");
        assertEquals(1, clip.getItemCount());
        assertEquals(uri, clip.getItemAt(0).getUri());
        assertNull(clip.getItemAt(0).getText());
        assertEquals(1, clip.getDescription().getMimeTypeCount());
        assertEquals("image/jpeg", clip.getDescription().getMimeType(0));
        assertEquals("image/*", AirPhotoCopy.clipOf(uri, null).getDescription().getMimeType(0));
    }

    @Test
    public void the_clip_goes_onto_the_clipboard_with_copy_texts_toast_and_a_failure_says_so()
    {
        final String copied = englishWords("strings.xml", "text_copied_to_clipboard");
        final String failed = englishWords("strings.xml", "chat_opening_file_failed");
        final Context words = withWords(app, copied, failed);
        final ClipboardManager clipboard = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("", "before"));

        AirPhotoCopy.put(words, null);
        assertEquals(failed, ShadowToast.getTextOfLatestToast());
        assertEquals("before", clipboard.getPrimaryClip().getItemAt(0).getText().toString());

        final Uri uri = Uri.parse("content://com.khandaq.messenger.std_fileprovider/tmpdir/clipboard/1-1/photo.png");
        AirPhotoCopy.put(words, AirPhotoCopy.clipOf(uri, "image/png"));
        assertEquals(copied, ShadowToast.getTextOfLatestToast());
        assertEquals(uri, clipboard.getPrimaryClip().getItemAt(0).getUri());
        assertEquals("image/png", clipboard.getPrimaryClipDescription().getMimeType(0));
    }

    @Test
    public void the_copy_goes_under_tmpdir_which_the_file_provider_hands_over()
    {
        final String source = read("java/com/zoffcc/applications/trifa/AirPhotoCopy.java");
        assertTrue(source.contains("write(app, source, new File(MainActivity.SD_CARD_TMP_DIR, CLIPBOARD_DIR))"));
        assertTrue(source.contains("FileProvider.getUriForFile(app, KhandaqProviders.STD_FILE_PROVIDER, copy)"));
        // stdfilepaths.xml, the paths of STD_FILE_PROVIDER, holds the external files' tmpdir (SD_CARD_TMP_DIR).
        assertTrue(read("res/xml/stdfilepaths.xml").contains("<external-files-path path=\"/tmpdir/\" name=\"tmpdir\" />"));
        assertTrue(read("java/com/zoffcc/applications/trifa/MainActivity.java")
                           .contains("SD_CARD_TMP_DIR = getExternalFilesDir(null).getAbsolutePath() + \"/tmpdir/\";"));
        assertTrue(read("AndroidManifest.xml").contains("android:authorities=\"${applicationId}.std_fileprovider\"\n"
                                                        + "            android:grantUriPermissions=\"true\""));
    }

    // ---- helpers ----

    private File file(final String name) throws IOException
    {
        final File file = new File(folder.getRoot(), name);
        Files.write(file.toPath(), PHOTO);
        return file;
    }

    private static Message direct(final int direction, final String path, final String name)
    {
        final Message m = new Message();
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.direction = direction;
        m.filedb_id = -1;
        m.filename_fullpath = path;
        m.text = name + "\n" + PHOTO.length + " bytes";
        return m;
    }

    /** The app with the English words of the two toasts, which the resources of a unit test do not hold. */
    private static Context withWords(final Context context, final String copied, final String failed)
    {
        final Resources real = context.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public CharSequence getText(final int id)
            {
                if (id == R.string.text_copied_to_clipboard)
                {
                    return copied;
                }
                return (id == R.string.chat_opening_file_failed) ? failed : super.getText(id);
            }
        };
        return new ContextWrapper(context)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }

            @Override
            public Context getApplicationContext()
            {
                return this;
            }
        };
    }

    private static String englishWords(final String file, final String name)
    {
        final Matcher found = Pattern.compile("<string name=\"" + name + "\">([^<]*)</string>")
                                     .matcher(read("res/values/" + file));
        assertTrue(name, found.find());
        return found.group(1);
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/", "app/src/main/"})
        {
            final File file = new File(root + path);
            if (file.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                }
                catch (IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError("not found: " + path);
    }
}
