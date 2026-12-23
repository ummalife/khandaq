package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KHANDAQ (task 45, NET-08): OwnBootstrapNodes against every case of tools/own-nodes/own_nodes_vectors.json
 * (docs/NETWORK.md rules 53 to 61), read from the repository, never from a copy. The saves are the native library's
 * (jni-c-toxcore/test/own_nodes_save_test.c); every other part is Android's here, the cases of Direct connections only
 * and Tor too.
 */
public class OwnNodesVectorsTest
{
    private static final String VECTORS = "../../../tools/own-nodes/own_nodes_vectors.json";

    private static JsonObject vectors;
    private static JsonObject cases;

    @BeforeClass
    public static void read() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        vectors = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                            .getAsJsonObject();
        cases = vectors.getAsJsonObject("cases");
    }

    @Test
    public void the_contract()
    {
        assertEquals("docs/NETWORK.md, rules 53 to 61 (NET-08)", vectors.get("contract").getAsString());
        assertEquals(OwnBootstrapNodes.MAX_NODES, vectors.get("maxNodes").getAsInt());
        assertEquals("khandaq-android-trifa/android-refimpl-app/app/src/test/java/com/zoffcc/applications/trifa/"
                     + "OwnNodesVectorsTest.java",
                     vectors.getAsJsonObject("tests").get("android").getAsString());
        // Every code the vectors name is one of Android's.
        final JsonObject words = vectors.getAsJsonObject("words");
        for (final String code : words.getAsJsonObject("refusals").keySet())
        {
            assertNotNull(code, refusal(code));
        }
        for (final String code : words.getAsJsonObject("states").keySet())
        {
            assertNotNull(code, state(code));
        }
        for (final String code : words.getAsJsonObject("rows").keySet())
        {
            assertNotNull(code, row(code));
        }
        for (final String code : words.getAsJsonObject("questions").keySet())
        {
            assertNotNull(code, question(code));
        }
        assertEquals(OwnBootstrapNodes.Refusal.values().length, words.getAsJsonObject("refusals").size());
        assertEquals(OwnBootstrapNodes.State.values().length, words.getAsJsonObject("states").size());
        assertEquals(OwnBootstrapNodes.Row.values().length, words.getAsJsonObject("rows").size());
        assertEquals(OwnBootstrapNodes.Question.values().length, words.getAsJsonObject("questions").size());
    }

    @Test
    public void the_fields_of_a_node()
    {
        final JsonArray all = cases.getAsJsonArray("inputs");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final String says = c.get("says").getAsString();
            final OwnBootstrapNodes.Typed typed = OwnBootstrapNodes.nodeOf(c.get("address").getAsString(),
                                                                           c.get("port").getAsString(),
                                                                           c.get("key").getAsString(),
                                                                           c.get("tcpPort").getAsString(),
                                                                           c.get("ownProxy").getAsBoolean());
            final JsonObject gives = c.getAsJsonObject("gives");
            if (gives.has("node"))
            {
                assertTrue(says + ": " + typed.refused, typed.refused.isEmpty());
                assertEquals(says, node(gives.getAsJsonObject("node")), typed.node);
            }
            else
            {
                assertNull(says, typed.node);
                final List<String> refused = new ArrayList<>();
                for (final OwnBootstrapNodes.Refusal r : typed.refused)
                {
                    refused.add(r.code);
                }
                assertEquals(says, strings(gives.getAsJsonArray("refused")), refused);
            }
        }
    }

    @Test
    public void the_list()
    {
        final JsonArray all = cases.getAsJsonArray("lists");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final String says = c.get("says").getAsString();
            final JsonElement replacing = c.get("replacing");
            final OwnBootstrapNodes.Put put = OwnBootstrapNodes.put(nodes(c.getAsJsonArray("list")),
                                                                    node(c.getAsJsonObject("put")),
                                                                    replacing == null || replacing.isJsonNull()
                                                                    ? -1 : replacing.getAsInt());
            final JsonObject gives = c.getAsJsonObject("gives");
            if (gives.has("list"))
            {
                assertNull(says, put.refused);
                assertEquals(says, nodes(gives.getAsJsonArray("list")), put.list);
            }
            else
            {
                assertNull(says, put.list);
                assertEquals(says, gives.get("refused").getAsString(), put.refused.code);
            }
        }
    }

    @Test
    public void deleting()
    {
        final JsonArray all = cases.getAsJsonArray("deletes");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final String says = c.get("says").getAsString();
            final OwnBootstrapNodes.Deleted deleted = OwnBootstrapNodes.delete(nodes(c.getAsJsonArray("list")),
                                                                               c.get("onlyMine").getAsBoolean(),
                                                                               c.get("index").getAsInt());
            final JsonObject gives = c.getAsJsonObject("gives");
            assertEquals(says, gives.get("asks").getAsString(), deleted.asks.code);
            assertEquals(says, nodes(gives.getAsJsonArray("list")), deleted.list);
            assertEquals(says, gives.get("onlyMine").getAsBoolean(), deleted.onlyMine);
        }
    }

    @Test
    public void what_a_pass_takes()
    {
        final JsonArray all = cases.getAsJsonArray("uses");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final String says = c.get("says").getAsString();
            final OwnBootstrapNodes.Use use = OwnBootstrapNodes.useOf(kind(c.get("kind").getAsString()),
                                                                      c.get("udp").getAsBoolean(),
                                                                      c.get("ipv6").getAsBoolean(),
                                                                      proxy(c.get("proxy").getAsString()),
                                                                      c.get("directOnly").getAsBoolean());
            assertEquals(says, c.getAsJsonObject("gives"), json(use));
        }
    }

    @Test
    public void the_state_of_a_node()
    {
        final JsonArray all = cases.getAsJsonArray("states");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final String says = c.get("says").getAsString();
            final OwnBootstrapNodes.State state = OwnBootstrapNodes.stateOf(use(c.getAsJsonObject("use")),
                                                                            kind(c.get("kind").getAsString()),
                                                                            lookup(c.get("lookup").getAsString()),
                                                                            c.get("connected").getAsBoolean(),
                                                                            c.get("unanswered").getAsInt());
            assertEquals(says, c.get("gives").getAsString(), state.code);
        }
    }

    @Test
    public void the_value_of_the_row()
    {
        final JsonArray all = cases.getAsJsonArray("rows");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            assertEquals(c.get("says").getAsString(), c.get("gives").getAsString(),
                         OwnBootstrapNodes.rowOf(c.get("count").getAsInt(), c.get("onlyMine").getAsBoolean()).code);
        }
    }

    @Test
    public void the_line_of_none_answering()
    {
        final JsonArray all = cases.getAsJsonArray("noneAnswers");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final List<OwnBootstrapNodes.State> states = new ArrayList<>();
            for (final String s : strings(c.getAsJsonArray("states")))
            {
                states.add(state(s));
            }
            assertEquals(c.get("says").getAsString(), c.get("gives").getAsBoolean(),
                         OwnBootstrapNodes.noneAnswers(c.get("onlyMine").getAsBoolean(), c.get("online").getAsBoolean(),
                                                       states));
        }
    }

    @Test
    public void the_old_keys_of_the_debug_builds()
    {
        final JsonArray all = cases.getAsJsonArray("migrations");
        assertFalse(all.size() == 0);
        for (final JsonElement e : all)
        {
            final JsonObject c = e.getAsJsonObject();
            final List<OwnBootstrapNodes.Node> out = OwnBootstrapNodes.migrate(nodes(c.getAsJsonArray("list")),
                                                                              fields(c.getAsJsonObject("udp")),
                                                                              fields(c.getAsJsonObject("tcp")));
            assertEquals(c.get("says").getAsString(), nodes(c.getAsJsonArray("gives")), out);
        }
    }

    /** The list as the preferences keep it reads back whole: every list the vectors name, in their own JSON. */
    @Test
    public void every_list_reads_back_as_kept()
    {
        int lists = 0;
        for (final String part : new String[]{"lists", "deletes", "migrations"})
        {
            for (final JsonElement e : cases.getAsJsonArray(part))
            {
                final List<OwnBootstrapNodes.Node> list = nodes(e.getAsJsonObject().getAsJsonArray("list"));
                assertEquals(list, OwnBootstrapNodes.fromJson(OwnBootstrapNodes.toJson(list)));
                assertEquals(list, OwnBootstrapNodes.fromJson(e.getAsJsonObject().getAsJsonArray("list").toString()));
                lists++;
            }
        }
        assertTrue(lists > 20);
    }

    // ---------------------------------------------------------------------------------------------

    private static OwnBootstrapNodes.Node node(final JsonObject o)
    {
        return new OwnBootstrapNodes.Node(o.get("address").getAsString(), kind(o.get("kind").getAsString()),
                                          o.get("port").getAsInt(), o.get("key").getAsString(),
                                          o.get("tcpPort").getAsInt());
    }

    private static List<OwnBootstrapNodes.Node> nodes(final JsonArray a)
    {
        final List<OwnBootstrapNodes.Node> out = new ArrayList<>();
        for (final JsonElement e : a)
        {
            out.add(node(e.getAsJsonObject()));
        }
        return Collections.unmodifiableList(out);
    }

    private static String[] fields(final JsonObject o)
    {
        return new String[]{o.get("address").getAsString(), o.get("port").getAsString(), o.get("key").getAsString()};
    }

    private static List<String> strings(final JsonArray a)
    {
        final List<String> out = new ArrayList<>();
        for (final JsonElement e : a)
        {
            out.add(e.getAsString());
        }
        return out;
    }

    private static JsonObject json(final OwnBootstrapNodes.Use use)
    {
        final JsonObject o = new JsonObject();
        if (!use.used())
        {
            o.addProperty("notUsed", use.notUsed.code);
            return o;
        }
        o.addProperty("bootstrap", use.bootstrap);
        o.addProperty("udp", use.udp);
        o.addProperty("relay", use.relay);
        return o;
    }

    private static OwnBootstrapNodes.Use use(final JsonObject o)
    {
        if (o.has("notUsed"))
        {
            return OwnBootstrapNodes.Use.notUsed(state(o.get("notUsed").getAsString()));
        }
        assertTrue(o.get("bootstrap").getAsBoolean());
        return OwnBootstrapNodes.Use.used(o.get("udp").getAsBoolean(), o.get("relay").getAsBoolean());
    }

    private static OwnBootstrapNodes.Kind kind(final String code)
    {
        final OwnBootstrapNodes.Kind k = OwnBootstrapNodes.Kind.of(code);
        assertNotNull(code, k);
        return k;
    }

    private static OwnBootstrapNodes.Proxy proxy(final String code)
    {
        switch (code)
        {
            case "none":
                return OwnBootstrapNodes.Proxy.NONE;
            case "own":
                return OwnBootstrapNodes.Proxy.OWN;
            case "tor":
                return OwnBootstrapNodes.Proxy.TOR;
            default:
                throw new AssertionError("a proxy the vectors do not name: " + code);
        }
    }

    private static OwnBootstrapNodes.Lookup lookup(final String code)
    {
        switch (code)
        {
            case "found":
                return OwnBootstrapNodes.Lookup.FOUND;
            case "pending":
                return OwnBootstrapNodes.Lookup.PENDING;
            case "notFound":
                return OwnBootstrapNodes.Lookup.NOT_FOUND;
            default:
                throw new AssertionError("a lookup the vectors do not name: " + code);
        }
    }

    private static OwnBootstrapNodes.Refusal refusal(final String code)
    {
        for (final OwnBootstrapNodes.Refusal r : OwnBootstrapNodes.Refusal.values())
        {
            if (r.code.equals(code))
            {
                return r;
            }
        }
        return null;
    }

    private static OwnBootstrapNodes.State state(final String code)
    {
        for (final OwnBootstrapNodes.State s : OwnBootstrapNodes.State.values())
        {
            if (s.code.equals(code))
            {
                return s;
            }
        }
        throw new AssertionError("a state the vectors do not name: " + code);
    }

    private static OwnBootstrapNodes.Row row(final String code)
    {
        for (final OwnBootstrapNodes.Row r : OwnBootstrapNodes.Row.values())
        {
            if (r.code.equals(code))
            {
                return r;
            }
        }
        return null;
    }

    private static OwnBootstrapNodes.Question question(final String code)
    {
        for (final OwnBootstrapNodes.Question q : OwnBootstrapNodes.Question.values())
        {
            if (q.code.equals(code))
            {
                return q;
            }
        }
        return null;
    }
}
