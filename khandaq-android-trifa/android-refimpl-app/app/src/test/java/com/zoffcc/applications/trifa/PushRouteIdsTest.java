package com.zoffcc.applications.trifa;

import org.junit.Test;

import org.khandaq.messenger.KhandaqPush;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 18 R1; docs/PUSH_RELAY.md, Route ids; docs/PUSH_PREVIEWS.md, A call): a contact's push address may
 * be a route id, https://push.khandaq.org/wake?r=<32 lowercase hex>, which this client wakes as it wakes a token
 * address, with the route id in the body where the token was; and a preview may be a call, which says "Incoming
 * call" by the level. Nothing here publishes a route id: that is R2.
 */
public class PushRouteIdsTest
{
    private static final String ROUTE = "0123456789abcdef0123456789abcdef";
    private static final String SENDER = "AABBCCDDEEFF00112233445566778899AABBCCDDEEFF00112233445566778899";
    private static final String CAP = "3q2-796tvu_erb7v3q2-796tvu_erb7v3q2-796tvu8";
    private static final String ADDRESS = "https://push.khandaq.org/wake?r=" + ROUTE;
    private static final String PREVIEW = "AQABAgMEBQYHCAkKC0cuZhE-761wu62F31CwYSNfERS9";
    private static final String PID = "f7c7d2c8db7e2f187cad5b14889dfd07";
    private static final long NOW = 1763571600L;

    // ---- the address

