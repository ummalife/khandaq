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

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.l4digital.fastscroll.FastScroller;
import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import static com.zoffcc.applications.trifa.HelperGeneric.do_fade_anim_on_fab;
import static com.zoffcc.applications.trifa.HelperGroup.should_show_group_system_messages;
import static com.zoffcc.applications.trifa.MainActivity.PREF__messageview_paging;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_showing_anygroupview;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

public class GroupMessageListFragment extends Fragment
{
    private static final String TAG = "trifa.GrpMsgListFrgnt";
    List<com.zoffcc.applications.sorm.GroupMessage> data_values = null;
    String current_group_id = "-1";
    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the place of the group the log shows, its activity's
     * (GroupMessageListActivity.get_current_place): the group as before, its feed, General or one topic. A row that is
     * stored is added to the log when it stands there (HelperGroup.add_single_group_message_from_messge_id).
     */
    volatile ForumTopicPlace current_place = ForumTopicPlace.GROUP;
    /** KHANDAQ (GRP-16, decision 3): the titles of the topics over their runs of messages, in the feed alone. */
    private ForumTopicFeedTitles feed_titles = null;
    com.l4digital.fastscroll.FastScrollRecyclerView listingsView = null;
    GroupMessagelistAdapter adapter = null;
    /** KHANDAQ (X-6): the choices of how words look these entries were drawn with (ChatWordsLook.generation). */
    private int words_look_drawn = ChatWordsLook.generation();
    static boolean is_at_bottom = true;
    static boolean faded_in = false;
    TextView scrollDateHeader = null;
    ConversationDateHeader conversationDateHeader = null;
    boolean is_data_loaded = true;
    /**
     * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md section 3): the query the rows highlight, the one the messages the
     * search of the group found were found by (ChatSearchSession, GroupMessageListActivity); null while there is none.
     * The log is never cut down to them.
     */
    static String group_search_messages_text = null;
    // KHANDAQ (user request 17.08): the same attachment folders as a 1:1 chat —
    // documents / audio / voice notes. The ATTACH_* constants live in MessageListFragment.
    static boolean group_show_only_files = false;
    static int group_attachment_filter_kind = MessageListFragment.ATTACH_ALL;
    FloatingActionButton unread_messages_notice_button = null;
    // KHANDAQ (inbox #123): the count over the down button, and the new messages below it (ChatResumeView).
    TextView unread_messages_notice_count = null;
    final ChatResumeView resume_view = new ChatResumeView();
    // KHANDAQ (testers' ideas, 0.2.67): "Unread messages" over the first message that came while the group was closed.
    AirUnreadMark unread_mark = null;
    // KHANDAQ (task 19 B): the jump buttons to the new reactions and the unread mentions, and what is seen of them.
    ChatBadgeJumps badge_jumps = null;
    // KHANDAQ (task 19 B): the group was opened and its first load is to come: with nothing unread it stands at its
    // first mention or reaction (docs/DESIGN-chatlist-badges.md §4).
    boolean badge_open_pending = true;
    /** KHANDAQ (MED-29): the message the chat's gallery went to, until the log loads; NONE for none. */
    private long gallery_landing = ChatGalleryReturn.NONE;
    // KHANDAQ (01.12.2026, #102): what arrives while the group is open with its end in view comes in as the design says.
    AirArrival arrival = null;
    // KHANDAQ (owner, 29.11): the replies taps on quotes left, for the down button (back_to_reply); the group's own.
    final ReplyReturn reply_return = new ReplyReturn();
    // KHANDAQ (accessibility A-10): what TalkBack is told of the messages that come while the group is open.
    private final AirChatSpeech speech = new AirChatSpeech();
    // KHANDAQ (wave 1, 30.11.2026): the plate of the pinned message over the log looks again after a burst of changes.
    private final Runnable pinned_refresh = this::refresh_pinned_bar;
    /** KHANDAQ (MSG-13): the search of the group looks again once a burst of changes of the log settled. */
    private final Runnable search_log_changed = this::search_log_changed;
    /**
     * KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a group's open): how long the main thread waits
     * for the group's first log before the first frame (FirstRead). A database that answers reads it in a few
     * milliseconds.
     */
    static final long FIRST_LOG_WAIT_MS = 100L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** KHANDAQ (ANR, 16.12.2026): the open's read of the log, until it is shown (OpenLog); null after. */
    OpenLog open_log = null;

    /**
     * KHANDAQ (ANR, 16.12.2026): a read of the log, made on the load's worker (read_log): what was unread before the
     * "new" flags were cleared, and the log.
     */
    static final class LogRead
    {
        /** The unread messages by id; null when the load did not ask (only an open or a return of the group asks). */
        @Nullable
        final Set<Long> unread;
        final List<GroupMessage> log;
        /** The open's log read in time: the list holds it since the first frame, and the mark has what was unread. */
        final boolean drawn;

        LogRead(@Nullable final Set<Long> unread, final List<GroupMessage> log, final boolean drawn)
        {
            this.unread = unread;
            this.log = log;
            this.drawn = drawn;
        }
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the open's read of the log is shown once, when it is read and the group is in front,
     * whichever comes last, and never after the screen let it go. Until then the group's resumes read the log no more:
     * the open reads it once. Main thread.
     */
    static final class OpenLog
    {
        private final java.util.concurrent.Executor later;
        private final java.util.function.Consumer<LogRead> show;
        private boolean read = false;
        private LogRead value = null;
        private boolean resumed = false;
        private boolean done = false;

        /** {@code show} hears the read (null: nothing read); after a resume, through {@code later}. */
        OpenLog(final java.util.concurrent.Executor later, final java.util.function.Consumer<LogRead> show)
        {
            this.later = later;
            this.show = show;
        }

        /**
         * The read ended. Shown here when the group is in front already: a read later than the open comes in the
         * order the load's worker read it, before any load read after it.
         */
        void read(@Nullable final LogRead value)
        {
            if (read || done)
            {
                return;
            }
            read = true;
            if (resumed)
            {
                done = true;
                show.accept(value);
                return;
            }
            this.value = value;
        }

