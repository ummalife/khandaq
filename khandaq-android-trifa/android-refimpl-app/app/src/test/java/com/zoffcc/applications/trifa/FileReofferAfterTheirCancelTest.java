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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_FT_DIRECTION.TRIFA_FT_DIRECTION_OUTGOING;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-18, 17.12.2026, the emulator walk 9): a file of ours goes, the person cancels it there while it comes,
 * then taps Download again; their ask (packet 164) is answered by the file sent again (docs/LARGE-FILES.md section
 * 10). The walk saw no answer and "did not send it again" on their side: 164 was never registered with toxcore here
 * (register_khandaq_lossless_pktids), which drops a custom packet nobody registered, so the ask never reached onAsked.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class FileReofferAfterTheirCancelTest
{
    private static final String PERSON = "C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1C1";
    private static final String FILE_ID = "A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A4A40118";
    private static final long FRIEND = 3L;
    private static final long FILE_NUMBER = 0L;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String JNI = "../../jni-c-toxcore/jni-c-toxcore.c";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma store;
    private Message ours;

    @Before
    public void ourFileGoes() throws Exception
    {
        store = new InMemoryOrma();
        TrifaToxService.orma = store;
        MainActivity.cache_fnum_pubkey.put(FRIEND, PERSON);
        MainActivity.cache_pubkey_fnum.put(PERSON, FRIEND);
        final File copy = folder.newFile("big.bin");
        Files.write(copy.toPath(), new byte[4096]);

        ours = new Message();
        ours.tox_friendpubkey = PERSON;
        ours.direction = 1;
        ours.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        ours.ft_id_anchor_hex = FILE_ID;
        ours.filename_fullpath = copy.getAbsolutePath();
        ours.state = TOX_FILE_CONTROL_RESUME.value;
        ours.ft_accepted = true;
        ours.ft_outgoing_started = true;
        ours.ft_outgoing_queued = false;
        ours.filedb_id = -1;
        ours.id = store.insertIntoMessage(ours);

        final Filetransfer going = new Filetransfer();
        going.tox_public_key_string = PERSON;
        going.direction = TRIFA_FT_DIRECTION_OUTGOING.value;
        going.kind = ToxVars.TOX_FILE_KIND.TOX_FILE_KIND_FTV2.value;
        going.file_number = FILE_NUMBER;
        going.state = TOX_FILE_CONTROL_RESUME.value;
        going.filesize = 4096;
        going.current_position = 1331;
        going.ft_accepted = true;
        going.ft_outgoing_started = true;
        going.message_id = ours.id;
        going.file_name = "big.bin";
        going.path_name = copy.getParent();
        final long goingId = store.insertIntoFiletransfer(going);
        store.updateMessage().idEq(ours.id).filetransfer_id(goingId).execute();
    }

    @After
    public void forgetIt()
    {
        MainActivity.cache_fnum_pubkey.remove(FRIEND);
        MainActivity.cache_pubkey_fnum.remove(PERSON);
        TrifaToxService.orma = null;
    }

    @Test
    public void their_cancel_then_their_ask_sends_it_again() throws Exception
    {
        // They cancel it there while it comes: our transfer gets their CANCEL.
        MainActivity.android_tox_callback_file_recv_control_cb_method(FRIEND, FILE_NUMBER,
                                                                      TOX_FILE_CONTROL_CANCEL.value);
        final Message cancelled = store.selectFromMessage().idEq(ours.id).get(0);
        assertEquals("our entry after their cancel", TOX_FILE_CONTROL_CANCEL.value, cancelled.state);
        assertFalse(cancelled.ft_outgoing_queued);

        // They tap Download again: their ask reaches us, toxcore hands packet 164 on...
        assertTrue("packet 164 is registered with toxcore", registered().contains(FileReoffer.PKT_REOFFER));
        // ... and it is answered: the file goes again under its id.
        assertNotNull("served", HelperFileReoffer.servedFile(PERSON, FILE_ID));
        final byte[] ask = FileReoffer.packet(FileResume.fileIdBytes(FILE_ID));
        try
        {
            HelperFileReoffer.onAsked(FRIEND, ask, ask.length);
        }
        catch (Throwable sendingNeedsToxcore)
        {
            // The offer itself needs toxcore, which a JVM has not; the file is queued to go before it.
        }
        final Message again = store.selectFromMessage().idEq(ours.id).get(0);
        assertTrue("our file queued to go again", again.ft_outgoing_queued);
        assertFalse(again.ft_outgoing_started);
    }

    /**
     * Every packet of a friend the app reads (android_tox_callback_friend_lossless_packet_cb_method) is registered
     * with toxcore, by the native lib or by register_khandaq_lossless_pktids: toxcore drops any custom packet that
     * nobody registered, without a word.
     */
    @Test
    public void every_packet_a_friend_sends_that_the_app_reads_reaches_it() throws Exception
    {
        final String main = read(JAVA + "MainActivity.java");
        final String reads = method(main, "static void android_tox_callback_friend_lossless_packet_cb_method(");
        final Set<Integer> read = new TreeSet<>();
        final Matcher constant = Pattern.compile("data\\[0\\] == \\(byte\\) ([A-Za-z_.]+)").matcher(reads);
        while (constant.find())
        {
            read.add(value(constant.group(1)));
        }
        assertTrue(read.toString(), read.size() >= 15);
        final Set<Integer> missing = new TreeSet<>(read);
        missing.removeAll(registered());
        assertEquals("read but never registered, so dropped by toxcore", new TreeSet<Integer>(), missing);
    }

    // ---- helpers ----

    /** The packet ids registered with toxcore: by the native lib by itself, and by the app at its start. */
    private static Set<Integer> registered() throws Exception
    {
        final Set<Integer> ids = new TreeSet<>();
        final Matcher nativeIds = Pattern.compile(
                "\\n\\s*tox_callback_friend_lossless_packet_per_pktid\\(tox_global, [a-z_]+, (\\d+)\\);").matcher(
                read(JNI));
        while (nativeIds.find())
        {
            ids.add(Integer.parseInt(nativeIds.group(1)));
        }
        assertTrue(ids.toString(), ids.contains(170) && ids.contains(176));
        final String register = method(read(JAVA + "MainActivity.java"),
                                       "private void register_khandaq_lossless_pktids()");
        final Matcher range = Pattern.compile("for \\(int pktid = (\\d+); pktid <= ([A-Za-z_.]+); pktid\\+\\+\\)")
                                     .matcher(register);
        assertTrue(range.find());
        for (int id = Integer.parseInt(range.group(1)); id <= value(range.group(2)); id++)
        {
            ids.add(id);
        }
        final Matcher one = Pattern.compile("tox_callback_friend_lossless_packet_per_pktid\\(([A-Za-z_.]+)\\)")
                                   .matcher(register);
        while (one.find())
        {
            if (!"pktid".equals(one.group(1)))
            {
                ids.add(value(one.group(1)));
            }
        }
        return ids;
    }

    /** The value of a packet id the source names: Class.FIELD, or CONTROL_PROXY_MESSAGE_TYPE's NAME.value. */
    private static int value(final String name) throws Exception
    {
        if (name.endsWith(".value"))
        {
            return TRIFAGlobals.CONTROL_PROXY_MESSAGE_TYPE.valueOf(name.substring(0, name.length() - 6)).value;
        }
        final int dot = name.lastIndexOf('.');
        final java.lang.reflect.Field field = Class.forName("com.zoffcc.applications.trifa." + name.substring(0, dot))
                                                   .getDeclaredField(name.substring(dot + 1));
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name) throws Exception
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new AssertionError("not found: " + name);
    }
}
