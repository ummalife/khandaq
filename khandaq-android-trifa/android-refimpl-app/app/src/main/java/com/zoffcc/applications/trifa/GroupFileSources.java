package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): where the bytes of a row of the history that
 * keeps its author's signature come from. Its sources, in their order: the member whose record made the row or named
 * it, when that record said that it holds the file (bit 1); the author; each other member whose record of the file said
 * that it holds it, in the order the records came. A member is a source once, at its first place, and the author only
 * as the author; a file keeps at most 8 holders besides its author, the first that said so, in memory for 24 hours from
 * the first.
 *
 * <p>One source at a time, asked alone (NgcGroupFileTransfer.askSource): the author with 01 14, any other member with
 * 02 54, never the whole group nor each member (#126). The member asked stays the source while it is in the group, sent
 * no bytes of the file with another hash and was not silent for a minute; then the first of the order that is. All the
 * bytes of a file come from one source: what another sent goes before it is asked, so that bytes with another hash name
 * the member that sent them, the author too. With no source left the file stops; a tap, or a source that comes into the
 * group, asks again from the first. Any other row of a member's file takes its bytes from its author alone.
 *
 * <p>KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): a file that the group's moderation keeps out, as a ban older
 * than the file leaves its row (rule 32), has no source while the entry holds, and no BEGIN of it is taken, its
 * author's or that of the member asked before the entry came, nor a chunk that would open it without one: the entries
 * are read each time a source is looked for and each time a BEGIN, or a chunk with no file open, comes
 * (GroupModeration.takesBytes). Its sources stay known, so that a file no longer kept out has them again on a tap or
 * when a source comes.
 */
final class GroupFileSources
{
    /** The most members a file keeps as its holders besides its author. */
    static final int HOLDERS_KEPT = 8;
    /** How long a file keeps its holders, from the first that said so. */
    static final long HOLDERS_KEPT_MS = 24L * 3600L * 1000L;
    /** The most files kept, the least used going first. */
    private static final int FILES_KEPT = 1024;

    /** What this device knows in this run of where the bytes of one file come from. */
    private static final class Sources
    {
        final String author;
        /** The member whose record made the row or named it, when that record said it holds the file. */
        @Nullable
        String relayer;
        /** The other members whose records said they hold it, in the order they came. */
        final List<String> holders = new ArrayList<>();
        /** When the first of them said so, or -1. */
        long firstMs = -1L;
        /** The members that sent bytes of the file with another hash. */
        final Set<String> wrong = new HashSet<>();
        /** The members silent for a minute since the file was last asked from its first source. */
        final Set<String> silent = new HashSet<>();
        /** The member asked now, or null. */
        @Nullable
        String asked;
        /** Whether no source was left the last time one was looked for. */
        boolean stopped;
        /** The member all the bytes here came from; null for none here, or bytes from before this run. */
        @Nullable
        String bytesFrom;

        Sources(final String author)
        {
            this.author = author;
        }
    }

    private static final Object LOCK = new Object();
    private static final LinkedHashMap<String, Sources> FILES = new LinkedHashMap<String, Sources>(16, 0.75f, true)
    {
        @Override
        protected boolean removeEldestEntry(final Map.Entry<String, Sources> eldest)
        {
            return size() > FILES_KEPT;
        }
    };

    private GroupFileSources()
    {
    }

    /** Forgets every file. */
    static void clearForTest()
    {
        synchronized (LOCK)
        {
            FILES.clear();
        }
    }

    // =============================================================================================
    // The order (ngc_histsync_vectors.sources_of)
    // =============================================================================================

    /**
     * A file's sources in their order, whoever is in the group: for a row that keeps its author's signature, the
     * relayer first when its record said it holds the file, then the author, then the other holders, at most
     * {@link #HOLDERS_KEPT} of them besides the author; for any other row, its author alone.
     */
    static List<String> order(final boolean signed, final String author, @Nullable final String relayer,
                              final boolean relayerHolds, final List<String> holders)
    {
        final List<String> out = new ArrayList<>();
        out.add(author);
        if (!signed)
        {
            return out;
        }
        final List<String> named = new ArrayList<>();
        if (relayerHolds && relayer != null)
        {
            named.add(relayer);
        }
        named.addAll(holders);
        final List<String> kept = new ArrayList<>();
        for (final String member : named)
        {
            if (member != null && !member.equalsIgnoreCase(author) && !has(kept, member) && kept.size() < HOLDERS_KEPT)
            {
                kept.add(member);
            }
        }
        if (relayerHolds && relayer != null && !relayer.equalsIgnoreCase(author))
        {
            out.add(0, kept.remove(0));
        }
        out.addAll(kept);
        return out;
    }

