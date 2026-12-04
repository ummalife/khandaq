package com.zoffcc.applications.trifa;

import android.text.TextUtils;
import android.util.Log;

import com.zoffcc.applications.sorm.FileDB;
import com.zoffcc.applications.sorm.Message;

import java.util.List;

import static com.zoffcc.applications.trifa.TrifaToxService.orma;

/**
 * KHANDAQ (task 19C, CNT-12): Clear history in a contact's dossier, as a group's has it (AirGroupDossierActivity): the
 * conversation's messages go from this device, with this device's copies of their files and the transfers they
 * stood for. The contact stays, and nothing goes out: the other person keeps theirs. Runs on the caller's thread,
 * which must not be the main thread.
 */
final class FriendHistory
{
    private static final String TAG = "trifa.FriendHistory";

    private FriendHistory()
    {
    }

    static void clearHere(final String friendPubkey)
    {
        if (TextUtils.isEmpty(friendPubkey) || orma == null)
        {
            return;
        }
        try
        {
            final List<Message> files = orma.selectFromMessage().tox_friendpubkeyEq(friendPubkey)
                                            .TRIFA_MESSAGE_TYPEEq(TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value)
                                            .toList();
            if (files != null)
            {
                for (final Message m : files)
                {
                    deleteLocalCopy(m);
                }
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:files:EE:" + e.getMessage());
        }
        try
        {
            orma.deleteFromFileDB().tox_public_key_stringEq(friendPubkey).execute();
            orma.deleteFromFiletransfer().tox_public_key_stringEq(friendPubkey).execute();
            orma.deleteFromMessage().tox_friendpubkeyEq(friendPubkey).execute();
            ChatBadgeBook.chatGone(ChatBadgeBook.friendChat(friendPubkey));
            ChatResumeStore.chatGone(MessagePins.directKey(friendPubkey));
            // Every reply goes too, and what they quoted with them (inbox #10).
            HelperReply.forgetDeletedReplyTargets(ReplyTargetTombstones.direct(friendPubkey));
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:EE:" + e.getMessage());
        }
        // The row of the chat is drawn again without them, its unread count with it.
        AirRepository.onFriendMessageDeleted(friendPubkey);
    }

    /** The file of a message, as deleting that message removes it: a received one in the encrypted store, our copy. */
    private static void deleteLocalCopy(final Message m)
    {
        try
        {
            if (m.direction == 0)
            {
                final List<FileDB> rows = orma.selectFromFileDB().idEq(m.filedb_id).toList();
                if (rows != null && !rows.isEmpty() && rows.get(0).is_in_VFS
                    && !TextUtils.isEmpty(rows.get(0).path_name) && !TextUtils.isEmpty(rows.get(0).file_name))
                {
                    HelperGeneric.delete_vfs_file(rows.get(0).path_name, rows.get(0).file_name);
                }
            }
            else if (!m.storage_frame_work && m.filename_fullpath != null
                     && !MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR.isEmpty()
                     && m.filename_fullpath.startsWith(MainActivity.SD_CARD_FILES_OUTGOING_WRAPPER_DIR))
            {
                // This app's copy of a file we sent; the original stays where it was picked from.
                HelperFiletransfer.delete_outgoing_copy(m.filename_fullpath);
            }
        }
        catch (Throwable e)
        {
            Log.i(TAG, "clear:file:EE:" + e.getMessage());
        }
    }
}
