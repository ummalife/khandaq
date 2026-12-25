package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 9.4): a call to the second space while it is open follows its level: Off
 * rings not at all; No sender name rings without the name or the avatar; No text and Normal name who calls. KHANDAQ
 * (SEC-05): the main space's calls ring at every level; at No sender name, and at Off, which never shows more, the
 * call's notification names nobody, nor does the call screen of a call that came in while it stands over a lock, the
 * phone's or the app's. Our own calls name who we call as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class SpaceCallsTest
{
    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    private static final String KEY = "6A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F9";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int[] LEVELS = {NotifyLevel.OFF, NotifyLevel.NO_TEXT, NotifyLevel.NO_SENDER,
                                         NotifyLevel.NORMAL};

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
        ReflectionHelpers.setStaticField(AppLockHelper.class, "gate_raised", false);
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryPubkey", null);
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryIncoming", false);
    }

    private void mainAt(final int level, final boolean notify)
    {
        Spaces.spacesOn = true;
        PreferenceManager.getDefaultSharedPreferences(app).edit().putInt(NotificationPreference.KEY_LEVEL, level)
                         .putBoolean(NotificationPreference.KEY_NOTIFY, notify).commit();
    }

    /** A call under way: theirs, {@code incoming}, or ours. */
    private static void callOn(final boolean incoming)
    {
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryPubkey", KEY);
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryIncoming", incoming);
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
    public void the_main_space_rings_at_every_level()
    {
        for (final int level : LEVELS)
        {
            mainAt(level, true);
            assertTrue(SpaceCalls.rings(app));
            assertFalse(SpaceCalls.hidesCaller(app));
        }
        // Its notifications switched off too.
        mainAt(NotifyLevel.NORMAL, false);
        assertTrue(SpaceCalls.rings(app));
    }

    @Test
    public void the_calls_notification_of_the_main_space_names_who_calls_at_no_text_and_normal_only()
    {
        mainAt(NotifyLevel.NO_SENDER, true);
        assertTrue(SpaceCalls.notificationHidesCaller(app));
        mainAt(NotifyLevel.OFF, true);
        assertTrue("Off shows no more than No sender name", SpaceCalls.notificationHidesCaller(app));
        mainAt(NotifyLevel.NORMAL, false);
        assertTrue("its notifications switched off are Off", SpaceCalls.notificationHidesCaller(app));
        mainAt(NotifyLevel.NO_TEXT, true);
        assertFalse(SpaceCalls.notificationHidesCaller(app));
        mainAt(NotifyLevel.NORMAL, true);
        assertFalse(SpaceCalls.notificationHidesCaller(app));
    }

    @Test
    public void the_call_screen_of_the_main_space_keeps_who_calls_to_itself_over_a_lock_only()
    {
        callOn(true);
        for (final int level : new int[]{NotifyLevel.NO_SENDER, NotifyLevel.OFF})
        {
            mainAt(level, true);
            assertTrue(SpaceCalls.screenHidesCaller(app, true));
            assertFalse("past the lock as usual", SpaceCalls.screenHidesCaller(app, false));
        }
        for (final int level : new int[]{NotifyLevel.NO_TEXT, NotifyLevel.NORMAL})
        {
            mainAt(level, true);
            assertFalse(SpaceCalls.screenHidesCaller(app, true));
            assertFalse(SpaceCalls.screenHidesCaller(app, false));
        }
    }

    @Test
    public void our_call_names_who_we_call_on_the_screen_over_a_lock_as_before()
    {
        for (final int level : new int[]{NotifyLevel.NO_SENDER, NotifyLevel.OFF})
        {
            mainAt(level, true);
            callOn(false);
            assertFalse("our call", SpaceCalls.screenHidesCaller(app, true));
            ReflectionHelpers.setStaticField(HelperCall.class, "callEntryPubkey", null);
            assertFalse("no call under way", SpaceCalls.screenHidesCaller(app, true));
        }
    }

    @Test
    public void a_lock_over_the_call_screen_is_the_phones_or_the_apps()
    {
        assertFalse(SpaceCalls.overLock(app));
        final KeyguardManager keyguard = app.getSystemService(KeyguardManager.class);
        shadowOf(keyguard).setKeyguardLocked(true);
        assertTrue("the phone's lock screen", SpaceCalls.overLock(app));
        shadowOf(keyguard).setKeyguardLocked(false);
        assertFalse(SpaceCalls.overLock(app));
        AppLockHelper.markGateRaised();
        assertTrue("the app's PIN asked", SpaceCalls.overLock(app));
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
        // Its notification and its call screen keep who calls to themselves, over a lock or not.
        assertTrue(SpaceCalls.notificationHidesCaller(space));
        assertTrue(SpaceCalls.screenHidesCaller(space, true));
        assertTrue(SpaceCalls.screenHidesCaller(space, false));
        secondAt(NotifyLevel.NO_TEXT, true);
        assertTrue(SpaceCalls.rings(space));
        assertFalse(SpaceCalls.hidesCaller(space));
        assertFalse(SpaceCalls.notificationHidesCaller(space));
        assertFalse(SpaceCalls.screenHidesCaller(space, true));
        secondAt(NotifyLevel.NORMAL, true);
        assertFalse(SpaceCalls.hidesCaller(space));
        assertFalse(SpaceCalls.notificationHidesCaller(space));
        assertFalse(SpaceCalls.screenHidesCaller(space, true));
    }

    @Test
    public void a_call_that_came_in_is_known_as_theirs_until_it_ends()
    {
        assertFalse("no call", HelperCall.callCameIn());
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryPubkey", KEY);
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryIncoming", true);
        assertTrue(HelperCall.callCameIn());
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryIncoming", false);
        assertFalse("ours", HelperCall.callCameIn());
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryIncoming", true);
        ReflectionHelpers.setStaticField(HelperCall.class, "callEntryPubkey", null);
        assertFalse("ended", HelperCall.callCameIn());
    }

    @Test
    public void the_call_screen_and_its_notification_keep_to_it()
    {
        final String main = bare(read(JAVA + "MainActivity.java"));
        final String launch = body(main, "staticvoidlaunch_incoming_call_activity(booleanvideoCall)");
        assertTrue(launch.contains("if(!SpaceCalls.rings(context_s)){"));
        // "Khandaq", "Incoming call" where the level keeps who calls to itself, as the "notify" vectors have it.
        assertTrue(launch.contains("finalStringcaller=SpaceCalls.notificationHidesCaller(context_s)"
                                   + "?context_s.getString(R.string.notification_app_title)"
                                   + ":Callstate.friend_alias_name;"));
        final String calling = bare(read(JAVA + "CallingActivity.java"));
        final String show = body(calling, "privatevoidshow_person()");
        assertTrue(show.contains("person_hidden=SpaceCalls.screenHidesCaller(this,SpaceCalls.overLock(this));"));
        assertTrue(show.contains("call_name.setText(call_person_name());"));
        assertTrue(show.contains("call_stage.setPerson(person_hidden?\"\":call_person_name(),"
                                 + "person_hidden?null:Callstate.friend_pubkey);"));
        assertTrue(body(calling, "privateStringcall_person_name()").startsWith(
                "{if(person_hidden){returngetString(R.string.notification_incoming_call_title);}"));
        // As the screen starts and comes back, as its window has the focus again, and as the phone's lock goes.
        assertTrue(body(calling, "protectedvoidonCreate(BundlesavedInstanceState)").contains(
                "show_person();show_call_state();"));
        assertTrue(body(calling, "protectedvoidonResume()").contains("super.onResume();show_person();"));
        assertTrue(body(calling, "publicvoidonWindowFocusChanged(booleanhasFocus)").contains(
                "if(hasFocus){hideSystemUI();show_person();}"));
        assertTrue(calling.contains("publicvoidonDismissSucceeded(){show_person();}"));
    }

    @Test
    public void the_notification_of_a_call_under_way_keeps_who_called_to_itself_as_the_calls_notification()
    {
        final String service = bare(read(JAVA + "CallAudioService.java"));
        final String start = body(service, "publicintonStartCommand(Intentintent,intflags,intstartId)");
        assertTrue(start.contains("finalStringperson=(HelperCall.callCameIn()"
                                  + "&&SpaceCalls.notificationHidesCaller(this))"
                                  + "?getString(R.string.notification_app_title):\"\"+Callstate.friend_alias_name;"));
        assertTrue(start.contains("views.setTextViewText(R.id.status_bar_artist_name,person);"));
        assertTrue(start.contains("bigViews.setTextViewText(R.id.status_bar_artist_name,person);"));
    }

    @Test
    public void the_photo_of_a_person_kept_to_the_call_neither_stays_nor_comes_in_later()
    {
        final String stage = bare(read(JAVA + "AirCallStageController.java"));
        final String person = body(stage, "voidsetPerson(@NullablefinalStringtitle,@NullablefinalStringkey)");
        assertTrue(person.contains("avatarName=name;avatarKey=key;avatar.bind(AirTileView.Kind.PERSON,name,"
                                   + "AirModel.Tone.index(key));"));
        assertTrue(person.contains("if(key==null){return;}"));
        assertTrue(person.contains("loadPersonPhoto(activity,tile,key,()->(tile==avatar)&&key.equals(avatarKey));"));
    }
}
