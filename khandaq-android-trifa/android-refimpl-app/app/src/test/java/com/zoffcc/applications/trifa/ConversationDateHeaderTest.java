package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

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
 * header with its search, the bar of the messages picked and the field are never under it. A day the log gives while
 * the window lays it out gets the plate the size of its words (inbox #243).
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

    @Rule
    public final Screens screens = new Screens();

    private TextView plate;
    private ConversationDateHeader header;

    @Before
    public void setUp()
    {
        // On a screen, as in a chat: a view not in a window keeps what it was given to run later until it is in one.
        final Activity screen = screens.build(Activity.class).setup().get();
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

    /**
     * KHANDAQ (inbox #243, 24.12.2026: a blank pill over the top of a group's log, standing still while the log moved
     * over its lines of who joined). The log gives the plate its day from inside the window's layout pass as well:
     * RecyclerView's onScrolled(0, 0) once a layout changed the rows it shows, as the chat opens or the Community's card
     * comes. The plate's row is laid out after the log in that same pass, and the plate was laid out with the size of
     * the words it had before, an empty plate with its paddings alone, its new words cut away; nothing measured it again
     * while the day stayed the same. As the three layouts: the log, then the row of the plate over it. The plate asks
     * to be measured again only for a new day given inside a layout pass: the same day asks nothing, and a day given
     * outside one is measured by the window as any text.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void a_day_the_log_gives_while_it_is_laid_out_gets_the_plate_its_size()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        final RelativeLayout frame = new RelativeLayout(screen);
        final RecyclerView log = new RecyclerView(screen);
        log.setLayoutManager(new LinearLayoutManager(screen));
        log.setAdapter(new Lines(60));
        frame.addView(log, new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.MATCH_PARENT));
        final LinearLayout row = new LinearLayout(screen);
        row.setGravity(Gravity.CENTER_HORIZONTAL);
        final int[] asks = {0};
        final TextView day = new TextView(screen)
        {
            @Override
            public void requestLayout()
            {
                // Each time the plate asks the window to measure it again.
                asks[0]++;
                super.requestLayout();
            }
        };
        day.setPadding(10, 4, 10, 4);
        day.setText("");
        day.setVisibility(View.INVISIBLE);
        row.addView(day, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                      ViewGroup.LayoutParams.WRAP_CONTENT));
        frame.addView(row, new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        final ConversationDateHeader floating = new ConversationDateHeader(day, FADE_IN_MS, FADE_OUT_MS);
        final int[] givenInLayout = {0};
        // As the three fragments: the day of the topmost message, each time the log moves.
        log.addOnScrollListener(new RecyclerView.OnScrollListener()
        {
            @Override
            public void onScrolled(@NonNull final RecyclerView moved, final int dx, final int dy)
            {
                if (moved.isInLayout())
                {
                    givenInLayout[0]++;
                }
                floating.setDay(Lines.DAY);
            }
        });
        screen.setContentView(frame);
        waitMs(100);
        // The day came from inside the window's layout pass, as on a phone.
        assertTrue(givenInLayout[0] > 0);
        assertEquals(Lines.DAY, day.getText().toString());
        // The person drags the log over lines of that same day: the plate says it, whole, on one line.
        floating.show();
        log.scrollBy(0, 40);
        waitMs(200);
        assertEquals(View.VISIBLE, day.getVisibility());
        final int words = (int) Math.ceil(day.getPaint().measureText(Lines.DAY));
        assertTrue("the plate is " + day.getWidth() + " wide for words of " + words,
                   day.getWidth() >= day.getPaddingLeft() + words + day.getPaddingRight());
        assertEquals(1, day.getLayout().getLineCount());
        // The same day given again inside a layout pass asks for no measure.
        final int inLayoutBefore = givenInLayout[0];
        final int asked = asks[0];
        log.scrollToPosition(40);
        waitMs(100);
        assertTrue(givenInLayout[0] > inLayoutBefore);
        assertEquals(asked, asks[0]);
        // A new day given outside a layout pass asks once, as any text does, and gets its size.
        floating.setDay(Lines.NEXT_DAY);
        waitMs(100);
        assertEquals(asked + 1, asks[0]);
        assertTrue(day.getWidth() >= day.getPaddingLeft() + day.getPaddingRight()
                                     + (int) Math.ceil(day.getPaint().measureText(Lines.NEXT_DAY)));
    }

    /** Lines of one day, as a run of who joined: the day of each is the same. */
    private static final class Lines extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        static final String DAY = "23 December";
        static final String NEXT_DAY = "24 December";

        private final int count;

        Lines(final int count)
        {
            this.count = count;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final TextView line = new TextView(parent.getContext());
            line.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40));
            return new RecyclerView.ViewHolder(line)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            ((TextView) holder.itemView).setText("Member " + position + " joined the group");
        }

        @Override
        public int getItemCount()
        {
            return count;
        }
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
