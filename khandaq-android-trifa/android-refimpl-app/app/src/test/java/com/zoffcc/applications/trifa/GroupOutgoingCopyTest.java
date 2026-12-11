package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 14): a video of 150 MB sent to a group showed nothing in the chat for tens of seconds: its row was
 * written only once the picked file had been copied for sending. Now the row stands from Send on and shows the copy
 * with its bar and a Cancel, as a file to a person does since 0.2.56 (GroupOutgoingCopy).
 */
public class GroupOutgoingCopyTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    @Test
    public void the_mark_of_a_copy_names_its_row()
    {
        assertEquals(42L, GroupOutgoingCopy.rowIdOf(GroupOutgoingCopy.PREPARING_PREFIX + "42"));
        assertEquals(-1L, GroupOutgoingCopy.rowIdOf(GroupOutgoingCopy.PREPARING_PREFIX + "0"));
        assertEquals(-1L, GroupOutgoingCopy.rowIdOf(GroupOutgoingCopy.PREPARING_PREFIX + "x"));
        assertEquals(-1L, GroupOutgoingCopy.rowIdOf(GroupOutgoingCopy.PREPARING_PREFIX));
        assertEquals(-1L, GroupOutgoingCopy.rowIdOf("kqngcsend_42"));
        assertEquals(-1L, GroupOutgoingCopy.rowIdOf(null));
    }

    @Test
    public void a_file_over_the_cap_is_read_to_its_end_for_the_size_its_refusal_says() throws Exception
    {
        final int chunk = OutgoingFilePreparation.CHUNK_BYTES;
        final byte[] bytes = new byte[3 * chunk + 17];
        final File dir = Files.createTempDirectory("kq-group-copy").toFile();
        final File copy = new File(dir, "video.mp4");
        assertTrue(copy.createNewFile());
        try
        {
            final OutgoingFilePreparation.Registry registry = new OutgoingFilePreparation.Registry();
            final OutgoingFilePreparation.Job job = registry.begin(1L, 0L);
            final GroupOutgoingCopy.CountingInput in = GroupOutgoingCopy.CountingInput.of(
                    new ByteArrayInputStream(bytes));
            // The provider gave no size; the cap is one step here.
            final OutgoingFilePreparation.Result result = OutgoingFilePreparation.copy(
                    in, OutgoingFilePreparation.partFileFor(copy, 1L), copy, chunk, job, null);
            assertEquals(OutgoingFilePreparation.Outcome.FAILED, result.outcome);
            assertTrue(in.count > chunk);
            assertEquals(bytes.length, in.sizeToEnd(job));
            assertFalse(OutgoingFilePreparation.partFileFor(copy, 1L).exists());

            // Cancelled meanwhile: no size, and no refusal.
            final OutgoingFilePreparation.Job cancelled = registry.begin(2L, 0L);
            assertTrue(registry.cancel(2L));
            assertEquals(-1L, GroupOutgoingCopy.CountingInput.of(new ByteArrayInputStream(bytes)).sizeToEnd(cancelled));
        }
        finally
        {
            assertTrue(copy.delete());
            assertTrue(dir.delete());
        }
        // A provider that gives no stream.
        assertNull(GroupOutgoingCopy.CountingInput.of(null));
    }

    @Test
    public void an_empty_file_is_told_from_one_that_could_not_be_read() throws Exception
    {
        final File dir = Files.createTempDirectory("kq-copy-empty").toFile();
        final File copy = new File(dir, "notes.txt");
        assertTrue(copy.createNewFile());
        try
        {
            final OutgoingFilePreparation.Registry registry = new OutgoingFilePreparation.Registry();
            // Its stream ends at once: an empty file.
            final GroupOutgoingCopy.CountingInput empty = GroupOutgoingCopy.CountingInput.of(
                    new ByteArrayInputStream(new byte[0]));
            assertEquals(OutgoingFilePreparation.Outcome.FAILED, OutgoingFilePreparation.copy(
                    empty, OutgoingFilePreparation.partFileFor(copy, 3L), copy, 1000L, registry.begin(3L, 0L),
                    null).outcome);
            assertTrue(empty.ended);
            assertEquals(0L, empty.count);

            // Its stream fails before a byte: not empty, it could not be read.
            final GroupOutgoingCopy.CountingInput broken = GroupOutgoingCopy.CountingInput.of(new InputStream()
            {
                @Override
                public int read() throws IOException
                {
                    throw new IOException("EIO");
                }
            });
            assertEquals(OutgoingFilePreparation.Outcome.FAILED, OutgoingFilePreparation.copy(
                    broken, OutgoingFilePreparation.partFileFor(copy, 4L), copy, 1000L, registry.begin(4L, 0L),
                    null).outcome);
            assertFalse(broken.ended);
            assertEquals(0L, broken.count);
        }
        finally
        {
            assertTrue(copy.delete());
            assertTrue(dir.delete());
        }
    }

    @Test
    public void the_row_of_a_group_file_is_written_before_its_copy()
    {
        final String send = body(read(JAVA + "GroupMessageListActivity.java"),
                                 "static GroupOutgoingFileHandle add_outgoing_file(Context c, String groupid, String filepath, String filename, Uri uri, long file_size_manual, boolean real_file_path, boolean update_message_view, boolean use_file_size_manual, final boolean startTransferImmediately,");
        final int row = send.indexOf("insert_into_group_message_db(m, true)");
        // KHANDAQ (MED-25): with what makes a photo or a video media of the whole copy (OutgoingMedia.finish).
        final int copy = send.indexOf("GroupOutgoingCopy.copy(m, filepath, filename, copy, size_at_send,");
        final int start = send.indexOf("send_group_file(m)");
        assertTrue(send, row > 0 && copy > row && start > copy);
        // The copy made before the row is gone from the send.
        assertFalse(send, send.contains("copy_outgoing_file_to_sdcard_dir("));
        // A copy that did not end takes its row away again; the send of it never starts.
        final int drop = send.indexOf("GroupOutgoingCopy.drop(m, copy.getAbsolutePath())");
        assertTrue(send, drop > copy && drop < start);

        // Copied up to the cap of a group file, its row marked meanwhile.
        final String helper = read(JAVA + "GroupOutgoingCopy.java");
        assertTrue(helper, helper.contains("final long cap = OutgoingFileLimit.capBytes(true);"));
        assertTrue(helper, helper.contains("HelperGeneric.set_g_opts(PREPARING_PREFIX + m.id, \"1\")"));
    }

    @Test
    public void a_row_whose_copy_runs_says_preparing_with_the_bar_of_the_copy_and_a_cancel()
    {
        final String state = body(read(JAVA + "AirFileEntry.java"), "static void applyGroupState(");
        final int job = state.indexOf("GroupOutgoingCopy.ACTIVE.get(m.id)");
        assertTrue(state, job > 0 && state.indexOf("State.PREPARING", job) > job);
        assertTrue(state, state.contains("copy.copiedBytes()"));
        assertTrue(state, state.contains("GroupOutgoingCopy.ACTIVE.cancel(m.id)"));

        // Its phase waits: a going or a failed one would have its send retried (schedule_auto_retry_group_file_send)
        // from a file not there yet.
        final String snapshot = body(read(JAVA + "ChatTransferProgressHelper.java"),
                                     "static Snapshot snapshotFromGroupMessage(");
        final int preparing = snapshot.indexOf("GroupOutgoingCopy.ACTIVE.isRunning(message.id)");
        assertTrue(snapshot, preparing > 0 && preparing < snapshot.indexOf("outgoingGroupPhase("));
        assertTrue(snapshot, snapshot.indexOf("Phase.PENDING", preparing) > preparing);
    }

    @Test
    public void a_copy_stops_with_its_row_and_one_cut_short_goes_at_the_next_start()
    {
        assertTrue(read(JAVA + "MainActivity.java").contains("GroupOutgoingCopy.ACTIVE.cancel(m_to_delete.id);"));
        final String service = read(JAVA + "TrifaToxService.java");
        final int direct = service.indexOf("HelperFiletransfer.discard_unfinished_outgoing_copies();");
        assertTrue(direct > 0 && service.indexOf("GroupOutgoingCopy.discardUnfinished();", direct) > direct);
    }

    /** The body of the method that starts with {@code signature}. */
    private static String body(final String source, final String signature)
    {
        final int start = source.indexOf(signature);
        assertTrue(signature, start > 0);
        final int end = source.indexOf("\n    }\n", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static String read(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
                }
                catch (IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }
}
