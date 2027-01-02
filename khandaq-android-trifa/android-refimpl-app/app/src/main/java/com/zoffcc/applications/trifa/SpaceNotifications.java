package com.zoffcc.applications.trifa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.StatusBarNotification;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.khandaq.messenger.R;

/**
 * KHANDAQ (task 18, A10; docs/DESIGN-spaces.md 9.2, 9.3, 10): the notifications of the second space.
 * <p>
 * While the second space runs, what it posts goes on one of two channels of neutral names that exist in every process
 * with the switch on, whatever space runs and whether a second space exists (their presence says nothing): never a
 * chat's channel, no badge on the app icon (9.3), private on the device's lock screen at every level with the public
 * version "Khandaq", "New message" (9.2). Each is posted under a tag of its own, so the space takes them all away when
 * it closes, and a start of the main space takes away any a process cut short left. KHANDAQ (SEC-05, A4): the
 * notifications of a call under way and of a group's audio, the services' own, keep their channels and are private
 * there too, with words of their own (underWay).
 * <p>
 * Push (R2; docs/WAKE.md 2.1): the second space registers by route ids only, while neither its level nor the main
 * space's is Off (PushRoutes.secondRegisters). A wake that comes while it runs is placed by P9 (WakePlacing): a
 * preview its M opens shows by its level (PushPreviewReceiver), and any other wake by the levels of both spaces
 * (wakeWithoutPreview): the main space's as the main space's generic notification, without the message's text
 * (mainWake: the main space's profile is not open in this process, and the running toxcore, the second space's, is
 * not woken), the second space's as a wake without a preview goes, on its neutral channel (WakePush.secondWake), or
 * nothing.
 */
public final class SpaceNotifications
{
    /** The tags of the second space's notifications start with this. */
    static final String TAG_PREFIX = "kq_space:";
    static final String CHANNEL = "khandaq_unbadged_v1";
    static final String CHANNEL_SILENT = "khandaq_unbadged_silent_v1";
    /** Set while a notification of the main space is posted from the second space's process (mainWake). */
    private static final ThreadLocal<Boolean> MAIN = new ThreadLocal<>();

    private SpaceNotifications()
    {
    }

    /** Whether this process runs the second space (for the code outside this package: FCM, calls). */
    public static boolean secondSpaceRuns()
    {
        return Spaces.secondLive();
    }

    /** Whether what is posted now is the second space's. */
    static boolean applies()
    {
        return Spaces.secondLive() && MAIN.get() == null;
    }

    /** The words this uses, from the app's strings; the JVM tests give their own. */
    interface Words
    {
        @NonNull
        String of(int resource);
    }

    /** The app's strings. */
    @NonNull
    static Words wordsOf(@NonNull final Context context)
    {
        return context::getString;
    }

    /** The two channels, made in every process while the switch is on (MainApplication). */
    static void ensureChannels(@NonNull final Context context)
    {
        ensureChannels(context, wordsOf(context));
    }

