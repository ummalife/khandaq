package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SoundPolicy.Event.CALL_CONNECTED;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.CALL_ENDED;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.CALL_RINGING_OUT;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.MESSAGE_ARRIVED;
import static com.zoffcc.applications.trifa.SoundPolicy.Event.MESSAGE_SENT;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.MESSAGE_IN;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.MESSAGE_OUT;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.NONE;
import static com.zoffcc.applications.trifa.SoundPolicy.Sound.NOTIFICATION;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (sounds, 29.11): every rule of docs/SOUNDS.md that decides which sound plays, on the pure function that
 * decides it (SoundPolicy).
 */
public class SoundPolicyTest
{
    /** On the elapsedRealtime clock: well past the burst limit of a sound at 1 ms. */
    private static final long NOW = 600_000L;

    /** A new message from someone else in the chat open on screen, with the app in front and nothing in the way. */
    private static SoundPolicy.Facts inOpenChat()
    {
        return new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true).nowMs(NOW);
    }

    /** A new message from someone else in another chat, with the app in front: the app plays the notification. */
    private static SoundPolicy.Facts inOtherChat()
    {
        return new SoundPolicy.Facts().appInForeground(true).nowMs(NOW);
    }

    /** A new message told by a system notification, with the app in the background. */
    private static SoundPolicy.Facts inBackground()
    {
        return new SoundPolicy.Facts().systemNotification(true).nowMs(NOW);
    }

    private static SoundPolicy.Sound arrived(final SoundPolicy.Facts facts)
    {
        return SoundPolicy.decide(MESSAGE_ARRIVED, facts);
    }

    // ---- rule 1: message_in ----

    @Test
    public void a_new_message_in_the_open_chat_plays_message_in()
    {
        assertEquals(MESSAGE_IN, arrived(inOpenChat()));
    }

    @Test
    public void the_open_chat_of_an_app_in_the_background_is_not_visible_so_it_is_a_notification()
    {
        assertEquals(NOTIFICATION, arrived(inOpenChat().appInForeground(false)));
        assertEquals(NOTIFICATION, arrived(inOpenChat().appInForeground(false).systemNotification(true)));
    }

    @Test
    public void our_own_messages_never_play()
    {
        assertEquals(NONE, arrived(inOpenChat().own(true)));
        assertEquals(NONE, arrived(inOtherChat().own(true)));
        assertEquals(NONE, arrived(inBackground().own(true)));
    }

    @Test
    public void history_and_backlog_play_no_message_in_and_no_sound_of_the_app()
    {
        assertEquals(NONE, arrived(inOpenChat().backlog(true)));
        assertEquals(NONE, arrived(inOtherChat().backlog(true)));
    }

    @Test
    public void a_system_notification_tells_what_waited_while_we_were_away_with_its_sound()
    {
        // Rule 4: a burst after a reconnect plays one sound; in the background the notification is the only tell.
        assertEquals(NOTIFICATION, arrived(inBackground().backlog(true)));
    }

    @Test
    public void system_lines_edits_reactions_and_deletions_never_play()
    {
        assertEquals(NONE, arrived(inOpenChat().systemLine(true)));
        assertEquals(NONE, arrived(inOtherChat().systemLine(true)));
        assertEquals(NONE, arrived(inBackground().systemLine(true)));
    }

    @Test
    public void a_muted_chat_never_plays()
    {
        assertEquals(NONE, arrived(inOpenChat().muted(true)));
        assertEquals(NONE, arrived(inOtherChat().muted(true)));
        assertEquals(NONE, arrived(inBackground().muted(true)));
    }

    // ---- rule 3: notification ----

    @Test
    public void a_message_of_another_chat_plays_the_notification_never_with_message_in()
    {
        assertEquals(NOTIFICATION, arrived(inOtherChat()));
        assertEquals(NOTIFICATION, arrived(inBackground()));
        // The chat on screen of an app in front plays message_in alone, also where a notification could tell it.
        assertEquals(MESSAGE_IN, arrived(inOpenChat().systemNotification(true)));
    }

    // ---- rule 4: bursts ----

    @Test
    public void one_chat_sound_per_one_and_a_half_seconds_across_all_chats()
    {
        assertEquals(NONE, arrived(inOpenChat().lastChatSoundMs(NOW - 1)));
        assertEquals(NONE, arrived(inOpenChat().lastChatSoundMs(NOW - 1_499L)));
        assertEquals(MESSAGE_IN, arrived(inOpenChat().lastChatSoundMs(NOW - 1_500L)));
        assertEquals(NONE, arrived(inOtherChat().lastChatSoundMs(NOW - 1_000L)));
        assertEquals(NOTIFICATION, arrived(inOtherChat().lastChatSoundMs(NOW - 1_500L)));
        assertEquals(NONE, arrived(inBackground().lastChatSoundMs(NOW - 1_000L)));
        assertEquals(NOTIFICATION, arrived(inBackground().lastChatSoundMs(NOW - 2_000L)));
    }

    @Test
    public void no_chat_sound_yet_or_a_clock_from_before_a_restart_does_not_hold_one_back()
    {
        assertEquals(MESSAGE_IN, arrived(inOpenChat().lastChatSoundMs(0L)));
        assertFalse(SoundPolicy.withinBurst(0L, 1_000L));
        // A time ahead of now is not a sound just played.
        assertEquals(MESSAGE_IN, arrived(inOpenChat().lastChatSoundMs(NOW + 1_000L)));
        assertFalse(SoundPolicy.withinBurst(NOW + 1L, NOW));
        assertTrue(SoundPolicy.withinBurst(NOW, NOW));
    }

    @Test
    public void message_out_is_not_throttled()
    {
        assertEquals(MESSAGE_OUT, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts().lastChatSoundMs(NOW - 1L)
                                                                                         .nowMs(NOW)));
    }

    // ---- rule 2: message_out ----

    @Test
    public void a_send_plays_message_out()
    {
        assertEquals(MESSAGE_OUT, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts()));
    }

    // ---- rule 6: silence ----

    @Test
    public void in_a_call_no_chat_sound_plays_and_notifications_come_without_one()
    {
        assertEquals(NONE, arrived(inOpenChat().inCall(true)));
        assertEquals(NONE, arrived(inOtherChat().inCall(true)));
        assertEquals(NONE, arrived(inBackground().inCall(true)));
        assertEquals(NONE, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts().inCall(true)));
    }

    @Test
    public void a_ringer_not_normal_or_do_not_disturb_keeps_the_sounds_of_the_app_quiet()
    {
        assertEquals(NONE, arrived(inOpenChat().ringerQuiet(true)));
        assertEquals(NONE, arrived(inOtherChat().ringerQuiet(true)));
        assertEquals(NONE, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts().ringerQuiet(true)));
        // A system notification is the system's to keep quiet: Do Not Disturb and the ringer apply to its channel.
        assertEquals(NOTIFICATION, arrived(inBackground().ringerQuiet(true)));
    }

    // ---- rule 7: the switch ----

    @Test
    public void sounds_in_chat_off_silences_message_in_and_message_out_only()
    {
        assertEquals(NONE, arrived(inOpenChat().chatSounds(false)));
        assertEquals(NONE, SoundPolicy.decide(MESSAGE_SENT, new SoundPolicy.Facts().chatSounds(false)));
        assertEquals(NOTIFICATION, arrived(inOtherChat().chatSounds(false)));
        assertEquals(NOTIFICATION, arrived(inBackground().chatSounds(false)));
    }

    @Test
    public void only_message_in_and_notification_count_for_the_burst_limit()
    {
        assertTrue(MESSAGE_IN.isChatArrival());
        assertTrue(NOTIFICATION.isChatArrival());
        assertFalse(MESSAGE_OUT.isChatArrival());
        assertFalse(NONE.isChatArrival());
        assertFalse(SoundPolicy.Sound.CALL_CONNECTED.isChatArrival());
    }

    // ---- rule 5: calls ----

    @Test
    public void our_call_rings_out_with_call_outgoing()
    {
        assertEquals(SoundPolicy.Sound.CALL_OUTGOING,
                     SoundPolicy.decide(CALL_RINGING_OUT, new SoundPolicy.Facts().outgoingCall(true)));
    }

    @Test
    public void call_connected_plays_once_a_call_on_both_sides()
    {
        assertEquals(SoundPolicy.Sound.CALL_CONNECTED,
                     SoundPolicy.decide(CALL_CONNECTED, new SoundPolicy.Facts().outgoingCall(true)));
        assertEquals(SoundPolicy.Sound.CALL_CONNECTED, SoundPolicy.decide(CALL_CONNECTED, new SoundPolicy.Facts()));
        assertEquals(NONE, SoundPolicy.decide(CALL_CONNECTED, new SoundPolicy.Facts().callConnected(true)));
    }

    @Test
    public void call_ended_for_a_connected_call_and_for_ours_unanswered_not_for_theirs_missed()
    {
        assertEquals(SoundPolicy.Sound.CALL_ENDED, SoundPolicy.decide(CALL_ENDED,
                                                                      new SoundPolicy.Facts().callConnected(true)));
        assertEquals(SoundPolicy.Sound.CALL_ENDED,
                     SoundPolicy.decide(CALL_ENDED, new SoundPolicy.Facts().outgoingCall(true)));
        assertEquals(NONE, SoundPolicy.decide(CALL_ENDED, new SoundPolicy.Facts()));
    }
    // ---- version 2, rule 9: the set gives the file ----

    @Test
    public void the_decision_names_the_file_of_the_chosen_set()
    {
        assertEquals("khandaq_message_in",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inOpenChat()).file);
        assertEquals("khandaq_wood_message_in",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inOpenChat().soundSet("wood")).file);
        assertEquals("khandaq_paper_notification",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inOtherChat().soundSet("paper")).file);
        assertEquals("khandaq_bubbles_notification",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inBackground().soundSet("bubbles")).file);
        assertEquals("khandaq_clicks_message_out",
                     SoundPolicy.decision(MESSAGE_SENT, new SoundPolicy.Facts().soundSet("clicks")).file);
        // An id this version does not know plays Drops.
        assertEquals("khandaq_notification",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inBackground().soundSet("glass")).file);
        assertEquals("khandaq_notification",
                     SoundPolicy.decision(MESSAGE_ARRIVED, inBackground().soundSet("")).file);
    }

    @Test
    public void the_set_decides_which_file_and_never_whether_a_sound_plays()
    {
        for (final String set : SoundSet.ALL)
        {
            final SoundPolicy.Decision muted = SoundPolicy.decision(MESSAGE_ARRIVED, inOpenChat().muted(true)
                                                                                               .soundSet(set));
            assertEquals(set, NONE, muted.sound);
            assertEquals(set, null, muted.file);
            assertEquals(set, MESSAGE_IN, SoundPolicy.decision(MESSAGE_ARRIVED, inOpenChat().soundSet(set)).sound);
            assertEquals(set, NONE, SoundPolicy.decision(MESSAGE_ARRIVED, inOpenChat().soundSet(set)
                                                                                        .lastChatSoundMs(NOW - 1L))
                                                .sound);
        }
    }

    @Test
    public void the_call_tones_are_the_same_in_every_set()
    {
        for (final String set : SoundSet.ALL)
        {
            assertEquals("khandaq_call_outgoing",
                         SoundPolicy.decision(CALL_RINGING_OUT, new SoundPolicy.Facts().soundSet(set)).file);
            assertEquals("khandaq_call_connected",
                         SoundPolicy.decision(CALL_CONNECTED, new SoundPolicy.Facts().soundSet(set)).file);
            assertEquals("khandaq_call_ended",
                         SoundPolicy.decision(CALL_ENDED, new SoundPolicy.Facts().soundSet(set).callConnected(true))
                                    .file);
        }
    }

    @Test
    public void the_vibration_setting_gives_the_channel_variant()
    {
        final SoundPolicy.Decision vibrates = SoundPolicy.decision(MESSAGE_ARRIVED, inBackground());
        assertTrue(vibrates.vibrates);
        assertEquals(SoundPolicy.Variant.VIBRATE, vibrates.variant);
        final SoundPolicy.Decision still = SoundPolicy.decision(MESSAGE_ARRIVED, inBackground().vibrate(false));
        assertFalse(still.vibrates);
        assertEquals(SoundPolicy.Variant.STILL, still.variant);
        assertEquals("vibrate", SoundPolicy.Variant.VIBRATE.id);
        assertEquals("still", SoundPolicy.Variant.STILL.id);
    }
}
