package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.util.Size;
import android.webkit.MimeTypeMap;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * KHANDAQ (MED-25, docs/MEDIA-METADATA.md): a photo or a video sent as media leaves without its place, its device and
 * its dates. A send is media unless the person chose a document (section 1): File in the attach menu, the forward of a
 * file. Those say so around their send ({@link #sendingAsFiles}), and their copy goes byte for byte. Every other copy
 * for sending (the gallery, the camera, an album, a crop or a drawing, a share into Khandaq, a pasted picture, a forward
 * of a photo or a video) is cleaned as the last step before it is offered ({@link #finish}, run by
 * OutgoingFilePreparation.copy on the part file of the copy), by its bytes, never its name:
 * <ul>
 * <li>a JPEG, PNG, GIF or WebP, and a HEIF or a video of kind bmff, by MediaMetadata (sections 3 and 5);</li>
 * <li>a picture whose structure cannot be walked, or one of another kind (BMP, a camera's raw file), encoded anew
 * upright from its pixels as a JPEG (a PNG with transparency), and that cleaned (sections 4 and 6);</li>
 * <li>a video of kind bmff that cannot be cleaned in place, written again by MediaExtractor and MediaMuxer with its
 * picture and its sound only, and that cleaned (section 6);</li>
 * <li>what cannot be so is not sent as media: the send says so and offers the item as a file. A video of another kind
 * (WebM, Matroska, AVI) is never media (section 6, version 2): it is offered so too.</li>
 * </ul>
 * A media item leaves named {@code photo_} or {@code video_}, 8 random hex digits and the extension of its kind (section
 * 7); a circle keeps its own name (docs/VIDEO-MESSAGES.md). A file with no picture or video in it (a document, a voice
 * note, a song) is not media, whatever way it went.
 */
final class OutgoingMedia
{
    private static final String TAG = "OutgoingMedia";
    private static final SecureRandom RANDOM = new SecureRandom();
    /** A picture encoded anew has at most this many pixels (4096 x 4096): a raw file of a camera is sampled down. */
    @VisibleForTesting
    static final long REENCODE_MAX_PIXELS = 4096L * 4096L;
    /** The JPEG quality of a picture encoded anew, as the crop of the preview writes it. */
    private static final int REENCODE_QUALITY = 90;

    /** The addresses (a uri's text or a path) the current thread's send hands on as files. */
    private static final ThreadLocal<Set<String>> AS_FILES = new ThreadLocal<>();

    private OutgoingMedia()
    {
    }

    // ---- what goes as a file ----

    /**
     * Runs {@code send} with {@code asFiles} (uris or their text) going as files, byte for byte, in the sends it makes on
     * this thread; any other photo or video it sends goes as media. Nested, the inner set adds to the outer.
     */
    static <T> T sendingAsFiles(@Nullable final Collection<?> asFiles, final Supplier<T> send)
    {
        final Set<String> before = AS_FILES.get();
        final Set<String> now = new HashSet<>();
        if (before != null)
        {
            now.addAll(before);
        }
        if (asFiles != null)
        {
            for (final Object one : asFiles)
            {
                if (one != null)
                {
                    now.add(one.toString());
                }
            }
        }
        if (now.isEmpty())
        {
            AS_FILES.remove();
        }
        else
        {
            AS_FILES.set(now);
        }
        try
        {
            return send.get();
        }
        finally
        {
            if (before == null)
            {
                AS_FILES.remove();
            }
            else
            {
                AS_FILES.set(before);
            }
        }
    }

    /** As above, for a send that returns nothing. */
    static void sendingAsFiles(@Nullable final Collection<?> asFiles, final Runnable send)
    {
        sendingAsFiles(asFiles, () -> {
            send.run();
            return null;
        });
    }

    /** What this thread hands on as files now, for a send that goes on on another thread; empty for none. */
    static Set<String> asFilesNow()
    {
        final Set<String> now = AS_FILES.get();
        return (now == null) ? Collections.<String>emptySet() : new HashSet<>(now);
    }

    /** Whether the item at {@code address} (a uri's text, or a path) goes as a file in this thread's send. */
    static boolean goesAsFile(@Nullable final String address)
    {
        final Set<String> now = AS_FILES.get();
        return (address != null) && (now != null) && now.contains(address);
    }

    // ---- the part file of a copy for sending, made media ----

    /**
     * What OutgoingFilePreparation.copy does with the whole part of a copy before it takes its place: null for a file
     * ({@code asFile}), which goes as it is. {@code address} and {@code name} are those of the source (the uri's text
     * or a folder, and the name it was picked with): they hint whether a file the cleaner does not know is a picture or
     * a video. {@code keepName}: a circle, whose name is its own.
     */
    @Nullable
    static OutgoingFilePreparation.Finish finish(@Nullable final Context context, final String address,
                                                 final String name, final boolean asFile, final boolean keepName)
    {
        if (asFile)
        {
            return null;
        }
        // KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): a video the camera recorded for a chat here is
        // fitted into the box of Camera quality first (VideoShrink); a picked one goes as it is.
        if (!keepName && VideoShrink.recordedHere(address))
        {
            final boolean fullHd = CameraQuality.fullHdAvailable(context);
            final int[] box = CameraQuality.videoBox(MainActivity.PREF__video_cam_resolution, fullHd);
            final int kbps = CameraQuality.ceilingKbps(MainActivity.PREF__video_cam_resolution, fullHd);
            return new OutgoingFilePreparation.Finish()
            {
                @Override
                public OutgoingFilePreparation.Finished apply(final File part) throws IOException
                {
                    return apply(part, null, null);
                }

                @Override
                public OutgoingFilePreparation.Finished apply(final File part,
                                                              @Nullable final OutgoingFilePreparation.Job job,
                                                              @Nullable final OutgoingFilePreparation.ProgressListener
                                                                      progress) throws IOException
                {
                    VideoShrink.fitInPlace(part, box, kbps, job, progress);
                    return prepare(part, hintOf(context, address, name), false);
                }
            };
        }
        return part -> prepare(part, hintOf(context, address, name), keepName);
    }

    /** What the source of a copy says it is, before its bytes are read: its type, else its name. */
    enum Hint
    {
        PICTURE, VIDEO, NONE
    }

    static Hint hintOf(@Nullable final Context context, @Nullable final String address, @Nullable final String name)
    {
        String mime = null;
        try
        {
            if ((context != null) && (address != null) && address.startsWith("content:"))
            {
                mime = context.getContentResolver().getType(Uri.parse(address));
            }
        }
        catch (RuntimeException e)
        {
            // A provider that says nothing: the name tells.
        }
        if ((mime == null) && (name != null))
        {
            final int dot = name.lastIndexOf('.');
            if (dot > 0)
            {
                mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                        name.substring(dot + 1).toLowerCase(Locale.ROOT));
            }
        }
        // KHANDAQ (28.12.2026, docs/LARGE-FILES.md 11.1): an SVG goes as a file, byte for byte; as a picture it was
        // encoded anew, which it is not, so refused and offered as a file.
        if (LargeFileRules.svgType(mime) || LargeFileRules.svgName(name))
        {
            return Hint.NONE;
        }
        if (mime != null)
        {
            if (mime.startsWith("image/"))
            {
                return Hint.PICTURE;
            }
            if (mime.startsWith("video/"))
            {
                return Hint.VIDEO;
            }
        }
        switch (LargeFileRules.kindBeforeBytes(name))
        {
            case PHOTO:
                return Hint.PICTURE;
            case VIDEO:
                return Hint.VIDEO;
            default:
                return Hint.NONE;
        }
    }

    /**
     * The part file made media in place (it may be written again under the same path): the cleaner by its kind, else
     * a picture encoded anew or a video written again, else refused; a file with no picture or video in it as it is.
     */
    @VisibleForTesting
    static OutgoingFilePreparation.Finished prepare(final File part, final Hint hint, final boolean keepName)
            throws IOException
    {
        final File scratch = new File(part.getParentFile(), part.getName() + ".clean");
        try
        {
            final MediaMetadata.Kind kind;
            MediaMetadata.Holds holds = null;
            try (MediaMetadata.FileSource s = new MediaMetadata.FileSource(part))
            {
                kind = MediaMetadata.kindOf(s);
                if (kind == MediaMetadata.Kind.BMFF)
                {
                    try
                    {
                        holds = MediaMetadata.holds(s);
                    }
                    catch (MediaMetadata.Unreadable e)
                    {
                        holds = null;
                    }
                }
            }
            switch (kind)
            {
                case JPEG:
                case PNG:
                case GIF:
                case WEBP:
                    return picture(part, scratch, keepName);
                case BMFF:
                    if (holds == MediaMetadata.Holds.SOUND_OR_NOTHING)
                    {
                        // A voice note, a song: no picture in it, so no media.
                        return OutgoingFilePreparation.Finished.asItIs();
                    }
                    if (holds == null)
                    {
                        // Its boxes cannot be walked: what its source says it is.
                        if (hint == Hint.PICTURE)
                        {
                            return reencoded(part, scratch, keepName);
                        }
                        if (hint == Hint.VIDEO)
                        {
                            return remuxed(part, scratch, keepName);
                        }
                        return OutgoingFilePreparation.Finished.asItIs();
                    }
                    return bmff(part, scratch, holds, keepName);
                case OTHER:
                default:
                    if (hint == Hint.PICTURE)
                    {
                        return reencoded(part, scratch, keepName);
                    }
                    if (hint == Hint.VIDEO)
                    {
                        // Section 6 (version 2): a WebM, Matroska or AVI video, as any video of this kind, is not
                        // media: no client cleans one in place or writes it again without a new library. Refused, it
                        // is offered as a file (offerAsFile), which goes byte for byte under its own name.
                        return OutgoingFilePreparation.Finished.refused();
                    }
                    return OutgoingFilePreparation.Finished.asItIs();
            }
        }
        finally
        {
            //noinspection ResultOfMethodCallIgnored
            scratch.delete();
        }
    }

    private static OutgoingFilePreparation.Finished picture(final File part, final File scratch,
                                                            final boolean keepName) throws IOException
    {
        try
        {
            final boolean changed = MediaMetadata.cleanFile(part, scratch) == MediaMetadata.Cleaned.CHANGED;
            return named(part, changed, keepName);
        }
        catch (MediaMetadata.Unreadable e)
        {
            Log.i(TAG, "picture: not walked, encoded anew");
            return reencoded(part, scratch, keepName);
        }
    }

    private static OutgoingFilePreparation.Finished bmff(final File part, final File scratch,
                                                         final MediaMetadata.Holds holds, final boolean keepName)
            throws IOException
    {
        try
        {
            final boolean changed = MediaMetadata.cleanFile(part, scratch) == MediaMetadata.Cleaned.CHANGED;
            return named(part, changed, keepName);
        }
        catch (MediaMetadata.Unreadable e)
        {
            Log.i(TAG, "bmff: not cleaned in place");
            return (holds == MediaMetadata.Holds.PICTURE) ? reencoded(part, scratch, keepName)
                                                          : remuxed(part, scratch, keepName);
        }
    }

    /** Media, cleaned, named by its bytes as it goes (section 7); a circle keeps its name. */
    private static OutgoingFilePreparation.Finished named(final File part, final boolean changed,
                                                          final boolean keepName) throws IOException
    {
        String[] name = null;
        try (MediaMetadata.FileSource s = new MediaMetadata.FileSource(part))
        {
            name = MediaMetadata.mediaName(s);
        }
        catch (MediaMetadata.Unreadable | RuntimeException e)
        {
            // Cleaned already, so walked already: not reached; the reserved name stays.
            Log.i(TAG, "named: not read");
        }
        return OutgoingFilePreparation.Finished.media(changed, (keepName || (name == null)) ? null : name[0],
                                                      (name == null) ? null : name[1]);
    }

    // ---- what cannot be cleaned (section 6) ----

    /** A picture encoded anew, upright, from its pixels: a JPEG, a PNG when it has transparency; cleaned after. */
    private static OutgoingFilePreparation.Finished reencoded(final File part, final File scratch,
                                                             final boolean keepName) throws IOException
    {
        final Bitmap bitmap;
        try
        {
            bitmap = decodeUpright(part);
        }
        catch (IOException | RuntimeException | OutOfMemoryError e)
        {
            Log.i(TAG, "reencoded: does not decode");
            return OutgoingFilePreparation.Finished.refused();
        }
        final boolean png = bitmap.hasAlpha();
        try (OutputStream out = new FileOutputStream(scratch))
        {
            if (!bitmap.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, REENCODE_QUALITY, out))
            {
                return OutgoingFilePreparation.Finished.refused();
            }
        }
        finally
        {
            bitmap.recycle();
        }
        Files.move(scratch.toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING,
                   StandardCopyOption.ATOMIC_MOVE);
        try
        {
            MediaMetadata.cleanFile(part, scratch);
        }
        catch (MediaMetadata.Unreadable e)
        {
            // What the encoder of the system wrote cannot be walked: it does not go as media.
            return OutgoingFilePreparation.Finished.refused();
        }
        return OutgoingFilePreparation.Finished.media(true, keepName ? null : "photo", png ? "png" : "jpg");
    }

    /** The picture of {@code file} upright, at most REENCODE_MAX_PIXELS; throws when it does not decode. */
    @VisibleForTesting
    static Bitmap decodeUpright(final File file) throws IOException
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            try
            {
                return decodeTargeted(file);
            }
            catch (IOException | RuntimeException e)
            {
                // A file ImageDecoder refuses may still be read by BitmapFactory, as a viewer reads it.
                Log.i(TAG, "decodeUpright: ImageDecoder refused, BitmapFactory next");
            }
        }
        return decodeSampled(file);
    }

    /** API 28 and up: ImageDecoder, which turns the picture upright by its orientation itself. */
    @androidx.annotation.RequiresApi(api = Build.VERSION_CODES.P)
    private static Bitmap decodeTargeted(final File file) throws IOException
    {
        // A picture cut short is drawn as far as it goes, as a viewer shows it.
        final Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file), (decoder, info, src) -> {
            final Size size = info.getSize();
            final int sample = sampleFor(size.getWidth(), size.getHeight());
            if (sample > 1)
            {
                decoder.setTargetSize(Math.max(1, size.getWidth() / sample),
                                      Math.max(1, size.getHeight() / sample));
            }
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setOnPartialImageListener(error -> true);
        });
        if ((bitmap == null) || (bitmap.getWidth() <= 0) || (bitmap.getHeight() <= 0))
        {
            throw new IOException("decode");
        }
        return bitmap;
    }

    /** BitmapFactory sampled down, turned upright by the orientation ExifInterface reads. */
    private static Bitmap decodeSampled(final File file) throws IOException
    {
        final BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), bounds);
        if ((bounds.outWidth <= 0) || (bounds.outHeight <= 0))
        {
            throw new IOException("decode");
        }
        final BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleFor(bounds.outWidth, bounds.outHeight);
        final Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
        if ((decoded == null) || (decoded.getWidth() <= 0) || (decoded.getHeight() <= 0))
        {
            throw new IOException("decode");
        }
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try
        {
            orientation = new ExifInterface(file.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION,
                                                                             ExifInterface.ORIENTATION_NORMAL);
        }
        catch (IOException | RuntimeException e)
        {
            // No orientation to read: the picture stands as it is stored.
        }
        if ((orientation <= ExifInterface.ORIENTATION_NORMAL) || (orientation > ExifInterface.ORIENTATION_ROTATE_270))
        {
            return decoded;
        }
        final int[] upright = KqPhoto.orientedSize(decoded.getWidth(), decoded.getHeight(), orientation);
        final Bitmap out = Bitmap.createBitmap(upright[0], upright[1], Bitmap.Config.ARGB_8888);
        final Matrix turn = KqPhotoPictures.orientation(orientation, decoded.getWidth(), decoded.getHeight());
        new Canvas(out).drawBitmap(decoded, turn, new Paint(Paint.FILTER_BITMAP_FLAG));
        decoded.recycle();
        return out;
    }

    /** The power of two a picture of {@code width} by {@code height} is sampled down by to REENCODE_MAX_PIXELS. */
    @VisibleForTesting
    static int sampleFor(final int width, final int height)
    {
        int sample = 1;
        while (((long) width / sample) * ((long) height / sample) > REENCODE_MAX_PIXELS)
        {
            sample *= 2;
        }
        return sample;
    }

    /**
     * A video written again by the system's muxer with its picture and its sound only, then cleaned; refused when the
     * system cannot (a codec MP4 does not take, a file the extractor does not read).
     */
    private static OutgoingFilePreparation.Finished remuxed(final File part, final File scratch,
                                                           final boolean keepName) throws IOException
    {
        if (!remux(part, scratch))
        {
            //noinspection ResultOfMethodCallIgnored
            scratch.delete();
            return OutgoingFilePreparation.Finished.refused();
        }
        Files.move(scratch.toPath(), part.toPath(), StandardCopyOption.REPLACE_EXISTING,
                   StandardCopyOption.ATOMIC_MOVE);
        try
        {
            MediaMetadata.cleanFile(part, scratch);
        }
        catch (MediaMetadata.Unreadable e)
        {
            return OutgoingFilePreparation.Finished.refused();
        }
        return OutgoingFilePreparation.Finished.media(true, keepName ? null : "video", "mp4");
    }

    private static boolean remux(final File in, final File out)
    {
        final MediaExtractor extractor = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;
        try
        {
            extractor.setDataSource(in.getPath());
            muxer = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            final int count = extractor.getTrackCount();
            final int[] map = new int[count];
            int biggest = 1024 * 1024;
            int rotation = 0;
            boolean any = false;
            for (int k = 0; k < count; k++)
            {
                final MediaFormat format = extractor.getTrackFormat(k);
                final String mime = format.getString(MediaFormat.KEY_MIME);
                map[k] = -1;
                if ((mime == null) || !(mime.startsWith("video/") || mime.startsWith("audio/")))
                {
                    continue;
                }
                if (mime.startsWith("video/") && format.containsKey(MediaFormat.KEY_ROTATION))
                {
                    rotation = format.getInteger(MediaFormat.KEY_ROTATION);
                }
                if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
                {
                    biggest = Math.max(biggest, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE));
                }
                extractor.selectTrack(k);
                map[k] = muxer.addTrack(format);
                any = true;
            }
            if (!any)
            {
                return false;
            }
            // The turn of the video stays, in the matrix of its track (section 3).
            muxer.setOrientationHint(rotation);
            muxer.start();
            started = true;
            ByteBuffer buffer = ByteBuffer.allocate(biggest);
            final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true)
            {
                final int track = extractor.getSampleTrackIndex();
                if (track < 0)
                {
                    break;
                }
                // getSampleSize is API 28; below it a sample past the buffer makes readSampleData throw: refused.
                final long size = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) ? extractor.getSampleSize() : -1L;
                if (size > buffer.capacity())
                {
                    if (size > 64L * 1024L * 1024L)
                    {
                        return false;
                    }
                    buffer = ByteBuffer.allocate((int) size);
                }
                buffer.clear();
                final int read = extractor.readSampleData(buffer, 0);
                if (read < 0)
                {
                    break;
                }
                if (map[track] >= 0)
                {
                    final int flags = extractor.getSampleFlags();
                    info.set(0, read, extractor.getSampleTime(),
                             ((flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0) ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                    muxer.writeSampleData(map[track], buffer, info);
                }
                extractor.advance();
            }
            return true;
        }
        catch (IOException | RuntimeException e)
        {
            Log.i(TAG, "remux: failed");
            return false;
        }
        finally
        {
            extractor.release();
            if (muxer != null)
            {
                try
                {
                    if (started)
                    {
                        muxer.stop();
                    }
                }
                catch (RuntimeException e)
                {
                    Log.i(TAG, "remux: stop failed");
                }
                try
                {
                    muxer.release();
                }
                catch (RuntimeException e)
                {
                    Log.i(TAG, "remux: release failed");
                }
            }
        }
    }

    // ---- names (section 7) ----

    /** A media item's name: {@code stem} ("photo" or "video"), "_", 8 random lower-case hex digits, its extension. */
    static String mediaName(final String stem, final String extension)
    {
        final byte[] random = new byte[4];
        RANDOM.nextBytes(random);
        final StringBuilder out = new StringBuilder(stem).append('_');
        for (final byte b : random)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return out.append('.').append(extension).toString();
    }

    /** Whether {@code name} has the form of a media item's name (section 7). */
    static boolean isMediaName(@Nullable final String name)
    {
        return (name != null) && name.matches("(photo|video)_[0-9a-f]{8}\\.[a-z0-9]{1,8}");
    }

    // ---- what cannot go as media: offered as a file ----

    /**
     * A media item that could not be prepared (section 6): its row is gone; the person is told under the field, and
     * when its conversation is on screen asked whether it goes as a file (AirFileSendQuestion, its Send sends it byte for
     * byte). {@code address}: the uri's text of the item. Main thread.
     */
    static void offerAsFile(final Context app, @Nullable final String address, @Nullable final String friendPubkey,
                            @Nullable final String groupId)
    {
        AirComposerNotice.say(app.getString(R.string.air_file_prepare_failed), true);
        if ((address == null) || !(address.startsWith("content:") || address.startsWith("file:")))
        {
            return;
        }
        final Uri uri = Uri.parse(address);
        final Set<String> one = Collections.singleton(address);
        try
        {
            if (groupId != null)
            {
                final GroupMessageListActivity group = MainActivity.group_message_list_activity;
                if ((group == null) || group.isFinishing() || !groupId.equalsIgnoreCase(group.get_current_group_id()))
                {
                    return;
                }
                final android.content.Intent data = new android.content.Intent();
                data.setData(uri);
                AirFileSendQuestion.ask(group, uri, groupId, () -> sendingAsFiles(one, () -> {
                    GroupMessageListActivity.add_attachment_ngc(group, data, data, groupId, true);
                    KhandaqSounds.messageSent();
                }));
                return;
            }
            final MessageListActivity chat = MainActivity.message_list_activity;
            if ((chat == null) || chat.isFinishing() || (friendPubkey == null)
                || !friendPubkey.equalsIgnoreCase(chat.get_friend_pubkey()))
            {
                return;
            }
            final android.content.Intent data = new android.content.Intent();
            data.setData(uri);
            AirFileSendQuestion.ask(chat, uri, () -> sendingAsFiles(one, () -> {
                MessageListActivity.add_attachment(chat, data, data, -1, true);
                KhandaqSounds.messageSent();
            }));
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "offerAsFile: not asked");
        }
    }
}
