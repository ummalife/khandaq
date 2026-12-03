package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (wave 1, 30.11.2026): Forward goes to the chat chosen (AirForwardPicker): Saved Messages, a person or a group,
 * and only there; the choice lists Saved Messages first, then the chats in the order of Air, narrowed by the search,
 * without conferences and the groups left.
 */
public class AirForwardPickerTest
{
    private static final String AMINA = AirRepository.FRIEND_PREFIX + "A1B2C3D4";
    private static final String BILAL = AirRepository.FRIEND_PREFIX + "B1B2C3D4";
    private static final String STUDY = AirRepository.GROUP_PREFIX + "5717d1";
    private static final String LEFT = AirRepository.GROUP_PREFIX + "1eft00";
    private static final String OLD_CONFERENCE = AirRepository.CONFERENCE_PREFIX + "c0ffee";

    @Test
    public void the_text_goes_to_the_chat_chosen_and_nowhere_else()
    {
        final Recorder sink = new Recorder();
        assertTrue(AirForwardPicker.send(BILAL, text("Forwarded from Amina\nsalam"), sink));
        assertEquals(Collections.singletonList("friend B1B2C3D4: Forwarded from Amina\nsalam"), sink.sent);

        sink.sent.clear();
        assertTrue(AirForwardPicker.send(STUDY, text("the notes"), sink));
        assertEquals(Collections.singletonList("group 5717d1: the notes"), sink.sent);

        sink.sent.clear();
        assertTrue(AirForwardPicker.send(AirRepository.SAVED_ID, text("keep"), sink));
        assertEquals(Collections.singletonList("saved: keep"), sink.sent);
    }

    @Test
    public void people_get_the_text_written_for_people_and_saved_messages_the_one_kept_here()
    {
        final FavoritesChatHelper.ForwardText text = new FavoritesChatHelper.ForwardText("kept here", "for people");
        final Recorder sink = new Recorder();
        assertTrue(AirForwardPicker.send(BILAL, text, sink));
        assertTrue(AirForwardPicker.send(STUDY, text, sink));
        assertTrue(AirForwardPicker.send(AirRepository.SAVED_ID, text, sink));
        assertEquals(Arrays.asList("friend B1B2C3D4: for people", "group 5717d1: for people", "saved: kept here"),
                     sink.sent);
    }

    @Test
    public void nothing_is_sent_without_text_or_to_a_row_that_is_no_chat_of_today()
    {
        final Recorder sink = new Recorder();
        assertFalse(AirForwardPicker.send(OLD_CONFERENCE, text("text"), sink));
        assertFalse(AirForwardPicker.send(AirRepository.FRIEND_PREFIX, text("text"), sink));
        assertFalse(AirForwardPicker.send(AirRepository.GROUP_PREFIX, text("text"), sink));
        assertFalse(AirForwardPicker.send("request:A1", text("text"), sink));
        assertFalse(AirForwardPicker.send(null, text("text"), sink));
        assertFalse(AirForwardPicker.send(AMINA, text(""), sink));
        assertFalse(AirForwardPicker.send(AMINA, text("  \n"), sink));
        assertFalse(AirForwardPicker.send(AMINA, FavoritesChatHelper.ForwardText.NONE, sink));
        assertFalse(AirForwardPicker.send(AMINA, null, sink));
        assertTrue(sink.sent.isEmpty());
    }

