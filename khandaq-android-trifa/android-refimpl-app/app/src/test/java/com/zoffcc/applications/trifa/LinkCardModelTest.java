package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (links, task 11): the card of a link (docs/LINKS.md §7, §14.3). Its six states for a person and two for a
 * group, each with the one action it offers; nothing is ever sent, joined, accepted or unblocked without a tap, for
 * any link of the vectors in any relation; two fast taps on Add send one request, and the card then reads
 * request_sent; Unblock does not add; a join in progress takes no second tap.
 */
public class LinkCardModelTest
{
    private static final String ISA_ID = "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A";
    private static final String ISA_KEY = ISA_ID.substring(0, 64);
    private static final String ISA_LINK = "https://khandaq.org/u#1." + ISA_ID + ".AE7226";
    private static final String GROUP_KEY = "C28CE59C13D3BCD9F8A398F570803A46F74901571C7F832AA3CF31101CFE6604";
    private static final String GROUP_LINK = "https://khandaq.org/g#1." + GROUP_KEY + ".6ABFC3";
    private static final String SELF_ID = "D2515B47468A8476C53B8D22682A2DFA5CD0CFAB37F7FC6972D88D421C3C12B21A2B3C4DC9B4";
    private static final String SELF_KEY = SELF_ID.substring(0, 64);

    /** Actions that only write down what was asked of them. */
    static LinkCardModel.Actions recording(final List<String> calls)
    {
        return recording(calls, null, new ArrayList<>());
    }

    static LinkCardModel.Actions recording(final List<String> calls, final String addFailure,
                                           final List<LinkCardModel.JoinDone> joins)
    {
        return new LinkCardModel.Actions()
        {
            @Override
            public String addContact(final String toxId)
            {
                calls.add("add:" + toxId);
                return addFailure;
            }

            @Override
            public void unblock(final String publicKey)
            {
                calls.add("unblock:" + publicKey);
            }

            @Override
            public void acceptRequest(final String publicKey)
            {
                calls.add("accept:" + publicKey);
            }

            @Override
            public void openChat(final String publicKey)
            {
                calls.add("chat:" + publicKey);
            }

            @Override
            public void openGroup(final String groupKey)
            {
                calls.add("group:" + groupKey);
            }

            @Override
            public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
            {
                calls.add("join:" + groupKey);
                joins.add(done);
            }
        };
    }

    private final Map<String, String> relations = new HashMap<>();

    private LinkCardModel card(final String text, final List<String> calls)
    {
        return card(text, recording(calls));
    }

    private LinkCardModel card(final String text, final LinkCardModel.Actions actions)
    {
        return new LinkCardModel(text, link -> {
            final String r = relations.get(link.key());
            return r == null ? KhandaqLink.RELATION_NONE : r;
        }, () -> SELF_KEY, actions);
    }

    private static void assertCard(final LinkCardModel model, final String state, final String... actions)
    {
        assertEquals(KhandaqLink.Do.SHOW_CARD, model.decision().action);
        assertEquals(state, model.decision().state);
        assertEquals(Arrays.asList(actions), model.decision().actions);
    }

    @Test
    public void the_six_states_of_a_person_and_the_two_of_a_group()
    {
        final List<String> calls = new ArrayList<>();
        final Object[][] person = {
                {KhandaqLink.RELATION_BLOCKED, KhandaqLink.STATE_BLOCKED, KhandaqLink.ACTION_UNBLOCK,
                 KhandaqLink.NAME_FROM_LINK},
                {KhandaqLink.RELATION_FRIEND, KhandaqLink.STATE_CONTACT, KhandaqLink.ACTION_OPEN_CHAT,
                 KhandaqLink.NAME_FROM_LOCAL},
                {KhandaqLink.RELATION_REQUEST_SENT, KhandaqLink.STATE_REQUEST_SENT, KhandaqLink.ACTION_OPEN_CHAT,
                 KhandaqLink.NAME_FROM_LOCAL},
                {KhandaqLink.RELATION_REQUEST_RECEIVED, KhandaqLink.STATE_REQUEST_RECEIVED,
                 KhandaqLink.ACTION_ACCEPT_REQUEST, KhandaqLink.NAME_FROM_LINK},
                {KhandaqLink.RELATION_NONE, KhandaqLink.STATE_NOT_CONTACT, KhandaqLink.ACTION_ADD_CONTACT,
                 KhandaqLink.NAME_FROM_LINK},
        };
        for (final Object[] row : person)
        {
            relations.put(ISA_KEY, (String) row[0]);
            final LinkCardModel model = card(ISA_LINK, calls);
            assertCard(model, (String) row[1], (String) row[2]);
            assertEquals(KhandaqLink.CARD_CONTACT, model.decision().card);
            assertEquals(row[3], model.decision().nameFrom);
        }
        // Our own link, by the key whatever the antispam: the own name and no action at all.
        final String own = KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, SELF_ID, null);
        relations.put(SELF_KEY, KhandaqLink.RELATION_FRIEND);
        final LinkCardModel self = card(own, calls);
        assertCard(self, KhandaqLink.STATE_SELF);
        assertEquals(KhandaqLink.NAME_FROM_OWN, self.decision().nameFrom);
        assertFalse(self.tap(KhandaqLink.ACTION_ADD_CONTACT));

