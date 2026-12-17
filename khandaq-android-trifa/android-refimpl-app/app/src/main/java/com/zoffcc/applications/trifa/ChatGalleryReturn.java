package com.zoffcc.applications.trifa;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (MED-29, docs/CHAT-GALLERY.md section 6 item 7 and section 10): the conversation's side of the gallery of a
 * chat (ChatMediaGalleryActivity, dsg-media): how a conversation opens it for a result, and what it does with the
 * result. The gallery answers {@code RESULT_OK} with the message to go to ({@link #EXTRA_MESSAGE_ID}: Message.id or
 * GroupMessage.id), the chat it is of ({@link #EXTRA_CHAT_KEY}: Message.tox_friendpubkey of a person or of Saved
 * Messages, GroupMessage.group_identifier of a group) and whether that is a group ({@link #EXTRA_GROUP}); it is opened
 * with the same two, the chat's key and its kind. The conversation takes a result only for its own chat: a log a
 * filter cut down shows the whole chat again, and the log that loads on the return brings the message up as a search
 * does, or says the message is not on this device. Back from the gallery without a result leaves the conversation as
 * it was.
 * <p>
 * Until the gallery is in the app, {@link #open} finds nothing and the conversation keeps its old Files (the filter of
 * files only): a way that goes once the gallery is merged.
 */
final class ChatGalleryReturn
{
    /** The request of the gallery; the group dossier's is 0x4B51. */
    static final int REQUEST_CODE = 0x4B47;
    static final String GALLERY = "com.zoffcc.applications.trifa.ChatMediaGalleryActivity";
    static final String EXTRA_MESSAGE_ID = "kq_chat_gallery_message_id";
    static final String EXTRA_CHAT_KEY = "kq_chat_gallery_chat_key";
    static final String EXTRA_GROUP = "kq_chat_gallery_group";
    /** No message to go to. */
    static final long NONE = -1L;

    /** What a log does with the message its gallery went to, once the log that loaded on the return is there. */
    interface Log
    {
        /** The row that shows the message, -1 when the log does not hold it. */
        int positionOf(long id);

        /** Brings the message up to the middle of the log, glowing, as a search does. */
        void bringUp(long id);

        /** Says This message is not on this device, as a quote does. */
        void notInChat();
    }

    private ChatGalleryReturn()
    {
    }

    /**
     * Opens the gallery of the chat {@code chatKey} for a result: true when it opened; false when there is no chat or
     * the app has no gallery yet, and the caller keeps its old Files.
     */
    static boolean open(final Activity activity, @Nullable final String chatKey, final boolean group)
    {
        if ((chatKey == null) || chatKey.isEmpty())
        {
            return false;
        }
        final ComponentName gallery = new ComponentName(activity, GALLERY);
        try
        {
            // Declared in the manifest: the gallery is in the app.
            activity.getPackageManager().getActivityInfo(gallery, 0);
            activity.startActivityForResult(new Intent().setComponent(gallery)
                                                        .putExtra(EXTRA_CHAT_KEY, chatKey)
                                                        .putExtra(EXTRA_GROUP, group), REQUEST_CODE);
            return true;
        }
        catch (PackageManager.NameNotFoundException | ActivityNotFoundException e)
        {
            return false;
        }
    }

    /**
     * The message the gallery's result asks the chat {@code chatKey} (a group when {@code group}) to go to, or
     * {@link #NONE}: no result, a result of another chat or of the other kind, or without a message.
     */
    static long messageFor(final int resultCode, @Nullable final Intent data, @Nullable final String chatKey,
                           final boolean group)
    {
        if ((resultCode != Activity.RESULT_OK) || (data == null) || (chatKey == null))
        {
            return NONE;
        }
        if (!data.hasExtra(EXTRA_GROUP) || (data.getBooleanExtra(EXTRA_GROUP, !group) != group))
        {
            return NONE;
        }
        final String key = data.getStringExtra(EXTRA_CHAT_KEY);
        if ((key == null) || !key.equalsIgnoreCase(chatKey))
        {
            return NONE;
        }
        final long id = data.getLongExtra(EXTRA_MESSAGE_ID, NONE);
        return (id < 0) ? NONE : id;
    }

    /** Brings {@code id} up in {@code log}, or says the log does not hold it; nothing for {@link #NONE}. */
    static void land(final long id, final Log log)
    {
        if (id == NONE)
        {
            return;
        }
        if (log.positionOf(id) >= 0)
        {
            log.bringUp(id);
        }
        else
        {
            log.notInChat();
        }
    }
}
