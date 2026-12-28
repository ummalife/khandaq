package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implements;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): while rule 7 holds for a file of ours, its
 * caption goes to the group only once the file was offered in this run. The group's flush of the texts that wait keeps
 * it until then, after a restart of the app too, when no hold of the run keeps it (GroupCaptionHold), and the offer
 * sends it (OutgoingAttachmentQueue.groupFileOffered). Outside the rule, for a file that went whole and for a text of
 * ours that is no caption, the flush sends as before. Such a caption is no work for the outbox gate: the offer sends
 * it. One whose rows its batch could not write goes only once they are written, at an offer of the file. Tox below
 * is GroupObserverQueueTest.Tox: one group of ours, connected, with two members besides us. What rule 7 reads of the
 * group, its privacy, Visible and the time this device first ran with the rule, is the test's
 * (GroupFileHolderServe.useForTest); the rest is the app's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupCaptionWithItsFileTest.Tox.class})
public class GroupCaptionWithItsFileTest
{
    private static final String SELF_KEY = key("5E");
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(1900L);

    private Db db;
    private Wire wire;
    private int appSelfConnection;
    private boolean appStarted;
    private java.util.concurrent.Executor appWriter;
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    private boolean appMarksRead;
    private boolean appMarksAsked;
    /** The files of ours the test wrote: none of them is ours to send any more at its end. */
    private final List<GroupMessage> files = new ArrayList<>();
    /** The group toxcore knows, connected, with PersonA and Dana in it besides us. */
    private String group;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;
    /** What rule 7 reads of the group (GroupFileHolderServe.Device): private, not held Visible, as it starts. */
    private volatile boolean privateGroup = true;
    private volatile boolean visible = false;
    /** When this device first ran with the rule, in Unix seconds: a week before the files of the tests. */
    private volatile long ruleSince;

