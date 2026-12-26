package com.zoffcc.applications.trifa;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 9.4): a call to the second space while it is open, by its notification
 * level. Off: it does not ring, no call screen and no notification, and it stays a missed call in the space's log once
 * the caller gives up. No text and Normal: the call screen and its notification name who calls, as in the main space.
 * No sender name: "Incoming call", without the name or the avatar. KHANDAQ (SEC-05): the main space rings at every
 * level; at No sender name, and at Off, which never shows more, its call's notification names nobody, nor does the
 * call screen of a call that came in while it stands over a lock, the phone's or the app's. Past the lock the screen
 * names the caller as before, and our own call names who we call as before. KHANDAQ (SEC-05, A4): the notification
 * of a call under way names nobody, nor shows a photo, where the level keeps the person to the call: in the main space
 * a call that came in at No sender name and at Off; in the second space at those levels any call, ours too, and a
 * group's. KHANDAQ (S2): so does the call screen of the second space, over a lock or not; it calls the person of our
 * own call "Khandaq", as that notification does, and who calls us "Incoming call".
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

    /** Whether the call's notification keeps who calls to itself in the second space: at No sender name. */
    static boolean hidesCaller(@NonNull final Context context)
    {
        return Spaces.secondLive()
               && level(PreferenceManager.getDefaultSharedPreferences(context)) == NotifyLevel.NO_SENDER;
    }

    /**
     * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.4): whether the call's notification keeps who calls to itself: in the
     * second space at No sender name (hidesCaller); in the main space at No sender name and at Off.
     */
    static boolean notificationHidesCaller(@NonNull final Context context)
    {
        if (Spaces.secondLive())
        {
            return hidesCaller(context);
        }
        return levelKeepsPerson(context);
    }

    /**
     * KHANDAQ (SEC-05; S2; docs/DESIGN-spaces.md 9.4): whether the call screen keeps the person of the call to itself,
     * {@code overLock} whether it stands over a lock (overLock): in the second space any call, ours too, at No sender
     * name and at Off, which never shows more, over a lock or not, as the notification of a call under way
     * (ongoingHidesPerson); in the main space at those levels a call that came in (HelperCall.callCameIn), over a
     * lock only. The screen's word for the person kept to it is screenWord.
     */
    static boolean screenHidesCaller(@NonNull final Context context, final boolean overLock)
    {
        if (Spaces.secondLive())
        {
            return levelKeepsPerson(context);
        }
        return overLock && HelperCall.callCameIn() && levelKeepsPerson(context);
    }

    /**
     * KHANDAQ (S2; docs/DESIGN-spaces.md 9.4): the call screen's word for a person the level keeps to the call
     * (screenHidesCaller), {@code cameIn} whether the call came in (HelperCall.callCameIn): "Incoming call" for theirs,
     * the app's name for ours, as the notification of a call under way says it.
     */
    @StringRes
    static int screenWord(final boolean cameIn)
    {
        return cameIn ? R.string.notification_incoming_call_title : R.string.notification_app_title;
    }

    /**
     * KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.4): whether the notification of a call under way keeps the person,
     * or the group of a group call, to the call, its photo too; {@code cameIn} whether the call came in
     * (HelperCall.callCameIn), never a group's. In the second space its level keeps who calls us and who we call to
     * the call alike, and the group: at No sender name, and at Off, which never shows more. In the main space a call
     * that came in, at those levels, as the call's notification (notificationHidesCaller); our own call and a group's
     * name who they are at every level.
     */
    static boolean ongoingHidesPerson(@NonNull final Context context, final boolean cameIn)
    {
        if (Spaces.secondLive())
        {
            return levelKeepsPerson(context);
        }
        return cameIn && levelKeepsPerson(context);
    }

    /**
     * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.4): whether the call screen stands over a lock: the phone's lock
     * screen, or the app's lock, its PIN asked or owed (AppLockHelper.isLockDue).
     */
    static boolean overLock(@NonNull final Context context)
    {
        final KeyguardManager keyguard = context.getSystemService(KeyguardManager.class);
        return ((keyguard != null) && keyguard.isKeyguardLocked()) || AppLockHelper.isLockDue(context);
    }

    /** The space's level at No sender name, or at Off, which never shows more than No sender name. */
    private static boolean levelKeepsPerson(@NonNull final Context context)
    {
        final int level = level(PreferenceManager.getDefaultSharedPreferences(context));
        return (level == NotifyLevel.NO_SENDER) || (level == NotifyLevel.OFF);
    }
}
