package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.RemoteMessage;

/**
 * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.2, 10; docs/WAKE.md 5.8): the main space at Off registers no push.
 *
 * <p>Until the route ids of R2 the address a contact holds carries the device's FCM token, which nothing at the relay
 * can take back. So at Off the phone gives contacts no address (HelperRelay.own_push_token_load: no packet 181, no
 * 190 with it, nothing to its own relay), and the token goes: Firebase deletes it and makes no new one by itself, so
 * a wake to the address contacts hold reaches no device. A notification message that still comes (one kept by FCM
 * while the phone was offline, or a deletion that did not go yet) is dropped by the FCM service before the SDK draws
 * it; for that Google Play services may not draw it in the app's place (notification delegation, on by default from
 * Android 10), so delegation is off at Off. A call at Off rings only while Tox is online. Leaving Off turns both back
 * on, asks for a new token and gives it out as a new token always goes; a token asked for while the old one is being
 * deleted waits for the deletion. The second space registers push by route ids only (R2; docs/WAKE.md 2.1): its
 * level comes here in its own process and goes on to PushRoutes.secondLevelChanged, which revokes its route id at Off
 * and asks for a new one out of it; the main space at Off, as its process read it at the start (started), closes it
 * too (PushRoutes.secondRegisters).
 *
 * <p>KHANDAQ (docs/KEEP-HISTORY.md, H1c): Delete profile and Erase everything delete the token the same way, so a
 * wake to an address the contacts of the profile hold reaches no device, whatever profile comes next. The first
 * step of each puts a mark in the device's preferences, in the commit of its own marker (markDeleteFirst). Each
 * start of the main space reads it (started): the token is deleted before one is asked for, and while the mark
 * stands no token is kept or given out and no route id is asked for (HelperRelay). Once the deletion went the mark
 * goes, and a new token is asked for and given out as a new token always goes; a deletion that did not go is tried
 * again at the next start. The second space reads no mark.
 */
public final class PushOff
{
    private static final String TAG = "trifa.PushOff";
    private static final String RECEIVE = "com.google.android.c2dm.intent.RECEIVE";
    private static final String RECEIVE_DIRECT_BOOT = "com.google.firebase.messaging.RECEIVE_DIRECT_BOOT";
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the key of the device's preferences that marks the token as still to
     * be deleted before any is given out (markDeleteFirst).
     */
    static final String KEY_DELETE_FIRST = "kq_push_token_delete_first";

    /** A token Firebase gave. */
    interface TokenGot
    {
        void got(@NonNull String token);
    }

    /** A deletion of the token that came back. */
    interface TokenDeleted
    {
        void deleted(boolean went);
    }

    /** What is asked of Firebase; a test's own in its place. */
    interface Calls
    {
        /** Firebase runs in this process. */
        boolean ready();

        /** Firebase makes a token by itself (kept by Firebase across starts; on by default). */
        boolean autoInitOn();

        void autoInit(boolean on);

        /** Google Play services may draw a notification message in the app's place. */
        void delegation(boolean on);

        /** Deletes the token; {@code done} once that came back, with whether it went. */
        void delete(@NonNull TokenDeleted done);

        /** Asks for a token; {@code got} with it, nothing when none came. */
        void fetch(@NonNull TokenGot got);
    }

