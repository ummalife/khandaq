package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

import org.khandaq.messenger.BuildConfig;

import java.util.concurrent.TimeUnit;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md 2): after an update and after a restart of the phone, whether
 * Khandaq starts by itself, asks the person to open it, or does neither, by facts on disk alone: no Keystore and no
 * database, so that a receiver can ask in its few seconds and a test can ask every row. The first row that holds
 * answers. Since commit 8 the last row starts it.
 */
final class StartGate
{
    /** A profile whose Tox did not run for longer than this is not in use on this phone. */
    static final long UNUSED_MS = TimeUnit.DAYS.toMillis(30L);
    /** When Tox ran last, by the phone's clock, noted once a day. No older version wrote it. */
    static final String PREF_TOX_RAN_MS = "kq_tox_ran_ms";
    private static final long NOTE_AGAIN_MS = TimeUnit.DAYS.toMillis(1L);
    /**
     * Start after a restart (Settings, Startup), on by default. A key of its own: the one before, start_on_boot, cannot
     * tell a choice from its default, which the settings page wrote as Off at its first opening (row 6).
     */
    static final String PREF_SWITCH = "start_after_restart";
    /** The phone's count of its starts when Tox ran last (Settings.Global.BOOT_COUNT); none noted: -1 (row 6). */
    static final String PREF_TOX_RAN_BOOT = "kq_tox_ran_boot";
    /** The starts by itself of the version in PREF_ALONE_VERSION that did not reach a running Tox yet (row 11). */
    static final String PREF_ALONE_FAILS = "kq_start_alone_fails";
    static final String PREF_ALONE_VERSION = "kq_start_alone_version";
    /** A start by itself under the lock was tried and Tox has not run since (ToxStart.underLock). */
    static final String PREF_ALONE_UNDER_LOCK = "kq_start_alone_under_lock";
    /** After this many starts by itself of one version that brought no Tox, the person is asked instead (row 11). */
    static final int ALONE_FAILS = 2;

    enum Row
    {
        /** A screen of ours is open, or the service with Tox runs. */
        RUNNING(false),
        /** The process runs the second space, which never starts by itself (docs/DESIGN-spaces.md 3.3). */
        SECOND_SPACE(false),
        /** Erase everything or Delete profile waits to be finished. */
        ERASING(false),
        /** No profile, or one that Tox never loaded. */
        NO_PROFILE(false),
        /**
         * The profile did not open last time, or a password change waits for the next start. Both log it out as well,
         * so this is asked before LOGGED_OUT.
         */
        NOT_OPENED(true),
        /** Log out was the person's choice. */
        LOGGED_OUT(false),
        /**
         * Start after a restart is off: after a restart, and after an update too unless Tox ran since the phone started.
         * Not asked for the person's start under the lock.
         */
        SWITCH_OFF(false),
        /**
         * Tox did not run for UNUSED_MS; with nothing noted yet it counts as in use. Not asked for the person's start
         * under the lock.
         */
        UNUSED(false),
        /** The own proxy cannot be used: the network would be held in an open Khandaq too. */
        PROXY(false),
        /** Level 2 of the lock: only the PIN opens the profile (DbSecretKeyStorage.deviceCopiesForbidden). */
        LEVEL_TWO(true),
        /** A restore or an imported profile waits for its first start, which is the person's. */
        WAITS(true),
        /**
         * The identity was refused at the last start (a start without the profile counted), or there is an anchor but no
         * save that holds a profile: the rules that guard the identity are the person's start's to run.
         */
        IDENTITY(true),
        /** ALONE_FAILS starts by itself of this version did not reach a running Tox. */
        FAILED(true),
        /** None of these: Khandaq starts by itself. */
        START(true);

        /** Whether the person is asked to open Khandaq; for START, when the start was refused or brought no Tox. */
        final boolean asks;

        Row(final boolean asks)
        {
            this.asks = asks;
        }
    }

