package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.Map;

/**
 * KHANDAQ (PRS-01, docs/DESIGN-online-badge.md sections 3 and 4): who of the contacts is online now, for a list of people
 * that stands open outside Air: Forward, Invite and New group. Air reads its rows only while it is on the screen, so a
 * list opened over a conversation said who was online when Air was left, and nothing told it of a change.
 * AirRepository.watchReach reads this when the list opens and after each change, by the rule of Air's own rows.
 */
final class AirContactReach
{
    private final AirModel.NetworkState ownNode;
    /** By the contact's key, upper case; null before the first read, when our own node is all that is known. */
    @Nullable
    private final Map<String, AirModel.Reach> byKey;

    AirContactReach(final AirModel.NetworkState ownNode, @Nullable final Map<String, AirModel.Reach> byKey)
    {
        this.ownNode = ownNode;
        this.byKey = byKey;
    }

    /** Before the first read: a list says the presence it came with, as far as it is known with our node as it is. */
    static AirContactReach unread(final AirModel.NetworkState ownNode)
    {
        return new AirContactReach(ownNode, null);
    }

    /** The reach of the contact; a contact removed since the list opened is away. Null before the first read. */
    @Nullable
    AirModel.Reach of(final String publicKey)
    {
        if (byKey == null)
        {
            return null;
        }
        final AirModel.Reach reach = publicKey == null ? null : byKey.get(publicKey.trim().toUpperCase(Locale.ROOT));
        return reach == null ? AirModel.Reach.AWAY_LONG_AGO.known(ownNode) : reach;
    }

    /** Whether anything of the others' presence is known: our own node is online. */
    boolean known()
    {
        return ownNode.isOnline();
    }

    /** Whether the contact has the online dot (AirPresence); before the first read by {@code asOpened}. */
    boolean online(final String publicKey, final boolean asOpened)
    {
        final AirModel.Reach now = of(publicKey);
        return AirPresence.dot(AirPresence.Tile.PERSON, now == null ? asOpened : now.isLive(), known());
    }

    /** {@code entry}, a row Air read, with the presence known now; a group keeps its count while our node is online. */
    AirModel.Entry shown(final AirModel.Entry entry)
    {
        final AirModel.Reach now = entry.id.startsWith(AirRepository.FRIEND_PREFIX)
                                   ? of(entry.id.substring(AirRepository.FRIEND_PREFIX.length())) : null;
        return now == null ? entry.known(ownNode) : entry.withReach(now);
    }
}
