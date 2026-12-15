package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.khandaq.messenger.KhandaqPush;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 6): every vector of tools/wake/wake_vectors.json, read from the repository,
 * against what Android does. Each case where it differs would be named below and in WAKE.md, section 1, and the test is
 * green while the cases that differ are exactly those; none is left: the addresses agree since 15.12.2026 (WakeAddress,
 * A1 to A7), the answers and the schedules since 15.12.2026 too (WakePlan, which WakeService runs).
 *
 * <p>What is compared, family by family:
 * <ul>
 * <li>addresses: whether HelperFriend.read_wake_address_packet, through WakeAddress, takes the bytes of the packet,
 * whether PushUrlValidator.isAllowedPushUrl takes them as stored (new String(bytes, UTF_8)), and of what both take,
 * what KhandaqPush.buildWakeRequest puts in its body (route or token, the id, the capability). The rule of a refusal is
 * compared too.</li>
 * <li>requests: the body of KhandaqPush.buildWakeRequest byte for byte, and its signature of the id it read, our key
 * and the time (the private hmacSha256Hex, read by reflection, under the test secret).</li>
 * <li>answers: what a status of the relay means (WakePlan.meaningOf, W7).</li>
 * <li>schedules: the wakes of the plan Android runs (WakePlan) for the profile in time, driven as the reference's run()
 * drives its Plan: the events of a moment, then every wake due, each answered at once from the schedule's answers.
 * How the service gives the plan its facts and sends its wakes is WakeServiceTest's.</li>
 * </ul>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = Application.class)
public class WakeVectorsTest
{
    /**
     * The cases where Android differs from the contract, by family, as found on 14.12.2026: the case, then what Android
     * does (its address, its answer, its wakes in seconds after the start). A change of what Android does turns the
     * test red too, whether it comes to agree or differs in another way. Each run prints its own entries ("WAKE-ENTRY"
     * lines of the test's output), from which this list is made again when Android changes on purpose.
     */
    static final Map<String, List<String>> DIFFERS = new HashMap<>();

    static
    {
        DIFFERS.put("addresses", Arrays.asList());
        DIFFERS.put("requests", Arrays.asList());
        DIFFERS.put("answers", Arrays.asList());
        DIFFERS.put("schedules", Arrays.asList());
    }

    private static JsonObject vectors() throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/wake/wake_vectors.json").toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    // ------------------------------------------------------------------------------------------------- addresses

    /**
     * What Android keeps of an address: "refused &lt;rule&gt;", or "route id cap" / "token id cap" as its wake would
     * carry them. The packet's reader, the validator of what is stored and the request must agree; where they do not,
     * that is said.
     */
    static String androidAddress(final byte[] bytes)
    {
        final org.khandaq.messenger.WakeAddress.Read read = org.khandaq.messenger.WakeAddress.read(bytes);
        final String text = new String(bytes, StandardCharsets.UTF_8);
        final boolean stored = PushUrlValidator.isAllowedPushUrl(text);
        if (read.address == null)
        {
            return stored ? "refused " + read.refusal + " but the validator takes it" : "refused " + read.refusal;
        }
        if (!stored)
        {
            return "taken but the validator refuses it";
        }
        final KhandaqPush.WakeRequest wake = KhandaqPush.buildWakeRequest(text, "");
        if (wake == null)
        {
            return "taken but no request";
        }
        final JsonObject body = JsonParser.parseString(wake.jsonBody).getAsJsonObject();
        final String cap = body.has("cap") ? body.get("cap").getAsString() : "";
        if (body.has("r"))
        {
            return "route " + body.get("r").getAsString() + " " + cap;
        }
        return "token " + body.get("token").getAsString() + " " + cap;
    }

    static String contractAddress(final JsonObject item)
    {
        if (!item.has("address"))
        {
            return "refused " + item.get("refused").getAsString();
        }
        final JsonObject address = item.getAsJsonObject("address");
        return address.get("kind").getAsString() + " " + address.get("id").getAsString() + " "
               + address.get("cap").getAsString();
    }

