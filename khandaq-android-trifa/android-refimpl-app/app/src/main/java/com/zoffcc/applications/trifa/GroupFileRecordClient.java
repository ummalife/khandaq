package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.GroupMessage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import androidx.annotation.Nullable;

import static com.zoffcc.applications.trifa.TRIFAGlobals.KHANDAQ_V1_FILE_TRANSFER_BYTES;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_FILE_DIR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.VFS_PREFIX;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a record of a group's file (02 53) as a
 * member takes it from a serve of the history. A record is a row of the history: a file of theirs before its bytes
 * (docs/LARGE-FILES.md section 11.1), drawn from its name, its size and its tail, dated by its time never later than it
 * came, and named for its author only when its author's signature proves it, or when the member that sent it is its
 * author. A record whose signature does not verify with the key of its author this device knows is dropped.
 *
 * <p>A file whose id is here gets no second row: a record that proves it names a row nobody's. A 01 03 after its record
 * fills the record's row, its bytes checked against the signed hash; a preview 02 62 of a new member's session gives it
 * its picture; the author's own BEGIN names it. Its bytes come as any file's of theirs: by themselves or on a tap, from
 * its author (docs/LARGE-FILES.md section 2); by themselves only while fewer than 4 rows of the history of its chat
 * come, and on a tap alone in a new member's session (asks).
 */
final class GroupFileRecordClient
{
    private static final String TAG = "trifa.GroupFileRecCl";
    /** How old a record of the 130 minutes may be, and how far ahead of our clock: as a 01 03. */
    static final long PAST_SECONDS = 200L * 60L;
    static final long AHEAD_SECONDS = 5L * 60L;

    /** What came of a record: dropped. */
    static final int DROPPED = 0;
    /** A row of the file before its bytes. */
    static final int STORED = 1;
    /** A row of the file is here: no second row. */
    static final int HELD = 2;
    /** The row of the file here, nobody's, is its author's: now, or once its bytes have the signed hash. */
    static final int NAMED = 3;

    /** What a 01 03 does to the row of its file here: nothing. */
    static final int FILL_NONE = 0;
    /** Its bytes go into the row. */
    static final int FILL = 1;
    /** Its bytes go into the row, and its author, who served them, names it. */
    static final int FILL_AND_NAME = 2;

    /** What this device does and knows for the rows of records: the app's, or a test's own. */
    interface Device
    {
        /** Our key in the group, or null when it is not known. */
        @Nullable
        String ourKey(long groupNumber);

        /** A member muted or kicked here: nothing of theirs comes from the history. */
        boolean mutedOrKicked(String groupId, String memberKey);

        /** NewMemberHistoryClient.accept: ACCEPT_SESSION, ACCEPT_DROP or ACCEPT_TODAY. */
        int session(String groupId, String senderKey, long tsSeconds);

        /** NewMemberHistoryClient.recordCame: false for a record of the session past the 64 of a serve. */
        boolean sessionTakes(String groupId, String senderKey);

        /** NgcHistoryPrivacy.takesRecent. */
        boolean takesRecent(long groupNumber, boolean sessionRow);

        /** A file deleted here stays deleted. */
        boolean deleted(String groupId, String authorKey, String fileIdHex);

        /**
         * A file that an entry of the group's moderation keeps out (docs/GROUP-MODERATION.md rule 36), by its author's
         * key, its id and the time its author's app wrote for it, in seconds.
         */
        boolean keptOut(String groupId, String authorKey, String fileIdHex, long tsSeconds);

        /** The rows of the group with the file's id, whoever's. */
        List<GroupMessage> rowsOf(String groupId, String fileIdHex);

        /** Whether all the bytes of the row's file are here. */
        boolean bytesHere(GroupMessage row);

        /** Whether bytes of the row's file are coming now: its transfer started. */
        boolean receiving(GroupMessage row);

        /** Whether the downloads setting takes the row's file by itself now (docs/LARGE-FILES.md section 2). */
        boolean takes(GroupMessage row, long size);

        /** The budget of a run (NgcHistorySyncBudget): whether one more row of these bytes fits. */
        boolean fits(String groupId, int bytes);

        /** One more row of these bytes is booked against it. */
        void booked(String groupId, int bytes);

        /** The name this device knows the member by, else the one the record carries. */
        String peerName(String groupId, String authorKey, String nameCame);

        /** The member's role now, -1 when not in the group. */
        int role(long groupNumber, String authorKey);

        /** The name of a file of the group in its folder, one no other file there has. */
        String localName(String displayName, String groupId);

        /** The words of a file's row. */
        String text(String displayName, long size);

        /** Whether the group's chat is on screen. */
        boolean viewing(String groupId);

        /** Stores a new row, and an empty file at its place so no other row takes its name: its id, or -1. */
        long store(GroupMessage m, boolean viewing);

        /** The row of a file without its bytes takes the place of a name of its own: an empty file there. */
        void place(GroupMessage row, String displayName);

        /** Writes the fields of a row here that a record, a 01 03, a preview or a BEGIN changed, and draws it again. */
        void update(GroupMessage row);

        /** Writes the bytes of a row's file at its place. */
        boolean write(GroupMessage row, byte[] bytes);

        /** Hashes the row's file off the thread of toxcore, and runs {@code then} when its bytes have that hash. */
        void whenHashed(GroupMessage row, byte[] sha256, Runnable then);

        /** Tells of a new row of the file, under the mutes of the group and of its member and the budget of a run. */
        void tell(GroupMessage m, long rowId, String displayName);

        /**
         * Whether the row waits for a tap from its record on, after a restart too (GRP-28, rule 5), as on iOS: a row
         * of Khandaq Community, and one that does not keep its author's signature whose author is not in the group.
         * Not one the downloads setting or a member hidden here keep back, which comes by itself once they take it.
         */
        boolean waitsFromItsRecord(GroupMessage row);

        /** Asks for its bytes when the downloads setting takes them by themselves and its author is online. */
        void fetch(GroupMessage m);

