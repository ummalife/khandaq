package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md): the rules of a group's moderation, with nothing of toxcore, the store or
 * the screens: the packets {@code 02 6F} and {@code 02 70} and what a receiver reads from them (rules 17 to 21), the
 * words of the founder of Khandaq Community in packet 162 (rules 57 and 58), which entry is newer and what a device
 * holds within its limits (rules 12 and 16), the time a writer sets (rule 13), whether an entry is taken (rule 14),
 * what travels at a join, an ask and an answer (rules 24 to 28), what an entry keeps out (rules 31, 32, 36 and 37),
 * what our device does when it is removed or banned (rules 39 to 41), and what the sheet, the member menu and the ban
 * list offer (rules 6 to 10, 43 to 45 and 52). Every case of tools/groups/group_moderation_vectors.json that is an
 * app's runs against it (GroupModerationVectorsTest).
 */
final class GroupModerationRules
{
    static final int VERSION = 0x02;
    static final int PKT_ENTRIES = 0x6F;
    static final int PKT_STATE = 0x70;
    /** The magic, the version and the id. */
    static final int HEAD = 8;
    /** The head, the flags and how many entries follow. */
    static final int ENTRIES_HEAD = 10;
    static final int ENTRY_SIZE = 74;
    static final int KEY_SIZE = 32;
    static final int ENTRIES_PER_PACKET = 18;
    static final int STATE_SIZE = 43;
    static final int FLAG_CHANGE = 0x01;
    static final int FLAG_LAST = 0x02;

    static final int KIND_BAN = 1;
    static final int KIND_UNBAN = 2;
    static final int KIND_PURGE = 3;
    static final int KIND_DELETION = 4;
    static final int ANCHOR_NONE = 0;
    static final int ANCHOR_TEXT = 1;
    static final int ANCHOR_FILE = 2;
    static final int STATE_KIND_STATE = 1;
    static final int STATE_KIND_ASK = 2;
    static final String DIGEST_LABEL = "KQ moderation 1";

    static final long CLOCK_SLACK_SECONDS = 300L;
    static final int LIMIT_REGISTERS = 512;
    static final int LIMIT_DELETIONS = 256;
    static final long JOIN_DELAY_SECONDS = 5L;
    static final long JOIN_JITTER_SECONDS = 6L;
    static final long ASK_WAIT_SECONDS = 10L;
    static final int ASKS_PER_JOIN = 3;
    static final long ANSWER_PEER_SECONDS = 60L;
    static final int ANSWERS_PER_MINUTE = 10;
    static final int FOUNDER_ANSWERS_PER_MINUTE = 60;
    static final long FOUNDER_REMOVE_SECONDS = 3L;
    static final long REMOVE_DELAY_SECONDS = 5L;
    static final long REMOVE_JITTER_SECONDS = 4L;

    /** Packet 162 of the founder (section 10.4): its id, "KQ" and the version, then why. */
    static final byte[] PROOF_PREFIX = {(byte) 0xA2, 0x4B, 0x51, 0x01};
    static final int WHY_WORD = 0x06;
    static final int WHY_ROLE_ASK = 0x07;
    static final int WHY_RESULT = 0x08;
    static final int WORD_SIZE = 38;
    static final int ROLE_ASK_SIZE = 74;
    static final int RESULT_SIZE = 10;
    static final long WORD_CHECK_SECONDS = 10L;
    static final long ROLE_ANSWER_SECONDS = 10L;

    static final int RESULT_DONE = 0x00;
    static final int RESULT_NOT_IN_GROUP = 0x01;
    static final int RESULT_NOT_ALLOWED = 0x02;
    static final int RESULT_ALREADY = 0x03;
    static final int RESULT_REFUSED = 0x04;
    static final int RESULT_NOT_ADMIN = 0x05;
    static final int RESULT_TOO_MANY = 0x06;
    /** The results of a why 08 as the vectors name them, by value; any other value is read as refused (rule 57). */
    static final List<String> RESULT_NAMES = Collections.unmodifiableList(
            Arrays.asList("done", "notInGroup", "notAllowed", "already", "refused", "notAdmin", "tooMany"));

