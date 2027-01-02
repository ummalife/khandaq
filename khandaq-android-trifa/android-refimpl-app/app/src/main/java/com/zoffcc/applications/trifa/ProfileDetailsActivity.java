package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

/**
 * KHANDAQ Profile, Password and PIN: the profile password. The lock (App lock, when it locks, Change the PIN) moved to
 * Settings > Privacy > Lock (task 18, A4; AirLockSettingsActivity), which the row Lock here opens too. The password
 * reuses the app's existing, tested screen (ChangePasswordActivity).
 * Deleting the profile moved to the bottom of the You screen (redesign, E17, as on iOS); {@link #wipeProfile}
 * stays here: it uses a wipe-on-next-launch flag so the encrypted DB is removed by
 * {@link StartMainActivityWrapper} in a fresh process (no open file handles), then routes to onboarding. That launch
 * is started by the wipe itself, before its process ends.
 *
 * KHANDAQ (redesign stage 4, E20): drawn as the screens of Settings, as ProfileDetailsController on iOS.
 * The Profile password section holds Change password, which reads Set a password for a profile that opens with the
 * key kept on this phone, and says under it what cannot be recovered.
 */
public class ProfileDetailsActivity extends AirScreenActivity
{
    private static final String TAG = "trifa.ProfileDetails";
    static final String PREF__pending_profile_wipe = "PREF__pending_profile_wipe";
    /** Stops Tox and logs the profile out; a stand-in in the tests, which have no toxcore. */
    @VisibleForTesting
    static Runnable logOut = MainActivity::manually_log_out;
    /** Ends the process; a stand-in in the tests. */
    @VisibleForTesting
    static Runnable exit = () -> System.exit(0);

    @Override
    protected int screenTitle()
    {
        return R.string.air_you_security;
    }

    @Override
    protected void onCreate(@Nullable final Bundle savedInstanceState)
    {
        super.onCreate(savedInstanceState);

        // ---- change password ----
        // A profile that opens with the key kept on this phone has no password yet: the same page sets one.
        final boolean hasPassword = DbSecretKeyStorage.prefersManualPasswordUnlock(this);
        // Redesign v2, C11 (the kit's security): the password's row with the key.
        final AirSettingRow passwordRow = new AirSettingRow(
                this, getString(hasPassword ? R.string.pd_change_password : R.string.air_first_password_set), true)
                .icon(R.drawable.kq_ic_key_round);
        // KHANDAQ (#10): SetPasswordActivity redirects to CheckPassword on an existing DB, so it
        // could never change a password: route to the real change-password flow instead.
        // KHANDAQ (task 18, A7): at level 2 the profile's key is sealed in key.bin, which a change of the password
        // would have to seal again in step with the rekey of the database; until that is built, the password waits
        // for level 1, as the note under the row says.
        final boolean levelTwo = DbSecretKeyStorage.deviceCopiesForbidden(this);
        passwordRow.setEnabled(!levelTwo);
        passwordRow.setAlpha(levelTwo ? 0.5f : 1f);
        passwordRow.setOnClickListener(v -> {
            if (!levelTwo)
            {
                startActivity(new Intent(this, ChangePasswordActivity.class));
            }
        });
        AirScreenKit.addSection(column, getString(R.string.air_first_password_title),
                                getString(levelTwo ? R.string.air_level2_no_password_change
                                                   : hasPassword ? R.string.air_security_password_note
                                                                 : R.string.air_security_device_key_note),
                                AirScreenKit.plateOf(this, passwordRow));

        // ---- the lock ----
        // KHANDAQ (Password and PIN, 26.12.2026; docs/DESIGN-spaces.md 13.2): the PIN, when to lock and the fingerprint
        // moved to Settings > Privacy > Lock (task 18, A4), and people still look for them here: a row in the words of
        // the row of Privacy opens the same screen, on a plate of its own, with the lock's glyph, not the key of the
        // password.
        final AirSettingRow lockRow = new AirSettingRow(this, getString(R.string.air_lock_title), true)
                .icon(R.drawable.kq_ic_lock);
        lockRow.setOnClickListener(v -> startActivity(new Intent(this, AirLockSettingsActivity.class)));
        AirScreenKit.addSection(column, null, null, AirScreenKit.plateOf(this, lockRow));
    }

