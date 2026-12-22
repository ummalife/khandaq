package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.Message;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TimeZone;

/**
 * KHANDAQ (redesign v2, C07; the owner, 16.12.2026): the Calls tab is read from the call entries the conversations
 * already keep, one a call with a person (HelperCall.callEntry): nothing new is stored and nothing is written. An
 * entry says who (its key), when it was written (the end of the call), whether the call was answered and how long it
 * went, or that it was missed or had no answer, and, since 0.2.99, who called. It never says whether the call was a
 * video one, and a group's live video leaves no entry, so the tab says neither. Plain values and no views, so the unit
 * tests pin every rule (AirCallHistoryTest).
 */
final class AirCallHistory
{
    /** The most entries the tab reads, newest first. */
    static final int MAX_ROWS = 500;

    enum Outcome
    {
        /** Answered, with its length. */
        ANSWERED,
        /** Theirs, not answered here. */
        MISSED,
        /** Ours, not answered there. */
        NO_ANSWER,
        /** Words of no language of this build (an old entry, "Call failed"): shown as the entry keeps them. */
        OTHER
    }

    enum Direction
    {
        IN,
        OUT,
        /** An answered call of a build before 0.2.99, which did not keep who called: the tab does not guess. */
        UNKNOWN
    }

    enum Glyph
    {
        MISSED,
        INCOMING,
        OUTGOING,
        CALL
    }

    /** One row of the tab. */
    static final class Entry
    {
        final long rowId;
        final String personKey;
        final long timeMs;
        final Outcome outcome;
        final Direction direction;
        /** The length of an answered call in ASCII digits ("4:12"); null for the other outcomes. */
        final String length;
        /** The words as the entry keeps them, for {@link Outcome#OTHER}. */
        final String stored;

        Entry(final long rowId, final String personKey, final long timeMs, final Outcome outcome,
              final Direction direction, final String length, final String stored)
        {
            this.rowId = rowId;
            this.personKey = personKey;
            this.timeMs = timeMs;
            this.outcome = outcome;
            this.direction = direction;
            this.length = length;
            this.stored = stored;
        }
    }

    /** A day of the tab and its entries, newest first. */
    static final class Day
    {
        /** The time of its first (newest) entry; the screen writes "Today", "Yesterday" or the date from it. */
        final long timeMs;
        final List<Entry> entries;

        Day(final long timeMs, final List<Entry> entries)
        {
            this.timeMs = timeMs;
            this.entries = entries;
        }
    }

    /** What the rows need from the app; the screen gives the app's, the tests their own. */
    interface Source
    {
        /** HelperCall.storedCall: the entry's words read in every language the app ships, or null. */
        HelperCall.StoredCall stored(Message m);

        /** False for an entry past the end its conversation's timer set (AutoDeleteFriend.hidden): shown nowhere. */
        boolean shown(Message m);
    }

    /** The words of a row, from the app's strings; the screen gives the app's, the tests their own. */
    interface Words
    {
        String text(int id);

        String text(int id, String argument);

        /** The app's digits for ASCII digits ("4:12"), as AirUi.localDigits. */
        String digits(String ascii);
    }

    private AirCallHistory()
    {
    }

