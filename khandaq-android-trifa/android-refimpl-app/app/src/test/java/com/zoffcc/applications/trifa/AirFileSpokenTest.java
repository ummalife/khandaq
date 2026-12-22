package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (12.12.2026, found by the autoplay agent on 11.12): TalkBack called every audio file under the voice player
 * "Voice message", a song as a voice note, because the player takes any audio/*. Only a voice note by the rule of its
 * name is one (HelperFiletransfer.isVoiceMessage, the label the row shows; iOS's VoiceMessageHelper and the desktop's
 * Air::isVoiceNote go by the name too); an audio file is called by its name, as a file is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirFileSpokenTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VOICE = "Voice message";

    @Test
    public void a_voice_note_under_the_player_is_a_voice_message()
    {
        assertEquals(VOICE, AirFileEntry.spokenWhat(VOICE, true, true, "voice_7d41c2a9.file.m4a", VOICE));
        // A group's voice note from Android: the group's id and a number.
        assertEquals(VOICE, AirFileEntry.spokenWhat(VOICE, true, true, "d101_3.file.m4a", VOICE));
    }

    @Test
    public void an_audio_file_under_the_player_is_called_by_its_name()
    {
        assertEquals("Lecture 3, part 2.mp3",
                     AirFileEntry.spokenWhat(VOICE, false, true, "Lecture 3, part 2.mp3", "Audio"));
        assertEquals("nasheed.m4a", AirFileEntry.spokenWhat(VOICE, false, true, "nasheed.m4a", "Audio"));
        // No name to say: as its row names it.
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, null, "Audio"));
        assertEquals("Audio", AirFileEntry.spokenWhat(VOICE, false, true, "  ", "Audio"));
    }

    @Test
    public void without_the_player_a_file_is_what_its_row_names_it()
    {
        // A voice note still coming: its label says Voice message already.
        assertEquals(VOICE, AirFileEntry.spokenWhat("x", true, false, "voice_1.file.m4a", VOICE));
        assertEquals("report.pdf", AirFileEntry.spokenWhat(VOICE, false, false, "report.pdf", "report.pdf"));
    }

    @Test
    public void the_rule_of_the_name_tells_a_voice_note_from_an_audio_file()
    {
        assertTrue(HelperFiletransfer.isVoiceMessagePath("voice_7d41c2a9.file.m4a"));
        assertTrue(HelperFiletransfer.isVoiceMessagePath("/data/x/VOICE_1.FILE.M4A"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath("nasheed.m4a"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath("Lecture 3, part 2.mp3"));
        assertFalse(HelperFiletransfer.isVoiceMessagePath(null));
    }

    @Test
    public void the_sentence_of_a_file_takes_the_rule_of_the_name_in_a_chat_and_in_a_group()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        assertTrue(bare(body(entry, "private static void describe(final Context context, final Views v, final Entry e)"))
                           .contains("append(sentence,spokenWhat(context,v,e),join);"));
        // KHANDAQ (accessibility A-06): the same words when one of ours is not sent (FileNotSentTest).
        assertTrue(bare(body(entry, "private static CharSequence spokenWhat(final Context context, final Views v,"))
                           .contains("returnspokenWhat(context.getString(R.string.air_voice_spoken),e.voiceNote,"
                                     + "e.voice&&visible(v.player),e.fileName,e.name);"));
        assertTrue(bare(entry).contains("e.voiceNote=HelperFiletransfer.isVoiceMessage(m);"));
        assertTrue(bare(entry).contains("e.voiceNote=HelperFiletransfer.isGroupVoiceMessage(m);"));
    }
}
