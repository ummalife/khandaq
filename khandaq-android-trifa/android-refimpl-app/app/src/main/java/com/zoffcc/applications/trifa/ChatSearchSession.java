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
 *
 * <p>KHANDAQ (inbox #181, 21.12.2026; design/DESIGN.md, "The list of what a search found"): the button at the start of
 * the bar shows the messages found as a list in the place of the log (Results, ChatSearchList), the newest first, each
 * with who wrote it and when; a tap on one stands the steps at it and shows it in the log, as a step does. A step, Back
 * and the search closing take the list away.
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

        /**
         * KHANDAQ (inbox #181): who wrote the message, by a key the same for all their messages ("" for ours); its row
         * in the list asks {@link #whoOf} once a key. Off the main thread.
         */
        default String authorOf(final M message)
        {
            return "";
        }

        /** KHANDAQ (inbox #181): who wrote the message, as its row in the list shows them; null for nobody known. */
        @Nullable
        default Who whoOf(final M message)
        {
            return null;
        }

        /** KHANDAQ (inbox #181): when the message was written, in ms, as its row in the list says it; 0 for unknown. */
        default long timeOf(final M message)
        {
            return 0L;
        }
    }

    /** KHANDAQ (inbox #181): who wrote a message found, as its row in the list shows them (ChatSearchList). */
    static final class Who
    {
        /** Ours: our own tile, named You. */
        final boolean ours;
        /** The name of the row: You for ours, else theirs as the conversation names them. */
        final String name;
        /** The name the initials of the tile are made of (ours: our own name). */
        final String tileName;
        /** The tone of their tile (AirModel.Tone.index of their key); 0 for ours. */
        final int tone;
        /** The photo of the contact behind them, null for none. */
        @Nullable
        final ChatBubbleUiHelper.AvatarMeta photo;

        Who(final boolean ours, final String name, final String tileName, final int tone,
            @Nullable final ChatBubbleUiHelper.AvatarMeta photo)
        {
            this.ours = ours;
            this.name = (name == null) ? "" : name;
            this.tileName = (tileName == null) ? "" : tileName;
            this.tone = tone;
            this.photo = photo;
        }
    }

    /** KHANDAQ (inbox #181): a message found, as the list shows it. */
    static final class Hit
    {
        final long id;
        /** The words it is found by, as they are (not folded); null for none. */
        @Nullable
        final String words;
        @Nullable
        final Who who;
        final long timeMs;

        Hit(final long id, @Nullable final String words, @Nullable final Who who, final long timeMs)
        {
            this.id = id;
            this.words = words;
            this.who = who;
            this.timeMs = timeMs;
        }
    }

    /** KHANDAQ (inbox #181): the list of the messages found, in the place of the log (ChatSearchList). */
    interface Results
    {
        /**
         * Shows {@code hits}, the newest first, the places of {@code query} marked, the row of {@code current} (an id,
         * -1 for none) on the selected ground and in view.
         */
        void show(List<Hit> hits, @Nullable String query, long current);

        /** Takes the list away: the log shows again. */
        void hide();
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
        /** KHANDAQ (inbox #181): the button at the start of the bar, Show as list or Show in chat; null for none. */
        @Nullable
        final ImageButton list;
        /** Its names: Show as list and Show in chat (chat_search_show_list, chat_search_show_chat). */
        final String showList;
        final String showChat;

        Bar(final View root, final TextView counter, final ImageButton older, final ImageButton newer,
            final String counterFormat, final String nothing)
        {
            this(root, counter, older, newer, counterFormat, nothing, null, "", "");
        }

        Bar(final View root, final TextView counter, final ImageButton older, final ImageButton newer,
            final String counterFormat, final String nothing, @Nullable final ImageButton list, final String showList,
            final String showChat)
        {
            this.root = root;
            this.counter = counter;
            this.older = older;
            this.newer = newer;
            this.counterFormat = counterFormat;
            this.nothing = nothing;
            this.list = list;
            this.showList = showList;
            this.showChat = showChat;
            showsList(false);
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
            final TextView counter = bar.findViewById(R.id.chat_search_counter);
            // A live region of the bar: it tells nothing under a lock (SEC-01, docs/DESIGN-spaces.md 7.1).
            SpokenOnce.quietUnderLock(counter);
            return new Bar(bar, counter, bar.findViewById(R.id.chat_search_older),
                           bar.findViewById(R.id.chat_search_newer),
                           context.getString(R.string.chat_search_counter_format),
                           context.getString(R.string.global_search_no_results),
                           bar.findViewById(R.id.chat_search_list_toggle),
                           context.getString(R.string.chat_search_show_list),
                           context.getString(R.string.chat_search_show_chat));
        }

        /** The button says what a tap does: the list (its glyph) while the log shows, the log while the list does. */
        void showsList(final boolean shown)
        {
            if (list == null)
            {
                return;
            }
            list.setImageResource(shown ? R.drawable.kq_ic_message_square : R.drawable.kq_ic_list);
            list.setContentDescription(shown ? showChat : showList);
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

    /** The words of a message, as they are and folded, and what they were made of. */
    private static final class Kept
    {
        final String source;
        @Nullable
        final String words;
        @Nullable
        final String folded;

        Kept(final String source, @Nullable final String words, @Nullable final String folded)
        {
            this.source = source;
            this.words = words;
            this.folded = folded;
        }
    }

    private final Host<M> host;
    private final Handler main;
    private final Executor matcher;
    @Nullable
    private final Bar bar;
    /** KHANDAQ (inbox #181): the list of the messages found; null for none. */
    @Nullable
    private final Results results;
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
    /** KHANDAQ (inbox #181): the same messages as the list shows them, the newest first. */
    private List<Hit> hits = new ArrayList<>();
    private ChatSearch.Steps steps = ChatSearch.Steps.NONE;
    /** KHANDAQ (inbox #181): whether the list shows in the place of the log. */
    private boolean listShown = false;

    ChatSearchSession(final Host<M> host, final Handler main, @Nullable final Bar bar)
    {
        this(host, main, MATCHER, bar, null);
    }

    ChatSearchSession(final Host<M> host, final Handler main, @Nullable final Bar bar, @Nullable final Results results)
    {
        this(host, main, MATCHER, bar, results);
    }

    ChatSearchSession(final Host<M> host, final Handler main, final Executor matcher, @Nullable final Bar bar)
    {
        this(host, main, matcher, bar, null);
    }

    ChatSearchSession(final Host<M> host, final Handler main, final Executor matcher, @Nullable final Bar bar,
                      @Nullable final Results results)
    {
        this.host = host;
        this.main = main;
        this.matcher = matcher;
        this.bar = bar;
        this.results = results;
        if (bar != null)
        {
            // KHANDAQ (APP-13 a11): TalkBack's focus on Up or Down goes to the message the step brings up.
            bar.older.setOnClickListener(v -> ReplyTargetJump.follow(v, () -> {
                older();
                return true;
            }));
            bar.newer.setOnClickListener(v -> ReplyTargetJump.follow(v, () -> {
                newer();
                return true;
            }));
            if (bar.list != null)
            {
                bar.list.setOnClickListener(v -> toggleList());
            }
        }
    }

    /** The search opens: its bar stands where the field of the message was, and says nothing yet. */
    void open()
    {
        open = true;
        typed = null;
        takeListAway();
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

    /** The search closes: nothing waits any more, nothing is highlighted, the bar and the list go. */
    void close()
    {
        open = false;
        typed = null;
        asked++;
        cancelWaiting();
        takeListAway();
        forget();
        if (bar != null)
        {
            bar.root.setVisibility(View.GONE);
        }
    }

    /** KHANDAQ (inbox #181): the button of the bar: the list while the log shows, the log while the list does. */
    void toggleList()
    {
        if (listShown)
        {
            hideList();
        }
        else
        {
            showList();
        }
    }

    /** KHANDAQ (inbox #181): the list of the messages found takes the place of the log, while the search is open. */
    void showList()
    {
        if (!open || (results == null))
        {
            return;
        }
        listShown = true;
        results.show(hits, query, current());
        if (bar != null)
        {
            bar.showsList(true);
        }
    }

    /**
     * KHANDAQ (inbox #181): the list goes and the log shows where the steps stand; true when it was showing, so Back
     * takes it away first (ChatSearchBack).
     */
    boolean hideList()
    {
        if (!listShown)
        {
            return false;
        }
        takeListAway();
        return true;
    }

    boolean listShown()
    {
        return listShown;
    }

    /**
     * KHANDAQ (inbox #181): a tap on the row of {@code id} in the list: the list goes, the steps stand at that message,
     * and the log brings it up and it glows, as a step does.
     */
    void goTo(final long id)
    {
        int at = -1;
        for (int i = 0; i < found.length; i++)
        {
            if (found[i] == id)
            {
                at = i;
                break;
            }
        }
        if (at < 0)
        {
            return;
        }
        takeListAway();
        steps = ChatSearch.Steps.at(found.length, at);
        showSteps();
        host.bringUp(id);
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
            final int[] places = ChatSearch.found(folded, typedNow, () -> asking != asked);
            if (places == null)
            {
                return;
            }
            final long[] foundIds = new long[places.length];
            for (int i = 0; i < places.length; i++)
            {
                foundIds[i] = ids[places[i]];
            }
            final List<Hit> foundHits = hitsOf(messages, ids, places);
            main.post(() -> answer(asking, ChatSearch.query(typedNow), foundIds, foundHits));
        });
    }

    /**
     * KHANDAQ (inbox #181), on the matcher: the messages at {@code places} (indices of {@code ids}, the newest first) as
     * the list shows them, who wrote each asked once a writer.
     */
    private List<Hit> hitsOf(final List<M> oldestFirst, final long[] ids, final int[] places)
    {
        final int n = oldestFirst.size();
        final List<Hit> out = new ArrayList<>(places.length);
        final Map<String, Who> whoByKey = new HashMap<>();
        for (final int place : places)
        {
            final M message = oldestFirst.get(n - 1 - place);
            final Kept known = kept.get(ids[place]);
            Who who = null;
            long time = 0L;
            try
            {
                final String key = host.authorOf(message);
                if (whoByKey.containsKey(key))
                {
                    who = whoByKey.get(key);
                }
                else
                {
                    who = host.whoOf(message);
                    whoByKey.put(key, who);
                }
                time = host.timeOf(message);
            }
            catch (Throwable ignored)
            {
                // Who wrote it or when could not be read: the row still says the words.
            }
            out.add(new Hit(ids[place], (known == null) ? null : known.words, who, time));
        }
        return out;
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
            kept.put(ids[i], new Kept(sources[i], words, fold));
            folded.add(fold);
        }
        return folded;
    }

    /** On the main thread: the messages a query found. The steps stay on their message when it is found again. */
    private void answer(final int asking, @Nullable final String found, final long[] ids, final List<Hit> foundHits)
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
        hits = foundHits;
        steps = ChatSearch.Steps.at(ids.length, at);
        host.highlight(found);
        showSteps();
        showListAgain();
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
        // KHANDAQ (inbox #181): a step shows its message in the log: the list goes.
        takeListAway();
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
        hits = new ArrayList<>();
        steps = ChatSearch.Steps.NONE;
        if (highlighted)
        {
            host.highlight(null);
        }
        showListAgain();
    }

    /** KHANDAQ (inbox #181): the list, while it shows, follows what the query finds now (nothing, for none). */
    private void showListAgain()
    {
        if (listShown && (results != null))
        {
            results.show(hits, query, current());
        }
    }

    /** KHANDAQ (inbox #181): the list goes, the log shows, and the button offers the list again. */
    private void takeListAway()
    {
        final boolean wasShown = listShown;
        listShown = false;
        if (wasShown && (results != null))
        {
            results.hide();
        }
        if (bar != null)
        {
            bar.showsList(false);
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
