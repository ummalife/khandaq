package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.util.Log;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.MainActivity.selected_group_messages;
import static com.zoffcc.applications.trifa.MainActivity.selected_messages;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/** Reply action from selection toolbar + scroll-to-original. */
final class HelperReply
{
    private static final String TAG = "trifa.HelperReply";

    /**
     * KHANDAQ (inbox #10, 27.11): the messages deleted here that replies quote (ReplyTargetTombstones), in the open
     * profile's g_opts rows. Not final only so that a unit test, which has no database, can put a store of its own here.
     */
    static volatile ReplyTargetTombstones.Store REPLY_TARGETS = new ReplyTargetTombstones.Store(
            HelperMessageDelete.G_OPTS_ROWS);

    private HelperReply()
    {
    }

    /**
     * The date a reply to the message names it by (ChatReplyPreviewController.startReplyToMessage). KHANDAQ (inbox #198,
     * docs/MESSAGE-TIME-AND-EDITS.md 2.4): the moment its bubble shows, when it was sent and never after it came; a text
     * of the person that came late carried when it came, and the device of its author found no message there.
     * KHANDAQ (version 11): a text of the person by the second it says, its trailer's, which the device of its author
     * keeps as its own time of it; by the moment it is dated by, a text from a clock behind or ahead of ours was found
     * by its words alone. A delete here is kept by the same date (rememberDeletedReplyTarget).
     */
    static long replyDate(final Message m)
    {
        if ((m.direction == 0) && (m.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value)
            && (m.sent_timestamp > 0L))
        {
            return m.sent_timestamp;
        }
        return MessageClock.shownMs(m);
    }

    /**
     * KHANDAQ (MSG-47, docs/MESSAGE-TIME-AND-EDITS.md 6.2, 6): when a person's message came here, by our clock, which a
     * delete of it here is kept by too (rememberDeletedReplyTarget); 0 for ours.
     */
    static long cameMs(final Message m)
    {
        return (m.direction == 0) ? Math.max(0L, m.rcvd_timestamp) : 0L;
    }

    /**
     * KHANDAQ (inbox #162): the date a reply to a message of a group names it by, and a delete of it here is kept by:
     * ours when we sent it; a member's when it was sent, which a row that came by the history of the group has from its
     * record, never later than it came here. The later of the two (GroupMessageLayoutHelper.effectiveSortTimestampMs)
     * was when a row of the history came, often long after it was sent: the device of its author, which looks for the
     * message within 5 seconds of the date (tools/replies, sameTimeMs), found none there and said "Author not
     * confirmed" over the quote.
     */
    static long replyDate(final GroupMessage m)
    {
        // KHANDAQ (inbox #198): the moment its bubble shows (docs/MESSAGE-TIME-AND-EDITS.md 2.4).
        return MessageClock.shownMs(m);
    }

    /** KHANDAQ (version 11): how many of the last rows of a chat quotedPlaceMs looks among. */
    static final int QUOTED_PLACE_ROWS = 64;

    /**
     * KHANDAQ (version 11, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3, 5): where the message that m, a text of a person as
     * receive_incoming_message stores it, quotes stands in the log, among the last QUOTED_PLACE_ROWS rows of their chat
     * (DirectTextPlace.quotedPlaceMs); 0 for none. DirectTextPlace asks it only of a text that would come late, and the
     * rows are read only for one that opens with a head.
     */
    static long quotedPlaceMs(@Nullable final Message m)
    {
        if ((m == null) || (orma == null) || (m.tox_friendpubkey == null)
            || (MessageReplyHelper.headTimeMs(m.text) <= 0L))
        {
            return 0L;
        }
        try
        {
            final List<Message> rows = orma.selectFromMessage().tox_friendpubkeyEq(m.tox_friendpubkey)
                                           .orderByIdDesc().limit(QUOTED_PLACE_ROWS).toList();
            return DirectTextPlace.quotedPlaceMs(m, rows,
                                                 MessageReplyHelper.pubkeyTail(MessageReplyHelper.ownPublicKey()));
        }
        catch (Exception e)
        {
            Log.i(TAG, "quotedPlaceMs:EE:" + e.getMessage());
            return 0L;
        }
    }

    /**
     * A message of a chat with one person, or of Saved Messages, is deleted here: to be called while its row is still
     * there, and before the list lets it go, so that a reply to it says it was deleted.
     */
    static void rememberDeletedReplyTarget(@Nullable final Message m)
    {
        if (m == null)
        {
            return;
        }
        try
        {
            REPLY_TARGETS.record(ReplyTargetTombstones.direct(m.tox_friendpubkey), m.id, replyDate(m), cameMs(m));
        }
        catch (Exception e)
        {
            Log.i(TAG, "rememberDeletedReplyTarget:EE:" + e.getMessage());
        }
    }

