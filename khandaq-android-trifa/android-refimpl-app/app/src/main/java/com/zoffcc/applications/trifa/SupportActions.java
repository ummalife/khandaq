package com.zoffcc.applications.trifa;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.KhandaqSupport;
import org.khandaq.messenger.R;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.view.View;

import com.zoffcc.applications.logging.Logging;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import static com.zoffcc.applications.trifa.HelperGeneric.display_toast_with_context;
import static com.zoffcc.applications.trifa.HelperGeneric.get_trifa_build_str;

/**
 * KHANDAQ (task 19C, G-20): what the support rows of Settings > Help do: write a report to support, send the logs
 * there by mail and copy the diagnostics. They stood in About until task 19C; the build details of a debug build
 * there still show the diagnostics with the commits.
 */
final class SupportActions
{
    private static final String TAG = "trifa.SupportActions";

    private SupportActions()
    {
    }

    /**
     * Report a problem: a mail to support, the same from every client (the desktop's Help, iOS's SupportMail): the
     * subject "Khandaq <version> (<system>)", the body the system, the version and toxcore's version, nothing of the
     * person. For the mail apps that read the extras rather than the link, both go, as in GroupReportMail's mail.
     * Without a mail app the address and those lines go to the clipboard, and a toast says so.
     */
    static void reportProblem(final Activity activity)
    {
        final String system = "Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT;
        final String toxcore = toxcoreVersion();
        final String subject = reportSubject(BuildConfig.VERSION_NAME, system);
        final String body = reportBody(system, BuildConfig.VERSION_NAME + " (" + get_trifa_build_str() + ")",
                                       toxcore == null ? "?" : toxcore);
        final Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse(reportMailto(subject, body)));
        mail.putExtra(Intent.EXTRA_SUBJECT, subject);
        mail.putExtra(Intent.EXTRA_TEXT, body);
        try
        {
            activity.startActivity(mail);
        }
        catch (ActivityNotFoundException e)
        {
            Log.i(TAG, "reportProblem: no mail app");
            copyReport(activity, body);
        }
    }

    static String reportSubject(final String version, final String system)
    {
        return "Khandaq " + version + " (" + system + ")";
    }

    /** The lines of the mail, ended with CRLF, then an empty line for the person's words. */
    static String reportBody(final String system, final String version, final String toxcore)
    {
        return GroupReportMail.mailLines("OS: " + system + "\nKhandaq version: " + version + "\ntoxcore: " + toxcore
                                         + "\n\n");
    }

    /** The mailto: link, its subject and body percent-encoded as UTF-8 (RFC 6068). */
    static String reportMailto(final String subject, final String body)
    {
        return "mailto:" + KhandaqSupport.SUPPORT_EMAIL + "?subject=" + GroupReportMail.percentEncoded(subject)
               + "&body=" + GroupReportMail.percentEncoded(body);
    }

    /** What goes to the clipboard without a mail app: the address, then the lines of the mail. */
    static String reportCopy(final String body)
    {
        return KhandaqSupport.SUPPORT_EMAIL + "\n\n" + body.replace("\r\n", "\n");
    }

    private static void copyReport(final Activity activity, final String body)
    {
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null)
            {
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("Khandaq", reportCopy(body)));
            display_toast_with_context(activity, activity.getString(R.string.air_report_no_mail_app), true, 0);
        }
        catch (Exception e)
        {
            Log.i(TAG, "copyReport:EE1:" + e.getMessage());
        }
    }

    /** toxcore's version, or null when the native library does not answer. */
    @Nullable
    static String toxcoreVersion()
    {
        try
        {
            return AirAboutText.toxcoreVersion(MainActivity.tox_version_major(), MainActivity.tox_version_minor(),
                                               MainActivity.tox_version_patch());
        }
        catch (Throwable e)
        {
            Log.i(TAG, "toxcoreVersion:EE1:" + e.getMessage());
            return null;
        }
    }

    /** The version, the device and the protocol, copied for a message to support. */
    static void copyDiagnostics(final Context context)
    {
        try
        {
            final ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null)
            {
                return;
            }
            clipboard.setPrimaryClip(ClipData.newPlainText("Khandaq diagnostics", diagnosticsText(context, false)));
            display_toast_with_context(context, context.getString(R.string.about_copy_diagnostics_done), false, 0);
        }
        catch (Exception e)
        {
            Log.i(TAG, "copyDiagnostics:EE1:" + e.getMessage());
        }
    }

    static String diagnosticsText(final Context context, final boolean includeCommits)
    {
        final StringBuilder sb = new StringBuilder();
        sb.append(context.getString(R.string.Aboutpage_5a)).append('\n');
        sb.append(context.getString(R.string.about_version_format, BuildConfig.VERSION_NAME, get_trifa_build_str()))
          .append('\n');
        sb.append(context.getString(R.string.Aboutpage_protocol)).append('\n');
        sb.append(context.getString(R.string.Aboutpage_license)).append('\n');
        sb.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("CPU ABI: ").append(primaryAbi()).append('\n');

        if (includeCommits)
        {
            sb.append('\n');
            sb.append("BuildType: ").append(BuildConfig.BUILD_TYPE).append('\n');
            sb.append("Source commit: ").append(BuildConfig.GitHash).append('\n');
            sb.append("JNI: ").append(MainActivity.getNativeLibGITHASH()).append('\n');
            sb.append("c-toxcore: ").append(MainActivity.getNativeLibTOXGITHASH()).append('\n');
            sb.append(context.getString(R.string.Aboutpage_upstream)).append('\n');
        }

        return sb.toString();
    }

    private static String primaryAbi()
    {
        try
        {
            return Build.SUPPORTED_ABIS[0];
        }
        catch (Exception e)
        {
            try
            {
                return Build.CPU_ABI;
            }
            catch (Exception e2)
            {
                return "??";
            }
        }
    }

    /**
     * Collects the log and the newest crash, then hands them to the app the person picks; a refusal stands under
     * {@code row}, a toast only without it (E21).
     */
    static void sendCrashReport(final Activity activity, @Nullable final View row)
    {
        try
        {
            final ProgressDialog progress = ProgressDialog.show(activity, "", activity.getString(R.string.Aboutpage_4));
            progress.setCanceledOnTouchOutside(false);
            Logging.delegate = new CrashReport(activity, row, progress);
            new Logging().new PopulateLogcatAsyncTask(activity.getApplicationContext()).execute();
        }
        catch (Exception e)
        {
            Log.i(TAG, "sendCrashReport:EE1:" + e.getMessage());
        }
    }

    /** One report: the log comes back on the main thread (AsyncTask.onPostExecute). */
    private static final class CrashReport implements Logging.AsyncResponse
    {
        private final Activity activity;
        @Nullable
        private final View row;
        private final ProgressDialog progress;

        CrashReport(final Activity activity, @Nullable final View row, final ProgressDialog progress)
        {
            this.activity = activity;
            this.row = row;
            this.progress = progress;
        }

        @Override
        public void processFinish(final String logcat)
        {
            if (Logging.delegate == this)
            {
                Logging.delegate = null;
            }
            final String separator = System.getProperty("line.separator");
            final String output = logcat + separator + separator + "LastStackTrace:" + separator
                                  + MainApplication.last_stack_trace_as_string;
            MainApplication.last_stack_trace_as_string = "";

            // KHANDAQ (beta 2026-11-20): the report is written where the handler of a crash writes the stack trace
            // (CrashReportFiles), and goes with the newest crash file. It was written to /sdcard/trifa/crashes, which
            // the app cannot write to since Android 10, and handed over as file:// paths, so no report had the crash.
            final ArrayList<File> files = new ArrayList<>();
            final File folder = CrashReportFiles.dir(activity);
            if (folder.isDirectory() || folder.mkdirs())
            {
                CrashReportFiles.dropReports(folder);
                final String date = new SimpleDateFormat("yyyy-MM-dd_HH_mm_ss", Locale.US).format(new Date());
                final File report = new File(folder, CrashReportFiles.reportName(date));
                Logging.writeToFile(output, activity, report.getAbsolutePath());
                if (report.isFile() && report.length() > 0)
                {
                    files.add(report);
                }
            }
            final File crash = CrashReportFiles.newestCrash(CrashReportFiles.dirs(activity));
            if (crash != null)
            {
                files.add(crash);
            }

            try
            {
                progress.dismiss();
            }
            catch (Exception ignored)
            {
            }
            if (activity.isFinishing() || activity.isDestroyed())
            {
                return;
            }
            if (!share(files))
            {
                final String words = activity.getString(R.string.about_crash_report_unavailable);
                if (!AirUi.sayUnder(row, words, false))
                {
                    display_toast_with_context(activity, words, true, 0);
                }
            }
        }

        /**
         * Hands the report to the app the person picks: mail, with the address of support filled in, or a messenger.
         * The files go as content: links of the app's FileProvider that only the picked app may read; the device
         * and the version go in the text too, for an app that drops the files.
         */
        private boolean share(final ArrayList<File> files)
        {
            try
            {
                final ArrayList<Uri> uris = new ArrayList<>();
                final StringBuilder names = new StringBuilder();
                for (final File file : files)
                {
                    uris.add(FileProvider.getUriForFile(activity, KhandaqProviders.STD_FILE_PROVIDER, file));
                    names.append(' ').append(file.getName());
                }
                final Intent send = new Intent(uris.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_EMAIL, new String[]{KhandaqSupport.SUPPORT_EMAIL});
                send.putExtra(Intent.EXTRA_SUBJECT,
                              activity.getString(R.string.Aboutpage_0) + " (a:" + Build.VERSION.SDK_INT + ")");
                send.putExtra(Intent.EXTRA_TEXT, diagnosticsText(activity, true));
                if (uris.size() > 1)
                {
                    send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                }
                else if (uris.size() == 1)
                {
                    send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                }
                if (!uris.isEmpty())
                {
                    final ClipData clip = ClipData.newRawUri("Khandaq crash report", uris.get(0));
                    for (int i = 1; i < uris.size(); i++)
                    {
                        clip.addItem(new ClipData.Item(uris.get(i)));
                    }
                    send.setClipData(clip);
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
                Log.i(TAG, "share:files:" + names);
                activity.startActivity(Intent.createChooser(send, activity.getString(R.string.Aboutpage_2)));
                return true;
            }
            catch (Exception e)
            {
                Log.i(TAG, "share:EE1:" + e.getMessage());
                return false;
            }
        }
    }
}
