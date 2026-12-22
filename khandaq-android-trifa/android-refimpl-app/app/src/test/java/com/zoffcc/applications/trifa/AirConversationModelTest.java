package com.zoffcc.applications.trifa;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

import static com.zoffcc.applications.trifa.AirConversationModel.ComposeHint;
import static com.zoffcc.applications.trifa.AirConversationModel.DayKind;
import static com.zoffcc.applications.trifa.AirConversationModel.EntryStatus;
import static com.zoffcc.applications.trifa.AirConversationModel.GroupSighting;
import static com.zoffcc.applications.trifa.AirConversationModel.LinkState;
import static com.zoffcc.applications.trifa.AirConversationModel.PresenceLine;
import static com.zoffcc.applications.trifa.AirConversationModel.RunKey;
import static com.zoffcc.applications.trifa.AirModel.Reach;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The rules of AirConversationModel.swift, case for case: the same inputs give the same answers on
 * both clients. Times are built in a fixed zone so the tests do not depend on the machine.
 */
public class AirConversationModelTest
{
    private static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    private static long at(final TimeZone zone, final int year, final int month, final int day, final int hour,
                           final int minute, final int second)
    {
        final Calendar calendar = Calendar.getInstance(zone, Locale.ROOT);
        calendar.clear();
        calendar.set(year, month - 1, day, hour, minute, second);
        return calendar.getTimeInMillis();
    }

    private static long utc(final int year, final int month, final int day, final int hour, final int minute)
    {
        return at(UTC, year, month, day, hour, minute, 0);
    }

    // ---- entry status ----

    @Test
    public void outgoing_text_status_follows_the_ios_order()
    {
        // Notes to yourself never carry a mark, whatever the rest says.
        assertEquals(EntryStatus.NONE, EntryStatus.ofOutgoingText(true, true, 5, true));
        assertEquals(EntryStatus.NONE, EntryStatus.ofOutgoingText(true, false, -1, false));
        // The receipt wins over the person's state.
        assertEquals(EntryStatus.DELIVERED, EntryStatus.ofOutgoingText(false, true, 5, false));
        assertEquals(EntryStatus.DELIVERED, EntryStatus.ofOutgoingText(false, true, -1, true));
        // Undelivered while the person is away: it waits for them, taken by toxcore or not.
        assertEquals(EntryStatus.TRANSIT, EntryStatus.ofOutgoingText(false, false, -1, false));
        assertEquals(EntryStatus.TRANSIT, EntryStatus.ofOutgoingText(false, false, 7, false));
        // The person is online: leaving now, or left.
        assertEquals(EntryStatus.SENDING, EntryStatus.ofOutgoingText(false, false, -1, true));
        // A resend toxcore refused keeps its error code as the id: still not taken, so still leaving.
        assertEquals(EntryStatus.SENDING, EntryStatus.ofOutgoingText(false, false, -3, true));
        assertEquals(EntryStatus.SENT, EntryStatus.ofOutgoingText(false, false, 7, true));
        assertEquals(EntryStatus.SENT, EntryStatus.ofOutgoingText(false, false, 0, true));
    }

    @Test
    public void a_message_the_watchdog_gave_up_on_is_failed_until_its_receipt()
    {
        assertEquals(EntryStatus.FAILED, EntryStatus.ofDirectText(false, false, true, 7, true));
        assertEquals(EntryStatus.FAILED, EntryStatus.ofDirectText(false, false, true, 7, false));
        assertEquals(EntryStatus.DELIVERED, EntryStatus.ofDirectText(false, true, true, 7, true));
        assertEquals(EntryStatus.NONE, EntryStatus.ofDirectText(true, false, true, 7, true));
        // Otherwise the iOS rule.
        assertEquals(EntryStatus.SENT, EntryStatus.ofDirectText(false, false, false, 7, true));
        assertEquals(EntryStatus.TRANSIT, EntryStatus.ofDirectText(false, false, false, -1, false));
        assertEquals(EntryStatus.SENDING, EntryStatus.ofDirectText(false, false, false, -1, true));
    }

