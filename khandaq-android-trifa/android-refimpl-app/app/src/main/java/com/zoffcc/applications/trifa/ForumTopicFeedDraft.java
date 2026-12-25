package com.zoffcc.applications.trifa;

import android.text.TextUtils;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rules 47, 57 and 58): where the field of the feed keeps its text and the
 * reply over it, for one opening of the feed. Each save puts them into the draft of exactly one place: General's, the
 * feed's own, or, for a reply to a message of a topic T, T's while the draft of T is empty or holds the text that this
 * field saved there last; else General's, the reply with it, and its send still goes to T by its block. A save into
 * another place than the one before moves the text whole: the draft that held it is cleared. An opening starts from
 * the draft of General, so a draft of T that the feed saved in an opening before is T's own. On the main thread.
 */
final class ForumTopicFeedDraft
{
    private final String group;
    private final String general;
    /** The place whose draft holds the field's text: its chat id (ForumTopicPlace.chatId). */
    private String savedInto;
    /** That text as the draft keeps it; null for none. */
    @Nullable
    private String savedText;

    /** The feed of {@code group} opens, its field holding {@code opened}: the text of General's draft, or none yet. */
    ForumTopicFeedDraft(final String group, @Nullable final String opened)
    {
        this.group = group;
        general = ForumTopicPlace.GENERAL.chatId(group);
        savedInto = general;
        savedText = TextUtils.isEmpty(opened) ? null : opened;
    }

    /** Whether {@code reply} answers a message of a topic: a text with it goes into that topic (rule 53). */
    static boolean answersTopic(@Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        return ForumTopicPlace.FEED.sendsInto(reply) != null;
    }

    /**
     * The place whose draft a save of the field takes with {@code reply} over it (rule 58): for a reply to a message
     * of a topic T, T's while its draft is empty or holds the text this field saved there last; else General's.
     */
    String into(@Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        final String topic = ForumTopicPlace.FEED.sendsInto(reply);
        if (topic == null)
        {
            return general;
        }
        final String ofTopic = ForumTopicPlace.ofTopic(topic).chatId(group);
        final String held = ChatDraftHelper.load_group_draft(ofTopic);
        return (TextUtils.isEmpty(held) || (ofTopic.equalsIgnoreCase(savedInto) && held.equals(savedText)))
               ? ofTopic : general;
    }

    /** A save of the field as the screen goes: its text and its reply into the draft of one place (rule 57). */
    void save(@Nullable final String text, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        final String into = into(reply);
        leaveFor(into);
        ChatDraftHelper.save_group_draft(into, (text == null) ? "" : text);
        ChatDraftHelper.save_group_reply(into, reply);
        savedInto = into;
        savedText = ChatDraftHelper.load_group_draft(into);
    }

    /** The field's text went: the draft that held it loses it, and General's, which the empty field saves to now. */
    void sent()
    {
        leaveFor(general);
        ChatDraftHelper.clear_group_draft(general);
        savedInto = general;
        savedText = null;
    }

    /** The field took the text of General's draft, one read late or one that did not go: it holds that one now. */
    void took()
    {
        savedInto = general;
        savedText = ChatDraftHelper.load_group_draft(general);
    }

    /**
     * A text of this field that did not go, and the reply it answered (rules 47 and 58): a reply to a message of a
     * topic goes into the draft that a save would take now, its reply with it, so a text of the topic's own stays; any
     * other text into General's, as before. The place it went into.
     */
    String refused(final String text, @Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if (!answersTopic(reply))
        {
            ChatDraftHelper.save_group_draft(general, text);
            return general;
        }
        final String into = into(reply);
        ChatDraftHelper.save_group_draft(into, text);
        ChatDraftHelper.save_group_reply(into, reply);
        return into;
    }

    /** A save goes into {@code into}: the draft of another place that still holds the field's text is cleared. */
    private void leaveFor(final String into)
    {
        if (!into.equalsIgnoreCase(savedInto)
            && TextUtils.equals(ChatDraftHelper.load_group_draft(savedInto), savedText))
        {
            ChatDraftHelper.clear_group_draft(savedInto);
        }
    }
}
