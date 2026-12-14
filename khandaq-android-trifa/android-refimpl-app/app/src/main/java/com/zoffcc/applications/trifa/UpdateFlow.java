package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.preference.PreferenceManager;

import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.install.InstallStateUpdatedListener;
import com.google.android.play.core.install.model.ActivityResult;
import com.google.android.play.core.install.model.InstallStatus;

import org.khandaq.messenger.BuildConfig;
import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (task 15): when the window of a new version shows on the phone, and what Update does (docs/UPDATES.md
 * sections 7 and 9). Main thread only.
 *
 * <p>The window (AirUpdateWindow) shows over the main screen only, once the main screen is in front with nothing of
 * ours over it: not when "Your ID is ready", a link's card or the battery question has just come up (the next resume
 * then), not over a sheet, a dialog or a menu (it looks again every 2 s), and not during a call, a voice recording or
 * a file transfer. The required screen (AirUpdateRequiredActivity) covers any screen with content, never the PIN,
 * first launch or a call. The dot on Settings is any decision but none.
 *
 * <p>Update: on the play channel Play's flexible flow for an offer, its immediate flow for required, when Play said it
 * has the update for this device; else Khandaq's page in the Play Store app, or on the web. A flexible update Play
 * has downloaded restarts into the new version only when nothing is busy. On the direct channel, khandaq.org.
 */
final class UpdateFlow
{
    private static final String TAG = "trifa.UpdateFlow";

    /** What became of Update on the required screen: the store that did not open, or null for Play's own flow. */
    interface Failure
    {
        void failed(@Nullable String store);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    @Nullable
    private static UpdateCheck check;
    /** The application, for what is asked with no screen in front. */
    @Nullable
    private static Context app;
    private static WeakReference<Activity> front = new WeakReference<>(null);
    @Nullable
    private static AirUpdateWindow window;
    /**
     * "Your ID is ready", a link's card, the battery question or the system's dialog of notifications came up with
     * this resume of the main screen.
     */
    private static boolean heldForAnother;
    /** Continue for now on the required screen, until the app starts again. */
    private static boolean continued;
    private static boolean polling;
    @Nullable
    private static AppUpdateManager play;
    @Nullable
    private static InstallStateUpdatedListener downloads;
    private static boolean completing;
    /** The last time AirBand said the app came to the front that a check was told of. */
    private static long foregroundSeenMs;

    private static final Runnable POLL = () -> {
        polling = false;
        final Activity activity = front.get();
        if (activity != null)
        {
            evaluate(activity);
        }
    };
    private static final Runnable COMPLETE = UpdateFlow::completeWhenIdle;

    private UpdateFlow()
    {
    }

    // ---- the check of this copy ----

    /** The check of this copy, made the first time it is asked for. */
    static UpdateCheck check(final Context context)
    {
        if (check == null)
        {
            app = context.getApplicationContext();
            check = new UpdateCheck(new UpdateState(app), setupFor(app));
            check.addListener(UpdateFlow::changed);
        }
        return check;
    }

    private static UpdateCheck.Setup setupFor(final Context app)
    {
        final UpdateCheck.Setup setup = new UpdateCheck.Setup();
        setup.keys.add(SshSig.ed25519Key(UpdateCheck.RELEASE_KEY));
        setup.channel = channelOf(app);
        setup.running = Integer.toString(BuildConfig.VERSION_CODE);
        setup.os = Integer.toString(Build.VERSION.SDK_INT);
        final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
            final Thread thread = new Thread(r, "khandaq-update");
            thread.setDaemon(true);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
        setup.work = work;
        setup.main = MAIN::post;
        setup.scheduler = new UpdateCheck.Scheduler()
        {
            @Override
            public void schedule(final Runnable task, final long delayMs)
            {
                MAIN.postDelayed(task, delayMs);
            }

            @Override
            public void cancel(final Runnable task)
            {
                MAIN.removeCallbacks(task);
            }
        };
        setup.network = new UpdateCheck.Network()
        {
            @Override
            public boolean online()
            {
                return UpdateFlow.online(app);
            }

            @Override
            public UpdateCheck.Route route()
            {
                return UpdateFlow.route(app);
            }
        };
        if (UpdatePolicy.PLAY.equals(setup.channel))
        {
            setup.store = (build, required, listener) -> PlayAvailability.ask(playOf(app), build,
                                                                              PlayAvailability.typeFor(required), MAIN,
                                                                              listener);
        }
        setup.inFront = AirBand::inFront;
        return setup;
    }

