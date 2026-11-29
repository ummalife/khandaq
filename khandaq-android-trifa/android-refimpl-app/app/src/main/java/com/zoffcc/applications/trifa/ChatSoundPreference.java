package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (sounds, 29.11): the switch "Sounds in chat" in Settings > Notifications, on by default (docs/SOUNDS.md,
 * rule 7). It controls message_in and message_out only; the notification sound stays the phone's to set, in the
 * settings of the message channels.
 *
 * Read wherever the app runs, as PrivacyPreference is: MainApplication loads it before any activity or service and
 * follows every change.
 */
final class ChatSoundPreference
{
    static final String KEY = "pref_chat_sounds";
    static final boolean DEFAULT = true;

    /** Whether a message sent or received in the chat on screen plays its sound. */
    static volatile boolean on = DEFAULT;

    private ChatSoundPreference()
    {
    }

    /** Reads the switch; a value that cannot be read counts as the default. */
    static void load(final SharedPreferences settings)
    {
        try
        {
            on = settings.getBoolean(KEY, DEFAULT);
        }
        catch (Exception e)
        {
            on = DEFAULT;
        }
    }

    /** True for the key of the switch, and for null: the preferences were cleared (Android 11 and later). */
    static boolean concerns(final String key)
    {
        return (key == null) || KEY.equals(key);
    }

    /** The switch was turned: it counts at once and is kept. */
    static void set(final SharedPreferences settings, final boolean value)
    {
        on = value;
        settings.edit().putBoolean(KEY, value).apply();
    }
}
