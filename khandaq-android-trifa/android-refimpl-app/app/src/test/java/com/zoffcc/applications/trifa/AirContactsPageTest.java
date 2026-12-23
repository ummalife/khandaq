package com.zoffcc.applications.trifa;

import org.junit.Test;
import org.khandaq.messenger.R;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (redesign v2, C08; the owner's decision of 16.12.2026): the Contacts tab (AirContactsPage), the kit's
 * {@code contacts}: who stands on it and in what order, what the search finds (Air's matching), the words of the reach
 * and what TalkBack says, and what the page is and is not (the shared search field and row rule, the chat list's
 * snapshot, no read in a row's binding, no write).
 */
public class AirContactsPageTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final Comparator<String> BY_NAME = String.CASE_INSENSITIVE_ORDER;

    private static String read(final String path) throws IOException
    {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private static AirModel.Entry entry(final String id, final AirModel.EntryKind kind, final String title,
                                        final AirModel.Reach reach)
    {
        return new AirModel.Entry(id, kind, title, reach, "", AirModel.PreviewStyle.MESSAGE, null, "", 0L, 0, 0,
                                  false, null, AirModel.Tone.index(id));
    }

    private static AirModel.Entry person(final String key, final String title, final AirModel.Reach reach)
    {
        return entry(AirRepository.FRIEND_PREFIX + key, AirModel.EntryKind.DIRECT, title, reach);
    }

    private static List<String> titles(final List<AirModel.Entry> entries)
    {
        final List<String> out = new ArrayList<>();
        for (final AirModel.Entry e : entries)
        {
            out.add(e.title);
        }
        return out;
    }

    @Test
    public void the_people_stand_by_name_without_groups_or_saved_messages()
    {
        final List<AirModel.Entry> entries = Arrays.asList(
                person("C", "Omar", AirModel.Reach.away(600L)),
                entry(AirRepository.GROUP_PREFIX + "G", AirModel.EntryKind.GROUP, "Alpha group",
                      AirModel.Reach.group(2)),
                entry(AirRepository.SAVED_ID, AirModel.EntryKind.SAVED, "Saved Messages", AirModel.Reach.LOCAL),
                // A contact without a conversation, and one whose request waits for an answer: people too.
                entry(AirRepository.FRIEND_PREFIX + "B", AirModel.EntryKind.CONTACT, "amina", AirModel.Reach.PENDING),
                person("A", "Zayd", AirModel.Reach.DIRECT),
                person("D", "Amina", AirModel.Reach.RELAY));
        final List<AirModel.Entry> people = AirContactsPage.people(entries, "", BY_NAME);
        assertEquals(Arrays.asList("amina", "Amina", "Omar", "Zayd"), titles(people));
        // Two of one name keep one order between two snapshots: by key.
        assertEquals(AirRepository.FRIEND_PREFIX + "B", people.get(0).id);
        assertEquals(AirRepository.FRIEND_PREFIX + "D", people.get(1).id);
        assertTrue(AirContactsPage.people(Collections.<AirModel.Entry>emptyList(), "", BY_NAME).isEmpty());
        assertTrue(AirContactsPage.people(null, null, BY_NAME).isEmpty());
    }

    @Test
    public void the_search_reads_the_name_as_air_does() throws IOException
    {
        final List<AirModel.Entry> entries = Arrays.asList(
                person("A", "Ibrahim Hasanov", AirModel.Reach.DIRECT),
                person("B", "Zoë", AirModel.Reach.away(60L)),
                person("C", "Омар", AirModel.Reach.away(60L)),
                entry(AirRepository.GROUP_PREFIX + "G", AirModel.EntryKind.GROUP, "Hasan's group",
                      AirModel.Reach.group(0)));
        // Case and marks aside, the words trimmed; a group is no person, whatever its name.
        assertEquals(Collections.singletonList("Ibrahim Hasanov"),
                     titles(AirContactsPage.people(entries, "  hasan ", BY_NAME)));
        assertEquals(Collections.singletonList("Zoë"), titles(AirContactsPage.people(entries, "ZOE", BY_NAME)));
        assertEquals(Collections.singletonList("Омар"), titles(AirContactsPage.people(entries, "ом", BY_NAME)));
        assertTrue(AirContactsPage.people(entries, "nobody", BY_NAME).isEmpty());
        assertEquals(3, AirContactsPage.people(entries, "   ", BY_NAME).size());
        // The same fold as Air's list.
        final String page = read(JAVA + "AirContactsPage.java");
        assertTrue(page.contains("final String needle = AirModel.fold(words == null ? \"\" : words.trim());"));
        assertTrue(page.contains("!AirModel.fold(entry.title).contains(needle)"));
        assertTrue(page.contains("final String words = reachWords(context, entry.reach);"));
        assertTrue(page.contains("saysOnline(entry.reach) ? R.drawable.air_bg_dot : 0"));
    }

    @Test
    public void online_reads_in_the_live_colour_and_talkback_hears_the_name_then_the_words()
    {
        assertEquals(R.color.kq_live, AirContactsPage.reachColor(person("A", "A", AirModel.Reach.DIRECT)));
        assertEquals(R.color.kq_live, AirContactsPage.reachColor(person("A", "A", AirModel.Reach.RELAY)));
        assertEquals(R.color.kq_ink_2, AirContactsPage.reachColor(person("A", "A", AirModel.Reach.away(5L))));
        assertEquals(R.color.kq_ink_2, AirContactsPage.reachColor(person("A", "A", AirModel.Reach.PENDING)));
        assertEquals(R.color.kq_ink_2, AirContactsPage.reachColor(person("A", "A", AirModel.Reach.OWN_NODE)));
        // Online with the live dot for either link; the link's kind is in their profile (W1 decision).
        assertTrue(AirContactsPage.saysOnline(AirModel.Reach.DIRECT));
        assertTrue(AirContactsPage.saysOnline(AirModel.Reach.RELAY));
        assertFalse(AirContactsPage.saysOnline(AirModel.Reach.away(5L)));
        assertFalse(AirContactsPage.saysOnline(AirModel.Reach.PENDING));
        assertFalse(AirContactsPage.saysOnline(AirModel.Reach.OWN_NODE));
        assertEquals(NameRules.isolate("Amina") + ", online",
                     AirContactsPage.spoken("Amina", "online", SpokenJoin.ENGLISH));
        // While our own node is not online nothing of presence is known: the name alone.
        assertEquals(NameRules.isolate("Amina"), AirContactsPage.spoken("Amina", "", SpokenJoin.ENGLISH));
    }

    @Test
    public void the_page_is_the_contacts_tab() throws IOException
    {
        assertTrue(AirTabs.create(AirTabs.Tab.CONTACTS) instanceof AirContactsPage);
        assertTrue(AirTabs.create(AirTabs.Tab.CONTACTS) instanceof AirTabPage);
        assertTrue(read(JAVA + "AirTabs.java").contains("case CONTACTS:\n                return new AirContactsPage();"));
    }

    @Test
    public void the_page_is_the_kit_s_contacts_on_the_chat_list_s_snapshot() throws IOException
    {
        final String page = read(RES + "layout/air_contacts_page.xml");
        final String row = read(RES + "layout/air_contacts_row.xml");
        // The kit's Android bar: 64, its title a heading in the bar's type, New contact at its end.
        assertTrue(page.contains("android:minHeight=\"@dimen/kq_size_bar_android\""));
        assertTrue(page.contains("android:accessibilityHeading=\"true\""));
        assertTrue(page.contains("android:text=\"@string/tab_contacts\""));
        assertTrue(page.contains("@style/TextAppearance.KQ.Air.BarTitle"));
        assertTrue(page.contains("android:contentDescription=\"@string/air_new_contact\""));
        assertTrue(page.contains("android:src=\"@drawable/kq_ic_user_round_plus\""));
        // The shared search field and the people on their plate.
        assertTrue(page.contains("layout=\"@layout/air_query_field\""));
        assertTrue(page.contains("android:background=\"@drawable/air_bg_plate\""));
        assertTrue(page.contains("android:background=\"?attr/kqBg\""));
        // One node for TalkBack per row, the chat list's tile.
        assertTrue(row.contains("android:importantForAccessibility=\"noHideDescendants\""));
        assertTrue(row.contains("@dimen/kq_size_tile_phone"));
        assertTrue(row.contains("@style/TextAppearance.KQ.Air.BodyStrong"));

        final String java = read(JAVA + "AirContactsPage.java");
        assertTrue(java.contains("final AirQueryField field = AirQueryField.bind(view.findViewById(R.id.air_query));"));
        assertTrue(java.contains("field.input.setHint(R.string.chat_list_search_hint);"));
        assertTrue(java.contains("list.addItemDecoration(new AirRowHairline(context));"));
        // Requests with their count open the chat list's Requests; New contact (the bar's and the row's) opens it.
        assertTrue(java.contains(".icon(R.drawable.kq_ic_user_round_plus);"));
        assertTrue(java.contains("requestsRow.setOnClickListener(v -> AirBand.openRequests(v.getContext()));"));
        assertTrue(java.contains("requests.setCount(data.requests.size());"));
        assertTrue(java.contains(".icon(R.drawable.kq_ic_scan);"));
        assertTrue(java.contains("((MainActivity) activity).open_add_friend(null);"));
        // A tap opens the conversation, nothing else.
        assertTrue(java.contains("FriendListHolder.show_messagelist_acticvity_for_friend(v.getContext(), key);"));
        assertFalse(java.contains("CallingActivity"));
        // Read only: the chat list's snapshot, no write, no storage, never a read in a row's binding.
        assertTrue(java.contains("AirRepository.snapshot()"));
        assertTrue(java.contains("AirRepository.buildThen(context, built -> {"));
        assertTrue(java.contains("AirAdapter.bindTile(tile, entry, photos);"));
        for (final String write : new String[]{"orma", ".insert", ".update(", ".delete(", "SharedPreferences",
                                               "AirRepository.start("})
        {
            assertFalse(write, java.contains(write));
        }
        // A tab page: nothing runs while hidden, Back empties the search first, Reselect goes to the top.
        assertTrue(java.contains("public final class AirContactsPage extends Fragment implements AirTabPage"));
        final String hidden = java.substring(java.indexOf("public void onTabHidden()"));
        assertTrue(hidden.substring(0, hidden.indexOf("\n    }\n")).contains("stopWatching();"));
        final String back = java.substring(java.indexOf("public boolean onTabBack()"));
        assertTrue(back.substring(0, back.indexOf("\n    }\n")).contains("query.input.setText(\"\");"));
        assertTrue(java.contains("list.smoothScrollToPosition(0);"));
        assertTrue(java.contains("outState.putString(STATE_QUERY, words);"));
    }

    /**
     * KHANDAQ (inbox #242, docs/MESSAGE-MENU.md 5.4): a long press on a person opens the menu of their row in the chat
     * list, asked as the chat list asks it (a contact's for one with no conversation), without Select, and with no
     * menu, question or removal of the page's own. AirContactsRowMenuTest presses a row.
     */
    @Test
    public void a_long_press_opens_the_person_s_menu_of_the_chat_list_without_select() throws IOException
    {
        final String page = ChatPinsTest.bare(read(JAVA + "AirContactsPage.java"));
        assertTrue(page.contains("view.setOnLongClickListener(v->id!=null&&FriendListHolder.show_row_menu("
                                 + "v,people.friendOf(id),conversation,null));"));
        assertTrue(page.contains("conversation=entry.kind!=AirModel.EntryKind.CONTACT;"));
        assertTrue(ChatPinsTest.bare(read(JAVA + "AirFragment.java")).contains(
                "FriendListHolder.show_row_menu(anchor,source.friend,entry.kind!=AirModel.EntryKind.CONTACT,select);"));
        for (final String own : new String[]{"PopupMenu", "R.menu.", "AirQuestion", "AirRowActions", "delete_friend",
                                             "ChatPins", "ChatFavoritesHelper"})
        {
            assertFalse(own, page.contains(own));
        }
    }

    @Test
    public void requests_carry_the_kit_s_counter() throws IOException
    {
        final String row = read(JAVA + "AirSettingRow.java");
        final String count = row.substring(row.indexOf("void setCount(final int count)"));
        final String body = count.substring(0, count.indexOf("\n    }\n"));
        // As the unread count of a chat: on-accent on the accent, in the app's digits, before the chevron; none at 0.
        assertTrue(body.contains("R.style.TextAppearance_KQ_Air_CountStrong, R.color.kq_on_accent"));
        assertTrue(body.contains("counter.setBackgroundResource(R.drawable.air_bg_badge);"));
        assertTrue(body.contains("AirUi.color(getContext(), R.color.kq_accent)"));
        assertTrue(body.contains("addView(counter, indexOfChild(chevron), params);"));
        assertTrue(body.contains("counter.setText(AirUi.countText(getContext(), count));"));
        assertTrue(body.contains("if (count <= 0)"));
    }
}
