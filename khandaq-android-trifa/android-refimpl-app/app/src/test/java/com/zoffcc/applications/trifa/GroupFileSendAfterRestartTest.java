package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): our group file whose send a restart of the app cut short goes on
 * from the chunk its send kept, after its BEGIN, not from its first. Between the phones, a file of 205 MiB whose app on
 * Android was stopped at 172 MB and started again went again from chunk 0: the member, with 181.5 MB of it, got
 * nothing new for 5 min 58 s, while the chunks it had came a second time. The send keeps its place in the database
 * every 32 chunks while the file is ours to send, and the place goes with the file's pending mark.
 *
 * <p>The send runs as it is (NgcGroupFileTransfer.sendGroupFileChunked, where every own send of a file of chunks ends:
 * its first send, a file that waited for a member, the person's Send again, the sweep of the group), at its pace, its
 * database in memory. toxcore is the stand-in {@link Tox}: one group of us and one member, online, who takes every
 * packet. A run of the app ends where the stand-in stops the sending thread as a chunk goes; its restart forgets what a
 * new process does not have (the place in memory, the pending files read from the database once) and keeps the
 * database.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupFileSendAfterRestartTest.Tox.class})
public class GroupFileSendAfterRestartTest
{
    /** How often the send keeps its place: once every 32 chunks it sent. */
    private static final int KEPT_EVERY = 32;
    private static final int CHUNK = NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX;
    /** The state of the sends lives as long as the JVM, per group and file: each test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final long WAIT_MS = 30_000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private InMemoryOrma db;
    private int appSelfConnection;
    private boolean appInternet;
    private boolean appPendingLoaded;
    private String group;

    @Before
    public void setUp() throws Exception
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        appPendingLoaded = field(NgcGroupFileTransfer.class, "pendingSendsLoaded").getBoolean(null);
        group = String.format(Locale.ROOT, "%064x", 0x5E9D0L * 1000L + GROUPS.incrementAndGet());
        Tox.reset(group);
    }

    @After
    public void tearDown() throws Exception
    {
        settle();
        field(NgcGroupFileTransfer.class, "pendingSendsLoaded").setBoolean(null, appPendingLoaded);
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    @Test
    public void after_a_restart_our_send_goes_on_from_the_chunk_it_kept_not_from_its_first() throws Exception
    {
        final GroupMessage ours = ours(48);
        // The first run: its BEGIN, chunks 0 to 39, and the app ends as chunk 39 goes.
        firstRun(ours, 40);
        restart(ours);
        // It waits for a member, as every file of ours a run did not send whole; one is there, so it goes.
        Tox.run(1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        final List<Integer> went = await(ours);
        assertEquals("its BEGIN first: " + went, Tox.BEGIN, (int) went.get(0));
        assertEquals("after a restart it went again from chunk " + went.get(1) + ", not from the chunk its send kept",
                     KEPT_EVERY, (int) went.get(1));
    }

    @Test
    public void in_the_same_run_it_goes_on_from_the_chunk_it_reached_not_from_the_one_it_kept() throws Exception
    {
        final GroupMessage ours = ours(48);
        firstRun(ours, 40);
        // No restart: the file goes again in the run that sent its chunks 0 to 39.
        Tox.run(1);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        final List<Integer> went = await(ours);
        assertEquals("its BEGIN first: " + went, Tox.BEGIN, (int) went.get(0));
        assertEquals("in the same run it went on from chunk " + went.get(1), 40, (int) went.get(1));
    }

    @Test
    public void a_file_that_went_whole_leaves_nothing_of_its_send_in_the_database() throws Exception
    {
        final GroupMessage ours = ours(KEPT_EVERY + 1);
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        Tox.run(0);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        final List<Integer> went = await(ours);
        assertEquals("its BEGIN and all its chunks: " + went, KEPT_EVERY + 2, went.size());
        settle();
        assertEquals("left of a file that went whole", new ArrayList<String>(), rowsOf(ours));
    }

    @Test
    public void a_kept_place_that_is_not_a_chunk_of_the_file_is_not_taken() throws Exception
    {
        final GroupMessage ours = ours(3);
        for (final String kept : new String[]{"3", "2147483647", "-7", "x", ""})
        {
            // Kept by an earlier run: this one has no place of its own for the file.
            HelperGeneric.set_g_opts("kqngcresume_" + key(ours), kept);
            forgetPlace(ours);
            Tox.run(1);
            NgcGroupFileTransfer.sendGroupFileChunked(ours);
            final List<Integer> went = await(ours);
            assertEquals("a place kept as \"" + kept + "\": " + went, Arrays.asList(Tox.BEGIN, 0), went);
        }
    }

    @Test
    public void a_file_the_person_cancels_as_its_send_keeps_its_place_keeps_none() throws Exception
    {
        final GroupMessage ours = ours(48);
        NgcGroupFileTransfer.markOutgoingPending(group, ours.msg_id_hash);
        // The person cancels it as chunk 31 goes, the chunk after which the send keeps its place.
        Tox.cancelAt(ours, KEPT_EVERY - 1);
        Tox.run(0);
        NgcGroupFileTransfer.sendGroupFileChunked(ours);
        final List<Integer> went = await(ours);
        assertEquals("it stopped after the chunk it was cancelled at: " + went, KEPT_EVERY + 1, went.size());
        settle();
        final List<String> left = new ArrayList<>();
        for (final String row : rowsOf(ours))
        {
            if (!row.startsWith("kqngccancel_"))
            {
                left.add(row);
            }
        }
        assertEquals("left of a file the person cancelled, but its cancel", new ArrayList<String>(), left);
    }

    /**
     * The first run of the app: our file marked as ours to send, as a send marks it, and its BEGIN and chunks 0 to
     * {@code chunks - 1}; the app ends as the last of them goes.
     */
    private void firstRun(final GroupMessage m, final int chunks) throws Exception
    {
        NgcGroupFileTransfer.markOutgoingPending(group, m.msg_id_hash);
        Tox.run(chunks);
        NgcGroupFileTransfer.sendGroupFileChunked(m);
        final List<Integer> went = await(m);
        final List<Integer> all = new ArrayList<>();
        all.add(Tox.BEGIN);
        for (int i = 0; i < chunks; i++)
        {
            all.add(i);
        }
        assertEquals(all, went);
        settle();
    }

