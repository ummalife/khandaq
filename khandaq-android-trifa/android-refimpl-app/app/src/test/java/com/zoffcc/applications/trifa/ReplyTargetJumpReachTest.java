package com.zoffcc.applications.trifa;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/**
 * KHANDAQ (inbox #46): the tap on a quote brings its message to the middle of the list only as far as the list goes.
 * Asked past its end, the list ran into it and sprang back (the overscroll stretch of Android 12 and later) before
 * the message glowed. The list here is laid out as the chat's: from its end, its padding outside the clip. Where the
 * list cannot see its end, the glide keeps it from springing until it settles.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplyTargetJumpReachTest
{
    private static final int WIDTH = 400;
    private static final int HEIGHT = 1000;
    private static final int ROW = 100;
    private static final int PADDING_TOP = 10;
    private static final int PADDING_BOTTOM = 20;

    private RecyclerView list;
    private LinearLayoutManager layout;

    private void chat(final int rows)
    {
        final Context context = ApplicationProvider.getApplicationContext();
        list = new RecyclerView(context);
        list.setClipToPadding(false);
        list.setPadding(0, PADDING_TOP, 0, PADDING_BOTTOM);
        layout = new LinearLayoutManager(context);
        layout.setStackFromEnd(true);
        list.setLayoutManager(layout);
        list.setAdapter(new Rows(rows));
        lay();
    }

    private void lay()
    {
        list.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, WIDTH, HEIGHT);
    }

    private int lastRowBottom()
    {
        return layout.findViewByPosition(layout.getItemCount() - 1).getBottom();
    }

    @Test
    public void atItsEndTheListDoesNotGoFurther()
    {
        chat(40);
        assertEquals(HEIGHT - PADDING_BOTTOM, lastRowBottom());
        assertEquals(0, ReplyTargetJump.withinReach(layout, -300));
        // Towards the older messages it goes as asked.
        assertEquals(300, ReplyTargetJump.withinReach(layout, 300));
    }

    @Test
    public void nearItsEndTheListGoesToItsEnd()
    {
        chat(40);
        // The last message still shows its top: the list is laid out to its bottom edge, under the padding.
        list.scrollBy(0, -60);
        assertEquals(HEIGHT - PADDING_BOTTOM + 60, lastRowBottom());
        assertEquals(-60, ReplyTargetJump.withinReach(layout, -300));
        assertEquals(-50, ReplyTargetJump.withinReach(layout, -50));
    }

    @Test
    public void awayFromItsEndsTheListGoesAsAsked()
    {
        chat(40);
        // The last message is not laid out: how far the end is, the list does not say (keepFromSpringing covers it).
        list.scrollBy(0, -150);
        assertNull(layout.findViewByPosition(layout.getItemCount() - 1));
        assertEquals(-300, ReplyTargetJump.withinReach(layout, -300));
        list.scrollBy(0, -2000);
        assertEquals(-300, ReplyTargetJump.withinReach(layout, -300));
        assertEquals(300, ReplyTargetJump.withinReach(layout, 300));
    }

    @Test
    public void theGlideKeepsTheListFromSpringingUntilItSettles()
    {
        chat(40);
        list.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        final Runnable settled = ReplyTargetJump.keepFromSpringing(list);
        assertEquals(View.OVER_SCROLL_NEVER, list.getOverScrollMode());
        list.smoothScrollBy(0, -300);
        assertEquals(RecyclerView.SCROLL_STATE_SETTLING, list.getScrollState());
        assertEquals(View.OVER_SCROLL_NEVER, list.getOverScrollMode());
        list.stopScroll();
        assertEquals(View.OVER_SCROLL_ALWAYS, list.getOverScrollMode());
        // The scroller's own stop after that changes nothing, and later scrolls leave the list's own way alone.
        settled.run();
        list.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        list.smoothScrollBy(0, -300);
        list.stopScroll();
        assertEquals(View.OVER_SCROLL_IF_CONTENT_SCROLLS, list.getOverScrollMode());
    }

    @Test
    public void aGlideWithNothingToScrollGivesTheSpringingBackAtOnce()
    {
        chat(40);
        list.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        ReplyTargetJump.keepFromSpringing(list).run();
        assertEquals(View.OVER_SCROLL_ALWAYS, list.getOverScrollMode());
    }

    @Test
    public void aListThatNeverSpringsIsLeftAlone()
    {
        chat(40);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        ReplyTargetJump.keepFromSpringing(list).run();
        assertEquals(View.OVER_SCROLL_NEVER, list.getOverScrollMode());
    }

    @Test
    public void atItsStartTheListDoesNotGoFurther()
    {
        chat(40);
        layout.scrollToPosition(0);
        lay();
        assertEquals(PADDING_TOP, layout.findViewByPosition(0).getTop());
        assertEquals(0, ReplyTargetJump.withinReach(layout, 300));
        assertEquals(-300, ReplyTargetJump.withinReach(layout, -300));
    }

    @Test
    public void aChatShorterThanTheListDoesNotMove()
    {
        chat(5);
        assertEquals(0, ReplyTargetJump.withinReach(layout, -300));
        assertEquals(0, ReplyTargetJump.withinReach(layout, 300));
    }

    @Test
    public void withoutAListTheShiftStays()
    {
        assertEquals(-300, ReplyTargetJump.withinReach(null, -300));
        chat(40);
        assertEquals(0, ReplyTargetJump.withinReach(layout, 0));
    }

    /** Rows of one height, as many as asked. */
    private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder>
    {
        private final int count;

        Rows(final int count)
        {
            this.count = count;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull final ViewGroup parent, final int viewType)
        {
            final View row = new View(parent.getContext());
            row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ROW));
            return new RecyclerView.ViewHolder(row)
            {
            };
        }

        @Override
        public void onBindViewHolder(@NonNull final RecyclerView.ViewHolder holder, final int position)
        {
        }

        @Override
        public int getItemCount()
        {
            return count;
        }
    }
}
