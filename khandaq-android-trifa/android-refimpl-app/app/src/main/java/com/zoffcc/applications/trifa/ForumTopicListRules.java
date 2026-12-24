package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.5 to 12.7, 12.9 and 12.10): the topics that a device holds for a
 * group, as tools/topics/build_topic_vectors.py has them and tools/topics/topic_vectors.json holds them: a topic held
 * and which of two parts is newer, the limit of 100, the time an event is written at, the packet 02 71 and the digest
 * of what is held, what is taken from whom, what goes to a peer that joins, the asks of a joiner and the answers of a
 * manager, the rows of the list and the topic of a push preview. Nothing of Android or toxcore is in here: ForumTopics
 * runs these rules, ForumTopicBook keeps what they decide. A topic id is 16 small hex digits, as a block writes it.
 */
final class ForumTopicListRules
{
    static final int VERSION = 0x02;
    static final int PKT_TOPICS = 0x71;
    static final int HEAD = 8;
    static final int KIND_STATE = 0x01;
    static final int KIND_ASK = 0x02;
    static final int KIND_TOPIC = 0x03;
    static final int STATE_SIZE = 43;
    static final int TOPIC_FIXED_SIZE = 77;
    static final int OFFSET_ICON_LENGTH = 66;
    static final int FLAG_LAST = 0x01;
    static final String DIGEST_LABEL = "KQ topics 1";
    static final int DIGEST_BYTES = 32;
    static final int KEY_BYTES = 32;
    static final int ID_BYTES = 8;
    static final int LIMIT_TOPICS = 100;
    static final long CLOCK_SLACK_SECONDS = 300L;
    static final long JOIN_DELAY_SECONDS = 5L;
    static final long JOIN_JITTER_SECONDS = 6L;
    static final long ASK_WAIT_SECONDS = 10L;
    static final int ASKS_PER_JOIN = 3;
    static final long ANSWER_PEER_SECONDS = 60L;
    static final int ANSWERS_PER_MINUTE = 10;

    /** What an offer, an event or a packet comes to, as the vectors name it. */
    static final String TAKEN = "taken";
    static final String UNCHANGED = "unchanged";
    static final String LIMIT = "limit";
    static final String DROPPED = "dropped";
    static final String NOT_EVENT = "notEvent";
    /** What goes to a peer that joins (rule 29). */
    static final String NOTHING = "nothing";
    static final String STATE = "state";
    static final String LIST = "list";

    private static final byte[] ZERO_KEY = new byte[KEY_BYTES];
    private static final byte[] NONE = new byte[0];

    private ForumTopicListRules()
    {
    }

    // ---- a topic held (12.5) ----

    /**
     * A topic held (rule 16): three parts, each unknown while its time is 0. The times are Unix seconds, unsigned
     * (Long.compareUnsigned). The icon and the title are their UTF-8 bytes, both empty while the name is unknown, the
     * icon empty for none too. A part unknown holds nothing else: the opener all zero, the state open.
     */
    static final class Topic
    {
        final long openedAt;
        /** The key in the group of whoever opened it, 32 bytes. */
        final byte[] opener;
        final long namedAt;
        final byte[] icon;
        final byte[] title;
        final long stateAt;
        final boolean closed;

        Topic(final long openedAt, @Nullable final byte[] opener, final long namedAt, @Nullable final byte[] icon,
              @Nullable final byte[] title, final long stateAt, final boolean closed)
        {
            this.openedAt = openedAt;
            this.opener = (openedAt == 0L || opener == null) ? ZERO_KEY : opener.clone();
            this.namedAt = namedAt;
            this.icon = (namedAt == 0L || icon == null) ? NONE : icon.clone();
            this.title = (namedAt == 0L || title == null) ? NONE : title.clone();
            this.stateAt = stateAt;
            this.closed = stateAt != 0L && closed;
        }

        boolean opened()
        {
            return openedAt != 0L;
        }

        boolean named()
        {
            return namedAt != 0L;
        }

        boolean stated()
        {
            return stateAt != 0L;
        }

        /** The title as text; null while the name is unknown. */
        @Nullable
        String titleText()
        {
            return named() ? new String(title, StandardCharsets.UTF_8) : null;
        }

