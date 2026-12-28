package com.zoffcc.applications.trifa;

import android.content.Context;
import android.webkit.MimeTypeMap;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.AirModel.PreviewMedia;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (28.12.2026, docs/PUSH_PREVIEWS.md "Kinds from a file"): the list of chats and a notification over Tox name a
 * file by the kind its push gives it. The list called a photo every file the phone gives a picture type, outside the
 * photo names too (in the tests a BMP, a TIFF, an SVG), which the push and the notification name by its name, and a
 * video only a file the phone gives a video type, not a file of the video names with no such type (in the tests an
 * MKV, a 3GP, an AVI). The notification asked for the kind with no type at all: a .3gpp the phone calls a video was a
 * video in its push and a file in the notification after it. A photo is one by the photo names alone, and in the list
 * only where this phone draws it (docs/LARGE-FILES.md 11.1).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileKindAsPushTest
{
    // The app's words, read from its sources: the resources of the app are not in the tests.
    private final Context context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());

    @Before
    @After
    public void forget_what_the_phone_answered()
    {
        LargeFileRules.avifDrawn = null;
    }

    /** The table of types names a .3gpp a video from here on; the table of the tests starts empty. */
    private static void phoneCalls3gppAVideo()
    {
        shadowOf(MimeTypeMap.getSingleton()).addExtensionMimeTypeMapping("3gpp", "video/3gpp");
    }

    /** The type the phone gives the name, as the push and the list ask for it. */
    private static String type(final String name)
    {
        return HelperFiletransfer.guess_mime_type_from_filename(name);
    }

    /** The kind its push gives the file (PushPreviewSender.messageKind, HelperMsgNotification.incoming_file_event). */
    private static String pushKind(final String name)
    {
        return PushPreviewPayload.fileKind(name, type(name));
    }

    /** The words of a notification over Tox for the file. */
    private String notified(final String name)
    {
        return HelperMsgNotification.media_label_for_filename(context, name);
    }

    /** The words of a notification for a file named by its name. */
    private String named(final String name)
    {
        return context.getString(R.string.push_preview_file_named, NameRules.isolate(name));
    }

    /** A file that reached us: the offer's text, the name then the size. */
    private ChatListUiHelper.Preview theirs(final String name)
    {
        return ChatListUiHelper.air_message_preview(context, name + "\n41586 bytes", "/vfs/files/K/" + name);
    }

    /** A file of ours as its row keeps it: its name as its text. */
    private ChatListUiHelper.Preview ours(final String name)
    {
        return ChatListUiHelper.air_message_preview(context, name, "/vfs/files/K/" + name);
    }

    // ---- a notification over Tox ----

    @Test
    public void a_notification_calls_a_file_the_phone_calls_a_video_a_video_as_its_push_does()
    {
        phoneCalls3gppAVideo();
        assertEquals("video/3gpp", type("clip.3gpp"));
        assertEquals(PushPreviewPayload.KIND_VIDEO, pushKind("clip.3gpp"));
        assertEquals(context.getString(R.string.notification_media_video), notified("clip.3gpp"));
    }

    @Test
    public void a_notification_calls_a_photo_by_the_photo_names_alone()
    {
        // The table of the tests has a picture type for it; no photo name holds it.
        assertTrue(type("scan.bmp").startsWith("image/"));
        assertEquals(named("scan.bmp"), notified("scan.bmp"));
        // An SVG, which has no type of a picture (SvgAsFileTest), by its name as well.
        assertEquals(named("logo.svg"), notified("logo.svg"));
        assertEquals(context.getString(R.string.notification_media_photo), notified("dunes.jpg"));
        assertEquals(context.getString(R.string.notification_media_photo), notified("IMG_0001.webp"));
        assertEquals(context.getString(R.string.notification_media_video), notified("clip.mkv"));
        // A .3gpp the phone gives no type is a file, in its push too.
        assertEquals(PushPreviewPayload.KIND_FILE, pushKind("clip.3gpp"));
        assertEquals(named("clip.3gpp"), notified("clip.3gpp"));
    }

    // ---- the list of chats ----

    @Test
    public void the_list_names_a_picture_outside_the_photo_names_by_its_name()
    {
        for (final String name : new String[]{"scan.bmp", "scan.tiff"})
        {
            // The table of the tests has a picture type for it: the list called it a photo by that.
            assertTrue(name, type(name).startsWith("image/"));
            assertWords(name, theirs(name));
            assertWords(name, ours(name));
        }
        // An SVG, which has no type of a picture (SvgAsFileTest), by its name as well.
        assertWords("logo.svg", theirs("logo.svg"));
        assertWords("logo.svg", ours("logo.svg"));
    }

    @Test
    public void the_list_calls_a_file_of_the_video_names_a_video_whatever_its_type()
    {
        for (final String name : new String[]{"clip.mkv", "clip.3gp", "clip.avi"})
        {
            // No video type in the table of the tests: none for an MKV and a 3GP, application/x-troff-msvideo for
            // an AVI.
            assertFalse(name, type(name).startsWith("video/"));
            assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, theirs(name));
            assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, ours(name));
        }
    }

    @Test
    public void the_list_calls_a_file_the_phone_calls_a_video_a_video()
    {
        assertWords("clip.3gpp", theirs("clip.3gpp"));
        phoneCalls3gppAVideo();
        assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, theirs("clip.3gpp"));
        assertPreview(R.string.media_label_video, PreviewMedia.VIDEO, ours("clip.3gpp"));
    }

    @Test
    public void an_avif_this_phone_does_not_draw_keeps_its_name_in_the_list()
    {
        LargeFileRules.avifDrawn = Boolean.FALSE;
        assertEquals(PushPreviewPayload.KIND_PHOTO, pushKind("photo_7f3a91c0.avif"));
        assertWords("photo_7f3a91c0.avif", theirs("photo_7f3a91c0.avif"));
        LargeFileRules.avifDrawn = Boolean.TRUE;
        assertPreview(R.string.media_label_photo, PreviewMedia.PHOTO, theirs("photo_7f3a91c0.avif"));
    }

    @Test
    @Config(sdk = 27)
    public void a_heic_before_android_9_keeps_its_name_in_the_list()
    {
        assertEquals(PushPreviewPayload.KIND_PHOTO, pushKind("IMG_0001.HEIC"));
        assertWords("IMG_0001.HEIC", theirs("IMG_0001.HEIC"));
        assertPreview(R.string.media_label_photo, PreviewMedia.PHOTO, theirs("dunes.jpg"));
    }

    // ---- both ----

    @Test
    public void the_list_and_a_notification_name_every_file_alike()
    {
        phoneCalls3gppAVideo();
        final String[] names = {"dunes.jpg", "dunes.PNG", "IMG_0001.webp", "walk.mp4", "scan.bmp", "logo.svg",
                                "clip.mkv", "clip.avi", "clip.3gpp", "report.pdf", "nasheed.mp3",
                                "voice_7d41c2a9.file.m4a"};
        for (final String name : names)
        {
            final String kind = pushKind(name);
            assertEquals(name, wordsOf(kind, name), notified(name));
            assertSame(name, mediaOf(kind), theirs(name).media);
        }
    }

    /** The words of a notification for a file of this kind. */
    private String wordsOf(final String kind, final String name)
    {
        if (PushPreviewPayload.KIND_PHOTO.equals(kind))
        {
            return context.getString(R.string.notification_media_photo);
        }
        if (PushPreviewPayload.KIND_VIDEO.equals(kind))
        {
            return context.getString(R.string.notification_media_video);
        }
        if (PushPreviewPayload.KIND_VOICE.equals(kind))
        {
            return context.getString(R.string.notification_media_voice);
        }
        return named(name);
    }

    /** What the list draws for a file of this kind: any other file by its name. */
    private static PreviewMedia mediaOf(final String kind)
    {
        if (PushPreviewPayload.KIND_PHOTO.equals(kind))
        {
            return PreviewMedia.PHOTO;
        }
        if (PushPreviewPayload.KIND_VIDEO.equals(kind))
        {
            return PreviewMedia.VIDEO;
        }
        return PushPreviewPayload.KIND_VOICE.equals(kind) ? PreviewMedia.VOICE : PreviewMedia.NONE;
    }

    private void assertPreview(final int label, final PreviewMedia media, final ChatListUiHelper.Preview shown)
    {
        assertEquals(context.getString(label), shown.text);
        assertSame(media, shown.media);
    }

    private static void assertWords(final String words, final ChatListUiHelper.Preview shown)
    {
        assertEquals(words, shown.text);
        assertSame(PreviewMedia.NONE, shown.media);
    }
}
