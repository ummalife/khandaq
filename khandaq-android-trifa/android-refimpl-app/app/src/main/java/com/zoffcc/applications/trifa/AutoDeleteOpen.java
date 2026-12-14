package com.zoffcc.applications.trifa;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): what is open on a message that goes at its end goes with it,
 * as on iOS: the choice of Select lets it go (MessageListActivity.choiceLetsGo, GroupMessageListActivity.choiceLetsGo),
 * its voice note or audio file stops in the player of the voice notes and the place kept for it goes
 * (ChatVoicePlaybackManager.stopAndForget), and its circle stops (CirclePlayback.messageGone); nothing plays after them.
 * The sweep alone tells it (HelperMessageDelete.deleteFriendMessageHere and deleteGroupMessageHere, from its own
 * thread); a delete by the other side does not. The screens are told on the main thread.
 */
final class AutoDeleteOpen
{
    private static final String TAG = "trifa.AutoDeleteOpen";

    private AutoDeleteOpen()
    {
    }

    /** A message of a chat with a person went at its end. */
    static void friendMessageGone(@Nullable final Message m)
    {
        if (m != null)
        {
            post(false, m.id, m.filename_fullpath);
        }
    }

    /** A message of a group went at its end. */
    static void groupMessageGone(@Nullable final GroupMessage gm)
    {
        if (gm != null)
        {
            post(true, gm.id, gm.filename_fullpath);
        }
    }

    private static void post(final boolean group, final long rowId, @Nullable final String path)
    {
        try
        {
            new Handler(Looper.getMainLooper()).post(() -> gone(group, rowId, path));
        }
        catch (Exception e)
        {
            Log.i(TAG, "post:EE:" + e.getMessage());
        }
    }

    /** On the main thread: the choice, the voice note or audio file, and the circle of the row that went. */
    static void gone(final boolean group, final long rowId, @Nullable final String path)
    {
        try
        {
            if (group)
            {
                GroupMessageListActivity.choiceLetsGo(rowId);
            }
            else
            {
                MessageListActivity.choiceLetsGo(rowId);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "gone:choice:EE:" + e.getMessage());
        }
        try
        {
            if (path != null && !path.isEmpty())
            {
                ChatVoicePlaybackManager.stopAndForget(path);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "gone:voice:EE:" + e.getMessage());
        }
        try
        {
            CirclePlayback.messageGone(group, rowId);
        }
        catch (Exception e)
        {
            Log.i(TAG, "gone:circle:EE:" + e.getMessage());
        }
    }
}
