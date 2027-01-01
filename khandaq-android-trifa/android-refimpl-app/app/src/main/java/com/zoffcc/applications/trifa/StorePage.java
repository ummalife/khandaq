package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (task 15): the pages an update opens (docs/UPDATES.md section 9), compiled in and never taken from the
 * manifest: Khandaq's page in the Play Store app, else the same page on play.google.com; the downloads on
 * khandaq.org for a copy installed from there. "Update the app" of a link card opens the Play page here too.
 */
final class StorePage
{
    static final String PLAY_STORE_PACKAGE = UpdateCheck.PLAY_INSTALLER;
    static final String DIRECT_PAGE = "https://khandaq.org/#dl-android";

    private StorePage()
    {
    }

    /** Khandaq in the Play Store app, else its Play page in a browser; false when neither opens. */
    static boolean openPlay(final Context context)
    {
        final Intent market = new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=" + KhandaqLink.ANDROID_PACKAGE))
                .setPackage(PLAY_STORE_PACKAGE);
        return start(context, market) || openWeb(context, KhandaqLink.PLAY_DETAILS_URL);
    }

    /** An https page in the browser; false when nothing opens it. */
    static boolean openWeb(final Context context, final String url)
    {
        return start(context, new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): Update of the page of a profile that does not open, before
     * any profile is open: the page this copy updates from, as UpdateFlow.update opens it without Play's own flow,
     * Khandaq's Play page for a copy Play installed, else the downloads on khandaq.org. Null when it opened, else the
     * name of the store that did not, for air_update_store_failed.
     */
    @Nullable
    static String openForUpdate(final Context context)
    {
        if (UpdatePolicy.PLAY.equals(UpdateFlow.channelOf(context)))
        {
            return openPlay(context) ? null : "Google Play";
        }
        return openWeb(context, DIRECT_PAGE) ? null : "khandaq.org";
    }

    private static boolean start(final Context context, final Intent intent)
    {
        if (!(context instanceof Activity))
        {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        try
        {
            context.startActivity(intent);
            return true;
        }
        catch (ActivityNotFoundException | SecurityException e)
        {
            return false;
        }
    }
}