    /** A role that toxcore does not give: a peer it does not know yet, or a group that we left. */
    static final int ROLE_NONE = -1;

    // The outcomes and the reasons, as the vectors name them.
    static final String TAKEN = "taken";
    static final String SAME = "same";
    static final String OLDER = "older";
    static final String LIMIT = "limit";
    static final String DROPPED = "dropped";
    static final String PASSED_OVER = "passedOver";

    static final String NOT_THIS_PACKET = "notThisPacket";
    static final String LENGTH = "length";
    static final String COUNT = "count";
    static final String KIND = "kind";
    static final String KEY = "key";
    static final String TIME = "time";
    static final String ANCHOR = "anchor";
    static final String ADMIN = "admin";
    static final String ROLE = "role";
    static final String FUTURE = "future";
    static final String SELF = "self";
    static final String FOUNDER = "founder";
    static final String MODERATOR = "moderator";

    /** What keeps a message out (rule 36). */
    static final String BY_DELETION = "deletion";
    static final String BY_PURGE = "purge";
    static final String BY_BAN = "ban";

    /** How a message comes (rule 36), or a row held that a serve would send (rule 37). */
    static final String WAY_LIVE = "live";
    static final String WAY_HISTORY = "history";
    static final String WAY_HELD = "held";
    /** What comes live from a member (rule 32). */
    static final String WHAT_MESSAGE = "message";
    static final String WHAT_FILE = "file";
    static final String WHAT_EDIT = "edit";
    static final String WHAT_REACTION = "reaction";
    static final String WHAT_DELETE = "delete";

    /** The lines of rules 39 and 40. */
    static final String LINE_REMOVED = "removed";
    static final String LINE_BANNED = "banned";
    static final String JOIN_ALLOWED = "allowed";
    static final String JOIN_REFUSED = "refused";

    /** The boxes of the sheet (rule 7), the items of the member menu (rules 43 and 52). */
    static final String BOX_REPORT = "report";
    static final String BOX_DELETE_ALL = "deleteAll";
    static final String BOX_BAN = "ban";
    static final String BOX_MAKE_OBSERVER = "makeObserver";
    static final String ITEM_BAN = "ban";
    static final String ITEM_UNBAN = "unban";
    static final String ITEM_MAKE_MODERATOR = "makeModerator";
    static final String ITEM_MAKE_MEMBER = "makeMember";

    /** What a manager sends a banned peer that joins (rule 28). */
    static final String SEND_AT_JOIN = "atJoin";
    static final String SEND_BEFORE_REMOVAL = "beforeRemoval";

    private static final byte[] ZERO_KEY = new byte[KEY_SIZE];

    /** The red step of the series: the code of this rule comes in the next commit. */
    private static UnsupportedOperationException notYet(final int rule)
    {
        return new UnsupportedOperationException("docs/GROUP-MODERATION.md rule " + rule + " is not here yet");
    }

    private GroupModerationRules()
    {
    }

    // ---- an entry (rule 18) ----

    /** One entry, as its 74 bytes; entries compare as their bytes, unsigned (rules 16, 19 and 27). */
    static final class Entry implements Comparable<Entry>
    {
        private final byte[] raw;

        private Entry(final byte[] raw)
        {
            this.raw = raw;
        }

        /** The entry of these fields, as a writer lays it out; the fields are not checked (readEntry does that). */
        static Entry of(final int kind, final byte[] key, final long at, final int anchorKind, final byte[] anchor)
        {
            final ByteBuffer b = ByteBuffer.allocate(ENTRY_SIZE);
            b.put((byte) kind).put(key, 0, KEY_SIZE).putLong(at).put((byte) anchorKind).put(anchor, 0, KEY_SIZE);
            return new Entry(b.array());
        }

        static Entry ban(final byte[] key, final long at)
        {
            return of(KIND_BAN, key, at, ANCHOR_NONE, ZERO_KEY);
        }

