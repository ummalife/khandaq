package com.zoffcc.applications.trifa;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * KHANDAQ (inbox #105): how many are in a group, the one rule of every Khandaq client (docs/MEMBERS.md; its cases,
 * tools/members/member_vectors.json, are read by GroupMemberCountsTest).
 *
 * <p>A group has no server, so a device knows the peers that are in it now and the keys it saw before, and no more: one
 * public group read 128 members on an iPhone, 194 on Windows and 225 here. So a public group says who is online and no
 * total, and an invite-only one counts the members this device knows and saw within 30 days. The others it knows stand
 * at the end of the list, under "Not seen for a long time".
 *
 * <p>Pure: what toxcore and the database say comes in (AirGroupPanel.read).
 */
final class GroupMemberCounts
{
    /** A member seen within 30 days is counted, the last millisecond included. */
    static final long RECENT_MS = 30L * 86_400_000L;

    /** The numbers, and what is said of them. */
    final AirGroupModel.Reach reach;
    /** You, the members toxcore lists and those seen within 30 days, in the order of the list. */
    final List<AirGroupModel.Member> current;
    /** The other members this device knows, in the order of the list. */
    final List<AirGroupModel.Member> old;

    private GroupMemberCounts(final AirGroupModel.Reach reach, final List<AirGroupModel.Member> current,
                              final List<AirGroupModel.Member> old)
    {
        this.reach = reach;
        this.current = current;
        this.old = old;
    }

    /** Both parts of the list, one after the other. */
    List<AirGroupModel.Member> members()
    {
        final List<AirGroupModel.Member> members = new ArrayList<>(current);
        members.addAll(old);
        return members;
    }

    /** Seen within 30 days, or in the future (a clock moved back). With no date it is not. */
    static boolean isRecent(final long lastSeenMs, final long nowMs)
    {
        return lastSeenMs > 0L && nowMs - lastSeenMs <= RECENT_MS;
    }

    /**
     * @param privacy     AirGroupModel.PRIVACY_*; a group not known to be private counts as public, better no number
     *                    than a wrong one
     * @param self        you; null while you have no key in the group (toxcore does not have it): one member still,
     *                    but no row
     * @param live        the peers toxcore lists, those gone or yours from before among them; you may be too
     * @param known       the keys this device keeps, each with when it last saw that member online
     * @param gone        the keys of the members that left or were removed and are not back
     * @param ownPrevious the keys you had in the group before this one
     * @param peerCount   toxcore's count of the peers, you included
     */
    static GroupMemberCounts of(final int privacy, final boolean connected, final long nowMs,
                                final AirGroupModel.Member self, final List<AirGroupModel.Member> live,
                                final List<AirGroupModel.Member> known, final Collection<String> gone,
                                final Collection<String> ownPrevious, final long peerCount)
    {
        final Set<String> leftOut = new HashSet<>();
        addKeys(ownPrevious, leftOut);
        if (self != null)
        {
            leftOut.remove(self.publicKey);
        }
        addKeys(gone, leftOut);
        final Map<String, AirGroupModel.Member> kept = new LinkedHashMap<>();
        for (final AirGroupModel.Member member : known)
        {
            kept.putIfAbsent(member.publicKey, member);
        }

        final Set<String> taken = new HashSet<>();
        final List<AirGroupModel.Member> current = new ArrayList<>();
        if (self != null)
        {
            taken.add(self.publicKey);
            // Out of the group your own row says "offline", never when this device last saw you.
            current.add(new AirGroupModel.Member(self.publicKey, self.name, self.role, connected, 0L, true));
        }
        long listedLeftOut = 0L;
        long listed = 0L;
        int online = 0;
        for (final AirGroupModel.Member member : live)
        {
            if (leftOut.contains(member.publicKey))
            {
                listedLeftOut++;
                continue;
            }
            if (!taken.add(member.publicKey))
            {
                continue;
            }
            listed++;
            final boolean memberOnline = connected && member.online;
            online += memberOnline ? 1 : 0;
            final AirGroupModel.Member row = kept.get(member.publicKey);
            current.add(new AirGroupModel.Member(member.publicKey, member.name, member.role, memberOnline,
                                                 row == null ? member.lastSeenMs
                                                             : Math.max(member.lastSeenMs, row.lastSeenMs), false,
                                                 member.approximate));
        }
        long recent = 0L;
        final List<AirGroupModel.Member> old = new ArrayList<>();
        for (final AirGroupModel.Member member : kept.values())
        {
            if (leftOut.contains(member.publicKey) || !taken.add(member.publicKey))
            {
                continue;
            }
            final boolean fresh = isRecent(member.lastSeenMs, nowMs);
            recent += fresh ? 1L : 0L;
            (fresh ? current : old).add(new AirGroupModel.Member(member.publicKey, member.name, member.role, false,
                                                                 member.lastSeenMs, false, member.approximate));
        }

        final long total = Math.max(Math.max(peerCount - listedLeftOut, 1L + listed + recent), 1L);
        arrange(current);
        arrange(old);
        return new GroupMemberCounts(
                new AirGroupModel.Reach(privacy != AirGroupModel.PRIVACY_PRIVATE,
                                        (int) Math.min(Integer.MAX_VALUE, total), online, !old.isEmpty(), connected),
                current, old);
    }

