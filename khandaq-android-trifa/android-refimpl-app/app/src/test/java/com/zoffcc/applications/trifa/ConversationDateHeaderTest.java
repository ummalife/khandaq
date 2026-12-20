package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #178, 21.12.2026): the day that floats over the top of the log while the person moves it: it comes
 * with the first move that has a day to show, stays while the log moves, fades out 1.2 s after the log stops, comes
 * back if the log moves before it went, and never shows a blank plate or comes for a move the person did not make.
 * Then where it stands: in the log's own frame under the pinned message (and the Community's card in a group), so the
 * header with its search, the bar of the messages picked and the field are never under it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ConversationDateHeaderTest
{
    private static final String RES = "src/main/res/";
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    /** The tokens tap and layout (kq_dur_tap, kq_dur_layout): this JVM has no app resources to read them from. */
    private static final long FADE_IN_MS = 120L;
    private static final long FADE_OUT_MS = 280L;

    private TextView plate;
    private ConversationDateHeader header;

    @Before
    public void setUp()
    {
        // On a screen, as in a chat: a view not in a window keeps what it was given to run later until it is in one.
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        plate = new TextView(screen);
        plate.setText("");
        plate.setVisibility(View.INVISIBLE);
        screen.setContentView(plate);
        header = new ConversationDateHeader(plate, FADE_IN_MS, FADE_OUT_MS);
    }

    private static void waitMs(final long ms)
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private long fadeOutMs()
    {
        return FADE_OUT_MS;
    }

    @Test
    public void a_blank_day_never_shows()
    {
        assertFalse(ConversationDateHeader.shows(null));
        assertFalse(ConversationDateHeader.shows(""));
        assertFalse(ConversationDateHeader.shows(" "));
        assertTrue(ConversationDateHeader.shows("Today"));
        header.show();
        waitMs(500);
        assertEquals(View.INVISIBLE, plate.getVisibility());
        // The adapter's word for a row it cannot read, or for no row at all, is a space.
        header.setDay(" ");
        waitMs(500);
        assertEquals(View.INVISIBLE, plate.getVisibility());
    }

    @Test
    public void a_log_emptied_takes_the_plate_and_its_old_day_away()
    {
        header.setDay("Today");
        header.show();
        waitMs(200);
        assertEquals(View.VISIBLE, plate.getVisibility());
        header.setDay(" ");
        assertEquals(View.INVISIBLE, plate.getVisibility());
        assertEquals("", plate.getText().toString());
        header.hide();
        // The next move over the empty log brings no plate with the old day.
        header.show();
        waitMs(500);
        assertEquals(View.INVISIBLE, plate.getVisibility());
    }

    @Test
    public void the_plate_comes_with_the_move_and_fades_out_after_the_stop()
    {
        header.setDay("Yesterday");
        header.show();
        waitMs(200);
        assertEquals(View.VISIBLE, plate.getVisibility());
        assertEquals(1f, plate.getAlpha(), 0.001f);
        assertEquals("Yesterday", plate.getText().toString());
        // The day follows the topmost message while the log moves.
        header.setDay("Today");
        assertEquals("Today", plate.getText().toString());
        header.hide();
        waitMs(ConversationDateHeader.STAYS_MS - 50);
        assertEquals(View.VISIBLE, plate.getVisibility());
        assertEquals(1f, plate.getAlpha(), 0.001f);
        waitMs(50 + fadeOutMs() + 50);
        assertEquals(View.INVISIBLE, plate.getVisibility());
    }

    @Test
    public void a_move_before_it_went_keeps_it()
    {
        header.setDay("Today");
        header.show();
        waitMs(200);
        header.hide();
        // The fade-out has begun: the log moves again.
        waitMs(ConversationDateHeader.STAYS_MS + fadeOutMs() / 2);
        header.show();
        waitMs(fadeOutMs() + 200);
        assertEquals(View.VISIBLE, plate.getVisibility());
        assertEquals(1f, plate.getAlpha(), 0.001f);
        // And the move before the timer ran out cancels it.
        header.hide();
        waitMs(ConversationDateHeader.STAYS_MS / 2);
        header.show();
        waitMs(ConversationDateHeader.STAYS_MS + fadeOutMs());
        assertEquals(View.VISIBLE, plate.getVisibility());
    }

    @Test
    public void a_move_that_began_without_a_day_shows_its_first_one()
    {
        header.show();
        assertEquals(View.INVISIBLE, plate.getVisibility());
        header.setDay("11 November");
        waitMs(200);
        assertEquals(View.VISIBLE, plate.getVisibility());
        assertEquals("11 November", plate.getText().toString());
    }

    @Test
    public void a_scroll_the_person_did_not_make_brings_no_plate()
    {
        // A jump, a new message or opening the chat scroll the log with no drag: the day changes, nothing shows.
        header.setDay("Today");
        waitMs(500);
        assertEquals(View.INVISIBLE, plate.getVisibility());
        header.show();
        waitMs(200);
        header.hide();
        waitMs(ConversationDateHeader.STAYS_MS + fadeOutMs() + 100);
        header.setDay("Yesterday");
        waitMs(500);
        assertEquals(View.INVISIBLE, plate.getVisibility());
    }

    @Test
    public void the_plate_stands_in_the_log_under_the_pinned_message()
    {
        final String chat = ChatPinsTest.bare(ChatPinsTest.read(RES + "layout/message_list_layout.xml"));
        final String group = ChatPinsTest.bare(ChatPinsTest.read(RES + "layout/group_message_list_layout.xml"));
        final String plate = "<TextViewandroid:id=\"@+id/scroll_date_header\"";
        // The plate's row is laid under the pinned bar of a person's chat and under the Community's card of a group,
        // which stands under the group's pinned bar.
        assertTrue(chat.contains("android:layout_below=\"@id/air_pinned_bar\"android:layout_alignWithParentIfMissing="
                                 + "\"true\"android:gravity=\"center_horizontal\"android:orientation=\"horizontal\">"
                                 + plate));
        assertTrue(group.contains("android:layout_below=\"@id/air_community_card\""));
        assertTrue(group.indexOf("android:id=\"@+id/air_community_card\"") < group.indexOf(plate));
        // The header with its search and the bar of the messages picked are the activity's, never the log's.
        for (final String layout : new String[]{chat, group})
        {
            assertFalse(layout.contains("@layout/air_query_field"));
            assertFalse(layout.contains("@layout/chat_select_bar"));
        }
        for (final String activity : new String[]{"activity_message_list.xml", "activity_group_message_list.xml"})
        {
            final String s = ChatPinsTest.bare(ChatPinsTest.read(RES + "layout/" + activity));
            assertTrue(activity, s.contains("layout=\"@layout/air_query_field\""));
            assertTrue(activity, s.contains("<includelayout=\"@layout/chat_select_bar\"/>"));
        }
    }

    @Test
    public void the_fades_are_the_kit_tokens_capped_for_reduced_motion()
    {
        final String s = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "ConversationDateHeader.java"));
        assertTrue(s.contains("this(tv2,AirUi.duration(context,R.integer.kq_dur_tap),AirUi.duration(context,"
                              + "R.integer.kq_dur_layout));"));
        assertTrue(s.contains("tv.animate().alpha(1f).setDuration(inMs).start();"));
        assertTrue(s.contains("tv.animate().alpha(0f).setDuration(outMs).withEndAction(()->tv.setVisibility("
                              + "View.INVISIBLE)).start();"));
        assertEquals(1200L, ConversationDateHeader.STAYS_MS);
        // The slide from the top is gone with its two animations.
        assertFalse(s.contains("R.anim.slide_from_top"));
        assertFalse(new java.io.File(RES + "anim/slide_from_top.xml").exists());
        assertFalse(new java.io.File(RES + "anim/slide_to_top.xml").exists());
    }

    @Test
    public void the_three_logs_give_the_plate_its_day_as_they_scroll()
    {
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java",
                                                  "ConferenceMessageListFragment.java"})
        {
            final String s = ChatPinsTest.bare(ChatPinsTest.read(JAVA + fragment));
            assertTrue(fragment, s.contains("conversationDateHeader.setDay(adapter.getDateHeaderText(pastVisibleItems));"));
            assertFalse(fragment, s.contains("scrollDateHeader.setText(adapter.getDateHeaderText("));
            assertTrue(fragment, s.contains("conversationDateHeader.show();"));
            assertTrue(fragment, s.contains("conversationDateHeader.hide();"));
        }
    }
}
