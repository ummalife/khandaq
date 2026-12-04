package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.Filetransfer;
import com.zoffcc.applications.sorm.Message;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static com.zoffcc.applications.trifa.ToxVars.TOX_FILE_CONTROL.TOX_FILE_CONTROL_RESUME;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (inbox #106, task 14): asking a person for a file again, docs/LARGE-FILES.md section 10.
 * <p>
 * The asker: Download again on a file of theirs that waits for its sender (HelperFiletransfer
 * .retry_incoming_filetransfer) asks them with packet 164, at once while they are online, else once they come online
 * (onFriendOnline). The offer that answers is taken as before (resume_incoming_offer), which ends the ask (offered).
 * None within FileReoffer.WAIT_MS of an ask that went: its entry says so once (saysNotSentAgain) and offers Download
 * again; a later offer is still taken.
 * <p>
 * The sender: an ask (onAsked) is answered by sending the file again under its id (retry_outgoing_filetransfer) when
 * FileReoffer.serves says so (servedFile) and the person's budget allows it; nothing is answered otherwise.
 */
final class HelperFileReoffer
{
    private static final String TAG = "trifa.FileReoffer";
    /** g_opts: a file of ours to a person that the person here cancelled; an ask for it is not answered. */
    static final String SEND_STOPPED_PREFIX = "kqdmsendstop_";

    private static final ConcurrentHashMap<String, FileReoffer.Asks> asks = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, FileReoffer.Budget> budgets = new ConcurrentHashMap<>();
    /** The messages of files of theirs whose ask no offer answered in time: their entry says so. */
    private static final Set<Long> not_sent_again = ConcurrentHashMap.newKeySet();

    private HelperFileReoffer()
    {
    }

    private static String friendKey(final String friendPk)
    {
        return friendPk.toUpperCase(Locale.ROOT);
    }

    static String sendStoppedKey(final String friendPk, final String fileId)
    {
        return SEND_STOPPED_PREFIX + friendKey(friendPk) + "_" + fileId;
    }

    /** Our file to a person, cancelled here (HelperFiletransfer.cancel_outgoing_filetransfer). */
    static void markSendStopped(@Nullable final Message m)
    {
        final String fileId = (m == null) ? null : FileResume.reusableFileId(m.ft_id_anchor_hex);
        if ((fileId == null) || (m.tox_friendpubkey == null) || (m.direction != 1))
        {
            return;
        }
        HelperGeneric.set_g_opts(sendStoppedKey(m.tox_friendpubkey, fileId), "1");
    }

    /** Our file to a person sent again here (HelperFiletransfer.retry_outgoing_filetransfer): asks are served. */
    static void clearSendStopped(@Nullable final Message m)
    {
        final String fileId = (m == null) ? null : FileResume.reusableFileId(m.ft_id_anchor_hex);
        if ((fileId == null) || (m.tox_friendpubkey == null) || (m.direction != 1))
        {
            return;
        }
        HelperGeneric.del_g_opts(sendStoppedKey(m.tox_friendpubkey, fileId));
    }

    static boolean isSendStopped(final String friendPk, final String fileId)
    {
        return "1".equals(HelperGeneric.get_g_opts(sendStoppedKey(friendPk, fileId)));
    }

    // ---- the asker ----

    /** Download again on a file of theirs that no transfer carries: its sender is asked to offer it again. */
    static void ask(@Nullable final Message m)
    {
        final String fileId = (m == null) ? null : FileResume.reusableFileId(m.ft_id_anchor_hex);
        if ((fileId == null) || (m.tox_friendpubkey == null) || (m.direction != 0))
        {
            return;
        }
        not_sent_again.remove(m.id);
        asks.computeIfAbsent(friendKey(m.tox_friendpubkey), k -> new FileReoffer.Asks()).ask(fileId);
        flush(m.tox_friendpubkey);
    }

    /** The person came online: the asks that wait for them go now. */
    static void onFriendOnline(@Nullable final String friendPk)
    {
        if (friendPk != null)
        {
            flush(friendPk);
        }
    }

    /** An offer of this file came from the person (resume_incoming_offer): an ask for it ends. */
    static void offered(@Nullable final String friendPk, @Nullable final String fileId, final long messageId)
    {
        not_sent_again.remove(messageId);
        final FileReoffer.Asks kept = (friendPk == null) ? null : asks.get(friendKey(friendPk));
        if ((kept != null) && (fileId != null))
        {
            kept.take(fileId);
        }
    }

    /** Whether the entry of this file of theirs says that its sender did not send it again when asked. */
    static boolean saysNotSentAgain(final long messageId)
    {
        return not_sent_again.contains(messageId);
    }

    private static void flush(final String friendPk)
    {
        final FileReoffer.Asks kept = asks.get(friendKey(friendPk));
        if (kept == null)
        {
            return;
        }
        final List<String> due = kept.due();
        if (due.isEmpty() || !HelperFiletransfer.is_dm_sender_online(friendPk))
        {
            return;
        }
        final long friendNumber = tox_friend_by_public_key__wrapper(friendPk);
        boolean went = false;
        for (final String fileId : due)
        {
            final byte[] packet = FileReoffer.packet(FileResume.fileIdBytes(fileId));
            if (packet == null)
            {
                kept.take(fileId);
                continue;
            }
            final int res = MainActivity.tox_friend_send_lossless_packet(friendNumber, packet, packet.length);
            if (HelperFriend.is_friend_lossless_packet_send_ok(res))
            {
                kept.went(fileId, SystemClock.elapsedRealtime());
                went = true;
            }
            else
            {
                Log.i(TAG, "flush:not sent res=" + res);
            }
        }
        if (went)
        {
            mainHandler().postDelayed(() -> tell(friendPk), FileReoffer.WAIT_MS + 500L);
        }
    }

    /** The asks of the person no offer answered in time: their entries say so, each once. */
    private static void tell(final String friendPk)
    {
        final FileReoffer.Asks kept = asks.get(friendKey(friendPk));
        if (kept == null)
        {
            return;
        }
        for (final String fileId : kept.unanswered(SystemClock.elapsedRealtime()))
        {
            final Message m = fileMessage(friendPk, fileId, 0);
            if (m != null)
            {
                not_sent_again.add(m.id);
                HelperMessage.update_single_message_from_messge_id(m.id, true);
            }
        }
    }

    // ---- the sender ----

    /** The person asks for a file of ours again (packet 164). */
    static void onAsked(final long friendNumber, final byte[] data, final long length)
    {
        try
        {
            final byte[] asked = FileReoffer.parse(data, length);
            final String fileId = (asked == null) ? null : FileResume.reusableFileId(HelperGeneric.bytes_to_hex(asked));
            final String friendPk = HelperFriend.tox_friend_get_public_key__wrapper(friendNumber);
            if ((fileId == null) || (friendPk == null))
            {
                return;
            }
            if (!budgets.computeIfAbsent(friendKey(friendPk), k -> new FileReoffer.Budget()).answer(
                    fileId, SystemClock.elapsedRealtime()))
            {
                Log.i(TAG, "onAsked:past the budget");
                return;
            }
            final Message m = servedFile(friendPk, fileId);
            if (m == null)
            {
                return;
            }
            Log.i(TAG, "onAsked:offered again mid=" + m.id);
            HelperFiletransfer.retry_outgoing_filetransfer(m);
        }
        catch (Exception e)
        {
            Log.i(TAG, "onAsked:EE:" + e.getMessage());
        }
    }

    /**
     * The message of our file of this id to the person when FileReoffer.serves offers it again and it does not go
     * already; null otherwise. A message deleted here has no row: it was not offered, as far as an ask can tell.
     */
    @Nullable
    static Message servedFile(final String friendPk, final String fileId)
    {
        final Message m = fileMessage(friendPk, fileId, 1);
        final boolean offered = m != null;
        final File copy = (offered && (m.filename_fullpath != null)) ? new File(m.filename_fullpath) : null;
        final boolean here = (copy != null) && copy.isFile() && (copy.length() > 0);
        final long sentSize = offered ? sentSize(m) : -1L;
        // Ours goes from the copy the app made of it at Send, which nothing else writes: it is the file that went
        // while its length is the one that went, where that is known.
        final boolean same = here && ((sentSize <= 0) || (copy.length() == sentSize));
        final boolean cancelled = offered && isSendStopped(friendPk, fileId);
        final boolean friendNotBlocked = !AirBlockList.isBlocked(friendPk);
        if (!FileReoffer.serves(offered, here, same, cancelled, friendNotBlocked, false))
        {
            Log.i(TAG, "servedFile:no offered=" + offered + " here=" + here + " same=" + same + " cancelled="
                       + cancelled + " blocked=" + !friendNotBlocked);
            return null;
        }
        // One that goes or waits to go already is not offered twice.
        if (m.ft_outgoing_queued || (m.ft_outgoing_started && (m.state == TOX_FILE_CONTROL_RESUME.value)))
        {
            return null;
        }
        return m;
    }

    /** The newest file message of the person with this Tox file id, in either case; direction 0 theirs, 1 ours. */
    @Nullable
    private static Message fileMessage(final String friendPk, final String fileId, final int direction)
    {
        if (orma == null)
        {
            return null;
        }
        for (final String variant : new String[]{fileId, fileId.toLowerCase(Locale.ROOT)})
        {
            final List<Message> found = orma.selectFromMessage().
                    tox_friendpubkeyEq(friendPk).
                    directionEq(direction).
                    TRIFA_MESSAGE_TYPEEq(TRIFA_MSG_FILE.value).
                    ft_id_anchor_hexEq(variant).
                    orderByIdDesc().
                    toList();
            if ((found != null) && !found.isEmpty())
            {
                return found.get(0);
            }
        }
        return null;
    }

    /** The size our file went with: its transfer's row, while it has one. */
    private static long sentSize(final Message m)
    {
        if (m.filetransfer_id <= 0)
        {
            return -1L;
        }
        final List<Filetransfer> rows = orma.selectFromFiletransfer().idEq(m.filetransfer_id).toList();
        return ((rows == null) || rows.isEmpty()) ? -1L : rows.get(0).filesize;
    }

    private static Handler mainHandler()
    {
        return MainActivity.main_handler_s != null ? MainActivity.main_handler_s : new Handler(Looper.getMainLooper());
    }
}
