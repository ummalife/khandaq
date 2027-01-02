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
 * none too. A load that threw leaves it to the next start. Since W8b the import writes it before its save takes the
 * place of the live one, and the start that opened that save wipes the tables (ImportSwap).
 */
final class ImportHold
{
    private static final String TAG = "trifa.ImportHold";

    /** The mark: true while an import over the profile holds its database. */
    static final String PREF = "kq_import_holds_chats";
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): beside the mark, the own key of the profile before the import (its
     * identity anchor, as begin found it), for the rule of the own key (ImportLeftovers); none when it was not known.
     */
    static final String KEY_BEFORE = "kq_import_key_before";
    /** And that the start took away what the import left (ImportLeftovers): once for an import. */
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
        final boolean written = begin(prefs, prefs.edit()).commit();
        if (!written)
        {
            Log.w(TAG, "begin: the mark was not written");
        }
        return written;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, W8b): the mark into {@code edit}, which the caller commits with what goes with it
     * (ImportSwap: the state of the swap and the one-time permission of the new identity, in one commit).
     */
    static SharedPreferences.Editor begin(final SharedPreferences prefs, final SharedPreferences.Editor edit)
    {
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the own key before goes with the mark, in its commit, and the rule runs
        // for this import. A second import before a start loaded the chats keeps the key before the first; a mark
        // without one (of a build before this one) keeps it not known, since the anchor follows the save by then.
        edit.putBoolean(PREF, true).remove(SWEPT);
        if (!holds(prefs))
        {
            final String anchor = anchor(prefs);
            if (anchor == null)
            {
                edit.remove(KEY_BEFORE);
            }
            else
            {
                edit.putString(KEY_BEFORE, anchor);
            }
        }
        return edit;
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
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the key before and the mark that the rule ran go with it, in its commit.
        if ((prefs.contains(PREF) || prefs.contains(KEY_BEFORE) || prefs.contains(SWEPT))
            && !prefs.edit().remove(PREF).remove(KEY_BEFORE).remove(SWEPT).commit())
        {
            Log.w(TAG, "chatsLoaded: the mark stays for the next start");
        }
    }

    /** The identity anchor of the profile (MainActivity.accept_loaded_identity); null for none. */
    @Nullable
    private static String anchor(final SharedPreferences prefs)
    {
        try
        {
            final String anchor = prefs.getString("kq_own_tox_pubkey", null);
            return ((anchor == null) || anchor.isEmpty()) ? null : anchor;
        }
        catch (ClassCastException e)
        {
            return null;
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
