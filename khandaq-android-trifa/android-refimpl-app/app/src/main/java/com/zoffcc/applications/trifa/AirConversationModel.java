package com.zoffcc.applications.trifa;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * The conversation with one person (design/redesign/02-plan.md, screens 5, 6, 7, 10 and 16) as plain
 * values: the same rules as AirConversationModel.swift on iOS, case for case. Nothing here touches the
 * database or a view, so the rules (which state a message is in, where a run of one author starts, what
 * the header and the hint under the field say) can be tested on their own. The chat
 * screen turns the values into words with its string resources.
 */
final class AirConversationModel
{
    /** Two messages of one author this far apart start a new run; less than it, they are of one. */
    static final long RUN_GAP_SECONDS = 300L;

    private AirConversationModel()
    {
    }

    // ---- the state of a message ----

    /** The state of one of our own messages, as the transcript and the tray draw it. */
    enum EntryStatus
    {
        /** Incoming messages and notes to yourself: no mark at all. */
        NONE,
        /** Waits on this device until the person is online (an amber clock, in the tray). */
        TRANSIT,
        /** The person is online and the message is leaving right now (a faint clock). */
        SENDING,
        /** Left this device, no receipt yet (one check). */
        SENT,
        /** The person's device confirmed it (two checks). */
        DELIVERED,
        /** The network gave up on it; "Retry" sends the same text again (red). */
        FAILED,
        /**
         * KHANDAQ (0.2.57): the person had the conversation open with it (two checks in brand teal). Read
         * receipts are 1:1 only (HelperMessageSeen): never in a group or in Saved.
         */
        SEEN;

        /**
         * KHANDAQ (0.2.57): the state once the person's seen watermark covers the item ({@code covered}). Only
         * an item that left this device, sent or delivered, turns seen: one that waits, is leaving or failed
         * keeps its own state, and so does everything when nothing covers it.
         */
        EntryStatus seenIf(final boolean covered)
        {
            return covered && (this == SENT || this == DELIVERED) ? SEEN : this;
        }

        /**
         * An outgoing text: {@code messageId} is -1 until toxcore has taken the message, {@code isDelivered}
         * turns true with the receipt. Undelivered while the person is away means it waits for them: the
         * app sends every undelivered text again when they come online. On Android a resend toxcore
         * refused stores its error code, below -1, so any negative id means "not taken yet".
         */
        static EntryStatus ofOutgoingText(final boolean isSaved, final boolean isDelivered, final long messageId,
                                          final boolean personOnline)
        {
            if (isSaved)
            {
                return NONE;
            }
            if (isDelivered)
            {
                return DELIVERED;
            }
            if (!personOnline)
            {
                return TRANSIT;
            }
            return messageId < 0L ? SENDING : SENT;
        }

        /**
         * A text row of the Android history. It also knows that the delivery watchdog gave up on a
         * message (sent, never confirmed, retries spent), which iOS learns from a refused send instead,
         * and that toxcore refused a resend of it (its id below -1, MessageDeliveryRetryHelper.isDirectFailed).
         * A copy held by a relay is not delivered: the person has not received it yet.
         */
        static EntryStatus ofDirectText(final boolean isSaved, final boolean isDelivered, final boolean gaveUp,
                                        final long messageId, final boolean personOnline)
        {
            if (isSaved)
            {
                return NONE;
            }
            if (isDelivered)
            {
                return DELIVERED;
            }
            if (gaveUp)
            {
                return FAILED;
            }
            return ofOutgoingText(false, false, messageId, personOnline);
        }

        /** The icon from the design-system sprite, null for no mark. */
        String iconName()
        {
            switch (this)
            {
                case TRANSIT:
                case SENDING:
                    return "clock";
                case SENT:
                    return "check";
                case DELIVERED:
                case SEEN:
                    return "check-double";
                case FAILED:
                    return "alert";
                case NONE:
                default:
                    return null;
            }
        }
    }

    // ---- runs of one author ----

