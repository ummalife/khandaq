package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import org.khandaq.messenger.R;

import java.io.InputStream;
import java.util.Arrays;
import java.util.Locale;

/**
 * KHANDAQ (task 14, docs/LARGE-FILES.md section 3): what the v2 offer of our group file over 200 MiB carries besides
 * its packets: the hash of the file, and the text for the members whose Khandaq drops the offer ("video.mp4 (1.2 GB):
 * update Khandaq to get this file."), sent once, right after the first BEGIN, and named in every BEGIN by its hash.
 */
final class LargeFileOffer
{
    private static final String TAG = "LargeFileOffer";
    /** The hash of a notice not chosen yet: the copy keeps the hash of the file before the file is offered. */
    static final byte[] NO_NOTICE = new byte[LargeFileRules.NOTICE_HASH_BYTES];

    private LargeFileOffer()
    {
    }

    /** "{@code name} (1.2 GB): update Khandaq to get this file." in {@code format}, the name isolated. */
    static String noticeText(final String format, final String name, final String size)
    {
        return String.format(Locale.ROOT, format, NameRules.isolate(name), size);
    }

    /** The notice in the app's language. */
    static String noticeText(final Context context, final String name, final long sizeBytes)
    {
        return noticeText(context.getString(R.string.air_file_update_notice_format), name,
                          AirByteSize.text(context, sizeBytes));
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.2 rule 2, rule 56): the notice of our file g as it goes, of
     * {@code sizeBytes}: the block of the topic that the id of the file names (12.4 rule 14), none in General, then the
     * notice of its name and size.
     */
    static String noticeText(final Context context, final GroupMessage g, final long sizeBytes)
    {
        return ForumTopicRules.blockFor(ForumTopicRules.fileTopic(g.msg_id_hash, true))
               + noticeText(context, g.file_name, sizeBytes);
    }

    /**
     * The hashes the BEGIN of {@code g} names, kept by group and message (GroupFileHashes): the file's, read once when
     * the copy did not keep it; the notice's, that of {@code notice} when it goes with this BEGIN, else the one kept.
     * Null when the file cannot be read, or when no notice was ever chosen for a BEGIN without one. KHANDAQ (GRP-28,
     * DESIGN-ngc-signed-history-sync.md section 12 rule 7): the notice's hash is kept with {@code keepNotice} alone,
     * as the notice goes to the group with this BEGIN (noticeSent). The hash of a notice that goes to each member
     * alone (NgcGroupFileTransfer.personalNotice), and the one a BEGIN with no notice for the group names, are
     * named, not kept.
     */
    @Nullable
    static GroupFileHashes.Pair hashesFor(final GroupMessage g, @Nullable final String notice,
                                          final boolean keepNotice)
    {
        final GroupFileHashes.Pair kept = GroupFileHashes.get(GroupFileHashes.G_OPTS, g.group_identifier,
                                                              g.msg_id_hash);
        byte[] file = (kept == null) ? null : kept.file;
        if (file == null)
        {
            file = NgcGroupFileTransfer.outgoingFileSha256(g);
            if (file == null)
            {
                return null;
            }
        }
        final byte[] noticeHash = (notice != null) ? LargeFileRules.noticeHash(notice)
                                                   : ((kept == null) ? null : kept.notice);
        final byte[] chosen = (noticeHash == null || Arrays.equals(noticeHash, NO_NOTICE))
                              ? fallbackNotice(g) : noticeHash;
        if (chosen == null)
        {
            return null;
        }
        final byte[] keptNotice = keepNotice ? chosen : ((kept == null) ? NO_NOTICE : kept.notice);
        if (kept == null || !Arrays.equals(kept.file, file) || !Arrays.equals(kept.notice, keptNotice))
        {
            GroupFileHashes.put(GroupFileHashes.G_OPTS, g.group_identifier, g.msg_id_hash,
                                new GroupFileHashes.Pair(file, keptNotice));
        }
        return new GroupFileHashes.Pair(file, chosen);
    }

