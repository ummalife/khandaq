package com.zoffcc.applications.trifa;

import android.app.Application;

import com.zoffcc.applications.sorm.InMemoryOrma;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1): PushRoutes for the profile open now, its database in memory and the relay,
 * Tox and the clock the test's own: 190/04 to each friend that comes online, the address each friend is given, the
 * route id asked for, kept with the token it names, asked for again with a new token and revoked at Off; and neither
 * the route id nor the route capability in a log, nor in what a backup reads.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushRoutesTest
{
    private static final String TOKEN = "test-token-one";
    private static final String TOKEN_TWO = "test-token-two";
    private static final String CAPABILITY = "dGVzdC1yb3V0ZS1jYXBhYmlsaXR5LW9mLXRoZS1zcGFjZQ";
    private static final String ROUTE_ONE = "11111111111111111111111111111111";
    private static final String ROUTE_TWO = "22222222222222222222222222222222";
    private static final String FRIEND = "AA00000000000000000000000000000000000000000000000000000000000001";
    private static final String OTHER = "BB00000000000000000000000000000000000000000000000000000000000002";
    private static final long T0 = 1765700000000L;
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final String JAVA = "src/main/java/com/zoffcc/applications/trifa/";

    private final AtomicLong now = new AtomicLong(T0);
    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<Integer> answers = Collections.synchronizedList(new ArrayList<>());
    private final List<String> given = Collections.synchronizedList(new ArrayList<>());
    private final List<String> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<String> seenAtRefresh = Collections.synchronizedList(new ArrayList<>());

    private PushRoutes.Packets keptPackets;
    private PushRoutes.Giving.Sink keptSink;
    private PushRoutes.Keeper.Relay keptRelay;
    private java.util.function.LongSupplier keptClock;
    private String keptToken;
    private boolean keptOff;

    @Before
    public void setUp() throws Exception
    {
        TrifaToxService.orma = new InMemoryOrma();
        keptPackets = PushRoutes.packets;
        keptSink = PushRoutes.sink;
        keptRelay = PushRoutes.relay;
        keptClock = PushRoutes.clock;
        keptToken = TRIFAGlobals.global_notification_token;
        keptOff = PushOff.off;
        PushOff.off = false;
        TRIFAGlobals.global_notification_token = TOKEN;
        HelperGeneric.set_g_opts(PushRoutes.KEY_CAPABILITY, CAPABILITY);
        PushRoutes.packets = (friendNumber, packet) -> sent.add(friendNumber + ":" + hex(packet));
        // A route address is given only with the address itself.
        PushRoutes.sink = (friend, what) -> given.add(
                friend + ":" + what + (((what == PushRoutes.Give.ROUTE) && (PushRoutes.routeAddress() == null))
                                       ? ":no address" : ""));
        PushRoutes.clock = now::get;
        PushRoutes.relay = new PushRoutes.Keeper.Relay()
        {
            @Override
            public int newRoute(final String[] route)
            {
                final int status = answer("new");
                if (status == 200)
                {
                    route[0] = TOKEN.equals(TRIFAGlobals.global_notification_token) ? ROUTE_ONE : ROUTE_TWO;
                }
                return status;
            }

            @Override
            public int refresh(final String route)
            {
                try
                {
                    PushRoutes.drainStateForTests();
                }
                catch (Exception e)
                {
                    throw new AssertionError(e);
                }
                // What the friend is given while the refresh waits, and whether its address is held.
                final String address = (PushRoutes.routeAddress() == null) ? ":no address" : "";
                seenAtRefresh.add(PushRoutes.choiceFor(FRIEND) + address);
                return answer("refresh");
            }

            @Override
            public int revoke()
            {
                return answer("revoke");
            }
        };
        PushRoutes.resetForTests();
        ShadowLog.clear();
    }

    @After
    public void tearDown() throws Exception
    {
        PushRoutes.resetForTests();
        PushRoutes.packets = keptPackets;
        PushRoutes.sink = keptSink;
        PushRoutes.relay = keptRelay;
        PushRoutes.clock = keptClock;
        TRIFAGlobals.global_notification_token = keptToken;
        PushOff.off = keptOff;
        TrifaToxService.orma = null;
    }

    private int answer(final String kind)
    {
        calls.add(kind);
        return answers.isEmpty() ? 200 : answers.remove(0);
    }

    private static String hex(final byte[] bytes)
    {
        final StringBuilder out = new StringBuilder();
        for (final byte b : bytes)
        {
            out.append(String.format("%02X", b & 0xff));
        }
        return out.toString();
    }

    private static void settle() throws Exception
    {
        PushRoutes.drainForTests();
    }

    /** A start of the app with what the database keeps: the process's state goes, as when it ends. */
    private void restart() throws Exception
    {
        PushRoutes.resetForTests();
        PushRoutes.started();
        settle();
    }

    private void startWithRouteOne() throws Exception
    {
        PushRoutes.started();
        settle();
        assertEquals(Arrays.asList("new"), calls);
    }

    @Test
    public void aStartAsksForTheRouteIdAndKeepsItWithTheTokenItNames() throws Exception
    {
        startWithRouteOne();
        assertEquals(ROUTE_ONE, HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE));
        assertEquals(Long.toString(T0), HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE_AT));
        assertEquals(PushRoutes.tokenHash(TOKEN), HelperGeneric.get_g_opts(PushRoutes.KEY_TOKEN));
        assertFalse(HelperGeneric.get_g_opts(PushRoutes.KEY_TOKEN).contains(TOKEN));
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_ONE, PushRoutes.routeAddress());

        // The next start keeps it, a month later it is refreshed.
        now.set(T0 + DAY);
        restart();
        assertEquals(Arrays.asList("new"), calls);
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_ONE, PushRoutes.routeAddress());
        now.set(T0 + 31 * DAY);
        restart();
        assertEquals(Arrays.asList("new", "refresh"), calls);
        assertEquals(Long.toString(T0 + 31 * DAY), HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE_AT));
    }

    @Test
    public void aFriendThatComesOnlineIsToldFirstAndOneThatWakesRoutesGetsTheRouteAddress() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        settle();
        assertEquals(Arrays.asList("7:BE040101"), sent);
        assertTrue(PushRoutes.deferred(FRIEND));
        assertEquals(Collections.emptyList(), given);

        PushRoutes.ability(FRIEND, true);
        settle();
        assertEquals(Arrays.asList(FRIEND + ":ROUTE"), given);
        assertFalse(PushRoutes.deferred(FRIEND));
        assertEquals(PushRoutes.Give.ROUTE, PushRoutes.choiceFor(FRIEND));
        assertEquals("[\"" + FRIEND + "\"]", HelperGeneric.get_g_opts(PushRoutes.KEY_FRIENDS));

        // Kept for the next connection: the route address at once.
        PushRoutes.friendOffline(FRIEND);
        restart();
        PushRoutes.friendOnline(7, FRIEND);
        settle();
        assertEquals(Arrays.asList(FRIEND + ":ROUTE", FRIEND + ":ROUTE"), given);
    }

    @Test
    public void aFriendThatSaysNothingGetsTheTokenAddressOnceItsTenSecondsPassed() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(8, OTHER);
        settle();
        now.addAndGet(PushRoutes.ABILITY_WAIT_MS - 1);
        PushRoutes.endWaits();
        settle();
        assertEquals(Collections.emptyList(), given);
        assertTrue(PushRoutes.deferred(OTHER));

        now.addAndGet(1);
        PushRoutes.endWaits();
        settle();
        assertEquals(Arrays.asList(OTHER + ":TOKEN"), given);
        assertEquals(PushRoutes.Give.TOKEN, PushRoutes.choiceFor(OTHER));
        assertEquals("[]", HelperGeneric.get_g_opts(PushRoutes.KEY_FRIENDS));
    }

    @Test
    public void aDeletedFriendIsForgotten() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        PushRoutes.forgetFriend(FRIEND);
        settle();
        assertEquals("[]", HelperGeneric.get_g_opts(PushRoutes.KEY_FRIENDS));
        assertEquals(PushRoutes.Give.TOKEN, PushRoutes.choiceFor(FRIEND));
    }

    @Test
    public void theSameTokenKeptAgainKeepsTheRouteIdAndGivesNothingNew() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        assertEquals(Arrays.asList(FRIEND + ":ROUTE"), given);

        // A first start keeps the token after the route id was asked for it: no second route id, nothing new.
        PushRoutes.tokenChanged();
        settle();
        assertEquals(Arrays.asList("new"), calls);
        assertEquals(Arrays.asList(FRIEND + ":ROUTE"), given);
        assertEquals(PushRoutes.Give.ROUTE, PushRoutes.choiceFor(FRIEND));
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_ONE, PushRoutes.routeAddress());
        assertEquals(ROUTE_ONE, HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE));
    }

    @Test
    public void aNewTokenDropsTheRouteIdAndAsksForOneThatNamesIt() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        TRIFAGlobals.global_notification_token = TOKEN_TWO;
        PushRoutes.tokenChanged();
        settle();
        assertEquals(Arrays.asList("new", "new"), calls);
        assertEquals(ROUTE_TWO, HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE));
        assertEquals(PushRoutes.tokenHash(TOKEN_TWO), HelperGeneric.get_g_opts(PushRoutes.KEY_TOKEN));
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_TWO, PushRoutes.routeAddress());
        assertEquals(Arrays.asList(FRIEND + ":ROUTE", FRIEND + ":ROUTE"), given);

        // A route id kept for another token is not used: it is asked for anew.
        HelperGeneric.set_g_opts(PushRoutes.KEY_TOKEN, PushRoutes.tokenHash(TOKEN));
        restart();
        assertEquals(Arrays.asList("new", "new", "new"), calls);
    }

    @Test
    public void aFailedRequestGivesTheTokenAddressAndTheRouteIdReplacesIt() throws Exception
    {
        // While the request is under way: nothing new.
        HelperGeneric.set_g_opts(PushRoutes.KEY_FRIENDS, "[\"" + FRIEND + "\"]");
        PushRoutes.friendOnline(7, FRIEND);
        settle();
        assertEquals(PushRoutes.Give.KEEP, PushRoutes.choiceFor(FRIEND));
        assertEquals(Collections.emptyList(), given);

        answers.add(404);
        PushRoutes.started();
        settle();
        assertEquals(Arrays.asList("new"), calls);
        assertEquals(Arrays.asList(FRIEND + ":TOKEN"), given);
        assertNull(PushRoutes.routeAddress());

        // A relay without routes is asked again at the next start, and its route id replaces the token address.
        now.addAndGet(DAY);
        PushRoutes.started();
        settle();
        assertEquals(Arrays.asList("new", "new"), calls);
        assertEquals(Arrays.asList(FRIEND + ":TOKEN", FRIEND + ":ROUTE"), given);
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_ONE, PushRoutes.routeAddress());
    }

    @Test
    public void aRouteIdLostGivesTheTokenAddressOnceUntilANewOneComes() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        PushRoutes.friendOffline(FRIEND);

        // A month later: the route id read at the start is given before its refresh, which the relay answers 404,
        // and the new one asked for at once is refused.
        now.set(T0 + 31 * DAY);
        answers.addAll(Arrays.asList(404, 503));
        restart();
        assertEquals(Arrays.asList("new", "refresh", "new"), calls);
        assertEquals(Arrays.asList("ROUTE"), seenAtRefresh);
        assertNull(PushRoutes.routeAddress());
        assertEquals(PushRoutes.Give.TOKEN, PushRoutes.choiceFor(FRIEND));
        PushRoutes.friendOnline(7, FRIEND);
        settle();
        assertEquals(Arrays.asList(FRIEND + ":ROUTE", FRIEND + ":TOKEN"), given);

        // Refused again: nothing more goes; then given: the route address.
        now.addAndGet(60_000);
        answers.add(503);
        PushRoutes.started();
        settle();
        assertEquals(Arrays.asList(FRIEND + ":ROUTE", FRIEND + ":TOKEN"), given);
        PushRoutes.started();
        settle();
        assertEquals(Arrays.asList("new", "refresh", "new", "new", "new"), calls);
        assertEquals(Arrays.asList(FRIEND + ":ROUTE", FRIEND + ":TOKEN", FRIEND + ":ROUTE"), given);
        assertEquals("https://push.khandaq.org/wake?r=" + ROUTE_ONE, PushRoutes.routeAddress());
    }

    @Test
    public void offRevokesTheRouteIdAndKeepsTheRevokeUntilTheRelayTakesIt() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        answers.add(503);
        PushOff.off = true;
        TRIFAGlobals.global_notification_token = null;
        PushRoutes.levelOff();
        settle();
        assertEquals(Arrays.asList("new", "revoke"), calls);
        assertNull(HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE));
        assertEquals("1", HelperGeneric.get_g_opts(PushRoutes.KEY_REVOKE));
        assertNull(PushRoutes.routeAddress());
        assertEquals(PushRoutes.Give.NONE, PushRoutes.choiceFor(FRIEND));

        restart();
        assertEquals(Arrays.asList("new", "revoke", "revoke"), calls);
        assertNull(HelperGeneric.get_g_opts(PushRoutes.KEY_REVOKE));

        // Leaving Off: a new token asks for a new route id.
        PushOff.off = false;
        PushRoutes.levelOn();
        TRIFAGlobals.global_notification_token = TOKEN_TWO;
        PushRoutes.tokenChanged();
        settle();
        assertEquals(Arrays.asList("new", "revoke", "revoke", "new"), calls);
        assertEquals(ROUTE_TWO, HelperGeneric.get_g_opts(PushRoutes.KEY_ROUTE));
    }

    /** Runs {@code body} in a second space of the test's own, at the second space's level {@code level}. */
    private void inSecondSpace(final int level, final ThrowingRunnable body) throws Exception
    {
        final boolean keptSpaces = Spaces.spacesOn;
        final int keptLevel = MainActivity.PREF__notification_level;
        Spaces.spacesOn = true;
        Spaces.run(new Spaces.Live("0f1e2d3c4b5a69788796a5b4c3d2e1f0", "secret",
                                   new SpacePreferencesTest.MemoryStore()));
        MainActivity.PREF__notification_level = level;
        try
        {
            assertTrue(Spaces.secondLive());
            PushRoutes.resetForTests();
            body.run();
        }
        finally
        {
            Spaces.runMain();
            Spaces.spacesOn = keptSpaces;
            MainActivity.PREF__notification_level = keptLevel;
        }
    }

    private interface ThrowingRunnable
    {
        void run() throws Exception;
    }

    /** A token of the shape FCM gives, as the second space takes one (HelperRelay.apply_notification_token_auto). */
    private static final String DEVICE_TOKEN = "dGVzdC10b2tlbi1zZWNvbmQ:APA91bH" + "x".repeat(140);
    private static final String FRIEND_TWO = "AA00000000000000000000000000000000000000000000000000000000000002";

    @Test
    public void theSecondSpaceAtOffAsksTheRelayForNothingAndGivesNoAddress() throws Exception
    {
        inSecondSpace(NotifyLevel.OFF, () -> {
            PushRoutes.started();
            HelperRelay.apply_notification_token_auto(DEVICE_TOKEN);
            PushRoutes.friendOnline(7, FRIEND);
            PushRoutes.ability(FRIEND, true);
            settle();
            assertEquals(Arrays.asList("7:BE040101"), sent);
            assertEquals(Collections.emptyList(), calls);
            assertEquals(Collections.emptyList(), given);
            assertEquals(PushRoutes.Give.NONE, PushRoutes.choiceFor(FRIEND));
            assertNull(PushRoutes.routeAddress());
            assertNull(HelperRelay.route_space_token());
        });
    }

    @Test
    public void theSecondSpaceGivesItsRouteAddressOnlyAndNeverTheToken() throws Exception
    {
        inSecondSpace(NotifyLevel.NORMAL, () -> {
            answers.add(200);
            PushRoutes.started();
            HelperRelay.apply_notification_token_auto(DEVICE_TOKEN);
            PushRoutes.friendOnline(7, FRIEND);
            PushRoutes.ability(FRIEND, true);
            PushRoutes.friendOnline(8, FRIEND_TWO);
            settle();
            assertEquals(Arrays.asList("new"), calls);
            assertEquals(Arrays.asList(FRIEND + ":ROUTE"), given);
            assertEquals(PushRoutes.Give.ROUTE, PushRoutes.choiceFor(FRIEND));
            assertNotNull(PushRoutes.routeAddress());
            // A friend that says nothing, once its 10 s passed, and one whose request failed: no token address ever.
            now.addAndGet(PushRoutes.ABILITY_WAIT_MS);
            PushRoutes.endWaits();
            settle();
            assertEquals(PushRoutes.Give.NONE, PushRoutes.choiceFor(FRIEND_TWO));
            assertEquals(Arrays.asList(FRIEND + ":ROUTE"), given);
            // The device's token went nowhere the main space's goes: not its token, not its database.
            assertFalse(DEVICE_TOKEN.equals(TRIFAGlobals.global_notification_token));
            assertFalse(DEVICE_TOKEN.equals(HelperGeneric.get_g_opts(TRIFAGlobals.NOTIFICATION_TOKEN_DB_KEY)));
        });
    }

    @Test
    public void theSecondSpaceAtOffRevokesItsRouteIdAndOutOfOffAsksAnew() throws Exception
    {
        inSecondSpace(NotifyLevel.NORMAL, () -> {
            answers.addAll(Arrays.asList(200, 200, 200));
            PushRoutes.started();
            HelperRelay.apply_notification_token_auto(DEVICE_TOKEN);
            settle();
            assertEquals(Arrays.asList("new"), calls);

            MainActivity.PREF__notification_level = NotifyLevel.OFF;
            assertFalse(PushRoutes.secondLevelChanged());
            settle();
            assertEquals(Arrays.asList("new", "revoke"), calls);
            assertNull(PushRoutes.routeAddress());

            MainActivity.PREF__notification_level = NotifyLevel.NO_TEXT;
            assertFalse(PushRoutes.secondLevelChanged());
            settle();
            assertEquals(Arrays.asList("new", "revoke", "new"), calls);
            assertNotNull(PushRoutes.routeAddress());
        });
    }

    @Test
    public void theMainSpaceAtOffClosesTheSecondSpacesRegistration() throws Exception
    {
        PushOff.off = true;
        inSecondSpace(NotifyLevel.NORMAL, () -> {
            PushRoutes.started();
            HelperRelay.apply_notification_token_auto(DEVICE_TOKEN);
            PushRoutes.friendOnline(7, FRIEND);
            PushRoutes.ability(FRIEND, true);
            settle();
            assertEquals(Collections.emptyList(), calls);
            assertEquals(PushRoutes.Give.NONE, PushRoutes.choiceFor(FRIEND));
            assertNull(HelperRelay.route_space_token());
        });
    }

    @Test
    public void neitherTheRouteIdNorTheCapabilityIsEverLogged() throws Exception
    {
        startWithRouteOne();
        PushRoutes.friendOnline(7, FRIEND);
        PushRoutes.ability(FRIEND, true);
        settle();
        now.set(T0 + 31 * DAY);
        answers.addAll(Arrays.asList(500, 404));
        restart();
        now.addAndGet(60_000);
        PushRoutes.started();
        settle();
        TRIFAGlobals.global_notification_token = TOKEN_TWO;
        PushRoutes.tokenChanged();
        settle();
        answers.add(503);
        PushOff.off = true;
        TRIFAGlobals.global_notification_token = null;
        PushRoutes.levelOff();
        settle();
        assertEquals(Arrays.asList("new", "refresh", "refresh", "new", "new", "revoke"), calls);

        int lines = 0;
        for (final ShadowLog.LogItem item : ShadowLog.getLogs())
        {
            final String thrown = (item.throwable == null) ? "" : item.throwable.toString();
            final String line = item.tag + " " + item.msg + " " + thrown;
            for (final String secret : Arrays.asList(ROUTE_ONE, ROUTE_TWO, CAPABILITY, TOKEN, TOKEN_TWO))
            {
                assertFalse("logged: " + item.tag, line.contains(secret));
            }
            if ("trifa.PushRoutes".equals(item.tag))
            {
                lines++;
            }
        }
        assertTrue("the calls are logged, by their kind and status", lines >= 6);
    }

    @Test
    public void noBackupReadsTheOptionsOfRoutes() throws Exception
    {
        final File dir = new File(JAVA);
        final String[] names = dir.list((parent, name) -> name.contains("Backup") && name.endsWith(".java"));
        assertTrue(names != null && names.length > 3);
        for (final String name : names)
        {
            final String text = new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8);
            assertFalse(name, text.contains("push_route"));
            assertFalse(name, text.contains("PushRoutes"));
            assertFalse(name, text.contains("selectFromTRIFADatabaseGlobalsNew"));
        }
    }
}
