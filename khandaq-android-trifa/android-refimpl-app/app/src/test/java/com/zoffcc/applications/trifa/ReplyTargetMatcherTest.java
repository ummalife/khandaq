package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #46): a tap on the quote over a reply found no message on Android. In a chat with one person every row
 * carries the person's key, and the quote's author tail was compared with it: a reply from the other side names us or
 * them as the author, never "the person" of our rows, so no row passed. In a group a message that came late is dated
 * by its arrival on one phone and by its sending on another, further apart than the 5 s slack.
 */
public class ReplyTargetMatcherTest
{
    private static final String ME = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001";
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String PEER_X = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String PEER_Y = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final long T = 1_795_870_000_000L;
    private static final long HOUR = 3_600_000L;
    /** The caption of a message that shows none. */
    private static final Supplier<String> NONE = () -> null;

    // ---- a chat with one person -----------------------------------------------------------------------------------

    @Test
    public void the_quote_over_the_persons_reply_finds_our_message()
    {
        // Our rows, the person's key on every one of them (Message.tox_friendpubkey).
        final List<Message> chat = Arrays.asList(direct(11, 1, T, 0, "good morning"),
                                                 direct(12, 0, T + 1_000, T + 1_200, "morning!"),
                                                 direct(13, 1, T + 60_000, T + 61_000, "are you coming today?"),
                                                 direct(14, 0, T + 90_000, T + 90_300, "yes, at five"));
        // The person's phone answered our question: its row id, our key as the author, its arrival time there.
        final MessageReplyHelper.ReplyMeta reply = meta(907, tail(ME), T + 60_700, "are you coming today?");

        // Every row carries the person's key, none the tail the quote names: the old check passed no row.
        for (final Message m : chat)
        {
            assertNotEquals(reply.senderPubkeyTail, MessageReplyHelper.pubkeyTail(m.tox_friendpubkey));
        }
        assertEquals(2, ReplyTargetMatcher.find(directRows(chat), reply));
    }

    @Test
    public void the_quote_of_the_persons_own_message_finds_it_whoever_wrote_the_tail()
    {
        final List<Message> chat = Arrays.asList(direct(21, 1, T, T + 500, "see you"),
                                                 direct(22, 0, T + 2_000, T + 2_400, "the address is on the card"),
                                                 direct(23, 1, T + 3_000, T + 3_600, "ok"));
        // iOS, the desktop and Android from now on name the person as the author of the person's message.
        assertEquals(1, ReplyTargetMatcher.find(directRows(chat),
                                                meta(5, tail(PERSON), T + 2_000, "the address is on the card")));
        // Android before this named the chat's other side, here: us. The words still name the message, though our
        // "ok" is nearer in time.
        assertEquals(1, ReplyTargetMatcher.find(directRows(chat),
                                                meta(5, tail(ME), T + 2_900, "the address is on the card")));
    }

    @Test
    public void a_message_the_person_got_late_is_found_by_its_arrival()
    {
        // We sent it at T; the person was offline and got it an hour later, the time their reply names. Our row
        // knows that arrival from the receipt.
        final List<Message> chat = Collections.singletonList(direct(31, 1, T, T + HOUR, "call me when you are back"));
        assertEquals(0, ReplyTargetMatcher.find(directRows(chat), meta(4, tail(ME), T + HOUR + 900, "a photo")));
        // Without the arrival the words still name it.
        final List<Message> noReceipt = Collections.singletonList(direct(31, 1, T, 0, "call me when you are back"));
        assertEquals(0, ReplyTargetMatcher.find(directRows(noReceipt),
                                                meta(4, tail(ME), T + HOUR + 900, "call me when you are back")));
        assertEquals(-1, ReplyTargetMatcher.find(directRows(noReceipt), meta(4, tail(ME), T + HOUR + 900, "a photo")));
    }

    @Test
    public void the_rows_of_a_chat_with_one_person_name_their_authors()
    {
        final ReplyTargetMatcher.Row in = ReplyTargetMatcher.directRow(direct(1, 0, T, T, "hi"), tail(ME), NONE);
        final ReplyTargetMatcher.Row out = ReplyTargetMatcher.directRow(direct(2, 1, T, T, "hi"), tail(ME), NONE);
        assertEquals(tail(PERSON), in.authorTail);
        assertEquals(tail(ME), out.authorTail);
        assertEquals("", ReplyTargetMatcher.directRow(direct(2, 1, T, T, "hi"), null, NONE).authorTail);

        // A reply's words are its body, as a quote of it carries them; a file is quoted by a label.
        final String replyText = MessageReplyHelper.encode(meta(9, tail(PERSON), T, "the question"), "the answer");
        assertEquals("the answer",
                     ReplyTargetMatcher.directRow(direct(3, 1, T, T, replyText), tail(ME), NONE).words());
        final Message file = direct(4, 0, T, T, "photo.jpg");
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        assertNull(ReplyTargetMatcher.directRow(file, tail(ME), NONE).words());
    }

