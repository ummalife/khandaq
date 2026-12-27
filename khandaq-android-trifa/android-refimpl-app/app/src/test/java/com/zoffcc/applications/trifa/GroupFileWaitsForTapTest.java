package com.zoffcc.applications.trifa;

import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static com.zoffcc.applications.trifa.TRIFAGlobals.TRIFA_MSG_TYPE.TRIFA_MSG_FILE;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5, docs/LARGE-FILES.md section 2): a row of the
 * history that waits for a tap (one of a new member's session, or one past the 4 rows of the history of its chat that
 * come) comes only on that tap, by its name and size and by the mode alone, whatever the downloads setting says, and
 * after a restart too.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class GroupFileWaitsForTapTest
{
    private static final String GROUP = "c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c3c30128";

    private GroupMessage video;

    @Before
    public void aVideoOfTheHistory()
    {
        // g_opts, in memory: what outlives a restart.
        TrifaToxService.orma = new InMemoryOrma();
        video = fileOfTheHistory("lecture.mp4");
    }

    @After
    public void forgetIt()
    {
        HelperGroup.clear_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        TrifaToxService.orma = null;
    }

    @Test
    public void a_row_that_waits_for_a_tap_comes_only_on_it()
    {
        // The downloads setting takes it by itself, by its name and size and by the mode alone.
        assertTrue(HelperGroup.ngc_incoming_download_allowed(video));
        assertTrue(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));

        waitsForTap(GROUP, video.msg_id_hash);
        assertFalse(HelperGroup.ngc_incoming_download_allowed(video));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));
        // The case of its id plays no part.
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP.toUpperCase(Locale.ROOT),
                                                               video.msg_id_hash.toUpperCase(Locale.ROOT)));

        // The tap takes it.
        HelperGroup.mark_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        assertTrue(HelperGroup.ngc_incoming_download_allowed(video));
        assertTrue(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));
    }

    @Test
    public void a_row_that_waits_for_a_tap_still_waits_after_a_restart()
    {
        waitsForTap(GROUP, video.msg_id_hash);
        // A restart: what the run kept in memory is gone, g_opts stays.
        forgetTheRun();
        assertFalse(HelperGroup.ngc_incoming_download_allowed(video));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));
        // A tap takes it then too.
        HelperGroup.mark_ngc_manual_download_requested(GROUP, video.msg_id_hash);
        assertTrue(HelperGroup.ngc_incoming_download_allowed(video));
    }

    @Test
    public void a_row_waits_for_a_tap_by_its_group_and_message_kept_in_g_opts()
    {
        // As a run before this one kept it.
        HelperGeneric.set_g_opts("kqngctap_" + GROUP + "|" + video.msg_id_hash, "1");
        assertFalse(HelperGroup.ngc_incoming_download_allowed(video));
        assertFalse(HelperGroup.ngc_incoming_download_allowed(GROUP, video.msg_id_hash));
        // Another file of the group does not wait.
        final GroupMessage other = fileOfTheHistory("slides.pdf");
        assertTrue(HelperGroup.ngc_incoming_download_allowed(other));
        assertTrue(HelperGroup.ngc_incoming_download_allowed(GROUP, other.msg_id_hash));
    }

    /** A file of 150 MB of the history of the group, of a file of its own: the state of HelperGroup lives on. */
    private static GroupMessage fileOfTheHistory(final String name)
    {
        final GroupMessage m = new GroupMessage();
        m.group_identifier = GROUP;
        m.msg_id_hash = (UUID.randomUUID().toString() + UUID.randomUUID().toString()).replace("-", "");
        m.direction = 0;
        m.was_synced = true;
        m.TRIFA_MESSAGE_TYPE = TRIFA_MSG_FILE.value;
        m.file_name = name;
        m.filesize = 150_000_000L;
        return m;
    }

    /** HelperGroup.mark_ngc_waits_for_tap, reached by its name: missing, it fails as an assertion that names it. */
    private static void waitsForTap(final String groupId, final String msgIdHash)
    {
        final Method method;
        try
        {
            method = HelperGroup.class.getDeclaredMethod("mark_ngc_waits_for_tap", String.class, String.class);
        }
        catch (NoSuchMethodException e)
        {
            throw new AssertionError("no HelperGroup.mark_ngc_waits_for_tap (DESIGN-ngc-signed-history-sync.md"
                                     + " section 12 rule 5)");
        }
        method.setAccessible(true);
        try
        {
            method.invoke(null, groupId, msgIdHash);
        }
        catch (InvocationTargetException e)
        {
            final Throwable cause = e.getCause();
            if (cause instanceof RuntimeException)
            {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error)
            {
                throw (Error) cause;
            }
            throw new AssertionError(cause);
        }
        catch (IllegalAccessException e)
        {
            throw new AssertionError(e);
        }
    }

    /** A restart: the marks the run read are forgotten (HelperGroup.ngc_waits_for_tap). */
    @SuppressWarnings("unchecked")
    private static void forgetTheRun()
    {
        try
        {
            final Field read = HelperGroup.class.getDeclaredField("ngc_waits_for_tap");
            read.setAccessible(true);
            ((Map<String, Boolean>) read.get(null)).clear();
        }
        catch (NoSuchFieldException | IllegalAccessException e)
        {
            throw new AssertionError("no HelperGroup.ngc_waits_for_tap", e);
        }
    }
}
