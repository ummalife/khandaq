package me.jagar.chatvoiceplayerlibrary;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

import org.khandaq.messenger.R;

import com.zoffcc.applications.trifa.MediaSeek;
import com.zoffcc.applications.trifa.ReplySwipeCallback;

import java.io.File;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

public class PlayerVisualizerSeekbar extends androidx.appcompat.widget.AppCompatSeekBar {

    /**
     * KHANDAQ (29.11): what the knob on the wave tells its player (VoiceKnob): that a finger took it, where it stands
     * under the finger, and where the note goes on from once it is let go, tapped or stepped by TalkBack.
     */
    public interface KnobListener {
        /** A finger took the knob: from here the touch is the knob's, not the row's long press. */
        void onKnobGrabbed();

        /** The knob stands at positionMs under the finger. */
        void onKnobMoved(int positionMs);

        /** The note goes on from positionMs: the knob was let go there, or a tap or TalkBack put it there. */
        void onKnobSet(int positionMs);

        /** The knob was let go of without a place: the touch was taken away, or the row went to another note. */
        void onKnobDropped();
    }

    /**
     * constant value for Height of the bar
     */
    public static final int VISUALIZER_HEIGHT = 28;

    // KHANDAQ (29.11): what a touch on the wave is so far
    private static final int TOUCH_NONE = 0;
    private static final int TOUCH_WAVE = 1;
    private static final int TOUCH_KNOB = 2;
    private static final int TOUCH_HELD = 3;

    /**
     * bytes array converted from file.
     */
    private byte[] bytes;

    /**
     * Where the played part ends, in pixels: under the knob's centre.
     */
    private float denseness;

    /**
     * Canvas painting for sample scale, filling played part of audio sample
     */
    private final Paint playedStatePainting = new Paint();
    /**
     * Canvas painting for sample scale, filling not played part of audio sample
     */
    private final Paint notPlayedStatePainting = new Paint();
    // KHANDAQ (29.11): the knob, in the colour of the played part
    private final Paint knobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int width;
    private int height;

    // KHANDAQ (29.11): the playback the knob shows (showPlayback), and how it is held and grows (VoiceKnob)
    @Nullable
    private KnobListener knobListener;
    private boolean seekable;
    private int durationMs;
    private int anchorMs;
    private long anchorAtMs;
    private boolean playing;
    private float speed = 1f;
    // KHANDAQ (#82): where the knob of a note that plays on waits for its player (VoiceKnob.waits), -1 for nowhere;
    // and where it last put the note, when, and whether the note played then (VoiceKnob.oldPlace), -1 for nowhere
    private long waitMs = -1L;
    private int seekToMs = -1;
    private long seekAtMs;
    private boolean seekPlaying;
    private int touch = TOUCH_NONE;
    private float downX;
    private float downY;
    private int heldMs;
    private float growFrom;
    private float growTo;
    private long growSinceMs;
    private float touchSlop;

    public PlayerVisualizerSeekbar(Context context) {
        super(context);
        init();
    }

