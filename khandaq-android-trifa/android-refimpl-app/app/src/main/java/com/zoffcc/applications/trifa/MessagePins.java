package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (wave 1, 30.11.2026): the pinned messages of a chat, on this device only (as iOS keeps them; the person on
 * the other side does not learn of them). Stored by the chat's key, "f:" + the person's public key or "g:" + the
 * group's id, as the row ids of the messages. A message that is no longer there (deleted here or by its author) takes
 * its pin with it the next time the chat asks ({@link #resolve}).
 * <p>
 * KHANDAQ (inbox #110, 04.12.2026): several in a chat, as in Telegram (design/DESIGN.md, "Pinned messages"): Pin adds
 * the message after the others, up to {@link #MOST}; Unpin takes only that one away. The list, in the order the pins
 * were made, is a string under {@link #listKey}. An earlier version of the app reads one pin, the {@code long} under
 * the chat's key: that slot keeps the latest pin, and goes with the last one. A pin found there that the list does not
 * hold (made by an earlier version after a downgrade) joins the list as the latest.
 */
final class MessagePins
{
    static final String PREFS_NAME = "message_pins";
    static final long NONE = -1L;
    /** The pins a chat keeps: the next one takes the place of the one made earliest. */
    static final int MOST = 100;

    /** Whether the message with this row id is still in the chat. */
    interface Exists
    {
        /** @throws NotRead when its read did not go through: nothing is known of the message. */
        boolean exists(long id) throws NotRead;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): a read of a pinned message that did not go through (toListOrFail of Message
     * or GroupMessage), which sorm's toList gave as no row: nothing is known of the message, and it is not a message
     * that is gone.
     */
    static final class NotRead extends Exception
    {
        NotRead(final Throwable cause)
        {
            super(cause);
        }
    }

    private MessagePins()
    {
    }

    /** The key of the conversation with one person; null for no key. */
    static String directKey(final String publicKey)
    {
        final String key = publicKey == null ? "" : publicKey.trim();
        return key.isEmpty() ? null : "f:" + key.toUpperCase(Locale.ROOT);
    }

    /** The key of a group; null for no id. */
    static String groupKey(final String groupId)
    {
        final String id = groupId == null ? "" : groupId.trim();
        return id.isEmpty() ? null : "g:" + id.toLowerCase(Locale.ROOT);
    }

    /** Where the list of a chat's pins is kept: beside the slot of one pin, never a chat's key itself. */
    static String listKey(final String chatKey)
    {
        return "list:" + chatKey;
    }

    /** The row ids of the chat's pinned messages, in the order they were made: the earliest first. */
    static List<Long> pinnedIds(final SharedPreferences prefs, final String chatKey)
    {
        if (chatKey == null)
        {
            return Collections.emptyList();
        }
        final List<Long> ids = parse(prefs.getString(listKey(chatKey), null));
        final long slot = slot(prefs, chatKey);
        if (slot != NONE && !ids.contains(slot))
        {
            ids.add(slot);
        }
        return ids;
    }

    /** The row id of the chat's latest pin, {@link #NONE} when it has none. */
    static long pinnedId(final SharedPreferences prefs, final String chatKey)
    {
        final List<Long> ids = pinnedIds(prefs, chatKey);
        return ids.isEmpty() ? NONE : ids.get(ids.size() - 1);
    }

    static boolean isPinned(final SharedPreferences prefs, final String chatKey, final long id)
    {
        return id > 0L && pinnedIds(prefs, chatKey).contains(id);
    }

    /** Pins the message after the others; a message pinned already stays where it is. */
    static void pin(final SharedPreferences prefs, final String chatKey, final long id)
    {
        if (chatKey == null || id <= 0L)
        {
            return;
        }
        final List<Long> ids = pinnedIds(prefs, chatKey);
        if (ids.contains(id))
        {
            return;
        }
        ids.add(id);
        while (ids.size() > MOST)
        {
            ids.remove(0);
        }
        store(prefs, chatKey, ids);
    }

    /** Takes the pin of this message away, and only it. */
    static void unpin(final SharedPreferences prefs, final String chatKey, final long id)
    {
        if (chatKey == null)
        {
            return;
        }
        final List<Long> ids = pinnedIds(prefs, chatKey);
        if (ids.remove(id))
        {
            store(prefs, chatKey, ids);
        }
    }

    /**
     * The chat's pins whose messages are still there; the pins of the ones gone are taken away. KHANDAQ
     * (docs/KEEP-HISTORY.md, H1): a message whose read did not go through ({@link NotRead}) is not known to be gone:
     * its pin stays, and it is not among those returned until it reads.
     */
    static List<Long> resolve(final SharedPreferences prefs, final String chatKey, final Exists exists)
    {
        final List<Long> ids = pinnedIds(prefs, chatKey);
        if (ids.isEmpty())
        {
            return ids;
        }
        final List<Long> kept = new ArrayList<>(ids.size());
        final List<Long> stay = new ArrayList<>(ids.size());
        for (final long id : ids)
        {
            try
            {
                if (exists.exists(id))
                {
                    kept.add(id);
                    stay.add(id);
                }
            }
            catch (NotRead e)
            {
                stay.add(id);
            }
        }
        if (stay.size() != ids.size())
        {
            store(prefs, chatKey, stay);
        }
        return kept;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1): whether {@code key} of this file holds a pin, the slot of a chat or its list;
     * the places of ChatResumeStore and the other keys of the file hold none.
     */
    static boolean isPinKey(final String key)
    {
        return key.startsWith("f:") || key.startsWith("g:") || key.startsWith("list:");
    }

    /**
     * Every chat went (a profile restored or imported over this one): every pin goes, since the row ids it names now
     * belong to other messages. The places of ChatResumeStore, in the same file, are its own to clear.
     */
    static void everythingGone(final SharedPreferences prefs)
    {
        final SharedPreferences.Editor edit = prefs.edit();
        boolean changed = false;
        for (final String key : prefs.getAll().keySet())
        {
            if (isPinKey(key))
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

    static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** The one pin an earlier version kept, {@link #NONE} for none or a damaged value. */
    private static long slot(final SharedPreferences prefs, final String chatKey)
    {
        try
        {
            final long id = prefs.getLong(chatKey, NONE);
            return id > 0L ? id : NONE;
        }
        catch (ClassCastException e)
        {
            return NONE;
        }
    }

    /** The list and, for an earlier version, the latest pin in the slot; nothing for a chat with none. */
    private static void store(final SharedPreferences prefs, final String chatKey, final List<Long> ids)
    {
        final SharedPreferences.Editor edit = prefs.edit();
        if (ids.isEmpty())
        {
            edit.remove(listKey(chatKey)).remove(chatKey);
        }
        else
        {
            final StringBuilder list = new StringBuilder();
            for (final long id : ids)
            {
                if (list.length() > 0)
                {
                    list.append(',');
                }
                list.append(id);
            }
            edit.putString(listKey(chatKey), list.toString()).putLong(chatKey, ids.get(ids.size() - 1));
        }
        edit.apply();
    }

    /** The ids of a stored list; a damaged or repeated one is left out. */
    private static List<Long> parse(final String list)
    {
        final List<Long> ids = new ArrayList<>();
        if (list == null || list.isEmpty())
        {
            return ids;
        }
        for (final String part : list.split(","))
        {
            try
            {
                final long id = Long.parseLong(part.trim());
                if (id > 0L && !ids.contains(id))
                {
                    ids.add(id);
                }
            }
            catch (NumberFormatException ignored)
            {
                // a damaged entry is no pin
            }
        }
        return ids;
    }
}
