package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSoundPool;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.List;

import static com.zoffcc.applications.trifa.SoundPolicy.Sound.MESSAGE_IN;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.NONE;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.NOTIFICATION;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (sounds, 29.11): what KhandaqSounds takes from the phone (a call, the ringer, Do Not Disturb, the switch)
 * and how it plays (docs/SOUNDS.md, rules 2, 4, 5 and 6): the chat drops on a pool of their own with
 * USAGE_ASSISTANCE_SONIFICATION, the call tones on one with USAGE_VOICE_COMMUNICATION_SIGNALLING, the ringback in a
 * loop, one chat sound per 1.5 s across all chats.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class KhandaqSoundsTest
{
    private static final long NOW = 1_800_000_000_000L;

    private Context context;
    private AudioManager audio;
    private NotificationManager nm;
    private boolean chatSoundsBefore;
    private String setBefore;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        audio = context.getSystemService(AudioManager.class);
        nm = context.getSystemService(NotificationManager.class);
        chatSoundsBefore = ChatSoundPreference.on;
        ChatSoundPreference.on = true;
        setBefore = SoundSet.chosen;
        SoundSet.chosen = SoundSet.DROPS;
        noCall();
        KhandaqSounds.resetForTest();
        KhandaqSounds.load(context);
    }

    @After
    public void tearDown()
    {
        KhandaqSounds.resetForTest();
        ChatSoundPreference.on = chatSoundsBefore;
        SoundSet.chosen = setBefore;
        noCall();
    }

    private static void noCall()
    {
        Callstate.state = 0;
        Callstate.audio_group_active = false;
        Callstate.audio_ngc_group_active = false;
    }

    private static ShadowSoundPool chat()
    {
        return shadowOf(KhandaqSounds.chatPool);
    }

    private static ShadowSoundPool call()
    {
        return shadowOf(KhandaqSounds.callPool);
    }

    private static void loadAll()
    {
        chat().notifyResourceLoaded(R.raw.khandaq_message_in, true);
        chat().notifyResourceLoaded(R.raw.khandaq_message_out, true);
        call().notifyResourceLoaded(R.raw.khandaq_call_outgoing, true);
        call().notifyResourceLoaded(R.raw.khandaq_call_connected, true);
        call().notifyResourceLoaded(R.raw.khandaq_call_ended, true);
    }

    private static int usage(final SoundPool pool)
    {
        final AudioAttributes attributes = ReflectionHelpers.getField(pool, "mAttributes");
        assertEquals(AudioAttributes.CONTENT_TYPE_SONIFICATION, attributes.getContentType());
        return attributes.getUsage();
    }

    private static List<ShadowSoundPool.Playback> played(final ShadowSoundPool pool, final int sound)
    {
        return pool.getResourcePlaybacks(sound);
    }

    @Test
    public void chat_drops_and_call_tones_play_with_their_own_audio_attributes()
    {
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION, usage(KhandaqSounds.chatPool));
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING, usage(KhandaqSounds.callPool));
    }

    // ---- message_out ----

    @Test
    public void a_send_plays_message_out_once_on_the_chat_pool()
    {
        loadAll();
        KhandaqSounds.messageSent();
        final List<ShadowSoundPool.Playback> out = played(chat(), R.raw.khandaq_message_out);
        assertEquals(1, out.size());
        assertEquals(0, out.get(0).loop);
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_in));
        // Not throttled: each send is its own.
        KhandaqSounds.messageSent();
        assertEquals(2, played(chat(), R.raw.khandaq_message_out).size());
    }

    @Test
    public void the_switch_a_call_a_quiet_ringer_and_do_not_disturb_keep_message_out_quiet()
    {
        loadAll();
        ChatSoundPreference.on = false;
        KhandaqSounds.messageSent();
        ChatSoundPreference.on = true;

        Callstate.state = 1;
        KhandaqSounds.messageSent();
        noCall();
        Callstate.audio_ngc_group_active = true;
        KhandaqSounds.messageSent();
        noCall();
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        KhandaqSounds.messageSent();
        audio.setMode(AudioManager.MODE_IN_CALL);
        KhandaqSounds.messageSent();
        audio.setMode(AudioManager.MODE_NORMAL);

        audio.setRingerMode(AudioManager.RINGER_MODE_SILENT);
        KhandaqSounds.messageSent();
        audio.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
        KhandaqSounds.messageSent();
        audio.setRingerMode(AudioManager.RINGER_MODE_NORMAL);

        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY);
        KhandaqSounds.messageSent();
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE);
        KhandaqSounds.messageSent();
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_out));

        KhandaqSounds.messageSent();
        assertEquals(1, played(chat(), R.raw.khandaq_message_out).size());
    }

    // ---- version 2, rule 9: the set ----

    /** Every set's message_in and message_out, loaded. */
    private static void loadEverySet()
    {
        for (final String set : SoundSet.ALL)
        {
            for (final int raw : KhandaqSounds.chatRaw(set))
            {
                chat().notifyResourceLoaded(raw, true);
            }
        }
    }

    @Test
    public void every_set_is_loaded_at_start_from_its_own_files()
    {
        assertEquals(R.raw.khandaq_message_in, KhandaqSounds.chatRaw("drops")[0]);
        assertEquals(R.raw.khandaq_message_out, KhandaqSounds.chatRaw("drops")[1]);
        assertEquals(R.raw.khandaq_wood_message_in, KhandaqSounds.chatRaw("wood")[0]);
        assertEquals(R.raw.khandaq_bubbles_message_out, KhandaqSounds.chatRaw("bubbles")[1]);
        assertEquals(R.raw.khandaq_message_in, KhandaqSounds.chatRaw("glass")[0]);
        final java.util.Set<Integer> files = new java.util.HashSet<>();
        for (final String set : SoundSet.ALL)
        {
            final int[] raw = KhandaqSounds.chatRaw(set);
            // The file the decision names is the one the pool plays: R.raw has it under that name.
            assertEquals(set, rawId(SoundSet.rawName(set, MESSAGE_IN)), raw[0]);
            assertEquals(set, rawId(SoundSet.rawName(set, SoundPolicy.Sound.MESSAGE_OUT)), raw[1]);
            files.add(raw[0]);
            files.add(raw[1]);
        }
        assertEquals(10, files.size());
    }

    private static int rawId(final String name)
    {
        try
        {
            return R.raw.class.getField(name).getInt(null);
        }
        catch (ReflectiveOperationException e)
        {
            throw new AssertionError("R.raw has no " + name);
        }
    }

    @Test
    public void the_chosen_set_plays_message_out_and_message_in_and_no_other_set_does()
    {
        loadEverySet();
        SoundSet.chosen = SoundSet.WOOD;
        KhandaqSounds.messageSent();
        assertEquals(1, played(chat(), R.raw.khandaq_wood_message_out).size());
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_out));

        assertEquals(MESSAGE_IN, KhandaqSounds.arrived(new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true)
                                                                         .soundSet(SoundSet.WOOD)));
        assertEquals(1, played(chat(), R.raw.khandaq_wood_message_in).size());
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_in));

        SoundSet.chosen = SoundSet.PAPER;
        KhandaqSounds.messageSent();
        assertEquals(1, played(chat(), R.raw.khandaq_paper_message_out).size());
        assertEquals(1, played(chat(), R.raw.khandaq_wood_message_out).size());
    }

    @Test
    public void a_sound_not_loaded_yet_is_skipped_not_played_late()
    {
        KhandaqSounds.messageSent();
        loadAll();
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_out));
    }

    // ---- message_in, notification and the burst limit ----

    @Test
    public void message_in_plays_on_the_chat_pool_and_holds_back_the_next_chat_sound_for_1_5_s()
    {
        loadAll();
        final SoundPolicy.Facts onScreen = new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true);
        assertEquals(MESSAGE_IN, KhandaqSounds.arrived(onScreen));
        assertEquals(1, played(chat(), R.raw.khandaq_message_in).size());

        assertEquals(NONE, KhandaqSounds.arrived(onScreen));
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_499L));
        assertEquals(NONE, KhandaqSounds.arrived(onScreen));
        assertEquals(1, played(chat(), R.raw.khandaq_message_in).size());

        ShadowSystemClock.advanceBy(Duration.ofMillis(1L));
        assertEquals(MESSAGE_IN, KhandaqSounds.arrived(onScreen));
        assertEquals(2, played(chat(), R.raw.khandaq_message_in).size());
    }

    @Test
    public void a_notification_counts_for_the_burst_limit_across_chats_and_is_not_played_here()
    {
        loadAll();
        assertEquals(NOTIFICATION, KhandaqSounds.messageArrived(0L, false, false, true));
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_in));
        assertEquals(NONE, KhandaqSounds.messageArrived(0L, false, false, true));
        assertEquals(NONE, KhandaqSounds.arrived(new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true)));

        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500L));
        assertEquals(NOTIFICATION, KhandaqSounds.messageArrived(0L, false, false, true));
    }

    @Test
    public void in_a_call_or_for_a_reaction_the_notification_comes_without_its_sound()
    {
        Callstate.state = 1;
        assertEquals(NONE, KhandaqSounds.messageArrived(0L, false, false, true));
        noCall();
        audio.setMode(AudioManager.MODE_RINGTONE);
        assertEquals(NONE, KhandaqSounds.messageArrived(0L, false, false, true));
        audio.setMode(AudioManager.MODE_NORMAL);
        assertEquals(NONE, KhandaqSounds.messageArrived(0L, true, false, true));
        // Neither held the next one back.
        assertEquals(NOTIFICATION, KhandaqSounds.messageArrived(0L, false, false, true));
    }

    @Test
    public void the_ringer_and_do_not_disturb_as_the_phone_says_them()
    {
        assertFalse(KhandaqSounds.ringerQuiet(context));
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS);
        assertTrue(KhandaqSounds.ringerQuiet(context));
        // A system notification is the system's to keep quiet.
        assertEquals(NOTIFICATION, KhandaqSounds.messageArrived(0L, false, false, true));
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
        audio.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
        assertTrue(KhandaqSounds.ringerQuiet(context));
        audio.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
        assertFalse(KhandaqSounds.ringerQuiet(context));
    }

    @Test
    public void a_call_is_ours_a_group_voice_chat_or_the_phone_s_own()
    {
        assertFalse(KhandaqSounds.inCall(context));
        Callstate.state = 1;
        assertTrue(KhandaqSounds.inCall(context));
        noCall();
        Callstate.audio_group_active = true;
        assertTrue(KhandaqSounds.inCall(context));
        noCall();
        audio.setMode(AudioManager.MODE_IN_CALL);
        assertTrue(KhandaqSounds.inCall(context));
        audio.setMode(AudioManager.MODE_NORMAL);
        assertFalse(KhandaqSounds.inCall(context));
    }

    /**
     * KHANDAQ (task 49, docs/DESIGN-ear-playback.md): each of the app's own calls, and the communication mode, which
     * the ear sets too: a new message's sound keeps quiet at the ear as in a call.
     */
    @Test
    public void each_call_of_the_app_and_the_communication_mode_are_a_call()
    {
        assertFalse(KhandaqSounds.inCall(context));
        Callstate.state = 1;
        assertTrue("a call of a person", KhandaqSounds.inCall(context));
        noCall();
        Callstate.audio_group_active = true;
        assertTrue("a group's voice chat", KhandaqSounds.inCall(context));
        noCall();
        Callstate.audio_ngc_group_active = true;
        assertTrue("a new group's voice chat", KhandaqSounds.inCall(context));
        noCall();
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        assertTrue("the communication mode", KhandaqSounds.inCall(context));
        audio.setMode(AudioManager.MODE_NORMAL);
        assertFalse(KhandaqSounds.inCall(context));
    }

    @Test
    public void backlog_is_a_late_delivery_or_what_comes_in_the_grace_of_coming_back()
    {
        final long longAgo = NOW - 60_000L;
        assertTrue(KhandaqSounds.isBacklog(NOW - 45_001L, longAgo, NOW));
        assertFalse(KhandaqSounds.isBacklog(NOW - 45_000L, longAgo, NOW));
        assertFalse(KhandaqSounds.isBacklog(0L, longAgo, NOW));
        assertTrue(KhandaqSounds.isBacklog(0L, NOW - 2_999L, NOW));
        assertFalse(KhandaqSounds.isBacklog(0L, NOW - 3_000L, NOW));
    }

    // ---- call tones ----

    @Test
    public void the_ringback_loops_on_the_call_pool_and_connected_and_ended_play_once()
    {
        loadAll();
        KhandaqSounds.CALL.ringingOut();
        final List<ShadowSoundPool.Playback> ringback = played(call(), R.raw.khandaq_call_outgoing);
        assertEquals(1, ringback.size());
        assertEquals(-1, ringback.get(0).loop);

        KhandaqSounds.CALL.connected();
        KhandaqSounds.CALL.connected();
        KhandaqSounds.CALL.ended();
        KhandaqSounds.CALL.ended();
        assertEquals(1, played(call(), R.raw.khandaq_call_connected).size());
        assertEquals(0, played(call(), R.raw.khandaq_call_connected).get(0).loop);
        assertEquals(1, played(call(), R.raw.khandaq_call_ended).size());
        assertEquals(0, played(call(), R.raw.khandaq_call_ended).get(0).loop);
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_in));
        assertFalse(chat().wasResourcePlayed(R.raw.khandaq_message_out));
    }

    @Test
    public void a_ringback_asked_for_before_it_loaded_starts_when_it_is_in_unless_the_call_is_over()
    {
        KhandaqSounds.CALL.ringingOut();
        call().notifyResourceLoaded(R.raw.khandaq_call_outgoing, true);
        assertEquals(-1, played(call(), R.raw.khandaq_call_outgoing).get(0).loop);
        KhandaqSounds.CALL.ended();

        KhandaqSounds.resetForTest();
        KhandaqSounds.load(context);
        KhandaqSounds.CALL.ringingOut();
        KhandaqSounds.CALL.ended();
        call().notifyResourceLoaded(R.raw.khandaq_call_outgoing, true);
        assertFalse(call().wasResourcePlayed(R.raw.khandaq_call_outgoing));
    }

    @Test
    public void their_call_rings_with_the_phone_so_no_tone_of_ours_rings_it()
    {
        loadAll();
        KhandaqSounds.CALL.ringingIn();
        KhandaqSounds.CALL.ended();
        assertFalse(call().wasResourcePlayed(R.raw.khandaq_call_outgoing));
        assertFalse(call().wasResourcePlayed(R.raw.khandaq_call_ended));
    }

    @Test
    public void the_sounds_load_off_the_main_thread_and_the_application_does_not_wait_for_them() throws Exception
    {
        // KHANDAQ (04.12.2026): SoundPool opened each file on the main thread at the start of the app, which on a busy
        // device held it past the start ("failed to complete startup").
        KhandaqSounds.resetForTest();
        KhandaqSounds.lastLoadThread = null;
        assertTrue(android.os.Looper.getMainLooper().isCurrentThread());
        KhandaqSounds.init(context);
        // At most EarTestRig.HANG_MS, a detector of a hang: a busy machine may run the loading thread late.
        final long until = System.currentTimeMillis() + EarTestRig.HANG_MS;
        while ((KhandaqSounds.callPool == null || KhandaqSounds.lastLoadThread == null)
               && (System.currentTimeMillis() < until))
        {
            Thread.sleep(10);
        }
        assertNotNull(KhandaqSounds.chatPool);
        assertNotNull(KhandaqSounds.lastLoadThread);
        assertNotSame(android.os.Looper.getMainLooper().getThread(), KhandaqSounds.lastLoadThread);
    }

    @Test
    public void a_ringback_asked_for_before_the_sounds_are_in_starts_once_its_tone_is()
    {
        // The sounds load on a thread of their own now: a call may ask for its ringback before the pools exist.
        KhandaqSounds.resetForTest();
        KhandaqSounds.CALL.ringingOut();
        KhandaqSounds.load(context);
        call().notifyResourceLoaded(R.raw.khandaq_call_outgoing, true);
        assertEquals(-1, played(call(), R.raw.khandaq_call_outgoing).get(0).loop);
        KhandaqSounds.CALL.ended();
    }

}