        /** The group is in front: a read that ended already is shown after the resume, as a load's answer was. */
        void resumed()
        {
            resumed = true;
            if (read && !done)
            {
                done = true;
                final LogRead shown = value;
                value = null;
                later.execute(() -> show.accept(shown));
            }
        }

        /** Whether it is still to come; the resumes read no log meanwhile. */
        boolean pending()
        {
            return !done;
        }

        /** The screen let it go: a read that ends from now on is shown nowhere. */
        void drop()
        {
            done = true;
            value = null;
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState)
    {
        // HelperGeneric.logI(TAG, "onCreateView");
        View view = inflater.inflate(R.layout.group_message_list_layout, container, false);
        // KHANDAQ (task 16, stage 2b, part 3): the log stands on the ground of a conversation, chat-ground, the
        // person's Chat background of "Your colours" while their colours are the theme (KqPalette.CUSTOM_ROLES).
        // KHANDAQ (task 16, stage 3): and on the wallpaper of every chat over it, which never moves with the list; a
        // group's own wins (part 2).
        KqWallpaper.under(view, wallpaper_key());
        // KHANDAQ (Khandaq Testers 8251): the list dragged down takes the keyboard down with it. Over the emoji
        // panel the keyboard only goes down, and the panel closes with it.
        if (view instanceof ChatKeyboardPullLayout)
        {
            ((ChatKeyboardPullLayout) view).setFollowsFinger(() -> {
                final android.app.Activity host = getActivity();
                final com.vanniktech.emoji.EmojiPopup panel = (host instanceof GroupMessageListActivity)
                                                              ? ((GroupMessageListActivity) host).emojiPopup : null;
                return (panel == null) || !panel.isShowing();
            });
        }

        unread_messages_notice_button = view.findViewById(R.id.unread_messages_notice_button);
        unread_messages_notice_button.setAnimation(null);
        unread_messages_notice_button.setVisibility(View.INVISIBLE);
        unread_messages_notice_count = view.findViewById(R.id.unread_messages_notice_count);
        // KHANDAQ (redesign, stage 3b): the raised ground of the layout (kq_raised), as in a conversation
        // with one person; the old green tint is no longer set over it.

        GroupMessageListActivity mla = (GroupMessageListActivity) (getActivity());
        if (mla != null)
        {
            current_group_id = mla.get_current_group_id();
            current_place = mla.get_current_place();
        }
        // KHANDAQ (inbox #123): open again, the group keeps the place it is left at.
        ChatResumeStore.opened(resume_key());
        // HelperGeneric.logI(TAG, "current_conf_id=" + current_conf_id);

        // default is: at bottom
        is_at_bottom = true;
        faded_in = false;

        // KHANDAQ (testers' ideas, 0.2.67): the group opens at its first unread message, under "Unread messages"
        // (AirUnreadMark); what was unread is read before the reset below clears it.
        unread_mark = new AirUnreadMark(position -> {
            final GroupMessagelistAdapter shown = adapter;
            final GroupMessage m = (shown == null) ? null : shown.getMessageAtPosition(position);
            return (m == null) ? AirUnreadMark.NONE : m.id;
        }, this::rows_after);
        // KHANDAQ (GRP-16): the mark of the place on screen, each place of a group its own.
        unread_mark.restore(savedInstanceState, current_place.viewId(current_group_id));

        // KHANDAQ (ANR, 16.12.2026; Play: "Input dispatching timed out" at a group's open): what is unread, the reset
        // of the "new" flags and the log are read on the load's worker (read_log), in that order, and the main thread
        // waits for them FIRST_LOG_WAIT_MS at most (FirstRead). The main thread read them here before, and the
        // database's one connection made it wait for any long write (2 s for 2000 lines on an emulator, the first
        // time). Read in time, the log is in the list before the first frame, as before; read later, the group opens
        // with an empty list and its log comes once, when it is read (OpenLog). The first resume reads it no more.
        final java.util.function.Predicate<GroupMessage> open_holds = read_holds();
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole of the group made or undone meanwhile reads it again.
        final long open_wholes = GroupWholeShown.generation(current_group_id);
        final OpenLog open = new OpenLog(MAIN::post, read -> show_open_log(read, open_holds, open_wholes));
        open_log = open;
        final FirstRead<LogRead> first = read_open_log();
        data_values = new ArrayList<>();
        if (first.awaitInTime(FIRST_LOG_WAIT_MS, MAIN::post, open::read))
        {
            final LogRead read = first.value();
            if (read != null)
            {
                if (read.unread != null)
                {
                    unread_mark.capture(read.unread);
                }
                // A list of its own: the log the read gave stays as it read it.
                data_values.addAll(read.log);
            }
            open.read((read == null) ? null : new LogRead(null, read.log, true));
        }

        adapter = new GroupMessagelistAdapter(view.getContext(), data_values);
        listingsView = (com.l4digital.fastscroll.FastScrollRecyclerView) view.findViewById(R.id.msg_rv_list);

        scrollDateHeader = (TextView) view.findViewById(R.id.scroll_date_header);
        scrollDateHeader.setText("");
        scrollDateHeader.setVisibility(View.INVISIBLE);
        ChatDateSeparatorHelper.applyTheme(scrollDateHeader);
        conversationDateHeader = new ConversationDateHeader(view.getContext(), scrollDateHeader);

        final AirArrival.LogLayout linearLayoutManager = new AirArrival.LogLayout(getActivity());
        linearLayoutManager.setStackFromEnd(true); // pin to bottom element
        listingsView.setLayoutManager(linearLayoutManager);
        final AirArrival.LogAnimator itemAnimator = new AirArrival.LogAnimator();
        // No cross-fade on item updates — progress refreshes otherwise make file/video tiles blink.
        itemAnimator.setSupportsChangeAnimations(false);
        listingsView.setItemAnimator(itemAnimator);
        // KHANDAQ (01.12.2026, #102): how what arrives comes in, as in a conversation with one person.
        arrival = new AirArrival(listingsView, linearLayoutManager, itemAnimator, position -> {
            final GroupMessagelistAdapter shown = adapter;
            return (shown == null) ? AirArrival.NONE : AirArrival.key(shown.getMessageAtPosition(position));
        });
        listingsView.setHasFixedSize(false);
        listingsView.addItemDecoration(unread_mark);
        if (current_place.titles())
        {
            // KHANDAQ (GRP-16, decision 3): the feed of a group with topics, each run of messages of a topic under
            // its title.
            feed_titles = new ForumTopicFeedTitles(view.getContext(), position -> {
                final GroupMessagelistAdapter shown = adapter;
                return (shown == null) ? null : shown.getMessageAtPosition(position);
            });
            listingsView.addItemDecoration(feed_titles);
            adapter.feed_titles = feed_titles;
        }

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
                            do_fade_anim_on_fab(MainActivity.group_message_list_fragment.unread_messages_notice_button,
                                                false, this.getClass().getName());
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
                            do_fade_anim_on_fab(MainActivity.group_message_list_fragment.unread_messages_notice_button,
                                                true, this.getClass().getName());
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
                                do_fade_anim_on_fab(
                                        MainActivity.group_message_list_fragment.unread_messages_notice_button, false,
                                        this.getClass().getName());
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
                                do_fade_anim_on_fab(
                                        MainActivity.group_message_list_fragment.unread_messages_notice_button, true,
                                        this.getClass().getName());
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
                        // HelperGeneric.logI(TAG, "onScrolled:at bottom");
                        is_at_bottom = true;
                        // KHANDAQ (owner, 29.11): at the end of the group the way back to the replies is done.
                        forget_way_back();
                        try
                        {
                            do_fade_anim_on_fab(unread_messages_notice_button, false, this.getClass().getName());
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
                        // HelperGeneric.logI(TAG, "onScrolled:NOT at bottom");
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
        // KHANDAQ (testers' ideas, 0.2.67): the log is loaded above; opened with unread messages, it opens at the first.
        unread_mark.place(listingsView, null);
        // KHANDAQ (task 19 B): the marks of the group in its log (ChatBadgeJumps).
        badge_open_pending = true;
        // KHANDAQ (GRP-16): of the place on screen: a topic's own, or those of every place of the group in its feed.
        badge_jumps = ChatBadgeJumps.attach(view, ChatBadgeBook.groupChat(current_place.viewId(current_group_id)),
                                            listingsView,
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
                                                    final GroupMessage m = (adapter == null) ? null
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
                                                    return !group_show_only_files;
                                                }
                                            });
        // --------------
        // --------------