    static final class Facts
    {
        /** Why the start would be: an update, a restart, or the person's start under the lock. */
        @Nullable
        ToxStart.Why why;
        boolean running;
        boolean secondSpace;
        boolean erasing;
        boolean profile;
        boolean notOpened;
        boolean loggedIn;
        /** Start after a restart. */
        boolean switchOn = true;
        /** The phone's count of its starts now, and when Tox ran last; -1 when not known. */
        int bootCount = -1;
        int toxRanBoot = -1;
        boolean proxyFault;
        boolean levelTwo;
        boolean waits;
        boolean identityRefused;
        boolean usableSave = true;
        /** The starts by itself of this version that did not reach a running Tox. */
        int aloneFails;
        /** 0 while nothing is noted. */
        long toxRanMs;
        long nowMs;
    }

    private StartGate()
    {
    }

    @NonNull
    static Row row(@NonNull final Facts facts)
    {
        if (facts.running)
        {
            return Row.RUNNING;
        }
        if (facts.secondSpace)
        {
            return Row.SECOND_SPACE;
        }
        if (facts.erasing)
        {
            return Row.ERASING;
        }
        if (!facts.profile)
        {
            return Row.NO_PROFILE;
        }
        if (facts.notOpened)
        {
            return Row.NOT_OPENED;
        }
        if (!facts.loggedIn)
        {
            return Row.LOGGED_OUT;
        }
        if (facts.why != ToxStart.Why.UNDER_LOCK)
        {
            // The person opened the app: they want it online, whatever the switch and however long it was not used.
            if (!facts.switchOn && (facts.why == ToxStart.Why.RESTART || !ranSinceThePhoneStarted(facts)))
            {
                return Row.SWITCH_OFF;
            }
            if ((facts.toxRanMs > 0L) && (facts.nowMs - facts.toxRanMs > UNUSED_MS))
            {
                return Row.UNUSED;
            }
        }
        if (facts.proxyFault)
        {
            return Row.PROXY;
        }
        if (facts.levelTwo)
        {
            return Row.LEVEL_TWO;
        }
        if (facts.waits)
        {
            return Row.WAITS;
        }
        if (facts.identityRefused || !facts.usableSave)
        {
            return Row.IDENTITY;
        }
        return facts.aloneFails >= ALONE_FAILS ? Row.FAILED : Row.START;
    }

    /** Whether Tox ran since the phone started: Khandaq comes back after an update as it was. */
    private static boolean ranSinceThePhoneStarted(@NonNull final Facts facts)
    {
        return facts.bootCount >= 0 && facts.toxRanBoot == facts.bootCount;
    }