        static Entry unban(final byte[] key, final long at)
        {
            return of(KIND_UNBAN, key, at, ANCHOR_NONE, ZERO_KEY);
        }

        static Entry purge(final byte[] key, final long at)
        {
            return of(KIND_PURGE, key, at, ANCHOR_NONE, ZERO_KEY);
        }

        /** The deletion of a text by its id, the u32 of its {@code 01 42} (rule 18). */
        static Entry deletionOfText(final byte[] key, final long at, final long textId)
        {
            return of(KIND_DELETION, key, at, ANCHOR_TEXT, textAnchor(textId));
        }

        /** The deletion of a file by its 32-byte id. */
        static Entry deletionOfFile(final byte[] key, final long at, final byte[] fileId)
        {
            return of(KIND_DELETION, key, at, ANCHOR_FILE, fileId);
        }

        int kind()
        {
            return raw[0] & 0xFF;
        }

        byte[] key()
        {
            return Arrays.copyOfRange(raw, 1, 1 + KEY_SIZE);
        }

        /** The key in upper-case hex, as the app keeps a member's key. */
        String keyHex()
        {
            return GroupContactPackets.toHex(raw, 1, KEY_SIZE);
        }

        /** Unsigned, as the packet carries it. */
        long at()
        {
            return ByteBuffer.wrap(raw, 1 + KEY_SIZE, 8).getLong();
        }

        int anchorKind()
        {
            return raw[1 + KEY_SIZE + 8] & 0xFF;
        }

        byte[] anchor()
        {
            return Arrays.copyOfRange(raw, ENTRY_SIZE - KEY_SIZE, ENTRY_SIZE);
        }

        String anchorHex()
        {
            return GroupContactPackets.toHex(raw, ENTRY_SIZE - KEY_SIZE, KEY_SIZE);
        }

        /** The id of the text a deletion names, unsigned; 0 for any other entry. */
        long textId()
        {
            if (kind() != KIND_DELETION || anchorKind() != ANCHOR_TEXT)
            {
                return 0L;
            }
            return ByteBuffer.wrap(raw, ENTRY_SIZE - KEY_SIZE, 4).getInt() & 0xFFFFFFFFL;
        }

        byte[] bytes()
        {
            return raw.clone();
        }

        String hex()
        {
            return GroupContactPackets.toHex(raw, 0, ENTRY_SIZE);
        }

        boolean isRegister()
        {
            return kind() == KIND_BAN || kind() == KIND_UNBAN;
        }

        @Override
        public int compareTo(final Entry other)
        {
            return compareBytes(raw, other.raw);
        }

        @Override
        public boolean equals(final Object other)
        {
            return other instanceof Entry && Arrays.equals(raw, ((Entry) other).raw);
        }

        @Override
        public int hashCode()
        {
            return Arrays.hashCode(raw);
        }

        @Override
        public String toString()
        {
            return "Entry(" + kind() + ", " + Long.toUnsignedString(at()) + ")";
        }
    }

    /** A text's anchor: its id in the first 4 bytes, 28 zero bytes after it (rule 18). */
    static byte[] textAnchor(final long textId)
    {
        return ByteBuffer.allocate(KEY_SIZE).putInt((int) textId).array();
    }

