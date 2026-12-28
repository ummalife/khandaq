package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 6 to 8): every list of chats takes a draft with no words for none, says
 * "no messages yet" as a hint where no message is there to show, and says the time of the message its line shows and
 * none without one. Read in the code of the rows, which a unit test does not build (ChatListLineTest asks the words).
 */
public class ChatListLineWiringTest
{
    private static final String GROUP_ENTRY = "static AirModel.Entry groupEntry(final Context context, "
                                              + "final GroupDB group, final int transitCount,";
    private static final String HINT = "preview = context.getString(R.string.air_hint_no_messages); "
                                       + "style = AirModel.PreviewStyle.HINT;";

    @Test
    public void every_list_takes_a_draft_with_no_words_for_none()
    {
        final String repository = java("AirRepository.java");
        assertHolds(body(repository, "private static AirModel.Entry friendEntry("),
                    "final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_friend_draft(publicKey));");
        assertHolds(body(repository, GROUP_ENTRY),
                    "final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_group_draft(groupId));");
        assertHolds(body(java("ForumTopicScreens.java"), "static ListRead readList("),
                    "final String draft = ChatDraftHelper.shown_draft("
                    + "ChatDraftHelper.load_group_draft(place.chatId(g)));");
        // The lists before Air, kept under it, and the ink of their drafts.
        final String helper = java("ChatListUiHelper.java");
        assertHolds(body(helper, "static String friend_last_message_preview("),
                    "final String draft = ChatDraftHelper.shown_draft("
                    + "ChatDraftHelper.load_friend_draft(friend_pubkey));");
        assertHolds(body(helper, "static String group_last_message_preview("),
                    "final String draft = ChatDraftHelper.shown_draft("
                    + "ChatDraftHelper.load_group_draft(group_identifier));");
        final String drafts = java("ChatDraftHelper.java");
        assertHolds(body(drafts, "static boolean has_friend_draft("),
                    "return shown_draft(load_friend_draft(friend_pubkey)) != null;");
        assertHolds(body(drafts, "static boolean has_group_draft("),
                    "return shown_draft(load_group_draft(group_identifier)) != null;");
    }

    @Test
    public void a_row_with_no_message_to_show_says_no_messages_yet()
    {
        final String repository = java("AirRepository.java");
        // A group's row and a topic's, after its draft and its last message.
        assertInOrder(body(repository, GROUP_ENTRY), "if (!TextUtils.isEmpty(draft)) {", "} else if (last != null) {",
                      "} else {" + HINT + "}");
        assertInOrder(body(java("ForumTopicScreens.java"), "static ListRead readList("),
                      "if (!TextUtils.isEmpty(draft)) {", "} else if (last != null) {", "} else {" + HINT + "}");
        // A conference's, until a message is there.
        assertInOrder(body(repository, "private static AirModel.Entry conferenceEntry("),
                      "String preview = context.getString(R.string.air_hint_no_messages);",
                      "AirModel.PreviewStyle style = AirModel.PreviewStyle.HINT;", "if (last != null) {",
                      "style = AirModel.PreviewStyle.MESSAGE;", "AirModel.Reach.group(online), preview, style, null,");
        // A person's and Saved Messages, as before.
        assertHolds(body(repository, "private static AirModel.Entry friendEntry("),
                    "R.string.air_hint_no_messages); style = AirModel.PreviewStyle.HINT;");
        assertHolds(body(repository, "private static AirModel.Entry savedEntry("), HINT);
    }

    @Test
    public void every_row_says_the_time_of_the_message_its_line_shows_and_none_without_one()
    {
        final String repository = java("AirRepository.java");
        assertHolds(body(repository, "private static AirModel.Entry friendEntry("),
                    "last == null ? \"\" : ChatListUiHelper.format_chat_list_time(context, shownMs(last)),");
        assertHolds(body(repository, GROUP_ENTRY),
                    "activity > 0L ? ChatListUiHelper.format_chat_list_time(context, shownMs(last)) : \"\",");
        assertHolds(body(repository, "private static AirModel.Entry savedEntry("),
                    "activity > 0L ? ChatListUiHelper.format_chat_list_time(context, shownMs(last)) : \"\",");
        assertHolds(body(java("ForumTopicScreens.java"), "static ListRead readList("),
                    "activity > 0L ? ChatListUiHelper.format_chat_list_time(context, AirRepository.shownMs(last))"
                    + " : \"\",");
    }

    /** Whether {@code code} holds {@code part}, white space aside. */
    private static void assertHolds(final String code, final String part)
    {
        assertTrue(part, squeezed(code).contains(squeezed(part)));
    }

    /** Whether {@code code} holds the parts in this order, white space aside. */
    private static void assertInOrder(final String code, final String... parts)
    {
        final String[] squeezed = new String[parts.length];
        for (int i = 0; i < parts.length; i++)
        {
            squeezed[i] = squeezed(parts[i]);
        }
        ChatPinsTest.assertInOrder(squeezed(code), squeezed);
    }

    /** Code without its white space (the code is read without its comments). */
    private static String squeezed(final String code)
    {
        return code.replaceAll("\\s+", "");
    }
}