    // ---- a group -----------------------------------------------------------------------------------------------------

    @Test
    public void a_group_message_that_came_late_is_found_by_its_sending()
    {
        // History sync brought it here three hours late: sent at T (its own time), received at T + 3 h.
        final List<GroupMessage> group = Arrays.asList(group(41, PEER_X, T - 10_000, T + 3 * HOUR, "before"),
                                                       group(42, PEER_Y, T, T + 3 * HOUR, "the meeting moved to six"),
                                                       group(43, PEER_X, T + 3 * HOUR, T + 3 * HOUR, "after"));
        // A member who was online dated it T + 0.4 s.
        assertEquals(1, ReplyTargetMatcher.find(groupRows(group),
                                                meta(3, tail(PEER_Y), T + 400, "the meeting moved to six")));
    }

    /**
     * KHANDAQ (inbox #141, Khandaq Testers 03.12.2026; checked on master 19.12.2026): a member's voice note quoted by a
     * reply from another phone ("Voice message", a label: a file has no words to match) is found by its time, which since
     * GRP-24 (docs/MESSAGE-TIME-AND-EDITS.md version 5) is when it was sent on every device, here as on the replier's,
     * however late it came here and however far up the log it stands: the whole chat is in the log.
     */
    @Test
    public void a_members_voice_note_far_up_the_log_is_found_by_its_sending()
    {
        final List<GroupMessage> group = new ArrayList<>();
        final GroupMessage voice = group(500, PEER_Y, T, T + 3 * HOUR, "");
        voice.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        voice.file_name = "1733250000.file.m4a";
        group.add(voice);
        for (int i = 1; i <= 400; i++)
        {
            group.add(group(500 + i, (i % 2 == 0) ? PEER_X : ME, T + 3 * HOUR + i * 60_000L,
                            T + 3 * HOUR + i * 60_000L, "message " + i));
        }
        // The replier got it at once: their head carries T, the time it was sent; here it came three hours later.
        assertEquals(0, ReplyTargetMatcher.find(groupRows(group), meta(77, tail(PEER_Y), T, "Голосовое сообщение")));
        // A label in another language names it alike.
        assertEquals(0, ReplyTargetMatcher.find(groupRows(group), meta(77, tail(PEER_Y), T + 300, "Voice message")));
    }

    @Test
    public void a_group_message_dated_hours_apart_is_found_by_its_words()
    {
        // The replier got it by sync three hours late and quotes it with that time; here it came at once.
        final List<GroupMessage> group = Arrays.asList(group(51, PEER_Y, T, T, "the meeting moved to six"),
                                                       group(52, PEER_X, T + 3 * HOUR, T + 3 * HOUR, "fine"));
        assertEquals(0, ReplyTargetMatcher.find(groupRows(group),
                                                meta(3, tail(PEER_Y), T + 3 * HOUR, "the meeting moved to six")));
        // Too long ago, the same words are another message.
        assertEquals(-1, ReplyTargetMatcher.find(groupRows(group),
                                                 meta(3, tail(PEER_Y), T + ReplyTargetMatcher.SAME_WORDS_MS + 1,
                                                      "the meeting moved to six")));
    }

    @Test
    public void the_author_outranks_someone_else_at_the_same_time()
    {
        final GroupMessage photo = group(61, PEER_X, T, T, "");
        photo.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        final List<GroupMessage> group = Arrays.asList(photo, group(62, PEER_Y, T + 900, T + 900, "nice"));
        // A quote of a photo carries a label in the replier's language: only the author and the time name it.
        assertEquals(0, ReplyTargetMatcher.find(groupRows(group), meta(3, tail(PEER_X), T + 1_000, "Photo")));
        // Without an author (iOS leaves it out for a member it does not know) the nearest message wins.
        assertEquals(1, ReplyTargetMatcher.find(groupRows(group), meta(3, "", T + 1_000, "Photo")));
    }

