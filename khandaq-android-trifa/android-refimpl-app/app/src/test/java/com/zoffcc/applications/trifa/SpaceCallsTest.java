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
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 18; docs/DESIGN-spaces.md 9.4): a call to the second space while it is open follows its level: Off
 * rings not at all; No sender name rings without the name or the avatar; No text and Normal name who calls. KHANDAQ
 * (SEC-05): the main space's calls ring at every level; at No sender name, and at Off, which never shows more, the
 * call's notification names nobody, nor does the call screen of a call that came in while it stands over a lock, the
 * phone's or the app's. Our own calls name who we call as before. KHANDAQ (SEC-05, A4): the notification of a call
 * under way names nobody, nor shows a photo, where the level keeps the person to the call: in the main space a call
 * that came in at No sender name and at Off; in the second space at those levels any call, ours too, and a group's.
 * KHANDAQ (S2): so does the call screen of the second space, over a lock or not, and it calls the person of our own
 * call "Khandaq", as that notification does; theirs stays "Incoming call".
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
    public void the_call_screen_of_the_second_space_keeps_the_person_of_any_call_to_itself_at_no_sender_name_and_off()
    {
        // KHANDAQ (S2; docs/DESIGN-spaces.md 9.4): the second space's level keeps who we call and who calls us to the
        // call screen alike, over a lock or not, as the notification of a call under way (A4). Off never shows more
        // than No sender name; there a call that came in does not ring, so the screen is our call's.
        final String[] names = {"No sender name", "Off"};
        final int[] levels = {NotifyLevel.NO_SENDER, NotifyLevel.OFF};
        for (int i = 0; i < levels.length; i++)
        {
            secondAt(levels[i], true);
            callOn(false);
            assertTrue(names[i] + ", ours", SpaceCalls.screenHidesCaller(space, false));
            assertTrue(names[i] + ", ours over a lock", SpaceCalls.screenHidesCaller(space, true));
            callOn(true);
            assertTrue(names[i] + ", theirs", SpaceCalls.screenHidesCaller(space, false));
        }
        secondAt(NotifyLevel.NORMAL, false);
        callOn(false);
        assertTrue("its notifications switched off are Off", SpaceCalls.screenHidesCaller(space, false));
        for (final int level : new int[]{NotifyLevel.NO_TEXT, NotifyLevel.NORMAL})
        {
            secondAt(level, true);
            callOn(false);
            assertFalse(SpaceCalls.screenHidesCaller(space, false));
            assertFalse(SpaceCalls.screenHidesCaller(space, true));
            callOn(true);
            assertFalse(SpaceCalls.screenHidesCaller(space, true));
        }
    }

    @Test
    public void the_call_screen_says_incoming_call_for_a_person_kept_to_their_call_and_khandaq_for_ours()
    {
        // KHANDAQ (S2; docs/DESIGN-spaces.md 9.4): ours as the notification of a call under way says it (A4), and as
        // CallKit says it on iOS (CALL-04).
        assertEquals(R.string.notification_incoming_call_title, SpaceCalls.screenWord(true));
        assertEquals(R.string.notification_app_title, SpaceCalls.screenWord(false));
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
        // KHANDAQ (S2): the top line and the name say the screen's word for a person kept to the call, "Incoming call"
        // for theirs and "Khandaq" for ours (SpaceCalls.screenWord); the stage shows nobody's tone and no photo.
        assertTrue(show.contains("top_text_line_str1=person_hidden?call_person_name():"));
        assertTrue(show.contains("call_name.setText(call_person_name());"));
        assertTrue(show.contains("call_stage.setPerson(person_hidden?\"\":call_person_name(),"
                                 + "person_hidden?null:Callstate.friend_pubkey);"));
        assertTrue(body(calling, "privateStringcall_person_name()").startsWith(
                "{if(person_hidden){returngetString(SpaceCalls.screenWord(HelperCall.callCameIn()));}"));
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
        // KHANDAQ (SEC-05, A4): who the level keeps to the call, in either space (ongoingHidesPerson).
        assertTrue(start.contains("finalStringperson=SpaceCalls.ongoingHidesPerson(this,HelperCall.callCameIn())"
                                  + "?getString(R.string.notification_app_title):\"\"+Callstate.friend_alias_name;"));
        assertTrue(start.contains("views.setTextViewText(R.id.status_bar_artist_name,person);"));
        assertTrue(start.contains("bigViews.setTextViewText(R.id.status_bar_artist_name,person);"));
    }

    @Test
    public void the_notification_of_a_call_that_came_in_to_the_main_space_shows_no_photo_where_it_names_nobody()
    {
        // KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.4): "without the name or the photo", over the device's lock
        // screen too, where the notification is public.
        for (final int level : new int[]{NotifyLevel.NO_SENDER, NotifyLevel.OFF})
        {
            mainAt(level, true);
            callOn(true);
            assertTrue("theirs", SpaceCalls.ongoingHidesPerson(app, HelperCall.callCameIn()));
            callOn(false);
            assertFalse("ours", SpaceCalls.ongoingHidesPerson(app, HelperCall.callCameIn()));
            assertFalse("a group's", SpaceCalls.ongoingHidesPerson(app, false));
        }
        for (final int level : new int[]{NotifyLevel.NO_TEXT, NotifyLevel.NORMAL})
        {
            mainAt(level, true);
            callOn(true);
            assertFalse(SpaceCalls.ongoingHidesPerson(app, HelperCall.callCameIn()));
        }
        // The photo comes in only where the person is named: the face of the placeholder stays otherwise.
        final String service = bare(read(JAVA + "CallAudioService.java"));
        assertTrue(body(service, "privatenotification_and_builderbuildNotification(intplaybackStatus)").contains(
                "if((fname!=null)&&!SpaceCalls.ongoingHidesPerson(this,HelperCall.callCameIn()))"
                + "{put_vfs_image_on_imageview_real_remoteviews(this,n,ONGOING_CALL_AUDIO_NOTIFICATION_ID,"));
    }

    @Test
    public void the_notification_of_a_call_under_way_in_the_second_space_names_nobody_at_no_sender_name_and_off()
    {
        // KHANDAQ (SEC-05, A4): the second space's level keeps who calls us and who we call to the call alike, and the
        // group of a group call; Off never shows more than No sender name.
        for (final int level : new int[]{NotifyLevel.NO_SENDER, NotifyLevel.OFF})
        {
            secondAt(level, true);
            assertTrue("theirs", SpaceCalls.ongoingHidesPerson(space, true));
            assertTrue("ours, or a group's", SpaceCalls.ongoingHidesPerson(space, false));
        }
        secondAt(NotifyLevel.NORMAL, false);
        assertTrue("its notifications switched off are Off", SpaceCalls.ongoingHidesPerson(space, false));
        for (final int level : new int[]{NotifyLevel.NO_TEXT, NotifyLevel.NORMAL})
        {
            secondAt(level, true);
            assertFalse(SpaceCalls.ongoingHidesPerson(space, true));
            assertFalse(SpaceCalls.ongoingHidesPerson(space, false));
        }
    }

    @Test
    public void the_notification_of_a_group_call_under_way_names_the_group_where_the_level_lets_it()
    {
        // KHANDAQ (SEC-05, A4): a group's call never came in, so the main space names the group at every level.
        final String service = bare(read(JAVA + "GroupGroupAudioService.java"));
        final String start = body(service, "publicintonStartCommand(Intentintent,intflags,intstartId)");
        assertTrue(start.contains("finalStringgroup_title=SpaceCalls.ongoingHidesPerson(this,false)"
                                  + "?getString(R.string.notification_app_title)"
                                  + ":HelperGroup.get_effective_group_title("));
        assertTrue(start.contains("views.setTextViewText(R.id.status_bar_track_name,group_title);"));
        assertTrue(start.contains("bigViews.setTextViewText(R.id.status_bar_track_name,group_title);"));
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