    /** A message of a group is deleted here, as rememberDeletedReplyTarget(Message). */
    static void rememberDeletedReplyTarget(@Nullable final GroupMessage m)
    {
        if (m == null)
        {
            return;
        }
        try
        {
            REPLY_TARGETS.record(ReplyTargetTombstones.group(m.group_identifier), m.id, replyDate(m));
        }
        catch (Exception e)
        {
            Log.i(TAG, "rememberDeletedReplyTarget:EE:" + e.getMessage());
        }
    }

    /** The chat is gone, with every reply in it: what was deleted in it goes too. */
    static void forgetDeletedReplyTargets(@Nullable final String chatKey)
    {
        try
        {
            REPLY_TARGETS.forget(chatKey);
        }
        catch (Exception e)
        {
            Log.i(TAG, "forgetDeletedReplyTargets:EE:" + e.getMessage());
        }
    }

    /**
     * The reply in the row m says so when the message it quotes was deleted here, and names the quoted author as this
     * device knows them, and says who they are (nameQuotedAuthor). KHANDAQ (B1): and what its quote says now
     * (sayWordsNow). To be called before it is shown.
     */
    static void markDeletedTarget(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final Message m)
    {
        if ((reply == null) || (m == null))
        {
            return;
        }
        final String friend = m.tox_friendpubkey;
        reply.targetDeleted = isDeleted(ReplyTargetTombstones.direct(friend), reply, m.id,
                                        date -> nearDirect(friend, date));
        nameQuotedAuthor(reply, m);
        sayWordsNow(reply, new DirectChat(m), ReplyTargetTombstones.direct(friend));
    }

    static void markDeletedTarget(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final GroupMessage m)
    {
        if ((reply == null) || (m == null))
        {
            return;
        }
        final String group = m.group_identifier;
        reply.targetDeleted = isDeleted(ReplyTargetTombstones.group(group), reply, m.id,
                                        date -> nearGroup(group, date));
        nameQuotedAuthor(reply, m);
        sayWordsNow(reply, new GroupChat(m), ReplyTargetTombstones.group(group));
    }