    /** Whether the notice of {@code g} went to the group already: a notice hash is kept for it (hashesFor). */
    static boolean noticeSent(final GroupMessage g)
    {
        final GroupFileHashes.Pair kept = GroupFileHashes.get(GroupFileHashes.G_OPTS, g.group_identifier,
                                                              g.msg_id_hash);
        return (kept != null) && !Arrays.equals(kept.notice, NO_NOTICE);
    }

    /**
     * A BEGIN of a file offered before any notice was kept for it (a member's request after a restart that lost the
     * mark): the notice of the app's language now, as it was most likely sent.
     */
    @Nullable
    private static byte[] fallbackNotice(final GroupMessage g)
    {
        final Context context = MainActivity.context_s;
        return (context == null) ? null : LargeFileRules.noticeHash(noticeText(context, g, g.filesize));
    }

    /**
     * Sends the notice as an ordinary text of the group, on the thread of the send, right after the BEGIN. It is not
     * kept in our chat; when the history of a member brings it back, its BEGIN, ours, hides it here too.
     */
    static void sendNotice(final long groupNum, final String groupId, final String notice)
    {
        if (groupId == null)
        {
            sendNoticeNow(groupNum, null, notice);
            return;
        }
        // KHANDAQ (task 50, docs/LONG-TEXTS.md 7.1): a text of ours as any other, in the group's lane, so it never goes
        // between the map of a whole of ours and its last part (GroupWholeSend).
        GroupWholeSend.inLane(groupId, () -> sendNoticeNow(groupNum, groupId, notice));
    }

    private static void sendNoticeNow(final long groupNum, final String groupId, final String notice)
    {
        try
        {
            final long id = MainActivity.tox_group_send_message(groupNum, 0, notice);
            HelperGeneric.logI(TAG, "sendNotice:gn=" + groupNum + " id=" + id);
            final String self = MainActivity.tox_group_self_get_public_key(groupNum);
            LargeFileNotices.SHARED.beginCame(groupId, self, LargeFileRules.noticeHash(notice),
                                              System.currentTimeMillis());
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "sendNotice:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 3): the
     * notice to the member of {@code peerId} alone, a private text of the group, right after a BEGIN that went to
     * it, on the thread of the send, while nothing goes to the group. A private text is no part of a whole, so it
     * takes no lane of the group. It is not kept in our chat. Nothing longer than a private text holds goes
     * (AirGroupModel.PRIVATE_LIMIT_BYTES): the member's toxcore would never take it, and would hold back all that
     * follows it.
     */
    static void noticeToMember(final long groupNum, final long peerId, final String notice)
    {
        final int over = AirGroupModel.privateOverflow(notice);
        if (over > 0)
        {
            HelperGeneric.logI(TAG, "noticeToMember:not sent, bytes over the limit=" + over);
            return;
        }
        try
        {
            final int res = MainActivity.tox_group_send_private_message(groupNum, peerId, 0, notice);
            HelperGeneric.logI(TAG, "noticeToMember:gn=" + groupNum + " peer=" + peerId + " res=" + res);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "noticeToMember:EE:" + e.getMessage());
        }
    }

    /** Whether the file at {@code path}, in the encrypted store or not, has the SHA-256 {@code expected}. */
    static boolean hasHash(final String path, final byte[] expected)
    {
        try (InputStream in = HelperFiletransfer.isIocipherVirtualPath(path)
                              ? new info.guardianproject.iocipher.FileInputStream(
                                      new info.guardianproject.iocipher.File(path))
                              : new java.io.FileInputStream(path))
        {
            return Arrays.equals(GroupFileHashes.sha256Of(in), expected);
        }
        catch (Exception e)
        {
            HelperGeneric.logI(TAG, "hasHash:EE:" + e.getMessage());
            return false;
        }
    }
}
