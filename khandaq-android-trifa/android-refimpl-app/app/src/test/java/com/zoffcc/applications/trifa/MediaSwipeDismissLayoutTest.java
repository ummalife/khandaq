package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.MediaSwipeDismissLayout.backdropAlpha;
import static com.zoffcc.applications.trifa.MediaSwipeDismissLayout.isOver;
import static com.zoffcc.applications.trifa.MediaSwipeDismissLayout.isVerticalDrag;
import static com.zoffcc.applications.trifa.MediaSwipeDismissLayout.isZoomedIn;
import static com.zoffcc.applications.trifa.MediaSwipeDismissLayout.shouldDismiss;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

/**
 * KHANDAQ (inbox #92): a photo or a video dragged up or down follows the finger, and let go past 18 % of the height
 * or thrown that way faster than 800 dp/s it leaves the screen and the viewer closes; short of that it goes back.
 * A sideways swipe, a second finger, a refused start (a zoomed-in photo, the seek bar) and a view that keeps its
 * finger stay with the views inside. The same rules as on iOS. PhotoView keeps the first moves of every drag: once it
 * lets go the media catches up with the finger, and a throw it kept to its end still closes the viewer.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class MediaSwipeDismissLayoutTest
{
    private static final int WIDTH = 1080;
    private static final int HEIGHT = 2000;
    private static final float EPSILON = 1e-4f;
    private static final int SLOW_STEPS = 40;
    /**
     * The time of the last event sent, across the tests of the class: event times only go forward, as on a phone.
     * VelocityTrackers come from a pool, and Robolectric's keeps its old samples after clear(); its clock starts again
     * with each test, so a later sample of an earlier test would count in a throw.
     */
    private static long lastEventTime;

    private MediaSwipeDismissLayout layout;
    private Media media;
    private int slop;
    private float density;
    private boolean canDrag = true;
    private int dragsStarted;
    private int dismissed;
    private final List<Float> offsets = new ArrayList<>();
    private final List<Float> alphas = new ArrayList<>();
    private long downTime;
    private long now;
    private float fingerX;
    private float fingerY;

    /** The photo or the player inside: takes the touch as they do, and keeps the actions it was given. */
    private static final class Media extends View
    {
        final List<Integer> actions = new ArrayList<>();
        boolean takesTouch = true;
        /** Keeps its parent from intercepting, as PhotoView panning a zoomed-in photo and the seek bar do. */
        boolean keepsFinger;
        /** The move (from 1) at which it lets its parent intercept again, as PhotoView at its second drag move; 0: never. */
        int letsGoAtMove;
        private int moves;

        Media(final Context context)
        {
            super(context);
        }

        @Override
        public boolean onTouchEvent(final MotionEvent event)
        {
            actions.add(event.getActionMasked());
            if (keepsFinger && (event.getActionMasked() == MotionEvent.ACTION_DOWN))
            {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            if ((event.getActionMasked() == MotionEvent.ACTION_MOVE) && (++moves == letsGoAtMove))
            {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            return takesTouch;
        }

        int last()
        {
            return actions.get(actions.size() - 1);
        }
    }

    @Before
    public void setUp()
    {
        final Context context = ApplicationProvider.getApplicationContext();
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        density = context.getResources().getDisplayMetrics().density;
        layout = new MediaSwipeDismissLayout(context);
        media = new Media(context);
        layout.addView(media, fill());
        layout.setListener(new MediaSwipeDismissLayout.Listener()
        {
            @Override
            public boolean canDragFrom(final float x, final float y)
            {
                return canDrag;
            }

            @Override
            public void onDragStarted()
            {
                dragsStarted++;
            }

            @Override
            public void onMediaMoved(final float offset, final float backdropAlpha)
            {
                offsets.add(offset);
                alphas.add(backdropAlpha);
            }

            @Override
            public void onDismissed()
            {
                dismissed++;
            }
        });
        layout.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                       View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        layout.layout(0, 0, WIDTH, HEIGHT);
    }

    /** Lets whatever animation a test left run out, so none of it reaches the next test. */
    @After
    public void tearDown()
    {
        settle();
    }

    // ---- the gesture ----

    @Test
    public void dragged_down_past_the_share_it_leaves_and_the_viewer_closes()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.25f);
        up();
        assertEquals("the photo had the touch, and lets go of it", MotionEvent.ACTION_CANCEL, media.last());
        assertEquals(1, dragsStarted);
        settle();
        assertEquals(1, dismissed);
        assertEquals("it has left at the bottom", HEIGHT, media.getTranslationY(), EPSILON);
        assertEquals("and the black is gone with it", 0f, last(alphas), EPSILON);
    }

    @Test
    public void dragged_up_it_leaves_at_the_top()
    {
        down(500, 1400);
        slowly(0, -HEIGHT * 0.25f);
        up();
        settle();
        assertEquals(1, dismissed);
        assertEquals(-HEIGHT, media.getTranslationY(), EPSILON);
    }

    @Test
    public void the_media_follows_the_finger_without_the_jump_of_the_slop()
    {
        down(500, 600);
        slowly(0, 300);
        final float travelled = 300 - dragStart(300, SLOW_STEPS);
        assertEquals(travelled, media.getTranslationY(), EPSILON);
        assertEquals(backdropAlpha(travelled, HEIGHT), last(alphas), EPSILON);
        assertTrue("the black fades as it goes", last(alphas) < 1f);
    }

    @Test
    public void let_go_short_of_the_share_it_goes_back()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.12f);
        up();
        settle();
        assertEquals(0, dismissed);
        assertEquals(0f, media.getTranslationY(), EPSILON);
        assertEquals("the black is back", 1f, last(alphas), EPSILON);
    }

    @Test
    public void a_quick_throw_closes_it_short_of_the_share()
    {
        down(500, 600);
        quickly(0, 160);
        up();
        assertTrue("short of the share", media.getTranslationY() < HEIGHT * MediaSwipeDismissLayout.DISMISS_FRACTION);
        settle();
        assertEquals(1, dismissed);
    }

    @Test
    public void a_throw_that_came_in_one_busy_frame_closes_it()
    {
        down(500, 600);
        // The four moves of a throw in one event, as after a frame the app was busy for: three are its history.
        final MotionEvent batch = MotionEvent.obtain(downTime, now + 10, MotionEvent.ACTION_MOVE, 500, 640, 0);
        batch.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        for (int i = 2; i <= 4; i++)
        {
            batch.addBatch(now + 10L * i, 500, 600 + 40 * i, 1f, 1f, 0);
        }
        now += 40;
        fingerY = 760;
        lastEventTime = now;
        layout.dispatchTouchEvent(batch);
        batch.recycle();
        assertEquals("the media went on from where the finger passed the slop", 120f, media.getTranslationY(), EPSILON);
        up();
        settle();
        assertEquals(1, dismissed);
    }

    @Test
    public void thrown_back_toward_its_place_it_stays()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.15f);
        quickly(0, -100);
        up();
        assertTrue("still below its place", media.getTranslationY() > 0f);
        settle();
        assertEquals(0, dismissed);
        assertEquals(0f, media.getTranslationY(), EPSILON);
    }

    @Test
    public void a_cancelled_drag_goes_back()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.3f);
        send(MotionEvent.ACTION_CANCEL);
        settle();
        assertEquals(0, dismissed);
        assertEquals(0f, media.getTranslationY(), EPSILON);
    }

    @Test
    public void a_sideways_swipe_stays_with_the_view_inside()
    {
        down(500, 600);
        slowly(120, 10);
        slowly(0, 500);
        up();
        assertTrue("nothing moved", offsets.isEmpty());
        assertEquals(0, dragsStarted);
        assertEquals("the view inside had it all", MotionEvent.ACTION_UP, media.last());
        assertFalse(media.actions.contains(MotionEvent.ACTION_CANCEL));
    }

    @Test
    public void where_the_viewer_refuses_a_drag_nothing_moves()
    {
        canDrag = false;
        down(500, 600);
        slowly(0, 600);
        up();
        settle();
        assertTrue(offsets.isEmpty());
        assertEquals(0, dismissed);
        assertEquals(MotionEvent.ACTION_UP, media.last());
    }

    @Test
    public void a_second_finger_makes_it_a_pinch_not_a_drag()
    {
        down(500, 600);
        sendTwo(MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), 0);
        for (int i = 1; i <= 10; i++)
        {
            now += 30;
            sendTwo(MotionEvent.ACTION_MOVE, 40f * i);
        }
        assertTrue(offsets.isEmpty());
        assertEquals(0, dragsStarted);
        assertFalse(media.actions.contains(MotionEvent.ACTION_CANCEL));
    }

    @Test
    public void a_view_inside_that_keeps_its_finger_keeps_it()
    {
        media.keepsFinger = true;
        down(500, 600);
        slowly(0, 600);
        up();
        assertTrue(offsets.isEmpty());
        assertEquals(MotionEvent.ACTION_UP, media.last());
        assertFalse(media.actions.contains(MotionEvent.ACTION_CANCEL));
    }

    @Test
    public void once_the_photo_lets_go_of_the_first_moves_the_media_catches_up_with_the_finger()
    {
        // PhotoView, a photo not zoomed in: it keeps the moves until its second past the slop.
        media.keepsFinger = true;
        media.letsGoAtMove = 3;
        down(500, 600);
        slowly(0, 500);
        final float dragFrom = 600 + dragStart(500, SLOW_STEPS);
        assertEquals("under the finger since the drag began", fingerY - dragFrom, media.getTranslationY(), EPSILON);
        assertEquals("the photo lets go of it", MotionEvent.ACTION_CANCEL, media.last());
        up();
        settle();
        assertEquals(1, dismissed);
    }

    @Test
    public void a_throw_the_photo_kept_to_its_end_closes_it()
    {
        media.keepsFinger = true;
        media.letsGoAtMove = 4;
        down(500, 600);
        quickly(0, 160);
        assertTrue("the photo kept every move", offsets.isEmpty());
        up();
        assertEquals("and lets go of the touch", MotionEvent.ACTION_CANCEL, media.last());
        settle();
        assertEquals(1, dismissed);
        assertEquals(HEIGHT, media.getTranslationY(), EPSILON);
    }

    @Test
    public void a_slow_drag_the_photo_kept_to_its_end_stays_with_it()
    {
        media.keepsFinger = true;
        media.letsGoAtMove = SLOW_STEPS;
        down(500, 600);
        slowly(0, 200);
        up();
        settle();
        assertTrue("nothing moved", offsets.isEmpty());
        assertEquals(0, dismissed);
        assertEquals(MotionEvent.ACTION_UP, media.last());
    }

    @Test
    public void with_no_view_taking_the_touch_the_layout_drags_it_itself()
    {
        media.takesTouch = false;
        down(500, 600);
        slowly(0, HEIGHT * 0.25f);
        up();
        settle();
        assertEquals(1, dismissed);
    }

    @Test
    public void a_finger_on_the_media_going_back_catches_it_where_it_is()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.1f);
        up();
        final float caught = media.getTranslationY();
        final int downsBefore = count(media.actions, MotionEvent.ACTION_DOWN);
        down(500, 900);
        assertEquals("caught where it was", caught, media.getTranslationY(), EPSILON);
        assertEquals(2, dragsStarted);
        assertEquals("the view inside is not touched", downsBefore, count(media.actions, MotionEvent.ACTION_DOWN));
        slowly(0, 40);
        assertEquals(caught + 40, media.getTranslationY(), EPSILON);
    }

    @Test
    public void on_its_way_out_no_touch_reaches_the_media()
    {
        down(500, 600);
        slowly(0, HEIGHT * 0.25f);
        up();
        final int seen = media.actions.size();
        down(500, 600);
        up();
        assertEquals(seen, media.actions.size());
        settle();
        assertEquals("closed once", 1, dismissed);
    }

    // ---- attached to a viewer ----

    @Test
    public void attached_the_black_and_the_bar_fade_and_the_viewer_closes()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final FrameLayout root = new FrameLayout(activity);
        root.setBackgroundResource(android.R.color.black);
        final View elsewhere = new View(activity);
        elsewhere.setBackgroundResource(android.R.color.black);
        assertSame("the precondition: the two blacks share their state",
                   root.getBackground().getConstantState(), elsewhere.getBackground().getConstantState());
        final MediaSwipeDismissLayout swipe = new MediaSwipeDismissLayout(activity);
        swipe.addView(new View(activity), fill());
        root.addView(swipe, fill());
        final View bar = new View(activity);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 60));
        root.addView(elsewhere, new FrameLayout.LayoutParams(10, 10));
        activity.setContentView(root);
        MediaSwipeDismissLayout.attach(activity, swipe, bar, null, null);
        shadowOf(Looper.getMainLooper()).idle();
        final int height = swipe.getHeight();
        assertTrue(height > 0);

        downIn(root, height / 2f);
        for (int i = 1; i <= 20; i++)
        {
            now += 40;
            fingerY += height * 0.3f / 20;
            dispatch(root, MotionEvent.ACTION_MOVE);
        }
        assertTrue("the bar fades", bar.getAlpha() < 1f);
        assertTrue("the black fades", root.getBackground().getAlpha() < 255);
        now += 10;
        dispatch(root, MotionEvent.ACTION_UP);
        settle();
        assertTrue(activity.isFinishing());
        assertEquals(0, root.getBackground().getAlpha());
        assertEquals(0f, bar.getAlpha(), EPSILON);
        assertEquals("another view drawn from the same black stays black", 255, elsewhere.getBackground().getAlpha());
    }

    @Test
    public void the_seek_bar_and_a_slop_around_it_are_over_it_while_shown()
    {
        final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        final FrameLayout root = new FrameLayout(activity);
        final MediaSwipeDismissLayout swipe = new MediaSwipeDismissLayout(activity);
        final FrameLayout player = new FrameLayout(activity);
        final View seekBar = new View(activity);
        final FrameLayout.LayoutParams bottom = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 20,
                                                                             Gravity.BOTTOM);
        bottom.bottomMargin = 100;
        player.addView(seekBar, bottom);
        swipe.addView(player, fill());
        root.addView(swipe, fill());
        final View outside = new View(activity);
        root.addView(outside, new FrameLayout.LayoutParams(10, 10));
        activity.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        final int top = swipe.getHeight() - 120;

        assertTrue(isOver(swipe, seekBar, 100, top + 10, slop));
        assertTrue("the slop above", isOver(swipe, seekBar, 100, top - slop, slop));
        assertFalse("past the slop", isOver(swipe, seekBar, 100, top - slop - 1, slop));
        assertTrue("the slop below", isOver(swipe, seekBar, 100, top + 20 + slop - 1, slop));
        assertFalse("over the picture", isOver(swipe, seekBar, 100, top / 2f, slop));
        assertFalse("no seek bar", isOver(swipe, null, 100, top + 10, slop));
        assertFalse("not inside", isOver(swipe, outside, 5, 5, slop));
        seekBar.setVisibility(View.GONE);
        assertFalse("the controls hidden", isOver(swipe, seekBar, 100, top + 10, slop));
    }

    // ---- the rules ----

    @Test
    public void a_drag_is_clearly_more_down_than_across_past_the_slop()
    {
        assertTrue(isVerticalDrag(0f, 8f, 8f));
        assertTrue("up as well", isVerticalDrag(0f, -8f, 8f));
        assertTrue(isVerticalDrag(10f, 30f, 8f));
        assertFalse("within the slop", isVerticalDrag(0f, 7f, 8f));
        assertFalse("only 1.5 times more down than across", isVerticalDrag(20f, 30f, 8f));
        assertFalse("sideways", isVerticalDrag(40f, 10f, 8f));
    }

    @Test
    public void let_go_past_the_share_or_thrown_its_way_it_leaves()
    {
        final float h = 2000f;
        final float d = 2.625f;
        assertTrue(shouldDismiss(h * 0.18f, 0f, h, d));
        assertTrue("up as well", shouldDismiss(-h * 0.18f, 0f, h, d));
        assertFalse(shouldDismiss(h * 0.17f, 0f, h, d));
        assertTrue("a throw down", shouldDismiss(h * 0.05f, 801f * d, h, d));
        assertTrue("a throw up", shouldDismiss(-h * 0.05f, -801f * d, h, d));
        assertFalse("too slow", shouldDismiss(h * 0.05f, 799f * d, h, d));
        assertFalse("thrown back toward its place", shouldDismiss(h * 0.05f, -3000f * d, h, d));
        assertFalse("not moved", shouldDismiss(0f, 5000f * d, h, d));
        assertFalse("not laid out", shouldDismiss(100f, 0f, 0f, d));
    }

    @Test
    public void the_black_fades_with_the_distance_and_is_gone_with_the_media()
    {
        assertEquals(1f, backdropAlpha(0f, 2000f), EPSILON);
        assertEquals(1f - 0.85f * 0.5f, backdropAlpha(500f, 2000f), EPSILON);
        assertEquals(0.15f, backdropAlpha(1000f, 2000f), EPSILON);
        assertEquals(0.075f, backdropAlpha(1500f, 2000f), EPSILON);
        assertEquals(0f, backdropAlpha(2000f, 2000f), EPSILON);
        assertEquals("past the edge", 0f, backdropAlpha(2600f, 2000f), EPSILON);
        assertEquals("up as down", backdropAlpha(700f, 2000f), backdropAlpha(-700f, 2000f), EPSILON);
        assertEquals("not laid out", 1f, backdropAlpha(300f, 0f), EPSILON);
        float before = 1f;
        for (int offset = 0; offset <= 2000; offset += 10)
        {
            final float alpha = backdropAlpha(offset, 2000f);
            assertTrue("never brighter further away", alpha <= before + EPSILON);
            before = alpha;
        }
    }

    @Test
    public void a_photo_is_zoomed_in_past_its_smallest_scale()
    {
        assertFalse(isZoomedIn(1f, 1f));
        assertFalse("a rounding error", isZoomedIn(1.005f, 1f));
        assertTrue(isZoomedIn(1.5f, 1f));
    }

    // ---- a finger ----

    private static FrameLayout.LayoutParams fill()
    {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /** Where a drag of dy in steps moves starts: at the first move past the touch slop. */
    private float dragStart(final float dy, final int steps)
    {
        final float step = dy / steps;
        return step * (float) Math.ceil(slop / Math.abs(step));
    }

    private void down(final float x, final float y)
    {
        now = Math.max(lastEventTime, SystemClock.uptimeMillis()) + 1000;
        downTime = now;
        fingerX = x;
        fingerY = y;
        send(MotionEvent.ACTION_DOWN);
    }

    /** SLOW_STEPS moves 40 ms apart: far slower than a throw. */
    private void slowly(final float dx, final float dy)
    {
        moves(dx, dy, SLOW_STEPS, 40);
    }

    /** 4 moves 10 ms apart: a throw. */
    private void quickly(final float dx, final float dy)
    {
        moves(dx, dy, 4, 10);
    }

    private void moves(final float dx, final float dy, final int steps, final long stepMs)
    {
        for (int i = 0; i < steps; i++)
        {
            now += stepMs;
            fingerX += dx / steps;
            fingerY += dy / steps;
            send(MotionEvent.ACTION_MOVE);
        }
    }

    private void up()
    {
        now += 10;
        send(MotionEvent.ACTION_UP);
    }

    private void send(final int action)
    {
        lastEventTime = now;
        final MotionEvent event = MotionEvent.obtain(downTime, now, action, fingerX, fingerY, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        layout.dispatchTouchEvent(event);
        event.recycle();
    }

    /** The finger and a second one 300 px to its right, both moved down by dy since the second came. */
    private void sendTwo(final int action, final float dy)
    {
        final MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties(),
                                                            new MotionEvent.PointerProperties()};
        final MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        for (int i = 0; i < 2; i++)
        {
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i].x = fingerX + 300 * i;
            coords[i].y = fingerY + dy;
        }
        lastEventTime = now;
        final MotionEvent event = MotionEvent.obtain(downTime, now, action, 2, properties, coords, 0, 0, 1f, 1f, 0, 0,
                                                     InputDevice.SOURCE_TOUCHSCREEN, 0);
        layout.dispatchTouchEvent(event);
        event.recycle();
    }

    private void downIn(final View root, final float y)
    {
        now = Math.max(lastEventTime, SystemClock.uptimeMillis()) + 1000;
        downTime = now;
        fingerX = 100;
        fingerY = y;
        dispatch(root, MotionEvent.ACTION_DOWN);
    }

    private void dispatch(final View root, final int action)
    {
        lastEventTime = now;
        final MotionEvent event = MotionEvent.obtain(downTime, now, action, fingerX, fingerY, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        root.dispatchTouchEvent(event);
        event.recycle();
    }

    /** Lets the media go back, or leave, to the end. */
    private static void settle()
    {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MediaSwipeDismissLayout.SETTLE_MS * 4));
    }

    private static float last(final List<Float> values)
    {
        return values.get(values.size() - 1);
    }

    private static int count(final List<Integer> actions, final int action)
    {
        int n = 0;
        for (final int a : actions)
        {
            if (a == action)
            {
                n++;
            }
        }
        return n;
    }
}
