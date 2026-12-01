package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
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

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (01.12.2026, inbox #102): the selected tint of a message whose menu is up, on the rows of a list
 * (AirMenuHighlightUi). The list is on a window and uses its views again for other messages, as the chats do: the tint
 * stays with the message through scrolling, a log read again and a message that goes, and leaves the ground each row
 * had.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class AirMenuHighlightRowsTest
{
    private static final int WIDTH = 300;
    private static final int ROW = 50;
    /** What the screen shows of the log. */
    private static final int SHOWN = 6;

    private List<Message> log;
    private RecyclerView list;
    private Entries entries;

    /**
     * A chat of {@code count} messages, the ids from 1, shown from its first. {@code grounds}: a bind gives the entry
     * its ground, as the holders of texts and of files that are here do; those of a file that moves do not.
     */
    private void chat(final int count, final boolean grounds)
    {
        final Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        log = new ArrayList<>();
        for (int id = 1; id <= count; id++)
        {
            log.add(message(id));
        }
        entries = new Entries(withTint(screen), log, grounds);
        list = new RecyclerView(screen);
        list.setLayoutManager(new LinearLayoutManager(screen));
        list.setAdapter(entries);
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, SHOWN * ROW));
        screen.setContentView(root);
        frames(5);
        assertEquals(ids(), lit());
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
        chat(SHOWN, true);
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
        chat(SHOWN, true);
        entries.menu.show(AirMenuHighlight.rowsOf(2L, Arrays.asList(2L, 3L, 4L)));
        frames(2);
        assertEquals(ids(2L, 3L, 4L), lit());
        menuGone();
        assertEquals(ids(), lit());
    }

    @Test
    public void the_tint_stays_with_the_message_while_its_view_draws_others()
    {
        for (final boolean grounds : new boolean[]{true, false})
        {
            chat(60, grounds);
            menuOf(2);
            assertEquals(ids(2L), lit());

            // Far away, where the view that drew it draws another message.
            list.scrollBy(0, 20 * ROW);
            frames(2);
            assertEquals(ids(), lit());
            list.scrollBy(0, -20 * ROW);
            frames(2);
            assertEquals(ids(2L), lit());

            // The menu goes while the row is just off the screen, where the list keeps it bound.
            list.scrollBy(0, 2 * ROW);
            frames(2);
            assertEquals(ids(), lit());
            menuGone();
            list.scrollBy(0, -2 * ROW);
            frames(2);
            assertEquals(ids(), lit());
        }
    }

    @Test
    public void a_message_that_goes_leaves_the_tint_to_no_other_row()
    {
        chat(SHOWN, true);
        menuOf(3);
        assertTrue(entries.menu.holds(3L));
        log.remove(2);
        entries.notifyItemRemoved(2);
        frames(60);
        assertFalse("the menu goes by this", entries.menu.holds(3L));
        assertEquals(ids(), lit());
        menuGone();
        assertEquals(ids(), lit());
    }

    @Test
    public void a_log_read_again_keeps_the_tint_on_the_message_where_it_is_now()
    {
        chat(SHOWN, true);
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
    }

    @Test
    public void the_tint_leaves_the_ground_a_bind_gave()
    {
        chat(SHOWN, true);
        menuOf(3);
        // The selection changes under the menu, then the menu goes: what the last bind said stands.
        entries.selected = 3L;
        entries.notifyItemChanged(2, MessagelistAdapter.PAYLOAD_SELECTION);
        frames(2);
        assertEquals("the tint is over it", ids(3L), lit());
        menuGone();
        assertEquals(Color.RED, ((ColorDrawable) entry(rowOf(3L)).getBackground()).getColor());
        entries.selected = 0L;
        entries.notifyItemChanged(2, MessagelistAdapter.PAYLOAD_SELECTION);
        frames(2);
        assertEquals(Color.TRANSPARENT, ((ColorDrawable) entry(rowOf(3L)).getBackground()).getColor());
    }

    @Test
    public void the_tint_gives_back_the_ground_it_stood_in_place_of()
    {
        chat(SHOWN, false);
        final Drawable own = entry(rowOf(3L)).getBackground();
        menuOf(3);
        assertNotSame(own, entry(rowOf(3L)).getBackground());
        menuGone();
        assertSame(own, entry(rowOf(3L)).getBackground());
        assertNull(rowOf(3L).getTag(R.id.air_menu_ground));
        // A row that has none, as a layout gives it.
        entry(rowOf(4L)).setBackground(null);
        menuOf(4);
        assertEquals(ids(4L), lit());
        menuGone();
        assertNull(entry(rowOf(4L)).getBackground());
    }

    @Test
    public void the_scrim_leaves_out_what_shows_of_the_lit_rectangle()
    {
        chat(60, true);
        final int[] at = new int[2];
        list.getLocationInWindow(at);
        final Rect seen = new Rect();
        assertFalse(AirMenuHighlightUi.seen(rowOf(2L), seen));
        menuOf(2);
        assertTrue(AirMenuHighlightUi.seen(rowOf(2L), seen));
        assertEquals(new Rect(at[0], at[1] + ROW, at[0] + WIDTH, at[1] + 2 * ROW), seen);
        assertFalse("a row beside it", AirMenuHighlightUi.seen(rowOf(3L), new Rect()));

        // Half under the edge of the log: the half that shows.
        list.scrollBy(0, ROW + ROW / 2);
        frames(2);
        assertTrue(AirMenuHighlightUi.seen(rowOf(2L), seen));
        assertEquals(new Rect(at[0], at[1], at[0] + WIDTH, at[1] + ROW / 2), seen);

        menuGone();
        assertFalse(AirMenuHighlightUi.seen(rowOf(2L), seen));
    }

    @Test
    public void a_row_with_nothing_to_light_is_left_alone()
    {
        chat(SHOWN, true);
        final View row = rowOf(3L);
        entry(row).setId(View.NO_ID);
        entries.menu.show(AirMenuHighlight.rowsOf(3L, null));
        entries.menu.bound(list.getChildViewHolder(row), 2);
        assertNull(AirMenuHighlightUi.rectangle(row));
        assertNull(row.getTag(R.id.air_menu_ground));
        assertFalse(AirMenuHighlightUi.seen(row, new Rect()));
        // A row the log holds no more (its position is past the end) is not lit either.
        entries.menu.bound(list.getChildViewHolder(row), log.size());
        entries.menu.bound(list.getChildViewHolder(row), RecyclerView.NO_POSITION);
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

    /** The messages whose rows on the screen stand in the tint. */
    private Set<Long> lit()
    {
        final Set<Long> lit = new HashSet<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            final View row = list.getChildAt(i);
            final int at = list.getChildAdapterPosition(row);
            if ((at != RecyclerView.NO_POSITION) && (entry(row).getBackground() instanceof GradientDrawable))
            {
                lit.add(log.get(at).id);
            }
        }
        return lit;
    }

    private View rowOf(final long id)
    {
        return list.findViewHolderForAdapterPosition(MediaAlbumUi.positionOf(log, id)).itemView;
    }

    private static View entry(final View row)
    {
        return ((ViewGroup) row).getChildAt(0);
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

    /** As many frames of the screen as asked, 16 ms each. */
    private static void frames(final int count)
    {
        for (int i = 0; i < count; i++)
        {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16));
        }
    }

    /** The app's drawables are not in the unit tests: a shape stands for the tint. */
    private static Context withTint(final Context base)
    {
        final Resources real = base.getResources();
        final Resources resources = new Resources(real.getAssets(), real.getDisplayMetrics(), real.getConfiguration())
        {
            @Override
            public Drawable getDrawable(final int id, @Nullable final Theme theme)
            {
                return (id == R.drawable.air_bg_entry_menu) ? new GradientDrawable() : super.getDrawable(id, theme);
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

    /** The rows of a chat: an entry in each, with the ground of its layout. */
    private static final class Entries extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        final AirMenuHighlightUi.Rows menu;
        /** The message chosen in the selection, or 0. */
        long selected = 0L;
        private final Context context;
        private final List<Message> log;
        private final boolean grounds;

        Entries(final Context context, final List<Message> log, final boolean grounds)
        {
            this.context = context;
            this.log = log;
            this.grounds = grounds;
            this.menu = new AirMenuHighlightUi.Rows(this, log);
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final FrameLayout row = new FrameLayout(context);
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            final View entry = new View(context);
            entry.setId(R.id.layout_message_container);
            entry.setBackground(new ColorDrawable(Color.BLUE));
            row.addView(entry, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.MATCH_PARENT));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            if (grounds)
            {
                entry(holder.itemView).setBackgroundColor((log.get(position).id == selected) ? Color.RED
                                                                                             : Color.TRANSPARENT);
            }
            menu.bound(holder, position);
        }

        @Override
        public int getItemCount()
        {
            return log.size();
        }
    }
}
