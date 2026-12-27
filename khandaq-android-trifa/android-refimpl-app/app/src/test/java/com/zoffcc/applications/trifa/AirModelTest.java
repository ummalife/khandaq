package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static com.zoffcc.applications.trifa.AirModel.Command;
import static com.zoffcc.applications.trifa.AirModel.Delivery;
import static com.zoffcc.applications.trifa.AirModel.EmptyState;
import static com.zoffcc.applications.trifa.AirModel.Entry;
import static com.zoffcc.applications.trifa.AirModel.EntryKind;
import static com.zoffcc.applications.trifa.AirModel.Filter;
import static com.zoffcc.applications.trifa.AirModel.ListBuilder;
import static com.zoffcc.applications.trifa.AirModel.MessageHit;
import static com.zoffcc.applications.trifa.AirModel.NetworkState;
import static com.zoffcc.applications.trifa.AirModel.PreviewStyle;
import static com.zoffcc.applications.trifa.AirModel.Reach;
import static com.zoffcc.applications.trifa.AirModel.Request;
import static com.zoffcc.applications.trifa.AirModel.Row;
import static com.zoffcc.applications.trifa.AirModel.SectionKind;
import static com.zoffcc.applications.trifa.AirModel.Snapshot;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign): the Air screen's rules as plain values: which section a row stands in and in
 * what order, what each filter and the command line keep, every count and empty state, and the small
 * helpers the rows use (reach, network, tone, initials, the request key, highlights, strings). The same
 * cases as khandaq-ios/AntidoteTests/AirListModelTests.swift, so both phones agree.
 */
public class AirModelTest
{
    // ---- sections and order ----

