package com.zoffcc.applications.trifa;

import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.play.core.appupdate.AppUpdateInfo;

import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 15): the update check of the phone (docs/UPDATES.md sections 6 and 7), as the desktop's UpdateCheck.
 *
 * <p>When: 60 to 180 s after the app first comes to the front in a run, and 3 to 10 s after it comes back, each only
 * when a day has passed since the last check that went through, or 6 h give or take 30 % since one that failed; and at
 * once when the person presses Check for updates, whatever the switch. Never in the background: no WorkManager, no
 * alarm, no push, and a check that comes due while the app is away waits for its return. Offline, or with a proxy set
 * without an address or a port, nothing is sent. One check at a time.
 *
 * <p>What: UpdateFetch's GET of the signed manifest, If-Modified-Since the serial of the file held, and with 200 its
 * signature; the signature is verified before one byte is read as JSON, and a serial below the highest verified before
 * is refused. The verified file is kept (UpdateState) and verified again at the next start. Nothing that fails here
 * ever blocks the app: with no verified manifest, decide says none.
 *
 * <p>The state lives on the main thread; the request and the files go to the work executor. Setup holds everything a
 * check depends on, so UpdateCheckTest runs it on the JVM with a server on 127.0.0.1, a throwaway key and a clock.
 */
final class UpdateCheck
{
    private static final String TAG = "trifa.UpdateCheck";

    /**
     * The release key, the one that signs every update manifest and every desktop download: the releaseKeyBlob of
     * khandaq-desktop/src/net/updatemanifest.cpp. scripts/check-desktop-update-key.py holds it to the published key.
     */
    static final String RELEASE_KEY = "AAAAC3NzaC1lZDI1NTE5AAAAIDheQRznnRA4AQiY08DM/G90vhYEIC82Nfdwig4S4aGk";
    /** The installer of an install from Google Play: such a copy is on the play channel. */
    static final String PLAY_INSTALLER = "com.android.vending";
    /**
     * KHANDAQ (SYS-07, 14.12.2026): the Play App Signing certificate, the SHA-256 of its DER in lower-case hex. Google
     * Play signs every copy it installs with it, and the APK on khandaq.org is Google Play's own: a copy signed with it
     * that anything but Google Play installed is on the direct channel, as that APK installs over it. The first
     * certificate of khandaq.org's assetlinks.json; scripts/check-desktop-update-key.py holds it to
     * scripts/site_apk.py CERTIFICATE, the only one the site publishes an APK of.
     */
    static final String PLAY_SIGNING_CERTIFICATE = "f6fad4e95decc59bb9df36710bf188a19de9b2a62ecf70980820eefc2cc7842a";
    static final long DAY_SECONDS = 24L * 3600L;
    static final long RETRY_SECONDS = 6L * 3600L;

    /** What About says of the last check. */
    enum Status
    {
        IDLE,
        CHECKING,
        LATEST,
        AVAILABLE,
        FAILED,
        /** The check asked for in About found no network and sent nothing. */
        OFFLINE,
    }

    interface Listener
    {
        /** Something decide depends on changed; manualConcluded: a check the person asked for went through. */
        void changed(boolean manualConcluded);
    }

    interface Network
    {
        /** False when the system says there is no network: the check is skipped, neither a success nor a failure. */
        boolean online();

        Route route();
    }

    /** The way of a request: through a proxy, directly (proxy null), or none at all. */
    static final class Route
    {
        final boolean refused;
        @Nullable
        final Proxy proxy;

        private Route(final boolean refused, @Nullable final Proxy proxy)
        {
            this.refused = refused;
            this.proxy = proxy;
        }

        static Route through(@Nullable final Proxy proxy)
        {
            return new Route(false, proxy);
        }

        /** A proxy is set without an address or a port: nothing is sent around it. */
        static Route refused()
        {
            return new Route(true, null);
        }
    }

    interface Scheduler
    {
        void schedule(Runnable task, long delayMs);

