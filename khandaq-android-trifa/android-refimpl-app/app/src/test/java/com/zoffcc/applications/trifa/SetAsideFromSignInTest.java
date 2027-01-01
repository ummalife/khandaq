package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, level B, 01.01.2027): the way out of a profile that does not open, and Forgot the
 * password?, set the profile aside instead of deleting it: the note of the work, Tox stopped, the first screen asked
 * for in a task of its own, then the end of the process, as a delete did it, so that the next start moves the profile
 * aside in a fresh process (KeptProfilesTest) and goes on to the first launch. No wipe is noted, the key is gone from
 * memory, and nothing starts Tox by itself meanwhile. Open of a profile set aside goes the same way.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SetAsideFromSignInTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String KEY = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";

    @Rule
    public final OwnFolders own = new OwnFolders();
    @Rule
    public final Screens screens = new Screens();

    private Context app;
    private SharedPreferences prefs;
    private Runnable logOutBefore;
    private Runnable exitBefore;
    private String keyBefore;

    private final AtomicInteger logOuts = new AtomicInteger();
    private final AtomicInteger exits = new AtomicInteger();
    private Intent startedAtLogOut;
    private Intent started;
    private String note;
    private String key;
    private StartGate.Row row;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        logOutBefore = KeptProfileRows.logOut;
        exitBefore = KeptProfileRows.exit;
        keyBefore = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
    }

    @After
    public void tearDown()
    {
        KeptProfileRows.logOut = logOutBefore;
        KeptProfileRows.exit = exitBefore;
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = keyBefore;
        prefs.edit().clear().commit();
    }

    /** A profile on the phone, which a restart of the phone would start by itself. */
    private void profile() throws IOException
    {
        Files.write(new File(app.getDir("dbs", Context.MODE_PRIVATE), MainActivity.MAIN_DB_NAME).toPath(),
                    new byte[1024]);
        prefs.edit().putString("kq_own_tox_pubkey", KEY).putBoolean("PW_SET_SCREEN_DONE", true).commit();
        Files.write(new File(app.getFilesDir(), "savedata.tox").toPath(), new byte[32]);
    }

    private Activity signIn()
    {
        final Activity page = screens.build(Activity.class).setup().get();
        KeptProfileRows.logOut = () -> {
            logOuts.incrementAndGet();
            startedAtLogOut = shadowOf(page).peekNextStartedActivity();
        };
        KeptProfileRows.exit = () -> {
            exits.incrementAndGet();
            started = shadowOf(page).getNextStartedActivity();
            note = prefs.getString(KeptProfiles.PREF_PENDING, null);
            key = TRIFAGlobals.PREF__DB_secrect_key__user_hash;
            row = StartGate.row(StartGate.read(app, ToxStart.Why.RESTART));
        };
        return page;
    }

    private void restartedOnce()
    {
        assertEquals("Tox stops once", 1, logOuts.get());
        assertNull("before anything is started", startedAtLogOut);
        assertEquals("the process ends once", 1, exits.get());
        assertNotNull("the first screen is asked for before the process ends", started);
        assertEquals(StartMainActivityWrapper.class.getName(), started.getComponent().getClassName());
        final int task = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
        assertEquals("in a task of its own", task, started.getFlags() & task);
        assertEquals("the key is gone from memory", "", key);
        assertEquals("nothing starts Tox by itself meanwhile", StartGate.Row.ERASING, row);
        assertFalse("no wipe", prefs.contains(ProfileDetailsActivity.PREF__pending_profile_wipe));
    }

    @Test
    public void forgot_the_password_sets_the_profile_aside_and_starts_again() throws IOException
    {
        profile();
        TRIFAGlobals.PREF__DB_secrect_key__user_hash = KEY;
        final Activity page = signIn();

        assertTrue(KeptProfileRows.setAsideAndRestart(page, KeptProfiles.REASON_FORGOT));
        restartedOnce();
        assertEquals("aside:" + KeptProfiles.REASON_FORGOT, note);
        assertFalse("which goes on to the first launch", prefs.getBoolean("PW_SET_SCREEN_DONE", true));
    }

    @Test
    public void open_of_a_profile_set_aside_starts_again_the_same_way() throws IOException
    {
        profile();
        assertTrue(KeptProfiles.askSetAside(app, KeptProfiles.REASON_NOT_OPENED));
        KeptProfiles.finishPending(app);
        final String folder = KeptProfiles.list(app).get(0).folder;
        profile();
        final Activity page = signIn();

        assertTrue(KeptProfileRows.openAndRestart(page, folder));
        restartedOnce();
        assertEquals("open:" + folder, note);
    }

    @Test
    public void the_sign_in_page_sets_aside_and_deletes_nothing() throws IOException
    {
        final String page = new String(Files.readAllBytes(Paths.get(JAVA + "CheckPasswordActivity.java")),
                                       StandardCharsets.UTF_8);
        assertTrue("Forgot the password?",
                   page.contains("KeptProfileRows.setAsideAndRestart(this, KeptProfiles.REASON_FORGOT)"));
        assertTrue("a profile that does not open",
                   page.contains("KeptProfileRows.setAsideAndRestart(this, KeptProfiles.REASON_NOT_OPENED)"));
        assertFalse("no wipe is noted there any more", page.contains("PREF__pending_profile_wipe"));
    }
}
