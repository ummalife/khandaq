package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md §5, 12.8 and 12.15): the place of a group that a conversation shows. A
 * group without topics is shown as it always was ({@link Kind#GROUP}). A group with topics is shown as its feed, every
 * row of it, the way Show as messages shows it ({@link Kind#FEED}), as General, its rows that stand in no topic
 * ({@link Kind#GENERAL}), or as one topic ({@link Kind#TOPIC}).
 * <p>
 * A place keys what a conversation keeps of its own: {@link #chatId} its draft, the reply begun in it and its pins;
 * {@link #viewId} the place it is left at, its badges and its unread mark. General's keys are the group's of before,
 * so nothing kept for a group moves when it gets topics; the feed writes and pins as General. Pure: the screens,
 * HelperGroup and the stores ask it.
 */
final class ForumTopicPlace
{
    /** The extra of an intent that opens a place, and the value a screen keeps in its saved state. */
    static final String EXTRA = "forum_topic";
    /** The value of the feed; General's is ForumTopicRules.GENERAL, a topic's its id. */
    static final String FEED_VALUE = "all";
    /** What stands between the group and the topic in the key of a topic. */
    static final String SEPARATOR = "#";
    /** What stands after the group in the view id of the feed: every topic. */
    static final String EVERY_TOPIC = "*";

    enum Kind
    {
        GROUP,
        FEED,
        GENERAL,
        TOPIC
    }

    static final ForumTopicPlace GROUP = new ForumTopicPlace(Kind.GROUP, null);
    static final ForumTopicPlace FEED = new ForumTopicPlace(Kind.FEED, null);
    static final ForumTopicPlace GENERAL = new ForumTopicPlace(Kind.GENERAL, null);

    final Kind kind;
    /** The topic's id for {@link Kind#TOPIC}; null for every other place. */
    @Nullable
    final String topic;

    private ForumTopicPlace(final Kind kind, @Nullable final String topic)
    {
        this.kind = kind;
        this.topic = topic;
    }

    /**
     * The place that {@code value} (an intent's {@link #EXTRA}, or a saved state's) names in a group that has topics
     * here or not: none, the feed's value and one this version does not read open the feed, which leaves nothing out;
     * a group without topics is the group as before, whatever the value.
     */
    static ForumTopicPlace of(@Nullable final String value, final boolean groupHasTopics)
    {
        if (!groupHasTopics)
        {
            return GROUP;
        }
        if (ForumTopicRules.GENERAL.equals(value))
        {
            return GENERAL;
        }
        if (ForumTopicRules.isTopicId(value))
        {
            return new ForumTopicPlace(Kind.TOPIC, value);
        }
        return FEED;
    }

    /** The topic with this id, or General for a value that is no topic id. */
    static ForumTopicPlace ofTopic(@Nullable final String topicId)
    {
        return ForumTopicRules.isTopicId(topicId) ? new ForumTopicPlace(Kind.TOPIC, topicId) : GENERAL;
    }

    /** The value that opens this place again: {@link #of} gives it back; null for a group without topics. */
    @Nullable
    String extra()
    {
        switch (kind)
        {
            case FEED:
                return FEED_VALUE;
            case GENERAL:
                return ForumTopicRules.GENERAL;
            case TOPIC:
                return topic;
            case GROUP:
            default:
                return null;
        }
    }

    /** Whether every row of the group stands here: the group without topics, or its feed. */
    boolean showsEveryRow()
    {
        return (kind == Kind.GROUP) || (kind == Kind.FEED);
    }

    /** Whether a row that stands in {@code rowTopic} (null for General, 12.8) is shown here. */
    boolean shows(@Nullable final String rowTopic)
    {
        if (showsEveryRow())
        {
            return true;
        }
        if (kind == Kind.GENERAL)
        {
            return rowTopic == null;
        }
        return Objects.equals(topic, rowTopic);
    }

    /** The rows of {@code rows} shown here, in their order; the same list where every row is. */
    List<GroupMessage> shownOf(@Nullable final List<GroupMessage> rows)
    {
        if ((rows == null) || showsEveryRow())
        {
            return rows;
        }
        final List<GroupMessage> shown = new ArrayList<>();
        for (final GroupMessage m : rows)
        {
            if ((m != null) && shows(m.forum_topic))
            {
                shown.add(m);
            }
        }
        return shown;
    }

    /** Whether the title of each topic stands over its messages here: the feed's (Show as messages). */
    boolean titles()
    {
        return kind == Kind.FEED;
    }

    /**
     * Whether what is written here goes, in this version: every place but a topic, the feed as General. A text of a
     * topic goes with its block and a file with its tag (12.2, 12.4), which this version does not write yet: until
     * then a topic takes nothing, so that what was meant for it never goes to General, and neither does a reply to a
     * message of one (§6: a reply stands in the topic of what it quotes).
     */
    boolean writes()
    {
        return kind != Kind.TOPIC;
    }

    /**
     * KHANDAQ (rule 53, §6): the topic that a text written here goes into, its block opening it (12.2): that of the
     * message of the group its reply answers, none for one of General, wherever it is written; with no reply, or a
     * quote of words alone, the place's: a topic's id, none for General, the feed and a group without topics. Null for
     * none, as General writes no block.
     */
    @Nullable
    String sendsInto(@Nullable final MessageReplyHelper.ReplyMeta reply)
    {
        if ((reply != null) && (reply.localMessageId > 0L))
        {
            return ForumTopicRules.isTopicId(reply.forumTopic) ? reply.forumTopic : null;
        }
        return (kind == Kind.TOPIC) ? topic : null;
    }

    /**
     * The id that this place's draft, the reply begun in it and its pins are kept by: a topic's group and its id, the
     * group's own for every other place.
     */
    String chatId(final String group)
    {
        return (kind == Kind.TOPIC) ? group + SEPARATOR + topic : group;
    }

    /**
     * The id that the place this screen is left at, its badges and its unread mark are kept by: a topic's own, the
     * feed's (every topic), the group's for General and for a group without topics.
     */
    String viewId(final String group)
    {
        switch (kind)
        {
            case TOPIC:
                return group + SEPARATOR + topic;
            case FEED:
                return group + SEPARATOR + EVERY_TOPIC;
            case GROUP:
            case GENERAL:
            default:
                return group;
        }
    }

    /** The id of the place that a row of a group stands in (its pins): its topic's, or the group's for General. */
    static String chatIdOfRow(final GroupMessage m)
    {
        return ForumTopicRules.isTopicId(m.forum_topic) ? m.group_identifier + SEPARATOR + m.forum_topic
                                                        : m.group_identifier;
    }

    @Override
    public boolean equals(final Object other)
    {
        if (this == other)
        {
            return true;
        }
        if (!(other instanceof ForumTopicPlace))
        {
            return false;
        }
        final ForumTopicPlace that = (ForumTopicPlace) other;
        return (kind == that.kind) && Objects.equals(topic, that.topic);
    }

    @Override
    public int hashCode()
    {
        return Objects.hash(kind, topic);
    }

    @NonNull
    @Override
    public String toString()
    {
        return (topic == null) ? kind.name() : kind.name() + ":" + topic;
    }
}
