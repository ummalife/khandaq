package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md section 10.2): the founder's word on an admin's phone. A skeleton: its
 * rules are not here yet.
 */
final class GroupFounderWord
{
    /** A word is asked about by member proof, and stands on its contact's yes within this long (rule 51). */
    static final long CHECK_MS = GroupModerationRules.WORD_CHECK_SECONDS * 1000L;
    /** A change of role asked of the founder waits this long for its answer (rule 52). */
    static final long ANSWER_MS = GroupModerationRules.ROLE_ANSWER_SECONDS * 1000L;
    /** A word waits for its group's founder this long at most (rule 51). */
    static final long WAIT_MS = 10L * 60L * 1000L;

    /** What a change of role asked of the founder came to (rule 52). */
    enum Outcome
    {
        DONE,
        NOT_HERE,
        FAILED,
        NO_ANSWER
    }

    /** Told once, on the main thread. */
    interface Answer
    {
        void answered(Outcome outcome);
    }

    /** What the word needs of the app: toxcore, its thread, its clock and the main thread. */
    interface Platform
    {
        @Nullable
        String friendKey(long friendNumber);

        long friendNumber(String contactKey);

        boolean send(long friendNumber, byte[] packet);

        long groupNumber(String groupId);

        @Nullable
        String founderKey(long groupNumber);

        long nonce();

        void run(Runnable task);

        Runnable schedule(Runnable task, long delayMs);

        void main(Runnable task);
    }

    GroupFounderWord(final Platform platform)
    {
    }

    static void use(@Nullable final GroupFounderWord word)
    {
    }

    static boolean onPacket(final long friendNumber, @Nullable final byte[] data, final long length)
    {
        throw notYet("rule 51");
    }

    static void answered(final String contact, final byte[] subject, final boolean yes)
    {
        throw notYet("rule 51");
    }

    static void contactWent(@Nullable final String contact)
    {
        throw notYet("rule 51");
    }

    static void peerCame(final long groupNumber)
    {
        throw notYet("rule 51");
    }

    static void groupGone(@Nullable final String groupId)
    {
        throw notYet("rule 51");
    }

    static void forgetAll()
    {
        throw notYet("rule 51");
    }

    static boolean stands(@Nullable final String groupId)
    {
        throw notYet("rule 52");
    }

    static void ask(final String groupId, final String memberKey, final int role, final Answer answer)
    {
        throw notYet("rule 52");
    }

    private static UnsupportedOperationException notYet(final String rule)
    {
        return new UnsupportedOperationException(rule + " is not here yet");
    }
}
