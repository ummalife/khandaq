package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.util.Log;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * KHANDAQ (sounds v2, 30.11): the vibration of message notifications (docs/SOUNDS.md, rule 12): "always" (the default,
 * as the channels vibrated before), "silent" (only while the ringer is set to vibrate; fully silent, Android itself
 * does not vibrate) or "never", kept under khandaq_vibration. On the first start it takes the old boolean
 * notifications_new_message_vibrate (false gives never, true or none gives always), which is still written beside it
 * for older code and a downgrade.
 */
final class KhandaqVibration
{
    private static final String TAG = "trifa.Vibration";

    static final String KEY = "khandaq_vibration";
    static final String OLD_KEY = "notifications_new_message_vibrate";

    static final String ALWAYS = "always";
    static final String SILENT = "silent";
    static final String NEVER = "never";
    static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(ALWAYS, SILENT, NEVER));

    /** The setting now; MainApplication loads it at start and follows its changes. */
    static volatile String setting = ALWAYS;

    private KhandaqVibration()
    {
    }

    /** A kept value as the rule reads it: an unknown one is Always. */
    static String of(@Nullable final String value)
    {
        return ALL.contains(value) ? value : ALWAYS;
    }

    /**
     * Reads the setting; on the first start of version 2 it is made once from the old boolean and kept. The old
     * switch of the running app follows it.
     */
    static String load(final SharedPreferences prefs)
    {
        String value;
        try
        {
            value = prefs.getString(KEY, null);
            if (value == null)
            {
                value = prefs.getBoolean(OLD_KEY, true) ? ALWAYS : NEVER;
                prefs.edit().putString(KEY, value).apply();
            }
        }
        catch (ClassCastException e)
        {
            Log.i(TAG, "load: a kept value of another type");
            value = ALWAYS;
        }
        setting = of(value);
        MainActivity.PREF__notification_vibrate = !NEVER.equals(setting);
        return setting;
    }

    /** The person's choice: kept with the old boolean beside it, before the channels follow it. */
    static void choose(final SharedPreferences prefs, final String value)
    {
        final String chosen = of(value);
        prefs.edit().putString(KEY, chosen).putBoolean(OLD_KEY, !NEVER.equals(chosen)).commit();
        setting = chosen;
        MainActivity.PREF__notification_vibrate = !NEVER.equals(chosen);
    }

    /** True for the key of the setting, and for null: the preferences were cleared (Android 11 and later). */
    static boolean concerns(@Nullable final String key)
    {
        return (key == null) || KEY.equals(key);
    }

    /** Rule 12: whether a notification vibrates with this ringer mode (AudioManager.RINGER_MODE_*). */
    static boolean vibrates(final String setting, final int ringerMode)
    {
        switch (of(setting))
        {
            case NEVER:
                return false;
            case SILENT:
                return ringerMode == AudioManager.RINGER_MODE_VIBRATE;
            default:
                return true;
        }
    }

    /** Rule 13: the channel variants the setting posts with; both for Only in silent mode, picked per notification. */
    static EnumSet<SoundPolicy.Variant> variants(final String setting)
    {
        switch (of(setting))
        {
            case NEVER:
                return EnumSet.of(SoundPolicy.Variant.STILL);
            case SILENT:
                return EnumSet.of(SoundPolicy.Variant.VIBRATE, SoundPolicy.Variant.STILL);
            default:
                return EnumSet.of(SoundPolicy.Variant.VIBRATE);
        }
    }

    /** The phone's ringer mode; normal when it cannot be read. */
    static int ringerMode(@Nullable final Context context)
    {
        try
        {
            final AudioManager audio = (context == null) ? null : (AudioManager) context.getSystemService(
                    Context.AUDIO_SERVICE);
            return (audio == null) ? AudioManager.RINGER_MODE_NORMAL : audio.getRingerMode();
        }
        catch (Exception e)
        {
            return AudioManager.RINGER_MODE_NORMAL;
        }
    }

    /** Whether a notification posted now vibrates, by the setting and the ringer mode of this moment. */
    static boolean vibratesNow(@Nullable final Context context)
    {
        return vibrates(setting, ringerMode(context));
    }
}
