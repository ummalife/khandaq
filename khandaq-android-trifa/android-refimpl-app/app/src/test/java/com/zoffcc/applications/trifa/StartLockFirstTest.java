package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 7.1, 9.1): a start with the lock up shows the lock before anything of the
 * profile. The sign-in page names the profile and says it opens, so it is made under the lock, once the lock opened;
 * without a lock, at level 2 (where the page opens the lock itself and names nothing) and for the first launch, the
 * start goes as before. KHANDAQ (SYS-03, docs/DESIGN-start-without-screen.md §4): the main screen of the open profile
 * is made under the lock too, whenever the lock is due: in a process not yet unlocked, and after the interval in one
 * unlocked before. The sign-in page keeps its rule: after the interval it comes first, as before; it shows nothing of
 * the profile, which is still closed, and its password is a stronger lock than the PIN.
 */
public class StartLockFirstTest
{
    private static final Class<?> SIGN_IN = CheckPasswordActivity.class;
    private static final Class<?> OPEN_PROFILE = MainActivity.class;

    @Test
    public void the_lock_comes_before_the_sign_in_page_while_the_gate_is_up()
    {
        assertTrue(StartMainActivityWrapper.lockFirst(SIGN_IN, true, true, false, false));
        assertFalse("no lock up", StartMainActivityWrapper.lockFirst(SIGN_IN, false, false, false, false));
        assertFalse("after the interval in a process unlocked before: the page first, as before",
                    StartMainActivityWrapper.lockFirst(SIGN_IN, false, true, false, false));
        assertFalse("level 2 opens its own lock first",
                    StartMainActivityWrapper.lockFirst(SIGN_IN, true, true, true, false));
        assertFalse("the first launch has no profile",
                    StartMainActivityWrapper.lockFirst(AirFirstLaunchActivity.class, true, true, false, false));
    }

    @Test
    public void the_lock_comes_before_the_open_profile_whenever_it_is_due()
    {
        assertTrue("a process not yet unlocked",
                   StartMainActivityWrapper.lockFirst(OPEN_PROFILE, true, true, false, false));
        assertTrue("after the interval in a process unlocked before",
                   StartMainActivityWrapper.lockFirst(OPEN_PROFILE, false, true, false, false));
        assertTrue("at level 2 as well", StartMainActivityWrapper.lockFirst(OPEN_PROFILE, true, true, true, false));
        assertFalse("nothing due", StartMainActivityWrapper.lockFirst(OPEN_PROFILE, false, false, false, false));
        assertFalse("the second space locks by ending",
                    StartMainActivityWrapper.lockFirst(OPEN_PROFILE, true, true, true, true));
    }

    @Test
    public void the_screen_is_made_under_the_lock()
    {
        final String go = body(bare(read("src/main/java/com/zoffcc/applications/trifa/StartMainActivityWrapper.java")),
                               "privatevoidgo(");
        assertTrue(go.contains("if(lockFirst(target,AppLockHelper.isGateUp(this),AppLockHelper.isLockDue(this),"
                               + "DbSecretKeyStorage.deviceCopiesForbidden(this),Spaces.secondLive()))"));
        assertTrue(go.contains("lock.putExtra(PinActivity.EXTRA_MODE,PinActivity.MODE_UNLOCK);"));
        // The gate is up until the PIN is in, as when the gate raises it over a screen. Under the sign-in page Tox starts
        // by itself meanwhile (commit 8, StartByItselfTest), before either screen is asked for.
        assertTrue(go.contains("AppLockHelper.markGateRaised();if(target==CheckPasswordActivity.class){"
                               + "startUnderLock(this);}startActivities(newIntent[]{screen,lock});"));
    }

    @Test
    public void the_tap_on_the_service_notification_goes_through_the_first_screen()
    {
        final String built = body(bare(read("src/main/java/com/zoffcc/applications/trifa/HelperToxNotification.java")),
                                  "privatestaticNotificationbuild_foreground_notification(");
        assertTrue(built.contains("finalIntentnotificationIntent=newIntent(c,StartMainActivityWrapper.class);"));
        assertFalse("not the main screen itself", built.contains("MainActivity.class"));
        assertTrue(built.contains("notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|"
                                  + "Intent.FLAG_ACTIVITY_CLEAR_TOP);"));
        // Its own request code: with 0 it would be one PendingIntent with MyExternReceiver's, of the same screen.
        assertTrue(built.contains("PendingIntent.getActivity(c,ONGOING_NOTIFICATION_ID,notificationIntent,"
                                  + "PendingIntent.FLAG_IMMUTABLE);"));
    }
}
