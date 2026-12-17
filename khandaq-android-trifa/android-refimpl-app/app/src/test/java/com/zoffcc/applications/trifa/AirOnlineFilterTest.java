package com.zoffcc.applications.trifa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.trifa.AirModel.Entry;
import com.zoffcc.applications.trifa.AirModel.EntryKind;
import com.zoffcc.applications.trifa.AirModel.Filter;
import com.zoffcc.applications.trifa.AirModel.ListBuilder;
import com.zoffcc.applications.trifa.AirModel.MessageHit;
import com.zoffcc.applications.trifa.AirModel.NetworkState;
import com.zoffcc.applications.trifa.AirModel.PreviewStyle;
import com.zoffcc.applications.trifa.AirModel.Reach;
import com.zoffcc.applications.trifa.AirModel.Request;
import com.zoffcc.applications.trifa.AirModel.Section;
import com.zoffcc.applications.trifa.AirModel.SectionKind;
import com.zoffcc.applications.trifa.AirModel.Snapshot;

import org.junit.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.khandaq.messenger.R;

import static com.zoffcc.applications.trifa.ChatPinsTest.bare;
import static com.zoffcc.applications.trifa.ChatPinsTest.read;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (CNT-14, redesign v2): the Online filter of the chat list against every case of
 * tools/chatlist-filter/filter_vectors.json (docs/DESIGN-chatlist-online-filter.md section 8), and the glue round it:
 * the pill's place and words, the second tap through the real listener, the empty state's words by our node.
 */
public class AirOnlineFilterTest
{
    private static final String VECTORS = "../../../tools/chatlist-filter/filter_vectors.json";
    private static final String DIR = "src/main/java/com/zoffcc/applications/trifa/";
    private static final String RES = "src/main/res/";
    private static final String QUERY = "zz";

