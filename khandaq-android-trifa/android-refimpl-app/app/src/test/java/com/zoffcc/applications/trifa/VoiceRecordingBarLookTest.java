package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C04; the owner, 16.12.2026): the recording bar as the kit's record, in two rows: over the
 * composer, outside it, Cancel with its chevrons at the start and Lock while the microphone is held at the end; in the
 * composer, at the height of the input row (nothing moves under the finger that holds the microphone), the timer in
 * the action colour, the live wave fed on the timer's tick (the still dot where it has no room), the pause once
 * locked, the round microphone. The gesture, the pause, the send and the
 * cancel stay as they were (AirVoiceHoldTest, VoiceRecordingPauseTest).
 */
public class VoiceRecordingBarLookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";

    @Test
    public void the_bar_is_cancel_and_lock_over_timer_wave_pause_microphone()
    {
        final String layout = ChatPinsTest.read(RES + "layout/chat_voice_recording_bar.xml");
        ChatPinsTest.assertInOrder(layout, "@+id/voice_recording_dot", "@+id/voice_recording_timer",
                                   "@+id/voice_recording_wave", "@+id/voice_recording_pause",
                                   "@+id/voice_recording_send");
        final String words = ChatPinsTest.read(RES + "layout/chat_voice_recording_hints.xml");
        ChatPinsTest.assertInOrder(words, "@+id/voice_recording_hints", "@+id/voice_recording_cancel",
                                   "android:layout_weight=\"1\"", "@+id/voice_recording_lock");
        final Element hints = PresenceInTitleTest.xml(RES + "layout/chat_voice_recording_hints.xml").getDocumentElement();
        assertEquals("gone", hints.getAttribute("android:visibility"));
        assertEquals("?attr/kqSurface", hints.getAttribute("android:background"));
        // Over the composer, outside its frame: the input row under the finger does not move as it shows.
        for (final String screen : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final String page = ChatPinsTest.read(RES + "layout/" + screen);
            ChatPinsTest.assertInOrder(page, "@layout/chat_voice_recording_hints", "android:id=\"@+id/emoji_bar\"",
                                       "@layout/chat_voice_recording_bar");
        }
        final Element bar = PresenceInTitleTest.xml(RES + "layout/chat_voice_recording_bar.xml").getDocumentElement();
        assertEquals("horizontal", bar.getAttribute("android:orientation"));
        assertEquals("match_parent", bar.getAttribute("android:layout_height"));
        final Element wave = PresenceInTitleTest.byId(bar, "voice_recording_wave");
        assertEquals("com.zoffcc.applications.trifa.VoiceRecordingWaveView", wave.getTagName());
        assertEquals("1", wave.getAttribute("android:layout_weight"));
        assertEquals("@dimen/kq_size_target_android", wave.getAttribute("android:layout_height"));
        final Element timer = PresenceInTitleTest.byId(bar, "voice_recording_timer");
        assertEquals("?attr/kqAccent", timer.getAttribute("android:textColor"));
        assertEquals("ltr", timer.getAttribute("android:textDirection"));
        final Element lock = PresenceInTitleTest.byId(hints, "voice_recording_lock");
        assertEquals("@string/voice_recording_lock", lock.getAttribute("android:text"));
        assertEquals("@string/voice_recording_lock", lock.getAttribute("android:contentDescription"));
        assertEquals("@dimen/kq_size_target_android", lock.getAttribute("android:minHeight"));
        assertEquals("gone", lock.getAttribute("android:visibility"));
        assertEquals("@dimen/kq_size_target_android",
                     PresenceInTitleTest.byId(hints, "voice_recording_cancel").getAttribute("android:minHeight"));
        assertEquals("gone", PresenceInTitleTest.byId(bar, "voice_recording_dot").getAttribute("android:visibility"));
        assertEquals("@dimen/kq_size_target_android",
                     PresenceInTitleTest.byId(bar, "voice_recording_send").getAttribute("android:layout_width"));
        // No spacer in the bar: the wave takes what the timer and the buttons leave.
        assertEquals(1, layout.split("android:layout_weight=", -1).length - 1);

        final String style = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirChatPanel.java"),
                                                                 "static void styleVoiceBar("));
        assertTrue(style.contains("timer.setTextColor(AirUi.color(activity,R.color.kq_accent));"));
        assertTrue(style.contains("barGlyphs(cancel,R.drawable.kq_ic_chevrons_left,0);"));
        assertTrue(style.contains("barGlyphs(lock,R.drawable.kq_ic_chevron_up,R.drawable.kq_ic_lock_keyhole);"));
        final String glyphs = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirChatPanel.java"),
                                                                  "private static void barGlyphs("));
        assertTrue(glyphs.contains("tinted.setAutoMirrored(true);"));
        assertTrue(glyphs.contains("res.getDimensionPixelSize(R.dimen.kq_size_icon_small);"));
    }

    @Test
    public void the_wave_is_fed_on_the_timers_tick_and_lock_goes_through_the_gesture()
    {
        for (final String screen : new String[]{"MessageListActivity.java", "GroupMessageListActivity.java"})
        {
            final String code = ChatPinsTest.bare(ChatPinsTest.read(JAVA + screen));
            assertTrue(screen, code.contains("set_recording_pop_text_s(seconds_time_format_or_empty("
                                             + "mAudioRecorder.elapsedSeconds()));"
                                             + "set_recording_pop_level_s(mAudioRecorder.level());"));
            assertTrue(screen, code.contains("voiceRecordingUiHelper.addLevel(level);"));
            assertTrue(screen, code.contains("voice_hold=AirVoiceHold.attach(ml_button_recaudio,"));
            assertTrue(screen, code.contains("publicvoidonLock(){"
                                             + "if(voice_hold!=null){voice_hold.lock(ml_button_recaudio);}}"));
        }
        final String helper = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ChatVoiceRecordingUiHelper.java"));
        assertTrue(helper.contains("lockView.setOnClickListener(v->{if(actionListener!=null){actionListener.onLock();}});"));
        assertTrue(helper.contains("lockView.setVisibility(locked?View.GONE:View.VISIBLE);"));
        assertTrue(helper.contains("wave.setOnRoomChanged(this::showWaveOrDot);"));
        assertTrue(helper.contains("finalViewhintsRow=emojiBarRoot.getRootView().findViewById(R.id.voice_recording_hints);"));
        assertTrue(helper.contains("hintsRow.setVisibility(View.VISIBLE);"));
        assertTrue(helper.contains("hintsRow.setVisibility(View.GONE);"));
        assertTrue(helper.contains("dot.setVisibility((wave!=null)&&wave.hasRoom()?View.GONE:View.VISIBLE);"));
        final String add = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "ChatVoiceRecordingUiHelper.java"),
                                                               "void addLevel("));
        assertTrue(add.contains("recordingBar.getVisibility()==View.VISIBLE"));
        // The wave draws only when a level comes, and never while hidden.
        final String view = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "VoiceRecordingWaveView.java"));
        assertTrue(view.contains("if(isShown()){invalidate();}"));
        assertFalse(view.contains("ValueAnimator"));
        assertFalse(view.contains("postInvalidateOnAnimation"));
        assertTrue(view.contains("setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);"));
    }

    @Test
    public void lock_has_its_word_in_the_languages_of_the_truth_on_both_phones()
    {
        final String[][] words = {{"values", "en", "Lock"}, {"values-ru", "ru", "Закрепить"},
                                  {"values-ar", "ar", "قفل"}, {"values-zh-rCN", "zh", "锁定"}};
        for (final String[] word : words)
        {
            assertTrue(word[0], ChatPinsTest.read(RES + word[0] + "/strings.xml")
                                            .contains("<string name=\"voice_recording_lock\">" + word[2] + "</string>"));
            assertTrue(word[1], ChatPinsTest.read("../../../khandaq-ios/Antidote/" + word[1]
                                                  + ".lproj/Localizable.strings")
                                            .contains("\"voice_recording_lock\" = \"" + word[2] + "\";"));
        }
    }
}
