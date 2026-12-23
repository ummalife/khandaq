/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.app.ActivityManager;
import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.os.Build;
import android.preference.PreferenceManager;
import android.util.Log;

import com.yariksoffice.lingver.Lingver;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.multidex.MultiDex;

import static android.content.Context.NOTIFICATION_SERVICE;
import static com.zoffcc.applications.trifa.HelperToxNotification.tox_notification_cancel;
import static com.zoffcc.applications.trifa.MainActivity.tox_service_fg;
import static com.zoffcc.applications.trifa.TrifaToxService.is_tox_started;


public class MainApplication extends Application
{
    // -----------------------
    // -----------------------
    // -----------------------
    final static boolean CATCH_EXCEPTIONS = true; // set "true" for release builds!
    // -----------------------
    // -----------------------
    // -----------------------
    static String last_stack_trace_as_string = "";
    int i = 0;
    int crashes = 0;
    long last_crash_time = 0L;
    long prevlast_crash_time = 0L;
    int randnum = -1;
    static final String TAG = "trifa.MainApplication";
    /** KHANDAQ (inbox 9639): the handler that was there before ours, the system's, for a crash CrashLoopGuard keeps. */
    @Nullable
    private static Thread.UncaughtExceptionHandler systemHandler = null;


    @Override
    public void onCreate()
    {
        // KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, F14): the space this process runs, before anything of a
        // profile is read: the second space when a switch left its slot a moment ago, else the main space.
        try
        {
            SpaceKeeper.atStart(this);
        }
        catch (Throwable e)
        {
            Spaces.runMain();
        }
        // KHANDAQ (crash-on-launch guard, 10389): theme + locale init are guarded. A throw here — e.g.
        // Lingver/AppCompat locale init or PreferenceManager on some OEM / Android-16 firmwares — used to
        // kill the launch before the UI (or even the crash handler) could show. Now the app survives it.
        try
        {
            SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(this.getApplicationContext());
            // KHANDAQ (task 25): the values stored under the old translated value arrays, put back once before any
            // screen reads them; Settings may come back first after the process was killed.
            StoredValueMigration.migrateOnce(sp);
            // KHANDAQ (testers' ideas, 0.2.67): the privacy switches count before any screen or service runs.
            PrivacyPreference.load(sp);
            // The speed voice notes play at (VoicePlaybackSpeed), kept across restarts.
            VoicePlaybackSpeed.load(sp);
            // KHANDAQ (task 29): the audio focus a voice note or a circle with sound holds (PlaybackFocus).
            PlaybackFocus.remember(this);
            // KHANDAQ (sounds, 29.11): "Sounds in chat", for every process, as the privacy switches.
            ChatSoundPreference.load(sp);
            // KHANDAQ (sounds v2, 30.11): the sound set, for every process, the push handler's included.
            SoundSet.load(sp);
            // KHANDAQ (sounds v2, 30.11): the vibration, for every process, made once from the old switch.
            KhandaqVibration.load(sp);
            // KHANDAQ (task 19C): whether a message notifies, shows its text and rings, for every process too.
            NotificationPreference.load(sp);
            // KHANDAQ (SEC-05): whether the main space gives contacts an address, before Firebase gives a token.
            PushOff.started(this);
            sp.registerOnSharedPreferenceChangeListener(sp_change_listener);
        }
        catch (Throwable ignored)
        {
        }

        try
        {
            // KHANDAQ (SEC-05, NET-02): Orbot or the own proxy, before anything can send a request; in a block of its
            // own, so that nothing above can keep it from being read.
            SocksProxy.load(PreferenceManager.getDefaultSharedPreferences(this));
        }
        catch (Throwable ignored)
        {
        }

        try
        {
            // KHANDAQ (RTL): follow the device/user locale for ALL languages, including Arabic (ar)
            // and Farsi (fa). These were previously coerced to English "because RTL is not fully
            // working"; the app now declares supportsRtl=true and the chat surface is start/end-based,
            // so Arabic/Farsi users get a native right-to-left UI. Only ar/fa users are affected —
            // every other locale keeps the exact LTR behaviour it had before.
            // KHANDAQ (task 19C, SET-07): a new install follows the phone's language (Match system); an install that
            // ran before keeps its choice. KHANDAQ (#248): the phone's language if we ship it (English, Russian,
            // Arabic, Chinese) and English otherwise stays the default of the store.
            Lingver.init(this, AppLocaleHelper.startupStore(this, Locale.getDefault()));
            // KHANDAQ (redesign stage 5): a language set for Khandaq in the phone's settings since the
            // last start wins over Lingver's stored one, as it does while the app runs (onConfigurationChanged).
            AppLocaleHelper.adoptPhoneAppLanguage(this);
            AppLocaleHelper.syncAppCompatLocalesFromLingver();
            // KHANDAQ (task 25): a translation's %d in the decided digits of the language (AppDigits).
            AppDigits.applyNumbering(getResources());
        }
        catch (Throwable ignored)
        {
        }

        randnum = (int) (Math.random() * 1000d);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "onCreate");
        super.onCreate();