    @Test
    public void aRouteAddressIsOurs()
    {
        assertEquals(ADDRESS, KhandaqPush.ROUTE_URL_PREFIX + ROUTE);
        assertTrue(KhandaqPush.isOwnRelayRouteUrl(ADDRESS));
        assertTrue(KhandaqPush.isOwnRelayRouteUrl(ADDRESS + "&cap=" + CAP));
        assertTrue(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?cap=" + CAP + "&r=" + ROUTE));
        assertEquals(ROUTE, KhandaqPush.routeOf(ADDRESS + "&cap=" + CAP));
    }

    @Test
    public void onlyAWellFormedRouteIsOne()
    {
        assertFalse("upper case is not a route id", KhandaqPush.isOwnRelayRouteUrl(ADDRESS.toUpperCase()));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?r=" + ROUTE.toUpperCase()));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?r=" + ROUTE.substring(1)));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?r=" + ROUTE + "0"));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?r=" + ROUTE.replace('a', 'g')));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake?r="));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/wake"));
        assertFalse("a route named twice", KhandaqPush.isOwnRelayRouteUrl(ADDRESS + "&r=" + ROUTE));
        assertFalse("a route and a token", KhandaqPush.isOwnRelayRouteUrl(ADDRESS + "&id=fcm-token-value-123"));
        assertFalse("another host", KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org.evil.example/wake?r=" + ROUTE));
        assertFalse("another path", KhandaqPush.isOwnRelayRouteUrl("https://push.khandaq.org/toxfcm/fcm.php?r=" + ROUTE));
        assertFalse("a fragment", KhandaqPush.isOwnRelayRouteUrl(ADDRESS + "#x"));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl(null));
        assertFalse(KhandaqPush.isRouteId(null));
    }

    // ---- the wake

    @Test
    public void aRouteIsWokenWithTheRouteInTheBody()
    {
        final KhandaqPush.WakeRequest r = KhandaqPush.buildWakeRequest(ADDRESS + "&cap=" + CAP, SENDER);
        assertNotNull(r);
        assertEquals(KhandaqPush.RELAY_BASE + "/wake", r.url);
        assertFalse("the route id leaves the URL as the token did", r.url.contains(ROUTE));
        assertTrue(r.jsonBody.startsWith("{\"r\":\"" + ROUTE + "\""));
        assertTrue(r.jsonBody.contains("\"sender\":\"" + SENDER + "\""));
        assertTrue("the contact's capability goes along", r.jsonBody.contains("\"cap\":\"" + CAP + "\""));
        assertFalse("a route wake names no token", r.jsonBody.contains("\"token\""));
    }

    @Test
    public void aRouteWakeCarriesAPreview()
    {
        final KhandaqPush.WakeRequest r = KhandaqPush.buildWakeRequest(ADDRESS, SENDER, PREVIEW, PID);
        assertTrue(r.jsonBody.contains("\"preview\":\"" + PREVIEW + "\""));
        assertTrue(r.jsonBody.contains("\"pid\":\"" + PID + "\""));
    }

    @Test
    public void aTokenAddressIsWokenAsBefore()
    {
        final String token = KhandaqPush.FCM_PUSH_URL_PREFIX + "fcm-registration-token-value&type=1";
        final KhandaqPush.WakeRequest r = KhandaqPush.buildWakeRequest(token, SENDER);
        assertTrue(r.jsonBody.startsWith("{\"token\":\"fcm-registration-token-value\""));
        assertFalse(r.jsonBody.contains("\"r\""));
        assertFalse(KhandaqPush.isOwnRelayRouteUrl(token));
    }

    @Test
    public void aMalformedRouteAddressIsNotReinterpreted()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md A5): no address of the contract, so no request at all.
        assertNull(KhandaqPush.buildWakeRequest("https://push.khandaq.org/wake?r=" + ROUTE.toUpperCase(), SENDER));
    }

    // ---- a call in a preview

    @Test
    public void aCallPreviewIsRead()
    {
        final PushPreviewPayload p = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + NOW + "}");
        assertNotNull("a call preview must be read, not dropped to the generic wake", p);
        assertEquals(PushPreviewPayload.KIND_CALL, p.kind);
        assertEquals("Isa", p.senderName);
        assertEquals(NOW, p.ts);
    }

    @Test
    public void aCallSaysNothingButWhoCalls()
    {
        final PushPreviewPayload p = parse("{\"v\":1,\"k\":\"call\",\"b\":\"secret words\",\"n\":\"Isa\",\"g\":\"Team\","
                                           + "\"gid\":\"" + repeat("0f", 32) + "\",\"ts\":" + NOW + "}");
        assertNotNull(p);
        assertNull(p.body);
        assertNull(p.groupId);
        assertNull(p.groupName);
        assertFalse(p.isGroupEvent());
        for (final int level : new int[]{NotifyLevel.NO_TEXT, NotifyLevel.NO_SENDER, NotifyLevel.NORMAL})
        {
            final PushPreviewText.Shown shown = PushPreviewText.selectAt(p, null, null, level, NOW, LABELS);
            assertFalse(shown.title.contains("Team") || shown.body.contains("secret"));
        }
    }

    @Test
    public void aCallShowsByTheLevel()
    {
        final PushPreviewPayload p = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + NOW + "}");
        final PushPreviewText.Shown noText = PushPreviewText.selectAt(p, null, null, NotifyLevel.NO_TEXT, NOW, LABELS);
        assertEquals("Isa", noText.title);
        assertEquals("Incoming call", noText.body);
        final PushPreviewText.Shown noSender = PushPreviewText.selectAt(p, null, null, NotifyLevel.NO_SENDER, NOW,
                                                                         LABELS);
        assertEquals("Khandaq", noSender.title);
        assertEquals("Incoming call", noSender.body);
        final PushPreviewText.Shown normal = PushPreviewText.selectAt(p, "Isa Ahmed", null, NotifyLevel.NORMAL, NOW,
                                                                       LABELS);
        assertEquals("the name this device has comes first", "Isa Ahmed", normal.title);
        assertEquals("Incoming call", normal.body);
        assertFalse(normal.messageText);
        // The switch before the levels: on is Normal, off is No text; both say who calls.
        assertEquals("Isa", PushPreviewText.select(p, null, false, NOW, LABELS).title);
        assertEquals("Incoming call", PushPreviewText.select(p, null, true, NOW, LABELS).body);
    }

    @Test
    public void anOldCallPreviewIsTheFallback()
    {
        final PushPreviewPayload p = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":1}");
        final PushPreviewText.Shown shown = PushPreviewText.selectAt(p, null, null, NotifyLevel.NORMAL, NOW, LABELS);
        assertEquals("Khandaq", shown.title);
        assertEquals("New message", shown.body);
    }

    @Test
    public void aCallWithoutItsOwnWordsSaysWhatAWakeSaid()
    {
        final PushPreviewPayload p = parse("{\"v\":1,\"k\":\"call\",\"ts\":" + NOW + "}");
        final PushPreviewText.Shown shown = PushPreviewText.selectAt(p, null, null, NotifyLevel.NORMAL, NOW,
                                                                      PushPreviewTextTest.EN);
        assertEquals("Khandaq", shown.title);
        assertEquals("New message", shown.body);
    }

    @Test
    public void aCallPreviewIsMadeAsItIsRead()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md W10): who calls and when, nothing else, in the order of the contract.
        final byte[] json = PushPreviewPayload.call("Isa", NOW).toJson();
        assertEquals("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + NOW + "}",
                     new String(json, java.nio.charset.StandardCharsets.UTF_8));
        final PushPreviewPayload p = PushPreviewPayload.parse(json);
        assertNotNull(p);
        assertEquals(PushPreviewPayload.KIND_CALL, p.kind);
        assertEquals("Isa", p.senderName);
        assertNull(p.body);
        assertNull(p.eventKey);
        // Without a name of ours (ownName gives none for a blank one): no "n", as for any preview.
        assertEquals("{\"v\":1,\"k\":\"call\",\"ts\":" + NOW + "}",
                     new String(PushPreviewPayload.call(null, NOW).toJson(), java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    public void aCallThatComesMoreThan90sLateIsAMissedCall()
    {
        // KHANDAQ (NOT-03, docs/PUSH_PREVIEWS.md, A call): it waited in the push service while the phone was away.
        final PushPreviewPayload ringing = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + (NOW - 90) + "}");
        assertEquals("Incoming call",
                     PushPreviewText.selectAt(ringing, null, null, NotifyLevel.NORMAL, NOW, LABELS).body);
        final PushPreviewPayload late = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + (NOW - 91) + "}");
        final PushPreviewText.Shown normal = PushPreviewText.selectAt(late, null, null, NotifyLevel.NORMAL, NOW,
                                                                       LABELS);
        assertEquals("Isa", normal.title);
        assertEquals("Missed call", normal.body);
        final PushPreviewText.Shown noSender = PushPreviewText.selectAt(late, null, null, NotifyLevel.NO_SENDER, NOW,
                                                                         LABELS);
        assertEquals("Khandaq", noSender.title);
        assertEquals("Missed call", noSender.body);
        assertEquals("Missed call", PushPreviewText.selectAt(late, null, null, NotifyLevel.NO_TEXT, NOW, LABELS).body);
        // A clock of the caller ahead of ours: ringing still.
        final PushPreviewPayload ahead = parse("{\"v\":1,\"k\":\"call\",\"n\":\"Isa\",\"ts\":" + (NOW + 60) + "}");
        assertEquals("Incoming call",
                     PushPreviewText.selectAt(ahead, null, null, NotifyLevel.NORMAL, NOW, LABELS).body);
    }

    @Test
    public void aCallsWakeAsksForItsHourWithOrWithoutAPreview()
    {
        // KHANDAQ (NOT-03, docs/WAKE.md section 4): without the friend's key (none here) the hour alone goes.
        final PushPreviewSender.Preview call = PushPreviewSender.forCallWake(repeat("AB", 32), repeat("0f", 16));
        assertNotNull(call);
        assertNull(call.sealed);
        assertNull(call.pid);
        assertEquals(3600, call.ttl);
        // A text's or a reaction's preview asks for nothing.
        assertEquals(0, new PushPreviewSender.Preview("x", "y").ttl);
    }

    @Test
    public void aCallsWakeShowsNothingWhileTheCallIsThere()
    {
        // KHANDAQ (NOT-03): theirs to us ringing, or ours to them, by Callstate; the case of the key does not matter.
        final String key = repeat("ab", 32).toUpperCase(java.util.Locale.ROOT);
        assertTrue(PushPreviewReceiver.callWith(key, 1, key.toLowerCase(java.util.Locale.ROOT)));
        assertTrue(PushPreviewReceiver.callWith(key, 2, key));
        assertFalse("no call at all", PushPreviewReceiver.callWith(key, 0, key));
        assertFalse("a call with somebody else", PushPreviewReceiver.callWith(key, 1, repeat("cd", 32)));
        assertFalse(PushPreviewReceiver.callWith(key, 1, "-1"));
        assertFalse(PushPreviewReceiver.callWith(null, 1, key));
        assertFalse(PushPreviewReceiver.callWith(key, 1, null));
    }

    @Test
    public void anUnknownKindIsStillDropped()
    {
        assertNull(parse("{\"v\":1,\"k\":\"ring\",\"n\":\"Isa\",\"ts\":" + NOW + "}"));
    }

    /** The English words, with "Incoming call" (res/values/strings_air_calls.xml, air_call_incoming). */
    private static final PushPreviewText.Labels LABELS = new PushPreviewText.Labels()
    {
        @Override
        public String appTitle()
        {
            return PushPreviewTextTest.EN.appTitle();
        }

        @Override
        public String newMessage()
        {
            return PushPreviewTextTest.EN.newMessage();
        }

        @Override
        public String newReaction()
        {
            return PushPreviewTextTest.EN.newReaction();
        }

        @Override
        public String incomingCall()
        {
            return "Incoming call";
        }

        @Override
        public String missedCall()
        {
            return "Missed call";
        }

        @Override
        public String voice()
        {
            return PushPreviewTextTest.EN.voice();
        }

        @Override
        public String video()
        {
            return PushPreviewTextTest.EN.video();
        }

        @Override
        public String photo()
        {
            return PushPreviewTextTest.EN.photo();
        }

        @Override
        public String file()
        {
            return PushPreviewTextTest.EN.file();
        }

        @Override
        public String fileNamed(final String name)
        {
            return PushPreviewTextTest.EN.fileNamed(name);
        }

        @Override
        public String reactionToText(final String emoji, final String text)
        {
            return PushPreviewTextTest.EN.reactionToText(emoji, text);
        }

        @Override
        public String reactionToVoice(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToVoice(emoji);
        }

        @Override
        public String reactionToVideo(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToVideo(emoji);
        }

        @Override
        public String reactionToPhoto(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToPhoto(emoji);
        }

        @Override
        public String reactionToFile(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToFile(emoji);
        }

        @Override
        public String reactionToMessage(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToMessage(emoji);
        }

        @Override
        public String location()
        {
            return PushPreviewTextTest.EN.location();
        }

        @Override
        public String reactionToLocation(final String emoji)
        {
            return PushPreviewTextTest.EN.reactionToLocation(emoji);
        }
    };

    private static PushPreviewPayload parse(final String json)
    {
        return PushPreviewPayload.parse(json.getBytes(StandardCharsets.UTF_8));
    }

    private static String repeat(final String s, final int n)
    {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++)
        {
            b.append(s);
        }
        return b.toString();
    }
}
