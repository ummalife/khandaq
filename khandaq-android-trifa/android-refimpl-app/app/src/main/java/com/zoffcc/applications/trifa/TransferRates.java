package com.zoffcc.applications.trifa;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 6): the speed and the time left of the files under way, as their
 * entries show them. One pass a file: it starts at the first bytes seen moving and ends when the file stops (paused,
 * waiting for its connection or a member, failed, done), so a resume starts a new one, as the speed of the old view,
 * counted from the start of the transfer, did not.
 *
 * <p>The speed is LargeFileRules.RateMeter: an average of samples a second apart. The bytes are seen when the entry is
 * drawn, at the ticks of its transfer (at most twice a second); the bytes between two looks count evenly for each whole
 * second between them, so a second with nothing is a sample of 0 and a look after a long gap is the mean of the gap.
 * The time left is LargeFileRules.etaSeconds, from 3 s into the pass and while the speed is above 0; a speed under
 * {@link #STILL_BYTES_PER_SECOND} counts as 0. An entry on screen is drawn again each second when no bytes come
 * (EntryRefresh), so its speed falls.
 *
 * <p>Keys are the caller's, one per file; thread-safe. At most {@link #KEPT} passes are kept, the least recently seen
 * going first.
 */
final class TransferRates
{
    static final TransferRates SHARED = new TransferRates();
    /** The files under way kept at once; more are rare, and a file let go starts a new pass when seen again. */
    static final int KEPT = 64;
    /** The seconds of one gap counted at most: after 30 samples of 0 a speed is 0.7^30, 0.002 % of what it was. */
    static final int MOST_SAMPLES_AT_ONCE = 30;
    /**
     * A speed under 1 kB/s is as good as 0 for the time left (section 6): a transfer that stalled has none, where its
     * falling speed made it grow for minutes. From 3.4 MB/s it goes in 23 s of nothing.
     */
    static final double STILL_BYTES_PER_SECOND = 1000.0;

    /** What a file under way shows. */
    static final class Figures
    {
        /** Bytes a second, 0 before the first second of a pass. */
        final double bytesPerSecond;
        /** Seconds left, or -1 while there is none to show. */
        final long etaSeconds;

        Figures(final double bytesPerSecond, final long etaSeconds)
        {
            this.bytesPerSecond = bytesPerSecond;
            this.etaSeconds = etaSeconds;
        }
    }

    private static final class Pass
    {
        final LargeFileRules.RateMeter meter = new LargeFileRules.RateMeter();
        final long startMs;
        long seenAtMs;
        long seenBytes;

        Pass(final long nowMs, final long doneBytes)
        {
            startMs = nowMs;
            seenAtMs = nowMs;
            seenBytes = doneBytes;
        }
    }

    private final Map<String, Pass> passes = new LinkedHashMap<String, Pass>(16, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Pass> eldest)
        {
            return size() > KEPT;
        }
    };

    /**
     * The file of {@code key} stands at {@code doneBytes} of {@code sizeBytes} at {@code nowMs} (a monotonic clock),
     * moving. A file seen for the first time, or again after it stopped, or with fewer bytes than before, starts a
     * pass.
     */
    synchronized Figures moving(final String key, final long nowMs, final long doneBytes, final long sizeBytes)
    {
        Pass pass = passes.get(key);
        if ((pass == null) || (doneBytes < pass.seenBytes) || (nowMs < pass.seenAtMs))
        {
            pass = new Pass(nowMs, doneBytes);
            passes.put(key, pass);
        }
        final long gapMs = nowMs - pass.seenAtMs;
        final long seconds = gapMs / 1000L;
        if (seconds >= 1L)
        {
            final long perSecond = Math.round((doneBytes - pass.seenBytes) * 1000.0 / gapMs);
            for (long i = Math.min(seconds, MOST_SAMPLES_AT_ONCE); i > 0L; i--)
            {
                pass.meter.sample(perSecond);
            }
            pass.seenAtMs = nowMs;
            pass.seenBytes = doneBytes;
        }
        final double rate = pass.meter.rate();
        final long eta = (rate < STILL_BYTES_PER_SECOND) ? -1L
                         : LargeFileRules.etaSeconds(sizeBytes, doneBytes, rate, (nowMs - pass.startMs) / 1000L);
        return new Figures(rate, eta);
    }

    /** The file of {@code key} stopped: its next bytes start a new pass, as a resume does. */
    synchronized void stopped(final String key)
    {
        passes.remove(key);
    }

    /**
     * The time left in words (section 6, words), from the texts of one language: "less than a minute", "5 min",
     * "1 h 30 min", "more than a day". AirFileEntry.etaText gives them from the resources, the JVM tests from the
     * files of the four languages.
     */
    static String etaText(final LargeFileRules.EtaWords words, final String lessThanMinute,
                          final IntFunction<String> minutes, final IntFunction<String> hours,
                          final String hoursMinutesFormat, final String moreThanDay)
    {
        switch (words.kind)
        {
            case LESS_THAN_MINUTE:
                return lessThanMinute;
            case MINUTES:
                return minutes.apply((int) words.minutes);
            case HOURS_MINUTES:
                return String.format(Locale.ROOT, hoursMinutesFormat, hours.apply((int) words.hours),
                                     minutes.apply((int) words.minutes));
            case MORE_THAN_DAY:
            default:
                return moreThanDay;
        }
    }

    /** The passes kept now. */
    synchronized int size()
    {
        return passes.size();
    }
}
