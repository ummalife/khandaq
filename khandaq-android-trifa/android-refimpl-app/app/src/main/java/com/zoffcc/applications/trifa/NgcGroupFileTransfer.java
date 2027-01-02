package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.HelperGeneric.bytebuffer_to_hexstring;
import static com.zoffcc.applications.trifa.HelperGeneric.hex_to_bytes;
import static com.zoffcc.applications.trifa.HelperGeneric.write_chunk_to_VFS_file;
import static com.zoffcc.applications.trifa.HelperFiletransfer.get_incoming_filetransfer_local_filename;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isGroupMessageMediaReady;
import static com.zoffcc.applications.trifa.HelperFiletransfer.isIocipherVirtualPath;
import static com.zoffcc.applications.trifa.HelperGroup.mark_ngc_file_transfer_failed;
import static com.zoffcc.applications.trifa.HelperGroup.notify_group_file_send_progress_bytes;
import static com.zoffcc.applications.trifa.HelperGroup.notify_group_file_recv_progress_bytes;
import static com.zoffcc.applications.trifa.HelperGroup.record_ngc_transfer_started;
import static com.zoffcc.applications.trifa.HelperGroup.tox_group_by_groupid__wrapper;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_is_connected;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_self_get_peer_id;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_send_custom_private_packet;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_by_public_key;
import static com.zoffcc.applications.trifa.MainActivity.tox_group_peer_get_connection_status;
import static com.zoffcc.applications.trifa.TRIFAGlobals.KHANDAQ_MAX_FILE_TRANSFER_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TOX_GROUP_CONNECTION_STATUS;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_FILE_DIR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_for_battery_savings_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.global_last_activity_incoming_ft_ts;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILESIZE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_MAX_NGC_FILE_AND_HEADER_SIZE;

/**
 * Chunked NGC group file transfer (pkt 0x12 begin + 0x13 chunks) for files up to 200 MB.
 * Streams from disk — does not load the whole file into RAM.
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a file over 200 MiB, up to 2 GiB, goes as the v2 offer: the same
 * packets under version 0x02, whose BEGIN carries the hash of the file and of a text that tells an old member, who
 * drops version 0x02, to update Khandaq. The version of a file follows its size (versionOf). This build takes v2;
 * it sends a file over 200 MiB only with LargeFileRules.GROUP_V2_SEND on (sendVersionOf), which waits for the desktop
 * and iOS to take v2.
 */
public final class NgcGroupFileTransfer
{
    private static final String TAG = "NgcGroupFileTransfer";

    static final byte PKT_FILE_BEGIN = 0x12;
    static final byte PKT_FILE_CHUNK = 0x13;
    /** Receiver asks the original sender to (re)transmit begin + chunks. */
    static final byte PKT_FILE_REQUEST = 0x14;

    static final int FILE_BEGIN_HEADER = 6 + 1 + 1 + 32 + 4 + 255 + 8 + 4 + 4;
    static final int FILE_CHUNK_HEADER = 6 + 1 + 1 + 32 + 4 + 4;
    static final int FILE_REQUEST_HEADER = 6 + 1 + 1 + 32 + 4;
    /** KHANDAQ (0.2.56): the most chunks one iPhone request lists (iOS kOCTNgcNackMaxIndicesPerPacket). */
    static final int FILE_REQUEST_MAX_LISTED_CHUNKS = 256;
    static final int CHUNK_PAYLOAD_MAX = TOX_MAX_NGC_FILE_AND_HEADER_SIZE - FILE_CHUNK_HEADER;

    private static final int MAX_ORPHAN_CHUNKS = 512;
    /**
     * KHANDAQ (audit A): chunks a real file can ever need — the largest file we accept, carried at the
     * largest payload a packet can hold. totalChunks/chunkPayload in a BEGIN are attacker-chosen bytes:
     * matching totalChunks against ceil(totalSize/chunkPayload) alone still lets chunkPayload=1 declare
     * 209_715_200 chunks for a "200 MB" file and OOM-kill us on the received[] allocation. Same bound as
     * iOS (kOCTNgcMaxFileTransferBytes / kOCTNgcChunkPayloadMax) and desktop (maxChunks): 200 MB / 36952
     * = 5676 chunks, so an honest 200 MB file still transfers.
     */
    private static final long MAX_LEGIT_CHUNKS =
            (KHANDAQ_V1_FILE_TRANSFER_BYTES + CHUNK_PAYLOAD_MAX - 1) / CHUNK_PAYLOAD_MAX;
    /** KHANDAQ (task 14): the same bound for a v2 file, of up to 2 GiB: 58,116 chunks. */
    private static final long MAX_LEGIT_CHUNKS_V2 = LargeFileRules.chunks(KHANDAQ_MAX_FILE_TRANSFER_BYTES);
    /** KHANDAQ (task 14): the version byte of a group file's packets, up to 200 MiB and over it. */
    static final byte VERSION_V1 = 0x01;
    static final byte VERSION_V2 = LargeFileRules.VERSION_V2;
    /**
     * KHANDAQ (audit B): distinct msg_ids we buffer pre-BEGIN chunks for. The legitimate chunk-before-BEGIN
     * race is one transfer racing its own BEGIN by milliseconds; without a cap any peer grows the map by a
     * key (and ~37 KB per packet) per forged msg_id for the whole process lifetime. Mirrors iOS' 8.
     */
    private static final int MAX_ORPHAN_ASSEMBLIES = 8;
    /** Orphans older than this can no longer be racing a live BEGIN — drop them (iOS: 60 s). */
    private static final long ORPHAN_CHUNK_TTL_MS = 60_000L;
    /**
     * Hard ceiling over ALL orphan keys. The per-key cap alone allows 8 * 512 * ~37 KB. Honest orphans are
     * milliseconds old when their BEGIN lands, so shedding the globally OLDEST first drops a flooder's
     * backlog and leaves the racing transfer's freshly queued chunks intact.
     */
    private static final long ORPHAN_TOTAL_BYTES_MAX = 16L * 1024L * 1024L;
    /** Bytes currently held in {@link #orphanChunks}. Guarded by {@code synchronized (orphanChunks)}. */
    private static long orphanBytes = 0L;
    /**
     * KHANDAQ (audit B): in-memory incoming assemblies. Each costs a boolean[] plus a VFS file, and a peer
     * can open one per forged msg_id that never completes. Eviction is STATE-only — the partial file, its
     * .rxmap and the DB row all stay, so the transfer rebuilds and resumes via restoreAssemblyFromMessage.
     */
    private static final int MAX_INCOMING_ASSEMBLIES = 24;

    /**
     * KHANDAQ (0.2.56): keys (group:msg) of files whose own send is queued or running (sendGroupFileChunked,
     * sendGroupFileSmall), and of those a resend of the whole file for one member's request is
     * (handleIncomingFileRequest). Each kind once per file. Apart, so that a resend that runs for one member cannot
     * swallow the file's own send. KHANDAQ (0.2.57): a resend of the chunks a member asked for is one per file and
     * member (SERVES), and runs while the file's own send does too, with the chunks that send passed
     * (enqueueChunkedSend).
     */
    private static final java.util.Set<String> inflightOwnSends = ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> inflightServes = ConcurrentHashMap.newKeySet();
    /** KHANDAQ (0.2.57): the resends of the chunks members asked for, per file and member (NgcFileServes). */
    private static final NgcFileServes SERVES = new NgcFileServes();
    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the members that stopped a file of ours, or of a member,
     * that a send of ours sends (STOP, handleIncomingStop), and when a BEGIN of a file stopped or deleted here was
     * answered last (answerStopped). In memory (NgcFileStops).
     */
    private static final NgcFileStops STOPS = new NgcFileStops();
    /** Diagnostic: counts every incoming chunk packet that reaches the callback (delivery vs processing). */
    private static final java.util.concurrent.atomic.AtomicLong recvChunkPktCount =
            new java.util.concurrent.atomic.AtomicLong();
    /** Diagnostic: chunks dropped because they came from a peer that does not own the transfer. */
    private static final java.util.concurrent.atomic.AtomicLong rejectedForeignChunkCount =
            new java.util.concurrent.atomic.AtomicLong();
    /** While incoming chunks arrive faster than this, suppress resend requests (transfer is healthy). */
    private static final long INCOMING_PROGRESS_STALL_MS = 8_000L;
    /** KHANDAQ (task 15): when this device last sent a packet of a group file (spendPace); 0 for never. */
    private static volatile long lastPacketSentMs = 0L;