    @Test
    public void the_nearest_of_the_same_words_wins()
    {
        final List<GroupMessage> group = Arrays.asList(group(71, PEER_X, T - 2 * HOUR, T - 2 * HOUR, "ok"),
                                                       group(72, PEER_X, T, T, "ok"),
                                                       group(73, PEER_X, T + 2 * HOUR, T + 2 * HOUR, "ok"));
        assertEquals(1, ReplyTargetMatcher.find(groupRows(group), meta(3, tail(PEER_X), T + 1_500, "ok")));
        assertEquals(2, ReplyTargetMatcher.find(groupRows(group), meta(3, tail(PEER_X), T + 7 * HOUR, "ok")));
    }

    @Test
    public void the_group_rows_carry_the_words_without_the_mentions_and_none_for_the_group_itself()
    {
        final GroupMentionHelper.MentionEntry sam = new GroupMentionHelper.MentionEntry();
        sam.pubkey = PEER_Y;
        sam.handle = "sam";
        final String mentioned = GroupMentionHelper.encodeMentionsBlock("@sam look at this",
                                                                        Collections.singletonList(sam));
        assertTrue(mentioned.startsWith(GroupMentionHelper.MENTION_BLOCK_PREFIX));
        assertEquals("@sam look at this", ReplyTargetMatcher.groupRow(group(1, PEER_X, T, T, mentioned), NONE).words());
        assertNull(ReplyTargetMatcher.groupRow(group(2, TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY, T, T,
                                                     "joined"), NONE).words());
        assertEquals(tail(PEER_X), ReplyTargetMatcher.groupRow(group(3, PEER_X, T, T, "hi"), NONE).authorTail);
    }

    // ---- the replier's phone, the words ----------------------------------------------------------------------------------

    @Test
    public void on_the_repliers_phone_its_row_id_counts_when_the_time_agrees()
    {
        final List<Message> chat = Arrays.asList(direct(81, 1, T, T, "same words"),
                                                 direct(82, 1, T + 500, T + 500, "same words"));
        assertEquals(0, ReplyTargetMatcher.find(directRows(chat), meta(81, tail(ME), T + 600, "same words")));
        // A row id from another phone (or from before the database was made anew) names another message: KHANDAQ #197.
        assertEquals(1, ReplyTargetMatcher.find(directRows(chat), meta(81, tail(ME), T + 500 + 12_000, "same words")));
        // A reply with no time (an old quote) is found by its row id alone, or not at all.
        assertEquals(0, ReplyTargetMatcher.find(directRows(chat), meta(81, tail(ME), 0, "same words")));
        assertEquals(-1, ReplyTargetMatcher.find(directRows(chat), meta(0, "", 0, "same words")));
        assertEquals(-1, ReplyTargetMatcher.find(null, meta(81, tail(ME), T, "same words")));
        assertEquals(-1, ReplyTargetMatcher.find(directRows(chat), null));
    }

    @Test
    public void a_quote_cut_short_names_the_message_by_its_start()
    {
        final StringBuilder longText = new StringBuilder();
        while (longText.length() < 320)
        {
            longText.append("a long line of the plan for tomorrow, ");
        }
        final String words = longText.toString().trim();
        // As every client cuts a quote: 199 characters and an ellipsis.
        final String quote = words.substring(0, 199).trim() + "…";
        assertTrue(ReplyTargetMatcher.sameWords(quote, words));
        assertTrue(ReplyTargetMatcher.sameWords(words, words));
        assertFalse(ReplyTargetMatcher.sameWords(quote, "a long line"));

        // A short message's own ellipsis is part of its words, not a cut.
        assertTrue(ReplyTargetMatcher.sameWords("wait…", "wait…"));
        assertFalse(ReplyTargetMatcher.sameWords("wait…", "waiting for you"));
        // No words, no match.
        assertFalse(ReplyTargetMatcher.sameWords("", ""));
        assertFalse(ReplyTargetMatcher.sameWords("hi", null));
    }

    @Test
    public void the_words_are_compared_on_one_line()
    {
        // A quote is one line on every client: line breaks are spaces there, control characters gone.
        assertTrue(ReplyTargetMatcher.sameWords("first line second line", "first line\nsecond  line"));
        assertTrue(ReplyTargetMatcher.sameWords("first line second line", "  first line\r\n\tsecond line \n"));
        assertTrue(ReplyTargetMatcher.sameWords("bell", "be\u0007ll"));
        assertEquals("a b", ReplyTargetMatcher.oneLine("a  b"));
        // The reply markers never reach a quote (MessageReplyHelper.truncatePreview takes them out).
        assertTrue(ReplyTargetMatcher.sameWords("say end", "say [KQ/end]end"));
    }

