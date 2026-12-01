package com.zoffcc.applications.trifa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * KHANDAQ (links, task 11): the Android parser, finder, builder, router and pending rule against the shared vectors
 * of docs/LINKS.md §14.1, read from the repository (tools/links/link_vectors.json), never from a copy. Every section,
 * every case. Until NameRules (docs/NAMES.md on Android) is in master, display_name and the two builder cases whose
 * hint the names contract cleans are not held here (LinkNames.FULL_NAMES_CONTRACT); the name hint itself is.
 */
public class LinkVectorsTest
{
    private static final String VECTORS = "../../../tools/links/link_vectors.json";
    /** The builder cases whose expected hint needs sanitize_incoming_name itself (docs/NAMES.md §3.5). */
    private static final Set<String> NAMES_BUILD_CASES = new HashSet<>(Arrays.asList("build-u-legacy-name",
                                                                                     "build-u-name-cleans-to-nothing"));

    private static JsonObject doc;

    @BeforeClass
    public static void load() throws Exception
    {
        final File file = new File(VECTORS);
        assertTrue("the vectors are read from the repository: " + file.getAbsolutePath(), file.isFile());
        doc = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                        .getAsJsonObject();
        assertEquals(KhandaqLink.CONTRACT_VERSION, doc.get("contract_version").getAsInt());
    }

    @Test
    public void the_constants_are_the_contracts()
    {
        final JsonObject c = doc.getAsJsonObject("constants");
        assertEquals(KhandaqLink.HOST, c.get("host").getAsString());
        assertEquals(KhandaqLink.APP_SCHEME, c.get("app_scheme").getAsString());
        assertEquals(KhandaqLink.LEGACY_SCHEME, c.get("legacy_scheme").getAsString());
        assertEquals(KhandaqLink.ANDROID_PACKAGE, c.get("android_package").getAsString());
        assertEquals(KhandaqLink.MAX_INPUT_CHARS, c.get("max_input_chars").getAsInt());
        assertEquals(KhandaqLink.CHECK_HEX_CHARS, c.get("check_hex_chars").getAsInt());
        assertEquals(KhandaqLink.PENDING_TTL_SECONDS, c.get("pending_ttl_seconds").getAsLong());
        final JsonObject kinds = c.getAsJsonObject("kinds");
        assertEquals(kinds.keySet(), KhandaqLink.KINDS.keySet());
        for (final String kind : kinds.keySet())
        {
            final JsonObject want = kinds.getAsJsonObject(kind);
            final KhandaqLink.Kind got = KhandaqLink.KINDS.get(kind);
            assertEquals(kind, want.get("max_version").getAsInt(), got.maxVersion);
            assertEquals(kind, want.get("id_hex").getAsInt(), got.idHex);
            assertEquals(kind, want.get("name_max_bytes").getAsInt(), got.nameMaxBytes);
        }
        final List<String> reserved = new ArrayList<>();
        for (final JsonElement kind : c.getAsJsonArray("reserved_kinds"))
        {
            reserved.add(kind.getAsString());
        }
        assertEquals(reserved, KhandaqLink.RESERVED_KINDS);
    }