    /** KHANDAQ (0.2.56): one pace for every group file packet this device sends (NgcUploadPace). */
    private static final NgcUploadPace PACE = new NgcUploadPace();
    /** KHANDAQ (0.2.57): and one for those that go to a member over a relay (NgcUploadPace.overRelay). */
    private static final NgcUploadPace RELAY_PACE = new NgcUploadPace(NgcUploadPace.RELAYED_BYTES_PER_SECOND);
    /** KHANDAQ (0.2.56): our group files that wait for a member to send them to (NgcOutgoingFileWaits). */
    private static final NgcOutgoingFileWaits WAITS = new NgcOutgoingFileWaits();
    /** KHANDAQ (0.2.56): how often each incoming file asked its sender for missing chunks (NgcFileNackBudget). */
    private static final NgcFileNackBudget NACKS = new NgcFileNackBudget();
    /**
     * KHANDAQ (0.2.56): a file whose group has had nobody to send to for this long, in the middle of its send, waits
     * for a member (WAITS) instead of going on. A member a moment away (a peer list read between two of toxcore's
     * updates) does not stop it.
     */
    private static final long NO_MEMBER_GRACE_MS = 5_000L;
    /**
     * KHANDAQ (0.2.56): every member refused the packet for this long: they are gone, or stuck. Not a live member
     * whose send array is full: toxcore drops a member whose oldest unacknowledged packet is GC_CONFIRMED_PEER_TIMEOUT
     * (58 s) old ("Send array stuck; timing out peer"), so its refusals end well within this. The file then waits for
     * a member like one that found nobody. It used to be said not sent after 20 s of refusals.
     */
    private static final long REFUSED_LIMIT_MS = 75_000L;
    /** A packet went to at least one member. */
    private static final int SEND_OK = 1;
    /** Nobody took the packet: no member to send to for NO_MEMBER_GRACE_MS, or refused by all for REFUSED_LIMIT_MS. */
    private static final int SEND_NO_MEMBER = -1;
    /** The file was cancelled, or the thread interrupted. */
    private static final int SEND_STOPPED = -2;
    /** KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): every member the packet was to go to stopped the file. */
    private static final int SEND_ALL_STOPPED = -3;
    /**
     * KHANDAQ (0.2.56): g_opts key prefix ("kqngcsend_" + group|msg) of our group files that have not gone whole yet,
     * in the key/value table the cancel tombstone uses (no schema change). Set when a file's send begins, removed
     * once it went whole; a restart brings the files that still have it back to wait for a member.
     */
    private static final String PENDING_SEND_PREFIX = "kqngcsend_";
    /** keyLike pattern of PENDING_SEND_PREFIX: its "_" escaped, as LIKE reads it as any character. */
    private static final String PENDING_SEND_LIKE = "kqngcsend\\_%";
    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): g_opts key prefix ("kqngcresume_" + group|msg) of the place the
     * own send of our file reached, the last chunk it sent: kept once every RESUME_POINT_CHUNKS chunks while the file
     * is pending (keepResumePoint) and removed with its pending mark. A send after a restart of the app goes on from
     * there (restoreResumePoint), and the chunks the run before it sent since that place go again; it went again from
     * its first chunk.
     */
    private static final String RESUME_POINT_PREFIX = "kqngcresume_";
    /** How often the own send keeps its place: once every 32 chunks it sent, about 1.2 MB. */
    private static final int RESUME_POINT_CHUNKS = 32;
    /** Keys (group|msg) of our pending files: those marked in this run, and those the database had at its start. */
    private static final java.util.Set<String> pendingSends = ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.atomic.AtomicBoolean pendingSendsLoadQueued =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean pendingSendsLoaded = false;
    /** The database work of the send states (pending marks, finding a waiting file's row): off the tox thread. */
    private static final ExecutorService STATE_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "ngc-group-file-state");
        t.setDaemon(true);
        return t;
    });

    /** Outgoing FT targets: one requester peer (resend) or fan-out to every online peer. */
    private static final class PeerSendTargets
    {
        /** {@code true} unless this is a FILE_REQUEST resend to a specific peer. */
        final boolean fanOutAllOnline;
        /**
         * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): of the own send, the members online it
         * goes to (GroupFileHolderServe.ownSend); of a send to the member that asked, whether it goes to that member
         * (GroupFileHolderServe.toMember).
         */
        private final GroupFileHolderServe.OwnSend ownSend;
        /**
         * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): of a send to one member, the key its peer id named as the
         * member asked; null for the own send.
         */
        private final String memberKey;
        long[] peerIds;
        /** KHANDAQ (MED-16): dropStopped left none of the targets: every one of them stopped the file. */
        boolean allStopped;

        /**
         * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a send to the one member of {@code peerId} that asked, by
         * the key {@code memberKey} that peer id named then. KHANDAQ (GRP-28, section 12 rule 7): while rule 7 lets
         * the file go to that member ({@code toMember}), asked before each packet.
         */
        PeerSendTargets(final long peerId, final String memberKey, final GroupFileHolderServe.OwnSend toMember)
        {
            this.peerIds = new long[]{peerId};
            this.fanOutAllOnline = false;
            this.ownSend = toMember;
            this.memberKey = memberKey;
        }

        /** KHANDAQ (GRP-28, section 12 rule 7): the own send of a file, to the members online it goes to. */
        PeerSendTargets(final long groupNum, final GroupFileHolderServe.OwnSend ownSend)
        {
            this.fanOutAllOnline = true;
            this.ownSend = ownSend;
            this.memberKey = null;
            this.peerIds = ownSend.of(groupNum, HelperGroup.pickChunkedFileUnicastPeerIds(groupNum));
        }

        /**
         * KHANDAQ (GRP-28, section 12 rule 7): whether a packet the pace lets go now goes to {@code peerId} too: the
         * own send and a send to the member that asked ask again (OwnSend), so that a member removed or banned while
         * the packet waited gets none of it.
         */
        boolean goesNow(final long groupNum, final long peerId)
        {
            return (ownSend == null) || ownSend.goesTo(groupNum, peerId);
        }

        void refreshOnlinePeers(final long groupNum)
        {
            if (groupNum < 0)
            {
                return;
            }
            if (fanOutAllOnline)
            {
                peerIds = ownSend.of(groupNum, HelperGroup.pickChunkedFileUnicastPeerIds(groupNum));
            }
            else if (peerIds.length > 0 && !(isGroupPeer(groupNum, peerIds[0])
                                             && sameMember(memberKey, peerPubkeyOf(groupNum, peerIds[0]))
                                             && goesNow(groupNum, peerIds[0])))
            {
                // KHANDAQ (0.2.56): the member who asked has left: nobody to serve. KHANDAQ (MED-16): nor once its
                // peer id names another key. KHANDAQ (GRP-28, section 12 rule 7): nor once rule 7 lets the file go
                // to it no more: the send then waits for a member and ends, as it does once its member left. Were
                // the member kept, each round would find it out at once and go round again with no pause.
                peerIds = new long[0];
            }
        }

        /**
         * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): the members that stopped the file {@code fileKey} (STOPS)
         * go from the targets, until they ask for it again; {@link #allStopped} once they were all of them.
         */
        void dropStopped(final long groupNum, final String fileKey)
        {
            allStopped = false;
            if ((peerIds.length == 0) || !STOPS.any(fileKey))
            {
                return;
            }
            final long[] kept = new long[peerIds.length];
            int n = 0;
            for (final long peerId : peerIds)
            {
                if (!STOPS.has(fileKey, peerPubkeyOf(groupNum, peerId)))
                {
                    kept[n++] = peerId;
                }
            }
            if (n < peerIds.length)
            {
                peerIds = Arrays.copyOf(kept, n);
                allStopped = (n == 0);
            }
        }

        boolean hasPrivatePeer()
        {
            return peerIds.length > 0;
        }

        String describe()
        {
            if (peerIds.length == 0)
            {
                return "broadcast";
            }
            if (peerIds.length == 1)
            {
                return "peer=" + peerIds[0];
            }
            final StringBuilder sb = new StringBuilder("peers=");
            for (int i = 0; i < peerIds.length; i++)
            {
                if (i > 0)
                {
                    sb.append(',');
                }
                sb.append(peerIds[i]);
            }
            return sb.toString();
        }
    }

    /** Whether the peer is still in the group's peer list (toxcore lists the peers it has not timed out). */
    static boolean isGroupPeer(final long groupNum, final long peerId)
    {
        try
        {
            final long[] peers = MainActivity.tox_group_get_peerlist(groupNum);
            if (peers != null)
            {
                for (final long p : peers)
                {
                    if (p == peerId)
                    {
                        return true;
                    }
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return false;
    }

    /** How many user-initiated files upload in parallel (they share one tox connection but interleave chunks). */
    private static final int MAX_PARALLEL_USER_SENDS = 3;

    /** User-initiated chunked sends — small pool so multiple files upload concurrently instead of one-at-a-time. */
    private static final ExecutorService SEND_EXECUTOR = Executors.newFixedThreadPool(MAX_PARALLEL_USER_SENDS, r -> {
        final Thread t = new Thread(r, "ngc-group-file-send");
        t.setDaemon(true);
        return t;
    });

    /**
     * KHANDAQ (0.2.56): our files of one packet (sendGroupFileSmall), on a thread of their own. They went on
     * SEND_EXECUTOR, and a chunked send holds a thread of it for the whole of its paced send (half an hour for 100 MB
     * to eight members): a photo waited behind three big files, its row saying "sending" all that time. Its one packet
     * still waits for the pace, which it shares with the chunked sends, but not for a whole file.
     */
    private static final ExecutorService SMALL_SEND_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "ngc-group-file-send-small");
        t.setDaemon(true);
        return t;
    });

    /** KHANDAQ (task 14): a v2 file whose whole file misses its hash this many times is failed. */
    static final int HASH_MISSES_BEFORE_FAIL = 2;
    /** KHANDAQ (task 48): the number of the last check of a whole file begun (beginCheck), each check its own. */
    private static final AtomicLong FILE_CHECKS = new AtomicLong();
    /** KHANDAQ (task 14): the reads of a whole v2 file for its hash (checkWholeThenComplete), one at a time. */
    private static final ExecutorService CHECK_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "ngc-group-file-check");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** FILE_REQUEST resends (background recovery / cross-group history-sync) — single thread, lower priority. */
    private static final ExecutorService RESEND_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        final Thread t = new Thread(r, "ngc-group-file-resend");
        t.setDaemon(true);
        return t;
    });

    /** >0 while a user-initiated send is running — background resends defer to it to keep the tox node free. */
    private static final java.util.concurrent.atomic.AtomicInteger activeUserSends =
            new java.util.concurrent.atomic.AtomicInteger();
    /** Global rate-limit for servicing incoming resend requests so background sync can't saturate transport. */
    private static final java.util.concurrent.atomic.AtomicLong lastResendServiceTs =
            new java.util.concurrent.atomic.AtomicLong();
    private static final long RESEND_SERVICE_THROTTLE_MS = 4_000L;
    /** Guards {@code tox_group_reconnect} so a mid-transfer flap can't reset the lossless session repeatedly. */
    private static final Map<String, Long> lastGroupReconnectTs = new ConcurrentHashMap<>();
    private static final long GROUP_RECONNECT_MIN_INTERVAL_MS = 25_000L;

    private static final Map<String, IncomingAssembly> assemblies = new ConcurrentHashMap<>();
    private static final Map<String, List<OrphanChunk>> orphanChunks = new ConcurrentHashMap<>();
    /** Receives that finished — set the instant the last chunk lands so a late BEGIN/chunk/NACK/timeout
     *  can't spawn a phantom "all missing" re-download (which showed a false "Download failed"). */
    private static final java.util.Set<String> completedReceives = ConcurrentHashMap.newKeySet();

    private static String receiveDoneKey(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + ":" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    static boolean isReceiveAlreadyComplete(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null
                && completedReceives.contains(receiveDoneKey(groupId, msgIdHash));
    }

    static void markReceiveComplete(final String groupId, final String msgIdHash)
    {
        if (groupId != null && msgIdHash != null)
        {
            completedReceives.add(receiveDoneKey(groupId, msgIdHash));
        }
    }

    private NgcGroupFileTransfer()
    {
    }

    static boolean shouldUseChunkedTransfer(final long fileSize)
    {
        return fileSize > TOX_MAX_NGC_FILESIZE;
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): the version of every packet of a group file of {@code size}
     * bytes: 0x01 up to 200 MiB, as every client takes it, 0x02 above.
     */
    static byte versionOf(final long size)
    {
        return (size > KHANDAQ_V1_FILE_TRANSFER_BYTES) ? VERSION_V2 : VERSION_V1;
    }

    /**
     * KHANDAQ (task 14): the version this build sends a group file of {@code size} bytes in, or 0 when it does not
     * send it: over 200 MiB only with {@code v2Send} (LargeFileRules.GROUP_V2_SEND), and never over 2 GiB. Every BEGIN
     * we send takes its version here, so with v2 sending off no BEGIN 02 goes.
     */
    static byte sendVersionOf(final long size, final boolean v2Send)
    {
        return ((size < 1L) || (size > LargeFileRules.groupSendCap(v2Send))) ? 0 : versionOf(size);
    }

    /**
     * The file-chunk admission rule, as a pure predicate so it can be tested without a Tox stack or VFS.
     *
     * KHANDAQ (internal audit L-1): {@code chunkIndex} and {@code chunkSize} are u32 fields read straight
     * out of a group packet, so they are fully attacker-chosen — and {@code readU32Be} hands back an int,
     * which is NEGATIVE for anything above 2^31. Every bound below has to hold before the chunk is copied
     * out of the packet or written into the file:
     * <ul>
     *   <li>index inside the count the BEGIN declared (a negative index would also index backwards);</li>
     *   <li>the bytes are actually present in this packet;</li>
     *   <li>the chunk is no larger than the payload size the BEGIN declared;</li>
     *   <li>index*payload + size stays inside the declared file size — the bound that was missing, which
     *       let a chunk write past the end of the file it claimed to belong to.</li>
     * </ul>
     * An honest sender always emits {@code chunkSize <= chunkPayload} and a short final chunk, so nothing
     * a shipped client produces is rejected here.
     *
     * @param chunkIndex   declared 0-based chunk index (may be negative — see above)
     * @param chunkSize    declared payload bytes of this chunk (may be negative — see above)
     * @param packetLength total bytes actually received in this packet, header included
     * @param totalChunks  chunk count declared by the BEGIN packet for this transfer
     * @param chunkPayload payload size per chunk declared by the BEGIN packet
     * @param totalSize    file size declared by the BEGIN packet
     */
    static boolean isValidFileChunkHeader(final int chunkIndex, final int chunkSize, final int packetLength,
                                          final int totalChunks, final int chunkPayload, final long totalSize)
    {
        if (chunkIndex < 0 || chunkIndex >= totalChunks || chunkSize < 1)
        {
            return false;
        }
        if ((FILE_CHUNK_HEADER + chunkSize) > packetLength || chunkSize > chunkPayload)
        {
            return false;
        }
        // long arithmetic on purpose: index and payload are both bounded above, but their product is not
        // guaranteed to fit an int, and an overflow here would wrap into a passing comparison.
        final long chunkOffset = (long) chunkIndex * (long) chunkPayload;
        return (chunkOffset + (long) chunkSize) <= totalSize;
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 3; audit A): the scalars of an incoming BEGIN, as a pure predicate
     * beside the rule of a chunk. A BEGIN of v1 is of a file of up to 200 MiB, what every client sends as v1, one of v2
     * of up to the cap; its payload is no larger than a chunk carries; and its count is exactly the one its size asks
     * for, no larger than a real file of its version needs (MAX_LEGIT_CHUNKS). Checked before anything is derived from
     * them: the payload is a divisor, and the count sizes the bitmap of what came.
     */
    static boolean isValidBeginScalars(final boolean v2, final long totalSize, final int chunkPayload,
                                       final int totalChunks)
    {
        final long sizeCap = v2 ? KHANDAQ_MAX_FILE_TRANSFER_BYTES : KHANDAQ_V1_FILE_TRANSFER_BYTES;
        final long chunkCap = v2 ? MAX_LEGIT_CHUNKS_V2 : MAX_LEGIT_CHUNKS;
        if (totalSize < 1 || totalSize > sizeCap || totalChunks < 1 || chunkPayload < 1
                || chunkPayload > CHUNK_PAYLOAD_MAX)
        {
            return false;
        }
        final long expectedChunks = (totalSize + chunkPayload - 1L) / chunkPayload;
        return totalChunks == expectedChunks && expectedChunks <= chunkCap;
    }

    static boolean isReceiveComplete(final String groupId, final String msgIdHash)
    {
        if ((groupId == null) || (msgIdHash == null))
        {
            return false;
        }
        if (isReceiveAlreadyComplete(groupId, msgIdHash))
        {
            return true;
        }

        final GroupMessage message = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHash);
        return (message != null) && isGroupMessageMediaReady(message, null);
    }

    /**
     * KHANDAQ (0.2.59, group files): whether an incoming chunked file still misses chunks, whatever its length. Its
     * chunks are written in place, each at its offset, so the file has its full length once its last chunk landed. QA
     * live of 0.2.59: the last of 171 chunks came with 80 missing, the file read as downloaded
     * (HelperFiletransfer.isGroupMessageMediaReady), and nothing asked for the rest. What a file misses is in its
     * assembly, or in its .rxmap when no assembly holds it (after a restart); a file that came whole has neither.
     *
     * @param mediaPath the file the message shows (HelperFiletransfer.resolveGroupMessageMediaPath)
     */
    static boolean isReceiveUnfinished(final GroupMessage message, final String mediaPath)
    {
        if (message == null || message.direction == 1 || message.group_identifier == null
                || message.msg_id_hash == null || !shouldUseChunkedTransfer(message.filesize))
        {
            return false;
        }
        if (isReceiveAlreadyComplete(message.group_identifier, message.msg_id_hash))
        {
            return false;
        }
        final IncomingAssembly asm = incomingAssemblyOf(message.group_identifier, message.msg_id_hash);
        if (asm != null)
        {
            return asm.receivedCount < asm.totalChunks;
        }
        return mediaPath != null && rxMapMissesChunksAt(mediaPath, message.filesize);
    }

    /** The assembly that receives the file {@code msgIdHash} of the group {@code groupId}, or null. */
    private static IncomingAssembly incomingAssemblyOf(final String groupId, final String msgIdHash)
    {
        for (final IncomingAssembly asm : assemblies.values())
        {
            if (asm.groupId != null && asm.msgId != null && asm.groupId.equalsIgnoreCase(groupId)
                    && bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), true).equalsIgnoreCase(msgIdHash))
            {
                return asm;
            }
        }
        return null;
    }

    /** KHANDAQ (MED-16): whether an assembly receives the file {@code msgIdHash} of the group {@code groupId}. */
    static boolean hasIncomingAssembly(final String groupId, final String msgIdHash)
    {
        return (groupId != null) && (msgIdHash != null) && (incomingAssemblyOf(groupId, msgIdHash) != null);
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the transfer ids, in lower case, of the members' files
     * of the group {@code groupId} whose bytes come here as this run knows them: an assembly receives the file, or it
     * was given up after a silence of its sender. Memory only: Delete of the group reads the rows of these, not every
     * row of the group.
     */
    static java.util.Set<String> incomingFilesOf(final String groupId)
    {
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        if (groupId == null)
        {
            return ids;
        }
        for (final IncomingAssembly asm : assemblies.values())
        {
            if ((asm.groupId != null) && (asm.msgId != null) && asm.groupId.equalsIgnoreCase(groupId))
            {
                ids.add(bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), false));
            }
        }
        final String prefix = receiveDoneKey(groupId, "");
        idsAfter(NACKS.gaveUpWith(prefix), prefix, ids);
        return ids;
    }

    /**
     * KHANDAQ (inbox #106, task 14): Decline or Cancel on a file of a member (HelperGroup.stop_ngc_incoming_file): its
     * assembly goes, with the chunks kept for it and the tap that wanted a v2 file, and so do its part
     * ({@code partPath} when no assembly holds it in this run) and its map of chunks. Its next chunks find no
     * assembly and are dropped while it is stopped; nothing is sent to the group.
     */
    static void dropIncoming(final String groupId, final String msgIdHash, final String partPath)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        String path = partPath;
        for (final Map.Entry<String, IncomingAssembly> entry : assemblies.entrySet())
        {
            final IncomingAssembly asm = entry.getValue();
            if (asm.groupId != null && asm.msgId != null && asm.groupId.equalsIgnoreCase(groupId)
                && bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), true).equalsIgnoreCase(msgIdHash))
            {
                assemblies.remove(entry.getKey());
                dropOrphanList(entry.getKey());
                if (asm.outPath != null)
                {
                    path = asm.outPath;
                }
            }
        }
        // Chunks of it that came before a BEGIN and wait for one expire by themselves: no BEGIN of it makes an
        // assembly while it is stopped, so none of them is written.
        forgetWanted(groupId.toLowerCase(Locale.ROOT), msgIdHash);
        if (path == null || path.isEmpty())
        {
            return;
        }
        HelperGeneric.flush_close_vfs_write_cache(path);
        deleteReceivedBitmap(path);
        try
        {
            if (isIocipherVirtualPath(path))
            {
                new info.guardianproject.iocipher.File(path).delete();
            }
            else
            {
                new java.io.File(path).delete();
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "dropIncoming:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a ban came to hold here. Each file of the group under
     * way here that takes no more of its bytes stops at once (stopIfKeptOut), and what came of it goes.
     */
    static void stopKeptOut(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        for (final IncomingAssembly asm : new ArrayList<>(assemblies.values()))
        {
            if (asm.groupId != null && asm.msgId != null && asm.groupId.equalsIgnoreCase(groupId))
            {
                stopIfKeptOut(asm, bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), true));
            }
        }
    }

    /**
     * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a file under way whose row takes no more of its bytes
     * (GroupModeration.takesBytesNow), or, with no row yet, that a member sends whom the entries keep out (as at its
     * end, HelperGroup.handle_incoming_group_file_complete), stops as on Cancel: what came of it goes with its part and
     * its map of chunks, its watchdog asks nothing more, and nothing of it is asked or written until a tap asks for it
     * again (HelperGroup.stop_ngc_incoming_file). True when it stopped.
     */
    private static boolean stopIfKeptOut(final IncomingAssembly asm, final String msgIdHex)
    {
        final GroupMessage row = HelperGroup.find_group_message_by_msg_id_hash(asm.groupId, msgIdHex);
        if ((row != null) ? GroupModeration.takesBytesNow(row)
                          : GroupModeration.admitsLive(asm.groupId, asm.senderPubkey, GroupModerationRules.WHAT_FILE,
                                                       msgIdHex))
        {
            return false;
        }
        HelperGeneric.logI(TAG, "keptOut:stopped msg=" + msgIdHex.substring(0, Math.min(8, msgIdHex.length())));
        HelperGroup.disarm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
        // Its part first, so that its row is no file here whole when it stops.
        dropIncoming(asm.groupId, msgIdHex, asm.outPath);
        if (row != null)
        {
            HelperGroup.stop_ngc_incoming_file(row);
        }
        return true;
    }

    /**
     * KHANDAQ (PARITY MED-18, inbox #106): whether the person stopped the file here (Decline or Cancel,
     * HelperGroup.stop_ngc_incoming_file) while a packet of it went past the check of the stop: its packets come on
     * the tox thread, the stop on the main one. What that packet opened or wrote after the stop took what came goes
     * again, as the stop left it, and its watchdog asks nothing more. True when it was stopped.
     */
    private static boolean stoppedMeanwhile(final String groupId, final String msgIdHex, final String partPath)
    {
        if (!HelperGroup.is_ngc_incoming_stopped(groupId, msgIdHex))
        {
            return false;
        }
        HelperGeneric.logI(TAG, "stopped here meanwhile msg=" + msgIdHex.substring(0, Math.min(8, msgIdHex.length())));
        HelperGroup.disarm_ngc_incoming_file_timeout(groupId, msgIdHex);
        dropIncoming(groupId, msgIdHex, partPath);
        return true;
    }

    static boolean hasIncomingAssemblyInProgress(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        try
        {
            final long groupNum = tox_group_by_groupid__wrapper(groupId);
            if (groupNum < 0)
            {
                return false;
            }
            byte[] msgId = hex_to_bytes(msgIdHash);
            if (msgId.length != 32)
            {
                final byte[] fixed = new byte[32];
                System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
                msgId = fixed;
            }
            final IncomingAssembly asm = assemblies.get(assemblyKey(groupNum, msgId));
            if (asm == null || asm.receivedCount <= 0 || asm.receivedCount >= asm.totalChunks)
            {
                return false;
            }
            // Suppress resend only while chunks are ACTIVELY arriving; allow it once the flow stalls.
            return (System.currentTimeMillis() - asm.lastChunkTs) < INCOMING_PROGRESS_STALL_MS;
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    static void prepareRetryReceive(final GroupMessage message)
    {
        if (message == null || message.msg_id_hash == null || message.group_identifier == null)
        {
            return;
        }

        try
        {
            byte[] msgId = hex_to_bytes(message.msg_id_hash);
            if (msgId.length != 32)
            {
                final byte[] fixed = new byte[32];
                System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
                msgId = fixed;
            }

            final long groupNum = tox_group_by_groupid__wrapper(message.group_identifier);
            if (groupNum < 0)
            {
                return;
            }

            final String groupId = message.group_identifier.toLowerCase(Locale.ROOT);
            final String assemblyKey = assemblyKey(groupNum, msgId);

            // NON-DESTRUCTIVE retry: keep any in-progress assembly and already-written chunks.
            // The sender re-emits the whole file on FILE_REQUEST; the receiver fills only the gaps
            // (duplicates are skipped). Wiping here reset multi-MB downloads to 0 every retry cycle.
            if (assemblies.get(assemblyKey) == null)
            {
                restoreAssemblyFromMessage(groupNum, groupId, msgId, message);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "prepareRetryReceive:EE:" + e.getMessage());
        }
    }

    static void sendGroupFileChunked(final GroupMessage g)
    {
        enqueueChunkedSend(g, -1L, null);
    }

    /** @param targetPeerId {@code >= 0} sends via private packet to that peer (FILE_REQUEST resend path). */
    static void sendGroupFileChunked(final GroupMessage g, final long targetPeerId)
    {
        enqueueChunkedSend(g, targetPeerId, null);
    }

    /**
     * Selective resend: {@code wanted[i] == true} sends only chunk {@code i} (receiver's missing set) to the member
     * {@code targetPeerId} (>= 0) who asked.
     */
    static void sendGroupFileChunkedSelective(final GroupMessage g, final long targetPeerId, final boolean[] wanted)
    {
        enqueueChunkedSend(g, targetPeerId, wanted);
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 7): another member's file this device holds,
     * to the member {@code peerId} that asked for it alone (GroupFileHolderServe), as a file of ours goes on a member's
     * request: whole when {@code wanted} is null, its BEGIN as its author sent it (beginPacketFor) and then its chunks,
     * else the chunks wanted.
     */
    static void serveTheirFile(final GroupMessage g, final long peerId, final boolean[] wanted)
    {
        if (g != null && g.direction != 1 && peerId >= 0L)
        {
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member that stopped it asks for it again.
            askedAgain(g, peerId);
            enqueueChunkedSend(g, peerId, wanted);
        }
    }

    /** KHANDAQ (task 41, section 12 rule 7): whether a send of the file to the member is queued or goes. */
    static boolean servesTo(final GroupMessage g, final long peerId)
    {
        final String key = beginResendKey(g.group_identifier, g.msg_id_hash);
        return inflightServes.contains(key) || SERVES.has(key + ":" + peerId);
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether a send of the file to a member is queued or goes, to any
     * member: Clear history waits for the serves of a member's file it stopped before the file goes.
     */
    static boolean servesAny(final GroupMessage g)
    {
        final String key = beginResendKey(g.group_identifier, g.msg_id_hash);
        return inflightServes.contains(key) || SERVES.hasFile(key);
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the transfer ids, in lower case, of the files of the
     * group {@code groupId} that this device sends or keeps to send, as this run knows them: a send of ours queued or
     * going, a file of ours pending (one that waits for a member among them), and a serve to a member of a file here
     * whole, of the whole file or of the chunks it asked for. Memory only.
     */
    static java.util.Set<String> sendsOf(final String groupId)
    {
        final java.util.Set<String> ids = goingSendsOf(groupId);
        if (groupId != null)
        {
            idsAfter(pendingSends, stateKey(groupId, ""), ids);
        }
        return ids;
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): the transfer ids, in lower case, of our files of the
     * group {@code groupId} that have not gone whole, as this run knows them: those pending, their send queued or
     * going, or waiting for a member. A send of ours is pending before it goes (HelperGroup.send_group_file), and no
     * more once its file went whole, before the send ends (outgoingSent). Memory only.
     */
    static java.util.Set<String> ownSendsOf(final String groupId)
    {
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        if (groupId != null)
        {
            idsAfter(pendingSends, stateKey(groupId, ""), ids);
        }
        return ids;
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rules 2 and 5): the transfer ids, in lower case, of the files
     * of the group {@code groupId} with a serve to a member queued or going, of the whole file or of the chunks it
     * asked for. Memory only.
     */
    static java.util.Set<String> servesOf(final String groupId)
    {
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        if (groupId != null)
        {
            final String prefix = beginResendKey(groupId, "");
            idsAfter(inflightServes, prefix, ids);
            idsAfter(SERVES.keysWith(prefix), prefix, ids);
        }
        return ids;
    }

    /** KHANDAQ (MED-16): whether a send of ours or a serve of a file of the group {@code groupId} is queued or goes. */
    static boolean sendsGoIn(final String groupId)
    {
        return !goingSendsOf(groupId).isEmpty();
    }

    /** The transfer ids, in lower case, of the files of the group with a send of ours or a serve queued or going. */
    private static java.util.Set<String> goingSendsOf(final String groupId)
    {
        final java.util.Set<String> ids = new java.util.LinkedHashSet<>();
        if (groupId == null)
        {
            return ids;
        }
        idsAfter(inflightOwnSends, beginResendKey(groupId, ""), ids);
        ids.addAll(servesOf(groupId));
        return ids;
    }

    /** Adds to {@code ids} what follows {@code prefix} in each key of {@code keys} that starts with it, up to a ":". */
    private static void idsAfter(final Iterable<String> keys, final String prefix, final java.util.Set<String> ids)
    {
        for (final String key : keys)
        {
            if (key.startsWith(prefix))
            {
                final int end = key.indexOf(':', prefix.length());
                ids.add(key.substring(prefix.length(), (end < 0) ? key.length() : end));
            }
        }
    }

    /**
     * One in-flight (queued or running) send per message and kind — receiver resend requests arrive every ~12s and
     * would otherwise pile up full re-sends on the single executor, starving freshly picked user files. KHANDAQ
     * (0.2.57): a resend of the chunks a member asked for is one per file and member, and a later request of that
     * member merges into it while it is queued or running (NgcFileServes): it was one per file, and a request that
     * came meanwhile, from any member, was dropped. Such a request is served while the file's own send runs too, with
     * the chunks that send passed (NgcFileServes.passedByOwnSend).
     */
    private static void enqueueChunkedSend(final GroupMessage g, final long targetPeerId, final boolean[] wanted)
    {
        if (g == null || g.group_identifier == null || g.msg_id_hash == null)
        {
            return;
        }
        // KHANDAQ (audit2 #5): single gate in front of BEGIN + every chunk worker. The cancel is
        // persisted now, so this also holds for the first send attempt after an app restart.
        if (HelperGroup.is_ngc_send_cancelled(g.group_identifier, g.msg_id_hash))
        {
            HelperGeneric.logI(TAG, "send:skip cancelled msg=" + g.msg_id_hash.substring(0, 8));
            return;
        }
        final String key = beginResendKey(g.group_identifier, g.msg_id_hash);
        final boolean isUserSend = targetPeerId < 0L;
        // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a send to one member goes to the member that asked, by the
        // key its peer id named as it asked (sameMember, before each packet); without one, nothing goes.
        final String memberKey = isUserSend ? null
                : peerPubkeyOf(tox_group_by_groupid__wrapper(g.group_identifier), targetPeerId);
        if (!isUserSend && (memberKey == null))
        {
            HelperGeneric.logI(TAG, "send:skip no key of the member peer=" + targetPeerId + " msg="
                    + g.msg_id_hash.substring(0, 8));
            return;
        }
        final String serveKey = (!isUserSend && (wanted != null)) ? (key + ":" + targetPeerId) : null;
        final boolean queued;
        if (isUserSend)
        {
            queued = inflightOwnSends.add(key);
        }
        else if (serveKey != null)
        {
            // KHANDAQ (0.2.57): a member's request that comes while the file's own send runs is served, with the chunks
            // that send passed. It was dropped ("send:skip already in-flight"), as the own send goes to every member;
            // but the own send counts a chunk as sent once any member took it, and does not come back for a member that
            // toxcore refused it to (its send array full). In cross-platform QA an iPhone asked 24 times during the
            // 96 s own send of a 6 MiB file at the relay pace, all its requests for the file, and gave the file up.
            // The chunks the own send has not passed yet are left to it; a member that misses one of them asks for it
            // again.
            final int ownSendAt = inflightOwnSends.contains(key) ? ownSendPassed(g) : -1;
            final boolean[] asked = (ownSendAt < 0) ? wanted : NgcFileServes.passedByOwnSend(wanted, ownSendAt);
            if (asked == null)
            {
                HelperGeneric.logI(TAG, "send:selective left to the own send at chunk " + ownSendAt + " peer="
                        + targetPeerId + " msg=" + g.msg_id_hash.substring(0, 8));
                return;
            }
            queued = SERVES.ask(serveKey, asked);
            if (!queued)
            {
                HelperGeneric.logI(TAG, "send:selective merged peer=" + targetPeerId + " msg="
                        + g.msg_id_hash.substring(0, 8));
                return;
            }
            if (ownSendAt >= 0)
            {
                HelperGeneric.logI(TAG, "send:selective while the own send is at chunk " + ownSendAt + " peer="
                        + targetPeerId + " msg=" + g.msg_id_hash.substring(0, 8));
            }
        }
        else if (inflightOwnSends.contains(key))
        {
            // KHANDAQ (0.2.56): a resend of the whole file for one member's request does not run while the file's own
            // send goes to every member, and must never take the place of that send: the file then stayed unsent with
            // nothing to send it.
            queued = false;
        }
        else
        {
            queued = inflightServes.add(key);
        }
        if (!queued)
        {
            HelperGeneric.logI(TAG, "send:skip already in-flight msg=" + g.msg_id_hash.substring(0, 8));
            return;
        }
        if (isUserSend)
        {
            WAITS.remove(g.group_identifier, g.msg_id_hash);
        }
        final ExecutorService exec = isUserSend ? SEND_EXECUTOR : RESEND_EXECUTOR;
        if (isUserSend)
        {
            activeUserSends.incrementAndGet();
        }
        try
        {
            exec.execute(() ->
            {
                try
                {
                    if (serveKey != null)
                    {
                        sendGroupFileSelectiveOnWorker(g, targetPeerId, memberKey, serveKey);
                    }
                    else
                    {
                        sendGroupFileChunkedOnWorker(g, targetPeerId, memberKey);
                    }
                }
                finally
                {
                    endInflightSend(isUserSend, key, serveKey);
                    if (isUserSend)
                    {
                        activeUserSends.decrementAndGet();
                    }
                }
            });
        }
        catch (RuntimeException e)
        {
            endInflightSend(isUserSend, key, serveKey);
            if (isUserSend)
            {
                activeUserSends.decrementAndGet();
                waitForMember(g, "send not queued: " + e.getMessage());
            }
        }
    }

    /** The send of enqueueChunkedSend is over (or was not queued): its file, or file and member, may send again. */
    private static void endInflightSend(final boolean isUserSend, final String key, final String serveKey)
    {
        if (isUserSend)
        {
            inflightOwnSends.remove(key);
        }
        else if (serveKey != null)
        {
            SERVES.end(serveKey);
        }
        else
        {
            inflightServes.remove(key);
        }
    }

    /**
     * KHANDAQ (0.2.57): how many chunks of our file its own send, queued or running, has passed: those below the one
     * after the last it sent (HelperGroup.record_ngc_outgoing_chunk_sent, its resume point); 0 before its first. They
     * went to the members that took them (enqueueChunkedSend).
     */
    private static int ownSendPassed(final GroupMessage g)
    {
        return HelperGroup.ngc_outgoing_last_chunk_index(g.group_identifier, g.msg_id_hash) + 1;
    }

    static void sendGroupFileSmall(final GroupMessage g)
    {
        if (g == null || g.group_identifier == null || g.msg_id_hash == null)
        {
            return;
        }
        final String key = beginResendKey(g.group_identifier, g.msg_id_hash);
        if (!inflightOwnSends.add(key))
        {
            HelperGeneric.logI(TAG, "send:skip already in-flight msg=" + g.msg_id_hash.substring(0, 8));
            return;
        }
        WAITS.remove(g.group_identifier, g.msg_id_hash);
        try
        {
            SMALL_SEND_EXECUTOR.execute(() ->
            {
                try
                {
                    // KHANDAQ (audit2 #5): small files never pass through the chunk sender, so the
                    // cancellation gate has to sit here — checked at emit time, not at enqueue time.
                    if (HelperGroup.is_ngc_send_cancelled(g.group_identifier, g.msg_id_hash))
                    {
                        return;
                    }
                    // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): while the rule holds for
                    // it, asked as it goes, the file goes as a file in chunks does, its BEGIN and its one chunk to each
                    // member the rule admits, on this thread; else its one packet to the group, as before.
                    if (GroupFileHolderServe.ownSend(g).holds(tox_group_by_groupid__wrapper(g.group_identifier)))
                    {
                        sendGroupFileChunkedOnWorker(g, -1L, null);
                    }
                    else
                    {
                        HelperGroup.send_group_image(g);
                    }
                }
                finally
                {
                    inflightOwnSends.remove(key);
                }
            });
        }
        catch (RuntimeException e)
        {
            inflightOwnSends.remove(key);
            waitForMember(g, "send not queued: " + e.getMessage());
        }
    }

    /**
     * KHANDAQ (0.2.56): the send of a file of more than one packet: its BEGIN, then its chunks, each to every member
     * at the pace (NgcUploadPace).
     *
     * <p>The file's own send ({@code targetPeerId < 0}) says how the file stands: it goes, it waits for a member to
     * send it to (WAITS), it went, or it failed for a reason of this device (no file, too large, no such group).
     * Before, a group with nobody else online was waited for 45 s, the BEGIN 20 s more, and the file said not sent;
     * and a resend pushed its chunks back to back until toxcore refused them, then said not sent again after 20 s.
     *
     * <p>A resend for one member's request ({@code targetPeerId >= 0}) serves that member and leaves the file's state
     * alone: it reported progress and "failed" for a file that had gone, and its chunks moved the resume point of the
     * file's own send. KHANDAQ (MED-16): it goes by {@code memberKey}, the key that peer id named as the member asked.
     */
    private static void sendGroupFileChunkedOnWorker(final GroupMessage g, final long targetPeerId,
                                                     final String memberKey)
    {
        final boolean ownSend = targetPeerId < 0L;
        try
        {
            TrifaToxService.wakeup_tox_thread();

            final OutgoingFileSource src = openOutgoingFileSource(g);
            if (src == null || src.size < 1L)
            {
                HelperGeneric.logI(TAG, "send:missing file " + g.filename_fullpath);
                failOwnSend(g, ownSend);
                return;
            }
            try (InputStream in = src.stream)
            {
                sendChunkedFrom(g, targetPeerId, memberKey, ownSend, in, src.size);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "send:EE:" + e.getMessage());
            if (g != null)
            {
                failOwnSend(g, ownSend);
            }
        }
    }

    private static void sendChunkedFrom(final GroupMessage g, final long targetPeerId, final String memberKey,
                                        final boolean ownSend, final InputStream in, final long fileSize)
            throws IOException
    {
        final byte version = sendVersionOf(fileSize, LargeFileRules.GROUP_V2_SEND);
        if (version == 0)
        {
            HelperGeneric.logI(TAG, "send:file too large " + fileSize);
            failOwnSend(g, ownSend);
            return;
        }

        final long groupNum = tox_group_by_groupid__wrapper(g.group_identifier);
        if (groupNum < 0)
        {
            failOwnSend(g, ownSend);
            return;
        }

        FileTransferDebug.logGroupConnection(groupNum);

        if (ownSend)
        {
            // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, 30.12.2026): what the rule decides
            // for the file as this attempt begins, kept in this run for its caption, also when the file then waits for
            // a member it goes to (OutgoingAttachmentQueue.keepRule7Decision).
            OutgoingAttachmentQueue.keepRule7Decision(g.group_identifier, g.msg_id_hash,
                                                      GroupFileHolderServe.ownSend(g).holds(groupNum));
        }

        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): the own send goes to the members
        // online rule 7 lets the file go to, at its start and before each packet; a resend to the member that asked,
        // while rule 7 lets the file go to that member, asked before each packet too.
        final PeerSendTargets sendTargets = ownSend
                ? new PeerSendTargets(groupNum, GroupFileHolderServe.ownSend(g))
                : new PeerSendTargets(targetPeerId, memberKey, GroupFileHolderServe.toMember(g));
        if (!sendTargets.hasPrivatePeer())
        {
            // KHANDAQ (0.2.56): nobody else in the group, or nobody online: the file waits for a member.
            endUnsent(g, ownSend, SEND_NO_MEMBER, "send");
            return;
        }
        HelperGeneric.logI(TAG, "send:unicast " + sendTargets.describe() + (ownSend ? "" : " (request)"));
        for (final long peerId : sendTargets.peerIds)
        {
            // KHANDAQ (#126): best-effort 2s nudge only — the real reachability test is the
            // private-send return code; don't burn 15s/peer on a NONE status.
            waitForPeerOnline(groupNum, peerId, 2000L);
        }

        if (ownSend)
        {
            record_ngc_transfer_started(g.group_identifier, g.msg_id_hash);
            notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, 0L, fileSize);
        }

        byte[] msgId;
        try
        {
            msgId = hex_to_bytes(g.msg_id_hash);
        }
        catch (Exception e)
        {
            msgId = new byte[32];
        }
        if (msgId.length != 32)
        {
            final byte[] fixed = new byte[32];
            System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
            msgId = fixed;
        }

        final int totalChunks = (int) LargeFileRules.chunks(fileSize);
        if (ownSend)
        {
            restoreResumePoint(g.group_identifier, g.msg_id_hash, totalChunks);
        }
        final int lastSentChunk = ownSend
                ? HelperGroup.ngc_outgoing_last_chunk_index(g.group_identifier, g.msg_id_hash) : -1;
        final int startChunk = lastSentChunk + 1;
        if (startChunk >= totalChunks)
        {
            notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, fileSize, fileSize);
            HelperGroup.clear_ngc_outgoing_send_resume_state(g.group_identifier, g.msg_id_hash);
            outgoingSent(g);
            HelperGeneric.logI(TAG, "send:already complete chunks=" + totalChunks);
            return;
        }

        // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): while rule 7 decides for our file
        // of v2 as this attempt begins, its notice goes to each member alone right after each BEGIN that goes to it,
        // and nothing to the group (personalNotice). Else, KHANDAQ (task 14), the notice for old members goes to the
        // group once, right after the BEGIN of the first attempt that sends it so, not again with a Send again.
        final String personal = personalNotice(g, version, groupNum, fileSize);
        final String notice = (personal != null) ? personal
                              : (ownSend && (version == VERSION_V2) && !LargeFileOffer.noticeSent(g))
                                ? LargeFileOffer.noticeText(MainActivity.context_s, g, fileSize) : null;
        final boolean toGroup = (notice != null) && (personal == null);
        final byte[] beginPacket = beginPacketFor(g, msgId, fileSize, totalChunks, version, notice, toGroup);
        if (beginPacket == null)
        {
            HelperGeneric.logI(TAG, "send:no offer msg=" + g.msg_id_hash.substring(0, 8));
            failOwnSend(g, ownSend);
            return;
        }
        // KHANDAQ (0.2.56): the BEGIN goes first, on a resume too: a member that came since has nothing of the file,
        // and one that has a part of it keeps that part (a BEGIN of the same file never wipes an assembly). Without it
        // a resumed send's chunks reached nobody who could keep them.
        final PacedSend send = new PacedSend(groupNum, sendTargets, g, beginPacket, personal);
        final int beginRes = send.begin();
        if (beginRes != SEND_OK)
        {
            endUnsent(g, ownSend, beginRes, "BEGIN");
            return;
        }
        if (toGroup)
        {
            // Right after its BEGIN, on the same connections: a member gets the BEGIN first (section 3, order).
            LargeFileOffer.sendNotice(groupNum, g.group_identifier, notice);
        }
        if (ownSend)
        {
            // KHANDAQ (#44): the members draw the file's row from this BEGIN: a caption that waits for the file goes
            // now, before its chunks, and comes to each of them right after the row.
            OutgoingAttachmentQueue.groupFileOffered(g.group_identifier, g.msg_id_hash);
        }
        if (ownSend && (startChunk == 0))
        {
            // KHANDAQ (0.2.69, group message wakes): the file's first offer went: the members away who are our
            // contacts wake. A resume offered the file before (its resume point says so, across restarts too), and a
            // member's request is no offer of ours.
            PushPreviewSender.wakeForGroupFile(g, groupNum);
        }

        if (startChunk > 0)
        {
            HelperGeneric.logI(TAG, "send:resume from chunk " + startChunk + " last=" + lastSentChunk);
            notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash,
                                                  Math.min(fileSize, (long) startChunk * CHUNK_PAYLOAD_MAX), fileSize);
        }

        final byte[] readBuf = new byte[CHUNK_PAYLOAD_MAX];
        if (startChunk > 0)
        {
            skipFully(in, (long) startChunk * CHUNK_PAYLOAD_MAX, readBuf);
        }

        for (int idx = startChunk; idx < totalChunks; idx++)
        {
            final int toRead = (int) Math.min(CHUNK_PAYLOAD_MAX, fileSize - (long) idx * CHUNK_PAYLOAD_MAX);
            try
            {
                readFully(in, readBuf, toRead);
            }
            catch (IOException e)
            {
                HelperGeneric.logI(TAG, "send:unexpected EOF at chunk " + idx);
                failOwnSend(g, ownSend);
                return;
            }

            final int res = send.chunk(buildChunkPacket(msgId, idx, readBuf, toRead, version));
            if (res != SEND_OK)
            {
                endUnsent(g, ownSend, res, "chunk " + idx);
                return;
            }

            if (ownSend)
            {
                // KHANDAQ (0.2.57): also where the own send stands for the members' requests meanwhile (ownSendPassed).
                HelperGroup.record_ngc_outgoing_chunk_sent(g.group_identifier, g.msg_id_hash, idx);
                keepResumePoint(g.group_identifier, g.msg_id_hash, idx);
                final long bytesDone = Math.min(fileSize, (long) (idx + 1) * CHUNK_PAYLOAD_MAX);
                notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, bytesDone, fileSize);
            }
            TrifaToxService.wakeup_tox_thread();
        }

        if (ownSend)
        {
            notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, fileSize, fileSize);
            HelperGroup.clear_ngc_outgoing_send_resume_state(g.group_identifier, g.msg_id_hash);
            outgoingSent(g);
        }
        HelperGeneric.logI(TAG, "send:done chunks=" + totalChunks + " bytes=" + fileSize
                + (ownSend ? "" : " (request of peer " + targetPeerId + ")"));
    }

    /**
     * A packet did not go: an own send waits for a member when nobody took it, and ends as one that went whole once
     * every member it was to go to stopped the file (MED-16); a stop (cancel) changes nothing.
     */
    private static void endUnsent(final GroupMessage g, final boolean ownSend, final int res, final String what)
    {
        if (res == SEND_NO_MEMBER)
        {
            HelperGeneric.logI(TAG, "send:" + what + " went to nobody msg=" + g.msg_id_hash.substring(0, 8)
                    + (ownSend ? "" : " (request)"));
            if (ownSend)
            {
                waitForMember(g, "no member took the " + what);
            }
        }
        else if (res == SEND_ALL_STOPPED)
        {
            stoppedByAll(g, ownSend, what);
        }
        else
        {
            HelperGeneric.logI(TAG, "send:stopped at " + what + " msg=" + g.msg_id_hash.substring(0, 8));
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): every member a send went to stopped the file (STOP). A send to
     * one member ends there; the own send ends as one that went whole, and its file is said sent: a member that wants
     * it later asks for it.
     */
    private static void stoppedByAll(final GroupMessage g, final boolean ownSend, final String what)
    {
        HelperGeneric.logI(TAG, "send:" + what + " not sent, every member it went to stopped it msg="
                + g.msg_id_hash.substring(0, 8) + (ownSend ? "" : " (request)"));
        if (ownSend)
        {
            notify_group_file_send_progress_bytes(g.group_identifier, g.msg_id_hash, g.filesize, g.filesize);
            HelperGroup.clear_ngc_outgoing_send_resume_state(g.group_identifier, g.msg_id_hash);
            outgoingSent(g);
        }
    }

    /** An own send failed for a reason of this device: the file is said not sent, and its "Send again" tries it. */
    private static void failOwnSend(final GroupMessage g, final boolean ownSend)
    {
        if (ownSend && g != null)
        {
            mark_ngc_file_transfer_failed(g.group_identifier, g.msg_id_hash);
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5, docs/LARGE-FILES.md section 2): whether a
     * BEGIN takes the row it names (GroupFileRecordClient.beginTakes): a row of the history of a file in chunks only
     * when it asked here, by itself or on a tap, before a restart too, whatever the count, as on iOS; one that never
     * asked, not even under the count. Any other row, and a file with no row yet (null), as before.
     */
    static boolean beginTakes(final GroupMessage dbMessage)
    {
        return GroupFileRecordClient.beginTakes(dbMessage);
    }

    static void handleIncomingBegin(final long groupNumber, final long peerId, final byte[] data, final int length)
    {
        if (length < FILE_BEGIN_HEADER || data[7] != PKT_FILE_BEGIN)
        {
            return;
        }
        // KHANDAQ (task 14): the v2 offer of a file over 200 MiB, or nothing.
        final LargeFileRules.BeginV2 v2;
        if (data[6] == VERSION_V2)
        {
            v2 = LargeFileRules.parseBeginV2(Arrays.copyOf(data, Math.min(length, data.length)));
            if (v2 == null || versionOf(v2.sizeBytes) != VERSION_V2)
            {
                HelperGeneric.logI(TAG, "handleBegin:reject v2 len=" + length);
                return;
            }
        }
        else if (data[6] == VERSION_V1)
        {
            v2 = null;
        }
        else
        {
            return;
        }

        if (isSelfGroupPeer(groupNumber, peerId))
        {
            return;
        }

        try
        {
            final byte[] msgId = Arrays.copyOfRange(data, 8, 40);
            final long sentMs = LargeFileRules.createdSentMs(data, length);
            final String assemblyKey = assemblyKey(groupNumber, msgId);
            final String displayFilename = resolveDisplayFilename(data, 44, 255);
            final long totalSize = readU64Be(data, 299);
            final int chunkPayload = readU32Be(data, 307);
            final int totalChunks = readU32Be(data, 311);
            // The v2 layout keeps these fields where v1 has them; a v1 BEGIN is no larger than 200 MiB. KHANDAQ
            // (audit A): the declared count must be exactly the one the (already size-capped) file implies AND no
            // larger than a real file can need — otherwise a single BEGIN with chunkPayload=1 sizes received[] from
            // an attacker-chosen 32-bit count and OOM-kills the app. See MAX_LEGIT_CHUNKS.
            if (!isValidBeginScalars(v2 != null, totalSize, chunkPayload, totalChunks))
            {
                HelperGeneric.logI(TAG, "handleBegin:reject totalSize=" + totalSize + " chunks=" + totalChunks
                        + " payload=" + chunkPayload + " v2=" + (v2 != null));
                return;
            }

            final String groupIdRaw = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            if (groupIdRaw == null)
            {
                return;
            }
            final String groupId = groupIdRaw.toLowerCase(Locale.ROOT);
            final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
            final String beginFromPubkey = peerPubkeyOf(groupNumber, peerId);
            // KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): what a BEGIN of v1 says of its photo or video
            // before the bytes, for its entry; a tail that does not hold says nothing.
            if (v2 == null)
            {
                BeginTail.keep(msgIdHex, BeginTail.of(data, Math.min(length, data.length)));
                // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 3): its author's signature
                // (02 52) follows it from the same peer, also when the file is here already.
                GroupFileSignature.onOffer(groupId, beginFromPubkey,
                                           GroupFileSignature.ofBegin(data, Math.min(length, data.length)),
                                           System.currentTimeMillis());
            }

            if (isReceiveAlreadyComplete(groupId, msgIdHex))
            {
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a file that came whole takes the caption in the
                // fields of its BEGIN when its author proves it, unless the group's moderation keeps the BEGIN out.
                if (GroupModeration.admitsLive(groupId, beginFromPubkey, GroupModerationRules.WHAT_FILE, msgIdHex))
                {
                    GroupFileRecordClient.captionOfItsBegin(groupId, msgIdHex, beginFromPubkey,
                                                            BeginFields.ofBegin(data, Math.min(length, data.length)));
                }
                return;
            }

            if (v2 != null)
            {
                // KHANDAQ (task 14): the text this BEGIN names is the notice for old members: hidden here, whatever
                // becomes of the file (LargeFileNotices); and the hash of the file is kept for its check when whole.
                LargeFileNotices.SHARED.beginCame(groupId, beginFromPubkey, v2.noticeHash, System.currentTimeMillis());
                if (GroupFileHashes.get(GroupFileHashes.G_OPTS, groupId, msgIdHex) == null)
                {
                    GroupFileHashes.put(GroupFileHashes.G_OPTS, groupId, msgIdHex,
                                        new GroupFileHashes.Pair(v2.fileSha256, v2.noticeHash));
                }
            }

            // KHANDAQ (tester 21.11, 8256/8261): a file deleted here gets no row and no transfer when it comes again.
            if (HelperMessageDelete.isDeletedGroupFile(groupId, beginFromPubkey, msgIdHex))
            {
                HelperGeneric.logI(TAG, "handleBegin:deleted here msg=" + msgIdHex.substring(0, 8));
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): and its sender hears it stopped here.
                answerStopped(groupNumber, groupId, msgIdHex, data[6], beginFromPubkey);
                return;
            }
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor one that an entry of the group's
            // moderation keeps out, by the member that sends it: no row and no transfer.
            if (!GroupModeration.admitsLive(groupId, beginFromPubkey, GroupModerationRules.WHAT_FILE, msgIdHex))
            {
                return;
            }

            final IncomingAssembly existingAsm = assemblies.get(assemblyKey);
            boolean replaceExisting = false;
            if (existingAsm != null)
            {
                // KHANDAQ (audit #5): msg_id_hash is public inside the group, so any member can forge a
                // BEGIN for someone else's transfer. While chunks are actually flowing, only the declared
                // sender may touch the assembly — a foreign BEGIN with a different size wiped the victim's
                // progress. Once the flow has stalled we do NOT refuse: a peer that grabs the msg_id and
                // then goes quiet must never be able to lock the genuine sender out of it for good.
                if (!isBoundSender(existingAsm, beginFromPubkey, peerId))
                {
                    if (isReceivingActively(existingAsm))
                    {
                        HelperGeneric.logI(TAG, "handleBegin:drop foreign peer=" + peerId + " msg="
                                + msgIdHex.substring(0, 8));
                        return;
                    }
                    HelperGeneric.logI(TAG, "handleBegin:rebind stalled assembly to peer=" + peerId + " msg="
                            + msgIdHex.substring(0, 8) + " progress=" + existingAsm.receivedCount + "/"
                            + existingAsm.totalChunks);
                    // Deferred: the checks below can still reject this BEGIN (see replaceExisting), and
                    // isBoundSender does not bind — nothing here touches existingAsm until they all pass.
                    replaceExisting = true;
                }
                else if (existingAsm.totalSize == totalSize && existingAsm.totalChunks == totalChunks)
                {
                    // Same file already being assembled — NEVER wipe progress on a duplicate BEGIN
                    // (resend requests make the sender re-emit BEGIN; resetting here lost all prior chunks).
                    HelperGeneric.logI(TAG, "handleBegin:dup-skip msg=" + msgIdHex.substring(0, 8)
                            + " progress=" + existingAsm.receivedCount + "/" + existingAsm.totalChunks);
                    // KHANDAQ (0.2.56): its sender is there: the file is not silent (NgcFileNackBudget). Its requests
                    // stay counted, as an answer to each of them starts with this BEGIN.
                    NACKS.heard(receiveDoneKey(groupId, msgIdHex));
                    // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): its author answering
                    // the request of a row of the history nobody's names that row.
                    GroupFileRecordClient.namedWhileItComes(groupId, msgIdHex, beginFromPubkey, displayFilename,
                                                            totalSize);
                    flushOrphanChunks(groupNumber, assemblyKey);
                    return;
                }
                else
                {
                    // Different size/chunks for the same msgId, from the sender this assembly belongs to —
                    // genuinely stale, replace it right away (as before).
                    assemblies.remove(assemblyKey);
                    dropOrphanList(assemblyKey);
                }
            }

            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of the BEGIN, written once
            // with the member's row of its file, whichever way that row comes, from the member it came from: none for
            // a member whose key toxcore does not give.
            final BeginFields.Caption caption = BeginFields.ofBegin(data, Math.min(length, data.length));
            final GroupMessage dbMessage = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHex);
            if (dbMessage != null)
            {
                if (dbMessage.direction == 1)
                {
                    return;
                }
                if (isGroupMessageMediaReady(dbMessage, null))
                {
                    // KHANDAQ (GRP-37, section 11.4): its bytes here, the BEGIN names no row and opens no transfer;
                    // the row takes the caption in its fields when its author proves it.
                    GroupFileRecordClient.captionOfItsBegin(groupId, msgIdHex, beginFromPubkey, caption);
                    return;
                }
                // KHANDAQ (audit #5): the row already names who sent this file, and only that peer ever
                // serves it (handleIncomingFileRequest answers just for its own messages). A BEGIN from
                // anyone else would fill the file with content of their choosing while the row keeps the
                // original sender's name. "-1" on either side is "unknown", not an identity to match.
                // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 7): but a member asked for a row
                // of the history that keeps its author's signature, which its record said it holds, under the name,
                // the size and the tail signed (GroupFileSources.takesBegin); its bytes are checked against the signed
                // hash.
                if (isRealPubkey(dbMessage.tox_group_peer_pubkey) && isRealPubkey(beginFromPubkey)
                        && !dbMessage.tox_group_peer_pubkey.equalsIgnoreCase(beginFromPubkey)
                        && !GroupFileSources.takesBegin(dbMessage, beginFromPubkey, data,
                                                        Math.min(length, data.length)))
                {
                    HelperGeneric.logI(TAG, "handleBegin:drop foreign-origin peer=" + peerId + " msg="
                            + msgIdHex.substring(0, 8));
                    return;
                }
                // KHANDAQ (task 41, section 12 rule 6): all the bytes of such a row come from the source asked.
                if (GroupFileSources.notAsked(dbMessage, beginFromPubkey))
                {
                    HelperGeneric.logI(TAG, "handleBegin:drop not the source asked peer=" + peerId + " msg="
                            + msgIdHex.substring(0, 8));
                    return;
                }
                // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): its author's own BEGIN names
                // the row of the history nobody's, under the name and the size it says, whether its bytes come now or
                // on a tap; a file taken now goes on at the place of that name.
                GroupFileRecordClient.namedByItsBegin(dbMessage, beginFromPubkey, displayFilename, totalSize);
                // KHANDAQ (GRP-37, section 11.4): and the row takes the caption in its fields when it has none, or in
                // place of one nothing proved when its author proves it.
                GroupBeginCaption.fromBegin(dbMessage, dbMessage.id, caption, beginFromPubkey);
            }

            // KHANDAQ (#120): the sender broadcasts (pushes) file chunks to all online peers. When the
            // attachment-download policy forbids auto-download (and the user has not tapped to fetch this
            // file), record a not-downloaded message so it shows with a download affordance, but do NOT
            // create an assembly — the pushed chunks then have no target and are dropped. A later manual
            // tap sets the bypass marker and re-requests the file (sender re-emits BEGIN), which downloads.
            // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a file over 200 MiB is never taken without a tap; a
            // voice note up to 4 MiB comes under every mode (the rule by its name and its size).
            // KHANDAQ (parity GRP-09): a member hidden here sends nothing that comes by itself.
            if (!HelperGroup.ngc_incoming_download_allowed(groupId, msgIdHex, displayFilename, totalSize,
                                                           beginFromPubkey)
                || ((v2 != null) && !wantedV2(groupId, msgIdHex)))
            {
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a file cancelled or declined here: its sender, which
                // sends it again (once back, or after a restart), hears it stopped here. So does the member that sends
                // a file of more than one chunk that waits for a tap, its row here or not, so that its chunks stop
                // coming: the file is not stopped here, and the REQUEST of a tap takes the STOP back. A member hidden
                // here hears nothing: a STOP of each of its files, when other members hear none, would tell it.
                if (HelperGroup.is_ngc_incoming_stopped(groupId, msgIdHex)
                    || ((totalChunks > 1) && !GroupHiddenMembers.isHidden(groupId, beginFromPubkey)))
                {
                    answerStopped(groupNumber, groupId, msgIdHex, data[6], beginFromPubkey);
                }
                if (dbMessage == null)
                {
                    final IncomingAssembly meta = new IncomingAssembly();
                    meta.displayFilename = displayFilename;
                    meta.filename = get_incoming_filetransfer_local_filename(displayFilename, groupId);
                    meta.totalSize = totalSize;
                    meta.totalChunks = totalChunks;
                    meta.chunkPayload = chunkPayload;
                    meta.outPath = VFS_PREFIX + VFS_FILE_DIR + "/" + groupId + "/" + meta.filename;
                    meta.msgId = msgId;
                    meta.groupId = groupId;
                    meta.groupNumber = groupNumber;
                    meta.peerId = peerId;
                    meta.senderPubkey = beginFromPubkey;
                    meta.sentMs = sentMs;
                    meta.caption = caption;
                    meta.captionFrom = beginFromPubkey;
                    HelperGroup.handle_incoming_group_file_begin(groupNumber, peerId, groupId, msgId, meta);
                    // handle_incoming_group_file_begin seeds progress=0 ("0% downloading"); undo it so the
                    // row renders as not-downloaded (snapshot pct<0 → FAILED → download affordance).
                    HelperGroup.clear_ngc_file_transfer_progress(groupId, msgIdHex);
                }
                return;
            }
            // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a row of the history takes a BEGIN
            // only when it asked here, whatever the count, as on iOS; refused, it costs a stalled transfer nothing.
            if (!beginTakes(dbMessage))
            {
                return;
            }
            // KHANDAQ (PARITY MED-18): nor a file the person stopped since the downloads setting read it above: no
            // assembly of it opens.
            if (HelperGroup.is_ngc_incoming_stopped(groupId, msgIdHex))
            {
                return;
            }

            if (replaceExisting)
            {
                // Drop the old assembly only HERE: every check above can still reject this BEGIN, and a
                // rejected BEGIN must not cost the running transfer its state.
                // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): with the bytes another source
                // of a row of the history sent: all of a file's bytes come from one.
                if (GroupFileSources.otherBytes(dbMessage, beginFromPubkey))
                {
                    restartAssembly(existingAsm);
                    GroupFileSources.bytesDropped(dbMessage);
                }
                assemblies.remove(assemblyKey);
                dropOrphanList(assemblyKey);
            }

            final IncomingAssembly asm = createAssembly(groupNumber, peerId, groupId, msgId, msgIdHex,
                    displayFilename, totalSize, chunkPayload, totalChunks, dbMessage);
            if (asm == null)
            {
                return;
            }
            asm.sentMs = sentMs;
            asm.caption = caption;
            asm.captionFrom = beginFromPubkey;

            putAssembly(assemblyKey, asm);
            // KHANDAQ (task 41, section 12 rule 6): whose the bytes of a row of the history are, for its hash.
            GroupFileSources.bytesCome(dbMessage, beginFromPubkey, asm.receivedCount > 0);
            // KHANDAQ (PARITY MED-18): a stop that came while it opened found no assembly to take: what it opened goes.
            if (stoppedMeanwhile(groupId, msgIdHex, asm.outPath))
            {
                return;
            }

            HelperGeneric.logI(TAG, "handleBegin:recv gn=" + groupNumber + " peer=" + peerId + " msg="
                    + msgIdHex.substring(0, 8) + " size=" + totalSize + " chunks=" + totalChunks);

            record_ngc_transfer_started(groupId, msgIdHex);
            notify_group_file_recv_progress_bytes(groupId, msgIdHex, 0L, totalSize);
            // KHANDAQ (0.2.56): the file starts here, with all its requests for missing chunks (NgcFileNackBudget).
            NACKS.restart(receiveDoneKey(groupId, msgIdHex));

            if (dbMessage == null)
            {
                HelperGroup.handle_incoming_group_file_begin(groupNumber, peerId, groupId, msgId, asm);
            }
            else
            {
                HelperGroup.update_incoming_group_file_metadata(dbMessage, asm);
            }

            HelperGroup.arm_ngc_incoming_file_timeout(groupId, msgIdHex);
            flushOrphanChunks(groupNumber, assemblyKey);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handleBegin:EE:" + e.getMessage());
        }
    }

    static void handleIncomingChunk(final long groupNumber, final long peerId, final byte[] data, final int length)
    {
        if (length < FILE_CHUNK_HEADER + 1 || data[7] != PKT_FILE_CHUNK)
        {
            return;
        }

        if (isSelfGroupPeer(groupNumber, peerId))
        {
            return;
        }

        try
        {
            final byte[] msgId = Arrays.copyOfRange(data, 8, 40);
            final int dbgIdx = readU32Be(data, 40);
            final long dbgTotal = recvChunkPktCount.incrementAndGet();
            if (dbgIdx < 5 || (dbgIdx & 63) == 0 || (dbgTotal & 127L) == 0)
            {
                HelperGeneric.logI(TAG, "handleChunk:rawpkt idx=" + dbgIdx + " len=" + length
                        + " totalRecvPkts=" + dbgTotal);
            }
            final String assemblyKey = assemblyKey(groupNumber, msgId);
            IncomingAssembly asm = assemblies.get(assemblyKey);
            if (asm == null)
            {
                final String groupIdRaw = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
                if (groupIdRaw != null)
                {
                    final String groupId = groupIdRaw.toLowerCase(Locale.ROOT);
                    final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
                    if (isReceiveAlreadyComplete(groupId, msgIdHex))
                    {
                        return;
                    }
                    // KHANDAQ (#120): drop pushed chunks for files the user has not opted to download
                    // (policy = Никогда / Wi-Fi-only off Wi-Fi). Do NOT restore an assembly from the DB
                    // record here, or the broadcast would silently resume the download.
                    // KHANDAQ (task 14, docs/LARGE-FILES.md section 2): before its file is known, by the mode alone:
                    // a voice note that the mode does not take comes with its BEGIN, which the retries ask for.
                    if (!HelperGroup.ngc_incoming_download_allowed(groupId, msgIdHex)
                        || ((data[6] == VERSION_V2) && !wantedV2(groupId, msgIdHex)))
                    {
                        return;
                    }
                    final GroupMessage dbMessage = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHex);
                    // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): a row that takes no more of its
                    // file's bytes opens nothing: what came of it before goes, once, as on Cancel, and its chunks are
                    // dropped from then on.
                    if (dbMessage != null && dbMessage.direction == 0 && !GroupModeration.takesBytesNow(dbMessage))
                    {
                        HelperGroup.stop_ngc_incoming_file(dbMessage);
                        return;
                    }
                    // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history
                    // that keeps its author's signature takes bytes from the source asked alone.
                    if (dbMessage != null && dbMessage.direction != 1 && !isGroupMessageMediaReady(dbMessage, null)
                        && GroupFileSources.chunksOpen(dbMessage, peerPubkeyOf(groupNumber, peerId)))
                    {
                        asm = restoreAssemblyFromMessage(groupNumber, groupId, msgId, dbMessage);
                        if (asm != null)
                        {
                            assemblies.put(assemblyKey, asm);
                            // KHANDAQ (PARITY MED-18): as a BEGIN's assembly (handleIncomingBegin).
                            if (stoppedMeanwhile(groupId, msgIdHex, asm.outPath))
                            {
                                return;
                            }
                            HelperGroup.arm_ngc_incoming_file_timeout(groupId, msgIdHex);
                        }
                    }
                }

                if (asm == null)
                {
                    queueOrphanChunk(assemblyKey, peerId, peerPubkeyOf(groupNumber, peerId), data, length);
                    return;
                }
            }

            // Resolve the delivering peer only once we know we keep the chunk — peer_ids get reassigned,
            // the pubkey is the stable identity. Doing it above would cost a JNI call plus a string per
            // broadcast chunk of a file this peer never downloads (manual / Wi-Fi-only policy).
            applyChunk(groupNumber, peerId, peerPubkeyOf(groupNumber, peerId), assemblyKey, asm, msgId,
                       data, length);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handleChunk:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ: a peer pubkey we may bind a transfer to. The JNI hands back the literal string "-1"
     * (== TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY) when the toxcore lookup fails, and system-message rows carry
     * that same "-1" — it means "no identity", never a peer that owns something.
     */
    private static boolean isRealPubkey(final String pubkey)
    {
        return (pubkey != null) && !pubkey.isEmpty() && !TRIFA_SYSTEM_MESSAGE_PEER_PUBKEY.equals(pubkey);
    }

    /** Peer pubkey for a group peer number, or {@code null} when it cannot be resolved. */
    private static String peerPubkeyOf(final long groupNumber, final long peerId)
    {
        if (peerId < 0)
        {
            return null;
        }
        try
        {
            final String pubkey = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            return isRealPubkey(pubkey) ? pubkey : null;
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): whether a peer id that named the key {@code keyAsked} as its
     * member asked names that member still, by the key it names now, {@code keyNow}; null, of either, is no member.
     */
    static boolean sameMember(final String keyAsked, final String keyNow)
    {
        return (keyAsked != null) && (keyNow != null) && keyAsked.equalsIgnoreCase(keyNow);
    }

    /** Chunks are still landing for this assembly — same "healthy transfer" window the NACK timer uses. */
    private static boolean isReceivingActively(final IncomingAssembly asm)
    {
        return (asm.receivedCount > 0)
                && ((System.currentTimeMillis() - asm.lastChunkTs) < INCOMING_PROGRESS_STALL_MS);
    }

    /**
     * KHANDAQ (audit #5): the peer this assembly was declared for — the BEGIN sender, or the peer the
     * stored row names when we resumed from the DB. The msg_id travels in every group message, so without
     * this any member could push chunks into another member's transfer and corrupt the file they receive.
     * PURE predicate — it must stay free of side effects: handleIncomingBegin calls it before checks that
     * can still reject the BEGIN, and a rejected BEGIN must never re-bind the assembly to its sender.
     * Binding happens where a packet is accepted (createAssembly / applyChunk's adopt block).
     * NOTE: callers must never turn a "false" here into a permanent refusal — see their comments.
     */
    private static boolean isBoundSender(final IncomingAssembly asm, final String fromPubkey, final long fromPeerId)
    {
        if (isRealPubkey(asm.senderPubkey) && isRealPubkey(fromPubkey))
        {
            return asm.senderPubkey.equalsIgnoreCase(fromPubkey);
        }
        // No identity to compare (lookup failed for one side, or nothing was ever bound) — fall back to the
        // peer number seen at BEGIN, which is all we have.
        return asm.peerId < 0 || asm.peerId == fromPeerId;
    }

    private static void applyChunk(final long groupNumber, final long peerId, final String fromPubkey,
                                   final String assemblyKey, IncomingAssembly asm, final byte[] msgId,
                                   final byte[] data, final int length)
    {
        // KHANDAQ (audit #5): drop packets from anyone but the peer this transfer belongs to — ONLY the
        // foreign packet, the real transfer keeps running (no failure marking, no timeout reset), so an
        // injector cannot kill the download either.
        boolean adoptSender = false;
        if (!isBoundSender(asm, fromPubkey, peerId))
        {
            // Idle time is NOT a reason to open a bound assembly: a pause of INCOMING_PROGRESS_STALL_MS is
            // routine on mobile (and a DB-restored assembly starts at lastChunkTs = 0, i.e. always looks
            // stalled), so any member could otherwise append bytes to someone else's download — permanently,
            // since received[idx] then blocks the honest resend of that index. The genuine sender is not
            // locked out: a full resend always leads with a BEGIN, which re-binds a stalled assembly in
            // handleIncomingBegin (itself guarded by the DB-row origin check).
            if (isReceivingActively(asm) || isRealPubkey(asm.senderPubkey))
            {
                final long n = rejectedForeignChunkCount.incrementAndGet();
                if ((n & 63L) == 1L)
                {
                    HelperGeneric.logI(TAG, "handleChunk:drop foreign peer=" + peerId + " dropped=" + n);
                }
                return;
            }
            // No identity was ever established here (pubkey lookup failed at BEGIN and the stored row names
            // nobody) — bind to the peer that actually delivers, once the packet proves itself valid below.
            adoptSender = true;
        }
        else if (!isRealPubkey(asm.senderPubkey) && isRealPubkey(fromPubkey))
        {
            // Same assembly without an identity, but from the peer number we already had: record its pubkey
            // now that it resolves, so later peer_id reassignment cannot re-attribute the transfer.
            adoptSender = true;
        }

        // KHANDAQ (task 14): a chunk carries the version of its file (versionOf); another is not of this file.
        if (data[6] != versionOf(asm.totalSize))
        {
            HelperGeneric.logI(TAG, "handleChunk:reject version " + data[6] + " size=" + asm.totalSize);
            return;
        }
        final int chunkIndex = readU32Be(data, 40);
        final int chunkSize = readU32Be(data, 44);
        // KHANDAQ (internal audit L-1): chunkSize was bounded only by the packet length, so a chunk
        // could carry more than the BEGIN declared as the payload size and write past the declared
        // end of the file — the stored file then disagreed with its own metadata. iOS and desktop
        // have had both bounds for a while; this brings Android in line. An honest sender always
        // sends chunkSize <= chunkPayload and a short final chunk, so nothing legitimate is rejected.
        if (!isValidFileChunkHeader(chunkIndex, chunkSize, length, asm.totalChunks, asm.chunkPayload,
                                    asm.totalSize))
        {
            HelperGeneric.logI(TAG, "handleChunk:reject idx=" + chunkIndex + " size=" + chunkSize
                    + " len=" + length + " total=" + asm.totalChunks);
            return;
        }

        if (adoptSender)
        {
            if (isRealPubkey(fromPubkey))
            {
                asm.senderPubkey = fromPubkey;
            }
            asm.peerId = peerId;
            HelperGeneric.logI(TAG, "handleChunk:bind unowned assembly to peer=" + peerId);
        }

        if (asm.received[chunkIndex])
        {
            // KHANDAQ (0.2.56): its sender sends the file again (a send that waited for us goes again from its first
            // chunk): that is not silence, and the requests for missing chunks wait until it stops. A big file that
            // came again was otherwise given up while its first part came, and spent its requests on a sender busy
            // sending (NgcFileNackBudget).
            final String dupMsgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
            NACKS.heard(receiveDoneKey(asm.groupId, dupMsgIdHex));
            HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId, dupMsgIdHex);
            return;
        }

        final long offset = (long) chunkIndex * asm.chunkPayload;
        final byte[] chunkData = Arrays.copyOfRange(data, FILE_CHUNK_HEADER, FILE_CHUNK_HEADER + chunkSize);
        writeChunk(asm, offset, chunkSize, chunkData);

        asm.received[chunkIndex] = true;
        asm.receivedCount++;
        asm.bytesReceived += chunkSize;
        asm.lastChunkTs = System.currentTimeMillis();

        global_last_activity_incoming_ft_ts = System.currentTimeMillis();
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 5): a chunk keeps the battery-saving mode from sleeping, as a
        // chunk of a person's file does, and the phone awake while the file comes.
        global_last_activity_for_battery_savings_ts = asm.lastChunkTs;
        TransferWakeLock.moved();

        final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
        // KHANDAQ (PARITY MED-18): a chunk that had its assembly as the person stopped the file wrote it again after
        // the stop took what came of it: that goes again, and nothing of the file is asked for or completes.
        if (stoppedMeanwhile(asm.groupId, msgIdHex, asm.outPath))
        {
            return;
        }
        // KHANDAQ (0.2.56, task 14): a new chunk: the file is not silent, and the window of its requests starts again
        // (NgcFileNackBudget.progress).
        NACKS.progress(receiveDoneKey(asm.groupId, msgIdHex), nowMs());
        if ((chunkIndex & 127) == 0 || chunkIndex + 1 >= asm.totalChunks)
        {
            HelperGeneric.logI(TAG, "handleChunk:recv msg=" + msgIdHex.substring(0, 8) + " idx=" + chunkIndex
                    + "/" + asm.totalChunks + " bytes=" + asm.bytesReceived);
        }
        HelperGroup.notify_group_file_recv_progress_bytes(asm.groupId, msgIdHex, asm.bytesReceived, asm.totalSize);
        HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);

        if (asm.receivedCount >= asm.totalChunks)
        {
            final GroupFileHashes.Pair hashes = (versionOf(asm.totalSize) == VERSION_V2)
                                                ? GroupFileHashes.get(GroupFileHashes.G_OPTS, asm.groupId, msgIdHex)
                                                : null;
            // KHANDAQ (task 41, section 12 rule 6): a row of the history that keeps its author's signature, by it.
            final byte[] expected = (hashes != null) ? hashes.file : asm.signedSha256;
            if (expected != null)
            {
                checkWholeThenComplete(groupNumber, peerId, assemblyKey, asm, msgIdHex, expected);
            }
            else
            {
                completeReceive(groupNumber, peerId, assemblyKey, asm, msgIdHex);
            }
        }
        else if ((asm.receivedCount % 16) == 0 || chunkIndex + 1 >= asm.totalChunks)
        {
            // Snapshot progress so a restart resumes from here instead of re-downloading from scratch.
            // KHANDAQ (0.2.59, group files): and once the last chunk landed before others: the file has its full
            // length from now on, and after a restart only its map says what it misses (isReceiveUnfinished).
            persistReceivedBitmap(asm);
        }
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 2): a v2 file is taken only with room for what of it is not here
     * yet and the margin. Otherwise it is refused with words under the group's field, its row failed (its tap gets it
     * again), and the tap that asked for it is spent, so that the BEGINs that follow do not say it again.
     */
    private static boolean roomFor(final String groupId, final String msgIdHex, final String displayFilename,
                                   final long totalSize, final GroupMessage dbMessage)
    {
        final android.content.Context context = MainActivity.context_s;
        if (context == null)
        {
            return true;
        }
        long here = 0L;
        try
        {
            if ((dbMessage != null) && (dbMessage.filename_fullpath != null)
                && isIocipherVirtualPath(dbMessage.filename_fullpath))
            {
                here = Math.max(0L, new info.guardianproject.iocipher.File(dbMessage.filename_fullpath).length());
            }
        }
        catch (Exception ignored)
        {
        }
        final long needed = Math.max(0L, totalSize - here);
        final long free = OutgoingFileLimit.freeBytes(
                context.getDir("vfs", android.content.Context.MODE_PRIVATE).getAbsolutePath());
        if (!OutgoingFileLimit.noSpace(needed, free))
        {
            return true;
        }
        HelperGeneric.logI(TAG, "handleBegin:no room msg=" + msgIdHex.substring(0, 8) + " needed=" + needed
                                + " free=" + free);
        AirComposerNotice.sayInGroup(groupId, OutgoingFileLimit.noSpaceWords(
                context.getString(org.khandaq.messenger.R.string.air_file_no_space_format), displayFilename,
                AirByteSize.text(context, LargeFileRules.freeSpaceNeeded(needed)), AirByteSize.text(context, free)),
                                     true);
        HelperGroup.clear_ngc_manual_download_requested(groupId, msgIdHex);
        forgetWanted(groupId, msgIdHex);
        mark_ngc_file_transfer_failed(groupId, msgIdHex);
        return false;
    }

    /** g_opts key prefix of a v2 file a tap asked for: "kqngcwant_" + group|msg. */
    static final String WANTED_PREFIX = "kqngcwant_";
    /**
     * What g_opts said of a v2 file, so that its chunks pushed to a member who did not tap read the database once, not
     * once a chunk. A tap is seen first (is_ngc_manual_download_requested), so a "no" kept here never hides one.
     */
    private static final Map<String, Boolean> WANTED_READ = new ConcurrentHashMap<>();

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): an import over the profile took rows of this store at the start
     * (ImportLeftovers): what was read of them goes, so that nothing writes it back, and they are read again.
     */
    static void forgetRead()
    {
        pendingSends.clear();
        pendingSendsLoaded = false;
        pendingSendsLoadQueued.set(false);
        WANTED_READ.clear();
    }

    private static String wantedKey(final String groupId, final String msgIdHex)
    {
        return WANTED_PREFIX + groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHex.toLowerCase(Locale.ROOT);
    }

    /**
     * KHANDAQ (task 14): a v2 file is taken once a tap asked for it, and from then on until it is whole, after a
     * restart too, so that it goes on from the chunk it reached (docs/LARGE-FILES.md section 5).
     */
    private static boolean wantedV2(final String groupId, final String msgIdHex)
    {
        final String key = wantedKey(groupId, msgIdHex);
        if (HelperGroup.is_ngc_manual_download_requested(groupId, msgIdHex))
        {
            if (!Boolean.TRUE.equals(WANTED_READ.put(key, Boolean.TRUE)))
            {
                HelperGeneric.set_g_opts(key, "1");
            }
            return true;
        }
        Boolean wanted = WANTED_READ.get(key);
        if (wanted == null)
        {
            wanted = HelperGeneric.get_g_opts(key) != null;
            if (WANTED_READ.size() > 256)
            {
                WANTED_READ.clear();
            }
            WANTED_READ.put(key, wanted);
        }
        return wanted;
    }

    private static void forgetWanted(final String groupId, final String msgIdHex)
    {
        final String key = wantedKey(groupId, msgIdHex);
        WANTED_READ.remove(key);
        HelperGeneric.del_g_opts(key);
    }

    /** The file has all its chunks: it is complete (and shown as such), its state goes. */
    private static void completeReceive(final long groupNumber, final long peerId, final String assemblyKey,
                                        final IncomingAssembly asm, final String msgIdHex)
    {
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32 and 36): nor is a file whose row takes no more of its
        // bytes, by an entry taken while they came: it stops, and what came of it goes.
        if (stopIfKeptOut(asm, msgIdHex))
        {
            return;
        }
        // KHANDAQ (PARITY MED-18): nor a file the person stopped as its last bytes came, or while the check of its
        // whole file read it (checkWholeThenComplete): what came of it goes, as the stop left it.
        if (stoppedMeanwhile(asm.groupId, msgIdHex, asm.outPath))
        {
            return;
        }
        if (versionOf(asm.totalSize) == VERSION_V2)
        {
            forgetWanted(asm.groupId, msgIdHex);
            GroupFileHashes.forget(GroupFileHashes.G_OPTS, asm.groupId, msgIdHex);
        }
        markReceiveComplete(asm.groupId, msgIdHex);
        NACKS.forget(receiveDoneKey(asm.groupId, msgIdHex));
        // Persist the buffered tail to disk NOW, else the file looks short after restart and re-downloads.
        HelperGeneric.flush_close_vfs_write_cache(asm.outPath);
        deleteReceivedBitmap(asm.outPath);
        assemblies.remove(assemblyKey);
        dropOrphanList(assemblyKey);
        HelperGroup.disarm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
        HelperGroup.clear_ngc_file_transfer_failed(asm.groupId, msgIdHex);
        HelperGroup.handle_incoming_group_file_complete(groupNumber, peerId, asm);
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 3): the signature its row keeps holds
        // only when the bytes have the hash it signed.
        // KHANDAQ (task 41, section 12 rule 6): bytes of a row of the history came with the signed hash (checked in
        // checkWholeThenComplete): they are not read again.
        if (asm.signedSha256 != null)
        {
            GroupFileHolderServe.checked(asm.groupId, msgIdHex, asm.signedSha256);
        }
        else if (versionOf(asm.totalSize) != VERSION_V2)
        {
            GroupFileSignature.afterComplete(asm.groupId, msgIdHex, asm.outPath);
        }
    }

    /**
     * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): a v2 file with all its chunks is read once for its SHA-256,
     * on a thread of its own, and is complete only when that is the hash its BEGIN named. A file that is not, its
     * chunks written wrong or sent wrong, starts over from no chunk, and its requests ask for all of them again; the
     * second time it is not, it is failed (its row offers to get it again), so that a sender whose hash is wrong does
     * not have it sent without end. Its map is written first, so that a restart meanwhile checks it again.
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): so is a file of v1 of a row of the
     * history that keeps its author's signature, by the signed hash: bytes with another hash go at once, the member
     * that sent them is not asked for the file again, and the receive watchdog asks the next source.
     */
    private static void checkWholeThenComplete(final long groupNumber, final long peerId, final String assemblyKey,
                                               final IncomingAssembly asm, final String msgIdHex,
                                               final byte[] expected)
    {
        final long check = beginCheck(asm);
        if (check == 0L)
        {
            return;
        }
        HelperGeneric.flush_close_vfs_write_cache(asm.outPath);
        persistReceivedBitmap(asm);
        HelperGroup.disarm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
        try
        {
            CHECK_EXECUTOR.execute(() -> {
                final boolean whole = LargeFileOffer.hasHash(asm.outPath, expected);
                final Runnable dropped = () -> HelperGeneric.logI(TAG, "handleChunk:check dropped, its tox session "
                                                                       + "ended msg=" + msgIdHex.substring(0, 8));
                endCheckOnToxThread(TrifaToxService.tox_thread_tasks, asm, check, dropped, () -> {
                    if (whole)
                    {
                        completeReceive(groupNumber, peerId, assemblyKey, asm, msgIdHex);
                        return;
                    }
                    if (versionOf(asm.totalSize) == VERSION_V1)
                    {
                        final String from = GroupFileSources.wrongBytes(asm.groupId, msgIdHex);
                        HelperGeneric.logI(TAG, "handleChunk:not the signed hash, the bytes go msg="
                                                + msgIdHex.substring(0, 8) + " from="
                                                + ((from == null) ? "-"
                                                                  : from.substring(0, Math.min(8, from.length()))));
                        restartAssembly(asm);
                        assemblies.remove(assemblyKey);
                        dropOrphanList(assemblyKey);
                        NACKS.restart(receiveDoneKey(asm.groupId, msgIdHex));
                        HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
                        return;
                    }
                    asm.hashMisses++;
                    HelperGeneric.logI(TAG, "handleChunk:hash differs (" + asm.hashMisses
                                            + "), again from no chunk msg=" + msgIdHex.substring(0, 8));
                    restartAssembly(asm);
                    if (asm.hashMisses >= HASH_MISSES_BEFORE_FAIL)
                    {
                        mark_ngc_file_transfer_failed(asm.groupId, msgIdHex);
                        return;
                    }
                    HelperGroup.arm_ngc_incoming_file_timeout(asm.groupId, msgIdHex);
                });
            });
        }
        catch (RuntimeException e)
        {
            endCheck(asm, check);
            HelperGeneric.logI(TAG, "handleChunk:check not queued:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 48, docs/NETWORK.md rule 20): the check of asm's whole file begins: its number, or 0 when one is
     * under way already.
     */
    static long beginCheck(final IncomingAssembly asm)
    {
        final long check = FILE_CHECKS.incrementAndGet();
        return asm.checking.compareAndSet(0L, check) ? check : 0L;
    }

    /** That check has ended: true when it was still the check of asm, never one begun after it. */
    static boolean endCheck(final IncomingAssembly asm, final long check)
    {
        return asm.checking.compareAndSet(check, 0L);
    }

    /**
     * KHANDAQ (task 48, docs/NETWORK.md rule 20): the end of the check {@code check} of asm's whole file, on the tox
     * thread: the check over, then {@code then}; or, its session ended before (ToxThreadTasks dropped the pass), the
     * check over alone and {@code dropped}, the line of the log that says so, so that a later check of the file can
     * begin.
     */
    static void endCheckOnToxThread(final ToxThreadTasks tasks, final IncomingAssembly asm, final long check,
                                    final Runnable dropped, final Runnable then)
    {
        tasks.run("ngc_file_check", () -> {
            endCheck(asm, check);
            then.run();
        }, () -> {
            if (endCheck(asm, check))
            {
                dropped.run();
            }
        });
    }

    /** An assembly whose file was wrong: no chunk any more, its file empty, its map gone. */
    private static void restartAssembly(final IncomingAssembly asm)
    {
        asm.received = new boolean[asm.totalChunks];
        asm.receivedCount = 0;
        asm.bytesReceived = 0L;
        asm.resumedFromDisk = false;
        deleteReceivedBitmap(asm.outPath);
        try
        {
            if (isIocipherVirtualPath(asm.outPath))
            {
                try (info.guardianproject.iocipher.FileOutputStream fos =
                             new info.guardianproject.iocipher.FileOutputStream(
                                     new info.guardianproject.iocipher.File(asm.outPath)))
                {
                    fos.write(new byte[0]);
                }
            }
            else
            {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(asm.outPath))
                {
                    fos.write(new byte[0]);
                }
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "restartAssembly:" + e.getMessage());
        }
        notify_group_file_recv_progress_bytes(asm.groupId,
                                              bytebuffer_to_hexstring(ByteBuffer.wrap(asm.msgId), true), 0L,
                                              asm.totalSize);
    }

    private static IncomingAssembly createAssembly(final long groupNumber, final long peerId, final String groupId,
                                                   final byte[] msgId, final String msgIdHex,
                                                   final String displayFilename, final long totalSize,
                                                   final int chunkPayload, final int totalChunks,
                                                   final GroupMessage dbMessage)
    {
        // KHANDAQ (task 14): here for a BEGIN, a chunk and a tap alike.
        if ((versionOf(totalSize) == VERSION_V2) && !roomFor(groupId, msgIdHex, displayFilename, totalSize, dbMessage))
        {
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): its senders hear it stopped here: the member whose BEGIN
            // it is (none for a chunk or a tap) and its author.
            tellStopped(groupNumber, msgIdHex, VERSION_V2, peerPubkeyOf(groupNumber, peerId),
                        (dbMessage != null) ? dbMessage.tox_group_peer_pubkey : null);
            return null;
        }
        final String localName = get_incoming_filetransfer_local_filename(displayFilename, groupId);
        final String vfsDir = VFS_PREFIX + VFS_FILE_DIR + "/" + groupId + "/";
        String outPath = vfsDir + localName;

        // KHANDAQ (P0, 0.2.112): a file that resumes goes on in the file its row names, only in the group's folder.
        final String keptPath = (dbMessage == null) ? null
                                : HelperFiletransfer.kept_full_path_in_dir_or_null(vfsDir, dbMessage.filename_fullpath,
                                                                                   "createAssembly");
        if (keptPath != null)
        {
            outPath = keptPath;
        }

        if (!isIocipherVirtualPath(outPath))
        {
            final java.io.File plainOut = new java.io.File(outPath);
            final java.io.File plainDir = plainOut.getParentFile();
            if (plainDir != null)
            {
                plainDir.mkdirs();
            }
            if (!plainOut.isFile())
            {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(plainOut))
                {
                    fos.write(new byte[0]);
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "createAssembly:open plain:" + e.getMessage());
                    return null;
                }
            }
        }
        else
        {
            final info.guardianproject.iocipher.File outDir = new info.guardianproject.iocipher.File(vfsDir);
            outDir.mkdirs();
            final info.guardianproject.iocipher.File outFile = new info.guardianproject.iocipher.File(outPath);
            if (!outFile.exists())
            {
                try (info.guardianproject.iocipher.FileOutputStream fos =
                             new info.guardianproject.iocipher.FileOutputStream(outFile))
                {
                    fos.write(new byte[0]);
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "createAssembly:open:" + e.getMessage());
                    return null;
                }
            }
        }

        final IncomingAssembly asm = new IncomingAssembly();
        asm.displayFilename = displayFilename;
        // KHANDAQ (P0, 0.2.112): the name of the file it is written to, which its row keeps: for a file that resumes,
        // the one it had (its own name taken by itself, localName has a random part and names no file).
        asm.filename = outPath.substring(outPath.lastIndexOf('/') + 1);
        asm.totalSize = totalSize;
        asm.totalChunks = totalChunks;
        asm.chunkPayload = chunkPayload;
        asm.outPath = outPath;
        asm.received = new boolean[totalChunks];
        asm.msgId = msgId;
        asm.groupId = groupId;
        asm.groupNumber = groupNumber;
        asm.peerId = peerId;
        asm.createdTs = System.currentTimeMillis();
        // KHANDAQ: lock in the sender's pubkey now (peerId is valid for the actual sender at this
        // moment); later peer_id reassignment must not re-attribute the transfer to someone else.
        if (peerId >= 0)
        {
            asm.senderPubkey = peerPubkeyOf(groupNumber, peerId);
        }
        if (!isRealPubkey(asm.senderPubkey))
        {
            // KHANDAQ (audit #5): resumed from the DB (no live BEGIN peer) — the stored row already names
            // the peer that sent this file, and only that peer ever (re)sends its chunks. Bind to it so the
            // resumed transfer is protected too, instead of accepting chunks from whoever answers first.
            // A row holding "-1" (system message / failed lookup) names nobody and must not be bound to.
            if ((dbMessage != null) && (dbMessage.direction == 0)
                    && isRealPubkey(dbMessage.tox_group_peer_pubkey))
            {
                asm.senderPubkey = dbMessage.tox_group_peer_pubkey;
            }
        }
        // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history that keeps its
        // author's signature is whole only with the hash signed (checkWholeThenComplete).
        asm.signedSha256 = GroupFileSources.sourced(dbMessage) ? NgcHskStore.fromHex(dbMessage.file_sha256) : null;
        // Restore partial progress persisted in a previous session so we resume instead of re-downloading.
        loadReceivedBitmap(asm);
        return asm;
    }

    /**
     * KHANDAQ (0.2.56): the write cache (HelperGeneric.write_chunk_to_VFS_file) opens its file with a FileOutputStream
     * the first time this process writes to it, and that empties the file (O_TRUNC). A download resumed after a
     * restart from its .rxmap kept as zeros every chunk its map said it had, and came out whole and wrong (QA live
     * 2026-11-15: 77 of 86 chunks zero, sha256 different). Such a file is written in place while no cache holds it.
     */
    private static void writeChunk(final IncomingAssembly asm, final long offset, final int size, final byte[] data)
    {
        if (bypassesWriteCache(asm.resumedFromDisk, HelperGeneric.has_vfs_write_cache(asm.outPath)))
        {
            HelperGeneric.write_chunk_to_VFS_file__no_extra_write_cache(asm.outPath, offset, size, data);
            return;
        }
        write_chunk_to_VFS_file(asm.outPath, offset, size, data);
    }

    /**
     * KHANDAQ (0.2.56): a file with chunks on disk from before this process is written in place; a cache this
     * process opened holds only what it wrote itself, so it keeps the cache.
     */
    static boolean bypassesWriteCache(final boolean resumedFromDisk, final boolean cacheOpen)
    {
        return resumedFromDisk && !cacheOpen;
    }

    // ---- Persistent received-chunk bitmap (resume partial downloads across app restarts) ----

    /**
     * KHANDAQ (0.2.56): "RXM2". A map of an earlier version ("RXM1") may mark chunks its file no longer has: the write
     * cache emptied the file on the first write after a restart, and the map kept the chunks of the run before (see
     * writeChunk). Such a map is not read (rxMapChunks), so its download starts again from an empty file.
     */
    private static final int RXMAP_MAGIC = 0x52584d32; // "RXM2"
    private static final int RXMAP_HEADER = 4 + 4 + 8;  // magic + totalChunks + totalSize

    private static String rxMapPath(final String outPath)
    {
        return outPath + ".rxmap";
    }

    private static void persistReceivedBitmap(final IncomingAssembly asm)
    {
        if (asm == null || asm.outPath == null || asm.received == null || asm.totalChunks < 1)
        {
            return;
        }
        try
        {
            // Flush the data buffer FIRST so the bitmap only ever marks chunks that are durably on disk.
            HelperGeneric.flush_vfs_write_cache(asm.outPath);
            writeRxMapFile(rxMapPath(asm.outPath), rxMapBytes(asm.received, asm.totalSize));
            // KHANDAQ (0.2.59, group files): after the map is on disk, so that no path is held as having none while it
            // has one (rxMapMissesChunksAt).
            RXMAP_WRITES.incrementAndGet();
        }
        catch (Exception ignored)
        {
        }
    }

    /** KHANDAQ (0.2.56): a .rxmap: RXMAP_MAGIC, the chunk count, the file size, then a bitmap of the chunks on disk. */
    static byte[] rxMapBytes(final boolean[] received, final long totalSize)
    {
        final int n = received.length;
        final byte[] out = new byte[RXMAP_HEADER + (n + 7) / 8];
        final ByteBuffer bb = ByteBuffer.wrap(out).order(ByteOrder.BIG_ENDIAN);
        bb.putInt(RXMAP_MAGIC);
        bb.putInt(n);
        bb.putLong(totalSize);
        for (int i = 0; i < n; i++)
        {
            if (received[i])
            {
                out[RXMAP_HEADER + (i >> 3)] |= (byte) (1 << (i & 7));
            }
        }
        return out;
    }

    /**
     * KHANDAQ (0.2.56): the chunks a .rxmap marks as on disk, or null when it is not a map of this file as this version
     * writes it: another magic (an earlier version's), another chunk count or size (another file at the same path), or
     * cut short.
     */
    static boolean[] rxMapChunks(final byte[] data, final int totalChunks, final long totalSize)
    {
        if (data == null || data.length < RXMAP_HEADER || totalChunks < 1)
        {
            return null;
        }
        final ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
        if (bb.getInt() != RXMAP_MAGIC)
        {
            return null;
        }
        final int n = bb.getInt();
        final long sz = bb.getLong();
        if (n != totalChunks || sz != totalSize)
        {
            return null; // stale map for a different file at the same path
        }
        if (data.length < RXMAP_HEADER + (n + 7) / 8)
        {
            return null;
        }
        final boolean[] onDisk = new boolean[n];
        for (int i = 0; i < n; i++)
        {
            onDisk[i] = (data[RXMAP_HEADER + (i >> 3)] & (1 << (i & 7))) != 0;
        }
        return onDisk;
    }

    /**
     * KHANDAQ (0.2.59, group files): whether a .rxmap, as this version writes it, is the map of a file of
     * {@code totalSize} bytes that misses chunks. A map of an earlier version or of another file, or cut short, says
     * nothing (rxMapChunks).
     */
    static boolean rxMapMissesChunks(final byte[] data, final long totalSize)
    {
        if (data == null || data.length < RXMAP_HEADER)
        {
            return false;
        }
        final int totalChunks = ByteBuffer.wrap(data, 4, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        final boolean[] onDisk = rxMapChunks(data, totalChunks, totalSize);
        if (onDisk == null)
        {
            return false;
        }
        for (final boolean chunk : onDisk)
        {
            if (!chunk)
            {
                return true;
            }
        }
        return false;
    }

    /**
     * KHANDAQ (0.2.59, group files): the files whose .rxmap was looked for and not found, with the count of maps
     * written then. A file that came whole has no map (the last chunk deletes it), and isGroupMessageMediaReady asks
     * for each file it shows: such a file is looked for once, until a map is written somewhere again.
     */
    private static final Map<String, Long> RXMAP_ABSENT_AT = new ConcurrentHashMap<>();
    private static final AtomicLong RXMAP_WRITES = new AtomicLong();

    /** Whether the .rxmap of the file at {@code path} says it misses chunks (rxMapMissesChunks). */
    private static boolean rxMapMissesChunksAt(final String path, final long totalSize)
    {
        final long writes = RXMAP_WRITES.get();
        final Long absentAt = RXMAP_ABSENT_AT.get(path);
        if (absentAt != null && absentAt == writes)
        {
            return false;
        }
        final byte[] map = readRxMapFile(rxMapPath(path));
        if (map == null)
        {
            RXMAP_ABSENT_AT.put(path, writes);
            return false;
        }
        return rxMapMissesChunks(map, totalSize);
    }

    private static void loadReceivedBitmap(final IncomingAssembly asm)
    {
        if (asm == null || asm.outPath == null || asm.received == null || asm.totalChunks < 1)
        {
            return;
        }
        try
        {
            final boolean[] onDisk = rxMapChunks(readRxMapFile(rxMapPath(asm.outPath)), asm.totalChunks,
                                                 asm.totalSize);
            if (onDisk == null)
            {
                // KHANDAQ (0.2.56): nothing is kept of the file, and resumedFromDisk stays false: its first chunk opens
                // the write cache, which empties the file (writeChunk). It starts from an empty file, as a fresh one.
                return;
            }
            int count = 0;
            long bytes = 0;
            for (int i = 0; i < onDisk.length; i++)
            {
                if (onDisk[i])
                {
                    asm.received[i] = true;
                    count++;
                    bytes += Math.min((long) asm.chunkPayload, asm.totalSize - (long) i * asm.chunkPayload);
                }
            }
            final int n = onDisk.length;
            asm.receivedCount = count;
            asm.bytesReceived = bytes;
            asm.resumedFromDisk = count > 0;
            // Leave lastChunkTs = 0 so the assembly reads as "stalled" and the first selective NACK
            // fires immediately to resume, instead of being suppressed as "in progress".
            if (count > 0)
            {
                HelperGeneric.logI(TAG, "rxmap:restored " + count + "/" + n + " bytes=" + bytes);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    private static void deleteReceivedBitmap(final String outPath)
    {
        if (outPath == null)
        {
            return;
        }
        final String p = rxMapPath(outPath);
        try
        {
            if (isIocipherVirtualPath(p))
            {
                new info.guardianproject.iocipher.File(p).delete();
            }
            else
            {
                new java.io.File(p).delete();
            }
        }
        catch (Exception ignored)
        {
        }
    }

    private static void writeRxMapFile(final String p, final byte[] data) throws IOException
    {
        if (isIocipherVirtualPath(p))
        {
            try (info.guardianproject.iocipher.FileOutputStream fos =
                         new info.guardianproject.iocipher.FileOutputStream(
                                 new info.guardianproject.iocipher.File(p)))
            {
                fos.write(data);
                fos.flush();
            }
        }
        else
        {
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(p))
            {
                fos.write(data);
                fos.flush();
            }
        }
    }

    private static byte[] readRxMapFile(final String p)
    {
        try
        {
            if (isIocipherVirtualPath(p))
            {
                final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(p);
                if (!f.exists() || f.length() <= 0)
                {
                    return null;
                }
                final int len = (int) f.length();
                final byte[] buf = new byte[len];
                try (info.guardianproject.iocipher.FileInputStream fis =
                             new info.guardianproject.iocipher.FileInputStream(f))
                {
                    int off = 0;
                    while (off < len)
                    {
                        final int r = fis.read(buf, off, len - off);
                        if (r < 0)
                        {
                            break;
                        }
                        off += r;
                    }
                }
                return buf;
            }
            final java.io.File f = new java.io.File(p);
            if (!f.isFile() || f.length() <= 0)
            {
                return null;
            }
            final int len = (int) f.length();
            final byte[] buf = new byte[len];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f))
            {
                int off = 0;
                while (off < len)
                {
                    final int r = fis.read(buf, off, len - off);
                    if (r < 0)
                    {
                        break;
                    }
                    off += r;
                }
            }
            return buf;
        }
        catch (Exception ignored)
        {
            return null;
        }
    }

    /** Persist the in-progress received bitmap for a transfer (called when a transfer stalls). */
    static void persistIncomingProgress(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        try
        {
            final long groupNum = tox_group_by_groupid__wrapper(groupId);
            if (groupNum < 0)
            {
                return;
            }
            byte[] msgId = hex_to_bytes(msgIdHash);
            if (msgId.length != 32)
            {
                final byte[] fixed = new byte[32];
                System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
                msgId = fixed;
            }
            final IncomingAssembly asm = assemblies.get(assemblyKey(groupNum, msgId));
            if (asm != null && asm.receivedCount > 0 && asm.receivedCount < asm.totalChunks)
            {
                persistReceivedBitmap(asm);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    private static IncomingAssembly restoreAssemblyFromMessage(final long groupNumber, final String groupId,
                                                               final byte[] msgId, final GroupMessage message)
    {
        // KHANDAQ (audit A): the stored filesize sizes received[] exactly like the BEGIN does, so bound it
        // the same way — the send path never produces a group file above KHANDAQ_MAX_FILE_TRANSFER_BYTES (task 14:
        // a v2 one above 200 MiB).
        if (message == null || message.filesize < 1 || message.filesize > KHANDAQ_MAX_FILE_TRANSFER_BYTES)
        {
            return null;
        }

        final int chunkPayload = CHUNK_PAYLOAD_MAX;
        final int totalChunks = (int) LargeFileRules.chunks(message.filesize);
        final String displayFilename = resolveDisplayFilenameFromMessage(message);
        final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);

        final IncomingAssembly asm = createAssembly(groupNumber, -1L, groupId, msgId, msgIdHex,
                displayFilename, message.filesize, chunkPayload, totalChunks, message);
        if (asm == null)
        {
            return null;
        }

        putAssembly(assemblyKey(groupNumber, msgId), asm);
        return asm;
    }

    /**
     * KHANDAQ (audit B): bound the number of in-memory assemblies. Anything evicted here keeps its partial
     * file, its .rxmap (flushed first) and its DB row, so the next chunk / NACK rebuilds it and the download
     * resumes where it stopped — no message, file or unread state is lost.
     */
    private static void putAssembly(final String assemblyKey, final IncomingAssembly asm)
    {
        evictStaleAssemblies(assemblyKey, isRealPubkey(asm.senderPubkey) ? asm.senderPubkey : null);
        assemblies.put(assemblyKey, asm);
    }

    private static void evictStaleAssemblies(final String keepKey, final String incomingSenderPubkey)
    {
        int guard = MAX_INCOMING_ASSEMBLIES + 8;
        while (assemblies.size() >= MAX_INCOMING_ASSEMBLIES && guard-- > 0)
        {
            // Make the peer that is filling the map pay first: evict its own least recently fed transfer
            // before touching anyone else's (same idea as the orphan-key eviction).
            String victim = pickEvictableAssemblyKey(keepKey, incomingSenderPubkey);
            if (victim == null)
            {
                victim = pickEvictableAssemblyKey(keepKey, null);
            }
            if (victim == null)
            {
                return;
            }
            final IncomingAssembly stale = assemblies.remove(victim);
            if (stale == null)
            {
                continue;
            }
            if (stale.receivedCount > 0)
            {
                persistReceivedBitmap(stale); // keep the bytes already downloaded
            }
            dropOrphanList(victim);
            HelperGeneric.logI(TAG, "assemblies:evict " + victim + " progress=" + stale.receivedCount
                    + "/" + stale.totalChunks);
        }
    }

    /** Least recently fed assembly; {@code senderPubkey != null} restricts the search to that sender. */
    private static String pickEvictableAssemblyKey(final String keepKey, final String senderPubkey)
    {
        String victimKey = null;
        long victimTs = Long.MAX_VALUE;
        for (final Map.Entry<String, IncomingAssembly> entry : assemblies.entrySet())
        {
            final IncomingAssembly a = entry.getValue();
            if (a == null || entry.getKey().equals(keepKey))
            {
                continue;
            }
            if (senderPubkey != null
                    && !(isRealPubkey(a.senderPubkey) && senderPubkey.equalsIgnoreCase(a.senderPubkey)))
            {
                continue;
            }
            // createdTs keeps a freshly opened (still chunk-less) assembly from looking infinitely stale.
            final long ts = Math.max(a.lastChunkTs, a.createdTs);
            if (ts < victimTs)
            {
                victimTs = ts;
                victimKey = entry.getKey();
            }
        }
        return victimKey;
    }

    private static void queueOrphanChunk(final String assemblyKey, final long peerId, final String fromPubkey,
                                         final byte[] data, final int length)
    {
        final long now = System.currentTimeMillis();

        synchronized (orphanChunks)
        {
            pruneExpiredOrphanChunks(now);

            List<OrphanChunk> list = orphanChunks.get(assemblyKey);
            if (list == null)
            {
                // KHANDAQ (audit B): a NEW key is the only growth an attacker fully controls (one per
                // forged msg_id). Cap the keys and evict a key fed by THIS peer first, so a flooder sheds
                // its own backlog before an honest transfer that is racing its BEGIN loses anything.
                while (orphanChunks.size() >= MAX_ORPHAN_ASSEMBLIES)
                {
                    String staleKey = leastRecentlyFedOrphanKey(fromPubkey, peerId, true);
                    if (staleKey == null)
                    {
                        staleKey = leastRecentlyFedOrphanKey(null, -1L, false);
                    }
                    if (staleKey == null)
                    {
                        return;
                    }
                    removeOrphanListLocked(staleKey);
                }
                list = new ArrayList<>();
                orphanChunks.put(assemblyKey, list);
            }

            final OrphanChunk orphan = new OrphanChunk();
            orphan.data = Arrays.copyOf(data, length);
            orphan.length = length;
            // KHANDAQ (audit #5): remember who sent it — these are replayed once the BEGIN lands, and until
            // then anyone in the group can queue chunks under a foreign msg_id.
            orphan.peerId = peerId;
            orphan.senderPubkey = fromPubkey;
            orphan.queuedTs = now;

            if (list.size() >= MAX_ORPHAN_CHUNKS)
            {
                orphanBytes -= list.remove(0).length;
            }
            list.add(orphan);
            orphanBytes += length;

            // Ceiling across all keys — see ORPHAN_TOTAL_BYTES_MAX.
            while (orphanBytes > ORPHAN_TOTAL_BYTES_MAX && dropOldestOrphanLocked())
            {
            }
        }
    }

    // ---- orphan-map maintenance. Everything below runs under synchronized (orphanChunks); only
    // dropOrphanList / flushOrphanChunks take that lock themselves. ----

    /** Drop orphans that can no longer be racing a live BEGIN. Lists are append-ordered, so head = oldest. */
    private static void pruneExpiredOrphanChunks(final long now)
    {
        final java.util.Iterator<Map.Entry<String, List<OrphanChunk>>> it = orphanChunks.entrySet().iterator();
        while (it.hasNext())
        {
            final List<OrphanChunk> list = it.next().getValue();
            while (!list.isEmpty() && (now - list.get(0).queuedTs) > ORPHAN_CHUNK_TTL_MS)
            {
                orphanBytes -= list.remove(0).length;
            }
            if (list.isEmpty())
            {
                it.remove();
            }
        }
        if (orphanBytes < 0L)
        {
            orphanBytes = 0L;
        }
    }

    /** @return {@code false} when nothing is left to drop. */
    private static boolean dropOldestOrphanLocked()
    {
        String oldestKey = null;
        long oldestTs = Long.MAX_VALUE;
        for (final Map.Entry<String, List<OrphanChunk>> entry : orphanChunks.entrySet())
        {
            final List<OrphanChunk> list = entry.getValue();
            if (!list.isEmpty() && list.get(0).queuedTs < oldestTs)
            {
                oldestTs = list.get(0).queuedTs;
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey == null)
        {
            return false;
        }
        final List<OrphanChunk> list = orphanChunks.get(oldestKey);
        orphanBytes -= list.remove(0).length;
        if (list.isEmpty())
        {
            orphanChunks.remove(oldestKey);
        }
        return true;
    }

    /**
     * Key whose last queued chunk is oldest. {@code restrictToSender} limits the search to keys last fed by
     * the given peer, so the eviction hits the flooder's own entries before anybody else's.
     */
    private static String leastRecentlyFedOrphanKey(final String fromPubkey, final long peerId,
                                                    final boolean restrictToSender)
    {
        String staleKey = null;
        long staleTs = Long.MAX_VALUE;
        for (final Map.Entry<String, List<OrphanChunk>> entry : orphanChunks.entrySet())
        {
            final List<OrphanChunk> list = entry.getValue();
            if (list.isEmpty())
            {
                continue;
            }
            final OrphanChunk last = list.get(list.size() - 1);
            if (restrictToSender)
            {
                final boolean sameSender = (isRealPubkey(fromPubkey) && isRealPubkey(last.senderPubkey))
                        ? fromPubkey.equalsIgnoreCase(last.senderPubkey)
                        : (last.peerId == peerId);
                if (!sameSender)
                {
                    continue;
                }
            }
            if (last.queuedTs < staleTs)
            {
                staleTs = last.queuedTs;
                staleKey = entry.getKey();
            }
        }
        return staleKey;
    }

    private static List<OrphanChunk> removeOrphanListLocked(final String assemblyKey)
    {
        final List<OrphanChunk> list = orphanChunks.remove(assemblyKey);
        if (list != null)
        {
            for (final OrphanChunk o : list)
            {
                orphanBytes -= o.length;
            }
            if (orphanBytes < 0L)
            {
                orphanBytes = 0L;
            }
        }
        return list;
    }

    /** Forget any buffered pre-BEGIN chunks for this transfer (keeps {@link #orphanBytes} honest). */
    private static void dropOrphanList(final String assemblyKey)
    {
        synchronized (orphanChunks)
        {
            removeOrphanListLocked(assemblyKey);
        }
    }

    private static void flushOrphanChunks(final long groupNumber, final String assemblyKey)
    {
        final List<OrphanChunk> list;
        synchronized (orphanChunks)
        {
            list = removeOrphanListLocked(assemblyKey);
        }
        if (list == null || list.isEmpty())
        {
            return;
        }

        final IncomingAssembly asm = assemblies.get(assemblyKey);
        if (asm == null)
        {
            return;
        }

        final long now = System.currentTimeMillis();
        for (OrphanChunk orphan : list)
        {
            // Expired while it waited — the sender re-sends it on the next NACK, so nothing is lost.
            if ((now - orphan.queuedTs) > ORPHAN_CHUNK_TTL_MS)
            {
                continue;
            }
            // Replay with the origin recorded at queue time, not the peer that delivered the BEGIN —
            // applyChunk drops the ones that came from somebody else.
            applyChunk(groupNumber, orphan.peerId, orphan.senderPubkey, assemblyKey, asm, asm.msgId,
                       orphan.data, orphan.length);
        }
    }

    static String resolveDisplayFilename(final byte[] data, final int offset, final int maxLen)
    {
        final String parsed = utf8Filename(data, offset, maxLen).trim();
        if (!parsed.isEmpty())
        {
            return parsed;
        }
        return "file.bin";
    }

    /**
     * The name a file whose row is there already says it came with, for its assembly when it resumes. KHANDAQ
     * (MSG-24): first the one a member's file came with (GroupMessage.file_name_came), which its row and its text keep
     * when it is whole, as a file that came in one go does; its file goes on under the name it is kept under.
     */
    static String resolveDisplayFilenameFromMessage(final GroupMessage message)
    {
        if (message.file_name_came != null && !message.file_name_came.isEmpty())
        {
            return message.file_name_came;
        }
        if (message.file_name != null && !message.file_name.isEmpty()
                && !HelperFiletransfer.looksLikeInternalFtName(message.file_name))
        {
            return message.file_name;
        }

        final String fromText = HelperFiletransfer.display_name_from_message_text(message.text);
        if (fromText != null && !fromText.isEmpty())
        {
            return fromText;
        }

        return "file.bin";
    }

    /**
     * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): the times of the row of a member's file whose first packet came
     * at {@code arrivedMs} saying it was sent at {@code sentMs} (LargeFileRules.createdSentMs, 0 for none): it came
     * then, and it is dated by when it was sent, never after it came, or by when it came for a sender that wrote no
     * time (MessageClock.shownMs). Its place in the log and in the list of chats stays when it came: both take the
     * later of the two (GroupMessageLayoutHelper.effectiveSortTimestampMs, AirRepository). A later BEGIN of the file
     * finds its row and leaves its times.
     */
    static void dateTheirFile(final GroupMessage m, final long sentMs, final long arrivedMs)
    {
        m.rcvd_timestamp = arrivedMs;
        m.sent_timestamp = MessageClock.shownMs(false, sentMs, arrivedMs);
    }

    /** A BEGIN of v1 (01 12) of its 315 bytes, {@code created} the time of docs/LARGE-FILES.md section 12. */
    private static byte[] buildBeginPacket(final byte[] msgId, final String fileName, final long totalSize,
                                           final int totalChunks, final long created)
    {
        return beginOfV1(msgId, fileName.getBytes(StandardCharsets.UTF_8), totalSize, totalChunks, created);
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a BEGIN of v1 under the bytes of a name
     * as they are, cut at 255: another member's file goes under the bytes its author's signature covers
     * (GroupFileHolderServe.beginOf).
     */
    static byte[] beginOfV1(final byte[] msgId, final byte[] fileName, final long totalSize, final int totalChunks,
                            final long created)
    {
        final ByteBuffer buf = ByteBuffer.allocate(FILE_BEGIN_HEADER).order(ByteOrder.BIG_ENDIAN);
        putMagic(buf);
        buf.put(PKT_FILE_BEGIN);
        buf.put(msgId, 0, Math.min(32, msgId.length));
        if (msgId.length < 32)
        {
            for (int i = msgId.length; i < 32; i++)
            {
                buf.put((byte) 0);
            }
        }
        buf.putInt((int) created);
        putFilename(buf, fileName);
        buf.putLong(totalSize);
        buf.putInt(CHUNK_PAYLOAD_MAX);
        buf.putInt(totalChunks);
        return buf.array();
    }

    /**
     * KHANDAQ (task 14): the BEGIN of a group file in {@code version}, as sendVersionOf gives it: v1 up to 200 MiB;
     * above, the v2 offer with the hash of the file and of its notice (LargeFileOffer.hashesFor). {@code notice}: the
     * text that goes with this BEGIN, null when none does. Null when the file is not sent in that version (a version
     * of 0, or one its size does not ask for) or the hash of the file could not be read. KHANDAQ (GRP-24, section 12):
     * a BEGIN of v1 says when its row was sent, the same in every BEGIN of the file, a resend's and one after a
     * restart too. KHANDAQ (GRP-28, section 12 rule 7): {@code keepNotice}: {@code notice} goes to the group with
     * this BEGIN, and its hash is kept (LargeFileOffer.hashesFor).
     */
    static byte[] beginPacketFor(final GroupMessage g, final byte[] msgId, final long fileSize, final int totalChunks,
                                 final byte version, final String notice, final boolean keepNotice)
    {
        if ((version == 0) || (version != versionOf(fileSize)))
        {
            return null;
        }
        if (g.direction != 1)
        {
            // KHANDAQ (task 41, section 12 rule 7): another member's file goes as its author sent it.
            return (version == VERSION_V1) ? GroupFileHolderServe.beginOf(g, msgId, fileSize, totalChunks) : null;
        }
        if (version == VERSION_V1)
        {
            return withTail(buildBeginPacket(msgId, g.file_name, fileSize, totalChunks,
                                             LargeFileRules.createdOf(g.sent_timestamp)), g);
        }
        final GroupFileHashes.Pair hashes = LargeFileOffer.hashesFor(g, notice, keepNotice);
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the first BEGIN of our file takes the way of its caption,
        // and every BEGIN of it goes that way, its fields the same bytes (GroupCaptionFields); v1 in withTail.
        return (hashes == null) ? null : GroupCaptionFields.begin(
                g, LargeFileRules.beginV2(msgId, g.file_name, fileSize, hashes.file, hashes.notice, 0), version);
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 3): the
     * notice of our file of v2 while rule 7 decides for it as an attempt of its send begins (OwnSend.holds): it goes
     * to each member alone right after each BEGIN of that attempt that goes to it, a send to one member's request
     * too, and nothing goes to the group. Null for a file of v1 or not ours, and while the rule does not decide.
     */
    private static String personalNotice(final GroupMessage g, final byte version, final long groupNum,
                                         final long fileSize)
    {
        if ((version != VERSION_V2) || (g.direction != 1) || !GroupFileHolderServe.ownSend(g).holds(groupNum))
        {
            return null;
        }
        return LargeFileOffer.noticeText(MainActivity.context_s, g, fileSize);
    }

    private static byte[] buildChunkPacket(final byte[] msgId, final int chunkIndex, final byte[] payload, final int len)
    {
        return buildChunkPacket(msgId, chunkIndex, payload, len, VERSION_V1);
    }

    /**
     * The BEGIN of v1 of our file {@code g} with its tail: KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4) with the
     * switch on, the tail of the way of its caption, the same bytes in every BEGIN of the file (GroupCaptionFields);
     * else the tail of its picture (withPictureTail).
     */
    static byte[] withTail(final byte[] begin, final GroupMessage g)
    {
        if (GroupCaptionFields.sendOn && (g != null) && (g.direction == 1))
        {
            return GroupCaptionFields.begin(g, begin, VERSION_V1);
        }
        return withPictureTail(begin, g);
    }

    /**
     * KHANDAQ (task 24, D1, docs/LARGE-FILES.md section 11.3): the BEGIN of a photo or a video of ours with the tail
     * made from its picture, the first time on the worker that sends it and kept for every BEGIN of it after; a file,
     * and one whose picture cannot be read, goes without one.
     */
    static byte[] withPictureTail(final byte[] begin, final GroupMessage g)
    {
        if (g == null || LargeFileRules.kindBeforeBytes(g.file_name) == LargeFileRules.TheirFileKind.FILE)
        {
            return begin;
        }
        byte[] tail = BeginTail.ours(g.msg_id_hash);
        if (tail == null)
        {
            final byte[] made = BeginTailPictures.tailOf(g);
            tail = (made == null) ? new byte[0] : made;
            BeginTail.keepOurs(g.msg_id_hash, tail);
        }
        if (tail.length == 0)
        {
            return begin;
        }
        final byte[] out = Arrays.copyOf(begin, begin.length + tail.length);
        System.arraycopy(tail, 0, out, begin.length, tail.length);
        return out;
    }

    /** A CHUNK of a file whose packets carry {@code version} (versionOf). */
    static byte[] buildChunkPacket(final byte[] msgId, final int chunkIndex, final byte[] payload, final int len,
                                   final byte version)
    {
        final ByteBuffer buf = ByteBuffer.allocate(FILE_CHUNK_HEADER + len).order(ByteOrder.BIG_ENDIAN);
        putMagic(buf, version);
        buf.put(PKT_FILE_CHUNK);
        buf.put(msgId, 0, Math.min(32, msgId.length));
        if (msgId.length < 32)
        {
            for (int i = msgId.length; i < 32; i++)
            {
                buf.put((byte) 0);
            }
        }
        buf.putInt(chunkIndex);
        buf.putInt(len);
        buf.put(payload, 0, len);
        return buf.array();
    }

    private static void putMagic(final ByteBuffer buf)
    {
        putMagic(buf, VERSION_V1);
    }

    private static void putMagic(final ByteBuffer buf, final byte version)
    {
        buf.put((byte) 0x66);
        buf.put((byte) 0x77);
        buf.put((byte) 0x88);
        buf.put((byte) 0x11);
        buf.put((byte) 0x34);
        buf.put((byte) 0x35);
        buf.put(version);
    }

    private static void putFilename(final ByteBuffer buf, final byte[] fileName)
    {
        byte[] fn = fileName;
        if (fn.length > 255)
        {
            fn = Arrays.copyOf(fn, 255);
        }
        buf.put(fn);
        for (int i = fn.length; i < 255; i++)
        {
            buf.put((byte) 0);
        }
    }

    private static String utf8Filename(final byte[] data, final int offset, final int maxLen)
    {
        int end = offset;
        while (end < offset + maxLen && data[end] != 0)
        {
            end++;
        }
        return new String(data, offset, end - offset, StandardCharsets.UTF_8);
    }

    private static long readU64Be(final byte[] data, final int offset)
    {
        long v = 0;
        for (int i = 0; i < 8; i++)
        {
            v = (v << 8) | (data[offset + i] & 0xffL);
        }
        return v;
    }

    private static int readU32Be(final byte[] data, final int offset)
    {
        return ((data[offset] & 0xff) << 24) | ((data[offset + 1] & 0xff) << 16)
                | ((data[offset + 2] & 0xff) << 8) | (data[offset + 3] & 0xff);
    }

    private static boolean isSelfGroupPeer(final long groupNumber, final long peerId)
    {
        try
        {
            return tox_group_self_get_peer_id(groupNumber) == peerId;
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    private static String assemblyKey(final long groupNumber, final byte[] msgId)
    {
        return groupNumber + ":" + bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
    }

    /**
     * KHANDAQ: a chunked group send needs BOTH the group CONNECTED and at least one ONLINE peer to
     * receive the custom packets. Returns true once both hold (within timeout), nudging a reconnect
     * while it waits. Used to gate large media so a video can't be pushed into a group that looks
     * open in the UI but has no transport / no peers (which previously stalled at 0% → Upload Failed).
     */
    static boolean waitForGroupSendReady(final long groupNum, final GroupMessage g, final long timeoutMs)
    {
        final int connected = TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
        final long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline)
        {
            if (g != null && HelperGroup.is_ngc_send_cancelled(g.group_identifier, g.msg_id_hash))
            {
                return false;
            }
            try
            {
                if (tox_group_is_connected(groupNum) == connected
                        && HelperGroup.pickChunkedFileUnicastPeerIds(groupNum).length > 0)
                {
                    return true;
                }
            }
            catch (Exception ignored)
            {
            }
            TrifaToxService.wakeup_tox_thread();
            if (g != null && g.group_identifier != null)
            {
                maybeReconnectIfDisconnected(groupNum, g);
            }
            try
            {
                Thread.sleep(500L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        try
        {
            return tox_group_is_connected(groupNum) == connected
                    && HelperGroup.pickChunkedFileUnicastPeerIds(groupNum).length > 0;
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** Wait until a specific peer has direct or relay transport (required for private custom packets). */
    static boolean waitForPeerOnline(final long groupNum, final long peerId, final long timeoutMs)
    {
        if (groupNum < 0 || peerId < 0)
        {
            return false;
        }
        final long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline)
        {
            try
            {
                if (HelperGroup.is_group_peer_online(tox_group_peer_get_connection_status(groupNum, peerId)))
                {
                    return true;
                }
            }
            catch (Exception ignored)
            {
            }
            TrifaToxService.wakeup_tox_thread();
            HelperGroup.send_ngch_keepalive_packet(groupNum, peerId);
            try
            {
                Thread.sleep(500L);
            }
            catch (InterruptedException e)
            {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try
        {
            return HelperGroup.is_group_peer_online(tox_group_peer_get_connection_status(groupNum, peerId));
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): a member stopped a file it gets from us (STOP, to us
     * alone, MainActivity's callback of private packets): our sends of it, the own send of our file and a send to that
     * member, send that member no more of it (PeerSendTargets.dropStopped) until it asks for it again (askedAgain). A
     * STOP of a file with no send of ours going is not kept: any member can name any file.
     */
    static void handleIncomingStop(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        final byte[] msgId = LargeFileRules.stopFileId(data, length);
        if ((msgId == null) || isSelfGroupPeer(groupNumber, peerId))
        {
            return;
        }
        final String groupIdRaw = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
        final String member = peerPubkeyOf(groupNumber, peerId);
        if ((groupIdRaw == null) || (member == null))
        {
            return;
        }
        final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
        final String fileKey = beginResendKey(groupIdRaw, msgIdHex);
        if (!inflightOwnSends.contains(fileKey) && !inflightServes.contains(fileKey)
            && !SERVES.has(fileKey + ":" + peerId))
        {
            HelperGeneric.logI(TAG, "stop:no send of it here peer=" + peerId + " msg=" + msgIdHex.substring(0, 8));
            return;
        }
        if (STOPS.stop(fileKey, member))
        {
            HelperGeneric.logI(TAG, "stop:the member stopped it peer=" + peerId + " msg=" + msgIdHex.substring(0, 8));
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member asks for a file (01 14, or 02 54 for a member's file we
     * hold): a STOP of it from that member goes, and our sends of it go to that member again.
     */
    private static void askedAgain(final long groupNumber, final String groupId, final String msgIdHex,
                                   final long peerId)
    {
        if ((groupId != null) && (msgIdHex != null)
            && STOPS.asks(beginResendKey(groupId, msgIdHex), peerPubkeyOf(groupNumber, peerId)))
        {
            HelperGeneric.logI(TAG, "stop:asked for again peer=" + peerId + " msg=" + msgIdHex.substring(0, 8));
        }
    }

    /** KHANDAQ (MED-16): as above, for a member's file we hold that a member asked for (serveTheirFile). */
    private static void askedAgain(final GroupMessage g, final long peerId)
    {
        if ((g.group_identifier != null) && (g.msg_id_hash != null))
        {
            askedAgain(tox_group_by_groupid__wrapper(g.group_identifier), g.group_identifier, g.msg_id_hash, peerId);
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member's file stopped here before all of it came: on Cancel or
     * Decline, as its row is deleted here, on Delete for me, or given up after a minute of silence of its sender. The
     * members that send it are told so, each alone and once (STOP, in the version of the file): its author, and the
     * member its bytes come from when that is another (a row of the history). A member away is not told: its next
     * BEGIN of the file is answered (answerStopped). A file here whole, a file of ours and any other row tell nothing.
     */
    static void tellSendersStopped(final GroupMessage m)
    {
        if ((m == null) || (m.direction != 0)
            || (m.TRIFA_MESSAGE_TYPE != TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
            || (m.group_identifier == null) || (m.msg_id_hash == null) || isGroupMessageMediaReady(m, null))
        {
            return;
        }
        final long groupNum = tox_group_by_groupid__wrapper(m.group_identifier);
        if (groupNum < 0)
        {
            return;
        }
        final IncomingAssembly asm = incomingAssemblyOf(m.group_identifier, m.msg_id_hash);
        tellStopped(groupNum, m.msg_id_hash, versionOf((asm != null) ? asm.totalSize : m.filesize),
                    m.tox_group_peer_pubkey, (asm != null) ? asm.senderPubkey : null);
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a BEGIN of a file stopped or deleted here, or of one of more
     * than one chunk that waits for a tap: its sender is told that the file stopped here, once in
     * NgcFileStops.ANSWER_GAP_MS for the file and the sender. The sender keeps a STOP only in memory, and sends the
     * file again after a restart or once a member it waited for is back.
     */
    private static void answerStopped(final long groupNumber, final String groupId, final String msgIdHex,
                                      final byte version, final String senderKey)
    {
        if ((senderKey != null) && STOPS.mayAnswer(beginResendKey(groupId, msgIdHex), senderKey, nowMs()))
        {
            tellStopped(groupNumber, msgIdHex, version, senderKey);
        }
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md sections 3 and 5): the STOP of the file to each member of {@code keys} in
     * the group now, once each, never to us; as the private packets of a request go (sendFileRequestPrivately).
     */
    private static void tellStopped(final long groupNum, final String msgIdHex, final byte version,
                                    final String... keys)
    {
        try
        {
            final byte[] msgId = hex_to_bytes(msgIdHex);
            if ((msgId == null) || (msgId.length != 32))
            {
                return;
            }
            final byte[][] stop = {LargeFileRules.stopPacket(version, msgId)};
            final java.util.Set<String> told = new java.util.HashSet<>();
            for (final String key : keys)
            {
                if (!isRealPubkey(key) || !told.add(key.toUpperCase(Locale.ROOT)))
                {
                    continue;
                }
                final long peer = tox_group_peer_by_public_key(groupNum, key.toUpperCase(Locale.ROOT));
                if ((peer < 0L) || isSelfGroupPeer(groupNum, peer))
                {
                    continue;
                }
                HelperGeneric.logI(TAG, "stop:told peer=" + peer + " msg=" + msgIdHex.substring(0, 8) + " v"
                        + version);
                sendFileRequestPrivately(groupNum, peer, stop, msgIdHex);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "stop:EE:" + e.getMessage());
        }
    }

    static void handleIncomingFileRequest(final long groupNumber, final long peerId, final byte[] data, final int length)
    {
        if (length < FILE_REQUEST_HEADER || data[7] != PKT_FILE_REQUEST)
        {
            return;
        }

        if (isSelfGroupPeer(groupNumber, peerId))
        {
            return;
        }

        try
        {
            final byte[] msgId = Arrays.copyOfRange(data, 8, 40);
            final String msgIdHex = bytebuffer_to_hexstring(ByteBuffer.wrap(msgId), true);
            final String groupIdRaw = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            if (groupIdRaw == null)
            {
                return;
            }
            final String groupId = groupIdRaw.toLowerCase(Locale.ROOT);
            final GroupMessage outgoing = HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHex);
            if (outgoing == null || outgoing.direction != 1)
            {
                return;
            }

            final String selfPubkey = MainActivity.tox_group_self_get_public_key(groupNumber).toUpperCase(Locale.ROOT);
            if (outgoing.tox_group_peer_pubkey == null
                    || !selfPubkey.equalsIgnoreCase(outgoing.tox_group_peer_pubkey))
            {
                return;
            }

            // KHANDAQ (audit2 #5): the outgoing row survives a cancel (we only stop sending, we do not
            // delete the message), so a remote FILE_REQUEST could resurrect a cancelled file. The
            // cancellation is persisted, hence this also holds on the first request after a restart.
            // Non-cancelled files are untouched — the NACK/retry path below still runs normally.
            if (HelperGroup.is_ngc_send_cancelled(groupId, msgIdHex))
            {
                HelperGeneric.logI(TAG, "handleFileRequest:cancelled msg=" + msgIdHex.substring(0, 8));
                return;
            }

            // KHANDAQ (task 14): a request carries the version of the file it asks for (versionOf).
            if (data[6] != versionOf(outgoing.filesize))
            {
                HelperGeneric.logI(TAG, "handleFileRequest:version " + data[6] + " msg=" + msgIdHex.substring(0, 8));
                return;
            }
            // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/NETWORK.md rule 74): in a
            // private group, a file newer than the rule goes only to a member first seen there before it and not
            // banned, as a 02 54 of it does; a file of v2 by the time its row was sent.
            if (!GroupFileHolderServe.authorServes(groupNumber, peerId, groupId, outgoing))
            {
                HelperGeneric.logI(TAG, "handleFileRequest:private group, not served msg=" + msgIdHex.substring(0, 8));
                return;
            }
            // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member that stopped the file asks for it again: our
            // sends of it go to that member again, the own send from its next packet with its BEGIN, whatever becomes
            // of this request below (deferred while the own send goes, or throttled).
            askedAgain(groupNumber, groupId, msgIdHex, peerId);
            final boolean[] wanted = parseWantedChunks(data, length, outgoing.filesize);
            final long now = System.currentTimeMillis();

            if (wanted == null)
            {
                // Legacy FULL resend — wasteful; gate behind user-send priority + global throttle.
                if (activeUserSends.get() > 0)
                {
                    HelperGeneric.logI(TAG, "handleFileRequest:defer (user send active) msg="
                            + msgIdHex.substring(0, 8));
                    return;
                }
                if (now - lastResendServiceTs.get() < RESEND_SERVICE_THROTTLE_MS)
                {
                    HelperGeneric.logI(TAG, "handleFileRequest:throttle msg=" + msgIdHex.substring(0, 8));
                    return;
                }
                lastResendServiceTs.set(now);
            }
            // A selective NACK (wanted != null) — targeted & cheap — must NOT be starved by the background full-resend
            // flood. KHANDAQ (0.2.57): nor dropped by a cooldown: it merges into the requester's resend of the file
            // while that one is queued or running (enqueueChunkedSend). The cooldown of 2.5 s per file dropped the
            // packets of a request after its first, and an iPhone's repeat that came less than 2.5 s after the one
            // before (it asks every 2.5 s, with 0.5 s of timer leeway).

            HelperGeneric.logI(TAG, "handleFileRequest:resend group=" + groupId + " msg=" + msgIdHex.substring(0, 8)
                    + " requester_peer=" + peerId + (wanted != null ? " selective" : " full"));
            // KHANDAQ (0.2.56): serving one member leaves the file's own state alone. The failed mark and the start
            // of a transfer were set here, so a file that had gone showed as going at 0 % again, and with no
            // progress from the selective resend, as not sent 30 s later; and the full resend cleared the resume
            // point of the file's own send.
            if (wanted != null)
            {
                sendGroupFileChunkedSelective(outgoing, peerId, wanted);
            }
            else
            {
                sendGroupFileChunked(outgoing, peerId);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "handleFileRequest:EE:" + e.getMessage());
        }
    }

    static void sendFileResendRequest(final GroupMessage message)
    {
        if (message == null || message.group_identifier == null || message.msg_id_hash == null)
        {
            return;
        }
        // KHANDAQ (X-5, docs/LARGE-FILES.md section 2): a file of one packet is asked for once the person tapped it.
        // KHANDAQ (GRP-28, docs/LARGE-FILES.md section 5): and once its BEGIN is here (an assembly receives it): it
        // asks for its one chunk as a file of chunks asks for those it misses.
        if (!shouldUseChunkedTransfer(message.filesize)
            && !HelperGroup.is_ngc_manual_download_requested(message.group_identifier, message.msg_id_hash)
            && !hasIncomingAssembly(message.group_identifier, message.msg_id_hash))
        {
            return;
        }
        if (isReceiveAlreadyComplete(message.group_identifier, message.msg_id_hash))
        {
            return;
        }
        if (hasIncomingAssemblyInProgress(message.group_identifier, message.msg_id_hash))
        {
            return;
        }

        // KHANDAQ (0.2.56, task 14): a file asks NgcFileNackBudget.MAX_REQUESTS times at most in 10 minutes without a
        // missing chunk coming, MIN_GAP_MS (the 4 s this gap always was) apart. It asked every few seconds for as long
        // as its sender was online, with no end.
        final String nackKey = receiveDoneKey(message.group_identifier, message.msg_id_hash);
        if (!NACKS.takeRequest(nackKey, nowMs()))
        {
            return;
        }
        if ((NACKS.requestsTaken(nackKey) % NgcFileNackBudget.MAX_REQUESTS) == 0)
        {
            HelperGeneric.logI(TAG, "sendFileResendRequest:" + NACKS.requestsTaken(nackKey)
                    + " requests so far msg=" + message.msg_id_hash.substring(0, 8));
        }

        try
        {
            final long groupNum = tox_group_by_groupid__wrapper(message.group_identifier);
            if (groupNum < 0)
            {
                return;
            }

            byte[] msgId = hex_to_bytes(message.msg_id_hash);
            if (msgId.length != 32)
            {
                final byte[] fixed = new byte[32];
                System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
                msgId = fixed;
            }

            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a row of the history that keeps
            // its author's signature asks its source alone (askSource), never the whole group nor each member (#126).
            if (GroupFileSources.sourced(message))
            {
                askSource(groupNum, message, msgId);
                TrifaToxService.wakeup_tox_thread();
                return;
            }

            final int totalChunks = (int) LargeFileRules.chunks(message.filesize);
            // KHANDAQ (0.2.57): the chunks it misses go as a list, the layout every client reads, in as many packets as
            // it takes (buildListedFileRequestPackets). Without an assembly yet it asks for the whole file, as before.
            final int[] missing = missingChunkIndices(groupNum, msgId);
            final byte version = versionOf(message.filesize);
            final byte[][] requestPkts = (missing != null)
                                         ? buildListedFileRequestPackets(msgId, missing, version)
                                         : new byte[][]{buildFileRequestPacket(msgId, totalChunks, null, version)};
            if (missing != null)
            {
                HelperGeneric.logI(TAG, "sendFileResendRequest:nack msg=" + message.msg_id_hash.substring(0, 8)
                        + " missing=" + missing.length + "/" + totalChunks + " packets=" + requestPkts.length);
                if (requestPkts.length == 0)
                {
                    return;
                }
            }
            long senderPeerId = -1L;
            if (message.tox_group_peer_pubkey != null && !message.tox_group_peer_pubkey.isEmpty())
            {
                try
                {
                    senderPeerId = tox_group_peer_by_public_key(groupNum,
                            message.tox_group_peer_pubkey.toUpperCase(Locale.ROOT));
                }
                catch (Exception ignored)
                {
                }
            }

            int okCount = 0;
            if (senderPeerId >= 0L)
            {
                // KHANDAQ (#126): do NOT gate on is_group_peer_online — NGC status reads NONE for reachable
                // peers and would suppress the one correct lossless recovery target (the actual sender). The
                // private-send return code is the real reachability signal.
                waitForPeerOnline(groupNum, senderPeerId, 2000L);
                if (sendFileRequestPrivately(groupNum, senderPeerId, requestPkts, message.msg_id_hash) > 0)
                {
                    okCount++;
                }
            }

            // KHANDAQ (#126): only spray other peers when the sender-targeted send failed — non-senders ignore
            // a sprayed NACK anyway (self-pubkey check in handleIncomingFileRequest), so spraying on success is
            // pure transport waste during the flapping scenario.
            if (okCount == 0)
            {
                final long[] onlinePeers = HelperGroup.pickChunkedFileUnicastPeerIds(groupNum);
                for (final long peerId : onlinePeers)
                {
                    if (peerId == senderPeerId)
                    {
                        continue;
                    }
                    waitForPeerOnline(groupNum, peerId, 2000L);
                    if (sendFileRequestPrivately(groupNum, peerId, requestPkts, message.msg_id_hash) > 0)
                    {
                        okCount++;
                    }
                }
            }

            if (okCount == 0)
            {
                int sent = 0;
                int res = 0;
                for (final byte[] pkt : requestPkts)
                {
                    res = tox_group_send_custom_packet(groupNum, 1, pkt, pkt.length);
                    if (!HelperGroup.is_ngc_custom_packet_send_ok(res))
                    {
                        break;
                    }
                    sent++;
                }
                HelperGeneric.logI(TAG, "sendFileResendRequest:broadcast msg=" + message.msg_id_hash.substring(0, 8)
                        + " packets=" + sent + "/" + requestPkts.length + " res=" + res);
            }
            TrifaToxService.wakeup_tox_thread();
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sendFileResendRequest:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the request of a row of the history that
     * keeps its author's signature, to its source alone (GroupFileSources.pick): 01 14 to its author, 02 54 to a member
     * that holds it; the whole file first, then the chunks still missing. Bytes another source sent go first: all of a
     * file's bytes come from one, so that bytes with another hash name the member that sent them. With no source left
     * nothing is asked: the file stops until a tap or a source that comes.
     */
    private static void askSource(final long groupNum, final GroupMessage message, final byte[] msgId)
    {
        final String groupId = message.group_identifier.toLowerCase(Locale.ROOT);
        final String shortId = message.msg_id_hash.substring(0, Math.min(8, message.msg_id_hash.length()));
        final String source = GroupFileSources.pick(message, sourceInGroup(groupId), nowMs());
        if (source == null)
        {
            HelperGeneric.logI(TAG, "sendFileResendRequest:no source left msg=" + shortId);
            return;
        }
        final String assemblyKey = assemblyKey(groupNum, msgId);
        if (GroupFileSources.otherBytes(message, source))
        {
            IncomingAssembly other = assemblies.get(assemblyKey);
            if (other == null)
            {
                other = restoreAssemblyFromMessage(groupNum, groupId, msgId, message);
            }
            if (other != null)
            {
                restartAssembly(other);
            }
            assemblies.remove(assemblyKey);
            dropOrphanList(assemblyKey);
            GroupFileSources.bytesDropped(message);
        }
        final IncomingAssembly asm = assemblies.get(assemblyKey);
        final int[] missing = missingChunkIndices(groupNum, msgId);
        final boolean author = source.equalsIgnoreCase(message.tox_group_peer_pubkey);
        // The first request to a source asks for the whole file: its BEGIN, then its chunks.
        final boolean whole = (asm == null) || (missing == null) || (asm.receivedCount == 0)
                              || !source.equalsIgnoreCase(asm.senderPubkey);
        final byte[][] packets;
        if (whole)
        {
            packets = new byte[][]{author ? buildFileRequestPacket(msgId, 0, null, VERSION_V1)
                                          : GroupFileHolderRequest.packet(msgId, GroupFileHolderRequest.WHOLE)};
        }
        else
        {
            packets = author ? buildListedFileRequestPackets(msgId, missing, VERSION_V1)
                             : GroupFileHolderRequest.packets(msgId, missing);
        }
        if (packets.length == 0 || packets[0] == null)
        {
            return;
        }
        long peerId = -1L;
        try
        {
            peerId = tox_group_peer_by_public_key(groupNum, source.toUpperCase(Locale.ROOT));
        }
        catch (Exception ignored)
        {
        }
        if (peerId < 0L)
        {
            HelperGeneric.logI(TAG, "sendFileResendRequest:source not in the group msg=" + shortId);
            return;
        }
        HelperGeneric.logI(TAG, "sendFileResendRequest:source msg=" + shortId + (author ? " author" : " holder")
                                + (whole ? " whole" : " missing=" + missing.length));
        waitForPeerOnline(groupNum, peerId, 2000L);
        sendFileRequestPrivately(groupNum, peerId, packets, message.msg_id_hash);
    }

    /**
     * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the source of a row of the history that
     * keeps its author's signature sent nothing for a minute and gives way to the next, which is asked with all the
     * requests of a file that starts. False when the row has no sources or none is left: it is given up as any file.
     */
    static boolean askNextSource(final GroupMessage m)
    {
        if (!GroupFileSources.sourced(m))
        {
            return false;
        }
        GroupFileSources.silent(m);
        if (!GroupFileSources.hasSource(m, sourceInGroup(m.group_identifier), nowMs()))
        {
            return false;
        }
        NACKS.restart(receiveDoneKey(m.group_identifier, m.msg_id_hash));
        sendFileResendRequest(m);
        return true;
    }

    /** KHANDAQ (task 41, section 12 rule 6): whether a source of a file of the group is in it now. */
    static Predicate<String> sourceInGroup(final String groupId)
    {
        return key -> HelperGroup.is_group_peer_key_online(groupId, key);
    }

    /**
     * KHANDAQ (0.2.57): the packets of one request to one member, in their order, until toxcore refuses one (its send
     * array for the member is full). Returns how many went. KHANDAQ (MED-16): and the STOP of a file (tellStopped).
     */
    private static int sendFileRequestPrivately(final long groupNum, final long peerId, final byte[][] packets,
                                                final String msgIdHash)
    {
        int sent = 0;
        int res = 0;
        for (final byte[] pkt : packets)
        {
            res = tox_group_send_custom_private_packet(groupNum, peerId, 1, pkt, pkt.length);
            if (!HelperGroup.is_ngc_custom_packet_send_ok(res))
            {
                break;
            }
            sent++;
        }
        HelperGeneric.logI(TAG, "sendFileResendRequest:private msg=" + msgIdHash.substring(0, 8) + " peer=" + peerId
                + " packets=" + sent + "/" + packets.length + " res=" + res);
        return sent;
    }

    /**
     * Android's request layout up to 0.2.56, still read from the members that run it (parseWantedChunks). KHANDAQ
     * (0.2.57): sent only without a bitmap now, as the request for the whole file; the missing chunks go as a list
     * (buildListedFileRequestPackets).
     *
     * @param totalChunks    total chunk count (only meaningful when {@code missingBitmap != null})
     * @param missingBitmap  bit {@code i} set ⇒ chunk {@code i} still missing; {@code null} ⇒ legacy full request
     */
    static byte[] buildFileRequestPacket(final byte[] msgId, final int totalChunks, final byte[] missingBitmap)
    {
        return buildFileRequestPacket(msgId, totalChunks, missingBitmap, VERSION_V1);
    }

    /** A REQUEST of a file whose packets carry {@code version} (versionOf). */
    static byte[] buildFileRequestPacket(final byte[] msgId, final int totalChunks, final byte[] missingBitmap,
                                         final byte version)
    {
        final int bmLen = (missingBitmap != null) ? missingBitmap.length : 0;
        final ByteBuffer buf = ByteBuffer.allocate(FILE_REQUEST_HEADER + bmLen).order(ByteOrder.BIG_ENDIAN);
        putMagic(buf, version);
        buf.put(PKT_FILE_REQUEST);
        buf.put(msgId, 0, Math.min(32, msgId.length));
        if (msgId.length < 32)
        {
            for (int i = msgId.length; i < 32; i++)
            {
                buf.put((byte) 0);
            }
        }
        buf.putInt(bmLen > 0 ? totalChunks : 0);
        if (bmLen > 0)
        {
            buf.put(missingBitmap);
        }
        return buf.array();
    }

    /**
     * KHANDAQ (0.2.57): a request for the chunks {@code missing} lists, in the layout every client reads
     * (parseListedChunks; iOS since 0.2.56, which reads no other, and the desktop from 0.2.57): after the msg id a count
     * n, then n chunk indices, u32 big-endian each, so that a packet is FILE_REQUEST_HEADER + 4 n bytes. One packet per
     * FILE_REQUEST_MAX_LISTED_CHUNKS indices, in their order; none when nothing is missing. Android asked with a bitmap
     * (buildFileRequestPacket), which an iPhone read as a list as long as the file's chunk count, found too short, and
     * dropped.
     */
    static byte[][] buildListedFileRequestPackets(final byte[] msgId, final int[] missing)
    {
        return buildListedFileRequestPackets(msgId, missing, VERSION_V1);
    }

    /** The listed REQUESTs of a file whose packets carry {@code version} (versionOf). */
    static byte[][] buildListedFileRequestPackets(final byte[] msgId, final int[] missing, final byte version)
    {
        final int perPacket = FILE_REQUEST_MAX_LISTED_CHUNKS;
        final byte[][] packets = new byte[(missing.length + perPacket - 1) / perPacket][];
        for (int p = 0; p < packets.length; p++)
        {
            final int from = p * perPacket;
            final int n = Math.min(perPacket, missing.length - from);
            final ByteBuffer buf = ByteBuffer.allocate(FILE_REQUEST_HEADER + 4 * n).order(ByteOrder.BIG_ENDIAN);
            putMagic(buf, version);
            buf.put(PKT_FILE_REQUEST);
            buf.put(msgId, 0, Math.min(32, msgId.length));
            for (int i = msgId.length; i < 32; i++)
            {
                buf.put((byte) 0);
            }
            buf.putInt(n);
            for (int k = 0; k < n; k++)
            {
                buf.putInt(missing[from + k]);
            }
            packets[p] = buf.array();
        }
        return packets;
    }

    /** @return the chunks still missing, in ascending order, or {@code null} when no assembly exists yet. */
    private static int[] missingChunkIndices(final long groupNum, final byte[] msgId)
    {
        final IncomingAssembly asm = assemblies.get(assemblyKey(groupNum, msgId));
        if (asm == null || asm.received == null || asm.totalChunks < 1)
        {
            return null;
        }
        final boolean[] received = asm.received;
        final int total = Math.min(asm.totalChunks, received.length);
        int count = 0;
        for (int i = 0; i < total; i++)
        {
            if (!received[i])
            {
                count++;
            }
        }
        final int[] missing = new int[count];
        int k = 0;
        for (int i = 0; (i < total) && (k < count); i++)
        {
            if (!received[i])
            {
                missing[k++] = i;
            }
        }
        return (k == count) ? missing : Arrays.copyOf(missing, k);
    }

    /**
     * Parses a FILE_REQUEST into per-chunk wanted[] (true ⇒ send); null ⇒ legacy full request. After the msg id comes
     * the layout of an Android up to 0.2.56, the file's chunk count (u32) and a bitmap of the missing chunks, or the
     * list of them that iOS sends, and Android since 0.2.57 (parseListedChunks).
     */
    static boolean[] parseWantedChunks(final byte[] data, final int length, final long fileSize)
    {
        if (length <= FILE_REQUEST_HEADER)
        {
            return null;
        }
        try
        {
            final int expectedTotal = (int) ((fileSize + CHUNK_PAYLOAD_MAX - 1) / CHUNK_PAYLOAD_MAX);
            final boolean[] listed = parseListedChunks(data, length, expectedTotal);
            if (listed != null)
            {
                return listed;
            }
            final int total = readU32Be(data, 40);
            if (total < 1 || total != expectedTotal)
            {
                return null;
            }
            if ((length - FILE_REQUEST_HEADER) < (total + 7) / 8)
            {
                return null;
            }
            final boolean[] wanted = new boolean[total];
            for (int i = 0; i < total; i++)
            {
                if ((data[FILE_REQUEST_HEADER + (i >> 3)] & (1 << (i & 7))) != 0)
                {
                    wanted[i] = true;
                }
            }
            return wanted;
        }
        catch (Exception e)
        {
            return null;
        }
    }

    /**
     * KHANDAQ (0.2.56): the request of an iPhone (OCTNgcGroupFileTransfer sendNackForAssembly) lists the chunks it
     * misses: after the msg id a count n (u32, 1 to FILE_REQUEST_MAX_LISTED_CHUNKS), then n chunk indices (u32 each,
     * big-endian), and the packet ends there. Android read the count as the file's chunk count, found it was not, and
     * took the request for a full one: dropped while one of our files went, else the whole file again from its first
     * chunk at the pace. The iPhone ignores the chunks it has, counts that as silence, and gives the file up after a
     * minute of it. Indices beyond the file are left out. The bitmap request of an Android up to 0.2.56 never has
     * this length: its bitmap of n chunks is (n + 7) / 8 bytes, not 4 n. KHANDAQ (0.2.57): Android asks in this layout
     * too (buildListedFileRequestPackets). Null when the packet is not of this layout.
     */
    private static boolean[] parseListedChunks(final byte[] data, final int length, final int expectedTotal)
    {
        final int n = readU32Be(data, 40);
        if (n < 1 || n > FILE_REQUEST_MAX_LISTED_CHUNKS || length != FILE_REQUEST_HEADER + 4 * n)
        {
            return null;
        }
        final boolean[] wanted = new boolean[Math.max(0, expectedTotal)];
        for (int k = 0; k < n; k++)
        {
            final long idx = readU32Be(data, FILE_REQUEST_HEADER + 4 * k) & 0xffffffffL;
            if (idx < wanted.length)
            {
                wanted[(int) idx] = true;
            }
        }
        return wanted;
    }

    /**
     * Resend only the chunks the receiver marked missing — avoids re-streaming the whole file each retry. KHANDAQ
     * (0.2.56): at the pace, like every other packet of a group file; it pushed them back to back and gave up at the
     * first refusal (-99) of toxcore's full send array. KHANDAQ (0.2.57): the chunks are those of the member's resend
     * of the file ({@code serveKey}, NgcFileServes), which the member's requests add to while it runs. KHANDAQ
     * (MED-16): they go by {@code memberKey}, the key that peer id named as the member asked. KHANDAQ (GRP-28,
     * section 12 rule 7): and while rule 7 lets the file go to that member, asked before each packet
     * (GroupFileHolderServe.toMember).
     */
    private static void sendGroupFileSelectiveOnWorker(final GroupMessage g, final long targetPeerId,
                                                       final String memberKey, final String serveKey)
    {
        try
        {
            TrifaToxService.wakeup_tox_thread();
            final OutgoingFileSource src = openOutgoingFileSource(g);
            if (src == null || src.size < 1L)
            {
                HelperGeneric.logI(TAG, "send:selective missing file " + g.filename_fullpath);
                return;
            }
            try (InputStream in = src.stream)
            {
                final long fileSize = src.size;
                final long groupNum = tox_group_by_groupid__wrapper(g.group_identifier);
                if (groupNum < 0)
                {
                    return;
                }
                final PeerSendTargets targets = new PeerSendTargets(targetPeerId, memberKey,
                                                                    GroupFileHolderServe.toMember(g));

                byte[] msgId;
                try
                {
                    msgId = hex_to_bytes(g.msg_id_hash);
                }
                catch (Exception e)
                {
                    msgId = new byte[32];
                }
                if (msgId.length != 32)
                {
                    final byte[] fixed = new byte[32];
                    System.arraycopy(msgId, 0, fixed, 0, Math.min(msgId.length, 32));
                    msgId = fixed;
                }

                final int totalChunks = (int) LargeFileRules.chunks(fileSize);
                final byte version = sendVersionOf(fileSize, LargeFileRules.GROUP_V2_SEND);
                final String personal = personalNotice(g, version, groupNum, fileSize);
                final byte[] beginPacket = beginPacketFor(g, msgId, fileSize, totalChunks, version, personal, false);
                if (beginPacket == null)
                {
                    HelperGeneric.logI(TAG, "send:selective no offer for size " + fileSize);
                    return;
                }
                // (Re)send BEGIN so a receiver that lost its assembly can rebuild; existing assemblies dup-skip it.
                final PacedSend send = new PacedSend(groupNum, targets, g, beginPacket, personal);
                if (send.begin() != SEND_OK)
                {
                    HelperGeneric.logI(TAG, "send:selective BEGIN went to nobody peer=" + targetPeerId);
                    return;
                }

                int sent = 0;
                final byte[] readBuf = new byte[CHUNK_PAYLOAD_MAX];
                // The stream stands at the start of chunk "at" and skips to the next chunk asked for. A request that
                // came meanwhile counts for the chunks ahead; one behind is left to the member's next request.
                int at = 0;
                while (true)
                {
                    final int idx = SERVES.takeNext(serveKey, at);
                    if ((idx < 0) || (idx >= totalChunks))
                    {
                        break;
                    }
                    skipFully(in, (long) (idx - at) * CHUNK_PAYLOAD_MAX, readBuf);
                    at = idx + 1;
                    final int toRead = (int) Math.min(CHUNK_PAYLOAD_MAX, fileSize - (long) idx * CHUNK_PAYLOAD_MAX);
                    readFully(in, readBuf, toRead);
                    final int res = send.chunk(buildChunkPacket(msgId, idx, readBuf, toRead, version));
                    if (res != SEND_OK)
                    {
                        HelperGeneric.logI(TAG, "send:selective chunk " + idx + " not sent res=" + res);
                        return;
                    }
                    sent++;
                    TrifaToxService.wakeup_tox_thread();
                }
                HelperGeneric.logI(TAG, "send:selective done sent=" + sent + "/" + totalChunks);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "send:selective:EE:" + e.getMessage());
        }
    }

    private static void readFully(final InputStream in, final byte[] buf, final int n) throws IOException
    {
        int off = 0;
        while (off < n)
        {
            final int r = in.read(buf, off, n - off);
            if (r < 0)
            {
                throw new IOException("EOF at " + off + "/" + n);
            }
            off += r;
        }
    }

    private static void skipFully(final InputStream in, final long n, final byte[] scratch) throws IOException
    {
        long rem = n;
        while (rem > 0)
        {
            final long s = in.skip(rem);
            if (s > 0)
            {
                rem -= s;
                continue;
            }
            final int toRead = (int) Math.min(scratch.length, rem);
            final int r = in.read(scratch, 0, toRead);
            if (r < 0)
            {
                break;
            }
            rem -= r;
        }
    }

    private static String beginResendKey(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + ":" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    private static boolean isGroupTransportConnected(final long groupNum)
    {
        try
        {
            return tox_group_is_connected(groupNum)
                    == TOX_GROUP_CONNECTION_STATUS.TOX_GROUP_CONNECTION_STATUS_CONNECTED.value;
        }
        catch (Exception ignored)
        {
            return false;
        }
    }

    /**
     * Reconnect ONLY when the group is genuinely disconnected, rate-limited per group. {@code tox_group_reconnect}
     * tears down the lossless session (drops in-flight chunks + a 2s stall), so it must never fire on routine
     * send_array backpressure or brief peer flaps mid-transfer — doing so was what stalled large transfers.
     */
    static void maybeReconnectIfDisconnected(final long groupNum, final GroupMessage g)
    {
        if (g == null || g.group_identifier == null)
        {
            return;
        }
        if (isGroupTransportConnected(groupNum))
        {
            return;
        }
        final long now = System.currentTimeMillis();
        final Long last = lastGroupReconnectTs.get(g.group_identifier);
        if (last != null && (now - last) < GROUP_RECONNECT_MIN_INTERVAL_MS)
        {
            return;
        }
        lastGroupReconnectTs.put(g.group_identifier, now);
        HelperGroup.kickstart_group_connection(groupNum, g.group_identifier);
    }

    /** A monotonic clock in milliseconds, for the pace and the budgets (the wall clock can step). */
    static long nowMs()
    {
        return System.nanoTime() / 1_000_000L;
    }

    /** Sleeps; false when the thread was interrupted (its flag set again). */
    static boolean sleepQuietly(final long ms)
    {
        try
        {
            Thread.sleep(ms);
            return true;
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static boolean isStopped(final GroupMessage g)
    {
        return Thread.currentThread().isInterrupted()
               || (g != null && HelperGroup.is_ngc_send_cancelled(g.group_identifier, g.msg_id_hash));
    }

    /**
     * KHANDAQ (0.2.56): waits until the pace lets a packet go (NgcUploadPace); false when the file was stopped
     * meanwhile. The packet's cost is spent by the caller once it went ({@link #spendPace}). 0.2.57: a packet that goes
     * to a member over a relay ({@link #overRelay}) waits for the pace of the relays too.
     */
    static boolean awaitPace(final GroupMessage g, final boolean overRelay)
    {
        while (true)
        {
            final long waitMs;
            synchronized (PACE)
            {
                synchronized (RELAY_PACE)
                {
                    waitMs = NgcUploadPace.msUntilReady(PACE, RELAY_PACE, overRelay, nowMs());
                }
            }
            if (waitMs <= 0L)
            {
                return true;
            }
            if (isStopped(g) || !sleepQuietly(Math.min(waitMs, 50L)))
            {
                return false;
            }
        }
    }

    /**
     * KHANDAQ (0.2.56): a packet of this many bytes went to this many members (NgcUploadPace.cost); 0.2.57: and over
     * a relay, as {@link #awaitPace} was told.
     */
    static void spendPace(final long packetBytes, final int members, final boolean overRelay)
    {
        lastPacketSentMs = System.currentTimeMillis();
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 5): a packet of a file keeps the battery-saving mode from
        // sleeping, and the phone awake while the file goes.
        global_last_activity_for_battery_savings_ts = lastPacketSentMs;
        TransferWakeLock.moved();
        NgcUploadPace.spend(PACE, RELAY_PACE, packetBytes, members, overRelay);
    }

    /**
     * KHANDAQ (PWR-01, inbox #87): when this device last sent a packet of a group file, -1 when it never did. The tox
     * loop's pacer holds its full mode 30 s from it, as from a friend's file data (PowerSignals). Any thread.
     */
    static long lastPacketSentAtMs()
    {
        final long sent = lastPacketSentMs;
        return (sent > 0L) ? sent : -1L;
    }

    /**
     * KHANDAQ (task 15): this device sent a packet of a group file within the stall window. An update waits for it
     * (docs/UPDATES.md section 7); the chunks that land stamp global_last_activity_incoming_ft_ts. Any thread.
     */
    static boolean sending(final long nowMs)
    {
        final long sent = lastPacketSentMs;
        return sent > 0 && nowMs - sent >= 0 && nowMs - sent < INCOMING_PROGRESS_STALL_MS;
    }

    /**
     * KHANDAQ (0.2.57): whether a packet to these members of the group goes to one that toxcore reaches only through a
     * relay (NgcUploadPace.overRelay). A private packet asks about its member alone.
     */
    static boolean overRelay(final long groupNum, final long... peerIds)
    {
        final long selfPeerId = tox_group_self_get_peer_id(groupNum);
        return NgcUploadPace.overRelay(peerIds, selfPeerId,
                                       peerId -> tox_group_peer_get_connection_status(groupNum, peerId));
    }

    /**
     * KHANDAQ (0.2.56): the group at a number (its id, or null when the number names no group) is still the file's
     * group. toxcore gives the lowest free number to the next group joined or created, so a number names another group
     * once its group is left.
     */
    static boolean isGroupOfFile(final String fileGroupId, final String groupIdAtNumber)
    {
        return fileGroupId != null && groupIdAtNumber != null && fileGroupId.equalsIgnoreCase(groupIdAtNumber);
    }

    /**
     * KHANDAQ (0.2.56): the packets of one file to its members, at the pace. A member that comes while the file goes
     * gets the BEGIN before its next chunk: a receiver keeps chunks only for a file whose BEGIN it has (others are
     * dropped after a minute), and with the BEGIN it asks for the chunks it missed. A member that leaves and comes
     * back gets the BEGIN again.
     */
    private static final class PacedSend
    {
        private final long groupNum;
        private final PeerSendTargets targets;
        private final GroupMessage g;
        private final byte[] beginPkt;
        /** KHANDAQ (MED-16): the file by its group and message, as its STOPs are kept (STOPS). */
        private final String fileKey;
        /** The members that took the BEGIN. */
        private final java.util.Set<Long> begun = new java.util.HashSet<>();
        private int refusals = 0;
        /** KHANDAQ (0.2.57): the last packet went to a member over a relay (overRelay); logged when it changes. */
        private boolean relayed = false;
        /**
         * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 2): our signature of the file (02 52),
         * right after each BEGIN, to the member it went to; made before the first BEGIN, none for a file of v2.
         */
        private byte[] fileSignature;
        /**
         * KHANDAQ (GRP-28, section 12 rule 7): the notice that goes right after each BEGIN, to the member it went to
         * alone (personalNotice); null when none does.
         */
        private final String notice;

        PacedSend(final long groupNum, final PeerSendTargets targets, final GroupMessage g, final byte[] beginPkt,
                  final String notice)
        {
            this.groupNum = groupNum;
            this.targets = targets;
            this.g = g;
            this.beginPkt = beginPkt;
            this.fileKey = beginResendKey(g.group_identifier, g.msg_id_hash);
            this.notice = notice;
        }

        int begin()
        {
            fileSignature = GroupFileSignature.forOurBegin(g, beginPkt);
            return send(beginPkt, true);
        }

        int chunk(final byte[] chunkPkt)
        {
            return send(chunkPkt, false);
        }

        /**
         * SEND_OK once the packet went to at least one member; SEND_NO_MEMBER when the group had nobody to send to
         * for NO_MEMBER_GRACE_MS, or every member refused it for REFUSED_LIMIT_MS, or its number is no longer the
         * file's group; SEND_STOPPED on a cancel; SEND_ALL_STOPPED once every member it was to go to stopped the file.
         * Refusals are toxcore's send array, full until the member acknowledges what it has: they are waited out.
         */
        private int send(final byte[] pkt, final boolean isBegin)
        {
            long nobodySinceMs = -1L;
            long refusedSinceMs = -1L;
            int attempt = 0;
            while (true)
            {
                if (isStopped(g))
                {
                    return SEND_STOPPED;
                }
                // KHANDAQ (0.2.56): groupNum is the number the file's group had when the send began. A group left
                // meanwhile frees it, toxcore gives it to the next group joined or created, and the members of that
                // group would get the BEGIN and the chunks: the BEGIN names no group. The file waits for its own group
                // instead, found again by its id.
                if (!isGroupOfFile(g.group_identifier, HelperGroup.tox_group_by_groupnum__wrapper(groupNum)))
                {
                    HelperGeneric.logI(TAG, "send:group number " + groupNum + " is no longer the file's group msg="
                            + g.msg_id_hash.substring(0, 8));
                    return SEND_NO_MEMBER;
                }
                targets.refreshOnlinePeers(groupNum);
                // KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a member that stopped the file gets no more of it,
                // and its BEGIN again once it asks for it again (keepBegunOfTargets).
                targets.dropStopped(groupNum, fileKey);
                if (targets.allStopped)
                {
                    return SEND_ALL_STOPPED;
                }
                // KHANDAQ (UX-1, NET-01): nobody to send to while our own node is not online either: toxcore counts the
                // members confirmed for up to 58 s after the network goes, and took the packets for nobody. The file
                // waits then, and goes again from its BEGIN once our node is back and the group's peers confirmed
                // (send_group_file, resumeWaitingSends); the desktop stops it at once (Core::groupFileMembers).
                if (!targets.hasPrivatePeer() || !HelperGroup.own_node_online_now())
                {
                    begun.clear();
                    final long now = nowMs();
                    if (nobodySinceMs < 0L)
                    {
                        nobodySinceMs = now;
                    }
                    if ((now - nobodySinceMs) >= NO_MEMBER_GRACE_MS)
                    {
                        return SEND_NO_MEMBER;
                    }
                    TrifaToxService.wakeup_tox_thread();
                    maybeReconnectIfDisconnected(groupNum, g);
                    if (!sleepQuietly(500L))
                    {
                        return SEND_STOPPED;
                    }
                    continue;
                }
                nobodySinceMs = -1L;
                keepBegunOfTargets();
                if (!isBegin && !sendBeginToNewMembers())
                {
                    return SEND_STOPPED;
                }
                // KHANDAQ (0.2.57): a packet that goes to a member over a relay goes at the pace of the relays too.
                final boolean overRelay = overRelay(groupNum, targets.peerIds);
                if (overRelay != relayed)
                {
                    relayed = overRelay;
                    HelperGeneric.logI(TAG, "send:" + (overRelay ? "over a relay" : "direct") + " msg="
                            + g.msg_id_hash.substring(0, 8) + " " + targets.describe());
                }
                if (!awaitPace(g, overRelay))
                {
                    return SEND_STOPPED;
                }
                int took = 0;
                int out = 0;
                for (final long peerId : targets.peerIds)
                {
                    // KHANDAQ (GRP-28, section 12 rule 7): asked again as the pace lets the packet go (goesNow).
                    if (!targets.goesNow(groupNum, peerId))
                    {
                        out++;
                        continue;
                    }
                    final int res = tox_group_send_custom_private_packet(groupNum, peerId, 1, pkt, pkt.length);
                    if (HelperGroup.is_ngc_custom_packet_send_ok(res))
                    {
                        took++;
                        if (isBegin)
                        {
                            begun.add(peerId);
                            GroupFileSignature.toMember(groupNum, peerId, fileSignature);
                            // KHANDAQ (owner, 28.11): the reply the file was sent with follows its BEGIN, to the
                            // member the BEGIN went to.
                            HelperFileReply.sendToMember(groupNum, peerId, g);
                            // KHANDAQ (task 31, docs/AUTO-DELETE.md section 6 rule 2): and its auto-delete end.
                            AutoDeleteGroup.afterFileToMember(groupNum, peerId, g);
                            noticeTo(peerId);
                        }
                    }
                }
                if (took > 0)
                {
                    spendPace(pkt.length, took, overRelay);
                    return SEND_OK;
                }
                if (out > 0)
                {
                    // A member it was to go to is out now: the next round weighs the members again.
                    continue;
                }

                // Every member refused it: their send arrays are full until they acknowledge, or they are gone.
                final long now = nowMs();
                if (refusedSinceMs < 0L)
                {
                    refusedSinceMs = now;
                }
                if ((now - refusedSinceMs) >= REFUSED_LIMIT_MS)
                {
                    return SEND_NO_MEMBER;
                }
                attempt++;
                refusals++;
                if ((refusals & 63) == 1)
                {
                    HelperGeneric.logI(TAG, "send:backpressure refusals=" + refusals + " " + targets.describe());
                }
                TrifaToxService.wakeup_tox_thread();
                if (!sleepQuietly(Math.min(120L, 10L + attempt * 2L)))
                {
                    return SEND_STOPPED;
                }
            }
        }

        /**
         * The notice to the member of {@code peerId} alone, if one goes: right after the BEGIN that went to it and
         * what follows that BEGIN to it, before any chunk.
         */
        private void noticeTo(final long peerId)
        {
            if (notice != null)
            {
                LargeFileOffer.noticeToMember(groupNum, peerId, notice);
            }
        }

        /** A member that left loses its BEGIN: if it comes back, it gets the BEGIN again. */
        private void keepBegunOfTargets()
        {
            final java.util.Set<Long> now = new java.util.HashSet<>();
            for (final long peerId : targets.peerIds)
            {
                now.add(peerId);
            }
            begun.retainAll(now);
        }

        /** The BEGIN to each member that does not have it, one try each; false on a cancel. */
        private boolean sendBeginToNewMembers()
        {
            for (final long peerId : targets.peerIds)
            {
                if (begun.contains(peerId))
                {
                    continue;
                }
                // KHANDAQ (0.2.57): a private packet: over a relay when its member is.
                final boolean overRelay = overRelay(groupNum, peerId);
                if (!awaitPace(g, overRelay))
                {
                    return false;
                }
                if (!targets.goesNow(groupNum, peerId))
                {
                    continue;
                }
                final int res = tox_group_send_custom_private_packet(groupNum, peerId, 1, beginPkt,
                                                                     beginPkt.length);
                if (HelperGroup.is_ngc_custom_packet_send_ok(res))
                {
                    spendPace(beginPkt.length, 1, overRelay);
                    begun.add(peerId);
                    HelperGeneric.logI(TAG, "send:begin to member that came peer=" + peerId);
                    GroupFileSignature.toMember(groupNum, peerId, fileSignature);
                    HelperFileReply.sendToMember(groupNum, peerId, g);
                    AutoDeleteGroup.afterFileToMember(groupNum, peerId, g);
                    noticeTo(peerId);
                }
            }
            return true;
        }
    }

    // ---- KHANDAQ (0.2.56): how our group files stand ----

    private static String stateKey(final String groupId, final String msgIdHash)
    {
        return groupId.toLowerCase(Locale.ROOT) + "|" + msgIdHash.toLowerCase(Locale.ROOT);
    }

    /**
     * KHANDAQ (0.2.56): our file has nobody to go to. It waits for a member (WAITS) instead of being said not sent,
     * and goes again from its BEGIN once its group has one (resumeWaitingSends).
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): after the BEGIN it goes on from the chunk it reached in this
     * run (its resume point, record_ngc_outgoing_chunk_sent), not from its first: a member back with its part asks
     * for what it missed (handleIncomingFileRequest), and so does one that has none of it, from the BEGIN. It went
     * again from its first chunk, and all that its member had came to it a second time before the rest. After a
     * restart of the app it goes on from the place its send kept (keepResumePoint).
     */
    static void waitForMember(final GroupMessage g, final String why)
    {
        if (g == null || g.group_identifier == null || g.msg_id_hash == null)
        {
            return;
        }
        HelperGeneric.logI(TAG, "send:waits for a member (" + why + ") msg=" + g.msg_id_hash.substring(0, 8));
        markOutgoingPending(g.group_identifier, g.msg_id_hash);
        HelperGroup.clear_ngc_file_transfer_progress(g.group_identifier, g.msg_id_hash);
        WAITS.add(g.group_identifier, g.msg_id_hash);
        HelperGroup.refresh_group_file_row(g.group_identifier, g.msg_id_hash);
        // KHANDAQ (0.2.69, group message wakes): that is how a photo or a voice message to a small group whose members
        // are away goes, so the away contacts wake now, as for a text that waits. A file wakes once in a run
        // (PushPreviewSender.OFFERED_FILES): its first offer, when a member is there, wakes nobody again. The files of
        // an earlier run come back by loadPendingSends, not here.
        final long groupNumber = tox_group_by_groupid__wrapper(g.group_identifier);
        if (groupNumber >= 0)
        {
            PushPreviewSender.wakeForGroupFile(g, groupNumber);
        }
    }

    /** KHANDAQ (0.2.56): our file went whole: no longer pending, and nothing brings it back. */
    static void outgoingSent(final GroupMessage g)
    {
        if (g == null || g.group_identifier == null || g.msg_id_hash == null)
        {
            return;
        }
        WAITS.remove(g.group_identifier, g.msg_id_hash);
        clearOutgoingPending(g.group_identifier, g.msg_id_hash);
        // KHANDAQ (0.2.56, QA live): its "sent" came within the per-chunk throttle of its last chunk, which ate it:
        // the row said "54 KB left, sending" for minutes after the file went, until the chat was opened again.
        HelperGroup.refresh_group_file_row(g.group_identifier, g.msg_id_hash);
        // KHANDAQ (#44): a small file went in its one packet, its offer and all of it at once (send_group_image): a
        // caption that waits for it goes now. After the BEGIN of a larger file it went already.
        OutgoingAttachmentQueue.groupFileOffered(g.group_identifier, g.msg_id_hash);
    }

    /** KHANDAQ (0.2.56): the user cancelled our file: it waits for nothing, and a restart does not bring it back. */
    static void forgetOutgoing(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        WAITS.remove(groupId, msgIdHash);
        clearOutgoingPending(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 5): the group {@code groupId} is deleted here and its
     * sends ended: no file of ours waits for its members any more, nor keeps its mark, one an earlier run left that
     * this run has not read yet too (the marks are read first, once in a run, as at the first look of
     * isOutgoingPending). Off the calling thread, after the state work queued before it: the marks a send wrote, the
     * reading of the marks.
     */
    static void forgetOutgoingOfGroup(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        ensurePendingSendsLoaded();
        runState(() ->
        {
            for (final String msgIdHash : sendsOf(groupId))
            {
                forgetOutgoing(groupId, msgIdHash);
            }
        });
    }

    /**
     * KHANDAQ (MED-16, docs/GROUP-SETTINGS.md section 8 rule 2): the group {@code groupId} is left here: each file of
     * ours it sends or keeps to send is cancelled as its Cancel cancels it (HelperGroup.cancel_ngc_file_send_by_user):
     * said not sent, with Send again, its mark gone, one an earlier run left that this run has not read yet too (the
     * marks are read first, once in a run). Off the calling thread, after the state work queued before it: the user's
     * cancel writes to the database.
     */
    static void cancelOwnSendsOfGroup(final String groupId)
    {
        if (groupId == null)
        {
            return;
        }
        ensurePendingSendsLoaded();
        runState(() ->
        {
            for (final String msgIdHash : ownSendsOf(groupId))
            {
                HelperGroup.cancel_ngc_file_send_by_user(groupId, msgIdHash);
            }
        });
    }

    /**
     * KHANDAQ (0.2.56): our file is ours to send until it went whole, across a restart too (PENDING_SEND_PREFIX).
     * The mark is written off the calling thread.
     */
    static void markOutgoingPending(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return;
        }
        final String key = stateKey(groupId, msgIdHash);
        if (!pendingSends.add(key))
        {
            return;
        }
        runState(() -> HelperGeneric.set_g_opts(PENDING_SEND_PREFIX + key, "1"));
    }

    /**
     * The file is no longer pending. Removed from the database also when this run never read the mark, and the place
     * its send kept with it (MED-16).
     */
    private static void clearOutgoingPending(final String groupId, final String msgIdHash)
    {
        final String key = stateKey(groupId, msgIdHash);
        pendingSends.remove(key);
        runState(() ->
        {
            HelperGeneric.del_g_opts(PENDING_SEND_PREFIX + key);
            HelperGeneric.del_g_opts(RESUME_POINT_PREFIX + key);
        });
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): where the own send of our file stands, kept for a restart of the
     * app: the last chunk it sent, into the database once every RESUME_POINT_CHUNKS chunks, off the sending thread, as
     * the pending mark is written. Only while the file is pending: a cancel or its end, which removed the mark and the
     * place, may come between the chunk and the write.
     */
    private static void keepResumePoint(final String groupId, final String msgIdHash, final int chunkIndex)
    {
        if (((chunkIndex + 1) % RESUME_POINT_CHUNKS) != 0)
        {
            return;
        }
        final String key = stateKey(groupId, msgIdHash);
        runState(() ->
        {
            if (pendingSends.contains(key))
            {
                HelperGeneric.set_g_opts(RESUME_POINT_PREFIX + key, Integer.toString(chunkIndex));
            }
        });
    }

    /**
     * KHANDAQ (MED-16): the place an earlier run of the app kept for the own send of our file (keepResumePoint), when
     * this run has none of its own: its send goes on after it, not from the file's first chunk, and a member asks for
     * what it missed, as after a cut. A place that names no chunk of the file is not taken. On the sending thread, one
     * read of the database for a send of a file that this run has not sent a chunk of.
     */
    private static void restoreResumePoint(final String groupId, final String msgIdHash, final int totalChunks)
    {
        if (HelperGroup.ngc_outgoing_last_chunk_index(groupId, msgIdHash) >= 0)
        {
            return;
        }
        final int kept = keptChunk(HelperGeneric.get_g_opts(RESUME_POINT_PREFIX + stateKey(groupId, msgIdHash)),
                                   totalChunks);
        if (kept >= 0)
        {
            HelperGroup.record_ngc_outgoing_chunk_sent(groupId, msgIdHash, kept);
            HelperGeneric.logI(TAG, "send:place kept by an earlier run: chunk " + kept + " msg="
                    + msgIdHash.substring(0, Math.min(8, msgIdHash.length())));
        }
    }

    /** The chunk a kept place names, or -1 when it names none of a file of {@code totalChunks} chunks. */
    private static int keptChunk(final String kept, final int totalChunks)
    {
        if (kept == null)
        {
            return -1;
        }
        try
        {
            final int chunk = Integer.parseInt(kept.trim());
            return ((chunk >= 0) && (chunk < totalChunks)) ? chunk : -1;
        }
        catch (NumberFormatException e)
        {
            return -1;
        }
    }

    private static void runState(final Runnable work)
    {
        try
        {
            STATE_EXECUTOR.execute(() ->
            {
                try
                {
                    work.run();
                }
                catch (Exception e)
                {
                    HelperGeneric.logI(TAG, "state:EE:" + e.getMessage());
                }
            });
        }
        catch (RuntimeException e)
        {
            HelperGeneric.logI(TAG, "state:not queued:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (UX-1, NET-01): the rows of our files that wait are drawn again: their words follow our own node
     * (AirFileEntry.groupWaitNote), which HelperGroup.observe_own_node saw change.
     */
    static void refreshWaitingRows()
    {
        for (final NgcOutgoingFileWaits.File f : WAITS.files())
        {
            HelperGroup.refresh_group_file_row(f.groupId, f.msgIdHash);
        }
    }

    /** KHANDAQ (0.2.56): our file waits for a member to send it to. */
    static boolean isOutgoingWaiting(final String groupId, final String msgIdHash)
    {
        return WAITS.contains(groupId, msgIdHash);
    }

    /** KHANDAQ (0.2.56): the own send of our file is queued or running. */
    static boolean isOutgoingGoing(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null && inflightOwnSends.contains(beginResendKey(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (0.2.56): our file has not gone whole yet: its send began and did not end. Memory only, never blocks:
     * the marks of earlier runs are read once in the background, and their rows drawn again then.
     */
    static boolean isOutgoingPending(final String groupId, final String msgIdHash)
    {
        if (groupId == null || msgIdHash == null)
        {
            return false;
        }
        ensurePendingSendsLoaded();
        return pendingSends.contains(stateKey(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): whether this run has read the pending
     * marks of the earlier runs (loadPendingSends): until then a file of an earlier run is not pending here yet.
     */
    static boolean pendingSendsRead()
    {
        return pendingSendsLoaded;
    }

    /**
     * KHANDAQ (0.2.56): our file is ours to send and nothing brings it: pending, and neither going, nor waiting for a
     * member (the service's tick brings those), nor failed, nor sent.
     */
    static boolean needsOutgoingResume(final String groupId, final String msgIdHash)
    {
        return isOutgoingPending(groupId, msgIdHash) && !isOutgoingGoing(groupId, msgIdHash)
               && !isOutgoingWaiting(groupId, msgIdHash)
               && !HelperGroup.is_ngc_file_transfer_failed(groupId, msgIdHash)
               && !HelperGroup.is_ngc_outgoing_send_complete(groupId, msgIdHash);
    }

    /**
     * KHANDAQ (0.2.56): the service's tick (every 4 s while we are online). Our files that wait for a member go once
     * their group has had someone to send to for NgcOutgoingFileWaits.PEER_SETTLE_MS. Runs on the tox thread, so
     * only toxcore is asked here; finding the rows and the sends run on STATE_EXECUTOR.
     */
    static void resumeWaitingSends()
    {
        ensurePendingSendsLoaded();
        final long now = nowMs();
        for (final String groupId : WAITS.groups())
        {
            final long groupNum = tox_group_by_groupid__wrapper(groupId);
            // KHANDAQ (UX-1, NET-01): and once our own node is online and the group's peers have confirmed again
            // (GroupResendSettle, the wait of the group's texts): a file sent meanwhile waits here (send_group_file).
            final boolean reachable = groupNum >= 0 && HelperGroup.pickChunkedFileUnicastPeerIds(groupNum).length > 0
                                      && (HelperGroup.own_node_group_wait_ms(groupId, groupNum)
                                          == GroupResendSettle.GOES);
            final List<NgcOutgoingFileWaits.File> due = WAITS.due(groupId, reachable, now);
            if (due.isEmpty())
            {
                continue;
            }
            HelperGeneric.logI(TAG, "send:the group has a member, " + due.size() + " waiting file(s) go gn=" + groupNum);
            try
            {
                STATE_EXECUTOR.execute(() -> resumeDue(due));
            }
            catch (RuntimeException e)
            {
                for (final NgcOutgoingFileWaits.File f : due)
                {
                    WAITS.add(f.groupId, f.msgIdHash);
                }
            }
        }
    }

    private static void resumeDue(final List<NgcOutgoingFileWaits.File> due)
    {
        for (final NgcOutgoingFileWaits.File f : due)
        {
            try
            {
                final GroupMessage m = HelperGroup.find_group_message_by_msg_id_hash(f.groupId, f.msgIdHash);
                if (m == null || m.direction != 1)
                {
                    // The message is gone (deleted): nothing to send.
                    clearOutgoingPending(f.groupId, f.msgIdHash);
                    continue;
                }
                // KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7): a waiting own send starts once
                // a member online is one it goes to (GroupFileHolderServe.ownSend); until then the file waits on. So
                // does a file of one packet while the rule holds for it (OwnSend.holds).
                final long groupNum = tox_group_by_groupid__wrapper(f.groupId);
                final long[] online = HelperGroup.pickChunkedFileUnicastPeerIds(groupNum);
                final GroupFileHolderServe.OwnSend send = GroupFileHolderServe.ownSend(m);
                // KHANDAQ (30.12.2026): what the rule decides for it as this check begins, kept in this run for its
                // caption, also when it waits on (OutgoingAttachmentQueue.keepRule7Decision).
                OutgoingAttachmentQueue.keepRule7Decision(f.groupId, f.msgIdHash, send.holds(groupNum));
                if ((shouldUseChunkedTransfer(m.filesize) || send.holds(groupNum))
                    && (send.of(groupNum, online).length == 0))
                {
                    WAITS.add(f.groupId, f.msgIdHash);
                    continue;
                }
                // The automatic path: it never lifts a user's cancel.
                HelperGroup.resume_group_file_send(m);
            }
            catch (Exception e)
            {
                HelperGeneric.logI(TAG, "send:resume:EE:" + e.getMessage());
                WAITS.add(f.groupId, f.msgIdHash);
            }
        }
    }

    /** Reads the pending marks of earlier runs once, in the background; again on a later call if it failed. */
    private static void ensurePendingSendsLoaded()
    {
        if (pendingSendsLoaded || TrifaToxService.orma == null || !pendingSendsLoadQueued.compareAndSet(false, true))
        {
            return;
        }
        try
        {
            STATE_EXECUTOR.execute(NgcGroupFileTransfer::loadPendingSends);
        }
        catch (RuntimeException e)
        {
            pendingSendsLoadQueued.set(false);
        }
    }

    /** The files an earlier run did not send whole wait for a member now, and their rows say so. */
    private static void loadPendingSends()
    {
        try
        {
            final List<com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew> rows =
                    TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew().keyLike(PENDING_SEND_LIKE).toList();
            int waiting = 0;
            if (rows != null)
            {
                for (final com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew row : rows)
                {
                    if (row == null || row.key == null || !row.key.startsWith(PENDING_SEND_PREFIX))
                    {
                        continue;
                    }
                    final String key = row.key.substring(PENDING_SEND_PREFIX.length());
                    final int bar = key.indexOf('|');
                    if (bar <= 0 || bar >= key.length() - 1)
                    {
                        continue;
                    }
                    final String groupId = key.substring(0, bar);
                    final String msgIdHash = key.substring(bar + 1);
                    // Went whole or goes in this run already: the mark is on its way out, or no longer needed here.
                    if (HelperGroup.is_ngc_outgoing_send_complete(groupId, msgIdHash)
                        || isOutgoingGoing(groupId, msgIdHash))
                    {
                        continue;
                    }
                    pendingSends.add(key);
                    WAITS.add(groupId, msgIdHash);
                    HelperGroup.refresh_group_file_row(groupId, msgIdHash);
                    waiting++;
                }
            }
            pendingSendsLoaded = true;
            HelperGeneric.logI(TAG, "send:pending from earlier runs=" + waiting);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "send:pending load:EE:" + e.getMessage());
            pendingSendsLoadQueued.set(false);
        }
    }

    // ---- KHANDAQ (0.2.56): how often an incoming file asks for missing chunks (NgcFileNackBudget) ----

    /** The user asked for the incoming file: it may ask its sender for what it misses again, all its requests. */
    static void restartReceiveRequests(final String groupId, final String msgIdHash)
    {
        if (groupId != null && msgIdHash != null)
        {
            NACKS.restart(receiveDoneKey(groupId, msgIdHash));
        }
    }

    /**
     * A round of the receive watchdog found the incoming file silent, its sender online. True once its silence has
     * lasted NgcFileNackBudget.SILENCE_LIMIT_MS: the file is given up.
     */
    static boolean receiveSilentRound(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null
               && NACKS.silentRound(receiveDoneKey(groupId, msgIdHash), nowMs());
    }

    /** A round of the receive watchdog found the sender of the incoming file away: not the file's silence. */
    static void receiveSenderAway(final String groupId, final String msgIdHash)
    {
        if (groupId != null && msgIdHash != null)
        {
            NACKS.senderAway(receiveDoneKey(groupId, msgIdHash));
        }
    }

    /** The incoming file was given up and nothing started it over: the automatic retries leave it alone. */
    static boolean hasGivenUpReceive(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null && NACKS.gaveUp(receiveDoneKey(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (MED-16, docs/LARGE-FILES.md section 5): a round of the receive watchdog found the incoming file stalled,
     * with part of it here and its sender away: it waits for them, for NgcFileNackBudget.SENDER_AWAY_MAX_MS at most
     * (true); false once that is over. {@code nowMs}: SystemClock.elapsedRealtime, which goes on while the phone sleeps.
     */
    static boolean receiveWaitsForSender(final String groupId, final String msgIdHash, final long nowMs)
    {
        return groupId != null && msgIdHash != null && NACKS.waitForSender(receiveDoneKey(groupId, msgIdHash), nowMs);
    }

    /** KHANDAQ (MED-16): the incoming file waits for its sender, with part of it here. Memory only, never blocks. */
    static boolean isReceiveWaitingForSender(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null && NACKS.waitsForSender(receiveDoneKey(groupId, msgIdHash));
    }

    /**
     * KHANDAQ (MED-16): the sender of the incoming file is back, or it is asked for again: if it waited for them it
     * waits no more and may ask at once, with a new window of requests (true).
     */
    static boolean receiveSenderBack(final String groupId, final String msgIdHash)
    {
        return groupId != null && msgIdHash != null && NACKS.senderBack(receiveDoneKey(groupId, msgIdHash));
    }

    /** KHANDAQ (MED-16): the incoming file failed, or was stopped or declined: it waits for its sender no more. */
    static void endReceiveWait(final String groupId, final String msgIdHash)
    {
        if (groupId != null && msgIdHash != null)
        {
            NACKS.endWait(receiveDoneKey(groupId, msgIdHash));
        }
    }

    private static final class OutgoingFileSource
    {
        InputStream stream;
        long size;
    }

    /**
     * KHANDAQ (task 14): SHA-256 of our group file, read from where its send reads it, 256 KiB at a time; null when it
     * cannot be read. Off the tox thread and the main thread: on the thread of the send.
     */
    static byte[] outgoingFileSha256(final GroupMessage g)
    {
        try
        {
            final OutgoingFileSource src = openOutgoingFileSource(g);
            if (src == null)
            {
                return null;
            }
            try (InputStream in = src.stream)
            {
                return GroupFileHashes.sha256Of(in);
            }
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "outgoingFileSha256:EE:" + e.getMessage());
            return null;
        }
    }

    private static OutgoingFileSource openOutgoingFileSource(final GroupMessage g) throws IOException
    {
        if (g == null)
        {
            return null;
        }

        String path = g.filename_fullpath;
        if ((path == null) || path.isEmpty())
        {
            if ((g.path_name != null) && (g.file_name != null) && !g.file_name.isEmpty())
            {
                // KHANDAQ (P0, 0.2.112): only in its folder.
                path = HelperFiletransfer.stored_path_or_null(g.path_name, g.file_name, "openOutgoingFileSource");
            }
        }

        if (path == null || path.isEmpty())
        {
            return null;
        }

        final OutgoingFileSource source = new OutgoingFileSource();
        if (isIocipherVirtualPath(path))
        {
            final info.guardianproject.iocipher.File vfsFile = new info.guardianproject.iocipher.File(path);
            if (!vfsFile.exists() || vfsFile.length() < 1L)
            {
                return null;
            }
            source.stream = new info.guardianproject.iocipher.FileInputStream(vfsFile);
            source.size = vfsFile.length();
            return source;
        }

        final java.io.File plain = new java.io.File(path);
        if (!plain.isFile() || plain.length() < 1L)
        {
            return null;
        }
        source.stream = new FileInputStream(plain);
        source.size = plain.length();
        return source;
    }

    static final class IncomingAssembly
    {
        String displayFilename;
        String filename;
        long totalSize;
        int totalChunks;
        int chunkPayload;
        String outPath;
        boolean[] received;
        int receivedCount;
        long bytesReceived;
        byte[] msgId;
        String groupId;
        long groupNumber;
        long peerId;
        /** KHANDAQ: sender pubkey captured when the transfer is first seen, while peerId is still
         *  valid. NGC reuses peer_ids on leave/rejoin, so resolving the sender from peerId LATER (at
         *  completion) can attribute the file/voice to the WRONG person — use this stable pubkey. */
        String senderPubkey;
        /** Set on each freshly stored chunk — used to detect a stalled (vs actively progressing) transfer. */
        volatile long lastChunkTs;
        /** When this assembly was opened — an assembly that never got a chunk still has an age to rank by. */
        long createdTs;
        /** KHANDAQ (0.2.56): its .rxmap gave it chunks already on disk; they are kept (writeChunk). */
        boolean resumedFromDisk;
        /**
         * KHANDAQ (task 14): its file, whole, is being read for its hash (checkWholeThenComplete); KHANDAQ (task 48):
         * the number of that check, 0 for none (beginCheck, endCheck).
         */
        final AtomicLong checking = new AtomicLong();
        /** KHANDAQ (task 14): how many times its whole file did not have the hash of its BEGIN. */
        int hashMisses;
        /**
         * KHANDAQ (GRP-24, docs/LARGE-FILES.md section 12): when the BEGIN that opened it says the file was sent, in
         * milliseconds; 0 for none (an older sender, a BEGIN of v2). Its row is dated by it, never after it came.
         */
        long sentMs;
        /**
         * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of the BEGIN that opened it,
         * written with its row (GroupBeginCaption); null for none.
         */
        BeginFields.Caption caption;
        /**
         * KHANDAQ (GRP-37, section 11.4): the key of the member whose BEGIN brought that caption, as toxcore gave it;
         * null when it gave none. The caption's rows come from that member.
         */
        String captionFrom;
        /**
         * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): the hash its author signed, of a row
         * of the history that keeps the signature (GroupFileSources.sourced): the file is whole only with it. Null for
         * any other.
         */
        byte[] signedSha256;
    }

    private static final class OrphanChunk
    {
        byte[] data;
        int length;
        /** Origin of the queued chunk — checked against the assembly when the BEGIN finally arrives. */
        long peerId;
        String senderPubkey;
        /** Queue time — orphans past ORPHAN_CHUNK_TTL_MS can no longer belong to a BEGIN still in flight. */
        long queuedTs;
    }
}