    @Test
    public void the_pills_the_tap_the_swipe_and_a_kept_name_follow_the_vectors()
    {
        final JsonObject vectors = vectors();
        assertEquals(1, vectors.get("version").getAsInt());
        assertEquals(names(Filter.PILLS), strings(vectors, "pills"));
        assertEquals(Filter.ALL.accessibilityName, vectors.get("resting").getAsString());
        int cases = 0;
        for (final JsonElement e : vectors.getAsJsonObject("cases").getAsJsonArray("order"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final String expected = c.has("shows") && !c.get("shows").isJsonNull() ? c.get("shows").getAsString() : null;
            if (c.has("pills"))
            {
                assertEquals(name, names(Filter.PILLS), strings(c, "pills"));
            }
            else if (c.has("tap"))
            {
                final JsonObject tap = c.getAsJsonObject("tap");
                assertEquals(name, expected, AirModel.afterTap(filter(tap.get("shown").getAsString()),
                                                               filter(tap.get("tapped").getAsString())).accessibilityName);
            }
            else if (c.has("swipe"))
            {
                final JsonObject swipe = c.getAsJsonObject("swipe");
                final Filter next = AirModel.neighbourFilter(filter(swipe.get("shown").getAsString()),
                                                             swipe.get("step").getAsInt());
                assertEquals(name, expected, next == null ? null : next.accessibilityName);
            }
            else
            {
                assertEquals(name, expected, Filter.fromName(c.get("kept").getAsString()).accessibilityName);
            }
            cases++;
        }
        assertEquals(17, cases);
        assertEquals(Filter.PILLS, Filter.SWIPE_ORDER);
    }

    @Test
    public void a_row_shows_under_online_by_the_vectors()
    {
        int cases = 0;
        for (final JsonElement e : vectors().getAsJsonObject("cases").getAsJsonArray("online"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final NetworkState own = node(c.get("ownNode").getAsString());
            final JsonObject row = c.getAsJsonObject("row");
            final boolean shows = c.get("shows").getAsBoolean();
            // As the rows come from the repository (known with our node) and as they are before that: the filter
            // asks our node itself either way.
            for (final boolean known : new boolean[]{true, false})
            {
                final List<Entry> entries = new ArrayList<>();
                final List<Request> requests = new ArrayList<>();
                add(row, "r", false, own, known, entries, requests);
                final Snapshot snapshot = ListBuilder.build(entries, requests, Collections.<MessageHit>emptyList(),
                                                            Filter.ONLINE, "", own);
                final List<SectionKind> kinds = new ArrayList<>();
                int items = 0;
                for (final Section section : snapshot.sections)
                {
                    kinds.add(section.kind);
                    items += section.items.size();
                }
                if (shows)
                {
                    final SectionKind section = "pinned".equals(c.get("section").getAsString()) ? SectionKind.PINNED
                                                                                                 : SectionKind.LIVE;
                    assertEquals(name + " " + known, Collections.singletonList(section), kinds);
                    assertEquals(name, 1, items);
                    assertNull(name, snapshot.emptyState);
                }
                else
                {
                    assertTrue(name + " " + known + " " + kinds, snapshot.sections.isEmpty());
                    assertTrue(c.get("section").isJsonNull());
                }
                // One rule with the dot: a row shows exactly when its tile carries it while our node is online.
                if (!entries.isEmpty() && known)
                {
                    assertEquals(name, shows, own.isOnline() && entries.get(0).presenceDot());
                }
            }
            cases++;
        }
        assertEquals(24, cases);
    }

    @Test
    public void the_empty_state_follows_the_vectors()
    {
        int cases = 0;
        for (final JsonElement e : vectors().getAsJsonObject("cases").getAsJsonArray("empty"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String name = c.get("name").getAsString();
            final NetworkState own = node(c.get("ownNode").getAsString());
            final boolean searching = c.get("searching").getAsBoolean();
            final List<Entry> entries = new ArrayList<>();
            final List<Request> requests = new ArrayList<>();
            int index = 0;
            for (final JsonElement r : c.getAsJsonArray("rows"))
            {
                add(r.getAsJsonObject(), "r" + index++, searching, own, true, entries, requests);
            }
            final List<MessageHit> hits = new ArrayList<>();
            for (int i = 0; i < c.get("messageHits").getAsInt(); i++)
            {
                hits.add(new MessageHit("m" + i, "r0", "Bilal", "a zz word", ""));
            }
            final Snapshot snapshot = ListBuilder.build(entries, requests, hits, Filter.ONLINE,
                                                        searching ? QUERY : "", own);
            final String state = c.get("state").isJsonNull() ? null : c.get("state").getAsString();
            assertEquals(name, state, stateName(snapshot.emptyState));
            cases++;
        }
        assertEquals(13, cases);
    }

    @Test
    public void a_person_coming_online_enters_with_the_lists_own_update()
    {
        final Entry away = entry("a", EntryKind.DIRECT, "Aisha", Reach.away(60));
        final Snapshot before = ListBuilder.build(Collections.singletonList(away), Collections.<Request>emptyList(),
                                                  Collections.<MessageHit>emptyList(), Filter.ONLINE, "",
                                                  NetworkState.DIRECT);
        assertEquals(AirModel.EmptyState.NO_ONLINE, before.emptyState);
        final Entry live = entry("a", EntryKind.DIRECT, "Aisha", Reach.RELAY);
        final Snapshot after = ListBuilder.build(Collections.singletonList(live), Collections.<Request>emptyList(),
                                                 Collections.<MessageHit>emptyList(), Filter.ONLINE, "",
                                                 NetworkState.DIRECT);
        assertNull(after.emptyState);
        assertEquals(SectionKind.LIVE, after.sections.get(0).kind);
        // Our node going away empties it and says so; the filter stays.
        final Snapshot gone = ListBuilder.build(Collections.singletonList(live.known(NetworkState.OFFLINE)),
                                                Collections.<Request>emptyList(), Collections.<MessageHit>emptyList(),
                                                Filter.ONLINE, "", NetworkState.OFFLINE);
        assertEquals(AirModel.EmptyState.PRESENCE_UNKNOWN, gone.emptyState);
        // No count on Online: the numbers of the pills are Requests' and In transit's.
        assertEquals(new AirModel.Counts(0, 0), after.counts);
    }

    @Test
    public void the_pill_and_the_empty_states_are_wired_in_the_list()
    {
        final String fragment = bare(read(DIR + "AirFragment.java"));
        assertTrue(fragment.contains("caseONLINE:returnR.string.air_filter_online;"));
        assertTrue("the second tap goes through the rule the vectors test",
                   fragment.contains("view.setOnClickListener(v->applyFilter(AirModel.afterTap(filter,pillFilter)));"));
        assertTrue("no count on Online", fragment.contains(
                "finalintcount=pillFilter==AirModel.Filter.REQUESTS?counts.requests:pillFilter==AirModel.Filter."
                + "TRANSIT?counts.transit:0;"));
        assertTrue(fragment.contains("snapshot.emptyState,current.network);"));
        final String adapter = bare(read(DIR + "AirAdapter.java"));
        assertTrue(adapter.contains("caseNO_ONLINE:title.setText(R.string.air_empty_no_online_title);"
                                    + "body.setText(R.string.air_empty_no_online_body);"
                                    + "action.setText(R.string.air_empty_show_all);break;"));
        assertTrue(adapter.contains("casePRESENCE_UNKNOWN:title.setText(AirNetworkActivity.titleOf(ownNode));"
                                    + "body.setText(R.string.air_empty_no_online_body);"
                                    + "action.setText(R.string.air_empty_show_all);break;"));
        // The words of the connection band for our node, never "Nobody online" (contract section 4).
        assertEquals(R.string.air_network_title_connecting, AirNetworkActivity.titleOf(NetworkState.CONNECTING));
        assertEquals(R.string.air_network_title_restricted, AirNetworkActivity.titleOf(NetworkState.RESTRICTED));
        assertEquals(R.string.air_network_title_offline, AirNetworkActivity.titleOf(NetworkState.OFFLINE));
        // "Show all chats" goes back to All, as for every filter.
        final String empty = bare(ChatPinsTest.body(read(DIR + "AirFragment.java"),
                                                    "public void onEmptyAction(final AirModel.EmptyState state)"));
        assertTrue(empty.contains("default:applyFilter(AirModel.Filter.ALL);break;"));
    }

    @Test
    public void the_words_stand_in_every_language()
    {
        int languages = 0;
        for (final File dir : new File(RES).listFiles())
        {
            final File file = new File(dir, "strings_air.xml");
            if (!dir.getName().startsWith("values") || !file.isFile())
            {
                continue;
            }
            final String xml = read(RES + dir.getName() + "/strings_air.xml");
            final String online = string(xml, "air_you_presence_online");
            if (online == null)
            {
                // A folder of the old app outside the 37 languages.
                assertNull(dir.getName(), string(xml, "air_filter_online"));
                continue;
            }
            // The pill says "Online" as the "you" block does: one text in the translation memory.
            assertEquals(dir.getName(), online, string(xml, "air_filter_online"));
            assertNotNull(dir.getName(), string(xml, "air_empty_no_online_title"));
            assertNotNull(dir.getName(), string(xml, "air_empty_no_online_body"));
            assertFalse(dir.getName(), string(xml, "air_empty_no_online_title").isEmpty());
            languages++;
        }
        assertEquals(37, languages);
        final String en = read(RES + "values/strings_air.xml");
        assertEquals("Online", string(en, "air_filter_online"));
        assertEquals("Nobody online", string(en, "air_empty_no_online_title"));
        assertEquals("Contacts appear here while they are online.", string(en, "air_empty_no_online_body"));
        final String ru = read(RES + "values-ru/strings_air.xml");
        assertEquals("В сети", string(ru, "air_filter_online"));
        assertEquals("Никого нет в сети", string(ru, "air_empty_no_online_title"));
        assertEquals("Здесь появляются контакты, пока они в сети.", string(ru, "air_empty_no_online_body"));
    }

    // ---- the rows of the vectors ----

    /** Adds the row of a vector: an entry, or the card of a request that came to us. */
    private static void add(final JsonObject row, final String id, final boolean searching, final NetworkState own,
                            final boolean known, final List<Entry> entries, final List<Request> requests)
    {
        final String kind = row.get("kind").getAsString();
        final boolean nameMatches = !row.has("nameMatches") || row.get("nameMatches").getAsBoolean();
        final String title = searching && !nameMatches ? "Bilal" : "Azzam";
        if ("request".equals(kind))
        {
            requests.add(new Request(id, "", "", 1L));
            return;
        }
        final int groupOnline = row.has("groupOnline") ? row.get("groupOnline").getAsInt() : 0;
        final Reach reach = reach(row.get("reach").getAsString(), groupOnline);
        final boolean pinned = row.has("pinned") && row.get("pinned").getAsBoolean();
        final boolean favorite = row.has("favorite") && row.get("favorite").getAsBoolean();
        final int transit = row.has("transit") ? row.get("transit").getAsInt() : 0;
        Entry entry;
        if ("community".equals(kind))
        {
            entry = new Entry(id, EntryKind.GROUP, title, reach, "", PreviewStyle.MESSAGE, null, "", 1L, transit, 0,
                              favorite, null, AirModel.Tone.index(id), pinned);
        }
        else
        {
            entry = new Entry(id, entryKind(kind), title, reach, "", PreviewStyle.MESSAGE, null, "", 1L, transit, 0,
                              favorite, null, AirModel.Tone.index(id));
            if (pinned)
            {
                entry = entry.withPin("saved".equals(kind) ? Entry.PIN_SAVED : 1);
            }
        }
        entries.add(known ? entry.known(own) : entry);
    }

    private static Entry entry(final String id, final EntryKind kind, final String title, final Reach reach)
    {
        return new Entry(id, kind, title, reach, "", PreviewStyle.MESSAGE, null, "", 1L, 0, 0, false, null,
                         AirModel.Tone.index(id));
    }

    private static EntryKind entryKind(final String kind)
    {
        switch (kind)
        {
            case "person":
                return EntryKind.DIRECT;
            case "contact":
                return EntryKind.CONTACT;
            case "group":
                return EntryKind.GROUP;
            case "saved":
                return EntryKind.SAVED;
            default:
                throw new AssertionError("a row kind the vectors do not have: " + kind);
        }
    }

    private static Reach reach(final String reach, final int groupOnline)
    {
        switch (reach)
        {
            case "direct":
                return Reach.DIRECT;
            case "relay":
                return Reach.RELAY;
            case "connecting":
                return Reach.CONNECTING;
            case "away":
                return Reach.away(3600);
            case "pending":
                return Reach.PENDING;
            case "group":
                return Reach.group(groupOnline);
            case "local":
                return Reach.LOCAL;
            default:
                throw new AssertionError("a reach the vectors do not have: " + reach);
        }
    }

    private static NetworkState node(final String node)
    {
        return NetworkState.valueOf(node.toUpperCase(Locale.ROOT));
    }

    private static Filter filter(final String name)
    {
        final Filter filter = Filter.fromName(name);
        assertEquals("a filter the vectors name: " + name, name, filter.accessibilityName);
        return filter;
    }

    private static String stateName(final AirModel.EmptyState state)
    {
        if (state == null)
        {
            return null;
        }
        switch (state)
        {
            case NO_ONLINE:
                return "noOnline";
            case PRESENCE_UNKNOWN:
                return "presenceUnknown";
            case NO_MATCH:
                return "noMatch";
            default:
                return state.name();
        }
    }

    // ---- reading ----

    private static JsonObject vectors()
    {
        return JsonParser.parseString(read(VECTORS)).getAsJsonObject();
    }

    private static List<String> names(final List<Filter> filters)
    {
        final List<String> names = new ArrayList<>();
        for (final Filter filter : filters)
        {
            names.add(filter.accessibilityName);
        }
        return names;
    }

    private static List<String> strings(final JsonObject object, final String key)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : object.getAsJsonArray(key))
        {
            out.add(e.getAsString());
        }
        return out;
    }

    private static String string(final String xml, final String key)
    {
        final Matcher m = Pattern.compile("<string name=\"" + key + "\">([^<]*)</string>").matcher(xml);
        return m.find() ? m.group(1) : null;
    }
}