    /**
     * KHANDAQ (PRS-03, O5, 22.12.2026; docs/DESIGN-online-badge.md section 4): All stands by the last activity alone,
     * with no section by presence: who is online shows by the dot and the filter Online.
     */
    @Test
    public void sections_stand_in_their_order_and_rows_sort_by_activity()
    {
        final List<Entry> entries = Arrays.asList(
                entry("away-old", Reach.away(7200), 10),
                entry("live-new", Reach.DIRECT, 300),
                entry("relay", Reach.RELAY, 200),
                entry("group-live", EntryKind.GROUP, Reach.group(2), 100),
                entry("group-empty", EntryKind.GROUP, Reach.group(0), 50),
                entry("linking", Reach.CONNECTING, 20),
                entry("pending", Reach.PENDING, 0),
                saved());
        final List<Request> requests = Arrays.asList(request("older", 1), request("newer", 2));

        final Snapshot snapshot = build(entries, requests, Filter.ALL, "");

        // KHANDAQ (wave 1): Saved Messages is pinned until the person unpins it, so it stands first, above the cards.
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.CHATS), kinds(snapshot));
        assertEquals(Arrays.asList("NEWER", "OLDER"), ids(snapshot, SectionKind.REQUESTS));
        assertEquals(Arrays.asList("live-new", "relay", "group-live", "group-empty", "linking", "away-old", "pending"),
                     ids(snapshot, SectionKind.CHATS));
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.PINNED));
        assertNull(snapshot.emptyState);
        assertEquals(10, snapshot.itemCount());
    }

    // ---- our own node (UX-1, NET-01) ----

    /**
     * KHANDAQ (UX-1, NET-01): while our own node is not online (no network, connecting, a restricted network) nothing
     * of presence is known: a person and a group read as not online whatever toxcore still counts. Saved Messages and a
     * request not answered yet are not presence and stay; with our node online every reach is as it was. The cases of
     * iOS (AirListModelTests.testOurOwnNodeNotOnlineTakesThePresenceOfEveryRow).
     */
    @Test
    public void our_own_node_not_online_takes_the_presence_of_every_row()
    {
        assertEquals(Arrays.asList(true, true, false, false, false),
                     Arrays.asList(NetworkState.DIRECT.isOnline(), NetworkState.RELAY.isOnline(),
                                   NetworkState.CONNECTING.isOnline(), NetworkState.RESTRICTED.isOnline(),
                                   NetworkState.OFFLINE.isOnline()));
        final List<Reach> presence = Arrays.asList(Reach.DIRECT, Reach.RELAY, Reach.CONNECTING, Reach.away(60),
                                                   Reach.group(3), Reach.group(0));
        for (final NetworkState own : Arrays.asList(NetworkState.OFFLINE, NetworkState.CONNECTING,
                                                    NetworkState.RESTRICTED))
        {
            for (final Reach reach : presence)
            {
                final Reach known = reach.known(own);
                assertEquals(reach + " with our node " + own, Reach.OWN_NODE, known);
                assertFalse(reach + " with our node " + own, known.isLive());
            }
            assertSame(Reach.LOCAL, Reach.LOCAL.known(own));
            assertSame(Reach.PENDING, Reach.PENDING.known(own));
        }
        for (final NetworkState own : Arrays.asList(NetworkState.DIRECT, NetworkState.RELAY, null))
        {
            for (final Reach reach : presence)
            {
                assertSame(reach + " with our node " + own, reach, reach.known(own));
            }
            assertSame(Reach.LOCAL, Reach.LOCAL.known(own));
            assertSame(Reach.PENDING, Reach.PENDING.known(own));
        }

        // A row keeps what it counts in transit, the mark of its last message and its place among the pinned.
        final Entry row = entry("live", "Ample", EntryKind.DIRECT, Reach.DIRECT, 300, 2, true).withPin(1);
        final Entry known = row.known(NetworkState.OFFLINE);
        assertEquals(Reach.OWN_NODE, known.reach);
        assertEquals(2, known.transitCount);
        assertEquals(1, known.pinRank);
        assertTrue(known.isFavorite);
        assertSame(row, row.known(NetworkState.DIRECT));
    }

    /**
     * KHANDAQ (UX-1, NET-01): the list whatever our own node: every conversation not pinned stands in one section,
     * Chats, in the usual order (the newest first); the pinned, the requests and Saved Messages unpinned keep their
     * places. KHANDAQ (PRS-03, O5, 22.12.2026): our node coming online changes no section, where Online now and
     * Offline came then.
     */
    @Test
    public void the_list_has_the_same_sections_whatever_our_own_node()
    {
        final List<Entry> entries = Arrays.asList(
                entry("away-old", Reach.away(7200), 10),
                entry("live-new", Reach.DIRECT, 300),
                entry("relay", Reach.RELAY, 200),
                entry("group-live", EntryKind.GROUP, Reach.group(2), 100),
                entry("group-empty", EntryKind.GROUP, Reach.group(0), 50),
                entry("linking", Reach.CONNECTING, 20),
                entry("pending", Reach.PENDING, 0),
                pinnedChat("pinned", Reach.DIRECT, 400, 1),
                unpinnedSaved());
        final List<Request> requests = Arrays.asList(request("older", 1), request("newer", 2));

        for (final NetworkState own : Arrays.asList(NetworkState.OFFLINE, NetworkState.CONNECTING,
                                                    NetworkState.RESTRICTED))
        {
            final List<Entry> known = new ArrayList<>();
            for (final Entry entry : entries)
            {
                known.add(entry.known(own));
            }
            final Snapshot snapshot = ListBuilder.build(known, requests, Collections.<MessageHit>emptyList(),
                                                        Filter.ALL, "", own);
            assertEquals(own.toString(), Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.CHATS,
                                                       SectionKind.SAVED), kinds(snapshot));
            assertEquals(Collections.singletonList("pinned"), ids(snapshot, SectionKind.PINNED));
            assertEquals(Arrays.asList("NEWER", "OLDER"), ids(snapshot, SectionKind.REQUESTS));
            assertEquals(own.toString(), Arrays.asList("live-new", "relay", "group-live", "group-empty", "linking",
                                                       "away-old", "pending"), ids(snapshot, SectionKind.CHATS));
            assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.SAVED));
            // A request not answered yet keeps its filter.
            assertEquals(Collections.singletonList("pending"),
                         ids(ListBuilder.build(known, requests, Collections.<MessageHit>emptyList(), Filter.REQUESTS,
                                               "", own), SectionKind.CHATS));
        }

        // Rows whose reach still reads live go there too: the list asks our node, not the rows.
        final Snapshot stale = ListBuilder.build(entries, Collections.<Request>emptyList(),
                                                 Collections.<MessageHit>emptyList(), Filter.ALL, "",
                                                 NetworkState.OFFLINE);
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS, SectionKind.SAVED), kinds(stale));

        for (final NetworkState own : Arrays.asList(NetworkState.DIRECT, NetworkState.RELAY))
        {
            final Snapshot back = ListBuilder.build(entries, requests, Collections.<MessageHit>emptyList(), Filter.ALL,
                                                    "", own);
            assertEquals(own.toString(), Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.CHATS,
                                                       SectionKind.SAVED), kinds(back));
            assertEquals(own.toString(), Arrays.asList("live-new", "relay", "group-live", "group-empty", "linking",
                                                       "away-old", "pending"), ids(back, SectionKind.CHATS));
            assertEquals(kinds(back), kinds(build(entries, requests, Filter.ALL, "")));
        }

        assertTrue(SectionKind.CHATS.hasHeading());
        assertEquals("chats", SectionKind.CHATS.accessibilityName);
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.LIVE, SectionKind.CHATS,
                                   SectionKind.SAVED, SectionKind.MESSAGES), SectionKind.ORDER);
    }

    @Test
    public void contacts_without_a_conversation_come_last_by_name()
    {
        final List<Entry> entries = Arrays.asList(
                entry("k2", "zed", EntryKind.CONTACT),
                entry("k1", "Anna", EntryKind.CONTACT),
                entry("chat", "Bob", 5),
                entry("k3", "anna", EntryKind.CONTACT));

        final Snapshot snapshot = build(entries, Collections.<Request>emptyList(), Filter.ALL, "");

        assertEquals(Arrays.asList("chat", "k1", "k3", "k2"), ids(snapshot, SectionKind.CHATS));
    }

    @Test
    public void rows_carry_a_heading_with_its_count_except_for_requests()
    {
        final Snapshot snapshot = build(Arrays.asList(entry("a", Reach.DIRECT, 2), entry("b", Reach.away(60), 1)),
                                        Collections.singletonList(request("r", 1)), Filter.ALL, "");

        final List<String> rows = new ArrayList<>();
        for (Row row : snapshot.rows)
        {
            rows.add(row.id() + (row.type == Row.Type.HEADER ? "=" + row.count : ""));
        }
        assertEquals(Arrays.asList("request:R", "header:chats=2", "entry:a", "entry:b"), rows);
        // KHANDAQ (PRS-03): under the filter Online the people online stand under Online now, with its count.
        final Snapshot online = build(Arrays.asList(entry("a", Reach.DIRECT, 2), entry("b", Reach.away(60), 1)),
                                      Collections.<Request>emptyList(), Filter.ONLINE, "");
        assertEquals("header:live", online.rows.get(0).id());
        assertEquals(1, online.rows.get(0).count);
        assertEquals("entry:a", online.rows.get(1).id());
        assertEquals(2, online.rows.size());
    }

    @Test
    public void a_heading_keeps_its_id_when_its_count_changes()
    {
        final Snapshot before = build(Collections.singletonList(entry("a", Reach.DIRECT, 1)),
                                      Collections.<Request>emptyList(), Filter.ALL, "");
        final Snapshot after = build(Arrays.asList(entry("a", Reach.DIRECT, 1), entry("b", Reach.DIRECT, 2)),
                                     Collections.<Request>emptyList(), Filter.ALL, "");

        assertEquals(before.rows.get(0).id(), after.rows.get(0).id());
        assertFalse(before.rows.get(0).sameContent(after.rows.get(0)));
        assertTrue(before.rows.get(0).sameContent(before.rows.get(0)));
    }

    // ---- filters ----

    @Test
    public void invitations_stand_with_the_requests_and_count_with_them()
    {
        final Request invite = Request.invite("invite-1", "cd34", " Book club ", "Ample", false, false, "", 3);
        final List<Request> cards = Arrays.asList(request("older", 1), invite, request("newer", 2));

        final Snapshot snapshot = build(Collections.singletonList(saved()), cards, Filter.REQUESTS, "");

        assertEquals(Arrays.asList("invite-1", "NEWER", "OLDER"), ids(snapshot, SectionKind.REQUESTS));
        assertEquals(3, snapshot.counts.requests);
        assertEquals(Request.Kind.GROUP_INVITE, invite.kind);
        assertEquals("CD34", invite.publicKey);
        assertEquals("Book club", invite.groupName);
        // The inviter coming online is a change the card has to show.
        assertNotEquals(invite, Request.invite("invite-1", "cd34", "Book club", "Ample", true, false, "", 3));
        assertEquals(invite, Request.invite("invite-1", "CD34", "Book club", "Ample", false, false, "", 3));
        assertEquals(Request.Kind.CONTACT, request("r", 1).kind);
    }

    @Test
    public void requests_filter_keeps_cards_and_unanswered_contacts()
    {
        final List<Entry> entries = Arrays.asList(entry("pending", Reach.PENDING, 0), entry("friend", Reach.DIRECT, 0),
                                                  saved());

        final Snapshot snapshot = build(entries, Collections.singletonList(request("r", 1)), Filter.REQUESTS, "");

        assertEquals(Arrays.asList(SectionKind.REQUESTS, SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("pending"), ids(snapshot, SectionKind.CHATS));
        assertNull(snapshot.emptyState);
    }

    @Test
    public void transit_filter_keeps_rows_with_waiting_messages()
    {
        final List<Entry> entries = Arrays.asList(entry("waiting", 2), entry("clear", 0), saved());

        final Snapshot snapshot = build(entries, Collections.singletonList(request("r", 1)), Filter.TRANSIT, "");

        assertEquals(Collections.singletonList(SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("waiting"), ids(snapshot, SectionKind.CHATS));
        assertNull(snapshot.emptyState);
    }

    @Test
    public void undelivered_messages_wait_in_transit_only_while_the_person_is_away()
    {
        assertEquals(3, Reach.away(60).messagesInTransit(3));
        assertEquals(2, Reach.CONNECTING.messagesInTransit(2));
        assertEquals(1, Reach.PENDING.messagesInTransit(1));
        assertEquals(4, Reach.AWAY_LONG_AGO.messagesInTransit(4));
        assertEquals(0, Reach.DIRECT.messagesInTransit(3));
        assertEquals(0, Reach.RELAY.messagesInTransit(3));
    }

    @Test
    public void row_mark_of_a_last_text_follows_the_conversation()
    {
        assertEquals(Delivery.TRANSIT, Delivery.ofOutgoingText(false, 7L, false));
        assertEquals(Delivery.TRANSIT, Delivery.ofOutgoingText(false, -1L, true));
        assertEquals(Delivery.SENT, Delivery.ofOutgoingText(false, 7L, true));
        assertEquals(Delivery.DELIVERED, Delivery.ofOutgoingText(true, 7L, false));
        assertEquals(Delivery.DELIVERED, Delivery.ofOutgoingText(true, 7L, true));

        // Android also knows the watchdog gave up: the row keeps a clock, a receipt still wins.
        assertEquals(Delivery.TRANSIT, Delivery.ofDirectText(false, true, 7L, true));
        assertEquals(Delivery.DELIVERED, Delivery.ofDirectText(true, true, 7L, true));
        assertEquals(Delivery.SENT, Delivery.ofDirectText(false, false, 7L, true));
        assertEquals(Delivery.TRANSIT, Delivery.ofDirectText(false, false, 7L, false));
    }

    @Test
    public void favorites_filter_keeps_starred_rows_and_saved_messages()
    {
        final List<Entry> entries = Arrays.asList(favorite("star"), entry("plain", Reach.DIRECT, 0), saved());

        final Snapshot snapshot = build(entries, Collections.<Request>emptyList(), Filter.FAVORITES, "");

        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.PINNED));
        assertEquals(Collections.singletonList("star"), ids(snapshot, SectionKind.CHATS));
        assertNull(snapshot.emptyState);
    }

    @Test
    public void favorites_filter_no_longer_matches_every_row()
    {
        // The old Android list let its "Favorites" row through every filter, so no filter was ever empty.
        final List<Entry> entries = Arrays.asList(entry("a", Reach.DIRECT, 1), entry("b", Reach.away(9), 2), saved());

        final Snapshot snapshot = build(entries, Collections.<Request>emptyList(), Filter.FAVORITES, "");

        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));
        assertEquals(EmptyState.NO_FAVORITES, snapshot.emptyState);
    }

    @Test
    public void swipe_order_steps_through_the_filters_and_stops_at_the_ends()
    {
        assertEquals(Filter.ONLINE, AirModel.neighbourFilter(Filter.ALL, 1));
        assertEquals(Filter.REQUESTS, AirModel.neighbourFilter(Filter.TRANSIT, 1));
        assertNull(AirModel.neighbourFilter(Filter.FAVORITES, 1));
        assertNull(AirModel.neighbourFilter(Filter.ALL, -1));
        assertEquals(Filter.REQUESTS, AirModel.neighbourFilter(Filter.FAVORITES, -1));
        // KHANDAQ (0.2.65): everything has a pill of its own, first, and the swipe walks exactly the pills.
        // KHANDAQ (CNT-14): All, Online, In transit, Requests, Favorites (tools/chatlist-filter).
        assertEquals(Arrays.asList(Filter.ALL, Filter.ONLINE, Filter.TRANSIT, Filter.REQUESTS, Filter.FAVORITES),
                     Filter.PILLS);
        assertEquals(Filter.PILLS, Filter.SWIPE_ORDER);
        assertEquals(Filter.TRANSIT, Filter.fromName("transit"));
        assertEquals(Filter.ALL, Filter.fromName("nonsense"));
    }

    // ---- searching ----

    @Test
    public void query_matches_titles_ignoring_case_and_marks_and_hides_requests()
    {
        final List<Entry> entries = Arrays.asList(entry("a", "Zoë Adams", Reach.DIRECT), entry("b", "Bob", 0),
                                                  saved());
        final MessageHit hit = new MessageHit("m1", "b", "Bob", "zoe said hi", "");

        final Snapshot snapshot = ListBuilder.build(entries, Collections.singletonList(request("r", 1)),
                                                    Collections.singletonList(hit), Filter.ALL, "  zoe ");

        assertEquals(Arrays.asList(SectionKind.CHATS, SectionKind.MESSAGES), kinds(snapshot));
        assertEquals(Collections.singletonList("a"), ids(snapshot, SectionKind.CHATS));
        assertEquals(Collections.singletonList("m1"), ids(snapshot, SectionKind.MESSAGES));
        assertNull(snapshot.emptyState);
    }

    @Test
    public void message_hits_are_ignored_without_a_query()
    {
        final MessageHit hit = new MessageHit("m1", "b", "Bob", "", "");

        final Snapshot snapshot = ListBuilder.build(Collections.singletonList(entry("b", "Bob", 0)),
                                                    Collections.<Request>emptyList(),
                                                    Collections.singletonList(hit), Filter.ALL, " ");

        assertEquals(Collections.singletonList(SectionKind.CHATS), kinds(snapshot));
    }

    @Test
    public void highlights_cover_every_match_in_the_original_text()
    {
        assertRanges("Zoë and ZOE", "zoe", new int[]{0, 3}, new int[]{8, 11});
        // A decomposed letter keeps its mark inside the highlight.
        assertRanges("Zoë!", "zoe", new int[]{0, 4});
        assertRanges("Привет мир", "МИР",
                     new int[]{7, 10});
        assertTrue(AirModel.matchRanges("abc", "  ").isEmpty());
        assertTrue(AirModel.matchRanges("", "a").isEmpty());
        assertTrue(AirModel.matchRanges("abc", "x").isEmpty());
    }

    // ---- counts and empty states ----

    @Test
    public void counts_ignore_the_filter_and_the_query()
    {
        final List<Entry> entries = Arrays.asList(entry("a", 2), entry("b", 1), saved());
        final List<Request> requests = Arrays.asList(request("r1", 1), request("r2", 2));

        for (Filter filter : Filter.SWIPE_ORDER)
        {
            for (String query : new String[]{"", "nothing like it"})
            {
                final Snapshot snapshot = build(entries, requests, filter, query);
                assertEquals(filter + " " + query, new AirModel.Counts(2, 3), snapshot.counts);
            }
        }
    }

    @Test
    public void only_saved_messages_means_nothing_yet()
    {
        final Snapshot snapshot = build(Collections.singletonList(saved()), Collections.<Request>emptyList(),
                                        Filter.ALL, "");

        assertEquals(EmptyState.NOTHING_YET, snapshot.emptyState);
        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));
        // Unpinned, it is alone at the end, and the list is just as empty.
        final Snapshot unpinned = build(Collections.singletonList(unpinnedSaved()), Collections.<Request>emptyList(),
                                        Filter.ALL, "");
        assertEquals(EmptyState.NOTHING_YET, unpinned.emptyState);
        assertEquals(Collections.singletonList(SectionKind.SAVED), kinds(unpinned));
    }

    @Test
    public void a_request_alone_is_not_nothing()
    {
        final Snapshot snapshot = build(Collections.singletonList(saved()), Collections.singletonList(request("r", 1)),
                                        Filter.ALL, "");

        assertNull(snapshot.emptyState);
    }

    @Test
    public void empty_state_for_each_filter_and_for_the_query()
    {
        final List<Entry> entries = Arrays.asList(entry("a", 0), saved());
        final List<Request> none = Collections.emptyList();

        assertEquals(EmptyState.NO_REQUESTS, build(entries, none, Filter.REQUESTS, "").emptyState);
        assertEquals(EmptyState.NO_TRANSIT, build(entries, none, Filter.TRANSIT, "").emptyState);
        assertEquals(EmptyState.NO_FAVORITES, build(entries, none, Filter.FAVORITES, "").emptyState);
        assertEquals(EmptyState.NO_MATCH, build(entries, none, Filter.ALL, "qqq").emptyState);
        assertNull(build(entries, none, Filter.ALL, "").emptyState);
    }

    // ---- command line ----

    @Test
    public void command_line_tells_a_search_from_an_id()
    {
        final String address = "56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855D34D34D37CB5";
        final String publicKey = address.substring(0, 64);

        assertCommand(Command.Type.EMPTY, "", "");
        assertCommand(Command.Type.EMPTY, "", "  \n ");
        assertCommand(Command.Type.EMPTY, "", null);
        assertCommand(Command.Type.QUERY, "Alice", "  Alice  ");
        // Hex letters in ordinary words are still a search.
        assertCommand(Command.Type.QUERY, "cafe bead", "cafe bead");
        // A bare key has the length of a group ID: never taken for a person's ID on its own, only offered
        // as the start of one ("New contact with this ID"), and the search goes on.
        assertCommand(Command.Type.PARTIAL_ADDRESS, publicKey, publicKey);
        assertCommand(Command.Type.QUERY, address + "0", address + "0");
        // The start of an ID: 12 characters or more with a digit among them, spaces and a prefix aside.
        assertCommand(Command.Type.PARTIAL_ADDRESS, address.substring(0, 12), address.substring(0, 12).toLowerCase());
        assertCommand(Command.Type.PARTIAL_ADDRESS, address.substring(0, 16), "tox:" + address.substring(0, 4) + " "
                                                                              + address.substring(4, 16));
        assertCommand(Command.Type.QUERY, address.substring(0, 11), address.substring(0, 11));
        // Hex letters only is a name, not an ID.
        assertCommand(Command.Type.QUERY, "Abbe Cafe Bead", "Abbe Cafe Bead");

        final String pasted = address.substring(0, 30).toLowerCase() + " \n" + address.substring(30);
        assertCommand(Command.Type.CONTACT_ADDRESS, address, pasted);
        assertCommand(Command.Type.CONTACT_ADDRESS, address, "tox://" + address);
        assertCommand(Command.Type.CONTACT_ADDRESS, address, "Tox:" + address);
        assertCommand(Command.Type.CONTACT_ADDRESS, address, "​" + address + "﻿");
        assertCommand(Command.Type.CONTACT_ADDRESS, address, address);
        // Only one prefix comes off.
        assertCommand(Command.Type.QUERY, "tox:tox:" + address, "tox:tox:" + address);
    }

    @Test
    public void request_key_shows_the_first_twelve_digits_in_fours()
    {
        assertEquals("56A1 ADE4 B65B", AirModel.groupedKey("56a1ade4b65b86bcd51cc73e"));
        assertEquals("56A1 AD", AirModel.groupedKey("56A1AD"));
        assertEquals("", AirModel.groupedKey(""));
        assertEquals("", AirModel.groupedKey(null));
    }

    @Test
    public void one_card_per_person_whatever_case_the_key_arrives_in()
    {
        final Request lower = new Request("abcd", "  hello  ", "", 1);
        assertEquals("ABCD", lower.id);
        assertEquals("ABCD", lower.publicKey);
        assertEquals("hello", lower.message);
    }

    // ---- reach and network ----

    @Test
    public void friend_reach()
    {
        final long now = 1_000_000L;

        assertEquals(Reach.DIRECT, Reach.friend(AirModel.TOX_CONNECTION_UDP, 0, now, false));
        assertEquals(Reach.RELAY, Reach.friend(AirModel.TOX_CONNECTION_TCP, 0, now, false));
        assertEquals(Reach.PENDING, Reach.friend(AirModel.TOX_CONNECTION_NONE, 0, now, false));
        assertEquals(Reach.away(90), Reach.friend(AirModel.TOX_CONNECTION_NONE, now - 90, now, false));
        // A clock that runs behind never gives a negative age.
        assertEquals(Reach.away(0), Reach.friend(AirModel.TOX_CONNECTION_NONE, now + 30, now, false));
    }

    @Test
    public void friend_seen_today_is_still_linking_right_after_we_come_online()
    {
        final long now = 1_000_000L;

        assertEquals(Reach.CONNECTING, Reach.friend(AirModel.TOX_CONNECTION_NONE, now - 90, now, true));
        assertEquals(Reach.away(86400), Reach.friend(AirModel.TOX_CONNECTION_NONE, now - 86400, now, true));
        assertEquals(Reach.PENDING, Reach.friend(AirModel.TOX_CONNECTION_NONE, 0, now, true));
        assertEquals(Reach.DIRECT, Reach.friend(AirModel.TOX_CONNECTION_UDP, now - 90, now, true));
    }

    @Test
    public void a_contact_whose_request_we_accepted_never_reads_as_our_pending_request()
    {
        // QA live (F2): accepted, not online since: "waiting for reply" and "request sent" were wrong.
        final long now = 1_000_000L;

        assertEquals(Reach.away(180), Reach.acceptedRequest(now - 180, now, false));
        assertEquals(Reach.CONNECTING, Reach.acceptedRequest(now - 180, now, true));
        assertEquals(Reach.away(8 * 86400), Reach.acceptedRequest(now - 8 * 86400, now, true));
        // The time of the request is not known (accepted on a path that had no card).
        assertEquals(Reach.AWAY_LONG_AGO, Reach.acceptedRequest(0, now, false));
        assertEquals(Reach.AWAY_LONG_AGO, Reach.acceptedRequest(0, now, true));
        for (final long seen : new long[]{0L, now - 180, now, now + 30})
        {
            assertFalse(Reach.acceptedRequest(seen, now, false).kind == Reach.Kind.PENDING);
            assertFalse(Reach.acceptedRequest(seen, now, true).kind == Reach.Kind.PENDING);
        }
    }

    /** No request of theirs accepted here, no contact a profile file brought, no date of this device's own. */
    private static final long NONE = -1L;

    @Test
    public void a_contact_a_profile_file_brought_never_reads_as_our_request()
    {
        // PRS-02 (docs/DESIGN-online-badge.md 12.9, rule 3): after a restore or the import of a Tox save toxcore adds
        // every contact of the file again as one never seen, as our own request that waits for an answer looks.
        final long now = 1_000_000_000L;
        final long nowMs = now * 1000L;

        // Not seen here since: the time the file kept, in the words of 12.7.
        final Reach saved = Reach.unlinked(true, NONE, nowMs - 5 * AirPresence.DAY_MS, NONE, now, false);
        assertEquals(Reach.Kind.AWAY, saved.kind);
        assertTrue(saved.approximate);
        assertEquals(AirPresence.Word.WEEK, saved.word());
        assertFalse(saved.requestSent());
        // The file kept no time of them: away for as long as anyone can tell, and no time to show approximately.
        assertEquals(Reach.AWAY_LONG_AGO, Reach.unlinked(true, NONE, 0L, NONE, now, false));
        // Our own request the file carried is not among them: it waits for a reply, as before.
        assertEquals(Reach.PENDING, Reach.unlinked(true, NONE, NONE, NONE, now, false));
        assertTrue(Reach.unlinked(true, NONE, NONE, NONE, now, false).requestSent());
        // A request of theirs accepted on this device since: its time is this device's own.
        assertEquals(Reach.away(180), Reach.unlinked(true, (now - 180) * 1000L, nowMs - 5 * AirPresence.DAY_MS, NONE,
                                                     now, false));
        // Right after our own node comes online, one the file saw within the day is still linking: in those words too.
        final Reach linking = Reach.unlinked(true, NONE, nowMs - 3_600_000L, NONE, now, true);
        assertEquals(Reach.Kind.CONNECTING, linking.kind);
        assertTrue(linking.approximate);
        assertEquals(AirPresence.Word.RECENTLY, linking.word());

        // Messages from before (a backup of version 1 brings them), and no date of this device's own: the file's time.
        final Reach messages = Reach.unlinked(false, NONE, nowMs - 2 * AirPresence.DAY_MS, NONE, now, false);
        assertEquals(Reach.Kind.AWAY, messages.kind);
        assertTrue(messages.approximate);
        assertEquals(AirPresence.Word.RECENTLY, messages.word());
        assertEquals(Reach.AWAY_LONG_AGO, Reach.unlinked(false, NONE, NONE, NONE, now, false));
        // From their first link here on, this device's own time, exactly, whatever the file kept.
        assertEquals(Reach.away(600), Reach.unlinked(false, NONE, nowMs - 5 * AirPresence.DAY_MS, (now - 600) * 1000L,
                                                     now, false));
        assertEquals(Reach.away(600), Reach.unlinked(false, NONE, NONE, (now - 600) * 1000L, now, false));
    }

    @Test
    public void the_row_of_a_contact_a_file_brought_is_a_person_not_a_request()
    {
        final long now = 1_000_000_000L;
        final Entry saved = entry("saved-contact", Reach.unlinked(true, NONE, (now - 5 * 86_400L) * 1000L, NONE, now,
                                                                   false), 0);
        final Entry noTime = entry("no-time", Reach.unlinked(true, NONE, 0L, NONE, now, false), 0);
        final Entry ours = entry("our-request", Reach.unlinked(true, NONE, NONE, NONE, now, false), 0);
        assertEquals(AirPresence.Tile.PERSON, saved.tile());
        assertEquals(AirPresence.Tile.PERSON, noTime.tile());
        assertEquals(AirPresence.Tile.REQUEST, ours.tile());
        assertFalse(saved.presenceDot());
        final Snapshot requests = build(Arrays.asList(saved, noTime, ours), Collections.<Request>emptyList(),
                                        Filter.REQUESTS, "");
        assertEquals(Collections.singletonList("our-request"), ids(requests, SectionKind.CHATS));
    }

    @Test
    public void only_a_working_link_counts_as_live()
    {
        assertTrue(Reach.DIRECT.isLive());
        assertTrue(Reach.RELAY.isLive());
        assertTrue(Reach.group(1).isLive());
        assertFalse(Reach.group(0).isLive());
        assertFalse(Reach.away(1).isLive());
        assertFalse(Reach.PENDING.isLive());
        assertFalse(Reach.CONNECTING.isLive());
        assertFalse(Reach.LOCAL.isLive());
        assertFalse(Reach.AWAY_LONG_AGO.isLive());
    }

    @Test
    public void network_state_from_the_tox_link_and_the_device()
    {
        assertEquals(NetworkState.DIRECT, NetworkState.from(AirModel.TOX_CONNECTION_UDP, false));
        assertEquals(NetworkState.RELAY, NetworkState.from(AirModel.TOX_CONNECTION_TCP, true));
        assertEquals(NetworkState.CONNECTING, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true));
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_NONE, false));
    }

    @Test
    public void a_lost_default_network_says_offline_before_tox_notices()
    {
        // Tox still says UDP or TCP for up to its own timeouts after the network went away.
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_UDP, true, true));
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_TCP, false, true));
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true, true));
        // Back on a network, Tox's state speaks again.
        assertEquals(NetworkState.DIRECT, NetworkState.from(AirModel.TOX_CONNECTION_UDP, true, false));
        assertEquals(NetworkState.CONNECTING, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true, false));
    }

    @Test
    public void connecting_on_a_network_that_lets_nothing_through_is_restricted()
    {
        // KHANDAQ (RU 2026-11, C5): RestrictedNetworkMode says so after 3 minutes.
        assertEquals(NetworkState.RESTRICTED, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true, false, true));
        assertEquals(NetworkState.CONNECTING, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true, false, false));
        // Online, or no network at all, says what it said.
        assertEquals(NetworkState.RELAY, NetworkState.from(AirModel.TOX_CONNECTION_TCP, true, false, true));
        assertEquals(NetworkState.DIRECT, NetworkState.from(AirModel.TOX_CONNECTION_UDP, true, false, true));
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_NONE, false, false, true));
        assertEquals(NetworkState.OFFLINE, NetworkState.from(AirModel.TOX_CONNECTION_NONE, true, true, true));
    }

    @Test
    public void away_words_change_unit_at_the_same_seconds_as_on_ios()
    {
        assertAway(59, AirModel.AwayWords.Unit.JUST_NOW, 0);
        assertAway(60, AirModel.AwayWords.Unit.MINUTES, 1);
        assertAway(3599, AirModel.AwayWords.Unit.MINUTES, 59);
        assertAway(3600, AirModel.AwayWords.Unit.HOURS, 1);
        assertAway(86399, AirModel.AwayWords.Unit.HOURS, 23);
        assertAway(86400, AirModel.AwayWords.Unit.DAYS, 1);
        assertAway(86400 * 7, AirModel.AwayWords.Unit.LONG_AGO, 0);
        assertAway(Long.MAX_VALUE, AirModel.AwayWords.Unit.LONG_AGO, 0);
    }

    // ---- tiles ----

    @Test
    public void tone_is_the_same_on_every_launch_and_every_client()
    {
        // FNV-1a over the upper-cased UTF-8 bytes, then mod 6: the iOS vectors, so a person keeps one colour.
        assertEquals(1, AirModel.Tone.index(""));
        assertEquals(0, AirModel.Tone.index("A"));
        assertEquals(3, AirModel.Tone.index("abc"));
        assertEquals(3, AirModel.Tone.index("ABC"));
        assertEquals(0, AirModel.Tone.index("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE51855"));
        assertEquals(5, AirModel.Tone.index("group-chat-1"));
    }

    @Test
    public void tones_spread_over_all_six()
    {
        final Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 120; i++)
        {
            seen.add(AirModel.Tone.index("key-" + i));
        }
        assertEquals(new HashSet<>(Arrays.asList(0, 1, 2, 3, 4, 5)), seen);
        assertEquals(5, AirModel.Tone.wrap(-1));
        assertEquals(0, AirModel.Tone.wrap(6));
    }

    @Test
    public void initials_take_the_first_letters_of_two_words()
    {
        assertEquals("A‌M", AirModel.Initials.from("anna maria lopez"));
        assertEquals("B", AirModel.Initials.from("  Bob "));
        assertEquals("", AirModel.Initials.from(""));
        assertEquals("", AirModel.Initials.from(null));
        assertEquals("ع‌م", AirModel.Initials.from("علي محمد"));
        // A letter with its combining mark stays one letter.
        assertEquals("É", AirModel.Initials.from("émile"));
    }

    // ---- strings ----

    private static final String[] LOCALES = {"values", "values-ru", "values-ar", "values-zh-rCN"};
    private static final Pattern FORMAT_ARG = Pattern.compile("%(\\d+\\$)?[a-zA-Z]");
    /**
     * Glyphs the redesign keeps out of every text: dashes, the one-character ellipsis, the multiplication
     * sign, the middle dot and bullets, arrows, box drawing, blocks, geometric shapes, ballot boxes and
     * check or cross marks.
     */
    private static final Pattern FORBIDDEN = Pattern.compile(
            "[\\u2012\\u2013\\u2014\\u2015\\u2026\\u00D7\\u00B7\\u2022\\u2023\\u2043\\u2190-\\u21FF"
            + "\\u2500-\\u259F\\u25A0-\\u25FF\\u2610-\\u2612\\u2713-\\u2718\\u27F0-\\u27FF\\u2B00-\\u2BFF]");

    @Test
    public void every_air_string_exists_in_every_language_with_the_same_arguments()
    {
        final Map<String, String> english = airStrings("values");
        assertTrue("too few air strings: " + english.size(), english.size() > 40);

        for (String locale : LOCALES)
        {
            final Map<String, String> other = airStrings(locale);
            assertEquals(locale, new TreeSet<>(english.keySet()), new TreeSet<>(other.keySet()));
            for (Map.Entry<String, String> string : english.entrySet())
            {
                final String translated = other.get(string.getKey());
                assertFalse(locale + " " + string.getKey(), translated.trim().isEmpty());
                assertEquals(locale + " " + string.getKey(), formatArguments(string.getValue()),
                             formatArguments(translated));
                final Matcher forbidden = FORBIDDEN.matcher(translated);
                assertFalse(locale + " " + string.getKey() + " has a forbidden glyph", forbidden.find());
            }
        }
    }

    @Test
    public void every_air_plural_exists_in_every_language_with_an_other_form_and_the_same_arguments()
    {
        final Map<String, Map<String, String>> english = airPlurals("values");
        assertTrue("too few air plurals: " + english.size(), english.size() >= 6);

        for (String folder : LOCALES)
        {
            final Map<String, Map<String, String>> other = airPlurals(folder);
            assertEquals(folder, new TreeSet<>(english.keySet()), new TreeSet<>(other.keySet()));
            for (Map.Entry<String, Map<String, String>> plural : english.entrySet())
            {
                final Set<String> arguments = formatArguments(plural.getValue().get("other"));
                final Map<String, String> forms = other.get(plural.getKey());
                assertTrue(folder + " " + plural.getKey() + " has no other form", forms.containsKey("other"));
                for (Map.Entry<String, String> form : forms.entrySet())
                {
                    final String where = folder + " " + plural.getKey() + " " + form.getKey();
                    assertFalse(where, form.getValue().trim().isEmpty());
                    assertEquals(where, arguments, formatArguments(form.getValue()));
                    assertFalse(where + " has a forbidden glyph", FORBIDDEN.matcher(form.getValue()).find());
                }
            }
        }
    }

    // ---- Khandaq Community at the top (KHANDAQ 0.2.57, the owner's rule of 2026-11-16) ----

    @Test
    public void the_community_row_stands_first_among_the_chats_under_no_heading()
    {
        final List<Entry> entries = Arrays.asList(
                entry("live-new", Reach.DIRECT, 300),
                entry("away-old", Reach.away(7200), 10),
                community(false, 1),
                unpinnedSaved());

        final Snapshot snapshot = build(entries, Collections.<Request>emptyList(), Filter.ALL, "");

        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS, SectionKind.SAVED), kinds(snapshot));
        assertEquals(Collections.singletonList("community"), ids(snapshot, SectionKind.PINNED));
        // Neither its reach nor its last message moves it: the first line of the list is the row itself.
        assertEquals(Row.Type.ENTRY, snapshot.rows.get(0).type);
        assertEquals("community", snapshot.rows.get(0).item.entry.id);
        assertEquals(Row.Type.HEADER, snapshot.rows.get(1).type);
        assertFalse(SectionKind.PINNED.hasHeading());
        assertNotEquals(community(false, 1), community(true, 1));
    }

    @Test
    public void the_pinned_rows_stand_above_the_request_cards()
    {
        // KHANDAQ (wave 1, 30.11.2026): as in Telegram, the pinned rows are the top of the list; the cards came first.
        final Snapshot snapshot = build(Arrays.asList(entry("live", Reach.DIRECT, 300), community(false, 1)),
                                        Collections.singletonList(request("asking", 1)), Filter.ALL, "");
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.CHATS), kinds(snapshot));
        // KHANDAQ (PRS-03): Online now is the filter Online's alone; Chats whatever our own node.
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.LIVE, SectionKind.CHATS,
                                   SectionKind.SAVED, SectionKind.MESSAGES), SectionKind.ORDER);
        assertEquals(Row.Type.ENTRY, snapshot.rows.get(0).type);
        assertEquals(Row.Type.REQUEST, snapshot.rows.get(1).type);
    }

    @Test
    public void a_community_row_the_person_left_is_a_group_like_any_other()
    {
        final Snapshot snapshot = build(Arrays.asList(entry("live", Reach.DIRECT, 300), community(true, 400), saved()),
                                        Collections.<Request>emptyList(), Filter.ALL, "");
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.PINNED));
        assertEquals(Arrays.asList("community", "live"), ids(snapshot, SectionKind.CHATS));
    }

    @Test
    public void in_every_filter_and_in_search_the_community_row_does_what_saved_messages_does()
    {
        final List<Entry> entries = Arrays.asList(favorite("star"), entry("plain", Reach.away(60), 5),
                                                  entry("waiting", Reach.PENDING, 0), entry("queued", 2),
                                                  community(false, 1), saved());
        final List<Request> none = Collections.emptyList();

        // Favorites: both of them, without a star.
        Snapshot snapshot = build(entries, none, Filter.FAVORITES, "");
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS), kinds(snapshot));
        assertEquals(Arrays.asList("saved", "community"), ids(snapshot, SectionKind.PINNED));
        assertEquals(Collections.singletonList("star"), ids(snapshot, SectionKind.CHATS));

        // Requests and in transit: neither of them.
        snapshot = build(entries, none, Filter.REQUESTS, "");
        assertEquals(Collections.singletonList(SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("waiting"), ids(snapshot, SectionKind.CHATS));
        snapshot = build(entries, none, Filter.TRANSIT, "");
        assertEquals(Collections.singletonList(SectionKind.CHATS), kinds(snapshot));
        assertEquals(Collections.singletonList("queued"), ids(snapshot, SectionKind.CHATS));

        // Search: found by its name and shown on top; a query that does not name it leaves it out.
        snapshot = build(entries, none, Filter.ALL, "commun");
        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));
        snapshot = build(entries, none, Filter.ALL, "KHANDAQ");
        assertEquals(Collections.singletonList("community"), ids(snapshot, SectionKind.PINNED));
        snapshot = build(entries, none, Filter.ALL, "saved");
        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.PINNED));
    }

    @Test
    public void the_community_row_leaves_the_hints_of_an_empty_list_as_saved_messages_does()
    {
        final List<Request> none = Collections.emptyList();
        final List<Entry> fresh = Arrays.asList(community(false, 1), saved());

        Snapshot snapshot = build(fresh, none, Filter.ALL, "");
        assertEquals(EmptyState.NOTHING_YET, snapshot.emptyState);
        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));
        assertEquals(Arrays.asList("saved", "community"), ids(snapshot, SectionKind.PINNED));

        snapshot = build(fresh, none, Filter.FAVORITES, "");
        assertEquals(EmptyState.NO_FAVORITES, snapshot.emptyState);
        assertEquals(Collections.singletonList(SectionKind.PINNED), kinds(snapshot));

        // Left, it is a chat like any other.
        assertNull(build(Arrays.asList(community(true, 1), saved()), none, Filter.ALL, "").emptyState);
    }

    // ---- pinned chats and Saved Messages at the top (KHANDAQ wave 1, 30.11.2026) ----

    @Test
    public void the_pinned_stand_saved_first_then_the_chats_pinned_last_first_then_the_community()
    {
        final List<Entry> entries = Arrays.asList(
                entry("live-new", Reach.DIRECT, 900),
                pinnedChat("pinned-first", Reach.away(60), 800, 3),
                community(false, 1000),
                pinnedChat("pinned-last", Reach.DIRECT, 10, 1),
                pinnedGroup("pinned-group", 0, 2),
                saved());

        final Snapshot snapshot = build(entries, Collections.singletonList(request("asking", 1)), Filter.ALL, "");

        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.REQUESTS, SectionKind.CHATS), kinds(snapshot));
        // Neither the time of the last message nor the reach moves a pinned row: its rank does.
        assertEquals(Arrays.asList("saved", "pinned-last", "pinned-group", "pinned-first", "community"),
                     ids(snapshot, SectionKind.PINNED));
        assertEquals(Collections.singletonList("live-new"), ids(snapshot, SectionKind.CHATS));
        assertFalse(SectionKind.PINNED.hasHeading());
    }

    @Test
    public void saved_messages_unpinned_goes_back_to_its_place_at_the_end_and_pinned_comes_up_again()
    {
        final List<Request> none = Collections.emptyList();
        final Entry live = entry("live", Reach.DIRECT, 5);
        final Entry away = entry("away", Reach.away(60), 4);

        Snapshot snapshot = build(Arrays.asList(live, away, unpinnedSaved()), none, Filter.ALL, "");
        assertEquals(Arrays.asList(SectionKind.CHATS, SectionKind.SAVED), kinds(snapshot));
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.SAVED));
        assertTrue(SectionKind.SAVED.hasHeading());

        snapshot = build(Arrays.asList(live, away, unpinnedSaved().withPin(Entry.PIN_SAVED)), none, Filter.ALL, "");
        assertEquals(Arrays.asList(SectionKind.PINNED, SectionKind.CHATS), kinds(snapshot));
        assertEquals("saved", snapshot.rows.get(0).item.entry.id);
        // The same row, so the list moves it instead of replacing it; its content changed, so it binds again.
        assertEquals(itemOf(unpinnedSaved()).id(), itemOf(saved()).id());
        assertNotEquals(unpinnedSaved(), saved());
        assertEquals(unpinnedSaved(), saved().withPin(Entry.PIN_NONE));
    }

    @Test
    public void a_chat_the_person_pinned_still_needs_a_star_for_the_favorites_filter()
    {
        final List<Request> none = Collections.emptyList();
        final List<Entry> entries = Arrays.asList(pinnedChat("pinned", Reach.DIRECT, 5, 1), saved());

        Snapshot snapshot = build(entries, none, Filter.FAVORITES, "");
        assertEquals(Collections.singletonList("saved"), ids(snapshot, SectionKind.PINNED));
        assertEquals(EmptyState.NO_FAVORITES, snapshot.emptyState);

        // A pinned chat is a chat: the list is not empty with it, and the other filters go by their own rule.
        snapshot = build(entries, none, Filter.ALL, "");
        assertNull(snapshot.emptyState);
        assertEquals(Arrays.asList("saved", "pinned"), ids(snapshot, SectionKind.PINNED));
        snapshot = build(entries, none, Filter.TRANSIT, "");
        assertEquals(EmptyState.NO_TRANSIT, snapshot.emptyState);

        final Entry starred = new Entry("both", EntryKind.DIRECT, "both", Reach.DIRECT, "", PreviewStyle.MESSAGE, null,
                                        "", 1, 0, 0, true, null, 0).withPin(1);
        snapshot = build(Arrays.asList(starred, saved()), none, Filter.FAVORITES, "");
        assertEquals(Arrays.asList("saved", "both"), ids(snapshot, SectionKind.PINNED));
        assertNull(snapshot.emptyState);
    }

    @Test
    public void the_community_keeps_the_place_the_product_gives_it_and_shows_no_pin()
    {
        final Entry community = community(false, 1);
        assertSame(community, community.withPin(1));
        assertSame(community, community.withPin(Entry.PIN_NONE));
        assertEquals(Entry.PIN_PRODUCT, community.pinRank);
        assertFalse(community.showsPin());
        assertFalse(community(true, 1).pinned);

        final Entry pinned = pinnedChat("pinned", Reach.DIRECT, 1, 2);
        assertTrue(pinned.showsPin());
        assertTrue(pinned.pinMarkShows());
        assertTrue(saved().showsPin());
        assertFalse(unpinnedSaved().showsPin());
        assertFalse(entry("plain", Reach.DIRECT, 1).showsPin());
        // As in Telegram, the unread count takes the place of the pin.
        final Entry unread = new Entry("unread", EntryKind.DIRECT, "unread", Reach.DIRECT, "", PreviewStyle.MESSAGE,
                                       null, "", 1, 0, 3, false, null, 0).withPin(1);
        assertTrue(unread.showsPin());
        assertFalse(unread.pinMarkShows());
    }

    /**
     * KHANDAQ (GRP-16, docs/DESIGN-group-topics.md 12.15): what a row draws of its own beside a chat's row (the tile
     * and the lock of a row of the list of topics) goes with it through every copy, and a change of it alone draws the
     * row again, as one of its title does; any other row draws nothing of its own.
     */
    @Test
    public void what_a_row_draws_of_its_own_goes_through_every_copy_and_draws_it_again_when_it_changes()
    {
        final Entry plain = entry("lessons", "Lessons", EntryKind.GROUP);
        assertEquals("", plain.decor);
        assertSame(plain, plain.withDecor(null));
        assertSame(plain, plain.withDecor(""));
        final String book = "\uD83D\uDCDA|3|false";
        final Entry tiled = plain.withDecor(book);
        assertEquals(book, tiled.decor);
        assertSame(tiled, tiled.withDecor(book));
        for (final Entry copy : Arrays.asList(tiled.withPin(1), tiled.withPreview("Ample", AirModel.PreviewMedia.PHOTO),
                                              tiled.withBadges(new ChatBadges.Summary(1, 1, "\u2764\uFE0F", "m1", 1L,
                                                                                      0, "", 0L)),
                                              tiled.withMuted(true), tiled.withReach(Reach.DIRECT),
                                              tiled.known(NetworkState.OFFLINE)))
        {
            assertEquals(book, copy.decor);
        }
        assertTrue(tiled.sameRow(plain.withDecor(book)));
        assertEquals(tiled, plain.withDecor(book));
        assertEquals(tiled.hashCode(), plain.withDecor(book).hashCode());
        final Entry closed = tiled.withDecor("\uD83D\uDCDA|3|true");
        assertFalse(tiled.sameRow(closed));
        assertNotEquals(tiled, closed);
        assertFalse(tiled.sameRow(plain));
    }

    // ---- fixtures ----

    /** Khandaq Community's row as AirRepository.groupEntry makes it: pinned while the person is in it. */
    private static Entry community(final boolean weLeft, final long activity)
    {
        return new Entry("community", EntryKind.GROUP, KhandaqCommunity.DISPLAY_NAME, Reach.group(0), "",
                         PreviewStyle.MESSAGE, null, "", activity, 0, 0, false, null, AirModel.Tone.index("community"),
                         KhandaqCommunity.pinned(KhandaqCommunity.CHAT_ID, weLeft));
    }

    private static Snapshot build(final List<Entry> entries, final List<Request> requests, final Filter filter,
                                  final String query)
    {
        return ListBuilder.build(entries, requests, Collections.<MessageHit>emptyList(), filter, query);
    }

    private static Entry entry(final String id, final String title, final EntryKind kind, final Reach reach,
                               final long activity, final int transit, final boolean favorite)
    {
        return new Entry(id, kind, title, reach, "", PreviewStyle.MESSAGE, null, "", activity, transit, 0, favorite,
                         null, AirModel.Tone.index(id));
    }

    private static Entry entry(final String id, final Reach reach, final long activity)
    {
        return entry(id, id, EntryKind.DIRECT, reach, activity, 0, false);
    }

    private static Entry entry(final String id, final EntryKind kind, final Reach reach, final long activity)
    {
        return entry(id, id, kind, reach, activity, 0, false);
    }

    private static Entry entry(final String id, final String title, final EntryKind kind)
    {
        return entry(id, title, kind, Reach.away(3600), 0, 0, false);
    }

    private static Entry entry(final String id, final String title, final long activity)
    {
        return entry(id, title, EntryKind.DIRECT, Reach.away(3600), activity, 0, false);
    }

    private static Entry entry(final String id, final String title, final Reach reach)
    {
        return entry(id, title, EntryKind.DIRECT, reach, 0, 0, false);
    }

    private static Entry entry(final String id, final int transit)
    {
        return entry(id, id, EntryKind.DIRECT, Reach.away(3600), 0, transit, false);
    }

    private static Entry favorite(final String id)
    {
        return entry(id, id, EntryKind.DIRECT, Reach.DIRECT, 0, 0, true);
    }

    /** Saved Messages as AirRepository builds it: pinned first until the person unpins it (ChatPins). */
    private static Entry saved()
    {
        return unpinnedSaved().withPin(Entry.PIN_SAVED);
    }

    private static Entry unpinnedSaved()
    {
        return entry("saved", "Saved", EntryKind.SAVED, Reach.LOCAL, 1, 0, false);
    }

    /** A chat the person pinned, {@code rank} 1 for the one pinned last. */
    private static Entry pinnedChat(final String id, final Reach reach, final long activity, final int rank)
    {
        return entry(id, reach, activity).withPin(rank);
    }

    private static Entry pinnedGroup(final String id, final long activity, final int rank)
    {
        return entry(id, EntryKind.GROUP, Reach.group(0), activity).withPin(rank);
    }

    private static AirModel.Item itemOf(final Entry entry)
    {
        return AirModel.Item.of(entry);
    }

    private static Request request(final String id, final long date)
    {
        return new Request(id, "", "", date);
    }

    private static void assertCommand(final Command.Type type, final String value, final String raw)
    {
        final Command command = Command.parse(raw);
        assertEquals(String.valueOf(raw), type, command.type);
        assertEquals(String.valueOf(raw), value, command.value);
    }

    private static void assertRanges(final String text, final String query, final int[]... expected)
    {
        final List<int[]> ranges = AirModel.matchRanges(text, query);
        assertEquals(text, expected.length, ranges.size());
        for (int i = 0; i < expected.length; i++)
        {
            assertArrayEquals(text + " #" + i, expected[i], ranges.get(i));
        }
    }

    private static void assertAway(final long seconds, final AirModel.AwayWords.Unit unit, final long amount)
    {
        final AirModel.AwayWords words = AirModel.AwayWords.of(seconds);
        assertEquals(seconds + " s", unit, words.unit);
        assertEquals(seconds + " s", amount, words.amount);
    }

    private static List<SectionKind> kinds(final Snapshot snapshot)
    {
        final List<SectionKind> kinds = new ArrayList<>();
        for (AirModel.Section section : snapshot.sections)
        {
            kinds.add(section.kind);
        }
        return kinds;
    }

    private static List<String> ids(final Snapshot snapshot, final SectionKind kind)
    {
        final List<String> ids = new ArrayList<>();
        final AirModel.Section section = snapshot.section(kind);
        if (section == null)
        {
            return ids;
        }
        for (AirModel.Item item : section.items)
        {
            if (item.request != null)
            {
                ids.add(item.request.id);
            }
            else if (item.entry != null)
            {
                ids.add(item.entry.id);
            }
            else
            {
                ids.add(item.message.id);
            }
        }
        return ids;
    }

    private static Set<String> formatArguments(final String text)
    {
        final Set<String> out = new TreeSet<>();
        final Matcher matcher = FORMAT_ARG.matcher(text);
        while (matcher.find())
        {
            out.add(matcher.group());
        }
        return out;
    }

    /** {@code air_*} strings of one resource folder, from strings_air.xml. */
    private static Map<String, String> airStrings(final String folder)
    {
        final Map<String, String> out = new LinkedHashMap<>();
        final File file = resourceFile(folder + "/strings_air.xml");
        try
        {
            final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
            final NodeList nodes = doc.getElementsByTagName("string");
            for (int i = 0; i < nodes.getLength(); i++)
            {
                final Element string = (Element) nodes.item(i);
                final String name = string.getAttribute("name");
                if (name.startsWith("air_"))
                {
                    out.put(name, string.getTextContent());
                }
            }
        }
        catch (Exception e)
        {
            throw new AssertionError("cannot read " + file, e);
        }
        assertNotNull(out);
        return out;
    }

    /** {@code air_*} plurals of one resource folder, from strings_air.xml: name, then quantity to text. */
    private static Map<String, Map<String, String>> airPlurals(final String folder)
    {
        final Map<String, Map<String, String>> out = new LinkedHashMap<>();
        final File file = resourceFile(folder + "/strings_air.xml");
        try
        {
            final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
            final NodeList plurals = doc.getElementsByTagName("plurals");
            for (int i = 0; i < plurals.getLength(); i++)
            {
                final Element plural = (Element) plurals.item(i);
                final String name = plural.getAttribute("name");
                if (!name.startsWith("air_"))
                {
                    continue;
                }
                final Map<String, String> forms = new LinkedHashMap<>();
                final NodeList items = plural.getElementsByTagName("item");
                for (int j = 0; j < items.getLength(); j++)
                {
                    final Element item = (Element) items.item(j);
                    forms.put(item.getAttribute("quantity"), item.getTextContent());
                }
                out.put(name, forms);
            }
        }
        catch (Exception e)
        {
            throw new AssertionError("cannot read " + file, e);
        }
        return out;
    }

    private static File resourceFile(final String path)
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (String root : new String[]{"src/main/res", "app/src/main/res"})
        {
            final File f = new File(root, path);
            if (f.isFile())
            {
                return f;
            }
        }
        throw new AssertionError("res/" + path + " not found from " + new File("").getAbsolutePath());
    }
}
