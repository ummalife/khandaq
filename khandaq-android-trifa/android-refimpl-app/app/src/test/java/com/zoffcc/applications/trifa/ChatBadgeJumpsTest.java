package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (task 19 B, 03.12.2026): what a conversation does with the marks of its chat (docs/DESIGN-chatlist-badges.md
 * §1, §4, §5, §8), on a real list laid out here: rows that stand seen on the screen leave their marks in one write at
 * most every 250 ms and as the conversation goes off the screen; a conversation not in front sees nothing; the two
 * buttons go to the first of their kind in the log and count down, hide in Select and in a search, and Mark all as read
 * clears one kind; a chat opened with nothing unread stands at its first mention, else at its first new reaction. Then
 * the wiring of the two message lists and of Select, read from their source.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatBadgeJumpsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String CHAT = ChatBadgeBook.groupChat("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff");
    private static final String ACTOR = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final int ROW_PX = 100;
    private static final int LIST_PX = 600;

    private ChatBadgesTest.MemoryStore store;
    private RecyclerView list;
    private final List<Integer> heights = new ArrayList<>();
    private final List<Integer> jumped = new ArrayList<>();
    private final Map<ChatBadges.Kind, Integer> shown = new HashMap<>();
    private final Map<ChatBadges.Kind, String> emojiShown = new HashMap<>();
    private boolean onScreen = true;
    private boolean logWhole = true;
    private ChatBadgeJumps jumps;

    @Before
    public void setUp()
    {
        store = new ChatBadgesTest.MemoryStore();
        ChatBadgeBook.useStoreForTest(store);
        ChatBadgeJumps.jump = (view, position) -> jumped.add(position);
        ChatBadgeJumps.setSelecting(false);
        for (int i = 0; i < 40; i++)
        {
            heights.add(ROW_PX);
        }
    }

    @After
    public void tearDown()
    {
        if (jumps != null)
        {
            jumps.detach();
        }
        ChatBadgeJumps.setSelecting(false);
        ChatBadgeJumps.jump = ReplyTargetJump::show;
        ChatBadgeBook.useStoreForTest(null);
    }

    // ---- the list ----

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new RecyclerView.ViewHolder(new View(parent.getContext()))
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            holder.itemView.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                                          heights.get(position)));
        }

        @Override
        public int getItemCount()
        {
            return heights.size();
        }
    }

    /** The row at a position holds the message with row id 1000 + position. */
    private static String entryAt(final int position)
    {
        return ChatBadgeBook.entryOf(1000L + position);
    }

    private void laidOut(final int firstShown)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        if (list == null)
        {
            list = new RecyclerView(context);
            list.setLayoutManager(new LinearLayoutManager(context));
            list.setAdapter(new Rows());
        }
        ((LinearLayoutManager) list.getLayoutManager()).scrollToPositionWithOffset(firstShown, 0);
        list.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(LIST_PX, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 360, LIST_PX);
    }

    /** The buttons of the log, after its first load (on_log_loaded). */
    private ChatBadgeJumps attached()
    {
        started();
        jumps.loaded();
        return jumps;
    }

    private ChatBadgeJumps started()
    {
        if (list == null)
        {
            laidOut(0);
        }
        jumps = ChatBadgeJumps.start(new ChatBadgeJumps(CHAT, list, new ChatBadgeJumps.Rows()
        {
            @Override
            public int count()
            {
                return heights.size();
            }

            @Override
            public String entryAt(final int position)
            {
                return ChatBadgeJumpsTest.entryAt(position);
            }
        }, new ChatBadgeJumps.State()
        {
            @Override
            public boolean onScreen()
            {
                return onScreen;
            }

            @Override
            public boolean logWhole()
            {
                return logWhole;
            }
        }, new ChatBadgeJumps.Buttons()
        {
            @Override
            public void show(final ChatBadges.Kind kind, final int count, final String emoji)
            {
                shown.put(kind, count);
                emojiShown.put(kind, emoji);
            }

            @Override
            public void wire(final ChatBadgeJumps controller)
            {
            }
        }));
        return jumps;
    }

    private static ChatBadgeBook book()
    {
        return ChatBadgeBook.get();
    }

    private static void mention(final int position)
    {
        book().addMention(CHAT, 1000L + position, 1_700_000_000_000L + position * 1000L, ACTOR);
    }

    private static void reaction(final int position, final String emoji)
    {
        book().reactionChanged(CHAT, 1000L + position, 1_700_000_000_000L + position * 1000L, true, ACTOR, false,
                               emoji);
    }

    private static void waitMs(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    // ---- seen ----

    @Test
    public void anEntrySeenOnTheScreenLeavesTheBookAndOneBelowStays()
    {
        mention(2);
        mention(9);
        reaction(3, "👍");
        laidOut(0);
        attached();
        final int writesBefore = store.writes;
        // Several scrolls and layouts in the same quarter of a second make one look and one write.
        jumps.schedule();
        jumps.schedule();
        jumps.schedule();
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS - 1);
        assertTrue("nothing is seen before the look", book().holds(CHAT, entryAt(2)));
        waitMs(1);
        assertFalse(book().holds(CHAT, entryAt(2)));
        assertFalse(book().holds(CHAT, entryAt(3)));
        assertTrue("row 9 is below the screen", book().holds(CHAT, entryAt(9)));
        assertEquals("one write for the rows seen together", writesBefore + 1, store.writes);
        assertEquals("the button of the mark left, at once", 1, (int) shown.get(ChatBadges.Kind.MENTION));
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
        waitMs(1000);
        assertEquals("no other write", writesBefore + 1, store.writes);
    }

    @Test
    public void aMarkOfAMessageOnTheScreenNeverShowsAButton()
    {
        laidOut(0);
        started();
        mention(25);
        assertEquals("the buttons wait for the log", 0, (int) shown.get(ChatBadges.Kind.MENTION));
        jumps.loaded();
        assertEquals("and for a look at it", 0, (int) shown.get(ChatBadges.Kind.MENTION));
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS);
        assertEquals(1, (int) shown.get(ChatBadges.Kind.MENTION));
        // A new reaction to a message on the screen comes: the reaction button, hidden, stays hidden; the mark goes.
        reaction(2, "👍");
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
        assertEquals("the button shown counts on", 1, (int) shown.get(ChatBadges.Kind.MENTION));
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS);
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
        assertFalse(book().holds(CHAT, entryAt(2)));
        // One below the screen shows once the look is made.
        reaction(30, "😂");
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS);
        assertEquals(1, (int) shown.get(ChatBadges.Kind.REACTION));
        assertEquals("😂", emojiShown.get(ChatBadges.Kind.REACTION));
    }

    @Test
    public void halfARowOnTheScreenIsSeenAndLessIsNot()
    {
        mention(6);
        mention(7);
        // Rows 0-5 fill the 600 px; row 6 hangs 40 px into the bottom edge (of 100), row 7 is below.
        laidOut(0);
        list.scrollBy(0, 40);
        attached();
        jumps.checkSeen(false);
        assertTrue("40 of 100 px is not half", book().holds(CHAT, entryAt(6)));
        list.scrollBy(0, 20);
        jumps.checkSeen(false);
        assertFalse("60 of 100 px is", book().holds(CHAT, entryAt(6)));
        assertTrue(book().holds(CHAT, entryAt(7)));
    }

    @Test
    public void aConversationNotInFrontSeesNothing()
    {
        mention(1);
        laidOut(0);
        attached();
        onScreen = false;
        jumps.schedule();
        waitMs(1000);
        jumps.checkSeen(false);
        assertTrue(book().holds(CHAT, entryAt(1)));
        // A search or the files alone in the log: what it shows is not the chat, nothing is seen.
        onScreen = true;
        logWhole = false;
        jumps.checkSeen(false);
        assertTrue(book().holds(CHAT, entryAt(1)));
    }

    @Test
    public void aLookDueAsTheConversationGoesIsMadeAtOnce()
    {
        mention(1);
        laidOut(0);
        attached();
        jumps.schedule();
        // onPause: the conversation is no longer in front, the look asked for while it was is made now.
        onScreen = false;
        jumps.leaving();
        assertFalse(book().holds(CHAT, entryAt(1)));
        // Nothing was due: leaving sees nothing.
        mention(2);
        jumps.leaving();
        assertTrue(book().holds(CHAT, entryAt(2)));
    }

    @Test
    public void aFoldedRowOfAnAlbumIsSeenWithTheRowBeforeIt()
    {
        heights.set(2, 0);
        heights.set(3, 0);
        mention(3);
        laidOut(0);
        attached();
        jumps.checkSeen(false);
        assertFalse(book().holds(CHAT, entryAt(3)));
    }

    // ---- the buttons ----

    @Test
    public void theButtonsGoToTheFirstOfTheirKindAndCountDown()
    {
        mention(20);
        mention(12);
        reaction(15, "❤️");
        reaction(31, "😂");
        laidOut(0);
        attached();
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS);
        assertEquals(2, (int) shown.get(ChatBadges.Kind.MENTION));
        assertEquals(2, (int) shown.get(ChatBadges.Kind.REACTION));
        assertEquals("the newest emoji", "😂", emojiShown.get(ChatBadges.Kind.REACTION));
        assertTrue(jumps.showNext(ChatBadges.Kind.MENTION));
        assertEquals("the first in the log", Integer.valueOf(12), jumped.get(0));
        book().seen(CHAT, java.util.Collections.singletonList(entryAt(12)));
        assertEquals(1, (int) shown.get(ChatBadges.Kind.MENTION));
        assertTrue(jumps.showNext(ChatBadges.Kind.MENTION));
        assertEquals(Integer.valueOf(20), jumped.get(1));
        assertTrue(jumps.showNext(ChatBadges.Kind.REACTION));
        assertEquals(Integer.valueOf(15), jumped.get(2));
        book().seen(CHAT, java.util.Collections.singletonList(entryAt(20)));
        assertEquals(0, (int) shown.get(ChatBadges.Kind.MENTION));
        assertFalse("none left", jumps.showNext(ChatBadges.Kind.MENTION));
    }

    @Test
    public void aMarkWhoseMessageIsGoneIsDroppedAndTheNextIsShown()
    {
        // Row ids 5000 and 5001 are no message of the log.
        book().addMention(CHAT, 5000L, 1L, ACTOR);
        book().addMention(CHAT, 5001L, 2L, ACTOR);
        mention(4);
        laidOut(0);
        attached();
        logWhole = false;
        assertFalse("a search leaves it out for now", jumps.showNext(ChatBadges.Kind.MENTION));
        assertEquals(3, book().summary(CHAT).mentions);
        logWhole = true;
        assertTrue(jumps.showNext(ChatBadges.Kind.MENTION));
        assertEquals(Integer.valueOf(4), jumped.get(0));
        assertEquals(1, book().summary(CHAT).mentions);
    }

    @Test
    public void theButtonsHideInSelectAndInASearch()
    {
        mention(1);
        reaction(2, "👍");
        laidOut(30);
        attached();
        waitMs(ChatBadgeJumps.SEEN_DELAY_MS);
        ChatBadgeJumps.setSelecting(true);
        assertEquals(0, (int) shown.get(ChatBadges.Kind.MENTION));
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
        ChatBadgeJumps.setSelecting(false);
        assertEquals(1, (int) shown.get(ChatBadges.Kind.MENTION));
        assertEquals(1, (int) shown.get(ChatBadges.Kind.REACTION));
        logWhole = false;
        jumps.update();
        assertEquals(0, (int) shown.get(ChatBadges.Kind.MENTION));
        assertEquals(0, (int) shown.get(ChatBadges.Kind.REACTION));
    }

    @Test
    public void markAllAsReadClearsOneKind()
    {
        mention(1);
        mention(2);
        reaction(2, "👍");
        laidOut(30);
        attached();
        jumps.markRead(ChatBadges.Kind.MENTION);
        assertEquals(0, book().summary(CHAT).mentions);
        assertEquals(1, book().summary(CHAT).reactions);
        assertEquals(0, (int) shown.get(ChatBadges.Kind.MENTION));
        jumps.markRead(ChatBadges.Kind.REACTION);
        assertTrue(book().summary(CHAT).isEmpty());
        assertTrue(store.rows.isEmpty());
    }

    @Test
    public void aChatOpenedWithNothingUnreadStandsAtItsFirstMention()
    {
        reaction(3, "👍");
        mention(25);
        laidOut(30);
        attached();
        assertTrue(jumps.showFirst());
        assertEquals("the mention before the reaction", Integer.valueOf(25), jumped.get(0));
        jumps.markRead(ChatBadges.Kind.MENTION);
        assertTrue(jumps.showFirst());
        assertEquals("then the reaction", Integer.valueOf(3), jumped.get(1));
        jumps.markRead(ChatBadges.Kind.REACTION);
        assertFalse("nothing: the end, as before", jumps.showFirst());
        assertEquals(2, jumped.size());
    }

    @Test
    public void aDetachedConversationHearsNothing()
    {
        laidOut(0);
        attached();
        jumps.detach();
        jumps = null;
        shown.clear();
        mention(1);
        ChatBadgeJumps.setSelecting(true);
        assertNull(shown.get(ChatBadges.Kind.MENTION));
    }

    // ---- the wiring ----

    private static String source(final String path) throws Exception
    {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    @Test
    public void bothMessageListsCarryTheButtonsAndOpenAsTheContractSays() throws Exception
    {
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String code = source(JAVA + fragment);
            assertTrue(fragment, code.contains("badge_jumps = ChatBadgeJumps.attach(view, ChatBadgeBook."));
            // Opened at its unread line, it stays there (D1); else the first mention or reaction, once loaded.
            assertTrue(fragment, code.contains("unread_mark.place(listingsView,"));
            assertTrue(fragment, code.contains("badge_open_pending = false;\n            if (badge_jumps != null)\n"
                                               + "            {\n                badge_jumps.showFirst();"));
            assertTrue(fragment, code.contains("badge_jumps.leaving();"));
            assertTrue(fragment, code.contains("public void onDestroyView()"));
            assertTrue(fragment, code.contains("badge_jumps.detach();"));
        }
        final String select = source(JAVA + "ToolbarActionMode.java");
        assertTrue(select.contains("ChatBadgeJumps.setSelecting(true);"));
        assertTrue(select.contains("ChatBadgeJumps.setSelecting(false);"));
        for (final String layout : new String[]{"message_list_layout.xml", "group_message_list_layout.xml"})
        {
            final String xml = source(RES + "layout/" + layout);
            assertTrue(layout, xml.contains("<include\n"));
            assertTrue(layout, xml.contains("layout=\"@layout/air_badge_jumps\""));
            assertTrue(layout, xml.contains("android:layout_above=\"@id/unread_messages_notice_button\""));
        }
        // The reaction button stands above the @ button, both above the button to the end of the log (§5).
        final String buttons = source(RES + "layout/air_badge_jumps.xml");
        assertTrue(buttons.indexOf("@+id/air_badge_jump_reaction\"") < buttons.indexOf("@+id/air_badge_jump_mention\""));
    }
}
