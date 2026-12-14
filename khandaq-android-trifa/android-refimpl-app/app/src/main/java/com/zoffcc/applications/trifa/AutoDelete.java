package com.zoffcc.applications.trifa;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * KHANDAQ (task 31, 13.12.2026): the rules of auto-delete (docs/AUTO-DELETE.md), as tools/auto-delete states them:
 * the periods and their names, the three packets, the timer of a chat with a person and how two changes settle, our
 * own timer in a group, the end of a message, which of two ends a device keeps, the ends a member sends again to one
 * who joins, the time left, and the default timer of a chat that begins.
 *
 * <p>Pure logic, no Android and no database: AutoDeleteVectorsTest runs every case of
 * tools/auto-delete/auto_delete_vectors.json against it. Times are Unix milliseconds unless named seconds; an end of 0
 * is none (the message never goes by a timer).
 */
final class AutoDelete
{
    static final long MINUTE = 60L;
    static final long HOUR = 60L * MINUTE;
    static final long DAY = 24L * HOUR;
    static final long WEEK = 7L * DAY;
    /** A month is 31 days (section 15): "1 month" never ends before the same day of the next month. */
    static final long MONTH = 31L * DAY;
    static final long YEAR = 365L * DAY;
    static final long MIN_PERIOD = MINUTE;
    static final long MAX_PERIOD = YEAR;

    /** The first page of the choices, in order: Off, 1 hour, 1 day, 1 week, 1 month (section 1). */
    static final long[] OFFERED = {0L, HOUR, DAY, WEEK, MONTH};
    /** Other period: 2, 3, 6 and 12 hours, 2 to 6 days, 2 and 3 weeks, 2 to 11 months, 1 year. */
    static final long[] OTHER = {2L * HOUR, 3L * HOUR, 6L * HOUR, 12L * HOUR, 2L * DAY, 3L * DAY, 4L * DAY, 5L * DAY,
                                 6L * DAY, 2L * WEEK, 3L * WEEK, 2L * MONTH, 3L * MONTH, 4L * MONTH, 5L * MONTH,
                                 6L * MONTH, 7L * MONTH, 8L * MONTH, 9L * MONTH, 10L * MONTH, 11L * MONTH, YEAR};

    /** A served message, or one whose end goes again, has more than this left (sections 6 and 8). */
    static final long SERVE_MARGIN_MS = 60_000L;
    /** The changes of a chat with a person a device keeps, for the messages that come without an end. */
    static final int KEPT_CHANGES = 16;
    /** The ends of our own messages of a group sent again to a member who joins: the newest 32 of 7 days. */
    static final int RESEND_MOST = 32;
    static final long RESEND_WINDOW_MS = 7L * DAY * 1000L;
    /** A contact online this long after our change went, without an answer, does not support auto-delete. */
    static final long UNCONFIRMED_AFTER_MS = 60_000L;

    /** Friend custom lossless packet ids (DESIGN-contact-ids.md, "Why 161"). */
    static final int PKT_TIMER = 165;
    static final int PKT_END = 166;
    /** The NGC custom packet id under version 2 (DESIGN-ngc-signed-history-sync.md 5.1). */
    static final byte NGC_PKT_END = 0x68;
    static final int TIMER_LENGTH = 21;
    static final int END_LENGTH = 49;
    static final int GROUP_END_LENGTH = 85;
    static final int KIND_TEXT = 1;
    static final int KIND_FILE = 2;
    /** In 02 68 only: a private text of a group, named by the id its author gave it (section 6, rules 2 and 3a). */
    static final int KIND_PRIVATE = 3;
    /** An end of kind 3 names a private text of its author that came at most this long before it (rule 3a). */
    static final long PRIVATE_BIND_MS = 60_000L;
    /**
     * How long before or after a row of a serve was stored here the relayed end of that row may come from the member
     * who served it (section 8, rule 1; version 2.1).
     */
    static final long RELAY_WINDOW_MS = 60_000L;

    private static final byte MAGIC_1 = 'K';
    private static final byte MAGIC_2 = 'Q';
    private static final byte PERSON_VERSION = 1;
    private static final byte GROUP_VERSION = 2;
    private static final byte[] NGC_MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    private static final int FLAG_BY_RECEIVER = 0x01;
    private static final int FLAG_DEFAULT = 0x02;
    private static final int ANCHOR = 32;

