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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 5): a row of the history that asked for its bytes
 * here is kept so in g_opts, by its group and message, after a restart too, so that a BEGIN of it is taken then, as on
 * iOS, whatever the count (GroupFileRecordClient.beginTakes); and it waits for a tap no more, as a row on iOS that a
 * tap makes load.
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34)
public class GroupFileAskedHereTest
{
    private static final String GROUP = "c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c5c50129";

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
        forgetTheRun();
        TrifaToxService.orma = null;
    }

    @Test
    public void a_row_that_asked_here_is_kept_so()
    {
        assertFalse(askedHere(GROUP, video.msg_id_hash));
        asked(GROUP, video.msg_id_hash);
        assertTrue(askedHere(GROUP, video.msg_id_hash));
        // The case of its id plays no part.
        assertTrue(askedHere(GROUP.toUpperCase(Locale.ROOT), video.msg_id_hash.toUpperCase(Locale.ROOT)));
        // Another file of the group did not ask.
        assertFalse(askedHere(GROUP, fileOfTheHistory("slides.pdf").msg_id_hash));
    }

    @Test
    public void a_row_that_asked_here_is_kept_so_after_a_restart()
    {
        asked(GROUP, video.msg_id_hash);
        // A restart: what the run kept in memory is gone, g_opts stays.
        forgetTheRun();
        assertTrue(askedHere(GROUP, video.msg_id_hash));
    }

    @Test
    public void a_row_that_asked_here_is_kept_in_g_opts_by_its_group_and_message()
    {
        // As a run before this one kept it.
        HelperGeneric.set_g_opts("kqngcasked_" + GROUP + "|" + video.msg_id_hash, "1");
        assertTrue(askedHere(GROUP, video.msg_id_hash));
        // And as this run keeps another.
        final GroupMessage other = fileOfTheHistory("slides.pdf");
        asked(GROUP.toUpperCase(Locale.ROOT), other.msg_id_hash.toUpperCase(Locale.ROOT));
        assertNotNull(HelperGeneric.get_g_opts("kqngcasked_" + GROUP + "|" + other.msg_id_hash));
    }

    @Test
    public void a_row_that_asked_here_waits_for_a_tap_no_more()
    {
        // The row waits for a tap, as one past the count does; the tap asks for it, and the app starts again.
        HelperGroup.mark_ngc_waits_for_tap(GROUP, video.msg_id_hash);
        assertTrue(HelperGroup.is_ngc_waits_for_tap(GROUP, video.msg_id_hash));
        asked(GROUP.toUpperCase(Locale.ROOT), video.msg_id_hash.toUpperCase(Locale.ROOT));
        assertFalse(HelperGroup.is_ngc_waits_for_tap(GROUP, video.msg_id_hash));
        forgetTheRun();
        // It waits no more, so that the downloads setting takes its BEGIN, as on iOS.
        assertFalse(HelperGroup.is_ngc_waits_for_tap(GROUP, video.msg_id_hash));
        assertNull(HelperGeneric.get_g_opts("kqngctap_" + GROUP + "|" + video.msg_id_hash));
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

    /** HelperGroup.mark_ngc_asked_here, reached by its name: missing, it fails as an assertion that names it. */
    private static void asked(final String groupId, final String msgIdHash)
    {
        call("mark_ngc_asked_here", groupId, msgIdHash);
    }

    /** HelperGroup.is_ngc_asked_here, reached by its name: missing, it fails as an assertion that names it. */
    private static boolean askedHere(final String groupId, final String msgIdHash)
    {
        return (Boolean) call("is_ngc_asked_here", groupId, msgIdHash);
    }

    private static Object call(final String name, final String groupId, final String msgIdHash)
    {
        final Method method;
        try
        {
            method = HelperGroup.class.getDeclaredMethod(name, String.class, String.class);
        }
        catch (NoSuchMethodException e)
        {
            final String what = "no HelperGroup." + name + " (DESIGN-ngc-signed-history-sync.md section 12 rule 5)";
            throw new AssertionError(what);
        }
        method.setAccessible(true);
        try
        {
            return method.invoke(null, groupId, msgIdHash);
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

    /**
     * A restart: the marks the run read are forgotten (HelperGroup.ngc_asked_here, ngc_waits_for_tap); none, before
     * there are any.
     */
    @SuppressWarnings("unchecked")
    private static void forgetTheRun()
    {
        for (final String name : new String[]{"ngc_asked_here", "ngc_waits_for_tap"})
        {
            try
            {
                final Field read = HelperGroup.class.getDeclaredField(name);
                read.setAccessible(true);
                ((Map<String, Boolean>) read.get(null)).clear();
            }
            catch (NoSuchFieldException e)
            {
                // Not there yet: nothing to forget, and the tests that need it fail on the method they reach first.
            }
            catch (IllegalAccessException e)
            {
                throw new AssertionError(e);
            }
        }
    }
}
