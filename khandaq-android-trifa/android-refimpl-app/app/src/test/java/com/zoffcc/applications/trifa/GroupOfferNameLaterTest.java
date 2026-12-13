package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CNT-11, inbox #141): a request a member sent from a group before their name was known takes the name known
 * for them later, keeps it through the store (so after a restart too), and never loses a name it had.
 */
public class GroupOfferNameLaterTest
{
    /** A whole ID with a correct check (the one AirRequestStoreTest uses). */
    private static final String ADDRESS = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
    private static final String SENDER = ADDRESS.substring(0, 64);
    private static final String OTHER = String.format(Locale.ROOT, "%064X", 0xA1);
    private static final String MEMBER = String.format(Locale.ROOT, "%064X", 0xB2);
    private static final String GROUP = String.format(Locale.ROOT, "%064x", 0x51);
    /** What the card showed for a member whose name was not known: the label of their key. */
    private static final String LABEL = "Member #" + NameRules.fallbackKeyTag(MEMBER);

    private static AirRequestStore.Pending offerFrom(final String memberName)
    {
        final AirRequestStore.Pending pending = AirRequestStore.Pending.fromGroup(
                SENDER, new AirRequestStore.GroupOffer(ADDRESS, GROUP, MEMBER, "01020304050607ab", memberName, "Hiking club"),
                500);
        assertNotNull(pending);
        return pending;
    }

    private static AirRequestStore.Pending find(final List<AirRequestStore.Pending> list, final String publicKey)
    {
        for (final AirRequestStore.Pending pending : list)
        {
            if (pending.publicKey.equals(publicKey))
            {
                return pending;
            }
        }
        return null;
    }

    private static List<AirRequestStore.Pending> waiting(final AirRequestStore.Pending... pending)
    {
        List<AirRequestStore.Pending> list = Collections.emptyList();
        for (final AirRequestStore.Pending one : pending)
        {
            list = AirRequestStore.withAdded(list, one);
        }
        return list;
    }

    @Test
    public void anOfferThatCameWithTheLabelOfTheKeyTakesTheNameKnownLaterAndKeepsItThroughTheStore()
    {
        final List<AirRequestStore.Pending> before = waiting(offerFrom(LABEL),
                                                             AirRequestStore.Pending.of(OTHER, "Salam", 400));
        final List<AirRequestStore.Pending> named = AirRequestStore.withMemberNamed(before, SENDER.toLowerCase(Locale.ROOT), " Isa ");

        final AirRequestStore.Pending offer = find(named, SENDER);
        assertNotNull(offer);
        assertEquals("Isa", offer.group.memberName);
        // Everything else of the offer, and the other request, as it was.
        assertEquals(MEMBER, offer.group.memberKey);
        assertEquals("01020304050607ab", offer.group.nonce);
        assertEquals("Hiking club", offer.group.groupName);
        assertEquals(500L, offer.receivedMs);
        assertEquals(find(before, OTHER), find(named, OTHER));
        assertEquals(before.size(), named.size());

        // What the store keeps on disk and reads at the next start says the name.
        final List<AirRequestStore.Pending> read = AirRequestStore.decode(AirRequestStore.encode(named));
        assertEquals("Isa", find(read, SENDER).group.memberName);
    }

    @Test
    public void anOfferThatCameWithoutANameTakesItToo()
    {
        assertEquals("Isa", find(
                AirRequestStore.withMemberNamed(waiting(offerFrom("")), SENDER, "Isa"), SENDER).group.memberName);
        assertEquals("Isa", find(
                AirRequestStore.withMemberNamed(waiting(offerFrom("  ")), SENDER, "Isa"), SENDER).group.memberName);
    }

    @Test
    public void aNameTheOfferHadStaysAndNoNameNamesNobody()
    {
        final List<AirRequestStore.Pending> named = waiting(offerFrom("Bilal"));
        assertSame(named, AirRequestStore.withMemberNamed(named, SENDER, "Isa"));

        final List<AirRequestStore.Pending> unnamed = waiting(offerFrom(LABEL));
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, SENDER, null));
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, SENDER, "   "));
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, SENDER, LABEL));
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, SENDER, NameRules.fallbackKeyTag(MEMBER)));
        // Another key, or a request that is no offer, is left alone.
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, OTHER, "Isa"));
        final List<AirRequestStore.Pending> plain = waiting(AirRequestStore.Pending.of(OTHER, "Salam", 400));
        assertSame(plain, AirRequestStore.withMemberNamed(plain, OTHER, "Isa"));
        assertSame(unnamed, AirRequestStore.withMemberNamed(unnamed, "not a key", "Isa"));
    }

    @Test
    public void onlyTheMembersOfOffersThatKeptNoNameAreAskedAndOnlyANameIsLearned()
    {
        final String named = String.format(Locale.ROOT, "%064X", 0xC3);
        final String namedAddress = named + ADDRESS.substring(64);
        final AirRequestStore.Pending hasName = AirRequestStore.Pending.fromGroup(
                namedAddress.substring(0, 64), new AirRequestStore.GroupOffer(namedAddress, GROUP, OTHER, "0a0b0c0d0e0f0102", "Bilal", ""), 600);
        assertNotNull(hasName);
        final List<String> asked = new ArrayList<>();
        final List<AirRequestStore.Pending> list = Arrays.asList(offerFrom(LABEL), AirRequestStore.Pending.of(OTHER, "Salam", 400),
                                                                 hasName);

        final Map<String, String> learned = GroupContactExchange.namesToLearn(list, (groupId, memberKey) -> {
            asked.add(groupId + "|" + memberKey);
            return MEMBER.equals(memberKey) ? "Isa" : "Bilal 2";
        });
        assertEquals(Collections.singletonList(GROUP + "|" + MEMBER), asked);
        assertEquals(Collections.singletonMap(SENDER, "Isa"), learned);

        // The group knows no name yet, or only the label of the key: nothing is learned.
        assertTrue(GroupContactExchange.namesToLearn(list, (groupId, memberKey) -> null).isEmpty());
        assertTrue(GroupContactExchange.namesToLearn(list, (groupId, memberKey) -> LABEL).isEmpty());
        assertTrue(GroupContactExchange.namesToLearn(list, (groupId, memberKey) -> {
            throw new IllegalStateException("toxcore is not up");
        }).isEmpty());
        assertTrue(GroupContactExchange.namesToLearn(null, (groupId, memberKey) -> "Isa").isEmpty());
    }
}
