package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1d): the log of the app where it leaves logcat: into a crash file, a crash report,
 * the log of the network and its export. It is to be read from the opening of the profile in use only (the mark
 * {@link #SINCE} in the device's preferences), and what the message of each line names of a profile is to go. Not yet:
 * nothing here does anything, and nothing calls it.
 */
final class ReportLog
{
    /** In the device's preferences: when the profile in use opened, in milliseconds since the epoch. */
    static final String SINCE = "kq_log_since";

    /** What a crash file or a report holds in the place of the log when no log is read. */
    static final String NO_LOG = "(no log: the opening of the profile in use is not known)";

    /** What runs a command and gives back all it wrote. */
    interface Reader
    {
        @NonNull
        String run(@NonNull String[] argv) throws IOException;
    }

    /** The command run as a process of the system, its output read whole. */
    static final Reader RUNTIME = argv -> {
        final Process process = Runtime.getRuntime().exec(argv);
        final StringBuilder out = new StringBuilder();
        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)))
        {
            final String separator = System.getProperty("line.separator");
            String line;
            while ((line = lines.readLine()) != null)
            {
                out.append(line).append(separator);
            }
        }
        return out.toString();
    };

    /** The reader of the log; the tests put one of their own. */
    @VisibleForTesting
    @NonNull
    static volatile Reader reader = RUNTIME;

    private ReportLog()
    {
    }

    /**
     * The command that reads the log since the mark in {@code device}, at {@code nowMs}, with {@code filter} after it;
     * null when no log is to be read. None yet.
     */
    @Nullable
    static String[] command(@NonNull final SharedPreferences device, final long nowMs,
                            @NonNull final String... filter)
    {
        return null;
    }

    /** The log read as {@link #command} says, each line as {@link #lines} gives it, else {@link #NO_LOG}. Not yet. */
    @NonNull
    static String read(@NonNull final Context context, @NonNull final String... filter)
    {
        return NO_LOG;
    }

    /** The lines of logcat, each with what its message names of a profile taken out. As they are yet. */
    @NonNull
    static String lines(@Nullable final String logcat)
    {
        return (logcat == null) ? "" : logcat;
    }

    /** A text (a message, a stack trace) with what it names of a profile taken out. As it is yet. */
    @NonNull
    static String message(@Nullable final String text)
    {
        return String.valueOf(text);
    }

    /** A profile opens now: the mark is written. Nothing yet. */
    static void opened(@NonNull final Context context)
    {
    }

    /** The mark taken out in {@code edit}, with what the end of a profile writes. Nothing yet. */
    @NonNull
    static SharedPreferences.Editor forget(@NonNull final SharedPreferences.Editor edit)
    {
        return edit;
    }
}