        void cancel(Runnable task);
    }

    /** Play's own answer (PlayAvailability); required asks about the immediate flow. */
    interface StoreQuestion
    {
        void ask(long entryBuild, boolean required, PlayAvailability.Listener listener);
    }

    static final class Setup
    {
        String manifestUrl = UpdatePolicy.MANIFEST_URL;
        String signatureUrl = UpdatePolicy.SIGNATURE_URL;
        /** The keys a manifest may be signed by, 32 bytes each: the release key only in the app. */
        final List<byte[]> keys = new ArrayList<>();
        SshSig.Verifier verifier = SshSig.NATIVE;
        /**
         * play or direct; null when this copy has no channel (a debug build, or a copy signed with a key the APK on
         * khandaq.org would not install over): it never checks.
         */
        @Nullable
        String channel;
        /** The running versionCode, as text. */
        String running;
        /** The API level of the device, as text. */
        String os;
        int timeoutMs = UpdateFetch.TIMEOUT_MS;
        LongSupplier clock = () -> System.currentTimeMillis() / 1000L;
        Executor work;
        Executor main;
        Scheduler scheduler;
        Network network;
        /** Null where only the manifest decides: every channel but play. */
        @Nullable
        StoreQuestion store;
        /** A screen of the app is in front: a scheduled check that finds the app away waits for its return. */
        BooleanSupplier inFront = () -> true;
        Random random = new Random();
        long startEarliestMs = 60_000L;
        long startLatestMs = 180_000L;
        long foregroundEarliestMs = 3_000L;
        long foregroundLatestMs = 10_000L;
    }

    private final UpdateState state;
    private final Setup setup;
    private final List<Listener> listeners = new ArrayList<>();
    private final Runnable scheduled = this::scheduledCheck;
    @Nullable
    private byte[] seed;
    /** The last verified manifest, or null. */
    @Nullable
    private UpdatePolicy.Manifest latest;
    /** When it was last fetched and verified; -1 for never. */
    private long fetchedAt = -1L;
    private boolean checking;
    private boolean restored;
    private boolean shown;
    /** The app has been in front in this run: the next return is not the start. */
    private boolean started;
    private Status status = Status.IDLE;

    // Play's answer, for the entry of the build it was asked about.
    private UpdatePolicy.Store store = UpdatePolicy.Store.UNKNOWN;
    private long storeBuild = -1L;
    private boolean storePending;
    @Nullable
    private AppUpdateInfo storeInfo;
    private boolean storeDownloaded;

    UpdateCheck(final UpdateState state, final Setup setup)
    {
        this.state = state;
        this.setup = setup;
    }

    /** This copy checks at all: it has a channel. */
    boolean supported()
    {
        return setup.channel != null;
    }

    @Nullable
    String channel()
    {
        return setup.channel;
    }

    String running()
    {
        return setup.running;
    }

    void addListener(final Listener listener)
    {
        if (!listeners.contains(listener))
        {
            listeners.add(listener);
        }
    }

    void removeListener(final Listener listener)
    {
        listeners.remove(listener);
    }

    private void notifyListeners(final boolean manualConcluded)
    {
        for (final Listener listener : new ArrayList<>(listeners))
        {
            listener.changed(manualConcluded);
        }
    }

    private long now()
    {
        return setup.clock.getAsLong();
    }

