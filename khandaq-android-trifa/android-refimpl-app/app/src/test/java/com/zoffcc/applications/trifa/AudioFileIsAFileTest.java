package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (15.12.2026, seen by hand with the desktop): an audio file that is no voice note, an mp3 sent with the
 * paperclip, showed on Android as a voice note: its player alone with the microphone, its name nowhere, no Save or
 * Share, and the chat list said "Voice message". A voice note is one by the rule of its name alone (design/DESIGN.md);
 * any other file, audio too, is named by its name in the list (docs/PARITY.md MSG-26) and keeps its first line, the
 * name and the size, over its player, as iOS and the desktop show it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AudioFileIsAFileTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    // The app's words, read from its sources: the resources of the app are not in the tests.
    private final Context context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());

    /** The list's line of a file that reached us, as its row keeps it: the name, then the size, and the path. */
    private String listed(final String name)
    {
        return ChatListUiHelper.air_message_body(context, name + "\n41586 bytes", "/vfs/files/K/" + name);
    }

    @Test
    public void the_list_names_an_audio_file_by_its_name_and_a_voice_note_a_voice_message()
    {
        assertEquals("adp34-tone.mp3", listed("adp34-tone.mp3"));
        assertEquals("nasheed.m4a", listed("nasheed.m4a"));
        assertEquals("Lecture 3, part 2.ogg", listed("Lecture 3, part 2.ogg"));
        assertEquals(context.getString(R.string.voice_message_label), listed("voice_7d41c2a9.file.m4a"));
        assertEquals(context.getString(R.string.media_label_photo), listed("dunes.jpg"));
        assertEquals(context.getString(R.string.media_label_video), listed("walk.mp4"));
        assertEquals("report.pdf", listed("report.pdf"));
    }

    /** A person's file as its row keeps it: the offer's text (the name, then its size) and the path. */
    private static Message direct(final String name)
    {
        final Message m = new Message();
        m.text = name + "\n41586 bytes";
        m.filename_fullpath = "/vfs/files/K/" + name;
        return m;
    }

    private static GroupMessage group(final String name)
    {
        final GroupMessage m = new GroupMessage();
        m.file_name = name;
        m.filename_fullpath = "/g/files/" + name;
        m.text = name;
        return m;
    }

    @Test
    public void the_first_line_names_an_audio_file_by_its_name_not_audio()
    {
        assertEquals("adp34-tone.mp3", AirFileEntry.directName(context, direct("adp34-tone.mp3"), true));
        assertEquals("nasheed.m4a", AirFileEntry.groupName(context, group("nasheed.m4a"), true));
        // With no name of its own, the word File, as for any file (docs/NAMES.md section 8).
        assertEquals(context.getString(R.string.chat_ft_generic_file),
                     AirFileEntry.directName(context, direct(".mp3"), true));
        // A voice note, a photo and a document as before.
        assertEquals(context.getString(R.string.voice_message_label),
                     AirFileEntry.directName(context, direct("voice_7d41c2a9.file.m4a"), false));
        assertEquals(context.getString(R.string.voice_message_label),
                     AirFileEntry.groupName(context, group("voice_7d41c2a9.file.m4a"), false));
        assertEquals(context.getString(R.string.media_label_photo),
                     AirFileEntry.directName(context, direct("dunes.jpg"), false));
        assertEquals("report.pdf", AirFileEntry.groupName(context, group("report.pdf"), false));
    }

    @Test
    public void an_audio_file_keeps_its_first_line_over_its_player_and_a_voice_note_does_not()
    {
        assertTrue("an audio file under its player", AirFileEntry.headShows(false, true, false, false));
        assertFalse("a voice note under its player", AirFileEntry.headShows(false, true, true, false));
        assertTrue("a file without a player", AirFileEntry.headShows(false, false, false, false));
        assertTrue("a voice note still coming, its player not shown yet",
                   AirFileEntry.headShows(false, false, true, false));
        assertFalse("under a picture", AirFileEntry.headShows(true, false, false, false));
        assertFalse("a circle", AirFileEntry.headShows(false, false, false, true));
    }

    @Test
    public void the_microphone_is_a_voice_notes_alone()
    {
        assertEquals(R.drawable.kq_ic_mic, AirFileEntry.headIcon(true, false));
        assertEquals(R.drawable.kq_ic_file, AirFileEntry.headIcon(false, false));
        assertEquals(R.drawable.kq_ic_video, AirFileEntry.headIcon(false, true));
    }

    @Test
    public void the_entry_takes_these_and_only_a_voice_note_goes_without_save_and_share()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        final String render = bare(body(entry, "private static void render(final Context context, final Views v,"
                                               + " final Entry e)"));
        assertTrue(render.contains("finalbooleanhead=headShows(pictured,playable,e.voiceNote,circle);"));
        assertTrue(render.contains("v.icon.setImageResource(headIcon(e.voiceNote,e.video));"));
        final String copy = bare(body(entry, "private static void offerCopy(final View itemRoot, final Entry e,"
                                             + " final Object row)"));
        assertTrue(copy.startsWith("{if(e.voiceNote){return;}"));
        final String direct = bare(body(entry, "static void applyDirectState(@Nullable final Context context,"
                                               + " @Nullable final View itemRoot,"));
        assertTrue(direct.contains("e.name=directName(context,m,e.voice&&!e.voiceNote);"));
        assertTrue(bare(entry).contains("e.name=groupName(context,m,e.voice&&!e.voiceNote);"));
    }
}
