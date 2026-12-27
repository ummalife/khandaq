package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 50, MSG-44, docs/LONG-TEXTS.md 7.6 rule 2 and 7.7): a caption that waits for the group, each row of it,
 * changes in place within one message of the group, 1372 bytes with its head as the native layer counts them. It goes
 * with its file in messages of its own and is never a whole (7.1); past one message the queue would cut it into one
 * (GroupWholeSend.partsOf). Its rows are told by their dates (7.1): 1 ms after the row of its file of ours, a photo's
 * or a document's alike, or after the row of the caption before it, gone or waiting, or by the edit opened on its
 * picture. A text of ours dated 1 ms after the last of them is taken for one too, as it is. A Save held a waiting
 * caption to the 4096 units of a text. A row of a whole of ours whose map went is not changed at all (rule 1). The
 * counter under the field counts the bytes of a caption once a read of its own answers, taken while the same edit is
 * open and dropped otherwise.
 *
 * <p>A pass of the group's queue runs all along (its gate is held), so a Save within the limits of its row waits for
 * the pass and ends FAILED here, and nothing goes to the network. Robolectric for the database's rows in memory.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupCaptionEditInPlaceTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String GROUP = "5e1f0c2a9b8d7e6f5a4b3c2d1e0f9a8b7c6d5e4f3a2b1c0d9e8f7a6b5c4d3e2f";
    private static final String US = "0F2652A3B4C5D6E7F8091A2B3C4D5E6F708192A3B4C5D6E7F8091A2B3C4D5E6F";
    private static final String PERSON_A = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855";
    /** The header of a reply, kept by an edit and counted with its words. */
    private static final String HEADER = "[KQ|7|ABCDEF12|1731370000000|Family]\nHello\n[KQ/end]\n";

    private OrmaDatabase ormaBefore;
    private InMemoryOrma db;
    private CoalescingGate gate;
    private String key;
    /** The time of the file the rows here are dated from. */
    private long t;

    @Before
    public void aGroupWeAreInWhosePassRuns() throws Exception
    {
        ormaBefore = TrifaToxService.orma;
        db = new InMemoryOrma();
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.group_active = true;
        group.group_we_left = false;
        db.insertIntoGroupDB(group);
        TrifaToxService.orma = db;
        final Field field = HelperGroup.class.getDeclaredField("pending_group_flush_gate");
        field.setAccessible(true);
        gate = (CoalescingGate) field.get(null);
        key = GROUP.toLowerCase(Locale.ENGLISH);
        gate.abandon(key);
        assertTrue(gate.request(key));
        t = System.currentTimeMillis() - 60_000L;
        ChatReplyPreviewController.clear();
    }

    @After
    public void putItBack()
    {
        ChatReplyPreviewController.clear();
        gate.abandon(key);
        TrifaToxService.orma = ormaBefore;
    }

    // ---- the Save ----

    @Test
    public void the_first_row_of_a_caption_under_a_photo_keeps_one_message_of_the_group()
    {
        file("photo.jpg", t);
        final GroupMessage caption = waiting("Our trip", t + 1L);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(caption, repeat("a", 1373)));
        // Its bytes as the native layer hands them to toxcore: a lone surrogate goes as three.
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(caption, repeat("a", 1370) + "\uD800"));
        // With its head: the header of a reply it keeps is in the message.
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(caption, HEADER + repeat("a", 1340)));
        // Within one message it changes as before: it waits for the pass that runs.
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(caption, repeat("a", 1372)));
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(caption, repeat("\u0443", 686)));
        assertEquals("Our trip", textOf(caption));
        // One message as the queue cuts it, and two past it: a whole.
        assertEquals(1, GroupWholeSend.partsOf(repeat("a", 1372)).size());
        assertEquals(2, GroupWholeSend.partsOf(repeat("a", 1373)).size());
    }

    @Test
    public void every_row_of_a_long_caption_keeps_one_message_of_the_group()
    {
        file("photo.jpg", t);
        waiting("the first message of the caption", t + 1L);
        final GroupMessage second = waiting("the second", t + 2L);
        final GroupMessage third = waiting("the third", t + 3L);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(second, repeat("a", 1373)));
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(third, repeat("a", 1373)));
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(third, repeat("a", 1372)));
    }

    @Test
    public void a_row_that_waits_after_rows_of_its_caption_that_went_keeps_one_message()
    {
        file("photo.jpg", t);
        gone("the first message of the caption", t + 1L, "0A0B0C0D");
        gone("the second", t + 2L, "0A0B0C0E");
        // Toxcore refused it, or the group went away meanwhile.
        final GroupMessage third = waiting("the third", t + 3L);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(third, repeat("a", 1373)));
    }

    @Test
    public void the_caption_of_a_document_keeps_one_message_of_the_group_as_well()
    {
        // The log draws the caption of a file it shows no picture of as a text of its own, edited from its row.
        file("notes.pdf", t);
        final GroupMessage caption = waiting("the notes of the meeting", t + 1L);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(caption, repeat("a", 1373)));
    }

    @Test
    public void a_row_of_a_whole_of_ours_whose_map_went_is_not_changed()
    {
        final GroupMessage first = gone("the first part of a long text", t, "0A0B0C0D");
        db.updateGroupMessage().idEq(first.id).whole_first(first.id).whole_index(1).execute();
        final GroupMessage rest = row("the third part", t + 2L, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        rest.whole_first = first.id;
        rest.whole_index = 3;
        rest.id = db.insertIntoGroupMessage(rest);
        assertEquals(HelperMessageEdit.SaveOutcome.NO_WAY, save(rest, "new words"));
        assertEquals("the third part", textOf(rest));
    }

    @Test
    public void a_text_of_ours_dated_one_ms_after_the_last_row_of_a_caption_is_taken_for_one_as_it_is()
    {
        file("photo.jpg", t);
        waiting("the first message of the caption", t + 1L);
        waiting("the second", t + 2L);
        // A text is dated when it is written, so this one went within that millisecond: taken for a row of the
        // caption (docs/LONG-TEXTS.md 7.6 rule 2), and held to one message.
        final GroupMessage right = waiting("a text right after", t + 3L);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(right, repeat("a", 1373)));
    }

    @Test
    public void a_text_that_is_no_row_of_a_caption_keeps_the_4096_units_of_a_text()
    {
        file("photo.jpg", t);
        waiting("the caption", t + 1L);
        // 2 ms after the last row of the caption.
        final GroupMessage later = waiting("a text", t + 3L);
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(later, repeat("a", 1373)));
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save(later, repeat("a", 4097)));
        // 1 ms after a file of a member.
        theirFile("their.jpg", t + 10L);
        final GroupMessage afterTheirs = waiting("ours", t + 11L);
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(afterTheirs, repeat("a", 1373)));
        // With no file of ours before it.
        final GroupMessage alone = waiting("alone", t + 5_000L);
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save(alone, repeat("a", 1373)));
    }

    /**
     * Opened on its picture, a caption keeps one message whatever its date (one written when its file was not found
     * is dated when it was written); a Save takes that on the main thread, where the edit is, before its thread.
     */
    @Test
    public void an_edit_opened_on_its_picture_keeps_one_message_whatever_its_date() throws Exception
    {
        file("photo.jpg", t);
        final GroupMessage caption = waiting("Our trip", t + 2_000L);
        final Method save = HelperMessageEdit.class.getDeclaredMethod("saveGroupEdit", long.class,
                                                                      GroupMessage.class, String.class,
                                                                      boolean.class);
        save.setAccessible(true);
        assertEquals(HelperMessageEdit.SaveOutcome.TOO_LONG, save.invoke(null, -1L, caption, repeat("a", 1373), true));
        assertEquals(HelperMessageEdit.SaveOutcome.FAILED, save.invoke(null, -1L, caption, repeat("a", 1373), false));
        assertInOrder(bare(body(read(JAVA + "HelperMessageEdit.java"), "static boolean saveGroupEditLater(")),
                      "finalbooleancaption=ChatReplyPreviewController.isCaptionEditActive();",
                      "()->saveGroupEdit(groupNumberOf(edited),edited,newText,caption)");
    }

    // ---- the counter ----

    @Test
    public void the_counter_learns_off_the_main_thread_that_an_edit_is_of_a_row_of_a_caption() throws Exception
    {
        file("notes.pdf", t);
        final GroupMessage caption = waiting("the notes", t + 1L);
        final Later reader = new Later();
        final Later main = new Later();
        final AtomicInteger redraws = new AtomicInteger();
        final OpenEdit edit = new OpenEdit(redraws::incrementAndGet, reader, main);
        ChatReplyPreviewController.startEditGroupMessage(context(), caption);
        // Until its read answers, the counter of a text; one read, off the main thread.
        assertFalse(edit.keepsOneMessage());
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        assertEquals(0, redraws.get());
        assertEquals(1, main.runAll());
        assertEquals(1, redraws.get());
        assertTrue(edit.keepsOneMessage());
        assertEquals("read once", 0, reader.runAll());
        // A text of ours that is no row of a caption keeps the counter of a text.
        final GroupMessage text = waiting("a text", t + 100L);
        ChatReplyPreviewController.startEditGroupMessage(context(), text);
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        assertEquals(1, main.runAll());
        assertEquals(2, redraws.get());
        assertFalse(edit.keepsOneMessage());
        // An edit opened on its picture is one at once, with no read.
        ChatReplyPreviewController.startEditGroupMessage(context(), waiting("late", t + 9_000L), true);
        assertTrue(edit.keepsOneMessage());
        assertEquals(0, reader.runAll());
    }

    @Test
    public void an_answer_for_an_edit_closed_meanwhile_is_dropped() throws Exception
    {
        file("photo.jpg", t);
        final GroupMessage caption = waiting("Our trip", t + 1L);
        final Later reader = new Later();
        final Later main = new Later();
        final AtomicInteger redraws = new AtomicInteger();
        final OpenEdit edit = new OpenEdit(redraws::incrementAndGet, reader, main);
        ChatReplyPreviewController.startEditGroupMessage(context(), caption);
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        // Closed before its answer came to the main thread.
        ChatReplyPreviewController.clear();
        assertEquals(1, main.runAll());
        assertEquals("drawn for an edit that is closed", 0, redraws.get());
        // Opened again: asked again, and taken now.
        ChatReplyPreviewController.startEditGroupMessage(context(), caption);
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        assertEquals(1, main.runAll());
        assertEquals(1, redraws.get());
        assertTrue(edit.keepsOneMessage());
    }

    @Test
    public void an_answer_for_an_edit_another_took_the_place_of_is_dropped() throws Exception
    {
        file("photo.jpg", t);
        final GroupMessage caption = waiting("Our trip", t + 1L);
        final GroupMessage text = waiting("a text", t + 100L);
        final Later reader = new Later();
        final Later main = new Later();
        final AtomicInteger redraws = new AtomicInteger();
        final OpenEdit edit = new OpenEdit(redraws::incrementAndGet, reader, main);
        ChatReplyPreviewController.startEditGroupMessage(context(), caption);
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        // The edit of the text opened before the caption's answer came to the main thread.
        ChatReplyPreviewController.startEditGroupMessage(context(), text);
        assertFalse(edit.keepsOneMessage());
        assertEquals(1, main.runAll());
        assertEquals("drawn for another edit", 0, redraws.get());
        assertFalse("the answer of another edit was taken", edit.keepsOneMessage());
        assertEquals(1, reader.runAll());
        assertEquals(1, main.runAll());
        assertEquals(1, redraws.get());
        assertFalse(edit.keepsOneMessage());
    }

    @Test
    public void the_read_is_its_own_never_one_with_the_reads_of_the_header() throws Exception
    {
        file("photo.jpg", t);
        final GroupMessage caption = waiting("Our trip", t + 1L);
        final Later reader = new Later();
        final Later main = new Later();
        final AtomicInteger headers = new AtomicInteger();
        final AtomicInteger redraws = new AtomicInteger();
        // The header's reads on the same thread: one asked, and one more asked while it waits.
        final CoalescedRead header = new CoalescedRead(whole -> headers.incrementAndGet(), reader);
        header.request(true);
        final OpenEdit edit = new OpenEdit(redraws::incrementAndGet, reader, main);
        ChatReplyPreviewController.startEditGroupMessage(context(), caption);
        assertFalse(edit.keepsOneMessage());
        header.request(false);
        assertEquals("the header's read and the edit's, each its own", 2, reader.runAll());
        assertEquals(2, headers.get());
        assertEquals(1, main.runAll());
        assertTrue(edit.keepsOneMessage());
        // The panel has a read of its own for it.
        assertTrue(bare(read(JAVA + "AirGroupPanel.java")).contains(
                "privatefinalGroupCaptionRows.OfOpenEditcaptionOfEdit=newGroupCaptionRows.OfOpenEdit("
                + "this::updateCounter);"));
    }

    @Test
    public void the_counter_counts_the_bytes_of_a_caption_against_one_message_of_the_group()
    {
        final String counter = bare(body(read(JAVA + "AirGroupPanel.java"), "void updateCounter()"));
        assertInOrder(counter, "if(!body.isEmpty()&&ChatReplyPreviewController.isEditActive()&&editsInPlace()"
                               + "&&captionOfEdit.keepsOneMessage()){",
                      "finalIntegerremaining=AirConversationModel.composeRemaining(AirUtf8Limit.nativeLength("
                      + "ChatReplyPreviewController.editedText(body)),AirGroupModel.COMPOSE_LIMIT_BYTES);",
                      "R.plurals.air_compose_bytes_left,left", "R.plurals.air_compose_bytes_over_edit,-left",
                      "elseif(!body.isEmpty()&&ChatReplyPreviewController.isEditActive()&&editsInPlace()){",
                      "AirConversationModel.textCounter(body,0,true);");
    }

    // ---- rows ----

    private HelperMessageEdit.SaveOutcome save(final GroupMessage edited, final String newText)
    {
        return HelperMessageEdit.saveGroupEdit(-1L, edited, newText);
    }

    private String textOf(final GroupMessage row)
    {
        return db.selectFromGroupMessage().idEq(row.id).toList().get(0).text;
    }

    private static GroupMessage row(final String text, final long sentAt, final String messageIdTox)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.direction = 1;
        m.tox_group_peer_pubkey = US;
        m.message_id_tox = messageIdTox;
        m.msg_id_hash = "";
        m.text = text;
        m.private_message = 0;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sentAt;
        m.rcvd_timestamp = sentAt;
        m.sync_confirmations = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX.equals(messageIdTox) ? 0 : 1;
        return m;
    }

    /** A text of ours that waits for the group. */
    private GroupMessage waiting(final String text, final long sentAt)
    {
        final GroupMessage m = row(text, sentAt, HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX);
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** A text of ours that went, with toxcore's id. */
    private GroupMessage gone(final String text, final long sentAt, final String messageIdTox)
    {
        final GroupMessage m = row(text, sentAt, messageIdTox);
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** The row of a file of ours to the group, as GroupMessageListActivity.add_outgoing_file writes it. */
    private GroupMessage file(final String name, final long sentAt)
    {
        final GroupMessage m = row(null, sentAt, "");
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.msg_id_hash = "aa11bb22cc33dd44ee55ff66aa11bb22cc33dd44ee55ff66aa11bb22cc33dd44";
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    /** The row of a file of a member of the group. */
    private GroupMessage theirFile(final String name, final long sentAt)
    {
        final GroupMessage m = row(null, sentAt, "0A0B0C0F");
        m.direction = 0;
        m.tox_group_peer_pubkey = PERSON_A;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.id = db.insertIntoGroupMessage(m);
        return m;
    }

    private static String repeat(final String s, final int n)
    {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++)
        {
            b.append(s);
        }
        return b.toString();
    }

    private static Context context()
    {
        return ApplicationProvider.getApplicationContext();
    }

    /** GroupCaptionRows.OfOpenEdit, the read of the counter, by its name: the code before this level has none. */
    private static final class OpenEdit
    {
        private final Object it;
        private final Method keeps;

        OpenEdit(final Runnable redraw, final Executor reader, final Executor main) throws Exception
        {
            final Class<?> c = Class.forName("com.zoffcc.applications.trifa.GroupCaptionRows$OfOpenEdit");
            final Constructor<?> make = c.getDeclaredConstructor(Runnable.class, Executor.class, Executor.class);
            make.setAccessible(true);
            it = make.newInstance(redraw, reader, main);
            keeps = c.getDeclaredMethod("keepsOneMessage");
            keeps.setAccessible(true);
        }

        boolean keepsOneMessage() throws Exception
        {
            return (Boolean) keeps.invoke(it);
        }
    }

    /** Runs what it was given when the test says so, on the test's thread. */
    private static final class Later implements Executor
    {
        private final ArrayDeque<Runnable> queue = new ArrayDeque<>();

        @Override
        public synchronized void execute(final Runnable work)
        {
            queue.add(work);
        }

        /** Runs all it holds, and what they hand it as they run; how many. */
        int runAll()
        {
            int ran = 0;
            for (Runnable work = next(); work != null; work = next())
            {
                work.run();
                ran++;
            }
            return ran;
        }

        private synchronized Runnable next()
        {
            return queue.poll();
        }
    }
}
