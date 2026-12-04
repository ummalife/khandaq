package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.util.Log;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 19C, CNT-11, NOT-09): your own status, Online, Away or Busy, picked on My profile as the desktop has
 * it. Tox tells it to your contacts. It is kept on this device and given to Tox each time Tox is up, since the app does
 * not read it back from toxcore. Nothing sets Away by itself on a phone. While you are Busy the messages come without
 * a sound, unless "Sound while Busy" (Settings, Notifications) is on, as on the desktop.
 */
final class OwnStatus
{
    private static final String TAG = "trifa.OwnStatus";
    static final String PREF_STATUS = "own_user_status";
    static final String PREF_BUSY_SOUND = "busy_sound";
    static final int ONLINE = ToxVars.TOX_USER_STATUS.TOX_USER_STATUS_NONE.value;
    static final int AWAY = ToxVars.TOX_USER_STATUS.TOX_USER_STATUS_AWAY.value;
    static final int BUSY = ToxVars.TOX_USER_STATUS.TOX_USER_STATUS_BUSY.value;
    /** In the order My profile offers them. */
    static final int[] ALL = {ONLINE, AWAY, BUSY};

    /**
     * The status of this process. TRIFAGlobals.global_tox_self_status follows it once Tox may hear it (choose,
     * toxStarted): the hidden status spinner of MainActivity sets Tox from that one when it shows.
     */
    private static volatile int status = ONLINE;
    /** Sound while Busy: off at first, as on the desktop. */
    private static volatile boolean busySound = false;
    private static volatile boolean loaded = false;

    private OwnStatus()
    {
    }

    /** A status Tox knows, Online for anything else. */
    static int of(final int value)
    {
        return (value == AWAY || value == BUSY) ? value : ONLINE;
    }

    /** What the preferences keep: the status of this process and the switch. */
    static void load(final SharedPreferences prefs)
    {
        status = of(prefs.getInt(PREF_STATUS, ONLINE));
        busySound = prefs.getBoolean(PREF_BUSY_SOUND, false);
        loaded = true;
    }

    /** Read once from the preferences of the app, for a sound decided before Tox started. */
    private static void loadOnce(final Context context)
    {
        if (!loaded && context != null)
        {
            load(PreferenceManager.getDefaultSharedPreferences(context));
        }
    }

    static int chosen()
    {
        return status;
    }

    /** Busy, with Sound while Busy off: a message comes without its sound (SoundPolicy, rule of NOT-09). */
    static boolean silencesMessages(final Context context)
    {
        loadOnce(context);
        return chosen() == BUSY && !busySound;
    }

    static boolean busySound(final Context context)
    {
        loadOnce(context);
        return busySound;
    }

    /** The status picked on My profile: kept, and given to Tox now if it is up, else when it starts. */
    static void choose(final SharedPreferences prefs, final int value)
    {
        final int kept = keep(prefs, value);
        TRIFAGlobals.global_tox_self_status = kept;
        if (TrifaToxService.is_tox_started)
        {
            give(kept);
        }
    }

    /** Kept on this device and for this process; the status kept. */
    static int keep(final SharedPreferences prefs, final int value)
    {
        status = of(value);
        prefs.edit().putInt(PREF_STATUS, status).apply();
        loaded = true;
        return status;
    }

    static void setBusySound(final SharedPreferences prefs, final boolean on)
    {
        prefs.edit().putBoolean(PREF_BUSY_SOUND, on).apply();
        busySound = on;
    }

    /** Tox is up (TrifaToxService): the status kept on this device goes to it. */
    static void toxStarted(final Context context)
    {
        loadOnce(context);
        TRIFAGlobals.global_tox_self_status = status;
        give(status);
    }

    /** The words of a status on My profile. */
    static int words(final int value)
    {
        final int known = of(value);
        if (known == AWAY)
        {
            return R.string.air_you_own_status_away;
        }
        if (known == BUSY)
        {
            return R.string.air_you_own_status_busy;
        }
        return R.string.air_you_own_status_online;
    }

    private static void give(final int value)
    {
        try
        {
            MainActivity.tox_self_set_status(value);
        }
        catch (Throwable e)
        {
            Log.i(TAG, "give:EE:" + e.getMessage());
        }
    }
}
