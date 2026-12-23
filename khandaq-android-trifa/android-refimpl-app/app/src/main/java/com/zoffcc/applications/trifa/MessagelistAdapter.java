/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2017 Zoff <zoff@zoff.cc>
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
import com.zoffcc.applications.sorm.Message;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import androidx.annotation.Nullable;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperGeneric.only_date_time_format;
import static com.zoffcc.applications.trifa.MainActivity.PREF__compact_chatlist;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_PAGING_SHOW_NEWER_HASH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.MESSAGE_PAGING_SHOW_OLDER_HASH;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_CANCEL;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_PAUSE;

/*
 *
 * HINT: in this class we decide what type of message/filetransfer view is actually shown
 *
 */
public class MessagelistAdapter extends RecyclerView.Adapter implements FastScroller.SectionIndexer,
        ChatDateSeparatorHelper.DateHeaderSource
{
    private static final String TAG = "trifa.MessagelistAdptr";

    private final List<com.zoffcc.applications.sorm.Message> messagelistitems;
    private Context context;
    /** KHANDAQ (owner task 4): the media albums of these rows (MediaAlbumUi). */
    final MediaAlbumUi.Index album_index;
    /** KHANDAQ (15.12.2026, inbox #171): the lines of the forwarded files of these rows (ForwardLineUi). */
    final ForwardLineUi.Index line_index;
    /** KHANDAQ (01.12.2026, inbox #102): the rows of the message whose menu is up (AirMessagePopup). */
    final AirMenuHighlightUi.Rows menu_highlight;
    /**
     * KHANDAQ (search highlight, 29.11): the chat's search query the rows on show were drawn with. Each row marks its
     * match of the query as it binds (MessageListFragment.search_messages_text); null while no query is on.
     */
    @Nullable
    private String drawn_query = marked_query(MessageListFragment.search_messages_text);
    /**
     * KHANDAQ (inbox #67, 04.12.2026): the count of adds (add_item), and the rows they gave the list lately, as in a
     * group (GroupMessagelistAdapter, inbox #68). A load of the log read off the UI thread replaces what the list shows
     * (add_list_clear(List, long)), and a row the list was given after the load began to read may be missing from what
     * it read: a message we sent while the chat read its log on coming back, or as the person came online or went
     * away. The log took the row away from the list until the next load, and the chat showed nothing of the send.
     */
    private final java.util.concurrent.atomic.AtomicLong adds = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.ArrayDeque<AddedRow> added_rows = new java.util.ArrayDeque<>();
    /** Far more adds than come while a log is read; the oldest is forgotten past it. */
    private static final int ADDED_ROWS_KEPT = 256;

    /** KHANDAQ (inbox #67): a row add_item gave the list, and the count of adds that it made. */
    private static final class AddedRow
    {
        final Message row;
        final long count;

        AddedRow(final Message row, final long count)
        {
            this.row = row;
            this.count = count;
        }
    }

    long getSectionText_message_object_ts = -1L;
    long getSectionText_message_object_ts2 = -1L;
    String getSectionText_message_object_ts_string = " ";
    String getSectionText_message_object_ts_string2 = " ";


    public MessagelistAdapter(Context context, List<com.zoffcc.applications.sorm.Message> items)
    {
        Log.i(TAG, "MessagelistAdapter");

        this.messagelistitems = items;
        this.context = context;
        this.album_index = new MediaAlbumUi.Index(this, items, false);
        this.line_index = new ForwardLineUi.Index(this, items, false);
        this.menu_highlight = new AirMenuHighlightUi.Rows(this, items);
    }

    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType)
    {
        // Log.i(TAG, "MessageListHolder");

        View view = null;

        switch (viewType)
        {
            case Message_model.PAGING_NEWER:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_paging_newer, parent,
                                                                        false);
                return new MessageListHolder_paging(view, this.context);
            case Message_model.PAGING_OLDER:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_paging_older, parent,
                                                                        false);
                return new MessageListHolder_paging(view, this.context);
            case Message_model.TEXT_INCOMING_NOT_READ:
                // KHANDAQ (redesign, stage 2): every text of the conversation is an entry of the transcript,
                // compact list or not (the entry is already as dense as the compact bubble was).
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
                return new MessageListHolder_text_incoming_not_read(view, this.context);
            case Message_model.TEXT_INCOMING_HAVE_READ:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_entry_read, parent,
                                                                        false);
                // return new MessageListHolder_text_incoming_read___unused___(view, this.context);
                return new MessageListHolder_error(view, this.context);

            case Message_model.TEXT_OUTGOING_NOT_READ:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
                return new MessageListHolder_text_outgoing_not_read(view, this.context);
            case Message_model.TEXT_OUTGOING_HAVE_READ:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.air_entry_text, parent, false);
                return new MessageListHolder_text_outgoing_read(view, this.context);

            case Message_model.FILE_INCOMING_STATE_CANCEL:
                if (PREF__compact_chatlist)
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_incoming_compact,
                                                                            parent, false);
                }
                else
                {
                    view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_incoming, parent,
                                                                            false);
                }
                return new MessageListHolder_file_incoming_state_cancel(view, this.context);
            case Message_model.FILE_INCOMING_STATE_PAUSE_HAS_ACCEPTED:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_incoming, parent,
                                                                        false);
                return new MessageListHolder_file_incoming_state_pause_has_accepted(view, this.context);
            case Message_model.FILE_INCOMING_STATE_PAUSE_NOT_YET_ACCEPTED:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_incoming, parent,
                                                                        false);
                return new MessageListHolder_file_incoming_state_pause_not_yet_accepted(view, this.context);
            case Message_model.FILE_INCOMING_STATE_RESUME:
                view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_ft_incoming, parent,
                                                                        false);
                return new MessageListHolder_file_incoming_state_resume(view, this.context);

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
                return new MessageListHolder_file_outgoing_state_cancel(view, this.context);
            case Message_model.FILE_OUTGOING_STATE_PAUSE_HAS_ACCEPTED:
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
                return new MessageListHolder_file_outgoing_state_pause_has_accepted(view, this.context);
            case Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_ACCEPTED:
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
                return new MessageListHolder_file_outgoing_state_pause_not_yet_accepted(view, this.context);
            case Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_STARTED:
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
                return new MessageListHolder_file_outgoing_state_pause_not_yet_started(view, this.context);
            case Message_model.FILE_OUTGOING_STATE_RESUME:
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
                return new MessageListHolder_file_outgoing_state_resume(view, this.context);
        }

        view = LayoutInflater.from(parent.getContext()).inflate(R.layout.message_list_error, parent, false);
        return new MessageListHolder_error(view, this.context);
    }

    @Override
    public int getItemViewType(int position)
    {
        Message my_msg = (Message) this.messagelistitems.get(position);

        if (my_msg.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
        {
            // FILE -------------
            if (my_msg.direction == 0)
            {
                // incoming file -----------
                // KHANDAQ (QA live, F3): a file that is here is drawn as one also when a late retry left it in
                // RESUME (HelperFiletransfer.retry_incoming_filetransfer, now fixed); only this holder offers
                // "Save to phone".
                if ((my_msg.state == TOX_FILE_CONTROL_CANCEL.value)
                    || HelperFiletransfer.incoming_file_is_here(my_msg.state, my_msg.filedb_id, my_msg.filetransfer_id))
                {
                    // ------- STATE: CANCEL -------------
                    return Message_model.FILE_INCOMING_STATE_CANCEL;
                    // ------- STATE: CANCEL -------------
                }
                else if (my_msg.state == TOX_FILE_CONTROL_PAUSE.value)
                {
                    // ------- STATE: PAUSE -------------
                    if (my_msg.ft_accepted == false)
                    {
                        // not yet accepted
                        return Message_model.FILE_INCOMING_STATE_PAUSE_NOT_YET_ACCEPTED;
                        // not yet accepted
                    }
                    else
                    {
                        // has accepted
                        return Message_model.FILE_INCOMING_STATE_PAUSE_HAS_ACCEPTED;
                        // has accepted
                    }
                    // ------- STATE: PAUSE -------------
                }
                else
                {
                    // ------- STATE: RESUME -------------
                    return Message_model.FILE_INCOMING_STATE_RESUME;
                    // ------- STATE: RESUME -------------
                }
            }
            else
            {
                // outgoing file -----------
                if (my_msg.state == TOX_FILE_CONTROL_CANCEL.value)
                {
                    // ------- STATE: CANCEL -------------
                    return Message_model.FILE_OUTGOING_STATE_CANCEL;
                    // ------- STATE: CANCEL -------------
                }
                else if (my_msg.state == TOX_FILE_CONTROL_PAUSE.value)
                {
                    // ------- STATE: PAUSE -------------
                    if (my_msg.ft_accepted == false)
                    {
                        if (my_msg.ft_outgoing_started == false)
                        {
                            return Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_STARTED;
                        }
                        else
                        {
                            // not yet accepted
                            return Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_ACCEPTED;
                            // not yet accepted
                        }
                    }
                    else
                    {
                        // has accepted
                        return Message_model.FILE_OUTGOING_STATE_PAUSE_HAS_ACCEPTED;
                        // has accepted
                    }
                    // ------- STATE: PAUSE -------------
                }
                else
                {
                    // ------- STATE: RESUME -------------
                    return Message_model.FILE_OUTGOING_STATE_RESUME;
                    // ------- STATE: RESUME -------------
                }
            }
            // FILE -------------
        }
        else
        {
            // TEXT -------------
            if (TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(my_msg.tox_friendpubkey)
                    && (MESSAGE_PAGING_SHOW_OLDER_HASH.equals(my_msg.msg_idv3_hash)
                        || MESSAGE_PAGING_SHOW_NEWER_HASH.equals(my_msg.msg_idv3_hash)))
            {
                if (MESSAGE_PAGING_SHOW_OLDER_HASH.equals(my_msg.msg_idv3_hash))
                {
                    return Message_model.PAGING_OLDER;
                }
                else
                {
                    return Message_model.PAGING_NEWER;
                }
            }
            else if (my_msg.direction == 0)
            {
                // msg to me
                if (my_msg.read)
                {
                    // has read
                    return Message_model.TEXT_INCOMING_HAVE_READ;
                }
                else
                {
                    // not yet read
                    return Message_model.TEXT_INCOMING_NOT_READ;
                }
                // msg to me
            }
            else
            {
                // msg from me
                if (my_msg.read)
                {
                    // has read
                    return Message_model.TEXT_OUTGOING_HAVE_READ;
                }
                else
                {
                    // not yet read
                    return Message_model.TEXT_OUTGOING_NOT_READ;
                }
                // msg from me
            }
            // TEXT -------------
        }

        // return Message_model.ERROR_UNKNOWN;
    }

    @Override
    public void onViewDetachedFromWindow(RecyclerView.ViewHolder holder)
    {
        try
        {
            ((MessageListHolder_file_outgoing_state_cancel) holder).DetachedFromWindow(false);
        }
        catch(Exception e)
        {
        }

        try
        {
            ((MessageListHolder_file_incoming_state_cancel) holder).DetachedFromWindow(false);
        }
        catch(Exception e1)
        {
        }

        /*
        try
        {
            ((MessageListHolder_file_incoming_state_cancel) holder).DetachedFromWindow();
        }
        catch (Exception e)
        {
        }
        */
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onBindViewHolder(RecyclerView.ViewHolder holder, int position)
    {
        // Log.i(TAG, "onBindViewHolder:position=" + position);

        try
        {
            Message m2 = (Message) this.messagelistitems.get(position);
            MediaAlbumUi.beforeBind(holder.itemView);

            switch (getItemViewType(position))
            {
                case Message_model.PAGING_NEWER:
                    ((MessageListHolder_paging) holder).bindMessageList(m2);
                    break;
                case Message_model.PAGING_OLDER:
                    ((MessageListHolder_paging) holder).bindMessageList(m2);
                    break;
                case Message_model.TEXT_INCOMING_NOT_READ:
                    ((MessageListHolder_text_incoming_not_read) holder).bindMessageList(m2);
                    break;
                case Message_model.TEXT_INCOMING_HAVE_READ:
                    //((MessageListHolder_text_incoming_read___unused___) holder).bindMessageList(m2);
                    break;
                case Message_model.TEXT_OUTGOING_NOT_READ:
                    ((MessageListHolder_text_outgoing_not_read) holder).bindMessageList(m2);
                    break;
                case Message_model.TEXT_OUTGOING_HAVE_READ:
                    ((MessageListHolder_text_outgoing_read) holder).bindMessageList(m2);
                    break;

                case Message_model.FILE_INCOMING_STATE_CANCEL:
                    ((MessageListHolder_file_incoming_state_cancel) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_INCOMING_STATE_PAUSE_HAS_ACCEPTED:
                    ((MessageListHolder_file_incoming_state_pause_has_accepted) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_INCOMING_STATE_PAUSE_NOT_YET_ACCEPTED:
                    ((MessageListHolder_file_incoming_state_pause_not_yet_accepted) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_INCOMING_STATE_RESUME:
                    ((MessageListHolder_file_incoming_state_resume) holder).bindMessageList(m2);
                    break;

                case Message_model.FILE_OUTGOING_STATE_CANCEL:
                    ((MessageListHolder_file_outgoing_state_cancel) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_OUTGOING_STATE_PAUSE_HAS_ACCEPTED:
                    ((MessageListHolder_file_outgoing_state_pause_has_accepted) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_ACCEPTED:
                    ((MessageListHolder_file_outgoing_state_pause_not_yet_accepted) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_OUTGOING_STATE_PAUSE_NOT_YET_STARTED:
                    ((MessageListHolder_file_outgoing_state_pause_not_yet_started) holder).bindMessageList(m2);
                    break;
                case Message_model.FILE_OUTGOING_STATE_RESUME:
                    ((MessageListHolder_file_outgoing_state_resume) holder).bindMessageList(m2);
                    break;

                default:
                    ((MessageListHolder_error) holder).bindMessageList(null);
                    break;
            }

            // KHANDAQ: Telegram-style captions — merge an adjacent TEXT into its media bubble.
            ChatCaptionHelper.apply_caption_state(context, this.messagelistitems, position, holder, album_index);
            // KHANDAQ (redesign, stage 3b): a file, a photo or a voice note is a message as any other.
            AirFileEntry.bindDirect(holder.itemView, m2, line_index);
            // KHANDAQ (owner task 4): the anchor of a media album draws it; its other rows collapse.
            MediaAlbumUi.afterBind(context, album_index, position, holder);
            // KHANDAQ (15.12.2026, inbox #171): the line of a forwarded file collapses; its file draws it.
            ForwardLineUi.afterBind(line_index, position, holder);
            // KHANDAQ (01.12.2026, #102): its place in its run, and whether it is chosen.
            AirBubbles.boundDirect(this, holder.itemView, m2, position);
        }
        catch (Exception e)
        {
            // Log.i(TAG, "onBindViewHolder:EE1:" + e.getMessage());
            e.printStackTrace();
            try
            {
                ((MessageListHolder_error) holder).bindMessageList(null);
            }
            catch (Exception e22)
            {
                e22.printStackTrace();
                Log.i(TAG, "onBindViewHolder:EE22:" + e.getMessage());
            }
        }
        // KHANDAQ (01.12.2026, inbox #102): last, once the row says which message its bubble is.
        menu_highlight.bound(holder, position);
    }

    @Override
    public int getItemCount()
    {
        if (this.messagelistitems != null)
        {
            // Log.i(TAG, "getItemCount:" + this.messagelistitems.size());
            return this.messagelistitems.size();
        }
        else
        {
            return 0;
        }
    }

    // KHANDAQ (#209): position -> Message for the swipe-to-reply ItemTouchHelper.
    public com.zoffcc.applications.sorm.Message getMessageAtPosition(int position)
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

    /**
     * KHANDAQ (inbox #67): the count of adds so far. A load of the log notes it before it reads, and gives it to
     * add_list_clear(List, long) with what it read.
     */
    long adds_so_far()
    {
        return adds.get();
    }

    /** KHANDAQ (task 48): the log holds a row of each id of {@code ids}, looked for from its end (DirectLogCheck). */
    boolean holds_all(final java.util.Set<Long> ids)
    {
        final java.util.Set<Long> left = new java.util.HashSet<>(ids);
        for (int i = messagelistitems.size() - 1; (i >= 0) && !left.isEmpty(); i--)
        {
            final com.zoffcc.applications.sorm.Message m = messagelistitems.get(i);
            if (m != null)
            {
                left.remove(m.id);
            }
        }
        return left.isEmpty();
    }

    /**
     * KHANDAQ (inbox #67, 04.12.2026): add_list_clear of a log read after adds_so_far() gave readAfter. A row the list
     * was given since, and still shows, stays where the log does not hold it: it may have been written after the read
     * began. It stands at its time, as the log orders its rows. A row given before is in the log, or was deleted, or is
     * left out by what the log is (a search); a text that waits for the person while they are away goes to the tray.
     */
    public void add_list_clear(final List<com.zoffcc.applications.sorm.Message> new_items, final long readAfter)
    {
        add_list_clear(new_items, readAfter, null);
    }

    /**
     * KHANDAQ (inbox #67): add_list_clear(List, long) of a log read under a search or the list of files. A row given
     * while it was read stays only where readHolds says the read would hold it, as the rows the load read: a message
     * sent meanwhile showed among what a search found, whatever its words. Null holds every row.
     */
    public void add_list_clear(final List<com.zoffcc.applications.sorm.Message> new_items, final long readAfter,
                               @Nullable final java.util.function.Predicate<Message> readHolds)
    {
        List<com.zoffcc.applications.sorm.Message> shown = new_items;
        try
        {
            for (final AddedRow added : added_rows)
            {
                if (added.count <= readAfter)
                {
                    continue;
                }
                // As the list has it now: changed since (update_item), or gone (remove_item).
                final Message now = same_message_in(this.messagelistitems, added.row);
                if ((now == null) || (same_message_in(shown, now) != null) || AirTranscript.isTrayRow(now)
                    || ((readHolds != null) && !readHolds.test(now)))
                {
                    continue;
                }
                if (shown == new_items)
                {
                    shown = new java.util.ArrayList<>(new_items);
                }
                shown.add(sorted_insert_index(shown, now), now);
            }
            // Every load to come reads after this one did.
            while (!added_rows.isEmpty() && (added_rows.peekFirst().count <= readAfter))
            {
                added_rows.pollFirst();
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "add_list_clear:kept:EE:" + e.getMessage());
        }
        add_list_clear(shown);
    }

    /**
     * KHANDAQ (inbox #67): where row stands in rows ordered as the log reads them: by the time it was sent, a person's
     * text that came live by the time it came (DirectTextPlace, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3).
     */
    static int sorted_insert_index(final List<com.zoffcc.applications.sorm.Message> rows, final Message row)
    {
        int at = rows.size();
        while ((at > 0) && sent_after(rows.get(at - 1), row))
        {
            at--;
        }
        return at;
    }

    private static boolean sent_after(final Message one, final Message other)
    {
        return DirectTextPlace.LOG_ORDER.compare(one, other) > 0;
    }

    public void add_list_clear(List<com.zoffcc.applications.sorm.Message> new_items)
    {
        // Log.i(TAG, "add_list_clear:" + new_items);

        try
        {
            // KHANDAQ (QA 20.12.2026, after #1905): a row of the log read before its copy ended was still preparing at
            // the reserved place; it takes what the end wrote (OutgoingFilePreparation.SettledRows).
            OutgoingFilePreparation.SETTLED.settleAll(new_items);
            // KHANDAQ: skip the full rebuild when nothing visible changed — a blind
            // notifyDataSetChanged() blanks every media thumbnail (Glide reload) and makes the
            // whole chat blink on each onResume / delayed refresh.
            // KHANDAQ (search highlight, 29.11): a new query is a visible change too, even when it finds the same
            // messages ("bet", then "beta"): the rows mark their match as they bind, so a skipped rebuild left the
            // earlier query marked, and a search closed after it had found every message left its marks on.
            final String query = marked_query(MessageListFragment.search_messages_text);
            if (same_rendered_state(this.messagelistitems, new_items) && java.util.Objects.equals(query, drawn_query))
            {
                return;
            }
            // Log.i(TAG, "add_list_clear:001:new_items=" + new_items);
            this.messagelistitems.clear();
            this.messagelistitems.addAll(new_items);
            this.notifyDataSetChanged();
            drawn_query = query;
            // Log.i(TAG, "add_list_clear:002");
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "add_list_clear:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (search highlight, 29.11): the query the rows mark, null for none. The rows mark nothing for an empty
     * query, so "" and null draw the same rows.
     */
    @Nullable
    static String marked_query(@Nullable final String query)
    {
        return ((query == null) || query.isEmpty()) ? null : query;
    }

    // is_new is deliberately ignored: it is reset in the DB on every resume and never rendered
    // inside a chat row, so including it would defeat the skip on every re-entry.
    private static boolean same_rendered_state(final List<com.zoffcc.applications.sorm.Message> old_items,
                                               final List<com.zoffcc.applications.sorm.Message> new_items)
    {
        if (old_items == null || new_items == null || old_items.size() != new_items.size())
        {
            return false;
        }

        for (int i = 0; i < old_items.size(); i++)
        {
            final com.zoffcc.applications.sorm.Message a = old_items.get(i);
            final com.zoffcc.applications.sorm.Message b = new_items.get(i);
            if (a == null || b == null)
            {
                return false;
            }
            if (a.id != b.id || a.message_id != b.message_id || a.direction != b.direction ||
                a.TOX_MESSAGE_TYPE != b.TOX_MESSAGE_TYPE || a.TRIFA_MESSAGE_TYPE != b.TRIFA_MESSAGE_TYPE ||
                a.state != b.state || a.ft_accepted != b.ft_accepted ||
                a.ft_outgoing_started != b.ft_outgoing_started || a.filedb_id != b.filedb_id ||
                a.ft_outgoing_preparing != b.ft_outgoing_preparing ||
                a.ft_cancelled_there != b.ft_cancelled_there ||
                a.filetransfer_id != b.filetransfer_id || a.sent_timestamp != b.sent_timestamp ||
                a.rcvd_timestamp != b.rcvd_timestamp || a.read != b.read || a.edited != b.edited ||
                a.msg_at_relay != b.msg_at_relay || a.sent_push != b.sent_push ||
                a.filetransfer_kind != b.filetransfer_kind || a.resend_count != b.resend_count ||
                !java.util.Objects.equals(a.text, b.text) ||
                !java.util.Objects.equals(a.filename_fullpath, b.filename_fullpath) ||
                !java.util.Objects.equals(a.reactions, b.reactions) ||
                !java.util.Objects.equals(a.reply_header, b.reply_header))
            {
                return false;
            }
        }

        return true;
    }

    private boolean isDuplicateMessage(final Message candidate)
    {
        return same_message_in(messagelistitems, candidate) != null;
    }

    /**
     * The row of items that is candidate: the same row (its id or its transfer), or the same message of the same person
     * (its msgV2 or msgV3 hash); null when none is.
     */
    @Nullable
    static Message same_message_in(final List<Message> items, final Message candidate)
    {
        if (candidate == null || items == null)
        {
            return null;
        }

        for (int i = 0; i < items.size(); i++)
        {
            final Message existing = items.get(i);
            if (candidate.id > 0 && existing.id == candidate.id)
            {
                return existing;
            }

            if (candidate.filetransfer_id > 0 && existing.filetransfer_id == candidate.filetransfer_id)
            {
                return existing;
            }

            if (candidate.msg_id_hash != null && !candidate.msg_id_hash.isEmpty()
                    && candidate.msg_id_hash.equalsIgnoreCase(existing.msg_id_hash)
                    && candidate.tox_friendpubkey != null
                    && candidate.tox_friendpubkey.equalsIgnoreCase(existing.tox_friendpubkey))
            {
                return existing;
            }

            // KHANDAQ (dup fix): also dedupe by the msgV3 hash. The old check only used msg_id_hash (the
            // msgV2 field, empty for msgV3), so resend/reconnect bursts of the SAME msgV3 message — which
            // race the DB-level dedup — rendered as "the same message 5 times in a row". Same hash + same
            // peer + same direction == the same message.
            if (candidate.msg_idv3_hash != null && !candidate.msg_idv3_hash.isEmpty()
                    && candidate.msg_idv3_hash.equalsIgnoreCase(existing.msg_idv3_hash)
                    && candidate.tox_friendpubkey != null
                    && candidate.tox_friendpubkey.equalsIgnoreCase(existing.tox_friendpubkey)
                    && candidate.direction == existing.direction)
            {
                return existing;
            }
        }

        return null;
    }

    // KHANDAQ (#181): payload marker for byte-counter-only transfer updates (no full rebind)
    static final Object PAYLOAD_TRANSFER_PROGRESS = new Object();
    // KHANDAQ (user video 17.08): payload marker for selection-highlight-only updates.
    static final Object PAYLOAD_SELECTION = new Object();
    // KHANDAQ (QA 02.10): payload marker for re-applying only the media-caption merge of a row
    // (ChatCaptionHelper) after its NEIGHBOUR changed — touches no ImageView, so no Glide reload.
    static final Object PAYLOAD_CAPTION = new Object();
    // KHANDAQ (redesign, stage 2): the person came online or went away, or their name changed: an entry
    // of the transcript redraws its author and mark (AirTranscript.refreshState), never its text.
    static final Object PAYLOAD_AIR = new Object();

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
                                 @NonNull java.util.List payloads)
    {
        // Each payload this adapter emits refreshes one self-contained part of a row: byte counters
        // (#181), the selection highlight (user video 17.08) or the media-caption merge (QA 02.10).
        // Any mix of them is applied piece by piece — a neighbour's caption refresh landing in the same
        // frame as a progress tick used to fall through to the full bind and blink the preview (#172).
        // Only an unknown payload, or none, takes the full bind.
        boolean progress = false;
        boolean caption = false;
        boolean air = false;
        boolean partial = !payloads.isEmpty();
        for (Object p : payloads)
        {
            if (p == PAYLOAD_TRANSFER_PROGRESS)
            {
                progress = true;
            }
            else if (p == PAYLOAD_CAPTION)
            {
                caption = true;
            }
            else if (p == PAYLOAD_AIR)
            {
                air = true;
            }
            else if (p != PAYLOAD_SELECTION && p != MediaAlbumUi.PAYLOAD_ALBUM)
            {
                partial = false;
                break;
            }
        }

        if (partial)
        {
            try
            {
                final Message m = (Message) this.messagelistitems.get(position);
                if (progress)
                {
                    ChatTransferProgressHelper.applyDirect(context, holder.itemView, m, m.direction == 1);
                }
                if (caption)
                {
                    ChatCaptionHelper.apply_caption_state(context, this.messagelistitems, position, holder,
                                                          album_index);
                }
                // A neighbour that changed or went can start or end a run of one author, and a day.
                if ((air || caption) && AirTranscript.isEntry(holder.itemView))
                {
                    AirTranscript.refreshState(holder.itemView, m);
                    if (caption)
                    {
                        ChatDateSeparatorHelper.bindInlineDateHeader(holder.itemView, position, this);
                    }
                }
                // A file: its words and its mark follow its neighbours too.
                if ((air || caption) && AirFileEntry.isEntry(holder.itemView))
                {
                    AirFileEntry.bindDirect(holder.itemView, m, line_index);
                }
                MediaAlbumUi.afterBind(context, album_index, position, holder);
                ForwardLineUi.afterBind(line_index, position, holder);
                // Its place in its run and whether it is chosen (the selection payload asks for nothing else):
                // deliberately nothing that would make Glide look at an ImageView again.
                AirBubbles.boundDirect(this, holder.itemView, m, position);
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
            final com.zoffcc.applications.sorm.Message row = this.messagelistitems.get(i);
            final String head = (row == null) ? null : replyHead(row);
            if ((head != null) && head.startsWith(MessageReplyHelper.HEADER_PREFIX))
            {
                this.notifyItemChanged(i);
            }
        }
    }

    /**
     * KHANDAQ (inbox #115): the replies whose heads are dated near the row that changed draw their quotes again: it may
     * be the one they quote, and whose message that is (ReplyHeads) may be known now.
     */
    private void notify_replies_near(final Message changed)
    {
        for (int i = 0; i < this.messagelistitems.size(); i++)
        {
            final Message row = this.messagelistitems.get(i);
            final long headMs = (row == null) ? 0L : MessageReplyHelper.headTimeMs(replyHead(row));
            if ((headMs > 0L) && isNear(changed, headMs))
            {
                this.notifyItemChanged(i);
            }
        }
    }

    /** What the head of a reply opens, when the row is one. */
    @Nullable
    private static String replyHead(final Message row)
    {
        return (row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) ? row.reply_header : row.text;
    }

    /**
     * KHANDAQ (QA 02.10): a FILE row and the TEXT right after it can render as ONE bubble (the text
     * becomes the media caption, see ChatCaptionHelper), so each of the two rows depends on the other.
     * Whenever a row changes or disappears, its neighbours re-apply just that merge. Before this only
     * a FILE state flip refreshed the row below it: a delivery receipt on a text, an edit of it, or
     * deleting either row left the other one rendered against the old state (the same text shown
     * twice, or a caption that vanished until the chat was reopened).
     */
    private void notify_caption_state(final int pos)
    {
        if ((pos >= 0) && (pos < this.messagelistitems.size()))
        {
            this.notifyItemChanged(pos, PAYLOAD_CAPTION);
        }
    }

    public void add_item(Message new_item)
    {
        // Log.i(TAG, "add_item:" + new_item + ":" + this.messagelistitems.size());

        try
        {
            if (new_item != null && isDuplicateMessage(new_item))
            {
                return;
            }
            // KHANDAQ (QA 20.12.2026, after #1905): a row read before its copy ended, handed over after it
            // (add_single_message_from_messge_id), takes what the end wrote.
            OutgoingFilePreparation.SETTLED.settle(new_item);

            this.messagelistitems.add(new_item);
            // KHANDAQ (inbox #67): a load reading the log now may not hold it (add_list_clear(List, long)).
            added_rows.addLast(new AddedRow(new_item, adds.incrementAndGet()));
            if (added_rows.size() > ADDED_ROWS_KEPT)
            {
                added_rows.pollFirst();
            }
            // TODO: use "notifyItemInserted" !!
            this.notifyDataSetChanged();
            // Log.i(TAG, "add_item:002:" + this.messagelistitems.size());
        }
        catch (Exception e)
        {
            e.printStackTrace();
            Log.i(TAG, "add_item:EE:" + e.getMessage());
        }
    }

    //    public void clear_items()
    //    {
    //        this.messagelistitems.clear();
    //        this.notifyDataSetChanged();
    //    }

    synchronized public void redraw_all_items()
    {
        this.notifyDataSetChanged();
    }

    /**
     * KHANDAQ (user video 17.08): repaint ONLY the selection highlight.
     *
     * Cancelling multi-select used to call redraw_all_items(), i.e. notifyDataSetChanged(). This
     * adapter has no stable ids, so that marks every bound holder invalid, RecyclerView cannot match
     * them by position any more and hands them back out of the recycled pool in a different order.
     * Each photo row then gets a holder whose ImageView carries ANOTHER message's signature tag, the
     * mismatch triggers GlideApp.clear() + the loading spinner, and the thumbnail is decoded from
     * disk again (that path deliberately runs with DiskCacheStrategy.NONE and skipMemoryCache(true)).
     * Result: cancel a selection, watch every visible photo blink and reload — exactly what the user
     * recorded.
     *
     * A payload update keeps each holder where it is, so nothing rebinds and no image is touched.
     */
    synchronized public void redraw_selection_only()
    {
        this.notifyItemRangeChanged(0, getItemCount(), PAYLOAD_SELECTION);
    }

    /** KHANDAQ (0.2.56): the byte counters of one row drawn again, nothing else (a copy for sending that runs). */
    synchronized public void redraw_progress_only(final long messageId)
    {
        for (int pos = 0; pos < this.messagelistitems.size(); pos++)
        {
            final Message m = this.messagelistitems.get(pos);
            if ((m != null) && (m.id == messageId))
            {
                this.notifyItemChanged(pos, PAYLOAD_TRANSFER_PROGRESS);
                return;
            }
        }
    }

    /**
     * KHANDAQ (ANR, 17.12.2026): one row drawn again whole, its holder bound anew, and the captions of its neighbours,
     * which merge by its state: what the row of a file offers changed with its facts (FileRowFacts).
     */
    synchronized public void redraw_row(final long messageId)
    {
        for (int pos = 0; pos < this.messagelistitems.size(); pos++)
        {
            final Message m = this.messagelistitems.get(pos);
            if ((m != null) && (m.id == messageId))
            {
                this.notifyItemChanged(pos);
                notify_caption_state(pos - 1);
                notify_caption_state(pos + 1);
                return;
            }
        }
    }

    synchronized public boolean update_item(final Message new_item)
    {
        // Log.i(TAG, "update_item:" + new_item);

        boolean found_item = false;

        try
        {
            // KHANDAQ (QA 20.12.2026): as add_item, a row read before its copy ended.
            OutgoingFilePreparation.SETTLED.settle(new_item);
            Iterator it = this.messagelistitems.iterator();
            while (it.hasNext())
            {
                Message m2 = (Message) it.next();

                if (m2.id == new_item.id)
                {
                    found_item = true;
                    int pos = this.messagelistitems.indexOf(m2);
                    // Log.i(TAG, "update_item:003:" + pos);
                    final Message old_item = m2;
                    this.messagelistitems.set(pos, new_item);
                    // KHANDAQ (#181): a mid-transfer tick changes only the byte counters — a full
                    // rebind resets the holder's spinner/Glide load every time and the bubble
                    // blinks through the whole transfer. Ship such updates as a PROGRESS payload
                    // (bound via ChatTransferProgressHelper.applyDirect, no preview reload).
                    // KHANDAQ (release 0.2.40): same aliasing defect as the group adapter, found by
                    // QA on a real phone there and identical here. HelperMessageReaction does
                    // `m.reactions = newJson` on the adapter's OWN object and hands it straight back,
                    // so old_item and new_item are one object and every comparison below — including
                    // the reactions guard written to force a rebind — is trivially true. The chip on
                    // a media row then never re-renders, while the database is perfectly correct.
                    // The progress path re-reads the row from ORM, so it passes a distinct object and
                    // keeps its progress-only payload and the #172 anti-flicker behaviour.
                    final boolean aliased = (old_item == new_item);
                    final boolean progressOnly =
                            !aliased
                            && old_item.TRIFA_MESSAGE_TYPE == TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value
                            && old_item.TRIFA_MESSAGE_TYPE == new_item.TRIFA_MESSAGE_TYPE
                            && old_item.state == new_item.state
                            && old_item.filedb_id == new_item.filedb_id
                            && old_item.filetransfer_id == new_item.filetransfer_id
                            // KHANDAQ (0.2.56): a copy that became complete brings its preview: a full bind.
                            && old_item.ft_outgoing_preparing == new_item.ft_outgoing_preparing
                            // KHANDAQ (inbox #36): a cancel of theirs changes what the entry says: a full bind.
                            && old_item.ft_cancelled_there == new_item.ft_cancelled_there
                            && ((old_item.filename_fullpath == null) == (new_item.filename_fullpath == null))
                            // KHANDAQ: a reaction change must force a FULL rebind (chip row + selection
                            // state), otherwise a reaction on a media/voice row only shows up after
                            // re-entering the chat (progress payload skips bind_reactions_row).
                            && java.util.Objects.equals(old_item.reactions, new_item.reactions)
                            // KHANDAQ (owner, 28.11): the reply of a file arrived: the quote is drawn by a full bind.
                            && java.util.Objects.equals(old_item.reply_header, new_item.reply_header);
                    if (progressOnly)
                    {
                        this.notifyItemChanged(pos, PAYLOAD_TRANSFER_PROGRESS);
                    }
                    else
                    {
                        this.notifyItemChanged(pos);
                    }
                    // KHANDAQ (captions): a change to this row can merge/unmerge it with a neighbour
                    // (a finished download turns the NEXT text into a caption, a receipt or an edit on
                    // a text changes the media row ABOVE it). A progress tick changes neither state nor
                    // filedb_id, so it skips this and the neighbours stay untouched (#172 flicker).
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
            Log.i(TAG, "update_item:EE:" + e.getMessage());
        }

        return found_item;
    }

    synchronized public void remove_item(final Message del_item)
    {
        try
        {
            Iterator it = this.messagelistitems.iterator();
            while (it.hasNext())
            {
                Message m2 = (Message) it.next();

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
            Log.i(TAG, "update_item:EE:" + e.getMessage());
        }
    }

    @Override
    public CharSequence getSectionText(int position)
    {
        // set fastscroller bluble text
        try
        {
            Message getSectionText_message_object = (Message) messagelistitems.get(position);

            if (getSectionText_message_object.direction == 0)
            {
                // incoming msg
                if (getSectionText_message_object.rcvd_timestamp == getSectionText_message_object_ts)
                {
                    return getSectionText_message_object_ts_string;
                }
                else
                {
                    getSectionText_message_object_ts = getSectionText_message_object.rcvd_timestamp;
                    getSectionText_message_object_ts_string =
                            "  " + only_date_time_format(getSectionText_message_object.rcvd_timestamp) + "          ";
                    return getSectionText_message_object_ts_string;
                }
            }
            else
            {
                // outgoing msg
                if (getSectionText_message_object.sent_timestamp == getSectionText_message_object_ts)
                {
                    return getSectionText_message_object_ts_string;
                }
                else
                {
                    getSectionText_message_object_ts = getSectionText_message_object.sent_timestamp;
                    getSectionText_message_object_ts_string =
                            "  " + only_date_time_format(getSectionText_message_object.sent_timestamp) + "          ";
                    return getSectionText_message_object_ts_string;
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
            return " ";
        }
    }

    public String getDateHeaderText(int position)
    {
        try
        {
            Message m = (Message) messagelistitems.get(position);
            final long ts = m.direction == 0 ? m.rcvd_timestamp : m.sent_timestamp;
            // KHANDAQ (redesign, stage 2): the day words of the transcript, as on iOS.
            return AirTranscript.dayText(context, ts);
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

        // KHANDAQ (inbox #46): ReplyTargetMatcher finds the message by what the header says of it (KHANDAQ #197: the
        // row id only on the replier's phone). Every row here carries the person's key, so a row's author is the
        // person for what came in and us for what we sent: the tail was compared with the person's key on every row,
        // and the quote over a reply from the other side named no message.
        final String ownTail = MessageReplyHelper.pubkeyTail(MessageReplyHelper.ownPublicKey());
        // KHANDAQ (inbox #109): a photo says the words of the caption under it, and the row that shows the message is
        // the one to go to: the photo of a caption, the anchor of an album.
        final Map<Long, Object> ofAlbums = album_index.captions();
        final List<ReplyTargetMatcher.Row> rows = new java.util.ArrayList<>(messagelistitems.size());
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final Message message = messagelistitems.get(i);
            rows.add(message == null ? null : replyRow(message, ownTail, i, ofAlbums));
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
        // KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): the picture before a caption, or after one the log
        // stood over it.
        final int picture = ChatCaptionHelper.caption_file_position(context, messagelistitems, found, album_index);
        return (picture >= 0) ? picture : album_index.shownAt(found);
    }

    /**
     * KHANDAQ (23.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.4): whether the text at {@code at} is drawn by the photo or
     * the video next to it as its caption, before it or after it (ChatCaptionHelper.caption_position).
     */
    boolean isCaptionAt(final int at)
    {
        return ChatCaptionHelper.is_merged_caption(context, messagelistitems, at, album_index);
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the row that shows the message {@code id}, found by a search (a
     * caption's photo, an album's anchor, as for a quote); -1 when the log does not hold it.
     */
    int shown_position_of_id(final long id)
    {
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final Message m = messagelistitems.get(i);
            if ((m != null) && (m.id == id))
            {
                return shown_at(i);
            }
        }
        return -1;
    }

    /** KHANDAQ (MSG-13): the messages the log holds, the oldest first, as the search looks through them. */
    List<Message> items_snapshot()
    {
        return new java.util.ArrayList<>(messagelistitems);
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the rows on show highlight the query of the search now
     * (MessageListFragment.search_messages_text); drawn again only when it changed.
     */
    void redraw_for_query()
    {
        final String query = marked_query(MessageListFragment.search_messages_text);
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
    private ReplyTargetMatcher.Row replyRow(final Message message, final String ownTail, final int at,
                                            @Nullable final Map<Long, Object> ofAlbums)
    {
        // KHANDAQ (B1): the caption looked up once, for its words and for whether it was edited.
        final Supplier<Message> caption = ReplyTargetMatcher.once(() -> ofAlbums.containsKey(message.id)
                                                      ? (Message) ofAlbums.get(message.id)
                                                      : pictureCaptionRow(message, at));
        return ReplyTargetMatcher.directRow(message, ownTail, () -> {
            final Message shown = caption.get();
            // KHANDAQ (15.12.2026, inbox #171): the words of a line, without its header.
            return (shown == null) ? null : ForwardLineUi.wordsOf(shown.text);
        }, () -> {
            final Message shown = caption.get();
            return (shown != null) && shown.edited;
        });
    }

    /** KHANDAQ (inbox #115): whether the list is of the chat with this person, or of Saved Messages. */
    boolean isOf(@Nullable final String friendPubkey)
    {
        final Message first = getMessageAtPosition(0);
        return (first != null) && (friendPubkey != null) && friendPubkey.equalsIgnoreCase(first.tox_friendpubkey);
    }

    /** KHANDAQ (inbox #115): the messages dated near the time of a head, without the reply it is of (ReplyHeads). */
    List<ReplyHeads.Near> near(final long headMs, final long replyId)
    {
        final String ownTail = MessageReplyHelper.pubkeyTail(MessageReplyHelper.ownPublicKey());
        final List<ReplyHeads.Near> near = new java.util.ArrayList<>();
        Map<Long, Object> ofAlbums = null;
        for (int i = 0; i < messagelistitems.size(); i++)
        {
            final Message message = messagelistitems.get(i);
            if ((message == null) || (message.id == replyId) || !isNear(message, headMs))
            {
                continue;
            }
            if ((ofAlbums == null) && (message.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value))
            {
                ofAlbums = album_index.captions();
            }
            // KHANDAQ (B1): a picture says what it is, its row reading the caption under it.
            near.add(ReplyHeads.Near.withCaptions(message, replyRow(message, ownTail, i, ofAlbums)));
        }
        return near;
    }

    private static boolean isNear(final Message message, final long headMs)
    {
        return ReplyTargetMatcher.distance(message.sent_timestamp, message.rcvd_timestamp, headMs)
               <= ReplyTargetMatcher.SAME_TIME_MS;
    }

    /**
     * KHANDAQ (15.12.2026, inbox #171): the row whose words the photo or the video at {@code at} shows under it: its
     * caption, or the line it was forwarded with (docs/DESIGN-forward-multi.md 5.1); null for none.
     */
    @Nullable
    Message pictureCaptionRow(final Message file, final int at)
    {
        final Message caption = ChatCaptionHelper.caption_row(context, messagelistitems, at, album_index);
        if ((caption != null) || !ForwardLineUi.isPicture(file))
        {
            return caption;
        }
        final Object line = line_index.lineOf(file.id);
        return (line instanceof Message) ? (Message) line : null;
    }

    /** KHANDAQ (15.12.2026, inbox #171): as above, for {@code file} wherever it stands. */
    @Nullable
    Message pictureCaptionOf(final Message file)
    {
        return pictureCaptionRow(file, MediaAlbumUi.positionOf(messagelistitems, file.id));
    }

    /** KHANDAQ (inbox #109): the text the chat shows as the caption of the photo or the video {@code file}, or null. */
    @Nullable
    Message captionOf(final Message file)
    {
        return captionOfRow(file.id);
    }

    /** KHANDAQ (inbox #146): as {@link #captionOf}, for the row {@code fileId}; null for none. */
    @Nullable
    Message captionOfRow(final long fileId)
    {
        return ChatCaptionHelper.caption_row(context, messagelistitems,
                                             MediaAlbumUi.positionOf(messagelistitems, fileId), album_index);
    }

    public static class DateTime_in_out
    {
        long timestamp;
        int direction;
    }

    public MessagelistAdapter.DateTime_in_out getDateTime(int position)
    {
        MessagelistAdapter.DateTime_in_out ret = new MessagelistAdapter.DateTime_in_out();

        try
        {
            // direction: 0 -> msg received, 1 -> msg sent
            Message getSectionText_message_object2 = (Message) messagelistitems.get(position);

            if (getSectionText_message_object2.direction == 0)
            {
                // incoming msg
                ret.direction = 0;
                if (getSectionText_message_object2.msg_version == 1)
                {
                    ret.timestamp = getSectionText_message_object2.sent_timestamp;
                }
                else
                {
                    ret.timestamp = getSectionText_message_object2.rcvd_timestamp;
                }
                return ret;
            }
            else
            {
                // outgoing msg
                ret.direction = 1;
                if (getSectionText_message_object2.msg_version == 1)
                {
                    ret.timestamp = getSectionText_message_object2.sent_timestamp;
                }
                else
                {
                    ret.timestamp = getSectionText_message_object2.sent_timestamp;
                }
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
