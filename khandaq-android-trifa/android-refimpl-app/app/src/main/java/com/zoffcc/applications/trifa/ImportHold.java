package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1b): the time in which the chats of the profile are not in its database, between an
 * import over it wiping their tables (HelperGeneric.import_toxsave_file_unsecure) and the start loading them again from
 * toxcore (TrifaToxService.tox_thread_start_fg). A mark in the profile's preferences, written with a commit before the
 * first table goes, so that a process that ends in between (the restart of the import, System.exit) leaves it to the
 * next start; it goes once a start has loaded the friends, the conferences and the groups of toxcore, when there are
 * none too. A load that threw leaves it to the next start.
 */
final class ImportHold
{
    private static final String TAG = "trifa.ImportHold";

    /** The mark: true while an import over the profile holds its database. */
    static final String PREF = "kq_import_holds_chats";
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): beside the mark, the own key of the profile before the import (its
     * identity anchor), for the rule of the own key (ImportLeftovers). Nothing writes or reads it yet.
     */
    static final String KEY_BEFORE = "kq_import_key_before";
    /** And that the start took away what the import left (ImportLeftovers). Nothing writes or reads it yet. */
    static final String SWEPT = "kq_import_leftovers_gone";

    private ImportHold()
    {
    }

    /** The import is about to wipe the tables of the chats. False when the mark was not written. */
    static boolean begin(@Nullable final Context context)
    {
        return (context != null) && begin(prefs(context));
    }

    static boolean begin(final SharedPreferences prefs)
    {
        final boolean written = prefs.edit().putBoolean(PREF, true).commit();
        if (!written)
        {
            Log.w(TAG, "begin: the mark was not written");
        }
        return written;
    }

    /** A start loaded the chats of toxcore into the database, none among them too: the mark goes. */
    static void chatsLoaded(@Nullable final Context context)
    {
        if (context != null)
        {
            chatsLoaded(prefs(context));
        }
    }

    static void chatsLoaded(final SharedPreferences prefs)
    {
        if (prefs.contains(PREF) && !prefs.edit().remove(PREF).commit())
        {
            Log.w(TAG, "chatsLoaded: the mark stays for the next start");
        }
    }

    /** Whether an import holds the database: its chats are not loaded again yet. A mark that does not read holds. */
    static boolean holds(@Nullable final Context context)
    {
        return (context != null) && holds(prefs(context));
    }

    static boolean holds(final SharedPreferences prefs)
    {
        try
        {
            return prefs.getBoolean(PREF, false);
        }
        catch (ClassCastException e)
        {
            return true;
        }
    }

    private static SharedPreferences prefs(final Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }
}
