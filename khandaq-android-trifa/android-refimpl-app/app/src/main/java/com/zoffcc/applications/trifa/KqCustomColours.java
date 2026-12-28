package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;
import android.content.res.loader.ResourcesProvider;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;

import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Arrays;

/**
 * KHANDAQ (task 56, PARITY APP-15, design/DESIGN.md "Colours of the whole app", Android): a person's own colours
 * through the resources, on Android 11 and later. The palettes of their colours in force by day and by night
 * (ProfileAppearance.customInForce) become a table of resources (KqColourTable) of the colours kq_custom_* of
 * kq_custom.xml, which a ResourcesLoader lays over an activity's resources; KqPalette.apply then puts
 * ThemeOverlay.KQ.Custom on its theme, which points every role at them. So the whole screen draws the person's colours,
 * its layouts, styles and drawables too, not only the roles drawn in code. The table is written in memory, never to
 * storage, once per choice. Android 8 to 10 have no loaders: there the roles drawn in code keep the person's colours
 * (KqPalette.Holder) and the rest of a screen the base's, as before.
 */
final class KqCustomColours
{
    private static final String TAG = "trifa.KqCustomColour";

    /** What the log says when a person's colours could not be laid: a code alone, never a colour or a name. */
    static final String NOT_LAID = "custom colours not laid, error ";
    /** The table could not be written. */
    static final int ERROR_TABLE = 1;
    /** The file of the table could not be made. */
    static final int ERROR_FILE = 2;
    /** The system could not read the table. */
    static final int ERROR_LOAD = 3;
    /** The resources refused the loader. */
    static final int ERROR_LAY = 4;
    /** The resources, with the loader, did not give the table's colours: it was taken off again. */
    static final int ERROR_READ = 5;

    /** Where a table is put for the system to read it: a file in memory, or a test's temporary file. */
    interface TableFile
    {
        @NonNull
        ParcelFileDescriptor open(@NonNull byte[] table) throws IOException;
    }

    /** A test's file for the table; null for the file in memory. */
    @VisibleForTesting
    @Nullable
    static TableFile tableFile = null;

    private KqCustomColours()
    {
    }

    /**
     * Lays the person's colours in force over the resources of a context (an activity's, before its first view), on
     * Android 11 and later, and says whether they are there, so that its theme may point the roles at them: the
     * resources are asked every colour of the table on their side, and the loader stays only when each is the table's.
     * False with no person's colours in force, before Android 11, and when the table could not be made, laid or read:
     * then the log says which by its code, and the resources are as they were.
     */
    static boolean lay(@NonNull final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
        {
            return false;
        }
        final int[] day = ProfileAppearance.customInForce(false);
        final int[] night = ProfileAppearance.customInForce(true);
        if (day == null || night == null)
        {
            return false;
        }
        return Loading.lay(context.getResources(), context.getPackageName(), day, night);
    }

    /** Forgets the loader made, so that the next choice is made anew (tests). */
    @VisibleForTesting
    static void forget()
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            Loading.forget();
        }
    }

    /** The loaders, Android 11 and later only: no class of theirs is touched before. */
    @RequiresApi(Build.VERSION_CODES.R)
    private static final class Loading
    {
        @Nullable
        private static ResourcesLoader made;
        @Nullable
        private static String madeFor;
        @Nullable
        private static int[] madeDay;
        @Nullable
        private static int[] madeNight;

        static synchronized boolean lay(@NonNull final Resources resources, @NonNull final String packageName,
                                        @NonNull final int[] day, @NonNull final int[] night)
        {
            final ResourcesLoader loader = loader(packageName, day, night);
            if (loader == null)
            {
                return false;
            }
            try
            {
                resources.addLoaders(loader);
            }
            catch (RuntimeException e)
            {
                Log.e(TAG, NOT_LAID + ERROR_LAY);
                return false;
            }
            if (gives(resources, day, night))
            {
                return true;
            }
            // A table the resources do not read would turn every role to the app's own colour of kq_custom_ (Air's):
            // the screen stays on its theme instead.
            try
            {
                resources.removeLoaders(loader);
            }
            catch (RuntimeException ignored)
            {
            }
            forget();
            Log.e(TAG, NOT_LAID + ERROR_READ);
            return false;
        }

        /** Whether the resources give every colour of the table, those of the side of their configuration. */
        private static boolean gives(@NonNull final Resources resources, @NonNull final int[] day,
                                     @NonNull final int[] night)
        {
            final int[] side = (resources.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                               == Configuration.UI_MODE_NIGHT_YES ? night : day;
            try
            {
                for (int index = 0; index < KqPaletteTokens.CUSTOM_COLORS.length; index++)
                {
                    if (resources.getColor(KqPaletteTokens.CUSTOM_COLORS[index], null) != side[index])
                    {
                        return false;
                    }
                }
                return true;
            }
            catch (Resources.NotFoundException e)
            {
                return false;
            }
        }

        static synchronized void forget()
        {
            made = null;
            madeFor = null;
            madeDay = null;
            madeNight = null;
        }

        /** The loader of a choice: the one made for it last, or a new one; null when it could not be made. */
        @Nullable
        private static ResourcesLoader loader(@NonNull final String packageName, @NonNull final int[] day,
                                              @NonNull final int[] night)
        {
            if (made != null && packageName.equals(madeFor) && Arrays.equals(day, madeDay)
                && Arrays.equals(night, madeNight))
            {
                return made;
            }
            final byte[] table;
            try
            {
                table = KqColourTable.write(packageName, KqPaletteTokens.CUSTOM_COLORS, KqPaletteTokens.CUSTOM_KEYS,
                                            day, night);
            }
            catch (IllegalArgumentException e)
            {
                Log.e(TAG, NOT_LAID + ERROR_TABLE);
                return null;
            }
            final ParcelFileDescriptor file;
            try
            {
                file = tableFile != null ? tableFile.open(table) : inMemory(table);
            }
            catch (IOException | RuntimeException e)
            {
                Log.e(TAG, NOT_LAID + ERROR_FILE);
                return null;
            }
            final ResourcesProvider provider;
            try
            {
                provider = ResourcesProvider.loadFromTable(file, null);
            }
            catch (IOException | RuntimeException e)
            {
                Log.e(TAG, NOT_LAID + ERROR_LOAD);
                return null;
            }
            finally
            {
                // The provider holds a duplicate of the descriptor: this one is closed whatever came of it.
                try
                {
                    file.close();
                }
                catch (IOException ignored)
                {
                }
            }
            final ResourcesLoader loader = new ResourcesLoader();
            loader.addProvider(provider);
            made = loader;
            madeFor = packageName;
            madeDay = day.clone();
            madeNight = night.clone();
            return loader;
        }

        /** The table in a file in memory (memfd), which no other process and no storage sees. */
        @NonNull
        private static ParcelFileDescriptor inMemory(@NonNull final byte[] table) throws IOException
        {
            FileDescriptor memory = null;
            try
            {
                memory = Os.memfd_create("kq_custom_colours", OsConstants.MFD_CLOEXEC);
                int written = 0;
                while (written < table.length)
                {
                    written += Os.write(memory, table, written, table.length - written);
                }
                Os.lseek(memory, 0, OsConstants.SEEK_SET);
                return ParcelFileDescriptor.dup(memory);
            }
            catch (ErrnoException e)
            {
                throw new IOException("memfd", e);
            }
            finally
            {
                if (memory != null)
                {
                    try
                    {
                        Os.close(memory);
                    }
                    catch (ErrnoException ignored)
                    {
                    }
                }
            }
        }
    }
}
