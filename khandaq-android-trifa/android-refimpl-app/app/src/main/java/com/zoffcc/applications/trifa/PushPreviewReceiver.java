package com.zoffcc.applications.trifa;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.preference.PreferenceManager;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * KHANDAQ (0.2.64): a wake push that carries a preview (docs/PUSH_PREVIEWS.md, "Android FirebaseMessagingService").
 *
 * <p>The relay sends it data-only, so this runs in the background too, often in a process that has just started for
 * it: no database, no Tox, no screen. All it needs is in SharedPreferences: this installation's master key M, from
 * which the key of the sender follows, and the settings. It decrypts the preview, shows it on the chat's own
 * notification, a topic's on the notification of its place (so that the message, when Tox brings it, updates that one
 * rather than adding a second), and wakes Tox as a wake always did. A preview it cannot read goes the way every wake
 * went before (WakePush).
 */
public final class PushPreviewReceiver
{
    private static final String TAG = "trifa.PushPreviewRecv";

    static final String DATA_PREVIEW = "khq_pv";
    static final String DATA_REPEAT = "khq_rep";
    static final String DATA_SENDER = "sender_pubkey";
    /** KHANDAQ (task 57): the relay's event id of the preview, under which a text's preview waits for its chat. */
    static final String DATA_PID = "khq_pid";