        // KHANDAQ (#209): swipe-to-reply on every group row type.
        final GroupMessagelistAdapter swipe_adapter = adapter;
        ReplySwipeCallback.attach(getActivity(), listingsView,
                new ReplySwipeCallback.Trigger()
                {
                    @Override
                    public Object messageKeyAt(int position)
                    {
                        com.zoffcc.applications.sorm.GroupMessage m = swipe_adapter.getMessageAtPosition(position);
                        if (m == null)
                        {
                            return null;
                        }
                        // KHANDAQ (#T3): swipe-to-reply now goes through the RecyclerView-level ItemTouchHelper
                        // for EVERY row type, including incoming text. The old per-ViewHolder daimajia swipe on
                        // incoming-text rows was unreliable on first entry into a group (worked only after
                        // reopening the chat); the daimajia listener on those rows is disabled to avoid a double
                        // gesture. One consistent mechanism = reliable from the first open.
                        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md rule 53): no swipe answers a message of a
                        // topic closed to us, as no Reply in its menu does.
                        if (ForumTopicScreens.closedToUs(m.group_identifier, m.forum_topic))
                        {
                            return null;
                        }
                        // KHANDAQ (0.2.56, QA 15.11): by its key a swipe keeps to the message while others arrive.
                        return ReplySwipeCallback.messageKey(m.id, m);
                    }

                    @Override
                    public void onReply(int position)
                    {
                        com.zoffcc.applications.sorm.GroupMessage m = swipe_adapter.getMessageAtPosition(position);
                        if (m != null)
                        {
                            ChatReplyPreviewController.startReplyToGroupMessage(getActivity(), m);
                        }
                    }
                });


        // a = new MessagelistArrayAdapter(context, data_values);
        // setListAdapter(a);

        // MainActivity.group_message_list_fragment = this;

        is_data_loaded = false;

        return view;
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the log as a load reads it, on the load's worker, never on the main thread: with
     * {@code unread}, what is unread in this group first, read before it is cleared, for the mark over the first of it
     * (KHANDAQ, testers' ideas, 0.2.67: the plain log only, not the files of the group; a search leaves the log whole,
     * MSG-13); then the "new" flags cleared; then the log. Null when the log could not be read.
     */
    @Nullable
    LogRead read_log(final boolean unread)
    {
        // KHANDAQ (ANR, 16.12.2026): the members' names and keys the binding of the log asks, read here once.
        GroupPeerSnapshot.keep(current_group_id);
        if (current_place.titles())
        {
            // KHANDAQ (GRP-16, decision 3): and the titles of the topics the feed draws over their runs.
            ForumTopicScreens.held(current_group_id);
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): the place on screen is read, General or one topic; the
        // unread of the other places of the group stays.
        final ForumTopicPlace place = current_place;
        final Set<Long> unread_ids = (unread && !group_show_only_files)
                                     ? AirUnreadMark.unreadOfGroup(current_group_id, current_place) : null;
        // reset "new" flags (DB write) off the UI thread
        try
        {
            if (orma != null && current_group_id != null)
            {
                // KHANDAQ (task 48): only its unread rows are written; every row of the group was (ChatReadFlagsTest).
                // KHANDAQ (task 48, PWR-03): found by index_unread_on_GroupMessage, not among the unread rows of every
                // chat (GroupMessage.is_newUnread); the place's term is read from those rows (GroupMessage
                // .forum_topicPlainEq), not by the index of the rows of topics.
                if (place.kind == ForumTopicPlace.Kind.GENERAL)
                {
                    orma.updateGroupMessage().
                            group_identifierEq(current_group_id.toLowerCase()).
                            is_newUnread().forum_topicIsNull().
                            is_new(false).execute();
                }
                else if (place.kind == ForumTopicPlace.Kind.TOPIC)
                {
                    orma.updateGroupMessage().
                            group_identifierEq(current_group_id.toLowerCase()).
                            is_newUnread().forum_topicPlainEq(place.topic).
                            is_new(false).execute();
                }
                else
                {
                    orma.updateGroupMessage().
                            group_identifierEq(current_group_id.toLowerCase()).
                            is_newUnread().
                            is_new(false).execute();
                }
            }
        }
        catch (Exception ignored)
        {
        }
        final List<GroupMessage> loaded;
        try
        {
            loaded = load_group_messages_for_display();
        }
        catch (Exception e)
        {
            return null;
        }
        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a member's file row that keeps its
        // author's signature is drawn with the tail it keeps, and only with it, after a restart too: read here, on the
        // load's worker, before its entry is drawn (GroupFileTailBook).
        GroupFileTailBook.forRun(loaded);
        return (loaded == null) ? null : new LogRead(unread_ids, loaded, false);
    }

