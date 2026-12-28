package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.TextUtils;

import org.khandaq.messenger.R;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61 to 68): the notification of each place of a group with
 * topics. A message notifies under the key of the place its row stands in (ForumTopicPlace.chatIdOfRow): a topic's,
 * the group's id and the topic's joined; General's, the group's id, as the notification of the group before topics. The
 * chat of a topic's key is its group: the sound, the member who wrote, the photo, the channel and whether the chat is
 * on screen are the group's (HelperMsgNotification.show_msg_notification). The title names the place after the group,
 * and a tap opens the place over the list of the topics. A topic's own mute holds back its messages, as the group's
 * holds back the group's. A push preview of a place goes in the same notification (PushPreviewReceiver). Pure but for
 * the topics held, their mutes and the screens it opens.
 */
final class ForumTopicNotify
{
    /** What stands between the group and the place in a title: the sign between a topic and its author. */
    static final String GROUP_AND_PLACE = ForumTopicScreens.TOPIC_AND_AUTHOR;

    private ForumTopicNotify()
    {
    }

    /** The topic of a topic's key (rule 61); null for every other key: a group's, a contact's, a conference's. */
    @Nullable
    static String topicOf(@Nullable final String key)
    {
        final int at = (key == null) ? -1 : key.indexOf(ForumTopicPlace.SEPARATOR);
        if (at <= 0)
        {
            return null;
        }
        final String topic = key.substring(at + ForumTopicPlace.SEPARATOR.length());
        return ForumTopicRules.isTopicId(topic) ? topic : null;
    }

    /** The chat of a notification's key: the group of a topic's key, the key itself for every other. */
    @Nullable
    static String chatOf(@Nullable final String key)
    {
        return (topicOf(key) == null) ? key : key.substring(0, key.indexOf(ForumTopicPlace.SEPARATOR));
    }

    /**
     * Rule 66: this device's own mute of the topic of a topic's key, its end as a chat's (ChatMute), 0 for none and for
     * every other key: General's mute is the group's. It may read the mutes of the group, once (ForumTopicScreens).
     */
    static long mutedUntil(@Nullable final String key)
    {
        final String topic = topicOf(key);
        return (topic == null) ? 0L : mutedUntil(chatOf(key), topic);
    }

    /** {@link #mutedUntil(String)} of the topic {@code topic} of the group: 0 for General (null) and for no group. */
    static long mutedUntil(@Nullable final String groupId, @Nullable final String topic)
    {
        if (!ForumTopicRules.isTopicId(topic))
        {
            return 0L;
        }
        final Long until = ForumTopicScreens.mutes(groupId).get(topic);
        return (until == null) ? 0L : until;
    }

    /**
     * Rule 67: whether a message that stands in the topic {@code topic} of the group is held back by the topic's own
     * mute, as a group's mute holds back the group's (ChatMute.holdsBack): a mention of us gets through it, but not in
     * Khandaq Community. General (null) has no mute of its own.
     */
    static boolean holdsBack(@Nullable final String groupId, @Nullable final String topic, final boolean mentionsUs)
    {
        final long until = mutedUntil(groupId, topic);
        return (until != 0L) && ChatMute.holdsBack(until, ChatMute.nowSec(), mentionsUs,
                                                   KhandaqCommunity.isCommunity(groupId));
    }

    /**
     * The title of the place a notification's key names (rule 63), as the screens show it (rule 34): a topic's title,
     * Unnamed topic for one not held or held with no name; General's word for the group's key while this device knows
     * the group to have topics (rule 42). Null for any other key, whose notification names its chat alone, as before.
     * It may read the topics held, once (ForumTopicScreens.held): not on the main thread.
     */
    @Nullable
    static String placeTitle(@Nullable final Context context, @Nullable final String key)
    {
        if ((context == null) || (key == null))
        {
            return null;
        }
        final String topic = topicOf(key);
        if (topic != null)
        {
            return ForumTopicScreens.title(context, ForumTopicScreens.held(chatOf(key)).get(topic));
        }
        return ForumTopicPlaces.knowsTopicsOf(key) ? context.getString(R.string.forum_topic_general) : null;
    }

    /**
     * Rule 68: the title of the place of a push preview (rule 40). Of the topic {@code topic}: the receiver's topic of
     * the rule the vectors check (ForumTopicListRules.receiverTopic), the title this device holds for it ({@code held},
     * null for none), else the one the preview carries ({@code carried}, tt), else Unnamed topic, shown as rule 34
     * says, Unnamed topic for one that comes out empty; of none, General's word or null as {@link #placeTitle} says
     * for the group. A process the push started, with no profile open, holds no topic and knows no group to have
     * topics.
     */
    @Nullable
    static String previewPlaceTitle(final Context context, @Nullable final String groupId,
                                    @Nullable final String topic, @Nullable final String held,
                                    @Nullable final String carried)
    {
        if (!ForumTopicRules.isTopicId(topic))
        {
            return placeTitle(context, groupId);
        }
        final String unnamed = context.getString(R.string.forum_topic_unnamed);
        final String shown = HelperGroup.group_display_text(
                ForumTopicListRules.receiverTopic(topic, carried, held, unnamed));
        return shown.isEmpty() ? unnamed : shown;
    }

    /** The group, GROUP_AND_PLACE, the place (rule 63), each isolated; {@code chat} itself without a place or chat. */
    @Nullable
    static String titled(@Nullable final String chat, @Nullable final String place)
    {
        if (TextUtils.isEmpty(chat) || TextUtils.isEmpty(place))
        {
            return chat;
        }
        return NameRules.isolate(chat) + GROUP_AND_PLACE + NameRules.isolate(place);
    }

    /**
     * Opens the place a notification's key names over the list of the topics (rule 64): a topic's, or General's for
     * the group's key; the feed alone with Show as messages on (ForumTopicScreens.openPlace). Only in a group this
     * device knows to have topics: false for any other key, which its caller opens as before, a topic's by its group.
     */
    static boolean openPlace(final Context context, @Nullable final String key)
    {
        final String group = chatOf(key);
        if ((group == null) || !ForumTopicPlaces.knowsTopicsOf(group))
        {
            return false;
        }
        final String topic = topicOf(key);
        ForumTopicScreens.openPlace(context, group,
                                    (topic != null) ? ForumTopicPlace.ofTopic(topic) : ForumTopicPlace.GENERAL, null);
        return true;
    }
}