    /** Unsigned, byte by byte, then the shorter first. */
    static int compareBytes(final byte[] a, final byte[] b)
    {
        final int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++)
        {
            final int byByte = Integer.compare(a[i] & 0xFF, b[i] & 0xFF);
            if (byByte != 0)
            {
                return byByte;
            }
        }
        return Integer.compare(a.length, b.length);
    }

    /** An entry read, or the reason it is passed over: the first check of rule 20 that fails. */
    static final class EntryRead
    {
        @Nullable
        final Entry entry;
        @Nullable
        final String reason;

        EntryRead(@Nullable final Entry entry, @Nullable final String reason)
        {
            this.entry = entry;
            this.reason = reason;
        }
    }

    /** The 74 bytes at {@code offset}: an entry, or why it is passed over (rules 18 and 20). */
    static EntryRead readEntry(final byte[] data, final int offset)
    {
        throw notYet(20);
    }

    private static boolean zeroFrom(final byte[] bytes, final int from)
    {
        for (int i = from; i < bytes.length; i++)
        {
            if (bytes[i] != 0)
            {
                return false;
            }
        }
        return true;
    }

    // ---- the packets (section 4) ----

    /** Whether a group's custom packet is this contract's: {@code 02 6F} or {@code 02 70}, whatever its length. */
    static boolean isOurs(@Nullable final byte[] data, final long length)
    {
        if (data == null || length < HEAD || data.length < length)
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
        final int id = data[7] & 0xFF;
        return (data[6] & 0xFF) == VERSION && (id == PKT_ENTRIES || id == PKT_STATE);
    }

    private static boolean isPacket(final byte[] data, final int id)
    {
        return isOurs(data, data.length) && (data[7] & 0xFF) == id;
    }

    /** {@code 02 6F}: the flags and up to 18 entries (rule 17). */
    static byte[] entriesPacket(final int flags, final List<Entry> entries)
    {
        throw notYet(17);
    }

    /** What a receiver reads from a {@code 02 6F}: its bits and its entries, or why it drops it (rule 20). */
    static final class EntriesRead
    {
        final boolean change;
        final boolean last;
        final List<EntryRead> entries;
        @Nullable
        final String reason;

        EntriesRead(final boolean change, final boolean last, final List<EntryRead> entries,
                    @Nullable final String reason)
        {
            this.change = change;
            this.last = last;
            this.entries = entries;
            this.reason = reason;
        }

        boolean dropped()
        {
            return reason != null;
        }
    }

    static EntriesRead readEntries(final byte[] data)
    {
        throw notYet(20);
    }

    private static EntriesRead dropEntries(final String reason)
    {
        return new EntriesRead(false, false, Collections.emptyList(), reason);
    }

    /** {@code 02 70}: a manager's state or a joiner's ask, its count and its digest (rule 21). */
    static byte[] statePacket(final int kind, final int count, final byte[] digest)
    {
        throw notYet(21);
    }

    /** What a receiver reads from a {@code 02 70}, or why it drops it (rule 20). The count is not checked. */
    static final class StateRead
    {
        final int kind;
        final int count;
        @Nullable
        final byte[] digest;
        @Nullable
        final String reason;

        StateRead(final int kind, final int count, @Nullable final byte[] digest, @Nullable final String reason)
        {
            this.kind = kind;
            this.count = count;
            this.digest = digest;
            this.reason = reason;
        }

        boolean dropped()
        {
            return reason != null;
        }
    }

    static StateRead readState(final byte[] data)
    {
        throw notYet(20);
    }

    // ---- packet 162 of the founder (section 10.4) ----

    /** Whether a friend's packet 162 is one of the founder's words: why 06, 07 or 08, whatever its length. */
    static boolean isFounderPacket(@Nullable final byte[] data)
    {
        if (data == null || data.length < PROOF_PREFIX.length + 1)
        {
            return false;
        }
        for (int i = 0; i < PROOF_PREFIX.length; i++)
        {
            if (data[i] != PROOF_PREFIX[i])
            {
                return false;
            }
        }
        final int why = data[PROOF_PREFIX.length] & 0xFF;
        return why == WHY_WORD || why == WHY_ROLE_ASK || why == WHY_RESULT;
    }

    static byte[] wordPacket(final byte[] chatId, final int admin)
    {
        throw notYet(57);
    }

    static byte[] roleAskPacket(final byte[] chatId, final byte[] member, final int role, final long nonce)
    {
        throw notYet(57);
    }

    static byte[] resultPacket(final long nonce, final int result)
    {
        throw notYet(57);
    }

    /** What a receiver reads from a why 06, 07 or 08, or why it drops it (rule 58). */
    static final class ProofRead
    {
        final int why;
        @Nullable
        final byte[] chatId;
        final int admin;
        @Nullable
        final byte[] member;
        final int role;
        /** Unsigned. */
        final long nonce;
        final int value;
        @Nullable
        final String reason;

        ProofRead(final int why, @Nullable final byte[] chatId, final int admin, @Nullable final byte[] member,
                  final int role, final long nonce, final int value, @Nullable final String reason)
        {
            this.why = why;
            this.chatId = chatId;
            this.admin = admin;
            this.member = member;
            this.role = role;
            this.nonce = nonce;
            this.value = value;
            this.reason = reason;
        }

        boolean dropped()
        {
            return reason != null;
        }

        /** A why 08's result by its name; any value past the table is read as refused (rule 57). */
        String result()
        {
            return value >= 0 && value < RESULT_NAMES.size() ? RESULT_NAMES.get(value) : RESULT_NAMES.get(
                    RESULT_REFUSED);
        }
    }

    static ProofRead readProof(final byte[] data)
    {
        throw notYet(58);
    }

    private static ProofRead dropProof(final String reason)
    {
        return new ProofRead(0, null, 0, null, 0, 0L, 0, reason);
    }

    // ---- what a device holds (section 3) ----

    /** What an entry offered to a store comes to (rules 12 and 16), and the entry that went for it. */
    static final class Offer
    {
        final String outcome;
        @Nullable
        final Entry gone;

        Offer(final String outcome, @Nullable final Entry gone)
        {
            this.outcome = outcome;
            this.gone = gone;
        }

        boolean taken()
        {
            return TAKEN.equals(outcome);
        }
    }

    /**
     * The entries of one group on one device (rules 11, 12 and 16): ban, unban and purge together in one store of at
     * most 512, deletions in one of at most 256. A key's register is its ban or its unban; it has one purge; it has one
     * deletion of each anchor. Not thread-safe: one thread owns it.
     */
    static final class Store
    {
        private final int registersLimit;
        private final int deletionsLimit;
        private final Map<String, Entry> registers = new HashMap<>();
        private final Map<String, Entry> deletions = new HashMap<>();

        Store()
        {
            this(LIMIT_REGISTERS, LIMIT_DELETIONS);
        }

        /** A store of other limits: for the tests of their order. */
        Store(final int registersLimit, final int deletionsLimit)
        {
            this.registersLimit = registersLimit;
            this.deletionsLimit = deletionsLimit;
        }

        /** An entry that passed every other check of rule 14: newer, the same, older, or past the limit. */
        Offer offer(final Entry e)
        {
            throw notYet(16);
        }

        /** Every entry held, in ascending order of its bytes (rules 19 and 27). */
        List<Entry> entries()
        {
            throw notYet(19);
        }

        int count()
        {
            return registers.size() + deletions.size();
        }

        byte[] digest()
        {
            return GroupModerationRules.digest(entries());
        }

        /** The ban or the unban held for a key, or null. */
        @Nullable
        Entry register(final String keyHex)
        {
            return registers.get(registerSlot(KIND_BAN, keyHex));
        }

        @Nullable
        Entry purge(final String keyHex)
        {
            return registers.get(registerSlot(KIND_PURGE, keyHex));
        }

        @Nullable
        Entry deletion(final String keyHex, final int anchorKind, final byte[] anchor)
        {
            return deletions.get(deletionSlot(keyHex, anchorKind, anchor));
        }

        /** Whether a key is banned here: its register is a ban (rule 11). */
        boolean banned(final String keyHex)
        {
            final Entry e = register(keyHex);
            return e != null && e.kind() == KIND_BAN;
        }

        /** The bans held, the newest first, of two at one second the smaller key first (rule 44). */
        List<Entry> bans()
        {
            final List<Entry> out = new ArrayList<>();
            for (final Entry e : registers.values())
            {
                if (e.kind() == KIND_BAN)
                {
                    out.add(e);
                }
            }
            Collections.sort(out, (a, b) -> {
                final int byAt = Long.compareUnsigned(b.at(), a.at());
                return byAt != 0 ? byAt : a.keyHex().compareTo(b.keyHex());
            });
            return out;
        }

        /** The deletions and the purge held for a key: what keeps its messages out (rule 36). */
        List<Entry> about(final String keyHex)
        {
            final String k = upper(keyHex);
            final List<Entry> out = new ArrayList<>();
            final Entry purge = purge(k);
            if (purge != null)
            {
                out.add(purge);
            }
            for (final Entry e : deletions.values())
            {
                if (e.keyHex().equals(k))
                {
                    out.add(e);
                }
            }
            return out;
        }
    }

    private static String upper(final String keyHex)
    {
        return keyHex.toUpperCase(Locale.ROOT);
    }

    private static String registerSlot(final int kind, final String keyHex)
    {
        return (kind == KIND_PURGE ? "p:" : "r:") + upper(keyHex);
    }

    private static String deletionSlot(final String keyHex, final int anchorKind, final byte[] anchor)
    {
        return upper(keyHex) + ":" + anchorKind + ":" + GroupContactPackets.toHex(anchor, 0, KEY_SIZE);
    }

    private static String slotOf(final Entry e)
    {
        if (e.kind() == KIND_DELETION)
        {
            return deletionSlot(e.keyHex(), e.anchorKind(), e.anchor());
        }
        return registerSlot(e.kind(), e.keyHex());
    }

    /** Rule 12: the greater {@code at}, unsigned; at an equal {@code at} in a register, the ban. */
    static boolean newer(final Entry e, final Entry held)
    {
        throw notYet(12);
    }

    /** Rule 16: the smaller {@code at} goes first; of two at the same {@code at}, the one whose bytes are greater. */
    static boolean goesBefore(final Entry a, final Entry b)
    {
        throw notYet(16);
    }

    /** Rule 19: SHA-256 over the 15 bytes of the label, then every entry in ascending order of its bytes. */
    static byte[] digest(final Collection<Entry> entries)
    {
        throw notYet(19);
    }

    /** Rule 1, by roles: the founder anyone but the founder, a moderator a member or an observer. */
    static boolean mayModerate(final int actor, final int target)
    {
        throw notYet(1);
    }

    /** What an entry from a sender comes to (rule 14), and the entry it took or that went for it. */
    static final class Taken
    {
        final String outcome;
        @Nullable
        final String reason;
        @Nullable
        final Entry entry;
        @Nullable
        final Entry gone;

        Taken(final String outcome, @Nullable final String reason, @Nullable final Entry entry,
              @Nullable final Entry gone)
        {
            this.outcome = outcome;
            this.reason = reason;
            this.entry = entry;
            this.gone = gone;
        }

        boolean taken()
        {
            return TAKEN.equals(outcome);
        }
    }

    /**
     * Rule 14, in its order, for the 74 bytes at {@code offset} from a sender: its role (toxcore's now), its key, the
     * role of the entry's key (toxcore's now, else the one kept, rule 1), and this device's clock in seconds. A taken
     * entry is in the store.
     */
    static Taken take(final int senderRole, @Nullable final String senderKey, final int targetRole, final byte[] data,
                      final int offset, final long nowSeconds, final Store store)
    {
        throw notYet(14);
    }

    /**
     * Rule 13: for a ban, an unban or a purge, after the {@code at} held for the same key (its register, its purge;
     * 0 with none); for a deletion, now.
     */
    static long writeAt(final int kind, final long heldAt, final long nowSeconds)
    {
        throw notYet(13);
    }

    // ---- what a device does with the entries (sections 6 and 7) ----

    /**
     * Rule 31: whether a purge of a key up to {@code at} takes a message of the group. Taken at the moment of the
     * action (bit 0), every message of that key held then; any other way, those whose time on this device is at most
     * {@code at}.
     */
    static boolean purgeTakes(final String purgeKey, final long at, final boolean moment, final String author,
                              final long timeSeconds)
    {
        throw notYet(31);
    }

    /** Whether a message is stored (live or by history) or a row held is served, and the entry that keeps it out. */
    static final class Admit
    {
        final boolean admitted;
        @Nullable
        final String reason;

        Admit(final boolean admitted, @Nullable final String reason)
        {
            this.admitted = admitted;
            this.reason = reason;
        }
    }

    private static final Admit ADMITTED = new Admit(true, null);

    /**
     * Rules 32, 36 and 37 for a message of the group by {@code author}: {@code way} live, history or held,
     * {@code what} a message, a file, an edit, a reaction or the author's own delete; the anchor names it (null: none);
     * {@code timeSeconds} is its time on this device, and live it is now.
     */
    static Admit admits(final Store store, final String author, final int anchorKind, @Nullable final byte[] anchor,
                        final String way, final String what, final long timeSeconds, final long nowSeconds)
    {
        throw notYet(36);
    }

    // ---- how the entries travel (section 5) ----

    /** Rule 24: a manager that holds an entry sends the state to a peer that joins and is not an observer. */
    static boolean sendsState(final int ourRole, final int held, final int peerRole)
    {
        throw notYet(24);
    }

    /** When the state goes to a peer that joins (rule 24), in ms, for a random draw of 0 to 6,000 ms. */
    static long stateDelayMs(final long drawMs)
    {
        return JOIN_DELAY_SECONDS * 1000L + Math.max(0L, Math.min(JOIN_JITTER_SECONDS * 1000L, drawMs));
    }

    /**
     * Rule 25, the asks of a joiner for one join of its own: at most three, one at a time, to the managers whose
     * states differ, in the order the states came, each compared with what is held when its turn comes. A state is
     * named by what the device compares ({@code count:digest}). Not thread-safe: one thread owns it.
     */
    static final class Asks
    {
        private final ArrayDeque<String[]> queue = new ArrayDeque<>();
        private int left = ASKS_PER_JOIN;
        @Nullable
        private String waiting;

        /** Our own join: three asks again, nothing waits. */
        void joined()
        {
            throw notYet(25);
        }

        /** A state from a peer of a role; a manager's is kept to be asked in its turn, its earlier one replaced. */
        void stateCame(final String peer, final int role, final String theirs)
        {
            throw notYet(25);
        }

        /**
         * The manager to ask now, given what this device holds; null while an ask waits, once three went, or when no
         * state left differs. The one returned waits for its answer.
         */
        @Nullable
        String next(final String current)
        {
            throw notYet(25);
        }

        /** The answer of the peer asked ended with its last packet, or its 10 s ran out. */
        void ended(final String peer)
        {
            throw notYet(25);
        }

        @Nullable
        String waiting()
        {
            return waiting;
        }
    }

    /** Rule 27: every entry held, in ascending order of its bytes, 18 to a packet, the last with bit 1. */
    static List<byte[]> answerPackets(final Collection<Entry> held)
    {
        throw notYet(27);
    }

    /**
     * Rule 27, which asks are answered: at most one of a peer in any 60 s and at most 10 of a group (60 for the
     * founder of Khandaq Community); none whose count and digest are ours; only an ask answered counts. Times are in
     * ms; one of these per group, kept in memory. Not thread-safe: one thread owns it.
     */
    static final class AnswerPace
    {
        private final int limit;
        private final ArrayDeque<Object[]> answered = new ArrayDeque<>();

        AnswerPace(final boolean communityFounder)
        {
            limit = communityFounder ? FOUNDER_ANSWERS_PER_MINUTE : ANSWERS_PER_MINUTE;
        }

        boolean answer(final int ourRole, final String peer, final long nowMs, final boolean same)
        {
            throw notYet(27);
        }
    }

    /** Rule 28: the ban sent at the join and right before the removal, which comes after so many seconds. */
    static final class BanJoin
    {
        final long afterSeconds;
        final long jitterSeconds;
        final List<String> sends = Collections.unmodifiableList(Arrays.asList(SEND_AT_JOIN, SEND_BEFORE_REMOVAL));

        BanJoin(final long afterSeconds, final long jitterSeconds)
        {
            this.afterSeconds = afterSeconds;
            this.jitterSeconds = jitterSeconds;
        }

        /** The delay of the removal in ms, for a random draw of 0 to the jitter. */
        long removeDelayMs(final long drawMs)
        {
            return afterSeconds * 1000L + Math.max(0L, Math.min(jitterSeconds * 1000L, drawMs));
        }
    }

    /** Rule 28: what a manager does at the join of a key banned here, whose role is member or observer; else null. */
    @Nullable
    static BanJoin banJoin(final int ourRole, final boolean banned, final int peerRole)
    {
        throw notYet(28);
    }

    // ---- our own device (section 8) ----

    /** What our device does when toxcore removes us or a ban of our key is taken (rules 39 to 41). */
    static final class SelfOutcome
    {
        final boolean leave;
        @Nullable
        final String line;
        @Nullable
        final String joinAgain;
        @Nullable
        final Boolean byItself;

        SelfOutcome(final boolean leave, @Nullable final String line, @Nullable final String joinAgain,
                    @Nullable final Boolean byItself)
        {
            this.leave = leave;
            this.line = line;
            this.joinAgain = joinAgain;
            this.byItself = byItself;
        }
    }

    private static final SelfOutcome NOTHING = new SelfOutcome(false, null, null, null);

    /**
     * Rules 39 to 41: a kick whose target is our own peer, or a ban of our own key from a sender of a role, while we
     * hold a role in the group; {@code deleted}: the person deleted the group since.
     */
    static SelfOutcome self(final boolean ourKey, final boolean kick, final int senderRole, final int ourRole,
                            final boolean deleted)
    {
        throw notYet(39);
    }

    /** Rule 40: joining a group again is refused while it is kept with the line of a ban. */
    static boolean refusesJoin(@Nullable final String line)
    {
        throw notYet(40);
    }

    // ---- the screens (sections 2 and 9) ----

    /** A message chosen for Delete, as the sheet sees it (rule 6). */
    static final class SheetMessage
    {
        /** The author's key; null for ours. */
        @Nullable
        final String author;
        final int role;
        final boolean listed;
        /** Rule 18 can name it: a text whose id is not 0, a file with its 32-byte id. */
        final boolean named;
        final boolean isPrivate;

        SheetMessage(@Nullable final String author, final int role, final boolean listed, final boolean named,
                     final boolean isPrivate)
        {
            this.author = author;
            this.role = role;
            this.listed = listed;
            this.named = named;
            this.isPrivate = isPrivate;
        }

        static SheetMessage ours(final boolean named)
        {
            return new SheetMessage(null, ROLE_NONE, true, named, false);
        }
    }

    /** What the sheet shows (rule 7) and what Continue makes (rules 8 to 10). */
    static final class Sheet
    {
        final boolean several;
        final List<String> boxes;
        final int deletions;
        final int own;
        /** The one author of the members' messages; empty with several (rule 10). */
        final List<String> authors;

        Sheet(final boolean several, final List<String> boxes, final int deletions, final int own,
              final List<String> authors)
        {
            this.several = several;
            this.boxes = boxes;
            this.deletions = deletions;
            this.own = own;
            this.authors = authors;
        }
    }

    /** Rules 6 to 10: the sheet and its boxes, or null for today's question. */
    @Nullable
    static Sheet sheet(final boolean connected, final int ourRole, final List<SheetMessage> messages)
    {
        throw notYet(6);
    }

    /** Rule 43: Ban, or Unban for a key banned here; null for neither. */
    @Nullable
    static String menu(final boolean self, final boolean banned, final boolean connected, final boolean keyKnown,
                       final int ourRole, final int targetRole)
    {
        throw notYet(43);
    }

    /** Rules 44 and 45: how many keys the row Banned shows, for a manager while one is banned here; 0: no row. */
    static int banListRow(final int ourRole, final int banned)
    {
        throw notYet(44);
    }

    /**
     * Rules 51 and 52: Make moderator or Make member, while the founder's word stands ({@code admin}) and was checked
     * by member proof ({@code checked}) and toxcore gives us the role moderator; null for neither.
     */
    @Nullable
    static String founderItem(final boolean admin, final boolean checked, final int ourRole, final boolean self,
                              final boolean listed, final int targetRole)
    {
        throw notYet(52);
    }
}