    /**
     * KHANDAQ (B1, docs/MESSAGE-TIME-AND-EDITS.md section 6): what the quote says now: the words of the message it
     * quotes once they were edited, or the label of a picture whose caption was saved empty (ReplyHeads.sayWordsNow).
     */
    private static void sayWordsNow(final MessageReplyHelper.ReplyMeta reply, final ReplyHeads.Chat chat,
                                    @Nullable final String chatKey)
    {
        try
        {
            ReplyHeads.sayWordsNow(reply, chat, (fromMs, toMs) -> REPLY_TARGETS.anyWithin(chatKey, fromMs, toMs));
        }
        catch (Throwable e)
        {
            // No database at hand: the words it carries.
            reply.wordsNow = null;
            reply.pictureNow = null;
            Log.i(TAG, "sayWordsNow:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (docs/NAMES.md §9, X-3; inbox #115): the name over a quote in a chat with one person (ReplyHeads). The
     * header's name is chosen by whoever wrote the reply; the author is one of the two, found by the key tail the
     * header carries.
     */
    static void nameQuotedAuthor(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final Message m)
    {
        if ((reply != null) && (m != null))
        {
            nameQuotedAuthor(reply, new DirectChat(m), m.direction == 1);
        }
    }

    /**
     * KHANDAQ (docs/NAMES.md §9, X-3; inbox #115): the name over a quote in a group (ReplyHeads): of the member whose
     * key ends in the header's tail, by the name the group has for them here; the header's name, cleaned, only for an
     * author this device does not know.
     */
    static void nameQuotedAuthor(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final GroupMessage m)
    {
        if ((reply != null) && (m != null))
        {
            nameQuotedAuthor(reply, new GroupChat(m), m.direction == 1);
        }
    }

    private static void nameQuotedAuthor(final MessageReplyHelper.ReplyMeta reply, final ReplyHeads.Chat chat,
                                         final boolean ourReply)
    {
        try
        {
            ReplyHeads.name(reply, chat, ourReply);
        }
        catch (Throwable e)
        {
            // No toxcore or database at hand: the header's name, cleaned.
            Log.i(TAG, "nameQuotedAuthor:EE:" + e.getMessage());
        }
    }

    /**
     * How the line over a quote shows whoever has the key: by the name that the chat has for them, else by the label. A
     * word for whoever uses a client (ReplyHeads.isSelfWord) is no name, unless they gave it here themselves: an alias.
     */
    private static String shownAs(final String key, @Nullable final String name, final String label)
    {
        if ((name != null) && ReplyHeads.isSelfWord(name))
        {
            final FriendList friend = HelperFriend.lookup_friendlist_by_pubkey(key);
            return ((friend != null) && name.equals(NameRules.sanitizeIncomingName(friend.alias_name))) ? name : label;
        }
        return (name != null) ? name : label;
    }

    /** The chat with one person, or Saved Messages, that the reply m stands in. */
    private static final class DirectChat implements ReplyHeads.Chat
    {
        private final Message m;

        DirectChat(final Message m)
        {
            this.m = m;
        }

        @Override
        public boolean isOurs(final String tail)
        {
            return tailOf(MessageReplyHelper.ownPublicKey(), tail);
        }

        @Override
        @Nullable
        public String keyOf(final String tail)
        {
            return tailOf(m.tox_friendpubkey, tail) ? m.tox_friendpubkey : null;
        }

        @Override
        @Nullable
        public String shown(final String key, @Nullable final String keptName)
        {
            if (FavoritesChatHelper.isFavoritesChat(key))
            {
                // Everything in Saved Messages is ours.
                return null;
            }
            final String name = HelperFriend.display_name_from_friendlist(HelperFriend.lookup_friendlist_by_pubkey(key),
                                                                          key);
            return shownAs(key, name, HelperFriend.contact_fallback_label(key));
        }

        @Override
        public List<ReplyHeads.Near> near(final long headMs)
        {
            final MessageListFragment log = MainActivity.message_list_fragment;
            final MessagelistAdapter shown = (log == null) ? null : log.adapter;
            if ((shown != null) && MessageListFragment.shows_whole_log() && shown.isOf(m.tox_friendpubkey))
            {
                return shown.near(headMs, m.id);
            }
            final String ownTail = MessageReplyHelper.pubkeyTail(MessageReplyHelper.ownPublicKey());
            final List<ReplyHeads.Near> near = new ArrayList<>();
            for (final Message row : rowsNear(m, headMs))
            {
                near.add(ReplyHeads.Near.of(row, ReplyTargetMatcher.directRow(row, ownTail, () -> null)));
            }
            return near;
        }
    }

    /** The group that the reply m stands in. */
    private static final class GroupChat implements ReplyHeads.Chat
    {
        private final GroupMessage m;

        GroupChat(final GroupMessage m)
        {
            this.m = m;
        }

        @Override
        public boolean isOurs(final String tail)
        {
            return tailOf(HelperGroup.resolve_group_self_pubkey(
                    HelperGroup.tox_group_by_groupid__wrapper(m.group_identifier)), tail);
        }

        @Override
        @Nullable
        public String keyOf(final String tail)
        {
            return memberKeyByTail(m.group_identifier, tail);
        }

        @Override
        public String shown(final String key, @Nullable final String keptName)
        {
            final String name = HelperGroup.group_entry_author_name(m.group_identifier, key, keptName);
            return shownAs(key, name, HelperFriend.member_fallback_label(key));
        }

        @Override
        public List<ReplyHeads.Near> near(final long headMs)
        {
            final GroupMessageListFragment log = MainActivity.group_message_list_fragment;
            final GroupMessagelistAdapter shown = (log == null) ? null : log.adapter;
            if ((shown != null) && GroupMessageListFragment.shows_whole_log() && shown.isOf(m.group_identifier))
            {
                return shown.near(headMs, m.id);
            }
            final List<ReplyHeads.Near> near = new ArrayList<>();
            for (final GroupMessage row : rowsNear(m, headMs))
            {
                near.add(ReplyHeads.Near.of(row, ReplyTargetMatcher.groupRow(row, () -> null)));
            }
            return near;
        }
    }

    /**
     * The messages of the chat of the reply m dated near headMs, for a list that leaves some of them out (a search) or
     * is of another chat. A photo says no caption here; the words of one are a message by themselves, dated near too.
     */
    private static Iterable<Message> rowsNear(final Message m, final long headMs)
    {
        final Map<Long, Message> near = new LinkedHashMap<>();
        // What is found leaves out both ends.
        final long from = headMs - ReplyTargetMatcher.SAME_TIME_MS - 1L;
        final long to = headMs + ReplyTargetMatcher.SAME_TIME_MS + 1L;
        for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(m.tox_friendpubkey)
                                     .sent_timestampBetween(from, to).orderBySent_timestampAsc().toList())
        {
            near.put(row.id, row);
        }
        for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(m.tox_friendpubkey)
                                     .rcvd_timestampBetween(from, to).orderBySent_timestampAsc().toList())
        {
            near.put(row.id, row);
        }
        near.remove(m.id);
        return near.values();
    }

    /** The messages of the group of the reply m dated near headMs, as rowsNear(Message). */
    private static Iterable<GroupMessage> rowsNear(final GroupMessage m, final long headMs)
    {
        final Map<Long, GroupMessage> near = new LinkedHashMap<>();
        final long from = headMs - ReplyTargetMatcher.SAME_TIME_MS - 1L;
        final long to = headMs + ReplyTargetMatcher.SAME_TIME_MS + 1L;
        for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierEq(m.group_identifier)
                                          .sent_timestampBetween(from, to).orderBySent_timestampAsc().toList())
        {
            near.put(row.id, row);
        }
        for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierEq(m.group_identifier)
                                          .rcvd_timestampBetween(from, to).orderBySent_timestampAsc().toList())
        {
            near.put(row.id, row);
        }
        near.remove(m.id);
        return near.values();
    }

    /**
     * Whether tail can be the end of a key: 8 hex digits or more. Nothing else is looked for, so a tail from the wire
     * never reaches LIKE with a wildcard in it.
     */
    static boolean isHexTail(@Nullable final String tail)
    {
        if ((tail == null) || (tail.length() < 8))
        {
            return false;
        }
        for (int i = 0; i < tail.length(); i++)
        {
            final char ch = tail.charAt(i);
            if (!(((ch >= '0') && (ch <= '9')) || ((ch >= 'a') && (ch <= 'f')) || ((ch >= 'A') && (ch <= 'F'))))
            {
                return false;
            }
        }
        return true;
    }

    /** Whether the key ends in the tail a reply's header carries (8 hex digits, any case). */
    static boolean tailOf(@Nullable final String key, @Nullable final String tail)
    {
        return (key != null) && (tail != null) && (tail.length() >= 8) && (key.length() >= tail.length())
               && key.regionMatches(true, key.length() - tail.length(), tail, 0, tail.length());
    }

    /** The one member of the group whose key ends in tail; null for none or for two. */
    @Nullable
    static String memberKeyByTail(final String groupIdentifier, @Nullable final String tail)
    {
        if ((orma == null) || (groupIdentifier == null) || !isHexTail(tail))
        {
            return null;
        }
        // KHANDAQ (ANR, 16.12.2026): from the group's snapshot (GroupPeerSnapshot), read by the load of its log on its
        // worker; the table only without one.
        final GroupPeerSnapshot members = GroupPeerSnapshot.of(groupIdentifier);
        if (members != null)
        {
            return members.keyOfTail(groupIdentifier, tail);
        }
        String found = null;
        // The rows keep the group's id as their writer had it: either case.
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                groupIdentifier, groupIdentifier.toLowerCase(java.util.Locale.ROOT),
                groupIdentifier.toUpperCase(java.util.Locale.ROOT)));
        for (final String id : ids)
        {
            // KHANDAQ (02.12.2026, #115 review): this runs as a reply is drawn. The database hands over only the rows
            // whose key ends in the tail (LIKE takes ASCII letters in either case), not every member of the group.
            for (final com.zoffcc.applications.sorm.GroupPeerDB row : orma.selectFromGroupPeerDB()
                    .group_identifierEq(id).tox_group_peer_pubkeyLike("%" + tail).toList())
            {
                if ((row != null) && tailOf(row.tox_group_peer_pubkey, tail))
                {
                    if ((found != null) && !found.equalsIgnoreCase(row.tox_group_peer_pubkey))
                    {
                        return null;
                    }
                    found = row.tox_group_peer_pubkey;
                }
            }
        }
        return found;
    }

    private static boolean isDeleted(@Nullable final String chatKey, final MessageReplyHelper.ReplyMeta reply,
                                     final long replyRowId, final ReplyTargetTombstones.Live live)
    {
        try
        {
            return REPLY_TARGETS.isDeleted(chatKey, reply, replyRowId, live);
        }
        catch (Exception e)
        {
            Log.i(TAG, "isDeleted:EE:" + e.getMessage());
            return false;
        }
    }

    /** The messages of the chat with friendPubkey dated near dateMs, as a reply names them (replyDate). */
    @Nullable
    private static List<long[]> nearDirect(@Nullable final String friendPubkey, final long dateMs)
    {
        if ((friendPubkey == null) || (orma == null))
        {
            return null;
        }
        final long from = dateMs - ReplyTargetTombstones.WINDOW_MS;
        final long to = dateMs + ReplyTargetTombstones.WINDOW_MS;
        try
        {
            final Map<Long, long[]> near = new LinkedHashMap<>();
            for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).directionEq(0)
                                         .rcvd_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, replyDate(row)});
            }
            // KHANDAQ (version 11): a text of the person is named by the second it says (replyDate), which may lie a
            // minute or more from when it came.
            for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).directionEq(0)
                                         .sent_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, replyDate(row)});
            }
            for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).directionEq(1)
                                         .sent_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, replyDate(row)});
            }
            return new ArrayList<>(near.values());
        }
        catch (Exception e)
        {
            Log.i(TAG, "nearDirect:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * The messages of the group dated near dateMs, each by the date a reply names it by (replyDate): each has one of its
     * two dates in the window when that one does.
     */
    @Nullable
    private static List<long[]> nearGroup(@Nullable final String groupIdentifier, final long dateMs)
    {
        if ((groupIdentifier == null) || (orma == null))
        {
            return null;
        }
        final long from = dateMs - ReplyTargetTombstones.WINDOW_MS;
        final long to = dateMs + ReplyTargetTombstones.WINDOW_MS;
        try
        {
            final Map<Long, long[]> near = new LinkedHashMap<>();
            for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierEq(groupIdentifier)
                                              .sent_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, replyDate(row)});
            }
            for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierEq(groupIdentifier)
                                              .rcvd_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, replyDate(row)});
            }
            return new ArrayList<>(near.values());
        }
        catch (Exception e)
        {
            Log.i(TAG, "nearGroup:EE:" + e.getMessage());
            return null;
        }
    }

    static void replyToSelectedDirectMessage(final Context context)
    {
        if (context == null || selected_messages.size() != 1)
        {
            return;
        }
        // KHANDAQ (owner task 4): a reply to a media album names its item 0 (DESIGN-media-albums.md 5.1).
        final long messageId = MediaAlbumActions.firstItemOf(false, selected_messages.iterator().next());
        try
        {
            final java.util.List<Message> rows = orma.selectFromMessage().idEq(messageId).toList();
            if (!rows.isEmpty())
            {
                ChatReplyPreviewController.startReplyToMessage(context, rows.get(0));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static void replyToSelectedGroupMessage(final Context context)
    {
        if (context == null || selected_group_messages.size() != 1)
        {
            return;
        }
        // KHANDAQ (owner task 4): a reply to a media album names its item 0 (DESIGN-media-albums.md 5.1).
        final long messageId = MediaAlbumActions.firstItemOf(true, selected_group_messages.iterator().next());
        try
        {
            final java.util.List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(messageId).toList();
            if (!rows.isEmpty())
            {
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.6 rule 4): a reply to a whole names its first part and quotes
                // its whole words, by any of its parts.
                rows.set(0, GroupWholeShown.whole(rows.get(0)));
                ChatReplyPreviewController.startReplyToGroupMessage(context, rows.get(0));
            }
        }
        catch (Exception ignored)
        {
        }
    }

    static void scrollToReplyTargetInDirectChat(final MessageReplyHelper.ReplyMeta replyMeta)
    {
        if (replyMeta == null || MainActivity.message_list_fragment == null)
        {
            return;
        }
        MainActivity.message_list_fragment.scrollToReplyTarget(replyMeta);
    }

    static void scrollToReplyTargetInGroupChat(final MessageReplyHelper.ReplyMeta replyMeta)
    {
        if (replyMeta == null || MainActivity.group_message_list_fragment == null)
        {
            return;
        }
        MainActivity.group_message_list_fragment.scrollToReplyTarget(replyMeta);
    }

    static boolean canReplyToCurrentSelection()
    {
        if (!selected_messages.isEmpty())
        {
            return selected_messages.size() == 1;
        }
        if (selected_group_messages.size() != 1)
        {
            return false;
        }
        // KHANDAQ (GRP-19, docs/GROUP-SETTINGS.md section 8, rule 2): never in a group we left; and (MESSAGE-MENU.md
        // 2.2) only where we may write: not as an observer, nor where the founder or the moderators alone write.
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): nor to a message of a topic closed to us: a reply
        // stands in the topic of what it quotes. A founder and a moderator answer one.
        try
        {
            final List<GroupMessage> rows = orma.selectFromGroupMessage().idEq(selected_group_messages.iterator().next())
                                                .toList();
            return rows != null && !rows.isEmpty()
                   && HelperGroup.group_may_reply(rows.get(0).group_identifier, rows.get(0).private_message != 0)
                   && !ForumTopicScreens.closedToUs(rows.get(0).group_identifier, rows.get(0).forum_topic);
        }
        catch (Exception e)
        {
            return false;
        }
    }
}
