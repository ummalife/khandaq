package com.zoffcc.applications.trifa;

import android.app.Activity;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
    public void a_viewer_of_no_album_has_nothing_to_save()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertNull(MediaAlbumViewer.saveOf(activity));
    }

    @Test
    public void an_item_of_theirs_is_saved_and_one_of_ours_is_not_as_save_all_leaves_it_out()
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
        assertFalse(MediaAlbumViewer.savable(ours));
        assertTrue(MediaAlbumViewer.savable(theirsInAGroup));
        assertFalse(MediaAlbumViewer.savable(oursInAGroup));
        assertFalse(MediaAlbumViewer.savable(null));
        assertFalse(MediaAlbumViewer.savable("a row of no kind"));
    }
}