    @Test
    public void each_status_has_its_own_shape()
    {
        assertNull(EntryStatus.NONE.iconName());
        assertEquals("clock", EntryStatus.TRANSIT.iconName());
        assertEquals("clock", EntryStatus.SENDING.iconName());
        assertEquals("check", EntryStatus.SENT.iconName());
        assertEquals("check-double", EntryStatus.DELIVERED.iconName());
        assertEquals("alert", EntryStatus.FAILED.iconName());
    }

    // ---- runs ----

    @Test
    public void a_run_breaks_on_author_day_a_gap_of_five_minutes_and_what_takes_no_part_in_runs()
    {
        final long noon = utc(2026, 11, 11, 12, 0);
        final RunKey first = new RunKey("A", noon, true);

        assertTrue(AirConversationModel.startsRun(first, null, UTC));
        assertTrue(AirConversationModel.startsRun(new RunKey("", noon + 1000L, true), first, UTC));
        assertTrue(AirConversationModel.startsRun(new RunKey("B", noon + 1000L, true), first, UTC));

        // KHANDAQ (01.12.2026, #102): less than five minutes after the one before it; five minutes start a run.
        assertFalse(AirConversationModel.startsRun(new RunKey("A", noon + 299_999L, true), first, UTC));
        assertTrue(AirConversationModel.startsRun(new RunKey("A", noon + 300_000L, true), first, UTC));
        // Counted from the last message the entry before shows: the last photo of an album, the caption of a photo.
        assertFalse(AirConversationModel.startsRun(new RunKey("A", noon + 300_000L, true), first.until(noon + 1L), UTC));
        assertEquals(noon, first.until(noon - 1000L).lastMs);

        // What stands as a run of one (a private message in a group, no confirmed author, a large emoji) neither goes on
        // with the run before it nor is gone on from. Every other kind takes part: the key knows no kinds.
        final RunKey alone = new RunKey("A", noon, false);
        assertTrue(AirConversationModel.startsRun(new RunKey("A", noon + 1000L, true), alone, UTC));
        assertTrue(AirConversationModel.startsRun(new RunKey("A", noon + 1000L, false), first, UTC));
        assertTrue(AirConversationModel.endsRun(first, new RunKey("A", noon + 1000L, false), UTC));
        // So does a service line of a group.
        assertTrue(AirConversationModel.startsRun(RunKey.line(noon + 1000L), first, UTC));
        assertTrue(AirConversationModel.startsRun(new RunKey("", noon + 2000L, true), RunKey.line(noon + 1000L), UTC));

        final RunKey lateEvening = new RunKey("A", utc(2026, 11, 10, 23, 59), true);
        assertTrue(AirConversationModel.startsRun(new RunKey("A", utc(2026, 11, 11, 0, 1), true), lateEvening, UTC));
        assertEquals("", new RunKey(null, noon, true).author);
    }

    @Test
    public void short_name_is_the_first_word()
    {
        assertEquals("Amina", AirConversationModel.shortName("  Amina Safina "));
        assertEquals("Amina", AirConversationModel.shortName("Amina"));
        assertEquals("Yusuf", AirConversationModel.shortName(" Yusuf Ali"));
        assertEquals("Omar", AirConversationModel.shortName("Omar\nIbn"));
        assertEquals("", AirConversationModel.shortName("   "));
        assertEquals("", AirConversationModel.shortName(""));
        assertEquals("", AirConversationModel.shortName(null));
        assertEquals("بلال", AirConversationModel.shortName("بلال الحبشي"));
    }

    // ---- day marks ----

