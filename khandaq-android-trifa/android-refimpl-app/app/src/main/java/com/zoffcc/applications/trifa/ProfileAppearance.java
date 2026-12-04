package com.zoffcc.applications.trifa;

import android.content.res.Configuration;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

/**
 * KHANDAQ (task 16, stage 2): the theme belongs to the profile (design/DESIGN.md, "One appearance document"). Its
 * document is the row {@link #PROFILE_KEY} of TRIFADatabaseGlobalsNew, in the encrypted database of the profile. The
 * choice is said as dark_mode_pref said it: "0" as in the system, "1" dark, "2" light.
 * <p>
 * Before a profile is open the app follows the system: the process starts so (MainApplication), and the screens
 * before a profile ({@link #beforeProfile}) keep the system's mode whatever the last profile chose, so they never
 * tell which space was opened last. The mode a profile chose comes in when it opens, before its main screen.
 * <p>
 * dark_mode_pref, the mode this phone kept for everyone before, is read once by a profile from before that holds no
 * document yet and is never written again; a profile made or moved in here takes nothing of it.
 */
final class ProfileAppearance
{
    private static final String TAG = "trifa.ProfileAppear";

    /** The row of the profile's document in TRIFADatabaseGlobalsNew. */
    static final String PROFILE_KEY = "appearance";
    /** The mode of every profile before stage 2, in the shared preferences: read once, never written. */
    static final String LEGACY_KEY = "dark_mode_pref";

    static final String SYSTEM = "0";
    static final String DARK = "1";
    static final String LIGHT = "2";

    /** Where the document of the open profile is kept. */
    interface Store
    {
        @Nullable
        String read();

        void write(@NonNull String json);
    }

    @Nullable
    private static AppearanceDocument document = null;
    @Nullable
    private static Store store = null;
    private static int generation = 0;

    private ProfileAppearance()
    {
    }

    /**
     * The profile opens: its document, or for a profile without one, a document made of what this phone showed
     * before ({@code legacyChoice}) or, for a new profile, of the defaults, saved at once. Any thread; nothing is
     * applied here (see {@link #apply}). Returns the choice of the profile.
     */
    @NonNull
    static synchronized String open(@NonNull final Store profile, @Nullable final String legacyChoice,
                                    final boolean newProfile)
    {
        AppearanceDocument kept = AppearanceDocument.read(profile.read());
        if (kept == null)
        {
            kept = new AppearanceDocument();
            kept.setMode(modeOf(newProfile || legacyChoice == null ? SYSTEM : legacyChoice));
            if (newProfile)
            {
                // KHANDAQ (task 16, stage 4): a profile made on the phone starts with the compact chat list; one
                // from before reads as Regular, the row it showed.
                kept.setDensity(AppearanceDocument.DENSITY_COMPACT);
            }
            profile.write(kept.toJson());
        }
        document = kept;
        store = profile;
        generation++;
        return choiceOf(kept.mode());
    }

    /**
     * The profile closes (Log out): nothing reads its mode any more. The night mode in force is left as it is, so
     * no screen of the closing session is drawn again; the screens before a profile follow the system by themselves,
     * and the next profile sets its own when it opens.
     */
    static synchronized void close()
    {
        document = null;
        store = null;
        generation++;
    }

    static synchronized boolean isOpen()
    {
        return document != null;
    }

    /** The choice in force: the open profile's, or as in the system before a profile opens. */
    @NonNull
    static synchronized String choice()
    {
        return document == null ? SYSTEM : choiceOf(document.mode());
    }

