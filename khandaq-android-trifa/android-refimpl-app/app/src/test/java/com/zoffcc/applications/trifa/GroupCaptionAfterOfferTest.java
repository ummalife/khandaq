package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.zoffcc.applications.trifa.ChatCaptionHelper.is_group_caption_pair;
import static com.zoffcc.applications.trifa.MediaSendPreviewHelper.captionFirstTimestamp;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (#44): a photo with a caption sent to a group from Android came as two messages, the photo and the caption,
 * on the phone that sent it and for the members, while in a chat with one person it came as one.
 *
 * The caption waited until the whole file had gone to every member (up to 90 s). The members draw a file's row from
 * its BEGIN, and the sender's own row of the file is written when it is picked, so the caption came long past the 5 s
 * in which a text after a file is its caption (ChatCaptionHelper), often with someone's "joined the group" between it
 * and the photo. The caption now goes right after its file's BEGIN, and its own row is dated just after the file's.
 */
public class GroupCaptionAfterOfferTest
{
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    private static final String SELF = "5E1F";
    private static final String MEMBER = "0B7A";

    private static long nextId = 1;

    private static GroupMessage row(final int type, final int direction, final String peer, final long sent,
                                    final long rcvd, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = nextId++;
        m.TRIFA_MESSAGE_TYPE = type;
        m.direction = direction;
        m.tox_group_peer_pubkey = peer;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = rcvd;
        m.text = text;
        return m;
    }

    private static GroupMessage ourPhoto(final long at)
    {
        return row(TRIFA_MSG_FILE.value, 1, SELF, at, at, "photo.jpg");
    }

    private static GroupMessage ourText(final long at, final String text)
    {
        return row(TRIFA_MSG_TYPE_TEXT.value, 1, SELF, at, at, text);
    }

    private static GroupMessage joined(final long at)
    {
        return row(TRIFA_MSG_TYPE_TEXT.value, 0, TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, at, at, "joined the group");
    }

    private static List<GroupMessage> shown(final GroupMessage... rows)
    {
        final List<GroupMessage> list = new ArrayList<>(Arrays.asList(rows));
        GroupMessageLayoutHelper.sortMessagesForChatDisplay(list);
        return list;
    }

    @Test
    public void the_report_a_caption_dated_when_it_went_stands_apart_from_its_photo()
    {
        // The screenshot of #44: the photo at 16:21, "joined" at 16:22, the caption at 16:22.
        final GroupMessage photo = ourPhoto(T0);
        final GroupMessage join = joined(T0 + 50_000);
        final GroupMessage caption = ourText(T0 + 62_000, "the caption");
        final List<GroupMessage> list = shown(caption, join, photo);
        assertSame(join, list.get(list.indexOf(photo) + 1));
        assertFalse(is_group_caption_pair(photo, caption));
    }

    @Test
    public void our_caption_is_dated_just_after_its_photo_and_stays_with_it()
    {
        final GroupMessage photo = ourPhoto(T0);
        final long at = captionFirstTimestamp(photo.sent_timestamp, T0 + 62_000);
        assertEquals(T0 + 1, at);
        final GroupMessage caption = ourText(at, "the caption");
        final GroupMessage join = joined(T0 + 50_000);
        final GroupMessage later = ourText(T0 + 70_000, "a later text");
        final List<GroupMessage> list = shown(later, caption, join, photo);
        assertSame(caption, list.get(list.indexOf(photo) + 1));
        assertTrue(is_group_caption_pair(photo, caption));
        // A text sent after it stays a message of its own, after the caption.
        assertTrue(list.indexOf(later) > list.indexOf(join));
    }

    @Test
    public void a_long_caption_keeps_its_parts_in_order_after_the_photo()
    {
        // MediaSendPreviewHelper.sendGroupCaption dates part j at the first date + j.
        final GroupMessage photo = ourPhoto(T0);
        final long first = captionFirstTimestamp(photo.sent_timestamp, T0 + 30_000);
        final GroupMessage part0 = ourText(first, "first part");
        final GroupMessage part1 = ourText(first + 1, "second part");
        final List<GroupMessage> list = shown(part1, joined(T0 + 10_000), part0, photo);
        assertEquals(Arrays.asList(photo, part0, part1), list.subList(0, 3));
        assertTrue(is_group_caption_pair(photo, part0));
    }

    @Test
    public void the_caption_of_several_photos_stands_under_the_last_one_while_it_waits()
    {
        // Inbox #47: four photos with a caption. Its row is written with the batch, waiting to go (no tox id yet),
        // dated just after the last photo: it stands under that photo here at once, a "joined" between the photos
        // and a text sent while it waits notwithstanding.
        final GroupMessage p1 = ourPhoto(T0);
        final GroupMessage p2 = ourPhoto(T0 + 400);
        final GroupMessage p3 = ourPhoto(T0 + 800);
        final GroupMessage p4 = ourPhoto(T0 + 1_200);
        final GroupMessage caption = ourText(captionFirstTimestamp(p4.sent_timestamp, T0 + 1_300), "the caption");
        caption.message_id_tox = HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX;
        final GroupMessage join = joined(T0 + 900);
        final GroupMessage later = ourText(T0 + 60_000, "a later text");
        final List<GroupMessage> list = shown(later, caption, p3, join, p1, p4, p2);
        assertEquals(Arrays.asList(p1, p2, p3, join, p4, caption, later), list);
        assertTrue(is_group_caption_pair(p4, caption));
        assertFalse(is_group_caption_pair(p4, later));
    }

    @Test
    public void a_text_with_no_file_is_dated_when_it_goes()
    {
        // The location pin and a caption whose files were all refused take sendGroupCaption without a file.
        assertEquals(T0 + 62_000, captionFirstTimestamp(0L, T0 + 62_000));
        assertEquals(T0 + 62_000, captionFirstTimestamp(-1L, T0 + 62_000));
    }

    @Test
    public void a_member_pairs_a_caption_that_comes_right_after_the_begin()
    {
        // A member writes the file's row when its BEGIN comes, by its own clock, and the caption's when it comes. The
        // sender's clock on the text does not matter: the receive clock pairs them.
        final GroupMessage photo = row(TRIFA_MSG_FILE.value, 0, MEMBER, T0, T0, "photo.jpg");
        final GroupMessage rightAfter = row(TRIFA_MSG_TYPE_TEXT.value, 0, MEMBER, T0 + 3_600_000, T0 + 300, "caption");
        assertTrue(is_group_caption_pair(photo, rightAfter));
        // Sent after the whole file had gone to everyone, it came a minute after the row: two messages.
        final GroupMessage minuteLater = row(TRIFA_MSG_TYPE_TEXT.value, 0, MEMBER, T0 + 62_000, T0 + 62_000, "caption");
        assertFalse(is_group_caption_pair(photo, minuteLater));
    }

    @Test
    public void a_row_whose_author_is_not_confirmed_is_nobodys_caption_and_takes_none()
    {
        final GroupMessage photo = row(TRIFA_MSG_FILE.value, 0, MEMBER, T0, T0, "photo.jpg");
        final GroupMessage words = row(TRIFA_MSG_TYPE_TEXT.value, 0, MEMBER, T0 + 300, T0 + 300, "words");
        assertTrue(is_group_caption_pair(photo, words));
        words.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        assertFalse(is_group_caption_pair(photo, words));
        photo.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        assertFalse(is_group_caption_pair(photo, words));
        words.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        assertFalse(is_group_caption_pair(photo, words));
        // Confirmed, the words are the photo's caption, as live ones are.
        photo.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NONE.value;
        words.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
        assertTrue(is_group_caption_pair(photo, words));
        // Ours are ours, whatever brought them.
        final GroupMessage ourPhoto = ourPhoto(T0);
        final GroupMessage ourWords = ourText(T0 + 300, "words");
        ourWords.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        assertTrue(is_group_caption_pair(ourPhoto, ourWords));
    }

    @Test
    public void a_private_message_is_no_caption_of_what_went_to_all()
    {
        final GroupMessage photo = row(TRIFA_MSG_FILE.value, 0, MEMBER, T0, T0, "photo.jpg");
        final GroupMessage words = row(TRIFA_MSG_TYPE_TEXT.value, 0, MEMBER, T0 + 300, T0 + 300, "words");
        assertTrue(is_group_caption_pair(photo, words));
        words.private_message = 1;
        assertFalse(is_group_caption_pair(photo, words));
        photo.private_message = 1;
        assertFalse(is_group_caption_pair(photo, words));
        words.private_message = 0;
        assertFalse(is_group_caption_pair(photo, words));
        // Ours to a member is none of our own photo either.
        final GroupMessage ourPhoto = ourPhoto(T0);
        final GroupMessage ourWords = ourText(T0 + 300, "words");
        assertTrue(is_group_caption_pair(ourPhoto, ourWords));
        ourWords.private_message = 1;
        assertFalse(is_group_caption_pair(ourPhoto, ourWords));
    }

    // ---------------------------------- wiring (the senders call toxcore) ----------------------------------

    @Test
    public void the_caption_goes_after_the_begin_and_before_the_chunks()
    {
        final String ngc = code("NgcGroupFileTransfer.java");
        final String send = body(ngc, "private static void sendChunkedFrom(");
        final int begin = send.indexOf("send.begin()");
        final int offered = send.indexOf("OutgoingAttachmentQueue.groupFileOffered(g.group_identifier, g.msg_id_hash)");
        assertTrue(begin > 0);
        assertTrue(offered > begin);
        assertTrue(offered < send.indexOf("send.chunk("));
        // Only once the BEGIN went: a BEGIN that nobody took returns before it.
        assertTrue(send.indexOf("endUnsent(g, ownSend, beginRes, \"BEGIN\")") < offered);
        // A small file is offered and sent in one packet: its caption goes when it went.
        assertTrue(body(ngc, "static void outgoingSent(final GroupMessage g)")
                           .contains("OutgoingAttachmentQueue.groupFileOffered(g.group_identifier, g.msg_id_hash)"));
    }

    @Test
    public void the_caption_waits_for_the_offer_not_for_the_whole_file()
    {
        final String queue = code("OutgoingAttachmentQueue.java");
        final String stage = body(queue, "private static void stageGroupBatch(");
        final int registered = stage.indexOf("groupCaptions.put(captionKey(last.groupId, last.msgIdHash), pending)");
        assertTrue(registered > 0);
        // Registered before any file of the batch starts, so no offer can come before it.
        assertTrue(registered < stage.indexOf("HelperGroup.start_group_file_send_by_hash("));
        assertTrue(registered < stage.indexOf("kickGroupSendWorker("));
        assertTrue(stage.contains("handles.get(handles.size() - 1)"));
        // Inbox #47: its rows are written with the batch, before it is registered and any file of the batch starts.
        final int written = stage.indexOf("MediaSendPreviewHelper.writeWaitingGroupCaption(");
        assertTrue(written > 0);
        assertTrue(written < registered);

        final String watcher = body(queue, "private static void startGroupCaptionWatcher(");
        // It sends only when no offer took the caption, from its own thread, not after a fixed grace on the main one.
        assertTrue(watcher.contains("!caption.isSent()"));
        assertTrue(watcher.contains("caption.send()"));
        assertFalse(watcher.contains("MAIN.post"));
        assertTrue(watcher.contains("NgcGroupFileTransfer.isOutgoingGoing(caption.groupId, caption.msgIdHash)"));

        final String once = body(queue, "void send()");
        assertTrue(once.contains("sent.compareAndSet(false, true)"));
        assertTrue(once.contains("fileSentTimestamp(groupId, msgIdHash)"));
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): ended with no offer of its file, the
     * watcher keeps a caption that rule 7 keeps for the file's offer (OutgoingAttachmentQueue.captionWaitsFor): its
     * rows stay held until the offer sends them, and what waits for the caption goes on.
     */
    @Test
    public void under_rule_7_the_watcher_keeps_the_caption_for_its_file_s_offer()
    {
        final String watcher = body(code("OutgoingAttachmentQueue.java"),
                                    "private static void startGroupCaptionWatcher(");
        final int keeps = watcher.indexOf("if (captionWaitsFor(");
        assertTrue("the watcher asks whether rule 7 keeps the caption", keeps > 0);
        assertTrue("once it stopped watching", keeps > watcher.indexOf("Thread.sleep(GROUP_CAPTION_POLL_MS);"));
        final int send = watcher.indexOf("caption.send();", keeps);
        assertTrue("else it sends it, as before", send > keeps);
        assertTrue("what waits for the caption goes on",
                   watcher.substring(keeps, send).contains("caption.released.run();"));
    }

    @Test
    public void the_caption_rows_take_the_date_after_their_file()
    {
        final String preview = code("MediaSendPreviewHelper.java");
        final String send = body(preview, "static void sendGroupCaption(final Context context, final String groupId, "
                                          + "final String caption,\n");
        assertTrue(send.contains("captionFirstTimestamp(fileSentTimestamp, System.currentTimeMillis())"));
        // KHANDAQ (task 50): its parts go in the group's lane, dated as before.
        assertTrue(send.contains("GroupWholeSend.inLane(groupId, () -> sendCaptionParts(groupId, group_num, trimmed,"
                                 + " parts,"));
        assertTrue(body(preview, "private static void sendCaptionParts(").contains("first_sent_timestamp + j,"));
        // The rows written with the batch (inbox #47) take the same dates.
        final String waiting = body(preview, "static List<Long> writeWaitingGroupCaption(");
        assertTrue(waiting.contains("captionFirstTimestamp(fileSentTimestamp, System.currentTimeMillis())"));
        assertTrue(waiting.contains("final long at = first_sent_timestamp + j;"));
        final String row = body(preview, "com.zoffcc.applications.sorm.GroupMessage ownGroupTextRow(");
        assertTrue(row.contains("m.sent_timestamp = sentTimestamp;"));
        assertTrue(row.contains("m.rcvd_timestamp = m.sent_timestamp;"));
    }

    @Test
    public void a_caption_written_with_its_batch_goes_only_once_its_file_is_offered()
    {
        // Inbox #47: the rows are held before they are written, waiting (no tox id), and nothing sends them there.
        final String preview = code("MediaSendPreviewHelper.java");
        final String waiting = body(preview, "static List<Long> writeWaitingGroupCaption(");
        final int hold = waiting.indexOf("GroupCaptionHold.hold(groupId, at)");
        assertTrue(hold > 0);
        assertTrue(hold < waiting.indexOf("HelperGroup.insert_into_group_message_db("));
        assertTrue(waiting.contains("HelperGroup.PENDING_GROUP_MESSAGE_ID_TOX"));
        assertTrue(waiting.contains("GroupCaptionHold.drop(groupId, at)"));
        assertFalse(waiting.contains("send_group_text_message_resilient("));

        // The group's flush of waiting messages leaves a held row, and wakes the members away for a released one.
        final String pass = body(code("HelperGroup.java"), "private static void flush_pending_group_messages_pass(");
        final int skip = pass.indexOf("GroupCaptionHold.holds(group_identifier, pending_msg.sent_timestamp)");
        assertTrue(skip > 0);
        final int sent = pass.indexOf("GroupWholeSend.send(");
        assertTrue(skip < sent);
        assertTrue(pass.indexOf("GroupCaptionHold.takeWake(", sent) > sent);

        // The offer releases the rows and flushes them; they are written as they go only when the batch could not.
        final String once = body(code("OutgoingAttachmentQueue.java"), "void send()");
        final int release = once.indexOf("GroupCaptionHold.release(groupId, at)");
        assertTrue(release > 0);
        assertTrue(release < once.indexOf("HelperGroup.flush_pending_group_messages(groupId)"));
        assertTrue(once.indexOf("rows.isEmpty()") < once.indexOf("MediaSendPreviewHelper.sendGroupCaption("));
    }

    /**
     * KHANDAQ (16.12.2026, docs/DESIGN-forward-multi.md 5.1): what a forward hands a group after a file goes once the
     * file's line went (AirForwardSendTest.in_a_group_what_follows_a_file_waits_for_its_line): the queue lets it go
     * when the caption of the batch went, sent or not, or at once when the batch has none or could stage nothing.
     */
    @Test
    public void what_follows_a_forward_of_a_file_waits_for_its_caption()
    {
        final String queue = code("OutgoingAttachmentQueue.java");
        final String once = body(queue, "void send()");
        assertTrue(once.indexOf("released.run()") > once.indexOf("HelperGroup.flush_pending_group_messages(groupId)"));
        assertTrue(once.contains("finally"));

        final String stage = body(queue, "private static void stageGroupBatch(");
        assertTrue(flat(stage).contains("new GroupCaption(appContext, last.groupId, last.msgIdHash, caption, rows, "
                                        + "released)"));
        // With a caption only the caption lets it go; without one, at once.
        final int watched = stage.indexOf("startGroupCaptionWatcher(pending, key);");
        assertTrue(watched > 0);
        assertTrue(stage.substring(watched, stage.indexOf("released.run();", watched)).contains("else"));
        assertEquals(3, count(stage, "released.run();"));

        // KHANDAQ (GRP-16): into the topic chosen for the group, null for General.
        assertTrue(flat(body(code("MediaSendPreviewHelper.java"),
                             "@Nullable final Runnable released, @Nullable final String topic)"))
                           .contains("OutgoingAttachmentQueue.enqueueGroupUris(context, uris, groupId, false, caption, "
                                     + "album, released, topic)"));
        final String forward = code("AirForwardSend.java");
        assertTrue(flat(body(forward, "private static final class AppGroupWire"))
                           .contains("groupId, going.plan, null, released, topic)"));
        assertTrue(forward.contains("toGroupInOrder(sends, new AppGroupWire(app, groupId, topic), main::post)"));
    }

    private static String flat(final String text)
    {
        return text.replaceAll("\\s+", " ");
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(source(name));
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if ((c == '}') && (--depth == 0))
            {
                return text.substring(open + 1, i);
            }
        }
        throw new AssertionError("unbalanced braces after " + head);
    }

    private static String source(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                try
                {
                    return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                      java.nio.charset.StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(name + ": " + e.getMessage());
                }
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
