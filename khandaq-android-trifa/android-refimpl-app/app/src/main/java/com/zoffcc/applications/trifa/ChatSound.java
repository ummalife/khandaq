package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (sounds v2, 30.11): a chat's own sound (docs/SOUNDS.md, rules 10 and 12), kept with the chat on this device
 * only, as a string: "" Default (the global set), a set id, "none" No sound (the same as "Turn off sound"), or
 * "vibrate" Vibrate only. Anything else reads as Default.
 */
final class ChatSound
{
    static final String DEFAULT = "";
    static final String NONE = "none";
    static final String VIBRATE = "vibrate";

    private ChatSound()
    {
    }

    /** The kept value as the rules read it: an unknown or missing one is Default. */
    static String of(@Nullable final String stored)
    {
        if ((stored == null) || stored.isEmpty())
        {
            return DEFAULT;
        }
        if (NONE.equals(stored) || VIBRATE.equals(stored) || SoundSet.known(stored))
        {
            return stored;
        }
        return DEFAULT;
    }

    /** The chat's own set, null when it follows the global one or has no sound. */
    @Nullable
    static String ownSet(@Nullable final String chatSound)
    {
        final String value = of(chatSound);
        return SoundSet.known(value) ? value : null;
    }

    /** No sound in the chat: "none" and "vibrate" (rules 10 and 12). */
    static boolean soundOff(@Nullable final String chatSound)
    {
        final String value = of(chatSound);
        return NONE.equals(value) || VIBRATE.equals(value);
    }

    /** The set whose notification the chat plays: its own, or the global one. */
    static String notificationSet(@Nullable final String chatSound, final String globalSet)
    {
        final String own = ownSet(chatSound);
        return (own != null) ? own : SoundSet.of(globalSet);
    }
}
