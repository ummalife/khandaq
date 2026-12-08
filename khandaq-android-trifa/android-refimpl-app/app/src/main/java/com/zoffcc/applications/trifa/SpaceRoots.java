package com.zoffcc.applications.trifa;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): where a space keeps what is its own. The main space keeps it where
 * it always was (app_dbs/main.db, app_vfs, files/savedata.tox, the default preferences, the cache); the second space
 * under folders named by its id alone, 32 lowercase hex characters, never by a name or a Tox ID:
 * <ul>
 * <li>files/spaces/&lt;id&gt;: its Tox save, key.bin (its profile secret under its SK, A9), dbs/ (its database, main.db,
 * and its settings, settings.db) and vfs/ (its IOCipher container);</li>
 * <li>cacheDir/spaces/&lt;id&gt; and spaces/&lt;id&gt; under the external files (temporary copies, plain copies of files
 * going out, what it hands to another app), emptied when the space closes (5.7, 9.9);</li>
 * <li>noBackupFilesDir/wallpapers/&lt;id&gt;: the photos it chose as chat wallpapers, beside the main space's "main".</li>
 * </ul>
 * Plain functions of the folders the system gives, so the JVM tests hold them.
 */
final class SpaceRoots
{
    /** The second space's database file of its settings, beside its main.db (SpacePreferences). */
    static final String SETTINGS_DB = "settings.db";
    /** The second space's profile secret under its SK (5.4). */
    static final String KEY_FILE = "key.bin";

    private SpaceRoots()
    {
    }

    /** The folder of every second space under files/. */
    @NonNull
    static File spacesDir(@NonNull final File filesDir)
    {
        return new File(filesDir, Spaces.FOLDER);
    }

    /** files/spaces/&lt;id&gt;: the second space's own folder. */
    @NonNull
    static File spaceDir(@NonNull final File filesDir, @NonNull final String id)
    {
        return new File(spacesDir(filesDir), checked(id));
    }

    /** The folder of its database (main.db, settings.db), as getDir("dbs") gives it in the space. */
    @NonNull
    static File dbsDir(@NonNull final File spaceDir)
    {
        return new File(spaceDir, Spaces.DIR_DBS);
    }

    /** The folder of its IOCipher container, as getDir("vfs") gives it in the space. */
    @NonNull
    static File vfsDir(@NonNull final File spaceDir)
    {
        return new File(spaceDir, Spaces.DIR_VFS);
    }

    /** The database of its settings (SpacePreferences): dbs/settings.db. */
    @NonNull
    static File settingsDb(@NonNull final File spaceDir)
    {
        return new File(dbsDir(spaceDir), SETTINGS_DB);
    }

    /** Its key.bin (5.4). */
    @NonNull
    static File keyFile(@NonNull final File spaceDir)
    {
        return new File(spaceDir, KEY_FILE);
    }

    /** cacheDir/spaces/&lt;id&gt;. */
    @NonNull
    static File cacheDir(@NonNull final File cacheDir, @NonNull final String id)
    {
        return new File(new File(cacheDir, Spaces.FOLDER), checked(id));
    }

    /** spaces/&lt;id&gt; under the app's external files. */
    @NonNull
    static File externalDir(@NonNull final File externalFilesDir, @NonNull final String id)
    {
        return new File(new File(externalFilesDir, Spaces.FOLDER), checked(id));
    }

    /** The folder of a space's wallpaper photos: "main" for the main space (id null), the id for the second. */
    @NonNull
    static File photosDir(@NonNull final File noBackupFilesDir, @Nullable final String id)
    {
        return new File(new File(noBackupFilesDir, KqPhotoFolder.WALLPAPERS), id == null ? KqPhotoFolder.MAIN
                                                                                          : checked(id));
    }

    @NonNull
    private static String checked(@NonNull final String id)
    {
        if (!Spaces.isId(id))
        {
            throw new IllegalArgumentException("a space id");
        }
        return id;
    }
}
