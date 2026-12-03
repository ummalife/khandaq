package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.util.LruCache;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowMediaMetadataRetriever;
import org.robolectric.shadows.util.DataSource;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.function.Supplier;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, X1c): the picture of a video, read with one retriever and one setDataSource, from the encrypted
 * store as it is. The store is a folder of plain files here (the JVM has no IOCipher); Robolectric's retriever gives
 * the header and the frames these tests set for a MediaDataSource or a path.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class VideoPreviewTest
{
    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final VideoPreview.Store keptStore = VideoPreview.store;
    private final Supplier<MediaMetadataRetriever> keptRetrievers = VideoPreview.retrievers;

    /** Every data source it is given, and every scaled frame it is asked for. */
    private static final class CountingRetriever extends MediaMetadataRetriever
    {
        final List<String> sources = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        MediaDataSource given;
        Runnable whenGiven;
        boolean released;

        @Override
        public void setDataSource(String path)
        {
            sources.add("path " + path);
            super.setDataSource(path);
        }

        @Override
        public void setDataSource(String uri, Map<String, String> headers)
        {
            sources.add("uri " + uri);
            super.setDataSource(uri, headers);
        }

        @Override
        public void setDataSource(Context context, android.net.Uri uri)
        {
            sources.add("uri " + uri);
            super.setDataSource(context, uri);
        }

        @Override
        public void setDataSource(FileDescriptor fd)
        {
            sources.add("fd");
            super.setDataSource(fd);
        }

        @Override
        public void setDataSource(FileDescriptor fd, long offset, long length)
        {
            sources.add("fd");
            super.setDataSource(fd, offset, length);
        }

        @Override
        public void setDataSource(MediaDataSource source)
        {
            sources.add("media");
            given = source;
            if (whenGiven != null)
            {
                whenGiven.run();
            }
            super.setDataSource(source);
        }

        @Override
        public Bitmap getScaledFrameAtTime(long timeUs, int option, int dstWidth, int dstHeight)
        {
            asked.add(timeUs + " " + dstWidth + "x" + dstHeight);
            return super.getScaledFrameAtTime(timeUs, option, dstWidth, dstHeight);
        }

        @Override
        public void release() throws IOException
        {
            released = true;
            super.release();
        }
    }

    @After
    public void tearDown()
    {
        ShadowMediaMetadataRetriever.reset();
        VideoPreview.store = keptStore;
        VideoPreview.retrievers = keptRetrievers;
    }

    private static DataSource anyMediaDataSource()
    {
        // Robolectric keys every MediaDataSource alike.
        return DataSource.toDataSource((MediaDataSource) null);
    }

    private static void header(final DataSource source, final String width, final String height,
                               final String rotation, final String durationMs)
    {
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH, width);
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT, height);
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION, rotation);
        ShadowMediaMetadataRetriever.addMetadata(source, MediaMetadataRetriever.METADATA_KEY_DURATION, durationMs);
    }

    /** The plain files standing for the store, opened at random access as the store is. */
    private void plainStore(final List<Integer> closes)
    {
        VideoPreview.store = vfsPath ->
        {
            final RandomAccessFile file = new RandomAccessFile(new File(folder.getRoot(), new File(vfsPath).getName()),
                                                               "r");
            return new VfsMediaDataSource.Reader()
            {
                @Override
                public long size() throws IOException
                {
                    return file.length();
                }

                @Override
                public int read(long position, byte[] buffer, int offset, int size) throws IOException
                {
                    file.seek(position);
                    return file.read(buffer, offset, size);
                }

                @Override
                public void close() throws IOException
                {
                    closes.add(1);
                    file.close();
                }
            };
        };
    }

    /** Every file under the folders where the app keeps anything of its own, the store's tmpdir among them. */
    private static TreeSet<String> appFiles(final Context context)
    {
        final TreeSet<String> found = new TreeSet<>();
        for (File root : new File[]{context.getCacheDir(), context.getExternalCacheDir(), context.getFilesDir(),
                context.getExternalFilesDir(null), context.getCodeCacheDir()})
        {
            list(root, found);
        }
        return found;
    }

    private static void list(final File f, final TreeSet<String> found)
    {
        if (f == null || !f.exists())
        {
            return;
        }
        final File[] children = f.listFiles();
        if (children == null)
        {
            found.add(f.getAbsolutePath() + ":" + f.length());
            return;
        }
        for (File child : children)
        {
            list(child, found);
        }
    }

    @Test
    public void a_video_of_the_store_is_read_as_it_is_with_one_setDataSource() throws Exception
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final File tmpdir = new File(context.getExternalFilesDir(null), "tmpdir");
        assertTrue(tmpdir.isDirectory() || tmpdir.mkdirs());
        final byte[] bytes = new byte[200_000];
        new Random(26).nextBytes(bytes);
        Files.write(new File(folder.getRoot(), "clip.mp4").toPath(), bytes);
        final List<Integer> closes = new ArrayList<>();
        plainStore(closes);

        header(anyMediaDataSource(), "1920", "1080", "90", "4200");
        final Bitmap frame = Bitmap.createBitmap(400, 225, Bitmap.Config.ARGB_8888);
        ShadowMediaMetadataRetriever.addScaledFrame(anyMediaDataSource(), 0, 400, 400, frame);

        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;
        final TreeSet<String> before = appFiles(context);
        final TreeSet<String> whenGiven = new TreeSet<>();
        final byte[][] readThrough = new byte[1][];
        retriever.whenGiven = () ->
        {
            whenGiven.addAll(appFiles(context));
            try
            {
                final byte[] piece = new byte[4096];
                final int n = retriever.given.readAt(150_000, piece, 0, piece.length);
                readThrough[0] = Arrays.copyOf(piece, n);
            }
            catch (IOException e)
            {
                throw new AssertionError(e);
            }
        };

        final VideoPreview preview = VideoPreview.read("vfs:/chat/clip.mp4", null, "/chat/clip.mp4", 400);

        assertEquals("one setDataSource for the frame, the length and the shape", Arrays.asList("media"),
                     retriever.sources);
        assertEquals("a file appeared in the app's folders while the video was read", before, whenGiven);
        assertEquals(before, appFiles(context));
        assertEquals(0, tmpdir.list().length);
        assertArrayEquals(Arrays.copyOfRange(bytes, 150_000, 150_000 + readThrough[0].length), readThrough[0]);
        assertSame(frame, preview.frame);
        assertEquals(Arrays.asList("0 400x400"), retriever.asked);
        assertEquals(4200, preview.durationMs);
        // Shot upright: 1080 wide and 1920 high as it plays.
        assertEquals(MediaAlbum.shapeOf(1080, 1920), MediaAlbumShapes.known("vfs:/chat/clip.mp4"));
        assertTrue(retriever.released);
        assertEquals(1, closes.size());
    }

    @Test
    public void a_plain_file_is_read_by_its_path_once_and_its_frame_is_never_larger_than_the_video()
    {
        final String local = "/khandaq-test/small.mp4";
        header(DataSource.toDataSource(local), "320", "240", "0", "1500");
        // No sync frame at 0: the one nearest to 1 s.
        final Bitmap frame = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 1_000_000L, 320, 320, frame);
        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;
        VideoPreview.store = vfsPath ->
        {
            throw new AssertionError("a plain file went to the store");
        };

        final VideoPreview preview = VideoPreview.read("vfs:/chat/small.mp4", local, "/chat/small.mp4", 1200);

        assertEquals(Arrays.asList("path " + local), retriever.sources);
        assertEquals(Arrays.asList("0 320x320", "1000000 320x320"), retriever.asked);
        assertSame(frame, preview.frame);
        assertEquals(1500, preview.durationMs);
        assertTrue(retriever.released);
    }

    @Test
    public void a_video_with_no_frame_gives_none_and_one_that_fails_gives_nothing()
    {
        final String local = "/khandaq-test/no-frame.mp4";
        header(DataSource.toDataSource(local), "640", "360", "0", "900");
        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;
        final VideoPreview preview = VideoPreview.read("vfs:/chat/no-frame.mp4", local, null, 1200);
        assertNull(preview.frame);
        assertEquals(900, preview.durationMs);
        assertEquals(Arrays.asList("0 640x640", "1000000 640x640", "-1 640x640"), retriever.asked);

        ShadowMediaMetadataRetriever.addException(DataSource.toDataSource("/khandaq-test/broken.mp4"),
                                                  new IllegalArgumentException("broken"));
        final VideoPreview broken = VideoPreview.read("vfs:/chat/broken.mp4", "/khandaq-test/broken.mp4", null, 1200);
        assertNull(broken.frame);
        assertEquals(-1, broken.durationMs);
        assertNull(VideoPreview.read("vfs:/chat/none.mp4", null, null, 1200).frame);
    }

    @Test
    public void android_8_0_scales_the_frame_down_as_soon_as_it_is_taken()
    {
        final Bitmap wide = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888);
        final Bitmap scaled = VideoPreview.scaledDown(wide, 400);
        assertEquals(400, scaled.getWidth());
        assertEquals(225, scaled.getHeight());
        assertTrue("the frame at the video's own size is kept", wide.isRecycled());

        final Bitmap tall = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888);
        final Bitmap tallScaled = VideoPreview.scaledDown(tall, 400);
        assertEquals(225, tallScaled.getWidth());
        assertEquals(400, tallScaled.getHeight());

        final Bitmap small = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888);
        assertSame(small, VideoPreview.scaledDown(small, 400));
        assertNull(VideoPreview.scaledDown(null, 400));
    }

    @Test
    public void the_cache_of_pictures_counts_bytes()
    {
        assertTrue(ChatMediaHelper.VIDEO_THUMB_CACHE_BYTES <= 48 * 1024 * 1024);
        assertEquals(ChatMediaHelper.VIDEO_THUMB_CACHE_BYTES, ChatMediaHelper.videoThumbCache().maxSize());

        // 100 x 100 at 4 bytes a pixel: 40,000 bytes each.
        final LruCache<String, Bitmap> cache = ChatMediaHelper.newVideoThumbCache(100_000);
        final Bitmap first = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        cache.put("a", first);
        cache.put("b", Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888));
        assertEquals(80_000, cache.size());
        cache.put("c", Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888));
        assertEquals(80_000, cache.size());
        assertNull("the oldest picture stays past the limit", cache.get("a"));
        assertNotNull(cache.get("b"));
        assertNotNull(cache.get("c"));
        assertFalse("a picture that left the cache was recycled: a view may still show it", first.isRecycled());

        // A picture larger than the whole cache is not kept at all.
        cache.put("large", Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888));
        assertNull(cache.get("large"));
        assertTrue(cache.size() <= 100_000);
    }

    @Test
    public void the_preview_of_a_video_makes_no_copy_of_it() throws Exception
    {
        final String helper = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/ChatMediaHelper.java")), StandardCharsets.UTF_8);
        final int start = helper.indexOf("static void bindVideoPreview(final Context context, final String vfsPath,");
        final int end = helper.indexOf("/** As above, for a video on its own", start);
        assertTrue(start > 0 && end > start);
        final String bind = helper.substring(start, end);
        assertFalse("the preview of a video copies it out of the store", bind.contains("resolveVfsToCachedPath"));
        assertTrue(bind.contains("VideoPreview.read("));
    }
}
