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

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import static com.zoffcc.applications.trifa.HelperMsgNotification.change_msg_notification;
import static com.zoffcc.applications.trifa.HelperMsgNotification.extract_open_chat_key_from_intent;
import static com.zoffcc.applications.trifa.HelperMsgNotification.store_pending_open_chat_key;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST;
import static com.zoffcc.applications.trifa.TrifaToxService.vfs;


public class StartMainActivityWrapper extends AppCompatActivity
{
    private static final String TAG = "trifa.MainActivityWrpr";
    boolean set_pattern = true;

    @Override
    protected void onCreate(Bundle savedInstanceState)
    {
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
        MainActivity.resources = this.getResources();
        MainActivity.metrics = MainActivity.resources.getDisplayMetrics();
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

    /** The pending wipe, then the staged rekey, then the way to the profile (continueStartup). */
    private void openProfile()
    {
        // KHANDAQ (Профиль → Детали → Удалить профиль): a pending wipe deletes the encrypted DB here,
        // in this fresh process (no open file handles), before any DB/VFS resolution → onboarding.
        try
        {
            final SharedPreferences wprefs = PreferenceManager.getDefaultSharedPreferences(this);
            if (wprefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false))
            {
                Log.i(TAG, "pending_profile_wipe: wiping profile");
                wprefs.edit().remove(ProfileDetailsActivity.PREF__pending_profile_wipe).commit();
                DbSecretKeyStorage.wipeUserProfile(this);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "pending_profile_wipe:EE:" + e.getMessage());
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
        final int page = AirUi.color(this, R.color.kq_bg);
        final boolean night = HelperGeneric.is_nightmode_active(this);
        getWindow().setStatusBarColor(page);
        getWindow().setNavigationBarColor(page);
        final WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(),
                                                                                   getWindow().getDecorView());
        bars.setAppearanceLightStatusBars(!night);
        bars.setAppearanceLightNavigationBars(!night);
    }

    private void continueStartup()
    {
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
                && DbSecretKeyStorage.isSessionLoggedIn(this)
                && !TextUtils.isEmpty(DbSecretKeyStorage.resolveDbSecretKey(this)))
        {
            Log.i(TAG, "0008");
            /* skip the password enter screen
             * jump directly to MainActivity and try to mount/use the Database
             */
            Intent pattern = new Intent(this, MainActivity.class);
            startActivity(pattern);

            Log.i(TAG, "0009");

            finish();
        }
        else
        {
            Log.i(TAG, "0010");

            /* now we need to figure out if this is the first time the user starts this app
             */
            if (DbSecretKeyStorage.recoverInconsistentUnlockStateIfNeeded(this))
            {
                Log.i(TAG, "0011b:recovered orphaned unlock state");
            }

            SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(this);
            boolean pw_set_screen_done = settings.getBoolean("PW_SET_SCREEN_DONE", false);
            final boolean existingDb = DbSecretKeyStorage.hasExistingUserDatabase(this);
            set_pattern = !pw_set_screen_done && !existingDb;

            // KHANDAQ (#8 logout): a skip-password (auto-generated-key) profile must also honour an
            // explicit logout on cold start. CheckPasswordActivity auto-unlocks a no-password profile
            // WITHOUT checking the logged-in flag (prefersManualPasswordUnlock==false short-circuits
            // its || gate), so after «Выйти» + process kill the next launch walked straight back into
            // the account. Route a logged-out no-password profile to onboarding (welcome → create /
            // import) instead. Manual-password profiles are unaffected — they still go to
            // CheckPasswordActivity, whose own flag-gate already blocks auto-unlock after logout.
            final boolean loggedOutNoPw = existingDb
                    && !DbSecretKeyStorage.prefersManualPasswordUnlock(this)
                    && !DbSecretKeyStorage.isSessionLoggedIn(this);

            Log.i(TAG, "0011");

            if (set_pattern)
            {
                /* this is the first time the user starts this app
                 * KHANDAQ (redesign stage 4, E19): first launch in three steps (name, password, ID)
                 */
                Intent pattern = new Intent(this, AirFirstLaunchActivity.class);
                startActivity(pattern);
                finish();
            }
            else if (loggedOutNoPw)
            {
                // KHANDAQ (redesign stage 4, E20): a logged-out profile without a password shows its name
                // and Log in on the sign-in page, which waits for the tap instead of opening by itself.
                Intent pattern = new Intent(this, CheckPasswordActivity.class);
                startActivity(pattern);
                finish();
            }
            else
            {
                Log.i(TAG, "0012");

                /* the user has already started the app and set a password
                 * now prompt to enter the password
                 */
                Intent pattern = new Intent(this, CheckPasswordActivity.class);
                startActivity(pattern);
                finish();
            }
        }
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

