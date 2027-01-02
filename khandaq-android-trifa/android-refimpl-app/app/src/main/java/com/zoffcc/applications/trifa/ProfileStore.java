package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import info.guardianproject.iocipher.VirtualFileSystem;

/**
 * KHANDAQ (task 16, stage 2): the profile's database is opened once per start, by whoever opens the profile, and the
 * mode the profile chose is read with it, so it is in force before the main screen is made (design/DESIGN.md, "Before
 * a profile is open"). The sign-in opens it and hands it to MainActivity, which then neither resolves the key nor opens
 * the database again; MainActivity opens it itself only when no one did (a start the system made after the process
 * had died, the first launch of a new profile). The file store opens with the database, off the main thread (SYS-03).
 */
final class ProfileStore
{
    private static final String TAG = "trifa.ProfileStore";

    /** Opens the database at {@code path} with {@code key} (null: not encrypted) into TrifaToxService.orma. */
    interface Opener
    {
        void open(@NonNull String path, @Nullable String key) throws Exception;
    }

    /**
     * The steps of the file store, IOCipher's VirtualFileSystem, which the app reads from TrifaToxService.vfs. The unit
     * tests stand in for it: its class loads a native library.
     */
    interface Files
    {
        /** The store of the process into TrifaToxService.vfs. */
        void take();

        boolean isMounted();

        void mount(@NonNull String path, @NonNull String key);

        void createNewContainer(@NonNull String path, @NonNull String key);

        /** Mounts the store at the path given last, here that of createNewContainer. */
        void mount(@NonNull String key);
    }

    /** IOCipher's store, as MainActivity used it. */
    private static final class IoCipherFiles implements Files
    {
        @Override
        public void take()
        {
            TrifaToxService.vfs = VirtualFileSystem.get();
        }

        @Override
        public boolean isMounted()
        {
            return TrifaToxService.vfs.isMounted();
        }

        @Override
        public void mount(@NonNull final String path, @NonNull final String key)
        {
            TrifaToxService.vfs.mount(path, key);
        }

        @Override
        public void createNewContainer(@NonNull final String path, @NonNull final String key)
        {
            TrifaToxService.vfs.createNewContainer(path, key);
        }

        @Override
        public void mount(@NonNull final String key)
        {
            TrifaToxService.vfs.mount(key);
        }
    }

    /** What an open found: the key it took, whether the profile is new, and the profile's choice of mode. */
    static final class Opened
    {
        @NonNull
        final String key;
        final boolean newProfile;
        @NonNull
        final String choice;

        Opened(@NonNull final String key, final boolean newProfile, @NonNull final String choice)
        {
            this.key = key;
            this.newProfile = newProfile;
            this.choice = choice;
        }
    }

    @VisibleForTesting
    static Opener opener = MainActivity::open_profile_database;
    @VisibleForTesting
    static Files files = new IoCipherFiles();
    @VisibleForTesting
    static ProfileAppearance.Store appearance = null;

    /**
     * KHANDAQ (SYS-03): the one thread the file store opens on, alive as long as the process, as the main thread that
     * opened it before. IOCipher keeps a mount as the own connection of the thread that made it and closes it when that
     * thread ends, while the store still counts as mounted, so an unmount after that would free it a second time
     * (libsqlfs in libiocipher2.so of IOCipher 1.0.28: the mount is set with pthread_setspecific under a key whose
     * destructor is sqlfs_t_finalize, and unmount closes the pointer the mount kept). Any other thread opens a
     * connection of its own at its first touch of the store, as before.
     */
    private static final ExecutorService FILES_THREAD = Executors.newSingleThreadExecutor(task -> {
        final Thread thread = new Thread(task, "kq-files");
        thread.setDaemon(true);
        return thread;
    });

    /** The key of a database opened and not yet taken by MainActivity; null when there is none. */
    @Nullable
    private static String handedOver = null;

