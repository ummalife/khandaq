package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 30 to 34): the rows of a group's log that an entry takes here
 * (GroupModerationRows): a text by its id and its author, a file by its id, a purge of every row of its author at the
 * moment of the action and of those up to its time any other way, ours too, never a message private to the group nor
 * another group's, and nothing for a ban.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupModerationRowsTest
{
    private static final String GROUP = GroupModerationTest.GROUP;
    private static final String OTHER_GROUP = "0f0e0d0c0b0a09080706050403020100f0e0d0c0b0a09080706050403020100f";
    private static final String AUTHOR = GroupModerationTest.USER;
    private static final String OTHER = GroupModerationTest.USER2;
    private static final String FILE = "C0FFEE00C0FFEE00C0FFEE00C0FFEE00C0FFEE00C0FFEE00C0FFEE00C0FFEE00";
    /** The purge's time, in seconds; the rows below are dated around it. */
    private static final long T = 1_765_843_200L;

    private InMemoryOrma db;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void tearDown()
    {
        TrifaToxService.orma = null;
    }

    @Test
    public void a_deletion_of_a_text_takes_the_row_of_its_id_whose_author_holds_either_case_of_the_key()
    {
        text("upper", GROUP, AUTHOR, "0000000a", T, 0);
        text("lower", GROUP, AUTHOR.toLowerCase(Locale.ROOT), "0000000a", T, 0);
        text("another author", GROUP, OTHER, "0000000a", T, 0);
        text("another id", GROUP, AUTHOR, "0000000b", T, 0);
        text("private", GROUP, AUTHOR, "0000000a", T, 1);
        text("another group", OTHER_GROUP, AUTHOR, "0000000a", T, 0);

        final GroupModerationRules.Entry deletion = GroupModerationRules.Entry.deletionOfText(key(AUTHOR), T, 10L);
        assertEquals(Arrays.asList("upper", "lower"), names(GroupModerationRows.taken(GROUP, deletion, true)));
        assertEquals("the moment does not matter to a deletion", Arrays.asList("upper", "lower"),
                     names(GroupModerationRows.taken(GROUP.toUpperCase(Locale.ROOT), deletion, false)));
        assertTrue(GroupModerationRows.taken(GROUP, GroupModerationRules.Entry.deletionOfText(key(AUTHOR), T, 12L),
                                             true).isEmpty());
    }

    @Test
    public void a_deletion_of_a_file_takes_the_row_of_its_id_whose_key_is_its_authors_or_unknown()
    {
        file("ours", GROUP, AUTHOR, FILE, 0);
        file("no key", GROUP, "-1", FILE, 0);
        file("another author", GROUP, OTHER, FILE, 0);
        file("another file", GROUP, AUTHOR, FILE.replace('C', 'D'), 0);
        file("private", GROUP, AUTHOR, FILE, 1);
        file("another group", OTHER_GROUP, AUTHOR, FILE, 0);

        final GroupModerationRules.Entry deletion = GroupModerationRules.Entry.deletionOfFile(
                key(AUTHOR), T, GroupContactPackets.fromHex(FILE, GroupModerationRules.KEY_SIZE));
        assertEquals(Arrays.asList("ours", "no key"), names(GroupModerationRows.taken(GROUP, deletion, true)));
    }

    @Test
    public void a_purge_takes_every_row_of_its_author_at_its_moment_and_else_those_up_to_its_time()
    {
        text("before", GROUP, AUTHOR, "00000001", T - 10L, 0);
        text("at its time", GROUP, AUTHOR.toLowerCase(Locale.ROOT), "00000002", T, 0);
        file("a file at its time", GROUP, AUTHOR, FILE, 0);
        text("after", GROUP, AUTHOR, "00000003", T + 1L, 0);
        text("another author", GROUP, OTHER, "00000004", T - 10L, 0);
        text("private", GROUP, AUTHOR, "00000005", T - 10L, 1);
        text("another group", OTHER_GROUP, AUTHOR, "00000006", T - 10L, 0);

        final GroupModerationRules.Entry purge = GroupModerationRules.Entry.purge(key(AUTHOR), T);
        assertEquals("at the moment of the action, every row of the author held then",
                     sorted("before", "a file at its time", "after", "at its time"),
                     sorted(names(GroupModerationRows.taken(GROUP, purge, true))));
        assertEquals("any other way, those whose time here is at most its own",
                     sorted("before", "a file at its time", "at its time"),
                     sorted(names(GroupModerationRows.taken(GROUP, purge, false))));
    }

    @Test
    public void a_ban_and_an_unban_take_no_row_nor_does_anything_without_a_database_or_a_group()
    {
        text("a text", GROUP, AUTHOR, "00000001", T - 10L, 0);
        assertTrue(GroupModerationRows.taken(GROUP, GroupModerationRules.Entry.ban(key(AUTHOR), T), true).isEmpty());
        assertTrue(GroupModerationRows.taken(GROUP, GroupModerationRules.Entry.unban(key(AUTHOR), T), true).isEmpty());
        final GroupModerationRules.Entry purge = GroupModerationRules.Entry.purge(key(AUTHOR), T);
        assertTrue(GroupModerationRows.taken("not a group", purge, true).isEmpty());
        assertTrue(GroupModerationRows.taken(null, purge, true).isEmpty());
        TrifaToxService.orma = null;
        assertTrue(GroupModerationRows.taken(GROUP, purge, true).isEmpty());
    }

    // ---- rows ----

    private void text(final String name, final String group, final String author, final String id, final long atS,
                      final int privateMessage)
    {
        final GroupMessage m = row(name, group, author, privateMessage);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.message_id_tox = id;
        m.sent_timestamp = atS * 1000L;
        m.rcvd_timestamp = atS * 1000L;
        db.insertIntoGroupMessage(m);
    }

    private void file(final String name, final String group, final String author, final String fileId,
                      final int privateMessage)
    {
        final GroupMessage m = row(name, group, author, privateMessage);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = fileId;
        m.sent_timestamp = T * 1000L;
        m.rcvd_timestamp = T * 1000L + 500L;
        db.insertIntoGroupMessage(m);
    }

    private static GroupMessage row(final String name, final String group, final String author,
                                    final int privateMessage)
    {
        final GroupMessage m = new GroupMessage();
        m.text = name;
        m.group_identifier = group;
        m.tox_group_peer_pubkey = author;
        m.private_message = privateMessage;
        m.direction = 0;
        return m;
    }

    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex, GroupModerationRules.KEY_SIZE);
    }

    private static List<String> names(final List<GroupMessage> rows)
    {
        final List<String> out = new ArrayList<>();
        for (final GroupMessage m : rows)
        {
            out.add(m.text);
        }
        return out;
    }

    private static List<String> sorted(final String... names)
    {
        return sorted(Arrays.asList(names));
    }

    private static List<String> sorted(final List<String> names)
    {
        final List<String> out = new ArrayList<>(names);
        Collections.sort(out);
        return out;
    }
}
