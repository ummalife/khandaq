package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18, A9; docs/DESIGN-spaces.md 3.3, 13.1, 13.3, F14): where the second space opens and closes. The
 * process takes the handoff before anything of a profile is read; the lock opens the second space's slot by the
 * switch; the settings of a space open only its own slot; the second space's lock ends it; it opens straight into the
 * app with its own secret, joins no public group by itself, and none of the main space's ways out (its wipe, backup,
 * import, export) runs inside it.
 */
public class SpaceSwitchWiringTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private static String code(final String name)
    {
        return bare(read(JAVA + name));
    }

    /** Without bare(): these files hold the MIME type "*" + "/*", which bare() takes for a comment. */
    private static String plain(final String name)
    {
        return read(JAVA + name).replaceAll("\\s+", "");
    }

    @Test
    public void the_process_learns_its_space_first()
    {
        final String onCreate = body(code("MainApplication.java"), "publicvoidonCreate()");
        assertTrue(onCreate.startsWith("{try{SpaceKeeper.atStart(this);}"));
    }

    @Test
    public void the_lock_opens_the_second_space_by_the_switch()
    {
        final String pin = code("PinActivity.java");
        final String answered = body(pin, "privatevoidanswered(finalLockSession.Resultresult)");
        assertTrue(answered.contains("if(result.opened!=null&&result.opened.index==1){openSecond(result.opened);return;}"));
        assertTrue(body(pin, "privatevoidhandOver(").contains("SpaceKeeper.switchTo(this,slot)"));
        // The settings of a space open only its own slot.
        final String attempt = body(pin, "privatevoidattempt(finalStringtyped)");
        assertTrue(attempt.contains("finalintonly=unlockMode()?-1:spaceIndex;"));
        assertTrue(attempt.contains("lock.attemptAt(typed,only)"));
        assertTrue(pin.contains("spaceIndex=Spaces.secondLive()?1:0;"));
    }

    @Test
    public void the_second_space_s_lock_ends_it()
    {
        final String helper = code("AppLockHelper.java");
        assertTrue(body(helper, "staticvoidlockNow(").contains("if(Spaces.secondLive()){SpaceKeeper.close(a,true);return;}"));
        assertTrue(helper.contains("if(Spaces.secondLive()){SpaceKeeper.close(a,true);return;}finalIntenti;"));
        assertTrue(helper.contains("SpaceAutoLock.left(a.getApplicationContext(),"));
        assertTrue(helper.contains("SpaceAutoLock.back();"));
    }

    @Test
    public void the_service_is_stopped_before_the_process_ends()
    {
        // Taken down with the process, the system would start it again alone, and the next screen would not start Tox.
        final String keeper = code("SpaceKeeper.java");
        assertTrue(body(keeper, "staticvoidrestart(").startsWith("{stopServices(context);"));
        assertTrue(body(keeper, "staticvoidclose(").contains("removeTasks(context);stopServices(context);System.exit(0);"));
        assertTrue(body(keeper, "staticvoidstopServices(").contains("stopService(newIntent(context.getApplicationContext(),TrifaToxService.class))"));
    }

    @Test
    public void the_second_space_opens_straight_into_the_app_with_its_secret()
    {
        assertTrue(body(code("StartMainActivityWrapper.java"), "staticClass<?>route(")
                           .startsWith("{if(Spaces.secondLive()){returnMainActivity.class;}"));
        final String keys = code("DbSecretKeyStorage.java");
        assertTrue(body(keys, "staticStringresolveDbSecretKey(").contains("returnsecond.secret;"));
        assertTrue(body(keys, "staticbooleandeviceCopiesForbidden(").startsWith("{if(Spaces.secondLive()){returntrue;}"));
        assertTrue(body(keys, "staticvoidwipeUserProfile(").contains("if(context==null||Spaces.secondLive())"));
        assertTrue(code("CommunityAutoJoin.java").contains("if(Spaces.secondLive()){return;}"));
    }

    @Test
    public void the_main_space_s_ways_out_stay_out_of_the_second()
    {
        assertTrue(code("ProfileDetailsActivity.java").contains("staticvoidwipeProfile(finalActivityactivity){if(Spaces.secondLive())"));
        assertTrue(plain("PasswordBackupHelper.java").contains("if(uri==null||Spaces.secondLive())"));
        assertTrue(plain("ToxProfileImportHelper.java").contains("if(uri==null||Spaces.secondLive())"));
        assertTrue(code("ExportActivity.java").contains("if(Spaces.secondLive()){finish();return;}"));
        assertTrue(plain("MaintenanceActivity.java").contains("if(Spaces.secondLive()){"));
        assertTrue(code("ProfileContentFragment.java").contains("SpaceKeeper.close(requireActivity(),true);"));
    }
}
