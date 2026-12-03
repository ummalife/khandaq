package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (task 19C, NOT-02, NOT-05): the three switches of Settings > Notifications that decide whether a message
 * notifies at all, whether it shows its text and whether it rings. MainActivity keeps them in statics that the
 * notifications read; MainApplication loads them again on every change of their keys, so a switch turned in
 * Settings counts for the next notification, not only once the main screen comes back.
 */
final class NotificationPreference
{
    /** Notify about new messages. */
    static final String KEY_NOTIFY = "notifications_new_message";
    /** Show message text: the sender and the words, on the lock screen too. */
    static final String KEY_SHOW_TEXT = "notification_show_content";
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
        MainActivity.PREF__notification_show_content = read(settings, KEY_SHOW_TEXT);
        MainActivity.PREF__notification_sound = read(settings, KEY_SOUND);
    }

    /** True for a key of the three, and for null: the preferences were cleared (Android 11 and later). */
    static boolean concerns(final String key)
    {
        return (key == null) || KEY_NOTIFY.equals(key) || KEY_SHOW_TEXT.equals(key) || KEY_SOUND.equals(key);
    }

    /** A switch was turned in Settings: it is kept, and counts at once in this process. */
    static void set(final SharedPreferences settings, final String key, final boolean value)
    {
        settings.edit().putBoolean(key, value).apply();
        load(settings);
    }

    private static boolean read(final SharedPreferences settings, final String key)
    {
        try
        {
            return settings.getBoolean(key, DEFAULT);
        }
        catch (Exception e)
        {
            return DEFAULT;
        }
    }
}
