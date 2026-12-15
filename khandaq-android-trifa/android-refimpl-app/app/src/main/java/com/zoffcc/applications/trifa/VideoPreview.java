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
            return new VideoPreview(frameOf(retriever, side), durationMs);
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
     * nearest to 1 s, then whatever frame the extractor finds representative.
     */
    static Bitmap frameOf(MediaMetadataRetriever retriever, int side)
    {
        Bitmap frame = frameAt(retriever, 0, side);
        if (frame == null)
        {
            frame = frameAt(retriever, 1_000_000L, side);
        }
        if (frame == null)
        {
            frame = frameAt(retriever, -1, side);
        }
        return frame;
    }

    private static Bitmap frameAt(MediaMetadataRetriever retriever, long timeUs, int side)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1)
        {
            // Scaled by the decoder: the frame at the video's own size never exists.
            return retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side);
        }
        return scaledDown(retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC), side);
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
