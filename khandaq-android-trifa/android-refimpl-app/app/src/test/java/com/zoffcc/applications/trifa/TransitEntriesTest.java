package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Before;
import org.khandaq.messenger.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): the tray of the conversation has one entry a message,
     * as the row and the pill count them, with every row the message is kept in: the log leaves them all out, Cancel
     * takes them all.
     */
    @Test
    public void the_tray_has_one_entry_a_message_with_every_row_of_it()
    {
        final Message photo = file(0, "photo.jpg");
        final Message caption = text(900, "Dunes at noon");
        final String album = "0123456789abcdef";
        final List<Message> items = new ArrayList<>();
        for (int index = 0; index < 3; index++)
        {
            final Message item = file(60_000 + index * 100, "photo" + index + ".jpg");
            item.ft_id_anchor_hex = MediaAlbumTest.item(album, index, 3, 0, true);
            items.add(item);
        }
        final Message albumCaption = text(60_400, "Three from the walk");
        albumCaption.msg_idv3_hash = MediaAlbumTest.caption(album, 3, 0);
        final Message words = text(120_000, "Salam");
        final List<Message> rows = Arrays.asList(words, albumCaption, items.get(2), items.get(1), items.get(0), caption,
                                                 photo);
        final List<AirRepository.TransitMessage> messages = AirRepository.directTransitMessages(context, rows);
        assertEquals(3, messages.size());
        assertEquals("the count of the pill", 3, AirRepository.directTransitEntries(context, rows));
        assertEquals(ids(photo, caption), ids(messages.get(0).rows()));
        assertSame(photo, messages.get(0).head());
        assertNull(messages.get(0).album);
        assertEquals(ids(items.get(0), items.get(1), items.get(2), albumCaption), ids(messages.get(1).rows()));
        assertSame(items.get(0), messages.get(1).head());
        assertEquals(3, messages.get(1).album.count);
        assertEquals(ids(words), ids(messages.get(2).rows()));
        assertSame(words, messages.get(2).head());

        final List<AirRepository.TransitMessage> alone =
                AirRepository.directTransitMessages(context, Collections.singletonList(caption));
        assertEquals("a caption whose picture has left", ids(caption), ids(alone.get(0).rows()));
        final Message later = text(6_000, "Later");
        final List<AirRepository.TransitMessage> apart =
                AirRepository.directTransitMessages(context, Arrays.asList(photo, later));
        assertEquals("words 6 s after the picture are a message of their own", 2, apart.size());
        assertEquals(ids(later), ids(apart.get(1).rows()));

        final byte[] forward = {1, 2, 3, 4, 5, 6, 7, 8};
        final Message forwarded = file(0, "photo.jpg");
        forwarded.ft_id_anchor_hex = ForwardLine.tag(forward, ForwardLine.FILE);
        final Message line = text(30_000, "\u21AA Forwarded from Amina\nThe sea");
        line.msg_idv3_hash = ForwardLine.tag(forward, ForwardLine.LINE);
        final List<AirRepository.TransitMessage> withLine =
                AirRepository.directTransitMessages(context, Arrays.asList(line, forwarded));
        assertEquals("a forwarded file with its line", 1, withLine.size());
        assertSame(forwarded, withLine.get(0).head());
        assertEquals(ids(forwarded, line), ids(withLine.get(0).rows()));
    }

    /**
     * The entry says what the message is: a picture with its caption, or its name and size without one; an album as
     * what it holds with its caption on a second line; a file by its name and size; a text by its words.
     */
    @Test
    public void an_entry_of_the_tray_says_what_the_message_is() throws Exception
    {
        final Message photo = file(0, "photo.jpg");
        final Message caption = text(400, "Dunes at noon");
        final AirChatPanel.TrayItem picture = entry(photo, caption);
        assertEquals(photo.id, picture.id);
        assertArrayEquals(new long[]{photo.id, caption.id}, picture.rows);
        assertEquals("Dunes at noon", picture.text);
        assertEquals("Photo, Dunes at noon", picture.spoken);
        assertSame(photo, picture.picture);
        assertFalse(picture.pictureIsVideo);
        assertFalse("a picture is not edited in the tray", picture.editable);

        final Message clip = file(0, "clip.mp4");
        final File folder = new File(context.getCacheDir(), "transit-tray");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        final File bytes = new File(folder, "clip.mp4");
        Files.write(bytes.toPath(), new byte[2048]);
        clip.filename_fullpath = bytes.getAbsolutePath();
        final AirChatPanel.TrayItem video = entry(clip);
        assertTrue(bytes.delete());
        assertSame(clip, video.picture);
        assertTrue(video.pictureIsVideo);
        assertEquals("a picture without a caption, by its name and size", "clip.mp4, 2048 bytes", video.text);
        assertEquals("Video, clip.mp4, 2048 bytes", video.spoken);

        final String album = "0123456789abcdef";
        final List<Message> items = new ArrayList<>();
        for (int index = 0; index < 3; index++)
        {
            final Message item = file(index * 100, "photo" + index + ".jpg");
            item.ft_id_anchor_hex = MediaAlbumTest.item(album, index, 3, 0, true);
            items.add(item);
        }
        final Message albumCaption = text(400, "Three from the walk");
        albumCaption.msg_idv3_hash = MediaAlbumTest.caption(album, 3, 0);
        final List<Message> withCaption = new ArrayList<>(items);
        withCaption.add(albumCaption);
        final AirChatPanel.TrayItem albumEntry = entry(withCaption.toArray(new Message[0]));
        assertEquals(items.get(0).id, albumEntry.id);
        assertEquals("Album: 3 photos\nThree from the walk", albumEntry.text);
        assertEquals("Album: 3 photos, Three from the walk", albumEntry.spoken);
        assertNull(albumEntry.picture);
        assertFalse(albumEntry.editable);
        assertEquals("an album without its caption", "Album: 3 photos", entry(items.toArray(new Message[0])).text);
        final String mixed = "00112233aabbccdd";
        final Message a = file(0, "a.jpg");
        a.ft_id_anchor_hex = MediaAlbumTest.item(mixed, 0, 3, 1, false);
        final Message b = file(100, "b.jpg");
        b.ft_id_anchor_hex = MediaAlbumTest.item(mixed, 1, 3, 1, false);
        final Message c = file(200, "c.mp4");
        c.ft_id_anchor_hex = MediaAlbumTest.item(mixed, 2, 3, 1, false);
        assertEquals("Album: 2 photos, 1 video", entry(a, b, c).text);

        final Message report = file(0, "report.pdf");
        final List<AirRepository.TransitMessage> two = AirRepository.directTransitMessages(
                context, Arrays.asList(report, text(300, "The report")));
        assertEquals(2, two.size());
        final AirChatPanel.TrayItem document = AirChatPanel.trayItemOf(context, WORDS, two.get(0), T0);
        assertNull("a file of words draws no picture", document.picture);
        assertEquals("report.pdf", document.text);
        assertNull(document.spoken);

        final Message salam = text(0, "Salam");
        final AirChatPanel.TrayItem words = entry(salam);
        assertEquals("Salam", words.text);
        assertArrayEquals(new long[]{salam.id}, words.rows);
        assertNull(words.picture);
        assertNull(words.spoken);
        final List<AirRepository.TransitMessage> empty =
                AirRepository.directTransitMessages(context, Collections.singletonList(text(0, "")));
        assertNull("no words, nothing to show", AirChatPanel.trayItemOf(context, WORDS, empty.get(0), T0));
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): Cancel takes the whole message, as it went: every file
     * of an album or of a picture that still waits and its caption, none of another person's or of theirs; nothing
     * when its caption has reached the person already.
     */
    @Test
    public void cancel_takes_the_whole_message_that_still_waits()
    {
        final String album = "0123456789abcdef";
        final List<Message> items = new ArrayList<>();
        for (int index = 0; index < 3; index++)
        {
            final Message item = file(index * 100, "photo" + index + ".jpg");
            item.ft_id_anchor_hex = MediaAlbumTest.item(album, index, 3, 0, true);
            items.add(item);
        }
        final Message albumCaption = text(400, "Three from the walk");
        albumCaption.msg_idv3_hash = MediaAlbumTest.caption(album, 3, 0);
        final List<Message> albumRows = new ArrayList<>(items);
        albumRows.add(albumCaption);
        final AirChatPanel.TrayCancel whole = cancelOf(albumRows);
        assertEquals("an album with its caption: every file", ids(items), ids(whole.files));
        assertEquals("and its caption", ids(albumCaption), ids(whole.texts));
        assertEquals(0, whole.problem);

        final Message photo = file(0, "photo.jpg");
        final Message caption = text(400, "Dunes at noon");
        final AirChatPanel.TrayCancel picture = cancelOf(Arrays.asList(photo, caption));
        assertEquals("a photo with its caption", ids(photo), ids(picture.files));
        assertEquals(ids(caption), ids(picture.texts));

        final Message salam = text(0, "Salam");
        final AirChatPanel.TrayCancel words = cancelOf(Collections.singletonList(salam));
        assertTrue("a text: no file", words.files.isEmpty());
        assertEquals(ids(salam), ids(words.texts));

        // Of an album whose first photo the person took already, the two that wait and the caption.
        final Message taken = items.get(0);
        final AirChatPanel.TrayItem entry = entry(albumRows.toArray(new Message[0]));
        taken.ft_accepted = true;
        taken.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME.value;
        final AirChatPanel.TrayCancel part = AirChatPanel.trayCancelOf(PERSON, rowsOf(entry, albumRows));
        assertEquals("the files that still wait", ids(items.get(1), items.get(2)), ids(part.files));
        assertEquals(ids(albumCaption), ids(part.texts));
        taken.ft_accepted = false;
        taken.state = TOX_FILE_CONTROL_PAUSE.value;

        // A row gone meanwhile, one called off, one of another person's and one of theirs are not taken.
        final Message cancelled = items.get(1);
        cancelled.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value;
        final Message otherPerson = file(0, "other.jpg");
        otherPerson.tox_friendpubkey = "F" + PERSON.substring(1);
        final Message theirs = file(0, "theirs.jpg");
        theirs.direction = 0;
        final List<Message> mixed = new ArrayList<>(Arrays.asList(null, items.get(0), cancelled, items.get(2),
                                                                  otherPerson, theirs, albumCaption));
        final AirChatPanel.TrayCancel ours = AirChatPanel.trayCancelOf(PERSON, mixed);
        assertEquals(ids(items.get(0), items.get(2)), ids(ours.files));
        assertEquals(ids(albumCaption), ids(ours.texts));
        cancelled.state = TOX_FILE_CONTROL_PAUSE.value;

        // A caption that reached the person: nothing of the message is taken, and the tray says why.
        albumCaption.read = true;
        final AirChatPanel.TrayCancel left = AirChatPanel.trayCancelOf(PERSON, rowsOf(entry, albumRows));
        albumCaption.read = false;
        assertTrue(left.files.isEmpty());
        assertTrue(left.texts.isEmpty());
        assertEquals(R.string.air_tray_already_left, left.problem);

        // The panel makes no choice of its own: cancelTrayItem does what trayCancelOf says.
        final String panel = AntispamOnRequestTest.code(BubbleTokens.read(
                "src/main/java/com/zoffcc/applications/trifa/AirChatPanel.java"));
        final String cancelTray = bare(ChatPinsTest.body(panel, "private void cancelTrayItem("));
        assertTrue(cancelTray.contains("finalTrayCancelcancel=trayCancelOf(key,current);"));
        assertTrue(cancelTray.contains("problem=cancel.problem;files.addAll(cancel.files);"));
        assertTrue(cancelTray.contains("for(finalMessagem:cancel.texts)"));
        assertFalse("a row's kind or state is trayCancelOf's to read", cancelTray.contains("TRIFA_MESSAGE_TYPE")
                                                                        || cancelTray.contains(".read")
                                                                        || cancelTray.contains(".state"));
    }

    /**
     * KHANDAQ (16.12.2026, design/DESIGN.md "In transit tray"): while the person is away, a file of ours they have not
     * taken stands in the tray with its caption, not in the log; theirs and one cancelled stay in the log, and while
     * they are online there is no tray.
     */
    @Test
    public void a_file_waiting_for_a_person_away_leaves_the_log_for_the_tray()
    {
        final String keyBefore = AirTranscript.personKey;
        final boolean onlineBefore = AirTranscript.personOnline;
        try
        {
            AirTranscript.personKey = PERSON;
            AirTranscript.personOnline = false;
            final Message photo = file(0, "photo.jpg");
            assertTrue(AirTranscript.isTrayRow(photo));
            assertTrue("its caption", AirTranscript.isTrayRow(text(400, "Dunes at noon")));
            final Message theirs = file(0, "photo.jpg");
            theirs.direction = 0;
            assertFalse("a file of theirs", AirTranscript.isTrayRow(theirs));
            final Message cancelled = file(0, "photo.jpg");
            cancelled.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value;
            assertFalse("a file called off says Not sent in the log", AirTranscript.isTrayRow(cancelled));
            final Message taken = file(0, "photo.jpg");
            taken.ft_accepted = true;
            taken.state = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME.value;
            assertFalse("a file the person is taking", AirTranscript.isTrayRow(taken));
            AirTranscript.personOnline = true;
            assertFalse("no tray while the person is online", AirTranscript.isTrayRow(photo));
        }
        finally
        {
            AirTranscript.personKey = keyBefore;
            AirTranscript.personOnline = onlineBefore;
        }
    }

    // ---- rows ----

    private AirChatPanel.TrayItem entry(final Message... rows)
    {
        final List<AirRepository.TransitMessage> messages =
                AirRepository.directTransitMessages(context, Arrays.asList(rows));
        assertEquals(1, messages.size());
        return AirChatPanel.trayItemOf(context, WORDS, messages.get(0), T0 + 60_000);
    }

    /** The English words of the tray (values/strings.xml, strings_air_files.xml and strings_album.xml). */
    private static final AirChatPanel.TrayWords WORDS = english();

    private static AirChatPanel.TrayWords english()
    {
        final AirChatPanel.TrayWords words = new AirChatPanel.TrayWords();
        words.file = "%1$s, %2$s";
        words.voice = "Voice message";
        words.photo = "Photo";
        words.video = "Video";
        words.size = bytes -> bytes + " bytes";
        words.join = SpokenJoin.ENGLISH;
        words.album = new MediaAlbum.Words()
        {
            @Override
            public String photos(final int n)
            {
                return n + ((n == 1) ? " photo" : " photos");
            }

            @Override
            public String videos(final int n)
            {
                return n + ((n == 1) ? " video" : " videos");
            }

            @Override
            public String photosAndVideos(final String photos, final String videos)
            {
                return photos + ", " + videos;
            }

            @Override
            public String album(final String holds)
            {
                return "Album: " + holds;
            }
        };
        return words;
    }

    /** What Cancel takes of the one entry `rows` make, its rows read as they stand. */
    private AirChatPanel.TrayCancel cancelOf(final List<Message> rows)
    {
        return AirChatPanel.trayCancelOf(PERSON, rowsOf(entry(rows.toArray(new Message[0])), rows));
    }

    /** The rows of `entry` among `rows`, as cancelTrayItem reads them by id. */
    private static List<Message> rowsOf(final AirChatPanel.TrayItem entry, final List<Message> rows)
    {
        final List<Message> found = new ArrayList<>();
        for (final long id : entry.rows)
        {
            for (final Message m : rows)
            {
                if (m.id == id)
                {
                    found.add(m);
                }
            }
        }
        return found;
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private static List<Long> ids(final Message... rows)
    {
        return ids(Arrays.asList(rows));
    }

    private static List<Long> ids(final List<Message> rows)
    {
        final List<Long> ids = new ArrayList<>(rows.size());
        for (final Message m : rows)
        {
            ids.add(m.id);
        }
        return ids;
    }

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
