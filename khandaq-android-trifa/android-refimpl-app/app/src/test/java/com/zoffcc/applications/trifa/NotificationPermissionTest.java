package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowLog;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (10.12.2026): the permission of notifications on Android 13 and later, asked once on this device. The main
 * screen asked on every creation (PermissionsDispatcher), so after a refusal a theme, a language or an imported look,
 * each of which makes it again, brought the system's dialog back. Here: the decisions, then the real request on an
 * activity of API 33: the first main screen asks, the one made again after a refusal does not, a refusal from before
 * this version is taken as asked, a person who allowed is never asked and sees no row, below 13 nothing is asked by
 * it; the flag is the device's; a tap on Allow notifications shows the dialog while Android still offers it, else the
 * phone's page of Khandaq's notifications. Then the wiring: the dispatcher of the main screen no longer asks for
 * notifications, Settings > Notifications holds the row first and checks it again on the way back, and the words.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class NotificationPermissionTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String POST = Manifest.permission.POST_NOTIFICATIONS;

    private Application app;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        Spaces.devicePreferences(app).edit().clear().commit();
        shadowOf(app).denyPermissions(POST);
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        ShadowLog.clear();
    }

    @After
    public void tearDown()
    {
        Spaces.devicePreferences(app).edit().clear().commit();
    }

    /** A main screen, made (a first start, or again after a theme, a language or an imported look). */
    private static Activity screen()
    {
        final ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
        return controller.get();
    }

    private static boolean askedForNotifications(final Activity activity)
    {
        final ShadowActivity.PermissionsRequest request = shadowOf(activity).getLastRequestedPermission();
        return request != null && Arrays.asList(request.requestedPermissions).contains(POST);
    }

    // ---- the decisions ----

    @Test
    public void the_first_main_screen_asks_only_on_android_13_not_granted_never_asked_and_never_refused()
    {
        assertTrue(NotificationPermission.asksAtStart(33, false, false, false));
        assertTrue(NotificationPermission.asksAtStart(36, false, false, false));
        assertFalse("below Android 13 there is no such permission", NotificationPermission.asksAtStart(32, false, false,
                                                                                                         false));
        assertFalse("allowed", NotificationPermission.asksAtStart(33, true, false, false));
        assertFalse("asked once on this device", NotificationPermission.asksAtStart(33, false, true, false));
        assertFalse("refused before", NotificationPermission.asksAtStart(33, false, false, true));
    }

    @Test
    public void a_tap_shows_the_dialog_while_android_offers_it_else_the_phones_settings()
    {
        assertEquals(NotificationPermission.Way.DIALOG, NotificationPermission.wayOfTap(33, false, false, false));
        assertEquals("refused once: Android still shows it", NotificationPermission.Way.DIALOG,
                     NotificationPermission.wayOfTap(33, false, true, true));
        assertEquals("refused for good", NotificationPermission.Way.SETTINGS,
                     NotificationPermission.wayOfTap(33, false, true, false));
        assertEquals("allowed, notifications turned off in the phone's settings", NotificationPermission.Way.SETTINGS,
                     NotificationPermission.wayOfTap(33, true, true, false));
        assertEquals("before Android 13: only the phone's settings", NotificationPermission.Way.SETTINGS,
                     NotificationPermission.wayOfTap(32, false, false, false));
        assertTrue(NotificationPermission.rowShown(false));
        assertFalse(NotificationPermission.rowShown(true));
    }

    // ---- on an activity of API 33 ----

    @Test
    public void asked_once_and_never_again_after_a_refusal_however_often_the_screen_is_made()
    {
        final Activity first = screen();
        assertTrue(NotificationPermission.askAtStart(first));
        assertTrue(askedForNotifications(first));
        assertEquals(NotificationPermission.REQUEST_CODE, shadowOf(first).getLastRequestedPermission().requestCode);
        // Refused: Android would show its rationale now, and would show the dialog once more if asked.
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, true);
        for (int remake = 0; remake < 3; remake++)
        {
            final Activity again = screen();
            assertFalse("remake " + remake, NotificationPermission.askAtStart(again));
            assertFalse("remake " + remake, askedForNotifications(again));
        }
        // Refused for good: still nothing.
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        final Activity later = screen();
        assertFalse(NotificationPermission.askAtStart(later));
        assertFalse(askedForNotifications(later));
    }

    @Test
    public void a_refusal_from_before_this_version_is_taken_as_asked()
    {
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, true);
        final Activity first = screen();
        assertFalse(NotificationPermission.askAtStart(first));
        assertFalse(askedForNotifications(first));
        assertTrue(NotificationPermission.asked(app));
    }

    @Test
    public void a_person_who_allowed_is_never_asked_and_sees_no_row()
    {
        shadowOf(app).grantPermissions(POST);
        final Activity first = screen();
        assertFalse(NotificationPermission.askAtStart(first));
        assertFalse(askedForNotifications(first));
        assertFalse("nothing written", NotificationPermission.asked(app));
        assertTrue(NotificationPermission.granted(app));
        assertTrue(NotificationPermission.enabled(app));
        assertFalse(NotificationPermission.rowShown(NotificationPermission.enabled(app)));
    }

    @Test
    @Config(sdk = 32)
    public void before_android_13_nothing_is_asked_by_it()
    {
        final Activity first = screen();
        assertFalse(NotificationPermission.askAtStart(first));
        assertFalse(askedForNotifications(first));
        assertTrue("no runtime permission before 13", NotificationPermission.granted(app));
    }

    @Test
    public void the_flag_is_the_devices_so_a_new_profile_or_the_second_space_does_not_ask_again() throws Exception
    {
        final Activity first = screen();
        assertTrue(NotificationPermission.askAtStart(first));
        // The device's preferences hold it, whatever space runs (Spaces.devicePreferences): with the main space they
        // are the default preferences; a profile's or a space's own settings never see it.
        assertTrue(Spaces.devicePreferences(app).getBoolean(NotificationPermission.PREF_ASKED, false));
        assertTrue(PreferenceManager.getDefaultSharedPreferences(app)
                                    .getBoolean(NotificationPermission.PREF_ASKED, false));
        final String code = BubbleTokens.read(JAVA + "NotificationPermission.java");
        assertTrue(code.contains("return Spaces.devicePreferences(context).getBoolean(PREF_ASKED, false);"));
        assertTrue(code.contains("final SharedPreferences prefs = Spaces.devicePreferences(context);"));
        // A new profile opens on the same device: its main screen does not ask.
        final Activity newProfile = screen();
        assertFalse(NotificationPermission.askAtStart(newProfile));
        assertFalse(askedForNotifications(newProfile));
    }

    @Test
    public void a_tap_on_allow_notifications_asks_while_android_offers_it_then_opens_the_phones_page()
    {
        final Activity settings = screen();
        // Refused once at the start: Android still shows the dialog when the person asks for it.
        assertTrue(NotificationPermission.askAtStart(screen()));
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, true);
        assertTrue(NotificationPermission.allow(settings));
        assertTrue(askedForNotifications(settings));
        // The system's dialog of the permission, not the phone's settings.
        final Intent dialog = shadowOf(settings).getNextStartedActivity();
        assertTrue(dialog == null || !Settings.ACTION_APP_NOTIFICATION_SETTINGS.equals(dialog.getAction()));
        // Refused again, for good: the phone's page of Khandaq's notifications.
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        final Activity later = screen();
        assertTrue(NotificationPermission.allow(later));
        assertFalse(askedForNotifications(later));
        final Intent page = shadowOf(later).getNextStartedActivity();
        assertNotNull(page);
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, page.getAction());
        assertEquals(app.getPackageName(), page.getStringExtra(Settings.EXTRA_APP_PACKAGE));
        // Nothing logged names more than the step.
        for (final ShadowLog.LogItem item : ShadowLog.getLogsForTag("trifa.NotifPermission"))
        {
            assertFalse(item.msg, item.msg.contains(app.getPackageName()));
        }
    }

    // ---- the wiring ----

    @Test
    public void the_dispatcher_of_the_main_screen_no_longer_asks_for_notifications() throws Exception
    {
        // PermissionsDispatcher's generated list of the main screen's startup request.
        final Class<?> dispatcher = Class.forName("com.zoffcc.applications.trifa.MainActivityPermissionsDispatcher");
        final Field field = dispatcher.getDeclaredField("PERMISSION_DUMMYFORPERMISSIONS001");
        field.setAccessible(true);
        final List<String> asked = Arrays.asList((String[]) field.get(null));
        assertFalse("the main screen's dispatcher asks for notifications on every creation: " + asked,
                    asked.contains(POST));
        assertArrayEquals(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                       Manifest.permission.READ_EXTERNAL_STORAGE}, (String[]) field.get(null));
        final String main = BubbleTokens.read(JAVA + "MainActivity.java");
        final int start = main.indexOf("\"M:STARTUP:permissions\"");
        final String startup = main.substring(start, main.indexOf("setupBottomNavigation(savedInstanceState);", start));
        assertTrue(startup.contains("if (Build.VERSION.SDK_INT >= NotificationPermission.FROM_SDK)"));
        assertTrue(startup.indexOf("NotificationPermission.askAtStart(this);")
                   < startup.indexOf("MainActivityPermissionsDispatcher.dummyForPermissions001WithPermissionCheck"));
        assertTrue("the storage dispatcher only below 13", startup.contains("else"));
    }

    @Test
    public void settings_notifications_hold_allow_notifications_first_and_check_it_on_the_way_back()
    {
        final String settings = BubbleTokens.read(JAVA + "SettingsTabFragment.java");
        assertTrue(settings.contains("AirScreenKit.plateOf(context, allow, notify, preview, sound, busySound, "
                                     + "background)"));
        assertTrue(settings.contains("NotificationPermission.rowShown(NotificationPermission.enabled(context))"));
        final String resume = settings.substring(settings.indexOf("public void onResume()"));
        assertTrue("checked again on the way back from the dialog or the phone's settings",
                   resume.substring(0, resume.indexOf("\n    }\n")).contains("showAllowNotifications();"));
        assertTrue(settings.contains("getString(R.string.air_settings_background_notification_failed), true);"));
        final String en = BubbleTokens.read("src/main/res/values/strings_air.xml");
        assertTrue(en.contains("<string name=\"air_settings_allow_notifications\">Allow notifications</string>"));
        assertTrue(en.contains("<string name=\"air_settings_allow_notifications_note\">Android does not show "
                               + "notifications from Khandaq.</string>"));
        for (final String language : new String[]{"ru", "ar", "zh-rCN"})
        {
            final String words = BubbleTokens.read("src/main/res/values-" + language + "/strings_air.xml");
            assertTrue(language, words.contains("name=\"air_settings_allow_notifications\""));
            assertTrue(language, words.contains("name=\"air_settings_allow_notifications_note\""));
        }
    }
}
