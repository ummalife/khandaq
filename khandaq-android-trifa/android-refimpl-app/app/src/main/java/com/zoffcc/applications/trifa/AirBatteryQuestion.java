package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;
import android.util.Log;

import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.lang.ref.WeakReference;

/**
 * KHANDAQ (redesign, stage 5): whether Khandaq may keep running in the background, asked once from below
 * in the E21 style (AirQuestion). It was a dialog the main screen opened at its start, over what came
 * next; now it waits until Air is in front by itself: not while "Your ID is ready" is about to open, and
 * not while Add the first person has just put the command line in focus. The answer goes in the same
 * preference as before, so a person who answered the old dialog is not asked again. Nor in the visit of the system's
 * dialog of notifications (NotificationPermission.holdsOthersAtReturn, 10.12.2026): one question a visit, this one at
 * the next return.
 */
final class AirBatteryQuestion
{
    private static final String TAG = "trifa.AirBattery";
    /** The preference of the old dialog, kept so an upgraded profile that answered it is left alone. */
    static final String PREF_ASKED = "asked_whitelist_doze";

    private AirBatteryQuestion()
    {
    }

    /** The question as it was last asked, while it may still be up. */
    private static WeakReference<Dialog> asked = new WeakReference<>(null);

    /** KHANDAQ (task 15): the question is on the screen now. Main thread. */
    static boolean showing()
    {
        final Dialog question = asked.get();
        return question != null && question.isShowing();
    }

    /**
     * Asks, unless it was asked before, the system has no such setting, Khandaq is exempt already, or the
     * first launch is not over: {@code idPageNext} when "Your ID is ready" is opening now, and
     * {@code commandWanted} when the command line takes the focus for the first person.
     */
    static void askOnceIfDue(final Activity activity, final boolean idPageNext, final boolean commandWanted)
    {
        if (idPageNext || commandWanted || activity.isFinishing() || activity.isDestroyed())
        {
            return;
        }
        try
        {
            final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
            if (prefs.getBoolean(PREF_ASKED, false))
            {
                return;
            }
            final Intent intent = batteryList(activity);
            if (intent == null || allowed(activity))
            {
                // Nothing to open, or nothing left to allow: the question would only be in the way.
                prefs.edit().putBoolean(PREF_ASKED, true).apply();
                return;
            }
            final Dialog question = card(activity, () -> open(activity, intent));
            if (question != null)
            {
                // KHANDAQ (task 15): the window of a new version waits until the question is gone (showing).
                asked = new WeakReference<>(question);
                // Once, whatever the answer, as the old dialog did.
                prefs.edit().putBoolean(PREF_ASKED, true).commit();
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "askOnceIfDue:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 19C, SYS-04): Settings > Work in the background asks the same question whenever the person
     * wants, not once: the first answer may have been No, or the phone may have taken the exemption back. Where the
     * phone has no list of battery exemptions, the button opens the app's own page of the system settings.
     */
    static void askAgain(final Activity activity)
    {
        if (activity.isFinishing() || activity.isDestroyed())
        {
            return;
        }
        final Intent intent = settingsFor(activity);
        final Dialog question = card(activity, () -> open(activity, intent));
        if (question != null)
        {
            asked = new WeakReference<>(question);
        }
    }

    /**
     * KHANDAQ (QA on the emulator 18.12.2026): the question as the kit's question card from below, the battery on its
     * disc over the words, Open battery settings filled in the action colour with its glyph, Cancel as a link; it was
     * the sheet with the ink button.
     */
    @androidx.annotation.Nullable
    private static Dialog card(final Activity activity, final Runnable open)
    {
        return AirQuestion.confirm(activity, AirScreenKit.heroDisc(activity, R.drawable.kq_ic_battery_full),
                                   activity.getString(R.string.air_battery_question),
                                   activity.getString(R.string.air_battery_consequence),
                                   activity.getString(R.string.air_battery_open), R.drawable.kq_ic_battery_full, false,
                                   open);
    }

    /** Whether Android lets Khandaq run in the background already (exempt from battery optimization). */
    static boolean allowed(final Context context)
    {
        try
        {
            return PowerSaverHelper.getIfAppIsWhiteListedFromBatteryOptimizations(context, context.getPackageName())
                   == PowerSaverHelper.WhiteListedInBatteryOptimizations.WHITE_LISTED;
        }
        catch (Exception e)
        {
            Log.i(TAG, "allowed:EE:" + e.getMessage());
            return false;
        }
    }

    /** Where the button of the question leads: the list of battery exemptions, else the app's own page. */
    static Intent settingsFor(final Context context)
    {
        final Intent list = batteryList(context);
        return (list != null) ? list : appPage(context);
    }

    /** The system's list of battery exemptions, or null on a phone that has none. */
    private static Intent batteryList(final Context context)
    {
        final Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        return (context.getPackageManager().resolveActivity(intent, 0) != null) ? intent : null;
    }

    /** The app's own page of the system settings, where the battery use is set on most phones. */
    private static Intent appPage(final Context context)
    {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                          Uri.fromParts("package", context.getPackageName(), null));
    }

    private static void open(final Activity activity, final Intent intent)
    {
        try
        {
            activity.startActivity(intent);
        }
        catch (Exception e)
        {
            Log.i(TAG, "open:EE:" + e.getMessage());
        }
    }
}