    /**
     * The channel of this copy (docs/UPDATES.md sections 2.2 and 12.6): play when Google Play installed it; direct
     * when anything else did and it is signed with the Play App Signing certificate, as the APK on khandaq.org is, which
     * then installs over it; none in a debug build, or for a copy signed with any other key (a tester's APK, a build of
     * the upload key), which never checks: the APK of the site would not install over it.
     */
    @Nullable
    static String channelOf(final Context context)
    {
        return channelFor(BuildConfig.DEBUG, installerOf(context), signingCertificatesOf(context));
    }

    /**
     * The rule of channelOf, on what it reads: certificates are those of the copy's signing history, SHA-256 of each in
     * lower-case hex, the one it is signed with last (a copy whose key was rotated keeps the ones before).
     */
    @Nullable
    static String channelFor(final boolean debug, @Nullable final String installer, final List<String> certificates)
    {
        if (debug)
        {
            return null;
        }
        if (UpdateCheck.PLAY_INSTALLER.equals(installer))
        {
            return UpdatePolicy.PLAY;
        }
        return certificates.contains(UpdateCheck.PLAY_SIGNING_CERTIFICATE) ? UpdatePolicy.DIRECT : null;
    }

    /**
     * The certificates this copy is signed with: its signing history from Android 9 (the one it is signed with last,
     * and those before it when its key was rotated), its signer before. Empty when it has more than one signer, or
     * when the system does not say: such a copy has no direct channel.
     */
    @SuppressWarnings("deprecation") // GET_SIGNATURES and signatures are the only way before Android 9
    static List<String> signingCertificatesOf(final Context context)
    {
        try
        {
            final PackageManager packages = context.getPackageManager();
            final Signature[] signed;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            {
                final PackageInfo info = packages.getPackageInfo(context.getPackageName(),
                                                                 PackageManager.GET_SIGNING_CERTIFICATES);
                final SigningInfo signing = info.signingInfo;
                if (signing == null || signing.hasMultipleSigners())
                {
                    return Collections.emptyList();
                }
                signed = signing.getSigningCertificateHistory();
            }
            else
            {
                final PackageInfo info = packages.getPackageInfo(context.getPackageName(),
                                                                 PackageManager.GET_SIGNATURES);
                signed = info.signatures != null && info.signatures.length == 1 ? info.signatures : null;
            }
            if (signed == null)
            {
                return Collections.emptyList();
            }
            final MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            final List<String> found = new ArrayList<>();
            for (final Signature signature : signed)
            {
                final StringBuilder hex = new StringBuilder(64);
                for (final byte b : sha256.digest(signature.toByteArray()))
                {
                    hex.append(String.format(Locale.ROOT, "%02x", b));
                }
                found.add(hex.toString());
            }
            return found;
        }
        catch (PackageManager.NameNotFoundException | NoSuchAlgorithmException | RuntimeException e)
        {
            return Collections.emptyList();
        }
    }

