package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.LongConsumer;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (MED-29, 27.12.2026, docs/PARITY.md; inbox #176): a file whose name gives no type
 * ("Photo_20261204_101112", "photo.kqx") is drawn by its first bytes once it is all here, as iOS draws it
 * (ChatPrivateController.inlineMediaSize, its gallery ChatGalleryReading.isMadeUpType). A JPEG, a PNG, a GIF or a
 * WebP, and a HEIF or an AVIF where this phone draws one (LargeFileRules.decodesHeif, decodesAvif), is a photo in
 * its log, in Photos and videos, in its viewer, for Save to phone and since 28.12.2026 for Copy Photo
 * (AirPhotoCopy); Save puts it into the gallery with the extension of its bytes (savedAs). Any other bytes keep it a
 * file, a video's too, as on iOS. A name of a type keeps its type (report.pdf of a JPEG's bytes stays a file), and
 * the words that name a file (its label, a quote, a forward, the chat list, a notification) and a caption's place
 * under it go by its name. Before its bytes it is a file, by its name (docs/LARGE-FILES.md section 11.1).
 * <p>
 * The main thread never reads such a file: the first time a row needs its kind, its head is read on
 * FileRowFacts.READER, kept in memory by the file's path and size, and the row is drawn again whole; until then it
 * is drawn as a file. Off the main thread (the gallery's read) it is read there and then. Nothing of it is stored.
 */
final class PictureHead
{
    /** The type of a name that gives none (HelperFiletransfer.guess_mime_type_from_filename). */
    static final String NO_TYPE = "application/octet-stream";
    /** The bytes read of a file: its signature, or an ftyp box with its brands. */
    static final int HEAD_BYTES = 64;
    /** Beyond this many files kept, the kinds start again, as FileRowFacts keeps its facts. */
    private static final int KEPT_AT_MOST = 2000;
    /** Kept for a file whose head was read and holds no picture. */
    private static final String NONE = "";

    /** The type read of each file by its key (keyOf): a picture's, or NONE. */
    private static final ConcurrentHashMap<String, String> KEPT = new ConcurrentHashMap<>();
    /** The files whose head is asked from the main thread and not read yet. */
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();

    /** Reads the first bytes of a file where it lies; package-private so tests count the reads and their thread. */
    interface Reader
    {
        byte[] head(@Nullable Context context, String path, boolean storageFramework) throws IOException;
    }

    static volatile Reader reader = PictureHead::readHead;
    /** Draws the row of a person's file again whole, on the main thread (FileRowFacts.redrawWhole). */
    static volatile LongConsumer redrawDirect = id -> FileRowFacts.redrawWhole.accept(id);
    /** Draws the row of a group's file again whole, by its group and its file's id (HelperGroup). */
    static volatile BiConsumer<String, String> redrawGroup = HelperGroup::refresh_group_file_row;

    /** How a picture known by its bytes goes into the gallery: its name and its type. */
    static final class Saved
    {
        final String name;
        final String type;

        Saved(final String name, final String type)
        {
            this.name = name;
            this.type = type;
        }
    }

    /** Where the bytes of a file are, told on the thread that reads them; null while not all of them are there. */
    private interface Where
    {
        @Nullable
        String path();
    }

    private PictureHead()
    {
    }

    // ---- the rule ----

    /**
     * The type of a picture by the first bytes of its file, never by its name: image/jpeg, image/png, image/gif,
     * image/webp, and image/heic or image/avif where this phone draws one; null for any other bytes, a video's too.
     */
    @Nullable
    static String typeOf(@Nullable final byte[] head)
    {
        if (head == null)
        {
            return null;
        }
        switch (MediaMetadata.kindOf(head))
        {
            case JPEG:
                return "image/jpeg";
            case PNG:
                return "image/png";
            case GIF:
                return "image/gif";
            case WEBP:
                return "image/webp";
            case BMFF:
                return stillOf(head);
            default:
                return null;
        }
    }

    /**
     * A still picture of the ISO base media format by the brands of its first box (ftyp): an AVIF (avif, or the
     * general mif1 or miaf with avif among its compatible brands) or a HEIF (heic, heix, mif1, miaf), each where
     * this phone draws one; null for a video (isom, mp42, qt, 3gp...) and for a sequence of pictures (avis, msf1,
     * hevc), of which it is not known whether a phone draws more than a box that stays empty (section 11.1).
     */
    @Nullable
    private static String stillOf(final byte[] head)
    {
        if ((head.length < 12) || !"ftyp".equals(brandAt(head, 4)))
        {
            return null;
        }
        final String major = brandAt(head, 8);
        final boolean general = "mif1".equals(major) || "miaf".equals(major);
        boolean avif = "avif".equals(major);
        // The compatible brands follow its minor version, up to the end of the box or of the bytes read.
        final long size = ((head[0] & 0xFFL) << 24) | ((head[1] & 0xFFL) << 16) | ((head[2] & 0xFFL) << 8)
                          | (head[3] & 0xFFL);
        final int end = (int) Math.min(head.length, size);
        for (int at = 16; general && !avif && (at + 4 <= end); at += 4)
        {
            avif = "avif".equals(brandAt(head, at));
        }
        if (avif)
        {
            return LargeFileRules.decodesAvif() ? "image/avif" : null;
        }
        if (general || "heic".equals(major) || "heix".equals(major))
        {
            return LargeFileRules.decodesHeif() ? "image/heic" : null;
        }
        return null;
    }

    private static String brandAt(final byte[] head, final int at)
    {
        return new String(head, at, 4, StandardCharsets.ISO_8859_1);
    }

    /** The extension of a picture's type as typeOf gives it ("jpg" for image/jpeg); null for any other. */
    @Nullable
    static String extensionOf(@Nullable final String type)
    {
        if (type == null)
        {
            return null;
        }
        switch (type)
        {
            case "image/jpeg":
                return "jpg";
            case "image/png":
                return "png";
            case "image/gif":
                return "gif";
            case "image/webp":
                return "webp";
            case "image/heic":
                return "heic";
            case "image/avif":
                return "avif";
            default:
                return null;
        }
    }

    /**
     * The first bytes of {@code in}, which supports mark, and {@code in} back at the byte it was at: what is copied
     * after them still starts there (HelperGeneric.export_stream_to_public_storage).
     */
    static byte[] head(final InputStream in) throws IOException
    {
        if (!in.markSupported())
        {
            throw new IllegalArgumentException("a head is read only of a stream that can go back");
        }
        in.mark(HEAD_BYTES);
        try
        {
            return firstBytes(in);
        }
        finally
        {
            in.reset();
        }
    }

    /**
     * How Save puts a file whose name gives no type into the gallery: a picture by {@code head} keeps its name with
     * the extension of its bytes ("photo.kqx" as "photo.kqx.jpg", "Photo_20261204_101112" as
     * "Photo_20261204_101112.jpg") and takes their type, on every version of Android alike (from Android 10 the
     * gallery would add the extension of the type itself); null for any other bytes, which go as a file goes.
     */
    @Nullable
    static Saved savedAs(final String name, @Nullable final byte[] head)
    {
        final String type = typeOf(head);
        return (type == null) ? null : new Saved(name + "." + extensionOf(type), type);
    }

    // ---- the rows ----

    /**
     * The type the row of a person's file is drawn by: the type of its name (guess_message_file_mime_type); for a
     * file all here whose name gives none, the picture its first bytes say once they are read, else still none. On
     * the main thread they are asked (FileRowFacts.READER) and the row drawn again once they say a picture.
     */
    static String drawnType(final Context context, final Message m)
    {
        final String byName = HelperFiletransfer.guess_message_file_mime_type(context, m);
        if (!NO_TYPE.equals(byName) || (m.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
            || TextUtils.isEmpty(m.filename_fullpath))
        {
            return byName;
        }
        final boolean ours = (m.direction == 1);
        // Ours once its copy for sending is made (OutgoingFilePreparation), theirs once whole, as its entry says.
        final boolean whole = ours ? ((OutgoingFilePreparation.ACTIVE.get(m.id) == null) && !m.ft_outgoing_preparing)
                                   : FileRowFacts.complete(m);
        if (!whole)
        {
            return byName;
        }
        final String path = m.filename_fullpath;
        final long id = m.id;
        // Its size as its row keeps it: the size its sender offered ("N bytes"); ours keep none.
        final String byHead = pictureOf(context, keyOf(path, ours ? 0L : CircleRows.offeredSize(m.text)),
                                        m.storage_frame_work, () -> path, () -> redrawDirect.accept(id));
        return (byHead != null) ? byHead : byName;
    }

    /**
     * The type the row of a group's file is drawn by, as {@link #drawnType(Context, Message)}: whether all of it is
     * here is read with its head (HelperFiletransfer.isGroupMessageMediaReady), never while it comes or its copy for
     * sending is made.
     */
    static String drawnType(final Context context, final GroupMessage g)
    {
        final String byName = HelperFiletransfer.guess_group_message_file_mime_type(context, g);
        if ((g == null) || !NO_TYPE.equals(byName) || (g.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
            || HelperFiletransfer.isGroupVoiceMessage(g))
        {
            return byName;
        }
        final String path = !TextUtils.isEmpty(g.filename_fullpath) ? g.filename_fullpath
                            : (TextUtils.isEmpty(g.file_name) ? null : g.path_name + g.file_name);
        final boolean ours = (g.direction == 1);
        if ((path == null) || (ours ? GroupOutgoingCopy.ACTIVE.isRunning(g.id) : comes(g)))
        {
            return byName;
        }
        final GroupMessage copy = copyOf(g);
        final String byHead = pictureOf(context, keyOf(path, g.filesize), g.storage_frame_work,
                                        () -> HelperFiletransfer.isGroupMessageMediaReady(copy, null)
                                              ? HelperFiletransfer.resolveGroupMessageMediaPath(copy) : null,
                                        () -> redrawGroup.accept(copy.group_identifier, copy.msg_id_hash));
        return (byHead != null) ? byHead : byName;
    }

    /** Whether the row of a group's file is a picture: isGroupImageMessage, with drawnType for its name's type. */
    static boolean isGroupPicture(final Context context, final GroupMessage g)
    {
        if ((g == null) || HelperFiletransfer.isGroupVideoMessage(context, g)
            || HelperFiletransfer.isGroupAudioMessage(context, g))
        {
            return false;
        }
        final String type = drawnType(context, g);
        return (type != null) && type.startsWith("image/");
    }

    /** Forgets every kind read; for tests. */
    static void forget()
    {
        KEPT.clear();
        ASKED.clear();
    }

    /** A member's file whose bytes come now (HelperGroup, in memory): its head is read once they all came. */
    private static boolean comes(final GroupMessage g)
    {
        final int percent = HelperGroup.ngc_file_transfer_progress_percent(g.group_identifier, g.msg_id_hash);
        return (percent >= 0) && (percent < 100);
    }

    private static String keyOf(final String path, final long size)
    {
        return path + '\n' + size;
    }

    /**
     * The picture the file of {@code key} holds: kept; else on the main thread asked, null meanwhile; else read now.
     */
    @Nullable
    private static String pictureOf(final Context context, final String key, final boolean storageFramework,
                                    final Where where, final Runnable redraw)
    {
        final String kept = KEPT.get(key);
        if (kept != null)
        {
            return kept.isEmpty() ? null : kept;
        }
        final Context app = (context == null) ? null : context.getApplicationContext();
        if (Looper.myLooper() != Looper.getMainLooper())
        {
            return read(app, key, storageFramework, where, redraw);
        }
        if (ASKED.add(key))
        {
            try
            {
                FileRowFacts.READER.execute(() -> {
                    try
                    {
                        read(app, key, storageFramework, where, redraw);
                    }
                    finally
                    {
                        ASKED.remove(key);
                    }
                });
            }
            catch (Throwable rejected)
            {
                ASKED.remove(key);
            }
        }
        return null;
    }

    /**
     * Reads the head of the file of {@code key} and keeps what it holds; a picture found draws its row again. A file
     * not all there, or one that could not be read, keeps nothing: it is asked again by the next row that draws it.
     */
    @WorkerThread
    @Nullable
    private static String read(@Nullable final Context context, final String key, final boolean storageFramework,
                               final Where where, final Runnable redraw)
    {
        final String kept = KEPT.get(key);
        if (kept != null)
        {
            return kept.isEmpty() ? null : kept;
        }
        final String type;
        try
        {
            final String path = where.path();
            if (TextUtils.isEmpty(path))
            {
                return null;
            }
            type = typeOf(reader.head(context, path, storageFramework));
        }
        catch (Throwable unread)
        {
            // A file gone, a store that is busy or not there (a JVM test has no native part of iocipher).
            return null;
        }
        if (KEPT.size() > KEPT_AT_MOST)
        {
            KEPT.clear();
        }
        KEPT.put(key, (type == null) ? NONE : type);
        if (type != null)
        {
            try
            {
                new Handler(Looper.getMainLooper()).post(() -> {
                    try
                    {
                        redraw.run();
                    }
                    catch (RuntimeException notDrawn)
                    {
                        // a list busy with its layout: the row takes the picture at its next bind
                    }
                });
            }
            catch (Throwable ignored)
            {
                // with no main looper nothing draws
            }
        }
        return type;
    }

    /** The first bytes of the file at {@code path}, read as a file of ours or theirs is (OwnFileExport.open). */
    private static byte[] readHead(@Nullable final Context context, final String path,
                                   final boolean storageFramework)
            throws IOException
    {
        try (InputStream in = OwnFileExport.open(context, path, storageFramework))
        {
            return firstBytes(in);
        }
    }

    private static byte[] firstBytes(final InputStream in) throws IOException
    {
        final byte[] head = new byte[HEAD_BYTES];
        int got = 0;
        while (got < head.length)
        {
            final int read = in.read(head, got, head.length - got);
            if (read < 0)
            {
                break;
            }
            got += read;
        }
        return Arrays.copyOf(head, got);
    }

    /** The fields of {@code g} the read needs, apart from {@code g}, which the rows share with the main thread. */
    private static GroupMessage copyOf(final GroupMessage g)
    {
        final GroupMessage c = new GroupMessage();
        c.id = g.id;
        c.direction = g.direction;
        c.group_identifier = g.group_identifier;
        c.msg_id_hash = g.msg_id_hash;
        c.TRIFA_MESSAGE_TYPE = g.TRIFA_MESSAGE_TYPE;
        c.filename_fullpath = g.filename_fullpath;
        c.path_name = g.path_name;
        c.file_name = g.file_name;
        c.filesize = g.filesize;
        c.storage_frame_work = g.storage_frame_work;
        return c;
    }
}
