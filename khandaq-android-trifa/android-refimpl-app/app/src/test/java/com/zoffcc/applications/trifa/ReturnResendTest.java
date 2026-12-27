package com.zoffcc.applications.trifa;

import android.os.Handler;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (fix/android-refused-resend, 20.12.2026): a person who comes back gets each text of ours without a receipt
 * once more, by itself, as on iOS and the desktop. The re-arm of a return zeroed send_retries and left resend_count,
 * which the watchdog reads below MAX_TEXTMSG_RESEND_COUNT_OLDMSG_VERSION: a text that had reached it lost its "Not
 * sent", showed one check under "they go on their own" and never went again (the two emulators of 20.12, three of
 * seven texts). And the 30 s pass of resend_v3_messages spent an attempt of each text between two ticks.
 *
 * <p>Now a return gives one pass on the next ticks, never on the main thread, by index_transit_on_Message: each text
 * goes once, oldest first, under its msgV3 hash and time, as the first attempt of a new budget of MAX_SEND_RETRIES;
 * the ticks do the rest, one attempt a tick. A return while a pass is not over keeps it; one within RETURN_PASS_MS of
 * the last return that began or kept a pass gives none. A mark changes only once its text went. A text without a
 * msgV3 hash, which goes anew, keeps the three resends of its life. A resend toxcore refused says "Not sent", as on
 * iOS. The paths run as they are, their database in memory; toxcore is {@link Tox}: PersonD, and what it took.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {ReturnResendTest.Tox.class})