    @Test
    public void day_mark_says_today_yesterday_or_the_date_with_the_year_when_it_differs()
    {
        final long now = utc(2026, 11, 11, 12, 0);
        assertEquals(DayKind.TODAY, AirConversationModel.dayKind(utc(2026, 11, 11, 0, 0), now, UTC));
        assertEquals(DayKind.TODAY, AirConversationModel.dayKind(utc(2026, 11, 11, 23, 59), now, UTC));
        assertEquals(DayKind.YESTERDAY, AirConversationModel.dayKind(utc(2026, 11, 10, 23, 59), now, UTC));
        assertEquals(DayKind.YESTERDAY, AirConversationModel.dayKind(utc(2026, 11, 10, 0, 0), now, UTC));
        assertEquals(DayKind.SAME_YEAR, AirConversationModel.dayKind(utc(2026, 11, 9, 23, 59), now, UTC));
        assertEquals(DayKind.SAME_YEAR, AirConversationModel.dayKind(utc(2026, 1, 1, 0, 0), now, UTC));
        assertEquals(DayKind.OTHER_YEAR, AirConversationModel.dayKind(utc(2025, 12, 31, 23, 0), now, UTC));
        // Yesterday across a new year.
        assertEquals(DayKind.YESTERDAY, AirConversationModel.dayKind(utc(2025, 12, 31, 10, 0),
                                                                    utc(2026, 1, 1, 9, 0), UTC));
        assertEquals("dMMMM", DayKind.SAME_YEAR.dateTemplate());
        assertEquals("dMMMMy", DayKind.OTHER_YEAR.dateTemplate());
    }

    // ---- link and presence ----

    @Test
    public void link_state_from_reach()
    {
        assertEquals(LinkState.DIRECT, LinkState.of(Reach.DIRECT));
        assertEquals(LinkState.RELAY, LinkState.of(Reach.RELAY));
        assertEquals(LinkState.NONE, LinkState.of(Reach.away(30)));
        assertEquals(LinkState.NONE, LinkState.of(Reach.PENDING));
        assertEquals(LinkState.NONE, LinkState.of(Reach.CONNECTING));
        assertEquals(LinkState.NONE, LinkState.of(Reach.LOCAL));
        assertEquals(LinkState.NONE, LinkState.of(Reach.group(3)));
        assertEquals(LinkState.NONE, LinkState.of(null));
    }

    @Test
    public void presence_line_cases()
    {
        assertEquals(PresenceLine.Kind.TYPING, PresenceLine.of(Reach.DIRECT, true).kind);
        assertEquals(PresenceLine.Kind.TYPING, PresenceLine.of(Reach.RELAY, true).kind);
        // Typing from someone who is not linked is stale: the line says when they were seen.
        assertEquals(PresenceLine.Kind.AWAY, PresenceLine.of(Reach.away(1500), true).kind);

        // KHANDAQ (task 19A, MSG-22): plain "online", with no "since" and nothing of the link.
        assertEquals(PresenceLine.Kind.ONLINE, PresenceLine.of(Reach.DIRECT, false).kind);
        assertEquals(PresenceLine.Kind.ONLINE, PresenceLine.of(Reach.RELAY, false).kind);
        assertEquals(PresenceLine.Kind.PENDING, PresenceLine.of(Reach.PENDING, false).kind);
        assertEquals(PresenceLine.Kind.CONNECTING, PresenceLine.of(Reach.CONNECTING, false).kind);
        assertEquals(PresenceLine.Kind.EMPTY, PresenceLine.of(Reach.group(4), false).kind);
        assertEquals(PresenceLine.Kind.EMPTY, PresenceLine.of(Reach.LOCAL, true).kind);
        assertEquals(PresenceLine.Kind.EMPTY, PresenceLine.of(null, false).kind);

        // awayText thresholds, as AirPresenceLine.awayText on iOS.
        assertAway(0, AirModel.AwayWords.Unit.JUST_NOW, 0);
        assertAway(59, AirModel.AwayWords.Unit.JUST_NOW, 0);
        assertAway(60, AirModel.AwayWords.Unit.MINUTES, 1);
        assertAway(1500, AirModel.AwayWords.Unit.MINUTES, 25);
        assertAway(3599, AirModel.AwayWords.Unit.MINUTES, 59);
        assertAway(3600, AirModel.AwayWords.Unit.HOURS, 1);
        assertAway(86399, AirModel.AwayWords.Unit.HOURS, 23);
        assertAway(86400, AirModel.AwayWords.Unit.DAYS, 1);
        assertAway(86400 * 7 - 1, AirModel.AwayWords.Unit.DAYS, 6);
        assertAway(86400 * 7, AirModel.AwayWords.Unit.LONG_AGO, 0);
        assertEquals(AirModel.AwayWords.Unit.LONG_AGO, PresenceLine.of(Reach.AWAY_LONG_AGO, false).away.unit);
    }

