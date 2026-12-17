package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 and section 6): the sections routeAbility, addressChoice, giving and
 * routeKeeping of tools/wake/wake_vectors.json against PushRoutes, each run as the reference runs it (run_giving,
 * run_keeping): at a moment the 10 s that end come first, then the events of that moment, then the calls due.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class PushRoutesVectorsTest
{
    private static final long DAY = 24L * 60 * 60 * 1000;
    private static final String ROUTE = "0123456789abcdef0123456789abcdef";

    private static JsonObject vectors() throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/wake/wake_vectors.json").toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    private static boolean flag(final JsonObject object, final String key, final boolean otherwise)
    {
        return object.has(key) ? object.get(key).getAsBoolean() : otherwise;
    }

    @Test
    public void the_constants_are_the_contracts() throws Exception
    {
        final JsonObject all = vectors();
        assertEquals(all.get("abilityWaitMs").getAsLong(), PushRoutes.ABILITY_WAIT_MS);
        assertEquals(all.get("routeRefreshDays").getAsLong() * DAY, PushRoutes.ROUTE_REFRESH_MS);
        final byte[] own = PushRoutes.abilityPacket();
        assertEquals(Boolean.TRUE, PushRoutes.readAbility(own, own.length));
        assertEquals("BE040101", String.format(Locale.ROOT, "%02X%02X%02X%02X", own[0], own[1], own[2], own[3]));
    }

    @Test
    public void route_ability() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("routeAbility"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final byte[] packet = hex(vector.get("packet").getAsString());
            final JsonElement says = vector.get("wakesRoute");
            final Boolean expected = says.isJsonNull() ? null : says.getAsBoolean();
            assertEquals(vector.get("packet").getAsString(), expected, PushRoutes.readAbility(packet, packet.length));
            cases++;
        }
        assertEquals(11, cases);
    }

    @Test
    public void address_choice() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("addressChoice"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final PushRoutes.Give got = PushRoutes.addressChoice("second".equals(vector.get("space").getAsString()),
                                                                 vector.get("off").getAsBoolean(),
                                                                 vector.get("wakesRoute").getAsBoolean(),
                                                                 vector.get("routeHeld").getAsBoolean(),
                                                                 vector.get("routeFailed").getAsBoolean());
            assertEquals(vector.toString(), vector.get("gives").getAsString(), got.name().toLowerCase(Locale.ROOT));
            cases++;
        }
        assertEquals(24, cases);
    }

    /** run_giving of the reference: what packet 181 each friend got, as [ms, friend, kind]. */
    private static List<String> runGiving(final JsonObject vector)
    {
        final JsonObject start = vector.getAsJsonObject("start");
        final TreeSet<String> wakes = new TreeSet<>();
        if (start.has("friends"))
        {
            for (final Map.Entry<String, JsonElement> friend : start.getAsJsonObject("friends").entrySet())
            {
                if (flag(friend.getValue().getAsJsonObject(), "wakesRoute", false))
                {
                    wakes.add(friend.getKey());
                }
            }
        }
        final List<String> sent = new ArrayList<>();
        final long[] now = {0};
        final PushRoutes.Giving giving = new PushRoutes.Giving(
                "second".equals(start.get("space").getAsString()), flag(start, "off", false),
                flag(start, "routeHeld", false), flag(start, "routeFailed", false), wakes,
                (friend, what) -> sent.add("[" + now[0] + ", \"" + friend + "\", \"" + what.name().toLowerCase(
                        Locale.ROOT) + "\"]"));
        final List<JsonObject> events = new ArrayList<>();
        for (final JsonElement event : vector.getAsJsonArray("events"))
        {
            events.add(event.getAsJsonObject());
        }
        events.sort((a, b) -> Long.compare(a.get("t").getAsLong(), b.get("t").getAsLong()));
        final long endMs = vector.get("endMs").getAsLong();
        int at = 0;
        while (true)
        {
            giving.endWaits(now[0]);
            while ((at < events.size()) && (events.get(at).get("t").getAsLong() == now[0]))
            {
                final JsonObject event = events.get(at++);
                if (event.has("friend"))
                {
                    final String friend = event.get("friend").getAsString();
                    if (event.has("online"))
                    {
                        if (event.get("online").getAsBoolean())
                        {
                            giving.online(friend, now[0]);
                        }
                        else
                        {
                            giving.offline(friend);
                        }
                    }
                    if (event.has("ability"))
                    {
                        final byte[] packet = hex(event.get("ability").getAsString());
                        final Boolean says = PushRoutes.readAbility(packet, packet.length);
                        if (says != null)
                        {
                            giving.ability(friend, says);
                        }
                    }
                    continue;
                }
                if (flag(event, "route", false))
                {
                    giving.route();
                }
                if (flag(event, "token", false))
                {
                    giving.token();
                }
                if (flag(event, "routeFailed", false))
                {
                    giving.routeFailed();
                }
                if (event.has("off"))
                {
                    giving.off(event.get("off").getAsBoolean());
                }
            }
            long next = giving.nextEnd();
            if (at < events.size())
            {
                final long t = events.get(at).get("t").getAsLong();
                next = (next < 0) ? t : Math.min(next, t);
            }
            if ((next < 0) || (next > endMs))
            {
                break;
            }
            now[0] = next;
        }
        return sent;
    }

    @Test
    public void giving() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("giving"))
        {
            final JsonObject vector = element.getAsJsonObject();
            assertEquals(vector.get("says").getAsString(), lines(vector.getAsJsonArray("sent")), runGiving(vector));
            cases++;
        }
        assertEquals(22, cases);
    }

    private static List<String> lines(final JsonArray rows)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement row : rows)
        {
            final JsonArray cells = row.getAsJsonArray();
            final List<String> parts = new ArrayList<>();
            for (final JsonElement cell : cells)
            {
                parts.add(cell.toString());
            }
            out.add("[" + String.join(", ", parts) + "]");
        }
        return out;
    }

    /** run_keeping of the reference: the calls made to the relay, as [ms, kind, status], then what they told. */
    private static List<String> runKeeping(final JsonObject vector)
    {
        final JsonObject start = vector.getAsJsonObject("start");
        final PushRoutes.Keeper keeper = new PushRoutes.Keeper("second".equals(start.get("space").getAsString()));
        keeper.token = flag(start, "token", true);
        keeper.off = flag(start, "off", false);
        keeper.mainOff = flag(start, "mainOff", false);
        if (start.has("routeAt"))
        {
            keeper.route = ROUTE;
            keeper.routeAt = start.get("routeAt").getAsLong();
        }
        keeper.capability = (keeper.route != null) || flag(start, "capability", false);
        final List<Integer> answers = new ArrayList<>();
        for (final JsonElement answer : vector.getAsJsonArray("answers"))
        {
            answers.add(answer.getAsInt());
        }
        final PushRoutes.Keeper.Relay relay = new PushRoutes.Keeper.Relay()
        {
            @Override
            public int newRoute(final String[] route)
            {
                final int status = answers.remove(0);
                route[0] = ((status >= 200) && (status <= 299)) ? ROUTE : null;
                return status;
            }

            @Override
            public int refresh(final String route)
            {
                assertEquals(ROUTE, route);
                return answers.remove(0);
            }

            @Override
            public int revoke()
            {
                return answers.remove(0);
            }
        };
        final List<JsonObject> events = new ArrayList<>();
        for (final JsonElement event : vector.getAsJsonArray("events"))
        {
            events.add(event.getAsJsonObject());
        }
        events.sort((a, b) -> Long.compare(a.get("t").getAsLong(), b.get("t").getAsLong()));
        final long endMs = vector.get("endMs").getAsLong();
        final List<String> out = new ArrayList<>();
        final List<String> told = new ArrayList<>();
        long now = vector.get("startMs").getAsLong();
        int at = 0;
        while (true)
        {
            while ((at < events.size()) && (events.get(at).get("t").getAsLong() == now))
            {
                final JsonObject event = events.get(at++);
                if (flag(event, "start", false))
                {
                    keeper.start(now);
                }
                if (event.has("token"))
                {
                    keeper.token(event.get("token").getAsBoolean());
                }
                if (event.has("off"))
                {
                    keeper.off(event.get("off").getAsBoolean());
                }
                if (event.has("mainOff"))
                {
                    keeper.mainOff(event.get("mainOff").getAsBoolean());
                }
            }
            for (final PushRoutes.Call call : keeper.check(now, relay))
            {
                out.add("[" + call.at + ", \"" + call.kind + "\", " + call.status + "]");
                if (PushRoutes.told(call) != null)
                {
                    told.add("told [" + call.at + ", \"" + PushRoutes.told(call) + "\"]");
                }
            }
            long next = (keeper.retryAt > now) ? keeper.retryAt : -1;
            if (at < events.size())
            {
                final long t = events.get(at).get("t").getAsLong();
                next = (next < 0) ? t : Math.min(next, t);
            }
            if ((next < 0) || (next > endMs))
            {
                break;
            }
            now = next;
        }
        out.addAll(told);
        return out;
    }

    /** P9: place_wake of the reference, its levels by name, null for no second space and no space that opened. */
    @Test
    public void placing() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("placing"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final Integer second = vector.get("second").isJsonNull() ? null : level(vector.get("second").getAsString());
            final String opens = vector.get("opensUnder").isJsonNull() ? null : vector.get("opensUnder").getAsString();
            final WakePlacing.Shows shows = WakePlacing.place(level(vector.get("main").getAsString()), second, opens);
            assertEquals(vector.toString(), vector.get("shows").getAsString(),
                         shows.name().toLowerCase(Locale.ROOT).replace('_', '-'));
            cases++;
        }
        assertEquals(60, cases);
    }

    private static int level(final String name)
    {
        switch (name)
        {
            case "off":
                return NotifyLevel.OFF;
            case "no_text":
                return NotifyLevel.NO_TEXT;
            case "no_sender":
                return NotifyLevel.NO_SENDER;
            case "normal":
                return NotifyLevel.NORMAL;
            default:
                throw new AssertionError("no level " + name);
        }
    }

    @Test
    public void route_keeping() throws Exception
    {
        int cases = 0;
        for (final JsonElement element : vectors().getAsJsonArray("routeKeeping"))
        {
            final JsonObject vector = element.getAsJsonObject();
            final List<String> expected = lines(vector.getAsJsonArray("requests"));
            for (final String told : lines(vector.getAsJsonArray("told")))
            {
                expected.add("told " + told);
            }
            assertEquals(vector.get("says").getAsString(), expected, runKeeping(vector));
            cases++;
        }
        assertEquals(26, cases);
    }
}