        /** The icon as text, "" for none. */
        String iconText()
        {
            return new String(icon, StandardCharsets.UTF_8);
        }

        @Override
        public boolean equals(final Object o)
        {
            if (!(o instanceof Topic))
            {
                return false;
            }
            final Topic t = (Topic) o;
            return openedAt == t.openedAt && Arrays.equals(opener, t.opener) && namedAt == t.namedAt
                   && Arrays.equals(icon, t.icon) && Arrays.equals(title, t.title) && stateAt == t.stateAt
                   && closed == t.closed;
        }

        @Override
        public int hashCode()
        {
            int h = Long.hashCode(openedAt);
            h = 31 * h + Arrays.hashCode(opener);
            h = 31 * h + Long.hashCode(namedAt);
            h = 31 * h + Arrays.hashCode(icon);
            h = 31 * h + Arrays.hashCode(title);
            h = 31 * h + Long.hashCode(stateAt);
            return 31 * h + (closed ? 1 : 0);
        }
    }

    /**
     * Rule 17: what an event sets, with its at and its author's key: new all three parts (opened by its author,
     * named, open), edit the name, close and open the state.
     */
    static Topic ofEvent(final ForumTopicRules.Event event, final byte[] author)
    {
        final byte[] icon = event.icon.getBytes(StandardCharsets.UTF_8);
        final byte[] title = event.title == null ? NONE : event.title.getBytes(StandardCharsets.UTF_8);
        if (ForumTopicRules.OP_NEW.equals(event.op))
        {
            return new Topic(event.at, author, event.at, icon, title, event.at, false);
        }
        if (ForumTopicRules.OP_EDIT.equals(event.op))
        {
            return new Topic(0L, null, event.at, icon, title, 0L, false);
        }
        return new Topic(0L, null, 0L, null, null, event.at, ForumTopicRules.OP_CLOSE.equals(event.op));
    }

    // ---- which is newer (rule 18) and the limit (rule 19) ----

    /** Rule 18: part by part, a part known beats one unknown, then as the rule says. */
    static Topic merge(@Nullable final Topic held, final Topic came)
    {
        if (held == null)
        {
            return came;
        }
        final Topic opened = openedNewer(held, came) ? came : held;
        final Topic named = namedNewer(held, came) ? came : held;
        final Topic state = stateNewer(held, came) ? came : held;
        return new Topic(opened.openedAt, opened.opener, named.namedAt, named.icon, named.title, state.stateAt,
                         state.closed);
    }

    /** The smaller openedAt; of two equal, the smaller key. */
    private static boolean openedNewer(final Topic held, final Topic came)
    {
        if (!came.opened() || !held.opened())
        {
            return came.opened() && !held.opened();
        }
        final int at = Long.compareUnsigned(came.openedAt, held.openedAt);
        return at < 0 || (at == 0 && compareBytes(came.opener, held.opener) < 0);
    }

    /** The greater namedAt; of two equal, the greater bytes of icon length, icon, title length and title. */
    private static boolean namedNewer(final Topic held, final Topic came)
    {
        if (!came.named() || !held.named())
        {
            return came.named() && !held.named();
        }
        final int at = Long.compareUnsigned(came.namedAt, held.namedAt);
        return at > 0 || (at == 0 && compareBytes(namedBytes(came), namedBytes(held)) > 0);
    }

    /** The greater stateAt; of two equal, closed. */
    private static boolean stateNewer(final Topic held, final Topic came)
    {
        if (!came.stated() || !held.stated())
        {
            return came.stated() && !held.stated();
        }
        final int at = Long.compareUnsigned(came.stateAt, held.stateAt);
        return at > 0 || (at == 0 && came.closed && !held.closed);
    }

    private static byte[] namedBytes(final Topic t)
    {
        return ByteBuffer.allocate(2 + t.icon.length + t.title.length).put((byte) t.icon.length).put(t.icon)
                         .put((byte) t.title.length).put(t.title).array();
    }

