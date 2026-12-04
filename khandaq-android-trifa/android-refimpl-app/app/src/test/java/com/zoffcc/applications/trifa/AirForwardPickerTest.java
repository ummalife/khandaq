package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): Forward goes to the chats chosen (AirForwardPicker): Saved Messages, people and
 * groups, without conferences and the groups left.
 * KHANDAQ (inbox #122, docs/DESIGN-forward-multi.md section 4): the rows of the picker are the chats of the list in the
 * order of the rule (Saved Messages, the pins, the latest message, then the contacts without a conversation), never by
 * presence; a group whose Send is off stays in its place, dimmed, with the words of why. The cases every client shares
 * are in ForwardTargetVectorsTest; these hold the glue round them.
 */
public class AirForwardPickerTest
{
    private static final String AMINA = AirRepository.FRIEND_PREFIX + "A1B2C3D4";
    private static final String BILAL = AirRepository.FRIEND_PREFIX + "B1B2C3D4";
    private static final String YUSUF = AirRepository.FRIEND_PREFIX + "C1B2C3D4";
    private static final String STUDY = AirRepository.GROUP_PREFIX + "5717d1";
    private static final String LESSONS = AirRepository.GROUP_PREFIX + "1e5500";
    private static final String LEFT = AirRepository.GROUP_PREFIX + "1eft00";
    private static final String OLD_CONFERENCE = AirRepository.CONFERENCE_PREFIX + "c0ffee";
    private static final String READ_ONLY = "Read only";

    /** The list of chats of a profile: in the order of Air, by presence first, as Air shows it. */
    private static List<AirModel.Entry> list()
    {
        return Arrays.asList(
                entry(BILAL, "Bilal", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 10),
                entry(AMINA, "Amina", AirModel.EntryKind.DIRECT, AirModel.Reach.away(3600), 50),
                entry(STUDY, "Study circle", AirModel.EntryKind.GROUP, AirModel.Reach.group(2), 40),
                entry(LESSONS, "Lessons", AirModel.EntryKind.GROUP, AirModel.Reach.group(5), 45),
                entry(YUSUF, "Yusuf", AirModel.EntryKind.CONTACT, AirModel.Reach.DIRECT, 0),
                entry(OLD_CONFERENCE, "Old conference", AirModel.EntryKind.GROUP, AirModel.Reach.group(1), 90),
                entry(LEFT, "Left group", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 80),
                entry(AirRepository.SAVED_ID, "Saved Messages", AirModel.EntryKind.SAVED, AirModel.Reach.LOCAL, 1)
                        .withPin(AirModel.Entry.PIN_SAVED));
    }

    @Test
    public void the_chats_of_the_list_become_the_rows_of_the_picker()
    {
        final Set<String> left = Collections.singleton(LEFT);
        final List<String> asked = new ArrayList<>();
        final List<AirForwardTargets.Chat> chats = AirForwardPicker.chatsOf(list(), left, groupId -> {
            asked.add(groupId);
            return LESSONS.endsWith(groupId) ? READ_ONLY : "";
        });
        // The groups we are in are asked whether they take a forward now, the group left is not.
        assertEquals(Arrays.asList("5717d1", "1e5500"), asked);

        final List<AirForwardTargets.Chat> rows = AirForwardTargets.rows(chats, null, "");
        // Saved Messages, then by the latest message (not by presence: Bilal is online and stands after Amina), then
        // the contacts without a conversation; no conference, no group left.
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, AMINA, LESSONS, STUDY, BILAL, YUSUF), ids(rows));
        // The read-only group stays in its place, dimmed, with its words; it takes no mark.
        final AirForwardTargets.Chat lessons = rows.get(2);
        assertTrue(lessons.dimmed());
        assertEquals(READ_ONLY, lessons.refusal);
        final List<String> chosen = new ArrayList<>();
        assertEquals(AirForwardTargets.Tap.DIMMED, AirForwardTargets.tap(chosen, lessons));
        assertTrue(chosen.isEmpty());
        // Each row keeps the row of the list it stands for: its tile and its reach.
        assertEquals("Amina", rows.get(1).entry.title);
        assertEquals(AirForwardTargets.Kind.SAVED, rows.get(0).kind);
        assertEquals(AirForwardTargets.Kind.GROUP, rows.get(3).kind);
        assertEquals(AirForwardTargets.Kind.PERSON, rows.get(5).kind);
    }

    @Test
    public void the_rows_keep_their_place_when_presence_changes()
    {
        // Bilal goes offline and Amina comes online: the order is the one of the latest message all the same.
        final List<AirModel.Entry> before = list();
        final List<AirModel.Entry> after = new ArrayList<>(before);
        after.set(0, entry(BILAL, "Bilal", AirModel.EntryKind.DIRECT, AirModel.Reach.away(60), 10));
        after.set(1, entry(AMINA, "Amina", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 50));
        final Set<String> left = Collections.singleton(LEFT);
        assertEquals(ids(AirForwardPicker.candidates(before, left, "")),
                     ids(AirForwardPicker.candidates(after, left, "")));
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, AMINA, LESSONS, STUDY, BILAL, YUSUF),
                     ids(AirForwardPicker.candidates(after, left, "")));
    }

    @Test
    public void the_pins_stand_after_saved_messages_the_one_pinned_last_first()
    {
        final List<AirModel.Entry> entries = new ArrayList<>(list());
        entries.set(0, entries.get(0).withPin(2));
        entries.set(2, entries.get(2).withPin(1));
        final String community = AirRepository.GROUP_PREFIX + KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
        entries.add(new AirModel.Entry(community, AirModel.EntryKind.GROUP, "Khandaq Community",
                                       AirModel.Reach.group(9), "", AirModel.PreviewStyle.MESSAGE, null, "", 99, 0, 0,
                                       false, null, AirModel.Tone.index(community), true));
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, STUDY, BILAL, community, AMINA, LESSONS, YUSUF),
                     ids(AirForwardPicker.candidates(entries, Collections.singleton(LEFT), null)));
    }

    @Test
    public void the_search_narrows_the_chats_by_name()
    {
        final Set<String> left = Collections.singleton(LEFT);
        assertEquals(Collections.singletonList(STUDY), ids(AirForwardPicker.candidates(list(), left, " stu")));
        // Any part of the title, case folded, in the order of the rule.
        assertEquals(Arrays.asList(AMINA, STUDY, BILAL), ids(AirForwardPicker.candidates(list(), left, "I")));
        assertEquals(Collections.singletonList(AirRepository.SAVED_ID),
                     ids(AirForwardPicker.candidates(list(), left, "saved")));
        // The group left is found by no search.
        assertTrue(AirForwardPicker.candidates(list(), left, "left").isEmpty());
        assertTrue(AirForwardPicker.candidates(list(), left, "nobody").isEmpty());
    }

    @Test
    public void a_private_message_of_a_group_is_not_forwarded_back_to_that_group()
    {
        final List<AirForwardTargets.Chat> chats = AirForwardPicker.chatsOf(list(), Collections.singleton(LEFT),
                                                                            id -> "");
        assertFalse(ids(AirForwardTargets.rows(chats, STUDY, "")).contains(STUDY));
        assertTrue(ids(AirForwardTargets.rows(chats, null, "")).contains(STUDY));
    }

    @Test
    public void the_files_of_a_long_group_send_go_to_people_only()
    {
        // KHANDAQ (task 14, docs/LARGE-FILES.md section 3): no group, so no Khandaq Community, no Saved Messages.
        final String community = AirRepository.GROUP_PREFIX + KhandaqCommunity.CHAT_ID.toLowerCase(Locale.ROOT);
        final List<AirModel.Entry> entries = Arrays.asList(
                entry(AMINA, "Amina", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 50),
                entry(STUDY, "Study circle", AirModel.EntryKind.GROUP, AirModel.Reach.group(2), 40),
                entry(community, "Khandaq Community", AirModel.EntryKind.GROUP, AirModel.Reach.group(9), 45),
                entry(BILAL, "Bilal", AirModel.EntryKind.CONTACT, AirModel.Reach.DIRECT, 10),
                entry(OLD_CONFERENCE, "Old conference", AirModel.EntryKind.GROUP, AirModel.Reach.group(1), 90),
                entry(AirRepository.FRIEND_PREFIX, "No key", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 5),
                entry(AirRepository.SAVED_ID, "Saved Messages", AirModel.EntryKind.SAVED, AirModel.Reach.LOCAL, 1));
        assertEquals(Arrays.asList(AMINA, BILAL),
                     ids(AirForwardPicker.candidates(entries, Collections.<String>emptySet(), "",
                                                     AirForwardPicker::isPerson)));
        assertEquals(Collections.singletonList(BILAL),
                     ids(AirForwardPicker.candidates(entries, Collections.<String>emptySet(), "bil",
                                                     AirForwardPicker::isPerson)));
        assertFalse(AirForwardPicker.isPerson(null));
    }

    @Test
    public void the_groups_left_are_no_place_to_forward_to()
    {
        final GroupDB study = new GroupDB();
        study.group_we_left = false;
        final GroupDB gone = new GroupDB();
        gone.group_we_left = true;
        final Map<String, AirRepository.Source> sources = new HashMap<>();
        sources.put(STUDY, new AirRepository.Source(null, study, null));
        sources.put(LEFT, new AirRepository.Source(null, gone, null));
        sources.put(AMINA, new AirRepository.Source(null, null, null));
        sources.put(BILAL, null);
        assertEquals(Collections.singleton(LEFT), AirForwardPicker.leftGroups(sources));

        // G7: the share from another app lists the chats of this picker, so the groups left are gone from it too.
        final List<AirForwardTargets.Chat> chats = AirForwardPicker.chatsOf(list(), AirForwardPicker.leftGroups(sources),
                                                                            id -> "");
        assertFalse(ids(AirForwardTargets.rows(chats, null, "")).contains(LEFT));
        assertFalse(ids(AirForwardTargets.rows(chats, null, "")).contains(OLD_CONFERENCE));
    }

    // ---- choosing (vectors: "choose") ----

    @Test
    public void a_tap_marks_a_row_and_the_bar_counts_them()
    {
        final AirForwardPicker.Choice choice = choice(null);
        final List<AirForwardTargets.Chat> rows = choice.rows();
        assertTrue(choice.marked().isEmpty());
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(rows.get(3)));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(rows.get(0)));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(rows.get(1)));
        // The bar names them in the order they were marked; Send counts them.
        assertEquals(Arrays.asList(STUDY, AirRepository.SAVED_ID, AMINA), ids(choice.marked()));
        assertEquals(AirForwardTargets.Tap.UNMARKED, choice.tap(rows.get(0)));
        assertEquals(Arrays.asList(STUDY, AMINA), ids(choice.marked()));
        // The rows stay where they were.
        assertEquals(ids(rows), ids(choice.rows()));
    }

    @Test
    public void a_dimmed_row_takes_no_mark()
    {
        final AirForwardPicker.Choice choice = choice(null);
        final AirForwardTargets.Chat lessons = choice.rows().get(2);
        assertEquals(LESSONS, lessons.id);
        assertEquals(AirForwardTargets.Tap.DIMMED, choice.tap(lessons));
        assertTrue(choice.marked().isEmpty());
    }

    @Test
    public void the_twenty_first_chat_is_refused()
    {
        final List<AirModel.Entry> many = new ArrayList<>();
        for (int i = 1; i <= AirForwardTargets.MAX_CHATS + 1; i++)
        {
            final String id = AirRepository.FRIEND_PREFIX + String.format(Locale.ROOT, "%08X", i);
            many.add(entry(id, "Person " + i, AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 1000 - i));
        }
        final AirForwardPicker.Choice choice = new AirForwardPicker.Choice(null);
        choice.fill(AirForwardPicker.chatsOf(many, Collections.<String>emptySet(), id -> ""));
        final List<AirForwardTargets.Chat> rows = choice.rows();
        for (int i = 0; i < AirForwardTargets.MAX_CHATS; i++)
        {
            assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(rows.get(i)));
        }
        assertEquals(AirForwardTargets.Tap.FULL, choice.tap(rows.get(AirForwardTargets.MAX_CHATS)));
        assertEquals(AirForwardTargets.MAX_CHATS, choice.marked().size());
        // A mark taken away makes room again.
        assertEquals(AirForwardTargets.Tap.UNMARKED, choice.tap(rows.get(0)));
        assertEquals(AirForwardTargets.Tap.MARKED, choice.tap(rows.get(AirForwardTargets.MAX_CHATS)));
    }

    @Test
    public void the_marks_stay_while_the_search_hides_them_and_go_with_their_chat()
    {
        final AirForwardPicker.Choice choice = choice(null);
        choice.tap(choice.rows().get(1));
        choice.tap(choice.rows().get(3));
        choice.search("bil");
        assertEquals(Collections.singletonList(BILAL), ids(choice.rows()));
        assertEquals(Arrays.asList(AMINA, STUDY), ids(choice.marked()));
        choice.search("");
        // The chats are taken again and Study circle was left meanwhile: its mark goes with it.
        choice.fill(AirForwardPicker.chatsOf(list(), new java.util.HashSet<>(Arrays.asList(LEFT, STUDY)), id -> ""));
        assertEquals(Collections.singletonList(AMINA), ids(choice.marked()));
        assertFalse(ids(choice.rows()).contains(STUDY));
    }

    /** The picker over {@link #list()}, with Lessons read only. */
    private static AirForwardPicker.Choice choice(final String privateOf)
    {
        final AirForwardPicker.Choice choice = new AirForwardPicker.Choice(privateOf);
        choice.fill(AirForwardPicker.chatsOf(list(), Collections.singleton(LEFT),
                                             groupId -> LESSONS.endsWith(groupId) ? READ_ONLY : ""));
        return choice;
    }

    private static AirModel.Entry entry(final String id, final String title, final AirModel.EntryKind kind,
                                        final AirModel.Reach reach, final long activity)
    {
        return new AirModel.Entry(id, kind, title, reach, "", AirModel.PreviewStyle.MESSAGE, null, "", activity, 0, 0,
                                  false, null, AirModel.Tone.index(id));
    }

    private static List<String> ids(final List<?> rows)
    {
        final List<String> ids = new ArrayList<>();
        for (final Object row : rows)
        {
            ids.add((row instanceof AirModel.Entry) ? ((AirModel.Entry) row).id : ((AirForwardTargets.Chat) row).id);
        }
        return ids;
    }
}
