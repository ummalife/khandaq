package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Handler;
import android.util.Log;

import androidx.annotation.Nullable;

import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateOptions;
import com.google.android.play.core.install.model.ActivityResult;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.InstallStatus;
import com.google.android.play.core.install.model.UpdateAvailability;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * KHANDAQ (task 15): what Google Play itself says of this device, through Play Core (docs/UPDATES.md section 13).
 * Play knows its staged rollout, its device targeting and the country: UPDATE_AVAILABLE means Play would install the
 * new build here now. The question is an IPC to the Play Store app, never a request of ours; it is asked only on the
 * play channel, once a verified manifest has a play entry above the running build, and gives up after 10 s. Any
 * answer that is not a clear yes or no is "unknown", and then the manifest decides alone (fail-open).
 */
final class PlayAvailability
{
    private static final String TAG = "trifa.PlayAvailability";
    static final long TIMEOUT_MS = 10_000L;

    /** What Play said, for decide and for the flow that Update starts. */
    static final class Answer
    {
        final UpdatePolicy.Store store;
        /** Play's own answer, which starts its flow once; null when it gave none. */
        @Nullable
        final AppUpdateInfo info;
        /** A flexible update Play has downloaded already: it waits for completeUpdate. */
        final boolean downloaded;

        Answer(final UpdatePolicy.Store store, @Nullable final AppUpdateInfo info, final boolean downloaded)
        {
            this.store = store;
            this.info = info;
            this.downloaded = downloaded;
        }

        static Answer unknown()
        {
            return new Answer(UpdatePolicy.Store.UNKNOWN, null, false);
        }
    }

    interface Listener
    {
        void answered(Answer answer);
    }

    /** The end of a flow of Play's: Activity.RESULT_OK, RESULT_CANCELED or ActivityResult.RESULT_IN_APP_UPDATE_FAILED. */
    interface FlowListener
    {
        void ended(int resultCode);
    }

    private PlayAvailability()
    {
    }

    /** The flow an action needs: Play's immediate one for required, its flexible one for an offer. */
    static int typeFor(final boolean required)
    {
        return required ? AppUpdateType.IMMEDIATE : AppUpdateType.FLEXIBLE;
    }

    /**
     * Section 13: available when Play has the update, at least the entry's build, and allows the flow the action
     * needs; not-available when Play has no update for this device, or one below the entry's build; else unknown.
     */
    static UpdatePolicy.Store storeOf(final int availability, final int availableVersionCode, final boolean typeAllowed,
                                      final long entryBuild)
    {
        if (availability == UpdateAvailability.UPDATE_NOT_AVAILABLE)
        {
            return UpdatePolicy.Store.NOT_AVAILABLE;
        }
        if (availability != UpdateAvailability.UPDATE_AVAILABLE)
        {
            return UpdatePolicy.Store.UNKNOWN;
        }
        if (availableVersionCode < entryBuild)
        {
            return UpdatePolicy.Store.NOT_AVAILABLE;
        }
        return typeAllowed ? UpdatePolicy.Store.AVAILABLE : UpdatePolicy.Store.UNKNOWN;
    }

    static Answer answerOf(final AppUpdateInfo info, final long entryBuild, final int type)
    {
        return new Answer(storeOf(info.updateAvailability(), info.availableVersionCode(), info.isUpdateTypeAllowed(type),
                                  entryBuild), info, info.installStatus() == InstallStatus.DOWNLOADED);
    }

    /** Asks Play about entryBuild for a flow of type; the listener hears once, on main, within TIMEOUT_MS. */
    static void ask(final AppUpdateManager manager, final long entryBuild, final int type, final Handler main,
                    final Listener listener)
    {
        final AtomicBoolean done = new AtomicBoolean();
        final Runnable late = () -> {
            if (done.compareAndSet(false, true))
            {
                Log.i(TAG, "Play did not answer in time");
                listener.answered(Answer.unknown());
            }
        };
        main.postDelayed(late, TIMEOUT_MS);
        try
        {
            manager.getAppUpdateInfo().addOnSuccessListener(info -> {
                if (done.compareAndSet(false, true))
                {
                    main.removeCallbacks(late);
                    final Answer answer = answerOf(info, entryBuild, type);
                    Log.i(TAG, "Play: " + answer.store + " (" + info.updateAvailability() + ", "
                               + info.availableVersionCode() + ")");
                    listener.answered(answer);
                }
            }).addOnFailureListener(e -> {
                if (done.compareAndSet(false, true))
                {
                    main.removeCallbacks(late);
                    // No Play Store, not installed from Play, or an error: the manifest decides.
                    Log.i(TAG, "Play gave no answer: " + e.getClass().getSimpleName());
                    listener.answered(Answer.unknown());
                }
            });
        }
        catch (RuntimeException e)
        {
            if (done.compareAndSet(false, true))
            {
                main.removeCallbacks(late);
                Log.i(TAG, "Play cannot be asked: " + e.getClass().getSimpleName());
                listener.answered(Answer.unknown());
            }
        }
    }

    /** Starts Play's flow of type over activity with the answer it gave; the listener hears how it ended. */
    static void startFlow(final AppUpdateManager manager, final AppUpdateInfo info, final Activity activity,
                          final int type, final FlowListener listener)
    {
        try
        {
            manager.startUpdateFlow(info, activity, AppUpdateOptions.defaultOptions(type))
                   .addOnSuccessListener(code -> listener.ended(
                           code == null ? ActivityResult.RESULT_IN_APP_UPDATE_FAILED : code))
                   .addOnFailureListener(e -> {
                       Log.i(TAG, "Play's flow failed: " + e.getClass().getSimpleName());
                       listener.ended(ActivityResult.RESULT_IN_APP_UPDATE_FAILED);
                   });
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "Play's flow cannot start: " + e.getClass().getSimpleName());
            listener.ended(ActivityResult.RESULT_IN_APP_UPDATE_FAILED);
        }
    }
}
