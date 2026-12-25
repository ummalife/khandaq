package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05, A2; docs/DESIGN-spaces.md 9.2): Off of a space is a level of its own, and the in-chat sounds keep
 * to their own settings: at Off the chat on screen keeps its message_in, and no notification sound plays. The sound
 * is the policy's (SoundPolicy, docs/SOUNDS.md), which knows no level; what Off takes is the caller's to hold back,
 * on the main thread of HelperMsgNotification, which the JVM tests do not run.
 */
public class NotifyLevelOffSoundTest
{
    private static final String SHOW = "static void show_msg_notification(final String nf_title, final String nf_text,"
                                       + " final String nf_key, final long sent_at_ms, @Nullable final String"
                                       + " group_peer_key, @Nullable final PushPreviewSeen.Event event)";

    @Test
    public void the_chat_on_screen_gets_message_in_from_the_policy_and_elsewhere_the_notification_sound()
    {
        final SoundPolicy.Facts onScreen = new SoundPolicy.Facts().chatOnScreen(true).appInForeground(true)
                                                                  .nowMs(600_000L);
        assertEquals(SoundPolicy.Sound.MESSAGE_IN, SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED, onScreen));
        final SoundPolicy.Facts mainScreen = new SoundPolicy.Facts().appInForeground(true).nowMs(600_000L);
        assertEquals(SoundPolicy.Sound.NOTIFICATION,
                     SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED, mainScreen));
        // The chat left open while the app is not in front: the notification sound, which Off does not play.
        final SoundPolicy.Facts notInFront = new SoundPolicy.Facts().chatOnScreen(true).nowMs(600_000L);
        assertEquals(SoundPolicy.Sound.NOTIFICATION,
                     SoundPolicy.decide(SoundPolicy.Event.MESSAGE_ARRIVED, notInFront));
    }

    @Test
    public void at_off_the_chat_on_screen_asks_for_its_sound_and_no_notification_sound_plays()
    {
        final String shown = body(java("HelperMsgNotification.java"), SHOW);
        assertTrue(shown.contains("final boolean off = PREF__notification_level == NotifyLevel.OFF;"));
        // The main screen or the chat on screen: at Off the policy is asked for the chat on screen only, where it
        // plays message_in itself, and a notification sound it gives there is not played.
        assertTrue(shown.contains("if (!already_alerted && (!off || chat_on_screen) && (System.currentTimeMillis() - "
                                  + "MainActivity.main_activity_resumed_ts) >= 3000L && (KhandaqSounds.messageArrived("
                                  + "sent_at_ms, reaction, chat_on_screen, false, chat_sound) == "
                                  + "SoundPolicy.Sound.NOTIFICATION) && !off) { play_message_sound_only(chat_sound); }"
                                  + " return; }"));
        assertFalse(shown.contains("if (!already_alerted && (PREF__notification_level != NotifyLevel.OFF) && "
                                   + "(System.currentTimeMillis() - MainActivity.main_activity_resumed_ts) >= 3000L"));
        // A message the app tells by its sound alone, within the limit of its notification: none at Off, as before.
        assertTrue(shown.contains("else if (PREF__notification_sound && !already_alerted && (PREF__notification_level"
                                  + " != NotifyLevel.OFF) && (KhandaqSounds.messageArrived(sent_at_ms, reaction,"
                                  + " false, false, chat_sound) == SoundPolicy.Sound.NOTIFICATION)) {"
                                  + " play_message_sound_only(chat_sound); }"));
    }
}
