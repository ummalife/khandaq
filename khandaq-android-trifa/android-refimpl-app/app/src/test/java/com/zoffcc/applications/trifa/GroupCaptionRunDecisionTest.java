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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the caption of a file of ours follows what
 * rule 7 decided for the send of that file in this run of the app (OutgoingAttachmentQueue.keepRule7Decision, which
 * every attempt of the send tells: GroupFileSendWiringTest), however the group reads as the caption goes. Once an
 * attempt began where the rule decides for the file, its caption waits for the file's offer, the rows its batch did
 * not write go only as those rows, and its wake is only for the contacts of the members the file goes to, though the
 * group reads public or holds Visible since. Once an attempt began after that where the rule no longer decides, the
 * wake of the caption is for them all. Where the run kept nothing for the file, and for each file once the run kept
 * more than 512, the privacy is read as the caption goes, as before. Tox below is GroupObserverQueueTest.Tox: one
 * group of ours, connected, with personA, personB and personC in it besides us. What rule 7 reads of the group, its
 * privacy, Visible, the time this device first ran with the rule and the first sight of each member, is the test's
 * (GroupFileHolderServe.useForTest); the rest is the app's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupCaptionRunDecisionTest.Tox.class})
public class GroupCaptionRunDecisionTest
{
    private static final String SELF_KEY = key("5E");
    private static final String PERSON_A = key("A1");
    private static final String PERSON_B = key("B2");
    private static final String PERSON_C = key("C3");
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** What the run keeps at most: one file more, and it forgets them all. */
    private static final int KEPT_MOST = 512;
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();
    /** toxcore gives a group a new number at every join. */
    private static final AtomicLong GROUP_NUMBERS = new AtomicLong(2900L);

    private InMemoryOrma db;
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
    /** The group toxcore knows, connected, with personA, personB and personC in it besides us. */
    private String group;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;
    /** What rule 7 reads of the group (GroupFileHolderServe.Device): private, not held Visible, as it starts. */
    private volatile boolean privateGroup = true;
    private volatile boolean visible = false;
    /** When this device first ran with the rule, in Unix seconds: a week before the files of the tests. */
    private volatile long ruleSince;
    /** When this device first saw each member in the group, in ms, by its key. */
    private final Map<String, Long> firstSights = new ConcurrentHashMap<>();

    @Before
    public void setUp() throws Exception
    {
        db = new InMemoryOrma();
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
        Arrays.fill(chatId, (byte) 0x3D);
        chatId[31] = (byte) GROUPS.incrementAndGet();
        Tox.reset(chatId);
        Tox.join(GROUP_NUMBERS.incrementAndGet(), SELF_KEY);
        Tox.member(3L, PERSON_A, "personA");
        Tox.member(4L, PERSON_B, "personB");
        Tox.member(5L, PERSON_C, "personC");
        Tox.role = AirGroupModel.ROLE_USER;
        Tox.connected = true;
        group = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(group);
        HelperGroup.new_or_updated_group(Tox.group, "", group, PRIVATE);
        start = System.currentTimeMillis() - 60_000L;
        ruleSince = start / 1000L - 7L * GroupFileHolderServe.DAY_SECONDS;
        // personA and personB were first seen here before the files of the tests, personC after them.
        firstSights.put(PERSON_A, start - 3_600_000L);
        firstSights.put(PERSON_B, start - 7_200_000L);
        firstSights.put(PERSON_C, start + 60_000L);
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
     * An attempt of the send of our file began where rule 7 decides for it, and the file waits for a member it goes
     * to. The group reads public since: its caption waits for the file's offer still, as no work for the outbox gate,
     * and the offer sends it.
     */
    @Test(timeout = 30_000L)
    public void its_caption_waits_for_the_offer_once_rule_7_decided_though_the_group_reads_public() throws Exception
    {
        final GroupMessage file = captionOfAFileToSend("captionPublic", start);
        attempt(file, true);
        privateGroup = false;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the caption waits for its file's offer", Collections.emptyList(), wire.events);
        assertFalse("no work for the outbox gate", HelperGroup.outbox_group_work_pending());
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("its file's offer sends it", Collections.singletonList("captionPublic"), wire.events);
    }

    /** As above, the group holding Visible since. */
    @Test(timeout = 30_000L)
    public void its_caption_waits_for_the_offer_once_rule_7_decided_though_visible_is_held() throws Exception
    {
        final GroupMessage file = captionOfAFileToSend("captionVisible", start);
        attempt(file, true);
        visible = true;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the caption waits for its file's offer", Collections.emptyList(), wire.events);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("its file's offer sends it", Collections.singletonList("captionVisible"), wire.events);
    }

    /**
     * A caption whose rows its batch could not write, of a file that rule 7 decided for in this run, goes at the file's
     * offer only as those rows, written then and sent by the group's flush with the wakes of the file, though the
     * group reads public since: not as a text written and sent as it goes.
     */
    @Test(timeout = 30_000L)
    public void rows_not_written_with_the_file_go_only_as_those_rows_though_the_group_reads_public() throws Exception
    {
        final GroupMessage file = ourFile(start);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        final AtomicInteger released = new AtomicInteger();
        captionWithNoRows(file, "captionRows", released::incrementAndGet);
        attempt(file, true);
        privateGroup = false;
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("the caption goes only as its rows, at its file's offer", Collections.emptyList(), Tox.texts());
        assertEquals("its rows, with the wakes of the file", Collections.singletonList("captionRows (wakes)"),
                     wire.events);
        assertEquals("what waits for it goes on", 1, released.get());
    }

    /**
     * The wake of the caption of a file that rule 7 decided for in this run goes only to the contacts of the members
     * the file goes to, those first seen before it, though the group reads public since.
     */
    @Test(timeout = 30_000L)
    public void its_wake_is_only_for_the_members_the_file_goes_to_though_the_group_reads_public() throws Exception
    {
        final GroupMessage file = captionOfAFileToSend("captionWake", start);
        attempt(file, true);
        privateGroup = false;
        final Predicate<String> wakes = OutgoingAttachmentQueue.captionWakes(Tox.group, file);
        assertTrue("personA, first seen before the file, is woken for its caption", woken(wakes, PERSON_A));
        assertTrue("personB, first seen before the file, is woken for its caption", woken(wakes, PERSON_B));
        assertFalse("personC, first seen after the file, is not woken for its caption", woken(wakes, PERSON_C));
    }

    /**
     * An attempt began after that where rule 7 no longer decides for the file, the group read public: it offers the
     * file to all the members online, and the wake of its caption is for them all, as is its caption.
     */
    @Test(timeout = 30_000L)
    public void an_attempt_where_rule_7_no_longer_decides_offers_the_file_to_all_and_its_caption_wakes_all()
            throws Exception
    {
        final GroupMessage file = captionOfAFileToSend("captionAll", start);
        attempt(file, true);
        privateGroup = false;
        attempt(file, false);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertTrue("personC is woken for the caption of a file offered to all",
                   woken(OutgoingAttachmentQueue.captionWakes(Tox.group, file), PERSON_C));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("its caption goes", Collections.singletonList("captionAll"), wire.events);
    }

    /**
     * For a file this run kept nothing for, as for one an earlier run sent, the caption reads the privacy as it goes,
     * as before: it waits for the file's offer while the group reads private, and goes once the group reads public,
     * its wake then for all the members.
     */
    @Test(timeout = 30_000L)
    public void a_file_this_run_kept_nothing_for_reads_the_privacy_as_its_caption_goes() throws Exception
    {
        final GroupMessage file = captionOfAFileToSend("captionNothing", start);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the group reads private", Collections.emptyList(), wire.events);
        assertFalse("personC is not woken for it while the group reads private",
                    woken(OutgoingAttachmentQueue.captionWakes(Tox.group, file), PERSON_C));
        privateGroup = false;
        assertTrue("personC is woken for it once the group reads public",
                   woken(OutgoingAttachmentQueue.captionWakes(Tox.group, file), PERSON_C));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the group reads public", Collections.singletonList("captionNothing"), wire.events);
    }

    /**
     * The run keeps what rule 7 decided for 512 files of ours at most: with one file more it forgets them all, and the
     * caption of the first file reads the privacy as it goes, as for a file the run kept nothing for.
     */
    @Test(timeout = 30_000L)
    public void past_512_files_kept_the_run_forgets_them_all() throws Exception
    {
        final GroupMessage first = captionOfAFileToSend("captionFirst", start);
        attempt(first, true);
        for (int i = 0; i < KEPT_MOST; i++)
        {
            attempt(group, String.format("%064X", 0xD50000L + i), true);
        }
        privateGroup = false;
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the caption of the first file reads the privacy as it goes",
                     Collections.singletonList("captionFirst"), wire.events);
    }

