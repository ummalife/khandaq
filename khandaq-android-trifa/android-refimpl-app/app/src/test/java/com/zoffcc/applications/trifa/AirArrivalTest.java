package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static com.zoffcc.applications.trifa.BubbleRows.motion;
import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): how what arrives comes into the log (design/DESIGN.md, "Bubbles: the conversation on every
 * client", Motion): theirs rises 8 and fades in, ours comes out of the field and the log moves up with it, the tray
 * unloads one by one, and with reduced motion there is only a fade of at most 120 ms. History and the first frame never
 * move. The list is on a window and lays out from its end, as the chats do; at 1dp to 1px.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirArrivalTest
{
    private static final int WIDTH = 300;
    private static final int HEIGHT = 400;
    /** The gap between the last message and the field. */
    private static final int GAP = 8;
    private static final int ROW = 50;
    /** Frames past the times of the motions: 200 ms and 280 ms. */
    private static final int STATE = 15;
    private static final int LAYOUT = 20;
    /** The room the keyboard takes from the list. */
    private static final int KEYBOARD = 160;

    /** A message of the log: its key and how high its row is. */
    private static final class Entry
    {
        final long key;
        final int height;

        Entry(final long key, final int height)
        {
            this.key = key;
            this.height = height;
        }
    }

    @Rule
    public final Screens screens = new Screens();

    private final List<Entry> log = new ArrayList<>();
    private long lastKey = 0L;
    private Context context;
    private RecyclerView list;
    private AirArrival.LogLayout layout;
    @Nullable
    private AirArrival.LogAnimator animator;
    private Rows rows;
    private AirArrival arrival;
    /** How high the list stands: the keyboard takes room from it and gives it back. */
    private int height = HEIGHT;

    @Before
    public void setUp()
    {
        // The clock begins again in every test, what an earlier one marked does not.
        final Map<?, ?> marked = ReflectionHelpers.getStaticField(AirTranscript.class, "ARRIVALS");
        marked.clear();
        ReflectionHelpers.setStaticField(AirTranscript.class, "lastUnloaded", 0L);
        framesOnTheClock();
    }

    @After
    public void tearDown()
    {
        motion(true);
    }

    /** A chat of {@code count} messages on a window, at its end; {@code told}: its list hears of each row, as in a group. */
    private void chat(final int count, final int height, final boolean told)
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        context = BubbleTokens.context(screen, 1f);
        for (int i = 0; i < count; i++)
        {
            log.add(new Entry(++lastKey, height));
        }
        list = new RecyclerView(context);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, GAP);
        layout = new AirArrival.LogLayout(context);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        animator = told ? new AirArrival.LogAnimator() : null;
        if (told)
        {
            list.setItemAnimator(animator);
        }
        rows = new Rows();
        list.setAdapter(rows);
        arrival = new AirArrival(list, layout, animator,
                                 at -> (at < 0) || (at >= log.size()) ? AirArrival.NONE : log.get(at).key);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(5);
        assertTrue(list.isLaidOut());
        assertEquals(HEIGHT - GAP, bottomOf(rowOf(lastKey)), 0f);
    }

    /** A message joins the log at {@code at}, as the fragments tell it. */
    private long join(final int at, final int height, final boolean ours, final boolean arrives)
    {
        final long key = ++lastKey;
        log.add(at, new Entry(key, height));
        if (animator != null)
        {
            rows.notifyItemInserted(at);
        }
        else
        {
            rows.notifyDataSetChanged();
        }
        arrival.joined(key, ours, arrives);
        list.scrollToPosition(log.size() - 1);
        return key;
    }

    private long join(final int height, final boolean ours, final boolean arrives)
    {
        return join(log.size(), height, ours, arrives);
    }

    /** The next frame up to where it is drawn, with no time passing. */
    private void frame()
    {
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, height);
        list.getViewTreeObserver().dispatchOnPreDraw();
    }

    /** The keyboard comes or goes: the screen gives the list {@code to} of height, and a frame lays it out so. */
    private void resize(final int to)
    {
        height = to;
        list.getLayoutParams().height = to;
        frame();
    }

    private View rowOf(final long key)
    {
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildAdapterPosition(row);
            if (at != RecyclerView.NO_POSITION && log.get(at).key == key)
            {
                return row;
            }
        }
        throw new AssertionError("not on the screen: " + key);
    }

    private static float topOf(final View row)
    {
        return row.getTop() + row.getTranslationY();
    }

    private static float bottomOf(final View row)
    {
        return row.getBottom() + row.getTranslationY();
    }

    /** What of the row comes in by itself: the bubble with what is under it. */
    private static View bubbleOf(final View row)
    {
        return ((ViewGroup) AirBubbleRow.of(row)).getChildAt(0);
    }

    private void assertAtRest()
    {
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            assertEquals(0f, row.getTranslationY(), 0f);
            assertEquals(1f, row.getAlpha(), 0f);
        }
    }

    // ---- ours ----

    @Test
    public void ours_starts_under_the_edge_of_the_log_and_the_log_where_it_stood()
    {
        chat(20, ROW, false);
        final long before = lastKey;
        final float stood = bottomOf(rowOf(before));
        final long key = join(ROW, true, true);
        frame();
        final View own = rowOf(key);
        // Lower by its own height and the gap to the field: cut by the bottom of the log.
        assertEquals(ROW + GAP, own.getTranslationY(), 0f);
        assertEquals(HEIGHT, topOf(own), 0f);
        assertEquals(0f, own.getAlpha(), 0f);
        assertEquals(stood, bottomOf(rowOf(before)), 0f);
        assertEquals(1f, rowOf(before).getAlpha(), 0f);
        // The log has no bare strip at its top, where it moves up from.
        assertTrue(topOf(list.getChildAt(0)) <= 0f);
        // Only the drawing moves: the end of the log shows from the first frame on.
        assertTrue(ReplyTargetJump.showsTheEnd(layout));
        assertEquals(HEIGHT - GAP, own.getBottom());
    }

    @Test
    public void it_fades_in_as_it_rises_and_the_log_moves_up_on_the_same_curve_in_the_layout_time()
    {
        chat(20, ROW, false);
        final long before = lastKey;
        final long key = join(ROW, true, true);
        frame();
        frames(5);
        frame();
        final float left = rowOf(key).getTranslationY() / (ROW + GAP);
        assertTrue("on its way", left > 0f && left < 1f);
        assertEquals(left, rowOf(before).getTranslationY() / ROW, 0.001f);
        assertEquals(1f - left, rowOf(key).getAlpha(), 0.001f);
        frames(LAYOUT);
        assertAtRest();
        // At rest the frames are the list's own.
        rowOf(key).setTranslationY(3f);
        frame();
        assertEquals(3f, rowOf(key).getTranslationY(), 0f);
    }

    @Test
    public void a_message_higher_than_64_starts_64_lower()
    {
        chat(20, ROW, false);
        final long before = lastKey;
        final long key = join(200, true, true);
        frame();
        assertEquals(64f, rowOf(key).getTranslationY(), 0f);
        assertEquals(64f, rowOf(before).getTranslationY(), 0f);
        frames(LAYOUT);
        assertAtRest();
    }

    @Test
    public void the_first_message_of_a_chat_comes_out_of_the_field_too()
    {
        chat(1, ROW, false);
        log.clear();
        rows.notifyDataSetChanged();
        frames(2);
        final long key = join(ROW, true, true);
        frame();
        assertEquals(HEIGHT, topOf(rowOf(key)), 0f);
        frames(LAYOUT);
        assertAtRest();
    }

    @Test
    public void a_log_laid_out_again_on_the_way_goes_on_by_its_messages()
    {
        chat(20, ROW, false);
        final long key = join(ROW, true, true);
        frame();
        frames(5);
        // Every view may show another message now.
        rows.notifyDataSetChanged();
        frame();
        final float left = rowOf(key).getTranslationY() / (ROW + GAP);
        assertTrue(left > 0f && left < 1f);
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final boolean own = row == rowOf(key);
            assertEquals((own ? ROW + GAP : ROW) * left, row.getTranslationY(), 0.01f);
            assertEquals(own ? 1f - left : 1f, row.getAlpha(), 0.001f);
        }
        frames(LAYOUT);
        assertAtRest();
    }

    @Test
    public void a_view_that_leaves_the_screen_on_the_way_takes_nothing_with_it()
    {
        chat(60, ROW, false);
        join(ROW, true, true);
        frame();
        frames(3);
        list.scrollBy(0, -30 * ROW);
        frame();
        frames(LAYOUT);
        assertAtRest();
        for (int i = 0; i < 12; i++)
        {
            list.scrollBy(0, 3 * ROW);
            frame();
            assertAtRest();
        }
    }

    @Test
    public void the_next_of_ours_on_the_way_takes_the_log_on_from_where_it_is()
    {
        chat(40, 20, false);
        final long first = join(20, true, true);
        frame();
        frames(5);
        final float stood = bottomOf(rowOf(first));
        final long second = join(20, true, true);
        frame();
        assertEquals(stood, bottomOf(rowOf(first)), 0.01f);
        assertEquals(1f, rowOf(first).getAlpha(), 0f);
        assertEquals(20f + GAP, rowOf(second).getTranslationY(), 0f);
        assertEquals(0f, rowOf(second).getAlpha(), 0f);
        frames(LAYOUT);
        assertAtRest();
    }

    @Test
    public void a_message_folded_into_the_row_before_it_moves_nothing()
    {
        // The caption of a photo, the next item of an album.
        chat(20, ROW, false);
        join(0, true, true);
        frame();
        assertAtRest();
    }

    @Test
    public void ours_that_is_not_the_last_comes_in_where_it_stands()
    {
        chat(20, ROW, false);
        final long key = join(log.size() - 1, ROW, true, true);
        frame();
        assertAtRest();
        assertEquals(0f, bubbleOf(rowOf(key)).getAlpha(), 0f);
        assertEquals(8f, bubbleOf(rowOf(key)).getTranslationY(), 0f);
        frames(STATE);
        assertEquals(1f, bubbleOf(rowOf(key)).getAlpha(), 0f);
        assertEquals(0f, bubbleOf(rowOf(key)).getTranslationY(), 0f);
    }

    // ---- theirs ----

    @Test
    public void theirs_rises_8_and_fades_in_in_the_state_time()
    {
        chat(20, ROW, false);
        final long before = lastKey;
        final long key = join(ROW, false, true);
        frame();
        final View bubble = bubbleOf(rowOf(key));
        assertEquals(0f, bubble.getAlpha(), 0f);
        assertEquals(8f, bubble.getTranslationY(), 0f);
        // The log makes room at once, as before.
        assertAtRest();
        assertEquals(1f, bubbleOf(rowOf(before)).getAlpha(), 0f);
        frames(5);
        assertTrue(bubble.getAlpha() > 0f && bubble.getAlpha() < 1f);
        assertEquals(1f - bubble.getAlpha(), bubble.getTranslationY() / 8f, 0.01f);
        frames(STATE);
        assertEquals(1f, bubble.getAlpha(), 0f);
        assertEquals(0f, bubble.getTranslationY(), 0f);
    }

    @Test
    public void bound_again_on_the_way_it_carries_on_and_another_message_in_its_view_stands_in_place()
    {
        chat(20, ROW, false);
        final long key = join(ROW, false, true);
        frame();
        frames(5);
        rows.notifyDataSetChanged();
        frame();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final float alpha = bubbleOf(row).getAlpha();
            if (row == rowOf(key))
            {
                assertTrue(alpha > 0f && alpha < 1f);
            }
            else
            {
                assertEquals(1f, alpha, 0f);
                assertEquals(0f, bubbleOf(row).getTranslationY(), 0f);
            }
        }
        frames(STATE);
        assertEquals(1f, bubbleOf(rowOf(key)).getAlpha(), 0f);
    }

    // ---- what never moves ----

    @Test
    public void history_and_what_comes_out_of_view_never_move()
    {
        for (final boolean told : new boolean[]{false, true})
        {
            log.clear();
            chat(20, ROW, told);
            for (final boolean ours : new boolean[]{true, false})
            {
                final long key = join(ROW, ours, false);
                frame();
                assertAtRest();
                assertEquals(1f, bubbleOf(rowOf(key)).getAlpha(), 0f);
                assertFalse(list.getItemAnimator().isRunning());
            }
        }
    }

    @Test
    public void the_first_frame_never_moves()
    {
        final Activity screen = screens.build(Activity.class).setup().get();
        context = BubbleTokens.context(screen, 1f);
        list = new RecyclerView(context);
        layout = new AirArrival.LogLayout(context);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        rows = new Rows();
        list.setAdapter(rows);
        arrival = new AirArrival(list, layout, null, at -> log.get(at).key);
        final long theirs = join(ROW, false, true);
        final long ours = join(ROW, true, true);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(2);
        assertAtRest();
        assertEquals(1f, bubbleOf(rowOf(theirs)).getAlpha(), 0f);
        assertEquals(1f, bubbleOf(rowOf(ours)).getAlpha(), 0f);
    }

    // ---- a list that hears of each row, as a group's ----

    @Test
    public void in_a_group_the_lists_own_motion_leaves_what_arrives_alone()
    {
        chat(20, ROW, true);
        final long before = lastKey;
        final long theirs = join(ROW, false, true);
        frame();
        assertFalse(list.getItemAnimator().isRunning());
        assertAtRest();
        assertEquals(0f, bubbleOf(rowOf(theirs)).getAlpha(), 0f);
        assertEquals(8f, bubbleOf(rowOf(theirs)).getTranslationY(), 0f);
        assertEquals(HEIGHT - GAP - ROW, bottomOf(rowOf(before)), 0f);
        frames(STATE);

        final float stood = bottomOf(rowOf(theirs));
        final long ours = join(ROW, true, true);
        frame();
        assertFalse(list.getItemAnimator().isRunning());
        assertEquals(HEIGHT, topOf(rowOf(ours)), 0f);
        assertEquals(stood, bottomOf(rowOf(theirs)), 0f);
        frames(LAYOUT);
        assertAtRest();
    }

    @Test
    public void a_message_that_goes_keeps_the_lists_own_motion()
    {
        chat(20, ROW, true);
        join(ROW, false, true);
        frame();
        frames(STATE);
        final int at = log.size() - 2;
        log.remove(at);
        rows.notifyItemRemoved(at);
        frame();
        assertTrue(list.getItemAnimator().isRunning());
        frames(60);
        assertFalse(list.getItemAnimator().isRunning());
        assertAtRest();
    }

    // ---- the keyboard ----

    /**
     * KHANDAQ (inbox #254, 28.12.2026): the keyboard goes as a row of the log changes (a receipt): the log stands
     * in its new room at once, every row where it is laid out, and the rows that come into sight above it show
     * whole. Before, the list drew the rows where the keyboard had left them and moved them to their places in
     * 250 ms, and a change on the way began the move again: on a frame the newest rows of the log lay over older
     * ones.
     */
    @Test
    public void the_keyboard_that_goes_as_a_row_changes_moves_no_row_and_what_comes_into_sight_shows_whole()
    {
        chat(20, ROW, true);
        animator.setSupportsChangeAnimations(false);
        final long last = lastKey;
        // The keyboard comes with nothing on its way: no motion, as before.
        resize(HEIGHT - KEYBOARD);
        assertEquals(HEIGHT - KEYBOARD - GAP, bottomOf(rowOf(last)), 0f);
        assertAtRest();
        assertFalse(list.getItemAnimator().isRunning());
        frames(2);

        rows.notifyItemChanged(log.size() - 1);
        resize(HEIGHT);
        assertEquals(HEIGHT - GAP, bottomOf(rowOf(last)), 0f);
        assertAtRest();
        assertFalse("the list's own motion", list.getItemAnimator().isRunning());
        frames(LAYOUT);
        assertAtRest();
    }

    /** The keyboard comes as a message goes: the others stand in the new room at once, and it goes at once. */
    @Test
    public void the_keyboard_that_comes_as_a_message_goes_moves_no_row_and_the_message_goes_at_once()
    {
        chat(20, ROW, true);
        animator.setSupportsChangeAnimations(false);
        final long last = lastKey;
        final int at = log.size() - 2;
        log.remove(at);
        rows.notifyItemRemoved(at);
        resize(HEIGHT - KEYBOARD);
        assertEquals(HEIGHT - KEYBOARD - GAP, bottomOf(rowOf(last)), 0f);
        assertAtRest();
        assertFalse("the list's own motion", list.getItemAnimator().isRunning());
        frames(LAYOUT);
        assertAtRest();
    }

    /** The list's own motion on its way when the keyboard comes as a row changes: it ends where the rows stand. */
    @Test
    public void the_lists_own_motion_on_its_way_ends_where_the_rows_stand_when_the_keyboard_comes()
    {
        chat(20, ROW, true);
        animator.setSupportsChangeAnimations(false);
        final long last = lastKey;
        final int at = log.size() - 2;
        log.remove(at);
        rows.notifyItemRemoved(at);
        frame();
        frames(15);
        // The message that went has faded, and the rows above close over its place.
        assertTrue(list.getItemAnimator().isRunning());
        assertNotEquals(0f, rowOf(log.get(at - 1).key).getTranslationY(), 0f);

        rows.notifyItemChanged(log.size() - 1);
        resize(HEIGHT - KEYBOARD);
        assertEquals(HEIGHT - KEYBOARD - GAP, bottomOf(rowOf(last)), 0f);
        assertAtRest();
        assertFalse("the list's own motion", list.getItemAnimator().isRunning());
        frames(LAYOUT);
        assertAtRest();
    }

    /** In its new room the log moves as before: a message that goes fades, and the log closes over it. */
    @Test
    public void in_its_new_room_a_message_that_goes_keeps_the_lists_own_motion()
    {
        chat(20, ROW, true);
        animator.setSupportsChangeAnimations(false);
        rows.notifyItemChanged(log.size() - 1);
        resize(HEIGHT - KEYBOARD);
        frames(LAYOUT);
        final int at = log.size() - 2;
        log.remove(at);
        rows.notifyItemRemoved(at);
        frame();
        assertTrue("the list's own motion", list.getItemAnimator().isRunning());
        frames(60);
        assertFalse(list.getItemAnimator().isRunning());
        assertAtRest();
    }

    /** A conversation with one person: its log has the same animator, and its arrival hears of no row that joins. */
    @Test
    public void in_a_conversation_with_one_person_the_keyboard_moves_no_row_either()
    {
        chat(20, ROW, false);
        final AirArrival.LogAnimator own = new AirArrival.LogAnimator();
        own.setSupportsChangeAnimations(false);
        list.setItemAnimator(own);
        final long last = lastKey;
        rows.notifyItemChanged(log.size() - 1);
        resize(HEIGHT - KEYBOARD);
        assertEquals(HEIGHT - KEYBOARD - GAP, bottomOf(rowOf(last)), 0f);
        assertAtRest();
        assertFalse("the list's own motion", own.isRunning());

        final String direct = bare(code("MessageListFragment.java"));
        assertTrue(direct.contains("finalAirArrival.LogAnimatoritem_animator=newAirArrival.LogAnimator();"
                                   + "item_animator.setSupportsChangeAnimations(false);"
                                   + "listingsView.setItemAnimator(item_animator);"));
        assertTrue(direct.contains("arrival=newAirArrival(listingsView,linearLayoutManager,null,"));
    }

    // ---- reduced motion ----

    @Test
    public void with_reduced_motion_ours_and_theirs_only_fade_in_in_at_most_120_ms()
    {
        motion(false);
        chat(20, ROW, false);
        for (final boolean ours : new boolean[]{true, false})
        {
            final long key = join(ROW, ours, true);
            frame();
            assertAtRest();
            final View bubble = bubbleOf(rowOf(key));
            assertEquals(0f, bubble.getTranslationY(), 0f);
            assertEquals(1f, bubble.getAlpha(), 0f);
            assertTrue(bubble.getAnimation() instanceof AlphaAnimation);
            assertTrue(bubble.getAnimation().getDuration() <= 120L);
            frames(STATE);
            rows.notifyDataSetChanged();
            frame();
            assertNull(bubbleOf(rowOf(key)).getAnimation());
        }
    }

    // ---- the tray ----

    @Test
    public void the_tray_unloads_one_by_one_and_all_at_once_with_reduced_motion()
    {
        chat(20, ROW, false);
        final long first = 9001L;
        final long second = 9002L;
        AirTranscript.markUnloaded(context, first);
        AirTranscript.markUnloaded(context, second);
        final FrameLayout one = BubbleRows.row(context, ROW);
        final FrameLayout other = BubbleRows.row(context, ROW);
        ((FrameLayout) list.getParent()).addView(one);
        ((FrameLayout) list.getParent()).addView(other);
        AirBubbleRow.of(one).arrive(first, true);
        AirBubbleRow.of(other).arrive(second, true);
        frames(4);
        assertTrue(bubbleOf(one).getAlpha() > 0f);
        assertEquals("90 ms after it", 0f, bubbleOf(other).getAlpha(), 0f);
        frames(STATE + 6);
        assertEquals(1f, bubbleOf(one).getAlpha(), 0f);
        assertEquals(1f, bubbleOf(other).getAlpha(), 0f);

        motion(false);
        AirTranscript.markUnloaded(context, 9003L);
        AirTranscript.markUnloaded(context, 9004L);
        AirBubbleRow.of(one).arrive(9003L, true);
        AirBubbleRow.of(other).arrive(9004L, true);
        for (final View row : new View[]{one, other})
        {
            assertNotNull(bubbleOf(row).getAnimation());
            assertTrue(bubbleOf(row).getAnimation().getDuration() <= 120L);
            assertEquals(0L, bubbleOf(row).getAnimation().getStartOffset());
        }
    }

    // ---- who says what arrives ----

    @Test
    public void the_rows_of_the_two_kinds_of_conversation_are_told_apart()
    {
        final Message m = new Message();
        m.id = 5L;
        final GroupMessage g = new GroupMessage();
        g.id = 5L;
        assertNotEquals(AirArrival.key(m), AirArrival.key(g));
        m.id = -1L;
        g.id = -1L;
        assertEquals(AirArrival.NONE, AirArrival.key(m));
        assertEquals(AirArrival.NONE, AirArrival.key(g));
    }

    @Test
    public void both_conversations_say_what_arrives_while_they_are_open_with_the_end_in_view()
    {
        final String direct = bare(body(code("MessageListFragment.java"), "synchronized void add_message("));
        assertInOrder(direct, "finalintrows_before=adapter.getItemCount();adapter.add_item(m);",
                      "if((arrival!=null)&&(adapter.getItemCount()>rows_before))",
                      "arrival.joined(AirArrival.key(m),AirTranscript.ours(m),"
                      + "is_real_new_message&&is_at_bottom&&isResumed()&&is_of_open_chat(m)&&!missed);",
                      "listingsView.scrollToPosition(adapter.getItemCount()-1);");
        final String group = bare(body(code("GroupMessageListFragment.java"), "synchronized void add_message("));
        assertInOrder(group, "finalintrows_before=adapter.getItemCount();adapter.add_item(m);",
                      "if((arrival!=null)&&(adapter.getItemCount()>rows_before))",
                      "arrival.joined(AirArrival.key(m),AirTranscript.ours(m),"
                      + "is_at_bottom&&isResumed()&&!m.was_synced&&!missed);",
                      "listingsView.scrollToPosition(adapter.getItemCount()-1);");
        for (final String fragment : new String[]{"MessageListFragment.java", "GroupMessageListFragment.java"})
        {
            final String source = bare(code(fragment));
            assertTrue(fragment, source.contains(
                    "finalAirArrival.LogLayoutlinearLayoutManager=newAirArrival.LogLayout(getActivity());"));
            assertTrue(fragment, source.contains("arrival=newAirArrival(listingsView,linearLayoutManager,"));
        }
        assertTrue(bare(code("GroupMessageListFragment.java")).contains(
                "finalAirArrival.LogAnimatoritemAnimator=newAirArrival.LogAnimator();"));

        // A text that left the tray: by itself, and all of them as the person comes, every row of each message
        // (KHANDAQ, 16.12.2026: a picture with its caption, an album).
        assertTrue(bare(body(code("MessageListFragment.java"), "synchronized void modify_message(")).contains(
                "if(is_at_bottom&&isResumed()){AirTranscript.markUnloaded(getContext(),AirArrival.key(m));}"));
        final String depart = bare(body(code("AirChatPanel.java"), "private void departTray()"));
        assertTrue(depart.contains("if(MessageListFragment.is_at_bottom){"));
        assertTrue(depart.contains(
                "for(finallongrow:(item==null)?newlong[]{id}:item.rows){AirTranscript.markUnloaded(activity,row);}"));
    }

    @Test
    public void every_row_of_a_conversation_comes_in_by_its_bind()
    {
        final String bubbles = code("AirBubbles.java");
        assertTrue(bare(body(bubbles, "static void boundDirect(")).contains("row.arrive(AirArrival.key(m),true);"));
        // The tile that goes to the new last bubble of a run does it without motion.
        assertTrue(bare(body(bubbles, "static void boundGroup(")).contains(
                "row.arrive(AirArrival.key(m),!answer.joinsAbove);"));
        // No one else moves a row in: not a text by itself.
        assertEquals(1, count(bare(code("AirTranscript.java")), "applyArrival("));
    }

    private static int count(final String text, final String part)
    {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length()))
        {
            found++;
        }
        return found;
    }

    private static String code(final String name)
    {
        return AntispamOnRequestTest.code(BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/" + name));
    }

    private static String bare(final String source)
    {
        return source.replaceAll("\\s+", "");
    }

    private final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        @Override
        public int getItemViewType(final int position)
        {
            return log.get(position).height;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            // A folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone.
            final View row = BubbleRows.row(context, viewType);
            row.setVisibility((viewType == 0) ? View.GONE : View.VISIBLE);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            AirBubbleRow.of(holder.itemView).arrive(log.get(position).key, true);
        }

        @Override
        public int getItemCount()
        {
            return log.size();
        }
    }
}
