package com.zoffcc.applications.trifa;

import android.app.NotificationManager;
import android.content.Context;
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
 * Community's remembered choice and the screens. KHANDAQ (sounds v2, 30.11): and a chat's own sound (rule 10),
 * {@code chat_sound} of its row, with the chat's channel that follows it (rule 13). KHANDAQ (GRP-16,
 * docs/DESIGN-group-topics.md 12.15, rule 66): and a topic's own mute, by the key of its place (ForumTopicBook), with
 * no switch of before and no sound of its own.
 */
final class ChatMuteStore
{
    private static final String TAG = "trifa.ChatMuteStore";

    /** The kinds of chats that can be muted. */
    enum Kind
    {
        CONTACT,
        GROUP,
        CONFERENCE,
        /** A topic of a group but General, by the key of its place (ForumTopicPlace.chatId), on this device alone. */
        TOPIC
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
                case TOPIC:
                    if (!ForumTopicBook.mute(ForumTopicNotify.chatOf(key), ForumTopicNotify.topicOf(key), until))
                    {
                        return;
                    }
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

    /** Sets a chat's own sound on the writer thread; {@code then} runs there after it, may be null. */
    static void setSoundAsync(final Kind kind, final String key, final String chatSound, final Runnable then)
    {
        WRITER.execute(() -> {
            setSound(kind, key, chatSound);
            if (then != null)
            {
                then.run();
            }
        });
    }

    /** Sets a chat's own sound: "" Default, a set id, "none" No sound or "vibrate" Vibrate only. Off the main thread. */
    static void setSound(final Kind kind, final String key, final String chatSound)
    {
        if ((key == null) || (TrifaToxService.orma == null))
        {
            return;
        }
        final String value = ChatSound.of(chatSound);
        try
        {
            switch (kind)
            {
                case CONTACT:
                    TrifaToxService.orma.updateFriendList().tox_public_key_stringEq(key).chat_sound(value).execute();
                    break;
                case GROUP:
                    TrifaToxService.orma.updateGroupDB().group_identifierEq(key.toLowerCase(Locale.ROOT)).
                            chat_sound(value).execute();
                    break;
                case CONFERENCE:
                    TrifaToxService.orma.updateConferenceDB().conference_identifierEq(key).chat_sound(value).execute();
                    break;
                default:
                    return;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "setSound:EE:" + e.getMessage());
            return;
        }
        // Rule 13: a chat has its own channel only while it has its own set, and only of that set.
        chatChannelsFollow(key, value);
        // The copy the push handler posts by, and the screens; the wake sets do not depend on the sound.
        PushPreviewPeers.refreshMutedChats();
        AirRepository.requestRefresh();
    }

    /** A chat was deleted: its own channels go with its row, and so does its own sound (rule 10). */
    static void chatDeleted(final String key)
    {
        chatChannelsFollow(key, null);
    }

    private static void chatChannelsFollow(final String key, final String chatSound)
    {
        try
        {
            final Context context = MainActivity.context_s;
            final NotificationManager nm = (context == null) ? null : (NotificationManager) context.getSystemService(
                    Context.NOTIFICATION_SERVICE);
            if (nm != null)
            {
                SoundChannels.chatChanged(nm, key, chatSound);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "chatChannelsFollow:EE:" + e.getMessage());
        }
    }

    /** A chat's own sound as its row has it, "" (Default) when there is no row. Reads the database. */
    static String readSound(final Kind kind, final String key)
    {
        final String sound = soundOf(kind, key);
        return (sound == null) ? ChatSound.DEFAULT : sound;
    }

    /**
     * A chat's own sound by its key alone, for a notification that knows only the key: a contact's, else a group's,
     * else a conference's. Reads the database.
     */
    static String readSound(final String key)
    {
        for (final Kind kind : Kind.values())
        {
            final String sound = soundOf(kind, key);
            if (sound != null)
            {
                return sound;
            }
        }
        return ChatSound.DEFAULT;
    }

    /** Null when the chat has no row of this kind. */
    private static String soundOf(final Kind kind, final String key)
    {
        if ((key == null) || (TrifaToxService.orma == null))
        {
            return null;
        }
        try
        {
            switch (kind)
            {
                case CONTACT:
                {
                    final List<FriendList> rows = TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(
                            key).toList();
                    return ((rows == null) || rows.isEmpty()) ? null : ChatSound.of(rows.get(0).chat_sound);
                }
                case GROUP:
                {
                    final List<GroupDB> rows = TrifaToxService.orma.selectFromGroupDB().group_identifierEq(
                            key.toLowerCase(Locale.ROOT)).toList();
                    return ((rows == null) || rows.isEmpty()) ? null : ChatSound.of(rows.get(0).chat_sound);
                }
                case CONFERENCE:
                {
                    final List<ConferenceDB> rows = TrifaToxService.orma.selectFromConferenceDB().
                            conference_identifierEq(key).toList();
                    return ((rows == null) || rows.isEmpty()) ? null : ChatSound.of(rows.get(0).chat_sound);
                }
                default:
                    return null;
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "readSound:EE:" + e.getMessage());
            return null;
        }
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
                case TOPIC:
                    return ForumTopicNotify.mutedUntil(key);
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
