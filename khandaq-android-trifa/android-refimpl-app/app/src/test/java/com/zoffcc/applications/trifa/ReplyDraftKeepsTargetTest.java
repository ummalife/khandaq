package com.zoffcc.applications.trifa;

import android.app.Activity;

import com.vanniktech.emoji.EmojiEditText;
import com.vanniktech.emoji.EmojiManager;
import com.vanniktech.emoji.google.GoogleEmojiProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #99): the draft of a chat keeps the message it answers. Only the words were kept: a reply begun and
 * left (back to the chat list, over to another chat, the screen rebuilt) came back as bare text and went out as a
 * message of its own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplyDraftKeepsTargetTest
{
    private static MessageReplyHelper.ReplyMeta reply(final String name, final String preview, final String self)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = 4711;
        meta.senderPubkeyTail = "0A1B2C3D";
        meta.sortTimestampMs = 1764576000123L;
        meta.senderName = name;
        meta.previewText = preview;
        meta.localSenderName = self;
        return meta;
    }

    private static void assertSameReply(final MessageReplyHelper.ReplyMeta expected,
                                        final MessageReplyHelper.ReplyMeta actual)
    {
        assertNotNull(actual);
        assertEquals(expected.localMessageId, actual.localMessageId);
        assertEquals(expected.senderPubkeyTail, actual.senderPubkeyTail);
        assertEquals(expected.sortTimestampMs, actual.sortTimestampMs);
        assertEquals(expected.senderName, actual.senderName);
        assertEquals(expected.previewText, actual.previewText);
        assertEquals(expected.localSenderName, actual.localSenderName);
    }

    @Test
    public void a_kept_reply_comes_back_whole()
    {
        // A message of the other person's, with what the reply header itself cannot carry: | ] quotes, line breaks.
        final MessageReplyHelper.ReplyMeta theirs =
                reply("Amina", "line one\nline two | \"A\" ] [KQ/end] السلام 👋", null);
        assertSameReply(theirs, ChatDraftHelper.decode_reply(ChatDraftHelper.encode_reply(theirs)));
        // One of ours: the bar says "You", the header names us as the others know us.
        final MessageReplyHelper.ReplyMeta ours = reply("Musa", "see you at five", "You");
        assertSameReply(ours, ChatDraftHelper.decode_reply(ChatDraftHelper.encode_reply(ours)));
    }

    @Test
    public void a_name_kept_by_an_older_version_goes_out_cleaned()
    {
        // KHANDAQ (inbox #115): as every name in a header; a word in place of one is none (ReplyHeadsTest).
        assertEquals("Amina A", ChatDraftHelper.decode_reply(
                ChatDraftHelper.encode_reply(reply("Amina\n| \"A\" ]", "line one", null))).senderName);
    }

    @Test
    public void the_kept_reply_writes_the_header_the_reply_wrote()
    {
        final MessageReplyHelper.ReplyMeta theirs = reply("Amina", "line one", null);
        assertEquals(MessageReplyHelper.encode(theirs, "words"),
                     MessageReplyHelper.encode(ChatDraftHelper.decode_reply(ChatDraftHelper.encode_reply(theirs)),
                                               "words"));
    }

    @Test
    public void nothing_to_keep_and_nothing_kept()
    {
        assertNull(ChatDraftHelper.encode_reply(null));
        assertNull(ChatDraftHelper.encode_reply(reply("Amina", null, null)));
        assertNull(ChatDraftHelper.encode_reply(reply("Amina", "", null)));
        assertNull(ChatDraftHelper.encode_reply(reply("Amina", "   ", null)));
        assertNull(ChatDraftHelper.decode_reply(null));
        assertNull(ChatDraftHelper.decode_reply(""));
        assertNull(ChatDraftHelper.decode_reply("not a reply"));
        assertNull(ChatDraftHelper.decode_reply("{\"id\":1}"));
        assertNull(ChatDraftHelper.decode_reply("{\"id\":1,\"tail\":\"\",\"ts\":2,\"name\":\"A\",\"preview\":\" \"}"));
    }

    @Test
    public void the_bar_gives_a_chat_its_own_reply_only()
    {
        EmojiManager.install(new GoogleEmojiProvider());
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final EmojiEditText field = new EmojiEditText(activity);
        final EmojiEditText other = new EmojiEditText(activity);
        final MessageReplyHelper.ReplyMeta kept = reply("Amina", "line one", null);
        try
        {
            ChatReplyPreviewController.bind(activity, field);
            ChatReplyPreviewController.restoreReply(activity, kept);
            assertSame(kept, ChatReplyPreviewController.pendingReplyFor(field));
            // Not for another chat screen's field, nor for none.
            assertNull(ChatReplyPreviewController.pendingReplyFor(other));
            assertNull(ChatReplyPreviewController.pendingReplyFor(null));

            // Sent: the header goes with the words, and the draft keeps no reply after it.
            final MessageReplyHelper.ParsedMessage sent =
                    MessageReplyHelper.parse(ChatReplyPreviewController.composeOutgoingText("words"));
            assertEquals("words", sent.bodyText);
            assertNotNull(sent.reply);
            assertEquals(kept.localMessageId, sent.reply.localMessageId);
            assertEquals(kept.sortTimestampMs, sent.reply.sortTimestampMs);
            assertNull(ChatReplyPreviewController.pendingReplyFor(field));

            // A chat whose draft keeps no reply opens with none pending, not even one left over another field.
            ChatReplyPreviewController.restoreReply(activity, kept);
            ChatReplyPreviewController.restoreReply(activity, null);
            assertNull(ChatReplyPreviewController.pendingReplyFor(field));
            assertNull(ChatReplyPreviewController.peekPending());
        }
        finally
        {
            ChatReplyPreviewController.unbind(field);
        }
    }

    @Test
    public void the_one_to_one_chat_keeps_and_brings_back_the_reply_with_its_words() throws IOException
    {
        final String chat = AntispamOnRequestTest.code(source("MessageListActivity.java"));
        final String keep = "ChatDraftHelper.save_friend_reply(pk,ChatReplyPreviewController.pendingReplyFor(ml_new_message));";
        assertTrue(bare(body(chat, "protected void onPause()"))
                           .contains("ChatDraftHelper.save_friend_draft(pk,ml_new_message.getText().toString());" + keep));
        final String switched = bare(body(chat, "protected void onNewIntent(Intent intent)"));
        final String keepSwitched = "ChatDraftHelper.save_friend_draft(friend_pubkey,ml_new_message.getText().toString());"
                                    + "ChatDraftHelper.save_friend_reply(friend_pubkey,"
                                    + "ChatReplyPreviewController.pendingReplyFor(ml_new_message));";
        assertTrue(switched.contains(keepSwitched));
        assertTrue(switched.indexOf(keepSwitched) < switched.indexOf("recreate();"));
        assertOpensWithItsOwnReply(body(chat, "protected void onCreate(Bundle savedInstanceState)"),
                                   "ChatReplyPreviewController.bind(this,ml_new_message);",
                                   "ChatDraftHelper.open_friend(friend_pubkey,this::take_late_draft);",
                                   "ml_new_message.setSelection(Math.min(draft.length(),ml_new_message.length()));}"
                                   + "draft_reply=kept.reply;",
                                   "if (!restored_shared_text)");
        assertTakesALateDraftOnlyIntoItsOwnEmptyField(body(chat, "private void take_late_draft("), "ml_new_message");
    }

    @Test
    public void the_group_keeps_and_brings_back_the_reply_with_its_words() throws IOException
    {
        final String group = AntispamOnRequestTest.code(source("GroupMessageListActivity.java"));
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): those of the place on screen, General's the group's of
        // before (ForumTopicScreenWiringTest).
        final String keep = "ChatDraftHelper.save_group_draft(chat_id(),ml_new_group_message.getText().toString());"
                            + "ChatDraftHelper.save_group_reply(chat_id(),"
                            + "ChatReplyPreviewController.pendingReplyFor(ml_new_group_message));";
        assertTrue(bare(body(group, "protected void onPause()")).contains(keep));
        final String switched = bare(body(group, "protected void onNewIntent(Intent intent)"));
        assertTrue(switched.contains(keep));
        assertTrue(switched.indexOf(keep) < switched.indexOf("recreate();"));
        assertOpensWithItsOwnReply(body(group, "protected void onCreate(Bundle savedInstanceState)"),
                                   "ChatReplyPreviewController.bind(this,ml_new_group_message);",
                                   "ChatDraftHelper.open_group((goes_on!=null)?goes_on.holds():chat_id(),"
                                   + "this::take_late_draft);",
                                   "ml_new_group_message.setSelection(Math.min(draft.length(),ml_new_group_message.length()));}"
                                   + "draft_reply=kept.reply;",
                                   "if (!restored_shared_text &&");
        assertTakesALateDraftOnlyIntoItsOwnEmptyField(body(group, "private void take_late_draft("),
                                                      "ml_new_group_message");
    }

    /**
     * The words come back and the reply they answer is read beside them, after the bar is bound; the bar then takes
     * that reply or none in every case, shared text too, so no reply begun over another chat stays pending.
     * KHANDAQ (ANR, 16.12.2026): both come from ChatDraftHelper.open_friend or open_group, read off the main thread.
     */
    private static void assertOpensWithItsOwnReply(final String created, final String bind, final String open,
                                                   final String take, final String draftOnly)
    {
        final String opened = bare(created);
        final String restore = "ChatReplyPreviewController.restoreReply(this,draft_reply);";
        assertTrue(opened.contains(open));
        assertTrue(opened.contains(take));
        assertTrue(opened.indexOf(bind) >= 0);
        assertTrue(opened.indexOf(bind) < opened.indexOf(open));
        assertTrue(opened.indexOf(open) < opened.indexOf(take));
        assertTrue(opened.indexOf(take) < opened.indexOf(restore));
        assertEquals(opened.indexOf(restore), opened.lastIndexOf(restore));
        assertFalse(bare(body(created, draftOnly)).contains("restoreReply"));
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): a draft read after the screen drew comes into its field only while that is empty, and
     * its reply only while the bar is this screen's with nothing begun over it: never into another chat's bar.
     */
    private static void assertTakesALateDraftOnlyIntoItsOwnEmptyField(final String late, final String field)
    {
        final String taken = bare(late);
        final String empty = "(" + field + ".length()>0)";
        final String own = "ChatReplyPreviewController.waitsEmptyFor(" + field + ")";
        final String restore = "ChatReplyPreviewController.restoreReply(this,kept.reply);";
        assertTrue(taken.contains(empty));
        assertTrue(taken.indexOf(empty) < taken.indexOf(field + ".setText(draft);"));
        assertTrue(taken.contains(own));
        assertTrue(taken.indexOf(own) < taken.indexOf(restore));
    }

    @Test
    public void a_cleared_draft_drops_its_reply_too() throws IOException
    {
        // The sends and a removed contact clear the draft: the reply goes with it.
        final String drafts = AntispamOnRequestTest.code(source("ChatDraftHelper.java"));
        assertTrue(bare(body(drafts, "static void clear_friend_draft(final String friend_pubkey)"))
                           .contains("save_friend_reply(friend_pubkey,null);"));
        assertTrue(bare(body(drafts, "static void clear_group_draft(final String group_identifier)"))
                           .contains("save_group_reply(group_identifier,null);"));
        // A contact removed from its chat leaves no reply for onPause to keep. KHANDAQ (19.12.2026): the bar first, as
        // an edit it ends gives the field back its draft, then the field empties.
        final String removed = bare(body(AntispamOnRequestTest.code(source("AirChatPanel.java")),
                                         "private void removeContact(final String key)"));
        assertTrue(removed.contains("ChatReplyPreviewController.clear();"
                                    + "HelperGeneric.clear_chat_input_field(field);"
                                    + "ChatDraftHelper.clear_friend_draft(key);"));
    }

    private static String source(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final File file = new File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String bare(final String text)
    {
        return text.replaceAll("\\s+", "");
    }

    /** The body of the method that head opens; braces inside string and char literals do not count. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        assertTrue("no opening brace after " + head, open >= 0);
        int depth = 0;
        char quote = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (quote != 0)
            {
                if (c == '\\')
                {
                    i++;
                }
                else if (c == quote)
                {
                    quote = 0;
                }
                continue;
            }
            if ((c == '"') || (c == '\''))
            {
                quote = c;
            }
            else if (c == '{')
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
        throw new AssertionError("unbalanced braces after " + head);
    }
}
