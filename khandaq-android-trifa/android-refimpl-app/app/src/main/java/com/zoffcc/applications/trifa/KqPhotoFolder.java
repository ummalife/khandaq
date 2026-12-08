package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * KHANDAQ (task 16, stage 3, part 3, design/DESIGN.md "Your photo", "Where it lives"): the folder of a profile's
 * photos, wallpapers/&lt;profile&gt; under Context.getNoBackupFilesDir(): the app's credential-encrypted storage, outside
 * every cloud backup and device transfer, and outside the IOCipher store and the database (app_vfs, app_dbs), which are
 * all the encrypted backup (.kbk) copies, so no backup carries a photo. The main space's folder is "main"; the second
 * space's is named by its id (docs/DESIGN-spaces.md 3.1, A8).
 * <p>
 * A photo is &lt;id&gt;.jpg. It is written as &lt;id&gt;.jpg.part and renamed; the sweep (derive.photos_to_delete) deletes
 * every name the document does not name as &lt;id&gt;.jpg, a partial write included. Nothing here logs a name or a path.
 */
final class KqPhotoFolder
{
    /** The folder of the photos under noBackupFilesDir, and the name of the main space's. */
    static final String WALLPAPERS = "wallpapers";
    static final String MAIN = "main";
    /** A file being written, renamed to &lt;id&gt;.jpg once whole. */
    static final String PART = ".part";

    @NonNull
    final File dir;

    KqPhotoFolder(@NonNull final File dir)
    {
        this.dir = dir;
    }

    /**
     * The folder of the photos of the space this process runs: "main" for the main space, the second space's id for it
     * (task 18, A8; SpaceRoots.photosDir).
     */
    @NonNull
    static KqPhotoFolder of(@NonNull final Context context)
    {
        return new KqPhotoFolder(SpaceRoots.photosDir(context.getNoBackupFilesDir(), Spaces.liveId()));
    }

    /** The names in the folder, sorted; none when it is not there. */
    @NonNull
    List<String> names()
    {
        final String[] names = dir.list();
        if (names == null)
        {
            return new ArrayList<>();
        }
        final List<String> out = new ArrayList<>(Arrays.asList(names));
        Collections.sort(out);
        return out;
    }

    /** The ids of the photos whose file is in the folder (&lt;id&gt;.jpg for a well formed id). */
    @NonNull
    Set<String> photos()
    {
        final Set<String> out = new TreeSet<>();
        for (final String name : names())
        {
            if (name.endsWith(KqBackground.PHOTO_SUFFIX))
            {
                final String id = name.substring(0, name.length() - KqBackground.PHOTO_SUFFIX.length());
                if (KqBackground.isPhotoId(id) && new File(dir, name).isFile())
                {
                    out.add(id);
                }
            }
        }
        return out;
    }

    /** Whether the file of a photo is here. */
    boolean has(@Nullable final String id)
    {
        return KqBackground.isPhotoId(id) && file(id).isFile();
    }

    /** The file of a photo (it may not be there). */
    @NonNull
    File file(@NonNull final String id)
    {
        return new File(dir, id + KqBackground.PHOTO_SUFFIX);
    }

    /**
     * A photo written to its file: &lt;id&gt;.jpg.part, synced, renamed to &lt;id&gt;.jpg. A crash before the rename
     * leaves only the .part, after it a file no entry names yet: the next sweep removes either. Throws, leaving
     * nothing, when it could not be written.
     */
    void write(@NonNull final String id, @NonNull final byte[] jpeg) throws IOException
    {
        if (!KqBackground.isPhotoId(id))
        {
            throw new IOException("not an id");
        }
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
        {
            throw new IOException("folder not made");
        }
        final File part = new File(dir, id + KqBackground.PHOTO_SUFFIX + PART);
        final File done = file(id);
        try
        {
            try (FileOutputStream out = new FileOutputStream(part))
            {
                out.write(jpeg);
                out.getFD().sync();
            }
            if (!part.renameTo(done))
            {
                throw new IOException("rename failed");
            }
        }
        catch (IOException e)
        {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
    }

    /**
     * The sweep (design/DESIGN.md "The sweep"): every name in the folder that is not &lt;id&gt;.jpg for an id the
     * document names is deleted (derive.photos_to_delete), a .part, an upper case spelling or any other file
     * included; a folder in it goes with what it holds. Returns how many went.
     */
    int sweep(@Nullable final JSONObject document)
    {
        int gone = 0;
        for (final String name : KqBackground.photosToDelete(document, names()))
        {
            if (delete(new File(dir, name)))
            {
                gone++;
            }
        }
        return gone;
    }

    private static boolean delete(@NonNull final File file)
    {
        final File[] inside = file.isDirectory() ? file.listFiles() : null;
        if (inside != null)
        {
            for (final File each : inside)
            {
                delete(each);
            }
        }
        return file.delete();
    }
}
