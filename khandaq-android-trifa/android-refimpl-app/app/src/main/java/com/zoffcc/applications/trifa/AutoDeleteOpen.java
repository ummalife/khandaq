package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 7 rule 6): what is open on a message that goes at its end goes with it,
 * as on iOS: the choice of Select lets it go (MessageListActivity.choiceLetsGo, GroupMessageListActivity.choiceLetsGo),
 * its voice note or audio file stops in the player of the voice notes and the place kept for it goes
 * (ChatVoicePlaybackManager.stopAndForget), and its circle stops (CirclePlayback.messageGone); nothing plays after them.
 * A reply being written to it loses its bar and an edit of it ends, the field keeping the words
 * (ChatReplyPreviewController.messageGone), and a viewer that shows it closes (viewerShows).
 * The sweep alone tells it (HelperMessageDelete.deleteFriendMessageHere and deleteGroupMessageHere, from its own
 * thread); a delete by the other side does not. The screens are told on the main thread.
 */
final class AutoDeleteOpen
{
    private static final String TAG = "trifa.AutoDeleteOpen";
    /** The viewers open now, each with what it shows: its message's row, and its file. */
    private static final Map<Activity, Shown> VIEWERS = new WeakHashMap<>();

    private static final class Shown
    {
        final boolean group;
        final long rowId;
        @Nullable
        final String path;

        Shown(final boolean group, final long rowId, @Nullable final String path)
        {
            this.group = group;
            this.rowId = rowId;
            this.path = path;
        }
    }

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

    /**
     * A viewer of a photo, a video or a document opens, from the intent ChatMediaHelper made: the row of its message
     * (putMessage) and its file. It closes when that message goes at its end. On the main thread.
     */
    static void viewerShows(final Activity viewer, @Nullable final Intent intent)
    {
        if (intent == null)
        {
            return;
        }
        final long rowId = intent.getLongExtra(ChatMediaHelper.EXTRA_MESSAGE_ID, -1L);
        final boolean group = ChatMediaHelper.CHAT_GROUP.equals(intent.getStringExtra(ChatMediaHelper.EXTRA_MESSAGE_CHAT));
        String path = intent.getStringExtra(ChatMediaHelper.EXTRA_VFS_PATH);
        if (path == null)
        {
            path = intent.getStringExtra("image_filename");
        }
        VIEWERS.put(viewer, new Shown(group, rowId, path));
    }

    /** The viewer closed. */
    static void viewerCloses(final Activity viewer)
    {
        VIEWERS.remove(viewer);
    }

    /** On the main thread: the choice, the bar, the voice note or audio file, the circle and the viewer of the row. */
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
            ChatReplyPreviewController.messageGone(group, rowId);
        }
        catch (Exception e)
        {
            Log.i(TAG, "gone:bar:EE:" + e.getMessage());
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
        for (final Map.Entry<Activity, Shown> open : new ArrayList<>(VIEWERS.entrySet()))
        {
            final Shown shows = open.getValue();
            final boolean itsRow = shows.rowId >= 0 && shows.rowId == rowId && shows.group == group;
            final boolean itsFile = shows.rowId < 0 && shows.path != null && shows.path.equals(path);
            if ((itsRow || itsFile) && !open.getKey().isFinishing())
            {
                VIEWERS.remove(open.getKey());
                open.getKey().finish();
            }
        }
    }
}