    // The keys of the service lines (sections 5.1 and 5.2).
    static final String OUR_SET = "ourSet";
    static final String OUR_OFF = "ourOff";
    static final String OUR_DEFAULT = "ourDefault";
    static final String THEIR_SET = "theirSet";
    static final String THEIR_OFF = "theirOff";
    static final String THEIR_DEFAULT = "theirDefault";
    static final String OWN_SET = "ownSet";
    static final String OWN_OFF = "ownOff";
    static final String OWN_DEFAULT = "ownDefault";

    private AutoDelete()
    {
    }

    // =============================================================================================
    // Periods (section 1)
    // =============================================================================================

    /** A period a packet may carry: whole minutes from 1 minute to 365 days. */
    static boolean validPeriod(final long seconds)
    {
        return seconds >= MIN_PERIOD && seconds <= MAX_PERIOD && seconds % MINUTE == 0;
    }

    /** A period's name: off, or a count of the largest unit that measures it exactly. */
    static final class Name
    {
        static final String OFF = "off";
        static final String MINUTE = "minute";
        static final String HOUR = "hour";
        static final String DAY = "day";
        static final String WEEK = "week";
        static final String MONTH = "month";
        static final String YEAR = "year";

        final String unit;
        final long count;

        Name(final String unit, final long count)
        {
            this.unit = unit;
            this.count = count;
        }

        @Override
        public boolean equals(final Object o)
        {
            return o instanceof Name && ((Name) o).unit.equals(unit) && ((Name) o).count == count;
        }

        @Override
        public int hashCode()
        {
            return unit.hashCode() * 31 + Long.hashCode(count);
        }

        @Override
        public String toString()
        {
            return count + " " + unit;
        }
    }

    static Name name(final long seconds)
    {
        if (seconds == 0)
        {
            return new Name(Name.OFF, 0);
        }
        if (seconds % DAY == 0)
        {
            final long days = seconds / DAY;
            if (days == 365)
            {
                return new Name(Name.YEAR, 1);
            }
            if (days % 31 == 0)
            {
                return new Name(Name.MONTH, days / 31);
            }
            if (days % 7 == 0)
            {
                return new Name(Name.WEEK, days / 7);
            }
            return new Name(Name.DAY, days);
        }
        if (seconds % HOUR == 0)
        {
            return new Name(Name.HOUR, seconds / HOUR);
        }
        return new Name(Name.MINUTE, seconds / MINUTE);
    }

    /** The time left, for the line under the menu (section 9): whole days, else hours, else minutes, at least 1. */
    static Name remaining(final long expiresMs, final long nowMs)
    {
        final long left = (expiresMs - nowMs) / 1000L;
        if (left >= DAY)
        {
            return new Name(Name.DAY, left / DAY);
        }
        if (left >= HOUR)
        {
            return new Name(Name.HOUR, left / HOUR);
        }
        return new Name(Name.MINUTE, Math.max(1L, left / MINUTE));
    }

    // =============================================================================================
    // Packets (section 4)
    // =============================================================================================

    /** A packet 165 as read: the change it names, its changer seen from the side that reads it. */
    static final class TimerPacket
    {
        final long period;
        final long version;
        final long atMs;
        final boolean byReceiver;
        final boolean byDefault;

        TimerPacket(final long period, final long version, final long atMs, final boolean byReceiver,
                    final boolean byDefault)
        {
            this.period = period;
            this.version = version;
            this.atMs = atMs;
            this.byReceiver = byReceiver;
            this.byDefault = byDefault;
        }
    }

    /** An end as a packet carries it (166, or 02 68 with its author). */
    static final class EndPacket
    {
        final int kind;
        final byte[] anchor;
        final byte[] author;
        final long sentSeconds;
        final long period;

        EndPacket(final int kind, final byte[] anchor, final byte[] author, final long sentSeconds,
                  final long period)
        {
            this.kind = kind;
            this.anchor = anchor;
            this.author = author;
            this.sentSeconds = sentSeconds;
            this.period = period;
        }

