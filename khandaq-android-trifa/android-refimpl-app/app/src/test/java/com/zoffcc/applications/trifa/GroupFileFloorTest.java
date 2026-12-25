package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.1): a file of ours to a group is dated as a text of one message, at
 * its t by the floor of the group (GroupWholeSend.datedFile), so it stands among no messages of a text. The rows of
 * its caption are at t + 1 + j, and the next text or file of ours is 2 ms past the last of them: at least 1 ms, as
 * 7.1 says, and never the 1 ms after it at which a row of ours would be taken for one more row of the caption (7.6
 * rule 2). Each file of a batch keeps that room (GroupWholeSend.filesWithCaption), the caption going with the last
 * file written, so a text sent while the files copy stands after the caption too. GroupWholeSendToxTest sends the
 * same through the senders of the app.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupFileFloorTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The floors are per group: every case has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();
    private static final long T = 1_766_600_000_000L;

    @After
    public void tearDown()
    {
        GroupWholeSend.useClockForTest(null);
    }

    /** As before: a text of ours keeps 16 ms for each of its messages, its group's floor in any case of letters. */
    @Test
    public void a_text_of_ours_keeps_its_16_ms_for_each_message()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        assertEquals(T, GroupWholeSend.dated(group, 3));
        assertEquals(T + 48L, GroupWholeSend.dated(group, 1));
        assertEquals(T + 64L, GroupWholeSend.dated(group, 2));
        assertEquals(T + 96L, GroupWholeSend.dated(group.toUpperCase(Locale.ROOT), 1));
    }

    /**
     * A file of ours sent in the millisecond of a text of three messages stands after all three, and keeps 16 ms, as a
     * text of one message; past the floor it is dated now.
     */
    @Test
    public void a_file_of_ours_is_dated_as_a_text_of_one_message()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        assertEquals(T, GroupWholeSend.dated(group, 3));
        assertEquals(T + 48L, datedFile(group));
        assertEquals(T + 64L, GroupWholeSend.dated(group, 1));
        GroupWholeSend.useClockForTest(() -> T + 10_000L);
        assertEquals(T + 10_000L, datedFile(group));
        assertEquals(T + 10_016L, datedFile(group));
    }

    /**
     * The rows of a caption stand at t + 1 + j after its file (MediaSendPreviewHelper.captionFirstTimestamp); the next
     * text is 16 ms past the file, and 2 ms past the last row of a caption of 15 rows or more.
     */
    @Test
    public void the_next_row_after_a_file_and_its_caption_is_2_ms_past_its_last_row()
    {
        for (final int rows : new int[]{1, 2, 13, 14, 15, 16, 21, 100})
        {
            final String group = group();
            GroupWholeSend.useClockForTest(() -> T);
            final long file = datedFile(group, rows);
            assertEquals(rows + " rows", T, file);
            final long last = MediaSendPreviewHelper.captionFirstTimestamp(file, T) + rows - 1L;
            final long next = GroupWholeSend.dated(group, 1);
            assertEquals(rows + " rows", Math.max(file + GroupWholeSend.MESSAGE_MS, last + 2L), next);
        }
    }

    /** Each file of a batch keeps the room of its caption: whichever is written last, the caption goes with it. */
    @Test
    public void every_file_of_a_batch_keeps_room_for_its_caption()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        final long[] files = new long[3];
        filesWithCaption(21, () -> {
            for (int i = 0; i < files.length; i++)
            {
                files[i] = datedFile(group);
            }
        });
        assertEquals(T, files[0]);
        assertEquals(T + 23L, files[1]);
        assertEquals(T + 46L, files[2]);
        assertEquals(T + 69L, GroupWholeSend.dated(group, 1));
    }

    /**
     * The field dates a text on its own thread: one sent as the last file of a batch copies, before the rows of its
     * caption are written, stands 2 ms past the last of them.
     */
    @Test
    public void a_text_sent_while_the_last_file_copies_stands_after_its_caption()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        final int rows = 30;
        final long[] file = new long[1];
        final long[] text = new long[1];
        final ExecutorService field = Executors.newSingleThreadExecutor();
        try
        {
            filesWithCaption(rows, () -> {
                file[0] = datedFile(group);
                text[0] = on(field, () -> GroupWholeSend.dated(group, 1));
            });
        }
        finally
        {
            field.shutdownNow();
        }
        assertEquals(T, file[0]);
        final long last = MediaSendPreviewHelper.captionFirstTimestamp(file[0], T) + rows - 1L;
        assertEquals(last + 2L, text[0]);
    }

    /** The room is the batch's thread's: a file of ours written on another thread meanwhile keeps 16 ms. */
    @Test
    public void the_room_of_a_caption_is_its_batchs_thread_alone()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        final long[] seen = new long[2];
        final ExecutorService voice = Executors.newSingleThreadExecutor();
        try
        {
            filesWithCaption(40, () -> {
                seen[0] = datedFile(group);
                seen[1] = on(voice, () -> datedFile(group));
            });
        }
        finally
        {
            voice.shutdownNow();
        }
        assertEquals(T, seen[0]);
        assertEquals(T + 42L, seen[1]);
        assertEquals(T + 58L, GroupWholeSend.dated(group, 1));
    }

    /** The room ends with its batch, one that threw too; a batch within a batch gives the outer one its own back. */
    @Test
    public void the_room_of_a_caption_ends_with_its_batch()
    {
        final String group = group();
        GroupWholeSend.useClockForTest(() -> T);
        filesWithCaption(40, () -> assertEquals(T, datedFile(group)));
        assertEquals(T + 42L, datedFile(group));
        assertEquals(T + 58L, GroupWholeSend.dated(group, 1));
        try
        {
            filesWithCaption(40, () -> {
                throw new IllegalStateException("the copy failed");
            });
            fail("the batch threw");
        }
        catch (IllegalStateException expected)
        {
            assertEquals("the copy failed", expected.getMessage());
        }
        assertEquals(T + 74L, datedFile(group));
        assertEquals(T + 90L, GroupWholeSend.dated(group, 1));
        filesWithCaption(20, () -> {
            assertEquals(T + 106L, datedFile(group));
            filesWithCaption(0, () -> assertEquals(T + 128L, datedFile(group)));
            assertEquals(T + 144L, datedFile(group));
        });
        assertEquals(T + 166L, GroupWholeSend.dated(group, 1));
    }

    /**
     * The rows a batch keeps room for are those its caption is cut in, one message of the group each, as
     * writeWaitingGroupCaption and sendGroupCaption cut it (AirGroupModel.textParts); none for no caption.
     */
    @Test
    public void the_rows_a_batch_keeps_room_for_are_those_its_caption_is_cut_in()
    {
        final String ascii = GroupWholeSendTest.repeat("a", AirGroupModel.COMPOSE_LIMIT_BYTES);
        final String cyrillic = GroupWholeSendTest.repeat(
                "\u0423\u0440\u043e\u043a \u0432 \u043f\u044f\u0442\u044c? ", 1200);
        final String moons = GroupWholeSendTest.repeat("\uD83C\uDF19 ", 3000);
        for (final String caption : new String[]{"With its photo", "  With its photo \n", ascii, ascii + "b", cyrillic,
                                                 moons})
        {
            final String trimmed = caption.trim();
            assertEquals(caption.length() + " chars", AirGroupModel.textParts(trimmed, trimmed).size(),
                         groupCaptionRows(caption));
        }
        assertEquals(1, groupCaptionRows("With its photo"));
        assertTrue(groupCaptionRows(cyrillic) > GroupWholeSend.MESSAGE_MS);
        assertEquals(0, groupCaptionRows(null));
        assertEquals(0, groupCaptionRows(" \n "));
    }

    /**
     * add_outgoing_file dates the row of a file of ours by the floor of its group, both its times, before the row is
     * written and its copy made; the packets that start the file say that time in created (GRP-24).
     */
    @Test
    public void the_row_of_a_file_of_ours_is_dated_by_the_floor_of_its_group()
    {
        final String row = bare(body(read(JAVA + "GroupMessageListActivity.java"),
                                     "static GroupOutgoingFileHandle add_outgoing_file(Context c, String groupid, "
                                     + "String filepath, String filename, Uri uri, long file_size_manual, "
                                     + "boolean real_file_path, boolean update_message_view, "
                                     + "boolean use_file_size_manual, final boolean startTransferImmediately,"));
        assertInOrder(row, "m.sent_timestamp=GroupWholeSend.datedFile(groupid);m.rcvd_timestamp=m.sent_timestamp;",
                      "finallongrow_id=insert_into_group_message_db(m,true);", "GroupOutgoingCopy.copy(");
        assertFalse(row.contains("System.currentTimeMillis()"));
        assertTrue(bare(read(JAVA + "HelperGroup.java")).contains(
                "data_buf.putInt((int)LargeFileRules.createdOf(g.sent_timestamp));"));
        assertTrue(bare(read(JAVA + "NgcGroupFileTransfer.java")).contains(
                "LargeFileRules.createdOf(g.sent_timestamp)"));
    }

    /**
     * stageGroupBatch writes the files of a batch in the room of its caption, the one writeWaitingGroupCaption then
     * writes after the last of them.
     */
    @Test
    public void the_files_of_a_batch_are_written_with_room_for_its_caption()
    {
        final String stage = bare(body(read(JAVA + "OutgoingAttachmentQueue.java"),
                                       "private static void stageGroupBatch("));
        assertInOrder(stage,
                      // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2): its rows with the block of the
                      // topic of the batch, as its caption is written (ForumTopicFilesTest).
                      "finalintcaptionRows=MediaSendPreviewHelper.groupCaptionRows(caption,"
                      + "(reply==null)?null:reply.topic);GroupWholeSend.filesWithCaption(captionRows,()->{"
                      + "for(intindex=0;index<uris.size();index++){",
                      "MediaAlbumSend.writing(MediaAlbumSend.item(album,index),()->GroupMessageListActivity"
                      + ".add_attachment_from_uri(appContext,uri,groupId,activityPeer,false,reply));",
                      "handles.add(handle);}});", "if(handles.isEmpty()){",
                      "MediaSendPreviewHelper.writeWaitingGroupCaption(last.groupId,caption,fileSentTimestamp("
                      + "last.groupId,last.msgIdHash),ForumTopicRules.fileTopic(last.msgIdHash,true));");
        assertEquals(stage.indexOf("GroupWholeSend.filesWithCaption("),
                     stage.lastIndexOf("GroupWholeSend.filesWithCaption("));
    }

    // ---- the new code, by reflection: these tests were written before it ----

    /** GroupWholeSend.datedFile: the t of a file of ours to the group, its row written now. */
    static long datedFile(final String groupId)
    {
        return (long) call(GroupWholeSend.class, "datedFile", new Class<?>[]{String.class}, groupId);
    }

    /** The t of a file of ours written alone in a batch whose caption has captionRows rows. */
    static long datedFile(final String groupId, final int captionRows)
    {
        final long[] t = new long[1];
        filesWithCaption(captionRows, () -> t[0] = datedFile(groupId));
        return t[0];
    }

    /** GroupWholeSend.filesWithCaption: runs write, the files of a batch, in the room of its caption. */
    static void filesWithCaption(final int captionRows, final Runnable write)
    {
        call(GroupWholeSend.class, "filesWithCaption", new Class<?>[]{int.class, Runnable.class}, captionRows, write);
    }

    /**
     * MediaSendPreviewHelper.groupCaptionRows: the rows a caption of a group's batch is written in, of a batch of
     * General (GRP-16: ForumTopicFilesTest, of a topic).
     */
    static int groupCaptionRows(final String caption)
    {
        return (int) call(MediaSendPreviewHelper.class, "groupCaptionRows", new Class<?>[]{String.class, String.class},
                          caption, null);
    }

    private static Object call(final Class<?> of, final String name, final Class<?>[] types, final Object... args)
    {
        final Method method;
        try
        {
            method = of.getDeclaredMethod(name, types);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no " + of.getSimpleName() + "." + name + " (docs/LONG-TEXTS.md 7.1)");
        }
        method.setAccessible(true);
        try
        {
            return method.invoke(null, args);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    /** What call gives on thread, within 10 s. */
    private static long on(final ExecutorService thread, final Callable<Long> call)
    {
        try
        {
            return thread.submit(call).get(10, TimeUnit.SECONDS);
        }
        catch (Exception e)
        {
            throw new AssertionError(e);
        }
    }

    private static String group()
    {
        return String.format(Locale.ROOT, "%064x", 0x7e5e000000L + GROUPS.incrementAndGet());
    }
}
