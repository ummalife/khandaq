package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.recyclerview.widget.RecyclerView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (02.12.2026, inbox #115): whom the head of a reply names, as it goes out and as the line over the quote shows
 * it (docs/NAMES.md §9): the cases the clients share, read from the repository (tools/replies/reply_vectors.json),
 * never from a copy. Every head is read twice, in the chat on screen and in one that shows a part of its messages only.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {NamesIncomingBypassTest.Tox.class})
public class ReplyHeadsTest
{
    private static final String VECTORS = "../../../tools/replies/reply_vectors.json";
    private static final long T0 = 1_795_000_000_000L; // 2026-11-18, milliseconds
    /** Ours in a group too (NamesIncomingBypassTest.Tox). */
    private static final String ME = key("0E");
    private static final String A = key("A1");
    private static final String B = key("B2");
    private static final String C = key("C3");
    private static final String X = key("D4");
    private static final String LESSON = "Is the lesson at nine?";
    /** No row of a case. */
    private static final long ELSEWHERE = 9_999L;

    /** The caches of the member reads are per group: every chat here has a group of its own. */
    private static int groups = 0;

    private Context context;
    private String savedToxId;
    private String savedName;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private ReplyTargetTombstones.Store replyTargets;

    @Before
    public void setUp()
    {
        context = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        savedToxId = TRIFAGlobals.global_my_toxid;
        savedName = TRIFAGlobals.global_my_name;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        TRIFAGlobals.global_my_toxid = ME + "000000000000";
        // KHANDAQ (B1): the marks of the messages deleted here, of this test alone.
        replyTargets = HelperReply.REPLY_TARGETS;
        HelperReply.REPLY_TARGETS = new ReplyTargetTombstones.Store(new MemoryRows());
    }

    @After
    public void tearDown()
    {
        ChatReplyPreviewController.clear();
        MessageListFragment.search_messages_text = null;
        GroupMessageListFragment.group_search_messages_text = null;
        MessageListFragment.show_only_files = false;
        GroupMessageListFragment.group_show_only_files = false;
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        TrifaToxService.orma = null;
        TRIFAGlobals.global_my_toxid = savedToxId;
        TRIFAGlobals.global_my_name = savedName;
        NamesIncomingBypassTest.Tox.reset(-1L, new byte[32]);
        HelperReply.REPLY_TARGETS = replyTargets;
    }

    // ---- the cases of the clients ----