    /**
     * Reads the kept manifest on the work executor, verified again: a file changed on the disk is dropped, as is one
     * older than the serial verified before. Once, before anything else is asked of the check.
     */
    void restore()
    {
        if (restored || !supported())
        {
            return;
        }
        restored = true;
        setup.work.execute(() -> {
            final byte[] madeSeed = state.seed();
            final byte[][] kept = state.hasCache() ? state.readCache() : null;
            UpdatePolicy.Manifest verified = kept == null ? null : verify(kept[0], kept[1]);
            final long seenSerial = state.serial();
            if (state.hasCache() && (verified == null || !UpdatePolicy.serialOk(verified.serial, seenSerial)))
            {
                Log.w(TAG, "the kept manifest does not verify, it is dropped");
                state.dropCache();
                verified = null;
            }
            final UpdatePolicy.Manifest read = verified;
            // The time of a fetch belongs to the file it fetched.
            final long keptAt = read != null && read.serial == seenSerial ? state.fetchedAt() : -1L;
            setup.main.execute(() -> {
                seed = madeSeed;
                if (read == null || (latest != null && latest.serial >= read.serial))
                {
                    // Nothing kept, or a check of this run went through first.
                    return;
                }
                latest = read;
                fetchedAt = keptAt;
                Log.i(TAG, "the kept manifest " + read.serial + " verifies");
                if (hasOffer())
                {
                    status = Status.AVAILABLE;
                }
                askStore();
                notifyListeners(false);
            });
        });
    }

    /**
     * The app came to the front: a check that is due runs later, 60 to 180 s after the first time in this run, 3 to 10
     * s after a return. Due is the same rule at the start as on a return (docs/UPDATES.md section 6): the process of a
     * phone starts again often.
     */
    void foreground()
    {
        if (!supported())
        {
            return;
        }
        restore();
        final boolean first = !started;
        started = true;
        if (!first)
        {
            // Play may have downloaded a flexible update in the meantime.
            askStore();
        }
        if (checking || !state.auto() || !due())
        {
            return;
        }
        setup.scheduler.cancel(scheduled);
        setup.scheduler.schedule(scheduled, first ? between(setup.startEarliestMs, setup.startLatestMs)
                                                  : between(setup.foregroundEarliestMs, setup.foregroundLatestMs));
    }

    private long between(final long earliest, final long latest)
    {
        return earliest + (long) (setup.random.nextDouble() * (latest - earliest + 1));
    }

    private void scheduledCheck()
    {
        if (setup.inFront.getAsBoolean() && state.auto() && due())
        {
            check(false);
        }
    }

    /** Check for updates in About: at once, with the switch off too. */
    void checkNow()
    {
        check(true);
    }

    /** A day since the last check that went through, and the wait after a failed one is over. */
    boolean due()
    {
        final long at = now();
        final long last = state.lastCheck();
        // A clock set back puts the last check in the future: that is a day gone as well.
        final long since = at - last;
        if (last >= 0 && since >= 0 && since < DAY_SECONDS)
        {
            return false;
        }
        // The wait after a failure is kept: the process of a phone starts again often.
        final long failedAt = state.failedAt();
        final long sinceFailure = at - failedAt;
        return failedAt < 0 || sinceFailure < 0 || sinceFailure >= state.retryAfter();
    }

    boolean checking()
    {
        return checking;
    }

    Status status()
    {
        return status;
    }

    boolean auto()
    {
        return state.auto();
    }

    void setAuto(final boolean on)
    {
        state.setAuto(on);
    }

    private void check(final boolean manual)
    {
        if (!supported() || checking)
        {
            return;
        }
        restore();
        if (!setup.network.online())
        {
            Log.i(TAG, "skipped: no network");
            if (manual)
            {
                status = Status.OFFLINE;
                notifyListeners(false);
            }
            return;
        }
        final Route route = setup.network.route();
        if (route.refused)
        {
            Log.i(TAG, "skipped: the proxy in the settings has no address or port");
            status = Status.FAILED;
            notifyListeners(false);
            return;
        }
        checking = true;
        status = Status.CHECKING;
        notifyListeners(false);
        // Only the file this copy verified is asked about, by its own signed serial: every copy that holds it asks
        // alike.
        final long cached = latest != null ? latest.serial : 0L;
        final long highest = state.serial();
        setup.work.execute(() -> {
            final UpdateFetch.Result result = UpdateFetch.fetch(UpdateFetch.client(route.proxy, setup.timeoutMs),
                                                                setup.manifestUrl, setup.signatureUrl, cached);
            UpdatePolicy.Manifest read = null;
            String why = result.why;
            if (result.kind == UpdateFetch.Kind.FETCHED)
            {
                read = verify(result.manifest, result.signature);
                if (read == null)
                {
                    why = "the manifest is not signed by the release key, or not one the app reads";
                }
                else if (!UpdatePolicy.serialOk(read.serial, highest))
                {
                    // Signed all the same: served again by a stale cache, or by whoever would keep the app from
                    // hearing of a newer release. Nothing of it is kept.
                    why = "the signed manifest " + read.serial + " is older than " + highest + ", verified before";
                    read = null;
                }
                else if (!state.writeCache(result.manifest, result.signature))
                {
                    Log.w(TAG, "cannot keep the manifest");
                }
            }
            final UpdatePolicy.Manifest verified = read;
            final String failure = why;
            setup.main.execute(() -> concluded(result.kind, verified, failure, manual));
        });
    }