    // ---- helpers ----

    /**
     * An attempt of the send of our file {@code file} began, rule 7 deciding for it ({@code decided}) or not, as
     * NgcGroupFileTransfer tells the run then (OutgoingAttachmentQueue.keepRule7Decision).
     */
    private static void attempt(final GroupMessage file, final boolean decided) throws Exception
    {
        attempt(file.group_identifier, file.msg_id_hash, decided);
    }

    /**
     * As above, for the file {@code msgIdHash} of ours in the group {@code groupId}. A queue that keeps no decision is
     * told nothing: its captions read the privacy as they go.
     */
    private static void attempt(final String groupId, final String msgIdHash, final boolean decided) throws Exception
    {
        final Method keep;
        try
        {
            keep = OutgoingAttachmentQueue.class.getDeclaredMethod("keepRule7Decision", String.class, String.class,
                                                                   boolean.class);
        }
        catch (NoSuchMethodException e)
        {
            return;
        }
        keep.setAccessible(true);
        keep.invoke(null, groupId, msgIdHash, decided);
    }

    /** Whether a wake that {@code wakes} lets through goes to the contact of the member {@code memberKey}. */
    private static boolean woken(final Predicate<String> wakes, final String memberKey)
    {
        return (wakes == null) || wakes.test(memberKey);
    }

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
    private GroupMessage captionOfAFileToSend(final String words, final long sentTimestamp)
    {
        final GroupMessage file = ourFile(sentTimestamp);
        NgcGroupFileTransfer.markOutgoingPending(group, file.msg_id_hash);
        insertOwn(words, sentTimestamp + 1L);
        return file;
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
        m.msg_id_hash = String.format("%064X", 0xD40000L + FILES.incrementAndGet());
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

    /**
     * The device rule 7 reads: the group's privacy, Visible, the time this device first ran with the rule and the
     * first sight of each member as the test sets them, the rest as the app reads it.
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
                        case "firstSeenMs":
                            final Long seen = (args[1] == null) ? null : firstSights.get((String) args[1]);
                            return (seen == null) ? 0L : seen;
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

    /** toxcore's side of the sender: the words of each text of ours it took, marked when it woke the members away. */
    private static final class Wire implements GroupWholeSend.Wire
    {
        final List<String> events = new CopyOnWriteArrayList<>();
        private final AtomicLong ids = new AtomicLong(0x0B000020L);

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
