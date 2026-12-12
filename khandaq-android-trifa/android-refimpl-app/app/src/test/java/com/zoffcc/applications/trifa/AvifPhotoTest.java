package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (12.12.2026, docs/LARGE-FILES.md 11.1): an AVIF photo (a HEIF or an AVIF goes as photo_*.avif when its brand is
 * avif, MEDIA-METADATA.md) came as a file on every client: no list of photo names held avif. It is a photo where the
 * phone decodes it, Android 12 and later whose AV1 decoder draws a small AVIF it is asked once
 * (LargeFileRules.avifDrawn), from its offer on; any other phone shows it as a file with its name, before and after its
 * bytes, never as a box that stays empty (the emulator's API 33 drew an empty box, 12.12.2026). The vectors (fileKind,
 * TheirFileBeforeBytesTest) say photo.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AvifPhotoTest
{
    @Before
    @After
    public void forget_what_the_phone_answered()
    {
        LargeFileRules.avifDrawn = null;
    }

    @Test
    public void an_avif_is_a_photo_by_its_name_on_a_phone_that_decodes_it()
    {
        LargeFileRules.avifDrawn = Boolean.TRUE;
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("photo_7f3a91c0.avif", true));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes(" Holiday.AVIF ", true));
        // Android 12 and later.
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("photo_7f3a91c0.avif"));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, AirFileEntry.beforeBytes("photo_7f3a91c0.avif"));
        assertEquals("image/avif", HelperFiletransfer.guess_mime_type_from_filename("photo_7f3a91c0.AVIF"));
    }

    @Test
    public void an_android_12_that_does_not_draw_one_shows_an_avif_as_a_file_with_its_name()
    {
        LargeFileRules.avifDrawn = Boolean.FALSE;
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("photo_7f3a91c0.avif"));
        assertNull(AirFileEntry.beforeBytes("photo_7f3a91c0.avif"));
        assertEquals("application/octet-stream", HelperFiletransfer.guess_mime_type_from_filename("photo_7f3a91c0.avif"));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("IMG_0001.webp"));
    }

    @Test
    public void only_an_avif_asks_the_phone()
    {
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("IMG_0001.jpg"));
        assertEquals(LargeFileRules.TheirFileKind.VIDEO, LargeFileRules.kindBeforeBytes("clip.mp4"));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("notes.avif.txt"));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes(".avif"));
        assertNull(LargeFileRules.avifDrawn);
    }

    @Test
    public void the_phone_is_asked_once_and_its_answer_kept()
    {
        final boolean first = LargeFileRules.decodesAvif();
        assertNotNull(LargeFileRules.avifDrawn);
        assertEquals(first, LargeFileRules.avifDrawn);
        LargeFileRules.avifDrawn = !first;
        assertEquals(!first, LargeFileRules.decodesAvif());
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void bytes_that_are_no_picture_are_not_drawn()
    {
        assertFalse(LargeFileRules.drawsPicture(new byte[]{0, 0, 0, 28, 102, 116, 121, 112, 97, 118, 105, 102}));
        assertFalse(LargeFileRules.drawsPicture(new byte[0]));
    }

    @Test
    @Config(sdk = 30)
    public void before_android_12_an_avif_is_a_file_with_its_name_before_and_after_its_bytes()
    {
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("photo_7f3a91c0.avif"));
        // Not even asked.
        assertNull(LargeFileRules.avifDrawn);
        assertNull(AirFileEntry.beforeBytes("photo_7f3a91c0.avif"));
        assertEquals("application/octet-stream", HelperFiletransfer.guess_mime_type_from_filename("photo_7f3a91c0.avif"));
        // Every other photo stays one.
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("IMG_0001.HEIC"));
        assertEquals("image/png", HelperFiletransfer.guess_mime_type_from_filename("scan.png"));
    }

    @Test
    public void the_rule_of_the_phone_alone_decides_an_avif()
    {
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("photo_7f3a91c0.avif", false));
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, LargeFileRules.kindBeforeBytes("x.webp", false));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("avif", true));
        assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes("notes.avif.txt", true));
    }
}
