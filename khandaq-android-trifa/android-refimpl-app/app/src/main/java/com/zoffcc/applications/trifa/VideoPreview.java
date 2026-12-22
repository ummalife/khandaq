package com.zoffcc.applications.trifa;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.io.IOException;
import java.util.function.Supplier;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (task 18, X1c): what the picture of a video needs, read with one {@link MediaMetadataRetriever} and one
 * setDataSource: a frame no larger than a preview shows it, the length, and the shape for the grid of an album
 * (MediaAlbumShapes). A video of the encrypted store is read through {@link VfsMediaDataSource}, with no copy of it
 * anywhere else.
 */
final class VideoPreview
{
    private static final String TAG = "trifa.VideoPreview";

    /** Opens a file of the encrypted store; a folder of plain files in tests. */
    interface Store
    {
        VfsMediaDataSource.Reader open(String vfsPath) throws IOException;
    }

    @VisibleForTesting
    static Store store = VfsMediaDataSource::openVfs;
    @VisibleForTesting
    static Supplier<MediaMetadataRetriever> retrievers = MediaMetadataRetriever::new;

    @Nullable
    final Bitmap frame;
    /** -1 when it is not known. */
    final long durationMs;

    private VideoPreview(@Nullable Bitmap frame, long durationMs)
    {
        this.frame = frame;
        this.durationMs = durationMs;
    }

    /**
     * Reads the video at {@code localPath}, a plain file, or else the one at {@code vfsPath} in the encrypted store.
     * The frame fits in a square of {@code maxSide} pixels and is never larger than the video; the shape is kept under
     * {@code shapeKey}. Runs on a thread of its own: it reads the file.
     */
    static VideoPreview read(@Nullable String shapeKey, @Nullable String localPath, @Nullable String vfsPath,
                             int maxSide)
    {
        return read(shapeKey, localPath, vfsPath, maxSide, false);
    }

