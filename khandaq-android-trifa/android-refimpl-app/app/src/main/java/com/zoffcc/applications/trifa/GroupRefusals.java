package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * KHANDAQ (parity GRP-05 and GRP-10, docs/GROUP-SETTINGS.md section 4): what the app does when the members of a group
 * do not let it in, over the records of {@link GroupJoinRefusals} and the steps of {@link GroupPasswordJoin}, as the
 * groups submanager of iOS and the core of the desktop do it.
 *
 * <ul>
 * <li>A refusal is never answered with a reconnect at once (rule 1). Before, Android reconnected the group at every
 * refusal and joined it by its ID four times in 25 s: a wrong password was sent without end, and the person was told
 * nothing. Now the group waits for its time ({@link #retryDue}); what reconnects a disconnected group (the
 * maintenance, an opened chat, an invitation asked of our friends) leaves it alone until then ({@link #holds}).</li>
 * <li>The person is told once for each reason (rule 4); Khandaq Community, joined by itself, is told nothing (rule
 * 5).</li>
 * <li>A refusal for the password offers Enter password where it can be given (rule 6): in a group this device never
 * synced, which loses nothing, and in a public one, joined again as a new member; a group by invitation only that
 * synced cannot be joined by its ID. Enter password leaves the instance and joins the group by its ID with the
 * password (rule 9.3).</li>
 * </ul>
 *
 * <p>toxcore and the screens are behind {@link Core}, so the rules run in a test without a Tox.
 */
final class GroupRefusals
{
    /** What the rules ask of toxcore and of the screens; HelperGroup's in the app. */
    interface Core
    {
        /** One monotonic clock in milliseconds. */
        long nowMs();

        /** toxcore holds an instance of the group. */
        boolean inTox(String chatId);

        /** This device has the group's shared state (toxcore gives its name then). */
        boolean synced(String chatId);

        /** toxcore says the group is public; a group never synced goes by what its row says. */
        boolean isPublic(String chatId);

        boolean community(String chatId);

        /** The group is still ours to bring back: it has its row and was not left. */
        boolean wanted(String chatId);

        void reconnect(String chatId);

        /** An invitation asked of our friends would be taken by itself only to be refused too. */
        void dropAssistedJoin(String chatId);

        /** The person is told why the members do not let us in. */
        void tell(String chatId, GroupJoinRefusals.Reason reason);

        /** {@link #retryDue} runs after {@code delayMs}; a later call replaces an earlier one. */
        void schedule(long delayMs);

        /** toxcore leaves its instance of the group, with no notice: nobody let us in. */
        void leave(String chatId);

        /** The group is joined by its ID with {@code password}, as the person asked (no join by itself). */
        void joinById(String chatId, String password);
    }

    static final GroupJoinRefusals RUNS = new GroupJoinRefusals();

    private GroupRefusals()
    {
    }

    /** toxcore's tox_group_join_fail_cb, for the group of {@code chatId}. */
    static void refused(final Core core, @Nullable final String chatId, final int failType)
    {
        if (chatId == null || chatId.isEmpty())
        {
            return;
        }
        final GroupJoinRefusals.Reason reason = GroupJoinRefusals.reasonOf(failType);
        if (reason != GroupJoinRefusals.Reason.UNKNOWN)
        {
            core.dropAssistedJoin(chatId);
        }
        // A member: the group has its shared state; a group joined by its ID, or by an invitation, has none until a
        // member gave it.
        final boolean told = RUNS.note(chatId, reason, core.synced(chatId), core.nowMs());
        // 9.2: refused for its password, the password kept is dropped, a join that waited waits no more, and Enter
        // password is offered.
        GroupPasswordJoin.refusedIn(chatId, reason == GroupJoinRefusals.Reason.INVALID_PASSWORD);
        schedule(core);
        if (told && !core.community(chatId))
        {
            core.tell(chatId, reason);
        }
    }

    /** The refused groups whose time came are asked again; one that is not ours any more is forgotten. */
    static void retryDue(final Core core)
    {
        final List<String> due = RUNS.takeDue(core.nowMs());
        for (final String chatId : due)
        {
            if (!core.wanted(chatId) || !core.inTox(chatId))
            {
                RUNS.forget(chatId);
                continue;
            }
            core.reconnect(chatId);
        }
        schedule(core);
    }

    private static void schedule(final Core core)
    {
        final long next = RUNS.nextDueMs();
        if (next >= 0)
        {
            core.schedule(Math.max(0L, next - core.nowMs()) + 100L);
        }
    }

    /** Whether the group is not reconnected, nor asked of our friends, by itself now: it is asked again in its time. */
    static boolean holds(@Nullable final String chatId)
    {
        return RUNS.holds(chatId);
    }

    /** Whether anything of a refusal or an invitation is kept for the group. */
    static boolean holdsAnything(@Nullable final String chatId)
    {
        return RUNS.holds(chatId) || GroupPasswordJoin.keeps(chatId);
    }

    /** They let us in: a refusal from now on is said again, and nothing of the invitation is kept (rule 7; 2.6). */
    static void connected(@Nullable final String chatId)
    {
        RUNS.forget(chatId);
        GroupPasswordJoin.forget(chatId);
    }

    /** The group is left: it is not asked again, and nothing of its invitation or its password is kept. */
    static void left(@Nullable final String chatId)
    {
        RUNS.forget(chatId);
        GroupPasswordJoin.forget(chatId);
        GroupPasswordJoin.forgetSetHere(chatId);
    }

    /** The person asked for the group again, or an invitation to it was taken: a refusal from before is said again. */
    static void askedAgain(@Nullable final String chatId)
    {
        RUNS.forget(chatId);
    }

    /** Rule 6: Enter password is offered for the group. */
    static boolean offersPasswordEntry(final Core core, @Nullable final String chatId)
    {
        if (chatId == null || !GroupPasswordJoin.asksFor(chatId))
        {
            return false;
        }
        return !core.synced(chatId) || core.isPublic(chatId);
    }

    /** Rule 6: Enter password joins a group this device is in as a new member; the person is told so before. */
    static boolean rejoinsAsNewMember(final Core core, @Nullable final String chatId)
    {
        return chatId != null && core.synced(chatId);
    }

    /**
     * Enter password (9.3): refused as typed (empty, or past 32 bytes), or the instance is left and the group joined by
     * its ID with the password, which is kept for the invitation that join waits for.
     */
    static GroupPasswordJoin.Step enterPassword(final Core core, @Nullable final String chatId,
                                                @Nullable final String typed)
    {
        if (!offersPasswordEntry(core, chatId))
        {
            return new GroupPasswordJoin.Step(
                    java.util.Collections.singletonList(GroupPasswordJoin.REFUSE_EMPTY), null);
        }
        final GroupPasswordJoin.Step step = GroupPasswordJoin.enterFor(chatId, typed);
        if (!step.has(GroupPasswordJoin.JOIN_BY_ID))
        {
            return step;
        }
        RUNS.forget(chatId);
        if (core.inTox(chatId))
        {
            core.leave(chatId);
        }
        core.joinById(chatId, step.password);
        return step;
    }
}