    /**
     * KHANDAQ (GRP-11, docs/MEMBERS.md v2, "Automated test clients"): a member who is not you, not linked to a contact by
     * the group exchange, whose name is one of an automated test client (HelperGroup.is_automated_test_name): left out
     * of the list and of every number, as a gone key is.
     */
    static boolean isTestClient(final String name, final boolean self, final boolean contact)
    {
        return !self && !contact && HelperGroup.is_automated_test_name(name);
    }

    /**
     * KHANDAQ (GRP-11): the keys of the test clients among the members, upper case, sorted: the name toxcore lists a
     * member by, else the one kept; `contacts` the keys the group exchange links to a contact (the `members` cases).
     */
    static List<String> testClients(final AirGroupModel.Member self, final List<AirGroupModel.Member> live,
                                    final List<AirGroupModel.Member> known, final Collection<String> contacts)
    {
        final Set<String> linked = new HashSet<>();
        addKeys(contacts, linked);
        final Map<String, String> names = new LinkedHashMap<>();
        for (final AirGroupModel.Member member : known)
        {
            names.put(member.publicKey, member.name);
        }
        for (final AirGroupModel.Member member : live)
        {
            names.put(member.publicKey, member.name);
        }
        final List<String> keys = new ArrayList<>();
        for (final Map.Entry<String, String> one : names.entrySet())
        {
            if (!one.getKey().isEmpty()
                && isTestClient(one.getValue(), self != null && self.publicKey.equals(one.getKey()),
                                linked.contains(one.getKey())))
            {
                keys.add(one.getKey());
            }
        }
        Collections.sort(keys);
        return keys;
    }

    /** The keys in the letter case of a member's key (AirGroupModel.Member). */
    private static void addKeys(final Collection<String> from, final Set<String> to)
    {
        for (final String key : from)
        {
            to.add(key.trim().toUpperCase(Locale.ROOT));
        }
    }

    /**
     * The order inside each part of the list: by role, then the ones online, then, of those offline, the most recently
     * seen, then by name (as AirGroupModel.sorted compares names), then by key. KHANDAQ (PRS-02,
     * docs/DESIGN-online-badge.md 12.6, rule 5): somebody approximate stands as somebody offline without a date, so
     * neither their link nor their time moves a row; the part a member stands in goes by the date still.
     */
    private static void arrange(final List<AirGroupModel.Member> members)
    {
        final Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        Collections.sort(members, new Comparator<AirGroupModel.Member>()
        {
            @Override
            public int compare(final AirGroupModel.Member left, final AirGroupModel.Member right)
            {
                final int byRank = Integer.compare(AirGroupModel.rank(left.role), AirGroupModel.rank(right.role));
                if (byRank != 0)
                {
                    return byRank;
                }
                if (left.showsOnline() != right.showsOnline())
                {
                    return left.showsOnline() ? -1 : 1;
                }
                if (!left.showsOnline() && left.shownSeenMs() != right.shownSeenMs())
                {
                    return left.shownSeenMs() > right.shownSeenMs() ? -1 : 1;
                }
                final int byName = collator.compare(left.name, right.name);
                if (byName != 0)
                {
                    return byName;
                }
                return left.publicKey.compareTo(right.publicKey);
            }
        });
    }
}
