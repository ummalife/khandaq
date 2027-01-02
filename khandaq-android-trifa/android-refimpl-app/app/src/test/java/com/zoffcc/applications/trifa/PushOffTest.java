package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Looper;

import androidx.preference.PreferenceManager;
import androidx.test.core.app.ApplicationProvider;

import com.zoffcc.applications.sorm.InMemoryOrma;
import com.zoffcc.applications.sorm.OrmaDatabase;
import com.zoffcc.applications.sorm.TRIFADatabaseGlobalsNew;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.zoffcc.applications.trifa.SettingsParitySource.body;
import static com.zoffcc.applications.trifa.SettingsParitySource.flat;
import static com.zoffcc.applications.trifa.SettingsParitySource.java;
import static com.zoffcc.applications.trifa.SettingsParitySource.read;
import static com.zoffcc.applications.trifa.TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05; docs/DESIGN-spaces.md 9.2, 10; docs/WAKE.md 5.8): the main space at Off registers no push. It gives
 * contacts no address, deletes its FCM token, makes no new one and lets Google Play services draw nothing for it; a
 * notification message that still comes is dropped before the FCM SDK draws it. Leaving Off gives a new token out.
 * After Delete profile or Erase everything the token the profile gave out goes before any is asked for or given
 * out (docs/KEEP-HISTORY.md, H1c). Firebase is the test's own here, and nothing reaches the native core.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushOffTest
{
    private static final String TOKEN = "fcm-token_0123456789:abcdefghij.KLMNOP";
    private static final String ID = "0f1e2d3c4b5a69788796a5b4c3d2e1f0";
    /** A token FCM gives once the old one went. */
    private static final String OTHER = "fcm-token_9876543210:zyxwvutsrq.PONMLK";

    /** What PushOff asked of Firebase; a deletion and a fetch come back when the test says. */
    private static final class Record implements PushOff.Calls
    {
        final List<String> asked = new ArrayList<>();
        boolean autoInit = true;
        private PushOff.TokenDeleted deleted;
        private PushOff.TokenGot fetched;

        @Override
        public boolean ready()
        {
            return true;
        }

        @Override
        public boolean autoInitOn()
        {
            return autoInit;
        }

        @Override
        public void autoInit(final boolean on)
        {
            autoInit = on;
            asked.add("autoInit " + on);
        }

        @Override
        public void delegation(final boolean on)
        {
            asked.add("delegation " + on);
        }

        @Override
        public void delete(final PushOff.TokenDeleted done)
        {
            asked.add("delete");
            deleted = done;
        }

        @Override
        public void fetch(final PushOff.TokenGot got)
        {
            asked.add("fetch");
            fetched = got;
        }

        /** The deletion came back, gone. */
        void deletionCameBack()
        {
            final PushOff.TokenDeleted done = deleted;
            deleted = null;
            if (done != null)
            {
                done.deleted(true);
            }
        }

        /** The deletion came back, not gone (no network, say). */
        void deletionFailed()
        {
            final PushOff.TokenDeleted done = deleted;
            deleted = null;
            done.deleted(false);
        }

        void tokenCame(final String token)
        {
            final PushOff.TokenGot got = fetched;
            fetched = null;
            got.got(token);
        }
    }

    private Context app;
    private Record record;
    private final List<String> givenOut = new ArrayList<>();
    private OrmaDatabase ormaBefore;
    private String tokenBefore;
    private boolean offBefore;
    private PushOff.Calls callsBefore;
    private PushOff.TokenGot giveOutBefore;

    @Before
    public void setUp()
    {
        app = ApplicationProvider.getApplicationContext();
        ormaBefore = TrifaToxService.orma;
        tokenBefore = TRIFAGlobals.global_notification_token;
        offBefore = PushOff.off;
        callsBefore = PushOff.calls;
        giveOutBefore = PushOff.giveOut;
        TrifaToxService.orma = new InMemoryOrma();
        TRIFAGlobals.global_notification_token = null;
        record = new Record();
        PushOff.calls = record;
        PushOff.giveOut = givenOut::add;
        level(NotifyLevel.NORMAL);
        PushOff.started(app);
    }

    @After
    public void tearDown() throws Exception
    {
        // A deletion a test left under way comes back, so PushOff is not left waiting on it.
        record.deletionCameBack();
        settle();
        Spaces.runMain();
        Spaces.spacesOn = Spaces.SPACES;
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit();
        // What PushOff read of the mark goes with it (PushOff.started reads the device's preferences).
        PushOff.started(app);
        PushOff.off = offBefore;
        PushOff.calls = callsBefore;
        PushOff.giveOut = giveOutBefore;
        TrifaToxService.orma = ormaBefore;
        TRIFAGlobals.global_notification_token = tokenBefore;
    }

    private void level(final int level)
    {
        PreferenceManager.getDefaultSharedPreferences(app).edit().putInt(NotificationPreference.KEY_LEVEL, level)
                         .commit();
    }

    /** The main space's level picked in Settings, as MainApplication's listener hands it on. */
    private void pick(final int level)
    {
        level(level);
        PushOff.settingsChanged(app);
    }

    private void storeToken() throws Exception
    {
        final TRIFADatabaseGlobalsNew row = new TRIFADatabaseGlobalsNew();
        row.key = NOTIFICATION_TOKEN_DB_KEY;
        row.value = TOKEN;
        TrifaToxService.orma.insertIntoTRIFADatabaseGlobalsNew(row);
        final Thread service = new Thread(HelperRelay::read_own_push_token, "test-service");
        service.start();
        service.join(20_000L);
    }

    private static String stored()
    {
        final List<TRIFADatabaseGlobalsNew> rows = TrifaToxService.orma.selectFromTRIFADatabaseGlobalsNew()
                                                                         .keyEq(NOTIFICATION_TOKEN_DB_KEY).toList();
        return rows.isEmpty() ? null : rows.get(0).value;
    }

    /** What was handed to the token's thread so far has run, and what waits on the main looper. */
    private static void settle() throws InterruptedException
    {
        final CountDownLatch done = new CountDownLatch(1);
        HelperRelay.TOKEN_THREAD.execute(done::countDown);
        assertTrue(done.await(20, TimeUnit.SECONDS));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /** Delete profile or Erase everything left the mark in the device's preferences, and a process starts. */
    private void markedAndStarted()
    {
        assertTrue(PushOff.markDeleteFirst(Spaces.devicePreferences(app).edit()).commit());
        PushOff.started(app);
    }

    private boolean marked()
    {
        return PushOff.deleteFirstMarked(Spaces.devicePreferences(app));
    }

    /** Packet 181, the 190 packets with it and the token to the own relay all take the address from here. */
    @Test(timeout = 30_000L)
    public void at_off_no_contact_gets_our_address() throws Exception
    {
        storeToken();
        HelperRelay.own_push_token_load();
        assertEquals(TOKEN, TRIFAGlobals.global_notification_token);
        assertTrue(HelperRelay.have_own_pushurl());

        PushOff.off = true;
        HelperRelay.own_push_token_load();
        assertNull("at Off a contact gets our address", TRIFAGlobals.global_notification_token);
        assertFalse(HelperRelay.have_own_pushurl());
        // A token FCM hands over at Off is neither kept nor given out.
        TrifaToxService.orma = new InMemoryOrma();
        HelperRelay.apply_notification_token_auto(TOKEN);
        settle();
        assertNull(stored());
        assertNull(TRIFAGlobals.global_notification_token);
    }

    @Test(timeout = 30_000L)
    public void off_deletes_the_token_and_lets_nothing_draw_for_it() throws Exception
    {
        storeToken();
        HelperRelay.own_push_token_load();
        assertEquals(TOKEN, TRIFAGlobals.global_notification_token);

        pick(NotifyLevel.OFF);
        assertTrue(PushOff.off);
        assertNull(TRIFAGlobals.global_notification_token);
        assertEquals(Arrays.asList("delegation false", "autoInit false", "delete"), record.asked);
        settle();
        assertNull("the address kept for this profile", stored());

        // Off again, or another setting of Notifications: nothing more.
        pick(NotifyLevel.OFF);
        assertEquals(3, record.asked.size());
        record.deletionCameBack();
        settle();
        assertEquals(3, record.asked.size());
        assertTrue(givenOut.isEmpty());
    }

    @Test(timeout = 30_000L)
    public void leaving_off_asks_for_a_new_token_and_gives_it_out() throws Exception
    {
        level(NotifyLevel.OFF);
        PushOff.started(app);
        assertTrue(PushOff.off);

        pick(NotifyLevel.NO_TEXT);
        assertFalse(PushOff.off);
        assertEquals(Arrays.asList("autoInit true", "delegation true", "fetch"), record.asked);
        record.tokenCame(TOKEN);
        assertEquals(Arrays.asList(TOKEN), givenOut);

        pick(NotifyLevel.NORMAL);
        assertEquals("a level that is not Off for another asked again", 3, record.asked.size());
    }

    @Test(timeout = 30_000L)
    public void a_token_asked_for_while_one_is_deleted_waits_for_the_deletion() throws Exception
    {
        pick(NotifyLevel.OFF);
        pick(NotifyLevel.NORMAL);
        assertFalse("a token asked for while the old one is being deleted", record.asked.contains("fetch"));
        record.deletionCameBack();
        assertEquals("fetch", record.asked.get(record.asked.size() - 1));
        record.tokenCame(TOKEN);
        assertEquals(Arrays.asList(TOKEN), givenOut);
    }

    @Test(timeout = 30_000L)
    public void a_start_at_off_deletes_a_token_left_from_before_and_asks_for_none() throws Exception
    {
        level(NotifyLevel.OFF);
        PushOff.started(app);
        assertFalse("a token asked for at Off", PushOff.firebaseReady());
        assertEquals(Arrays.asList("delegation false", "autoInit false", "delete"), record.asked);
        record.deletionCameBack();

        // The process ended at Off and the level is not Off now: what Off turned off is on again.
        record.asked.clear();
        level(NotifyLevel.NO_SENDER);
        PushOff.started(app);
        assertTrue(PushOff.firebaseReady());
        assertEquals(Arrays.asList("autoInit true", "delegation true"), record.asked);
        // As on every other start: nothing asked.
        record.asked.clear();
        assertTrue(PushOff.firebaseReady());
        assertTrue(record.asked.isEmpty());
    }

    /** KHANDAQ (docs/KEEP-HISTORY.md, H1c): the mark of a token to delete first is a key of the device. */
    @Test
    public void the_mark_of_a_token_to_delete_first_is_kept_in_the_preferences_of_the_device()
    {
        final SharedPreferences device = Spaces.devicePreferences(app);
        assertFalse(PushOff.deleteFirstMarked(device));
        assertTrue(PushOff.markDeleteFirst(device.edit()).commit());
        assertTrue(PushOff.deleteFirstMarked(device));
        assertTrue("the default preferences in the main space",
                   PreferenceManager.getDefaultSharedPreferences(app).getBoolean(PushOff.KEY_DELETE_FIRST, false));
    }

    /**
     * KHANDAQ (docs/KEEP-HISTORY.md, H1c): a start after Delete profile or Erase everything deletes the token the
     * profile gave out before it asks for one, and meanwhile no token goes anywhere: not the one a profile set aside
     * and opened again has stored, nor one FCM hands over.
     */
    @Test(timeout = 30_000L)
    public void a_start_after_a_delete_deletes_the_token_before_it_asks_and_gives_none_out() throws Exception
    {
        markedAndStarted();
        assertFalse("a token asked for before the old one went", PushOff.firebaseReady());
        assertEquals(Arrays.asList("delete"), record.asked);

        storeToken();
        HelperRelay.own_push_token_load();
        assertNull("the token of the profile gone given to a contact", TRIFAGlobals.global_notification_token);
        assertFalse(HelperRelay.have_own_pushurl());
        HelperRelay.apply_notification_token_auto(OTHER);
        settle();
        assertEquals("a token kept while the old one is still to go", TOKEN, stored());
        assertNull(TRIFAGlobals.global_notification_token);
        assertTrue(givenOut.isEmpty());
    }

    /** Once the old token went the mark goes with it, and a new one is asked for and given out as every new one. */
    @Test(timeout = 30_000L)
    public void once_the_old_token_went_the_mark_goes_and_a_new_one_is_given_out() throws Exception
    {
        markedAndStarted();
        assertFalse(PushOff.firebaseReady());
        record.deletionCameBack();
        assertFalse("the mark left after the token went", marked());
        assertEquals(Arrays.asList("delete", "fetch"), record.asked);
        record.tokenCame(OTHER);
        assertEquals(Arrays.asList(OTHER), givenOut);
        storeToken();
        HelperRelay.own_push_token_load();
        assertEquals("the address held back after the mark went", TOKEN, TRIFAGlobals.global_notification_token);

        // The next start asks nothing, as every start.
        record.asked.clear();
        PushOff.started(app);
        assertTrue(PushOff.firebaseReady());
        assertTrue(record.asked.isEmpty());
    }

    /**
     * A deletion that did not go (no network, say) leaves the mark: no token is asked for or given out, and the next
     * start tries again.
     */
    @Test(timeout = 30_000L)
    public void a_deletion_that_did_not_go_keeps_the_mark_and_the_next_start_tries_again() throws Exception
    {
        markedAndStarted();
        assertFalse(PushOff.firebaseReady());
        record.deletionFailed();
        assertTrue("the mark gone with a token that is still there", marked());
        assertEquals("a token asked for after a deletion that did not go", Arrays.asList("delete"), record.asked);
        assertTrue(givenOut.isEmpty());

        PushOff.started(app);
        assertFalse(PushOff.firebaseReady());
        assertEquals(Arrays.asList("delete", "delete"), record.asked);
    }

    /** At Off the token goes as before, and once it went the mark goes with it; no token is asked for at Off. */
    @Test(timeout = 30_000L)
    public void at_off_the_deletion_of_the_token_takes_the_mark_too() throws Exception
    {
        level(NotifyLevel.OFF);
        markedAndStarted();
        assertFalse(PushOff.firebaseReady());
        assertEquals(Arrays.asList("delegation false", "autoInit false", "delete"), record.asked);
        record.deletionCameBack();
        assertFalse("the mark left after the token went at Off", marked());
        assertFalse("a token asked for at Off", record.asked.contains("fetch"));
    }

    /** Leaving Off while the mark stands deletes the old token before a new one is asked for. */
    @Test(timeout = 30_000L)
    public void leaving_off_while_the_mark_stands_deletes_the_old_token_before_it_asks() throws Exception
    {
        level(NotifyLevel.OFF);
        markedAndStarted();
        assertFalse(PushOff.firebaseReady());
        record.deletionFailed();
        record.asked.clear();

        pick(NotifyLevel.NORMAL);
        assertEquals("a token asked for while the old one is still to go",
                     Arrays.asList("autoInit true", "delegation true", "delete"), record.asked);
        record.deletionCameBack();
        assertEquals("fetch", record.asked.get(record.asked.size() - 1));
        record.tokenCame(OTHER);
        assertEquals(Arrays.asList(OTHER), givenOut);
    }

    /** The second space, off in every build, reads no mark: its process registers as before. */
    @Test(timeout = 30_000L)
    public void the_second_space_reads_no_mark() throws Exception
    {
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", new SpacePreferencesTest.MemoryStore()));
        markedAndStarted();
        assertTrue(PushOff.firebaseReady());
        assertTrue(record.asked.isEmpty());
    }

    @Test(timeout = 30_000L)
    public void the_second_spaces_level_registers_and_deletes_nothing() throws Exception
    {
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live(ID, "secret", new SpacePreferencesTest.MemoryStore()));
        level(NotifyLevel.OFF);
        PushOff.settingsChanged(app);
        assertFalse(PushOff.off);
        assertTrue(record.asked.isEmpty());
    }

    /** A notification message the FCM SDK would draw by itself goes no further at Off; data messages go on. */
    @Test
    public void at_off_a_notification_message_is_dropped_before_the_sdk_draws_it()
    {
        final Intent wake = new Intent("com.google.android.c2dm.intent.RECEIVE");
        wake.putExtra("gcm.n.e", "1");
        wake.putExtra("gcm.n.title", "Khandaq");
        wake.putExtra("gcm.n.body", "New message");
        wake.putExtra("wake", "1");
        final Intent data = new Intent("com.google.android.c2dm.intent.RECEIVE");
        data.putExtra("wake", "1");
        data.putExtra("khq_pv", "sealed");
        final Intent token = new Intent("com.google.firebase.messaging.NEW_TOKEN");
        token.putExtra("token", TOKEN);

        assertFalse(PushOff.dropsWake(app, wake));
        level(NotifyLevel.OFF);
        assertTrue("at Off the SDK draws \"Khandaq\", \"New message\"", PushOff.dropsWake(app, wake));
        final Intent direct = new Intent("com.google.firebase.messaging.RECEIVE_DIRECT_BOOT");
        direct.putExtras(wake);
        assertTrue(PushOff.dropsWake(app, direct));
        assertFalse(PushOff.dropsWake(app, data));
        assertFalse(PushOff.dropsWake(app, token));
        assertFalse(PushOff.dropsWake(app, null));
    }

    /** A data wake while Tox is not running tells of somebody trying to reach us, never at Off. */
    @Test
    public void at_off_a_data_wake_shows_nothing()
    {
        assertTrue(WakePush.notificationsWanted(app));
        level(NotifyLevel.OFF);
        assertFalse(WakePush.notificationsWanted(app));
    }

    /** Where the rule is used. */
    @Test
    public void every_way_to_and_from_firebase_asks_the_level()
    {
        final String friend = java("HelperFriend.java");
        for (final String head : new String[]{"static void send_pushurl_to_friend(",
                                              "static void send_pushurl_to_all_friends()"})
        {
            final String sends = body(friend, head);
            // KHANDAQ (SEC-05, R2 A6): through the token of the space that registers push, which asks the levels.
            assertTrue(head, sends.contains("HelperRelay.route_space_token()"));
            assertFalse(head, sends.contains("global_notification_token"));
        }
        final String relay = java("HelperRelay.java");
        final String spaceToken = body(relay, "static String route_space_token()");
        assertTrue(spaceToken.contains("PushRoutes.secondRegisters()"));
        assertTrue(spaceToken.contains("own_push_token_load();"));
        assertTrue(java("PushRoutes.java").contains(
                "Spaces.secondLive() && !PushOff.off && (MainActivity.PREF__notification_level != NotifyLevel.OFF)"));
        assertTrue(body(relay, "static void send_pushtoken_to_relay()").trim()
                                                                    .startsWith("own_push_token_load();"));
        assertTrue(body(relay, "static void own_push_token_load()")
                       .contains("if (Spaces.secondLive() || PushOff.off)"));
        assertTrue(java("PushOff.java")
                       .contains("static TokenGot giveOut = HelperRelay::apply_notification_token_auto;"));

        final String application = java("MainApplication.java");
        final String start = body(application, "public void onCreate()");
        assertTrue(start.indexOf("PushOff.started(this);") > 0);
        assertTrue(start.indexOf("PushOff.started(this);")
                   < start.indexOf("org.khandaq.messenger.KhandaqPushHelper.initIfAvailable(this);"));
        assertTrue(flat(application).contains("NotificationPreference.load(sharedPreferences); "
                                              + "PushOff.settingsChanged(this); }"));

        final String messenger = "src/main/java/org/khandaq/messenger/";
        final String helper = flat(read(messenger + "KhandaqPushHelper.java"));
        final String atOff = "if (!com.zoffcc.applications.trifa.PushOff.firebaseReady()) { return; }";
        final int gate = helper.indexOf(atOff);
        assertTrue("no token is asked for at Off", gate > 0);
        assertTrue(gate < helper.indexOf("FirebaseMessaging.getInstance().getToken()"));
        final String service = flat(read(messenger + "KhandaqFirebaseMessagingService.java"));
        assertTrue(service.contains("public void handleIntent(@NonNull Intent intent) { if "
                                    + "(com.zoffcc.applications.trifa.PushOff.dropsWake(this, intent)) {"));
    }
}
