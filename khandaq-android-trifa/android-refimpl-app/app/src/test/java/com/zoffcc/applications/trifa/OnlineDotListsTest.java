package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.ListUpdateCallback;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.trifa.AirGroupModel.InviteCandidate;
import com.zoffcc.applications.trifa.AirGroupModel.Member;
import com.zoffcc.applications.trifa.AirModel.Entry;
import com.zoffcc.applications.trifa.AirModel.EntryKind;
import com.zoffcc.applications.trifa.AirModel.NetworkState;
import com.zoffcc.applications.trifa.AirModel.PreviewStyle;
import com.zoffcc.applications.trifa.AirModel.Reach;
import com.zoffcc.applications.trifa.AirModel.Row;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRS-01, inbox #127, docs/DESIGN-online-badge.md sections 3 and 4): the online dot wherever people are listed
 * or chosen: who has it, who never does, what a screen reader hears of it, and what it costs: one person coming online
 * draws that person's row and no other, beyond what the sections of the chat list move. Android rows built in the JVM,
 * with the design's measures and colours from their sources (BubbleTokens); not a device.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w360dp-h740dp-xhdpi")
public class OnlineDotListsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String AMINA = "A1".repeat(32);
    private static final String BILAL = "B2".repeat(32);
    private static final String CARIM = "C3".repeat(32);
    private static final String DAWUD = "E5".repeat(32);
    private static final String ME = "D4".repeat(32);
    private static final long NOW = 1_797_800_000_000L;

    private Context context;

    @Before
    public void open()
    {
        context = withWords(BubbleTokens.context(ApplicationProvider.getApplicationContext(), 1f));
    }

    // ---- the rule ----

    @Test
    public void a_person_or_a_member_has_the_dot_while_they_and_our_node_are_online_and_nothing_else_does()
    {
        for (final AirPresence.Tile tile : AirPresence.Tile.values())
        {
            final boolean someone = tile == AirPresence.Tile.PERSON || tile == AirPresence.Tile.MEMBER;
            assertEquals(tile.name(), someone, AirPresence.dot(tile, true, true, false));
            assertFalse(tile + " offline", AirPresence.dot(tile, false, true, false));
            assertFalse(tile + " with our node offline", AirPresence.dot(tile, true, false, false));
            assertFalse(tile.name(), AirPresence.dot(tile, false, false, false));
            assertFalse(tile + " approximate", AirPresence.dot(tile, true, true, true));
        }
    }

    @Test
    public void a_row_of_the_chat_list_stands_for_a_person_a_group_or_something_of_ours()
    {
        assertEquals(AirPresence.Tile.PERSON, entry(AMINA, EntryKind.DIRECT, Reach.DIRECT).tile());
        assertEquals(AirPresence.Tile.PERSON, entry(AMINA, EntryKind.CONTACT, Reach.away(60)).tile());
        assertEquals(AirPresence.Tile.REQUEST, entry(AMINA, EntryKind.CONTACT, Reach.PENDING).tile());
        assertEquals(AirPresence.Tile.GROUP, group("ab", Reach.group(4)).tile());
        assertEquals(AirPresence.Tile.COMMUNITY, group("ab", Reach.group(4)).withPin(Entry.PIN_PRODUCT).tile());
        assertEquals(AirPresence.Tile.SAVED, saved().tile());
    }

    // ---- what a list knows of a contact ----

    @Test
    public void a_list_opened_over_a_conversation_says_what_it_came_with_until_the_first_read()
    {
        final AirContactReach unread = AirContactReach.unread(NetworkState.DIRECT);
        assertNull(unread.of(AMINA));
        assertEquals(Reach.DIRECT, unread.now(AMINA, Reach.DIRECT));
        assertEquals(Reach.away(500), unread.now(AMINA, Reach.away(500)));
        assertEquals(Reach.DIRECT, unread.shown(entry(AMINA, EntryKind.DIRECT, Reach.DIRECT)).reach);

        final AirContactReach read = online(NetworkState.DIRECT, AMINA);
        assertEquals("whatever it was opened with", Reach.DIRECT, read.now(AMINA, Reach.away(500)));
        assertEquals("by the key in any case", Reach.DIRECT, read.now(AMINA.toLowerCase(Locale.ROOT), Reach.away(5)));
        assertEquals("a contact removed since", Reach.AWAY_LONG_AGO, read.now(BILAL, Reach.DIRECT));
        assertEquals(Reach.AWAY_LONG_AGO, read.now(null, Reach.DIRECT));
        assertEquals(Reach.DIRECT, read.shown(entry(AMINA, EntryKind.DIRECT, Reach.away(500))).reach);
        assertEquals(Reach.AWAY_LONG_AGO, read.shown(entry(BILAL, EntryKind.DIRECT, Reach.DIRECT)).reach);
        // A group is no contact: its count stays while our node is online.
        assertEquals(Reach.group(3), read.shown(group("ab", Reach.group(3))).reach);
    }

    @Test
    public void with_our_node_offline_no_list_knows_anybody_online()
    {
        for (final NetworkState own : new NetworkState[]{NetworkState.OFFLINE, NetworkState.CONNECTING,
                                                         NetworkState.RESTRICTED})
        {
            for (final AirContactReach now : new AirContactReach[]{AirContactReach.unread(own), online(own, AMINA)})
            {
                assertFalse(own.name(), now.known());
                assertFalse(own.name(), now.now(AMINA, Reach.DIRECT).showsOnline());
                assertFalse(own.name(), now.shown(entry(AMINA, EntryKind.DIRECT, Reach.DIRECT)).presenceDot());
                assertEquals(own.name(), Reach.OWN_NODE, now.shown(group("ab", Reach.group(3))).reach);
            }
        }
    }

    // ---- the same words, the same row ----

    @Test
    public void the_seconds_since_somebody_was_seen_change_no_row_until_the_words_change()
    {
        assertTrue(Reach.away(300).reads(Reach.away(359)));
        assertFalse("the next minute", Reach.away(300).reads(Reach.away(360)));
        assertTrue(Reach.away(7_200).reads(Reach.away(7_300)));
        assertFalse(Reach.DIRECT.reads(Reach.away(0)));
        assertFalse("said as online, relay", Reach.DIRECT.reads(Reach.RELAY));
        assertTrue(Reach.DIRECT.reads(Reach.DIRECT));
        assertFalse(Reach.group(3).reads(Reach.group(4)));
        assertFalse(Reach.DIRECT.reads(null));

        final Entry seen = entry(AMINA, EntryKind.DIRECT, Reach.away(300));
        assertTrue(seen.sameRow(entry(AMINA, EntryKind.DIRECT, Reach.away(301))));
        assertFalse("not equal all the same", seen.equals(entry(AMINA, EntryKind.DIRECT, Reach.away(301))));
        assertFalse(seen.sameRow(entry(AMINA, EntryKind.DIRECT, Reach.DIRECT)));
        assertFalse("another message", seen.sameRow(entry(AMINA, EntryKind.DIRECT, Reach.away(300), 5L)));
        assertFalse(seen.sameRow(null));
    }

    // ---- the cost: the chat list and Contacts ----

    /**
     * KHANDAQ (PRS-03, O5, the owner's task 36; docs/DESIGN-online-badge.md section 4): the list operations a change of
     * presence costs in All. Until 22.12.2026 Bilal's row moved over to Online now, and the two headings counted again.
     */
    @Test
    public void in_the_chat_list_one_person_coming_online_draws_one_row_and_moves_none()
    {
        // Amina is online; Bilal comes online; Carim and five more were last seen a second longer ago than before.
        final List<Entry> before = new ArrayList<>(Arrays.asList(
                entry(AMINA, EntryKind.DIRECT, Reach.DIRECT, 9L), entry(BILAL, EntryKind.DIRECT, Reach.away(400), 8L),
                entry(CARIM, EntryKind.DIRECT, Reach.away(7_201), 7L), group("ab", Reach.group(3))));
        final List<Entry> after = new ArrayList<>(Arrays.asList(
                before.get(0), entry(BILAL, EntryKind.DIRECT, Reach.DIRECT, 8L),
                entry(CARIM, EntryKind.DIRECT, Reach.away(7_202), 7L), group("ab", Reach.group(3))));
        for (int i = 0; i < 5; i++)
        {
            final String key = String.format(Locale.ROOT, "%064X", 0xE0 + i);
            before.add(entry(key, EntryKind.DIRECT, Reach.away(610 + i), i));
            after.add(entry(key, EntryKind.DIRECT, Reach.away(611 + i), i));
        }
        assertEquals(ids(chatRows(before)), ids(chatRows(after)));
        final Changes changes = new Changes(chatRows(before));
        DiffUtil.calculateDiff(diff(chatRows(before), chatRows(after))).dispatchUpdatesTo(changes);
        assertEquals("nobody came or went", 0, changes.cameOrWent);
        assertEquals("no row moves", 0, changes.moves);
        assertEquals(Collections.singletonList(AirRepository.FRIEND_PREFIX + BILAL), changes.rows());
        assertEquals("the heading of Chats counts the same rows", 0, changes.headings());
        // And going away again: the same one row, nothing else.
        final Changes back = new Changes(chatRows(after));
        DiffUtil.calculateDiff(diff(chatRows(after), chatRows(before))).dispatchUpdatesTo(back);
        assertEquals(Collections.singletonList(AirRepository.FRIEND_PREFIX + BILAL), back.rows());
        assertEquals(0, back.moves + back.cameOrWent + back.headings());

        // The same read again: nothing is drawn.
        final Changes none = new Changes(chatRows(after));
        DiffUtil.calculateDiff(diff(chatRows(after), chatRows(new ArrayList<>(after)))).dispatchUpdatesTo(none);
        assertEquals(Collections.emptyList(), none.drawn);
        assertEquals(0, none.moves + none.cameOrWent);
    }

    /**
     * KHANDAQ (PRS-03, the owner's task 36): our own node coming online, the contacts' dots shown together
     * (AirPresenceSettling): the rows whose tile takes the dot are drawn again where they stand; no row moves, none
     * comes or goes, and the heading stays. Our node going off again is the same in reverse.
     */
    @Test
    public void our_node_coming_online_draws_the_dots_in_place_and_moves_no_row()
    {
        final List<Entry> seen = Arrays.asList(entry(AMINA, EntryKind.DIRECT, Reach.DIRECT, 9L),
                                               entry(BILAL, EntryKind.DIRECT, Reach.away(400), 8L),
                                               entry(CARIM, EntryKind.CONTACT, Reach.RELAY, 0L),
                                               group("ab", Reach.group(3)), saved());
        final List<Entry> before = new ArrayList<>();
        final List<Entry> after = new ArrayList<>();
        for (final Entry entry : seen)
        {
            before.add(entry.known(NetworkState.CONNECTING));
            after.add(entry.known(NetworkState.DIRECT));
        }
        final List<Row> held = AirModel.ListBuilder.build(before, Collections.emptyList(), Collections.emptyList(),
                                                          AirModel.Filter.ALL, "", NetworkState.CONNECTING).rows;
        final List<Row> shown = AirModel.ListBuilder.build(after, Collections.emptyList(), Collections.emptyList(),
                                                           AirModel.Filter.ALL, "", NetworkState.DIRECT).rows;
        assertEquals(ids(held), ids(shown));
        final Changes changes = new Changes(held);
        DiffUtil.calculateDiff(diff(held, shown)).dispatchUpdatesTo(changes);
        assertEquals(0, changes.moves + changes.cameOrWent + changes.headings());
        assertTrue(changes.rows().containsAll(Arrays.asList(AirRepository.FRIEND_PREFIX + AMINA,
                                                            AirRepository.FRIEND_PREFIX + CARIM)));
        assertFalse("Saved Messages says nothing of presence", changes.drawn.contains(AirRepository.SAVED_ID));
        final Changes off = new Changes(shown);
        DiffUtil.calculateDiff(diff(shown, held)).dispatchUpdatesTo(off);
        assertEquals(0, off.moves + off.cameOrWent + off.headings());
    }

    /**
     * KHANDAQ (PRS-03, the owner's task 36): 200 rounds of people, members of groups and our own node coming and
     * going at random, a few at a time, in All and in Favorites. No round moves a row, inserts or deletes one, or draws
     * a heading again; it draws only the rows whose presence changed.
     */
    @Test
    public void in_all_and_favorites_no_change_of_presence_moves_a_row()
    {
        final java.util.Random random = new java.util.Random(36L);
        final Reach[] people = {Reach.DIRECT, Reach.RELAY, Reach.away(90), Reach.away(4_000), Reach.AWAY_LONG_AGO,
                                Reach.CONNECTING, Reach.PENDING};
        final List<Entry> seen = new ArrayList<>();
        for (int i = 0; i < 14; i++)
        {
            final String key = String.format(Locale.ROOT, "%064X", 0x100 + i);
            seen.add(new Entry(AirRepository.FRIEND_PREFIX + key, i % 5 == 4 ? EntryKind.CONTACT : EntryKind.DIRECT,
                               "Person " + i, people[random.nextInt(people.length)], "", PreviewStyle.MESSAGE, null, "",
                               random.nextInt(4), 0, 0, i % 3 == 0, null, AirModel.Tone.index(key)));
        }
        for (int i = 0; i < 3; i++)
        {
            seen.add(new Entry(AirRepository.GROUP_PREFIX + "g" + i, EntryKind.GROUP, "Group " + i,
                               Reach.group(random.nextInt(3)), "", PreviewStyle.MESSAGE, null, "", random.nextInt(4), 0,
                               0, i == 1, null, AirModel.Tone.index("g" + i)));
        }
        seen.add(saved());
        NetworkState own = NetworkState.DIRECT;
        for (int round = 0; round < 200; round++)
        {
            final List<Entry> next = new ArrayList<>(seen);
            final Set<String> changed = new HashSet<>();
            for (int n = 1 + random.nextInt(3); n > 0; n--)
            {
                final int i = random.nextInt(next.size() - 1);
                final Entry was = next.get(i);
                final Reach reach = was.kind == EntryKind.GROUP ? Reach.group(random.nextInt(4))
                                                                : people[random.nextInt(people.length)];
                next.set(i, new Entry(was.id, was.kind, was.title, reach, "", PreviewStyle.MESSAGE, null, "",
                                      was.activity, 0, 0, was.isFavorite, null, was.tone));
                changed.add(was.id);
            }
            final NetworkState ownNext = random.nextInt(10) == 0 ? (own.isOnline() ? NetworkState.CONNECTING
                                                                                    : NetworkState.RELAY) : own;
            for (final AirModel.Filter filter : Arrays.asList(AirModel.Filter.ALL, AirModel.Filter.FAVORITES))
            {
                final List<Row> before = rows(seen, own, filter);
                final List<Row> after = rows(next, ownNext, filter);
                final String where = "round " + round + ", " + filter;
                assertEquals(where, ids(before), ids(after));
                final Changes changes = new Changes(before);
                DiffUtil.calculateDiff(diff(before, after)).dispatchUpdatesTo(changes);
                assertEquals(where, 0, changes.moves + changes.cameOrWent + changes.headings());
                if (ownNext == own)
                {
                    for (final String id : changes.rows())
                    {
                        assertTrue(where + ": " + id, changed.contains(id));
                    }
                }
            }
            seen.clear();
            seen.addAll(next);
            own = ownNext;
        }
    }

    private static List<Row> rows(final List<Entry> entries, final NetworkState own, final AirModel.Filter filter)
    {
        final List<Entry> known = new ArrayList<>();
        for (final Entry entry : entries)
        {
            known.add(entry.known(own));
        }
        return AirModel.ListBuilder.build(known, Collections.emptyList(), Collections.emptyList(), filter, "",
                                          own).rows;
    }

    private static List<String> ids(final List<Row> rows)
    {
        final List<String> ids = new ArrayList<>();
        for (final Row row : rows)
        {
            ids.add(row.id());
        }
        return ids;
    }

    @Test
    public void in_contacts_one_person_coming_online_draws_one_row_and_moves_none()
    {
        final List<Entry> before = Arrays.asList(entry(AMINA, EntryKind.DIRECT, Reach.away(61)),
                                                 entry(BILAL, EntryKind.CONTACT, Reach.away(3_700)),
                                                 entry(CARIM, EntryKind.DIRECT, Reach.DIRECT));
        final List<Entry> after = Arrays.asList(entry(AMINA, EntryKind.DIRECT, Reach.away(62)),
                                                entry(BILAL, EntryKind.CONTACT, Reach.RELAY),
                                                entry(CARIM, EntryKind.DIRECT, Reach.DIRECT));
        final Changes changes = new Changes(before);
        AirAdapter.rowChanges(before, after).dispatchUpdatesTo(changes);
        assertEquals(Collections.singletonList(AirRepository.FRIEND_PREFIX + BILAL), changes.rows());
        assertEquals(0, changes.moves + changes.cameOrWent);
        // The page draws by it, and never the whole list again.
        final String page = ChatPinsTest.read(JAVA + "AirContactsPage.java");
        final String set = ChatPinsTest.bare(ChatPinsTest.body(page, "void set(final List<AirModel.Entry> next,"));
        assertTrue(set.contains("AirAdapter.rowChanges(before,next).dispatchUpdatesTo(this);"));
        assertFalse(set.contains("notifyDataSetChanged"));
        assertTrue(ChatPinsTest.bare(page).contains("list.setItemAnimator(null);"));
    }

    // ---- Forward ----

    @Test
    public void forward_draws_the_dot_on_people_online_and_says_it_once()
    {
        final AirForwardPicker.Rows rows = new AirForwardPicker.Rows(true, new ArrayList<>());
        rows.set(chats(entry(AMINA, EntryKind.DIRECT, Reach.DIRECT), entry(BILAL, EntryKind.CONTACT, Reach.RELAY),
                        entry(CARIM, EntryKind.DIRECT, Reach.away(61)), group("ab", Reach.group(3)),
                        entry(ME, EntryKind.CONTACT, Reach.PENDING), saved()));
        final RecyclerView list = list(rows);
        assertEquals(Arrays.asList(true, true, false, false, false, false), dots(list));
        assertEquals("Amina, " + words(R.string.air_reach_live), spoken(list, 0));
        assertEquals("Bilal, " + words(R.string.air_reach_relay), spoken(list, 1));
        assertEquals("the group's own words, no dot", "Group ab, " + words(R.string.air_reach_group_online),
                     spoken(list, 3));
        assertEquals("Saved", spoken(list, 5));
    }

    @Test
    public void in_forward_one_person_coming_online_draws_their_row_in_its_place()
    {
        final AirForwardPicker.Rows rows = new AirForwardPicker.Rows(true, new ArrayList<>());
        rows.set(chats(entry(AMINA, EntryKind.DIRECT, Reach.away(200)), entry(BILAL, EntryKind.DIRECT, Reach.away(400)),
                        entry(CARIM, EntryKind.DIRECT, Reach.DIRECT), group("ab", Reach.group(3))));
        final RecyclerView list = list(rows);
        final List<Integer> drawn = watch(rows);
        rows.showReach(seen(200, 400, -1));
        assertEquals("the first read finds what the list came with", Collections.emptyList(), drawn);

        final View bilal = list.getChildAt(1);
        rows.showReach(seen(201, -1, -1));
        layout(list);
        assertEquals(Collections.singletonList(1), drawn);
        assertSame("the row that stood", bilal, list.getChildAt(1));
        assertEquals(Arrays.asList(false, true, true, false), dots(list));
        assertEquals("Bilal, " + words(R.string.air_reach_live), spoken(list, 1));

        // Our own node goes offline: every row that said something of presence says nothing of it now.
        drawn.clear();
        rows.showReach(AirContactReach.unread(NetworkState.OFFLINE));
        layout(list);
        assertEquals(Arrays.asList(0, 1, 2, 3), drawn);
        assertEquals(Arrays.asList(false, false, false, false), dots(list));
        assertEquals("Bilal", spoken(list, 1));
        assertEquals("Group ab", spoken(list, 3));
    }

    @Test
    public void a_person_who_takes_no_forward_now_is_still_said_to_be_online()
    {
        final Entry online = entry(AMINA, EntryKind.DIRECT, Reach.DIRECT);
        final AirForwardPicker.Rows rows = new AirForwardPicker.Rows(true, new ArrayList<>());
        rows.set(Collections.singletonList(
                new AirForwardTargets.Chat(online.id, AirForwardTargets.Kind.PERSON, "Amina", false, -1, 0L, "Not now",
                                           AirForwardTargets.Gone.NONE, online)));
        final RecyclerView list = list(rows);
        assertEquals(Collections.singletonList(true), dots(list));
        assertEquals("Amina, Not now, " + words(R.string.air_reach_live), spoken(list, 0));
    }

    @Test
    public void the_picker_follows_the_presence_only_while_it_shows()
    {
        final String list = ChatPinsTest.bare(ChatPinsTest.body(ChatPinsTest.read(JAVA + "AirForwardPicker.java"),
                                                                "private static RecyclerView list("));
        assertTrue(list.contains("rows.showReach(AirContactReach.unread(AirNetworkActivity.stateNow()));"));
        assertTrue(list.contains("publicvoidonViewAttachedToWindow(@NonNullfinalViewview){"
                                 + "AirRepository.watchReach(follow);}"));
        assertTrue(list.contains("publicvoidonViewDetachedFromWindow(@NonNullfinalViewview){"
                                 + "AirRepository.unwatchReach(follow);}"));
    }

    // ---- the members of a group ----

    @Test
    public void a_member_online_has_the_dot_on_the_tile_and_you_never_do()
    {
        final AirMemberRows rows = new AirMemberRows(context, member -> {
        });
        assertEquals(4, rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L),
                                        member(BILAL, false, NOW - 61_000L), member(CARIM, false, 0L)), NOW));
        assertEquals(Arrays.asList(false, true, false, false), dots(rows.plate));
        // The words stay under the name, "online" in live, with no second dot before them.
        final TextView line = texts(rows.plate.getChildAt(1)).get(1);
        assertEquals(words(R.string.air_reach_live), line.getText().toString());
        assertEquals(AirUi.color(context, R.color.kq_live), line.getCurrentTextColor());
        for (final Drawable before : line.getCompoundDrawablesRelative())
        {
            assertNull(before);
        }
        assertTrue(spoken(rows.plate, 1).contains("Amina"));
        assertTrue(spoken(rows.plate, 1).endsWith(", " + words(R.string.air_group_member_status_format)));
        assertEquals(AirUi.color(context, R.color.kq_ink_3), texts(rows.plate.getChildAt(2)).get(1).getCurrentTextColor());
        // Your own row says who you are, and opens nothing.
        assertFalse(rows.plate.getChildAt(0).isClickable());
        assertTrue(rows.plate.getChildAt(1).isClickable());
    }

    @Test
    public void among_the_members_one_coming_online_draws_and_moves_one_row()
    {
        final List<Boolean> opened = new ArrayList<>();
        final AirMemberRows rows = new AirMemberRows(context, member -> opened.add(member.online));
        final Member bilal = member(BILAL, false, NOW - 100_000L);
        final Member dawud = member(DAWUD, false, NOW - 160_000L);
        rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L), bilal, dawud,
                        member(CARIM, false, NOW - 220_000L)), NOW);
        final List<View> stood = children(rows.plate);
        final View carim = stood.get(4);
        final Moves moves = new Moves(rows.plate);
        final AirTileView face = (AirTileView) ((ViewGroup) carim).getChildAt(0);
        // As once their photo is loaded.
        face.showPhoto(true);

        // Two seconds later, nothing new: the same words, nothing drawn.
        assertEquals(0, rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L), bilal, dawud,
                                        member(CARIM, false, NOW - 220_000L)), NOW + 2_000L));
        assertEquals(0, moves.added + moves.taken.size());

        // Carim comes online: that row alone is drawn, and goes up after Amina, past the others, who stay.
        assertEquals(1, rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L), member(CARIM, true, 0L),
                                        bilal, dawud), NOW + 4_000L));
        assertEquals(Arrays.asList(stood.get(0), stood.get(1), carim, stood.get(2), stood.get(3)),
                     children(rows.plate));
        assertEquals(Collections.singletonList(carim), moves.taken);
        assertEquals(1, moves.added);
        assertEquals(Arrays.asList(false, true, true, false, false), dots(rows.plate));
        assertEquals("the photo stays under the dot, not loaded again", View.VISIBLE, face.photoView().getVisibility());
        carim.performClick();

        // Offline again, in the same place: one row is drawn, none moves.
        moves.taken.clear();
        assertEquals(1, rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L),
                                        member(CARIM, false, NOW + 5_000L), bilal, dawud), NOW + 6_000L));
        assertEquals(Collections.emptyList(), moves.taken);
        assertEquals(Arrays.asList(false, true, false, false, false), dots(rows.plate));
        carim.performClick();
        assertEquals("a row opens the member of the last read", Arrays.asList(true, false), opened);

        // A member who left goes; nobody else is drawn.
        assertEquals(0, rows.show(lines(NetworkState.DIRECT, me(), member(AMINA, true, 0L), bilal, dawud),
                                  NOW + 6_000L));
        assertEquals(stood.subList(0, 4), children(rows.plate));
        assertEquals(Collections.singletonList(carim), moves.taken);
    }

    @Test
    public void with_our_node_offline_or_the_group_not_connected_no_member_has_the_dot()
    {
        for (final NetworkState own : new NetworkState[]{NetworkState.OFFLINE, NetworkState.CONNECTING})
        {
            final AirMemberRows rows = new AirMemberRows(context, member -> {
            });
            rows.show(lines(own, member(AMINA, true, 0L)), NOW);
            assertEquals(Collections.singletonList(false), dots(rows.plate));
        }
        // A group not connected: nobody is read as online, so nobody has the dot.
        assertFalse(AirGroupModel.shownOnline(false, false, true));
        assertFalse(AirGroupModel.shownOnline(false, true, true));
    }

    @Test
    public void the_rows_go_into_an_order_with_the_fewest_moves()
    {
        final LinearLayout plate = new LinearLayout(context);
        final List<View> views = new ArrayList<>();
        for (int i = 0; i < 6; i++)
        {
            views.add(new View(context));
        }
        AirMemberRows.arrange(plate, views);
        assertEquals(views, children(plate));
        final Moves moves = new Moves(plate);
        assertArranged(plate, moves, views, new int[]{0, 4, 1, 2, 3, 5}, 1);
        assertArranged(plate, moves, views, new int[]{4, 1, 2, 3, 5, 0}, 1);
        assertArranged(plate, moves, views, new int[]{5, 4, 3, 2, 1, 0}, 5);
        assertArranged(plate, moves, views, new int[]{2, 0, 5}, 5);
        assertArranged(plate, moves, views, new int[]{0, 1, 2, 3, 4, 5}, 2);
        assertArranged(plate, moves, views, new int[]{}, 6);
    }

    // ---- New group ----

    @Test
    public void in_new_group_one_contact_coming_online_draws_one_row()
    {
        final Set<String> chosen = new HashSet<>();
        final List<AirInviteRow> rows = new ArrayList<>();
        for (final InviteCandidate contact :
                Arrays.asList(new InviteCandidate(1, AMINA, "Amina", Reach.DIRECT, false),
                              new InviteCandidate(2, BILAL, "Bilal", Reach.AWAY_LONG_AGO, false),
                              new InviteCandidate(3, CARIM, "Carim", Reach.RELAY, true)))
        {
            rows.add(new AirInviteRow(context, contact, chosen, () -> {
            }));
        }
        assertEquals(3, show(rows, AirContactReach.unread(NetworkState.DIRECT)));
        assertTrue(rows.get(0).tile.presenceShown());
        assertFalse(rows.get(1).tile.presenceShown());
        assertTrue(rows.get(2).tile.presenceShown());
        assertEquals("Amina, " + words(R.string.air_reach_live), rows.get(0).view.getContentDescription());
        assertEquals("Bilal, " + words(R.string.air_invite_when_online), rows.get(1).view.getContentDescription());
        // The note says why a member is not offered; the dot is said after it.
        assertEquals("Carim, " + words(R.string.air_invite_already_member) + ", " + words(R.string.air_reach_live),
                     rows.get(2).view.getContentDescription());

        assertEquals("the first read finds the same", 0, show(rows, online(NetworkState.DIRECT, AMINA, CARIM)));
        assertEquals(1, show(rows, online(NetworkState.DIRECT, AMINA, BILAL, CARIM)));
        assertTrue(rows.get(1).tile.presenceShown());
        assertEquals("Bilal, " + words(R.string.air_reach_live), rows.get(1).view.getContentDescription());
        assertEquals(AirUi.color(context, R.color.kq_live), texts(rows.get(1).view).get(1).getCurrentTextColor());

        assertEquals("our node offline", 3, show(rows, online(NetworkState.OFFLINE, AMINA, BILAL, CARIM)));
        for (final AirInviteRow row : rows)
        {
            assertFalse(row.tile.presenceShown());
        }
        // The choice goes on through it, and a member is still not offered.
        rows.get(1).view.performClick();
        assertEquals(Collections.singleton(BILAL), chosen);
        assertFalse(rows.get(2).view.isClickable());
    }

    @Test
    public void new_group_follows_the_presence_while_it_is_on_the_screen()
    {
        final String screen = ChatPinsTest.read(JAVA + "AirNewGroupActivity.java");
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onStart()"))
                               .contains("AirRepository.watchReach(followReach);"));
        assertTrue(ChatPinsTest.bare(ChatPinsTest.body(screen, "protected void onStop()"))
                               .contains("AirRepository.unwatchReach(followReach);"));
    }

    // ---- "@" in a group ----

    @Test
    public void at_offers_the_members_online_first_each_with_the_dot_and_never_you()
    {
        final List<Member> read = Arrays.asList(me(), member(AMINA, false, 0L), member(BILAL, true, 0L));
        assertEquals(Collections.singleton(BILAL), GroupMentionInputController.onlineKeys(read, NetworkState.RELAY));
        assertEquals(Collections.emptySet(), GroupMentionInputController.onlineKeys(read, NetworkState.OFFLINE));
        assertEquals(Collections.emptySet(), GroupMentionInputController.onlineKeys(read, NetworkState.CONNECTING));

        // The order is by the dot: with our node offline it is by name, whomever this device last saw online.
        final List<HelperGroup.GroupMemberDisplay> all = Arrays.asList(shown(AMINA, "Amina", false),
                                                                       shown(CARIM, "Carim", true),
                                                                       shown(BILAL, "Bilal", false));
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(all);
        assertEquals(Arrays.asList("Carim", "Amina", "Bilal"), names(GroupMentionInputController.matchingMembers(
                all, handles, "", member -> CARIM.equals(member.pubkey))));
        assertEquals(Arrays.asList("Amina", "Bilal", "Carim"), names(GroupMentionInputController.matchingMembers(
                all, handles, "", member -> false)));
        final String update = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMentionInputController.java"));
        // A hidden list may then leave members out, the order kept (GRP-31, docs/GROUP-HIDDEN-LIST.md rule 21).
        assertTrue(update.contains("finalSet<String>now=online;List<HelperGroup.GroupMemberDisplay>filtered="
                                   + "matchingMembers(all,handles,query,member->isOnline(now,member));"));
        assertTrue(update.contains("adapter.setMembers(filtered,handles,now);"));
    }

    @Test
    public void in_the_list_of_at_one_member_coming_online_draws_their_row_in_its_place()
    {
        final List<String> chosen = new ArrayList<>();
        final GroupMentionInputController.MentionAdapter adapter =
                new GroupMentionInputController.MentionAdapter(member -> chosen.add(member.name));
        final List<HelperGroup.GroupMemberDisplay> members = Arrays.asList(
                shown(AMINA, "Amina (3)", true), shown(BILAL, "Bilal", false), shown(CARIM, "Carim", false));
        final Map<String, String> handles = GroupMentionHelper.mentionHandles(members);
        adapter.setMembers(members, handles, Collections.singleton(AMINA));
        final RecyclerView list = list(adapter);
        assertEquals(Arrays.asList(true, false, false), dots(list));
        final String amina = GroupMentionInputController.spokenMember(
                "Amina", GroupMentionHelper.handleOf(handles, members.get(0)), SpokenJoin.ENGLISH);
        final String carim = GroupMentionInputController.spokenMember(
                "Carim", GroupMentionHelper.handleOf(handles, members.get(2)), SpokenJoin.ENGLISH);
        assertEquals(amina + ", " + words(R.string.air_reach_live), spoken(list, 0));
        assertEquals(carim, spoken(list, 2));

        final List<Integer> drawn = watch(adapter);
        adapter.showOnline(new HashSet<>(Arrays.asList(AMINA, CARIM)));
        layout(list);
        assertEquals(Collections.singletonList(2), drawn);
        assertEquals("nobody moves while the list stands", Arrays.asList(true, false, true), dots(list));
        assertEquals(carim + ", " + words(R.string.air_reach_live), spoken(list, 2));

        // Read again with nobody else online: nothing is drawn. Our node offline: the two dots go.
        drawn.clear();
        adapter.showOnline(new HashSet<>(Arrays.asList(CARIM, AMINA)));
        assertEquals(Collections.emptyList(), drawn);
        adapter.showOnline(Collections.emptySet());
        layout(list);
        assertEquals(Arrays.asList(0, 2), drawn);
        assertEquals(Arrays.asList(false, false, false), dots(list));
        assertEquals(amina, spoken(list, 0));

        list.getChildAt(1).performClick();
        assertEquals(Collections.singletonList("Bilal"), chosen);
    }

    @Test
    public void at_hears_each_read_of_the_header()
    {
        final String panel = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "AirGroupPanel.java"));
        assertTrue(panel.contains("LAST_SHOWN.put(s.groupId.toLowerCase(Locale.ROOT),s);"
                                  + "if(onShown!=null){onShown.accept(s);}"));
        final String screen = ChatPinsTest.bare(ChatPinsTest.read(JAVA + "GroupMessageListActivity.java"));
        final int bound = screen.indexOf("airPanel.onShown=groupMentionInputController::showGroup;");
        assertTrue(bound > screen.indexOf("airPanel=newAirGroupPanel("));
        assertTrue("before the first group shown", bound < screen.indexOf("airPanel.showFirst("));
    }

    // ---- helpers ----

    /** What a list of rows was told to draw again, by the rows' ids. */
    private static final class Changes implements ListUpdateCallback
    {
        private final List<String> ids = new ArrayList<>();
        final List<String> drawn = new ArrayList<>();
        int moves = 0;
        int cameOrWent = 0;

        Changes(final List<?> rows)
        {
            for (final Object row : rows)
            {
                ids.add(row instanceof Entry ? ((Entry) row).id : ((Row) row).id());
            }
        }

        @Override
        public void onInserted(final int position, final int count)
        {
            cameOrWent += count;
        }

        @Override
        public void onRemoved(final int position, final int count)
        {
            cameOrWent += count;
        }

        @Override
        public void onMoved(final int from, final int to)
        {
            moves++;
            ids.add(to, ids.remove(from));
        }

        @Override
        public void onChanged(final int position, final int count, @Nullable final Object payload)
        {
            drawn.addAll(ids.subList(position, position + count));
        }

        /** The chats among them. */
        List<String> rows()
        {
            final List<String> rows = new ArrayList<>();
            for (final String id : drawn)
            {
                if (id.contains(AirRepository.FRIEND_PREFIX) || id.contains(AirRepository.GROUP_PREFIX))
                {
                    rows.add(id.substring(Math.max(id.indexOf(AirRepository.FRIEND_PREFIX),
                                                   id.indexOf(AirRepository.GROUP_PREFIX))));
                }
            }
            return rows;
        }

        int headings()
        {
            return drawn.size() - rows().size();
        }
    }

    private static DiffUtil.Callback diff(final List<Row> before, final List<Row> after)
    {
        return new DiffUtil.Callback()
        {
            @Override
            public int getOldListSize()
            {
                return before.size();
            }

            @Override
            public int getNewListSize()
            {
                return after.size();
            }

            @Override
            public boolean areItemsTheSame(final int oldPosition, final int newPosition)
            {
                return AirAdapter.DIFF.areItemsTheSame(before.get(oldPosition), after.get(newPosition));
            }

            @Override
            public boolean areContentsTheSame(final int oldPosition, final int newPosition)
            {
                return AirAdapter.DIFF.areContentsTheSame(before.get(oldPosition), after.get(newPosition));
            }
        };
    }

    /** The rows taken out of a plate, and how many were put in it, since. */
    private static final class Moves implements ViewGroup.OnHierarchyChangeListener
    {
        final List<View> taken = new ArrayList<>();
        int added = 0;

        Moves(final ViewGroup plate)
        {
            plate.setOnHierarchyChangeListener(this);
        }

        @Override
        public void onChildViewAdded(final View parent, final View child)
        {
            added++;
        }

        @Override
        public void onChildViewRemoved(final View parent, final View child)
        {
            taken.add(child);
        }
    }

    private static void assertArranged(final LinearLayout plate, final Moves moves, final List<View> views,
                                       final int[] order, final int most)
    {
        final List<View> next = new ArrayList<>();
        for (final int i : order)
        {
            next.add(views.get(i));
        }
        moves.taken.clear();
        AirMemberRows.arrange(plate, next);
        assertEquals(Arrays.toString(order), next, children(plate));
        assertTrue(Arrays.toString(order) + " took out " + moves.taken.size(), moves.taken.size() <= most);
    }

    private static List<Row> chatRows(final List<Entry> entries)
    {
        return AirModel.ListBuilder.build(entries, Collections.emptyList(), Collections.emptyList(), AirModel.Filter.ALL,
                                          "").rows;
    }

    private static List<AirForwardTargets.Chat> chats(final Entry... entries)
    {
        final List<AirForwardTargets.Chat> chats = new ArrayList<>();
        for (final Entry entry : entries)
        {
            final AirForwardTargets.Kind kind = entry.kind == EntryKind.GROUP ? AirForwardTargets.Kind.GROUP
                                                : entry.kind == EntryKind.SAVED ? AirForwardTargets.Kind.SAVED
                                                                                : AirForwardTargets.Kind.PERSON;
            chats.add(new AirForwardTargets.Chat(entry.id, kind, entry.title, false, -1, entry.activity, "",
                                                 AirForwardTargets.Gone.NONE, entry));
        }
        return chats;
    }

    private static String nameOf(final String key)
    {
        return AMINA.equals(key) ? "Amina" : BILAL.equals(key) ? "Bilal" : CARIM.equals(key) ? "Carim" : key.substring(60);
    }

    private static Entry entry(final String key, final EntryKind kind, final Reach reach)
    {
        return entry(key, kind, reach, 0L);
    }

    private static Entry entry(final String key, final EntryKind kind, final Reach reach, final long activity)
    {
        return new Entry(AirRepository.FRIEND_PREFIX + key, kind, nameOf(key), reach, "", PreviewStyle.MESSAGE, null, "",
                         activity, 0, 0, false, null, AirModel.Tone.index(key));
    }

    private static Entry group(final String id, final Reach reach)
    {
        return new Entry(AirRepository.GROUP_PREFIX + id, EntryKind.GROUP, "Group " + id, reach, "", PreviewStyle.MESSAGE,
                         null, "", 1L, 0, 0, false, null, AirModel.Tone.index(id));
    }

    private static Entry saved()
    {
        return new Entry(AirRepository.SAVED_ID, EntryKind.SAVED, "Saved", Reach.LOCAL, "", PreviewStyle.MESSAGE, null,
                         "", 0L, 0, 0, false, null, 0);
    }

    private static Member me()
    {
        return new Member(ME, "Me", AirGroupModel.ROLE_USER, true, 0L, true);
    }

    private static Member member(final String key, final boolean online, final long seenMs)
    {
        return new Member(key, nameOf(key), AirGroupModel.ROLE_USER, online, seenMs, false);
    }

    private static List<AirMemberRows.Line> lines(final NetworkState own, final Member... members)
    {
        final List<AirMemberRows.Line> lines = new ArrayList<>();
        for (final Member member : members)
        {
            lines.add(new AirMemberRows.Line(member, null, own, true));
        }
        return lines;
    }

    private static HelperGroup.GroupMemberDisplay shown(final String key, final String name, final boolean online)
    {
        final HelperGroup.GroupMemberDisplay member = new HelperGroup.GroupMemberDisplay();
        member.pubkey = key;
        member.name = name;
        member.online = online;
        return member;
    }

    private static List<String> names(final List<HelperGroup.GroupMemberDisplay> members)
    {
        final List<String> names = new ArrayList<>();
        for (final HelperGroup.GroupMemberDisplay member : members)
        {
            names.add(member.name);
        }
        return names;
    }

    private static int show(final List<AirInviteRow> rows, final AirContactReach reach)
    {
        int drawn = 0;
        for (final AirInviteRow row : rows)
        {
            drawn += row.show(reach) ? 1 : 0;
        }
        return drawn;
    }

    /** What AirRepository reads when these contacts alone are online. */
    private static AirContactReach online(final NetworkState own, final String... keys)
    {
        final Map<String, Reach> byKey = new HashMap<>();
        for (final String key : keys)
        {
            byKey.put(key, Reach.DIRECT.known(own));
        }
        return new AirContactReach(own, byKey);
    }

    /** What it reads of Amina, Bilal and Carim: the seconds since each was seen, -1 for online. */
    private static AirContactReach seen(final int amina, final int bilal, final int carim)
    {
        final Map<String, Reach> byKey = new HashMap<>();
        byKey.put(AMINA, amina < 0 ? Reach.DIRECT : Reach.away(amina));
        byKey.put(BILAL, bilal < 0 ? Reach.DIRECT : Reach.away(bilal));
        byKey.put(CARIM, carim < 0 ? Reach.DIRECT : Reach.away(carim));
        return new AirContactReach(NetworkState.DIRECT, byKey);
    }

    /** The rows on a list as wide as a phone, laid out. */
    private RecyclerView list(final RecyclerView.Adapter<?> rows)
    {
        final RecyclerView list = new RecyclerView(context);
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setItemAnimator(null);
        list.setAdapter(rows);
        layout(list);
        return list;
    }

    private static void layout(final RecyclerView list)
    {
        list.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                     View.MeasureSpec.makeMeasureSpec(3_000, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 720, 3_000);
    }

    /** The rows told to draw their presence again from now on, by their places. */
    private static List<Integer> watch(final RecyclerView.Adapter<?> rows)
    {
        final List<Integer> drawn = new ArrayList<>();
        rows.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver()
        {
            @Override
            public void onChanged()
            {
                throw new AssertionError("the whole list");
            }

            @Override
            public void onItemRangeChanged(final int start, final int count, @Nullable final Object payload)
            {
                assertNotNull("the whole row", payload);
                for (int i = 0; i < count; i++)
                {
                    drawn.add(start + i);
                }
            }

            @Override
            public void onItemRangeMoved(final int from, final int to, final int count)
            {
                throw new AssertionError("a row moved");
            }
        });
        return drawn;
    }

    private static List<View> children(final ViewGroup list)
    {
        final List<View> children = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++)
        {
            children.add(list.getChildAt(i));
        }
        return children;
    }

    /** Whether each row of the list has the dot on its tile, its first part. */
    private static List<Boolean> dots(final ViewGroup list)
    {
        final List<Boolean> dots = new ArrayList<>();
        for (final View row : children(list))
        {
            dots.add(((AirTileView) ((ViewGroup) row).getChildAt(0)).presenceShown());
        }
        return dots;
    }

    /** The texts of a row in their order: the name, then the line under it. */
    private static List<TextView> texts(final View row)
    {
        final List<TextView> texts = new ArrayList<>();
        for (final View child : children((ViewGroup) row))
        {
            if (child instanceof TextView)
            {
                texts.add((TextView) child);
            }
            else if (child instanceof ViewGroup && !(child instanceof AirTileView))
            {
                texts.addAll(texts(child));
            }
        }
        return texts;
    }

    private static String spoken(final ViewGroup list, final int row)
    {
        return list.getChildAt(row).getContentDescription().toString();
    }

    /** One of the app's words, named by its id: the JVM has none of the app's strings. */
    private static String words(final int id)
    {
        return "@string/" + id;
    }

    /**
     * {@code tokens} with the app's words by their ids, its drawables as colours, and the row of "@" built in code; the
     * rows of the Contacts tab are drawn on it too (AirContactsRowMenuTest).
     */
    static Context withWords(final Context tokens)
    {
        final Resources sized = tokens.getResources();
        final Resources named = new Resources(sized.getAssets(), sized.getDisplayMetrics(), sized.getConfiguration())
        {
            @Override
            public float getDimension(final int id)
            {
                return sized.getDimension(id);
            }

            @Override
            public int getDimensionPixelSize(final int id)
            {
                return sized.getDimensionPixelSize(id);
            }

            @Override
            public float getFloat(final int id)
            {
                return sized.getFloat(id);
            }

            @Override
            public int getColor(final int id, final Theme theme)
            {
                return sized.getColor(id, theme);
            }

            @Override
            public Drawable getDrawable(final int id, final Theme theme)
            {
                return new ColorDrawable(id);
            }

            @NonNull
            @Override
            public CharSequence getText(final int id)
            {
                return words(id);
            }

            @NonNull
            @Override
            public String getQuantityString(final int id, final int quantity, final Object... arguments)
            {
                return words(id) + " " + quantity;
            }

            @Override
            public int getInteger(final int id)
            {
                return sized.getInteger(id);
            }

            @Override
            public Configuration getConfiguration()
            {
                return sized.getConfiguration();
            }
        };
        return new ContextWrapper(tokens)
        {
            @Override
            public Resources getResources()
            {
                return named;
            }

            @Override
            public Object getSystemService(final String name)
            {
                return Context.LAYOUT_INFLATER_SERVICE.equals(name) ? inflater(this) : super.getSystemService(name);
            }
        };
    }

    /** The one layout the lists here inflate, group_mention_picker_row, built in code: the JVM has no layouts. */
    private static LayoutInflater inflater(final Context context)
    {
        return new LayoutInflater(context)
        {
            @Override
            public LayoutInflater cloneInContext(final Context newContext)
            {
                return this;
            }

            @Override
            public View inflate(final int resource, final ViewGroup root, final boolean attachToRoot)
            {
                assertEquals(R.layout.group_mention_picker_row, resource);
                final LinearLayout row = new LinearLayout(context);
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 60));
                final AirTileView tile = new AirTileView(context);
                tile.setId(R.id.group_mention_tile);
                row.addView(tile, new LinearLayout.LayoutParams(44, 44));
                for (final int id : new int[]{R.id.group_mention_name, R.id.group_mention_handle})
                {
                    final TextView text = new TextView(context);
                    text.setId(id);
                    row.addView(text);
                }
                return row;
            }
        };
    }
}
