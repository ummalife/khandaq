package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 15): the update rules of docs/UPDATES.md against tools/updates/update_vectors.json, read from the
 * repository and never from a copy, the cases the desktop and iOS run too: the builds and versions compared, what is
 * kept of a verified manifest, the rollout buckets, the notes chosen, and what the app does now.
 */
public class UpdateVectorsTest
{
    private static final String VECTORS = "../../../tools/updates/update_vectors.json";
    private static JsonObject all;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        all = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
    }

    private static JsonElement orNull(final String text)
    {
        return text == null ? JsonNull.INSTANCE : new JsonPrimitive(text);
    }

    private static JsonArray sortedKeys(final Map<String, String> map)
    {
        final List<String> keys = new ArrayList<>(map.keySet());
        Collections.sort(keys);
        final JsonArray out = new JsonArray();
        for (final String key : keys)
        {
            out.add(key);
        }
        return out;
    }

    private static JsonElement osValue(final String platform, final long[] axis)
    {
        if (axis == null)
        {
            return JsonNull.INSTANCE;
        }
        if ("android".equals(platform))
        {
            return new JsonPrimitive(axis[0]);
        }
        return new JsonPrimitive(axis[0] + "." + axis[1] + "." + axis[2]);
    }

    /** An entry as update_reference.summary spells it. */
    private static JsonObject summary(final String platform, final UpdatePolicy.Entry entry)
    {
        final JsonObject out = new JsonObject();
        out.addProperty("axis", UpdatePolicy.axisText(platform, entry.axis));
        out.addProperty("version", entry.version);
        out.addProperty("released", entry.released);
        out.addProperty("kind", entry.kind);
        out.addProperty("rollout", entry.rollout);
        out.addProperty("remindHours", entry.remindHours);
        out.add("minOs", osValue(platform, entry.minOs));
        out.add("notes", sortedKeys(entry.notes));
        out.add("notesUrl", orNull(entry.notesUrl));
        out.add("file", orNull(entry.file));
        out.add("size", entry.file == null ? JsonNull.INSTANCE : new JsonPrimitive(entry.size));
        out.add("sha256", orNull(entry.sha256));
        if (entry.minimum == null)
        {
            out.add("minimum", JsonNull.INSTANCE);
        }
        else
        {
            final JsonObject minimum = new JsonObject();
            minimum.addProperty("axis", UpdatePolicy.axisText(platform, entry.minimum.axis));
            minimum.addProperty("reason", entry.minimum.reason);
            minimum.add("detail", sortedKeys(entry.minimum.detail));
            out.add("minimum", minimum);
        }
        return out;
    }

    /** A JSON number or text as the client has it: as text. */
    private static String textOf(final JsonElement value)
    {
        if (value == null || value.isJsonNull())
        {
            return null;
        }
        if (value.getAsJsonPrimitive().isNumber())
        {
            return Long.toString(value.getAsLong());
        }
        return value.getAsString();
    }

    private static byte[] seedNamed(final String name)
    {
        final String hex = all.getAsJsonObject("seeds").get(name).getAsString();
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++)
        {
            out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        }
        return out;
    }

    /** Numbers compared as numbers: Gson keeps 26 and 26.0 apart. */
    private static boolean same(final JsonElement a, final JsonElement b)
    {
        if (a.isJsonPrimitive() && b.isJsonPrimitive() && a.getAsJsonPrimitive().isNumber()
            && b.getAsJsonPrimitive().isNumber())
        {
            return a.getAsBigDecimal().compareTo(b.getAsBigDecimal()) == 0;
        }
        if (a.isJsonObject() && b.isJsonObject())
        {
            final JsonObject left = a.getAsJsonObject();
            final JsonObject right = b.getAsJsonObject();
            if (!left.keySet().equals(right.keySet()))
            {
                return false;
            }
            for (final String key : left.keySet())
            {
                if (!same(left.get(key), right.get(key)))
                {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b);
    }

    @Test
    public void theVectorsAreThoseOfThisContract()
    {
        assertEquals(UpdatePolicy.SCHEMA, all.get("schema").getAsString());
        assertEquals(2, all.get("version").getAsInt());
        final JsonObject limits = all.getAsJsonObject("limits");
        assertEquals(UpdatePolicy.MANIFEST_LIMIT, limits.get("manifestBytes").getAsInt());
        assertEquals(UpdatePolicy.SIGNATURE_LIMIT, limits.get("signatureBytes").getAsInt());
        assertEquals(UpdatePolicy.NOTES_LIMIT, limits.get("notesUtf16").getAsInt());
        assertEquals(UpdatePolicy.DETAIL_LIMIT, limits.get("detailUtf16").getAsInt());
        assertEquals(UpdatePolicy.FRESH_SECONDS, limits.get("freshSeconds").getAsLong());
        assertEquals(UpdatePolicy.SKEW_SECONDS, limits.get("skewSeconds").getAsLong());
        final JsonObject remind = limits.getAsJsonObject("remindHours");
        for (final String kind : Arrays.asList("regular", "important"))
        {
            assertEquals(remind.getAsJsonArray(kind).get(0).getAsLong() * 3600,
                         UpdatePolicy.remindSeconds(kind, 1));
            assertEquals(remind.getAsJsonArray(kind).get(1).getAsLong() * 3600,
                         UpdatePolicy.remindSeconds(kind, UpdatePolicy.REMIND_LIMIT));
        }
    }

    @Test
    public void comparesVersionsPartByPartAndBuildsAsNumbers()
    {
        final JsonArray versions = all.getAsJsonArray("versions");
        assertTrue(versions.size() >= 5);
        for (final JsonElement value : versions)
        {
            final JsonObject one = value.getAsJsonObject();
            final long[] a = UpdatePolicy.parseVersion(one.get("a").getAsString());
            final long[] b = UpdatePolicy.parseVersion(one.get("b").getAsString());
            assertNotNull(a);
            assertNotNull(b);
            assertEquals(one.toString(), one.get("compare").getAsInt(), UpdatePolicy.compare(a, b));
        }
        for (final JsonElement value : all.getAsJsonArray("buildPairs"))
        {
            final JsonObject one = value.getAsJsonObject();
            final long[] a = UpdatePolicy.parseBuild(textOf(one.get("a")));
            final long[] b = UpdatePolicy.parseBuild(textOf(one.get("b")));
            assertNotNull(a);
            assertNotNull(b);
            assertEquals(one.toString(), one.get("compare").getAsInt(), UpdatePolicy.compare(a, b));
        }
    }

    @Test
    public void refusesWhatIsNotAVersion()
    {
        final JsonArray cases = all.getAsJsonArray("badVersions");
        assertTrue(cases.size() >= 10);
        for (final JsonElement value : cases)
        {
            assertNull(value.getAsString(), UpdatePolicy.parseVersion(value.getAsString()));
        }
    }

    @Test
    public void readsBuilds()
    {
        for (final JsonElement value : all.getAsJsonArray("builds"))
        {
            final JsonObject one = value.getAsJsonObject();
            final String text = one.get("text").getAsString();
            final long[] build = UpdatePolicy.parseBuild(text);
            assertEquals(text, one.get("value").isJsonNull(), build == null);
            if (build != null)
            {
                assertEquals(one.get("value").getAsLong(), build[0]);
                assertEquals(text, UpdatePolicy.axisText("android", build));
            }
        }
    }

    @Test
    public void readsSystems()
    {
        for (final JsonElement value : all.getAsJsonArray("systems"))
        {
            final JsonObject one = value.getAsJsonObject();
            final String platform = one.get("platform").getAsString();
            final long[] os = UpdatePolicy.parseOs(platform, one.get("text").getAsString());
            assertTrue(one.toString(), same(one.get("parsed"), osValue(platform, os)));
        }
    }

    @Test
    public void takesOnlyANewerOrTheSameSerial()
    {
        for (final JsonElement value : all.getAsJsonArray("serials"))
        {
            final JsonObject one = value.getAsJsonObject();
            final long highest = one.get("highest").isJsonNull() ? 0 : one.get("highest").getAsLong();
            assertEquals(one.toString(), one.get("ok").getAsBoolean(),
                         UpdatePolicy.serialOk(one.get("serial").getAsLong(), highest));
        }
    }

    @Test
    public void keepsWhatTheReferenceKeeps()
    {
        final JsonArray cases = all.getAsJsonArray("manifests");
        assertTrue(cases.size() >= 100);
        for (final JsonElement value : cases)
        {
            final JsonObject one = value.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final JsonElement expect = one.get("expect");
            final UpdatePolicy.Manifest manifest =
                    UpdatePolicy.read(one.get("text").getAsString().getBytes(StandardCharsets.UTF_8));
            assertEquals(name, expect.isJsonNull(), manifest == null);
            if (manifest == null)
            {
                continue;
            }
            final JsonObject want = expect.getAsJsonObject();
            assertEquals(name, want.get("serial").getAsLong(), manifest.serial);
            assertEquals(name, want.get("enabled").getAsBoolean(), manifest.enabled);
            final JsonObject platforms = new JsonObject();
            final List<String> kept = new ArrayList<>();
            for (final Map.Entry<String, UpdatePolicy.Platform> group : manifest.platforms.entrySet())
            {
                platforms.addProperty(group.getKey(), group.getValue().enabled);
                for (final String channel : group.getValue().channels.keySet())
                {
                    kept.add(group.getKey() + "/" + channel);
                }
            }
            assertEquals(name, want.getAsJsonObject("platforms"), platforms);
            Collections.sort(kept);
            // kept names every entry kept; a case of a whole manifest has none, and its channels are all of them
            // (docs/UPDATES.md section 14).
            final List<String> wantKept = new ArrayList<>();
            if (want.has("kept"))
            {
                for (final JsonElement channel : want.getAsJsonArray("kept"))
                {
                    wantKept.add(channel.getAsString());
                }
            }
            else
            {
                wantKept.addAll(want.getAsJsonObject("channels").keySet());
            }
            Collections.sort(wantKept);
            assertEquals(name, wantKept, kept);
            final List<String> dropped = new ArrayList<>();
            for (final String why : manifest.dropped)
            {
                dropped.add(why.split(":", 2)[0]);
            }
            Collections.sort(dropped);
            final List<String> wantDropped = new ArrayList<>();
            for (final JsonElement why : want.getAsJsonArray("dropped"))
            {
                wantDropped.add(why.getAsString());
            }
            assertEquals(name, wantDropped, dropped);
            for (final Map.Entry<String, JsonElement> channel : want.getAsJsonObject("channels").entrySet())
            {
                final String[] key = channel.getKey().split("/", 2);
                final UpdatePolicy.Entry entry = manifest.platforms.get(key[0]).channels.get(key[1]);
                assertNotNull(name + ": " + channel.getKey(), entry);
                final JsonObject got = summary(key[0], entry);
                assertTrue(name + ": " + channel.getKey() + " " + got, same(channel.getValue(), got));
            }
        }
    }

    @Test
    public void putsAnInstallInTheBucketOfTheReference()
    {
        final JsonArray cases = all.getAsJsonArray("buckets");
        assertTrue(cases.size() >= 10);
        for (final JsonElement value : cases)
        {
            final JsonObject one = value.getAsJsonObject();
            assertEquals(one.toString(), one.get("bucket").getAsInt(),
                         UpdatePolicy.bucket(seedNamed(one.get("seed").getAsString()),
                                             one.get("platform").getAsString(), one.get("channel").getAsString(),
                                             one.get("axis").getAsString()));
        }
        // A seed that is not 32 bytes puts nobody in a bucket.
        assertEquals(-1, UpdatePolicy.bucket(new byte[31], "android", "play", "10840"));
    }

    @Test
    public void picksTheNotesOfTheInterface()
    {
        final JsonArray cases = all.getAsJsonArray("notes");
        assertTrue(cases.size() >= 10);
        for (final JsonElement value : cases)
        {
            final JsonObject one = value.getAsJsonObject();
            final Map<String, String> notes = new java.util.LinkedHashMap<>();
            for (final Map.Entry<String, JsonElement> note : one.getAsJsonObject("notes").entrySet())
            {
                notes.put(note.getKey(), note.getValue().getAsString());
            }
            final String language = one.get("language").isJsonNull() ? null : one.get("language").getAsString();
            final String picked = UpdatePolicy.pickNotes(notes, language);
            assertEquals(one.toString(), one.get("expect"), orNull(picked));
            assertEquals(one.toString(), one.get("text"), orNull(picked == null ? null : notes.get(picked)));
        }
    }

    private static UpdatePolicy.Store storeNamed(final String name)
    {
        if ("available".equals(name))
        {
            return UpdatePolicy.Store.AVAILABLE;
        }
        return "not-available".equals(name) ? UpdatePolicy.Store.NOT_AVAILABLE : UpdatePolicy.Store.UNKNOWN;
    }

    @Test
    public void decidesAsTheReference()
    {
        final JsonArray cases = all.getAsJsonArray("decide");
        assertTrue(cases.size() >= 60);
        final Set<String> whys = new HashSet<>();
        for (final JsonElement value : cases)
        {
            final JsonObject one = value.getAsJsonObject();
            final String name = one.get("name").getAsString();
            final UpdatePolicy.Situation situation = new UpdatePolicy.Situation();
            final JsonElement text = one.get("manifest");
            situation.manifest = text.isJsonNull() ? null
                                                   : UpdatePolicy.read(text.getAsString()
                                                                           .getBytes(StandardCharsets.UTF_8));
            situation.fetchedAt = one.get("fetchedAt").isJsonNull() ? -1 : one.get("fetchedAt").getAsLong();
            situation.now = one.get("now").getAsLong();
            situation.platform = one.get("platform").getAsString();
            situation.channel = textOf(one.get("channel"));
            situation.running = textOf(one.get("running"));
            situation.os = textOf(one.get("os"));
            situation.seed = seedNamed(one.get("seed").getAsString());
            assertEquals(32, situation.seed.length);
            situation.highestSeen = textOf(one.get("highestSeen"));
            for (final Map.Entry<String, JsonElement> until : one.getAsJsonObject("laterUntil").entrySet())
            {
                situation.laterUntil.put(until.getKey(), until.getValue().getAsLong());
            }
            situation.shownThisSession = one.get("shownThisSession").getAsBoolean();
            situation.busy = one.get("busy").getAsBoolean();
            situation.manual = one.get("manual").getAsBoolean();
            situation.store = storeNamed(one.get("store").getAsString());

            final UpdatePolicy.Decision decision = UpdatePolicy.decide(situation);
            final JsonObject got = new JsonObject();
            got.addProperty("action", decision.action.name().toLowerCase(java.util.Locale.ROOT));
            got.add("kind", orNull(decision.kind));
            got.add("reason", orNull(decision.reason));
            got.addProperty("why", decision.why);
            assertEquals(name, one.getAsJsonObject("expect"), got);
            whys.add(decision.why);
        }
        // Every reason code of the contract is reached by some case.
        for (final String why : Arrays.asList("no-manifest", "disabled", "platform-disabled", "no-channel", "no-entry",
                                              "up-to-date", "older-than-seen", "os-too-old", "store-not-ready",
                                              "required", "required-busy", "rollout", "busy", "manual", "session",
                                              "later", "prompt"))
        {
            assertTrue(why, whys.contains(why));
        }
    }

    @Test
    public void remindsAfterTheClampedInterval()
    {
        for (final JsonElement value : all.getAsJsonArray("later"))
        {
            final JsonObject one = value.getAsJsonObject();
            assertEquals(one.toString(), one.get("until").getAsLong(),
                         UpdatePolicy.laterUntil(one.get("kind").getAsString(), one.get("remindHours").getAsInt(),
                                                 one.get("now").getAsLong()));
        }
    }
}
