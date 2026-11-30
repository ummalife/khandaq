package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.MenuItem;
import android.view.View;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * KHANDAQ (wave 1, 30.11.2026): the chats the person pinned to the top of the list, and whether Saved Messages stands
 * there with them. Stored on this device only, next to the stars of the Favorites filter (ChatFavoritesHelper, the
 * same preferences file and the same keys: "friend:" + public key, "group:" + group id, "conference:" + id).
 * <p>
 * The list is ordered, the chat pinned last first. At most {@link #LIMIT} chats are pinned; Saved Messages and
 * Khandaq Community stand among them without counting. Saved Messages is pinned until the person unpins it
 * ({@link #SAVED_UNPINNED}); Khandaq Community is pinned by the product (KhandaqCommunity.pinned) and offers no
 * Pin. A chat that is no longer there (deleted, left and removed) drops out at the next build of the list.
 */
final class ChatPins
{
    /** How many chats the person can pin, Saved Messages and Khandaq Community not counted. */
    static final int LIMIT = 5;

    /** The preferences file of the Favorites stars (ChatFavoritesHelper.PREFS_NAME). */
    static final String PREFS_NAME = "chat_favorites";
    /** The pinned chats' keys, newest first, one per line. */
    static final String PINNED = "pinned_chat_keys";
    /** True once the person unpinned Saved Messages; absent means pinned. */
    static final String SAVED_UNPINNED = "saved_unpinned";

    enum Toggle
    {
        PINNED,
        UNPINNED,
        /** Nothing changed: {@link #LIMIT} chats are pinned already. */
        LIMIT_REACHED,
        /** Nothing changed: the key names no chat that offers Pin. */
        REFUSED
    }

    private ChatPins()
    {
    }

    // ---- the rules, on any SharedPreferences (plain Java: the unit tests run them without Android) ----

    /** The pinned chats' keys, the one pinned last first. */
    static List<String> pinned(final SharedPreferences prefs)
    {
        final List<String> keys = new ArrayList<>();
        final String stored = prefs.getString(PINNED, null);
        if (stored == null)
        {
            return keys;
        }
        for (final String line : stored.split("\n"))
        {
            final String key = line.trim();
            if (!key.isEmpty() && !keys.contains(key))
            {
                keys.add(key);
            }
        }
        return keys;
    }

    static boolean isPinned(final SharedPreferences prefs, final String key)
    {
        return key != null && pinned(prefs).contains(key);
    }

    /**
     * Whether the row of {@code key} offers Pin and Unpin: a contact, a group or a conference by its key. Khandaq
     * Community does not: the product pins it, and leaving the group is how it goes.
     */
    static boolean offersPin(final String key)
    {
        if (key == null || key.isEmpty())
        {
            return false;
        }
        final String community = ChatFavoritesHelper.groupKey(KhandaqCommunity.CHAT_ID);
        return !key.equals(community)
               && (key.startsWith("friend:") || key.startsWith("group:") || key.startsWith("conference:"));
    }

    /** Pins {@code key} on top of the others, or unpins it when it is pinned. */
    static Toggle toggle(final SharedPreferences prefs, final String key)
    {
        if (!offersPin(key))
        {
            return Toggle.REFUSED;
        }
        final List<String> keys = pinned(prefs);
        if (keys.remove(key))
        {
            store(prefs, keys);
            return Toggle.UNPINNED;
        }
        if (keys.size() >= LIMIT)
        {
            return Toggle.LIMIT_REACHED;
        }
        keys.add(0, key);
        store(prefs, keys);
        return Toggle.PINNED;
    }

    /**
     * Where a pinned chat stands among the pinned chats, 1 for the one pinned last; {@link AirModel.Entry#PIN_NONE}
     * when it is not pinned.
     */
    static int rank(final List<String> pinned, final String key)
    {
        final int index = key == null ? -1 : pinned.indexOf(key);
        return index < 0 ? AirModel.Entry.PIN_NONE : index + 1;
    }

    /** Drops the keys of chats that are no longer there; true when one went. */
    static boolean retain(final SharedPreferences prefs, final Set<String> existing)
    {
        final List<String> keys = pinned(prefs);
        final List<String> kept = new ArrayList<>(keys.size());
        for (final String key : keys)
        {
            if (existing.contains(key))
            {
                kept.add(key);
            }
        }
        if (kept.size() == keys.size())
        {
            return false;
        }
        store(prefs, kept);
        return true;
    }

    static boolean savedPinned(final SharedPreferences prefs)
    {
        return !prefs.getBoolean(SAVED_UNPINNED, false);
    }

    static void setSavedPinned(final SharedPreferences prefs, final boolean pinned)
    {
        final SharedPreferences.Editor editor = prefs.edit();
        if (pinned)
        {
            editor.remove(SAVED_UNPINNED);
        }
        else
        {
            editor.putBoolean(SAVED_UNPINNED, true);
        }
        editor.apply();
    }

    private static void store(final SharedPreferences prefs, final List<String> keys)
    {
        final SharedPreferences.Editor editor = prefs.edit();
        if (keys.isEmpty())
        {
            editor.remove(PINNED);
        }
        else
        {
            final StringBuilder joined = new StringBuilder();
            for (final String key : keys)
            {
                if (joined.length() > 0)
                {
                    joined.append('\n');
                }
                joined.append(key);
            }
            editor.putString(PINNED, joined.toString());
        }
        editor.apply();
    }

    // ---- the app ----

    static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** The pinned chats' keys of the app, newest first; none without a context. */
    static List<String> pinned(final Context context)
    {
        return context == null ? Collections.<String>emptyList() : pinned(prefs(context));
    }

    /** Pin or Unpin in the menu of a row: shown only where the row offers it, named by the state. */
    static void bindMenuItem(final MenuItem item, final Context context, final String key)
    {
        if (item == null)
        {
            return;
        }
        final boolean offered = context != null && offersPin(key);
        item.setVisible(offered);
        if (offered)
        {
            item.setTitle(isPinned(prefs(context), key) ? R.string.air_chat_unpin : R.string.air_chat_pin);
        }
    }

    /** Pin or Unpin picked in the menu of a row: the list moves the row; past the limit a toast says why. */
    static void toggleFromMenu(final View anchor, final String key)
    {
        final Context context = anchor.getContext();
        final Toggle result = toggle(prefs(context), key);
        if (result == Toggle.LIMIT_REACHED)
        {
            AirToast.show(anchor.getRootView(), context.getString(R.string.air_chat_pin_limit, LIMIT));
            return;
        }
        if (result != Toggle.REFUSED)
        {
            AirRepository.requestRefresh();
        }
    }

    /** Pin or Unpin picked in the menu of the Saved Messages row. */
    static void toggleSavedFromMenu(final View anchor)
    {
        final SharedPreferences prefs = prefs(anchor.getContext());
        setSavedPinned(prefs, !savedPinned(prefs));
        AirRepository.requestRefresh();
    }
}
