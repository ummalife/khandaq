package com.zoffcc.applications.trifa;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zoffcc.applications.sorm.GroupMessage;

import org.khandaq.messenger.R;

import java.util.Locale;

/**
 * KHANDAQ (owner, D3 of 22.12.2026; GRP-29, DESIGN-ngc-signed-history-sync.md section 13): what stands over the bubble
 * of a group's row that names nobody, and what TalkBack says for it. Such a row came through the history and nothing
 * proved its author (TRIFA_SYNC_TYPE_NGC_PEERS_UNATTRIBUTED). Its line names the author it claims with a question mark
 * and the member that relayed it, "Amina? (via Yusuf)"; "Author not confirmed (via Yusuf)" when this device knows no
 * name for the key it claims; "Author not confirmed" alone for a row kept without the member that relayed it. Only its
 * bubble says so: the list of chats, a notification, the head of a reply and a forward still name nobody.
 *
 * <p>{@link #of} is the rule, held to tools/relayed-rows/relayed_row_vectors.json; {@link #ofRow} applies it to a row
 * of this device with the names it has.
 */
final class GroupRelayedRowLine
{
    /** What the line is: the author's, to which none of this applies, or one of the three lines of rule 2. */
    enum Shows
    {
        AUTHOR, CLAIMED_VIA, NOT_CONFIRMED_VIA, NOT_CONFIRMED
    }

    /** What this device knows of a member by their key: the alias it gave them and the name they gave themselves. */
    static final class Known
    {
        @Nullable
        final String alias;
        @Nullable
        final String name;

        Known(@Nullable final String alias, @Nullable final String name)
        {
            this.alias = alias;
            this.name = name;
        }
    }

    /** Whom this device knows by their key. */
    interface Members
    {
        /** What this device knows of the member of this key; null for a key it does not know. */
        @Nullable
        Known of(@NonNull String key);
    }

    /** The words of rule 7 in the app's language, with Android's placeholders, and the label of a key. */
    static final class Words
    {
        final String claimedVia;
        final String notConfirmedVia;
        final String notConfirmed;
        final String claimedViaSpoken;
        final String notConfirmedViaSpoken;
        /** "Member #%1$s": a member this device knows no name for (docs/NAMES.md 5.2). */
        final String memberLabel;

        Words(final String claimedVia, final String notConfirmedVia, final String notConfirmed,
              final String claimedViaSpoken, final String notConfirmedViaSpoken, final String memberLabel)
        {
            this.claimedVia = claimedVia;
            this.notConfirmedVia = notConfirmedVia;
            this.notConfirmed = notConfirmed;
            this.claimedViaSpoken = claimedViaSpoken;
            this.notConfirmedViaSpoken = notConfirmedViaSpoken;
            this.memberLabel = memberLabel;
        }

        static Words of(final Context context)
        {
            return new Words(context.getString(R.string.air_group_author_claimed_via),
                             context.getString(R.string.air_group_author_unconfirmed_via),
                             context.getString(R.string.air_group_author_unconfirmed),
                             context.getString(R.string.air_group_author_claimed_via_spoken),
                             context.getString(R.string.air_group_author_unconfirmed_via_spoken),
                             NameRulesText.memberLabelFormat(context));
        }
    }

    final Shows shows;
    /** The name the line gives the author it claims, cleaned and not isolated; null for none. */
    @Nullable
    final String name;
    /** What stands over the bubble; null for {@link Shows#AUTHOR}, whose line is the author's name as over any row. */
    @Nullable
    final String line;
    /** What TalkBack says for it, the question mark in words; null for {@link Shows#AUTHOR}. */
    @Nullable
    final String spoken;

    private GroupRelayedRowLine(final Shows shows, @Nullable final String name, @Nullable final String line,
                                @Nullable final String spoken)
    {
        this.shows = shows;
        this.name = name;
        this.line = line;
        this.spoken = spoken;
    }

