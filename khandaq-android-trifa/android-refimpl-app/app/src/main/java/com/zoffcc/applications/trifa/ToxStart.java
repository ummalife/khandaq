package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.zoffcc.applications.nativeaudio.NativeAudio;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;
import info.guardianproject.netcipher.proxy.OrbotHelper;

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
import static com.zoffcc.applications.trifa.MainActivity.tox_service_fg;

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
 *
 * <p>Commit 8, the start by itself (sections 2 and 6): after a restart of the phone, after an update, and under the
 * PIN of the first screen, Khandaq starts Tox with no screen (ask, alone). It takes the one start before it opens the
 * profile, and a screen made meanwhile waits for it and takes what it opened: one open of the database, one core. When
 * it brings no Tox, the service and the process end unless a screen of ours is open: a main screen that waits then
 * starts as a person's start does, and the PIN page stays under the fingers until the person leaves it.
 */
final class ToxStart
{
    private static final String TAG = "trifa.ToxStart";

    /** Whether the start of Tox was taken in this process and not given back. */
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);

    /** Why Khandaq starts by itself. */
    enum Why
    {
        /** MY_PACKAGE_REPLACED: an update ended the process and its Tox. */
        UPDATE,
        /** BOOT_COMPLETED: the phone restarted and was unlocked once. */
        RESTART,
        /** The first screen put the PIN before the sign-in page: Tox starts while the PIN is typed (item 3). */
        UNDER_LOCK
    }

    /** How a start by itself ended. */
    enum End
    {
        /** The init brought Tox: it runs. */
        RUNNING,
        /** Nothing of Tox stands: it failed before the init, or the init brought none. The start is given back. */
        GAVE_BACK,
        /** The init brought a Tox the rules of the identity refused: the core holds it, and the start stays taken. */
        REFUSED
    }

    /** The command of a start by itself to TrifaToxService, which is not exported: only the app sends it. */
    static final String ACTION_ALONE = "com.zoffcc.applications.trifa.START_BY_ITSELF";
    static final String EXTRA_WHY = "kq_start_why";

    /** A start by itself took the start and did not end yet; main thread. */
    private static boolean aloneUnderWay = false;
    /** Why the start by itself of this process came, and the application's context it came with; main thread. */
    @Nullable
    private static Why aloneWhy = null;
    @Nullable
    private static Context aloneApp = null;
    /** How the start by itself of this process ended with no Tox, until a person's start took over; main thread. */
    @Nullable
    private static volatile End aloneEnded = null;
    /** The main screen that waits for the start by itself under way; main thread. */
    @Nullable
    private static WeakReference<MainActivity> waiting = null;
    /**
     * The instance the start by itself calls the two native methods of an instance on, init and the registrar of
     * packets, whose C code takes only the class from it (Q8, Q16 B). Made once, on the main thread, and never shown:
     * never started as an activity, never main_activity_s.
     */
    @Nullable
    private static MainActivity natives = null;
    /** Ends the process; a stand-in in the tests. */
    @VisibleForTesting
    static Runnable exit = () -> System.exit(0);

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

    /** The handler of the main thread, when no screen made one: the helpers post to it. */
    static void takeHandlerIfNone()
    {
        if (main_handler_s == null)
        {
            main_handler_s = new Handler(Looper.getMainLooper());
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
        aloneEnded = null;
        ProfileStore.forgetOpenedAlone();
        STARTED.set(false);
    }

    /**
     * The main screen is to start Tox (MainActivity.startTox): true when it takes the one start. While a start by itself
     * has it, the screen waits for it and takes over when that brings no Tox; a core it left refused goes on now, as a
     * person's start went on after a refused identity before. Main thread.
     */
    static boolean screenStarts(@NonNull final MainActivity screen)
    {
        if (STARTED.compareAndSet(false, true))
        {
            aloneEnded = null;
            return true;
        }
        if (aloneUnderWay)
        {
            HelperGeneric.logI(TAG, "screen:waits for the start by itself");
            waiting = new WeakReference<>(screen);
        }
        else if (aloneEnded == End.REFUSED)
        {
            aloneEnded = null;
            continueCore();
        }
        return false;
    }

    /**
     * Asks the service to start Tox by itself (section 6): on the main thread, at once, in the receiver's onReceive or
     * the first screen's go, before anything slow: from the background Android lets a service into the foreground only
     * for a few seconds after the broadcast. The start is counted before the database opens (StartGate, row 11). False
     * when the system refused the service: the caller asks the person instead (StartNotice).
     */
    static boolean ask(@NonNull final Context context, @NonNull final Why why)
    {
        StartGate.countAlone(context, why);
        final Intent command = new Intent(context, TrifaToxService.class).setAction(ACTION_ALONE)
                                                                         .putExtra(EXTRA_WHY, why.name());
        try
        {
            ContextCompat.startForegroundService(context, command);
            HelperGeneric.logI(TAG, "ask:" + why);
            return true;
        }
        catch (IllegalStateException | SecurityException e)
        {
            // Android 12 and later: ForegroundServiceStartNotAllowedException, an IllegalStateException; 8 to 11, a
            // service from the background: IllegalStateException.
            Log.i(TAG, "ask:" + why + ":refused:" + e.getClass().getSimpleName());
            return false;
        }
    }

    /** Why a command of ask came. */
    @NonNull
    static Why why(@Nullable final Intent command)
    {
        try
        {
            return Why.valueOf(command.getStringExtra(EXTRA_WHY));
        }
        catch (RuntimeException e)
        {
            return Why.UPDATE;
        }
    }

    /**
     * The service has the command of ask: Tox starts with no screen. On the main thread, from onStartCommand, the
     * service in the foreground when {@code foreground} (TrifaToxService.start_me). Takes the one start first; when it
     * was taken (a person's start, or a second command), nothing. Then off the main thread the key and the open of the
     * profile, by itself: no file store is made (ProfileStore.open), and on the main thread what a running Tox needs.
     */
    static void alone(@NonNull final Context service, @Nullable final Intent command, final boolean foreground)
    {
        final Context app = service.getApplicationContext();
        if (!claim())
        {
            HelperGeneric.logI(TAG, "alone:the start is taken");
            return;
        }
        aloneWhy = why(command);
        aloneApp = app;
        aloneUnderWay = true;
        aloneEnded = null;
        if (!foreground)
        {
            ended(app, End.GAVE_BACK);
            return;
        }
        StartWakeLock.hold(app);
        takeMetrics(app);
        takeApplicationContextIfNone(app);
        takeHandlerIfNone();
        final Thread open = new Thread(() -> open(app), "kq-start-alone");
        open.start();
    }

    /** The key and the open of the profile, as the sign-in page reads and opens them; off the main thread. */
    private static void open(@NonNull final Context app)
    {
        ProfileStore.Opened opened = null;
        String typed = null;
        try
        {
            // KHANDAQ (stage 5): files the app cannot read stop a start, as on the sign-in page (KeyRead.of).
            if (AirProfileCheck.unreadable(new File(ProfileStore.databasePath(app)),
                                           new File(Spaces.savedataDir(app), "savedata.tox")) == null)
            {
                final String key = DbSecretKeyStorage.resolveDbSecretKey(app);
                if (!MainActivity.DB_ENCRYPT || !TextUtils.isEmpty(key))
                {
                    final String auto = DbSecretKeyStorage.loadAutoGeneratedKey(app);
                    typed = TextUtils.isEmpty(auto) ? key : auto;
                    opened = ProfileStore.open(app, key == null ? "" : key, false);
                }
            }
        }
        catch (Exception | LinkageError e)
        {
            Log.i(TAG, "alone:not opened:" + e.getClass().getSimpleName());
        }
        final ProfileStore.Opened done = opened;
        final String key = typed;
        new Handler(Looper.getMainLooper()).post(() -> {
            if (done == null)
            {
                ended(app, End.GAVE_BACK);
            }
            else
            {
                start(app, done, key);
            }
        });
    }

    /**
     * What a running Tox needs, from the application's context, as the main screen makes it (onCreate and
     * onCreateContinue, without what only a screen draws), then the thread of the start. Main thread.
     */
    private static void start(@NonNull final Context app, @NonNull final ProfileStore.Opened opened,
                              @Nullable final String typed)
    {
        try
        {
            MainActivity.PREF__DB_secrect_key = opened.key;
            // As the sign-in page's Log in leaves it (CheckPasswordActivity.finishUnlock): a lock with the password
            // only (AppLockHelper.hasPassword) holds in this process too.
            TRIFAGlobals.PREF__DB_secrect_key__user_hash = typed == null ? "" : typed;
            ProfileAppearance.apply(opened.choice);
            final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(app);
            FavoritesChatHelper.ensureInitialized(app);
            HelperRelay.apply_notification_token_waiting_for_db();
            final PackageInfo info = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            MainActivity.packageInfo_s = info;
            MainActivity.versionName = info.versionName;
            MainActivity.versionCode = info.versionCode;
            makeFoldersAudioAndChannels(app);
            // Q14: the core's own volume of what it plays, as the main screen sets it; the phone's is not touched.
            NativeAudio.na_set_audio_play_volume_percent(100);
            AppSettings.load(app, settings);
            SocksProxy.load(settings);
            if (MainActivity.PREF__orbot_enabled && !TRIFAGlobals.orbot_is_really_running)
            {
                // A broadcast to Orbot, as the main screen asks; the thread of the start waits for it (20 s at most).
                OrbotHelper.requestStartTor(app);
            }
            PushRoutes.started();
            HelperRelay.own_push_token_load();
            HelperGeneric.cleanup_temp_dirs();
            takeSaveFolder(app);
            HelperConference.set_all_conferences_inactive();
            MainActivity.tox_thread_start(app, natives(), false);
        }
        catch (Exception | LinkageError e)
        {
            Log.i(TAG, "alone:not started:" + e.getClass().getSimpleName());
            ended(app, End.GAVE_BACK);
        }
    }

    /** The instance of {@link #natives}, made the first time: main thread. The tests of the versions take it too. */
    @NonNull
    static MainActivity natives()
    {
        if (natives == null)
        {
            natives = new MainActivity();
        }
        return natives;
    }

    /** The init of the start by itself brought Tox (MainActivity.tox_thread_start): it runs from here. Any thread. */
    static void aloneRuns()
    {
        HelperGeneric.logI(TAG, "alone:Tox runs");
        new Handler(Looper.getMainLooper()).post(() -> {
            aloneUnderWay = false;
            waiting = null;
        });
    }

    /**
     * The init of the start by itself brought no Tox (MainActivity.tox_thread_start). {@code core}: the core holds one
     * the rules of the identity refused. Any thread.
     */
    static void aloneFailed(final boolean core)
    {
        HelperGeneric.logI(TAG, "alone:no Tox:core=" + core);
        new Handler(Looper.getMainLooper()).post(() -> ended(aloneApp, core ? End.REFUSED : End.GAVE_BACK));
    }

    /**
     * The start by itself ended with no Tox: the screen that waits takes over; otherwise, with no screen of ours open
     * and no person in, the process ends (section 6). Main thread.
     */
    private static void ended(@Nullable final Context app, @NonNull final End end)
    {
        aloneUnderWay = false;
        StartWakeLock.release();
        if (end == End.GAVE_BACK)
        {
            STARTED.set(false);
        }
        aloneEnded = end;
        final MainActivity screen = waiting != null ? waiting.get() : null;
        waiting = null;
        if (screen != null && !screen.isFinishing() && !screen.isDestroyed())
        {
            HelperGeneric.logI(TAG, "alone:" + end + ":the main screen takes over");
            screen.startTox(new Intent(screen, TrifaToxService.class));
            return;
        }
        if (app != null && !AppLockHelper.screenOpen() && !AppLockHelper.processUnlocked())
        {
            endProcess(app);
        }
    }

    /**
     * No screen of ours is open any more: when the start by itself of this process brought no Tox and the person left
     * without the PIN, the process ends now, in the background. Main thread.
     */
    static void screensGone(@NonNull final Context context)
    {
        if (aloneEnded != null && !aloneUnderWay && !AppLockHelper.processUnlocked())
        {
            endProcess(context.getApplicationContext());
        }
    }

    /** The service out of the foreground and stopped, the person asked to open Khandaq, and the process ended. */
    private static void endProcess(@NonNull final Context app)
    {
        HelperGeneric.logI(TAG, "alone:the process ends");
        final StartGate.Facts facts = StartGate.read(app, aloneWhy);
        // This process ends: what it ran counts for nothing.
        facts.running = false;
        StartNotice.show(app, StartGate.row(facts));
        final TrifaToxService service = tox_service_fg;
        if (service != null)
        {
            ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE);
            service.stopSelf();
        }
        exit.run();
    }

    /** A core the start by itself left refused goes on, as a person's start went on after the init before. */
    private static void continueCore()
    {
        HelperGeneric.logI(TAG, "alone:a person's start goes on with the core");
        final Thread go = new Thread(() -> {
            HelperConference.set_all_conferences_inactive();
            if (tox_service_fg != null)
            {
                tox_service_fg.tox_thread_start_fg();
            }
        }, "kq-start-core");
        go.start();
    }
}