        String anchorHex()
        {
            return hex(anchor);
        }

        String authorHex()
        {
            return author == null ? null : hex(author);
        }
    }

    static byte[] timerPacket(final long period, final long version, final long atMs, final boolean byReceiver,
                              final boolean byDefault)
    {
        final ByteBuffer b = ByteBuffer.allocate(TIMER_LENGTH);
        b.put((byte) PKT_TIMER).put(MAGIC_1).put(MAGIC_2).put(PERSON_VERSION);
        b.putInt((int) period).putInt((int) version).putLong(atMs);
        b.put((byte) ((byReceiver ? FLAG_BY_RECEIVER : 0) | (byDefault ? FLAG_DEFAULT : 0)));
        return b.array();
    }

    /** The packet 165 this device sends for the timer it holds (on each connection, and as an answer). */
    static byte[] timerPacket(final Timer held)
    {
        return timerPacket(held.period, held.version, held.atMs, held.changer == Timer.THEM, held.byDefault);
    }

    static TimerPacket readTimer(final byte[] data, final int length)
    {
        if (data == null || length != TIMER_LENGTH || data.length < TIMER_LENGTH || (data[0] & 0xFF) != PKT_TIMER
            || data[1] != MAGIC_1 || data[2] != MAGIC_2 || data[3] != PERSON_VERSION)
        {
            return null;
        }
        final ByteBuffer b = ByteBuffer.wrap(data, 4, TIMER_LENGTH - 4);
        final long period = b.getInt() & 0xFFFFFFFFL;
        final long version = b.getInt() & 0xFFFFFFFFL;
        final long atMs = b.getLong();
        final int flags = b.get() & 0xFF;
        if ((period != 0 && !validPeriod(period)) || version == 0 || atMs == 0)
        {
            return null;
        }
        return new TimerPacket(period, version, atMs, (flags & FLAG_BY_RECEIVER) != 0, (flags & FLAG_DEFAULT) != 0);
    }

    static byte[] endPacket(final int kind, final byte[] anchor, final long sentSeconds, final long period)
    {
        final ByteBuffer b = ByteBuffer.allocate(END_LENGTH);
        b.put((byte) PKT_END).put(MAGIC_1).put(MAGIC_2).put(PERSON_VERSION).put((byte) kind);
        b.put(anchor, 0, ANCHOR).putLong(sentSeconds).putInt((int) period);
        return b.array();
    }

    static EndPacket readEnd(final byte[] data, final int length)
    {
        if (data == null || length != END_LENGTH || data.length < END_LENGTH || (data[0] & 0xFF) != PKT_END
            || data[1] != MAGIC_1 || data[2] != MAGIC_2 || data[3] != PERSON_VERSION)
        {
            return null;
        }
        final int kind = data[4] & 0xFF;
        final byte[] anchor = Arrays.copyOfRange(data, 5, 5 + ANCHOR);
        final ByteBuffer b = ByteBuffer.wrap(data, 5 + ANCHOR, 12);
        final long sent = b.getLong();
        final long period = b.getInt() & 0xFFFFFFFFL;
        if ((kind != KIND_TEXT && kind != KIND_FILE) || isZero(anchor, 0, ANCHOR) || sent <= 0 || !validPeriod(period))
        {
            return null;
        }
        return new EndPacket(kind, anchor, null, sent, period);
    }

    static byte[] groupEndPacket(final int kind, final byte[] anchor, final byte[] author, final long sentSeconds,
                                 final long period)
    {
        final ByteBuffer b = ByteBuffer.allocate(GROUP_END_LENGTH);
        b.put(NGC_MAGIC).put(GROUP_VERSION).put(NGC_PKT_END).put((byte) kind);
        b.put(anchor, 0, ANCHOR).put(author, 0, ANCHOR).putLong(sentSeconds).putInt((int) period);
        return b.array();
    }