    /** KHANDAQ (ANR, 16.12.2026): the open's read of the log (read_log), on the load's worker (FirstRead). */
    FirstRead<LogRead> read_open_log()
    {
        return FirstRead.start(group_message_load_executor::execute, () -> read_log(true));
    }

    /**
     * KHANDAQ (ANR, 16.12.2026): the open's read of the log, once the group is in front (OpenLog). Read in time, its
     * log is in the list since the first frame; read later, it comes now, with what was unread. None read (a half-read
     * database), the usual load follows. Main thread. {@code wholes}: the generation of the wholes of the group as the
     * read began (GroupWholeShown); a whole made or undone since reads the log again.
     */
    private void show_open_log(@Nullable final LogRead read, final java.util.function.Predicate<GroupMessage> holds,
                               final long wholes)
    {
        if ((getView() == null) || (adapter == null))
        {
            return;
        }
        if (read == null)
        {
            update_all_messages_async(true);
            return;
        }
        // The read began before the list was made: every row the list was given since may be newer than the read.
        show_log(read, 0L, holds);
        if (wholes != GroupWholeShown.generation(current_group_id))
        {
            update_all_messages_async();
        }
    }

    /** KHANDAQ (01.12.2026, inbox #104): the rows of the log written after {@code last_row}, for AirAbsence. */
    private List<AirAbsence.Row> rows_after(final long last_row)
    {
        final List<AirAbsence.Row> came = new ArrayList<>();
        final GroupMessagelistAdapter shown = adapter;
        if (shown == null)
        {
            return came;
        }
        final MediaAlbum.Assembly albums = shown.album_index.current();
        for (int position = 0; position < shown.getItemCount(); position++)
        {
            final GroupMessage m = shown.getMessageAtPosition(position);
            if ((m != null) && (m.id > last_row))
            {
                // A line of the app about the group is no message of anyone.
                final boolean counts = (m.direction == 0)
                                       && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey);
                final MediaAlbum.Grid album = albums.gridOf(m.id);
                came.add(new AirAbsence.Row(m.id, m.rcvd_timestamp, counts, (album == null) ? m.id : album.anchor));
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
            unread_mark.save(outState, current_place.viewId(current_group_id));
        }
    }

    @Override
    public void onActivityCreated(Bundle savedInstanceState)
    {
        super.onActivityCreated(savedInstanceState);
    }

    @Override
    public void onDestroyView()
    {
        // KHANDAQ (ANR, 16.12.2026): the open's read of the log, still to come, is shown nowhere.
        if (open_log != null)
        {
            open_log.drop();
            open_log = null;
        }
        // KHANDAQ (task 19 B): the buttons of this log hear nothing more.
        if (badge_jumps != null)
        {
            badge_jumps.detach();
            badge_jumps = null;
        }
        super.onDestroyView();
    }

    @Override
    public void onAttach(Context context)
    {
        HelperGeneric.logI(TAG, "onAttach(Context)");
        super.onAttach(context);
    }

    @Override
    public void onAttach(Activity activity)
    {
        HelperGeneric.logI(TAG, "onAttach(Activity)");
        super.onAttach(activity);
    }

