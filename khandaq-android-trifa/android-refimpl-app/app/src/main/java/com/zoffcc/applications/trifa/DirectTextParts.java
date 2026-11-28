package com.zoffcc.applications.trifa;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (inbox #45): the parts of a text to one person, written one after the other on {@link #SENDER}, not on the
 * main thread. Each part asks toxcore and the database several things and writes its row (and a thread to show it):
 * on the main thread a text of 191 parts to someone offline kept it about 16 seconds, the Send button did nothing
 * meanwhile, and Android offered to close the app.
 */
final class DirectTextParts
{
    /**
     * The texts of the chats with one person go out on this one thread: the parts of a long text one after the other,
     * and texts sent in a row in the order they were sent, as GroupMessageListActivity.GROUP_TEXT_SENDER does for
     * groups. A thread per text could interleave two texts.
     */
    static final ExecutorService SENDER = Executors.newSingleThreadExecutor(runnable ->
    {
        final Thread thread = new Thread(runnable, "dm-txt-send");
        thread.setDaemon(true);
        return thread;
    });

    /** One part, sent or stored as unsent, its row written. False stops the text at this part. */
    interface Writer
    {
        boolean write(String text, long sentTimestamp, boolean wakes);
    }

    private DirectTextParts()
    {
    }

    /**
     * Writes the parts of {@code fullText} in their order, each a second after the one before
     * (MessageSplitter.partSentTimestamp), only the last one waking a person who is offline
     * (MessageSplitter.partWakes). Returns the index of the part the writer refused, or -1 once all are written.
     */
    static int writeAll(final String fullText, final List<int[]> parts, final long firstSentTimestamp,
                        final Writer writer)
    {
        for (int i = 0; i < parts.size(); i++)
        {
            final String text = fullText.substring(parts.get(i)[0], parts.get(i)[1]);
            if (!writer.write(text, MessageSplitter.partSentTimestamp(firstSentTimestamp, i),
                              MessageSplitter.partWakes(i, parts.size())))
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * What the field gets back when part {@code failed} was refused. The parts before it are in the chat, so the text
     * from that part on, not all of it, which would send them twice. The first part opens with the header of a reply,
     * so when it was refused the words come back without the header ({@code body}).
     */
    static String unsentRest(final String fullText, final String body, final List<int[]> parts, final int failed)
    {
        if ((failed < 0) || (failed >= parts.size()))
        {
            return "";
        }
        if (failed == 0)
        {
            return body == null ? "" : body;
        }
        return fullText.substring(parts.get(failed)[0]);
    }

    /** The text that comes back goes in front of what was written since, on a line of its own. */
    static String inFrontOf(final String rest, final String written)
    {
        if ((written == null) || written.isEmpty())
        {
            return rest;
        }
        return rest + "\n" + written;
    }
}
