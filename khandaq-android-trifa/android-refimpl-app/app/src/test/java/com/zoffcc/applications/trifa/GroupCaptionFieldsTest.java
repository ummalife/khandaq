package com.zoffcc.applications.trifa;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption of a group file of ours in the fields of its BEGIN,
 * with the switch on for this process (GroupCaptionFields.sendOn), on the SQLite of Android with the app's tables
 * (AppSchemaForTest) and toxcore the stand-in GroupHistoryPrivacyTest.Tox; what rule 7 reads of the group, its privacy,
 * Visible and the time this device first ran with the rule, is the test's (GroupFileHolderServe.useForTest), and this
 * device first ran with the switch on a week before the files too. The way of a caption is taken once, as its file's
 * first BEGIN is made (NgcGroupFileTransfer.beginPacketFor): its fields, its rows' marks and the bytes kept for every
 * BEGIN after it in one write, or a text of the group where the rule does not decide. Every BEGIN after it carries
 * those bytes and no others, and they go with the file's row whichever way the row goes.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GroupCaptionFieldsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String PENDING = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
    private static final byte V1 = NgcGroupFileTransfer.VERSION_V1;
    private static final byte V2 = NgcGroupFileTransfer.VERSION_V2;
    /** The bytes of a BEGIN before its tail (v1) or its fields (v2). */
    private static final int V1_HEAD = BeginTail.BEGIN_V1_LENGTH;
    private static final int V2_HEAD = LargeFileRules.BEGIN_V2_LENGTH;
    private static final int MESSAGE = BeginFields.MESSAGE_MAX_BYTES;
    private static final long MIB = 1024L * 1024L;
    /** The notice of a file of v2 that goes with each BEGIN to a member alone (NgcGroupFileTransfer.personalNotice). */
    private static final String NOTICE = "A file for a newer version of the app";
    /** The key of the time this device first ran with the switch on in the profile's rows, in Unix seconds. */
    private static final String SWITCH_SINCE = "kqfcap_since";
    private static final long MEMBER = 6L;
    private static final String MEMBER_KEY = key("B6");
    private static final int PRIVATE = ToxVars.TOX_GROUP_PRIVACY_STATE.TOX_GROUP_PRIVACY_STATE_PRIVATE.value;
    /** The paths keep what they know per group and per file: every test has a group and files of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final AtomicInteger FILES = new AtomicInteger();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private boolean wasStarted;
    private boolean sendWas;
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
        ForumTopicPlaces.everythingGone();
        BeginTail.forgetAll();

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = filled(32, 0x3F);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(3_900L + n, chatId);
        GroupHistoryPrivacyTest.Tox.privacy = PRIVATE;
        GroupHistoryPrivacyTest.Tox.member(MEMBER, MEMBER_KEY, "Member");
        final String id = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(id);
        group = id.toLowerCase(Locale.ROOT);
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

        start = System.currentTimeMillis() - 60_000L;
        ruleSince = start / 1000L - 7L * GroupFileHolderServe.DAY_SECONDS;
        HelperGeneric.set_g_opts(SWITCH_SINCE, Long.toString(ruleSince));
        GroupFileHolderServe.useForTest(device());
        sendWas = GroupCaptionFields.sendOn;
        GroupCaptionFields.sendOn = true;
        GroupCaptionFields.setTriggers();
    }

    @After
    public void tearDown()
    {
        for (final long at : held)
        {
            GroupCaptionHold.drop(group, at);
        }
        GroupCaptionFields.sendOn = sendWas;
        GroupFileHolderServe.useForTest(null);
        BeginTail.forgetAll();
        GroupModeration.use(null);
        ChatBadgeBook.useStoreForTest(null);
        MainActivity.cache_pubkey_fnum.clear();
        ForumTopicPlaces.everythingGone();
        TrifaToxService.is_tox_started = wasStarted;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        db.close();
    }

    /**
     * Under rule 7 the first BEGIN of a photo of ours carries its caption in the fields of its tail, each message as
     * its row would go as a text of the group, its poster within what they leave. In the same write the rows take the
     * id of the file's row in place of the id of a text that waits, the file's row the hash of its tail, and the tail
     * is kept for every BEGIN of the file after it.
     */
    @Test
    public void under_rule_7_a_photo_carries_its_caption_in_its_first_begin_and_its_marks_are_written_with_it()
            throws Exception
    {
        final File photo = picture("IMG_3701.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3701.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, words(1500));
        assertTrue("a caption of more than one message", rows.size() > 1);
        for (final GroupMessage row : rows)
        {
            assertEquals("a text that waits", PENDING, row.message_id_tox);
            assertNull(row.begin_caption);
        }

        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("the caption in the fields of its tail", caption);
        assertEquals("each message as its row would go", textsOf(rows), utf8(caption.messages));
        final byte[] tail = Arrays.copyOfRange(begin, V1_HEAD, begin.length);
        assertTrue(tail.length + " bytes", tail.length <= BeginTail.HEADER + BeginTail.POSTER_MAX_BYTES);
        final BeginTail.Tail shape = BeginTail.of(begin, begin.length);
        assertNotNull("the tail of a photo", shape);
        assertEquals(LargeFileRules.TheirFileKind.PHOTO, shape.kind);
        assertEquals(1200, shape.width);
        assertEquals(900, shape.height);
        assertNotNull("its poster", shape.poster);

        final GroupMessage marked = fresh(file);
        assertEquals("the hash of its tail", sha(tail), lower(marked.begin_caption));
        assertEquals(sha(tail), NgcHskStore.toHex(caption.sourceSha256));
        for (final GroupMessage row : rows)
        {
            final GroupMessage now = fresh(row);
            assertEquals("the id of its file's row", Long.toString(file.id), now.begin_caption);
            assertEquals("no id of its own", "", now.message_id_tox);
            assertEquals(row.text, now.text);
            assertEquals(row.sent_timestamp, now.sent_timestamp);
            assertTrue(GroupBeginCaption.isCaptionRow(now));
        }
        assertEquals(textsOf(rows), textsOf(GroupBeginCaption.rowsOf(marked)));
        assertArrayEquals("kept for the BEGINs after it", tail, kept(file));
    }

    /**
     * Send again, a resume, a member that comes, the answer to a request: each BEGIN after the first carries its bytes,
     * after a start of the app that forgot every tail of the run too, when the picture is another one by then.
     */
    @Test
    public void every_begin_after_the_first_carries_the_same_bytes_after_a_restart_and_another_picture_too()
            throws Exception
    {
        final File photo = picture("IMG_3702.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3702.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, "The words of the photo");
        final byte[] first = begin(file, V1);
        assertNotNull("the caption in the fields of its tail", BeginFields.ofBegin(first, first.length));
        assertArrayEquals(first, begin(file, V1));

        BeginTail.forgetAll();
        picture("IMG_3702.jpg", 640, 1136, Color.rgb(200, 40, 40));
        final byte[] later = begin(file, V1);
        assertNotNull(later);
        assertArrayEquals("the bytes of the first BEGIN", tailOf(first), tailOf(later));
        assertArrayEquals(first, later);
        assertEquals("the hash its file's row keeps", sha(tailOf(later)), lower(fresh(file).begin_caption));
        assertEquals(textsOf(rows), textsOf(GroupBeginCaption.rowsOf(fresh(file))));
        for (final GroupMessage row : rows)
        {
            assertEquals(Long.toString(file.id), fresh(row).begin_caption);
        }
    }

    /**
     * A BEGIN of the file goes with its kept bytes or not at all: with them gone, or with bytes whose hash is not the
     * one its row keeps, none goes, rather than a tail its author's signature and its members' marks do not know.
     */
    @Test
    public void a_begin_goes_only_with_its_kept_bytes_and_none_goes_without_them_or_with_others() throws Exception
    {
        final File photo = picture("IMG_3703.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3703.jpg", photo, photo.length(), start);
        caption(file, "Salam");
        final byte[] first = begin(file, V1);
        assertNotNull("the caption in the fields of its tail", BeginFields.ofBegin(first, first.length));
        final byte[] tail = tailOf(first);
        final String key = GroupCaptionFields.PREFIX + file.id;

        HelperGeneric.del_g_opts(key);
        BeginTail.forgetAll();
        assertNull("none without its kept bytes", begin(file, V1));
        final byte[] other = tail.clone();
        other[other.length - 1] ^= 0x01;
        HelperGeneric.set_g_opts(key, Base64.getEncoder().encodeToString(other));
        BeginTail.forgetAll();
        assertNull("none with bytes of another hash", begin(file, V1));
        HelperGeneric.set_g_opts(key, "not base64 !");
        BeginTail.forgetAll();
        assertNull("none with bytes that do not read", begin(file, V1));

        HelperGeneric.set_g_opts(key, Base64.getEncoder().encodeToString(tail));
        BeginTail.forgetAll();
        assertArrayEquals("its own bytes again", first, begin(file, V1));
        assertEquals(sha(tail), lower(fresh(file).begin_caption));
    }

    /**
     * A file with no picture, a voice note too, carries its caption in a tail of kind 00: the header with the sides,
     * the length and the poster length all 0, then the fields. Nothing in it says anything of the file.
     */
    @Test
    public void a_file_without_a_picture_and_a_voice_note_carry_their_caption_in_a_tail_of_kind_00()
    {
        final String[] names = {"lesson-notes.pdf", "voice_E4954286.file.m4a"};
        for (int i = 0; i < names.length; i++)
        {
            final GroupMessage file = ourFile(names[i], null, 40_000L, start + 10_000L * i);
            assertEquals(LargeFileRules.TheirFileKind.FILE, LargeFileRules.kindBeforeBytes(names[i]));
            final List<GroupMessage> rows = caption(file, "The notes of the lesson");
            final byte[] begin = begin(file, V1);
            assertNotNull(names[i], begin);
            final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
            assertNotNull(names[i] + ": the caption in a tail of kind 00", caption);
            assertEquals(textsOf(rows), utf8(caption.messages));
            final byte[] tail = tailOf(begin);
            assertArrayEquals(names[i], new byte[]{0x4B, 0x51, 0x4D, 0x01, 0x00},
                              Arrays.copyOfRange(tail, 0, 5));
            assertArrayEquals("the sides, the length and the poster length all 0", new byte[BeginTail.HEADER - 5],
                              Arrays.copyOfRange(tail, 5, BeginTail.HEADER));
            assertNull("nothing of the file", BeginTail.of(begin, begin.length));
            assertEquals(sha(tail), lower(fresh(file).begin_caption));
            assertArrayEquals(tail, kept(file));
            for (final GroupMessage row : rows)
            {
                assertEquals(Long.toString(file.id), fresh(row).begin_caption);
            }
        }
    }

    /**
     * Under rule 7 a file of one packet goes as its BEGIN and its one chunk, from the same place as every BEGIN of
     * ours: its BEGIN carries its caption.
     */
    @Test
    public void a_file_of_one_packet_carries_its_caption_in_the_begin_it_goes_with() throws Exception
    {
        final File photo = picture("IMG_3705.jpg", 64, 48, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3705.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, "A small one");
        assertEquals(1L, LargeFileRules.chunks(file.filesize));
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("the caption in the fields of its BEGIN", caption);
        assertEquals(textsOf(rows), utf8(caption.messages));

        final String small = bare(body(read(JAVA + "NgcGroupFileTransfer.java"), "static void sendGroupFileSmall("));
        assertInOrder(small, bare("if (GroupFileHolderServe.ownSend(g).holds(tox_group_by_groupid__wrapper("
                                  + "g.group_identifier)))"), bare("sendGroupFileChunkedOnWorker(g, -1L, null);"),
                      bare("HelperGroup.send_group_image(g);"));
    }

    /**
     * A BEGIN of v2 carries its caption after its 355 bytes, within the 37,000 of a file packet: fourteen messages of
     * 1,372 bytes make 19,595. The file's row keeps the hash of the bytes after the 355, and every BEGIN after it the
     * same bytes.
     */
    @Test
    public void a_begin_of_v2_carries_its_caption_after_its_355_bytes_within_37000()
    {
        final GroupMessage file = ourFile("lecture.mp4", null, 300L * MIB, start);
        GroupFileHashes.put(GroupFileHashes.G_OPTS, group, file.msg_id_hash,
                            new GroupFileHashes.Pair(filled(32, 0x5A), LargeFileOffer.NO_NOTICE));
        final List<GroupMessage> rows = caption(file, "x".repeat(MESSAGE * BeginFields.CAPTION_MAX_MESSAGES));
        assertEquals(BeginFields.CAPTION_MAX_MESSAGES, rows.size());
        final byte[] begin = begin(file, V2);
        assertNotNull(begin);
        assertEquals("the largest caption", 19_595, begin.length);
        assertTrue(begin.length <= ToxVars.TOX_MAX_NGC_FILE_AND_HEADER_SIZE);
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("the caption after the 355 bytes", caption);
        assertEquals(textsOf(rows), utf8(caption.messages));
        final byte[] after = Arrays.copyOfRange(begin, V2_HEAD, begin.length);
        assertEquals(sha(after), lower(fresh(file).begin_caption));
        assertArrayEquals(after, kept(file));
        assertArrayEquals(begin, begin(file, V2));
        for (final GroupMessage row : rows)
        {
            assertEquals(Long.toString(file.id), fresh(row).begin_caption);
            assertEquals("", fresh(row).message_id_tox);
        }
    }

    /**
     * The poster gives way to the caption: with a short one it is the poster the photo has without one; eight
     * messages of 1,372 bytes leave it 1,292 bytes, and it comes within them or goes. The tail stays within 12,303
     * bytes, and the caption is never cut.
     */
    @Test
    public void the_poster_gives_way_to_the_caption_and_the_tail_stays_within_12303_bytes() throws Exception
    {
        final File photo = picture("IMG_3707.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3707.jpg", photo, photo.length(), start);
        caption(file, "Salam");
        final byte[] plainTail = BeginTailPictures.tailOf(fresh(file));
        assertNotNull(plainTail);
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        assertNotNull("the caption in the fields of its tail", BeginFields.ofBegin(begin, begin.length));
        final BeginTail.Tail withCaption = BeginTail.of(begin, begin.length);
        final BeginTail.Tail without = BeginTail.of(join(Arrays.copyOf(begin, V1_HEAD), plainTail),
                                                    V1_HEAD + plainTail.length);
        assertNotNull(withCaption);
        assertNotNull(without);
        assertArrayEquals("the poster it has without a caption", without.poster, withCaption.poster);

        final File big = picture("IMG_3708.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage eight = ourFile("IMG_3708.jpg", big, big.length(), start + 10_000L);
        final List<GroupMessage> rows = caption(eight, "x".repeat(MESSAGE * 8));
        assertEquals(8, rows.size());
        final byte[] full = begin(eight, V1);
        assertNotNull(full);
        final BeginFields.Caption caption = BeginFields.ofBegin(full, full.length);
        assertNotNull("eight messages, whole", caption);
        assertEquals(textsOf(rows), utf8(caption.messages));
        assertTrue(full.length + " bytes", full.length - V1_HEAD <= BeginTail.HEADER + BeginTail.POSTER_MAX_BYTES);
        final BeginTail.Tail shape = BeginTail.of(full, full.length);
        assertNotNull(shape);
        assertTrue("within the 1,292 bytes the fields leave",
                   (shape.poster == null) || (shape.poster.length <= 1_292));
    }

    /**
     * Where rule 7 does not decide for the file as its first BEGIN is made, its caption goes as texts, as before, and
     * the file's row says so with "": a BEGIN of the file carries no fields after it either, when the group becomes
     * one where the rule decides.
     */
    @Test
    public void where_rule_7_does_not_decide_its_caption_goes_as_texts_and_its_file_keeps_that_way() throws Exception
    {
        privateGroup = false;
        final File photo = picture("IMG_3709.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3709.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, "Words for every member");
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        assertNull("no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("the way of its caption, on its file's row", "", fresh(file).begin_caption);
        assertNull(kept(file));
        assertWaiting(rows);

        privateGroup = true;
        BeginTail.forgetAll();
        final byte[] again = begin(file, V1);
        assertNotNull(again);
        assertNull("one way a file", BeginFields.ofBegin(again, again.length));
        assertEquals("", fresh(file).begin_caption);
        assertWaiting(rows);

        visible = true;
        final GroupMessage shown = ourFile("IMG_3709.jpg", photo, photo.length(), start + 10_000L);
        final List<GroupMessage> shownRows = caption(shown, "Words of a group that holds Visible");
        final byte[] seen = begin(shown, V1);
        assertNotNull(seen);
        assertNull(BeginFields.ofBegin(seen, seen.length));
        assertEquals("", fresh(shown).begin_caption);
        assertWaiting(shownRows);
    }

    /**
     * A caption whose rows went as texts before its file's first BEGIN, or one of them did, takes no fields: a caption
     * is never cut, and what waits of it goes as texts.
     */
    @Test
    public void a_caption_that_went_as_texts_before_the_first_begin_takes_no_fields() throws Exception
    {
        final File photo = picture("IMG_3710.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3710.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, words(1500));
        assertTrue(rows.size() > 1);
        TrifaToxService.orma.updateGroupMessage().idEq(rows.get(0).id).message_id_tox("0a0b0c0d").execute();
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        assertNull("no fields", BeginFields.ofBegin(begin, begin.length));
        assertEquals("", fresh(file).begin_caption);
        assertNull(kept(file));
        assertEquals("0a0b0c0d", fresh(rows.get(0)).message_id_tox);
        assertNull(fresh(rows.get(0)).begin_caption);
        assertWaiting(rows.subList(1, rows.size()));
    }

    /**
     * An album carries its caption in the fields of its item count minus 1, the last, after which its rows stand; its
     * other items carry none.
     */
    @Test
    public void an_album_carries_its_caption_in_the_fields_of_its_last_item_and_the_others_none() throws Exception
    {
        final String albumId = "a1b2c3d4e5f60718";
        final List<GroupMessage> items = new ArrayList<>();
        for (int i = 0; i < 3; i++)
        {
            final File photo = picture("IMG_371" + i + ".jpg", 1200, 900, Color.rgb(40 + 60 * i, 134, 171));
            final GroupMessage item = ourFile("IMG_371" + i + ".jpg", photo, photo.length(), start + i);
            item.msg_id_hash = MediaAlbum.makeTag(albumId, i, 3, 0, true, filled(16, 0x20 + i));
            TrifaToxService.orma.updateGroupMessage().idEq(item.id).msg_id_hash(item.msg_id_hash).execute();
            assertNotNull(MediaAlbum.readTag(item.msg_id_hash, MediaAlbum.Where.FILE));
            items.add(item);
        }
        final List<GroupMessage> rows = caption(items.get(2), "Three photos of the trip");
        for (int i = 0; i < 2; i++)
        {
            final byte[] begin = begin(items.get(i), V1);
            assertNotNull(begin);
            assertNull("item " + i + " carries no fields", BeginFields.ofBegin(begin, begin.length));
            assertEquals("item " + i, "", fresh(items.get(i)).begin_caption);
        }
        assertWaiting(rows);
        final byte[] last = begin(items.get(2), V1);
        assertNotNull(last);
        final BeginFields.Caption caption = BeginFields.ofBegin(last, last.length);
        assertNotNull("the caption in the fields of the last item", caption);
        assertEquals(textsOf(rows), utf8(caption.messages));
        for (final GroupMessage row : rows)
        {
            assertEquals(Long.toString(items.get(2).id), fresh(row).begin_caption);
        }
    }

    /**
     * A caption with no room in the fields, of more than 14 messages, or in v1 of messages that take more than 12,284
     * bytes less 2 for each, where the group became one where rule 7 decides between Send and the first BEGIN: its file
     * goes without fields, as before, and its rows keep the mark of a message that did not go, in that write. The same
     * nine messages go in the fields of a BEGIN of v2.
     */
    @Test
    public void a_caption_with_no_room_in_the_fields_never_goes_and_its_file_goes_without_them() throws Exception
    {
        final File photo = picture("IMG_3720.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3720.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, "x".repeat(MESSAGE * 15));
        assertEquals(15, rows.size());
        final byte[] begin = begin(file, V1);
        assertNotNull("the file goes", begin);
        assertNull("without fields", BeginFields.ofBegin(begin, begin.length));
        final BeginTail.Tail shape = BeginTail.of(begin, begin.length);
        assertNotNull("its tail as a photo has it without a caption", shape);
        assertNotNull(shape.poster);
        assertEquals("no caption in its BEGIN", "", fresh(file).begin_caption);
        assertNull(kept(file));
        assertNotGone(rows, file);
        assertArrayEquals("the same BEGIN after it", begin, begin(file, V1));
        assertNotGone(rows, file);

        final File nine = picture("IMG_3721.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage v1 = ourFile("IMG_3721.jpg", nine, nine.length(), start + 20_000L);
        final List<GroupMessage> v1Rows = caption(v1, "x".repeat(MESSAGE * 9));
        assertEquals(9, v1Rows.size());
        final byte[] v1Begin = begin(v1, V1);
        assertNotNull(v1Begin);
        assertNull("no room in a tail of v1", BeginFields.ofBegin(v1Begin, v1Begin.length));
        assertEquals("", fresh(v1).begin_caption);
        assertNotGone(v1Rows, v1);

        final GroupMessage v2 = ourFile("lecture.mp4", null, 300L * MIB, start + 40_000L);
        GroupFileHashes.put(GroupFileHashes.G_OPTS, group, v2.msg_id_hash,
                            new GroupFileHashes.Pair(filled(32, 0x5B), LargeFileOffer.NO_NOTICE));
        final List<GroupMessage> v2Rows = caption(v2, "x".repeat(MESSAGE * 9));
        final byte[] v2Begin = begin(v2, V2);
        assertNotNull(v2Begin);
        final BeginFields.Caption caption = BeginFields.ofBegin(v2Begin, v2Begin.length);
        assertNotNull("room in a BEGIN of v2", caption);
        assertEquals(textsOf(v2Rows), utf8(caption.messages));
    }

    /**
     * KHANDAQ (GRP-38, docs/DESIGN-group-mentions-hidden.md section 4.1): Send gives the caption of a file the block of
     * the members it names (MediaSendPreviewHelper.groupCaptionAtSend), unless the block would take from the fields of
     * a BEGIN the room its words had: then its words go alone, naming the member as words, and its file carries them.
     * With the switch off no BEGIN carries a caption, and the block goes.
     */
    @Test
    public void a_block_of_mentions_never_takes_from_the_fields_the_room_its_words_had()
    {
        final String mentions = GroupMentionHelper.MENTION_BLOCK_PREFIX + MEMBER_KEY + ":Member"
                                + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n";
        assertEquals("a caption with room", mentions + "@Member see",
                     MediaSendPreviewHelper.groupCaptionAtSend("@Member see", group, null, 1, false));
        String typed = null;
        for (int k = 1; typed == null; k++)
        {
            assertTrue("the fields of v1 have an end", k < 5000);
            final String words = "@Member " + words(6 * k);
            if (!GroupCaptionFields.captionHasRoom(mentions + words, null, V1))
            {
                typed = words;
            }
        }
        assertTrue("its words alone have room", GroupCaptionFields.captionHasRoom(typed, null, V1));
        assertEquals("its words go alone", typed,
                     MediaSendPreviewHelper.groupCaptionAtSend(typed, group, null, 1, false));
        GroupCaptionFields.sendOn = false;
        assertEquals("with the switch off the block goes", mentions + typed,
                     MediaSendPreviewHelper.groupCaptionAtSend(typed, group, null, 1, false));
    }

    /**
     * KHANDAQ (GRP-38, section 4.1): a caption with its block of mentions, longer than a message of the group, goes in
     * the fields of the first BEGIN of its photo as its rows: the first of them the block and the first words.
     */
    @Test
    public void a_caption_with_its_block_goes_in_the_fields_as_its_rows_the_first_with_its_first_words()
            throws Exception
    {
        final String mentions = GroupMentionHelper.MENTION_BLOCK_PREFIX + MEMBER_KEY + ":Member"
                                + GroupMentionHelper.MENTION_BLOCK_SUFFIX + "\n";
        final File photo = picture("IMG_3790.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3790.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, mentions + "@Member " + words(1500));
        assertTrue("a caption of more than one message", rows.size() > 1);
        assertTrue(rows.get(0).text, rows.get(0).text.startsWith(mentions + "@Member salam salam"));
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("the caption in the fields of its tail", caption);
        assertEquals("each message as its row would go", textsOf(rows), utf8(caption.messages));
    }

    /**
     * The marks and the kept bytes are one write with the BEGIN they are for: when the database refuses a part of it,
     * no BEGIN goes, and the next BEGIN takes the way again with every row of the caption.
     */
    @Test
    public void a_write_cut_short_sends_no_begin_and_the_next_begin_takes_the_way_again() throws Exception
    {
        final File photo = picture("IMG_3730.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3730.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, words(1500));

        db.execSQL("CREATE TRIGGER refuse_kept BEFORE INSERT ON TRIFADatabaseGlobalsNew WHEN NEW.key LIKE '"
                   + GroupCaptionFields.PREFIX + "%' BEGIN SELECT RAISE(ABORT, 'refused'); END");
        assertNull("no BEGIN without its kept bytes", begin(file, V1));
        assertNull(fresh(file).begin_caption);
        assertNull(kept(file));
        db.execSQL("DROP TRIGGER refuse_kept");

        db.execSQL("CREATE TRIGGER refuse_mark BEFORE UPDATE OF begin_caption ON GroupMessage WHEN"
                   + " NEW.TRIFA_MESSAGE_TYPE = " + TRIFA_MSG_FILE.value + " AND NEW.begin_caption IS NOT NULL"
                   + " BEGIN SELECT RAISE(ABORT, 'refused'); END");
        BeginTail.forgetAll();
        assertNull("no BEGIN without the mark of its file", begin(file, V1));
        assertNull(fresh(file).begin_caption);
        db.execSQL("DROP TRIGGER refuse_mark");

        BeginTail.forgetAll();
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        final BeginFields.Caption caption = BeginFields.ofBegin(begin, begin.length);
        assertNotNull("the way taken again", caption);
        assertEquals("every row of the caption", textsOf(rows), utf8(caption.messages));
        assertEquals(sha(tailOf(begin)), lower(fresh(file).begin_caption));
        assertArrayEquals(tailOf(begin), kept(file));
        for (final GroupMessage row : rows)
        {
            assertEquals(Long.toString(file.id), fresh(row).begin_caption);
            assertEquals("", fresh(row).message_id_tox);
        }
    }

    /**
     * With the switch off, as in this build, a BEGIN of ours is the one it was before the level, and nothing is
     * written: the caption goes as section 12 rule 7 there says it goes now. Green before the level too.
     */
    @Test
    public void with_the_switch_off_a_begin_is_as_before_and_nothing_is_marked() throws Exception
    {
        GroupCaptionFields.sendOn = false;
        final File photo = picture("IMG_3740.jpg", 1200, 900, Color.rgb(46, 134, 171));
        final GroupMessage file = ourFile("IMG_3740.jpg", photo, photo.length(), start);
        final List<GroupMessage> rows = caption(file, "Salam");
        final byte[] plainTail = BeginTailPictures.tailOf(fresh(file));
        final byte[] begin = begin(file, V1);
        assertNotNull(begin);
        assertNull("no fields", BeginFields.ofBegin(begin, begin.length));
        assertArrayEquals("the tail of a photo of ours as before", plainTail, tailOf(begin));
        assertNull(fresh(file).begin_caption);
        assertNull(kept(file));
        assertWaiting(rows);

        final GroupMessage pdf = ourFile("lesson-notes.pdf", null, 40_000L, start + 10_000L);
        final List<GroupMessage> pdfRows = caption(pdf, "Notes");
        final byte[] bare = begin(pdf, V1);
        assertNotNull(bare);
        assertEquals("a file goes without a tail", V1_HEAD, bare.length);
        assertNull(fresh(pdf).begin_caption);
        assertWaiting(pdfRows);

        final GroupMessage big = ourFile("lecture.mp4", null, 300L * MIB, start + 20_000L);
        GroupFileHashes.put(GroupFileHashes.G_OPTS, group, big.msg_id_hash,
                            new GroupFileHashes.Pair(filled(32, 0x5C), LargeFileOffer.NO_NOTICE));
        caption(big, "A lecture");
        final byte[] v2 = begin(big, V2);
        assertNotNull(v2);
        assertEquals(V2_HEAD, v2.length);
        assertNull(fresh(big).begin_caption);
    }

    /**
     * The bytes kept of our file go with its row, whichever way the row goes: its end or Delete for me
     * (HelperMessageDelete.deleteGroupMessageHere), the delete of a selection by its ids, Clear history, the group
     * deleted or left (HelperGroup.delete_group_all_messages, on a thread of its own), a profile imported over this
     * one. The keys of every other row and every other key of the table stay.
     */
    @Test(timeout = 60_000L)
    public void the_kept_bytes_of_a_file_go_with_its_row_whichever_way_the_row_goes() throws Exception
    {
        final String tails = GroupFileTails.PREFIX + group + "|" + "aa".repeat(32);
        keep(tails, "1:AAAA");
        keep("draft_test", "words");

        final GroupMessage ended = keptFile(start);
        HelperMessageDelete.deleteGroupMessageHere(fresh(ended));
        assertNull(fresh(ended));
        assertNull("gone with its row at its end", keptValue(ended));

        final GroupMessage selected = keptFile(start + 1_000L);
        TrifaToxService.orma.deleteFromGroupMessage().idEq(selected.id).execute();
        assertNull("gone with its row by its id", keptValue(selected));
        assertTrue("as a selection goes", bare(read(JAVA + "MainActivity.java")).contains(
                bare("orma.deleteFromGroupMessage().idEq(message_id_to_delete).execute();")));

        final GroupMessage elsewhere = keptFile(start + 2_000L);
        TrifaToxService.orma.updateGroupMessage().idEq(elsewhere.id)
                            .group_identifier(key("E1").toLowerCase(Locale.ROOT)).execute();
        final GroupMessage cleared = keptFile(start + 3_000L);
        final GroupMessage clearedToo = keptFile(start + 4_000L);
        AirGroupDossierActivity.clearHistoryHere(group);
        assertNull(fresh(cleared));
        assertNull("gone with its row by Clear history", keptValue(cleared));
        assertNull(keptValue(clearedToo));
        assertNotNull("another group's stays", keptValue(elsewhere));

        final GroupMessage left = keptFile(start + 5_000L);
        HelperGroup.delete_group_all_messages(group);
        while (fresh(left) != null)
        {
            Thread.sleep(20L);
        }
        assertNull("gone with its row when the group goes", keptValue(left));
        assertNotNull(keptValue(elsewhere));

        final GroupMessage imported = keptFile(start + 6_000L);
        TrifaToxService.orma.deleteFromGroupMessage().execute();
        assertNull("gone with every row", keptValue(imported));
        assertNull(keptValue(elsewhere));
        assertEquals("1:AAAA", HelperGeneric.get_g_opts(tails));
        assertEquals("words", HelperGeneric.get_g_opts("draft_test"));
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): at the start after the import (ImportSwap).
        assertTrue("as a profile imported over this one takes every row", bare(read(JAVA + "ImportSwap.java"))
                .contains("\"GroupMessage\","));
    }

    /**
     * Clear history of a group of thousands of rows takes the kept bytes of its files of ours with them in good time:
     * the trigger finds each by the primary key of the table. Every other key stays.
     */
    @Test(timeout = 120_000L)
    public void a_clear_of_thousands_of_rows_takes_their_kept_bytes_in_good_time_and_leaves_the_other_keys()
    {
        final int rows = 5_000;
        final ContentValues required = AppSchemaForTest.required(db, "GroupMessage");
        int files = 0;
        db.beginTransaction();
        try
        {
            for (int i = 0; i < rows; i++)
            {
                final boolean file = (i % 25) == 0;
                final boolean ours = file || ((i % 2) == 0);
                final ContentValues row = new ContentValues(required);
                row.put("group_identifier", group);
                row.put("tox_group_peer_pubkey", ours ? self : MEMBER_KEY);
                row.put("direction", ours ? 1 : 0);
                row.put("TRIFA_MESSAGE_TYPE", file ? TRIFA_MSG_FILE.value : TRIFA_MSG_TYPE_TEXT.value);
                row.put("text", file ? ("IMG_" + i + ".jpg") : ("Line " + i));
                row.put("message_id_tox", file ? "" : String.format(Locale.ROOT, "%08x", i));
                row.put("msg_id_hash", String.format(Locale.ROOT, "%064X", 0x37D000L + i));
                row.put("sent_timestamp", start + i);
                row.put("rcvd_timestamp", start + i);
                final long id = db.insert("GroupMessage", null, row);
                assertTrue(id > 0L);
                if (file)
                {
                    files++;
                    keep(GroupCaptionFields.PREFIX + id, "AAAA");
                }
                if ((i % 50) == 0)
                {
                    keep(GroupFileTails.PREFIX + group + "|" + String.format(Locale.ROOT, "%064x", i), "1:AA");
                }
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        keep("draft_test", "words");
        assertEquals(rows / 25, files);
        assertEquals(files, keptCount());
        assertEquals(rows / 50, tailsCount());

        final long from = System.nanoTime();
        AirGroupDossierActivity.clearHistoryHere(group);
        final long ms = (System.nanoTime() - from) / 1_000_000L;
        assertEquals(0L, AppSchemaForTest.number(db, "SELECT count(*) FROM GroupMessage WHERE group_identifier = ?",
                                                 group));
        assertEquals("the kept bytes of every file of ours gone", 0L, keptCount());
        assertEquals("every other key stays", rows / 50, tailsCount());
        assertEquals("words", HelperGeneric.get_g_opts("draft_test"));
        assertTrue("in good time: " + ms + " ms", ms < 30_000L);

        final String trigger = keptTrigger();
        assertNotNull("the trigger of the kept bytes", trigger);
        final int at = trigger.indexOf("DELETE FROM");
        assertTrue(trigger, at > 0);
        final String delete = trigger.substring(at, trigger.lastIndexOf(';')).replace("OLD.`id`", "?")
                                     .replace("OLD.id", "?");
        final String plan = AppSchemaForTest.plan(db, delete, "1");
        assertTrue(plan, plan.contains("USING INDEX sqlite_autoindex_TRIFADatabaseGlobalsNew")
                         || plan.contains("USING PRIMARY KEY"));
        assertFalse(plan, plan.contains("SCAN"));
    }

    /**
     * At each start, the bytes kept of rows that went without the trigger (a step that rebuilt the table, a row gone
     * before the trigger was there) are swept, at most SWEPT_AT_MOST a start, and the trigger is set again. The kept
     * bytes of the rows that are there stay, and every other key.
     */
    @Test
    public void at_start_the_kept_bytes_of_rows_gone_without_the_trigger_are_swept_at_most_1000_at_a_time()
    {
        final String trigger = keptTriggerName();
        if (trigger != null)
        {
            db.execSQL("DROP TRIGGER `" + trigger + "`");
        }
        final GroupMessage one = keptFile(start);
        final GroupMessage two = keptFile(start + 1_000L);
        final GroupMessage member = ourFile("IMG_member.jpg", null, 1_000L, start + 2_000L);
        TrifaToxService.orma.updateGroupMessage().idEq(member.id).direction(0).tox_group_peer_pubkey(MEMBER_KEY)
                            .execute();
        keep(GroupCaptionFields.PREFIX + member.id, "AAAA");
        final int gone = GroupCaptionFields.SWEPT_AT_MOST + 5;
        db.beginTransaction();
        try
        {
            for (int i = 0; i < gone; i++)
            {
                keep(GroupCaptionFields.PREFIX + (900_000L + i), "AAAA");
            }
            db.setTransactionSuccessful();
        }
        finally
        {
            db.endTransaction();
        }
        keep("draft_test", "words");
        assertEquals(gone + 3L, keptCount());

        GroupCaptionFields.start();
        assertEquals("at most " + GroupCaptionFields.SWEPT_AT_MOST + " a start", gone + 3L
                                                                                 - GroupCaptionFields.SWEPT_AT_MOST,
                     keptCount());
        GroupCaptionFields.start();
        assertEquals("the kept bytes of our rows that are there", 2L, keptCount());
        assertNotNull(keptValue(one));
        assertNotNull(keptValue(two));
        assertNull("a member's row keeps none", keptValue(member));
        assertEquals("words", HelperGeneric.get_g_opts("draft_test"));

        assertNotNull("the trigger set again", keptTriggerName());
        TrifaToxService.orma.deleteFromGroupMessage().idEq(one.id).execute();
        assertNull(keptValue(one));
        assertNotNull(keptValue(two));
        assertInOrder(bare(read(JAVA + "TrifaToxService.java")), bare("GroupFileTailBook.start();"),
                      bare("GroupCaptionFields.start();"), bare("EditHistoryBook.start();"));
    }

    /**
     * The kept bytes are in no backup: every class of the backup reads the table only by keys of its own, and none
     * names this one. Read as the source has it.
     */
    @Test
    public void the_kept_bytes_are_in_no_backup()
    {
        for (final File source : new File(JAVA).listFiles())
        {
            final String name = source.getName();
            if (!name.endsWith(".java") || !(name.startsWith("Backup") || name.startsWith("AndroidBackup")))
            {
                continue;
            }
            final String code = read(JAVA + name);
            assertFalse(name, code.contains("TRIFADatabaseGlobalsNew"));
            assertFalse(name, code.contains("keyLike("));
            assertFalse(name, code.contains("GroupCaptionFields"));
            assertFalse(name, code.contains(GroupCaptionFields.PREFIX));
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/PROFILE-BACKUP.md 4.7): the backup asks the switch of the fields only through
     * GroupBeginCaption.wayOn(), and GroupBeginCaption names this class only as GroupCaptionFields.sendOn, which it
     * reads and never sets, and neither the table of the kept bytes nor their keys: so no kept byte reaches a backup
     * through it, where the guard above reads only the classes of the backup. Read as the source has it.
     */
    @Test
    public void the_backup_asks_the_switch_through_a_class_that_names_this_one_only_by_its_switch()
    {
        final String code = read(JAVA + "GroupBeginCaption.java");
        final String name = "GroupCaptionFields";
        final String allowed = name + ".sendOn";
        int found = 0;
        for (int at = code.indexOf(name); at >= 0; at = code.indexOf(name, at + name.length()))
        {
            final int after = at + allowed.length();
            final boolean named = code.startsWith(allowed, at)
                                  && ((after == code.length()) || !Character.isJavaIdentifierPart(code.charAt(after)));
            assertTrue("only as " + allowed + ", at " + at, named);
            final String next = code.substring(after).trim();
            assertFalse("read, never set, at " + at, next.startsWith("=") && !next.startsWith("=="));
            found++;
        }
        assertTrue("it reads the switch", found > 0);
        assertEquals("{returnGroupCaptionFields.sendOn;}", bare(body(code, "static boolean wayOn()")));
        assertFalse(code.contains("TRIFADatabaseGlobalsNew"));
        assertFalse(code.contains("keyLike("));
        assertFalse(code.contains(GroupCaptionFields.PREFIX));
        for (final String backup : new String[]{"AndroidBackupSource.java", "AndroidBackupImport.java"})
        {
            assertTrue(backup, read(JAVA + backup).contains("GroupBeginCaption.wayOn()"));
        }
    }

    /**
     * Where the way is taken: in the one place every BEGIN of ours is made, the first and every one after it (an
     * attempt, a request of a member), only once a member is there to take it, right before it goes.
     */
    @Test
    public void the_way_is_taken_where_every_begin_of_ours_is_made_as_the_first_goes_to_a_member()
    {
        final String transfer = read(JAVA + "NgcGroupFileTransfer.java");
        assertInOrder(bare(body(transfer, "private static void sendChunkedFrom(")),
                      bare("if (!sendTargets.hasPrivatePeer())"),
                      bare("endUnsent(g, ownSend, SEND_NO_MEMBER, \"send\");"),
                      bare("final byte[] beginPacket = beginPacketFor(g, msgId, fileSize, totalChunks, version, notice,"
                           + " toGroup);"),
                      bare("final int beginRes = send.begin();"));
        int count = 0;
        for (int at = transfer.indexOf("beginPacketFor("); at >= 0; at = transfer.indexOf("beginPacketFor(", at + 1))
        {
            count++;
        }
        assertEquals("its definition and the two sends", 3, count);
    }

    // ---- helpers ----

    /** A camera's photo of sides {@code w} by {@code h} in the colour {@code rgb}, in the folder of the test. */
    private File picture(final String name, final int w, final int h, final int rgb) throws Exception
    {
        final Bitmap photo = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(photo);
        canvas.drawColor(rgb);
        final Paint ground = new Paint();
        ground.setColor(Color.rgb(70, 90, 80));
        canvas.drawRect(0, h * 2 / 3f, w, h, ground);
        final File file = new File(folder.getRoot(), name);
        try (FileOutputStream out = new FileOutputStream(file))
        {
            assertTrue(photo.compress(Bitmap.CompressFormat.JPEG, 90, out));
        }
        return file;
    }

    /** The row of a file of ours in the group, as a send writes it, at {@code sentTimestamp}. */
    private GroupMessage ourFile(final String name, final File bytes, final long size, final long sentTimestamp)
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
        m.filename_fullpath = (bytes == null) ? null : bytes.getAbsolutePath();
        m.filesize = size;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x37C000L + FILES.incrementAndGet());
        m.message_id_tox = "";
        m.was_synced = false;
        m.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(m.id > 0L);
        return m;
    }

    /** A file of ours whose bytes a first BEGIN kept, as the kept bytes stand in the table. */
    private GroupMessage keptFile(final long sentTimestamp)
    {
        final GroupMessage file = ourFile("IMG_kept.jpg", null, 1_000L, sentTimestamp);
        keep(GroupCaptionFields.PREFIX + file.id, "AAAA");
        assertNotNull(keptValue(file));
        return file;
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
            final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(group)
                                                                 .sent_timestampEq(ms).directionEq(1)
                                                                 .TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_TYPE_TEXT.value)
                                                                 .toList();
            assertEquals(1, found.size());
            rows.add(found.get(0));
        }
        return rows;
    }

    /** Words of about {@code bytes} bytes, cut between words into messages of the group. */
    private static String words(final int bytes)
    {
        final StringBuilder out = new StringBuilder();
        while (out.length() < bytes)
        {
            out.append("salam ");
        }
        return out.toString().trim();
    }

    /** The BEGIN of version {@code version} of {@code file} as it is made now, from its row as stored. */
    private byte[] begin(final GroupMessage file, final byte version)
    {
        final GroupMessage now = fresh(file);
        assertNotNull(now);
        return NgcGroupFileTransfer.beginPacketFor(now, NgcHskStore.fromHex(now.msg_id_hash), now.filesize,
                                                   (int) LargeFileRules.chunks(now.filesize), version, NOTICE, false);
    }

    private static GroupMessage fresh(final GroupMessage row)
    {
        final List<GroupMessage> found = TrifaToxService.orma.selectFromGroupMessage().idEq(row.id).toList();
        return ((found == null) || found.isEmpty()) ? null : found.get(0);
    }

    /** The bytes kept of {@code file}, or null. */
    private static byte[] kept(final GroupMessage file)
    {
        final String value = keptValue(file);
        return (value == null) ? null : Base64.getDecoder().decode(value);
    }

    private static String keptValue(final GroupMessage file)
    {
        return HelperGeneric.get_g_opts(GroupCaptionFields.PREFIX + file.id);
    }

    /** A key of the table of the profile's options with its value, as a write of the app leaves it. */
    private void keep(final String key, final String value)
    {
        final ContentValues row = new ContentValues();
        row.put("key", key);
        row.put("value", value);
        assertTrue(db.insertWithOnConflict("TRIFADatabaseGlobalsNew", null, row, SQLiteDatabase.CONFLICT_REPLACE)
                   > 0L);
    }

    private long tailsCount()
    {
        return AppSchemaForTest.number(db, "SELECT count(*) FROM TRIFADatabaseGlobalsNew WHERE substr(key, 1, "
                                           + GroupFileTails.PREFIX.length() + ") = ?", GroupFileTails.PREFIX);
    }

    private long keptCount()
    {
        return AppSchemaForTest.number(db, "SELECT count(*) FROM TRIFADatabaseGlobalsNew WHERE substr(key, 1, "
                                           + GroupCaptionFields.PREFIX.length() + ") = ?", GroupCaptionFields.PREFIX);
    }

    /** The statement of the trigger of GroupMessage that deletes kept bytes, or null. */
    private String keptTrigger()
    {
        return ofKeptTrigger("sql");
    }

    private String keptTriggerName()
    {
        return ofKeptTrigger("name");
    }

    private String ofKeptTrigger(final String column)
    {
        try (Cursor c = db.rawQuery("SELECT " + column + " FROM sqlite_master WHERE type = 'trigger' AND tbl_name ="
                                    + " 'GroupMessage' AND sql LIKE ?",
                                    new String[]{"%" + GroupCaptionFields.PREFIX + "%"}))
        {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    /** Each row waits still, a text of ours with no mark, to go as a text of the group. */
    private static void assertWaiting(final List<GroupMessage> rows)
    {
        for (final GroupMessage row : rows)
        {
            final GroupMessage now = fresh(row);
            assertEquals("a text that waits", PENDING, now.message_id_tox);
            assertNull("no mark", now.begin_caption);
        }
    }

    /** Each row keeps the mark of a message that did not go: the id of its file's row, and no id of its own. */
    private static void assertNotGone(final List<GroupMessage> rows, final GroupMessage file)
    {
        for (final GroupMessage row : rows)
        {
            final GroupMessage now = fresh(row);
            assertEquals("the id of its file's row", Long.toString(file.id), now.begin_caption);
            assertEquals("no id of its own", "", now.message_id_tox);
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

    private static List<String> utf8(final List<byte[]> messages)
    {
        final List<String> out = new ArrayList<>();
        for (final byte[] message : messages)
        {
            out.add(new String(message, StandardCharsets.UTF_8));
        }
        return out;
    }

    private static byte[] tailOf(final byte[] begin)
    {
        return Arrays.copyOfRange(begin, V1_HEAD, begin.length);
    }

    private static byte[] join(final byte[] a, final byte[] b)
    {
        final byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static String sha(final byte[] bytes)
    {
        return NgcHskStore.toHex(NgcHistSig.sha256Public(bytes));
    }

    private static String lower(final String hex)
    {
        return (hex == null) ? null : hex.toLowerCase(Locale.ROOT);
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

    private static byte[] filled(final int length, final int value)
    {
        final byte[] out = new byte[length];
        Arrays.fill(out, (byte) value);
        return out;
    }
}
