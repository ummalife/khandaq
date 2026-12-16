package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #67, 04.12.2026): a message we send to a person may not show in the chat. The chat reads its whole
 * log off the UI thread (MessageListFragment.update_all_messages_async) on coming back to it, as the person comes
 * online or goes away, after a deletion, and then replaces the list with it. A row the list was given (add_item) after
 * the read began was not in what it read, and the log took the row away until the next load. A group keeps such a
 * row since inbox #68 (GroupLogLoadTest); a chat with one person now keeps it the same way.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MessageLogLoadTest
{
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000L;
    private static final long MINUTE = 60L;

    private Context context;
    private String searchBefore;
    private String personBefore;
    private boolean onlineBefore;

    @Before
    public void aPersonOnlineAndNoQuery()
    {
        context = ApplicationProvider.getApplicationContext();
        searchBefore = MessageListFragment.search_messages_text;
        MessageListFragment.search_messages_text = null;
        personBefore = AirTranscript.personKey;
        onlineBefore = AirTranscript.personOnline;
        AirTranscript.personKey = PERSON;
        AirTranscript.personOnline = true;
    }

    @After
    public void theAppsStateBack()
    {
        MessageListFragment.search_messages_text = searchBefore;
        AirTranscript.personKey = personBefore;
        AirTranscript.personOnline = onlineBefore;
    }

    @Test
    public void our_message_written_while_the_chat_reads_its_log_stays_when_the_log_comes()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        final List<Message> read = log(3); // read before our row was written
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        list.add_list_clear(read, readAfter);

        assertEquals(4, list.getItemCount());
        assertEquals(4, rows.get(3).id);
    }

    @Test
    public void a_row_the_log_holds_is_shown_once()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        final List<Message> read = log(3);
        read.add(ours(4, "On my way", T + 10 * MINUTE)); // read after the row was written
        list.add_list_clear(read, readAfter);

        assertEquals(4, list.getItemCount());
    }

    @Test
    public void rows_given_while_the_log_is_read_stand_at_their_time()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(text(5, 0, "See you", T + 11 * MINUTE));
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_list_clear(log(3), readAfter);

        assertEquals(5, list.getItemCount());
        assertEquals(4, rows.get(3).id);
        assertEquals(5, rows.get(4).id);
    }

    @Test
    public void his_caption_given_while_the_log_is_read_stands_under_his_photo()
    {
        // KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): a person's text that came live stands where it
        // came (DirectTextPlace), a row the list keeps from an add while the log was read too: a photo of his at
        // x.85, its caption at x+1.1 saying x.
        final long second = 1_795_870_000L;
        final List<Message> rows = new ArrayList<>();
        final List<Message> withPhoto = log(3);
        withPhoto.add(hisPhoto(4, second * 1000L + 850L));
        final MessagelistAdapter list = shown(rows, withPhoto);
        final long readAfter = list.adds_so_far();
        final Message caption = text(5, 0, "Dates from Medina", second * 1000L);
        caption.rcvd_timestamp = second * 1000L + 1100L;
        new DirectTextPlace().place(caption, second);
        list.add_item(caption);
        final List<Message> read = log(3);
        read.add(hisPhoto(4, second * 1000L + 850L));
        list.add_list_clear(read, readAfter);

        assertEquals(5, list.getItemCount());
        assertEquals(4, rows.get(3).id);
        assertEquals(5, rows.get(4).id);
    }

    @Test
    public void a_row_changed_while_the_log_is_read_stays_as_the_list_has_it_now()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        final Message received = ours(4, "On my way", T + 10 * MINUTE);
        received.read = true; // its receipt came: the row read again (update_item)
        list.update_item(received);
        list.add_list_clear(log(3), readAfter);

        assertSame(received, rows.get(3));
    }

    @Test
    public void a_row_deleted_here_while_the_log_is_read_does_not_come_back()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        final Message mine = ours(4, "On my way", T + 10 * MINUTE);
        list.add_item(mine);
        list.remove_item(mine);
        list.add_list_clear(log(3), readAfter);

        assertEquals(3, list.getItemCount());
    }

    @Test
    public void the_next_log_says_whether_a_row_kept_by_a_load_is_still_there()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long first = list.adds_so_far();
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        list.add_list_clear(log(3), first);
        assertEquals(4, list.getItemCount());

        // The next log was read after the row was given: the row is in it, or went.
        list.add_list_clear(log(3), list.adds_so_far());
        assertEquals(3, list.getItemCount());
    }

    @Test
    public void a_text_that_waits_for_the_person_gone_away_goes_to_the_tray_not_back_to_the_log()
    {
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        // The person went away before our text was received: the log leaves it to the tray (get_messages).
        AirTranscript.personOnline = false;
        list.add_list_clear(log(3), readAfter);

        assertEquals(3, list.getItemCount());
    }

    @Test
    public void a_log_shown_as_it_is_read_shows_what_it_read()
    {
        // The list's own reads on the UI thread (a search, the files only) come with no add between the read and the
        // show.
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        list.add_list_clear(log(2));

        assertEquals(2, list.getItemCount());
    }

    @Test
    public void the_chat_notes_the_adds_before_it_reads_its_log() throws Exception
    {
        // KHANDAQ (ANR, 16.12.2026): the load with what is unread in front of it (read_front), which the others call.
        final String load = body(AntispamOnRequestTest.code(source("MessageListFragment.java")),
                                 "void update_all_messages_async(final boolean from_resume_fragment, final boolean "
                                 + "scroll_to_end_if_at_bottom,");
        final int noted = load.indexOf("adds_so_far()");
        assertTrue(noted >= 0);
        assertTrue(noted < load.indexOf("get_messages()"));
        // What the read holds is taken as it begins, with the count.
        final int holds = load.indexOf("read_holds()");
        assertTrue(holds >= 0);
        assertTrue(holds < load.indexOf("get_messages()"));
        assertTrue(load.contains("add_list_clear(ml, readAfter, holds)"));
    }

    @Test
    public void a_row_given_while_a_search_read_its_log_stays_only_if_the_search_finds_it()
    {
        // KHANDAQ (inbox #67, after #661): a message sent while a search read the log showed among what it found.
        final List<Message> rows = new ArrayList<>();
        final MessagelistAdapter list = shown(rows, log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(ours(4, "On my way", T + 10 * MINUTE));
        list.add_item(ours(5, "The WORDS you asked for", T + 11 * MINUTE));
        list.add_list_clear(log(3), readAfter, m -> HelperGeneric.sqlite_like_holds(m.text, "words"));

        assertEquals(4, list.getItemCount());
        assertEquals(5, rows.get(3).id);
    }

    @Test
    public void the_search_of_a_kept_row_finds_its_words_as_the_log_does()
    {
        // SQLite's LIKE: the case of ASCII letters folds, other letters keep theirs; a row with no text holds nothing.
        assertTrue(HelperGeneric.sqlite_like_holds("On My Way", "my way"));
        assertTrue(HelperGeneric.sqlite_like_holds("50% off", "50%"));
        assertTrue(HelperGeneric.sqlite_like_holds("Иса пришёл", "Иса"));
        assertFalse(HelperGeneric.sqlite_like_holds("Иса пришёл", "иса"));
        assertFalse(HelperGeneric.sqlite_like_holds(null, "a"));
        assertFalse(HelperGeneric.sqlite_like_holds("On my way", "home"));
    }

    private MessagelistAdapter shown(final List<Message> rows, final List<Message> log)
    {
        final MessagelistAdapter list = new MessagelistAdapter(context, rows);
        list.add_list_clear(log);
        return list;
    }

    /** A log as the database gives it: new rows each time, with the same content, the person's and ours by turns. */
    private static List<Message> log(final int count)
    {
        final List<Message> log = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            final Message m = text(i + 1, i % 2, "Words " + (i + 1), T + i * MINUTE);
            m.read = true;
            log.add(m);
        }
        return log;
    }

    private static Message text(final long id, final int direction, final String words, final long at)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = direction;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = at;
        m.sent_timestamp_ms = 0;
        m.rcvd_timestamp = at + 1;
        m.text = words;
        m.msg_id_hash = String.format("%064x", id);
        return m;
    }

    /** Our text as the send writes its row: not received yet. */
    private static Message ours(final long id, final String words, final long at)
    {
        final Message m = text(id, 1, words, at);
        m.read = false;
        return m;
    }

    /** Our photo, as the send writes its row. */
    private static Message photo(final long id, final long at)
    {
        final Message m = text(id, 1, "photo.jpg", at);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.filename_fullpath = "/data/khandaq/files/photo.jpg";
        return m;
    }

    /** A photo of the person, as the file callback writes its row: at the moment it came. */
    private static Message hisPhoto(final long id, final long at)
    {
        final Message m = photo(id, at);
        m.direction = 0;
        m.rcvd_timestamp = at;
        m.read = true;
        return m;
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