    /**
     * The facts as they stand now; on the main thread, as a receiver is. {@code why} null: as after an update. Under
     * the lock the first screen asks, a screen of ours, so only a start that was taken counts as running.
     */
    @NonNull
    static Facts read(@NonNull final Context context, @Nullable final ToxStart.Why why)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final Facts facts = new Facts();
        facts.why = why;
        facts.running = ((why != ToxStart.Why.UNDER_LOCK) && AppLockHelper.screenOpen()) || ToxStart.started();
        facts.secondSpace = Spaces.secondLive();
        // KHANDAQ (docs/KEEP-HISTORY.md, level B): a profile set aside or opened at the next start is moved as a wipe
        // is done, so nothing starts Tox by itself meanwhile either.
        facts.erasing = AppLockHelper.erasePending(context)
                        || prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false)
                        || KeptProfiles.pending(context);
        facts.profile = DbSecretKeyStorage.hasExistingUserDatabase(context)
                        && MainActivity.has_identity_anchor(context);
        facts.notOpened = prefs.getBoolean(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, false)
                          || DbRekeyHelper.hasPendingRekey(context);
        facts.loggedIn = DbSecretKeyStorage.isSessionLoggedIn(context);
        facts.proxyFault = SocksProxy.fault(prefs.getBoolean(SocksProxy.PREF_OWN_ENABLED, false),
                                            prefs.getString(SocksProxy.PREF_OWN_HOST, ""),
                                            prefs.getString(SocksProxy.PREF_OWN_PORT, SocksProxy.DEFAULT_OWN_PORT))
                           != null;
        facts.switchOn = prefs.getBoolean(PREF_SWITCH, true);
        facts.bootCount = bootCount(context);
        facts.toxRanBoot = prefs.getInt(PREF_TOX_RAN_BOOT, -1);
        facts.levelTwo = DbSecretKeyStorage.deviceCopiesForbidden(context);
        facts.waits = PasswordBackupHelper.restorePending(context)
                      || prefs.getBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, false);
        // The starts without the profile the person's start counted (MainActivity.bump_identity_block_count).
        facts.identityRefused = prefs.getInt("kq_identity_block_count", 0) > 0;
        facts.usableSave = MainActivity.has_usable_savedata(context);
        facts.aloneFails = aloneFails(prefs);
        facts.toxRanMs = prefs.getLong(PREF_TOX_RAN_MS, 0L);
        facts.nowMs = System.currentTimeMillis();
        return facts;
    }

    /** The phone's count of its starts (Settings.Global.BOOT_COUNT, Android 7 and later); -1 when it has none. */
    static int bootCount(@NonNull final Context context)
    {
        try
        {
            return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        }
        catch (RuntimeException e)
        {
            return -1;
        }
    }

    /** The starts by itself of this version that did not reach a running Tox. */
    static int aloneFails(@NonNull final SharedPreferences prefs)
    {
        return prefs.getInt(PREF_ALONE_VERSION, -1) == BuildConfig.VERSION_CODE ? prefs.getInt(PREF_ALONE_FAILS, 0) : 0;
    }

    /**
     * A start by itself is asked for: counted before the database opens, so that a start the process does not survive
     * counts too (row 11); under the lock it is the one try until Tox runs again. On disk before the service starts.
     */
    static void countAlone(@NonNull final Context context, @NonNull final ToxStart.Why why)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final SharedPreferences.Editor edit = prefs.edit().putInt(PREF_ALONE_VERSION, BuildConfig.VERSION_CODE)
                                                   .putInt(PREF_ALONE_FAILS, aloneFails(prefs) + 1);
        if (why == ToxStart.Why.UNDER_LOCK)
        {
            edit.putBoolean(PREF_ALONE_UNDER_LOCK, true);
        }
        edit.commit();
    }

    /** Whether a start by itself under the lock was tried since Tox ran last. */
    static boolean triedUnderLock(@NonNull final Context context)
    {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PREF_ALONE_UNDER_LOCK, false);
    }

    /**
     * Tox runs: at each of its starts, and from the 15-minute worker, as it may run for weeks. The day, once a day
     * (row 6a); the phone's count of its starts (row 6); and the starts by itself counted are over (row 11).
     */
    static void toxRuns(@NonNull final Context context)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final long now = System.currentTimeMillis();
        final long noted = prefs.getLong(PREF_TOX_RAN_MS, 0L);
        final int boot = bootCount(context);
        SharedPreferences.Editor edit = null;
        // A clock set back leaves a note in the future, which would count as in use for too long.
        if ((noted > now) || (now - noted >= NOTE_AGAIN_MS))
        {
            edit = prefs.edit().putLong(PREF_TOX_RAN_MS, now);
        }
        if (boot >= 0 && prefs.getInt(PREF_TOX_RAN_BOOT, -1) != boot)
        {
            edit = (edit != null ? edit : prefs.edit()).putInt(PREF_TOX_RAN_BOOT, boot);
        }
        if (prefs.contains(PREF_ALONE_FAILS) || prefs.contains(PREF_ALONE_UNDER_LOCK))
        {
            edit = (edit != null ? edit : prefs.edit()).remove(PREF_ALONE_FAILS).remove(PREF_ALONE_VERSION)
                                                       .remove(PREF_ALONE_UNDER_LOCK);
        }
        if (edit != null)
        {
            edit.apply();
        }
    }
}
