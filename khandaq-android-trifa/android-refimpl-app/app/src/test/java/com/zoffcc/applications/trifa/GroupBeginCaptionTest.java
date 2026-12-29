package com.zoffcc.applications.trifa;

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
import org.robolectric.annotation.Config;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
 * them, once; what they notify and mark; that no serve sends them; what a delete, a reply and a reaction do with them;
 * the column of schema step 10266 that keeps them. The paths that read the fields are held to their places in the
 * source. The BEGINs are those of the vectors every client runs (tools/large-files/large_file_vectors.json).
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
            assertEquals(file.id, GroupBeginCaption.fileOf(row).id);
        }
        assertTrue(file.begin_caption, NgcHskStore.toHex(NgcHistSig.sha256Public(hex(v.get("expectTailHex"))))
                                                   .equalsIgnoreCase(file.begin_caption));
        assertTrue(GroupBeginCaption.hasCaption(file));
        assertFalse(GroupBeginCaption.isCaptionRow(file));

        // Its BEGIN again, or a record of it: no row more.
        GroupBeginCaption.write(file, file.id, BeginFields.ofBegin(begin, begin.length));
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

        final JsonObject voice = tailRead("a forwarded voice note, a tail of kind 00");
        final byte[] plain = withId(hex(voice.get("hex")), 0x22);
        assertCaption(begins(plain), voice.getAsJsonObject("expect").getAsJsonArray("captionHex"),
                      Arrays.copyOfRange(plain, BeginTail.BEGIN_V1_LENGTH, plain.length));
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
        final GroupMessage file = stored(withId(photo(), 0x41), false);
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

        final GroupMessage other = stored(withId(photo(), 0x42), false);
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
     * The rows take the proof the file's row has when they are written; a BEGIN or a record that names the file's row
     * later names them only with a tail of the hash of the one they came in.
     */
    @Test
    public void the_rows_take_the_proof_of_their_file_when_a_tail_of_their_hash_names_it()
    {
        final byte[] begin = withId(photo(), 0x61);
        final GroupMessage file = stored(begin, true);
        assertEquals(3, captionOf(file).size());
        for (final GroupMessage row : captionOf(file))
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
        }
        // Named, as its author's BEGIN or a proved record names it (GroupFileRecordClient).
        file.TRIFA_SYNC_TYPE = TRIFA_SYNC_TYPE_NGC_PEERS.value;
        TrifaToxService.orma.updateGroupMessage().idEq(file.id).TRIFA_SYNC_TYPE(file.TRIFA_SYNC_TYPE).execute();
        GroupBeginCaption.named(file, NgcHistSig.sha256Public("another tail".getBytes(StandardCharsets.UTF_8)));
        for (final GroupMessage row : captionOf(file))
        {
            assertEquals("not by another tail", TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value, row.TRIFA_SYNC_TYPE);
        }
        GroupBeginCaption.named(file, NgcHistSig.sha256Public(
                Arrays.copyOfRange(begin, BeginTail.BEGIN_V1_LENGTH, begin.length)));
        for (final GroupMessage row : captionOf(file))
        {
            assertEquals(TRIFA_SYNC_TYPE_NGC_PEERS.value, row.TRIFA_SYNC_TYPE);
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
        assertInOrder(transfer,
                      "finalBeginFields.Captioncaption=BeginFields.ofBegin(data,Math.min(length,data.length));"
                      + "finalGroupMessagedbMessage=HelperGroup.find_group_message_by_msg_id_hash(groupId,msgIdHex);",
                      "GroupFileRecordClient.namedByItsBegin(dbMessage,beginFromPubkey,displayFilename,totalSize);"
                      + "GroupBeginCaption.write(dbMessage,dbMessage.id,caption);}",
                      "meta.sentMs=sentMs;meta.caption=caption;"
                      + "HelperGroup.handle_incoming_group_file_begin(groupNumber,peerId,groupId,msgId,meta);",
                      "asm.sentMs=sentMs;asm.caption=caption;");

        final String helper = read(JAVA + "HelperGroup.java");
        assertTrue(bare(body(helper, "static void handle_incoming_group_file_begin(")).contains(
                "finallongrow_id=insert_into_group_message_db(m,viewing);GroupBeginCaption.write(m,row_id,asm.caption);"
                + "if(AutoDeleteGroup.fileTold(groupId,row_id)){notify_incoming_group_file(groupId,m,displayName);}"));
        // A file whose caption mentions us is told as a text that mentions us is, each way it is told.
        assertInOrder(bare(body(helper, "static void handle_incoming_group_file_complete(")),
                      "row_id=insert_into_group_message_db(m,false);}GroupBeginCaption.write(m,row_id,asm.caption);"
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
        assertInOrder(bare(body(read(JAVA + "GroupFileRecordClient.java"), "static int take(")), "m.id=rowId;",
                      "GroupBeginCaption.write(m,rowId,BeginFields.ofRecordTail(r.fileId,r.name,r.tail));"
                      + "if(tells(sessionRow,proved,senderIsAuthor,m.sent_timestamp,nowMs))");
        assertTrue(records.contains("GroupFileTailBook.keep(row,r.tail);}d.update(row);"
                                    + "GroupBeginCaption.write(row,row.id,BeginFields.ofRecordTail(r.fileId,r.name,"
                                    + "r.tail));GroupBeginCaption.named(row,r.tailSha256);};"));
        assertTrue(records.contains("d.update(row);if(tail!=null){GroupBeginCaption.named(row,"
                                    + "NgcHistSig.sha256Public(tail));}returntrue;"));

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
        HelperGroup.handle_incoming_group_file_begin(asm.groupNumber, MEMBER, group, asm.msgId, asm);
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().msg_id_hashEq(idOf(begin))
                                                            .toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    /**
     * The row of the member's file of this BEGIN as the history keeps one before its bytes, a row of nobody's when
     * {@code nobodys}, then the rows of the caption of its BEGIN. The row names no file: the library of the encrypted
     * store the files are kept in is not in these tests.
     */
    private GroupMessage stored(final byte[] begin, final boolean nobodys)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = MEMBER_KEY;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.rcvd_timestamp = System.currentTimeMillis();
        m.msg_id_hash = idOf(begin);
        m.message_id_tox = "";
        m.file_name = nameOf(begin);
        m.text = m.file_name;
        m.filesize = ByteBuffer.wrap(begin, 299, 8).getLong();
        m.read = true;
        m.was_synced = nobodys;
        m.TRIFA_SYNC_TYPE = nobodys ? TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value : TRIFA_SYNC_TYPE_NONE.value;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0);
        GroupBeginCaption.write(m, m.id, BeginFields.ofBegin(begin, begin.length));
        return rowById(m.id);
    }

    /** The rows of the caption of {@code file} as the table keeps them, the first first. */
    private List<GroupMessage> captionOf(final GroupMessage file)
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                          .orderBySent_timestampAsc().toList())
        {
            if ((row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_TYPE_TEXT.value) && file.msg_id_hash.equals(row.begin_caption))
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
            if (file.msg_id_hash.equals(row.begin_caption))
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
