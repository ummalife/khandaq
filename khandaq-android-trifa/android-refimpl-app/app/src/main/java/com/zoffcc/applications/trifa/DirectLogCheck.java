package com.zoffcc.applications.trifa;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * KHANDAQ (task 48): a text that comes from the person whose chat is open joins its log by itself
 * (HelperMessage.add_single_message_from_messge_id). Its log was read again for each text all the same, twice: at once,
 * before the text could be in it, and 800 ms later; and a read of the log reads every row of the chat and wrote the
 * "new" flag of every one, on the database's one connection, where the insert of the next text waits on the main
 * thread. The 500 texts of a sync read the whole chat 1000 times. Now a text is looked for in the log once it is
 * {@link #AGE_MS} old, with the others that are, by one check at most every {@link #AGE_MS}, and the log is read again
 * once for them, only when it lacks one: a text that came as the chat opened, before its log was read.
 */
final class DirectLogCheck
{
    /** Posts {@code run} on the main thread after {@code delayMs}; false when it cannot. */
    interface Later
    {
        boolean postDelayed(Runnable run, long delayMs);
    }

    /** The chat with a person on the screen, asked on the main thread; its methods throw nothing. */
    interface Chat
    {
        /** The key of the person whose chat is open and has its log, null for none. */
        String open();

        /** The log holds every one of {@code rows}. */
        boolean holdsAll(Set<Long> rows);

        /** The log is read again. */
        void reload();
    }

    /** How old a text is when it is looked for, and the least time between two checks. */
    static final long AGE_MS = 800L;

    private static final class Row
    {
        final String person;
        final long id;
        final long due;

        Row(final String person, final long id, final long due)
        {
            this.person = person;
            this.id = id;
            this.due = due;
        }
    }

    private final LongSupplier clock;
    private final Later later;
    private final Chat chat;
    /** The texts not looked for yet, the oldest first. Guarded by this. */
    private final ArrayDeque<Row> rows = new ArrayDeque<>();
    /** A check is posted. Guarded by this. */
    private boolean posted = false;

    /** @param clock milliseconds that never go back, as the handler's (SystemClock.uptimeMillis) */
    DirectLogCheck(final LongSupplier clock, final Later later, final Chat chat)
    {
        this.clock = clock;
        this.later = later;
        this.chat = chat;
    }

    /** The text {@code id} of {@code person} is stored. */
    synchronized void came(final String person, final long id)
    {
        rows.addLast(new Row(person, id, clock.getAsLong() + AGE_MS));
        post();
    }

    /** Main thread: the texts that are old enough are looked for, those of the open chat in its log. */
    private void check()
    {
        final String open = chat.open();
        final Set<Long> looked = new HashSet<>();
        synchronized (this)
        {
            posted = false;
            final long now = clock.getAsLong();
            while (!rows.isEmpty() && (rows.peekFirst().due <= now))
            {
                final Row row = rows.pollFirst();
                if ((open != null) && open.equalsIgnoreCase(row.person))
                {
                    looked.add(row.id);
                }
            }
            if (!rows.isEmpty())
            {
                post();
            }
        }
        if (!looked.isEmpty() && !chat.holdsAll(looked))
        {
            chat.reload();
        }
    }

    /** Guarded by this. With nothing to post a check on, no text waits for one. */
    private void post()
    {
        if (!posted)
        {
            posted = later.postDelayed(this::check, AGE_MS);
            if (!posted)
            {
                rows.clear();
            }
        }
    }
}