    /**
     * A restart of the app: what a new process does not have of the file, the place of its send in memory and the
     * pending files read from the database once, is forgotten. At its start the file comes back from the database to
     * wait for a member.
     */
    private void restart(final GroupMessage m) throws Exception
    {
        settle();
        forgetPlace(m);
        final Set<?> pending = (Set<?>) field(NgcGroupFileTransfer.class, "pendingSends").get(null);
        pending.remove(key(m));
        field(NgcGroupFileTransfer.class, "pendingSendsLoaded").setBoolean(null, false);
        ((AtomicBoolean) field(NgcGroupFileTransfer.class, "pendingSendsLoadQueued").get(null)).set(false);
        // The first look at a file's state reads the pending marks of the earlier runs, as the first draw of its row
        // or the service's first tick does.
        assertFalse(NgcGroupFileTransfer.isOutgoingWaiting(group, m.msg_id_hash));
        NgcGroupFileTransfer.isOutgoingPending(group, m.msg_id_hash);
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (!NgcGroupFileTransfer.isOutgoingWaiting(group, m.msg_id_hash) && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertTrue("it did not come back to wait after the restart",
                   NgcGroupFileTransfer.isOutgoingWaiting(group, m.msg_id_hash));
    }

    /** The place of the file's send in memory is gone, as in a new process. */
    private void forgetPlace(final GroupMessage m) throws Exception
    {
        ((Map<?, ?>) field(HelperGroup.class, "ngc_outgoing_last_chunk_sent").get(null)).remove(key(m));
        assertEquals(-1, HelperGroup.ngc_outgoing_last_chunk_index(group, m.msg_id_hash));
    }

    /** Waits for the own send of the file to end; what went to the member in it. */
    private List<Integer> await(final GroupMessage m) throws Exception
    {
        final long until = System.currentTimeMillis() + WAIT_MS;
        while (NgcGroupFileTransfer.isOutgoingGoing(group, m.msg_id_hash) && System.currentTimeMillis() < until)
        {
            Thread.sleep(20L);
        }
        assertFalse("its send did not end", NgcGroupFileTransfer.isOutgoingGoing(group, m.msg_id_hash));
        return new ArrayList<>(Tox.WENT);
    }

    /** What the send states queued for the database is written. */
    private static void settle() throws Exception
    {
        ((ExecutorService) field(NgcGroupFileTransfer.class, "STATE_EXECUTOR").get(null)).submit(() -> { })
                .get(10L, TimeUnit.SECONDS);
    }

    /** The keys of the database's key/value rows that name the file. */
    private List<String> rowsOf(final GroupMessage m)
    {
        final List<String> keys = new ArrayList<>();
        for (final TRIFADatabaseGlobalsNew row : db.selectFromTRIFADatabaseGlobalsNew().toList())
        {
            if (row.key != null && row.key.toLowerCase(Locale.ROOT).contains(m.msg_id_hash.toLowerCase(Locale.ROOT)))
            {
                keys.add(row.key);
            }
        }
        return keys;
    }

    /** Our file of {@code chunks} chunks into the group, its last chunk short, its row written as a send writes it. */
    private GroupMessage ours(final int chunks) throws Exception
    {
        final int n = GROUPS.incrementAndGet();
        final File bytes = folder.newFile("survey" + n + ".bin");
        final byte[] data = new byte[(chunks - 1) * CHUNK + 1000];
        for (int i = 0; i < data.length; i++)
        {
            data[i] = (byte) (i * 31 + n);
        }
        Files.write(bytes.toPath(), data);
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x5E9DL * 1_000_000L + n);
        m.direction = 1;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.file_name = bytes.getName();
        m.filename_fullpath = bytes.getAbsolutePath();
        m.filesize = data.length;
        m.sent_timestamp = System.currentTimeMillis();
        m.rcvd_timestamp = m.sent_timestamp;
        m.text = "";
        m.message_id_tox = "";
        m.id = db.insertIntoGroupMessage(m);
        assertEquals(chunks, LargeFileRules.chunks(m.filesize));
        return m;
    }

