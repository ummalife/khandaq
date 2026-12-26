package com.zoffcc.applications.trifa;

import android.app.Application;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.5): the parts of a whole are read by its first part, wherever they
 * were stored. The long part of a serve goes newest first (docs/NETWORK.md C6, rule 36), so a whole the history puts
 * together may have its later parts stored before its first, in rows of lower ids. On a real SQLite file with the
 * tables of a profile (AppSchemaForTest), such a whole made by the map of the history as the receive path hands it
 * over (GroupWholeRelayed): the open log of its group shows it once, at its first, its other rows gone from it; and
 * the book unbinds each of its parts (GroupWholeBook.unbind), which no caller asks of a whole of theirs yet: that
 * test pins it. The keys are those of the reference's members (tools/long-texts/long_text_vectors.json); A is the
 * author.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class GroupWholeStoredNewestFirstTest
{
    private static final String VECTORS = "../../../tools/long-texts/long_text_vectors.json";
    /** RFC 8410: the PKCS #8 of an Ed25519 private key, its 32 bytes of seed after these. */
    private static final byte[] PKCS8_PREFIX = {0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70,
                                                0x04, 0x22, 0x04, 0x20};
    private static final String P1 = "Peace be ";
    private static final String P2 = "upon you ";
    private static final String P3 = "all";
    private static final long ID1 = 0x0E000001L;
    private static final long ID2 = 0x0E000002L;
    private static final long ID3 = 0x0E000003L;

    /** The group of the reference, in lower case as its rows say it. */
    private static String group;
    /** A's key in capitals, as toxcore gives it, and the seed of A's history-signing key. */
    private static String a;
    private static byte[] seedA;
    private static final Map<String, byte[]> KNOWN = new HashMap<>();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private SQLiteDatabase db;
    private Connection savedConnection;
    private OrmaDatabase savedOrma;
    private GroupMessageListFragment savedLog;
    private Handler savedHandler;
    private boolean savedAtBottom;
    /** Whether the setup reached GroupWholeRelayed, which the teardown sets back then. */
    private boolean relayedSet;
    /** The time of the maps of the history, as the app's clock gives it. */
    private final long now = 5_000_000L;
    /** The parts of a whole are dated a millisecond apart, the first first (docs/LONG-TEXTS.md 7.1). */
    private final long sent = 1_795_870_000_000L;

    @BeforeClass
    public static void readKeys() throws Exception
    {
        final JsonObject g = JsonParser.parseString(new String(Files.readAllBytes(new File(VECTORS).toPath()),
                                                               StandardCharsets.UTF_8)).getAsJsonObject()
                                       .getAsJsonObject("group");
        group = g.get("groupId").getAsString().toLowerCase(Locale.ROOT);
        final JsonObject members = g.getAsJsonObject("members");
        for (final String label : members.keySet())
        {
            final JsonObject member = members.getAsJsonObject(label);
            KNOWN.put(member.get("key").getAsString().toUpperCase(Locale.ROOT), hexBytes(member.get("hsk")
                                                                                                .getAsString()));
        }
        a = members.getAsJsonObject("A").get("key").getAsString().toUpperCase(Locale.ROOT);
        seedA = hexBytes(members.getAsJsonObject("A").get("seed").getAsString());
    }

    @Before
    public void setUp()
    {
        savedConnection = OrmaDatabase.sqldb;
        savedOrma = TrifaToxService.orma;
        savedLog = MainActivity.group_message_list_fragment;
        savedHandler = MainActivity.main_handler_s;
        savedAtBottom = GroupMessageListFragment.is_at_bottom;
        db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        TrifaToxService.orma = new OrmaDatabase("", "", false);
        AppSchemaForTest.create(db, AppSchemaForTest.version());
        db.execSQL(GroupWholeBook.SCHEMA_SQL);
        GroupWholeBook.setTriggers();
        ChatBadgeBook.useStoreForTest(new ChatBadgesTest.MemoryStore());
        GroupWholeMap.useForTest(new KnownKeys(KNOWN), null);
        MainActivity.group_message_list_fragment = null;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        GroupMessageListFragment.is_at_bottom = false;
        WholeRelayedProbe.reset();
        relayedSet = true;
    }

    @After
    public void tearDown()
    {
        if (relayedSet)
        {
            WholeRelayedProbe.reset();
        }
        MainActivity.group_message_list_fragment = savedLog;
        MainActivity.main_handler_s = savedHandler;
        GroupMessageListFragment.is_at_bottom = savedAtBottom;
        ChatBadgeBook.useStoreForTest(null);
        GroupWholeMap.useForTest(null, null);
        ChatListUiHelper.invalidate_group_last_message(group);
        OrmaDatabase.sqldb = savedConnection;
        TrifaToxService.orma = savedOrma;
        if (db != null)
        {
            db.close();
        }
    }

    /**
     * The open log of the group takes each row of the history as the receive path hands it over: stored and given to
     * the log (HelperGroup.insert_into_group_message_db with the log open), then to the maps of the history
     * (GroupWholeRelayed.onHistoryRow); the log took each row before the next came. The newest part comes first; when
     * the first part comes, the map makes the whole, and the log shows it once, at its first, with the whole's words:
     * the rows of its parts stored before the first leave the log, as those of a whole stored first to last do.
     */
    @Test
    public void the_open_log_shows_a_whole_of_the_history_stored_newest_first_once_at_its_first()
    {
        final OpenLog log = new OpenLog();
        log.current_group_id = group;
        log.adapter = new GroupMessagelistAdapter(RuntimeEnvironment.getApplication(), new ArrayList<>());
        MainActivity.group_message_list_fragment = log;
        relay(map(P1, P2, P3), ID1, ID2, ID3);

        final long third = toOpenLog(P3, ID3);
        final long second = toOpenLog(P2, ID2);
        assertEquals("each part as it came, by its date", Arrays.asList(second + " " + P2, third + " " + P3),
                     shown(log));
        final long first = toOpenLog(P1, ID1);

        assertTrue("its later parts were stored before its first", third < first && second < first);
        assertWhole(first, first, 1);
        assertWhole(second, first, 2);
        assertWhole(third, first, 3);
        assertEquals("the whole once, at its first", Arrays.asList(first + " " + P1 + P2 + P3), shown(log));
        assertEquals("no read of the whole log", 0, log.reloads.get());
    }

    /**
     * The book unbinds every part of such a whole: each is a message of its own again, of no whole and at no place,
     * and the book keeps nothing of it. No caller unbinds a whole of theirs yet; an edit of one of its parts will
     * (docs/LONG-TEXTS.md 7.6, rule 5).
     */
    @Test
    public void the_book_unbinds_each_part_of_such_a_whole()
    {
        relay(map(P1, P2, P3), ID1, ID2, ID3);
        final long third = history(P3, ID3);
        final long second = history(P2, ID2);
        final long first = history(P1, ID1);
        assertTrue("its later parts were stored before its first", third < first && second < first);
        assertWhole(third, first, 3);
        assertNotNull("the book keeps the whole", GroupWholeBook.of(first));

        GroupWholeBook.unbind(group, first);

        assertWhole(first, 0L, 0);
        assertWhole(second, 0L, 0);
        assertWhole(third, 0L, 0);
        assertNull("the book keeps nothing of it", GroupWholeBook.of(first));
    }

    // ---- helpers ----

    /** The open log of the group: its reads of the whole log counted, not made. */
    private static final class OpenLog extends GroupMessageListFragment
    {
        final AtomicInteger reloads = new AtomicInteger();

        @Override
        void update_all_messages_async()
        {
            reloads.incrementAndGet();
        }
    }

    /** A map of the history in the group, of A's map, A's key and these ids, that came now. */
    private void relay(final byte[] map, final long... ids)
    {
        final ByteBuffer packet = ByteBuffer.allocate(map.length + 32 + 4 * ids.length).put(map)
                                            .put(NgcHskStore.fromHex(a));
        for (final long id : ids)
        {
            packet.putInt((int) id);
        }
        WholeRelayedProbe.relayed(group, packet.array(), packet.capacity(), now);
    }

    /** A's map of these parts in the group, signed with A's history-signing key. */
    private static byte[] map(final String... parts)
    {
        final List<byte[]> bytes = new ArrayList<>();
        for (final String part : parts)
        {
            bytes.add(part.getBytes(StandardCharsets.UTF_8));
        }
        final byte[] signed = GroupWholeMap.signed(bytes);
        return GroupWholeMap.packet(signed, sign(seedA, GroupWholeMap.preimage(NgcHskStore.fromHex(group),
                                                                               NgcHskStore.fromHex(a), signed)));
    }

    /** A row of A's history in the group, stored as the receive path stores it, then handed over; its row. */
    private long history(final String words, final long id)
    {
        final long row = stored(words, id);
        WholeRelayedProbe.history(group, a, idOf(id), now);
        return row;
    }

    /**
     * A row of A's history in the group, stored and given to the open log, then handed over, as the receive path does
     * with the log open; the log took it before it was handed over, and drew what that made before the next comes.
     * Its row.
     */
    private long toOpenLog(final String words, final long id)
    {
        final long row = stored(words, id);
        HelperGroup.add_single_group_message_from_messge_id(row, true);
        settle();
        WholeRelayedProbe.history(group, a, idOf(id), now);
        settle();
        return row;
    }

    /** A text of A's history in the group, stored as the receive path stores it; each dated as it was written. */
    private long stored(final String words, final long id)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.tox_group_peer_pubkey = a;
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.text = words;
        m.sent_timestamp = sent + (id - ID1);
        m.rcvd_timestamp = m.sent_timestamp;
        m.message_id_tox = idOf(id);
        m.is_new = true;
        m.was_synced = true;
        final long row = TrifaToxService.orma.insertIntoGroupMessage(m);
        assertTrue(row > 0);
        return row;
    }

    private static String idOf(final long id)
    {
        return String.format(Locale.ROOT, "%08x", id);
    }

    private static GroupMessage read(final long id)
    {
        final List<GroupMessage> rows = TrifaToxService.orma.selectFromGroupMessage().idEq(id).toList();
        assertEquals(1, rows.size());
        return rows.get(0);
    }

    private static void assertWhole(final long id, final long wholeFirst, final int wholeIndex)
    {
        final GroupMessage m = read(id);
        assertEquals("the whole of row " + id, wholeFirst, m.whole_first);
        assertEquals("the place of row " + id, wholeIndex, m.whole_index);
    }

    /** What the log's adds and the main thread were given until now is done. */
    private static void settle()
    {
        final CountDownLatch done = new CountDownLatch(1);
        try
        {
            final Method after = HelperGroup.class.getDeclaredMethod("after_group_row_adds", Runnable.class);
            after.setAccessible(true);
            after.invoke(null, (Runnable) done::countDown);
            assertTrue("the adds of the log ran", done.await(10, TimeUnit.SECONDS));
        }
        catch (ReflectiveOperationException | InterruptedException e)
        {
            throw new AssertionError(e);
        }
        ShadowLooper.idleMainLooper();
    }

    /** The rows of the open log, each its id and its words. */
    private static List<String> shown(final GroupMessageListFragment log)
    {
        final List<String> out = new ArrayList<>();
        for (int i = 0; i < log.adapter.getItemCount(); i++)
        {
            final GroupMessage m = log.adapter.getMessageAtPosition(i);
            out.add(m.id + " " + m.text);
        }
        return out;
    }

    /** The Ed25519 signature of message with the private key of seed (RFC 8032), the JDK's. */
    private static byte[] sign(final byte[] seed, final byte[] message)
    {
        try
        {
            final byte[] encoded = Arrays.copyOf(PKCS8_PREFIX, PKCS8_PREFIX.length + seed.length);
            System.arraycopy(seed, 0, encoded, PKCS8_PREFIX.length, seed.length);
            final Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(encoded)));
            signer.update(message);
            return signer.sign();
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    private static byte[] hexBytes(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** The members of the reference, each key to its history-signing key; no other key is known. */
    private static final class KnownKeys implements GroupLiveSignature.Keys
    {
        private final Map<String, byte[]> hsk;

        KnownKeys(final Map<String, byte[]> hsk)
        {
            this.hsk = hsk;
        }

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
        public byte[] theirs(final String groupId, final String memberKey)
        {
            return hsk.get(memberKey.toUpperCase(Locale.ROOT));
        }

        @Override
        public boolean verifies(final byte[] preimage, final byte[] sig, final byte[] hskPub)
        {
            return GroupFileSignatureTest.jdkVerify(hskPub, preimage, sig);
        }
    }
}
