package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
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
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

    /** Every data source it is given, and every scaled frame it is asked for, with the option it is asked with. */
    private static final class CountingRetriever extends MediaMetadataRetriever
    {
        final List<String> sources = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        final List<Integer> options = new ArrayList<>();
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
            options.add(option);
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
        // A frame with something in it: a blank one would send the reader on to 1 s and to the middle.
        final Bitmap frame = halves(400, 225);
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
        // No frame at 0: the first sync frame at 1 s or after it. Blank as it is, it is the only frame read of a video
        // of 1.5 s, so it is the picture.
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

    // KHANDAQ (task 35b on Android, docs/LARGE-FILES.md section 11.1): the picture of a video, past a frame of nearly
    // one colour. The frames are those of iOS's ChatFileMediaLoaderTests, drawn here with y from the top.

    private static final int FRAME_WIDTH = 360;
    private static final int FRAME_HEIGHT = 416;

    private static Paint paint(final int red, final int green, final int blue)
    {
        final Paint paint = new Paint();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(red, green, blue));
        return paint;
    }

    private static void fill(final Canvas canvas, final int red, final int green, final int blue, final float left,
                             final float top, final float width, final float height)
    {
        canvas.drawRect(left, top, left + width, top + height, paint(red, green, blue));
    }

    private static Bitmap solid(final int width, final int height, final int red, final int green, final int blue)
    {
        final Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        frame.eraseColor(Color.rgb(red, green, blue));
        return frame;
    }

    /** A frame whose start half is black and whose end half is white: as far from blank as a frame can be. */
    private static Bitmap halves(final int width, final int height)
    {
        final Bitmap frame = solid(width, height, 0, 0, 0);
        fill(new Canvas(frame), 255, 255, 255, width / 2f, 0, width - width / 2f, height);
        return frame;
    }

    /**
     * A screen recording that opens on a page still loading, as the owner's video of 22.12.2026 did: the light ground
     * of the page, two grey lines where its text will stand, its scroll bar with the thumb along the right edge.
     */
    private static Bitmap loadingPage()
    {
        final Bitmap frame = solid(FRAME_WIDTH, FRAME_HEIGHT, 244, 244, 246);
        final Canvas canvas = new Canvas(frame);
        fill(canvas, 236, 236, 238, 24, 40, 220, 12);
        fill(canvas, 236, 236, 238, 24, 64, 160, 12);
        fill(canvas, 232, 232, 232, FRAME_WIDTH - 5, 0, 5, FRAME_HEIGHT);
        fill(canvas, 206, 206, 206, FRAME_WIDTH - 5, 24, 5, 56);
        return frame;
    }

    /** A street at night: a dark sky over dark ground, three houses with lit windows, the moon and a lamp. */
    private static Bitmap streetAtNight()
    {
        final Bitmap frame = solid(FRAME_WIDTH, FRAME_HEIGHT, 14, 16, 28);
        final Canvas canvas = new Canvas(frame);
        final int ground = 116;
        fill(canvas, 30, 27, 24, 0, FRAME_HEIGHT - ground, FRAME_WIDTH, ground);
        for (int[] house : new int[][]{{20, 90, 170}, {130, 100, 220}, {250, 90, 150}})
        {
            final int left = house[0];
            final int side = house[1];
            final int tall = house[2];
            fill(canvas, 36, 36, 44, left, FRAME_HEIGHT - ground - tall, side, tall);
            for (int row = ground + 20; row < ground + tall - 14; row += 28)
            {
                for (int column = left + 12; column < left + side - 14; column += 24)
                {
                    if ((column * 7 + row * 3) % 5 != 0)
                    {
                        fill(canvas, 240, 200, 120, column, FRAME_HEIGHT - row - 14, 10, 14);
                    }
                }
            }
        }
        canvas.drawOval(new RectF(282, 42, 318, 78), paint(226, 226, 212));
        fill(canvas, 80, 80, 80, 118, FRAME_HEIGHT - ground - 70, 4, 70);
        canvas.drawOval(new RectF(113, FRAME_HEIGHT - ground - 77, 127, FRAME_HEIGHT - ground - 63),
                        paint(255, 236, 170));
        return frame;
    }

    /** An even sky with nothing in it, its blue a little deeper at the top than at the horizon. */
    private static Bitmap evenSky()
    {
        final Bitmap frame = solid(FRAME_WIDTH, FRAME_HEIGHT, 0, 0, 0);
        final Canvas canvas = new Canvas(frame);
        final int[] top = {110, 160, 220};
        final int[] horizon = {160, 196, 234};
        for (int y = 0; y < FRAME_HEIGHT; y++)
        {
            // The last row is the horizon.
            final double share = (FRAME_HEIGHT - 1 - y) / (double) (FRAME_HEIGHT - 1);
            fill(canvas, (int) Math.round(horizon[0] + (top[0] - horizon[0]) * share),
                 (int) Math.round(horizon[1] + (top[1] - horizon[1]) * share),
                 (int) Math.round(horizon[2] + (top[2] - horizon[2]) * share), 0, y, FRAME_WIDTH, 1);
        }
        return frame;
    }

    /**
     * The rule of section 11.1 in numbers: a frame is blank when the spread of its brightness is under 6 of 255. The
     * opening of the owner's video, a page still loading, is far under it; a street at night is far over it, dark as it
     * is; so is an even sky, whose blue deepens from the horizon up.
     */
    @Test
    public void a_frame_of_nearly_one_colour_is_blank_and_a_dark_or_an_even_picture_is_not()
    {
        assertEquals(6, VideoPreview.BLANK_SPREAD, 0);
        assertEquals(32, VideoPreview.BLANK_SAMPLE_SIDE);
        final double page = VideoPreview.brightnessSpread(loadingPage());
        final double night = VideoPreview.brightnessSpread(streetAtNight());
        final double sky = VideoPreview.brightnessSpread(evenSky());
        assertTrue("a page still loading: " + page, page < 3);
        assertTrue("a street at night: " + night, night > 18);
        assertTrue("an even sky: " + sky, sky > 9);
        assertTrue(VideoPreview.isBlank(loadingPage()));
        assertFalse(VideoPreview.isBlank(streetAtNight()));
        assertFalse(VideoPreview.isBlank(evenSky()));
        // One colour has no spread, whichever it is, and neither has a frame of one pixel.
        assertEquals(0, VideoPreview.brightnessSpread(solid(640, 360, 255, 255, 255)), 1e-9);
        assertEquals(0, VideoPreview.brightnessSpread(solid(640, 360, 0, 0, 0)), 1e-9);
        assertEquals(0, VideoPreview.brightnessSpread(solid(1, 1, 120, 40, 200)), 1e-9);
        assertTrue(VideoPreview.isBlank(solid(640, 360, 0, 0, 0)));
        // The line is at 6: grey halves 11 apart spread by 5.5 and are blank, halves 13 apart by 6.5 and are not.
        final Bitmap near = solid(64, 64, 100, 100, 100);
        fill(new Canvas(near), 111, 111, 111, 32, 0, 32, 64);
        final Bitmap apart = solid(64, 64, 100, 100, 100);
        fill(new Canvas(apart), 113, 113, 113, 32, 0, 32, 64);
        assertEquals(5.5, VideoPreview.brightnessSpread(near), 0.01);
        assertEquals(6.5, VideoPreview.brightnessSpread(apart), 0.01);
        assertTrue(VideoPreview.isBlank(near));
        assertFalse(VideoPreview.isBlank(apart));
        // Black and white halves spread by 127.5, at any size, one under 32 pixels a side too.
        assertEquals(127.5, VideoPreview.brightnessSpread(halves(400, 225)), 0.01);
        assertEquals(127.5, VideoPreview.brightnessSpread(halves(10, 6)), 0.01);
        // Each pixel of the copy is the mean of its part of the frame, not one pixel of it picked out: every part of 2
        // by 2 of this frame holds one white pixel, at its start corner or at its end corner, so the copy is one grey.
        final Bitmap scattered = solid(64, 64, 0, 0, 0);
        for (int across = 0; across < 32; across++)
        {
            for (int down = 0; down < 32; down++)
            {
                final int corner = (across + down) % 2;
                scattered.setPixel(2 * across + corner, 2 * down + corner, Color.WHITE);
            }
        }
        assertEquals(0, VideoPreview.brightnessSpread(scattered), 1e-9);
        // The weights of the brightness: green counts most, blue least.
        final Bitmap red = solid(64, 64, 0, 0, 0);
        fill(new Canvas(red), 255, 0, 0, 32, 0, 32, 64);
        final Bitmap green = solid(64, 64, 0, 0, 0);
        fill(new Canvas(green), 0, 255, 0, 32, 0, 32, 64);
        final Bitmap blue = solid(64, 64, 0, 0, 0);
        fill(new Canvas(blue), 0, 0, 255, 32, 0, 32, 64);
        assertEquals(0.299 * 255 / 2, VideoPreview.brightnessSpread(red), 0.01);
        assertEquals(0.587 * 255 / 2, VideoPreview.brightnessSpread(green), 0.01);
        assertEquals(0.114 * 255 / 2, VideoPreview.brightnessSpread(blue), 0.01);
    }

    /** Where the picture of a video is looked for: its first frame, the frame at 1 s, and its middle once over 2 s. */
    @Test
    public void the_picture_of_a_video_is_looked_for_at_its_start_at_one_second_and_in_its_middle()
    {
        assertArrayEquals(new long[]{0, 1_000_000L}, VideoPreview.frameTimesUs(-1));
        assertArrayEquals(new long[]{0, 1_000_000L}, VideoPreview.frameTimesUs(800));
        assertArrayEquals(new long[]{0, 1_000_000L}, VideoPreview.frameTimesUs(2_000));
        assertArrayEquals(new long[]{0, 1_000_000L, 1_000_500L}, VideoPreview.frameTimesUs(2_001));
        assertArrayEquals(new long[]{0, 1_000_000L, 6_000_000L}, VideoPreview.frameTimesUs(12_000));
    }

    /**
     * A video that opens on a page still loading, as the owner's screen recording did, shows the picture it comes to;
     * it stood in the log as a box of light grey. The frame at 1 s is the first sync frame there or after it, never the
     * one before it; nothing is read past the picture taken, and the page is recycled at once.
     */
    @Test
    public void a_video_that_opens_on_a_page_still_loading_shows_the_picture_it_comes_to()
    {
        final String local = "/khandaq-test/recording.mp4";
        header(DataSource.toDataSource(local), "360", "416", "0", "4000");
        final Bitmap page = loadingPage();
        final Bitmap night = streetAtNight();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 0, 416, 416, page);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 1_000_000L, 416, 416, night);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 2_000_000L, 416, 416, evenSky());
        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;

        final VideoPreview preview = VideoPreview.read("vfs:/chat/recording.mp4", local, null, 1200);

        assertSame("not the street the video comes to", night, preview.frame);
        assertEquals(Arrays.asList("0 416x416", "1000000 416x416"), retriever.asked);
        assertEquals(Arrays.asList(MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MediaMetadataRetriever.OPTION_NEXT_SYNC),
                     retriever.options);
        assertTrue("the page is kept", page.isRecycled());
        assertFalse(night.isRecycled());
        assertEquals(4000, preview.durationMs);
    }

    /** A video blank at its start and at 1 s shows its middle, once it is longer than 2 s. */
    @Test
    public void a_video_blank_at_its_start_and_at_one_second_shows_its_middle()
    {
        final String local = "/khandaq-test/fade.mp4";
        header(DataSource.toDataSource(local), "1280", "720", "0", "10000");
        final Bitmap white = solid(1200, 675, 255, 255, 255);
        final Bitmap page = loadingPage();
        final Bitmap sky = evenSky();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 0, 1200, 1200, white);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 1_000_000L, 1200, 1200, page);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 5_000_000L, 1200, 1200, sky);
        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;

        final VideoPreview preview = VideoPreview.read("vfs:/chat/fade.mp4", local, null, 1200);

        assertSame(sky, preview.frame);
        assertEquals(Arrays.asList("0 1200x1200", "1000000 1200x1200", "5000000 1200x1200"), retriever.asked);
        assertEquals(Arrays.asList(MediaMetadataRetriever.OPTION_CLOSEST_SYNC, MediaMetadataRetriever.OPTION_NEXT_SYNC,
                                   MediaMetadataRetriever.OPTION_NEXT_SYNC), retriever.options);
        assertTrue("the first frame is kept", white.isRecycled());
        assertTrue("the page is kept", page.isRecycled());
        assertFalse(sky.isRecycled());
    }

    /**
     * A video of nearly one colour at each place looked at shows its first frame, as before: its picture is that
     * colour.
     */
    @Test
    public void a_video_of_one_colour_shows_its_first_frame()
    {
        final String local = "/khandaq-test/dark.mp4";
        header(DataSource.toDataSource(local), "640", "360", "0", "3000");
        final Bitmap black = solid(640, 360, 0, 0, 0);
        final Bitmap grey = solid(640, 360, 80, 80, 80);
        final Bitmap lighter = solid(640, 360, 120, 120, 120);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 0, 640, 640, black);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 1_000_000L, 640, 640, grey);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(local), 1_500_000L, 640, 640, lighter);
        final CountingRetriever retriever = new CountingRetriever();
        VideoPreview.retrievers = () -> retriever;

        final VideoPreview preview = VideoPreview.read("vfs:/chat/dark.mp4", local, null, 1200);

        assertSame("not its first frame", black, preview.frame);
        assertFalse(black.isRecycled());
        assertEquals(Arrays.asList("0 640x640", "1000000 640x640", "1500000 640x640"), retriever.asked);
        assertTrue("a frame not taken is kept", grey.isRecycled());
        assertTrue("a frame not taken is kept", lighter.isRecycled());
    }

    /**
     * Only the picture in the log looks past a blank frame: the poster of a BEGIN is made from the first frame still
     * (docs/LARGE-FILES.md section 11.3), as on iOS, and the bubble's picture comes from {@link VideoPreview#read}. A
     * circle's poster is its cover (task 47, below).
     */
    @Test
    public void the_poster_of_a_begin_is_still_made_from_the_first_frame() throws Exception
    {
        final String pictures = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/BeginTailPictures.java")), StandardCharsets.UTF_8);
        final String flat = pictures.replaceAll("\\s+", " ");
        assertTrue(flat.contains(
                ": posterOf(VideoPreview.frameOf(retriever, BeginTail.POSTER_MAX_SIDE), posterMaxBytes);"));
        assertTrue(flat.contains(
                "? posterOf(VideoPreview.coverOf(retriever, BeginTail.POSTER_MAX_SIDE, lengthMs), posterMaxBytes)"));
        assertFalse(pictures.contains("pictureOf("));
        final String preview = new String(Files.readAllBytes(Paths.get(
                "src/main/java/com/zoffcc/applications/trifa/VideoPreview.java")), StandardCharsets.UTF_8);
        assertTrue(preview.contains("final Bitmap frame = circle ? coverOf(retriever, side, durationMs) "
                                    + ": pictureOf(retriever, side, durationMs);"));
    }

    /**
     * KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): wherever a circle stands still it shows its cover: its tile
     * in the conversation, a reply's quote and the gallery's row of a circle bind it through bindCirclePreview, which
     * reads it as a circle under a key of its own, apart from the picture of the same file as a video.
     */
    @Test
    public void a_circle_stands_still_on_its_cover_in_the_log_the_quote_and_the_gallery()
    {
        final String java = "src/main/java/com/zoffcc/applications/trifa/";
        for (final String place : new String[]{"CircleTileView.java", "CircleQuote.java"})
        {
            final String source = ChatPinsTest.bare(ChatPinsTest.read(java + place));
            assertTrue(place, source.contains("ChatMediaHelper.bindCirclePreview("));
            assertFalse(place, source.contains("bindVideoPreview"));
        }
        ChatPinsTest.assertInOrder(ChatPinsTest.bare(ChatPinsTest.read(java + "ChatMediaGalleryActivity.java")),
                                   "if((item.kind==ChatGallery.Kind.CIRCLE)&&isHere&&(item.mediaPath!=null))",
                                   "ChatMediaHelper.bindCirclePreview(row.getContext(),item.mediaPath,item.id,");
        final String helper = ChatPinsTest.bare(ChatPinsTest.read(java + "ChatMediaHelper.java"));
        assertTrue(ChatPinsTest.body(helper, "staticvoidbindCirclePreview(").contains(
                "bindVideoPreviewSavedLater(context,vfsPath,messageId,()->exportPath,previewImage,onLength,"
                + "playOnFrame,true);"));
        final String worker = ChatPinsTest.body(helper, "staticvoidbindVideoPreviewSavedLater(finalContextcontext,"
                + "finalStringvfsPath,finallongmessageId,finalSupplier<String>exportPath,finalImageViewpreviewImage,"
                + "finalVideoLengthShownonLength,finalbooleanplayOnFrame,finalbooleancircle)");
        assertTrue(worker.contains(
                "finalStringcacheKey=(circle?\"cover:\":\"\")+(playOnFrame?vfsPath:\"frame:\"+vfsPath);"));
        assertTrue(worker.contains("VideoPreview.read(vfsPath,localPath,storePath,videoThumbMaxSide(context),circle)"));
    }

    // KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): the cover of a circle, a second in or its middle, its first
    // frame when the frame there is blank. A camera that has only just started gives the first frames of a circle dark,
    // the owner's screenshot of 22.12.2026; dark is not blank (a street at night stands here for it), so the picture of
    // a video took it.

    private static final String CIRCLE = "/khandaq-test/circle_1a2b3c4d.mp4";

    private static VideoPreview readCircle(final CountingRetriever retriever)
    {
        VideoPreview.retrievers = () -> retriever;
        return VideoPreview.read("vfs:/chat/circle_1a2b3c4d.mp4", CIRCLE, null, 1200, true);
    }

    @Test
    public void a_circle_shows_its_cover_a_second_in_not_the_dark_start_of_its_camera()
    {
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "12500");
        final Bitmap night = streetAtNight();
        final Bitmap sky = evenSky();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 0, 480, 480, night);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 1_000_000L, 480, 480, sky);
        // As a video, its picture is its first frame, dark as it is.
        final CountingRetriever asVideo = new CountingRetriever();
        VideoPreview.retrievers = () -> asVideo;
        assertSame(night, VideoPreview.read("vfs:/chat/circle_1a2b3c4d.mp4", CIRCLE, null, 1200).frame);

        final CountingRetriever retriever = new CountingRetriever();
        final VideoPreview preview = readCircle(retriever);

        assertSame("not the frame a second in", sky, preview.frame);
        // Decoded exactly there, not at a sync frame before it, which may be the first; nothing else is read.
        assertEquals(Collections.singletonList("1000000 480x480"), retriever.asked);
        assertEquals(Collections.singletonList(MediaMetadataRetriever.OPTION_CLOSEST), retriever.options);
        assertEquals(12500, preview.durationMs);
    }

    @Test
    public void a_circle_shorter_than_two_seconds_shows_its_middle()
    {
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "1500");
        final Bitmap sky = evenSky();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 0, 480, 480, streetAtNight());
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 750_000L, 480, 480, sky);
        final CountingRetriever retriever = new CountingRetriever();

        assertSame(sky, readCircle(retriever).frame);
        assertEquals(Collections.singletonList("750000 480x480"), retriever.asked);
    }

    @Test
    public void a_circle_blank_at_its_cover_shows_its_first_frame()
    {
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "12500");
        final Bitmap night = streetAtNight();
        final Bitmap page = loadingPage();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 0, 480, 480, night);
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 1_000_000L, 480, 480, page);
        final CountingRetriever retriever = new CountingRetriever();

        assertSame(night, readCircle(retriever).frame);
        assertEquals(Arrays.asList("1000000 480x480", "0 480x480"), retriever.asked);
        assertEquals(Arrays.asList(MediaMetadataRetriever.OPTION_CLOSEST, MediaMetadataRetriever.OPTION_CLOSEST_SYNC),
                     retriever.options);
        assertTrue("the blank frame is kept", page.isRecycled());
        assertFalse(night.isRecycled());
    }

    @Test
    public void a_circle_whose_length_is_not_known_shows_its_first_frame_and_a_blank_cover_stays_when_it_has_none()
    {
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "0");
        final Bitmap night = streetAtNight();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 0, 480, 480, night);
        final CountingRetriever retriever = new CountingRetriever();
        assertSame(night, readCircle(retriever).frame);
        assertEquals(Collections.singletonList("0 480x480"), retriever.asked);

        ShadowMediaMetadataRetriever.reset();
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "1500");
        final Bitmap page = loadingPage();
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 750_000L, 480, 480, page);
        final CountingRetriever none = new CountingRetriever();
        assertSame("no first frame to read: the blank cover all the same", page, readCircle(none).frame);
        // The cover, then the first frame as frameOf looks for it: at 0, at 1 s, wherever the extractor finds one.
        assertEquals(Arrays.asList("750000 480x480", "0 480x480", "1000000 480x480", "-1 480x480"), none.asked);
        assertFalse(page.isRecycled());
    }

    /**
     * A circle's BEGIN (docs/VIDEO-MESSAGES.md section 4) carries the tag's length and side and, since task 47, its
     * cover as its poster, the picture the receiver shows once it is here; any other video its first frame.
     */
    @Test
    public void a_circles_begin_carries_its_cover_as_its_poster()
    {
        header(DataSource.toDataSource(CIRCLE), "480", "480", "0", "12533");
        final int side = BeginTail.POSTER_MAX_SIDE;
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 0, side, side, streetAtNight());
        ShadowMediaMetadataRetriever.addScaledFrame(DataSource.toDataSource(CIRCLE), 1_000_000L, side, side, evenSky());
        VideoPreview.retrievers = CountingRetriever::new;
        final com.zoffcc.applications.sorm.GroupMessage g = new com.zoffcc.applications.sorm.GroupMessage();
        g.file_name = "circle_1a2b3c4d.mp4";
        g.filesize = 1_600_000L;
        g.msg_id_hash = VideoMessages.writeTagHex(12_500L, 480, new byte[VideoMessages.RANDOM_BYTES]);
        g.filename_fullpath = CIRCLE;

        final ByteBuffer circle = ByteBuffer.wrap(BeginTailPictures.tailOf(g)).order(ByteOrder.BIG_ENDIAN);
        assertEquals(480, circle.getShort(5) & 0xFFFF);
        assertEquals(480, circle.getShort(7) & 0xFFFF);
        assertEquals(12_500, circle.getInt(9));
        assertTrue("its cover, the sky", brightness(poster(circle)) > 150);

        // The same file under an id that is no circle's: a video, whose poster is its first frame.
        g.msg_id_hash = "5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c5d0f7a1c";
        final ByteBuffer video = ByteBuffer.wrap(BeginTailPictures.tailOf(g)).order(ByteOrder.BIG_ENDIAN);
        assertEquals(12_533, video.getInt(9));
        assertTrue("its first frame, the night", brightness(poster(video)) < 60);
    }

    /** The poster of a tail (docs/LARGE-FILES.md section 11.3: its length at 13, its JPEG from 15), decoded. */
    private static Bitmap poster(final ByteBuffer tail)
    {
        final int length = tail.getShort(13) & 0xFFFF;
        assertTrue(length > 0);
        final Bitmap decoded = BitmapFactory.decodeByteArray(tail.array(), 15, length);
        assertNotNull(decoded);
        return decoded;
    }

    /** The mean of 0.299 R + 0.587 G + 0.114 B over a picture, 0 to 255. */
    private static double brightness(final Bitmap picture)
    {
        double sum = 0;
        for (int y = 0; y < picture.getHeight(); y++)
        {
            for (int x = 0; x < picture.getWidth(); x++)
            {
                final int pixel = picture.getPixel(x, y);
                sum += 0.299 * Color.red(pixel) + 0.587 * Color.green(pixel) + 0.114 * Color.blue(pixel);
            }
        }
        return sum / ((double) picture.getWidth() * picture.getHeight());
    }
}