    /** The file's key in the send states: its group and its id, in small letters. */
    private String key(final GroupMessage m)
    {
        return group.toLowerCase(Locale.ROOT) + "|" + m.msg_id_hash.toLowerCase(Locale.ROOT);
    }

    private static Field field(final Class<?> owner, final String name) throws Exception
    {
        final Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** toxcore: group 9 of us and one member, online, who takes every packet; it keeps what went to the member. */
    @Implements(value = MainActivity.class, isInAndroidSdk = false)
    public static class Tox
    {
        static final long NUMBER = 9L;
        static final long SELF = 0L;
        static final long MEMBER = 1L;
        static final String MEMBER_KEY = "C0FFEE02C0FFEE02C0FFEE02C0FFEE02C0FFEE02C0FFEE02C0FFEE02C0FFEE02";
        /** In {@link #WENT}: a BEGIN; a CHUNK is there as its number. */
        static final int BEGIN = -1;
        /** What went to the member in the run, in its order. */
        static final List<Integer> WENT = new CopyOnWriteArrayList<>();
        private static final AtomicInteger CHUNKS = new AtomicInteger();
        private static volatile String chatId;
        /** The run ends as its chunk packet number {@code stopAt} goes, counted from 1; 0: it does not. */
        private static volatile int stopAt;
        private static volatile String cancelGroup;
        private static volatile String cancelFile;
        private static volatile int cancelAt = -1;

        static void reset(final String id)
        {
            chatId = id;
            run(0);
            cancelAt = -1;
            cancelGroup = null;
            cancelFile = null;
        }

        /** A run of the app: nothing went in it yet; it ends as its chunk packet number {@code stop} goes. */
        static void run(final int stop)
        {
            WENT.clear();
            CHUNKS.set(0);
            stopAt = stop;
        }

        /** The person cancels the file as its chunk {@code chunk} goes. */
        static void cancelAt(final GroupMessage m, final int chunk)
        {
            cancelGroup = m.group_identifier;
            cancelFile = m.msg_id_hash;
            cancelAt = chunk;
        }

        private static boolean in(final long group_number)
        {
            return chatId != null && group_number == NUMBER;
        }

        @Implementation
        protected static long tox_group_by_chat_id(final ByteBuffer chat_id_buffer)
        {
            final byte[] id = new byte[chat_id_buffer.remaining()];
            chat_id_buffer.duplicate().get(id);
            final StringBuilder hex = new StringBuilder();
            for (final byte b : id)
            {
                hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return (chatId != null && chatId.equalsIgnoreCase(hex.toString())) ? NUMBER : -1L;
        }

        @Implementation
        protected static int tox_group_get_chat_id(final long group_number, final ByteBuffer chat_id_buffer)
        {
            if (!in(group_number))
            {
                return -1;
            }
            chat_id_buffer.put(HelperGeneric.hex_to_bytes(chatId));
            chat_id_buffer.rewind();
            return 0;
        }

        @Implementation
        protected static long tox_group_peer_count(final long group_number)
        {
            return in(group_number) ? 2L : 0L;
        }

        @Implementation
        protected static long[] tox_group_get_peerlist(final long group_number)
        {
            return in(group_number) ? new long[]{SELF, MEMBER} : null;
        }

        @Implementation
        protected static long tox_group_self_get_peer_id(final long group_number)
        {
            return in(group_number) ? SELF : -1L;
        }

        @Implementation
        protected static String tox_group_peer_get_public_key(final long group_number, final long peer_id)
        {
            return (in(group_number) && peer_id == MEMBER) ? MEMBER_KEY : null;
        }

        @Implementation
        protected static int tox_group_peer_get_connection_status(final long group_number, final long peer_id)
        {
            return (in(group_number) && (peer_id == SELF || peer_id == MEMBER))
                   ? ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value
                   : ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
        }

        @Implementation
        protected static int tox_group_is_connected(final long group_number)
        {
            final int connected = TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
            return in(group_number) ? connected : -1;
        }

        @Implementation
        protected static int tox_group_send_custom_private_packet(final long group_number, final long peer_id,
                                                                  final int lossless, final byte[] data,
                                                                  final int data_length)
        {
            if (!in(group_number) || peer_id != MEMBER)
            {
                return -1;
            }
            if (data_length > 7 && data[7] == NgcGroupFileTransfer.PKT_FILE_BEGIN)
            {
                WENT.add(BEGIN);
            }
            else if (data_length > NgcGroupFileTransfer.FILE_CHUNK_HEADER
                     && data[7] == NgcGroupFileTransfer.PKT_FILE_CHUNK)
            {
                final int chunk = ByteBuffer.wrap(data, 40, 4).getInt();
                WENT.add(chunk);
                if (chunk == cancelAt)
                {
                    HelperGroup.cancel_ngc_file_send_by_user(cancelGroup, cancelFile);
                }
                if (CHUNKS.incrementAndGet() == stopAt)
                {
                    // The app ends here: its send goes no further than this packet.
                    Thread.currentThread().interrupt();
                }
            }
            return 1;
        }

        @Implementation
        protected static int tox_group_send_custom_packet(final long group_number, final int lossless,
                                                          final byte[] data, final int data_length)
        {
            return in(group_number) ? 1 : -1;
        }
    }
}
