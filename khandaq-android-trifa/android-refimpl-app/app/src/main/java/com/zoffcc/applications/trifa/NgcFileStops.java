package com.zoffcc.applications.trifa;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOPs (0x15) of group files, in memory.
 *
 * <p>A sender keeps the members that stopped a file of a send of its own that goes: its sends of the file go to them
 * no more until they ask for it again. A receiver keeps when it last answered a BEGIN of a file stopped or deleted
 * here, so as to answer once in {@link #ANSWER_GAP_MS} by file and sender. A file is keyed by its group and message
 * ("group:msg"), a member by its key, the case of either playing no part.
 *
 * <p>All of it is bounded: past {@link #FILES_MOST} files the least used goes, a file keeps the stops of
 * {@link #MEMBERS_MOST} members at most, and the answers are {@link #ANSWERS_MOST} at most.
 */
final class NgcFileStops
{
    static final int FILES_MOST = 64;
    static final int MEMBERS_MOST = 512;
    static final int ANSWERS_MOST = 256;
    static final long ANSWER_GAP_MS = 5_000L;

    /** The members that stopped each file, the file least used first. */
    private final Map<String, Set<String>> files = new LinkedHashMap<String, Set<String>>(16, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Set<String>> eldest)
        {
            return size() > FILES_MOST;
        }
    };
    /** When a BEGIN of a file from a member was answered last, by "file|member", the least used first. */
    private final Map<String, Long> answers = new LinkedHashMap<String, Long>(16, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Long> eldest)
        {
            return size() > ANSWERS_MOST;
        }
    };

    /** The member stopped the file: true when it had not. Nothing is kept of no file, no member, or past the most. */
    synchronized boolean stop(final String file, final String member)
    {
        if (empty(file) || empty(member))
        {
            return false;
        }
        final String fileKey = file.toLowerCase(Locale.ROOT);
        Set<String> members = files.get(fileKey);
        if (members == null)
        {
            members = new HashSet<>();
            files.put(fileKey, members);
        }
        if (members.size() >= MEMBERS_MOST)
        {
            return false;
        }
        return members.add(member.toUpperCase(Locale.ROOT));
    }

    /** The member asks for the file again: its stop goes. True when it had stopped it. */
    synchronized boolean asks(final String file, final String member)
    {
        if (empty(file) || empty(member))
        {
            return false;
        }
        final String fileKey = file.toLowerCase(Locale.ROOT);
        final Set<String> members = files.get(fileKey);
        if ((members == null) || !members.remove(member.toUpperCase(Locale.ROOT)))
        {
            return false;
        }
        if (members.isEmpty())
        {
            files.remove(fileKey);
        }
        return true;
    }

    /** Whether the member stopped the file. */
    synchronized boolean has(final String file, final String member)
    {
        if (empty(file) || empty(member))
        {
            return false;
        }
        final Set<String> members = files.get(file.toLowerCase(Locale.ROOT));
        return (members != null) && members.contains(member.toUpperCase(Locale.ROOT));
    }

    /** Whether any member stopped the file. */
    synchronized boolean any(final String file)
    {
        if (empty(file))
        {
            return false;
        }
        final Set<String> members = files.get(file.toLowerCase(Locale.ROOT));
        return (members != null) && !members.isEmpty();
    }

    /**
     * Whether a BEGIN of the file stopped or deleted here, from the member, is answered at {@code nowMs}: once in
     * ANSWER_GAP_MS by file and member. An answer given counts from then on.
     */
    synchronized boolean mayAnswer(final String file, final String member, final long nowMs)
    {
        if (empty(file) || empty(member))
        {
            return false;
        }
        final String key = file.toLowerCase(Locale.ROOT) + "|" + member.toUpperCase(Locale.ROOT);
        final Long last = answers.get(key);
        if ((last != null) && ((nowMs - last) < ANSWER_GAP_MS))
        {
            return false;
        }
        answers.put(key, nowMs);
        return true;
    }

    private static boolean empty(final String text)
    {
        return (text == null) || text.isEmpty();
    }
}
