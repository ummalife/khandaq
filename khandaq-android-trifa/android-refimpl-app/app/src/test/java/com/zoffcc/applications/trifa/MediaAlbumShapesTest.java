package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.os.Looper;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowMediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 14, part 2, 03.12.2026, DESIGN-media-albums.md 4.3): the shape of the picture of a cell of an album is
 * that of the photo after its EXIF turn and that of the video after its rotation, read from the file, so that every
 * client lands on the same q for the same item.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class MediaAlbumShapesTest
{
    @After
    public void tearDown()
    {
        ShadowMediaMetadataRetriever.reset();
    }

    @Test
    public void a_video_has_the_shape_it_plays_at_after_its_rotation()
    {
        final String local = "/khandaq-test/video-turned.mp4";
        ShadowMediaMetadataRetriever.addMetadata(local, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1920");
        ShadowMediaMetadataRetriever.addMetadata(local, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "1080");
        ShadowMediaMetadataRetriever.addMetadata(local, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "90");
        assertEquals(0, MediaAlbumShapes.known("vfs:/video-turned"));
        MediaAlbumShapes.keepVideo("vfs:/video-turned", local);
        // Shot upright: 1080 wide and 1920 high as it plays.
        assertEquals(MediaAlbum.shapeOf(1080, 1920), MediaAlbumShapes.known("vfs:/video-turned"));
        assertEquals(563, MediaAlbumShapes.known("vfs:/video-turned"));

        final String flat = "/khandaq-test/video-flat.mp4";
        ShadowMediaMetadataRetriever.addMetadata(flat, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, "1920");
        ShadowMediaMetadataRetriever.addMetadata(flat, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, "1080");
        ShadowMediaMetadataRetriever.addMetadata(flat, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, "180");
        MediaAlbumShapes.keepVideo("vfs:/video-flat", flat);
        assertEquals(1778, MediaAlbumShapes.known("vfs:/video-flat"));

        // A video whose header has no size keeps nothing: its cell waits, and the grid is that of the count.
        final String bare = "/khandaq-test/video-bare.mp4";
        ShadowMediaMetadataRetriever.addMetadata(bare, MediaMetadataRetriever.METADATA_KEY_DURATION, "1000");
        MediaAlbumShapes.keepVideo("vfs:/video-bare", bare);
        assertEquals(0, MediaAlbumShapes.known("vfs:/video-bare"));
        MediaAlbumShapes.keepVideo(null, flat);
        MediaAlbumShapes.keepVideo("vfs:/video-none", null);
        assertEquals(0, MediaAlbumShapes.known("vfs:/video-none"));
        assertEquals(0, MediaAlbumShapes.known(null));
    }

    @Test
    public void a_photo_has_its_shape_after_its_exif_turn() throws Exception
    {
        final Context context = RuntimeEnvironment.getApplication();
        final File turned = photo(context, "photo-turned.jpg", 300, 200, ExifInterface.ORIENTATION_ROTATE_90);
        final File flat = photo(context, "photo-flat.jpg", 300, 200, ExifInterface.ORIENTATION_NORMAL);
        assertEquals(667, find(context, turned.getAbsolutePath()));
        assertEquals(667, MediaAlbumShapes.known(turned.getAbsolutePath()));
        assertEquals(1500, find(context, flat.getAbsolutePath()));

        // Not a picture: no shape, nothing told, nothing kept.
        final File text = new File(context.getCacheDir(), "not-a-photo.jpg");
        try (FileOutputStream out = new FileOutputStream(text))
        {
            out.write("not a picture".getBytes("UTF-8"));
        }
        assertEquals(0, find(context, text.getAbsolutePath()));
        assertEquals(0, MediaAlbumShapes.known(text.getAbsolutePath()));
    }

    private static File photo(final Context context, final String name, final int width, final int height,
                              final int orientation) throws Exception
    {
        final File file = new File(context.getCacheDir(), name);
        final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.GRAY);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out));
        }
        final ExifInterface exif = new ExifInterface(file.getAbsolutePath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation));
        exif.saveAttributes();
        return file;
    }

    /** The shape findPhoto tells for {@code path}, read on its own thread; 0 when it tells none. */
    private static int find(final Context context, final String path) throws Exception
    {
        final AtomicInteger told = new AtomicInteger(0);
        MediaAlbumShapes.findPhoto(context, path, told::set);
        final long until = System.currentTimeMillis() + 10_000L;
        while (MediaAlbumShapes.reading(path) && (System.currentTimeMillis() < until))
        {
            Thread.sleep(20);
        }
        assertFalse(path, MediaAlbumShapes.reading(path));
        // What the read found was told to the main thread before the path stopped being read.
        shadowOf(Looper.getMainLooper()).idle();
        return told.get();
    }
}
