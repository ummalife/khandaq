package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 4.5 and section 5): the rows as the chat writes them. A file of ours to
 * a person sent right after a text of three messages stands after the last of them, whether its copy is made after its
 * row (a picked file) or before it (a voice message); the files of one Send stay a millisecond apart; a caption written
 * right after such a file stands right under it and waits for its offer (DirectCaptionHold, docs/MESSAGE-TIME-AND-
 * EDITS.md 2.4.4, rule 1); a file kept in Saved Messages right after a text of two notes stands after the last of
 * them. The rows of a text are written at the times DirectTextStamps.OUTGOING gives, as the send loop writes them, the
 * rows of a file by MessageListActivity.insert_outgoing_file_rows itself; toxcore is ReturnResendTest's stand-in.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class DirectFileFloorRowsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String SUNGLASSES = "\uD83D\uDD76";
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
    /** The app keeps the times of the texts to a person in memory: every case has a person of its own. */
    private static final AtomicInteger PEOPLE = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private Context context;
    private String outgoingBefore;
    private final List<Long> numbers = new ArrayList<>();

    @Before
    public void setUp() throws IOException
    {
        context = RuntimeEnvironment.getApplication();
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        outgoingBefore = MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR;
        MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = folder.newFolder("outgoing").getAbsolutePath() + "/";
        ReturnResendTest.Tox.reset();
    }

    @After
    public void tearDown()
    {
        for (final long number : numbers)
        {
            final String key = MainActivity.cache_fnum_pubkey.remove(number);
            if (key != null)
            {
                MainActivity.cache_pubkey_fnum.remove(key);
            }
        }
        TrifaToxService.orma = null;
        MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR = outgoingBefore;
        ReturnResendTest.Tox.reset();
    }

    @Test
    public void a_file_picked_right_after_a_text_of_three_messages_stands_after_the_last_of_them() throws Exception
    {
        final Person amal = person();
        final List<Message> text = textOf(amal, 3);
        final long last = text.get(2).sent_timestamp;
        final Message file = fileRows(amal, "photo_5e6f7a8b.jpg", true);
        assertTrue("the file stands after the last message of the text: " + file.sent_timestamp + " " + last,
                   file.sent_timestamp > last);
        assertTrue(file.sent_timestamp - last >= DirectTextStamps.MIN_GAP_MS);
    }

    @Test
    public void a_file_copied_before_its_row_right_after_a_text_stands_after_it_too() throws Exception
    {
        final Person amal = person();
        final long last = textOf(amal, 3).get(2).sent_timestamp;
        final Message note = fileRows(amal, "voice_note_20261225.ogg", false);
        assertTrue("the voice message stands after the last message of the text: " + note.sent_timestamp + " " + last,
                   note.sent_timestamp > last);
    }

    @Test
    public void the_files_of_a_send_right_after_a_text_stay_in_their_order_a_millisecond_apart() throws Exception
    {
        final Person amal = person();
        final long last = textOf(amal, 2).get(1).sent_timestamp;
        final Message a = fileRows(amal, "lake_1.jpg", true);
        final Message b = fileRows(amal, "lake_2.jpg", true);
        final Message c = fileRows(amal, "lake_3.jpg", true);
        assertTrue("the first file stands after the text: " + a.sent_timestamp + " " + last, a.sent_timestamp > last);
        assertEquals(a.sent_timestamp + 1L, b.sent_timestamp);
        assertEquals(b.sent_timestamp + 1L, c.sent_timestamp);
    }

    /**
     * The last message of the text is late in its second, so the file after it is in the next one, where a text
     * written after that message alone would go too: the caption goes after the file, not with it.
     */
    @Test
    public void a_caption_written_right_after_such_a_file_stands_under_it_and_waits_for_its_offer() throws Exception
    {
        final Person amal = person();
        final List<Message> text = lateTextOf(amal, 3);
        final Message clip = fileRows(amal, "clip_1a2b.mp4", true);
        final long at = DirectTextStamps.OUTGOING.firstSentTimestamp(amal.key, 1, System.currentTimeMillis());
        assertEquals("its caption waits for the offer of its file", -1,
                     DirectCaptionHold.writeIfFileWaits(amal.key, SUNGLASSES, whole(SUNGLASSES), at, false));
        // The log as the chat reads it: the text, the file, its caption.
        assertEquals(Arrays.asList(text.get(0).text, text.get(1).text, text.get(2).text, clip.text, SUNGLASSES),
                     texts(log(amal)));
    }

    /**
     * As before: with no text of ours to the person ahead of the clock, the file is dated by the clock, even right
     * after a file to another person dated past it; the copies keep it a millisecond after the entry before at most.
     */
    @Test
    public void a_file_to_a_person_with_no_text_ahead_is_dated_by_the_clock_right_after_one_to_another_past_it()
            throws Exception
    {
        final Person amal = person();
        textOf(amal, 3);
        fileRows(amal, "photo_5e6f7a8b.jpg", true);
        final Person personC = person();
        final long before = System.currentTimeMillis();
        final Message file = fileRows(personC, "contract_scan.pdf", true);
        final long after = System.currentTimeMillis();
        assertTrue("dated by the clock: " + before + " " + file.sent_timestamp + " " + after,
                   (file.sent_timestamp >= before) && (file.sent_timestamp <= after + 1L));
    }

    @Test
    public void a_file_kept_in_saved_messages_right_after_a_text_of_two_notes_stands_after_the_last_of_them()
            throws IOException
    {
        final StringBuilder words = new StringBuilder();
        while (words.length() < 6_000)
        {
            words.append("Notes from the lake, written at six. ");
        }
        final long before = System.currentTimeMillis();
        final Message note = row(FavoritesChatHelper.sendTextMessage(words.toString(), false));
        assertTrue("kept as two notes, a second apart", note.sent_timestamp >= before + 1_000L);
        final File photo = recorded("lake.jpg", 20_000);
        final long kept = FavoritesChatHelper.sendLocalOutgoingFile(context, photo.getParent(), photo.getName(),
                                                                    photo.length(), false);
        assertTrue("kept: " + kept, kept > 0L);
        assertTrue("the file stands after the last note: " + row(kept).sent_timestamp + " " + note.sent_timestamp,
                   row(kept).sent_timestamp > note.sent_timestamp);
        final long next = FavoritesChatHelper.sendTextMessage("The lake at six", false);
        // The log of Saved Messages as the chat reads it: the two notes, the file, the note kept after it.
        final List<Message> log = log(FavoritesChatHelper.CHAT_ID);
        assertEquals(Arrays.asList(kept, next),
                     Arrays.asList(log.get(log.size() - 2).id, log.get(log.size() - 1).id));
        assertEquals(4, log.size());
    }

    /** A file sent by its path through the storage framework, too large to copy first, is dated by the same rule. */
    @Test
    public void a_large_file_sent_by_its_path_is_dated_after_the_text_before_it_too()
    {
        final String add = bare(body(read(JAVA + "MessageListActivity.java"),
                                     "static long add_outgoing_file(Context c, long friendnum, String filepath, "
                                     + "String filename, Uri uri, long file_size_manual, boolean real_file_path, "
                                     + "boolean update_message_view, boolean use_file_size_manual, "
                                     + "final boolean startTransferImmediately)"));
        assertInOrder(add, "m.filename_fullpath=filepath;",
                      "m.sent_timestamp=DirectTextStamps.OUTGOING.fileSentTimestamp(m.tox_friendpubkey,"
                      + "System.currentTimeMillis());",
                      "m.storage_frame_work=true;", "longnew_msg_id=insert_into_message_db(m,update_message_view);");
        assertFalse(add.contains("m.sent_timestamp=System.currentTimeMillis();"));
    }

    // ---- helpers ----

    /** A person of one case: the friend number and the key the chat knows them by. */
    private static final class Person
    {
        final long number;
        final String key;

        Person(final long number, final String key)
        {
            this.number = number;
            this.key = key;
        }
    }

    private Person person()
    {
        final int n = PEOPLE.incrementAndGet();
        final long number = 700L + n;
        final String key = String.format(Locale.ROOT, "%064X", 0xA3A3A30000L + n);
        MainActivity.cache_fnum_pubkey.put(number, key);
        MainActivity.cache_pubkey_fnum.put(key, number);
        numbers.add(number);
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = key;
        friend.name = "Amal";
        db.insertIntoFriendList(friend);
        return new Person(number, key);
    }

    /** A text of ours to the person of {@code messages} messages, its rows written as the send loop writes them. */
    private List<Message> textOf(final Person person, final int messages)
    {
        return rowsOf(person, messages, DirectTextStamps.OUTGOING.firstSentTimestamp(person.key, messages,
                                                                                     System.currentTimeMillis()));
    }

    /**
     * As above, its first message at .950 of the second after the clock's: a text written while the clock was late in
     * its second. Its last message is told to DirectTextStamps as one written another way (sentAt).
     */
    private List<Message> lateTextOf(final Person person, final int messages)
    {
        final long first = (System.currentTimeMillis() / 1000L + 1L) * 1000L + 950L;
        final List<Message> rows = rowsOf(person, messages, first);
        DirectTextStamps.OUTGOING.sentAt(person.key, rows.get(messages - 1).sent_timestamp);
        return rows;
    }

    private List<Message> rowsOf(final Person person, final int messages, final long first)
    {
        final List<Message> rows = new ArrayList<>();
        for (int i = 0; i < messages; i++)
        {
            final Message m = new Message();
            m.tox_friendpubkey = person.key;
            m.direction = 1;
            m.TOX_MESSAGE_TYPE = 0;
            m.TRIFA_MESSAGE_TYPE = TEXT;
            m.read = false;
            m.is_new = false;
            m.text = "Message " + (i + 1) + " of the text";
            m.sent_timestamp = MessageSplitter.partSentTimestamp(first, i);
            m.rcvd_timestamp = 0L;
            m.msg_version = 0;
            m.message_id = 100L + i;
            m.resend_count = 1;
            m.sent_push = 0;
            m.msg_idv3_hash = "";
            m.msg_id_hash = "";
            m.raw_msgv2_bytes = "";
            m.id = db.insertIntoMessage(m);
            rows.add(m);
        }
        return rows;
    }

    /** The rows MessageListActivity.insert_outgoing_file_rows writes for a file of ours to the person; its row. */
    private Message fileRows(final Person person, final String name, final boolean preparing) throws Exception
    {
        final MessageListActivity.outgoing_file_wrapped ofw = new MessageListActivity.outgoing_file_wrapped();
        ofw.filepath_wrapped = folder.getRoot().getAbsolutePath();
        ofw.filename_wrapped = name;
        ofw.file_size_wrapped = 263_118L;
        final Method rows = MessageListActivity.class.getDeclaredMethod(
                "insert_outgoing_file_rows", Context.class, long.class, MessageListActivity.outgoing_file_wrapped.class,
                boolean.class, boolean.class);
        rows.setAccessible(true);
        final Message m;
        try
        {
            m = (Message) rows.invoke(null, context, person.number, ofw, false, preparing);
        }
        catch (InvocationTargetException e)
        {
            throw new AssertionError(e.getCause());
        }
        assertTrue("its row is written", m.id > 0L);
        return row(m.id);
    }

    /** Our rows to the person as the chat reads its log (MessageListFragment). */
    private List<Message> log(final Person person)
    {
        return log(person.key);
    }

    private List<Message> log(final String key)
    {
        return db.selectFromMessage().tox_friendpubkeyEq(key).orderBySent_timestampAsc()
                 .orderBySent_timestamp_msAsc().toList();
    }

    private Message row(final long id)
    {
        final List<Message> found = db.selectFromMessage().idEq(id).toList();
        assertEquals("row " + id, 1, found.size());
        return found.get(0);
    }

    private File recorded(final String name, final int bytes) throws IOException
    {
        final File file = new File(folder.newFolder("picked"), name);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            out.write(new byte[bytes]);
        }
        return file;
    }

    /** A text that goes as one message: one part, all of it. */
    private static List<int[]> whole(final String text)
    {
        return Collections.singletonList(new int[]{0, text.length()});
    }

    private static List<String> texts(final List<Message> rows)
    {
        final List<String> texts = new ArrayList<>();
        for (final Message m : rows)
        {
            texts.add(m.text);
        }
        return texts;
    }
}
