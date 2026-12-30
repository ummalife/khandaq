package com.zoffcc.applications.trifa;

import android.content.Context;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.trifa.GroupFileStopToldTest.Tox;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.GroupFileStopToldTest.assertStopsTo;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.beginOf;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.msgIdOf;
import static com.zoffcc.applications.trifa.GroupFileStopToldTest.stopOf;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 2 and 5): a member's group file of more than one chunk that waits here
 * for a tap answers its BEGIN with a STOP to the member that sent it, to that member alone, once in
 * NgcFileStops.ANSWER_GAP_MS for the file and the member, so that its chunks stop coming here: under Never, under
 * Wi-Fi only off Wi-Fi, a file over 200 MiB not tapped, every file of another member in Khandaq Community, a row of
 * the history that waits for a tap. The file is not stopped here, and a tap takes it as before. A file of one chunk,
 * a file that comes by itself and the files of a member hidden here tell nothing; Cancel tells as before.
 *
 * <p>Against the stand-in toxcore of GroupFileStopToldTest: a group of us and two members, A and B. The first BEGIN of
 * a file names its row, and the BEGIN of a file taken goes on to the assembly of its bytes: each names the file in the
 * app's file store, whose library is not loaded on the JVM, and ends there (an UnsatisfiedLinkError, after it a
 * NoClassDefFoundError; its place says which way the BEGIN went). A row made here names no file, for that reason.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {Tox.class})
public class GroupFileWaitsToldTest
{
    /** Files of version 1: one in 28 chunks, one of a single chunk, and a voice note of 2 MB. */
    private static final long SIZE = 1_000_000L;
    private static final long ONE_CHUNK = 20_000L;
    private static final long VOICE = 2_000_000L;
    /** A file over 200 MiB, of version 2. */
    private static final long LARGE = 300_000_000L;
    /** The send states live as long as the JVM, per group and file: each test has a group and files of its own. */
    private static final AtomicInteger IDS = new AtomicInteger();

    /** Where a BEGIN went here. */
    private enum Way
    {
        /** It named the row of its file, which waits for a tap: a file with no row here yet. */
        ROW,
        /** It went on to the assembly of the bytes of its file: the file is taken. */
        ASSEMBLY,
        /** Nowhere new: the row of its file stays as it was. */
        NONE
    }

    private String group;
    private final List<GroupMessage> files = new ArrayList<>();
    private int appSelfConnection;
    private boolean appInternet;
    private int appDownloadMode;
    private Context appContext;

    @Before
    public void setUp()
    {
        TrifaToxService.orma = new InMemoryOrma();
        appSelfConnection = TRIFAGlobals.global_self_connection_status;
        appInternet = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        appDownloadMode = MainActivity.PREF__attachment_download_mode;
        appContext = MainActivity.context_s;
        TRIFAGlobals.global_self_connection_status = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        MainActivity.PREF__attachment_download_mode = 2;
        group = String.format(Locale.ROOT, "%064x", 0x7A175L * 1000L + IDS.incrementAndGet());
        Tox.reset(group);
    }