    static EndPacket readGroupEnd(final byte[] data, final int length)
    {
        if (data == null || length != GROUP_END_LENGTH || data.length < GROUP_END_LENGTH
            || !Arrays.equals(Arrays.copyOfRange(data, 0, 6), NGC_MAGIC) || data[6] != GROUP_VERSION
            || data[7] != NGC_PKT_END)
        {
            return null;
        }
        final int kind = data[8] & 0xFF;
        final byte[] anchor = Arrays.copyOfRange(data, 9, 9 + ANCHOR);
        final byte[] author = Arrays.copyOfRange(data, 9 + ANCHOR, 9 + 2 * ANCHOR);
        final ByteBuffer b = ByteBuffer.wrap(data, 9 + 2 * ANCHOR, 12);
        final long sent = b.getLong();
        final long period = b.getInt() & 0xFFFFFFFFL;
        if ((kind != KIND_TEXT && kind != KIND_FILE && kind != KIND_PRIVATE) || isZero(author, 0, ANCHOR) || sent <= 0
            || !validPeriod(period) || isZero(anchor, 0, ANCHOR))
        {
            return null;
        }
        if ((kind == KIND_TEXT || kind == KIND_PRIVATE) && !isZero(anchor, 4, ANCHOR - 4))
        {
            return null;
        }
        return new EndPacket(kind, anchor, author, sent, period);
    }

    /**
     * The id the author of a private text of a group gives it (section 6, rule 2): toxcore gives it none. 4 random
     * bytes, never all zero.
     */
    static long newPrivateId(final Random random)
    {
        long id;
        do
        {
            id = random.nextInt() & 0xFFFFFFFFL;
        }
        while (id == 0);
        return id;
    }

    /** A private text of a group an author sent us, as rule 3a weighs it: when it came here, and its anchor if any. */
    static final class PrivateText
    {
        final long arrivedMs;
        final String anchorHex;

        PrivateText(final long arrivedMs, final String anchorHex)
        {
            this.arrivedMs = arrivedMs;
            this.anchorHex = anchorHex;
        }
    }

    /**
     * Which private text of its author an end of kind 3 names (section 6, rule 3a): the one its anchor names; else the
     * newest without an anchor that came at most 60 s before it, which then takes the anchor; else none (-1), and the
     * end is dropped. {@code texts} in the order they came. Only an end that came privately and first hand.
     */
    static int bindPrivate(final List<PrivateText> texts, final String anchorHex, final long arrivedMs,
                           final boolean privately, final boolean firstHand)
    {
        if (!privately || !firstHand)
        {
            return -1;
        }
        for (int i = 0; i < texts.size(); i++)
        {
            if (anchorHex.equalsIgnoreCase(texts.get(i).anchorHex))
            {
                return i;
            }
        }
        int best = -1;
        for (int i = 0; i < texts.size(); i++)
        {
            final PrivateText t = texts.get(i);
            if (t.anchorHex == null && t.arrivedMs >= arrivedMs - PRIVATE_BIND_MS && t.arrivedMs <= arrivedMs
                && (best < 0 || t.arrivedMs >= texts.get(best).arrivedMs))
            {
                best = i;
            }
        }
        return best;
    }

    /**
     * Whether a device takes an end of a group from the member {@code senderKey} for a row of {@code authorKey}
     * (section 8, rule 1; version 2.1): the author's own (first hand) always; a relayed one only privately, from the
     * member whose serve stored that row here ({@code servedByKey}, null for a row that came otherwise), at most 60 s
     * before or after {@code storedMs}.
     */
    static boolean takesGroupEnd(final String senderKey, final String authorKey, final boolean privately,
                                 final long arrivedMs, final String servedByKey, final long storedMs)
    {
        if (senderKey == null || authorKey == null || senderKey.isEmpty() || authorKey.isEmpty())
        {
            return false;
        }
        if (senderKey.equalsIgnoreCase(authorKey))
        {
            return true;
        }
        if (!privately || servedByKey == null || servedByKey.isEmpty() || !servedByKey.equalsIgnoreCase(senderKey))
        {
            return false;
        }
        return Math.abs(arrivedMs - storedMs) <= RELAY_WINDOW_MS;
    }

    /** A group text is named by its message id, big-endian, then 28 zero bytes (docs/PUSH_PREVIEWS.md). */
    static byte[] textAnchor(final long messageId)
    {
        return ByteBuffer.allocate(ANCHOR).putInt((int) messageId).array();
    }

