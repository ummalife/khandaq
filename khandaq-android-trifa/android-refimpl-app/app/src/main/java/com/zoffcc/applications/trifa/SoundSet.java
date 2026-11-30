package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * KHANDAQ (sounds v2, 30.11): the sound sets a person picks from (docs/SOUNDS.md, rule 9 and "Sound sets"). Each set
 * gives the three chat sounds, message_in, message_out and notification; the call sounds are the same in every set.
 * A set id is lowercase letters, names the files and is what the app stores, per device, under KEY. Drops is the
 * default, and an id this version does not know (one a newer version added) counts as Drops.
 *
 * <p>Read wherever the app runs, as ChatSoundPreference is: MainApplication loads it before any activity or service and
 * follows every change.
 */
final class SoundSet
{
    static final String DROPS = "drops";
    static final String CLICKS = "clicks";
    static final String WOOD = "wood";
    static final String PAPER = "paper";
    static final String BUBBLES = "bubbles";

    /** Every set, in the order of the list. */
    static final List<String> ALL = Collections.unmodifiableList(Arrays.asList(DROPS, CLICKS, WOOD, PAPER, BUBBLES));

    static final String DEFAULT = DROPS;

    /** The key of the chosen set among the app's preferences. */
    static final String KEY = "khandaq_sound_set";

    /** The set chosen on this device. */
    static volatile String chosen = DEFAULT;

    private SoundSet()
    {
    }

    /** Whether this version has the set. */
    static boolean known(final String id)
    {
        return (id != null) && ALL.contains(id);
    }

    /** The set an id stands for: itself when known, Drops otherwise (empty and null included). */
    static String of(final String id)
    {
        return known(id) ? id : DROPS;
    }

    /**
     * The name of the file of a chat sound (message_in, message_out or notification) of a set in res/raw, null for any
     * other sound. Drops keeps the names version 1 shipped (khandaq_message_in), which the channels made then still
     * name; the other sets are khandaq_set_sound.
     */
    static String rawName(final String set, final SoundPolicy.Sound sound)
    {
        final String base;
        switch (sound)
        {
            case MESSAGE_IN:
                base = "message_in";
                break;
            case MESSAGE_OUT:
                base = "message_out";
                break;
            case NOTIFICATION:
                base = "notification";
                break;
            default:
                return null;
        }
        final String id = of(set);
        return DROPS.equals(id) ? "khandaq_" + base : "khandaq_" + id + "_" + base;
    }

    // ---- the choice of this device ----

    /** Reads the chosen set; a value that cannot be read counts as the default. */
    static void load(final SharedPreferences settings)
    {
        try
        {
            chosen = of(settings.getString(KEY, DEFAULT));
        }
        catch (Exception e)
        {
            chosen = DEFAULT;
        }
    }

    /** True for the key of the set, and for null: the preferences were cleared (Android 11 and later). */
    static boolean concerns(final String key)
    {
        return (key == null) || KEY.equals(key);
    }

    /** A set was picked: it counts at once and is kept. */
    static void choose(final SharedPreferences settings, final String id)
    {
        final String set = of(id);
        chosen = set;
        settings.edit().putString(KEY, set).apply();
    }
}