    /**
     * The same; for a {@code circle} (task 47, docs/VIDEO-MESSAGES.md section 5) the frame is its cover
     * ({@link #coverOf}), for any other video its picture ({@link #pictureOf}).
     */
    static VideoPreview read(@Nullable String shapeKey, @Nullable String localPath, @Nullable String vfsPath,
                             int maxSide, boolean circle)
    {
        if (localPath == null && vfsPath == null)
        {
            return new VideoPreview(null, -1);
        }
        MediaMetadataRetriever retriever = null;
        VfsMediaDataSource source = null;
        try
        {
            retriever = retrievers.get();
            if (localPath != null)
            {
                retriever.setDataSource(localPath);
            }
            else
            {
                source = new VfsMediaDataSource(store.open(vfsPath));
                retriever.setDataSource(source);
            }
            MediaAlbumShapes.keepVideoFrom(shapeKey, retriever);
            final long durationMs = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            final int largest = (int) Math.max(
                    number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)),
                    number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)));
            final int side = Math.max(1, (largest > 0) ? Math.min(maxSide, largest) : maxSide);
            final Bitmap frame = circle ? coverOf(retriever, side, durationMs) : pictureOf(retriever, side, durationMs);
            return new VideoPreview(frame, durationMs);
        }
        catch (Exception e)
        {
            Log.i(TAG, "read:EE:" + e.getMessage());
            return new VideoPreview(null, -1);
        }
        finally
        {
            if (retriever != null)
            {
                try
                {
                    retriever.release();
                }
                catch (Exception ignored)
                {
                }
            }
            if (source != null)
            {
                try
                {
                    source.close();
                }
                catch (IOException ignored)
                {
                }
            }
        }
    }

    /**
     * The first frame; some encoders put no sync frame at 0 (screen recorders, trimmed clips): then the sync frame
     * nearest to 1 s, then whatever frame the extractor finds representative. The poster of a BEGIN is made from it
     * (docs/LARGE-FILES.md section 11.3: a video from its first frame).
     */
    static Bitmap frameOf(MediaMetadataRetriever retriever, int side)
    {
        Bitmap frame = frameAt(retriever, 0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side);
        if (frame == null)
        {
            frame = frameAt(retriever, 1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side);
        }
        if (frame == null)
        {
            frame = frameAt(retriever, -1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side);
        }
        return frame;
    }

    /** The side of the copy of a frame {@link #brightnessSpread} reads, in pixels. */
    static final int BLANK_SAMPLE_SIDE = 32;
    /** The spread of brightness under which a frame is blank, of 255. */
    static final double BLANK_SPREAD = 6;

    /**
     * KHANDAQ (the owner's screenshot of 22.12.2026, task 35b, docs/LARGE-FILES.md section 11.1): where the picture of
     * a video is looked for, in microseconds and in this order: its first frame, the frame at 1 s, its middle. The
     * middle only when the length is known and over 2 s.
     */
    static long[] frameTimesUs(long durationMs)
    {
        if (durationMs > 2_000)
        {
            return new long[]{0, 1_000_000L, durationMs * 500L};
        }
        return new long[]{0, 1_000_000L};
    }

    /**
     * The spread of the brightness of a frame: the standard deviation of 0.299 R + 0.587 G + 0.114 B (0 to 255) over a
     * copy of it {@link #BLANK_SAMPLE_SIDE} pixels a side, each pixel of the copy the mean of its part of the frame.
     */
    static double brightnessSpread(Bitmap frame)
    {
        final int width = frame.getWidth();
        final int height = frame.getHeight();
        final int side = BLANK_SAMPLE_SIDE;
        final double[] sums = new double[side * side];
        final int[] counts = new int[side * side];
        final int[] row = new int[width];
        for (int y = 0; y < height; y++)
        {
            frame.getPixels(row, 0, width, 0, y, width, 1);
            final int cellRow = (int) ((long) y * side / height) * side;
            for (int x = 0; x < width; x++)
            {
                final int pixel = row[x];
                final int cell = cellRow + (int) ((long) x * side / width);
                sums[cell] += 0.299 * ((pixel >> 16) & 0xFF) + 0.587 * ((pixel >> 8) & 0xFF) + 0.114 * (pixel & 0xFF);
                counts[cell]++;
            }
        }
        double sum = 0;
        double squares = 0;
        int cells = 0;
        for (int cell = 0; cell < sums.length; cell++)
        {
            // A frame narrower or lower than the copy leaves some of its cells empty.
            if (counts[cell] > 0)
            {
                final double brightness = sums[cell] / counts[cell];
                sum += brightness;
                squares += brightness * brightness;
                cells++;
            }
        }
        if (cells == 0)
        {
            return 0;
        }
        final double mean = sum / cells;
        return Math.sqrt(Math.max(0, squares / cells - mean * mean));
    }

    /**
     * Whether a frame is nearly one colour, as the opening of a video that fades in from white or black, or of a screen
     * recording that starts on a page still loading, is: its {@link #brightnessSpread} is under {@link #BLANK_SPREAD}.
     * Such a frame is not the picture of the video (docs/LARGE-FILES.md section 11.1).
     */
    static boolean isBlank(Bitmap frame)
    {
        return brightnessSpread(frame) < BLANK_SPREAD;
    }

    /**
     * KHANDAQ (task 35b on Android, docs/LARGE-FILES.md section 11.1): the picture of a video, the first frame of
     * {@link #frameTimesUs} that is read and is not blank. The first is the sync frame nearest to the start, as
     * {@link #frameOf} takes it; each later one the first sync frame at its time or after it, never the one before it,
     * which may be the first again. The first one read when every one is blank (a video of one colour shows that
     * colour); when none is read, whatever frame the extractor finds representative, as before; null when there is
     * none. The frames read and not taken are recycled at once.
     */
    static Bitmap pictureOf(MediaMetadataRetriever retriever, int side, long durationMs)
    {
        Bitmap firstRead = null;
        final long[] times = frameTimesUs(durationMs);
        for (int index = 0; index < times.length; index++)
        {
            final int option = (index == 0) ? MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                                             : MediaMetadataRetriever.OPTION_NEXT_SYNC;
            final Bitmap frame = frameAt(retriever, times[index], option, side);
            if (frame == null)
            {
                continue;
            }
            if (!isBlank(frame))
            {
                if (firstRead != null && firstRead != frame)
                {
                    firstRead.recycle();
                }
                return frame;
            }
            if (firstRead == null)
            {
                firstRead = frame;
            }
            else if (frame != firstRead)
            {
                frame.recycle();
            }
        }
        if (firstRead != null)
        {
            return firstRead;
        }
        return frameAt(retriever, -1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side);
    }

    /**
     * KHANDAQ (task 47, docs/VIDEO-MESSAGES.md section 5): the cover of a circle {@code durationMs} long, its picture
     * wherever it stands still: the frame {@link VideoMessages#coverMs} says (a second in, or its middle), decoded
     * exactly there; its first frame when that one is blank or cannot be read, or the length is not known. A camera
     * that has only just started gives the first frames of a circle dark, which its first frame showed. The cover
     * frame not taken is recycled at once; when the first frame cannot be read either, the blank one stays the cover.
     */
    static Bitmap coverOf(MediaMetadataRetriever retriever, int side, long durationMs)
    {
        final long atMs = VideoMessages.coverMs(durationMs, false);
        final Bitmap cover = (atMs > 0)
                             ? frameAt(retriever, atMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST, side) : null;
        if (cover != null && !isBlank(cover))
        {
            return cover;
        }
        final Bitmap first = frameOf(retriever, side);
        if (first == null)
        {
            return cover;
        }
        if (cover != null && cover != first)
        {
            cover.recycle();
        }
        return first;
    }

    private static Bitmap frameAt(MediaMetadataRetriever retriever, long timeUs, int option, int side)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
        {
            // Scaled by the decoder: the frame at the video's own size never exists.
            return retriever.getScaledFrameAtTime(timeUs, option, side, side);
        }
        return scaledDown(retriever.getFrameAtTime(timeUs, option), side);
    }

    /** Android 8.0 has no scaled frames: the frame is made smaller as soon as it is taken. */
    @VisibleForTesting
    static Bitmap scaledDown(@Nullable Bitmap frame, int side)
    {
        if (frame == null)
        {
            return null;
        }
        final int largest = Math.max(frame.getWidth(), frame.getHeight());
        if (largest <= side)
        {
            return frame;
        }
        final float scale = side / (float) largest;
        final Bitmap scaled = Bitmap.createScaledBitmap(frame, Math.max(1, Math.round(frame.getWidth() * scale)),
                                                        Math.max(1, Math.round(frame.getHeight() * scale)), true);
        if (scaled != frame)
        {
            frame.recycle();
        }
        return scaled;
    }

    /**
     * KHANDAQ (inbox #177, docs/MEDIA-BOX.md): the width and the height the video at {@code path} plays at, upright
     * (the rotation of its header applied), from its header; null when they cannot be read. {@code path} as an entry
     * knows it: a file of the encrypted store, a content URI or a plain file. Reads the file: off the main thread.
     */
    @Nullable
    static int[] uprightSize(final Context context, final String path)
    {
        MediaMetadataRetriever retriever = null;
        VfsMediaDataSource source = null;
        try
        {
            retriever = retrievers.get();
            if (path.startsWith("content://"))
            {
                retriever.setDataSource(context, Uri.parse(path));
            }
            else if (MainActivity.VFS_ENCRYPT && HelperFiletransfer.isIocipherVirtualPath(path))
            {
                source = new VfsMediaDataSource(store.open(path));
                retriever.setDataSource(source);
            }
            else
            {
                retriever.setDataSource(path);
            }
            final long width = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            final long height = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            final long rotation = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (width <= 0 || height <= 0 || width > Integer.MAX_VALUE || height > Integer.MAX_VALUE)
            {
                return null;
            }
            // A header without a rotation (-1 here) has none.
            final boolean turned = rotation > 0 && (rotation % 180) != 0;
            return turned ? new int[]{(int) height, (int) width} : new int[]{(int) width, (int) height};
        }
        catch (Exception e)
        {
            Log.i(TAG, "uprightSize:EE:" + e.getMessage());
            return null;
        }
        finally
        {
            if (retriever != null)
            {
                try
                {
                    retriever.release();
                }
                catch (Exception ignored)
                {
                }
            }
            if (source != null)
            {
                try
                {
                    source.close();
                }
                catch (IOException ignored)
                {
                }
            }
        }
    }

    private static long number(@Nullable String text)
    {
        try
        {
            return (text == null) ? -1 : Long.parseLong(text.trim());
        }
        catch (NumberFormatException e)
        {
            return -1;
        }
    }
}
