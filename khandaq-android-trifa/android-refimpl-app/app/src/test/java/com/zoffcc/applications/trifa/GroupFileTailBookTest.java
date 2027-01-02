package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.test.core.app.ApplicationProvider;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.AUTHOR;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.GROUP;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.OTHER;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.PHOTO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.VIDEO_TAIL;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.begin;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.hex;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkSign;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.jdkVerify;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.raw;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.sha256;
import static com.zoffcc.applications.trifa.GroupFileSignatureTest.utf8;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rules 5 and 11): a member's file row that keeps its
 * author's signature keeps the tail with the hash it covers as long as the row lives, in the table of step 10263, on a
 * real SQLite file with the tables of a new profile (AppSchemaForTest). The step copies the tails GroupFileTails keeps
 * of such rows; a tail goes with its row by each way a row goes; the signature that comes live keeps the tail of its
 * BEGIN and bytes of another hash take it away; a BEGIN with the signed tail, from anyone, gives it to a row whose
 * record withheld it; the read of a chat's log gives the rows their tails for the run. Such a row is drawn only with a
 * tail of the hash its author signed, never with another a BEGIN of this run brought, nor with the blur of another
 * poster. Then, read from the source, the places that call it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GroupFileTailBookTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String VECTORS = "../../../tools/large-files/large_file_vectors.json";
    private static final long NOW = 1_766_400_100_000L;
    private static final long FILE_TS = 1_766_400_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    /** The statements that wrote, in order. */
    private final List<String> writes = new ArrayList<>();
    /** The rows of files the signature reads, as the app reads them. */
    private final List<GroupMessage> rows = new ArrayList<>();
    /** The paths whose bytes have the hash a check asks for. */
    private final List<String> goodPaths = new ArrayList<>();
    /** The rows the signature had drawn again, in order. */
    private final List<GroupMessage> redraws = new ArrayList<>();
    private final Map<String, byte[]> known = new HashMap<>();
    private final Map<String, String> served = new TreeMap<>();
    /** The files of every test have ids of their own: what one test keeps for its run never answers another. */
    private static int nextFile = 1;

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.forSteps(db, writes::add);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        BeginTail.forgetAll();
    }

    @After
    public void tearDown()
    {
        OrmaDatabase.sqldb = savedConnection;
        GroupFileSignature.useForTest(null, null, null, null);
        GroupFileTails.useForTest(null);
        GroupModeration.use(null);
        BeginTail.forgetAll();
        if (db != null)
        {
            db.close();
        }
    }

    /** Step 10263 as MainActivity runs it: the table (run_multi_sql), the trigger, the tails GroupFileTails keeps. */
    private void step()
    {
        db.execSQL(GroupFileTailBook.SCHEMA_SQL);
        GroupFileTailBook.setTriggers();
        GroupFileTailBook.fromServedTails();
    }

    @Test
    public void the_step_adds_the_table_and_its_trigger_with_the_served_tails_of_rows_that_signed_their_hash()
    {
        final GroupMessage signed = row("photo.jpg", 0, PHOTO_TAIL);
        final GroupMessage another = row("photo.jpg", 0, VIDEO_TAIL);
        final GroupMessage ours = row("photo.jpg", 1, PHOTO_TAIL);
        final GroupMessage unsigned = row("photo.jpg", 0, null);
        servedTail(GROUP, signed.msg_id_hash, PHOTO_TAIL);
        // The tail of another hash than the one its row's signature covers, of a row of ours, of a row without one.
        servedTail(GROUP, another.msg_id_hash, PHOTO_TAIL);
        servedTail(GROUP, ours.msg_id_hash, PHOTO_TAIL);
        servedTail(GROUP, unsigned.msg_id_hash, PHOTO_TAIL);
        // Of another group, and two that do not read as one.
        servedTail("ff".repeat(32), signed.msg_id_hash, PHOTO_TAIL);
        db.execSQL("INSERT INTO TRIFADatabaseGlobalsNew (key, value) VALUES ('kqftail:nobar', '1:AAAA')");
        db.execSQL("INSERT INTO TRIFADatabaseGlobalsNew (key, value) VALUES ('kqftail:" + GROUP + "|"
                   + signed.msg_id_hash.toLowerCase(Locale.ROOT) + "x', 'nocolon')");
        final Map<String, String> before = served();

        step();
        assertEquals(1, schema("table", GroupFileTailBook.TABLE, GroupFileTailBook.TABLE));
        assertEquals(1, schema("trigger", GroupFileTailBook.TABLE + "_of_GroupMessage", "GroupMessage"));
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(signed.id));
        assertNull(GroupFileTailBook.tailOf(another.id));
        assertNull(GroupFileTailBook.tailOf(ours.id));
        assertNull(GroupFileTailBook.tailOf(unsigned.id));
        assertEquals(1, count());
        // GroupFileTails stays as it is.
        assertEquals(before, served());
        // Each start sets the trigger again where missing: twice is as once.
        GroupFileTailBook.start();
        GroupFileTailBook.start();
        assertEquals(1, number("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE '"
                               + GroupFileTailBook.TABLE + "%'"));

        assertTrue(AppSchemaForTest.version() >= 10263);
        final String main = read(JAVA + "MainActivity.java");
        final String at = main.substring(main.indexOf("if (new_version == 10263)"));
        assertEquals("{run_multi_sql(GroupFileTailBook.SCHEMA_SQL);GroupFileTailBook.setTriggers();"
                     + "GroupFileTailBook.fromServedTails();}", bare(body(at, "if (new_version == 10263)")));
        // At the start, before anything is deleted; and the import of a .tox over this profile takes them all.
        // KHANDAQ (GRP-37): the bytes kept of our files' captions (GroupCaptionFields) start between.
        assertTrue(bare(read(JAVA + "TrifaToxService.java")).contains(
                "load_and_add_all_friends();GroupFileTailBook.start();GroupCaptionFields.start();"
                + "EditHistoryBook.start();"));
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): at the start after the import, the tables first (ImportSwap).
        assertInOrder(bare(read(JAVA + "ImportSwap.java")), "\"GroupMessage\",", "GroupFileTailBook.everythingGone();");
        // Never in a backup, which carries no signature.
        for (final String file : new String[]{"AndroidBackupSource.java", "AndroidBackupImport.java"})
        {
            assertFalse(file, bare(read(JAVA + file)).contains("GroupFileTail"));
        }
    }

    @Test
    public void a_tail_goes_with_its_row_and_a_start_sets_the_trigger_again()
    {
        step();
        final GroupMessage one = row("one.jpg", 0, PHOTO_TAIL);
        final GroupMessage two = row("two.jpg", 0, PHOTO_TAIL);
        final GroupMessage three = row("three.jpg", 0, PHOTO_TAIL);
        GroupFileTailBook.keep(one, PHOTO_TAIL);
        GroupFileTailBook.keep(two, PHOTO_TAIL);
        GroupFileTailBook.keep(three, PHOTO_TAIL);
        assertEquals(3, count());
        // By its id, as a delete here or of its author does.
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{one.id});
        assertNull(GroupFileTailBook.tailOf(one.id));
        assertEquals(2, count());
        // A table that a later step builds again loses the trigger: a row gone then leaves its tail, which the start
        // sweeps, and the start sets the trigger again.
        db.execSQL("DROP TRIGGER `" + GroupFileTailBook.TABLE + "_of_GroupMessage`");
        db.execSQL("DELETE FROM GroupMessage WHERE id = ?", new Object[]{two.id});
        assertEquals(2, count());
        GroupFileTailBook.start();
        assertEquals(1, count());
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(three.id));
        // By its group, as a group's history cleared or the group gone.
        db.execSQL("DELETE FROM GroupMessage WHERE group_identifier = ?", new Object[]{GROUP});
        assertEquals(0, count());
        // A profile imported over this one.
        GroupFileTailBook.keep(row("four.jpg", 0, PHOTO_TAIL), PHOTO_TAIL);
        assertEquals(1, count());
        GroupFileTailBook.everythingGone();
        assertEquals(0, count());
    }

    @Test
    public void a_row_keeps_only_a_tail_with_the_hash_its_signature_covers()
    {
        step();
        final GroupMessage row = row("photo.jpg", 0, PHOTO_TAIL);
        GroupFileTailBook.keep(row, VIDEO_TAIL);
        GroupFileTailBook.keep(row, new byte[0]);
        GroupFileTailBook.keep(row, null);
        assertNull(GroupFileTailBook.tailOf(row.id));
        // A row of ours, one without a signature, one not stored, one that is no file: nothing.
        GroupFileTailBook.keep(row("ours.jpg", 1, PHOTO_TAIL), PHOTO_TAIL);
        GroupFileTailBook.keep(row("plain.jpg", 0, null), PHOTO_TAIL);
        final GroupMessage notStored = row("photo.jpg", 0, PHOTO_TAIL);
        notStored.id = 0L;
        GroupFileTailBook.keep(notStored, PHOTO_TAIL);
        final GroupMessage text = row("photo.jpg", 0, PHOTO_TAIL);
        text.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        GroupFileTailBook.keep(text, PHOTO_TAIL);
        assertEquals(0, count());

        GroupFileTailBook.keep(row, PHOTO_TAIL);
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));
        // Another tail does not replace it; a signature over another tail does, with that tail.
        GroupFileTailBook.keep(row, VIDEO_TAIL);
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));
        row.file_tail_sha256 = hex(sha256(VIDEO_TAIL));
        GroupFileTailBook.keep(row, VIDEO_TAIL);
        assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(row.id));

        // A BEGIN's tail is written only while the row keeps none with its signed hash.
        writes.clear();
        GroupFileTailBook.keepUnlessKept(row, VIDEO_TAIL);
        assertTrue(writes.toString(), writes.isEmpty());
        row.file_tail_sha256 = hex(sha256(PHOTO_TAIL));
        GroupFileTailBook.keepUnlessKept(row, PHOTO_TAIL);
        assertEquals(1, writes.size());
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));

        GroupFileTailBook.forget(row);
        assertNull(GroupFileTailBook.tailOf(row.id));
        // Nor a BEGIN's tail of another hash.
        GroupFileTailBook.keepUnlessKept(row, VIDEO_TAIL);
        assertNull(GroupFileTailBook.tailOf(row.id));
    }

    @Test
    public void the_signature_that_comes_live_keeps_the_tail_of_its_begin_and_bytes_of_another_hash_take_it_away()
            throws Exception
    {
        step();
        final KeyPair authorPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        useRows();
        known.put(AUTHOR, raw(authorPair));
        final GroupMessage row = row("photo_20261222_101500.jpg", 0, null);
        final byte[] fileId = NgcHskStore.fromHex(row.msg_id_hash);
        final byte[] photo = utf8("the photo itself");
        final byte[] beginPkt = begin(fileId, FILE_TS, utf8(row.file_name_came), photo.length, PHOTO_TAIL);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(beginPkt, beginPkt.length);
        assertNotNull(offer);
        final byte[] good = jdkSign(authorPair, GroupFileSignature.preimage(
                NgcHskStore.fromHex(GROUP), NgcHskStore.fromHex(AUTHOR), offer.fileId, offer.created, offer.size,
                sha256(photo), offer.name, offer.tail));

        GroupFileSignature.onOffer(GROUP, AUTHOR, offer, NOW);
        // Its BEGIN came before the signature: the row keeps no signed hash yet, so no tail.
        assertNull(GroupFileTailBook.tailOf(row.id));
        final byte[] packet = GroupFileSignature.packet(fileId, FILE_TS, sha256(photo), good);
        GroupFileSignature.take(GROUP, AUTHOR, GroupFileSignature.read(packet, packet.length), NOW);
        assertEquals(hex(sha256(PHOTO_TAIL)), row.file_tail_sha256);
        assertArrayEquals(PHOTO_TAIL, GroupFileTailBook.tailOf(row.id));
        // Drawn with it from now on, and only with it: the list's row takes the signature and is drawn again.
        final BeginTail.Tail drawn = BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256);
        assertNotNull(drawn);
        assertEquals(1200, drawn.width);
        assertEquals(List.of(row), redraws);

        // All its bytes came, of another hash: the signature goes, and the tail with it.
        row.filename_fullpath = "/vfs/bad.jpg";
        GroupFileSignature.afterComplete(GROUP, row.msg_id_hash, "/vfs/bad.jpg");
        assertNull(row.file_sig);
        assertNull(GroupFileTailBook.tailOf(row.id));
    }

    @Test
    public void a_begin_with_the_signed_tail_gives_it_to_a_row_whose_record_withheld_it_whoever_sends_it()
    {
        step();
        useRows();
        // The rows of a file whose record withheld its tail: its author's, and another member's under the same id.
        final GroupMessage withheld = row("clip.mp4", 0, VIDEO_TAIL);
        final GroupMessage sameId = row("clip.mp4", 0, VIDEO_TAIL);
        sameId.msg_id_hash = withheld.msg_id_hash;
        sameId.tox_group_peer_pubkey = OTHER;
        db.execSQL("UPDATE GroupMessage SET msg_id_hash = ?, tox_group_peer_pubkey = ? WHERE id = ?",
                   new Object[]{withheld.msg_id_hash, OTHER, sameId.id});
        // A row of the same id without a signature, and one of ours.
        final GroupMessage plain = row("clip.mp4", 0, null);
        plain.msg_id_hash = withheld.msg_id_hash;
        final GroupMessage ours = row("clip.mp4", 1, VIDEO_TAIL);
        ours.msg_id_hash = withheld.msg_id_hash;
        final byte[] fileId = NgcHskStore.fromHex(withheld.msg_id_hash);

        // A BEGIN of another tail, from its author: nothing.
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer(fileId, "clip.mp4", PHOTO_TAIL), NOW);
        assertEquals(0, count());
        // A BEGIN without a tail: nothing.
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer(fileId, "clip.mp4", new byte[0]), NOW);
        assertEquals(0, count());
        assertTrue(redraws.isEmpty());
        assertNull(BeginTail.drawn(withheld.msg_id_hash, withheld.file_tail_sha256));
        // The signed tail from a member that is not the author, whether or not the file is taken: each row of the
        // file that signed that hash keeps it.
        GroupFileSignature.onOffer(GROUP, OTHER, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(withheld.id));
        assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(sameId.id));
        assertNull(GroupFileTailBook.tailOf(plain.id));
        assertNull(GroupFileTailBook.tailOf(ours.id));
        assertEquals(2, count());
        // Each is drawn again with it, at once.
        assertEquals(List.of(withheld, sameId), redraws);
        final BeginTail.Tail drawn = BeginTail.drawn(withheld.msg_id_hash, withheld.file_tail_sha256);
        assertNotNull(drawn);
        assertSame(LargeFileRules.TheirFileKind.VIDEO, drawn.kind);
        assertEquals(1920, drawn.width);
        // Again: kept already, nothing is written nor drawn again.
        writes.clear();
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertTrue(writes.toString(), writes.isEmpty());
        assertEquals(2, redraws.size());
        // A file of another id keeps nothing of it.
        final GroupMessage other = row("clip.mp4", 0, VIDEO_TAIL);
        GroupFileSignature.onOffer(GROUP, AUTHOR, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertNull(GroupFileTailBook.tailOf(other.id));
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a row of a file that the group's moderation keeps
     * out, as a ban older than the file leaves it, takes no tail from a BEGIN with the signed one, whoever sends it;
     * under a ban newer than the file it does.
     */
    @Test
    public void a_begin_gives_no_tail_to_a_row_whose_file_the_groups_moderation_keeps_out()
    {
        step();
        useRows();
        final GroupMessage withheld = row("clip.mp4", 0, VIDEO_TAIL);
        withheld.sent_timestamp = FILE_TS * 1000L;
        withheld.rcvd_timestamp = NOW;
        final byte[] fileId = NgcHskStore.fromHex(withheld.msg_id_hash);
        GroupModerationAdmitsTest.hold(new GroupModerationTest.World(), GROUP,
                                       Entry.ban(GroupContactPackets.fromHex(AUTHOR, GroupModerationRules.KEY_SIZE),
                                                 FILE_TS - 60L));
        GroupFileSignature.onOffer(GROUP, OTHER, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertNull(GroupFileTailBook.tailOf(withheld.id));
        assertEquals(0, count());
        assertTrue(redraws.isEmpty());

        GroupModerationAdmitsTest.hold(new GroupModerationTest.World(), GROUP,
                                       Entry.ban(GroupContactPackets.fromHex(AUTHOR, GroupModerationRules.KEY_SIZE),
                                                 FILE_TS + 60L));
        GroupFileSignature.onOffer(GROUP, OTHER, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(withheld.id));
        assertEquals(List.of(withheld), redraws);
    }

    /**
     * KHANDAQ (GRP-28, section 12 rules 4 and 7): the tail a BEGIN gave a row whose record withheld it is the tail its
     * holder's serve and its records carry: read with the row (GroupFileTailBook) when the store of the records this
     * device serves (GroupFileTails, 25 hours) has none, and only with the hash the row keeps.
     */
    @Test
    public void the_tail_a_begin_gave_a_row_whose_record_withheld_it_is_the_one_its_serves_carry()
    {
        step();
        useRows();
        final GroupMessage withheld = row("clip.mp4", 0, VIDEO_TAIL);
        final byte[] fileId = NgcHskStore.fromHex(withheld.msg_id_hash);
        assertNull(GroupFileRecordServer.keptTail(GROUP, withheld));
        assertNull(GroupFileHolderServe.APP.tail(GROUP, withheld));
        // A BEGIN with the tail of its hash, from a member that is not its author.
        GroupFileSignature.onOffer(GROUP, OTHER, offer(fileId, "clip.mp4", VIDEO_TAIL), NOW);
        assertArrayEquals(VIDEO_TAIL, GroupFileTailBook.tailOf(withheld.id));
        assertTrue(served.toString(), served.isEmpty());
        assertArrayEquals(VIDEO_TAIL, GroupFileRecordServer.keptTail(GROUP, withheld));
        assertArrayEquals(VIDEO_TAIL, GroupFileHolderServe.APP.tail(GROUP, withheld));
        // Only with the hash the row keeps: none for another hash; for a file without a tail, none to send.
        withheld.file_tail_sha256 = hex(sha256(PHOTO_TAIL));
        assertNull(GroupFileRecordServer.keptTail(GROUP, withheld));
        assertNull(GroupFileHolderServe.APP.tail(GROUP, withheld));
        withheld.file_tail_sha256 = hex(sha256(new byte[0]));
        assertNull(GroupFileRecordServer.keptTail(GROUP, withheld));
        assertArrayEquals(new byte[0], GroupFileHolderServe.APP.tail(GROUP, withheld));
    }

    @Test
    public void the_read_of_a_log_gives_its_signed_rows_their_own_tails_and_leaves_the_runs_as_they_are()
            throws Exception
    {
        step();
        final JsonObject vector = JsonParser.parseString(new String(
                Files.readAllBytes(new File(VECTORS).toPath()), StandardCharsets.UTF_8)).getAsJsonObject()
                                            .getAsJsonObject("beginTail");
        final byte[] tail = unhex(vector.get("expectTailHex").getAsString());
        final byte[] poster = unhex(vector.get("posterHex").getAsString());

        final GroupMessage video = row("lesson.mp4", 0, tail);
        // Another tail of its file from a BEGIN of this run: the row is drawn with its own, the run's stays.
        final GroupMessage live = row("lesson.mp4", 0, tail);
        final BeginTail.Tail runs = BeginTail.ofRecord(NgcHskStore.fromHex(live.msg_id_hash), utf8("lesson.mp4"),
                                                       VIDEO_TAIL);
        assertNotNull(runs);
        BeginTail.keep(live.msg_id_hash, runs);
        // A tail whose kind is not the name's, a row of ours, a file that is no photo nor video.
        final GroupMessage photoNamed = row("lesson.jpg", 0, tail);
        final GroupMessage ours = row("lesson.mp4", 1, tail);
        final GroupMessage document = row("lesson.pdf", 0, tail);
        for (final GroupMessage m : new GroupMessage[]{video, live, photoNamed, ours, document})
        {
            put(m.id, tail);
        }
        // A tail kept of a signature its row no longer keeps (another hash now).
        final GroupMessage stale = row("lesson.mp4", 0, tail);
        put(stale.id, tail);
        stale.file_tail_sha256 = hex(sha256(VIDEO_TAIL));

        final List<GroupMessage> log = new ArrayList<>();
        for (final GroupMessage m : new GroupMessage[]{video, live, photoNamed, ours, document, stale})
        {
            log.add(m);
        }
        GroupFileTailBook.forRun(log);
        for (final GroupMessage m : new GroupMessage[]{video, live})
        {
            final BeginTail.Tail drawn = BeginTail.drawn(m.msg_id_hash, m.file_tail_sha256);
            assertNotNull(drawn);
            assertSame(LargeFileRules.TheirFileKind.VIDEO, drawn.kind);
            assertEquals(vector.get("width").getAsInt(), drawn.width);
            assertEquals(vector.get("height").getAsInt(), drawn.height);
            assertEquals(vector.get("durationMs").getAsLong(), drawn.durationMs);
            assertArrayEquals(poster, drawn.poster);
        }
        assertNull(BeginTail.theirs(video.msg_id_hash));
        assertSame(runs, BeginTail.theirs(live.msg_id_hash));
        for (final GroupMessage m : new GroupMessage[]{photoNamed, ours, document, stale})
        {
            assertNull(m.file_name_came, BeginTail.drawn(m.msg_id_hash, m.file_tail_sha256));
            assertNull(m.file_name_came, BeginTail.drawn(m.msg_id_hash, hex(sha256(tail))));
        }
        // Read again with them all for the run: nothing is read.
        final int[] queries = new int[1];
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> queries[0]++);
        GroupFileTailBook.forRun(List.of(video, live));
        assertEquals(0, queries[0]);
    }

    @Test
    public void a_read_of_a_log_gives_tails_to_its_newest_rows_up_to_half_of_what_a_run_keeps_in_one_query()
    {
        step();
        final List<GroupMessage> log = new ArrayList<>();
        for (int i = 0; i < GroupFileTailBook.MOST_A_READ + 2; i++)
        {
            final GroupMessage m = row("photo-" + i + ".jpg", 0, PHOTO_TAIL);
            put(m.id, PHOTO_TAIL);
            log.add(m);
        }
        final int[] queries = new int[1];
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> queries[0]++);
        GroupFileTailBook.forRun(log);
        assertEquals(1, queries[0]);
        assertNull(BeginTail.drawn(log.get(0).msg_id_hash, log.get(0).file_tail_sha256));
        assertNull(BeginTail.drawn(log.get(1).msg_id_hash, log.get(1).file_tail_sha256));
        for (int i = 2; i < log.size(); i++)
        {
            assertNotNull(log.get(i).file_name_came, BeginTail.drawn(log.get(i).msg_id_hash,
                                                                    log.get(i).file_tail_sha256));
        }
        assertEquals(256, GroupFileTailBook.MOST_A_READ);
    }

    @Test
    public void a_signed_row_is_drawn_only_with_the_tail_of_its_hash_whoever_sends_a_begin_with_another()
    {
        step();
        final byte[] another = BeginTail.write(LargeFileRules.TheirFileKind.PHOTO, 800, 600, 0L, null);
        assertNotNull(another);
        final GroupMessage row = row("photo.jpg", 0, PHOTO_TAIL);
        GroupFileTailBook.keep(row, PHOTO_TAIL);
        // A BEGIN of its file with another tail, as the receiver keeps it for this run, from anyone.
        final byte[] fileId = NgcHskStore.fromHex(row.msg_id_hash);
        final byte[] foreign = begin(fileId, FILE_TS, utf8("photo.jpg"), 5_000_000L, another);
        BeginTail.keep(row.msg_id_hash, BeginTail.of(foreign, foreign.length));
        assertEquals(800, BeginTail.theirs(row.msg_id_hash).width);
        assertEquals(1200, BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256).width);
        // A row of the file without a signature is drawn with the run's, as before.
        assertEquals(800, BeginTail.drawn(row.msg_id_hash, null).width);
        assertEquals(800, BeginTail.drawn(row.msg_id_hash, "").width);

        // A row that keeps no tail of its signed hash (its record withheld it) is drawn with none, not with the run's.
        final GroupMessage withheld = row("photo.jpg", 0, PHOTO_TAIL);
        BeginTail.keep(withheld.msg_id_hash, BeginTail.of(foreign, foreign.length));
        assertNull(BeginTail.drawn(withheld.msg_id_hash, withheld.file_tail_sha256));

        // A tail of another hash is never drawn for it.
        assertFalse(GroupFileTailBook.forDrawing(row, VIDEO_TAIL));
        assertFalse(GroupFileTailBook.forDrawing(row, another));
        assertEquals(1200, BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256).width);
        // Two rows under one id, each with the tail of the hash it signed.
        final GroupMessage sameId = row("photo.jpg", 0, another);
        sameId.msg_id_hash = row.msg_id_hash;
        GroupFileTailBook.keep(sameId, another);
        assertEquals(800, BeginTail.drawn(sameId.msg_id_hash, sameId.file_tail_sha256).width);
        assertEquals(1200, BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256).width);
        // A new session keeps none of them.
        BeginTail.forgetAll();
        assertNull(BeginTail.drawn(row.msg_id_hash, row.file_tail_sha256));
        assertNull(BeginTail.theirs(row.msg_id_hash));
    }

    @Test
    public void a_file_drawn_with_another_poster_never_shows_the_blur_of_the_first() throws Exception
    {
        final byte[] poster = vectorPoster();
        final byte[] another = anotherPoster(poster);
        assertTrue(BeginTail.posterDrawn(poster));
        assertTrue(BeginTail.posterDrawn(another));

        final String fileId = "5e".repeat(32);
        final Bitmap first = AirFileEntry.posterOf(fileId, poster);
        assertNotNull(first);
        assertSame(first, AirFileEntry.posterOf(fileId, poster.clone()));
        final Bitmap second = AirFileEntry.posterOf(fileId, another);
        assertNotNull(second);
        assertNotSame(first, second);
        assertSame(second, AirFileEntry.posterOf(fileId, another));
    }

    /**
     * The box of a member's photo before its bytes, as the entry of its row draws it: a row that keeps its author's
     * signature stands on the poster of the tail of its hash, never on the one of another tail a BEGIN of this run
     * brought; one that keeps no tail of that hash on the plate alone; a row without a signature on the BEGIN's, as
     * before, never on the blur of the first.
     */
    @Test
    public void the_box_before_the_bytes_of_a_signed_row_stands_only_on_the_poster_of_its_own_tail() throws Exception
    {
        final byte[] poster = vectorPoster();
        final byte[] another = anotherPoster(poster);
        final byte[] own = BeginTail.write(LargeFileRules.TheirFileKind.PHOTO, 1200, 1600, 0L, poster);
        final byte[] begins = BeginTail.write(LargeFileRules.TheirFileKind.PHOTO, 800, 600, 0L, another);
        assertNotNull(own);
        assertNotNull(begins);
        final Context context = TheirFileBeforeBytesTest.appResources(ApplicationProvider.getApplicationContext());
        // The views of a member's file row that the entry draws the box into.
        final FrameLayout row = new FrameLayout(context);
        final LinearLayout body = new LinearLayout(context);
        body.setId(R.id.air_file_body);
        final LinearLayout container = new LinearLayout(context);
        container.setId(R.id.ft_preview_container);
        final ImageView preview = new ImageView(context);
        preview.setId(R.id.ft_preview_image);
        container.addView(preview);
        body.addView(container);
        row.addView(body);
        final GroupMessage m = new GroupMessage();
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = "garden.jpg";
        m.text = "garden.jpg";
        m.filename_fullpath = new File(context.getFilesDir(), "garden.jpg").getAbsolutePath();
        m.filesize = 2_000_000L;
        m.msg_id_hash = "6B".repeat(32);
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = AUTHOR;
        m.file_tail_sha256 = hex(sha256(own));
        // A BEGIN of its file with another tail, kept for this run, from any member; the row's own tail to draw.
        final byte[] foreign = begin(NgcHskStore.fromHex(m.msg_id_hash), FILE_TS, utf8("garden.jpg"), m.filesize,
                                     begins);
        BeginTail.keep(m.msg_id_hash, BeginTail.of(foreign, foreign.length));
        assertTrue(GroupFileTailBook.forDrawing(m, own));

        final Bitmap drawn = boxPoster(context, row, preview, m);
        assertNotNull(drawn);
        assertSame(AirFileEntry.posterOf(m.msg_id_hash, poster), drawn);

        m.file_tail_sha256 = null;
        final Bitmap theirs = boxPoster(context, row, preview, m);
        assertNotNull(theirs);
        assertNotSame(drawn, theirs);
        assertSame(AirFileEntry.posterOf(m.msg_id_hash, another), theirs);

        m.file_tail_sha256 = hex(sha256(PHOTO_TAIL));
        assertNull(boxPoster(context, row, preview, m));
    }

    /**
     * As on iOS (OCTBeginTail forgetAll): a new session, after a profile switch or a restart of the service in this
     * process, forgets every tail the last one kept, to draw it or for an offer of ours.
     */
    @Test
    public void a_new_session_forgets_every_tail_the_last_one_kept()
    {
        final String id = "7C".repeat(32);
        final String hash = hex(sha256(PHOTO_TAIL));
        final byte[] beginPkt = begin(NgcHskStore.fromHex(id), FILE_TS, utf8("photo.jpg"), 5_000_000L, PHOTO_TAIL);
        BeginTail.keep(id, BeginTail.of(beginPkt, beginPkt.length));
        BeginTail.keepOurs(id, PHOTO_TAIL);
        BeginTail.keepSigned(id, hash, BeginTail.ofRecord(NgcHskStore.fromHex(id), utf8("photo.jpg"), PHOTO_TAIL));
        assertNotNull(BeginTail.theirs(id));
        assertNotNull(BeginTail.ours(id));
        assertNotNull(BeginTail.drawn(id, hash));

        BeginTail.forgetAll();
        assertNull(BeginTail.theirs(id));
        assertNull(BeginTail.ours(id));
        assertNull(BeginTail.drawn(id, hash));
        assertNull(BeginTail.drawn(id, null));
    }

    /** Where the service starts a session: before it is numbered and tox counts as started. */
    @Test
    public void a_session_forgets_them_where_the_service_starts_it()
    {
        assertInOrder(bare(read(JAVA + "TrifaToxService.java")), "NgcHistoryServeLedger.reset();",
                      "HelperRelay.read_own_push_token();BeginTail.forgetAll();PeerPhotos.forgetAll();",
                      "tox_session_number.incrementAndGet();", "is_tox_started=true;");
    }

    /** The places that keep, drop and read a row's tail. */
    @Test
    public void it_is_wired_where_a_row_keeps_its_signature_where_a_begin_comes_and_where_a_log_is_read()
    {
        final String record = bare(read(JAVA + "GroupFileRecordClient.java"));
        assertTrue(record.contains("if(proved&&r.tail.length>0){GroupFileTails.keep(groupId,r.fileIdHex,r.tail,"
                                   + "nowMs);GroupFileTailBook.keep(m,r.tail);}"));
        // The row a record proves is drawn with its tail from the first time: kept for drawing before it is stored.
        assertTrue(record.contains("if(r.tail.length>0){BeginTail.keep(r.fileIdHex,BeginTail.ofRecord(r.fileId,"
                                   + "r.name,r.tail));GroupFileTailBook.forDrawing(m,r.tail);}"
                                   + "finallongrowId=d.store(m,viewing);"));
        assertInOrder(record, "finallongrowId=d.store(m,viewing);", "m.id=rowId;", "GroupFileTailBook.keep(m,r.tail);");
        // A row a record names, before it is drawn again with its signature.
        assertTrue(record.contains("keepSignature(row,r);if(r.tail.length>0){GroupFileTails.keep(groupId,"
                                   + "r.fileIdHex,r.tail,nowMs);GroupFileTailBook.keep(row,r.tail);}d.update(row);"));

        final String signature = read(JAVA + "GroupFileSignature.java");
        assertTrue(bare(body(signature, "static void onOffer(")).endsWith("keepTailOfBegin(groupId,offer);}"));
        assertInOrder(bare(body(signature, "private static void keepTailOfBegin(")),
                      "if(offer.tail.length==0){return;}",
                      "for(finalGroupMessagerow:r.theirFiles(groupId,null,offer.fileIdHex))"
                      + "{if(GroupModeration.takesBytes(row)&&GroupFileTailBook.keepUnlessKept(row,offer.tail))"
                      + "{r.redraw(row);}}");
        assertTrue(bare(body(signature, "static void take(")).contains(
                "r.keep(row,signed.ts,shaHex,sigHex,tailHex);GroupFileTailBook.keep(row,offer.tail);r.redraw(row);"
                + "kept=true;"));
        // The database's rows are drawn again in the open list: its own row replaced, then drawn whole.
        assertTrue(bare(body(signature, "public void redraw(final GroupMessage row)")).equals(
                "{HelperGroup.update_group_message_in_list(row);"
                + "HelperGroup.refresh_group_file_row(row.group_identifier,row.msg_id_hash);}"));
        assertTrue(bare(body(signature, "private static void check(")).contains(
                "GroupFileTails.forget(row.group_identifier,row.msg_id_hash);GroupFileTailBook.forget(row);"));

        // The log is read on the load's worker, and its rows get their tails before they are drawn.
        assertInOrder(bare(body(read(JAVA + "GroupMessageListFragment.java"), "LogRead read_log(")),
                      "loaded=load_group_messages_for_display();", "GroupFileTailBook.forRun(loaded);",
                      "return(loaded==null)?null:newLogRead(unread_ids,loaded,false);");
        // An entry of a row that keeps a signed hash of its tail draws only a tail of that hash (BeginTail.drawn).
        final String entry = read(JAVA + "AirFileEntry.java");
        assertTrue(bare(body(entry, "private static BeginTail.Tail toldTail(")).contains(
                "BeginTail.drawn(e.fileId,e.tailSha256)"));
        assertTrue(bare(entry).contains("e.fileId=m.msg_id_hash;e.tailSha256=m.file_tail_sha256;"));
        assertTrue(bare(body(entry, "static Bitmap posterOf(")).contains(
                "if(kept!=null&&Arrays.equals(kept.poster,poster)){returnkept.drawn;}"));
    }

    // ---- helpers ----

    /** The poster of the vectors' tail of a video (beginTail.posterHex): a clean JPEG, drawn. */
    private static byte[] vectorPoster() throws Exception
    {
        return unhex(JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                       StandardCharsets.UTF_8)).getAsJsonObject()
                                .getAsJsonObject("beginTail").get("posterHex").getAsString());
    }

    /** The same picture with one step of its first quantization table changed: as clean, as small, other bytes. */
    private static byte[] anotherPoster(final byte[] poster)
    {
        final byte[] another = poster.clone();
        int dqt = -1;
        for (int i = 2; i + 5 < another.length && dqt < 0; i++)
        {
            if ((another[i] & 0xFF) == 0xFF && (another[i + 1] & 0xFF) == 0xDB)
            {
                dqt = i + 5;
            }
        }
        assertTrue(dqt > 0);
        final int step = another[dqt] & 0xFF;
        another[dqt] = (byte) (step < 0xFE ? step + 1 : step - 1);
        return another;
    }

    /** The blurred poster the box of {@code m} before its bytes stands on as its entry is drawn; null: the plate. */
    private static Bitmap boxPoster(final Context context, final View row, final ImageView preview,
                                    final GroupMessage m)
    {
        AirFileEntry.applyGroupState(context, row, m, false, new ChatTransferProgressHelper.Snapshot(
                ChatTransferProgressHelper.Phase.TRANSFERRING, 100_000L, m.filesize, 5, 0f, false, true));
        assertEquals(View.VISIBLE, preview.getVisibility());
        final Drawable ground = preview.getBackground();
        return (ground instanceof BitmapDrawable) ? ((BitmapDrawable) ground).getBitmap() : null;
    }

    /** A file row of {@code GROUP} in the database, and as the app reads it: its signed hash of a tail, or none. */
    private GroupMessage row(final String name, final int direction, final byte[] signedTail)
    {
        final String fileIdHex = hex(ByteBuffer.allocate(32).putInt(0xA0000000 | nextFile++).array())
                .toUpperCase(Locale.ROOT);
        final ContentValues v = AppSchemaForTest.required(db, "GroupMessage");
        v.put("group_identifier", GROUP);
        v.put("tox_group_peer_pubkey", AUTHOR);
        v.put("direction", direction);
        v.put("TRIFA_MESSAGE_TYPE", TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value);
        v.put("msg_id_hash", fileIdHex);
        v.put("file_name", name);
        v.put("file_name_came", name);
        if (signedTail != null)
        {
            v.put("file_tail_sha256", hex(sha256(signedTail)));
        }
        final long id = db.insert("GroupMessage", null, v);
        assertTrue(id > 0);
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = AUTHOR;
        m.direction = direction;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = fileIdHex;
        m.file_name = name;
        m.file_name_came = name;
        m.file_tail_sha256 = (signedTail != null) ? hex(sha256(signedTail)) : null;
        rows.add(m);
        return m;
    }

    /** The signature reads and writes the rows of this test; its keys verify with the JDK. */
    private void useRows()
    {
        GroupFileSignature.useForTest(new GroupFileSignature.Rows()
        {
            @Override
            public List<GroupMessage> theirFiles(final String groupId, final String senderKey, final String fileIdHex)
            {
                final List<GroupMessage> out = new ArrayList<>();
                for (final GroupMessage m : rows)
                {
                    if (m.group_identifier.equalsIgnoreCase(groupId) && m.msg_id_hash.equalsIgnoreCase(fileIdHex)
                        && m.direction == 0 && (senderKey == null || senderKey.equalsIgnoreCase(
                            m.tox_group_peer_pubkey)))
                    {
                        out.add(m);
                    }
                }
                return out;
            }

            @Override
            public void keep(final GroupMessage row, final long ts, final String sha256Hex, final String sigHex,
                             final String tailSha256Hex)
            {
                row.file_sig_ts = ts;
                row.file_sha256 = sha256Hex;
                row.file_sig = sigHex;
                row.file_tail_sha256 = tailSha256Hex;
            }

            @Override
            public String completePath(final GroupMessage row)
            {
                return null;
            }

            @Override
            public void redraw(final GroupMessage row)
            {
                redraws.add(row);
            }
        }, new GroupFileSignature.Keys()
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
                return GROUP.equalsIgnoreCase(groupId) ? known.get(memberKey.toUpperCase(Locale.ROOT)) : null;
            }

            @Override
            public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
            {
                return jdkVerify(hskPub, preimage, sig);
            }
        }, new GroupFileSignature.Files()
        {
            @Override
            public byte[] sha256OfOurs(final GroupMessage g)
            {
                return null;
            }

            @Override
            public boolean hasHash(final String path, final byte[] expected)
            {
                return goodPaths.contains(path);
            }
        }, Runnable::run);
        GroupFileTails.useForTest(new GroupFileTails.Store()
        {
            @Override
            public String get(final String key)
            {
                return served.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                served.put(key, value);
            }

            @Override
            public void remove(final String key)
            {
                served.remove(key);
            }

            @Override
            public Map<String, String> all()
            {
                return new HashMap<>(served);
            }
        });
    }

    private static GroupFileSignature.Offer offer(final byte[] fileId, final String name, final byte[] tail)
    {
        final byte[] packet = begin(fileId, FILE_TS, utf8(name), 5_000_000L, tail);
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(packet, packet.length);
        assertNotNull(offer);
        return offer;
    }

    /** A tail GroupFileTails keeps, as it keeps it: "saved seconds:Base64" under its key. */
    private void servedTail(final String group, final String fileIdHex, final byte[] tail)
    {
        final ContentValues v = new ContentValues();
        v.put("key", GroupFileTails.key(group, fileIdHex));
        v.put("value", (NOW / 1000L) + ":" + Base64.getEncoder().encodeToString(tail));
        assertTrue(db.insert("TRIFADatabaseGlobalsNew", null, v) > 0);
    }

    private Map<String, String> served()
    {
        final Map<String, String> out = new TreeMap<>();
        try (Cursor c = db.rawQuery("SELECT key, value FROM TRIFADatabaseGlobalsNew WHERE key LIKE 'kqftail:%'",
                                    null))
        {
            while (c.moveToNext())
            {
                out.put(c.getString(0), c.getString(1));
            }
        }
        return out;
    }

    /** A tail in the table as a keep writes it, whatever the row says. */
    private void put(final long rowId, final byte[] tail)
    {
        db.execSQL(GroupFileTailBook.KEEP_SQL, new Object[]{rowId, Base64.getEncoder().encodeToString(tail)});
    }

    private int count()
    {
        return (int) number("SELECT COUNT(*) FROM " + GroupFileTailBook.TABLE);
    }

    private int schema(final String type, final String name, final String table)
    {
        return (int) number("SELECT COUNT(*) FROM sqlite_master WHERE type = '" + type + "' AND name = '" + name
                            + "' AND tbl_name = '" + table + "'");
    }

    private long number(final String sql)
    {
        try (Cursor c = db.rawQuery(sql, null))
        {
            assertTrue(c.moveToFirst());
            return c.getLong(0);
        }
    }

    private static byte[] unhex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
