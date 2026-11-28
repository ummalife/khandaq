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

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperGeneric.format_chat_date_header;
import static com.zoffcc.applications.trifa.HelperGeneric.only_date_time_format;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

public class GroupMessagelistAdapter extends RecyclerView.Adapter implements FastScroller.SectionIndexer,
        ChatDateSeparatorHelper.DateHeaderSource
{
    private static final String TAG = "trifa.GrpMesgelistAdptr";

    private final List<com.zoffcc.applications.sorm.GroupMessage> messagelistitems;
    private Context context;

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
        bindViewHolderForType(holder, m2);

        // KHANDAQ: Telegram-style captions — merge an adjacent TEXT into its media bubble.
        ChatCaptionHelper.apply_group_caption_state(context, this.messagelistitems, position, holder);
        // KHANDAQ (redesign, stage 3b): a file, a photo or a voice note is an entry of the transcript.
        AirFileEntry.bindGroup(holder.itemView, m2, position);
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
            // KHANDAQ: skip the full rebuild when nothing visible changed — a blind
            // notifyDataSetChanged() blanks every media thumbnail (Glide reload) and makes the
            // whole chat blink on each onResume / delayed refresh.
            if (same_rendered_state(this.messagelistitems, new_items))
            {
                return;
            }
            // HelperGeneric.logI(TAG, "add_list_clear:001:new_items=" + new_items);
            this.messagelistitems.clear();
            this.messagelistitems.addAll(new_items);
            this.notifyDataSetChanged();
            // HelperGeneric.logI(TAG, "add_list_clear:002");
        }
        catch (Exception e)
        {
            e.printStackTrace();
            HelperGeneric.logI(TAG, "add_list_clear:EE:" + e.getMessage());
        }
    }

    // is_new is deliberately ignored: it is reset in the DB on every resume and never rendered
    // inside a chat row, so including it would defeat the skip on every re-entry.
    private static boolean same_rendered_state(final List<com.zoffcc.applications.sorm.GroupMessage> old_items,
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
                a.filesize != b.filesize ||
                !java.util.Objects.equals(a.text, b.text) ||
                !java.util.Objects.equals(a.tox_group_peername, b.tox_group_peername) ||
                !java.util.Objects.equals(a.tox_group_peer_pubkey, b.tox_group_peer_pubkey) ||
                !java.util.Objects.equals(a.file_name, b.file_name) ||
                !java.util.Objects.equals(a.filename_fullpath, b.filename_fullpath) ||
                !java.util.Objects.equals(a.reactions, b.reactions) ||
                !java.util.Objects.equals(a.reply_header, b.reply_header))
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

    private boolean isDuplicateGroupMessage(final GroupMessage candidate, final List<GroupMessage> items)
    {
        if (candidate == null || items == null)
        {
            return false;
        }

        for (int i = 0; i < items.size(); i++)
        {
            final GroupMessage existing = items.get(i);
            if (candidate.id > 0 && existing.id == candidate.id)
            {
                return true;
            }

            if (candidate.msg_id_hash != null && !candidate.msg_id_hash.isEmpty()
                    && candidate.msg_id_hash.equalsIgnoreCase(existing.msg_id_hash)
                    && candidate.group_identifier != null
                    && candidate.group_identifier.equalsIgnoreCase(existing.group_identifier))
            {
                return true;
            }
        }

        return false;
    }

    public void add_item(GroupMessage new_item)
    {
        // HelperGeneric.logI(TAG, "add_item:" + new_item + ":" + this.messagelistitems.size());

        try
        {
            if (new_item != null && isDuplicateGroupMessage(new_item, this.messagelistitems))
            {
                return;
            }

            final int insertPos = GroupMessageLayoutHelper.sortedInsertIndex(this.messagelistitems, new_item);
            this.messagelistitems.add(insertPos, new_item);
            this.notifyItemInserted(insertPos);
            // A caption that arrives after its media collapses into the media row above it, which an
            // insert alone does not redraw: the caption was invisible until the chat was scrolled.
            notify_caption_state(insertPos - 1);
            notify_caption_state(insertPos + 1);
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
        boolean selection = false;
        boolean caption = false;
        boolean partial = !payloads.isEmpty();
        for (Object p : payloads)
        {
            if (p == MessagelistAdapter.PAYLOAD_TRANSFER_PROGRESS)
            {
                progress = true;
            }
            else if (p == MessagelistAdapter.PAYLOAD_SELECTION)
            {
                selection = true;
            }
            else if (p == MessagelistAdapter.PAYLOAD_CAPTION)
            {
                caption = true;
            }
            else
            {
                partial = false;
                break;
            }
        }

        if ((selection || caption) && AirTranscript.isEntry(holder.itemView))
        {
            // An entry's ground also says whether it mentions you: the full bind draws both. KHANDAQ (tester 21.11,
            // 8255): a neighbour that came or went (the caption payload) moves where a run starts and ends, so a text
            // entry takes the full bind for its author and its tile too; a file entry puts both in bindGroup below.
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
                if (selection)
                {
                    final View container = holder.itemView.findViewById(R.id.layout_message_container);
                    if (container != null)
                    {
                        // The group's selection, not the conversation's with one person.
                        if (MainActivity.selected_group_messages.contains(m.id))
                        {
                            container.setBackgroundResource(R.drawable.bg_message_selection);
                        }
                        else
                        {
                            container.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                        }
                    }
                }
                if (caption)
                {
                    ChatCaptionHelper.apply_group_caption_state(context, this.messagelistitems, position, holder);
                    // A file entry: its author over a run follows its neighbours (no-op for a text).
                    AirFileEntry.bindGroup(holder.itemView, m, position);
                }
                return;
            }
            catch (Exception ignored)
            {
                // fall through to the full bind
            }
        }

        super.onBindViewHolder(holder, position, payloads);
    }

    /** Same as MessagelistAdapter.notify_caption_state: a media row and its caption depend on each other. */
    /**
     * KHANDAQ (inbox #10, 27.11): the replies draw their quotes again, as one of them may quote the row just removed,
     * which a delete remembered first (HelperReply.rememberDeletedReplyTarget). Only rows that open with a reply.
     */
    private void notify_reply_rows()
    {
        for (int i = 0; i < this.messagelistitems.size(); i++)
        {
            final com.zoffcc.applications.sorm.GroupMessage row = this.messagelistitems.get(i);
            if ((row != null) && (row.text != null) && row.text.startsWith(MessageReplyHelper.HEADER_PREFIX))
            {
                this.notifyItemChanged(i);
            }
        }
    }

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
        // stable across DB regen/migration or across devices. Trusting it unconditionally made a
        // stale/foreign id collide with an unrelated local row -> "уносит куда-то". Accept the exact
        // id ONLY when its timestamp is consistent; otherwise fall back to the CLOSEST-timestamp
        // (+pubkey) candidate. Mirrors iOS ChatReplyController bestDelta behaviour.
        final boolean hasTs = replyMeta.sortTimestampMs > 0L;
        int bestIndex = -1;
        long bestDelta = Long.MAX_VALUE;
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final GroupMessage message = (GroupMessage) messagelistitems.get(i);
            if (message == null)
            {
                continue;
            }
            final long ts = GroupMessageLayoutHelper.effectiveSortTimestampMs(message);
            final long delta = Math.abs(ts - replyMeta.sortTimestampMs);
            if (replyMeta.localMessageId > 0L && message.id == replyMeta.localMessageId
                    && (!hasTs || delta <= 5000L))
            {
                return i;
            }
            if (!hasTs || delta > 5000L)
            {
                continue;
            }
            if (replyMeta.senderPubkeyTail != null && !replyMeta.senderPubkeyTail.isEmpty()
                    && !MessageReplyHelper.pubkeyTail(message.tox_group_peer_pubkey).equals(replyMeta.senderPubkeyTail))
            {
                continue;
            }
            if (delta < bestDelta)
            {
                bestDelta = delta;
                bestIndex = i;
            }
        }
        return bestIndex;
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
