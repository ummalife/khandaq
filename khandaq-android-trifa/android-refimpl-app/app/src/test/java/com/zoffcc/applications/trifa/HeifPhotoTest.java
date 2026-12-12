package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): a HEIC or a HEIF photo is a photo only where the phone draws it,
 * from Android 9 (API 28), where BitmapFactory reads HEIF; before it, Android 8 (API 26 and 27, minSdk 26), it is a
 * file with its name, before and after its bytes, as an AVIF is where it cannot be drawn. It was called a photo on
 * Android 8 too, a box that stayed empty there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class HeifPhotoTest
{
    @Test
    public void android_9_is_the_first_that_draws_heif()
    {
        assertEquals(false, LargeFileRules.decodesHeif(26));
        assertEquals(false, LargeFileRules.decodesHeif(27));
        assertEquals(true, LargeFileRules.decodesHeif(28));
        assertEquals(true, LargeFileRules.decodesHeif(36));
    }

    @Test
    public void from_android_9_a_heic_or_a_heif_is_a_photo()
    {
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("IMG_0001.HEIC"));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes(" scan.heif "));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, AirFileEntry.beforeBytes("photo_9b0a4ceb.heic"));
        assertEquals("image/heic", HelperFiletransfer.guess_mime_type_from_filename("IMG_0001.HEIC"));
        assertEquals("image/heif", HelperFiletransfer.guess_mime_type_from_filename("scan.heif"));
    }

    @Test
    @Config(sdk = 27)
    public void before_android_9_a_heic_or_a_heif_is_a_file_with_its_name_before_and_after_its_bytes()
    {
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("IMG_0001.HEIC"));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes(" scan.heif "));
        assertNull(AirFileEntry.beforeBytes("photo_9b0a4ceb.heic"));
        assertEquals("application/octet-stream", HelperFiletransfer.guess_mime_type_from_filename("IMG_0001.HEIC"));
        assertEquals("application/octet-stream", HelperFiletransfer.guess_mime_type_from_filename("scan.heif"));
        // Every other photo stays one there.
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("IMG_0002.jpg"));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("sticker.webp"));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("notes.heic.txt"));
    }
}
