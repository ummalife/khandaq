/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2022 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import com.l4digital.fastscroll.FastScroller;
import com.zoffcc.applications.sorm.GroupMessage;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperGeneric.format_chat_date_header;
import static com.zoffcc.applications.trifa.HelperGeneric.only_date_time_format;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

public class GroupMessagelistAdapter extends RecyclerView.Adapter implements FastScroller.SectionIndexer,
        ChatDateSeparatorHelper.DateHeaderSource
{
    private static final String TAG = "trifa.GrpMesgelistAdptr";
    /** KHANDAQ (inbox #81): the authors' tiles only, for the photos of the contacts behind members. */
    static final Object PAYLOAD_MEMBER_PHOTO = new Object();
    /** KHANDAQ (PRS-02): the words of the members' files that wait or stopped (redraw_member_files). */
    private static final Object PAYLOAD_MEMBER_PRESENCE = new Object();

    private final List<com.zoffcc.applications.sorm.GroupMessage> messagelistitems;
    private Context context;
    /** KHANDAQ (owner task 4): the media albums of these rows (MediaAlbumUi). */
    final MediaAlbumUi.Index album_index;
    /** KHANDAQ (15.12.2026, inbox #171): the lines of the forwarded files of these rows (ForwardLineUi). */
    final ForwardLineUi.Index line_index;
    /** KHANDAQ (01.12.2026, inbox #102): the rows of the message whose menu is up (AirMessagePopup). */
    final AirMenuHighlightUi.Rows menu_highlight;
    /** KHANDAQ (GRP-16, decision 3): the titles of the topics the feed draws over their runs; null elsewhere. */
    @Nullable
    ForumTopicFeedTitles feed_titles = null;
    /**
     * KHANDAQ (search highlight, 29.11): the group's search query the rows on show were drawn with. Each row marks its
     * match of the query as it binds (GroupMessageListFragment.group_search_messages_text); null while no query is on.
     */
    @Nullable
    private String drawn_query = MessagelistAdapter.marked_query(GroupMessageListFragment.group_search_messages_text);
    /**
     * KHANDAQ (inbox #68, 29.11): the count of adds (add_item), and the rows they gave the list lately. A load of the log
     * read off the UI thread replaces what the list shows (add_list_clear(List, long)), and a row the list was given
     * after the load began to read may be missing from what it read: our photo, whose row the send writes while the
     * group comes back from the send screen and reads its log. The log took the row away from the list until the next
     * load, the chat showed nothing of the send, and people sent the photo again.
     */
    private final java.util.concurrent.atomic.AtomicLong adds = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.ArrayDeque<AddedRow> added_rows = new java.util.ArrayDeque<>();
    /** Far more adds than come while a log is read; the oldest is forgotten past it. */
    private static final int ADDED_ROWS_KEPT = 256;

    /** KHANDAQ (inbox #68): a row add_item gave the list, and the count of adds that it made. */
    private static final class AddedRow
    {
        final GroupMessage row;
        final long count;

        AddedRow(final GroupMessage row, final long count)
        {
            this.row = row;
            this.count = count;
        }
    }

    private GroupMessage getSectionText_message_object = null;
    long getSectionText_message_object_ts = -1L;
    long getSectionText_message_object_ts2 = -1L;
    String getSectionText_message_object_ts_string = " ";
    String getSectionText_message_object_ts_string2 = " ";


    public GroupMessagelistAdapter(Context context, List<com.zoffcc.applications.sorm.GroupMessage> items)
    {
        // HelperGeneric.logI(TAG, "GroupMessagelistAdapter");

        this.messagelistitems = items;
        this.context = context;
        this.album_index = new MediaAlbumUi.Index(this, items, true);
        this.line_index = new ForwardLineUi.Index(this, items, true);
        this.menu_highlight = new AirMenuHighlightUi.Rows(this, items);
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder)
    {
        if (holder instanceof GroupMessageListHolder_file_outgoing_state_cancel)
        {
            ((GroupMessageListHolder_file_outgoing_state_cancel) holder).DetachedFromWindow(false);
        }
        else if (holder instanceof GroupMessageListHolder_file_incoming_state_cancel)
        {
            ((GroupMessageListHolder_file_incoming_state_cancel) holder).DetachedFromWindow(false);
        }
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType)
    {
        View view = null;

        switch (viewType)
        {
            case Message_model.TEXT_INCOMING_NOT_READ:
            case Message_model.TEXT_INCOMING_HAVE_READ:
                // KHANDAQ (redesign, stage 3b): every text of the group is an entry of the transcript, as in a
                // conversation with one person, compact list or not.
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
                return new GroupMessageListHolder_text_incoming_not_read(view, this.context);

            case Message_model.TEXT_OUTGOING_NOT_READ:
            case Message_model.TEXT_OUTGOING_HAVE_READ:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
                return new GroupMessageListHolder_text_outgoing_read(view, this.context);

            case Message_model.FILE_INCOMING_STATE_CANCEL:
                if (PREF__compact_chatlist)
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_group_list_ft_incoming_compact,
                                                                            parent, false);
                }
                else
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_group_list_ft_incoming, parent,
                                                                            false);
                }
                return new GroupMessageListHolder_file_incoming_state_cancel(view, this.context);

            case Message_model.FILE_OUTGOING_STATE_CANCEL:
                if (PREF__compact_chatlist)
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_outgoing_compact,
                                                                            parent, false);
                }
                else
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_outgoing, parent,
                                                                            false);
                }
                return new GroupMessageListHolder_file_outgoing_state_cancel(view, this.context);
        }

        view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_error, parent, false);
        return new GroupMessageListHolder_error(view, this.context);
    }

    @Override
    public int getItemViewType(int position)
    {
        if (position < 0 || position >= getItemCount())
        {
            return Message_model.ERROR_UNKNOWN;
        }

        final GroupMessage my_msg = this.messagelistitems.get(position);
        if (my_msg == null)
        {
            return Message_model.ERROR_UNKNOWN;
        }

        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.3): an event of a topic taken is a service line, drawn as
        // this device's lines are, whoever sent it.
        if (my_msg.forum_topic_taken)
        {
            return Message_model.TEXT_INCOMING_HAVE_READ;
        }
        if (my_msg.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // FILE -------------
            if (my_msg.direction == 0)
            {
                return Message_model.FILE_INCOMING_STATE_CANCEL;
            }
            else
            {
                return Message_model.FILE_OUTGOING_STATE_CANCEL;
            }
        }
        else
        {
            // TEXT -------------
            if (my_msg.direction == 0)
            {
                if (my_msg.read)
                {
                    return Message_model.TEXT_INCOMING_HAVE_READ;
                }
                else
                {
                    return Message_model.TEXT_INCOMING_NOT_READ;
                }
            }
            else
            {
                if (my_msg.read)
                {
                    return Message_model.TEXT_OUTGOING_HAVE_READ;
                }
                else
                {
                    return Message_model.TEXT_OUTGOING_NOT_READ;
                }
            }
        }
    }

    @Override
    public void onBindViewHolder(RecyclerView.ViewHolder holder, int position)
    {
        if (position < 0 || position >= getItemCount())
        {
            return;
        }

        final GroupMessage m2 = this.messagelistitems.get(position);
        MediaAlbumUi.beforeBind(holder.itemView);
        bindViewHolderForType(holder, m2);

        // KHANDAQ: Telegram-style captions — merge an adjacent TEXT into its media bubble.
        ChatCaptionHelper.apply_group_caption_state(context, this.messagelistitems, position, holder, album_index);
        // KHANDAQ (redesign, stage 3b): a file, a photo or a voice note is a message as any other.
        AirFileEntry.bindGroup(holder.itemView, m2, line_index);
        // KHANDAQ (owner task 4): the anchor of a media album draws it; its other rows collapse.
        MediaAlbumUi.afterBind(context, album_index, position, holder);
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file collapses; its file draws it.
        ForwardLineUi.afterBind(line_index, position, holder);
        // KHANDAQ (01.12.2026, #102): its place in its run, its author and their tile with it, and whether it is chosen.
        AirBubbles.boundGroup(this, holder.itemView, m2, position);
        // KHANDAQ (GRP-16, decision 3): in the feed of a group with topics, the row a run begins at speaks the title
        // drawn over it first.
        ForumTopicFeedTitles.spoken(feed_titles, holder.itemView, position);
        // KHANDAQ (01.12.2026, inbox #102): last, once the row says which message its bubble is.
        menu_highlight.bound(holder, position);
    }

    private void bindViewHolderForType(final RecyclerView.ViewHolder holder, final GroupMessage message)
    {
        try
        {
            final int viewType = holder.getItemViewType();
            switch (viewType)
            {
                case Message_model.TEXT_INCOMING_NOT_READ:
                case Message_model.TEXT_INCOMING_HAVE_READ:
                    if (holder instanceof GroupMessageListHolder_text_incoming_not_read)
                    {
                        ((GroupMessageListHolder_text_incoming_not_read) holder).bindMessageList(message);
                    }
                    break;

                case Message_model.TEXT_OUTGOING_NOT_READ:
                case Message_model.TEXT_OUTGOING_HAVE_READ:
                    if (holder instanceof GroupMessageListHolder_text_outgoing_read)
                    {
                        ((GroupMessageListHolder_text_outgoing_read) holder).bindMessageList(message);
                    }
                    break;

                case Message_model.FILE_INCOMING_STATE_CANCEL:
                    if (holder instanceof GroupMessageListHolder_file_incoming_state_cancel)
                    {
                        ((GroupMessageListHolder_file_incoming_state_cancel) holder).bindMessageList(message);
                    }
                    break;

                case Message_model.FILE_OUTGOING_STATE_CANCEL:
                    if (holder instanceof GroupMessageListHolder_file_outgoing_state_cancel)
                    {
                        ((GroupMessageListHolder_file_outgoing_state_cancel) holder).bindMessageList(message);
                    }
                    break;

                default:
                    if (holder instanceof GroupMessageListHolder_error)
                    {
                        ((GroupMessageListHolder_error) holder).bindMessageList(message);
                    }
                    break;
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "onBindViewHolder:EE1:" + e.getMessage());
            if (holder instanceof GroupMessageListHolder_error)
            {
                try
                {
                    ((GroupMessageListHolder_error) holder).bindMessageList(message);
                }
                catch (Exception ignored)
                {
                }
            }
        }
    }

    @Override
    public int getItemCount()
    {
        if (this.messagelistitems != null)
        {
            // HelperGeneric.logI(TAG, "getItemCount:" + this.messagelistitems.size());
            return this.messagelistitems.size();
        }
        else
        {
            return 0;
        }
    }

    // KHANDAQ (#209): position -> GroupMessage for the swipe-to-reply ItemTouchHelper.
    public com.zoffcc.applications.sorm.GroupMessage getMessageAtPosition(int position)
    {
        try
        {
            if (this.messagelistitems != null && position >= 0 && position < this.messagelistitems.size())
            {
                return this.messagelistitems.get(position);
            }
        }
        catch (Exception ignored)
        {
        }
        return null;
    }

    public void add_list_clear(List<com.zoffcc.applications.sorm.GroupMessage> new_items)
    {
        // HelperGeneric.logI(TAG, "add_list_clear:" + new_items);

        try
        {
            // KHANDAQ (QA 20.12.2026): a row of the log read before its copy ended takes its copy's name and size.
            GroupOutgoingCopy.SETTLED.settleAll(new_items);
            // KHANDAQ: skip the full rebuild when nothing visible changed — a blind
            // notifyDataSetChanged() blanks every media thumbnail (Glide reload) and makes the
            // whole chat blink on each onResume / delayed refresh.
            // KHANDAQ (search highlight, 29.11): a new query is a visible change too
            // (MessagelistAdapter.add_list_clear).
            final String query = MessagelistAdapter.marked_query(GroupMessageListFragment.group_search_messages_text);
            if (same_rendered_state(this.messagelistitems, new_items) && java.util.Objects.equals(query, drawn_query))
            {
                return;
            }
            // HelperGeneric.logI(TAG, "add_list_clear:001:new_items=" + new_items);
            this.messagelistitems.clear();
            this.messagelistitems.addAll(new_items);
            this.notifyDataSetChanged();
            drawn_query = query;
            // HelperGeneric.logI(TAG, "add_list_clear:002");
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_list_clear:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (inbox #68): the count of adds so far. A load of the log notes it before it reads, and gives it to
     * add_list_clear(List, long) with what it read.
     */
    long adds_so_far()
    {
        return adds.get();
    }

    /**
     * KHANDAQ (inbox #68, 29.11): add_list_clear of a log read after adds_so_far() gave readAfter. A row the list was
     * given since, and still shows, stays where the log does not hold it: it may have been written after the read
     * began. A row given before is in the log, or was deleted, or is left out by what the log is (a search).
     */
    public void add_list_clear(final List<com.zoffcc.applications.sorm.GroupMessage> new_items, final long readAfter)
    {
        add_list_clear(new_items, readAfter, null);
    }

    /**
     * KHANDAQ (inbox #67, 04.12.2026): add_list_clear(List, long) of a log read under a search or the list of files. A
     * row given while it was read stays only where readHolds says the read would hold it, as the rows the load read: a
     * message sent meanwhile showed among what a search found, whatever its words. Null holds every row.
     */
    public void add_list_clear(final List<com.zoffcc.applications.sorm.GroupMessage> new_items, final long readAfter,
                               @Nullable final java.util.function.Predicate<GroupMessage> readHolds)
    {
        List<com.zoffcc.applications.sorm.GroupMessage> shown = new_items;
        try
        {
            for (final AddedRow added : added_rows)
            {
                if (added.count <= readAfter)
                {
                    continue;
                }
                // As the list has it now: changed since (update_item), or gone (remove_item).
                final GroupMessage now = same_message_in(this.messagelistitems, added.row);
                if ((now == null) || (same_message_in(shown, now) != null)
                    || ((readHolds != null) && !readHolds.test(now)))
                {
                    continue;
                }
                if (shown == new_items)
                {
                    shown = new java.util.ArrayList<>(new_items);
                }
                shown.add(GroupMessageLayoutHelper.sortedInsertIndex(shown, now), now);
            }
            // Every load to come reads after this one did.
            while (!added_rows.isEmpty() && (added_rows.peekFirst().count <= readAfter))
            {
                added_rows.pollFirst();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "add_list_clear:kept:EE:" + e.getMessage());
        }
        add_list_clear(shown);
    }

    // is_new is deliberately ignored: it is reset in the DB on every resume and never rendered
    // inside a chat row, so including it would defeat the skip on every re-entry.
    static boolean same_rendered_state(final List<com.zoffcc.applications.sorm.GroupMessage> old_items,
                                       final List<com.zoffcc.applications.sorm.GroupMessage> new_items)
    {
        if (old_items == null || new_items == null || old_items.size() != new_items.size())
        {
            return false;
        }

        for (int i = 0; i < old_items.size(); i++)
        {
            final com.zoffcc.applications.sorm.GroupMessage a = old_items.get(i);
            final com.zoffcc.applications.sorm.GroupMessage b = new_items.get(i);
            if (a == null || b == null)
            {
                return false;
            }
            if (a.id != b.id || a.direction != b.direction ||
                a.TRIFA_MESSAGE_TYPE != b.TRIFA_MESSAGE_TYPE || a.private_message != b.private_message ||
                a.sent_timestamp != b.sent_timestamp || a.rcvd_timestamp != b.rcvd_timestamp ||
                a.read != b.read || a.edited != b.edited || a.was_synced != b.was_synced ||
                a.TRIFA_SYNC_TYPE != b.TRIFA_SYNC_TYPE || a.filesize != b.filesize ||
                !java.util.Objects.equals(a.text, b.text) ||
                !java.util.Objects.equals(a.tox_group_peername, b.tox_group_peername) ||
                !java.util.Objects.equals(a.tox_group_peer_pubkey, b.tox_group_peer_pubkey) ||
                !java.util.Objects.equals(a.file_name, b.file_name) ||
                !java.util.Objects.equals(a.filename_fullpath, b.filename_fullpath) ||
                !java.util.Objects.equals(a.reactions, b.reactions) ||
                !java.util.Objects.equals(a.reply_header, b.reply_header) ||
                a.written_timestamp != b.written_timestamp)
            {
                return false;
            }
        }

        return true;
    }

    synchronized public void redraw_all_items()
    {
        this.notifyDataSetChanged();
    }

    /** KHANDAQ (user video 17.08): selection highlight only — see MessagelistAdapter for the why. */
    synchronized public void redraw_selection_only()
    {
        this.notifyItemRangeChanged(0, getItemCount(), MessagelistAdapter.PAYLOAD_SELECTION);
    }

    /**
     * KHANDAQ (inbox #81): the authors' tiles only: the photos of the contacts behind members came in or changed
     * (AirMemberContacts). The rest of every row, its media first, stays as drawn.
     */
    synchronized public void redraw_member_photos()
    {
        this.notifyItemRangeChanged(0, getItemCount(), PAYLOAD_MEMBER_PHOTO);
    }

    /**
     * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6, rule 8): the presence of a member shows in another way: a file
     * of theirs that waits or stopped says so in other words. What it shows of its media stays as drawn.
     */
    synchronized public void redraw_member_files()
    {
        this.notifyItemRangeChanged(0, getItemCount(), PAYLOAD_MEMBER_PRESENCE);
    }

    /**
     * The row of items that is candidate: the same row (its id), or the same message of the same group (its id hash);
     * null when none is.
     */
    @Nullable
    static GroupMessage same_message_in(final List<GroupMessage> items, final GroupMessage candidate)
    {
        if (candidate == null || items == null)
        {
            return null;
        }

        for (int i = 0; i < items.size(); i++)
        {
            final GroupMessage existing = items.get(i);
            if (candidate.id > 0 && existing.id == candidate.id)
            {
                return existing;
            }

            if (candidate.msg_id_hash != null && !candidate.msg_id_hash.isEmpty()
                    && candidate.msg_id_hash.equalsIgnoreCase(existing.msg_id_hash)
                    && candidate.group_identifier != null
                    && candidate.group_identifier.equalsIgnoreCase(existing.group_identifier))
            {
                return existing;
            }
        }

        return null;
    }

    public void add_item(GroupMessage new_item)
    {
        // HelperGeneric.logI(TAG, "add_item:" + new_item + ":" + this.messagelistitems.size());

        try
        {
            if (new_item != null && same_message_in(this.messagelistitems, new_item) != null)
            {
                return;
            }
            // KHANDAQ (QA 20.12.2026): a row read before its copy ended, handed over after it, takes its copy's name
            // and size: it named the reserved place, where no file is (add_single_group_message_from_messge_id).
            GroupOutgoingCopy.SETTLED.settle(new_item);

            final int insertPos = GroupMessageLayoutHelper.sortedInsertIndex(this.messagelistitems, new_item);
            this.messagelistitems.add(insertPos, new_item);
            // KHANDAQ (inbox #68): a load reading the log now may not hold it (add_list_clear(List, long)).
            added_rows.addLast(new AddedRow(new_item, adds.incrementAndGet()));
            if (added_rows.size() > ADDED_ROWS_KEPT)
            {
                added_rows.pollFirst();
            }
            this.notifyItemInserted(insertPos);
            // A caption that arrives after its media collapses into the media row above it, which an
            // insert alone does not redraw: the caption was invisible until the chat was scrolled.
            notify_caption_state(insertPos - 1);
            notify_caption_state(insertPos + 1);
            // KHANDAQ (01.12.2026, #102): and its run.
            AirBubbles.neighboursChanged(this, context, insertPos - 1, insertPos + 1);
            notify_replies_near(new_item);
            // HelperGeneric.logI(TAG, "add_item:002:" + this.messagelistitems.size());
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_item:EE:" + e.getMessage());
        }
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                 @NonNull java.util.List payloads)
    {
        // Same scheme as MessagelistAdapter: progress (#181), selection (user video 17.08) and caption
        // (QA 02.10) payloads each touch one self-contained part of the row, so any mix of them is
        // applied piece by piece; only an unknown payload, or none, takes the full bind.
        boolean progress = false;
        boolean caption = false;
        boolean memberPhoto = false;
        boolean memberPresence = false;
        boolean partial = !payloads.isEmpty();
        for (Object p : payloads)
        {
            if (p == MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS)
            {
                progress = true;
            }
            else if (p == MessagelistAdapter.PAYLOAD_CAPTION)
            {
                caption = true;
            }
            else if (p == PAYLOAD_MEMBER_PHOTO)
            {
                memberPhoto = true;
            }
            else if (p == PAYLOAD_MEMBER_PRESENCE)
            {
                memberPresence = true;
            }
            else if (p != MessagelistAdapter.PAYLOAD_SELECTION && p != MediaAlbumUi.PAYLOAD_ALBUM)
            {
                partial = false;
                break;
            }
        }

        if (caption && AirTranscript.isEntry(holder.itemView))
        {
            // KHANDAQ (tester 21.11, 8255): a neighbour that came or went (the caption payload) moves where a run starts
            // and ends, and a day, so a text takes the full bind; a file takes what AirBubbles puts on it below.
            partial = false;
        }
        if (partial)
        {
            try
            {
                final GroupMessage m = (GroupMessage) this.messagelistitems.get(position);
                if (progress)
                {
                    ChatTransferProgressHelper.applyGroup(context, holder.itemView, m, m.direction == 1);
                }
                if (caption)
                {
                    ChatCaptionHelper.apply_group_caption_state(context, this.messagelistitems, position, holder,
                                                                album_index);
                }
                if (caption || memberPresence)
                {
                    // A file: its caption follows its neighbours, its words its sender (no-op for a text).
                    AirFileEntry.bindGroup(holder.itemView, m, line_index);
                }
                if (memberPhoto)
                {
                    // A text entry's tile, or a file entry's.
                    AirTranscript.bindAuthorPhoto(holder.itemView.findViewById(R.id.air_entry_tile), m);
                    AirTranscript.bindAuthorPhoto(holder.itemView.findViewById(R.id.air_file_tile), m);
                }
                MediaAlbumUi.afterBind(context, album_index, position, holder);
                ForwardLineUi.afterBind(line_index, position, holder);
                // Its place in its run, its author and their tile with it, and whether it is chosen (the selection
                // payload asks for nothing else).
                AirBubbles.boundGroup(this, holder.itemView, m, position);
                // KHANDAQ (GRP-16, decision 3): a file or an album that spoke its sentence again starts it with the
                // title over it, as the full bind does.
                ForumTopicFeedTitles.spoken(feed_titles, holder.itemView, position);
                menu_highlight.bound(holder, position);
                return;
            }
            catch (Exception ignored)
            {
                // fall through to the full bind
            }
        }

        super.onBindViewHolder(holder, position, payloads);
    }

    /**
     * KHANDAQ (inbox #10, 27.11): the replies draw their quotes again, as one of them may quote the row just removed,
     * which a delete remembered first (HelperReply.rememberDeletedReplyTarget). Only rows that open with a reply, and
     * files that came with one.
     */
    private void notify_reply_rows()
    {
        for (int i = 0; i < this.messagelistitems.size(); i++)
        {
            final com.zoffcc.applications.sorm.GroupMessage row = this.messagelistitems.get(i);
            final String head = (row == null) ? null : replyHead(row);
            if ((head != null) && head.startsWith(MessageReplyHelper.HEADER_PREFIX))
            {
                this.notifyItemChanged(i);
            }
        }
    }

    /**
     * KHANDAQ (inbox #115): the replies whose heads are dated near the row that came or changed draw their quotes
     * again: it may be the one they quote, and whose message that is (ReplyHeads) may be known now.
     */
    private void notify_replies_near(final GroupMessage changed)
    {
        for (int i = 0; i < this.messagelistitems.size(); i++)
        {
            final GroupMessage row = this.messagelistitems.get(i);
            final long headMs = (row == null) ? 0L : MessageReplyHelper.headTimeMs(replyHead(row));
            if ((headMs > 0L) && isNear(changed, headMs))
            {
                this.notifyItemChanged(i);
            }
        }
    }

    /** What the head of a reply opens, when the row is one. */
    @Nullable
    private static String replyHead(final GroupMessage row)
    {
        return (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) ? row.reply_header : row.text;
    }

    /** Same as MessagelistAdapter.notify_caption_state: a media row and its caption depend on each other. */
    private void notify_caption_state(final int pos)
    {
        if ((pos >= 0) && (pos < this.messagelistitems.size()))
        {
            this.notifyItemChanged(pos, MessagelistAdapter.PAYLOAD_CAPTION);
        }
    }

    synchronized public boolean update_item(final GroupMessage new_item)
    {
        // HelperGeneric.logI(TAG, "update_item:" + new_item);

        boolean found_item = false;

        try
        {
            // KHANDAQ (QA 20.12.2026): as add_item, a row read before its copy ended.
            GroupOutgoingCopy.SETTLED.settle(new_item);
            Iterator it = this.messagelistitems.iterator();
            while (it.hasNext())
            {
                GroupMessage m2 = (GroupMessage) it.next();

                if (m2.id == new_item.id)
                {
                    found_item = true;
                    int pos = this.messagelistitems.indexOf(m2);
                    // HelperGeneric.logI(TAG, "update_item:003:" + pos);
                    final GroupMessage old_item = m2;
                    this.messagelistitems.set(pos, new_item);
                    // KHANDAQ (#181): byte-counter-only transfer ticks go out as a PROGRESS payload —
                    // a full rebind restarted the holder's spinner/Glide load on every tick and the
                    // bubble blinked through the whole transfer.
                    // KHANDAQ (release 0.2.40, found by QA on a real phone): when the caller mutated
                    // the STORED instance in place, old_item and new_item are the same object, so
                    // every comparison below is trivially true — including the reactions guard that
                    // exists precisely to force a rebind. That is how reacting to a voice note left
                    // the chip frozen: the write reached the database (the correct state appeared
                    // after a restart) and the row simply never rebound.
                    //
                    // HelperMessageReaction and HelperMessageEdit both do `gm.reactions = ...` on the
                    // adapter's own object and then hand it back. The transfer-progress path does
                    // not: it re-reads the row from ORM, so a fresh object arrives there and this
                    // stays a progress-only update, keeping the #172 anti-flicker behaviour intact.
                    //
                    // Aliasing means "we cannot know what changed", and the only safe answer to that
                    // is a full rebind.
                    final boolean aliased = (old_item == new_item);
                    final boolean progressOnly =
                            !aliased
                            && old_item.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                            && old_item.TRIFA_MESSAGE_TYPE == new_item.TRIFA_MESSAGE_TYPE
                            && ((old_item.filename_fullpath == null) == (new_item.filename_fullpath == null))
                            && old_item.filesize == new_item.filesize
                            // KHANDAQ: a reaction change must force a FULL rebind (chip row + selection
                            // state), otherwise a reaction on a media/voice row only shows up after
                            // re-entering the chat (progress payload skips bind_reactions_row).
                            && java.util.Objects.equals(old_item.reactions, new_item.reactions)
                            // KHANDAQ (owner, 28.11): the reply of a file arrived: the quote is drawn by a full bind.
                            && java.util.Objects.equals(old_item.reply_header, new_item.reply_header);
                    if (progressOnly)
                    {
                        this.notifyItemChanged(pos, MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS);
                    }
                    else
                    {
                        this.notifyItemChanged(pos);
                    }
                    // KHANDAQ (captions): a change to this row can merge/unmerge it with a neighbour
                    // (media arriving under the NEXT text, an edit of a text under the media ABOVE
                    // it). Progress ticks change neither, so they leave the neighbours alone (#172).
                    if (!progressOnly)
                    {
                        notify_caption_state(pos - 1);
                        notify_caption_state(pos + 1);
                        // KHANDAQ (01.12.2026, #102): and where its run starts and ends.
                        AirBubbles.neighboursChanged(this, context, pos - 1, pos + 1);
                        notify_replies_near(new_item);
                    }
                    break;
                }
            }

            // this.notifyDataSetChanged();
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "update_item:EE:" + e.getMessage());
        }

        return found_item;
    }

    synchronized public void refresh_file_progress_by_hash(final String msgIdHash)
    {
        refresh_file_progress_by_hash(msgIdHash, false);
    }

    /**
     * progressOnly: a step of a transfer under way (HelperGroup.post_group_file_progress_refresh), drawn by the
     * PROGRESS payload alone (ChatTransferProgressHelper.applyGroup in onBindViewHolder), as update_item does
     * since #181. A whole bind puts the picture of a photo or a video back, which showed as a blink.
     */
    synchronized public void refresh_file_progress_by_hash(final String msgIdHash, final boolean progressOnly)
    {
        if (msgIdHash == null)
        {
            return;
        }

        try
        {
            for (int pos = 0; pos < this.messagelistitems.size(); pos++)
            {
                final GroupMessage m2 = this.messagelistitems.get(pos);
                if (msgIdHash.equalsIgnoreCase(m2.msg_id_hash))
                {
                    if (progressOnly)
                    {
                        this.notifyItemChanged(pos, MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS);
                    }
                    else
                    {
                        this.notifyItemChanged(pos);
                    }
                    return;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "refresh_file_progress_by_hash:EE:" + e.getMessage());
        }
    }

    synchronized public void remove_placeholder_by_msg_id_hash(final String msgIdHash)
    {
        if (msgIdHash == null)
        {
            return;
        }

        try
        {
            for (int pos = 0; pos < this.messagelistitems.size(); pos++)
            {
                final GroupMessage m2 = this.messagelistitems.get(pos);
                if (m2.id < 0 && msgIdHash.equalsIgnoreCase(m2.msg_id_hash))
                {
                    this.messagelistitems.remove(pos);
                    this.notifyItemRemoved(pos);
                    notify_caption_state(pos - 1);
                    notify_caption_state(pos);
                    // KHANDAQ (01.12.2026, #102): and the runs around it.
                    AirBubbles.neighboursChanged(this, context, pos - 1, pos);
                    return;
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "remove_placeholder_by_msg_id_hash:EE:" + e.getMessage());
        }
    }

    synchronized public void remove_item(final GroupMessage del_item)
    {
        try
        {
            Iterator it = this.messagelistitems.iterator();
            while (it.hasNext())
            {
                GroupMessage m2 = (GroupMessage) it.next();

                if (m2.id == del_item.id)
                {
                    int pos = this.messagelistitems.indexOf(m2);
                    this.messagelistitems.remove(pos);
                    this.notifyItemRemoved(pos);
                    // the rows now meeting at pos may pair up (or lose their pair) as media + caption
                    notify_caption_state(pos - 1);
                    notify_caption_state(pos);
                    // KHANDAQ (01.12.2026, #102): and be one run.
                    AirBubbles.neighboursChanged(this, context, pos - 1, pos);
                    // KHANDAQ (inbox #10, 27.11): and a reply may quote the row that went.
                    notify_reply_rows();
                    break;
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "update_item:EE:" + e.getMessage());
        }
    }

    @Override
    public String getSectionText(int position)
    {
        // set fastscroller bluble text
        return " ";
    }

    public String getDateHeaderText(int position)
    {
        try
        {
            final GroupMessage message = (GroupMessage) messagelistitems.get(position);
            final long ts = GroupMessageLayoutHelper.effectiveSortTimestampMs(message);
            return format_chat_date_header(context, ts);
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return " ";
        }
    }

    public boolean shouldShowDateHeader(int position)
    {
        if (position < 1)
        {
            return true;
        }

        try
        {
            return !getDateHeaderText(position).equals(getDateHeaderText(position - 1));
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return true;
        }
    }

    public int findPositionForReply(final MessageReplyHelper.ReplyMeta replyMeta)
    {
        if (replyMeta == null || messagelistitems == null)
        {
            return -1;
        }

        // KHANDAQ #197: the embedded localMessageId is a device-local autoincrement PK that is NOT
        // stable across DB regen/migration or across devices: it counts only on the replier's phone, with
        // a consistent time. KHANDAQ (inbox #46): ReplyTargetMatcher finds the message by the rest of the
        // header. A message that came late (offline, history sync) is dated here by its arrival and on the
        // replier's phone maybe by its sending, further apart than the 5 s slack: its sending time and its
        // words still name it.
        // KHANDAQ (inbox #109): a photo says the words of the caption under it, and the row that shows the message is
        // the one to go to: the photo of a caption, the anchor of an album.
        final Map<Long, Object> ofAlbums = album_index.captions();
        final List<ReplyTargetMatcher.Row> rows = new java.util.ArrayList<>(messagelistitems.size());
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final GroupMessage message = messagelistitems.get(i);
            rows.add(message == null ? null : replyRow(message, i, ofAlbums));
        }
        final int found = ReplyTargetMatcher.find(rows, replyMeta);
        return shown_at(found);
    }

    /**
     * The row that shows the message at {@code found}: the file of the line of a forwarded file, the photo of a caption,
     * the anchor of an album, or its own; -1 for none.
     */
    private int shown_at(final int found)
    {
        // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file is shown by its file.
        final long file = ((found >= 0) && (found < messagelistitems.size()) && (messagelistitems.get(found) != null))
                          ? line_index.fileOf(messagelistitems.get(found).id) : -1L;
        if (file >= 0L)
        {
            return album_index.shownAt(MediaAlbumUi.positionOf(messagelistitems, file));
        }
        return ChatCaptionHelper.is_merged_group_caption(context, messagelistitems, found, album_index)
               ? found - 1 : album_index.shownAt(found);
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the row that shows the message {@code id}, found by a search (a
     * caption's photo, an album's anchor, as for a quote); -1 when the log does not hold it.
     */
    int shown_position_of_id(final long id)
    {
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final GroupMessage m = messagelistitems.get(i);
            if ((m != null) && (m.id == id))
            {
                return shown_at(i);
            }
        }
        return -1;
    }

    /** KHANDAQ (MSG-13): the messages the log holds, the oldest first, as the search looks through them. */
    List<GroupMessage> items_snapshot()
    {
        return new java.util.ArrayList<>(messagelistitems);
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the rows on show highlight the query of the search now
     * (GroupMessageListFragment.group_search_messages_text); drawn again only when it changed.
     */
    void redraw_for_query()
    {
        final String query = MessagelistAdapter.marked_query(GroupMessageListFragment.group_search_messages_text);
        if (!java.util.Objects.equals(query, drawn_query))
        {
            drawn_query = query;
            notifyDataSetChanged();
        }
    }

    /**
     * A message as a reply's header can name it; ofAlbums are the captions of the albums (album_index), which only a
     * file asks for.
     */
    private ReplyTargetMatcher.Row replyRow(final GroupMessage message, final int at,
                                            @Nullable final Map<Long, Object> ofAlbums)
    {
        // KHANDAQ (B1): the caption looked up once, for its words and for whether it was edited.
        final Supplier<GroupMessage> caption = ReplyTargetMatcher.once(
                () -> ofAlbums.containsKey(message.id)
                      ? (GroupMessage) ofAlbums.get(message.id)
                      : pictureCaptionRow(message, at));
        return ReplyTargetMatcher.groupRow(message, () -> {
            final GroupMessage shown = caption.get();
            // KHANDAQ (15.12.2026, inbox #171): the words of a line, without its header.
            return (shown == null) ? null : ForwardLineUi.wordsOf(shown.text);
        }, () -> {
            final GroupMessage shown = caption.get();
            return (shown != null) && shown.edited;
        });
    }

    /** KHANDAQ (inbox #115): whether the list is of this group. */
    boolean isOf(@Nullable final String groupIdentifier)
    {
        final GroupMessage first = get_item(0);
        return (first != null) && (groupIdentifier != null) && groupIdentifier.equalsIgnoreCase(first.group_identifier);
    }

    /** KHANDAQ (inbox #115): the messages dated near the time of a head, without the reply it is of (ReplyHeads). */
    List<ReplyHeads.Near> near(final long headMs, final long replyId)
    {
        final List<ReplyHeads.Near> near = new java.util.ArrayList<>();
        Map<Long, Object> ofAlbums = null;
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final GroupMessage message = messagelistitems.get(i);
            if ((message == null) || (message.id == replyId) || !isNear(message, headMs))
            {
                continue;
            }
            if ((ofAlbums == null) && (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value))
            {
                ofAlbums = album_index.captions();
            }
            // KHANDAQ (B1): a picture says what it is, its row reading the caption under it.
            near.add(ReplyHeads.Near.withCaptions(message, replyRow(message, i, ofAlbums)));
        }
        return near;
    }

    private static boolean isNear(final GroupMessage message, final long headMs)
    {
        return ReplyTargetMatcher.distance(message.sent_timestamp, message.rcvd_timestamp, headMs)
               <= ReplyTargetMatcher.SAME_TIME_MS;
    }

    /** KHANDAQ (15.12.2026, inbox #171): as MessagelistAdapter.pictureCaptionRow, in a group. */
    @Nullable
    GroupMessage pictureCaptionRow(final GroupMessage file, final int at)
    {
        final GroupMessage caption = ChatCaptionHelper.group_caption_row(context, messagelistitems, at, album_index);
        if ((caption != null) || !ForwardLineUi.isPicture(file))
        {
            return caption;
        }
        final Object line = line_index.lineOf(file.id);
        return (line instanceof GroupMessage) ? (GroupMessage) line : null;
    }

    /** KHANDAQ (15.12.2026, inbox #171): as above, for {@code file} wherever it stands. */
    @Nullable
    GroupMessage pictureCaptionOf(final GroupMessage file)
    {
        return pictureCaptionRow(file, MediaAlbumUi.positionOf(messagelistitems, file.id));
    }

    /** KHANDAQ (inbox #109): the text the group shows as the caption of the photo or the video {@code file}, or null. */
    @Nullable
    GroupMessage captionOf(final GroupMessage file)
    {
        return captionOfRow(file.id);
    }

    /** KHANDAQ (inbox #146): as {@link #captionOf}, for the row {@code fileId}; null for none. */
    @Nullable
    GroupMessage captionOfRow(final long fileId)
    {
        return ChatCaptionHelper.group_caption_row(context, messagelistitems,
                                                   MediaAlbumUi.positionOf(messagelistitems, fileId), album_index);
    }

    public GroupMessage get_item(int position)
    {
        try
        {
            return (GroupMessage) messagelistitems.get(position);
        }
        catch (Exception e)
        {
            return null;
        }
    }

    public String getPrvPeer(int position)
    {
        try
        {
            GroupMessage getSectionText_message_object2 = (GroupMessage) messagelistitems.get(position);

            if (getSectionText_message_object2.direction == 0)
            {
                // incoming msg
                return ("I_" + getSectionText_message_object2.tox_group_peer_pubkey);
            }
            else
            {
                // outgoing msg
                return ("O_" + getSectionText_message_object2.tox_group_peer_pubkey);
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return null;
        }
    }

    public static class DateTime_in_out
    {
        long timestamp;
        int direction;
        String pk;
    }

    public DateTime_in_out getDateTime(int position)
    {
        DateTime_in_out ret = new DateTime_in_out();

        try
        {
            // direction: 0 -> msg received, 1 -> msg sent
            GroupMessage getSectionText_message_object2 = (GroupMessage) messagelistitems.get(position);

            if (getSectionText_message_object2.direction == 0)
            {
                // incoming msg
                ret.direction = 0;
                ret.timestamp = getSectionText_message_object2.sent_timestamp;
                ret.pk = getSectionText_message_object2.tox_group_peer_pubkey;
                return ret;
            }
            else
            {
                // outgoing msg
                ret.direction = 1;
                ret.timestamp = getSectionText_message_object2.sent_timestamp;
                ret.pk = getSectionText_message_object2.tox_group_peer_pubkey;
                return ret;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return null;
        }
    }
}