    /**
     * Stop tox, arm a one-shot wipe flag + reset the onboarding gate, start the app again from its first screen, then
     * kill the process so the encrypted DB files are unlocked. {@link StartMainActivityWrapper} performs the actual
     * deletion in the fresh process that start makes, at once, and routes to onboarding. The You screen asks first.
     * KHANDAQ (docs/WAKE.md 10): the route id of the profile is revoked before the start and the end, for 3 s at most
     * (PushRoutes.Leaving).
     */
    static void wipeProfile(final Activity activity)
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (task 18, A9): the second space goes by Delete this space (13.3), never by the main's wipe.
            return;
        }
        // KHANDAQ (docs/WAKE.md 10): the route capability of the profile and the way to the relay, read while its
        // database is open.
        final PushRoutes.Leaving leaving = PushRoutes.leaving();
        try
        {
            logOut.run();
        }
        catch (Exception ignored)
        {
        }
        try
        {
            // KHANDAQ (docs/KEEP-HISTORY.md, H1c): with the flag, in its commit, the mark that the token the profile
            // gave out goes before any is given out again (PushOff): the start that deletes the profile deletes it.
            // KHANDAQ (docs/KEEP-HISTORY.md, H1d): and the mark of its opening: until the next profile opens, no crash
            // file or report takes a line of the log of this one (ReportLog).
            PushOff.markDeleteFirst(ReportLog.forget(PreferenceManager.getDefaultSharedPreferences(activity).edit()
                                                             .putBoolean(PREF__pending_profile_wipe, true)
                                                             .putBoolean("PW_SET_SCREEN_DONE", false)))
                   .commit();
            TRIFAGlobals.PREF__DB_secrect_key__user_hash = "";
        }
        catch (Exception ignored)
        {
        }
        Toast.makeText(activity, R.string.pd_delete_profile, Toast.LENGTH_SHORT).show();
        leaving.thenEnd(() -> restartAndEnd(activity));
    }

    /** The first screen asked for, then the end of the process: on the main thread, once the revoke is done. */
    private static void restartAndEnd(final Activity activity)
    {
        // KHANDAQ (23.12.2026): the first screen is started before the process ends, as Erase everything and Forgot the
        // password? start it, so the profile is deleted at once. Nothing started it before: the database, the file
        // store, the Tox save and the key kept on this phone stayed until Khandaq was opened again.
        try
        {
            final Intent restart = new Intent(activity.getApplicationContext(), StartMainActivityWrapper.class);
            restart.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            activity.startActivity(restart);
        }
        catch (Exception e)
        {
            try
            {
                activity.finishAffinity();
            }
            catch (Exception ignored)
            {
            }
        }
        // end the process (releases DB file locks)
        exit.run();
    }

    /**
     * The second step of {@link #wipeProfile} and of Forgot the password? (CheckPasswordActivity), in the fresh process
     * the first step starts, before anything of the profile opens (StartMainActivityWrapper): the profile with its
     * files and keys, then the flag, last, as the marker of Erase everything, so a start cut short in the middle
     * finishes the wipe at the next start (23.12.2026: the flag went first, and what such a start had not deleted yet
     * stayed). A wipe that fails with an exception takes the flag all the same, as before: that start goes on to the
     * first launch, and a flag left there would delete the profile made in it at the next start.
     */
    static void finishPendingWipe(final Context context)
    {
        try
        {
            final SharedPreferences wprefs = PreferenceManager.getDefaultSharedPreferences(context);
            if (wprefs.getBoolean(PREF__pending_profile_wipe, false))
            {
                Log.i(TAG, "pending_profile_wipe: wiping profile");
                try
                {
                    DbSecretKeyStorage.wipeUserProfile(context);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "pending_profile_wipe:EE:" + e.getMessage());
                }
                wprefs.edit().remove(PREF__pending_profile_wipe).commit();
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "pending_profile_wipe:EE:" + e.getMessage());
        }
    }
}