    private static void assertAway(final long seconds, final AirModel.AwayWords.Unit unit, final long amount)
    {
        final PresenceLine line = PresenceLine.of(Reach.away(seconds), false);
        assertEquals(PresenceLine.Kind.AWAY, line.kind);
        assertEquals(seconds + " s", unit, line.away.unit);
        assertEquals(seconds + " s", amount, line.away.amount);
    }

    // ---- the field ----

    @Test
    public void compose_hint_cases()
    {
        assertHint(ComposeHint.Kind.SAVED, ComposeHint.Dot.NONE, ComposeHint.make(true));
        // KHANDAQ (task 19A, MSG-22): nothing about the person under the field: the line under the name says it.
        assertHint(ComposeHint.Kind.EMPTY, ComposeHint.Dot.NONE, ComposeHint.make(false));
        assertEquals(ComposeHint.make(false), ComposeHint.make(false));
        assertFalse(ComposeHint.make(true).equals(ComposeHint.make(false)));
    }

    /**
     * UX-1 (E4): while our own node is not connected, the line speaks for it, whatever the other side's state, as
     * AirComposeHint.ownNode of iOS: connecting, or on a network that lets nothing through, "the app is connecting";
     * with no network, "this phone has no network". The dot is the one of waiting. Nothing while the node is online.
     */
    @Test
    public void compose_hint_of_our_own_node()
    {
        assertHint(ComposeHint.Kind.SELF_CONNECTING, ComposeHint.Dot.TRANSIT,
                   ComposeHint.ownNode(AirModel.NetworkState.CONNECTING));
        assertHint(ComposeHint.Kind.SELF_CONNECTING, ComposeHint.Dot.TRANSIT,
                   ComposeHint.ownNode(AirModel.NetworkState.RESTRICTED));
        assertHint(ComposeHint.Kind.SELF_OFFLINE, ComposeHint.Dot.TRANSIT,
                   ComposeHint.ownNode(AirModel.NetworkState.OFFLINE));
        assertNull(ComposeHint.ownNode(AirModel.NetworkState.DIRECT));
        assertNull(ComposeHint.ownNode(AirModel.NetworkState.RELAY));
        assertNull(ComposeHint.ownNode(null));
        // A state added later is decided here too.
        assertEquals(5, AirModel.NetworkState.values().length);
        // The line of our node is not one of the person's.
        assertFalse(ComposeHint.ownNode(AirModel.NetworkState.CONNECTING).equals(ComposeHint.make(false)));
        assertFalse(ComposeHint.ownNode(AirModel.NetworkState.OFFLINE)
                               .equals(ComposeHint.ownNode(AirModel.NetworkState.CONNECTING)));
    }

    /**
     * UX-1 (head-and-field, "Our own node is off or connecting"): our node is online directly or through a relay;
     * offline, connecting or behind a restricted network, the header says its state in place of presence. An unknown
     * state counts as online. The header and the line under the field turn together: the line speaks for our node
     * exactly while the header does.
     */
    @Test
    public void our_own_node_is_online_only_directly_or_through_a_relay()
    {
        assertTrue(AirConversationModel.nodeOnline(AirModel.NetworkState.DIRECT));
        assertTrue(AirConversationModel.nodeOnline(AirModel.NetworkState.RELAY));
        assertTrue(AirConversationModel.nodeOnline(null));
        assertFalse(AirConversationModel.nodeOnline(AirModel.NetworkState.CONNECTING));
        assertFalse(AirConversationModel.nodeOnline(AirModel.NetworkState.RESTRICTED));
        assertFalse(AirConversationModel.nodeOnline(AirModel.NetworkState.OFFLINE));
        for (final AirModel.NetworkState state : AirModel.NetworkState.values())
        {
            assertEquals(state.name(), AirConversationModel.nodeOnline(state), ComposeHint.ownNode(state) == null);
        }
    }