    /** What the conversation needs to know about a neighbouring entry to decide where a run of bubbles starts. */
    static final class RunKey
    {
        /** The author: an empty string for ourselves, the key of the person or the member otherwise. */
        final String author;
        final long dateMs;
        /** The time of the last message that stands in the entry: of the last photo of an album, of a caption. */
        final long lastMs;
        /**
         * The entry takes part in runs, whatever its kind: a text, a file, a picture, a voice note and a call alike
         * (#102; until the bubbles a file ended a run). False for one that stands as a run of one: a private message in
         * the group feed, a message without a confirmed author, a large emoji, and everything that is no message.
         */
        final boolean joins;
        /** A service line of a group: no bubble, it ends the run before it and stands close to the next such line. */
        final boolean line;

        RunKey(final String author, final long dateMs, final boolean joins)
        {
            this(author, dateMs, dateMs, joins, false);
        }

        private RunKey(final String author, final long dateMs, final long lastMs, final boolean joins,
                       final boolean line)
        {
            this.author = author == null ? "" : author;
            this.dateMs = dateMs;
            this.lastMs = lastMs;
            this.joins = joins;
            this.line = line;
        }

        /** A service line of a group. */
        static RunKey line(final long dateMs)
        {
            return new RunKey("", dateMs, dateMs, false, true);
        }

        /** The same entry, whose last message came at {@code lastMs}. */
        RunKey until(final long lastMs)
        {
            return lastMs <= this.lastMs ? this : new RunKey(author, dateMs, lastMs, joins, line);
        }
    }

    /**
     * An entry opens a new run (and shows its author in a group) unless the entry before it in reading order is by the
     * same author on the same day, less than five minutes earlier, and both take part in runs.
     */
    static boolean startsRun(final RunKey entry, final RunKey previous, final TimeZone zone)
    {
        if (previous == null)
        {
            return true;
        }
        if (!entry.joins || !previous.joins || !previous.author.equals(entry.author))
        {
            return true;
        }
        if (!sameDay(previous.lastMs, entry.dateMs, zone))
        {
            return true;
        }
        return entry.dateMs - previous.lastMs >= RUN_GAP_SECONDS * 1000L;
    }

    /**
     * KHANDAQ (tester 21.11, 8255): an entry closes its run, and a group entry of another member shows its author's
     * tile, unless the entry after it in reading order ({@code next}, null for none) goes on with the run: the last
     * entry, and one after which a run starts, close their runs. As AirTranscript.endsRun on iOS. The unread mark ends
     * a run too; it is no entry, so AirBubbleRun says where it stands.
     */
    static boolean endsRun(final RunKey entry, final RunKey next, final TimeZone zone)
    {
        return next == null || startsRun(next, entry, zone);
    }

    /** The first word of a name: the author label and the hints say "Amina", not "Amina Safina". */
    static String shortName(final String name)
    {
        if (name == null)
        {
            return "";
        }
        final String trimmed = trimSpace(name);
        int end = 0;
        while (end < trimmed.length())
        {
            final int codePoint = trimmed.codePointAt(end);
            if (isSpace(codePoint))
            {
                break;
            }
            end += Character.charCount(codePoint);
        }
        final String first = trimmed.substring(0, end);
        return first.isEmpty() ? trimmed : first;
    }

    // ---- a contact seen in a group ----

    /**
     * KHANDAQ (inbox #81): one of our groups in which a contact was met as a member (the exchange of IDs through
     * the group, #221), as {@link #groupSeenIn} weighs it: whether we are connected to the group now, and whether
     * that member is online in it now.
     */
    static final class GroupSighting
    {
        final String name;
        final boolean connected;
        final boolean memberOnline;

        GroupSighting(final String name, final boolean connected, final boolean memberOnline)
        {
            this.name = name == null ? "" : name;
            this.connected = connected;
            this.memberOnline = memberOnline;
        }
    }

    /**
     * KHANDAQ (inbox #81): where a contact with no link of their own is online. {@code groups} come in the order
     * of the chat list; the index of the first one we are connected to in which the member behind the contact is
     * online, -1 while the contact is linked to us ({@code reach.isLive()}) or when no group shows them. The header
     * then says "online in «name»".
     */
    static int groupSeenIn(final AirModel.Reach reach, final List<GroupSighting> groups)
    {
        if ((reach != null && reach.isLive()) || groups == null)
        {
            return -1;
        }
        for (int i = 0; i < groups.size(); i++)
        {
            final GroupSighting group = groups.get(i);
            if (group != null && group.connected && group.memberOnline)
            {
                return i;
            }
        }
        return -1;
    }

