package com.zoffcc.applications.trifa;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): the request of the update manifest (docs/UPDATES.md section 6) against a server on 127.0.0.1:
 * a plain GET with three fixed headers and If-Modified-Since the serial held, nothing that tells one phone from
 * another, no redirect followed, every wait and every body bounded; 304 is the file held, anything but 200 a failure.
 */
public class UpdateFetchTest
{
    private static final byte[] MANIFEST = "{\"schema\": \"khandaq-update/2\"}\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SIGNATURE = "-----BEGIN SSH SIGNATURE-----\n".getBytes(StandardCharsets.US_ASCII);
    /** Host and Connection come with HTTP/1.1 itself; nothing else may be sent. */
    private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList(
            "host", "connection", "user-agent", "accept-language", "accept-encoding", "if-modified-since"));

    private UpdateTestServer server;

    @Before
    public void start() throws IOException
    {
        server = new UpdateTestServer();
    }

    @After
    public void stop() throws IOException
    {
        server.close();
    }

    private UpdateFetch.Result fetch(final long cachedSerial)
    {
        return fetch(cachedSerial, 5_000);
    }

    private UpdateFetch.Result fetch(final long cachedSerial, final int timeoutMs)
    {
        return UpdateFetch.fetch(UpdateFetch.client(null, timeoutMs), server.url("/m.json"), server.url("/m.json.sig"),
                                 cachedSerial);
    }

    @Test
    public void fetchesTheManifestThenItsSignature()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(200, MANIFEST));
        server.answer("/m.json.sig", new UpdateTestServer.Reply(200, SIGNATURE));
        final UpdateFetch.Result result = fetch(0);
        assertEquals(result.why, UpdateFetch.Kind.FETCHED, result.kind);
        assertArrayEquals(MANIFEST, result.manifest);
        assertArrayEquals(SIGNATURE, result.signature);
        assertEquals(Arrays.asList("/m.json", "/m.json.sig"), server.paths());
    }

    @Test
    public void sendsThreeFixedHeadersAndNothingOfThePhone()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(200, MANIFEST));
        server.answer("/m.json.sig", new UpdateTestServer.Reply(200, SIGNATURE));
        fetch(0);
        assertEquals(2, server.seen.size());
        for (final UpdateTestServer.Seen one : server.seen)
        {
            assertTrue(one.line, one.line.startsWith("GET /m.json"));
            assertTrue(one.line, one.line.endsWith(" HTTP/1.1"));
            assertFalse("no query: " + one.line, one.path.contains("?"));
            assertEquals("Khandaq", one.headers.get("user-agent"));
            assertEquals("*", one.headers.get("accept-language"));
            assertEquals("identity", one.headers.get("accept-encoding"));
            final Set<String> extra = new HashSet<>(one.headers.keySet());
            extra.removeAll(ALLOWED);
            assertEquals(Collections.emptySet(), extra);
            assertNull("nothing held, nothing asked", one.headers.get("if-modified-since"));
        }
    }

    @Test
    public void asksIfModifiedSinceTheSerialHeldAndTakes304AsTheFileHeld()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(304, null));
        final UpdateFetch.Result result = fetch(784111777L);
        assertEquals(UpdateFetch.Kind.UNCHANGED, result.kind);
        assertEquals("one request: no signature with 304", Collections.singletonList("/m.json"), server.paths());
        assertEquals("Sun, 06 Nov 1994 08:49:37 GMT", server.seen.get(0).headers.get("if-modified-since"));
    }

    @Test
    public void takesA304ForNothingHeldAsAFailure()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(304, null));
        assertEquals(UpdateFetch.Kind.FAILED, fetch(0).kind);
    }

    @Test
    public void writesTheHttpDateInEnglishWhateverTheLanguage()
    {
        final Locale was = Locale.getDefault();
        try
        {
            Locale.setDefault(new Locale("ar", "EG"));
            assertEquals("Thu, 01 Jan 1970 00:00:00 GMT", UpdateFetch.httpDate(0));
            assertEquals("Sun, 06 Nov 1994 08:49:37 GMT", UpdateFetch.httpDate(784111777L));
        }
        finally
        {
            Locale.setDefault(was);
        }
    }

    @Test
    public void failsOnAnythingButTwoHundred()
    {
        for (final int status : new int[]{404, 500, 503, 204})
        {
            server.answer("/m.json", new UpdateTestServer.Reply(status, MANIFEST));
            server.answer("/m.json.sig", new UpdateTestServer.Reply(200, SIGNATURE));
            assertEquals("status " + status, UpdateFetch.Kind.FAILED, fetch(0).kind);
        }
    }

    @Test
    public void followsNoRedirect()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(302, null).header("Location", server.url("/elsewhere")));
        server.answer("/elsewhere", new UpdateTestServer.Reply(200, MANIFEST));
        assertEquals(UpdateFetch.Kind.FAILED, fetch(0).kind);
        assertEquals(Collections.singletonList("/m.json"), server.paths());
    }

    @Test
    public void failsWithoutTheSignature()
    {
        server.answer("/m.json", new UpdateTestServer.Reply(200, MANIFEST));
        assertEquals(UpdateFetch.Kind.FAILED, fetch(0).kind);
        server.answer("/m.json.sig", new UpdateTestServer.Reply(302, SIGNATURE).header("Location", "/m.json"));
        assertEquals(UpdateFetch.Kind.FAILED, fetch(0).kind);
    }

    @Test
    public void readsNoMoreThanTheLimits()
    {
        server.answer("/m.json.sig", new UpdateTestServer.Reply(200, SIGNATURE));
        server.answer("/m.json", new UpdateTestServer.Reply(200, new byte[UpdatePolicy.MANIFEST_LIMIT]));
        assertEquals("the limit itself", UpdateFetch.Kind.FETCHED, fetch(0).kind);
        server.answer("/m.json", new UpdateTestServer.Reply(200, new byte[UpdatePolicy.MANIFEST_LIMIT + 1]));
        assertEquals("announced over", UpdateFetch.Kind.FAILED, fetch(0).kind);
        final UpdateTestServer.Reply unannounced = new UpdateTestServer.Reply(200,
                                                                              new byte[UpdatePolicy.MANIFEST_LIMIT + 1]);
        unannounced.noLength = true;
        server.answer("/m.json", unannounced);
        assertEquals("grown over", UpdateFetch.Kind.FAILED, fetch(0).kind);
        server.answer("/m.json", new UpdateTestServer.Reply(200, MANIFEST));
        server.answer("/m.json.sig", new UpdateTestServer.Reply(200, new byte[UpdatePolicy.SIGNATURE_LIMIT + 1]));
        assertEquals("a signature over its limit", UpdateFetch.Kind.FAILED, fetch(0).kind);
    }

    @Test
    public void givesUpAfterTheTimeout()
    {
        final UpdateTestServer.Reply silent = new UpdateTestServer.Reply(200, MANIFEST);
        silent.hang = true;
        server.answer("/m.json", silent);
        final long started = System.nanoTime();
        assertEquals(UpdateFetch.Kind.FAILED, fetch(0, 300).kind);
        assertTrue("bounded by the timeout", System.nanoTime() - started < 5_000_000_000L);
    }

    @Test
    public void failsWhenNothingListens() throws IOException
    {
        final int port;
        try (ServerSocket gone = new ServerSocket(0))
        {
            port = gone.getLocalPort();
        }
        final UpdateFetch.Result result = UpdateFetch.fetch(UpdateFetch.client(null, 2_000),
                                                            "http://127.0.0.1:" + port + "/m.json",
                                                            "http://127.0.0.1:" + port + "/m.json.sig", 0);
        assertEquals(UpdateFetch.Kind.FAILED, result.kind);
    }
}
