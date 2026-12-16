package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * KHANDAQ (docs/GROUP-PHOTO.md): the rules of a group's photo, with nothing of toxcore, the database or the screens:
 * the three packets and what a receiver reads from them (rule 17), which state is newer (rule 12), the time a setter
 * writes (rule 13), what a state, a photo, an ask and a join come to (rules 14 to 25), whom a member asks next
 * (rule 21) and the step of the ladder a sender keeps (rule 7). Every case of tools/groups/group_photo_vectors.json
 * runs against it (GroupPhotoVectorsTest); GroupPhotos does the rest.
 */
final class GroupPhotoRules
{
    static final byte[] MAGIC = {0x66, 0x77, (byte) 0x88, 0x11, 0x34, 0x35};
    static final int VERSION = 0x02;
    static final int PKT_STATE = 0x6A;
    static final int PKT_ASK = 0x6B;
    static final int PKT_PHOTO = 0x6C;
    static final int HEAD = 8;
    static final int HASH_SIZE = 32;
    static final int STATE_SIZE = 53;
    static final int ASK_SIZE = 40;
    static final int PHOTO_HEAD = 40;
    static final int PHOTO_MAX = 36_701;
    static final int SIDE = 512;
    static final int SIDE_MAX = 1_024;
    static final int SOURCE_SIDE_MIN = 64;
    static final long CLOCK_SLACK_SECONDS = 300L;
    static final long JOIN_DELAY_SECONDS = 5L;
    static final long JOIN_JITTER_SECONDS = 6L;
    static final long ASK_WAIT_SECONDS = 10L;
    static final int ASKS_PER_STATE = 3;
    static final int TAKES_PER_DAY = 20;
    static final long ANSWER_PEER_SECONDS = 60L;
    static final int ANSWERS_PER_MINUTE = 30;
    static final long CHANGE_SECONDS = 30L;
    static final long DAY_SECONDS = 86_400L;
    static final long MINUTE_SECONDS = 60L;
    static final int FLAG_CHANGE = 0x01;
    /** The steps of rule 7, in order: a side in pixels and a JPEG quality. */
    static final int[][] LADDER = {{512, 85}, {512, 75}, {512, 65}, {512, 55}, {384, 65}, {320, 60}, {256, 55}};

    static final int ROLE_FOUNDER = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_FOUNDER.value;
    static final int ROLE_MODERATOR = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_MODERATOR.value;
    static final int ROLE_USER = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_USER.value;
    static final int ROLE_OBSERVER = ToxVars.Tox_Group_Role.TOX_GROUP_ROLE_OBSERVER.value;

    // The reasons a packet is dropped and the outcomes, as the vectors name them.
    static final String NOT_THIS_PACKET = "notThisPacket";
    static final String LENGTH = "length";
    static final String TIME = "time";
    static final String SIZE = "size";
    static final String REMOVAL_MISMATCH = "removalMismatch";
    static final String HASH = "hash";
    static final String NOT_JPEG = "notJpeg";
    static final String HASH_MISMATCH = "hashMismatch";
    static final String SIDES = "sides";
    static final String UNDECODABLE = "undecodable";
    static final String ROLE = "role";
    static final String COMMUNITY = "community";
    static final String FUTURE = "future";
    static final String ALREADY_HELD = "alreadyHeld";
    static final String NOT_THE_STATE_HELD = "notTheStateHeld";
    static final String BUDGET = "budget";
    static final String PEER_PACE = "peerPace";
    static final String PACE = "pace";
    static final String CANNOT_SEND = "cannotSend";

    static final String NEWER = "newer";
    static final String SAME = "same";
    static final String OLDER = "older";
    static final String DROPPED = "dropped";
    static final String TAKEN = "taken";
    static final String ASK_NEXT = "askNext";
    static final String PHOTO = "photo";
    static final String NOT_HELD = "notHeld";
    static final String SILENT = "silent";

    private static final byte[] ZERO_HASH = new byte[HASH_SIZE];

    private GroupPhotoRules()
    {
    }

    /** A group's state of its photo (rule 10): setAt is unsigned, size 0 and a zero hash say it has none. */
    static final class State
    {
        final long setAt;
        final int size;
        private final byte[] hash;

        State(final long setAt, final int size, final byte[] hash)
        {
            this.setAt = setAt;
            this.size = size;
            this.hash = hash.clone();
        }

