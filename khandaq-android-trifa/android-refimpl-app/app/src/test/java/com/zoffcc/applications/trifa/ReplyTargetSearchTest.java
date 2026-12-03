package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.l4digital.fastscroll.FastScrollRecyclerView;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #46, under a search): with the chat's search open the list holds only the messages with its words.
 * The reply on screen has them, the message it quotes mostly not, and the tap on its quote said "The quoted message is
 * not in this chat" of a message that is. Now the search closes, and once the whole log is in, the message comes to
 * the middle; the hint stays for a message the whole log does not hold either.
 * <p>
 * The chats' fragments here have their own adapters and a list of their kind, on no screen; a unit test has no
 * database, so a load of the log is put in the list as update_all_messages puts it (the adapter, then on_log_loaded).
 * Where a jump goes is where the list is asked to glide (ReplyTargetJump.show).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplyTargetSearchTest
{
    private static final String ME = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001";
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String PEER_X = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String PEER_Y = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final long T = 1_795_870_000_000L;
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24L * 60L * MINUTE;
    /** The hint as values/strings.xml has it (chat_reply_target_missing). */
    private static final String HINT = "This message is not on this device";

    private Context context;
    private Context standIns;

    private String directSearch;
    private boolean directFiles;
    private String groupSearch;
    private boolean groupFiles;
    private Context appContext;
    private Handler appHandler;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private String ownToxId;
    private boolean directOnScreen;
    private boolean groupOnScreen;

    @Before
    public void aChatOfItsOwn()
    {
        context = ApplicationProvider.getApplicationContext();
        standIns = standIns(context);

        directSearch = MessageListFragment.search_messages_text;
        directFiles = MessageListFragment.show_only_files;
        groupSearch = GroupMessageListFragment.group_search_messages_text;
        groupFiles = GroupMessageListFragment.group_show_only_files;
        appContext = MainActivity.context_s;
        appHandler = MainActivity.main_handler_s;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        ownToxId = TRIFAGlobals.global_my_toxid;
        directOnScreen = TRIFAGlobals.global_showing_messageview;
        groupOnScreen = TRIFAGlobals.global_showing_anygroupview;

        MessageListFragment.search_messages_text = null;
        MessageListFragment.show_only_files = false;
        GroupMessageListFragment.group_search_messages_text = null;
        GroupMessageListFragment.group_show_only_files = false;
        // With no chat screen up, the hint under the field comes as a toast (AirComposerNotice.say).
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        // Our Tox ID: our key, then the nospam and the checksum.
        TRIFAGlobals.global_my_toxid = ME + "0011223344AB";
    }

    @After
    public void theAppsStateBack()
    {
        MessageListFragment.search_messages_text = directSearch;
        MessageListFragment.show_only_files = directFiles;
        GroupMessageListFragment.group_search_messages_text = groupSearch;
        GroupMessageListFragment.group_show_only_files = groupFiles;
        MainActivity.context_s = appContext;
        MainActivity.main_handler_s = appHandler;
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        TRIFAGlobals.global_my_toxid = ownToxId;
        TRIFAGlobals.global_showing_messageview = directOnScreen;
        TRIFAGlobals.global_showing_anygroupview = groupOnScreen;
    }

    // ---- a chat with one person -------------------------------------------------------------------------------------

    @Test
    public void a_chat_with_one_person_closes_its_search_for_the_quote_and_jumps_once_the_whole_log_is_in()
    {
        final List<Message> log = directLog();
        MessageListFragment.search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(searched(log, "tea"), jumps);
        assertEquals(2, chat.adapter.getItemCount());

        chat.scrollToReplyTarget(quoteOfTheDates());
        settle();
        // The search is closed: the next load is the whole log. Until it is in, nothing jumps and nothing is said.
        assertNull(MessageListFragment.search_messages_text);
        assertTrue(jumps.targets.isEmpty());
        assertFalse(ShadowToast.showedToast(HINT));

        putInTheList(chat, log);
        assertTrue("after the list's layout", jumps.targets.isEmpty());
        settle();
        assertEquals(Collections.singletonList(2), jumps.targets);
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void a_chat_with_one_person_says_a_message_its_whole_log_does_not_hold_is_not_in_it()
    {
        final List<Message> log = directLog();
        MessageListFragment.search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(searched(log, "tea"), jumps);

        chat.scrollToReplyTarget(quoteOfAMessageLongGone());
        settle();
        // Not yet: the whole log may hold it.
        assertNull(MessageListFragment.search_messages_text);
        assertFalse(ShadowToast.showedToast(HINT));

        putInTheList(chat, log);
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertTrue(jumps.targets.isEmpty());
    }

    @Test
    public void without_a_search_the_tap_in_a_chat_with_one_person_is_as_it_was()
    {
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);

        // At once, with no load to wait for.
        chat.scrollToReplyTarget(quoteOfTheDates());
        assertEquals(Collections.singletonList(2), jumps.targets);
        chat.scrollToReplyTarget(quoteOfAMessageLongGone());
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertNull(MessageListFragment.search_messages_text);

        // Neither tap waits: a load that comes later makes no tap again.
        ShadowToast.reset();
        putInTheList(chat, directLog());
        settle();
        assertEquals(Collections.singletonList(2), jumps.targets);
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void a_quote_whose_message_the_search_kept_jumps_at_once_and_the_search_stays()
    {
        MessageListFragment.search_messages_text = "dates";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(searched(directLog(), "dates"), jumps);

        chat.scrollToReplyTarget(quoteOfTheDates());
        assertEquals(Collections.singletonList(0), jumps.targets);
        assertEquals("dates", MessageListFragment.search_messages_text);
    }

    @Test
    public void a_chat_left_while_its_whole_log_comes_jumps_nowhere_and_says_nothing()
    {
        final List<Message> log = directLog();
        MessageListFragment.search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(searched(log, "tea"), jumps);

        chat.scrollToReplyTarget(quoteOfAMessageLongGone());
        chat.onPause();
        putInTheList(chat, log);
        settle();
        assertTrue(jumps.targets.isEmpty());
        assertFalse(ShadowToast.showedToast(HINT));
    }

    // ---- a group ----------------------------------------------------------------------------------------------------

    @Test
    public void a_group_closes_its_search_for_the_quote_and_jumps_once_the_whole_log_is_in()
    {
        final List<GroupMessage> log = groupLog();
        GroupMessageListFragment.group_search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(searchedGroup(log, "tea"), jumps);
        assertEquals(3, group.adapter.getItemCount());

        group.scrollToReplyTarget(quoteOfMaghrib());
        settle();
        assertNull(GroupMessageListFragment.group_search_messages_text);
        assertTrue(jumps.targets.isEmpty());
        assertFalse(ShadowToast.showedToast(HINT));

        putInTheList(group, log);
        settle();
        assertEquals(Collections.singletonList(1), jumps.targets);
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void a_group_says_a_message_its_whole_log_does_not_hold_is_not_in_it()
    {
        final List<GroupMessage> log = groupLog();
        GroupMessageListFragment.group_search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(searchedGroup(log, "tea"), jumps);

        group.scrollToReplyTarget(quoteOfAMessageBeforeWeJoined());
        settle();
        assertNull(GroupMessageListFragment.group_search_messages_text);
        assertFalse(ShadowToast.showedToast(HINT));

        putInTheList(group, log);
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertTrue(jumps.targets.isEmpty());
    }

    @Test
    public void without_a_search_the_tap_in_a_group_is_as_it_was()
    {
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(groupLog(), jumps);

        group.scrollToReplyTarget(quoteOfMaghrib());
        assertEquals(Collections.singletonList(1), jumps.targets);
        group.scrollToReplyTarget(quoteOfAMessageBeforeWeJoined());
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertNull(GroupMessageListFragment.group_search_messages_text);

        ShadowToast.reset();
        putInTheList(group, groupLog());
        settle();
        assertEquals(Collections.singletonList(1), jumps.targets);
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void a_second_tap_while_the_whole_log_comes_is_the_one_looked_for_in_it()
    {
        final List<GroupMessage> log = groupLog();
        GroupMessageListFragment.group_search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(searchedGroup(log, "tea"), jumps);

        group.scrollToReplyTarget(quoteOfMaghrib());
        // Before the whole log is in, no tap is judged against the search's messages: no hint, no jump.
        group.scrollToReplyTarget(quoteOfTheLamb());
        settle();
        assertTrue(jumps.targets.isEmpty());
        assertFalse(ShadowToast.showedToast(HINT));

        putInTheList(group, log);
        settle();
        assertEquals(Collections.singletonList(0), jumps.targets);
        assertFalse(ShadowToast.showedToast(HINT));
    }

    // ---- the wait ---------------------------------------------------------------------------------------------------

    @Test
    public void the_quote_waits_for_a_load_without_the_search_and_is_looked_for_once()
    {
        final ReplyTargetSearch search = new ReplyTargetSearch();
        final List<MessageReplyHelper.ReplyMeta> taps = new ArrayList<>();
        final MessageReplyHelper.ReplyMeta quote = quoteOfTheDates();
        assertFalse("nothing waits", search.waitInstead(quote));

        search.waitForLog(quote);
        assertTrue(search.needsLoad());
        // A load the search made (one still on its way when the search closed) is not the whole log.
        search.loaded(true, taps::add);
        settle();
        assertTrue(taps.isEmpty());
        assertTrue(search.needsLoad());

        // The load the closing makes at once (the query's listener): no other load is asked for.
        search.loaded(false, taps::add);
        assertFalse(search.needsLoad());
        assertTrue("after the list's layout", taps.isEmpty());
        // A second load before the tap is made again makes it once.
        search.loaded(false, taps::add);
        settle();
        assertEquals(Collections.singletonList(quote), taps);
        assertFalse("nothing waits any more", search.waitInstead(quote));
        search.loaded(false, taps::add);
        settle();
        assertEquals(1, taps.size());
    }

    @Test
    public void a_chat_that_is_left_looks_for_no_quote()
    {
        final ReplyTargetSearch search = new ReplyTargetSearch();
        final List<MessageReplyHelper.ReplyMeta> taps = new ArrayList<>();
        search.waitForLog(quoteOfTheDates());
        search.loaded(false, taps::add);
        search.cancel();
        settle();
        assertTrue(taps.isEmpty());
        assertFalse(search.needsLoad());
        assertFalse(search.waitInstead(quoteOfTheDates()));
    }

    // ---- wiring -----------------------------------------------------------------------------------------------------

    @Test
    public void both_chats_close_their_search_as_the_user_does_and_look_again_after_every_load()
    {
        final String[][] chats = {
                {"MessageListFragment.java", "MessageListActivity.java", "mla.closeChatSearch();",
                        "void closeChatSearch()", "messageSearchView.setIconified(true);",
                        "search_messages_text = null;",
                        "void update_all_messages(final boolean from_resume_fragment, final boolean stay_at_top,",
                        "void update_all_messages_async(final boolean from_resume_fragment, final boolean " +
                        "scroll_to_end_if_at_bottom)", "message_load_generation++;"},
                {"GroupMessageListFragment.java", "GroupMessageListActivity.java",
                        "((GroupMessageListActivity) host).closeGroupSearch();", "void closeGroupSearch()",
                        "exitGroupSearchMode();", "group_search_messages_text = null;",
                        "void update_all_messages(boolean always, boolean paging)",
                        "void update_all_messages_async()", "group_message_load_generation++;"}};
        for (final String[] chat : chats)
        {
            final String fragment = source(chat[0]);
            // The load the query's listener makes, and the one off the main thread once it is the newest.
            final String load = body(fragment, chat[6]);
            assertTrue(chat[0], load.indexOf("adapter.add_list_clear(") >= 0);
            assertTrue(chat[0], load.lastIndexOf("on_log_loaded();") > load.indexOf("adapter.add_list_clear("));
            final String async = body(fragment, chat[7]);
            final int newest = async.indexOf("return; // a newer load superseded this one");
            assertTrue(chat[0], newest >= 0);
            assertTrue(chat[0], async.indexOf("adapter.add_list_clear(") > newest);
            assertTrue(chat[0], async.lastIndexOf("on_log_loaded();") > async.indexOf("adapter.add_list_clear("));
            assertTrue(chat[0], body(fragment, "public void onPause()").contains("reply_target_search.cancel();"));
            final String forTheQuote = body(fragment, "private void close_search_for_reply()");
            assertTrue(chat[0], forTheQuote.contains(chat[2]));
            // A load the search made that is still on its way does not come after the whole log.
            assertTrue(chat[0], forTheQuote.indexOf(chat[8]) > forTheQuote.indexOf(chat[2]));

            // The screen closes it as the user does: the query goes, and its listener loads the whole log, then the
            // field goes.
            final String screen = source(chat[1]);
            final String close = body(screen, chat[3]);
            final int query = close.indexOf("messageSearchView.setQuery(\"\", false);");
            assertTrue(chat[1], query >= 0);
            assertTrue(chat[1], close.indexOf(chat[4]) > query);
            final String listener = body(screen, "public boolean onQueryTextChange(String query)");
            assertTrue(chat[1], listener.contains(chat[5]));
            assertTrue(chat[1], listener.lastIndexOf("update_all_messages(") > listener.indexOf(chat[5]));
        }

        // In a chat with one person the folded field gives the header back through its close listener, which runs
        // only for a field iconified by default.
        final String screen = source("MessageListActivity.java");
        assertTrue(screen.contains("messageSearchView.setIconifiedByDefault(true);"));
        final int closing = screen.indexOf("messageSearchView.setOnCloseListener(");
        assertTrue(closing >= 0);
        assertTrue(screen.indexOf("exitChatSearchMode();", closing) < screen.indexOf("return false;", closing));
    }

    // ---- the chats --------------------------------------------------------------------------------------------------

    /** The evening's messages with the person; the search for "tea" keeps the last two. */
    private static List<Message> directLog()
    {
        return Arrays.asList(direct(1, 0, T, "Salam! Are you coming to the iftar tonight?"),
                             direct(2, 1, T + MINUTE, "Wa alaykum salam, yes in sha Allah"),
                             direct(3, 0, T + 2 * MINUTE, "Bring the dates, please"),
                             direct(4, 1, T + 3 * MINUTE, "Shall I bring tea as well?"),
                             direct(5, 0, T + 4 * MINUTE, "Yes, tea and the dates"));
    }

    /** The person's reply "Yes, tea and the dates" quotes their own message, by their phone's row id. */
    private static MessageReplyHelper.ReplyMeta quoteOfTheDates()
    {
        return meta(903, tail(PERSON), T + 2 * MINUTE + 300, "Bring the dates, please");
    }

    private static MessageReplyHelper.ReplyMeta quoteOfAMessageLongGone()
    {
        return meta(17, tail(ME), T - 30 * DAY, "See you at the mosque");
    }

    /** The group's evening; the search for "tea" keeps the last three. */
    private static List<GroupMessage> groupLog()
    {
        return Arrays.asList(group(41, PEER_X, T, "Who brings the lamb?"),
                             group(42, PEER_Y, T + MINUTE, "I will, after maghrib"),
                             group(43, ME, T + 2 * MINUTE, "Then I bring tea"),
                             group(44, PEER_X, T + 3 * MINUTE, "Good, tea after the lamb"),
                             group(45, PEER_Y, T + 4 * MINUTE, "And mint tea for everyone"));
    }

    /** "Good, tea after the lamb" quotes Y's "I will, after maghrib". */
    private static MessageReplyHelper.ReplyMeta quoteOfMaghrib()
    {
        return meta(612, tail(PEER_Y), T + MINUTE + 800, "I will, after maghrib");
    }

    /** "And mint tea for everyone" quotes X's question. */
    private static MessageReplyHelper.ReplyMeta quoteOfTheLamb()
    {
        return meta(77, tail(PEER_X), T + 400, "Who brings the lamb?");
    }

    private static MessageReplyHelper.ReplyMeta quoteOfAMessageBeforeWeJoined()
    {
        return meta(5, tail(PEER_X), T - 60 * DAY, "Welcome to the group");
    }

    private MessageListFragment directChat(final List<Message> shown, final Jumps jumps)
    {
        final MessageListFragment chat = new MessageListFragment()
        {
            @Override
            public Context getContext()
            {
                // On no screen here: the hint takes its words from the app.
                return standIns;
            }
        };
        chat.adapter = new MessagelistAdapter(context, new ArrayList<>(shown));
        chat.listingsView = list(chat.adapter, jumps);
        return chat;
    }

    private GroupMessageListFragment groupChat(final List<GroupMessage> shown, final Jumps jumps)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment()
        {
            @Override
            public Context getContext()
            {
                return standIns;
            }
        };
        group.adapter = new GroupMessagelistAdapter(context, new ArrayList<>(shown));
        group.listingsView = list(group.adapter, jumps);
        return group;
    }

    /**
     * The app's own resources and its libraries' are not in Robolectric's here (the unit tests do not include the
     * Android resources): the hint is given as values/strings.xml has it, and the chats' list, a
     * FastScrollRecyclerView, gets stand-ins for its scroller's layout (the views FastScroller finds by id), drawables
     * and sizes. The platform's resources stay as they are.
     */
    static Context standIns(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public String getString(final int id)
            {
                return (id == R.string.chat_reply_target_missing) ? HINT : super.getString(id);
            }

            @Override
            public float getDimension(final int id)
            {
                return ours(id) ? 12f : super.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return ours(id) ? 12 : super.getDimensionPixelSize(id);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? new ColorDrawable(Color.GRAY) : super.getDrawable(id, theme);
            }
        };
        return new ContextWrapper(base)
        {
            private LayoutInflater inflater = null;

            @Override
            public Resources getResources()
            {
                return resources;
            }

            @Override
            public Object getSystemService(final String name)
            {
                if (!Context.LAYOUT_INFLATER_SERVICE.equals(name))
                {
                    return super.getSystemService(name);
                }
                if (inflater == null)
                {
                    inflater = new FastScrollerLayout(this);
                }
                return inflater;
            }
        };
    }

    /** An id of the app's resources or its libraries', not the platform's. */
    private static boolean ours(final int id)
    {
        return (id >>> 24) == 0x7f;
    }

    /** What FastScroller inflates (fast_scroller): the bubble, and the scrollbar with its track and handle. */
    private static final class FastScrollerLayout extends LayoutInflater
    {
        FastScrollerLayout(final Context context)
        {
            super(context);
        }

        @Override
        public LayoutInflater cloneInContext(final Context newContext)
        {
            return this;
        }

        @Override
        public View inflate(final int resource, @Nullable final ViewGroup root, final boolean attachToRoot)
        {
            if ((resource != com.l4digital.fastscroll.R.layout.fast_scroller) || (root == null))
            {
                throw new AssertionError("only the fast scroller's layout has a stand-in here");
            }
            final Context context = getContext();
            final TextView bubble = new TextView(context);
            bubble.setId(com.l4digital.fastscroll.R.id.fastscroll_bubble);
            final FrameLayout scrollbar = new FrameLayout(context);
            scrollbar.setId(com.l4digital.fastscroll.R.id.fastscroll_scrollbar);
            final ImageView track = new ImageView(context);
            track.setId(com.l4digital.fastscroll.R.id.fastscroll_track);
            final ImageView handle = new ImageView(context);
            handle.setId(com.l4digital.fastscroll.R.id.fastscroll_handle);
            scrollbar.addView(track);
            scrollbar.addView(handle);
            root.addView(bubble);
            root.addView(scrollbar);
            return root;
        }
    }

    private FastScrollRecyclerView list(final RecyclerView.Adapter<?> adapter, final Jumps jumps)
    {
        final FastScrollRecyclerView list = new FastScrollRecyclerView(standIns);
        list.setLayoutManager(jumps);
        list.setAdapter(adapter);
        return list;
    }

    /** A load of the log, put in the list as update_all_messages puts it. */
    private static void putInTheList(final MessageListFragment chat, final List<Message> log)
    {
        chat.adapter.add_list_clear(new ArrayList<>(log));
        chat.on_log_loaded();
    }

    private static void putInTheList(final GroupMessageListFragment group, final List<GroupMessage> log)
    {
        group.adapter.add_list_clear(new ArrayList<>(log));
        group.on_log_loaded();
    }

    /** What a search keeps: the messages with its words (the query's LIKE, ASCII without case). */
    private static List<Message> searched(final List<Message> log, final String words)
    {
        final List<Message> kept = new ArrayList<>();
        for (final Message m : log)
        {
            if (m.text.toLowerCase(Locale.ROOT).contains(words.toLowerCase(Locale.ROOT)))
            {
                kept.add(m);
            }
        }
        return kept;
    }

    private static List<GroupMessage> searchedGroup(final List<GroupMessage> log, final String words)
    {
        final List<GroupMessage> kept = new ArrayList<>();
        for (final GroupMessage m : log)
        {
            if (m.text.toLowerCase(Locale.ROOT).contains(words.toLowerCase(Locale.ROOT)))
            {
                kept.add(m);
            }
        }
        return kept;
    }

    /** What the main thread has to do now: the posts, the notice and the toast it comes as here. */
    private static void settle()
    {
        ShadowLooper.idleMainLooper();
    }

    /** Where the list is asked to glide, in order: the rows a tap brought to the middle. */
    static final class Jumps extends LinearLayoutManager
    {
        final List<Integer> targets = new ArrayList<>();

        Jumps(final Context context)
        {
            super(context);
            setStackFromEnd(true);
        }

        @Override
        public void startSmoothScroll(final RecyclerView.SmoothScroller scroller)
        {
            targets.add(scroller.getTargetPosition());
            super.startSmoothScroll(scroller);
        }
    }

    private static String tail(final String key)
    {
        return MessageReplyHelper.pubkeyTail(key);
    }

    private static MessageReplyHelper.ReplyMeta meta(final long rowId, final String tail, final long time,
                                                     final String quote)
    {
        final MessageReplyHelper.ReplyMeta meta = new MessageReplyHelper.ReplyMeta();
        meta.localMessageId = rowId;
        meta.senderPubkeyTail = tail;
        meta.sortTimestampMs = time;
        meta.senderName = "someone";
        meta.previewText = quote;
        return meta;
    }

    private static Message direct(final long id, final int direction, final long sent, final String text)
    {
        final Message m = new Message();
        m.id = id;
        m.direction = direction;
        m.tox_friendpubkey = PERSON;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = sent + 400;
        m.text = text;
        return m;
    }

    private static GroupMessage group(final long id, final String author, final long sent, final String text)
    {
        final GroupMessage m = new GroupMessage();
        m.id = id;
        m.direction = ME.equals(author) ? 1 : 0;
        m.tox_group_peer_pubkey = author;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
        m.sent_timestamp = sent;
        m.rcvd_timestamp = sent + 600;
        m.text = text;
        return m;
    }

    /**
     * KHANDAQ (inbox #141): the hint says the message is not on this device, in the words of iOS and the desktop. Such a
     * message mostly never reached it (a group's file sent while it was offline, history from before it joined): it is
     * in the chat for the others, and "The quoted message is not in this chat" read as a fault.
     */
    @Test
    public void the_hint_says_the_message_is_not_on_this_device_in_every_language()
    {
        assertEquals("This message is not on this device", resourceString("values", "chat_reply_target_missing"));
        assertEquals("Этого сообщения нет на этом устройстве", resourceString("values-ru", "chat_reply_target_missing"));
        assertEquals("هذه الرسالة غير موجودة على هذا الجهاز", resourceString("values-ar", "chat_reply_target_missing"));
        assertEquals("此设备上没有这条消息", resourceString("values-zh-rCN", "chat_reply_target_missing"));
    }

    /** The words of string {@code name} in the strings.xml of {@code folder} (values, values-ru...), as written. */
    private static String resourceString(final String folder, final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/res/", "app/src/main/res/"})
        {
            final File f = new File(root + folder + "/strings.xml");
            if (f.isFile())
            {
                try
                {
                    final String strings = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                    final String open = "<string name=\"" + name + "\">";
                    final int start = strings.indexOf(open);
                    assertTrue(folder + " has no " + name, start >= 0);
                    return strings.substring(start + open.length(), strings.indexOf("</string>", start));
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(folder + "/strings.xml not found from " + new File("").getAbsolutePath());
    }

    private static String source(final String name)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java/", "app/src/main/java/"})
        {
            final File f = new File(root + "com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                try
                {
                    return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(name + " not found from " + new File("").getAbsolutePath());
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }
}
