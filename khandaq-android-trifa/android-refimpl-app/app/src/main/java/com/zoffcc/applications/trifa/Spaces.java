package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1, 3.3): the spaces of this phone, and the one this process runs.
 * <p>
 * Android keeps one profile per process (3.3): a process runs the main space, as every process did before task 18, or
 * the second space, which it learns once at its start (A9) and keeps until it ends. The main space's data stays where
 * it always was; the second space's lives under folders named by its id alone, 32 lowercase hex characters
 * (SpaceRoots): its database and IOCipher container, its Tox save, its caches and temporary files, and its settings,
 * which a SharedPreferences backed by a database of its own keeps out of every plain XML file (SpacePreferences).
 * <p>
 * The second space's roots are given by the contexts of the process (SpaceContext for the activities and services,
 * MainApplication for the application's), so every getSharedPreferences, getDir("dbs"), getDir("vfs"), getCacheDir
 * and getExternalFilesDir of the app's code lands in the space without a change at each call. What belongs to the
 * device and not to a space (the lock: whether it is on, erasing after ten, the binding's key in use) is read through
 * {@link #devicePreferences}, the default preferences of the app whatever space runs.
 * <p>
 * Behind a switch of the build ({@link #SPACES}), off until the whole of S2 is in and used by hand; with it off, and
 * in a process of the main space, every root is what it was.
 */
final class Spaces
{
    /** The build switch of the second space (S2): a constant of the build, not a setting. */
    static final boolean SPACES = false;
    /** SPACES, which only the tests change, for their own process. */
    static volatile boolean spacesOn = SPACES;

    /** The folder of the second space under files/, the cache and the external files. */
    static final String FOLDER = "spaces";
    /** The folders getDir gives that belong to a space: the database and the IOCipher container. */
    static final String DIR_DBS = "dbs";
    static final String DIR_VFS = "vfs";
    /** A space id: 16 random bytes (3.1). */
    static final int ID_SIZE = 16;

    /**
     * Named preference files that are not a space's: the app's language (Lingver), the state of updates, and the
     * libraries' own (Firebase, Google Play services, AndroidX, WebView). Everything else follows the space.
     */
    private static final String[] DEVICE_FILES = {
            "lingver_preference", "khandaq_update", "com.google", "firebase", "Firebase", "androidx.", "WebView"
    };

    /** The second space this process runs; null for the main space. */
    @Nullable
    private static volatile Live live = null;

    private Spaces()
    {
    }

    /** The second space as this process runs it: its id, its profile secret, the store of its settings. */
    static final class Live
    {
        /** 32 lowercase hex characters. */
        @NonNull
        final String id;
        /** The profile secret (the key of its database, its IOCipher container and its Tox save). */
        @NonNull
        final String secret;
        @NonNull
        final SpacePreferences.Store store;
        private final Map<String, SpacePreferences> files = new HashMap<>();

        Live(@NonNull final String id, @NonNull final String secret, @NonNull final SpacePreferences.Store store)
        {
            if (!isId(id))
            {
                throw new IllegalArgumentException("a space id");
            }
            this.id = id;
            this.secret = secret;
            this.store = store;
        }

        /** The preferences of one file name in this space, one object per name, as Android keeps them. */
        @NonNull
        synchronized SpacePreferences preferences(@NonNull final String name)
        {
            SpacePreferences out = files.get(name);
            if (out == null)
            {
                out = new SpacePreferences(name, store, SpacePreferences.MAIN_THREAD);
                files.put(name, out);
            }
            return out;
        }
    }

    // ---- the live space ----

    /** Whether this process runs the second space. Never with the switch off. */
    static boolean secondLive()
    {
        return spacesOn && live != null;
    }

    /** The second space this process runs, or null (the main space, or the switch off). */
    @Nullable
    static Live live()
    {
        return spacesOn ? live : null;
    }

    /** The id of the live second space, or null for the main space. */
    @Nullable
    static String liveId()
    {
        final Live now = live();
        return now != null ? now.id : null;
    }

    /** This process runs the second space from now on: set once, at its start, before anything of a profile is read. */
    static void run(@NonNull final Live second)
    {
        if (!spacesOn)
        {
            return;
        }
        live = second;
    }

    /** No second space in this process (the tests, and a start that could not open one). */
    static void runMain()
    {
        live = null;
    }

    // ---- ids ----

    /** A space id written as in paths: 32 lowercase hex characters. */
    @NonNull
    static String idText(@NonNull final byte[] id)
    {
        if (id.length != ID_SIZE)
        {
            throw new IllegalArgumentException("a space id is 16 bytes");
        }
        final StringBuilder out = new StringBuilder(ID_SIZE * 2);
        for (final byte b : id)
        {
            out.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return out.toString();
    }

    /** The 16 bytes of an id written as in paths; null for anything else. */
    @Nullable
    static byte[] idBytes(@Nullable final String text)
    {
        if (!isId(text))
        {
            return null;
        }
        final byte[] out = new byte[ID_SIZE];
        for (int i = 0; i < ID_SIZE; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** Exactly 32 lowercase hex characters: the only names the folders of spaces have. */
    static boolean isId(@Nullable final String text)
    {
        if (text == null || text.length() != ID_SIZE * 2)
        {
            return false;
        }
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
            {
                return false;
            }
        }
        return true;
    }

    // ---- the roots a context gives (SpaceContext, MainApplication) ----

    /** Whether a preference file of this name belongs to the device rather than to a space. */
    static boolean deviceFile(@Nullable final String name)
    {
        if (name == null)
        {
            return true;
        }
        for (final String prefix : DEVICE_FILES)
        {
            if (name.startsWith(prefix))
            {
                return true;
            }
        }
        return false;
    }

    /** The live second space's preferences of this name; null in the main space and for a file of the device. */
    @Nullable
    static SharedPreferences preferences(@Nullable final String name)
    {
        final Live now = live();
        if (now == null || deviceFile(name))
        {
            return null;
        }
        return now.preferences(name);
    }

    /** getDir of a space's folder (the database's, the IOCipher container's); null where the context's own stands. */
    @Nullable
    static File dir(@NonNull final Context base, @Nullable final String name)
    {
        final String id = liveId();
        if (id == null || !(DIR_DBS.equals(name) || DIR_VFS.equals(name)))
        {
            return null;
        }
        return made(new File(SpaceRoots.spaceDir(base.getFilesDir(), id), name));
    }

    /** The live second space's cache, cacheDir/spaces/&lt;id&gt;; null in the main space. */
    @Nullable
    static File cacheDir(@NonNull final Context base)
    {
        final String id = liveId();
        final File cache = id == null ? null : base.getCacheDir();
        return cache == null ? null : made(SpaceRoots.cacheDir(cache, id));
    }

    /**
     * The live second space's external files, spaces/&lt;id&gt; under the app's external files (its temporary copies, the
     * plain copies of files going out, what it exports for another app), type under it; null in the main space, and
     * when the phone gives the app no external files.
     */
    @Nullable
    static File externalFilesDir(@NonNull final Context base, @Nullable final String type)
    {
        final String id = liveId();
        final File external = id == null ? null : base.getExternalFilesDir(null);
        if (external == null)
        {
            return null;
        }
        final File root = SpaceRoots.externalDir(external, id);
        return made(type == null ? root : new File(root, type));
    }

    /** The context an activity or a service is made on: as given in the main space, the second space's otherwise. */
    @NonNull
    static Context wrap(@NonNull final Context base)
    {
        if (live() == null || base instanceof SpaceContext)
        {
            return base;
        }
        return new SpaceContext(base);
    }

    /**
     * The folder of the Tox save (savedata.tox, which the native init reads and writes in it): files/ for the main
     * space, as always; files/spaces/&lt;id&gt; for the second.
     */
    @NonNull
    static File savedataDir(@NonNull final Context context)
    {
        final File files = context.getApplicationContext().getFilesDir();
        final String id = liveId();
        return id == null ? files : made(SpaceRoots.spaceDir(files, id));
    }

    /**
     * The default preferences of the device, not of a space: where the lock keeps whether it is on, erasing after ten
     * and the binding's key in use (13.1). In the main space they are the default preferences, as always.
     */
    @NonNull
    static SharedPreferences devicePreferences(@NonNull final Context context)
    {
        if (live() == null)
        {
            return PreferenceManager.getDefaultSharedPreferences(context);
        }
        return unwrapped(context).getSharedPreferences(context.getPackageName() + "_preferences",
                                                       Context.MODE_PRIVATE);
    }

    /** The application's own context under every wrapper: its preferences and folders are the device's. */
    @NonNull
    static Context unwrapped(@NonNull final Context context)
    {
        Context at = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        while (at instanceof ContextWrapper && ((ContextWrapper) at).getBaseContext() != null)
        {
            at = ((ContextWrapper) at).getBaseContext();
        }
        return at;
    }

    @NonNull
    private static File made(@NonNull final File dir)
    {
        if (!dir.isDirectory())
        {
            // noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }
}