        static State removed(final long setAt)
        {
            return new State(setAt, 0, ZERO_HASH);
        }

        byte[] hash()
        {
            return hash.clone();
        }

        boolean hasPhoto()
        {
            return size > 0;
        }

        boolean hashIs(@Nullable final byte[] other)
        {
            return Arrays.equals(hash, other);
        }

        /** The hash in 64 hex digits, capitals: a name for the file of its JPEG, never a line of a log (rule 33). */
        String hashHex()
        {
            return hex(hash);
        }

        @Override
        public boolean equals(final Object o)
        {
            if (!(o instanceof State))
            {
                return false;
            }
            final State s = (State) o;
            return setAt == s.setAt && size == s.size && Arrays.equals(hash, s.hash);
        }

        @Override
        public int hashCode()
        {
            return 31 * (31 * Long.hashCode(setAt) + size) + Arrays.hashCode(hash);
        }
    }

    // ---- the packets (section 4) ----

    static byte[] statePacket(final int flags, final long setAt, final int size, final byte[] hash)
    {
        return head(STATE_SIZE, PKT_STATE).put((byte) flags).putLong(setAt).putInt(size).put(hash).array();
    }

    static byte[] statePacket(final boolean change, final State state)
    {
        return statePacket(change ? FLAG_CHANGE : 0, state.setAt, state.size, state.hash);
    }

    static byte[] askPacket(final byte[] hash)
    {
        return head(ASK_SIZE, PKT_ASK).put(hash).array();
    }

    /** {@code 02 6C}: the JPEG whose SHA-256 is the hash, or none at all for "I do not hold it". */
    static byte[] photoPacket(final byte[] hash, @Nullable final byte[] jpeg)
    {
        final byte[] bytes = jpeg == null ? new byte[0] : jpeg;
        return head(PHOTO_HEAD + bytes.length, PKT_PHOTO).put(hash).put(bytes).array();
    }

    private static ByteBuffer head(final int size, final int id)
    {
        return ByteBuffer.allocate(size).put(MAGIC).put((byte) VERSION).put((byte) id);
    }

    /** The id of a packet of this contract ({@link #PKT_STATE}, {@link #PKT_ASK}, {@link #PKT_PHOTO}), 0 otherwise. */
    static int idOf(@Nullable final byte[] data, final long length)
    {
        if (data == null || length < HEAD || length > data.length)
        {
            return 0;
        }
        for (int i = 0; i < MAGIC.length; i++)
        {
            if (data[i] != MAGIC[i])
            {
                return 0;
            }
        }
        if ((data[6] & 0xFF) != VERSION)
        {
            return 0;
        }
        final int id = data[7] & 0xFF;
        return (id == PKT_STATE || id == PKT_ASK || id == PKT_PHOTO) ? id : 0;
    }

    private static boolean ours(final byte[] data, final int id)
    {
        return idOf(data, data.length) == id;
    }

    /** A state packet read (rule 17): the state and its bit "a change", or the reason it is dropped. */
    static final class StateRead
    {
        @Nullable
        final State state;
        final boolean change;
        @Nullable
        final String reason;

        private StateRead(@Nullable final State state, final boolean change, @Nullable final String reason)
        {
            this.state = state;
            this.change = change;
            this.reason = reason;
        }
    }

    static StateRead readState(final byte[] data)
    {
        if (!ours(data, PKT_STATE))
        {
            return new StateRead(null, false, NOT_THIS_PACKET);
        }
        if (data.length != STATE_SIZE)
        {
            return new StateRead(null, false, LENGTH);
        }
        final ByteBuffer b = ByteBuffer.wrap(data, HEAD, STATE_SIZE - HEAD);
        final int flags = b.get() & 0xFF;
        final long setAt = b.getLong();
        final long size = b.getInt() & 0xFFFFFFFFL;
        final byte[] hash = new byte[HASH_SIZE];
        b.get(hash);
        if (setAt == 0L)
        {
            return new StateRead(null, false, TIME);
        }
        if (size > PHOTO_MAX)
        {
            return new StateRead(null, false, SIZE);
        }
        if ((size == 0L) != Arrays.equals(hash, ZERO_HASH))
        {
            return new StateRead(null, false, REMOVAL_MISMATCH);
        }
        return new StateRead(new State(setAt, (int) size, hash), (flags & FLAG_CHANGE) != 0, null);
    }

