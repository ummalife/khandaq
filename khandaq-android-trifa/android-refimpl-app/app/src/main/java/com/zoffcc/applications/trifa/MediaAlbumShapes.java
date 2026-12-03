package com.zoffcc.applications.trifa;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (task 14, part 2, DESIGN-media-albums.md 4.3): the shapes of the pictures of the cells of albums, by the path
 * of their files: the size of a photo after its EXIF turn, the size a video plays at after its rotation, read from the
 * file and not from the smaller picture a cell loads of it, so that every client lands on the same q.
 * Nothing is stored: after a restart the same files give the same shapes.
 */
final class MediaAlbumShapes
{
    private static final String TAG = "trifa.MediaAlbumShapes";

    /** The shapes found, q by path; a path whose file gives none is not kept, and is read again next time. */
    private static final LruCache<String, Integer> SHAPES = new LruCache<>(1024);
    /** The photos being read now: one read per path. */
    private static final Set<String> READING = Collections.synchronizedSet(new HashSet<>());
    private static final ExecutorService READER = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "album-shapes");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Told the shape found for a path, on the main thread. */
    interface Found
    {
        void onShape(int q);
    }

    private MediaAlbumShapes()
    {
    }

    /** The shape of the picture of the file at {@code path} when it was found already; 0 when not. */
    static int known(@Nullable final String path)
    {
        if (path == null)
        {
            return 0;
        }
        final Integer q = SHAPES.get(path);
        return (q == null) ? 0 : q;
    }

    /**
     * Reads the shape of the photo at {@code path} off the main thread and tells it to {@code found}; nothing when the
     * file gives none. One read at a time per path: a cell bound again while it reads waits for the next bind.
     */
    static void findPhoto(final Context context, @Nullable final String path, final Found found)
    {
        if ((path == null) || path.isEmpty() || !READING.add(path))
        {
            return;
        }
        final Context app = context.getApplicationContext();
        READER.execute(() -> {
            try
            {
                final int[] size = AirFileEntry.uprightSize(app, path);
                final int q = (size == null) ? 0 : MediaAlbum.shapeOf(size[0], size[1]);
                if (q > 0)
                {
                    SHAPES.put(path, q);
                    MAIN.post(() -> found.onShape(q));
                }
            }
            catch (Exception | OutOfMemoryError e)
            {
                Log.i(TAG, "findPhoto:EE:" + e.getMessage());
            }
            finally
            {
                // Last: once a path is not being read, what its read found is kept and told.
                READING.remove(path);
            }
        });
    }

    /** Whether the photo at {@code path} is being read now. */
    @VisibleForTesting
    static boolean reading(final String path)
    {
        return READING.contains(path);
    }

    /**
     * Keeps the shape of the video at {@code localPath}, a file this app reads, under {@code path}, the one its cell
     * knows it by. Called on the thread that reads its first picture (ChatMediaHelper.bindVideoPreview), which tells
     * the cell afterwards; the rotation of the video's header turns its size upright.
     */
    static void keepVideo(@Nullable final String path, @Nullable final String localPath)
    {
        if ((path == null) || (localPath == null))
        {
            return;
        }
        MediaMetadataRetriever retriever = null;
        try
        {
            retriever = new MediaMetadataRetriever();
            retriever.setDataSource(localPath);
            keepVideoFrom(path, retriever);
        }
        catch (Exception e)
        {
            Log.i(TAG, "keepVideo:EE:" + e.getMessage());
        }
        finally
        {
            try
            {
                if (retriever != null)
                {
                    retriever.release();
                }
            }
            catch (Exception ignored)
            {
            }
        }
    }

    /**
     * KHANDAQ (task 18, X1c): as above, from a retriever already open on the video (VideoPreview), which reads its
     * picture and length from the same one.
     */
    static void keepVideoFrom(@Nullable final String path, final MediaMetadataRetriever retriever)
    {
        if (path == null)
        {
            return;
        }
        final int width = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
        final int height = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
        final int rotation = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
        final boolean turned = (rotation % 180) != 0;
        final int q = turned ? MediaAlbum.shapeOf(height, width) : MediaAlbum.shapeOf(width, height);
        if (q > 0)
        {
            SHAPES.put(path, q);
        }
    }

    private static int number(@Nullable final String text)
    {
        try
        {
            return (text == null) ? 0 : Integer.parseInt(text.trim());
        }
        catch (NumberFormatException e)
        {
            return 0;
        }
    }
}
