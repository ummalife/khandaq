package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.util.Log;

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

    /** The date a reply to the message names it by (ChatReplyPreviewController.startReplyToMessage). */
    static long replyDate(final Message m)
    {
        return (m.direction == 0) ? m.rcvd_timestamp : m.sent_timestamp;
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
            REPLY_TARGETS.record(ReplyTargetTombstones.direct(m.tox_friendpubkey), m.id, replyDate(m));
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
            REPLY_TARGETS.record(ReplyTargetTombstones.group(m.group_identifier), m.id,
                                 GroupMessageLayoutHelper.effectiveSortTimestampMs(m));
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
     * device knows them, and says who they are (nameQuotedAuthor). To be called before it is shown.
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
    }

    /**
     * KHANDAQ (docs/NAMES.md §9, X-3): the name over a quote in a chat with one person. The header's name is chosen by
     * whoever wrote the reply; the author is one of the two, found by the key tail the header carries: us (our own
     * name) or the person (the name this device has for them). The header's name, cleaned, only when neither has a
     * name here.
     */
    static void nameQuotedAuthor(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final Message m)
    {
        if ((reply == null) || (m == null))
        {
            return;
        }
        String local = null;
        try
        {
            if (tailOf(MessageReplyHelper.ownPublicKey(), reply.senderPubkeyTail))
            {
                reply.authorIsSelf = true;
                local = NameRules.sanitizeIncomingName(TRIFAGlobals.global_my_name);
            }
            else if (tailOf(m.tox_friendpubkey, reply.senderPubkeyTail))
            {
                // Everything in Saved Messages is ours.
                reply.authorIsSelf = FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
                reply.authorKey = m.tox_friendpubkey;
                local = HelperFriend.display_name_from_friendlist(
                        HelperFriend.lookup_friendlist_by_pubkey(m.tox_friendpubkey), m.tox_friendpubkey);
            }
        }
        catch (Throwable e)
        {
            // No toxcore or database at hand: the header's name, cleaned.
            Log.i(TAG, "nameQuotedAuthor:EE:" + e.getMessage());
        }
        reply.senderName = quotedAuthorName(local, reply.senderName);
    }

    /**
     * KHANDAQ (docs/NAMES.md §9, X-3): the name over a quote in a group: the member whose key ends in the header's
     * tail, by the name the group has for them here (us by our name in the group); the header's name, cleaned, only
     * for an author this device does not know.
     */
    static void nameQuotedAuthor(@Nullable final MessageReplyHelper.ReplyMeta reply, @Nullable final GroupMessage m)
    {
        if ((reply == null) || (m == null) || (m.group_identifier == null))
        {
            return;
        }
        String local = null;
        try
        {
            final String gid = m.group_identifier;
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(gid);
            if (tailOf(HelperGroup.resolve_group_self_pubkey(groupNumber), reply.senderPubkeyTail))
            {
                reply.authorIsSelf = true;
                local = NameRules.sanitizeIncomingName(HelperGroup.resolve_group_self_raw_name(groupNumber));
            }
            else
            {
                final String key = memberKeyByTail(gid, reply.senderPubkeyTail);
                reply.authorKey = key;
                local = (key == null) ? null : HelperGroup.group_entry_author_name(gid, key, null);
            }
        }
        catch (Throwable e)
        {
            // No toxcore or database at hand: the header's name, cleaned.
            Log.i(TAG, "nameQuotedAuthor:EE:" + e.getMessage());
        }
        reply.senderName = quotedAuthorName(local, reply.senderName);
    }

    /** The local name when it is one, else the header's name cleaned; "" for neither (the bubble says "Unknown"). */
    static String quotedAuthorName(@Nullable final String local, @Nullable final String fromHeader)
    {
        if ((local != null) && !local.trim().isEmpty())
        {
            return local;
        }
        return NameRules.sanitizeIncomingName(fromHeader);
    }

    /** Whether the key ends in the tail a reply's header carries (8 hex digits, any case). */
    static boolean tailOf(@Nullable final String key, @Nullable final String tail)
    {
        return (key != null) && (tail != null) && (tail.length() >= 8) && (key.length() >= tail.length())
               && key.regionMatches(true, key.length() - tail.length(), tail, 0, tail.length());
    }

    /** The one member of the group whose key ends in tail; null for none or for two. */
    @Nullable
    private static String memberKeyByTail(final String groupIdentifier, @Nullable final String tail)
    {
        if ((orma == null) || (tail == null) || (tail.length() < 8))
        {
            return null;
        }
        String found = null;
        // The rows keep the group's id as their writer had it: either case.
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                groupIdentifier, groupIdentifier.toLowerCase(java.util.Locale.ROOT),
                groupIdentifier.toUpperCase(java.util.Locale.ROOT)));
        for (final String id : ids)
        {
            for (final com.zoffcc.applications.sorm.GroupPeerDB row : orma.selectFromGroupPeerDB()
                    .group_identifierEq(id).toList())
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
            final List<long[]> near = new ArrayList<>();
            for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).directionEq(0)
                                         .rcvd_timestampBetween(from, to).toList())
            {
                near.add(new long[]{row.id, replyDate(row)});
            }
            for (final Message row : orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).directionEq(1)
                                         .sent_timestampBetween(from, to).toList())
            {
                near.add(new long[]{row.id, replyDate(row)});
            }
            return near;
        }
        catch (Exception e)
        {
            Log.i(TAG, "nearDirect:EE:" + e.getMessage());
            return null;
        }
    }

    /**
     * The messages of the group dated near dateMs (GroupMessageLayoutHelper.effectiveSortTimestampMs, the later of
     * its two dates): each has one of them in the window when that one does.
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
                near.put(row.id, new long[]{row.id, GroupMessageLayoutHelper.effectiveSortTimestampMs(row)});
            }
            for (final GroupMessage row : orma.selectFromGroupMessage().group_identifierEq(groupIdentifier)
                                              .rcvd_timestampBetween(from, to).toList())
            {
                near.put(row.id, new long[]{row.id, GroupMessageLayoutHelper.effectiveSortTimestampMs(row)});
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
        return !selected_group_messages.isEmpty() && selected_group_messages.size() == 1;
    }
}
