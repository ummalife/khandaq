package com.zoffcc.applications.trifa;

import android.Manifest;
import android.app.Activity;
import android.app.Application;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (10.12.2026): one question a visit of the main screen. The system's dialog of notifications closed, Android
 * brought the main screen back, and that return asked the battery question at once (or showed the window of a new
 * version): two questions in a row. Now every return asks NotificationPermission.holdsOthersAtReturn once: while the
 * dialog is due at this start, asked for, or answered since the last return, the others wait, and the next return
 * asks them. Here: the decisions, the order of a new profile's first visit (a cold start, where the database opens
 * after the first return, and a warm one), the dialog of Settings > Notifications, an answer that never came, another
 * request code, nothing held where no dialog came; then the wiring of MainActivity.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class OneQuestionAVisitTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String POST = Manifest.permission.POST_NOTIFICATIONS;

    private Application app;
    private Activity main;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        Spaces.devicePreferences(app).edit().clear().commit();
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit();
        shadowOf(app).denyPermissions(POST);
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        NotificationPermission.forgetVisit();
        main = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @After
    public void tearDown()
    {
        Spaces.devicePreferences(app).edit().clear().commit();
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit();
        NotificationPermission.forgetVisit();
    }

    /** The person says Don't allow: Android offers its rationale from now on. */
    private void refuse()
    {
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, true);
        NotificationPermission.onResult(NotificationPermission.REQUEST_CODE);
    }

    private boolean back()
    {
        return NotificationPermission.holdsOthersAtReturn(main);
    }

    // ---- the decisions ----

    @Test
    public void a_return_holds_the_others_while_the_dialog_is_due_or_belongs_to_the_visit()
    {
        assertFalse(NotificationPermission.holdsAtReturn(false, NotificationPermission.Visit.NONE));
        assertTrue("due at this start", NotificationPermission.holdsAtReturn(true, NotificationPermission.Visit.NONE));
        assertTrue("asked for", NotificationPermission.holdsAtReturn(false, NotificationPermission.Visit.ASKED));
        assertTrue("answered", NotificationPermission.holdsAtReturn(false, NotificationPermission.Visit.ANSWERED));
        assertEquals("the dialog's own return comes after its answer", NotificationPermission.Visit.NONE,
                     NotificationPermission.afterReturn(NotificationPermission.Visit.ANSWERED));
        assertEquals("asked over this return: the next one is its own", NotificationPermission.Visit.ANSWERED,
                     NotificationPermission.afterReturn(NotificationPermission.Visit.ASKED));
        assertEquals(NotificationPermission.Visit.NONE,
                     NotificationPermission.afterReturn(NotificationPermission.Visit.NONE));
    }

    // ---- a new profile ----

    @Test
    public void a_new_profile_on_a_cold_start_the_dialog_alone_then_the_battery_question_at_the_next_return()
    {
        // onResume first, the database after it: the dialog is due, so the battery question does not come before it.
        assertTrue("the first return, before the database", back());
        assertTrue(NotificationPermission.askAtStart(main));
        // Don't allow; the dialog's closing brings the main screen back (or Your ID is ready closes over it).
        refuse();
        assertTrue("the return the dialog's closing brings asks nothing else", back());
        assertFalse("the next return asks the battery question", back());
        assertFalse(back());
    }

    @Test
    public void a_new_profile_on_a_warm_start_the_dialog_asked_before_the_first_return()
    {
        // The database was open: onCreateContinue asked before onResume, and the dialog comes over this return.
        assertTrue(NotificationPermission.askAtStart(main));
        assertTrue("the dialog is coming over this return", back());
        refuse();
        assertTrue("its closing", back());
        assertFalse("the next return", back());
    }

    @Test
    public void allowed_in_the_dialog_the_same()
    {
        assertTrue(NotificationPermission.askAtStart(main));
        shadowOf(app).grantPermissions(POST);
        NotificationPermission.onResult(NotificationPermission.REQUEST_CODE);
        assertTrue(back());
        assertFalse(back());
    }

    // ---- later visits ----

    @Test
    public void the_dialog_of_settings_notifications_holds_the_return_it_brings()
    {
        assertTrue(NotificationPermission.askAtStart(main));
        refuse();
        assertTrue(back());
        assertFalse(back());
        // Settings > Notifications > Allow notifications: refused once, so the dialog.
        assertTrue(NotificationPermission.allow(main));
        NotificationPermission.onResult(NotificationPermission.REQUEST_CODE);
        assertTrue("the return after the second dialog", back());
        assertFalse(back());
        // Refused for good: the tap opens the phone's page, no dialog of the app; its return holds nothing.
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        assertTrue(NotificationPermission.allow(main));
        assertFalse(back());
    }

    @Test
    public void an_answer_that_never_came_holds_one_return_not_every_one()
    {
        assertTrue(NotificationPermission.askAtStart(main));
        // The process went with the dialog up: no answer reaches this one.
        assertTrue(back());
        assertTrue(back());
        assertFalse(back());
    }

    @Test
    public void another_request_code_is_not_the_dialog_of_notifications()
    {
        assertTrue(NotificationPermission.askAtStart(main));
        refuse();
        assertTrue(back());
        assertFalse(back());
        NotificationPermission.onResult(9100);
        NotificationPermission.onResult(3);
        assertFalse(back());
    }

    // ---- where no dialog comes ----

    @Test
    public void nothing_is_held_where_no_dialog_comes()
    {
        // Allowed.
        shadowOf(app).grantPermissions(POST);
        assertFalse(back());
        // Refused before this version: the start asks nothing.
        shadowOf(app).denyPermissions(POST);
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, true);
        assertFalse(back());
        assertFalse(NotificationPermission.askAtStart(main));
        assertFalse(back());
        // Asked on this device already (a new profile, the second space).
        shadowOf(app.getPackageManager()).setShouldShowRequestPermissionRationale(POST, false);
        assertFalse(back());
    }

    @Test
    @Config(sdk = 32)
    public void before_android_13_nothing_is_held()
    {
        assertFalse(back());
        assertFalse(NotificationPermission.askAtStart(main));
        assertFalse(back());
    }

    @Test
    public void held_the_battery_question_stays_due_for_the_next_return()
    {
        // Held, it asks nothing and keeps its once: the next return asks it.
        AirBatteryQuestion.askOnceIfDue(main, true, false);
        assertFalse(AirBatteryQuestion.showing());
        assertFalse(PreferenceManager.getDefaultSharedPreferences(main).getBoolean(AirBatteryQuestion.PREF_ASKED, false));
    }

    // ---- the wiring ----

    @Test
    public void the_main_screen_asks_once_a_return_and_holds_the_battery_question_and_a_new_version()
    {
        final String main = BubbleTokens.read(JAVA + "MainActivity.java");
        final String call = "NotificationPermission.holdsOthersAtReturn(MainActivity.this)";
        assertEquals("once a return", main.indexOf(call), main.lastIndexOf(call));
        final int resume = main.indexOf("protected void onResume()");
        final int hold = main.indexOf("final boolean notificationDialog = " + call + ";");
        final int linkCard = main.indexOf("final boolean linkCard = !idPageNext && LinkRouter.deliverPending(");
        final int battery = main.indexOf("AirBatteryQuestion.askOnceIfDue(MainActivity.this, idPageNext || linkCard"
                                         + " || notificationDialog,");
        final int update = main.indexOf("UpdateFlow.mainReady(MainActivity.this, idPageNext || linkCard"
                                        + " || notificationDialog");
        assertTrue(resume > 0 && linkCard > resume && hold > linkCard && battery > hold && update > battery);
        assertTrue(main.substring(update, main.indexOf(';', update)).contains("|| AirBatteryQuestion.showing()"));
        // The answer reaches it before the return it brings (onRequestPermissionsResult comes before onResume). Since
        // 19.12.2026 no dispatcher of the start asks for storage (StoragePermissionTest).
        final int result = main.indexOf("public void onRequestPermissionsResult(");
        final int ours = main.indexOf("NotificationPermission.onResult(requestCode);", result);
        assertTrue(result > 0 && ours > result);
        assertEquals(-1, main.indexOf("MainActivityPermissionsDispatcher"));
    }
}
