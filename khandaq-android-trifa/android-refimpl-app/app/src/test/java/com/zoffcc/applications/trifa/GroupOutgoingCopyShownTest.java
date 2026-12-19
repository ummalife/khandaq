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
    }

    @After
    public void putBack()
    {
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

    /** Our photo's row as the send writes it, its copy's reserved place under the name it was picked with. */
    private GroupMessage photoAtSend()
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
        m.msg_id_hash = String.format("%064x", 41_979_339L);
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
}
