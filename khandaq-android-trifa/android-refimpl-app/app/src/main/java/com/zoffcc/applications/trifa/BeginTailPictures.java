package com.zoffcc.applications.trifa;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import static com.zoffcc.applications.trifa.HelperFiletransfer.isIocipherVirtualPath;

/**
 * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the pictures of the tail of a BEGIN on this device: the
 * poster made from a picture of ours, the tail of a photo or a video of ours read from its file (a plain file or one of
 * the encrypted store), and a poster of theirs decoded for drawing once BeginTail.posterDrawn let it through.
 */
final class BeginTailPictures
{
    private static final String TAG = "trifa.BeginTailPictures";
    /** The qualities a poster is tried at, best first. */
    private static final int[] QUALITIES = {80, 70, 60, 50, 40, 30};
    /** The blur of a poster: the Gaussian of a wallpaper photo at its most (blur 24, 2.4 % of its longer side). */
    private static final double BLUR_OF_SIDE = 0.024;

    private BeginTailPictures()
    {
    }

    /**
     * The poster of a picture: scaled to fit POSTER_MAX_SIDE, a JPEG with nothing but its pixels (KqPhoto.clean) at the
     * first quality that brings it within POSTER_MAX_BYTES; null when none does.
     */
    @Nullable
    static byte[] posterOf(@Nullable final Bitmap picture)
    {
        return posterOf(picture, BeginTail.POSTER_MAX_BYTES);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Room): as {@link #posterOf(Bitmap)}, at the first quality that
     * brings it within {@code maxBytes}, what the fields of its tail leave it; null when none does.
     */
    @Nullable
    static byte[] posterOf(@Nullable final Bitmap picture, final int maxBytes)
    {
        if (picture == null || picture.getWidth() < 1 || picture.getHeight() < 1 || maxBytes < 1)
        {
            return null;
        }
        final int longest = Math.max(picture.getWidth(), picture.getHeight());
        final int side = BeginTail.POSTER_MAX_SIDE;
        final Bitmap small = longest > side
                             ? Bitmap.createScaledBitmap(picture, Math.max(1, picture.getWidth() * side / longest),
                                                         Math.max(1, picture.getHeight() * side / longest), true)
                             : picture;
        final Bitmap opaque = KqPhotoPictures.opaque(small);
        for (final int quality : QUALITIES)
        {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!opaque.compress(Bitmap.CompressFormat.JPEG, quality, out))
            {
                return null;
            }
            try
            {
                final byte[] bytes = KqPhoto.clean(out.toByteArray());
                if (bytes.length <= Math.min(maxBytes, BeginTail.POSTER_MAX_BYTES) && BeginTail.posterDrawn(bytes))
                {
                    return bytes;
                }
            }
            catch (IOException e)
            {
                return null;
            }
        }
        return null;
    }

    /**
     * The tail of a group file of ours, from its own file: a photo decoded at POSTER_MAX_SIDE with its upright shape, a
     * video's first frame (a circle's cover, task 47), shape and length; null for a file, or one that cannot be read at
     * all. Reads the file: never on the main thread.
     */
    @Nullable
    static byte[] tailOf(@Nullable final GroupMessage g)
    {
        return tailOf(g, BeginTail.POSTER_MAX_BYTES);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Room): as {@link #tailOf(GroupMessage)}, its poster within
     * {@code posterMaxBytes} (BeginFields.posterRoom), at the first quality that brings it within, and none when no
     * quality does: the shape and the length stay.
     */
    @Nullable
    static byte[] tailOf(@Nullable final GroupMessage g, final int posterMaxBytes)
    {
        final String path = pathOf(g);
        if (path == null)
        {
            return null;
        }
        final LargeFileRules.TheirFileKind kind = LargeFileRules.kindBeforeBytes(g.file_name);
        try
        {
            if (kind == LargeFileRules.TheirFileKind.PHOTO)
            {
                return photoTail(path, posterMaxBytes);
            }
            if (kind == LargeFileRules.TheirFileKind.VIDEO)
            {
                return videoTail(path, circleOf(g), posterMaxBytes);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "tailOf:EE:" + e.getClass().getSimpleName());
        }
        return null;
    }

    /** A poster of theirs for drawing, blurred; null unless posterDrawn lets it through to the decoder. */
    @Nullable
    static Bitmap blurredPoster(@Nullable final byte[] poster)
    {
        if (!BeginTail.posterDrawn(poster))
        {
            return null;
        }
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(poster, 0, poster.length, bounds);
        if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > BeginTail.POSTER_MAX_SIDE
            || bounds.outHeight > BeginTail.POSTER_MAX_SIDE)
        {
            return null;
        }
        final Bitmap decoded = BitmapFactory.decodeByteArray(poster, 0, poster.length);
        if (decoded == null)
        {
            return null;
        }
        final int width = decoded.getWidth();
        final int height = decoded.getHeight();
        final int[] pixels = new int[width * height];
        decoded.getPixels(pixels, 0, width, 0, 0, width, height);
        KqPhoto.blur(pixels, width, height, BLUR_OF_SIDE * Math.max(width, height));
        // Dimmed a fifth, so the white mark over it stands on any picture.
        for (int i = 0; i < pixels.length; i++)
        {
            final int p = pixels[i];
            pixels[i] = 0xFF000000 | ((((p >> 16) & 0xFF) * 4 / 5) << 16) | ((((p >> 8) & 0xFF) * 4 / 5) << 8)
                        | ((p & 0xFF) * 4 / 5);
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    @Nullable
    private static String pathOf(@Nullable final GroupMessage g)
    {
        if (g == null)
        {
            return null;
        }
        String path = g.filename_fullpath;
        if ((path == null || path.isEmpty()) && g.path_name != null && g.file_name != null && !g.file_name.isEmpty())
        {
            // KHANDAQ (P0, 0.2.112): only in its folder.
            path = HelperFiletransfer.stored_path_or_null(g.path_name, g.file_name, "BeginTailPictures");
        }
        return path == null || path.isEmpty() ? null : path;
    }

    private static InputStream open(final String path) throws IOException
    {
        return isIocipherVirtualPath(path)
               ? new info.guardianproject.iocipher.FileInputStream(new info.guardianproject.iocipher.File(path))
               : new FileInputStream(path);
    }

    @Nullable
    private static byte[] photoTail(@NonNull final String path, final int posterMaxBytes) throws IOException
    {
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(path))
        {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth < 1 || bounds.outHeight < 1)
        {
            return null;
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = open(path))
        {
            orientation = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                                                ExifInterface.ORIENTATION_NORMAL);
        }
        catch (IOException | RuntimeException e)
        {
            // No orientation to read: the picture stands as it is stored.
        }
        final int[] shape = KqPhoto.orientedSize(bounds.outWidth, bounds.outHeight, orientation);
        byte[] poster = null;
        try
        {
            poster = posterOf(KqPhotoPictures.decodeSampled(() -> open(path), BeginTail.POSTER_MAX_SIDE),
                              posterMaxBytes);
        }
        catch (IOException e)
        {
            // A photo that does not decode here goes without a poster.
        }
        return BeginTail.write(LargeFileRules.TheirFileKind.PHOTO, Math.min(shape[0], 0xFFFF),
                               Math.min(shape[1], 0xFFFF), 0, poster);
    }

