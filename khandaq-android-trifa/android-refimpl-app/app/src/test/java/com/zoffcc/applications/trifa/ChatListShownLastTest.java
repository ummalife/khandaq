package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;
import com.zoffcc.applications.trifa.AirModel.PreviewMedia;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (inbox #285, docs/CHATLIST-LINE.md rule 8): the row of a chat with a person shows what the conversation shows
 * last, in its order (DirectTextPlace: a person's text that came late stands at the second it says, one that came live
 * where it came), and keeps its place in the list by when its chat last had something (AirRepository.directLast).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ChatListShownLastTest
{
    /** A whole second, 2026-11-18, in milliseconds. */
    private static final long T0 = 1_795_000_000_000L;
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24L * 60L * MINUTE;
    private static final String A = key("A1");

    private Context context;
    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        context = ChatListLineTest.appWords();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    /**
     * A person's text in three parts, the second of which came 30 days after the second it says; then our text, a
     * text of theirs, and our video that did not go. The conversation shows the part among the others and the video
     * last: so does the line, with the glyph and the word of a video and the video's time, by the same two reads.
     */
    @Test
    public void a_part_that_came_late_leaves_the_line_to_what_the_chat_shows_last()
    {
        final Message video = aPartThatCameLateThenOurVideo();
        final List<Message> near = new ArrayList<>();
        db.messageReads.clear();
        final Message last = AirRepository.lastDirectMessage(A, near);
        assertEquals(db.messageReads.toString(), 2, db.messageReads.size());
        assertEquals("the video the conversation shows last", video.id, last.id);
        final ChatListMediaLine.Line line =
                ChatListMediaLine.direct(context, AirRepository.lineLog(A, last, near), last);
        assertEquals(video.id, MediaAlbumUi.idOf(line.of));
        assertEquals(PreviewMedia.VIDEO, line.preview.media);
        assertEquals(context.getString(R.string.media_label_video), line.preview.text);
        assertEquals("the video's time", video.sent_timestamp, AirRepository.shownMs(last));
    }

    /**
     * The same chat keeps its place in the list by the part that came last: its line shows the video, and the chat
     * stands where that part put it.
     */
    @Test
    public void the_chat_keeps_its_place_by_what_came_last()
    {
        final Message video = aPartThatCameLateThenOurVideo();
        final AirRepository.DirectLast row = AirRepository.directLast(A, new ArrayList<>());
        assertEquals(video.id, row.shown.id);
        assertEquals("when the part came", T0 + 30L * DAY, row.activityMs);
    }

    /**
     * Our text, written after a text of a person whose clock runs an hour ahead of ours: the conversation stands their
     * text where it came and ours after it, and the line shows ours.
     */
    @Test
    public void our_text_after_a_text_whose_clock_runs_ahead_is_the_last()
    {
        final Message theirs = cameLive(personText(1L, T0 + 60L * MINUTE, "See you at four"), T0 + 200L);
        db.insertIntoMessage(theirs);
        final Message ours = ourText(2L, T0 + 5L * MINUTE, "At four then", 0L);
        db.insertIntoMessage(ours);
        final Message last = AirRepository.lastDirectMessage(A, new ArrayList<>());
        assertEquals(ours.id, last.id);
        assertEquals(ours.sent_timestamp, AirRepository.shownMs(last));
    }

    /**
     * A person's text that came on a link that had stood, from a clock a minute behind ours, after our text: the
     * conversation stands it where it came, after ours, and the line shows it, the chat's place by when it came.
     */
    @Test
    public void a_text_that_stands_where_it_came_after_everything_is_the_last()
    {
        final Message ours = ourText(1L, T0, "Are you there?", T0 + 1_500L);
        ours.read = true;
        db.insertIntoMessage(ours);
        final Message theirs = cameLive(personText(2L, T0 - MINUTE, "Yes, here"), T0 + 10_000L);
        db.insertIntoMessage(theirs);
        final AirRepository.DirectLast row = AirRepository.directLast(A, new ArrayList<>());
        assertEquals(theirs.id, row.shown.id);
        assertEquals(T0 + 10_000L, row.activityMs);
    }

    /** Saved Messages, as FavoritesChatHelper writes them: the line shows the newest, the place by its time. */
    @Test
    public void saved_messages_show_their_newest()
    {
        for (long id = 1L; id <= 3L; id++)
        {
            final long now = T0 + id * MINUTE;
            final Message m = ourText(id, now, "Note " + id, now / 1000L);
            m.tox_friendpubkey = FavoritesChatHelper.CHAT_ID;
            m.sent_timestamp_ms = now;
            m.rcvd_timestamp_ms = now;
            m.read = true;
            db.insertIntoMessage(m);
        }
        final AirRepository.DirectLast row = AirRepository.directLast(FavoritesChatHelper.CHAT_ID, new ArrayList<>());
        assertEquals(3L, row.shown.id);
        assertEquals(T0 + 3L * MINUTE, row.activityMs);
    }

    /**
     * The rows of the case of inbox #285: a person's text in three parts, the second of which came 30 days after the
     * second it says, the others live; our text with its receipt; a text of theirs that came live; our video, 3 days
     * later, that did not go. Returns the video.
     */
    private Message aPartThatCameLateThenOurVideo()
    {
        db.insertIntoMessage(cameLive(personText(1L, T0, "The first part of a long text"), T0 + 400L));
        final Message late = personText(2L, T0 + 1_000L, "Its second part");
        late.rcvd_timestamp = T0 + 30L * DAY;
        db.insertIntoMessage(late);
        db.insertIntoMessage(cameLive(personText(3L, T0 + 2_000L, "Its third part"), T0 + 2_300L));
        final Message ours = ourText(4L, T0 + 95L * MINUTE, "Got it", 0L);
        ours.rcvd_timestamp = ours.sent_timestamp + 1_500L;
        ours.read = true;
        db.insertIntoMessage(ours);
        db.insertIntoMessage(cameLive(personText(5L, T0 + 370L * MINUTE, "Thanks"), T0 + 370L * MINUTE + 300L));
        final Message video = ourText(6L, T0 + 3L * DAY + 600L * MINUTE, "clip6.mp4", 0L);
        video.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        video.state = TOX_FILE_CONTROL_CANCEL.value;
        video.filedb_id = -1L;
        video.filetransfer_id = -1L;
        video.filename_fullpath = "content://khandaq/6/clip6.mp4";
        db.insertIntoMessage(video);
        return video;
    }

    /** A person's text that says it was sent at sentMs (a whole second), stored as it came: rcvd_timestamp then. */
    private static Message personText(final long id, final long sentMs, final String words)
    {
        final Message m = new Message();
        m.id = id;
        m.tox_friendpubkey = A;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs;
        m.text = words;
        return m;
    }

    /** m, come at cameMs and marked to stand where it came, as DirectTextPlace marks a text that came live. */
    private static Message cameLive(final Message m, final long cameMs)
    {
        m.rcvd_timestamp = cameMs;
        m.rcvd_timestamp_ms = cameMs;
        return m;
    }

    /** Our text sent at sentMs, with its receipt at receiptMs, 0 for none yet. */
    private static Message ourText(final long id, final long sentMs, final String words, final long receiptMs)
    {
        final Message m = personText(id, sentMs, words);
        m.direction = 1;
        m.rcvd_timestamp = receiptMs;
        return m;
    }

    private static String key(final String pair)
    {
        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            key.append(pair);
        }
        return key.toString();
    }
}
