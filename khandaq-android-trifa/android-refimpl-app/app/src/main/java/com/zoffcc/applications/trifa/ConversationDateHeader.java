package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

/**
 * KHANDAQ (inbox #178, 21.12.2026; design/DESIGN.md, "Days, the unread mark, service lines"): the day that floats over
 * the top of the log while the person moves it: the day of the topmost message shown, in the words of the day marks,
 * on the service plate. It fades in as the log starts to move under the person's finger and fades out a moment after
 * the log stops, as iOS's floating day (ChatPrivateController.showFloatingDateMomentarily); it used to slide in from
 * the top and away 400 ms after the stop. A jump, a new message or opening the chat move the log without it. It stands
 * in the log's own frame, under the pinned message, so it never covers the header with its search, the bar of the
 * messages picked or the field.
 */
public class ConversationDateHeader extends HeaderViewHolder
{
    /** How long the plate stays after the log stops, as iOS's timer. */
    static final long STAYS_MS = 1200L;

    private final TextView tv;
    /** The fade in and the fade out: the tokens tap and layout, capped with reduced motion. */
    private final long inMs;
    private final long outMs;
    private final Runnable fadeOut = this::fadeOut;
    /** Between the person's first move of the log and its stop. */
    private boolean moving = false;

    public ConversationDateHeader(Context context, TextView tv2)
    {
        this(tv2, AirUi.duration(context, R.integer.kq_dur_tap), AirUi.duration(context, R.integer.kq_dur_layout));
    }

    /** With the two durations given (ConversationDateHeaderTest, whose JVM has no app resources). */
    ConversationDateHeader(final TextView tv2, final long inMs, final long outMs)
    {
        super(tv2);
        this.tv = tv2;
        this.inMs = inMs;
        this.outMs = outMs;
    }

    /** The log moves under the person's finger, or goes on after a fling: the plate comes, or stays. */
    public void show()
    {
        moving = true;
        tv.removeCallbacks(fadeOut);
        appear();
    }

    /** The log stopped: the plate fades out after {@link #STAYS_MS}, unless the log moves again before. */
    public void hide()
    {
        moving = false;
        tv.removeCallbacks(fadeOut);
        tv.postDelayed(fadeOut, STAYS_MS);
    }

    /**
     * The day of the topmost message shown now, as the log scrolls. While the person moves the log, a plate that had
     * no day yet when the move began comes with its first one; a log with no message to read a day from (emptied while
     * the chat stood open) takes the plate away and leaves it no old day for the next move.
     */
    public void setDay(final CharSequence day)
    {
        if (!shows(day))
        {
            tv.removeCallbacks(fadeOut);
            tv.animate().cancel();
            tv.setText("");
            tv.setVisibility(View.INVISIBLE);
            return;
        }
        if (!TextUtils.equals(tv.getText(), day))
        {
            tv.setText(day);
            if (tv.isInLayout())
            {
                // KHANDAQ (inbox #243, 24.12.2026): a day the log gives from inside the window's layout pass (its
                // onScrolled(0, 0) once a layout changed the rows it shows: the chat opening, the Community's card
                // coming) left the plate the size of its words before, as its row is laid out after the log in that
                // pass: an empty plate stayed a pill of its paddings alone, its day cut away, for as long as the day
                // was the same. It is measured for its day once that pass is over.
                tv.post(tv::requestLayout);
            }
        }
        if (moving && tv.getVisibility() != View.VISIBLE)
        {
            appear();
        }
    }

    private void appear()
    {
        if (!shows(tv.getText()))
        {
            return;
        }
        tv.animate().cancel();
        if (tv.getVisibility() != View.VISIBLE)
        {
            tv.setAlpha(0f);
            tv.setVisibility(View.VISIBLE);
        }
        tv.animate().alpha(1f).setDuration(inMs).start();
    }

    private void fadeOut()
    {
        if (tv.getVisibility() != View.VISIBLE)
        {
            return;
        }
        tv.animate().cancel();
        // A cancel by show() skips the end action, so a plate that comes back stays.
        tv.animate().alpha(0f).setDuration(outMs).withEndAction(() -> tv.setVisibility(View.INVISIBLE)).start();
    }

    /**
     * Whether there is a day to show: a chat without messages has none (an empty plate floated over it while dragged),
     * and a row the adapter could not read gives a blank.
     */
    static boolean shows(final CharSequence text)
    {
        return text != null && TextUtils.getTrimmedLength(text) > 0;
    }
}
