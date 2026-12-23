package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.MediaAlbumTest.ALBUM;
import static com.zoffcc.applications.trifa.MediaAlbumTest.item;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026): the caption of an album of a group is its author's. A text whose author is not confirmed (KQ-03)
 * stands on its own, and a file like that is in no album of the member it names (MediaAlbumUi.rowOf).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CaptionAuthorConfirmedTest
{
    private static final String MEMBER = "0B7A";
    /** The member that relayed rows of the history (GRP-29). */
    private static final String RELAYER = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4";
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    /** Past the 90 s an album waits for its items. */
    private static final long NOW = T0 + 600_000L;

    private static long nextId = 1;

    private static GroupMessage row(final int type, final long at, final int syncType)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = 0;
        m.tox_group_peer_pubkey = MEMBER;
        m.sent_timestamp = at;
        m.rcvd_timestamp = at;
        m.TRIFA_SYNC_TYPE = syncType;
        m.text = "words";
        return m;
    }

    private static GroupMessage photo(final int index, final int syncType)
    {
        final GroupMessage m = row(TRIFA_MSG_FILE.value, T0 + index * 1000L, syncType);
        m.msg_id_hash = item(ALBUM, index, 2, 0, true);
        return m;
    }

    private static GroupMessage words(final int syncType)
    {
        return row(TRIFA_MSG_TYPE_TEXT.value, T0 + 2000L, syncType);
    }

    private static MediaAlbum.Assembly albums(final GroupMessage... rows)
    {
        final List<MediaAlbum.Row> read = new ArrayList<>();
        for (final GroupMessage m : rows)
        {
            read.add(MediaAlbumUi.rowOf(m, NOW));
        }
        return MediaAlbum.assemble(false, NOW, read);
    }

    @Test
    public void the_caption_of_an_album_is_a_text_whose_author_is_confirmed()
    {
        for (final int syncType : new int[]{TRIFA_SYNC_TYPE_NONE.value, TRIFA_SYNC_TYPE_NGC_PEERS.value})
        {
            final GroupMessage words = words(syncType);
            final MediaAlbum.Assembly shown = albums(photo(0, 0), photo(1, 0), words);
            assertEquals(1, shown.grids.size());
            assertEquals(words.id, shown.grids.get(0).caption);
        }
    }

    @Test
    public void a_text_whose_author_is_not_confirmed_stands_on_its_own()
    {
        final GroupMessage words = words(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        final MediaAlbum.Assembly shown = albums(photo(0, 0), photo(1, 0), words);
        assertEquals(1, shown.grids.size());
        assertEquals(-1L, shown.grids.get(0).caption);
        assertFalse(shown.hidden.contains(words.id));
    }

    @Test
    public void a_photo_whose_author_is_not_confirmed_is_in_no_album_of_the_member_it_names()
    {
        final int nobody = TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        final GroupMessage theirs = photo(0, TRIFA_SYNC_TYPE_NONE.value);
        final GroupMessage relayed = photo(1, nobody);
        assertEquals(1, albums(theirs, photo(1, TRIFA_SYNC_TYPE_NONE.value)).grids.size());
        // Each is a photo of its own.
        final MediaAlbum.Assembly apart = albums(theirs, relayed);
        assertTrue(apart.grids.isEmpty());
        assertTrue(apart.hidden.isEmpty());

        // Relayed whole, they are one album still, and no text is its caption.
        final GroupMessage words = words(TRIFA_SYNC_TYPE_NONE.value);
        final MediaAlbum.Assembly whole = albums(photo(0, nobody), photo(1, nobody), words);
        assertEquals(1, whole.grids.size());
        assertEquals(2, whole.grids.get(0).cells.size());
        assertEquals(-1L, whole.grids.get(0).caption);
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 6): rows that name nobody are one album, and
     * take the words after it as its caption, when one member relayed them all, whatever the case of the key it was
     * kept in. A key that is no key keeps no member: such words are no caption, as before.
     */
    @Test
    public void rows_that_name_nobody_are_one_through_the_member_that_relayed_them_all()
    {
        final int nobody = TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        final GroupMessage first = via(photo(0, nobody), RELAYER.toLowerCase(Locale.ROOT));
        final GroupMessage words = via(words(nobody), RELAYER);
        final MediaAlbum.Assembly one = albums(first, via(photo(1, nobody), RELAYER), words);
        assertEquals(1, one.grids.size());
        assertEquals(2, one.grids.get(0).cells.size());
        assertEquals(words.id, one.grids.get(0).caption);
        assertEquals(RELAYER, ChatCaptionHelper.relayer_of(first));
        assertTrue(ChatCaptionHelper.same_proof(first, words));

        final GroupMessage broken = via(words(nobody), "-1");
        assertNull(ChatCaptionHelper.relayer_of(broken));
        assertFalse(ChatCaptionHelper.same_proof(first, broken));
        final MediaAlbum.Assembly without =
                albums(via(photo(0, nobody), RELAYER), via(photo(1, nobody), RELAYER), broken);
        assertEquals(1, without.grids.size());
        assertEquals(-1L, without.grids.get(0).caption);

        // A row of its author for certain claims them through nobody, whoever relayed it.
        assertNull(ChatCaptionHelper.relayer_of(via(words(TRIFA_SYNC_TYPE_NGC_PEERS.value), RELAYER)));
    }

    private static GroupMessage via(final GroupMessage m, final String relayer)
    {
        m.tox_group_peer_pubkey_syncer_01 = relayer;
        return m;
    }

    @Test
    public void our_own_rows_name_us_for_certain()
    {
        final GroupMessage ours = words(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value);
        assertFalse(ChatCaptionHelper.author_confirmed(ours));
        ours.direction = 1;
        assertTrue(ChatCaptionHelper.author_confirmed(ours));
    }
}
