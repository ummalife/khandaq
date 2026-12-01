package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

/**
 * KHANDAQ (wave 1, 30.11.2026): the pinned message of a chat, one per chat, on this device only (as iOS keeps it; the
 * person on the other side does not learn of it). Stored by the chat's key, "f:" + the person's public key or "g:" +
 * the group's id, as the row id of the message. A message that is no longer there (deleted here or by its author)
 * takes its pin with it the next time the chat asks ({@link #resolve}).
 */
final class MessagePins
{
    static final String PREFS_NAME = "message_pins";
    static final long NONE = -1L;

    /** Whether the message with this row id is still in the chat. */
    interface Exists
    {
        boolean exists(long id);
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

    /** The row id of the chat's pinned message, {@link #NONE} when it has none. */
    static long pinnedId(final SharedPreferences prefs, final String chatKey)
    {
        if (chatKey == null)
        {
            return NONE;
        }
        final long id = prefs.getLong(chatKey, NONE);
        return id > 0L ? id : NONE;
    }

    static boolean isPinned(final SharedPreferences prefs, final String chatKey, final long id)
    {
        return id > 0L && pinnedId(prefs, chatKey) == id;
    }

    /** Pins the message, in place of the one pinned before: a chat has one. */
    static void pin(final SharedPreferences prefs, final String chatKey, final long id)
    {
        if (chatKey == null || id <= 0L)
        {
            return;
        }
        prefs.edit().putLong(chatKey, id).apply();
    }

    static void unpin(final SharedPreferences prefs, final String chatKey)
    {
        if (chatKey != null && prefs.contains(chatKey))
        {
            prefs.edit().remove(chatKey).apply();
        }
    }

    /** The chat's pinned message if it is still there; a message that is gone is unpinned and NONE comes back. */
    static long resolve(final SharedPreferences prefs, final String chatKey, final Exists exists)
    {
        final long id = pinnedId(prefs, chatKey);
        if (id == NONE)
        {
            return NONE;
        }
        if (!exists.exists(id))
        {
            unpin(prefs, chatKey);
            return NONE;
        }
        return id;
    }

    static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
