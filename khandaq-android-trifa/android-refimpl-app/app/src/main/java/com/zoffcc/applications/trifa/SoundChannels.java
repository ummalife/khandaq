package com.zoffcc.applications.trifa;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.preference.PreferenceManager;

import org.khandaq.messenger.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * KHANDAQ (sounds v2, 30.11): the notification channels that ring with a sound set (docs/SOUNDS.md, rule 13). A
 * channel's sound and vibration are fixed when it is made, so each set and vibration has a channel of its own,
 * khandaq_msg_set_vibrate_n and khandaq_msg_set_still_n, made when first needed; the friend requests follow the same
 * way (khandaq_requests_set_variant_n). n is a serial number from KEY_SERIAL, raised for every channel made here and
 * never used again: Android keeps the settings of a deleted channel and gives them back to a channel made again with
 * its id.
 *
 * <p>The Drops channels of version 1 (khandaq_msg_sound_vibrate_v3, khandaq_msg_sound_v3, khandaq_requests_v2) keep
 * their ids until the first change, so an update alone remakes no channel. A change makes the new channel from the
 * one it replaces, with its importance, lock-screen visibility and badge, and deletes the old one.
 */
final class SoundChannels
{
    private static final String TAG = "trifa.SoundChannels";

    /** The serial number of the last channel made here. */
    static final String KEY_SERIAL = "khandaq_channel_serial";

    /** The sound the old in-app picker kept (NotificationRingtoneSettingsActivity); it counts as one of the phone's. */
    static final String KEY_LEGACY_PICK = "notifications_new_message_ringtone";

    /** The kinds of channels that follow the set chosen on this device. */
    enum Kind
    {
        MESSAGES("msg", HelperMsgNotification.CHANNEL_ID_MSG_SOUND_AND_VIBRATE, HelperMsgNotification.CHANNEL_ID_MSG_SOUND),
        // Version 1 had one request channel, which vibrates; it stands for both variants until the first change.
        REQUESTS("requests", HelperMsgNotification.CHANNEL_ID_REQUESTS, HelperMsgNotification.CHANNEL_ID_REQUESTS);

        /** The word of the ids, after "khandaq_". */
        final String word;
        final String firstVibrate;
        final String firstStill;

        Kind(final String word, final String firstVibrate, final String firstStill)
        {
            this.word = word;
            this.firstVibrate = firstVibrate;
            this.firstStill = firstStill;
        }

        /** The channel of version 1 that stands for a variant. */
        String first(final SoundPolicy.Variant variant)
        {
            return (variant == SoundPolicy.Variant.VIBRATE) ? firstVibrate : firstStill;
        }

        /** The variant a channel of version 1 is: the one that vibrates first. */
        SoundPolicy.Variant firstVariant(final String id)
        {
            return id.equals(firstVibrate) ? SoundPolicy.Variant.VIBRATE : SoundPolicy.Variant.STILL;
        }
    }

    private static final Pattern GLOBAL_ID = Pattern.compile("^khandaq_(msg|requests)_([a-z]+)_(vibrate|still)_([0-9]+)$");

    /** The lock around every look at the channels and every change of them: a check and a make are one step. */
    private static final Object LOCK = new Object();

    private SoundChannels()
    {
    }

    // ---- ids ----

    /** The id of a channel of a kind, set and variant with its serial number. */
    static String id(final Kind kind, final String set, final SoundPolicy.Variant variant, final long serial)
    {
        return "khandaq_" + kind.word + "_" + set + "_" + variant.id + "_" + serial;
    }

    /** A channel made here, read from its id. */
    static final class Made
    {
        final String id;
        final Kind kind;
        final String set;
        final SoundPolicy.Variant variant;
        final long serial;

        private Made(final String id, final Kind kind, final String set, final SoundPolicy.Variant variant,
                     final long serial)
        {
            this.id = id;
            this.kind = kind;
            this.set = set;
            this.variant = variant;
            this.serial = serial;
        }
    }

