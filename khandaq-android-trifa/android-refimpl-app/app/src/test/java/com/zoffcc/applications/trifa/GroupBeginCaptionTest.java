package com.zoffcc.applications.trifa;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the rows of a caption that came in the fields of its file's
 * BEGIN or record, on the SQLite of Android with the app's tables (AppSchemaForTest) and toxcore the stand-in
 * GroupHistoryPrivacyTest.Tox: how the row of a file that comes (HelperGroup.handle_incoming_group_file_begin) writes
 * them; what they notify and mark; that no serve sends them; what a delete, a reply and a reaction do with them; what
 * proves a caption, what names its rows and what takes its place, in one write (GroupFileRecordClient,
 * NgcGroupFileTransfer.handleIncomingBegin); the topic its rows stand in; the column of schema step 10266 that keeps
 * them; what the rows of a member's caption are after a restore of a backup (AndroidBackupImport). The paths that read
 * the fields are held to their places in the source. The BEGINs are those of the vectors every client runs
 * (tools/large-files/large_file_vectors.json).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class GroupBeginCaptionTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final int STEP = 10266;
    private static final long MEMBER = 6L;
    private static final String MEMBER_KEY = key("B6");
    /** A member that relays a file of another, and one more author. */
    private static final String RELAYER = key("C7");
    private static final String OTHER = key("D8");
    /** A member whose key toxcore does not give. */
    private static final long UNKNOWN = 9L;
    /** The member of the key {@link #OTHER}, in the tests that list it. */
    private static final long OTHER_MEMBER = 7L;
    private static final int PUBLIC = 0;

    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private static JsonObject vectors;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private boolean wasStarted;
    private boolean mentionsOnly;
    private String group;
    /** Our own key in the group, as toxcore gives it. */
    private String self;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
    }

    @Before
    public void setUp()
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
        mentionsOnly = GroupAttention.mentionsOnly;
        GroupAttention.mentionsOnly = false;
        HelperMsgNotification.global_active_notifications.clear();
        ForumTopicPlaces.everythingGone();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x37);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(3_700L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PUBLIC;
        GroupHistoryPrivacyTest.Tox.member(MEMBER, MEMBER_KEY, "Member");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        self = HelperGroup.tox_group_self_get_public_key__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(self);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Group";
        g.who_invited__tox_public_key_string = "";
        TrifaToxService.orma.insertIntoGroupDB(g);
        // No contact has the group's key: the friend lookup of a notification answers from its cache.
        MainActivity.cache_pubkey_fnum.put(group, -1L);
        MainActivity.cache_pubkey_fnum.put(group.toUpperCase(Locale.ROOT), -1L);
    }

    @After
    public void tearDown()
    {
        GroupFileRecordClient.useForTest(null);
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileSources.clearForTest();
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        GroupAttention.mentionsOnly = mentionsOnly;
        HelperMsgNotification.global_active_notifications.clear();
        MainActivity.cache_pubkey_fnum.clear();
        ForumTopicPlaces.everythingGone();
        TrifaToxService.is_tox_started = wasStarted;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * The caption of a photo in the fields of its BEGIN: a read text of the photo's author for each of its messages,
     * at the photo's row + 1 + j ms, with no id and no unread of its own, under the proof of the photo's row, which
     * keeps the hash of its tail. Written once for the file; the file alone is told.
     */
    @Test
    public void a_caption_in_the_fields_of_a_begin_is_written_once_as_read_texts_of_its_author_after_its_file()
    {
        final JsonObject v = vectors.getAsJsonObject("tailFields");
        final byte[] begin = hex(v.get("expectHex"));
        final GroupMessage file = begins(begin);
        final JsonArray words = v.getAsJsonArray("captionHex");
        final List<GroupMessage> rows = captionOf(file);
        assertEquals(words.size(), rows.size());
        for (int j = 0; j < rows.size(); j++)
        {
            final GroupMessage row = rows.get(j);
            assertEquals(new String(hex(words.get(j)), StandardCharsets.UTF_8), row.text);
            assertEquals(TRIFA_MSG_TYPE_TEXT.value, row.TRIFA_MESSAGE_TYPE);
            assertTrue(MEMBER_KEY.equalsIgnoreCase(row.tox_group_peer_pubkey));
            assertEquals(0, row.direction);
            assertEquals(0, row.private_message);
            assertEquals(file.sent_timestamp + 1 + j, row.sent_timestamp);
            assertEquals(file.rcvd_timestamp + 1 + j, row.rcvd_timestamp);
            assertTrue("read", row.read);
            assertFalse("no unread of its own", row.is_new);
            assertEquals("no id of its own", "", row.message_id_tox);
            assertEquals("the proof of its file", file.TRIFA_SYNC_TYPE, row.TRIFA_SYNC_TYPE);
            assertEquals(file.was_synced, row.was_synced);
            assertTrue(GroupBeginCaption.isCaptionRow(row));
            assertEquals("the id of its file's row", Long.toString(file.id), row.begin_caption);
            assertEquals(file.id, GroupBeginCaption.fileOf(row).id);
        }
        assertTrue(file.begin_caption, NgcHskStore.toHex(NgcHistSig.sha256Public(hex(v.get("expectTailHex"))))
                                                   .equalsIgnoreCase(file.begin_caption));
        assertTrue(GroupBeginCaption.hasCaption(file));
        assertFalse(GroupBeginCaption.isCaptionRow(file));

        // Its BEGIN again, or a record of it: no row more.
        GroupBeginCaption.fromBegin(file, file.id, BeginFields.ofBegin(begin, begin.length), MEMBER_KEY);
        assertEquals(words.size(), captionOf(file).size());
        // The file is told, as before; its caption makes no notification and no mark of its own.
        assertEquals("[" + group + "]", HelperMsgNotification.global_active_notifications.toString());
        assertEquals(0, ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + group).mentions);
    }

    /** A BEGIN of v2 and one of a file without a picture (a tail of kind 00) bring their captions too. */
    @Test
    public void a_begin_of_v2_and_one_of_a_file_without_a_picture_bring_their_captions_too()
    {
        final JsonObject v2 = vectors.getAsJsonObject("beginV2Fields");
        final byte[] large = withId(hex(v2.get("expectHex")), 0x21);
        assertCaption(begins(large), v2.getAsJsonArray("captionHex"),
                      Arrays.copyOfRange(large, BeginFields.BEGIN_V2_LENGTH, large.length));

        final JsonObject notes = tailRead("a file without a picture, a tail of kind 00");
        final byte[] plain = withId(hex(notes.get("hex")), 0x22);
        assertCaption(begins(plain), notes.getAsJsonObject("expect").getAsJsonArray("captionHex"),
                      Arrays.copyOfRange(plain, BeginTail.BEGIN_V1_LENGTH, plain.length));
    }

    /**
     * A BEGIN of a forwarded voice note (a tail of kind 00) brings the line of its forward as its caption: the row of
     * the voice note reads in the app's words, and the line is the row of its caption.
     */
    @Test
    public void a_begin_of_a_forwarded_voice_note_brings_the_line_of_its_forward_as_its_caption()
    {
        final Context before = MainActivity.context_s;
        // A voice note's row takes its label from the app's words (HelperFiletransfer.buildOutgoingFileMessageText).
        MainActivity.context_s = ReplyCaptionTest.words(RuntimeEnvironment.getApplication());
        try
        {
            final JsonObject voice = tailRead("a forwarded voice note, a tail of kind 00");
            final byte[] begin = withId(hex(voice.get("hex")), 0x23);
            final GroupMessage file = begins(begin);
            assertTrue(file.file_name, HelperFiletransfer.isGroupVoiceMessage(file));
            assertEquals(MainActivity.context_s.getString(R.string.voice_message_label), file.text);
            assertCaption(file, voice.getAsJsonObject("expect").getAsJsonArray("captionHex"),
                          Arrays.copyOfRange(begin, BeginTail.BEGIN_V1_LENGTH, begin.length));
        }
        finally
        {
            MainActivity.context_s = before;
        }
    }

    /** No serve of the history sends a row of such a caption; its file goes as before. */
    @Test
    public void the_rows_of_a_caption_are_never_served_and_its_file_is()
    {
        final GroupMessage file = begins(withId(photo(), 0x31));
        final List<GroupMessage> rows = captionOf(file);
        assertFalse(rows.isEmpty());
        assertTrue(NgcHistoryServePolicy.isServable(file));
        for (final GroupMessage row : rows)
        {
            assertFalse(NgcHistoryServePolicy.isServable(row));
        }
    }

    /**
     * A delete of the file here (as Delete for me, the end of its timer and a moderator's take it) takes its caption;
     * so does its author's delete of it (0x42). A row of the caption chosen alone goes here alone; chosen with its
     * file, its rows go with it.
     */
    @Test
    public void a_delete_of_its_file_takes_its_caption_and_a_row_of_it_alone_goes_here_alone()
    {
        final GroupMessage file = stored(withId(photo(), 0x41), MEMBER_KEY, null);
        final List<GroupMessage> rows = captionOf(file);
        assertEquals(3, rows.size());
        assertEquals(ids(rows), GroupBeginCaption.rowIdsOf(Collections.singletonList(file.id)));
        assertEquals(ids(rows.subList(1, 3)), GroupBeginCaption.rowIdsOf(Arrays.asList(file.id, rows.get(0).id)));
        assertEquals(Collections.emptyList(), GroupBeginCaption.rowIdsOf(Collections.singletonList(rows.get(0).id)));

        HelperMessageDelete.deleteGroupMessageHere(rows.get(1));
        assertNotNull(rowById(file.id));
        assertEquals(ids(Arrays.asList(rows.get(0), rows.get(2))), ids(captionOf(file)));
        HelperMessageDelete.deleteGroupMessageHere(rowById(file.id));
        assertNull(rowById(file.id));
        assertTrue(captionOf(file).isEmpty());

        final GroupMessage other = stored(withId(photo(), 0x42), MEMBER_KEY, null);
        assertEquals(3, captionOf(other).size());
        final byte[] delete = HelperMessageDelete.buildGroupDeleteFilePacket(other.msg_id_hash,
                                                                             System.currentTimeMillis() / 1000L);
        HelperMessageDelete.handleIncomingGroupDelete(GroupHistoryPrivacyTest.Tox.group, MEMBER, delete,
                                                      delete.length);
        assertNull(rowById(other.id));
        assertTrue(captionOf(other).isEmpty());
    }

    /**
     * A caption that mentions us is an unread mention of the chat, and the notification of its file is that of a
     * mention: with Only when someone mentions you on, a file whose caption mentions nobody is quiet, one whose caption
     * mentions us is told.
     */
    @Test
    public void a_caption_that_mentions_us_marks_the_chat_and_its_file_notifies_as_a_mention()
    {
        GroupAttention.mentionsOnly = true;
        final GroupMessage quiet = begins(captioned(0x51, "Look at this"));
        assertEquals(1, captionOf(quiet).size());
        assertFalse(GroupBeginCaption.mentionsUs(quiet));
        assertTrue(HelperMsgNotification.global_active_notifications.toString(),
                   HelperMsgNotification.global_active_notifications.isEmpty());

        final GroupMessage told = begins(captioned(0x52, mentions(ourHandle()) + "Look at this", "and this"));
        assertEquals(2, captionOf(told).size());
        assertTrue(GroupBeginCaption.mentionsUs(told));
        assertEquals("[" + group + "]", HelperMsgNotification.global_active_notifications.toString());
        assertEquals(1, ChatBadgeBook.summaryOf(AirRepository.GROUP_PREFIX + group).mentions);
    }

    /**
     * The id of a file is the key of no one row in a chat: the rows of two members can have one. Each row of a caption
     * keeps the id of its file's row here, so that a delete, a reaction and a proof of the caption of one never take
     * the other's.
     */
    @Test
    public void two_rows_of_one_file_id_keep_their_captions_apart()
    {
        final byte[] begin = captioned(0x81, "Seen from the hill", "at noon");
        final GroupMessage first = stored(begin, MEMBER_KEY, RELAYER);
        final GroupMessage second = stored(begin, OTHER, RELAYER);
        assertEquals(first.msg_id_hash, second.msg_id_hash);
        final List<GroupMessage> firsts = captionOf(first);
        assertEquals(2, firsts.size());
        assertEquals(2, captionOf(second).size());
        for (final GroupMessage file : new GroupMessage[]{first, second})
        {
            for (final GroupMessage row : captionOf(file))
            {
                assertEquals(Long.toString(file.id), row.begin_caption);
                assertEquals(file.id, GroupBeginCaption.fileOf(row).id);
            }
            assertEquals(ids(captionOf(file)), ids(GroupBeginCaption.rowsOf(file)));
        }

        // The second named, with a tail of the hash of the one they came in: the rows of the first stay nobody's.
        second.TRIFA_SYNC_TYPE = TRIFA_SYNC_TYPE_NGC_PEERS.value;
        TrifaToxService.orma.updateGroupMessage().idEq(second.id).TRIFA_SYNC_TYPE(second.TRIFA_SYNC_TYPE).execute();
        GroupBeginCaption.named(second, NgcHistSig.sha256Public(tailOf(begin)));
        for (final GroupMessage row : captionOf(second))
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
        }
        assertRelayed(2, captionOf(first));

        // The second deleted here: its caption goes with it, the first's stays.
        HelperMessageDelete.deleteGroupMessageHere(rowById(second.id));
        assertTrue(captionOf(second).isEmpty());
        assertEquals(ids(firsts), ids(captionOf(first)));
    }

    /**
     * A caption a member relayed, in a record nobody proved, names its author once a record the author signed over a
     * tail of the hash of the one it came in names its file, and keeps the member that relayed it. A record the author
     * signed over another tail names the file, and its caption takes the place of the one nothing proved, from the
     * member that relayed the record. The author's 01 03 with the bytes of the file names the file and not the
     * caption, and the caption is drawn under the file no more.
     */
    @Test
    public void a_relayed_caption_is_named_by_its_authors_signature_over_its_tail_and_never_by_a_01_03()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0x91, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, RELAYER);
        assertRelayed(1, captionOf(file));
        assertEquals(GroupFileRecordClient.NAMED, take(begin));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(file.id).TRIFA_SYNC_TYPE);
        for (final GroupMessage row : captionOf(file))
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
            assertTrue(RELAYER.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01));
        }

        final GroupMessage other = stored(captioned(0x92, "Seen from the hill"), MEMBER_KEY, RELAYER);
        final byte[] another = captioned(0x92, "Another caption");
        assertEquals(GroupFileRecordClient.NAMED, take(another));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(other.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(other), TRIFA_SYNC_TYPE_NGC_PEERS.value, RELAYER, "Another caption");
        assertTrue(markOf(another).equalsIgnoreCase(rowById(other.id).begin_caption));

        final GroupMessage small = stored(captioned(0x93, "Seen from the hill"), MEMBER_KEY, RELAYER);
        assertRelayed(1, captionOf(small));
        assertTrue(ChatCaptionHelper.is_group_caption_pair(small, captionOf(small).get(0)));
        assertTrue(GroupFileRecordClient.fill(small, MEMBER_KEY, "the bytes".getBytes(StandardCharsets.UTF_8), false));
        final GroupMessage filled = rowById(small.id);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, filled.TRIFA_SYNC_TYPE);
        assertRelayed(1, captionOf(small));
        assertFalse(ChatCaptionHelper.is_group_caption_pair(filled, captionOf(small).get(0)));
    }

    /**
     * A caption a member relayed names its author once the author's own BEGIN, with a tail of the hash of the one it
     * came in, names its file; the author is then the member it came from. The author's BEGIN with another tail names
     * the file, and its caption takes the place of the one nothing proved, from the author.
     */
    @Test
    public void a_relayed_caption_is_named_by_its_authors_begin_of_its_tail_alone()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0xA1, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, RELAYER);
        assertRelayed(1, captionOf(file));
        assertTrue(beginOfItsAuthor(file, begin));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(file.id).TRIFA_SYNC_TYPE);
        for (final GroupMessage row : captionOf(file))
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
            assertTrue(MEMBER_KEY.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01));
        }

        final GroupMessage other = stored(captioned(0xA2, "Seen from the hill"), MEMBER_KEY, RELAYER);
        final byte[] another = captioned(0xA2, "Another caption");
        beginFrom(MEMBER, another);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(other.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(other), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Another caption");
        assertTrue(markOf(another).equalsIgnoreCase(rowById(other.id).begin_caption));
    }

    /**
     * A BEGIN from a member whose key toxcore does not give proves nothing and names no one as the member it came
     * from: the rows it writes for the row of a member's file here name nobody, and no member, and are not drawn under
     * the file. The author's own BEGIN with a tail of that hash proves them later, from the author.
     */
    @Test
    public void a_begin_from_a_member_toxcore_does_not_know_proves_nothing_and_names_no_one()
    {
        final byte[] begin = captioned(0xB1, "Seen from the hill");
        final GroupMessage file = fileRow(begin, MEMBER_KEY, null);
        beginFrom(UNKNOWN, begin);
        assertTrue(GroupBeginCaption.hasCaption(rowById(file.id)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");
        assertFalse(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));

        beginFrom(MEMBER, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NONE.value, MEMBER_KEY, "Seen from the hill");
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));
    }

    /**
     * Of a caption that a BEGIN from a member toxcore does not know brings, only the author's signature over its tail
     * that the row of its file keeps proves it: its rows then take the proof of that row, from no member. The rows of
     * another tail name nobody, and the author's own BEGIN of the signed tail takes their place.
     */
    @Test
    public void a_begin_from_a_member_toxcore_does_not_know_is_proved_by_the_signature_its_files_row_keeps_alone()
    {
        final byte[] begin = captioned(0xB2, "Seen from the hill");
        final GroupMessage file = signedRow(begin);
        beginFrom(UNKNOWN, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, null, "Seen from the hill");

        final byte[] signed = captioned(0xB3, "Seen from the hill");
        final GroupMessage other = signedRow(signed);
        beginFrom(UNKNOWN, captioned(0xB3, "Another caption"));
        assertRows(captionOf(other), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Another caption");
        beginFrom(MEMBER, signed);
        assertRows(captionOf(other), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");
        assertTrue(markOf(signed).equalsIgnoreCase(rowById(other.id).begin_caption));
    }

    /**
     * A record its author signed proves the caption of its tail by that signature alone: the rows that a BEGIN from a
     * member toxcore does not know wrote for the member's row of its file here, which keeps no signature, then take
     * the proof of that row, from no member, and are drawn under it.
     */
    @Test
    public void a_record_its_author_signed_proves_by_its_signature_alone_the_rows_a_begin_nobody_proved_wrote()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0xB4, "Seen from the hill");
        final GroupMessage file = fileRow(begin, MEMBER_KEY, null);
        beginFrom(UNKNOWN, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");
        assertFalse(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));

        assertEquals(GroupFileRecordClient.HELD, take(begin));
        assertFalse(GroupFileRecordServer.keepsSignature(rowById(file.id)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NONE.value, null, "Seen from the hill");
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));
    }

    /**
     * A record its author signed over another tail takes, by that signature alone, the place of the caption nothing
     * proved that a BEGIN from a member toxcore does not know wrote for the member's row of its file here, which keeps
     * no signature: its rows take the proof of that row, from the member that relayed the record, and are drawn under
     * it.
     */
    @Test
    public void a_record_its_author_signed_over_another_tail_takes_the_place_of_one_nothing_proved()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0xB5, "Seen from the hill");
        final GroupMessage file = fileRow(begin, MEMBER_KEY, null);
        beginFrom(UNKNOWN, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");

        final byte[] another = captioned(0xB5, "Another caption");
        assertEquals(GroupFileRecordClient.HELD, take(another));
        assertFalse(GroupFileRecordServer.keepsSignature(rowById(file.id)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NONE.value, RELAYER, "Another caption");
        assertTrue(markOf(another).equalsIgnoreCase(rowById(file.id).begin_caption));
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));
    }

    /**
     * A record its author signed brings its caption to the author's row of its file named already, in place of one
     * nothing proved, from the member that relayed the record: here the row a record that withheld that tail named.
     */
    @Test
    public void a_record_its_author_signed_brings_its_caption_to_a_row_named_already_in_place_of_one_nothing_proved()
    {
        useTheRecordPaths();
        final GroupMessage file = stored(captioned(0x94, "Seen from the hill"), MEMBER_KEY, RELAYER);
        final byte[] another = captioned(0x94, "Another caption");
        assertEquals(GroupFileRecordClient.NAMED, take(another, new byte[0]));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(file.id).TRIFA_SYNC_TYPE);
        assertEquals(2_400_000L, rowById(file.id).filesize);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, RELAYER, "Seen from the hill");
        assertEquals(GroupFileRecordClient.HELD, take(another));
        assertEquals(2_400_000L, rowById(file.id).filesize);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, RELAYER, "Another caption");
        assertTrue(markOf(another).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /** Nothing takes the place of a caption its author proved: neither one nothing proves nor another one signed. */
    @Test
    public void nothing_takes_the_place_of_a_caption_its_author_proved()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0xC1, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, null);
        final List<GroupMessage> before = captionOf(file);
        assertEquals(1, before.size());
        beginFrom(UNKNOWN, captioned(0xC1, "Another caption"));
        assertEquals(GroupFileRecordClient.HELD, take(captioned(0xC1, "Another caption")));
        assertEquals(ids(before), ids(captionOf(file)));
        assertEquals(Collections.singletonList("Seen from the hill"), textsOf(captionOf(file)));
        assertTrue(markOf(begin).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * Nor does a caption nothing proves take the place of one nothing proved: the rows that came first stay, with the
     * mark of the row of their file.
     */
    @Test
    public void a_caption_nothing_proves_takes_the_place_of_none()
    {
        final byte[] begin = captioned(0xC4, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, RELAYER);
        final List<GroupMessage> before = captionOf(file);
        assertRelayed(1, before);
        beginFrom(UNKNOWN, captioned(0xC4, "Another caption"));
        assertEquals(ids(before), ids(captionOf(file)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, RELAYER, "Seen from the hill");
        assertTrue(markOf(begin).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * A caption that takes the place of another goes in one write, a transaction of the app's connection: its rows,
     * then the rows that go, then the mark of the row of its file, with no commit between them.
     */
    @Test
    public void a_caption_that_takes_the_place_of_another_goes_in_one_write_its_mark_last()
    {
        useTheRecordPaths();
        final GroupMessage file = stored(captioned(0xC2, "Seen from the hill", "at noon"), MEMBER_KEY, RELAYER);
        final List<String> writes = new ArrayList<>();
        OrmaDatabase.sqldb = told(SqliteJdbcForTest.forSteps(db, sql -> writes.add(
                (db.inTransaction() ? "in " : "out ") + kindOf(sql))), writes);
        beginFrom(MEMBER, captioned(0xC2, "Another caption"));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Another caption");
        assertEquals(Arrays.asList("in row", "in gone", "in gone", "in mark"), captionWrites(writes));
    }

    /**
     * A write cut short keeps what it did, and the next BEGIN of the file ends it: the rows that came without the mark
     * of the row of their file give it that mark, and no row comes twice.
     */
    @Test
    public void a_write_cut_short_keeps_what_it_did_and_the_next_begin_of_its_file_ends_it()
    {
        useTheRecordPaths();
        final GroupMessage file = stored(captioned(0xC3, "Seen from the hill"), MEMBER_KEY, RELAYER);
        final String mark = rowById(file.id).begin_caption;
        final boolean[] cut = {true};
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, sql -> {
            if (cut[0] && "mark".equals(kindOf(sql)))
            {
                cut[0] = false;
                throw new IllegalStateException("cut short");
            }
        });
        final byte[] another = captioned(0xC3, "Another caption");
        beginFrom(MEMBER, another);
        assertFalse("no write of the mark came", cut[0]);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Another caption");
        assertEquals(mark, rowById(file.id).begin_caption);
        final List<Long> came = ids(captionOf(file));

        beginFrom(MEMBER, another);
        assertEquals(came, ids(captionOf(file)));
        assertTrue(markOf(another).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * Rows of a caption its author proves name the author from the time the row of their file does. The author's BEGIN
     * of a row that names nobody, which it does not name as the bytes of the file are here, proves the rows: they name
     * nobody, from the author. A record the author signed over that tail then names the row, and so them.
     */
    @Test
    public void rows_their_author_proves_name_the_author_from_the_time_the_row_of_their_file_does()
    {
        final Map<String, Object> said = useTheRecordPaths();
        said.put("bytesHere", true);
        final byte[] begin = captioned(0xD1, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, RELAYER);
        beginFrom(MEMBER, begin);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, rowById(file.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        final byte[] fresh = captioned(0xD2, "Seen from the hill");
        final GroupMessage plain = fileRow(fresh, MEMBER_KEY, RELAYER);
        beginFrom(MEMBER, fresh);
        assertRows(captionOf(plain), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");

        said.put("bytesHere", false);
        assertEquals(GroupFileRecordClient.NAMED, take(begin));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(file.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");
        assertEquals(GroupFileRecordClient.NAMED, take(fresh));
        assertRows(captionOf(plain), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");
    }

    /**
     * The rows of a caption come from the member whose BEGIN or record brought them: those of the author's own BEGIN
     * from the author, whoever relayed the row of their file.
     */
    @Test
    public void the_rows_of_the_authors_begin_come_from_the_author_whoever_relayed_the_row_of_their_file()
    {
        final byte[] begin = captioned(0xD3, "Seen from the hill");
        final GroupMessage file = signedRow(begin);
        beginFrom(MEMBER, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");
    }

    /**
     * A BEGIN of its author for the row of a file whose bytes are here names no row and opens no transfer, and proves
     * the caption a member relayed in a tail of its hash: its rows come from the author then, and name nobody while
     * the row of their file names nobody.
     */
    @Test
    public void a_begin_of_its_author_with_the_bytes_here_proves_the_caption_a_member_relayed_and_names_no_row()
            throws Exception
    {
        final byte[] begin = captioned(0xF1, "Seen from the hill");
        final GroupMessage file = bytesHere(stored(begin, MEMBER_KEY, RELAYER));
        final List<Long> before = ids(captionOf(file));
        assertRelayed(1, captionOf(file));
        beginFrom(MEMBER, begin);
        assertEquals(before, ids(captionOf(file)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        final GroupMessage after = rowById(file.id);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, after.TRIFA_SYNC_TYPE);
        assertTrue(RELAYER.equalsIgnoreCase(after.tox_group_peer_pubkey_syncer_01));
        assertFalse(NgcGroupFileTransfer.hasIncomingAssembly(group, idOf(begin)));
    }

    /**
     * A BEGIN of its author with another caption, for the row of a file whose bytes are here, takes the place of the
     * caption nothing proved, in one write, its mark last: its rows come from the author and name nobody while the
     * row of their file names nobody.
     */
    @Test
    public void a_begin_of_its_author_with_the_bytes_here_takes_the_place_of_a_caption_nothing_proved()
            throws Exception
    {
        final GroupMessage file = bytesHere(stored(captioned(0xF2, "Seen from the hill", "at noon"), MEMBER_KEY,
                                                   RELAYER));
        final List<String> writes = new ArrayList<>();
        OrmaDatabase.sqldb = told(SqliteJdbcForTest.forSteps(db, sql -> writes.add(
                (db.inTransaction() ? "in " : "out ") + kindOf(sql))), writes);
        final byte[] another = captioned(0xF2, "Another caption");
        beginFrom(MEMBER, another);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Another caption");
        assertEquals(Arrays.asList("in row", "in gone", "in gone", "in mark"), captionWrites(writes));
        assertTrue(markOf(another).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * A BEGIN of its author brings its caption to the row of a file whose bytes are here and that has none: its rows
     * come from the author and name nobody while the row of their file names nobody.
     */
    @Test
    public void a_begin_of_its_author_with_the_bytes_here_brings_its_caption_to_a_row_that_has_none()
            throws Exception
    {
        final byte[] begin = captioned(0xF3, "Seen from the hill");
        final GroupMessage file = bytesHere(fileRow(begin, MEMBER_KEY, RELAYER));
        beginFrom(MEMBER, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        assertTrue(markOf(begin).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * So does a BEGIN of its author for a file that came whole in this run: here it proves the caption a BEGIN from a
     * member toxcore does not know brought, whose rows take the proof of the row of their file, from the author, and
     * are drawn under it.
     */
    @Test
    public void a_begin_of_its_author_for_a_file_that_came_whole_in_this_run_proves_its_caption() throws Exception
    {
        final byte[] begin = captioned(0xF4, "Seen from the hill");
        final GroupMessage file = fileRow(begin, MEMBER_KEY, null);
        beginFrom(UNKNOWN, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");
        bytesHere(file);
        NgcGroupFileTransfer.markReceiveComplete(group, idOf(begin));
        beginFrom(MEMBER, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NONE.value, MEMBER_KEY, "Seen from the hill");
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));
    }

    /**
     * A record its author sent proves, unsigned, the caption in the fields of its tail for the author's row of its
     * file here, and is held: the row stays as it was, and the rows a member relayed in a tail of that hash come from
     * the author then, naming nobody while the row of their file names nobody.
     */
    @Test
    public void a_record_its_author_sent_unsigned_proves_the_caption_of_its_tail_and_is_held()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0xF5, "Seen from the hill");
        final GroupMessage file = stored(begin, MEMBER_KEY, RELAYER);
        final List<Long> before = ids(captionOf(file));
        assertEquals(GroupFileRecordClient.HELD, takeUnsigned(MEMBER_KEY, begin));
        assertEquals(before, ids(captionOf(file)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        final GroupMessage after = rowById(file.id);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, after.TRIFA_SYNC_TYPE);
        assertTrue(RELAYER.equalsIgnoreCase(after.tox_group_peer_pubkey_syncer_01));
    }

    /** A record its author sent unsigned with another caption takes the place of the caption nothing proved. */
    @Test
    public void a_record_its_author_sent_unsigned_takes_the_place_of_a_caption_nothing_proved()
    {
        useTheRecordPaths();
        final GroupMessage file = stored(captioned(0xF6, "Seen from the hill"), MEMBER_KEY, RELAYER);
        final byte[] another = captioned(0xF6, "Another caption");
        assertEquals(GroupFileRecordClient.HELD, takeUnsigned(MEMBER_KEY, another));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Another caption");
        assertTrue(markOf(another).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * Rows of a caption their author proved stand under the row of their file a member relayed, as the rows that
     * member relayed do: they claim the author through that member, as the row does, in a pair and in an album alike.
     * Rows a BEGIN from a member toxcore does not know brought claim the author through nobody, and stand under no
     * file.
     */
    @Test
    public void rows_their_author_proved_stand_under_the_row_of_their_file_a_member_relayed()
    {
        final GroupMessage file = relayedWithItsAuthorsCaption(captioned(0x61, "Seen from the hill"));
        final GroupMessage row = captionOf(file).get(0);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        assertEquals(RELAYER, ChatCaptionHelper.relayer_of(row));
        assertTrue(ChatCaptionHelper.is_group_caption_pair(file, row));
        assertEquals(MediaAlbumUi.groupAuthorOf(file), MediaAlbumUi.groupAuthorOf(row));

        final GroupMessage relayed = stored(captioned(0x62, "Seen from the hill"), MEMBER_KEY, RELAYER);
        assertTrue(ChatCaptionHelper.is_group_caption_pair(relayed, captionOf(relayed).get(0)));
        assertEquals(MediaAlbumUi.groupAuthorOf(relayed), MediaAlbumUi.groupAuthorOf(captionOf(relayed).get(0)));

        final byte[] begin = captioned(0x63, "Seen from the hill");
        final GroupMessage unknown = fileRow(begin, MEMBER_KEY, RELAYER);
        GroupBeginCaption.fromBegin(unknown, unknown.id, BeginFields.ofBegin(begin, begin.length), null);
        assertNull(ChatCaptionHelper.relayer_of(captionOf(unknown).get(0)));
        assertFalse(ChatCaptionHelper.is_group_caption_pair(rowById(unknown.id), captionOf(unknown).get(0)));
    }

    /**
     * Rows of a caption their author proved name the author from the time the row of their file does, whatever names
     * it: the author's 01 03 with its bytes, a record the author signed over another tail, or the author's BEGIN with
     * another tail. The caption the author proved stays. Rows a member relayed that nothing proved go on naming nobody
     * under the row the author's 01 03 named.
     */
    @Test
    public void rows_their_author_proved_name_the_author_from_the_time_the_row_of_their_file_does_whatever_names_it()
    {
        useTheRecordPaths();
        final GroupMessage filled = relayedWithItsAuthorsCaption(captioned(0x64, "Seen from the hill"));
        assertTrue(GroupFileRecordClient.fill(filled, MEMBER_KEY, "the bytes".getBytes(StandardCharsets.UTF_8),
                                              false));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(filled.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(filled), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(filled.id), captionOf(filled).get(0)));

        final GroupMessage signed = relayedWithItsAuthorsCaption(captioned(0x65, "Seen from the hill"));
        assertEquals(GroupFileRecordClient.NAMED, take(captioned(0x65, "Another caption")));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(signed.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(signed), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");

        final GroupMessage begun = relayedWithItsAuthorsCaption(captioned(0x66, "Seen from the hill"));
        beginFrom(MEMBER, captioned(0x66, "Another caption"));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(begun.id).TRIFA_SYNC_TYPE);
        assertRows(captionOf(begun), TRIFA_SYNC_TYPE_NGC_PEERS.value, MEMBER_KEY, "Seen from the hill");

        final GroupMessage relayed = stored(captioned(0x67, "Seen from the hill"), MEMBER_KEY, RELAYER);
        assertTrue(GroupFileRecordClient.fill(relayed, MEMBER_KEY, "the bytes".getBytes(StandardCharsets.UTF_8),
                                              false));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, rowById(relayed.id).TRIFA_SYNC_TYPE);
        assertRelayed(1, captionOf(relayed));
    }

    /**
     * A BEGIN for the row of a file whose bytes are here, from a member other than its author or from one whose key
     * toxcore does not give, brings the caption in its fields when that row keeps the author's signature over the tail
     * it came in: its rows take the proof of the row, from the member it came from, from none for a key not known.
     */
    @Test
    public void a_begin_with_the_bytes_here_brings_the_caption_the_authors_signature_its_files_row_keeps_proves()
            throws Exception
    {
        final byte[] begin = captioned(0x68, "Seen from the hill");
        final GroupMessage file = bytesHere(signedRow(begin));
        beginFrom(UNKNOWN, begin);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS.value, null, "Seen from the hill");
        assertTrue(ChatCaptionHelper.is_group_caption_pair(rowById(file.id), captionOf(file).get(0)));

        GroupHistoryPrivacyTest.Tox.member(OTHER_MEMBER, OTHER, "Other");
        final byte[] relayed = captioned(0x69, "Seen from the hill");
        final GroupMessage other = bytesHere(signedRow(relayed));
        beginFrom(OTHER_MEMBER, relayed);
        assertRows(captionOf(other), TRIFA_SYNC_TYPE_NGC_PEERS.value, OTHER, "Seen from the hill");
    }

    /**
     * A BEGIN of another member for the row of a file whose bytes are here, the row keeping no signature of the author
     * over its tail, brings no caption the author does not prove: none to a row that has none, and none in place of
     * the caption a member relayed.
     */
    @Test
    public void a_begin_of_another_member_with_the_bytes_here_brings_no_caption_its_author_does_not_prove()
            throws Exception
    {
        GroupHistoryPrivacyTest.Tox.member(OTHER_MEMBER, OTHER, "Other");
        final byte[] begin = captioned(0x6A, "Seen from the hill");
        final GroupMessage none = bytesHere(fileRow(begin, MEMBER_KEY, RELAYER));
        beginFrom(OTHER_MEMBER, begin);
        assertTrue(captionOf(none).isEmpty());
        assertFalse(GroupBeginCaption.hasCaption(rowById(none.id)));

        final byte[] relayed = captioned(0x6B, "Seen from the hill");
        final GroupMessage file = bytesHere(stored(relayed, MEMBER_KEY, RELAYER));
        final List<Long> before = ids(captionOf(file));
        beginFrom(OTHER_MEMBER, captioned(0x6B, "Another caption"));
        assertEquals(before, ids(captionOf(file)));
        assertRelayed(1, captionOf(file));
        assertTrue(markOf(relayed).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * Nor does a BEGIN from a member whose key toxcore does not give, for the row of a file whose bytes are here: it
     * proves nothing, and brings no caption to a row that has none, nor in place of the caption a member relayed.
     */
    @Test
    public void a_begin_from_a_member_toxcore_does_not_know_with_the_bytes_here_brings_no_caption_to_a_row()
            throws Exception
    {
        final byte[] begin = captioned(0x6C, "Seen from the hill");
        final GroupMessage none = bytesHere(fileRow(begin, MEMBER_KEY, RELAYER));
        beginFrom(UNKNOWN, begin);
        assertTrue(captionOf(none).isEmpty());
        assertFalse(GroupBeginCaption.hasCaption(rowById(none.id)));

        final byte[] relayed = captioned(0x6D, "Seen from the hill");
        final GroupMessage file = bytesHere(stored(relayed, MEMBER_KEY, RELAYER));
        final List<Long> before = ids(captionOf(file));
        beginFrom(UNKNOWN, captioned(0x6D, "Another caption"));
        assertEquals(before, ids(captionOf(file)));
        assertRelayed(1, captionOf(file));
        assertTrue(markOf(relayed).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * A record another member sent unsigned, for the author's row of its file here, is held and brings no caption: it
     * proves nothing, and the row stays as it was.
     */
    @Test
    public void a_record_another_member_sent_unsigned_for_a_row_here_is_held_and_brings_no_caption()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0x6E, "Seen from the hill");
        final GroupMessage none = fileRow(begin, MEMBER_KEY, RELAYER);
        assertEquals(GroupFileRecordClient.HELD, takeUnsigned(RELAYER, begin));
        assertTrue(captionOf(none).isEmpty());
        final GroupMessage after = rowById(none.id);
        assertFalse(GroupBeginCaption.hasCaption(after));
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, after.TRIFA_SYNC_TYPE);
        assertTrue(RELAYER.equalsIgnoreCase(after.tox_group_peer_pubkey_syncer_01));
    }

    /**
     * A BEGIN of its author for a file that came whole in this run brings no caption when the group's moderation keeps
     * the file out: the rows a BEGIN from a member toxcore does not know brought stay as they were.
     */
    @Test
    public void a_begin_for_a_file_that_came_whole_brings_no_caption_when_the_groups_moderation_keeps_it_out()
            throws Exception
    {
        final byte[] begin = captioned(0x6F, "Seen from the hill");
        final GroupMessage file = fileRow(begin, MEMBER_KEY, null);
        beginFrom(UNKNOWN, begin);
        final List<Long> before = ids(captionOf(file));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");
        bytesHere(file);
        NgcGroupFileTransfer.markReceiveComplete(group, idOf(begin));
        final GroupModerationTest.World world = new GroupModerationTest.World();
        world.now = System.currentTimeMillis();
        GroupModerationAdmitsTest.hold(world, group, GroupModerationRules.Entry.deletionOfFile(
                NgcHskStore.fromHex(MEMBER_KEY), world.now / 1000L - 60L, Arrays.copyOfRange(begin, 8, 40)));
        assertFalse(GroupModeration.admitsLive(group, MEMBER_KEY, GroupModerationRules.WHAT_FILE, idOf(begin)));
        beginFrom(MEMBER, begin);
        assertEquals(before, ids(captionOf(file)));
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, null, "Seen from the hill");
    }

    /**
     * A record its author sent unsigned proves the caption of its tail for the author's row of its file alone: the row
     * of another member under the same file id gets none.
     */
    @Test
    public void a_record_its_author_sent_unsigned_brings_no_caption_to_the_row_of_another_author_of_its_file_id()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0x72, "Seen from the hill");
        fileRow(begin, MEMBER_KEY, RELAYER);
        final GroupMessage theirs = fileRow(begin, OTHER, RELAYER);
        assertEquals(GroupFileRecordClient.HELD, takeUnsigned(MEMBER_KEY, begin));
        assertTrue(captionOf(theirs).isEmpty());
        assertFalse(GroupBeginCaption.hasCaption(rowById(theirs.id)));
    }

    // ---- where a row of a caption its author proved shows its author ----

    /**
     * Over a row of a caption its author proved, under the row of its file a member relayed, the line says "Author not
     * confirmed" while that row names nobody; from the time it names the author, the row is the author's.
     */
    @Test
    public void the_line_over_a_row_of_a_caption_its_author_proved_names_them_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x73, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        final GroupRelayedRowLine line = GroupRelayedRowLine.ofRow(appStrings(), row, row.tox_group_peer_pubkey);
        assertEquals(GroupRelayedRowLine.Shows.NOT_CONFIRMED, line.shows);
        assertEquals(GroupRelayedHistoryTest.AppStrings.value("air_group_author_unconfirmed"), line.line);
        final GroupMessage named = onceNamed(begin, row);
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, named));
    }

    /**
     * Beside such a row the tile is the plain one, and a tap on the author opens no profile, while the row of its file
     * names nobody; from the time it names the author, they are the author's.
     */
    @Test
    public void the_tile_of_a_row_of_a_caption_its_author_proved_is_theirs_from_the_time_its_file_names_them()
    {
        final byte[] begin = captioned(0x74, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_show_plain_author_tile(row, true));
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(false, row, MEMBER_KEY));
        final GroupMessage named = onceNamed(begin, row);
        assertFalse(GroupMessageListHolder_text_incoming_not_read.should_show_plain_author_tile(named, true));
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_open_author_profile(false, named, MEMBER_KEY));
    }

    /**
     * Such a row stands as a run of one while the row of its file names nobody, and takes part in the author's run
     * from the time it names them.
     */
    @Test
    public void a_row_of_a_caption_its_author_proved_joins_their_run_from_the_time_its_file_names_them()
    {
        final byte[] begin = captioned(0x75, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        final AirConversationModel.RunKey alone = AirTranscript.groupRunKey(row);
        assertFalse(alone.joins);
        assertEquals("unattributed:" + MEMBER_KEY, alone.author);
        final AirConversationModel.RunKey run = AirTranscript.groupRunKey(onceNamed(begin, row));
        assertTrue(run.joins);
        assertEquals(MEMBER_KEY, run.author);
    }

    /**
     * A reply to such a row answers the row of its file: its header, which goes to every member, names nobody, by name
     * or by key, while that row names nobody, and the author from the time it names them.
     */
    @Test
    public void a_reply_to_a_row_of_a_caption_its_author_proved_names_them_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x76, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        ChatReplyPreviewController.clear();
        try
        {
            final MessageReplyHelper.ReplyMeta before = replyTo(row);
            assertEquals("", before.senderName);
            assertEquals("", before.senderPubkeyTail);
            final MessageReplyHelper.ReplyMeta after = replyTo(onceNamed(begin, row));
            assertEquals("Member", after.senderName);
            assertTrue(MessageReplyHelper.pubkeyTail(MEMBER_KEY).equalsIgnoreCase(after.senderPubkeyTail));
        }
        finally
        {
            ChatReplyPreviewController.clear();
        }
    }

    /**
     * The list of chats shows such a row under "Author not confirmed" while the row of its file names nobody, and under
     * the author's name from the time it names them.
     */
    @Test
    public void the_list_of_chats_names_the_author_of_a_caption_they_proved_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x77, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        assertEquals(NameRules.isolate(GroupRelayedHistoryTest.AppStrings.value("air_group_author_unconfirmed"))
                     + ": Seen from the hill", ChatListUiHelper.air_group_preview(appStrings(), row));
        assertEquals(NameRules.isolate("Member") + ": Seen from the hill",
                     ChatListUiHelper.air_group_preview(appStrings(), onceNamed(begin, row)));
    }

    /**
     * A search names such a row "Author not confirmed" while the row of its file names nobody, and by the name it came
     * with from the time that row names the author.
     */
    @Test
    public void a_search_names_the_author_of_a_caption_they_proved_from_the_time_its_file_does()
    {
        useTheRecordPaths();
        final byte[] begin = captioned(0x78, "Seen from the hill");
        final GroupMessage relayed = fileRowOf(begin, MEMBER_KEY, RELAYER);
        relayed.tox_group_peername = "Member";
        final GroupMessage file = kept(relayed);
        GroupBeginCaption.fromBegin(file, file.id, BeginFields.ofBegin(begin, begin.length), MEMBER_KEY);
        final GroupMessage row = captionOf(file).get(0);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, MEMBER_KEY, "Seen from the hill");
        assertEquals(GroupRelayedHistoryTest.AppStrings.value("air_group_author_unconfirmed"),
                     GlobalSearchActivity.groupMessageTitle(appStrings(), null, row));
        assertEquals("Member", GlobalSearchActivity.groupMessageTitle(appStrings(), null, onceNamed(begin, row)));
    }

    /**
     * The history of the group gives no name of a member who is not in it now by the rows of a caption they proved,
     * under the row of its file a member relayed, while that row names nobody; from the time it names them, it does.
     */
    @Test
    public void the_history_of_the_group_names_the_author_of_a_caption_they_proved_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x79, "Seen from the hill");
        final GroupMessage relayed = fileRowOf(begin, OTHER, RELAYER);
        relayed.tox_group_peername = "Other";
        final GroupMessage file = kept(relayed);
        GroupBeginCaption.fromBegin(file, file.id, BeginFields.ofBegin(begin, begin.length), OTHER);
        assertRows(captionOf(file), TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, OTHER, "Seen from the hill");
        assertEquals(HelperFriend.member_fallback_label(OTHER), GroupContactExchange.memberName(group, OTHER));

        // The row named as a record of the author signed over that tail names it (nameHere), and with it its caption.
        final GroupMessage named = rowById(file.id);
        named.TRIFA_SYNC_TYPE = TRIFA_SYNC_TYPE_NGC_PEERS.value;
        TrifaToxService.orma.updateGroupMessage().idEq(named.id).TRIFA_SYNC_TYPE(named.TRIFA_SYNC_TYPE).execute();
        GroupBeginCaption.named(named, NgcHistSig.sha256Public(tailOf(begin)));
        assertRows(captionOf(named), TRIFA_SYNC_TYPE_NGC_PEERS.value, OTHER, "Seen from the hill");
        assertEquals("Other", GroupContactExchange.memberName(group, OTHER));
    }

    /**
     * The authors the mentions of the group offer while its list of members is hidden take none by such rows while the
     * row of their file names nobody, and take the author from the time it names them.
     */
    @Test
    public void the_authors_a_mention_offers_take_the_author_of_a_caption_they_proved_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x7A, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        assertFalse(GroupHiddenList.authors(group).contains(MEMBER_KEY));
        onceNamed(begin, row);
        // What it read is kept a few seconds for one group: a read for another makes the next one read the table.
        GroupHiddenList.authors(key("E9"));
        assertTrue(GroupHiddenList.authors(group).contains(MEMBER_KEY));
    }

    /**
     * A forward of such a row names nobody while the row of its file names nobody, and the author from the time it
     * names them.
     */
    @Test
    public void a_forward_of_a_row_of_a_caption_its_author_proved_names_them_from_the_time_its_file_does()
    {
        final byte[] begin = captioned(0x7B, "Seen from the hill");
        final GroupMessage row = provedOf(begin);
        final String nobody = GroupRelayedHistoryTest.AppStrings.value("chat_forwarded_noname");
        assertEquals(AirForward.MARK + nobody + "\nSeen from the hill",
                     FavoritesChatHelper.forwardText(appStrings(), row.id, false).toPeople);
        onceNamed(begin, row);
        assertEquals(AirForward.MARK + NameRules.isolate("Member") + "\nSeen from the hill",
                     FavoritesChatHelper.forwardText(appStrings(), row.id, false).toPeople);
    }

    /** The rows of a caption stand in the topic of their file, of a file without a picture and of a photo alike. */
    @Test
    public void the_rows_of_a_caption_stand_in_the_topic_of_their_file()
    {
        final String topic = "91afa260d5159acd";
        for (final byte[] begin : new byte[][]{inTopic(captioned(0xE1, "Seen from the hill"), topic),
                                               inTopic(withId(photo(), 0xE2), topic)})
        {
            final GroupMessage file = begins(begin);
            assertEquals(topic, file.forum_topic);
            final List<GroupMessage> rows = captionOf(file);
            assertFalse(rows.isEmpty());
            for (final GroupMessage row : rows)
            {
                assertEquals(row.text, topic, row.forum_topic);
            }
        }
    }

    /** A reaction to a row of a caption goes to its file: the row is one a double tap reacts on (QuickReaction). */
    @Test
    public void a_row_of_a_caption_is_reacted_on_as_its_file()
    {
        final GroupMessage file = begins(withId(photo(), 0x71));
        final List<GroupMessage> rows = captionOf(file);
        assertEquals(3, rows.size());
        final GroupMessage row = rows.get(0);
        assertTrue(HelperMessageReaction.groupRowAddressable(row));
        assertTrue(QuickReaction.takes(row, true, false));
        assertEquals(file.id, GroupBeginCaption.fileOf(row).id);
    }

    /**
     * Since 01.01.2027 (docs/PROFILE-BACKUP.md 4.7): after a restore, the switch on, a BEGIN of the author of a
     * member's file whose caption came in a tail of the same hash writes that caption no second time: the rows of the
     * backup are its rows, kept as they are and not written again, and the author proves them, those nothing proved
     * too, from the author.
     */
    @Test
    public void after_a_restore_the_authors_begin_with_the_same_tail_writes_nothing_again_and_proves_its_rows()
            throws Exception
    {
        final byte[] begin = captioned(0x95, "At the river", "Seen from the hill");
        final List<GroupMessage> restored = restoredWithItsTail(begin, true, true, "At the river",
                                                                "Seen from the hill");
        final GroupMessage file = bytesHere(restored.get(0));
        beginFrom(MEMBER, begin);
        final List<GroupMessage> rows = groupRows();
        assertEquals("written once", Arrays.asList("notes.pdf", "At the river", "Seen from the hill"), textsOf(rows));
        assertEquals("the rows of the backup, not written again", idsOf(restored), idsOf(rows));
        for (final GroupMessage row : rows.subList(1, rows.size()))
        {
            assertEquals(row.text, Long.toString(file.id), row.begin_caption);
            assertEquals(row.text, TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
            assertEquals(row.text, MEMBER_KEY, row.tox_group_peer_pubkey_syncer_01);
        }
        assertTrue(markOf(begin).equalsIgnoreCase(rowById(file.id).begin_caption));
    }

    /**
     * After a restore, the switch on, a reply to a member's photo whose caption came in the fields quotes the label of
     * its kind alone, as before the restore, and a reply to a row of that caption is one to its photo: no row of such
     * a caption goes to the group as a quote.
     */
    @Test
    public void after_a_restore_a_reply_to_a_members_photo_or_a_row_of_its_caption_quotes_its_label_alone()
            throws Exception
    {
        final List<GroupMessage> rows = restoredWithItsTail(withId(photo(), 0x96), true, false,
                                                            "Lesson 4: the verbs of motion.", "Море сегодня",
                                                            "البحر اليوم");
        final GroupMessageListFragment shown = MainActivity.group_message_list_fragment;
        final GroupMessageListFragment log = new GroupMessageListFragment();
        log.adapter = new GroupMessagelistAdapter(appStrings(), new ArrayList<>(rows));
        MainActivity.group_message_list_fragment = log;
        ChatReplyPreviewController.clear();
        try
        {
            assertEquals("the label of its kind alone", "Photo", replyTo(rows.get(0)).previewText);
            final MessageReplyHelper.ReplyMeta toRow = replyTo(rows.get(1));
            assertEquals("a reply to a row of its caption is one to its photo", "Photo", toRow.previewText);
        }
        finally
        {
            ChatReplyPreviewController.clear();
            MainActivity.group_message_list_fragment = shown;
        }
    }

    /** After a restore, the switch on, a delete of a member's file here takes the rows of its caption with it. */
    @Test
    public void after_a_restore_a_delete_of_a_members_file_takes_the_rows_of_its_caption() throws Exception
    {
        final List<GroupMessage> rows = restoredWithItsTail(captioned(0x97, "At the river", "Seen from the hill"), true,
                                                            false, "At the river", "Seen from the hill");
        HelperMessageDelete.deleteGroupMessageHere(rowById(rows.get(0).id));
        assertEquals("the delete of its file takes the rows of its caption", Collections.emptyList(),
                     textsOf(groupRows()));
    }

    /**
     * The rows of a member's caption a restore writes, the switch on or off, are rows no serve of the history sends,
     * as every restored row: not to a member that joins, nor in a catch-up, nor with a record.
     */
    @Test
    public void a_restored_caption_of_a_member_is_never_served_as_texts() throws Exception
    {
        int n = 0x98;
        for (final boolean on : new boolean[]{true, false})
        {
            final List<GroupMessage> rows = restoredWithItsTail(captioned(n++, "At the river", "Seen from the hill"),
                                                                on, false, "At the river", "Seen from the hill");
            for (final GroupMessage row : rows.subList(1, rows.size()))
            {
                final String what = row.text + (on ? ", the switch on" : ", the switch off");
                assertFalse(what, NgcHistoryServePolicy.isServable(row));
                assertFalse(what, NewMemberHistoryServer.asRows(Collections.singletonList(row)).get(0).firstHand);
                assertFalse(what, NgcHistoryCatchUp.APP.serves(row));
                assertFalse(what, GroupFileRecordServer.APP.serves(row));
            }
        }
    }

    /** Step 10266: the column, null on every row of before, its index, and sorm writing, reading and setting it. */
    @Test
    public void the_step_10266_adds_the_column_and_its_index_and_sorm_keeps_it()
    {
        assertTrue(AppSchemaForTest.version() >= STEP);
        final String main = read(JAVA + "MainActivity.java");
        final String at = main.substring(main.indexOf("if (new_version == " + STEP + ")"));
        assertEquals("{run_multi_sql(\"ALTERTABLEGroupMessageADDCOLUMNbegin_captionTEXT\");"
                     + "run_multi_sql(\"CREATEINDEXIFNOTEXISTS`index_begin_caption_on_GroupMessage`ON`GroupMessage`"
                     + "(`begin_caption`)WHERE`begin_caption`ISNOTNULL\");}",
                     bare(body(at, "if (new_version == " + STEP + ")")));
        try (Cursor c = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'index'"
                                    + " AND name = 'index_begin_caption_on_GroupMessage'", null))
        {
            assertTrue(c.moveToFirst());
        }

        final GroupMessage before = text("Peace");
        final long plain = TrifaToxService.orma.insertIntoGroupMessage(before);
        assertNull(rowById(plain).begin_caption);
        final GroupMessage m = text("Look");
        m.begin_caption = "AB".repeat(32);
        final long id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(id > 0);
        final GroupMessage back = rowById(id);
        assertEquals(m.begin_caption, back.begin_caption);
        assertTrue(back.toString().contains(", begin_caption=" + m.begin_caption));
        TrifaToxService.orma.updateGroupMessage().idEq(id).begin_caption("cd".repeat(32)).execute();
        final List<GroupMessage> set = TrifaToxService.orma.selectFromGroupMessage().begin_captionEq("cd".repeat(32))
                                                           .toList();
        assertEquals(1, set.size());
        assertEquals(id, set.get(0).id);
    }

    /** The places that read the fields, and those that send a reply, a reaction and a delete of a row to its file. */
    @Test
    public void it_is_wired_where_a_begin_and_a_record_come_and_where_a_row_is_answered_served_and_deleted()
    {
        final String transfer = bare(body(read(JAVA + "NgcGroupFileTransfer.java"),
                                          "static void handleIncomingBegin("));
        // A file whole here, or whose bytes are here, takes the caption of a BEGIN its author proves.
        assertInOrder(transfer,
                      "if(isReceiveAlreadyComplete(groupId,msgIdHex)){if(GroupModeration.admitsLive(groupId,"
                      + "beginFromPubkey,GroupModerationRules.WHAT_FILE,msgIdHex)){GroupFileRecordClient"
                      + ".captionOfItsBegin(groupId,msgIdHex,beginFromPubkey,BeginFields.ofBegin(data,"
                      + "Math.min(length,data.length)));}return;}",
                      "finalBeginFields.Captioncaption=BeginFields.ofBegin(data,Math.min(length,data.length));"
                      + "finalGroupMessagedbMessage=HelperGroup.find_group_message_by_msg_id_hash(groupId,msgIdHex);",
                      "if(isGroupMessageMediaReady(dbMessage,null)){GroupFileRecordClient.captionOfItsBegin(groupId,"
                      + "msgIdHex,beginFromPubkey,caption);return;}",
                      "GroupFileRecordClient.namedByItsBegin(dbMessage,beginFromPubkey,displayFilename,totalSize);"
                      + "GroupBeginCaption.fromBegin(dbMessage,dbMessage.id,caption,beginFromPubkey);}",
                      "meta.sentMs=sentMs;meta.caption=caption;meta.captionFrom=beginFromPubkey;"
                      + "HelperGroup.handle_incoming_group_file_begin(groupNumber,peerId,groupId,msgId,meta);",
                      "asm.sentMs=sentMs;asm.caption=caption;asm.captionFrom=beginFromPubkey;");

        final String helper = read(JAVA + "HelperGroup.java");
        assertTrue(bare(body(helper, "static void handle_incoming_group_file_begin(")).contains(
                "finallongrow_id=insert_into_group_message_db(m,viewing);"
                + "GroupBeginCaption.fromBegin(m,row_id,asm.caption,asm.captionFrom);"
                + "if(AutoDeleteGroup.fileTold(groupId,row_id)){notify_incoming_group_file(groupId,m,displayName);}"));
        // A file whose caption mentions us is told as a text that mentions us is, each way it is told.
        assertInOrder(bare(body(helper, "static void handle_incoming_group_file_complete(")),
                      "row_id=insert_into_group_message_db(m,false);}"
                      + "GroupBeginCaption.fromBegin(m,row_id,asm.caption,asm.captionFrom);"
                      + "finalbooleanmentionsUs=GroupBeginCaption.mentionsUs(m);"
                      + "if((mentionsUs?should_notify_incoming_group_file_mention(group_id,peer_pubkey,groupDb)"
                      + ":should_notify_incoming_group_file(group_id,peer_pubkey,groupDb))"
                      + "&&AutoDeleteGroup.fileTold(group_id,row_id))",
                      "if(!ForumTopicNotify.holdsBack(group_id,m.forum_topic,mentionsUs)){change_msg_notification(");
        assertInOrder(bare(body(helper, "static void notify_incoming_group_file(")),
                      "finalbooleanmentionsUs=GroupBeginCaption.mentionsUs(m);"
                      + "if(mentionsUs?!should_notify_incoming_group_file_mention(groupId,m.tox_group_peer_pubkey,"
                      + "groupDb):!should_notify_incoming_group_file(groupId,m.tox_group_peer_pubkey,groupDb))"
                      + "{return;}if(ForumTopicNotify.holdsBack(groupId,m.forum_topic,mentionsUs)){return;}",
                      "change_msg_notification(");
        assertEquals("{try{finalbooleanmuted=(groupDb!=null)&&ChatMute.isMutedNow(groupDb.muted_until);"
                     + "if((muted||group_notification_silent_peer_get(groupId,peerPubkey))"
                     + "&&!KhandaqCommunity.mentionBreaksMute(groupId,muted)){returnfalse;}"
                     + "return!GroupHiddenMembers.isHidden(groupId,peerPubkey);}"
                     + "catch(Exceptionignored){returnfalse;}}",
                     bare(body(helper, "private static boolean should_notify_incoming_group_file_mention(")));

        final String records = bare(read(JAVA + "GroupFileRecordClient.java"));
        // A record from its author proves the caption of its tail for the author's rows of its file here, signed or
        // not.
        assertInOrder(bare(body(read(JAVA + "GroupFileRecordClient.java"), "static int take(")),
                      "if(!proved){if(senderKey.equalsIgnoreCase(author)){for(finalGroupMessagerow:here){"
                      + "if(author.equalsIgnoreCase(row.tox_group_peer_pubkey)){GroupBeginCaption.fromRecord(row,"
                      + "row.id,BeginFields.ofRecordTail(r.fileId,r.name,r.tail),senderKey,false);}}}returnHELD;}",
                      "m.id=rowId;",
                      "GroupBeginCaption.fromRecord(m,rowId,BeginFields.ofRecordTail(r.fileId,r.name,r.tail),"
                      + "senderKey,proved);if(tells(sessionRow,proved,senderIsAuthor,m.sent_timestamp,nowMs))");
        // A proved record names the rows of its file here nobody named, and takes the caption of its tail, and the
        // rows of the caption the author proved take the proof of the row; a row of its author's file named already,
        // or first-hand, takes that caption alone.
        assertInOrder(bare(body(read(JAVA + "GroupFileRecordClient.java"), "private static int nameHere(")),
                      "if(!namedBy(row,r,display)){if(ofItsAuthor(row,r,display)){captionOf(row,r,senderKey);}"
                      + "continue;}",
                      "GroupFileTailBook.keep(row,r.tail);}d.update(row);captionOf(row,r,senderKey);"
                      + "GroupBeginCaption.onFileNamed(row);};");
        assertEquals("{GroupBeginCaption.fromRecord(row,row.id,BeginFields.ofRecordTail(r.fileId,r.name,r.tail),"
                     + "senderKey,true);GroupBeginCaption.named(row,r.tailSha256);}",
                     bare(body(read(JAVA + "GroupFileRecordClient.java"), "private static void captionOf(")));
        assertTrue(records.contains("d.update(row);if(tail!=null){GroupBeginCaption.namedByItsAuthor(row,"
                                    + "NgcHistSig.sha256Public(tail));}GroupBeginCaption.onFileNamed(row);"
                                    + "returntrue;"));
        // The 01 03 of its author names the row of its file, and with it the rows of its caption the author proved.
        assertTrue(bare(body(read(JAVA + "GroupFileRecordClient.java"), "static boolean fill(")).contains(
                "d.update(row);if(how==FILL_AND_NAME){GroupBeginCaption.onFileNamed(row);}returntrue;"));

        assertTrue(bare(body(read(JAVA + "NgcHistoryServePolicy.java"), "static boolean isServable(")).contains(
                "if(GroupBeginCaption.isCaptionRow(gm)){returnfalse;}"));

        final String reply = read(JAVA + "ChatReplyPreviewController.java");
        assertTrue(bare(body(reply, "static void startReplyToGroupMessage(final Context context, final GroupMessage "
                                    + "message)")).startsWith(
                "{if(GroupBeginCaption.isCaptionRow(message)){finalGroupMessagefile=GroupBeginCaption.fileOf(message);"
                + "if(file!=null){startReplyToGroupMessage(context,file);}return;}"));
        assertTrue(bare(body(reply, "private static String previewTextForGroupMessage(")).contains(
                "finalStringcaption=((under==null)||GroupBeginCaption.isCaptionRow(under))?null"
                + ":MediaAlbumUi.shownText(context,under);"));
        assertTrue(bare(body(read(JAVA + "MediaAlbumUi.java"), "static String quoteOf(")).contains(
                "finalStringcaption=GroupBeginCaption.isCaptionRow(album.caption)?null:album.captionText(context);"));

        final String reaction = read(JAVA + "HelperMessageReaction.java");
        assertTrue(bare(body(reaction, "static void toggleOwnGroupReaction(")).startsWith(
                "{if(GroupBeginCaption.isCaptionRow(gm)){toggleOwnGroupReaction(GroupBeginCaption.fileOf(gm),emoji);"
                + "return;}"));
        assertTrue(bare(body(reaction, "static boolean groupRowAddressable(")).contains(
                "&&((groupAnchorType(gm)!=0)||GroupBeginCaption.namesItsFile(gm))&&"));

        final String delete = read(JAVA + "HelperMessageDelete.java");
        assertInOrder(bare(body(delete, "static void deleteGroupMessageHere(")),
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();",
                      "GroupBeginCaption.deleteWith(gm);AirRepository.onGroupMessageDeleted(gm.group_identifier);");
        assertInOrder(bare(body(delete, "static void handleIncomingGroupDelete(")),
                      "orma.deleteFromGroupMessage().idEq(gm.id).execute();",
                      "GroupBeginCaption.deleteWith(gm);AirRepository.onGroupMessageDeleted(groupIdentifier);");
        // A row of a caption that another takes the place of is remembered for the replies to it before it goes.
        assertInOrder(bare(body(read(JAVA + "GroupBeginCaption.java"), "private static void replace(")),
                      "HelperReply.rememberDeletedReplyTarget(row);"
                      + "orma.deleteFromGroupMessage().idEq(row.id).execute();");
        final String task = body(read(JAVA + "MainActivity.java"),
                                 "static class delete_selected_group_messages_asynchtask");
        assertInOrder(bare(body(task, "protected String doInBackground(Void... voids)")),
                      "Collections.sort(ids_snapshot,",
                      "ids_snapshot.addAll(GroupBeginCaption.rowIdsOf(ids_snapshot));"
                      + "Iteratori=ids_snapshot.iterator();");
    }

    // ---- what comes ----

    /**
     * The row of the member's file of this BEGIN appears, as its first chunk came or as the downloads setting keeps
     * its bytes back (HelperGroup.handle_incoming_group_file_begin), with the caption read from its fields
     * (NgcGroupFileTransfer.handleIncomingBegin): the row as stored.
     */
    private GroupMessage begins(final byte[] begin)
    {
        final NgcGroupFileTransfer.IncomingAssembly asm = new NgcGroupFileTransfer.IncomingAssembly();
        asm.msgId = Arrays.copyOfRange(begin, 8, 40);
        asm.groupId = group;
        asm.groupNumber = GroupHistoryPrivacyTest.Tox.group;
        asm.peerId = MEMBER;
        asm.senderPubkey = MEMBER_KEY;
        asm.filename = nameOf(begin);
        asm.displayFilename = asm.filename;
        asm.totalSize = ByteBuffer.wrap(begin, 299, 8).getLong();
        asm.caption = BeginFields.ofBegin(begin, begin.length);
        asm.captionFrom = MEMBER_KEY;
        HelperGroup.handle_incoming_group_file_begin(asm.groupNumber, MEMBER, group, asm.msgId, asm);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().msg_id_hashEq(idOf(begin))
                                                            .toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    /**
     * The row of the file of {@code author} of this BEGIN as the history keeps one before its bytes, first-hand, or of
     * nobody's as the member {@code relayer} relayed it when not null; then the rows of the caption of its BEGIN, from
     * that member, else from the author. The row names no file: the library of the encrypted store the files are kept
     * in is not in these tests.
     */
    private GroupMessage stored(final byte[] begin, final String author, final String relayer)
    {
        final GroupMessage m = fileRow(begin, author, relayer);
        GroupBeginCaption.fromBegin(m, m.id, BeginFields.ofBegin(begin, begin.length),
                                    (relayer != null) ? relayer : author);
        return rowById(m.id);
    }

    /**
     * The row of the member's file of this BEGIN as the relayer relayed it, nobody's, with the caption of the BEGIN as
     * its author's own BEGIN or record proves it: rows that name nobody, from the author.
     */
    private GroupMessage relayedWithItsAuthorsCaption(final byte[] begin)
    {
        final GroupMessage m = fileRow(begin, MEMBER_KEY, RELAYER);
        GroupBeginCaption.fromBegin(m, m.id, BeginFields.ofBegin(begin, begin.length), MEMBER_KEY);
        final List<GroupMessage> rows = captionOf(m);
        assertFalse(rows.isEmpty());
        for (final GroupMessage row : rows)
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
            assertTrue(MEMBER_KEY.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01));
        }
        return rowById(m.id);
    }

    /**
     * The first row of the caption of this BEGIN as its author proved it, under the member's row of its file the
     * relayer relayed, which names nobody (relayedWithItsAuthorsCaption): hidden as that row is. The paths that name a
     * row run on the tables of the test.
     */
    private GroupMessage provedOf(final byte[] begin)
    {
        useTheRecordPaths();
        final GroupMessage row = captionOf(relayedWithItsAuthorsCaption(begin)).get(0);
        assertTrue(GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, row));
        return row;
    }

    /**
     * The row {@code row} of a caption once a record its author signed over the tail of {@code begin}, from the
     * relayer, names the row of its file, and with it the rows of its caption.
     */
    private GroupMessage onceNamed(final byte[] begin, final GroupMessage row)
    {
        assertEquals(GroupFileRecordClient.NAMED, take(begin));
        final GroupMessage named = rowById(row.id);
        assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, named.TRIFA_SYNC_TYPE);
        return named;
    }

    /** What the header of a reply to {@code row} carries, as it goes to every member. */
    private static MessageReplyHelper.ReplyMeta replyTo(final GroupMessage row)
    {
        ChatReplyPreviewController.startReplyToGroupMessage(appStrings(), row);
        final MessageReplyHelper.ParsedMessage sent =
                MessageReplyHelper.parse(ChatReplyPreviewController.composeOutgoingText("Who wrote this?"));
        assertNotNull(sent.reply);
        return sent.reply;
    }

    /** The app's strings, as a phone in English shows them. */
    private static Context appStrings()
    {
        return new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
    }

    /** The row of the file of {@code author} of this BEGIN as stored has it, with no caption yet. */
    private GroupMessage fileRow(final byte[] begin, final String author, final String relayer)
    {
        return kept(fileRowOf(begin, author, relayer));
    }

    /**
     * The row of the member's file of this BEGIN as a record the relayer relayed made it, which the author signed over
     * the tail of the BEGIN and which withheld that tail: named, from the relayer, with no caption.
     */
    private GroupMessage signedRow(final byte[] begin)
    {
        final GroupMessage m = fileRowOf(begin, MEMBER_KEY, RELAYER);
        m.TRIFA_SYNC_TYPE = TRIFA_SYNC_TYPE_NGC_PEERS.value;
        m.file_sig_ts = System.currentTimeMillis() / 1000L - 60L;
        m.file_sha256 = NgcHskStore.toHex(filled(32, 0x5A));
        m.file_sig = NgcHskStore.toHex(filled(64, 0x5B));
        m.file_tail_sha256 = markOf(begin);
        return kept(m);
    }

    /** The bytes of the file of {@code file} here, whole, where its row says: the row as stored then. */
    private GroupMessage bytesHere(final GroupMessage file) throws Exception
    {
        final File bytes = folder.newFile("file" + file.id + ".bin");
        try (RandomAccessFile out = new RandomAccessFile(bytes, "rw"))
        {
            out.setLength(file.filesize);
        }
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).filename_fullpath(bytes.getAbsolutePath()).execute();
        final GroupMessage row = rowById(file.id);
        assertTrue(HelperFiletransfer.isGroupMessageMediaReady(row, null));
        return row;
    }

    private static GroupMessage kept(final GroupMessage m)
    {
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0);
        return rowById(m.id);
    }

    private GroupMessage fileRowOf(final byte[] begin, final String author, final String relayer)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.rcvd_timestamp = System.currentTimeMillis();
        m.msg_id_hash = idOf(begin);
        m.message_id_tox = "";
        m.file_name = nameOf(begin);
        m.file_name_came = m.file_name;
        m.text = m.file_name;
        m.filesize = ByteBuffer.wrap(begin, 299, 8).getLong();
        m.read = true;
        m.was_synced = relayer != null;
        m.TRIFA_SYNC_TYPE = (relayer != null) ? TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value
                                              : TRIFA_SYNC_TYPE_NONE.value;
        m.tox_group_peer_pubkey_syncer_01 = relayer;
        return m;
    }

    /**
     * The BEGIN as it comes from the member {@code peer} (NgcGroupFileTransfer.handleIncomingBegin), the downloads
     * setting keeping its bytes back.
     */
    private static void beginFrom(final long peer, final byte[] begin)
    {
        final int mode = MainActivity.PREF__attachment_download_mode;
        MainActivity.PREF__attachment_download_mode = 0;
        try
        {
            NgcGroupFileTransfer.handleIncomingBegin(GroupHistoryPrivacyTest.Tox.group, peer, begin, begin.length);
        }
        finally
        {
            MainActivity.PREF__attachment_download_mode = mode;
        }
    }

    /** The rows of the caption of {@code file} as the table keeps them, the first first. */
    private List<GroupMessage> captionOf(final GroupMessage file)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                          .orderBySent_timestampAsc().toList())
        {
            if ((row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value)
                && Long.toString(file.id).equals(row.begin_caption))
            {
                out.add(row);
            }
        }
        return out;
    }

    private static void assertCaption(final GroupMessage file, final JsonArray words, final byte[] source)
    {
        final List<GroupMessage> rows = new ArrayList<>();
        for (final GroupMessage row : TrifaToxService.orma.selectFromGroupMessage().orderBySent_timestampAsc()
                                                          .toList())
        {
            if (Long.toString(file.id).equals(row.begin_caption))
            {
                rows.add(row);
            }
        }
        assertEquals(file.file_name, words.size(), rows.size());
        for (int j = 0; j < rows.size(); j++)
        {
            assertEquals(new String(hex(words.get(j)), StandardCharsets.UTF_8), rows.get(j).text);
        }
        assertTrue(NgcHskStore.toHex(NgcHistSig.sha256Public(source)).equalsIgnoreCase(file.begin_caption));
    }

    /** {@code count} rows of a caption that name nobody, as the member that relayed them brought them. */
    private static void assertRelayed(final int count, final List<GroupMessage> rows)
    {
        assertEquals(count, rows.size());
        for (final GroupMessage row : rows)
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
            assertTrue(RELAYER.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01));
        }
    }

    /**
     * The rows of a caption say {@code texts}, in their order, each of the proof {@code syncType} and from the member
     * {@code from}: null for none.
     */
    private static void assertRows(final List<GroupMessage> rows, final int syncType, final String from,
                                   final String... texts)
    {
        assertEquals(Arrays.asList(texts), textsOf(rows));
        for (final GroupMessage row : rows)
        {
            assertEquals(row.text, syncType, row.TRIFA_SYNC_TYPE);
            final String came = row.tox_group_peer_pubkey_syncer_01;
            assertEquals(row.text, from, (came == null) ? null : came.toUpperCase(Locale.ROOT));
        }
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

    private static List<Long> idsOf(final List<GroupMessage> rows)
    {
        final List<Long> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.id);
        }
        return out;
    }

    // ---- a restore of a backup ----

    /**
     * The group restored from a backup made a day ago (AndroidBackupImport), in place of the row of the group this test
     * has, the switch of the fields on ({@code on}) or off while it runs: the line of the member's file of this BEGIN
     * with the tail its caption came in (captionTail), then the line of each row of that caption, {@code words}, which
     * names the file (captionOf), unconfirmed when {@code unconfirmed}. The rows it wrote, the file's first. The row of
     * the file names no file, as fileRowOf: the library of the encrypted store the files are kept in is not in these
     * tests.
     */
    private List<GroupMessage> restoredWithItsTail(final byte[] begin, final boolean on, final boolean unconfirmed,
                                                   final String... words) throws IOException
    {
        long before = 0L;
        for (final GroupMessage row : groupRows())
        {
            before = Math.max(before, row.id);
        }
        final boolean sendWas = GroupCaptionFields.sendOn;
        GroupCaptionFields.sendOn = on;
        try
        {
            TrifaToxService.orma.deleteFromGroupDB().group_identifierEq(group).execute();
            final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
            final Map<String, Object> header = new LinkedHashMap<>();
            header.put("chat", "group");
            header.put("key", group.toUpperCase(Locale.ROOT));
            restore.chat(header);
            final long t = System.currentTimeMillis() - 24L * 60L * 60L * 1000L;
            final Map<String, Object> file = new LinkedHashMap<>();
            file.put("name", nameOf(begin));
            file.put("size", ByteBuffer.wrap(begin, 299, 8).getLong());
            file.put("id", idOf(begin));
            final Map<String, Object> line = new LinkedHashMap<>();
            line.put("t", t);
            line.put("from", MEMBER_KEY);
            line.put("name", "Member");
            line.put("file", file);
            line.put("captionTail", markOf(begin).toUpperCase(Locale.ROOT));
            restore.message(line);
            for (int j = 0; j < words.length; j++)
            {
                final Map<String, Object> row = new LinkedHashMap<>();
                row.put("t", t + 1L + j);
                row.put("from", MEMBER_KEY);
                row.put("name", "Member");
                row.put("text", words[j]);
                if (unconfirmed)
                {
                    row.put("unconfirmed", true);
                }
                row.put("captionOf", idOf(begin));
                restore.message(row);
            }
            restore.chatEnd(0);
        }
        finally
        {
            GroupCaptionFields.sendOn = sendWas;
        }
        final List<GroupMessage> rows = new ArrayList<>();
        for (final GroupMessage row : groupRows())
        {
            if (row.id > before)
            {
                rows.add(row);
            }
        }
        assertEquals(1 + words.length, rows.size());
        db.execSQL("UPDATE GroupMessage SET path_name = NULL WHERE id = ?", new Object[]{rows.get(0).id});
        rows.set(0, rowById(rows.get(0).id));
        return rows;
    }

    /** The rows of the group, in the order they were written. */
    private List<GroupMessage> groupRows()
    {
        return TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group).orderByIdAsc().toList();
    }

    // ---- what names a row of the history ----

    /**
     * The record client and the signatures of files as the app has them (GroupFileRecordClient.APP), but that no byte
     * of a member's file is here or coming, its bytes are taken and written without a file, a member's record is in
     * its time and taken, and the key of its author verifies its signature: the paths that name a row run on the
     * tables of the test. Returns what the device says, by the names of its methods, for a test to change.
     */
    private static Map<String, Object> useTheRecordPaths()
    {
        final Map<String, Object> said = new HashMap<>();
        said.put("bytesHere", false);
        said.put("receiving", false);
        said.put("takes", true);
        said.put("fits", true);
        said.put("write", true);
        said.put("session", NewMemberHistory.ACCEPT_TODAY);
        said.put("takesPrivate", false);
        said.put("takesRecent", true);
        said.put("mutedOrKicked", false);
        said.put("deleted", false);
        said.put("keptOut", false);
        for (final String nothing : new String[]{"booked", "sourceCame", "proved", "privateRowCame"})
        {
            said.put(nothing, null);
        }
        GroupFileRecordClient.useForTest((GroupFileRecordClient.Device) Proxy.newProxyInstance(
                GroupFileRecordClient.Device.class.getClassLoader(), new Class<?>[]{GroupFileRecordClient.Device.class},
                (proxy, method, args) -> {
                    if (said.containsKey(method.getName()))
                    {
                        return said.get(method.getName());
                    }
                    try
                    {
                        method.setAccessible(true);
                        return method.invoke(GroupFileRecordClient.APP, args);
                    }
                    catch (InvocationTargetException e)
                    {
                        throw e.getCause();
                    }
                }));
        GroupFileSignature.useForTest(null, new GroupFileSignature.Keys()
        {
            @Override
            public String ours(final String groupId)
            {
                return null;
            }

            @Override
            public byte[] sign(final String groupId, final byte[] preimage)
            {
                return null;
            }

            @Override
            public byte[] oursHsk(final String groupId)
            {
                return null;
            }

            @Override
            public byte[] theirs(final String groupId, final String memberKey)
            {
                return filled(32, 0x0B);
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return true;
            }
        }, null, null);
        return said;
    }

    /** The record of the member's file of {@code begin}, signed by its author over its tail, from the relayer. */
    private int take(final byte[] begin)
    {
        return take(begin, tailOf(begin));
    }

    /** As {@link #take(byte[])}, with the tail {@code sent}: none for a record that withholds it. */
    private int take(final byte[] begin, final byte[] sent)
    {
        final GroupFileRecord.Record r = new GroupFileRecord.Record(
                Arrays.copyOfRange(begin, 8, 40), NgcHskStore.fromHex(MEMBER_KEY),
                System.currentTimeMillis() / 1000L - 60L, "Member".getBytes(StandardCharsets.UTF_8),
                GroupFileRecord.FLAG_SIGNED | ((sent.length == 0) ? GroupFileRecord.FLAG_WITHHELD : 0),
                ByteBuffer.wrap(begin, 299, 8).getLong(), filled(32, 0x5A), filled(64, 0x5B),
                nameOf(begin).getBytes(StandardCharsets.UTF_8), NgcHistSig.sha256Public(tailOf(begin)), sent);
        return GroupFileRecordClient.take(GroupHistoryPrivacyTest.Tox.group, group, RELAYER, r,
                                          System.currentTimeMillis());
    }

    /** The record of the member's file of {@code begin}, unsigned, with its tail, from the member {@code from}. */
    private int takeUnsigned(final String from, final byte[] begin)
    {
        final GroupFileRecord.Record r = new GroupFileRecord.Record(
                Arrays.copyOfRange(begin, 8, 40), NgcHskStore.fromHex(MEMBER_KEY),
                System.currentTimeMillis() / 1000L - 60L, "Member".getBytes(StandardCharsets.UTF_8), 0,
                ByteBuffer.wrap(begin, 299, 8).getLong(), null, null, nameOf(begin).getBytes(StandardCharsets.UTF_8),
                NgcHistSig.sha256Public(tailOf(begin)), tailOf(begin));
        return GroupFileRecordClient.take(GroupHistoryPrivacyTest.Tox.group, group, from, r,
                                          System.currentTimeMillis());
    }

    /**
     * The author's own BEGIN for the row of its file here, as NgcGroupFileTransfer.handleIncomingBegin takes it: kept
     * for its signature, then naming the row. Whether it named it.
     */
    private boolean beginOfItsAuthor(final GroupMessage file, final byte[] begin)
    {
        GroupFileSignature.onOffer(group, MEMBER_KEY, GroupFileSignature.ofBegin(begin, begin.length),
                                   System.currentTimeMillis());
        return GroupFileRecordClient.namedByItsBegin(file, MEMBER_KEY, nameOf(begin), file.filesize);
    }

    // ---- the writes of a caption ----

    /** {@code connection}, which says in {@code writes} each commit of it and each change of its auto-commit. */
    private static Connection told(final Connection connection, final List<String> writes)
    {
        return (Connection) Proxy.newProxyInstance(GroupBeginCaptionTest.class.getClassLoader(),
                                                   new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                    if (method.getName().equals("commit") || method.getName().equals("setAutoCommit"))
                    {
                        writes.add(method.getName() + ((args == null) ? "" : " " + args[0]));
                    }
                    try
                    {
                        return method.invoke(connection, args);
                    }
                    catch (InvocationTargetException e)
                    {
                        throw e.getCause();
                    }
                });
    }

    /**
     * What a statement that writes does to the rows of a caption: "row" stores one, "gone" deletes one, "mark" sets
     * the mark of a row; "other" for anything else.
     */
    private static String kindOf(final String sql)
    {
        if (sql.startsWith("insert into GroupMessage("))
        {
            return "row";
        }
        if (sql.startsWith("DELETE FROM \"GroupMessage\""))
        {
            return "gone";
        }
        if (sql.startsWith("UPDATE \"GroupMessage\"") && sql.contains(" begin_caption=?"))
        {
            return "mark";
        }
        return "other";
    }

    /** Of {@code writes}, from the first write of the rows of a caption to its last, all but the other writes. */
    private static List<String> captionWrites(final List<String> writes)
    {
        int first = -1;
        int last = -1;
        for (int i = 0; i < writes.size(); i++)
        {
            if (writes.get(i).endsWith(" row") || writes.get(i).endsWith(" gone") || writes.get(i).endsWith(" mark"))
            {
                first = (first < 0) ? i : first;
                last = i;
            }
        }
        final List<String> out = new ArrayList<>();
        for (int i = Math.max(first, 0); i <= last; i++)
        {
            if (!writes.get(i).endsWith(" other"))
            {
                out.add(writes.get(i));
            }
        }
        return out;
    }

    private static GroupMessage rowById(final long id)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static List<Long> ids(final List<GroupMessage> rows)
    {
        final List<Long> out = new ArrayList<>();
        for (final GroupMessage row : rows)
        {
            out.add(row.id);
        }
        return out;
    }

    /** A text of the member, as a row of before. */
    private GroupMessage text(final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = MEMBER_KEY;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.message_id_tox = "0a0b0c0d";
        m.text = words;
        return m;
    }

    /** Our key as the handles of the members of the group have it, with our handle (GroupMentionHelper). */
    private Map.Entry<String, String> ourHandle()
    {
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(
                HelperGroup.dedupe_group_members_for_display(HelperGroup.collect_group_members_for_display(group)));
        for (final Map.Entry<String, String> entry : handles.entrySet())
        {
            if (entry.getKey().equalsIgnoreCase(self))
            {
                return entry;
            }
        }
        throw new AssertionError("no handle of ours among " + handles.keySet());
    }

    /** The block of mentions that names a member by key and handle, as a client writes it before the words. */
    private static String mentions(final Map.Entry<String, String> member)
    {
        final GroupMentionHelper.MentionEntry entry = new GroupMentionHelper.MentionEntry();
        entry.pubkey = member.getKey();
        entry.handle = member.getValue();
        return GroupMentionHelper.encodeMentionsBlock("", Collections.singletonList(entry));
    }

    // ---- the BEGINs of the vectors ----

    /** The BEGIN of the photo of the vectors with its poster and a caption of three messages. */
    private static byte[] photo()
    {
        return hex(vectors.getAsJsonObject("tailFields").get("expectHex"));
    }

    /** A case of tailFieldsRead by the start of what it says. */
    private static JsonObject tailRead(final String what)
    {
        for (final JsonElement e : vectors.getAsJsonArray("tailFieldsRead"))
        {
            if (e.getAsJsonObject().get("what").getAsString().startsWith(what))
            {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("no case " + what);
    }

    /** The BEGIN of the file of the vectors without a picture, its id ending in {@code n}, with this caption. */
    private static byte[] captioned(final int n, final String... messages)
    {
        final byte[] plain = hex(tailRead("a file without a").get("hex"));
        final ByteArrayOutputStream value = new ByteArrayOutputStream();
        value.write(messages.length);
        for (final String message : messages)
        {
            final byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
            value.write(bytes.length >> 8);
            value.write(bytes.length & 0xFF);
            value.write(bytes, 0, bytes.length);
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(plain, 0, BeginTail.BEGIN_V1_LENGTH + BeginTail.HEADER);
        out.write(BeginFields.FIELD_CAPTION);
        out.write(value.size() >> 8);
        out.write(value.size() & 0xFF);
        out.write(value.toByteArray(), 0, value.size());
        return withId(out.toByteArray(), n);
    }

    /** The BEGIN with the last byte of its file id {@code n}: a file of its own. */
    private static byte[] withId(final byte[] begin, final int n)
    {
        final byte[] out = begin.clone();
        out[39] = (byte) n;
        return out;
    }

    /** The BEGIN of the file in the topic {@code topic}: its id as a file sent there takes it (ForumTopicRules). */
    private static byte[] inTopic(final byte[] begin, final String topic)
    {
        final byte[] out = begin.clone();
        final byte[] id = NgcHskStore.fromHex(ForumTopicRules.fileIdIn(idOf(begin), topic));
        System.arraycopy(id, 0, out, 8, 32);
        return out;
    }

    /** The tail of a BEGIN of v1. */
    private static byte[] tailOf(final byte[] begin)
    {
        return Arrays.copyOfRange(begin, BeginTail.BEGIN_V1_LENGTH, begin.length);
    }

    /** The mark of the caption of a BEGIN of v1 on the row of its file: the hash of its tail, in hex. */
    private static String markOf(final byte[] begin)
    {
        return NgcHskStore.toHex(NgcHistSig.sha256Public(tailOf(begin)));
    }

    /** The file id of a BEGIN as the row of its file keeps it. */
    private static String idOf(final byte[] begin)
    {
        return NgcHskStore.toHex(Arrays.copyOfRange(begin, 8, 40)).toUpperCase(Locale.ROOT);
    }

    private static String nameOf(final byte[] begin)
    {
        int end = 44;
        while (end < 44 + 255 && begin[end] != 0)
        {
            end++;
        }
        return new String(begin, 44, end - 44, StandardCharsets.UTF_8);
    }

    private static byte[] hex(final JsonElement value)
    {
        final String text = value.getAsString();
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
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

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }
}
