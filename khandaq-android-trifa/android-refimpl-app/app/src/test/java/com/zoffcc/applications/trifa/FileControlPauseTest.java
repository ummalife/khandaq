package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.List;

import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (task 14): a person's Pause of a file (toxcore's file control callback, MainActivity) reaches only the
 * transfer it names and that transfer's message, as Resume does.
 *
 * Pause looked the transfer up by its file number alone, without asking for ours first, and went on with -1 when no
 * row had that number. The message of transfer -1 is the newest of the person's messages that has no transfer: a file
 * that came or went whole (its transfer row is deleted then, HelperFiletransfer) or a text. That message was set to
 * PAUSE, so a finished file showed as paused. The callback runs as toxcore calls it, its database in memory.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class FileControlPauseTest
{
    private static final long FRIEND = 9L;
    private static final String KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final long FILE_NUMBER = 3L;

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        MainActivity.cache_fnum_pubkey.put(FRIEND, KEY);
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
        MainActivity.cache_fnum_pubkey.remove(FRIEND);
    }

    @Test
    public void a_pause_of_a_file_nobody_knows_changes_no_message_and_no_transfer()
    {
        // A file that came whole, its transfer row gone, and a text after it: neither has a transfer.
        final long file = message(-1L, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value, TOX_FILE_CONTROL_CANCEL.value);
        final long text = message(-1L, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0);
        // A transfer of another person with the same number is not theirs.
        transfer("6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F6F",
                 TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING.value, TOX_FILE_CONTROL_RESUME.value);

        MainActivity.android_tox_callback_file_recv_control_cb_method(FRIEND, FILE_NUMBER,
                                                                      TOX_FILE_CONTROL_PAUSE.value);

        assertEquals(TOX_FILE_CONTROL_CANCEL.value, stateOfMessage(file));
        assertEquals(0, stateOfMessage(text));
        final List<Filetransfer> transfers = db.transfers.all();
        assertEquals(1, transfers.size());
        assertEquals(TOX_FILE_CONTROL_RESUME.value, transfers.get(0).state);
    }

    @Test
    public void a_pause_of_our_file_pauses_ours_before_theirs_of_the_same_number()
    {
        final long ours = transfer(KEY, TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING.value,
                                   TOX_FILE_CONTROL_RESUME.value);
        final long theirs = transfer(KEY, TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_INCOMING.value,
                                     TOX_FILE_CONTROL_RESUME.value);
        final long oursMessage = message(ours, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value,
                                         TOX_FILE_CONTROL_RESUME.value);
        final long theirsMessage = message(theirs, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value,
                                           TOX_FILE_CONTROL_RESUME.value);

        MainActivity.android_tox_callback_file_recv_control_cb_method(FRIEND, FILE_NUMBER,
                                                                      TOX_FILE_CONTROL_PAUSE.value);

        assertEquals(TOX_FILE_CONTROL_PAUSE.value, stateOfTransfer(ours));
        assertEquals(TOX_FILE_CONTROL_PAUSE.value, stateOfMessage(oursMessage));
        assertEquals(TOX_FILE_CONTROL_RESUME.value, stateOfTransfer(theirs));
        assertEquals(TOX_FILE_CONTROL_RESUME.value, stateOfMessage(theirsMessage));
    }

    @Test
    public void a_pause_of_their_file_pauses_it()
    {
        final long theirs = transfer(KEY, TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_INCOMING.value,
                                     TOX_FILE_CONTROL_RESUME.value);
        final long theirsMessage = message(theirs, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value,
                                           TOX_FILE_CONTROL_RESUME.value);
        final long text = message(-1L, TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value, 0);

        MainActivity.android_tox_callback_file_recv_control_cb_method(FRIEND, FILE_NUMBER,
                                                                      TOX_FILE_CONTROL_PAUSE.value);

        assertEquals(TOX_FILE_CONTROL_PAUSE.value, stateOfTransfer(theirs));
        assertEquals(TOX_FILE_CONTROL_PAUSE.value, stateOfMessage(theirsMessage));
        assertEquals(0, stateOfMessage(text));
    }

    private long transfer(final String key, final int direction, final int state)
    {
        final Filetransfer ft = new Filetransfer();
        ft.tox_public_key_string = key;
        ft.direction = direction;
        ft.file_number = FILE_NUMBER;
        ft.state = state;
        ft.filesize = 1000L;
        return db.insertIntoFiletransfer(ft);
    }

    private long message(final long transferId, final int type, final int state)
    {
        final Message m = new Message();
        m.tox_friendpubkey = KEY;
        m.filetransfer_id = transferId;
        m.TRIFA_MESSAGE_TYPE = type;
        m.state = state;
        m.text = "row";
        return db.insertIntoMessage(m);
    }

    private int stateOfMessage(final long id)
    {
        for (final Message m : db.messages.all())
        {
            if (m.id == id)
            {
                return m.state;
            }
        }
        throw new AssertionError("no message " + id);
    }

    private int stateOfTransfer(final long id)
    {
        for (final Filetransfer ft : db.transfers.all())
        {
            if (ft.id == id)
            {
                return ft.state;
            }
        }
        throw new AssertionError("no transfer " + id);
    }
}
