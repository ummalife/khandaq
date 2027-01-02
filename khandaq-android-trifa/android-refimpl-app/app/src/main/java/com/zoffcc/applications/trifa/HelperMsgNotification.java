/**
 * [TRIfA], Java part of Tox Reference Implementation for Android
 * Copyright (C) 2020 Zoff <zoff@zoff.cc>
 * <p>
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * version 2 as published by the Free Software Foundation.
 * <p>
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the
 * Free Software Foundation, Inc., 51 Franklin Street, Fifth Floor,
 * Boston, MA  02110-1301, USA.
 */

package com.zoffcc.applications.trifa;

import org.khandaq.messenger.R;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.FriendList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import androidx.core.app.NotificationCompat;

import static com.zoffcc.applications.trifa.MainActivity.Notification_new_message_ID;
import static com.zoffcc.applications.trifa.MainActivity.Notification_new_message_every_millis;
import static com.zoffcc.applications.trifa.MainActivity.Notification_new_message_last_shown_timestamp;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification_level;
import static com.zoffcc.applications.trifa.MainActivity.PREF__notification_sound;
import static com.zoffcc.applications.trifa.HelperFriend.get_friend_name_from_pubkey;
import static com.zoffcc.applications.trifa.HelperFriend.tox_friend_by_public_key__wrapper;
import static com.zoffcc.applications.trifa.HelperGeneric.get_friend_notification_large_icon;
import static com.zoffcc.applications.trifa.MainActivity.context_s;
import static com.zoffcc.applications.trifa.MainActivity.main_handler_s;
import static com.zoffcc.applications.trifa.TrifaToxService.orma;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_ADD;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_CLEAR;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_EDIT_ACTION.NOTIFICATION_EDIT_ACTION_REMOVE;

public class HelperMsgNotification
{
    private static final String TAG = "trifa.Hlp.Noti";

    public static final String EXTRA_OPEN_CHAT_KEY = "OPEN_CHAT_KEY";
    public static final String EXTRA_SENDER_PUBKEY = "sender_pubkey";

    static HashSet<String> global_active_notifications = new HashSet<String>();

    // KHANDAQ #200: per-conversation notifications so different chats no longer collapse into one
    // shared slot (which made every message look identical / "duplicated"), plus a per-chat rate limit
    // so a message in chat B is never dropped just because chat A notified within the window.
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> last_shown_by_key =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * KHANDAQ (0.2.64): a chat's notification goes under a tag made of its key and one fixed id, no longer under an
     * id counted up in this process. The push handler posts a message's preview in a process that may be gone by
     * the time the message itself arrives over Tox; under the same tag the message then updates that notification
     * instead of stacking a second one, and no two chats can ever share a slot.
     */
    static final String MSG_NOTIFICATION_TAG_PREFIX = "khandaq_msg:";
    static final int MSG_NOTIFICATION_ID = 20100; // clear of Notification_new_message_ID (10023) and call ids

    /** The tag of a chat's notification: a friend key or a group id, in either case, gives the same one. */
    static String msg_notification_tag(final String key)
    {
        return MSG_NOTIFICATION_TAG_PREFIX + key.toUpperCase(java.util.Locale.ROOT);
    }

    private static boolean is_chat_key(final String key)
    {
        return (key != null) && (key.length() > 1);
    }

    static void post_msg_notification(final Context context, final NotificationManager nm, final String key,
                                      final Notification n)
    {
        with_lock_screen_version(context, n);
        if (is_chat_key(key))
        {
            NotificationGroup.post(context, nm, msg_notification_tag(key), MSG_NOTIFICATION_ID, n);
        }
        else
        {
            NotificationGroup.post(context, nm, null, Notification_new_message_ID, n);
        }
    }

    /**
     * KHANDAQ (redesign v2, C12; decided 17.12.2026): what the lock screen shows of a message while the phone hides
     * sensitive content: "Khandaq" and "New message", the words of the second space's lock screen
     * (SpaceNotifications.publicVersion), with no name, photo, text or count, in the accent of the card. The card
     * itself says what the notification level lets it say; at Off nothing is posted. Calls and requests keep theirs.
     */
    static void with_lock_screen_version(final Context context, final Notification n)
    {
        with_lock_screen_version(context, SpaceNotifications.wordsOf(context), n);
    }

    static void with_lock_screen_version(final Context context, final SpaceNotifications.Words words,
                                         final Notification n)
    {
        n.visibility = Notification.VISIBILITY_PRIVATE;
        n.publicVersion = SpaceNotifications.publicVersion(context, words, n.getChannelId());
        n.publicVersion.color = n.color;
    }

    /**
     * KHANDAQ (0.2.64): the marks (PushPreviewSeen) of the push previews a chat's notification shows and Tox has not
     * brought yet. They live on the notification itself: the push handler may have run in a process that is gone
     * when the message comes, and a mark of what a text says is not written to disk.
     */
    static final String EXTRA_PUSH_PREVIEW_MARKS = "org.khandaq.messenger.push_preview_marks";
    private static final int MAX_PUSH_PREVIEW_MARKS = 32;

