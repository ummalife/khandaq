package com.zoffcc.applications.trifa;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.Interpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.IntegerRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.view.ViewCompat;
import androidx.core.widget.ImageViewCompat;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.List;

import static com.zoffcc.applications.trifa.NoNetworkNotice.Phase.BACK_ONLINE;
import static com.zoffcc.applications.trifa.NoNetworkNotice.Phase.CONNECTING;
import static com.zoffcc.applications.trifa.NoNetworkNotice.Phase.HIDDEN;
import static com.zoffcc.applications.trifa.NoNetworkNotice.Phase.NO_NETWORK;

/**
 * KHANDAQ (0.2.57, SPEC-network part 2): the "no network" band under the header of the chat list and of a chat,
 * as AirNetworkBand on the desktop. One {@link NoNetworkNotice} decides for the whole app: the system's network
 * comes from NetworkConnectivityMonitor, our node from the self connection callback, and every band attached to
 * a window draws the same phase.
 * <ul>
 * <li>No network: the no-network icon, "No network" and what the messages do. Connecting: the clock and
 * "Connecting". Back online: the check in the live colour and "Back online". Once the network is back the title
 * says it all, as on the desktop.</li>
 * <li>It is a row of the screen, so it pushes what is under it down and never covers the message field. It opens
 * in the layout time with its words coming down from under the header and closes in the state time; with reduced
 * motion it is there or gone at once and its words fade, 120 ms at most.</li>
 * <li>No sound and no vibration. TalkBack hears the title once, when the band comes: the title says it, once the
 * band is open (docs/SPOKEN.md section 4).</li>
 * <li>Task 56 (level 4, design/DESIGN.md "Colours of the whole app"): on a person's bars it is a bar
 * ({@link #barsOnBand}), as the header next to it.</li>
 * </ul>
 */
public final class AirNoNetworkBand extends ViewGroup
{
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The notice, the phase and the bands are touched on the main thread only. */
    private static final NoNetworkNotice NOTICE = new NoNetworkNotice();
    private static final List<AirNoNetworkBand> BANDS = new ArrayList<>();
    private static final Runnable STEP = AirNoNetworkBand::step;
    private static NoNetworkNotice.Phase phase = HIDDEN;
    private static long phaseSince = SystemClock.elapsedRealtime();

    private final Interpolator easeOut;
    private final Paint rule = new Paint();
    private final int hairline;
    @Nullable
    private View content = null;
    @Nullable
    private ImageView icon = null;
    @Nullable
    private TextView title = null;
    @Nullable
    private TextView note = null;
    /** Not private: the motion's listener ends it without a synthetic accessor. */
    @Nullable
    ValueAnimator motion = null;
    /** The words the band shows, or HIDDEN before it showed any. */
    private NoNetworkNotice.Phase words = HIDDEN;
    /** The motion: the height it starts from, whether the height goes to nothing, and how far it is. */
    private int fromHeight = 0;
    private boolean toNothing = false;
    private float travelled = 1f;
    /** True while the band goes away: it is gone once the motion ends. */
    private boolean leaving = false;
    private int contentHeight = 0;
    /** The band of Saved Messages (setSavedNotes): its notes need no network. */
    private boolean savedNotes = false;
    /** KHANDAQ (accessibility A): the title says the band once it came, as it stands open; the rest is not said. */
    @Nullable
    private SpokenOnce titleSpoken = null;
    /** Whether the band came and its title is to be said as the band stands open (settle). */
    private boolean sayTitle = false;

    public AirNoNetworkBand(@NonNull final Context context)
    {
        this(context, null);
    }

    public AirNoNetworkBand(@NonNull final Context context, @Nullable final AttributeSet attrs)
    {
        super(context, attrs);
        easeOut = AnimationUtils.loadInterpolator(context, R.interpolator.kq_ease_out);
        hairline = getResources().getDimensionPixelSize(R.dimen.kq_stroke_hairline);
        rule.setColor(AirUi.color(context, R.color.kq_line));
    }