        // KHANDAQ: the crash handler is already armed in attachBaseContext (the earliest point, before any
        // ContentProvider); re-arm here idempotently as a belt-and-suspenders guarantee.
        armCrashHandler(this.getApplicationContext());

        // KHANDAQ (crash fix): install the emoji provider in the Application, not only in MainActivity.
        // MIUI/low-memory can kill the process and relaunch STRAIGHT into MessageListActivity (chat
        // resume from recents / a notification tap) without MainActivity ever running — its
        // com.vanniktech.emoji.EmojiEditText input then crashed on inflation with
        // "Please install an EmojiProvider through the EmojiManager.install() method first."
        // The Application runs first for EVERY activity entry, so this guarantees it is always set up.
        try
        {
            // Read the "hide living beings" setting BEFORE building the provider: the provider decides
            // which categories exist at install time, so installing first and loading the preference
            // afterwards left the unfiltered set in place until the switch was toggled again.
            AppSettings.loadHideLivingBeings(PreferenceManager.getDefaultSharedPreferences(this));
            com.vanniktech.emoji.EmojiManager.install(new KhandaqGoogleEmojiProvider());
        }
        catch (Throwable ignored)
        {
        }

        // KHANDAQ: media-codec warm-up is kicked off from attachBaseContext() (earliest entry point)
        // to maximise its head start before any chat with media is opened. See warmUpMediaCodecsAsync().
        DbSecretKeyStorage.onApplicationStart(this);
        AppLockHelper.register(this);
        // KHANDAQ (SEC-01, docs/DESIGN-spaces.md 7.1): a toast under a lock waits for it to go; after the lock, so
        // a screen whose start raised the PIN finds the gate up.
        ToastGate.register(this);
        // KHANDAQ (redesign, E22): the in-app band follows the screens; after the lock, so it sees the gate.
        AirBand.register(this);
        // KHANDAQ (power, task 10, P1): the screen, our screens and the switch, for the tox loop's economy mode.
        PowerSignals.register(this);
        // KHANDAQ (GRP-05, GRP-10): a refusal of a group is told over the next screen with content.
        AirGroupPasswordPrompt.register(this);
        // KHANDAQ (redesign stage 5): the open screens are drawn again when the language moves under them.
        AppLocaleHelper.registerRedraw(this);
        // KHANDAQ (task 18, A12): Block screenshots on every screen, the first one after a start included.
        ScreenshotGuard.register(this);
        ensureFcmNotificationChannel(this);
        // KHANDAQ (task 18, A10): the second space's two channels of neutral names, in every process with the switch.
        SpaceNotifications.ensureChannels(this);
        HelperToxNotification.ensureChannel(this);
        // KHANDAQ (sounds, 29.11): the chat sounds and the call tones load now, ready before the first one plays.
        KhandaqSounds.init(this);
        // KHANDAQ (ANR, 17.12.2026): zxing readied off the main thread before a screen draws a code.
        AirQrView.warmUp();
        org.khandaq.messenger.HelperCallNotification.ensureChannel(this);
        NotificationGroup.start(this);
        if (!Spaces.secondLive() || PushRoutes.secondRegisters())
        {
            // KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 10): the second space registers push by route ids only
            // (R2 A6), while neither its level nor the main space's is Off.
            org.khandaq.messenger.KhandaqPushHelper.initIfAvailable(this);
        }

