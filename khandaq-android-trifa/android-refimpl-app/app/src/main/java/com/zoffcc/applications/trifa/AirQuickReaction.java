package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.AnimationUtils;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

/**
 * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): a double tap on a message puts the double-tap reaction on it, and a
 * second takes it back, through the function a pick in the bar of the menu calls (HelperMessageReaction
 * .toggleOwnReaction), on the lines that take a reaction (QuickReaction.takes), nowhere while messages are chosen and
 * nowhere with the setting Off. The row of a message (AirBubbleRow) hands every touch here before its parts get it.
 * <p>
 * Where on the message (section 2.3): the words, the time and the marks and the bubble around them react; a link, a
 * mention, the name, the quote, "edited", Read more, a chip and a button keep their tap, twice for a double tap, and
 * never react. A photo, an item of an album, a circle, the map of a location and the row of a file react too, so their
 * tap waits (2.4): the row holds back its lift from them, as a cancel, and clicks them itself 300 ms after the touch
 * went down (ViewConfiguration.getDoubleTapTimeout), once no second tap can come; a second tap there in time is the
 * double tap, and nothing opens. A long press, a drag and every other way in (TalkBack, Switch Access, a keyboard)
 * never wait. A screen reader gets the reaction as the first action of the message (2.6); a light tick and the chip's
 * motion come only when ours changed (section 3).
 */
final class AirQuickReaction
{
    /** The chip that holds ours after a double tap comes in from this scale (section 3). */
    static final float ARRIVAL_SCALE = 0.6f;
    /** How long a chip that is to come in waits for the row to be drawn again with it. */
    private static final long ARRIVAL_WAIT_MS = 3000L;
    /** The chips that are to come in, by the key of their message: their emoji and when it was asked. */
    private static final Map<String, Arrival> ARRIVALS = new LinkedHashMap<>();
    private static final int ARRIVALS_KEPT = 16;

    private AirQuickReaction()
    {
    }

    // ---- the rows of the conversations ----

    /** The row of a message of a person or of Saved Messages: a double tap reacts on it, as the bar of its menu does. */
    static void attachDirect(@Nullable final View itemView, @Nullable final Message m)
    {
        if ((itemView == null) || (m == null))
        {
            attach(itemView, null, null, null, null);
            return;
        }
        final Context context = itemView.getContext();
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        attach(itemView, key(false, m.id),
               () -> QuickReaction.takes(m, AirBubbles.choosing(context)) ? QuickReaction.now(prefs) : null,
               () -> m.reactions, emoji -> HelperMessageReaction.toggleOwnReaction(false, m.id, emoji));
    }

    /** The row of a message of a group: a double tap reacts on it while we may react there. */
    static void attachGroup(@Nullable final View itemView, @Nullable final GroupMessage gm)
    {
        if ((itemView == null) || (gm == null))
        {
            attach(itemView, null, null, null, null);
            return;
        }
        final Context context = itemView.getContext();
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        attach(itemView, key(true, gm.id),
               () -> QuickReaction.takes(gm, AirBubbles.choosing(context)) ? QuickReaction.now(prefs) : null,
               () -> gm.reactions, emoji -> HelperMessageReaction.toggleOwnReaction(true, gm.id, emoji));
    }

    /**
     * The row of an album (MediaAlbumUi): a double tap reacts on its item 0, {@code first}, as its menu and its chips
     * do (DESIGN-media-albums.md 5.4).
     */
    static void attachAlbum(@Nullable final View itemView, @Nullable final Object first)
    {
        if (first instanceof GroupMessage)
        {
            attachGroup(itemView, (GroupMessage) first);
        }
        else if (first instanceof Message)
        {
            attachDirect(itemView, (Message) first);
        }
        else
        {
            attach(itemView, null, null, null, null);
        }
    }