    @Test
    public void saved_messages_stands_first_then_the_chats_as_air_orders_them()
    {
        final List<AirModel.Entry> entries = Arrays.asList(
                entry(AMINA, "Amina", AirModel.EntryKind.DIRECT, AirModel.Reach.away(3600), 50),
                entry(STUDY, "Study circle", AirModel.EntryKind.GROUP, AirModel.Reach.group(2), 40),
                entry(BILAL, "Bilal", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 10),
                entry(OLD_CONFERENCE, "Old conference", AirModel.EntryKind.GROUP, AirModel.Reach.group(1), 90),
                entry(LEFT, "Left group", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 80),
                entry(AirRepository.SAVED_ID, "Saved Messages", AirModel.EntryKind.SAVED, AirModel.Reach.LOCAL, 1)
                        .withPin(AirModel.Entry.PIN_SAVED));
        final Set<String> left = Collections.singleton(LEFT);

        // Pinned, then online, then away, as in Air; Saved Messages first whatever its pin.
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, STUDY, BILAL, AMINA),
                     ids(AirForwardPicker.candidates(entries, left, "")));
        final List<AirModel.Entry> pinnedAmina = new ArrayList<>(entries);
        pinnedAmina.set(0, entries.get(0).withPin(1));
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, AMINA, STUDY, BILAL),
                     ids(AirForwardPicker.candidates(pinnedAmina, left, null)));
        // Not pinned, Saved Messages still stands first.
        final List<AirModel.Entry> unpinnedSaved = new ArrayList<>(entries);
        unpinnedSaved.set(5, entry(AirRepository.SAVED_ID, "Saved Messages", AirModel.EntryKind.SAVED,
                                   AirModel.Reach.LOCAL, 1));
        assertEquals(Arrays.asList(AirRepository.SAVED_ID, STUDY, BILAL, AMINA),
                     ids(AirForwardPicker.candidates(unpinnedSaved, left, "")));
    }

    @Test
    public void the_search_narrows_the_chats_by_name()
    {
        final List<AirModel.Entry> entries = Arrays.asList(
                entry(AMINA, "Amina", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 50),
                entry(STUDY, "Study circle", AirModel.EntryKind.GROUP, AirModel.Reach.group(2), 40),
                entry(BILAL, "Bilal", AirModel.EntryKind.DIRECT, AirModel.Reach.DIRECT, 10),
                entry(LEFT, "Study, the old one", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 80),
                entry(AirRepository.SAVED_ID, "Saved Messages", AirModel.EntryKind.SAVED, AirModel.Reach.LOCAL, 1));
        final Set<String> left = Collections.singleton(LEFT);

        assertEquals(Collections.singletonList(STUDY), ids(AirForwardPicker.candidates(entries, left, " stu")));
        // Online, newest first, as in Air.
        assertEquals(Arrays.asList(AMINA, STUDY, BILAL), ids(AirForwardPicker.candidates(entries, left, "I")));
        assertEquals(Collections.singletonList(AirRepository.SAVED_ID),
                     ids(AirForwardPicker.candidates(entries, left, "saved")));
        assertTrue(AirForwardPicker.candidates(entries, left, "nobody").isEmpty());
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

        final Set<String> excluded = new HashSet<>(Collections.singleton(LEFT));
        assertFalse(AirForwardPicker.takesForward(
                entry(LEFT, "Left", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 1), excluded));
        assertTrue(AirForwardPicker.takesForward(
                entry(STUDY, "Study", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 1), excluded));
        assertFalse(AirForwardPicker.takesForward(
                entry(OLD_CONFERENCE, "Old", AirModel.EntryKind.GROUP, AirModel.Reach.group(0), 1), excluded));
        assertFalse(AirForwardPicker.takesForward(null, excluded));
    }

    private static AirModel.Entry entry(final String id, final String title, final AirModel.EntryKind kind,
                                        final AirModel.Reach reach, final long activity)
    {
        return new AirModel.Entry(id, kind, title, reach, "", AirModel.PreviewStyle.MESSAGE, null, "", activity, 0, 0,
                                  false, null, AirModel.Tone.index(id));
    }

    private static List<String> ids(final List<AirModel.Entry> entries)
    {
        final List<String> ids = new ArrayList<>();
        for (final AirModel.Entry entry : entries)
        {
            ids.add(entry.id);
        }
        return ids;
    }

    /** The same words for Saved Messages and for people. */
    private static FavoritesChatHelper.ForwardText text(final String words)
    {
        return new FavoritesChatHelper.ForwardText(words, words);
    }

    /** What would have been sent, and where. */
    private static final class Recorder implements AirForwardPicker.Sink
    {
        final List<String> sent = new ArrayList<>();

        @Override
        public void toSaved(final String text)
        {
            sent.add("saved: " + text);
        }

        @Override
        public void toFriend(final String publicKey, final String text)
        {
            sent.add("friend " + publicKey + ": " + text);
        }

        @Override
        public void toGroup(final String groupId, final String text)
        {
            sent.add("group " + groupId + ": " + text);
        }
    }
}
