package com.zoffcc.applications.trifa;

import android.util.Log;

import com.zoffcc.applications.sorm.ConferenceDB;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * KHANDAQ (sounds v2, 30.11): where a chat's mute is kept (docs/SOUNDS.md, rule 11): {@code muted_until} of its row,
 * with the old switch {@code notification_silent} written beside it as {@code muted_until >= FOREVER}, so that a
 * downgrade and the paths that only know "muted for good" (the wake sets of group pushes) keep working. Every change
 * of a mute comes through here, with what follows it: the copy the push preview handler reads, the wake sets, Khandaq
 * Community's remembered choice and the screens.
 */
final class ChatMuteStore
{
    private static final String TAG = "trifa.ChatMuteStore";

    /** The kinds of chats that can be muted. */
    enum Kind
    {
        CONTACT,
        GROUP,
        CONFERENCE
    }

    /** One writer, so that two quick choices land in the order they were made. */
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        final Thread thread = new Thread(r, "ChatMuteStore");
        thread.setDaemon(true);
        return thread;
    });

    private ChatMuteStore()
    {
    }

    /** Sets a chat's mute on the writer thread; {@code then} runs there after it, may be null. */
    static void setAsync(final Kind kind, final String key, final long mutedUntil, final Runnable then)
    {
        WRITER.execute(() -> {
            set(kind, key, mutedUntil);
            if (then != null)
            {
                then.run();
            }
        });
    }

    /** Sets a chat's mute: 0 is not muted, FOREVER for good. Off the main thread. */
    static void set(final Kind kind, final String key, final long mutedUntil)
    {
        if ((key == null) || (TrifaToxService.orma == null))
        {
            return;
        }
        final long until = Math.max(0L, mutedUntil);
        final boolean forever = ChatMute.isForever(until);
        try
        {
            switch (kind)
            {
                case CONTACT:
                    TrifaToxService.orma.updateFriendList().tox_public_key_stringEq(key).muted_until(until).
                            notification_silent(forever).execute();
                    break;
                case GROUP:
                    TrifaToxService.orma.updateGroupDB().group_identifierEq(key.toLowerCase(Locale.ROOT)).
                            muted_until(until).notification_silent(forever).execute();
                    // KHANDAQ (0.2.57, review): the person's choice for Khandaq Community outlasts a new row of it.
                    CommunityAutoJoin.noteSoundChoice(key, until);
                    break;
                case CONFERENCE:
                    TrifaToxService.orma.updateConferenceDB().conference_identifierEq(key).muted_until(until).
                            notification_silent(forever).execute();
                    break;
                default:
                    return;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "set:EE:" + e.getMessage());
            return;
        }
        changed(kind);
    }

    /** What follows a change of a mute: the push preview copy, the wake sets of groups and the screens. */
    static void changed(final Kind kind)
    {
        // KHANDAQ (0.2.64): the copy the push preview handler reads.
        PushPreviewPeers.refreshMutedChats();
        if (kind == Kind.GROUP)
        {
            // KHANDAQ (0.2.69, group message wakes): our 190/03 sets, which leave a group muted for good out.
            PushPreviewPeers.wakeSetsChanged();
        }
        AirRepository.requestRefresh();
    }

    /** A chat's mute as its row has it, 0 when there is no row. Reads the database. */
    static long read(final Kind kind, final String key)
    {
        if ((key == null) || (TrifaToxService.orma == null))
        {
            return 0L;
        }
        try
        {
            switch (kind)
            {
                case CONTACT:
                {
                    final List<FriendList> rows = TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(
                            key).toList();
                    return ((rows == null) || rows.isEmpty()) ? 0L : rows.get(0).muted_until;
                }
                case GROUP:
                {
                    final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(
                            key.toLowerCase(Locale.ROOT)).toList();
                    return ((rows == null) || rows.isEmpty()) ? 0L : rows.get(0).muted_until;
                }
                case CONFERENCE:
                {
                    final List<ConferenceDB> rows = TrifaToxService.orma.selectFromConferenceDB().
                            conference_identifierEq(key).toList();
                    return ((rows == null) || rows.isEmpty()) ? 0L : rows.get(0).muted_until;
                }
                default:
                    return 0L;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "read:EE:" + e.getMessage());
            return 0L;
        }
    }
}