    @Nullable
    @SuppressWarnings("deprecation") // getInstallerPackageName is the only way before Android 11
    private static String installerOf(final Context context)
    {
        try
        {
            final PackageManager packages = context.getPackageManager();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            {
                final InstallSourceInfo source = packages.getInstallSourceInfo(context.getPackageName());
                return source.getInstallingPackageName();
            }
            return packages.getInstallerPackageName(context.getPackageName());
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /** False only when the system says there is no network. */
    private static boolean online(final Context app)
    {
        try
        {
            final ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
            return connectivity == null || connectivity.getActiveNetwork() != null;
        }
        catch (RuntimeException e)
        {
            // Not allowed to ask: the request itself will tell.
            return true;
        }
    }

    /** The proxy Tox talks through (the own SOCKS5 proxy, else Orbot); none at all for an own proxy without an address. */
    private static UpdateCheck.Route route(final Context app)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        final boolean ownEnabled = prefs.getBoolean(SocksProxy.PREF_OWN_ENABLED, false);
        final SocksProxy own = SocksProxy.own(ownEnabled, prefs.getString(SocksProxy.PREF_OWN_HOST, ""),
                                              prefs.getString(SocksProxy.PREF_OWN_PORT, SocksProxy.DEFAULT_OWN_PORT));
        if (ownEnabled && own == null)
        {
            return UpdateCheck.Route.refused();
        }
        // The settings as they are now, not as this run of Tox read them at its start.
        return UpdateCheck.Route.through(own != null ? own.javaProxy()
                                                     : KhandaqPushCapability.relayProxy(MainActivity.PREF__orbot_enabled));
    }

    private static AppUpdateManager playOf(final Context context)
    {
        if (play == null)
        {
            play = AppUpdateManagerFactory.create(context.getApplicationContext());
        }
        return play;
    }

    // ---- the screens (from AirBand and MainActivity) ----

    /**
     * The app came to the front: a check that is due follows. After the callbacks of the start, so that nothing of the
     * check is on the way to the first frame; an update never takes the app down.
     */
    private static void foreground(final Activity activity)
    {
        final Context context = activity.getApplicationContext();
        MAIN.post(() -> {
            try
            {
                check(context).foreground();
            }
            catch (RuntimeException e)
            {
                Log.w(TAG, "foreground: " + e);
            }
        });
    }

    /** A screen of the app resumed (AirBand). The main screen waits for mainReady. */
    static void resumed(final Activity activity)
    {
        if (activity.getClass().getName().startsWith("com.google.android.play."))
        {
            // Play Core's own window, which starts Play's flow: the screen under it stays the one in front.
            return;
        }
        // AirBand stamps each time the app comes to the front, and not for a screen recreated for a new theme or
        // language; onActivityStarted ran before this.
        final long since = AirBand.foregroundSinceMs();
        if (since != foregroundSeenMs)
        {
            foregroundSeenMs = since;
            foreground(activity);
        }
        front = new WeakReference<>(activity);
        if (!(activity instanceof MainActivity))
        {
            try
            {
                evaluate(activity);
            }
            catch (RuntimeException e)
            {
                Log.w(TAG, "resumed: " + e);
            }
        }
    }

    static void paused(final Activity activity)
    {
        if (front.get() == activity)
        {
            front = new WeakReference<>(null);
        }
    }

    /**
     * The main screen is in front and the pages of its resume are decided (MainActivity.onResume): another of ours
     * came up with it when anotherCameUp, and the window waits for the next resume.
     */
    static void mainReady(final MainActivity activity, final boolean anotherCameUp)
    {
        if (front.get() != activity)
        {
            return;
        }
        heldForAnother = anotherCameUp;
        try
        {
            evaluate(activity);
        }
        catch (RuntimeException e)
        {
            Log.w(TAG, "mainReady: " + e);
        }
    }

    /** Check for updates in About. */
    static void checkByHand(final Context context)
    {
        check(context).checkNow();
    }

    /** Continue for now on the required screen. */
    static void continueForNow()
    {
        continued = true;
    }

    private static void changed(final boolean manualConcluded)
    {
        showDot();
        final UpdateCheck c = check;
        if (c != null && c.storeDownloaded())
        {
            completeWhenIdle();
        }
        final Activity activity = front.get();
        if (activity == null)
        {
            return;
        }
        if (activity instanceof AirUpdateRequiredActivity)
        {
            ((AirUpdateRequiredActivity) activity).changed();
            return;
        }
        if (manualConcluded)
        {
            showByHand(activity);
            return;
        }
        evaluate(activity);
    }

    /** What the person asked for: the window of the version on offer, busy or not (Update waits for it). */
    private static void showByHand(final Activity activity)
    {
        final UpdateCheck c = check(activity);
        final UpdatePolicy.Decision decision = c.decide(false, true);
        if (decision.action == UpdatePolicy.Action.REQUIRED && !continued)
        {
            AirUpdateRequiredActivity.open(activity);
        }
        else if (decision.action == UpdatePolicy.Action.PROMPT && (window == null || !window.showing()))
        {
            window = AirUpdateWindow.show(activity, c, decision);
            if (window != null)
            {
                c.markShown();
            }
        }
    }

    /** Decides for the screen in front, and shows what is due. */
    static void evaluate(final Activity activity)
    {
        final UpdateCheck c = check;
        if (c == null || !c.supported() || activity.isFinishing() || activity.isDestroyed())
        {
            return;
        }
        showDot();
        if (c.storePending())
        {
            // Play answers within 10 s; an offer it would refuse is not shown in the meantime.
            pollLater();
            return;
        }
        final UpdatePolicy.Decision decision = c.decide(UpdateBusy.busy(activity, activity), false);
        if (decision.action == UpdatePolicy.Action.REQUIRED)
        {
            if (!continued && AirBand.screenOf(activity) == AirBandRule.Screen.CONTENT)
            {
                if (window != null && window.showing())
                {
                    window.dismiss();
                }
                AirUpdateRequiredActivity.open(activity);
            }
            return;
        }
        if ("busy".equals(decision.why) || "required-busy".equals(decision.why))
        {
            // The window comes when the call, the recording or the transfer ends; over the main screen only, the
            // required screen over any.
            if (activity instanceof MainActivity || "required-busy".equals(decision.why))
            {
                pollLater();
            }
            return;
        }
        if (decision.action != UpdatePolicy.Action.PROMPT || !(activity instanceof MainActivity) || heldForAnother
            || (window != null && window.showing()))
        {
            return;
        }
        if (!activity.hasWindowFocus())
        {
            // A sheet, a dialog or a menu of the app is over the main screen.
            pollLater();
            return;
        }
        window = AirUpdateWindow.show(activity, c, decision);
        if (window != null)
        {
            c.markShown();
        }
    }

    private static void pollLater()
    {
        if (!polling)
        {
            polling = true;
            MAIN.postDelayed(POLL, AirUpdateWindow.POLL_MS);
        }
    }

    /** The dot on Settings: a version is out for this copy, whatever became of its window. */
    private static void showDot()
    {
        final UpdateCheck c = check;
        final MainActivity main = MainActivity.main_activity_s;
        if (c == null || main == null || main.isFinishing())
        {
            return;
        }
        // The Settings button in the header of the main screen (AirFragment); the bottom navigation is never shown.
        final View settings = main.findViewById(R.id.air_settings);
        if (settings == null)
        {
            return;
        }
        final UpdatePolicy.Entry entry = c.entry();
        final boolean offer = entry != null && c.decide(false, false).action != UpdatePolicy.Action.NONE;
        markSettings(settings, offer ? main.getString(R.string.air_update_available, entry.version) : null);
    }

    /** The dot of a version on offer on the Settings button, in ink, as on iOS; null takes it away. */
    static void markSettings(final View settings, @Nullable final CharSequence offer)
    {
        final Resources res = settings.getResources();
        markSettings(settings, res.getString(R.string.tab_settings), offer, AirUi.color(settings.getContext(),
                                                                                         R.color.kq_ink),
                     res.getDimensionPixelSize(R.dimen.kq_size_dot), res.getDimensionPixelSize(R.dimen.kq_size_icon));
    }

    /**
     * The dot, side across, at the top end corner of the icon (icon across, in the middle of the button), mirrored in
     * Arabic; offer is said after the button's name. Null takes the dot away.
     */
    static void markSettings(final View settings, final CharSequence name, @Nullable final CharSequence offer,
                             final int ink, final int side, final int icon)
    {
        final Object kept = settings.getTag(R.id.air_update_dot);
        if (kept instanceof Drawable)
        {
            settings.getOverlay().remove((Drawable) kept);
            settings.setTag(R.id.air_update_dot, null);
        }
        if (offer == null)
        {
            settings.setContentDescription(name);
            settings.invalidate();
            return;
        }
        final GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(ink);
        dot.setSize(side, side);
        settings.setTag(R.id.air_update_dot, dot);
        settings.getOverlay().add(dot);
        placeDot(settings, dot, icon);
        if (settings.getTag(R.id.air_update_dot_layout) == null)
        {
            // Placed again whenever the button is laid out (the first layout, a new size, a new direction).
            final View.OnLayoutChangeListener again = (v, l, t, r, b, ol, ot, or, ob) -> {
                final Object current = v.getTag(R.id.air_update_dot);
                if (current instanceof Drawable)
                {
                    placeDot(v, (Drawable) current, icon);
                }
            };
            settings.addOnLayoutChangeListener(again);
            settings.setTag(R.id.air_update_dot_layout, again);
        }
        settings.setContentDescription(name + ". " + offer);
    }

    private static void placeDot(final View settings, final Drawable dot, final int icon)
    {
        final int side = dot.getIntrinsicWidth();
        final boolean rtl = ViewCompat.getLayoutDirection(settings) == ViewCompat.LAYOUT_DIRECTION_RTL;
        final int centreX = settings.getWidth() / 2;
        final int top = settings.getHeight() / 2 - icon / 2 - side / 4;
        final int left = rtl ? centreX - icon / 2 - side + side / 4 : centreX + icon / 2 - side / 4;
        dot.setBounds(left, top, left + side, top + side);
        settings.invalidate();
    }

    // ---- Update ----

    /**
     * Update, pressed for decision on activity. failure hears, on the required screen, a store that did not open, or
     * Play's flow that ended without the update; the window has none, and then a store that does not open is said
     * from below.
     */
    static void update(final Activity activity, final UpdatePolicy.Decision decision, @Nullable final Failure failure)
    {
        final UpdateCheck c = check(activity);
        if (UpdateBusy.busy(activity, activity))
        {
            return;
        }
        final boolean required = decision.action == UpdatePolicy.Action.REQUIRED;
        if (!UpdatePolicy.PLAY.equals(c.channel()))
        {
            if (!StorePage.openWeb(activity, StorePage.DIRECT_PAGE))
            {
                storeFailed(activity, "khandaq.org", failure);
            }
            return;
        }
        final AppUpdateInfo info = c.takeStoreInfo();
        if (info == null)
        {
            openPlayPage(activity, failure);
            return;
        }
        PlayAvailability.startFlow(playOf(activity), info, activity, PlayAvailability.typeFor(required), code -> {
            // A fresh answer for the next press: Play's answer starts one flow only.
            c.askStore();
            if (code == Activity.RESULT_OK)
            {
                if (!required)
                {
                    watchDownload(activity);
                }
                return;
            }
            if (code == ActivityResult.RESULT_IN_APP_UPDATE_FAILED)
            {
                openPlayPage(activity, failure);
            }
            else if (failure != null)
            {
                // The immediate flow was left without the update: the required screen stays, with the Play page.
                failure.failed(null);
            }
        });
    }

    private static void openPlayPage(final Activity activity, @Nullable final Failure failure)
    {
        if (!StorePage.openPlay(activity))
        {
            storeFailed(activity, "Google Play", failure);
        }
    }

    private static void storeFailed(final Activity activity, final String store, @Nullable final Failure failure)
    {
        if (failure != null)
        {
            failure.failed(store);
            return;
        }
        AirSheet.tell(activity, activity.getString(R.string.air_update_title),
                      activity.getString(R.string.air_update_store_failed, store));
    }

    /** Play downloads the flexible update; once it has, the restart into it waits until nothing is busy. */
    private static void watchDownload(final Context context)
    {
        final AppUpdateManager manager = playOf(context);
        if (downloads != null)
        {
            return;
        }
        downloads = state -> {
            final int status = state.installStatus();
            if (status == InstallStatus.DOWNLOADED)
            {
                completeWhenIdle();
            }
            if (status == InstallStatus.DOWNLOADED || status == InstallStatus.FAILED
                || status == InstallStatus.CANCELED || status == InstallStatus.INSTALLED)
            {
                final InstallStateUpdatedListener listener = downloads;
                downloads = null;
                if (listener != null)
                {
                    manager.unregisterListener(listener);
                }
            }
        };
        manager.registerListener(downloads);
    }

    /** completeUpdate, which restarts into the new version, once no call, recording or transfer is cut by it. */
    private static void completeWhenIdle()
    {
        if (completing || play == null || app == null)
        {
            return;
        }
        if (UpdateBusy.busy(app, front.get()))
        {
            MAIN.removeCallbacks(COMPLETE);
            MAIN.postDelayed(COMPLETE, AirUpdateWindow.POLL_MS);
            return;
        }
        completing = true;
        Log.i(TAG, "Play downloaded the update: restarting into it");
        play.completeUpdate().addOnFailureListener(e -> {
            completing = false;
            Log.i(TAG, "completeUpdate failed: " + e.getClass().getSimpleName());
        });
    }
}
