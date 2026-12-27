package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the caption of a file of ours goes right after the file's
 * offer, in the second it goes in, its row keeping its own sent time (DirectCaptionHold). It went once the copy of its
 * file was queued, and the person had it before the file whenever the offer came later; one stamped when it was written
 * came to them late and stood over the file. A cancelled file lets its caption go as a text; an album's caption never
 * waits. And a text of a person that comes again with another second is kept once, by its msgV3 hash.
 *
 * <p>The paths run as they are, their database in memory; toxcore is ReturnResendTest's stand-in: PersonD, and what it
 * took with the stamps it took it with.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class DirectCaptionHoldTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long PERSON_D = 5L;
    private static final String PERSON_D_KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final String SUNGLASSES = "\uD83D\uDD76";
    private static final String PLACE = "khandaq-location:41.0,29.0";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int PAUSE = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE.value;
    private static final int CANCEL = ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL.value;
    private static final int TEXT = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
    private static final int FILE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;

    private InMemoryOrma db;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;
    private long now;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appStarted = TrifaToxService.is_tox_started;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = UDP;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        TrifaToxService.is_tox_started = true;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
        now = System.currentTimeMillis();

        final FriendList personD = new FriendList();
        personD.tox_public_key_string = PERSON_D_KEY;
        personD.name = "Yucca";
        personD.TOX_CONNECTION = UDP;
        personD.TOX_CONNECTION_real = UDP;
        personD.TOX_CONNECTION_on_off = 1;
        personD.TOX_CONNECTION_on_off_real = 1;
        personD.msgv3_capability = 1;
        personD.capabilities = ToxVars.TOX_CAPABILITY_MSGV3;
        personD.is_relay = false;
        db.insertIntoFriendList(personD);
    }

    @After
    public void tearDown()
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.is_tox_started = appStarted;
        TrifaToxService.orma = null;
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        ReturnResendTest.Tox.reset();
    }

    @Test
    public void a_caption_waits_while_its_file_waits_and_goes_right_after_its_offer_in_the_second_it_goes()
            throws Exception
    {
        // The video waits behind another transfer to PersonD; its caption, a long one, and a text written later wait too.
        final long video = file("clip1.mp4", now - 60_000L);
        final long caption = waiting(SUNGLASSES, now - 59_600L);
        final long part = waiting("and the rest of it", now - 58_600L);
        final long later = waiting("See you at six", now - 30_000L);

        TrifaToxService.resend_unsent_text_messages();
        assertEquals("only the text that is no caption went", Collections.singletonList("See you at six"), sentTexts());
        assertEquals(-1L, row(caption).message_id);
        assertEquals(-1L, row(part).message_id);
        assertTrue(row(later).message_id >= 100L);

        offered(video);
        final long before = System.currentTimeMillis() / 1000L;
        // An offer is often made on the main thread: from there they go on the thread the words of a chat are written
        // on, never on the main one.
        final CountDownLatch busy = new CountDownLatch(1);
        DirectTextParts.SENDER.execute(() -> waitFor(busy));
        DirectCaptionHold.sendAfterOffer(row(video));
        assertEquals(Collections.singletonList("See you at six"), sentTexts());
        busy.countDown();
        drainSender();

        assertEquals(Arrays.asList("See you at six", SUNGLASSES, "and the rest of it"), sentTexts());
        final long stamp = ReturnResendTest.Tox.stamps().get(1);
        assertTrue("the caption went with the second it went in, not its row's", stamp >= before);
        assertNotEquals((now - 59_600L) / 1000L, stamp);
        assertEquals("its part a second after it", stamp + 1L, (long) ReturnResendTest.Tox.stamps().get(2));
        // Each row keeps its own time, the one the chat stands it by, under its video.
        assertEquals(now - 59_600L, row(caption).sent_timestamp);
        assertEquals(now - 58_600L, row(part).sent_timestamp);
        assertTrue(row(caption).message_id >= 100L);
        assertTrue(row(part).message_id >= 100L);
        assertEquals(64, row(caption).msg_idv3_hash.length());

        // Another offer of the video (a restart, Retry) sends nothing again.
        DirectCaptionHold.sendAfterOffer(row(video));
        drainSender();
        assertEquals(3, sentTexts().size());
    }

    @Test
    public void off_the_main_thread_a_caption_goes_before_the_offer_returns_and_the_resend_after_it_finds_it_gone()
            throws Exception
    {
        // PersonD comes back: Tox's thread offers the video that waited (on_friend_connection_available), then sends the
        // texts that wait (resend_unsent_text_messages). The thread the words of a chat are written on is busy.
        final long video = file("clip1.mp4", now - 60_000L);
        final long caption = waiting(SUNGLASSES, now - 59_600L);
        offered(video);
        final Message offer = row(video);
        final long before = System.currentTimeMillis() / 1000L;
        final CountDownLatch busy = new CountDownLatch(1);
        DirectTextParts.SENDER.execute(() -> waitFor(busy));
        final Thread tox = new Thread(() -> {
            DirectCaptionHold.sendAfterOffer(offer);
            TrifaToxService.resend_unsent_text_messages();
        });
        tox.start();
        tox.join(5_000L);
        busy.countDown();
        drainSender();

        assertEquals(Collections.singletonList(SUNGLASSES), sentTexts());
        assertTrue("it went with the second it went in, not its row's", ReturnResendTest.Tox.stamps().get(0) >= before);
        assertTrue(row(caption).message_id >= 100L);
    }

    @Test
    public void the_rows_after_a_file_that_go_with_its_offer_are_its_caption_and_the_parts_it_goes_on_in()
    {
        final Message video = fileRow("clip1.mp4", 10_000L);
        final Message caption = textRow(SUNGLASSES, 10_400L, -1L);
        final Message part = textRow("and the rest", 11_400L, -1L);
        final Message later = textRow("See you at six", 12_500L, -1L);
        assertEquals(Arrays.asList(caption, part), DirectCaptionHold.captionRowsAfter(rows(video, caption, part, later),
                                                                                       0));
        // 5 s after the file is in, a millisecond more is out: no caption, nothing waits.
        assertEquals(1, DirectCaptionHold.captionRowsAfter(rows(video, textRow("x", 15_000L, -1L)), 0).size());
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(video, textRow("x", 15_001L, -1L)), 0).isEmpty());
        // A caption that went (it has its number) is no row to send again, nor are the parts after it.
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(video, textRow("x", 10_400L, 7L), part), 0).isEmpty());
        // An album's caption goes by its tag; the line of a forwarded file by its own.
        final Message album = textRow("x", 10_400L, -1L);
        album.msg_idv3_hash = MediaAlbum.makeTag("0123456789abcdef", -1, 3, 0, true, new byte[16]);
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(video, album), 0).isEmpty());
        // A location is no caption; a row of another kind before it neither.
        final Message location = textRow(PLACE, 10_400L, -1L);
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(video, location), 0).isEmpty());
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(caption, part), 0).isEmpty());
        // The caption of the last of two files is the second one's.
        assertTrue(DirectCaptionHold.captionRowsAfter(rows(video, fileRow("b.jpg", 10_200L), caption), 0).isEmpty());
        assertEquals(1, DirectCaptionHold.captionRowsAfter(rows(video, fileRow("b.jpg", 10_200L), caption), 1).size());
        // A part is a second after the one before it, to the millisecond.
        assertEquals(1, DirectCaptionHold.captionRowsAfter(rows(video, caption, textRow("y", 11_401L, -1L)), 0).size());
    }

    @Test
    public void a_file_waits_for_its_offer_until_it_is_offered_or_cancelled()
    {
        final Message video = fileRow("clip1.mp4", 10_000L);
        assertTrue(DirectCaptionHold.waitsForOffer(video));
        video.ft_outgoing_started = true;
        assertFalse(DirectCaptionHold.waitsForOffer(video));
        video.ft_outgoing_started = false;
        video.state = CANCEL;
        assertFalse(DirectCaptionHold.waitsForOffer(video));
        final Message theirs = fileRow("clip1.mp4", 10_000L);
        theirs.direction = 0;
        assertFalse(DirectCaptionHold.waitsForOffer(theirs));
        assertFalse(DirectCaptionHold.waitsForOffer(textRow("x", 10_000L, -1L)));
        assertFalse(DirectCaptionHold.waitsForOffer(null));
    }

    @Test
    public void a_cancelled_file_lets_its_caption_go_as_a_text_and_an_offered_one_keeps_none()
    {
        final long video = file("clip1.mp4", now - 60_000L);
        final long caption = waiting(SUNGLASSES, now - 59_600L);
        TrifaToxService.resend_unsent_text_messages();
        assertTrue(sentTexts().isEmpty());

        db.updateMessage().idEq(video).state(CANCEL).execute();
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(Collections.singletonList(SUNGLASSES), sentTexts());
        // It goes as any text that waited: with its row's second.
        assertEquals((now - 59_600L) / 1000L, (long) ReturnResendTest.Tox.stamps().get(0));
        assertTrue(row(caption).message_id >= 100L);

        final long photo = file("north-exit.jpg", now - 20_000L);
        offered(photo);
        waiting("The north exit", now - 19_000L);
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(Arrays.asList(SUNGLASSES, "The north exit"), sentTexts());
    }

    @Test
    public void words_written_as_the_caption_of_a_file_still_to_be_offered_wait_for_it_and_others_go_now()
    {
        final long video = file("clip1.mp4", now - 1_000L);
        assertEquals(-1, DirectCaptionHold.writeIfFileWaits(PERSON_D_KEY, SUNGLASSES, whole(SUNGLASSES), now, false));
        assertTrue("nothing went before the video", sentTexts().isEmpty());
        final Message written = last();
        assertEquals(SUNGLASSES, written.text);
        assertEquals(-1L, written.message_id);
        assertEquals(now, written.sent_timestamp);
        assertEquals(TEXT, written.TRIFA_MESSAGE_TYPE);

        // Its parts wait with it, a second apart.
        final String twoParts = "first half" + "second half";
        final List<int[]> two = Arrays.asList(new int[]{0, 10}, new int[]{10, twoParts.length()});
        final long video2 = file("clip2.mp4", now + 10_000L);
        assertEquals(-1, DirectCaptionHold.writeIfFileWaits(PERSON_D_KEY, twoParts, two, now + 10_300L, false));
        assertEquals(Arrays.asList("first half", "second half"), texts(rowsAfter(video2)));
        assertTrue(sentTexts().isEmpty());

        // Words more than 5 s after a file that waits go now, and so does a location; words after an offered file too.
        file("clip3.mp4", now + 20_000L);
        assertEquals(DirectCaptionHold.GOES_NOW,
                     DirectCaptionHold.writeIfFileWaits(PERSON_D_KEY, "later", whole("later"), now + 25_001L, false));
        assertEquals(DirectCaptionHold.GOES_NOW,
                     DirectCaptionHold.writeIfFileWaits(PERSON_D_KEY, PLACE, whole(PLACE), now + 20_500L, false));
        offered(file("clip4.mp4", now + 30_000L));
        assertEquals(DirectCaptionHold.GOES_NOW,
                     DirectCaptionHold.writeIfFileWaits(PERSON_D_KEY, "now", whole("now"), now + 30_500L, false));
        assertEquals(3, rowsAfter(video).size());
    }

    @Test
    public void the_send_paths_ask_the_hold_where_they_should() throws IOException
    {
        final String offer = method(read(JAVA + "HelperFiletransfer.java"), "static void start_outgoing_ft(Message m)");
        final int reply = offer.indexOf("HelperFileReply.sendForOfferedFile(friendNum, m, file_id_buffer_hex);");
        assertTrue("the offer sends the reply of the file", reply > 0);
        assertTrue("and its caption right after it",
                   offer.indexOf("DirectCaptionHold.sendAfterOffer(m);", reply) > reply);
        final String compose = method(read(JAVA + "MessageListActivity.java"),
                                      "final String fullText, final String captionId)");
        final int hold = compose.indexOf("DirectCaptionHold.writeIfFileWaits(");
        assertTrue("a text asks whether its file waits", hold > 0);
        assertTrue("before it goes", compose.indexOf("send_text_part(", hold) > hold);
        final String resend = method(read(JAVA + "TrifaToxService.java"), "static void resend_unsent_text_messages()");
        final int waiting = resend.indexOf("DirectCaptionHold.waitingRows(unsent)");
        assertTrue("the texts that wait ask which wait for their file", waiting > 0);
        assertTrue("and pass them by",
                   resend.indexOf("if (waiting_for_file.contains(m_unsent.id))", waiting) > waiting);
    }

    @Test
    public void a_text_of_theirs_that_comes_again_with_another_second_is_kept_once_by_its_hash()
    {
        final byte[] hash = new byte[32];
        Arrays.fill(hash, (byte) 0x5A);
        final long second = now / 1000L - 3L;
        HelperGeneric.receive_incoming_message(0, 0, PERSON_D, SUNGLASSES, null, 0, null, hash, second);
        // Sent again by a delivery watchdog or a re-arm of their phone, with their row's second, or the one it went in.
        HelperGeneric.receive_incoming_message(0, 0, PERSON_D, SUNGLASSES, null, 0, null, hash, second + 7L);
        HelperGeneric.receive_incoming_message(0, 0, PERSON_D, SUNGLASSES, null, 0, null, hash, second - 60L);

        final List<Message> theirs = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if (m.direction == 0)
            {
                theirs.add(m);
            }
        }
        assertEquals("one row", 1, theirs.size());
        assertEquals(SUNGLASSES, theirs.get(0).text);
        assertEquals(second * 1000L, theirs.get(0).sent_timestamp);
        assertEquals(HelperGeneric.bytesToHex(hash, 0, hash.length), theirs.get(0).msg_idv3_hash);
    }

    // ---- helpers ----

    /** Our file to PersonD as the chat writes it once its copy is queued: not offered yet. */
    private long file(final String name, final long sentMs)
    {
        return db.insertIntoMessage(fileRow(name, sentMs));
    }

    private static Message fileRow(final String name, final long sentMs)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON_D_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = FILE;
        m.state = PAUSE;
        m.ft_accepted = false;
        m.ft_outgoing_started = false;
        m.ft_outgoing_queued = true;
        m.ft_outgoing_preparing = false;
        m.filedb_id = -1;
        m.filetransfer_id = -1;
        m.filename_fullpath = "/data/" + name;
        m.text = name;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.read = false;
        m.is_new = false;
        m.message_id = -1L;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return m;
    }

    /** Our text to PersonD that has not gone: no number, no hash. */
    private long waiting(final String text, final long sentMs)
    {
        return db.insertIntoMessage(textRow(text, sentMs, -1L));
    }

    private static Message textRow(final String text, final long sentMs, final long messageId)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON_D_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TEXT;
        m.read = false;
        m.is_new = false;
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.msg_version = 0;
        m.message_id = messageId;
        m.resend_count = 0;
        m.sent_push = 0;
        m.msg_idv3_hash = "";
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return m;
    }

    /** As HelperFiletransfer.start_outgoing_ft marks a file toxcore took the offer of. */
    private void offered(final long id)
    {
        db.updateMessage().idEq(id).ft_outgoing_started(true).ft_outgoing_queued(false).execute();
    }

    /** Waits until DirectTextParts.SENDER did what it was given before: one thread, in order. */
    private static void drainSender() throws Exception
    {
        DirectTextParts.SENDER.submit(() -> {
        }).get(5, TimeUnit.SECONDS);
    }

    private static void waitFor(final CountDownLatch latch)
    {
        try
        {
            latch.await(5, TimeUnit.SECONDS);
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
        }
    }

    /** A text that goes as one message: one part, all of it. */
    private static List<int[]> whole(final String text)
    {
        return Collections.singletonList(new int[]{0, text.length()});
    }

    private static List<Message> rows(final Message... rows)
    {
        return new ArrayList<>(Arrays.asList(rows));
    }

    private static List<String> sentTexts()
    {
        final List<String> texts = new ArrayList<>();
        for (final String text : ReturnResendTest.Tox.texts())
        {
            // A receipt of ours (a high level ACK) is no text that went.
            if (!text.startsWith("_"))
            {
                texts.add(text);
            }
        }
        return texts;
    }

    private Message row(final long id)
    {
        for (final Message m : db.messages.all())
        {
            if (m.id == id)
            {
                return m;
            }
        }
        throw new AssertionError("no message " + id);
    }

    private Message last()
    {
        final List<Message> all = db.messages.all();
        return all.get(all.size() - 1);
    }

    /** Our texts written after the row {@code id}, in the order they were written. */
    private List<Message> rowsAfter(final long id)
    {
        final List<Message> after = new ArrayList<>();
        for (final Message m : db.messages.all())
        {
            if ((m.id > id) && (m.direction == 1) && (m.TRIFA_MESSAGE_TYPE == TEXT))
            {
                after.add(m);
            }
        }
        return after;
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

    /** The text of the method that starts with signature, up to its closing brace at class level. */
    private static String method(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start >= 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new IOException(name);
    }
}
