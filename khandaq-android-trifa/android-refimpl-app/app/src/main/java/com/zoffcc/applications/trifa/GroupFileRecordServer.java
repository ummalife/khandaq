package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 4): the records (02 53) of a group's files that a
 * member sends in a serve of the history. A record goes for a file of v1 of its own, or of another member's that came
 * from that member's peer (a first-hand row, NgcHistoryServePolicy), never for the asker's own file. One serve sends at
 * most 64 of them, for the newest files, with tails up to 512 KiB in all (GroupFileRecord.ofServe):
 * <ul>
 *   <li>the 130 minutes (HelperGroup.sync_group_message_history): a record in its file's place; a file of one packet,
 *       which the serve sends whole too (01 03), gets one right before that and only a signed one;</li>
 *   <li>a new member's session (NewMemberHistoryServer): a record withholding its tail for each file of its window
 *       that it does not send whole, right before its preview, or alone in its file's place;</li>
 *   <li>the long catch-up of NETWORK.md C6, after the 130 minutes (NgcHistoryCatchUp.longPart): its records through
 *       {@link #ofServe}, one cap with the 130 minutes before it, signed ones only, each alone in its file's
 *       place.</li>
 * </ul>
 * A record is signed only when the signature its row keeps verifies over what the record says (GroupFileSignature
 * .verifiesRow): every member that knows the author's key drops a record whose signature does not verify.
 */
final class GroupFileRecordServer
{
    private static final String TAG = "trifa.GroupFileRecSrv";
    private static final byte[] NO_BYTES_SHA256 = NgcHistSig.sha256Public(new byte[0]);
    /** The name a file of ours of one packet goes under when its own is over 255 bytes (send_group_image). */
    private static final byte[] SINGLE_OVER_NAME = "image.jpg".getBytes(StandardCharsets.UTF_8);
    private static final Random PAUSES = new SecureRandom();

    /** What a record of a row reads of this device beyond the row: the app's, or a test's own. */
    interface Device
    {
        /** Whether the history serves the row at all: NgcHistoryServePolicy, and its end (docs/AUTO-DELETE.md 8.1). */
        boolean serves(GroupMessage gm);

        /** The author's name as the history sends it (the 25 bytes of 01 02), without the zeros after it. */
        byte[] authorName(GroupMessage gm);

        /** Whether this device holds the whole file and serves it to a member that asks it alone (flag bit 1). */
        boolean holds(GroupMessage gm);
    }

    /** Sends one record to the member the serve is for: true when it went. */
    interface Sender
    {
        boolean send(byte[] packet);
    }

    static final Device APP = new Device()
    {
        @Override
        public boolean serves(final GroupMessage gm)
        {
            // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 37): never a row that an entry of the group's moderation
            // keeps out.
            if (!GroupModeration.serves(gm))
            {
                return false;
            }
            return NgcHistoryServePolicy.isServable(gm) && AutoDeleteGroup.serves(gm);
        }

        @Override
        public byte[] authorName(final GroupMessage gm)
        {
            try
            {
                final byte[] raw = HelperGroup.history_sync_name_field(HelperGroup.history_sync_author_name(gm));
                if (raw == null)
                {
                    return new byte[0];
                }
                return (raw.length > GroupFileRecord.AUTHOR_NAME_FIELD)
                       ? Arrays.copyOf(raw, GroupFileRecord.AUTHOR_NAME_FIELD) : raw;
            }
            catch (Exception e)
            {
                return new byte[0];
            }
        }

        @Override
        public boolean holds(final GroupMessage gm)
        {
            // Its author serves its file to whoever asks for it (NgcGroupFileTransfer.handleIncomingFileRequest),
            // unless its send was cancelled. Another member's file: section 12 rule 7 (GroupFileHolderServe).
            if (gm.direction != 1)
            {
                return GroupFileHolderServe.holds(gm, System.currentTimeMillis());
            }
            // KHANDAQ (GRP-28, rule 4): and only while all its bytes are here, where that serve reads them.
            return !HelperGroup.is_ngc_send_cancelled(gm.group_identifier, gm.msg_id_hash)
                   && GroupFileHolderServe.whole(gm);
        }
    };

    private static volatile Device device = APP;

    private GroupFileRecordServer()
    {
    }

    static void useForTest(@Nullable final Device testDevice)
    {
        device = (testDevice != null) ? testDevice : APP;
    }

    /** A file of a serve that gets a record, and that record as this device sends it. */
    private static final class Entry
    {
        final GroupMessage row;
        /** The signature its row keeps verifies over {@link #name}: the record goes signed. */
        final boolean signed;
        final byte[] name;
        /** The tail this device keeps, of the hash its row says; null for none. */
        @Nullable
        final byte[] tail;
        final boolean longCatchUp;
        final GroupFileRecord.Served served;

        Entry(final GroupMessage row, final boolean signed, final byte[] name, @Nullable final byte[] tail,
              final boolean longCatchUp, final GroupFileRecord.Served served)
        {
            this.row = row;
            this.signed = signed;
            this.name = name;
            this.tail = tail;
            this.longCatchUp = longCatchUp;
            this.served = served;
        }

        /** The ts of its record: the signed one, else when its row says the file was sent (LARGE-FILES section 12). */
        long ts()
        {
            return signed ? row.file_sig_ts : LargeFileRules.createdOf(row.sent_timestamp);
        }
    }

    /** The records of one serve, and which of them went. */
    static final class Plan
    {
        private final Sender sender;
        /** By the time of the row, then as stored, oldest first: the order of a session's rows. */
        private final List<Entry> entries;
        private int sent = 0;
        private boolean refused = false;

        private Plan(final Sender sender, final List<Entry> entries)
        {
            this.sender = sender;
            this.entries = entries;
            Collections.sort(this.entries, (a, b) -> before(a.row, b.row) ? -1 : (before(b.row, a.row) ? 1 : 0));
        }

        /** Whether a record of the row is still to go. */
        boolean has(@Nullable final GroupMessage gm)
        {
            return find(gm) >= 0;
        }

        /** Sends the record of the row once, when the serve has one: true when it went. */
        boolean send(@Nullable final GroupMessage gm)
        {
            final int at = find(gm);
            if (at < 0)
            {
                return false;
            }
            final byte[] packet = recordOf(entries.remove(at));
            if (packet == null)
            {
                return false;
            }
            boolean went;
            try
            {
                went = sender.send(packet);
            }
            catch (Exception e)
            {
                Log.i(TAG, "send:EE:" + e.getMessage());
                went = false;
            }
            if (went)
            {
                sent++;
            }
            else
            {
                refused = true;
            }
            return went;
        }

        /** Whether the sender refused a record (toxcore would not take it): a session stops (rule 23 there). */
        boolean refused()
        {
            return refused;
        }

        /** Leaves the record of the row out: its row may no longer go. */
        void drop(@Nullable final GroupMessage gm)
        {
            final int at = find(gm);
            if (at >= 0)
            {
                entries.remove(at);
            }
        }

        /**
         * The rows whose records are still to go before {@code gm} (by the time of the row, then as stored), oldest
         * first; all that are left for null. A session sends each alone in its file's place.
         */
        List<GroupMessage> due(@Nullable final GroupMessage gm)
        {
            final List<GroupMessage> out = new ArrayList<>();
            for (final Entry e : entries)
            {
                if (gm != null && !before(e.row, gm))
                {
                    break;
                }
                out.add(e.row);
            }
            return out;
        }

        /** How many records went. */
        int sent()
        {
            return sent;
        }

        /** How many records are still to go. */
        int left()
        {
            return entries.size();
        }

        private int find(@Nullable final GroupMessage gm)
        {
            if (gm == null)
            {
                return -1;
            }
            for (int i = 0; i < entries.size(); i++)
            {
                if (entries.get(i).row.id == gm.id)
                {
                    return i;
                }
            }
            return -1;
        }
    }

    // =============================================================================================
    // Which files of a serve get a record
    // =============================================================================================

    /** The 130 minutes of a serve: the records of the files among the rows it walks. */
    static Plan ofRecent(final String groupId, final String peerKey, final List<GroupMessage> rows,
                         final Sender sender)
    {
        return ofServe(groupId, peerKey, rows, Collections.emptyList(), sender);
    }

    /**
     * The one point through which a serve of the history gets its records: the 130 minutes ({@code recent}) and the
     * long catch-up of NETWORK.md C6 that follows them ({@code longCatchUp}), one cap for both (section 12 rule 4).
     * The long catch-up gives here the files of its long part (NgcHistoryCatchUp.longPart: between since and 130
     * minutes ago, written after this device first saw the asker in the group) and calls {@link Plan#send} for each
     * in its place, newest first. Its records go signed or not at all, and no bytes of a file go with them, not even a
     * 01 03.
     */
    static Plan ofServe(final String groupId, final String peerKey, final List<GroupMessage> recent,
                        final List<GroupMessage> longCatchUp, final Sender sender)
    {
        final List<Entry> files = new ArrayList<>();
        for (final GroupMessage gm : recent)
        {
            if (fileOfRecord(gm, peerKey))
            {
                // A file of one packet goes whole too (01 03): its record only when signed, the bytes say the rest.
                final boolean single = !NgcGroupFileTransfer.shouldUseChunkedTransfer(gm.filesize);
                addEntry(files, entryOf(groupId, gm, keptTail(groupId, gm), single, false));
            }
        }
        for (final GroupMessage gm : longCatchUp)
        {
            if (fileOfRecord(gm, peerKey))
            {
                addEntry(files, entryOf(groupId, gm, keptTail(groupId, gm), true, true));
            }
        }
        return planOf(sender, files, false);
    }

    /**
     * A new member's session (docs/DESIGN-history-new-members.md rule 9): a record withholding its tail, signed or not,
     * of each file of its window that it does not send whole: a picture it sends as a preview, a video, a file over
     * 36,701 bytes, a voice note over 1 MiB. {@code window}: the rows of the session's window that may go in it
     * (NewMemberHistory.mayGo). Records are no rows of the session: they count nothing toward its 500 rows and 8 MiB.
     */
    static Plan ofSession(final String groupId, final String asker, final List<GroupMessage> window,
                          final Sender sender)
    {
        final List<Entry> files = new ArrayList<>();
        for (final GroupMessage gm : window)
        {
            if (fileOfRecord(gm, asker) && gm.filesize > NewMemberHistory.WHOLE_FILE_MAX
                && !(NewMemberHistory.isVoiceNote(gm.file_name) && gm.filesize <= NewMemberHistory.VOICE_MAX))
            {
                addEntry(files, entryOf(groupId, gm, null, false, false));
            }
        }
        return planOf(sender, files, true);
    }

    /** One record to a member in the 130 minutes, after the pause its 01 03 takes (HelperGroup.send_ngch_syncfile). */
    static boolean toMember(final String groupId, final String peerKey, final byte[] packet)
    {
        try
        {
            Thread.sleep(50L + PAUSES.nextInt(51));
            final long groupNumber = HelperGroup.tox_group_by_groupid__wrapper(groupId);
            final long peerId = HelperGroup.get_group_peernum_from_peer_pubkey(groupId, peerKey);
            if (groupNumber < 0 || peerId < 0)
            {
                return false;
            }
            return HelperGroup.is_ngc_custom_packet_send_ok(
                    MainActivity.tox_group_send_custom_private_packet(groupNumber, peerId, 1, packet, packet.length));
        }
        catch (InterruptedException e)
        {
            Thread.currentThread().interrupt();
            return false;
        }
        catch (Throwable e)
        {
            Log.i(TAG, "toMember:EE:" + e.getMessage());
            return false;
        }
    }

    /** The cap of a serve over its files: the newest 64 by ts, then by the order stored, newest first (rule 4). */
    private static Plan planOf(final Sender sender, final List<Entry> files, final boolean session)
    {
        // GroupFileRecord.ofServe keeps the order given for files of the same ts: the one stored last goes first.
        Collections.sort(files, (a, b) -> Long.compare(b.row.id, a.row.id));
        final List<GroupFileRecord.Candidate> candidates = new ArrayList<>();
        for (final Entry e : files)
        {
            // A session withholds every tail: only whether there is one counts.
            final int tailLength = session ? (hasTail(e.row) ? 1 : 0) : ((e.tail == null) ? 0 : e.tail.length);
            candidates.add(new GroupFileRecord.Candidate(e.ts(), tailLength, e.signed, e.longCatchUp));
        }
        final GroupFileRecord.Served[] served = GroupFileRecord.ofServe(candidates, session);
        final List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < served.length; i++)
        {
            if (served[i] != GroupFileRecord.Served.NO_RECORD)
            {
                final Entry e = files.get(i);
                entries.add(new Entry(e.row, e.signed, e.name, e.tail, e.longCatchUp, served[i]));
            }
        }
        return new Plan(sender, entries);
    }

    /**
     * The record a row would get, or null for none: signed when the signature its row keeps verifies over one of the
     * names the file may have gone under, else unsigned, unless only a signed one may go ({@code signedOnly}).
     */
    @Nullable
    private static Entry entryOf(final String groupId, final GroupMessage gm, @Nullable final byte[] tail,
                                 final boolean signedOnly, final boolean longCatchUp)
    {
        if (!device.serves(gm))
        {
            return null;
        }
        final List<byte[]> names = namesOf(gm);
        if (names.isEmpty())
        {
            return null;
        }
        if (keepsSignature(gm))
        {
            for (final byte[] name : names)
            {
                if (GroupFileSignature.verifiesRow(groupId, gm, name))
                {
                    return new Entry(gm, true, name, tail, longCatchUp, GroupFileRecord.Served.NO_RECORD);
                }
            }
        }
        return signedOnly ? null : new Entry(gm, false, names.get(0), tail, longCatchUp,
                                             GroupFileRecord.Served.NO_RECORD);
    }

    // =============================================================================================
    // The record of a row
    // =============================================================================================

    /**
     * The 02 53 of an entry, or null when it cannot be built. Its tail goes when the serve gives it one; a tail it does
     * not send is withheld, its hash said; a file without a tail, or one whose tail this device never knew, says none.
     */
    @Nullable
    private static byte[] recordOf(final Entry e)
    {
        try
        {
            final GroupMessage gm = e.row;
            final Device d = device;
            int flags = d.holds(gm) ? GroupFileRecord.FLAG_HOLDS : 0;
            if (e.signed)
            {
                flags |= GroupFileRecord.FLAG_SIGNED;
            }
            byte[] tailSha256 = NO_BYTES_SHA256;
            byte[] tail = new byte[0];
            if (hasTail(gm))
            {
                tailSha256 = NgcHskStore.fromHex(gm.file_tail_sha256);
                if (e.served == GroupFileRecord.Served.TAIL && e.tail != null)
                {
                    tail = e.tail;
                }
                else
                {
                    flags |= GroupFileRecord.FLAG_WITHHELD;
                }
            }
            return GroupFileRecord.packet(NgcHskStore.fromHex(gm.msg_id_hash),
                                          NgcHskStore.fromHex(gm.tox_group_peer_pubkey), e.ts(), d.authorName(gm),
                                          flags, gm.filesize, e.signed ? NgcHskStore.fromHex(gm.file_sha256) : null,
                                          e.signed ? NgcHskStore.fromHex(gm.file_sig) : null, e.name, tailSha256,
                                          tail);
        }
        catch (Exception ex)
        {
            Log.i(TAG, "recordOf:EE:" + ex.getMessage());
            return null;
        }
    }

    /**
     * The names a record of the row may carry, the likeliest first: the bytes its BEGIN or 01 11 carried, as far as the
     * row can say them. Ours: the name cut at 255 bytes, as its BEGIN cuts it (NgcGroupFileTransfer.putFilename), and
     * for a name over 255 bytes the one its 01 11 sends instead. A member's: the name it came with, then the one it is
     * kept under.
     */
    static List<byte[]> namesOf(final GroupMessage gm)
    {
        final List<byte[]> out = new ArrayList<>();
        if (gm.direction == 1)
        {
            final byte[] utf8 = (gm.file_name == null) ? null : gm.file_name.getBytes(StandardCharsets.UTF_8);
            addName(out, cut(utf8));
            if (utf8 == null || utf8.length > GroupFileSignature.NAME_FIELD)
            {
                addName(out, SINGLE_OVER_NAME);
            }
        }
        else
        {
            addName(out, cut((gm.file_name_came == null) ? null : gm.file_name_came.getBytes(StandardCharsets.UTF_8)));
            addName(out, cut((gm.file_name == null) ? null : gm.file_name.getBytes(StandardCharsets.UTF_8)));
        }
        return out;
    }

    /** A file a serve may give a record (rule 4): a group file of v1 with its id and its author, not the asker's. */
    private static boolean fileOfRecord(@Nullable final GroupMessage gm, @Nullable final String peerKey)
    {
        if (gm == null || gm.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value || gm.filesize < 1L
            || NgcGroupFileTransfer.versionOf(gm.filesize) != NgcGroupFileTransfer.VERSION_V1
            || gm.tox_group_peer_pubkey == null || gm.tox_group_peer_pubkey.equalsIgnoreCase(peerKey))
        {
            return false;
        }
        final byte[] id = NgcHskStore.fromHex(gm.msg_id_hash);
        final byte[] author = NgcHskStore.fromHex(gm.tox_group_peer_pubkey);
        return id != null && id.length == GroupFileSignature.FILE_ID_SIZE && author != null
               && author.length == NgcHistSig.PUBKEY_SIZE;
    }

    /** Whether the row keeps a signature of its file: its hash, the signature and the hash of its tail. */
    static boolean keepsSignature(final GroupMessage gm)
    {
        final byte[] sha = NgcHskStore.fromHex(gm.file_sha256);
        final byte[] sig = NgcHskStore.fromHex(gm.file_sig);
        final byte[] tailSha = NgcHskStore.fromHex(gm.file_tail_sha256);
        return sha != null && sha.length == GroupFileSignature.SHA256_SIZE && sig != null
               && sig.length == NgcHistSigParser.SIGNATURE_SIZE && tailSha != null
               && tailSha.length == GroupFileSignature.SHA256_SIZE;
    }

    /** Whether the row says its file has a tail: the hash of one, not of no bytes. */
    static boolean hasTail(final GroupMessage gm)
    {
        final byte[] tailSha = NgcHskStore.fromHex(gm.file_tail_sha256);
        return tailSha != null && tailSha.length == GroupFileSignature.SHA256_SIZE
               && !Arrays.equals(tailSha, NO_BYTES_SHA256);
    }

    /**
     * The tail of the file as this device keeps it, when it has the hash its row says: the one kept for the records
     * this device serves (GroupFileTails), else the one kept with the row (GroupFileTailBook), as a BEGIN gives it to a
     * row whose record withheld it (rule 5); else null.
     */
    @Nullable
    static byte[] keptTail(final String groupId, final GroupMessage gm)
    {
        if (!hasTail(gm))
        {
            return null;
        }
        final byte[] hash = NgcHskStore.fromHex(gm.file_tail_sha256);
        final byte[] served = GroupFileTails.get(groupId, gm.msg_id_hash);
        if (served != null && Arrays.equals(NgcHistSig.sha256Public(served), hash))
        {
            return served;
        }
        final byte[] kept = (gm.id > 0L) ? GroupFileTailBook.tailOf(gm.id) : null;
        return (kept != null && Arrays.equals(NgcHistSig.sha256Public(kept), hash)) ? kept : null;
    }

    /** The order of a session's rows: by the time of the row, in seconds, then as stored. */
    private static boolean before(final GroupMessage a, final GroupMessage b)
    {
        final long ta = a.sent_timestamp / 1000L;
        final long tb = b.sent_timestamp / 1000L;
        return ta < tb || (ta == tb && a.id < b.id);
    }

    @Nullable
    private static byte[] cut(@Nullable final byte[] utf8)
    {
        if (utf8 == null || utf8.length == 0)
        {
            return null;
        }
        return (utf8.length > GroupFileSignature.NAME_FIELD) ? Arrays.copyOf(utf8, GroupFileSignature.NAME_FIELD)
                                                             : utf8;
    }

    private static void addName(final List<byte[]> names, @Nullable final byte[] name)
    {
        if (name == null)
        {
            return;
        }
        for (final byte b : name)
        {
            if (b == 0)
            {
                return;
            }
        }
        for (final byte[] n : names)
        {
            if (Arrays.equals(n, name))
            {
                return;
            }
        }
        names.add(name);
    }

    private static void addEntry(final List<Entry> files, @Nullable final Entry e)
    {
        if (e != null)
        {
            files.add(e);
        }
    }
}
