package com.zoffcc.applications.trifa;

import org.junit.Test;

import static com.zoffcc.applications.trifa.ChatPinsTest.assertInOrder;
import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.body;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (05.12.2026, live check of #713): the server sends its first rows right after its answer ({@code 02 61}),
 * and toxcore may hand them over in the same iteration of its callbacks. The rows are judged on that thread
 * (NewMemberHistoryClient.accept), the answer was read on LOOP later: the first row of a serve, older than 200
 * minutes, was lost. The answer to the request we sent now opens the session on the thread it comes on
 * (answerCame), before the next packet. Each test has a group of its own: the client keeps its state in statics.
 */
public class NewMemberHistoryClientTest
{
    private static final String SERVER = repeat("5E", 32);
    private static final String OTHER = repeat("0F", 32);

    private static String repeat(final String part, final int times)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++)
        {
            out.append(part);
        }
        return out.toString();
    }

    private static String group(final char digit)
    {
        return repeat(String.valueOf(digit), 64);
    }

    private static long now()
    {
        return System.currentTimeMillis() / 1000L;
    }

    private static NewMemberHistory.Request request(final int session)
    {
        return new NewMemberHistory.Request(session, now() - NewMemberHistory.WINDOW_SECONDS, 0L,
                                            NewMemberHistory.MOST_ROWS, 0);
    }

    private static byte[] answer(final int session, final int verdict)
    {
        return NewMemberHistory.answer(session, verdict, now() - NewMemberHistory.WINDOW_SECONDS, 2, 100L);
    }

    @Test
    public void the_answer_to_our_request_opens_the_serve_before_the_row_behind_it_is_judged()
    {
        final String group = group('a');
        final long threeDaysAgo = now() - 3 * 86400L;
        // Asked, not answered yet: a row of three days ago is left to today's 200 minutes, which drop it.
        NewMemberHistoryClient.awaitAnswer(group, SERVER, request(77), 1_000L);
        assertEquals(NewMemberHistory.ACCEPT_TODAY, NewMemberHistoryClient.accept(group, SERVER, threeDaysAgo));

        // The answer and the first row in one iteration: the row is the session's, and fits it.
        assertTrue(NewMemberHistoryClient.answerCame(group, SERVER, answer(77, NewMemberHistory.VERDICT_SERVING),
                                                     1_300L));
        assertEquals(NewMemberHistory.ACCEPT_SESSION, NewMemberHistoryClient.accept(group, SERVER, threeDaysAgo));
        assertTrue(NewMemberHistoryClient.fits(group, 10L));
        // Another member's rows keep today's rules; one from before since is dropped.
        assertEquals(NewMemberHistory.ACCEPT_TODAY, NewMemberHistoryClient.accept(group, OTHER, threeDaysAgo));
        assertEquals(NewMemberHistory.ACCEPT_DROP,
                     NewMemberHistoryClient.accept(group, SERVER, now() - NewMemberHistory.WINDOW_SECONDS - 3600L));
        // Opened once: a second copy of the answer opens nothing again.
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, answer(77, NewMemberHistory.VERDICT_SERVING),
                                                      1_400L));
    }

    @Test
    public void only_the_serving_answer_awaited_in_time_opens_a_serve()
    {
        final String group = group('b');
        final long threeDaysAgo = now() - 3 * 86400L;
        final byte[] serving = answer(9, NewMemberHistory.VERDICT_SERVING);
        // Nothing asked.
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, serving, 1_000L));
        NewMemberHistoryClient.awaitAnswer(group, SERVER, request(9), 1_000L);
        // Another member, another session, a packet that is no answer.
        assertFalse(NewMemberHistoryClient.answerCame(group, OTHER, serving, 1_100L));
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, answer(10, NewMemberHistory.VERDICT_SERVING),
                                                      1_100L));
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, NewMemberHistory.setting(true), 1_100L));
        // Busy ends the wait: a serving answer after it opens nothing.
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, answer(9, NewMemberHistory.VERDICT_BUSY),
                                                      1_200L));
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, serving, 1_300L));
        assertEquals(NewMemberHistory.ACCEPT_TODAY, NewMemberHistoryClient.accept(group, SERVER, threeDaysAgo));

        // Past the wait for it: nothing.
        NewMemberHistoryClient.awaitAnswer(group, SERVER, request(9), 2_000L);
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, serving,
                                                      2_001L + NewMemberHistory.ANSWER_WAIT_MS));
        assertEquals(NewMemberHistory.ACCEPT_TODAY, NewMemberHistoryClient.accept(group, SERVER, threeDaysAgo));

        // The request sent to the next member replaces the one awaited before.
        NewMemberHistoryClient.awaitAnswer(group, SERVER, request(9), 3_000L);
        NewMemberHistoryClient.awaitAnswer(group, OTHER, request(9), 3_010L);
        assertFalse(NewMemberHistoryClient.answerCame(group, SERVER, serving, 3_020L));
        assertTrue(NewMemberHistoryClient.answerCame(group, OTHER, serving, 3_020L));
        assertEquals(NewMemberHistory.ACCEPT_SESSION, NewMemberHistoryClient.accept(group, OTHER, threeDaysAgo));
        assertEquals(NewMemberHistory.ACCEPT_TODAY, NewMemberHistoryClient.accept(group, SERVER, threeDaysAgo));
    }

    /** The order the fix needs: awaited before the request goes, opened before LOOP reads the answer. */
    @Test
    public void the_request_is_awaited_before_it_goes_and_its_answer_read_before_loop()
    {
        final String client = read("src/main/java/com/zoffcc/applications/trifa/NewMemberHistoryClient.java");
        assertInOrder(bare(body(client, "private static void askNext(")), "awaitAnswer(a.groupId,key,r,nowMs());",
                      "NewMemberHistoryServer.send(a.groupId,key,NewMemberHistory.request(");
        assertInOrder(bare(body(client, "static void onPacket(")), "answerCame(group,key,copy,nowMs());",
                      "LOOP.execute(()->packet(groupNumber,group,key,copy));");
        // LOOP takes the session answerCame opened, with what it stored already.
        final String answer = bare(body(client, "private static void answer("));
        assertTrue(answer.contains("finalSessionheld=OPEN.get(a.groupId);"));
        assertTrue(answer.contains("a.session.mirrored=true;"));
    }
}
