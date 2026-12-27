package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.FriendList;
import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.R;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

import static com.zoffcc.applications.trifa.TRIFAGlobals.LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (PRS-02, docs/DESIGN-online-badge.md 12.6 rule 7 and 12.9 rule 3): after a restore or the import of a Tox
 * save toxcore adds every contact of the file again as one never seen, and Android read each of them as our own request
 * that waits for an answer: "request sent" in Chats, "waiting for reply" over the chat and in Contacts. The contacts
 * the file brought are kept with the time it last saw each, until their first link here: they read as contacts in all
 * three places, the file's time in the words of 12.7.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class AirRestoredContactsTest
{
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";
    private static final int UDP = ToxVars.TOX_CONNECTION.TOX_CONNECTION_UDP.value;
    /** The file saw them five days ago. */
    private static final String SEEN = "A1".repeat(32);
    /** The file kept no time of them: added by accepting their request, not online since. */
    private static final String NO_TIME = "B2".repeat(32);
    /** Our own request the file carried: not among the contacts it brought. */
    private static final String OUR_REQUEST = "C3".repeat(32);

    private final InMemoryOrma db = new InMemoryOrma();
    private final Map<String, FriendList> rows = new HashMap<>();
    private Context context;
    private OrmaDatabase ormaBefore;
    private int selfBefore;
    private long selfOnlineBefore;
    private boolean internetBefore;
    private long now;

    @Before
    public void open()
    {
        // The app's strings as a phone in English shows them: a unit test has no resources of the app.
        context = new GroupRelayedHistoryTest.AppStrings(ApplicationProvider.getApplicationContext());
        ormaBefore = TrifaToxService.orma;
        selfBefore = TRIFAGlobals.global_self_connection_status;
        selfOnlineBefore = TRIFAGlobals.global_self_last_went_online_timestamp;
        internetBefore = TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY;
        TrifaToxService.orma = db;
        TRIFAGlobals.global_self_connection_status = UDP;
        // Online for long: no link of anybody is still being set up.
        TRIFAGlobals.global_self_last_went_online_timestamp = -1L;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = true;
        now = System.currentTimeMillis();
        for (final String key : new String[]{SEEN, NO_TIME, OUR_REQUEST})
        {
            final FriendList friend = neverSeen(key);
            rows.put(key, friend);
            db.insertIntoFriendList(friend);
        }
    }

    @After
    public void close()
    {
        TrifaToxService.orma = ormaBefore;
        TRIFAGlobals.global_self_connection_status = selfBefore;
        TRIFAGlobals.global_self_last_went_online_timestamp = selfOnlineBefore;
        TRIFAGlobals.HAVE_INTERNET_CONNECTIVITY = internetBefore;
    }

    @Test
    public void the_contacts_a_file_brought_read_as_contacts_in_all_three_places()
    {
        AirRequestStore.markRestored(seen(SEEN, now - 5 * AirPresence.DAY_MS, NO_TIME, 0L));

        // Contacts (AirContactReach, AirUi.reachText): the file's time in the words of 12.7, or "a long time ago".
        final AirContactReach read = AirRepository.contactReach(now);
        final AirModel.Reach seen = read.of(SEEN);
        assertEquals(AirModel.Reach.Kind.AWAY, seen.kind);
        assertTrue(seen.approximate);
        assertEquals(context.getString(R.string.air_seen_week), AirUi.reachText(context, seen));
        final AirModel.Reach noTime = read.of(NO_TIME);
        assertEquals(AirModel.Reach.AWAY_LONG_AGO, noTime);
        assertEquals(context.getString(R.string.air_reach_long_ago), AirUi.reachText(context, noTime));
        // Our own request keeps "waiting for reply".
        assertEquals(AirModel.Reach.PENDING, read.of(OUR_REQUEST));
        assertEquals(context.getString(R.string.air_reach_pending), AirUi.reachText(context, read.of(OUR_REQUEST)));

        // Over the chat (AirChatPanel, by AirRepository.friendReachNow).
        assertEquals(AirConversationModel.PresenceLine.Kind.APPROXIMATE, line(SEEN).kind);
        assertEquals(AirPresence.Word.WEEK, line(SEEN).word);
        assertEquals(AirConversationModel.PresenceLine.Kind.AWAY, line(NO_TIME).kind);
        assertEquals(AirConversationModel.PresenceLine.Kind.PENDING, line(OUR_REQUEST).kind);

        // In Chats, a row without messages says "no messages yet", not "request sent".
        assertFalse(seen.requestSent());
        assertFalse(noTime.requestSent());
        assertTrue(read.of(OUR_REQUEST).requestSent());

        // What the other places ask (a file of theirs, the card of an invitation, Forward) says the same.
        assertTrue(AirRepository.contactApproximate(SEEN));
        assertFalse(AirRepository.contactApproximate(NO_TIME));
        assertFalse(AirRepository.contactApproximate(OUR_REQUEST));
    }

    @Test
    public void from_their_first_link_here_on_the_time_is_this_devices_own_and_exact() throws IOException
    {
        AirRequestStore.markRestored(seen(SEEN, now - 5 * AirPresence.DAY_MS));
        assertTrue(AirRepository.contactReach(now).of(SEEN).approximate);

        // They link: the file's time goes, and the date this device keeps from then on is its own.
        AirRequestStore.forgetRestored(SEEN);
        db.updateFriendList().tox_public_key_stringEq(SEEN).last_online_timestamp(now - 600_000L)
          .last_online_timestamp_real(now - 600_000L).execute();
        assertEquals(AirModel.Reach.away(600), AirRepository.contactReach(now).of(SEEN));
        assertFalse(AirRepository.contactApproximate(SEEN));

        // toxcore's callback forgets it as their link comes up, straight or through their relay. The natives do not
        // run here: the code says it.
        final String helper = PowerWiringTest.bare(PowerWiringTest.body(AntispamOnRequestTest.code(source(
                "HelperGeneric.java")), "public static void update_friend_connection_status_helper("));
        final int online = helper.indexOf("if(went_online){f.last_online_timestamp=LAST_ONLINE_TIMSTAMP_ONLINE_NOW;");
        assertTrue(online >= 0);
        final int offline = helper.indexOf("}else{", online);
        assertTrue(offline > online);
        assertTrue(helper.substring(online, offline)
                         .contains("AirRequestStore.forgetRestored(f.tox_public_key_string);"));
    }

    @Test
    public void the_mark_is_kept_in_the_profile_before_toxcore_starts_and_goes_with_the_contact() throws Exception
    {
        AirRequestStore.markRestored(seen(SEEN, 1_700_000_000_000L, NO_TIME, 0L));
        // Kept before it returns: toxcore starts right after the open, and a start cut short reads it again.
        final String kept = HelperGeneric.get_g_opts(AirRequestStore.RESTORED_OPTS_KEY);
        assertNotNull(kept);
        final Map<String, AirRequestStore.Pending> read =
                AirRequestStore.byKey(AirRequestStore.decode(kept, AirRequestStore.MAX_RESTORED));
        assertEquals(1_700_000_000_000L, AirRequestStore.restoredMs(read, SEEN));
        assertEquals(0L, AirRequestStore.restoredMs(read, NO_TIME));

        // The database of another profile keeps marks of its own; this one's are read back from its own.
        TrifaToxService.orma = new InMemoryOrma();
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(SEEN));
        TrifaToxService.orma = db;
        assertEquals(1_700_000_000_000L, AirRequestStore.restoredSeenMs(SEEN));

        // Removed, or asked by us again: what forgets a request of theirs we accepted forgets the file's mark too.
        AirRequestStore.forgetAccepted(SEEN.toLowerCase(java.util.Locale.ROOT));
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(SEEN));
        assertEquals(0L, AirRequestStore.restoredSeenMs(NO_TIME));
        awaitKept(value -> value != null && !value.contains(SEEN) && value.contains(NO_TIME));

        // The next file takes the place of the mark whole; one without contacts leaves none.
        AirRequestStore.markRestored(seen(OUR_REQUEST, 5_000L));
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(NO_TIME));
        assertEquals(5_000L, AirRequestStore.restoredSeenMs(OUR_REQUEST));
        AirRequestStore.markRestored(Collections.<String, Long>emptyMap());
        assertEquals(AirRequestStore.NOT_RESTORED, AirRequestStore.restoredSeenMs(OUR_REQUEST));
        assertNull(HelperGeneric.get_g_opts(AirRequestStore.RESTORED_OPTS_KEY));
    }

    // ---- helpers ----

    /** A contact as toxcore adds one from a file: no capabilities, no date, nothing received. */
    private static FriendList neverSeen(final String key)
    {
        final FriendList friend = new FriendList();
        friend.tox_public_key_string = key;
        friend.TOX_CONNECTION = 0;
        friend.TOX_CONNECTION_real = 0;
        friend.TOX_CONNECTION_on_off = 0;
        friend.is_relay = false;
        friend.capabilities = 0L;
        friend.msgv3_capability = 0L;
        friend.last_online_timestamp = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        friend.last_online_timestamp_real = LAST_ONLINE_TIMSTAMP_ONLINE_OFFLINE;
        return friend;
    }

    private AirConversationModel.PresenceLine line(final String key)
    {
        return AirConversationModel.PresenceLine.of(AirRepository.friendReachNow(rows.get(key)), false);
    }

    /** Keys with the times a file kept of them, in milliseconds. */
    private static Map<String, Long> seen(final Object... keysAndTimes)
    {
        final Map<String, Long> seen = new LinkedHashMap<>();
        for (int i = 0; i < keysAndTimes.length; i += 2)
        {
            seen.put((String) keysAndTimes[i], (Long) keysAndTimes[i + 1]);
        }
        return seen;
    }

    /** Waits until the mark as the writer keeps it passes {@code kept}. */
    private static void awaitKept(final Predicate<String> kept) throws InterruptedException
    {
        for (int i = 0; i < 300 && !kept.test(HelperGeneric.get_g_opts(AirRequestStore.RESTORED_OPTS_KEY)); i++)
        {
            Thread.sleep(10L);
        }
        assertTrue(kept.test(HelperGeneric.get_g_opts(AirRequestStore.RESTORED_OPTS_KEY)));
    }

    private static String source(final String name) throws IOException
    {
        return new String(Files.readAllBytes(new File(JAVA + name).toPath()), StandardCharsets.UTF_8);
    }
}
