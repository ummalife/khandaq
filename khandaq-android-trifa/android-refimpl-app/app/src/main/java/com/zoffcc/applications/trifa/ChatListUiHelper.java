package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.HelperFiletransfer.display_name_from_message_text;
import static com.zoffcc.applications.trifa.HelperFiletransfer.guess_mime_type_from_filename;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isVoiceMessagePath;
import static com.zoffcc.applications.trifa.HelperGroup.format_group_list_status_subtitle;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_peer_get_name__wrapper;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

final class ChatListUiHelper
{
    static final int PREVIEW_MAX_CHARS = 120;

    private ChatListUiHelper()
    {
    }

    // KHANDAQ (#22): the unread badge was a DB COUNT query per chat row on every bind, re-run on
    // every scroll/refresh — a freeze source on older phones. Cache the count per chat for a short
    // window: a badge doesn't need sub-second freshness and the list re-queries within ~1s anyway.
    // invalidate_*() lets the read/new-message paths force an immediate refresh when needed.
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> unread_count_cache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> unread_count_cache_ts =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long UNREAD_COUNT_CACHE_TTL_MS = 1000L;
    /**
     * KHANDAQ (inbox #61): counts the invalidations (invalidate_unread_count_*). A count that began before one may
     * still include a deleted message: it is returned but not kept. Changed only under the lock of unread_count_cache.
     */
    private static volatile long unread_count_generation = 0L;

