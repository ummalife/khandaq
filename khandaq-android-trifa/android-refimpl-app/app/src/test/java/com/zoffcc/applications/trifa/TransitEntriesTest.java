package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (14.12.2026, inbox #163, design/DESIGN.md "In transit"): the count of the In transit pill and of a row of the
 * chat list is of messages as the conversation shows them, not of rows: a photo or a video with its caption is one, an
 * album with its items and its caption is one (a tester saw "In transit 2" for one photo with its caption).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TransitEntriesTest
{
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String PERSON = "A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4A1B2C3D4";
    private static final String GROUP = "6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e6e";
    private static final String ME = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3";

    private Context context;
    private long nextId = 1;

    @Before
    public void setUp()
    {
        context = RuntimeEnvironment.getApplication();
    }

    @Test
    public void a_picture_with_its_caption_waiting_for_a_person_is_one_message()
    {
        assertEquals(1, direct(file(0, "photo.jpg"), text(1_000, "The sea this morning")));
        assertEquals(1, direct(file(0, "clip.mp4"), text(5_000, "Five seconds later")));
        assertEquals("the order the rows come in does not matter", 1,
                     direct(text(400, "The sea this morning"), file(0, "photo.jpg")));
        assertEquals(1, direct(text(0, "Salam")));
        assertEquals(1, direct(file(0, "photo.jpg")));
        assertEquals("words 6 s after the picture are a message of their own", 2,
                     direct(file(0, "photo.jpg"), text(6_000, "Later")));
        assertEquals("a file of words draws no caption", 2, direct(file(0, "report.pdf"), text(300, "The report")));
        assertEquals("a place is never a caption", 2, direct(file(0, "photo.jpg"), text(300, HelperLocationMessage.encode(41.0082, 28.9784))));
        assertEquals("two pictures, each with its caption", 2,
                     direct(file(0, "a.jpg"), text(300, "First"), file(60_000, "b.jpg"), text(60_300, "Second")));
    }

    @Test
    public void an_album_waiting_for_a_person_is_one_message_with_its_caption()
    {
        final String album = "0123456789abcdef";
        final List<Message> rows = new ArrayList<>();
        for (int index = 0; index < 3; index++)
        {
            final Message item = file(index * 100, "photo" + index + ".jpg");
            item.ft_id_anchor_hex = MediaAlbumTest.item(album, index, 3, 0, true);
            rows.add(item);
        }
        final Message caption = text(400, "The garden");
        caption.msg_idv3_hash = MediaAlbumTest.caption(album, 3, 0);
        rows.add(caption);
        assertEquals(1, AirRepository.directTransitEntries(context, rows));
        // Its caption goes once the copies of its files are queued, which may take long: past the 5 s of a caption, its
        // tag still makes it the album's, as the conversation draws it.
        final Message late = text(30_000, "The garden, at last");
        late.msg_idv3_hash = MediaAlbumTest.caption(album, 3, 0);
        assertEquals(1, AirRepository.directTransitEntries(context, Arrays.asList(rows.get(0), rows.get(1), rows.get(2),
                                                                                  late)));
        // The album without its caption, and two albums.
        assertEquals(1, AirRepository.directTransitEntries(context, rows.subList(0, 3)));
        final Message other = file(90_000, "other.jpg");
        other.ft_id_anchor_hex = MediaAlbumTest.item("fedcba9876543210", 0, 2, 0, false);
        final Message second = file(90_100, "second.jpg");
        second.ft_id_anchor_hex = MediaAlbumTest.item("fedcba9876543210", 1, 2, 0, false);
        rows.add(other);
        rows.add(second);
        rows.add(text(120_000, "And a text"));
        assertEquals(3, AirRepository.directTransitEntries(context, rows));
    }

    @Test
    public void a_group_counts_a_picture_with_its_caption_and_an_album_once()
    {
        assertEquals(1, group(groupFile(0, "photo.jpg", null), groupText(500, "From the trip")));
        assertEquals(2, group(groupFile(0, "photo.jpg", null), groupText(7_000, "Later")));
        final String album = "00112233aabbccdd";
        assertEquals(1, group(groupFile(0, "a.jpg", MediaAlbumTest.item(album, 0, 2, 0, true)),
                              groupFile(100, "b.jpg", MediaAlbumTest.item(album, 1, 2, 0, true)),
                              groupText(900, "The album's caption")));
        assertEquals(2, group(groupText(0, "One"), groupText(10_000, "Two")));
    }

    /**
     * KHANDAQ (15.12.2026, docs/DESIGN-forward-multi.md 5.1, inbox #171): a forwarded file waiting with its line is one
     * message, the line tied to it by its tag however late it goes, and in a group as the group draws it.
     */
    @Test
    public void a_forwarded_file_waiting_with_its_line_is_one_message()
    {
        final byte[] forward = {1, 2, 3, 4, 5, 6, 7, 8};
        final Message photo = file(0, "photo.jpg");
        photo.ft_id_anchor_hex = ForwardLine.tag(forward, ForwardLine.FILE);
        final Message line = text(30_000, "\u21AA Forwarded from Amina\nThe sea");
        line.msg_idv3_hash = ForwardLine.tag(forward, ForwardLine.LINE);
        assertEquals(1, direct(photo, line));
        assertEquals("a line of another forward is a message of its own", 2,
                     direct(photo, text(300, "\u21AA Forwarded from Amina")));
        final String tag = ForwardLine.tag(forward, ForwardLine.FILE);
        assertEquals(1, group(groupFile(0, "voice_1.file.m4a", tag), groupText(400, "\u21AA Forwarded from Amina")));
        assertEquals(2, group(groupFile(0, "voice_1.file.m4a", tag), groupText(5_001, "\u21AA Forwarded from Amina")));
    }

    // ---- rows ----

    private int direct(final Message... rows)
    {
        return AirRepository.directTransitEntries(context, Arrays.asList(rows));
    }

    private int group(final GroupMessage... rows)
    {
        return AirRepository.groupTransitEntries(context, Arrays.asList(rows));
    }

    private Message text(final long ms, final String words)
    {
        final Message m = new Message();
        m.id = nextId++;
        m.tox_friendpubkey = PERSON;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    /** A file of ours that waits for the person to take it. */
    private Message file(final long ms, final String name)
    {
        final Message m = text(ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.state = TOX_FILE_CONTROL_PAUSE.value;
        m.ft_accepted = false;
        m.filedb_id = -1;
        m.filetransfer_id = -1L;
        return m;
    }

    private GroupMessage groupText(final long ms, final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = ME;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        m.text = words;
        return m;
    }

    private GroupMessage groupFile(final long ms, final String name, final String tag)
    {
        final GroupMessage m = groupText(ms, name);
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.msg_id_hash = tag;
        return m;
    }
}
