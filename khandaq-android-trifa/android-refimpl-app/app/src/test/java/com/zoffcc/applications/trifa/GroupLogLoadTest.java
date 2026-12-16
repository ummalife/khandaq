package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;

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
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #68, 29.11): a tester sent a photo to a group from the send screen. The screen closed, the chat showed
 * nothing of the photo, so he sent it again, and later both were there. The send writes the photo's row while the
 * group comes back from the send screen and reads its log (GroupMessageListFragment.update_all_messages_async): the
 * list was given the row (add_item), then the log, read before the row was written, which took the row away until the
 * next load. A row the list is given after a load began to read now stays when the load comes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupLogLoadTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10001";
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String SELF = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final long T = 1_795_870_000_000L;
    private static final long MINUTE = 60_000L;

    private Context context;
    private String groupSearch;

    @Before
    public void noQueryOn()
    {
        context = ApplicationProvider.getApplicationContext();
        groupSearch = GroupMessageListFragment.group_search_messages_text;
        GroupMessageListFragment.group_search_messages_text = null;
    }

    @After
    public void theAppsQueryBack()
    {
        GroupMessageListFragment.group_search_messages_text = groupSearch;
    }

    @Test
    public void our_photo_written_while_the_group_reads_its_log_stays_when_the_log_comes()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        final List<GroupMessage> read = log(3); // read before the photo's row was written
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_list_clear(read, readAfter);

        assertEquals(4, list.getItemCount());
        assertEquals(4, list.get_item(3).id);
    }

    @Test
    public void a_row_the_log_holds_is_shown_once()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(photo(4, T + 10 * MINUTE));
        final List<GroupMessage> read = log(3);
        read.add(photo(4, T + 10 * MINUTE)); // read after the row was written
        list.add_list_clear(read, readAfter);

        assertEquals(4, list.getItemCount());
    }

    @Test
    public void rows_given_while_the_log_is_read_keep_the_order_of_the_chat()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(text(5, PEER, "Nice one", T + 11 * MINUTE));
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_list_clear(log(3), readAfter);

        assertEquals(5, list.getItemCount());
        assertEquals(4, list.get_item(3).id);
        assertEquals(5, list.get_item(4).id);
    }

    @Test
    public void a_row_changed_while_the_log_is_read_stays_as_the_list_has_it_now()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(photo(4, T + 10 * MINUTE));
        final GroupMessage moved = photo(4, T + 10 * MINUTE);
        moved.filesize = 2048; // its transfer moved on: the row read again (update_item)
        list.update_item(moved);
        list.add_list_clear(log(3), readAfter);

        assertSame(moved, list.get_item(3));
    }

    @Test
    public void a_row_deleted_here_while_the_log_is_read_does_not_come_back()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        final GroupMessage mine = photo(4, T + 10 * MINUTE);
        list.add_item(mine);
        list.remove_item(mine);
        list.add_list_clear(log(3), readAfter);

        assertEquals(3, list.getItemCount());
    }

    @Test
    public void a_message_deleted_before_the_log_was_read_goes()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        list.add_item(text(4, PEER, "Deleted by its author", T + 10 * MINUTE));
        // Its author deleted it, and the log was read after.
        list.add_list_clear(log(3), list.adds_so_far());

        assertEquals(3, list.getItemCount());
    }

    @Test
    public void the_next_log_says_whether_a_row_kept_by_a_load_is_still_there()
    {
        final GroupMessagelistAdapter list = shown(log(3));
        final long first = list.adds_so_far();
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_list_clear(log(3), first);
        assertEquals(4, list.getItemCount());

        // The next log was read after the row was given: the row is in it, or went.
        list.add_list_clear(log(3), list.adds_so_far());
        assertEquals(3, list.getItemCount());
    }

    @Test
    public void a_log_shown_as_it_is_read_shows_what_it_read()
    {
        // The list's own reads on the UI thread (a search, a filter) come with no add between the read and the show.
        final GroupMessagelistAdapter list = shown(log(3));
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_list_clear(log(2));

        assertEquals(2, list.getItemCount());
    }

    @Test
    public void the_open_group_notes_the_adds_before_it_reads_its_log() throws Exception
    {
        final String code = AntispamOnRequestTest.code(source("GroupMessageListFragment.java"));
        final String load = body(code, "void update_all_messages_async(final boolean unread)");
        final int noted = load.indexOf("adds_so_far()");
        final int read = load.indexOf("read_log(unread)");
        assertTrue(noted >= 0);
        assertTrue(read >= 0);
        assertTrue(noted < read);
        assertTrue(body(code, "LogRead read_log(final boolean unread)").contains("load_group_messages_for_display()"));
        // KHANDAQ (inbox #67): what the read holds is taken as it begins, with the count.
        final int holds = load.indexOf("read_holds()");
        assertTrue(holds >= 0);
        assertTrue(holds < read);
        assertTrue(load.contains("show_log(read, readAfter, holds)"));
        assertTrue(body(code, "private void show_log(").contains("adapter.add_list_clear(read.log, readAfter, holds)"));
        // KHANDAQ (ANR, 16.12.2026): the open reads its log before its list is made, so every row given since is
        // newer than the read (0 adds before it), and its holds are taken before the read begins.
        final String open = body(code, "public View onCreateView(");
        final int open_holds = open.indexOf("read_holds()");
        assertTrue(open_holds >= 0);
        assertTrue(open_holds < open.indexOf("read_open_log()"));
        assertTrue(body(code, "private void show_open_log(").contains("show_log(read, 0L, holds)"));
    }

    @Test
    public void a_row_given_while_a_search_read_the_log_stays_only_if_the_search_finds_it()
    {
        // KHANDAQ (inbox #67, after #661): a message sent while a search read the log showed among what it found.
        final GroupMessagelistAdapter list = shown(log(3));
        final long readAfter = list.adds_so_far();
        list.add_item(photo(4, T + 10 * MINUTE));
        list.add_item(text(5, SELF, "The words you asked for", T + 11 * MINUTE));
        list.add_list_clear(log(3), readAfter, m -> HelperGeneric.sqlite_like_holds(m.text, "WORDS"));

        assertEquals(4, list.getItemCount());
        assertEquals(5, list.get_item(3).id);
    }

    private GroupMessagelistAdapter shown(final List<GroupMessage> log)
    {
        final GroupMessagelistAdapter list = new GroupMessagelistAdapter(context, new ArrayList<>());
        list.add_list_clear(log);
        return list;
    }

    /** A log as the database gives it: new rows each time, with the same content. */
    private static List<GroupMessage> log(final int count)
    {
        final List<GroupMessage> log = new ArrayList<>();
        for (int i = 0; i < count; i++)
        {
            log.add(text(i + 1, PEER, "Words " + (i + 1), T + i * MINUTE));
        }
        return log;
    }

    private static GroupMessage text(final long id, final String author, final String words, final long at)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.direction = SELF.equals(author) ? 1 : 0;
        m.tox_group_peer_pubkey = author;
        m.group_identifier = GROUP;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at + 600;
        m.text = words;
        m.msg_id_hash = String.format("%064x", id);
        return m;
    }

    /** Our photo, as the send writes its row (GroupMessageListActivity.add_outgoing_file). */
    private static GroupMessage photo(final long id, final long at)
    {
        final GroupMessage m = text(id, SELF, "photo.jpg", at);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.rcvd_timestamp = at;
        m.file_name = "photo.jpg";
        m.path_name = "/data/khandaq/files";
        m.filename_fullpath = "/data/khandaq/files/photo.jpg";
        m.filesize = 1024;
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