    /** The signature first, by one of the keys: not one byte of an unsigned file is read as JSON. */
    @Nullable
    UpdatePolicy.Manifest verify(final byte[] manifest, final byte[] signature)
    {
        for (final byte[] key : setup.keys)
        {
            if (SshSig.verify(manifest, signature, key, UpdatePolicy.NAMESPACE, setup.verifier))
            {
                return UpdatePolicy.read(manifest);
            }
        }
        return null;
    }

    private void concluded(final UpdateFetch.Kind kind, @Nullable final UpdatePolicy.Manifest read,
                           @Nullable final String why, final boolean manual)
    {
        checking = false;
        if (kind == UpdateFetch.Kind.UNCHANGED && latest == null)
        {
            fail("304 to a file this copy does not hold");
            return;
        }
        if (kind == UpdateFetch.Kind.FAILED || (kind == UpdateFetch.Kind.FETCHED && read == null))
        {
            fail(why);
            return;
        }
        if (read != null)
        {
            for (final String dropped : read.dropped)
            {
                Log.w(TAG, "passed over " + dropped);
            }
            latest = read;
        }
        keep(now());
        status = hasOffer() ? Status.AVAILABLE : Status.LATEST;
        Log.i(TAG, "checked: " + decide(false, true).why + " on " + setup.channel);
        askStore();
        notifyListeners(manual);
    }

    private void keep(final long when)
    {
        fetchedAt = when;
        // The highest build of this channel a verified manifest has shown: an old signed file served again never
        // takes anyone back.
        String seen = null;
        final UpdatePolicy.Entry entry = entry();
        if (entry != null)
        {
            long[] highest = entry.axis;
            final long[] kept = UpdatePolicy.parseBuild(state.seen(setup.channel));
            if (kept != null && UpdatePolicy.compare(kept, highest) > 0)
            {
                highest = kept;
            }
            seen = UpdatePolicy.axisText(UpdatePolicy.ANDROID, highest);
        }
        state.kept(latest.serial, when, setup.channel, seen);
    }

    private void fail(@Nullable final String why)
    {
        checking = false;
        // 6 h give or take 30 %: phones that went offline together do not come back together.
        final long spread = RETRY_SECONDS * 3 / 10;
        state.failed(now(), RETRY_SECONDS - spread + (long) (setup.random.nextDouble() * (2 * spread + 1)));
        status = Status.FAILED;
        Log.w(TAG, "failed: " + why);
        notifyListeners(false);
    }

    /** The entry of this copy's channel in the last verified manifest; null for none. */
    @Nullable
    UpdatePolicy.Entry entry()
    {
        if (latest == null || setup.channel == null)
        {
            return null;
        }
        final UpdatePolicy.Platform group = latest.platforms.get(UpdatePolicy.ANDROID);
        return group == null ? null : group.channels.get(setup.channel);
    }

