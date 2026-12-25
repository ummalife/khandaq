package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * KHANDAQ (inbox #123): the reading place each chat keeps on this device (docs/DESIGN-resume-position.md, section 7),
 * next to the pins (MessagePins.PREFS_NAME), by the keys of MessagePins ("f:" + the person's key, "g:" + the group's
 * id): the anchor's row id, its time and its offset in dp. The end keeps nothing. A chat that goes (its history
 * cleared, the contact deleted, the group left or deleted) takes its place along, and its log, closing after that, writes
 * none until the chat is opened again ({@link #opened}).
 */
final class ChatResumeStore
{
    private static final String PREFIX = "resume:";
    /** The chats gone in this run, whose log may still close after them. Guarded by itself. */
    private static final Set<String> GONE = new HashSet<>();

    private ChatResumeStore()
    {
    }

    /** Where a chat's place is kept: beside its pins, never a chat's key itself. */
    static String placeKey(final String chatKey)
    {
        return PREFIX + chatKey;
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the group's key of the key of a place of it (a topic, its
     * feed: the group's key, '#' and the place); any other key is its own. A group that goes takes its places along.
     */
    static String groupPart(final String chatKey)
    {
        final int at = chatKey.indexOf(ForumTopicPlace.SEPARATOR);
        return (chatKey.startsWith("g:") && (at >= 0)) ? chatKey.substring(0, at) : chatKey;
    }

    /** The place kept for the chat, {@link AirResume.Place#END} for none or a damaged value. */
    static AirResume.Place read(final SharedPreferences prefs, @Nullable final String chatKey)
    {
        if (chatKey == null)
        {
            return AirResume.Place.END;
        }
        final String value;
        try
        {
            value = prefs.getString(placeKey(chatKey), null);
        }
        catch (ClassCastException e)
        {
            return AirResume.Place.END;
        }
        if (value == null)
        {
            return AirResume.Place.END;
        }
        final String[] parts = value.split(",", -1);
        if (parts.length != 3)
        {
            return AirResume.Place.END;
        }
        try
        {
            final long id = Long.parseLong(parts[0]);
            final long time = Long.parseLong(parts[1]);
            final double offset = Double.parseDouble(parts[2]);
            if (id <= 0L || Double.isNaN(offset) || Double.isInfinite(offset))
            {
                return AirResume.Place.END;
            }
            return AirResume.Place.anchor(Long.toString(id), offset, time);
        }
        catch (NumberFormatException e)
        {
            return AirResume.Place.END;
        }
    }

    /**
     * The chat's place from now on, its anchor a row id and its offset in dp; the end forgets it. A chat gone in this
     * run writes nothing until it is opened again.
     */
    static void write(final SharedPreferences prefs, @Nullable final String chatKey, final AirResume.Place place)
    {
        if (chatKey == null)
        {
            return;
        }
        synchronized (GONE)
        {
            if (GONE.contains(chatKey) || GONE.contains(groupPart(chatKey)))
            {
                return;
            }
        }
        long id = 0L;
        if (!place.atEnd)
        {
            try
            {
                id = Long.parseLong(place.anchor);
            }
            catch (NumberFormatException e)
            {
                id = 0L;
            }
        }
        if (id <= 0L)
        {
            if (prefs.contains(placeKey(chatKey)))
            {
                prefs.edit().remove(placeKey(chatKey)).apply();
            }
            return;
        }
        final String value = id + "," + place.time + "," + String.format(Locale.ROOT, "%.1f", place.offset);
        if (!value.equals(prefs.getString(placeKey(chatKey), null)))
        {
            prefs.edit().putString(placeKey(chatKey), value).apply();
        }
    }

    /** The chat is open again: a place it leaves is kept. */
    static void opened(@Nullable final String chatKey)
    {
        if (chatKey == null)
        {
            return;
        }
        synchronized (GONE)
        {
            GONE.remove(chatKey);
            // KHANDAQ (GRP-16): a place of a group open again is its group open again.
            GONE.remove(groupPart(chatKey));
        }
    }

    /** The chat went (section 5): its place goes, and a log of it that closes after this writes none. */
    static void chatGone(final SharedPreferences prefs, @Nullable final String chatKey)
    {
        if (chatKey == null)
        {
            return;
        }
        synchronized (GONE)
        {
            GONE.add(chatKey);
        }
        if (prefs.contains(placeKey(chatKey)))
        {
            prefs.edit().remove(placeKey(chatKey)).apply();
        }
        if (chatKey.startsWith("g:") && chatKey.equals(groupPart(chatKey)))
        {
            // KHANDAQ (GRP-16): and the places of its topics and of its feed.
            final String places = placeKey(chatKey) + ForumTopicPlace.SEPARATOR;
            final SharedPreferences.Editor edit = prefs.edit();
            boolean changed = false;
            for (final String key : prefs.getAll().keySet())
            {
                if (key.startsWith(places))
                {
                    edit.remove(key);
                    changed = true;
                }
            }
            if (changed)
            {
                edit.apply();
            }
        }
    }

    /** chatGone with the preferences of the app, when the app has them. */
    static void chatGone(@Nullable final String chatKey)
    {
        final Context context = MainActivity.context_s;
        if (context != null)
        {
            chatGone(MessagePins.prefs(context), chatKey);
        }
    }

    /** everythingGone with the preferences of the app, when the app has them. */
    static void everythingGone()
    {
        final Context context = MainActivity.context_s;
        if (context != null)
        {
            everythingGone(MessagePins.prefs(context));
        }
    }

    /** Every chat went (a profile imported): every place goes. */
    static void everythingGone(final SharedPreferences prefs)
    {
        final SharedPreferences.Editor edit = prefs.edit();
        boolean changed = false;
        for (final String key : prefs.getAll().keySet())
        {
            if (key.startsWith(PREFIX))
            {
                edit.remove(key);
                changed = true;
            }
        }
        if (changed)
        {
            edit.apply();
        }
    }
}