    /**
     * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 6, commit 6): the open under way; null when none.
     * Two opens at once opened the database twice, and the second took the connection of the first.
     */
    @Nullable
    private static Flight flight = null;
    private static final Object FLIGHT = new Object();
    /**
     * KHANDAQ (SYS-03, section 6, commit 8): what the last open by itself found, for a person's open with its key while
     * its database stays open (the sign-in page after the PIN, once the start by itself opened the profile); null when
     * there is none. A person's own open after it, log out, an import and a crash forget it (ToxStart.stopped).
     */
    @Nullable
    private static Opened openedAlone = null;

    /** One open: the key it is for, and what it found, null when it failed. */
    private static final class Flight
    {
        @NonNull
        final String key;
        final CompletableFuture<Opened> done = new CompletableFuture<>();

        Flight(@NonNull final String key)
        {
            this.key = key;
        }
    }

    private ProfileStore()
    {
    }

    @NonNull
    static String databasePath(@NonNull final Context context)
    {
        return context.getDir("dbs", Context.MODE_PRIVATE).getAbsolutePath() + "/" + MainActivity.MAIN_DB_NAME;
    }

    @NonNull
    static String filesPath(@NonNull final Context context)
    {
        return context.getDir("vfs", Context.MODE_PRIVATE).getAbsolutePath() + "/" + MainActivity.MAIN_VFS_NAME;
    }