    /**
     * What a double tap on the row of {@code itemView} (its layout_message_container, an AirBubbleRow) does: {@code
     * armed} says the reaction it puts now, null where it puts none (a line that takes none, Select, Off); {@code
     * reactions} the reactions on the message as the row shows them; {@code toggle} picks one, as the bar of the menu
     * does. {@code key} names the message, for the chip that comes in once the row is drawn again. Null for {@code
     * armed} takes it all off, as for a row used again for a message that takes none.
     */
    static void attach(@Nullable final View itemView, @Nullable final String key, @Nullable final Supplier<String> armed,
                       @Nullable final Supplier<String> reactions, @Nullable final Consumer<String> toggle)
    {
        final AirBubbleRow row = rowOf(itemView);
        if (row == null)
        {
            return;
        }
        mark(row.findViewById(R.id.m_text), QuickReaction.Part.WORDS);
        mark(row.findViewById(R.id.ft_caption_text), QuickReaction.Part.WORDS);
        // The player of a voice note: its button and its wave keep their touches.
        mark(row.findViewById(R.id.ft_audio_player), QuickReaction.Part.BUTTON);
        if ((armed == null) || (reactions == null) || (toggle == null))
        {
            row.setQuickTaps(null);
            return;
        }
        final Taps taps = row.quickTaps();
        if ((taps != null) && (key != null) && key.equals(taps.key))
        {
            // The same message drawn again (its progress, its marks): a tap it holds still opens.
            taps.update(armed, reactions, toggle);
        }
        else
        {
            row.setQuickTaps(new Taps(key, armed, reactions, toggle));
        }
        arrive(row, key);
    }

    /** The row of a message: the view itself when it is one, else its layout_message_container. */
    @Nullable
    static AirBubbleRow rowOf(@Nullable final View view)
    {
        if (view instanceof AirBubbleRow)
        {
            return (AirBubbleRow) view;
        }
        final View row = (view == null) ? null : view.findViewById(R.id.layout_message_container);
        return (row instanceof AirBubbleRow) ? (AirBubbleRow) row : null;
    }

    /** {@code view} shows {@code part} of its message (section 2.3); null forgets it. */
    static void mark(@Nullable final View view, @Nullable final QuickReaction.Part part)
    {
        if (view != null)
        {
            view.setTag(R.id.kq_quick_reaction_part, part);
        }
    }

    private static String key(final boolean group, final long id)
    {
        return (group ? "g:" : "d:") + id;
    }

    // ---- where on the message ----

    /** A part of a message under a point of its row, and the view that shows it (null for the bubble around it). */
    static final class Hit
    {
        final QuickReaction.Part part;
        @Nullable
        final View view;

        Hit(final QuickReaction.Part part, @Nullable final View view)
        {
            this.part = part;
            this.view = view;
        }
    }

    /**
     * The part of the message at ({@code x}, {@code y}) of its row: the "edited" mark by its target; else the first
     * view, from the deepest one under the point outwards, that says its part (mark) or takes a tap of its own (a
     * control: a chip, a button, the quote, the name, Read more); the words a link or a mention where a span takes the
     * tap; the bubble, the time and the marks where none does. Null beside the bubble: the room of the row, the tile.
     */
    @Nullable
    static Hit partAt(final ViewGroup row, final float x, final float y)
    {
        if (AirEditHistory.targetAt(row, (int) x, (int) y) != null)
        {
            return new Hit(QuickReaction.Part.EDITED, null);
        }
        final float[] point = {x, y};
        View at = deepest(row, point);
        while ((at != null) && (at != row))
        {
            final Object part = at.getTag(R.id.kq_quick_reaction_part);
            if (part instanceof QuickReaction.Part)
            {
                if ((part == QuickReaction.Part.WORDS) && (at instanceof TextView) && spanAt((TextView) at, row, x, y))
                {
                    return new Hit(QuickReaction.Part.LINK, at);
                }
                return new Hit((QuickReaction.Part) part, at);
            }
            if (at.getTag(R.id.kq_reaction_chip_emoji) != null)
            {
                return new Hit(QuickReaction.Part.CHIP, at);
            }
            if (at.isClickable() || at.isLongClickable())
            {
                return new Hit(QuickReaction.Part.BUTTON, at);
            }
            if (at instanceof AirBubbleLayout)
            {
                return new Hit(QuickReaction.Part.META, null);
            }
            at = (at.getParent() instanceof View) ? (View) at.getParent() : null;
        }
        return null;
    }

