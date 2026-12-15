package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (MSG-13, inbox #114, docs/CHAT-SEARCH.md sections 3 and 4): the search of an open conversation, of a person,
 * Saved Messages or a group. The log stays whole: the message the search stands at is brought to the middle and glows
 * (the host, as a tap on a quote brings one up), and the rows on show highlight the places of the query. The messages
 * are looked through off the main thread, {@link #DELAY_MS} after the last change of the query, a newer query or the
 * search closing cancelling the one before; the words of each are kept until it changes. The bar that takes the place
 * of the field of the message steps through the messages found: up to an older one, down to a newer one, with "%1 of
 * %2" counted from the newest, or Nothing found at once.
 */
final class ChatSearchSession<M>
{
    /** The pause after the last change of the query before the messages are looked through. */
    static final long DELAY_MS = 250L;

    private static final ExecutorService MATCHER = Executors.newSingleThreadExecutor(run -> {
        final Thread thread = new Thread(run, "kq-chat-search");
        thread.setDaemon(true);
        return thread;
    });

    /** What the search asks of its conversation. Main thread, but for {@link #wordsOf}. */
    interface Host<M>
    {
        /** The messages its log holds, the oldest first: the whole conversation (it is not cut into pages). */
        List<M> messages();

        long idOf(M message);

        /** What its words are made of (its text, its file): its words are made again once it differs. */
        String sourceOf(M message);

        /** The words a message is found by (ChatSearchWords); null for one never found. Off the main thread. */
        @Nullable
        String wordsOf(M message);

        /** Brings the row that shows the message to the middle of the log, and it glows. */
        void bringUp(long id);

        /** The query the rows on show highlight, null for none: the rows are drawn again. */
        void highlight(@Nullable String query);
    }

    /** The bar of the steps, where the field of the message stands while the search is open. */
    static final class Bar
    {
        final View root;
        final TextView counter;
        final ImageButton older;
        final ImageButton newer;
        /** "%1$d of %2$d" and Nothing found, in the app's language (chat_search_counter_format, global_search_no_results). */
        final String counterFormat;
        final String nothing;

        Bar(final View root, final TextView counter, final ImageButton older, final ImageButton newer,
            final String counterFormat, final String nothing)
        {
            this.root = root;
            this.counter = counter;
            this.older = older;
            this.newer = newer;
            this.counterFormat = counterFormat;
            this.nothing = nothing;
        }

        /** The bar in {@code root} (chat_search_steps), null when the layout has none. */
        @Nullable
        static Bar in(@Nullable final View root)
        {
            final View bar = (root == null) ? null : root.findViewById(R.id.chat_search_steps);
            if (bar == null)
            {
                return null;
            }
            final Context context = bar.getContext();
            return new Bar(bar, bar.findViewById(R.id.chat_search_counter), bar.findViewById(R.id.chat_search_older),
                           bar.findViewById(R.id.chat_search_newer),
                           context.getString(R.string.chat_search_counter_format),
                           context.getString(R.string.global_search_no_results));
        }

        void show(final ChatSearch.Steps steps)
        {
            counter.setText(counterText(counterFormat, nothing, steps));
            enable(older, steps.canGoOlder());
            enable(newer, steps.canGoNewer());
        }

        private static void enable(final ImageButton button, final boolean on)
        {
            button.setEnabled(on);
            button.setAlpha(on ? 1f : 0.38f);
        }
    }

    /** The words of a message folded, and what they were made of. */
    private static final class Kept
    {
        final String source;
        @Nullable
        final String folded;

        Kept(final String source, @Nullable final String folded)
        {
            this.source = source;
            this.folded = folded;
        }
    }

    private final Host<M> host;
    private final Handler main;
    private final Executor matcher;
    @Nullable
    private final Bar bar;
    /** The words of each message folded, by its id: read and written on the matcher only. */
    private final Map<Long, Kept> kept = new HashMap<>();
    private int keptLook = Integer.MIN_VALUE;

    private boolean open = false;
    @Nullable
    private CharSequence typed = null;
    /** Each query asked, and the search closing, counts up: an answer to an older one is dropped. */
    private volatile int asked = 0;
    @Nullable
    private Runnable waiting = null;
    /** The query the messages found were found by; null while none is. */
    @Nullable
    private String query = null;
    /** The ids of the messages found, the newest first. */
    private long[] found = new long[0];
    private ChatSearch.Steps steps = ChatSearch.Steps.NONE;

    ChatSearchSession(final Host<M> host, final Handler main, @Nullable final Bar bar)
    {
        this(host, main, MATCHER, bar);
    }

    ChatSearchSession(final Host<M> host, final Handler main, final Executor matcher, @Nullable final Bar bar)
    {
        this.host = host;
        this.main = main;
        this.matcher = matcher;
        this.bar = bar;
        if (bar != null)
        {
            bar.older.setOnClickListener(v -> older());
            bar.newer.setOnClickListener(v -> newer());
        }
    }

    /** The search opens: its bar stands where the field of the message was, and says nothing yet. */
    void open()
    {
        open = true;
        typed = null;
        forget();
        if (bar != null)
        {
            bar.root.setVisibility(View.VISIBLE);
        }
        showSteps();
    }

    boolean isOpen()
    {
        return open;
    }

    /** The query typed now: looked for {@link #DELAY_MS} after its last change; one that looks for nothing at once. */
    void ask(@Nullable final CharSequence typedNow)
    {
        if (!open)
        {
            return;
        }
        typed = typedNow;
        final int asking = ++asked;
        cancelWaiting();
        if (ChatSearch.query(typedNow) == null)
        {
            forget();
            showSteps();
            return;
        }
        waiting = () -> {
            waiting = null;
            lookThrough(asking, typedNow);
        };
        main.postDelayed(waiting, DELAY_MS);
    }

    /** The log changed (a message came, went or changed): the query is looked for again, as after a change of it. */
    void logChanged()
    {
        if (open && (ChatSearch.query(typed) != null) && (waiting == null))
        {
            ask(typed);
        }
    }

    /** Up: an older message found; the steps stand still at the oldest. */
    void older()
    {
        step(steps.older());
    }

    /** Down: a newer message found; the steps stand still at the newest. */
    void newer()
    {
        step(steps.newer());
    }

    /** The search closes: nothing waits any more, nothing is highlighted, the bar goes. */
    void close()
    {
        open = false;
        typed = null;
        asked++;
        cancelWaiting();
        forget();
        if (bar != null)
        {
            bar.root.setVisibility(View.GONE);
        }
    }

    /** The query the rows highlight: the one the messages found were found by; null while there is none. */
    @Nullable
    String highlighted()
    {
        return query;
    }

    ChatSearch.Steps steps()
    {
        return steps;
    }

    /** The id of the message the steps stand at; -1 for none. */
    long current()
    {
        return (steps.current >= 0) ? found[steps.current] : -1L;
    }

    /**
     * "3 of 12", counted from the newest message found, by {@code counterFormat} ("%1$d of %2$d" in the app's language,
     * its digits as Context.getString writes them); {@code nothing} when none is; nothing for a query that looks for
     * nothing.
     */
    static String counterText(final String counterFormat, final String nothing, final ChatSearch.Steps steps)
    {
        if (!steps.looks)
        {
            return "";
        }
        if (steps.nothing())
        {
            return nothing;
        }
        return String.format(java.util.Locale.getDefault(), counterFormat, steps.current + 1, steps.count);
    }

    // ------------------------------------------------------------------------------------------------ the look

    /** On the main thread: the log as it stands, looked through on the matcher. */
    private void lookThrough(final int asking, final CharSequence typedNow)
    {
        if (!open || (asking != asked))
        {
            return;
        }
        final List<M> messages = new ArrayList<>(host.messages());
        final int n = messages.size();
        final long[] ids = new long[n];
        final String[] sources = new String[n];
        // The newest first, as the steps count.
        for (int i = 0; i < n; i++)
        {
            final M message = messages.get(n - 1 - i);
            ids[i] = host.idOf(message);
            sources[i] = host.sourceOf(message);
        }
        matcher.execute(() -> {
            final List<String> folded = foldedWords(messages, ids, sources, () -> asking != asked);
            if (folded == null)
            {
                return;
            }
            final int[] hits = ChatSearch.found(folded, typedNow, () -> asking != asked);
            if (hits == null)
            {
                return;
            }
            final long[] foundIds = new long[hits.length];
            for (int i = 0; i < hits.length; i++)
            {
                foundIds[i] = ids[hits[i]];
            }
            main.post(() -> answer(asking, ChatSearch.query(typedNow), foundIds));
        });
    }

    /** On the matcher: the words of every message folded, the newest first, kept until a message changes. */
    @Nullable
    private List<String> foldedWords(final List<M> oldestFirst, final long[] ids, final String[] sources,
                                     final java.util.function.BooleanSupplier cancelled)
    {
        final int look = ChatWordsLook.generation();
        if (look != keptLook)
        {
            kept.clear();
            keptLook = look;
        }
        final int n = oldestFirst.size();
        final List<String> folded = new ArrayList<>(n);
        for (int i = 0; i < n; i++)
        {
            if (((i & 0xFF) == 0) && cancelled.getAsBoolean())
            {
                return null;
            }
            final Kept known = kept.get(ids[i]);
            if ((known != null) && known.source.equals(sources[i]))
            {
                folded.add(known.folded);
                continue;
            }
            final String words = host.wordsOf(oldestFirst.get(n - 1 - i));
            final String fold = (words == null) ? null : ChatSearchFolding.fold(words);
            kept.put(ids[i], new Kept(sources[i], fold));
            folded.add(fold);
        }
        return folded;
    }

    /** On the main thread: the messages a query found. The steps stay on their message when it is found again. */
    private void answer(final int asking, @Nullable final String found, final long[] ids)
    {
        if (!open || (asking != asked) || (found == null))
        {
            return;
        }
        final boolean sameQuery = found.equals(query);
        final long before = current();
        int at = 0;
        if (sameQuery && (before >= 0))
        {
            for (int i = 0; i < ids.length; i++)
            {
                if (ids[i] == before)
                {
                    at = i;
                    break;
                }
            }
        }
        query = found;
        this.found = ids;
        steps = ChatSearch.Steps.at(ids.length, at);
        host.highlight(found);
        showSteps();
        final long now = current();
        if ((now >= 0) && (!sameQuery || (now != before)))
        {
            host.bringUp(now);
        }
    }

    private void step(final ChatSearch.Steps next)
    {
        if (next == steps)
        {
            return;
        }
        steps = next;
        showSteps();
        final long now = current();
        if (now >= 0)
        {
            host.bringUp(now);
        }
    }

    private void forget()
    {
        final boolean highlighted = query != null;
        query = null;
        found = new long[0];
        steps = ChatSearch.Steps.NONE;
        if (highlighted)
        {
            host.highlight(null);
        }
    }

    private void cancelWaiting()
    {
        if (waiting != null)
        {
            main.removeCallbacks(waiting);
            waiting = null;
        }
    }

    private void showSteps()
    {
        if (bar != null)
        {
            bar.show(steps);
        }
    }
}
