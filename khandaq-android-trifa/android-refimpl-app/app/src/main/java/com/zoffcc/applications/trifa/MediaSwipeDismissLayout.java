package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import com.github.chrisbanes.photoview.PhotoView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.ui.PlayerView;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (inbox #92): the photo or the video of a viewer follows a finger dragged up or down. Let go past
 * DISMISS_FRACTION of the height, or thrown faster than DISMISS_VELOCITY_DP the way it was dragged, it leaves the
 * screen and the viewer closes, as in Telegram and on iOS; short of that it goes back. The black behind it and the
 * top bar fade as it moves, and the chat shows through: the viewers' windows are translucent (the *.Viewer themes).
 * <p>
 * Only a drag of one finger, clearly more down than across, is taken: a sideways swipe, a pinch and a tap stay with
 * the views inside (the photo, the player and its controls), and the viewer refuses a drag where one may not start
 * (a zoomed-in photo, the seek bar of a video). A view inside that keeps its parent from intercepting keeps its
 * moves too: PhotoView while it pans a zoomed-in photo, the seek bar while it seeks.
 * <p>
 * PhotoView keeps the first moves of any drag, also of a photo not zoomed in, and lets go at its second move. The
 * layout follows every move of a gesture from dispatchTouchEvent, those kept from it as well: once the view inside
 * lets go, the media catches up with the finger, and a throw kept to its very end still throws the media away.
 */
public class MediaSwipeDismissLayout extends FrameLayout
{
    /** The share of the height a drag has to pass, let go, to close the viewer. */
    static final float DISMISS_FRACTION = 0.18f;
    /** How fast (dp a second) a throw the way the drag went closes the viewer short of that. */
    static final float DISMISS_VELOCITY_DP = 800f;
    /** The share of the height at which the black behind the media is down to 1 - FADE_DEPTH. */
    static final float FADE_FRACTION = 0.5f;
    /** How far the black fades over FADE_FRACTION; the rest goes as the media leaves the screen. */
    static final float FADE_DEPTH = 0.85f;
    /** How long the media takes to go back, or to leave once let go. */
    static final long SETTLE_MS = 180L;

    /** The viewer the layout is in. */
    interface Listener
    {
        /** Whether a drag of the media may start where a finger came down (x, y in the layout). */
        boolean canDragFrom(float x, float y);

        /** A drag of the media has started. */
        void onDragStarted();

        /** The media is offset px from its place; the black behind it and the bars are backdropAlpha opaque. */
        void onMediaMoved(float offset, float backdropAlpha);

        /** The media has left the screen: the viewer closes. */
        void onDismissed();
    }

    private final int touchSlop;
    private final float density;
    @Nullable
    private Listener listener;
    @Nullable
    private VelocityTracker velocityTracker;
    @Nullable
    private ValueAnimator settle;
    private int pointerId = MotionEvent.INVALID_POINTER_ID;
    private float downX;
    private float downY;
    /** The finger has gone past the slop clearly more down than across: the gesture is a drag of the media. */
    private boolean vertical;
    /** Where the finger was when the gesture became a drag: the media follows it from there. */
    private float dragFromY;
    /** Where the finger would be with the media in its place, as the drag goes. */
    private float dragOriginY;
    private float offset;
    /** This gesture is not a drag of the media: refused where it came down, a second finger, or sideways. */
    private boolean refused;
    /** The layout has the gesture, and the media follows the finger. */
    private boolean dragging;
    /** The media is on its way out: the viewer closes, and no touch is taken any more. */
    private boolean leaving;

    public MediaSwipeDismissLayout(@NonNull final Context context)
    {
        this(context, null);
    }

    public MediaSwipeDismissLayout(@NonNull final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        density = context.getResources().getDisplayMetrics().density;
    }

    /**
     * Ties the layout to its viewer. The black behind the media is the background of the layout's parent, the
     * screen's root, which lies under the system bars as well; it fades with bars, the top bar, and with the bottom bar
     * of the viewer where it has one (redesign v2, C05 viewer), as the media moves.
     * The photo, shown and zoomed in, keeps the finger (it pans), and so does the seek bar of the player while its
     * controls show; the controls hide when a drag starts. The media thrown away closes the activity without an exit
     * animation: it has left already.
     */
    public static void attach(@NonNull final Activity activity, @NonNull final MediaSwipeDismissLayout layout,
                              @Nullable final View bars, @Nullable final PhotoView photo,
                              @Nullable final PlayerView player)
    {
        final ViewParent parent = layout.getParent();
        final Drawable background = (parent instanceof View) ? ((View) parent).getBackground() : null;
        // A drawable from a resource shares its state with every other drawn from it: fade this one alone.
        final Drawable black = (background == null) ? null : background.mutate();
        final View bottom = activity.findViewById(R.id.media_viewer_bottom_bar);
        layout.setListener(new Listener()
        {
            @Override
            public boolean canDragFrom(final float x, final float y)
            {
                if ((photo != null) && photo.isShown() && isZoomedIn(photo.getScale(), photo.getMinimumScale()))
                {
                    return false;
                }
                return (player == null)
                       || !isOver(layout, player.findViewById(androidx.media3.ui.R.id.exo_progress), x, y,
                                  layout.touchSlop);
            }

            @Override
            public void onDragStarted()
            {
                if (player != null)
                {
                    player.hideController();
                }
            }

            @Override
            public void onMediaMoved(final float offset, final float backdropAlpha)
            {
                if (black != null)
                {
                    black.setAlpha(Math.round(backdropAlpha * 255f));
                }
                if (bars != null)
                {
                    bars.setAlpha(backdropAlpha);
                }
                if (bottom != null)
                {
                    bottom.setAlpha(backdropAlpha);
                }
            }

            @Override
            public void onDismissed()
            {
                if (!activity.isFinishing())
                {
                    activity.finish();
                    activity.overridePendingTransition(0, 0);
                }
            }
        });
    }

    /** The viewer the layout tells (attach sets it). */
    void setListener(@Nullable final Listener listener)
    {
        this.listener = listener;
    }

    /** Whether a photo at scale is zoomed in: larger than at its smallest, past a rounding error. */
    static boolean isZoomedIn(final float scale, final float minimumScale)
    {
        return scale > minimumScale + 0.01f;
    }

    /** Whether x, y of parent lie on child, as it is shown, or within slop px above or below it. */
    static boolean isOver(@NonNull final ViewGroup parent, @Nullable final View child, final float x, final float y,
                          final int slop)
    {
        if ((child == null) || !child.isShown())
        {
            return false;
        }
        final Rect area = new Rect();
        child.getDrawingRect(area);
        try
        {
            parent.offsetDescendantRectToMyCoords(child, area);
        }
        catch (IllegalArgumentException notInside)
        {
            // Not a view inside this layout: it is not over the media.
            return false;
        }
        area.inset(0, -slop);
        return area.contains(Math.round(x), Math.round(y));
    }

    /**
     * Whether a finger that has moved dx, dy since it came down drags the media: past the touch slop, and clearly
     * more down than across (the rule of AirModel.isSidewaysSwipe, turned).
     */
    static boolean isVerticalDrag(final float dx, final float dy, final float touchSlop)
    {
        return Math.abs(dy) >= touchSlop && Math.abs(dy) > Math.abs(dx) * 1.5f;
    }

    /**
     * Whether media let go offset px from its place, moving at velocity px a second, leaves a screen height px tall:
     * past DISMISS_FRACTION of it, or thrown faster than DISMISS_VELOCITY_DP the way it was dragged.
     */
    static boolean shouldDismiss(final float offset, final float velocity, final float height, final float density)
    {
        if ((height <= 0f) || (offset == 0f))
        {
            return false;
        }
        if (Math.abs(offset) >= height * DISMISS_FRACTION)
        {
            return true;
        }
        return (Math.abs(velocity) >= DISMISS_VELOCITY_DP * density) && (Math.signum(velocity) == Math.signum(offset));
    }

    /**
     * How opaque the black behind media offset px on a screen height px tall is: 1 in place, 1 - FADE_DEPTH at
     * FADE_FRACTION of the height, and 0 when the media is a whole height away, gone.
     */
    static float backdropAlpha(final float offset, final float height)
    {
        if (height <= 0f)
        {
            return 1f;
        }
        final float share = Math.min(1f, Math.abs(offset) / height);
        if (share <= FADE_FRACTION)
        {
            return 1f - FADE_DEPTH * (share / FADE_FRACTION);
        }
        return (1f - FADE_DEPTH) * (1f - (share - FADE_FRACTION) / (1f - FADE_FRACTION));
    }

    @Override
    public boolean dispatchTouchEvent(final MotionEvent event)
    {
        if (leaving)
        {
            // On its way out: no touch reaches the media any more.
            return true;
        }
        follow(event);
        final boolean handled = super.dispatchTouchEvent(event);
        final int action = event.getActionMasked();
        if ((action == MotionEvent.ACTION_UP) || (action == MotionEvent.ACTION_CANCEL))
        {
            // Over, also when a view inside kept it to its end: the next gesture starts afresh.
            end(false);
        }
        return handled;
    }

    @Override
    public boolean onInterceptTouchEvent(final MotionEvent event)
    {
        switch (event.getActionMasked())
        {
            case MotionEvent.ACTION_MOVE:
                if (!dragging && vertical && !refused)
                {
                    // A drag, just now or since a view inside let go of the finger: the media catches up with it.
                    startDrag(dragFromY);
                    followFinger(event);
                }
                return dragging;
            case MotionEvent.ACTION_UP:
                return thrownAway(event);
            default:
                return dragging;
        }
    }

    @Override
    public boolean onTouchEvent(final MotionEvent event)
    {
        switch (event.getActionMasked())
        {
            case MotionEvent.ACTION_DOWN:
                // No view inside took the touch: it may still become a drag.
                return dragging || !refused;
            case MotionEvent.ACTION_POINTER_DOWN:
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging)
                {
                    if (!vertical || refused)
                    {
                        return !refused;
                    }
                    startDrag(dragFromY);
                }
                followFinger(event);
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (dragging && (event.getPointerId(event.getActionIndex()) == pointerId))
                {
                    end(true);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging)
                {
                    // Where the finger left the screen.
                    followFinger(event);
                }
                end(true);
                return true;
            case MotionEvent.ACTION_CANCEL:
                end(false);
                return true;
            default:
                return dragging;
        }
    }

    @Override
    protected void onDetachedFromWindow()
    {
        if (settle != null)
        {
            settle.cancel();
        }
        recycleTracker();
        super.onDetachedFromWindow();
    }

    /**
     * Follows every touch of a gesture before the views inside get it, also the moves one of them keeps from the
     * layout: how fast the finger goes, and whether the gesture is a drag of the media.
     */
    private void follow(final MotionEvent event)
    {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
        {
            begin(event);
        }
        track(event);
        switch (event.getActionMasked())
        {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!dragging)
                {
                    // A second finger: a pinch, not a drag.
                    refused = true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                classify(event);
                break;
            default:
                break;
        }
    }

    private void begin(final MotionEvent event)
    {
        pointerId = event.getPointerId(0);
        downX = event.getX();
        downY = event.getY();
        vertical = false;
        refused = (listener == null) || !listener.canDragFrom(downX, downY);
        // A finger on media going back catches it where it is.
        if (!refused && (settle != null) && settle.isRunning())
        {
            settle.cancel();
            vertical = true;
            startDrag(downY);
        }
    }

    /**
     * Past the slop, tells a drag of the media, clearly more down than across, from a sideways swipe. A busy frame
     * brings several moves in one event, the earlier ones as its history: each counts, so that a quick throw that
     * came in one event still starts where the finger passed the slop.
     */
    private void classify(final MotionEvent event)
    {
        if (dragging || vertical || refused)
        {
            return;
        }
        final int index = event.findPointerIndex(pointerId);
        if (index < 0)
        {
            return;
        }
        final int history = event.getHistorySize();
        for (int sample = 0; sample <= history; sample++)
        {
            final float x = (sample < history) ? event.getHistoricalX(index, sample) : event.getX(index);
            final float y = (sample < history) ? event.getHistoricalY(index, sample) : event.getY(index);
            if (isVerticalDrag(x - downX, y - downY, touchSlop))
            {
                vertical = true;
                dragFromY = y;
                return;
            }
            if (Math.abs(x - downX) >= touchSlop)
            {
                // Sideways: the views inside keep it.
                refused = true;
                return;
            }
        }
    }

    /**
     * A drag a view inside kept the moves of until it let go, too quick for the layout to take on the way (PhotoView
     * lets go at its second move): whether, let go now, it throws the media away, which then leaves.
     */
    private boolean thrownAway(final MotionEvent event)
    {
        final int index = event.findPointerIndex(pointerId);
        if (dragging || !vertical || refused || (index < 0)
            || !shouldDismiss(event.getY(index) - dragFromY + offset, velocity(), getHeight(), density))
        {
            return false;
        }
        startDrag(dragFromY);
        followFinger(event);
        end(true);
        return true;
    }

    /** The layout takes the gesture: the media follows the finger from fromY on, going on from where it is. */
    private void startDrag(final float fromY)
    {
        dragging = true;
        dragOriginY = fromY - offset;
        final ViewParent parent = getParent();
        if (parent != null)
        {
            parent.requestDisallowInterceptTouchEvent(true);
        }
        if (listener != null)
        {
            listener.onDragStarted();
        }
    }

    private void followFinger(final MotionEvent event)
    {
        final int index = event.findPointerIndex(pointerId);
        if (index >= 0)
        {
            move(event.getY(index) - dragOriginY);
        }
    }

    private void move(final float to)
    {
        offset = to;
        for (int i = 0; i < getChildCount(); i++)
        {
            getChildAt(i).setTranslationY(to);
        }
        if (listener != null)
        {
            listener.onMediaMoved(to, backdropAlpha(to, getHeight()));
        }
    }

    /** The gesture ends: let go (released), dragged media leaves or goes back; cancelled, it goes back. */
    private void end(final boolean released)
    {
        if (dragging)
        {
            if (released && shouldDismiss(offset, velocity(), getHeight(), density))
            {
                leave();
            }
            else
            {
                settleTo(0f, null);
            }
        }
        dragging = false;
        vertical = false;
        refused = false;
        pointerId = MotionEvent.INVALID_POINTER_ID;
        recycleTracker();
    }

    /** How fast the finger goes down (px a second; up is negative), from every move it made. */
    private float velocity()
    {
        if ((velocityTracker == null) || (pointerId == MotionEvent.INVALID_POINTER_ID))
        {
            return 0f;
        }
        velocityTracker.computeCurrentVelocity(1000);
        return velocityTracker.getYVelocity(pointerId);
    }

    private void leave()
    {
        leaving = true;
        settleTo(Math.signum(offset) * Math.max(getHeight(), 1), new AnimatorListenerAdapter()
        {
            @Override
            public void onAnimationEnd(final Animator animation)
            {
                if (listener != null)
                {
                    listener.onDismissed();
                }
            }
        });
    }

    private void settleTo(final float target, @Nullable final AnimatorListenerAdapter done)
    {
        if (settle != null)
        {
            settle.cancel();
        }
        final ValueAnimator animator = ValueAnimator.ofFloat(offset, target);
        animator.setDuration(SETTLE_MS);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> move((float) a.getAnimatedValue()));
        if (done != null)
        {
            animator.addListener(done);
        }
        settle = animator;
        animator.start();
    }

    private void track(final MotionEvent event)
    {
        if (velocityTracker == null)
        {
            velocityTracker = VelocityTracker.obtain();
        }
        velocityTracker.addMovement(event);
    }

    private void recycleTracker()
    {
        if (velocityTracker != null)
        {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
