package com.zoffcc.applications.trifa;

import java.util.Collection;
import java.util.Locale;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (parity GRP-08 and GRP-09, docs/DESIGN-group-mentions-hidden.md): what an event that comes to a group comes
 * to on this phone, with Settings > Notifications > Groups > Only when someone mentions you and the members hidden
 * here. A port of tools/groups/build_attention_vectors.py, whose vectors GroupAttentionVectorsTest runs: the receive
 * paths of HelperGroup, the reactions and the push previews ask its parts.
 */
final class GroupAttention
{
    /** The switch, in the app's preferences (one set per space), off by default. */
    static final String PREF_MENTIONS_ONLY = "khandaq_group_mentions_only";

    /**
     * The switch as it stands, for the Tox thread; NotificationPreference.load keeps it, as it keeps the other switches
     * of Settings > Notifications.
     */
    static volatile boolean mentionsOnly = false;

    /** What came: a message to the group (a text, a file), a message private to us, a reaction to ours. */
    enum Kind
    {
        TEXT,
        FILE,
        PRIVATE,
        REACTION_TO_OURS
    }

    /** The mute that holds the chat or its author now (docs/SOUNDS.md, rule 11). */
    enum Mute
    {
        NO,
        TIME,
        FOREVER,
        MEMBER
    }

    /** How a message makes itself heard: a notification (with its sound), message_in in the chat on screen, nothing. */
    enum Alert
    {
        NOTIFICATION,
        MESSAGE_IN,
        NONE
    }

    /** What one event comes to: the fields of the reference's "arrival". */
    static final class Arrival
    {
        boolean stored;
        boolean shown;
        boolean unread;
        boolean mentionMark;
        Alert alert;
        boolean badge;
        /** For a file: whether it comes by itself under the download rule; null for anything else. */
        Boolean byItself;
    }

    private GroupAttention()
    {
    }

    /**
     * Whether the switch keeps this event quiet: a text or a file to the group that does not mention us, with the switch
     * on. A message private to us and a reaction to ours get through (section 2, rules 3 and 4).
     */
    static boolean switchQuiets(final boolean switchOn, final Kind kind, final boolean mentionsUs)
    {
        if (!switchOn)
        {
            return false;
        }
        if (kind == Kind.FILE)
        {
            return true;
        }
        return (kind == Kind.TEXT) && !mentionsUs;
    }

    /** {@link #switchQuiets} with the switch as it stands. */
    static boolean switchQuietsNow(final Kind kind, final boolean mentionsUs)
    {
        return switchQuiets(mentionsOnly, kind, mentionsUs);
    }

    /** The reference's "arrival": what one event that comes to a group comes to. */
    static Arrival arrival(final Kind kind, final boolean mentionsUsAsSaid, final boolean switchOn,
                           final boolean notifications, final Mute muted, final boolean community,
                           final boolean hidden, final boolean onScreen)
    {
        final boolean mentionsUs = mentionsUsAsSaid && (kind == Kind.TEXT);
        final Arrival out = new Arrival();
        out.stored = true;
        if (kind == Kind.FILE)
        {
            // Section 3.3 rule 5: a hidden member's file waits for a tap, as every file of Khandaq Community does.
            out.byItself = !hidden && !community;
        }
        if (hidden)
        {
            // Section 3.3 rules 1 to 3: kept, not shown, counting nothing, notifying nobody.
            out.alert = Alert.NONE;
            return out;
        }
        // docs/SOUNDS.md rule 11: a mention breaks a mute (of the group or of the member), but in Khandaq Community.
        final boolean mutedNow = (muted != Mute.NO) && !(mentionsUs && !community);
        if (kind == Kind.REACTION_TO_OURS)
        {
            out.shown = true;
            final boolean quiet = mutedNow || onScreen;
            out.alert = (notifications && !quiet) ? Alert.NOTIFICATION : Alert.NONE;
            out.badge = !quiet;
            return out;
        }
        out.shown = true;
        if (onScreen)
        {
            // Section 2 rule 5: read where it lands, message_in as before unless the chat is muted.
            out.alert = mutedNow ? Alert.NONE : Alert.MESSAGE_IN;
            return out;
        }
        out.unread = true;
        out.mentionMark = mentionsUs;
        final boolean switchedOff = switchQuiets(switchOn, kind, mentionsUs);
        out.alert = (notifications && !mutedNow && !switchedOff) ? Alert.NOTIFICATION : Alert.NONE;
        // Section 2 rule 8: the badge counts what would notify, whether notifications are on or not.
        out.badge = !mutedNow && !switchedOff;
        return out;
    }

    /**
     * Section 4 rule 2: whether a push preview of a group alerts on this phone. Kinds as PushPreviewPayload names them;
     * {@code m} the preview's field, null when absent. A reaction alerts; any other kind, with the switch on, only with
     * "m": 1. A muted chat is held back before this is asked.
     */
    static boolean previewAlerts(@Nullable final String kind, @Nullable final Integer m, final boolean switchOn)
    {
        if (PushPreviewPayload.KIND_REACTION.equals(kind))
        {
            return true;
        }
        return !switchOn || ((m != null) && (m == 1));
    }

    /**
     * Section 4 rule 1: whether the sender of a group text puts "m": 1 in the preview for the woken member: the text's
     * mention block lists that member's key. {@code text} false for a file, a voice or video message or a photo.
     */
    static boolean senderMentions(final boolean text, @Nullable final Collection<String> blockKeys,
                                  @Nullable final String memberKey)
    {
        if (!text || (blockKeys == null) || (memberKey == null))
        {
            return false;
        }
        final String member = memberKey.trim().toUpperCase(Locale.ROOT);
        for (final String key : blockKeys)
        {
            if ((key != null) && key.trim().toUpperCase(Locale.ROOT).equals(member))
            {
                return true;
            }
        }
        return false;
    }
}