    /**
     * KHANDAQ (task 26, docs/VIDEO-MESSAGES.md section 4): the tag of a circle of ours, whose tail says the tag's length
     * and its side as width and height (a receiver ignores a tail of a circle that says otherwise); null for any other
     * file.
     */
    @Nullable
    static VideoMessages.Tag circleOf(@Nullable final GroupMessage g)
    {
        if (g == null || !VideoMessages.isCircle(g.file_name, g.filesize, g.msg_id_hash))
        {
            return null;
        }
        return VideoMessages.readTag(g.msg_id_hash);
    }

    @Nullable
    private static byte[] videoTail(@NonNull final String path, @Nullable final VideoMessages.Tag circle,
                                    final int posterMaxBytes) throws IOException
    {
        final MediaMetadataRetriever retriever = VideoPreview.retrievers.get();
        VfsMediaDataSource source = null;
        try
        {
            if (isIocipherVirtualPath(path))
            {
                source = new VfsMediaDataSource(VideoPreview.store.open(path));
                retriever.setDataSource(source);
            }
            else
            {
                retriever.setDataSource(path);
            }
            final long lengthMs = Math.max(0L, number(retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION)));
            long durationMs = lengthMs;
            int width = (int) number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int height = (int) number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            final long rotation = number(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rotation == 90 || rotation == 270)
            {
                final int turned = width;
                width = height;
                height = turned;
            }
            if (width < 1 || height < 1 || width > 0xFFFF || height > 0xFFFF)
            {
                width = 0;
                height = 0;
            }
            if (circle != null)
            {
                width = circle.side;
                height = circle.side;
                durationMs = circle.durationMs;
            }
            // KHANDAQ (task 47, docs/VIDEO-MESSAGES.md sections 4 and 5): a circle's poster is its cover, the picture
            // it shows once it is here, taken at the file's own length as the conversation takes it; any other video's
            // is its first frame (docs/LARGE-FILES.md section 11.3).
            final byte[] poster = (circle != null)
                                  ? posterOf(VideoPreview.coverOf(retriever, BeginTail.POSTER_MAX_SIDE, lengthMs),
                                             posterMaxBytes)
                                  : posterOf(VideoPreview.frameOf(retriever, BeginTail.POSTER_MAX_SIDE),
                                             posterMaxBytes);
            return BeginTail.write(LargeFileRules.TheirFileKind.VIDEO, width, height,
                                   Math.min(durationMs, 0xFFFFFFFFL), poster);
        }
        finally
        {
            try
            {
                retriever.release();
            }
            catch (Exception ignored)
            {
            }
            if (source != null)
            {
                source.close();
            }
        }
    }

    private static long number(@Nullable final String value)
    {
        try
        {
            return value == null ? 0L : Long.parseLong(value.trim());
        }
        catch (NumberFormatException e)
        {
            return 0L;
        }
    }
}
