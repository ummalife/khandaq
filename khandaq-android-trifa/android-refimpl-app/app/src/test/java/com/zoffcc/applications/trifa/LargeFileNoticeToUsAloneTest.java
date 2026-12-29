package com.zoffcc.applications.trifa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.zoffcc.applications.sorm.GroupDB;
import com.zoffcc.applications.sorm.GroupMessage;
import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (GRP-28, DESIGN-ngc-signed-history-sync.md section 12 rule 7, docs/LARGE-FILES.md section 3): the notice
 * of a file over 200 MiB that comes to us alone, a private text of the group, is taken as one that comes to the
 * group: hidden when its BEGIN came, else held back for 10 s, and given back it stands as a text to us alone.
 *
 * <p>Through the receive path as it is, its database included (InMemoryOrma), with toxcore the stand-in
 * GroupHistoryPrivacyTest.Tox: a group of us and one member. The 10 s of a held text run on the main looper, which
 * nothing moves on here: a test gives the text back as the end of a session does (release_held_large_file_notices).
 */
@RunWith(GroupRelayedHistoryTest.Runner.class)
@Config(sdk = 34, shadows = {GroupHistoryPrivacyTest.Tox.class})
public class LargeFileNoticeToUsAloneTest
{
    private static final long MEMBER = 6L;
    private static final String MEMBER_KEY = "B6".repeat(32);
    private static final long MESSAGE_ID = 0x0E000001L;
    /** The caches of the receive path are per group: every test has a group of its own. */
    private static final AtomicInteger GROUPS = new AtomicInteger();

    private InMemoryOrma db;
    private String group;
    private boolean wasStarted;
    private Handler appHandler;
    private String notice;

    @Before
    public void setUp()
    {
        db = new InMemoryOrma();
        TrifaToxService.orma = db;
        wasStarted = TrifaToxService.is_tox_started;
        TrifaToxService.is_tox_started = true;
        appHandler = MainActivity.main_handler_s;
        MainActivity.main_handler_s = new Handler(Looper.getMainLooper());

        final int n = GROUPS.incrementAndGet();
        final byte[] chatId = new byte[32];
        Arrays.fill(chatId, (byte) 0x7C);
        chatId[31] = (byte) n;
        GroupHistoryPrivacyTest.Tox.reset(1960L + n, chatId);
        GroupHistoryPrivacyTest.Tox.member(MEMBER, MEMBER_KEY, "Member");
        group = HelperGroup.tox_group_by_groupnum__wrapper(GroupHistoryPrivacyTest.Tox.group);
        assertNotNull(group);
        final GroupDB g = new GroupDB();
        g.group_identifier = group.toLowerCase(Locale.ROOT);
        g.name = "Family";
        db.insertIntoGroupDB(g);
        // The app's strings, which a unit test has no resources for: the notice is one of them.
        final Context strings = new GroupRelayedHistoryTest.AppStrings(RuntimeEnvironment.getApplication());
        notice = LargeFileOffer.noticeText(strings, "survey.mkv", 300L * 1024L * 1024L);
        assertTrue(LargeFileNotices.looksLikeNotice(notice));
    }

    @After
    public void tearDown()
    {
        HelperGroup.release_held_large_file_notices();
        MainActivity.main_handler_s = appHandler;
        TrifaToxService.is_tox_started = wasStarted;
        TrifaToxService.orma = null;
        GroupHistoryPrivacyTest.Tox.reset(-1L, new byte[32]);
    }

    /** Its BEGIN came first: the notice to us alone is hidden, as one to the group is; nothing is kept or held. */
    @Test
    public void a_notice_to_us_alone_whose_begin_came_is_hidden()
    {
        final int held = HelperGroup.held_large_file_notices.held();
        LargeFileNotices.SHARED.beginCame(group, MEMBER_KEY, LargeFileRules.noticeHash(notice),
                                          System.currentTimeMillis());
        comesAlone(notice);
        assertEquals("nothing kept", 0, rows().size());
        assertEquals("nothing held", held, HelperGroup.held_large_file_notices.held());
    }

    /**
     * No BEGIN came: the notice to us alone is held back, as one to the group is; given back, it stands as a text to
     * us alone, from the member.
     */
    @Test
    public void a_notice_to_us_alone_before_its_begin_is_held_and_given_back_as_one_to_us_alone()
    {
        final int held = HelperGroup.held_large_file_notices.held();
        comesAlone(notice);
        assertEquals("nothing kept while it is held", 0, rows().size());
        assertEquals(held + 1, HelperGroup.held_large_file_notices.held());
        HelperGroup.release_held_large_file_notices();
        final List<GroupMessage> rows = rows();
        assertEquals(1, rows.size());
        assertEquals(notice, rows.get(0).text);
        assertEquals("a text to us alone", 1, rows.get(0).private_message);
        assertTrue(MEMBER_KEY.equalsIgnoreCase(rows.get(0).tox_group_peer_pubkey));
    }

    /** A text that comes to us alone from the member: toxcore's callback of a private message of the group. */
    private static void comesAlone(final String text)
    {
        HelperGroup.android_tox_callback_group_message_cb_method_wrapper(GroupHistoryPrivacyTest.Tox.group, MEMBER,
                                                                         0, text, text.length(), MESSAGE_ID, true);
    }

    /** The rows of the group kept in the database. */
    private List<GroupMessage> rows()
    {
        final List<GroupMessage> out = new ArrayList<>();
        for (final GroupMessage row : db.groupMessages.all())
        {
            if (group.equalsIgnoreCase(row.group_identifier))
            {
                out.add(row);
            }
        }
        return out;
    }
}
