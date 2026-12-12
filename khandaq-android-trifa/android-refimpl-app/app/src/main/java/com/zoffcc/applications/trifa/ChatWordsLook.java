package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

/**
 * KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, MSG-32): the two choices of Settings > Chats about how the words of a
 * message look: Text formatting (Off, Keep the marks, Hide the marks; Keep the marks by default) and Colored names in
 * groups (on by default). Stored on this device in the app's preferences, never sent. A new choice moves
 * {@link #generation()}, which a conversation compares when it comes back to draw every message anew.
 */
final class ChatWordsLook
{
    static final String PREF_TEXT_FORMATTING = "text_formatting";
    static final String PREF_COLORED_NAMES = "colored_names_in_groups";

    private static volatile int textFormatting = TextFormat.KEEP;
    private static volatile boolean coloredNames = true;
    private static volatile int generation = 0;

    private ChatWordsLook()
    {
    }

    /** Reads both choices, at a start and when the profile's preferences are read again. */
    static void read(final SharedPreferences prefs)
    {
        if (prefs == null)
        {
            return;
        }
        final int mode = clamp(prefs.getInt(PREF_TEXT_FORMATTING, TextFormat.KEEP));
        final boolean colored = prefs.getBoolean(PREF_COLORED_NAMES, true);
        if (mode != textFormatting || colored != coloredNames)
        {
            textFormatting = mode;
            coloredNames = colored;
            generation++;
        }
    }

    /** Off, Keep the marks or Hide the marks (TextFormat.OFF, KEEP, HIDE). */
    static int textFormatting()
    {
        return textFormatting;
    }

    static boolean coloredNamesInGroups()
    {
        return coloredNames;
    }

    /** Moves with every new choice of either. */
    static int generation()
    {
        return generation;
    }

    static void setTextFormatting(final SharedPreferences prefs, final int mode)
    {
        final int clamped = clamp(mode);
        prefs.edit().putInt(PREF_TEXT_FORMATTING, clamped).apply();
        if (clamped != textFormatting)
        {
            textFormatting = clamped;
            generation++;
        }
    }

    static void setColoredNamesInGroups(final SharedPreferences prefs, final boolean on)
    {
        prefs.edit().putBoolean(PREF_COLORED_NAMES, on).apply();
        if (on != coloredNames)
        {
            coloredNames = on;
            generation++;
        }
    }

    /** A stored value out of 0 to 2 is the default. */
    static int clamp(final int mode)
    {
        return mode < TextFormat.OFF || mode > TextFormat.HIDE ? TextFormat.KEEP : mode;
    }
}
