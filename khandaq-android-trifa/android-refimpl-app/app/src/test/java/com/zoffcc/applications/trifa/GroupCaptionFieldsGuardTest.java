package com.zoffcc.applications.trifa;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, "The mark"): the rows of a caption of ours that went in the fields
 * of its file's BEGIN, or that did not go with it, keep the id of their file's row and no message id of their own.
 * Such a row never goes as a text of the group: not from the outbox, not by Send again, not when its file is offered.
 * No serve sends it, it has no Edit and no 0x42 of its own, and the delete of its file for everyone takes it. It
 * stands as sent when its file's row has the hash of the bytes it went in, and as not sent otherwise, with no Send
 * again; it is in no count of the messages in transit, asks no sync of the history and is no work for the outbox gate.
 * Under rule 7 a caption whose rows are written only after its file's first BEGIN went without them takes the mark of
 * one that did not go, and so does one whose file sends no BEGIN: it stays with its file, whose first BEGIN carries
 * it, or, where rule 7 no longer decides for the file as that BEGIN goes or a row of the caption went as a text, it
 * goes as texts. A file of ours from before this device first ran with the switch on goes as before, its caption too,
 * but where a restore gave the file the way of its caption: the way on its line, a hash with none of the bytes it
 * names too, or, for a file with no way that a row of its caption names, the way of one that did not go; the rows of
 * the caption take their marks again, and each BEGIN of the file goes with no fields. A caption that waits for that
 * BEGIN changes in place within the room of its fields, and the preview of a send weighs a
 * caption in the rows the send writes it in. Every lookup of a row by its message id is listed here, and none finds
 * such a row. The switch is on for this process (GroupCaptionFields.sendOn), on the SQLite of Android with the app's
 * tables (AppSchemaForTest); toxcore is Tox below: one group of ours, connected, with two members besides us. What
 * rule 7 reads of the group, its privacy, Visible and the time this device first ran with the rule, is the test's
 * (GroupFileHolderServe.useForTest); this device first ran with the switch on a week before the files too; the rest is
 * the app's.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupCaptionFieldsGuardTest.Tox.class})
public class GroupCaptionFieldsGuardTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** The mark of a file's row whose caption went in the fields of its BEGIN: the SHA-256 of those bytes, in hex. */
    private static final String TAIL_HASH = "5b".repeat(32);
    private static final byte V1 = NgcGroupFileTransfer.VERSION_V1;
    private static final long MIB = 1024L * 1024L;
    /** A topic of a group (docs/DESIGN-group-topics.md 12.2). */
    private static final String TOPIC = "91afa260d5159acd";
    /** The key of the time this device first ran with the switch on in the profile's rows, in Unix seconds. */
    private static final String SWITCH_SINCE = "kqfcap_since";
    private static final long MEMBER = 6L;
    private static final long SECOND = 7L;
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();

    /**
     * Every lookup of a row of a group by its message id in the sources of the app (lookups), as the code says it and
     * as often as it does. A row with the mark has none of the constant ids among them but "", which the count of the
     * tray reads, as it reads the delivery of each row it finds (AirRepository.groupDelivery), and the ledger of what
     * we sent reads every id but that of a text that waits, and skips an id it cannot read (OwnSentLedger.backfill).
     * The rest look up the id of 4 bytes of a packet, of a member's row or of a conference, or nothing for an id
     * shorter than 8 hex digits.
     */
    private static final List<String> LOOKUPS = Arrays.asList(
            // Of a text that waits, of the line of an end, of no id at all, of "".
            "AirRepository.java: message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)",
            "AirRepository.java: message_id_toxEq(\"\")",
            "AirRepository.java: message_id_toxIsNull()",
            "GroupMessageListFragment.java: message_id_toxEq(AutoDeleteGroup.LINE_MARK)",
            "GroupWholeSend.java: message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)",
            "GroupWholeShown.java: \" WHERE `message_id_tox` = ? AND +`direction` = 1 AND\"",
            "HelperGroup.java: message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX)",
            "HelperGroup.java: message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX)",
            "HelperGroup.java: message_id_toxEq(PENDING_GROUP_MESSAGE_ID_TOX)",
            "MessageDeliveryWatchdog.java: message_id_toxEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)",
            "OwnSentLedger.java: message_id_toxNotEq(HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX)",
            // Of a packet, of a member's row, of a conference, or only of an id of 8 hex digits.
            "AutoDeleteGroup.java: message_id_toxEq(textId(anchorHex))",
            "GroupLiveSignature.java: message_id_toxEq(messageIdHex.toLowerCase(Locale.ROOT))",
            "GroupModerationRows.java: message_id_toxEq(id)",
            "GroupWholeRelayed.java: message_id_toxEq(id)",
            "GroupWrittenTime.java: message_id_toxEq(messageIdHex.toLowerCase(Locale.ROOT))",
            "HelperConference.java: message_id_toxEq(message_id_tox.toLowerCase())",
            "HelperGroup.java: message_id_toxEq(message_id_tox.toLowerCase())",
            "HelperGroup.java: message_id_toxEq(message_id_tox.toLowerCase())",
            "HelperGroup.java: message_id_toxEq(message_id_tox.toLowerCase())",
            "HelperGroup.java: message_id_toxEq(message_id_tox.toLowerCase(Locale.ROOT))",
            "HelperGroup.java: message_id_toxEq(entry.messageId)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperGroup.java: message_id_toxEq(message_id_tox)",
            "HelperMessageDelete.java: message_id_toxEq(messageIdHex)",
            "HelperMessageEdit.java: message_id_toxEq(messageIdHex)",
            "HelperMessageReaction.java: message_id_toxEq(messageIdHex)");
    /** A lookup of sorm by the column message_id_tox, read in a source without its comments and whitespace. */
    private static final Pattern BY_ID = Pattern.compile(
            "message_id_tox(?:WithId)?(?:Eq|NotEq|In|NotIn|IsNull|IsNotNull|Like|NotLike|Glob|NotGlob|Gt|Lt|Ge|Le"
            + "|Between)\\(");
    /** A statement of SQL in one string of a source that compares the column message_id_tox. */
    private static final Pattern STATEMENT = Pattern.compile(
            "\"[^\"\\n]*message_id_tox`?\\s*(?:(?:=|!=|<>)\\s*[?']|IN\\s*\\(|IS\\s+(?:NOT\\s+)?NULL|LIKE)[^\"\\n]*\"");

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private boolean wasStarted;
    private boolean sendWas;
    private Wire wire;
    private int appSelfConnection;
    private java.util.concurrent.Executor appWriter;
    private GroupResendSettle appSettle;
    private java.util.function.LongSupplier appClock;
    private java.util.function.BiConsumer<String, Long> appLook;
    private boolean appMarksRead;
    private boolean appMarksAsked;
    private String group;
    /** Our own key in the group, as toxcore gives it. */
    private String self;
    /** A time a minute ago, from which the tests date their rows. */
    private long start;
    /** What rule 7 reads of the group (GroupFileHolderServe.Device): private, not held Visible, as it starts. */
    private volatile boolean privateGroup = true;
    private volatile boolean visible = false;
    /** When this device first ran with the rule, in Unix seconds: a week before the files of the tests. */
    private volatile long ruleSince;
    /** The dates of the rows of captions the test wrote, each held until its file's offer (GroupCaptionHold). */
    private final List<Long> held = new ArrayList<>();

    @Before
    public void setUp() throws Exception
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(ForumTopicBook.SCHEMA_SQL);
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.prefs.edit().clear().commit();
        world.now = System.currentTimeMillis();
        GroupModeration.use(new GroupModeration(world));
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        ForumTopicPlaces.everythingGone();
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
        wire = new Wire();
        // The test's thread is the main one to Robolectric; the senders of the app run off it.
        GroupWholeSend.useForTest(wire, () -> false, null);
        appMarksRead = field("pendingSendsLoaded").getBoolean(null);
        appMarksAsked = asked().get();
        marksRead(true);

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x4E);
        chatId[31] = (byte) n;
        Tox.reset(4_200L + n, chatId);
        Tox.forgetTexts();
        Tox.privacy = PRIVATE;
        Tox.member(MEMBER, key("B6"), "Member");
        Tox.member(SECOND, key("C7"), "Second");
        final String id = HelperGroup.tox_group_by_groupnum__wrapper(Tox.group);
        assertNotNull(id);
        group = id.toLowerCase(Locale.ROOT);
        self = HelperGroup.tox_group_self_get_public_key__wrapper(Tox.group);
        assertNotNull(self);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Group";
        g.who_invited__tox_public_key_string = "";
        TrifaToxService.orma.insertIntoGroupDB(g);
        // No contact has the group's key: the friend lookup of a notification answers from its cache.
        MainActivity.cache_pubkey_fnum.put(group, -1L);
        MainActivity.cache_pubkey_fnum.put(group.toUpperCase(Locale.ROOT), -1L);

        start = System.currentTimeMillis() - 60_000L;
        ruleSince = start / 1000L - 7L * GroupFileHolderServe.DAY_SECONDS;
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(ruleSince));
        GroupFileHolderServe.useForTest(device());
        sendWas = GroupCaptionFields.sendOn;
        GroupCaptionFields.sendOn = true;
    }

    @After
    public void tearDown() throws Exception
    {
        stopTheResyncs();
        waitForThePasses();
        for (final long at : held)
        {
            GroupCaptionHold.drop(group, at);
        }
        GroupCaptionFields.sendOn = sendWas;
        GroupFileHolderServe.useForTest(null);
        field("pendingSendsLoaded").setBoolean(null, appMarksRead);
        asked().set(appMarksAsked);
        GroupWholeSend.useForTest(null, null, null);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        HelperGroup.group_resend_settle = appSettle;
        HelperGroup.group_resend_clock = appClock;
        HelperGroup.group_resend_look = appLook;
        OwnSentLedger.forgetRead();
        OwnSentLedger.writer = appWriter;
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        MainActivity.cache_pubkey_fnum.clear();
        ForumTopicPlaces.everythingGone();
        TrifaToxService.is_tox_started = wasStarted;
        Tox.reset(-1L, new byte[32]);
        Tox.forgetTexts();
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    // ---- never a text of the group ----

    /**
     * Rows of ours in the fields of their file's BEGIN and rows of a caption that did not go with its file: the group's
     * flush sends only the text of ours that waits with them. Neither the offer of their files, with the hold of the
     * batch or without one, nor Send again sends any of them, and they keep their mark.
     */
    @Test(timeout = 30_000L)
    public void rows_of_ours_in_the_fields_or_that_did_not_go_never_go_as_texts_of_the_group() throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4101.jpg", start, TAIL_HASH);
        final List<GroupMessage> rows = mark(caption(inFields, "Words of the fields"), inFields);
        final GroupMessage notGone = ourFile("IMG_4102.jpg", start + 10_000L, "");
        final List<GroupMessage> lost = mark(caption(notGone, "Words that did not go"), notGone);
        ownText("Later", start + 20_000L, PENDING, null);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("only the text of ours that waits", Collections.singletonList("Later"), wire.events);

        final AtomicInteger released = new AtomicInteger();
        waitingCaption(inFields, "Words of the fields", datesOf(rows), released::incrementAndGet);
        OutgoingAttachmentQueue.groupFileOffered(group, inFields.msg_id_hash);
        OutgoingAttachmentQueue.groupFileOffered(group, notGone.msg_id_hash);
        final Context app = RuntimeEnvironment.getApplication();
        MessageDeliveryRetryHelper.retryGroupMessage(app, fresh(rows.get(0)));
        MessageDeliveryRetryHelper.retryGroupMessage(app, fresh(lost.get(0)));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("none of them", Collections.singletonList("Later"), wire.events);
        assertEquals("none to toxcore", Collections.emptyList(), Tox.texts());
        assertEquals("what waited for the caption went on", 1, released.get());
        assertMarked(rows, inFields);
        assertMarked(lost, notGone);
    }

    /**
     * Such rows have no serve, no Edit and no 0x42 of their own, and chosen alone they are deleted on this device
     * alone. A text of ours that went and was confirmed has each, as before.
     */
    @Test(timeout = 30_000L)
    public void rows_of_ours_in_the_fields_have_no_serve_no_edit_and_no_delete_of_their_own() throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4111.jpg", start, TAIL_HASH);
        final List<GroupMessage> rows = marked(inFields, "Words of the fields", "and more of them");
        final GroupMessage notGone = ourFile("IMG_4112.jpg", start + 10_000L, "");
        final List<GroupMessage> lost = marked(notGone, "Words that did not go");
        final long now = System.currentTimeMillis();
        final List<GroupMessage> all = new ArrayList<>(rows);
        all.addAll(lost);
        for (final GroupMessage row : all)
        {
            assertFalse("no serve sends it", NgcHistoryServePolicy.isServable(row));
            assertEquals("no Edit", HelperMessageEdit.EditWay.NONE, HelperMessageEdit.groupEditWayHere(row, now));
            assertNull("no 0x42 names it", HelperMessageDelete.ownGroupDeletePacket(row, now / 1000L));
        }
        assertEquals("chosen alone, deleted here alone", HelperMessageDelete.GroupDeleteReach.FOR_ME,
                     HelperMessageDelete.groupDeleteReach(rows));
        assertEquals(HelperMessageDelete.GroupDeleteReach.FOR_ME, HelperMessageDelete.groupDeleteReach(lost));

        final GroupMessage went = ownText("Went", start + 20_000L, "0a0b0c0d", null);
        went.sync_confirmations = 1;
        assertTrue("as before", NgcHistoryServePolicy.isServable(went));
        assertEquals(HelperMessageEdit.EditWay.PACKET, HelperMessageEdit.groupEditWayHere(went, now));
        assertNotNull(HelperMessageDelete.ownGroupDeletePacket(went, now / 1000L));
        assertEquals(HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE,
                     HelperMessageDelete.groupDeleteReach(Collections.singletonList(went)));
    }

    /**
     * Our file chosen with the rows of its caption in its fields, or with those of one that did not go with it, is
     * deleted for everyone: the 0x42 of the file takes its caption at every member. Rows of the caption of another file
     * chosen with it are not.
     */
    @Test(timeout = 30_000L)
    public void our_file_and_the_rows_of_its_caption_are_deleted_for_everyone_together() throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4121.jpg", start, TAIL_HASH);
        final List<GroupMessage> rows = marked(inFields, "Words of the fields", "and more of them");
        final GroupMessage notGone = ourFile("IMG_4122.jpg", start + 10_000L, "");
        final List<GroupMessage> lost = marked(notGone, "Words that did not go");
        assertEquals("the file alone, as before", HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE,
                     HelperMessageDelete.groupDeleteReach(Collections.singletonList(inFields)));
        assertEquals("the 0x42 of the file takes its caption", HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE,
                     HelperMessageDelete.groupDeleteReach(with(inFields, rows)));
        assertEquals(HelperMessageDelete.GroupDeleteReach.FOR_EVERYONE,
                     HelperMessageDelete.groupDeleteReach(with(notGone, lost)));
        assertEquals("the rows of another file's caption", HelperMessageDelete.GroupDeleteReach.FOR_ME,
                     HelperMessageDelete.groupDeleteReach(with(inFields, lost)));
    }

    /**
     * Under rule 7 a caption whose rows its batch could not write is written at its file's offer, after the file's
     * first BEGIN went without it: its rows take the mark of a caption that did not go and stand as not sent, and none
     * goes as a text of the group, at that offer or after it. What waited for it goes on.
     */
    @Test(timeout = 30_000L)
    public void under_rule_7_a_caption_written_after_its_file_s_first_begin_does_not_go() throws Exception
    {
        final GroupMessage file = ourFile("IMG_4131.jpg", start, "");
        final AtomicInteger released = new AtomicInteger();
        waitingCaption(file, "Salam", new ArrayList<Long>(), released::incrementAndGet);
        held.add(file.sent_timestamp + 1L);
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        assertEquals("no text of the group", Collections.emptyList(), wire.events);
        assertEquals("none to toxcore", Collections.emptyList(), Tox.texts());
        final List<GroupMessage> rows = textsAfter(file);
        assertEquals("its row", Collections.singletonList("Salam"), textsOf(rows));
        assertMarked(rows, file);
        assertEquals("not sent", MessageStatusHelper.OutgoingStatus.FAILED,
                     MessageStatusHelper.resolveGroupOutgoing(rows.get(0)));
        assertEquals("what waited for it went on", 1, released.get());
        OutgoingAttachmentQueue.groupFileOffered(group, file.msg_id_hash);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nor after", Collections.emptyList(), wire.events);
        assertEquals(1, textsAfter(file).size());
    }

    /**
     * Such a caption goes outside rule 7 as texts of the group at its file's offer, and with the switch off as its rows
     * with the wake of its file, as before.
     */
    @Test(timeout = 30_000L)
    public void outside_rule_7_or_with_the_switch_off_such_a_caption_goes_as_before() throws Exception
    {
        final AtomicInteger released = new AtomicInteger();
        privateGroup = false;
        final GroupMessage open = ourFile("IMG_4141.jpg", start, "");
        waitingCaption(open, "Public", new ArrayList<Long>(), released::incrementAndGet);
        OutgoingAttachmentQueue.groupFileOffered(group, open.msg_id_hash);
        assertEquals("outside the rule, a text of the group", Collections.singletonList("Public"), Tox.texts());

        privateGroup = true;
        GroupCaptionFields.sendOn = false;
        final GroupMessage off = ourFile("IMG_4142.jpg", start + 10_000L, null);
        waitingCaption(off, "Off", new ArrayList<Long>(), released::incrementAndGet);
        held.add(off.sent_timestamp + 1L);
        OutgoingAttachmentQueue.groupFileOffered(group, off.msg_id_hash);
        assertEquals("with the switch off, its rows with the wake of its file",
                     Collections.singletonList("Off (wakes)"), wire.events);
        assertEquals(2, released.get());
    }

    /**
     * Under rule 7 the caption of a file of ours that sent no BEGIN stays with the file once it no longer waits for the
     * file's offer (OutgoingAttachmentQueue.captionWaitsFor), the file no longer to go: as its watcher lets it go in
     * this run (the file failed, or stood still), and after a restart, with no hold of the run. Its rows take the mark
     * of a caption that did not go and stand as not sent, with no Send again, and none goes as a text of the group.
     * The Send again of the file sends its first BEGIN with them in its fields, and they stand as sent.
     */
    @Test(timeout = 30_000L)
    public void under_rule_7_a_caption_whose_file_sent_no_begin_stays_with_it_and_its_first_begin_carries_it()
            throws Exception
    {
        final GroupMessage failed = ourFile("IMG_4201.jpg", start, null);
        final List<GroupMessage> rows = caption(failed, "Words that stay with their photo");
        final AtomicInteger released = new AtomicInteger();
        waitingCaption(failed, "Words that stay with their photo", datesOf(rows), released::incrementAndGet);
        assertFalse("it waits no more", OutgoingAttachmentQueue.captionWaitsFor(Tox.group, fresh(failed)));
        letGo(failed);

        final GroupMessage restarted = ourFile("IMG_4202.jpg", start + 10_000L, null);
        final List<GroupMessage> earlier = caption(restarted, "Words of a run before");
        dropHolds(earlier);
        HelperGroup.flush_pending_group_messages(group);

        assertEquals("no text of the group", Collections.emptyList(), wire.events);
        assertEquals("none to toxcore", Collections.emptyList(), Tox.texts());
        assertEquals("what waited for it went on", 1, released.get());
        for (final GroupMessage file : Arrays.asList(failed, restarted))
        {
            final List<GroupMessage> stayed = textsAfter(file);
            assertEquals(1, stayed.size());
            assertMarked(stayed, file);
            assertNull("no BEGIN went", fresh(file).begin_caption);
            assertEquals("not sent", MessageStatusHelper.OutgoingStatus.FAILED,
                         MessageStatusHelper.resolveGroupOutgoing(stayed.get(0)));
            assertFalse("no Send again", MessageDeliveryRetryHelper.canRetryGroup(stayed.get(0)));
        }

        final GroupMessage again = fresh(failed);
        final byte[] begin = NgcGroupFileTransfer.beginPacketFor(again, NgcHskStore.fromHex(again.msg_id_hash),
                                                                 again.filesize,
                                                                 (int) LargeFileRules.chunks(again.filesize), V1, "",
                                                                 false);
        assertNotNull("its first BEGIN goes", begin);
        final BeginFields.Caption fields = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("with its caption in its fields", fields);
        assertEquals(textsOf(rows), utf8(fields.messages));
        assertEquals("its file keeps the hash of their bytes", 64, fresh(failed).begin_caption.length());
        assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT,
                     MessageStatusHelper.resolveGroupOutgoing(fresh(rows.get(0))));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nor after", Collections.emptyList(), wire.events);
    }

    /**
     * Such a caption goes as texts of the group, as before, with the switch off and where rule 7 does not decide for
     * its file, and its rows keep no mark. So does the caption of a send none of whose files was written: it has no
     * file to stay with, and goes as a text (docs/LONG-TEXTS.md 7.1). Green before the level too.
     */
    @Test(timeout = 30_000L)
    public void with_the_switch_off_outside_rule_7_or_with_no_file_such_a_caption_goes_as_texts_as_before()
            throws Exception
    {
        GroupCaptionFields.sendOn = false;
        final GroupMessage off = ourFile("IMG_4211.jpg", start, null);
        final List<GroupMessage> offRows = caption(off, "Off");
        dropHolds(offRows);
        HelperGroup.flush_pending_group_messages(group);

        GroupCaptionFields.sendOn = true;
        privateGroup = false;
        final GroupMessage open = ourFile("IMG_4212.jpg", start + 10_000L, null);
        final List<GroupMessage> openRows = caption(open, "Public");
        dropHolds(openRows);
        HelperGroup.flush_pending_group_messages(group);

        privateGroup = true;
        MediaSendPreviewHelper.sendGroupCaption(RuntimeEnvironment.getApplication(), group, "Alone", 0L, null);
        final List<String> went = new ArrayList<>();
        for (final String event : wire.events)
        {
            went.add(event.replace(" (wakes)", ""));
        }
        assertEquals(Arrays.asList("Off", "Public", "Alone"), went);
        for (final GroupMessage row : with(off, offRows))
        {
            assertNull("no mark", fresh(row).begin_caption);
        }
        for (final GroupMessage row : with(open, openRows))
        {
            assertNull(fresh(row).begin_caption);
        }
    }

    /**
     * A caption that stayed with its file goes as texts of the group where rule 7 no longer decides for the file as its
     * first BEGIN goes: that BEGIN has no fields, the file's row keeps "", and the rows wait again, go once each and
     * stand as sent.
     */
    @Test(timeout = 30_000L)
    public void a_caption_that_stayed_with_its_file_goes_as_texts_where_rule_7_no_longer_decides_at_its_first_begin()
            throws Exception
    {
        final GroupMessage file = ourFile("IMG_4231.jpg", start, null);
        final List<GroupMessage> rows = caption(file, "Words that stayed with their photo");
        dropHolds(rows);
        HelperGroup.flush_pending_group_messages(group);
        assertMarked(rows, file);
        assertEquals("none went yet", Collections.emptyList(), wire.events);

        visible = true;
        final byte[] begin = beginOf(file);
        assertNotNull("its first BEGIN goes", begin);
        assertNull("with no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("its file's row keeps the way of texts", "", fresh(file).begin_caption);
        waitForThePasses();
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("its rows as texts of the group", textsOf(rows), went());
        for (final GroupMessage row : rows)
        {
            final GroupMessage now = fresh(row);
            assertNull("with no mark", now.begin_caption);
            assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT,
                         MessageStatusHelper.resolveGroupOutgoing(now));
        }
        assertNotNull(beginOf(file));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("once each", rows.size(), wire.events.size());
    }

    /**
     * Where rule 7 decides for the file as its first BEGIN goes, a caption of which a row went as a text goes as texts
     * of the group, whole: that BEGIN has no fields, the file's row keeps "", and a row of it that stayed with the file
     * waits again, goes once and stands as sent. The row that went stays as it went.
     */
    @Test(timeout = 30_000L)
    public void a_caption_of_which_a_row_went_as_a_text_goes_as_texts_with_the_rows_that_stayed() throws Exception
    {
        final GroupMessage file = ourFile("IMG_4261.jpg", start, null);
        final GroupMessage gone = ownText("Words that went as a text", start + 1L, "0a0b0c0d", null);
        final GroupMessage stayed = ownText("Words that stayed with their photo", start + 2L, "",
                                            Long.toString(file.id));

        final byte[] begin = beginOf(file);
        assertNotNull("its first BEGIN goes", begin);
        assertNull("with no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("its file's row keeps the way of texts", "", fresh(file).begin_caption);
        waitForThePasses();
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("the row that stayed goes as a text of the group",
                     Collections.singletonList("Words that stayed with their photo"), went());
        final GroupMessage now = fresh(stayed);
        assertNull("with no mark", now.begin_caption);
        assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT, MessageStatusHelper.resolveGroupOutgoing(now));
        assertEquals("the row that went stays as it went", "0a0b0c0d", fresh(gone).message_id_tox);
        assertNotNull(beginOf(file));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("once", 1, wire.events.size());
    }

    /**
     * A caption of a file of ours from before this device first ran with the switch on goes as before: an edit of it
     * changes as a text does; it goes as texts of the group once it no longer waits for its file's offer, and when its
     * rows are written at that offer, with no mark; the file's first BEGIN has no fields and its row keeps "". The
     * caption of a file of that time or after stays with its file.
     */
    @Test(timeout = 30_000L)
    public void a_caption_of_a_file_from_before_the_switch_goes_as_texts_as_before() throws Exception
    {
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(start / 1000L + 30L));
        final List<GroupMessage> nine = caption(ourFile("IMG_4241.jpg", start, null), "a".repeat(12_266));
        assertEquals(9, nine.size());
        assertEquals("an edit past the room of the fields changes as a text does", HelperMessageEdit.SaveOutcome.SAVED,
                     save(nine.get(8), "b".repeat(1_291)));
        assertEquals("b".repeat(1_291), fresh(nine.get(8)).text);

        final GroupMessage before = ourFile("IMG_4242.jpg", start + 10_000L, null);
        final List<GroupMessage> rows = caption(before, "Words of a file from before");
        dropHolds(rows);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("as texts of the group", textsOf(rows), went());
        assertNull("with no mark", fresh(rows.get(0)).begin_caption);
        final byte[] begin = beginOf(before);
        assertNotNull("its first BEGIN goes", begin);
        assertNull("with no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("", fresh(before).begin_caption);

        final GroupMessage offered = ourFile("IMG_4243.jpg", start + 20_000L, "");
        final AtomicInteger released = new AtomicInteger();
        waitingCaption(offered, "Salam", new ArrayList<Long>(), released::incrementAndGet);
        held.add(offered.sent_timestamp + 1L);
        OutgoingAttachmentQueue.groupFileOffered(group, offered.msg_id_hash);
        assertEquals("written at its offer, as texts too", Arrays.asList("Words of a file from before", "Salam"),
                     went());
        assertNull(textsAfter(offered).get(0).begin_caption);
        assertEquals(1, released.get());

        final GroupMessage after = ourFile("IMG_4244.jpg", start + 40_000L, null);
        final List<GroupMessage> stays = caption(after, "Words of a file of the switch");
        dropHolds(stays);
        HelperGroup.flush_pending_group_messages(group);
        assertMarked(stays, after);
        assertEquals("no text more", 2, wire.events.size());
    }

    /**
     * The time this device first ran with the switch on is kept once in the profile's rows, in Unix seconds: by the
     * first start of a profile with the switch on, or by the first BEGIN of ours that weighs it, and again when what is
     * kept reads as no time; a start with the switch off keeps none. A file of ours of an earlier time goes as before.
     */
    @Test(timeout = 30_000L)
    public void the_time_this_device_first_ran_with_the_switch_on_is_kept_once() throws Exception
    {
        HelperMessageDelete.G_OPTS_ROWS.remove(SWITCH_SINCE);
        GroupCaptionFields.sendOn = false;
        GroupCaptionFields.start();
        assertNull("a start with the switch off keeps none", HelperGeneric.get_g_opts(SWITCH_SINCE));
        GroupCaptionFields.sendOn = true;
        final long before = System.currentTimeMillis() / 1000L;
        GroupCaptionFields.start();
        final String first = HelperGeneric.get_g_opts(SWITCH_SINCE);
        assertNotNull("the first start with it on keeps it", first);
        assertTrue(first, (Long.parseLong(first) >= before)
                          && (Long.parseLong(first) <= System.currentTimeMillis() / 1000L));
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(ruleSince));
        GroupCaptionFields.start();
        assertEquals("kept once", Long.toString(ruleSince), HelperGeneric.get_g_opts(SWITCH_SINCE));
        HelperGeneric.set_g_opts(SWITCH_SINCE, "soon");
        GroupCaptionFields.start();
        assertTrue("kept again", Long.parseLong(HelperGeneric.get_g_opts(SWITCH_SINCE)) >= before);

        HelperMessageDelete.G_OPTS_ROWS.remove(SWITCH_SINCE);
        final GroupMessage file = ourFile("IMG_4251.jpg", start, null);
        caption(file, "Words of a file from before");
        final byte[] begin = beginOf(file);
        assertNotNull("its first BEGIN goes", begin);
        assertNotNull("kept by the first BEGIN that weighs it", HelperGeneric.get_g_opts(SWITCH_SINCE));
        assertNull("the file, of an earlier time, as before: no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("", fresh(file).begin_caption);
    }

    // ---- how they stand ----

    /**
     * A row in the fields of its file's BEGIN stands as sent and one that did not go with its file as not sent, the
     * group connected or not, and neither has Send again however long it stood unconfirmed. A text of ours that waits
     * and one that went stand as before.
     */
    @Test(timeout = 30_000L)
    public void a_row_in_the_fields_stands_as_sent_and_one_that_did_not_go_as_not_sent_with_no_send_again()
            throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4151.jpg", start, TAIL_HASH);
        final GroupMessage row = marked(inFields, "Words of the fields").get(0);
        final GroupMessage notGone = ourFile("IMG_4152.jpg", start + 10_000L, "");
        final GroupMessage lost = marked(notGone, "Words that did not go").get(0);
        assertEquals("in its file's fields", MessageStatusHelper.OutgoingStatus.SENT,
                     MessageStatusHelper.resolveGroupOutgoing(row));
        assertEquals("did not go with its file", MessageStatusHelper.OutgoingStatus.FAILED,
                     MessageStatusHelper.resolveGroupOutgoing(lost));
        for (final boolean connected : new boolean[]{true, false})
        {
            assertEquals(AirConversationModel.EntryStatus.SENT, AirTranscript.groupStatus(row, connected));
            assertEquals(AirConversationModel.EntryStatus.FAILED, AirTranscript.groupStatus(lost, connected));
        }
        assertFalse("no Send again", MessageDeliveryRetryHelper.canRetryGroup(row));
        assertFalse(MessageDeliveryRetryHelper.canRetryGroup(lost));

        final GroupMessage waits = ownText("Waits", start + 20_000L, PENDING, null);
        final GroupMessage went = ownText("Went", start + 21_000L, "0a0b0c0d", null);
        assertEquals("as before", MessageStatusHelper.OutgoingStatus.SENDING,
                     MessageStatusHelper.resolveGroupOutgoing(waits));
        assertEquals(AirConversationModel.EntryStatus.SENDING, AirTranscript.groupStatus(waits, true));
        assertEquals(AirConversationModel.EntryStatus.TRANSIT, AirTranscript.groupStatus(waits, false));
        assertEquals(MessageStatusHelper.OutgoingStatus.SENT, MessageStatusHelper.resolveGroupOutgoing(went));
        assertEquals(AirConversationModel.EntryStatus.SENT, AirTranscript.groupStatus(went, true));
        assertTrue("not confirmed for its time", MessageDeliveryRetryHelper.canRetryGroup(went));
    }

    /**
     * No count of the messages in transit has a row in the fields or one that did not go: the tray of the group counts
     * the text of ours that waits alone. The list of chats marks a row in the fields as sent, and one that did not go
     * with no mark, as a file of ours that did not go.
     */
    @Test(timeout = 30_000L)
    public void no_count_of_the_messages_in_transit_has_these_rows() throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4161.jpg", start, TAIL_HASH);
        final GroupMessage row = marked(inFields, "Words of the fields").get(0);
        final GroupMessage notGone = ourFile("IMG_4162.jpg", start + 10_000L, "");
        final GroupMessage lost = marked(notGone, "Words that did not go").get(0);
        ownText("Waits", start + 20_000L, PENDING, null);
        final Map<String, Integer> counts = AirRepository.groupTransitCounts(RuntimeEnvironment.getApplication());
        assertEquals("the text of ours that waits alone", Integer.valueOf(1), counts.get(group));
        assertEquals("sent", AirModel.Delivery.SENT, AirRepository.groupDelivery(row));
        assertNull("no mark", AirRepository.groupDelivery(lost));
    }

    /**
     * Rows in the fields and rows that did not go are no work for the outbox gate and ask no sync of the history,
     * however long they stand unconfirmed. Nor do they take the place of a text of ours that went in what the watchdog
     * and the gate read: one not confirmed after 44 of them is work, and its group is asked that sync, as before.
     */
    @Test(timeout = 30_000L)
    public void these_rows_ask_no_sync_of_the_history_and_are_no_work_for_the_outbox_gate() throws Exception
    {
        final GroupMessage inFields = ourFile("IMG_4171.jpg", start, TAIL_HASH);
        marked(inFields, "Words of the fields");
        final GroupMessage notGone = ourFile("IMG_4172.jpg", start + 10_000L, "");
        marked(notGone, "Words that did not go");
        assertFalse("no work for the outbox gate", HelperGroup.outbox_group_work_pending());
        watchTheUnconfirmed();
        assertEquals("no sync of the history asked", 0, resyncs());

        for (int f = 0; f < 3; f++)
        {
            final GroupMessage file = ourFile("IMG_418" + f + ".jpg", start + 20_000L + 1_000L * f, TAIL_HASH);
            for (int j = 0; j < 14; j++)
            {
                ownText("Part " + j, file.sent_timestamp + 1L + j, "", Long.toString(file.id));
            }
        }
        ownText("Went", start + 30_000L, "0a0b0c0d", null);
        assertTrue("a text of ours that went, not confirmed", HelperGroup.outbox_group_work_pending());
        watchTheUnconfirmed();
        assertEquals("its group asked that sync", 1, resyncs());
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, Not sent; docs/PROFILE-BACKUP.md 4.7): a backup without the
     * way of a caption, as every backup was before it, made a day ago from a photo of ours whose caption did not go
     * with it: the restore writes the row of the caption as a text of ours with no id of its own. It stands on its
     * clock however long ago it was written; the bind of a group text offers no Retry, and no menu offers Send again
     * for a text. The helper canRetryGroup, of the old bind, says yes, and neither its retryGroupMessage nor the flush
     * of the group sends the row.
     */
    @Test(timeout = 30_000L)
    public void a_caption_restored_without_its_way_stands_on_its_clock_and_nothing_sends_it() throws Exception
    {
        final GroupMessage row = restored(false).get(1);
        assertNull("no mark", row.begin_caption);
        assertEquals("no id of its own", "", row.message_id_tox);
        assertEquals("on its clock", MessageStatusHelper.OutgoingStatus.SENDING,
                     MessageStatusHelper.resolveGroupOutgoing(row));
        assertEquals(AirConversationModel.EntryStatus.SENDING, AirTranscript.groupStatus(row, true));
        assertTrue("the helper canRetryGroup of the old bind says yes", MessageDeliveryRetryHelper.canRetryGroup(row));
        MessageDeliveryRetryHelper.retryGroupMessage(RuntimeEnvironment.getApplication(), fresh(row));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nothing goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertEquals("still on its clock", MessageStatusHelper.OutgoingStatus.SENDING,
                     MessageStatusHelper.resolveGroupOutgoing(fresh(row)));
    }

    /**
     * The same backup with the way of each caption (captionWay, captionOf): the row of the caption that did not go
     * takes the mark of one that did not go with its file again. It stands as not sent, the group connected or not,
     * with no Retry or Send again (the helper canRetryGroup says no), and nothing sends it.
     */
    @Test(timeout = 30_000L)
    public void a_caption_restored_with_its_way_stands_as_not_sent_with_no_send_again() throws Exception
    {
        final List<GroupMessage> rows = restored(true);
        final GroupMessage notGone = rows.get(0);
        final GroupMessage row = rows.get(1);
        assertEquals("the row names its file", Long.toString(notGone.id), row.begin_caption);
        assertEquals("no id of its own", "", row.message_id_tox);
        assertEquals("not sent", MessageStatusHelper.OutgoingStatus.FAILED,
                     MessageStatusHelper.resolveGroupOutgoing(row));
        for (final boolean connected : new boolean[]{true, false})
        {
            assertEquals(AirConversationModel.EntryStatus.FAILED, AirTranscript.groupStatus(row, connected));
        }
        assertFalse("the helper canRetryGroup says no", MessageDeliveryRetryHelper.canRetryGroup(row));
        MessageDeliveryRetryHelper.retryGroupMessage(RuntimeEnvironment.getApplication(), fresh(row));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nothing goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertMarked(Collections.singletonList(row), notGone);
    }

    /**
     * The same backup: the file whose caption went in the fields keeps the hash on its line as the way of its caption,
     * with none of the bytes it names, which no backup carries, and the row of that caption names its file again. It
     * stands as sent, the group connected or not, with no Retry, Send again or Edit (the helper canRetryGroup says
     * no); a reply or a reaction to it goes to its file, a reply to the file quotes no word of it
     * (ChatReplyPreviewController), and the delete of its file takes it. Neither the helper retryGroupMessage nor the
     * flush of the group sends it.
     */
    @Test(timeout = 30_000L)
    public void a_caption_restored_with_the_hash_of_its_fields_stands_as_sent_and_nothing_sends_it() throws Exception
    {
        final List<GroupMessage> rows = restored(true);
        final GroupMessage inFields = rows.get(2);
        final GroupMessage row = rows.get(3);
        assertEquals("the hash kept as the way", TAIL_HASH, inFields.begin_caption);
        assertNull("none of its bytes", HelperGeneric.get_g_opts(GroupCaptionFields.PREFIX + inFields.id));
        assertEquals("the row names its file", Long.toString(inFields.id), row.begin_caption);
        assertEquals("no id of its own", "", row.message_id_tox);
        assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT, MessageStatusHelper.resolveGroupOutgoing(row));
        for (final boolean connected : new boolean[]{true, false})
        {
            assertEquals(AirConversationModel.EntryStatus.SENT, AirTranscript.groupStatus(row, connected));
        }
        assertFalse("the helper canRetryGroup says no", MessageDeliveryRetryHelper.canRetryGroup(row));
        assertEquals("no Edit", HelperMessageEdit.EditWay.NONE,
                     HelperMessageEdit.groupEditWay(row, System.currentTimeMillis()));
        final GroupMessage itsFile = GroupBeginCaption.fileOf(row);
        assertNotNull("a reply or a reaction to it goes to its file", itsFile);
        assertEquals(inFields.id, itsFile.id);
        assertTrue("a reply to its file quotes no word of it", GroupBeginCaption.isCaptionRow(row));
        final List<GroupMessage> taken = GroupBeginCaption.rowsOf(fresh(inFields));
        assertEquals("the delete of its file takes it", 1, taken.size());
        assertEquals(row.id, taken.get(0).id);
        MessageDeliveryRetryHelper.retryGroupMessage(RuntimeEnvironment.getApplication(), fresh(row));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nothing goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertMarked(Collections.singletonList(row), inFields);
    }

    /** With the switch off a backup with the way of a caption is restored as one without it, as today. */
    @Test(timeout = 30_000L)
    public void with_the_switch_off_a_caption_restored_with_its_way_stands_as_today() throws Exception
    {
        GroupCaptionFields.sendOn = false;
        final List<GroupMessage> rows = restored(true);
        assertNull("the file as today", rows.get(0).begin_caption);
        assertNull("its caption as today", rows.get(1).begin_caption);
        assertEquals(MessageStatusHelper.OutgoingStatus.SENDING, MessageStatusHelper.resolveGroupOutgoing(rows.get(1)));
        assertTrue(MessageDeliveryRetryHelper.canRetryGroup(rows.get(1)));
    }

    /**
     * After a restore with the switch on, on a device that first ran with it as the restore ended (kqfcap_since, set
     * here as such a device has it: after the files of the backup), a file of ours whose caption went in the fields of
     * its BEGIN keeps the hash on its line as its way, with none of the bytes it names, and the row of its caption its
     * mark: it stands as sent. The file goes again, its bytes here: to the member that asks for its chunk
     * (NgcGroupFileTransfer.sendGroupFileChunkedSelective) and by its Send again (sendGroupFileChunked, where the
     * person's Send again of a file ends), each its BEGIN with no fields, then its chunk, as a file of ours from before
     * the switch goes (GroupCaptionFields.begin). No text goes, and the rows keep their marks.
     */
    @Test(timeout = 90_000L)
    public void after_a_restore_a_file_whose_caption_went_in_the_fields_goes_to_a_request_and_by_send_again()
            throws Exception
    {
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(System.currentTimeMillis() / 1000L));
        firstSeenAWeekAgo(MEMBER);
        final List<GroupMessage> rows = restoredInTheFields();
        final GroupMessage asked = rows.get(0);
        final GroupMessage again = rows.get(2);
        for (final GroupMessage file : Arrays.asList(asked, again))
        {
            assertEquals("the hash kept as the way", TAIL_HASH, file.begin_caption);
            assertNull("none of its bytes", HelperGeneric.get_g_opts(GroupCaptionFields.PREFIX + file.id));
        }
        assertMarked(Collections.singletonList(rows.get(1)), asked);
        assertMarked(Collections.singletonList(rows.get(3)), again);
        NgcGroupFileTransfer.sendGroupFileChunkedSelective(fresh(asked), MEMBER, new boolean[]{true});
        assertWentWhole("to the member that asked", asked);
        NgcGroupFileTransfer.sendGroupFileChunked(fresh(again));
        assertWentWhole("by Send again", again);
        assertMarked(Collections.singletonList(rows.get(1)), asked);
        assertMarked(Collections.singletonList(rows.get(3)), again);
        for (final GroupMessage row : Arrays.asList(rows.get(1), rows.get(3)))
        {
            assertEquals("sent", MessageStatusHelper.OutgoingStatus.SENT,
                         MessageStatusHelper.resolveGroupOutgoing(fresh(row)));
        }
        assertEquals("the ways as they came", TAIL_HASH, fresh(asked).begin_caption);
        assertEquals(TAIL_HASH, fresh(again).begin_caption);
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("no text goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
    }

    /**
     * The trap of a restore: a row of a caption that keeps its mark under a file whose row keeps no way would go as a
     * text of the group at the first BEGIN of that file, as the caption of a file from before the switch does
     * (GroupCaptionFields, the way of texts). After a restore the row of a caption in the fields keeps its mark
     * through that BEGIN, which goes with no fields to the member that asks, and no text goes, by the flush of the
     * group either.
     */
    @Test(timeout = 90_000L)
    public void after_a_restore_the_first_begin_of_a_file_in_the_fields_sends_no_text_of_its_caption() throws Exception
    {
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(System.currentTimeMillis() / 1000L));
        firstSeenAWeekAgo(MEMBER);
        final List<GroupMessage> rows = restoredInTheFields("8a", "8b");
        final GroupMessage asked = rows.get(0);
        NgcGroupFileTransfer.sendGroupFileChunkedSelective(fresh(asked), MEMBER, new boolean[]{true});
        assertWentWhole("to the member that asked", asked);
        assertTrue("the row keeps its mark after the first BEGIN of its file",
                   GroupBeginCaption.isCaptionRow(fresh(rows.get(1))));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("no text goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertMarked(Collections.singletonList(rows.get(1)), asked);
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4, One way a file): a file of ours from before this device
     * first ran with the switch on (its time before since, GroupCaptionFields.fromBefore), as each file of a restored
     * backup is, whose row keeps the hash of the bytes its caption went in and none of those bytes, as a restore
     * leaves it: its BEGIN goes, with no fields. With bytes of another hash kept none goes; nor, for a file not from
     * before, whose bytes this device kept as its first BEGIN went, without them (GroupCaptionFieldsTest), rather than
     * a tail its author's signature and its members' marks do not know. The way of the file stays.
     */
    @Test(timeout = 30_000L)
    public void a_file_from_before_with_a_hash_and_none_of_its_bytes_goes_with_no_fields() throws Exception
    {
        final GroupMessage file = restoredInTheFields("8c", "8d").get(0);
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).begin_caption(TAIL_HASH).execute();
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(System.currentTimeMillis() / 1000L));
        BeginTail.forgetAll();
        final byte[] begin = beginOf(file);
        assertNotNull("from before, with a hash and none of its bytes: its BEGIN goes", begin);
        assertNull("with no fields", BeginFields.ofBegin(begin, begin.length));
        final String key = GroupCaptionFields.PREFIX + file.id;
        final byte[] other = new byte[40];
        Arrays.fill(other, (byte) 0x5c);
        HelperGeneric.set_g_opts(key, Base64.getEncoder().encodeToString(other));
        BeginTail.forgetAll();
        assertTrue("with bytes of another hash kept: none goes", beginOf(file) == null);
        HelperGeneric.del_g_opts(key);
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(ruleSince));
        BeginTail.forgetAll();
        assertTrue("not from before: none goes without its bytes", beginOf(file) == null);
        assertEquals("the way of the file as it was", TAIL_HASH, fresh(file).begin_caption);
    }

    /**
     * The edge of from before: the time of a file (GroupFileHolderServe.ownTs) before since, strictly
     * (GroupCaptionFields.fromBefore). A file of ours whose row keeps a hash and none of its bytes, at since, sends no
     * BEGIN without its bytes; a second before since, its BEGIN goes, with no fields.
     */
    @Test(timeout = 30_000L)
    public void a_file_at_since_sends_no_begin_without_its_bytes_and_one_a_second_before_goes_with_no_fields()
            throws Exception
    {
        final GroupMessage file = restoredInTheFields("9a", "9b").get(0);
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).begin_caption(TAIL_HASH).execute();
        final long at = GroupFileHolderServe.ownTs(fresh(file));
        assertTrue("the time of the file", at > 0L);
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(at));
        BeginTail.forgetAll();
        assertTrue("at since: none goes without its bytes", beginOf(file) == null);
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(at + 1L));
        BeginTail.forgetAll();
        final byte[] begin = beginOf(file);
        assertNotNull("a second before since: its BEGIN goes", begin);
        assertNull("with no fields", BeginFields.ofBegin(begin, begin.length));
    }

    /**
     * A backup made while a caption of ours waited for the first BEGIN of its file under rule 7: the row of the caption
     * keeps the mark of one that did not go, and the line of the file no way. The restore gives that file the way "":
     * the row stands as not sent, the group connected or not, with no Retry, Send again or Edit (the helper
     * canRetryGroup says no); a reply to it goes to its file, and a reply to the file quotes no word of it
     * (ChatReplyPreviewController). The file goes with no fields to the member that asks, and nothing sends the
     * caption.
     */
    @Test(timeout = 90_000L)
    public void a_restored_file_a_caption_names_with_no_way_takes_the_way_of_one_that_did_not_go() throws Exception
    {
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(System.currentTimeMillis() / 1000L));
        firstSeenAWeekAgo(MEMBER);
        final List<GroupMessage> rows = restoredWaiting();
        final GroupMessage waited = rows.get(0);
        final GroupMessage row = rows.get(1);
        assertEquals("the way of one that did not go", "", waited.begin_caption);
        assertEquals("the row names its file", Long.toString(waited.id), row.begin_caption);
        assertEquals("no id of its own", "", row.message_id_tox);
        assertEquals("not sent", MessageStatusHelper.OutgoingStatus.FAILED,
                     MessageStatusHelper.resolveGroupOutgoing(row));
        for (final boolean connected : new boolean[]{true, false})
        {
            assertEquals(AirConversationModel.EntryStatus.FAILED, AirTranscript.groupStatus(row, connected));
        }
        assertFalse("the helper canRetryGroup says no", MessageDeliveryRetryHelper.canRetryGroup(row));
        assertEquals("no Edit", HelperMessageEdit.EditWay.NONE,
                     HelperMessageEdit.groupEditWay(row, System.currentTimeMillis()));
        final GroupMessage itsFile = GroupBeginCaption.fileOf(row);
        assertNotNull("a reply to it goes to its file", itsFile);
        assertEquals(waited.id, itsFile.id);
        assertTrue("a reply to its file quotes no word of it", GroupBeginCaption.isCaptionRow(row));
        NgcGroupFileTransfer.sendGroupFileChunkedSelective(fresh(waited), MEMBER, new boolean[]{true});
        assertWentWhole("to the member that asked", waited);
        MessageDeliveryRetryHelper.retryGroupMessage(RuntimeEnvironment.getApplication(), fresh(row));
        HelperGroup.flush_pending_group_messages(group);
        assertEquals("nothing goes", Collections.emptyList(), wire.events);
        assertEquals(Collections.emptyList(), Tox.texts());
        assertMarked(Collections.singletonList(row), waited);
    }

    // ---- the room ----

    /**
     * Under rule 7 a caption that waits for its file's first BEGIN changes in place only within the room of the fields
     * of that BEGIN, with the words of its other rows: nine rows at the most of a tail of v1 take no byte more in any
     * row, and the Save says Too long; words as long, or fewer that leave the room to another row, change as before. A
     * file of v2 leaves the same rows room. As before, the same Save changes them with the switch off, where rule 7
     * does not decide, and for a caption whose file's first BEGIN went with it as texts. A caption the switch off left
     * past the room changes only into it.
     */
    @Test(timeout = 30_000L)
    public void under_rule_7_a_caption_that_waits_for_its_file_changes_in_place_only_within_the_room_of_its_fields()
            throws Exception
    {
        final GroupMessage file = ourFile("IMG_4221.jpg", start, null);
        final List<GroupMessage> rows = caption(file, "a".repeat(12_266));
        assertEquals(9, rows.size());
        final GroupMessage last = rows.get(8);
        assertEquals("a".repeat(1_290), last.text);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(last, "b".repeat(1_291)));
        assertEquals("its words as they were", "a".repeat(1_290), fresh(last).text);
        assertEquals(HelperMessageEdit.SaveOutcome.SAVED, save(last, "b".repeat(1_290)));
        assertEquals("b".repeat(1_290), fresh(last).text);
        assertEquals(HelperMessageEdit.SaveOutcome.SAVED, save(rows.get(3), "b".repeat(1_000)));
        assertEquals("the room another row left", HelperMessageEdit.SaveOutcome.SAVED, save(last, "b".repeat(1_372)));
        assertEquals("b".repeat(1_372), fresh(last).text);

        final GroupMessage v2 = ourFile("lecture.mp4", start + 10_000L, null);
        TrifaToxService.orma.updateGroupMessage().idEq(v2.id).filesize(300L * MIB).execute();
        assertEquals("a file of v2", HelperMessageEdit.SaveOutcome.SAVED,
                     save(caption(v2, "a".repeat(12_266)).get(8), "b".repeat(1_291)));
        final GroupMessage texts = ourFile("IMG_4222.jpg", start + 20_000L, "");
        assertEquals("its first BEGIN went with it as texts", HelperMessageEdit.SaveOutcome.SAVED,
                     save(caption(texts, "a".repeat(12_266)).get(8), "b".repeat(1_291)));
        final List<GroupMessage> others = caption(ourFile("IMG_4223.jpg", start + 30_000L, null), "a".repeat(12_266));
        GroupCaptionFields.sendOn = false;
        assertEquals("the switch off", HelperMessageEdit.SaveOutcome.SAVED, save(others.get(8), "b".repeat(1_291)));
        GroupCaptionFields.sendOn = true;
        privateGroup = false;
        assertEquals("where rule 7 does not decide", HelperMessageEdit.SaveOutcome.SAVED,
                     save(others.get(7), "b".repeat(1_372)));
        privateGroup = true;
        assertEquals("with rule 7 again, past the room", HelperMessageEdit.SaveOutcome.TOO_LONG,
                     save(others.get(6), "b".repeat(1_372)));
        assertEquals("within it again", HelperMessageEdit.SaveOutcome.SAVED, save(others.get(6), "b".repeat(1_371)));
    }

    /**
     * The preview of a send weighs a caption in the rows the send writes it in (MediaSendPreviewHelper
     * .groupCaptionMessages): each message the bytes of a row writeWaitingGroupCaption writes, in General and in a
     * topic, for short words and long, lines and spaces, other alphabets and emoji.
     */
    @Test(timeout = 30_000L)
    public void the_preview_weighs_a_caption_in_the_rows_a_send_writes_it_in() throws Exception
    {
        final String[] captions = {
                "Salam",
                "  Two lines\nof words  ",
                "\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ".repeat(400),
                "a".repeat(12_266) + " " + "a".repeat(3_000),
                "\uD83D\uDE00 ".repeat(800)};
        int k = 0;
        for (final String topic : new String[]{null, TOPIC})
        {
            for (final String words : captions)
            {
                final List<Long> dates = MediaSendPreviewHelper.writeWaitingGroupCaption(
                        group, words, start + 100_000L * (++k), topic);
                held.addAll(dates);
                assertFalse(dates.isEmpty());
                final List<String> written = new ArrayList<>();
                for (final long ms : dates)
                {
                    written.add(rowAt(ms).text);
                }
                assertEquals(words.length() + " in " + topic, written,
                             utf8(MediaSendPreviewHelper.groupCaptionMessages(words, topic)));
            }
        }
    }

    // ---- lookups and wakes ----

    /**
     * Every lookup of a row of a group by its message id is one of LOOKUPS, read in the sources of the app: a new one
     * fails this list until it is read. Those that take an id find no row with the mark, under "" or under the id of a
     * text that waits.
     */
    @Test(timeout = 60_000L)
    public void every_lookup_by_a_message_id_is_known_and_none_finds_these_rows() throws Exception
    {
        final List<String> known = new ArrayList<>(LOOKUPS);
        Collections.sort(known);
        assertEquals(known, lookups());

        final GroupMessage inFields = ourFile("IMG_4191.jpg", start, TAIL_HASH);
        final GroupMessage row = marked(inFields, "Words of the fields").get(0);
        for (final String id : new String[]{"", PENDING})
        {
            assertNull(HelperGroup.get_last_group_message_in_this_group_within_n_seconds_from_sender_pubkey(
                    group, self, row.sent_timestamp, id, 600L, row.text));
            assertFalse(HelperGroup.group_text_held_under_id(group, self, id, start - 1L));
            assertNull(HelperGroup.find_group_message_by_msgid_and_text(group, id, row.text));
            assertEquals(0, HelperGroup.attribute_synced_text_rows(group, self, id, row.text));
        }
        assertMarked(Collections.singletonList(row), inFields);
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): a caption of ours carries the block of
     * mentions its Send made (MediaSendPreviewHelper.groupCaptionAtSend), as a text from the field of a group's chat
     * does; nothing else writes one. The wake of a file of ours still says of no member that it is mentioned, item 0
     * of an album and a file whose BEGIN carries its caption in its fields too (GroupMessageWakeWiringTest): only the
     * wake of a caption that goes as a text of the group takes m by its block (docs/PUSH_PREVIEWS.md).
     */
    @Test
    public void a_caption_of_ours_carries_the_block_its_send_made_and_the_wake_of_its_file_names_none()
            throws Exception
    {
        final List<String> writers = new ArrayList<>();
        for (final File source : sources())
        {
            if (!source.getName().equals("GroupMentionHelper.java") && bare(text(source)).contains(
                    "encodeMentionsBlock("))
            {
                writers.add(source.getName());
            }
        }
        Collections.sort(writers);
        assertEquals(Arrays.asList("GroupMessageListActivity.java", "MediaSendPreviewHelper.java"), writers);
        assertTrue(bare(body(read(JAVA + "PushPreviewSender.java"), "static void wakeForGroupFile(")).contains(
                "wakeGroupMembers(g.group_identifier,ownPeerKey,payload,payload.eventKey,null,"));
    }

    // ---- helpers ----

    /** The row of a file of ours in the group at {@code sentTimestamp}, its mark {@code mark} as its BEGIN left it. */
    private GroupMessage ourFile(final String name, final long sentTimestamp, final String mark)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = self;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = name;
        m.file_name = name;
        m.filesize = 1_000L;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x37E000L + FILES.incrementAndGet());
        m.message_id_tox = "";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.begin_caption = mark;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0L);
        return m;
    }

    /** A text of ours at {@code sentTimestamp}, under the message id {@code id} and the mark {@code mark}. */
    private GroupMessage ownText(final String words, final long sentTimestamp, final String id, final String mark)
    {
        final GroupMessage m = new GroupMessage();
        m.is_new = false;
        m.tox_group_peer_pubkey = self;
        m.direction = 1;
        m.TOX_MESSAGE_TYPE = 0;
        m.read = true;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentTimestamp;
        m.rcvd_timestamp = sentTimestamp;
        m.text = words;
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.message_id_tox = id;
        m.begin_caption = mark;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0L);
        return m;
    }

    /** The rows of a caption of {@code file}, one message each, with the mark the write of its first BEGIN gives. */
    private List<GroupMessage> marked(final GroupMessage file, final String... messages)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        for (int j = 0; j < messages.length; j++)
        {
            rows.add(ownText(messages[j], file.sent_timestamp + 1L + j, "", Long.toString(file.id)));
        }
        return rows;
    }

    /** The caption {@code words} of {@code file}, as a batch writes it to wait for the file: its rows, in order. */
    private List<GroupMessage> caption(final GroupMessage file, final String words)
    {
        final List<Long> at = MediaSendPreviewHelper.writeWaitingGroupCaption(group, words, file.sent_timestamp, null);
        held.addAll(at);
        assertFalse("its rows are written", at.isEmpty());
        final List<GroupMessage> rows = new ArrayList<>();
        for (final long ms : at)
        {
            rows.add(rowAt(ms));
        }
        return rows;
    }

    /** The one text of ours in the group dated {@code ms}. */
    private GroupMessage rowAt(final long ms)
    {
        final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                             .sent_timestampEq(ms).directionEq(1)
                                                             .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                                             .toList();
        assertEquals(1, found.size());
        return found.get(0);
    }

    /** No hold of this run on {@code rows} (GroupCaptionHold), as after a restart of the app. */
    private static void dropHolds(final List<GroupMessage> rows)
    {
        for (final GroupMessage row : rows)
        {
            GroupCaptionHold.drop(row.group_identifier, row.sent_timestamp);
        }
    }

    /**
     * The watcher of the caption that waits for {@code file} lets it go, as it does once the file no longer waits for
     * its offer (OutgoingAttachmentQueue.GroupCaption.send).
     */
    private static void letGo(final GroupMessage file) throws Exception
    {
        final Method key = OutgoingAttachmentQueue.class.getDeclaredMethod("captionKey", String.class, String.class);
        key.setAccessible(true);
        final Field captions = OutgoingAttachmentQueue.class.getDeclaredField("groupCaptions");
        captions.setAccessible(true);
        final Object caption = ((Map<?, ?>) captions.get(null)).get(
                key.invoke(null, file.group_identifier, file.msg_id_hash));
        assertNotNull("its caption waits", caption);
        final Method send = caption.getClass().getDeclaredMethod("send");
        send.setAccessible(true);
        send.invoke(caption);
    }

    /** A Save of an edit of {@code row}, as it is stored now, with {@code words}. */
    private static HelperMessageEdit.SaveOutcome save(final GroupMessage row, final String words)
    {
        return HelperMessageEdit.saveGroupEdit(Tox.group, fresh(row), words);
    }

    /** A BEGIN of v1 of {@code file}, as it is stored now, as its send makes one (NgcGroupFileTransfer). */
    private static byte[] beginOf(final GroupMessage file)
    {
        final GroupMessage now = fresh(file);
        return NgcGroupFileTransfer.beginPacketFor(now, NgcHskStore.fromHex(now.msg_id_hash), now.filesize,
                                                   (int) LargeFileRules.chunks(now.filesize), V1, "", false);
    }

    /** The words of each text of ours toxcore took for the group, in order, whether it woke the members or not. */
    private List<String> went()
    {
        final List<String> out = new ArrayList<>();
        for (final String event : wire.events)
        {
            out.add(event.replace(" (wakes)", ""));
        }
        return out;
    }

    private static List<String> utf8(final List<byte[]> messages)
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] message : messages)
        {
            out.add(new String(message, StandardCharsets.UTF_8));
        }
        return out;
    }

    /** {@code rows}, with the mark the write of the first BEGIN of {@code file} gives them, as they stand now. */
    private static List<GroupMessage> mark(final List<GroupMessage> rows, final GroupMessage file)
    {
        final List<GroupMessage> now = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            TrifaToxService.orma.updateGroupMessage().idEq(row.id).begin_caption(Long.toString(file.id))
                                .message_id_tox("").execute();
            now.add(fresh(row));
        }
        return now;
    }

    /** The texts of ours written right after {@code file}, where the rows of its caption stand, in order. */
    private List<GroupMessage> textsAfter(final GroupMessage file)
    {
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group).directionEq(1)
                                   .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                   .sent_timestampGt(file.sent_timestamp)
                                   .sent_timestampLt(file.sent_timestamp + GroupCaptionRows.FILE_BEFORE_MAX_MS)
                                   .orderBySent_timestampAsc().toList();
    }

    /**
     * The caption {@code words} of a batch whose last file is {@code file}, waiting for the file's offer with the rows
     * at {@code rows}, none when its batch could not write them (OutgoingAttachmentQueue.GroupCaption, as the stage of
     * a batch registers it).
     */
    @SuppressWarnings("unchecked")
    private static void waitingCaption(final GroupMessage file, final String words, final List<Long> rows,
                                       final Runnable released) throws Exception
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
                                    words, rows, released));
    }

    /**
     * The group restored from a backup made a day ago (AndroidBackupImport), in place of the row of the group this test
     * has: a photo of ours whose caption did not go with it and the row of that caption, then one whose caption went in
     * the fields of its BEGIN and its row; with the way of each caption on their lines ({@code withWay}) or without.
     * The rows in their order.
     */
    private List<GroupMessage> restored(final boolean withWay) throws Exception
    {
        TrifaToxService.orma.deleteFromGroupDB().group_identifierEq(group).execute();
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", group.toUpperCase(Locale.ROOT));
        restore.chat(header);
        final long t = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        final String notGone = key("3a");
        final String inFields = key("3b");
        restore.message(ourLine(t, "file", "IMG_4301.jpg", notGone, "captionWay", withWay ? "" : null));
        restore.message(ourLine(t + 1L, "text", "Words that did not go", null, "captionOf",
                                withWay ? notGone : null));
        restore.message(ourLine(t + 10_000L, "file", "IMG_4302.jpg", inFields, "captionWay",
                                withWay ? TAIL_HASH.toUpperCase(Locale.ROOT) : null));
        restore.message(ourLine(t + 10_001L, "text", "Words of the fields", null, "captionOf",
                                withWay ? inFields : null));
        restore.chatEnd(0);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                            .orderByIdAsc().toList();
        assertEquals(4, rows.size());
        return rows;
    }

    /**
     * The restore, the switch on, of a backup made a day ago: two photos of ours whose captions went in the fields of
     * their BEGINs, each with the hash of those bytes on its line, and the row of each caption; then the bytes of each
     * photo here, where the restore of a backup that holds them writes them (AndroidBackupImport.file). The rows in
     * their order.
     */
    private List<GroupMessage> restoredInTheFields() throws Exception
    {
        return restoredInTheFields("3c", "3d");
    }

    /** As above, with the ids of its two photos made of {@code askedKey} and {@code againKey} (key): a test's own. */
    private List<GroupMessage> restoredInTheFields(final String askedKey, final String againKey) throws Exception
    {
        TrifaToxService.orma.deleteFromGroupDB().group_identifierEq(group).execute();
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", group.toUpperCase(Locale.ROOT));
        restore.chat(header);
        final long t = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        final String asked = key(askedKey);
        final String again = key(againKey);
        restore.message(ourLine(t, "file", "IMG_4303.jpg", asked, "captionWay", TAIL_HASH.toUpperCase(Locale.ROOT)));
        restore.message(ourLine(t + 1L, "text", "Words of the fields", null, "captionOf", asked));
        restore.message(ourLine(t + 10_000L, "file", "IMG_4304.jpg", again, "captionWay",
                                TAIL_HASH.toUpperCase(Locale.ROOT)));
        restore.message(ourLine(t + 10_001L, "text", "More words of the fields", null, "captionOf", again));
        restore.chatEnd(0);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                            .orderByIdAsc().toList();
        assertEquals(4, rows.size());
        for (final GroupMessage file : Arrays.asList(rows.get(0), rows.get(2)))
        {
            bytesHere(file);
        }
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group).orderByIdAsc().toList();
    }

    /**
     * The restore, the switch on, of a backup made a day ago while a caption of ours waited for the first BEGIN of its
     * photo under rule 7: the line of the photo with no way, then the row of its caption, which names it; then the
     * bytes of the photo here. The rows in their order.
     */
    private List<GroupMessage> restoredWaiting() throws Exception
    {
        TrifaToxService.orma.deleteFromGroupDB().group_identifierEq(group).execute();
        final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
        final Map<String, Object> header = new LinkedHashMap<>();
        header.put("chat", "group");
        header.put("key", group.toUpperCase(Locale.ROOT));
        restore.chat(header);
        final long t = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
        final String waited = key("8e");
        restore.message(ourLine(t, "file", "IMG_4305.jpg", waited, "captionWay", null));
        restore.message(ourLine(t + 1L, "text", "Words that waited", null, "captionOf", waited));
        restore.chatEnd(0);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                            .orderByIdAsc().toList();
        assertEquals(2, rows.size());
        bytesHere(rows.get(0));
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group).orderByIdAsc().toList();
    }

    /** The bytes of the restored photo {@code file} here, where the restore of a backup that holds them writes them. */
    private void bytesHere(final GroupMessage file) throws IOException
    {
        final File bytes = folder.newFile(file.file_name);
        final byte[] data = new byte[1_000];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) (i * 7 + 3);
        }
        Files.write(bytes.toPath(), data);
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).filename_fullpath(bytes.getAbsolutePath())
                            .path_name(bytes.getParent() + "/").execute();
    }

    /** The member {@code peer} first seen here a week before the files of the tests, as rule 7 reads it. */
    private void firstSeenAWeekAgo(final long peer)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = HelperGroup.tox_group_peer_get_public_key__wrapper(Tox.group, peer);
        row.peer_name = "Member";
        row.first_join_timestamp = start - 7L * GroupFileHolderServe.DAY_SECONDS * 1000L;
        TrifaToxService.orma.insertIntoGroupPeerDB(row);
    }

    /**
     * The BEGIN of {@code file}, with no fields, and then its one chunk went to the member alone, within 20 s; the
     * sends of the file end.
     */
    private static void assertWentWhole(final String what, final GroupMessage file) throws Exception
    {
        final byte[] id = NgcHskStore.fromHex(file.msg_id_hash);
        byte[] begin = null;
        boolean chunk = false;
        final long until = System.currentTimeMillis() + 20_000L;
        while (!chunk && (System.currentTimeMillis() < until))
        {
            begin = null;
            for (final byte[] data : Tox.packetsTo(MEMBER))
            {
                if ((data.length < 40) || !Arrays.equals(Arrays.copyOfRange(data, 8, 40), id))
                {
                    continue;
                }
                if (data[7] == NgcGroupFileTransfer.PKT_FILE_BEGIN)
                {
                    begin = data;
                }
                else if ((data[7] == NgcGroupFileTransfer.PKT_FILE_CHUNK) && (begin != null))
                {
                    chunk = true;
                }
            }
            if (!chunk)
            {
                Thread.sleep(20L);
            }
        }
        assertNotNull(what + ": its BEGIN", begin);
        assertTrue(what + ": its chunk after it", chunk);
        assertNull(what + ": no fields", BeginFields.ofBegin(begin, begin.length));
        while (NgcGroupFileTransfer.isOutgoingGoing(file.group_identifier, file.msg_id_hash)
               && (System.currentTimeMillis() < until + 10_000L))
        {
            Thread.sleep(20L);
        }
        assertFalse(what + ": the send ended",
                    NgcGroupFileTransfer.isOutgoingGoing(file.group_identifier, file.msg_id_hash));
    }

    /** A line of ours of a backup: a file named {@code words} with the id {@code id}, or a text; and its key. */
    private static Map<String, Object> ourLine(final long t, final String kind, final String words,
                                               final String id, final String key, final String value)
    {
        final Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", t);
        line.put("from", "me");
        if ("file".equals(kind))
        {
            final Map<String, Object> file = new LinkedHashMap<>();
            file.put("name", words);
            file.put("size", 1_000L);
            file.put("id", id);
            line.put("file", file);
        }
        else
        {
            line.put("text", words);
        }
        line.put("state", "sent");
        if (value != null)
        {
            line.put(key, value);
        }
        return line;
    }

    /** Each row keeps the mark of a caption of {@code file}: the id of its file's row, and no id of its own. */
    private static void assertMarked(final List<GroupMessage> rows, final GroupMessage file)
    {
        for (final GroupMessage row : rows)
        {
            final GroupMessage now = fresh(row);
            assertEquals("the id of its file's row", Long.toString(file.id), now.begin_caption);
            assertEquals("no id of its own", "", now.message_id_tox);
        }
    }

    private static GroupMessage fresh(final GroupMessage row)
    {
        final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().idEq(row.id).toList();
        assertEquals(1, found.size());
        return found.get(0);
    }

    private static List<Long> datesOf(final List<GroupMessage> rows)
    {
        final List<Long> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.sent_timestamp);
        }
        return out;
    }

    private static List<String> textsOf(final List<GroupMessage> rows)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.text);
        }
        return out;
    }

    private static List<GroupMessage> with(final GroupMessage file, final List<GroupMessage> rows)
    {
        final List<GroupMessage> out = new ArrayList<>();
        out.add(file);
        out.addAll(rows);
        return out;
    }

    /** Each lookup of a row by its message id in the sources of the app, as LOOKUPS says them, in order. */
    private static List<String> lookups() throws IOException
    {
        final List<String> found = new ArrayList<>();
        for (final File source : sources())
        {
            final String code = text(source);
            final String bare = bare(code);
            final Matcher call = BY_ID.matcher(bare);
            while (call.find())
            {
                int end = call.end();
                for (int depth = 1; depth > 0; end++)
                {
                    final char c = bare.charAt(end);
                    depth += (c == '(') ? 1 : ((c == ')') ? -1 : 0);
                }
                found.add(source.getName() + ": " + bare.substring(call.start(), end));
            }
            final Matcher statement = STATEMENT.matcher(code);
            while (statement.find())
            {
                found.add(source.getName() + ": " + statement.group());
            }
        }
        Collections.sort(found);
        return found;
    }

    /** The Java sources of the app's package. */
    private static List<File> sources()
    {
        for (final String root : new String[]{"", "app/"})
        {
            final File dir = new File(root + JAVA);
            final File[] files = dir.listFiles((parent, name) -> name.endsWith(".java"));
            if (files != null)
            {
                return Arrays.asList(files);
            }
        }
        throw new AssertionError(JAVA + " not found from " + new File("").getAbsolutePath());
    }

    private static String text(final File source) throws IOException
    {
        return new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
    }

    /** One look of the delivery watchdog at our texts not confirmed in the groups, which asks the syncs of history. */
    private static void watchTheUnconfirmed() throws Exception
    {
        final Method watch = MessageDeliveryWatchdog.class.getDeclaredMethod("watch_undelivered_group_messages");
        watch.setAccessible(true);
        watch.invoke(null);
    }

    /** How many syncs of the history of the test's group run (HelperGroup's threads "grp-msg-resync-"). */
    private static int resyncs()
    {
        int running = 0;
        for (final Thread t : Thread.getAllStackTraces().keySet())
        {
            if (t.isAlive() && t.getName().equals("grp-msg-resync-" + Tox.group))
            {
                running++;
            }
        }
        return running;
    }

    /** The syncs of history asked end now: their threads sleep before each serve, and a wake ends them. */
    private static void stopTheResyncs() throws InterruptedException
    {
        for (final Thread t : Thread.getAllStackTraces().keySet())
        {
            if (t.getName().startsWith("grp-msg-resync-"))
            {
                t.interrupt();
                t.join(5_000L);
            }
        }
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

    private static Field field(final String name) throws Exception
    {
        final Field f = NgcGroupFileTransfer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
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

    private static String key(final String twoHex)
    {
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 32; i++)
        {
            sb.append(twoHex);
        }
        return sb.toString().toUpperCase(Locale.ROOT);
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

    /**
     * toxcore as GroupHistoryPrivacyTest.Tox has it (one group, its privacy, its members, what goes to a member alone),
     * connected, our role in it that of a member, and the texts it takes for the group.
     */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox extends GroupHistoryPrivacyTest.Tox
    {
        private static final List<String> TEXTS = new CopyOnWriteArrayList<>();
        private static final AtomicLong NEXT_MESSAGE_ID = new AtomicLong(0x0B000020L);

        /** The texts toxcore took for the group, in order. */
        static List<String> texts()
        {
            return new ArrayList<>(TEXTS);
        }

        static void forgetTexts()
        {
            TEXTS.clear();
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            return (group_number == group)
                   ? TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value
                   : TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_ERROR.value;
        }

        @Implementation
        protected static int tox_group_self_get_role(final long group_number)
        {
            return (group_number == group) ? AirGroupModel.ROLE_USER : -1;
        }

        @Implementation
        protected static long tox_group_send_message(final long group_number, final int a_TOX_MESSAGE_TYPE,
                                                     final String message)
        {
            if (group_number != group)
            {
                // -(TOX_ERR_GROUP_SEND_MESSAGE_GROUP_NOT_FOUND)
                return -2L;
            }
            TEXTS.add(message);
            return NEXT_MESSAGE_ID.getAndIncrement();
        }
    }
}