    /**
     * Opens the database with {@code key}, as MainActivity did on its thread, reads the profile's mode, and opens the
     * file store with the same key, which MainActivity did after this on the main thread. A database that was not there
     * before this open is a new profile. {@code byPerson}: a person started this open (the sign-in page, the main
     * screen); only such a start makes a new file store. Not on the main thread. Throws what the open throws.
     *
     * <p>One open at a time (commit 6): a caller that comes while one is under way waits for it and takes what it
     * found, when it was for the same key, whatever the kind of start (commit 8: a person's start takes the open of a
     * start by itself, which made no file store, and the reverse); otherwise, and when it failed, the caller opens after
     * it, itself, and a person's open may make the file store: a failed open is not kept. A successful open by itself is
     * kept while its database stays open, until a person's own open. Its callers are threads of their own
     * (MainActivity.onCreate, the sign-in page's kq-open, the start by itself's kq-start-alone); the main thread waits
     * for no open of another thread (an ANR comes after 5 s), it is refused at once.
     */
    @NonNull
    static Opened open(@NonNull final Context context, @NonNull final String key, final boolean byPerson)
        throws Exception
    {
        while (true)
        {
            final Flight mine = new Flight(key);
            final Flight underWay;
            synchronized (FLIGHT)
            {
                if (openedAlone != null && openedAlone.key.equals(key) && TrifaToxService.orma != null)
                {
                    return openedAlone;
                }
                underWay = flight;
                if (underWay == null)
                {
                    flight = mine;
                }
            }
            if (underWay == null)
            {
                Opened opened = null;
                try
                {
                    opened = openOnce(context, key, byPerson);
                    return opened;
                }
                finally
                {
                    synchronized (FLIGHT)
                    {
                        flight = null;
                        if (opened != null)
                        {
                            openedAlone = byPerson ? null : opened;
                        }
                    }
                    mine.done.complete(opened);
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper())
            {
                throw new IllegalStateException("the profile is opening on another thread");
            }
            // join() waits through an interrupt and keeps it for the caller.
            final Opened found = underWay.done.join();
            if (found != null && underWay.key.equals(key))
            {
                return found;
            }
        }
    }

    @NonNull
    private static Opened openOnce(@NonNull final Context context, @NonNull final String key, final boolean byPerson)
        throws Exception
    {
        final String path = databasePath(context);
        final File database = new File(path);
        final boolean newProfile = !(database.isFile() && database.length() > 512);
        final File dir = database.getParentFile();
        if (dir != null)
        {
            dir.mkdirs();
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, H1d): the mark of the opening, before the profile writes a line of the log: a
        // crash file or a report reads the log from here, none of it of a profile before (ReportLog).
        ReportLog.opened(context);
        if (MainActivity.DB_ENCRYPT)
        {
            opener.open(path, key);
            DbSecretKeyStorage.persistLastWorkingDbSecretKey(context, key);
        }
        else
        {
            opener.open(path, null);
        }
        if (cameFromFile(context, newProfile))
        {
            // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rules 2 and 3): before toxcore starts, and before the
            // first row is drawn.
            HelperFriend.forget_last_seen_dates();
            OnlineAsks.profileImported();
            markRestoredContacts(context);
        }
        // KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): the texts' previews that came
        // while the profile was closed go into their chats before Tox starts and before the first row is drawn
        // (PushRows); never in the second space.
        PushRows.importKept(context);
        String choice = ProfileAppearance.SYSTEM;
        try
        {
            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
            // KHANDAQ (task 16, stage 3, part 3): the folder of the profile's photos, swept as it opens.
            ProfileAppearance.usePhotos(KqPhotoFolder.of(context));
            choice = ProfileAppearance.open(appearance != null ? appearance : ProfileAppearance.profileDatabase(),
                                            prefs.getString(ProfileAppearance.LEGACY_KEY, null),
                                            legacyFontStep(prefs), newProfile);
        }
        catch (RuntimeException e)
        {
            // The database is open: the profile opens as in the system rather than not at all.
            Log.w(TAG, "appearance not read: " + e.getMessage());
        }
        openFiles(context, key, byPerson);
        return new Opened(key, newProfile, choice);
    }

    /**
     * Whether the profile opened here came from a file since its last start: a backup or a Tox save took the place of
     * the one before (PREF_IDENTITY_REANCHOR_ONCE stands until its identity loads), or a Tox save was moved in at the
     * first start, or into the second space: it is there before the first database of the profile is.
     */
    private static boolean cameFromFile(@NonNull final Context context, final boolean newProfile)
    {
        return (newProfile && new File(Spaces.savedataDir(context), "savedata.tox").length() > 0)
               || PreferenceManager.getDefaultSharedPreferences(context)
                                   .getBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, false);
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6 rule 7 and 12.9 rule 3): which contacts the profile file
     * brought, and when it last saw each. toxcore adds them again as contacts never seen, as our own request that waits
     * looks; known before it starts, they read as contacts. The save is plain until toxcore writes it again under the
     * profile's key, after its first start: a save written again already leaves what an open before found. Its bytes
     * are wiped after: they hold the profile's secret key.
     */
    private static void markRestoredContacts(@NonNull final Context context)
    {
        byte[] save = null;
        try
        {
            save = java.nio.file.Files.readAllBytes(new File(Spaces.savedataDir(context), "savedata.tox").toPath());
            final Map<String, Long> seen = ToxSaveSummary.contactsSeen(save);
            if (seen != null)
            {
                AirRequestStore.markRestored(seen);
            }
        }
        catch (IOException | RuntimeException e)
        {
            Log.w(TAG, "restored contacts not read: " + e.getClass().getSimpleName());
        }
        finally
        {
            if (save != null)
            {
                Arrays.fill(save, (byte) 0);
            }
        }
    }

    /** What global_font_size kept, the index of an old text size as a string; null when nothing or not a string. */
    @Nullable
    static String legacyFontStep(@NonNull final SharedPreferences prefs)
    {
        try
        {
            return prefs.getString(ProfileAppearance.LEGACY_FONT_KEY, null);
        }
        catch (ClassCastException e)
        {
            return null;
        }
    }

    /**
     * The sign-in opens the profile: the key MainActivity would resolve, then the database and the file store, as a
     * person's start. Null when no key opens it: MainActivity is started as before and says so as before. Not on the
     * main thread; throws what the open throws.
     */
    @Nullable
    static Opened openForSignIn(@NonNull final Context context) throws Exception
    {
        final String key = DbSecretKeyStorage.resolveDbSecretKey(context);
        if (MainActivity.DB_ENCRYPT && TextUtils.isEmpty(key))
        {
            return null;
        }
        return open(context, key == null ? "" : key, true);
    }

