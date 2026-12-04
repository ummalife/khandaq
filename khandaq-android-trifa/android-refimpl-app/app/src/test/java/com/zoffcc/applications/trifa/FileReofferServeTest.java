package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #106, task 14, docs/LARGE-FILES.md section 10): what the sender offers again when a person asks
 * for a file of ours (HelperFileReoffer.servedFile): only one it offered to that person, whose copy is still here as
 * it went, that it did not cancel itself (until it is sent again), to a person not blocked, and that does not go
 * already. A message deleted here has no row, so it is not offered either.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class FileReofferServeTest
{
    private static final String PERSON = "C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1";
    private static final String OTHER = "D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2D2";
    private static final String FILE_ID = "A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A40106";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma store;
    private Message video;
    private File copy;

    @Before
    public void aVideoOfOursThePersonCancelled() throws Exception
    {
        store = new InMemoryOrma();
        TrifaToxService.orma = store;
        copy = folder.newFile("video.mp4");
        Files.write(copy.toPath(), new byte[4096]);
        video = new Message();
        video.tox_friendpubkey = PERSON;
        video.direction = 1;
        video.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        video.ft_id_anchor_hex = FILE_ID;
        video.filename_fullpath = copy.getAbsolutePath();
        video.state = TOX_FILE_CONTROL_CANCEL.value;
        video.filetransfer_id = -1;
        video.filedb_id = -1;
        video.id = store.insertIntoMessage(video);
    }

    @After
    public void forgetIt()
    {
        AirBlockList.unblock(PERSON);
        TrifaToxService.orma = null;
    }

    @Test
    public void a_file_offered_to_that_person_and_still_here_is_offered_again()
    {
        final Message served = HelperFileReoffer.servedFile(PERSON, FILE_ID);
        assertNotNull(served);
        assertEquals(video.id, served.id);
        // Not to another person, and not a file of another id.
        assertNull(HelperFileReoffer.servedFile(OTHER, FILE_ID));
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID.replace("0106", "0107")));
    }

    @Test
    public void a_file_deleted_here_or_of_theirs_is_not_offered()
    {
        // Our message of it deleted here: its row is gone.
        store.deleteFromMessage().idEq(video.id).execute();
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        final Message theirs = new Message();
        theirs.tox_friendpubkey = PERSON;
        theirs.direction = 0;
        theirs.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        theirs.ft_id_anchor_hex = FILE_ID;
        theirs.filename_fullpath = copy.getAbsolutePath();
        store.insertIntoMessage(theirs);
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
    }

    @Test
    public void a_file_gone_or_changed_is_not_offered_again() throws Exception
    {
        // Its transfer's row says the size it went with: a copy of another length is not that file.
        final Filetransfer row = new Filetransfer();
        row.tox_public_key_string = PERSON;
        row.direction = 1;
        row.filesize = 4096;
        row.message_id = video.id;
        final long rowId = store.insertIntoFiletransfer(row);
        store.updateMessage().idEq(video.id).filetransfer_id(rowId).execute();
        assertNotNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        Files.write(copy.toPath(), new byte[5000]);
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        assertTrue(copy.delete());
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
    }

    @Test
    public void a_file_cancelled_here_is_not_offered_until_it_is_sent_again()
    {
        HelperFileReoffer.markSendStopped(video);
        assertTrue(HelperFileReoffer.isSendStopped(PERSON, FILE_ID));
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        // After a restart too: the mark is kept with the options.
        assertTrue(HelperFileReoffer.isSendStopped(PERSON.toLowerCase(java.util.Locale.ROOT), FILE_ID));
        HelperFileReoffer.clearSendStopped(video);
        assertFalse(HelperFileReoffer.isSendStopped(PERSON, FILE_ID));
        assertNotNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
    }

    @Test
    public void a_blocked_person_gets_nothing()
    {
        assertTrue(AirBlockList.block(PERSON, 1L));
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        assertTrue(AirBlockList.unblock(PERSON));
        assertNotNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
    }

    @Test
    public void a_file_that_goes_already_is_not_offered_twice()
    {
        store.updateMessage().idEq(video.id).ft_outgoing_queued(true).execute();
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
        store.updateMessage().idEq(video.id).ft_outgoing_queued(false).ft_outgoing_started(true)
             .state(TOX_FILE_CONTROL_RESUME.value).execute();
        assertNull(HelperFileReoffer.servedFile(PERSON, FILE_ID));
    }

    /**
     * The ask and its answer are where a file goes: the packet of the friend reaches onAsked, the friend online
     * sends what waits for them, Download again on a file of theirs that no transfer carries asks, the offer of it
     * ends the ask, our Cancel marks the file and our Send again clears the mark, and the entry of one no offer
     * answered reads as stopped.
     */
    @Test
    public void the_ask_and_its_answer_are_wired()
    {
        final String activity = bare(read(JAVA + "MainActivity.java"));
        assertTrue(activity.contains("elseif(data[0]==(byte)FileReoffer.PKT_REOFFER){"
                                     + "HelperFileReoffer.onAsked(friend_number,data,length);}"));
        assertTrue(activity.contains("HelperFileReoffer.onFriendOnline(f.tox_public_key_string);"));
        final String helper = read(JAVA + "HelperFiletransfer.java");
        final String retry = bare(method(helper, "static synchronized void retry_incoming_filetransfer("));
        assertTrue(retry.contains("HelperFileReoffer.ask(current);update_single_message_from_messge_id(current.id,true);"
                                  + "Log.i(TAG,\"retry_incoming_filetransfer:waitsforthenextoffermid=\""));
        assertTrue(bare(method(helper, "static synchronized boolean resume_incoming_offer("))
                           .contains("if(m==null){returnfalse;}HelperFileReoffer.offered(pubkey,id,m.id);"));
        final String cancel = bare(method(helper, "static void cancel_outgoing_filetransfer("));
        assertTrue(cancel.indexOf("HelperFileReoffer.markSendStopped(message);")
                   < cancel.indexOf("TOX_FILE_CONTROL_CANCEL.value);"));
        assertTrue(cancel.contains("HelperFileReoffer.markSendStopped(message);"));
        assertTrue(bare(method(helper, "static void retry_outgoing_filetransfer("))
                           .startsWith("staticvoidretry_outgoing_filetransfer(finalMessagemessage){if(message==null)"
                                       + "{return;}try{HelperFileReoffer.clearSendStopped(message);"));
        assertTrue(bare(method(helper, "static FileResume.Wait direct_file_wait("))
                           .contains("if(HelperFileReoffer.saysNotSentAgain(m.id)&&(f==null||f.file_number<0))"
                                     + "{returnFileResume.Wait.STOPPED;}"));
        assertTrue(bare(read(JAVA + "AirFileEntry.java"))
                           .contains("if(!outgoing&&HelperFileReoffer.saysNotSentAgain(m.id)){e.note=context.getString("
                                     + "R.string.air_file_not_sent_again_format,"));
    }

    /** The code without its whitespace and its lines of comment alone. */
    private static String bare(final String source)
    {
        return source.replaceAll("(?m)^\\s*//.*$", "").replaceAll("\\s+", "");
    }

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name, e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