        /** A member that holds the row's file came as a source of its bytes (HelperGroup.group_file_source_came). */
        void sourceCame(GroupMessage row);

        /** The row of the group with the message's id, or null when it went. */
        @Nullable
        GroupMessage row(String groupId, String msgIdHash);

        /** Whether the person tapped the row's file this run (HelperGroup.mark_ngc_manual_download_requested). */
        boolean tapped(GroupMessage row);

        /** Whether the row's file stopped here: declined, cancelled, or kept out by the group's moderation. */
        boolean stopped(GroupMessage row);

        /** Whether the row's file was given up after a minute with no chunk (NgcFileNackBudget). */
        boolean givenUp(GroupMessage row);

        /** The row waits for a tap from now on, after a restart too (HelperGroup.mark_ngc_waits_for_tap). */
        void waitsForTap(GroupMessage row);

        /** Whether the row asked for its bytes here, this run or before a restart (HelperGroup.is_ngc_asked_here). */
        boolean askedHere(GroupMessage row);

        /**
         * The row asked for its bytes here: kept so after a restart too, and it waits for a tap no more
         * (HelperGroup.mark_ngc_asked_here).
         */
        void asked(GroupMessage row);

        /** A record that verifies came from a member, this old (NgcHistoryCatchUpClient.rowCame). */
        void proved(String groupId, String senderKey, long ageSeconds);

        /**
         * KHANDAQ (GRP-28, docs/NETWORK.md rule 74): whether a record of time {@code tsSeconds} from the member of
         * {@code senderKey} is a row of the long catch-up of a group whose privacy reads as private: a member that
         * catch-up asked, while its 60 s are open, the time from its since to 5 minutes ahead
         * (NgcHistoryCatchUpClient.takesPrivate).
         */
        boolean takesPrivate(long groupNumber, String groupId, String senderKey, long tsSeconds);

        /**
         * Such a record verified, stored or naming a row here: its member serves 60 s more, and the catch-up that asked
         * it ends (NgcHistoryCatchUpClient.privateRowCame).
         */
        void privateRowCame(String groupId, String senderKey);
    }

