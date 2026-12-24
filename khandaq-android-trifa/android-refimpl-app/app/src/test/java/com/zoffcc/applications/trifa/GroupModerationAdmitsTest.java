package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.trifa.GroupModerationRules.Entry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Base64;
import java.util.Locale;

import static com.zoffcc.applications.trifa.GroupModerationRules.WHAT_DELETE;
import static com.zoffcc.applications.trifa.GroupModerationRules.WHAT_EDIT;
import static com.zoffcc.applications.trifa.GroupModerationRules.WHAT_FILE;
import static com.zoffcc.applications.trifa.GroupModerationRules.WHAT_MESSAGE;
import static com.zoffcc.applications.trifa.GroupModerationRules.WHAT_REACTION;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-33, docs/GROUP-MODERATION.md rules 32, 36 and 37): what the entries held for a group keep out on this
 * device: a message of the group that comes live, one that a way of history brings, and a row held here that a way of
 * history would serve. The store and the clock are GroupModerationTest's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class GroupModerationAdmitsTest
{
    private static final String GROUP = GroupModerationTest.GROUP;
    private static final String OTHER_GROUP = "0f0e0d0c0b0a09080706050403020100" + "0f0e0d0c0b0a09080706050403020100";
    private static final String USER = GroupModerationTest.USER;
    private static final String USER2 = GroupModerationTest.USER2;
    private static final String FILE_ID = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCC";
    private static final String OTHER_FILE_ID = "C0FFEE00112233445566778899AABBCCDDEEFF00112233445566778899AABBCD";
    private static final String NO_FILE_ID = "0000000000000000000000000000000000000000000000000000000000000000";

    private GroupModerationTest.World tox;

    @Before
    public void setUp()
    {
        tox = new GroupModerationTest.World();
        tox.prefs.edit().clear().commit();
        GroupModeration.use(new GroupModeration(tox));
    }

    @After
    public void tearDown()
    {
        GroupModeration.use(null);
    }

    @Test
    public void a_text_that_a_deletion_names_is_neither_taken_live_nor_stored_nor_served()
    {
        hold(Entry.deletionOfText(key(USER), nowS() - 60L, 0x1234abcdL));
        final long hourAgo = tox.now - 3_600_000L;

        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "1234abcd"));
        assertFalse("the key and the id in either case",
                    GroupModeration.admitsHistory(GROUP.toUpperCase(Locale.ROOT), USER.toLowerCase(Locale.ROOT),
                                                  WHAT_MESSAGE, "1234ABCD", hourAgo));
        assertFalse("held, it is not served (rule 37)", GroupModeration.serves(text(USER, "1234abcd", hourAgo)));

        assertTrue("another text of theirs", GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "1234abce"));
        assertTrue("the same id of another member",
                   GroupModeration.admitsHistory(GROUP, USER2, WHAT_MESSAGE, "1234abcd", hourAgo));
        assertTrue(GroupModeration.serves(text(USER2, "1234abcd", hourAgo)));
        assertTrue("another group", GroupModeration.admitsLive(OTHER_GROUP, USER, WHAT_MESSAGE, "1234abcd"));
        assertTrue("no id", GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, null));
        assertTrue("an id that does not read", GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "1234abcdz"));
    }

    @Test
    public void a_file_that_a_deletion_names_is_kept_out_by_its_id_whichever_way_it_comes()
    {
        hold(Entry.deletionOfFile(key(USER), nowS() - 60L, GroupContactPackets.fromHex(FILE_ID, 32)));

        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_FILE, FILE_ID));
        assertFalse(GroupModeration.admitsHistory(GROUP, USER, WHAT_FILE, FILE_ID.toLowerCase(Locale.ROOT),
                                                  tox.now - 60_000L));
        assertFalse(GroupModeration.serves(file(USER, FILE_ID, tox.now - 60_000L)));

        assertTrue(GroupModeration.admitsLive(GROUP, USER, WHAT_FILE, OTHER_FILE_ID));
        assertTrue("a text is not a file", GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "00000001"));
        assertTrue("32 zero bytes name no file", GroupModeration.admitsLive(GROUP, USER, WHAT_FILE, NO_FILE_ID));
    }

    @Test
    public void a_purge_keeps_out_what_its_author_wrote_up_to_its_time_and_takes_what_came_after()
    {
        final long t = nowS() - 600L;
        hold(Entry.purge(key(USER), t));

        assertFalse("at its time", GroupModeration.admitsHistory(GROUP, USER, WHAT_MESSAGE, "00000001", t * 1000L));
        assertFalse("before it", GroupModeration.admitsHistory(GROUP, USER, WHAT_FILE, FILE_ID, (t - 1L) * 1000L));
        assertTrue("after it", GroupModeration.admitsHistory(GROUP, USER, WHAT_MESSAGE, "00000001", (t + 1L) * 1000L));
        assertTrue("live, it is now", GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "00000002"));
        assertTrue(GroupModeration.admitsLive(GROUP, USER, WHAT_REACTION, null));
        assertFalse("held, by its time as the chat shows it",
                    GroupModeration.serves(text(USER, "00000003", t * 1000L)));
        assertTrue(GroupModeration.serves(text(USER, "00000003", (t + 1L) * 1000L)));
        assertTrue("another member's",
                   GroupModeration.admitsHistory(GROUP, USER2, WHAT_MESSAGE, "00000001", t * 1000L));

        // A purge ahead of this device's clock (rule 14 lets 300 s pass) keeps out what comes live up to it too.
        hold(Entry.purge(key(USER2), nowS() + 120L));
        assertFalse(GroupModeration.admitsLive(GROUP, USER2, WHAT_MESSAGE, "00000004"));
    }

    @Test
    public void a_ban_keeps_out_all_that_comes_live_while_it_holds_and_what_history_dates_after_it()
    {
        final long b = nowS() - 600L;
        hold(Entry.ban(key(USER), b));

        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "00000001"));
        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_FILE, FILE_ID));
        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_EDIT, null));
        assertFalse(GroupModeration.admitsLive(GROUP, USER, WHAT_REACTION, null));
        assertTrue("their delete of a message of their own is taken as today",
                   GroupModeration.admitsLive(GROUP, USER, WHAT_DELETE, "00000001"));

        assertTrue("written before the ban, it stays (rule 32)",
                   GroupModeration.admitsHistory(GROUP, USER, WHAT_MESSAGE, "00000002", b * 1000L));
        assertFalse(GroupModeration.admitsHistory(GROUP, USER, WHAT_MESSAGE, "00000003", (b + 1L) * 1000L));
        assertTrue(GroupModeration.serves(text(USER, "00000004", (b - 100L) * 1000L)));
        assertFalse(GroupModeration.serves(text(USER, "00000005", (b + 100L) * 1000L)));
        assertTrue("a member not banned", GroupModeration.admitsLive(GROUP, USER2, WHAT_MESSAGE, "00000001"));

        // An unban newer than the ban lifts it: what comes from then on is taken (rule 33).
        hold(Entry.unban(key(USER), b + 60L));
        assertTrue(GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "00000006"));
        assertTrue(GroupModeration.admitsLive(GROUP, USER, WHAT_REACTION, null));
    }

    @Test
    public void a_private_message_a_row_of_no_key_and_a_group_with_nothing_held_are_never_kept_out()
    {
        hold(Entry.ban(key(USER), nowS() - 600L), Entry.purge(key(USER), nowS() - 60L));

        final GroupMessage privateOne = text(USER, "00000001", tox.now - 120_000L);
        privateOne.private_message = 1;
        assertTrue("not a message of the group", GroupModeration.serves(privateOne));
        assertTrue("no author's key", GroupModeration.serves(text("-1", "00000001", tox.now - 120_000L)));
        assertTrue(GroupModeration.admitsLive(GROUP, "", WHAT_MESSAGE, "00000001"));
        assertTrue(GroupModeration.admitsLive(GROUP, null, WHAT_FILE, FILE_ID));
        assertTrue(GroupModeration.admitsLive("not a group", USER, WHAT_MESSAGE, "00000001"));
        assertTrue(GroupModeration.serves(null));

        hold();
        assertTrue(GroupModeration.admitsLive(GROUP, USER, WHAT_MESSAGE, "00000001"));
        assertTrue(GroupModeration.serves(text(USER, "00000001", tox.now)));
    }

    // ---- the test's world ----

    private long nowS()
    {
        return tox.now / 1000L;
    }

    private static byte[] key(final String hex)
    {
        return GroupContactPackets.fromHex(hex, GroupModerationRules.KEY_SIZE);
    }

    /** These entries held for GROUP, as after a restart of the app. */
    private void hold(final Entry... entries)
    {
        hold(tox, GROUP, entries);
    }

    /**
     * These entries held for a group and nothing for any other, as after a restart of the app: the GroupModeration
     * that the static calls use reads them from the world's preferences.
     */
    static void hold(final GroupModerationTest.World world, final String groupId, final Entry... entries)
    {
        final byte[] bytes = new byte[entries.length * GroupModerationRules.ENTRY_SIZE];
        for (int i = 0; i < entries.length; i++)
        {
            System.arraycopy(entries[i].bytes(), 0, bytes, i * GroupModerationRules.ENTRY_SIZE,
                             GroupModerationRules.ENTRY_SIZE);
        }
        world.prefs.edit().clear().putString("entries:" + groupId.toLowerCase(Locale.ROOT),
                                             Base64.getEncoder().encodeToString(bytes)).commit();
        GroupModeration.use(new GroupModeration(world));
    }

    /** A member's text of the group as a way of history keeps it: it says its time, a second before it came. */
    private static GroupMessage text(final String author, final String id, final long sentMs)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.tox_group_peer_pubkey = author;
        m.message_id_tox = id;
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_TYPE_TEXT.value;
        m.direction = 0;
        m.was_synced = true;
        m.sent_timestamp = sentMs;
        m.rcvd_timestamp = sentMs + 1000L;
        return m;
    }

    private static GroupMessage file(final String author, final String id, final long sentMs)
    {
        final GroupMessage m = text(author, "", sentMs);
        m.TRIFA_MESSAGE_TYPE = TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE.value;
        m.msg_id_hash = id;
        return m;
    }
}
