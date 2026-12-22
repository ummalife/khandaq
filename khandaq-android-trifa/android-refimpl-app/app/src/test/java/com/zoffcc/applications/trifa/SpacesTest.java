package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A8; docs/DESIGN-spaces.md 3.1): a context of the second space gives its preferences and folders,
 * the device's lock settings stay the device's, and with the switch off or in the main space every root is what it
 * was.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpacesTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";

    private Context app;
    private SpacePreferencesTest.MemoryStore store;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        store = new SpacePreferencesTest.MemoryStore();
    }

    @After
    public void tearDown()
    {
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
    }

    private void runSecond()
    {
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", store));
    }

    private String defaultName()
    {
        return app.getPackageName() + "_preferences";
    }

    @Test
    public void the_switch_is_off_in_this_build()
    {
        assertFalse(Spaces.SPACES);
    }

    @Test
    public void with_the_switch_off_nothing_moves()
    {
        Spaces.spacesOn = false;
        // A space set while the switch is off is not run, and nothing is routed.
        Spaces.run(new Spaces.Live(ID, "secret", store));
        assertFalse(Spaces.secondLive());
        assertSame(app, Spaces.wrap(app));
        assertNull(Spaces.preferences(defaultName()));
        assertNull(Spaces.dir(app, "dbs"));
        assertNull(Spaces.cacheDir(app));
        assertNull(Spaces.externalFilesDir(app, null));
        assertEquals(app.getFilesDir(), Spaces.savedataDir(app));
        assertSame(PreferenceManager.getDefaultSharedPreferences(app), Spaces.devicePreferences(app));
        assertEquals(new File(app.getNoBackupFilesDir(), "wallpapers/main"), KqPhotoFolder.of(app).dir);
    }

    @Test
    public void each_of_the_two_gates_of_the_switch_holds_by_itself()
    {
        // A space handed to run() while the switch is off is never run, even with the switch on afterwards.
        Spaces.spacesOn = false;
        Spaces.run(new Spaces.Live(ID, "secret", store));
        Spaces.spacesOn = true;
        assertFalse(Spaces.secondLive());
        assertNull(Spaces.liveId());
        // A space that runs routes nothing once the switch is off.
        runSecond();
        assertTrue(Spaces.secondLive());
        Spaces.spacesOn = false;
        assertFalse(Spaces.secondLive());
        assertNull(Spaces.live());
        assertSame(app, Spaces.wrap(app));
        assertNull(Spaces.preferences(defaultName()));
    }

    @Test
    public void the_main_space_keeps_every_root_with_the_switch_on()
    {
        Spaces.spacesOn = true;
        assertSame(app, Spaces.wrap(app));
        assertNull(Spaces.preferences(defaultName()));
        assertNull(Spaces.dir(app, "dbs"));
        assertEquals(app.getFilesDir(), Spaces.savedataDir(app));
        assertSame(PreferenceManager.getDefaultSharedPreferences(app), Spaces.devicePreferences(app));
        assertEquals(new File(app.getNoBackupFilesDir(), "wallpapers/main"), KqPhotoFolder.of(app).dir);
    }

    @Test
    public void a_context_of_the_second_space_gives_its_folders()
    {
        runSecond();
        final Context space = Spaces.wrap(app);
        assertTrue(space instanceof SpaceContext);
        final File own = new File(app.getFilesDir(), "spaces/" + ID);
        assertEquals(new File(own, "dbs"), space.getDir("dbs", Context.MODE_PRIVATE));
        assertEquals(new File(own, "vfs"), space.getDir("vfs", Context.MODE_PRIVATE));
        assertTrue(space.getDir("dbs", Context.MODE_PRIVATE).isDirectory());
        // A folder of the app that is no space's stays the app's.
        assertEquals(app.getDir("other", Context.MODE_PRIVATE), space.getDir("other", Context.MODE_PRIVATE));
        assertEquals(new File(app.getCacheDir(), "spaces/" + ID), space.getCacheDir());
        assertEquals(new File(app.getExternalFilesDir(null), "spaces/" + ID), space.getExternalFilesDir(null));
        assertEquals(new File(app.getExternalFilesDir(null), "spaces/" + ID + "/Pictures"),
                     space.getExternalFilesDir("Pictures"));
        assertEquals(own, Spaces.savedataDir(app));
        assertEquals(new File(app.getNoBackupFilesDir(), "wallpapers/" + ID), KqPhotoFolder.of(app).dir);
        // Wrapped once only.
        assertSame(space, Spaces.wrap(space));
    }

    @Test
    public void the_second_space_s_settings_never_reach_a_plain_file()
    {
        runSecond();
        final Context space = Spaces.wrap(app);
        final SharedPreferences spaceDefaults = PreferenceManager.getDefaultSharedPreferences(space);
        assertTrue(spaceDefaults instanceof SpacePreferences);
        assertSame(spaceDefaults, space.getSharedPreferences(defaultName(), Context.MODE_PRIVATE));
        spaceDefaults.edit().putString("theme", "night").commit();
        space.getSharedPreferences("message_pins", Context.MODE_PRIVATE).edit().putInt("pins", 2).commit();
        // In the space's store, not in the app's XML files.
        assertEquals("night", store.files.get(defaultName()).get("theme"));
        assertEquals(2, store.files.get("message_pins").get("pins"));
        assertFalse(app.getSharedPreferences(defaultName(), Context.MODE_PRIVATE).contains("theme"));
        assertFalse(app.getSharedPreferences("message_pins", Context.MODE_PRIVATE).contains("pins"));
        // The device's own files stay the device's.
        assertFalse(space.getSharedPreferences("lingver_preference", Context.MODE_PRIVATE)
                         instanceof SpacePreferences);
    }

    @Test
    public void the_lock_reads_the_device_s_settings_in_the_second_space()
    {
        app.getSharedPreferences(defaultName(), Context.MODE_PRIVATE).edit()
           .putBoolean(AppLockHelper.PREF_ENABLED, true).putBoolean(AppLockHelper.PREF_ERASE_AFTER_TEN, true).commit();
        runSecond();
        final Context space = Spaces.wrap(app);
        assertTrue(Spaces.devicePreferences(space).getBoolean(AppLockHelper.PREF_ENABLED, false));
        assertTrue(AppLockHelper.isEnabled(space));
        assertTrue(AppLockHelper.eraseAfterTen(space));
        // The space's preferences hold no device switch.
        assertFalse(PreferenceManager.getDefaultSharedPreferences(space).contains(AppLockHelper.PREF_ENABLED));
        // The interval is the space's.
        PreferenceManager.getDefaultSharedPreferences(space).edit()
                         .putInt(AppLockHelper.PREF_TIMEOUT, 300).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
                         .commit();
        assertEquals(300, AppLockHelper.timeoutSec(space));
        assertEquals(-1, app.getSharedPreferences(defaultName(), Context.MODE_PRIVATE)
                            .getInt(AppLockHelper.PREF_TIMEOUT, -1));
        // Recent apps and screenshots: the second space exists only behind the lock.
        assertTrue(ScreenshotGuard.lockOn(PreferenceManager.getDefaultSharedPreferences(space)));
    }
}
