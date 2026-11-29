package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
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
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (owner, 29.11): back to the reply in the chats themselves, as in Telegram. A tap on a reply's quote (through
 * ChatBubbleUiHelper.bind_reply_quote, as every row binds it) brings the quoted message to the middle and leaves the
 * reply on the way back; the down button (back_to_reply, which the screens' scroll_to_bottom asks first) takes the
 * replies back, the latest first, and once none is left the button goes to the end as before. A message sent from here
 * forgets the way.
 * <p>
 * The chats are their fragments with a list of their kind on no screen (as in ReplyTargetSearchTest), laid out with a
 * row per message that is its quote; where a jump goes is where the list is asked to glide.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplyReturnChatTest
{
    private static final String ME = "A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1AAAA0001";
    private static final String PERSON = "B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2B2BBBB0002";
    private static final String PEER_X = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String PEER_Y = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final long T = 1_795_870_000_000L;
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24L * 60L * MINUTE;
    private static final int WIDTH = 400;
    private static final int ROW = 100;
    private static final int HEIGHT = 8 * ROW;
    private static final String RES = "src/main/res/";

    private Context context;
    private Context standIns;
    private Context rows;

    private String directSearch;
    private boolean directFiles;
    private boolean directAtTheEnd;
    private String groupSearch;
    private boolean groupFiles;
    private boolean groupAtTheEnd;
    private Context appContext;
    private Handler appHandler;
    private MessageListFragment directShown;
    private GroupMessageListFragment groupShown;
    private String ownToxId;

    @Before
    public void aChatOfItsOwn()
    {
        context = ApplicationProvider.getApplicationContext();
        standIns = ReplyTargetSearchTest.standIns(context);
        rows = rowsOf(context);

        directSearch = MessageListFragment.search_messages_text;
        directFiles = MessageListFragment.show_only_files;
        directAtTheEnd = MessageListFragment.is_at_bottom;
        groupSearch = GroupMessageListFragment.group_search_messages_text;
        groupFiles = GroupMessageListFragment.group_show_only_files;
        groupAtTheEnd = GroupMessageListFragment.is_at_bottom;
        appContext = MainActivity.context_s;
        appHandler = MainActivity.main_handler_s;
        directShown = MainActivity.message_list_fragment;
        groupShown = MainActivity.group_message_list_fragment;
        ownToxId = TRIFAGlobals.global_my_toxid;

        MessageListFragment.search_messages_text = null;
        MessageListFragment.show_only_files = false;
        GroupMessageListFragment.group_search_messages_text = null;
        GroupMessageListFragment.group_show_only_files = false;
        // scrolled up: the chats stay where they are when a message comes
        MessageListFragment.is_at_bottom = false;
        GroupMessageListFragment.is_at_bottom = false;
        MainActivity.context_s = context;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());
        TRIFAGlobals.global_my_toxid = ME + "0011223344AB";
    }

    @After
    public void theAppsStateBack()
    {
        MessageListFragment.search_messages_text = directSearch;
        MessageListFragment.show_only_files = directFiles;
        MessageListFragment.is_at_bottom = directAtTheEnd;
        GroupMessageListFragment.group_search_messages_text = groupSearch;
        GroupMessageListFragment.group_show_only_files = groupFiles;
        GroupMessageListFragment.is_at_bottom = groupAtTheEnd;
        MainActivity.context_s = appContext;
        MainActivity.main_handler_s = appHandler;
        MainActivity.message_list_fragment = directShown;
        MainActivity.group_message_list_fragment = groupShown;
        TRIFAGlobals.global_my_toxid = ownToxId;
    }

    // ---- a chat with one person -------------------------------------------------------------------------------------

    @Test
    public void the_button_goes_back_to_each_reply_a_quote_was_tapped_on_then_to_the_end()
    {
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);

        // "Yes, tea and the dates" (row 4) quotes "Bring the dates, please" (row 2)
        tapQuote(chat.listingsView, 4);
        assertEquals(Collections.singletonList(2), jumps.targets);
        // from there up to "Shall I bring tea as well?" (row 3), whose quote goes to the question (row 0)
        tapQuote(chat.listingsView, 3);
        assertEquals(Arrays.asList(2, 0), jumps.targets);

        assertTrue(chat.back_to_reply());
        assertEquals("the latest reply first", Arrays.asList(2, 0, 3), jumps.targets);
        assertTrue(chat.back_to_reply());
        assertEquals(Arrays.asList(2, 0, 3, 4), jumps.targets);
        // none left: the screen takes the list to its end, as before
        assertFalse(chat.back_to_reply());
        assertEquals(4, jumps.targets.size());
    }

    @Test
    public void a_quote_whose_message_the_chat_does_not_hold_leaves_no_way_back()
    {
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);

        tapQuote(chat.listingsView, 5);
        ShadowLooper.idleMainLooper();
        assertTrue(jumps.targets.isEmpty());
        assertFalse(chat.back_to_reply());
    }

    @Test
    public void a_message_sent_from_here_forgets_the_way_back_and_one_that_came_does_not()
    {
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final MessageListFragment chat = directChat(directLog(), jumps);

        tapQuote(chat.listingsView, 4);
        chat.add_message(direct(8, 0, T + 7 * MINUTE, "Are you on your way?"), true, false);
        ShadowLooper.idleMainLooper();
        assertTrue("one that came keeps it", chat.back_to_reply());

        lay(chat.listingsView);
        tapQuote(chat.listingsView, 4);
        chat.add_message(direct(9, 1, T + 8 * MINUTE, "Yes, five minutes"), true, false);
        ShadowLooper.idleMainLooper();
        assertFalse("one sent forgets it", chat.back_to_reply());
    }

    @Test
    public void under_a_search_the_reply_is_found_again_in_the_whole_log()
    {
        final List<Message> log = directLog();
        MessageListFragment.search_messages_text = "tea";
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final MessageListFragment chat = directChat(searched(log, "tea"), jumps);
        assertEquals(2, chat.adapter.getItemCount());

        // "Yes, tea and the dates" is row 1 of the search; the message it quotes is not in it
        tapQuote(chat.listingsView, 1);
        ShadowLooper.idleMainLooper();
        assertTrue(jumps.targets.isEmpty());
        // the search closed; the whole log comes, the list lays it out, and the tap is made again
        chat.adapter.add_list_clear(new ArrayList<>(log));
        lay(chat.listingsView);
        chat.on_log_loaded();
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.singletonList(2), jumps.targets);

        // the way back leads to the reply where the whole log has it, and only once
        assertTrue(chat.back_to_reply());
        assertEquals(Arrays.asList(2, 4), jumps.targets);
        assertFalse(chat.back_to_reply());
    }

    @Test
    public void a_quote_tapped_while_the_whole_log_comes_leaves_its_reply_too()
    {
        final List<Message> log = directLog();
        MessageListFragment.search_messages_text = "tea";
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final MessageListFragment chat = directChat(searched(log, "tea"), jumps);

        // "Yes, tea and the dates" (row 1 of the search), then, before the whole log is in, "Shall I bring tea as
        // well?" (row 0), whose quote names the question: the jump goes there once the log is in
        tapQuote(chat.listingsView, 1);
        tapQuote(chat.listingsView, 0);
        ShadowLooper.idleMainLooper();
        assertTrue(jumps.targets.isEmpty());
        chat.adapter.add_list_clear(new ArrayList<>(log));
        lay(chat.listingsView);
        chat.on_log_loaded();
        ShadowLooper.idleMainLooper();
        assertEquals(Collections.singletonList(0), jumps.targets);

        // back to the reply tapped last, then to the one before it
        assertTrue(chat.back_to_reply());
        assertEquals(Arrays.asList(0, 3), jumps.targets);
        assertTrue(chat.back_to_reply());
        assertEquals(Arrays.asList(0, 3, 4), jumps.targets);
        assertFalse(chat.back_to_reply());
    }

    // ---- a group ----------------------------------------------------------------------------------------------------

    @Test
    public void a_group_goes_back_to_its_replies_too_and_a_message_sent_forgets_them()
    {
        final ReplyTargetSearchTest.Jumps jumps = new ReplyTargetSearchTest.Jumps(context);
        final GroupMessageListFragment group = groupChat(groupLog(), jumps);

        // "And mint tea for everyone" (row 4) quotes the question (row 0); "Good, tea after the lamb" (row 3) "I will,
        // after maghrib" (row 1)
        tapQuote(group.listingsView, 4);
        tapQuote(group.listingsView, 3);
        assertEquals(Arrays.asList(0, 1), jumps.targets);
        assertTrue(group.back_to_reply());
        assertTrue(group.back_to_reply());
        assertEquals(Arrays.asList(0, 1, 3, 4), jumps.targets);
        assertFalse(group.back_to_reply());

        tapQuote(group.listingsView, 4);
        group.add_message(group(46, PEER_X, T + 5 * MINUTE, "Mint, yes"));
        ShadowLooper.idleMainLooper();
        assertTrue("one that came keeps it", group.back_to_reply());
        lay(group.listingsView);
        tapQuote(group.listingsView, 4);
        group.add_message(group(47, ME, T + 6 * MINUTE, "I bring the mint"));
        ShadowLooper.idleMainLooper();
        assertFalse("one sent forgets it", group.back_to_reply());
    }

    // ---- wiring -----------------------------------------------------------------------------------------------------

    /**
     * What no list on no screen shows: the screens' down button asks the chat first, the end of the chat forgets the
     * way, and the button says where it goes, in the four languages.
     */
    @Test
    public void the_down_button_asks_for_the_way_back_first_and_says_where_it_goes()
    {
        final String[][] chats = {{"MessageListActivity.java", "MessageListFragment", "MessageListFragment.java",
                                   "MainActivity.message_list_fragment"},
                                  {"GroupMessageListActivity.java", "GroupMessageListFragment",
                                   "GroupMessageListFragment.java", "MainActivity.group_message_list_fragment"}};
        for (final String[] chat : chats)
        {
            final String down = body(source(chat[0]), "public void scroll_to_bottom(View v)");
            final int ask = down.indexOf("final " + chat[1] + " shown = " + chat[3] + "; if ((shown != null) && "
                                         + "shown.back_to_reply()) { return; }");
            assertTrue(chat[0], ask >= 0);
            assertTrue(chat[0], down.indexOf("scrollToPosition(") > ask);

            final String fragment = source(chat[2]);
            // at the end of the chat, by any scroll, the way is done (the button is not shown there)
            final String scrolled = body(fragment, "public void onScrolled(RecyclerView recyclerView, int dx, int dy)");
            final int end = scrolled.indexOf("if (!is_at_bottom) {");
            assertTrue(chat[2], end >= 0);
            assertTrue(chat[2], scrolled.indexOf("is_at_bottom = true; forget_way_back();", end) > end);
            final String says = body(fragment, "private void show_way_back()");
            assertTrue(chat[2], says.contains("reply_return.hasWayBack() ? R.string.air_chat_back_to_reply "
                                              + ": R.string.air_chat_jump_latest"));
        }
        final Map<String, String> words = new HashMap<>();
        words.put("values", "Back to the reply");
        words.put("values-ru", "Назад к ответу");
        words.put("values-ar", "العودة إلى الرد");
        words.put("values-zh-rCN", "返回到回复");
        for (final Map.Entry<String, String> language : words.entrySet())
        {
            assertEquals(language.getKey(), language.getValue(),
                         string(RES + language.getKey() + "/strings_air.xml", "air_chat_back_to_reply"));
            assertFalse(language.getKey(),
                        string(RES + language.getKey() + "/strings_air.xml", "air_chat_jump_latest").isEmpty());
        }
        // before any tap the button says what it always said
        for (final String layout : new String[]{"message_list_layout", "group_message_list_layout"})
        {
            final String xml = read(RES + "layout/" + layout + ".xml");
            assertTrue(layout, xml.contains("android:contentDescription=\"@string/air_chat_jump_latest\""));
            assertTrue(layout, xml.contains("android:onClick=\"scroll_to_bottom\""));
        }
    }

    // ---- the chats --------------------------------------------------------------------------------------------------

    /**
     * The evening with the person, oldest first. Row 3, ours, quotes the question (by our row id of it); row 4, theirs,
     * quotes row 2 (by their phone's row id, so by its words); row 5 quotes a message long gone.
     */
    private static List<Message> directLog()
    {
        return Arrays.asList(direct(1, 0, T, "Salam! Are you coming to the iftar tonight?"),
                             direct(2, 1, T + MINUTE, "Wa alaykum salam, yes in sha Allah"),
                             direct(3, 0, T + 2 * MINUTE, "Bring the dates, please"),
                             direct(4, 1, T + 3 * MINUTE, "Shall I bring tea as well?"),
                             direct(5, 0, T + 4 * MINUTE, "Yes, tea and the dates"),
                             direct(6, 1, T + 5 * MINUTE, "And the rest from the mosque"));
    }

    private static Map<Long, MessageReplyHelper.ReplyMeta> directQuotes()
    {
        final Map<Long, MessageReplyHelper.ReplyMeta> quotes = new HashMap<>();
        quotes.put(4L, meta(1, tail(PERSON), T + 300, "Salam! Are you coming to the iftar tonight?"));
        quotes.put(5L, meta(903, tail(PERSON), T + 2 * MINUTE + 300, "Bring the dates, please"));
        quotes.put(6L, meta(17, tail(ME), T - 30 * DAY, "See you at the mosque"));
        return quotes;
    }

    /** The group's evening: row 3 quotes row 1, row 4 quotes row 0. */
    private static List<GroupMessage> groupLog()
    {
        return Arrays.asList(group(41, PEER_X, T, "Who brings the lamb?"),
                             group(42, PEER_Y, T + MINUTE, "I will, after maghrib"),
                             group(43, ME, T + 2 * MINUTE, "Then I bring tea"),
                             group(44, PEER_X, T + 3 * MINUTE, "Good, tea after the lamb"),
                             group(45, PEER_Y, T + 4 * MINUTE, "And mint tea for everyone"));
    }

    private static Map<Long, MessageReplyHelper.ReplyMeta> groupQuotes()
    {
        final Map<Long, MessageReplyHelper.ReplyMeta> quotes = new HashMap<>();
        quotes.put(44L, meta(612, tail(PEER_Y), T + MINUTE + 800, "I will, after maghrib"));
        quotes.put(45L, meta(77, tail(PEER_X), T + 400, "Who brings the lamb?"));
        return quotes;
    }

    private MessageListFragment directChat(final List<Message> shown, final ReplyTargetSearchTest.Jumps jumps)
    {
        final MessageListFragment chat = new MessageListFragment()
        {
            @Override
            public Context getContext()
            {
                return standIns;
            }
        };
        final Map<Long, MessageReplyHelper.ReplyMeta> quotes = directQuotes();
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
                return quoteRow();
            }

            @Override
            public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position)
            {
                final Message m = getMessageAtPosition(position);
                // as the rows bind their quotes (AirTranscript, the holders)
                ChatBubbleUiHelper.bind_reply_quote(holder.itemView, quotes.get(m.id),
                                                    meta -> HelperReply.scrollToReplyTargetInDirectChat(meta));
            }
        };
        chat.listingsView = list(chat.adapter, jumps);
        MainActivity.message_list_fragment = chat;
        return chat;
    }

    private GroupMessageListFragment groupChat(final List<GroupMessage> shown, final ReplyTargetSearchTest.Jumps jumps)
    {
        final GroupMessageListFragment group = new GroupMessageListFragment()
        {
            @Override
            public Context getContext()
            {
                return standIns;
            }
        };
        final Map<Long, MessageReplyHelper.ReplyMeta> quotes = groupQuotes();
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
                return quoteRow();
            }

            @Override
            public void onBindViewHolder(final RecyclerView.ViewHolder holder, final int position)
            {
                final GroupMessage m = getMessageAtPosition(position);
                ChatBubbleUiHelper.bind_reply_quote(holder.itemView, quotes.get(m.id),
                                                    meta -> HelperReply.scrollToReplyTargetInGroupChat(meta));
            }
        };
        group.listingsView = list(group.adapter, jumps);
        MainActivity.group_message_list_fragment = group;
        return group;
    }

    /** A row that is a quote, with the views bind_reply_quote finds in every row. */
    private RecyclerView.ViewHolder quoteRow()
    {
        final FrameLayout row = new FrameLayout(rows);
        row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
        final LinearLayout quote = new LinearLayout(rows);
        quote.setId(R.id.chat_reply_quote_block);
        final View bar = new View(rows);
        bar.setId(R.id.chat_reply_quote_bar);
        final TextView name = new TextView(rows);
        name.setId(R.id.chat_reply_quote_name);
        final TextView words = new TextView(rows);
        words.setId(R.id.chat_reply_quote_text);
        quote.addView(bar);
        quote.addView(name);
        quote.addView(words);
        row.addView(quote, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW / 2));
        return new RecyclerView.ViewHolder(row)
        {
        };
    }

    private FastScrollRecyclerView list(final RecyclerView.Adapter<?> adapter, final ReplyTargetSearchTest.Jumps jumps)
    {
        final FastScrollRecyclerView list = new FastScrollRecyclerView(standIns);
        list.setLayoutManager(jumps);
        list.setAdapter(adapter);
        lay(list);
        return list;
    }

    private static void lay(final RecyclerView list)
    {
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT);
    }

    /** A finger (or TalkBack) on the quote of the reply at this row. */
    private static void tapQuote(final RecyclerView list, final int position)
    {
        final RecyclerView.ViewHolder row = list.findViewHolderForAdapterPosition(position);
        assertNotNull("row " + position + " is laid out", row);
        final View quote = row.itemView.findViewById(R.id.chat_reply_quote_block);
        assertEquals("row " + position + " shows a quote", View.VISIBLE, quote.getVisibility());
        assertTrue(quote.performClick());
    }

    /**
     * The rows' colours and the quote's ground are the app's, which the unit tests do not have: they are grey here.
     */
    private static Context rowsOf(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public int getColor(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? Color.GRAY : super.getColor(id, theme);
            }

            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return ours(id) ? new ColorDrawable(Color.GRAY) : super.getDrawable(id, theme);
            }
        };
        return new ContextWrapper(base)
        {
            @Override
            public Resources getResources()
            {
                return resources;
            }
        };
    }

    private static boolean ours(final int id)
    {
        return (id >>> 24) == 0x7f;
    }

    private static List<Message> searched(final List<Message> log, final String words)
    {
        final List<Message> kept = new ArrayList<>();
        for (final Message m : log)
        {
            if (m.text.toLowerCase(Locale.ROOT).contains(words))
            {
                kept.add(m);
            }
        }
        return kept;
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

    // ---- sources ----------------------------------------------------------------------------------------------------

    /** The code of a source file as one line: comments out, whitespace runs to one space. */
    private static String source(final String name)
    {
        return AntispamOnRequestTest.code(read("src/main/java/com/zoffcc/applications/trifa/" + name))
                                    .replaceAll("\\s+", " ");
    }

    /** From the signature to the end of its body (the first closing brace at its own depth). */
    private static String body(final String code, final String signature)
    {
        final int start = code.indexOf(signature);
        assertTrue("missing: " + signature, start >= 0);
        int depth = 0;
        for (int i = code.indexOf('{', start); i < code.length(); i++)
        {
            if (code.charAt(i) == '{')
            {
                depth++;
            }
            else if ((code.charAt(i) == '}') && (--depth == 0))
            {
                return code.substring(start, i + 1);
            }
        }
        throw new AssertionError("no end: " + signature);
    }

    private static String string(final String file, final String name)
    {
        try
        {
            final Document xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(found(file));
            final NodeList all = xml.getElementsByTagName("string");
            for (int i = 0; i < all.getLength(); i++)
            {
                final Element string = (Element) all.item(i);
                if (name.equals(string.getAttribute("name")))
                {
                    return string.getTextContent();
                }
            }
        }
        catch (Exception e)
        {
            throw new AssertionError(file, e);
        }
        throw new AssertionError(file + ": no " + name);
    }

    private static String read(final String name)
    {
        try
        {
            return new String(Files.readAllBytes(found(name).toPath()), StandardCharsets.UTF_8);
        }
        catch (Exception e)
        {
            throw new AssertionError(name, e);
        }
    }

    /** Gradle runs unit tests from the module directory; an IDE may use the project root. */
    @NonNull
    private static File found(final String name)
    {
        final File file = new File(name);
        return file.exists() ? file : new File("app/" + name);
    }
}
