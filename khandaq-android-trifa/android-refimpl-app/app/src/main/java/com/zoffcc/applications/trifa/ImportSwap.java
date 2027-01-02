package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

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
 * KHANDAQ (docs/KEEP-HISTORY.md, W8b): the calls ImportSwapTest uses, with nothing behind them yet: the import, the
 * start and the files as before.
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

    static boolean swapIn(@NonNull final Context context, @NonNull final File dir, @NonNull final File src)
    {
        return false;
    }

    static void settle(@NonNull final Context context, @NonNull final File dir)
    {
    }

    static void settle(final SharedPreferences prefs, final File dir)
    {
    }

    static boolean notLoaded(@NonNull final Context context, @NonNull final File dir)
    {
        return false;
    }

    static boolean atStart(@NonNull final Context context, @NonNull final File dir, final boolean blocked)
    {
        return true;
    }

    static void storesGone(@NonNull final Context context)
    {
    }

    static void chatsLoaded(@NonNull final Context context, @NonNull final File dir)
    {
    }

    static boolean park(@NonNull final File copy)
    {
        return false;
    }

    @Nullable
    static String state(final SharedPreferences prefs)
    {
        return prefs.getString(PREF, null);
    }
}