    /** A choice made in the app: written into the open profile, then in force. Main thread. */
    static void choose(@NonNull final String choice)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document != null && store != null)
            {
                document.setMode(modeOf(choice));
                try
                {
                    store.write(document.toJson());
                }
                catch (RuntimeException e)
                {
                    // In force for this session all the same; the next open reads what was kept before.
                    Log.i(TAG, "choose:EE:" + e.getMessage());
                }
            }
        }
        apply(choice);
    }

    /**
     * KHANDAQ (task 16, stage 4): the chat list of the open profile, regular or compact; before a profile opens,
     * Regular.
     */
    @NonNull
    static synchronized String density()
    {
        return document == null ? AppearanceDocument.DENSITY_REGULAR : document.density();
    }

    /** The face of Latin and Cyrillic in people's words: plex or system; Plex before a profile opens. */
    @NonNull
    static synchronized String latin()
    {
        return document == null ? AppearanceDocument.FACE_PLEX : document.latin();
    }

    /** The face of Arabic in people's words: plex, naskh or system; Plex before a profile opens. */
    @NonNull
    static synchronized String arabic()
    {
        return document == null ? AppearanceDocument.FACE_PLEX : document.arabic();
    }

    /**
     * How many times a profile opened or closed, or the chat list or the faces were chosen, in this process: the
     * list made before a choice binds its rows again when it comes back (AirFragment). Message text takes the faces
     * on every bind (AirTranscript.bodySize).
     */
    static synchronized int generation()
    {
        return generation;
    }

    /** A choice of the chat list, written into the open profile. */
    static void chooseDensity(@NonNull final String density)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null || document.density().equals(density))
            {
                return;
            }
            document.setDensity(density);
            keep();
        }
    }

    /** A choice of the faces per script, written into the open profile. */
    static void chooseFaces(@NonNull final String latin, @NonNull final String arabic)
    {
        synchronized (ProfileAppearance.class)
        {
            if (document == null || store == null
                || (document.latin().equals(latin) && document.arabic().equals(arabic)))
            {
                return;
            }
            document.setFaces(latin, arabic);
            keep();
        }
    }

    /** Writes the open document and counts the choice; called holding the lock of the class. */
    private static void keep()
    {
        generation++;
        try
        {
            store.write(document.toJson());
        }
        catch (RuntimeException e)
        {
            // In force for this session all the same; the next open reads what was kept before.
            Log.i(TAG, "keep:EE:" + e.getMessage());
        }
    }

    /**
     * A profile made or moved in on this phone is about to open: it starts as in the system, so the main screen is
     * made once, in the mode it keeps. Main thread.
     */
    static void startNewProfile()
    {
        close();
        apply(SYSTEM);
    }

    /** The choice in force for every screen not pinned by {@link #beforeProfile}. Main thread. */
    static void apply(@NonNull final String choice)
    {
        MainApplication.applyDarkModeFromPref(choice);
    }

    /**
     * A screen before a profile (the launch screen's activity, the sign-in, the first launch) keeps the system's mode,
     * whatever the default of the app is. Before super.onCreate. AppCompat then does not draw it again when a
     * profile's mode comes in under it.
     */
    static void beforeProfile(@NonNull final AppCompatActivity activity)
    {
        activity.getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    /** Whether a choice draws dark, the system being dark or not. */
    static boolean nightOf(@NonNull final String choice, final boolean systemNight)
    {
        switch (choice)
        {
            case SYSTEM:
                return systemNight;
            case DARK:
                return true;
            default:
                return false;
        }
    }

    /** Whether a configuration draws dark. */
    static boolean nightOf(@NonNull final Configuration configuration)
    {
        return (configuration.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** The store of the open database: TRIFADatabaseGlobalsNew. */
    @NonNull
    static Store profileDatabase()
    {
        return new Store()
        {
            @Nullable
            @Override
            public String read()
            {
                return HelperGeneric.get_g_opts(PROFILE_KEY);
            }

            @Override
            public void write(@NonNull final String json)
            {
                HelperGeneric.set_g_opts(PROFILE_KEY, json);
            }
        };
    }

    /** A dark_mode_pref value as the document says it; anything but "0" and "1" was light (applyDarkModeFromPref). */
    @NonNull
    static String modeOf(@NonNull final String choice)
    {
        switch (choice)
        {
            case SYSTEM:
                return AppearanceDocument.MODE_SYSTEM;
            case DARK:
                return AppearanceDocument.MODE_DARK;
            default:
                return AppearanceDocument.MODE_LIGHT;
        }
    }

    @NonNull
    static String choiceOf(@NonNull final String mode)
    {
        switch (mode)
        {
            case AppearanceDocument.MODE_DARK:
                return DARK;
            case AppearanceDocument.MODE_LIGHT:
                return LIGHT;
            default:
                return SYSTEM;
        }
    }
}