    static final Device APP = new Device()
    {
        @Nullable
        @Override
        public String ourKey(final long groupNumber)
        {
            return HelperGroup.tox_group_self_get_public_key__wrapper(groupNumber);
        }

        @Override
        public boolean mutedOrKicked(final String groupId, final String memberKey)
        {
            return HelperGroup.is_group_muted_or_kicked_peer(groupId, memberKey);
        }

        @Override
        public int session(final String groupId, final String senderKey, final long tsSeconds)
        {
            return NewMemberHistoryClient.accept(groupId, senderKey, tsSeconds);
        }

        @Override
        public boolean sessionTakes(final String groupId, final String senderKey)
        {
            return NewMemberHistoryClient.recordCame(groupId, senderKey);
        }

        @Override
        public boolean takesRecent(final long groupNumber, final boolean sessionRow)
        {
            return NgcHistoryPrivacy.takesRecent(groupNumber, sessionRow);
        }

        @Override
        public boolean deleted(final String groupId, final String authorKey, final String fileIdHex)
        {
            return HelperMessageDelete.isDeletedGroupFile(groupId, authorKey, fileIdHex);
        }

        @Override
        public boolean keptOut(final String groupId, final String authorKey, final String fileIdHex,
                               final long tsSeconds)
        {
            return !GroupModeration.admitsHistory(groupId, authorKey, GroupModerationRules.WHAT_FILE, fileIdHex,
                                                  tsSeconds * 1000L);
        }

        @Override
        public List<GroupMessage> rowsOf(final String groupId, final String fileIdHex)
        {
            final List<GroupMessage> out = new ArrayList<>();
            final String group = groupId.toLowerCase(Locale.ROOT);
            final String upper = fileIdHex.toUpperCase(Locale.ROOT);
            final String lower = fileIdHex.toLowerCase(Locale.ROOT);
            out.addAll(orma.selectFromGroupMessage().group_identifierEq(group).msg_id_hashEq(upper).toList());
            if (!lower.equals(upper))
            {
                out.addAll(orma.selectFromGroupMessage().group_identifierEq(group).msg_id_hashEq(lower).toList());
            }
            return out;
        }

        @Override
        public boolean bytesHere(final GroupMessage row)
        {
            return HelperFiletransfer.isGroupMessageMediaReady(row, null);
        }

        @Override
        public boolean receiving(final GroupMessage row)
        {
            return NgcGroupFileTransfer.hasIncomingAssemblyInProgress(row.group_identifier, row.msg_id_hash)
                   || HelperGroup.is_ngc_transfer_started(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public boolean takes(final GroupMessage row, final long size)
        {
            return HelperGroup.ngc_incoming_download_allowed(row.group_identifier, row.msg_id_hash, nameOf(row),
                                                             size, row.tox_group_peer_pubkey);
        }

        @Override
        public boolean fits(final String groupId, final int bytes)
        {
            return NgcHistorySyncBudget.fits(HelperGroup.seeded_history_sync_budget(groupId), bytes);
        }

        @Override
        public void booked(final String groupId, final int bytes)
        {
            NgcHistorySyncBudget.recordAccepted(HelperGroup.seeded_history_sync_budget(groupId), bytes);
        }

        @Override
        public String peerName(final String groupId, final String authorKey, final String nameCame)
        {
            return HelperGroup.resolve_synced_peer_name(groupId, authorKey,
                                                        HelperGroup.get_group_peernum_from_peer_pubkey(groupId,
                                                                                                       authorKey),
                                                        nameCame);
        }

        @Override
        public int role(final long groupNumber, final String authorKey)
        {
            return HelperGroup.member_role_for_row(groupNumber, authorKey);
        }

        @Override
        public String localName(final String displayName, final String groupId)
        {
            return HelperFiletransfer.get_incoming_filetransfer_local_filename(displayName, groupId);
        }

        @Override
        public String text(final String displayName, final long size)
        {
            return HelperFiletransfer.buildOutgoingFileMessageText(MainActivity.context_s, displayName, size);
        }

        @Override
        public boolean viewing(final String groupId)
        {
            return HelperGroup.is_viewing_group_message_list(groupId);
        }

        @Override
        public long store(final GroupMessage m, final boolean viewing)
        {
            final long id = HelperGroup.insert_into_group_message_db(m, viewing);
            if (id >= 0)
            {
                emptyFileAt(m);
                HelperFriend.refresh_chat_list_group_row_wrapper(m.group_identifier);
            }
            return id;
        }

        @Override
        public void place(final GroupMessage row, final String displayName)
        {
            final String before = row.filename_fullpath;
            row.file_name = localName(displayName, row.group_identifier);
            row.filename_fullpath = row.path_name + row.file_name;
            emptyFileAt(row);
            try
            {
                final info.guardianproject.iocipher.File old = new info.guardianproject.iocipher.File(before);
                if (old.exists() && old.length() == 0L)
                {
                    old.delete();
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "place:EE:" + e.getMessage());
            }
        }

        @Override
        public void update(final GroupMessage row)
        {
            orma.updateGroupMessage().idEq(row.id).TRIFA_SYNC_TYPE(row.TRIFA_SYNC_TYPE).file_name(row.file_name).
                    file_name_came(row.file_name_came).filename_fullpath(row.filename_fullpath).
                    filesize(row.filesize).text(row.text).file_sig_ts(row.file_sig_ts).
                    file_sha256(row.file_sha256).file_sig(row.file_sig).file_tail_sha256(row.file_tail_sha256).
                    execute();
            HelperGroup.update_group_message_in_list(row);
            HelperFriend.refresh_chat_list_group_row_wrapper(row.group_identifier);
        }

        @Override
        public boolean write(final GroupMessage row, final byte[] bytes)
        {
            HelperFiletransfer.save_group_incoming_file(row.path_name, row.file_name, bytes, 0, bytes.length);
            return HelperFiletransfer.mediaFileLength(row.filename_fullpath) == bytes.length;
        }

        @Override
        public void whenHashed(final GroupMessage row, final byte[] sha256, final Runnable then)
        {
            GroupFileSignature.offTheToxThread(() -> {
                try
                {
                    if (LargeFileOffer.hasHash(row.filename_fullpath, sha256))
                    {
                        then.run();
                    }
                }
                catch (Exception e)
                {
                    Log.i(TAG, "whenHashed:EE:" + e.getMessage());
                }
            });
        }

        @Override
        public void tell(final GroupMessage m, final long rowId, final String displayName)
        {
            if (AutoDeleteGroup.fileTold(m.group_identifier, rowId) && NgcHistorySyncBudget.allowNotification(
                    HelperGroup.seeded_history_sync_budget(m.group_identifier), System.currentTimeMillis()))
            {
                HelperGroup.notify_incoming_group_file(m.group_identifier, m, displayName);
            }
        }

        @Override
        public boolean waitsFromItsRecord(final GroupMessage row)
        {
            return KhandaqCommunity.isCommunity(row.group_identifier)
                   || (!GroupFileSources.sourced(row) && !HelperGroup.is_group_message_sender_online(row));
        }

        @Override
        public void fetch(final GroupMessage m)
        {
            HelperGroup.schedule_auto_retry_group_file_download(m);
        }

        @Override
        public void sourceCame(final GroupMessage row)
        {
            HelperGroup.group_file_source_came(row);
        }

        @Nullable
        @Override
        public GroupMessage row(final String groupId, final String msgIdHash)
        {
            return HelperGroup.find_group_message_by_msg_id_hash(groupId, msgIdHash);
        }

        @Override
        public boolean tapped(final GroupMessage row)
        {
            return HelperGroup.is_ngc_manual_download_requested(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public boolean stopped(final GroupMessage row)
        {
            return HelperGroup.is_ngc_incoming_stopped(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public boolean givenUp(final GroupMessage row)
        {
            return NgcGroupFileTransfer.hasGivenUpReceive(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public void waitsForTap(final GroupMessage row)
        {
            HelperGroup.mark_ngc_waits_for_tap(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public boolean askedHere(final GroupMessage row)
        {
            return HelperGroup.is_ngc_asked_here(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public void asked(final GroupMessage row)
        {
            HelperGroup.mark_ngc_asked_here(row.group_identifier, row.msg_id_hash);
        }

        @Override
        public void proved(final String groupId, final String senderKey, final long ageSeconds)
        {
            NgcHistoryCatchUpClient.rowCame(groupId, senderKey, ageSeconds);
        }

        @Override
        public boolean takesPrivate(final long groupNumber, final String groupId, final String senderKey,
                                    final long tsSeconds)
        {
            return NgcHistoryPrivacy.isPrivate(groupNumber)
                   && NgcHistoryCatchUpClient.takesPrivate(groupId, senderKey, tsSeconds);
        }

        @Override
        public void privateRowCame(final String groupId, final String senderKey)
        {
            NgcHistoryCatchUpClient.privateRowCame(groupId, senderKey);
        }
    };

    private static volatile Device device = APP;

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): how many rows of the history of a chat
     * ask for their bytes by themselves at once, as on iOS (kOCTGroupFileRecordFetchesMost): a serve carries up to 64
     * records.
     */
    static final int COMING_MOST = 4;
    /** The rows of the history of each chat asked for this run, by themselves or on a tap: their ids, by group. */
    private static final Map<String, Set<String>> coming = new HashMap<>();

    private GroupFileRecordClient()
    {
    }

    /** The tests' device; null puts the app's back. */
    static void useForTest(@Nullable final Device testDevice)
    {
        device = (testDevice == null) ? APP : testDevice;
        synchronized (coming)
        {
            coming.clear();
        }
    }

    /** The packet callback of a member's packets to us alone: a record of a file, in a serve of the history. */
    static void onPacket(final long groupNumber, final long peerId, final byte[] data, final long length)
    {
        try
        {
            if (data == null || length > data.length)
            {
                return;
            }
            final GroupFileRecord.Record r = GroupFileRecord.read(data, (int) length);
            if (r == null)
            {
                Log.i(TAG, "a record that does not hold, dropped");
                return;
            }
            final String groupId = HelperGroup.tox_group_by_groupnum__wrapper(groupNumber);
            final String senderKey = HelperGroup.tox_group_peer_get_public_key__wrapper(groupNumber, peerId);
            final int came = take(groupNumber, groupId, senderKey, r, System.currentTimeMillis());
            Log.i(TAG, "record " + r.fileIdHex.substring(0, 8) + " signed=" + r.signed() + " withheld=" + r.withheld()
                       + " tail=" + r.tail.length + ": " + came);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onPacket:EE:" + e.getMessage());
        }
    }

    /**
     * A record that came from the member of {@code senderKey} (rule 5): dropped, a new row of its file before its
     * bytes, held (a row of the file is here), or naming the row here.
     */
    static int take(final long groupNumber, @Nullable final String groupId, @Nullable final String senderKey,
                    @Nullable final GroupFileRecord.Record r, final long nowMs)
    {
        if (groupId == null || groupId.isEmpty() || senderKey == null || senderKey.isEmpty() || r == null)
        {
            return DROPPED;
        }
        final Device d = device;
        final String author = r.authorHex;
        // Our own files are here; a muted or kicked member's come from nowhere; no file of v1 has such a size.
        if (NgcHistoryDowngradePolicy.claimsOwnKey(d.ourKey(groupNumber), author) || d.mutedOrKicked(groupId, author)
            || !sizeTaken(r.size))
        {
            return DROPPED;
        }
        final int session = d.session(groupId, senderKey, r.ts);
        final boolean sessionRow = session == NewMemberHistory.ACCEPT_SESSION;
        // KHANDAQ (docs/NETWORK.md C6 rule 38): a record of the long catch-up, older than 200 minutes, is taken back to
        // 24 hours and 5 minutes when it is signed and verifies, which is known below.
        final boolean catchUp = session == NewMemberHistory.ACCEPT_TODAY
                                && NgcHistoryCatchUp.byAge(nowMs / 1000L - r.ts) == NgcHistoryCatchUp.AGE_PROVED;
        // KHANDAQ (GRP-28, docs/NETWORK.md rule 74): in a group whose privacy reads as private, a record of the long
        // catch-up, from a member it asked while its 60 s are open, its time from since to 5 minutes ahead: taken
        // whatever its age, only signed and verifying, which is known below, against the budget of a run.
        final boolean privateRow = session == NewMemberHistory.ACCEPT_TODAY
                                   && d.takesPrivate(groupNumber, groupId, senderKey, r.ts);
        // KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rule 36): nor one that the group's moderation keeps out.
        if ((!privateRow && !catchUp && !inWindow(session, r.ts, nowMs / 1000L))
            || !(privateRow || d.takesRecent(groupNumber, sessionRow))
            || (sessionRow && !d.sessionTakes(groupId, senderKey)) || d.deleted(groupId, author, r.fileIdHex)
            || d.keptOut(groupId, author, r.fileIdHex, r.ts))
        {
            return DROPPED;
        }
        final int proof = GroupFileSignature.recordProof(groupId, r);
        if (proof == GroupFileSignature.RECORD_FORGED)
        {
            Log.i(TAG, "a record whose signature does not verify, dropped");
            return DROPPED;
        }
        final boolean proved = proof == GroupFileSignature.RECORD_PROVED;
        if (proved && privateRow)
        {
            // KHANDAQ (GRP-28, rule 74): stored or already here, it keeps its member's 60 s open and ends the
            // catch-up that asked it.
            d.privateRowCame(groupId, senderKey);
        }
        else if (proved)
        {
            // KHANDAQ (docs/NETWORK.md C6 rule 35): older than 130 minutes, stored or already here, it answers the
            // catch-up that asked the member who sent it.
            d.proved(groupId, senderKey, nowMs / 1000L - r.ts);
        }
        if ((catchUp || privateRow) && !proved)
        {
            return DROPPED;
        }
        final String display = displayNameOf(r);
        final List<GroupMessage> here = d.rowsOf(groupId, r.fileIdHex);
        if (!here.isEmpty())
        {
            if (!proved)
            {
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a record its author sent proves the caption in
                // the fields of its tail for the author's rows of its file here, which it does not name.
                if (senderKey.equalsIgnoreCase(author))
                {
                    for (final GroupMessage row : here)
                    {
                        if (author.equalsIgnoreCase(row.tox_group_peer_pubkey))
                        {
                            GroupBeginCaption.fromRecord(row, row.id,
                                                         BeginFields.ofRecordTail(r.fileId, r.name, r.tail),
                                                         senderKey, false);
                        }
                    }
                }
                return HELD;
            }
            final int came = nameHere(groupId, here, r, display, senderKey, nowMs);
            // KHANDAQ (task 41, DESIGN-ngc-signed-history-sync.md section 12 rule 6): a member whose record says it
            // holds the file is a source of its bytes, the first when its record named the row.
            GroupFileSources.recordCame(groupId, r.fileIdHex, author, senderKey, r.holds(), came == NAMED, nowMs);
            if (r.holds())
            {
                for (final GroupMessage row : here)
                {
                    d.sourceCame(row);
                }
            }
            return came;
        }
        final int cost = r.tail.length;
        if (!sessionRow && !d.fits(groupId, cost))
        {
            return DROPPED;
        }
        final boolean senderIsAuthor = senderKey.equalsIgnoreCase(author);
        final boolean viewing = d.viewing(groupId);
        final GroupMessage m = rowOf(groupNumber, groupId, senderKey, r, proved, senderIsAuthor, sessionRow, display,
                                     viewing, nowMs);
        if (r.tail.length > 0)
        {
            // Its row is drawn with it from the first time (docs/LARGE-FILES.md section 11.3).
            BeginTail.keep(r.fileIdHex, BeginTail.ofRecord(r.fileId, r.name, r.tail));
            // KHANDAQ (GRP-28, rule 5): a row the record proves, only with the tail of the hash it signed.
            GroupFileTailBook.forDrawing(m, r.tail);
        }
        final long rowId = d.store(m, viewing);
        if (rowId < 0)
        {
            return DROPPED;
        }
        m.id = rowId;
        if (!sessionRow)
        {
            d.booked(groupId, cost);
        }
        if (proved && r.tail.length > 0)
        {
            // Kept with the signature it proves, for the records this device serves of it (rule 11).
            GroupFileTails.keep(groupId, r.fileIdHex, r.tail, nowMs);
            // KHANDAQ (GRP-28, rule 5): and with its row, which is drawn with it as long as it lives.
            GroupFileTailBook.keep(m, r.tail);
        }
        else if (r.tail.length > 0)
        {
            // KHANDAQ (GRP-28, rule 5): a row the record proves nothing of keeps it too, under the hash the record
            // said, for its drawing alone: this device serves no record of a row of the history (F-6).
            GroupFileTailBook.keep(m, r.tail);
        }
        if (proved)
        {
            // KHANDAQ (task 41, section 12 rule 6): the member whose record made the row is its first source when its
            // record says it holds the file.
            GroupFileSources.recordCame(groupId, r.fileIdHex, author, senderKey, r.holds(), true, nowMs);
        }
        // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of its tail, from the member
        // that sent the record, before the row is told: proved when the author's signature or the author's own record
        // proves it, else naming nobody; a tail the record withheld brings none.
        GroupBeginCaption.fromRecord(m, rowId, BeginFields.ofRecordTail(r.fileId, r.name, r.tail), senderKey, proved);
        if (tells(sessionRow, proved, senderIsAuthor, m.sent_timestamp, nowMs))
        {
            d.tell(m, rowId, display);
        }
        // A file of one packet comes whole in the 01 03 right after its record; a picture of a session may come as
        // a preview right after it, at the place its bytes would take.
        if (NgcGroupFileTransfer.shouldUseChunkedTransfer(r.size))
        {
            if (sessionRow)
            {
                // KHANDAQ (GRP-28, rule 5): a row of a new member's session waits for a tap, whatever comes after.
                d.waitsForTap(m);
            }
            else if (d.waitsFromItsRecord(m))
            {
                // KHANDAQ (GRP-28, rule 5): so does a row of Khandaq Community, and one that does not keep its
                // author's signature whose author is away, as on iOS. Any other row asks as before: one the downloads
                // setting or a member hidden here keep back comes by itself once they take it, under the count, and
                // one that keeps its author's signature asks once one of its sources comes when none is in the group.
                d.waitsForTap(m);
            }
            else
            {
                d.fetch(m);
            }
        }
        return STORED;
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5, docs/LARGE-FILES.md section 2): whether
     * {@code row} asks for its bytes now, for each path that asks (HelperGroup.retry_group_incoming_file_download and
     * kickstart_incoming_chunked_file_transfer). A row of the history of a file in chunks asks by itself only while
     * fewer than {@link #COMING_MOST} rows of the history of its chat come: those asked this run, by themselves or on a
     * tap, whose bytes are not whole, that did not stop, were not given up and are still here. Past them a row that
     * never asked here waits for a tap from now on; one that did, given up since or coming when the app closed, stays
     * as it is, as on iOS. A tap is never refused, nor a row whose bytes come already; both count. A row that asks is
     * kept so, after a restart too, for its BEGIN (beginTakes), and waits for a tap no more. Any other row asks.
     */
    static boolean asks(@Nullable final GroupMessage row)
    {
        if (row == null || row.direction != 0 || !row.was_synced || row.group_identifier == null
            || row.msg_id_hash == null)
        {
            return true;
        }
        final Device d = device;
        final boolean tapped = d.tapped(row);
        if (!tapped && !NgcGroupFileTransfer.shouldUseChunkedTransfer(row.filesize))
        {
            return true;
        }
        final String groupId = row.group_identifier.toLowerCase(Locale.ROOT);
        final String id = row.msg_id_hash.toLowerCase(Locale.ROOT);
        final boolean asks;
        synchronized (coming)
        {
            Set<String> ids = coming.get(groupId);
            if (ids == null)
            {
                ids = new HashSet<>();
                coming.put(groupId, ids);
            }
            asks = ids.contains(id) || tapped || d.receiving(row) || fewerComing(d, groupId, ids);
            if (asks)
            {
                ids.add(id);
            }
        }
        if (asks)
        {
            d.asked(row);
        }
        else if (!d.askedHere(row))
        {
            // Only a row that never asked here waits; one that did, given up since or coming when the app closed,
            // stays as it is, as on iOS, and its BEGIN is taken (beginTakes).
            d.waitsForTap(row);
        }
        return asks;
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): whether a BEGIN that a member sends takes
     * the row it names, as on iOS (takesIncomingGroupFileWithGroupNumber:...). A row of the history of a file in chunks
     * takes it only when it asked here, by itself or on a tap, this run or before a restart: one that comes, one
     * tapped, one whose bytes come already, one given up; whatever the count, which it then joins again. One that never
     * asked takes none, even under the count, and stays as it is. One that waits for a tap, or that stopped here, gets
     * no BEGIN this far: the downloads setting says no first (HelperGroup.ngc_incoming_download_allowed). Any other
     * row, and a file with no row yet, takes it.
     */
    static boolean beginTakes(@Nullable final GroupMessage row)
    {
        if (row == null || row.direction != 0 || !row.was_synced || row.group_identifier == null
            || row.msg_id_hash == null)
        {
            return true;
        }
        final Device d = device;
        final boolean tapped = d.tapped(row);
        if (!tapped && !NgcGroupFileTransfer.shouldUseChunkedTransfer(row.filesize))
        {
            return true;
        }
        final boolean takes = tapped || d.receiving(row) || d.askedHere(row);
        if (takes)
        {
            final String groupId = row.group_identifier.toLowerCase(Locale.ROOT);
            synchronized (coming)
            {
                Set<String> ids = coming.get(groupId);
                if (ids == null)
                {
                    ids = new HashSet<>();
                    coming.put(groupId, ids);
                }
                ids.add(row.msg_id_hash.toLowerCase(Locale.ROOT));
            }
            d.asked(row);
        }
        return takes;
    }

    /** Whether fewer than COMING_MOST of {@code ids} still come: a row whole, stopped, given up or gone comes no more. */
    private static boolean fewerComing(final Device d, final String groupId, final Set<String> ids)
    {
        final Iterator<String> it = ids.iterator();
        while (it.hasNext())
        {
            final GroupMessage other = d.row(groupId, it.next());
            if (other == null || d.bytesHere(other) || d.stopped(other) || d.givenUp(other))
            {
                it.remove();
            }
        }
        return ids.size() < COMING_MOST;
    }

    /** Whether a record of the 130 minutes, or of a new member's session, is within its time (rule 5). */
    static boolean inWindow(final int session, final long tsSeconds, final long nowSeconds)
    {
        if (session == NewMemberHistory.ACCEPT_DROP)
        {
            return false;
        }
        if (session == NewMemberHistory.ACCEPT_SESSION)
        {
            return true;
        }
        return tsSeconds <= nowSeconds + AHEAD_SECONDS && tsSeconds >= nowSeconds - PAST_SECONDS;
    }

    /** Whether a record says a size a file of v1 can have: 1 byte to 200 MiB. */
    static boolean sizeTaken(final long size)
    {
        return size >= 1L && size <= KHANDAQ_V1_FILE_TRANSFER_BYTES;
    }

    /** Whether a new row of a record tells of itself: as a row of the history with the same proof does (section 10). */
    static boolean tells(final boolean sessionRow, final boolean proved, final boolean senderIsAuthor,
                         final long sentMs, final long nowMs)
    {
        return !sessionRow && NgcHistoryDowngradePolicy.allowsNotification(proved, senderIsAuthor)
               && NgcHistoryDowngradePolicy.isRecentEnoughToNotify(sentMs, nowMs);
    }

    /** The name a record shows, read as a BEGIN's is. */
    static String displayNameOf(final GroupFileRecord.Record r)
    {
        return NgcGroupFileTransfer.resolveDisplayFilename(r.name, 0, r.name.length);
    }

    /** The new row of a record: a file of theirs before its bytes, kept read and quiet in a new member's session. */
    static GroupMessage rowOf(final long groupNumber, final String groupId, final String senderKey,
                              final GroupFileRecord.Record r, final boolean proved, final boolean senderIsAuthor,
                              final boolean sessionRow, final String display, final boolean viewing, final long nowMs)
    {
        final Device d = device;
        final String group = groupId.toLowerCase(Locale.ROOT);
        final GroupMessage m = new GroupMessage();
        m.is_new = !sessionRow && !viewing;
        m.read = sessionRow;
        m.tox_group_peer_pubkey = r.authorHex;
        m.direction = 0;
        m.TOX_MESSAGE_TYPE = 0;
        m.private_message = 0;
        m.group_identifier = group;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        // Dated by its time, never later than it came (docs/LARGE-FILES.md section 12).
        NgcGroupFileTransfer.dateTheirFile(m, r.ts * 1000L, nowMs);
        m.was_synced = true;
        m.TRIFA_SYNC_TYPE = (proved || senderIsAuthor)
                            ? TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value
                            : TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
        // The member that relayed it (section 11, rule 5): the one whose serve stored it (docs/AUTO-DELETE.md 8.1).
        m.tox_group_peer_pubkey_syncer_01 = senderKey;
        m.path_name = VFS_PREFIX + VFS_FILE_DIR + "/" + group + "/";
        m.file_name = d.localName(display, group);
        m.file_name_came = display;
        m.filename_fullpath = m.path_name + m.file_name;
        m.storage_frame_work = false;
        m.filesize = r.size;
        m.text = d.text(display, r.size);
        m.msg_id_hash = r.fileIdHex;
        m.message_id_tox = "";
        // The name this device knows its author by beats the one the record says (docs/NAMES.md section 9).
        m.tox_group_peername = d.peerName(group, r.authorHex, NameRules.decodeWire(r.authorName));
        m.tox_group_peer_role = d.role(groupNumber, r.authorHex);
        if (proved)
        {
            keepSignature(m, r);
        }
        else
        {
            // KHANDAQ (GRP-28, section 12 rule 5): the hash of the tail the record says, sent or withheld, so that the
            // row is drawn only with a tail of that hash (BeginTail.drawn). The record's word, not a proof: the row
            // keeps no signature, so it is no source of its file (GroupFileSources.sourced), no holder serves it
            // (GroupFileHolderServe), and as a row of the history it gets no record from this device (F-6).
            m.file_tail_sha256 = NgcHskStore.toHex(r.tailSha256);
        }
        return m;
    }

    /**
     * Whether a record that proves its author names a row of its file here (rule 5): a member's row nobody named, of
     * the author the record names, with the size and the name it signed.
     */
    static boolean namedBy(final GroupMessage row, final GroupFileRecord.Record r, final String display)
    {
        return ofItsAuthor(row, r, display)
               && row.TRIFA_SYNC_TYPE == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value;
    }

    /** Whether {@code row} is a member's row of the file of the author the record names, of its size and its name. */
    private static boolean ofItsAuthor(final GroupMessage row, final GroupFileRecord.Record r, final String display)
    {
        return row.direction == 0 && row.TRIFA_MESSAGE_TYPE == TRIFA_MSG_FILE.value
               && r.authorHex.equalsIgnoreCase(row.tox_group_peer_pubkey) && row.filesize == r.size
               && display.equals(row.file_name_came);
    }

    /**
     * The rows of the file here that a proved record names: at once, or once their bytes have the signed hash. A row of
     * the author's file named already, or of its author first-hand, takes the caption of the tail the author signed
     * (captionOf).
     */
    private static int nameHere(final String groupId, final List<GroupMessage> here, final GroupFileRecord.Record r,
                                final String display, final String senderKey, final long nowMs)
    {
        final Device d = device;
        int came = HELD;
        for (final GroupMessage row : here)
        {
            if (!namedBy(row, r, display))
            {
                if (ofItsAuthor(row, r, display))
                {
                    captionOf(row, r, senderKey);
                }
                continue;
            }
            final Runnable name = () -> {
                row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
                keepSignature(row, r);
                if (r.tail.length > 0)
                {
                    GroupFileTails.keep(groupId, r.fileIdHex, r.tail, nowMs);
                    // KHANDAQ (GRP-28, rule 5): before the row is drawn again with its signature.
                    GroupFileTailBook.keep(row, r.tail);
                }
                d.update(row);
                captionOf(row, r, senderKey);
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): and the rows of a caption its author proved
                // name the author from now on, as the row does.
                GroupBeginCaption.onFileNamed(row);
            };
            if (d.bytesHere(row))
            {
                d.whenHashed(row, r.sha256, name);
            }
            else
            {
                name.run();
            }
            came = NAMED;
        }
        return came;
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the caption in the fields of the tail the author of a proved
     * record signed, from the member that sent the record, for the row of its file here: when the row has none, or in
     * place of one nothing proved; the rows of one that came in a tail of that hash take the proof of the row.
     */
    private static void captionOf(final GroupMessage row, final GroupFileRecord.Record r, final String senderKey)
    {
        GroupBeginCaption.fromRecord(row, row.id, BeginFields.ofRecordTail(r.fileId, r.name, r.tail), senderKey, true);
        GroupBeginCaption.named(row, r.tailSha256);
    }

    private static void keepSignature(final GroupMessage row, final GroupFileRecord.Record r)
    {
        row.file_sig_ts = r.ts;
        row.file_sha256 = NgcHskStore.toHex(r.sha256);
        row.file_sig = NgcHskStore.toHex(r.sig);
        row.file_tail_sha256 = NgcHskStore.toHex(r.tailSha256);
    }

    // =============================================================================================
    // What comes after a record: a 01 03, a preview, the author's BEGIN
    // =============================================================================================

    /**
     * What a 01 03 does to the row of its file that is here (rule 5). A row that waits for its bytes takes them: when
     * it keeps its author's signature, only bytes with the signed hash and size; a row the history brought without
     * one, any bytes, and its author, serving them, names it; a row its author's own record or 01 03 named, only from
     * that author. Never a row whose bytes are here, a row of ours, or a live row without a signature, whose bytes come
     * from its author's transfer.
     */
    static int fillOf(final GroupMessage row, final String syncerKey, final boolean bytesHere, final byte[] bytes)
    {
        if (bytesHere || row.direction != 0 || row.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value)
        {
            return FILL_NONE;
        }
        final byte[] signed = NgcHskStore.fromHex(row.file_sha256);
        if (signed != null && signed.length == GroupFileSignature.SHA256_SIZE)
        {
            return (bytes.length == row.filesize && Arrays.equals(signed, NgcHistSig.sha256Public(bytes))) ? FILL
                                                                                                         : FILL_NONE;
        }
        if (!row.was_synced)
        {
            return FILL_NONE;
        }
        final boolean fromAuthor = syncerKey.equalsIgnoreCase(row.tox_group_peer_pubkey);
        if (row.TRIFA_SYNC_TYPE == TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value)
        {
            return fromAuthor ? FILL_AND_NAME : FILL;
        }
        return fromAuthor ? FILL : FILL_NONE;
    }

    /**
     * A 01 03 from the member of {@code syncerKey} of a file whose row is here (handle_incoming_sync_group_file): its
     * bytes fill the row when fillOf says so, the downloads setting takes them, and, outside a new member's session,
     * the budget of a run holds them. Returns whether they did.
     */
    static boolean fill(@Nullable final GroupMessage row, @Nullable final String syncerKey,
                        @Nullable final byte[] bytes, final boolean sessionRow)
    {
        try
        {
            if (row == null || syncerKey == null || bytes == null || bytes.length < 1)
            {
                return false;
            }
            final Device d = device;
            final int how = fillOf(row, syncerKey, d.bytesHere(row) || d.receiving(row), bytes);
            if (how == FILL_NONE || !d.takes(row, bytes.length)
                || (!sessionRow && !d.fits(row.group_identifier, bytes.length)))
            {
                return false;
            }
            if (!d.write(row, bytes))
            {
                return false;
            }
            if (!sessionRow)
            {
                d.booked(row.group_identifier, bytes.length);
            }
            row.filesize = bytes.length;
            row.text = d.text(nameOf(row), bytes.length);
            if (how == FILL_AND_NAME)
            {
                row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
            }
            d.update(row);
            if (how == FILL_AND_NAME)
            {
                // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the rows of a caption its author proved name the
                // author from now on, as the row does.
                GroupBeginCaption.onFileNamed(row);
            }
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "fill:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * A preview (02 62) of a new member's session right after its record (rule 5): it gives the row that record made
     * its picture, as a preview (docs/DESIGN-history-new-members.md rule 31), rather than a second row. Only the row
     * of a record of the same server, while none of its bytes are here or coming, when the downloads setting takes
     * it; else the row waits for its bytes. Returns whether it did.
     */
    static boolean previewOver(@Nullable final GroupMessage row, @Nullable final String serverKey,
                               @Nullable final byte[] jpeg)
    {
        try
        {
            if (row == null || serverKey == null || jpeg == null || jpeg.length < 1 || row.direction != 0
                || row.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value || !row.was_synced
                || !serverKey.equalsIgnoreCase(row.tox_group_peer_pubkey_syncer_01))
            {
                return false;
            }
            final Device d = device;
            if (d.bytesHere(row) || d.receiving(row) || !d.takes(row, jpeg.length) || !d.write(row, jpeg))
            {
                return false;
            }
            row.filesize = jpeg.length;
            row.text = d.text(nameOf(row), jpeg.length);
            d.update(row);
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "previewOver:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * The author's own BEGIN of the file, from the author's peer (rule 5): it names the row of the file that is
     * nobody's and waits for its bytes, as the author's live copy names a text (section 10), and the row says the
     * name, the size and the tail the BEGIN says. Returns whether it named it.
     */
    static boolean namedByItsBegin(@Nullable final GroupMessage row, @Nullable final String beginFromKey,
                                   @Nullable final String displayName, final long totalSize)
    {
        try
        {
            if (row == null || beginFromKey == null || displayName == null || displayName.isEmpty()
                || totalSize < 1L || row.direction != 0 || row.TRIFA_MESSAGE_TYPE != TRIFA_MSG_FILE.value
                || row.TRIFA_SYNC_TYPE != TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED.value
                || !beginFromKey.equalsIgnoreCase(row.tox_group_peer_pubkey))
            {
                return false;
            }
            final Device d = device;
            if (d.bytesHere(row))
            {
                return false;
            }
            row.TRIFA_SYNC_TYPE = TRIFAGlobals.TRIFA_SYNC_TYPE.TRIFA_SYNC_TYPE_NGC_PEERS.value;
            if (!displayName.equals(row.file_name_came))
            {
                // Kept under the name its author gave it: the one it had was the record's, of the member that relayed
                // it, and its kind is read from that name.
                d.place(row, displayName);
            }
            row.file_name_came = displayName;
            row.filesize = totalSize;
            row.text = d.text(displayName, totalSize);
            // KHANDAQ (GRP-28, rule 5): and the tail it says, as kept for its 02 52, over the one the record of another
            // member said: the row keeps the hash of that tail and is drawn only with it, kept with the row before it
            // is drawn again. Still no proof: the row keeps no signature. A BEGIN this device did not keep (its tail
            // did not hold, rule 3) leaves the hash as it was.
            final byte[] tail = GroupFileSignature.tailOfBegin(row.group_identifier, row.msg_id_hash, beginFromKey,
                                                               totalSize, System.currentTimeMillis());
            if (tail != null && !GroupFileRecordServer.keepsSignature(row))
            {
                row.file_tail_sha256 = NgcHskStore.toHex(NgcHistSig.sha256Public(tail));
                if (tail.length > 0)
                {
                    GroupFileTailBook.keep(row, tail);
                }
                else
                {
                    GroupFileTailBook.forget(row);
                }
            }
            d.update(row);
            // KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): the rows of a caption a member relayed in a tail of
            // the hash of the one this BEGIN of its author says take the proof of the row, and come from the author.
            if (tail != null)
            {
                GroupBeginCaption.namedByItsAuthor(row, NgcHistSig.sha256Public(tail));
            }
            // KHANDAQ (GRP-37, section 11.4): and the rows of a caption its author proved, whatever tail they came in,
            // name the author from now on.
            GroupBeginCaption.onFileNamed(row);
            return true;
        }
        catch (Exception e)
        {
            Log.i(TAG, "namedByItsBegin:EE:" + e.getMessage());
            return false;
        }
    }

    /**
     * The author's own BEGIN again while a transfer of its file runs, as its author answers a request for it (rule 5):
     * it names the row nobody's that the transfer fills when the row says the name and the size the BEGIN says. The
     * row does not move while its bytes come to its place.
     */
    static void namedWhileItComes(@Nullable final String groupId, @Nullable final String fileIdHex,
                                  @Nullable final String beginFromKey, @Nullable final String displayName,
                                  final long totalSize)
    {
        try
        {
            if (groupId == null || fileIdHex == null || beginFromKey == null || displayName == null)
            {
                return;
            }
            for (final GroupMessage row : device.rowsOf(groupId, fileIdHex))
            {
                if (displayName.equals(row.file_name_came) && row.filesize == totalSize)
                {
                    namedByItsBegin(row, beginFromKey, displayName, totalSize);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "namedWhileItComes:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (GRP-37, docs/LARGE-FILES.md section 11.4): a BEGIN of the file {@code fileIdHex} whose bytes are here,
     * from the member of {@code fromKey}, null when its key is not known. It names no row and opens no transfer; each
     * member's row of the file takes the caption in its fields when its author proves it, by the BEGIN being the
     * author's own or by the author's signature the row keeps over the tail it came in (GroupBeginCaption.provedBy).
     */
    static void captionOfItsBegin(@Nullable final String groupId, @Nullable final String fileIdHex,
                                  @Nullable final String fromKey, @Nullable final BeginFields.Caption caption)
    {
        try
        {
            if (groupId == null || fileIdHex == null || caption == null)
            {
                return;
            }
            for (final GroupMessage row : device.rowsOf(groupId, fileIdHex))
            {
                if (row.direction == 0 && GroupBeginCaption.provedBy(row, caption, fromKey))
                {
                    GroupBeginCaption.fromBegin(row, row.id, caption, fromKey);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "captionOfItsBegin:EE:" + e.getMessage());
        }
    }

    /** The name a row of a member's file shows: the one it came with, else the one it is kept under. */
    private static String nameOf(final GroupMessage row)
    {
        return (row.file_name_came != null && !row.file_name_came.isEmpty()) ? row.file_name_came : row.file_name;
    }

    /** An empty file at the row's place: a name in its folder that no other file takes until its bytes come. */
    private static void emptyFileAt(final GroupMessage row)
    {
        try
        {
            new info.guardianproject.iocipher.File(row.path_name).mkdirs();
            final info.guardianproject.iocipher.File f = new info.guardianproject.iocipher.File(row.filename_fullpath);
            if (!f.exists())
            {
                HelperFiletransfer.save_group_incoming_file(row.path_name, row.file_name, new byte[0], 0, 0);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "emptyFileAt:EE:" + e.getMessage());
        }
    }
}