    /**
     * Inbox #81: a contact met in a group as a member, with no link of their own yet, is seen in the first group of
     * the chat list we are connected to in which that member is online.
     */
    @Test
    public void a_contact_not_linked_is_seen_in_the_first_group_that_shows_them()
    {
        final List<GroupSighting> groups = Arrays.asList(new GroupSighting("Not connected", false, true),
                                                         new GroupSighting("Member offline", true, false),
                                                         new GroupSighting("Family", true, true),
                                                         new GroupSighting("Work", true, true));
        // Not linked: away, never answered, or still connecting.
        assertEquals(2, AirConversationModel.groupSeenIn(Reach.away(600), groups));
        assertEquals(2, AirConversationModel.groupSeenIn(Reach.PENDING, groups));
        assertEquals(2, AirConversationModel.groupSeenIn(Reach.CONNECTING, groups));
        assertEquals(0, AirConversationModel.groupSeenIn(Reach.AWAY_LONG_AGO, groups.subList(3, 4)));
        // A link of their own, direct or through a relay: no group.
        assertEquals(-1, AirConversationModel.groupSeenIn(Reach.DIRECT, groups));
        assertEquals(-1, AirConversationModel.groupSeenIn(Reach.RELAY, groups));
        // A group we are not connected to, or in which the member is offline, does not show them.
        assertEquals(-1, AirConversationModel.groupSeenIn(Reach.away(600), groups.subList(0, 2)));
        // Met in no group.
        assertEquals(-1, AirConversationModel.groupSeenIn(Reach.away(600), Collections.<GroupSighting>emptyList()));
        assertEquals(-1, AirConversationModel.groupSeenIn(Reach.away(600), null));

        // The header: "online in «Family»" while not linked; as before once linked, or with no group.
        final PresenceLine inGroup = PresenceLine.of(Reach.away(600), false, "Family");
        assertEquals(PresenceLine.Kind.IN_GROUP, inGroup.kind);
        assertEquals("Family", inGroup.group);
        assertEquals(PresenceLine.Kind.IN_GROUP, PresenceLine.of(Reach.PENDING, false, "Family").kind);
        assertEquals(PresenceLine.Kind.IN_GROUP, PresenceLine.of(Reach.CONNECTING, true, "Family").kind);
        assertEquals(PresenceLine.Kind.ONLINE, PresenceLine.of(Reach.DIRECT, false, "Family").kind);
        assertEquals(PresenceLine.Kind.TYPING, PresenceLine.of(Reach.RELAY, true, "Family").kind);
        assertEquals(PresenceLine.Kind.AWAY, PresenceLine.of(Reach.away(600), false, "").kind);
        assertEquals(PresenceLine.Kind.AWAY, PresenceLine.of(Reach.away(600), false).kind);
        assertEquals(PresenceLine.Kind.EMPTY, PresenceLine.of(Reach.LOCAL, false, "Family").kind);
        assertEquals("", PresenceLine.of(Reach.away(600), false).group);
    }