    /** The marks the notification of this chat holds, or null when no notification of the chat is up. */
    @Nullable
    static ArrayList<String> active_push_preview_marks(final NotificationManager nm, final String key)
    {
        if ((nm == null) || !is_chat_key(key))
        {
            return null;
        }
        try
        {
            final String tag = msg_notification_tag(key);
            for (final android.service.notification.StatusBarNotification posted : nm.getActiveNotifications())
            {
                if ((posted.getId() == MSG_NOTIFICATION_ID) && tag.equals(posted.getTag()))
                {
                    final ArrayList<String> held = posted.getNotification().extras.getStringArrayList(
                            EXTRA_PUSH_PREVIEW_MARKS);
                    return (held != null) ? new ArrayList<>(held) : new ArrayList<String>();
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "active_push_preview_marks:EE:" + e.getMessage());
        }
        return null;
    }

    /** Puts the marks on a notification being built, the newest kept when there are too many. */
    static void put_push_preview_marks(final NotificationCompat.Builder b, final List<String> marks)
    {
        if ((marks == null) || marks.isEmpty())
        {
            return;
        }
        final Bundle extras = new Bundle();
        extras.putStringArrayList(EXTRA_PUSH_PREVIEW_MARKS, new ArrayList<>(
                marks.subList(Math.max(0, marks.size() - MAX_PUSH_PREVIEW_MARKS), marks.size())));
        b.addExtras(extras);
    }

    /** Every chat notification this app has up, posted by this process or by an earlier one. */
    private static void cancel_all_chat_notifications(final NotificationManager nm)
    {
        cancel_chat_notifications(nm, MSG_NOTIFICATION_TAG_PREFIX);
    }

    /**
     * The message notifications up whose tag starts with {@code tag_prefix}, whoever posted them; KHANDAQ (GRP-16,
     * 12.15, rule 65): every chat's, or every topic's of a group.
     */
    private static void cancel_chat_notifications(final NotificationManager nm, final String tag_prefix)
    {
        try
        {
            final String prefix = SpaceNotifications.tag(tag_prefix);
            for (final android.service.notification.StatusBarNotification posted : nm.getActiveNotifications())
            {
                final String tag = posted.getTag();
                if ((posted.getId() == MSG_NOTIFICATION_ID) && (tag != null) && tag.startsWith(prefix))
                {
                    NotificationGroup.cancel(nm, tag, MSG_NOTIFICATION_ID);
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "cancel_chat_notifications:EE:" + e.getMessage());
        }
    }

    /**
     * KHANDAQ (0.2.64): the message channel for the sound and vibration settings, made when missing. The push
     * handler takes it from here too, so that a preview rings as the message it stands for.
     */
    static String message_channel_id(final Context context, final NotificationManager nm, final boolean sound,
                                      final boolean vibrate)
    {
        return message_channel_id(context, nm, sound, vibrate, null, null, ChatSound.DEFAULT);
    }

    /**
     * KHANDAQ (sounds v2, 30.11): the channel by the chat's own sound too (docs/SOUNDS.md, rules 10, 12 and 13): No
     * sound posts on the silent channel and Vibrate only on the vibrating one, whatever the global switches say; a set
     * of the chat's own on the chat's channel, named after {@code chat_name}.
     */
    static String message_channel_id(final Context context, final NotificationManager nm, final boolean sound,
                                      final boolean vibrate, @Nullable final String chat_key,
                                      @Nullable final String chat_name, @Nullable final String chat_sound)
    {
        if (Spaces.secondLive())
        {
            // KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 9.2): never a channel named after a chat of the second space.
            return SpaceNotifications.channel(context, sound && !ChatSound.NONE.equals(ChatSound.of(chat_sound)));
        }
        final String own = ChatSound.of(chat_sound);
        if ((MainActivity.channelId_newmessage_silent == null) || sound)
        {
            ensure_notification_channels(context, nm);
        }
        if (ChatSound.NONE.equals(own))
        {
            return MainActivity.channelId_newmessage_silent;
        }
        if (ChatSound.VIBRATE.equals(own))
        {
            return MainActivity.channelId_newmessage_vibrate;
        }
        if (sound && (ChatSound.ownSet(own) != null))
        {
            final SoundPolicy.Variant variant = SoundPolicy.Variant.of(vibrate);
            final String chat = SoundChannels.chatChannel(context, nm, chat_key, chat_name, own, variant,
                                                          KhandaqVibration.variants(KhandaqVibration.setting));
            if (chat != null)
            {
                return chat;
            }
        }
        if (sound)
        {
            // KHANDAQ (sounds v2, 30.11): the channel of the set chosen on this device in its variant (docs/SOUNDS.md,
            // rule 13); the channels of version 1 while Drops was never changed.
            return SoundChannels.channel(context, nm, SoundChannels.Kind.MESSAGES, SoundSet.chosen,
                                         SoundPolicy.Variant.of(vibrate));
        }
        if (vibrate)
        {
            return MainActivity.channelId_newmessage_vibrate;
        }
        return MainActivity.channelId_newmessage_silent;
    }

    /** What a tap on a chat's notification opens: that chat, through the app's own start. */
    static PendingIntent open_chat_pending_intent(final Context context, final String key)
    {
        Intent notificationIntent = new Intent(context, StartMainActivityWrapper.class);
        notificationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        notificationIntent.setAction("com.zoffcc.applications.trifa." + (long) (Math.random() * 100000));
        notificationIntent.putExtra("CLEAR_NEW_MESSAGE_NOTIFICATION", "1");
        if (key != null)
        {
            notificationIntent.putExtra(EXTRA_OPEN_CHAT_KEY, key);
        }
        final int pending_request_code = (key != null) ? key.hashCode() : 0;
        return PendingIntent.getActivity(context, pending_request_code, notificationIntent,
                                         PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** KHANDAQ (0.2.64): the push handler showed a notification for this chat (see change_msg_notification). */
    static synchronized void note_chat_notification_shown(final String key)
    {
        if (is_chat_key(key))
        {
            global_active_notifications.add(key);
        }
    }

    static String media_label_for_filename(final Context ctx, final String file_name)
    {
        try
        {
            if (ctx != null && file_name != null)
            {
                // KHANDAQ (0.2.64): the kind as a push preview gives it (PushPreviewPayload.fileKind, the rule of every
                // client): a voice message is a ".file.m4a", any other audio a file with its name. Both paths name a
                // file alike, so the message coming over Tox after its preview does not relabel it.
                // KHANDAQ (28.12.2026): with the type the phone gives the name, as the push and the event of this
                // notification ask for it (incoming_file_event): a .3gpp the phone calls a video was a video in its
                // push and a file here (FileKindAsPushTest).
                final String type = HelperFiletransfer.guess_mime_type_from_filename(file_name);
                final String kind = PushPreviewPayload.fileKind(file_name, type);
                if (PushPreviewPayload.KIND_PHOTO.equals(kind))
                {
                    return ctx.getString(R.string.notification_media_photo);
                }
                if (PushPreviewPayload.KIND_VIDEO.equals(kind))
                {
                    return ctx.getString(R.string.notification_media_video);
                }
                if (PushPreviewPayload.KIND_VOICE.equals(kind))
                {
                    return ctx.getString(R.string.notification_media_voice);
                }
                // KHANDAQ (0.2.64): any other file by its name, as a push preview names it (docs/PUSH_PREVIEWS.md,
                // the file row of the table), so that the message coming over Tox after its preview does not take
                // the name away again. A name that is only a transfer id or a size stays the plain label.
                final String shown = PushPreviewText.oneLine(file_name);
                if (!shown.isEmpty() && !HelperFiletransfer.looksLikeInternalFtName(shown))
                {
                    return ctx.getString(R.string.push_preview_file_named, NameRules.isolate(shown));
                }
            }
        }
        catch (Exception ignored)
        {
        }
        return ctx != null ? ctx.getString(R.string.notification_media_file) : "File";
    }

    /**
     * KHANDAQ (0.2.64): the event an incoming 1:1 file tells of, for push previews (PushPreviewSeen): its Tox file id,
     * and its kind and name, as its sender put them into a preview.
     */
    static PushPreviewSeen.Event incoming_file_event(final String friend_pubkey, final String file_id_hex,
                                                    final String file_name)
    {
        String kind = PushPreviewPayload.KIND_FILE;
        try
        {
            kind = PushPreviewPayload.fileKind(file_name, HelperFiletransfer.guess_mime_type_from_filename(file_name));
        }
        catch (Exception ignored)
        {
        }
        return PushPreviewSeen.forFile(friend_pubkey, file_id_hex, kind, file_name);
    }

    /**
     * The sound of a new message: the one the old in-app picker kept (SoundChannels.KEY_LEGACY_PICK), none for
     * Silent, and the Khandaq notification sound when nothing was picked (docs/SOUNDS.md, rule 7; it was the
     * phone's default sound).
     */
    static Uri get_message_notification_sound_uri(final Context context)
    {
        return picked_message_sound_uri(context, khandaq_notification_sound_uri(context));
    }

    /** The sound picked in the app: its URI, null for Silent, {@code otherwise} when nothing was picked. */
    @Nullable
    private static Uri picked_message_sound_uri(final Context context, @Nullable final Uri otherwise)
    {
        try
        {
            final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
            final String ringtone = settings.getString("notifications_new_message_ringtone", null);
            if (ringtone != null)
            {
                if (ringtone.isEmpty())
                {
                    return null;
                }
                return Uri.parse(ringtone);
            }
        }
        catch (Exception ignored)
        {
        }
        return otherwise;
    }

    /**
     * KHANDAQ (sounds, 29.11): res/raw/khandaq_notification by its name, which stays when resource ids move between
     * builds; a channel keeps the URI of its sound for good.
     */
    static Uri khandaq_notification_sound_uri(final Context context)
    {
        return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.getPackageName() + "/raw/"
                         + KHANDAQ_NOTIFICATION_SOUND);
    }

    static final String KHANDAQ_NOTIFICATION_SOUND = "khandaq_notification";

    /**
     * KHANDAQ (sounds, 29.11): the message channels that ring. A channel's sound cannot change once it exists, so
     * they took new ids when the Khandaq notification sound became their default (docs/SOUNDS.md, rule 7). The
     * channels without a sound keep theirs.
     */
    static final String CHANNEL_ID_MSG_SOUND_AND_VIBRATE = "khandaq_msg_sound_vibrate_v3";
    static final String CHANNEL_ID_MSG_SOUND = "khandaq_msg_sound_v3";
    static final String LEGACY_CHANNEL_ID_MSG_SOUND_AND_VIBRATE = "khandaq_msg_sound_vibrate_v2";
    static final String LEGACY_CHANNEL_ID_MSG_SOUND = "khandaq_msg_sound_v2";

    /**
     * KHANDAQ (sounds, 29.11): creates a channel that rings under its new id. The first time, it takes over what the
     * channel it replaces had: the importance and the vibration the person may have set in the phone's settings, and
     * the sound unless that was only the default (keeps_legacy_sound). Then the old channel goes, and its
     * notifications with it.
     */
    static void create_replacing_channel(final Context context, final NotificationManager nm,
                                         final NotificationChannel channel, final String legacy_id)
    {
        final NotificationChannel legacy = nm.getNotificationChannel(legacy_id);
        if ((legacy != null) && (nm.getNotificationChannel(channel.getId()) == null))
        {
            channel.setImportance(legacy.getImportance());
            final long[] pattern = legacy.getVibrationPattern();
            if (pattern != null)
            {
                channel.setVibrationPattern(pattern);
            }
            channel.enableVibration(legacy.shouldVibrate());
            if (keeps_legacy_sound(context, legacy.getSound()))
            {
                channel.setSound(legacy.getSound(), notification_sound_attributes());
            }
        }
        nm.createNotificationChannel(channel);
        if (legacy != null)
        {
            nm.deleteNotificationChannel(legacy_id);
        }
    }

    /**
     * The sound of an old channel stays on its new one, so that nobody hears less than before, unless it is the phone's
     * default notification sound, which the app gave its channels when nothing was picked: there the new channel has
     * the Khandaq sound, or the sound picked in the app since. A sound set in the phone's settings stays, None
     * included. A Silent pick keeps the old sound too: the old picker saved Silent for being opened, and the channel
     * rang on with the sound it had.
     */
    static boolean keeps_legacy_sound(final Context context, @Nullable final Uri sound)
    {
        final Uri phone_default = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        final boolean silent_picked = picked_message_sound_uri(context, phone_default) == null;
        return silent_picked || !phone_default.equals(sound);
    }

    static AudioAttributes notification_sound_attributes()
    {
        return new AudioAttributes.Builder().
                setUsage(AudioAttributes.USAGE_NOTIFICATION).
                setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).
                build();
    }

    static void ensure_notification_channels(final Context context, final NotificationManager nm)
    {
        if ((context == null) || (nm == null) || (Build.VERSION.SDK_INT < Build.VERSION_CODES.O))
        {
            return;
        }

        // KHANDAQ (sounds v2, 30.11): the two that ring are those of version 1 until the first change of the set or the
        // vibration; from then on SoundChannels makes and keeps them, and these ids never come back.
        if (!SoundChannels.moved(nm, SoundChannels.Kind.MESSAGES))
        {
            ensure_first_ringing_channels(context, nm);
        }

        MainActivity.channelId_newmessage_vibrate = "khandaq_msg_vibrate_v2";
        final NotificationChannel vibrate_only = new NotificationChannel(
                MainActivity.channelId_newmessage_vibrate,
                context.getString(R.string.notification_channel_message_vibrate),
                NotificationManager.IMPORTANCE_HIGH);
        vibrate_only.setDescription(context.getString(R.string.notification_channel_message_vibrate));
        vibrate_only.setSound(null, null);
        vibrate_only.enableVibration(true);
        nm.createNotificationChannel(vibrate_only);
        MainActivity.notification_channel_newmessage_vibrate = vibrate_only;

        MainActivity.channelId_newmessage_silent = "khandaq_msg_silent_v2";
        final NotificationChannel silent = new NotificationChannel(
                MainActivity.channelId_newmessage_silent,
                context.getString(R.string.notification_channel_message_silent),
                NotificationManager.IMPORTANCE_DEFAULT);
        silent.setDescription(context.getString(R.string.notification_channel_message_silent));
        silent.setSound(null, null);
        silent.enableVibration(false);
        nm.createNotificationChannel(silent);
        MainActivity.notification_channel_newmessage_silent = silent;

        ensure_request_channel(context, nm);
    }

    /** KHANDAQ (sounds, 29.11): the two message channels of version 1 that ring, with the Khandaq sound. */
    private static void ensure_first_ringing_channels(final Context context, final NotificationManager nm)
    {
        final Uri sound_uri = get_message_notification_sound_uri(context);
        final AudioAttributes sound_attrs = notification_sound_attributes();

        // KHANDAQ (sounds, 29.11): the two that ring under new ids, with the Khandaq sound unless one was picked.
        MainActivity.channelId_newmessage_sound_and_vibrate = CHANNEL_ID_MSG_SOUND_AND_VIBRATE;
        final NotificationChannel sound_and_vibrate = new NotificationChannel(
                MainActivity.channelId_newmessage_sound_and_vibrate,
                context.getString(R.string.notification_channel_message_sound_vibrate),
                NotificationManager.IMPORTANCE_HIGH);
        sound_and_vibrate.setDescription(context.getString(R.string.notification_channel_message_sound_vibrate));
        sound_and_vibrate.setSound(sound_uri, sound_attrs);
        sound_and_vibrate.enableVibration(true);
        create_replacing_channel(context, nm, sound_and_vibrate, LEGACY_CHANNEL_ID_MSG_SOUND_AND_VIBRATE);
        MainActivity.notification_channel_newmessage_sound_and_vibrate = sound_and_vibrate;

        MainActivity.channelId_newmessage_sound = CHANNEL_ID_MSG_SOUND;
        final NotificationChannel sound_only = new NotificationChannel(
                MainActivity.channelId_newmessage_sound,
                context.getString(R.string.notification_channel_message_sound),
                NotificationManager.IMPORTANCE_HIGH);
        sound_only.setDescription(context.getString(R.string.notification_channel_message_sound));
        sound_only.setSound(sound_uri, sound_attrs);
        sound_only.enableVibration(false);
        create_replacing_channel(context, nm, sound_only, LEGACY_CHANNEL_ID_MSG_SOUND);
        MainActivity.notification_channel_newmessage_sound = sound_only;
    }

    /**
     * KHANDAQ (redesign, E22): the channel of requests and invitations, a kind of their own. Since they
     * became cards in Requests (E12) nothing told of them and no channel was theirs, so this ID is new;
     * the message channels above keep theirs, and with them the user's settings.
     */
    static void ensure_request_channel(final Context context, final NotificationManager nm)
    {
        // KHANDAQ (sounds v2, 30.11): only until the first change; then SoundChannels keeps the set's channel.
        if ((context == null) || (nm == null) || SoundChannels.moved(nm, SoundChannels.Kind.REQUESTS))
        {
            return;
        }
        final NotificationChannel requests = new NotificationChannel(CHANNEL_ID_REQUESTS,
                context.getString(R.string.air_band_channel_requests), NotificationManager.IMPORTANCE_HIGH);
        requests.setDescription(context.getString(R.string.air_band_channel_requests_description));
        requests.setSound(get_message_notification_sound_uri(context), notification_sound_attributes());
        requests.enableVibration(true);
        // KHANDAQ (sounds, 29.11): a new id for the Khandaq sound, as the message channels got.
        create_replacing_channel(context, nm, requests, LEGACY_CHANNEL_ID_REQUESTS);
    }

    /*
     * action: NOTIFICATION_EDIT_ACTION
     * key: either a friend pubkey or a conference id or a group id, both as hex string representation
     */
    static synchronized void change_msg_notification(final int action, final String key,
                                                     final String notification_title, final String notification_text)
    {
        change_msg_notification(action, key, notification_title, notification_text, 0L, null);
    }

    /**
     * KHANDAQ (redesign, E22): as above, with what the in-app band needs to know of a new message: the
     * sender's send time ({@code sent_at_ms}, 0 when unknown), so that a late delivery comes without a
     * band, and the member who wrote in a group ({@code group_peer_key}, null otherwise), whose name
     * leads the text.
     */
    static synchronized void change_msg_notification(final int action, final String key,
                                                     final String notification_title, final String notification_text,
                                                     final long sent_at_ms, @Nullable final String group_peer_key)
    {
        change_msg_notification(action, key, notification_title, notification_text, sent_at_ms, group_peer_key, null);
    }

    /**
     * KHANDAQ (0.2.64): as above, with the event the notification tells of ({@code event}, null when unknown). An
     * event a push preview already showed brings its notification up to date without a sound, a band or a second
     * alert (docs/PUSH_PREVIEWS.md, "Recipient").
     */
    static synchronized void change_msg_notification(final int action, final String key,
                                                     final String notification_title, final String notification_text,
                                                     final long sent_at_ms, @Nullable final String group_peer_key,
                                                     @Nullable final PushPreviewSeen.Event event)
    {
        if (action == NOTIFICATION_EDIT_ACTION_CLEAR.value)
        {
            Log.i(TAG, "change_msg_notification:NOTIFICATION_EDIT_ACTION_CLEAR");
            global_active_notifications.clear();
            remove_msg_notification();
        }
        else if (action == NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST.value)
        {
            Log.i(TAG, "change_msg_notification:NOTIFICATION_EDIT_ACTION_EMPTY_THE_LIST");
            // only call this when clicking on the notification to remove it
            // so the notification is now already removed!
            global_active_notifications.clear();
        }
        else if (action == NOTIFICATION_EDIT_ACTION_ADD.value)
        {
            if (key != null)
            {
                if (key.length() > 1)
                {
                    Log.i(TAG, "change_msg_notification:NOTIFICATION_EDIT_ACTION_ADD");
                    global_active_notifications.add(key);
                }
            }
            // KHANDAQ (owner, 28.11): a place is named as the list of chats names it, not shown as its wire text
            // "khandaq-location:..."; every message notification and the in-app band come through here.
            final String shown_text = context_s == null ? notification_text
                                      : HelperLocationMessage.previewText(context_s, notification_text);
            // KHANDAQ (owner task 4): one notification per media album, in its words (MediaAlbumAlerts).
            final MediaAlbumAlerts.Shown album = MediaAlbumAlerts.of(context_s, key, group_peer_key, event, shown_text);
            // KHANDAQ (15.12.2026): a forwarded file and its line alert once, the second folded into the notification
            // of the first (ForwardLineAlerts, docs/DESIGN-forward-multi.md 5.1).
            final ForwardLineAlerts.Shown line = (album != null) ? null
                                                 : ForwardLineAlerts.of(context_s, key, group_peer_key, event,
                                                                        notification_text, shown_text);
            final String text = (album != null) ? album.text : (line != null) ? line.text : shown_text;
            show_msg_notification(notification_title, text, key, sent_at_ms, group_peer_key,
                                  (album != null) ? album.event : (line != null) ? line.event : event);
        }
        else if (action == NOTIFICATION_EDIT_ACTION_REMOVE.value)
        {
            Log.i(TAG, "change_msg_notification:NOTIFICATION_EDIT_ACTION_REMOVE");
            if (key != null)
            {
                if (key.length() > 1)
                {
                    global_active_notifications.remove(key);
                    // KHANDAQ #200: cancel THIS conversation's own notification when its chat is opened.
                    remove_msg_notification(key);
                }
            }

            if (global_active_notifications.isEmpty())
            {
                remove_msg_notification();
            }
        }
    }

    static void remove_msg_notification()
    {
        remove_msg_notification(null);
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 65): what opening the place {@code place} of the group
     * takes away: the notification of General or of a topic, its own and no other; for the feed, and for the group as
     * before, which show every row of it, the notification of every place of the group, General's and each topic's,
     * posted by this process or by the push handler in another.
     */
    static synchronized void remove_place_notification(final String group_id, final ForumTopicPlace place)
    {
        if (!is_chat_key(group_id) || (place == null))
        {
            return;
        }
        if (place.showsEveryRow())
        {
            final java.util.Iterator<String> keys = global_active_notifications.iterator();
            while (keys.hasNext())
            {
                final String key = keys.next();
                if ((ForumTopicNotify.topicOf(key) != null) && group_id.equalsIgnoreCase(ForumTopicNotify.chatOf(key)))
                {
                    keys.remove();
                }
            }
            remove_topic_notifications(group_id);
            change_msg_notification(NOTIFICATION_EDIT_ACTION_REMOVE.value, place.chatId(group_id), null, null);
            return;
        }
        // General or a topic: its own notification alone, also when this process lists no other. A tap on a
        // notification empties the list (StartMainActivityWrapper) and the push handler in another process posts
        // without listing, so an empty list does not say that nothing else is up; NOTIFICATION_EDIT_ACTION_REMOVE
        // would then cancel the notification of every chat.
        final String key = place.chatId(group_id);
        global_active_notifications.remove(key);
        remove_msg_notification(key);
    }

    /** The notification of every topic of the group, posted by this process or by an earlier one (rule 65). */
    private static void remove_topic_notifications(final String group_id)
    {
        final Runnable cancel = () -> {
            try
            {
                cancel_chat_notifications((NotificationManager) context_s.getSystemService(
                        Context.NOTIFICATION_SERVICE), msg_notification_tag(group_id + ForumTopicPlace.SEPARATOR));
                final java.util.Iterator<String> shown = last_shown_by_key.keySet().iterator();
                while (shown.hasNext())
                {
                    final String key = shown.next();
                    if ((ForumTopicNotify.topicOf(key) != null)
                        && group_id.equalsIgnoreCase(ForumTopicNotify.chatOf(key)))
                    {
                        shown.remove();
                    }
                }
            }
            catch (Exception e)
            {
                Log.i(TAG, "remove_topic_notifications:EE:" + e.getMessage());
            }
        };
        try
        {
            if (main_handler_s != null)
            {
                main_handler_s.post(cancel);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // KHANDAQ #200: key == null cancels the legacy shared slot AND every per-chat notification we posted;
    // key != null cancels just that one conversation's notification (used when its chat is opened).
    static void remove_msg_notification(final String key)
    {
        Log.i(TAG, "noti_and_badge:remove_notification:");
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    NotificationManager notificationManager = (NotificationManager) context_s.getSystemService(
                            Context.NOTIFICATION_SERVICE);
                    if (!is_chat_key(key))
                    {
                        NotificationGroup.cancel(notificationManager, null, Notification_new_message_ID);
                        cancel_all_chat_notifications(notificationManager);
                        last_shown_by_key.clear();
                    }
                    else
                    {
                        NotificationGroup.cancel(notificationManager, msg_notification_tag(key),
                                                 MSG_NOTIFICATION_ID);
                        last_shown_by_key.remove(key);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };

        try
        {
            if (main_handler_s != null)
            {
                main_handler_s.post(myRunnable);
            }
        }
        catch (Exception e)
        {
        }
    }

    static String resolve_sender_label(String name, String key)
    {
        if (name != null)
        {
            final String trimmed = name.trim();
            if (!trimmed.isEmpty() && !"?".equals(trimmed))
            {
                return trimmed;
            }
        }
        if (key != null && key.length() >= 8)
        {
            try
            {
                final String fromDb = get_friend_name_from_pubkey(key);
                if (fromDb != null)
                {
                    final String trimmed = fromDb.trim();
                    if (!trimmed.isEmpty() && !"?".equals(trimmed))
                    {
                        return trimmed;
                    }
                }
            }
            catch (Exception ignored)
            {
            }
            return key.substring(0, 8).toUpperCase();
        }
        return null;
    }

    /**
     * KHANDAQ (task 27, docs/DESIGN-emoji.md): the words as drawn, without the emoji the rules hide; "Emoji hidden" when
     * nothing visible is left of them.
     */
    static String trim_message_preview(final Context context, String text)
    {
        if (text == null)
        {
            return "";
        }
        return ChatListUiHelper.truncate_preview(
                KhandaqEmojiShown.line(context, ChatListUiHelper.sanitize_preview_body(text)));
    }

    static boolean is_viewing_friend_chat(final String friend_pubkey)
    {
        if ((friend_pubkey == null) || (MainActivity.message_list_activity == null))
        {
            return false;
        }
        try
        {
            final String open_pk = MainActivity.message_list_activity.get_friend_pubkey();
            return (open_pk != null) && friend_pubkey.equalsIgnoreCase(open_pk);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /** The group {@code group_id} is the chat on screen (its activity is resumed). */
    static boolean is_viewing_group_chat(final String group_id)
    {
        if ((group_id == null) || (MainActivity.group_message_list_activity == null))
        {
            return false;
        }
        try
        {
            final String open_id = MainActivity.group_message_list_activity.get_current_group_id();
            return (open_id != null) && group_id.equalsIgnoreCase(open_id);
        }
        catch (Exception e)
        {
            return false;
        }
    }

    /**
     * KHANDAQ (2026-11-20, notification parity): the chat of {@code key} is on screen, a contact's or a group's. A
     * message of the chat on screen plays the short message sound and posts nothing; that held for a contact
     * only, and a group whose chat was open stayed silent.
     */
    static boolean is_viewing_chat(final String key)
    {
        return is_viewing_friend_chat(key) || is_viewing_group_chat(key);
    }

    /** "Name: text" when a member of a group wrote it ({@code member} not blank), else the text alone. */
    static String with_group_member(@Nullable final Context context, @Nullable final String member, final String text)
    {
        if ((context == null) || (member == null) || member.trim().isEmpty())
        {
            return text;
        }
        return context.getString(R.string.air_band_sender_text_format, NameRules.isolate(member.trim()), text);
    }

    /**
     * KHANDAQ (SEC-05, A1; DESIGN-spaces.md 9.2): what the notification of a message and the band say at No text, by
     * what came as {@code event} tells it (null when unknown): the words a push preview of it has for a reaction and
     * for a file (PushPreviewText.selectAt), else the caller's own "New message", {@code newMessage}.
     */
    @StringRes
    static int no_text_words(@Nullable final PushPreviewSeen.Event event, @StringRes final int newMessage)
    {
        if ((event != null) && event.reaction)
        {
            return R.string.push_preview_new_reaction;
        }
        // A file, a voice message, a video or a photo; a row of a media album keeps where it was read.
        if ((event != null) && (event.where == MediaAlbum.Where.FILE))
        {
            return R.string.air_notify_new_file;
        }
        return newMessage;
    }

    /**
     * The notification sound, played by the app: with the in-app band, or for a message the app tells without a
     * notification. KHANDAQ (sounds, 29.11): KhandaqSounds.messageArrived decides first (docs/SOUNDS.md), the burst
     * limit included, which replaced the 1.2 s debounce that was here. KHANDAQ (sounds v2, 30.11): it plays the file
     * of the decision, the set's notification (app_sound_uri), not a fixed khandaq_notification.
     */
    static void play_message_sound_only()
    {
        play_message_sound_only(ChatSound.DEFAULT);
    }

    /** KHANDAQ (sounds v2, 30.11): by the chat's own sound: its set's notification, none when its sound is off. */
    static void play_message_sound_only(@Nullable final String chat_sound)
    {
        if ((!PREF__notification) || (!PREF__notification_sound) || (context_s == null)
            || ChatSound.soundOff(chat_sound))
        {
            return;
        }

        Runnable soundRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    final Uri sound_uri = app_sound_uri(context_s, chat_sound);
                    if (sound_uri == null)
                    {
                        return;
                    }

                    final Ringtone ringtone = RingtoneManager.getRingtone(context_s, sound_uri);
                    if (ringtone == null)
                    {
                        return;
                    }

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
                    {
                        ringtone.setAudioAttributes(notification_sound_attributes());
                    }

                    // KHANDAQ (docs/PARITY-settings.md, A-163; 26.12.2026): at the ringtone's own volume, under
                    // the phone's, not at the percent of the old notification screen, which nothing has opened
                    // since 0.2.10 and which kept the phone's volume of the moment it was opened.

                    if (!ringtone.isPlaying())
                    {
                        ringtone.play();
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };

        if (main_handler_s != null)
        {
            main_handler_s.post(soundRunnable);
        }
    }

    /**
     * KHANDAQ (sounds v2, 30.11): the notification sound the app plays itself (docs/SOUNDS.md, rule 13): the sound the
     * person set in the phone's settings for the message channel that posts now, so that both ring alike, or else the
     * file of the set chosen on this device. Null for none.
     */
    @Nullable
    static Uri app_sound_uri(final Context context)
    {
        return app_sound_uri(context, ChatSound.DEFAULT);
    }

    /** KHANDAQ (sounds v2, 30.11): a chat with a set of its own plays that set's notification (rule 10). */
    @Nullable
    static Uri app_sound_uri(final Context context, @Nullable final String chat_sound)
    {
        final String own = ChatSound.ownSet(chat_sound);
        if (own != null)
        {
            return SoundChannels.setSoundUri(context, own);
        }
        try
        {
            final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null)
            {
                final SoundChannels.PhoneSound phone = SoundChannels.phoneSound(
                        context, nm, SoundSet.chosen, SoundPolicy.Variant.of(KhandaqVibration.vibratesNow(context)));
                if (phone != null)
                {
                    return phone.sound;
                }
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "app_sound_uri:EE:" + e.getMessage());
        }
        return SoundChannels.setSoundUri(context, SoundSet.chosen);
    }

    static void show_msg_notification(final String nf_title, final String nf_text, final String nf_key)
    {
        show_msg_notification(nf_title, nf_text, nf_key, 0L, null);
    }

    static void show_msg_notification(final String nf_title, final String nf_text, final String nf_key,
                                      final long sent_at_ms, @Nullable final String group_peer_key)
    {
        show_msg_notification(nf_title, nf_text, nf_key, sent_at_ms, group_peer_key, null);
    }

    static void show_msg_notification(final String nf_title, final String nf_text, final String nf_key,
                                      final long sent_at_ms, @Nullable final String group_peer_key,
                                      @Nullable final PushPreviewSeen.Event event)
    {
        Log.i(TAG, "noti_and_badge:show_notification:");
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rules 61, 63 and 65): the notification of a place of a
        // group is the place's own, under its key (nf_key): its marks, its rate, its tap and its tag. Its chat is the
        // group (chat_key): the sound, the member who wrote, the photo, the channel and whether the chat is on screen
        // are the group's. The title names the place after the group, read here, off the main thread.
        final String chat_key = ForumTopicNotify.chatOf(nf_key);
        final String place_title = ForumTopicNotify.placeTitle(context_s, nf_key);
        // KHANDAQ (0.2.64): a push preview already sounded for this event (PushPreviewReceiver), by its event key or,
        // for a text or a file that went without one, by the marks the chat's notification holds. That notification
        // may be brought up to date, silently, while it is up; nothing else: no band, no sound. The marks of the
        // other previews it shows stay on it, so that their messages, when they come, are as quiet.
        ArrayList<String> held_marks = null;
        try
        {
            if (context_s != null)
            {
                held_marks = active_push_preview_marks(
                        (NotificationManager) context_s.getSystemService(Context.NOTIFICATION_SERVICE), nf_key);
            }
        }
        catch (Exception e)
        {
            Log.i(TAG, "show_msg_notification:marks:EE:" + e.getMessage());
        }
        final boolean shown_by_push = (event != null) && (held_marks != null)
                                      && !Collections.disjoint(held_marks, event.marks);
        final boolean event_key_shown = PushPreviewSeen.toxArrived(context_s, event);
        final boolean already_alerted = shown_by_push || event_key_shown;
        final ArrayList<String> carried_marks = (held_marks != null) ? held_marks : new ArrayList<String>();
        if (event != null)
        {
            carried_marks.removeAll(event.marks);
        }
        final boolean reaction = (event != null) && event.reaction;
        // KHANDAQ (redesign, E22): while a screen of the app is in front the message may come as the
        // in-app band instead. What the band says reads the database, so it is put together here, before
        // the hop to the main thread, and only when a band could come down at all.
        AirBand.Content band_content = null;
        if (!already_alerted && NotificationPreference.notificationsOn() && (context_s != null) && AirBand.mayShow())
        {
            try
            {
                band_content = AirBand.forMessage(context_s, nf_key, nf_title, nf_text, group_peer_key, event);
            }
            catch (Exception e)
            {
                Log.i(TAG, "show_msg_notification:band:EE:" + e.getMessage());
            }
        }
        final AirBand.Content band = band_content;
        // KHANDAQ (2026-11-20, notification parity): in a group the member who wrote leads the text of the system
        // notification ("Name: text"), as the in-app band says it (AirBand.forMessage), and as iOS and the desktop
        // say it. Only the group's name was there, so nobody could tell who wrote. Read here, off the main thread,
        // as the band's content is.
        // KHANDAQ (task 18, A6): only Normal names who wrote in a group (DESIGN-spaces.md 9.2).
        String member_name = null;
        if ((PREF__notification_level == NotifyLevel.NORMAL) && !TextUtils.isEmpty(group_peer_key)
            && !TextUtils.isEmpty(nf_key))
        {
            try
            {
                member_name = HelperGroup.tox_group_peer_get_name__wrapper(chat_key, group_peer_key);
            }
            catch (Throwable ignored)
            {
                // The group may be gone from toxcore; the text still says enough.
            }
        }
        final String group_member = member_name;
        // KHANDAQ (sounds v2, 30.11): the chat's own sound (docs/SOUNDS.md, rule 10), read here off the main thread.
        final String chat_sound = ChatMuteStore.readSound(chat_key);
        Runnable myRunnable = new Runnable()
        {
            @Override
            public void run()
            {
                try
                {
                    final boolean appInForeground = MainActivity.main_activity_resumed &&
                                                    (MainActivity.main_activity_s != null) &&
                                                    (!MainActivity.main_activity_s.isFinishing());
                    final boolean chat_on_screen = is_viewing_chat(chat_key);

                    // KHANDAQ (redesign, E22): the band takes the place of the notification and of the
                    // sound-only path below; a gate, a call or a locked phone keep those paths.
                    if (band != null)
                    {
                        switch (AirBand.messageOutcome(chat_key, sent_at_ms))
                        {
                            case BAND:
                                if (AirBand.show(band))
                                {
                                    // KHANDAQ (sounds, 29.11): the band comes with the notification sound, once.
                                    if (KhandaqSounds.messageArrived(sent_at_ms, reaction, false, false, chat_sound)
                                        == SoundPolicy.Sound.NOTIFICATION)
                                    {
                                        play_message_sound_only(chat_sound);
                                    }
                                    return;
                                }
                                // It could not come down: as before the band.
                                break;
                            case QUIET:
                                if (!chat_on_screen)
                                {
                                    // The backlog of coming back and a late delivery: no band, no sound.
                                    return;
                                }
                                // The chat on screen keeps its sound, below.
                                break;
                            default:
                                break;
                        }
                    }

                    if (appInForeground || chat_on_screen)
                    {
                        // KHANDAQ (#H3 parity): suppress the ring for the first 3s after the app becomes
                        // active. On entry the Tox backlog / offline-queue flushes and each flushed message
                        // runs this callback, which rang "on entry, nothing new". A message that genuinely
                        // arrives while already foregrounded (>3s after resume) still rings normally.
                        // KHANDAQ (sounds, 29.11): the chat on screen plays message_in (KhandaqSounds), the
                        // main screen the notification sound.
                        // KHANDAQ (task 18, A6): at Off no notification sound; the chat on screen keeps its own.
                        // KHANDAQ (SEC-05, A2; DESIGN-spaces.md 9.2): so at Off the policy is asked for the chat on
                        // screen only, where it plays message_in itself, and a notification sound it gives there, the
                        // app not in front, is not played; the in-chat sounds keep to their own settings.
                        final boolean off = PREF__notification_level == NotifyLevel.OFF;
                        if (!already_alerted && (!off || chat_on_screen)
                            && (System.currentTimeMillis() - MainActivity.main_activity_resumed_ts) >= 3000L
                            && (KhandaqSounds.messageArrived(sent_at_ms, reaction, chat_on_screen, false,
                                                             chat_sound) == SoundPolicy.Sound.NOTIFICATION)
                            && !off)
                        {
                            play_message_sound_only(chat_sound);
                        }
                        return;
                    }

                    final NotificationManager nm = (NotificationManager) context_s.getSystemService(
                            Context.NOTIFICATION_SERVICE);
                    // KHANDAQ (0.2.64): a notification the person already put away does not come back for an
                    // event the push preview told of.
                    if (already_alerted && (active_push_preview_marks(nm, nf_key) == null))
                    {
                        return;
                    }

                    // KHANDAQ #200: rate-limit PER conversation (not globally), so a message in chat B
                    // is never suppressed just because chat A notified within the window.
                    final String rl_key = (nf_key != null && nf_key.length() > 1) ? nf_key : "__default__";
                    final Long last_key_shown = last_shown_by_key.get(rl_key);
                    // KHANDAQ (owner task 4): a silent update is not held back by the rate limit: the rows of an album
                    // come within it, and its caption would never reach the notification (MediaAlbumAlerts).
                    if (already_alerted || (last_key_shown == null) ||
                        ((last_key_shown + Notification_new_message_every_millis) < System.currentTimeMillis()))
                    {
                        if (NotificationPreference.notificationsOn())
                        {
                            last_shown_by_key.put(rl_key, System.currentTimeMillis());
                            Notification_new_message_last_shown_timestamp = System.currentTimeMillis();
                            PendingIntent pendingIntent = open_chat_pending_intent(context_s, nf_key);
                            // KHANDAQ (sounds v2, 30.11): the vibration setting with the ringer mode of this moment
                            // (rule 12); with Only in silent mode it picks the channel variant (rule 13).
                            final boolean vibrate_now = KhandaqVibration.vibratesNow(context_s);
                            // -- notification ------------------
                            // -- notification -----------------
                            NotificationCompat.Builder b = NotificationGroup.builder(context_s, nm,
                                    message_channel_id(context_s, nm, PREF__notification_sound,
                                                       vibrate_now, chat_key, nf_title, chat_sound));

                            b.setContentIntent(pendingIntent);
                            // KHANDAQ (redesign v2, C12): the app's mark as every other notification of it, in the
                            // accent; the orange disc it was came out as a white blot in the status bar.
                            b.setSmallIcon(R.drawable.ic_stat_khandaq);
                            b.setColor(AirUi.color(context_s, R.color.kq_accent));
                            b.setPriority(NotificationCompat.PRIORITY_HIGH);
                            b.setCategory(NotificationCompat.CATEGORY_MESSAGE);
                            b.setLights(Color.parseColor("#ffce00"), 500, 500);

                            // KHANDAQ (sounds v2, 30.11): Vibrate only vibrates, No sound does not (rule 12).
                            if (ChatSound.VIBRATE.equals(chat_sound)
                                || (vibrate_now && !ChatSound.NONE.equals(chat_sound)))
                            {
                                long[] vibrate_pattern = {100, 300};
                                b.setVibrate(vibrate_pattern);
                            }

                            if (already_alerted)
                            {
                                b.setSilent(true);
                                b.setOnlyAlertOnce(true);
                            }
                            else if (PREF__notification_sound
                                     && (KhandaqSounds.messageArrived(sent_at_ms, reaction, false, true, chat_sound)
                                         != SoundPolicy.Sound.NOTIFICATION))
                            {
                                // KHANDAQ (sounds, 29.11): in a call, within the burst limit and for a reaction the
                                // notification shows without its sound (docs/SOUNDS.md, rules 1, 4 and 6).
                                b.setSilent(true);
                            }
                            put_push_preview_marks(b, carried_marks);

                            // KHANDAQ (task 18, A6; DESIGN-spaces.md 9.2): by the level. No text names the
                            // contact or the group and says only what came; No sender name says the words under
                            // "Khandaq", without the contact, the group, who wrote or the photo; Normal as before.
                            final boolean names = PREF__notification_level != NotifyLevel.NO_SENDER;
                            final String senderLabel = names ? ForumTopicNotify.titled(resolve_sender_label(nf_title,
                                    chat_key), place_title) : null;
                            // KHANDAQ (SEC-05, A1): what came, by its event: "New file", "New reaction" or
                            // "New message".
                            final String genericBody = context_s.getString(
                                    no_text_words(event, R.string.MainActivity_notification_new_message2));
                            b.setContentTitle(senderLabel != null
                                    ? senderLabel
                                    : context_s.getString(R.string.notification_app_title));
                            b.setAutoCancel(true);

                            if (PREF__notification_level != NotifyLevel.NO_TEXT)
                            {
                                final String preview = trim_message_preview(context_s, nf_text);
                                if (!preview.isEmpty())
                                {
                                    final String said = with_group_member(context_s, group_member, preview);
                                    b.setContentText(said);
                                    b.setStyle(new NotificationCompat.BigTextStyle().bigText(said));
                                }
                                else
                                {
                                    // KHANDAQ #200: an empty preview is almost always a media/file message:
                                    // show an attachment label instead of the generic "new message" body.
                                    b.setContentText(with_group_member(context_s, group_member, context_s.getString(
                                            R.string.notification_media_generic)));
                                }
                            }
                            else
                            {
                                b.setContentText(genericBody);
                            }

                            if (names)
                            {
                                try
                                {
                                    final android.graphics.Bitmap largeIcon =
                                            get_friend_notification_large_icon(context_s, chat_key);
                                    if (largeIcon != null)
                                    {
                                        b.setLargeIcon(largeIcon);
                                    }
                                }
                                catch (Exception ignored)
                                {
                                }
                            }

                            Notification notification3 = b.build();
                            // KHANDAQ #200: post under a stable PER-CHAT id so different conversations
                            // no longer overwrite one shared notification slot.
                            post_msg_notification(context_s, nm, nf_key, notification3);
                            // -- notification ------------------
                            // -- notification ------------------
                        }
                    }
                    else if (PREF__notification_sound && !already_alerted
                             && (PREF__notification_level != NotifyLevel.OFF)
                             && (KhandaqSounds.messageArrived(sent_at_ms, reaction, false, false, chat_sound)
                                 == SoundPolicy.Sound.NOTIFICATION))
                    {
                        play_message_sound_only(chat_sound);
                    }
                }
                catch (Exception e)
                {
                    e.printStackTrace();
                }
            }
        };

        try
        {
            if (main_handler_s != null)
            {
                main_handler_s.post(myRunnable);
            }
        }
        catch (Exception e)
        {
        }
    }

    private static volatile long pending_notification_chat_key_ts = 0L;
    // KHANDAQ (audit #8): how long a chat-open may wait behind the app lock. The tap already cleared
    // the notification, so a key that is still pending long after the tap must be dropped rather than
    // popping a chat open out of context on some later, unrelated unlock. Generous enough that the
    // honest path (cold start -> password -> DB mount -> MainActivity) never loses the chat-open.
    private static final long PENDING_OPEN_CHAT_MAX_AGE_MS = 120_000L;

    static void store_pending_open_chat_key(final String key)
    {
        if ((key != null) && (key.length() > 1))
        {
            TRIFAGlobals.pending_notification_chat_key = key;
            pending_notification_chat_key_ts = System.currentTimeMillis();
        }
    }

    static String extract_open_chat_key_from_intent(final Intent intent)
    {
        if (intent == null)
        {
            return null;
        }
        String key = intent.getStringExtra(EXTRA_OPEN_CHAT_KEY);
        if ((key != null) && (key.length() > 1))
        {
            return key;
        }
        key = intent.getStringExtra(EXTRA_SENDER_PUBKEY);
        if ((key != null) && (key.length() > 1))
        {
            return key;
        }
        key = intent.getStringExtra("from");
        if ((key != null) && (key.length() > 1))
        {
            return key;
        }
        return null;
    }

    static void consume_pending_open_chat(final Context c)
    {
        final String key = TRIFAGlobals.pending_notification_chat_key;
        if ((key == null) || (key.length() < 2) || (c == null))
        {
            return;
        }
        // KHANDAQ (audit #8): a stale deferral must not surface later out of context: the tap that
        // stored this key already dismissed the notification, so an expired key is dropped and the user
        // reopens the chat from the list.
        if ((System.currentTimeMillis() - pending_notification_chat_key_ts) > PENDING_OPEN_CHAT_MAX_AGE_MS)
        {
            TRIFAGlobals.pending_notification_chat_key = null;
            return;
        }
        // KHANDAQ (audit #8): a notification tap on a locked app runs this from MainActivity.onResume,
        // which would open the chat ON TOP of the PIN screen the app-lock just raised. The question is
        // "is a gate up / owed right now", not "was this process ever unlocked": on a warm process the
        // background gate fires with process_unlocked already true. Keep the key pending instead of
        // dropping it: MainActivity resumes again when the PIN screen finishes, and the chat opens then.
        if (AppLockHelper.isGateUp(c))
        {
            return;
        }
        TRIFAGlobals.pending_notification_chat_key = null;
        open_chat_from_notification_key(c, key);
    }

    static void open_chat_from_notification_key(final Context c, final String key)
    {
        if ((c == null) || (key == null) || (key.length() < 2))
        {
            return;
        }
        // KHANDAQ (redesign, E22): the notification of a request or an invitation opens Requests.
        if (OPEN_REQUESTS_KEY.equals(key))
        {
            AirBand.openRequests(c);
            return;
        }
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 64): the notification of a place opens that place
        // over the list of the topics; a topic's key in a group this device knows no topics of opens its group, as
        // before.
        if (ForumTopicNotify.openPlace(c, key))
        {
            return;
        }
        if (ForumTopicNotify.topicOf(key) != null)
        {
            open_chat_from_notification_key(c, ForumTopicNotify.chatOf(key));
            return;
        }
        try
        {
            final long friend_num = tox_friend_by_public_key__wrapper(key);
            if (friend_num >= 0)
            {
                MessageListActivity.show_messagelist_for_friend(c, key, null);
                return;
            }
        }
        catch (Exception ignored)
        {
        }
        try
        {
            if (orma.selectFromGroupDB().group_identifierEq(key.toLowerCase()).count() > 0)
            {
                GroupMessageListActivity.show_messagelist_for_id(c, key, null);
                return;
            }
            if (orma.selectFromGroupDB().group_identifierEq(key).count() > 0)
            {
                GroupMessageListActivity.show_messagelist_for_id(c, key, null);
                return;
            }
        }
        catch (Exception ignored)
        {
        }
        try
        {
            if (orma.selectFromConferenceDB().conference_identifierEq(key).count() > 0)
            {
                Intent intent = new Intent(c, ConferenceMessageListActivity.class);
                intent.putExtra("conf_id", key);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(intent);
            }
        }
        catch (Exception ignored)
        {
        }
    }

    // ---- KHANDAQ (redesign, E22): requests and invitations, a kind of their own ----

    /** Their channel, created next to the message channels (ensure_request_channel). */
    static final String CHANNEL_ID_REQUESTS = "khandaq_requests_v2";
    /** The channel it replaced when the Khandaq notification sound came (create_replacing_channel). */
    static final String LEGACY_CHANNEL_ID_REQUESTS = "khandaq_requests";
    /** The chat key of a notification that opens Requests rather than a chat. */
    static final String OPEN_REQUESTS_KEY = "air:requests";
    /** They post under a tag of their own, clear of the message ids that remove_msg_notification takes back. */
    private static final String REQUEST_NOTIFICATION_TAG = "khandaq_request";
    /** The cards whose notification is up, so that an answer takes it back. */
    private static final Set<String> posted_request_cards = ConcurrentHashMap.newKeySet();

    private static String request_card(final String public_key)
    {
        return "request:" + public_key;
    }

    /** One card per kind, contact and group, as AirInviteStore keeps them: a repeat replaces the card. */
    private static String invite_card(final AirInviteStore.Invite invite)
    {
        return "invite:" + invite.kind.name() + ":" + invite.inviterKey + ":" + invite.groupId();
    }

    /** True when a request from this key already waits as a card, so a repeat is not told again. */
    static boolean is_request_waiting(final String public_key)
    {
        final AirRequestStore.Pending probe = AirRequestStore.Pending.of(public_key, "", 0L);
        if (probe == null)
        {
            return false;
        }
        for (final AirRequestStore.Pending waiting : AirRequestStore.snapshot())
        {
            if (waiting.publicKey.equals(probe.publicKey))
            {
                return true;
            }
        }
        return false;
    }

    /** True when this contact's invitation to this group already waits as a card. */
    static boolean is_invite_waiting(final AirInviteStore.Kind kind, final String inviter_key, final byte[] data)
    {
        final AirInviteStore.Invite probe = AirInviteStore.Invite.of("probe", kind, inviter_key, "",
                                                                     AirInviteStore.hex(data), 0, 0L);
        if (probe == null)
        {
            return false;
        }
        final String card = invite_card(probe);
        for (final AirInviteStore.Invite waiting : AirInviteStore.snapshot())
        {
            if (invite_card(waiting).equals(card))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * A new contact request, from the toxcore callback: the band while a screen of the app is in front,
     * otherwise a notification of its own. The card waits in Requests either way.
     */
    static void notify_incoming_request(final String public_key, final String message)
    {
        final AirRequestStore.Pending request = AirRequestStore.Pending.of(public_key, message, 0L);
        if ((request == null) || (!NotificationPreference.notificationsOn()) || (context_s == null))
        {
            return;
        }
        tell_request(request_card(request.publicKey), AirBand.forRequest(context_s, request.publicKey, request.message),
                     null);
    }

    /**
     * A new invitation to a group, kept as a card: who invites, then the group. As on iOS, the invitation
     * of a muted contact waits in Requests without a sound, a band or a notification.
     */
    static void notify_group_invite(final AirInviteStore.Invite invite)
    {
        if ((invite == null) || (!NotificationPreference.notificationsOn()) || (context_s == null))
        {
            return;
        }
        final FriendList inviter = HelperFriend.lookup_friendlist_by_pubkey(invite.inviterKey);
        if ((inviter != null) && ChatMute.isMutedNow(inviter.muted_until))
        {
            return;
        }
        Bitmap photo = null;
        try
        {
            photo = get_friend_notification_large_icon(context_s, invite.inviterKey);
        }
        catch (Exception ignored)
        {
        }
        // KHANDAQ (task 18, A6): No sender name names neither who invites nor the group, nor shows the photo.
        tell_request(invite_card(invite), AirBand.forInvite(context_s, invite, inviter),
                     (PREF__notification_level == NotifyLevel.NO_SENDER) ? null : photo);
    }

    /**
     * On the main thread: the band once past the grace of coming back while a screen with content is in
     * front; nothing within that grace, which is the backlog; the notification while the app is away,
     * locked, on a gate or in a call, or when the band could not come down.
     */
    private static void tell_request(final String card, final AirBand.Content content, @Nullable final Bitmap photo)
    {
        if (main_handler_s == null)
        {
            return;
        }
        main_handler_s.post(() -> {
            try
            {
                switch (AirBand.requestOutcome())
                {
                    case QUIET:
                        return;
                    case BAND:
                        if (AirBand.show(content))
                        {
                            // KHANDAQ (sounds, 29.11): the notification sound, as a message's band has it.
                            if (KhandaqSounds.messageArrived(0L, false, false, false)
                                == SoundPolicy.Sound.NOTIFICATION)
                            {
                                play_message_sound_only();
                            }
                            return;
                        }
                        break;
                    default:
                        break;
                }
                post_request_notification(card, content, photo);
            }
            catch (Exception e)
            {
                Log.i(TAG, "tell_request:EE:" + e.getMessage());
            }
        });
    }

    private static void post_request_notification(final String card, final AirBand.Content content,
                                                  @Nullable final Bitmap photo)
    {
        final Context c = context_s;
        final NotificationManager nm = (c == null) ? null
                                                   : (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null)
        {
            return;
        }
        ensure_request_channel(c, nm);
        // KHANDAQ (sounds v2, 30.11): requests ring with the set chosen on this device, as messages do (rule 13).
        final String channel_id = SoundChannels.channel(c, nm, SoundChannels.Kind.REQUESTS, SoundSet.chosen,
                                                        SoundPolicy.Variant.of(KhandaqVibration.vibratesNow(c)));
        final Intent open = new Intent(c, StartMainActivityWrapper.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        // An action of its own per card, so that no two cards share one PendingIntent.
        open.setAction("com.zoffcc.applications.trifa.open_requests." + card.hashCode());
        open.putExtra(EXTRA_OPEN_CHAT_KEY, OPEN_REQUESTS_KEY);
        final PendingIntent tap = PendingIntent.getActivity(c, card.hashCode(), open,
                                                            PendingIntent.FLAG_UPDATE_CURRENT |
                                                            PendingIntent.FLAG_IMMUTABLE);
        final NotificationCompat.Builder b = NotificationGroup.builder(c, nm, channel_id);
        b.setSmallIcon(R.drawable.ic_stat_khandaq);
        b.setContentTitle(content.title);
        if (!content.body.isEmpty())
        {
            b.setContentText(content.body);
            b.setStyle(new NotificationCompat.BigTextStyle().bigText(content.body));
        }
        if (photo != null)
        {
            b.setLargeIcon(photo);
        }
        b.setCategory(NotificationCompat.CATEGORY_SOCIAL);
        b.setPriority(NotificationCompat.PRIORITY_HIGH);
        b.setAutoCancel(true);
        b.setContentIntent(tap);
        if (!PREF__notification_sound
            || (KhandaqSounds.messageArrived(0L, false, false, true) != SoundPolicy.Sound.NOTIFICATION))
        {
            // The channel rings; the app's own sound setting still keeps this one quiet, and so do a call and the
            // burst limit (KHANDAQ sounds, 29.11).
            b.setSilent(true);
        }
        NotificationGroup.post(c, nm, REQUEST_NOTIFICATION_TAG, card.hashCode(), b.build());
        posted_request_cards.add(card);
    }

    /** Takes back the notification of a request or an invitation once its card is answered (main thread). */
    static void forget_answered_requests()
    {
        final Context c = context_s;
        if (posted_request_cards.isEmpty() || (c == null))
        {
            return;
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): while the requests or the invitations do not read, no card is known
        // answered: none is taken back.
        final List<AirRequestStore.Pending> requests = AirRequestStore.readOrNull();
        final List<AirInviteStore.Invite> invites = AirInviteStore.readOrNull();
        if (requests == null || invites == null)
        {
            return;
        }
        final Set<String> waiting = new HashSet<>();
        for (final AirRequestStore.Pending request : requests)
        {
            waiting.add(request_card(request.publicKey));
        }
        for (final AirInviteStore.Invite invite : invites)
        {
            waiting.add(invite_card(invite));
        }
        final NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        for (final String card : posted_request_cards)
        {
            if (!waiting.contains(card))
            {
                posted_request_cards.remove(card);
                if (nm != null)
                {
                    NotificationGroup.cancel(nm, REQUEST_NOTIFICATION_TAG, card.hashCode());
                }
            }
        }
    }
}
