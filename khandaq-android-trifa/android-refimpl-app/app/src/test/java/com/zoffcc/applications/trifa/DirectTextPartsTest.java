package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (inbox #45): a text to one person that goes as many messages is written off the main thread. On 0.2.81 a
 * text of 191 parts to someone offline kept the main thread about 16 seconds (each part asks toxcore and the database
 * several things and writes its row), the Send button did nothing meanwhile, and Android offered to close the app.
 */
public class DirectTextPartsTest
{
    private static final class Written
    {
        final String text;
        final long sentTimestamp;
        final boolean wakes;

        Written(final String text, final long sentTimestamp, final boolean wakes)
        {
            this.text = text;
            this.sentTimestamp = sentTimestamp;
            this.wakes = wakes;
        }
    }

    private static List<int[]> ranges(final int... ends)
    {
        final List<int[]> parts = new ArrayList<>();
        int from = 0;
        for (final int end : ends)
        {
            parts.add(new int[]{from, end});
            from = end;
        }
        return parts;
    }

    @Test
    public void the_parts_are_written_in_order_a_second_apart_and_only_the_last_wakes()
    {
        final String text = "aaaabbbbcc";
        final List<Written> written = new ArrayList<>();
        final int failed = DirectTextParts.writeAll(text, ranges(4, 8, 10), 1_000_000L, (part, sent, wakes) -> {
            written.add(new Written(part, sent, wakes));
            return true;
        });
        assertEquals(-1, failed);
        assertEquals(3, written.size());
        assertEquals(Arrays.asList("aaaa", "bbbb", "cc"),
                     Arrays.asList(written.get(0).text, written.get(1).text, written.get(2).text));
        for (int i = 0; i < 3; i++)
        {
            assertEquals(MessageSplitter.partSentTimestamp(1_000_000L, i), written.get(i).sentTimestamp);
            assertEquals(MessageSplitter.partWakes(i, 3), written.get(i).wakes);
        }
        assertEquals(1_000L, written.get(1).sentTimestamp - written.get(0).sentTimestamp);
        assertFalse(written.get(0).wakes);
        assertTrue(written.get(2).wakes);
    }

    @Test
    public void a_refused_part_stops_the_text_there()
    {
        final List<String> written = new ArrayList<>();
        final int failed = DirectTextParts.writeAll("aaaabbbbcc", ranges(4, 8, 10), 0L, (part, sent, wakes) -> {
            written.add(part);
            return !"bbbb".equals(part);
        });
        assertEquals(1, failed);
        // The part after the refused one is not tried: the parts would arrive out of order.
        assertEquals(Arrays.asList("aaaa", "bbbb"), written);
    }

    @Test
    public void the_text_from_the_refused_part_on_comes_back()
    {
        // A reply: its header opens the first part only (MessageSplitter keeps it there).
        final String header = "[reply-header]";
        final String body = "first words second words";
        final String full = header + body;
        final List<int[]> parts = ranges(header.length() + 12, full.length());

        // The parts before the refused one are in the chat: only the rest comes back, or they would go twice.
        assertEquals("second words", DirectTextParts.unsentRest(full, body, parts, 1));
        // A refused first part gives the words back, without the reply's header.
        assertEquals(body, DirectTextParts.unsentRest(full, body, parts, 0));
        // Nothing was refused.
        assertEquals("", DirectTextParts.unsentRest(full, body, parts, -1));
        assertEquals("", DirectTextParts.unsentRest(full, body, parts, 2));
        assertEquals("", DirectTextParts.unsentRest(full, null, parts, 0));
    }

    @Test
    public void the_text_that_comes_back_goes_in_front_of_what_was_written_since()
    {
        assertEquals("rest", DirectTextParts.inFrontOf("rest", ""));
        assertEquals("rest", DirectTextParts.inFrontOf("rest", null));
        assertEquals("rest\nnew words", DirectTextParts.inFrontOf("rest", "new words"));
    }

    @Test
    public void the_texts_go_one_after_the_other_on_one_thread_that_is_not_the_callers() throws Exception
    {
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final CountDownLatch bothDone = new CountDownLatch(2);
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<Thread> firstThread = new AtomicReference<>();
        final AtomicReference<Thread> secondThread = new AtomicReference<>();

        DirectTextParts.SENDER.execute(() -> {
            firstThread.set(Thread.currentThread());
            firstStarted.countDown();
            try
            {
                releaseFirst.await(5, TimeUnit.SECONDS);
            }
            catch (InterruptedException ignored)
            {
                Thread.currentThread().interrupt();
            }
            order.add("first text");
            bothDone.countDown();
        });
        DirectTextParts.SENDER.execute(() -> {
            secondThread.set(Thread.currentThread());
            order.add("second text");
            bothDone.countDown();
        });

        // The caller is back at once while the first text is still being written.
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
        assertTrue(order.isEmpty());
        releaseFirst.countDown();
        assertTrue(bothDone.await(5, TimeUnit.SECONDS));

        // A text sent in a row waits for the one before: their parts never interleave.
        assertEquals(Arrays.asList("first text", "second text"), order);
        assertEquals(firstThread.get(), secondThread.get());
        assertNotEquals(Thread.currentThread(), firstThread.get());
        assertEquals("dm-txt-send", firstThread.get().getName());
        assertTrue(firstThread.get().isDaemon());
    }

    @Test
    public void the_chat_screen_writes_no_part_on_the_callers_thread() throws Exception
    {
        final String activity = source("MessageListActivity.java");
        final String send = body(activity, "private static void send_composed_text_message(");

        // No loop over the parts here any more: both ways of sending (before Tox runs, and through toxcore) hand
        // the parts to the sender thread, after the field gave the text up.
        assertFalse(send.contains("for (int i = 0; i < parts.size(); i++)"));
        assertFalse(send.contains("tox_friend_send_message_wrapper("));
        assertFalse(send.contains("insert_into_message_db("));
        assertEquals(2, count(send, "DirectTextParts.SENDER.execute("));
        assertEquals(2, count(send, "DirectTextParts.writeAll("));
        int from = 0;
        for (int i = 0; i < 2; i++)
        {
            final int execute = send.indexOf("DirectTextParts.SENDER.execute(", from);
            final int write = send.indexOf("DirectTextParts.writeAll(", from);
            final int clear = send.lastIndexOf("HelperGeneric.clear_chat_input_field(ml_new_message);", execute);
            assertTrue(execute >= 0 && write > execute);
            assertTrue("the field empties before the parts go", clear >= from && clear < execute);
            from = write + 1;
        }
        // queueUnsentText (before Tox runs) is called only inside the job.
        assertTrue(send.indexOf("AirChatPanel.queueUnsentText(") > send.indexOf("DirectTextParts.SENDER.execute("));

        // One part, through toxcore and into its row, is the job's work.
        final String part = body(activity, "private static boolean send_text_part(");
        assertTrue(part.contains("tox_friend_send_message_wrapper(friend_pubkey, 0, msg,"));
        assertTrue(part.contains("insert_into_message_db(m, showInList);"));

        // A location pin is not the field's text: sending it leaves the field alone.
        assertTrue(activity.contains("send_composed_text_message(this, rawStandalone ? null : this, friend_pubkey, body, "
                                     + "fullText);"));
    }

    private static int count(final String text, final String needle)
    {
        int n = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1))
        {
            n++;
        }
        return n;
    }

    private static String body(final String text, final String head)
    {
        final int at = text.indexOf(head);
        assertTrue(head + " not found", at >= 0);
        final int open = text.indexOf('{', at);
        int depth = 0;
        for (int i = open; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            if (c == '{')
            {
                depth++;
            }
            else if (c == '}')
            {
                depth--;
                if (depth == 0)
                {
                    return text.substring(open + 1, i);
                }
            }
        }
        throw new AssertionError("unbalanced braces");
    }

    private static String source(final String name) throws java.io.IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"src/main/java", "app/src/main/java"})
        {
            final java.io.File file = new java.io.File(root, "com/zoffcc/applications/trifa/" + name);
            if (file.isFile())
            {
                return new String(java.nio.file.Files.readAllBytes(file.toPath()),
                                  java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        throw new AssertionError(name + " not found from " + new java.io.File("").getAbsolutePath());
    }
}
