package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Context;
import android.os.Bundle;
import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import androidx.annotation.Nullable;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-forward-multi.md section 6): what a share to several chats keeps while its screen is
 * made anew (a change of the system's look, a palette of the profile): the mark of the send it started and the words
 * of the sheet Forward over it. So the screen made anew lists the chats again only for a share not sent yet, sends
 * nothing twice, shows that sheet again, and closes once it is closed. A send read off the main thread lands on the
 * share screen made last, while it stands. Main thread, all of it.
 */
final class ShareTold
{
    static final String STATE_SENT = "kq_share_sent";
    static final String STATE_TOLD = "kq_share_told";

    /** What the share screen does for it. */
    interface Screen
    {
        /** Lists the chats for its share, not sent yet (ShareActivity.handleShare of its intent). */
        void list();

        /** The sheet Forward with {@code words} over it again, {@code closed} run once it is gone. */
        void tell(String words, Runnable closed);

        /** Closes it, unless a newer share opened its own list (ShareActivity.finishUnlessNewerShare). */
        void close();
    }

    /** A send read, as it goes from {@code where}: the words of the sheet that stands then, null for none. */
    interface Send
    {
        @Nullable
        String send(Context where, @Nullable Runnable done);
    }

    /** The share screen made last, until it is destroyed. */
    @Nullable
    private static WeakReference<ShareTold> standing = null;
    /** The marks of the sends still read off the main thread (their topics, their files copied) in this process. */
    private static final Set<String> reading = new HashSet<>();

    private final Activity screen;
    private final Screen does;
    /** The mark of the send this screen started and that was not told yet; null for none. */
    @Nullable
    private String sent = null;
    /** The words of the sheet that stands for that send; null for none. */
    @Nullable
    private String words = null;

    ShareTold(final Activity screen, final Screen does)
    {
        this.screen = screen;
        this.does = does;
    }

    /**
     * From onCreate: this screen stands now. Made anew after its Send, it shows the sheet of that send again, waits for
     * the send still read, or closes when that went with the process; else it lists the chats.
     */
    void takeUp(@Nullable final Bundle saved)
    {
        standing = new WeakReference<>(this);
        final String mark = (saved == null) ? null : saved.getString(STATE_SENT);
        if (mark == null)
        {
            does.list();
            return;
        }
        sent = mark;
        words = saved.getString(STATE_TOLD);
        if (words != null)
        {
            does.tell(words, () -> toldThen(mark));
        }
        else if (!reading.contains(mark))
        {
            // Its reading went with the process before it landed: nothing comes of it any more.
            toldThen(mark);
        }
    }

    /** From onSaveInstanceState. */
    void save(final Bundle out)
    {
        if (sent == null)
        {
            return;
        }
        out.putString(STATE_SENT, sent);
        if (words != null)
        {
            out.putString(STATE_TOLD, words);
        }
    }

    /** From onDestroy: the share screen made last is no longer this one; one made after it stays. */
    void gone()
    {
        if ((standing != null) && (standing.get() == this))
        {
            standing = null;
        }
    }

    /** Send pressed: the mark of the send, read off the main thread from now on until it lands ({@link #landed}). */
    String reads()
    {
        final String mark = UUID.randomUUID().toString();
        reading.add(mark);
        sent = mark;
        words = null;
        return mark;
    }

    /**
     * The send {@code mark}, read, goes ({@code send}; null for nothing to send) from the share screen that stands, and
     * that screen closes once it is told; with none standing, from {@code app}, told by a toast.
     */
    static void landed(final String mark, final Context app, @Nullable final Send send)
    {
        reading.remove(mark);
        final ShareTold told = standingNow();
        if (told == null)
        {
            if (send != null)
            {
                send.send(app, null);
            }
            return;
        }
        if (send == null)
        {
            told.toldThen(mark);
            return;
        }
        final String said = send.send(told.screen, () -> told.toldThen(mark));
        if ((said != null) && mark.equals(told.sent))
        {
            told.words = said;
        }
    }

    @Nullable
    private static ShareTold standingNow()
    {
        final ShareTold told = (standing == null) ? null : standing.get();
        return ((told == null) || told.screen.isFinishing() || told.screen.isDestroyed()) ? null : told;
    }

    /** What came of the send {@code mark} was told, its sheet gone or none: the screen closes, unless it waits. */
    private void toldThen(final String mark)
    {
        if (screen.isChangingConfigurations())
        {
            // The sheet went with this screen, made anew: the new one shows it again (takeUp).
            return;
        }
        if (mark.equals(sent))
        {
            sent = null;
            words = null;
        }
        if ((sent != null) && reading.contains(sent))
        {
            // A newer send of this screen is still read.
            return;
        }
        does.close();
    }
}