    // ---- the one notice of the app ----

    /** NetworkConnectivityMonitor, on any thread: whether the system has a usable network now. */
    static void networkChanged(final boolean usable)
    {
        MAIN.post(() -> {
            final long now = SystemClock.elapsedRealtime();
            NOTICE.node(nodeOnline(), now);
            publish(NOTICE.network(usable, now), now);
        });
    }

    /** The self connection callback, on the Tox thread: our node went online or offline. */
    static void nodeChanged()
    {
        MAIN.post(STEP);
    }

    private static void step()
    {
        final long now = SystemClock.elapsedRealtime();
        publish(NOTICE.node(nodeOnline(), now), now);
    }

    private static boolean nodeOnline()
    {
        return TrifaToxService.is_tox_started
               && (TRIFAGlobals.global_self_connection_status != ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value);
    }

    private static void publish(final NoNetworkNotice.Phase next, final long now)
    {
        MAIN.removeCallbacks(STEP);
        final long at = NOTICE.nextAt();
        if (at >= 0)
        {
            MAIN.postDelayed(STEP, Math.max(0L, at - now));
        }
        if (next == phase)
        {
            return;
        }
        // For the support log: when the phone lost its network and how long it took to get online again.
        NetworkDiagnosticsLog.log("no_network_band", phase + " -> " + next + " after " + (now - phaseSince) + " ms");
        final NoNetworkNotice.Phase before = phase;
        phase = next;
        phaseSince = now;
        for (final AirNoNetworkBand band : new ArrayList<>(BANDS))
        {
            band.present(before, next, true);
        }
    }

    // ---- the band on a screen ----

    @Override
    protected void onFinishInflate()
    {
        super.onFinishInflate();
        content = findViewById(R.id.air_no_network_content);
        icon = findViewById(R.id.air_no_network_icon);
        title = findViewById(R.id.air_no_network_title);
        note = findViewById(R.id.air_no_network_note);
        if (title != null)
        {
            titleSpoken = new SpokenOnce(title);
        }
        if (content != null)
        {
            // TalkBack reads the band as one: the title, then what the messages do.
            ViewCompat.setScreenReaderFocusable(content, true);
        }
        barsOnBand(getContext(), this, rule, title, note);
    }

    /**
     * Task 56 (level 4): on a person's bars the band is a bar: its ground bar, the hairline under it bar-line and its
     * words bar-ink-2, the title strong in bar-ink (stripWords) and the glyph by its phase (glyphColour). Without bars
     * each stays as the layout and the tokens drew it.
     */
    static void barsOnBand(@NonNull final Context context, @NonNull final View band, @NonNull final Paint rule,
                           @Nullable final TextView title, @Nullable final TextView note)
    {
        final int[] bars = KqPalette.barsOf(context);
        if (bars == null)
        {
            return;
        }
        AirBars.ground(band, context, AirBars.BAR);
        rule.setColor(bars[KqDerive.barIndex(AirBars.LINE)]);
        AirBars.text(title, context, AirBars.INK_2);
        AirBars.text(note, context, AirBars.INK_2);
    }

    @Override
    protected void onAttachedToWindow()
    {
        super.onAttachedToWindow();
        if (isInEditMode())
        {
            return;
        }
        if (!BANDS.contains(this))
        {
            BANDS.add(this);
        }
        // A screen that opens while the band is up shows it at once, with no word to TalkBack.
        present(HIDDEN, phase, false);
    }

    @Override
    protected void onDetachedFromWindow()
    {
        BANDS.remove(this);
        stopMotion();
        // A title not said by now is not said later, with another change of the band.
        sayTitle = false;
        super.onDetachedFromWindow();
    }

