/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import org.khandaq.messenger.R;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import static com.zoffcc.applications.trifa.HelperMsgNotification.change_msg_notification;
import static com.zoffcc.applications.trifa.HelperMsgNotification.extract_open_chat_key_from_intent;
import static com.zoffcc.applications.trifa.HelperMsgNotification.store_pending_open_chat_key;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST;
import static com.zoffcc.applications.trifa.TrifaToxService.vfs;


public class StartMainActivityWrapper extends KqActivity
{
    private static final String TAG = "trifa.MainActivityWrpr";
    /** What the restore finished at this start came to (PRF-02), until its page is left; null for none. */
    @Nullable
    private ProfileRestore.Result restoreResult = null;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
        // KHANDAQ (task 16, stage 2): before a profile is open, as the sign-in, whatever the last profile chose.
        ProfileAppearance.beforeProfile(this);
        // KHANDAQ (task 18): with the lock on, this window is the lock's ground, as the launch screen before it.
        LaunchTheme.startWindow(this, AppLockHelper.isEnabled(this) && AppLockHelper.hasPin(this));
        super.onCreate(savedInstanceState);

        Log.i(TAG, "onCreate");

        // KHANDAQ (inbox #100): this activity finishes as soon as it has started the next screen, so a running task
        // never holds it, and it is singleTask: a tap on the app icon made a new one on top of the task, which started
        // MainActivity, singleTask too, and that closed every screen above it, the chat the user had left among them.
        // A tap on the icon while the app runs now only brings back the screen the user left.
        if (resumesRunningTask(isTaskRoot(), MainActivity.main_activity_s != null, getIntent()))
        {
            Log.i(TAG, "onCreate: the app icon while the app runs, back to the screen the user left");
            finish();
            return;
        }

        // need this for "dp2px" to work !! -------
        // need this for "dp2px" to work !! -------
        ToxStart.takeMetrics(this);
        // need this for "dp2px" to work !! -------
        // need this for "dp2px" to work !! -------

