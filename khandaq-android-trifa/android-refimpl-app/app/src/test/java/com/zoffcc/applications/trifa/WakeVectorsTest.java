package com.zoffcc.applications.trifa;

import android.app.Application;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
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
import java.util.TreeMap;

import static org.junit.Assert.assertEquals;

/**
 * KHANDAQ (NOT-03, docs/WAKE.md section 6): every vector of tools/wake/wake_vectors.json, read from the repository,
 * against what Android does today. Android is not brought to the contract here (the lead's word, 14.12.2026): each case
 * where it differs is named below and in WAKE.md, section 1, "Next" for Android, and the test is green while the cases
 * that differ are exactly those. A case that comes to agree, or one that starts to differ, turns it red.
 *
 * <p>What is compared, family by family:
 * <ul>
 * <li>addresses: whether PushUrlValidator.isAllowedPushUrl takes the bytes of the packet as Android reads them (new
 * String(bytes, UTF_8), MainActivity's lossless packet callback), and of what it takes, what KhandaqPush.buildWakeRequest
 * puts in its body (route or token, the id, the capability). Android names no rule of refusal: a refusal is compared as
 * refused.</li>
 * <li>requests: the body of KhandaqPush.buildWakeRequest byte for byte, and its signature of the id it read, our key
 * and the time (the private hmacSha256Hex, read by reflection, under the test secret).</li>
 * <li>answers: what Android does with each status (PushBackoffPolicy: wakeAttemptUsed, the backoff of 429, the -1 of a
 * call that got no answer).</li>
 * <li>schedules: the wakes Android's rules give for the profile in time, by the adapter below over its pure parts
 * (PushBackoffPolicy.slotToSend over its WAKE_SLOTS_MS, its 429 backoff per address) and the two loops of
 * TrifaToxService as their code has them, read on 14.12.2026: a text that could not go (the contact offline) wakes
 * once as it is written, or once our node is online (send_or_resend_pending_messages, sent_push below 1); a text that
 * went with its msgV3 id and has no receipt is woken at its slots from its sending, one wake a pass of 5 s for all of a
 * contact's due texts (resend_push_for_v3_messages), whether the contact is online or not, while our node is online;
 * Wait and call wakes once as it starts; the slots used live in the database (they outlive a restart). The loops
 * themselves are not run here.</li>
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
        DIFFERS.put("addresses", Arrays.asList(
                "one byte over the packet: route 0123456789abcdef0123456789abcdef",
                "the legacy relay of others: other relay https://tox.zoff.xyz/toxfcm/fcm.php?id=fT3x9aQ_Rk-2:APA91bH.example-token_0123456789",
                "a letter outside ASCII: route 0123456789abcdef0123456789abcdef",
                "a pair without =: route 0123456789abcdef0123456789abcdef",
                "an empty name: route 0123456789abcdef0123456789abcdef",
                "an empty pair: route 0123456789abcdef0123456789abcdef Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0",
                "cap twice: route 0123456789abcdef0123456789abcdef Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0",
                "a token address with r: token fT3x9aQ_Rk-2:APA91bH.example-token_0123456789",
                "a plus in a token: token abc defghijkl",
                "a broken escape: other relay https://push.khandaq.org/toxfcm/fcm.php?id=fT3x9aQ_Rk-2:APA91bH.example-token_0123456789%4",
                "an escape that is not hex: other relay https://push.khandaq.org/toxfcm/fcm.php?id=fT3x9aQ_Rk-2:APA91bH.example-token_0123456789%zz",
                "an escape of a line feed: token fT3x9aQ_Rk-2:APA91bH.example-token_0123456789\\n",
                "an empty capability: route 0123456789abcdef0123456789abcdef",
                "a capability of 15: route 0123456789abcdef0123456789abcdef Qk3vN0b1Xc8sY2p",
                "a capability of 257: route 0123456789abcdef0123456789abcdef AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                "a capability with base64 padding: route 0123456789abcdef0123456789abcdef Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0=",
                "a capability with a plus: route 0123456789abcdef0123456789abcdef Qk3vN0b1Xc8sY2pL7tR5 E9uI4oA6zD1fG3hJ5kM7n0"));
        DIFFERS.put("requests", Arrays.asList());
        DIFFERS.put("answers", Arrays.asList(
                "400: used",
                "401: used",
                "403: used",
                "404: used",
                "410: used"));
        DIFFERS.put("schedules", Arrays.asList(
                "A message waits: a wake now, then the slots to 6 h, then nothing: [0s A through]",
                "They come online at 3 min: the schedule ends: [0s A through]",
                "Delivered or cancelled at 3 min: nothing waits, nothing more: [0s A through]",
                "A new message 10 s after a wake: inside 45 s, skipped; its 45 s slot goes: [0s A through, 10s A through]",
                "A new message 20 min later starts the slots again: [0s A through, 1200s A through]",
                "Our node offline: nothing; back at 3 min: the last slot reached, not the ones missed: [180s A through]",
                "Back after 20 min and refused (500): the 12 min slot, then the 30 min slot, never the ones missed: [1200s A used]",
                "An address that came at 1 min takes the wake then: [60s A through]",
                "An address older than 180 days wakes nobody: [15552000s A through]",
                "404: the address is dead, nothing more: [0s A used]",
                "410 and 400 too: [0s A used, 0s B used]",
                "A dead address lives again with a new packet 181: [0s A used]",
                "429: this address waits 1 min, then 2, then 4; the slot is kept: [0s A address_backoff]",
                "429 of one contact does not hold another: [0s A address_backoff, 0s B through]",
                "401: our signature, not the address: the whole profile waits, the address stays: [0s A used, 0s B through]",
                "403 as 401, doubling: [0s A used]",
                "500: the slot is used: [0s A used]",
                "No answer: again in 60 s, the slot kept: [0s A none, 0s A none]",
                "Wait and call wakes as a message does; its end ends it: [0s A through]",
                "Wait and call while a message already waits: a new thing, a wake now: [0s A through, 600s A through]",
                "Online contacts are not woken: [15s A through, 45s A through, 120s A through, 300s A through, 720s A through, 1800s A through, 3600s A through]",
                "They go offline with a message of 5 min without its receipt: its 5 min slot now: [300s A through, 720s A through]",
                "A restart with a message of 20 min: the 12 min slot at once, then 30 min: [1205s A through]",
                "The contact removed: nothing more: [0s A through]",
                "Two contacts keep their own slots: [0s A through, 60s B through]"));
    }

    private static JsonObject vectors() throws Exception
    {
        return JsonParser.parseString(new String(Files.readAllBytes(
                new File("../../../tools/wake/wake_vectors.json").toPath()), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Before
    public void setUp()
    {
        PushBackoffPolicy.resetAllForTest();
    }

    @After
    public void tearDown()
    {
        PushBackoffPolicy.resetAllForTest();
    }

    // ------------------------------------------------------------------------------------------------- addresses

    /** What Android keeps of an address: "refused", or "route id cap" / "token id cap" as its wake would carry them. */
    static String androidAddress(final byte[] bytes)
    {
        final String text = new String(bytes, StandardCharsets.UTF_8);
        if (!PushUrlValidator.isAllowedPushUrl(text))
        {
            return "refused";
        }
        final KhandaqPush.WakeRequest wake = KhandaqPush.buildWakeRequest(text, "");
        if (!wake.isJson())
        {
            return "other relay " + wake.url;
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
            return "refused";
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
            final KhandaqPush.WakeRequest wake = KhandaqPush.buildWakeRequest(item.get("text").getAsString(), sender);
            final List<String> what = new ArrayList<>();
            if (!item.get("url").getAsString().equals(wake.url))
            {
                what.add("url " + wake.url);
            }
            if (!item.get("body").getAsString().equals(wake.jsonBody))
            {
                what.add("body " + wake.jsonBody);
            }
            if (wake.isJson())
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
        assertEquals("every request of the vectors", 4, checked);
        for (final String entry : differ)
        {
            System.out.println("WAKE-ENTRY requests\t" + entry);
        }
        assertEquals(DIFFERS.get("requests"), differ);
    }

    // ------------------------------------------------------------------------------------------------- answers

    /** What Android does with a status of the relay, in the words of W7. */
    static String androidMeaning(final int status)
    {
        if (status < 0)
        {
            // send_wake_request returns -1: nothing used, the next pass tries again.
            return "none";
        }
        if (status >= 200 && status < 300)
        {
            return "through";
        }
        if (status == 429)
        {
            return "address_backoff";
        }
        return PushBackoffPolicy.wakeAttemptUsed(status) ? "used" : "none";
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

    /** One text of ours to a contact, as Android keeps it. */
    static final class Text
    {
        final long sent;
        /** It went with its msgV3 id (the contact was online): the slots of resend_push_for_v3_messages. */
        final boolean withId;
        int sentPush;
        boolean done;

        Text(final long sent, final boolean withId)
        {
            this.sent = sent;
            this.withId = withId;
        }
    }

    static final class Person
    {
        boolean online;
        boolean address = true;
        final List<Text> texts = new ArrayList<>();
    }

    /** Android's rules for a profile in time (see the class comment); the wakes as "time contact meaning". */
    static List<String> android(final JsonObject schedule)
    {
        PushBackoffPolicy.resetAllForTest();
        final long startMs = schedule.get("startMs").getAsLong();
        final long endMs = schedule.get("endMs").getAsLong();
        final JsonObject start = schedule.getAsJsonObject("start");
        final Map<String, Person> people = new TreeMap<>();
        final boolean[] node = {start.get("node").getAsBoolean()};
        for (final Map.Entry<String, JsonElement> entry : start.getAsJsonObject("contacts").entrySet())
        {
            final JsonObject state = entry.getValue().getAsJsonObject();
            final Person person = new Person();
            person.online = state.has("online") && state.get("online").getAsBoolean();
            person.address = !state.has("address") || state.get("address").getAsBoolean();
            if (state.has("waiting") && state.get("waiting").getAsLong() > 0)
            {
                // Waiting since before the start: it went without its receipt or not, the vectors do not say; a text
                // that waits at the start is one that could not go.
                person.texts.add(new Text(state.get("waiting").getAsLong(), false));
            }
            people.put(entry.getKey(), person);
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
        events.sort((a, b) -> Long.compare(a.get("t").getAsLong(), b.get("t").getAsLong()));
        final List<String> wakes = new ArrayList<>();
        int at = 0;
        // The loops run every 5 s; the events come at their times, between passes.
        for (long now = startMs; now <= endMs; now += 5_000L)
        {
            while (at < events.size() && events.get(at).get("t").getAsLong() <= now)
            {
                final JsonObject event = events.get(at++);
                final long t = event.get("t").getAsLong();
                if (event.has("restart"))
                {
                    // The slots used are in the database; the backoffs of 429 are in memory.
                    PushBackoffPolicy.resetAllForTest();
                    node[0] = false;
                    continue;
                }
                if (event.has("node"))
                {
                    node[0] = event.get("node").getAsBoolean();
                    continue;
                }
                final String key = event.get("contact").getAsString();
                final Person person = people.computeIfAbsent(key, k -> new Person());
                if (event.has("online"))
                {
                    person.online = event.get("online").getAsBoolean();
                    if (person.online)
                    {
                        // What could not go goes now, with its id; its receipt comes back.
                        for (final Text text : person.texts)
                        {
                            if (!text.withId)
                            {
                                text.done = true;
                            }
                        }
                    }
                }
                if (event.has("waiting"))
                {
                    final long waiting = event.get("waiting").getAsLong();
                    if (waiting == 0)
                    {
                        for (final Text text : person.texts)
                        {
                            text.done = true;
                        }
                    }
                    else
                    {
                        final Text text = new Text(waiting, person.online);
                        person.texts.add(text);
                        if (!text.withId && node[0] && person.address)
                        {
                            // HelperGeneric.tox_friend_send_message_wrapper: one wake as it is written.
                            wake(wakes, answers, t, key, text);
                        }
                    }
                }
                if (event.has("call") && event.get("call").getAsLong() > 0 && person.address && !person.online)
                {
                    // Wait and call: once as it starts.
                    wakeOnce(wakes, answers, t, key);
                }
                if (event.has("address"))
                {
                    if (event.get("address").getAsBoolean())
                    {
                        person.address = true;
                    }
                    else
                    {
                        people.remove(key);
                    }
                }
            }
            if (!node[0])
            {
                continue;
            }
            for (final Map.Entry<String, Person> entry : people.entrySet())
            {
                final String key = entry.getKey();
                final Person person = entry.getValue();
                if (!person.address)
                {
                    continue;
                }
                // send_or_resend_pending_messages: a text that could not go and never woke anyone.
                boolean wokeUnsent = false;
                for (final Text text : person.texts)
                {
                    if (!text.done && !text.withId && !person.online && text.sentPush < 1 && !wokeUnsent)
                    {
                        wokeUnsent = true;
                        wake(wakes, answers, now, key, text);
                        text.sentPush = 1;
                    }
                }
                // resend_push_for_v3_messages: the texts with an id and no receipt, one wake for the due ones.
                final List<Text> due = new ArrayList<>();
                final List<Integer> slots = new ArrayList<>();
                for (final Text text : person.texts)
                {
                    if (text.done || !text.withId || text.sentPush >= PushBackoffPolicy.WAKE_SLOTS_MS.length
                        || text.sent >= now - PushBackoffPolicy.WAKE_SLOTS_MS[0])
                    {
                        continue;
                    }
                    final int slot = PushBackoffPolicy.slotToSend(text.sent, now, text.sentPush);
                    if (slot >= 0)
                    {
                        due.add(text);
                        slots.add(slot);
                    }
                }
                if (!due.isEmpty())
                {
                    final String meaning = send(wakes, answers, now, key);
                    if (meaning != null && !meaning.equals("none") && !meaning.equals("address_backoff"))
                    {
                        for (int index = 0; index < due.size(); index++)
                        {
                            due.get(index).sentPush = slots.get(index) + 1;
                        }
                    }
                }
            }
        }
        return wakes;
    }

    /** The URL of a contact's address, for the backoff of 429 per address. */
    static String url(final String key)
    {
        return KhandaqPush.ROUTE_URL_PREFIX + "0123456789abcdef0123456789abcd" + Integer.toHexString(key.hashCode() & 0xff);
    }

    /** A wake for one text as it is written: its slot counted used when the answer uses it. */
    static void wake(final List<String> wakes, final List<Integer> answers, final long now, final String key,
                     final Text text)
    {
        final String meaning = send(wakes, answers, now, key);
        if (meaning != null && !meaning.equals("none") && !meaning.equals("address_backoff"))
        {
            text.sentPush += 1;
        }
    }

    static void wakeOnce(final List<String> wakes, final List<Integer> answers, final long now, final String key)
    {
        send(wakes, answers, now, key);
    }

    /** send_wake_request: inside a 429 backoff nothing goes (-1); the answer otherwise, as PushBackoffPolicy reads it. */
    static String send(final List<String> wakes, final List<Integer> answers, final long now, final String key)
    {
        if (PushBackoffPolicy.shouldSkip(url(key), now))
        {
            return null;
        }
        final int status = answers.isEmpty() ? 200 : answers.remove(0);
        if (status == 429)
        {
            PushBackoffPolicy.recordTooManyRequests(url(key), now);
        }
        else if (status >= 200 && status < 300)
        {
            PushBackoffPolicy.recordSuccess(url(key));
        }
        final String meaning = androidMeaning(status);
        wakes.add(now + " " + key + " " + meaning);
        return meaning;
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
            final List<String> android = android(item);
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
        assertEquals("every schedule of the vectors", 27, checked);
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
