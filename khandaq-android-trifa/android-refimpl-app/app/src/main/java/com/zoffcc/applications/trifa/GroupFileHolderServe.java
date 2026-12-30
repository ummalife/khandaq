package com.zoffcc.applications.trifa;

import android.content.Context;
import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a member serves another member's file it
 * holds on a request to it alone, 02 54 (GroupFileHolderRequest), as the author does (docs/LARGE-FILES.md section 5):
 * a BEGIN with the author's file_id, its signed time as created, the name and the tail the signature covers, then the
 * chunks, to that member alone and at the pace of a group's files. It never sends 02 52, the author's packet alone.
 *
 * <p>It answers only while it keeps the author's signature over the name and the tail it would send and the whole file
 * is here with the signed hash, checked in this run (after a restart the file is hashed again before it goes); within
 * a day of the signed time; for a file not private, not deleted here and not restored from a backup, whose row has
 * no auto-delete end within 60 s (docs/AUTO-DELETE.md section 8, rule 1); when its own downloads setting would take
 * that file by itself now; while it sends no other member's file (the chunks asked by the
 * member it sends this file to join that send); the whole file to one member at most twice a day, and chunks only to a
 * member it sent the file whole that day, counted in memory by the member's key. The author answers a 02 54 as its
 * 01 14, for a file of v1. A 02 54 that came to the whole group is dropped (MainActivity).
 *
 * <p>KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a group whose privacy reads as private and whose history for new
 * members this device does not hold Visible, a holder and the author answer, a 02 54 and the author's REQUEST too
 * (01 14 or 02 14, {@link #authorServes}), only a member this device first saw there before the file and does not hold
 * banned, for a file newer than the time it first ran with this rule ({@link #privateRuleSince}). Bit 1 of its records
 * says whether it holds the file, whoever asks.
 */
final class GroupFileHolderServe
{
    private static final String TAG = "trifa.GroupFileHolder";
    static final long DAY_SECONDS = 24L * 3600L;
    /** KHANDAQ (GRP-28, rule 7): the key of the time of {@link #privateRuleSince} in the profile's rows, as on iOS. */
    static final String RULE_SINCE_KEY = "kqgroupfile_private_rule_since";
    static final int WHOLE_SERVES_A_DAY = 2;
    /** The most entries each memory below keeps, the least used going first. */
    private static final int KEPT_MOST = 1024;

    /** What a member does with a 02 54: the holder-serve cases of section 9. */
    static final int NONE = 0;
    static final int WHOLE = 1;
    static final int CHUNKS = 2;
    static final int JOINS = 3;
    static final int AUTHOR = 4;

    /** Its serve of another member's file now: none, of this file to this member, or another. */
    static final int SERVING_NONE = 0;
    static final int SERVING_THIS = 1;
    static final int SERVING_OTHER = 2;

    /** What decides the answer to one 02 54 (ngc_histsync_vectors.holder_answer). */
    static final class Case
    {
        boolean alone;
        boolean asksWhole;
        boolean own;
        boolean signature;
        boolean hash;
        long ageSeconds;
        boolean privateFile;
        boolean deleted;
        boolean restored;
        /** KHANDAQ (docs/AUTO-DELETE.md section 8, rule 1): its row ended, or ends in 60 s or less. */
        boolean ends;
        boolean takes;
        int serving = SERVING_NONE;
        int wholeSent;
        /**
         * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): the group's privacy reads as private; this device holds its
         * history for new members Visible; the seconds from the time it first ran with this rule to the file's time;
         * whether it ever saw the member there, and the seconds from that first sight to the file's time; whether it
         * holds the member banned (ngc_histsync_vectors.holder_answer).
         */
        boolean privateGroup;
        boolean visible;
        long ruleBefore;
        boolean seen;
        long seenBefore;
        boolean banned;
    }

    /** Whether the bytes of a file have the hash asked about. */
    interface Hashed
    {
        void done(boolean good);
    }

    /** What this device reads to answer, and how it sends: the app's, or a test's own. */
    interface Device
    {
        /** The group's id, lower case, or null. */
        @Nullable
        String groupId(long groupNumber);

        /** The key of the member of that peer number, or null when it cannot be read. */
        @Nullable
        String memberKey(long groupNumber, long peerId);

        /** Our key in the group, or null. */
        @Nullable
        String ourKey(long groupNumber);

        /** The row of the group's file with that id, ours or a member's, or null. */
        @Nullable
        GroupMessage row(String groupId, String fileIdHex);

        /** Whether all the bytes of the row's file are here, at the path the row names. */
        boolean whole(GroupMessage row);

        /** Whether the file was deleted here. */
        boolean deleted(GroupMessage row);

        /**
         * Whether the row's auto-delete end is past or 60 s or less away: no member serves such a row
         * (docs/AUTO-DELETE.md section 8, rule 1; AutoDeleteGroup.serves).
         */
        boolean ends(GroupMessage row);

        /** Whether its downloads setting would take the row's file by itself now (docs/LARGE-FILES.md section 2). */
        boolean takes(GroupMessage row);

        /** The name's bytes the row's signature verifies over (GroupFileSignature.verifiesRow), or null. */
        @Nullable
        byte[] signedName(String groupId, GroupMessage row);

        /** The tail the row's signature covers, as kept: none for a file without one; null when it is not kept. */
        @Nullable
        byte[] tail(String groupId, GroupMessage row);

        /** Hashes the row's file off the thread of toxcore; false when that could not be started. */
        boolean hash(GroupMessage row, byte[] sha256, Hashed then);

        /** Answers the request as the author answers its 01 14 (NgcGroupFileTransfer.handleIncomingFileRequest). */
        void asAuthor(long groupNumber, long peerId, byte[] request, int length);

        /**
         * Sends the row's file to the member alone, whole ({@code wanted} null) or the chunks wanted
         * (NgcGroupFileTransfer.serveTheirFile).
         */
        void serve(GroupMessage row, long peerId, @Nullable boolean[] wanted);

        /** Whether a send of the row's file to the member is queued or runs (NgcGroupFileTransfer.servesTo). */
        boolean serving(GroupMessage row, long peerId);

        /** KHANDAQ (GRP-28, rule 74): whether the group's privacy reads as private (NgcHistoryPrivacy.isPrivate). */
        boolean privateGroup(long groupNumber);

        /** Whether this device holds the group's history for new members Visible: Khandaq Community always. */
        boolean visible(String groupId);

        /** When this device first saw the member online in the group, in ms; 0 or less for never, or forgotten. */
        long firstSeenMs(String groupId, String memberKey);

        /** Whether this device holds the member banned in the group (GroupModeration). */
        boolean banned(String groupId, String memberKey);

        /** {@link #keepPrivateRuleSince}: in Unix seconds, 0 without a profile. */
        long privateRuleSince();
    }

    static final Device APP = new Device()
    {
        @Nullable
        @Override
        public String groupId(final long groupNumber)
        {
            final String id = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            return (id == null) ? null : id.toLowerCase(Locale.ROOT);
        }

        @Nullable
        @Override
        public String memberKey(final long groupNumber, final long peerId)
        {
            final String key = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            return (key == null || key.isEmpty() || "-1".equals(key)) ? null : key;
        }

        @Nullable
        @Override
        public String ourKey(final long groupNumber)
        {
            return MainActivity.tox_group_self_get_public_key(groupNumber);
        }

        @Nullable
        @Override
        public GroupMessage row(final String groupId, final String fileIdHex)
        {
            return HelperGroup.find_group_message_by_msg_id_hash(groupId, fileIdHex);
        }

        @Override
        public boolean whole(final GroupMessage row)
        {
            // The bytes a serve reads and the hash checks: the path the row names (NgcGroupFileTransfer
            // .openOutgoingFileSource), all of them.
            return row.filename_fullpath != null && !row.filename_fullpath.isEmpty()
                   && HelperFiletransfer.isGroupMessageMediaReady(row, null)
                   && row.filename_fullpath.equals(HelperFiletransfer.resolveGroupMessageMediaPath(row));
        }

        @Override
        public boolean deleted(final GroupMessage row)
        {
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 37 and 38): and one that an entry of the group's
            // moderation keeps out, as a deletion of today is kept.
            return HelperMessageDelete.isDeletedGroupFile(row.group_identifier, row.tox_group_peer_pubkey,
                                                          row.msg_id_hash)
                   || !GroupModeration.serves(row);
        }

        @Override
        public boolean ends(final GroupMessage row)
        {
            return !AutoDeleteGroup.serves(row);
        }

        @Override
        public boolean takes(final GroupMessage row)
        {
            // As HelperGroup.ngc_incoming_download_allowed reads the row, without a tap.
            return !GroupHiddenMembers.isHidden(row.group_identifier, row.tox_group_peer_pubkey)
                   && KhandaqCommunity.fileComesByItself(row.group_identifier,
                                                         HelperFiletransfer.attachment_comes_by_itself(row.file_name,
                                                                                                       row.filesize));
        }

        @Nullable
        @Override
        public byte[] signedName(final String groupId, final GroupMessage row)
        {
            for (final byte[] name : GroupFileRecordServer.namesOf(row))
            {
                if (GroupFileSignature.verifiesRow(groupId, row, name))
                {
                    return name;
                }
            }
            return null;
        }

        @Nullable
        @Override
        public byte[] tail(final String groupId, final GroupMessage row)
        {
            return GroupFileRecordServer.hasTail(row) ? GroupFileRecordServer.keptTail(groupId, row) : new byte[0];
        }

        @Override
        public boolean hash(final GroupMessage row, final byte[] sha256, final Hashed then)
        {
            return GroupFileSignature.offTheToxThread(
                    () -> then.done(LargeFileOffer.hasHash(row.filename_fullpath, sha256)));
        }

        @Override
        public void asAuthor(final long groupNumber, final long peerId, final byte[] request, final int length)
        {
            NgcGroupFileTransfer.handleIncomingFileRequest(groupNumber, peerId, request, length);
        }

        @Override
        public void serve(final GroupMessage row, final long peerId, @Nullable final boolean[] wanted)
        {
            NgcGroupFileTransfer.serveTheirFile(row, peerId, wanted);
        }

        @Override
        public boolean serving(final GroupMessage row, final long peerId)
        {
            return NgcGroupFileTransfer.servesTo(row, peerId);
        }

        @Override
        public boolean privateGroup(final long groupNumber)
        {
            return NgcHistoryPrivacy.isPrivate(groupNumber);
        }

        @Override
        public boolean visible(final String groupId)
        {
            // As the history for new members is served (NewMemberHistoryStore.held).
            final Context context = MainActivity.context_s;
            if (context == null)
            {
                return NewMemberHistory.isCommunity(groupId);
            }
            return NewMemberHistorySetting.isVisible(context, groupId);
        }

        @Override
        public long firstSeenMs(final String groupId, final String memberKey)
        {
            // As the long catch-up reads it (HelperGroup.serve_private_catch_up).
            final GroupPeerDB row = HelperGroup.lookup_group_peer_by_pubkey(groupId, memberKey);
            return (row == null) ? 0L : row.first_join_timestamp;
        }

        @Override
        public boolean banned(final String groupId, final String memberKey)
        {
            return GroupModeration.banned(groupId, memberKey);
        }

        @Override
        public long privateRuleSince()
        {
            return keepPrivateRuleSince();
        }
    };

    private static volatile Device device = APP;

    private static final Object LOCK = new Object();
    /** Whether the bytes of a file had the signed hash in this run: group|file|sha256. */
    private static final LinkedHashMap<String, Boolean> CHECKED = keeping();
    /** The files whose bytes are being hashed for a request now: group|file|sha256. */
    private static final Set<String> HASHING = new HashSet<>();
    /** When each file went whole to each member in the last day: group|file|member, the times in ms. */
    private static final LinkedHashMap<String, ArrayDeque<Long>> WHOLE_SENT = keeping();
    /** The last serve of another member's file (group|file|member), its row and the member's peer, while it goes. */
    private static String servingKey = null;
    private static GroupMessage servingRow = null;
    private static long servingPeer = -1L;
    /**
     * KHANDAQ (GRP-28, section 12 rule 7): the members removed from a group or banned there in this run, by group
     * and key, each with the number of its last removal (EXCLUSIONS): a send of ours that began before it sends that
     * member nothing more ({@link #memberExcluded}).
     */
    private static final ConcurrentHashMap<String, Long> EXCLUDED = new ConcurrentHashMap<>();
    private static final AtomicLong EXCLUSIONS = new AtomicLong();

    private GroupFileHolderServe()
    {
    }

    static void useForTest(@Nullable final Device testDevice)
    {
        device = (testDevice != null) ? testDevice : APP;
        synchronized (LOCK)
        {
            CHECKED.clear();
            HASHING.clear();
            WHOLE_SENT.clear();
            servingKey = null;
            servingRow = null;
            servingPeer = -1L;
        }
        EXCLUDED.clear();
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): whether rule 7 holds for the file of the case: in a group whose
     * privacy reads as private and whose history for new members this device does not hold Visible, a file newer than
     * the time this device first ran with that condition.
     */
    private static boolean ruleHolds(final Case c)
    {
        return c.privateGroup && !c.visible && c.ruleBefore > 0L;
    }

    /** What a member does with a 02 54 (rule 7): NONE, WHOLE, CHUNKS, JOINS or AUTHOR. */
    static int answer(final Case c)
    {
        if (!c.alone)
        {
            return NONE;
        }
        // KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a group whose privacy reads as private and whose history for
        // new members it does not hold Visible, a file newer than the time this device first ran with that condition
        // goes, its own too, only to a member it first saw there before the file and does not hold banned.
        if (ruleHolds(c) && (!c.seen || c.seenBefore <= 0L || c.banned))
        {
            return NONE;
        }
        if (c.own)
        {
            return AUTHOR;
        }
        if (!c.signature || !c.hash || c.ageSeconds >= DAY_SECONDS)
        {
            return NONE;
        }
        if (c.privateFile || c.deleted || c.restored || c.ends || !c.takes)
        {
            return NONE;
        }
        if (c.serving != SERVING_NONE)
        {
            return (c.serving == SERVING_THIS) ? JOINS : NONE;
        }
        if (c.asksWhole)
        {
            return (c.wholeSent < WHOLE_SERVES_A_DAY) ? WHOLE : NONE;
        }
        return (c.wholeSent > 0) ? CHUNKS : NONE;
    }

    /** A 02 54 that came to us alone (MainActivity's private packets). */
    static void onPacket(final long groupNumber, final long peerId, @Nullable final byte[] data, final long length)
    {
        try
        {
            if (data == null || length > data.length)
            {
                return;
            }
            final Device d = device;
            final byte[] fileId = GroupFileHolderRequest.fileId(data, (int) length);
            final String groupId = d.groupId(groupNumber);
            final String memberKey = d.memberKey(groupNumber, peerId);
            if (fileId == null || groupId == null || memberKey == null
                || memberKey.equalsIgnoreCase(String.valueOf(d.ourKey(groupNumber))))
            {
                return;
            }
            final GroupMessage row = d.row(groupId, NgcHskStore.toHex(fileId).toUpperCase(Locale.ROOT));
            if (row == null || !fileOfV1(row))
            {
                return;
            }
            final int[] asked = GroupFileHolderRequest.read(data, (int) length, chunksOf(row.filesize));
            if (asked == null)
            {
                Log.i(TAG, "a request to a holder it cannot read, dropped msg=" + shortId(row));
                return;
            }
            handle(groupNumber, peerId, groupId, memberKey, row, asked, Arrays.copyOf(data, (int) length), true);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * Whether this device holds the whole file of another member's row and serves it to a member that asks it alone:
     * the bit 1 of the records it sends of it (rule 4). Bytes this run did not hash are hashed before they go.
     */
    static boolean holds(@Nullable final GroupMessage row, final long nowMs)
    {
        try
        {
            if (row == null || row.direction == 1 || row.group_identifier == null || !fileOfV1(row))
            {
                return false;
            }
            final Device d = device;
            final Case c = fileCase(d, row.group_identifier, row, nowMs);
            c.asksWhole = true;
            synchronized (LOCK)
            {
                c.hash = c.signature && !Boolean.FALSE.equals(CHECKED.get(checkedKey(row)));
            }
            c.hash = c.hash && d.whole(row);
            return answer(c) == WHOLE;
        }
        catch (Exception e)
        {
            Log.i(TAG, "holds:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): whether the author answers a REQUEST, 01 14
     * or 02 14, of the member of {@code peerId} for its own file {@code row} (NgcGroupFileTransfer
     * .handleIncomingFileRequest), weighed as a 02 54 of it is: in a group whose privacy reads as private and whose
     * history for new members this device does not hold Visible, a file newer than {@link #keepPrivateRuleSince} goes
     * only to a member first seen there before it and not banned; a file of v2, which no one signs, by the time its row
     * was sent. Not when what it weighs cannot be read.
     */
    static boolean authorServes(final long groupNumber, final long peerId, final String groupId,
                                final GroupMessage row)
    {
        try
        {
            final Device d = device;
            final Case c = new Case();
            c.alone = true;
            c.own = true;
            if (weighsMember(d, c, groupNumber, groupId))
            {
                memberFacts(d, c, groupId, d.memberKey(groupNumber, peerId), ownTs(row));
            }
            return answer(c) == AUTHOR;
        }
        catch (Exception e)
        {
            Log.i(TAG, "authorServes:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): one send of our own file {@code row}, its
     * first send, a send again or its resume (NgcGroupFileTransfer.sendChunkedFrom), and the members it goes to.
     */
    static OwnSend ownSend(final GroupMessage row)
    {
        return new OwnSend(row.group_identifier.toLowerCase(Locale.ROOT), ownTs(row));
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): one send of the file {@code row} to the
     * one member that asked for it, the whole file or the chunks it asked for (NgcGroupFileTransfer
     * .PeerSendTargets): of ours, by its time, as {@link #authorServes} weighed the request; of another member's
     * held here, by the time its author signed, as the 02 54 was weighed. Before each packet it asks rule 7 alone
     * again: what else a holder weighs was weighed as the member asked.
     */
    static OwnSend toMember(final GroupMessage row)
    {
        return new OwnSend(row.group_identifier.toLowerCase(Locale.ROOT),
                           (row.direction == 1) ? ownTs(row) : row.file_sig_ts);
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7, docs/LARGE-FILES.md section 5): the member of {@code memberKey} is out of
     * the group {@code groupId}: toxcore's kick named its key, we removed it, or a ban of it came to hold here. Each
     * send that goes there now, of our file or of one held here, sends it nothing more, as to a member banned, from
     * its next packet to its end, also once the member is back or its ban lifted. A send that begins later reads its
     * first sight again.
     */
    static void memberExcluded(@Nullable final String groupId, @Nullable final String memberKey)
    {
        if ((groupId == null) || (memberKey == null))
        {
            return;
        }
        EXCLUDED.put(excludedKey(groupId, memberKey), EXCLUSIONS.incrementAndGet());
    }

    private static String excludedKey(final String groupId, final String memberKey)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + memberKey.toUpperCase(Locale.ROOT);
    }

    /**
     * KHANDAQ (GRP-28, section 12 rule 7): the members online that one send of our own file goes to, weighed as
     * {@link #authorServes} weighs a REQUEST of it: in a group whose privacy reads as private and whose history for new
     * members this device does not hold Visible, a file newer than {@link #keepPrivateRuleSince} goes only to a member
     * first seen there before it and not banned. The send asks it before each of its packets: the time this device
     * first ran with that condition and the first sight of each member, which do not change, are read once in it; the
     * group's privacy, Visible and a ban at each packet. A member whose first sight cannot be read gets nothing, and
     * it is read again. A member removed there or banned while it goes gets nothing more of it, to its end
     * ({@link #memberExcluded}). Asked by one thread, the send's, or that of the wakes of the file (admits). A send
     * of a file to the one member that asked for it, ours or held here, is weighed so too ({@link #toMember}).
     */
    static final class OwnSend
    {
        private final String groupId;
        /** The file's time (ownTs; of a file held here, the time its author signed), in Unix seconds. */
        private final long ts;
        /** The time this device first ran with that condition, once read; -1 before. */
        private long ruleSince = -1L;
        /** The first sight of each member read, in ms, by its key. */
        private final HashMap<String, Long> firstSeenMs = new HashMap<>();
        /** The number of the last removal of a member before this send began (memberExcluded). */
        private final long born = EXCLUSIONS.get();

        private OwnSend(final String groupId, final long ts)
        {
            this.groupId = groupId;
            this.ts = ts;
        }

        /** Of the members of {@code peerIds}, online now, those the send goes to, in their order. */
        long[] of(final long groupNumber, final long[] peerIds)
        {
            final long[] kept = new long[peerIds.length];
            int n = 0;
            for (final long peerId : peerIds)
            {
                if (goesTo(groupNumber, peerId))
                {
                    kept[n++] = peerId;
                }
            }
            return (n == peerIds.length) ? peerIds : Arrays.copyOf(kept, n);
        }

        /**
         * KHANDAQ (GRP-28, section 12 rule 7): whether the rule holds for the file of this send now (ruleHolds): the
         * group's privacy and Visible read at each call, the time of the rule once in the send, as {@link #of} reads
         * them. What cannot be read holds it: the send then weighs each member, and goes to none it cannot weigh.
         */
        boolean holds(final long groupNumber)
        {
            try
            {
                final Device d = device;
                final Case c = new Case();
                if (weighsMember(d, c, groupNumber, groupId))
                {
                    if (ruleSince < 0L)
                    {
                        ruleSince = d.privateRuleSince();
                    }
                    c.ruleBefore = ts - ruleSince;
                }
                return ruleHolds(c);
            }
            catch (Exception e)
            {
                Log.i(TAG, "ownSend:holds:EE:" + e.getMessage());
                return true;
            }
        }

        /** Whether this send goes to the member of {@code peerId} now, as {@link #of} weighs each member. */
        boolean goesTo(final long groupNumber, final long peerId)
        {
            try
            {
                final Device d = device;
                final Case c = new Case();
                c.alone = true;
                c.own = true;
                if (weighsMember(d, c, groupNumber, groupId))
                {
                    weigh(d, c, d.memberKey(groupNumber, peerId));
                }
                return answer(c) == AUTHOR;
            }
            catch (Exception e)
            {
                Log.i(TAG, "ownSend:EE:" + e.getMessage());
                return false;
            }
        }

        /**
         * KHANDAQ (GRP-28, section 12 rule 7): whether this send goes to the member of {@code memberKey}, online or
         * not, weighed as {@link #of} weighs a member online: the wake of the file, and that of its caption, goes only
         * to the contacts of such members (PushPreviewSender.wakeForGroupFile, OutgoingAttachmentQueue.captionWakes).
         * Not for a null key, nor when what it weighs cannot be read.
         */
        boolean admits(final long groupNumber, @Nullable final String memberKey)
        {
            try
            {
                final Device d = device;
                final Case c = new Case();
                c.alone = true;
                c.own = true;
                if (weighsMember(d, c, groupNumber, groupId))
                {
                    weigh(d, c, memberKey);
                }
                return (memberKey != null) && (answer(c) == AUTHOR);
            }
            catch (Exception e)
            {
                Log.i(TAG, "ownSend:admits:EE:" + e.getMessage());
                return false;
            }
        }

        /**
         * KHANDAQ (GRP-28, section 12 rule 7, 30.12.2026): as {@link #admits}, for a send of a file that rule 7
         * decided for in this run (OutgoingAttachmentQueue.captionWakes): the member is weighed as in a group whose
         * privacy reads as private and whose history for new members this device does not hold Visible, however the
         * group reads now. Not for a null key, nor when what it weighs cannot be read.
         */
        boolean admitsAsDecided(@Nullable final String memberKey)
        {
            try
            {
                final Case c = new Case();
                c.alone = true;
                c.own = true;
                c.privateGroup = true;
                c.visible = false;
                weigh(device, c, memberKey);
                return (memberKey != null) && (answer(c) == AUTHOR);
            }
            catch (Exception e)
            {
                Log.i(TAG, "ownSend:admitsAsDecided:EE:" + e.getMessage());
                return false;
            }
        }

        /**
         * What rule 7 weighs of the member of {@code key} for the file of this send: the time this device first ran
         * with the rule and the member's first sight, read once in the send, and a ban of it.
         */
        private void weigh(final Device d, final Case c, @Nullable final String key)
        {
            if (ruleSince < 0L)
            {
                ruleSince = d.privateRuleSince();
            }
            Long seen = (key == null) ? Long.valueOf(0L) : firstSeenMs.get(key);
            if (seen == null)
            {
                seen = d.firstSeenMs(groupId, key);
                firstSeenMs.put(key, seen);
            }
            // A member removed or banned since this send began is never seen for it (memberExcluded).
            if (excludedSinceBorn(key))
            {
                seen = 0L;
            }
            memberFacts(c, ts, ruleSince, seen, key != null && d.banned(groupId, key));
        }

        private boolean excludedSinceBorn(@Nullable final String key)
        {
            final Long at = (key == null) ? null : EXCLUDED.get(excludedKey(groupId, key));
            return (at != null) && (at > born);
        }
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): whether rule 7 weighs the members of the group at all, as
     * {@link #weighsMember} reads it: its privacy reads as private, and this device does not hold its history for new
     * members Visible. True when that cannot be read.
     */
    static boolean weighs(final long groupNumber, final String groupId)
    {
        try
        {
            return weighsMember(device, new Case(), groupNumber, groupId.toLowerCase(Locale.ROOT));
        }
        catch (Exception e)
        {
            Log.i(TAG, "weighs:EE:" + e.getMessage());
            return true;
        }
    }

    /**
     * KHANDAQ (GRP-28, rule 4): whether all the bytes of the row's file are here, at the path its serve reads them from
     * (Device.whole); for a file of ours, the path its 01 14 sends them from.
     */
    static boolean whole(@Nullable final GroupMessage row)
    {
        try
        {
            return row != null && device.whole(row);
        }
        catch (Exception e)
        {
            Log.i(TAG, "whole:EE:" + e.getMessage());
            return false;
        }
    }

    /** The bytes of a member's file had the hash its row's signature says, in this run (GroupFileSignature). */
    static void checked(@Nullable final GroupMessage row)
    {
        if (row == null || row.group_identifier == null || row.msg_id_hash == null || row.file_sha256 == null)
        {
            return;
        }
        synchronized (LOCK)
        {
            CHECKED.put(checkedKey(row), Boolean.TRUE);
        }
    }

    /** The same of the bytes of a row of the history that came with the signed hash (NgcGroupFileTransfer, rule 6). */
    static void checked(final String groupId, final String fileIdHex, final byte[] sha256)
    {
        synchronized (LOCK)
        {
            CHECKED.put(checkedKey(groupId, fileIdHex, NgcHskStore.toHex(sha256)), Boolean.TRUE);
        }
    }

    /**
     * The BEGIN of another member's file as its author sent it, for this device to send it (NgcGroupFileTransfer
     * .beginPacketFor): its signed time as created, the name and the tail its signature covers; null when it cannot be
     * given back.
     */
    @Nullable
    static byte[] beginOf(final GroupMessage g, final byte[] msgId, final long fileSize, final int totalChunks)
    {
        final Device d = device;
        final byte[] name = d.signedName(g.group_identifier, g);
        final byte[] tail = d.tail(g.group_identifier, g);
        if (name == null || tail == null || fileSize != g.filesize || g.file_sig_ts < 0L
            || g.file_sig_ts > 0xFFFFFFFFL)
        {
            return null;
        }
        final byte[] begin = NgcGroupFileTransfer.beginOfV1(msgId, name, fileSize, totalChunks, g.file_sig_ts);
        final byte[] out = Arrays.copyOf(begin, begin.length + tail.length);
        System.arraycopy(tail, 0, out, begin.length, tail.length);
        return out;
    }

    private static void handle(final long groupNumber, final long peerId, final String groupId, final String memberKey,
                               final GroupMessage row, final int[] asked, final byte[] request,
                               final boolean mayHashFirst)
    {
        final Device d = device;
        final long nowMs = System.currentTimeMillis();
        final boolean whole = asked == GroupFileHolderRequest.WHOLE;
        final String key = serveKey(groupId, row.msg_id_hash, memberKey);
        final Case c = fileCase(d, groupId, row, nowMs);
        if (weighsMember(d, c, groupNumber, groupId))
        {
            memberFacts(d, c, groupId, memberKey, c.own ? ownTs(row) : row.file_sig_ts);
        }
        c.asksWhole = whole;
        final boolean here = c.signature && d.whole(row);
        final Boolean checked;
        final int answer;
        synchronized (LOCK)
        {
            checked = c.signature ? CHECKED.get(checkedKey(row)) : null;
            c.hash = here && Boolean.TRUE.equals(checked);
            if (servingKey != null && !d.serving(servingRow, servingPeer))
            {
                servingKey = null;
                servingRow = null;
                servingPeer = -1L;
            }
            c.serving = (servingKey == null) ? SERVING_NONE : (key.equals(servingKey) ? SERVING_THIS : SERVING_OTHER);
            c.wholeSent = timesOf(key, nowMs).size();
            answer = answer(c);
            // Decided and handed over at once: one member's file at a time.
            if (answer == WHOLE || answer == CHUNKS || (answer == JOINS && !whole))
            {
                if (answer == WHOLE)
                {
                    timesOf(key, nowMs).addLast(nowMs);
                }
                servingKey = key;
                servingRow = row;
                servingPeer = peerId;
                Log.i(TAG, "serves msg=" + shortId(row) + " to peer=" + peerId
                           + (whole ? " whole" : " chunks=" + asked.length)
                           + ((answer == JOINS) ? " (joins its serve)" : ""));
                d.serve(row, peerId, whole ? null : wanted(asked, chunksOf(row.filesize)));
            }
        }
        if (answer == AUTHOR)
        {
            d.asAuthor(groupNumber, peerId, asRequest(request), request.length);
        }
        else if (answer == NONE && mayHashFirst && here && checked == null)
        {
            c.hash = true;
            if (answer(c) != NONE)
            {
                hashThenHandle(groupNumber, peerId, groupId, memberKey, row, asked, request);
            }
        }
    }

    /** Bytes this run did not hash are hashed first, once at a time, and the request is answered after. */
    private static void hashThenHandle(final long groupNumber, final long peerId, final String groupId,
                                       final String memberKey, final GroupMessage row, final int[] asked,
                                       final byte[] request)
    {
        final Device d = device;
        final String hashKey = checkedKey(row);
        final byte[] sha256 = NgcHskStore.fromHex(row.file_sha256);
        synchronized (LOCK)
        {
            if (sha256 == null || !HASHING.add(hashKey))
            {
                return;
            }
        }
        final boolean started = d.hash(row, sha256, good -> {
            synchronized (LOCK)
            {
                HASHING.remove(hashKey);
                CHECKED.put(hashKey, good);
            }
            if (!good)
            {
                Log.i(TAG, "the bytes here do not have the signed hash, not served msg=" + shortId(row));
                return;
            }
            try
            {
                // The member may have gone while the file was hashed.
                if (memberKey.equalsIgnoreCase(String.valueOf(d.memberKey(groupNumber, peerId))))
                {
                    handle(groupNumber, peerId, groupId, memberKey, row, asked, request, false);
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "afterHash:EE:" + e.getMessage());
            }
        });
        if (!started)
        {
            synchronized (LOCK)
            {
                HASHING.remove(hashKey);
            }
        }
    }

    /** A group file of v1: the only files a 02 54 asks for (rule 6). */
    private static boolean fileOfV1(final GroupMessage row)
    {
        return row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value && row.filesize >= 1L
               && NgcGroupFileTransfer.versionOf(row.filesize) == NgcGroupFileTransfer.VERSION_V1;
    }

    /** What a 02 54 does not change: the file's own facts (rule 7). */
    private static Case fileCase(final Device d, final String groupId, final GroupMessage row, final long nowMs)
    {
        final Case c = new Case();
        c.alone = true;
        c.own = row.direction == 1;
        if (c.own)
        {
            return c;
        }
        c.signature = GroupFileRecordServer.keepsSignature(row) && d.signedName(groupId, row) != null
                      && d.tail(groupId, row) != null;
        c.ageSeconds = nowMs / 1000L - row.file_sig_ts;
        c.privateFile = row.private_message != 0 || (row.sent_privately_to_tox_group_peer_pubkey != null
                                                     && !row.sent_privately_to_tox_group_peer_pubkey.isEmpty());
        c.deleted = d.deleted(row);
        c.restored = restored(row);
        // KHANDAQ (docs/AUTO-DELETE.md section 8, rule 1): as the history and its records are served. No end goes
        // with the file: the row of the member that asks came with its end before the record that made it, and an
        // end relayed by another member is not taken (AutoDelete.takesGroupEnd).
        c.ends = d.ends(row);
        c.takes = d.takes(row);
        return c;
    }

    /**
     * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): whether rule 7 weighs the member that asks: in a group whose privacy
     * reads as private and whose history for new members this device does not hold Visible.
     */
    private static boolean weighsMember(final Device d, final Case c, final long groupNumber, final String groupId)
    {
        c.privateGroup = d.privateGroup(groupNumber);
        c.visible = c.privateGroup && d.visible(groupId);
        return c.privateGroup && !c.visible;
    }

    /**
     * What rule 7 weighs there of the member of {@code memberKey} and a file of time {@code tsSeconds}: the time this
     * device first ran with that condition, the first sight of that member there and a ban of it.
     */
    private static void memberFacts(final Device d, final Case c, final String groupId,
                                    @Nullable final String memberKey, final long tsSeconds)
    {
        memberFacts(c, tsSeconds, d.privateRuleSince(), (memberKey == null) ? 0L : d.firstSeenMs(groupId, memberKey),
                    memberKey != null && d.banned(groupId, memberKey));
    }

    /**
     * Those facts as read: the time this device first ran with that condition, in Unix seconds, the first sight of the
     * member there, in ms (0 or less for never), and whether it holds the member banned.
     */
    private static void memberFacts(final Case c, final long tsSeconds, final long ruleSince, final long firstSeenMs,
                                    final boolean banned)
    {
        c.ruleBefore = tsSeconds - ruleSince;
        c.seen = firstSeenMs > 0L;
        c.seenBefore = c.seen ? tsSeconds - firstSeenMs / 1000L : 0L;
        c.banned = banned;
    }

    /**
     * KHANDAQ (GRP-28, rule 7): the time of a file of ours that the first sight of a member is weighed against: the
     * time its 02 52 signed, else the time its row was sent (a file of v2, which no one signs), as on iOS.
     */
    static long ownTs(final GroupMessage row)
    {
        return (row.file_sig_ts > 0L) ? row.file_sig_ts : LargeFileRules.createdOf(row.sent_timestamp);
    }

    /**
     * KHANDAQ (GRP-28, rule 7): when this device first ran with the condition of rule 7 in a private group, in Unix
     * seconds, kept once in the profile's {@code rows} under {@link #RULE_SINCE_KEY}: {@code nowSeconds}, written,
     * when none is kept. A file of an earlier time is answered as before. 0 without a profile.
     */
    static synchronized long privateRuleSince(final GroupMessageTombstones.Rows rows, final long nowSeconds)
    {
        if (!rows.ready())
        {
            return 0L;
        }
        final long kept = secondsOf(rows.get(RULE_SINCE_KEY));
        if (kept > 0L)
        {
            return kept;
        }
        rows.put(RULE_SINCE_KEY, Long.toString(nowSeconds));
        return nowSeconds;
    }

    /**
     * {@link #privateRuleSince} of the open profile, now: as its Tox starts (TrifaToxService) and at the first answer
     * that weighs it.
     */
    static long keepPrivateRuleSince()
    {
        return privateRuleSince(HelperMessageDelete.G_OPTS_ROWS, System.currentTimeMillis() / 1000L);
    }

    /** A kept time in seconds, 0 for none. */
    static long secondsOf(@Nullable final String kept)
    {
        if (kept == null)
        {
            return 0L;
        }
        try
        {
            return Long.parseLong(kept.trim());
        }
        catch (NumberFormatException e)
        {
            return 0L;
        }
    }

    /**
     * A row a backup restored: synced, from no member (AndroidBackupImport). A row of the history names the member it
     * came from (HelperGroup, GroupFileRecordClient), and a row that came live is not synced.
     */
    static boolean restored(final GroupMessage row)
    {
        return row.was_synced && (row.tox_group_peer_pubkey_syncer_01 == null
                                  || row.tox_group_peer_pubkey_syncer_01.isEmpty());
    }

    /** The times of the last day the file went whole to the member, older ones dropped. Under LOCK. */
    private static ArrayDeque<Long> timesOf(final String key, final long nowMs)
    {
        ArrayDeque<Long> times = WHOLE_SENT.get(key);
        if (times == null)
        {
            times = new ArrayDeque<>();
            WHOLE_SENT.put(key, times);
        }
        for (final Iterator<Long> it = times.iterator(); it.hasNext(); )
        {
            if (nowMs - it.next() >= DAY_SECONDS * 1000L)
            {
                it.remove();
            }
        }
        return times;
    }

    /** The request as the author reads its 01 14: the same bytes, of the version 01 and the id 14. */
    private static byte[] asRequest(final byte[] request)
    {
        final byte[] out = Arrays.copyOf(request, request.length);
        out[6] = NgcGroupFileTransfer.VERSION_V1;
        out[7] = NgcGroupFileTransfer.PKT_FILE_REQUEST;
        return out;
    }

    private static boolean[] wanted(final int[] chunks, final int totalChunks)
    {
        final boolean[] out = new boolean[totalChunks];
        for (final int chunk : chunks)
        {
            out[chunk] = true;
        }
        return out;
    }

    static int chunksOf(final long size)
    {
        return (int) ((size + NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX - 1) / NgcGroupFileTransfer.CHUNK_PAYLOAD_MAX);
    }

    private static String serveKey(final String groupId, final String fileIdHex, final String memberKey)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + String.valueOf(fileIdHex).toUpperCase(Locale.ROOT) + "|"
               + memberKey.toUpperCase(Locale.ROOT);
    }

    private static String checkedKey(final GroupMessage row)
    {
        return checkedKey(row.group_identifier, row.msg_id_hash, row.file_sha256);
    }

    private static String checkedKey(final String groupId, final String fileIdHex, final String sha256Hex)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + String.valueOf(fileIdHex).toUpperCase(Locale.ROOT) + "|"
               + String.valueOf(sha256Hex).toUpperCase(Locale.ROOT);
    }

    private static String shortId(final GroupMessage row)
    {
        return (row.msg_id_hash == null) ? "-" : row.msg_id_hash.substring(0, Math.min(8, row.msg_id_hash.length()));
    }

    private static <V> LinkedHashMap<String, V> keeping()
    {
        return new LinkedHashMap<String, V>(16, 0.75f, true)
        {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, V> eldest)
            {
                return size() > KEPT_MOST;
            }
        };
    }
}
