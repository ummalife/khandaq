package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;
import android.view.WindowManager;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 18, A4; docs/DESIGN-spaces.md 13.1, 13.2, 9.7): Settings > Privacy > Lock. The intervals are the list
 * of every client, which keeps every interval Android had; a lock turned on for the first time locks after 1 minute and
 * a chosen interval stays; while the lock is on the recent apps take no picture of a screen (Android 13 and later), and
 * below Android 13 every window is kept out of screenshots for it; Lock by hand raises the lock screen only where a PIN
 * lock is on; the rows moved from Password and PIN to Privacy, and Lock stands in the header.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirLockSettingsTest
{
    private static final String MAIN = "src/main/";
    private static final String JAVA = MAIN + "java/com/zoffcc/applications/trifa/";

    private Application app;
    private SharedPreferences prefs;

    /** A screen that tells what it asked of the recent apps. */
    public static class RecordingActivity extends Activity
    {
        Boolean recents;

        @Override
        public void setRecentsScreenshotEnabled(final boolean enabled)
        {
            recents = enabled;
        }
    }

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().clear().commit();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        AppLockHelper.markProcessUnlocked();
    }

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static boolean secure(final Activity screen)
    {
        return (screen.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    private void lockOn(final boolean on)
    {
        prefs.edit().putBoolean(AppLockHelper.PREF_ENABLED, on).commit();
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void the_intervals_are_the_list_of_every_client_and_keep_androids_old_ones()
    {
        assertArrayEquals(new int[]{0, 60, 300, 900, 1800, 3600}, AirLockSettingsActivity.TIMEOUT_SECONDS);
        // 14: every interval Android offered is in the new list, so an install that has a lock keeps its interval.
        for (final int old : new int[]{0, 60, 300, 1800})
        {
            boolean kept = false;
            for (final int each : AirLockSettingsActivity.TIMEOUT_SECONDS)
            {
                kept |= each == old;
            }
            assertTrue(String.valueOf(old), kept);
        }
    }

    @Test
    public void a_lock_turned_on_for_the_first_time_locks_after_a_minute_and_a_chosen_interval_stays()
    {
        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 0).commit();
        AppLockHelper.turnedOn(prefs);
        assertTrue(AppLockHelper.isEnabled(app));
        assertEquals(60, prefs.getInt(AppLockHelper.PREF_TIMEOUT, -1));

        prefs.edit().putInt(AppLockHelper.PREF_TIMEOUT, 1800).putBoolean(AppLockHelper.PREF_TIMEOUT_USER_SET, true)
             .putBoolean(AppLockHelper.PREF_ENABLED, false).commit();
        AppLockHelper.turnedOn(prefs);
        assertEquals(1800, prefs.getInt(AppLockHelper.PREF_TIMEOUT, -1));
        assertEquals(1800, AppLockHelper.timeoutSec(app));
    }

    @Test
    public void while_the_lock_is_on_the_recent_apps_take_no_picture()
    {
        ScreenshotGuard.register(app);
        final RecordingActivity screen = Robolectric.buildActivity(RecordingActivity.class).setup().get();
        assertEquals(Boolean.TRUE, screen.recents);
        lockOn(true);
        assertEquals(Boolean.FALSE, screen.recents);
        // From Android 13 the recent apps alone: screenshots stay as Block screenshots says.
        assertFalse(ScreenshotGuard.lockHidesScreenshots());
        assertFalse(secure(screen));
        lockOn(false);
        assertEquals(Boolean.TRUE, screen.recents);
    }

    @Test
    @Config(sdk = 29)
    public void below_android_13_the_lock_keeps_every_window_out_of_screenshots()
    {
        ScreenshotGuard.register(app);
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        assertTrue(ScreenshotGuard.lockHidesScreenshots());
        assertFalse(secure(screen));
        lockOn(true);
        assertTrue(secure(screen));
        assertTrue(ScreenshotGuard.wantsSecure(prefs));
        lockOn(false);
        assertFalse(secure(screen));
    }

    @Test
    public void lock_by_hand_raises_the_lock_screen_only_with_a_pin_lock()
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        AppLockHelper.lockNow(screen);
        assertNull("no lock: nothing", shadowOf(screen).getNextStartedActivity());
        // A lock by the profile password alone (the builds before the PIN): no PIN screen to raise.
        AppLockHelper.turnedOn(prefs);
        AppLockHelper.lockNow(screen);
        assertNull("no PIN: nothing", shadowOf(screen).getNextStartedActivity());
        assertFalse(AppLockHelper.isGateUp(app));

        AppLockHelper.savePin(app, "4590");
        AppLockHelper.lockNow(screen);
        final Intent started = shadowOf(screen).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(PinActivity.class.getName(), started.getComponent().getClassName());
        assertEquals(PinActivity.MODE_UNLOCK, started.getStringExtra(PinActivity.EXTRA_MODE));
        assertTrue("every further screen is held behind it", AppLockHelper.isGateUp(app));
        AppLockHelper.clearPin(app);
    }

    @Test
    public void the_lock_moved_to_privacy_and_lock_stands_in_the_header() throws IOException
    {
        final String settings = read(JAVA + "SettingsTabFragment.java");
        assertTrue(settings.contains("final Intent lockScreen = new Intent(context, AirLockSettingsActivity.class);"));
        assertTrue(settings.contains("navigationRow(context, R.string.air_lock_title, () -> startActivity(lockScreen))"));
        final String details = read(JAVA + "ProfileDetailsActivity.java");
        assertFalse(details.contains("PinActivity"));
        assertFalse(details.contains("pd_lock_title"));
        assertTrue(read(MAIN + "AndroidManifest.xml").contains(
                "android:name=\"com.zoffcc.applications.trifa.AirLockSettingsActivity\""));
        final String header = read(MAIN + "res/layout/fragment_air.xml");
        assertTrue(header.contains("android:id=\"@+id/air_lock\""));
        assertTrue(header.contains("android:src=\"@drawable/kq_ic_lock\""));
        final String air = read(JAVA + "AirFragment.java");
        assertTrue(air.contains("AppLockHelper.lockNow(activity);"));
        assertTrue(air.contains("showAppearanceChosen();\n        bindLock();"));
        assertTrue(read(JAVA + "SettingsActivity.java").contains("R.string.air_pref_screenshots_lock_summary"));
        assertTrue(read(JAVA + "AirLockSettingsActivity.java").contains("AppLockHelper.turnedOn(prefs);"));
    }

    /**
     * KHANDAQ (redesign v2, C11): the kit's Password and PIN. The rows that open something carry a glyph (the kit's
     * Set PIN its grid), the switches none, the danger rows theirs in the danger colour; Lock now, the kit's main
     * button, under the first group while a lock with its PIN is on, does what the lock of the header does. The rows,
     * their order and their groups stay the contract's (DESIGN-spaces.md 13.2).
     */
    @Test
    public void the_lock_screen_takes_the_kits_glyphs_and_its_lock_now_button() throws IOException
    {
        final String screen = ChatPinsTest.bare(read(JAVA + "AirLockSettingsActivity.java"));
        for (final String row : new String[]{
                "timeoutRow=newAirSettingRow(this,getString(R.string.pd_timeout_title),true)"
                + ".icon(R.drawable.kq_ic_timer);",
                "formatRow=newAirSettingRow(this,getString(R.string.air_lock_format_row),true)"
                + ".icon(R.drawable.kq_ic_keyboard);",
                "changeRow=newAirSettingRow(this,getString(R.string.air_lock_change_pin),true)"
                + ".icon(R.drawable.kq_ic_grid_3x3);",
                ".icon(R.drawable.kq_ic_key).detail(getString(R.string.air_lock_new_recovery_detail));",
                ".icon(R.drawable.kq_ic_user_round_plus).detail(getString(R.string.air_space_create_detail));",
                ".danger().icon(R.drawable.kq_ic_trash_2)"
                + ".detail(getString(R.string.air_lock_erase_everything_detail));",
                ".danger().icon(R.drawable.kq_ic_trash_2).detail(getString(R.string.air_space_delete_detail));"})
        {
            assertTrue(row, screen.contains(row));
        }
        assertFalse("the switches carry no glyph", screen.contains("getString(R.string.pd_lock_title),false).icon("));
        // The contract's first group, its note, then Lock now, then the key group.
        assertTrue(screen.contains("AirScreenKit.plateOf(this,lockRow,timeoutRow,formatRow,changeRow,biometricRow(),"
                                   + "levelRow()),recentsNote);"));
        final int group = screen.indexOf("levelRow()),recentsNote);");
        final int lockNow = screen.indexOf("lockNowGroup=AirScreenKit.addSection(column,null,null,lockNow);");
        final int keys = screen.indexOf("keyGroup=AirScreenKit.addSection(");
        assertTrue(group > 0 && lockNow > group && keys > lockNow);
        assertTrue(screen.contains("finalAirGlyphButtonlockNow=AirScreenKit.accentButton(this,"
                                   + "getString(R.string.air_lock_now),R.drawable.kq_ic_lock);"));
        assertTrue(screen.contains(
                "lockNow.setOnClickListener(v->AppLockHelper.lockNow(AirLockSettingsActivity.this));"));
        assertTrue(screen.contains("lockNowGroup.setVisibility(lockSwitch.isChecked()&&AppLockHelper.hasPin(this)"
                                   + "?View.VISIBLE:View.GONE);"));
        // Not in the second space, whose lock ends its process (its rows are built apart).
        final String second = screen.substring(screen.indexOf("privatevoidbuildSecondSpace(){"));
        assertFalse(second.substring(0, second.indexOf("privatevoidmakeSpace(")).contains("lockNow"));
    }
}