    // ---- wiring --------------------------------------------------------------------------------------------------------

    @Test
    public void both_chats_find_the_message_here_and_show_it()
    {
        final String direct = body(source("MessagelistAdapter.java"), "public int findPositionForReply(");
        assertTrue(direct.contains("replyRow(message, ownTail, i, ofAlbums)"));
        assertTrue(body(source("MessagelistAdapter.java"), "private ReplyTargetMatcher.Row replyRow(")
                           .contains("ReplyTargetMatcher.directRow(message, ownTail, () -> {"));
        assertTrue(direct.contains("MessageReplyHelper.pubkeyTail(MessageReplyHelper.ownPublicKey())"));
        assertTrue(direct.contains("final int found = ReplyTargetMatcher.find(rows, replyMeta);"));
        assertFalse(direct.contains("tox_friendpubkey).equals(replyMeta.senderPubkeyTail)"));

        final String group = body(source("GroupMessagelistAdapter.java"), "public int findPositionForReply(");
        assertTrue(group.contains("replyRow(message, i, ofAlbums)"));
        assertTrue(body(source("GroupMessagelistAdapter.java"), "private ReplyTargetMatcher.Row replyRow(")
                           .contains("ReplyTargetMatcher.groupRow(message, () -> {"));
        assertTrue(group.contains("final int found = ReplyTargetMatcher.find(rows, replyMeta);"));
        assertFalse(group.contains("5000L"));

        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String jump = body(source(fragment), "public void scrollToReplyTarget(");
            assertTrue(fragment, jump.contains("ReplyTargetJump.show(listingsView, position);"));
            assertTrue(fragment, jump.contains("ReplyTargetJump.notInChat(getContext());"));
            assertFalse(fragment, jump.contains("smoothScrollToPosition"));
        }

        // The reply names our own message by our key, as iOS and the desktop do.
        final String start = body(source("ChatReplyPreviewController.java"), "static void startReplyToMessage(");
        assertTrue(start.replaceAll("\\s+", "").contains(
                "message.direction==1?MessageReplyHelper.ownPublicKey():message.tox_friendpubkey"));

        // The notice is in each language the reply strings are.
        for (final String values : new String[]{"values", "values-ru", "values-ar", "values-zh-rCN"})
        {
            assertTrue(values, resource(values + "/strings.xml").contains("name=\"chat_reply_target_missing\""));
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------------------

    private static String tail(final String key)
    {
        return MessageReplyHelper.pubkeyTail(key);
    }

    private static MessageReplyHelper.ReplyMeta meta(final long rowId, final String tail, final long time,
                                                     final String quote)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = rowId;
        meta.senderPubkeyTail = tail;
        meta.sortTimestampMs = time;
        meta.senderName = "someone";
        meta.previewText = quote;
        return meta;
    }

    private static Message direct(final long id, final int direction, final long sent, final long received,
                                  final String text)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = direction;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = received;
        m.text = text;
        return m;
    }

    private static GroupMessage group(final long id, final String author, final long sent, final long received,
                                      final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.direction = ME.equals(author) ? 1 : 0;
        m.tox_group_peer_pubkey = author;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = received;
        m.text = text;
        return m;
    }

    private static List<ReplyTargetMatcher.Row> directRows(final List<Message> chat)
    {
        final List<ReplyTargetMatcher.Row> rows = new ArrayList<>();
        for (final Message m : chat)
        {
            rows.add(ReplyTargetMatcher.directRow(m, tail(ME), NONE));
        }
        return rows;
    }

    private static List<ReplyTargetMatcher.Row> groupRows(final List<GroupMessage> group)
    {
        final List<ReplyTargetMatcher.Row> rows = new ArrayList<>();
        for (final GroupMessage m : group)
        {
            rows.add(ReplyTargetMatcher.groupRow(m, NONE));
        }
        return rows;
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
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name)
    {
        return file("java/com/zoffcc/applications/trifa/" + name);
    }

    private static String resource(final String name)
    {
        return file("res/" + name);
    }

    private static String file(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/", "app/src/main/"})
        {
            final File f = new File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new File("").getAbsolutePath());
    }
}
