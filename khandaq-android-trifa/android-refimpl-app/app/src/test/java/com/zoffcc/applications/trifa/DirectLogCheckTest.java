package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): the texts that come from the person whose chat is open are looked for in its log once they are
 * 800 ms old, at most one check every 800 ms, and the log is read again once for those a check looks at, only when it
 * lacks one (DirectLogCheck). It was read again twice for each text. Here a text joins the log 50 ms after it is
 * stored, as HelperMessage.add_single_message_from_messge_id hands it over, unless the test keeps it out; the main
 * thread's handler runs what was posted when its clock reaches it.
 */
public class DirectLogCheckTest
{
    private static final String PERSON = "C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3C3CCCC0003";
    private static final String OTHER = "D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4D4DDDD0004";
    private static final long START = 1_000_000L;
    private static final long AGE = DirectLogCheck.AGE_MS;
    /** How long after it is stored a text joins the log. */
    private static final long JOIN_MS = 50L;

    /** The main thread's handler, on a clock of its own: the checks posted on it, and the texts that join the log. */
    private static final class Main implements DirectLogCheck.Later
    {
        long now = START;
        boolean accepts = true;
        private final List<Long> times = new ArrayList<>();
        private final List<Runnable> runs = new ArrayList<>();
        private final List<Boolean> checks = new ArrayList<>();

        @Override
        public boolean postDelayed(final Runnable run, final long delayMs)
        {
            if (!accepts)
            {
                return false;
            }
            add(now + delayMs, run, true);
            return true;
        }

        /** {@code run} at {@code time}: a text that joins the log. */
        void at(final long time, final Runnable run)
        {
            add(time, run, false);
        }

        private void add(final long time, final Runnable run, final boolean check)
        {
            times.add(time);
            runs.add(run);
            checks.add(check);
        }

        int checksWaiting()
        {
            return Collections.frequency(checks, true);
        }

        /** The clock goes to {@code until}; what was posted for that time or before runs, in its order. */
        void passTo(final long until)
        {
            while (true)
            {
                int first = -1;
                for (int i = 0; i < times.size(); i++)
                {
                    if ((times.get(i) <= until) && ((first < 0) || (times.get(i) < times.get(first))))
                    {
                        first = i;
                    }
                }
                if (first < 0)
                {
                    break;
                }
                now = times.remove(first);
                checks.remove(first);
                runs.remove(first).run();
            }
            now = until;
        }
    }

    /** The chat on the screen: whose it is, the rows of its log, what was looked for in it, and its reads. */
    private static final class Screen implements DirectLogCheck.Chat
    {
        String open = PERSON;
        final Set<Long> log = new HashSet<>();
        final List<Set<Long>> looked = new ArrayList<>();
        int reloads = 0;

        @Override
        public String open()
        {
            return open;
        }

        @Override
        public boolean holdsAll(final Set<Long> rows)
        {
            looked.add(new HashSet<>(rows));
            return log.containsAll(rows);
        }

        @Override
        public void reload()
        {
            reloads++;
        }

        int lookedAt()
        {
            int n = 0;
            for (final Set<Long> rows : looked)
            {
                n += rows.size();
            }
            return n;
        }
    }

    private final Main main = new Main();
    private final Screen screen = new Screen();
    private final DirectLogCheck check = new DirectLogCheck(() -> main.now, main, screen);

    /** The text {@code id} of {@code person} is stored now; it joins the log JOIN_MS later when {@code joins}. */
    private void came(final String person, final long id, final boolean joins)
    {
        check.came(person, id);
        if (joins)
        {
            main.at(main.now + JOIN_MS, () -> screen.log.add(id));
        }
    }

    @Test
    public void the_500_texts_of_a_sync_that_join_the_log_read_it_never_again()
    {
        for (int id = 1; id <= 500; id++)
        {
            main.passTo(START + (id * 2L));
            came(PERSON, id, true);
            assertTrue(String.valueOf(main.checksWaiting()), main.checksWaiting() <= 1);
        }
        main.passTo(START + 1000L + (2 * AGE));

        assertEquals(0, screen.reloads);
        assertEquals(0, main.checksWaiting());
        // Each text was looked for once, by one check at most every 800 ms: three for a second of texts, where each
        // text read the log twice before.
        assertEquals(500, screen.lookedAt());
        assertEquals(3, screen.looked.size());
    }

    @Test
    public void a_text_the_log_lacks_reads_it_once_for_all_that_came_with_it()
    {
        for (int id = 1; id <= 500; id++)
        {
            main.passTo(START + id);
            came(PERSON, id, id != 250);
        }
        main.passTo(START + 500L + (2 * AGE));

        assertEquals(1, screen.reloads);
        assertEquals(500, screen.lookedAt());
    }

    @Test
    public void a_text_is_looked_for_once_it_is_800_ms_old_not_before()
    {
        came(PERSON, 1, true);
        main.passTo(START + AGE - 10L);
        came(PERSON, 2, true);
        main.passTo(START + AGE);
        // The first check: the first text only; the second may be on its way to the log yet.
        assertEquals(Collections.singletonList(new HashSet<>(Collections.singletonList(1L))), screen.looked);

        main.passTo(START + (2 * AGE));
        assertEquals(Arrays.asList(new HashSet<>(Collections.singletonList(1L)),
                                   new HashSet<>(Collections.singletonList(2L))), screen.looked);
        assertEquals(0, screen.reloads);
        assertEquals(0, main.checksWaiting());
    }

    @Test
    public void texts_of_another_person_or_with_no_chat_open_read_nothing()
    {
        screen.open = OTHER;
        came(PERSON, 1, false);
        main.passTo(START + AGE);
        screen.open = null;
        came(PERSON, 2, false);
        main.passTo(START + (3 * AGE));
        assertEquals(0, screen.reloads);
        assertEquals(0, screen.lookedAt());

        screen.open = PERSON;
        came(OTHER, 3, false);
        came(PERSON, 4, false);
        main.passTo(START + (5 * AGE));
        assertEquals(Collections.singletonList(new HashSet<>(Collections.singletonList(4L))), screen.looked);
        assertEquals(1, screen.reloads);
    }

    @Test
    public void with_no_handler_to_post_on_no_text_waits_and_a_later_one_is_looked_for()
    {
        main.accepts = false;
        came(PERSON, 1, false);
        assertEquals(0, main.checksWaiting());

        main.accepts = true;
        main.passTo(START + 10L);
        came(PERSON, 2, true);
        main.passTo(START + 10L + (2 * AGE));
        assertEquals(Collections.singletonList(new HashSet<>(Collections.singletonList(2L))), screen.looked);
        assertEquals(0, screen.reloads);
    }
}
