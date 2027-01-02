package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.WorkerThread;
import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Ring buffer of network / reconnect events for debug screen and bug reports.
 */
public final class NetworkDiagnosticsLog
{
    private static final String TAG = "trifa.NetDiagLog";
    private static final int MAX_LINES = 500;
    /** How much of the log, and of the snapshot under it, the screen shows, in characters. */
    static final int ON_SCREEN = 4000;

    private static final List<String> lines = new ArrayList<>();
    private static final Object lock = new Object();

    private NetworkDiagnosticsLog()
    {
    }

    static void log(final String event, final String detail)
    {
        final String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
        // KHANDAQ (docs/KEEP-HISTORY.md, H1d): the line goes to the screen, to logcat and into the file it exports:
        // without what it names of a profile (ReportLog).
        final String line = ReportLog.message(ts + " [" + event + "] " + (detail == null ? "" : detail));

        synchronized (lock)
        {
            lines.add(line);
            while (lines.size() > MAX_LINES)
            {
                lines.remove(0);
            }
        }

        Log.i(TAG, line);
    }

    static String snapshot()
    {
        synchronized (lock)
        {
            final StringBuilder sb = new StringBuilder();
            for (final String line : lines)
            {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    /**
     * KHANDAQ (Google Play's reports, 21.12.2026): what the screen shows: the end of the log and the start of the snapshot,
     * the exported file has all of both. The text that can be selected is laid out whole on the main thread, and 500 lines
     * with every connection of the node could take a phone longer than the system waits. Not on the main thread: the
     * snapshot reads the node.
     */
    @WorkerThread
    static String onScreen(final Context context)
    {
        return onScreen(snapshot(), NetworkDiagnosticsCollector.collect(context));
    }

    static String onScreen(final String log, final String snapshot)
    {
        return "--- event log ---\n" + last(log, ON_SCREEN) + "\n--- snapshot ---\n" + first(snapshot, ON_SCREEN);
    }

    /** The last lines of {@code text}, {@code most} characters of them, under the number of those before. */
    static String last(final String text, final int most)
    {
        if (text.length() <= most)
        {
            return text;
        }
        final int earliest = text.length() - most;
        final int end = text.indexOf('\n', earliest - 1);
        // From the start of a line; a last line longer than that is cut.
        final String shown = text.substring((end >= 0) && (end + 1 < text.length()) ? end + 1 : earliest);
        return "(the start is left out: " + (linesIn(text) - linesIn(shown)) + " lines. Export log has all of it)\n"
               + shown;
    }

    /** The first lines of {@code text}, {@code most} characters of them, over the number of those after. */
    static String first(final String text, final int most)
    {
        if (text.length() <= most)
        {
            return text;
        }
        final int end = text.lastIndexOf('\n', most - 1);
        final String shown = text.substring(0, end >= 0 ? end + 1 : most);
        return shown + (end >= 0 ? "" : "\n") + "(the rest is left out: " + (linesIn(text) - linesIn(shown))
               + " lines. Export log has all of it)\n";
    }

    private static int linesIn(final String text)
    {
        int lines = text.isEmpty() || text.endsWith("\n") ? 0 : 1;
        for (int i = 0; i < text.length(); i++)
        {
            lines += text.charAt(i) == '\n' ? 1 : 0;
        }
        return lines;
    }

    static void clear()
    {
        synchronized (lock)
        {
            lines.clear();
        }
    }

    /** Writes all of the log and the snapshot into the file it shares, so not on the main thread; null if it cannot. */
    @WorkerThread
    static Intent createShareIntent(final Context context)
    {
        try
        {
            // KHANDAQ (internal audit 2026-08-22): write where the declared FileProvider can actually
            // reach. getCacheDir() is covered by no entry in stdfilepaths.xml, so even with the right
            // authority getUriForFile would have thrown.
            final File dir = new File(MainActivity.SD_CARD_TMP_DIR, "network_diag");
            if (!dir.exists())
            {
                dir.mkdirs();
            }
            final File out = new File(dir, "khandaq-network-diag.txt");
            try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8))
            {
                w.write("Khandaq Network Diagnostics\n");
                w.write(snapshot());
                w.write("\n--- runtime ---\n");
                w.write(NetworkDiagnosticsCollector.collect(context));
            }

            // KHANDAQ (internal audit 2026-08-22): the authority was assembled by hand as
            // "<package>.fileprovider", and the provider this app declares is ".std_fileprovider".
            // getUriForFile therefore threw IllegalArgumentException on every call, the catch below
            // swallowed it, and "Share network diagnostics" did nothing at all on every device and
            // every build — silently, which is why nobody noticed. Use the declared constant.
            final Uri uri = FileProvider.getUriForFile(context, KhandaqProviders.STD_FILE_PROVIDER, out);
            final Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.putExtra(Intent.EXTRA_SUBJECT, "Khandaq network diagnostics");
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return share;
        }
        catch (Exception e)
        {
            Log.e(TAG, "createShareIntent:EE:" + e.getMessage());
            return null;
        }
    }
}
