package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (QA 20.12.2026, after #1905): the race of a group photo (GroupOutgoingCopyShownTest) in a chat with a person.
 * A file sent is written preparing, at its copy's reserved place; a load of the log (the chat's return, onResume) may
 * read the row before the copy ends and show it after the end drew it again. The row it showed named the reserved
 * place and was still preparing: a photo under a media item's name stood blank (ENOENT), any file kept the bar of its
 * copy and its Cancel, until the row changed again. The end (queue_prepared_outgoing_file) keeps what it wrote
 * (OutgoingFilePreparation.SETTLED), and the list puts such a row right as it takes it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class DirectOutgoingCopyShownTest
{
    private static final String PERSON = "B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B5B50005";
    private static final String FOLDER = "/storage/emulated/0/Android/data/com.khandaq.messenger/files/outgoing/7c1e";
    private static final String PICKED = "IMG_20261216_lake.jpg";
    private static final String MEDIA_ITEM = "photo_5e6f7a8b.jpg";
    private static final String DOCUMENT = "contract_scan.pdf";
    private static final long BYTES = 263_118L;

    private Context context;
    private InMemoryOrma db;
    private MessageListFragment shownBefore;
    private Handler handlerBefore;

    @Before
    public void aChatOnScreen()
    {
        context = ApplicationProvider.getApplicationContext();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        shownBefore = MainActivity.message_list_fragment;
        handlerBefore = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        // The end draws the row again on a thread of its own when a chat is shown; the test draws it itself.
        MainActivity.message_list_fragment = null;
        OutgoingFilePreparation.SETTLED.clear();
    }

    @After
    public void putBack()
    {
        OutgoingFilePreparation.SETTLED.clear();
        MainActivity.message_list_fragment = shownBefore;
        MainActivity.main_handler_s = handlerBefore;
        TrifaToxService.orma = null;
    }

    /**
     * The load of the chat's return read the row preparing, the reader of the send handed it over meanwhile, the copy
     * ended under a media item's name and the row was drawn again from the database; then the load showed what it
     * had read.
     */
    @Test
    public void a_log_read_before_the_copy_ended_and_shown_after_it_shows_the_copy() throws Exception
    {
        final Message sent = fileAtSend(PICKED);
        final MessagelistAdapter list = new MessagelistAdapter(context, new ArrayList<>());
        final long readAfter = list.adds_so_far();
        final List<Message> log = new ArrayList<>(db.selectFromMessage().idEq(sent.id).toList());
        list.add_item(db.selectFromMessage().idEq(sent.id).toList().get(0));

        final File copy = new File(FOLDER, MEDIA_ITEM);
        assertTrue(end(sent.id, new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.DONE,
                                                                   BYTES - 2_048L, copy, true)));
        list.update_item(db.selectFromMessage().idEq(sent.id).toList().get(0));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(copy.getAbsolutePath(), list.getMessageAtPosition(0).filename_fullpath);

        list.add_list_clear(log, readAfter);

        final Message drawn = list.getMessageAtPosition(0);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertFalse(drawn.ft_outgoing_preparing);
        assertTrue(drawn.ft_outgoing_queued);
        assertTrue(drawn.text, drawn.text.startsWith(MEDIA_ITEM));
    }

    /** The reader of the send hands its row over after the end, before a load shows it: from the copy as well. */
    @Test
    public void a_row_read_at_send_and_handed_over_after_the_copy_ended_is_drawn_from_its_copy() throws Exception
    {
        final Message sent = fileAtSend(PICKED);
        final Message readAtSend = db.selectFromMessage().idEq(sent.id).toList().get(0);
        final MessagelistAdapter list = new MessagelistAdapter(context, new ArrayList<>());

        final File copy = new File(FOLDER, MEDIA_ITEM);
        assertTrue(end(sent.id, new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.DONE, BYTES, copy,
                                                                   true)));

        list.add_item(readAtSend);

        final Message drawn = list.getMessageAtPosition(0);
        assertEquals(copy.getAbsolutePath(), drawn.filename_fullpath);
        assertFalse(drawn.ft_outgoing_preparing);
    }

    /**
     * A file whose copy kept its name (a document): the log read before its end showed it preparing, with the bar of a
     * copy that no longer ran and its Cancel.
     */
    @Test
    public void a_file_that_kept_its_name_read_before_its_end_is_shown_queued() throws Exception
    {
        final Message sent = fileAtSend(DOCUMENT);
        final MessagelistAdapter list = new MessagelistAdapter(context, new ArrayList<>());
        final long readAfter = list.adds_so_far();
        final List<Message> log = new ArrayList<>(db.selectFromMessage().idEq(sent.id).toList());
        list.add_item(db.selectFromMessage().idEq(sent.id).toList().get(0));

        assertTrue(end(sent.id, new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.DONE, BYTES)));
        list.update_item(db.selectFromMessage().idEq(sent.id).toList().get(0));
        list.add_list_clear(log, readAfter);

        final Message drawn = list.getMessageAtPosition(0);
        assertFalse(drawn.ft_outgoing_preparing);
        assertTrue(drawn.ft_outgoing_queued);
        assertEquals(sent.filename_fullpath, drawn.filename_fullpath);
        assertEquals(DOCUMENT, drawn.text);
    }

    /** A row read since the end stays as it was read: the transfer that began since is not taken back. */
    @Test
    public void a_row_read_since_the_end_stays_as_read() throws Exception
    {
        final Message sent = fileAtSend(PICKED);
        final MessagelistAdapter list = new MessagelistAdapter(context, new ArrayList<>());
        assertTrue(end(sent.id, new OutgoingFilePreparation.Result(OutgoingFilePreparation.Outcome.DONE, BYTES,
                                                                   new File(FOLDER, MEDIA_ITEM), true)));
        final Message readSince = db.selectFromMessage().idEq(sent.id).toList().get(0);
        readSince.ft_outgoing_queued = false;
        readSince.ft_outgoing_started = true;
        list.add_item(readSince);
        assertTrue(list.getMessageAtPosition(0).ft_outgoing_started);
        assertFalse(list.getMessageAtPosition(0).ft_outgoing_queued);
    }

    /** The end of the copy of the row read now, as end_prepared_outgoing_file asks for it once the copy is DONE. */
    private boolean end(final long id, final OutgoingFilePreparation.Result result) throws Exception
    {
        final Method queue = MessageListActivity.class.getDeclaredMethod(
                "queue_prepared_outgoing_file", Context.class, Message.class, OutgoingFilePreparation.Job.class,
                OutgoingFilePreparation.Result.class);
        queue.setAccessible(true);
        final Message m = db.selectFromMessage().idEq(id).toList().get(0);
        final boolean queued = (Boolean) queue.invoke(null, context, m, OutgoingFilePreparation.ACTIVE.begin(id, BYTES),
                                                      result);
        OutgoingFilePreparation.ACTIVE.end(id);
        return queued;
    }

    /** Our file's rows as prepare_outgoing_file writes them: preparing, at the copy's reserved place. */
    private Message fileAtSend(final String picked)
    {
        final Filetransfer f = new Filetransfer();
        f.tox_public_key_string = PERSON;
        f.direction = TRIFA_FT_DIRECTION_OUTGOING.value;
        f.file_number = -1;
        f.path_name = FOLDER;
        f.file_name = picked;
        f.filesize = BYTES;
        f.id = db.insertIntoFiletransfer(f);

        final Message m = new Message();
        m.tox_friendpubkey = PERSON;
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.filetransfer_id = f.id;
        m.filedb_id = -1;
        m.ft_outgoing_preparing = true;
        m.filename_fullpath = new File(FOLDER, picked).getAbsolutePath();
        m.sent_timestamp = 1_797_734_176_000L;
        m.text = picked;
        m.is_new = false;
        m.id = db.insertIntoMessage(m);
        return m;
    }
}