    public PlayerVisualizerSeekbar(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public void setColors(int playedColor, int notPlayedColor){
        playedStatePainting.setColor(notPlayedColor);
        notPlayedStatePainting.setColor(playedColor);
        knobPaint.setColor(playedColor);
    }
    private void init() {
        bytes = null;

        playedStatePainting.setStrokeWidth(1f);
        playedStatePainting.setAntiAlias(true);
        playedStatePainting.setColor(ContextCompat.getColor(getContext(), R.color.gray));
        notPlayedStatePainting.setStrokeWidth(1f);
        notPlayedStatePainting.setAntiAlias(true);
        notPlayedStatePainting.setColor(ContextCompat.getColor(getContext(), R.color.md_pink_200));
        knobPaint.setColor(notPlayedStatePainting.getColor());
        touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        // KHANDAQ (29.11): the arrow keys and TalkBack's own setting of the place move the note too
        super.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(final SeekBar bar, final int progress, final boolean fromUser) {
                if (fromUser && (touch != TOUCH_HELD) && canSeek()) {
                    place(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(final SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(final SeekBar bar) {
            }
        });
    }

    /**
     * update and redraw Visualizer view
     */
    public void updateVisualizer(File file) {

        FileUtils.updateVisualizer(getContext(), file, this);
    }

    public void vupdateVisualizer(info.guardianproject.iocipher.File vfile) {

        FileUtils.vupdateVisualizer(getContext(), vfile, this);
    }

    public void setBytes(byte[] bytes){
        this.bytes = bytes;
    }

    /**
     * Update player percent. 0 - file not played, 1 - full played
     *
     * @param percent
     */
    public void updatePlayerPercent(float percent) {
        showPlayback(Math.round(Math.max(0f, Math.min(1f, percent)) * getMax()), getMax(), false, 1f);
    }

    /** KHANDAQ (29.11): who hears what the knob does (the player view of the note). */
    public void setKnobListener(@Nullable final KnobListener listener) {
        knobListener = listener;
    }

    /** KHANDAQ (29.11): whether the note can be moved in: only one that is here and whose length is known. */
    public void setSeekable(final boolean seekable) {
        if (!seekable && (touch == TOUCH_HELD)) {
            dropKnob();
        }
        this.seekable = seekable;
    }

    /** KHANDAQ (29.11): whether a finger holds the knob (the player keeps its time off the label meanwhile). */
    public boolean isKnobHeld() {
        return touch == TOUCH_HELD;
    }

    /**
     * KHANDAQ (29.11): where the note's playback is, from the player's tick: the knob stands at positionMs of
     * durationMs and, while the note plays, moves on from there every frame at the note's speed until the next tick.
     * A held knob stays under the finger. KHANDAQ (#82): it goes neither back and forth while the note plays on, it
     * waits for a player that is behind it instead (VoiceKnob.waits), nor to the place the player says for a moment
     * after the knob put the note elsewhere (VoiceKnob.oldPlace).
     */
    public void showPlayback(final int positionMs, final int durationMs, final boolean playing, final float speed) {
        if (durationMs > 0) {
            this.durationMs = durationMs;
            if (getMax() != durationMs) {
                setMax(durationMs);
                setKeyProgressIncrement(MediaSeek.STEP_MS);
            }
        }
        final long now = SystemClock.uptimeMillis();
        if (seekToMs >= 0) {
            if (VoiceKnob.oldPlace(positionMs, seekToMs, now - seekAtMs, speed, seekPlaying, playing)) {
                return;
            }
            seekToMs = -1;
        }
        final long shown = shownMs(now);
        waitMs = ((touch != TOUCH_HELD) && VoiceKnob.waits(shown, positionMs, this.playing, playing, speed))
                ? shown : -1L;
        setProgress(positionMs);
        anchorMs = positionMs;
        anchorAtMs = now;
        this.playing = playing;
        this.speed = speed;
        invalidate();
    }

    /** KHANDAQ (#82): where the knob stands now, the place the player's time shows. */
    public int shownPlaybackMs() {
        return shownMs(SystemClock.uptimeMillis());
    }

    /**
     * KHANDAQ (29.11): lets go of a held knob without a place (the row went to another note); the player shows the
     * playback again.
     */
    public void dropKnob() {
        if (touch != TOUCH_HELD) {
            return;
        }
        endTouch();
        if (knobListener != null) {
            knobListener.onKnobDropped();
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        width = getMeasuredWidth();
        height = getMeasuredHeight();
    }

    @Override
    protected void onDetachedFromWindow() {
        dropKnob();
        if (touch != TOUCH_NONE) {
            endTouch();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (width == 0) {
            return;
        }
        final long now = SystemClock.uptimeMillis();
        final float inset = inset();
        // KHANDAQ (29.11): the played part ends under the knob, whose path keeps it whole at either end
        denseness = knobX(now);

        if (bytes == null) {
            float middle_vertical_top = (height / 2) - 1;
            float middle_vertical_bottom = (height / 2) + 1;
            canvas.drawRect(inset, middle_vertical_top, width - inset, middle_vertical_bottom, playedStatePainting);
            canvas.drawRect(inset, middle_vertical_top, denseness, middle_vertical_bottom, notPlayedStatePainting);
        } else {
            drawWave(canvas, inset);
        }

        final float growth = VoiceKnob.growth(growFrom, growTo, growSinceMs, now);
        canvas.drawCircle(denseness, height / 2f, density() * VoiceKnob.diameterDp(growth) / 2f, knobPaint);
        if (moving(now) || (growth != growTo)) {
            postInvalidateOnAnimation();
        }
    }

    private void drawWave(final Canvas canvas, final float inset) {
        float totalBarsCount = (width - 2 * inset) / dp(3);
        if (totalBarsCount <= 0.1f) {
            return;
        }
        byte value;
        int samplesCount = (bytes.length * 8 / 5);
        float samplesPerBar = samplesCount / totalBarsCount;
        float barCounter = 0;
        int nextBarNum = 0;

        int y = (height - dp(VISUALIZER_HEIGHT));
        int barNum = 0;
        int lastBarNum;
        int drawBarCount;

        for (int a = 0; a < samplesCount; a++) {
            if (a != nextBarNum) {
                continue;
            }
            drawBarCount = 0;
            lastBarNum = nextBarNum;
            while (lastBarNum == nextBarNum) {
                barCounter += samplesPerBar;
                nextBarNum = (int) barCounter;
                drawBarCount++;
            }

            int bitPointer = a * 5;
            int byteNum = bitPointer / Byte.SIZE;
            int byteBitOffset = bitPointer - byteNum * Byte.SIZE;
            int currentByteCount = Byte.SIZE - byteBitOffset;
            int nextByteRest = 5 - currentByteCount;
            value = (byte) ((bytes[byteNum] >> byteBitOffset) & ((2 << (Math.min(5, currentByteCount) - 1)) - 1));
            if (nextByteRest > 0) {
                value <<= nextByteRest;
                value |= bytes[byteNum + 1] & ((2 << (nextByteRest - 1)) - 1);
            }

            for (int b = 0; b < drawBarCount; b++) {
                float x = inset + barNum * dp(3);
                float left = x;
                float top = y + dp(VISUALIZER_HEIGHT - Math.max(1, VISUALIZER_HEIGHT * value / 31.0f));
                float right = x + dp(2);
                float bottom = y + dp(VISUALIZER_HEIGHT);

                if (x < denseness && x + dp(2) < denseness) {
                    canvas.drawRect(left, top, right, bottom, notPlayedStatePainting);

                } else {
                    canvas.drawRect(left, top, right, bottom, playedStatePainting);
                    if (x < denseness) {
                        canvas.drawRect(left, top, right, bottom, notPlayedStatePainting);
                    }
                }
                barNum++;
            }
        }
    }

    /**
     * KHANDAQ (29.11): the knob takes the touch, as in WhatsApp. A finger on it that moves sideways takes it, with a
     * tick: it grows, follows the finger, the player shows the time under the finger, and the note goes on from where
     * it is let go. A tap anywhere on the wave puts the note there. A swipe that starts off the knob stays the row's
     * (to reply), an upright one the list's, and a long press the row's (to select the note).
     */
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!canSeek()) {
            if (touch != TOUCH_NONE) {
                endTouch();
            }
            return false;
        }
        final float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (touch != TOUCH_NONE) {
                    dropKnob();
                    endTouch();
                }
                downX = x;
                downY = event.getY();
                if (VoiceKnob.onKnob(x, knobX(SystemClock.uptimeMillis()), density() * VoiceKnob.TARGET_DP / 2f)) {
                    touch = TOUCH_KNOB;
                    // The row's swipe to reply would take a quick sideways move before the knob could.
                    ReplySwipeCallback.holdRow(this, true);
                } else {
                    touch = TOUCH_WAVE;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (touch == TOUCH_HELD) {
                    moveKnob(x);
                } else if (touch != TOUCH_NONE) {
                    final float dx = x - downX;
                    final float dy = event.getY() - downY;
                    if ((touch == TOUCH_KNOB) && VoiceKnob.grabs(dx, dy, touchSlop * VoiceKnob.GRAB_SLOP_PART)) {
                        grabKnob(x);
                    } else if ((dx * dx + dy * dy) > (touchSlop * touchSlop)) {
                        // a swipe of the row or a scroll of the list: not the knob's
                        endTouch();
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (touch == TOUCH_HELD) {
                    final int at = positionAt(x);
                    endTouch();
                    setProgress(at);
                    place(at);
                } else if (touch != TOUCH_NONE) {
                    endTouch();
                    final int at = positionAt(x);
                    setProgress(at);
                    place(at);
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (touch == TOUCH_HELD) {
                    dropKnob();
                } else if (touch != TOUCH_NONE) {
                    endTouch();
                }
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    /**
     * KHANDAQ (29.11): TalkBack hears the note's place in its length, and steps it 5 s on or back; a note that cannot
     * be moved in offers no step.
     */
    @Override
    public void onInitializeAccessibilityNodeInfo(final AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        final int at = Math.max(0, Math.min(getProgress(), durationMs));
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, Math.max(0, durationMs), at));
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        if (canSeek()) {
            if (at > 0) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }
            if (at < durationMs) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            }
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        }
    }

    @Override
    public boolean performAccessibilityAction(final int action, @Nullable final Bundle arguments) {
        if ((action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                || (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            if (!canSeek()) {
                return false;
            }
            final int at = getProgress();
            final int to = MediaSeek.step(at, durationMs, action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (to == at) {
                return false;
            }
            setProgress(to);
            place(to);
            return true;
        }
        if ((action == android.R.id.accessibilityActionSetProgress) && !canSeek()) {
            return false;
        }
        return super.performAccessibilityAction(action, arguments);
    }

    private boolean canSeek() {
        return seekable && (durationMs > 0) && isEnabled() && (knobListener != null);
    }

    private void grabKnob(final float x) {
        touch = TOUCH_HELD;
        final ViewParent parent = getParent();
        if (parent != null) {
            // the list does not scroll under the finger that holds the knob
            parent.requestDisallowInterceptTouchEvent(true);
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        grow(true);
        if (knobListener != null) {
            knobListener.onKnobGrabbed();
        }
        moveKnob(x);
    }

    private void moveKnob(final float x) {
        heldMs = positionAt(x);
        invalidate();
        if (knobListener != null) {
            knobListener.onKnobMoved(heldMs);
        }
    }

    /**
     * The note goes on from ms: the knob stands there at once, and the player's next tick follows. KHANDAQ (#82): the
     * knob goes back if it is put back, and the place the player had is not shown for a moment (VoiceKnob.oldPlace).
     */
    private void place(final int ms) {
        anchorMs = ms;
        anchorAtMs = SystemClock.uptimeMillis();
        waitMs = -1L;
        seekToMs = ms;
        seekAtMs = anchorAtMs;
        seekPlaying = playing;
        invalidate();
        if (knobListener != null) {
            knobListener.onKnobSet(ms);
        }
    }

    private void endTouch() {
        if (touch == TOUCH_HELD) {
            grow(false);
        }
        touch = TOUCH_NONE;
        ReplySwipeCallback.holdRow(this, false);
        invalidate();
    }

    private void grow(final boolean held) {
        final long now = SystemClock.uptimeMillis();
        growFrom = VoiceKnob.growth(growFrom, growTo, growSinceMs, now);
        growTo = held ? 1f : 0f;
        growSinceMs = now;
        invalidate();
    }

    /** Where the knob's centre stands now, in pixels from the wave's left: time runs left to right, as on tape. */
    private float knobX(final long now) {
        return VoiceKnob.centreX(MediaSeek.fraction(shownMs(now), durationMs), width, inset());
    }

    private int shownMs(final long now) {
        if (touch == TOUCH_HELD) {
            return heldMs;
        }
        final long at = VoiceKnob.playedAt(anchorMs, anchorAtMs, now, speed, durationMs, playing);
        // KHANDAQ (#82): waiting for the player, the knob stays until the note comes up to it
        return (int) ((playing && (waitMs > at)) ? waitMs : at);
    }

    /** Whether the knob moves on by itself: the note plays, nobody holds it, and the next tick is not overdue. */
    private boolean moving(final long now) {
        return playing && (touch != TOUCH_HELD) && (durationMs > 0) && (shownMs(now) < durationMs)
                && ((now - anchorAtMs) < VoiceKnob.AHEAD_MS);
    }

    private int positionAt(final float x) {
        return VoiceKnob.positionAt(x, width, inset(), durationMs);
    }

    /** Half the grown knob: its path stops this far from either end, so it never shows cut. */
    private float inset() {
        return density() * VoiceKnob.HELD_DP / 2f;
    }

    private float density() {
        return getContext().getResources().getDisplayMetrics().density;
    }

    public int dp(float value) {
        if (value == 0) {
            return 0;
        }
        return (int) Math.ceil(getContext().getResources().getDisplayMetrics().density * value);
    }
}
