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

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.l4digital.fastscroll.FastScroller;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_get_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.do_fade_anim_on_fab;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_showing_messageview;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class MessageListFragment extends Fragment
{
    private static final String TAG = "trifa.MsgListFrgnt";
    List<com.zoffcc.applications.sorm.Message> data_values = null;
    // MessagelistArrayAdapter a = null;
    long current_friendnum = -1;
    com.l4digital.fastscroll.FastScrollRecyclerView listingsView = null;
    MessagelistAdapter adapter = null;
    /** KHANDAQ (X-6): the choices of how words look these entries were drawn with (ChatWordsLook.generation). */
    private int words_look_drawn = ChatWordsLook.generation();
    static boolean is_at_bottom = true;
    static int current_page_offset = -1;
    static int count_messages_full = 0;
    static boolean faded_in = false;
    TextView scrollDateHeader = null;
    // KHANDAQ (wave 1, 30.11.2026): the plate of the pinned message over the log looks again after a burst of changes.
    private final Runnable pinned_refresh = this::refresh_pinned_bar;
    /** KHANDAQ (MSG-13): the search of the chat looks again once a burst of changes of the log settled. */
    private final Runnable search_log_changed = this::search_log_changed;

    /**
     * KHANDAQ (task 16, stage 3, part 2): the key of this chat's own wallpaper, the person's public key; none for Saved
     * messages, which draws the wallpaper of every chat.
     */
    private String wallpaper_key()
    {
        final android.app.Activity host = getActivity();
        return AirWallpapers.personChat(host instanceof MessageListActivity
                                        ? ((MessageListActivity) host).get_friend_pubkey() : null);
    }

    /** Not private only so that a test can open a chat of its own. */
    String query_friend_pubkey()
    {
        if (mla != null)
        {
            final String pk = mla.get_friend_pubkey();
            if ((pk != null) && (pk.length() > 2))
            {
                return pk;
            }
        }
        if (current_friendnum >= 0)
        {
            try
            {
                return tox_friend_get_public_key__wrapper(current_friendnum);
            }
            catch (Exception ignored)
            {
            }
        }
        return null;
    }

    ConversationDateHeader conversationDateHeader = null;
    MessageListActivity mla = null;
    boolean is_data_loaded = false;
    static boolean show_only_files = false;
    /**
     * KHANDAQ (user request 17.08): which KIND of attachment the "files" filter shows.
     *
     * The user asked for attachments to be grouped "into folders: files, audio, voice messages, so the
     * info is easier to use". This is that grouping, done where the filter already lives instead of as
     * a new screen: the chat list already knows how to render a file bubble, play a voice note and open
     * a document, and a second screen would have had to re-implement all three.
     *
     * ATTACH_ALL keeps the old behaviour of the "only files" option exactly, so nothing regresses for
     * anyone who was using it.
     */
    static final int ATTACH_ALL = 0;
    static final int ATTACH_FILES = 1;
    static final int ATTACH_AUDIO = 2;
    static final int ATTACH_VOICE = 3;
    static int attachment_filter_kind = ATTACH_ALL;
    /**
     * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md section 3): the query the rows highlight, the one the messages the
     * search of the chat found were found by (ChatSearchSession, MessageListActivity); null while there is none. The
     * log is never cut down to them.
     */
    static String search_messages_text = null;
    FloatingActionButton unread_messages_notice_button = null;
    // KHANDAQ (inbox #123): the count over the down button, and the new messages below it (ChatResumeView).
    TextView unread_messages_notice_count = null;
    final ChatResumeView resume_view = new ChatResumeView();
    // KHANDAQ (testers' ideas, 0.2.67): "Unread messages" over the first message that came while the chat was closed.
    AirUnreadMark unread_mark = null;
    // KHANDAQ (task 19 B): the jump button to the new reactions to our messages, and what is seen of them.
    ChatBadgeJumps badge_jumps = null;
    // KHANDAQ (task 19 B): the chat was opened and its first load is to come: with nothing unread it stands at its
    // first new reaction (docs/DESIGN-chatlist-badges.md §4).
    boolean badge_open_pending = true;
    /** KHANDAQ (MED-29): the message the chat's gallery went to, until the log loads; NONE for none. */
    private long gallery_landing = ChatGalleryReturn.NONE;
    // KHANDAQ (01.12.2026, #102): what arrives while the chat is open with its end in view comes in as the design says.
    AirArrival arrival = null;
    // KHANDAQ (owner, 29.11): the replies taps on quotes left, for the down button (back_to_reply); the chat's own.
    final ReplyReturn reply_return = new ReplyReturn();
    // KHANDAQ (accessibility A-10): what TalkBack is told of the messages that come while the chat is open.
    private final AirChatSpeech speech = new AirChatSpeech();

    /**
     * KHANDAQ (user request 17.08): keep only the attachments of the selected kind.
     *
     * Voice notes are checked FIRST and excluded from the audio bucket: a voice note is an .m4a too,
     * so testing audio first would put every voice note in both lists and the "voice" folder would
     * look like a duplicate of "audio" rather than a separate place to look.
     */
    private java.util.List<Message> filter_attachments_by_kind(final java.util.List<Message> input)
    {
        if ((input == null) || (attachment_filter_kind == ATTACH_ALL))
        {
            return input;
        }

        final android.content.Context ctx = getContext();
        final java.util.List<Message> kept = new java.util.ArrayList<>(input.size());
        for (final Message m : input)
        {
            if (m == null)
            {
                continue;
            }
            try
            {
                final boolean is_voice = HelperFiletransfer.isVoiceMessage(m);
                final boolean is_audio = (ctx != null) && HelperFiletransfer.isAudioMessage(ctx, m);

                final boolean take;
                switch (attachment_filter_kind)
                {
                    case ATTACH_VOICE:
                        take = is_voice;
                        break;
                    case ATTACH_AUDIO:
                        take = is_audio && !is_voice;
                        break;
                    case ATTACH_FILES:
                    default:
                        // "Files" means documents: everything that is not a voice note or music.
                        take = !is_voice && !is_audio;
                        break;
                }

                if (take)
                {
                    kept.add(m);
                }
            }
            catch (Exception e)
            {
                // A message whose kind cannot be determined stays visible: dropping attachments on a
                // classification error would hide a user's file with no way to find it again.
                kept.add(m);
            }
        }
        return kept;
    }

    @SuppressLint("WrongThread")
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState)
    {
        Log.i(TAG, "onCreateView");
        View view = inflater.inflate(R.layout.message_list_layout, container, false);
        // KHANDAQ (task 16, stage 2b, part 3): the log stands on the ground of a conversation, chat-ground, the
        // person's Chat background of "Your colours" while their colours are the theme (KqPalette.CUSTOM_ROLES).
        // KHANDAQ (task 16, stage 3): and on the wallpaper of every chat over it, which never moves with the list; a
        // chat's own wins (part 2).
        KqWallpaper.under(view, wallpaper_key());
        // KHANDAQ (Khandaq Testers 8251): the list dragged down takes the keyboard down with it. Over the emoji
        // panel the keyboard only goes down, and the panel closes with it.
        if (view instanceof ChatKeyboardPullLayout)
        {
            ((ChatKeyboardPullLayout) view).setFollowsFinger(
                    () -> (mla == null) || (mla.emojiPopup == null) || !mla.emojiPopup.isShowing());
        }

        reset_paging();

        try
        {
            unread_messages_notice_button = view.findViewById(R.id.unread_messages_notice_button);
            unread_messages_notice_button.setAnimation(null);
            unread_messages_notice_button.setVisibility(View.INVISIBLE);
            unread_messages_notice_count = view.findViewById(R.id.unread_messages_notice_count);
            // KHANDAQ (inbox #123): open again, the chat keeps the place it is left at.
            ChatResumeStore.opened(resume_key());
            tint_jump_button(false);
        }
        catch (Exception e)
        {
        }

        mla = (MessageListActivity) (getActivity());
        if (mla != null)
        {
            mla.resolve_friend_for_chat();
            current_friendnum = mla.get_current_friendnum();
        }
        // Log.i(TAG, "current_friendnum=" + current_friendnum);

        // default is: at bottom
        is_at_bottom = true;
        faded_in = false;

        // KHANDAQ (testers' ideas, 0.2.67): the chat opens at its first unread message, under "Unread messages"
        // (AirUnreadMark); what was unread is read before the reset below clears it.
        unread_mark = new AirUnreadMark(position -> {
            final MessagelistAdapter shown = adapter;
            final com.zoffcc.applications.sorm.Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
            return (m == null) ? AirUnreadMark.NONE : m.id;
        }, this::rows_after);
        unread_mark.restore(savedInstanceState, query_friend_pubkey());
        // KHANDAQ (ANR, 16.12.2026): what is unread is read and the "new" flags cleared by the first resume's load, on
        // the load's worker (read_front), not here on the main thread, where a long write held the database.

        try
        {
            if (orma != null)
            {
                data_values = new ArrayList<>();
                data_values.clear();
            }
        }
        catch (Exception ignored)
        {
        }

        // Log.i(TAG, "loaded_messages:ready");

        // --------------
        // --------------
        // --------------
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 8): a message past its end is not shown, before the
        // sweep took it too.
        data_values = AutoDeleteFriend.shown(data_values);
        adapter = new MessagelistAdapter(view.getContext(), data_values);
        // Log.i(TAG, "onCreateView:adapter=" + adapter);
        listingsView = (com.l4digital.fastscroll.FastScrollRecyclerView) view.findViewById(R.id.msg_rv_list);
        // Log.i(TAG, "onCreateView:listingsView=" + listingsView);

        scrollDateHeader = (TextView) view.findViewById(R.id.scroll_date_header);
        scrollDateHeader.setText("");
        scrollDateHeader.setVisibility(View.INVISIBLE);
        ChatDateSeparatorHelper.applyTheme(scrollDateHeader);
        conversationDateHeader = new ConversationDateHeader(view.getContext(), scrollDateHeader);

        final AirArrival.LogLayout linearLayoutManager = new AirArrival.LogLayout(getActivity());
        linearLayoutManager.setStackFromEnd(true); // pin to bottom element
        listingsView.setLayoutManager(linearLayoutManager);
        // KHANDAQ (redesign, stage 2): a changed row is redrawn in place, not cross-faded with a copy of
        // itself, so a receipt only cross-fades the mark of the entry (AirTranscript) and nothing blinks.
        // KHANDAQ (inbox #254, 28.12.2026): the log's own, so the keyboard that comes or goes moves no row. The
        // arrival below is told of no row that joins, so the rest of the list's motion is as before.
        final AirArrival.LogAnimator item_animator = new AirArrival.LogAnimator();
        item_animator.setSupportsChangeAnimations(false);
        listingsView.setItemAnimator(item_animator);
        // KHANDAQ (01.12.2026, #102): how what arrives comes in. The whole log is told of a row that joins it.
        arrival = new AirArrival(listingsView, linearLayoutManager, null, position -> {
            final MessagelistAdapter shown = adapter;
            return (shown == null) ? AirArrival.NONE : AirArrival.key(shown.getMessageAtPosition(position));
        });
        listingsView.setHasFixedSize(false);
        listingsView.addItemDecoration(unread_mark);

        listingsView.setFastScrollListener(new FastScroller.FastScrollListener()
        {
            @Override
            public void onFastScrollStart(FastScroller fastScroller)
            {
                if (!is_at_bottom)
                {
                    if (faded_in)
                    {
                        try
                        {
                            do_fade_anim_on_fab(MainActivity.message_list_fragment.unread_messages_notice_button, false,
                                                this.getClass().getName());
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                }
            }

            @Override
            public void onFastScrollStop(FastScroller fastScroller)
            {
                if (button_away())
                {
                    if (!faded_in)
                    {
                        try
                        {
                            do_fade_anim_on_fab(MainActivity.message_list_fragment.unread_messages_notice_button, true,
                                                this.getClass().getName());
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                }
            }
        });

        RecyclerView.OnScrollListener mScrollListener = new RecyclerView.OnScrollListener()
        {
            @Override
            public void onScrollStateChanged(RecyclerView recyclerView, int newState)
            {
                super.onScrollStateChanged(recyclerView, newState);

                // KHANDAQ (01.12.2026, inbox #104): also one TalkBack makes for the person, which touches no screen.
                if (newState != RecyclerView.SCROLL_STATE_IDLE)
                {
                    unread_mark.touched();
                }
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING)
                {
                    if (!is_at_bottom)
                    {
                        if (faded_in)
                        {
                            try
                            {
                                do_fade_anim_on_fab(MainActivity.message_list_fragment.unread_messages_notice_button,
                                                    false, this.getClass().getName());
                            }
                            catch (Exception ignored)
                            {
                            }
                        }
                    }
                    conversationDateHeader.show();
                }
                else if (newState == RecyclerView.SCROLL_STATE_IDLE)
                {
                    if (button_away())
                    {
                        if (!faded_in)
                        {
                            try
                            {
                                do_fade_anim_on_fab(MainActivity.message_list_fragment.unread_messages_notice_button,
                                                    true, this.getClass().getName());
                            }
                            catch (Exception ignored)
                            {

                            }
                        }
                    }
                    conversationDateHeader.hide();
                }
            }

            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy)
            {
                int pastVisibleItems = linearLayoutManager.findFirstVisibleItemPosition();

                // KHANDAQ (inbox #178): the day of the topmost message; a plate the move began without comes with it.
                conversationDateHeader.setDay(adapter.getDateHeaderText(pastVisibleItems));

                // KHANDAQ (owner, 29.11): the end is where the last message shows, also after a glide to a message
                // (ReplyTargetJump.showsTheEnd).
                if (ReplyTargetJump.showsTheEnd(linearLayoutManager))
                {
                    // Bottom of the list
                    if (!is_at_bottom)
                    {
                        // Log.i(TAG, "onScrolled:at bottom");
                        is_at_bottom = true;
                        // KHANDAQ (owner, 29.11): at the end of the chat the way back to the replies is done.
                        forget_way_back();
                        try
                        {
                            do_fade_anim_on_fab(unread_messages_notice_button, false, this.getClass().getName());
                            tint_jump_button(false);
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                }
                else
                {
                    if (is_at_bottom)
                    {
                        // Log.i(TAG, "onScrolled:NOT at bottom");
                        is_at_bottom = false;
                        try
                        {
                            if (button_away())
                            {
                                do_fade_anim_on_fab(unread_messages_notice_button, true, this.getClass().getName());
                                unread_messages_notice_button.setVisibility(View.VISIBLE);
                            }
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                    else if (faded_in && !button_away())
                    {
                        // KHANDAQ (19.12.2026): back within half a screen of the end, the button goes.
                        try
                        {
                            do_fade_anim_on_fab(unread_messages_notice_button, false, this.getClass().getName());
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                }
                // KHANDAQ (inbox #123): the new messages below that came into view, and the count over the button.
                resume_refresh();
            }
        };

        listingsView.addOnScrollListener(mScrollListener);
        listingsView.setAdapter(adapter);
        // KHANDAQ (wave 1, 30.11.2026): a message deleted or edited changes what the pinned plate shows.
        adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(pinned_refresh));
        // KHANDAQ (MSG-13): a message that comes, goes or changes is looked for again by an open search.
        adapter.registerAdapterDataObserver(AirPinnedMessageBar.watcher(search_log_changed));
        // KHANDAQ (task 19 B): the marks of the chat in its log (ChatBadgeJumps).
        badge_open_pending = true;
        badge_jumps = ChatBadgeJumps.attach(view, ChatBadgeBook.friendChat(query_friend_pubkey()), listingsView,
                                            new ChatBadgeJumps.Rows()
                                            {
                                                @Override
                                                public int count()
                                                {
                                                    return (adapter == null) ? 0 : adapter.getItemCount();
                                                }

                                                @Override
                                                public String entryAt(final int position)
                                                {
                                                    final Message m = (adapter == null) ? null
                                                                      : adapter.getMessageAtPosition(position);
                                                    return (m == null) ? null : ChatBadgeBook.entryOf(m.id);
                                                }
                                            }, new ChatBadgeJumps.State()
                                            {
                                                @Override
                                                public boolean onScreen()
                                                {
                                                    return isResumed() && (listingsView != null)
                                                           && listingsView.isShown();
                                                }

                                                @Override
                                                public boolean logWhole()
                                                {
                                                    return !show_only_files;
                                                }
                                            });
        // --------------
        // --------------

        // KHANDAQ (#209): swipe-to-reply on every 1:1 row type (text/file/photo/video/voice).
        final MessagelistAdapter swipe_adapter = adapter;
        ReplySwipeCallback.attach(getActivity(), listingsView,
                new ReplySwipeCallback.Trigger()
                {
                    @Override
                    public Object messageKeyAt(int position)
                    {
                        com.zoffcc.applications.sorm.Message m = swipe_adapter.getMessageAtPosition(position);
                        // KHANDAQ (task 57, NOT-06): a row from a push takes no reply until its message takes it.
                        if (m == null || PushRows.isPushRow(m))
                        {
                            return null;
                        }
                        // KHANDAQ (#T3): incoming 1:1 text now swipes through this RecyclerView-level
                        // ItemTouchHelper too (daimajia swipe disabled in the holder) — reliable from the
                        // first open, same as groups. Every replyable row type is swipeable.
                        // KHANDAQ (0.2.56, QA 15.11): by its key a swipe keeps to the message while others
                        // arrive (each one rebuilds this list).
                        return ReplySwipeCallback.messageKey(m.id, m);
                    }

                    @Override
                    public void onReply(int position)
                    {
                        com.zoffcc.applications.sorm.Message m = swipe_adapter.getMessageAtPosition(position);
                        if (m != null)
                        {
                            ChatReplyPreviewController.startReplyToMessage(getActivity(), m);
                        }
                    }
                });


        // a = new MessagelistArrayAdapter(context, data_values);
        // setListAdapter(a);

        // MainActivity.message_list_fragment = this;

        is_data_loaded = false;

        return view;
    }

    /**
     * KHANDAQ (testers' ideas, 0.2.67): what is unread in this chat, read before it is cleared, for the mark over
     * the first of it. The plain log only: not the files of the chat (a search leaves the log whole, MSG-13).
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a chat's open): read, and the "new" flags
     * cleared after it, on the load's worker as the chat comes to the front; onCreateView and onResume did both on
     * the main thread, which a long write on the database's one connection held there. Null for no mark.
     */
    @Nullable
    private Set<Long> read_front()
    {
        final String fpk = query_friend_pubkey();
        if ((orma == null) || (fpk == null))
        {
            return null;
        }
        final Set<Long> unread = show_only_files ? null : AirUnreadMark.unreadOfFriend(fpk);
        try
        {
            // KHANDAQ (task 48): only its unread rows are written. Every row of the chat was, at each read of its log:
            // half a second at 200,000 rows on a computer, on the database's one connection (ChatReadFlagsTest).
            // KHANDAQ (task 48, PWR-03): found by index_unread_on_Message, not among the unread rows of every chat
            // (Message.is_newUnread).
            orma.updateMessage().tox_friendpubkeyEq(fpk).is_newUnread().is_new(false).execute();
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        return unread;
    }

    /** KHANDAQ (task 48): the log holds each of {@code rows}; a list not made yet reads them all (DirectLogCheck). */
    boolean log_holds_all(final Set<Long> rows)
    {
        final MessagelistAdapter shown = adapter;
        return (shown == null) || shown.holds_all(rows);
    }

    /** KHANDAQ (01.12.2026, inbox #104): the rows of the log written after {@code last_row}, for AirAbsence. */
    private List<AirAbsence.Row> rows_after(final long last_row)
    {
        final List<AirAbsence.Row> came = new ArrayList<>();
        final MessagelistAdapter shown = adapter;
        if (shown == null)
        {
            return came;
        }
        final MediaAlbum.Assembly albums = shown.album_index.current();
        for (int position = 0; position < shown.getItemCount(); position++)
        {
            final Message m = shown.getMessageAtPosition(position);
            if ((m != null) && (m.id > last_row))
            {
                final MediaAlbum.Grid album = albums.gridOf(m.id);
                came.add(new AirAbsence.Row(m.id, m.rcvd_timestamp, m.direction == 0,
                                            (album == null) ? m.id : album.anchor));
            }
        }
        return came;
    }

    @Override
    public void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState)
    {
        super.onSaveInstanceState(outState);
        // KHANDAQ (testers' ideas, 0.2.67): the mark stays when the screen is made again (a new theme or text size).
        if (unread_mark != null)
        {
            unread_mark.save(outState, query_friend_pubkey());
        }
    }

    @Override
    public void onDestroyView()
    {
        // KHANDAQ (task 19 B): the button of this log hears nothing more.
        if (badge_jumps != null)
        {
            badge_jumps.detach();
            badge_jumps = null;
        }
        super.onDestroyView();
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState)
    {
        super.onActivityCreated(savedInstanceState);
    }

    @Override
    public void onAttach(Context context)
    {
        Log.i(TAG, "onAttach(Context)");
        super.onAttach(context);
    }

    @Override
    public void onAttach(Activity activity)
    {
        Log.i(TAG, "onAttach(Activity)");
        super.onAttach(activity);
    }

    @SuppressLint("WrongThread")
    @Override
    public void onResume()
    {
        global_showing_messageview = true;

        Log.i(TAG, "onResume");
        super.onResume();
        // KHANDAQ (task 16, stage 3): a wallpaper applied while the conversation was away is drawn when it comes back.
        if (getView() != null)
        {
            KqWallpaper.under(getView(), wallpaper_key());
        }
        // KHANDAQ (X-6, docs/TEXT-FORMATTING.md section 1, rule 4): a new choice of Text formatting or of Colored names
        // in groups made while the conversation was away redraws every entry when it comes back.
        if (words_look_drawn != ChatWordsLook.generation())
        {
            words_look_drawn = ChatWordsLook.generation();
            if (adapter != null)
            {
                adapter.notifyDataSetChanged();
            }
        }

        if (mla != null)
        {
            mla.resolve_friend_for_chat();
            current_friendnum = mla.get_current_friendnum();
            // KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7): the message the gallery went to
            // (on_gallery_result, before onResume), brought up by the log loaded below.
            final long landing = mla.take_landing();
            if (landing != ChatGalleryReturn.NONE)
            {
                land_gallery_message(landing);
            }
        }

        // KHANDAQ (01.12.2026, inbox #104): the load below marks what came while the chat was away.
        if (unread_mark != null)
        {
            unread_mark.back();
        }
        // KHANDAQ (#22): load off the UI thread so opening a busy chat doesn't freeze older phones.
        // KHANDAQ (testers' ideas, 0.2.67; ANR, 16.12.2026): with what came before the chat is in front for the first
        // time, read and cleared on the load's worker (read_front); what comes while it is away is AirAbsence's.
        update_all_messages_async(true, false, true);
        if (badge_jumps != null)
        {
            badge_jumps.schedule();
            badge_jumps.update();
        }

        if (!is_data_loaded)
        {
            is_at_bottom = true;
            is_data_loaded = true;
        }

        MainActivity.message_list_fragment = this;
        // Log.i(TAG, "onResume:099");
    }

    @Override
    public void onPause()
    {
        Log.i(TAG, "onPause");
        super.onPause();

        // KHANDAQ: voice playback is global (ChatVoicePlaybackManager) and keeps playing when the
        // user leaves this chat — do NOT stop it here anymore (tester report).

        // KHANDAQ (inbox #123): the place the chat is left at is kept, while the log shows the chat (not the files
        // alone; a search leaves it whole, MSG-13).
        keep_reading_place();
        // KHANDAQ (01.12.2026, inbox #104): what comes from here on until the chat is back takes the mark.
        if (unread_mark != null)
        {
            unread_mark.left(listingsView, !show_only_files, is_at_bottom);
        }
        // KHANDAQ (task 19 B): what was on the screen until now is seen; nothing more until the chat is back.
        if (badge_jumps != null)
        {
            badge_jumps.leaving();
        }
        // KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a video asked for that comes while the chat
        // is away is not said to TalkBack once it is back (TheirVideosAskedFor).
        TheirVideosAskedFor.away();
        // KHANDAQ (accessibility A-10): nor is a message that waited to be told; the PIN pauses the chat, too.
        speech.stop();

        global_showing_messageview = false;
        MainActivity.message_list_fragment = null;
        AirPinnedMessageBar.forget(pinned_refresh);
        AirPinnedMessageBar.forget(search_log_changed);
    }

    void stopVisibleVoicePlayback()
    {
        if (listingsView == null)
        {
            return;
        }

        try
        {
            for (int i = 0; i < listingsView.getChildCount(); i++)
            {
                final View child = listingsView.getChildAt(i);
                try
                {
                    final RecyclerView.ViewHolder vh = listingsView.getChildViewHolder(child);
                    ((MessageListHolder_file_outgoing_state_cancel) vh).DetachedFromWindow(true);
                }
                catch (Exception ignored)
                {
                }
                try
                {
                    final RecyclerView.ViewHolder vh = listingsView.getChildViewHolder(child);
                    ((MessageListHolder_file_incoming_state_cancel) vh).DetachedFromWindow(true);
                }
                catch (Exception ignored)
                {
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    void reset_paging()
    {
        current_page_offset = -1; // reset paging when we change friend that is shown
    }

    /**
     * KHANDAQ (redesign, stage 2): the person came online or went away, or their name changed. Every
     * entry redraws its author and mark in place ({@link MessagelistAdapter#PAYLOAD_AIR}), with no
     * reload and no rebind of its text or media. Main thread only.
     */
    void refresh_air_entries()
    {
        final MessagelistAdapter current = adapter;
        if ((current == null) || (current.getItemCount() == 0))
        {
            return;
        }
        current.notifyItemRangeChanged(0, current.getItemCount(), MessagelistAdapter.PAYLOAD_AIR);
    }

    // KHANDAQ (#22): opening a chat read+sorted ALL its messages on the UI thread (onResume), which
    // froze older phones on a busy chat. Do the heavy DB read off the UI thread and only touch the
    // adapter on the main thread. A generation counter drops a stale load if the user re-enters or
    // switches chats before it finishes.
    // KHANDAQ (ANR, 16.12.2026): every load of the log is this one now. The synchronous update_all_messages, which the
    // refreshes of the chat in front, its filters and its pages called on the main thread, cleared the "new" flags
    // there, a write that a long write of another thread held for seconds (an emulator walk: 1.6 s at a refresh).
    private static volatile int message_load_generation = 0;
    /** Not private only so that a test can wait for the loads it began. */
    static final java.util.concurrent.ExecutorService message_load_executor =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    /** The rows of the other person in a chat's list: what came under the view while it was away. */
    static int incoming_rows(final List<com.zoffcc.applications.sorm.Message> rows)
    {
        int count = 0;
        if (rows != null)
        {
            for (final com.zoffcc.applications.sorm.Message m : rows)
            {
                if ((m != null) && (m.direction == 0))
                {
                    count++;
                }
            }
        }
        return count;
    }

    void update_all_messages_async(final boolean from_resume_fragment)
    {
        update_all_messages_async(from_resume_fragment, false);
    }

    /**
     * KHANDAQ (redesign, stage 2): {@code scroll_to_end_if_at_bottom} keeps the end of the log in view when
     * it was there, for rows that join the log by a reload (a message that left the tray).
     */
    void update_all_messages_async(final boolean from_resume_fragment, final boolean scroll_to_end_if_at_bottom)
    {
        update_all_messages_async(from_resume_fragment, scroll_to_end_if_at_bottom, false);
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): {@code unread} as the chat comes to the front (onResume) and at a reload of the chat
     * in front (a refresh, a filter, a page): what is unread is read and the "new" flags cleared before the log, on
     * this worker (read_front).
     */
    void update_all_messages_async(final boolean from_resume_fragment, final boolean scroll_to_end_if_at_bottom,
                                   final boolean unread)
    {
        final int loadGen = ++message_load_generation;
        message_load_executor.execute(new Runnable()
        {
            @Override
            public void run()
            {
                // KHANDAQ (inbox #67): a row the list is given from here on may be written after the read began; it
                // stays when the log comes (MessagelistAdapter.add_list_clear(List, long)), as in a group (inbox #68).
                final MessagelistAdapter shown = adapter;
                final long readAfter = (shown != null) ? shown.adds_so_far() : 0L;
                final java.util.function.Predicate<Message> holds = read_holds();
                final Set<Long> unread_ids = unread ? read_front() : null;
                final List<com.zoffcc.applications.sorm.Message> ml;
                try
                {
                    ml = get_messages();
                }
                catch (Exception e)
                {
                    return;
                }

                final Activity act = getActivity();
                if (act == null)
                {
                    return;
                }

                act.runOnUiThread(new Runnable()
                {
                    @Override
                    public void run()
                    {
                        // KHANDAQ (ANR, 16.12.2026): what was unread goes to the mark also when a newer load takes this
                        // one's place: its "new" flags are cleared, and the newer load places the mark.
                        if ((unread_ids != null) && (unread_mark != null))
                        {
                            unread_mark.capture(unread_ids);
                        }
                        if (loadGen != message_load_generation)
                        {
                            return; // a newer load superseded this one
                        }
                        try
                        {
                            final int number_of_items_old = data_values.size();
                            final int incoming_old = incoming_rows(data_values);
                            // no early clear — shared list, see add_list_clear unchanged-skip
                            adapter.add_list_clear(ml, readAfter, holds);
                            if (scroll_to_end_if_at_bottom && is_at_bottom && (listingsView != null)
                                && (adapter.getItemCount() > 0))
                            {
                                listingsView.scrollToPosition(adapter.getItemCount() - 1);
                            }
                            // KHANDAQ (testers' ideas, 0.2.67): opened with unread messages, the chat opens at the
                            // first of them; the jump button turns ink, as for messages that came in under the view.
                            if ((unread_mark != null) && unread_mark.place(listingsView, () -> {
                                if (!is_at_bottom)
                                {
                                    tint_jump_button(true);
                                }
                            }))
                            {
                                // KHANDAQ (task 19 B): opened at its unread line, as before (decision D1).
                                badge_open_pending = false;
                            }

                            if (from_resume_fragment && (number_of_items_old > 0) &&
                                (data_values.size() > number_of_items_old) && is_at_bottom
                                && (incoming_rows(data_values) == incoming_old) && (listingsView != null))
                            {
                                // KHANDAQ (owner task 4, QA 01.12): rows of our own only, as an album sent from its
                                // preview writes while the chat is paused: the chat follows them to the end, as after
                                // a message sent from the field, with no down button over them.
                                listingsView.scrollToPosition(adapter.getItemCount() - 1);
                            }
                            else if (from_resume_fragment && (number_of_items_old > 0) &&
                                (data_values.size() > number_of_items_old))
                            {
                                if (is_at_bottom)
                                {
                                    is_at_bottom = false;
                                }
                                if (!faded_in)
                                {
                                    try
                                    {
                                        do_fade_anim_on_fab(unread_messages_notice_button, true, getClass().getName());
                                        unread_messages_notice_button.setVisibility(View.VISIBLE);
                                    }
                                    catch (Exception ignored)
                                    {
                                    }
                                }
                                try
                                {
                                    tint_jump_button(true);
                                }
                                catch (Exception ignored)
                                {
                                }
                            }
                        }
                        catch (Exception e)
                        {
                            e.printStackTrace();
                        }
                        on_log_loaded();
                    }
                });
                // KHANDAQ (ANR, 16.12.2026): what the rows of its newest files draw is read here (FileRowFacts),
                // after the log is handed over: a row bound before a read draws from its message and asks one.
                FileRowFacts.keep(ml);
            }
        });
    }

    private List<com.zoffcc.applications.sorm.Message> get_messages()
    {
        final String fpk = query_friend_pubkey();
        if (fpk == null)
        {
            return new ArrayList<>();
        }

        List<com.zoffcc.applications.sorm.Message> ml;
        if (show_only_files)
        {
            ml = orma.selectFromMessage().
                    tox_friendpubkeyEq(fpk).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    orderBySent_timestampAsc().
                    orderBySent_timestamp_msAsc().
                    toList();

            // Narrow "files" down to documents / audio / voice notes. This is the path the screen
            // actually uses; the identical-looking block further up this file sits behind
            // `if (2 == 1 + 4)` and never runs.
            ml = filter_attachments_by_kind(ml);
        }
        else
        {
            // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): a search leaves the log whole (ChatSearchSession).
            ml = orma.selectFromMessage().
                    tox_friendpubkeyEq(fpk).
                    orderBySent_timestampAsc().
                    orderBySent_timestamp_msAsc().
                    toList();
            // KHANDAQ (16.12.2026, docs/MESSAGE-TIME-AND-EDITS.md 2.4.3): a person's text that came live stands where
            // it came, under the photo it is the caption of (DirectTextPlace).
            ml = DirectTextPlace.inLogOrder(ml);
        }
        // KHANDAQ (redesign, stage 2): while the person is away, our texts that wait for them stand in the
        // tray, not in the log.
        // KHANDAQ (task 31): a message past its end is not shown, before the sweep took it too.
        return AirTranscript.withoutTrayRows(AutoDeleteFriend.shown(ml));
    }

    synchronized void modify_message(final Message m)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    // KHANDAQ (redesign, stage 2): a text that waits for the person while they are away moves
                    // to the tray; one that left the tray joins the log, rising into it.
                    if (AirTranscript.isTrayRow(m))
                    {
                        adapter.remove_item(m);
                    }
                    else if (!adapter.update_item(m) && (m.direction == 1) && is_of_open_chat(m))
                    {
                        if (is_at_bottom && isResumed())
                        {
                            AirTranscript.markUnloaded(getContext(), AirArrival.key(m));
                        }
                        update_all_messages_async(false, true);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    synchronized void add_message(final Message m, final boolean is_real_new_message, final boolean stay_at_top)
    {
        // Log.i(TAG, "add_message:001");
        // KHANDAQ (accessibility A-10): what TalkBack is told of one of theirs, read here, off the main thread (the
        // caption of an album is read from the database), and only while a screen reader listens.
        final View list = listingsView;
        final String said = (is_real_new_message && (list != null) && AirChatSpeech.speaks(m)
                             && AirChatSpeech.listening(list.getContext())) ? AirChatSpeech.words(list.getContext(), m)
                                                                             : null;
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    Log.i(TAG, "add_message:002");
                    // KHANDAQ (owner, 29.11): a message sent from here forgets the way back to the replies.
                    if (is_real_new_message && (m.direction == 1))
                    {
                        forget_way_back();
                    }
                    // KHANDAQ (inbox #123): ours, sent from here, puts the log at its end.
                    if (is_real_new_message && (m.direction == 1))
                    {
                        to_the_end_on_send();
                    }
                    // KHANDAQ (redesign, stage 2): a text that waits for the person goes to the tray (AirChatPanel
                    // hears of it through AirRepository); everything else joins the log, rising into it. The
                    // insert asked for a refresh before the row was written, so ask again now that it is there.
                    if (AirTranscript.isTrayRow(m))
                    {
                        AirRepository.requestRefresh();
                        return;
                    }
                    final int rows_before = adapter.getItemCount();
                    adapter.add_item(m);
                    // KHANDAQ (inbox #123): one of theirs that comes while the end is not in view is new below.
                    if (is_real_new_message && (m.direction == 0) && !is_at_bottom)
                    {
                        resume_view.came(m.id);
                        resume_refresh();
                    }
                    // KHANDAQ (01.12.2026, inbox #104): what a phone that was cut off missed comes under its mark.
                    final boolean missed = (unread_mark != null) && unread_mark.follow(listingsView, () -> {
                        if (!is_at_bottom)
                        {
                            tint_jump_button(true);
                        }
                    });
                    if ((arrival != null) && (adapter.getItemCount() > rows_before))
                    {
                        // KHANDAQ (01.12.2026, #102): only what comes while the chat is open and its end in view moves,
                        // and what was missed never does.
                        arrival.joined(AirArrival.key(m), AirTranscript.ours(m), is_real_new_message && is_at_bottom
                                       && isResumed() && is_of_open_chat(m) && !missed);
                    }
                    if (missed)
                    {
                        return;
                    }
                    // KHANDAQ (accessibility A-10, WCAG 4.1.3): one of theirs that comes while the chat is open is told
                    // to TalkBack, whatever part of the log is in view; what was missed is told by its mark.
                    if ((said != null) && (adapter.getItemCount() > rows_before) && isResumed() && is_of_open_chat(m))
                    {
                        speech.came(listingsView, said);
                    }

                    if (stay_at_top)
                    {
                        is_at_bottom = false;
                        listingsView.scrollToPosition(0);
                    }

                    if (is_at_bottom)
                    {
                        listingsView.scrollToPosition(adapter.getItemCount() - 1);
                    }
                    else
                    {
                        try
                        {
                            if (is_real_new_message)
                            {
                                // the button turns ink: there are also new messages/FTs below
                                tint_jump_button(true);
                            }
                        }
                        catch (Exception ignored)
                        {
                        }
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "add_message:EE1:" + e.getMessage());
                    e.printStackTrace();
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(myRunnable);
        }
    }

    /** KHANDAQ (redesign, stage 2): the row belongs to the conversation this list shows. */
    private boolean is_of_open_chat(final Message m)
    {
        final String fpk = query_friend_pubkey();
        return (m != null) && (fpk != null) && fpk.equalsIgnoreCase(m.tox_friendpubkey);
    }

    /**
     * KHANDAQ (redesign, stage 2): the jump-to-latest button. Raised and quiet while nothing new is below,
     * ink once new messages came in under the view.
     */
    void tint_jump_button(final boolean new_messages)
    {
        final FloatingActionButton button = unread_messages_notice_button;
        if (button == null)
        {
            return;
        }
        // KHANDAQ (task 16, APP-01): in the palette in force (AirUi.color); a token's resource is Air's in every theme.
        final Context c = button.getContext();
        button.setSupportBackgroundTintList(
                ColorStateList.valueOf(AirUi.color(c, new_messages ? R.color.kq_ink : R.color.kq_raised)));
        button.setSupportImageTintList(
                ColorStateList.valueOf(AirUi.color(c, new_messages ? R.color.kq_on_ink : R.color.kq_ink_2)));
    }

    public void scrollToReplyTarget(final MessageReplyHelper.ReplyMeta replyMeta)
    {
        if (adapter == null || listingsView == null || replyMeta == null)
        {
            return;
        }
        // KHANDAQ (owner, 29.11): the reply whose quote was tapped goes on the way back when the tap leads on.
        final int tapped = ReplyReturn.tappedRow(listingsView, replyMeta);
        // KHANDAQ (inbox #46): the message comes to the middle and glows; a quote whose message the chat
        // does not hold says so (ReplyTargetJump). KHANDAQ (MSG-13): a search leaves the log whole, so the log holds
        // every message of the chat a quote can name, a search open or not.
        final int position = adapter.findPositionForReply(replyMeta);
        if (position >= 0)
        {
            leave_reply(tapped);
            ReplyTargetJump.show(listingsView, position);
        }
        else
        {
            ReplyTargetJump.notInChat(getContext());
        }
    }

    /**
     * KHANDAQ (owner, 29.11): what the down button does first, as in Telegram: goes back to the latest reply a tap on
     * a quote left, brought to the middle and flashed as the quoted message was (ReplyTargetJump). False once there is
     * none: the button goes to the end of the chat, as before.
     */
    boolean back_to_reply()
    {
        if ((adapter == null) || (listingsView == null))
        {
            return false;
        }
        final int position = reply_return.back(this::message_key_at, adapter.getItemCount());
        show_way_back();
        if (position == RecyclerView.NO_POSITION)
        {
            return false;
        }
        ReplyTargetJump.show(listingsView, position);
        return true;
    }

    /** KHANDAQ (owner, 29.11): the reply at this row goes on the way back; NO_POSITION leaves none. */
    private void leave_reply(final int row)
    {
        reply_return.leave(message_key_at(row), row);
        show_way_back();
    }

    /** KHANDAQ (owner, 29.11): the way back to the replies is done. */
    private void forget_way_back()
    {
        reply_return.clear();
        show_way_back();
    }

    /** KHANDAQ (owner, 29.11): the down button says where it goes (TalkBack): back to the reply, or to the end. */
    private void show_way_back()
    {
        final FloatingActionButton button = unread_messages_notice_button;
        if (button != null)
        {
            button.setContentDescription(button.getContext().getString(
                    reply_return.hasWayBack() ? R.string.air_chat_back_to_reply : R.string.air_chat_jump_latest));
        }
        // KHANDAQ (inbox #123): to the end, it says the new messages below too.
        resume_refresh();
    }

    /** KHANDAQ (inbox #123): the key the chat's place is kept by, as its pins are (MessagePins). */
    String resume_key()
    {
        return MessagePins.directKey(query_friend_pubkey());
    }

    /** KHANDAQ (inbox #123): the rows of the log for ChatResumeView. */
    private ChatResumeView.Rows resume_rows()
    {
        final MessagelistAdapter shown = adapter;
        return new ChatResumeView.Rows()
        {
            @Override
            public int count()
            {
                return (shown == null) ? 0 : shown.getItemCount();
            }

            @Override
            public long idAt(final int position)
            {
                final Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m == null) ? 0L : m.id;
            }

            @Override
            public long timeAt(final int position)
            {
                final Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m == null) ? 0L : m.sent_timestamp;
            }

            @Override
            public boolean serviceAt(final int position)
            {
                final Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m != null) && TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_friendpubkey);
            }
        };
    }

    /** KHANDAQ (inbox #123): the place the chat is left at, kept while the log shows the chat (section 3). */
    private void keep_reading_place()
    {
        final Context c = getContext();
        final RecyclerView list = listingsView;
        final RecyclerView.LayoutManager manager = (list == null) ? null : list.getLayoutManager();
        if ((c == null) || (adapter == null) || !(manager instanceof LinearLayoutManager) || show_only_files)
        {
            return;
        }
        ChatResumeStore.write(MessagePins.prefs(c), resume_key(),
                              ChatResumeView.placeOf(list, (LinearLayoutManager) manager, resume_rows()));
    }

    /**
     * KHANDAQ (inbox #123): opened with nothing unread and no mark to go to, the log stands where the chat was left
     * (ChatResumeView.restore); false at its end.
     */
    boolean restore_reading_place()
    {
        final Context c = getContext();
        final RecyclerView list = listingsView;
        final RecyclerView.LayoutManager manager = (list == null) ? null : list.getLayoutManager();
        if ((c == null) || (adapter == null) || !(manager instanceof LinearLayoutManager) || show_only_files)
        {
            return false;
        }
        return ChatResumeView.restore(list, (LinearLayoutManager) manager, resume_rows(), MessagePins.prefs(c),
                                      resume_key());
    }

    /**
     * KHANDAQ (19.12.2026, main: in the site's chat the down button covered the time of the last message, its scene a
     * little above the end): whether the down button stands: away from the end by half the list's height or more
     * (ReplyTargetJump.nearTheEnd). It came on any scroll off the end, a few pixels too.
     */
    boolean button_away()
    {
        final RecyclerView list = listingsView;
        if (is_at_bottom || (list == null))
        {
            return false;
        }
        final RecyclerView.LayoutManager manager = list.getLayoutManager();
        return !(manager instanceof LinearLayoutManager) || !ReplyTargetJump.nearTheEnd(list, (LinearLayoutManager) manager);
    }

    /**
     * KHANDAQ (inbox #123): the down button hides while the log shows something else than the chat: Select, the files
     * alone (DESIGN-resume-position.md section 6). A search leaves the log the chat (MSG-13).
     */
    boolean down_button_hidden()
    {
        return ChatResumeView.selecting() || show_only_files;
    }

    /**
     * KHANDAQ (inbox #123): a message sent from here puts the log at its end (DESIGN-resume-position.md section 3),
     * the down button gone with what was new below.
     */
    private void to_the_end_on_send()
    {
        if (is_at_bottom || (listingsView == null) || (adapter == null))
        {
            return;
        }
        is_at_bottom = true;
        resume_view.clear();
        try
        {
            do_fade_anim_on_fab(unread_messages_notice_button, false, getClass().getName());
            tint_jump_button(false);
        }
        catch (Exception ignored)
        {
        }
        if (adapter.getItemCount() > 0)
        {
            listingsView.scrollToPosition(adapter.getItemCount() - 1);
        }
    }

    /** KHANDAQ (inbox #123): the new messages below now in view are no more; the count and the words follow. */
    void resume_refresh()
    {
        final RecyclerView list = listingsView;
        final RecyclerView.LayoutManager manager = (list == null) ? null : list.getLayoutManager();
        if (manager instanceof LinearLayoutManager)
        {
            if (ReplyTargetJump.showsTheEnd((LinearLayoutManager) manager))
            {
                resume_view.clear();
            }
            else
            {
                resume_view.seen(list, (LinearLayoutManager) manager, resume_rows());
            }
        }
        // While the log shows something else than the chat, the button hides, its count with it.
        final boolean hidden = down_button_hidden();
        // KHANDAQ (19.12.2026): the button only half a screen or more from the end (button_away).
        final boolean away = button_away();
        ChatResumeView.placeButton(unread_messages_notice_button, !away, hidden);
        resume_view.show(unread_messages_notice_button, unread_messages_notice_count, reply_return.hasWayBack(),
                         away && !hidden);
    }

    /** KHANDAQ (owner, 29.11): a message's key at a row (as the swipe to reply knows it); null for none. */
    private Object message_key_at(final int position)
    {
        final MessagelistAdapter shown = adapter;
        final Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
        return (m == null) ? null : ReplySwipeCallback.messageKey(m.id, m);
    }

    /**
     * KHANDAQ (inbox #67, 04.12.2026): the rows a log read now, as get_messages() reads it, holds: the files of the kind
     * chosen, or every one (a search leaves the log whole, MSG-13). A row a load keeps passes it, as the rows the load
     * read did.
     */
    private java.util.function.Predicate<Message> read_holds()
    {
        if (show_only_files)
        {
            return m -> (m != null) && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                        && !filter_attachments_by_kind(java.util.Collections.singletonList(m)).isEmpty();
        }
        return m -> true;
    }

    /** KHANDAQ (inbox #115): the list of files leaves messages out (get_messages); a search does not (MSG-13). */
    static boolean shows_whole_log()
    {
        return !show_only_files;
    }

    /** KHANDAQ (MSG-13): the messages the log holds, the oldest first, for the search (ChatSearchSession). */
    List<Message> search_messages()
    {
        final MessagelistAdapter shown = adapter;
        return (shown == null) ? new ArrayList<>() : shown.items_snapshot();
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the message a search stands at comes to the middle of the log
     * and glows, as the message a tap on a quote brings up: its row, or the row that shows it (a caption's photo, an
     * album's anchor). The log holds the whole chat.
     */
    void bring_up_search_match(final long id)
    {
        final MessagelistAdapter shown = adapter;
        if ((shown == null) || (listingsView == null))
        {
            return;
        }
        ReplyTargetJump.show(listingsView, shown.shown_position_of_id(id));
    }

    /** KHANDAQ (MSG-13): the rows highlight the places of {@code query}, null for none, drawn again for it. */
    void search_highlight(@Nullable final String query)
    {
        search_messages_text = query;
        if (adapter != null)
        {
            adapter.redraw_for_query();
        }
    }

    /** KHANDAQ (MSG-13): the log changed and settled: an open search looks again (MessageListActivity). */
    private void search_log_changed()
    {
        if (mla != null)
        {
            mla.chatSearchLogChanged();
        }
    }

    /**
     * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7): the message the chat's gallery went to, brought up once
     * the log that loads on the return is here (on_log_loaded). Main thread.
     */
    void land_gallery_message(final long id)
    {
        gallery_landing = id;
    }

    /** The log as the gallery's return sees it: the row of a message, bringing it up, or saying it is not here. */
    private final ChatGalleryReturn.Log gallery_log = new ChatGalleryReturn.Log()
    {
        @Override
        public int positionOf(final long id)
        {
            return (adapter == null) ? -1 : adapter.shown_position_of_id(id);
        }

        @Override
        public void bringUp(final long id)
        {
            bring_up_search_match(id);
        }

        @Override
        public void notInChat()
        {
            ReplyTargetJump.notInChat(getContext());
        }
    };

    /** A load is in the list. */
    void on_log_loaded()
    {
        // KHANDAQ (MED-29): the message the gallery went to, once laid out, as a search brings its match up.
        final long landing = gallery_landing;
        if ((landing != ChatGalleryReturn.NONE) && (listingsView != null))
        {
            gallery_landing = ChatGalleryReturn.NONE;
            listingsView.post(() -> ChatGalleryReturn.land(landing, gallery_log));
        }
        // KHANDAQ (task 19 B): opened with nothing unread, the chat stands at its first new reaction.
        if (badge_open_pending && (adapter != null) && (adapter.getItemCount() > 0))
        {
            // KHANDAQ (inbox #123): and with no mark to go to either, where it was left (DESIGN-resume-position.md).
            if ((badge_jumps == null) || !badge_jumps.leadsOnOpen())
            {
                restore_reading_place();
            }
            badge_open_pending = false;
            if (badge_jumps != null)
            {
                badge_jumps.showFirst();
            }
        }
        if (badge_jumps != null)
        {
            badge_jumps.loaded();
        }
        // The pinned plate looks at the log loaded, on the main thread.
        AirPinnedMessageBar.soon(pinned_refresh);
        // KHANDAQ (inbox #123): and the down button, hidden under the files alone, back without them.
        resume_refresh();
    }

    /**
     * KHANDAQ (wave 1, 30.11.2026): the plate over the log shows the message the conversation has pinned
     * (AirPinnedMessageBar), from the log or, when a page or a search leaves it out, from the database; a message that
     * is gone takes its pin with it. Main thread.
     */
    void refresh_pinned_bar()
    {
        final MessagelistAdapter shown = adapter;
        AirPinnedMessageBar.bind(getView(), listingsView, MessagePins.directKey(query_friend_pubkey()),
                                 new AirPinnedMessageBar.Log()
                                 {
                                     @Override
                                     public int count()
                                     {
                                         return (shown == null) ? 0 : shown.getItemCount();
                                     }

                                     @Override
                                     public long idAt(final int position)
                                     {
                                         final Message m = (shown == null) ? null : shown.getMessageAtPosition(position);
                                         return (m == null) ? MessagePins.NONE : m.id;
                                     }

                                     @Override
                                     public String wordsOf(final long id) throws MessagePins.NotRead
                                     {
                                         final Message m = pinned_message(shown, id);
                                         if (m == null)
                                         {
                                             return null;
                                         }
                                         // KHANDAQ (inbox #153): a photo or a video with a caption by its
                                         // caption, as its bubble shows it (design/DESIGN.md, Pinned messages).
                                         final String caption = (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                                                                ? pinned_caption(getContext(), shown, m) : null;
                                         final String words = (caption != null) ? caption
                                                              : (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                                                              ? ChatMediaHelper.messageMediaDisplayLabel(getContext(), m)
                                                              : GroupMentionHelper.cleanForClipboard(m.text);
                                         return (words == null) ? "" : words;
                                     }
                                 });
    }

    /**
     * KHANDAQ (inbox #153): the caption the log shows under the photo or the video {@code file}, or under the album it is
     * an item of; null for none, and for a picture the log does not hold.
     */
    @Nullable
    static String pinned_caption(final Context context, @Nullable final MessagelistAdapter shown, final Message file)
    {
        if (shown == null)
        {
            return null;
        }
        final MediaAlbumUi.Album album = shown.album_index.albumOf(file.id);
        if (album != null)
        {
            return album.captionText(context);
        }
        // KHANDAQ (15.12.2026, inbox #171): or the words of the line a picture was forwarded with.
        final Message caption = shown.pictureCaptionOf(file);
        return (caption == null) ? null : MediaAlbumUi.shownText(context, caption);
    }

    /**
     * The message {@code id}, from the log when it holds it, else from the database; null when it is gone.
     *
     * @throws MessagePins.NotRead KHANDAQ (docs/KEEP-HISTORY.md, H1): when the database did not read it.
     */
    static Message pinned_message(final MessagelistAdapter shown, final long id) throws MessagePins.NotRead
    {
        for (int i = 0; (shown != null) && (i < shown.getItemCount()); i++)
        {
            final Message m = shown.getMessageAtPosition(i);
            if ((m != null) && (m.id == id))
            {
                return m;
            }
        }
        if (orma == null)
        {
            // The database is not open: nothing is known to be gone.
            final Message unknown = new Message();
            unknown.id = id;
            return unknown;
        }
        final List<Message> rows;
        try
        {
            rows = orma.selectFromMessage().idEq(id).toListOrFail();
        }
        catch (java.sql.SQLException e)
        {
            throw new MessagePins.NotRead(e);
        }
        return rows.isEmpty() ? null : rows.get(0);
    }
}
