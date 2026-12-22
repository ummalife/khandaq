package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.atomic.AtomicBoolean;

import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_DEBUG_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_EXPORT_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_STATIC_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DIR;
import static com.zoffcc.applications.trifa.MainActivity.SD_CARD_TMP_DUMMYFILE;
import static com.zoffcc.applications.trifa.MainActivity.app_files_directory;
import static com.zoffcc.applications.trifa.MainActivity.audio_manager_s;
import static com.zoffcc.applications.trifa.MainActivity.channelId_toxservice;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.MainActivity.metrics;
import static com.zoffcc.applications.trifa.MainActivity.nmn3;
import static com.zoffcc.applications.trifa.MainActivity.notification_channel_toxservice;
import static com.zoffcc.applications.trifa.MainActivity.resources;

/**
 * KHANDAQ (docs/DESIGN-start-without-screen.md, commit 3): what a running Tox needs, made from a context and not from
 * an activity (section 1, second table): the metrics, the handler of the main thread and the context the helpers use,
 * the folders for files, the audio manager, the notification channels with their ids, and the folder of the save. The
 * main screen, the first screen and the QA receiver take them from here, each where it made them before; no other
 * caller comes yet, so nothing changes. The settings are AppSettings and the proxy SocksProxy (commit 2); the key and
 * the look of the profile come with the open (ProfileStore).
 *
 * <p>Commit 6, one start at a time (section 6): the start of Tox is taken once in a process (claim). The first start
 * takes it, and any start after it starts nothing: the main screen made again or a second one, while the first is in
 * its init or after it. Log out, an import and a crash give it back once Tox is down (stopped). The service no longer
 * counts as the start: the system makes it by itself, in a new process with no Tox, and then no screen started Tox.
 */
final class ToxStart
{
    private static final String TAG = "trifa.ToxStart";

    /** Whether the start of Tox was taken in this process and not given back. */
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    private ToxStart()
    {
    }

    /** The resources and their metrics, which dp2px and every size made in code need. */
    static void takeMetrics(final Context context)
    {
        resources = context.getResources();
        metrics = resources.getDisplayMetrics();
    }

    /**
     * The handler of the main thread and the context the helpers use: the main screen gives its own each time it is
     * made.
     */
    static void takeContext(final Context context)
    {
        main_handler_s = new Handler(Looper.getMainLooper());
        context_s = context;
    }

    /**
     * The context the helpers use when no screen gave one: the application's, which lives as long as the process; the
     * context a receiver gets may not register receivers or bind to services.
     */
    static void takeApplicationContextIfNone(final Context context)
    {
        if (context_s == null)
        {
            context_s = context.getApplicationContext();
        }
    }

    /** The folders for files, the audio manager, and the notification channels with their ids. */
    static void makeFoldersAudioAndChannels(final Context context)
    {
        SD_CARD_TMP_DIR = context.getExternalFilesDir(null).getAbsolutePath() + "/tmpdir/";
        SD_CARD_STATIC_DIR = context.getExternalFilesDir(null).getAbsolutePath() + "/_staticdir/";
        SD_CARD_FILES_EXPORT_DIR = context.getExternalFilesDir(null).getAbsolutePath() + "/vfs_export/";
        SD_CARD_FILES_DEBUG_DIR = context.getExternalFilesDir(null).getAbsolutePath() + "/debug/";
        SD_CARD_FILES_OUTGOING_WRAPPER_DIR = context.getExternalFilesDir(null).getAbsolutePath() + "/outgoing/";
        SD_CARD_TMP_DUMMYFILE = HelperGeneric.make_some_static_dummy_file(context);
        audio_manager_s = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        nmn3 = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
        {
            HelperGeneric.logI(TAG, "M:STARTUP:notification channels");
            HelperMsgNotification.ensure_notification_channels(context, nmn3);
            String channelName;
            HelperToxNotification.ensureChannel(context);
            channelId_toxservice = HelperToxNotification.CHANNEL_ID_TOX_SERVICE;
            channelName = context.getString(R.string.notification_channel_toxservice);
            int importance = NotificationManager.IMPORTANCE_MIN;
            notification_channel_toxservice = new NotificationChannel(channelId_toxservice, channelName, importance);
            // KHANDAQ (testers' ideas, 0.2.67): the description HelperToxNotification gives the channel; this second
            // creation of it overwrote that with the channel's id.
            notification_channel_toxservice.setDescription(
                    context.getString(R.string.notification_channel_toxservice_desc));
            notification_channel_toxservice.setSound(null, null);
            notification_channel_toxservice.enableVibration(false);
            nmn3.createNotificationChannel(notification_channel_toxservice);
        }
    }

    /**
     * The folder of the save of Tox, that of the space that runs (task 18, A8; docs/DESIGN-spaces.md 3.1):
     * {@code files/} for the main space, {@code files/spaces/<id>} for the second.
     */
    static void takeSaveFolder(final Context context)
    {
        app_files_directory = Spaces.savedataDir(context).getAbsolutePath();
    }

    /**
     * Takes the start of Tox: true for the one caller that is to start it, false when it was taken in this process. A
     * start that failed keeps it, as the flag of the service before (TOX_SERVICE_STARTED): the rules of the identity
     * run once in a process (MainActivity.init_tox_with_heal), and an init with no Tox ends the process
     * (TrifaToxService.tox_thread_start_fg).
     */
    static boolean claim()
    {
        return STARTED.compareAndSet(false, true);
    }

    /** Whether the start of Tox was taken in this process: Tox runs, starts, or failed to start. */
    static boolean started()
    {
        return STARTED.get();
    }

    /** Log out, an import or a crash, once Tox is down: the next start starts Tox again. */
    static void stopped()
    {
        STARTED.set(false);
    }
}
