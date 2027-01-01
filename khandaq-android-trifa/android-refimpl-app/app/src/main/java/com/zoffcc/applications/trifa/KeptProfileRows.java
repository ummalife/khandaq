package com.zoffcc.applications.trifa;

import android.app.Activity;

import androidx.annotation.VisibleForTesting;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the rows of the profiles set aside, with Open and Delete, and
 * the way from the screen to the start that does the work. This commit brings the calls the tests of level B make;
 * nothing is noted or started yet: the commits after the tests do it.
 */
final class KeptProfileRows
{
    /** Stops Tox and logs the profile out; a stand-in in the tests, which have no toxcore. */
    @VisibleForTesting
    static Runnable logOut = MainActivity::manually_log_out;
    /** Ends the process; a stand-in in the tests. */
    @VisibleForTesting
    static Runnable exit = () -> System.exit(0);

    private KeptProfileRows()
    {
    }

    static boolean setAsideAndRestart(final Activity activity, final String reason)
    {
        return false;
    }

    static boolean openAndRestart(final Activity activity, final String folder)
    {
        return false;
    }
}