    static void ensureChannels(@NonNull final Context context, @NonNull final Words words)
    {
        if (!Spaces.spacesOn)
        {
            return;
        }
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null)
        {
            return;
        }
        final NotificationChannel sound = new NotificationChannel(
                CHANNEL, words.of(R.string.air_channel_unbadged), NotificationManager.IMPORTANCE_HIGH);
        sound.setShowBadge(false);
        sound.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        final NotificationChannel silent = new NotificationChannel(
                CHANNEL_SILENT, words.of(R.string.air_channel_unbadged_silent),
                NotificationManager.IMPORTANCE_LOW);
        silent.setShowBadge(false);
        silent.setSound(null, null);
        silent.enableVibration(false);
        silent.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        nm.createNotificationChannel(sound);
        nm.createNotificationChannel(silent);
    }

    /** The channel of a message of the second space, never a chat's: with its sound, or silent. */
    @NonNull
    static String channel(@NonNull final Context context, final boolean sound)
    {
        return channel(context, wordsOf(context), sound);
    }

    @NonNull
    static String channel(@NonNull final Context context, @NonNull final Words words, final boolean sound)
    {
        ensureChannels(context, words);
        return sound ? CHANNEL : CHANNEL_SILENT;
    }

    /** The tag to post or take away under: in the second space its own (a tag that is one already stays as it is). */
    @Nullable
    public static String tag(@Nullable final String tag)
    {
        if (!applies() || (tag != null && tag.startsWith(TAG_PREFIX)))
        {
            return tag;
        }
        return TAG_PREFIX + (tag != null ? tag : "");
    }

    /**
     * A notification as the space this process runs may post it: in the main space as it is; in the second space
     * private on the lock screen with the public version, on a channel of its own unless keepChannel (a call keeps the
     * call's), no badge count, out of the main space's group.
     */
    @NonNull
    public static Notification forSpace(@NonNull final Context context, @NonNull final Notification n,
                                        final boolean keepChannel)
    {
        return forSpace(context, wordsOf(context), n, keepChannel);
    }

    @NonNull
    static Notification forSpace(@NonNull final Context context, @NonNull final Words words,
                                 @NonNull final Notification n, final boolean keepChannel)
    {
        if (!applies())
        {
            return n;
        }
        final Notification.Builder b = Notification.Builder.recoverBuilder(context, n);
        String channel = n.getChannelId();
        if (!keepChannel)
        {
            channel = channel(context, words, !silent(context, channel));
            b.setChannelId(channel);
        }
        b.setVisibility(Notification.VISIBILITY_PRIVATE);
        b.setPublicVersion(publicVersion(context, words, channel));
        b.setNumber(0);
        b.setGroup(null);
        return b.build();
    }

    /**
     * KHANDAQ (SEC-05, A4; docs/DESIGN-spaces.md 9.2): the notification of something under way, a call or a group's
     * audio, as the space this process runs may show it, set on the builder {@code b} each of its notifications comes
     * from, so that each one built from it goes so (the updates, the microphone, the photo put in later): in the main
     * space as it is; in the second space private on the device's lock screen with the public version "Khandaq" and
     * {@code text}, its own neutral words. Its channel stays the service's: a new one for the notification of a
     * foreground service would change its importance and take away the person's settings of it, and the names of
     * these channels say nothing of a chat.
     */
    static void underWay(@NonNull final Context context, @NonNull final NotificationCompat.Builder b, final int text)
    {
        underWay(context, wordsOf(context), b, text);
    }

    static void underWay(@NonNull final Context context, @NonNull final Words words,
                         @NonNull final NotificationCompat.Builder b, final int text)
    {
        if (!applies())
        {
            return;
        }
        b.setVisibility(NotificationCompat.VISIBILITY_PRIVATE);
        b.setPublicVersion(publicVersion(context, words, null, text));
    }

    /** "Khandaq", "New message": what the device's lock screen shows of it (9.2). */
    @NonNull
    static Notification publicVersion(@NonNull final Context context, @NonNull final Words words,
                                      @Nullable final String channel)
    {
        return publicVersion(context, words, channel, R.string.air_band_new_message);
    }

    /** "Khandaq" and {@code text}: the words of its own a notification shows on the device's lock screen (A4). */
    @NonNull
    static Notification publicVersion(@NonNull final Context context, @NonNull final Words words,
                                      @Nullable final String channel, final int text)
    {
        return new Notification.Builder(context, channel != null ? channel : CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle(words.of(R.string.notification_app_title))
                .setContentText(words.of(text))
                .build();
    }

    /** A channel that makes no sound: the silent one of the person's choices. */
    private static boolean silent(@NonNull final Context context, @Nullable final String channel)
    {
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        final NotificationChannel c = nm != null && channel != null ? nm.getNotificationChannel(channel) : null;
        return c != null && (c.getImportance() < NotificationManager.IMPORTANCE_DEFAULT || c.getSound() == null);
    }

    /** Every notification of the second space taken away (it closes, it is erased, a start of the main space). */
    static void removeAll(@NonNull final Context context)
    {
        try
        {
            final NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null)
            {
                return;
            }
            for (final StatusBarNotification shown : nm.getActiveNotifications())
            {
                final String tag = shown.getTag();
                if (tag != null && tag.startsWith(TAG_PREFIX))
                {
                    nm.cancel(tag, shown.getId());
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): every notification of the main space taken away, those of the second space
     * left (their tags start with TAG_PREFIX): the profile whose chats, messages and requests they show is deleted
     * (Delete profile, Erase everything) or set aside, and the names and words in them go with it.
     */
    static void removeMainSpace(@NonNull final Context context)
    {
        try
        {
            final NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (nm == null)
            {
                return;
            }
            for (final StatusBarNotification shown : nm.getActiveNotifications())
            {
                final String tag = shown.getTag();
                if (tag == null || !tag.startsWith(TAG_PREFIX))
                {
                    nm.cancel(tag, shown.getId());
                }
            }
        }
        catch (Exception ignored)
        {
        }
    }

    /**
     * KHANDAQ (SEC-05, R2 A6; docs/WAKE.md 2.1 P9): a wake the second space's M did not open, while the second space
     * runs, by the levels of both spaces (WakePlacing): the main space's generic notification (mainWake), the second
     * space's as a wake without a preview goes (WakePush.secondWake), or nothing.
     */
    public static void wakeWithoutPreview(@NonNull final Context service, final boolean dataOnly)
    {
        final SharedPreferences main = Spaces.devicePreferences(service);
        final int mainLevel = main.getBoolean(NotificationPreference.KEY_NOTIFY, true)
                              ? NotificationPreference.level(main) : NotifyLevel.OFF;
        final int secondLevel = MainActivity.PREF__notification ? MainActivity.PREF__notification_level
                                                                : NotifyLevel.OFF;
        switch (WakePlacing.place(mainLevel, secondLevel, null))
        {
            case GENERIC_MAIN:
                mainWake(service);
                break;
            case GENERIC_SECOND:
                WakePush.secondWake(service, dataOnly);
                break;
            default:
                break;
        }
    }

    /**
     * A wake of the main space while the second space runs (10, F2): by the main space's own switch and level, the
     * waiting notification without its text, as the main space's (not taken away when the second space closes); off
     * shows nothing. The running toxcore, the second space's, is not woken.
     */
    public static void mainWake(@NonNull final Context service)
    {
        final SharedPreferences main = Spaces.devicePreferences(service);
        if (!main.getBoolean(NotificationPreference.KEY_NOTIFY, true)
            || NotificationPreference.level(main) == NotifyLevel.OFF)
        {
            return;
        }
        MAIN.set(Boolean.TRUE);
        try
        {
            WakePush.notifyWaiting(service);
        }
        finally
        {
            MAIN.remove();
        }
    }
}
