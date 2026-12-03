package com.zoffcc.applications.trifa;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): the update check of the phone end to end on the JVM (docs/UPDATES.md sections 5 to 7): a server
 * on 127.0.0.1, a throwaway key in place of the release key, a clock and direct executors. What it holds: only a
 * manifest signed by the key is read and kept; a file changed on the disk, or older than one verified before, is
 * dropped; offline or with a proxy that has no address nothing is sent; when the check fails, nothing blocks the app,
 * and a minimum known only from a fetch older than 7 days never does; a check runs only when it is due, and the window
 * keeps to Later, to once a run, to the rollout and to what Play says.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class UpdateCheckTest
{
    private static final long NOW = 1796183600L;
    private static final long SERIAL = 1796180000L;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private UpdateTestServer server;
    private UpdateTestSigner signer;
    private SharedPreferences prefs;
    private File cacheDir;
    private final AtomicLong clock = new AtomicLong(NOW);
    private boolean online = true;
    private UpdateCheck.Route route = UpdateCheck.Route.through(null);
    private boolean inFront = true;
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private final List<String> storeAsked = new ArrayList<>();
    private UpdatePolicy.Store storeAnswer = UpdatePolicy.Store.UNKNOWN;
    private int changes;

    @Before
    public void start() throws IOException
    {
        server = new UpdateTestServer();
        signer = new UpdateTestSigner();
        final Context context = ApplicationProvider.getApplicationContext();
        prefs = context.getSharedPreferences("update-test-" + System.nanoTime(), Context.MODE_PRIVATE);
        cacheDir = new File(folder.getRoot(), UpdateState.CACHE_DIR);
    }

    @After
    public void stop() throws IOException
    {
        server.close();
    }

    private UpdateCheck.Setup setup(final String channel)
    {
        final UpdateCheck.Setup setup = new UpdateCheck.Setup();
        setup.manifestUrl = server.url("/khandaq-update.json");
        setup.signatureUrl = server.url("/khandaq-update.json.sig");
        setup.keys.add(signer.publicKey);
        setup.verifier = UpdateTestSigner.JDK;
        setup.channel = channel;
        setup.running = "10830";
        setup.os = "26";
        setup.timeoutMs = 2_000;
        setup.clock = clock::get;
        setup.work = Runnable::run;
        setup.main = Runnable::run;
        setup.scheduler = new UpdateCheck.Scheduler()
        {
            @Override
            public void schedule(final Runnable task, final long delayMs)
            {
                tasks.add(task);
                delays.add(delayMs);
            }

            @Override
            public void cancel(final Runnable task)
            {
                final int at = tasks.indexOf(task);
                if (at >= 0)
                {
                    tasks.remove(at);
                    delays.remove(at);
                }
            }
        };
        setup.network = new UpdateCheck.Network()
        {
            @Override
            public boolean online()
            {
                return online;
            }

            @Override
            public UpdateCheck.Route route()
            {
                return route;
            }
        };
        if (UpdatePolicy.PLAY.equals(channel))
        {
            setup.store = (build, required, listener) -> {
                storeAsked.add(build + (required ? " immediate" : " flexible"));
                listener.answered(new PlayAvailability.Answer(storeAnswer, null, false));
            };
        }
        setup.inFront = () -> inFront;
        setup.random = new Random(7);
        return setup;
    }

    private UpdateCheck check(final String channel)
    {
        final UpdateCheck made = new UpdateCheck(new UpdateState(prefs, cacheDir), setup(channel));
        made.addListener(manual -> changes++);
        return made;
    }

    /** A manifest of the shape the release writes, with one Android entry. */
    private static byte[] manifest(final long serial, final String channel, final long build, final String extra)
    {
        return ("{\"enabled\":true,\"platforms\":{\"android\":{\"channels\":{\"" + channel + "\":{\"build\":" + build
                + ",\"kind\":\"regular\",\"notes\":{\"en\":\"Fixes.\",\"ru\":\"Исправления.\"},"
                + "\"released\":\"2026-12-02\",\"remindHours\":72,\"rollout\":100,\"version\":\"0.2.98\"" + extra
                + "}},\"enabled\":true}},\"schema\":\"khandaq-update/2\",\"serial\":" + serial + "}\n")
                .getBytes(StandardCharsets.UTF_8);
    }

    private void serve(final byte[] manifest, final byte[] signature)
    {
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(200, manifest));
        server.answer("/khandaq-update.json.sig", new UpdateTestServer.Reply(200, signature));
    }

    private void serveSigned(final byte[] manifest)
    {
        serve(manifest, signer.sign(manifest, UpdatePolicy.NAMESPACE));
    }

    private static final String REQUIRED = ",\"minimum\":{\"build\":10835,\"reason\":\"security\"}";

    // ---- what is read and kept ----

    @Test
    public void keepsAManifestSignedByTheKeyAndReadsItAgainAtTheNextStart()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck first = check("direct");
        first.checkNow();
        assertEquals(UpdateCheck.Status.AVAILABLE, first.status());
        assertEquals(UpdatePolicy.Action.PROMPT, first.decide(false, false).action);
        final UpdateState state = new UpdateState(prefs, cacheDir);
        assertEquals(SERIAL, state.serial());
        assertEquals(NOW, state.lastCheck());
        assertTrue(state.hasCache());

        final UpdateCheck next = check("direct");
        assertNull(next.entry());
        next.restore();
        assertNotNull(next.entry());
        assertEquals("0.2.98", next.entry().version);
        assertEquals(UpdatePolicy.Action.PROMPT, next.decide(false, false).action);
        assertEquals(UpdateCheck.Status.AVAILABLE, next.status());
    }

    @Test
    public void readsNothingSignedByAnotherKeyOrInAnotherNamespace()
    {
        final byte[] body = manifest(SERIAL, "direct", 10840, REQUIRED);
        serve(body, new UpdateTestSigner().sign(body, UpdatePolicy.NAMESPACE));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(UpdateCheck.Status.FAILED, check.status());
        assertNull(check.entry());
        assertEquals(UpdatePolicy.Action.NONE, check.decide(false, false).action);

        serve(body, signer.sign(body, "khandaq-desktop-update"));
        check.checkNow();
        assertNull(check.entry());

        final byte[] changed = body.clone();
        // The last digit of the serial.
        changed[changed.length - 3] = '1';
        serve(changed, signer.sign(body, UpdatePolicy.NAMESPACE));
        check.checkNow();
        assertNull(check.entry());

        final UpdateState state = new UpdateState(prefs, cacheDir);
        assertFalse("nothing of it is kept", state.hasCache());
        assertEquals(0L, state.serial());
    }

    @Test
    public void dropsAKeptFileChangedOnTheDisk() throws IOException
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        check("direct").checkNow();
        final File kept = new File(cacheDir, UpdateState.CACHE_NAME);
        assertTrue(kept.isFile());
        final String text = new String(Files.readAllBytes(kept.toPath()), StandardCharsets.UTF_8);
        Files.write(kept.toPath(), text.replace("10840", "10841").getBytes(StandardCharsets.UTF_8));

        final UpdateCheck next = check("direct");
        next.restore();
        assertNull(next.entry());
        assertEquals(UpdatePolicy.Action.NONE, next.decide(false, false).action);
        assertFalse(new UpdateState(prefs, cacheDir).hasCache());
    }

    @Test
    public void refusesASignedManifestOlderThanOneVerifiedBefore()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.checkNow();
        // Served again later by a stale cache, or by whoever would keep the phone from hearing of a newer release.
        serveSigned(manifest(SERIAL - 1, "direct", 10900, ""));
        clock.addAndGet(UpdateCheck.DAY_SECONDS);
        check.checkNow();
        assertEquals(UpdateCheck.Status.FAILED, check.status());
        assertEquals("0.2.98", check.entry().version);
        assertEquals(10840L, check.entry().axis[0]);
        assertEquals(SERIAL, new UpdateState(prefs, cacheDir).serial());
    }

    @Test
    public void neverOffersLessThanTheHighestBuildSeen()
    {
        serveSigned(manifest(SERIAL, "direct", 10850, ""));
        final UpdateCheck check = check("direct");
        check.checkNow();
        serveSigned(manifest(SERIAL + 10, "direct", 10840, ""));
        check.checkNow();
        assertEquals("10850", new UpdateState(prefs, cacheDir).seen("direct"));
        assertEquals("older-than-seen", check.decide(false, true).why);
    }

    @Test
    public void asksIfModifiedSinceTheSerialHeldAndKeepsTheFileOn304()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.checkNow();
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(304, null));
        clock.addAndGet(UpdateCheck.DAY_SECONDS);
        check.checkNow();
        assertEquals(UpdateFetch.httpDate(SERIAL),
                     server.seen.get(server.seen.size() - 1).headers.get("if-modified-since"));
        assertEquals(UpdateCheck.Status.AVAILABLE, check.status());
        assertEquals(NOW + UpdateCheck.DAY_SECONDS, new UpdateState(prefs, cacheDir).lastCheck());
        assertEquals(3, server.seen.size());
    }

    // ---- nothing sent ----

    @Test
    public void sendsNothingOfflineAndCountsNeitherSuccessNorFailure()
    {
        online = false;
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.foreground();
        assertEquals(1, tasks.size());
        tasks.get(0).run();
        assertEquals("an automatic check says nothing", UpdateCheck.Status.IDLE, check.status());
        check.checkNow();
        assertEquals(0, server.seen.size());
        assertEquals("the button says there is no network", UpdateCheck.Status.OFFLINE, check.status());
        assertTrue("still due once the network is back", check.due());
        assertEquals(-1L, new UpdateState(prefs, cacheDir).lastCheck());
    }

    @Test
    public void sendsNothingAroundAProxyWithoutAnAddress()
    {
        route = UpdateCheck.Route.refused();
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(0, server.seen.size());
        assertEquals(UpdateCheck.Status.FAILED, check.status());
    }

    @Test
    public void goesThroughTheProxyOfTox() throws IOException
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        // A SOCKS proxy nobody listens on: the request fails rather than going around it.
        final int port;
        try (ServerSocket gone = new ServerSocket(0))
        {
            port = gone.getLocalPort();
        }
        route = UpdateCheck.Route.through(new Proxy(Proxy.Type.SOCKS, new InetSocketAddress("127.0.0.1", port)));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(UpdateCheck.Status.FAILED, check.status());
        assertEquals(0, server.seen.size());
    }

    @Test
    public void aCopyWithoutAChannelNeverChecks()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check(null);
        assertFalse(check.supported());
        check.foreground();
        check.checkNow();
        assertTrue(tasks.isEmpty());
        assertEquals(0, server.seen.size());
    }

    // ---- nothing blocks when anything fails ----

    @Test
    public void aFailedCheckBlocksNothing()
    {
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(500, null));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(UpdateCheck.Status.FAILED, check.status());
        assertEquals(UpdatePolicy.Action.NONE, check.decide(false, false).action);
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(200, "{not json".getBytes(StandardCharsets.UTF_8)));
        server.answer("/khandaq-update.json.sig", new UpdateTestServer.Reply(200, "x".getBytes(StandardCharsets.UTF_8)));
        check.checkNow();
        assertEquals(UpdatePolicy.Action.NONE, check.decide(false, false).action);
    }

    @Test
    public void aMinimumBlocksOnlyFromAFetchOfTheLastSevenDays()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, REQUIRED));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(UpdatePolicy.Action.REQUIRED, check.decide(false, false).action);
        assertEquals("never over a call or a recording", UpdatePolicy.Action.BADGE, check.decide(true, false).action);
        assertEquals("required-busy", check.decide(true, false).why);

        // The server goes away: every check after fails, and in 7 days the minimum asks without blocking.
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(503, null));
        clock.addAndGet(7L * UpdateCheck.DAY_SECONDS + 1);
        check.checkNow();
        assertEquals(UpdateCheck.Status.FAILED, check.status());
        final UpdatePolicy.Decision stale = check.decide(false, false);
        assertNotEquals(UpdatePolicy.Action.REQUIRED, stale.action);
        assertEquals(UpdatePolicy.IMPORTANT, stale.kind);

        // A restart reads the kept file and its fetch time, and does not block either.
        final UpdateCheck next = check("direct");
        next.restore();
        assertNotNull(next.entry());
        assertNotEquals(UpdatePolicy.Action.REQUIRED, next.decide(false, false).action);
    }

    @Test
    public void aMinimumFetchedAheadOfTheClockDoesNotBlock()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, REQUIRED));
        final UpdateCheck check = check("direct");
        check.checkNow();
        // The clock set back by a day: the fetch is in the future.
        clock.addAndGet(-UpdateCheck.DAY_SECONDS);
        assertNotEquals(UpdatePolicy.Action.REQUIRED, check.decide(false, false).action);
    }

    // ---- when ----

    @Test
    public void checksAfterTheStartAndAfterAReturnOnlyWhenDue()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.foreground();
        assertEquals(1, tasks.size());
        assertTrue(delays.get(0) >= 60_000L && delays.get(0) <= 180_000L);
        assertEquals("nothing at once", 0, server.seen.size());
        tasks.remove(0).run();
        delays.clear();
        assertEquals(2, server.seen.size());

        check.foreground();
        assertTrue("a day has not passed", tasks.isEmpty());
        clock.addAndGet(UpdateCheck.DAY_SECONDS);
        check.foreground();
        assertEquals(1, tasks.size());
        assertTrue(delays.get(0) >= 3_000L && delays.get(0) <= 10_000L);

        // Away again before it ran: it waits for the return.
        inFront = false;
        tasks.remove(0).run();
        assertEquals(2, server.seen.size());
    }

    @Test
    public void theStartWaitsAsAReturnDoesAndAFailureIsKeptAcrossStarts()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        check("direct").checkNow();
        assertEquals(2, server.seen.size());
        // The process starts again: a day has not passed since the check that went through.
        check("direct").foreground();
        assertTrue("a start within the day", tasks.isEmpty());

        clock.addAndGet(UpdateCheck.DAY_SECONDS);
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(500, null));
        check("direct").checkNow();
        assertEquals(3, server.seen.size());
        // And again: the wait after the failure holds across the start.
        clock.addAndGet(UpdateCheck.RETRY_SECONDS * 7 / 10 - 60);
        check("direct").foreground();
        assertTrue("a start before 70 % of 6 h after a failure", tasks.isEmpty());
        clock.addAndGet(UpdateCheck.RETRY_SECONDS * 6 / 10 + 120);
        check("direct").foreground();
        assertEquals("by 130 % of 6 h", 1, tasks.size());
        assertTrue(delays.get(0) >= 60_000L && delays.get(0) <= 180_000L);
    }

    @Test
    public void theSwitchStopsTheAutomaticChecksButNotTheButton()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.setAuto(false);
        check.foreground();
        assertTrue(tasks.isEmpty());
        check.checkNow();
        assertEquals(2, server.seen.size());
        assertTrue(new UpdateState(prefs, cacheDir).hasCache());
    }

    @Test
    public void triesAgainSixHoursOrSoAfterAFailure()
    {
        server.answer("/khandaq-update.json", new UpdateTestServer.Reply(500, null));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertFalse(check.due());
        clock.addAndGet(UpdateCheck.RETRY_SECONDS * 7 / 10 - 60);
        assertFalse("not before 70 % of 6 h", check.due());
        clock.addAndGet(UpdateCheck.RETRY_SECONDS * 6 / 10 + 120);
        assertTrue("by 130 % of 6 h", check.due());
    }

    // ---- the window ----

    @Test
    public void laterAndOnceARunHoldTheWindow()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals(UpdatePolicy.Action.PROMPT, check.decide(false, false).action);
        check.later(UpdatePolicy.REGULAR);
        assertEquals("later", check.decide(false, false).why);
        assertEquals("the button shows it all the same", UpdatePolicy.Action.PROMPT, check.decide(false, true).action);
        clock.addAndGet(72L * 3600L);
        assertEquals(UpdatePolicy.Action.PROMPT, check.decide(false, false).action);
        check.markShown();
        assertEquals("session", check.decide(false, false).why);
    }

    @Test
    public void aPausedRolloutOffersOnlyToTheButton()
    {
        final byte[] paused = new String(manifest(SERIAL, "direct", 10840, ""), StandardCharsets.UTF_8)
                .replace("\"rollout\":100", "\"rollout\":0").getBytes(StandardCharsets.UTF_8);
        serveSigned(paused);
        final UpdateCheck check = check("direct");
        check.checkNow();
        assertEquals("rollout", check.decide(false, false).why);
        assertEquals(UpdatePolicy.Action.PROMPT, check.decide(false, true).action);
    }

    @Test
    public void asksPlayAndFollowsItsAnswer()
    {
        storeAnswer = UpdatePolicy.Store.NOT_AVAILABLE;
        serveSigned(manifest(SERIAL, "play", 10840, ""));
        final UpdateCheck check = check("play");
        check.checkNow();
        assertEquals(1, storeAsked.size());
        assertEquals("10840 flexible", storeAsked.get(0));
        assertEquals("store-not-ready", check.decide(false, false).why);
        assertEquals("nor by hand", UpdatePolicy.Action.NONE, check.decide(false, true).action);

        storeAnswer = UpdatePolicy.Store.AVAILABLE;
        check.askStore();
        assertEquals(UpdatePolicy.Action.PROMPT, check.decide(false, false).action);
        assertTrue(changes > 0);
    }

    @Test
    public void asksPlayForTheImmediateFlowWhenRequired()
    {
        serveSigned(manifest(SERIAL, "play", 10840, REQUIRED));
        final UpdateCheck check = check("play");
        check.checkNow();
        assertEquals("10840 immediate", storeAsked.get(0));
        assertEquals(UpdatePolicy.Action.REQUIRED, check.decide(false, false).action);
        storeAnswer = UpdatePolicy.Store.NOT_AVAILABLE;
        check.askStore();
        assertEquals("Play has no update for this device: nothing is required", UpdatePolicy.Action.NONE,
                     check.decide(false, false).action);
    }

    @Test
    public void asksPlayNothingForADirectCopy()
    {
        serveSigned(manifest(SERIAL, "direct", 10840, ""));
        check("direct").checkNow();
        assertTrue(storeAsked.isEmpty());
    }
}
