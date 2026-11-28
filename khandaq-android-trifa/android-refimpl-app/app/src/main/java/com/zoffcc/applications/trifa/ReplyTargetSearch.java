package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (inbox #46, under a search): a tap on a reply's quote while the chat's search is open. The search keeps the
 * messages that have its words: the reply on screen has them, the message it quotes mostly not, and the tap said "The
 * quoted message is not in this chat" of a message that is. As on iOS, the chat closes its search as the user closes
 * it and looks for the message in the whole log; it says so only when the whole log does not hold it either.
 * <p>
 * The whole log comes by a load, on the main thread or off it, and the list lays it out after that: the quote waits
 * here until a load without the search is in the list, and the tap is made again once the list stands. A tap meanwhile
 * waits instead of it (the last tap counts), and a chat that is left forgets it. Main thread only.
 */
final class ReplyTargetSearch
{
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The quote that waits for the whole log, the last tap's; null while none waits. */
    @Nullable
    private MessageReplyHelper.ReplyMeta waiting = null;
    /** A load without the search came for it: the tap is made again at the main thread's next turn. */
    private boolean logIn = false;

    /**
     * True while a quote waits for the whole log: the quote of this tap waits instead of it, and the tap goes no
     * further. False while none waits.
     */
    boolean waitInstead(@Nullable final MessageReplyHelper.ReplyMeta meta)
    {
        if ((waiting == null) || (meta == null))
        {
            return false;
        }
        waiting = meta;
        return true;
    }

    /** The search left the quoted message out and is closed now: the quote waits for the whole log. */
    void waitForLog(final MessageReplyHelper.ReplyMeta meta)
    {
        waiting = meta;
        logIn = false;
    }

    /** True while a quote waits and no load without the search has come for it. */
    boolean needsLoad()
    {
        return (waiting != null) && !logIn;
    }

    /**
     * A load is in the list; {@code searching} while it is still a search's. Once the whole log is in, {@code tap}
     * gets the quote at the main thread's next turn: a list on screen lays out its change before that (the frame's
     * layout comes before what is posted after the change).
     */
    void loaded(final boolean searching, final ChatBubbleUiHelper.ReplyQuoteClickListener tap)
    {
        if ((waiting == null) || logIn || searching)
        {
            return;
        }
        logIn = true;
        MAIN.post(() -> {
            final MessageReplyHelper.ReplyMeta meta = waiting;
            waiting = null;
            logIn = false;
            if (meta != null)
            {
                tap.onReplyQuoteClicked(meta);
            }
        });
    }

    /** The chat is left: no quote waits any more, and none is looked for. */
    void cancel()
    {
        waiting = null;
        logIn = false;
    }
}