    /** How long the handler waits for the name of a sender this device knows, when the database is open anyway. */
    private static final long LOCAL_NAME_WAIT_MS = 250L;
    private static final ExecutorService LOCAL_NAME = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "khandaq-push-preview-name");
        thread.setDaemon(true);
        return thread;
    });

    /** What became of a preview. */
    enum Outcome
    {
        /** Not ours to read: the caller sends it the old way. */
        UNREADABLE,
        SHOWN,
        /** Already shown, by a push or over Tox. */
        ALREADY_SHOWN,
        /** That chat is on the screen. */
        CHAT_OPEN,
        /** That chat is muted on this device. */
        MUTED,
        /** New-message notifications are off. */
        NOTIFICATIONS_OFF,
        /**
         * KHANDAQ (parity GRP-08): a group preview that does not say it mentions us, with Only when someone mentions you
         * on (docs/DESIGN-group-mentions-hidden.md section 4). Tox is woken all the same; the message decides.
         */
        NOT_A_MENTION,
        /** KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): a call's wake from a contact whose call is there. */
        CALL_THERE
    }

    private PushPreviewReceiver()
    {
    }

    /**
     * Called by the FCM service before WakePush, on the service's worker thread. True when the push was taken care
     * of here (a preview read, whatever became of it, or the relay's silent repeat of one), false when it is to go
     * the way every wake went before.
     */
    public static boolean onWake(final Context context, final Map<String, String> data)
    {
        if ((context == null) || (data == null))
        {
            return false;
        }
        try
        {
            final String preview = data.get(DATA_PREVIEW);
            if ((preview == null) || preview.isEmpty())
            {
                if (!"1".equals(data.get(DATA_REPEAT)))
                {
                    return false;
                }
                // The relay repeats an event it already sent a preview of (a retry of the sender) without the
                // preview: it wakes Tox like the first one, and never puts up "somebody is trying to reach you".
                Log.i(TAG, "silent repeat of a preview push");
                nudge(context);
                return true;
            }
            final Outcome outcome = present(context, data.get(DATA_SENDER), preview, data.get(DATA_PID));
            if (outcome == Outcome.UNREADABLE)
            {
                Log.i(TAG, "preview push not readable here");
                return false;
            }
            Log.i(TAG, "preview push: " + outcome);
            nudge(context);
            return true;
        }
        catch (Throwable e)
        {
            // Whatever went wrong here, the wake still goes the way it always went (WakePush).
            Log.i(TAG, "onWake:EE:" + e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * KHANDAQ (NOT-03): whether a call with the contact rings or goes on in the app, by the call's state and the key of
     * whom it is with (Callstate): ours to them or theirs to us.
     */
    static boolean callWith(final String senderKey, final int callState, final String callFriendKey)
    {
        return (callState != 0) && (senderKey != null) && (callFriendKey != null)
               && senderKey.equalsIgnoreCase(callFriendKey);
    }

    /** Wakes a running Tox, as WakePush does; a Tox that does not run starts when the notification is tapped. */
    private static void nudge(final Context context)
    {
        try
        {
            if (TrifaToxService.is_tox_started)
            {
                // KHANDAQ (RU 2026-11, C5): a push came through, so restricted-network passes go at full speed.
                TrifaToxService.on_push_wake();
                final Intent wake = new Intent(WakePush.WAKE_ACTION);
                wake.setPackage(context.getPackageName());
                context.sendBroadcast(wake);
            }
        }
        catch (RuntimeException e)
        {
            Log.i(TAG, "nudge:EE:" + e.getClass().getSimpleName());
        }
    }

    private static Outcome present(final Context context, final String senderHex, final String preview,
                                   final String pid)
    {
        if (!PushPreviewStore.supported() || (senderHex == null)
            || (senderHex.length() != PushPreviewCrypto.PUBLIC_KEY_BYTES * 2))
        {
            return Outcome.UNREADABLE;
        }
        final String senderKey = PushPreviewStore.friendKey(senderHex);
        // Only a contact this device handed its K to and has not deleted or blocked since: anyone else's wake is the
        // generic one, as every wake was before previews.
        if ((senderKey == null) || !PushPreviewStore.isAllowedSender(context, senderKey))
        {
            return Outcome.UNREADABLE;
        }
        final byte[] key = PushPreviewCrypto.friendKey(PushPreviewStore.existingMasterKey(context),
                                                       PushPreviewCrypto.unhex(senderKey,
                                                                               PushPreviewCrypto.PUBLIC_KEY_BYTES));
        final byte[] plain = PushPreviewCrypto.open(key, preview);
        final PushPreviewPayload p = PushPreviewPayload.parse(plain);
        if (p == null)
        {
            return Outcome.UNREADABLE;
        }
        // KHANDAQ (task 57, NOT-06, docs/PUSH_PREVIEWS.md "A text's preview in its chat"): a text's preview waits for
        // its chat, still sealed, whatever becomes of its notification below: a call, a mute, the level, the chat on
        // the screen (PushRows).
        PushRows.keep(context, senderKey, pid, preview, plain.length, p);
        // The call is there already: its screen and its notification say it.
        if (PushPreviewPayload.KIND_CALL.equals(p.kind)
            && callWith(senderKey, Callstate.state, Callstate.friend_pubkey))
        {
            return Outcome.CALL_THERE;
        }

        // The app keeps a friend's chat under the friend's key and a group's under its chat id, lowercase.
        final String chatKey = (p.groupId != null) ? p.groupId.toLowerCase(Locale.ROOT) : senderKey;
        // KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 68): a preview of a topic goes in the notification
        // of its place, under the place's key (ForumTopicPlace.chatId): its tag, its tap and its marks; one without
        // tid in General's, the group's own. Its sound, its channel and the chat on screen stay the group's.
        final String placeKey = ForumTopicPlace.ofTopic(p.forumTopicId).chatId(chatKey);
        if (PushPreviewStore.isMuted(context, chatKey))
        {
            return Outcome.MUTED;
        }
        // KHANDAQ (rule 68): the topic's own mute holds back a preview of the topic, a mention too, as the group's
        // holds back every preview of the group; the mention gets through when its message comes (rule 67).
        if ((p.forumTopicId != null) && PushPreviewStore.isMuted(context, placeKey))
        {
            return Outcome.MUTED;
        }
        final SharedPreferences settings = PreferenceManager.getDefaultSharedPreferences(context);
        // KHANDAQ (task 18, A6): the level Off is notifications off too (DESIGN-spaces.md 9.2).
        if (!settings.getBoolean("notifications_new_message", true)
            || (NotificationPreference.level(settings) == NotifyLevel.OFF)
            || !NotificationManagerCompat.from(context).areNotificationsEnabled())
        {
            return Outcome.NOTIFICATIONS_OFF;
        }
        if (isChatOpen(chatKey, p.groupId != null))
        {
            return Outcome.CHAT_OPEN;
        }
        // KHANDAQ (parity GRP-09, docs/DESIGN-group-mentions-hidden.md 3.3 rule 3): the contact is a member hidden
        // here in that group, as its 190/02 set tells. Only while the profile's database is open: a process the push
        // started knows nobody hidden, and the 190/03 set already keeps the member's messages from waking us.
        if ((p.groupId != null)
            && GroupMessageWakes.presenceNamesOneOf(p.groupId, GroupHiddenMembers.keysIn(p.groupId),
                                                    PushPreviewStore.presenceOf(context, senderKey)))
        {
            return Outcome.MUTED;
        }
        if ((p.groupId != null)
            && !GroupAttention.previewAlerts(p.kind, p.mention,
                                             NotificationPreference.readOr(settings, GroupAttention.PREF_MENTIONS_ONLY,
                                                                           false)))
        {
            return Outcome.NOT_A_MENTION;
        }

        final NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null)
        {
            return Outcome.UNREADABLE;
        }
        // KHANDAQ (docs/NAMES.md §9): the names this device has come first, whatever the preview says.
        final String localName = localName(senderKey);
        final String localGroupName = (p.groupId != null) ? localGroupName(p.groupId) : null;
        final String placeTitle = placeTitle(context, chatKey, p);
        final SharedPreferences seen = PushPreviewSeen.prefs(context);
        final PushPreviewSeen.Event event = PushPreviewSeen.forPreview(senderKey, p);
        final long nowMs = System.currentTimeMillis();
        // One decision for the check and the record: the Tox path (HelperMsgNotification) asks the same memory.
        synchronized (PushPreviewSeen.SHARED)
        {
            // The marks of the previews the place's notification shows and Tox has not brought yet: one of them
            // again is a retry of that event under another event id, and adds nothing.
            final ArrayList<String> held = HelperMsgNotification.active_push_preview_marks(nm, placeKey);
            if (((held != null) && !Collections.disjoint(held, event.marks))
                || !PushPreviewSeen.SHARED.pushMayShow(seen, event, nowMs))
            {
                return Outcome.ALREADY_SHOWN;
            }
            final PushPreviewText.Shown shown = PushPreviewText.selectAt(
                    p, localName, localGroupName, NotificationPreference.level(settings), nowMs / 1000L,
                    labels(context));
            post(context, nm, settings, chatKey, shown, event, (held != null) ? held : new ArrayList<String>(),
                 placeKey, placeTitle);
            PushPreviewSeen.SHARED.pushShown(seen, event, nowMs);
        }
        HelperMsgNotification.note_chat_notification_shown(placeKey);
        return Outcome.SHOWN;
    }

    /**
     * The chat is on the screen, the same test the Tox path makes. Nothing is on the screen in a process the push
     * started, and these references are null there.
     */
    private static boolean isChatOpen(final String chatKey, final boolean group)
    {
        try
        {
            if (!group)
            {
                return HelperMsgNotification.is_viewing_friend_chat(chatKey);
            }
            final GroupMessageListActivity open = MainActivity.group_message_list_activity;
            final String openId = (open != null) ? open.get_current_group_id() : null;
            return (openId != null) && openId.equalsIgnoreCase(chatKey);
        }
        catch (RuntimeException e)
        {
            return false;
        }
    }

    /**
     * The name the sender has on this device (alias, else name, cleaned; docs/NAMES.md §9): only from a database that
     * is already open, and only as long as LOCAL_NAME_WAIT_MS, since the lock of that database may be held by
     * something slow.
     */
    private static String localName(final String senderKey)
    {
        return lookUp(() -> {
            final List<FriendList> found = TrifaToxService.orma.selectFromFriendList().
                    tox_public_key_stringEq(senderKey).toList();
            if ((found == null) || found.isEmpty())
            {
                return null;
            }
            final FriendList f = found.get(0);
            return HelperFriend.display_name_from_friendlist(f, f.tox_public_key_string);
        });
    }

    /** The name a group has on this device (its stored name, display-safe), under the same limits. */
    private static String localGroupName(final String groupId)
    {
        return lookUp(() -> {
            final List<GroupDB> found = TrifaToxService.orma.selectFromGroupDB().
                    group_identifierEq(groupId.toLowerCase(Locale.ROOT)).toList();
            if ((found == null) || found.isEmpty())
            {
                return null;
            }
            return HelperGroup.group_display_text(HelperGroup.get_group_display_name(groupId, found.get(0).name));
        });
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15, rule 68): the title of the preview's place, which follows the
     * group's name (rule 63): a topic's as this device holds it, else as the preview carries it (rule 40), General's
     * for none (ForumTopicNotify.previewPlaceTitle). Null for a contact's preview.
     */
    @Nullable
    private static String placeTitle(final Context context, final String chatKey, final PushPreviewPayload p)
    {
        if (p.groupId == null)
        {
            return null;
        }
        final String held = (p.forumTopicId != null) ? heldTopicTitle(chatKey, p.forumTopicId) : null;
        return ForumTopicNotify.previewPlaceTitle(context, chatKey, p.forumTopicId, held, p.forumTopicTitle);
    }

    /**
     * The title this device holds for the topic, under the same limits as the names: as the screens read the topics,
     * else from their table, read without keeping it, so that a read the wait cuts short is never kept as the topics
     * held (ForumTopicScreens.held). Null for a topic not held or held with no name.
     */
    @Nullable
    private static String heldTopicTitle(final String groupId, final String topicId)
    {
        return lookUp(() -> {
            final Map<String, ForumTopicListRules.Topic> read = ForumTopicScreens.heldIfRead(groupId);
            final ForumTopicListRules.Topic held = ((read != null) ? read : ForumTopicBook.held(groupId)).get(topicId);
            return (held != null) ? held.titleText() : null;
        });
    }

    private static String lookUp(final java.util.concurrent.Callable<String> query)
    {
        if (TrifaToxService.orma == null)
        {
            return null;
        }
        Future<String> lookup = null;
        try
        {
            lookup = LOCAL_NAME.submit(query);
            return lookup.get(LOCAL_NAME_WAIT_MS, TimeUnit.MILLISECONDS);
        }
        catch (Exception e)
        {
            if (lookup != null)
            {
                lookup.cancel(true);
            }
            return null;
        }
    }

    /**
     * {@code held}: the marks the place's notification holds; this preview's join them on the one posted now. KHANDAQ
     * (GRP-16, rule 68): posted under the key of the place, {@code placeKey}, which a tap opens, titled with the place
     * after the group's name where the title is the group's; the sound and the channel are the chat's, {@code chatKey}.
     */
    private static void post(final Context context, final NotificationManager nm, final SharedPreferences settings,
                             final String chatKey, final PushPreviewText.Shown shown,
                             final PushPreviewSeen.Event event, final ArrayList<String> held, final String placeKey,
                             @Nullable final String placeTitle)
    {
        // The defaults the running app ends up with (MainActivity.onResume). KHANDAQ (sounds v2, 30.11): the vibration
        // setting with the ringer mode of this moment (docs/SOUNDS.md, rule 12), as MainApplication loaded it.
        final boolean sound = settings.getBoolean("notifications_new_message_sound", true);
        final boolean vibrate = KhandaqVibration.vibratesNow(context);

        // KHANDAQ (sounds v2, 30.11): the chat's own sound, as the app last copied it (docs/SOUNDS.md, rule 10).
        final String chatSound = PushPreviewStore.chatSound(context, chatKey);
        final NotificationCompat.Builder b = NotificationGroup.builder(
                context, nm, HelperMsgNotification.message_channel_id(context, nm, sound, vibrate, chatKey, shown.title,
                                                                      chatSound));
        b.setContentIntent(HelperMsgNotification.open_chat_pending_intent(context, placeKey));
        // KHANDAQ (redesign v2, C12): the app's mark in the accent, as the notification the app shows itself.
        b.setSmallIcon(R.drawable.ic_stat_khandaq);
        b.setColor(AirUi.color(context, R.color.kq_accent));
        b.setPriority(NotificationCompat.PRIORITY_HIGH);
        b.setCategory(NotificationCompat.CATEGORY_MESSAGE);
        b.setLights(Color.parseColor("#ffce00"), 500, 500);
        if (ChatSound.VIBRATE.equals(chatSound) || (vibrate && !ChatSound.NONE.equals(chatSound)))
        {
            b.setVibrate(new long[]{100, 300});
        }
        // KHANDAQ (sounds, 29.11): as on the Tox path, a call, the burst limit and a reaction keep it without its sound
        // (docs/SOUNDS.md, rules 1, 4 and 6).
        if (sound && (KhandaqSounds.messageArrived(0L, event.reaction, false, true, chatSound)
                      != SoundPolicy.Sound.NOTIFICATION))
        {
            b.setSilent(true);
        }
        b.setContentTitle(shown.namesGroup ? ForumTopicNotify.titled(shown.title, placeTitle) : shown.title);
        final String body = shown.messageText ? HelperMsgNotification.trim_message_preview(context, shown.body)
                                              : shown.body;
        b.setContentText(body);
        b.setStyle(new NotificationCompat.BigTextStyle().bigText(body));
        b.setAutoCancel(true);

        // The marks of the previews this chat's notification already shows stay on it, with this one's.
        final ArrayList<String> marks = new ArrayList<>(held);
        marks.removeAll(event.marks);
        marks.addAll(event.marks);
        HelperMsgNotification.put_push_preview_marks(b, marks);

        final Notification notification = b.build();
        HelperMsgNotification.post_msg_notification(context, nm, placeKey, notification);
    }

    /** The words of push previews and reaction notifications, from the app's resources. */
    static PushPreviewText.Labels labels(final Context context)
    {
        return new PushPreviewText.Labels()
        {
            @Override
            public String appTitle()
            {
                return context.getString(R.string.notification_app_title);
            }

            @Override
            public String album(final int count, final int videos)
            {
                return MediaAlbum.alertText(count, videos, null, MediaAlbumUi.words(context));
            }

            @Override
            public String forwardedFrom(final String name)
            {
                return name.isEmpty() ? context.getString(R.string.chat_forwarded_noname)
                                      : context.getString(R.string.chat_forwarded_from_format, name);
            }

            @Override
            public String newMessage()
            {
                return context.getString(R.string.push_preview_new_message);
            }

            @Override
            public String newReaction()
            {
                return context.getString(R.string.push_preview_new_reaction);
            }

            @Override
            public String newFile()
            {
                return context.getString(R.string.air_notify_new_file);
            }

            @Override
            public String incomingCall()
            {
                return context.getString(R.string.air_call_incoming);
            }

            @Override
            public String missedCall()
            {
                return context.getString(R.string.air_call_missed);
            }

            @Override
            public String voice()
            {
                return context.getString(R.string.notification_media_voice);
            }

            @Override
            public String video()
            {
                return context.getString(R.string.notification_media_video);
            }

            @Override
            public String photo()
            {
                return context.getString(R.string.notification_media_photo);
            }

            @Override
            public String file()
            {
                return context.getString(R.string.notification_media_file);
            }

            @Override
            public String fileNamed(final String name)
            {
                return context.getString(R.string.push_preview_file_named, NameRules.isolate(name));
            }

            @Override
            public String reactionToText(final String emoji, final String text)
            {
                return context.getString(R.string.push_preview_reaction_text, emoji, text);
            }

            @Override
            public String reactionToVoice(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_voice, emoji);
            }

            @Override
            public String reactionToVideo(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_video, emoji);
            }

            @Override
            public String reactionToPhoto(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_photo, emoji);
            }

            @Override
            public String reactionToFile(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_file, emoji);
            }

            @Override
            public String reactionToMessage(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_message, emoji);
            }

            @Override
            public String location()
            {
                return context.getString(R.string.notification_media_location);
            }

            @Override
            public String reactionToLocation(final String emoji)
            {
                return context.getString(R.string.push_preview_reaction_location, emoji);
            }
        };
    }
}
