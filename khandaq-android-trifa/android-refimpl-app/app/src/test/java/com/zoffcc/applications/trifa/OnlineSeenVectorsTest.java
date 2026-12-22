package com.zoffcc.applications.trifa;

import android.content.Context;
import android.preference.PreferenceManager;

import androidx.annotation.NonNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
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

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md section 12): every case of tools/presence/presence_vectors.json, through
 * the code that does it on Android: OnlineSeenBy (the packets and what they ask), OnlineAskSender (when they go, with
 * toxcore stood in for), OnlineAsks (what this profile keeps, with its rows stood in for), AirPresence (whose presence
 * is approximate, the dot, the words, what stands before an act), the member list (GroupMemberCounts), the chat list
 * (AirModel.ListBuilder) and the backup (BackupExport, BackupContent, AndroidBackupImport). And rule 2 of 12.9: a
 * profile that came from a file counts as one whose setting was changed, before toxcore starts.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnlineSeenVectorsTest
{
    private static final String VECTORS = "../../../tools/presence/presence_vectors.json";
    private static final int NONE = ToxVars.TOX_CONNECTION.TOX_CONNECTION_NONE.value;
    private static final int TCP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_TCP.value;
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    private static final String KEY = "A1".repeat(32);
    private static final String GROUP = "ab".repeat(32);
    private static final long FRIEND = 4L;
    private static final long GROUP_NUMBER = 7L;
    private static final long PEER = 3L;
    private static final long NOW = 1_766_325_845_678L;

    // What stands in for the profile's rows and for toxcore.
    private final Map<String, String> rows = new LinkedHashMap<>();
    private final Set<String> memberRows = new HashSet<>();
    private final List<String> toContact = new ArrayList<>();
    private final List<String> toMember = new ArrayList<>();
    private final List<String> toGroup = new ArrayList<>();
    private final ArrayDeque<Runnable> later = new ArrayDeque<>();
    private Object profile = new Object();
    private int connection = NONE;
    private boolean takes = true;
    private boolean observer = false;
    private List<Long> connectedGroups = Collections.singletonList(GROUP_NUMBER);

    private GroupMessageTombstones.Rows rowsBefore;
    private GroupContactExchange.Scan scanBefore;
    private OnlineAsks.Members membersBefore;
    private Supplier<Object> profileBefore;
    private Executor writerBefore;
    private OnlineAsks.Shown shownBefore;
    private ContactIds.Friends friendsBefore;
    private OnlineAskSender.Groups groupsBefore;
    private OnlineAskSender.Later laterBefore;
    private OrmaDatabase ormaBefore;

    @Before
    public void standIn()
    {
        rowsBefore = OnlineAsks.ROWS;
        scanBefore = OnlineAsks.SCAN;
        membersBefore = OnlineAsks.MEMBERS;
        profileBefore = OnlineAsks.PROFILE;
        writerBefore = OnlineAsks.WRITER;
        shownBefore = OnlineAsks.SHOWN;
        friendsBefore = OnlineAskSender.FRIENDS;
        groupsBefore = OnlineAskSender.GROUPS;
        laterBefore = OnlineAskSender.LATER;
        ormaBefore = TrifaToxService.orma;

        OnlineAsks.ROWS = new GroupMessageTombstones.Rows()
        {
            @Override
            public boolean ready()
            {
                return true;
            }

            @Override
            public String get(final String key)
            {
                return rows.get(key);
            }

            @Override
            public void put(final String key, final String value)
            {
                rows.put(key, value);
            }

            @Override
            public void remove(final String key)
            {
                rows.remove(key);
            }
        };
        OnlineAsks.SCAN = (like, prefix) -> {
            final List<Map.Entry<String, String>> out = new ArrayList<>();
            for (final Map.Entry<String, String> row : rows.entrySet())
            {
                if (row.getKey().startsWith(prefix))
                {
                    out.add(new AbstractMap.SimpleEntry<>(row));
                }
            }
            return out;
        };
        OnlineAsks.MEMBERS = (groupId, memberKey) -> memberRows.contains(groupId + ":" + memberKey);
        OnlineAsks.PROFILE = () -> profile;
        OnlineAsks.WRITER = Runnable::run;
        OnlineAsks.SHOWN = new OnlineAsks.Shown()
        {
            @Override
            void everybody()
            {
            }

            @Override
            void contact(final String contactKey)
            {
            }

            @Override
            void member(final String groupId)
            {
            }
        };
        OnlineAskSender.FRIENDS = new ContactIds.Friends()
        {
            @Override
            public String ownAddress()
            {
                return null;
            }

            @Override
            public long[] friends()
            {
                return new long[]{FRIEND};
            }

            @Override
            public int connection(final long friendNumber)
            {
                return connection;
            }

            @Override
            public String keyOf(final long friendNumber)
            {
                return KEY;
            }

            @Override
            public boolean isRelay(final String friendKey)
            {
                return false;
            }

            @Override
            public boolean send(final long friendNumber, final byte[] packet)
            {
                assertEquals(FRIEND, friendNumber);
                toContact.add(hex(packet));
                return takes;
            }
        };
        OnlineAskSender.GROUPS = new OnlineAskSender.Groups()
        {
            @Override
            public List<Long> connected()
            {
                return connectedGroups;
            }

            @Override
            public boolean observer(final long groupNumber)
            {
                return observer;
            }

            @Override
            public boolean toMember(final long groupNumber, final long peerId, final byte[] packet)
            {
                assertEquals(PEER, peerId);
                toMember.add(hex(packet));
                return true;
            }

            @Override
            public boolean toAll(final long groupNumber, final byte[] packet)
            {
                toGroup.add(hex(packet));
                return true;
            }
        };
        OnlineAskSender.LATER = later::add;
    }

    @After
    public void putBack()
    {
        settle();
        OnlineAsks.ROWS = rowsBefore;
        OnlineAsks.SCAN = scanBefore;
        OnlineAsks.MEMBERS = membersBefore;
        OnlineAsks.PROFILE = profileBefore;
        OnlineAsks.WRITER = writerBefore;
        OnlineAsks.SHOWN = shownBefore;
        OnlineAskSender.FRIENDS = friendsBefore;
        OnlineAskSender.GROUPS = groupsBefore;
        OnlineAskSender.LATER = laterBefore;
        TrifaToxService.orma = ormaBefore;
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit().clear().commit();
    }

    /** The contact goes and every try that waits runs: nothing is owed after it. */
    private void settle()
    {
        connection = NONE;
        while (!later.isEmpty())
        {
            later.poll().run();
        }
    }

    /** A profile of its own, nobody connected, nothing sent yet. */
    private void fresh()
    {
        settle();
        rows.clear();
        memberRows.clear();
        profile = new Object();
        toContact.clear();
        toMember.clear();
        toGroup.clear();
        takes = true;
        observer = false;
        connectedGroups = Collections.singletonList(GROUP_NUMBER);
    }

    // ---- the packets and what they ask ----

    @Test
    public void the_settings_ask_what_the_vectors_say_in_packets_of_their_size()
    {
        final JsonObject vectors = vectors();
        assertEquals(1, vectors.get("version").getAsInt());
        final List<String> settings = new ArrayList<>();
        for (final JsonElement setting : vectors.getAsJsonArray("settings"))
        {
            settings.add(setting.getAsString());
        }
        final List<String> ours = new ArrayList<>();
        for (final OnlineSeenBy setting : OnlineSeenBy.values())
        {
            ours.add(setting.value);
            assertEquals(vectors.get("contactPacketSize").getAsInt(), setting.contactPacket().length);
            assertEquals(vectors.get("memberPacketSize").getAsInt(), setting.memberPacket().length);
        }
        assertEquals(settings, ours);
        assertEquals(vectors.get("contactPacketId").getAsInt(), OnlineSeenBy.PKT_CONTACT);
        assertEquals(vectors.get("memberPacketId").getAsInt(), OnlineSeenBy.PKT_MEMBER);
        assertEquals(vectors.get("recentlyMs").getAsLong(), AirPresence.RECENTLY_MS);
        assertEquals(vectors.get("weekMs").getAsLong(), AirPresence.WEEK_MS);
        assertEquals(vectors.get("monthMs").getAsLong(), AirPresence.MONTH_MS);
        assertEquals(vectors.get("backupKey").getAsString(), OnlineSeenBy.BACKUP_KEY);

        int cases = 0;
        for (final JsonObject c : cases("flags"))
        {
            final OnlineSeenBy setting = setting(c, "setting");
            assertEquals(name(c), c.get("contacts").getAsBoolean(), setting.asksContacts());
            assertEquals(name(c), c.get("members").getAsBoolean(), setting.asksMembers());
            cases++;
        }
        assertEquals(3, cases);
    }

    @Test
    public void a_packet_that_comes_changes_what_is_kept_as_the_vectors_say()
    {
        int cases = 0;
        for (final JsonObject c : cases("packets"))
        {
            fresh();
            final String name = name(c);
            final boolean member = "member".equals(c.get("from").getAsString());
            final byte[] data = unhex(c.get("hex").getAsString());
            final boolean before = c.get("before").getAsBoolean();
            said(member, before);
            assertEquals(name, before, asks(member));
            final Boolean read = member ? OnlineSeenBy.readMember(data, data.length)
                                        : OnlineSeenBy.readContact(data, data.length);
            assertEquals(name, c.get("taken").getAsBoolean(), read != null);
            if (read != null)
            {
                said(member, read);
            }
            else if (member)
            {
                // Not ours: it goes on as an unknown packet of the group, past the ones of Khandaq.
                assertFalse(name, OnlineAsks.onMemberPacket(GROUP_NUMBER, PEER, data, data.length));
            }
            assertEquals(name, c.get("after").getAsBoolean(), asks(member));
            cases++;
        }
        assertEquals(36, cases);
    }

    private static void said(final boolean member, final boolean asks)
    {
        if (member)
        {
            OnlineAsks.memberSaid(GROUP, KEY, asks);
        }
        else
        {
            OnlineAsks.contactSaid(KEY, asks);
        }
    }

    private static boolean asks(final boolean member)
    {
        return member ? OnlineAsks.memberAsks(GROUP, KEY) : OnlineAsks.contactAsks(KEY);
    }

    // ---- when they go ----

    @Test
    public void the_packets_go_when_the_vectors_say()
    {
        int cases = 0;
        for (final JsonObject c : cases("sends"))
        {
            fresh();
            final String name = name(c);
            final OnlineSeenBy setting = setting(c, "setting");
            final OnlineSeenBy before = c.get("before").isJsonNull() ? setting : setting(c, "before");
            if (c.get("changed").getAsBoolean())
            {
                rows.put(OnlineAsks.SETTING_ROW, before.value);
            }
            observer = c.get("observer").getAsBoolean();
            switch (c.get("event").getAsString())
            {
                case "contactOnline":
                    connection = UDP;
                    OnlineAskSender.onConnectionChanged(FRIEND, KEY, NONE, UDP);
                    break;
                case "contactLink":
                    connection = UDP;
                    OnlineAskSender.onConnectionChanged(FRIEND, KEY, TCP, UDP);
                    break;
                case "memberJoined":
                    OnlineAskSender.memberJoined(GROUP_NUMBER, PEER);
                    break;
                case "settingChosen":
                    connection = UDP;
                    OnlineAsks.choose(setting);
                    break;
                case "roleGiven":
                    // Nothing is wired to a role given here: a member who joined while we were an observer is told
                    // at their next join (docs/DESIGN-online-badge.md 12.2).
                    break;
                default:
                    fail(name);
            }
            assertEquals(name, expected(c, "contact"), toContact);
            assertEquals(name, expected(c, "member"), toMember);
            assertEquals(name, expected(c, "group"), toGroup);
            assertEquals(name, c.get("changedAfter").getAsBoolean(), OnlineAsks.told() != null);
            if (OnlineAsks.told() != null)
            {
                assertEquals(name, setting.value, rows.get(OnlineAsks.SETTING_ROW));
            }
            cases++;
        }
        assertEquals(20, cases);
    }

    @Test
    public void a_packet_refused_goes_again_with_the_setting_of_that_moment()
    {
        int cases = 0;
        for (final JsonObject c : cases("refused"))
        {
            fresh();
            // The contact's packets alone: no group is connected.
            connectedGroups = Collections.emptyList();
            rows.put(OnlineAsks.SETTING_ROW, setting(c, "setting").value);
            int index = 0;
            for (final JsonElement e : c.getAsJsonArray("steps"))
            {
                final JsonObject step = e.getAsJsonObject();
                final String what = step.get("step").getAsString();
                takes = step.get("takes").getAsBoolean();
                toContact.clear();
                switch (what)
                {
                    case "online":
                        connection = UDP;
                        OnlineAskSender.onConnectionChanged(FRIEND, KEY, NONE, UDP);
                        break;
                    case "offline":
                        connection = NONE;
                        OnlineAskSender.onConnectionChanged(FRIEND, KEY, UDP, NONE);
                        break;
                    case "link":
                        OnlineAskSender.onConnectionChanged(FRIEND, KEY, TCP, UDP);
                        break;
                    case "again":
                        // The try that waits, about a second later; one it leaves for later is the next step's.
                        final Runnable next = later.poll();
                        if (next != null)
                        {
                            next.run();
                        }
                        break;
                    default:
                        OnlineAsks.choose(OnlineSeenBy.of(what));
                        break;
                }
                assertEquals(name(c) + ", step " + index + " " + what, expected(step, "gives"), toContact);
                index++;
            }
            assertTrue(name(c), toGroup.isEmpty() && toMember.isEmpty());
            cases++;
        }
        assertEquals(9, cases);
    }

    // ---- what is kept ----

    @Test
    public void a_request_of_a_member_stands_where_the_vectors_say()
    {
        final String row = OnlineAsks.MEMBER_ROW + GROUP + ":" + KEY;
        int cases = 0;
        for (final JsonObject c : cases("kept"))
        {
            fresh();
            int index = 0;
            for (final JsonElement e : c.getAsJsonArray("steps"))
            {
                final JsonObject step = e.getAsJsonObject();
                final String what = step.get("step").getAsString();
                switch (what)
                {
                    case "row":
                        memberRows.add(GROUP + ":" + KEY);
                        OnlineAsks.memberRowWritten(GROUP, KEY);
                        break;
                    case "asks":
                    case "shown":
                        OnlineAsks.memberSaid(GROUP, KEY, "asks".equals(what));
                        break;
                    case "gone":
                        memberRows.remove(GROUP + ":" + KEY);
                        OnlineAsks.memberGone(GROUP, KEY);
                        break;
                    case "restart":
                        // The same database opened again: what is kept is read from it.
                        profile = new Object();
                        break;
                    case "offline":
                    case "observer":
                        // Neither touches what a member asked.
                        break;
                    default:
                        fail(name(c) + " " + what);
                }
                final String stands = !OnlineAsks.memberAsks(GROUP, KEY) ? null
                                                                          : rows.containsKey(row) ? "disk" : "memory";
                final String label = name(c) + ", step " + index + " " + what;
                assertEquals(label, text(step, "stands"), stands);
                if (stands == null)
                {
                    assertFalse(label, rows.containsKey(row));
                }
                index++;
            }
            cases++;
        }
        assertEquals(8, cases);
    }

    // ---- what is shown ----

    @Test
    public void whose_presence_is_approximate_and_who_is_named_online_in_a_group()
    {
        int cases = 0;
        for (final JsonObject c : cases("approximate"))
        {
            final String name = name(c);
            final OnlineSeenBy setting = setting(c, "setting");
            final boolean asks = c.get("asks").getAsBoolean();
            final boolean got;
            if ("contact".equals(c.get("who").getAsString()))
            {
                // A date from before a restore or an import: this device has none, its own dates go with the file
                // (ProfileStore, HelperFriend.forget_last_seen_dates); iOS and the desktop read one from the Tox save.
                got = AirPresence.ofContact(setting, asks) || c.get("dateFromFile").getAsBoolean();
            }
            else
            {
                final Boolean contactAsks = c.get("contactAsks").isJsonNull() ? null
                                                                             : c.get("contactAsks").getAsBoolean();
                final boolean contactOnline = !c.get("contactOnline").isJsonNull()
                                              && c.get("contactOnline").getAsBoolean();
                got = AirPresence.ofMember(setting, asks, contactAsks, contactOnline);
            }
            assertEquals(name, c.get("approximate").getAsBoolean(), got);
            cases++;
        }
        assertEquals(22, cases);

        cases = 0;
        for (final JsonObject c : cases("named"))
        {
            assertEquals(name(c), c.get("named").getAsBoolean(),
                         AirPresence.named(setting(c, "setting"), c.get("contactAsks").getAsBoolean(),
                                           c.get("memberAsks").getAsBoolean()));
            cases++;
        }
        assertEquals(6, cases);

        cases = 0;
        for (final JsonObject c : cases("offered"))
        {
            assertEquals(name(c), c.get("asOnline").getAsBoolean(),
                         AirPresence.offeredAsOnline(c.get("online").getAsBoolean(),
                                                     c.get("approximate").getAsBoolean()));
            cases++;
        }
        assertEquals(4, cases);
    }

    @Test
    public void the_dot_and_the_words_follow_the_vectors()
    {
        int cases = 0;
        for (final JsonObject c : cases("dot"))
        {
            final AirPresence.Tile tile = AirPresence.Tile.valueOf(c.get("tile").getAsString()
                                                                    .toUpperCase(Locale.ROOT));
            assertEquals(name(c), c.get("shows").getAsBoolean(),
                         AirPresence.dot(tile, c.get("online").getAsBoolean(), c.get("ownNodeOnline").getAsBoolean(),
                                         c.get("approximate").getAsBoolean()));
            cases++;
        }
        assertEquals(14, cases);

        cases = 0;
        for (final JsonObject c : cases("words"))
        {
            final Long ago = c.get("seenMsAgo").isJsonNull() ? null : c.get("seenMsAgo").getAsLong();
            final AirPresence.Word word = AirPresence.word(c.get("online").getAsBoolean(), ago);
            assertEquals(name(c), c.get("word").getAsString(), word.name().toLowerCase(Locale.ROOT));
            cases++;
        }
        assertEquals(13, cases);
        assertEquals(org.khandaq.messenger.R.string.air_seen_recently, AirPresence.Word.RECENTLY.text);
        assertEquals(org.khandaq.messenger.R.string.air_seen_long_ago, AirPresence.Word.LONG.text);
    }

    @Test
    public void the_members_stand_in_the_order_and_the_parts_of_the_vectors()
    {
        final Map<String, Integer> roles = new HashMap<>();
        roles.put("founder", AirGroupModel.ROLE_FOUNDER);
        roles.put("moderator", AirGroupModel.ROLE_MODERATOR);
        roles.put("member", AirGroupModel.ROLE_USER);
        roles.put("observer", AirGroupModel.ROLE_OBSERVER);
        int cases = 0;
        for (final JsonObject c : cases("order"))
        {
            final List<AirGroupModel.Member> live = new ArrayList<>();
            final List<AirGroupModel.Member> known = new ArrayList<>();
            for (final JsonElement e : c.getAsJsonArray("members"))
            {
                final JsonObject m = e.getAsJsonObject();
                final String name = m.get("name").getAsString();
                final boolean online = m.get("online").getAsBoolean();
                final long seen = m.get("seenMsAgo").isJsonNull() ? 0L : NOW - m.get("seenMsAgo").getAsLong();
                // Toxcore lists those online; this device keeps the others with when it last saw them.
                (online ? live : known).add(new AirGroupModel.Member(name.toUpperCase(Locale.ROOT), name,
                                                                     roles.get(m.get("role").getAsString()), online,
                                                                     seen, false, m.get("approximate").getAsBoolean()));
            }
            final GroupMemberCounts counts = GroupMemberCounts.of(AirGroupModel.PRIVACY_PRIVATE, true, NOW, null,
                                                                  live, known, Collections.<String>emptyList(),
                                                                  Collections.<String>emptyList(), live.size());
            assertEquals(name(c), strings(c, "current"), names(counts.current));
            assertEquals(name(c), strings(c, "old"), names(counts.old));
            cases++;
        }
        assertEquals(6, cases);
    }

    @Test
    public void the_chat_list_under_each_setting_follows_the_vectors()
    {
        int cases = 0;
        for (final JsonObject c : cases("list"))
        {
            final String name = name(c);
            final OnlineSeenBy setting = setting(c, "setting");
            final NetworkState own = c.get("ownNodeOnline").getAsBoolean() ? NetworkState.DIRECT : NetworkState.OFFLINE;
            // The rows as the repository gives them: approximate for everybody while we ask contacts.
            final boolean approximate = AirPresence.ofContact(setting, false);
            final Entry here = person("a", "Amina", Reach.DIRECT.shownAs(approximate).known(own));
            final Entry away = person("b", "Bilal", Reach.away(600).shownAs(approximate).known(own));
            final Snapshot all = ListBuilder.build(Arrays.asList(here, away), Collections.<Request>emptyList(),
                                                   Collections.<MessageHit>emptyList(), Filter.ALL, "", own, setting);
            final Set<SectionKind> kinds = new HashSet<>();
            for (final Section section : all.sections)
            {
                kinds.add(section.kind);
            }
            // PRS-03 (DESIGN-online-badge.md section 4): since 22.12.2026 All stands by presence nowhere, and so the
            // cases say. Android takes that in a task of its own; till then its All goes by presence while our node is
            // online and we see who is (ListBuilder), as the cases said before, and that is held here as it is.
            final boolean beforePrs03 = own.isOnline() && !setting.asksContacts();
            if (c.get("byPresence").getAsBoolean() || beforePrs03)
            {
                assertEquals(name, new HashSet<>(Arrays.asList(SectionKind.LIVE, SectionKind.AWAY)), kinds);
            }
            else
            {
                assertEquals(name, Collections.singleton(SectionKind.CHATS), kinds);
            }
            // The Online filter with no row to show: Bilal is away, and Amina is not there at all.
            final Snapshot online = ListBuilder.build(Collections.singletonList(away), Collections.<Request>emptyList(),
                                                      Collections.<MessageHit>emptyList(), Filter.ONLINE,
                                                      c.get("searching").getAsBoolean() ? "zz" : "", own, setting);
            assertTrue(name, online.sections.isEmpty());
            assertEquals(name, c.get("emptyOnline").getAsString(), emptyName(online.emptyState));
            cases++;
        }
        assertEquals(7, cases);
    }

    private static Entry person(final String id, final String title, final Reach reach)
    {
        return new Entry(AirRepository.FRIEND_PREFIX + id.toUpperCase(Locale.ROOT).repeat(64), EntryKind.DIRECT, title,
                         reach, "", PreviewStyle.MESSAGE, null, "", 1L, 0, 0, false, null, AirModel.Tone.index(id));
    }

    private static String emptyName(final AirModel.EmptyState state)
    {
        if (state == null)
        {
            return null;
        }
        switch (state)
        {
            case NO_ONLINE:
                return "noOnline";
            case PRESENCE_HIDDEN:
                return "presenceHidden";
            case PRESENCE_UNKNOWN:
                return "presenceUnknown";
            case NO_MATCH:
                return "noMatch";
            default:
                return state.name();
        }
    }

    // ---- the backup ----

    @Test
    public void the_setting_goes_into_a_backup_only_once_it_was_changed()
    {
        int cases = 0;
        for (final JsonObject c : cases("backupWrites"))
        {
            final OnlineSeenBy told = c.get("changed").getAsBoolean() ? setting(c, "setting") : null;
            final Map<String, Object> section = BackupExport.profileSection(Collections.<String>emptyList(), 0L, false,
                                                                            told);
            final JsonObject written = section == null ? new JsonObject() : JsonParser.parseString(
                    new String(BackupContent.json(section), StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals(name(c), c.getAsJsonObject("profile"), written);
            cases++;
        }
        assertEquals(4, cases);
        // What a profile gives the backup: the setting as told, none while it was never changed.
        fresh();
        assertNull(OnlineAsks.told());
        OnlineAsks.choose(OnlineSeenBy.CONTACTS);
        assertEquals(OnlineSeenBy.CONTACTS, OnlineAsks.told());
    }

    @Test
    public void a_restore_takes_the_three_values_and_always_marks_the_setting_changed() throws Exception
    {
        int cases = 0;
        for (final JsonObject c : cases("backupReads"))
        {
            final String name = name(c);
            final OnlineSeenBy read = BackupContent.checkOnlineSeenBy(
                    c.getAsJsonObject("profile").toString().getBytes(StandardCharsets.UTF_8));
            assertEquals(name, c.get("setting").getAsString(), read.value);
            TrifaToxService.orma = new InMemoryOrma();
            final AndroidBackupImport restore = new AndroidBackupImport(RuntimeEnvironment.getApplication());
            restore.onlineSeenBy(read);
            restore.onlineSeenByRow();
            assertEquals(name, c.get("changed").getAsBoolean(),
                         HelperGeneric.get_g_opts(OnlineAsks.SETTING_ROW) != null);
            assertEquals(name, read.value, HelperGeneric.get_g_opts(OnlineAsks.SETTING_ROW));
            cases++;
        }
        assertEquals(9, cases);
        // A backup without a section "profile" at all: the row says Everyone all the same.
        TrifaToxService.orma = new InMemoryOrma();
        new AndroidBackupImport(RuntimeEnvironment.getApplication()).onlineSeenByRow();
        assertEquals("everyone", HelperGeneric.get_g_opts(OnlineAsks.SETTING_ROW));
    }

    /**
     * onlineSeenBy.lines of the backup's vectors (docs/PROFILE-BACKUP.md 4.3): the line read as the reference reads it.
     */
    @Test
    public void the_setting_in_a_profile_line_reads_as_the_backup_reference_reads_it() throws Exception
    {
        final com.google.gson.JsonArray lines = ProfileRestoreTest.vectors().getAsJsonObject("onlineSeenBy")
                                                                  .getAsJsonArray("lines");
        assertEquals(10, lines.size());
        int kept = 0;
        for (final JsonElement element : lines)
        {
            final JsonObject c = element.getAsJsonObject();
            final String name = c.get("case").getAsString();
            final byte[] line = c.get("line").getAsString().getBytes(StandardCharsets.UTF_8);
            final JsonObject reads = c.getAsJsonObject("reads");
            // Left out, it reads as a profile that never changed the setting.
            final String setting = reads.has("onlineSeenBy") ? reads.get("onlineSeenBy").getAsString() : "everyone";
            assertEquals(name, setting, BackupContent.checkOnlineSeenBy(line).value);
            assertEquals(name, reads.getAsJsonArray("blocked").size(), BackupContent.checkProfile(line).size());
            assertEquals(name, reads.has("communityHintSeen"), BackupContent.checkCommunityHintSeen(line));
            kept += reads.has("onlineSeenBy") ? 1 : 0;
        }
        assertEquals("kept and left out", 4, kept);
    }

    /**
     * Rule 2 of 12.9: a profile from a backup or a Tox save counts as one whose setting was changed, before toxcore
     * starts, and keeps nothing of what others asked; rule 3: and no contact's date. A profile made here does not.
     */
    @Test
    public void a_profile_that_came_from_a_file_tells_everybody_the_setting_again() throws Exception
    {
        final Context context = RuntimeEnvironment.getApplication();
        final ProfileStore.Opener openerBefore = ProfileStore.opener;
        final ProfileStore.Files filesBefore = ProfileStore.files;
        final File database = new File(ProfileStore.databasePath(context));
        final File save = new File(Spaces.savedataDir(context), "savedata.tox");
        final FriendList[] friend = new FriendList[1];
        ProfileStore.opener = (path, key) -> {
            final InMemoryOrma orma = new InMemoryOrma();
            final FriendList row = new FriendList();
            row.tox_public_key_string = KEY;
            row.last_online_timestamp = NOW - 60_000L;
            row.last_online_timestamp_real = NOW - 60_000L;
            orma.insertIntoFriendList(row);
            TrifaToxService.orma = orma;
            friend[0] = row;
        };
        ProfileStore.appearance = new ProfileAppearanceTest.Row(null);
        ProfileStore.files = new MountedFiles();
        //noinspection ResultOfMethodCallIgnored
        database.delete();
        //noinspection ResultOfMethodCallIgnored
        save.delete();
        try
        {
            // A new profile: no save before its database.
            fresh();
            ProfileStore.open(context, "0123456789abcdef", true);
            assertNull("a new profile", OnlineAsks.told());
            assertEquals(NOW - 60_000L, lastSeen());

            // A Tox save moved in at the first start, or into the second space: there before its database.
            fresh();
            Files.write(save.toPath(), new byte[]{1, 2, 3});
            OnlineAsks.contactSaid(KEY, true);
            ProfileStore.open(context, "0123456789abcdef", true);
            assertEquals(OnlineSeenBy.EVERYONE, OnlineAsks.told());
            assertEquals("everyone", rows.get(OnlineAsks.SETTING_ROW));
            assertFalse("what was asked of the profile before is gone", OnlineAsks.contactAsks(KEY));
            assertEquals(TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE, lastSeen());

            // A backup or a Tox save put in place of the profile: the database is there, the setting as it came.
            fresh();
            existing(database);
            rows.put(OnlineAsks.SETTING_ROW, "contacts");
            PreferenceManager.getDefaultSharedPreferences(context).edit()
                             .putBoolean(MainActivity.PREF_IDENTITY_REANCHOR_ONCE, true).commit();
            ProfileStore.open(context, "0123456789abcdef", true);
            assertEquals(OnlineSeenBy.CONTACTS, OnlineAsks.told());
            assertEquals(TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE, lastSeen());

            // The same profile opened again, once its identity loaded: nothing changes.
            fresh();
            PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit();
            OnlineAsks.contactSaid(KEY, true);
            ProfileStore.open(context, "0123456789abcdef", true);
            assertNull(OnlineAsks.told());
            assertTrue(OnlineAsks.contactAsks(KEY));
            assertEquals(NOW - 60_000L, lastSeen());
        }
        finally
        {
            ProfileStore.opener = openerBefore;
            ProfileStore.files = filesBefore;
            ProfileStore.appearance = null;
            ProfileAppearance.close();
            //noinspection ResultOfMethodCallIgnored
            database.delete();
            //noinspection ResultOfMethodCallIgnored
            save.delete();
        }
    }

    /** The file store, mounted already, that an open takes as it is: IOCipher's class loads a native library. */
    private static final class MountedFiles implements ProfileStore.Files
    {
        @Override
        public void take()
        {
        }

        @Override
        public boolean isMounted()
        {
            return true;
        }

        @Override
        public void mount(@NonNull final String path, @NonNull final String key)
        {
            throw new AssertionError("a mounted store is not mounted again");
        }

        @Override
        public void createNewContainer(@NonNull final String path, @NonNull final String key)
        {
            throw new AssertionError("a mounted store is not made again");
        }

        @Override
        public void mount(@NonNull final String key)
        {
            throw new AssertionError("a mounted store is not mounted again");
        }
    }

    private static long lastSeen()
    {
        final FriendList row = TrifaToxService.orma.selectFromFriendList().tox_public_key_stringEq(KEY).toList().get(0);
        assertEquals(row.last_online_timestamp, row.last_online_timestamp_real);
        return row.last_online_timestamp;
    }

    private static void existing(final File database) throws IOException
    {
        //noinspection ResultOfMethodCallIgnored
        database.getParentFile().mkdirs();
        Files.write(database.toPath(), new byte[1024]);
    }

    // ---- helpers ----

    private static JsonObject vectors()
    {
        try
        {
            final File file = new File(VECTORS);
            assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
            return JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                             .getAsJsonObject();
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
    }

    private static List<JsonObject> cases(final String kind)
    {
        final List<JsonObject> out = new ArrayList<>();
        for (final JsonElement e : vectors().getAsJsonObject("cases").getAsJsonArray(kind))
        {
            out.add(e.getAsJsonObject());
        }
        return out;
    }

    private static String name(final JsonObject c)
    {
        return c.get("name").getAsString();
    }

    private static OnlineSeenBy setting(final JsonObject c, final String key)
    {
        final String value = c.get(key).getAsString();
        final OnlineSeenBy setting = OnlineSeenBy.of(value);
        assertEquals(value, setting.value);
        return setting;
    }

    private static String text(final JsonObject c, final String key)
    {
        return c.get(key).isJsonNull() ? null : c.get(key).getAsString();
    }

    private static List<String> expected(final JsonObject c, final String key)
    {
        final String hex = text(c, key);
        return hex == null ? Collections.<String>emptyList() : Collections.singletonList(hex);
    }

    private static List<String> strings(final JsonObject c, final String key)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : c.getAsJsonArray(key))
        {
            out.add(e.getAsString());
        }
        return out;
    }

    private static List<String> names(final List<AirGroupModel.Member> members)
    {
        final List<String> out = new ArrayList<>();
        for (final AirGroupModel.Member member : members)
        {
            out.add(member.name);
        }
        return out;
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder();
        for (final byte b : bytes)
        {
            out.append(String.format(Locale.ROOT, "%02X", b & 0xff));
        }
        return out.toString();
    }

    private static byte[] unhex(final String hex)
    {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }
}