    /**
     * KHANDAQ (inbox #81): the groups in the order of the chat list (AirModel.ListBuilder: the pinned row, then the
     * others by their last activity, whatever anybody's presence since PRS-03), each with what {@link #groupSeenIn}
     * weighs of it: {@code sightings} by the id of the group's row. A row without a sighting is left out.
     */
    static List<GroupSighting> inListOrder(final List<AirModel.Entry> groups,
                                           final Map<String, GroupSighting> sightings)
    {
        final List<GroupSighting> ordered = new ArrayList<>();
        final AirModel.Snapshot list = AirModel.ListBuilder.build(groups, Collections.<AirModel.Request>emptyList(),
                                                                  null, AirModel.Filter.ALL, "");
        for (final AirModel.Section section : list.sections)
        {
            for (final AirModel.Item item : section.items)
            {
                final GroupSighting sighting = item.entry == null ? null : sightings.get(item.entry.id);
                if (sighting != null)
                {
                    ordered.add(sighting);
                }
            }
        }
        return ordered;
    }

    // ---- day marks ----

    /** Which words the day mark above the first entry of a day uses. */
    enum DayKind
    {
        TODAY,
        YESTERDAY,
        /** The date without the year: "11 November". */
        SAME_YEAR,
        /** The date with the year. */
        OTHER_YEAR;

        /** The skeleton for DateFormat.getBestDateTimePattern, as iOS sets its formatter template. */
        String dateTemplate()
        {
            return this == OTHER_YEAR ? "dMMMMy" : "dMMMM";
        }
    }

    static DayKind dayKind(final long dateMs, final long nowMs, final TimeZone zone)
    {
        if (sameDay(dateMs, nowMs, zone))
        {
            return DayKind.TODAY;
        }
        final Calendar yesterday = calendar(zone, nowMs);
        yesterday.add(Calendar.DAY_OF_MONTH, -1);
        if (sameDay(dateMs, yesterday.getTimeInMillis(), zone))
        {
            return DayKind.YESTERDAY;
        }
        final int year = calendar(zone, dateMs).get(Calendar.YEAR);
        return year == calendar(zone, nowMs).get(Calendar.YEAR) ? DayKind.SAME_YEAR : DayKind.OTHER_YEAR;
    }