        HelperGeneric.sync_have_internet_connectivity(this);
        NetworkConnectivityMonitor.register(this);
        NetworkKeepAliveWorker.schedule(this);

        try
        {
            // legacy fallback only where NetworkCallback is unavailable;
            // on API>=N both would fire and storm DHT re-bootstraps
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N)
            {
                IntentFilter intentFilter = new IntentFilter();
                intentFilter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
                registerReceiver(new ConnectionManager(), intentFilter);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        Log.i(TAG, "MainApplication:" + randnum + ":" + "crashes[load]=" + crashes);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "last_crash_time[load]=" + last_crash_time);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "prevlast_crash_time[load]=" + prevlast_crash_time);
        CrashLoopGuard.appStarting = false;
    }

    /**
     * KHANDAQ (redesign stage 5): the language of Khandaq changed in the phone's settings while it runs
     * (Android 13 and later) reaches the app here. Lingver's own callback, inside super, puts its stored
     * language back; the phone's choice is taken after it, and the screens open now are drawn again in it.
     */
    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig)
    {
        final Locale before = AppLocaleHelper.lingverLocaleOrNull();
        super.onConfigurationChanged(newConfig);
        AppLocaleHelper.adoptPhoneAppLanguage(this);
        AppLocaleHelper.redrawIfLanguageMoved(before);
        AppDigits.applyNumbering(getResources());
    }

    @Override
    protected void attachBaseContext(Context base)
    {
        try
        {
            // KHANDAQ (task 16, stage 2): no profile is open yet, so the app follows the system; a profile's mode
            // comes in when its database opens (ProfileStore), and dark_mode_pref is read only by a profile from before.
            applyDarkModeFromPref(ProfileAppearance.SYSTEM);
        }
        catch (Throwable ignored)
        {
        }
        super.attachBaseContext(base);
        // KHANDAQ (22.12.2026): the folders of the app for the delete guard, before any provider or onCreate deletes.
        DeleteGuard.know(base);
        // KHANDAQ (inbox 9639): until the end of onCreate a crash goes to the system, never to a crash screen.
        CrashLoopGuard.appStarting = true;
        // KHANDAQ (crash-on-launch guard, 10389): arm the UncaughtExceptionHandler at the EARLIEST possible
        // point — here, right after super.attachBaseContext, which runs BEFORE every ContentProvider.onCreate
        // (Firebase, androidx.startup/WorkManager, our FileProviders) and before Application.onCreate. A throw
        // anywhere in that pre-onCreate window used to bounce the app silently back to the launcher with NO
        // CrashActivity (the "won't open after update" splash->exit seen on some OEM / Android-16 devices).
        armCrashHandler(base);
        try
        {
            MultiDex.install(this);
        }
        catch (Throwable ignored)
        {
        }
        warmUpMediaCodecsAsync();
    }

    // KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): while this process runs the second space, the application's
    // context gives the space's preferences and folders, as SpaceContext does for the activities and services (the
    // application's own base is left as the system made it: a receiver's context is made from it). In a process of the
    // main space each of these is the system's own.

    @Override
    public SharedPreferences getSharedPreferences(final String name, final int mode)
    {
        final SharedPreferences space = Spaces.preferences(name);
        return space != null ? space : super.getSharedPreferences(name, mode);
    }

    @Override
    public File getDir(final String name, final int mode)
    {
        final File space = Spaces.dir(getBaseContext(), name);
        return space != null ? space : super.getDir(name, mode);
    }

    @Override
    public File getCacheDir()
    {
        final File space = Spaces.cacheDir(getBaseContext());
        return space != null ? space : super.getCacheDir();
    }

    @Override
    public File getExternalFilesDir(final String type)
    {
        if (Spaces.liveId() == null)
        {
            return super.getExternalFilesDir(type);
        }
        return Spaces.externalFilesDir(getBaseContext(), type);
    }

    @Override
    public File[] getExternalFilesDirs(final String type)
    {
        if (Spaces.liveId() == null)
        {
            return super.getExternalFilesDirs(type);
        }
        final File space = Spaces.externalFilesDir(getBaseContext(), type);
        return space != null ? new File[]{space} : new File[0];
    }

    /** KHANDAQ: read the crash-counter prefs and install the process-wide UncaughtExceptionHandler.
     *  Fully guarded + idempotent, so it can be called as early as attachBaseContext and re-called from
     *  onCreate as a belt-and-suspenders guarantee. */
    private void armCrashHandler(final Context ctx)
    {
        try
        {
            final SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(ctx);
            crashes = p.getInt("crashes", 0);
            if (crashes > 10000)
            {
                crashes = 0;
                p.edit().putInt("crashes", 0).commit();
            }
            last_crash_time = p.getLong("last_crash_time", 0);
            prevlast_crash_time = p.getLong("prevlast_crash_time", 0);
        }
        catch (Throwable ignored)
        {
        }
        if (CATCH_EXCEPTIONS)
        {
            try
            {
                // KHANDAQ (inbox 9639): the system's handler is kept once; armed again, ours is not taken for it.
                final Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
                if (!(before instanceof AppCrashHandler))
                {
                    systemHandler = before;
                }
                Thread.setDefaultUncaughtExceptionHandler(new AppCrashHandler(this));
            }
            catch (Throwable ignored)
            {
            }
        }
    }

    /**
     * KHANDAQ: warm up the media codec caches on a low-priority background thread.
     * Opening a chat with media made the UI thread run ExoPlayer/media3 track selection
     * (PreloadMediaSource → MappingTrackSelector → MediaCodecUtil.getDecoderInfos) and block for >8s
     * on the MediaCodecUtil class lock held by the ExoPlayer:Playback thread → ANR ("Khandaq не
     * отвечает", and the crash-recovery screen if force-killed). The slow part is the per-codec
     * capability queries media3 does INSIDE that synchronized lock, very slow on some devices (Xiaomi).
     * Pre-populating the system codec list AND media3's own decoderInfosCache means both the playback
     * thread and the UI thread later hit the cache (brief lock, no enumeration). Started from
     * attachBaseContext() (after MultiDex.install) so it has the largest possible head start before the
     * user can navigate into a media chat.
     */
    private static void warmUpMediaCodecsAsync()
    {
        new Thread(new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                    // initialise the system codec list (parsed once, cached process-wide)
                    new android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).getCodecInfos();
                }
                catch (Throwable ignored)
                {
                }

                // populate media3's internal decoder cache for the formats ExoPlayer probes
                final String[] mimes = {
                        "audio/mp4a-latm", "audio/mpeg", "audio/opus", "audio/vorbis", "audio/raw",
                        "audio/3gpp", "audio/amr-wb", "audio/flac", "audio/ac3", "audio/eac3",
                        "video/avc", "video/hevc", "video/x-vnd.on2.vp8", "video/x-vnd.on2.vp9",
                        "video/av01", "video/mp4v-es", "video/3gpp"
                };
                for (final String mime : mimes)
                {
                    try
                    {
                        androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(mime, false, false);
                    }
                    catch (Throwable ignored)
                    {
                    }
                }
            }
        }, "khq-codec-warmup").start();
    }

    public static String run_adb_command()
    {
        try
        {
            final Process process = Runtime.getRuntime().exec(
                    "ps -w -e -T -o PID,TID,CMDLINE,CMD,PRI,NI,STAT,PCY,CPU"); // |grep -i trifa

            final BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            final StringBuilder log = new StringBuilder();
            final String separator = System.getProperty("line.separator");

            String line = "";
            log.append("=======================================");
            log.append(separator);
            log.append("=======================================");
            log.append(separator);
            log.append("=======================================");
            log.append(separator);
            log.append("PID,TID,CMDLINE,CMD,PRI,NI,STAT,PCY,CPU");
            log.append(separator);
            log.append("=======================================");
            log.append(separator);
            while ((line = bufferedReader.readLine()) != null)
            {
                log.append(line);
                log.append(separator);
            }
            log.append("=======================================");
            log.append(separator);
            log.append("=======================================");
            log.append(separator);
            log.append("=======================================");
            log.append(separator);

            return line;
        }
        catch (Exception e)
        {
            Log.i(TAG, "MainApplication:" + "EE3:" + e.getMessage());
            return null;
        }
    }

    private String grabLogcat()
    {
        try
        {
            // grep -r 'Log\.' *|sed -e 's#^.*Log..("##'|grep -v TAG|sed -e 's#",.*$##'|sort |uniq

            final Process process = Runtime.getRuntime().exec("logcat -d -v threadtime");

            final BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            final StringBuilder log = new StringBuilder();
            final String separator = System.getProperty("line.separator");

            String line = "";
            while ((line = bufferedReader.readLine()) != null)
            {
                log.append(line);
                log.append(separator);
            }

            if ((log.length() < 100) || (Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT))
            {
                // some problems with the params?
                final Process process2 = Runtime.getRuntime().exec("logcat -d");
                final BufferedReader bufferedReader2 = new BufferedReader(
                        new InputStreamReader(process2.getInputStream()));
                final StringBuilder log2 = new StringBuilder();

                String line2;
                while ((line2 = bufferedReader2.readLine()) != null)
                {
                    log2.append(line2);
                    log2.append(separator);
                }

                return log2.toString();
            }
            else
            {
                return log.toString();
            }
        }
        catch (IOException ioe)
        {
            Log.i(TAG, "MainApplication:" + randnum + ":" + "IOException when trying to read logcat.");
            return null;
        }
        catch (Exception e)
        {
            Log.i(TAG, "MainApplication:" + randnum + ":" + "Exception when trying to read logcat.");
            return null;
        }
    }

    void save_error_msg() throws IOException
    {

        String log_detailed = grabLogcat();

        try
        {
            // also save to crash file ----
            Calendar c = Calendar.getInstance();
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd_HH_mm_ss");
            String formattedDate = df.format(c.getTime());
            // KHANDAQ (audit 2026-08-20): app-PRIVATE external storage, not the shared root.
            //
            // This used to write to Environment.getExternalStorageDirectory() + "/trifa/crashes",
            // i.e. /sdcard/trifa/crashes, which on Android 5-9 (minSdk is 21) any app holding the
            // ordinary READ_EXTERNAL_STORAGE permission can read. The file is the app's whole
            // logcat plus a stack trace, and this handler fires on ANY uncaught exception —
            // including one a contact or group member can provoke with a malformed message or file
            // transfer. So a third-party app could sit and wait for a crash it might even be able
            // to trigger, and then read whatever the log happens to contain about this profile.
            //
            // getExternalFilesDir(null) is scoped to this app, so the user can still retrieve a
            // crash file from the app's own folder, but no other app can. That is what the line
            // commented out just below has said all along; it simply was not the one in use.
            // External storage can be absent or unmounted; internal is always there and is also private.
            // Losing the crash file would be worse than either. The report on the About page sends it from
            // the same folder (CrashReportFiles), so both take it from one place.
            File myDir = CrashReportFiles.dir(this);

            myDir.mkdirs();
            File myFile = new File(myDir, CrashReportFiles.CRASH_PREFIX + formattedDate + CrashReportFiles.SUFFIX);
            Log.i(TAG, "MainApplication:" + randnum + ":" + "crash file=" + myFile.getAbsolutePath());
            myFile.createNewFile();
            FileOutputStream fOut = new FileOutputStream(myFile);
            OutputStreamWriter myOutWriter = new OutputStreamWriter(fOut);
            myOutWriter.append(
                    "Errormesage:\n" + last_stack_trace_as_string + "\n\n===================================\n\n" +
                    log_detailed);
            myOutWriter.close();
            fOut.close();
            // also save to crash file ----
        }
        catch (Exception e)
        {
        }
    }

    /** The process's handler of uncaught exceptions: MainApplication.handleUncaughtException. */
    private static final class AppCrashHandler implements Thread.UncaughtExceptionHandler
    {
        private final MainApplication app;

        AppCrashHandler(final MainApplication app)
        {
            this.app = app;
        }

        @Override
        public void uncaughtException(@NonNull final Thread thread, @NonNull final Throwable e)
        {
            app.handleUncaughtException(thread, e);
        }
    }

    private void handleUncaughtException(Thread thread, Throwable e)
    {
        last_stack_trace_as_string = e.getMessage();
        boolean stack_trace_ok = false;

        try
        {
            Writer writer = new StringWriter();
            PrintWriter printWriter = new PrintWriter(writer);
            e.printStackTrace(printWriter);
            last_stack_trace_as_string = writer.toString();

            Log.i(TAG, "MainApplication:" + randnum + ":" + "stack trace ok");
            stack_trace_ok = true;
        }
        catch (Exception ee)
        {
        }
        catch (OutOfMemoryError ex2)
        {
            Log.i(TAG, "MainApplication:" + randnum + ":" + "stack trace *error*");
        }

        if (!stack_trace_ok)
        {
            try
            {
                last_stack_trace_as_string = Log.getStackTraceString(e);
                Log.i(TAG, "MainApplication:" + randnum + ":" + "stack trace ok (addon 1)");
                stack_trace_ok = true;
            }
            catch (Exception ee)
            {
            }
            catch (OutOfMemoryError ex2)
            {
                Log.i(TAG, "MainApplication:" + randnum + ":" + "stack trace *error* (addon 1)");
            }
        }

        crashes++;
        PreferenceManager.getDefaultSharedPreferences(this.getApplicationContext()).edit().putInt("crashes",
                                                                                                  crashes).commit();
        // KHANDAQ (inbox 9639): the crash screen, or the system's handler for a crash that would loop (CrashLoopGuard).
        boolean toSystem = true;
        try
        {
            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getApplicationContext());
            final String stored = prefs.getString(CrashLoopGuard.PREF_TIMES, "");
            final long now = System.currentTimeMillis();
            toSystem = CrashLoopGuard.toSystem(CrashLoopGuard.appStarting, CrashLoopGuard.inCrashScreen, stored, now);
            if (!toSystem)
            {
                prefs.edit().putString(CrashLoopGuard.PREF_TIMES, CrashLoopGuard.record(stored, now)).commit();
            }
        }
        catch (Throwable ignored)
        {
            // Unknown: the system's handler, which never loops.
        }
        Log.i(TAG, "MainApplication:" + randnum + ":" + "crash to " + (toSystem ? "the system" : "the crash screen"));

        try
        {
            save_error_msg();
        }
        catch (Exception ee)
        {
        }
        catch (OutOfMemoryError ex2)
        {
        }

        Log.i(TAG, "MainApplication:" + randnum + ":" + "crashes[set]=" + crashes);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "?:" + (prevlast_crash_time + (60 * 1000)) + " < " +
                   System.currentTimeMillis());
        Log.i(TAG, "MainApplication:" + randnum + ":" + "?:" +
                   (System.currentTimeMillis() - (prevlast_crash_time + (60 * 1000))));


        try
        {
            // try to shutdown service (but don't exit the app yet!)
            if (is_tox_started)
            {
                tox_service_fg.stop_tox_fg(false);
                tox_service_fg.stop_me(false);
            }
        }
        catch (Exception e2)
        {
            Log.i(TAG, "MainApplication:EE1:" + e2.getMessage());
            e2.printStackTrace();
        }

        // KHANDAQ (audit #19): diagnostic-only log. getRunningTasks(1) returns an EMPTY list when the tox
        // foreground-service crashes with no activity in the task stack (topActivity can also be null on
        // some OEMs). An IndexOutOfBounds/NPE here would propagate out of uncaughtException and SKIP the
        // CrashActivity + killProcess recovery below -> app hangs / won't reopen. Never let it gate recovery.
        try
        {
            ActivityManager am = (ActivityManager) this.getSystemService(ACTIVITY_SERVICE);
            List<ActivityManager.RunningTaskInfo> taskInfo = am.getRunningTasks(1);
            if (taskInfo != null && !taskInfo.isEmpty() && taskInfo.get(0).topActivity != null)
            {
                ComponentName componentInfo = taskInfo.get(0).topActivity;
                Log.i(TAG, "MainApplication:" + randnum + ":" + "componentInfo=" + componentInfo + " class=" +
                           componentInfo.getClassName());
            }
        }
        catch (Throwable ignored)
        {
        }

        try
        {
            // remove the notification
            tox_notification_cancel(this);
        }
        catch (Exception e3)
        {
            e3.printStackTrace();
        }

        TrifaToxService.is_tox_started = false;
        TrifaToxService.ToxServiceThread = null;
        TrifaToxService.orma = null;
        TrifaToxService.vfs = null;
        TrifaToxService.trifa_service_thread = null;
        // TrifaToxService.need_wakeup_now = true;
        ToxStart.stopped();

        final Thread.UncaughtExceptionHandler system = systemHandler;
        if (toSystem && system != null)
        {
            // The system says the app stopped, counts the crash and ends the process.
            system.uncaughtException(thread, e);
            return;
        }
        if (toSystem)
        {
            android.os.Process.killProcess(android.os.Process.myPid());
            System.exit(2);
        }

        Intent intent = new Intent(this, com.zoffcc.applications.trifa.CrashActivity.class);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "xx1 intent(1)=" + intent);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Log.i(TAG, "MainApplication:" + randnum + ":" + "xx1 intent(2)=" + intent);
        startActivity(intent); // show CrashActivity
        Log.i(TAG, "MainApplication:" + randnum + ":" + "xx2");
        android.os.Process.killProcess(android.os.Process.myPid());
        Log.i(TAG, "MainApplication:" + randnum + ":" + "xx3");
        System.exit(2);

    }

    private final SharedPreferences.OnSharedPreferenceChangeListener sp_change_listener = (sharedPreferences, key) -> {
        // The key is null when the preferences are cleared (Android 11 and later). KHANDAQ (task 16, stage 4): the
        // text size is the profile's now (ProfileAppearance.chooseMessageSize); global_font_size is never written.
        if (PrivacyPreference.concerns(key))
        {
            PrivacyPreference.load(sharedPreferences);
        }
        if (ChatSoundPreference.concerns(key))
        {
            ChatSoundPreference.load(sharedPreferences);
        }
        if (SoundSet.concerns(key))
        {
            SoundSet.load(sharedPreferences);
        }
        if (KhandaqVibration.concerns(key))
        {
            KhandaqVibration.load(sharedPreferences);
        }
        // KHANDAQ (task 19C, NOT-02): Show message text counted for the notifications the app makes only once the
        // main screen came back, as MainActivity read it in onCreate and onResume alone; push previews read it live.
        if (NotificationPreference.concerns(key))
        {
            NotificationPreference.load(sharedPreferences);
            // KHANDAQ (SEC-05): Off registers no push, and leaving it registers again.
            PushOff.settingsChanged(this);
        }
    };

    /**
     * KHANDAQ (sounds, 29.11): the channel of the wake notifications rings with the message sound, the Khandaq one
     * unless another was picked, under a new id that takes over the old channel's settings
     * (HelperMsgNotification.create_replacing_channel). The relay names the old id; FCM then takes the manifest's
     * default channel, which is this one.
     */
    static void ensureFcmNotificationChannel(final Context context)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O)
        {
            return;
        }
        NotificationManager nm = (NotificationManager) context.getSystemService(NOTIFICATION_SERVICE);
        if (nm == null)
        {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                org.khandaq.messenger.KhandaqPush.FCM_WAKE_CHANNEL_ID,
                context.getString(org.khandaq.messenger.R.string.notification_channel_fcm_wake),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(org.khandaq.messenger.R.string.notification_channel_fcm_wake_desc));
        channel.setSound(HelperMsgNotification.get_message_notification_sound_uri(context),
                         HelperMsgNotification.notification_sound_attributes());
        channel.enableVibration(true);
        HelperMsgNotification.create_replacing_channel(context, nm, channel,
                                                       org.khandaq.messenger.KhandaqPush.LEGACY_FCM_WAKE_CHANNEL_ID);
    }

    /** Apply AppCompat night mode and sync {@link MainActivity#PREF__dark_mode_pref}. */
    public static void applyDarkModeFromPref(final String value)
    {
        if (value == null)
        {
            return;
        }
        switch (value)
        {
            case "0":
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                MainActivity.PREF__dark_mode_pref = 0;
                break;
            case "1":
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                MainActivity.PREF__dark_mode_pref = 1;
                break;
            default:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                MainActivity.PREF__dark_mode_pref = 2;
                break;
        }
    }
}
