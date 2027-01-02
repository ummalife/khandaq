package com.zoffcc.applications.trifa;

import android.os.Looper;

import com.zoffcc.applications.sorm.GroupPeerDB;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (ANR, 16.12.2026): the binding of a group's log asked the peer table on the main thread, for the name of an
 * author toxcore does not list (HelperGroup.group_peer_name_from_records) and for the author of every quoted reply
 * (HelperReply.memberKeyByTail). The load of the log reads the group's members once, on its worker
 * (GroupPeerSnapshot.keep in GroupMessageListFragment.read_log); a binding takes them from there, with the answers the
 * table gives, until a name or the members are written.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupPeerSnapshotTest
{
    private static final long T0 = 1_795_870_000_000L;

    /** The profile's tables in memory, with the asks of the peer table counted. */
    private static final class AskedOrma extends InMemoryOrma
    {
        final AtomicInteger peerAsks = new AtomicInteger();

        @Override
        public GroupPeerDB selectFromGroupPeerDB()
        {
            peerAsks.incrementAndGet();
            return super.selectFromGroupPeerDB();
        }
    }

    private OrmaDatabase before;
    private AskedOrma db;

    @Before
    public void open()
    {
        before = TrifaToxService.orma;
        db = new AskedOrma();
        TrifaToxService.orma = db;
    }

    @After
    public void close()
    {
        GroupPeerSnapshot.changed();
        TrifaToxService.orma = before;
    }

    @Test
    public void with_the_snapshot_of_its_load_a_binding_asks_nothing_of_the_members_and_gets_the_tables_answers()
            throws Exception
    {
        final String gid = key("7A");
        final String first = "11" + key("ABCDEF12").substring(2);
        final String second = "22" + key("ABCDEF12").substring(2);
        final String third = "33" + key("0F1E2D3C").substring(2);
        final String named = key("55");
        member(gid, first, "");
        member(gid, second, "");
        member(gid, third, "");
        // The same member in a row whose writer kept the group's id in small letters.
        member(gid.toLowerCase(Locale.ROOT), third.toLowerCase(Locale.ROOT), "");
        member(gid.toLowerCase(Locale.ROOT), named, "Ample");
        member(key("7B"), "44" + key("0F1E2D3C").substring(2), "");

        // The load of the log, on its worker.
        final Thread load = new Thread(() -> GroupPeerSnapshot.keep(gid), "test-load");
        load.start();
        load.join(10_000L);
        assertNotNull(GroupPeerSnapshot.of(gid));

        assertSame(Looper.getMainLooper().getThread(), Thread.currentThread());
        final int asked = db.peerAsks.get();
        assertNull(HelperReply.memberKeyByTail(gid, "ABCDEF12"));
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid, "0f1e2d3c")));
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid.toLowerCase(Locale.ROOT), "0F1E2D3C")));
        assertEquals(third, upper(HelperReply.memberKeyByTail(gid, "CC0F1E2D3C")));
        assertNull(HelperReply.memberKeyByTail(gid, "0F1E2D3D"));
        assertEquals("Ample", HelperGroup.group_peer_name_from_records(gid.toLowerCase(Locale.ROOT), named));
        assertEquals("Ample", HelperGroup.group_peer_name_from_records(gid.toLowerCase(Locale.ROOT),
                                                                       named.toLowerCase(Locale.ROOT)));
        assertEquals("the peer table asked by a binding", asked, db.peerAsks.get());
    }

    @Test
    public void a_new_name_ends_the_snapshot_and_the_table_answers_until_the_next_load()
    {
        final String gid = key("6A").toLowerCase(Locale.ROOT);
        final String who = key("66");
        member(gid, who, "Old name");
        GroupPeerSnapshot.keep(gid);
        assertEquals("Old name", HelperGroup.group_peer_name_from_records(gid, who));

        // A row written again with the name it has (a member's role, the time it was seen) keeps it.
        GroupPeerSnapshot.renamed("Old name", "Old name");
        assertNotNull(GroupPeerSnapshot.of(gid));
        assertNull("another group's", GroupPeerSnapshot.of(key("6B").toLowerCase(Locale.ROOT)));

        db.updateGroupPeerDB().group_identifierEq(gid).tox_group_peer_pubkeyEq(who).peer_name("New name").execute();
        GroupPeerSnapshot.renamed("Old name", "New name");
        assertNull(GroupPeerSnapshot.of(gid));
        final int asked = db.peerAsks.get();
        assertEquals("New name", HelperGroup.group_peer_name_from_records(gid, who));
        assertTrue("the table answers without a snapshot", db.peerAsks.get() > asked);

        // The next load reads it again.
        GroupPeerSnapshot.keep(gid);
        assertNotNull(GroupPeerSnapshot.of(gid));
        assertEquals("New name", HelperGroup.group_peer_name_from_records(gid, who));
    }

    @Test
    public void a_snapshot_of_another_profile_is_none()
    {
        final String gid = key("5A").toLowerCase(Locale.ROOT);
        member(gid, key("56"), "Yucca");
        GroupPeerSnapshot.keep(gid);
        assertNotNull(GroupPeerSnapshot.of(gid));
        TrifaToxService.orma = new InMemoryOrma();
        assertNull(GroupPeerSnapshot.of(gid));
    }

    @Test
    public void every_write_of_names_or_members_ends_the_snapshots_and_the_load_reads_them() throws IOException
    {
        int writes = 0;
        for (final String name : new String[]{"HelperGroup.java", "HelperGeneric.java"})
        {
            final String code = read(name);
            final Matcher write = Pattern.compile(
                    "orma\\.(insertIntoGroupPeerDB\\(|deleteFromGroupPeerDB\\(\\)|updateGroupPeerDB\\(\\))")
                    .matcher(code);
            while (write.find())
            {
                final int end = code.indexOf(";", write.start());
                final String statement = code.substring(write.start(), end).replaceAll("\\s+", "");
                if (statement.startsWith("orma.updateGroupPeerDB()") && !statement.contains(".peer_name("))
                {
                    continue; // a member's time or silence: no name, no member
                }
                writes++;
                final int line = code.indexOf("\n", end);
                final String next = code.substring(line, Math.min(code.length(), line + 200)).trim();
                assertTrue(name + ": " + statement + " leaves the members' snapshot good",
                           next.startsWith("GroupPeerSnapshot.changed();")
                           || next.startsWith("GroupPeerSnapshot.renamed(existing.peer_name, peer_name);"));
            }
        }
        // KHANDAQ (docs/KEEP-HISTORY.md, W8b): the import's went into the one transaction of the start after it, and
        // GroupPeerSnapshot.changed() follows it there (ImportSwap).
        assertEquals("the writes of names and members", 6, writes);
        final String log = read("GroupMessageListFragment.java");
        final int load = log.indexOf("LogRead read_log(final boolean unread)");
        assertTrue(load > 0);
        assertTrue(log.substring(load, log.indexOf("orma.updateGroupMessage()", load))
                      .contains("GroupPeerSnapshot.keep(current_group_id);"));
    }

    private void member(final String gid, final String key, final String name)
    {
        final GroupPeerDB row = new GroupPeerDB();
        row.group_identifier = gid;
        row.tox_group_peer_pubkey = key;
        row.peer_name = name;
        row.first_join_timestamp = T0;
        row.last_update_timestamp = T0;
        db.insertIntoGroupPeerDB(row);
    }

    /** A key of 64 hex digits that ends in {@code end}. */
    private static String key(final String end)
    {
        final StringBuilder b = new StringBuilder();
        while (b.length() < 64 - end.length())
        {
            b.append('C');
        }
        return b.append(end).toString();
    }

    private static String upper(final String key)
    {
        return (key == null) ? null : key.toUpperCase(Locale.ROOT);
    }

    private static String read(final String name) throws IOException
    {
        // Gradle runs unit tests from the module directory; an IDE may use the project root.
        for (final String root : new String[]{"", "app/"})
        {
            final File f = new File(root + "src/main/java/com/zoffcc/applications/trifa/" + name);
            if (f.isFile())
            {
                return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).replace("\r\n", "\n");
            }
        }
        throw new IOException(name);
    }
}
