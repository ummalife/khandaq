package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 48): toxcore tells of a member's name each time the member sends it, and a client sends its name at
 * each connection to a group (handle_gc_nick has no check of its own; GroupRenameLineTest). Each time, the name was
 * written to every text of the member in the group's log, and the log on the screen was read again, whole: the name
 * the group kept already writes nothing now, and reads nothing. A new name, and a first one, as before. Through
 * toxcore's callback (android_tox_callback_group_peer_name_cb_method), with toxcore the stand-in of
 * GroupJoinExitCostTest and its database, which counts the queries the callback builds.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupJoinExitCostTest.Tox.class})
public class GroupNameRepeatTest
{
    private static final long PEER = 7L;
    private static final String KEY = GroupPresenceCostTest.key(7);
    private static final long T = 1_795_870_000_000L;
    private static final int TEXTS = 3;

    /** The group's log on the screen: its reads, counted. */
    private static final class ShownLog extends GroupMessageListFragment
    {
        final AtomicInteger reads = new AtomicInteger();

        @Override
        void update_all_messages_async()
        {
            reads.incrementAndGet();
        }
    }

    private final boolean startedBefore = TrifaToxService.is_tox_started;
    private final OrmaDatabase ormaBefore = TrifaToxService.orma;
    private final GroupMessageListFragment shownBefore = MainActivity.group_message_list_fragment;
    private GroupJoinExitCostTest.Counted db;
    private ShownLog log;
    private String group;

    @Before
    public void group()
    {
        db = new GroupJoinExitCostTest.Counted();
        TrifaToxService.orma = db;
        TrifaToxService.is_tox_started = true;
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x5C);
        GroupJoinExitCostTest.Tox.reset(600L, chatId);
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupJoinExitCostTest.Tox.group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group;
        g.name = "Names";
        db.insertIntoGroupDB(g);
        log = new ShownLog();
        log.current_group_id = group;
        MainActivity.group_message_list_fragment = log;
    }

    @After
    public void tearDown()
    {
        GroupJoinExitCostTest.Tox.COUNTED = null;
        GroupJoinExitCostTest.Tox.reset(-1L, new byte[32]);
        MainActivity.group_message_list_fragment = shownBefore;
        TrifaToxService.is_tox_started = startedBefore;
        TrifaToxService.orma = ormaBefore;
    }

    @Test
    public void the_name_the_group_kept_told_again_at_a_connection_writes_no_text_and_reads_the_log_no_more()
    {
        texts("Isa");
        kept("Isa");

        // The member connects again, and sends its name again.
        nameTold("Isa");
        assertEquals(0L, written());
        assertEquals(0, log.reads.get());
        assertEquals(names("Isa"), namesOfTheTexts());
    }

    @Test
    public void a_new_name_is_written_to_the_members_texts_and_the_log_on_the_screen_reads_it()
    {
        texts("Isa");
        kept("Isa");

        nameTold("Yusuf");
        assertTrue(written() > 0);
        assertTrue(log.reads.get() > 0);
        assertEquals(names("Yusuf"), namesOfTheTexts());
    }

    @Test
    public void the_first_name_of_a_member_the_group_kept_none_for_is_written_as_before()
    {
        // Texts of the member written while the group kept no name for it: with the label of its key. No row of the
        // member is kept (the callback of a name writes none: update_group_peer_in_db).
        texts(HelperFriend.peer_pubkey_short_id(KEY));

        nameTold("Isa");
        assertTrue(written() > 0);
        assertTrue(log.reads.get() > 0);
        assertEquals(names("Isa"), namesOfTheTexts());
    }

    @Test
    public void a_name_that_differs_from_the_kept_one_only_in_how_it_arrived_is_kept_as_it_arrived()
    {
        texts("Isa");
        kept("Isa");

        // The same name to read (docs/NAMES.md 5.4: shown clean), stored as it arrived.
        nameTold("Isa\n");
        assertTrue(written() > 0);
        assertEquals(names("Isa\n"), namesOfTheTexts());
    }

    /** toxcore tells of the member's name, as at each connection of the member; what it costs, counted from here. */
    private void nameTold(final String name)
    {
        GroupJoinExitCostTest.Tox.member(PEER, KEY, name);
        GroupJoinExitCostTest.Tox.COUNTED = Thread.currentThread();
        db.queries.set(0);
        db.byName.clear();
        log.reads.set(0);
        MainActivity.android_tox_callback_group_peer_name_cb_method(GroupJoinExitCostTest.Tox.group, PEER);
    }

    /** The member's row in the group, with the name the group keeps for it, as the member's join wrote it. */
    private void kept(final String name)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = group;
        row.tox_group_peer_pubkey = KEY;
        row.peer_name = name;
        row.last_update_timestamp = T;
        row.first_join_timestamp = T;
        db.insertIntoGroupPeerDB(row);
    }

    /** The updates of the group's texts the last name built. */
    private long written()
    {
        final AtomicLong n = db.byName.get("updateGroupMessage");
        return (n == null) ? 0L : n.get();
    }

    /** Texts of the member in the group's log, written with {@code name}. */
    private void texts(final String name)
    {
        for (int i = 0; i < TEXTS; i++)
        {
            final GroupMessage m = new GroupMessage();
            m.direction = 0;
            m.group_identifier = group.toLowerCase(Locale.ROOT);
            m.tox_group_peer_pubkey = KEY;
            m.tox_group_peername = name;
            m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_TYPE_TEXT.value;
            m.sent_timestamp = T + (i * 60_000L);
            m.rcvd_timestamp = m.sent_timestamp + 600;
            m.text = "Line " + i;
            m.message_id_tox = String.format(Locale.ROOT, "%08x", i);
            m.msg_id_hash = String.format(Locale.ROOT, "%064x", i + 1);
            db.insertIntoGroupMessage(m);
        }
    }

    private static List<String> names(final String name)
    {
        final List<String> all = new ArrayList<>();
        for (int i = 0; i < TEXTS; i++)
        {
            all.add(name);
        }
        return all;
    }

    /** The names the member's texts in the log hold. */
    private List<String> namesOfTheTexts()
    {
        final List<String> all = new ArrayList<>();
        for (final GroupMessage m : db.groupMessages.all())
        {
            if (KEY.equals(m.tox_group_peer_pubkey) && (m.text != null) && m.text.startsWith("Line "))
            {
                all.add(m.tox_group_peername);
            }
        }
        return all;
    }
}
