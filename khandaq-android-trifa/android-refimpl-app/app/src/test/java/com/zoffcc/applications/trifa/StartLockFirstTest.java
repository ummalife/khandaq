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
 * start goes as before.
 */
public class StartLockFirstTest
{
    @Test
    public void the_lock_comes_before_the_sign_in_page()
    {
        assertTrue(StartMainActivityWrapper.lockFirst(true, true, false));
        assertFalse("no lock up", StartMainActivityWrapper.lockFirst(true, false, false));
        assertFalse("level 2 opens its own lock first", StartMainActivityWrapper.lockFirst(true, true, true));
        assertFalse("another screen (the first launch, the open profile)",
                    StartMainActivityWrapper.lockFirst(false, true, false));
    }

    @Test
    public void the_sign_in_page_is_made_under_the_lock()
    {
        final String go = body(bare(read("src/main/java/com/zoffcc/applications/trifa/StartMainActivityWrapper.java")),
                               "privatevoidgo(");
        assertTrue(go.contains("if(lockFirst(target==CheckPasswordActivity.class,AppLockHelper.isGateUp(this),"
                               + "DbSecretKeyStorage.deviceCopiesForbidden(this)))"));
        assertTrue(go.contains("lock.putExtra(PinActivity.EXTRA_MODE,PinActivity.MODE_UNLOCK);"));
        // The lock last: only the top of the stack is made now.
        assertTrue(go.contains("startActivities(newIntent[]{screen,lock});"));
    }
}
