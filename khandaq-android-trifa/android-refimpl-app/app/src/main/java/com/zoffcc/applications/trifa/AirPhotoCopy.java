package com.zoffcc.applications.trifa;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import androidx.core.content.FileProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * KHANDAQ (MSG-06, 10.12.2026): Copy Photo of the menu of a message, iOS's rule (ChatMessageMenu.swift,
 * ChatMessageCopy): a photo without words whose bytes are here is copied as the photo itself; a photo with a caption
 * copies its words, an album its caption and never one of its photos. The desktop copies the picture too
 * (GenericChatForm::copyEntryPhoto).
 * <p>
 * Android's clipboard holds a content URI, not the bytes, and the photo may be in the encrypted store, which no other
 * app reads. So a plain copy is made off the main thread under tmpdir/clipboard, handed over by the app's FileProvider
 * (stdfilepaths.xml, "tmpdir"), and put on the clipboard with the photo's type, as Share hands a file over
 * (ChatFileShare). One copy at a time: the next Copy Photo takes the last one away, and tmpdir is emptied when the
 * app next starts (HelperGeneric.cleanup_temp_dirs), after which the photo of the clipboard no longer pastes. The copy
 * is named "photo" with its extension: iOS and the desktop put only the picture on the clipboard, without its name.
 */
final class AirPhotoCopy
{
    private static final String TAG = "trifa.AirPhotoCopy";
    /** The folder under tmpdir that holds the one copy the clipboard points at. */
    static final String CLIPBOARD_DIR = "clipboard";
    /** The name of the copy, before its extension. */
    static final String NAME = "photo";
    private static final Pattern EXTENSION = Pattern.compile("[A-Za-z0-9]{1,8}");
    /** One copy is written at a time, and its clip goes to the main thread before the next one starts. */
    private static final Object WRITING = new Object();
    private static final AtomicLong SEQUENCE = new AtomicLong();

    /** Where the bytes of a photo are, as its viewer reads them, and its type. */
    static final class Source
    {
        final String path;
        final boolean storageFramework;
        final String mimeType;

        Source(final String path, final boolean storageFramework, final String mimeType)
        {
            this.path = path;
            this.storageFramework = storageFramework;
            this.mimeType = mimeType;
        }
    }

    private AirPhotoCopy()
    {
    }

    /** A picture's type: what iOS takes as an image (kUTTypeImage) and the desktop reads as a QImage. */
    static boolean isPhoto(@Nullable final String mimeType)
    {
        return (mimeType != null) && mimeType.toLowerCase(Locale.ROOT).startsWith("image/");
    }

    /**
     * The photo {@code m} of a chat with a person stands for, where its viewer reads it: a file of theirs exported
     * before from its copy there, else the path its message keeps. Null when it is no picture or its bytes are not
     * here (one of ours still being prepared, one of theirs still coming, a file gone).
     */
    @Nullable
    static Source of(final Context context, final Message m)
    {
        final String mimeType = HelperFiletransfer.guess_message_file_mime_type(context, m);
        if (!isPhoto(mimeType) || !MediaAlbumUi.Cell.hereDirect(m))
        {
            return null;
        }
        final String exportPath = (m.direction == 1) ? null : HelperFiletransfer.check_if_incoming_file_was_exported(m);
        if (!HelperFiletransfer.isMediaFileReadyToView(m.filename_fullpath, m.storage_frame_work, exportPath))
        {
            return null;
        }
        return (exportPath != null) ? new Source(exportPath, false, mimeType)
                                    : new Source(m.filename_fullpath, m.storage_frame_work, mimeType);
    }

    /** The photo {@code g} of a group stands for, as {@link #of(Context, Message)}. */
    @Nullable
    static Source of(final Context context, final GroupMessage g)
    {
        if (!HelperFiletransfer.isGroupImageMessage(context, g) || !MediaAlbumUi.Cell.hereGroup(g))
        {
            return null;
        }
        final String path = HelperFiletransfer.resolveGroupMessageMediaPath(g);
        if (TextUtils.isEmpty(path))
        {
            return null;
        }
        return new Source(path, g.storage_frame_work, HelperFiletransfer.guess_group_message_file_mime_type(context, g));
    }

