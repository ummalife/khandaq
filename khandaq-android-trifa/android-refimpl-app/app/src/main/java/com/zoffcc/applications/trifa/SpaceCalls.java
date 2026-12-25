package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 9.4): a call to the second space while it is open, by its notification
 * level. Off: it does not ring, no call screen and no notification, and it stays a missed call in the space's log once
 * the caller gives up. No text and Normal: the call screen and its notification name who calls, as in the main space.
 * No sender name: "Incoming call", without the name or the avatar. The main space's calls are as they were.
 */
final class SpaceCalls
{
    private SpaceCalls()
    {
    }

    /** The space's level, from its own settings (its notifications switched off count as Off). */
    static int level(@NonNull final SharedPreferences settings)
    {
        if (!settings.getBoolean(NotificationPreference.KEY_NOTIFY, true))
        {
            return NotifyLevel.OFF;
        }
        return NotificationPreference.level(settings);
    }

    /** Whether a call that comes now rings: always in the main space; in the second space not at Off. */
    static boolean rings(@NonNull final Context context)
    {
        return !Spaces.secondLive() || level(PreferenceManager.getDefaultSharedPreferences(context)) != NotifyLevel.OFF;
    }

    /** Whether the call screen and its notification keep who calls to themselves: the second space at No sender name. */
    static boolean hidesCaller(@NonNull final Context context)
    {
        return Spaces.secondLive()
               && level(PreferenceManager.getDefaultSharedPreferences(context)) == NotifyLevel.NO_SENDER;
    }

    /** Whether the call's notification keeps who calls to itself. */
    static boolean notificationHidesCaller(@NonNull final Context context)
    {
        return hidesCaller(context);
    }

    /** Whether the call screen keeps who calls to itself, {@code overLock} whether it stands over a lock. */
    static boolean screenHidesCaller(@NonNull final Context context, final boolean overLock)
    {
        return hidesCaller(context);
    }

    /** Whether the call screen stands over a lock. */
    static boolean overLock(@NonNull final Context context)
    {
        return false;
    }
}
