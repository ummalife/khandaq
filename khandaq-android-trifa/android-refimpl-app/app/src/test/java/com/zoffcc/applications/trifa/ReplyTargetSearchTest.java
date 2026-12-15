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

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #46, under a search): a tap on a quote while the chat's search is open. Before MSG-13 the search cut
 * the log down to the messages with its words, the message a reply quotes was mostly not among them, and the search
 * closed for the tap and waited for the whole log. KHANDAQ (MSG-13, docs/CHAT-SEARCH.md section 3): a search leaves the
 * log whole, so the quoted message comes to the middle at once and the search stays; the hint comes at once for a
 * message the log does not hold.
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

    // ---- a chat with one person ----------------------------------------------------------------------------------------

    @Test
    public void under_a_search_the_quote_in_a_chat_with_one_person_jumps_at_once_and_the_search_stays()
    {
        MessageListFragment.search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);
        assertEquals("the log is whole under the search", 5, chat.adapter.getItemCount());

        chat.scrollToReplyTarget(quoteOfTheDates());
        assertEquals(Collections.singletonList(2), jumps.targets);
        assertEquals("tea", MessageListFragment.search_messages_text);
        settle();
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void under_a_search_a_chat_with_one_person_says_at_once_a_message_its_log_does_not_hold_is_not_in_it()
    {
        MessageListFragment.search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);

        chat.scrollToReplyTarget(quoteOfAMessageLongGone());
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertTrue(jumps.targets.isEmpty());
        assertEquals("tea", MessageListFragment.search_messages_text);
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

    // ---- a group ----------------------------------------------------------------------------------------------------

    @Test
    public void under_a_search_the_quote_in_a_group_jumps_at_once_and_the_search_stays()
    {
        GroupMessageListFragment.group_search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(groupLog(), jumps);
        assertEquals("the log is whole under the search", 5, group.adapter.getItemCount());

        group.scrollToReplyTarget(quoteOfMaghrib());
        assertEquals(Collections.singletonList(1), jumps.targets);
        group.scrollToReplyTarget(quoteOfTheLamb());
        assertEquals(Arrays.asList(1, 0), jumps.targets);
        assertEquals("tea", GroupMessageListFragment.group_search_messages_text);
        settle();
        assertFalse(ShadowToast.showedToast(HINT));
    }

    @Test
    public void under_a_search_a_group_says_at_once_a_message_its_log_does_not_hold_is_not_in_it()
    {
        GroupMessageListFragment.group_search_messages_text = "tea";
        final Jumps jumps = new Jumps(context);
        final GroupMessageListFragment group = groupChat(groupLog(), jumps);

        group.scrollToReplyTarget(quoteOfAMessageBeforeWeJoined());
        settle();
        assertTrue(ShadowToast.showedToast(HINT));
        assertTrue(jumps.targets.isEmpty());
        assertEquals("tea", GroupMessageListFragment.group_search_messages_text);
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

    // ---- wiring -----------------------------------------------------------------------------------------------------

    @Test
    public void neither_chat_closes_its_search_for_a_quote_nor_cuts_its_log_down_to_what_it_finds()
    {
        for (final String[] chat : new String[][]{{"MessageListFragment.java", "MessageListActivity.java"},
                                                  {"GroupMessageListFragment.java", "GroupMessageListActivity.java"}})
        {
            final String fragment = source(chat[0]);
            final String jump = body(fragment, "public void scrollToReplyTarget(final MessageReplyHelper.ReplyMeta replyMeta)");
            assertFalse(chat[0], jump.contains("Search"));
            assertFalse(chat[0], fragment.contains("textLike("));
            assertFalse(chat[0], fragment.contains("reply_target_search"));
            assertFalse(chat[0], fragment.contains("sqlite_like_holds"));
            // The query's listener asks the search; it loads no log.
            final String listener = body(source(chat[1]), "public boolean onQueryTextChange(String query)");
            assertTrue(chat[1], listener.contains("chatSearch.ask(query);"));
            assertFalse(chat[1], listener.contains("update_all_messages("));
        }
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
