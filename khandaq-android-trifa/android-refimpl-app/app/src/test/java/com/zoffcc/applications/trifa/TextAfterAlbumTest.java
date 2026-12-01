package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.MediaAlbumTest.ALBUM;
import static com.zoffcc.applications.trifa.MediaAlbumTest.caption;
import static com.zoffcc.applications.trifa.MediaAlbumTest.item;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026): a text sent within 5 s of an album without a caption was shown by nobody. The chat folded it
 * into the last photo as its caption (ChatCaptionHelper), and the album draws that photo without one (MediaAlbumUi).
 * Every row is bound here as both adapters bind it, after its holder: the caption, then the album.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class TextAfterAlbumTest
{
    private static final String PEER = "0B7A";
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final int PHOTOS = 2;

    private final Context context = ApplicationProvider.getApplicationContext();
    private long nextId = 1;

    // ---- a group ----

    private GroupMessage groupRow(final int type, final long at, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = 0;
        m.tox_group_peer_pubkey = PEER;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at;
        m.text = text;
        return m;
    }

    private GroupMessage groupItem(final int index, final int count, final boolean captioned)
    {
        final GroupMessage m = groupRow(TRIFA_MSG_FILE.value, T0 + index * 400L, "photo" + index + ".jpg");
        m.msg_id_hash = item(ALBUM, index, count, 0, captioned);
        return m;
    }

    private GroupMessage groupText(final long at, final String text)
    {
        return groupRow(TRIFA_MSG_TYPE_TEXT.value, at, text);
    }

    private List<Boolean> shownInGroup(final GroupMessage... log)
    {
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(log));
        final GroupMessagelistAdapter group = new GroupMessagelistAdapter(context, rows);
        final List<Boolean> shown = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            final RecyclerView.ViewHolder holder = new Holder(context);
            ChatCaptionHelper.apply_group_caption_state(context, rows, i, holder, group.album_index);
            MediaAlbumUi.afterBind(context, group.album_index, i, holder);
            shown.add(holder.itemView.getLayoutParams().height != 0);
        }
        return shown;
    }

    @Test
    public void a_text_right_after_an_album_without_a_caption_is_shown()
    {
        assertEquals(Arrays.asList(true, false, true, true),
                     shownInGroup(groupItem(0, PHOTOS, false), groupItem(1, PHOTOS, false),
                                  groupText(T0 + 2_000L, "Look"), groupText(T0 + 3_000L, "And here")));
    }

    @Test
    public void the_caption_of_an_album_is_drawn_by_the_album()
    {
        final GroupMessage words = groupText(T0 + 2_000L, "The sea");
        final GroupMessage first = groupItem(0, PHOTOS, true);
        final GroupMessage last = groupItem(1, PHOTOS, true);
        assertEquals(Arrays.asList(true, false, false), shownInGroup(first, last, words));
        final GroupMessagelistAdapter group = new GroupMessagelistAdapter(context, new ArrayList<>(
                Arrays.asList(first, last, words)));
        assertEquals("The sea", group.album_index.albumOf(first.id).captionText(context));
    }

    @Test
    public void the_text_of_an_album_whose_last_photo_is_not_here_is_shown()
    {
        // The caption of a group's album follows its last item: without it the album takes none.
        assertEquals(Arrays.asList(true, false, true),
                     shownInGroup(groupItem(0, 3, true), groupItem(1, 3, true), groupText(T0 + 1_000L, "The sea")));
    }

    @Test
    public void one_photo_left_of_an_album_keeps_the_caption_under_it()
    {
        final GroupMessage left = groupItem(1, PHOTOS, true);
        final GroupMessage words = groupText(T0 + 2_000L, "The sea");
        assertEquals(Arrays.asList(true, false), shownInGroup(left, words));
        assertEquals("The sea", ChatCaptionHelper.group_caption_for_file(context, Arrays.asList(left, words), 0));
    }

    @Test
    public void a_photo_of_no_album_keeps_the_caption_under_it()
    {
        final GroupMessage photo = groupRow(TRIFA_MSG_FILE.value, T0, "photo.jpg");
        assertEquals(Arrays.asList(true, false), shownInGroup(photo, groupText(T0 + 2_000L, "The sea")));
    }

    // ---- two people ----

    private Message directRow(final int type, final long at, final String text)
    {
        final Message m = new Message();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = 1;
        m.tox_friendpubkey = PEER;
        m.sent_timestamp = at;
        m.text = text;
        return m;
    }

    private Message directItem(final int index, final boolean captioned)
    {
        final Message m = directRow(TRIFA_MSG_FILE.value, T0 + index * 400L, "photo" + index + ".jpg");
        m.ft_id_anchor_hex = item(ALBUM, index, PHOTOS, 0, captioned);
        return m;
    }

    private Message directText(final long at, final String text, final String msgV3Id)
    {
        final Message m = directRow(TRIFA_MSG_TYPE_TEXT.value, at, text);
        m.msg_idv3_hash = msgV3Id;
        return m;
    }

    private List<Boolean> shownInChat(final Message... log)
    {
        final List<Message> rows = new ArrayList<>(Arrays.asList(log));
        final MessagelistAdapter chat = new MessagelistAdapter(context, rows);
        final List<Boolean> shown = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++)
        {
            final RecyclerView.ViewHolder holder = new Holder(context);
            ChatCaptionHelper.apply_caption_state(context, rows, i, holder, chat.album_index);
            MediaAlbumUi.afterBind(context, chat.album_index, i, holder);
            shown.add(holder.itemView.getLayoutParams().height != 0);
        }
        return shown;
    }

    @Test
    public void a_text_right_after_an_album_to_a_person_is_shown()
    {
        assertEquals(Arrays.asList(true, false, true),
                     shownInChat(directItem(0, false), directItem(1, false), directText(T0 + 2_000L, "Look", null)));
        // A caption that came before its album, and a text after it.
        assertEquals(Arrays.asList(false, true, false, true),
                     shownInChat(directText(T0 - 100L, "The sea", caption(ALBUM, PHOTOS, 0)), directItem(0, true),
                                 directItem(1, true), directText(T0 + 2_000L, "Look", null)));
    }

    @Test
    public void the_caption_of_an_album_to_a_person_is_drawn_by_the_album()
    {
        assertEquals(Arrays.asList(true, false, false),
                     shownInChat(directItem(0, true), directItem(1, true),
                                 directText(T0 + 2_000L, "The sea", caption(ALBUM, PHOTOS, 0))));
    }

    // ---- when the album goes ----

    @Test
    public void an_album_tells_which_rows_it_draws()
    {
        final GroupMessage first = groupItem(0, PHOTOS, false);
        final GroupMessage last = groupItem(1, PHOTOS, false);
        final GroupMessage words = groupText(T0 + 2_000L, "Look");
        final List<GroupMessage> rows = new ArrayList<>(Arrays.asList(first, last, words));
        final MediaAlbumUi.Index albums = new GroupMessagelistAdapter(context, rows).album_index;
        assertTrue(albums.draws(first.id));
        assertTrue(albums.draws(last.id));
        assertFalse(albums.draws(words.id));
        // One photo left: a photo by itself, and the text is its caption as of any other.
        rows.remove(first);
        assertFalse(albums.draws(last.id));
        assertNull(albums.albumOf(last.id));
        assertTrue(ChatCaptionHelper.is_merged_group_caption(context, rows, 1, albums));
    }

    /** A row of a list with the height its layout gives it. */
    private static final class Holder extends RecyclerView.ViewHolder
    {
        Holder(final Context context)
        {
            super(new View(context));
            itemView.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                   ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }
}
