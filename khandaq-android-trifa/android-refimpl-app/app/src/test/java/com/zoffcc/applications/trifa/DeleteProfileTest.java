package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (23.12.2026): Delete profile on the You screen asks for the first screen, in a task of its own, before its
 * process ends, as Erase everything and Forgot the password? do, so the start that deletes the profile follows at once.
 * Before, nothing started it, and the profile's files stayed on the phone until Khandaq was opened again. When the
 * process ends, Tox has stopped, the flag of the wipe stands, the key is gone from memory, and nothing starts Tox by
 * itself (row 2 of StartGate) until that start has deleted the profile (StartMainActivityWrapper; the deletion:
 * LockEraseTest).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class DeleteProfileTest
{
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Rule
    public final Screens screens = new Screens();

    private Context app;
    private SharedPreferences prefs;
    private Runnable logOutBefore;
    private Runnable exitBefore;
    private String keyBefore;

    private final AtomicInteger logOuts = new AtomicInteger();
    private final AtomicInteger exits = new AtomicInteger();
    /** What stood when Tox stopped, and when the process ended. */
    private Intent startedAtLogOut;
    private Intent started;
    private boolean flagged;
    private String key;
    private StartGate.Row row;

    /** The screen Delete is asked from, with the word of its toast, which the resources of a unit test do not hold. */
    public static class YouScreen extends Activity
    {
        private Resources words;

        @Override
        public Resources getResources()
        {
            if (words == null)
            {
                final Resources real = super.getResources();
                words = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
                {
                    @Override
                    public CharSequence getText(final int id)
                    {
                        return (id == R.string.pd_delete_profile) ? "Delete profile" : super.getText(id);
                    }
                };
            }
            return words;
        }
    }

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        logOutBefore = ProfileDetailsActivity.logOut;
        exitBefore = ProfileDetailsActivity.exit;
        keyBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
    }

    @After
    public void tearDown()
    {
        ProfileDetailsActivity.logOut = logOutBefore;
        ProfileDetailsActivity.exit = exitBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = keyBefore;
        prefs.edit().clear().commit();
    }

    /** A profile in use, which a restart of the phone would start by itself: its database, its anchor and its save. */
    private void profile() throws IOException
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        prefs.edit().putString("kq_own_tox_pubkey", KEY).putBoolean("PW_SET_SCREEN_DONE", true).commit();
        Files.write(new File(app.getFilesDir(), "savedata.tox").toPath(), new byte[32]);
    }

    private StartGate.Row gate()
    {
        return StartGate.row(StartGate.read(app, ToxStart.Why.RESTART));
    }

    @Test
    public void the_first_screen_is_asked_for_before_the_process_ends() throws IOException
    {
        profile();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY;
        assertEquals("a restart of the phone would start it", StartGate.Row.START, gate());
        final Activity you = screens.build(YouScreen.class).setup().get();
        ProfileDetailsActivity.logOut = () -> {
            logOuts.incrementAndGet();
            startedAtLogOut = shadowOf(you).peekNextStartedActivity();
        };
        ProfileDetailsActivity.exit = () -> {
            exits.incrementAndGet();
            started = shadowOf(you).getNextStartedActivity();
            flagged = prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false);
            key = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
            row = gate();
        };

        ProfileDetailsActivity.wipeProfile(you);

        assertEquals("Tox stops once", 1, logOuts.get());
        assertNull("before anything is started", startedAtLogOut);
        assertEquals("the process ends once", 1, exits.get());
        assertNotNull("the first screen is asked for before the process ends", started);
        assertEquals(StartMainActivityWrapper.class.getName(), started.getComponent().getClassName());
        final int task = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
        assertEquals("in a task of its own, with no screen of the one before", task, started.getFlags() & task);
        assertTrue("the wipe waits for that start", flagged);
        assertFalse("which goes on to the first launch", prefs.getBoolean("PW_SET_SCREEN_DONE", true));
        assertEquals("the key is gone from memory", "", key);
        assertEquals("nothing starts Tox by itself meanwhile", StartGate.Row.ERASING, row);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): with the flag of the wipe stands the mark that the token the profile gave
     * out goes before any other is given out (PushOff), when the process ends.
     */
    @Test
    public void with_the_flag_of_the_wipe_the_token_of_the_profile_is_marked_to_go_first() throws IOException
    {
        profile();
        final Activity you = screens.build(YouScreen.class).setup().get();
        final boolean[] marked = new boolean[1];
        ProfileDetailsActivity.logOut = () -> {
        };
        ProfileDetailsActivity.exit = () -> {
            flagged = prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false);
            marked[0] = PushOff.deleteFirstMarked(Spaces.devicePreferences(app));
        };

        ProfileDetailsActivity.wipeProfile(you);

        assertTrue(flagged);
        assertTrue("the token of the profile marked to go first", marked[0]);
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1d): with the flag of the wipe, in its commit, the mark of the opening goes:
     * until the next profile opens, no crash file or report takes a line of the log of the one deleted (ReportLog).
     */
    @Test
    public void with_the_flag_of_the_wipe_the_mark_of_the_opening_goes() throws IOException
    {
        profile();
        prefs.edit().putLong(ReportLog.SINCE, 1_767_350_000_123L).commit();
        final Activity you = screens.build(YouScreen.class).setup().get();
        final boolean[] marked = {true};
        ProfileDetailsActivity.logOut = () -> {
        };
        ProfileDetailsActivity.exit = () -> {
            flagged = prefs.getBoolean(ProfileDetailsActivity.PREF__pending_profile_wipe, false);
            marked[0] = Spaces.devicePreferences(app).contains(ReportLog.SINCE);
        };

        ProfileDetailsActivity.wipeProfile(you);

        assertTrue(flagged);
        assertFalse("the mark of the opening gone", marked[0]);
    }
}
