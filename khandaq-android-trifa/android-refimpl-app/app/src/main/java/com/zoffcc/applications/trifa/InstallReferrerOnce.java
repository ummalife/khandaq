package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.installreferrer.api.InstallReferrerClient;
import com.android.installreferrer.api.InstallReferrerStateListener;
import com.android.installreferrer.api.ReferrerDetails;

import java.util.Locale;

/**
 * KHANDAQ (links, task 11): the deferred link of a Play install (docs/LINKS.md §9.1). The invitation page's Play
 * button carries the link in the install referrer: the scheme form without the name, so Google Play learns the key
 * it must deliver and nothing more. On the first start with a profile, Play is asked once, whatever it answers; a
 * link of ours waits as pending from the moment the install began (the seven days count from the install tap) and
 * opens as a card like any link, never with an action. Anyone can make a Play link with any referrer: it is exactly
 * as trusted as a link.
 */
final class InstallReferrerOnce
{
    private static final String TAG = "trifa.InstallReferrer";
    private static final String KEY_ASKED = "install_referrer_asked";
    private static volatile boolean asking;

    private InstallReferrerOnce()
    {
    }

    /** Asks Play for the referrer unless it was asked before in this install. */
    static void readIfDue(final Activity activity)
    {
        final Context app = activity.getApplicationContext();
        if (asking || PendingLinkStore.prefs(app).getBoolean(KEY_ASKED, false))
        {
            return;
        }
        asking = true;
        final InstallReferrerClient client;
        try
        {
            client = InstallReferrerClient.newBuilder(app).build();
            client.startConnection(new InstallReferrerStateListener()
            {
                @Override
                public void onInstallReferrerSetupFinished(final int responseCode)
                {
                    boolean kept = false;
                    try
                    {
                        if (responseCode == InstallReferrerClient.InstallReferrerResponse.OK)
                        {
                            final ReferrerDetails details = client.getInstallReferrer();
                            kept = keep(app, details.getInstallReferrer(), details.getInstallBeginTimestampSeconds(),
                                        System.currentTimeMillis() / 1000L);
                        }
                        else
                        {
                            Log.i(TAG, "setup:" + responseCode);
                        }
                    }
                    catch (Exception e)
                    {
                        Log.i(TAG, "read:EE:" + e.getClass().getSimpleName());
                    }
                    finally
                    {
                        markAsked(app);
                        endQuietly(client);
                    }
                    if (kept)
                    {
                        deliverWhenShown();
                    }
                }

                @Override
                public void onInstallReferrerServiceDisconnected()
                {
                    // Asked once: a lost connection is not retried.
                    markAsked(app);
                }
            });
        }
        catch (RuntimeException e)
        {
            // No Play on this device (an APK from the site): there is nothing to ask, ever.
            Log.i(TAG, "start:EE:" + e.getClass().getSimpleName());
            markAsked(app);
        }
    }

    /**
     * Keeps the referrer as the pending link when it is ours. {@code installBeganSeconds} is when the install began
     * (0 when Play does not say: counted from now then). True when a link was kept.
     */
    @VisibleForTesting
    static boolean keep(final Context context, @Nullable final String referrer, final long installBeganSeconds,
                        final long nowSeconds)
    {
        final String link = linkOf(referrer);
        if (link == null)
        {
            return false;
        }
        return LinkRouter.keep(context, link, installBeganSeconds > 0 ? installBeganSeconds : nowSeconds);
    }

    /**
     * The link in a referrer: as Play hands it back (it decodes the page's percent-encoding once), or decoded here if
     * it still carries that encoding. Anything else (the organic "utm_source=google-play&amp;utm_medium=organic")
     * goes to the parser as it is, which refuses it as not a link.
     */
    @VisibleForTesting
    @Nullable
    static String linkOf(@Nullable final String referrer)
    {
        if (referrer == null)
        {
            return null;
        }
        final String text = referrer.trim();
        return text.toLowerCase(Locale.ROOT).startsWith(KhandaqLink.APP_SCHEME + "%3a") ? Uri.decode(text) : text;
    }

    private static void markAsked(final Context context)
    {
        PendingLinkStore.prefs(context).edit().putBoolean(KEY_ASKED, true).apply();
        asking = false;
    }

    private static void endQuietly(final InstallReferrerClient client)
    {
        try
        {
            client.endConnection();
        }
        catch (RuntimeException ignored)
        {
        }
    }

    /** The main screen opens the kept link now if it is in front, else on its next resume. */
    private static void deliverWhenShown()
    {
        new Handler(Looper.getMainLooper()).post(() -> {
            final MainActivity main = MainActivity.main_activity_s;
            if (main != null && MainActivity.main_activity_resumed && !main.isFinishing())
            {
                LinkRouter.deliverPending(main);
            }
        });
    }
}