    // =============================================================================================
    // Who may have a timer (section 2)
    // =============================================================================================

    static final String ROLE_OBSERVER = "observer";

    /** Whether the chat's info offers a timer: in a group, our own, to every member who may write. */
    static boolean offersTimer(final boolean person, final boolean saved, final boolean community,
                               final boolean contact, final boolean blocked, final boolean member, final String role)
    {
        if (saved || community)
        {
            return false;
        }
        if (person)
        {
            return contact && !blocked;
        }
        return member && !ROLE_OBSERVER.equals(role);
    }

    // =============================================================================================
    // The timer of a chat with a person (section 5.1)
    // =============================================================================================

    /** The timer a device holds for a chat with a person: the change it took last. */
    static final class Timer
    {
        static final int NOBODY = 0;
        static final int ME = 1;
        static final int THEM = 2;
        static final Timer NONE = new Timer(0, 0, NOBODY, 0, false);

        final long period;
        final long version;
        final int changer;
        final long atMs;
        final boolean byDefault;

        Timer(final long period, final long version, final int changer, final long atMs, final boolean byDefault)
        {
            this.period = period;
            this.version = version;
            this.changer = changer;
            this.atMs = atMs;
            this.byDefault = byDefault;
        }

        boolean on()
        {
            return period > 0;
        }

        @Override
        public boolean equals(final Object o)
        {
            if (!(o instanceof Timer))
            {
                return false;
            }
            final Timer t = (Timer) o;
            return t.period == period && t.version == version && t.changer == changer && t.atMs == atMs
                   && t.byDefault == byDefault;
        }

        @Override
        public int hashCode()
        {
            return Arrays.hashCode(new long[]{period, version, changer, atMs, byDefault ? 1 : 0});
        }

        @Override
        public String toString()
        {
            return String.format(Locale.ROOT, "Timer{period=%d, version=%d, changer=%d, at=%d, default=%b}", period,
                                 version, changer, atMs, byDefault);
        }
    }

    /** What taking a packet 165, or making a change, comes to. */
    static final class Outcome
    {
        final Timer held;
        /** The key of the service line, or null for none. */
        final String line;
        /** Whether this device sends the timer it holds now (an answer, or a change of ours). */
        final boolean sends;
        /** Whether the contact holds what we hold; null when the packet said nothing of it. */
        final Boolean confirmed;

        Outcome(final Timer held, final String line, final boolean sends, final Boolean confirmed)
        {
            this.held = held;
            this.line = line;
            this.sends = sends;
            this.confirmed = confirmed;
        }
    }

    static String lineOf(final long period, final boolean byDefault, final boolean ours)
    {
        if (ours)
        {
            return period == 0 ? OUR_OFF : (byDefault ? OUR_DEFAULT : OUR_SET);
        }
        return period == 0 ? THEIR_OFF : (byDefault ? THEIR_DEFAULT : THEIR_SET);
    }

    /** One change: the same version, changer and time. */
    static boolean sameChange(final Timer a, final Timer b)
    {
        return a.version == b.version && a.changer == b.changer && a.atMs == b.atMs;
    }

    /**
     * Whether a change wins over the one held: the higher version; at one version the later time; at one time the
     * lower key of its changer. meKeyLower: our key is the lower of the two.
     */
    static boolean wins(final Timer candidate, final Timer held, final boolean meKeyLower)
    {
        if (held.version == 0)
        {
            return true;
        }
        if (candidate.version != held.version)
        {
            return candidate.version > held.version;
        }
        if (candidate.atMs != held.atMs)
        {
            return candidate.atMs > held.atMs;
        }
        return candidate.changer != held.changer && ((candidate.changer == Timer.ME) == meKeyLower);
    }

    /** A change made on this device. */
    static Outcome set(final Timer held, final long period, final long nowMs, final boolean byDefault)
    {
        if ((held.version == 0 && period == 0) || (held.version > 0 && period == held.period))
        {
            return new Outcome(held, null, false, null);
        }
        final Timer made = new Timer(period, held.version + 1, Timer.ME, nowMs, byDefault);
        return new Outcome(made, lineOf(period, byDefault, true), true, Boolean.FALSE);
    }