    @Test
    public void every_case_of_the_heads() throws Exception
    {
        final JsonArray cases = heads().getAsJsonArray("cases");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String says = one.get("says").getAsString() + " ";
            final Chat shown = new Chat(one, true);
            for (final JsonElement w : one.getAsJsonArray("writes"))
            {
                shown.write(says + w, w.getAsJsonObject());
            }
            for (final JsonElement r : one.getAsJsonArray("reads"))
            {
                shown.read(says + r, r.getAsJsonObject());
            }
            // A log that leaves the rows out: the files alone (KHANDAQ (MSG-13): a search leaves the log whole).
            final Chat filesAlone = new Chat(one, false);
            for (final JsonElement r : one.getAsJsonArray("reads"))
            {
                filesAlone.read("Under the files alone. " + says + r, r.getAsJsonObject());
            }
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): in a group where the first sight decides for a file, a reply
     * to a file whose caption, or the line of a forward of it, came in the fields of its BEGIN, or to a row of that
     * caption, names the file and quotes the label of the file or of its album.
     */
    @Test
    public void every_case_of_the_begin_captions() throws Exception
    {
        final JsonArray cases = heads().getAsJsonArray("beginCaptions");
        assertTrue(cases.size() > 0);
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final String says = one.get("says").getAsString() + " ";
            final Chat shown = new Chat(one, true);
            for (final JsonElement w : one.getAsJsonArray("writes"))
            {
                shown.write(says + w, w.getAsJsonObject());
            }
        }
    }

    @Test
    public void every_draft_of_the_heads() throws Exception
    {
        final JsonArray drafts = heads().getAsJsonArray("drafts");
        assertTrue(drafts.size() > 0);
        for (final JsonElement e : drafts)
        {
            final JsonObject one = e.getAsJsonObject();
            final String says = one.get("says").getAsString();
            final JsonObject kept = one.getAsJsonObject("kept");
            final MessageReplyHelper.ReplyMeta was = new MessageReplyHelper.ReplyMeta();
            was.localMessageId = 7L;
            was.senderPubkeyTail = tailOf(kept.get("author"));
            was.sortTimestampMs = T0;
            was.senderName = kept.get("name").getAsString();
            was.previewText = LESSON;
            was.localSenderName = kept.get("ours").getAsBoolean() ? value("chat_reply_self_name") : null;
            final MessageReplyHelper.ReplyMeta read = ChatDraftHelper.decode_reply(ChatDraftHelper.encode_reply(was));
            assertNotNull(says, read);
            assertGoesOut(says, one.getAsJsonObject("goesOut"), read);
            assertEquals(says, over(one), ChatReplyPreviewController.barTitle(context, read));
            assertEquals(says, spokenOver(one), ChatReplyPreviewController.barSpoken(context, read));
        }
    }

    @Test
    public void every_head_travels_as_it_is_written() throws Exception
    {
        final JsonArray wires = heads().getAsJsonArray("wires");
        assertTrue(wires.size() > 0);
        for (final JsonElement e : wires)
        {
            final JsonObject wire = e.getAsJsonObject();
            final String text = wire.get("text").getAsString();
            final MessageReplyHelper.ReplyMeta head = new MessageReplyHelper.ReplyMeta();
            head.localMessageId = number(wire, "id");
            head.senderPubkeyTail = wire.get("tail").getAsString();
            head.sortTimestampMs = number(wire, "ms");
            head.senderName = wire.get("name").getAsString();
            head.previewText = wire.get("words").getAsString();
            assertEquals(text, MessageReplyHelper.encode(head, ""));
            final MessageReplyHelper.ReplyMeta read = MessageReplyHelper.parse(text).reply;
            assertEquals(text, head.localMessageId, read.localMessageId);
            assertEquals(text, head.senderPubkeyTail, read.senderPubkeyTail);
            assertEquals(text, head.sortTimestampMs, read.sortTimestampMs);
            assertEquals(text, head.senderName, read.senderName);
            assertEquals(text, head.previewText, read.previewText);
            assertEquals(text, head.sortTimestampMs, MessageReplyHelper.headTimeMs(text));
        }
    }

    @Test
    public void the_words_and_the_labels_of_the_heads() throws Exception
    {
        final JsonObject heads = heads();
        final JsonArray words = heads.getAsJsonArray("unknownWords");
        assertTrue(words.size() > 0);
        for (final JsonElement word : words)
        {
            assertTrue(word.getAsString(), ReplyHeads.isUnknownWord(" " + word.getAsString() + "​"));
            assertEquals("", ReplyHeads.carried(word.getAsString()));
        }
        assertFalse(ReplyHeads.isUnknownWord(null));
        assertFalse(ReplyHeads.isUnknownWord(""));
        final JsonArray ours = heads.getAsJsonArray("selfWords");
        assertTrue(ours.size() > 0);
        for (final JsonElement word : ours)
        {
            assertTrue(word.getAsString(), ReplyHeads.isSelfWord(" " + word.getAsString() + "\u200B"));
            assertFalse(word.getAsString(), ReplyHeads.isUnknownWord(word.getAsString()));
            assertEquals("", ReplyHeads.carried(word.getAsString()));
        }
        assertFalse(ReplyHeads.isSelfWord(null));
        assertFalse(ReplyHeads.isSelfWord(""));
        assertEquals("", ReplyHeads.carried(null));
        assertEquals("Amina", ReplyHeads.carried(" Amina "));
        final JsonObject labels = heads.getAsJsonObject("fileLabels");
        for (final JsonElement label : labels.getAsJsonArray("files"))
        {
            assertTrue(label.getAsString(), ReplyHeads.isFileLabel(label.getAsString()));
            assertFalse(label.getAsString(), ReplyHeads.isAlbumLabel(label.getAsString()));
        }
        for (final JsonElement label : labels.getAsJsonArray("albums"))
        {
            assertTrue(label.getAsString(), ReplyHeads.isAlbumLabel(label.getAsString()));
            assertFalse(label.getAsString(), ReplyHeads.isFileLabel(label.getAsString()));
        }
        for (final JsonElement other : labels.getAsJsonArray("words"))
        {
            assertFalse(other.getAsString(), ReplyHeads.isFileLabel(other.getAsString()));
            assertFalse(other.getAsString(), ReplyHeads.isAlbumLabel(other.getAsString()));
        }
    }

    // ---- what the app does round them ----

    @Test
    public void a_quote_keeps_its_head_and_says_the_same_when_it_is_asked_again()
    {
        inGroup(true);
        final GroupMessage ours = groupText(1L, "me", true, 0L, LESSON);
        final GroupMessage answer = groupText(2L, "A", true, 60_000L, "Yes");
        showGroup(ours, answer);
        final MessageReplyHelper.ReplyMeta reply = head(0L, 0L, "me", "Somebody", LESSON);
        for (int i = 0; i < 2; i++)
        {
            HelperReply.markDeletedTarget(reply, answer);
            assertTrue(reply.authorIsSelf);
            assertEquals("Somebody", reply.senderName);
            assertEquals(MessageReplyHelper.pubkeyTail(ME), reply.senderPubkeyTail);
        }
        // It is not ours any more: deleted here, or edited.
        ours.text = "At ten";
        HelperReply.markDeletedTarget(reply, answer);
        assertFalse(reply.authorIsSelf);
        assertEquals("Somebody", MessageReplyHelper.shownAuthor(context, reply));
    }

    /**
     * KHANDAQ (02.12.2026, #115 review): the member a head names in a group is the one whose key ends in its tail, as
     * the database finds them, in either case: two members with that tail are nobody, a member of another group does
     * not count, the same member kept twice is one, and a tail that is not hex is nobody's (no wildcard of LIKE).
     */
    @Test
    public void the_member_of_a_tail_is_the_one_whose_key_ends_in_it_and_two_are_nobody()
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        final String gid = key("7A");
        final String other = key("7B");
        final String first = key("11").substring(0, 56) + "ABCDEF12";
        final String second = key("22").substring(0, 56) + "ABCDEF12";
        final String third = key("33").substring(0, 56) + "0F1E2D3C";
        member(db, gid, first);
        member(db, gid, second);
        member(db, gid, third);
        // The same member in a row whose writer kept the group's id in small letters.
        member(db, gid.toLowerCase(java.util.Locale.ROOT), third.toLowerCase(java.util.Locale.ROOT));
        member(db, other, key("44").substring(0, 56) + "0F1E2D3C");

        assertNull(HelperReply.memberKeyByTail(gid, "ABCDEF12"));
        // The key as a row of the member keeps it, in either case.
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid, "0f1e2d3c")));
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid.toLowerCase(java.util.Locale.ROOT), "0F1E2D3C")));
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid, "330F1E2D3C")));
        assertNull(HelperReply.memberKeyByTail(gid, "0F1E2D3D"));
        for (final String wild : new String[]{"%%%%%%%%", "________", "%F1E2D3C", "_F1E2D3C", "0F1E2D3", "", null})
        {
            assertNull(String.valueOf(wild), HelperReply.memberKeyByTail(gid, wild));
        }
        assertFalse(HelperReply.isHexTail("0F1E2D3\u0663"));
        assertTrue(HelperReply.isHexTail("0f1E2d3C"));
    }

    private static String upper(final String key)
    {
        return (key == null) ? null : key.toUpperCase(java.util.Locale.ROOT);
    }

    private static void member(final InMemoryOrma db, final String gid, final String key)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = gid;
        row.tox_group_peer_pubkey = key;
        row.peer_name = "";
        row.first_join_timestamp = T0;
        row.last_update_timestamp = T0;
        db.insertIntoGroupPeerDB(row);
    }

    /**
     * KHANDAQ (inbox #162): a reply begun to a message that came by the history of the group an hour after it was sent
     * carries the time it was sent, by which the device of its author finds the message; deleted here, the message
     * keeps the mark a reply of ours to it reads, at that time too ("Deleted message", inbox #10).
     */
    @Test
    public void a_reply_to_a_row_of_the_history_carries_the_time_it_was_sent()
    {
        inGroup(true);
        final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
        final GroupMessage relayed = groupText(1L, "A", false, 0L, LESSON);
        relayed.rcvd_timestamp = T0 + 3_600_000L;
        relayed.was_synced = true;
        assertEquals(1L, db.insertIntoGroupMessage(relayed));
        showGroup(relayed);
        ChatReplyPreviewController.startReplyToGroupMessage(context, relayed);
        final MessageReplyHelper.ReplyMeta begun = ChatReplyPreviewController.peekPending();
        assertNotNull(begun);
        final String raw = MessageReplyHelper.encode(begun, "Yes");
        assertEquals(T0, MessageReplyHelper.headTimeMs(raw));
        // Our own row is dated when we sent it; a member's that came live, when it came.
        final GroupMessage ours = groupText(2L, "me", true, 60_000L, "At ten");
        ours.rcvd_timestamp = 0L;
        final GroupMessage live = groupText(3L, "B", true, 120_000L, "Thank you");
        live.sent_timestamp = 0L;
        for (final GroupMessage row : new GroupMessage[]{ours, live})
        {
            ChatReplyPreviewController.clear();
            ChatReplyPreviewController.startReplyToGroupMessage(context, row);
            assertEquals(T0 + 60_000L * (row.id - 1L), ChatReplyPreviewController.peekPending().sortTimestampMs);
        }

        final GroupMessage answer = groupText(4L, "me", true, 3_660_000L, raw);
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(raw).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertFalse(reply.targetDeleted);
        HelperReply.rememberDeletedReplyTarget(relayed);
        db.deleteFromGroupMessage().idEq(relayed.id).execute();
        HelperReply.markDeletedTarget(reply, answer);
        assertTrue(reply.targetDeleted);
    }

    @Test
    public void a_line_of_the_group_itself_is_nobodys()
    {
        inGroup(true);
        final GroupMessage line = groupText(1L, "A", true, 0L, "Amina joined");
        line.tox_group_peer_pubkey = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
        showGroup(line);
        ChatReplyPreviewController.startReplyToGroupMessage(context, line);
        final MessageReplyHelper.ReplyMeta begun = ChatReplyPreviewController.peekPending();
        assertEquals("", begun.senderPubkeyTail);
        assertEquals("", begun.senderName);
        assertEquals(value("chat_reply_header_message"), ChatReplyPreviewController.barTitle(context, begun));
    }

    @Test
    public void a_quote_is_drawn_again_when_the_message_it_quotes_comes_or_changes()
    {
        inGroup(true);
        final String raw = wire(head(0L, 0L, null, "", LESSON)) + "Yes";
        final GroupMessage before = groupText(1L, "B", true, -60_000L, "Salam");
        final GroupMessage answer = groupText(3L, "B", true, 60_000L, raw);
        final GroupMessage file = groupText(4L, "B", true, 120_000L, "photo.jpg");
        file.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        file.reply_header = wire(head(0L, 0L, null, "", LESSON));
        final GroupMessage last = groupText(5L, "B", true, 180_000L, "Good night");
        final GroupMessagelistAdapter adapter = showGroup(before, answer, file, last);
        final Drawn drawn = new Drawn();
        adapter.registerAdapterDataObserver(drawn);

        // The message comes late: the two that quote it are drawn again, and not the rest.
        final GroupMessage quoted = groupText(2L, "A", false, 0L, LESSON);
        adapter.add_item(quoted);
        assertTrue(drawn.rows.toString(), drawn.rows.containsAll(Arrays.asList(2, 3)));
        assertFalse(drawn.rows.toString(), drawn.rows.contains(4));
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(raw).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals(value("air_group_author_unconfirmed"), MessageReplyHelper.shownAuthor(context, reply));

        // Its author is confirmed.
        drawn.rows.clear();
        final GroupMessage confirmed = groupText(2L, "A", true, 0L, LESSON);
        assertFalse(GroupMessagelistAdapter.same_rendered_state(Collections.singletonList(quoted),
                                                                Collections.singletonList(confirmed)));
        assertTrue(adapter.update_item(confirmed));
        assertTrue(drawn.rows.toString(), drawn.rows.containsAll(Arrays.asList(2, 3)));
        assertFalse(drawn.rows.toString(), drawn.rows.contains(4));
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals("Amina", MessageReplyHelper.shownAuthor(context, reply));
        assertEquals(A, reply.authorKey);

        // Between two people: an edit.
        inGroup(false);
        final Message ours = directText(1L, "me", 0L, LESSON);
        final Message theirs = directText(2L, "A", 60_000L, wire(head(0L, 0L, "me", "Yusuf", LESSON)) + "Yes");
        final Message other = directText(3L, "A", 120_000L, "Good night");
        final MessagelistAdapter direct = showDirect(ours, theirs, other);
        direct.registerAdapterDataObserver(drawn);
        drawn.rows.clear();
        final Message edited = directText(1L, "me", 0L, "At ten");
        assertTrue(direct.update_item(edited));
        assertTrue(drawn.rows.toString(), drawn.rows.contains(1));
        assertFalse(drawn.rows.toString(), drawn.rows.contains(2));
    }

    // ---- the edits (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6) ----

    /**
     * Every case of the edits ("edits" of the vectors) in the chat on screen: the quote over a reply under each head
     * says the words now of the message it quotes, the words it carries, the label of a picture whose caption was saved
     * empty, or that the message was deleted here.
     */
    @Test
    public void every_case_of_the_edits() throws Exception
    {
        final JsonArray cases = vectors().getAsJsonObject("edits").getAsJsonArray("cases");
        assertTrue(cases.size() > 20);
        final List<String> wrong = new ArrayList<>();
        // The app's strings in English, with the plurals of an album (ReplyCaptionTest).
        final Context words = ReplyCaptionTest.words(RuntimeEnvironment.getApplication());
        int asked = 0;
        for (final JsonElement e : cases)
        {
            final JsonObject one = e.getAsJsonObject();
            final EditedChat chat = new EditedChat(one);
            for (final JsonElement q : one.getAsJsonArray("quotes"))
            {
                asked++;
                final JsonObject head = q.getAsJsonObject();
                final String said = chat.quoteOf(head, words);
                final String want = "deleted".equals(head.get("from").getAsString())
                                    ? value("chat_reply_deleted")
                                    : MessageReplyHelper.quoteForDisplay(context, head.get("shows").getAsString(), 160);
                if (!want.equals(said))
                {
                    wrong.add(one.get("says").getAsString() + " " + head + ": " + said);
                }
                // KHANDAQ (B1, section 6.2, 10): "You" over a message of ours for certain, an edited one too.
                if (chat.saidYou != head.get("you").getAsBoolean())
                {
                    wrong.add(one.get("says").getAsString() + " " + head + ": You " + chat.saidYou);
                }
            }
        }
        assertTrue(asked > 40);
        assertTrue(wrong.size() + " of " + asked + " differ:\n" + String.join("\n", wrong), wrong.isEmpty());
    }

    /**
     * An edit that comes while the reply is on the screen draws it again, and its quote says the words now; a caption
     * saved empty, which goes as a delete, leaves the label of its photo; TalkBack says what the quote shows.
     */
    @Test
    public void a_quote_says_the_words_now_once_its_message_is_edited_on_the_screen()
    {
        inGroup(true);
        final GroupMessage lesson = groupText(1L, "A", true, 0L, LESSON);
        final GroupMessage photo = groupText(2L, "A", true, 60_000L, "photo2.jpg");
        photo.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        final GroupMessage caption = groupText(3L, "A", true, 60_300L, "The sea this morning");
        final GroupMessage answer = groupText(4L, "B", true, 120_000L, wire(head(0L, 0L, "A", "", LESSON)) + "Yes");
        final GroupMessage another = groupText(5L, "B", true, 180_000L,
                                               wire(head(0L, 60_000L, "A", "", "The sea this morning")) + "Lovely");
        for (final GroupMessage row : new GroupMessage[]{lesson, photo, caption, answer, another})
        {
            assertEquals(row.id, TrifaToxService.orma.insertIntoGroupMessage(row));
        }
        final GroupMessagelistAdapter adapter = showGroup(lesson, photo, caption, answer, another);
        final Drawn drawn = new Drawn();
        adapter.registerAdapterDataObserver(drawn);
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(answer.text).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals(LESSON, MessageReplyHelper.shownWords(context, reply));

        final GroupMessage edited = groupText(1L, "A", true, 0L, "Is the lesson at ten?");
        edited.edited = true;
        assertTrue(adapter.update_item(edited));
        assertTrue(drawn.rows.toString(), drawn.rows.contains(3));
        assertFalse(drawn.rows.toString(), drawn.rows.contains(4));
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals("Is the lesson at ten?", MessageReplyHelper.shownWords(context, reply));
        assertTrue(AirTranscript.spokenQuote(context, reply).endsWith(", Is the lesson at ten?"));

        final MessageReplyHelper.ReplyMeta ofCaption = MessageReplyHelper.parse(another.text).reply;
        final GroupMessage newCaption = groupText(3L, "A", true, 60_300L, "The sea this evening");
        newCaption.edited = true;
        assertTrue(adapter.update_item(newCaption));
        HelperReply.markDeletedTarget(ofCaption, another);
        assertEquals("The sea this evening", MessageReplyHelper.shownWords(context, ofCaption));

        // The caption saved empty: deleted, as a delete of its author is.
        HelperReply.rememberDeletedReplyTarget(newCaption);
        TrifaToxService.orma.deleteFromGroupMessage().idEq(3L).execute();
        adapter.remove_item(newCaption);
        HelperReply.markDeletedTarget(ofCaption, another);
        assertFalse(ofCaption.targetDeleted);
        assertEquals(value("media_label_photo"), MessageReplyHelper.shownWords(context, ofCaption));
    }

    // ---- a caption saved empty, its person's clock not ours (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 6.2, 6) ----

    /** The quote of a person's caption saved empty names its photo: their clock runs 2 s behind ours. */
    @Test
    public void a_caption_saved_empty_from_a_clock_2_s_behind_ours_leaves_the_label_of_its_photo()
    {
        assertEquals(value("media_label_photo"), quoteOfACaptionSavedEmpty(58_000L));
    }

    /** The clocks alike: the caption went in the second its photo came here, and says that second. */
    @Test
    public void a_caption_saved_empty_that_says_the_second_its_photo_came_in_leaves_the_label_of_its_photo()
    {
        assertEquals(value("media_label_photo"), quoteOfACaptionSavedEmpty(60_000L));
    }

    /** Their clock runs 6 s ahead of ours. */
    @Test
    public void a_caption_saved_empty_from_a_clock_6_s_ahead_of_ours_leaves_the_label_of_its_photo()
    {
        assertEquals(value("media_label_photo"), quoteOfACaptionSavedEmpty(66_000L));
    }

    /** Their clock runs 2 s ahead of ours. */
    @Test
    public void a_caption_saved_empty_from_a_clock_2_s_ahead_of_ours_leaves_the_label_of_its_photo()
    {
        assertEquals(value("media_label_photo"), quoteOfACaptionSavedEmpty(62_000L));
    }

    /**
     * KHANDAQ (MSG-47): a person's text from a clock a minute behind ours, deleted here. The head of our reply names it
     * by the second it says (HelperReply.replyDate), a minute before it came, and the quote says it was deleted.
     */
    @Test
    public void a_reply_to_a_text_from_a_clock_a_minute_behind_ours_says_it_was_deleted_here()
    {
        inGroup(false);
        final Message lesson = directText(1L, "A", 60_000L, LESSON);
        lesson.sent_timestamp = T0;
        assertEquals(T0, HelperReply.replyDate(lesson));
        final Message answer = directText(2L, "me", 120_000L, wire(head(1L, 0L, "A", "", LESSON)) + "Yes");
        for (final Message row : new Message[]{lesson, answer})
        {
            assertEquals(row.id, TrifaToxService.orma.insertIntoMessage(row));
        }
        final MessagelistAdapter adapter = showDirect(lesson, answer);
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(answer.text).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertFalse(reply.targetDeleted);

        HelperReply.rememberDeletedReplyTarget(lesson);
        TrifaToxService.orma.deleteFromMessage().idEq(lesson.id).execute();
        adapter.remove_item(lesson);
        HelperReply.markDeletedTarget(reply, answer);
        assertTrue(reply.targetDeleted);
    }

    /**
     * KHANDAQ (MSG-47): in a group the while of a caption is read by the dates of the rows: a member's photo is dated
     * by the second its BEGIN says, never after it came (NgcGroupFileTransfer.dateTheirFile), their live caption by
     * when it came. A caption saved empty from a clock 2 s behind ours leaves the label of its photo, and from one 6 s
     * behind the quote keeps the words it carries.
     */
    @Test
    public void in_a_group_a_caption_saved_empty_is_in_the_while_of_its_photo_by_the_dates_of_the_rows()
    {
        assertEquals(value("media_label_photo"), groupQuoteOfACaptionSavedEmpty(58_000L));
        assertEquals("The sea this morning", groupQuoteOfACaptionSavedEmpty(54_000L));
    }

    /**
     * KHANDAQ (MSG-47): what the quote of our reply to a person's photo says once its caption was saved empty. The
     * photo came at 60.7 s, its caption 200 ms later saying the second {@code saysMs} of its person's clock (its
     * trailer's); the log stands the caption by that second (DirectTextPlace), so before the photo when it is earlier.
     * Until then the quote says the caption.
     */
    private String quoteOfACaptionSavedEmpty(final long saysMs)
    {
        inGroup(false);
        final Message photo = directText(1L, "A", 60_700L, "photo1.jpg");
        photo.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        photo.state = TOX_FILE_CONTROL_CANCEL.value;
        photo.filedb_id = photo.id;
        photo.filetransfer_id = -1L;
        photo.filename_fullpath = "content://khandaq/" + photo.id;
        assertEquals(T0 + 60_700L, HelperReply.replyDate(photo));
        final Message caption = directText(2L, "A", 60_900L, "The sea this morning");
        caption.sent_timestamp = T0 + saysMs;
        final Message answer = directText(3L, "me", 120_000L,
                                          wire(head(1L, 60_700L, "A", "", "The sea this morning")) + "Lovely");
        for (final Message row : new Message[]{photo, caption, answer})
        {
            assertEquals(row.id, TrifaToxService.orma.insertIntoMessage(row));
        }
        final MessagelistAdapter adapter = (caption.sent_timestamp < photo.sent_timestamp)
                                           ? showDirect(caption, photo, answer) : showDirect(photo, caption, answer);
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(answer.text).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals("The sea this morning", MessageReplyHelper.shownWords(context, reply));

        // The caption saved empty: deleted, as a delete of its author is.
        HelperReply.rememberDeletedReplyTarget(caption);
        TrifaToxService.orma.deleteFromMessage().idEq(caption.id).execute();
        adapter.remove_item(caption);
        HelperReply.markDeletedTarget(reply, answer);
        assertFalse(reply.targetDeleted);
        return MessageReplyHelper.shownWords(context, reply);
    }

    /**
     * KHANDAQ (MSG-47): as quoteOfACaptionSavedEmpty, in a group: our reply to a member's photo whose BEGIN says the
     * second {@code createdMs} of their clock and which came at 60.7 s, their live caption 200 ms later.
     */
    private String groupQuoteOfACaptionSavedEmpty(final long createdMs)
    {
        inGroup(true);
        final GroupMessage photo = groupText(1L, "A", true, 60_700L, "photo1.jpg");
        photo.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        NgcGroupFileTransfer.dateTheirFile(photo, T0 + createdMs, T0 + 60_700L);
        assertEquals(T0 + createdMs, HelperReply.replyDate(photo));
        final GroupMessage caption = groupText(2L, "A", true, 60_900L, "The sea this morning");
        final GroupMessage answer = groupText(3L, "me", true, 120_000L,
                                              wire(head(1L, createdMs, "A", "", "The sea this morning")) + "Lovely");
        for (final GroupMessage row : new GroupMessage[]{photo, caption, answer})
        {
            assertEquals(row.id, TrifaToxService.orma.insertIntoGroupMessage(row));
        }
        final GroupMessagelistAdapter adapter = showGroup(photo, caption, answer);
        final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(answer.text).reply;
        HelperReply.markDeletedTarget(reply, answer);
        assertEquals("The sea this morning", MessageReplyHelper.shownWords(context, reply));

        HelperReply.rememberDeletedReplyTarget(caption);
        TrifaToxService.orma.deleteFromGroupMessage().idEq(caption.id).execute();
        adapter.remove_item(caption);
        HelperReply.markDeletedTarget(reply, answer);
        assertFalse(reply.targetDeleted);
        return MessageReplyHelper.shownWords(context, reply);
    }

    @Test
    public void the_line_over_a_quote_says_what_the_rule_comes_to()
    {
        final String bind = bare(ChatPinsTest.body(code("ChatBubbleUiHelper.java"), "static void bind_reply_quote("));
        // Task 16: the name the rule gives, in the faces of its script (KqType).
        assertTrue(bind.contains(bare(
                "quoteName.setText(KqType.scripted(context, MessageReplyHelper.shownAuthor(context, replyMeta), KqType.SEMIBOLD));")));
        // The name that came is read by the rule alone.
        for (final String name : new String[]{"ChatBubbleUiHelper.java", "AirTranscript.java", "AirFileEntry.java",
                                              "HelperReply.java"})
        {
            assertFalse(name, code(name).contains(".senderName"));
        }
    }

    // ---- a chat ----

    /**
     * KHANDAQ (B1): a case of the edits on the rows of the client, in its database and all of them in the list it
     * shows; a row deleted here is gone from both, with its mark kept.
     */
    private final class EditedChat
    {
        private final boolean group;
        /** The id each row of the case has in the database. */
        private final Map<Long, Long> ids = new HashMap<>();
        /** Whether the line over the last quote read said "You". */
        boolean saidYou;

        EditedChat(final JsonObject one)
        {
            group = one.get("group").getAsBoolean();
            inGroup(group);
            final InMemoryOrma db = (InMemoryOrma) TrifaToxService.orma;
            HelperReply.REPLY_TARGETS = new ReplyTargetTombstones.Store(new MemoryRows());
            final List<Message> messages = new ArrayList<>();
            final List<GroupMessage> groupMessages = new ArrayList<>();
            for (final JsonElement e : one.getAsJsonArray("log"))
            {
                final JsonObject row = e.getAsJsonObject();
                final boolean edited = row.has("edited") && row.get("edited").getAsBoolean();
                final boolean deleted = row.has("deleted") && row.get("deleted").getAsBoolean();
                if (group)
                {
                    final GroupMessage m = groupRowOf(row);
                    m.edited = edited;
                    m.id = db.insertIntoGroupMessage(m);
                    ids.put(number(row, "row"), m.id);
                    if (deleted)
                    {
                        // Deleted here, by its author: its mark is kept for the replies to it.
                        HelperReply.rememberDeletedReplyTarget(m);
                        db.deleteFromGroupMessage().idEq(m.id).execute();
                    }
                    else
                    {
                        groupMessages.add(m);
                    }
                }
                else
                {
                    final Message m = directRowOf(row);
                    m.edited = edited;
                    m.id = db.insertIntoMessage(m);
                    ids.put(number(row, "row"), m.id);
                    if (deleted)
                    {
                        HelperReply.rememberDeletedReplyTarget(m);
                        db.deleteFromMessage().idEq(m.id).execute();
                    }
                    else
                    {
                        messages.add(m);
                    }
                }
            }
            if (group)
            {
                showGroup(groupMessages.toArray(new GroupMessage[0]));
            }
            else
            {
                showDirect(messages.toArray(new Message[0]));
            }
        }

        /** What the quote over a reply under the head shows, said as the screen says it. */
        String quoteOf(final JsonObject ask, final Context words)
        {
            final long id = (number(ask, "id") == 0L) ? 0L : ids.get(number(ask, "id"));
            final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(
                    wire(head(id, number(ask, "ms"), ask.get("author").isJsonNull() ? null
                                                                                   : ask.get("author").getAsString(),
                              "", ask.get("words").getAsString())) + "Thank you").reply;
            // An id is of a row here in a reply of ours alone; the reply an hour on, or when the case says.
            final String writer = (id == 0L) ? "A" : "me";
            final long at = ask.get("at").isJsonNull() ? 3_600_000L : number(ask, "at");
            if (group)
            {
                HelperReply.markDeletedTarget(reply, groupText(ELSEWHERE, writer, true, at, "Thank you"));
            }
            else
            {
                HelperReply.markDeletedTarget(reply, directText(ELSEWHERE, writer, at, "Thank you"));
            }
            saidYou = reply.authorIsSelf;
            return reply.targetDeleted ? value("chat_reply_deleted")
                                       : MessageReplyHelper.quoteForDisplay(context, MessageReplyHelper.shownWords(
                                               words, reply), 160);
        }

        private GroupMessage groupRowOf(final JsonObject row)
        {
            final GroupMessage m = groupText(number(row, "row"), row.get("author").getAsString(),
                                             row.get("confirmed").getAsBoolean(), number(row, "ms"), words(row));
            if (!isText(row))
            {
                m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
                m.msg_id_hash = row.has("album") ? tagOf(row) : null;
            }
            return m;
        }

        private Message directRowOf(final JsonObject row)
        {
            final Message m = directText(number(row, "row"), row.get("author").getAsString(), number(row, "ms"),
                                         words(row));
            if (!isText(row))
            {
                m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
                m.state = TOX_FILE_CONTROL_CANCEL.value;
                m.filedb_id = m.id;
                m.filetransfer_id = -1L;
                m.filename_fullpath = "content://khandaq/" + m.id;
                m.ft_id_anchor_hex = row.has("album") ? tagOf(row) : null;
            }
            else if (row.has("album"))
            {
                // The caption of an album to a person names its album by the msgV3 id (ReplyCaptionTest).
                m.msg_idv3_hash = tagOf(row);
            }
            return m;
        }
    }

    /** KHANDAQ (B1): the rows of a profile in memory, where the marks of the messages deleted here are kept. */
    private static final class MemoryRows implements GroupMessageTombstones.Rows
    {
        private final Map<String, String> rows = new HashMap<>();

        @Override
        public boolean ready()
        {
            return true;
        }

        @Override
        public String get(final String key)
        {
            return rows.get(key);
        }

        @Override
        public void put(final String key, final String value)
        {
            rows.put(key, value);
        }

        @Override
        public void remove(final String key)
        {
            rows.remove(key);
        }
    }

    /** A case of the vectors on the rows of the client: all of them in the list, or in the database alone. */
    private final class Chat
    {
        private final boolean group;
        private final List<Message> messages = new ArrayList<>();
        private final List<GroupMessage> groupMessages = new ArrayList<>();

        Chat(final JsonObject one, final boolean shown)
        {
            group = one.get("group").getAsBoolean();
            final InMemoryOrma db = chat(group, one.getAsJsonObject("known"));
            // KHANDAQ (GRP-37): the file of a row that came in the fields of its BEGIN is read from the database.
            final boolean stored = !shown || (inBegin(one, 0L) != null);
            for (final JsonElement e : one.getAsJsonArray("log"))
            {
                final JsonObject row = e.getAsJsonObject();
                final long id = number(row, "row");
                if (group)
                {
                    final GroupMessage m = groupRow(one, row);
                    groupMessages.add(m);
                    if (stored)
                    {
                        assertEquals(id, db.insertIntoGroupMessage(m));
                    }
                }
                else
                {
                    final Message m = directRow(row);
                    messages.add(m);
                    if (!shown)
                    {
                        assertEquals(id, db.insertIntoMessage(m));
                    }
                }
            }
            MessageListFragment.show_only_files = !shown;
            GroupMessageListFragment.group_show_only_files = !shown;
            if (group)
            {
                showGroup(shown ? groupMessages.toArray(new GroupMessage[0])
                                : new GroupMessage[]{groupText(ELSEWHERE, "A", true, 0L, "no lesson")});
            }
            else
            {
                showDirect(shown ? messages.toArray(new Message[0])
                                 : new Message[]{directText(ELSEWHERE, "A", 0L, "no lesson")});
            }
        }

        /** A reply begun to a row: what its head says, and what stands over the field. */
        void write(final String says, final JsonObject ask)
        {
            ChatReplyPreviewController.clear();
            final int at = (int) number(ask, "row") - 1;
            if (group)
            {
                // KHANDAQ (GRP-37): with the plurals of an album, whose label a reply quotes (ReplyCaptionTest).
                ChatReplyPreviewController.startReplyToGroupMessage(ReplyCaptionTest.words(context),
                                                                    groupMessages.get(at));
            }
            else
            {
                ChatReplyPreviewController.startReplyToMessage(context, messages.get(at));
            }
            final MessageReplyHelper.ReplyMeta begun = ChatReplyPreviewController.peekPending();
            assertNotNull(says, begun);
            if (ask.has("id"))
            {
                // KHANDAQ (GRP-37): the row the head names, and the words it quotes.
                assertEquals(says, number(ask, "id"), begun.localMessageId);
                assertEquals(says, ask.get("words").getAsString(), begun.previewText);
            }
            assertGoesOut(says, ask, begun);
            assertEquals(says, over(ask), ChatReplyPreviewController.barTitle(context, begun));
            assertEquals(says, spokenOver(ask), ChatReplyPreviewController.barSpoken(context, begun));
            if (ask.has("ms"))
            {
                // KHANDAQ (inbox #162): the time it carries, when it was sent, never when it came here.
                assertEquals(says, T0 + number(ask, "ms"),
                             MessageReplyHelper.parse(MessageReplyHelper.encode(begun, "Thank you")).reply.sortTimestampMs);
            }
        }

        /** A head over a quote: whom the line over it names. */
        void read(final String says, final JsonObject ask)
        {
            final long id = number(ask, "id");
            final MessageReplyHelper.ReplyMeta reply = MessageReplyHelper.parse(
                    wire(head(id, number(ask, "ms"), ask.get("author").isJsonNull() ? null
                                                                                   : ask.get("author").getAsString(),
                              ask.get("name").getAsString(), ask.get("words").getAsString())) + "Thank you").reply;
            final JsonElement row = ask.get("reply");
            // An id is of a row here in a reply of ours alone.
            final String writer = (id == 0L) ? "A" : "me";
            if (group)
            {
                HelperReply.nameQuotedAuthor(reply, row.isJsonNull()
                                                    ? groupText(ELSEWHERE, writer, true, 600_000L, "Thank you")
                                                    : groupMessages.get(row.getAsInt() - 1));
            }
            else
            {
                HelperReply.nameQuotedAuthor(reply, row.isJsonNull()
                                                    ? directText(ELSEWHERE, writer, 600_000L, "Thank you")
                                                    : messages.get(row.getAsInt() - 1));
            }
            final String shows = ask.get("shows").getAsString();
            final boolean ours = "you".equals(shows);
            final String of = (ours || ask.get("of").isJsonNull()) ? null : keyOf(ask.get("of").getAsString());
            assertEquals(says, ours, reply.authorIsSelf);
            assertEquals(says, of, reply.authorKey);
            assertEquals(says, "unconfirmed".equals(shows), reply.authorUnconfirmed);
            final String said;
            switch (shows)
            {
                case "you":
                    said = value("chat_reply_self_name");
                    break;
                case "label":
                    said = group ? HelperFriend.member_fallback_label(of) : HelperFriend.contact_fallback_label(of);
                    break;
                case "unconfirmed":
                    said = value("air_group_author_unconfirmed");
                    break;
                case "unknown":
                    said = value("chat_reply_unknown_sender");
                    break;
                default:
                    said = ask.get("said").getAsString();
                    break;
            }
            assertEquals(says, said, MessageReplyHelper.shownAuthor(context, reply));
            assertEquals(says, ask.get("name").getAsString(), reply.senderName);
        }

        private GroupMessage groupRow(final JsonObject one, final JsonObject row)
        {
            final GroupMessage m = groupText(number(row, "row"), row.get("author").getAsString(),
                                             row.get("confirmed").getAsBoolean(), number(row, "ms"), words(row));
            if (!isText(row))
            {
                m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
                m.msg_id_hash = row.has("album") ? tagOf(row) : null;
            }
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a file whose caption came in the fields of its BEGIN
            // keeps the hash of the bytes it came in, and each row of that caption the id of the file's row.
            if (inBegin(one, number(row, "row")) != null)
            {
                m.begin_caption = "5e".repeat(32);
            }
            if (row.has("inBegin"))
            {
                m.begin_caption = Long.toString(number(row, "inBegin"));
            }
            if (row.has("via"))
            {
                m.tox_group_peer_pubkey_syncer_01 = keyOf(row.get("via").getAsString());
            }
            m.private_message = (row.has("private") && row.get("private").getAsBoolean()) ? 1 : 0;
            if (row.has("arrived"))
            {
                // KHANDAQ (inbox #162): a row of the history of the group, kept as HelperGroup keeps one: the time of
                // its record, and the moment it came here.
                m.rcvd_timestamp = T0 + number(row, "arrived");
                m.was_synced = true;
            }
            return m;
        }

        private Message directRow(final JsonObject row)
        {
            final Message m = directText(number(row, "row"), row.get("author").getAsString(), number(row, "ms"),
                                         words(row));
            if (row.has("arrived"))
            {
                // A text that came here after its author sent it: the time its msgV3 trailer says, and when it came.
                m.rcvd_timestamp = T0 + number(row, "arrived");
            }
            if (!isText(row))
            {
                m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
                m.state = TOX_FILE_CONTROL_CANCEL.value;
                m.filedb_id = m.id;
                m.filetransfer_id = -1L;
                m.filename_fullpath = "content://khandaq/" + m.id;
                m.ft_id_anchor_hex = row.has("album") ? tagOf(row) : null;
            }
            return m;
        }
    }

    /** What a case says of a head is what travels. */
    private static void assertGoesOut(final String says, final JsonObject expected,
                                      final MessageReplyHelper.ReplyMeta begun)
    {
        final MessageReplyHelper.ReplyMeta sent =
                MessageReplyHelper.parse(MessageReplyHelper.encode(begun, "Thank you")).reply;
        assertEquals(says, tailOf(expected.get("author")), sent.senderPubkeyTail);
        assertEquals(says, expected.get("name").getAsString(), sent.senderName);
    }

    /** What stands over the field, in words. */
    /** KHANDAQ (redesign v2, W1): what the bar shows, the author alone, as the kit's quote. */
    private static String over(final JsonObject ask)
    {
        switch (ask.get("over").getAsString())
        {
            case "you":
                return NameRules.isolate(value("chat_reply_self_name"));
            case "name":
                final JsonObject head = ask.has("goesOut") ? ask.getAsJsonObject("goesOut") : ask;
                return NameRules.isolate(head.get("name").getAsString());
            default:
                return value("chat_reply_header_message");
        }
    }

    /** What TalkBack hears of it: the words of before. */
    private static String spokenOver(final JsonObject ask)
    {
        switch (ask.get("over").getAsString())
        {
            case "you":
                return value("chat_reply_header_self");
            case "name":
                final JsonObject head = ask.has("goesOut") ? ask.getAsJsonObject("goesOut") : ask;
                return value("chat_reply_header").replace("%1$s", NameRules.isolate(head.get("name").getAsString()));
            default:
                return value("chat_reply_header_message");
        }
    }

    /** A chat of Amina, Bilal and us; nobody has an alias. */
    private void inGroup(final boolean group)
    {
        final JsonObject known = new JsonObject();
        for (final String[] person : new String[][]{{"me", "Yusuf"}, {"A", "Amina"}, {"B", "Bilal"}})
        {
            final JsonObject name = new JsonObject();
            name.addProperty("name", person[1]);
            known.add(person[0], name);
        }
        chat(group, known);
    }

    private String gid;

    /** The people of a chat, and a database with them. */
    private InMemoryOrma chat(final boolean group, final JsonObject known)
    {
        final InMemoryOrma db = new InMemoryOrma();
        TrifaToxService.orma = db;
        MainActivity.message_list_fragment = null;
        MainActivity.group_message_list_fragment = null;
        TRIFAGlobals.global_my_name = known.getAsJsonObject("me").get("name").getAsString();
        groups++;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x73);
        chatId[31] = (byte) groups;
        NamesIncomingBypassTest.Tox.reset(11_500L + groups, chatId);
        gid = HelperGroup.tox_group_by_groupnum__wrapper(11_500L + groups);
        long peer = 3L;
        for (final Map.Entry<String, JsonElement> person : known.entrySet())
        {
            if ("me".equals(person.getKey()))
            {
                continue;
            }
            final String key = keyOf(person.getKey());
            final String name = person.getValue().getAsJsonObject().get("name").getAsString();
            if (group)
            {
                NamesIncomingBypassTest.Tox.member(peer++, key, name);
                final GroupPeerDB member = new GroupPeerDB();
                member.group_identifier = gid;
                member.tox_group_peer_pubkey = key;
                member.peer_name = name;
                member.first_join_timestamp = T0;
                member.last_update_timestamp = T0;
                db.insertIntoGroupPeerDB(member);
            }
            else if (A.equals(key))
            {
                final JsonElement alias = person.getValue().getAsJsonObject().get("alias");
                final FriendList friend = new FriendList();
                friend.tox_public_key_string = key;
                friend.name = name;
                friend.alias_name = (alias == null) ? "" : alias.getAsString();
                db.insertIntoFriendList(friend);
            }
        }
        return db;
    }

    private GroupMessagelistAdapter showGroup(final GroupMessage... rows)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment();
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.group_message_list_fragment = group;
        return group.adapter;
    }

    private MessagelistAdapter showDirect(final Message... rows)
    {
        final MessageListFragment chat = new MessageListFragment();
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(Arrays.asList(rows)));
        MainActivity.message_list_fragment = chat;
        return chat.adapter;
    }

    /** The rows a list draws again without being told what changed in them. */
    private static final class Drawn extends RecyclerView.AdapterDataObserver
    {
        final Set<Integer> rows = new TreeSet<>();

        @Override
        public void onItemRangeChanged(final int from, final int count, final Object payload)
        {
            if (payload == null)
            {
                for (int i = from; i < from + count; i++)
                {
                    rows.add(i);
                }
            }
        }
    }

    // ---- rows ----

    private GroupMessage groupText(final long id, final String author, final boolean confirmed, final long ms,
                                   final String words)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.group_identifier = gid;
        m.tox_group_peer_pubkey = keyOf(author);
        m.direction = ("me".equals(author) && confirmed) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        if (!confirmed)
        {
            m.TRIFA_SYNC_TYPE = TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        }
        return m;
    }

    private static Message directText(final long id, final String author, final long ms, final String words)
    {
        final Message m = new Message();
        m.id = id;
        m.tox_friendpubkey = A;
        m.direction = "me".equals(author) ? 1 : 0;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = T0 + ms;
        m.rcvd_timestamp = T0 + ms;
        m.text = words;
        return m;
    }

    private static boolean isText(final JsonObject row)
    {
        return "text".equals(row.get("kind").getAsString());
    }

    /** The text of a row, for a file its name. */
    private static String words(final JsonObject row)
    {
        if (isText(row))
        {
            return row.get("words").getAsString();
        }
        if (row.has("name"))
        {
            return row.get("name").getAsString();
        }
        switch (row.get("kind").getAsString())
        {
            case "photo":
                return "photo" + number(row, "row") + ".jpg";
            case "video":
                return "clip" + number(row, "row") + ".mp4";
            default:
                return "notes" + number(row, "row") + ".pdf";
        }
    }

    private static String tagOf(final JsonObject row)
    {
        final JsonObject album = row.getAsJsonObject("album");
        final String id = String.format(java.util.Locale.ROOT, "%016x", 0x0123456789abcdefL + number(album, "of"));
        return MediaAlbumTest.item(id, (int) number(album, "index"), (int) number(album, "count"), 0,
                                   album.get("caption").getAsBoolean());
    }

    /**
     * KHANDAQ (GRP-37): the first row of a case that came in the fields of the BEGIN of the row {@code file}, of any
     * file for 0; null for none.
     */
    private static JsonObject inBegin(final JsonObject one, final long file)
    {
        for (final JsonElement e : one.getAsJsonArray("log"))
        {
            final JsonObject row = e.getAsJsonObject();
            if (row.has("inBegin") && ((file == 0L) || (number(row, "inBegin") == file)))
            {
                return row;
            }
        }
        return null;
    }

    /** A head; author null names nobody by a key. */
    private static MessageReplyHelper.ReplyMeta head(final long id, final long ms, final String author,
                                                     final String name, final String words)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = id;
        meta.senderPubkeyTail = (author == null) ? "" : MessageReplyHelper.pubkeyTail(keyOf(author));
        meta.sortTimestampMs = T0 + ms;
        meta.senderName = name;
        meta.previewText = words;
        return meta;
    }

    /** A head as it travels, with no words after it. */
    private static String wire(final MessageReplyHelper.ReplyMeta head)
    {
        return "[KQ|" + head.localMessageId + "|" + head.senderPubkeyTail + "|" + head.sortTimestampMs + "|"
               + head.senderName + "]\n" + head.previewText + "\n[KQ/end]\n";
    }

    private static String tailOf(final JsonElement author)
    {
        return author.isJsonNull() ? "" : MessageReplyHelper.pubkeyTail(keyOf(author.getAsString()));
    }

    private static String keyOf(final String author)
    {
        switch (author)
        {
            case "me":
                return ME;
            case "A":
                return A;
            case "B":
                return B;
            case "C":
                return C;
            default:
                assertEquals("X", author);
                return X;
        }
    }

    private static String key(final String pair)
    {
        return String.join("", Collections.nCopies(32, pair));
    }

    private static long number(final JsonObject from, final String name)
    {
        return from.get(name).getAsLong();
    }

    private static String value(final String name)
    {
        return GroupRelayedHistoryTest.AppStrings.value(name);
    }

    private static JsonObject heads() throws Exception
    {
        return vectors().getAsJsonObject("heads");
    }

    private static JsonObject vectors() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                         .getAsJsonObject();
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }
}