    /**
     * Rules 1 to 3 of section 13: the line of a row of a group that claims the author of {@code claims}.
     *
     * @param proved whether its author is proved: by a signature (sections 4.4 and 11) or by the author's own copy
     * @param via    the key of the member whose packet stored it; null when the row keeps none
     * @param ours   the key this device has in the group
     */
    static GroupRelayedRowLine of(final boolean proved, @Nullable final String claims, @Nullable final String via,
                                  @Nullable final String ours, final Members members, final Words words)
    {
        final String relayedBy = (via == null || via.trim().isEmpty()) ? null : via.trim();
        // Rule 1: a row its author relayed is theirs, as the transport authenticated that member (section 10).
        if (proved || (relayedBy != null && claims != null && relayedBy.equalsIgnoreCase(claims.trim())))
        {
            return new GroupRelayedRowLine(Shows.AUTHOR, null, null, null);
        }
        if (relayedBy == null)
        {
            return notConfirmed(words);
        }
        final String name = nameOf(claims, ours, members);
        // Rule 3: each name isolated on its own; the question mark, "(via" and ")" stand outside.
        final String relayer = NameRules.isolate(relayerOf(relayedBy, ours, members, words));
        if (name != null)
        {
            final String claimed = NameRules.isolate(name);
            return new GroupRelayedRowLine(Shows.CLAIMED_VIA, name, format(words.claimedVia, claimed, relayer),
                                           format(words.claimedViaSpoken, claimed, relayer));
        }
        return new GroupRelayedRowLine(Shows.NOT_CONFIRMED_VIA, null, format(words.notConfirmedVia, relayer),
                                       format(words.notConfirmedViaSpoken, relayer));
    }

    /**
     * The line of a row this device keeps as naming nobody. Since 05.12.2026 a row its author relayed is named as it
     * comes (GroupTextAttribution, K-01); one kept so before that stays "Author not confirmed", without the member, as
     * it read before and as the list of chats, a notification and the head of a reply still name it (main, 23.12.2026).
     */
    static GroupRelayedRowLine ofStored(@Nullable final String claims, @Nullable final String via,
                                        @Nullable final String ours, final Members members, final Words words)
    {
        final GroupRelayedRowLine line = of(false, claims, via, ours, members, words);
        return line.shows == Shows.AUTHOR ? notConfirmed(words) : line;
    }

    /**
     * The line over a row of this device that names nobody, with the names it has now. A member of a group has no alias
     * of their own on Android: each name is the one the group calls that key by, as over any row of theirs
     * ({@link HelperGroup#group_entry_author_name}), and never the name the row came with (main, 23.12.2026).
     *
     * @param claims the key the row is shown under
     */
    static GroupRelayedRowLine ofRow(final Context context, final GroupMessage m, @Nullable final String claims)
    {
        final String group = m.group_identifier;
        final String via = HelperGroup.is_valid_group_peer_pubkey(m.tox_group_peer_pubkey_syncer_01)
                           ? m.tox_group_peer_pubkey_syncer_01 : null;
        return ofStored(claims, via, GroupMessageListHolder_text_incoming_not_read.selfKeyOf(group),
                        key -> knownInGroup(group, key), Words.of(context));
    }

    @Nullable
    private static Known knownInGroup(@Nullable final String group, final String key)
    {
        final String name = HelperGroup.group_entry_author_name(group, key, null);
        return name == null ? null : new Known(null, name);
    }

    /**
     * Rule 3: the name this device gives a member: the alias it gave them, else the name they gave themselves. A word
     * for nobody or for whoever uses the device is no name, and our own key has none.
     */
    @Nullable
    private static String nameOf(@Nullable final String key, @Nullable final String ours, final Members members)
    {
        if (key == null || key.trim().isEmpty() || (ours != null && key.trim().equalsIgnoreCase(ours.trim())))
        {
            return null;
        }
        final Known known = members.of(key);
        if (known == null)
        {
            return null;
        }
        final String alias = NameRules.sanitizeIncomingName(known.alias);
        if (!alias.isEmpty())
        {
            return alias;
        }
        final String name = ReplyHeads.carried(known.name);
        return name.isEmpty() ? null : name;
    }

    /** The member that relayed a row, named as the author is, else by the label of its key ("Member #A1B2C3"). */
    private static String relayerOf(final String via, @Nullable final String ours, final Members members,
                                    final Words words)
    {
        final String name = nameOf(via, ours, members);
        return name != null ? name : NameRules.fallbackLabel(via, words.memberLabel);
    }

    private static GroupRelayedRowLine notConfirmed(final Words words)
    {
        return new GroupRelayedRowLine(Shows.NOT_CONFIRMED, null, words.notConfirmed, words.notConfirmed);
    }

    private static String format(final String words, final Object... names)
    {
        return String.format(Locale.ROOT, words, names);
    }
}
