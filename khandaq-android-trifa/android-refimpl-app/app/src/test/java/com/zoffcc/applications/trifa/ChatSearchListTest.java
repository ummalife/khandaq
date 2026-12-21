package com.zoffcc.applications.trifa;

import android.content.Context;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the line of a row of the list
 * of what a search found (from the first character that is no white space; past 24 units to the first place, from the
 * first word that begins in the 16 before it, behind an ellipsis; line breaks are spaces), a row bound to a message
 * found (who, the day, the places marked, the selected ground of the row the steps stand at, what the screen reader
 * hears), and the wiring of both chats.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatSearchListTest
{
    private static final String MAIN = "src/main/";

    private static List<int[]> places(final String query, final String words)
    {
        return ChatSearch.places(query, words);
    }

    private static String placesOf(final ChatSearchList.Line line)
    {
        final StringBuilder out = new StringBuilder();
        for (final int[] place : line.places)
        {
            out.append(out.length() > 0 ? " " : "").append(place[0]).append('+').append(place[1]);
        }
        return out.toString();
    }

    // ---- the line ----

    @Test
    public void a_place_near_the_start_keeps_the_words_from_their_start()
    {
        final String words = "Salam, are you coming?";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("are", words));
        assertEquals(words, line.text);
        assertEquals("7+3", placesOf(line));
        assertFalse(line.cut);
    }

    @Test
    public void the_line_starts_at_the_first_character_that_is_no_white_space_and_breaks_are_spaces()
    {
        final String words = " \n\u3000Hello there\nand you";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("you", words));
        assertEquals("Hello there and you", line.text);
        assertEquals("16+3", placesOf(line));
        assertFalse(line.cut);
    }

    @Test
    public void a_place_far_in_starts_the_line_at_the_first_word_in_the_16_before_it_behind_an_ellipsis()
    {
        final String words = "aaaa bbbb cccc dddd eeee ffff gggg hhhh target here, and target again";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("target", words));
        // "target" at 40: 40 past the start, more than 24; the words beginning in 24..39 are "ffff" (25) and on.
        assertEquals("\u2026ffff gggg hhhh target here, and target again", line.text);
        assertEquals("16+6 33+6", placesOf(line));
        assertTrue(line.cut);
        assertEquals("ffff gggg hhhh target here, and target again", line.spoken());
    }

    @Test
    public void exactly_24_in_still_starts_at_the_start()
    {
        final String words = "123456789012345678901234target";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("target", words));
        assertEquals(words, line.text);
        assertFalse(line.cut);
        final String further = "1234567890123456789012345target";
        final ChatSearchList.Line moved = ChatSearchList.line(further, places("target", further));
        assertEquals("\u2026target", moved.text);
        assertEquals("1+6", placesOf(moved));
    }

    @Test
    public void with_no_word_beginning_before_it_the_line_starts_at_the_place()
    {
        final String words = "https://example.org/a/very/long/path/that/goes/on/and/on/target";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("target", words));
        assertEquals("\u2026target", line.text);
        assertEquals("1+6", placesOf(line));
    }

    @Test
    public void the_places_count_in_utf16_units_and_a_long_line_never_ends_in_half_a_pair()
    {
        // Arabic with its harakat, then the place: the units count, as the places do.
        final String words = "\u0627\u0644\u0633\u0651\u064e\u0644\u0627\u0645\u064f \u0639\u064e\u0644\u064e\u064a\u0652"
                             + "\u0643\u064f\u0645\u0652 \u0648\u064e\u0631\u064e\u062d\u0652\u0645\u064e\u0629\u064f "
                             + "\u0627\u0644\u0644\u0647 \u0645\u0648\u0639\u062f";
        final ChatSearchList.Line line = ChatSearchList.line(words, places("\u0645\u0648\u0639\u062f", words));
        assertTrue(line.cut);
        assertTrue(line.text.endsWith("\u0627\u0644\u0644\u0647 \u0645\u0648\u0639\u062f"));
        final int[] place = line.places.get(0);
        assertEquals("\u0645\u0648\u0639\u062f", line.text.substring(place[0], place[0] + place[1]));

        final StringBuilder faces = new StringBuilder("a");
        for (int i = 0; i < 200; i++)
        {
            faces.append("\uD83D\uDE00");
        }
        final ChatSearchList.Line longLine = ChatSearchList.line(faces.toString(), places("a", faces.toString()));
        assertEquals(ChatSearchList.MOST - 1, longLine.text.length());
        assertTrue(Character.isLowSurrogate(longLine.text.charAt(longLine.text.length() - 1)));
    }

    @Test
    public void no_words_no_line_and_a_query_that_looks_for_nothing_marks_nothing()
    {
        assertEquals("", ChatSearchList.line(null, null).text);
        final ChatSearchList.Line line = ChatSearchList.line("Thanks, I will take a look", null);
        assertEquals("Thanks, I will take a look", line.text);
        assertTrue(line.places.isEmpty());
    }

    // ---- a row ----

    /** A row with the views of air_message_row (a unit test has no layouts of the app). */
    private static View row(final Context context)
    {
        final FrameLayout row = new FrameLayout(context);
        final AirTileView tile = new AirTileView(context);
        tile.setId(R.id.air_message_tile);
        row.addView(tile);
        for (final int id : new int[]{R.id.air_message_title, R.id.air_message_time, R.id.air_message_snippet})
        {
            final TextView text = new TextView(context);
            text.setId(id);
            row.addView(text);
        }
        return row;
    }

    private static long march14of2025()
    {
        final Calendar day = Calendar.getInstance();
        day.set(2025, Calendar.MARCH, 14, 10, 30, 0);
        return day.getTimeInMillis();
    }

    @Test
    public void a_row_says_who_wrote_it_the_day_and_the_line_with_the_places_marked()
    {
        final Context context = AirReactionFacesTest.appContext();
        final View row = row(context);
        final long time = march14of2025();
        final ChatSearchSession.Hit hit = new ChatSearchSession.Hit(
                7L, "Sent you the route plan, the route is long",
                new ChatSearchSession.Who(false, "Bilal", "Bilal", 3, null), time);
        ChatSearchList.bind(row, hit, "route", false);

        final AirTileView tile = row.findViewById(R.id.air_message_tile);
        assertEquals(AirTileView.Kind.PERSON, tile.kind());
        assertEquals("Bilal", ((TextView) row.findViewById(R.id.air_message_title)).getText().toString());
        final TextView day = row.findViewById(R.id.air_message_time);
        final String expectedDay = ChatListUiHelper.format_chat_list_time(context, time);
        assertEquals(expectedDay, day.getText().toString());
        assertEquals(View.VISIBLE, day.getVisibility());

        final CharSequence line = ((TextView) row.findViewById(R.id.air_message_snippet)).getText();
        assertEquals("Sent you the route plan, the route is long", line.toString());
        final BackgroundColorSpan[] marks = ((Spanned) line).getSpans(0, line.length(), BackgroundColorSpan.class);
        assertEquals(2, marks.length);
        final List<Integer> starts = Arrays.asList(((Spanned) line).getSpanStart(marks[0]),
                                                   ((Spanned) line).getSpanStart(marks[1]));
        Collections.sort(starts);
        assertEquals(Arrays.asList(13, 29), starts);
        assertEquals(AirUi.color(context, R.color.kq_selected), marks[0].getBackgroundColor());

        assertFalse(row.isActivated());
        assertEquals(AirTranscript.spokenName("Bilal") + ", Sent you the route plan, the route is long, " + expectedDay,
                     row.getContentDescription().toString());
    }

    @Test
    public void ours_is_your_own_tile_named_you_and_the_row_the_steps_stand_at_is_selected()
    {
        final Context context = AirReactionFacesTest.appContext();
        final View row = row(context);
        final ChatSearchSession.Hit hit = new ChatSearchSession.Hit(
                8L, "aaaa bbbb cccc dddd eeee ffff gggg hhhh target",
                new ChatSearchSession.Who(true, "You", "Amina", 0, null), 0L);
        ChatSearchList.bind(row, hit, "target", true);

        assertEquals(AirTileView.Kind.ME, ((AirTileView) row.findViewById(R.id.air_message_tile)).kind());
        assertEquals("You", ((TextView) row.findViewById(R.id.air_message_title)).getText().toString());
        // No time known: no day.
        assertEquals(View.GONE, row.findViewById(R.id.air_message_time).getVisibility());
        assertEquals("\u2026ffff gggg hhhh target",
                     ((TextView) row.findViewById(R.id.air_message_snippet)).getText().toString());
        assertTrue(row.isActivated());
        // The screen reader hears the words without the ellipsis.
        assertEquals(AirTranscript.spokenName("You") + ", ffff gggg hhhh target",
                     row.getContentDescription().toString());
    }

    // ---- the list ----

    /**
     * Window r7 (21.12.2026): the log under the list, only covered, was still in the tree the screen reader and the
     * walk read (a row's words were found in the bubble under it); it is invisible while the list shows.
     */
    @Test
    public void the_list_stands_over_the_log_and_hides_it_from_the_screen_reader_while_it_shows()
    {
        final Context context = AirReactionFacesTest.appContext();
        final FrameLayout root = new FrameLayout(context);
        final View log = new View(context);
        root.addView(log);
        final View gone = new View(context);
        gone.setVisibility(View.GONE);
        root.addView(gone);
        final RecyclerView list = new RecyclerView(context);
        list.setId(R.id.chat_search_list);
        list.setVisibility(View.GONE);
        root.addView(list);
        final ChatSearchList results = ChatSearchList.in(root, id -> {
        });
        assertNotNull(results);

        results.show(Collections.singletonList(new ChatSearchSession.Hit(7L, "the route", null, 0L)), "route", 7L);
        assertEquals(View.VISIBLE, list.getVisibility());
        assertEquals(1, list.getAdapter().getItemCount());
        assertEquals(7L, list.getAdapter().getItemId(0));
        assertEquals(View.INVISIBLE, log.getVisibility());
        assertEquals(View.GONE, gone.getVisibility());
        // It follows the query: nothing found, nothing listed, the log still hidden under it.
        results.show(Collections.emptyList(), "zzqxj", -1L);
        assertEquals(0, list.getAdapter().getItemCount());
        assertEquals(View.INVISIBLE, log.getVisibility());

        results.hide();
        assertEquals(View.GONE, list.getVisibility());
        assertEquals(View.VISIBLE, log.getVisibility());
        assertEquals("what was gone stays gone", View.GONE, gone.getVisibility());
        // A screen without the list has none.
        assertNull(ChatSearchList.in(new FrameLayout(context), id -> {
        }));
    }

    // ---- the wiring ----

    @Test
    public void both_chats_show_the_list_in_the_place_of_the_log_and_the_bar_offers_it_first()
    {
        for (final String[] chat : new String[][]{{"MessageListActivity.java", "activity_message_list.xml"},
                {"GroupMessageListActivity.java", "activity_group_message_list.xml"}})
        {
            final String screen = ChatPinsTest.bare(ChatPinsTest.read(MAIN + "java/com/zoffcc/applications/trifa/"
                                                                       + chat[0]));
            assertTrue(chat[0], screen.contains("ChatSearchSession.Bar.in(findViewById(android.R.id.content)),"
                                                + "ChatSearchList.in(findViewById(android.R.id.content),id->{"
                                                + "if(chatSearch!=null){chatSearch.goTo(id);}}));"));
            assertTrue(chat[0], screen.contains("publicChatSearchSession.WhowhoOf("));
            assertTrue(chat[0], screen.contains("publiclongtimeOf("));
            // Over the log, in its frame, after its fragment.
            final String layout = ChatPinsTest.read(MAIN + "res/layout/" + chat[1]);
            ChatPinsTest.assertInOrder(layout, "<fragment", "android:id=\"@+id/ml_fragment\"",
                                       "<include layout=\"@layout/chat_search_list\" />", "</FrameLayout>",
                                       "<include layout=\"@layout/chat_search_steps\" />");
        }
        final String steps = ChatPinsTest.read(MAIN + "res/layout/chat_search_steps.xml");
        ChatPinsTest.assertInOrder(steps, "android:id=\"@+id/chat_search_list_toggle\"",
                                   "android:contentDescription=\"@string/chat_search_show_list\"",
                                   "android:src=\"@drawable/kq_ic_list\"", "android:id=\"@+id/chat_search_counter\"",
                                   "android:id=\"@+id/chat_search_older\"", "android:id=\"@+id/chat_search_newer\"");
        final String list = ChatPinsTest.read(MAIN + "res/layout/chat_search_list.xml");
        assertTrue(list.contains("android:id=\"@+id/chat_search_list\""));
        assertTrue(list.contains("android:background=\"?attr/kqSurface\""));
        assertTrue(list.contains("android:visibility=\"gone\""));
        final String words = ChatPinsTest.read(MAIN + "res/values/strings.xml");
        assertTrue(words.contains("<string name=\"chat_search_show_list\">Show as list</string>"));
        assertTrue(words.contains("<string name=\"chat_search_show_chat\">Show in chat</string>"));
    }
}