    /** The hash an ask wants, or null when the ask is dropped; {@link #askReason} says why. */
    @Nullable
    static byte[] readAsk(final byte[] data)
    {
        return askReason(data) == null ? Arrays.copyOfRange(data, HEAD, ASK_SIZE) : null;
    }

    @Nullable
    static String askReason(final byte[] data)
    {
        if (!ours(data, PKT_ASK))
        {
            return NOT_THIS_PACKET;
        }
        if (data.length != ASK_SIZE)
        {
            return LENGTH;
        }
        if (Arrays.equals(Arrays.copyOfRange(data, HEAD, ASK_SIZE), ZERO_HASH))
        {
            return HASH;
        }
        return null;
    }

    /** A photo packet read (rule 17): its hash and JPEG (none: "I do not hold it"), or the reason it is dropped. */
    static final class PhotoRead
    {
        @Nullable
        final byte[] hash;
        @Nullable
        final byte[] jpeg;
        final int width;
        final int height;
        @Nullable
        final String reason;

        private PhotoRead(@Nullable final byte[] hash, @Nullable final byte[] jpeg, final int width, final int height,
                          @Nullable final String reason)
        {
            this.hash = hash;
            this.jpeg = jpeg;
            this.width = width;
            this.height = height;
            this.reason = reason;
        }

        static PhotoRead dropped(final String reason)
        {
            return new PhotoRead(null, null, 0, 0, reason);
        }

        boolean held()
        {
            return jpeg != null && jpeg.length > 0;
        }
    }

    static PhotoRead readPhoto(final byte[] data)
    {
        if (!ours(data, PKT_PHOTO))
        {
            return PhotoRead.dropped(NOT_THIS_PACKET);
        }
        if (data.length < PHOTO_HEAD || data.length > PHOTO_HEAD + PHOTO_MAX)
        {
            return PhotoRead.dropped(LENGTH);
        }
        final byte[] hash = Arrays.copyOfRange(data, HEAD, PHOTO_HEAD);
        if (Arrays.equals(hash, ZERO_HASH))
        {
            return PhotoRead.dropped(HASH);
        }
        final byte[] jpeg = Arrays.copyOfRange(data, PHOTO_HEAD, data.length);
        if (jpeg.length == 0)
        {
            return new PhotoRead(hash, jpeg, 0, 0, null);
        }
        if (!startsAsJpeg(jpeg))
        {
            return PhotoRead.dropped(NOT_JPEG);
        }
        if (!Arrays.equals(sha256(jpeg), hash))
        {
            return PhotoRead.dropped(HASH_MISMATCH);
        }
        final int[] sides = jpegSides(jpeg);
        if (sides == null)
        {
            return PhotoRead.dropped(UNDECODABLE);
        }
        if (sides[0] < 1 || sides[0] > SIDE_MAX || sides[1] < 1 || sides[1] > SIDE_MAX)
        {
            return PhotoRead.dropped(SIDES);
        }
        return new PhotoRead(hash, jpeg, sides[0], sides[1], null);
    }

    static boolean startsAsJpeg(final byte[] jpeg)
    {
        return jpeg.length >= 3 && (jpeg[0] & 0xFF) == 0xFF && (jpeg[1] & 0xFF) == 0xD8 && (jpeg[2] & 0xFF) == 0xFF;
    }

    /** The width and height of the first frame header of a JPEG, or null (section 2, rule 9). */
    @Nullable
    static int[] jpegSides(final byte[] d)
    {
        if (!startsAsJpeg(d))
        {
            return null;
        }
        int i = 2;
        while (i + 4 <= d.length)
        {
            if ((d[i] & 0xFF) != 0xFF)
            {
                return null;
            }
            final int marker = d[i + 1] & 0xFF;
            if (marker == 0xFF)
            {
                i += 1;
                continue;
            }
            if (marker == 0x01 || marker == 0xD8 || (marker >= 0xD0 && marker <= 0xD7))
            {
                i += 2;
                continue;
            }
            if (marker == 0xD9 || marker == 0xDA)
            {
                return null;
            }
            final int length = u16(d, i + 2);
            if (length < 2)
            {
                return null;
            }
            if (isFrameHeader(marker))
            {
                if (i + 9 > d.length)
                {
                    return null;
                }
                return new int[]{u16(d, i + 7), u16(d, i + 5)};
            }
            i += 2 + length;
        }
        return null;
    }