    /**
     * KHANDAQ (SYS-03): the file store with the key of the database, into TrifaToxService.vfs, as MainActivity opened
     * it on the main thread: mounted unless it is, mounted again when that throws; when that throws too, a new one is
     * made and mounted, by a person's start only: a start by itself never makes one
     * (docs/DESIGN-start-without-screen.md, section 6). On FILES_THREAD, which the caller waits for, through an
     * interrupt too, as for the main thread before. Throws what the store threw when it does not open. Not on the main
     * thread.
     */
    static void openFiles(@NonNull final Context context, @NonNull final String key, final boolean byPerson)
    {
        try
        {
            // join() waits through an interrupt and keeps it for the caller.
            CompletableFuture.runAsync(() -> openFilesOnThisThread(context, key, byPerson), FILES_THREAD).join();
        }
        catch (CompletionException e)
        {
            final Throwable thrown = e.getCause();
            if (thrown instanceof Error)
            {
                throw (Error) thrown;
            }
            throw thrown instanceof RuntimeException ? (RuntimeException) thrown : e;
        }
    }

    /** The steps of openFiles, on FILES_THREAD. */
    private static void openFilesOnThisThread(@NonNull final Context context, @NonNull final String key,
                                              final boolean byPerson)
    {
        HelperGeneric.logI(TAG, "M:STARTUP:init VFS");

        if (MainActivity.VFS_ENCRYPT)
        {
            try
            {
                String dbFile = filesPath(context);
                File database_dir = new File(new File(dbFile).getParent());
                database_dir.mkdirs();
                // HelperGeneric.logI(TAG, "vfs:path=" + dbFile);
                files.take();

                try
                {
                    if (!files.isMounted())
                    {
                        HelperGeneric.logI(TAG, "VFS:mount:[1]:start:" + Thread.currentThread().getId() + ":" +
                                                Thread.currentThread().getName());
                        files.mount(dbFile, key);
                        HelperGeneric.logI(TAG, "VFS:mount:[1]:end");
                    }
                }
                catch (Exception ee)
                {
                    HelperGeneric.logI(TAG, "vfs:EE1:" + ee.getMessage());
                    ee.printStackTrace();
                    HelperGeneric.logI(TAG, "VFS:mount:[2]:start:" + Thread.currentThread().getId() + ":" +
                                            Thread.currentThread().getName());
                    files.mount(dbFile, key);
                    HelperGeneric.logI(TAG, "VFS:mount:[2]:end");
                }

                // HelperGeneric.logI(TAG, "vfs:open(1)=OK:path=" + dbFile);
            }
            catch (Exception e)
            {
                e.printStackTrace();
                HelperGeneric.logI(TAG, "vfs:EE2:" + e.getMessage());
                if (!byPerson)
                {
                    throw e;
                }
                String dbFile = filesPath(context);

                if (TRIFAGlobals.DELETE_SQL_AND_VFS_ON_ERROR)
                {
                    try
                    {
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**--------:" + dbFile);
                        new File(dbFile).delete();
                        HelperGeneric.logI(TAG, "vfs:**deleting database**--------:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                        HelperGeneric.logI(TAG, "vfs:**deleting database**:" + dbFile);
                    }
                    catch (Exception e3)
                    {
                        e3.printStackTrace();
                        HelperGeneric.logI(TAG, "vfs:EE3:" + e3.getMessage());
                    }
                }

                try
                {
                    // HelperGeneric.logI(TAG, "vfs:path=" + dbFile);
                    files.take();
                    files.createNewContainer(dbFile, key);
                    HelperGeneric.logI(TAG, "VFS:mount:[3]:start:" + Thread.currentThread().getId() + ":" +
                                            Thread.currentThread().getName());
                    files.mount(key);
                    HelperGeneric.logI(TAG, "VFS:mount:[3]:end");
                    // HelperGeneric.logI(TAG, "vfs:open(2)=OK:path=" + dbFile);
                }
                catch (Exception e2)
                {
                    e2.printStackTrace();
                    HelperGeneric.logI(TAG, "vfs:EE4:" + e2.getMessage());
                    throw e2;
                }
            }

            // HelperGeneric.logI(TAG, "vfs:encrypted:(1)prefix=" + VFS_PREFIX);
        }
        else
        {
            // VFS not encrypted -------------
            TRIFAGlobals.VFS_PREFIX = context.getExternalFilesDir(null).getAbsolutePath() + "/vfs/";
            // HelperGeneric.logI(TAG, "vfs:not_encrypted:(2)prefix=" + VFS_PREFIX);
            // VFS not encrypted -------------
        }
    }

    /** Log out, an import or a crash: the open by itself is not taken any more. */
    static void forgetOpenedAlone()
    {
        synchronized (FLIGHT)
        {
            openedAlone = null;
        }
    }

    /** The database opened with {@code key} is for the next MainActivity to take. */
    static synchronized void handOver(@NonNull final String key)
    {
        handedOver = key;
    }

    /**
     * The key of the database handed over, taken once; null when none is (MainActivity then resolves the key and opens
     * the database itself).
     */
    @Nullable
    static synchronized String takeHandedOver()
    {
        final String key = handedOver;
        handedOver = null;
        return TrifaToxService.orma != null ? key : null;
    }

    /**
     * Whether MainActivity opens the database itself: not when it was handed one; otherwise, as before, when Tox is not
     * running or no database is open (a running session made again, after a choice of theme, opens nothing).
     * {@code toxStarted}: the start of Tox was taken in this process (ToxStart.started).
     */
    static boolean mustOpen(@Nullable final String handedOver, final boolean toxStarted, final boolean ormaOpen)
    {
        return handedOver == null && (!toxStarted || !ormaOpen);
    }

    /** Whether the profile's choice draws a window that is now {@code nightNow} the other way. */
    static boolean recreates(@NonNull final String choice, final boolean systemNight, final boolean nightNow)
    {
        return ProfileAppearance.nightOf(choice, systemNight) != nightNow;
    }

    /**
     * After an open on the main thread: the profile's mode comes in. True when that draws the window of
     * {@code activity} dark instead of light or the reverse: AppCompat then makes the activity again, and the database
     * is handed over to the new one, so the main screen is made once, in the profile's mode, before anything starts.
     */
    static boolean applyRecreates(@NonNull final Activity activity, @NonNull final Opened opened)
    {
        final boolean systemNight = ProfileAppearance.nightOf(Resources.getSystem().getConfiguration());
        final boolean nightNow = ProfileAppearance.nightOf(activity.getResources().getConfiguration());
        final boolean recreates = recreates(opened.choice, systemNight, nightNow);
        // KHANDAQ (task 16, stage 4): an activity made before the profile opened is at M; one whose profile chose
        // another interface size is made again in it (KqInterfaceSize).
        final boolean resized = !KqInterfaceSize.inForce(activity);
        if (recreates || resized)
        {
            handOver(opened.key);
        }
        ProfileAppearance.apply(opened.choice);
        if (resized && !recreates)
        {
            activity.recreate();
        }
        return recreates || resized;
    }

    /**
     * The database or the file store of this profile did not open with its key: the session is logged out and the
     * failure noted, so the next start shows the sign-in page with the reason and Delete and create new. The process
     * ends so that start is a fresh one, with nothing half-open; the start wrapper comes back by itself.
     */
    static void notOpened(@NonNull final Activity activity)
    {
        Log.w(TAG, "profile not opened: back to sign-in");
        CheckPasswordActivity.noteProfileNotOpened(activity);
        try
        {
            final Intent restart = new Intent(activity.getApplicationContext(), StartMainActivityWrapper.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            activity.startActivity(restart);
        }
        catch (Exception e)
        {
            Log.i(TAG, "profile not opened: restart:EE:" + e.getMessage());
            activity.startActivity(new Intent(activity, WrongCredentials.class));
            activity.finish();
            return;
        }
        System.exit(0);
    }
}
