package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;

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
import static org.junit.Assert.assertNull;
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
        assertEquals(R.drawable.kq_ic_mic, AirFileEntry.headIcon(true, false, "x.file.m4a"));
        assertEquals(R.drawable.kq_ic_file, AirFileEntry.headIcon(false, false, "song.m4a"));
        assertEquals(R.drawable.kq_ic_video, AirFileEntry.headIcon(false, true, "trip.mp4"));
    }

    @Test
    public void a_file_shows_the_glyph_and_the_kind_of_its_extension()
    {
        assertEquals(R.drawable.kq_ic_file_text, AirFileEntry.headIcon(false, false, "route.PDF"));
        assertEquals(R.drawable.kq_ic_file_archive, AirFileEntry.headIcon(false, false, "photos.tar.gz"));
        assertEquals(R.drawable.kq_ic_file_spreadsheet, AirFileEntry.headIcon(false, false, "gear.xlsx"));
        assertEquals(R.drawable.kq_ic_file, AirFileEntry.headIcon(false, false, "notes"));
        assertEquals(R.drawable.kq_ic_file, AirFileEntry.headIcon(false, false, null));
        assertEquals("PDF", AirFileEntry.kindLabel("route.pdf"));
        assertEquals("XLSX", AirFileEntry.kindLabel("gear.xlsx"));
        assertEquals("GZ", AirFileEntry.kindLabel("photos.tar.gz"));
        assertNull("no stem before the dot", AirFileEntry.kindLabel(".pdf"));
        assertNull("nothing after the dot", AirFileEntry.kindLabel("a."));
        assertNull("no dot", AirFileEntry.kindLabel("README"));
        assertNull("longer than five", AirFileEntry.kindLabel("page.backup"));
        assertNull("not Latin letters and digits", AirFileEntry.kindLabel("x.p\u202Edf"));
        assertNull(AirFileEntry.kindLabel(null));
        assertEquals("PDF \u00B7 840 KB", AirFileEntry.kindAndSize("PDF", "840 KB"));
        assertEquals("840 KB", AirFileEntry.kindAndSize(null, "840 KB"));
    }

    @Test
    public void the_entry_takes_these_and_only_a_voice_note_goes_without_save_and_share()
    {
        final String entry = read(JAVA + "AirFileEntry.java");
        final String render = bare(body(entry, "private static void render(final Context context, final Views v,"
                                               + " final Entry e)"));
        assertTrue(render.contains("finalbooleanhead=headShows(pictured,playable,e.voiceNote,circle);"));
        assertTrue(render.contains("v.icon.setImageResource(headIcon(e.voiceNote,e.video,e.fileName));"));
        final String copy = bare(body(entry, "private static void offerCopy(final View itemRoot, final Entry e,"
                                             + " final Object row)"));
        // KHANDAQ (MESSAGE-MENU version 3): a picture has its Save in the menu; an audio file is no picture.
        assertTrue(copy.contains("if(e.voiceNote||e.picture){return;}"));
        final String direct = bare(body(entry, "static void applyDirectState(@Nullable final Context context,"
                                               + " @Nullable final View itemRoot,"));
        assertTrue(direct.contains("e.name=directName(context,m,e.voice&&!e.voiceNote);"));
        assertTrue(bare(entry).contains("e.name=groupName(context,m,e.voice&&!e.voiceNote);"));
        assertTrue(render.contains("placeHead(v.head,v.player,v.row,head&&playable);"));
    }

    /**
     * Seen by hand (16.12.2026, an mp3 from the desktop): no Save and no Share under it. The person's row set them only
     * for a file that is no audio, and offerCopy found nothing; now every finished file of theirs has them.
     */
    @Test
    public void a_persons_finished_audio_file_has_save_and_share()
    {
        final String holder = read(JAVA + "MessageListHolder_file_incoming_state_cancel.java");
        final String bind = bare(body(holder, "public void bindMessageList(Message m)"));
        assertEquals(1, bind.split("AirFileEntry\\.setCopyActions\\(itemView,copyActions\\(message2,"
                                   + "export_filename_with_path\\)\\);", -1).length - 1);
        assertFalse("not for a file that is no audio alone",
                    bare(body(holder, "if (!is_audio)")).contains("setCopyActions"));
        // Right after the block of a file that is no audio, in the block of every finished file, under no condition.
        assertTrue(bind.contains("ft_preview_image.setVisibility(View.VISIBLE);}"
                                 + "AirFileEntry.setCopyActions(itemView,"
                                 + "copyActions(message2,export_filename_with_path));}"));
        assertTrue(bind.startsWith("{AirFileEntry.setCopyActions(itemView,null);"));
        final String copy = bare(body(holder, "private AirFileEntry.CopyActions copyActions(final Message message2,"));
        assertTrue(copy.contains("ask_export(anchor,message2);"));
        // Share: FileEntryShareTest.
        assertTrue(copy.contains("returnAirFileEntry.canShare(exported,message2.filename_fullpath);"));
    }

    /** The first line of an audio file over its player, and back in its row for the next file of the recycled row. */
    @Test
    public void the_first_line_stands_over_the_player_of_an_audio_file_and_goes_back()
    {
        final Context c = ApplicationProvider.getApplicationContext();
        final LinearLayout container = new LinearLayout(c);
        final View player = new View(c);
        final View preview = new View(c);
        final LinearLayout row = new LinearLayout(c);
        final View head = new View(c);
        final View bar = new View(c);
        container.addView(player);
        container.addView(preview);
        container.addView(row);
        row.addView(head);
        row.addView(bar);

        AirFileEntry.placeHead(head, player, row, true);
        assertEquals(container, head.getParent());
        assertEquals(0, container.indexOfChild(head));
        assertEquals(1, container.indexOfChild(player));
        assertEquals(1, row.getChildCount());
        AirFileEntry.placeHead(head, player, row, true);
        assertEquals(4, container.getChildCount());
        assertEquals(0, container.indexOfChild(head));

        AirFileEntry.placeHead(head, player, row, false);
        assertEquals(row, head.getParent());
        assertEquals(0, row.indexOfChild(head));
        assertEquals(1, row.indexOfChild(bar));
        assertEquals(3, container.getChildCount());
        AirFileEntry.placeHead(head, player, row, false);
        assertEquals(2, row.getChildCount());

        // Views not as the layouts hold them: nothing moves.
        AirFileEntry.placeHead(head, new View(c), row, true);
        assertEquals(row, head.getParent());
        AirFileEntry.placeHead(null, player, row, true);
        AirFileEntry.placeHead(head, player, null, true);
        assertEquals(row, head.getParent());
    }
}