    private static boolean isFrameHeader(final int marker)
    {
        return marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC;
    }

    private static int u16(final byte[] d, final int at)
    {
        return ((d[at] & 0xFF) << 8) | (d[at + 1] & 0xFF);
    }

    // ---- the state a member holds (sections 3 and 5) ----

    /** Which of two states is newer (rule 12): above 0 when {@code a} is. */
    static int compare(final State a, final State b)
    {
        final int byTime = Long.compareUnsigned(a.setAt, b.setAt);
        if (byTime != 0)
        {
            return byTime;
        }
        for (int i = 0; i < HASH_SIZE; i++)
        {
            final int d = (a.hash[i] & 0xFF) - (b.hash[i] & 0xFF);
            if (d != 0)
            {
                return d;
            }
        }
        return 0;
    }

    static boolean isManager(final int role)
    {
        return role == ROLE_FOUNDER || role == ROLE_MODERATOR;
    }

    /** What a member holds after a state packet (rules 12 to 15). */
    static final class StateOutcome
    {
        final String outcome;
        @Nullable
        final String reason;
        @Nullable
        final State held;
        /** A change its setter sent at the moment of it, newer than what was held: the line of rule 37. */
        final boolean change;
        final boolean wantPhoto;
        final boolean photoGone;

        StateOutcome(final String outcome, @Nullable final String reason, @Nullable final State held,
                     final boolean change, final boolean wantPhoto, final boolean photoGone)
        {
            this.outcome = outcome;
            this.reason = reason;
            this.held = held;
            this.change = change;
            this.wantPhoto = wantPhoto;
            this.photoGone = photoGone;
        }
    }

    static StateOutcome takeState(@Nullable final State held, final boolean havePhoto, final byte[] packet,
                                  final int senderRole, final boolean community, final long now)
    {
        if (community)
        {
            return new StateOutcome(DROPPED, COMMUNITY, held, false, false, false);
        }
        final StateRead read = readState(packet);
        if (read.state == null)
        {
            return new StateOutcome(DROPPED, read.reason, held, false, false, false);
        }
        if (!isManager(senderRole))
        {
            return new StateOutcome(DROPPED, ROLE, held, false, false, false);
        }
        if (Long.compareUnsigned(read.state.setAt, now + CLOCK_SLACK_SECONDS) > 0)
        {
            return new StateOutcome(DROPPED, FUTURE, held, false, false, false);
        }
        final State state = read.state;
        if (held == null || compare(state, held) > 0)
        {
            return new StateOutcome(NEWER, null, state, read.change, state.hasPhoto(),
                                    held != null && held.hasPhoto());
        }
        if (compare(state, held) == 0)
        {
            return new StateOutcome(SAME, null, held, false, held.hasPhoto() && !havePhoto, false);
        }
        return new StateOutcome(OLDER, null, held, false, false, false);
    }

    /** The time a setter writes into a change (rule 13). */
    static long setAtFor(@Nullable final State held, final long now)
    {
        return held == null ? now : Math.max(now, held.setAt + 1L);
    }

    /** Whether the JPEG of a photo packet is taken (rules 9, 17 and 23). */
    static final class PhotoOutcome
    {
        final String outcome;
        @Nullable
        final String reason;
        @Nullable
        final PhotoRead read;

        PhotoOutcome(final String outcome, @Nullable final String reason, @Nullable final PhotoRead read)
        {
            this.outcome = outcome;
            this.reason = reason;
            this.read = read;
        }
    }

    static PhotoOutcome takePhoto(@Nullable final State held, final boolean havePhoto, final byte[] packet,
                                  final List<Long> takenAt, final long now)
    {
        final PhotoRead read = readPhoto(packet);
        if (read.reason != null)
        {
            return new PhotoOutcome(DROPPED, read.reason, null);
        }
        if (held == null || !held.hasPhoto() || !held.hashIs(read.hash))
        {
            return new PhotoOutcome(DROPPED, NOT_THE_STATE_HELD, null);
        }
        if (!read.held())
        {
            return new PhotoOutcome(ASK_NEXT, null, read);
        }
        if (havePhoto)
        {
            return new PhotoOutcome(DROPPED, ALREADY_HELD, null);
        }
        if (read.jpeg.length != held.size)
        {
            return new PhotoOutcome(DROPPED, SIZE, null);
        }
        if (within(takenAt, now, DAY_SECONDS) >= TAKES_PER_DAY)
        {
            return new PhotoOutcome(DROPPED, BUDGET, null);
        }
        return new PhotoOutcome(TAKEN, null, read);
    }