    @Before
    public void setUp() throws Exception
    {
        db = new Db();
        TrifaToxService.orma = db;
        appWriter = OwnSentLedger.writer;
        OwnSentLedger.writer = Runnable::run;
        OwnSentLedger.forgetRead();
        // Our own node online, directly, all along (HelperGroup.own_node_group_wait_ms).
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        appSettle = HelperGroup.group_resend_settle;
        appClock = HelperGroup.group_resend_clock;
        appLook = HelperGroup.group_resend_look;
        HelperGroup.group_resend_settle = new GroupResendSettle();
        HelperGroup.group_resend_clock = System::currentTimeMillis;
        HelperGroup.group_resend_look = (key, ms) -> {
        };
        appStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        wire = new Wire();
        // The test's thread is the main one to Robolectric; the senders of the app run off it.
        GroupWholeSend.useForTest(wire, () -> false, null);
        appMarksRead = field("pendingSendsLoaded").getBoolean(null);
        appMarksAsked = asked().get();
        marksRead(true);
        GroupFileHolderServe.useForTest(device());

        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x2C);
        chatId[31] = (byte) GROUPS.incrementAndGet();
        Tox.reset(chatId);
        Tox.join(GROUP_NUMBERS.incrementAndGet(), SELF_KEY);
        Tox.member(3L, key("A1"), "Ample");
        Tox.member(4L, key("D4"), "Dana");
        Tox.role = AirGroupModel.ROLE_USER;
        Tox.connected = true;
        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        HelperGroup.new_or_updated_group(Tox.group, "", group, PRIVATE);
        start = System.currentTimeMillis() - 60_000L;
        ruleSince = start / 1000L - 7L * GroupFileHolderServe.DAY_SECONDS;
    }

    @After
    public void tearDown() throws Exception
    {
        waitForThePasses();
        for (final GroupMessage file : files)
        {
            NgcGroupFileTransfer.forgetOutgoing(file.group_identifier, file.msg_id_hash);
        }
        settle();
        field("pendingSendsLoaded").setBoolean(null, appMarksRead);
        asked().set(appMarksAsked);
        GroupFileHolderServe.useForTest(null);
        TrifaToxService.is_tox_started = appStarted;
        GroupWholeSend.useForTest(null, null, null);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        TrifaToxService.orma = null;
        Tox.role = AirGroupModel.ROLE_USER;
        Tox.connected = true;
        Tox.reset(new byte[32]);
    }

    /**
     * Our file and its caption, its row 1 ms after the file's, as a batch writes them; the app started again before
     * the file's offer, so no hold of this run keeps the caption. Until the marks of the earlier runs are read, and
     * while the file is ours to send still, the flush keeps the caption; the file's offer sends it, with no flush
     * asked.
     */
    @Test(timeout = 30_000L)
    public void under_rule_7_a_caption_of_ours_waits_for_its_file_s_offer_after_a_restart_too() throws Exception
    {
        final GroupMessage file = ourFile(start);
        final GroupMessage caption = insertOwn("Salam", start + 1L);
        marksRead(false);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the marks of the earlier runs not read yet", Collections.emptyList(), wire.events);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        marksRead(true);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("its file ours to send still", Collections.emptyList(), wire.events);
        assertEquals(PENDING, row(caption.id).message_id_tox);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("the file's offer", Collections.singletonList("Salam"), wire.events);
    }

    /**
     * Outside the rule the caption goes with the first flush, its file ours to send still, as before: in a public
     * group, in one held Visible, for a file older than the time this device first ran with the rule.
     */
    @Test(timeout = 30_000L)
    public void outside_rule_7_it_goes_with_the_first_flush_as_before() throws Exception
    {
        privateGroup = false;
        captionOfAFileToSend("Public", start);
        HelperGroup.flush_pending_group_messages(group);
        privateGroup = true;
        visible = true;
        captionOfAFileToSend("Visible", start + 10_000L);
        HelperGroup.flush_pending_group_messages(group);
        visible = false;
        ruleSince = (start + 20_000L) / 1000L + 60L;
        captionOfAFileToSend("Older", start + 20_000L);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Arrays.asList("Public", "Visible", "Older"), wire.events);
    }

    /** A caption whose file went whole, no longer ours to send, goes with the first flush, as before. */
    @Test(timeout = 30_000L)
    public void a_caption_whose_file_went_whole_goes_with_the_first_flush() throws Exception
    {
        ourFile(start);
        insertOwn("Salam", start + 1L);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("Salam"), wire.events);
    }

    /**
     * A text of ours after the file that is no row of its caption, though near it, goes with the first flush, as
     * before, while the file is ours to send still.
     */
    @Test(timeout = 30_000L)
    public void a_text_of_ours_after_the_file_that_is_no_caption_goes_as_before() throws Exception
    {
        final GroupMessage file = ourFile(start);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        insertOwn("Later", start + 300L);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals(Collections.singletonList("Later"), wire.events);
    }

    /**
     * The file was taken back by its Cancel before its offer: no longer ours to send, it did not go whole. Its caption
     * waits with it; an offer of the file after its Send again sends it.
     */
    @Test(timeout = 30_000L)
    public void a_caption_of_a_file_cancelled_before_its_offer_waits_with_it() throws Exception
    {
        final GroupMessage file = ourFile(start);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        insertOwn("Salam", start + 1L);
        HelperGroup.cancel_ngc_file_send_by_user(group, file.msg_id_hash);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("cancelled", Collections.emptyList(), wire.events);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("offered after its Send again", Collections.singletonList("Salam"), wire.events);
    }

    /**
     * A caption of ours that waits for its file's offer is no work for the outbox gate, the other members of its group
     * online: the offer sends it, and no pass of the outbox can. Outside the rule it is, as before, and so is a text of
     * ours that waits with it.
     */
    @Test(timeout = 30_000L)
    public void a_caption_that_waits_for_its_file_s_offer_is_no_work_for_the_outbox_gate() throws Exception
    {
        captionOfAFileToSend("Salam", start);
        privateGroup = false;
        assertTrue("outside the rule", HelperGroup.outbox_group_work_pending());
        privateGroup = true;
        assertFalse("a caption that waits for its file's offer", HelperGroup.outbox_group_work_pending());
        insertOwn("Later", start + 2_000L);
        assertTrue("a text of ours that waits with it", HelperGroup.outbox_group_work_pending());
    }

    /**
     * A caption whose rows its batch could not write, the database refusing them, goes while rule 7 holds for its file
     * only as those rows, which the group's flush sends with the wakes of the file: they are written at the file's
     * offer, and while they cannot be, it goes nowhere and waits for the file's next offer (its Send again, a resume).
     * Outside the rule it is written and sent at the offer, as before.
     */
    @Test(timeout = 30_000L)
    public void under_rule_7_a_caption_whose_rows_were_not_written_goes_only_once_they_are() throws Exception
    {
        final GroupMessage file = ourFile(start);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        final AtomicInteger released = new AtomicInteger();
        db.refusesTexts = true;
        captionWithNoRows(file, "Salam", released::incrementAndGet);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("its rows not written", Collections.emptyList(), Tox.texts());
        assertEquals("its rows not written", Collections.emptyList(), wire.events);
        assertEquals("what waits for it goes on", 1, released.get());
        db.refusesTexts = false;
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("written at the file's next offer", Collections.emptyList(), Tox.texts());
        assertEquals("written at the file's next offer", Collections.singletonList("Salam (wakes)"), wire.events);

        privateGroup = false;
        final GroupMessage other = ourFile(start + 10_000L);
        NgcGroupFileTransfer.markOutgoingPending(group, other.msg_id_hash);
        captionWithNoRows(other, "Later", released::incrementAndGet);
        OutgoingAttachmentQueue.groupFileOffered(group, other.msg_id_hash);
        assertEquals("outside the rule, as before", Collections.singletonList("Later"), Tox.texts());
    }

    // ---- helpers ----

    /**
     * The caption {@code words} of a batch whose last file is {@code file}, waiting for the file's offer, with no rows:
     * its batch could not write them (OutgoingAttachmentQueue.GroupCaption, as stageGroupBatch registers it).
     */
    @SuppressWarnings("unchecked")
    private static void captionWithNoRows(final GroupMessage file, final String words, final Runnable released)
            throws Exception
    {
        final Constructor<?> caption = Class.forName(OutgoingAttachmentQueue.class.getName() + "$GroupCaption")
                .getDeclaredConstructor(Context.class, String.class, String.class, String.class, List.class,
                                        Runnable.class);
        caption.setAccessible(true);
        final Method key = OutgoingAttachmentQueue.class.getDeclaredMethod("captionKey", String.class, String.class);
        key.setAccessible(true);
        final Field captions = OutgoingAttachmentQueue.class.getDeclaredField("groupCaptions");
        captions.setAccessible(true);
        ((Map<String, Object>) captions.get(null)).put(
                (String) key.invoke(null, file.group_identifier, file.msg_id_hash),
                caption.newInstance(RuntimeEnvironment.getApplication(), file.group_identifier, file.msg_id_hash,
                                    words, new ArrayList<Long>(), released));
    }

    /** Our file at {@code sentTimestamp}, ours to send still, and its caption {@code words}, 1 ms after it. */
    private void captionOfAFileToSend(final String words, final long sentTimestamp)
    {
        final GroupMessage file = ourFile(sentTimestamp);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        insertOwn(words, sentTimestamp + 1L);
    }

    /** The row of our file in the group, as a send writes it: under no tox id, as no text of ours waits. */
    private GroupMessage ourFile(final long sentTimestamp)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = SELF_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = "photo.jpg";
        m.file_name = "photo.jpg";
        m.msg_id_hash = String.format("%064X", 0xC40000L + FILES.incrementAndGet());
        m.message_id_tox = "";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.id = db.insertIntoGroupMessage(m);
        assertTrue(m.id > 0L);
        files.add(m);
        return m;
    }

    /** Our own row of text in the group, as the chat writes it: under PENDING while it waits here. */
    private GroupMessage insertOwn(final String text, final long sentTimestamp)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = SELF_KEY;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = text;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = PENDING;
        m.id = HelperGroup.insert_into_group_message_db(m, false);
        assertTrue(m.id > 0L);
        return m;
    }

    private GroupMessage row(final long id)
    {
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (row.id == id)
            {
                return row;
            }
        }
        throw new AssertionError("no row " + id);
    }

    /**
     * The device rule 7 reads: the group's privacy, Visible and the time this device first ran with the rule as the
     * test sets them, the rest as the app reads it.
     */
    private GroupFileHolderServe.Device device()
    {
        return (GroupFileHolderServe.Device) Proxy.newProxyInstance(
                GroupFileHolderServe.Device.class.getClassLoader(), new Class<?>[]{GroupFileHolderServe.Device.class},
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "privateGroup":
                            return privateGroup;
                        case "visible":
                            return visible;
                        case "privateRuleSince":
                            return ruleSince;
                        default:
                            try
                            {
                                return method.invoke(GroupFileHolderServe.APP, args);
                            }
                            catch (InvocationTargetException e)
                            {
                                throw e.getCause();
                            }
                    }
                });
    }

    /**
     * Whether this run read the marks of the files of ours an earlier run did not send whole: not read, none is asked
     * either, as when the app started and the reading has not come yet.
     */
    private static void marksRead(final boolean read) throws Exception
    {
        field("pendingSendsLoaded").setBoolean(null, read);
        asked().set(!read);
    }

    private static AtomicBoolean asked() throws Exception
    {
        return (AtomicBoolean) field("pendingSendsLoadQueued").get(null);
    }

    /** The marks the sends wrote are in the database. */
    private static void settle() throws Exception
    {
        ((ExecutorService) field("STATE_EXECUTOR").get(null)).submit(() -> {
        }).get(10L, TimeUnit.SECONDS);
    }

    private static Field field(final String name) throws Exception
    {
        final Field f = NgcGroupFileTransfer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Until no pass of a queue runs on a thread of its own (HelperGroup's threads "grp-pending-flush-"). */
    private static void waitForThePasses() throws InterruptedException
    {
        waitFor(() -> {
            for (final Thread t : Thread.getAllStackTraces().keySet())
            {
                if (t.isAlive() && t.getName().startsWith("grp-pending-flush-")
                    && !t.getName().equals("grp-pending-flush-delay"))
                {
                    return false;
                }
            }
            return true;
        });
    }

    /** Until it holds, for 20 s at most. */
    private static void waitFor(final BooleanSupplier holds) throws InterruptedException
    {
        final long until = System.currentTimeMillis() + 20_000L;
        while (!holds.getAsBoolean())
        {
            if (System.currentTimeMillis() > until)
            {
                throw new AssertionError("still waiting after 20 s");
            }
            Thread.sleep(10L);
        }
    }

    private static String key(final String hexByte)
    {
        final StringBuilder out = new StringBuilder(64);
        while (out.length() < 64)
        {
            out.append(hexByte);
        }
        return out.toString();
    }

    /** The app's database in memory, which refuses to write a row of text while refusesTexts says so. */
    private static final class Db extends InMemoryOrma
    {
        volatile boolean refusesTexts;

        @Override
        public long insertIntoGroupMessage(final GroupMessage obj)
        {
            if (refusesTexts && (obj.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value))
            {
                throw new IllegalStateException("the database refuses the row");
            }
            return super.insertIntoGroupMessage(obj);
        }
    }

    /** toxcore's side of the sender: the words of each text of ours it took, marked when it woke the members away. */
    private static final class Wire implements GroupWholeSend.Wire
    {
        final List<String> events = new CopyOnWriteArrayList<>();
        private final AtomicLong ids = new AtomicLong(0x0A000020L);

        @Override
        public long text(final String groupId, final long groupNumber, final String words, final boolean wakes,
                         final Runnable before)
        {
            if (before != null)
            {
                before.run();
            }
            events.add(words + (wakes ? " (wakes)" : ""));
            return ids.getAndIncrement();
        }

        @Override
        public byte[] map(final String groupId, final List<String> parts)
        {
            return null;
        }
    }

    /** toxcore as GroupObserverQueueTest.Tox has it: one group, its members, our role in it and its connection. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox extends GroupObserverQueueTest.Tox
    {
    }
}
