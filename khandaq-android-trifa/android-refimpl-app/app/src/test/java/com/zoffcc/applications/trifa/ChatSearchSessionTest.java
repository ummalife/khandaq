package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md sections 3 and 4): the search of an open conversation
 * (ChatSearchSession). It looks 250 ms after the last change of the query, off the main thread; a newer query, and the
 * search closing, cancel the one before; it brings the newest message found up first, steps up to older ones and down
 * to newer ones and stands still at the ends; the bar says "%1 of %2" counted from the newest, Nothing found at once
 * when none is, and nothing for a query that looks for nothing; a change of the log is looked through again and the
 * steps stay on their message; the words of a message are made once until it changes. The conversation here is a list
 * of notes, the matcher a queue the test runs when it chooses. KHANDAQ (inbox #181): the button of the bar shows the
 * messages found as a list, the newest first with who wrote each and when; a tap on a row stands the steps at it, and a
 * step, Back and the search closing take the list away.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchSessionTest
{
    /** A message of the conversation: null words for a line of the service. */
    private static final class Note
    {
        final long id;
        @Nullable
        String words;

        Note(final long id, @Nullable final String words)
        {
            this.id = id;
            this.words = words;
        }
    }

    private final List<Note> log = new ArrayList<>();
    private final List<Long> brought = new ArrayList<>();
    private final List<String> highlighted = new ArrayList<>();
    private final List<Runnable> matcherQueue = new ArrayList<>();
    private boolean queued = false;
    private int wordsMade = 0;
    /** KHANDAQ (inbox #181): who wrote a message was asked, by its writer's key. */
    private final List<String> whoAsked = new ArrayList<>();
    /** What the list showed each time, "ids query current", and "hidden" when it went. */
    private final List<String> listed = new ArrayList<>();
    private List<ChatSearchSession.Hit> lastShown = new ArrayList<>();
    private ChatSearchSession.Bar bar;
    private ChatSearchSession<Note> search;

    @Before
    public void aConversation()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        bar = new ChatSearchSession.Bar(new LinearLayout(context), new TextView(context), new ImageButton(context),
                                        new ImageButton(context), "%1$d of %2$d", "Nothing found",
                                        new ImageButton(context), "Show as list", "Show in chat");
        bar.root.setVisibility(View.GONE);
        // The oldest first, as a log holds them.
        log.addAll(Arrays.asList(new Note(1, "Salam, are you coming?"), new Note(2, "Sent you the route plan"),
                                 new Note(3, "Birch added the photo"), new Note(4, "Thanks, I will take a look"),
                                 new Note(5, "The end")));
        log.get(2).words = null;
        search = new ChatSearchSession<>(new ChatSearchSession.Host<Note>()
        {
            @Override
            public List<Note> messages()
            {
                return new ArrayList<>(log);
            }

            @Override
            public long idOf(final Note n)
            {
                return n.id;
            }

            @Override
            public String sourceOf(final Note n)
            {
                return String.valueOf(n.words);
            }

            @Override
            public String wordsOf(final Note n)
            {
                wordsMade++;
                return n.words;
            }

            @Override
            public void bringUp(final long id)
            {
                brought.add(id);
            }

            @Override
            public void highlight(@Nullable final String query)
            {
                highlighted.add(query);
            }

            /** Ours the even ids, PersonC's the odd ones. */
            @Override
            public String authorOf(final Note n)
            {
                return (n.id % 2 == 0) ? "" : "birch";
            }

            @Override
            public ChatSearchSession.Who whoOf(final Note n)
            {
                whoAsked.add(authorOf(n));
                return (n.id % 2 == 0) ? new ChatSearchSession.Who(true, "You", "Ample", 0, null)
                                       : new ChatSearchSession.Who(false, "Birch", "Birch", 3, null);
            }

            @Override
            public long timeOf(final Note n)
            {
                return n.id * 1000L;
            }
        }, new Handler(Looper.getMainLooper()), run -> {
            if (queued)
            {
                matcherQueue.add(run);
            }
            else
            {
                run.run();
            }
        }, bar, new ChatSearchSession.Results()
        {
            @Override
            public void show(final List<ChatSearchSession.Hit> hits, @Nullable final String query, final long current)
            {
                final List<Long> ids = new ArrayList<>();
                for (final ChatSearchSession.Hit hit : hits)
                {
                    ids.add(hit.id);
                }
                listed.add(ids + " " + query + " " + current);
                lastShown = hits;
            }

            @Override
            public void hide()
            {
                listed.add("hidden");
            }
        });
        search.open();
    }

    @After
    public void closed()
    {
        search.close();
    }

    @Test
    public void the_bar_takes_its_place_and_says_nothing_yet()
    {
        assertEquals(View.VISIBLE, bar.root.getVisibility());
        assertEquals("", bar.counter.getText().toString());
        assertFalse(bar.older.isEnabled());
        assertFalse(bar.newer.isEnabled());
        // KHANDAQ (inbox #181): the log first; the button offers the list.
        assertFalse(search.listShown());
        assertEquals("Show as list", bar.list.getContentDescription().toString());
        assertTrue(listed.isEmpty());
    }

    // ---- KHANDAQ (inbox #181): the list of what the search found ----

    @Test
    public void the_button_shows_the_messages_found_as_a_list_the_newest_first_with_who_and_when()
    {
        search.ask("a");
        wait(250);
        assertEquals(Collections.singletonList(4L), brought);
        bar.list.performClick();
        assertTrue(search.listShown());
        assertEquals(Collections.singletonList("[4, 2, 1] a 4"), listed);
        assertEquals("Show in chat", bar.list.getContentDescription().toString());
        // Who wrote each, asked once a writer: ours (4, 2), then PersonC's (1).
        assertEquals(Arrays.asList("", "birch"), whoAsked);
        final ChatSearchSession.Hit newest = lastShown.get(0);
        assertEquals("Thanks, I will take a look", newest.words);
        assertTrue(newest.who.ours);
        assertEquals("You", newest.who.name);
        assertEquals(4000L, newest.timeMs);
        final ChatSearchSession.Hit oldest = lastShown.get(2);
        assertFalse(oldest.who.ours);
        assertEquals("Birch", oldest.who.name);
        assertEquals(3, oldest.who.tone);
        assertEquals(1000L, oldest.timeMs);
        // The button again: the log, where the steps stand.
        bar.list.performClick();
        assertFalse(search.listShown());
        assertEquals("hidden", listed.get(listed.size() - 1));
        assertEquals("Show as list", bar.list.getContentDescription().toString());
        assertEquals("nothing brought up by the list", Collections.singletonList(4L), brought);
    }

    @Test
    public void a_tap_on_a_row_stands_the_steps_at_its_message_brings_it_up_and_takes_the_list_away()
    {
        search.ask("a");
        wait(250);
        search.showList();
        search.goTo(1L);
        assertFalse(search.listShown());
        assertEquals(Arrays.asList("[4, 2, 1] a 4", "hidden"), listed);
        assertEquals(Arrays.asList(4L, 1L), brought);
        assertEquals("3 of 3", bar.counter.getText().toString());
        assertFalse(bar.older.isEnabled());
        assertTrue(bar.newer.isEnabled());
        // It opens again at the row the steps stand at.
        search.showList();
        assertEquals("[4, 2, 1] a 1", listed.get(listed.size() - 1));
        // A message no longer found is no step.
        search.goTo(3L);
        assertTrue(search.listShown());
    }

    @Test
    public void a_step_takes_the_list_away_and_shows_its_message_in_the_log()
    {
        search.ask("a");
        wait(250);
        search.showList();
        bar.older.performClick();
        assertFalse(search.listShown());
        assertEquals(Arrays.asList("[4, 2, 1] a 4", "hidden"), listed);
        assertEquals(Arrays.asList(4L, 2L), brought);
        assertEquals("2 of 3", bar.counter.getText().toString());
    }

    @Test
    public void the_list_follows_the_query_and_is_empty_while_it_finds_nothing()
    {
        search.ask("a");
        wait(250);
        search.showList();
        search.ask("route");
        wait(250);
        assertEquals("[2] route 2", listed.get(listed.size() - 1));
        // White space alone: at once, empty.
        search.ask("   ");
        assertEquals("[] null -1", listed.get(listed.size() - 1));
        search.ask("zzqxj");
        wait(250);
        assertEquals("[] zzqxj -1", listed.get(listed.size() - 1));
        assertEquals("Nothing found", bar.counter.getText().toString());
        assertTrue("the list stays until it is asked away", search.listShown());
    }

    @Test
    public void back_takes_the_list_away_once_and_the_search_closing_takes_it_too()
    {
        search.ask("the");
        wait(250);
        search.showList();
        assertTrue(search.hideList());
        assertFalse("Back closes the search next", search.hideList());
        assertTrue(search.isOpen());
        search.showList();
        search.close();
        assertFalse(search.listShown());
        assertEquals("hidden", listed.get(listed.size() - 1));
        assertEquals("Show as list", bar.list.getContentDescription().toString());
        // A closed search shows no list.
        search.showList();
        assertFalse(search.listShown());
    }

    @Test
    public void a_query_is_looked_for_250_ms_after_its_last_change_and_brings_the_newest_up()
    {
        search.ask("th");
        wait(100);
        search.ask("the ");
        wait(249);
        assertTrue("not yet", brought.isEmpty());
        assertTrue(highlighted.isEmpty());
        assertEquals("", bar.counter.getText().toString());
        wait(1);
        // "The end" (5) and "Sent you the route plan" (2): never "PersonC added the photo", a line of the service.
        assertEquals(Collections.singletonList(5L), brought);
        assertEquals(Collections.singletonList("the"), highlighted);
        assertEquals("1 of 2", bar.counter.getText().toString());
        assertTrue(bar.older.isEnabled());
        assertFalse(bar.newer.isEnabled());
    }

    @Test
    public void nothing_found_says_so_at_once_and_brings_nothing_up()
    {
        search.ask("zzqxj");
        wait(250);
        assertEquals("Nothing found", bar.counter.getText().toString());
        assertTrue(brought.isEmpty());
        assertFalse(bar.older.isEnabled());
        assertFalse(bar.newer.isEnabled());
    }

    @Test
    public void a_query_of_white_space_alone_says_nothing_and_takes_the_highlight_away_at_once()
    {
        search.ask("route");
        wait(250);
        assertEquals("1 of 1", bar.counter.getText().toString());
        search.ask("  　");
        // At once, no wait.
        assertEquals("", bar.counter.getText().toString());
        assertEquals(Arrays.asList("route", null), highlighted);
        wait(500);
        assertEquals(Collections.singletonList(2L), brought);
    }

    @Test
    public void up_steps_to_older_messages_down_to_newer_and_each_stands_still_at_its_end()
    {
        search.ask("a");
        wait(250);
        // "Salam, are you coming?" (1), "Sent you the route plan" (2), "Thanks, I will take a look" (4); not 3.
        assertEquals("1 of 3", bar.counter.getText().toString());
        assertEquals(Collections.singletonList(4L), brought);
        bar.older.performClick();
        assertEquals("2 of 3", bar.counter.getText().toString());
        search.older();
        assertEquals("3 of 3", bar.counter.getText().toString());
        assertFalse(bar.older.isEnabled());
        search.older();
        assertEquals("up stands still at the oldest", Arrays.asList(4L, 2L, 1L), brought);
        bar.newer.performClick();
        assertEquals("2 of 3", bar.counter.getText().toString());
        search.newer();
        assertEquals("1 of 3", bar.counter.getText().toString());
        assertFalse(bar.newer.isEnabled());
        search.newer();
        assertEquals("down stands still at the newest", Arrays.asList(4L, 2L, 1L, 2L, 4L), brought);
    }

    @Test
    public void a_newer_query_cancels_the_one_before()
    {
        queued = true;
        search.ask("route");
        wait(250);
        assertEquals(1, matcherQueue.size());
        search.ask("thanks");
        // The first look runs late: what it found is no answer any more.
        matcherQueue.remove(0).run();
        wait(1);
        assertTrue(highlighted.isEmpty());
        assertTrue(brought.isEmpty());
        wait(250);
        matcherQueue.remove(0).run();
        wait(1);
        assertEquals(Collections.singletonList("thanks"), highlighted);
        assertEquals(Collections.singletonList(4L), brought);
    }

    @Test
    public void a_change_of_the_log_is_looked_through_again_and_the_steps_stay_on_their_message()
    {
        search.ask("the");
        wait(250);
        search.older();
        assertEquals("2 of 2", bar.counter.getText().toString());
        assertEquals(Arrays.asList(5L, 2L), brought);

        log.add(new Note(6, "And the rest from the mosque"));
        search.logChanged();
        wait(250);
        assertEquals("the steps stand on the same message", "3 of 3", bar.counter.getText().toString());
        assertEquals("and nothing is brought up again", Arrays.asList(5L, 2L), brought);
    }

    @Test
    public void the_words_of_a_message_are_made_once_until_it_changes()
    {
        search.ask("the");
        wait(250);
        assertEquals(5, wordsMade);
        search.ask("route");
        wait(250);
        assertEquals("kept", 5, wordsMade);
        log.get(0).words = "Salam, the route is long";
        search.ask("the route");
        wait(250);
        assertEquals("only the message that changed", 6, wordsMade);
        assertEquals("1 of 2", bar.counter.getText().toString());
    }

    @Test
    public void closing_cancels_what_waits_takes_the_highlight_away_and_hides_the_bar()
    {
        search.ask("the");
        wait(250);
        search.ask("route");
        search.close();
        assertEquals(Arrays.asList("the", null), highlighted);
        assertEquals(View.GONE, bar.root.getVisibility());
        wait(500);
        assertEquals(Collections.singletonList(5L), brought);
        assertEquals(Arrays.asList("the", null), highlighted);
        // A query to a closed search looks for nothing.
        search.ask("route");
        wait(500);
        assertEquals(Collections.singletonList(5L), brought);
        assertFalse(search.isOpen());
    }

    @Test
    public void both_chats_open_it_with_their_search_and_give_it_the_place_of_the_field()
    {
        for (final String[] chat : new String[][]{
                {"MessageListActivity.java", "private void enterChatSearchMode()", "private void exitChatSearchMode()",
                        "ChatSearchWords.of(m)", "activity_message_list.xml"},
                {"GroupMessageListActivity.java", "private void enterGroupSearchMode()",
                        "private void exitGroupSearchMode()", "ChatSearchWords.ofGroup(m)",
                        "activity_group_message_list.xml"}})
        {
            final String screen = read("src/main/java/com/zoffcc/applications/trifa/" + chat[0]);
            final String enter = body(screen, chat[1]);
            assertTrue(chat[0], enter.indexOf("chatSearch.open();") > enter.indexOf("searchTakesComposer(true);"));
            final String exit = body(screen, chat[2]);
            assertTrue(chat[0], exit.indexOf("searchTakesComposer(false);") > exit.indexOf("chatSearch.close();"));
            assertTrue(chat[0], screen.contains(chat[3]));
            assertTrue(chat[0], screen.contains("ChatSearchSession.Bar.in(findViewById(android.R.id.content))"));
            assertTrue(chat[0], body(screen, "protected void onDestroy()").contains("chatSearch.close();"));
            assertTrue(chat[4], read("src/main/res/layout/" + chat[4]).contains("<include layout=\"@layout/chat_search_steps\" />"));
        }
    }

    /**
     * The hand pass of 15.12.2026: the panels draw the field and the line under it again on their own, whenever the
     * chat's state changes, and gave them back under an open search (a group's on the next tick of its network, a
     * person's line on a step); the group's X on an empty query folded nothing, so its search stayed open.
     */
    @Test
    public void the_field_stays_away_while_the_search_holds_its_place_and_comes_back_as_the_chat_says()
    {
        final String main = "src/main/java/com/zoffcc/applications/trifa/";
        for (final String[] chat : new String[][]{{"MessageListActivity.java", "AirChatPanel.java"},
                {"GroupMessageListActivity.java", "AirGroupPanel.java"}})
        {
            // The place of the field is AirFieldHold's (redesign v2, C03 Select: Select's bar holds it too).
            final String screen = read(main + chat[0]);
            final String takes = body(screen, "private void searchTakesComposer(final boolean takes)");
            assertTrue(chat[0], takes.contains("fieldHold.search(takes);"));
            assertTrue(chat[0], body(screen, "private final class FieldPlace implements AirFieldHold.Chat")
                    .contains("airPanel.searchHoldsTheField(held);"));
            final String holds = body(read(main + chat[1]), "void searchHoldsTheField(final boolean holds)");
            assertTrue(chat[1], holds.contains("searchHolds = holds;"));
        }
        // The panel is told last, once the hold has kept what it took or given it back.
        final String apply = body(read(main + "AirFieldHold.java"), "private void apply()");
        final int told = apply.indexOf("chat.panelHolds(held);");
        assertTrue(told > apply.indexOf("composerBefore = away(composer);"));
        assertTrue(told > apply.indexOf("back(composer, composerBefore);"));
        final String person = read(main + "AirChatPanel.java");
        assertTrue(body(person, "private void updateHintRow()").contains("!searchHolds && (hasHint || hasCounter)"));

        final String group = read(main + "AirGroupPanel.java");
        assertTrue(body(group, "private void updateHintRow()").contains("if (searchHolds || "));
        final String holds = body(group, "void searchHoldsTheField(final boolean holds)");
        assertTrue(holds, holds.contains("show(shown);"));
        final String show = body(group, "void show(final Snapshot s)");
        // Last in show(): whatever the group's state set before, the field, its line and the read-only bar give way.
        final String last = show.substring(show.lastIndexOf("if (searchHolds)"));
        for (final String view : new String[]{"composer", "hintRow", "readOnly"})
        {
            assertTrue(view, last.contains(view + ".setVisibility(View.GONE);"));
        }
        assertFalse(last, last.contains("View.VISIBLE"));
        // A reply begun in a field the search held goes with the field when the group can no longer take it, or when
        // the place on screen, a topic, takes nothing yet (GRP-16).
        assertEquals(3, count(show, "if ((composer.getVisibility() == View.VISIBLE) || searchHolds)"));

        final String screen = read(main + "GroupMessageListActivity.java");
        assertTrue(screen.contains("messageSearchView.setIconifiedByDefault(true);"));
        assertFalse(screen.contains("messageSearchView.setIconifiedByDefault(false);"));
        assertTrue(body(screen, "messageSearchView.setOnCloseListener(").contains("exitGroupSearchMode();"));
    }

    /**
     * The bar of a reply or an edit begun (chat_reply_preview_bar) stands over the field, out of the field's own view:
     * under an open search it stayed over the bar of the steps (the walk of 15.12.2026). It waits under the search now,
     * one begun while the search is open too, and comes back with the field.
     */
    @Test
    public void the_bar_of_a_reply_begun_waits_under_the_search_and_comes_back_with_the_field()
    {
        final String main = "src/main/java/com/zoffcc/applications/trifa/";
        // The hold of the place of the field tells the bar (AirFieldHold, for the search and for Select's bar).
        assertTrue(body(read(main + "AirFieldHold.java"), "private void apply()").contains(
                "ChatReplyPreviewController.searchHoldsTheField(held, this::giveBack);"));
        final String bar = read(main + "ChatReplyPreviewController.java");
        final String holds = body(bar, "static void searchHoldsTheField(final boolean holds, @Nullable final Runnable closer)");
        assertTrue(holds, holds.contains("searchHolds = holds;"));
        assertTrue(holds, holds.contains("hideBar();"));
        assertTrue(holds, holds.contains("((pendingReply != null) || isEditActive())"));
        // A reply or an edit begun while the search holds keeps its bar out of sight until the search closes.
        for (final String head : new String[]{"private static void show(", "private static void showEditBar("})
        {
            final String shows = body(bar, head);
            assertTrue(head, shows.contains("bar.setVisibility(searchHolds ? View.GONE : View.VISIBLE);"));
            assertFalse(head, shows.contains("bar.setVisibility(View.VISIBLE);"));
        }
        // Only hideBar, show, showEditBar and searchHoldsTheField set it: no other way shows the bar under a search.
        assertEquals(4, count(bar, "bar.setVisibility("));
        // A chat screen opens with no search held, and one that goes leaves none held.
        assertTrue(body(bar, "static void bind(final Activity activity").contains("searchHolds = false;"));
        assertTrue(body(bar, "static void unbind(").contains("searchHolds = false;"));
    }

    /**
     * Reply or Edit chosen while the search is open closes it, as Telegram does (the owner's word of 15.12.2026): the
     * field comes back at once with the bar, where it waited out of sight and the one who chose it saw nothing happen.
     * A reply a draft restores when the chat opens closes nothing.
     */
    @Test
    public void reply_or_edit_chosen_under_the_search_closes_it_and_the_field_comes_back_with_the_bar()
    {
        final String main = "src/main/java/com/zoffcc/applications/trifa/";
        for (final String[] chat : new String[][]{{"MessageListActivity.java", "exitChatSearchMode();"},
                {"GroupMessageListActivity.java", "exitGroupSearchMode();"}})
        {
            final String screen = read(main + chat[0]);
            // Closed as its X closes it on an empty query, and left by hand if the close listener did not.
            final String close = body(screen, "private void closeSearchForTheField()");
            assertTrue(chat[0], close.indexOf("messageSearchView.setIconified(true);")
                                > close.indexOf("messageSearchView.setQuery(\"\", false);"));
            final int held = close.indexOf("if ((fieldHold != null) && fieldHold.searchHolds())");
            assertTrue(chat[0], (held >= 0) && (close.indexOf(chat[1]) > held));
            // The hold closes it so: AirFieldHold.giveBack, for Reply or Edit chosen while the search holds the place.
            assertTrue(chat[0], body(screen, "private final class FieldPlace implements AirFieldHold.Chat")
                    .contains("closeSearchForTheField();"));
        }
        final String bar = read(main + "ChatReplyPreviewController.java");
        final String closes = body(bar, "private static void closeTheSearch()");
        assertTrue(closes, closes.contains("if (searchHolds && (close != null))"));
        assertTrue(closes, closes.contains("close.run();"));
        // The search closes before the bar is shown, so the bar shows with the field.
        final String show = body(bar, "private static void show(");
        assertTrue(show, show.indexOf("closeTheSearch();") > show.indexOf("if (focus)"));
        assertTrue(show, show.indexOf("closeTheSearch();") < show.indexOf("bar.setVisibility("));
        final String edit = body(bar, "private static void showEditBar(");
        assertTrue(edit, edit.indexOf("closeTheSearch();") >= 0);
        assertTrue(edit, edit.indexOf("closeTheSearch();") < edit.indexOf("bar.setVisibility("));
        // A reply restored with a draft is no reply chosen: it closes no search.
        assertTrue(body(bar, "static void restoreReply(").contains("show(context, meta, false);"));
        for (final String chosen : new String[]{"static void startReplyToMessage(", "static void startReplyToGroupMessage(",
                "static void startReplyToPlainText("})
        {
            assertTrue(chosen, body(bar, chosen).contains("show(context, meta, true);"));
        }
        // The closer goes with the hold, with a new chat screen and with one that goes.
        final String holds = body(bar, "static void searchHoldsTheField(final boolean holds, @Nullable final Runnable closer)");
        assertTrue(holds, holds.contains("closesTheSearch = holds ? closer : null;"));
        assertTrue(body(bar, "static void bind(final Activity activity").contains("closesTheSearch = null;"));
        assertTrue(body(bar, "static void unbind(").contains("closesTheSearch = null;"));
    }

    private static int count(final String text, final String part)
    {
        int n = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            n++;
        }
        return n;
    }

    private static String read(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final java.io.File f = new java.io.File(root + path);
            if (f.isFile())
            {
                try
                {
                    return new String(java.nio.file.Files.readAllBytes(f.toPath()),
                                      java.nio.charset.StandardCharsets.UTF_8);
                }
                catch (java.io.IOException e)
                {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError(path + " not found from " + new java.io.File("").getAbsolutePath());
    }

    /** The body of the method that starts with {@code head}: from its first brace to the one that closes it. */
    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head, at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if ((c == '}') && (--depth == 0))
            {
                return text.substring(open, i + 1);
            }
        }
        throw new AssertionError(head);
    }

    private static void wait(final int ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }
}