    private UpdatePolicy.Situation situation(final boolean busy, final boolean manual, final boolean withStore)
    {
        final UpdatePolicy.Situation made = new UpdatePolicy.Situation();
        made.manifest = latest;
        made.fetchedAt = fetchedAt;
        made.now = now();
        made.platform = UpdatePolicy.ANDROID;
        made.channel = setup.channel;
        made.running = setup.running;
        made.os = setup.os;
        made.seed = seed;
        made.highestSeen = setup.channel == null ? null : state.seen(setup.channel);
        // "build until", for the one version Later was last pressed for.
        final String put = setup.channel == null ? null : state.later(setup.channel);
        final int space = put == null ? -1 : put.indexOf(' ');
        if (space > 0)
        {
            try
            {
                made.laterUntil.put(put.substring(0, space), Long.parseLong(put.substring(space + 1)));
            }
            catch (NumberFormatException ignored)
            {
                // Not one this app wrote: no Later.
            }
        }
        made.shownThisSession = shown;
        made.busy = busy;
        made.manual = manual;
        final UpdatePolicy.Entry entry = entry();
        made.store = withStore && entry != null && entry.axis[0] == storeBuild ? store : UpdatePolicy.Store.UNKNOWN;
        return made;
    }

    /** What the app does now, with the last verified manifest and Play's answer. */
    UpdatePolicy.Decision decide(final boolean busy, final boolean manual)
    {
        return UpdatePolicy.decide(situation(busy, manual, true));
    }

    /** A version the person can update to now when they ask: decide(false, true) offers one. */
    boolean hasOffer()
    {
        final UpdatePolicy.Action action = decide(false, true).action;
        return action == UpdatePolicy.Action.PROMPT || action == UpdatePolicy.Action.REQUIRED;
    }

    /** Later for the version on offer: no window for it until the interval of its kind is over. */
    void later(final String kind)
    {
        final UpdatePolicy.Entry entry = entry();
        if (entry == null || setup.channel == null)
        {
            return;
        }
        final long until = UpdatePolicy.laterUntil(kind, entry.remindHours, now());
        state.setLater(setup.channel, UpdatePolicy.axisText(UpdatePolicy.ANDROID, entry.axis), until);
        Log.i(TAG, "Later for " + entry.version + " until " + until);
        notifyListeners(false);
    }

    /** The window showed in this run. */
    void markShown()
    {
        shown = true;
    }

    // ---- Play ----

    /** Play is being asked: the window waits for its answer, which comes within PlayAvailability.TIMEOUT_MS. */
    boolean storePending()
    {
        return storePending;
    }

    /** Play's answer for the entry on offer, which starts its flow once; null when there is none to use. */
    @Nullable
    AppUpdateInfo takeStoreInfo()
    {
        final UpdatePolicy.Entry entry = entry();
        if (entry == null || entry.axis[0] != storeBuild || store != UpdatePolicy.Store.AVAILABLE)
        {
            return null;
        }
        final AppUpdateInfo info = storeInfo;
        storeInfo = null;
        return info;
    }

    /** Play has downloaded a flexible update, which waits for completeUpdate. */
    boolean storeDownloaded()
    {
        return storeDownloaded;
    }

    /** Asks Play about the play entry when it is above the running build; a question at a time. */
    void askStore()
    {
        final UpdatePolicy.Entry entry = entry();
        final long[] running = UpdatePolicy.parseBuild(setup.running);
        if (setup.store == null || storePending || entry == null || running == null
            || UpdatePolicy.compare(entry.axis, running) <= 0)
        {
            return;
        }
        final long build = entry.axis[0];
        // The flow the action would need, whatever Play says: immediate for required, flexible for an offer.
        final boolean required = UpdatePolicy.decide(situation(false, true, false)).action == UpdatePolicy.Action.REQUIRED;
        storePending = true;
        setup.store.ask(build, required, answer -> {
            storePending = false;
            store = answer.store;
            storeBuild = build;
            storeInfo = answer.info;
            storeDownloaded = answer.downloaded;
            notifyListeners(false);
        });
    }
}
