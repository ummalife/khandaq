package com.zoffcc.applications.trifa;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (UX-1, NET-01): whether what waits for a group may go now, as far as our own node goes (head-and-field, "Our
 * own node is off or connecting": Send lets nothing go). Not while our node is not online. Once it is back, not before
 * the count of the group's confirmed peers has not grown for {@link #QUIET_MS}, and {@link #LIMIT_MS} after our node
 * came back at the most: toxcore sends a group text only to the peers it has confirmed at that moment, and a member who
 * confirmed a second later never got it (2 December, on a stand of ours: the text went 2 seconds after our node was
 * back, before the founder was among them). Once a group's queue may go it goes, until our node comes back the next
 * time. The first look at a group counts as growth: its peers confirm from when our node came back.
 * <p>
 * The rule of iOS (OCTSubmanagerGroupsImpl -ownNodeLetsGroupGoForChat:). Our node coming back is seen here: a start of
 * the app with our node online settles nothing until it has been seen offline once. Nothing here touches toxcore or
 * Android: HelperGroup asks it, with toxcore's count and the clock.
 */
final class GroupResendSettle
{
    /** How long the count of a group's confirmed peers stays the same before its queue goes. */
    static final long QUIET_MS = 3_000L;
    /** How long after our own node came back a group's queue goes at the most, whoever is still to confirm. */
    static final long LIMIT_MS = 15_000L;
    /** The shortest wait until a group is looked at again. */
    static final long LOOK_MIN_MS = 50L;

    /** {@link #waitMs}: the queue may go now. */
    static final long GOES = 0L;
    /** {@link #waitMs}: our own node is not online; the delivery watchdog's flush tries again once it is. */
    static final long NODE_NOT_ONLINE = -1L;
    /** {@link #waitMs}: the group's peers still confirm, and a look at the group is set already. */
    static final long LOOK_SET = -2L;

    private static final class Group
    {
        /** The most confirmed peers seen since our node came back. */
        long peers;
        /** When that count last grew. */
        long grewAtMs;
        boolean goes;
    }

    private final long quietMs;
    private final long limitMs;
    /** Null until our own node is first seen. */
    private Boolean wasOnline;
    /** When our own node last came back online; negative until it first does here. */
    private long onlineSinceMs = -1L;
    private final Map<String, Group> groups = new HashMap<>();
    /** The groups whose look again is set while their peers confirm. */
    private final Set<String> looks = new HashSet<>();

    GroupResendSettle()
    {
        this(QUIET_MS, LIMIT_MS);
    }

    GroupResendSettle(final long quietMs, final long limitMs)
    {
        this.quietMs = quietMs;
        this.limitMs = limitMs;
    }

    /** Our own node seen {@code online} at {@code nowMs}: coming back from offline starts the wait of every group. */
    synchronized void observe(final boolean online, final long nowMs)
    {
        if (online && Boolean.FALSE.equals(wasOnline))
        {
            onlineSinceMs = nowMs;
            groups.clear();
        }
        wasOnline = online;
    }

    /**
     * How long what waits for {@code group} waits still, as far as our own node goes: {@link #GOES}, {@link
     * #NODE_NOT_ONLINE}, {@link #LOOK_SET}, or the milliseconds until the group is to be looked at again (about three
     * times in the quiet time, to see its count grow, and once the time is up at the latest); the caller sets that look
     * and tells {@link #looked} when it comes. {@code peers}: toxcore's count of the group's confirmed peers, ours
     * included; negative when the group is not in toxcore, which lets it go as far as our node goes.
     */
    synchronized long waitMs(final String group, final boolean online, final long peers, final long nowMs)
    {
        observe(online, nowMs);
        if (!online)
        {
            return NODE_NOT_ONLINE;
        }
        if (onlineSinceMs < 0L || group == null || peers < 0L)
        {
            return GOES;
        }
        Group seen = groups.get(group);
        if (seen != null && seen.goes)
        {
            return GOES;
        }
        long grewAtMs = nowMs;
        if (seen == null)
        {
            seen = new Group();
            groups.put(group, seen);
        }
        else if (peers <= seen.peers)
        {
            grewAtMs = seen.grewAtMs;
        }
        seen.peers = Math.max(seen.peers, peers);
        seen.grewAtMs = grewAtMs;
        final long quietLeft = quietMs - (nowMs - grewAtMs);
        final long limitLeft = limitMs - (nowMs - onlineSinceMs);
        seen.goes = quietLeft <= 0L || limitLeft <= 0L;
        if (seen.goes)
        {
            return GOES;
        }
        if (!looks.add(group))
        {
            return LOOK_SET;
        }
        return Math.max(LOOK_MIN_MS, Math.min(quietMs / 3L, Math.min(quietLeft, limitLeft)));
    }

    /** The look set for {@code group} came: a wait after it may set the next. */
    synchronized void looked(final String group)
    {
        looks.remove(group);
    }
}
