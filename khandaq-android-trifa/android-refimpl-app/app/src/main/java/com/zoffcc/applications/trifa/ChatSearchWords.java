package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.List;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;

/**
 * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md section 2 rule 2): what a message of a conversation is found by, the
 * words its bubble shows: a text, a caption among them, without the quote of a reply, the markup of a mention or the
 * line of a forward, formatted as the choice of Settings > Chats draws it (the marks Hide the marks leaves out are not
 * there); a place by the coordinates its bubble shows; a file of any kind by its name as its entry shows it, a voice
 * note by the name it carries (its entry shows none), as on iOS and the desktop. A line of the service (a timer's
 * line, a call, a member who joined, a message deleted, an event of a topic taken) has none: it is never found. Read
 * off the main thread: nothing here touches a view.
 */
final class ChatSearchWords
{
    private ChatSearchWords()
    {
    }

    /** The words of a message of a person's chat or Saved Messages; null for one that is never found. */
    @Nullable
    static String of(@Nullable final Message m)
    {
        if ((m == null) || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey))
        {
            return null;
        }
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // A voice note's entry shows no name of it: it is found by the one it carries, as on iOS and the desktop.
            final String name = HelperFiletransfer.outgoingFileName(m);
            return (name != null) ? name : HelperFiletransfer.voiceNoteName(m);
        }
        if (AutoDeleteFriend.isLine(m) || HelperMessageEdit.isLocalCallLogRow(m))
        {
            return null;
        }
        return text(MessageReplyHelper.parse(m.text).bodyText, null);
    }

    /** The words of a message of a group; null for one that is never found. */
    @Nullable
    static String ofGroup(@Nullable final GroupMessage m)
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 10): an event of a topic taken shows as a line of the
        // service in this device's words, never as the sentence its writer's client wrote.
        if ((m == null) || TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey)
            || AutoDeleteGroup.isLine(m) || HelperMessageDelete.isDeletedGroupRow(m) || m.forum_topic_taken)
        {
            return null;
        }
        if (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            final String name = HelperFiletransfer.groupFileName(m);
            return (name != null) ? name : HelperFiletransfer.groupVoiceNoteName(m);
        }
        final GroupMentionHelper.ParsedGroupText parsed = GroupMentionHelper.parse(m.text == null ? "" : m.text);
        return text(parsed.bodyText, parsed.mentions);
    }

    /**
     * The words of a text's body as its bubble draws them (MessageListHolder_text_*, GroupMentionHelper.bindMessageText):
     * a place by its coordinates (HelperLocationMessage.bind); else without the line of a forward (AirForward), and
     * formatted, its links (WebAddress) and mentions never a mark (TextFormatOnWords).
     */
    @Nullable
    private static String text(@Nullable final String body, @Nullable final List<GroupMentionHelper.MentionEntry> mentions)
    {
        if (body == null)
        {
            return null;
        }
        final double[] place = HelperLocationMessage.parse(body);
        if (place != null)
        {
            return HelperLocationMessage.coordinatesText(place[0], place[1]);
        }
        final String words = AirForward.words(body);
        return drawn(words, (mentions == null) ? null : GroupMentionHelper.mentionRanges(words, mentions));
    }

    /** The words as the choice of Settings > Chats draws them: the units Hide the marks leaves out are not there. */
    static String drawn(final String words, @Nullable final List<int[]> mentions)
    {
        return TextFormat.drawn(TextFormat.shown(words, WebAddress.find(words), mentions,
                                                 ChatWordsLook.textFormatting()));
    }
}
