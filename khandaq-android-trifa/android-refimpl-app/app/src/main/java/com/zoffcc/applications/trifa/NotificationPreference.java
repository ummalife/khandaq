package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (task 19C, NOT-02, NOT-05; task 18, A6): the switches and the level of Settings > Notifications that decide whether a message
 * notifies at all, whether it shows its text and whether it rings. MainActivity keeps them in statics that the
 * notifications read; MainApplication loads them again on every change of their keys, so a switch turned in
 * Settings counts for the next notification, not only once the main screen comes back.
 */
final class NotificationPreference
{
    /** Notify about new messages. */
    static final String KEY_NOTIFY = "notifications_new_message";
    /**
     * Show message text, of the builds before the notification levels: still read, so that a phone without a level
     * gets the one it maps to (NotifyLevel.ofShowText, DESIGN-spaces.md 9.2).
     */
    static final String KEY_SHOW_TEXT = "notification_show_content";
    /** KHANDAQ (task 18, A6): Notification content, a level of {@link NotifyLevel} by its number. */
    static final String KEY_LEVEL = "notification_level";
    /** Sound: a notification rings; off, it comes silently. */
    static final String KEY_SOUND = "notifications_new_message_sound";
    /** All three are on for a new install. */
    static final boolean DEFAULT = true;

    private NotificationPreference()
    {
    }

    /** Reads the three switches into the statics the notifications read; a value that cannot be read is on. */
    static void load(final SharedPreferences settings)
    {
        MainActivity.PREF__notification = read(settings, KEY_NOTIFY);
        MainActivity.PREF__notification_level = level(settings);
        MainActivity.PREF__notification_sound = read(settings, KEY_SOUND);
        // KHANDAQ (parity GRP-08): Only when someone mentions you, off by default.
        GroupAttention.mentionsOnly = (settings != null)
                                      && readOr(settings, GroupAttention.PREF_MENTIONS_ONLY, false);
    }

    /** True for a key of the three, and for null: the preferences were cleared (Android 11 and later). */
    static boolean concerns(final String key)
    {
        return (key == null) || KEY_NOTIFY.equals(key) || KEY_SHOW_TEXT.equals(key) || KEY_SOUND.equals(key)
               || KEY_LEVEL.equals(key) || GroupAttention.PREF_MENTIONS_ONLY.equals(key);
    }

    /** A switch was turned in Settings: it is kept, and counts at once in this process. */
    static void set(final SharedPreferences settings, final String key, final boolean value)
    {
        settings.edit().putBoolean(key, value).apply();
        load(settings);
    }

    /** The level kept, or, before one was picked, the one Show message text maps to; Normal when unreadable. */
    static int level(final SharedPreferences settings)
    {
        try
        {
            if (settings.contains(KEY_LEVEL))
            {
                return NotifyLevel.of(settings.getInt(KEY_LEVEL, NotifyLevel.NORMAL));
            }
        }
        catch (Exception e)
        {
            return NotifyLevel.NORMAL;
        }
        return NotifyLevel.ofShowText(read(settings, KEY_SHOW_TEXT));
    }

    /** A level picked in Settings: it is kept, and counts at once in this process. */
    static void setLevel(final SharedPreferences settings, final int level)
    {
        settings.edit().putInt(KEY_LEVEL, NotifyLevel.of(level)).apply();
        load(settings);
    }

    /** Notify about new messages on and the level not Off: a band or a notification may show. */
    static boolean notificationsOn()
    {
        return MainActivity.PREF__notification && (MainActivity.PREF__notification_level != NotifyLevel.OFF);
    }

    private static boolean read(final SharedPreferences settings, final String key)
    {
        return readOr(settings, key, DEFAULT);
    }

    /** A switch kept under {@code key}, {@code fallback} when it is not there or cannot be read. */
    static boolean readOr(final SharedPreferences settings, final String key, final boolean fallback)
    {
        try
        {
            return settings.getBoolean(key, fallback);
        }
        catch (Exception e)
        {
            return fallback;
        }
    }
}