    private void present(final NoNetworkNotice.Phase before, final NoNetworkNotice.Phase next, final boolean event)
    {
        if ((content == null) || (icon == null) || (title == null) || (note == null))
        {
            return;
        }
        final boolean moving = event && personSeesIt();
        if (next == HIDDEN)
        {
            sayTitle = false;
            if (titleSpoken != null)
            {
                titleSpoken.end();
            }
            if ((getVisibility() == VISIBLE) && !leaving)
            {
                move(true, false, moving);
            }
            return;
        }
        final boolean coming = (getVisibility() != VISIBLE) || leaving;
        final boolean newWords = next != words;
        bind(next);
        // The title once, as the band comes; the rest is there for whoever moves to it. Said by the title as the band
        // stands open (settle): while it opens, the words are still coming into sight.
        sayTitle = sayTitle || (event && (before == HIDDEN) && coming);
        if (coming || newWords)
        {
            setVisibility(VISIBLE);
            move(false, coming, moving);
        }
    }

    private void bind(final NoNetworkNotice.Phase next)
    {
        final int image;
        final int text = titleOf(next);
        if (next == CONNECTING)
        {
            image = R.drawable.kq_ic_clock;
        }
        else if (next == BACK_ONLINE)
        {
            image = R.drawable.kq_ic_check;
        }
        else
        {
            image = R.drawable.kq_ic_wifi_off;
        }
        icon.setImageResource(image);
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(glyphColour(getContext(), next)));
        // KHANDAQ (redesign v2, C02): the kit's .netstrip: the title strong in ink, and while there is no network what
        // the messages do after it in ink-2, on the same lines; after that the title says it all.
        title.setText(stripWords(getContext(), text, (next == NO_NETWORK) ? noteOf(savedNotes) : 0));
        note.setVisibility(GONE);
        words = next;
    }

    /**
     * KHANDAQ (QA 20.12.2026): the band of Saved Messages ({@code saved}), set by its screen (AirChatPanel). Nothing
     * there waits for the network, so with no network its words say the notes stay on this device (noteOf); the words
     * in sight change at once.
     */
    void setSavedNotes(final boolean saved)
    {
        if (savedNotes == saved)
        {
            return;
        }
        savedNotes = saved;
        if ((words != HIDDEN) && (icon != null) && (title != null) && (note != null))
        {
            bind(words);
        }
    }

    /** What follows "No network": what the messages do, or in Saved Messages that the notes need no network. */
    @StringRes
    static int noteOf(final boolean saved)
    {
        return saved ? R.string.air_no_network_note_saved : R.string.air_no_network_note;
    }

    /**
     * The glyph's colour in a phase: the check of Back online in the live colour, the clock and the no-network icon in
     * ink-2; on a person's bars bar-live and bar-ink-2, so that the check stays in sight on a green bar.
     */
    @ColorInt
    static int glyphColour(@NonNull final Context context, final NoNetworkNotice.Phase phase)
    {
        return (phase == BACK_ONLINE) ? AirBars.colour(context, AirBars.LIVE, R.color.kq_live)
                                      : AirBars.colour(context, AirBars.INK_2, R.color.kq_ink_2);
    }

    /** The title of a phase: Connecting, Back online, else No network. */
    @StringRes
    static int titleOf(final NoNetworkNotice.Phase phase)
    {
        if (phase == CONNECTING)
        {
            return R.string.air_network_title_connecting;
        }
        return (phase == BACK_ONLINE) ? R.string.air_no_network_back : R.string.air_network_title_offline;
    }

    /**
     * The title strong in ink (on a person's bars bar-ink), then {@code note} (0 for none) in the text's own ink-2, one
     * space apart.
     */
    static CharSequence stripWords(final Context context, @StringRes final int title, @StringRes final int note)
    {
        final SpannableStringBuilder words = new SpannableStringBuilder(context.getString(title));
        final int end = words.length();
        words.setSpan(new StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        words.setSpan(new ForegroundColorSpan(AirBars.colour(context, AirBars.INK, R.color.kq_ink)), 0, end,
                      Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (note != 0)
        {
            words.append(' ').append(context.getString(note));
        }
        return words;
    }

    /** Whether a motion would be seen: the band's screen is in front and laid out. */
    private boolean personSeesIt()
    {
        if (!isAttachedToWindow() || (getWindowVisibility() != VISIBLE) || !(getParent() instanceof View))
        {
            return false;
        }
        final View parent = (View) getParent();
        return parent.isShown() && (parent.getWidth() > 0);
    }

    /**
     * Opens the band, gives it new words, or ({@code leave}) takes it away: the height travels in the layout time
     * for a band that comes and in the state time otherwise, and new words fade in. With reduced motion nothing
     * travels: only the words fade, 120 ms at most (AirUi.duration), and a band that leaves goes once they did.
     */
    private void move(final boolean leave, final boolean coming, final boolean moving)
    {
        stopMotion();
        leaving = leave;
        if (!moving)
        {
            settle();
            return;
        }
        final boolean reduced = AirUi.reducedMotion();
        final float alphaFrom;
        final float alphaTo;
        if (leave)
        {
            alphaFrom = content.getAlpha();
            alphaTo = reduced ? 0f : alphaFrom;
        }
        else
        {
            alphaFrom = (reduced || !coming) ? 0f : content.getAlpha();
            alphaTo = 1f;
        }
        fromHeight = (getVisibility() == VISIBLE) ? getHeight() : 0;
        toNothing = leave && !reduced;
        travelled = reduced ? 1f : 0f;
        content.setAlpha(alphaFrom);
        requestLayout();

        @IntegerRes final int duration = (coming && !leave) ? R.integer.kq_dur_layout : R.integer.kq_dur_state;
        final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(AirUi.duration(getContext(), duration));
        animator.setInterpolator(easeOut);
        animator.addUpdateListener(animation -> {
            final float t = (float) animation.getAnimatedValue();
            if (!reduced)
            {
                travelled = t;
                requestLayout();
            }
            content.setAlpha(alphaFrom + (alphaTo - alphaFrom) * t);
        });
        animator.addListener(new AnimatorListenerAdapter()
        {
            private boolean cancelled = false;

            @Override
            public void onAnimationCancel(final Animator animation)
            {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(final Animator animation)
            {
                if (cancelled)
                {
                    return;
                }
                motion = null;
                settle();
            }
        });
        motion = animator;
        animator.start();
    }

    /** The end of a motion, or a change no one sees: the band at its height, or gone. */
    void settle()
    {
        fromHeight = 0;
        toNothing = false;
        travelled = 1f;
        if (content != null)
        {
            content.setAlpha(1f);
        }
        if (leaving)
        {
            leaving = false;
            setVisibility(GONE);
        }
        else if (sayTitle && (titleSpoken != null))
        {
            sayTitle = false;
            titleSpoken.say(getContext().getString(titleOf(words)));
        }
        requestLayout();
    }

    private void stopMotion()
    {
        final ValueAnimator running = motion;
        motion = null;
        if (running != null)
        {
            running.cancel();
        }
    }

    // ---- measure, layout and the rule under the band ----

    @Override
    protected void onMeasure(final int widthMeasureSpec, final int heightMeasureSpec)
    {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        if (content == null)
        {
            setMeasuredDimension(width, 0);
            return;
        }
        content.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        contentHeight = content.getMeasuredHeight();
        final int full = contentHeight + hairline;
        final int target = toNothing ? 0 : full;
        setMeasuredDimension(width, Math.round(fromHeight + (target - fromHeight) * travelled));
    }

    @Override
    protected void onLayout(final boolean changed, final int left, final int top, final int right, final int bottom)
    {
        if (content == null)
        {
            return;
        }
        // The words stand on the rule: as the band opens they come down from under the header.
        final int contentTop = (bottom - top) - hairline - contentHeight;
        content.layout(0, contentTop, right - left, contentTop + contentHeight);
    }

    @Override
    protected void dispatchDraw(@NonNull final Canvas canvas)
    {
        super.dispatchDraw(canvas);
        canvas.drawRect(0f, getHeight() - hairline, getWidth(), getHeight(), rule);
    }

    @Override
    public boolean shouldDelayChildPressedState()
    {
        return false;
    }
}
