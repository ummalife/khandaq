package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1d): the log of the app where it leaves logcat: into a crash file
 * (MainApplication.save_error_msg), a crash report (logging.Logging), the log of the network and its export
 * (NetworkDiagnosticsLog).
 *
 * <p>logcat keeps the lines of the app's uid beyond the process, Delete profile, Erase everything and set aside. So
 * a crash file or a report reads it from the opening of the profile in use only: logcat -T, at the mark the opening
 * writes ({@link #SINCE}, in the device's preferences; ProfileStore, and an import over the profile), which Delete
 * profile and set aside take out with the rest of the profile and Erase everything with the device's preferences. With
 * no mark it can read (none, one of another kind, one later than now because the clock went back), it reads no line,
 * never all of them: the crash file and the report hold the stack only.
 *
 * <p>In each line that goes out, the message loses what names a profile ({@link #message}): each content:// and
 * file:// uri, each run of eight hex characters or more (a key, the id of a group, a hash, the folder of a chat in the
 * store of encrypted files) and the name after the last slash of a path. The head of a line of logcat (the time, the
 * process, the thread, the level and the tag) stays as it is ({@link #lines}).
 */
public final class ReportLog
{
    private static final String TAG = "trifa.ReportLog";

    /** In the device's preferences: when the profile in use opened, in milliseconds since the epoch. */
    static final String SINCE = "kq_log_since";

    /** What a crash file or a report holds in the place of the log when no log is read. */
    static final String NO_LOG = "(no log: the opening of the profile in use is not known)";

    /** A uri of content or of a file, to the next space: its authority and its path name the file. */
    private static final Pattern URI = Pattern.compile("\\b(content|file)://\\S*");

    /** A run of eight hex characters or more: a key of a contact, the id of a group, a hash of a message or a file. */
    private static final Pattern HEX_RUN = Pattern.compile("[0-9A-Fa-f]{8,}");

    /**
     * The name after the last slash of a path, spaces and all: to the end of its line, or to what follows a name in a
     * line of the log (": ", " -> ", " key=", a quote). A name that is "*" already is left as it is.
     */
    private static final Pattern NAME = Pattern.compile(
            "/[^/\\s*][^/\\r\\n]*?(?=$|: | -> | [A-Za-z_][A-Za-z0-9_]*=|\")", Pattern.MULTILINE);

    /** The head of a line of logcat -v threadtime: the date and the time, the process, the thread, the level, the tag. */
    private static final Pattern HEAD = Pattern.compile(
            "\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3}\\s+\\d+\\s+\\d+ [VDIWEFA] .*?: ");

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
     * null when there is no mark, it is not a moment, or it is later than now.
     */
    @Nullable
    static String[] command(@NonNull final SharedPreferences device, final long nowMs,
                            @NonNull final String... filter)
    {
        final long since;
        try
        {
            since = device.getLong(SINCE, 0L);
        }
        catch (RuntimeException e)
        {
            // Of another kind (ClassCastException): not a moment.
            return null;
        }
        if ((since <= 0L) || (since > nowMs))
        {
            return null;
        }
        final String[] head = {"logcat", "-d", "-v", "threadtime", "-T",
                               String.format(Locale.ROOT, "%d.%03d", since / 1000L, since % 1000L)};
        final String[] argv = new String[head.length + filter.length];
        System.arraycopy(head, 0, argv, 0, head.length);
        System.arraycopy(filter, 0, argv, head.length, filter.length);
        return argv;
    }

    /**
     * The log since the opening of the profile in use, with {@code filter}, each line as {@link #lines} gives it;
     * {@link #NO_LOG} when no log is to be read or logcat could not be read. Not on the main thread: it runs logcat.
     */
    @NonNull
    public static String read(@NonNull final Context context, @NonNull final String... filter)
    {
        final String[] argv;
        try
        {
            argv = command(Spaces.devicePreferences(context), System.currentTimeMillis(), filter);
        }
        catch (RuntimeException e)
        {
            return NO_LOG;
        }
        if (argv == null)
        {
            return NO_LOG;
        }
        try
        {
            return lines(reader.run(argv));
        }
        catch (IOException | RuntimeException e)
        {
            Log.w(TAG, "read: logcat not read, " + e.getClass().getSimpleName());
            return NO_LOG;
        }
    }

    /** The lines of logcat, the message of each with what it names of a profile taken out, its head as it is. */
    @NonNull
    static String lines(@Nullable final String logcat)
    {
        if (logcat == null)
        {
            return "";
        }
        final StringBuilder out = new StringBuilder(logcat.length());
        int start = 0;
        while (start < logcat.length())
        {
            int end = logcat.indexOf('\n', start);
            if (end < 0)
            {
                end = logcat.length();
            }
            final String line = logcat.substring(start, end);
            final Matcher head = HEAD.matcher(line);
            if (head.lookingAt())
            {
                out.append(line, 0, head.end()).append(message(line.substring(head.end())));
            }
            else
            {
                out.append(message(line));
            }
            if (end < logcat.length())
            {
                out.append('\n');
            }
            start = end + 1;
        }
        return out.toString();
    }

    /** A text (a message, a stack trace, the name of a row of g_opts) with what it names of a profile taken out. */
    @NonNull
    static String message(@Nullable final String text)
    {
        if (text == null)
        {
            return "null";
        }
        final String noUri = URI.matcher(text).replaceAll("$1://*");
        final String noHex = HEX_RUN.matcher(noUri).replaceAll("*");
        return NAME.matcher(noHex).replaceAll("/*");
    }

    /** A profile opens now: the mark is written, before the profile writes a line of the log. */
    static void opened(@NonNull final Context context)
    {
        try
        {
            if (!Spaces.devicePreferences(context).edit().putLong(SINCE, System.currentTimeMillis()).commit())
            {
                Log.w(TAG, "opened: the mark is not written");
            }
        }
        catch (RuntimeException e)
        {
            Log.w(TAG, "opened: the mark is not written, " + e.getClass().getSimpleName());
        }
    }

    /** The mark taken out in {@code edit}, with what the end of a profile writes. */
    @NonNull
    static SharedPreferences.Editor forget(@NonNull final SharedPreferences.Editor edit)
    {
        return edit.remove(SINCE);
    }
}