        relations.put(GROUP_KEY, KhandaqLink.RELATION_MEMBER);
        assertCard(card(GROUP_LINK, calls), KhandaqLink.STATE_MEMBER, KhandaqLink.ACTION_OPEN_GROUP);
        relations.put(GROUP_KEY, KhandaqLink.RELATION_NONE);
        final LinkCardModel group = card(GROUP_LINK, calls);
        assertCard(group, KhandaqLink.STATE_NOT_MEMBER, KhandaqLink.ACTION_JOIN_GROUP);
        assertEquals(KhandaqLink.CARD_GROUP, group.decision().card);
        assertEquals(Collections.emptyList(), calls);
    }

    /** §14.3: every route vector's link, in every relation, opened and refreshed: nothing is asked of the app. */
    @Test
    public void nothing_happens_without_a_tap() throws Exception
    {
        final JsonObject doc = JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/links/link_vectors.json").toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
        final List<String> calls = new ArrayList<>();
        final String[] all = {KhandaqLink.RELATION_BLOCKED, KhandaqLink.RELATION_FRIEND,
                              KhandaqLink.RELATION_REQUEST_SENT, KhandaqLink.RELATION_REQUEST_RECEIVED,
                              KhandaqLink.RELATION_MEMBER, KhandaqLink.RELATION_NONE};
        int opened = 0;
        for (final JsonElement e : doc.getAsJsonArray("route_cases"))
        {
            final String link = e.getAsJsonObject().get("link").getAsString();
            for (final String relation : all)
            {
                relations.clear();
                final KhandaqLink.Result parsed = KhandaqLink.parseLink(link);
                if (parsed.ok)
                {
                    relations.put(parsed.key(), relation);
                }
                final LinkCardModel model = card(link, calls);
                model.refresh();
                model.refresh();
                assertFalse(model.busy());
                assertNull(model.failure());
                opened++;
            }
        }
        assertEquals(25 * all.length, opened);
        assertEquals(Collections.emptyList(), calls);
    }

    @Test
    public void two_fast_taps_on_add_send_one_request_and_the_card_reads_request_sent()
    {
        final List<String> calls = new ArrayList<>();
        final LinkCardModel model = card(ISA_LINK, calls);
        assertCard(model, KhandaqLink.STATE_NOT_CONTACT, KhandaqLink.ACTION_ADD_CONTACT);
        assertTrue(model.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertFalse(model.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertEquals(Collections.singletonList("add:" + ISA_ID), calls);
        // Before the database says so, the card already reads request_sent; and so after, too.
        assertCard(model, KhandaqLink.STATE_REQUEST_SENT, KhandaqLink.ACTION_OPEN_CHAT);
        model.refresh();
        assertCard(model, KhandaqLink.STATE_REQUEST_SENT, KhandaqLink.ACTION_OPEN_CHAT);
        assertFalse(model.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertEquals(1, calls.size());
    }

    @Test
    public void a_request_that_did_not_go_says_why_and_may_be_tried_again()
    {
        final List<String> calls = new ArrayList<>();
        final LinkCardModel model = card(ISA_LINK, recording(calls, "Not connected yet", new ArrayList<>()));
        assertTrue(model.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertEquals("Not connected yet", model.failure());
        assertCard(model, KhandaqLink.STATE_NOT_CONTACT, KhandaqLink.ACTION_ADD_CONTACT);
        assertFalse(model.busy());
        assertTrue(model.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertEquals(2, calls.size());
    }

    @Test
    public void unblock_does_not_add()
    {
        final List<String> calls = new ArrayList<>();
        relations.put(ISA_KEY, KhandaqLink.RELATION_BLOCKED);
        final LinkCardModel model = card(ISA_LINK, new LinkCardModel.Actions()
        {
            final LinkCardModel.Actions inner = recording(calls);

            @Override
            public String addContact(final String toxId)
            {
                return inner.addContact(toxId);
            }

            @Override
            public void unblock(final String publicKey)
            {
                inner.unblock(publicKey);
                relations.put(ISA_KEY, KhandaqLink.RELATION_NONE);
            }

            @Override
            public void acceptRequest(final String publicKey)
            {
                inner.acceptRequest(publicKey);
            }

            @Override
            public void openChat(final String publicKey)
            {
                inner.openChat(publicKey);
            }

            @Override
            public void openGroup(final String groupKey)
            {
                inner.openGroup(groupKey);
            }

            @Override
            public void joinGroup(final String groupKey, final LinkCardModel.JoinDone done)
            {
                inner.joinGroup(groupKey, done);
            }
        });
        assertCard(model, KhandaqLink.STATE_BLOCKED, KhandaqLink.ACTION_UNBLOCK);
        assertTrue(model.tap(KhandaqLink.ACTION_UNBLOCK));
        assertEquals(Collections.singletonList("unblock:" + ISA_KEY), calls);
        assertCard(model, KhandaqLink.STATE_NOT_CONTACT, KhandaqLink.ACTION_ADD_CONTACT);
    }

    @Test
    public void each_tap_does_only_what_the_card_offers()
    {
        final List<String> calls = new ArrayList<>();
        relations.put(ISA_KEY, KhandaqLink.RELATION_FRIEND);
        final LinkCardModel contact = card(ISA_LINK, calls);
        assertFalse(contact.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertFalse(contact.tap(KhandaqLink.ACTION_UNBLOCK));
        assertFalse(contact.tap(KhandaqLink.ACTION_JOIN_GROUP));
        assertTrue(contact.tap(KhandaqLink.ACTION_OPEN_CHAT));
        relations.put(ISA_KEY, KhandaqLink.RELATION_REQUEST_RECEIVED);
        final LinkCardModel received = card(ISA_LINK, calls);
        assertTrue(received.tap(KhandaqLink.ACTION_ACCEPT_REQUEST));
        relations.put(GROUP_KEY, KhandaqLink.RELATION_MEMBER);
        assertTrue(card(GROUP_LINK, calls).tap(KhandaqLink.ACTION_OPEN_GROUP));
        assertEquals(Arrays.asList("chat:" + ISA_KEY, "accept:" + ISA_KEY, "group:" + GROUP_KEY), calls);
        // A link that cannot be opened offers nothing.
        final LinkCardModel broken = card("https://khandaq.org/u#1." + ISA_ID + ".AE7227", calls);
        assertEquals(KhandaqLink.Do.SHOW_ERROR, broken.decision().action);
        assertEquals(KhandaqLink.MESSAGE_DAMAGED, broken.decision().message);
        assertFalse(broken.tap(KhandaqLink.ACTION_ADD_CONTACT));
        assertEquals(3, calls.size());
    }

    @Test
    public void a_join_in_progress_takes_no_second_tap()
    {
        final List<String> calls = new ArrayList<>();
        final List<LinkCardModel.JoinDone> joins = new ArrayList<>();
        final LinkCardModel model = card(GROUP_LINK, recording(calls, null, joins));
        assertTrue(model.tap(KhandaqLink.ACTION_JOIN_GROUP));
        assertTrue(model.busy());
        assertFalse(model.tap(KhandaqLink.ACTION_JOIN_GROUP));
        assertEquals(1, calls.size());
        joins.get(0).done(false, "Could not join group.");
        assertFalse(model.busy());
        assertEquals("Could not join group.", model.failure());
        assertCard(model, KhandaqLink.STATE_NOT_MEMBER, KhandaqLink.ACTION_JOIN_GROUP);
        // Joined meanwhile (the second try): the card reads member.
        assertTrue(model.tap(KhandaqLink.ACTION_JOIN_GROUP));
        relations.put(GROUP_KEY, KhandaqLink.RELATION_MEMBER);
        joins.get(1).done(true, null);
        assertNull(model.failure());
        assertCard(model, KhandaqLink.STATE_MEMBER, KhandaqLink.ACTION_OPEN_GROUP);
        assertEquals(2, calls.size());
    }

    @Test
    public void a_second_link_to_the_same_target_reuses_the_card()
    {
        final LinkCardModel model = card(ISA_LINK, new ArrayList<>());
        // Another antispam, the name, the scheme form or the old tox: form: the same person.
        assertTrue(model.sameTarget(KhandaqLink.buildLink(KhandaqLink.KIND_PERSON,
                                                          ISA_KEY + "C0FFEE016434", "Иса")));
        assertTrue(model.sameTarget("tox:" + ISA_ID.toLowerCase(java.util.Locale.ROOT)));
        assertTrue(model.sameTarget(" " + KhandaqLink.buildSchemeLink(KhandaqLink.KIND_PERSON, ISA_ID, null) + "\n"));
        assertFalse(model.sameTarget(GROUP_LINK));
        assertFalse(model.sameTarget(KhandaqLink.buildLink(KhandaqLink.KIND_PERSON, SELF_ID, null)));
        assertFalse(model.sameTarget(null));
        final LinkCardModel broken = card("khandaq:nothing", new ArrayList<>());
        assertTrue(broken.sameTarget(" khandaq:nothing "));
        assertFalse(broken.sameTarget("khandaq:other"));
        assertFalse(broken.sameTarget(ISA_LINK));
    }
}
