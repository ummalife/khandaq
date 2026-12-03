package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.4): the More button of a viewer that shows an item of an album
 * says Save to the phone after Share and Open in another app, and that item, and only it, goes into the gallery the way
 * Save all puts it there (MediaAlbumActions.saveOne). A viewer of no album, a PDF and an item of ours keep the menu as it
 * was.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class MediaViewerSaveTest
{
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    /** What an opener puts in the intent of a viewer: an id below 0 or a null chat leaves that one out. */
    private static Intent opened(final long id, final String chat)
    {
        final Intent intent = new Intent();
        if (id >= 0)
        {
            intent.putExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, id);
        }
        if (chat != null)
        {
            intent.putExtra(ChatMediaHelper.EXTRA_MESSAGE_CHAT, chat);
        }
        return intent;
    }

    private long message(final int direction)
    {
        final Message m = new Message();
        m.direction = direction;
        return db.insertIntoMessage(m);
    }

    private long groupMessage(final int direction)
    {
        final GroupMessage g = new GroupMessage();
        g.direction = direction;
        return db.insertIntoGroupMessage(g);
    }

    @Test
    public void a_tap_on_save_saves_and_a_tap_on_share_or_open_elsewhere_does_not()
    {
        final AtomicInteger saved = new AtomicInteger();
        final Runnable saving = saved::incrementAndGet;
        // No file to hand over: Share and Open in another app stop before any chooser.
        assertTrue(ChatFileShare.onMoreItem(null, ChatFileShare.MENU_SHARE, () -> null, null, saving));
        assertTrue(ChatFileShare.onMoreItem(null, ChatFileShare.MENU_OPEN_ELSEWHERE, () -> null, null, saving));
        assertEquals(0, saved.get());

        assertTrue(ChatFileShare.onMoreItem(null, ChatFileShare.MENU_SAVE, () -> null, null, saving));
        assertEquals(1, saved.get());
        // Nothing to save any more: the tap does nothing.
        assertTrue(ChatFileShare.onMoreItem(null, ChatFileShare.MENU_SAVE, () -> null, null, null));
        assertEquals(1, saved.get());
    }

    @Test
    public void a_viewer_that_knows_no_message_has_nothing_to_save()
    {
        message(0);
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertNull(MediaAlbumViewer.saveOf(activity));
    }

    /**
     * KHANDAQ (task 14, 03.12.2026): one photo or video, of no album, is found by the id and the chat its opener put in
     * the intent; the chat is never guessed.
     */
    @Test
    public void a_single_photo_or_video_is_found_by_the_id_and_the_chat_its_opener_gave()
    {
        final long person = message(0);
        final long group = groupMessage(0);
        final long onlyInAGroup = groupMessage(0);

        final Object direct = MediaAlbumViewer.rowOf(opened(person, ChatMediaHelper.CHAT_PERSON));
        assertTrue(direct instanceof Message);
        assertEquals(person, ((Message) direct).id);
        final Object inGroup = MediaAlbumViewer.rowOf(opened(group, ChatMediaHelper.CHAT_GROUP));
        assertTrue(inGroup instanceof GroupMessage);
        assertEquals(group, ((GroupMessage) inGroup).id);

        // An id of a group's message said to be of a person's chat is nothing there, and the other way round.
        assertNull(MediaAlbumViewer.rowOf(opened(onlyInAGroup, ChatMediaHelper.CHAT_PERSON)));
        assertNull(MediaAlbumViewer.rowOf(opened(person + 100, ChatMediaHelper.CHAT_GROUP)));
        // No chat, no id, a chat of no kind, no row: nothing.
        assertNull(MediaAlbumViewer.rowOf(opened(person, null)));
        assertNull(MediaAlbumViewer.rowOf(opened(-1, ChatMediaHelper.CHAT_PERSON)));
        assertNull(MediaAlbumViewer.rowOf(opened(person, "channel")));
        assertNull(MediaAlbumViewer.rowOf(null));
        TrifaToxService.orma = null;
        assertNull(MediaAlbumViewer.rowOf(opened(person, ChatMediaHelper.CHAT_PERSON)));
    }

    @Test
    public void what_an_opener_puts_in_the_intent_is_what_the_viewer_reads()
    {
        final long person = message(0);
        final long group = groupMessage(0);
        final Intent direct = new Intent();
        ChatMediaHelper.putMessage(direct, person, false);
        final Intent inGroup = new Intent();
        ChatMediaHelper.putMessage(inGroup, group, true);
        assertEquals(person, direct.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L));
        assertEquals(group, inGroup.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L));
        assertTrue(MediaAlbumViewer.rowOf(direct) instanceof Message);
        assertTrue(MediaAlbumViewer.rowOf(inGroup) instanceof GroupMessage);
    }

    @Test
    public void a_viewer_opened_on_one_photo_saves_it_ours_or_theirs()
    {
        final long theirs = message(0);
        final long ours = message(1);
        final long theirsInAGroup = groupMessage(0);
        final long oursInAGroup = groupMessage(1);
        assertNotNull(MediaAlbumViewer.saveOf(viewer(opened(theirs, ChatMediaHelper.CHAT_PERSON))));
        // KHANDAQ (task 14, 03.12.2026): ours too, as on iOS and the desktop.
        assertNotNull(MediaAlbumViewer.saveOf(viewer(opened(ours, ChatMediaHelper.CHAT_PERSON))));
        assertNotNull(MediaAlbumViewer.saveOf(viewer(opened(theirsInAGroup, ChatMediaHelper.CHAT_GROUP))));
        assertNotNull(MediaAlbumViewer.saveOf(viewer(opened(oursInAGroup, ChatMediaHelper.CHAT_GROUP))));
        // Without the chat, as an opener of old leaves it: no Save.
        assertNull(MediaAlbumViewer.saveOf(viewer(opened(theirs, null))));
    }

    private static Activity viewer(final Intent intent)
    {
        return Robolectric.buildActivity(Activity.class, intent).setup().get();
    }

    /** KHANDAQ (task 14, 03.12.2026): an item of ours is saved as one of theirs, as Save all saves it now. */
    @Test
    public void an_item_ours_or_theirs_is_saved_as_save_all_saves_it()
    {
        final Message theirs = new Message();
        theirs.direction = 0;
        final Message ours = new Message();
        ours.direction = 1;
        final GroupMessage theirsInAGroup = new GroupMessage();
        theirsInAGroup.direction = 0;
        final GroupMessage oursInAGroup = new GroupMessage();
        oursInAGroup.direction = 1;
        assertTrue(MediaAlbumViewer.savable(theirs));
        assertTrue(MediaAlbumViewer.savable(ours));
        assertTrue(MediaAlbumViewer.savable(theirsInAGroup));
        assertTrue(MediaAlbumViewer.savable(oursInAGroup));
        assertFalse(MediaAlbumViewer.savable(null));
        assertFalse(MediaAlbumViewer.savable("a row of no kind"));
    }
}