    /** The deepest shown view of {@code group} under {@code point}, given in the group's coordinates; null for none. */
    @Nullable
    private static View deepest(final ViewGroup group, final float[] point)
    {
        for (int i = group.getChildCount() - 1; i >= 0; i--)
        {
            final View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE)
            {
                continue;
            }
            final float localX = point[0] + group.getScrollX() - child.getLeft() - child.getTranslationX();
            final float localY = point[1] + group.getScrollY() - child.getTop() - child.getTranslationY();
            if ((localX < 0) || (localY < 0) || (localX >= child.getWidth()) || (localY >= child.getHeight()))
            {
                continue;
            }
            if (child instanceof ViewGroup)
            {
                final float[] inner = {localX, localY};
                final View deeper = deepest((ViewGroup) child, inner);
                if (deeper != null)
                {
                    return deeper;
                }
            }
            return child;
        }
        return null;
    }

    /** Whether a span that takes a tap (a link, a mention) is under the point of the row, as a link's touch finds it. */
    private static boolean spanAt(final TextView text, final ViewGroup row, final float x, final float y)
    {
        final CharSequence shown = text.getText();
        final Layout layout = text.getLayout();
        if (!(shown instanceof Spanned) || (layout == null))
        {
            return false;
        }
        final Rect box = new Rect(0, 0, text.getWidth(), text.getHeight());
        row.offsetDescendantRectToMyCoords(text, box);
        final int inX = (int) (x - box.left) - text.getTotalPaddingLeft() + text.getScrollX();
        final int inY = (int) (y - box.top) - text.getTotalPaddingTop() + text.getScrollY();
        final int line = layout.getLineForVertical(inY);
        if ((inX < layout.getLineLeft(line)) || (inX > layout.getLineRight(line)))
        {
            return false;
        }
        final int offset = layout.getOffsetForHorizontal(line, inX);
        return ((Spanned) shown).getSpans(offset, offset, ClickableSpan.class).length > 0;
    }

    // ---- the gesture ----

    /** What a double tap on one row does, and the tap held for it on a part that waits. */
    static final class Taps
    {
        @Nullable
        private final String key;
        private Supplier<String> armed;
        private Supplier<String> reactions;
        private Consumer<String> toggle;

        /** The touch under way: when and where it came down, on what, and whether it is still a tap. */
        private long downTime;
        private float downX;
        private float downY;
        @Nullable
        private Hit downHit;
        private boolean tap;
        /** It is the second tap of a double tap. */
        private boolean second;
        /** The tap before it, while a second may come: when it came down, where, on what, and what it would put. */
        private long firstDown = -1L;
        private float firstX;
        private float firstY;
        @Nullable
        private Hit firstHit;
        @Nullable
        private String firstArmed;
        /** The click of a part that waits, held until no second tap can come. */
        @Nullable
        private Runnable held;

        Taps(@Nullable final String key, final Supplier<String> armed, final Supplier<String> reactions,
             final Consumer<String> toggle)
        {
            this.key = key;
            this.armed = armed;
            this.reactions = reactions;
            this.toggle = toggle;
        }

        /** The message of this row drawn again: what a double tap does now. */
        void update(final Supplier<String> armed, final Supplier<String> reactions, final Consumer<String> toggle)
        {
            this.armed = armed;
            this.reactions = reactions;
            this.toggle = toggle;
        }

        /** The reaction a double tap puts now, or null. */
        @Nullable
        String armed()
        {
            return armed.get();
        }

        /** The reactions of the message as its row shows them. */
        @Nullable
        String reactions()
        {
            return reactions.get();
        }

        /**
         * An event of the row, before its parts get it: what they get, the event itself or, for the lift of a tap held
         * for a double tap and of the double tap's second tap on a part that waits, a cancel, which the caller
         * recycles.
         */
        MotionEvent observe(final ViewGroup row, final MotionEvent event)
        {
            switch (event.getActionMasked())
            {
                case MotionEvent.ACTION_DOWN:
                    down(row, event);
                    return event;
                case MotionEvent.ACTION_POINTER_DOWN:
                    tap = false;
                    return event;
                case MotionEvent.ACTION_MOVE:
                    if (tap && moved(row, event))
                    {
                        tap = false;
                    }
                    return event;
                case MotionEvent.ACTION_UP:
                    return up(row, event);
                case MotionEvent.ACTION_CANCEL:
                    tap = false;
                    second = false;
                    return event;
                default:
                    return event;
            }
        }

        private void down(final ViewGroup row, final MotionEvent event)
        {
            downTime = event.getEventTime();
            downX = event.getX();
            downY = event.getY();
            downHit = partAt(row, downX, downY);
            tap = event.getPointerCount() == 1;
            final int slop = ViewConfiguration.get(row.getContext()).getScaledDoubleTapSlop();
            second = (firstDown >= 0L) && ((downTime - firstDown) <= ViewConfiguration.getDoubleTapTimeout())
                     && (square(downX - firstX) + square(downY - firstY) <= square(slop));
            if (second)
            {
                // The double tap: what the first tap held opens nothing.
                drop(row);
            }
            else
            {
                // A tap of its own: the one held before it acts now.
                release(row);
                firstDown = -1L;
            }
        }

        private boolean moved(final ViewGroup row, final MotionEvent event)
        {
            final int slop = ViewConfiguration.get(row.getContext()).getScaledTouchSlop();
            return square(event.getX() - downX) + square(event.getY() - downY) > square(slop);
        }

        private MotionEvent up(final ViewGroup row, final MotionEvent event)
        {
            final long now = event.getEventTime();
            if (!tap || ((now - downTime) >= ViewConfiguration.getLongPressTimeout()))
            {
                // A drag or a long press: the menu's, the list's; no tap to count.
                second = false;
                firstDown = -1L;
                return event;
            }
            if (second)
            {
                second = false;
                firstDown = -1L;
                final String emoji = firstArmed;
                final boolean active = emoji != null;
                if (active && QuickReaction.reacts(partOf(firstHit), true) && QuickReaction.reacts(partOf(downHit), true))
                {
                    react(row, emoji);
                }
                return QuickReaction.waits(partOf(downHit), active) ? cancelOf(event) : event;
            }
            firstDown = downTime;
            firstX = downX;
            firstY = downY;
            firstHit = downHit;
            firstArmed = armed();
            final long window = ViewConfiguration.getDoubleTapTimeout();
            if (QuickReaction.waits(partOf(downHit), firstArmed != null) && (downHit.view != null)
                && ((now - downTime) < window))
            {
                hold(row, downHit.view, downTime + window - now);
                return cancelOf(event);
            }
            return event;
        }

        /** Clicks {@code part} in {@code delay} ms, unless a second tap comes first. */
        private void hold(final ViewGroup row, final View part, final long delay)
        {
            drop(row);
            final Runnable click = new Runnable()
            {
                @Override
                public void run()
                {
                    if (held == this)
                    {
                        held = null;
                    }
                    if (part.isAttachedToWindow() && part.isShown())
                    {
                        part.performClick();
                    }
                }
            };
            held = click;
            row.postDelayed(click, Math.max(0L, delay));
        }

        /** The tap held acts now. */
        private void release(final ViewGroup row)
        {
            final Runnable click = held;
            if (click != null)
            {
                row.removeCallbacks(click);
                click.run();
            }
        }

        /** The tap held never acts. */
        private void drop(final ViewGroup row)
        {
            final Runnable click = held;
            held = null;
            if (click != null)
            {
                row.removeCallbacks(click);
            }
        }

        /** The row leaves the screen or shows another message: nothing held acts, nothing counts. */
        void forget(final ViewGroup row)
        {
            drop(row);
            firstDown = -1L;
            second = false;
            tap = false;
        }

        /** The double tap, or the screen reader's action: the reaction toggled; the feedback when ours changes. */
        void react(final View row, final String emoji)
        {
            final String before = reactions();
            if (QuickReaction.changes(before, emoji))
            {
                feedback(row, key, before, emoji);
            }
            toggle.accept(emoji);
        }
    }

    @Nullable
    private static QuickReaction.Part partOf(@Nullable final Hit hit)
    {
        return (hit == null) ? null : hit.part;
    }

    private static float square(final float value)
    {
        return value * value;
    }

    private static MotionEvent cancelOf(final MotionEvent event)
    {
        final MotionEvent cancel = MotionEvent.obtain(event);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        return cancel;
    }

    // ---- the feedback (section 3) ----

    /**
     * Ours changes: a light tick on the row, the chip of ours before it fades when it goes with it, and the chip that
     * holds ours after it comes in once the row is drawn again with it (arrive).
     */
    private static void feedback(final View row, @Nullable final String key, @Nullable final String before,
                                 final String emoji)
    {
        row.performHapticFeedback(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ? HapticFeedbackConstants.CONFIRM
                                                                                 : HapticFeedbackConstants.KEYBOARD_TAP);
        final String ownBefore = HelperMessageReaction.actorEmoji(before, HelperMessageReaction.OWN_MARKER);
        final String after = HelperMessageReaction.toggledOwn(before, emoji);
        final String ownAfter = HelperMessageReaction.actorEmoji(after, HelperMessageReaction.OWN_MARKER);
        if ((ownBefore != null) && (HelperMessageReaction.countOf(after, ownBefore) == 0))
        {
            final View going = chipOf(row, ownBefore);
            if (going != null)
            {
                going.animate().cancel();
                going.animate().alpha(0f).setDuration(AirUi.duration(row.getContext(), R.integer.kq_dur_tap)).start();
            }
        }
        if ((key != null) && (ownAfter != null))
        {
            synchronized (ARRIVALS)
            {
                ARRIVALS.remove(key);
                ARRIVALS.put(key, new Arrival(ownAfter, SystemClock.uptimeMillis()));
                while (ARRIVALS.size() > ARRIVALS_KEPT)
                {
                    ARRIVALS.remove(ARRIVALS.keySet().iterator().next());
                }
            }
        }
    }

    private static final class Arrival
    {
        final String emoji;
        final long at;

        Arrival(final String emoji, final long at)
        {
            this.emoji = emoji;
            this.at = at;
        }
    }

    /** The row of {@code key} is drawn: the chip that holds ours after its double tap comes in, once. */
    private static void arrive(final View row, @Nullable final String key)
    {
        if (key == null)
        {
            return;
        }
        final Arrival arrival;
        synchronized (ARRIVALS)
        {
            arrival = ARRIVALS.get(key);
        }
        if ((arrival == null) || ((SystemClock.uptimeMillis() - arrival.at) > ARRIVAL_WAIT_MS))
        {
            return;
        }
        final View chip = chipOf(row, arrival.emoji);
        if (chip == null)
        {
            return;
        }
        synchronized (ARRIVALS)
        {
            ARRIVALS.remove(key);
        }
        comeIn(chip);
    }

    /**
     * In from {@link #ARRIVAL_SCALE} with a fade, in the state time on the out curve; with reduced motion a fade alone,
     * of at most 120 ms. Only the scale and the opacity move.
     */
    static void comeIn(final View chip)
    {
        final Context context = chip.getContext();
        final boolean reduced = AirUi.reducedMotion();
        chip.animate().cancel();
        chip.setAlpha(0f);
        chip.setScaleX(reduced ? 1f : ARRIVAL_SCALE);
        chip.setScaleY(reduced ? 1f : ARRIVAL_SCALE);
        chip.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(AirUi.duration(context, R.integer.kq_dur_state))
            .setInterpolator(AnimationUtils.loadInterpolator(context, R.interpolator.kq_ease_out)).start();
    }

    /** The chip of {@code emoji} under the message of {@code row} (ChatReactionsUiHelper names each), or null. */
    @Nullable
    static View chipOf(final View row, final String emoji)
    {
        final View chips = row.findViewById(R.id.reactions_row);
        if (!(chips instanceof ViewGroup))
        {
            return null;
        }
        final ViewGroup group = (ViewGroup) chips;
        for (int i = 0; i < group.getChildCount(); i++)
        {
            final View chip = group.getChildAt(i);
            if (emoji.equals(chip.getTag(R.id.kq_reaction_chip_emoji)))
            {
                return chip;
            }
        }
        return null;
    }

    // ---- a screen reader (section 2.6) ----

    /**
     * The first action of the message, where a double tap would react: "React with" the reaction, or "Remove reaction"
     * when ours is that one already. The row has no other action of its own.
     */
    static void addAction(final AirBubbleRow row, final AccessibilityNodeInfo info)
    {
        final Taps taps = row.quickTaps();
        final String emoji = (taps == null) ? null : taps.armed();
        if (emoji == null)
        {
            return;
        }
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(R.id.kq_quick_reaction_action,
                                                                     actionLabel(row.getContext(), emoji,
                                                                                 taps.reactions())));
    }

    /** The words of the action. */
    static String actionLabel(final Context context, final String emoji, @Nullable final String reactions)
    {
        final boolean ours = emoji.equals(HelperMessageReaction.actorEmoji(reactions, HelperMessageReaction.OWN_MARKER));
        return context.getString(ours ? R.string.quick_reaction_remove : R.string.quick_reaction_react_with, emoji);
    }

    /** The action, as a double tap: false for any other, or where the message takes none now. */
    static boolean performAction(final AirBubbleRow row, final int action)
    {
        if (action != R.id.kq_quick_reaction_action)
        {
            return false;
        }
        final Taps taps = row.quickTaps();
        final String emoji = (taps == null) ? null : taps.armed();
        if (emoji == null)
        {
            return false;
        }
        taps.react(row, emoji);
        return true;
    }

    // ---- the setting (section 4) ----

    /** What the row of the setting shows at its end: the reaction, or Off. */
    static CharSequence shown(final Context context, @Nullable final String value)
    {
        return (value == null) ? context.getString(R.string.quick_reaction_off) : value;
    }

    /**
     * The choice of the setting over {@code anchor}, its row: the bar of the menu, the reaction a double tap puts
     * ({@code current}, null for Off) marked as ours is there, its button at the end opening the full list, and Off
     * under it. A pick goes to {@code picked} (an emoji or QuickReaction.OFF) and closes it; a tap beside it closes it.
     */
    static void choose(final View anchor, @Nullable final String current, final Consumer<String> picked)
    {
        final Activity activity = AirSheet.activityOf(anchor.getContext());
        if ((activity == null) || activity.isFinishing() || !anchor.isAttachedToWindow())
        {
            return;
        }
        new Choice(activity, anchor, current, picked).show();
    }

    /** The window of the choice: a dim, and on it the bar over a card of Off, at the row's height. */
    private static final class Choice
    {
        private final Activity activity;
        private final View anchor;
        private final Consumer<String> picked;
        private final FrameLayout root;
        private final LinearLayout column;
        private final View bar;
        private final View card;
        private final PopupWindow window;

        Choice(final Activity activity, final View anchor, @Nullable final String current,
               final Consumer<String> picked)
        {
            this.activity = activity;
            this.anchor = anchor;
            this.picked = picked;
            final Resources res = activity.getResources();
            final int target = res.getDimensionPixelSize(R.dimen.kq_size_target_android);
            final int padding = res.getDimensionPixelSize(R.dimen.kq_space_4);
            bar = AirReactionBar.pill(activity, current, this::pick, this::openFullList);
            final LinearLayout.LayoutParams barParams =
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, target + 2 * padding);
            barParams.bottomMargin = res.getDimensionPixelSize(R.dimen.kq_space_8);
            card = offCard(activity, current == null, () -> pick(QuickReaction.OFF));
            root = AirMessagePopup.layers(activity, new ColorDrawable(AirUi.color(activity, R.color.kq_scrim)), bar,
                                          barParams, card, false, res.getDimensionPixelSize(R.dimen.kq_space_16),
                                          activity.getString(R.string.quick_reaction_setting), this::close);
            column = (LinearLayout) root.getChildAt(0);
            column.setVisibility(View.INVISIBLE);
            window = new PopupWindow(root, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                                     true);
            window.setBackgroundDrawable(new ColorDrawable(android.graphics.Color.TRANSPARENT));
            window.setOutsideTouchable(true);
        }

        void show()
        {
            // Placed at each layout of the column: its first, and the full list's, which changes its height.
            column.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                                                     place());
            window.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, 0);
            // Block screenshots covers the choice as the screen under it (task 18, A12b).
            ScreenshotGuard.mark(window);
        }

        /** Over the row where there is room above it, else under it, inside the screen. */
        private void place()
        {
            if (!window.isShowing() || (column.getHeight() == 0) || (root.getHeight() == 0))
            {
                return;
            }
            final int[] at = new int[2];
            anchor.getLocationInWindow(at);
            final int[] origin = new int[2];
            root.getLocationInWindow(origin);
            final int gap = activity.getResources().getDimensionPixelSize(R.dimen.kq_space_8);
            final int top = at[1] - origin[1];
            final int height = column.getHeight();
            int y = top - height - gap;
            if (y < 0)
            {
                y = top + anchor.getHeight() + gap;
            }
            column.setTranslationY(Math.max(0, Math.min(y, root.getHeight() - height)));
            column.setVisibility(View.VISIBLE);
        }

        private void pick(final String emoji)
        {
            close();
            picked.accept(emoji);
        }

        private void openFullList()
        {
            final View list = AirReactionList.make(activity, this::pick);
            if ((list == null) || !window.isShowing())
            {
                return;
            }
            bar.setVisibility(View.GONE);
            card.setVisibility(View.GONE);
            list.setClickable(true);
            column.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                                                               ViewGroup.LayoutParams.WRAP_CONTENT));
            column.setVisibility(View.INVISIBLE);
        }

        private void close()
        {
            if (window.isShowing())
            {
                window.dismiss();
            }
        }
    }

    /** The card under the bar: one row, Off, marked when it is the choice. */
    private static View offCard(final Activity activity, final boolean chosen, final Runnable off)
    {
        final Resources res = activity.getResources();
        final FrameLayout card = new FrameLayout(activity);
        final GradientDrawable ground = new GradientDrawable();
        ground.setColor(AirUi.color(activity, R.color.kq_surface));
        ground.setCornerRadius(res.getDimension(R.dimen.kq_radius_sheet));
        card.setBackground(ground);
        card.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        card.setClipToOutline(true);
        card.setElevation(res.getDimension(R.dimen.air_message_menu_elevation));
        final TextView row = AirScreenKit.text(activity, R.style.TextAppearance_KQ_Body, R.color.kq_ink);
        row.setText(R.string.quick_reaction_off);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundResource(R.drawable.air_bg_row);
        final int side = res.getDimensionPixelSize(R.dimen.kq_spacing_row_inline);
        final int vertical = res.getDimensionPixelSize(R.dimen.kq_spacing_row_block);
        row.setPaddingRelative(side, vertical, side, vertical);
        row.setMinimumHeight(res.getDimensionPixelSize(R.dimen.kq_size_menu_row));
        row.setMinimumWidth(res.getDimensionPixelSize(R.dimen.kq_size_menu_row) * 4);
        row.setClickable(true);
        row.setFocusable(true);
        row.setSelected(chosen);
        AirUi.markAsToggle(row);
        row.setOnClickListener(v -> off.run());
        card.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                                                       ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }
}