    @Override
    public void onResume()
    {
        global_showing_anygroupview = true;

        HelperGeneric.logI(TAG, "onResume");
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

        try
        {
            final GroupMessageListActivity mla = (GroupMessageListActivity) getActivity();
            if (mla != null)
            {
                current_group_id = mla.get_current_group_id();
                current_place = mla.get_current_place();
                // KHANDAQ (GRP-16, 12.15; MED-29): the message the gallery went to, of the dossier alone or of this
                // conversation (on_gallery_result, before onResume), brought up by the log loaded below.
                final long landing = mla.take_landing();
                if (landing != ChatGalleryReturn.NONE)
                {
                    land_gallery_message(landing);
                }
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }

        // KHANDAQ (01.12.2026, inbox #104): the load below marks what came while the group was away.
        if (unread_mark != null)
        {
            unread_mark.back();
        }
        // KHANDAQ (#22): load off the UI thread so opening a busy group doesn't freeze older phones.
        // KHANDAQ (testers' ideas, 0.2.67): what came before the group is in front for the first time is read with the
        // log, before the reset of the "new" flags; what comes while it is away is AirAbsence's. KHANDAQ (ANR,
        // 16.12.2026): both on the load's worker (read_log): the main thread asks the database nothing here, and the
        // log the open is reading (OpenLog) is shown once, not read again.
        if ((open_log != null) && open_log.pending())
        {
            open_log.resumed();
        }
        else
        {
            update_all_messages_async(true);
        }
        if (badge_jumps != null)
        {
            badge_jumps.schedule();
            badge_jumps.update();
        }

        if (!is_data_loaded)
        {
            // default is: at bottom
            is_at_bottom = true;
            is_data_loaded = true;
        }

        MainActivity.group_message_list_fragment = this;
    }

    @Override
    public void onPause()
    {
        super.onPause();

        // KHANDAQ: voice playback is global (ChatVoicePlaybackManager) and keeps playing when the
        // user leaves this group — do NOT stop it here anymore (tester report).

        // KHANDAQ (inbox #123): the place the group is left at is kept, while the log shows the group (not the files
        // alone; a search leaves it whole, MSG-13).
        keep_reading_place();
        // KHANDAQ (01.12.2026, inbox #104): what comes from here on until the group is back takes the mark.
        if (unread_mark != null)
        {
            unread_mark.left(listingsView, !group_show_only_files, is_at_bottom);
        }
        // KHANDAQ (task 19 B): what was on the screen until now is seen; nothing more until the group is back.
        if (badge_jumps != null)
        {
            badge_jumps.leaving();
        }
        // KHANDAQ (MED-20, task 35b, docs/LARGE-FILES.md section 11.1): a video asked for that comes while the chat
        // is away is not said to TalkBack once it is back (TheirVideosAskedFor).
        TheirVideosAskedFor.away();
        // KHANDAQ (accessibility A-10): nor is a message that waited to be told; the PIN pauses the group, too.
        speech.stop();

        global_showing_anygroupview = false;
        MainActivity.group_message_list_fragment = null;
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
                    ((GroupMessageListHolder_file_outgoing_state_cancel) vh).DetachedFromWindow(true);
                }
                catch (Exception ignored)
                {
                }
                try
                {
                    final RecyclerView.ViewHolder vh = listingsView.getChildViewHolder(child);
                    ((GroupMessageListHolder_file_incoming_state_cancel) vh).DetachedFromWindow(true);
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

    synchronized void modify_message(final GroupMessage m)
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a row of a whole is drawn as its whole shows now, read off the
        // main thread.
        if ((m != null) && (m.whole_first > 0L))
        {
            final long first = m.whole_first;
            HelperGroup.after_group_row_adds(() -> whole_shown_again(first));
            return;
        }
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    adapter.update_item(m);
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

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): the rows of the whole whose first part's row is firstId drawn again as
     * the log shows them now (GroupWholeShown): one message at its first, or its parts while a part of ours waits, as
     * its place, the members hidden here and the auto-delete leave them. Read on the worker of the adds
     * (HelperGroup.after_group_row_adds), after the rows it handed to the log before, and drawn on the main thread
     * after them; a read of the log under way is read again (GroupWholeShown.again). The list of files holds no text.
     */
    void whole_shown_again(final long firstId)
    {
        final String group = current_group_id;
        final ForumTopicPlace place = current_place;
        if ((group == null) || group_show_only_files || (orma == null))
        {
            return;
        }
        try
        {
            // Its rows wherever they were stored: the later parts of a whole of the history may stand before its
            // first (GroupWholeBook.unbind).
            final List<GroupMessage> rows = orma.selectFromGroupMessage().
                    group_identifierEq(group.toLowerCase()).
                    whole_firstEq(firstId).
                    toList();
            final List<GroupMessage> shown = GroupWholeShown.shown(AutoDeleteGroup.shown(GroupHiddenMembers.shown(
                    place.shownOf(rows), GroupHiddenMembers.keysIn(group))));
            GroupWholeShown.again(group);
            MAIN.post(() -> {
                final GroupMessagelistAdapter shown_in = adapter;
                if ((shown_in == null) || !group.equals(current_group_id))
                {
                    return;
                }
                for (final GroupMessage row : rows)
                {
                    if (!shown.contains(row))
                    {
                        shown_in.remove_item(row);
                    }
                }
                for (final GroupMessage s : shown)
                {
                    if (!shown_in.update_item(s))
                    {
                        shown_in.add_item(s);
                    }
                }
            });
        }
        catch (Exception e)
        {
            Log.i(TAG, "whole_shown_again:EE:" + e.getMessage());
        }
    }

    synchronized void refresh_file_progress_by_hash(final String msgIdHash)
    {
        refresh_file_progress_by_hash(msgIdHash, false);
    }

    /** progressOnly: a step of a transfer under way, see HelperGroup.post_group_file_progress_refresh. */
    synchronized void refresh_file_progress_by_hash(final String msgIdHash, final boolean progressOnly)
    {
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    adapter.refresh_file_progress_by_hash(msgIdHash, progressOnly);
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

    synchronized void add_message(final GroupMessage m)
    {
        // KHANDAQ (accessibility A-10): what TalkBack is told of a member's message, read here, off the main thread
        // (the member's name, an album's caption), and only while a screen reader listens.
        final View list = listingsView;
        final String said = ((list != null) && AirChatSpeech.speaks(m) && AirChatSpeech.listening(list.getContext()))
                            ? AirChatSpeech.words(list.getContext(), m) : null;
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    // KHANDAQ (owner, 29.11): a message sent from here forgets the way back to the replies.
                    if (m.direction == 1)
                    {
                        forget_way_back();
                    }
                    // KHANDAQ (inbox #123): ours, sent from here, puts the log at its end.
                    if (m.direction == 1 && !m.was_synced)
                    {
                        to_the_end_on_send();
                    }
                    final int rows_before = adapter.getItemCount();
                    adapter.add_item(m);
                    // KHANDAQ (inbox #123): one of theirs that comes while the end is not in view is new below; what a
                    // member had kept from before (was_synced) is not new.
                    if ((m.direction == 0) && !m.was_synced && !is_at_bottom
                        && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey))
                    {
                        resume_view.came(m.id);
                        resume_refresh();
                    }
                    // KHANDAQ (01.12.2026, inbox #104): what a phone that was cut off missed comes under its mark.
                    final boolean missed = (unread_mark != null) && unread_mark.follow(listingsView, null);
                    if ((arrival != null) && (adapter.getItemCount() > rows_before))
                    {
                        // KHANDAQ (01.12.2026, #102): only what comes while the group is open and its end in view moves;
                        // what a member had kept from before (was_synced) and what was missed never do.
                        arrival.joined(AirArrival.key(m), AirTranscript.ours(m),
                                       is_at_bottom && isResumed() && !m.was_synced && !missed);
                    }
                    if (missed)
                    {
                        return;
                    }
                    // KHANDAQ (accessibility A-10, WCAG 4.1.3): a member's message that comes while the group is open
                    // is told to TalkBack, whatever part of the log is in view; what was missed is told by its mark.
                    if ((said != null) && (adapter.getItemCount() > rows_before) && isResumed())
                    {
                        speech.came(listingsView, said);
                    }
                    if (is_at_bottom)
                    {
                        listingsView.scrollToPosition(adapter.getItemCount() - 1);
                    }
                    // KHANDAQ (redesign, stage 3b): the jump button keeps the raised ground of the conversation
                    // with one person; it no longer turns red for a message that came while scrolled up.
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

    // KHANDAQ (#22): opening a group read+sorted ALL its messages on the UI thread (onResume), which
    // froze older phones on a busy group. Run the heavy DB read + GroupMessageLayoutHelper sort off
    // the UI thread; only the adapter update touches the main thread. A generation counter drops a
    // stale load if the user re-enters/switches before it finishes. Used only for the open-chat path.
    private static volatile int group_message_load_generation = 0;
    /** Not private only so that a test can wait for the loads it began. */
    static final java.util.concurrent.ExecutorService group_message_load_executor =
            java.util.concurrent.Executors.newSingleThreadExecutor();


    /**
     * KHANDAQ (user request 17.08): keep only the attachments of the selected kind.
     *
     * Voice notes are checked FIRST and excluded from the audio bucket, so "voice" is a separate
     * place to look rather than a duplicate of "audio" — same rule as the 1:1 screen.
     *
     * The context comes from MainActivity, not getContext(): this runs on a background executor
     * where the fragment may already be detached.
     */
    private static java.util.List<GroupMessage> filter_group_attachments_by_kind(
            final java.util.List<GroupMessage> input)
    {
        if ((input == null) || (group_attachment_filter_kind == MessageListFragment.ATTACH_ALL))
        {
            return input;
        }

        final java.util.List<GroupMessage> kept = new java.util.ArrayList<>(input.size());
        for (final GroupMessage m : input)
        {
            if (m == null)
            {
                continue;
            }
            try
            {
                final boolean is_voice = HelperFiletransfer.isGroupVoiceMessage(m);
                final boolean is_audio = HelperFiletransfer.isGroupAudioMessage(MainActivity.context_s, m);

                final boolean take;
                switch (group_attachment_filter_kind)
                {
                    case MessageListFragment.ATTACH_VOICE:
                        take = is_voice;
                        break;
                    case MessageListFragment.ATTACH_AUDIO:
                        take = is_audio && !is_voice;
                        break;
                    case MessageListFragment.ATTACH_FILES:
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
                // A message whose kind cannot be determined stays visible: dropping an attachment on
                // a classification error would hide someone's file with no way to find it again.
                kept.add(m);
            }
        }
        return kept;
    }

    /**
     * KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3): what the log, its search and its files show:
     * the messages of the members hidden here are left out of all of them.
     */
    private java.util.List<GroupMessage> load_group_messages_for_display()
    {
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole stands at its first alone, which shows its words.
        return GroupWholeShown.shown(load_group_messages_not_ended());
    }

    private java.util.List<GroupMessage> load_group_messages_not_ended()
    {
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 8): nor a message past its auto-delete end.
        return AutoDeleteGroup.shown(load_group_messages_of_members_shown());
    }

    private java.util.List<GroupMessage> load_group_messages_of_members_shown()
    {
        return GroupHiddenMembers.shown(load_group_messages_stored(), GroupHiddenMembers.keysIn(current_group_id));
    }

    private java.util.List<GroupMessage> load_group_messages_stored()
    {
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): General or a topic shows its own rows alone, kept of the
        // group's as the log reads them; the group and its feed show every one.
        return current_place.shownOf(load_group_messages_of_group());
    }

    private java.util.List<GroupMessage> load_group_messages_of_group()
    {
        if (group_show_only_files)
        {
            // System messages are never file messages, so the show-system-messages branch does not
            // need repeating here.
            final java.util.List<GroupMessage> files = orma.selectFromGroupMessage().
                    group_identifierEq(current_group_id.toLowerCase()).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    orderBySent_timestampAsc().
                    toList();
            GroupMessageLayoutHelper.sortMessagesForChatDisplay(files);
            return filter_group_attachments_by_kind(files);
        }

        // KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): a search leaves the log whole (ChatSearchSession).
        if (should_show_group_system_messages(current_group_id))
        {
            final java.util.List<GroupMessage> loaded = orma.selectFromGroupMessage().
                    group_identifierEq(current_group_id.toLowerCase()).
                    orderBySent_timestampAsc().
                    toList();
            GroupMessageLayoutHelper.sortMessagesForChatDisplay(loaded);
            return loaded;
        }
        final java.util.List<GroupMessage> loaded = orma.selectFromGroupMessage().
                group_identifierEq(current_group_id.toLowerCase()).
                tox_group_peer_pubkeyNotEq(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY).
                orderBySent_timestampAsc().
                toList();
        // KHANDAQ (task 31, docs/AUTO-DELETE.md section 5.2 rule 3): the lines of our own auto-delete timer stand
        // in the chat while the other lines of the app are hidden.
        loaded.addAll(orma.selectFromGroupMessage().
                group_identifierWithIdEq(current_group_id.toLowerCase()).
                tox_group_peer_pubkeyWithIdEq(TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY).
                message_id_toxEq(AutoDeleteGroup.LINE_MARK).
                toList());
        GroupMessageLayoutHelper.sortMessagesForChatDisplay(loaded);
        return loaded;
    }

    void update_all_messages_async()
    {
        update_all_messages_async(false);
    }

    /**
     * The log read again off the main thread (read_log), then put in the list on it (show_log), unless a newer load
     * began meanwhile. {@code unread}: a return of the group, which reads what is unread first, for its mark.
     */
    void update_all_messages_async(final boolean unread)
    {
        final int loadGen = ++group_message_load_generation;
        group_message_load_executor.execute(new Runnable()
        {
            @Override
            public void run()
            {
                // KHANDAQ (inbox #68): a row the list is given from here on may be written after the read began; it
                // stays when the log comes (GroupMessagelistAdapter.add_list_clear(List, long)).
                final GroupMessagelistAdapter shown = adapter;
                final long readAfter = (shown != null) ? shown.adds_so_far() : 0L;
                final java.util.function.Predicate<GroupMessage> holds = read_holds();
                // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.4): a whole of the group made or undone while the log is read
                // reads it again once it is shown (GroupWholeShown.again).
                final String wholes_of = current_group_id;
                final long wholes = GroupWholeShown.generation(wholes_of);
                final LogRead read = read_log(unread);
                if (read == null)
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
                        if (loadGen != group_message_load_generation)
                        {
                            return; // a newer load superseded this one
                        }
                        show_log(read, readAfter, holds);
                        if (wholes != GroupWholeShown.generation(wholes_of))
                        {
                            update_all_messages_async();
                        }
                    }
                });
            }
        });
    }

    /**
     * A log read (read_log) into the list, then the mark over what was unread and what follows a load of the log
     * (on_log_loaded). The open's log read in time is in the list already. Main thread.
     */
    private void show_log(final LogRead read, final long readAfter,
                          final java.util.function.Predicate<GroupMessage> holds)
    {
        try
        {
            if (!read.drawn)
            {
                if ((read.unread != null) && (unread_mark != null))
                {
                    unread_mark.capture(read.unread);
                }
                // No early clear: the list is shared, see add_list_clear's unchanged-skip.
                adapter.add_list_clear(read.log, readAfter, holds);
            }
            // KHANDAQ (testers' ideas, 0.2.67): back with unread messages and no mark yet.
            final boolean at_unread_line = (unread_mark != null) && unread_mark.place(listingsView, null);
            if (at_unread_line)
            {
                // KHANDAQ (task 19 B): opened at its unread line, as before (decision D1).
                badge_open_pending = false;
            }
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
        on_log_loaded();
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
        // every message of the group a quote can name, a search open or not.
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
     * none: the button goes to the end of the group, as before.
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

    /** KHANDAQ (task 16, stage 3, part 2): the key of this group's own wallpaper, its chat id. */
    private String wallpaper_key()
    {
        final android.app.Activity host = getActivity();
        return AirWallpapers.groupChat(host instanceof GroupMessageListActivity
                                       ? ((GroupMessageListActivity) host).get_current_group_id() : null);
    }

    /** KHANDAQ (GRP-16): what is held for the group's topics was read again: the titles over the runs follow. */
    void topics_read()
    {
        final ForumTopicFeedTitles titles = feed_titles;
        if (titles != null)
        {
            titles.titlesChanged(listingsView);
            if (adapter != null)
            {
                // The sentences TalkBack hears begin with the titles again.
                adapter.notifyDataSetChanged();
            }
        }
    }

    /**
     * KHANDAQ (inbox #123): the key the group's place is kept by, as its pins are (MessagePins). KHANDAQ (GRP-16):
     * each place of a group keeps its own, General the group's of before.
     */
    String resume_key()
    {
        return MessagePins.groupKey(current_place.viewId(current_group_id));
    }

    /** KHANDAQ (inbox #123): the rows of the log for ChatResumeView. */
    private ChatResumeView.Rows resume_rows()
    {
        final GroupMessagelistAdapter shown = adapter;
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
                final GroupMessage m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m == null) ? 0L : m.id;
            }

            @Override
            public long timeAt(final int position)
            {
                final GroupMessage m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m == null) ? 0L : GroupMessageLayoutHelper.effectiveSortTimestampMs(m);
            }

            @Override
            public boolean serviceAt(final int position)
            {
                final GroupMessage m = (shown == null) ? null : shown.getMessageAtPosition(position);
                return (m != null) && TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(m.tox_group_peer_pubkey);
            }
        };
    }

    /** KHANDAQ (inbox #123): the place the group is left at, kept while the log shows the group (section 3). */
    private void keep_reading_place()
    {
        final Context c = getContext();
        final RecyclerView list = listingsView;
        final RecyclerView.LayoutManager manager = (list == null) ? null : list.getLayoutManager();
        if ((c == null) || (adapter == null) || !(manager instanceof LinearLayoutManager) || group_show_only_files)
        {
            return;
        }
        ChatResumeStore.write(MessagePins.prefs(c), resume_key(),
                              ChatResumeView.placeOf(list, (LinearLayoutManager) manager, resume_rows()));
    }

    /**
     * KHANDAQ (inbox #123): opened with nothing unread and no mark to go to, the log stands where the group was left
     * (ChatResumeView.restore); false at its end.
     */
    boolean restore_reading_place()
    {
        final Context c = getContext();
        final RecyclerView list = listingsView;
        final RecyclerView.LayoutManager manager = (list == null) ? null : list.getLayoutManager();
        if ((c == null) || (adapter == null) || !(manager instanceof LinearLayoutManager) || group_show_only_files)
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
     * alone (DESIGN-resume-position.md section 6). A search leaves the log the group (MSG-13).
     */
    boolean down_button_hidden()
    {
        return ChatResumeView.selecting() || group_show_only_files;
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
        final GroupMessagelistAdapter shown = adapter;
        final GroupMessage m = (shown == null) ? null : shown.getMessageAtPosition(position);
        return (m == null) ? null : ReplySwipeCallback.messageKey(m.id, m);
    }

    /**
     * KHANDAQ (inbox #67, 04.12.2026): the rows a log read now, as load_group_messages_for_display() reads it, holds:
     * the files of the kind chosen, or every one (a search leaves the log whole, MSG-13). A row a load keeps passes it,
     * as the rows the load read did.
     */
    private java.util.function.Predicate<GroupMessage> read_holds()
    {
        // KHANDAQ (GRP-16): of the place on screen alone, as the log reads it (load_group_messages_stored).
        final ForumTopicPlace place = current_place;
        if (group_show_only_files)
        {
            return m -> (m != null) && (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value) && place.shows(m.forum_topic)
                        && !filter_group_attachments_by_kind(java.util.Collections.singletonList(m)).isEmpty();
        }
        return place.showsEveryRow() ? (m -> true) : (m -> (m != null) && place.shows(m.forum_topic));
    }

    /**
     * KHANDAQ (inbox #115): the list of files leaves messages out (load_group_messages_for_display); a search does not
     * (MSG-13).
     */
    static boolean shows_whole_log()
    {
        return !group_show_only_files;
    }

    /** KHANDAQ (MSG-13): the messages the log holds, the oldest first, for the search (ChatSearchSession). */
    java.util.List<GroupMessage> search_messages()
    {
        final GroupMessagelistAdapter shown = adapter;
        return (shown == null) ? new java.util.ArrayList<>() : shown.items_snapshot();
    }

    /**
     * KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): the message a search stands at comes to the middle of the log
     * and glows, as the message a tap on a quote brings up: its row, or the row that shows it (a caption's photo, an
     * album's anchor). The log holds the whole group.
     */
    void bring_up_search_match(final long id)
    {
        final GroupMessagelistAdapter shown = adapter;
        if ((shown == null) || (listingsView == null))
        {
            return;
        }
        ReplyTargetJump.show(listingsView, shown.shown_position_of_id(id));
    }

    /** KHANDAQ (MSG-13): the rows highlight the places of {@code query}, null for none, drawn again for it. */
    void search_highlight(@Nullable final String query)
    {
        group_search_messages_text = query;
        if (adapter != null)
        {
            adapter.redraw_for_query();
        }
    }

    /** KHANDAQ (MSG-13): the log changed and settled: an open search looks again (GroupMessageListActivity). */
    private void search_log_changed()
    {
        final Activity host = getActivity();
        if (host instanceof GroupMessageListActivity)
        {
            ((GroupMessageListActivity) host).chatSearchLogChanged();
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

    /**
     * KHANDAQ (MED-29; GRP-16, docs/DESIGN-group-topics.md 12.15 rule 51): the message the gallery went to, in the log
     * as it is laid out: brought up, or said not here. General and a topic show their own rows: one whose log does not
     * hold it, another place of the group opens at it on this screen (ForumTopicScreens.openGalleryMessage); one of
     * this place, or not on this device, is said not here.
     */
    private void land_gallery(final long id)
    {
        final Activity screen = getActivity();
        final ForumTopicPlace place = current_place;
        if ((screen == null) || place.showsEveryRow() || (gallery_log.positionOf(id) >= 0))
        {
            ChatGalleryReturn.land(id, gallery_log);
            return;
        }
        ForumTopicScreens.openGalleryMessage(screen, current_group_id, place, id, gallery_log::notInChat);
    }

    /** A load is in the list. */
    void on_log_loaded()
    {
        // KHANDAQ (MED-29): the message the gallery went to, once laid out, as a search brings its match up.
        final long landing = gallery_landing;
        if ((landing != ChatGalleryReturn.NONE) && (listingsView != null))
        {
            gallery_landing = ChatGalleryReturn.NONE;
            listingsView.post(() -> land_gallery(landing));
        }
        // KHANDAQ (task 19 B): opened with nothing unread, the group stands at its first mention or reaction.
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
     * KHANDAQ (wave 1, 30.11.2026): the plate over the log shows the message the group has pinned (AirPinnedMessageBar),
     * from the log or, when a page or a search leaves it out, from the database; a message that is gone takes its pin
     * with it. Main thread.
     */
    void refresh_pinned_bar()
    {
        final GroupMessagelistAdapter shown = adapter;
        // KHANDAQ (GRP-16, decision 7): a topic's own pin over a topic; the group's over General, the group and its
        // feed.
        AirPinnedMessageBar.bind(getView(), listingsView, MessagePins.groupKey(current_place.chatId(current_group_id)),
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
                                         final GroupMessage m = (shown == null) ? null
                                                                                : shown.getMessageAtPosition(position);
                                         return (m == null) ? MessagePins.NONE : m.id;
                                     }

                                     @Override
                                     public String wordsOf(final long id) throws MessagePins.NotRead
                                     {
                                         final GroupMessage m = pinned_message(shown, id);
                                         if (m == null)
                                         {
                                             return null;
                                         }
                                         // KHANDAQ (inbox #153): a photo or a video with a caption by its
                                         // caption, as its bubble shows it (design/DESIGN.md, Pinned messages).
                                         final String caption = (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                                                                ? pinned_caption(getContext(), shown, m) : null;
                                         // A service line in its words, through no parser (#450, NAMES.md 6.1).
                                         final String words = (caption != null) ? caption
                                                              : (m.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value)
                                                              ? ChatMediaHelper.groupMessageMediaDisplayLabel(getContext(), m)
                                                              : GroupMessageLayoutHelper.plainTextForMessage(
                                                                      getContext(), m);
                                         return (words == null) ? "" : words;
                                     }
                                 });
    }

    /**
     * KHANDAQ (inbox #153): the caption the log shows under the photo or the video {@code file}, or under the album it is
     * an item of; null for none, and for a picture the log does not hold.
     */
    @Nullable
    static String pinned_caption(final Context context, @Nullable final GroupMessagelistAdapter shown, final GroupMessage file)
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
        final GroupMessage caption = shown.pictureCaptionOf(file);
        return (caption == null) ? null : MediaAlbumUi.shownText(context, caption);
    }

    /**
     * The message {@code id}, from the log when it holds it, else from the database; null when it is gone.
     *
     * @throws MessagePins.NotRead KHANDAQ (docs/KEEP-HISTORY.md, H1): when the database did not read it.
     */
    static GroupMessage pinned_message(final GroupMessagelistAdapter shown, final long id) throws MessagePins.NotRead
    {
        for (int i = 0; (shown != null) && (i < shown.getItemCount()); i++)
        {
            final GroupMessage m = shown.getMessageAtPosition(i);
            if ((m != null) && (m.id == id))
            {
                return m;
            }
        }
        if (orma == null)
        {
            // The database is not open: nothing is known to be gone.
            final GroupMessage unknown = new GroupMessage();
            unknown.id = id;
            return unknown;
        }
        final List<GroupMessage> rows;
        try
        {
            rows = orma.selectFromGroupMessage().idEq(id).toListOrFail();
        }
        catch (java.sql.SQLException e)
        {
            throw new MessagePins.NotRead(e);
        }
        return rows.isEmpty() ? null : rows.get(0);
    }
}