    @Test
    public void the_groups_that_show_a_contact_are_taken_in_the_order_of_the_chat_list()
    {
        // As the list stands them: the pinned row, then the others by their last activity, whatever their presence
        // (PRS-03: before, the live groups came first).
        final List<AirModel.Entry> groups = Arrays.asList(groupRow("g:quiet", "Quiet", Reach.group(0), 900L, false),
                                                          groupRow("g:work", "Work", Reach.group(3), 100L, false),
                                                          groupRow("g:family", "Family", Reach.group(2), 300L, false),
                                                          groupRow("g:hall", "Hall", Reach.group(1), 100L, false),
                                                          groupRow("g:pinned", "Pinned", Reach.group(5), 0L, true));
        final Map<String, GroupSighting> sightings = new HashMap<>();
        sightings.put("g:quiet", new GroupSighting("Quiet", true, false));
        sightings.put("g:work", new GroupSighting("Work", true, true));
        sightings.put("g:family", new GroupSighting("Family", true, true));
        sightings.put("g:hall", new GroupSighting("Hall", true, true));
        sightings.put("g:pinned", new GroupSighting("Pinned", false, true));
        final List<GroupSighting> ordered = AirConversationModel.inListOrder(groups, sightings);
        assertEquals(Arrays.asList("Pinned", "Quiet", "Family", "Hall", "Work"), names(ordered));
        // The pinned group is not connected, and the member is not online in Quiet: the next in the list shows them.
        assertEquals("Family", ordered.get(AirConversationModel.groupSeenIn(Reach.away(600), ordered)).name);

        // A row without a sighting is left out; rows of the same activity go by name ("Hall" before "Work").
        sightings.remove("g:family");
        final List<GroupSighting> without = AirConversationModel.inListOrder(groups, sightings);
        assertEquals(Arrays.asList("Pinned", "Quiet", "Hall", "Work"), names(without));
        assertEquals("Hall", without.get(AirConversationModel.groupSeenIn(Reach.PENDING, without)).name);
        assertTrue(AirConversationModel.inListOrder(Collections.<AirModel.Entry>emptyList(), sightings).isEmpty());
    }

    private static AirModel.Entry groupRow(final String id, final String title, final Reach reach,
                                           final long activity, final boolean pinned)
    {
        return new AirModel.Entry(id, AirModel.EntryKind.GROUP, title, reach, "", AirModel.PreviewStyle.MESSAGE, null,
                                  "", activity, 0, 0, false, null, 0, pinned);
    }

    private static List<String> names(final List<GroupSighting> groups)
    {
        final List<String> names = new ArrayList<>();
        for (final GroupSighting group : groups)
        {
            names.add(group.name);
        }
        return names;
    }

    private static void assertHint(final ComposeHint.Kind kind, final ComposeHint.Dot dot, final ComposeHint hint)
    {
        assertEquals(kind, hint.kind);
        assertEquals(dot, hint.dot);
    }

    @Test
    public void length_counter_appears_with_the_last_tenth_of_room()
    {
        assertEquals(1334, AirConversationModel.COMPOSE_LIMIT_BYTES);
        assertNull(AirConversationModel.composeRemaining(0));
        assertNull(AirConversationModel.composeRemaining(1200));
        assertEquals(Integer.valueOf(133), AirConversationModel.composeRemaining(1201));
        assertEquals(Integer.valueOf(1), AirConversationModel.composeRemaining(1333));
        assertEquals(Integer.valueOf(0), AirConversationModel.composeRemaining(1334));
        assertEquals(Integer.valueOf(-66), AirConversationModel.composeRemaining(1400));
    }

    @Test
    public void a_correction_counts_against_its_own_smaller_limit()
    {
        assertEquals(1300, HelperMessageEdit.MAX_EDIT_TEXT_BYTES);
        assertNull(AirConversationModel.composeRemaining(1170, 1300));
        assertEquals(Integer.valueOf(129), AirConversationModel.composeRemaining(1171, 1300));
        assertEquals(Integer.valueOf(0), AirConversationModel.composeRemaining(1300, 1300));
        assertEquals(Integer.valueOf(-34), AirConversationModel.composeRemaining(1334, 1300));
        // The one-argument form is the same rule against the message limit.
        assertEquals(AirConversationModel.composeRemaining(1201),
                     AirConversationModel.composeRemaining(1201, AirConversationModel.COMPOSE_LIMIT_BYTES));
    }

    // ---- the tray ----

