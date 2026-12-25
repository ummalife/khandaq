package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.zoffcc.applications.trifa.BubbleRows.BUBBLE;
import static com.zoffcc.applications.trifa.BubbleRows.FILL;
import static com.zoffcc.applications.trifa.BubbleRows.SELECTED;
import static com.zoffcc.applications.trifa.BubbleRows.bubble;
import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static com.zoffcc.applications.trifa.BubbleRows.motion;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, inbox #102): the selected fill of a message whose menu is up, on the rows of a list
 * (AirMenuHighlightUi). The list is on a window and uses its views again for other messages, as the chats do: the fill
 * stays with the message through scrolling, a log read again and a message that goes, and leaves each bubble its own.
 * Since the bubbles it is the bubble that is lit, in the tap time, and its shape that the scrim of the menu leaves out.
 * At 1dp to 1px, the tokens read from their file.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AirMenuHighlightRowsTest
{
    private static final int WIDTH = 300;
    private static final int ROW = 50;
    /** What the screen shows of the log. */
    private static final int SHOWN = 6;
    /** Frames enough for the tap time, and frames in the middle of it. */
    private static final int TAP = 14;
    private static final int IN_TAP = 5;

    @Rule
    public final Screens screens = new Screens();

    private List<Message> log;
    private RecyclerView list;
    private Entries entries;

    /** A chat of {@code count} messages, the ids from 1, shown from its first. */
    private void chat(final int count)
    {
        framesOnTheClock();
        final Activity screen = screens.build(Activity.class).setup().get();
        log = new ArrayList<>();
        for (int id = 1; id <= count; id++)
        {
            log.add(message(id));
        }
        entries = new Entries(BubbleTokens.context(screen, 1f), log);
        list = new RecyclerView(screen);
        list.setLayoutManager(new LinearLayoutManager(screen));
        list.setAdapter(entries);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, SHOWN * ROW));
        screen.setContentView(root);
        frames(5);
        assertEquals(ids(), lit());
    }

    @After
    public void tearDown()
    {
        motion(true);
    }

    private void menuOf(final long id)
    {
        entries.menu.show(AirMenuHighlight.rowsOf(id, null));
        frames(2);
    }

    private void menuGone()
    {
        entries.menu.clear();
        frames(2);
    }

    @Test
    public void the_row_of_the_message_is_lit_alone_until_the_next_menu_or_none()
    {
        chat(SHOWN);
        menuOf(3);
        assertEquals(ids(3L), lit());
        menuOf(4);
        assertEquals(ids(4L), lit());
        menuGone();
        assertEquals(ids(), lit());
    }

    @Test
    public void every_row_of_an_album_is_lit()
    {
        chat(SHOWN);
        entries.menu.show(AirMenuHighlight.rowsOf(2L, Arrays.asList(2L, 3L, 4L)));
        frames(2);
        assertEquals(ids(2L, 3L, 4L), lit());
        menuGone();
        assertEquals(ids(), lit());
    }

    @Test
    public void the_bubble_takes_the_selected_fill_in_the_tap_time_and_gives_it_back_in_it()
    {
        chat(SHOWN);
        assertEquals(FILL, bubble(rowOf(3L)).ground().color());
        entries.menu.show(AirMenuHighlight.rowsOf(3L, null));
        frames(IN_TAP);
        final float coming = bubble(rowOf(3L)).ground().selected();
        assertTrue("still coming", coming > 0f && coming < 1f);
        frames(TAP);
        assertEquals(SELECTED, bubble(rowOf(3L)).ground().color());
        assertEquals("no other", FILL, bubble(rowOf(2L)).ground().color());
        entries.menu.clear();
        frames(IN_TAP);
        final float going = bubble(rowOf(3L)).ground().selected();
        assertTrue("still going", going > 0f && going < 1f);
        frames(TAP);
        assertEquals(FILL, bubble(rowOf(3L)).ground().color());
    }

    @Test
    public void with_reduced_motion_the_fill_comes_and_goes_at_once()
    {
        motion(false);
        chat(SHOWN);
        menuOf(3);
        assertEquals(SELECTED, bubble(rowOf(3L)).ground().color());
        menuGone();
        assertEquals(FILL, bubble(rowOf(3L)).ground().color());
    }

    @Test
    public void the_fill_stays_with_the_message_while_its_view_draws_others()
    {
        chat(60);
        menuOf(2);
        assertEquals(ids(2L), lit());

        // Far away, where the view that drew it draws another message.
        list.scrollBy(0, 20 * ROW);
        frames(2);
        assertEquals(ids(), lit());
        assertNoneFilled();
        list.scrollBy(0, -20 * ROW);
        frames(2);
        assertEquals(ids(2L), lit());
        // A row that comes back is lit already, not coming.
        assertEquals(SELECTED, bubble(rowOf(2L)).ground().color());

        // The menu goes while the row is just off the screen, where the list keeps it bound.
        list.scrollBy(0, 2 * ROW);
        frames(2);
        assertEquals(ids(), lit());
        menuGone();
        list.scrollBy(0, -2 * ROW);
        frames(2);
        assertEquals(ids(), lit());
        frames(TAP);
        assertNoneFilled();
    }

    @Test
    public void a_message_that_goes_leaves_the_fill_to_no_other_row()
    {
        chat(SHOWN);
        menuOf(3);
        assertTrue(entries.menu.holds(3L));
        log.remove(2);
        entries.notifyItemRemoved(2);
        frames(60);
        assertFalse("the menu goes by this", entries.menu.holds(3L));
        assertEquals(ids(), lit());
        menuGone();
        assertEquals(ids(), lit());
        assertNoneFilled();
    }

    @Test
    public void a_log_read_again_keeps_the_fill_on_the_message_where_it_is_now()
    {
        chat(SHOWN);
        menuOf(3);
        log.clear();
        for (final long id : new long[]{101, 102, 1, 2, 3, 4, 5, 6})
        {
            log.add(message(id));
        }
        entries.notifyDataSetChanged();
        frames(5);
        assertTrue(entries.menu.holds(3L));
        assertEquals(ids(3L), lit());
        menuGone();
        assertEquals(ids(), lit());
        frames(TAP);
        assertNoneFilled();
    }

    @Test
    public void the_menu_leaves_the_choice_a_bind_gave()
    {
        chat(SHOWN);
        menuOf(3);
        // Select is picked under the menu, then the menu goes: the bubble is chosen, in the same fill.
        entries.selected = 3L;
        entries.notifyItemChanged(2, MessagelistAdapter.PAYLOAD_SELECTION);
        frames(2);
        assertEquals("the menu is up still", ids(3L), lit());
        menuGone();
        assertEquals(ids(), lit());
        assertTrue(bubble(rowOf(3L)).isChosen());
        assertEquals("never out on the way", SELECTED, bubble(rowOf(3L)).ground().color());
        frames(TAP);
        assertEquals(SELECTED, bubble(rowOf(3L)).ground().color());
        entries.selected = 0L;
        entries.notifyItemChanged(2, MessagelistAdapter.PAYLOAD_SELECTION);
        frames(2);
        assertEquals(FILL, bubble(rowOf(3L)).ground().color());
    }

    @Test
    public void the_row_has_no_ground_and_nothing_of_it_moves()
    {
        chat(SHOWN);
        final View row = rowOf(3L);
        final Rect at = new Rect(AirBubbleRow.of(row).bubbleBox());
        menuOf(3);
        frames(TAP);
        assertNull(AirBubbleRow.of(row).getBackground());
        assertNull(row.getBackground());
        assertEquals(at, AirBubbleRow.of(row).bubbleBox());
        menuGone();
        frames(TAP);
        assertEquals(at, AirBubbleRow.of(row).bubbleBox());
    }

    @Test
    public void the_scrim_leaves_out_what_shows_of_the_bubble()
    {
        chat(60);
        final int[] at = new int[2];
        list.getLocationInWindow(at);
        assertNull(AirMenuHighlightUi.seen(rowOf(2L)));
        menuOf(2);
        final AirMenuHighlightUi.Cutout whole = AirMenuHighlightUi.seen(rowOf(2L));
        assertNotNull(whole);
        final Rect box = new Rect(BUBBLE);
        box.offset(at[0], at[1] + ROW);
        assertEquals(box, whole.shown());
        assertNull("a row beside it", AirMenuHighlightUi.seen(rowOf(3L)));
        // The same on the next frame: nothing is drawn again for it.
        assertEquals(whole, AirMenuHighlightUi.seen(rowOf(2L)));

        // Half under the edge of the log: the half that shows.
        list.scrollBy(0, ROW + BUBBLE.height() / 2);
        frames(2);
        final AirMenuHighlightUi.Cutout half = AirMenuHighlightUi.seen(rowOf(2L));
        assertNotNull(half);
        assertNotEquals(whole, half);
        assertEquals(new Rect(box.left, at[1], box.right, at[1] + BUBBLE.height() - BUBBLE.height() / 2),
                     half.shown());

        menuGone();
        assertNull(AirMenuHighlightUi.seen(rowOf(2L)));
    }

    @Test
    public void the_scrim_goes_round_the_corners_of_the_bubble()
    {
        chat(SHOWN);
        menuOf(2);
        final AirMenuHighlightUi.Cutout light = AirMenuHighlightUi.seen(rowOf(2L)).offset(10, 20);
        final Rect box = light.shown();
        final Path tips = new Path();
        light.addTips(tips);
        // The tips lie in the box and reach its four corners; the radii are the bubble's own.
        final RectF bounds = new RectF();
        tips.computeBounds(bounds, true);
        assertEquals(new RectF(box), bounds);
        final float[] radii = bubble(rowOf(2L)).ground().radii();
        assertEquals(16f, radii[0], 0f);
        assertEquals(6f, radii[6], 0f);
        assertTrue("outside the round", within(tips, box.left, box.top));
        assertTrue(within(tips, box.left, box.bottom - 1));
        assertFalse("inside it", within(tips, box.left + 6, box.bottom - 6));
        assertFalse(within(tips, box.centerX(), box.centerY()));
    }

    /** Whether the pixel at x, y lies in the shape, for more than a half. */
    private static boolean within(final Path path, final int x, final int y)
    {
        final Path pixel = new Path();
        pixel.addRect(x, y, x + 0.2f, y + 0.2f, Path.Direction.CW);
        return pixel.op(path, Path.Op.INTERSECT) && !pixel.isEmpty();
    }

    @Test
    public void a_row_with_nothing_to_light_is_left_alone()
    {
        chat(SHOWN);
        final View row = rowOf(3L);
        AirBubbleRow.of(row).setId(View.NO_ID);
        entries.menu.show(AirMenuHighlight.rowsOf(3L, null));
        entries.menu.bound(list.getChildViewHolder(row), 2);
        assertNull(AirMenuHighlightUi.shape(row));
        assertNull(AirMenuHighlightUi.seen(row));
        // A row the log holds no more (its position is past the end) is not lit either.
        entries.menu.bound(list.getChildViewHolder(rowOf(4L)), log.size());
        entries.menu.bound(list.getChildViewHolder(rowOf(4L)), RecyclerView.NO_POSITION);
        assertFalse(bubble(rowOf(4L)).isMenuOpen());
    }

    @Test
    public void both_chats_draw_again_only_the_rows_of_the_message()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        final MessagelistAdapter chat = new MessagelistAdapter(context, new ArrayList<>(
                Arrays.asList(message(1), message(2), message(3))));
        assertRedraws(chat.menu_highlight);

        final List<GroupMessage> rows = new ArrayList<>();
        for (int id = 1; id <= 3; id++)
        {
            final GroupMessage m = new GroupMessage();
            m.id = id;
            rows.add(m);
        }
        final GroupMessagelistAdapter group = new GroupMessagelistAdapter(context, rows);
        assertRedraws(group.menu_highlight);

        // The list on screen gives its adapter's rows; another list, or none, gives none.
        final RecyclerView screen = new RecyclerView(context);
        assertNull(AirMenuHighlightUi.of(screen));
        screen.setAdapter(chat);
        assertSame(chat.menu_highlight, AirMenuHighlightUi.of(screen));
        screen.setAdapter(group);
        assertSame(group.menu_highlight, AirMenuHighlightUi.of(screen));
        assertNull(AirMenuHighlightUi.of(null));
    }

    /** The rows of messages 1, 2 and 3, drawn again as menus come and go. */
    private static void assertRedraws(final AirMenuHighlightUi.Rows menu)
    {
        final List<String> drawn = new ArrayList<>();
        final RecyclerView.AdapterDataObserver changes = new RecyclerView.AdapterDataObserver()
        {
            @Override
            public void onChanged()
            {
                drawn.add("all");
            }

            @Override
            public void onItemRangeChanged(final int positionStart, final int itemCount, @Nullable final Object payload)
            {
                drawn.add(positionStart + "+" + itemCount
                          + ((payload == MessagelistAdapter.PAYLOAD_SELECTION) ? " ground" : " whole"));
            }
        };
        menu.watch(changes);
        menu.show(AirMenuHighlight.rowsOf(2L, null));
        assertEquals(Collections.singletonList("1+1 ground"), drawn);
        menu.show(AirMenuHighlight.rowsOf(2L, null));
        assertEquals("nothing looks different", 1, drawn.size());
        menu.show(AirMenuHighlight.rowsOf(3L, null));
        assertEquals(Arrays.asList("1+1 ground", "1+1 ground", "2+1 ground"), drawn);
        menu.clear();
        assertEquals(Arrays.asList("1+1 ground", "1+1 ground", "2+1 ground", "2+1 ground"), drawn);
        // A row that went from the log: nothing to draw, and nothing breaks.
        menu.show(AirMenuHighlight.rowsOf(77L, null));
        menu.clear();
        assertEquals(4, drawn.size());
        assertTrue(menu.holds(2L));
        assertFalse(menu.holds(77L));
        menu.unwatch(changes);
        menu.show(AirMenuHighlight.rowsOf(1L, null));
        menu.clear();
        assertEquals("no longer told", 4, drawn.size());
    }

    // ---- the list ----

    /** The messages whose bubbles on the screen are lit. */
    private Set<Long> lit()
    {
        final Set<Long> lit = new HashSet<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildAdapterPosition(row);
            if ((at != RecyclerView.NO_POSITION) && bubble(row).isMenuOpen())
            {
                lit.add(log.get(at).id);
            }
        }
        return lit;
    }

    private void assertNoneFilled()
    {
        for (int i = 0; i < list.getChildCount(); i++)
        {
            assertEquals(FILL, bubble(list.getChildAt(i)).ground().color());
        }
    }

    private View rowOf(final long id)
    {
        return list.findViewHolderForAdapterPosition(MediaAlbumUi.positionOf(log, id)).itemView;
    }

    private static Message message(final long id)
    {
        final Message m = new Message();
        m.id = id;
        return m;
    }

    private static Set<Long> ids(final Long... ids)
    {
        return new HashSet<>(Arrays.asList(ids));
    }

    /** The rows of a chat: a message in each, in its bubble. */
    private static final class Entries extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        final AirMenuHighlightUi.Rows menu;
        /** The message chosen in the selection, or 0. */
        long selected = 0L;
        private final Context context;
        private final List<Message> log;

        Entries(final Context context, final List<Message> log)
        {
            this.context = context;
            this.log = log;
            this.menu = new AirMenuHighlightUi.Rows(this, log);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            return new RecyclerView.ViewHolder(BubbleRows.row(context, ROW))
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            final long id = log.get(position).id;
            final AirBubbleLayout bubble = bubble(holder.itemView);
            bubble.bindMessage(id);
            bubble.setChosen(id == selected);
            menu.bound(holder, position);
        }

        @Override
        public int getItemCount()
        {
            return log.size();
        }
    }
}
