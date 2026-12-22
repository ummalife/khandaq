package com.zoffcc.applications.trifa;

import androidx.annotation.Nullable;

import java.util.HashMap;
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
    /** Before the first read: whose presence was found approximate as their row was drawn. Main thread. */
    private final Map<String, Boolean> approximateAsOpened = new HashMap<>();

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

    /**
     * The contact's reach as a row shows it now; before the first read {@code asOpened}, the one the list came with.
     * KHANDAQ (PRS-02): that can be long ago, so what they or we ask since shows at once (AirPresence.ofContact); the
     * answer stays the same until the first read, which is compared with the row as it was drawn.
     */
    AirModel.Reach now(final String publicKey, final AirModel.Reach asOpened)
    {
        final AirModel.Reach now = of(publicKey);
        if (now != null)
        {
            return now;
        }
        final boolean approximate = approximateAsOpened.computeIfAbsent(publicKey == null ? "" : publicKey,
                                                                        AirRepository::contactApproximate);
        return asOpened.shownAs(approximate).known(ownNode);
    }

    /** {@code entry}, a row Air read, with the presence known now; a group keeps its count while our node is online. */
    AirModel.Entry shown(final AirModel.Entry entry)
    {
        return entry.id.startsWith(AirRepository.FRIEND_PREFIX)
               ? entry.withReach(now(entry.id.substring(AirRepository.FRIEND_PREFIX.length()), entry.reach))
               : entry.known(ownNode);
    }
}