    /**
     * The members a file's bytes may be asked of now, in their order: each in the group, that sent no bytes of it with
     * another hash and was not silent; the one asked before ({@code current}) first while it is one. The first is
     * asked; none: the file stops.
     */
    static List<String> sources(final List<String> order, final Predicate<String> inGroup,
                                final Collection<String> wrong, final Collection<String> silent,
                                @Nullable final String current)
    {
        final List<String> out = new ArrayList<>();
        for (final String member : order)
        {
            if (!has(wrong, member) && !has(silent, member) && inGroup.test(member))
            {
                out.add(member);
            }
        }
        for (int i = 0; current != null && i < out.size(); i++)
        {
            if (out.get(i).equalsIgnoreCase(current))
            {
                out.add(0, out.remove(i));
                break;
            }
        }
        return out;
    }

    // =============================================================================================
    // A file's sources in this run
    // =============================================================================================

    /**
     * Whether the bytes of the row come from its sources: a member's row of the history, of a file of v1, that keeps
     * its author's signature (a signed record that proved it made it or named it, GroupFileRecordClient).
     */
    static boolean sourced(@Nullable final GroupMessage row)
    {
        return row != null && row.direction == 0 && row.was_synced && row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
               && row.file_sig != null && row.group_identifier != null && row.msg_id_hash != null
               && row.tox_group_peer_pubkey != null && row.tox_group_peer_pubkey.length() == 64 && row.filesize >= 1L
               && NgcGroupFileTransfer.versionOf(row.filesize) == NgcGroupFileTransfer.VERSION_V1
               && GroupFileRecordServer.keepsSignature(row);
    }

    /**
     * A signed record of the file came from {@code senderKey} and proved its author (GroupFileRecordClient): when it
     * said that it holds the file, the member is a source, at the first place when its record made the row or named
     * it. A member named again keeps its place, and the author is a source as the author only.
     */
    static void recordCame(@Nullable final String groupId, @Nullable final String fileIdHex,
                           @Nullable final String authorKey, @Nullable final String senderKey, final boolean holds,
                           final boolean madeOrNamed, final long nowMs)
    {
        if (!holds || groupId == null || fileIdHex == null || authorKey == null || senderKey == null)
        {
            return;
        }
        final String member = upper(senderKey);
        synchronized (LOCK)
        {
            final Sources s = kept(key(groupId, fileIdHex), authorKey, true);
            forgetOldHolders(s, nowMs);
            if (member.equals(s.author) || member.equals(s.relayer) || s.holders.contains(member))
            {
                return;
            }
            if (madeOrNamed && s.relayer == null)
            {
                s.relayer = member;
            }
            else if (s.holders.size() < HOLDERS_KEPT)
            {
                s.holders.add(member);
            }
            else
            {
                return;
            }
            if (s.firstMs < 0L)
            {
                s.firstMs = nowMs;
            }
        }
    }