    /** A call entry of a conversation with a person: not Saved Messages, not a row of anything else. */
    static boolean isEntry(final Message m)
    {
        return (m != null) && HelperMessageEdit.isLocalCallLogRow(m) && (m.tox_friendpubkey != null)
               && !m.tox_friendpubkey.trim().isEmpty() && !"-1".equals(m.tox_friendpubkey)
               && !FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey);
    }

    /** The rows of the tab, newest first: the call entries among {@code rows} that are shown. */
    static List<Entry> entries(final List<Message> rows, final Source source)
    {
        if ((rows == null) || rows.isEmpty())
        {
            return Collections.emptyList();
        }
        final List<Entry> out = new ArrayList<>(rows.size());
        for (final Message m : rows)
        {
            if (isEntry(m) && source.shown(m))
            {
                out.add(read(m, source.stored(m)));
            }
        }
        Collections.sort(out, (a, b) -> (a.timeMs != b.timeMs) ? Long.compare(b.timeMs, a.timeMs)
                                                               : Long.compare(b.rowId, a.rowId));
        return out;
    }

    /** The row of a call entry, its words read back as {@code call} (null for words no language has). */
    static Entry read(final Message m, final HelperCall.StoredCall call)
    {
        final Outcome outcome;
        if (call == null)
        {
            outcome = Outcome.OTHER;
        }
        else if (call.kind == HelperCall.StoredCall.MISSED)
        {
            outcome = Outcome.MISSED;
        }
        else if (call.kind == HelperCall.StoredCall.NO_ANSWER)
        {
            outcome = Outcome.NO_ANSWER;
        }
        else
        {
            outcome = Outcome.ANSWERED;
        }
        return new Entry(m.id, m.tox_friendpubkey, m.sent_timestamp, outcome,
                         direction(HelperCall.keptSide(m), outcome),
                         (outcome == Outcome.ANSWERED) ? call.length : null, m.text);
    }

    /**
     * Who called, as the conversation puts the entry on a side (HelperCall.weCalled): what the entry tells by itself
     * ({@code kept}, HelperCall.keptSide), else its words: a missed call was theirs; one with no answer, and words that
     * are none of these (a call of ours as the builds before 0.2.46 wrote it, one that did not begin), ours. An
     * answered call of a build before 0.2.99 is not known.
     */
    static Direction direction(final Boolean kept, final Outcome outcome)
    {
        if (kept != null)
        {
            return kept ? Direction.OUT : Direction.IN;
        }
        switch (outcome)
        {
            case MISSED:
                return Direction.IN;
            case ANSWERED:
                return Direction.UNKNOWN;
            default:
                return Direction.OUT;
        }
    }

    /** The glyph before the words: missed apart, then which way the call went, a plain phone when not known. */
    static Glyph glyph(final Entry e)
    {
        if (e.outcome == Outcome.MISSED)
        {
            return Glyph.MISSED;
        }
        if (e.direction == Direction.IN)
        {
            return Glyph.INCOMING;
        }
        if (e.direction == Direction.OUT)
        {
            return Glyph.OUTGOING;
        }
        return Glyph.CALL;
    }

    /** A missed call is marked by its words and its glyph in the danger colour, never by the colour alone. */
    static boolean danger(final Entry e)
    {
        return e.outcome == Outcome.MISSED;
    }

    /**
     * The words of the line under the name: "Missed call", "No answer", "Incoming call", "Outgoing call", "Call, 4:12"
     * when who called is not known (the words of its conversation, the length in the app's digits), and the kept words
     * of any other entry.
     */
    static String metaWords(final Entry e, final Words words)
    {
        switch (e.outcome)
        {
            case MISSED:
                return words.text(R.string.air_call_missed);
            case NO_ANSWER:
                return words.text(R.string.air_call_no_answer);
            case ANSWERED:
                if (e.direction == Direction.IN)
                {
                    return words.text(R.string.air_call_incoming);
                }
                if (e.direction == Direction.OUT)
                {
                    return words.text(R.string.air_call_outgoing);
                }
                return words.text(R.string.air_call_entry_format, words.digits(e.length));
            default:
                return (e.stored == null) ? "" : e.stored;
        }
    }

    /**
     * The length of an answered call, shown after the words behind the app's separator (AirCallsPage.lengthShown,
     * AirForward.DOT, W6) and said alone: "4:12" in the app's digits; null where the words hold it or there is none.
     */
    static String metaLength(final Entry e, final Words words)
    {
        if ((e.outcome != Outcome.ANSWERED) || (e.direction == Direction.UNKNOWN) || (e.length == null))
        {
            return null;
        }
        return words.digits(e.length);
    }

    /**
     * What TalkBack says of a row, in reading order and joined as the transcript joins an entry's parts
     * (AirTranscript.spoken), by the separator of the language ({@code join}): the name isolated (docs/NAMES.md 6.2),
     * the words, the length, the time; an empty part is left out.
     */
    static String spoken(final String name, final String metaWords, final String metaLength, final String time,
                         final SpokenJoin join)
    {
        final StringBuilder sentence = new StringBuilder();
        final String spokenName = ((name == null) || name.trim().isEmpty()) ? "" : NameRules.isolate(name);
        for (final String part : new String[]{spokenName, metaWords, metaLength, time})
        {
            if ((part == null) || part.trim().isEmpty())
            {
                continue;
            }
            if (sentence.length() > 0)
            {
                sentence.append(join.parts);
            }
            sentence.append(part);
        }
        return sentence.toString();
    }

    /** What the tab says while it has no entry. */
    static int emptyWords()
    {
        return R.string.air_calls_empty;
    }

    /** The entries by day, newest first: a day begins where an entry is of another calendar day than the one above. */
    static List<Day> byDay(final List<Entry> entries, final TimeZone zone)
    {
        if ((entries == null) || entries.isEmpty())
        {
            return Collections.emptyList();
        }
        final List<Day> days = new ArrayList<>();
        List<Entry> current = null;
        long dayTime = 0L;
        for (final Entry e : entries)
        {
            if ((current == null) || !AirConversationModel.sameDay(dayTime, e.timeMs, zone))
            {
                current = new ArrayList<>();
                dayTime = e.timeMs;
                days.add(new Day(dayTime, current));
            }
            current.add(e);
        }
        return days;
    }
}