    static int cached_friend_unread_count(final String friendPubkey)
    {
        if (friendPubkey == null)
        {
            return 0;
        }
        final String key = "f:" + friendPubkey;
        final Integer cached = peek_unread_cache(key);
        if (cached != null)
        {
            return cached;
        }
        final long generation = unread_count_generation;
        int count = 0;
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_unread_on_Message, the unread rows of the person, not those of
            // every chat (Message.is_newUnread).
            count = TrifaToxService.orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey).is_newUnread().count();
            // KHANDAQ (task 31): without the unread messages past their end.
            count = AutoDeleteFriend.unread(friendPubkey, count);
            // KHANDAQ (owner task 4): an album with its caption is one message (DESIGN-media-albums.md 5.5).
            count = MediaAlbumUi.countedFriendUnread(friendPubkey, count);
            // KHANDAQ (15.12.2026): and a forwarded file with its line (docs/DESIGN-forward-multi.md 5.1, Unread).
            count = ForwardLineUi.countedFriendUnread(friendPubkey, count);
        }
        catch (Exception ignored)
        {
        }
        put_unread_cache(key, count, generation);
        return count;
    }

    static int cached_group_unread_count(final String groupIdentifier)
    {
        if (groupIdentifier == null)
        {
            return 0;
        }
        final String lower = groupIdentifier.toLowerCase(java.util.Locale.ROOT);
        final String key = "g:" + lower;
        final Integer cached = peek_unread_cache(key);
        if (cached != null)
        {
            return cached;
        }
        final long generation = unread_count_generation;
        int count = 0;
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_unread_on_GroupMessage, the unread rows of the group, not those of
            // every chat (GroupMessage.is_newUnread).
            count = TrifaToxService.orma.selectFromGroupMessage().group_identifierEq(lower).is_newUnread().count();
            // KHANDAQ (task 31): without the unread messages past their auto-delete end.
            count = AutoDeleteGroup.unread(lower, count);
            // KHANDAQ (owner task 4): an album with its caption is one message (DESIGN-media-albums.md 5.5).
            count = MediaAlbumUi.countedGroupUnread(lower, count);
            // KHANDAQ (15.12.2026): and a forwarded file with its line (docs/DESIGN-forward-multi.md 5.1, Unread).
            count = ForwardLineUi.countedGroupUnread(lower, count);
        }
        catch (Exception ignored)
        {
        }
        put_unread_cache(key, count, generation);
        return count;
    }

    // KHANDAQ (audit #24): short-TTL cached CONFERENCE unread count — mirrors cached_group_unread_count so
    // the synchronous SQLCipher COUNT isn't re-run per row on every scroll bind (main-thread jank/ANR).
    static int cached_conference_unread_count(final String conferenceIdentifier)
    {
        if (conferenceIdentifier == null)
        {
            return 0;
        }
        final String key = "c:" + conferenceIdentifier;
        final Integer cached = peek_unread_cache(key);
        if (cached != null)
        {
            return cached;
        }
        final long generation = unread_count_generation;
        int count = 0;
        try
        {
            count = TrifaToxService.orma.selectFromConferenceMessage()
                    .conference_identifierEq(conferenceIdentifier).is_newEq(true).count();
        }
        catch (Exception ignored)
        {
        }
        put_unread_cache(key, count, generation);
        return count;
    }

    static void invalidate_unread_count_friend(final String friendPubkey)
    {
        if (friendPubkey != null)
        {
            invalidate_unread_cache("f:" + friendPubkey);
        }
    }

    static void invalidate_unread_count_group(final String groupIdentifier)
    {
        if (groupIdentifier != null)
        {
            invalidate_unread_cache("g:" + groupIdentifier.toLowerCase(java.util.Locale.ROOT));
        }
    }

    private static void invalidate_unread_cache(final String key)
    {
        synchronized (unread_count_cache)
        {
            unread_count_generation++;
            unread_count_cache_ts.remove(key);
        }
    }

    private static Integer peek_unread_cache(final String key)
    {
        final Long ts = unread_count_cache_ts.get(key);
        if (ts != null && (System.currentTimeMillis() - ts) < UNREAD_COUNT_CACHE_TTL_MS)
        {
            return unread_count_cache.get(key);
        }
        return null;
    }

    private static void put_unread_cache(final String key, final int count, final long generation)
    {
        synchronized (unread_count_cache)
        {
            if (generation == unread_count_generation)
            {
                unread_count_cache.put(key, count);
                unread_count_cache_ts.put(key, System.currentTimeMillis());
            }
        }
    }

    // KHANDAQ (perf): the chat-list preview + timestamp used to fire 2-3 uncached Message/GroupMessage
    // queries per row on every bind/scroll (friend_has_messages COUNT + two identical last-message
    // SELECTs). Collapse them into ONE query cached with the same short TTL as the unread badge above,
    // so a scroll burst reads the DB once per chat instead of once per bind. Freshness is bounded by
    // the TTL exactly like the unread count (both self-heal on the next list refresh).
    private static final long LAST_MSG_CACHE_TTL_MS = 1000L;

    private static final class FriendLastMsg
    {
        final boolean hasMessages;
        final String text;
        final String filename;
        final boolean outgoing;
        final long timestampMs;
        /** KHANDAQ (owner task 4): the newest row, for an album's preview (MediaAlbumUi.listPreview); null for none. */
        Message latest;

        FriendLastMsg(final boolean h, final String t, final String f, final boolean o, final long ts)
        {
            hasMessages = h;
            text = t;
            filename = f;
            outgoing = o;
            timestampMs = ts;
        }
    }

    private static final FriendLastMsg FRIEND_LAST_MSG_EMPTY = new FriendLastMsg(false, null, null, false, 0L);
    private static final java.util.concurrent.ConcurrentHashMap<String, FriendLastMsg> friend_last_msg_cache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> friend_last_msg_cache_ts =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static FriendLastMsg cached_friend_last_msg(final String friend_pubkey)
    {
        if (TextUtils.isEmpty(friend_pubkey))
        {
            return FRIEND_LAST_MSG_EMPTY;
        }
        final Long ts = friend_last_msg_cache_ts.get(friend_pubkey);
        if (ts != null && (System.currentTimeMillis() - ts) < LAST_MSG_CACHE_TTL_MS)
        {
            final FriendLastMsg cached = friend_last_msg_cache.get(friend_pubkey);
            if (cached != null)
            {
                return cached;
            }
        }
        FriendLastMsg v = FRIEND_LAST_MSG_EMPTY;
        try
        {
            // KHANDAQ (task 48, PWR-03): by index_newest_rcvd_on_Message, from the newest row on, not a sort of every
            // message of the person (Message.tox_friendpubkeyNewestEq).
            final List<Message> m = orma.selectFromMessage().tox_friendpubkeyNewestEq(friend_pubkey).
                    orderByRcvd_timestampDesc().limit(1).toList();
            if (!m.isEmpty())
            {
                final Message msg = m.get(0);
                final long tms = Math.max(msg.rcvd_timestamp_ms, msg.sent_timestamp_ms) > 0L
                        ? Math.max(msg.rcvd_timestamp_ms, msg.sent_timestamp_ms)
                        : Math.max(msg.rcvd_timestamp, msg.sent_timestamp);
                v = new FriendLastMsg(true, msg.text, msg.filename_fullpath, msg.direction == 1,
                        normalize_message_timestamp_ms(tms));
                v.latest = msg;
            }
        }
        catch (Exception ignored)
        {
        }
        friend_last_msg_cache.put(friend_pubkey, v);
        friend_last_msg_cache_ts.put(friend_pubkey, System.currentTimeMillis());
        return v;
    }

    private static final class GroupLastMsg
    {
        final GroupMessage latest;
        final long timestampMs;
        /**
         * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the newest messages the log shows, read with
         * {@link #latest}, newest first: the line of a picture or of an album finds its caption among them
         * (ChatListMediaLine). Empty for none.
         */
        final List<GroupMessage> shown;

        GroupLastMsg(final GroupMessage l, final long ts)
        {
            this(l, ts, java.util.Collections.<GroupMessage>emptyList());
        }

        GroupLastMsg(final GroupMessage l, final long ts, final List<GroupMessage> s)
        {
            latest = l;
            timestampMs = ts;
            shown = s;
        }
    }

    private static final GroupLastMsg GROUP_LAST_MSG_EMPTY = new GroupLastMsg(null, 0L);
    private static final java.util.concurrent.ConcurrentHashMap<String, GroupLastMsg> group_last_msg_cache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> group_last_msg_cache_ts =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * KHANDAQ (inbox #61): counts the drops of a group's newest message (invalidate_group_last_message). A read that
     * began before a drop may hold the deleted message: it returns what it read but does not keep it. Changed only
     * under the lock of group_last_msg_cache.
     */
    private static volatile long group_last_msg_generation = 0L;

    /** How far back the row looks for a message to show when the newest 20 are all of hidden members. */
    private static final int HIDDEN_RUN_READ = 1000;

    private static GroupLastMsg cached_group_last_msg(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return GROUP_LAST_MSG_EMPTY;
        }
        final String lower = group_identifier.toLowerCase(Locale.ROOT);
        final Long ts = group_last_msg_cache_ts.get(lower);
        if (ts != null && (System.currentTimeMillis() - ts) < LAST_MSG_CACHE_TTL_MS)
        {
            final GroupLastMsg cached = group_last_msg_cache.get(lower);
            if (cached != null)
            {
                return cached;
            }
        }
        final long generation = group_last_msg_generation;
        GroupLastMsg v = GROUP_LAST_MSG_EMPTY;
        try
        {
            // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 1): the row shows the newest message
            // the log shows, never one of a member hidden here; a run of theirs longer than the first read is read on.
            // KHANDAQ (task 48, PWR-03): both reads by index_newest_on_GroupMessage, from the newest row on, not a sort
            // of the whole group (GroupMessage.group_identifierNewestEq).
            final java.util.Set<String> hidden = GroupHiddenMembers.keysIn(lower);
            // KHANDAQ (inbox #256): whether a run of members hidden here was read on past the first read (below).
            boolean readOn = false;
            List<GroupMessage> messages = GroupHiddenMembers.shown(orma.selectFromGroupMessage().
                    group_identifierNewestEq(lower).
                    orderByRcvd_timestampDesc().limit(20).toList(), hidden);
            // KHANDAQ (task 31): nor one past its auto-delete end, before the sweep took it too. With nobody hidden
            // the first read is whole, so its size says whether there is more to read.
            final int read = messages.size();
            messages = AutoDeleteGroup.shown(messages);
            // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole stands at its first, with its words; its other parts
            // nowhere, so that a first read of them alone reads on.
            messages = GroupWholeShown.shown(messages);
            if (messages.isEmpty() && (!hidden.isEmpty() || read == 20))
            {
                readOn = true;
                messages = AutoDeleteGroup.shown(GroupHiddenMembers.shown(orma.selectFromGroupMessage().
                        group_identifierNewestEq(lower).
                        orderByRcvd_timestampDesc().limit(HIDDEN_RUN_READ).toList(), hidden));
                messages = GroupWholeShown.shown(messages);
            }
            if (!messages.isEmpty())
            {
                GroupMessage latest = messages.get(0);
                long latestTs = GroupMessageLayoutHelper.effectiveSortTimestampMs(latest);
                for (int i = 1; i < messages.size(); i++)
                {
                    final GroupMessage candidate = messages.get(i);
                    final long candidateTs = GroupMessageLayoutHelper.effectiveSortTimestampMs(candidate);
                    if (candidateTs >= latestTs)
                    {
                        latest = candidate;
                        latestTs = candidateTs;
                    }
                }
                // KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): an album of the most items, its caption and
                // the messages between them may reach past a first read that was full, or whose size cannot say so
                // (as above): when the newest is an item of an album, the newest ChatListMediaLine.LOOK are read for
                // its line, by the same index, and only then.
                if (!readOn && ((read == 20) || !hidden.isEmpty()) && ChatListMediaLine.mayBeAnAlbumItem(latest))
                {
                    messages = GroupWholeShown.shown(AutoDeleteGroup.shown(
                            GroupHiddenMembers.shown(orma.selectFromGroupMessage().group_identifierNewestEq(lower).
                                    orderByRcvd_timestampDesc().limit(ChatListMediaLine.LOOK).toList(), hidden)));
                }
                final int kept = Math.min(messages.size(), ChatListMediaLine.LOOK);
                v = new GroupLastMsg(latest, normalize_message_timestamp_ms(latestTs),
                                     java.util.Collections.unmodifiableList(
                                             new java.util.ArrayList<>(messages.subList(0, kept))));
            }
        }
        catch (Exception ignored)
        {
        }
        synchronized (group_last_msg_cache)
        {
            if (generation == group_last_msg_generation)
            {
                group_last_msg_cache.put(lower, v);
                group_last_msg_cache_ts.put(lower, System.currentTimeMillis());
            }
        }
        return v;
    }

    /**
     * KHANDAQ (inbox #61): a message of the group was deleted, came in or changed. Its newest message is read from the
     * database again, not kept from up to a second before, which may be the deleted one or one before the new one.
     */
    static void invalidate_group_last_message(final String group_identifier)
    {
        if (TextUtils.isEmpty(group_identifier))
        {
            return;
        }
        synchronized (group_last_msg_cache)
        {
            group_last_msg_generation++;
            group_last_msg_cache_ts.remove(group_identifier.toLowerCase(Locale.ROOT));
        }
    }

    static void bind_preview_text_color(final TextView previewView, final boolean is_draft)
    {
        if (previewView == null)
        {
            return;
        }

        previewView.setTextColor(previewView.getResources().getColor(
                is_draft ? R.color.tg_chat_draft : R.color.tg_chat_preview));
    }

    static void prepare_telegram_row(final View row, final TextView titleView, final TextView previewView,
                                     final TextView timeView, final ImageView notificationView,
                                     final ImageView statusIcon, final ImageView userStatusIcon,
                                     final ImageView relayIcon, final TextView ipAddrView)
    {
        if (row != null)
        {
            row.setBackgroundResource(R.drawable.tg_chat_item_ripple);
        }
        if (titleView != null)
        {
            titleView.setTextColor(titleView.getResources().getColor(R.color.tg_chat_title));
        }
        if (previewView != null)
        {
            previewView.setTextColor(previewView.getResources().getColor(R.color.tg_chat_preview));
        }
        if (timeView != null)
        {
            timeView.setTextColor(timeView.getResources().getColor(R.color.tg_chat_time));
        }
        if (notificationView != null)
        {
            notificationView.setVisibility(View.GONE);
        }
        if (statusIcon != null)
        {
            statusIcon.setVisibility(View.GONE);
        }
        if (userStatusIcon != null)
        {
            userStatusIcon.setVisibility(View.GONE);
        }
        if (relayIcon != null)
        {
            relayIcon.setVisibility(View.GONE);
        }
        if (ipAddrView != null)
        {
            ipAddrView.setVisibility(View.GONE);
        }
    }

    static void bind_unread_badge(final TextView unreadView, final int count)
    {
        if (unreadView == null)
        {
            return;
        }
        if (count > 0)
        {
            unreadView.setVisibility(View.VISIBLE);
            unreadView.setText(count > 99 ? "99+" : String.valueOf(count));
        }
        else
        {
            unreadView.setVisibility(View.INVISIBLE);
        }
    }

    static String format_chat_list_time(final Context context, final long timestamp_ms)
    {
        final long ts = normalize_message_timestamp_ms(timestamp_ms);
        if (ts <= 0L)
        {
            return "";
        }
        final Calendar now = Calendar.getInstance();
        final Calendar then = Calendar.getInstance();
        then.setTimeInMillis(ts);

        final boolean same_day = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                                 && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (same_day)
        {
            // KHANDAQ (X-9 2.3): a row of today by the system's clock, as the bubble writes the time.
            return MessageClock.timeOfDay(context, ts);
        }

        final Calendar yesterday = Calendar.getInstance();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        final boolean is_yesterday = yesterday.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                                     && yesterday.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        if (is_yesterday)
        {
            return context.getString(R.string.chat_list_time_yesterday);
        }

        if (now.get(Calendar.YEAR) == then.get(Calendar.YEAR))
        {
            return new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(ts));
        }
        return new SimpleDateFormat("dd.MM.yy", Locale.getDefault()).format(new Date(ts));
    }

    /** Ignore epoch/zero and legacy second-based timestamps stored as ms. */
    static long normalize_message_timestamp_ms(long ts)
    {
        if (ts <= 0L)
        {
            return 0L;
        }
        if (ts < 10_000_000_000L)
        {
            ts *= 1000L;
        }
        if (ts < 946684800000L)
        {
            return 0L;
        }
        return ts;
    }

    static boolean friend_has_messages(final String friend_pubkey)
    {
        return cached_friend_last_msg(friend_pubkey).hasMessages;
    }

    static String friend_last_message_preview(final Context context, final String friend_pubkey)
    {
        try
        {
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none.
            final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_friend_draft(friend_pubkey));
            if (!TextUtils.isEmpty(draft))
            {
                return ChatDraftHelper.format_draft_preview(context, draft);
            }

            final FriendLastMsg lm = cached_friend_last_msg(friend_pubkey);
            if (!lm.hasMessages)
            {
                return context.getString(R.string.chat_list_no_messages);
            }
            // KHANDAQ (owner task 4): an album says its caption, or "Album: 5 photos".
            final String album = MediaAlbumUi.listPreview(context, lm.latest);
            return (album != null) ? format_message_preview(context, album, null, lm.outgoing)
                                   : format_message_preview(context, lm.text, lm.filename, lm.outgoing);
        }
        catch (Exception ignored)
        {
            return context.getString(R.string.chat_list_no_messages);
        }
    }

    static long friend_last_message_timestamp_ms(final String friend_pubkey)
    {
        return cached_friend_last_msg(friend_pubkey).timestampMs;
    }

    static String group_last_message_preview(final Context context, final String group_identifier)
    {
        try
        {
            // KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 6): a draft with no words is none.
            final String draft = ChatDraftHelper.shown_draft(ChatDraftHelper.load_group_draft(group_identifier));
            if (!TextUtils.isEmpty(draft))
            {
                return ChatDraftHelper.format_draft_preview(context, draft);
            }

            final GroupLastMsg lm = cached_group_last_msg(group_identifier);
            if (lm.latest == null)
            {
                return format_group_list_status_subtitle(context, group_identifier);
            }
            return format_group_message_preview(context, lm.latest);
        }
        catch (Exception ignored)
        {
            return format_group_list_status_subtitle(context, group_identifier);
        }
    }

    static long group_last_message_timestamp_ms(final String group_identifier)
    {
        return cached_group_last_msg(group_identifier).timestampMs;
    }

    /** The newest message of a group, from the same short-lived cache the old list reads; null when none. */
    static GroupMessage group_last_message(final String group_identifier)
    {
        return cached_group_last_msg(group_identifier).latest;
    }

    /**
     * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md section 5): the newest messages of a group the log shows, read with
     * its newest (group_last_message), newest first; empty for none.
     */
    static List<GroupMessage> group_last_log(final String group_identifier)
    {
        return cached_group_last_msg(group_identifier).shown;
    }

    /**
     * Air's preview of a 1:1 or saved message: the visible body only. Air shows whose message it is
     * with the delivery mark, so there is no "You:" prefix.
     */
    static String air_message_body(final Context context, final String text, final String filename)
    {
        return format_message_body(context, text, filename);
    }

    /** {@link #air_message_body} with the kind of media its words name, for the glyph of the row (redesign v2). */
    static Preview air_message_preview(final Context context, final String text, final String filename)
    {
        return message_preview(context, text, filename);
    }

    /** Air's preview of a group message: "Sender: body" for others, the body alone for our own. */
    static String air_group_preview(final Context context, final GroupMessage message)
    {
        return format_group_message_preview(context, message, false);
    }

    /**
     * KHANDAQ (redesign v2, C02): {@link #air_group_preview} in its parts, as the kit's row draws them: the sender
     * strong, a middle dot, the body. The author is "" for our own message and where no sender is known.
     */
    static Preview air_group_preview_parts(final Context context, final GroupMessage message)
    {
        return group_message_preview(context, message);
    }

    /**
     * KHANDAQ (redesign v2, C02): a preview in the parts the row draws apart: who wrote it ("" for none), its words, and
     * the kind of media the words name.
     */
    static final class Preview
    {
        static final Preview EMPTY = new Preview("", "", AirModel.PreviewMedia.NONE);

        final String author;
        final String text;
        final AirModel.PreviewMedia media;
        /**
         * KHANDAQ (inbox #256, docs/CHATLIST-LINE.md rule 12): what a screen reader hears before {@link #text} when
         * it is the caption of a picture or of an album, its kind ("Photo", "Album: 5 photos"); "" for none.
         */
        final String kind;

        Preview(final String author, final String text, final AirModel.PreviewMedia media)
        {
            this(author, text, media, "");
        }

        Preview(final String author, final String text, final AirModel.PreviewMedia media, final String kind)
        {
            this.author = author == null ? "" : author;
            this.text = text == null ? "" : text;
            this.media = media == null ? AirModel.PreviewMedia.NONE : media;
            this.kind = kind == null ? "" : kind;
        }

        /** The same words under {@code who}. */
        Preview by(final String who)
        {
            return new Preview(who, text, media, kind);
        }
    }

    /** Strip reply/mention wire metadata and return user-visible preview text. */
    static String sanitize_preview_body(final String rawText)
    {
        if (TextUtils.isEmpty(rawText))
        {
            return "";
        }
        return GroupMentionHelper.notificationPreviewText(rawText);
    }

    static String truncate_preview(final String body)
    {
        if (TextUtils.isEmpty(body))
        {
            return "";
        }
        return clip_preview(body);
    }

    /**
     * The preview as one line of at most PREVIEW_MAX_CHARS chars. KHANDAQ (QA live, F15): the cut leaves every
     * character whole. It was made at a fixed number of chars, so a preview could end in half a surrogate
     * pair: the row's description then broke the dump of the accessibility tree ("Bad surrogate pair"), and
     * a flag or a ZWJ sequence cut in two read as another emoji. Notifications and drafts show the same text.
     */
    static String clip_preview(final String body)
    {
        return cut_preview(body.replace('\n', ' ').replace('\r', ' ').trim());
    }

    /**
     * A line of words cut as {@link #clip_preview} cuts it, nothing taken from its ends. KHANDAQ (task 54): the line of
     * a text and of a draft is its words already (ChatListLine), whose ends keep the marks of direction they hold.
     */
    static String cut_preview(final String single)
    {
        if (single.length() <= PREVIEW_MAX_CHARS)
        {
            return single;
        }
        return single.substring(0, MessageSplitter.wholeCharacterCut(single, PREVIEW_MAX_CHARS - 3)) + "...";
    }

    /**
     * KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 3): the words a text shows on the line under a chat's name, as
     * drawn and with a place named (ChatListLine.words); null when it has none.
     */
    @Nullable
    static String line_words(final Context context, @Nullable final String text)
    {
        return ChatListLine.words(shown_body(context, text));
    }

    /**
     * KHANDAQ (task 54, docs/CHATLIST-LINE.md rule 1): a text without its wire markup ({@link #sanitize_preview_body}),
     * its CR LF one line break: the reader of the markup makes each line feed a space, and the CR before one made a
     * second space.
     */
    static String plain_body(@Nullable final String text)
    {
        return sanitize_preview_body((text == null) ? null : text.replace("\r\n", "\n"));
    }

    /** A text as the list draws it: without its wire markup, a place by its name, without the emoji the rules hide. */
    private static String shown_body(final Context context, @Nullable final String text)
    {
        // KHANDAQ (owner, 28.11): a place is named, not shown as its wire text "khandaq-location:…".
        // KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, "Emoji hidden" when nothing is left of them.
        return HelperLocationMessage.previewText(context, KhandaqEmojiShown.line(context, plain_body(text)));
    }

    private static String format_group_message_preview(final Context context, final GroupMessage message)
    {
        return format_group_message_preview(context, message, true);
    }

    private static String format_group_message_preview(final Context context, final GroupMessage message,
                                                       final boolean prefixOwn)
    {
        if (message == null)
        {
            return "";
        }
        final Preview preview = group_message_preview(context, message);
        if (message.direction == 1)
        {
            return prefixOwn ? context.getString(R.string.chat_list_preview_you, preview.text) : preview.text;
        }
        return preview.author.isEmpty() ? preview.text
                                        : context.getString(R.string.chat_list_preview_sender,
                                                            NameRules.isolate(preview.author), preview.text);
    }

    /** A group message's preview in its parts: the sender of another member's message, the body, its media. */
    private static Preview group_message_preview(final Context context, final GroupMessage message)
    {
        if (message == null)
        {
            return Preview.EMPTY;
        }

        final String displayText = GroupMessageLayoutHelper.displayTextForMessage(context, message);
        // KHANDAQ (owner, 30.11.2026): a service line in its words, through no parser of a message: a member's name in
        // it is not taken for a place, a file or a quote (NAMES.md 6.1).
        final boolean serviceLine = TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(message.tox_group_peer_pubkey);
        // KHANDAQ (owner task 4): an album says "Album: 5 photos" (DESIGN-media-albums.md 5.5).
        final String album = serviceLine ? null : MediaAlbumUi.listPreview(context, message);
        final Preview body = (album != null) ? new Preview("", truncate_preview(album), AirModel.PreviewMedia.NONE)
                             : serviceLine && !displayText.isEmpty()
                             ? new Preview("", truncate_preview(displayText), AirModel.PreviewMedia.NONE)
                             : message_preview(context, displayText, message.filename_fullpath);
        final String sender = group_message_author(context, message);
        return sender.isEmpty() ? body : body.by(sender);
    }

    /**
     * Who wrote a group's message, as the list names them: "" for our own and for none. KHANDAQ (redesign v2, C02): the
     * row of a chat and the row of a message found say it alike.
     */
    static String group_message_author(final Context context, final GroupMessage message)
    {
        if (message.direction == 1)
        {
            return "";
        }
        // KHANDAQ (inbox #65, 29.11.2026): an entry the chat shows as of an author not confirmed (KQ-03) is so here too;
        // the name it claims is the one the chat withholds.
        // KHANDAQ (docs/NAMES.md §5, §6.2): the name the entry kept, cleaned, else the member's name by key; isolated.
        String sender = GroupMessageListHolder_text_incoming_not_read.should_hide_claimed_author(false, message)
                        ? context.getString(R.string.air_group_author_unconfirmed)
                        : HelperGroup.clean_group_peer_name(message.tox_group_peername, message.tox_group_peer_pubkey);
        if (TextUtils.isEmpty(sender) || "-1".equals(sender))
        {
            sender = tox_group_peer_get_name__wrapper(message.group_identifier, message.tox_group_peer_pubkey);
        }
        if (TextUtils.isEmpty(sender) || "-1".equals(sender))
        {
            sender = HelperFriend.resolve_name_for_pubkey(message.tox_group_peer_pubkey, "");
        }
        return TextUtils.isEmpty(sender) ? "" : sender;
    }

    private static String format_message_preview(final Context context, final String text,
                                                 final String filename, final boolean outgoing)
    {
        final String body = format_message_body(context, text, filename);
        if (outgoing)
        {
            return context.getString(R.string.chat_list_preview_you, body);
        }
        return body;
    }

    private static String format_message_body(final Context context, final String text, final String filename)
    {
        return message_preview(context, text, filename).text;
    }

    private static Preview message_preview(final Context context, final String text, final String filename)
    {
        // KHANDAQ (QA live, F8): a file that reached us keeps TRIfA's text "[name]\n[N] bytes", and the row
        // showed it whole: "qa-note-win.txt 4440 bytes", a raw count in English words. A photo, a video or a
        // voice note reads as it does elsewhere in the list, any other file as its name.
        final String received = received_file_name(text);
        if (received != null)
        {
            final AirModel.PreviewMedia media = media_kind(filename, received);
            return media != AirModel.PreviewMedia.NONE ? labelled(context, media)
                                                       : new Preview("", truncate_preview(received), media);
        }
        final String body = shown_body(context, text);
        // KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 3): on one line, without what is no words at its ends; a
        // text with no words is taken as an empty one and says "Message". A text of a Hangul filler, a blank of Braille
        // or a zero width space drew nothing, with its time and its unread count beside it.
        final String words = ChatListLine.words(body);
        if (words == null)
        {
            if (!TextUtils.isEmpty(filename))
            {
                return media_preview(context, filename, text);
            }
            return new Preview("", context.getString(R.string.chat_list_preview_empty), AirModel.PreviewMedia.NONE);
        }
        if (!TextUtils.isEmpty(filename) && (isVoiceMessagePath(filename) || isVoiceMessagePath(body)))
        {
            return labelled(context, AirModel.PreviewMedia.VOICE);
        }
        if (!TextUtils.isEmpty(filename) && body.startsWith("[KQ|"))
        {
            return media_preview(context, filename, text);
        }
        // KHANDAQ (redesign v2, C02, W1 on the device): the text of a file of ours is its name (a caption is a text of
        // its own, MSG-27), and the row read "photo_2df8e347.jpg". A photo and a video of ours read by their kind, as
        // one that reached us does; any other file keeps its name (MSG-26).
        if (!TextUtils.isEmpty(filename))
        {
            final AirModel.PreviewMedia media = media_kind(filename, text);
            if (media != AirModel.PreviewMedia.NONE)
            {
                return labelled(context, media);
            }
        }
        return new Preview("", cut_preview(words), AirModel.PreviewMedia.NONE);
    }

    /**
     * KHANDAQ (QA live, F8): the name in TRIfA's text of a file that reached us, "[name]\n[N] bytes"
     * (MainActivity, HelperGroup); null for any other text.
     */
    static String received_file_name(final String text)
    {
        if (text == null)
        {
            return null;
        }
        final int newline = text.indexOf('\n');
        if (newline <= 0)
        {
            return null;
        }
        final String size = text.substring(newline + 1).trim();
        final String unit = " bytes";
        final int digits = size.length() - unit.length();
        if ((digits <= 0) || !size.endsWith(unit))
        {
            return null;
        }
        for (int i = 0; i < digits; i++)
        {
            if ((size.charAt(i) < '0') || (size.charAt(i) > '9'))
            {
                return null;
            }
        }
        final String name = text.substring(0, newline).trim();
        return name.isEmpty() ? null : name;
    }

    private static Preview media_preview(final Context context, final String filename, final String text)
    {
        final AirModel.PreviewMedia media = media_kind(filename, text);
        return media != AirModel.PreviewMedia.NONE
               ? labelled(context, media)
               : new Preview("", context.getString(R.string.chat_list_preview_file), media);
    }

    /** The label of a photo, a video or a voice note, with its kind for the row's glyph. */
    private static Preview labelled(final Context context, final AirModel.PreviewMedia media)
    {
        final int label;
        switch (media)
        {
            case VOICE:
                label = R.string.voice_message_label;
                break;
            case VIDEO:
                label = R.string.media_label_video;
                break;
            case PHOTO:
            default:
                label = R.string.media_label_photo;
                break;
        }
        return new Preview("", context.getString(label), media);
    }

    /**
     * A photo, a video or a voice note; NONE for any other file, an audio file that is no voice note included: the
     * list names it by its name, as every other file (docs/PARITY.md MSG-26; KHANDAQ, 15.12.2026: an mp3 was named
     * "Voice message" here, as iOS and the desktop never did).
     *
     * KHANDAQ (28.12.2026): a photo and a video by the kind the push of the file gives it, as a notification names it
     * (docs/PUSH_PREVIEWS.md "Kinds from a file", FileKindAsPushTest): a video by the video names or a video type from
     * the phone, a photo by the photo names alone, and only where this phone draws it, which the type of a picture
     * from the phone says (docs/LARGE-FILES.md 11.1). Any picture the phone had a type for was a photo here, a BMP or
     * an SVG too, and a video only a file the phone gave a video type.
     */
    static AirModel.PreviewMedia media_kind(final String filename, final String text)
    {
        if (isVoiceMessagePath(filename) || isVoiceMessagePath(text)
                || isVoiceMessagePath(display_name_from_message_text(text)))
        {
            return AirModel.PreviewMedia.VOICE;
        }

        final String name = !TextUtils.isEmpty(filename) ? filename : display_name_from_message_text(text);
        final String mime = guess_mime_type_from_filename(name);
        final String kind = PushPreviewPayload.fileKind(name, mime);
        if (PushPreviewPayload.KIND_PHOTO.equals(kind) && mime != null && mime.startsWith("image/"))
        {
            return AirModel.PreviewMedia.PHOTO;
        }
        if (PushPreviewPayload.KIND_VIDEO.equals(kind))
        {
            return AirModel.PreviewMedia.VIDEO;
        }
        return AirModel.PreviewMedia.NONE;
    }
}
