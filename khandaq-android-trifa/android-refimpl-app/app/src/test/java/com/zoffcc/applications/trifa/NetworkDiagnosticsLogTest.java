package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.io.IOException;
import java.util.Locale;

import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.bare;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.body;
import static com.zoffcc.applications.trifa.NetworkDiagnosticsReportTest.source;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (Google Play's reports, 21.12.2026): how much of the log for support its screen shows. The screen itself, with
 * a full log, is in org.khandaq.messenger.oldandroid.NetworkLogTest (Gradle's testOldAndroid).
 */
public class NetworkDiagnosticsLogTest
{
    private static final int MOST = NetworkDiagnosticsLog.ON_SCREEN;

    @Test
    public void a_text_that_fits_is_shown_as_it_is()
    {
        for (final String text : new String[]{"", "one\n", "one\ntwo", lines(1, 40)})
        {
            assertEquals(text, NetworkDiagnosticsLog.last(text, MOST));
            assertEquals(text, NetworkDiagnosticsLog.first(text, MOST));
        }
        final String full = lines(1, MOST / 10);
        assertEquals(MOST, full.length());
        assertEquals(full, NetworkDiagnosticsLog.last(full, MOST));
        assertEquals(full, NetworkDiagnosticsLog.first(full, MOST));
    }

    @Test
    public void of_a_long_log_the_last_lines_are_shown()
    {
        final int shown = MOST / 10;
        assertEquals("(the start is left out: 100 lines. Export log has all of it)\n" + lines(101, 100 + shown),
                     NetworkDiagnosticsLog.last(lines(1, 100 + shown), MOST));
        // From the start of a line, not from the middle of one.
        assertEquals("(the start is left out: 101 lines. Export log has all of it)\n" + lines(102, 100 + shown),
                     NetworkDiagnosticsLog.last(lines(1, 100 + shown), MOST - 1));
        // 500 lines of 400 characters.
        final String full = longLines(500, 400);
        final String said = NetworkDiagnosticsLog.last(full, MOST);
        assertTrue(said.length() + "", said.length() <= MOST + 100);
        assertTrue(said, said.startsWith("(the start is left out: 491 lines. Export log has all of it)\n")
                         && full.endsWith(said.substring(said.indexOf('\n') + 1)));
    }

    @Test
    public void of_a_long_snapshot_the_first_lines_are_shown()
    {
        final int shown = MOST / 10;
        assertEquals(lines(1, shown) + "(the rest is left out: 100 lines. Export log has all of it)\n",
                     NetworkDiagnosticsLog.first(lines(1, 100 + shown), MOST));
        assertEquals(lines(1, shown - 1) + "(the rest is left out: 101 lines. Export log has all of it)\n",
                     NetworkDiagnosticsLog.first(lines(1, 100 + shown), MOST - 1));
        // A last line without its end is a line too.
        assertEquals(lines(1, shown) + "(the rest is left out: 1 lines. Export log has all of it)\n",
                     NetworkDiagnosticsLog.first(lines(1, shown) + "end", MOST));
    }

    @Test
    public void the_screen_shows_the_end_of_the_log_over_the_start_of_the_snapshot()
    {
        assertEquals("--- event log ---\none\ntwo\n\n--- snapshot ---\nthree\nfour\n",
                     NetworkDiagnosticsLog.onScreen("one\ntwo\n", "three\nfour\n"));
        final int shown = MOST / 10;
        assertEquals("--- event log ---\n(the start is left out: 100 lines. Export log has all of it)\n"
                     + lines(101, 100 + shown) + "\n--- snapshot ---\n" + lines(1, shown)
                     + "(the rest is left out: 100 lines. Export log has all of it)\n",
                     NetworkDiagnosticsLog.onScreen(lines(1, 100 + shown), lines(1, 100 + shown)));
    }

    @Test
    public void a_line_longer_than_the_screen_shows_is_cut()
    {
        assertEquals("(the start is left out: 2 lines. Export log has all of it)\ncdef",
                     NetworkDiagnosticsLog.last("one\ntwo\nabcdef", 4));
        assertEquals("(the start is left out: 0 lines. Export log has all of it)\ndef\n",
                     NetworkDiagnosticsLog.last("abcdef\n", 4));
        assertEquals("abcd\n(the rest is left out: 1 lines. Export log has all of it)\n",
                     NetworkDiagnosticsLog.first("abcdef\ntwo\n", 4));
    }

    /** The node is read, and the file written, on the thread of the screen's worker; what they say is shown on the main. */
    @Test
    public void the_screen_reads_and_writes_off_the_main_thread() throws IOException
    {
        final String screen = bare(AntispamOnRequestTest.code(source("NetworkDiagnosticsActivity.java")));
        assertEquals("{finalContextapp=getApplicationContext();worker.execute(()->{"
                     + "finalStringcontent=NetworkDiagnosticsLog.onScreen(app);runOnUiThread(()->{"
                     + "if(!isDestroyed()){textView.setText(content);}});});}", body(screen, "privatevoidrefreshContent()"));
        assertTrue(screen.contains("worker.execute(()->{finalIntentintent=NetworkDiagnosticsLog.createShareIntent(app);"
                                   + "runOnUiThread(()->{sharing=false;if(!isDestroyed()){shareOrSay(share,intent);}});});"));
        assertTrue(body(screen, "protectedvoidonDestroy()").contains("worker.shutdown();"));
        for (final String once : new String[]{"NetworkDiagnosticsLog.onScreen(", "NetworkDiagnosticsLog.createShareIntent("})
        {
            assertEquals(once, screen.indexOf(once), screen.lastIndexOf(once));
        }
        assertFalse(screen.contains("NetworkDiagnosticsCollector"));
    }

    /** Lines of ten characters, the end of each with them. */
    private static String lines(final int from, final int to)
    {
        final StringBuilder text = new StringBuilder();
        for (int line = from; line <= to; line++)
        {
            text.append(String.format(Locale.ROOT, "line %04d\n", line));
        }
        return text.toString();
    }

    private static String longLines(final int count, final int length)
    {
        final StringBuilder text = new StringBuilder();
        for (int line = 0; line < count; line++)
        {
            for (int i = 0; i < length; i++)
            {
                text.append((char) ('a' + line % 26));
            }
            text.append('\n');
        }
        return text.toString();
    }
}
