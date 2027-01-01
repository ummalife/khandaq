package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Pattern;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): profiles set aside instead of deleted, in folders of app_kept
 * named by the shared rule of kept copies (tools/keep-history). This commit brings the rule of the names and the calls
 * the tests of level B make; nothing is set aside, listed, opened or deleted yet: the commits after the tests do it.
 */
final class KeptProfiles
{
    /** The folder of the profiles set aside, beside the profile's own (Context.getDir: app_kept). */
    static final String FOLDER = "kept";
    /** The base and the kind of their names, by the shared rule (tools/keep-history/build_keep_vectors.py). */
    static final String BASE = "profile";
    static final String KIND = "kept";
    /** In a profile set aside: what it is, and the preferences that were its own. */
    static final String INFO = "profile.json";
    /** The work the next start does. */
    static final String PREF_PENDING = "kq_kept_pending";

    /** Why a profile was set aside. */
    static final String REASON_NOT_OPENED = "not-opened";
    static final String REASON_FORGOT = "forgot-password";
    static final String REASON_ANOTHER = "another-opened";

    /** Moves a file or a folder; a stand-in in the tests, to end the process in the middle. */
    @VisibleForTesting
    interface Mover
    {
        boolean move(File from, File to);
    }

    @VisibleForTesting
    static Mover mover = File::renameTo;

    /** The clock of the names, in UTC seconds; a stand-in in the tests. */
    @VisibleForTesting
    interface Clock
    {
        long utcSeconds();
    }

    @VisibleForTesting
    static Clock clock = () -> System.currentTimeMillis() / 1000L;

    private KeptProfiles()
    {
    }

    /** One profile set aside. */
    static final class Kept
    {
        final String folder;
        final String name;
        final long setAsideAt;
        final String reason;

        Kept(final String folder, final String name, final long setAsideAt, final String reason)
        {
            this.folder = folder;
            this.name = name;
            this.setAsideAt = setAsideAt;
            this.reason = reason;
        }
    }

    /** The UTC time to the second, as the names of kept copies have it: 20270101T102030Z. */
    static String stamp(final long utcSeconds)
    {
        final SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(utcSeconds * 1000L));
    }

    /** The name a copy of {@code kind} takes: never one an entry of the folder has, whatever its case. */
    static String keptName(final String base, final String kind, final long utcSeconds,
                           final Collection<String> existing)
    {
        final Set<String> taken = new HashSet<>();
        for (final String name : existing)
        {
            taken.add(name.toLowerCase(Locale.ROOT));
        }
        final String first = base + "." + kind + "-" + stamp(utcSeconds);
        String name = first;
        int number = 2;
        while (taken.contains(name.toLowerCase(Locale.ROOT)))
        {
            name = first + "-" + number;
            number++;
        }
        return name;
    }

    /** Whether {@code name} is one a kept copy of {@code base} takes. */
    static boolean isKeptName(final String base, @Nullable final String name)
    {
        return name != null && Pattern.matches(Pattern.quote(base) + "\\.kept-\\d{8}T\\d{6}Z(-\\d+)?", name);
    }

    static File folder(final Context context)
    {
        return context.getApplicationContext().getDir(FOLDER, Context.MODE_PRIVATE);
    }

    @NonNull
    static List<Kept> list(@Nullable final Context context)
    {
        return new ArrayList<>();
    }

    static boolean any(@Nullable final Context context)
    {
        return false;
    }

    static boolean pending(@Nullable final Context context)
    {
        return false;
    }

    static boolean askSetAside(@NonNull final Context context, @NonNull final String reason)
    {
        return false;
    }

    static boolean askOpen(@NonNull final Context context, @NonNull final String folder)
    {
        return false;
    }

    static void finishPending(@NonNull final Context context)
    {
    }

    static boolean delete(@NonNull final Context context, @NonNull final String folder)
    {
        return false;
    }

    static void deleteAll(@NonNull final Context context)
    {
    }
}
