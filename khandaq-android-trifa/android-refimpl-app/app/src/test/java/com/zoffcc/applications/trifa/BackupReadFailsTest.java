package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): a backup made while a read of the profile's settings does not go through
 * fails, as one whose file cannot be written does (PasswordBackupHelper: the writer is abandoned, nothing is said to
 * be made). It never holds what the read could not tell as none: no key blocked, no default timer, Got it not pressed,
 * a key not verified, a chat or a group without its timer. With every read through, the backup holds them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class BackupReadFailsTest
{
    private static final String TOX_ID = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                                         + "1122334455AA";
    private static final String CONTACT = "B1".repeat(32);
    private static final String BLOCKED = "A1".repeat(32);
    private static final String GROUP = "7a".repeat(32);

    private InMemoryOrma db;
    private String keptId;
    private long pauseWas;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        keptId = TRIFAGlobals.global_my_toxid;
        TRIFAGlobals.global_my_toxid = TOX_ID;
        pauseWas = HelperGeneric.g_opts_unread_pause_ms;
        HelperGeneric.g_opts_unread_pause_ms = 0L;
        CommunityAutoJoin.qaForgetMarks();
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());

        final FriendList friend = new FriendList();
        friend.tox_public_key_string = CONTACT;
        db.insertIntoFriendList(friend);
        final GroupDB group = new GroupDB();
        group.group_identifier = GROUP;
        group.name = "a group";
        db.insertIntoGroupDB(group);

        final List<AirBlockList.Entry> blocked = new ArrayList<>();
        blocked.add(new AirBlockList.Entry(BLOCKED, 1L));
        HelperGeneric.set_g_opts(AirBlockList.OPTS_KEY, AirBlockList.encode(blocked));
        final Map<String, AirContactMarks.Contact> marks = new HashMap<>();
        marks.put(AirContactMarks.hashedKey(CONTACT), new AirContactMarks.Contact(111L));
        HelperGeneric.set_g_opts(AirContactMarks.OPTS_KEY, AirContactMarks.encode(marks));
        final List<AutoDelete.Change> changes = new ArrayList<>();
        // Made by us: a change whose changer was not kept never goes into a backup (AutoDeleteBook.toBackup).
        changes.add(new AutoDelete.Change(1, AutoDelete.DAY, 1_000L, AutoDelete.Timer.ME, false));
        HelperGeneric.set_g_opts(AutoDeleteBook.timerKey(AutoDeleteBook.personChat(CONTACT)), AutoDeleteBook.encode(
                new AutoDeleteBook.Held(new AutoDelete.Timer(AutoDelete.DAY, 1, AutoDelete.Timer.ME, 1_000L, false),
                                        true, changes)));
        HelperGeneric.set_g_opts(AutoDeleteBook.timerKey(AutoDeleteBook.groupChat(GROUP)), "3600");
        HelperGeneric.set_g_opts(AutoDeleteFriend.DEFAULT_KEY, Long.toString(AutoDelete.WEEK));
        HelperGeneric.set_g_opts(hintKey(), "true");
    }

    @After
    public void tearDown()
    {
        db.failingGlobals.clear();
        AutoDeleteFriend.useStoreForTest(new AutoDeleteBook.DatabaseStore());
        CommunityAutoJoin.qaForgetMarks();
        HelperGeneric.g_opts_unread_pause_ms = pauseWas;
        TRIFAGlobals.global_my_toxid = keptId;
        TrifaToxService.orma = null;
    }

    private static String hintKey()
    {
        return KhandaqCommunity.markKey(KhandaqCommunity.MARK_HINT_SEEN, TOX_ID);
    }

    private static AndroidBackupSource source()
    {
        return new AndroidBackupSource(RuntimeEnvironment.getApplication());
    }

    /** The person's chat, then the group's: the order AndroidBackupSource lists them in. */
    private static BackupExport.Chat chat(final AndroidBackupSource source, final int index)
    {
        final List<BackupExport.Chat> chats = source.chats();
        assertTrue(chats.size() > index);
        return chats.get(index);
    }

    private void fails(final String key, final String what, final Runnable read)
    {
        db.failingGlobals.add(key);
        try
        {
            read.run();
            fail(what + " came into the backup though its read failed");
        }
        catch (RuntimeException expected)
        {
            // the backup fails
        }
        db.failingGlobals.remove(key);
    }

    @Test
    public void the_blocked_keys_read_or_the_backup_fails()
    {
        fails(AirBlockList.OPTS_KEY, "no key blocked", () -> source().blocked());
    }

    @Test
    public void the_default_timer_reads_or_the_backup_fails()
    {
        fails(AutoDeleteFriend.DEFAULT_KEY, "no default timer", () -> source().autoDeleteDefault());
    }

    @Test
    public void the_mark_of_got_it_reads_or_the_backup_fails()
    {
        fails(hintKey(), "Got it not pressed", () -> source().communityHintSeen());
    }

    @Test
    public void a_verified_key_reads_or_the_backup_fails()
    {
        final AndroidBackupSource source = source();
        final BackupExport.Chat person = chat(source, 0);
        fails(AirContactMarks.OPTS_KEY, "a key not verified", person::header);
    }

    @Test
    public void the_timer_of_a_chat_reads_or_the_backup_fails()
    {
        final AndroidBackupSource source = source();
        final BackupExport.Chat person = chat(source, 0);
        fails(AutoDeleteBook.timerKey(AutoDeleteBook.personChat(CONTACT)), "a chat without its timer", person::header);
    }

    @Test
    public void our_own_timer_of_a_group_reads_or_the_backup_fails()
    {
        final AndroidBackupSource source = source();
        final BackupExport.Chat group = chat(source, 1);
        fails(AutoDeleteBook.timerKey(AutoDeleteBook.groupChat(GROUP)), "a group without our own timer",
              group::header);
    }

    @Test
    public void with_every_read_through_the_backup_holds_them()
    {
        final AndroidBackupSource source = source();
        assertEquals(Collections.singletonList(BLOCKED), source.blocked());
        assertEquals(AutoDelete.WEEK, source.autoDeleteDefault());
        assertTrue(source.communityHintSeen());
        final Map<String, Object> person = chat(source, 0).header();
        assertEquals(111L, person.get("verified"));
        assertNotNull(person.get("autoDelete"));
        assertEquals(3600L, chat(source, 1).header().get("autoDeleteOwn"));
    }
}