    /**
     * Copy Photo: the photo of {@code source} onto the clipboard, read and copied off the main thread; a toast says it
     * was copied, as Copy Text's does, or that the file could not be read.
     */
    static void copy(final Context context, final Source source)
    {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            synchronized (WRITING)
            {
                ClipData clip = null;
                try
                {
                    final File copy = write(app, source, new File(MainActivity.SD_CARD_TMP_DIR, CLIPBOARD_DIR));
                    clip = clipOf(FileProvider.getUriForFile(app, KhandaqProviders.STD_FILE_PROVIDER, copy),
                                  source.mimeType);
                }
                catch (Exception | OutOfMemoryError e)
                {
                    // No path in the log: it names the file.
                    Log.i(TAG, "copy:EE:" + e.getClass().getSimpleName());
                }
                final ClipData made = clip;
                main.post(() -> put(app, made));
            }
        }, "khandaq-photo-copy").start();
    }

    /** On the main thread: {@code clip} onto the clipboard and its toast, or the toast of a file that was not read. */
    static void put(final Context context, @Nullable final ClipData clip)
    {
        final ClipboardManager clipboard = (MainActivity.clipboard != null)
                                           ? MainActivity.clipboard
                                           : (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if ((clip == null) || (clipboard == null))
        {
            Toast.makeText(context, R.string.chat_opening_file_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        try
        {
            clipboard.setPrimaryClip(clip);
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "put:EE:" + e.getClass().getSimpleName());
            Toast.makeText(context, R.string.chat_opening_file_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(context, R.string.text_copied_to_clipboard, Toast.LENGTH_SHORT).show();
    }

    /** The clip of the copy at {@code uri}: one item, of the photo's type, so an app that takes pictures pastes it. */
    static ClipData clipOf(final Uri uri, final String mimeType)
    {
        final String type = isPhoto(mimeType) ? mimeType : "image/*";
        return new ClipData(new ClipDescription("", new String[]{type}), new ClipData.Item(uri));
    }

    /**
     * The plain copy of the photo of {@code source}, in a new folder of {@code dir}, whose older copies go first: a
     * clip replaced points nowhere any more. Worker thread.
     *
     * @throws IOException when the photo is not there or could not be written; nothing of it is left then
     */
    @WorkerThread
    static File write(final Context context, final Source source, final File dir) throws IOException
    {
        emptyFolder(dir);
        final File folder = new File(dir, System.currentTimeMillis() + "-" + SEQUENCE.incrementAndGet());
        if (!folder.isDirectory() && !folder.mkdirs())
        {
            throw new IOException("clipboard dir not made");
        }
        final File copy = new File(folder, nameOf(source));
        try (InputStream in = OwnFileExport.open(context, source.path, source.storageFramework))
        {
            Files.copy(in, copy.toPath());
        }
        catch (IOException | RuntimeException e)
        {
            emptyFolder(dir);
            throw e;
        }
        return copy;
    }

    /** "photo" with the extension of the file's own name, else of its type; without one when neither has it. */
    static String nameOf(final Source source)
    {
        final String own = OwnFileExport.nameOf(source.path);
        final int dot = own.lastIndexOf('.');
        String extension = (dot > 0) ? own.substring(dot + 1) : "";
        if (!EXTENSION.matcher(extension).matches())
        {
            final String fromType = isPhoto(source.mimeType)
                                    ? MimeTypeMap.getSingleton().getExtensionFromMimeType(source.mimeType) : null;
            extension = (fromType != null) && EXTENSION.matcher(fromType).matches() ? fromType : "";
        }
        return extension.isEmpty() ? NAME : NAME + "." + extension.toLowerCase(Locale.ROOT);
    }

    /** Everything under {@code dir}, the folder itself kept. */
    private static void emptyFolder(final File dir)
    {
        final File[] children = dir.listFiles();
        if (children == null)
        {
            return;
        }
        for (final File child : children)
        {
            remove(child);
        }
    }

    private static void remove(final File file)
    {
        final File[] children = file.isDirectory() ? file.listFiles() : null;
        if (children != null)
        {
            for (final File child : children)
            {
                remove(child);
            }
        }
        if (file.exists() && !file.delete())
        {
            Log.w(TAG, "remove:copy left");
        }
    }
}