    /** A packet 165 from the contact. */
    static Outcome take(final Timer held, final byte[] data, final int length, final boolean meKeyLower)
    {
        final TimerPacket read = readTimer(data, length);
        if (read == null)
        {
            return new Outcome(held, null, false, null);
        }
        final Timer candidate = new Timer(read.period, read.version, read.byReceiver ? Timer.ME : Timer.THEM,
                                          read.atMs, read.byDefault);
        if (sameChange(candidate, held))
        {
            if (candidate.period != held.period)
            {
                return new Outcome(held, null, false, null);
            }
            return new Outcome(held, null, false, Boolean.TRUE);
        }
        if (wins(candidate, held, meKeyLower))
        {
            return new Outcome(candidate, lineOf(candidate.period, candidate.byDefault, candidate.changer == Timer.ME),
                               true, Boolean.TRUE);
        }
        return new Outcome(held, null, true, Boolean.FALSE);
    }

    // =============================================================================================
    // Our own timer in a group (section 5.2)
    // =============================================================================================

    /** The line of a change of our own timer in a group, on this device only; null when nothing changes. */
    static String ownLine(final long heldPeriod, final long period, final boolean byDefault)
    {
        if (period == heldPeriod)
        {
            return null;
        }
        return period == 0 ? OWN_OFF : (byDefault ? OWN_DEFAULT : OWN_SET);
    }

    // =============================================================================================
    // When a message goes (section 6)
    // =============================================================================================

    /** A change a device keeps, for the messages of a chat with a person that come without an end. */
    static final class Change
    {
        final long version;
        final long period;
        final long atMs;
        /** Who made it ({@link Timer#ME}, {@link Timer#THEM}; {@link Timer#NOBODY} when not kept), for the backup. */
        final int changer;
        final boolean byDefault;

        Change(final long version, final long period, final long atMs)
        {
            this(version, period, atMs, Timer.NOBODY, false);
        }

        Change(final long version, final long period, final long atMs, final int changer, final boolean byDefault)
        {
            this.version = version;
            this.period = period;
            this.atMs = atMs;
            this.changer = changer;
            this.byDefault = byDefault;
        }
    }

    /** The period of a message without an end: of the change of the highest version made at or before its time. */
    static long periodAt(final List<Change> changes, final long timeMs)
    {
        Change best = null;
        if (changes != null)
        {
            for (final Change c : changes)
            {
                if (c.atMs <= timeMs && (best == null || c.version > best.version))
                {
                    best = c;
                }
            }
        }
        return best == null ? 0L : best.period;
    }

    /** The changes kept after one more is taken: the newest KEPT_CHANGES by version. */
    static List<Change> keep(final List<Change> changes, final Change taken)
    {
        final List<Change> all = new ArrayList<>(changes == null ? Collections.emptyList() : changes);
        all.add(taken);
        all.sort(Comparator.comparingLong((Change c) -> c.version).thenComparingLong(c -> c.atMs));
        return new ArrayList<>(all.subList(Math.max(0, all.size() - KEPT_CHANGES), all.size()));
    }

    /**
     * The end of a message of a chat with a person (Unix ms; 0: none). An end its packet carried counts from its
     * sending, never longer here than the period from its arrival; without one, the kept changes decide.
     */
    static long personEnd(final boolean ours, final long timeMs, final long arrivedMs, final EndPacket end,
                          final List<Change> changes)
    {
        if (end != null)
        {
            final long from = ours ? end.sentSeconds * 1000L : Math.min(end.sentSeconds * 1000L, arrivedMs);
            return from + end.period * 1000L;
        }
        final long period = periodAt(changes, timeMs);
        if (period == 0)
        {
            return 0L;
        }
        return (ours ? timeMs : Math.min(timeMs, arrivedMs)) + period * 1000L;
    }

    /** The end of a message of a group: only the one its author gave it (0: none, it never goes). */
    static long groupEnd(final boolean ours, final long arrivedMs, final EndPacket end)
    {
        if (end == null)
        {
            return 0L;
        }
        final long from = ours ? end.sentSeconds * 1000L : Math.min(end.sentSeconds * 1000L, arrivedMs);
        return from + end.period * 1000L;
    }

