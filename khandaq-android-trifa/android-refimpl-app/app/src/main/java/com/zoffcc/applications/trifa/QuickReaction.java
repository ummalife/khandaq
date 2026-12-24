package com.zoffcc.applications.trifa;

import android.content.SharedPreferences;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.Message;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;

/**
 * KHANDAQ (MSG-45, task 52; docs/QUICK-REACTION.md): the double-tap reaction. Settings > Chats > Double-tap reaction
 * names the reaction a double tap on a message puts, a thumbs up at first, or Off; a second double tap takes it back, as
 * a pick of it in the bar of the menu does. Here are its rules: what a double tap puts (section 4.2), what the setting
 * offers (4.3), which lines take it (2.2) and what the parts of a message do with a double tap and a tap (2.3); the
 * gesture is AirQuickReaction's. A setting of this device, kept in the preferences of the space that is open, never in
 * a backup (section 4.4). The vectors are tools/quick-reaction/quick_reaction_vectors.json (QuickReactionVectorsTest).
 */
final class QuickReaction
{
    /** Where the setting is kept, in the default preferences of the space. */
    static final String PREF = "double_tap_reaction";
    /** The reaction of a profile that never chose one: a thumbs up. */
    static final String DEFAULT = "\uD83D\uDC4D";
    /** What the setting keeps for Off. */
    static final String OFF = "off";
    /** Among the choices: the button at the end of the quick reactions that opens the full list. */
    static final String EVERY = "every";

    private QuickReaction()
    {
    }

    // ---- what a double tap puts (section 4.2) ----

    /**
     * The reaction a double tap puts, or null for Off: what the setting keeps ({@code kept}, null when it keeps
     * nothing) when that is one emoji the rules offer now ({@code hideLiving}, Hide emoji of living beings) of at most
     * 16 bytes in UTF-8, the most a reaction packet carries; a thumbs up for anything else. What is kept is never
     * rewritten here: an emoji the setting hides now comes back when it is turned off.
     */
    @Nullable
    static String value(@Nullable final String kept, final boolean hideLiving)
    {
        if (OFF.equals(kept))
        {
            return null;
        }
        return (kept != null) && isOne(kept, hideLiving) ? kept : DEFAULT;
    }

    /** One emoji, a whole unit of the rules (docs/DESIGN-emoji.md 2.3), that they offer and a packet carries. */
    static boolean isOne(final String emoji, final boolean hideLiving)
    {
        if (!carried(emoji))
        {
            return false;
        }
        final int[] points = emoji.codePoints().toArray();
        final List<int[]> units = KhandaqEmojiRules.units(points);
        return (units.size() == 1) && (units.get(0)[0] == 0) && (units.get(0)[1] == points.length)
               && KhandaqEmojiRules.offered(emoji, hideLiving);
    }

    /**
     * Whether a reaction packet carries {@code emoji}: some text of at most 16 bytes in UTF-8
     * (HelperMessageReaction.MAX_EMOJI_BYTES). The full list of reactions offers no other (D13).
     */
    static boolean carried(@Nullable final String emoji)
    {
        return (emoji != null) && !emoji.isEmpty()
               && (emoji.getBytes(StandardCharsets.UTF_8).length <= HelperMessageReaction.MAX_EMOJI_BYTES);
    }

    /** What the setting keeps, null when it keeps nothing. */
    @Nullable
    static String kept(@Nullable final SharedPreferences prefs)
    {
        return (prefs == null) ? null : prefs.getString(PREF, null);
    }

    /** What a double tap puts now, with Hide emoji of living beings as it is now; null for Off. */
    @Nullable
    static String now(@Nullable final SharedPreferences prefs)
    {
        return value(kept(prefs), KhandaqEmojiShown.hidesLivingBeings());
    }

    /** Keeps a pick of the setting: an emoji, or {@link #OFF}. */
    static void keep(final SharedPreferences prefs, final String picked)
    {
        prefs.edit().putString(PREF, picked).apply();
    }

    // ---- what the setting offers (section 4.3) ----

    /**
     * The choices of the setting, in their order: the quick reactions the rules offer now, then {@link #EVERY}, the
     * button of the full list, then {@link #OFF}.
     */
    static List<String> choices(final boolean hideLiving)
    {
        final List<String> out = new ArrayList<>(KhandaqEmojiRules.quickReactions(hideLiving));
        out.add(EVERY);
        out.add(OFF);
        return out;
    }

    // ---- what a double tap does (section 2.1) and when it is felt (section 3) ----