    @Test
    public void every_parse_case()
    {
        final List<String> failures = new ArrayList<>();
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("parse_cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            checkResult(c.get("id").getAsString(), KhandaqLink.parseLink(c.get("input").getAsString()),
                        c.getAsJsonObject("expect"), failures);
            n++;
        }
        assertNoFailures(failures);
        assertEquals(157, n);
    }

    @Test
    public void every_find_case()
    {
        final List<String> failures = new ArrayList<>();
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("find_cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            checkResult(c.get("id").getAsString(), KhandaqLink.findLink(c.get("text").getAsString()),
                        c.getAsJsonObject("expect"), failures);
            n++;
        }
        assertNoFailures(failures);
        assertEquals(15, n);
    }

    @Test
    public void every_build_case()
    {
        final List<String> failures = new ArrayList<>();
        final Set<String> skipped = new HashSet<>();
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("build_cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            final String id = c.get("id").getAsString();
            n++;
            if (!LinkNames.FULL_NAMES_CONTRACT && NAMES_BUILD_CASES.contains(id))
            {
                skipped.add(id);
                continue;
            }
            final String kind = c.get("kind").getAsString();
            final String ident = c.get("ident").getAsString();
            final String name = c.get("name").isJsonNull() ? null : c.get("name").getAsString();
            final JsonObject got = new JsonObject();
            try
            {
                got.addProperty("web", KhandaqLink.buildLink(kind, ident, name));
                got.addProperty("scheme", KhandaqLink.buildSchemeLink(kind, ident, name));
                got.addProperty("play_store", KhandaqLink.playStoreUrl(kind, ident));
                got.addProperty("android_intent", KhandaqLink.androidIntentUrl(kind, ident, name));
            }
            catch (IllegalArgumentException ex)
            {
                got.entrySet().clear();
                got.addProperty("error", ex.getMessage());
            }
            final JsonObject want = c.getAsJsonObject("expect");
            for (final String field : want.keySet())
            {
                compare(id, field, got.get(field), want.get(field), failures);
            }
            if (got.has("web"))
            {
                final KhandaqLink.Result web = KhandaqLink.parseLink(got.get("web").getAsString());
                final KhandaqLink.Result scheme = KhandaqLink.parseLink(got.get("scheme").getAsString());
                if (!web.ok || !got.get("web").getAsString().equals(web.canonical))
                {
                    failures.add(id + ": built link is not canonical");
                }
                else if (!scheme.ok || !target(scheme).equals(target(web)))
                {
                    failures.add(id + ": scheme form differs from the web form");
                }
            }
        }
        assertNoFailures(failures);
        assertEquals(12, n);
        assertEquals(LinkNames.FULL_NAMES_CONTRACT ? new HashSet<String>() : NAMES_BUILD_CASES, skipped);
    }

    @Test
    public void every_route_case()
    {
        final List<String> failures = new ArrayList<>();
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("route_cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            final JsonObject state = c.getAsJsonObject("state");
            final KhandaqLink.Decision d = KhandaqLink.route(c.get("link").getAsString(), appState(state),
                                                             state.get("self_public_key").getAsString(),
                                                             link -> state.has("relation")
                                                                     ? state.get("relation").getAsString()
                                                                     : KhandaqLink.RELATION_NONE);
            compare(c.get("id").getAsString(), "route", decision(d), c.getAsJsonObject("expect"), failures);
            n++;
        }
        assertNoFailures(failures);
        assertEquals(25, n);
    }

    @Test
    public void every_pending_case()
    {
        int n = 0;
        for (final JsonElement e : doc.getAsJsonArray("pending_cases"))
        {
            final JsonObject c = e.getAsJsonObject();
            final boolean deliver = KhandaqLink.pendingDeliverable(c.get("stored_at").getAsLong(),
                                                                   c.get("now").getAsLong());
            assertEquals(c.get("id").getAsString(), c.get("expect").getAsString(), deliver ? "deliver" : "expire");
            n++;
        }
        assertEquals(5, n);
    }

    /** The three error texts the app shows are the contract's, in English and in Russian. */
    @Test
    public void the_error_texts_are_the_contracts() throws Exception
    {
        final Map<String, String> en = strings("src/main/res/values/strings_links.xml");
        final Map<String, String> ru = strings("src/main/res/values-ru/strings_links.xml");
        final JsonObject messages = doc.getAsJsonObject("messages");
        final Map<String, String> keys = new HashMap<>();
        keys.put(KhandaqLink.MESSAGE_DAMAGED, "link_error_damaged");
        keys.put(KhandaqLink.MESSAGE_UPDATE, "link_error_update");
        keys.put(KhandaqLink.MESSAGE_NOT_KHANDAQ, "link_error_not_khandaq");
        assertEquals(keys.keySet(), messages.keySet());
        for (final String message : messages.keySet())
        {
            assertEquals(message, messages.getAsJsonObject(message).get("en").getAsString(), en.get(keys.get(message)));
            assertEquals(message, messages.getAsJsonObject(message).get("ru").getAsString(), ru.get(keys.get(message)));
        }
        // Every code the parser gives has its message, and "empty" none (ignored).
        assertEquals(null, KhandaqLink.ERROR_MESSAGES.get(KhandaqLink.CODE_EMPTY));
        assertTrue(KhandaqLink.ERROR_MESSAGES.containsKey(KhandaqLink.CODE_EMPTY));
        for (final String message : KhandaqLink.ERROR_MESSAGES.values())
        {
            assertTrue(String.valueOf(message), message == null || keys.containsKey(message));
        }
    }

    /** One file of the same strings per language the app speaks, with the same keys. */
    @Test
    public void the_link_strings_are_in_all_four_languages() throws Exception
    {
        final Set<String> keys = strings("src/main/res/values/strings_links.xml").keySet();
        assertFalse(keys.isEmpty());
        for (final String language : new String[]{"values-ru", "values-ar", "values-zh-rCN"})
        {
            assertEquals(language, keys, strings("src/main/res/" + language + "/strings_links.xml").keySet());
        }
    }

    // ---- what is compared ----

    private static void checkResult(final String id, final KhandaqLink.Result got, final JsonObject want,
                                    final List<String> failures)
    {
        final JsonObject actual = result(got);
        for (final String field : want.keySet())
        {
            if ("display_name".equals(field) && !LinkNames.FULL_NAMES_CONTRACT)
            {
                continue;
            }
            compare(id, field, actual.get(field), want.get(field), failures);
        }
        if (got.ok)
        {
            // What every client relies on: the canonical link parses to the same target, and pasted alone it is found.
            final KhandaqLink.Result again = KhandaqLink.parseLink(got.canonical);
            if (!again.ok || !again.kind.equals(got.kind) || !target(again).equals(target(got))
                || !again.canonical.equals(got.canonical))
            {
                failures.add(id + ": canonical link does not parse back to the same target");
            }
            else if (!result(KhandaqLink.findLink(got.canonical)).equals(result(again)))
            {
                failures.add(id + ": find_link(canonical) differs from parse_link(canonical)");
            }
        }
        else if (!KhandaqLink.ERROR_MESSAGES.containsKey(got.code))
        {
            failures.add(id + ": unknown code " + got.code);
        }
    }

    private static JsonObject result(final KhandaqLink.Result r)
    {
        final JsonObject o = new JsonObject();
        o.addProperty("ok", r.ok);
        if (!r.ok)
        {
            o.add("code", text(r.code));
            o.add("detail", text(r.detail));
            return o;
        }
        o.addProperty("kind", r.kind);
        o.addProperty("version", r.version);
        o.addProperty("form", r.form);
        o.add("target", target(r));
        o.addProperty("canonical", r.canonical);
        o.addProperty("display_name", r.displayName);
        o.addProperty("label", r.label);
        return o;
    }

    private static JsonObject target(final KhandaqLink.Result r)
    {
        final JsonObject t = new JsonObject();
        if (r.isPerson())
        {
            t.add("tox_id", text(r.toxId));
            t.add("public_key", text(r.publicKey));
            t.add("nospam", text(r.nospam));
        }
        else
        {
            t.add("group_key", text(r.groupKey));
        }
        t.add("name_hint", text(r.nameHint));
        return t;
    }

    private static JsonObject decision(final KhandaqLink.Decision d)
    {
        final JsonObject o = new JsonObject();
        o.addProperty("do", d.action.name().toLowerCase(java.util.Locale.ROOT));
        switch (d.action)
        {
            case STORE_PENDING:
                o.addProperty("pending", d.pending);
                break;
            case SHOW_ERROR:
                o.addProperty("message", d.message);
                o.addProperty("code", d.code);
                break;
            case SHOW_CARD:
                o.addProperty("card", d.card);
                o.addProperty("state", d.state);
                final JsonArray actions = new JsonArray();
                for (final String action : d.actions)
                {
                    actions.add(action);
                }
                o.add("actions", actions);
                o.addProperty("name_from", d.nameFrom);
                break;
            default:
                break;
        }
        return o;
    }

    private static KhandaqLink.AppState appState(final JsonObject state)
    {
        switch (state.get("app").getAsString())
        {
            case "ready":
                return KhandaqLink.AppState.READY;
            case "locked":
                return KhandaqLink.AppState.LOCKED;
            case "no_profile":
                return KhandaqLink.AppState.NO_PROFILE;
            default:
                throw new AssertionError("unknown app state " + state);
        }
    }

    private static JsonElement text(final String value)
    {
        return value == null ? JsonNull.INSTANCE : new JsonPrimitive(value);
    }

    private static void compare(final String id, final String what, final JsonElement got, final JsonElement want,
                                final List<String> failures)
    {
        final JsonElement g = got == null ? JsonNull.INSTANCE : got;
        if (!g.equals(want))
        {
            failures.add(id + ": " + what + " = " + g + ", want " + want);
        }
    }

    private static void assertNoFailures(final List<String> failures)
    {
        if (!failures.isEmpty())
        {
            fail(failures.size() + " failures:\n" + String.join("\n", failures));
        }
    }

    static Map<String, String> strings(final String path) throws Exception
    {
        final File file = new File(path);
        assertTrue(file.getAbsolutePath(), file.isFile());
        final NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
                                                     .getElementsByTagName("string");
        final Map<String, String> out = new HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++)
        {
            final Element string = (Element) nodes.item(i);
            out.put(string.getAttribute("name"), string.getTextContent());
        }
        return out;
    }
}