    /** Whether a device keeps a message: it has no end, or its end is still ahead. */
    static boolean keeps(final long expiresMs, final long nowMs)
    {
        return expiresMs == 0 || expiresMs > nowMs;
    }

    /** Whether a member serves a row of the group's history: more than 60 s left (section 8). */
    static boolean serves(final long expiresMs, final long nowMs)
    {
        return expiresMs == 0 || expiresMs - nowMs > SERVE_MARGIN_MS;
    }

    /** An end a device holds for a message, and whether its author sent it. */
    static final class HeldEnd
    {
        final boolean firstHand;
        final long expiresMs;

        HeldEnd(final boolean firstHand, final long expiresMs)
        {
            this.firstHand = firstHand;
            this.expiresMs = expiresMs;
        }
    }

    /** Which end of a message a device keeps: the author's first is final, a relayed one stands until it comes. */
    static HeldEnd takeEnd(final HeldEnd held, final HeldEnd incoming)
    {
        if (held == null)
        {
            return incoming;
        }
        if (!held.firstHand && incoming.firstHand)
        {
            return incoming;
        }
        return held;
    }

    /** One of our own messages of a group, for the ends sent again to a member who joins. */
    static final class Own
    {
        final String id;
        final long sentSeconds;
        final long expiresMs;
        /** A private message: its end never goes again (section 6, rule 2). */
        final boolean privately;

        Own(final String id, final long sentSeconds, final long expiresMs)
        {
            this(id, sentSeconds, expiresMs, false);
        }

        Own(final String id, final long sentSeconds, final long expiresMs, final boolean privately)
        {
            this.id = id;
            this.sentSeconds = sentSeconds;
            this.expiresMs = expiresMs;
            this.privately = privately;
        }
    }

    /**
     * The ends sent again to a member who joins: of the last 7 days, more than 60 s left, the newest 32, oldest first;
     * never a private message's.
     */
    static List<Own> resend(final List<Own> own, final long nowMs)
    {
        final List<Own> alive = new ArrayList<>();
        for (final Own m : own)
        {
            if (!m.privately && m.sentSeconds * 1000L >= nowMs - RESEND_WINDOW_MS
                && m.expiresMs - nowMs > SERVE_MARGIN_MS)
            {
                alive.add(m);
            }
        }
        alive.sort(Comparator.comparingLong((Own m) -> m.sentSeconds).thenComparing(m -> m.id));
        return new ArrayList<>(alive.subList(Math.max(0, alive.size() - RESEND_MOST), alive.size()));
    }

    // =============================================================================================
    // A chat that begins (section 10)
    // =============================================================================================

    static final String BEGINS_CONTACT = "contact";
    static final String BEGINS_GROUP_CREATED = "groupCreated";
    static final String BEGINS_GROUP_JOINED = "groupJoined";

    /** The timer of a chat with a person that begins with the default; null when the default does not apply. */
    static Timer defaultTimer(final String begins, final long defaultPeriod, final long nowMs)
    {
        if (defaultPeriod == 0 || !BEGINS_CONTACT.equals(begins))
        {
            return null;
        }
        return new Timer(defaultPeriod, 1, Timer.ME, nowMs, true);
    }

    /** Our own period in a group that begins with the default; 0 when the default does not apply. */
    static long defaultOwn(final String begins, final long defaultPeriod)
    {
        if (BEGINS_GROUP_CREATED.equals(begins) || BEGINS_GROUP_JOINED.equals(begins))
        {
            return defaultPeriod;
        }
        return 0L;
    }

    // =============================================================================================

    private static boolean isZero(final byte[] b, final int from, final int count)
    {
        for (int i = from; i < from + count; i++)
        {
            if (b[i] != 0)
            {
                return false;
            }
        }
        return true;
    }

    static byte[] unhex(final String s)
    {
        final byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++)
        {
            b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        }
        return b;
    }

    static String hex(final byte[] b)
    {
        final StringBuilder s = new StringBuilder(b.length * 2);
        for (final byte x : b)
        {
            s.append(String.format(Locale.ROOT, "%02X", x & 0xFF));
        }
        return s.toString();
    }
}
