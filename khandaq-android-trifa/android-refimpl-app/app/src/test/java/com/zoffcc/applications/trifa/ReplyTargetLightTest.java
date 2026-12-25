package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import static com.zoffcc.applications.trifa.BubbleRows.FILL;
import static com.zoffcc.applications.trifa.BubbleRows.SELECTED;
import static com.zoffcc.applications.trifa.BubbleRows.bubble;
import static com.zoffcc.applications.trifa.BubbleRows.frames;
import static com.zoffcc.applications.trifa.BubbleRows.framesOnTheClock;
import static com.zoffcc.applications.trifa.BubbleRows.motion;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (01.12.2026, #102): the light of a tapped quote, of the way back to a reply and of a pinned message
 * (design/DESIGN.md, "Bubbles: the conversation on every client", The menu, the choice, the light): the selected fill of
 * the bubble for 1.2 s, in and out; with reduced motion it stands still for that time. No layer over the row. The list
 * is on a window, so that it glides as on a phone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReplyTargetLightTest
{
    private static final int WIDTH = 400;
    private static final int HEIGHT = 800;
    private static final int ROW = 100;
    private static final int ROWS = 40;
    /** The light in frames of 16 ms. */
    private static final int LIGHT = (int) (ReplyTargetJump.FLASH_MS / 16);

    @Rule
    public final Screens screens = new Screens();

    private RecyclerView list;

    /**
     * A chat of {@code rows} messages on a window, shown from its first; or from its end, the last {@code folded} rows
     * without a height.
     */
    private void chat(final int rows, final int folded)
    {
        framesOnTheClock();
        final Activity screen = screens.build(Activity.class).setup().get();
        list = new RecyclerView(screen);
        final LinearLayoutManager layout = new LinearLayoutManager(screen);
        layout.setStackFromEnd(folded > 0);
        list.setLayoutManager(layout);
        list.setAdapter(new Rows(BubbleTokens.context(screen, 1f), rows, folded));
        final FrameLayout root = new FrameLayout(screen);
        root.addView(list, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        screen.setContentView(root);
        frames(5);
    }

    @After
    public void tearDown()
    {
        motion(true);
    }

    private AirBubbleLayout bubbleAt(final int position)
    {
        return bubble(list.findViewHolderForAdapterPosition(position).itemView);
    }

    private float lit(final int position)
    {
        return bubbleAt(position).ground().selected();
    }

    /** The message at {@code position} is asked for, and the list has come to it: its bubble begins to be lit. */
    private void show(final int position, final int lightAt)
    {
        ReplyTargetJump.show(list, position);
        for (int i = 0; i < 200; i++)
        {
            frames(1);
            if (list.findViewHolderForAdapterPosition(lightAt) != null && lit(lightAt) > 0f)
            {
                return;
            }
        }
        throw new AssertionError("never lit");
    }

    @Test
    public void the_message_brought_into_view_is_lit_for_1200_ms_in_and_out()
    {
        assertEquals(1200L, ReplyTargetJump.FLASH_MS);
        chat(ROWS, 0);
        show(5, 5);
        // In by the first third, still in the second, out by the last.
        frames(LIGHT / 2);
        assertEquals(1f, lit(5), 0f);
        assertEquals(SELECTED, bubbleAt(5).ground().color());
        assertEquals("no other", FILL, bubbleAt(4).ground().color());
        frames(LIGHT / 2 - 12);
        assertTrue(lit(5) > 0f && lit(5) < 1f);
        frames(20);
        assertEquals(FILL, bubbleAt(5).ground().color());
    }

    @Test
    public void nothing_lies_over_the_row()
    {
        chat(ROWS, 0);
        show(5, 5);
        frames(LIGHT / 2);
        final View row = list.findViewHolderForAdapterPosition(5).itemView;
        assertNull(row.getForeground());
        final String jump = AntispamOnRequestTest.code(
                BubbleTokens.read("src/main/java/com/zoffcc/applications/trifa/ReplyTargetJump.java"));
        assertFalse(jump.contains("getOverlay"));
        assertFalse(jump.contains("ColorDrawable"));
    }

    @Test
    public void with_reduced_motion_the_light_stands_still_for_that_time()
    {
        motion(false);
        chat(ROWS, 0);
        show(5, 5);
        assertEquals(1f, lit(5), 0f);
        frames(LIGHT - 4);
        assertEquals(1f, lit(5), 0f);
        frames(8);
        assertEquals(0f, lit(5), 0f);
    }

    @Test
    public void a_message_folded_into_the_row_before_it_lights_that_row()
    {
        // The other rows of an album, or the caption of a photo: no height of their own.
        chat(ROWS, 3);
        show(ROWS - 1, ROWS - 4);
        frames(LIGHT / 2);
        assertEquals(1f, lit(ROWS - 4), 0f);
        assertEquals(0f, lit(ROWS - 5), 0f);
    }

    @Test
    public void a_row_scrolled_away_takes_no_light_to_another_message()
    {
        chat(ROWS, 0);
        show(5, 5);
        frames(LIGHT / 2);
        list.scrollBy(0, 20 * ROW);
        frames(2);
        for (int i = 0; i < list.getChildCount(); i++)
        {
            assertEquals(FILL, bubble(list.getChildAt(i)).ground().color());
        }
        list.scrollBy(0, -20 * ROW);
        frames(2);
        assertEquals(FILL, bubbleAt(5).ground().color());
    }

    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final Context context;
        private final int count;
        private final int folded;

        Rows(final Context context, final int count, final int folded)
        {
            this.context = context;
            this.count = count;
            this.folded = folded;
        }

        @Override
        public int getItemViewType(final int position)
        {
            return (position >= count - folded) ? 1 : 0;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            // A folded row as ChatCaptionHelper.collapse_row leaves it: no height, gone.
            final View row = BubbleRows.row(context, (viewType == 1) ? 0 : ROW);
            row.setVisibility((viewType == 1) ? View.GONE : View.VISIBLE);
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
            bubble(holder.itemView).bindMessage(position + 1L);
        }

        @Override
        public int getItemCount()
        {
            return count;
        }
    }
}
