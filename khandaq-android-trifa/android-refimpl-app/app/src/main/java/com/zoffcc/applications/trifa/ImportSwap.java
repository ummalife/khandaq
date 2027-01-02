package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.OrmaDatabase;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, W8b): an import of a Tox save over the profile (HelperGeneric
 * .import_toxsave_file_unsecure) that never leaves the profile without a whole save, and never leaves the chats of one
 * identity beside the save of another.
 * <p>
 * The import, with toxcore down: the new save is written beside the live one ({@link #STAGED}), synced to the disk and
 * read back against the file chosen, byte for byte. One commit then writes the mark of the import (ImportHold), the
 * one-time permission of the new identity (MainActivity.PREF_IDENTITY_REANCHOR_ONCE) and the state of the swap,
 * {@link #READY}. The live save is copied to {@link #BEFORE}, unless an import whose chats no start loaded yet made
 * that copy already: the first copy stays. One rename puts the new save in place, and the state becomes
 * {@link #SWAPPED}. The import wipes no table.
 * <p>
 * The start: before the core reads the save ({@link #settle}), what a process that ended halfway left is taken back or
 * finished, by the state and by the files. A new save that does not open gives its place back to the save before it
 * ({@link #notLoaded}). A new save that opened wipes the tables of the chats in one transaction, then what is kept
 * beside them ({@link #atStart}); a wipe that fails deletes no row, and the start ends as one whose profile did not
 * open. The copy before goes once the chats of the new save are loaded ({@link #chatsLoaded}). A copy before that no
 * import holds is parked under a name of its own ({@link #park}), which no start loads and no import writes over;
 * nothing here deletes a parked copy. Delete profile and Erase everything take every savedata.tox file, set aside moves
 * them.
 * <p>
 * Plain Java on real files, with the disk behind a small interface, so the JVM tests fail each step.
 */
final class ImportSwap
{
    private static final String TAG = "trifa.ImportSwap";

    /** The live save, the one the core reads. */
    static final String LIVE = "savedata.tox";
    /** The new save, beside the live one until the rename; a plain Tox save. */
    static final String STAGED = "savedata.tox.import";
    /** The copy of the live save from before the import, until the chats of the new save are loaded. */
    static final String BEFORE = "savedata.tox.pre-import";

    /** The state of the swap, in the profile's preferences beside the mark of the import (ImportHold). */
    static final String PREF = "kq_import_swap";
    /** The marks and the copy before written, the new save not in place yet; no import held the profile before. */
    static final String READY = "ready";
    /** The same over an import whose tables a start wiped and whose chats no start loaded yet: its copy stays. */
    static final String READY_OVER = "ready-over";
    /** The new save in place; the tables of the chats wait for a start that opened it. */
    static final String SWAPPED = "swapped";
    /** The new save did not open: the copy before goes back into its place, and the marks go. */
    static final String BACK = "back";

    /** The tables of the chats the start wipes, in one transaction: those the import wiped one by one before. */
    static final String[] TABLES = {"FriendList", "ConferenceDB", "GroupDB", "Message", "ConferenceMessage",
                                    "GroupMessage", "GroupPeerDB", "ConferencePeerCacheDB", "FileDB", "Filetransfer",
                                    "RelayListDB"};

    private static final int BUFFER = 8192;

    /** The disk, for the tests. */
    interface Disk
    {
        /** Writes {@code to} with the bytes of {@code from}, synced to the disk. */
        void copy(File from, File to) throws IOException;

        /** Whether the two files hold the same bytes. */
        boolean same(File a, File b) throws IOException;

        /** Puts {@code from} in the place of {@code to} in one step, over what is there. */
        void move(File from, File to) throws IOException;
    }

    /** The disk of the phone. */
    static final Disk PHONE = new Disk()
    {
        @Override
        public void copy(final File from, final File to) throws IOException
        {
            try (FileInputStream in = new FileInputStream(from); FileOutputStream out = new FileOutputStream(to))
            {
                final byte[] buffer = new byte[BUFFER];
                int n;
                while ((n = in.read(buffer)) > 0)
                {
                    out.write(buffer, 0, n);
                }
                out.flush();
                out.getFD().sync();
            }
        }

        @Override
        public boolean same(final File a, final File b) throws IOException
        {
            long left = a.length();
            if (left != b.length())
            {
                return false;
            }
            try (DataInputStream one = new DataInputStream(new BufferedInputStream(new FileInputStream(a)));
                 DataInputStream two = new DataInputStream(new BufferedInputStream(new FileInputStream(b))))
            {
                final byte[] x = new byte[BUFFER];
                final byte[] y = new byte[BUFFER];
                while (left > 0)
                {
                    final int n = (int) Math.min(BUFFER, left);
                    one.readFully(x, 0, n);
                    two.readFully(y, 0, n);
                    for (int i = 0; i < n; i++)
                    {
                        if (x[i] != y[i])
                        {
                            return false;
                        }
                    }
                    left -= n;
                }
                return (one.read() < 0) && (two.read() < 0);
            }
        }

        @Override
        public void move(final File from, final File to) throws IOException
        {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
    };

    static volatile Disk disk = PHONE;
    /** The time of a parked copy's name. */
    static volatile LongSupplier clock = System::currentTimeMillis;
    /** What the start takes with the tables ({@link #storesGone}). */
    static volatile Consumer<Context> stores = ImportSwap::storesGone;

    private ImportSwap()
    {
    }

    // ---- the import ----

    /**
     * Puts {@code src}, a plain Tox save, in the place of the live save in {@code dir}. Toxcore is down. True when the
     * new save is in place and the next start wipes the tables; false with the live save as it was, and the marks as
     * they were, whatever failed.
     */
    static boolean swapIn(@NonNull final Context context, @NonNull final File dir, @NonNull final File src)
    {
        final SharedPreferences prefs = prefs(context);
        settle(prefs, dir);
        final String now = state(prefs);
        if (READY.equals(now) || READY_OVER.equals(now) || BACK.equals(now))
        {
            Log.w(TAG, "swapIn: the last import is not settled: " + now);
            return false;
        }
        final File staged = new File(dir, STAGED);
        try
        {
            disk.copy(src, staged);
            if (!disk.same(src, staged))
            {
                throw new IOException("read back");
            }
        }
        catch (IOException e)
        {
            Log.w(TAG, "swapIn: the new save was not written: " + e.getClass().getSimpleName());
            gone(staged);
            return false;
        }
        // A second import before a start loaded the chats of the first: the first's state and copy stay.
        final String state = SWAPPED.equals(now) ? SWAPPED : ImportHold.holds(prefs) ? READY_OVER : READY;
        if (!ImportHold.begin(prefs, prefs.edit()).putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true)
                       .putString(PREF, state).commit())
        {
            Log.w(TAG, "swapIn: the marks were not written");
            undo(prefs, dir, state);
            return false;
        }
        final File live = new File(dir, LIVE);
        try
        {
            if (READY.equals(state) && live.exists())
            {
                final File copy = new File(dir, BEFORE);
                if (copy.exists())
                {
                    throw new IOException("a copy before");
                }
                disk.copy(live, copy);
                if (!disk.same(live, copy))
                {
                    throw new IOException("copy before");
                }
            }
            disk.move(staged, live);
        }
        catch (IOException e)
        {
            Log.w(TAG, "swapIn: the new save did not take the place of the live one: " + e.getClass().getSimpleName());
            undo(prefs, dir, state);
            return false;
        }
        if (!prefs.edit().putString(PREF, SWAPPED).commit())
        {
            // Without the new save beside it, a READY reads as SWAPPED at the next start (settle).
            Log.w(TAG, "swapIn: the state swapped was not written");
        }
        return true;
    }

    /** An import that did not reach its rename: the live save is as it was. */
    private static void undo(final SharedPreferences prefs, final File dir, final String state)
    {
        if (SWAPPED.equals(state))
        {
            // Over a first import that waits for its start: that one stays as it is.
            gone(new File(dir, STAGED));
            return;
        }
        rollBack(prefs, dir, state);
    }

    /**
     * Takes back an import that did not reach its rename, or whose rename did not reach the disk: the marks first, so
     * that no start reads a state without its files, then the new save. A READY takes the mark of the import and the
     * copy before with it, which goes when it is the live save byte for byte and is parked otherwise; a READY_OVER
     * leaves both to the import before it. False when the marks stay, and the files with them.
     */
    private static boolean rollBack(final SharedPreferences prefs, final File dir, final String state)
    {
        final SharedPreferences.Editor edit = prefs.edit().remove(PREF)
                                                   .remove(MainActivity.PREF_IDENTITY_REANCHOR_ONCE);
        if (READY.equals(state))
        {
            edit.remove(ImportHold.PREF).remove(ImportHold.KEY_BEFORE).remove(ImportHold.SWEPT);
        }
        if (!edit.commit())
        {
            Log.w(TAG, "rollBack: the marks stay, and the files with them");
            return false;
        }
        gone(new File(dir, STAGED));
        final File copy = new File(dir, BEFORE);
        if (READY.equals(state) && copy.exists())
        {
            if (same(copy, new File(dir, LIVE)))
            {
                gone(copy);
            }
            else
            {
                park(copy);
            }
        }
        return true;
    }

    // ---- the start ----

    /** {@link #settle(SharedPreferences, File)} in the profile's preferences. */
    static void settle(@NonNull final Context context, @NonNull final File dir)
    {
        settle(prefs(context), dir);
    }

    /**
     * Before the core reads the save (MainActivity.init_tox_with_heal), and at an import before it writes anything:
     * what an import or a start left halfway is taken back or finished, by the state and by the files.
     */
    static void settle(final SharedPreferences prefs, final File dir)
    {
        final File staged = new File(dir, STAGED);
        final String state = state(prefs);
        if ((READY.equals(state) || READY_OVER.equals(state)) && staged.exists())
        {
            // The process ended before the rename.
            if (!rollBack(prefs, dir, state))
            {
                return;
            }
        }
        else if (READY.equals(state) || READY_OVER.equals(state))
        {
            // The rename went through, the state did not follow it.
            if (!prefs.edit().putString(PREF, SWAPPED).commit())
            {
                Log.w(TAG, "settle: the state swapped was not written");
            }
        }
        else if (SWAPPED.equals(state) && staged.exists() && same(new File(dir, BEFORE), new File(dir, LIVE)))
        {
            // The live save is still the one before: the rename did not reach the disk.
            if (!rollBack(prefs, dir, READY))
            {
                return;
            }
        }
        else if (BACK.equals(state) && !putBack(prefs, dir))
        {
            return;
        }
        final String after = state(prefs);
        if (!READY.equals(after) && !READY_OVER.equals(after))
        {
            // A new save no import goes on with: a plain key, never loaded.
            gone(staged);
        }
        final File copy = new File(dir, BEFORE);
        if ((after == null) && !ImportHold.holds(prefs) && copy.exists())
        {
            park(copy);
        }
    }

    /**
     * The core did not open the save (TrifaToxService.tox_thread_start_fg): the new save of an import whose tables wait
     * gives its place back to the save before it, whose chats the tables still hold, and the marks of the import go.
     * True when the save before is back.
     */
    static boolean notLoaded(@NonNull final Context context, @NonNull final File dir)
    {
        final SharedPreferences prefs = prefs(context);
        final String state = state(prefs);
        if (SWAPPED.equals(state) && new File(dir, BEFORE).exists())
        {
            if (!prefs.edit().putString(PREF, BACK).commit())
            {
                Log.w(TAG, "notLoaded: the state back was not written");
                return false;
            }
            return putBack(prefs, dir);
        }
        return BACK.equals(state) && putBack(prefs, dir);
    }

    /** The copy before into the place of the live save, then every mark of the import goes. */
    private static boolean putBack(final SharedPreferences prefs, final File dir)
    {
        final File copy = new File(dir, BEFORE);
        if (copy.exists())
        {
            try
            {
                disk.move(copy, new File(dir, LIVE));
            }
            catch (IOException e)
            {
                Log.w(TAG, "putBack: the save before did not go back: " + e.getClass().getSimpleName());
                return false;
            }
        }
        return prefs.edit().remove(PREF).remove(MainActivity.PREF_IDENTITY_REANCHOR_ONCE).remove(ImportHold.PREF)
                    .remove(ImportHold.KEY_BEFORE).remove(ImportHold.SWEPT).commit();
    }

    /**
     * The start, the new save open (TrifaToxService.tox_thread_start_fg, before anything reads a row): the tables of
     * the chats go in one transaction, then what is kept beside them, then the state. False when the start ends here,
     * as one whose profile did not open, and the next does it again: the wipe failed and deleted no row, the identity
     * was refused, or what was left halfway waits for the next start (settle).
     */
    static boolean atStart(@NonNull final Context context, @NonNull final File dir, final boolean blocked)
    {
        final SharedPreferences prefs = prefs(context);
        final String state = state(prefs);
        if (READY.equals(state) || READY_OVER.equals(state) || BACK.equals(state))
        {
            Log.w(TAG, "atStart: left to the next start: " + state);
            return false;
        }
        if (!SWAPPED.equals(state))
        {
            return true;
        }
        if (blocked)
        {
            Log.w(TAG, "atStart: the identity was refused, the tables stay");
            return false;
        }
        if (!OrmaDatabase.delete_all_rows_in_one_transaction(TABLES))
        {
            Log.w(TAG, "atStart: the tables were not wiped, no row went");
            return false;
        }
        try
        {
            stores.accept(context);
        }
        catch (RuntimeException e)
        {
            Log.w(TAG, "atStart: what is kept beside the tables: " + e.getClass().getSimpleName());
        }
        if (!prefs.edit().remove(PREF).commit())
        {
            Log.w(TAG, "atStart: the state was not taken away");
            return false;
        }
        return true;
    }

    /** What the start takes with the tables, as the import took it before. */
    static void storesGone(@NonNull final Context context)
    {
        ChatBadgeBook.everythingGone(); // task 19 B: and the marks of the chat list
        GroupPhotos.everythingGone(); // GROUP-PHOTO.md: and the photos of the groups
        GroupHiddenList.everythingGone(); // GRP-31: and the states of their member lists
        GroupModeration.everythingGone(); // GRP-33: and the entries of their moderation and their lines
        ChatResumeStore.everythingGone(); // inbox #123: and the places the chats were left at
        EditHistoryBook.everythingGone(); // inbox #185: and the versions of edited messages
        GroupFileTailBook.everythingGone(); // GRP-28: and the tails of members' file rows
        ForumTopics.everythingGone(); // GRP-16: and the topics held of every group
        GroupWholeBook.everythingGone(); // task 50: and the words and the maps of the wholes of groups
        // PRF-02: and the pins and the played marks kept by row ids, which new rows take again
        MessagePins.everythingGone(MessagePins.prefs(context));
        CircleRows.everythingGone(context);
        GroupPeerSnapshot.changed(); // KHANDAQ (ANR, 16.12.2026): and the snapshot of the members
        // KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.9, rule 2): what the others asked was said to the profile
        // that went, and what the one that comes told them before nobody here knows: they are told the setting again.
        OnlineAsks.profileImported();
    }

    /**
     * The start loaded the chats of toxcore (TrifaToxService, before ImportHold.chatsLoaded): an import whose tables
     * were wiped is finished, and its copy before goes.
     */
    static void chatsLoaded(@NonNull final Context context, @NonNull final File dir)
    {
        final SharedPreferences prefs = prefs(context);
        if (!prefs.contains(PREF) && ImportHold.holds(prefs))
        {
            gone(new File(dir, BEFORE));
        }
    }

    // ---- the files ----

    /**
     * A copy before that no import holds, under a name of its own: {@link #BEFORE} and the time, which no start loads
     * (MainActivity takes back only savedata.tox.broken copies) and no import writes over. False when it stays.
     */
    static boolean park(@NonNull final File copy)
    {
        long at = clock.getAsLong();
        File to = new File(copy.getParentFile(), BEFORE + "." + at);
        while (to.exists())
        {
            at++;
            to = new File(copy.getParentFile(), BEFORE + "." + at);
        }
        try
        {
            disk.move(copy, to);
            return true;
        }
        catch (IOException e)
        {
            Log.w(TAG, "park: the copy before stays: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private static boolean same(final File a, final File b)
    {
        try
        {
            return a.isFile() && b.isFile() && disk.same(a, b);
        }
        catch (IOException e)
        {
            return false;
        }
    }

    private static void gone(final File file)
    {
        if (file.exists() && !file.delete())
        {
            Log.w(TAG, "a file did not go: " + file.getName());
        }
    }

    /** The state of the swap; null for none, and a value that does not read is none of the states. */
    @Nullable
    static String state(final SharedPreferences prefs)
    {
        try
        {
            return prefs.getString(PREF, null);
        }
        catch (ClassCastException e)
        {
            return "";
        }
    }

    private static SharedPreferences prefs(final Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context);
    }
}
