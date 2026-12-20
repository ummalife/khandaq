package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (QA, 20.12.2026, the regression pass before 0.2.115): a photo sent to a group stood blank in the chat while
 * it waited for a member. Its copy went under a media item's name (MED-25) at the size it was picked with, and its row
 * was drawn again from the object the list had read at Send, which named the reserved place: Glide found no file
 * there (ENOENT). The row read back now takes the place of the one shown (GroupOutgoingCopy.complete).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupOutgoingCopyShownTest
{
    private static final String GROUP = "a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a10001";
    private static final String SELF = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final String FOLDER = "/storage/emulated/0/Android/data/com.khandaq.messenger/files/outgoing/2f29";
    private static final String PICKED = "IMG_20261216_trail.jpg";
    private static final String MEDIA_ITEM = "photo_0a1b2c3d.jpg";
    private static final long BYTES = 292_252L;

    private Context context;
    private InMemoryOrma db;
    private GroupMessageListFragment shownBefore;
    private Handler handlerBefore;

    @Before
    public void aGroupOnScreen()
    {
        context = ApplicationProvider.getApplicationContext();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        shownBefore = MainActivity.group_message_list_fragment;
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        GroupOutgoingCopy.SETTLED.clear();
    }

    @After
    public void putBack()
    {
        GroupOutgoingCopy.SETTLED.clear();
        MainActivity.group_message_list_fragment = shownBefore;
        MainActivity.main_handler_s = handlerBefore;
        TrifaToxService.orma = null;
    }

    @Test
    public void a_photo_under_a_media_items_name_of_the_same_size_is_drawn_from_its_copy()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessageListFragment group = shown(sent);

        final File copy = new File(FOLDER, MEDIA_ITEM);
        GroupOutgoingCopy.renamed(sent, copy, MEDIA_ITEM);
        GroupOutgoingCopy.complete(sent, BYTES, MEDIA_ITEM);
        shadowOf(Looper.getMainLooper()).idle();

        final GroupMessage drawn = group.adapter.get_item(0);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertEquals(MEDIA_ITEM, drawn.file_name);
        assertEquals(BYTES, drawn.filesize);
    }

    @Test
    public void a_copy_of_another_size_shows_the_size_it_has()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessageListFragment group = shown(sent);

        final File copy = new File(FOLDER, MEDIA_ITEM);
        GroupOutgoingCopy.renamed(sent, copy, MEDIA_ITEM);
        GroupOutgoingCopy.complete(sent, BYTES - 1_024L, MEDIA_ITEM);
        shadowOf(Looper.getMainLooper()).idle();

        final GroupMessage drawn = group.adapter.get_item(0);
        assertEquals(BYTES - 1_024L, drawn.filesize);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertEquals(BYTES - 1_024L, db.selectFromGroupMessage().idEq(sent.id).toList().get(0).filesize);
    }

    @Test
    public void a_copy_under_its_own_name_stays_where_it_is()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessageListFragment group = shown(sent);

        GroupOutgoingCopy.complete(sent, BYTES, PICKED);
        shadowOf(Looper.getMainLooper()).idle();

        assertEquals(FOLDER + "/" + PICKED, group.adapter.get_item(0).filename_fullpath);
    }

    /**
     * KHANDAQ (QA 20.12.2026, the 0.2.115 pass on Android 11, after #1905): sent from the preview, the row was read at
     * Send (add_single_group_message_from_messge_id) while the group's list was away (the fragment is null until
     * onResume). The reader waited for it, 200 ms a step, and handed the row over 0.16 s after the copy had ended and
     * complete() had found no row to draw again: the reserved place, ENOENT, a blank tile.
     */
    @Test
    public void a_row_read_at_send_and_handed_over_after_the_copy_ended_is_drawn_from_its_copy()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessage readAtSend = db.selectFromGroupMessage().idEq(sent.id).toList().get(0);
        final GroupMessageListFragment group = shownWithoutIt();

        final File copy = new File(FOLDER, MEDIA_ITEM);
        GroupOutgoingCopy.renamed(sent, copy, MEDIA_ITEM);
        GroupOutgoingCopy.complete(sent, BYTES, MEDIA_ITEM);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(0, group.adapter.getItemCount());

        group.adapter.add_item(readAtSend);

        final GroupMessage drawn = group.adapter.get_item(0);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertEquals(MEDIA_ITEM, drawn.file_name);
        assertEquals(MEDIA_ITEM, drawn.text);
        assertEquals(BYTES, drawn.filesize);
    }

    /** The same with the log the return of the group reads (onResume): read before the copy ended, shown after it. */
    @Test
    public void a_log_read_before_the_copy_ended_and_shown_after_it_draws_the_photo_from_its_copy()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessageListFragment group = shownWithoutIt();
        final long readAfter = group.adapter.adds_so_far();
        final List<GroupMessage> log = new ArrayList<>(db.selectFromGroupMessage().idEq(sent.id).toList());

        final File copy = new File(FOLDER, MEDIA_ITEM);
        GroupOutgoingCopy.renamed(sent, copy, MEDIA_ITEM);
        GroupOutgoingCopy.complete(sent, BYTES - 1_024L, MEDIA_ITEM);
        shadowOf(Looper.getMainLooper()).idle();

        group.adapter.add_list_clear(log, readAfter);

        final GroupMessage drawn = group.adapter.get_item(0);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertEquals(BYTES - 1_024L, drawn.filesize);
    }

    /** A row read since the copy ended, and one whose copy kept its name and size, stay as they were read. */
    @Test
    public void a_row_read_since_or_a_copy_that_changed_nothing_stays_as_read()
    {
        final GroupMessage sent = photoAtSend();
        final GroupMessageListFragment group = shownWithoutIt();
        final File copy = new File(FOLDER, MEDIA_ITEM);
        GroupOutgoingCopy.renamed(sent, copy, MEDIA_ITEM);
        GroupOutgoingCopy.complete(sent, BYTES, MEDIA_ITEM);
        shadowOf(Looper.getMainLooper()).idle();
        final GroupMessage readSince = db.selectFromGroupMessage().idEq(sent.id).toList().get(0);
        readSince.text = "read since";
        group.adapter.add_item(readSince);
        assertEquals("read since", group.adapter.get_item(0).text);

        final GroupMessage other = photoAtSend(41_979_340L);
        final GroupMessage otherRead = db.selectFromGroupMessage().idEq(other.id).toList().get(0);
        GroupOutgoingCopy.complete(other, BYTES, PICKED);
        shadowOf(Looper.getMainLooper()).idle();
        group.adapter.add_item(otherRead);
        assertEquals(FOLDER + "/" + PICKED, group.adapter.get_item(1).filename_fullpath);
    }

    /** Our photo's row as the send writes it, its copy's reserved place under the name it was picked with. */
    private GroupMessage photoAtSend()
    {
        return photoAtSend(41_979_339L);
    }

    /** The same with a message id of its own. */
    private GroupMessage photoAtSend(final long idHash)
    {
        final GroupMessage m = new GroupMessage();
        m.direction = 1;
        m.tox_group_peer_pubkey = SELF;
        m.group_identifier = GROUP;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.sent_timestamp = 1_797_734_176_000L;
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = PICKED;
        m.path_name = FOLDER;
        m.file_name = PICKED;
        m.filename_fullpath = FOLDER + "/" + PICKED;
        m.filesize = BYTES;
        m.msg_id_hash = String.format("%064x", idHash);
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** The group on screen with the row as the list reads it at Send: an object of its own. */
    private GroupMessageListFragment shown(final GroupMessage sent)
    {
        final GroupMessage read = db.selectFromGroupMessage().idEq(sent.id).toList().get(0);
        assertNotSame(sent, read);
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(Collections.singletonList(read)));
        group.current_group_id = GROUP;
        MainActivity.group_message_list_fragment = group;
        return group;
    }

    /** The group on screen whose list does not hold the row yet: its reader has not handed it over. */
    private GroupMessageListFragment shownWithoutIt()
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>());
        group.current_group_id = GROUP;
        MainActivity.group_message_list_fragment = group;
        return group;
    }
}