    @Test
    public void messages_leave_the_tray_in_the_order_they_waited()
    {
        final List<Long> before = Arrays.asList(5L, 3L, 9L, 4L);
        assertEquals(Arrays.asList(5L, 9L), AirConversationModel.leftTray(before, set(3L, 4L)));
        assertEquals(before, AirConversationModel.leftTray(before, Collections.<Long>emptySet()));
        assertEquals(before, AirConversationModel.leftTray(before, null));
        assertEquals(Collections.<Long>emptyList(), AirConversationModel.leftTray(before, set(3L, 4L, 5L, 9L)));
        // A message that only joined the tray now has not left it.
        assertEquals(Arrays.asList(3L), AirConversationModel.leftTray(Arrays.asList(3L), set(7L)));
        assertEquals(Collections.<Long>emptyList(), AirConversationModel.leftTray(null, set(1L)));
        assertEquals(Collections.<Long>emptyList(),
                     AirConversationModel.leftTray(Arrays.asList((Long) null), Collections.<Long>emptySet()));
    }

    // ---- the key ----

    @Test
    public void key_in_groups_of_four()
    {
        assertEquals(Arrays.asList("7F3A", "91C0", "5D2E"), AirConversationModel.keyGroups("7f3a91c05d2e"));
        assertEquals(Arrays.asList("7F3A", "91"), AirConversationModel.keyGroups(" 7f3a\n9 1 "));
        assertEquals(Arrays.asList("ABC"), AirConversationModel.keyGroups("abc"));
        assertEquals(Collections.<String>emptyList(), AirConversationModel.keyGroups(""));
        assertEquals(Collections.<String>emptyList(), AirConversationModel.keyGroups("   "));
        assertEquals(Collections.<String>emptyList(), AirConversationModel.keyGroups(null));
        assertEquals(Collections.<String>emptyList(), AirConversationModel.keyGroups("abcd", 0));
        assertEquals(Arrays.asList("AB", "CD", "E"), AirConversationModel.keyGroups("abcde", 2));

        final StringBuilder key = new StringBuilder();
        for (int i = 0; i < 64; i++)
        {
            key.append(Integer.toHexString(i % 16));
        }
        final String lines = AirConversationModel.keyLines(key.toString(), 4);
        final String[] split = lines.split("\n");
        assertEquals(4, split.length);
        assertEquals("0123 4567 89AB CDEF", split[0]);
        assertEquals("0123 4567 89AB CDEF", split[3]);
        assertEquals("0123 4567 89AB CDEF 0123", AirConversationModel.keyLines(key.substring(0, 20), 0));
        assertEquals("0123 4567\n89AB", AirConversationModel.keyLines(key.substring(0, 12), 2));
        assertEquals("", AirConversationModel.keyLines("", 4));
    }

    @Test
    public void digits_follow_the_language_of_the_numbers_around_them()
    {
        final char arabicZero = '٠';
        // A line as Arabic formats it: the hours in Arabic-Indic digits from "%d", the "24" of the translation and
        // the ":00" after each hour in 0 to 9.
        final String mixed = "آخر 24 ساعة: من ١٨:00";
        assertEquals("آخر ٢٤ ساعة: من ١٨:٠٠",
                     AirConversationModel.localDigits(mixed, arabicZero));
        assertEquals("٠١٢٣٤٥٦٧٨٩",
                     AirConversationModel.localDigits("0123456789", arabicZero));
        // Letters and digits already in the language stay; every 0 to 9 changes, so a key never goes through it.
        assertEquals("KD ٧٢F ١", AirConversationModel.localDigits("KD 72F ١", arabicZero));
        // A language that writes 0 to 9 keeps the very text, and takes back a clock the old formatter kept
        // in Arabic-Indic digits from before a switch of language.
        final String clock = "19:46";
        assertSame(clock, AirConversationModel.localDigits(clock, '0'));
        assertEquals("19:46", AirConversationModel.localDigits("١٩:٤٦", '0'));
        // Extended Arabic-Indic (Persian) digits count as digits too.
        assertEquals("٢٤", AirConversationModel.localDigits("۲۴", arabicZero));
        assertEquals("", AirConversationModel.localDigits(null, arabicZero));
        assertEquals("", AirConversationModel.localDigits("", arabicZero));
    }

    private static Set<Long> set(final Long... values)
    {
        return new HashSet<>(Arrays.asList(values));
    }
}