    static boolean sameDay(final long firstMs, final long secondMs, final TimeZone zone)
    {
        final Calendar first = calendar(zone, firstMs);
        final Calendar second = calendar(zone, secondMs);
        return first.get(Calendar.ERA) == second.get(Calendar.ERA)
               && first.get(Calendar.YEAR) == second.get(Calendar.YEAR)
               && first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR);
    }

    // ---- the link and the presence line ----

    /** How the link to the person looks right now: the dossier's path and its words, and the call screen's mark. */
    enum LinkState
    {
        DIRECT,
        RELAY,
        NONE;

        static LinkState of(final AirModel.Reach reach)
        {
            if (reach == null)
            {
                return NONE;
            }
            switch (reach.kind)
            {
                case DIRECT:
                    return DIRECT;
                case RELAY:
                    return RELAY;
                default:
                    return NONE;
            }
        }
    }

    /**
     * The quiet line under the name in the title: "online", "offline for 25 minutes", "typing". KHANDAQ (task 19A,
     * MSG-22): one plain "online", with no time since and no link: the link is the dossier's.
     */
    static final class PresenceLine
    {
        enum Kind
        {
            TYPING,
            /** Linked to us, directly or through a relay. */
            ONLINE,
            PENDING,
            CONNECTING,
            AWAY,
            /**
             * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12.7): "last seen recently", in place of "online",
             * "connecting" and any time: their presence shows approximately ({@link AirModel.Reach#word}).
             */
            APPROXIMATE,
            /**
             * KHANDAQ (inbox #81): "online in «Family»": no link of their own yet, but online in one of our groups
             * ({@link AirConversationModel#groupSeenIn}).
             */
            IN_GROUP,
            /** Groups and notes to yourself: no line. */
            EMPTY
        }

        final Kind kind;
        /** For {@link Kind#AWAY}: the unit and the number, at the thresholds of the list rows. */
        final AirModel.AwayWords away;
        /** For {@link Kind#IN_GROUP}: the group's name; empty otherwise. */
        final String group;
        /** For {@link Kind#APPROXIMATE}: the words; null otherwise. */
        final AirPresence.Word word;

        private PresenceLine(final Kind kind, final AirModel.AwayWords away)
        {
            this(kind, away, "", null);
        }

        private PresenceLine(final Kind kind, final AirModel.AwayWords away, final String group,
                             final AirPresence.Word word)
        {
            this.kind = kind;
            this.away = away;
            this.group = group;
            this.word = word;
        }

        static PresenceLine of(final AirModel.Reach reach, final boolean isTyping)
        {
            return of(reach, isTyping, "");
        }

        /**
         * {@code groupName} (inbox #81): the group the person is online in while not linked to us
         * ({@link AirConversationModel#groupSeenIn}); empty when there is none.
         */
        static PresenceLine of(final AirModel.Reach reach, final boolean isTyping, final String groupName)
        {
            if (reach == null)
            {
                return new PresenceLine(Kind.EMPTY, null);
            }
            if (isTyping && reach.isLive())
            {
                return new PresenceLine(Kind.TYPING, null);
            }
            final AirPresence.Word word = reach.word();
            if (word != null)
            {
                return new PresenceLine(Kind.APPROXIMATE, null, "", word);
            }
            // A person not linked to us: away, not answered yet, or still connecting.
            if (groupName != null && !groupName.isEmpty()
                && (reach.kind == AirModel.Reach.Kind.AWAY || reach.kind == AirModel.Reach.Kind.PENDING
                    || reach.kind == AirModel.Reach.Kind.CONNECTING))
            {
                return new PresenceLine(Kind.IN_GROUP, null, groupName, null);
            }
            switch (reach.kind)
            {
                case DIRECT:
                case RELAY:
                    return new PresenceLine(Kind.ONLINE, null);
                case PENDING:
                    return new PresenceLine(Kind.PENDING, null);
                case CONNECTING:
                    return new PresenceLine(Kind.CONNECTING, null);
                case AWAY:
                    return new PresenceLine(Kind.AWAY, AirModel.AwayWords.of(reach.secondsAgo));
                case GROUP:
                case LOCAL:
                default:
                    return new PresenceLine(Kind.EMPTY, null);
            }
        }
    }

    /**
     * KHANDAQ (UX-1, 02.12.2026): whether our own node is online, directly or through a relay. While it is offline,
     * connecting or behind a restricted network, nothing of the others' presence is known: the status line of a
     * conversation's header says the state of our node in the words of the Network screen, in place of presence,
     * with no count and no tile of who gets a message now (head-and-field, "Our own node is off or connecting").
     * An unknown state counts as online, as {@link ComposeHint#ownNode} takes it.
     */
    static boolean nodeOnline(final AirModel.NetworkState state)
    {
        return state == null || state == AirModel.NetworkState.DIRECT || state == AirModel.NetworkState.RELAY;
    }

    // ---- the line under the field ----

    /**
     * The line under the message field. KHANDAQ (task 19A, MSG-22): nothing of the person's presence, which the title
     * says; only our own node while it is not online, and the note of Saved Messages.
     */
    static final class ComposeHint
    {
        enum Kind
        {
            /** "The note stays on this device only." */
            SAVED,
            /**
             * KHANDAQ (UX-1, 02.12.2026): "Waits in transit: the app is connecting. It will go on its own": our own
             * node has a network and looks for the others, or a network lets nothing through (restricted).
             */
            SELF_CONNECTING,
            /** KHANDAQ (UX-1): "Waits in transit: this phone has no network. It will go on its own". */
            SELF_OFFLINE,
            /** A person's chat with our node online, and a contact that was removed: no line. */
            EMPTY
        }

        /** The dot before the words; LIVE is a group's (AirGroupModel.Reach.dot). */
        enum Dot
        {
            LIVE,
            TRANSIT,
            NONE
        }

        final Kind kind;
        final Dot dot;

        private ComposeHint(final Kind kind, final Dot dot)
        {
            this.kind = kind;
            this.dot = dot;
        }

        /** The line of a chat while our own node is online ({@link #ownNode} says it otherwise). */
        static ComposeHint make(final boolean isSaved)
        {
            return new ComposeHint(isSaved ? Kind.SAVED : Kind.EMPTY, Dot.NONE);
        }

        /**
         * KHANDAQ (UX-1, 02.12.2026): while our own node is not connected, the line says so, in a person's chat and
         * in a group, before anything it says of the others (E4): the person was said to be offline when this phone
         * was the one without a network. Nothing is refused, the message waits on its way. Null while the node is
         * online, as AirComposeHint.ownNode of iOS.
         */
        static ComposeHint ownNode(final AirModel.NetworkState state)
        {
            if (state == null)
            {
                return null;
            }
            switch (state)
            {
                case CONNECTING:
                case RESTRICTED:
                    return new ComposeHint(Kind.SELF_CONNECTING, Dot.TRANSIT);
                case OFFLINE:
                    return new ComposeHint(Kind.SELF_OFFLINE, Dot.TRANSIT);
                case DIRECT:
                case RELAY:
                default:
                    return null;
            }
        }

        @Override
        public boolean equals(final Object other)
        {
            if (!(other instanceof ComposeHint))
            {
                return false;
            }
            final ComposeHint that = (ComposeHint) other;
            return kind == that.kind && dot == that.dot;
        }

        @Override
        public int hashCode()
        {
            return kind.hashCode() * 31 + dot.hashCode();
        }
    }

    /**
     * The length counter under the field. Tox carries at most 1372 bytes in one message and toxcore keeps
     * 38 of them for the message id and time of msgV3, so one message holds 1334 bytes of text; the counter
     * shows the room left before that, once only a tenth of it remains.
     */
    static final int COMPOSE_LIMIT_BYTES = 1334;

    /** Null while there is plenty of room; otherwise the bytes left, negative once over the limit. */
    static Integer composeRemaining(final int byteCount)
    {
        return composeRemaining(byteCount, COMPOSE_LIMIT_BYTES);
    }

    /**
     * The same rule against another limit. Android only: a correction of a sent message holds at most
     * HelperMessageEdit.MAX_EDIT_TEXT_BYTES and is refused above it, where a new message is cut.
     */
    static Integer composeRemaining(final int byteCount, final int limitBytes)
    {
        final int left = limitBytes - byteCount;
        return (double) left < (double) limitBytes * 0.1 ? Integer.valueOf(left) : null;
    }

    /**
     * KHANDAQ (task 50, docs/LONG-TEXTS.md section 3): what the counter under the field says of text, whose first
     * headChars chars are its head and are not counted: nothing (null) while more than a tenth of a message is left,
     * then the characters left (UTF-16 code units, MessageSplitter.TEXT_LIMIT_CHARS), and past the limit the messages
     * a new text goes as, or by how much an edit is over.
     */
    static TextCounter textCounter(final String text, final int headChars, final boolean edit)
    {
        final int words = text.length() - Math.max(0, Math.min(headChars, text.length()));
        final Integer left = composeRemaining(words, MessageSplitter.TEXT_LIMIT_CHARS);
        if (left == null)
        {
            return null;
        }
        if (left >= 0)
        {
            return new TextCounter(TextCounter.Shows.LEFT, left);
        }
        if (edit)
        {
            return new TextCounter(TextCounter.Shows.OVER, -left);
        }
        return new TextCounter(TextCounter.Shows.MESSAGES,
                               MessageSplitter.textRanges(text, headChars, MessageSplitter.TEXT_LIMIT_CHARS).size());
    }

    /** KHANDAQ (task 50): what the counter shows (textCounter), and its number. */
    static final class TextCounter
    {
        enum Shows
        {
            /** "N characters left". */
            LEFT,
            /** A new text past the limit: "Goes as N messages". */
            MESSAGES,
            /** An edit past the limit: "N characters over the limit", and Save does nothing. */
            OVER
        }

        final Shows shows;
        final int n;

        TextCounter(final Shows shows, final int n)
        {
            this.shows = shows;
            this.n = n;
        }
    }

    // ---- the tray ----

    /**
     * The messages of {@code before} that are no longer in the tray, in the order they waited: they leave
     * one by one in that order, as on iOS. Cancelled ones are among them; the caller keeps only those
     * that went out.
     */
    static List<Long> leftTray(final List<Long> before, final Set<Long> now)
    {
        final List<Long> left = new ArrayList<>();
        if (before == null)
        {
            return left;
        }
        for (final Long id : before)
        {
            if (id != null && (now == null || !now.contains(id)))
            {
                left.add(id);
            }
        }
        return left;
    }

    // ---- digits ----

    /**
     * The text with every decimal digit written from {@code zeroDigit}, the zero of the language's own
     * number formatter: the "24" of a translation, the ":00" after an hour and a clock from the old time
     * formatter, which keeps the language the app started in, then read like the numbers the language
     * formats itself (Arabic-Indic in Arabic, where "%d:00" alone gives one hour in two scripts; 0 to 9
     * again after a switch from Arabic). Only for words of the app, never for what people wrote.
     */
    static String localDigits(final String text, final char zeroDigit)
    {
        if (text == null)
        {
            return "";
        }
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++)
        {
            final char c = text.charAt(i);
            final int value = Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER ? Character.digit(c, 10) : -1;
            final char wanted = value >= 0 ? (char) (zeroDigit + value) : c;
            if (out == null && wanted != c)
            {
                out = new StringBuilder(text.length()).append(text, 0, i);
            }
            if (out != null)
            {
                out.append(wanted);
            }
        }
        return out == null ? text : out.toString();
    }

    // ---- the key ----

    /** A key in groups of four, so two people can read it to each other: "7F3A 91C0 5D2E". */
    static List<String> keyGroups(final String key, final int size)
    {
        if (key == null || size <= 0)
        {
            return Collections.emptyList();
        }
        final List<String> characters = new ArrayList<>();
        final String upper = key.toUpperCase(Locale.ROOT);
        int index = 0;
        while (index < upper.length())
        {
            final int codePoint = upper.codePointAt(index);
            final int next = index + Character.charCount(codePoint);
            if (!isSpace(codePoint))
            {
                characters.add(upper.substring(index, next));
            }
            index = next;
        }
        final List<String> groups = new ArrayList<>();
        for (int start = 0; start < characters.size(); start += size)
        {
            final StringBuilder group = new StringBuilder();
            for (int i = start; i < Math.min(start + size, characters.size()); i++)
            {
                group.append(characters.get(i));
            }
            groups.add(group.toString());
        }
        return groups;
    }

    static List<String> keyGroups(final String key)
    {
        return keyGroups(key, 4);
    }

    /** The groups in lines of {@code perLine}, joined by spaces and line breaks. */
    static String keyLines(final String key, final int perLine)
    {
        final List<String> all = keyGroups(key);
        if (perLine <= 0)
        {
            return join(all, 0, all.size(), " ");
        }
        final StringBuilder lines = new StringBuilder();
        for (int start = 0; start < all.size(); start += perLine)
        {
            if (start > 0)
            {
                lines.append('\n');
            }
            lines.append(join(all, start, Math.min(start + perLine, all.size()), " "));
        }
        return lines.toString();
    }

    // ---- helpers ----

    private static Calendar calendar(final TimeZone zone, final long ms)
    {
        final Calendar calendar = Calendar.getInstance(zone == null ? TimeZone.getDefault() : zone, Locale.ROOT);
        calendar.setTimeInMillis(ms);
        return calendar;
    }

    /** Unicode white space, as Swift's whitespacesAndNewlines: the Z categories, tab to carriage return, NEL. */
    static boolean isSpace(final int codePoint)
    {
        return Character.isSpaceChar(codePoint) || (codePoint >= 0x09 && codePoint <= 0x0D) || codePoint == 0x85;
    }

    private static String trimSpace(final String text)
    {
        int start = 0;
        int end = text.length();
        while (start < end)
        {
            final int codePoint = text.codePointAt(start);
            if (!isSpace(codePoint))
            {
                break;
            }
            start += Character.charCount(codePoint);
        }
        while (end > start)
        {
            final int codePoint = text.codePointBefore(end);
            if (!isSpace(codePoint))
            {
                break;
            }
            end -= Character.charCount(codePoint);
        }
        return text.substring(start, end);
    }

    private static String join(final List<String> parts, final int from, final int to, final String separator)
    {
        final StringBuilder out = new StringBuilder();
        for (int i = from; i < to; i++)
        {
            if (i > from)
            {
                out.append(separator);
            }
            out.append(parts.get(i));
        }
        return out.toString();
    }
}
