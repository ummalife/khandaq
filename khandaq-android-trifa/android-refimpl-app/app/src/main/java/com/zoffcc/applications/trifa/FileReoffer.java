package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (inbox #106, task 14): asking a person for a file again, docs/LARGE-FILES.md section 10. The ask is a
 * friend lossless packet, A4 4B 51 01 and the Tox file id, 36 bytes (packet); the sender offers the file again under
 * its id only when serves says so and its Budget of that person allows it; the asker keeps its asks of each person in
 * Asks. No Android here: FileReofferTest runs it against the vectors the clients share.
 */
final class FileReoffer
{
    static final int PKT_REOFFER = 164;
    static final long FILE_GAP_MS = 60_000L;
    static final long WINDOW_MS = 10L * 60L * 1000L;
    static final int WINDOW_MAX = 8;
    static final long WAIT_MS = 30_000L;
    static final int FILE_ID_LENGTH = 32;
    static final int LENGTH = 4 + FILE_ID_LENGTH;
    private static final byte VERSION = 0x01;

    private FileReoffer()
    {
    }

    /** The ask for the file of this Tox file id (32 bytes); null for another id. */
    @Nullable
    static byte[] packet(@Nullable final byte[] fileId)
    {
        if (fileId == null || fileId.length != FILE_ID_LENGTH)
        {
            return null;
        }
        final byte[] packet = new byte[LENGTH];
        packet[0] = (byte) PKT_REOFFER;
        packet[1] = 'K';
        packet[2] = 'Q';
        packet[3] = VERSION;
        System.arraycopy(fileId, 0, packet, 4, FILE_ID_LENGTH);
        return packet;
    }

    /** The Tox file id an ask names; null for any other packet (another length, id, mark or version). */
    @Nullable
    static byte[] parse(@Nullable final byte[] data, final long length)
    {
        if (data == null || length != LENGTH || data.length < LENGTH || data[0] != (byte) PKT_REOFFER
            || data[1] != 'K' || data[2] != 'Q' || data[3] != VERSION)
        {
            return null;
        }
        final byte[] fileId = new byte[FILE_ID_LENGTH];
        System.arraycopy(data, 4, fileId, 0, FILE_ID_LENGTH);
        return fileId;
    }

    /**
     * Whether the sender offers the file again: one it offered to that person, still at its path as it went (its size
     * and its last change), not one it cancelled itself, to a person still its friend and not blocked, and not one
     * whose message it deleted from its own history.
     */
    static boolean serves(final boolean offeredToThem, final boolean here, final boolean same,
                          final boolean cancelledHere, final boolean friendNotBlocked, final boolean deletedHere)
    {
        return offeredToThem && here && same && !cancelledHere && friendNotBlocked && !deletedHere;
    }

    /**
     * The asks of one person the sender answers: one file once in FILE_GAP_MS at most, and WINDOW_MAX asks in
     * WINDOW_MS in all. Times of a steady clock.
     */
    static final class Budget
    {
        private final Map<String, Long> lastByFile = new HashMap<>();
        private final ArrayDeque<Long> answered = new ArrayDeque<>();

        /** Whether the ask for the file of this key at nowMs is answered; one that is is counted. */
        synchronized boolean answer(final String fileKey, final long nowMs)
        {
            while (!answered.isEmpty() && answered.peekFirst() <= nowMs - WINDOW_MS)
            {
                answered.pollFirst();
            }
            final Long last = lastByFile.get(fileKey);
            if ((last != null && nowMs - last < FILE_GAP_MS) || answered.size() >= WINDOW_MAX)
            {
                return false;
            }
            // A bound that changes no answer: a file answered a gap ago or more is free again anyway.
            if (lastByFile.size() > 256)
            {
                final Iterator<Map.Entry<String, Long>> it = lastByFile.entrySet().iterator();
                while (it.hasNext())
                {
                    if (nowMs - it.next().getValue() >= FILE_GAP_MS)
                    {
                        it.remove();
                    }
                }
            }
            lastByFile.put(fileKey, nowMs);
            answered.addLast(nowMs);
            return true;
        }
    }

    /**
     * The files of one person asked for again, by the key of their Tox file id, on the asker's side: each ask goes
     * while the person is online (due, then went), at once or once they are back. One that no offer answered within
     * WAIT_MS of its ask is said once (unanswered), and an offer of it later is still taken (take). A tap on one asked
     * for already asks once more; past LIMIT asks the oldest goes.
     */
    static final class Asks
    {
        static final int LIMIT = 64;

        private static final class Ask
        {
            final String fileKey;
            long askedMs = -1L;
            boolean told = false;

            Ask(final String fileKey)
            {
                this.fileKey = fileKey;
            }
        }

        private final List<Ask> asks = new ArrayList<>();

        synchronized void ask(final String fileKey)
        {
            for (final Ask kept : asks)
            {
                if (kept.fileKey.equals(fileKey))
                {
                    kept.askedMs = -1L;
                    kept.told = false;
                    return;
                }
            }
            if (asks.size() >= LIMIT)
            {
                asks.remove(0);
            }
            asks.add(new Ask(fileKey));
        }

        /** The files whose ask has yet to go. */
        synchronized List<String> due()
        {
            final List<String> keys = new ArrayList<>();
            for (final Ask kept : asks)
            {
                if (kept.askedMs < 0)
                {
                    keys.add(kept.fileKey);
                }
            }
            return keys;
        }

        /** The ask for this file went at nowMs. */
        synchronized void went(final String fileKey, final long nowMs)
        {
            for (final Ask kept : asks)
            {
                if (kept.fileKey.equals(fileKey))
                {
                    kept.askedMs = nowMs;
                    return;
                }
            }
        }

        /** The files whose ask no offer answered by nowMs, each once. */
        synchronized List<String> unanswered(final long nowMs)
        {
            final List<String> keys = new ArrayList<>();
            for (final Ask kept : asks)
            {
                if (kept.askedMs >= 0 && !kept.told && nowMs - kept.askedMs >= WAIT_MS)
                {
                    kept.told = true;
                    keys.add(kept.fileKey);
                }
            }
            return keys;
        }

        /** Whether this file was asked for; its ask ends. */
        synchronized boolean take(final String fileKey)
        {
            for (int i = 0; i < asks.size(); i++)
            {
                if (asks.get(i).fileKey.equals(fileKey))
                {
                    asks.remove(i);
                    return true;
                }
            }
            return false;
        }

        synchronized boolean isEmpty()
        {
            return asks.isEmpty();
        }
    }
}