    /**
     * Whether a pick of {@code emoji} changes ours on a message that holds {@code reactions}: it goes on, takes the
     * place of another, or is taken back. A 13th emoji on a message that holds 12 puts nothing, and with ours not
     * there changes nothing: no tick, no motion then.
     */
    static boolean changes(@Nullable final String reactions, final String emoji)
    {
        final String before = HelperMessageReaction.actorEmoji(reactions, HelperMessageReaction.OWN_MARKER);
        final String after = HelperMessageReaction.actorEmoji(HelperMessageReaction.toggledOwn(reactions, emoji),
                                                              HelperMessageReaction.OWN_MARKER);
        return (before == null) ? (after != null) : !before.equals(after);
    }

    // ---- which lines take it (section 2.2) ----

    /**
     * Whether a double tap may react on a line of a chat with a person or of Saved Messages ({@code saved}), the same
     * lines over which the menu offers the bar (HelperMessageReaction.canReactToCurrentSelection): every note of Saved
     * Messages; else a text or a file with its id (the msgV3 hash, the file's id), ours or theirs. A call line, the
     * line of the auto-delete timer and any line while messages are being chosen ({@code choosing}) take none.
     */
    static boolean takes(@Nullable final Message m, final boolean saved, final boolean choosing)
    {
        if ((m == null) || choosing || HelperMessageEdit.isLocalCallLogRow(m) || AutoDeleteFriend.isLine(m))
        {
            return false;
        }
        return saved || HelperMessageReaction.friendRowAddressable(m);
    }

    /**
     * Whether a double tap may react on a line of a group: a text or a file with its id, ours or a member's, not a
     * private message nor a service line (whose author is nobody), while we may react there ({@code mayReact}: a
     * member, neither an observer nor out of the group); none while messages are being chosen.
     */
    static boolean takes(@Nullable final GroupMessage gm, final boolean mayReact, final boolean choosing)
    {
        return (gm != null) && !choosing && mayReact && HelperMessageReaction.groupRowAddressable(gm);
    }

    /** {@link #takes(Message, boolean, boolean)} with Saved Messages as the row says. */
    static boolean takes(@Nullable final Message m, final boolean choosing)
    {
        return (m != null) && takes(m, FavoritesChatHelper.isFavoritesChat(m.tox_friendpubkey), choosing);
    }

    /** {@link #takes(GroupMessage, boolean, boolean)} with our right in the group now (HelperGroup.group_may_react). */
    static boolean takes(@Nullable final GroupMessage gm, final boolean choosing)
    {
        return (gm != null) && takes(gm, HelperGroup.group_may_react(gm.group_identifier), choosing);
    }

    // ---- the parts of a message (section 2.3) ----

    /** A part of a message under the finger, by the word the vectors name it with. */
    enum Part
    {
        /** The words. */
        WORDS("words", true, false),
        /** The time and the marks, and the bubble around the words. */
        META("meta", true, false),
        /** A large emoji. */
        LARGE_EMOJI("largeEmoji", true, false),
        /** A link in the words. */
        LINK("link", false, false),
        /** A mention in the words. */
        MENTION("mention", false, false),
        /** The name of the author over a member's message. */
        NAME("name", false, false),
        /** The quote of a reply. */
        QUOTE("quote", false, false),
        /** The mark "edited", which shows what the message said before. */
        EDITED("edited", false, false),
        /** Read more under the start of a long text. */
        READ_MORE("readMore", false, false),
        /** A reaction's chip. */
        CHIP("chip", false, false),
        /** A button of a file or of a voice note, the wave of a voice note, any control of its own. */
        BUTTON("button", false, false),
        /** A photo or a video, an item of an album. */
        PICTURE("picture", true, true),
        /** A video message. */
        CIRCLE("circle", true, true),
        /** The map of a location. */
        LOCATION("location", true, true),
        /** The row of a file. */
        FILE_ROW("fileRow", true, true);

        /** The word of the vectors. */
        final String word;
        /** A double tap there reacts. */
        final boolean reacts;
        /** A tap there opens what it shows, after the window of a double tap. */
        final boolean waits;

        Part(final String word, final boolean reacts, final boolean waits)
        {
            this.word = word;
            this.reacts = reacts;
            this.waits = waits;
        }
    }

    /** Whether a double tap on {@code part} reacts: on an {@code active} line (it takes one, nothing chosen, not Off). */
    static boolean reacts(@Nullable final Part part, final boolean active)
    {
        return active && (part != null) && part.reacts;
    }

    /** Whether a tap on {@code part} waits for the window of a double tap before it acts: on an active line only. */
    static boolean waits(@Nullable final Part part, final boolean active)
    {
        return active && (part != null) && part.waits;
    }
}
