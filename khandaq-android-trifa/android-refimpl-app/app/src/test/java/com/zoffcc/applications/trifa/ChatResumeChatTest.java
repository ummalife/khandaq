package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.l4digital.fastscroll.FastScrollRecyclerView;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #123): the two message lists keep the place a chat is left at and open there again
 * (docs/DESIGN-resume-position.md, the glue of section 8): a chat left in the middle, another opened, the first opened
 * again stands at the same message at the same offset; a message that went gives its place to the one before; a chat
 * gone keeps none; the button down counts the new messages of others below until they are seen. The chats are their
 * fragments with a list of their kind on no screen, laid out as the app lays them out (AirArrival.LogLayout, from the
 * end), a row of a fixed height per message.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatResumeChatTest
{
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String OTHER = "E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5E5EEEE0005";
    private static final String GROUP = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    private static final String PEER = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final long T = 1_795_870_000_000L;
    private static final long MINUTE = 60_000L;
    private static final int WIDTH = 400;
    private static final int ROW = 100;
    private static final int HEIGHT = 8 * ROW;

    private Context context;
    private SharedPreferences prefs;
    private boolean directAtTheEnd;
    private boolean groupAtTheEnd;
    private String directSearch;
    private boolean directFiles;
    private String groupSearch;
    private boolean groupFiles;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private Handler appHandler;

    @Before
    public void chatsOfTheirOwn()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = MessagePins.prefs(context);
        prefs.edit().clear().commit();
        directAtTheEnd = MessageListFragment.is_at_bottom;
        groupAtTheEnd = GroupMessageListFragment.is_at_bottom;
        directSearch = MessageListFragment.search_messages_text;
        directFiles = MessageListFragment.show_only_files;
        groupSearch = GroupMessageListFragment.group_search_messages_text;
        groupFiles = GroupMessageListFragment.group_show_only_files;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        appHandler = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        ChatResumeView.setSelecting(false);
        MessageListFragment.search_messages_text = null;
        MessageListFragment.show_only_files = false;
        GroupMessageListFragment.group_search_messages_text = null;
        GroupMessageListFragment.group_show_only_files = false;
        ChatResumeStore.opened(MessagePins.directKey(PERSON));
        ChatResumeStore.opened(MessagePins.directKey(OTHER));
        ChatResumeStore.opened(MessagePins.groupKey(GROUP));
    }

    @After
    public void theAppsStateBack()
    {
        MessageListFragment.is_at_bottom = directAtTheEnd;
        GroupMessageListFragment.is_at_bottom = groupAtTheEnd;
        MessageListFragment.search_messages_text = directSearch;
        MessageListFragment.show_only_files = directFiles;
        GroupMessageListFragment.group_search_messages_text = groupSearch;
        GroupMessageListFragment.group_show_only_files = groupFiles;
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        MainActivity.main_handler_s = appHandler;
        ChatResumeView.setSelecting(false);
        prefs.edit().clear().commit();
    }

    /** Glue g1: left in the middle, another chat opened, opened again: the same message at the same offset. */
    @Test
    public void a_chat_left_in_the_middle_opens_there_again_after_another()
    {
        final List<Message> log = directLog(200, -1);
        final MessageListFragment first = directChat(PERSON, log);
        place(first.listingsView, 119, -30);
        first.onPause();
        final AirResume.Place kept = ChatResumeStore.read(prefs, MessagePins.directKey(PERSON));
        assertFalse(kept.atEnd);
        assertEquals("120", kept.anchor);
        assertEquals(-30 / density(), kept.offset, 0.06);
        assertEquals(T + 119 * MINUTE, kept.time);

        // Another chat, left at its end, keeps nothing and leaves the first one's place alone.
        final MessageListFragment other = directChat(OTHER, directLog(30, -1));
        other.onPause();
        assertTrue(ChatResumeStore.read(prefs, MessagePins.directKey(OTHER)).atEnd);

        // Opened again with nothing unread, once its log is in: at message 120, its top 30 above the top.
        final MessageListFragment again = directChat(PERSON, directLog(200, -1));
        assertTrue(ReplyTargetJump.showsTheEnd(layoutOf(again.listingsView)));
        again.on_log_loaded();
        lay(again.listingsView);
        assertEquals(-30, topOf(again.listingsView, 119));
        assertFalse(ReplyTargetJump.showsTheEnd(layoutOf(again.listingsView)));
    }

    /** Glue g2 (case o9): the anchor went: the newest message before it, at the same offset. */
    @Test
    public void a_place_whose_message_went_opens_at_the_one_before()
    {
        final MessageListFragment first = directChat(PERSON, directLog(200, -1));
        place(first.listingsView, 119, -30);
        first.onPause();

        final MessageListFragment again = directChat(PERSON, directLog(200, 120));
        assertTrue(again.restore_reading_place());
        lay(again.listingsView);
        // Message 119 stands at 118 in a log without 120.
        assertEquals(119L, again.adapter.getMessageAtPosition(118).id);
        assertEquals(-30, topOf(again.listingsView, 118));
    }

    /** Case o10: nothing of the chat is as old as the anchor: the end, and the place goes. */
    @Test
    public void a_place_older_than_every_message_left_opens_at_the_end_and_goes()
    {
        ChatResumeStore.write(prefs, MessagePins.directKey(PERSON), AirResume.Place.anchor("5", -12, T - MINUTE));
        final MessageListFragment again = directChat(PERSON, directLog(200, 5));
        assertFalse(again.restore_reading_place());
        assertTrue(ChatResumeStore.read(prefs, MessagePins.directKey(PERSON)).atEnd);
    }

    /** Section 3: a log that shows something else than the chat (a search, the files alone) writes no place. */
    @Test
    public void a_search_or_the_files_alone_write_no_place()
    {
        final MessageListFragment first = directChat(PERSON, directLog(200, -1));
        place(first.listingsView, 119, -30);
        MessageListFragment.show_only_files = true;
        first.onPause();
        MessageListFragment.show_only_files = false;
        assertTrue(ChatResumeStore.read(prefs, MessagePins.directKey(PERSON)).atEnd);
    }

    /** Section 5: a chat gone takes its place along, and its log, closing after, writes none until it opens again. */
    @Test
    public void a_chat_gone_keeps_no_place_until_it_is_opened_again()
    {
        final String key = MessagePins.directKey(PERSON);
        final MessageListFragment first = directChat(PERSON, directLog(200, -1));
        place(first.listingsView, 119, -30);
        first.onPause();
        assertFalse(ChatResumeStore.read(prefs, key).atEnd);

        ChatResumeStore.chatGone(prefs, key);
        assertTrue(ChatResumeStore.read(prefs, key).atEnd);
        first.onPause();
        assertTrue(ChatResumeStore.read(prefs, key).atEnd);

        ChatResumeStore.opened(key);
        first.onPause();
        assertEquals("120", ChatResumeStore.read(prefs, key).anchor);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): each place of a group keeps its own, General the group's of
     * before; the group gone takes the places of its topics and of its feed along, and none of them is written until a
     * place of the group opens again. Another group's stay.
     */
    @Test
    public void a_group_gone_takes_the_places_of_its_topics_and_its_feed_along()
    {
        final String group = MessagePins.groupKey(GROUP);
        final String lessons = MessagePins.groupKey(GROUP + "#91afa260d5159acd");
        final String feed = MessagePins.groupKey(GROUP + "#*");
        final String other = MessagePins.groupKey("ffff".repeat(16) + "#91afa260d5159acd");
        ChatResumeStore.opened(lessons);
        ChatResumeStore.opened(feed);
        ChatResumeStore.opened(other);
        ChatResumeStore.write(prefs, group, AirResume.Place.anchor("71", -12, T));
        ChatResumeStore.write(prefs, lessons, AirResume.Place.anchor("80", -6, T + MINUTE));
        ChatResumeStore.write(prefs, feed, AirResume.Place.anchor("90", 0, T + 2 * MINUTE));
        ChatResumeStore.write(prefs, other, AirResume.Place.anchor("5", 0, T));
        assertEquals("71", ChatResumeStore.read(prefs, group).anchor);
        assertEquals("80", ChatResumeStore.read(prefs, lessons).anchor);
        assertEquals("90", ChatResumeStore.read(prefs, feed).anchor);

        ChatResumeStore.chatGone(prefs, group);
        assertTrue(ChatResumeStore.read(prefs, group).atEnd);
        assertTrue(ChatResumeStore.read(prefs, lessons).atEnd);
        assertTrue(ChatResumeStore.read(prefs, feed).atEnd);
        assertEquals("5", ChatResumeStore.read(prefs, other).anchor);
        // A topic of it, closing after, writes nothing while it is gone ...
        ChatResumeStore.write(prefs, lessons, AirResume.Place.anchor("81", 0, T));
        assertTrue(ChatResumeStore.read(prefs, lessons).atEnd);
        // ... until it opens again, which is its group open again.
        ChatResumeStore.opened(lessons);
        ChatResumeStore.write(prefs, lessons, AirResume.Place.anchor("81", 0, T));
        assertEquals("81", ChatResumeStore.read(prefs, lessons).anchor);
        ChatResumeStore.write(prefs, group, AirResume.Place.anchor("72", 0, T));
        assertEquals("72", ChatResumeStore.read(prefs, group).anchor);
    }

    /** The store keeps a place across a restart of the app (decision R1) and reads nothing damaged. */
    @Test
    public void a_place_is_kept_across_a_restart()
    {
        final MemoryPreferences before = new MemoryPreferences();
        final String key = MessagePins.groupKey(GROUP);
        ChatResumeStore.write(before, key, AirResume.Place.anchor("812", -12.5, T + 42));
        final MemoryPreferences after = new MemoryPreferences();
        after.values.putAll(before.values);
        assertEquals(AirResume.Place.anchor("812", -12.5, T + 42), ChatResumeStore.read(after, key));
        assertTrue(ChatResumeStore.read(after, MessagePins.groupKey("ffff")).atEnd);

        after.edit().putString(ChatResumeStore.placeKey(key), "812,not a time,-12").commit();
        assertTrue(ChatResumeStore.read(after, key).atEnd);
        // The end forgets it.
        ChatResumeStore.write(before, key, AirResume.Place.END);
        assertFalse(before.values.containsKey(ChatResumeStore.placeKey(key)));
    }

    /** Glue g1 for a group: left in the middle, opened again at the same message at the same offset. */
    @Test
    public void a_group_left_in_the_middle_opens_there_again()
    {
        final GroupMessageListFragment first = groupChat(groupLog(150));
        place(first.listingsView, 70, -45);
        first.onPause();
        final AirResume.Place kept = ChatResumeStore.read(prefs, MessagePins.groupKey(GROUP));
        assertEquals("71", kept.anchor);

        final GroupMessageListFragment again = groupChat(groupLog(150));
        again.on_log_loaded();
        lay(again.listingsView);
        assertEquals(-45, topOf(again.listingsView, 70));
    }

    /**
     * Section 6: the button down counts the new messages of others below not seen yet, says the count, and shows
     * none on the way back to a reply; one seen goes from the count, and the end clears it.
     */
    @Test
    public void the_button_down_counts_the_new_messages_below_until_seen()
    {
        final MessageListFragment chat = directChat(PERSON, directLog(200, -1));
        place(chat.listingsView, 100, 0);
        final ChatResumeView view = chat.resume_view;
        view.came(196);
        view.came(197);
        final View button = new View(words());
        final TextView badge = new TextView(words());
        view.show(button, badge, false, true);
        assertEquals(View.VISIBLE, badge.getVisibility());
        assertEquals("2", badge.getText().toString());
        assertEquals("To the latest messages, new: 2", button.getContentDescription().toString());

        view.show(button, badge, true, true);
        assertEquals(View.GONE, badge.getVisibility());

        // Message 196 comes into view at the foot (rows 188 to 195 show), 197 not yet: one is left.
        place(chat.listingsView, 188, 0);
        assertTrue(view.seen(chat.listingsView, layoutOf(chat.listingsView), resumeRows(chat.adapter)));
        assertEquals(1, view.count());
        view.show(button, badge, false, true);
        assertEquals("1", badge.getText().toString());

        view.clear();
        view.show(button, badge, false, true);
        assertEquals(View.GONE, badge.getVisibility());
        assertEquals("To the latest messages", button.getContentDescription().toString());
    }

    /**
     * Section 6: the down button hides while the log shows something else than the chat (Select, the files alone), and
     * comes back above the end without them; at the end its own fade has it. KHANDAQ (MSG-13): a search leaves the log
     * the chat, and the button stays.
     */
    @Test
    public void the_down_button_hides_in_select_and_the_files_alone_and_not_under_a_search()
    {
        final MessageListFragment chat = directChat(PERSON, directLog(200, -1));
        final GroupMessageListFragment group = groupChat(groupLog(50));
        assertFalse(chat.down_button_hidden());
        assertFalse(group.down_button_hidden());

        ChatResumeView.setSelecting(true);
        assertTrue(chat.down_button_hidden());
        assertTrue(group.down_button_hidden());
        ChatResumeView.setSelecting(false);
        assertFalse(chat.down_button_hidden());

        MessageListFragment.show_only_files = true;
        assertTrue(chat.down_button_hidden());
        MessageListFragment.show_only_files = false;
        GroupMessageListFragment.group_show_only_files = true;
        assertTrue(group.down_button_hidden());
        GroupMessageListFragment.group_show_only_files = false;
        MessageListFragment.search_messages_text = "folder";
        assertFalse(chat.down_button_hidden());
        MessageListFragment.search_messages_text = null;
        GroupMessageListFragment.group_search_messages_text = "folder";
        assertFalse(group.down_button_hidden());
        GroupMessageListFragment.group_search_messages_text = null;

        final View button = new View(context);
        button.setVisibility(View.VISIBLE);
        ChatResumeView.placeButton(button, false, true);
        assertEquals(View.INVISIBLE, button.getVisibility());
        // At the end, back from a search: it stays away.
        ChatResumeView.placeButton(button, true, false);
        assertEquals(View.INVISIBLE, button.getVisibility());
        // Above the end: it is back, whole.
        button.setScaleX(0f);
        ChatResumeView.placeButton(button, false, false);
        assertEquals(View.VISIBLE, button.getVisibility());
        assertEquals(1f, button.getScaleX(), 0f);

        // The badge goes with the button.
        final TextView badge = new TextView(words());
        chat.resume_view.came(199);
        chat.resume_view.show(null, badge, false, !chat.down_button_hidden());
        assertEquals(View.VISIBLE, badge.getVisibility());
        ChatResumeView.setSelecting(true);
        chat.resume_view.show(null, badge, false, !chat.down_button_hidden());
        assertEquals(View.GONE, badge.getVisibility());
    }

    /** Section 3: a message sent from here, while the log is above its end, puts it at its end; theirs does not. */
    @Test
    public void a_message_sent_above_the_end_puts_the_log_at_its_end()
    {
        final List<Message> log = directLog(200, -1);
        final MessageListFragment chat = directChat(PERSON, log);
        place(chat.listingsView, 100, 0);
        MessageListFragment.is_at_bottom = false;

        chat.add_message(directMessage(201, 0, T + 200 * MINUTE), true, false);
        ShadowLooper.idleMainLooper();
        lay(chat.listingsView);
        assertFalse(ReplyTargetJump.showsTheEnd(layoutOf(chat.listingsView)));
        assertFalse(MessageListFragment.is_at_bottom);
        assertEquals(1, chat.resume_view.count());

        chat.add_message(directMessage(202, 1, T + 201 * MINUTE), true, false);
        ShadowLooper.idleMainLooper();
        lay(chat.listingsView);
        assertTrue(ReplyTargetJump.showsTheEnd(layoutOf(chat.listingsView)));
        assertTrue(MessageListFragment.is_at_bottom);
        assertEquals(0, chat.resume_view.count());
    }

    /** The same in a group; what a member kept from before (was_synced) moves nothing. */
    @Test
    public void a_message_sent_in_a_group_above_the_end_puts_the_log_at_its_end()
    {
        final GroupMessageListFragment group = groupChat(groupLog(150));
        place(group.listingsView, 60, 0);
        GroupMessageListFragment.is_at_bottom = false;

        final GroupMessage kept = groupMessage(151, 1, T + 150 * MINUTE);
        kept.was_synced = true;
        group.add_message(kept);
        ShadowLooper.idleMainLooper();
        lay(group.listingsView);
        assertFalse(ReplyTargetJump.showsTheEnd(layoutOf(group.listingsView)));
        assertFalse(GroupMessageListFragment.is_at_bottom);

        group.add_message(groupMessage(152, 1, T + 151 * MINUTE));
        ShadowLooper.idleMainLooper();
        lay(group.listingsView);
        assertTrue(ReplyTargetJump.showsTheEnd(layoutOf(group.listingsView)));
        assertTrue(GroupMessageListFragment.is_at_bottom);
    }

    // ---- the chats ----

    private static Message directMessage(final long id, final int direction, final long sent)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = direction;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = sent + 400;
        m.text = "Words " + id;
        return m;
    }

    private static GroupMessage groupMessage(final long id, final int direction, final long sent)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.direction = direction;
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = PEER;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = sent + 600;
        m.text = "Group words " + id;
        return m;
    }

    /** The words of the button (strings_air.xml), which the resources of a unit test do not hold. */
    private Context words()
    {
        final Resources real = context.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                if (id == R.string.air_chat_jump_latest_new)
                {
                    return "To the latest messages, new: %1$s";
                }
                return (id == R.string.air_chat_jump_latest) ? "To the latest messages" : super.getString(id);
            }
        };
        return new ContextWrapper(context)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private float density()
    {
        return context.getResources().getDisplayMetrics().density;
    }

    /** A conversation of count messages a minute apart, ids 1 to count, without the one of id gone (-1: none). */
    private static List<Message> directLog(final int count, final long gone)
    {
        final List<Message> log = new ArrayList<>();
        for (int i = 1; i <= count; i++)
        {
            if (i == gone)
            {
                continue;
            }
            final Message m = new Message();
            m.id = i;
            m.direction = i % 2;
            m.tox_friendpubkey = PERSON;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = T + (i - 1) * MINUTE;
            m.rcvd_timestamp = m.sent_timestamp + 400;
            m.text = "Words " + i;
            log.add(m);
        }
        return log;
    }

    private static List<GroupMessage> groupLog(final int count)
    {
        final List<GroupMessage> log = new ArrayList<>();
        for (int i = 1; i <= count; i++)
        {
            final GroupMessage m = new GroupMessage();
            m.id = i;
            m.direction = 0;
            m.group_identifier = GROUP;
            m.tox_group_peer_pubkey = PEER;
            m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = T + (i - 1) * MINUTE;
            m.rcvd_timestamp = m.sent_timestamp + 600;
            m.text = "Group words " + i;
            log.add(m);
        }
        return log;
    }

    private MessageListFragment directChat(final String person, final List<Message> shown)
    {
        final MessageListFragment chat = new MessageListFragment()
        {
            @Override
            public Context getContext()
            {
                return context;
            }

            @Override
            String resume_key()
            {
                return MessagePins.directKey(person);
            }
        };
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(shown))
        {
            @Override
            public int getItemViewType(final int position)
            {
                return 0;
            }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(final ViewGroup parent, final int viewType)
            {
                return row();
            }

            @Override
            public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position)
            {
            }
        };
        chat.listingsView = list(chat.adapter);
        MainActivity.message_list_fragment = chat;
        return chat;
    }

    private GroupMessageListFragment groupChat(final List<GroupMessage> shown)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment()
        {
            @Override
            public Context getContext()
            {
                return context;
            }
        };
        group.current_group_id = GROUP;
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(shown))
        {
            @Override
            public int getItemViewType(final int position)
            {
                return 0;
            }

            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(final ViewGroup parent, final int viewType)
            {
                return row();
            }

            @Override
            public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position)
            {
            }
        };
        group.listingsView = list(group.adapter);
        MainActivity.group_message_list_fragment = group;
        return group;
    }

    private static ChatResumeView.Rows resumeRows(final MessagelistAdapter adapter)
    {
        return new ChatResumeView.Rows()
        {
            @Override
            public int count()
            {
                return adapter.getItemCount();
            }

            @Override
            public long idAt(final int position)
            {
                return adapter.getMessageAtPosition(position).id;
            }

            @Override
            public long timeAt(final int position)
            {
                return adapter.getMessageAtPosition(position).sent_timestamp;
            }

            @Override
            public boolean serviceAt(final int position)
            {
                return false;
            }
        };
    }

    private RecyclerView.ViewHolder row()
    {
        final FrameLayout row = new FrameLayout(context);
        row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
        return new RecyclerView.ViewHolder(row)
        {
        };
    }

    private FastScrollRecyclerView list(final RecyclerView.Adapter<?> adapter)
    {
        // As the chats' tests lay out their list (ReplyTargetSearchTest.standIns: what the fast scroller asks for).
        final FastScrollRecyclerView list = new FastScrollRecyclerView(ReplyTargetSearchTest.standIns(context));
        final AirArrival.LogLayout layout = new AirArrival.LogLayout(context);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.setAdapter(adapter);
        lay(list);
        return list;
    }

    private static LinearLayoutManager layoutOf(final RecyclerView list)
    {
        return (LinearLayoutManager) list.getLayoutManager();
    }

    /** The person scrolled the log so the row at position stands with its top at top. */
    private static void place(final RecyclerView list, final int position, final int top)
    {
        layoutOf(list).scrollToPositionWithOffset(position, top);
        lay(list);
        assertEquals(top, topOf(list, position));
    }

    private static int topOf(final RecyclerView list, final int position)
    {
        final View row = layoutOf(list).findViewByPosition(position);
        assertNotNull("row " + position + " is laid out", row);
        return layoutOf(list).getDecoratedTop(row);
    }

    private static void lay(final RecyclerView list)
    {
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT);
    }
}