    @Test
    public void every_address() throws Exception
    {
        final List<String> differ = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("addresses"))
        {
            final JsonObject item = element.getAsJsonObject();
            final byte[] bytes = item.has("hex") ? hex(item.get("hex").getAsString())
                                                 : item.get("text").getAsString().getBytes(StandardCharsets.UTF_8);
            final String android = androidAddress(bytes);
            final String contract = contractAddress(item);
            if (!android.equals(contract))
            {
                differ.add(item.get("says").getAsString() + ": " + android.replace("\n", "\\n").trim());
                System.out.println("WAKE addresses: " + item.get("says").getAsString() + ": contract " + contract
                                   + ", Android " + android);
            }
            checked++;
        }
        assertEquals("every address of the vectors", 51, checked);
        for (final String entry : differ)
        {
            System.out.println("WAKE-ENTRY addresses\t" + entry);
        }
        assertEquals(DIFFERS.get("addresses"), differ);
    }

    // ------------------------------------------------------------------------------------------------- requests

    @Test
    public void every_request() throws Exception
    {
        final JsonObject all = vectors();
        // W10: the hour of a call's wake is the contract's.
        assertEquals(all.get("callTtlS").getAsInt(), PushPreviewSender.CALL_TTL_SECONDS);
        final String secret = all.get("testSecret").getAsString();
        final Method hmac = KhandaqPush.class.getDeclaredMethod("hmacSha256Hex", String.class, String.class);
        hmac.setAccessible(true);
        final List<String> differ = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : all.getAsJsonArray("requests"))
        {
            final JsonObject item = element.getAsJsonObject();
            final String says = item.get("says").getAsString();
            final String sender = item.get("sender").getAsString();
            // A call's wake carries its preview and its hour (docs/WAKE.md section 4, W10).
            final KhandaqPush.WakeRequest wake = KhandaqPush.buildWakeRequest(
                    item.get("text").getAsString(), sender,
                    item.has("preview") ? item.get("preview").getAsString() : null,
                    item.has("pid") ? item.get("pid").getAsString() : null,
                    item.has("ttl") ? item.get("ttl").getAsInt() : 0);
            final List<String> what = new ArrayList<>();
            if (wake == null)
            {
                differ.add(says + ": no request");
                checked++;
                continue;
            }
            if (!item.get("url").getAsString().equals(wake.url))
            {
                what.add("url " + wake.url);
            }
            if (!item.get("body").getAsString().equals(wake.jsonBody))
            {
                what.add("body " + wake.jsonBody);
            }
            {
                final JsonObject body = JsonParser.parseString(wake.jsonBody).getAsJsonObject();
                final String id = body.has("r") ? body.get("r").getAsString() : body.get("token").getAsString();
                final String preimage = id + "\n" + sender + "\n" + item.get("ts").getAsLong();
                if (!item.get("preimage").getAsString().equals(preimage))
                {
                    what.add("pre-image " + preimage.replace("\n", "|"));
                }
                final String authorization = "Bearer " + hmac.invoke(null, secret, preimage);
                if (!item.get("authorization").getAsString().equals(authorization))
                {
                    what.add("signature");
                }
            }
            if (!what.isEmpty())
            {
                differ.add(says + ": " + what);
                System.out.println("WAKE requests: " + says + ": " + what);
            }
            checked++;
        }
        assertEquals("every request of the vectors", 6, checked);
        for (final String entry : differ)
        {
            System.out.println("WAKE-ENTRY requests\t" + entry);
        }
        assertEquals(DIFFERS.get("requests"), differ);
    }

    // ------------------------------------------------------------------------------------------------- answers

    /** What Android does with a status of the relay, in the words of W7 (WakePlan.meaningOf). */
    static String androidMeaning(final int status)
    {
        return org.khandaq.messenger.WakePlan.meaningOf(status).name;
    }

    @Test
    public void every_answer() throws Exception
    {
        final List<String> differ = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("answers"))
        {
            final JsonObject item = element.getAsJsonObject();
            final int status = item.get("status").getAsInt();
            final String android = androidMeaning(status);
            if (!android.equals(item.get("means").getAsString()))
            {
                differ.add(status + ": " + android);
                System.out.println("WAKE answers: " + status + ": contract " + item.get("means").getAsString()
                                   + ", Android " + android);
            }
            checked++;
        }
        assertEquals("every answer of the vectors", 16, checked);
        for (final String entry : differ)
        {
            System.out.println("WAKE-ENTRY answers\t" + entry);
        }
        assertEquals(DIFFERS.get("answers"), differ);
    }

    // ------------------------------------------------------------------------------------------------- schedules

    /**
     * The wakes of Android's plan (WakePlan, which WakeService runs) for a schedule, as "time contact meaning", driven
     * as the reference's run() drives its Plan: the start, then at each moment the events of that moment, then every
     * wake due, each answered at once from the schedule's answers; then the next moment an event or the plan names.
     */
    static List<String> plan(final JsonObject schedule)
    {
        final org.khandaq.messenger.WakePlan plan = new org.khandaq.messenger.WakePlan();
        final long startMs = schedule.get("startMs").getAsLong();
        final long endMs = schedule.get("endMs").getAsLong();
        final JsonObject start = schedule.getAsJsonObject("start");
        plan.setNodeOnline(start.get("node").getAsBoolean());
        for (final Map.Entry<String, JsonElement> entry : start.getAsJsonObject("contacts").entrySet())
        {
            final JsonObject state = entry.getValue().getAsJsonObject();
            final String key = entry.getKey();
            plan.setOnline(key, state.has("online") && state.get("online").getAsBoolean());
            plan.setWaitingSince(key, state.has("waiting") ? state.get("waiting").getAsLong() : 0L);
            plan.setCallSince(key, state.has("call") ? state.get("call").getAsLong() : 0L);
            if (!state.has("address") || state.get("address").getAsBoolean())
            {
                plan.setAddress(key, state.has("addressAt") ? state.get("addressAt").getAsLong() : startMs,
                                state.has("dead") && state.get("dead").getAsBoolean());
            }
        }
        final List<Integer> answers = new ArrayList<>();
        for (final JsonElement answer : schedule.getAsJsonArray("answers"))
        {
            answers.add(answer.getAsInt());
        }
        final List<JsonObject> events = new ArrayList<>();
        for (final JsonElement event : schedule.getAsJsonArray("events"))
        {
            events.add(event.getAsJsonObject());
        }
        events.sort((x, y) -> Long.compare(x.get("t").getAsLong(), y.get("t").getAsLong()));
        final List<String> wakes = new ArrayList<>();
        long now = startMs;
        int at = 0;
        while (true)
        {
            final List<String> rings = new ArrayList<>();
            while (at < events.size() && events.get(at).get("t").getAsLong() == now)
            {
                final JsonObject event = events.get(at);
                apply(plan, event);
                if (event.has("ring") && event.get("ring").getAsBoolean())
                {
                    rings.add(event.get("contact").getAsString());
                }
                at++;
            }
            for (String key = plan.nextDueAt(now); key != null; key = plan.nextDueAt(now))
            {
                final org.khandaq.messenger.WakePlan.Meaning meaning =
                        org.khandaq.messenger.WakePlan.meaningOf(answers.remove(0));
                plan.answer(key, meaning, now);
                wakes.add(now + " " + key + " " + meaning.name);
            }
            // W10: a call that started wakes once, outside the plan, after the plan's wakes of the moment, as
            // WakeService's wakeForCall does; one that cannot go then is dropped.
            for (final String key : rings)
            {
                if (plan.mayWakeOutsideThePlan(key, now))
                {
                    plan.beginWakeOutsideThePlan(key);
                    final org.khandaq.messenger.WakePlan.Meaning meaning =
                            org.khandaq.messenger.WakePlan.meaningOf(answers.remove(0));
                    plan.answer(key, meaning, now);
                    wakes.add(now + " " + key + " " + meaning.name);
                }
            }
            long next = plan.nextCheckAfter(now);
            if (at < events.size())
            {
                final long event = events.get(at).get("t").getAsLong();
                next = (next < 0) ? event : Math.min(next, event);
            }
            if (next < 0 || next > endMs)
            {
                break;
            }
            now = next;
        }
        return wakes;
    }

    /** One event of a schedule, as the reference's apply() reads it. */
    static void apply(final org.khandaq.messenger.WakePlan plan, final JsonObject event)
    {
        if (event.has("restart"))
        {
            plan.restart();
            return;
        }
        if (event.has("node"))
        {
            plan.setNodeOnline(event.get("node").getAsBoolean());
            return;
        }
        final String key = event.get("contact").getAsString();
        if (event.has("online"))
        {
            plan.setOnline(key, event.get("online").getAsBoolean());
        }
        if (event.has("waiting"))
        {
            plan.setWaitingSince(key, event.get("waiting").getAsLong());
        }
        if (event.has("call"))
        {
            plan.setCallSince(key, event.get("call").getAsLong());
        }
        if (event.has("address"))
        {
            if (event.get("address").getAsBoolean())
            {
                plan.addressCameAt(key, event.get("t").getAsLong());
            }
            else
            {
                plan.removeContact(key);
            }
        }
    }

    @Test
    public void every_schedule() throws Exception
    {
        final List<String> differ = new ArrayList<>();
        int checked = 0;
        for (final JsonElement element : vectors().getAsJsonArray("schedules"))
        {
            final JsonObject item = element.getAsJsonObject();
            final List<String> contract = new ArrayList<>();
            for (final JsonElement wake : item.getAsJsonArray("wakes"))
            {
                final JsonArray w = wake.getAsJsonArray();
                contract.add(w.get(0).getAsLong() + " " + w.get(1).getAsString() + " " + w.get(2).getAsString());
            }
            final List<String> android = plan(item);
            if (!android.equals(contract))
            {
                final String says = item.get("says").getAsString();
                final long t0 = item.get("startMs").getAsLong();
                differ.add(says + ": " + offsets(android, t0));
                System.out.println("WAKE schedules: " + says + ": contract " + offsets(contract, t0) + ", Android "
                                   + offsets(android, t0));
            }
            checked++;
        }
        assertEquals("every schedule of the vectors", 36, checked);
        for (final String entry : differ)
        {
            System.out.println("WAKE-ENTRY schedules\t" + entry);
        }
        assertEquals(DIFFERS.get("schedules"), differ);
    }

    /** The wakes with their times in seconds after the start, for the report. */
    static List<String> offsets(final List<String> wakes, final long t0)
    {
        final List<String> out = new ArrayList<>();
        for (final String wake : wakes)
        {
            final String[] parts = wake.split(" ");
            out.add((Long.parseLong(parts[0]) - t0) / 1000 + "s " + parts[1] + " " + parts[2]);
        }
        return out;
    }

    static byte[] hex(final String text)
    {
        final byte[] out = new byte[text.length() / 2];
        for (int index = 0; index < out.length; index++)
        {
            out[index] = (byte) Integer.parseInt(text.substring(2 * index, 2 * index + 2), 16);
        }
        return out;
    }
}