    static final Calls FIREBASE = new Calls()
    {
        @Override
        public boolean ready()
        {
            final Context context = appContext;
            return (context != null) && !FirebaseApp.getApps(context).isEmpty();
        }

        @Override
        public boolean autoInitOn()
        {
            return FirebaseMessaging.getInstance().isAutoInitEnabled();
        }

        @Override
        public void autoInit(final boolean on)
        {
            FirebaseMessaging.getInstance().setAutoInitEnabled(on);
        }

        @Override
        public void delegation(final boolean on)
        {
            FirebaseMessaging.getInstance().setNotificationDelegationEnabled(on);
        }

        @Override
        public void delete(@NonNull final TokenDeleted done)
        {
            FirebaseMessaging.getInstance().deleteToken().addOnCompleteListener(task -> {
                Log.i(TAG, task.isSuccessful() ? "the token deleted" : "the token not deleted yet");
                done.deleted(task.isSuccessful());
            });
        }

        @Override
        public void fetch(@NonNull final TokenGot got)
        {
            FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                if (task.isSuccessful() && (task.getResult() != null))
                {
                    got.got(task.getResult());
                }
            });
        }
    };

    /** Whether the main space's level is Off, as this process last read it: the gate of our own address. */
    static volatile boolean off = false;
    static Calls calls = FIREBASE;
    /** Where a new token goes: kept and given to the contacts online, as every new token. */
    static TokenGot giveOut = HelperRelay::apply_notification_token_auto;
    private static volatile Context appContext = null;
    private static final Object LOCK = new Object();
    /** A deletion under way, and a token asked for while it was: asked for once it is done. */
    private static boolean deleting = false;
    private static boolean fetchAfterDelete = false;
    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): the token of a profile deleted or erased is still to be deleted, as this
     * process read the mark at its start or took it since; the main space's only.
     */
    static volatile boolean deleteFirst = false;

    private PushOff()
    {
    }

    /** The main space's level is Off: read from the device's preferences, in any process and either space. */
    static boolean mainLevelOff(@NonNull final Context context)
    {
        return NotificationPreference.level(Spaces.devicePreferences(context)) == NotifyLevel.OFF;
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): {@code edit} of the device's preferences with the mark that the token
     * is deleted before any is given out, for the first step of Delete profile and of Erase everything to commit
     * with its own marker, so a process that ends right after it leaves both or neither.
     */
    @NonNull
    static SharedPreferences.Editor markDeleteFirst(@NonNull final SharedPreferences.Editor edit)
    {
        return edit.putBoolean(KEY_DELETE_FIRST, true);
    }

    /** Whether the device's preferences hold that mark. */
    static boolean deleteFirstMarked(@NonNull final SharedPreferences device)
    {
        return device.getBoolean(KEY_DELETE_FIRST, false);
    }

    /** At the start of every process (MainApplication.onCreate), before anything gives an address. */
    static void started(@NonNull final Context context)
    {
        appContext = context.getApplicationContext();
        off = mainLevelOff(context);
        // KHANDAQ (docs/KEEP-HISTORY.md, H1c): the token of a profile deleted or erased, still to go.
        deleteFirst = !Spaces.secondLive() && deleteFirstMarked(Spaces.devicePreferences(context));
    }

    /**
     * Firebase initialized in the main space (KhandaqPushHelper): at Off no token is made or drawn for, and one left
     * from before (a deletion that did not go, or Off picked by a build before SEC-05) is deleted; else what Off
     * turned off is on again, and the token of a profile deleted or erased is deleted before a new one is asked
     * for (deleteFirst). Says whether a token may be asked for.
     */
    public static boolean firebaseReady()
    {
        if (off)
        {
            stop();
            return false;
        }
        if (!calls.autoInitOn())
        {
            // Turned off at Off by this class, as nothing else turns it off: the process ended before Off was left.
            calls.autoInit(true);
            calls.delegation(true);
        }
        if (deleteFirst)
        {
            deleteThenFetch();
            return false;
        }
        return true;
    }

    /** A setting of Notifications changed in this process (MainApplication's listener): the main space's level. */
    static void settingsChanged(@NonNull final Context context)
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (SEC-05, R2 A6): the second space's own level: Off revokes its route id, leaving it asks again.
            if (PushRoutes.secondLevelChanged())
            {
                org.khandaq.messenger.KhandaqPushHelper.initIfAvailable(context);
            }
            return;
        }
        final boolean now = mainLevelOff(context);
        if (now == off)
        {
            return;
        }
        off = now;
        if (now)
        {
            TRIFAGlobals.global_notification_token = null;
            HelperRelay.remove_own_pushurl_in_db();
            // KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P6): the space's route id is revoked at the relay.
            PushRoutes.levelOff();
            if (calls.ready())
            {
                stop();
            }
            return;
        }
        // KHANDAQ (SEC-05, R2): a revoke still due is dropped, the new token's route id replaces it.
        PushRoutes.levelOn();
        if (calls.ready())
        {
            calls.autoInit(true);
            calls.delegation(true);
            fetchToken();
        }
    }

    /**
     * The FCM service, before the SDK draws anything: a notification message that comes while the main space is at
     * Off. A data message goes on (a registration challenge; a preview or a wake, which say nothing at Off).
     */
    public static boolean dropsWake(@NonNull final Context context, @Nullable final Intent intent)
    {
        if ((intent == null) || !(RECEIVE.equals(intent.getAction()) || RECEIVE_DIRECT_BOOT.equals(intent.getAction())))
        {
            return false;
        }
        final Bundle extras = intent.getExtras();
        if ((extras == null) || !mainLevelOff(context))
        {
            return false;
        }
        return new RemoteMessage(extras).getNotification() != null;
    }

    private static void stop()
    {
        calls.delegation(false);
        calls.autoInit(false);
        synchronized (LOCK)
        {
            fetchAfterDelete = false;
            if (deleting)
            {
                return;
            }
            deleting = true;
        }
        calls.delete(PushOff::deletionCameBack);
    }

    /** The token of a profile deleted or erased deleted, and a new one asked for once that went. */
    private static void deleteThenFetch()
    {
        synchronized (LOCK)
        {
            fetchAfterDelete = true;
            if (deleting)
            {
                return;
            }
            deleting = true;
        }
        calls.delete(PushOff::deletionCameBack);
    }

    /**
     * A deletion came back. One that went takes the mark of Delete profile and Erase everything with it, with a
     * commit; then a token asked for meanwhile is asked for, unless the level is Off or the old token is still there.
     */
    private static void deletionCameBack(final boolean went)
    {
        if (went)
        {
            forgetDeleteFirst();
        }
        final boolean fetch;
        synchronized (LOCK)
        {
            deleting = false;
            fetch = fetchAfterDelete && !off && !deleteFirst;
            fetchAfterDelete = false;
        }
        if (fetch)
        {
            fetchToken();
        }
    }

    private static void forgetDeleteFirst()
    {
        if (Spaces.secondLive())
        {
            return;
        }
        final Context context = appContext;
        if (context != null)
        {
            final SharedPreferences device = Spaces.devicePreferences(context);
            if (deleteFirstMarked(device))
            {
                device.edit().remove(KEY_DELETE_FIRST).commit();
            }
        }
        deleteFirst = false;
    }

    private static void fetchToken()
    {
        synchronized (LOCK)
        {
            if (deleting)
            {
                fetchAfterDelete = true;
                return;
            }
        }
        if (deleteFirst)
        {
            deleteThenFetch();
            return;
        }
        calls.fetch(giveOut);
    }
}