    @After
    public void tearDown() throws Exception
    {
        for (final GroupMessage m : files)
        {
            HelperGroup.disarm_ngc_incoming_file_timeout(m.group_identifier, m.msg_id_hash);
            assemblies().remove(Tox.NUMBER + ":" + m.msg_id_hash.toUpperCase(Locale.ROOT));
            nacks().forget(m.group_identifier.toLowerCase(Locale.ROOT) + ":" + m.msg_id_hash.toLowerCase(Locale.ROOT));
            HelperGroup.clear_ngc_incoming_stopped(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_manual_download_requested(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_waits_for_tap(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_failed(m.group_identifier, m.msg_id_hash);
            HelperGroup.clear_ngc_file_transfer_progress(m.group_identifier, m.msg_id_hash);
        }
        MainActivity.context_s = appContext;
        MainActivity.PREF__attachment_download_mode = appDownloadMode;
        TRIFAGlobals.global_self_connection_status = appSelfConnection;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = appInternet;
        TrifaToxService.orma = null;
        Tox.reset(null);
    }

    // ---- a file that waits for a tap tells the member whose BEGIN it is ----

    @Test
    public void under_never_a_file_that_waits_for_a_tap_tells_its_sender_alone_with_a_stop() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        final GroupMessage theirs = offered("notes.zip", SIZE);
        assertEquals(Way.ROW, beginFrom(Tox.A, beginOf(theirs)));
        // To A alone, in the version of its file; B, in the group too, hears nothing.
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    @Test
    public void under_wifi_only_off_wifi_it_tells_its_sender_too() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 1;
        // No network is known here: off Wi-Fi.
        MainActivity.context_s = null;
        final GroupMessage theirs = offered("notes.zip", SIZE);
        assertEquals(Way.ROW, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    @Test
    public void a_file_over_200_mib_not_tapped_tells_its_sender_in_version_2() throws Exception
    {
        final GroupMessage theirs = offered("lecture.mp4", LARGE);
        assertEquals(Way.ROW, beginFrom(Tox.A, beginOfV2(theirs)));
        assertStopsTo(theirs, (byte) 0x02, Tox.A);
    }

    @Test
    public void in_khandaq_community_a_file_of_another_member_tells_its_sender_under_always() throws Exception
    {
        group = KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
        Tox.reset(group);
        final GroupMessage theirs = offered("notes.zip", SIZE);
        assertEquals(Way.ROW, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
    }

    @Test
    public void its_begin_that_comes_again_is_answered_once_in_the_gap_and_again_after_it() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        // Its sender sends it again (once back, or after a restart): its row is here and waits.
        final GroupMessage theirs = row("notes.zip", SIZE, false);
        final byte[] begin = beginOf(theirs);
        assertEquals(Way.NONE, beginFrom(Tox.A, begin));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertEquals(Way.NONE, beginFrom(Tox.A, begin));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        gapGoesBy(theirs);
        assertEquals(Way.NONE, beginFrom(Tox.A, begin));
        assertStopsTo(theirs, (byte) 0x01, Tox.A, Tox.A);
    }

    @Test
    public void a_row_of_the_history_that_waits_for_a_tap_tells_the_member_whose_begin_it_is() throws Exception
    {
        // Under Always: the row of the history waits for a tap whatever the downloads setting says (GRP-28).
        final GroupMessage theirs = row("lecture.mp4", SIZE, true);
        HelperGroup.mark_ngc_waits_for_tap(group, theirs.msg_id_hash);
        assertEquals(Way.NONE, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01, Tox.A);
        assertFalse("it does not wait for a tap", HelperGroup.ngc_incoming_download_allowed(theirs));
    }

    // ---- what tells nothing, and what a tap and Cancel still do ----

    @Test
    public void a_file_that_comes_by_itself_goes_on_to_its_assembly_and_tells_nothing() throws Exception
    {
        final GroupMessage theirs = offered("notes.zip", SIZE);
        assertEquals(Way.ASSEMBLY, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01);
    }

    @Test
    public void a_file_of_one_chunk_that_waits_tells_nothing() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        final GroupMessage theirs = offered("notes.txt", ONE_CHUNK);
        assertEquals(Way.ROW, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01);
    }

    @Test
    public void a_voice_note_comes_by_itself_under_never_and_tells_nothing() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        final GroupMessage theirs = offered("note.file.m4a", VOICE);
        assertEquals(Way.ASSEMBLY, beginFrom(Tox.A, beginOf(theirs)));
        assertStopsTo(theirs, (byte) 0x01);
    }

    @Test
    public void a_file_told_is_not_stopped_here_and_a_tap_takes_it_with_its_next_begin() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        final GroupMessage theirs = row("notes.zip", SIZE, false);
        final byte[] begin = beginOf(theirs);
        assertEquals(Way.NONE, beginFrom(Tox.A, begin));
        final int told = Tox.SENT.size();
        assertFalse("it is stopped", HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertFalse("it is said failed", HelperGroup.is_ngc_file_transfer_failed(group, theirs.msg_id_hash));
        assertFalse("it does not wait for a tap", HelperGroup.ngc_incoming_download_allowed(theirs));

        // A tap: the BEGIN that answers its REQUEST is taken, and nothing more goes to the sender.
        HelperGroup.mark_ngc_manual_download_requested(group, theirs.msg_id_hash);
        assertTrue("the tap does not take it", HelperGroup.ngc_incoming_download_allowed(theirs));
        gapGoesBy(theirs);
        assertEquals(Way.ASSEMBLY, beginFrom(Tox.A, begin));
        assertEquals("told again", told, Tox.SENT.size());
    }

    @Test
    public void cancel_of_a_file_told_tells_its_sender_as_before_and_stops_it() throws Exception
    {
        MainActivity.PREF__attachment_download_mode = 0;
        final GroupMessage theirs = row("notes.zip", SIZE, false);
        assertEquals(Way.NONE, beginFrom(Tox.A, beginOf(theirs)));
        final int before = Tox.SENT.size();
        HelperGroup.stop_ngc_incoming_file(theirs);
        assertEquals("Cancel tells", before + 1, Tox.SENT.size());
        final Tox.Sent last = Tox.SENT.get(before);
        assertEquals(Tox.A, last.peer);
        assertArrayEquals(stopOf(theirs, (byte) 0x01), last.data);
        assertTrue(HelperGroup.is_ngc_incoming_stopped(group, theirs.msg_id_hash));
        assertTrue(HelperGroup.is_ngc_file_transfer_failed(group, theirs.msg_id_hash));
    }

    @Test
    public void a_member_hidden_here_hears_nothing_of_its_files_that_wait() throws Exception
    {
        // Under Always: a STOP of each of its files, when other members hear none, would tell it that it is hidden.
        final String[] stored = {null};
        GroupHiddenMembers.useStoreForTest(new GroupHiddenMembers.Store()
        {
            @Override
            public String read()
            {
                return stored[0];
            }

            @Override
            public void write(final String value)
            {
                stored[0] = value;
            }
        });
        try
        {
            assertTrue(GroupHiddenMembers.setHidden(group, Tox.A_KEY, true));
            final GroupMessage theirs = offered("notes.zip", SIZE);
            assertEquals(Way.ROW, beginFrom(Tox.A, beginOf(theirs)));
            assertStopsTo(theirs, (byte) 0x01);
        }
        finally
        {
            GroupHiddenMembers.useStoreForTest(null);
        }
    }

    // ---- helpers ----

    /** A file of member A of {@code size} bytes under {@code name} that comes to the group: no row of it here yet. */
    private GroupMessage offered(final String name, final long size)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = group;
        m.msg_id_hash = String.format(Locale.ROOT, "%064X", 0x7A175L * 1_000_000L + IDS.incrementAndGet());
        m.direction = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.tox_group_peer_pubkey = Tox.A_KEY;
        m.file_name = name;
        m.text = name;
        m.filesize = size;
        m.sent_timestamp = System.currentTimeMillis() - 60_000L;
        m.rcvd_timestamp = m.sent_timestamp + 500L;
        files.add(m);
        return m;
    }

    /**
     * The row here of such a file, which waits; {@code ofTheHistory}: one that a way of history brought. On a phone the
     * row names its file in the app's file store, whose library is not in these tests: here it names none.
     */
    private GroupMessage row(final String name, final long size, final boolean ofTheHistory)
    {
        final GroupMessage m = offered(name, size);
        m.was_synced = ofTheHistory;
        m.filename_fullpath = "";
        m.id = TrifaToxService.orma.insertIntoGroupMessage(m);
        return m;
    }

    /** The BEGIN of version 2 of a file over 200 MiB, as its sender sends it (docs/LARGE-FILES.md section 3). */
    private static byte[] beginOfV2(final GroupMessage m)
    {
        final byte[] sha256 = new byte[32];
        Arrays.fill(sha256, (byte) 0x5A);
        return LargeFileRules.beginV2(msgIdOf(m), m.file_name, m.filesize, sha256,
                                      Arrays.copyOfRange(msgIdOf(m), 24, 32), 0);
    }

    /**
     * Member {@code peer} sends the BEGIN: the way it went here. The BEGIN of a file with no row names its row, and the
     * BEGIN of a file taken goes on to the assembly of its bytes: each names the file in the app's file store, whose
     * library is not loaded on the JVM (an UnsatisfiedLinkError, and a NoClassDefFoundError of the class it left
     * unloaded after it), the one in handleIncomingBegin and the other in createAssembly. Any other end is a failure.
     */
    private static Way beginFrom(final long peer, final byte[] begin)
    {
        try
        {
            NgcGroupFileTransfer.handleIncomingBegin(Tox.NUMBER, peer, begin, begin.length);
            return Way.NONE;
        }
        catch (UnsatisfiedLinkError | NoClassDefFoundError store)
        {
            final StackTraceElement[] at = store.getStackTrace();
            for (int i = 1; i < at.length; i++)
            {
                if (!NgcGroupFileTransfer.class.getName().equals(at[i].getClassName()))
                {
                    continue;
                }
                final boolean names = HelperFiletransfer.class.getName().equals(at[i - 1].getClassName())
                                      && "get_incoming_filetransfer_local_filename".equals(at[i - 1].getMethodName());
                if (names && "handleIncomingBegin".equals(at[i].getMethodName()))
                {
                    return Way.ROW;
                }
                if (names && "createAssembly".equals(at[i].getMethodName()))
                {
                    return Way.ASSEMBLY;
                }
                break;
            }
            throw store;
        }
    }

    /**
     * NgcFileStops.ANSWER_GAP_MS goes by for the answers to the BEGINs of the file, and for nothing else: the times of
     * them kept here are moved back by that gap, under the lock they are kept under.
     */
    private static void gapGoesBy(final GroupMessage m) throws Exception
    {
        final Object stops = field(NgcGroupFileTransfer.class, "STOPS");
        final Field kept = NgcFileStops.class.getDeclaredField("answers");
        kept.setAccessible(true);
        @SuppressWarnings("unchecked")
        final Map<String, Long> answers = (Map<String, Long>) kept.get(stops);
        final String file = m.group_identifier.toLowerCase(Locale.ROOT) + ":" + m.msg_id_hash.toLowerCase(Locale.ROOT)
                            + "|";
        synchronized (stops)
        {
            for (final Map.Entry<String, Long> answer : answers.entrySet())
            {
                if (answer.getKey().startsWith(file))
                {
                    answer.setValue(answer.getValue() - NgcFileStops.ANSWER_GAP_MS);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, NgcGroupFileTransfer.IncomingAssembly> assemblies() throws Exception
    {
        return (Map<String, NgcGroupFileTransfer.IncomingAssembly>) field(NgcGroupFileTransfer.class, "assemblies");
    }

    private static NgcFileNackBudget nacks() throws Exception
    {
        return (NgcFileNackBudget) field(NgcGroupFileTransfer.class, "NACKS");
    }

    private static Object field(final Class<?> owner, final String name) throws Exception
    {
        final Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