    /** What an id says, or null for an id of version 1 or any other channel. */
    @Nullable
    static Made parse(@Nullable final String id)
    {
        if (id == null)
        {
            return null;
        }
        final Matcher m = GLOBAL_ID.matcher(id);
        if (!m.matches())
        {
            return null;
        }
        try
        {
            final Kind kind = "msg".equals(m.group(1)) ? Kind.MESSAGES : Kind.REQUESTS;
            final SoundPolicy.Variant variant = "vibrate".equals(m.group(3)) ? SoundPolicy.Variant.VIBRATE
                                                                              : SoundPolicy.Variant.STILL;
            return new Made(id, kind, m.group(2), variant, Long.parseLong(m.group(4)));
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    /**
     * The next serial number: one above the last one kept and above every channel of ours that exists, kept before it
     * is used (commit), so that no id ever comes back, not even after a crash.
     */
    static long nextSerial(final Context context, final NotificationManager nm)
    {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        long last = 0L;
        try
        {
            last = prefs.getLong(KEY_SERIAL, 0L);
        }
        catch (ClassCastException e)
        {
            Log.i(TAG, "nextSerial: the kept serial is not a number");
        }
        for (final NotificationChannel channel : nm.getNotificationChannels())
        {
            final Made made = parse(channel.getId());
            if (made != null)
            {
                last = Math.max(last, made.serial);
            }
        }
        final long next = last + 1L;
        prefs.edit().putLong(KEY_SERIAL, next).commit();
        return next;
    }

    // ---- the sound of a set ----

    /** res/raw of the set's notification sound, by its name, which stays when resource ids move between builds. */
    static Uri setSoundUri(final Context context, final String set)
    {
        return Uri.parse(ContentResolver.SCHEME_ANDROID_RESOURCE + "://" + context.getPackageName() + "/raw/"
                         + SoundSet.rawName(set, SoundPolicy.Sound.NOTIFICATION));
    }

    /** Whether a sound is one of Khandaq's files, not one the person set in the phone's settings. */
    static boolean isKhandaqSound(final Context context, @Nullable final Uri sound)
    {
        return (sound != null) && ContentResolver.SCHEME_ANDROID_RESOURCE.equals(sound.getScheme())
               && context.getPackageName().equals(sound.getAuthority()) && (sound.getPath() != null)
               && sound.getPath().startsWith("/raw/khandaq_");
    }

    // ---- the channels that exist ----

    /** The channels of a kind made here, the newest first. */
    private static List<Made> made(final NotificationManager nm, final Kind kind)
    {
        final List<Made> found = new ArrayList<>();
        for (final NotificationChannel channel : nm.getNotificationChannels())
        {
            final Made made = parse(channel.getId());
            if ((made != null) && (made.kind == kind))
            {
                found.add(made);
            }
        }
        Collections.sort(found, (a, b) -> Long.compare(b.serial, a.serial));
        return found;
    }

    /** Whether a kind has left the channels of version 1: a channel of it was made here. */
    static boolean moved(final NotificationManager nm, final Kind kind)
    {
        synchronized (LOCK)
        {
            return !made(nm, kind).isEmpty();
        }
    }

    /** A channel a new one is made from: the channel, its set and its variant. */
    private static final class Source
    {
        final NotificationChannel channel;
        final String set;
        final SoundPolicy.Variant variant;

        Source(final NotificationChannel channel, final String set, final SoundPolicy.Variant variant)
        {
            this.channel = channel;
            this.set = set;
            this.variant = variant;
        }
    }

    /**
     * The channel of a kind that a new channel of this variant follows: one of the same variant first, made here or
     * of version 1, then one of the other variant. Null when the kind has none.
     */
    @Nullable
    private static Source source(final NotificationManager nm, final Kind kind, final List<Made> made,
                                 final SoundPolicy.Variant variant)
    {
        for (final boolean sameVariant : new boolean[]{true, false})
        {
            for (final Made m : made)
            {
                if ((m.variant == variant) == sameVariant)
                {
                    final NotificationChannel channel = nm.getNotificationChannel(m.id);
                    if (channel != null)
                    {
                        return new Source(channel, m.set, m.variant);
                    }
                }
            }
            final String first = sameVariant ? kind.first(variant)
                                             : kind.first((variant == SoundPolicy.Variant.VIBRATE)
                                                          ? SoundPolicy.Variant.STILL : SoundPolicy.Variant.VIBRATE);
            final NotificationChannel channel = nm.getNotificationChannel(first);
            if (channel != null)
            {
                return new Source(channel, SoundSet.DROPS, kind.firstVariant(first));
            }
        }
        return null;
    }

    /**
     * Makes a channel of a kind, set and variant under a new serial number. From {@code source} it takes the
     * importance, the lock-screen visibility and the badge; its vibration too when {@code carryVibration} (a set
     * change, rule 13), else the variant gives it.
     */
    private static String make(final Context context, final NotificationManager nm, final Kind kind, final String set,
                               final SoundPolicy.Variant variant, @Nullable final Uri sound,
                               @Nullable final Source source, final boolean carryVibration)
    {
        final String id = id(kind, set, variant, nextSerial(context, nm));
        final String name = name(context, kind, variant);
        final NotificationChannel channel = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(name);
        channel.setSound(sound, HelperMsgNotification.notification_sound_attributes());
        channel.enableVibration(variant == SoundPolicy.Variant.VIBRATE);
        if (source != null)
        {
            channel.setImportance(source.channel.getImportance());
            channel.setLockscreenVisibility(source.channel.getLockscreenVisibility());
            channel.setShowBadge(source.channel.canShowBadge());
            if (carryVibration)
            {
                final long[] pattern = source.channel.getVibrationPattern();
                if (pattern != null)
                {
                    channel.setVibrationPattern(pattern);
                }
                channel.enableVibration(source.channel.shouldVibrate());
            }
        }
        nm.createNotificationChannel(channel);
        Log.i(TAG, "made " + id);
        return id;
    }

    private static String name(final Context context, final Kind kind, final SoundPolicy.Variant variant)
    {
        if (kind == Kind.REQUESTS)
        {
            return context.getString(R.string.air_band_channel_requests);
        }
        return context.getString((variant == SoundPolicy.Variant.VIBRATE)
                                 ? R.string.notification_channel_message_sound_vibrate
                                 : R.string.notification_channel_message_sound);
    }

    // ---- the channel that posts ----

    /**
     * The id of the channel of a kind that rings with {@code set} in this variant, made when missing: the newest one
     * made here, or the channel of version 1 while Drops was never changed.
     */
    static String channel(final Context context, final NotificationManager nm, final Kind kind, final String set,
                          final SoundPolicy.Variant variant)
    {
        final String wanted = SoundSet.of(set);
        synchronized (LOCK)
        {
            final List<Made> made = made(nm, kind);
            for (final Made m : made)
            {
                if (m.set.equals(wanted) && (m.variant == variant))
                {
                    return m.id;
                }
            }
            if (made.isEmpty() && SoundSet.DROPS.equals(wanted))
            {
                final String first = kind.first(variant);
                if (nm.getNotificationChannel(first) == null)
                {
                    makeFirst(context, nm, kind);
                }
                return first;
            }
            // Made now from the channel it stands next to. A channel of the same set keeps its sound, which may be
            // one the person set in the phone's settings; another set's channel gives way to this set's sound.
            final Source source = source(nm, kind, made, variant);
            final Uri sound = ((source != null) && wanted.equals(source.set)) ? source.channel.getSound()
                                                                               : setSoundUri(context, wanted);
            return make(context, nm, kind, wanted, variant, sound, source,
                        (source != null) && (source.variant == variant));
        }
    }

    /** The channels of version 1 of a kind, as HelperMsgNotification makes them. */
    private static void makeFirst(final Context context, final NotificationManager nm, final Kind kind)
    {
        if (kind == Kind.MESSAGES)
        {
            HelperMsgNotification.ensure_notification_channels(context, nm);
        }
        else
        {
            HelperMsgNotification.ensure_request_channel(context, nm);
        }
    }

    /**
     * Another set was picked, or the set again over a sound set in the phone's settings: every kind gets channels of
     * the new set in the variants that post now, each made from the one it replaces, with its vibration (rule 13);
     * the channels before them go, those of version 1 too. The sound the old in-app picker kept goes as well: the
     * set is the newer choice.
     */
    static void setChanged(final Context context, final NotificationManager nm, final String set,
                           final Set<SoundPolicy.Variant> variants)
    {
        final String wanted = SoundSet.of(set);
        synchronized (LOCK)
        {
            for (final Kind kind : Kind.values())
            {
                final List<Made> before = made(nm, kind);
                final Set<String> keep = new HashSet<>();
                for (final SoundPolicy.Variant variant : variants)
                {
                    final Source source = source(nm, kind, before, variant);
                    keep.add(make(context, nm, kind, wanted, variant, setSoundUri(context, wanted), source,
                                  (source != null) && (source.variant == variant)));
                }
                deleteAllBut(nm, kind, keep);
            }
            PreferenceManager.getDefaultSharedPreferences(context).edit().remove(KEY_LEGACY_PICK).commit();
        }
    }

    /** Deletes every channel of a kind, those of version 1 included, but {@code keep}. */
    private static void deleteAllBut(final NotificationManager nm, final Kind kind, final Set<String> keep)
    {
        final Set<String> ids = new HashSet<>();
        for (final Made m : made(nm, kind))
        {
            ids.add(m.id);
        }
        ids.add(kind.firstVibrate);
        ids.add(kind.firstStill);
        for (final String id : ids)
        {
            if (!keep.contains(id) && (nm.getNotificationChannel(id) != null))
            {
                nm.deleteNotificationChannel(id);
                Log.i(TAG, "deleted " + id);
            }
        }
    }

    // ---- a sound set in the phone's settings ----

    /** A sound the person set in the phone's settings (null: none) for the channel of messages that posts now. */
    static final class PhoneSound
    {
        @Nullable
        final Uri sound;

        PhoneSound(@Nullable final Uri sound)
        {
            this.sound = sound;
        }
    }

    /**
     * The sound of the message channel that posts now when it is not a Khandaq file: one the person set in the phone's
     * settings; else the one the old in-app picker kept, which played in the app (Silent included). Null when the
     * channel rings with its set.
     */
    @Nullable
    static PhoneSound phoneSound(final Context context, final NotificationManager nm, final String set,
                                 final SoundPolicy.Variant variant)
    {
        final String wanted = SoundSet.of(set);
        NotificationChannel channel = null;
        synchronized (LOCK)
        {
            final List<Made> made = made(nm, Kind.MESSAGES);
            for (final Made m : made)
            {
                if (m.set.equals(wanted) && (m.variant == variant))
                {
                    channel = nm.getNotificationChannel(m.id);
                    break;
                }
            }
            if ((channel == null) && made.isEmpty())
            {
                channel = nm.getNotificationChannel(Kind.MESSAGES.first(variant));
            }
        }
        if ((channel != null) && !isKhandaqSound(context, channel.getSound()))
        {
            return new PhoneSound(channel.getSound());
        }
        try
        {
            final String picked = PreferenceManager.getDefaultSharedPreferences(context).getString(KEY_LEGACY_PICK,
                                                                                                  null);
            if (picked != null)
            {
                final Uri sound = picked.isEmpty() ? null : Uri.parse(picked);
                return isKhandaqSound(context, sound) ? null : new PhoneSound(sound);
            }
        }
        catch (ClassCastException e)
        {
            Log.i(TAG, "phoneSound: the old pick is not a string");
        }
        return null;
    }
}
