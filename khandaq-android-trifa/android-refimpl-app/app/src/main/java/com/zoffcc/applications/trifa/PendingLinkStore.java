package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (links, task 11): the one slot a link waits in while the profile is not created yet or is locked
 * (docs/LINKS.md §8): {link, stored_at}, in the app's private SharedPreferences, so it outlives the process and the
 * sign-in. A new link replaces the old one (last wins). It is taken once: taking clears the slot before anything is
 * shown, and a link older than seven days by the wall clock, or stored "in the future" (the clock went back), is
 * dropped instead of delivered. It replaces the old ToxLink slot, which lived five minutes in memory only.
 */
final class PendingLinkStore
{
    /** The private file of the links code: the pending slot here, and InstallReferrerOnce's "asked" mark. */
    static final String PREFS = "khandaq_links";
    private static final String KEY_LINK = "pending_link";
    private static final String KEY_STORED_AT = "pending_stored_at";
    private static final Object LOCK = new Object();

    private PendingLinkStore()
    {
    }

    static SharedPreferences prefs(final Context context)
    {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Keeps the link, replacing any other. Written at once: the process may be about to start the sign-in. */
    static void store(final Context context, final String link, final long storedAtSeconds)
    {
        synchronized (LOCK)
        {
            prefs(context).edit().putString(KEY_LINK, link).putLong(KEY_STORED_AT, storedAtSeconds).commit();
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the slot emptied, whatever waits in it (Erase everything). The mark of
     * InstallReferrerOnce in the same file stays.
     */
    static void drop(final Context context)
    {
        synchronized (LOCK)
        {
            prefs(context).edit().remove(KEY_LINK).remove(KEY_STORED_AT).commit();
        }
    }

    static boolean has(final Context context)
    {
        synchronized (LOCK)
        {
            return prefs(context).getString(KEY_LINK, null) != null;
        }
    }

    /** The waiting link, taken once (the slot is empty afterwards); null when none waits or it is no longer valid. */
    @Nullable
    static String take(final Context context, final long nowSeconds)
    {
        synchronized (LOCK)
        {
            final SharedPreferences prefs = prefs(context);
            final String link = prefs.getString(KEY_LINK, null);
            if (link == null)
            {
                return null;
            }
            final long storedAt = prefs.getLong(KEY_STORED_AT, Long.MIN_VALUE);
            prefs.edit().remove(KEY_LINK).remove(KEY_STORED_AT).commit();
            return storedAt != Long.MIN_VALUE && KhandaqLink.pendingDeliverable(storedAt, nowSeconds) ? link : null;
        }
    }
}
