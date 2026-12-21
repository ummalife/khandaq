package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.concurrent.TimeUnit;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (SYS-03; docs/DESIGN-start-without-screen.md 2): after an update and after a restart of the phone Khandaq is
 * offline until a person opens it. Whether they are asked to, by facts on disk alone: no Keystore and no database, so
 * that a receiver can ask in its few seconds and a test can ask every row. The first row that holds answers.
 */
final class StartGate
{
    /** A profile whose Tox did not run for longer than this is not in use on this phone. */
    static final long UNUSED_MS = TimeUnit.DAYS.toMillis(30L);
    /** When Tox ran last, by the phone's clock, noted once a day. No older version wrote it. */
    static final String PREF_TOX_RAN_MS = "kq_tox_ran_ms";
    private static final long NOTE_AGAIN_MS = TimeUnit.DAYS.toMillis(1L);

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
        /** Tox did not run for UNUSED_MS; with nothing noted yet it counts as in use. */
        UNUSED(false),
        /** The own proxy cannot be used: the network would be held in an open Khandaq too. */
        PROXY(false),
        /** None of these. */
        OFFLINE(true);

        /** Whether the person is asked to open Khandaq. */
        final boolean asks;

        Row(final boolean asks)
        {
            this.asks = asks;
        }
    }

    static final class Facts
    {
        boolean running;
        boolean secondSpace;
        boolean erasing;
        boolean profile;
        boolean notOpened;
        boolean loggedIn;
        boolean proxyFault;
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
        if ((facts.toxRanMs > 0L) && (facts.nowMs - facts.toxRanMs > UNUSED_MS))
        {
            return Row.UNUSED;
        }
        return facts.proxyFault ? Row.PROXY : Row.OFFLINE;
    }

    /** The facts as they stand now; on the main thread, as a receiver is. */
    @NonNull
    static Facts read(@NonNull final Context context)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final Facts facts = new Facts();
        facts.running = AppLockHelper.screenOpen() || TrifaToxService.TOX_SERVICE_STARTED;
        facts.secondSpace = Spaces.secondLive();
        facts.erasing = AppLockHelper.erasePending(context)
                        || prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false);
        facts.profile = DbSecretKeyStorage.hasExistingUserDatabase(context)
                        && MainActivity.has_identity_anchor(context);
        facts.notOpened = prefs.getBoolean(CheckPasswordActivity.PREF_PROFILE_NOT_OPENED, false)
                          || DbRekeyHelper.hasPendingRekey(context);
        facts.loggedIn = DbSecretKeyStorage.isSessionLoggedIn(context);
        facts.proxyFault = SocksProxy.fault(prefs.getBoolean(SocksProxy.PREF_OWN_ENABLED, false),
                                            prefs.getString(SocksProxy.PREF_OWN_HOST, ""),
                                            prefs.getString(SocksProxy.PREF_OWN_PORT, SocksProxy.DEFAULT_OWN_PORT))
                           != null;
        facts.toxRanMs = prefs.getLong(PREF_TOX_RAN_MS, 0L);
        facts.nowMs = System.currentTimeMillis();
        return facts;
    }

    /** Tox runs: at each of its starts, and from the 15-minute worker, as it may run for weeks. */
    static void toxRuns(@NonNull final Context context)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final long now = System.currentTimeMillis();
        final long noted = prefs.getLong(PREF_TOX_RAN_MS, 0L);
        // A clock set back leaves a note in the future, which would count as in use for too long.
        if ((noted > now) || (now - noted >= NOTE_AGAIN_MS))
        {
            prefs.edit().putLong(PREF_TOX_RAN_MS, now).apply();
        }
    }
}