public class ReturnResendTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final long PERSON_D = 5L;
    private static final String PERSON_D_KEY = "5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E";
    private static final String HASH_A = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1";
    private static final String HASH_B = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2";
    private static final String HASH_C = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3";
    private static final String SMILE = "\uD83D\uDE42";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;

    private InMemoryOrma db;
    private ExecutorService service;
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);
    private java.util.function.LongSupplier appClock;
    private int appSelfConnection;
    private boolean appStarted;
    private boolean appInternet;
    private long now;
    private long nextMessageId = 41L;

    @Before
    public void setUp() throws Exception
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
        Tox.reset();
        forgetReturns();
        appClock = MessageDeliveryWatchdog.return_clock;
        MessageDeliveryWatchdog.return_clock = clock::get;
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
        // The ticks run on the service's thread, as TrifaToxService's loop runs them; the ticks of other tests saw
        // our node as they left it.
        service = Executors.newSingleThreadExecutor();
        tick();
    }

    @After
    public void tearDown() throws Exception
    {
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        tick();
        service.shutdownNow();
        TrifaToxService.is_tox_started = appStarted;
        TrifaToxService.orma = null;
        MessageDeliveryWatchdog.return_clock = appClock;
        forgetReturns();
        ConnectionHealthMonitor.noteFriendOffline(PERSON_D);
        MainActivity.cache_pubkey_fnum.clear();
        MainActivity.cache_fnum_pubkey.clear();
        Tox.reset();
    }

    @Test
    public void a_refused_text_goes_by_itself_on_the_first_tick_after_he_comes_back_under_its_hash_and_time()
            throws Exception
    {
        // It went as his link dropped: three attempts with no receipt, its "Not sent".
        final long sent = now - 60_000L;
        final long id = keep("See you at six", HASH_A, sent, 3, 4);
        leaves();
        assertTrue(failed(id));

        comesBack();
        // Nothing went yet: its mark stays.
        assertTrue(failed(id));

        tick();
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(0));
        assertEquals(sent / 1000L, (long) Tox.stamps().get(0));
        assertFalse(failed(id));
        // The first attempt of the budget this return gives.
        assertEquals(1, row(id).send_retries);
        assertEquals(2, row(id).resend_count);
        assertTrue(row(id).message_id >= 100L);
    }

    @Test
    public void a_text_whose_last_resend_toxcore_refused_goes_too_and_one_that_waits_for_its_first_send_does_not()
            throws Exception
    {
        // Its third attempt went as his link dropped: toxcore refused it, and its number is the error. The ticks take
        // only texts with a number.
        final Message cut = message("See you at six", HASH_A, now - 60_000L, -3L);
        cut.send_retries = 3;
        cut.resend_count = 4;
        final long refused = db.insertIntoMessage(cut);
        // Typed while he was away: no number, no hash. TrifaToxService.resend_unsent_text_messages sends it.
        final Message typed = message("On my way", "", now - 30_000L, -1L);
        typed.resend_count = 0;
        final long waiting = db.insertIntoMessage(typed);
        leaves();
        comesBack();
        tick();
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(0));
        assertTrue(row(refused).message_id >= 100L);
        assertEquals(1, row(refused).send_retries);
        assertEquals(2, row(refused).resend_count);
        assertEquals(-1L, row(waiting).message_id);
        assertEquals(0, row(waiting).resend_count);
    }

    @Test
    public void a_reply_with_a_quote_spends_one_attempt_a_tick_whatever_the_other_passes_do() throws Exception
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 3L;
        meta.senderPubkeyTail = MessageReplyHelper.pubkeyTail(PERSON_D_KEY);
        meta.senderName = "Yucca";
        meta.previewText = "Still on for six?";
        meta.sortTimestampMs = now - 120_000L;
        final String reply = MessageReplyHelper.encode(meta, "Yes, at six");
        final long id = keep(reply, HASH_A, now - 30_000L, 0, 1);
        // A text that went two seconds ago: its receipt is not due yet (ids 5 and 6 of 20.12 had spent one already
        // on their first tick).
        final long fresh = keep("See you at six", HASH_B, now - 2_000L, 0, 1);

        tick();
        assertEquals(2, row(id).resend_count);
        assertEquals(1, row(id).send_retries);
        // The service's other passes between two ticks (TrifaToxService.send_or_resend_pending_messages).
        TrifaToxService.resend_v3_messages(null);
        TrifaToxService.resend_old_messages(null);
        TrifaToxService.resend_v2_messages(false);
        TrifaToxService.resend_unsent_text_messages();
        assertEquals(2, row(id).resend_count);
        assertEquals(1, row(id).send_retries);
        assertEquals(1, row(fresh).resend_count);
        assertEquals(Collections.singletonList(reply), Tox.texts());

        tick();
        assertEquals(3, row(id).resend_count);
        assertEquals(2, row(id).send_retries);
        assertEquals(List.of(reply, reply), Tox.texts());
    }

    @Test
    public void a_return_gives_three_attempts_and_the_next_return_three_more() throws Exception
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        leaves();
        comesBack();
        for (int i = 0; i < 6; i++)
        {
            tick();
        }
        // The pass, then two retries of the ticks; no receipt came, so its "Not sent" again.
        assertEquals(3, Tox.texts().size());
        assertTrue(failed(id));
        assertEquals(4, row(id).resend_count);

        // A return within RETURN_PASS_MS of the last pass gives none.
        leaves();
        clock.addAndGet(5_000L);
        comesBack();
        tick();
        tick();
        assertEquals(3, Tox.texts().size());

        // A later one gives three more.
        leaves();
        clock.addAndGet(MessageDeliveryWatchdog.RETURN_PASS_MS);
        comesBack();
        for (int i = 0; i < 6; i++)
        {
            tick();
        }
        assertEquals(6, Tox.texts().size());
        assertTrue(failed(id));
    }

    @Test
    public void a_link_that_comes_and_goes_every_few_seconds_gives_one_pass_and_the_ticks_do_the_rest()
            throws Exception
    {
        final long a = keep("Yes, at six", HASH_A, now - 90_000L, 3, 4);
        final long b = keep("See you at six", HASH_B, now - 80_000L, 2, 3);
        final long c = keep(SMILE, HASH_C, now - 70_000L, 0, 1);
        leaves();
        for (int flap = 0; flap < 8; flap++)
        {
            comesBack();
            tick();
            leaves();
            tick();
            clock.addAndGet(3_000L);
        }
        final List<String> texts = Tox.texts();
        // One pass, its texts oldest first, each the first attempt of a new budget; the ticks of the next returns
        // spent the other two; none since.
        assertEquals(List.of("Yes, at six", "See you at six", SMILE), texts.subList(0, 3));
        assertEquals(9, texts.size());
        for (final String text : List.of("Yes, at six", "See you at six", SMILE))
        {
            assertEquals(text, 3, Collections.frequency(texts, text));
        }
        assertTrue(failed(a) && failed(b) && failed(c));
    }

    @Test
    public void a_return_just_before_the_pass_runs_out_keeps_it_for_the_texts_it_has_not_sent() throws Exception
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        leaves();
        // Back, and away again before a tick of ours.
        comesBack();
        leaves();
        tick();
        assertTrue(Tox.texts().isEmpty());
        // Back for good just before the pass would run out; the next tick comes after it would have.
        clock.addAndGet(MessageDeliveryWatchdog.RETURN_PASS_MS - 2_000L);
        comesBack();
        clock.addAndGet(5_000L);
        tick();
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertFalse(failed(id));
    }

    @Test
    public void a_not_sent_mark_turns_back_only_once_the_text_went_and_stays_so_when_he_leaves_again()
            throws Exception
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        leaves();
        final List<Boolean> marks = new ArrayList<>();
        marks.add(failed(id));
        // Back, and away again before a tick: nothing went, the mark stays.
        comesBack();
        marks.add(failed(id));
        leaves();
        tick();
        marks.add(failed(id));
        assertTrue(Tox.texts().isEmpty());
        // Back within the same pass, which never ran: it goes.
        clock.addAndGet(10_000L);
        comesBack();
        tick();
        marks.add(failed(id));
        assertEquals(1, Tox.texts().size());
        // Away before the receipt: it is on its way, no "Not sent".
        leaves();
        tick();
        marks.add(failed(id));
        // Back later: a new pass sends it again, and its receipt comes.
        clock.addAndGet(MessageDeliveryWatchdog.RETURN_PASS_MS);
        comesBack();
        tick();
        marks.add(failed(id));
        assertEquals(2, Tox.texts().size());
        db.updateMessage().idEq(id).read(true).resend_count(2).execute();
        marks.add(failed(id));
        assertEquals(List.of(true, true, true, false, false, false, false), marks);
    }

    @Test
    public void the_pass_reads_by_the_transit_index_off_the_main_thread_and_nothing_on_the_callback()
            throws Exception
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        leaves();
        final int before = db.messageReads.size();
        comesBack();
        assertEquals("the callback's thread reads nothing", before, db.messageReads.size());

        // A tick on the main thread (a chat's Retry may run one there) leaves the pass to the service's.
        MessageDeliveryWatchdog.tick();
        assertTrue(Tox.texts().isEmpty());
        assertTrue(failed(id));

        tick();
        assertEquals(1, Tox.texts().size());
        boolean byIndex = false;
        for (final String where : db.messageReads.subList(before, db.messageReads.size()))
        {
            byIndex |= where.contains("direction + 0=?") && where.contains("tox_friendpubkey=?");
        }
        assertTrue(db.messageReads.toString(), byIndex);
    }

    @Test
    public void the_pass_waits_for_our_own_node() throws Exception
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        leaves();
        TRIFAGlobals.global_self_connection_status = NONE;
        tick();
        comesBack();
        tick();
        tick();
        assertTrue(Tox.texts().isEmpty());
        assertTrue(failed(id));

        TRIFAGlobals.global_self_connection_status = UDP;
        tick();
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertFalse(failed(id));
    }

    @Test
    public void a_long_text_in_chunks_waits_in_the_pass_for_his_keepalive() throws Exception
    {
        final StringBuilder words = new StringBuilder();
        while (words.length() < 2 * ToxVars.TOX_MSGV3_MAX_MESSAGE_LENGTH)
        {
            words.append("A long text in chunks. ");
        }
        final String text = words.toString();
        assertTrue(MessageChunker.needsChunks(text));
        final long id = keep(text, HASH_A, now - 60_000L, 3, 4);
        leaves();
        comesBack();
        // No keepalive of his since he came back: nothing goes and nothing is spent, its mark stays.
        tick();
        assertEquals(0, Tox.chunks());
        assertTrue(failed(id));
        assertEquals(4, row(id).resend_count);

        ConnectionHealthMonitor.onKeepaliveReceived(PERSON_D, new byte[]{(byte) ConnectionHealthMonitor.PKT_CONN_KEEPALIVE,
                (byte) ConnectionHealthMonitor.KEEPALIVE_FLAG_REASSEMBLES_CHUNKS}, 2);
        tick();
        assertTrue(Tox.chunks() > 1);
        assertTrue(Tox.texts().isEmpty());
        assertFalse(failed(id));
        assertEquals(1, row(id).send_retries);
    }

    @Test
    public void texts_that_never_go_by_themselves_keep_their_marks() throws Exception
    {
        // The marks no pass takes: the timer's lines, the call log's, and a text a backup brought as not sent.
        assertEquals(AutoDeleteFriend.LINE_RESEND_COUNT, MessageDeliveryWatchdog.RESEND_MARKS_FROM);
        assertTrue(HelperCall.LOCAL_CALL_LOG_RESEND_COUNT >= MessageDeliveryWatchdog.RESEND_MARKS_FROM);
        final int neverResent = ReflectionHelpers.getStaticField(AndroidBackupImport.class, "NEVER_RESENT");
        assertTrue(neverResent >= MessageDeliveryWatchdog.RESEND_MARKS_FROM);

        // As AndroidBackupImport writes an "unsent" text of ours: Send again by hand only.
        final Message m = message("Brought by a backup", "", now - 600_000L, 0L);
        m.send_retries = MessageDeliveryWatchdog.MAX_SEND_RETRIES;
        m.resend_count = neverResent;
        m.sent_push = neverResent;
        final long restored = db.insertIntoMessage(m);
        assertTrue(failed(restored));

        leaves();
        comesBack();
        tick();
        tick();
        assertTrue(Tox.texts().isEmpty());
        assertTrue(failed(restored));
        assertEquals(neverResent, row(restored).resend_count);
    }

    @Test
    public void retry_by_hand_works_as_before()
    {
        final long id = keep("See you at six", HASH_A, now - 60_000L, 3, 4);
        MessageDeliveryRetryHelper.retryDirectMessage(RuntimeEnvironment.getApplication(), row(id));
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(0));
        assertEquals(0, row(id).send_retries);
        assertEquals(5, row(id).resend_count);
        assertFalse(failed(id));
    }

    /**
     * A text whose resend toxcore refused says "Not sent", as iOS shows a send toxcore refused: it stood as a text on
     * its way, though nothing had gone. It still goes by itself.
     */
    @Test
    public void a_text_whose_resend_toxcore_refused_says_not_sent_as_on_ios_and_still_goes_by_itself()
    {
        // Its second attempt went as his link dropped: toxcore refused it, and its number is the error.
        final long refused = refusedResend("See you at six", HASH_A);
        // Typed while he was away: it waits for its first send, in the tray.
        final Message typed = message("On my way", "", now - 30_000L, -1L);
        typed.resend_count = 0;
        final long waiting = db.insertIntoMessage(typed);

        assertTrue(failed(refused));
        assertEquals(AirConversationModel.EntryStatus.FAILED, AirTranscript.statusOf(row(refused)));
        assertTrue(AirTranscript.refused(row(refused)));
        assertFalse(AirRepository.isWaitingDirectText(row(refused)));
        assertFalse(failed(waiting));
        assertTrue(AirRepository.isWaitingDirectText(row(waiting)));
        // Its receipt came after all: no failure.
        db.updateMessage().idEq(refused).read(true).execute();
        assertFalse(failed(refused));
        db.updateMessage().idEq(refused).read(false).execute();

        // He is online: the 30 s pass of resend_v3_messages sends it again under its hash, and toxcore takes it.
        TrifaToxService.resend_v3_messages(null);
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(0));
        assertTrue(row(refused).message_id >= 100L);
        assertFalse(failed(refused));
    }

    /**
     * Retry on it: with him away it waits in the tray again, its hash kept, and goes under it when he comes back; with
     * him online it goes at once, and a refusal of toxcore says "Not sent" again.
     */
    @Test
    public void retry_puts_a_text_whose_resend_toxcore_refused_back_on_its_way_under_its_hash() throws Exception
    {
        final long id = refusedResend("See you at six", HASH_A);
        leaves();
        assertTrue(failed(id));

        retryInTheChat(id);
        assertFalse(failed(id));
        assertTrue(AirRepository.isWaitingDirectText(row(id)));
        assertEquals("no number of toxcore's, and none of a text that waits for its first send", 0L,
                     row(id).message_id);
        assertEquals(HASH_A, row(id).msg_idv3_hash);
        assertTrue(Tox.texts().isEmpty());

        comesBack();
        tick();
        assertEquals(Collections.singletonList("See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(0));
        assertTrue(row(id).message_id >= 100L);
        assertFalse(failed(id));

        // Refused again, while he is online: Retry sends it at once, and toxcore refuses it once more.
        db.updateMessage().idEq(id).message_id(-4L).execute();
        Tox.refuse(-4L);
        retryInTheChat(id);
        assertEquals(1, Tox.texts().size());
        assertEquals(-4L, row(id).message_id);
        assertTrue(failed(id));
        Tox.refuse(0L);
        retryInTheChat(id);
        assertEquals(List.of("See you at six", "See you at six"), Tox.texts());
        assertEquals(HASH_A, Tox.hashes().get(1));
        assertTrue(row(id).message_id >= 100L);
        assertFalse(failed(id));
    }

    /**
     * A text without a msgV3 hash, to a person whose client has none (another Tox client), goes anew at every attempt,
     * under a new number, and that client cannot tell a copy: the three resends of its life, whatever returns come,
     * as before the pass. Then "Not sent", for Retry by hand.
     */
    @Test
    public void a_text_without_a_msgv3_hash_has_three_resends_for_its_whole_life() throws Exception
    {
        db.updateFriendList().tox_public_key_stringEq(PERSON_D_KEY).msgv3_capability(0).capabilities(0).execute();
        // Its three resends spent.
        final long spent = keep("See you at six", "", now - 90_000L, 3, 4);
        // One resend spent, and two attempts toxcore did not take: two resends left.
        final long two = keep("On my way", "", now - 80_000L, 3, 2);
        assertTrue(failed(spent));
        assertTrue(failed(two));

        leaves();
        comesBack();
        for (int i = 0; i < 4; i++)
        {
            tick();
        }
        // The pass sends the one with resends left, the next tick its last; the other goes no more.
        assertEquals(List.of("On my way", "On my way"), Tox.texts());
        assertTrue("anew, with no hash", Tox.hashes().isEmpty());
        assertEquals(4, row(two).resend_count);
        assertTrue(failed(two));
        assertEquals(4, row(spent).resend_count);
        assertTrue(failed(spent));

        // A later return gives none.
        leaves();
        clock.addAndGet(MessageDeliveryWatchdog.RETURN_PASS_MS);
        comesBack();
        for (int i = 0; i < 4; i++)
        {
            tick();
        }
        assertEquals(2, Tox.texts().size());
        assertTrue(failed(spent));
        assertTrue(failed(two));
    }

    /**
     * What the paths above do not run: the connection callback gives the pass on a return only, after the link it
     * keeps is set, and sends nothing itself; the 30 s passes leave what toxcore took to the watchdog.
     */
    @Test
    public void the_callback_gives_one_pass_a_return_and_the_30_s_passes_leave_the_watchdog_s_texts()
            throws IOException
    {
        final String online = bare(method(read(JAVA + "MainActivity.java"),
                                          "static void android_tox_callback_friend_connection_status_cb_method("));
        assertFalse(online.contains("resend_v3_messages("));
        assertFalse(online.contains("resend_old_messages("));
        final int set = online.indexOf("f.TOX_CONNECTION_real=a_TOX_CONNECTION;");
        final int rearm = online.indexOf(
                "if(came_back){HelperMessage.rearm_unacked_direct_messages_on_reconnect(f.tox_public_key_string);}");
        assertTrue(set > 0);
        assertTrue(rearm > set);
        // The only re-arm of the callback.
        assertEquals(online.indexOf("rearm_unacked_direct_messages_on_reconnect("),
                     online.lastIndexOf("rearm_unacked_direct_messages_on_reconnect("));

        final String service = read(JAVA + "TrifaToxService.java");
        for (final String pass : new String[]{"static void resend_v3_messages(final String friend_pubkey)",
                                              "static void resend_old_messages(final String friend_pubkey)"})
        {
            final String body = bare(method(service, pass));
            int queries = 0;
            for (int at = body.indexOf("orma.selectFromMessage()"); at >= 0;
                 at = body.indexOf("orma.selectFromMessage()", at + 1))
            {
                assertTrue(pass, body.substring(at, body.indexOf("toList()", at)).contains("message_idLt(0L)."));
                queries++;
            }
            assertEquals(pass, 2, queries);
        }
    }

    // ---- helpers ----

    /** A tick of TrifaToxService's loop, on its thread: never the main one. */
    private void tick() throws Exception
    {
        try
        {
            service.submit(() -> {
                MessageDeliveryWatchdog.tick();
                return null;
            }).get(30, TimeUnit.SECONDS);
        }
        catch (ExecutionException e)
        {
            throw new AssertionError(e.getCause());
        }
    }

    /** He comes back as MainActivity's connection callback has it: the link it keeps first, then the re-arm. */
    private void comesBack()
    {
        link(UDP);
        HelperMessage.rearm_unacked_direct_messages_on_reconnect(PERSON_D_KEY);
    }

    private void leaves()
    {
        link(NONE);
    }

    private void link(final int connection)
    {
        final FriendList f = new FriendList();
        f.tox_public_key_string = PERSON_D_KEY;
        f.TOX_CONNECTION_real = connection;
        f.TOX_CONNECTION_on_off_real = (connection == NONE) ? 0 : 1;
        HelperFriend.update_friend_in_db_connection_status_real(f);
    }

    private boolean failed(final long id)
    {
        return MessageDeliveryRetryHelper.isDirectFailed(row(id));
    }

    /** Our text to PersonD as the chat writes it once toxcore took it, with the attempts it spent. */
    private long keep(final String text, final String hash, final long sentMs, final int sendRetries,
                      final int resendCount)
    {
        final Message m = message(text, hash, sentMs, nextMessageId++);
        m.send_retries = sendRetries;
        m.resend_count = resendCount;
        return db.insertIntoMessage(m);
    }

    /** Our text to PersonD whose second attempt toxcore refused: its number is the error (NOT_CONNECTED). */
    private long refusedResend(final String text, final String hash)
    {
        final Message m = message(text, hash, now - 60_000L, -3L);
        m.send_retries = 1;
        m.resend_count = 3;
        return db.insertIntoMessage(m);
    }

    /** Retry under the text's "Not sent" in the chat (AirTranscript), and the chat's worker done with it. */
    private void retryInTheChat(final long id) throws InterruptedException
    {
        AirChatPanel.retryEntry(RuntimeEnvironment.getApplication(), row(id));
        final Handler worker = ReflectionHelpers.callStaticMethod(AirChatPanel.class, "worker");
        final CountDownLatch done = new CountDownLatch(1);
        worker.post(done::countDown);
        assertTrue("the chat's worker", done.await(30, TimeUnit.SECONDS));
    }

    private static Message message(final String text, final String hash, final long sentMs, final long messageId)
    {
        final Message m = new Message();
        m.tox_friendpubkey = PERSON_D_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.read = false;
        m.is_new = false;
        m.text = text;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = 0L;
        m.msg_version = 0;
        m.message_id = messageId;
        m.resend_count = 1;
        m.send_retries = 0;
        m.sent_push = 1;
        m.msg_idv3_hash = hash;
        m.msg_id_hash = "";
        m.raw_msgv2_bytes = "";
        return m;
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

    private static void forgetReturns()
    {
        for (final String field : new String[]{"return_passes", "return_pass_last"})
        {
            final Map<?, ?> map = ReflectionHelpers.getStaticField(MessageDeliveryWatchdog.class, field);
            synchronized (ReflectionHelpers.<Object>getStaticField(MessageDeliveryWatchdog.class, "return_passes"))
            {
                map.clear();
            }
        }
    }

    private static String bare(final String source)
    {
        return AntispamOnRequestTest.code(source).replaceAll("\\s+", "");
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

    /** toxcore: PersonD, whose link it counts direct, and the texts and chunks it took, in order. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        private static final List<String> TEXTS = new CopyOnWriteArrayList<>();
        private static final List<String> HASHES = new CopyOnWriteArrayList<>();
        private static final List<Long> STAMPS = new CopyOnWriteArrayList<>();
        private static final AtomicInteger CHUNKS = new AtomicInteger();
        private static final AtomicLong NEXT_MESSAGE_ID = new AtomicLong(100L);
        /** Below 0: toxcore refuses every text with this error, and takes none. */
        private static volatile long refusal = 0L;

        static void reset()
        {
            refusal = 0L;
            TEXTS.clear();
            HASHES.clear();
            STAMPS.clear();
            CHUNKS.set(0);
            NEXT_MESSAGE_ID.set(100L);
        }

        static List<String> texts()
        {
            return new ArrayList<>(TEXTS);
        }

        static List<String> hashes()
        {
            return new ArrayList<>(HASHES);
        }

        static List<Long> stamps()
        {
            return new ArrayList<>(STAMPS);
        }

        static int chunks()
        {
            return CHUNKS.get();
        }

        static void refuse(final long error)
        {
            refusal = error;
        }

        @Implementation
        protected static long tox_friend_by_public_key(final String friend_public_key_string)
        {
            return PERSON_D_KEY.equalsIgnoreCase(friend_public_key_string) ? PERSON_D : -1L;
        }

        @Implementation
        protected static String tox_friend_get_public_key(final long friend_number)
        {
            return friend_number == PERSON_D ? PERSON_D_KEY : null;
        }

        @Implementation
        protected static int tox_friend_get_connection_status(final long friend_number)
        {
            return friend_number == PERSON_D ? UDP : NONE;
        }

        @Implementation
        protected static long tox_messagev3_friend_send_message(final long friendnum, final int a_TOX_MESSAGE_TYPE,
                                                                final String message, final ByteBuffer mag_hash,
                                                                final long timestamp)
        {
            if (friendnum != PERSON_D)
            {
                return -1L;
            }
            if (refusal < 0L)
            {
                return refusal;
            }
            final StringBuilder hex = new StringBuilder();
            for (int i = 0; i < mag_hash.capacity(); i++)
            {
                hex.append(String.format("%02X", mag_hash.get(i) & 0xFF));
            }
            TEXTS.add(message);
            HASHES.add(hex.toString());
            STAMPS.add(timestamp);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }

        @Implementation
        protected static long tox_friend_send_message(final long friendnum, final int a_TOX_MESSAGE_TYPE,
                                                      final String message)
        {
            if (friendnum != PERSON_D)
            {
                return -1L;
            }
            if (refusal < 0L)
            {
                return refusal;
            }
            TEXTS.add(message);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }

        @Implementation
        protected static int tox_friend_send_lossless_packet(final long friend_number, final byte[] data,
                                                             final int data_length)
        {
            if (friend_number != PERSON_D)
            {
                return -1;
            }
            CHUNKS.incrementAndGet();
            return 1;
        }
    }
}