        try
        {
            final String open_chat_key = extract_open_chat_key_from_intent(getIntent());
            if (open_chat_key != null)
            {
                store_pending_open_chat_key(open_chat_key);
            }

            Bundle extras = getIntent().getExtras();
            // Log.i(TAG, "change_msg_notification:extras=" + extras + " i=" + getIntent());
            String should_clear_notification_list = getIntent().getStringExtra("CLEAR_NEW_MESSAGE_NOTIFICATION");
            Log.i(TAG, "change_msg_notification:extra:" + should_clear_notification_list);
            if (should_clear_notification_list != null)
            {
                if (should_clear_notification_list.equalsIgnoreCase("1"))
                {
                    change_msg_notification(NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST.value, "", null, null);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "change_msg_notification:EE01:" + e.getMessage());
        }

        // KHANDAQ (04.12.2026): after an app update the key material is repaired on a thread of its own
        // (DbSecretKeyStorage.onApplicationStart). The profile, its wipe and its rekey wait for it, off the main
        // thread, while the start window stays.
        if (DbSecretKeyStorage.upgradeRepairPending())
        {
            new Thread(() -> {
                DbSecretKeyStorage.awaitUpgradeRepair();
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                    {
                        openProfile();
                    }
                });
            }, "kq-key-repair-wait").start();
            return;
        }
        openProfile();
    }

    @Override
    protected void onResume()
    {
        super.onResume();
        // KHANDAQ (09.12.2026): the next launch screen is told at the first screen of every start, not only once the
        // chat list resumes. The system keeps a theme it was told through an update of the app, so the first start
        // after one is drawn in the theme the build before told (a build before task 18 never told the lock's ground),
        // and with the chat list alone telling it, every start that stopped at the lock or the sign-in page was too.
        LaunchTheme.forLock(this, AppLockHelper.isEnabled(this) && AppLockHelper.hasPin(this));
    }

    /**
     * The pending wipe and the move of a profile set aside, then a staged restore, then the staged rekey, then the way
     * to the profile (continueStartup).
     */
    private void openProfile()
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (task 18, A9): the second space has nothing of the main space's to finish first.
            continueStartup();
            return;
        }
        // KHANDAQ (task 18, A11; docs/DESIGN-spaces.md 11, 13.3): Erase everything begun (the preferences and the lock
        // went at once) is finished here, in a fresh process, before anything of the profile is read; the marker goes
        // last, so a start cut short finishes it again.
        if (AppLockHelper.erasePending(this))
        {
            Log.i(TAG, "erase everything: finishing");
            AppLockHelper.finishErase(this);
        }
        // KHANDAQ (Профиль → Детали → Удалить профиль): a pending wipe deletes the encrypted DB here,
        // in this fresh process (no open file handles), before any DB/VFS resolution → onboarding.
        ProfileDetailsActivity.finishPendingWipe(this);
        // KHANDAQ (docs/KEEP-HISTORY.md, level B): a profile set aside, or one set aside opened again, moves here the
        // same way, by renames, before anything of the profile opens; a start cut short finishes it again.
        KeptProfiles.finishPending(this);

        // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 6.4): a backup read, checked and staged in the last run is put in place
        // of the profile here, in this fresh process (no open file handles, no toxcore), before anything of the profile
        // opens; any failure puts this profile back. Renames, a few probes and the Keystore: off the main thread.
        if (restoreResult == null && PasswordBackupHelper.restorePending(this))
        {
            showRestorePage();
            new Thread(() -> {
                ProfileRestore.Result result;
                try
                {
                    result = PasswordBackupHelper.finishPendingRestore(this);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "pending_restore:EE:" + e.getClass().getSimpleName());
                    result = new ProfileRestore.Result(ProfileRestore.Outcome.FAILED, "start");
                }
                final ProfileRestore.Result finished = result;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                    {
                        // Once: the rest of the start (the rekey, the way to the profile) goes on from here.
                        restoreResult = finished;
                        openProfile();
                    }
                });
            }, "kq-restore").start();
            return;
        }

        // KHANDAQ (#10 change password): a staged rekey re-encrypts the DBs here, in this fresh
        // process (no open file handles), before any DB/VFS resolution. Crash-safe / idempotent.
        // It copies + re-encrypts potentially large files, so it runs on a BACKGROUND thread with
        // a progress screen — an ANR-kill mid-rekey would needlessly widen the crash windows.
        if (DbRekeyHelper.hasPendingRekey(this))
        {
            showRekeyPage();
            new Thread(() -> {
                try
                {
                    DbRekeyHelper.performPendingRekeyIfNeeded(this);
                }
                catch (Exception e)
                {
                    Log.i(TAG, "pending_db_rekey:EE:" + e.getMessage());
                }
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed())
                    {
                        continueStartup();
                    }
                });
            }).start();
            return;
        }

        continueStartup();
    }

    /** The page of a password change: a still dot and words on the theme ground, the bars on it too. */
    @SuppressWarnings("deprecation")
    private void showRekeyPage()
    {
        if (findViewById(R.id.rekey_title) != null)
        {
            return;
        }
        setContentView(R.layout.activity_rekey_progress);
        // The title, a live region of its layout, tells nothing under a lock (SEC-01, docs/DESIGN-spaces.md 7.1).
        SpokenOnce.quietUnderLock(findViewById(R.id.rekey_title));
        final int page = AirUi.color(this, R.color.kq_bg);
        final boolean night = HelperGeneric.is_nightmode_active(this);
        getWindow().setStatusBarColor(page);
        getWindow().setNavigationBarColor(page);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(),
                                                                                   getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!night);
        bars.setAppearanceLightNavigationBars(!night);
    }

    /** The page of a restore at the start: the rekey's page with the restore's words. */
    private void showRestorePage()
    {
        showRekeyPage();
        ((TextView) findViewById(R.id.rekey_title)).setText(R.string.restore_in_progress);
        findViewById(R.id.rekey_note).setVisibility(View.GONE);
    }

    /** W27 and W28: what did not come back with the profile, each on a line of its own; read once. */
    private String restoreNotes(final boolean levelOne)
    {
        final StringBuilder out = new StringBuilder();
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        final String kept = prefs.getString(PasswordBackupHelper.RESTORE_NOTES, null);
        prefs.edit().remove(PasswordBackupHelper.RESTORE_NOTES).apply();
        try
        {
            final org.json.JSONObject notes = kept == null ? new org.json.JSONObject() : new org.json.JSONObject(kept);
            if (notes.optBoolean("lookNewer"))
            {
                out.append(getString(R.string.restore_look_newer)).append('\n');
            }
            if (notes.optBoolean("noFiles"))
            {
                out.append(getString(R.string.restore_no_files)).append('\n');
            }
            // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 2.6, 26.12.2026): a version 1 file whose media store did not come
            if (notes.optBoolean("filesDamaged"))
            {
                out.append(getString(R.string.restore_files_damaged)).append('\n');
            }
            final int skipped = notes.optInt("skipped");
            if (skipped > 0)
            {
                out.append(getResources().getQuantityString(R.plurals.restore_skipped, skipped, skipped)).append('\n');
            }
            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 8.3): the messages a restore left out as ended.
            final int autoDeleted = notes.optInt("autoDeleted");
            if (autoDeleted > 0)
            {
                out.append(AirUi.localDigits(this, getResources().getQuantityString(R.plurals.air_autodelete_restored,
                                                                                     autoDeleted, autoDeleted)))
                   .append('\n');
            }
        }
        catch (org.json.JSONException ignored)
        {
            // notes that do not read say nothing
        }
        if (levelOne)
        {
            out.append(getString(R.string.restore_lock_level_one));
        }
        return out.toString().trim();
    }

    private void continueStartup()
    {
        // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 6.4, 6.7, 6.8): the restore is said to be done only once the swap
        // finished; a failure says the profile here stayed; both wait for Continue.
        final ProfileRestore.Result restored = restoreResult;
        if (restored != null && restored.outcome != ProfileRestore.Outcome.NONE)
        {
            showRestorePage();
            final boolean failed = restored.outcome == ProfileRestore.Outcome.FAILED;
            final View dot = findViewById(R.id.rekey_dot);
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(
                    AirUi.color(this, failed ? R.color.kq_danger : R.color.kq_ink)));
            final TextView title = findViewById(R.id.rekey_title);
            final TextView note = findViewById(R.id.rekey_note);
            if (failed)
            {
                title.setText(R.string.restore_password_title);
                // KHANDAQ (PRF-02, docs/PROFILE-BACKUP.md 8 and 10.1, 26.12.2026): W29, never the step, which the log
                // has (finishPendingRestore). A restore that still waits passed its point of no return: the next start
                // finishes it. Any other failure put the profile here back as it was.
                note.setText(PasswordBackupHelper.restorePending(this) ? R.string.restore_finishes_next_start
                                                                       : R.string.restore_profile_unchanged);
                note.setVisibility(View.VISIBLE);
            }
            else
            {
                title.setText(R.string.restore_done);
                final String said = restoreNotes(restored.outcome == ProfileRestore.Outcome.RESTORED_LEVEL_ONE);
                if (!said.isEmpty())
                {
                    note.setText(said);
                    note.setVisibility(View.VISIBLE);
                }
            }
            final View go = findViewById(R.id.rekey_continue);
            go.setVisibility(View.VISIBLE);
            go.setOnClickListener(v -> {
                v.setEnabled(false);
                restoreResult = null;
                continueStartup();
            });
            return;
        }
        // KHANDAQ (#10, redesign E21): a rolled-back password change must never be silent: the user
        // could be relying on the old password being retired. It is said on the page of the operation,
        // which waits for Continue, instead of in a toast that is gone before it is read.
        boolean rekeyAborted = false;
        try
        {
            rekeyAborted = DbRekeyHelper.consumeRekeyAbortedFlag(this);
        }
        catch (Exception ignored)
        {
        }
        if (rekeyAborted)
        {
            showRekeyPage();
            final View dot = findViewById(R.id.rekey_dot);
            ViewCompat.setBackgroundTintList(dot, ColorStateList.valueOf(AirUi.color(this, R.color.kq_danger)));
            ((TextView) findViewById(R.id.rekey_title)).setText(R.string.air_rekey_failed_title);
            ((TextView) findViewById(R.id.rekey_note)).setText(R.string.air_rekey_failed_note);
            final View go = findViewById(R.id.rekey_continue);
            go.setVisibility(View.VISIBLE);
            go.setOnClickListener(v -> {
                v.setEnabled(false);
                proceedStartup();
            });
            return;
        }
        proceedStartup();
    }

    private void proceedStartup()
    {
        // KHANDAQ (04.12.2026): where the start goes is worked out off the main thread: it calls the Android Keystore
        // (resolveDbSecretKey; recoverInconsistentUnlockStateIfNeeded through loadAutoGeneratedKey), which on a busy
        // device kept the main thread past the start of the app. The start window stays meanwhile, and the screen
        // found starts on the main thread, if this one still stands (OffMainStart).
        final Context app = getApplicationContext();
        OffMainStart.run(this, "kq-start-route", () -> route(app), StartMainActivityWrapper::go);
    }

    /**
     * The screen the start goes to, found by route. KHANDAQ (task 18; docs/DESIGN-spaces.md 7.1, 9.1): with the lock up,
     * the lock comes first: the sign-in page, which names the profile (and says it opens), is made under the lock and
     * only once it opened, so no frame with the profile's name or data comes before the PIN. At level 2 the sign-in
     * page names nothing and opens the lock itself (PinActivity MODE_OPEN), so it goes first as before. KHANDAQ
     * (SYS-03, docs/DESIGN-start-without-screen.md §4): the main screen of the open profile is made under the lock too,
     * whenever the lock is due.
     */
    private void go(@Nullable final Class<?> next)
    {
        final Class<?> target = (next != null) ? next : CheckPasswordActivity.class;
        final Intent screen = new Intent(this, target);
        if (lockFirst(target, AppLockHelper.isGateUp(this), AppLockHelper.isLockDue(this),
                      DbSecretKeyStorage.deviceCopiesForbidden(this), Spaces.secondLive()))
        {
            final Intent lock = new Intent(this, PinActivity.class);
            lock.putExtra(PinActivity.EXTRA_MODE, PinActivity.MODE_UNLOCK);
            AppLockHelper.markGateRaised();
            if (target == CheckPasswordActivity.class)
            {
                startUnderLock(this);
            }
            // Only the last of them is made now; the screen under the lock is made when the lock finishes.
            startActivities(new Intent[]{screen, lock});
        }
        else
        {
            startActivity(screen);
        }
        finish();
    }

    /**
     * KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md, section 6, item 3 of commit 8): the sign-in page waits under
     * the PIN, and Tox starts by itself meanwhile, as after a restart, where the gate lets it (rows 1 to 11; the switch
     * and the days unused are the person's start's, who opened the app). Once, until Tox runs again: a start under the
     * lock that brought no Tox is not tried again at each opening (StartGate.triedUnderLock). Main thread; nothing of it
     * keeps the PIN page from coming.
     */
    static void startUnderLock(@NonNull final Context context)
    {
        try
        {
            if (!StartGate.triedUnderLock(context)
                && StartGate.row(StartGate.read(context, ToxStart.Why.UNDER_LOCK)) == StartGate.Row.START)
            {
                ToxStart.ask(context, ToxStart.Why.UNDER_LOCK);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "startUnderLock:EE:" + e.getClass().getSimpleName());
        }
    }

    /**
     * Whether the start shows the lock before the screen it goes to. The sign-in page: while the gate is up, not at
     * level 2. It shows nothing of the profile, which is still closed, and its password is a stronger lock than the
     * PIN, so after the interval in a process unlocked before it comes first, as before. The main screen of the open
     * profile: whenever the lock is due (AppLockHelper.isLockDue), not in the second space, whose lock ends it
     * (SpaceKeeper). The first launch has no profile.
     */
    static boolean lockFirst(final Class<?> next, final boolean gateUp, final boolean lockDue, final boolean levelTwo,
                             final boolean secondSpace)
    {
        if (next == CheckPasswordActivity.class)
        {
            return gateUp && !levelTwo;
        }
        return next == MainActivity.class && lockDue && !secondSpace;
    }

    /**
     * Where the start goes, off the main thread: the profile already open (MainActivity), the first start of the app
     * (AirFirstLaunchActivity), or the sign-in page (CheckPasswordActivity), which asks for the password, says why it
     * does not open, or opens the profile by itself.
     */
    static Class<?> route(final Context context)
    {
        // KHANDAQ (task 18, A9; 3.3): the second space opens straight into the app; its secret came with its PIN.
        if (Spaces.secondLive())
        {
            return MainActivity.class;
        }
        boolean already_mounted = false;

        Log.i(TAG, "0001");
        /* if the database is already mounted, then it means its already unlocked */
        try
        {
            Log.i(TAG, "0002");
            // KHANDAQ: on a fresh first-launch process the VFS is not mounted yet, so the static
            // vfs is null — calling isMounted() on it threw a (caught) NPE on every cold start and
            // spammed a misleading stack trace into logcat, muddying real crash analysis. Guard it.
            if (vfs != null && vfs.isMounted())
            {
                Log.i(TAG, "0003");
                already_mounted = true;
                Log.i(TAG, "0004");
            }
            Log.i(TAG, "0005");
        }
        catch (Exception e)
        {
            Log.i(TAG, "0006");
            e.printStackTrace();
        }

        Log.i(TAG, "0007");

        // KHANDAQ (session persistence): after an explicit logout the mounted-VFS shortcut must be
        // disarmed — the foreground service keeps the process alive across a task swipe, so without
        // this check a relaunch walked straight past the password screen (tester video).
        if (already_mounted
                && DbSecretKeyStorage.isSessionLoggedIn(context)
                && !TextUtils.isEmpty(DbSecretKeyStorage.resolveDbSecretKey(context)))
        {
            Log.i(TAG, "0008");
            /* skip the password enter screen
             * jump directly to MainActivity and try to mount/use the Database
             */
            return MainActivity.class;
        }

        Log.i(TAG, "0010");

        /* now we need to figure out if this is the first time the user starts this app
         */
        if (DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded(context))
        {
            Log.i(TAG, "0011b:recovered orphaned unlock state");
        }

        SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
        boolean pw_set_screen_done = settings.getBoolean("PW_SET_SCREEN_DONE", false);
        final boolean existingDb = DbSecretKeyStorage.hasExistingUserDatabase(context);
        final boolean set_pattern = !pw_set_screen_done && !existingDb;

        Log.i(TAG, "0011");

        if (set_pattern)
        {
            /* this is the first time the user starts this app
             * KHANDAQ (redesign stage 4, E19): first launch in three steps (name, password, ID)
             */
            return AirFirstLaunchActivity.class;
        }
        // KHANDAQ (#8 logout, redesign stage 4, E20): a logged-out profile without a password shows its name and
        // Log in on the sign-in page, which waits for the tap instead of opening by itself; a profile with a password
        // is asked for it there, and its own flag-gate already blocks the auto-unlock after a logout.
        Log.i(TAG, "0012");
        return CheckPasswordActivity.class;
    }

    /**
     * KHANDAQ (inbox #100): whether this start only has to bring back the task: the app icon was tapped (a plain
     * launcher intent, which opens no chat and clears no notification), the task holds other screens, and the app
     * has started in this process. After the process died the task still lists its screens, but nothing behind them
     * runs, so that start goes the whole way, as does one from a notification, a link or a restart.
     */
    static boolean resumesRunningTask(final boolean taskRoot, final boolean appStarted, final Intent intent)
    {
        return !taskRoot && appStarted && isPlainLauncherIntent(intent);
    }

    static boolean isPlainLauncherIntent(final Intent intent)
    {
        return intent != null
               && Intent.ACTION_MAIN.equals(intent.getAction())
               && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
               && intent.getData() == null
               && extract_open_chat_key_from_intent(intent) == null
               && intent.getStringExtra("CLEAR_NEW_MESSAGE_NOTIFICATION") == null;
    }

    @Override
    protected void onNewIntent(Intent intent)
    {
        super.onNewIntent(intent);
        setIntent(intent);
        try
        {
            final String open_chat_key = extract_open_chat_key_from_intent(intent);
            if (open_chat_key != null)
            {
                store_pending_open_chat_key(open_chat_key);
            }
            if (MainActivity.main_activity_s != null)
            {
                HelperMsgNotification.consume_pending_open_chat(MainActivity.main_activity_s);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "onNewIntent:EE:" + e.getMessage());
        }
    }
}