    /** Unsigned, byte by byte; a run that begins the other is the smaller. */
    static int compareBytes(final byte[] a, final byte[] b)
    {
        final int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++)
        {
            final int d = (a[i] & 0xFF) - (b[i] & 0xFF);
            if (d != 0)
            {
                return d;
            }
        }
        return a.length - b.length;
    }

    /** What an offer of a topic came to: taken, unchanged or limit, and the topic that went for it, if one did. */
    static final class Offer
    {
        final String outcome;
        @Nullable
        final String gone;

        Offer(final String outcome, @Nullable final String gone)
        {
            this.outcome = outcome;
            this.gone = gone;
        }
    }

    /**
     * Rules 18 and 19: {@code came} merged into what {@code held} holds for {@code id}. When a topic new here makes
     * 101, the one with the greatest openedAt goes, an unknown one counted above any, of two equal the greater id;
     * when that is the one just offered, it is not taken. {@code held} is changed as the outcome says.
     */
    static Offer offer(final Map<String, Topic> held, final String id, final Topic came)
    {
        final Topic was = held.get(id);
        final Topic merged = merge(was, came);
        if (merged.equals(was))
        {
            return new Offer(UNCHANGED, null);
        }
        held.put(id, merged);
        if (was == null && held.size() > LIMIT_TOPICS)
        {
            final String gone = Collections.max(held.keySet(), keepRank(held));
            held.remove(gone);
            return gone.equals(id) ? new Offer(LIMIT, null) : new Offer(TAKEN, gone);
        }
        return new Offer(TAKEN, null);
    }

    /** Rule 19: of the topics held, the greatest goes first past the limit. */
    private static Comparator<String> keepRank(final Map<String, Topic> held)
    {
        return (a, b) -> {
            final Topic ta = held.get(a);
            final Topic tb = held.get(b);
            if (ta.opened() != tb.opened())
            {
                return ta.opened() ? -1 : 1;
            }
            final int at = ta.opened() ? Long.compareUnsigned(ta.openedAt, tb.openedAt) : 0;
            return at != 0 ? at : a.compareTo(b);
        };
    }

    /**
     * Rule 20: the at of an event that this device writes: now for new; else max(now, held + 1), held being the time
     * of the part that the event sets as this device holds it, 0 when unknown.
     */
    static long writeAt(final String op, @Nullable final Topic held, final long nowS)
    {
        if (ForumTopicRules.OP_NEW.equals(op) || held == null)
        {
            return nowS;
        }
        final long part = ForumTopicRules.OP_EDIT.equals(op) ? held.namedAt : held.stateAt;
        final long next = part + 1L;
        return Long.compareUnsigned(nowS, next) >= 0 ? nowS : next;
    }

    // ---- the packet 02 71 (12.6) ----

    /** Rule 23: a topic's record, its bytes from id to closed, a part unknown written as zeros. */
    static byte[] record(final String id, final Topic t)
    {
        return ByteBuffer.allocate(TOPIC_FIXED_SIZE - 10 + t.icon.length + t.title.length).put(idBytes(id))
                         .putLong(t.openedAt).put(t.opener).putLong(t.namedAt).put((byte) t.icon.length).put(t.icon)
                         .put((byte) t.title.length).put(t.title).putLong(t.stateAt).put((byte) (t.closed ? 1 : 0))
                         .array();
    }

    /** A record read, with its id and its topic, or why it does not read (id, opened, named, state, empty). */
    static final class RecordRead
    {
        @Nullable
        final String id;
        @Nullable
        final Topic topic;
        @Nullable
        final String reason;

        RecordRead(@Nullable final String id, @Nullable final Topic topic, @Nullable final String reason)
        {
            this.id = id;
            this.topic = topic;
            this.reason = reason;
        }
    }

    /** Rule 24: a record whose lengths were checked (its icon and title lengths fit what follows). */
    static RecordRead readRecord(final byte[] data, final int from)
    {
        final ByteBuffer b = ByteBuffer.wrap(data, from, data.length - from);
        final byte[] id = new byte[ID_BYTES];
        b.get(id);
        final long openedAt = b.getLong();
        final byte[] opener = new byte[KEY_BYTES];
        b.get(opener);
        final long namedAt = b.getLong();
        final byte[] icon = new byte[b.get() & 0xFF];
        b.get(icon);
        final byte[] title = new byte[b.get() & 0xFF];
        b.get(title);
        final long stateAt = b.getLong();
        final int closed = b.get() & 0xFF;
        if (Arrays.equals(id, new byte[ID_BYTES]))
        {
            return new RecordRead(null, null, "id");
        }
        if ((openedAt == 0L) != Arrays.equals(opener, ZERO_KEY))
        {
            return new RecordRead(null, null, "opened");
        }
        if (namedAt == 0L ? (icon.length > 0 || title.length > 0) : !nameOk(icon, title))
        {
            return new RecordRead(null, null, "named");
        }
        if (closed > 1 || (stateAt == 0L && closed == 1))
        {
            return new RecordRead(null, null, "state");
        }
        if (openedAt == 0L && namedAt == 0L && stateAt == 0L)
        {
            return new RecordRead(null, null, "empty");
        }
        return new RecordRead(hex(id), new Topic(openedAt, opener, namedAt, icon, title, stateAt, closed == 1), null);
    }

    /** A title and an icon that rule 6 takes. */
    private static boolean nameOk(final byte[] icon, final byte[] title)
    {
        return ForumTopicRules.title(title) != null && ForumTopicRules.validUtf8(icon)
               && ForumTopicRules.iconOk(new String(icon, StandardCharsets.UTF_8));
    }

    /** Whether a group's custom packet is a 02 71, whatever its length past its head. */
    static boolean isOurs(@Nullable final byte[] data, final long length)
    {
        if (data == null || length < HEAD || length > data.length)
        {
            return false;
        }
        for (int i = 0; i < GroupPhotoRules.MAGIC.length; i++)
        {
            if (data[i] != GroupPhotoRules.MAGIC[i])
            {
                return false;
            }
        }
        return (data[6] & 0xFF) == VERSION && (data[7] & 0xFF) == PKT_TOPICS;
    }

    /** A 02 71 read: its kind with what it carries, or why it is dropped. */
    static final class PacketRead
    {
        /** KIND_STATE, KIND_ASK or KIND_TOPIC; 0 when it does not read. */
        final int kind;
        final int count;
        @Nullable
        final byte[] digest;
        final boolean last;
        @Nullable
        final String id;
        @Nullable
        final Topic topic;
        /** notThisPacket, length, kind, iconLength, titleLength or what its record says; null when it reads. */
        @Nullable
        final String reason;

        private PacketRead(final int kind, final int count, @Nullable final byte[] digest, final boolean last,
                           @Nullable final String id, @Nullable final Topic topic, @Nullable final String reason)
        {
            this.kind = kind;
            this.count = count;
            this.digest = digest;
            this.last = last;
            this.id = id;
            this.topic = topic;
            this.reason = reason;
        }

        private static PacketRead dropped(final String reason)
        {
            return new PacketRead(0, 0, null, false, null, null, reason);
        }
    }

    /** Rules 22 to 24: a packet as it reads, in the order of its checks. */
    static PacketRead readPacket(@Nullable final byte[] data)
    {
        if (data == null || !isOurs(data, data.length))
        {
            return PacketRead.dropped("notThisPacket");
        }
        if (data.length < HEAD + 1)
        {
            return PacketRead.dropped("length");
        }
        final int kind = data[HEAD] & 0xFF;
        if (kind == KIND_STATE || kind == KIND_ASK)
        {
            if (data.length != STATE_SIZE)
            {
                return PacketRead.dropped("length");
            }
            final int count = ((data[9] & 0xFF) << 8) | (data[10] & 0xFF);
            return new PacketRead(kind, count, Arrays.copyOfRange(data, 11, STATE_SIZE), false, null, null, null);
        }
        if (kind != KIND_TOPIC)
        {
            return PacketRead.dropped("kind");
        }
        if (data.length < TOPIC_FIXED_SIZE)
        {
            return PacketRead.dropped("length");
        }
        final int icon = data[OFFSET_ICON_LENGTH] & 0xFF;
        if (icon > ForumTopicRules.ICON_MAX_BYTES)
        {
            return PacketRead.dropped("iconLength");
        }
        if (data.length < OFFSET_ICON_LENGTH + 2 + icon)
        {
            return PacketRead.dropped("length");
        }
        final int title = data[OFFSET_ICON_LENGTH + 1 + icon] & 0xFF;
        if (title > ForumTopicRules.TITLE_MAX_BYTES)
        {
            return PacketRead.dropped("titleLength");
        }
        if (data.length != TOPIC_FIXED_SIZE + icon + title)
        {
            return PacketRead.dropped("length");
        }
        final RecordRead record = readRecord(data, 10);
        if (record.reason != null)
        {
            return PacketRead.dropped(record.reason);
        }
        return new PacketRead(KIND_TOPIC, 0, null, (data[9] & FLAG_LAST) != 0, record.id, record.topic, null);
    }

    private static ByteBuffer head(final int size, final int kind)
    {
        return ByteBuffer.allocate(size).put(GroupPhotoRules.MAGIC).put((byte) VERSION).put((byte) PKT_TOPICS)
                         .put((byte) kind);
    }

    /** Rule 22: a state (a manager's) or an ask (a member's), with the count and the digest of what it holds. */
    static byte[] statePacket(final int kind, final int count, final byte[] digest)
    {
        return head(STATE_SIZE, kind).putShort((short) count).put(digest).array();
    }

    /** Rule 23: one topic held, {@code last} for the last of an answer or a list. */
    static byte[] topicPacket(final boolean last, final String id, final Topic t)
    {
        final byte[] record = record(id, t);
        return head(10 + record.length, KIND_TOPIC).put((byte) (last ? FLAG_LAST : 0)).put(record).array();
    }

    /** Rule 31: every topic held, in ascending order of their ids, one to a packet, the last with bit 0. */
    static List<byte[]> answer(final Map<String, Topic> held)
    {
        final List<String> ids = new ArrayList<>(held.keySet());
        Collections.sort(ids);
        final List<byte[]> out = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++)
        {
            out.add(topicPacket(i == ids.size() - 1, ids.get(i), held.get(ids.get(i))));
        }
        return out;
    }

    /** Rule 25: the 11 bytes of its label, then each record held in ascending order of their ids. */
    static byte[] preimage(final Map<String, Topic> held)
    {
        final List<String> ids = new ArrayList<>(held.keySet());
        Collections.sort(ids);
        final List<byte[]> records = new ArrayList<>(ids.size());
        int size = DIGEST_LABEL.length();
        for (final String id : ids)
        {
            final byte[] r = record(id, held.get(id));
            records.add(r);
            size += r.length;
        }
        final ByteBuffer b = ByteBuffer.allocate(size).put(DIGEST_LABEL.getBytes(StandardCharsets.US_ASCII));
        for (final byte[] r : records)
        {
            b.put(r);
        }
        return b.array();
    }

    /** Rule 25: SHA-256 of the preimage. */
    static byte[] digest(final Map<String, Topic> held)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(preimage(held));
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException(e);
        }
    }

    /** A state as the joiner compares it (rule 30): its count and its digest, as one text. */
    static String stateKey(final int count, final byte[] digest)
    {
        return count + ":" + hex(digest);
    }

    // ---- what is taken (rules 9 and 26) ----

    /** Whether an event or a packet is taken, and if not, why, as the vectors name it. */
    static final class Taking
    {
        final String outcome;
        @Nullable
        final String reason;

        Taking(final String outcome, @Nullable final String reason)
        {
            this.outcome = outcome;
            this.reason = reason;
        }

        boolean taken()
        {
            return TAKEN.equals(outcome);
        }
    }

    /**
     * Rule 9, in its order: it reads (rule 7) and is a message of the group; it is the first text of its message,
     * never an edit's; live, its sender's role now; from the history, a row that names its author (not one that
     * names nobody), whose role now is a manager's, which needs the author online; its at at most now + 300,
     * compared unsigned. A role not known (the author not online) is no manager's.
     */
    static Taking takeEvent(final ForumTopicRules.EventRead read, final boolean privateMessage, final boolean edit,
                            final boolean history, final boolean authorNamed, final int role, final long nowS)
    {
        if (read.event == null)
        {
            return new Taking(NOT_EVENT, read.reason);
        }
        if (privateMessage)
        {
            return new Taking(DROPPED, "private");
        }
        if (edit)
        {
            return new Taking(DROPPED, "edit");
        }
        if (history && !authorNamed)
        {
            return new Taking(DROPPED, "confirmed");
        }
        if (!GroupPhotoRules.isManager(role))
        {
            return new Taking(DROPPED, "role");
        }
        if (Long.compareUnsigned(read.event.at, nowS + CLOCK_SLACK_SECONDS) > 0)
        {
            return new Taking(DROPPED, "future");
        }
        return new Taking(TAKEN, null);
    }

    /**
     * Rule 26, for a state or a topic: only from a founder or a moderator as toxcore gives the sender now; one that
     * reads; a topic each of whose times is at most now + 300, compared unsigned.
     */
    static Taking takePacket(final PacketRead read, final int role, final long nowS)
    {
        if (!GroupPhotoRules.isManager(role))
        {
            return new Taking(DROPPED, "role");
        }
        if (read.reason != null)
        {
            return new Taking(DROPPED, "reads:" + read.reason);
        }
        if (read.topic != null)
        {
            final long latest = nowS + CLOCK_SLACK_SECONDS;
            if (Long.compareUnsigned(read.topic.openedAt, latest) > 0
                || Long.compareUnsigned(read.topic.namedAt, latest) > 0
                || Long.compareUnsigned(read.topic.stateAt, latest) > 0)
            {
                return new Taking(DROPPED, "future");
            }
        }
        return new Taking(TAKEN, null);
    }

    // ---- how the list travels (12.7) ----

    /**
     * Rule 29: what a manager that holds topics sends to a peer that joins: every topic to an observer, which cannot
     * ask, the state to anyone else; nothing from a member, from one that holds none, or from the founder of Khandaq
     * Community (rule 41).
     */
    static String atJoin(final int ourRole, final int held, final int peerRole, final boolean community)
    {
        if (!sends(ourRole, held, community))
        {
            return NOTHING;
        }
        return peerRole == GroupPhotoRules.ROLE_OBSERVER ? LIST : STATE;
    }

    /** Rules 29, 31 and 41: whether this device sends a state or topics of a group at all. */
    static boolean sends(final int ourRole, final int held, final boolean community)
    {
        return GroupPhotoRules.isManager(ourRole) && held > 0
               && !(community && ourRole == GroupPhotoRules.ROLE_FOUNDER);
    }

    /** The wait before what goes to a peer that joins (rule 29): 5 s and {@code jitterMs} of 0 to 6 s. */
    static long joinDelayMs(final int jitterMs)
    {
        return JOIN_DELAY_SECONDS * 1000L + Math.max(0, Math.min(jitterMs, (int) (JOIN_JITTER_SECONDS * 1000L)));
    }

    /**
     * Rule 30: the asks of a joiner for one join of its own. A manager's state that differs from what it holds is
     * asked about, one ask at a time, in the order the states came, each compared with what it holds when its turn
     * comes, at most 3 for the join. One instance a group, on one thread.
     */
    static final class Asking
    {
        private final ArrayDeque<String[]> waiting = new ArrayDeque<>();
        @Nullable
        private String asked;
        private int asks;

        /**
         * A state from {@code manager} (its role as toxcore gave it with the state): whom to ask now, or null. While
         * an ask waits, the state waits its turn.
         */
        @Nullable
        String state(final String manager, final int role, final String theirs, final String ours)
        {
            if (!GroupPhotoRules.isManager(role))
            {
                return null;
            }
            if (asked != null)
            {
                waiting.addLast(new String[]{manager, theirs});
                return null;
            }
            return next(manager, theirs, ours);
        }

        /** The ask waiting ended, answered or not: whom to ask next, with what this device holds now, or null. */
        @Nullable
        String settled(final String ours)
        {
            asked = null;
            while (!waiting.isEmpty())
            {
                final String[] s = waiting.pollFirst();
                final String who = next(s[0], s[1], ours);
                if (who != null)
                {
                    return who;
                }
            }
            return null;
        }

        /** The manager whose answer is awaited, or null. */
        @Nullable
        String asked()
        {
            return asked;
        }

        private String next(final String manager, final String theirs, final String ours)
        {
            if (theirs.equals(ours) || asks >= ASKS_PER_JOIN)
            {
                return null;
            }
            asks++;
            asked = manager;
            return manager;
        }
    }

    /**
     * Rule 31: the asks of a group that a manager answers: at most one of a peer in any 60 s and 10 of the group in
     * any 60 s; an ask past these is dropped, and only an ask answered counts. One instance a group, on one thread;
     * the seconds of a clock that does not go back.
     */
    static final class AnswerPace
    {
        private final ArrayDeque<Object[]> answered = new ArrayDeque<>();

        boolean answers(final String peer, final long nowS)
        {
            final Iterator<Object[]> it = answered.iterator();
            while (it.hasNext())
            {
                if (nowS - (Long) it.next()[1] >= ANSWER_PEER_SECONDS)
                {
                    it.remove();
                }
            }
            if (answered.size() >= ANSWERS_PER_MINUTE)
            {
                return false;
            }
            for (final Object[] a : answered)
            {
                if (a[0].equals(peer))
                {
                    return false;
                }
            }
            answered.addLast(new Object[]{peer, nowS});
            return true;
        }
    }

    /**
     * Rule 31: whether an ask is answered: by a manager that sends at all (rule 29), not one whose count and digest
     * are its own ({@code same}), within the pace.
     */
    static boolean answersAsk(final int ourRole, final int held, final boolean community, final boolean same,
                              final AnswerPace pace, final String peer, final long nowS)
    {
        return sends(ourRole, held, community) && !same && pace.answers(peer, nowS);
    }

    // ---- the rows (12.9) and a push preview (12.10) ----

    /**
     * Rule 35: General, then the topics held by the time of their latest message here, newest first, one with none
     * by its openedAt, one with neither last; then the ids of messages here that are not held, by their latest
     * message; of two at one time the smaller id; at most 100 rows of topics.
     *
     * @param openedAt the topics held, each with its openedAt in seconds, 0 when unknown
     * @param latestMs the time of the latest message here of each topic id but General's, in ms, as it is shown
     */
    static List<String> rows(final Map<String, Long> openedAt, final Map<String, Long> latestMs)
    {
        final List<String> held = new ArrayList<>(openedAt.keySet());
        Collections.sort(held, (a, b) -> {
            final int t = Long.compare(heldTime(b, openedAt, latestMs), heldTime(a, openedAt, latestMs));
            return t != 0 ? t : a.compareTo(b);
        });
        final List<String> others = new ArrayList<>();
        for (final String id : latestMs.keySet())
        {
            if (!openedAt.containsKey(id) && !ForumTopicRules.GENERAL.equals(id))
            {
                others.add(id);
            }
        }
        Collections.sort(others, (a, b) -> {
            final int t = Long.compare(latestMs.get(b), latestMs.get(a));
            return t != 0 ? t : a.compareTo(b);
        });
        final List<String> rows = new ArrayList<>(1 + LIMIT_TOPICS);
        rows.add(ForumTopicRules.GENERAL);
        rows.addAll(held);
        rows.addAll(others.subList(0, Math.max(0, Math.min(others.size(), LIMIT_TOPICS - held.size()))));
        return rows;
    }

    private static long heldTime(final String id, final Map<String, Long> openedAt, final Map<String, Long> latestMs)
    {
        final Long latest = latestMs.get(id);
        if (latest != null)
        {
            return latest;
        }
        final Long opened = openedAt.get(id);
        return opened == null ? 0L : opened * 1000L;
    }

    /**
     * Rule 40: the topic that the receiver's title names: none without tid (General's); the title held here for
     * tid; else tt; else {@code unnamed}.
     */
    @Nullable
    static String receiverTopic(@Nullable final String tid, @Nullable final String tt, @Nullable final String heldHere,
                                final String unnamed)
    {
        if (tid == null)
        {
            return null;
        }
        if (heldHere != null)
        {
            return heldHere;
        }
        return tt != null ? tt : unnamed;
    }

    // ---- ids ----

    static String hex(final byte[] raw)
    {
        final char[] digits = "0123456789abcdef".toCharArray();
        final char[] out = new char[raw.length * 2];
        for (int i = 0; i < raw.length; i++)
        {
            out[2 * i] = digits[(raw[i] >> 4) & 0x0F];
            out[2 * i + 1] = digits[raw[i] & 0x0F];
        }
        return new String(out);
    }

    /** A topic id's 8 bytes; the id is one that ForumTopicRules.isTopicId takes. */
    static byte[] idBytes(final String id)
    {
        final byte[] out = ForwardLine.bytes(id);
        if (out == null || out.length != ID_BYTES)
        {
            throw new IllegalArgumentException("topic id " + id);
        }
        return out;
    }
}