    /** How many of the times are less than {@code span} seconds before now. */
    static int within(final Collection<Long> times, final long now, final long span)
    {
        int n = 0;
        for (final Long t : times)
        {
            if (t != null && now - t < span)
            {
                n++;
            }
        }
        return n;
    }

    /** What a member asked answers (rules 22 and 25): {@link #PHOTO}, {@link #NOT_HELD} or {@link #SILENT}. */
    static final class Answer
    {
        final String outcome;
        @Nullable
        final String reason;

        Answer(final String outcome, @Nullable final String reason)
        {
            this.outcome = outcome;
            this.reason = reason;
        }
    }

    static Answer answer(final byte[] packet, @Nullable final State held, final boolean havePhoto,
                         final boolean community, final int ourRole, @Nullable final Long lastAnswerToPeer,
                         final Collection<Long> answeredAt, final long now)
    {
        final String reason = askReason(packet);
        if (reason != null)
        {
            return new Answer(SILENT, reason);
        }
        if (community || ourRole == ROLE_OBSERVER)
        {
            return new Answer(SILENT, CANNOT_SEND);
        }
        if (lastAnswerToPeer != null && now - lastAnswerToPeer < ANSWER_PEER_SECONDS)
        {
            return new Answer(SILENT, PEER_PACE);
        }
        if (within(answeredAt, now, MINUTE_SECONDS) >= ANSWERS_PER_MINUTE)
        {
            return new Answer(SILENT, PACE);
        }
        if (held == null || !held.hashIs(readAsk(packet)) || !havePhoto)
        {
            return new Answer(NOT_HELD, null);
        }
        return new Answer(PHOTO, null);
    }

    /** What a founder or moderator sends to a peer that joins (rule 20): {state, photo}. */
    static boolean[] join(final boolean community, final int ourRole, final int peerRole, @Nullable final State held,
                          final boolean havePhoto, final String ourKey, final Collection<String> managersOnline)
    {
        if (community || !isManager(ourRole) || held == null)
        {
            return new boolean[]{false, false};
        }
        final boolean photo = peerRole == ROLE_OBSERVER && held.hasPhoto() && havePhoto
                              && key(ourKey).equals(lowest(managersOnline));
        return new boolean[]{true, photo};
    }

    @Nullable
    private static String lowest(final Collection<String> keys)
    {
        String lowest = null;
        for (final String k : keys)
        {
            final String key = key(k);
            if (lowest == null || key.compareTo(lowest) < 0)
            {
                lowest = key;
            }
        }
        return lowest;
    }

    /** A member's key in the group as it is compared here: hex digits in capitals. */
    static String key(@Nullable final String key)
    {
        return key == null ? "" : key.toUpperCase(Locale.ROOT);
    }

    /**
     * Whom a member asks next for the JPEG of the state it holds (rule 21): the senders of that state in the order they
     * sent it, one at a time, each once, three at most; null for nobody.
     */
    @Nullable
    static String nextAsk(final List<String> senders, final Collection<String> asked, final Collection<String> online)
    {
        if (asked.size() >= ASKS_PER_STATE)
        {
            return null;
        }
        for (final String peer : senders)
        {
            if (!asked.contains(peer) && online.contains(peer))
            {
                return peer;
            }
        }
        return null;
    }

    /** The step a sender keeps (rule 7): the first whose JPEG fits; -1 when none does. */
    static int ladder(final int[] sizes)
    {
        for (int i = 0; i < sizes.length; i++)
        {
            if (sizes[i] <= PHOTO_MAX)
            {
                return i;
            }
        }
        return -1;
    }

    static byte[] sha256(final byte[] data)
    {
        try
        {
            return MessageDigest.getInstance("SHA-256").digest(data);
        }
        catch (Exception e)
        {
            throw new IllegalStateException(e);
        }
    }

    static String hex(final byte[] bytes)
    {
        final StringBuilder s = new StringBuilder(bytes.length * 2);
        for (final byte b : bytes)
        {
            s.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
        }
        return s.toString();
    }
}
