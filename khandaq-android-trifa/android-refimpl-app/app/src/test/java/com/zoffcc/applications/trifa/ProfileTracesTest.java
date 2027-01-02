package com.zoffcc.applications.trifa;

import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.StatusBarNotification;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (docs/KEEP-HISTORY.md, H1c): what a deleted profile left outside its folders goes with it. Delete profile and
 * Erase everything take the notifications of the main space it showed (the names of its chats and the words of their
 * messages), the crash files (the log of the app's process, which named its contacts) and the plain copies of the
 * files it sent (outgoing). Erase everything takes the link that waits too. The notifications of the second space
 * stay, under tags of its own (SpaceNotifications). Erase everything marks the token of the push to go before any
 * other is given out (PushOff), and keeps that mark through its last clear of the preferences.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class ProfileTracesTest
{
    /** The folders of the app are those of the test (DeleteGuard). */
    @Rule
    public final OwnFolders own = new OwnFolders();

    /** A group's link that waits for the profile (PendingLinkStore). */
    private static final String LINK =
            "https://khandaq.org/g#1.9E41C7D2B85A03F6E17C94D2A6B3058F1D7E2C94A6B3058F1D7E2C9E41C7D2B8.3B0F1A";
    /** When it came: 2026-01-02 10:33:20 UTC. */
    private static final long CAME = 1_767_350_000L;
    /** The mark that Play was asked for the link of the install, in the file of the link (InstallReferrerOnce). */
    private static final String ASKED = "install_referrer_asked";
    /** What the second space showed, under a tag of its own. */
    private static final String SECOND = SpaceNotifications.TAG_PREFIX + "khandaq_msg:AB 20100";

    private Context context;
    private SharedPreferences prefs;
    private NotificationManager nm;

    @Before
    public void setUp()
    {
        context = ApplicationProvider.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().commit();
        PendingLinkStore.prefs(context).edit().clear().commit();
        nm = context.getSystemService(NotificationManager.class);
        nm.cancelAll();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    @After
    public void tearDown()
    {
        prefs.edit().clear().commit();
        PendingLinkStore.prefs(context).edit().clear().commit();
        nm.cancelAll();
        AppLockHelper.vaultOn = AppLockHelper.LOCK_VAULT;
    }

    private Notification note(final String title, final String text)
    {
        return new Notification.Builder(context, "khandaq_chat_x").setSmallIcon(R.drawable.ic_stat_khandaq)
                .setContentTitle(title).setContentText(text).build();
    }

    /**
     * What the main space showed, a message of a chat under no tag and a wake under its own, and what the second space
     * showed under a tag of its own.
     */
    private void show()
    {
        nm.notify(null, 7001, note("Night Shift", "See you at five"));
        nm.notify("khandaq_wake_waiting", 1, note("Khandaq", "New message"));
        nm.notify(SpaceNotifications.TAG_PREFIX + "khandaq_msg:AB", 20100, note("Khandaq", "New message"));
        assertEquals(3, shown().size());
    }

    /** The tag and the id of each notification shown now, sorted. */
    private List<String> shown()
    {
        final List<String> all = new ArrayList<>();
        for (final StatusBarNotification one : nm.getActiveNotifications())
        {
            all.add(one.getTag() + " " + one.getId());
        }
        Collections.sort(all);
        return all;
    }

    private static File touch(final File file) throws IOException
    {
        final File parent = file.getParentFile();
        if ((parent != null) && !parent.isDirectory() && !parent.mkdirs())
        {
            throw new IOException("not made: " + parent);
        }
        Files.write(file.toPath(), "left by the profile".getBytes(StandardCharsets.UTF_8));
        return file;
    }

    /**
     * Crash files in both folders a crash file can be in (CrashReportFiles), a report sent, and a copy of a file sent,
     * in a folder of its own under outgoing (HelperFiletransfer.claim_outgoing_copy).
     */
    private List<File> traces() throws IOException
    {
        final File[] crashes = CrashReportFiles.dirs(context);
        assertEquals("the external folder and the internal one", 2, crashes.length);
        return Arrays.asList(touch(new File(crashes[0], "crash_2027-01-02_10_20_30.txt")),
                             touch(new File(crashes[0], CrashReportFiles.reportName("2027-01-02_10_21_00"))),
                             touch(new File(crashes[1], "crash_2027-01-01_09_00_00.txt")),
                             touch(new File(new File(new File(context.getExternalFilesDir(null), "outgoing"), "kqf_1"),
                                            "photo.jpg")));
    }

    @Test
    public void delete_profile_takes_the_notifications_of_the_main_space_and_leaves_those_of_the_second()
    {
        show();
        DbSecretKeyStorage.wipeUserProfile(context);
        assertEquals(Collections.singletonList(SECOND), shown());
    }

    @Test
    public void erase_everything_takes_the_notifications_of_the_main_space_too()
    {
        show();
        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        assertEquals(Collections.singletonList(SECOND), shown());
    }

    /** The mark goes with the marker of the erase, and the last clear of the preferences keeps it while it stands. */
    @Test
    public void erase_everything_marks_the_token_to_go_first_and_its_last_clear_keeps_the_mark()
    {
        assertTrue(AppLockHelper.beginErase(context));
        assertTrue("the token marked to go first, with the marker of the erase", PushOff.deleteFirstMarked(prefs));
        AppLockHelper.finishErase(context);
        assertFalse(AppLockHelper.erasePending(context));
        assertTrue("the mark taken by the last clear of the preferences", PushOff.deleteFirstMarked(prefs));
    }

    /** A mark the deletion of the token took before the second step (it went at the start) is not put back. */
    @Test
    public void the_last_clear_of_erase_everything_puts_back_no_mark_the_deletion_took()
    {
        assertTrue(AppLockHelper.beginErase(context));
        assertTrue(PushOff.deleteFirstMarked(prefs));
        prefs.edit().remove(PushOff.KEY_DELETE_FIRST).commit();
        AppLockHelper.finishErase(context);
        assertFalse("a mark put back after the token went", PushOff.deleteFirstMarked(prefs));
    }

    @Test
    public void delete_profile_takes_the_crash_files_and_the_copies_of_the_files_sent() throws IOException
    {
        final List<File> left = traces();
        final File beside = touch(new File(context.getExternalFilesDir(null), "beside.txt"));
        DbSecretKeyStorage.wipeUserProfile(context);
        for (final File file : left)
        {
            assertFalse(file.getPath(), file.exists());
        }
        assertTrue("never the external files folder itself", beside.isFile());
    }

    @Test
    public void erase_everything_takes_them_and_the_link_that_waits_and_asks_play_no_second_time() throws IOException
    {
        final List<File> left = traces();
        PendingLinkStore.store(context, LINK, CAME);
        PendingLinkStore.prefs(context).edit().putBoolean(ASKED, true).commit();
        assertTrue(AppLockHelper.beginErase(context));
        AppLockHelper.finishErase(context);
        for (final File file : left)
        {
            assertFalse(file.getPath(), file.exists());
        }
        assertFalse("it came for the profile erased", PendingLinkStore.has(context));
        assertTrue("asked again, Play would give the link of the install a second time",
                   PendingLinkStore.prefs(context).getBoolean(ASKED, false));
    }
}
