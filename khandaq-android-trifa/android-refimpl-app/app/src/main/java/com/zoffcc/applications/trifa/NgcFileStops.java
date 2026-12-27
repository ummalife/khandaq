package com.zoffcc.applications.trifa;

/** KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOPs of group files; its rules follow. */
final class NgcFileStops
{
    static final int FILES_MOST = 64;
    static final int MEMBERS_MOST = 512;
    static final int ANSWERS_MOST = 256;
    static final long ANSWER_GAP_MS = 5_000L;

    synchronized boolean stop(final String file, final String member)
    {
        return false;
    }

    synchronized boolean asks(final String file, final String member)
    {
        return false;
    }

    synchronized boolean has(final String file, final String member)
    {
        return false;
    }

    synchronized boolean any(final String file)
    {
        return false;
    }

    synchronized boolean mayAnswer(final String file, final String member, final long nowMs)
    {
        return false;
    }
}
