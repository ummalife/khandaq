package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (parity GRP-05, docs/GROUP-SETTINGS.md section 4): the groups whose members refused us, by their chat ids:
 * whether the person is told, and when the group is asked again by itself. The desktop's Air::GroupJoinRefusals and
 * iOS's OCTGroupJoinRefusals, the same rules and the same vectors (tools/groups/group_settings_vectors.json,
 * refusal_cases).
 *
 * <ul>
 * <li>A wrong password of a group we were never in (not a member): not asked again until the person does something
 * about it, or the app starts again. No password of theirs comes by itself.</li>
 * <li>Any other refusal is asked again after {@link #RETRY_DELAYS_MS}, longer each time: the founder may raise the
 * limit or take back the password a member missed the change of, and one member who was away refuses by what they
 * know, while the others would let us in.</li>
 * <li>The person is told of the first refusal, and of the first one for another reason; never again at each try.</li>
 * </ul>
 *
 * <p>Only records, no toxcore and no clock of its own: the caller says what time it is, on one monotonic clock in
 * milliseconds. Chat ids are compared without regard to case. Thread-safe.
 */
final class GroupJoinRefusals
{
    /** Why the members of a group do not let us in, as toxcore says it (tox_group_join_fail_cb). */
    enum Reason
    {
        UNKNOWN,
        PEER_LIMIT,
        INVALID_PASSWORD
    }

    /** The waits after the first refusal for one reason, the second, the third, and each later one: 20 s to 10 min. */
    static final long[] RETRY_DELAYS_MS = {20_000L, 60_000L, 180_000L, 600_000L};

    /** One group's run of refusals. */
    private static final class Run
    {
        Reason reason = Reason.UNKNOWN;
        /** The refusals for that reason, one after another. */
        int times = 0;
        /** When it is asked again; negative: not by itself. */
        long dueMs = -1L;
    }

    private final Map<String, Run> runs = new HashMap<>();

    /** toxcore's Tox_Group_Join_Fail as a reason. */
    static Reason reasonOf(final int failType)
    {
        if (failType == ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_PEER_LIMIT.value)
        {
            return Reason.PEER_LIMIT;
        }
        if (failType == ToxVars.TOX_GROUP_JOIN_FAIL.TOX_GROUP_JOIN_FAIL_INVALID_PASSWORD.value)
        {
            return Reason.INVALID_PASSWORD;
        }
        return Reason.UNKNOWN;
    }

    @Nullable
    private static String key(@Nullable final String chatId)
    {
        return chatId == null || chatId.isEmpty() ? null : chatId.toLowerCase(Locale.ROOT);
    }

    /** A refusal came. True when the person is told: the first, or one for another reason than the last. */
    synchronized boolean note(@Nullable final String chatId, final Reason reason, final boolean member,
                              final long nowMs)
    {
        final String key = key(chatId);
        if (key == null)
        {
            return false;
        }
        Run run = runs.get(key);
        if (run == null)
        {
            run = new Run();
            runs.put(key, run);
        }
        final boolean first = run.times == 0 || run.reason != reason;
        run.times = first ? 1 : Math.min(run.times + 1, RETRY_DELAYS_MS.length);
        run.reason = reason;
        run.dueMs = (reason == Reason.INVALID_PASSWORD && !member) ? -1L : nowMs + RETRY_DELAYS_MS[run.times - 1];
        return first;
    }

    /** Whether the group is not reconnected by itself now: it refused us, and it is asked again only in its time. */
    synchronized boolean holds(@Nullable final String chatId)
    {
        final String key = key(chatId);
        return key != null && runs.containsKey(key);
    }

    /**
     * The chat ids to ask again now, sorted; the next try of each is counted from now, with the longest wait: a try
     * nobody answers means nobody who could is online.
     */
    synchronized List<String> takeDue(final long nowMs)
    {
        final List<String> due = new ArrayList<>();
        for (final Map.Entry<String, Run> entry : runs.entrySet())
        {
            final Run run = entry.getValue();
            if (run.dueMs < 0 || nowMs < run.dueMs)
            {
                continue;
            }
            run.dueMs = nowMs + RETRY_DELAYS_MS[RETRY_DELAYS_MS.length - 1];
            due.add(entry.getKey());
        }
        Collections.sort(due);
        return due;
    }

    /** When the group is asked again by itself; -1 when it is not, or when it did not refuse us. */
    synchronized long dueMs(@Nullable final String chatId)
    {
        final String key = key(chatId);
        final Run run = key == null ? null : runs.get(key);
        return run == null ? -1L : run.dueMs;
    }

    /** The earliest try of any group; -1 when none is due by itself. */
    synchronized long nextDueMs()
    {
        long next = -1L;
        for (final Run run : runs.values())
        {
            if (run.dueMs >= 0 && (next < 0 || run.dueMs < next))
            {
                next = run.dueMs;
            }
        }
        return next;
    }

    /** The refusals for the last reason, one after another; 0 when the group did not refuse us. */
    synchronized int times(@Nullable final String chatId)
    {
        final String key = key(chatId);
        final Run run = key == null ? null : runs.get(key);
        return run == null ? 0 : run.times;
    }

    /** The reason of the last refusal; null when the group did not refuse us. */
    @Nullable
    synchronized Reason reason(@Nullable final String chatId)
    {
        final String key = key(chatId);
        final Run run = key == null ? null : runs.get(key);
        return run == null ? null : run.reason;
    }

    /** We are in, the group is left, the person asked for it again, or an invitation to it was taken. */
    synchronized void forget(@Nullable final String chatId)
    {
        final String key = key(chatId);
        if (key != null)
        {
            runs.remove(key);
        }
    }

    /** Every record goes: another profile, or another tox session. */
    synchronized void clear()
    {
        runs.clear();
    }
}