    /**
     * The source to ask now for the row's file, which becomes the one asked: the one asked before while it is a source,
     * else the first of the order that is. Null when none is left: the file stops.
     */
    @Nullable
    static String pick(final GroupMessage row, final Predicate<String> inGroup, final long nowMs)
    {
        final List<String> now = sourcesNow(row, inGroup, nowMs);
        final String source = now.isEmpty() ? null : now.get(0);
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, true);
            s.asked = source;
            s.stopped = source == null;
        }
        return source;
    }

    /** Whether the row's file has a source now, the one {@link #pick} would ask. */
    static boolean hasSource(final GroupMessage row, final Predicate<String> inGroup, final long nowMs)
    {
        return !sourcesNow(row, inGroup, nowMs).isEmpty();
    }

    /** The member the row's file was asked of last, or null. */
    @Nullable
    static String asked(final GroupMessage row)
    {
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, false);
            return (s == null) ? null : s.asked;
        }
    }

    /** Whether no source was left the last time the row's file looked for one. */
    static boolean stopped(final GroupMessage row)
    {
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, false);
            return s != null && s.stopped;
        }
    }

    /** The source asked sent nothing for a minute: it gives way to the next. */
    static void silent(final GroupMessage row)
    {
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, false);
            if (s != null && s.asked != null)
            {
                s.silent.add(s.asked);
                s.asked = null;
            }
        }
    }

    /** A tap, or a source that came: the file is asked again from its first source. */
    static void askedAgain(@Nullable final String groupId, @Nullable final String fileIdHex)
    {
        if (groupId == null || fileIdHex == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            final Sources s = FILES.get(key(groupId, fileIdHex));
            if (s != null)
            {
                s.silent.clear();
                s.asked = null;
                s.stopped = false;
            }
        }
    }

    /**
     * The files of the group, upper case, whose source the member is, the author or a holder, and sent no wrong
     * bytes.
     */
    static List<String> filesOf(@Nullable final String groupId, @Nullable final String memberKey)
    {
        if (groupId == null || memberKey == null)
        {
            return Collections.emptyList();
        }
        final String prefix = groupId.toLowerCase(Locale.ROOT) + "|";
        final String member = upper(memberKey);
        final List<String> out = new ArrayList<>();
        synchronized (LOCK)
        {
            for (final Map.Entry<String, Sources> e : FILES.entrySet())
            {
                final Sources s = e.getValue();
                if (e.getKey().startsWith(prefix) && !s.wrong.contains(member)
                    && (member.equals(s.author) || member.equals(s.relayer) || s.holders.contains(member)))
                {
                    out.add(e.getKey().substring(prefix.length()));
                }
            }
        }
        return out;
    }

    /**
     * An assembly of the row's file was opened for the bytes of {@code member}: with none here yet they are its alone;
     * with bytes from before, they are its only when they were its already.
     */
    static void bytesCome(@Nullable final GroupMessage row, @Nullable final String member, final boolean bytesHere)
    {
        if (!sourced(row) || member == null)
        {
            return;
        }
        final String from = upper(member);
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, true);
            s.bytesFrom = (!bytesHere || from.equals(s.bytesFrom)) ? from : null;
        }
    }

    /** Whether bytes of the row's file here came from a member other than {@code member}: they go first. */
    static boolean otherBytes(@Nullable final GroupMessage row, @Nullable final String member)
    {
        if (row == null || row.group_identifier == null || row.msg_id_hash == null || member == null)
        {
            return false;
        }
        synchronized (LOCK)
        {
            final Sources s = FILES.get(key(row.group_identifier, row.msg_id_hash));
            return s != null && s.bytesFrom != null && !s.bytesFrom.equals(upper(member));
        }
    }

    /** The bytes of the row's file here were dropped. */
    static void bytesDropped(final GroupMessage row)
    {
        synchronized (LOCK)
        {
            final Sources s = FILES.get(key(row.group_identifier, row.msg_id_hash));
            if (s != null)
            {
                s.bytesFrom = null;
            }
        }
    }

    /**
     * All the bytes of the file came and do not have the signed hash: they go, and the member that sent them, when
     * known, is not asked for the file again. Returns that member, or null.
     */
    @Nullable
    static String wrongBytes(@Nullable final String groupId, @Nullable final String fileIdHex)
    {
        if (groupId == null || fileIdHex == null)
        {
            return null;
        }
        synchronized (LOCK)
        {
            final Sources s = FILES.get(key(groupId, fileIdHex));
            if (s == null)
            {
                return null;
            }
            final String from = s.bytesFrom;
            s.bytesFrom = null;
            if (from != null)
            {
                s.wrong.add(from);
                if (from.equals(s.asked))
                {
                    s.asked = null;
                }
            }
            return from;
        }
    }

    /**
     * Whether a chunk of the row's file from {@code fromKey} may open its assembly, which is not here, without a BEGIN:
     * for a row whose bytes come from its sources, only from the source asked.
     */
    static boolean chunksOpen(@Nullable final GroupMessage row, @Nullable final String fromKey)
    {
        if (!sourced(row))
        {
            return true;
        }
        if (!GroupModeration.takesBytes(row))
        {
            return false;
        }
        final String asked = asked(row);
        return asked != null && fromKey != null && asked.equals(upper(fromKey));
    }

    /**
     * Whether a BEGIN of the row's file from {@code fromKey} is not from the source asked now: it is dropped, so that
     * all the bytes come from one source. A BEGIN of a file nobody was asked for is not, unless the group's
     * moderation keeps the file out: then none is taken, its author's neither (docs/GROUP-MODERATION.md rule 36).
     */
    static boolean notAsked(@Nullable final GroupMessage row, @Nullable final String fromKey)
    {
        if (!sourced(row) || fromKey == null)
        {
            return false;
        }
        if (!GroupModeration.takesBytes(row))
        {
            return true;
        }
        final String asked = asked(row);
        return asked != null && !asked.equals(upper(fromKey));
    }

    /**
     * Whether the BEGIN of the row's file from {@code fromKey}, not its author, is taken (rule 7): the member was asked
     * for the file, its record said it holds it, and the BEGIN says the name, the size and the tail that the author's
     * signature covers.
     */
    static boolean takesBegin(@Nullable final GroupMessage row, @Nullable final String fromKey,
                              @Nullable final byte[] begin, final int length)
    {
        if (!sourced(row) || fromKey == null || fromKey.equalsIgnoreCase(row.tox_group_peer_pubkey)
            || !GroupModeration.takesBytes(row))
        {
            return false;
        }
        final String from = upper(fromKey);
        synchronized (LOCK)
        {
            final Sources s = FILES.get(key(row.group_identifier, row.msg_id_hash));
            if (s == null || !from.equals(s.asked) || !(from.equals(s.relayer) || s.holders.contains(from)))
            {
                return false;
            }
        }
        final GroupFileSignature.Offer offer = GroupFileSignature.ofBegin(begin, length);
        return offer != null && offer.size == row.filesize
               && Arrays.equals(NgcHistSig.sha256Public(offer.tail), NgcHskStore.fromHex(row.file_tail_sha256))
               && GroupFileSignature.verifiesRow(row.group_identifier, row, offer.name);
    }

    // =============================================================================================

    private static List<String> sourcesNow(final GroupMessage row, final Predicate<String> inGroup, final long nowMs)
    {
        // A file that the group's moderation keeps out has none while the entry holds (rule 36).
        if (!GroupModeration.takesBytes(row))
        {
            return Collections.emptyList();
        }
        final List<String> order;
        final Set<String> wrong;
        final Set<String> silent;
        final String current;
        synchronized (LOCK)
        {
            final Sources s = kept(key(row.group_identifier, row.msg_id_hash), row.tox_group_peer_pubkey, false);
            if (s == null)
            {
                order = Collections.singletonList(upper(row.tox_group_peer_pubkey));
                wrong = Collections.emptySet();
                silent = Collections.emptySet();
                current = null;
            }
            else
            {
                forgetOldHolders(s, nowMs);
                order = order(true, s.author, s.relayer, s.relayer != null, s.holders);
                wrong = new HashSet<>(s.wrong);
                silent = new HashSet<>(s.silent);
                current = s.asked;
            }
        }
        // Outside the lock: whether a member is in the group is asked of toxcore.
        return sources(order, inGroup, wrong, silent, current);
    }

    /** The file's sources, made when {@code make} and none are kept. Under LOCK. */
    @Nullable
    private static Sources kept(final String key, final String authorKey, final boolean make)
    {
        Sources s = FILES.get(key);
        if (s == null && make)
        {
            s = new Sources(upper(authorKey));
            FILES.put(key, s);
        }
        return s;
    }

    /** Holders said so more than 24 hours ago are forgotten, the relayer with them. Under LOCK. */
    private static void forgetOldHolders(final Sources s, final long nowMs)
    {
        if (s.firstMs >= 0L && nowMs - s.firstMs >= HOLDERS_KEPT_MS)
        {
            s.relayer = null;
            s.holders.clear();
            s.firstMs = -1L;
        }
    }

    private static boolean has(final Collection<String> members, final String member)
    {
        for (final String m : members)
        {
            if (m.equalsIgnoreCase(member))
            {
                return true;
            }
        }
        return false;
    }

    private static String key(final String groupId, final String fileIdHex)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + upper(fileIdHex);
    }

    private static String upper(final String s)
    {
        return s.toUpperCase(Locale.ROOT);
    }
}
