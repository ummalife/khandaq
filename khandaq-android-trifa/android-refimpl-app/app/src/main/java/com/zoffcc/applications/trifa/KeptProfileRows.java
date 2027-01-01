package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import org.khandaq.messenger.R;

import java.util.List;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the rows of the profiles set aside (KeptProfiles), on the first
 * launch and on the You screen: Set-aside profile over its name and when it was set aside. A tap asks from below: Open,
 * which brings it back as it was and sets the profile in use aside the same way, or Delete, asked once more in the
 * words of deleting a profile. Open, like set aside from the sign-in page, notes the work, stops Tox, asks for the
 * first screen in a task of its own and ends the process, as a delete did, so that the next start moves the profiles
 * in a fresh process with no file of them open.
 */
final class KeptProfileRows
{
    private static final String TAG = "trifa.KeptProfileRows";

    /** Stops Tox and logs the profile out; a stand-in in the tests, which have no toxcore. */
    @VisibleForTesting
    static Runnable logOut = MainActivity::manually_log_out;
    /** Ends the process; a stand-in in the tests. */
    @VisibleForTesting
    static Runnable exit = () -> System.exit(0);

    private KeptProfileRows()
    {
    }

    /**
     * A row for each profile set aside, in the order of {@code kept} (KeptProfiles.list: the newest first), for the
     * caller's card or plate; none when none is set aside. {@code changed} runs after a delete, to show them again.
     */
    @NonNull
    static View[] rows(@NonNull final Activity activity, @NonNull final List<KeptProfiles.Kept> kept,
                       @NonNull final Runnable changed)
    {
        final View[] rows = new View[kept.size()];
        for (int i = 0; i < rows.length; i++)
        {
            final KeptProfiles.Kept one = kept.get(i);
            final AirSettingRow row = new AirSettingRow(activity, activity.getString(R.string.kept_profile_row), true)
                    .icon(R.drawable.kq_ic_box)
                    .detail(detail(activity, one));
            row.setOnClickListener(v -> ask(activity, one, changed));
            rows[i] = row;
        }
        return rows;
    }

    /** Its name, as the names of the sign-in page stand, and when it was set aside, in the language of the app. */
    static String detail(@NonNull final Context context, @NonNull final KeptProfiles.Kept kept)
    {
        final String when = kept.setAsideAt > 0
                            ? DateUtils.formatDateTime(context, kept.setAsideAt * 1000L,
                                                       DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_YEAR
                                                       | DateUtils.FORMAT_SHOW_TIME)
                            : "";
        return context.getString(R.string.kept_profile_detail, NameRules.isolate(name(context, kept)), when);
    }

    private static String name(final Context context, final KeptProfiles.Kept kept)
    {
        final String name = NameRules.sanitizeIncomingName(kept.name);
        return TextUtils.isEmpty(name) ? context.getString(R.string.air_signin_profile_fallback) : name;
    }

    /** Open or Delete, asked from below. */
    static void ask(@NonNull final Activity activity, @NonNull final KeptProfiles.Kept kept,
                    @NonNull final Runnable changed)
    {
        final AirSheet sheet = AirSheet.create(activity, activity.getString(R.string.kept_profile_row),
                                               detail(activity, kept));
        if (sheet == null)
        {
            return;
        }
        sheet.words(activity.getString(R.string.kept_profile_words));
        sheet.verbThen(activity.getString(R.string.kept_profile_open), false, () -> {
            if (!openAndRestart(activity, kept.folder))
            {
                AirSheet.tell(activity, activity.getString(R.string.kept_profile_row),
                              activity.getString(R.string.kept_profile_open_failed));
                changed.run();
            }
        });
        sheet.otherVerb(activity.getString(R.string.air_you_delete_action), () -> askDelete(activity, kept, changed));
        sheet.cancel(null);
        sheet.show();
    }

    /** Delete, in the words of deleting a profile, the verb in the danger colour; then the rows again. */
    private static void askDelete(final Activity activity, final KeptProfiles.Kept kept, final Runnable changed)
    {
        AirQuestion.ask(activity, activity.getString(R.string.air_you_delete_title),
                        activity.getString(R.string.air_you_delete_message_format,
                                           NameRules.isolate(name(activity, kept))),
                        activity.getString(R.string.air_you_delete_action), true, () -> {
                    if (!KeptProfiles.delete(activity, kept.folder))
                    {
                        Log.w(TAG, "delete: not all of it went");
                    }
                    changed.run();
                });
    }

    /**
     * The profile in use set aside for {@code reason} at the next start, which then goes on to the first launch: the
     * note, then the restart. False, and nothing else done, when the note could not be written.
     */
    static boolean setAsideAndRestart(@NonNull final Activity activity, @NonNull final String reason)
    {
        if (!KeptProfiles.askSetAside(activity, reason))
        {
            Log.w(TAG, "set aside: the note was not written");
            return false;
        }
        restart(activity);
        return true;
    }

    /** The profile set aside in {@code folder} opened at the next start; false when it cannot be noted. */
    static boolean openAndRestart(@NonNull final Activity activity, @NonNull final String folder)
    {
        if (!KeptProfiles.askOpen(activity, folder))
        {
            Log.w(TAG, "open: not noted");
            return false;
        }
        restart(activity);
        return true;
    }

    /** Tox stops, the key leaves memory, the first screen is asked for in a task of its own, the process ends. */
    private static void restart(final Activity activity)
    {
        try
        {
            logOut.run();
        }
        catch (Exception ignored)
        {
        }
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        try
        {
            final Intent restart = new Intent(activity.getApplicationContext(), StartMainActivityWrapper.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            activity.startActivity(restart);
        }
        catch (Exception e)
        {
            Log.i(TAG, "restart:EE:" + e.getMessage());
            try
            {
                activity.finishAffinity();
            }
            catch (Exception ignored)
            {
            }
        }
        exit.run();
    }
}
