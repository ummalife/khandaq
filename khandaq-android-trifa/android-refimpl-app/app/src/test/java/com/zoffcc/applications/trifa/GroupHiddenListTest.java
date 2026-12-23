package com.zoffcc.applications.trifa;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;

import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-31, docs/GROUP-HIDDEN-LIST.md): a group's hidden member list on a device (GroupHiddenList), with
 * toxcore, the clock and the list's thread played here and the state in the app's preferences: a state taken from a
 * founder or moderator with its line, one caught up without a line, one of an ordinary member dropped, what a peer
 * that joins gets and when, our own change with its line and its 30 s, who may change it, Khandaq Community, the
 * state gone with its group, what the screens ask, and the authors of the group's log, rows nobody confirmed left out
 * (GRP-29).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupHiddenListTest
{
    static final String GROUP = "ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12cd34ef56ab12";
    static final long NUMBER = 7L;
    static final long NOW_MS = 1_765_843_200_000L;
    static final String FOUNDER = "1111111111111111111111111111111111111111111111111111111111111111";
    static final String MODERATOR = "3333333333333333333333333333333333333333333333333333333333333333";
    static final String USER = "6666666666666666666666666666666666666666666666666666666666666666";
    static final String NEWCOMER = "8888888888888888888888888888888888888888888888888888888888888888";
    /** A key with letters, written lower case in the log. */
    static final String AUTHOR = "ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789";
    /** A group of its own for the authors, whose read is kept a few seconds per group. */
    static final String AUTHORS_GROUP = "cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd0001";
    /** Another group of its own for the authors, for the rows nobody confirmed (GRP-29). */
    static final String UNCONFIRMED_AUTHORS_GROUP = "cdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcdcd0002";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private Toxless tox;
    private GroupHiddenList list;

    @Before
    public void setUp()
    {
        tox = new Toxless();
        tox.prefs.edit().clear().commit();
        list = new GroupHiddenList(tox);
        GroupHiddenList.use(list);
    }

    @After
    public void tearDown()
    {
        GroupHiddenList.use(null);
    }

    // ---- what comes ----

    @Test
    public void a_moderators_change_is_held_and_says_its_line()
    {
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));

        assertEquals(new GroupHiddenListRules.State(nowS(), true), list.held(GROUP));
        assertTrue(GroupHiddenList.isHidden(GROUP));
        assertEquals(Collections.singletonList("line 1 hidden"), tox.lines);
        assertEquals(Collections.singletonList(GROUP), tox.changed);
        assertTrue("hidden from an ordinary member", GroupHiddenList.hiddenFrom(GROUP));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertFalse("never from a founder or moderator", GroupHiddenList.hiddenFrom(GROUP));
        assertTrue("nothing goes back", tox.sent.isEmpty());

        // Shown again, later: held, with its own line.
        tox.advance(60_000L);
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), false)));
        assertFalse(GroupHiddenList.isHidden(GROUP));
        assertEquals(Arrays.asList("line 1 hidden", "line 1 shown"), tox.lines);
    }

    @Test
    public void a_state_that_catches_a_member_up_is_held_without_a_line()
    {
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        receive(1, GroupHiddenListRules.statePacket(false, new GroupHiddenListRules.State(nowS() - 3600L, true)));
        assertTrue(GroupHiddenList.isHidden(GROUP));
        assertTrue("no bit 0: no line", tox.lines.isEmpty());
        assertEquals(1, tox.changed.size());

        // A change that changes nothing shown adds no line either.
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));
        assertEquals(new GroupHiddenListRules.State(nowS(), true), list.held(GROUP));
        assertTrue(tox.lines.isEmpty());
    }

    @Test
    public void the_state_of_an_ordinary_member_or_an_older_one_changes_nothing()
    {
        tox.peer(2, USER, GroupPhotoRules.ROLE_USER);
        receive(2, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));
        assertNull(list.held(GROUP));
        assertFalse(GroupHiddenList.hiddenFrom(GROUP));

        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS() - 10L, false)));
        assertTrue("the older state lost", GroupHiddenList.isHidden(GROUP));
        assertEquals(Collections.singletonList("line 1 hidden"), tox.lines);
        assertEquals(1, tox.changed.size());

        // A packet of another length is dropped by its bytes.
        final byte[] longer = Arrays.copyOf(GroupHiddenListRules.statePacket(true,
                new GroupHiddenListRules.State(nowS() + 5L, false)), GroupHiddenListRules.STATE_SIZE + 1);
        receive(1, longer);
        assertTrue(GroupHiddenList.isHidden(GROUP));
    }

    @Test
    public void khandaq_community_holds_nothing_sends_nothing_and_offers_no_switch()
    {
        tox.groupId = KhandaqCommunity.CHAT_ID;
        tox.peer(1, MODERATOR, GroupPhotoRules.ROLE_MODERATOR);
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));
        assertNull(list.held(KhandaqCommunity.CHAT_ID));
        assertFalse(GroupHiddenList.hiddenFrom(KhandaqCommunity.CHAT_ID));
        assertTrue(tox.lines.isEmpty());

        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        assertEquals(GroupHiddenList.Result.NOT_ALLOWED, GroupHiddenList.allowed(KhandaqCommunity.CHAT_ID));
        assertEquals(GroupHiddenList.Result.NOT_ALLOWED, GroupHiddenList.set(KhandaqCommunity.CHAT_ID, true));
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);
        GroupHiddenList.onPeerJoined(NUMBER, 5);
        tox.advance(20_000L);
        assertTrue(tox.sent.isEmpty());
    }

    // ---- a peer that joins ----

    @Test
    public void a_peer_that_joins_gets_the_state_at_once_and_again_5_to_11_s_later()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        final long setAt = nowS() - 100L;
        tox.prefs.edit().putLong("at:" + GROUP, setAt).putBoolean("hidden:" + GROUP, true).commit();
        tox.randomValue = 3250;
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);

        GroupHiddenList.onPeerJoined(NUMBER, 5);
        assertEquals(Collections.singletonList("to 5 hidden"), tox.sentNames());
        tox.advance(8_249L);
        assertEquals(1, tox.sent.size());
        tox.advance(1L);
        assertEquals(Arrays.asList("to 5 hidden", "to 5 hidden"), tox.sentNames());
        assertEquals(setAt, GroupHiddenListRules.readState(tox.sent.get(1).packet).state.setAt);
        tox.advance(60_000L);
        assertEquals("two sends, no more", 2, tox.sent.size());
    }

    @Test
    public void a_peer_that_joins_gets_nothing_from_an_ordinary_member_from_nobody_without_a_state_or_once_gone()
    {
        tox.peer(5, NEWCOMER, GroupPhotoRules.ROLE_USER);
        tox.prefs.edit().putLong("at:" + GROUP, nowS()).putBoolean("hidden:" + GROUP, true).commit();
        GroupHiddenList.onPeerJoined(NUMBER, 5);
        tox.advance(20_000L);
        assertTrue("an ordinary member sends nothing", tox.sent.isEmpty());

        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        tox.prefs.edit().clear().commit();
        GroupHiddenList.onPeerJoined(NUMBER, 5);
        tox.advance(20_000L);
        assertTrue("no state held: nothing", tox.sent.isEmpty());

        tox.prefs.edit().putLong("at:" + GROUP, nowS()).putBoolean("hidden:" + GROUP, false).commit();
        GroupHiddenList.onPeerJoined(NUMBER, 5);
        assertEquals(Collections.singletonList("to 5 shown"), tox.sentNames());
        tox.gone(5);
        tox.advance(20_000L);
        assertEquals("the peer left: the second send is not made", 1, tox.sent.size());
    }

    // ---- our own change ----

    @Test
    public void our_change_is_held_says_our_line_and_goes_to_the_group()
    {
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        assertEquals(GroupHiddenList.Result.DONE, GroupHiddenList.allowed(GROUP));
        assertEquals(GroupHiddenList.Result.DONE, GroupHiddenList.set(GROUP, true));
        assertEquals(new GroupHiddenListRules.State(nowS(), true), list.held(GROUP));
        assertEquals(Collections.singletonList("line -1 hidden"), tox.lines);
        assertEquals(Collections.singletonList("group change hidden"), tox.sentNames());
        assertEquals(Collections.singletonList(GROUP), tox.changed);
        assertFalse("our own list stays whole", GroupHiddenList.hiddenFrom(GROUP));

        // The value the switch shows already: nothing changes, nothing goes.
        assertEquals(GroupHiddenList.Result.DONE, GroupHiddenList.set(GROUP, true));
        assertEquals(1, tox.lines.size());
        assertEquals(1, tox.sent.size());
    }

    @Test
    public void changes_made_within_30_s_go_once_at_their_end_the_last_one_alone()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        GroupHiddenList.set(GROUP, true);
        tox.advance(5_000L);
        GroupHiddenList.set(GROUP, false);
        tox.advance(5_000L);
        GroupHiddenList.set(GROUP, true);
        final GroupHiddenListRules.State last = list.held(GROUP);
        assertEquals(new GroupHiddenListRules.State(nowS(), true), last);
        assertEquals("each change has its line", Arrays.asList("line -1 hidden", "line -1 shown", "line -1 hidden"),
                     tox.lines);
        assertEquals(1, tox.sent.size());

        tox.advance(19_999L);
        assertEquals(1, tox.sent.size());
        tox.advance(1L);
        assertEquals(Arrays.asList("group change hidden", "group change hidden"), tox.sentNames());
        assertEquals(last, GroupHiddenListRules.readState(tox.sent.get(1).packet).state);
        tox.advance(120_000L);
        assertEquals(2, tox.sent.size());
    }

    @Test
    public void a_newer_state_of_another_moderator_meanwhile_is_not_overwritten_by_our_waiting_change()
    {
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.peer(1, FOUNDER, GroupPhotoRules.ROLE_FOUNDER);
        GroupHiddenList.set(GROUP, true);
        tox.advance(5_000L);
        GroupHiddenList.set(GROUP, false);
        tox.advance(5_000L);
        receive(1, GroupHiddenListRules.statePacket(true, new GroupHiddenListRules.State(nowS(), true)));
        tox.advance(30_000L);
        assertEquals("ours waited and lost to the founder's", Collections.singletonList("group change hidden"),
                     tox.sentNames());
        assertTrue(GroupHiddenList.isHidden(GROUP));
    }

    @Test
    public void a_change_is_refused_to_an_ordinary_member_and_while_the_group_is_not_connected()
    {
        assertEquals(GroupHiddenList.Result.NOT_ALLOWED, GroupHiddenList.set(GROUP, true));
        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        tox.connected = false;
        assertEquals(GroupHiddenList.Result.NOT_CONNECTED, GroupHiddenList.allowed(GROUP));
        assertEquals(GroupHiddenList.Result.NOT_CONNECTED, GroupHiddenList.set(GROUP, true));
        assertNull(list.held(GROUP));
        assertTrue(tox.lines.isEmpty());
        assertTrue(tox.sent.isEmpty());
        assertEquals(GroupHiddenList.Result.NOT_ALLOWED, GroupHiddenList.set("not a group", true));
    }

    // ---- gone ----

    @Test
    public void the_state_goes_with_its_group_and_every_state_with_the_profile()
    {
        tox.selfRole = GroupPhotoRules.ROLE_FOUNDER;
        GroupHiddenList.set(GROUP, true);
        GroupHiddenList.groupGone(GROUP.toUpperCase());
        assertNull(list.held(GROUP));
        assertFalse(GroupHiddenList.isHidden(GROUP));

        tox.advance(60_000L);
        GroupHiddenList.set(GROUP, true);
        assertEquals("its pace went with it: at once", 2, tox.sent.size());
        tox.advance(5_000L);
        GroupHiddenList.set(GROUP, false);
        tox.prefs.edit().putLong("at:" + AUTHORS_GROUP, 5L).commit();
        GroupHiddenList.everythingGone();
        assertTrue(tox.prefs.getAll().isEmpty());
        tox.advance(60_000L);
        assertEquals("the change that waited went with them", 2, tox.sent.size());
    }

    // ---- what the screens ask ----

    @Test
    public void the_service_lines_while_the_list_is_hidden_from_us()
    {
        assertTrue(GroupHiddenList.writesPeerLines(GROUP));
        assertTrue(GroupHiddenList.writesRoleLine(GROUP, false, GroupPhotoRules.ROLE_USER));

        tox.prefs.edit().putLong("at:" + GROUP, nowS()).putBoolean("hidden:" + GROUP, true).commit();
        assertFalse("join, exit and name of another member", GroupHiddenList.writesPeerLines(GROUP));
        assertTrue(GroupHiddenList.writesRoleLine(GROUP, false, GroupPhotoRules.ROLE_MODERATOR));
        assertFalse(GroupHiddenList.writesRoleLine(GROUP, false, GroupPhotoRules.ROLE_USER));
        assertFalse(GroupHiddenList.writesRoleLine(GROUP, false, GroupPhotoRules.ROLE_OBSERVER));
        assertTrue("our own, whatever the list",
                   GroupHiddenList.writesRoleLine(GROUP, true, GroupPhotoRules.ROLE_USER));
        assertTrue(GroupHiddenList.writesRoleLine(GROUP, true, GroupPhotoRules.ROLE_OBSERVER));

        tox.selfRole = GroupPhotoRules.ROLE_MODERATOR;
        assertTrue("a moderator's list is whole", GroupHiddenList.writesPeerLines(GROUP));
        assertTrue(GroupHiddenList.writesRoleLine(GROUP, false, GroupPhotoRules.ROLE_USER));
        assertTrue("a group we left reads as an ordinary member's (rule 4)", GroupHiddenList.hiddenFrom(GROUP, -1));
    }

    @Test
    public void a_key_not_of_64_hex_digits_hides_nobody_and_one_whose_role_nothing_knows_is_hidden()
    {
        final int user = GroupPhotoRules.ROLE_USER;
        assertFalse("a list not hidden hides nobody", GroupHiddenList.hidesMember(GROUP, NUMBER, user, AUTHOR));

        tox.prefs.edit().putLong("at:" + GROUP, nowS()).putBoolean("hidden:" + GROUP, true).commit();
        // Not a member's key, so nobody's: it hides nobody, as on iOS and the desktop.
        final String[] notKeys = {null, "", "../x", USER.substring(1), USER + "6", "ZZ" + USER.substring(2),
                                  " " + USER.substring(1), "\u0663" + USER.substring(1), "\uFF21" + USER.substring(1)};
        for (final String key : notKeys)
        {
            assertFalse(String.valueOf(key), GroupHiddenList.hidesMember(GROUP, NUMBER, user, key));
        }
        // 64 hex digits in either case, the role nothing here knows (toxcore has no such peer, no role is stored):
        // an ordinary member's, so hidden, whether in the group or not.
        assertTrue(GroupHiddenList.hidesMember(GROUP, NUMBER, user, AUTHOR));
        assertTrue(GroupHiddenList.hidesMember(GROUP, NUMBER, user, AUTHOR.toLowerCase(Locale.ROOT)));
        assertTrue(GroupHiddenList.hidesMember(GROUP, NUMBER, GroupPhotoRules.ROLE_OBSERVER, NEWCOMER));
        assertFalse("never from a founder or moderator",
                    GroupHiddenList.hidesMember(GROUP, NUMBER, GroupPhotoRules.ROLE_MODERATOR, AUTHOR));
    }

    @Test
    public void the_authors_of_the_groups_log_are_those_of_received_messages_in_upper_case()
    {
        final Connection saved = OrmaDatabase.sqldb;
        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        try
        {
            createGroupMessages(db);
            final String g = AUTHORS_GROUP;
            db.execSQL("INSERT INTO `GroupMessage` (`group_identifier`, `tox_group_peer_pubkey`, `direction`,"
                       + " `TRIFA_SYNC_TYPE`) VALUES"
                       + " ('" + g + "', '" + AUTHOR.toLowerCase() + "', 0, 0), ('" + g + "', '" + FOUNDER + "', 0, 0),"
                       + " ('" + g + "', '" + AUTHOR + "', 0, 0), ('" + g + "', '" + NEWCOMER + "', 1, 0),"
                       + " ('" + GROUP + "', '" + MODERATOR + "', 0, 0)");
            assertEquals("received, of this group, upper case, each once",
                         new HashSet<>(Arrays.asList(AUTHOR, FOUNDER)), GroupHiddenList.authors(g.toUpperCase()));
            assertTrue(GroupHiddenList.authors(null).isEmpty());
            assertTrue(GroupHiddenList.authors("not a group").isEmpty());
        }
        finally
        {
            OrmaDatabase.sqldb = saved;
            db.close();
        }
    }

    /**
     * KHANDAQ (GRP-29, DESIGN-ngc-signed-history-sync.md section 13, rule 5): a row nobody confirmed (type 3) names no
     * author, so a key only such rows name is not offered by "@" while the list is hidden. A key that a live row, a row
     * of ToxProxy or a row of the history that names its author names as well stays an author.
     */
    @Test
    public void a_key_only_rows_nobody_confirmed_name_is_no_author_of_the_groups_log()
    {
        final Connection saved = OrmaDatabase.sqldb;
        final SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(folder.getRoot(), "main.db"), null);
        OrmaDatabase.sqldb = SqliteJdbcForTest.connection(db, () -> {
        });
        try
        {
            createGroupMessages(db);
            final String g = UNCONFIRMED_AUTHORS_GROUP;
            db.execSQL("INSERT INTO `GroupMessage` (`group_identifier`, `tox_group_peer_pubkey`, `direction`,"
                       + " `TRIFA_SYNC_TYPE`) VALUES"
                       + " ('" + g + "', '" + USER + "', 0, 3), ('" + g + "', '" + USER + "', 0, 3),"
                       + " ('" + g + "', '" + AUTHOR + "', 0, 3), ('" + g + "', '" + AUTHOR + "', 0, 2),"
                       + " ('" + g + "', '" + FOUNDER + "', 0, 0), ('" + g + "', '" + MODERATOR + "', 0, 1)");
            assertEquals("a key only rows nobody confirmed name is no author",
                         new HashSet<>(Arrays.asList(AUTHOR, FOUNDER, MODERATOR)), GroupHiddenList.authors(g));
        }
        finally
        {
            OrmaDatabase.sqldb = saved;
            db.close();
        }
    }

    /** The columns of the app's GroupMessage that the authors are read from. */
    private static void createGroupMessages(final SQLiteDatabase db)
    {
        db.execSQL("CREATE TABLE `GroupMessage` (`id` INTEGER PRIMARY KEY AUTOINCREMENT, `group_identifier` TEXT,"
                   + " `tox_group_peer_pubkey` TEXT, `direction` INTEGER, `TRIFA_SYNC_TYPE` INTEGER)");
    }

    // ---- the test's world ----

    private long nowS()
    {
        return tox.now / 1000L;
    }

    private void receive(final long peerId, final byte[] packet)
    {
        assertTrue(GroupHiddenList.isOurs(packet, packet.length));
        GroupHiddenList.onPacket(NUMBER, peerId, packet, packet.length);
    }

    /** toxcore, the clock and the list's thread of a test: one group, its peers by number. */
    static final class Toxless implements GroupHiddenList.Platform
    {
        static final class Sent
        {
            final String to;
            final byte[] packet;

            Sent(final String to, final byte[] packet)
            {
                this.to = to;
                this.packet = packet;
            }

            String name()
            {
                final GroupHiddenListRules.StateRead read = GroupHiddenListRules.readState(packet);
                assertNotNull(read.state);
                return to + (read.change ? " change" : "") + (read.state.hidden ? " hidden" : " shown");
            }
        }

        private static final class Task
        {
            final long at;
            final Runnable run;
            boolean cancelled;

            Task(final long at, final Runnable run)
            {
                this.at = at;
                this.run = run;
            }
        }

        final SharedPreferences prefs = RuntimeEnvironment.getApplication()
                .getSharedPreferences("group_hidden_list_test", Context.MODE_PRIVATE);
        long now = NOW_MS;
        String groupId = GROUP;
        boolean connected = true;
        int selfRole = GroupPhotoRules.ROLE_USER;
        int randomValue;
        final Map<Long, String> keys = new HashMap<>();
        final Map<Long, Integer> roles = new HashMap<>();
        final List<Sent> sent = new ArrayList<>();
        final List<String> lines = new ArrayList<>();
        final List<String> changed = new ArrayList<>();
        private final List<Task> tasks = new ArrayList<>();

        void peer(final long id, final String key, final int role)
        {
            keys.put(id, key);
            roles.put(id, role);
        }

        void gone(final long id)
        {
            keys.remove(id);
            roles.remove(id);
        }

        List<String> sentNames()
        {
            final List<String> names = new ArrayList<>();
            for (final Sent s : sent)
            {
                names.add(s.name());
            }
            return names;
        }

        /** The clock goes on, and what was due runs, in order. */
        void advance(final long ms)
        {
            final long end = now + ms;
            while (true)
            {
                Task next = null;
                for (final Task t : tasks)
                {
                    if (!t.cancelled && t.at <= end && (next == null || t.at < next.at))
                    {
                        next = t;
                    }
                }
                if (next == null)
                {
                    break;
                }
                tasks.remove(next);
                now = Math.max(now, next.at);
                next.run.run();
            }
            now = end;
        }

        @Override
        public long nowMs()
        {
            return now;
        }

        @Override
        public int random(final int bound)
        {
            return Math.min(randomValue, bound - 1);
        }

        @Override
        public void run(final Runnable task)
        {
            task.run();
        }

        @Override
        public Runnable schedule(final Runnable task, final long delayMs)
        {
            final Task t = new Task(now + delayMs, task);
            tasks.add(t);
            return () -> t.cancelled = true;
        }

        @Override
        public <T> T call(final Callable<T> task) throws Exception
        {
            return task.call();
        }

        @Override
        public SharedPreferences prefs()
        {
            return prefs;
        }

        @Override
        public long groupNumber(final String id)
        {
            return groupId.equalsIgnoreCase(id) ? NUMBER : -1L;
        }

        @Override
        public String groupId(final long groupNumber)
        {
            return groupNumber == NUMBER ? groupId : null;
        }

        @Override
        public boolean connected(final long groupNumber)
        {
            return connected;
        }

        @Override
        public int selfRole(final long groupNumber)
        {
            return selfRole;
        }

        @Override
        public int peerRole(final long groupNumber, final long peerId)
        {
            final Integer role = roles.get(peerId);
            return role == null ? -1 : role;
        }

        @Override
        public String peerKey(final long groupNumber, final long peerId)
        {
            return keys.get(peerId);
        }

        @Override
        public long peerId(final String id, final String peerKey)
        {
            for (final Map.Entry<Long, String> e : keys.entrySet())
            {
                if (e.getValue().equalsIgnoreCase(peerKey))
                {
                    return e.getKey();
                }
            }
            return -2L;
        }

        @Override
        public boolean sendGroup(final long groupNumber, final byte[] packet)
        {
            sent.add(new Sent("group", packet));
            return true;
        }

        @Override
        public boolean sendPrivate(final long groupNumber, final long peerId, final byte[] packet)
        {
            sent.add(new Sent("to " + peerId, packet));
            return true;
        }

        @Override
        public void line(final String id, final long groupNumber, final long peerId, final boolean hidden)
        {
            lines.add("line " + peerId + (hidden ? " hidden" : " shown"));
        }

        @Override
        public void changed(final String id)
        {
            changed.add(id);
        }
    }
}
