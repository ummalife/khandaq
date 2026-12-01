package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * KHANDAQ (01.12.2026, #102): a swipe to reply moves the message, and the plates of the conversation itself do not
 * move with it (design/DESIGN.md, "Bubbles: the conversation on every client", The menu, the choice, the light on a
 * message): neither the day over a message nor a service line. At 1dp to 1px.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ReplySwipePlatesTest
{
    private static final int WIDTH = 360;
    private static final int TOP = 100;
    private static final int DAY = 30;
    private static final float ASIDE = -40f;

    private Context context;
    private RecyclerView list;
    private ReplySwipeCallback swipe;
    private final Badge badge = new Badge();

    /** A canvas that remembers where what is drawn on it was put. */
    private static final class Badge extends Canvas
    {
        final List<float[]> places = new ArrayList<>();

        @Override
        public void translate(final float dx, final float dy)
        {
            places.add(new float[]{dx, dy});
        }

        @Override
        public void drawCircle(final float cx, final float cy, final float radius, @NonNull final Paint paint)
        {
            // Only where it stands counts.
        }

        @Override
        public void drawPath(@NonNull final Path path, @NonNull final Paint paint)
        {
            // Nor its arrow.
        }
    }

    @Before
    public void setUp()
    {
        final Context app = ApplicationProvider.getApplicationContext();
        // The app's manifest says android:supportsRtl; without the flag a view never resolves right to left.
        app.getApplicationInfo().flags |= ApplicationInfo.FLAG_SUPPORTS_RTL;
        context = BubbleTokens.context(app, 1f);
        list = new RecyclerView(context);
        swipe = ReflectionHelpers.callConstructor(
                ReplySwipeCallback.class, ReflectionHelpers.ClassParameter.from(Context.class, context),
                ReflectionHelpers.ClassParameter.from(ReplySwipeCallback.Trigger.class, new ReplySwipeCallback.Trigger()
                {
                    @Override
                    public Object messageKeyAt(final int position)
                    {
                        return null;
                    }

                    @Override
                    public void onReply(final int position)
                    {
                        throw new AssertionError("nothing was answered");
                    }
                }));
    }

    /** A row as the layouts of messages have it: the day over the message. */
    private LinearLayout rowWithDay()
    {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        final View day = new View(context);
        day.setId(R.id.message_text_date);
        row.addView(day, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, DAY));
        final ViewGroup plain = BubbleRows.row(context, DAY);
        final View message = plain.getChildAt(0);
        plain.removeView(message);
        row.addView(message, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                           ViewGroup.LayoutParams.WRAP_CONTENT));
        row.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, TOP, WIDTH, TOP + row.getMeasuredHeight());
        return row;
    }

    private static RecyclerView.ViewHolder holder(final View row)
    {
        return new RecyclerView.ViewHolder(row)
        {
        };
    }

    private void drag(final RecyclerView.ViewHolder holder, final float dX)
    {
        // The list gives the row's own place up and down, as ItemTouchHelper does for a swipe.
        swipe.onChildDraw(badge, list, holder, dX, holder.itemView.getTranslationY(),
                          ItemTouchHelper.ACTION_STATE_SWIPE, true);
    }

    @Test
    public void the_message_moves_and_the_day_over_it_stays()
    {
        final LinearLayout row = rowWithDay();
        final RecyclerView.ViewHolder holder = holder(row);
        drag(holder, ASIDE);
        assertEquals(ASIDE, AirBubbleRow.of(row).getTranslationX(), 0f);
        assertEquals("the day", 0f, row.findViewById(R.id.message_text_date).getTranslationX(), 0f);
        assertEquals("the row the day is in", 0f, row.getTranslationX(), 0f);

        swipe.clearView(list, holder);
        assertEquals("at rest", 0f, AirBubbleRow.of(row).getTranslationX(), 0f);
        assertEquals(0f, AirBubbleRow.of(row).getElevation(), 0f);
    }

    @Test
    public void it_is_mirrored_right_to_left()
    {
        list.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        final LinearLayout row = rowWithDay();
        drag(holder(row), -ASIDE);
        assertEquals(-ASIDE, AirBubbleRow.of(row).getTranslationX(), 0f);
        assertEquals(0f, row.getTranslationX(), 0f);
        assertEquals(0f, row.findViewById(R.id.message_text_date).getTranslationX(), 0f);
    }

    @Test
    public void the_badge_is_level_with_the_message_and_not_with_the_day()
    {
        final LinearLayout row = rowWithDay();
        final View message = AirBubbleRow.of(row);
        assertEquals(DAY, message.getTop());
        drag(holder(row), ASIDE);
        assertEquals(WIDTH + ASIDE / 2f, badge.places.get(0)[0], 0f);
        assertEquals(TOP + DAY + message.getHeight() / 2f, badge.places.get(0)[1], 0f);
    }

    @Test
    public void a_service_line_is_answered_as_before_and_does_not_move()
    {
        final LinearLayout row = rowWithDay();
        AirBubbleRow.of(row).setSide(AirBubbleRow.Side.CENTER);
        final RecyclerView.ViewHolder holder = holder(row);
        drag(holder, ASIDE);
        assertEquals(0f, AirBubbleRow.of(row).getTranslationX(), 0f);
        assertEquals(0f, row.getTranslationX(), 0f);
        assertFalse("the badge says the line is answered", badge.places.isEmpty());
        swipe.clearView(list, holder);
        assertEquals(0f, AirBubbleRow.of(row).getTranslationX(), 0f);
    }

    /** A rebuilt list hands its rows around: the row comes to rest under another message, and so do its parts. */
    @Test
    public void a_row_that_shows_a_service_line_by_the_time_it_rests_is_in_its_place()
    {
        final LinearLayout row = rowWithDay();
        final RecyclerView.ViewHolder holder = holder(row);
        drag(holder, ASIDE);
        AirBubbleRow.of(row).setSide(AirBubbleRow.Side.CENTER);
        drag(holder, ASIDE);
        assertEquals("from the next frame", 0f, AirBubbleRow.of(row).getTranslationX(), 0f);

        AirBubbleRow.of(row).setSide(AirBubbleRow.Side.START);
        drag(holder, ASIDE);
        AirBubbleRow.of(row).setSide(AirBubbleRow.Side.CENTER);
        swipe.clearView(list, holder);
        assertEquals("at rest", 0f, AirBubbleRow.of(row).getTranslationX(), 0f);
    }

    /** What arrives moves the rows up (AirArrival): the message goes up and down with its row, once. */
    @Test
    public void the_message_goes_up_and_down_with_its_row_alone()
    {
        final LinearLayout row = rowWithDay();
        row.setTranslationY(12f);
        drag(holder(row), ASIDE);
        assertEquals(12f, row.getTranslationY(), 0f);
        assertEquals(0f, AirBubbleRow.of(row).getTranslationY(), 0f);
        assertEquals(TOP + 12f + DAY + AirBubbleRow.of(row).getHeight() / 2f, badge.places.get(0)[1], 0f);
    }

    @Test
    public void a_row_without_a_message_of_the_conversation_moves_whole()
    {
        final View row = new View(context);
        row.layout(0, TOP, WIDTH, TOP + DAY);
        final RecyclerView.ViewHolder holder = holder(row);
        drag(holder, ASIDE);
        assertEquals(ASIDE, row.getTranslationX(), 0f);
        assertEquals(TOP + DAY / 2f, badge.places.get(0)[1], 0f);
        swipe.clearView(list, holder);
        assertEquals(0f, row.getTranslationX(), 0f);
    }
}
