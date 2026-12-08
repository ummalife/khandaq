package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 9.4): a call to the second space while it is open follows its level: Off
 * rings not at all; No sender name rings without the name or the avatar; No text and Normal name who calls. The main
 * space's calls ring as before, whatever its level.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceCallsTest
{
    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private Context app;
    private Context space;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
    }

    @After
    public void tearDown()
    {
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit();
    }

    private void secondAt(final int level, final boolean notify)
    {
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", new SpacePreferencesTest.MemoryStore()));
        space = Spaces.wrap(app);
        PreferenceManager.getDefaultSharedPreferences(space).edit().putInt(NotificationPreference.KEY_LEVEL, level)
                         .putBoolean(NotificationPreference.KEY_NOTIFY, notify).commit();
    }

    @Test
    public void the_main_space_rings_whatever_its_level()
    {
        Spaces.spacesOn = true;
        PreferenceManager.getDefaultSharedPreferences(app).edit().putInt(NotificationPreference.KEY_LEVEL, NotifyLevel.OFF)
                         .commit();
        assertTrue(SpaceCalls.rings(app));
        assertFalse(SpaceCalls.hidesCaller(app));
    }

    @Test
    public void the_second_space_at_off_does_not_ring()
    {
        secondAt(NotifyLevel.OFF, true);
        assertFalse(SpaceCalls.rings(space));
        // Its notifications switched off are Off too.
        secondAt(NotifyLevel.NORMAL, false);
        assertFalse(SpaceCalls.rings(space));
    }

    @Test
    public void the_second_space_names_the_caller_by_its_level()
    {
        secondAt(NotifyLevel.NO_SENDER, true);
        assertTrue(SpaceCalls.rings(space));
        assertTrue(SpaceCalls.hidesCaller(space));
        secondAt(NotifyLevel.NO_TEXT, true);
        assertTrue(SpaceCalls.rings(space));
        assertFalse(SpaceCalls.hidesCaller(space));
        secondAt(NotifyLevel.NORMAL, true);
        assertFalse(SpaceCalls.hidesCaller(space));
    }

    @Test
    public void the_call_screen_and_its_notification_keep_to_it()
    {
        final String main = bare(read(JAVA + "MainActivity.java"));
        final String launch = body(main, "staticvoidlaunch_incoming_call_activity(booleanvideoCall)");
        assertTrue(launch.contains("if(!SpaceCalls.rings(context_s)){"));
        assertTrue(launch.contains("SpaceCalls.hidesCaller(context_s)?context_s.getString(R.string.notification_incoming_call_title)"));
        final String calling = bare(read(JAVA + "CallingActivity.java"));
        assertTrue(body(calling, "privateStringcall_person_name()").startsWith("{if(SpaceCalls.hidesCaller(this)){"));
        assertTrue(calling.contains("call_stage.setPerson(hidden?\"\":call_person_name(),hidden?null:Callstate.friend_pubkey);"));
    }
}
