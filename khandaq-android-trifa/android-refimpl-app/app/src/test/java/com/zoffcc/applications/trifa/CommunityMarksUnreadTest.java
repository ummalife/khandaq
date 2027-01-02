package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, SYS-08): the marks of Khandaq Community when their read does not go through. A mark
 * that does not read is never a mark that is not set: the app does not join it by itself, a leave counts, the lift of
 * the old mute waits, and a new row starts as every group's; what the person does (a leave, a choice of the sound, a
 * delete) and what the group does (it connected, it was let go while full) is written all the same. A join whose
 * leave mark does not read after it is not left again on a guess. A backup fails rather than say Got it was not seen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class CommunityMarksUnreadTest
{
    private static final String TOX_ID = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                                         + "1122334455AA";
    private static final String OTHER_GROUP = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90";
    private static final long NOW_SEC = 1_800_000_000L;

    /** The marks over a map, as the profile's settings keep them; while readsFail, a read of one throws. */
    private static final class Marks implements KhandaqCommunity.Store
    {
        final Map<String, String> settings = new HashMap<>();
        final List<String> unmuted = new ArrayList<>();
        boolean readsFail;

        private String key(final String mark)
        {
            return KhandaqCommunity.markKey(mark, TOX_ID);
        }

        private String read(final String mark)
        {
            if (readsFail)
            {
                throw new KhandaqCommunity.MarkUnread("disk I/O error");
            }
            return settings.get(key(mark));
        }

        @Override
        public boolean autoJoinDone()
        {
            return "true".equals(read(KhandaqCommunity.MARK_AUTO_JOIN_DONE));
        }

        @Override
        public boolean left()
        {
            return "true".equals(read(KhandaqCommunity.MARK_LEFT));
        }

        @Override
        public void setAutoJoinDone()
        {
            settings.put(key(KhandaqCommunity.MARK_AUTO_JOIN_DONE), "true");
        }

        @Override
        public void clearAutoJoinDone()
        {
            settings.remove(key(KhandaqCommunity.MARK_AUTO_JOIN_DONE));
        }

        @Override
        public void setLeft()
        {
            settings.put(key(KhandaqCommunity.MARK_LEFT), "true");
        }

        @Override
        public long keptMutedUntil()
        {
            return CommunityAutoJoin.keptMutedUntilOf(read(KhandaqCommunity.MARK_MUTED));
        }

        @Override
        public void keepMutedUntil(final long mutedUntil)
        {
            final String mark = CommunityAutoJoin.markOfMutedUntil(mutedUntil);
            if (mark == null)
            {
                settings.remove(key(KhandaqCommunity.MARK_MUTED));
            }
            else
            {
                settings.put(key(KhandaqCommunity.MARK_MUTED), mark);
            }
        }

        @Override
        public boolean soundRestored()
        {
            return "true".equals(read(KhandaqCommunity.MARK_SOUND_RESTORED));
        }

        @Override
        public void setSoundRestored()
        {
            settings.put(key(KhandaqCommunity.MARK_SOUND_RESTORED), "true");
        }

        @Override
        public void unmute(final String chatId)
        {
            unmuted.add(chatId);
        }

        String mark(final String mark)
        {
            return settings.get(key(mark));
        }
    }

    /** The app's join, counted; what the person or the database does meanwhile, if anything. */
    private static final class Join implements KhandaqCommunity.Join
    {
        int calls;
        int leftAgain;
        Runnable meanwhile;

        @Override
        public boolean join()
        {
            calls++;
            if (meanwhile != null)
            {
                meanwhile.run();
            }
            return true;
        }

        @Override
        public void leaveAgain()
        {
            leftAgain++;
        }
    }

    private InMemoryOrma db;
    private String keptId;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        keptId = TRIFAGlobals.global_my_toxid;
        TRIFAGlobals.global_my_toxid = TOX_ID;
        CommunityAutoJoin.qaForgetMarks();
    }

    @After
    public void tearDown()
    {
        db.globalsReadsFail = false;
        CommunityAutoJoin.qaForgetMarks();
        TRIFAGlobals.global_my_toxid = keptId;
        TrifaToxService.orma = null;
    }

    // ---- the rules, over marks that do not read ----

    @Test
    public void no_join_while_the_marks_do_not_read()
    {
        final Marks marks = new Marks();
        marks.readsFail = true;
        final Join join = new Join();
        assertFalse(KhandaqCommunity.autoJoin(marks, true, false, join));
        assertEquals("not tried", 0, join.calls);
        assertTrue("nothing written", marks.settings.isEmpty());
        assertTrue("a leave mark that does not read counts as a leave", KhandaqCommunity.leftOrUnread(marks));
    }

    @Test
    public void what_the_person_and_the_group_did_is_written_though_the_marks_do_not_read()
    {
        final Marks marks = new Marks();
        marks.readsFail = true;
        assertTrue(KhandaqCommunity.noteGroupLeft(marks, KhandaqCommunity.CHAT_ID));
        assertEquals("the leave", "true", marks.mark(KhandaqCommunity.MARK_LEFT));
        assertTrue(KhandaqCommunity.noteGroupKept(marks, true));
        assertEquals("the group connected", "true", marks.mark(KhandaqCommunity.MARK_AUTO_JOIN_DONE));
        assertTrue(KhandaqCommunity.noteSoundChoice(marks, KhandaqCommunity.CHAT_ID, ChatMute.FOREVER));
        assertEquals("the person's mute", "true", marks.mark(KhandaqCommunity.MARK_MUTED));
        assertTrue(KhandaqCommunity.noteRowDeleted(marks, KhandaqCommunity.CHAT_ID));
        assertNull("the row deleted takes its switch", marks.mark(KhandaqCommunity.MARK_MUTED));
        assertTrue(KhandaqCommunity.noteGroupLetGo(marks));
        assertNull("let go while full: joined again later", marks.mark(KhandaqCommunity.MARK_AUTO_JOIN_DONE));

        assertFalse("another group changes nothing", KhandaqCommunity.noteGroupLeft(marks, OTHER_GROUP));
        assertFalse(KhandaqCommunity.noteRowDeleted(marks, OTHER_GROUP));
        assertFalse(KhandaqCommunity.noteSoundChoice(marks, OTHER_GROUP, ChatMute.FOREVER));
    }

    @Test
    public void the_lift_of_the_old_mute_waits_and_a_new_row_starts_as_every_group_s()
    {
        final Marks marks = new Marks();
        marks.keepMutedUntil(ChatMute.FOREVER);
        marks.readsFail = true;
        assertFalse(KhandaqCommunity.restoreSoundOnce(marks));
        assertTrue("nothing unmuted", marks.unmuted.isEmpty());
        assertNull("not marked as done", marks.mark(KhandaqCommunity.MARK_SOUND_RESTORED));
        assertEquals("the mute kept", "true", marks.mark(KhandaqCommunity.MARK_MUTED));
        assertEquals(0L, KhandaqCommunity.mutesNewRow(KhandaqCommunity.CHAT_ID, marks, NOW_SEC));

        marks.readsFail = false;
        assertTrue("once they read, it runs", KhandaqCommunity.restoreSoundOnce(marks));
        assertEquals("[" + KhandaqCommunity.CHAT_ID + "]", marks.unmuted.toString());
    }

    @Test
    public void a_join_whose_leave_mark_does_not_read_after_it_is_not_left_again_on_a_guess()
    {
        final Marks marks = new Marks();
        final Join join = new Join();
        join.meanwhile = () -> marks.readsFail = true;
        assertTrue(KhandaqCommunity.autoJoin(marks, true, false, join));
        assertEquals(1, join.calls);
        assertEquals("a leave is only one the person made", 0, join.leftAgain);
        assertNull(marks.mark(KhandaqCommunity.MARK_LEFT));
    }

    // ---- the marks of the profile, in its database ----

    @Test
    public void the_profile_s_leave_mark_that_does_not_read_counts_as_a_leave()
    {
        db.globalsReadsFail = true;
        assertTrue("no join of the Community again after a refusal",
                   CommunityAutoJoin.leftByThePerson(KhandaqCommunity.CHAT_ID));
        assertFalse(CommunityAutoJoin.leftByThePerson(OTHER_GROUP));
        assertEquals(0L, CommunityAutoJoin.mutesNewRow(KhandaqCommunity.CHAT_ID));

        CommunityAutoJoin.noteGroupLeft(KhandaqCommunity.CHAT_ID);
        db.globalsReadsFail = false;
        assertTrue("the leave was written", CommunityAutoJoin.leftByThePerson(KhandaqCommunity.CHAT_ID));
    }

    @Test
    public void a_backup_reads_the_mark_of_the_card_or_fails()
    {
        // Got it, as the profile's database keeps it (the card was not drawn in this run).
        HelperGeneric.set_g_opts(KhandaqCommunity.markKey(KhandaqCommunity.MARK_HINT_SEEN, TOX_ID), "true");
        db.globalsReadsFail = true;
        try
        {
            final boolean seen = CommunityAutoJoin.hintSeenOrFail();
            fail("a mark that did not read came back as " + seen);
        }
        catch (HelperGeneric.GOptsUnread expected)
        {
            // the backup fails: it never says that Got it was not pressed
        }
    }
}
