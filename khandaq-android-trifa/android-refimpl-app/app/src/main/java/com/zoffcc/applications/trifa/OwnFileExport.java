package com.zoffcc.applications.trifa;

import android.content.Context;
import android.net.Uri;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

/**
 * KHANDAQ (task 14, 03.12.2026, docs/PARITY.md MED-01): Save to the phone of a file of ours, as iOS and the desktop
 * save it. A file of theirs is read from the encrypted store by its row in the file table; one of ours has no such
 * row, so it is read by the full path its message keeps (filename_fullpath): a content URI when it went by the Storage
 * Access Framework, a path in the encrypted store, or a plain file, the copy made to send it. It goes into the gallery
 * the way theirs goes (HelperGeneric.export_stream_to_public_storage). Read on the thread that saves, never on the
 * main one.
 */
final class OwnFileExport
{
    /** Where the bytes of a file of ours are. */
    enum Kind
    {
        CONTENT,
        ENCRYPTED,
        PLAIN
    }

    /** The file of ours is not there any more (deleted, or its storage gone), or nothing of it was written yet. */
    static final class Missing extends IOException
    {
        Missing(final String what)
        {
            super(what);
        }
    }

    private OwnFileExport()
    {
    }

    /**
     * Where the file at {@code path} is, by the path alone, as the viewers and Share read it (ChatFileShare): null
     * for no path.
     */
    @Nullable
    static Kind kindOf(@Nullable final String path, final boolean storageFramework, final boolean encryptedStore)
    {
        if (TextUtils.isEmpty(path))
        {
            return null;
        }
        if (storageFramework || path.startsWith("content://"))
        {
            return Kind.CONTENT;
        }
        if (encryptedStore && HelperFiletransfer.isIocipherVirtualPath(path))
        {
            return Kind.ENCRYPTED;
        }
        return Kind.PLAIN;
    }

    /**
     * The file of ours at {@code path} into the gallery, named by {@code text} (its message's), else by its own name.
     * Worker thread.
     *
     * @return where it went, e.g. "Pictures/Khandaq/photo.jpg", or null when it could not be written
     * @throws Missing when the file is not there
     */
    @WorkerThread
    @Nullable
    static String export(final Context context, @Nullable final String path, final boolean storageFramework,
                         @Nullable final String text) throws IOException
    {
        if (Looper.myLooper() == Looper.getMainLooper())
        {
            throw new IllegalStateException("a file of ours is read off the main thread only");
        }
        try (InputStream in = open(context, path, storageFramework))
        {
            return HelperGeneric.export_stream_to_public_storage(context, in, nameOf(path), text);
        }
    }

    /** The bytes of the file of ours at {@code path}. Worker thread. */
    @WorkerThread
    static InputStream open(final Context context, @Nullable final String path, final boolean storageFramework)
            throws IOException
    {
        final Kind kind = kindOf(path, storageFramework, MainActivity.VFS_ENCRYPT);
        if (kind == null)
        {
            throw new Missing("no path");
        }
        switch (kind)
        {
            case CONTENT:
            {
                final InputStream in;
                try
                {
                    in = context.getContentResolver().openInputStream(Uri.parse(path));
                }
                catch (FileNotFoundException gone)
                {
                    throw new Missing("content gone");
                }
                if (in == null)
                {
                    throw new Missing("content gone");
                }
                return in;
            }
            case ENCRYPTED:
            {
                final info.guardianproject.iocipher.File kept = new info.guardianproject.iocipher.File(path);
                if (!kept.isFile() || (kept.length() <= 0L))
                {
                    throw new Missing("encrypted gone");
                }
                return new info.guardianproject.iocipher.FileInputStream(kept);
            }
            case PLAIN:
            default:
            {
                // An empty copy is one still being made (MessageListActivity.prepare_outgoing_file): not here yet.
                final File plain = new File(path);
                if (!plain.isFile() || (plain.length() <= 0L))
                {
                    throw new Missing("plain gone");
                }
                return new FileInputStream(plain);
            }
        }
    }

    /** The name of the file at {@code path}, for its extension: the last part of the path or of the URI. */
    static String nameOf(@Nullable final String path)
    {
        if (TextUtils.isEmpty(path))
        {
            return "";
        }
        final String last = path.startsWith("content://") ? Uri.parse(path).getLastPathSegment()
                                                          : new File(path).getName();
        return (last == null) ? "" : last;
    }
}
